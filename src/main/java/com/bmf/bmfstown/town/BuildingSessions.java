package com.bmf.bmfstown.town;

import net.minecraft.core.BlockPos;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 建筑登记会话：一份<b>工作集</b> + 一个<b>操作栈</b>。
 *
 * <h2>为什么不是「一次扫描、一次确认」（用户 2026-11-29 提的手动编辑）</h2>
 * 用户原话：
 * <blockquote>
 * "村庄屋子这种结构判定非常准确，但是一些玩家做的不规则在山坡的建筑、
 * 还有一些墙体太缺少的不好用。不过那种我觉得应该支持手动编辑，
 * 比如手动框选叠加和橡皮擦。"
 * </blockquote>
 * 自动识别对"规整的村屋"极准，但对两类东西没辙：
 * <ul>
 *   <li><b>山坡上的错层建筑</b>：一层半埋在土里，灌水判"这一层"就够不着上面；</li>
 *   <li><b>墙体太稀 / 半开的棚子</b>：没有"顶上有遮盖"的判据，直接拒收。</li>
 * </ul>
 * 这两类不是算法调参能救的——<b>它们是"什么算一栋楼"这个问题本身有歧义</b>。
 * 玩家心里有答案，算法没有。所以给玩家一支笔：
 * 自动给个框架，他补屋顶露出来的那段、擦掉误算进来的隔壁棚子。
 *
 * <h2>为什么是「三个动作」而不是「两个模式」</h2>
 * 界面上确实分"自动 / 手动"两档（用户要求），但底层是同一份工作集上的三种动作，
 * 语义天然不同，硬塞进互斥模式反而更绕：
 * <ul>
 *   <li><b>自动识别</b> = <b>替换</b>（重新读一遍这栋楼，丢掉之前手补的）</li>
 *   <li><b>加框</b> = <b>并集</b>（这块也要算进来）</li>
 *   <li><b>擦除</b> = <b>差集</b>（这块不该算进来）</li>
 * </ul>
 * 玩家真实流程是"自动八成 + 手动补两成"，做成二选一等于让他来回跳。
 *
 * <h2>为什么存操作栈而不是只存结果</h2>
 * 只存结果的话，玩家想"把刚才那个框去掉"就只能一路撤销到开始。
 * 存操作可以<b>单独删掉第 2 个盒子</b>再重放——对"框错了三个里中间那个"
 * 这种真实场景是决定性的。重放成本对 64³ 也就毫秒级。
 *
 * <h2>为什么 AUTO 存结果而不存种子点</h2>
 * 扫描结果依赖<b>当时的方块状态</b>。重放时再扫一遍，若玩家中途拆了一堵墙，
 * 撤销/重做就会得到不同结果——<b>操作栈必须可重放得到同一个结果</b>。
 * 所以 AUTO 存的是当时算出的格集合本身。
 */
public final class BuildingSessions {

    /** 三种编辑动作。 */
    public enum Kind {
        /** 自动识别：<b>替换</b>整个工作集。 */
        AUTO,
        /** 框选加：盒内格并入工作集。 */
        BOX_ADD,
        /** 框选擦：盒内格移出工作集。 */
        BOX_SUB
    }

    /**
     * 一条已执行的操作。
     *
     * @param kind  动作类型
     * @param cells 仅 {@link Kind#AUTO} 用：当时扫描出的格（可重放）
     * @param a     仅框选用：第一角
     * @param b     仅框选用：第二角
     * @param added 执行后这一条贡献的格数（正=加，负数在擦除时记；面板显示用）
     */
    public record Op(Kind kind, @Nullable List<BlockPos> cells,
                     @Nullable BlockPos a, @Nullable BlockPos b, int delta) {

        public static Op auto(List<BlockPos> cells) {
            return new Op(Kind.AUTO, List.copyOf(cells), null, null, cells.size());
        }

        public static Op box(Kind kind, BlockPos a, BlockPos b, int delta) {
            return new Op(kind, null, a, b, delta);
        }

        /** 面板里那一行文字用的尺寸（如 "7x9x7"）；自动识别没有盒子。 */
        @Nullable
        public String boxSize() {
            if (a == null || b == null) {
                return null;
            }
            return (Math.abs(b.getX() - a.getX()) + 1) + "x"
                    + (Math.abs(b.getY() - a.getY()) + 1) + "x"
                    + (Math.abs(b.getZ() - a.getZ()) + 1);
        }
    }

    /**
     * 一条进行中的会话。
     *
     * <p>刻意用可变类而不是 record：每个动作都要往 {@code ops} 里追加、
     * 往 {@code work} 里增删，record 的"每次替换整份列表"在 3000 格规模上
     * 纯属自找麻烦，而且没有任何线程安全的收益（本来就在服务端主线程用）。
     */
    public static final class Session {

