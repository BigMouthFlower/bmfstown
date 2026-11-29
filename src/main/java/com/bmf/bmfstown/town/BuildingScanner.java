package com.bmf.bmfstown.town;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 从玩家点的一格出发，自动扫出<b>整栋楼</b>（含墙体、屋顶、地板、门）。
 *
 * <h2>判据：不是"密闭"，是"有遮盖"（v0.17.9 换掉）</h2>
 * 旧的判据是"灌水灌不出去"——要求建筑对屋外<b>零缺口</b>。
 * 这在真实建筑里根本不成立：门洞、窗洞、墙没砌完、飞檐下沿的缝，
 * 任何一处漏光都会让整栋楼登记失败。村庄房子规矩所以没暴露，
 * 玩家自己盖的房子十有八九过不去（用户 2026-11-29 实测报障）。
 *
 * <p>现在的判据是：<b>头顶有东西盖着</b>。建筑之所以是建筑，
 * 是"人在它底下"，不是"水漏不出去"。于是：
 * <ul>
 *   <li>屋里的格子：头顶是墙或屋顶 → 能走；</li>
 *   <li><b>门洞、窗洞本身</b>：头顶是门框/窗框上方那截墙 → 能走；</li>
 *   <li><b>门外一步</b>：那一列上方就是天空 → 不能走，水正好停在门框；</li>
 *   <li>露天院子、露台、围墙圈：上方是天空 → 不算建筑；</li>
 *   <li>地下房间：头顶是整片地形 → 能走（与旧版一致）；</li>
 *   <li><b>楼梯井</b>：抬头是楼上的地板 → 能走，水于是上到二楼，
 *       <b>一栋两层楼一次就能整栋认出来</b>。</li>
 * </ul>
 *
 * <h2>为什么不能"从外面灌、灌不进去的算里面"（hole filling）</h2>
 * MC 的地面是没有底的。从外面灌会顺着地皮一路灌进几百格外的天然矿洞，
 * 而且没有任何天然边界能让它停下。这条路走过一次，否掉了。
 *
 * <h2>连通性：空气 6 连通</h2>
 * 只认面贴面，斜角对角不算。飞檐斗拱那种"两方块三维对角相接"的位置
 * 空气钻不过去，所以不会漏；玩家自己也撞不过一个方块宽的斜角缝，
 * 判定与体感一致。
 *
 * <h2>四条硬上限（防跑飞）</h2>
 * 体积上限 / 扩圈轮数上限 / 竖直扫描上限 / 未加载区块立即中止。
 * 最坏情况是浪费两万多格查询后报"这不是一栋楼"，
 * <b>绝不会静默算出一个巨大范围存进存档。</b>
 */
public final class BuildingScanner {

    /** 单次扫描最多认这么多格空气。 */
    public static final int MAX_CELLS = BuildingShape.MAX_CELLS;

    /** 包围盒最多外扩几轮。 */
    public static final int MAX_EXPAND = 4;

    /** 起始半径与每轮增量（半径是水平方向的格数）。 */
    private static final int BASE_RADIUS = 8;
    private static final int RADIUS_STEP = 8;

    /** 向下找地板最多几格（防从世界顶挖到基岩）。 */
    public static final int MAX_VERTICAL = 96;

    /**
     * 往上找遮盖最多几格。
     *
     * <p>与向下不同，这个值是<b>硬上限</b>而不是失败条件：房间净高超过 32 格
     * （大教堂中庭、仓库、塔楼内部）本来就不该被当成"没顶"。
     * 超过就按这个高度当有顶处理——代价是那种超高空间会被从上往下切掉一截，
     * 好过直接登记失败。
     */
    public static final int MAX_COVER = 40;

    /**
     * 屋顶/塔尖往上最多吃几格。
     *
     * <p>屋顶是"室内空腔正上方的实体"，一层就够了；给 4 是为了
     * 坡屋顶 + 脊瓦这种叠了几层的做法。
     */
    public static final int SHELL_UP = 4;

    /**
     * 屋面外挑的最大水平距离（第二圈硬边界）。
     *
     * <p>飞檐挑出 1 格是常态，挑 2~3 格是重檐/斗拱的做法。给 3 够用；
     * 再大就会伸进邻居的屋顶（两栋房子挨着建时）。
     */
    public static final int SHELL_REACH = 3;

    /**
     * 26 邻接偏移（含斜角）。
     *
     * <p>⚠ 不能用 {@code Direction.values()}：那只有 6 个轴方向。
     * 第一版就是用它当"邻接"，结果墙角、地板与墙的交线全被漏掉
     * （245 格的盒子只算出 205 格），飞檐的角对角也接不上。
     * 建筑是体素块，判邻接必须是 3×3×3 减自己。
     */
    private static final int[][] NEIGHBOR_26 = buildNeighbor26();

