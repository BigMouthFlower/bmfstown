package com.bmf.bmfstown.client;

import com.bmf.bmfstown.network.ModNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * 建筑登记的客户端镜像：会话状态 + 预览格子 + 编辑面板状态 + 框选锚点。
 *
 * <h2>为什么单独一个类而不塞进 TownWandClient</h2>
 * 魔杖那套是"选两个角画盒子"，建筑这套是"画几百个格子"，
 * 两者数据形态和渲染方式完全不同。混在一起会让那个已经 530 行的类
 * 更难读，而且魔杖的批次管理（ZoneOutliner）是按"盒"设计的，
 * 塞体素进去要改动它的核心。这里自己开一批，互不干扰。
 *
 * <h2>只画外壳格</h2>
 * 服务端已经筛过外壳（{@link com.bmf.bmfstown.town.BuildingShape#shellCells()}），
 * 客户端拿到的是几百个格子。逐个画小盒比画一整块半透明要清楚得多——
 * 玩家看到的是"建筑的形状"，这正是他要确认的东西。
 *
 * <h2>本类只读、不改行为</h2>
 * 模式、工作集、撤销全部由服务端算，这里只是<b>镜像</b>。
 * 唯一的本地状态是 {@link #firstCorner}——它纯粹是橡皮筋预览的锚点，
 * 没有权威含义（两个角在第二次点击时一起发给服务端）。
 */
public final class BuildingPreviewClient {

    /** 会话状态（服务端同步）。 */
    private static volatile boolean sessionActive;
    private static volatile String sessionTownId = "";
    private static long sessionAt;

    /**
     * 当前编辑模式（服务端权威）。
     *
     * <p>客户端<b>不自己改</b>这个值：切模式要先发请求，等服务端同步回来。
     * 自己改的话，丢包就是"面板说在擦、实际在加"。
     */
    private static volatile byte mode = ModNetworking.BuildingSessionSyncPayload.MODE_AUTO;

    /** 编辑面板状态（格数 / 尺寸 / 操作行）。 */
    private static volatile int editCellCount;
    private static volatile String editSizeText = "";
    private static volatile List<String> editOpLines = List.of();

    /**
     * 编辑会话里的<b>原建筑名</b>（{@code null} / 空 = 这次是新建）。
     *
     * <p>为什么客户端要存一份：命名屏要<b>预填</b>。玩家点「编辑」是为了
     * 补个描述或者改两个错字，不该让他重新敲一遍名字。
     */
    @Nullable
    private static volatile String editingName;

    /** 编辑会话里的<b>原描述</b>（新建时为空串）；命名屏预填用。 */
    private static volatile String editingStory = "";

    /** 预览格子（packed pos）。 */
    private static volatile long[] shellCells = new long[0];
    private static volatile int cellCount;
    private static volatile String sizeText = "";

    /**
     * 手动框选的第一角（客户端临时锚点，{@code null} = 还没定）。
     *
     * <h2>为什么不发服务端</h2>
     * 它只是画橡皮筋用的。发上去一旦丢包，就会出现"服务端有锚点、客户端没有"，
     * 玩家的下一次点击被理解成第二角——框出来一个莫名其妙的东西。
     * 第二次点击时 A、B 一起发，这个字段就没有存在的必要了。
     */
    @Nullable
    private static volatile BlockPos firstCorner;

    /** 上一次框选的两个端点（{@link #advanceCorner} 成框时填，发完包就不再被读）。 */
    @Nullable
    private static volatile BlockPos pendingA;
    @Nullable
    private static volatile BlockPos pendingB;

    /** 会话超时兜底：服务端 300 秒，客户端留同一档。 */
    private static final long EXPIRE_MS = 300_000L;

    private BuildingPreviewClient() {
    }

    // ==========================================================
    //  状态
    // ==========================================================

    public static void setSession(boolean active, String townId) {
        setSession(active, townId, ModNetworking.BuildingSessionSyncPayload.MODE_AUTO);
    }

    public static void setSession(boolean active, String townId, byte newMode) {
        sessionActive = active;
        sessionTownId = active ? townId : "";
        sessionAt = System.currentTimeMillis();
        if (active) {
            mode = newMode;
        } else {
            clear();
            mode = ModNetworking.BuildingSessionSyncPayload.MODE_AUTO;
            editCellCount = 0;
            editSizeText = "";
            editOpLines = List.of();
            editingName = null;
            editingStory = "";
        }
    }

    /**
     * 服务端推来的"正在编辑的已有建筑"的身份（名字 + 旧描述）。
     *
     * <p>空名 = 新建。{@link #setSession(boolean, String, byte)} 关会话时
     * 会把它清掉——否则下一次登记会把上一栋楼的名字预填进命名屏。
     */
    public static void setEditingIdentity(@Nullable String name, @Nullable String story) {
        editingName = name == null || name.isEmpty() ? null : name;
        editingStory = story == null ? "" : story;
    }

    /** 编辑会话中的原建筑名；{@code null} = 这次是新建。 */
    @Nullable
    public static String editingName() {
        return editingName;
    }

    /** 编辑会话中的原描述（新建时为空串）。 */
    public static String editingStory() {
        return editingStory;
    }

    public static boolean isSessionActive() {
        return sessionActive
                && System.currentTimeMillis() - sessionAt < EXPIRE_MS;
    }

    /** 会话已经开了多久（毫秒）。HUD 用它决定还显不显示新手提示。 */
    public static long sessionAgeMs() {
        return sessionActive ? Math.max(0L, System.currentTimeMillis() - sessionAt) : 0L;
    }

    public static String sessionTownId() {
        return isSessionActive() ? sessionTownId : "";
    }

    public static byte mode() {
        return mode;
    }

    /** 手动模式才有"框"这个动作。 */
    public static boolean isBoxMode() {
        return mode != ModNetworking.BuildingSessionSyncPayload.MODE_AUTO;
    }

    public static boolean isEraseMode() {
        return mode == ModNetworking.BuildingSessionSyncPayload.MODE_SUB;
    }

    /** 面板数据。 */
    public static int editCellCount() {
        return editCellCount;
    }

    public static String editSizeText() {
        return editSizeText;
    }

    public static List<String> editOpLines() {
        return editOpLines;
    }

    public static void setEditState(String townId, byte newMode, int count,
                                    String size, List<String> opLines) {
        mode = newMode;
        editCellCount = count;
        editSizeText = size == null ? "" : size;
        editOpLines = opLines == null ? List.of() : List.copyOf(opLines);
        if (sessionActive) {
            sessionAt = System.currentTimeMillis();
        }
        // 面板上的工作集/操作记录变了，屏幕必须立刻重画。
        // 不刷新的话，玩家框完一个盒子回到手册，看到的还是框之前的数字——
        // 会以为这次操作丢了。
        com.bmf.bmfstown.client.TownHandbookScreen screen =
                com.bmf.bmfstown.client.TownHandbookClient.openScreenRef();
        if (screen != null) {
            screen.refresh();
        }
    }

    /**
     * 写入一次预览结果。
     *
     * <h2>为什么这里也要续期（v0.17.7）</h2>
     * 服务端每次扫描都续期，客户端如果只补 {@code sessionAt} 在"开启会话"那一瞬间，
     * 两边就会错开：玩家连续扫描五分钟后，服务端还活着，客户端却早就认为过期了——
     * 于是右键不再被拦（原版开手册），而服务端 {@code TownHandbookItem.use}
     * 仍然 pass，一次点击既不开手册也不扫描，<b>看起来就是彻底卡死</b>。
     */
    public static void set(long[] cells, int count, String size) {
        shellCells = cells == null ? new long[0] : cells;
        cellCount = count;
        sizeText = size == null ? "" : size;
        if (sessionActive) {
            sessionAt = System.currentTimeMillis();
        }
    }

    public static void clear() {
        shellCells = new long[0];
        cellCount = 0;
        sizeText = "";
        firstCorner = null;
    }

    public static boolean hasPreview() {
        return shellCells.length > 0;
    }

    public static long[] cells() {
        return shellCells;
    }

    public static int cellCount() {
        return cellCount;
    }

    public static String sizeText() {
        return sizeText;
    }

    // ==========================================================
    //  框选锚点
    // ==========================================================

    /**
     * 处理一次"定角"：没有锚点就设锚点并返回 false；
     * 有锚点就说明这是第二角，返回 true（调用方该发框选包了）。
     *
     * <p>放进这个类而不是散在事件处理里，是为了让"点一下定角、点两下成框"
     * 这条状态机<b>只有一处</b>。写两遍的地方，改一处忘另一处，
     * 玩家就会遇到"框了但没发出去"。
     *
     * <p><b>第一个点存在 {@link #pendingA}，第二个存在 {@link #pendingB}，
     * 然后清掉 {@link #firstCorner}。</b>调用方拿 A、B 发包，发完本类
     * 就不该再留任何"正在框"的痕迹——否则下一次点击会被当成第二角，
     * 框出一个从上次那儿延伸过来的怪东西。
     */
    public static boolean advanceCorner(BlockPos pos) {
        BlockPos first = firstCorner;
        if (first == null) {
            firstCorner = pos;
            pendingA = pos;
            pendingB = null;
            return false;
        }
        firstCorner = null;
        pendingB = pos;
        return true;
    }

    /** 上一次框选的第一角（{@link #advanceCorner} 返回 true 时有效）。 */
    @Nullable
    public static BlockPos pendingA() {
        return pendingA;
    }

    /** 上一次框选的第二角（同上）。 */
    @Nullable
    public static BlockPos pendingB() {
        return pendingB;
    }

    @Nullable
    public static BlockPos firstCorner() {
        return firstCorner;
    }

    /** 有锚点才有橡皮筋。 */
    public static boolean hasAnchor() {
        return firstCorner != null;
    }

    public static void clearAnchor() {
        firstCorner = null;
    }

    /**
     * 锚点 + 准星格 → 当前橡皮筋的包围盒（画预览用）。
     * 任一端都没有返回 null。
     */
    @Nullable
    public static AABB rubberBand(@Nullable BlockPos aimed) {
        BlockPos a = firstCorner;
        if (a == null || aimed == null) {
            return null;
        }
        return new AABB(
                Math.min(a.getX(), aimed.getX()),
                Math.min(a.getY(), aimed.getY()),
                Math.min(a.getZ(), aimed.getZ()),
                Math.max(a.getX(), aimed.getX()) + 1,
                Math.max(a.getY(), aimed.getY()) + 1,
                Math.max(a.getZ(), aimed.getZ()) + 1);
    }

    /** 橡皮筋按格统计的体积，面板上显示"这个框有多少格"用。 */
    public static int rubberBandVolume(@Nullable BlockPos aimed) {
        BlockPos a = firstCorner;
        if (a == null || aimed == null) {
            return 0;
        }
        return (Math.abs(a.getX() - aimed.getX()) + 1)
                * (Math.abs(a.getY() - aimed.getY()) + 1)
                * (Math.abs(a.getZ() - aimed.getZ()) + 1);
    }

    // ==========================================================
    //  查询
    // ==========================================================

    /**
     * 全部格子的包围盒（给 HUD 或光圈定位用）。
     * 空预览返回 null。
     */
    public static AABB bounds() {
        long[] cells = shellCells;
        if (cells.length == 0) {
            return null;
        }
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, minZ = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
        for (long p : cells) {
            BlockPos pos = BlockPos.of(p);
            minX = Math.min(minX, pos.getX());
            minY = Math.min(minY, pos.getY());
            minZ = Math.min(minZ, pos.getZ());
            maxX = Math.max(maxX, pos.getX() + 1);
            maxY = Math.max(maxY, pos.getY() + 1);
            maxZ = Math.max(maxZ, pos.getZ() + 1);
        }
        return new AABB(minX, minY, minZ, maxX, maxY, maxZ);
    }

    /** 供测试/调试：当前预览的格数。 */
    public static int previewCellCount() {
        return shellCells.length;
    }

    /** 供测试/调试：把预览还原成坐标表。 */
    public static List<BlockPos> previewPositions() {
        List<BlockPos> out = new ArrayList<>(shellCells.length);
        for (long p : shellCells) {
            out.add(BlockPos.of(p));
        }
        return out;
    }
}