        private final UUID townId;
        private final List<Op> ops = new ArrayList<>();
        /** 工作集：这栋楼包含哪些格（packed pos）。与 {@link BuildingShape} 内容同义。 */
        private final Set<Long> work = new LinkedHashSet<>();
        /**
         * 当前编辑模式（与 {@code BuildingSessionSyncPayload.MODE_*} 同值）。
         *
         * <p><b>存在会话里而不是客户端</b>：模式决定"右键该干什么"，
         * 这是权威行为。放客户端的话，丢包或连点会让两边说法不一致，
         * 玩家会遭遇"我明明切到擦除了，怎么还在加"。
         */
        private byte mode = 0;
        private int yFloor;
        private int yCeil;
        private long lastAction;
        private int handbookSlot=-1;
        @Nullable private net.minecraft.world.item.ItemStack handbook;

        boolean heldBy(net.minecraft.server.level.ServerPlayer p) {
            return p.getMainHandItem().getItem() instanceof TownHandbookItem &&
                   (handbookSlot<0 || p.getInventory().selected==handbookSlot && p.getMainHandItem()==handbook);
        }


        /**
         * 正在编辑的<b>已有</b>建筑 id；{@code null} = 这次是新建。
         *
         * <h2>为什么编辑已有建筑也必须走同一套会话</h2>
         * 用户报障"后续编辑的时候只能改名字"——因为编辑已有建筑原本
         * 根本没有形状入口。让编辑走同一条会话（载入旧形状当初始工作集）
         * 的好处是：加框/擦除/撤销/清空全部免费复用，确认时只需按
         * 这个 id 决定"替换还是新增"。
         *
         * <p>替代方案是"另开一套编辑流程"，那等于把三个动作、
         * 操作栈、三道校验全部抄一遍——必然有一边改漏（坑107 的教训）。
         */
        private UUID editingId;

        Session(UUID townId, long now) {
            this.townId = townId;
            this.lastAction = now;
        }

        /** 正在编辑的已有建筑 id；{@code null} = 新建。 */
        @Nullable
        public UUID editingId() {
            return editingId;
        }

        /** 标记这次会话是在编辑已有建筑（会同时把它纳入工作集）。 */
        public void setEditing(@Nullable UUID id, @Nullable List<BlockPos> initialCells) {
            this.editingId = id;
            if (initialCells != null && !initialCells.isEmpty()) {
                // 载入旧形状 = 一条 AUTO 操作，所以撤销栈、面板格数、
                // bbox 全都自动一致——不需要为"编辑模式"写第二套初值逻辑。
                ops.clear();
                work.clear();
                apply(Op.auto(initialCells));
            }
        }

        public UUID townId() {
            return townId;
        }

        public byte mode() {
            return mode;
        }

        public void setMode(byte mode) {
            this.mode = mode;
        }

        public void setYRange(int yFloor, int yCeil) {
            this.yFloor = yFloor;
            this.yCeil = yCeil;
        }

        /** 已执行的操作（只读视图，面板展示用）。 */
        public List<Op> ops() {
            return List.copyOf(ops);
        }

        /** 工作集格数。 */
        public int size() {
            return work.size();
        }

        /** 有没有可以确认的形状。 */
        public boolean hasResult() {
            return !work.isEmpty();
        }

        public int yFloor() {
            return yFloor;
        }

        public int yCeil() {
            return yCeil;
        }

        long lastAction() {
            return lastAction;
        }

        void touch(long now) {
            this.lastAction = now;
        }

        /**
         * 执行一条操作。**先校验再落地**——超限的操作一格都不改，
         * 免得玩家看到"框了一下，结果少了一半"这种静默截断。
         *
         * @return 真正生效的格数变化量；0 表示这条操作没改任何东西（如擦到空）
         */
        public int apply(Op op) {
            switch (op.kind()) {
                case AUTO -> {
                    work.clear();
                    for (BlockPos p : op.cells()) {
                        work.add(p.asLong());
                    }
                    ops.add(op);
                    return work.size();
                }
                case BOX_ADD -> {
                    int before = work.size();
                    for (long p : boxCells(op.a(), op.b())) {
                        work.add(p);
                    }
                    int delta = work.size() - before;
                    if (delta > 0) {
                        ops.add(BuildingSessions.Op.box(Kind.BOX_ADD, op.a(), op.b(), delta));
                    }
                    return delta;
                }
                case BOX_SUB -> {
                    int before = work.size();
                    for (long p : boxCells(op.a(), op.b())) {
                        work.remove(p);
                    }
                    int delta = work.size() - before;
                    if (delta < 0) {
                        ops.add(BuildingSessions.Op.box(Kind.BOX_SUB, op.a(), op.b(), delta));
                    }
                    return delta;
                }
                default -> {
                    return 0;
                }
            }
        }