    private static int[][] buildNeighbor26() {
        int[][] out = new int[26][];
        int n = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dy == 0 && dz == 0) {
                        continue;
                    }
                    out[n++] = new int[]{dx, dy, dz};
                }
            }
        }
        return out;
    }

    private BuildingScanner() {
    }

    // ==========================================================
    //  结果类型
    // ==========================================================

    /**
     * 一次扫描的结果。
     *
     * @param cells    室内<b>空气</b>格（连通性判定的原始结果，也是老用例的口径）
     * @param volume   整栋楼：室内空气 ∪ 墙体/屋顶/地板/门（形状用它）
     * @param min/max  室内空气的包围盒（钳制与调试用）
     * @param yFloor   出发点下方的地板高度
     * @param yCeil    出发点上方第一道遮盖的高度（只用于提示与调试）
     */
    public record Result(List<BlockPos> cells, List<BlockPos> volume,
                         BlockPos min, BlockPos max,
                         int yFloor, int yCeil) {
        /** 室内格数。 */
        public int size() {
            return cells.size();
        }

        /** 整栋楼的格数（含墙体屋顶）。 */
        public int volumeSize() {
            return volume.size();
        }

        /** 整栋楼的包围盒。 */
        public BlockPos volumeMin() {
            BlockPos p = volume.get(0);
            for (BlockPos q : volume) {
                p = new BlockPos(Math.min(p.getX(), q.getX()),
                        Math.min(p.getY(), q.getY()), Math.min(p.getZ(), q.getZ()));
            }
            return p;
        }

        public BlockPos volumeMax() {
            BlockPos p = volume.get(0);
            for (BlockPos q : volume) {
                p = new BlockPos(Math.max(p.getX(), q.getX()),
                        Math.max(p.getY(), q.getY()), Math.max(p.getZ(), q.getZ()));
            }
            return p;
        }
    }

    /** 扫描失败原因，每种对应一句玩家看得懂的话。 */
    public enum Failure {
        /** 种子点不是自由空间（墙里/地面下）。 */
        NOT_OPEN,
        /** 竖直方向找不到地板（悬空平台 / 水面 / 半空）。 */
        NO_ROOM,
        /** 超过体积上限。 */
        TOO_BIG,
        /** 扩了 4 轮还没封住 → 头顶没有遮盖（露天 / 围墙圈地 / 空敞棚子）。 */
        NOT_ENCLOSED,
        /** 撞到未加载区块。 */
        UNLOADED
    }

    /** 成功或失败二选一。 */
    public record Outcome(@Nullable Result result, @Nullable Failure failure,
                          @Nullable BlockPos failPos) {
        public static Outcome ok(Result r) {
            return new Outcome(r, null, null);
        }

        public static Outcome fail(Failure f) {
            return new Outcome(null, f, null);
        }

        public static Outcome failAt(Failure f, BlockPos pos) {
            return new Outcome(null, f, pos);
        }

        public boolean isOk() {
            return result != null;
        }
    }

    // ==========================================================
    //  对外入口
    // ==========================================================

    /**
     * 从"玩家点到的方块 + 命中的面"扫描整栋楼（生产入口）。
     *
     * <h2>为什么不能直接拿鼠标指着的方块当种子（v0.17.7 用户实测报障）</h2>
     * 右键必然命中一个<b>有碰撞箱的方块</b>（地板、墙、屋顶）。把它当种子，
     * {@code isPassable} 一律 false ⇒ 每次都报 {@code NOT_OPEN}（"这里不是空地"），
     * 在任何地方都登记不上——这正是玩家说的"不管站在哪右键什么东西都登记不上去"。
     * 建筑内部的空间是<b>面的另一侧</b>那一格。
     *
     * <h2>为什么每个候选都要真跑一次 scan（而不是只判"有没有上下界"）</h2>
     * 第一版用 {@code clampVertical != null} 当候选门槛，结果<b>屋外空地也有天花板
     * 也有地板</b>（城市地面往上一点就是别的东西、结构区外还有真实地形），
     * 于是玩家点外墙时先选中了"屋外那一格"，扫出 {@code NOT_ENCLOSED}——
     * 反向候选根本没机会被考虑。GameTest 就是这么红出来的。
     * 现在改成：按代价顺序逐个<b>真扫</b>，第一个能扫出封闭房间的就是答案；
     * 一次点击最多 8 次扫描（正常房间几百格，几千次方块查询），
     * 相对"右键一次"的手动成本可以忽略，而且第一个就命中的占绝大多数。
     *
     * @param clicked 准星命中的方块
     * @param face    命中的面（可为 null，旧客户端或非方块命中）
     * @return 成功 = 找到这栋楼；失败 = 带最有信息量的原因（命中面那一侧的结果）
     */
    public static Outcome scanFromClick(ServerLevel level, BlockPos clicked,
                                        @Nullable Direction face) {
        Outcome firstFailure = null;
        for (BlockPos c : candidates(clicked, face)) {
            if (!isPassable(level, c)) {
                continue;
            }
            Outcome o = scan(level, c);
            if (o.isOk()) {
                return o;
            }
            if (firstFailure == null) {
                firstFailure = o;
            }
        }
        // 一个都扫不出来：优先报"命中面那侧"的原因（最贴近玩家的意图——
        // 他点外墙，就该知道"这面墙外面不是屋"或者"这空间没封住"），
        // 一个候选都站不了人（点在实心堆里）才算 NOT_OPEN。
        return firstFailure != null ? firstFailure : Outcome.failAt(Failure.NOT_OPEN, clicked);
    }

    /**
     * 候选种子格，按"玩家意图的代价"从低到高排。
     *
     * <p>顺序：命中面那侧 → 背面 → 上方 → 其余六向。
     * "背面"是给"点外墙想登记这栋楼"准备的——那是玩家最自然的动作。
     */
    private static List<BlockPos> candidates(BlockPos clicked, @Nullable Direction face) {
        List<BlockPos> list = new ArrayList<>(10);
        if (face != null) {
            list.add(clicked.relative(face));
            list.add(clicked.relative(face.getOpposite()));
        }
        list.add(clicked.above());
        for (Direction d : Direction.values()) {
            BlockPos p = clicked.relative(d);
            if (!list.contains(p)) {
                list.add(p);
            }
        }
        return list;
    }

    /**
     * 纯几何版种子推导（只判"能不能站人"，不试扫）。
     *
     * <p>给需要"只要一个格子"的调用方与测试用；生产入口是
     * {@link #scanFromClick}——它会真的扫，因此能区分"屋外空地"与"这栋楼里面"。
     *
     * @return 第一个能站人的候选；八向全实心返回 null
     */
    @Nullable
    public static BlockPos seedFromClick(ServerLevel level, BlockPos clicked,
                                         @Nullable Direction face) {
        for (BlockPos c : candidates(clicked, face)) {
            if (isPassable(level, c)) {
                return c;
            }
        }
        return null;
    }

    /** 从种子点扫描整栋楼。 */
    public static Outcome scan(ServerLevel level, BlockPos seed) {
        if (!level.hasChunkAt(seed)) {
            return Outcome.failAt(Failure.UNLOADED, seed);
        }
        if (!isPassable(level, seed)) {
            return Outcome.failAt(Failure.NOT_OPEN, seed);
        }

        int yFloor = findBaseFloor(level, seed);
        if (yFloor == Integer.MIN_VALUE) {
            return Outcome.fail(Failure.NO_ROOM);
        }
        // 出发点上方有没有东西盖着。没有 → 头顶是天空 → 这是"外面"，不是建筑。
        // 注意它**不是**扫描的竖直上限——竖直范围由"每格各自的遮盖"决定，
        // 所以楼梯井能一路通到二楼、天窗那一列自然断掉。
        int yCeil = coverOf(level, seed);
        if (yCeil == Integer.MIN_VALUE) {
            return Outcome.fail(Failure.NOT_ENCLOSED);
        }

        CoverCache cache = new CoverCache(level, yFloor + 1, yFloor + MAX_VERTICAL);

        // 从窄到宽试，第一个"没碰到人工边界"的就是答案
        for (int round = 0; round <= MAX_EXPAND; round++) {
            int radius = BASE_RADIUS + round * RADIUS_STEP;
            Outcome r = floodBounded(level, seed, yFloor, radius, cache);
            if (r.result() != null) {
                // 灌出这一层之后，还要往下穿透楼板把楼下房间并进来
                // （楼板整块、没有楼梯井时，水永远到不了楼下）。
                return drillThrough(level, cache, r, yFloor);
            }
            // 这几种不是"圈子太小"，扩大也没用，立刻上报
            if (r.failure() == Failure.UNLOADED
                    || r.failure() == Failure.TOO_BIG
                    || r.failure() == Failure.NOT_OPEN) {
                return r;
            }
            // NOT_ENCLOSED：水碰到盒子边了，扩一圈重来
        }
        return Outcome.fail(Failure.NOT_ENCLOSED);
    }

    // ==========================================================
    //  竖直：找地板 / 找遮盖
    // ==========================================================

    /**
     * 楼板（seed 脚下第一层实心）与地基（整栋楼真正的地面）的分界。
     *
     * <p>楼板一般 1 格厚，地基是地形/石板，通常会连续好几格。
     * 取 3 作为判据的下限：1 格厚的楼板穿透、2 格的夹层也穿越，
     * 3 格连续才算"到地了"。
     */
    private static final int BASE_MIN_THICKNESS = 3;

    /**
     * 找地基时最多向下穿几格"薄层"。
     *
     * <p>与 {@link #MAX_VERTICAL} 分开：那个是"一路到底"的硬上限（96），
     * 这个是"我最多愿意为了找地面再往下走多少"。给 24 够穿透
     * 阁楼+二楼+一楼+夹层这种叠法，又不会从塔顶一路探到地窖最深处。
     */
    private static final int BASE_SEARCH = 24;

    /**
     * 灌水最多能穿过多厚的"室内楼板"。
     *
     * <h2>为什么灌水必须能穿楼板（2026-11-29 用户第二次报障）</h2>
     * 灌水是 <b>6 连通</b>的，实心方块挡水。一栋两层楼、楼板整块没有楼梯井时，
     * 站在二楼点只灌得到二楼，<b>一楼整层的室内空腔压根不在结果里</b>：
     * 玩家看到的就是"只识别了我站的位置往上那一段"。
     *
     * <p>上一版只改了 {@link #findBaseFloor}（向下找地基，决定灌水下界），
     * 以为够了——<b>不够</b>。下界虽然降到了一楼地面，可水根本到不了楼板下面。
     * 当时没发现，是因为测试布景<b>自带 2×2 楼梯井</b>，水从洞口流下去了，
     * 用例一直是绿的。这是"测试布景比真实场景更友好"造出来的假绿。
     *
     * <h2>怎么区分"楼板"和"屋顶/地基"</h2>
     * 靠两条：
     * <ol>
     *   <li><b>厚度</b>：1~2 格 = 楼板；≥ {@link #BASE_MIN_THICKNESS} = 承重/地基，不穿。</li>
     *   <li><b>这块板自己头顶还有遮盖</b>：有 ⇒ 它是室内楼板（楼板上面还有别的楼/屋顶）；
     *       没有 ⇒ 它就是屋顶，穿过去就跑到露天了，必须拦住。</li>
     * </ol>
     * 第二条是关键——没有它，灌水会从屋顶钻出去，然后在外面的天空下四处蔓延，
     * 最后碰边报 {@code NOT_ENCLOSED}，把好端端的房子判成"没封住"。
     */
    private static final int PLATE_MAX_THICKNESS = 2;

    /**
     * 逐层穿透的最多轮数（一层楼算一轮）。
     *
     * <p>只是防死循环的保险丝：正常情况下"没有新格子"就停了，
     * 根本走不到这个上限。给 16 够一栋十几层的塔。
     */
    private static final int MAX_LEVELS = 16;

    /**
     * 从种子列向下找<b>整栋楼的地基</b>（不是"这一层的地板"）。
     *
     * <h2>为什么必须区分（用户 2026-11-29 实测报障）</h2>
     * 原实现 {@code findFloor} 取的是"种子列向下第一个实心方块"。
     * 那个值直接决定灌水的竖直下界 {@code yLo = yFloor + 1}，于是：
     * <ul>
     *   <li>站一楼点 → 第一道实心是<b>一楼地面</b> → 下界在地面 → 整栋 154 格；</li>
     *   <li>站二楼点 → 第一道实心是<b>二楼楼板</b> → 下界被抬到二楼 →
     *       一楼整层被砍掉，只剩 75 格。</li>
     * </ul>
     * 玩家点的是"这栋楼的一个点"，识别结果却跟着他站的高度变，这说不通。
     * 实测数字：同一栋两层楼，站一楼 154 格 / 站二楼 75 格。
     *
     * <h2>现在怎么判"地基"</h2>
     * 从种子列向下扫，把实体分成"段"：遇到厚度 ≥ {@link #BASE_MIN_THICKNESS}
     * 的连续实体段，就把它的<b>顶面</b>当地基（返回该段的最高 y）。
     * 于是：
     * <ul>
     *   <li>二楼楼板（1~2 格厚）→ 被穿透，继续往下；</li>
     *   <li>一楼地面（1 格厚，悬空楼）→ 也被穿透，继续往下到地形；
     *       <b>这是有意为之</b>：地板下面的地下空腔不进建筑，但地基要定到真正的
     *       地面，否则"地板 1 格厚 + 底下是洞"这种房子会从楼板开始算。</li>
     *   <li>地形/石板层（≥3 格）→ 定为地基。</li>
     * </ul>
     *
     * <h2>找不到厚实心怎么办</h2>
     * 退回 {@link #findFloor} 的结果（第一个实心）。这样"悬空平台靠一层 1 格厚
     * 板撑在虚空上"仍然能按老口径识别，不会因为改判据把老行为弄坏。
     *
     * @return 地基顶面的 y；{@code Integer.MIN_VALUE} = 一路下去都没实心
     */
    private static int findBaseFloor(ServerLevel level, BlockPos seed) {
        int x = seed.getX();
        int z = seed.getZ();
        int y0 = seed.getY();
        int lowBound = Math.max(y0 - MAX_VERTICAL, y0 - BASE_SEARCH);
        int firstSolid = Integer.MIN_VALUE;

        // 从种子上一格开始往下扫（种子本身是可通行的，含它也无害）
        for (int y = y0; y >= lowBound; y--) {
            BlockPos p = new BlockPos(x, y, z);
            if (!level.hasChunkAt(p)) {
                break;
            }
            if (isPassable(level, p)) {
                continue;
            }
            if (firstSolid == Integer.MIN_VALUE) {
                firstSolid = y;
            }
            // 这一格是实心，往下数连续实心有多厚
            int top = y;
            int bottom = y;
            while (bottom - 1 >= lowBound) {
                BlockPos below = new BlockPos(x, bottom - 1, z);
                if (!level.hasChunkAt(below) || isPassable(level, below)) {
                    break;
                }
                bottom--;
            }
            if (top - bottom + 1 >= BASE_MIN_THICKNESS) {
                return top; // 够厚 = 地基顶面
            }
            y = bottom; // 薄层穿透，从这一段的底部继续往下
        }
        // 一路都没碰到厚实心：退回"第一个实心"的老口径
        return firstSolid;
    }

    /**
     * 从种子列向下找第一块实心方块 = 这一层的地板。
     *
     * <p>旧版唯一的竖直锚点，现在只剩一个用途：{@link #findBaseFloor}
     * 找不到厚实心时的回退值。直接用它当"地基"会把二楼楼板当地面，
     * 导致从二楼点只认二楼（用户 2026-11-29 实测报障）。
     *
     * <p>只在<b>种子那一列</b>找，与旧版一致。地板层是唯一必须严格钳制的一层：
     * 它下面就是整片连在一起的地（或者虚空），一旦放开，外壳膨胀会顺着地皮
     * 铺满整个世界（坑 112）。多一层楼的地板由灌水自己走到时再各自向下找。
     *
     * @return 地板 y；{@code Integer.MIN_VALUE} = 一路下去都没实心（悬空/水面）
     */
    private static int findFloor(ServerLevel level, BlockPos seed) {
        int x = seed.getX();
        int z = seed.getZ();
        int y0 = seed.getY();
        for (int y = y0; y >= y0 - MAX_VERTICAL; y--) {
            BlockPos p = new BlockPos(x, y, z);
            if (!level.hasChunkAt(p)) {
                return Integer.MIN_VALUE;
            }
            if (!isPassable(level, p)) {
                return y;
            }
        }
        return Integer.MIN_VALUE;
    }

    /** 种子列正上方第一道遮盖的 y；没有返回 {@code Integer.MIN_VALUE}。 */
    private static int coverOf(ServerLevel level, BlockPos seed) {
        for (int dy = 1; dy <= MAX_COVER; dy++) {
            BlockPos p = seed.above(dy);
            if (!level.hasChunkAt(p)) {
                return Integer.MIN_VALUE;
            }
            if (isCover(level, p)) {
                return p.getY();
            }
        }
        return Integer.MIN_VALUE;
    }

    /**
     * 这一列上方 {@link #MAX_COVER} 格内有没有东西盖着。
     *
     * <p>这是整个新判据的核心：<b>"人在它底下"而不是"水漏不出去"</b>。
     *
     * <h2>为什么是"上限"而不是"失败"</h2>
     * {@code MAX_COVER} 格以内都没东西，就当作有顶。超高的大厅（教堂中庭、
     * 塔楼内部）不该因为"顶太高"被拒绝——而真正的露天（屋顶被掀掉）
     * 头顶是天空，无论扫多久都不会有遮盖，最终会在灌水碰边时被
     * {@code NOT_ENCLOSED} 拒绝。
     */
    private static boolean covered(ServerLevel level, CoverCache cache, BlockPos p) {
        return cache.coverY(p.getX(), p.getZ(), p.getY()) != Integer.MIN_VALUE;
    }

    /**
     * 按列缓存"这一列上所有能盖住人的方块"的位置。
     *
     * <h2>为什么必须存<b>整条序列</b>而不是一个值</h2>
     * 同一列的格子高度不同，上方第一道遮盖也不同：楼梯井那一列有三层地板，
     * 站在一楼抬头是二楼地板，站在二楼抬头是三楼地板。
     * 只缓存一个值会导致"二楼那一格沿用了一楼的答案"——第一版就是这么写的，
     * 逻辑上直接是错的（{@code cached > fromY} 反查在多层列上必然失效）。
     *
     * <h2>为什么按列整体算、不逐格扫</h2>
     * 灌水是逐格的，每一格都往上扫 40 格的话，一个 3000 格的房子要做
     * 12 万次方块查询。按列缓存之后总查询量与<b>列数 × 层高</b>同阶。
     *
     * <h2>缓存什么时候失效</h2>
     * 扫描期间方块不变（同一次右键内），所以整个扫描过程有效。
     * 每次 {@code scan()} 新建一个，<b>绝不跨扫描复用</b>——
     * 玩家扫一次拆一块墙再扫一次，跨扫描的缓存会给出过期答案。
     */
    private static final class CoverCache {
        private final ServerLevel level;
        /** key = (x,z) 打包；value = 该列 [yLo, yHi] 范围内所有遮盖的 y，升序。 */
        private final Map<Long, int[]> byColumn = new HashMap<>();

        /** 该列被查询的高度区间（含端点）。 */
        private final int yLo;
        private final int yHi;

        CoverCache(ServerLevel level, int yLo, int yHi) {
            this.level = level;
            this.yLo = yLo;
            this.yHi = yHi + MAX_COVER; // 最上面一格还要能往上找 MAX_COVER 格
        }

        /** 这一列在 {@code fromY} 之上 {@link #MAX_COVER} 格内的第一道遮盖；没有返回 MIN。 */
        int coverY(int x, int z, int fromY) {
            int[] covers = byColumn.computeIfAbsent(key(x, z), k -> scanColumn(x, z));
            // 二分找第一个 > fromY 的遮盖
            int lo = 0;
            int hi = covers.length - 1;
            int found = -1;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                if (covers[mid] > fromY) {
                    found = covers[mid];
                    hi = mid - 1;
                } else {
                    lo = mid + 1;
                }
            }
            if (found == -1 || found - fromY > MAX_COVER) {
                return Integer.MIN_VALUE;
            }
            return found;
        }

        private int[] scanColumn(int x, int z) {
            int[] buf = new int[8];
            int n = 0;
            for (int y = yLo; y <= yHi; y++) {
                BlockPos p = new BlockPos(x, y, z);
                if (!level.hasChunkAt(p)) {
                    continue;
                }
                if (!isCover(level, p)) {
                    continue;
                }
                if (n == buf.length) {
                    buf = java.util.Arrays.copyOf(buf, n * 2);
                }
                buf[n++] = y;
            }
            return java.util.Arrays.copyOf(buf, n);
        }

        private static long key(int x, int z) {
            return ((long) x << 32) ^ (z & 0xFFFFFFFFL);
        }
    }

    // ==========================================================
    //  水平灌水
    // ==========================================================

    private static final Direction[] HORIZONTAL = {
            Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST
    };

    /**
     * 在 {@code radius} 半径的水平盒子里灌水。
     *
     * <h2>什么叫"水碰到盒子边"</h2>
     * 水从种子出发。如果它真的灌满一栋楼，会在墙前（或门口没有遮盖处）
     * 停下，碰不到人为画的盒子边。只要碰到边，就说明这空间比盒子大
     * （或压根没封闭）——盒子白画了，该扩。
     *
     * <h2>竖直方向不再有"这一层的上下界"</h2>
     * 旧版只允许在 {@code [yFloor+1, yCeil-1]} 这一段里走，所以二层楼必须
     * 分别点两次。现在每一格的竖直邻居各自判"有没有遮盖"：
     * 楼梯井那一列抬头是楼上地板 ⇒ 能上去 ⇒ 二层自动被连进来。
     * 天窗那一列抬头是天空 ⇒ 上不去 ⇒ 洞里那几格不进建筑（这是代价）。
     */
    private static Outcome floodBounded(ServerLevel level, BlockPos seed,
                                        int yFloor, int radius, CoverCache cache) {
        int sx = seed.getX();
        int sz = seed.getZ();
        int minX = sx - radius;
        int maxX = sx + radius;
        int minZ = sz - radius;
        int maxZ = sz + radius;

        // 竖直范围只做**防跑飞**的硬夹，不再当"这一层"的语义边界。
        // 上界给足（多层楼 + 高塔），下界卡在地板上一格：地板下面的地下空腔
        // 一律不进建筑（"脚下的泥土"不算，用户 2026-11-29 明确过）。
        int yLo = yFloor + 1;
        int yHi = yFloor + MAX_VERTICAL;

        Set<Long> visited = new HashSet<>();
        List<BlockPos> cells = new ArrayList<>();
        Deque<BlockPos> queue = new ArrayDeque<>();

        BlockPos start = new BlockPos(sx, Math.max(yLo, Math.min(yHi, seed.getY())), sz);
        if (!isPassable(level, start)) {
            return Outcome.fail(Failure.NOT_OPEN);
        }
        queue.add(start);
        visited.add(start.asLong());

        while (!queue.isEmpty()) {
            BlockPos cur = queue.poll();
            cells.add(cur.immutable());
            if (cells.size() > MAX_CELLS) {
                return Outcome.fail(Failure.TOO_BIG);
            }

            // 四个水平方向
            for (Direction d : HORIZONTAL) {
                BlockPos next = cur.relative(d);
                if (!visited.add(next.asLong())) {
                    continue;
                }
                // ⚠ 顺序要紧：未加载必须先于 isPassable 判断。
                // isPassable 对未加载返回 false（当墙），那样 BFS 会静默停下，
                // 看起来像"这里就是墙"，把"区块没加载"伪装成"房间很小"——最阴的坑。
                if (!level.hasChunkAt(next)) {
                    return Outcome.failAt(Failure.UNLOADED, next);
                }
                if (!isPassable(level, next) || !covered(level, cache, next)) {
                    continue;
                }
                // 只有"能走"的格子碰到盒子边，才算空间超出盒子。
                // 墙贴着边界不算——否则四面墙正好落在框边时会被误判成没封闭。
                if (next.getX() < minX || next.getX() > maxX
                        || next.getZ() < minZ || next.getZ() > maxZ) {
                    return Outcome.fail(Failure.NOT_ENCLOSED);
                }
                queue.add(next);
            }
            // 竖直方向：楼梯井/梯子把楼层连起来的主要通道。
            // 同样要"能走 + 头顶有遮盖"，所以露天的一列上不去。
            for (int dy = -1; dy <= 1; dy += 2) {
                int ny = cur.getY() + dy;
                if (ny < yLo || ny > yHi) {
                    continue;
                }
                BlockPos next = new BlockPos(cur.getX(), ny, cur.getZ());
                if (!visited.add(next.asLong())) {
                    continue;
                }
                if (!level.hasChunkAt(next)) {
                    return Outcome.failAt(Failure.UNLOADED, next);
                }
                if (!isPassable(level, next) || !covered(level, cache, next)) {
                    continue;
                }
                queue.add(next);
            }
        }

        if (cells.isEmpty()) {
            return Outcome.fail(Failure.NO_ROOM);
        }

        BlockPos min = cells.get(0);
        BlockPos max = cells.get(0);
        for (BlockPos p : cells) {
            min = new BlockPos(Math.min(min.getX(), p.getX()),
                    Math.min(min.getY(), p.getY()),
                    Math.min(min.getZ(), p.getZ()));
            max = new BlockPos(Math.max(max.getX(), p.getX()),
                    Math.max(max.getY(), p.getY()),
                    Math.max(max.getZ(), p.getZ()));
        }
        List<BlockPos> volume = expandShell(level, cells);
        return Outcome.ok(new Result(cells, volume, min, max, yFloor, coverOf(level, seed)));
    }

    // ==========================================================
    //  楼板穿透：把上下楼层连成一栋
    // ==========================================================

    /**
     * 把一层灌水的结果扩充成整栋楼：双向穿楼板，再重算外壳与包围盒。
     *
     * <p>{@link #drillAllLevels} 只负责把上下楼层的<b>室内格</b>找出来；
     * 外壳（墙/屋顶/地板）与包围盒必须用<b>合并后的全部室内格</b>重算，
     * 否则楼下那层的墙和地板不会进形状，玩家会看到"楼上完整、楼下只有空气"。
     */
    private static Outcome drillThrough(ServerLevel level, CoverCache cache,
                                        Outcome oneLayer, int yFloor) {
        List<BlockPos> merged = drillAllLevels(level, cache,
                oneLayer.result().cells(), yFloor);
        if (merged.size() > MAX_CELLS) {
            return Outcome.fail(Failure.TOO_BIG);
        }

        BlockPos min = merged.get(0);
        BlockPos max = merged.get(0);
        for (BlockPos p : merged) {
            min = new BlockPos(Math.min(min.getX(), p.getX()),
                    Math.min(min.getY(), p.getY()),
                    Math.min(min.getZ(), p.getZ()));
            max = new BlockPos(Math.max(max.getX(), p.getX()),
                    Math.max(max.getY(), p.getY()),
                    Math.max(max.getZ(), p.getZ()));
        }
        List<BlockPos> volume = expandShell(level, merged);
        return Outcome.ok(new Result(merged, volume, min, max,
                yFloor, oneLayer.result().yCeil()));
    }

    /**
     * 一层楼至少要有这么高的净空才算"一间房"。
     *
     * <p>玩家 1.8 高，1 格高的空腔谁也进不去，那是<b>地板下的夹层</b>
     * （地板和地形之间的空隙），不是房间。用它当判据能把这类空腔挡在门外，
     * 而且不依赖方块材质——比"查是不是泥土"通用。
     */
    private static final int MIN_ROOM_HEIGHT = 2;

    /**
     * 把一层灌水的结果扩充成<b>整栋楼</b>：向上、向下逐层穿透楼板。
     *
     * <h2>为什么必须有这一步（用户 2026-11-29 第二次报障）</h2>
     * 用户原话："我站的位置高低不同，识别的区域还是不一样，依然只能识别我之上的。"
     *
     * <p>灌水是 <b>6 连通</b>的，实心方块挡水。一栋两层楼、楼板整块、
     * 没有楼梯井时，站二楼点只灌得到二楼；<b>一楼整层压根不在结果里</b>。
     *
     * <h2>为什么上一版没修好</h2>
     * 上一版只改了 {@link #findBaseFloor}（向下找地基，决定灌水的<b>下界</b>），
     * 以为降下界就够了——<b>不够</b>。下界降到了一楼地面，
     * 可水根本到不了楼板下面。当时没发现，是因为测试布景<b>自带 2×2 楼梯井</b>，
     * 水从洞口流下去了，用例一直是绿的。这是"布景比真实场景更友好"造出的假绿。
     *
     * <h2>为什么不在灌水里放开竖直穿越（试过，会出事）</h2>
     * 第一反应是在 BFS 的竖直邻居里允许"穿过 1~2 格薄板"。结果
     * {@code shellDoesNotEatTheGround} 从 245 格暴涨到 1153 格，
     * 水从屋顶钻出去，在测试区外面那片实心里到处落点。BFS 答不了
     * "穿过去那片到底是不是这栋楼"。
     *
     * <h2>现在的做法：一层一层扩，每层都要过"是不是真房间"这道闸</h2>
     * <ol>
     *   <li>拿到当前这一层的室内格；</li>
     *   <li>从上表面往上、从下表面往下，各看 1~{@link #PLATE_MAX_THICKNESS} 格实心板；</li>
     *   <li>板另一侧的空气格当种子，用<b>同一套灌水</b>灌出候选层；</li>
     *   <li><b>闸门</b>：候选层必须净高 ≥ {@link #MIN_ROOM_HEIGHT}、
     *       且水平投影与当前层有重叠。<b>这两条挡的分别是"地板下的夹层"
     *       和"顺着实心钻到楼外去"。</b></li>
     *   <li>过了就并进结果，继续下一层；不过就丢掉。</li>
     * </ol>
     * <p><b>双向</b>：站一楼能到二楼，站二楼也能到一楼——这才叫"结果与站位无关"。
     * 只做单向的话，用户站低处还是会少算。
     */
    private static List<BlockPos> drillAllLevels(ServerLevel level, CoverCache cache,
                                                 List<BlockPos> cells, int yFloor) {
        List<BlockPos> all = new ArrayList<>(cells);
        Set<Long> seen = new HashSet<>();
        for (BlockPos p : all) {
            seen.add(p.asLong());
        }

        List<BlockPos> layer = cells;
        for (int round = 0; round < MAX_LEVELS; round++) {
            List<BlockPos> next = new ArrayList<>();
            // 向上、向下各试一次
            for (int dir = 1; dir >= -1; dir -= 2) {
                List<BlockPos> seeds = plateSeeds(level, cache, layer, dir, yFloor);
                for (BlockPos s : seeds) {
                    if (seen.contains(s.asLong())) {
                        continue;
                    }
                    Outcome o = floodBounded(level, s, yFloor,
                            BASE_RADIUS + MAX_EXPAND * RADIUS_STEP, cache);
                    if (o.result() == null) {
                        continue;
                    }
                    List<BlockPos> candidate = o.result().cells();
                    if (!isRealRoom(candidate, layer)) {
                        continue; // 夹层 / 楼外的空气，不是这一栋的楼层
                    }
                    // 先整层验证通过，再整体并入，避免"并了一半才发现不合格"
                    boolean fresh = false;
                    for (BlockPos p : candidate) {
                        if (!seen.contains(p.asLong())) {
                            fresh = true;
                            break;
                        }
                    }
                    if (!fresh) {
                        continue;
                    }
                    for (BlockPos p : candidate) {
                        if (seen.add(p.asLong())) {
                            all.add(p);
                            next.add(p);
                        }
                    }
                }
            }
            if (next.isEmpty()) {
                return all; // 上下都扩不出新楼层 → 整栋认完了
            }
            layer = next;
        }
        return all;
    }

    /**
     * 候选层是不是"真房间"：净高够、而且与参照层在水平上有交集。
     *
     * <h2>两条闸门各自挡什么</h2>
     * <ul>
     *   <li><b>净高 < {@link #MIN_ROOM_HEIGHT}</b>：挡"地板下面的夹层"。
     *       实测症状：13×11 的测试区，房子地板下面那层被清成空气，
     *       灌出 194 格的 1 格高空腔，整栋从 245 格暴涨到 1153 格。
     *       那一层头顶就是房子地板，{@code covered} 判定为真，
     *       只靠"有没有遮盖"拦不住。</li>
     *   <li><b>与参照层无水平交集</b>：挡"穿出去到了楼外"。
     *       楼外的空气不会和楼上那层的水平范围重叠。</li>
     * </ul>
     *
     * @param candidate 候选层的室内格
     * @param reference 上一轮已确认的层（用来比水平投影）
     */
    private static boolean isRealRoom(List<BlockPos> candidate, List<BlockPos> reference) {
        if (candidate.isEmpty()) {
            return false;
        }
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        for (BlockPos p : candidate) {
            minY = Math.min(minY, p.getY());
            maxY = Math.max(maxY, p.getY());
        }
        if (maxY - minY + 1 < MIN_ROOM_HEIGHT) {
            return false;
        }
        // 水平投影必须有交集（房型逐层收窄是正常的，完全错开就不是同一栋）
        int cMinX = Integer.MAX_VALUE, cMaxX = Integer.MIN_VALUE;
        int cMinZ = Integer.MAX_VALUE, cMaxZ = Integer.MIN_VALUE;
        for (BlockPos p : candidate) {
            cMinX = Math.min(cMinX, p.getX());
            cMaxX = Math.max(cMaxX, p.getX());
            cMinZ = Math.min(cMinZ, p.getZ());
            cMaxZ = Math.max(cMaxZ, p.getZ());
        }
        int rMinX = Integer.MAX_VALUE, rMaxX = Integer.MIN_VALUE;
        int rMinZ = Integer.MAX_VALUE, rMaxZ = Integer.MIN_VALUE;
        for (BlockPos p : reference) {
            rMinX = Math.min(rMinX, p.getX());
            rMaxX = Math.max(rMaxX, p.getX());
            rMinZ = Math.min(rMinZ, p.getZ());
            rMaxZ = Math.max(rMaxZ, p.getZ());
        }
        return cMinX <= rMaxX && cMaxX >= rMinX && cMinZ <= rMaxZ && cMaxZ >= rMinZ;
    }

    /**
     * 在当前层的每一列上，往 {@code dir} 方向穿过 1~{@link #PLATE_MAX_THICKNESS}
     * 格楼板，收集楼板另一侧的空气格当种子。
     *
     * <p>只从<b>该列最靠外的室内格</b>出发（向上用该列最高的，向下用最低的），
     * 因为楼板就在那一格的外面。
     */
    private static List<BlockPos> plateSeeds(ServerLevel level, CoverCache cache,
                                             List<BlockPos> layer, int dir, int yFloor) {
        // 每列的最外侧室内格
        Map<Long, Integer> extreme = new HashMap<>();
        for (BlockPos p : layer) {
            long key = ((long) p.getX() << 32) ^ (p.getZ() & 0xFFFFFFFFL);
            extreme.merge(key, p.getY(), dir > 0 ? Math::max : Math::min);
        }

        // 水平投影四边内缩 1 格：墙不是楼板
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        for (BlockPos p : layer) {
            minX = Math.min(minX, p.getX());
            maxX = Math.max(maxX, p.getX());
            minZ = Math.min(minZ, p.getZ());
            maxZ = Math.max(maxZ, p.getZ());
        }

        List<BlockPos> seeds = new ArrayList<>();
        for (Map.Entry<Long, Integer> e : extreme.entrySet()) {
            int x = (int) (e.getKey() >> 32);
            int z = (int) (long) (e.getKey() & 0xFFFFFFFFL);
            if (x < minX + 1 || x > maxX - 1 || z < minZ + 1 || z > maxZ - 1) {
                continue; // 贴着墙的那一圈，楼板判断不可靠
            }
            BlockPos seed = crossPlate(level, cache, x, z, e.getValue(), dir, yFloor);
            if (seed != null) {
                seeds.add(seed);
            }
        }
        return seeds;
    }

    /**
     * 从 {@code (x,z)} 的 {@code fromY} 往 {@code dir} 方向，穿过一块楼板，
     * 返回楼板另一侧的空气格；不是楼板 / 太厚 / 对面没东西 → null。
     */
    @Nullable
    private static BlockPos crossPlate(ServerLevel level, CoverCache cache,
                                       int x, int z, int fromY, int dir, int yFloor) {
        int y = fromY;
        int thickness = 0;
        int limit = dir > 0 ? fromY + MAX_VERTICAL : yFloor;
        while (true) {
            int probeY = y + dir;
            if (dir > 0 ? probeY > limit : probeY <= limit) {
                return null;
            }
            BlockPos probe = new BlockPos(x, probeY, z);
            if (!level.hasChunkAt(probe)) {
                return null;
            }
            if (isPassable(level, probe)) {
                return null; // 这一列本来就通着（楼梯井），交给正常灌水
            }
            thickness++;
            if (thickness > PLATE_MAX_THICKNESS) {
                return null; // 太厚：承重墙 / 地基 / 屋顶，不是楼板
            }
            y = probeY;

            BlockPos landing = new BlockPos(x, y + dir, z);
            if (dir < 0 && landing.getY() <= yFloor) {
                return null;
            }
            if (!level.hasChunkAt(landing) || !isPassable(level, landing)) {
                continue; // 继续往同一方向看有没有更外一层
            }
            return landing;
        }
    }

    // ==========================================================
    //  外壳膨胀：把墙体、屋顶、飞檐、门算进来
    // ==========================================================

    /**
     * 从室内空气格出发，吸收相邻的构件方块，得到<b>整栋楼</b>的体积。
     *
     * <h2>为什么必须有这一步（用户实测报障）</h2>
     * 灌水只认空气，得到的是"室内空腔"。玩家看到的暖黄区域因此是屋里那一坨，
     * 而他要的是"整个一栋楼"——墙、屋顶、飞檐都算（用户原话：
     * "建筑应该是一个有墙有屋顶有地板的结构"）。
     *
     * <h2>为什么不能"再跑一遍实体连通"了事</h2>
     * MC 的地面是连成一片的。从墙脚往外做实体连通，会顺着地基把整块地皮、
     * 再顺着地皮把邻屋和山体全吃进来，跟当初否掉的"外部灌水"是同一个坑。
     *
     * <h2>第一版的错误：按"路径步数"给预算（GameTest 当场打红）</h2>
     * 曾写成"这个高度允许的水平步数，逐格传递"。结果是<b>斜向移动几乎免费</b>
     * ——往上爬一格再横走一格算 1 步，外壳于是顺着台阶/坡面一路往上爬，
     * 把墙外的地形整个吃进来（实测：245 格的盒子算成 345 格）。
     * 放进游戏就是"顺着山坡把山吃掉"。<b>路径预算扛不住地形，只能靠几何夹取。</b>
     *
     * <h2>现在的规则：有界 26 连通 + 两层边界</h2>
     * <ol>
     *   <li><b>种子</b>：与<b>某个室内空腔格</b> 26 邻接的实体（墙、地板、屋顶、门）。
     *       室内格必定落在房子包围盒里，所以种子天然夹在房子里。</li>
     *   <li><b>连通</b>：在种子之间做 26 连通，覆盖 2~3 格厚的墙、坡屋顶、
     *       挑出的飞檐（屋檐与墙常常只有角对角相接，所以必须 26 而不是 6）。</li>
     *   <li><b>边界一（默认）</b>：{@code 室内包围盒水平 ± SHELL_REACH}、
     *       竖直 {@code [yBottom - 1, yTop + SHELL_UP]}。跑不出房子周围几格。</li>
     *   <li><b>边界二（地板层收紧）</b>：{@code y == yBottom-1} 那一层只许待在
     *       {@code 室内投影 ± 1}。这一层外面就是整片连在一起的地面，
     *       不收紧就会顺着地皮铺满整个世界——这是最危险的一层。</li>
     * </ol>
     *
     * <h2>树叶不算墙体</h2>
     * 贴着墙长的一棵树，按实体膨胀会被吃进轮廓。树叶一眼不是建筑，直接跳过；
     * 原木留着（柱子、梁、椽子都可能用原木）。
     *
     * @return 室内格 ∪ 吸收到的构件格（顺序：先室内，外壳追加在后）
     */
    private static List<BlockPos> expandShell(ServerLevel level, List<BlockPos> interior) {
        int yAnchor = Integer.MAX_VALUE;
        int yTop = Integer.MIN_VALUE;
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (BlockPos p : interior) {
            yAnchor = Math.min(yAnchor, p.getY());
            yTop = Math.max(yTop, p.getY());
            minX = Math.min(minX, p.getX());
            maxX = Math.max(maxX, p.getX());
            minZ = Math.min(minZ, p.getZ());
            maxZ = Math.max(maxZ, p.getZ());
        }
        int yFloor = yAnchor - 1;
        int yCeilMax = yTop + SHELL_UP;

        // 外壳的世界边界：室内包围盒水平各外扩 SHELL_REACH，竖直只到屋面
        final int limMinX = minX - SHELL_REACH;
        final int limMaxX = maxX + SHELL_REACH;
        final int limMinZ = minZ - SHELL_REACH;
        final int limMaxZ = maxZ + SHELL_REACH;

        // 地板层专用边界：只许待在室内投影外扩 1 格以内。
        // 这一层外面就是整块连片的地面，一旦放开就会顺着地皮铺满整个 world。
        final int floorMinX = minX - 1;
        final int floorMaxX = maxX + 1;
        final int floorMinZ = minZ - 1;
        final int floorMaxZ = maxZ + 1;

        Set<Long> inside = new HashSet<>();
        for (BlockPos p : interior) {
            inside.add(p.asLong());
        }
        List<BlockPos> out = new ArrayList<>(interior);
        Set<Long> taken = new HashSet<>(inside);
        Deque<BlockPos> queue = new ArrayDeque<>();

        // 种子：与室内空腔 26 邻接的构件（墙、地板、屋顶、门）
        for (BlockPos air : interior) {
            for (int[] d : NEIGHBOR_26) {
                BlockPos next = new BlockPos(air.getX() + d[0], air.getY() + d[1],
                        air.getZ() + d[2]);
                if (next.getY() < yFloor || next.getY() > yCeilMax) {
                    continue;
                }
                if (!withinBound(next, yFloor, limMinX, limMaxX, limMinZ, limMaxZ,
                        floorMinX, floorMaxX, floorMinZ, floorMaxZ)) {
                    continue;
                }
                long key = next.asLong();
                if (!taken.add(key)) {
                    continue; // 已处理过（室内 / 已收 / 已判过不是构件）
                }
                if (!isShellMaterial(level, next)) {
                    continue; // 空腔或树叶：不进体积
                }
                out.add(next.immutable());
                queue.add(next.immutable());
            }
        }

        // 在有界盒里做 26 连通：墙厚 2~3、坡屋顶、飞檐都靠这一步接上
        while (!queue.isEmpty()) {
            BlockPos cur = queue.poll();
            for (int[] d : NEIGHBOR_26) {
                BlockPos next = new BlockPos(cur.getX() + d[0], cur.getY() + d[1],
                        cur.getZ() + d[2]);
                if (next.getY() < yFloor || next.getY() > yCeilMax) {
                    continue;
                }
                if (!withinBound(next, yFloor, limMinX, limMaxX, limMinZ, limMaxZ,
                        floorMinX, floorMaxX, floorMinZ, floorMaxZ)) {
                    continue;
                }
                long key = next.asLong();
                if (!taken.add(key)) {
                    continue;
                }
                if (!isShellMaterial(level, next)) {
                    continue;
                }
                out.add(next.immutable());
                if (out.size() > MAX_CELLS) {
                    return interior; // 膨胀失控：绝不给玩家一个巨形状
                }
                queue.add(next.immutable());
            }
        }
        return out;
    }

    /**
     * 这一格在不在外壳的搜索范围内。
     *
     * <p>两层边界：默认用"室内包围盒 ± {@link #SHELL_REACH}"；
     * 到地板层（{@code y == yFloor}）换成更紧的"室内投影 ± 1"。
     * 地板层是最危险的一层——它外面就是整片连在一起的地面，
     * 只有把这一层的横向范围压到墙脚，才可能不顺着地皮铺出去。
     */
    private static boolean withinBound(BlockPos p, int yFloor,
                                       int limMinX, int limMaxX, int limMinZ, int limMaxZ,
                                       int floorMinX, int floorMaxX,
                                       int floorMinZ, int floorMaxZ) {
        if (p.getY() == yFloor) {
            return p.getX() >= floorMinX && p.getX() <= floorMaxX
                    && p.getZ() >= floorMinZ && p.getZ() <= floorMaxZ;
        }
        return p.getX() >= limMinX && p.getX() <= limMaxX
                && p.getZ() >= limMinZ && p.getZ() <= limMaxZ;
    }

    /**
     * 这一格能不能算"建筑的一部分"：实体或门，不是树叶，不是未加载。
     *
     * <h2>为什么要单独放行门</h2>
     * 门在 v0.17.8 之前一律当墙（{@link #isPassable} 里 {@code OPEN}
     * 属性直接 return false）。新判据下门是<b>可通行的通道</b>，
     * 于是它不再"挡住水"，必须靠这条单独被收进形状——否则贴着地面的门
     * 会在建筑里留两个洞。
     *
     * <p>活板门与栅栏门同理：它们也是"打开就没了"的构件，
     * 语义上属于建筑，必须算进体积。
     */
    private static boolean isShellMaterial(ServerLevel level, BlockPos pos) {
        if (!level.hasChunkAt(pos)) {
            return false;
        }
        if (isPassable(level, pos) && !isBuildingPart(level, pos)) {
            return false; // 空腔、纯装饰（可通行且不是构件）
        }
        BlockState state = level.getBlockState(pos);
        return !state.is(net.minecraft.tags.BlockTags.LEAVES);
    }

    // ==========================================================
    //  方块判定
    // ==========================================================

    /**
     * 这一格是否"玩家能穿过去"。
     *
     * <h2>为什么不用 {@code isAir()}</h2>
     * 火把、地毯、告示牌、藤蔓这些方块玩家能穿过，但它们不是空气。
     * 用碰撞箱 {@code isEmpty()} 判定，和玩家实际体感一致。
     *
     * <h2>门在 v0.17.9 改为可通行（原来一律当墙）</h2>
     * 旧版把门当墙，理由是"人走了门没关会让同一栋楼时对时错"。
     * 新判据下这个理由消失了：可通行与否已经不影响"能不能认出这栋楼"
     * ——门外一步没有遮盖，水自然会停下。而门当墙会带来一个严重问题：
     * <b>同一层被门隔开的两个房间会被认成两栋楼</b>（大屋子多小房间的场景）。
     * 相反，门<b>开着的</b>时候如果还当墙，就会出现"关门是一栋、
     * 开门是两栋"的不一致，那才是真正的时对时错。
     *
     * <p>门仍然会被 {@link #isShellMaterial} 单独收进形状，所以不会留洞。
     */
    public static boolean isPassable(ServerLevel level, BlockPos pos) {
        if (!level.hasChunkAt(pos)) {
            return false;
        }
        BlockState state = level.getBlockState(pos);
        if (state.isAir()) {
            return true;
        }
        // 门 / 活板门 / 栅栏门：打开状态下一律可通行；关闭状态看碰撞箱
        if (state.getBlock() instanceof DoorBlock
                || state.getBlock() instanceof TrapDoorBlock) {
            return state.hasProperty(BlockStateProperties.OPEN)
                    && state.getValue(BlockStateProperties.OPEN);
        }
        if (state.hasProperty(BlockStateProperties.OPEN)
                && state.getBlock() instanceof net.minecraft.world.level.block.FenceGateBlock) {
            return state.getValue(BlockStateProperties.OPEN);
        }
        return state.getCollisionShape(level, pos).isEmpty();
    }

    /**
     * 这一格算不算"建筑的构件"（可以进体积，即便它可通行）。
     *
     * <p>目前只有门类。开着的门、活板门、栅栏门碰撞箱是空的，
     * 但它们显然属于房子，不进体积就会在墙上留两个格子的洞。
     *
     * <h2>⚠ 实践经验：这段放行在现有用例下测不出差异</h2>
     * 2026-11-29 反向验证时发现，把这段删掉<b>没有一条用例变红</b>。
     * 原因是门开着时那两格本身就会被灌成"室内空气"，室内格本来就在
     * {@code volume} 里；关着时它有碰撞箱，走的是 <b>非</b>可通行分支。
     * 两条路径都绕过了这段。
     *
     * <p><b>仍然保留</b>：只有一种情形它会生效——门开着、且门那一格
     * 因某个几何原因没被灌进来（比如门两侧都不可达）。现实中很难构造。
     * 保留它是为了防止"以后改了灌水逻辑、门突然漏掉"这种回归，
     * <b>但它当前没有用例保护</b>，改动这里时别以为它有测试兜着。
     */
    private static boolean isBuildingPart(ServerLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        return state.getBlock() instanceof DoorBlock
                || state.getBlock() instanceof TrapDoorBlock
                || state.getBlock() instanceof net.minecraft.world.level.block.FenceGateBlock;
    }

    /**
     * 这一格能不能"盖住下面的人"：有碰撞箱、不是树叶、不是水。
     *
     * <h2>为什么树叶不算遮盖</h2>
     * 树冠底下能站人，但"在树荫下"不是"在屋里"。树叶直接放行，
     * 否则一棵大树下会凭空多出一片"建筑"。
     *
     * <h2>为什么液体也不算</h2>
     * 水没有碰撞箱，玩家能游进去——而且"站在水底"显然不该算有顶。
     */
    private static boolean isCover(ServerLevel level, BlockPos pos) {
        if (!level.hasChunkAt(pos)) {
            return false;
        }
        BlockState state = level.getBlockState(pos);
        if (state.isAir()) {
            return false;
        }
        if (state.is(net.minecraft.tags.BlockTags.LEAVES)) {
            return false;
        }
        if (!state.getFluidState().isEmpty()) {
            return false;
        }
        // 门开着时碰撞箱是空的，但门框上方那一截仍是门——门本身算遮盖。
        // ⚠ 同 isBuildingPart 的说明：这段在当前用例下也测不出差异
        // （门外一步通常抬头就是天空，本来就走不出去）。
        if (isBuildingPart(level, pos)) {
            return true;
        }
        return !state.getCollisionShape(level, pos).isEmpty();
    }
}