        /** 删掉第 {@code index} 条操作并<b>重放</b>剩下的——这是"单独撤销某一步"。 */
        public boolean removeOp(int index) {
            if (index < 0 || index >= ops.size()) {
                return false;
            }
            ops.remove(index);
            replay();
            return true;
        }

        /** 清空操作栈与工作集。 */
        public void clear() {
            ops.clear();
            work.clear();
        }

        /** 从操作栈重放工作集（删除某步后必须调）。 */
        private void replay() {
            work.clear();
            for (Op op : ops) {
                switch (op.kind()) {
                    case AUTO -> {
                        work.clear();
                        for (BlockPos p : op.cells()) {
                            work.add(p.asLong());
                        }
                    }
                    case BOX_ADD -> {
                        for (long p : boxCells(op.a(), op.b())) {
                            work.add(p);
                        }
                    }
                    case BOX_SUB -> {
                        for (long p : boxCells(op.a(), op.b())) {
                            work.remove(p);
                        }
                    }
                }
            }
        }

        /** 工作集 → 坐标表（确认登记时构造形状用）。 */
        public List<BlockPos> cells() {
            List<BlockPos> out = new ArrayList<>(work.size());
            for (long p : work) {
                out.add(BlockPos.of(p));
            }
            return out;
        }

        /** 工作集包围盒（空集返回 null）。 */
        @Nullable
        public Aabb bbox() {
            return BuildingSessions.bbox(work);
        }

        /**
         * <b>试算</b>：假设执行这条框选，操作后的包围盒是什么。不落地任何东西。
         *
         * <h2>为什么必须试算而不是"执行完再检查"</h2>
         * 手动框选能把主屋和两百格外的柴房框进同一个会话，一次就把包围盒打成
         * 200 格宽。如果先落地再检查，超限时就得回滚——回滚要处理"这条操作
         * 加了多少格"的差集，而差集在 LinkedHashSet 上算得出来、回滚的语义
         * 却很脆弱（重复格、擦除边界）。<b>先算后做</b>简单且不会留脏数据。
         *
         * @return 操作后的包围盒；操作后为空返回 null
         */
        @Nullable
        public Aabb bboxAfter(Kind kind, BlockPos a, BlockPos b) {
            // 只有框选会用到；AUTO 直接覆盖整个工作集，没有"试算"的意义
            if (kind == Kind.AUTO) {
                return bbox();
            }
            int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
            boolean any = false;
            List<Long> box = BuildingSessions.boxCells(a, b);
            Set<Long> boxSet = kind == Kind.BOX_SUB ? new HashSet<>(box) : null;
            if (kind == Kind.BOX_ADD) {
                for (long p : work) {
                    BlockPos q = BlockPos.of(p);
                    minX = Math.min(minX, q.getX());
                    minY = Math.min(minY, q.getY());
                    minZ = Math.min(minZ, q.getZ());
                    maxX = Math.max(maxX, q.getX());
                    maxY = Math.max(maxY, q.getY());
                    maxZ = Math.max(maxZ, q.getZ());
                    any = true;
                }
                int ax = Math.min(a.getX(), b.getX()), bx = Math.max(a.getX(), b.getX());
                int ay = Math.min(a.getY(), b.getY()), by = Math.max(a.getY(), b.getY());
                int az = Math.min(a.getZ(), b.getZ()), bz = Math.max(a.getZ(), b.getZ());
                minX = Math.min(minX, ax);
                minY = Math.min(minY, ay);
                minZ = Math.min(minZ, az);
                maxX = Math.max(maxX, bx);
                maxY = Math.max(maxY, by);
                maxZ = Math.max(maxZ, bz);
                any = true;
            } else {
                for (long p : work) {
                    if (boxSet.contains(p)) {
                        continue; // 这一格会被擦掉
                    }
                    BlockPos q = BlockPos.of(p);
                    minX = Math.min(minX, q.getX());
                    minY = Math.min(minY, q.getY());
                    minZ = Math.min(minZ, q.getZ());
                    maxX = Math.max(maxX, q.getX());
                    maxY = Math.max(maxY, q.getY());
                    maxZ = Math.max(maxZ, q.getZ());
                    any = true;
                }
            }
            if (!any) {
                return null;
            }
            return new Aabb(new BlockPos(minX, minY, minZ),
                    new BlockPos(maxX, maxY, maxZ));
        }
    }

    /** 极简包围盒；不引 MC 的 AABB 是因为这里全是整数格。 */
    public record Aabb(BlockPos min, BlockPos max) {

        public int dx() {
            return max.getX() - min.getX() + 1;
        }

        public int dy() {
            return max.getY() - min.getY() + 1;
        }

        public int dz() {
            return max.getZ() - min.getZ() + 1;
        }

        public String sizeText() {
            return dx() + "x" + dy() + "x" + dz();
        }

        /** 单边是否超过 {@link BuildingShape#MAX_AXIS}；超过返回那条边的长度，否则 -1。 */
        public int overAxis() {
            if (dx() > BuildingShape.MAX_AXIS) {
                return dx();
            }
            if (dy() > BuildingShape.MAX_AXIS) {
                return dy();
            }
            if (dz() > BuildingShape.MAX_AXIS) {
                return dz();
            }
            return -1;
        }
    }

    private static final Map<UUID, Session> SESSIONS = new ConcurrentHashMap<>();

    /** 无操作过期时长（毫秒）；每次操作续期。 */
    private static final long EXPIRE_MS = 300_000L;

    private BuildingSessions() {
    }

    /**
     * 长方体内的全部格（两端含）。
     *
     * <p>顺序固定（y→z→x），因为重放必须<b>确定性</b>：
     * 顺序不同会改变 {@code LinkedHashSet} 的迭代顺序，
     * 最终形状一样但面板数字的抖动会让人以为出了错。
     */
    public static List<Long> boxCells(BlockPos a, BlockPos b) {
        int x0 = Math.min(a.getX(), b.getX()), x1 = Math.max(a.getX(), b.getX());
        int y0 = Math.min(a.getY(), b.getY()), y1 = Math.max(a.getY(), b.getY());
        int z0 = Math.min(a.getZ(), b.getZ()), z1 = Math.max(a.getZ(), b.getZ());
        List<Long> out = new ArrayList<>((x1 - x0 + 1) * (y1 - y0 + 1) * (z1 - z0 + 1));
        for (int y = y0; y <= y1; y++) {
            for (int z = z0; z <= z1; z++) {
                for (int x = x0; x <= x1; x++) {
                    out.add(new BlockPos(x, y, z).asLong());
                }
            }
        }
        return out;
    }

    @Nullable
    private static Aabb bbox(Set<Long> cells) {
        if (cells.isEmpty()) {
            return null;
        }
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (long packed : cells) {
            BlockPos p = BlockPos.of(packed);
            minX = Math.min(minX, p.getX());
            minY = Math.min(minY, p.getY());
            minZ = Math.min(minZ, p.getZ());
            maxX = Math.max(maxX, p.getX());
            maxY = Math.max(maxY, p.getY());
            maxZ = Math.max(maxZ, p.getZ());
        }
        return new Aabb(new BlockPos(minX, minY, minZ), new BlockPos(maxX, maxY, maxZ));
    }

    /** 开启（或重置）会话。 */
    public static void start(UUID playerId, UUID townId) {
        SESSIONS.put(playerId, new Session(townId, System.currentTimeMillis()));
    }

    public static void start(net.minecraft.server.level.ServerPlayer player, UUID townId) {
        Session session=new Session(townId,System.currentTimeMillis());
        session.handbookSlot=player.getInventory().selected;
        session.handbook=player.getMainHandItem();
        SESSIONS.put(player.getUUID(),session);
    }

    /** 续期。 */
    public static void touch(UUID playerId) {
        Session s = SESSIONS.get(playerId);
        if (s != null) {
            s.touch(System.currentTimeMillis());
        }
    }

    /** 取消会话。返回 true = 之前确实有。 */
    public static boolean cancel(UUID playerId) {
        return SESSIONS.remove(playerId) != null;
    }

    public static boolean active(UUID playerId) {
        Session s = SESSIONS.get(playerId);
        if (s == null) {
            return false;
        }
        if (System.currentTimeMillis() - s.lastAction() > EXPIRE_MS) {
            SESSIONS.remove(playerId);
            return false;
        }
        return true;
    }

    /** 会话（过期自动清除）；无会话返回 null。 */
    @Nullable
    public static Session get(UUID playerId) {
        return active(playerId) ? SESSIONS.get(playerId) : null;
    }

    /** 供 GameTest：直接塞一个会话（跳过 town 校验）。 */
    public static Session rawForTest(UUID townId) {
        Session s = new Session(townId, System.currentTimeMillis());
        SESSIONS.put(UUID.randomUUID(), s);
        return s;
    }
}