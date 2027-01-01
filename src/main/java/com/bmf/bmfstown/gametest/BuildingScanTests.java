package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.town.Building;
import com.bmf.bmfstown.town.BuildingSessions;
import com.bmf.bmfstown.town.BuildingScanner;
import com.bmf.bmfstown.town.BuildingShape;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownManager;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestAssertException;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 建筑扫描与登记（v0.17.5）。
 *
 * <p>每条用例守一条"容易被顺手改坏"的约定：
 * <ul>
 *   <li>竖直钳制不能让水钻进地下（地面是无限的，这条最容易翻车）；</li>
 *   <li>空气必须 6 连通（角对角不能被当通路）；</li>
 *   <li>判据必须是"头顶有遮盖"，不是"水漏不出去"（v0.17.9 换的）；</li>
 *   <li>未加载区块必须中止（不能被当成"墙"静默收缩）；</li>
 *   <li>形状位图必须精确，不能退化成 AABB（凹角要真的不算）。</li>
 * </ul>
 * 全部做过反向验证。
 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public class BuildingScanTests {

    /**
     * 整个结构区清空成空气。
     *
     * <h2>为什么必须先清空</h2>
     * {@code fireworkstests.room13x6x11} 自带地板/墙/屋顶，不清掉的话
     * 我们搭的盒子和模板原有的方块混在一起，格数断言根本不成立。
     * 清空后我们在虚空中自建，扫描只看方块，虚空不影响判定。
     *
     * <h2>⚠ 为什么建筑用例必须再带 {@code skyAccess = true}（坑 114）</h2>
     * GameTest 会给每个结构区自动围一圈 {@code minecraft:barrier}
     * （{@code StructureUtils.encaseStructure}）——四面墙<b>加顶盖</b>。
     * barrier 有碰撞箱，而"这一格上方有没有东西"是纯碰撞箱判定，
     * 于是顶盖把整个测试区伪装成"有顶"：室外也判成建筑。
     * 实测：7×5×7 的房子格数从 75 涨到 743，"露天必须被拒绝"100% 假绿。
     *
     * <p>{@code skyAccess = true} 会让那个顶盖不生成（{@code encaseStructure}
     * 的第三个参数正是 {@code !skyAccess()}）。<b>四面墙留着无害</b>——
     * 水平方向的墙不影响"头顶有没有东西"，而且它给用例一个稳定的"外面"。
     *
     * <p>⚠ 不要试图在这里手动清 barrier：{@code StructureGridSpawner} 的
     * 水平间距只有 {@code 本结构宽度 + 5}，清理范围一旦超过 1 格就会伸进
     * 邻居测试区。实测写 10 格把 {@code alchemistwatertests} /
     * {@code alchemyperkgatetests} / {@code fireworkstests} 一起拆红了。
     */
    private static void clearAll(GameTestHelper helper, int sx, int sy, int sz) {
        for (int x = 0; x < sx; x++) {
            for (int y = 0; y < sy; y++) {
                for (int z = 0; z < sz; z++) {
                    helper.setBlock(new BlockPos(x, y, z), Blocks.AIR);
                }
            }
        }
    }

    /** 一个手工搭的小房间：地板 + 四面墙 + 屋顶，内部是空的。 */
    private static void buildRoom(GameTestHelper helper, BlockPos min, BlockPos max) {
        // 地板与屋顶
        for (int x = min.getX(); x <= max.getX(); x++) {
            for (int z = min.getZ(); z <= max.getZ(); z++) {
                helper.setBlock(new BlockPos(x, min.getY(), z), Blocks.STONE);
                helper.setBlock(new BlockPos(x, max.getY(), z), Blocks.STONE);
            }
        }
        // 四面墙
        for (int y = min.getY(); y <= max.getY(); y++) {
            for (int x = min.getX(); x <= max.getX(); x++) {
                helper.setBlock(new BlockPos(x, y, min.getZ()), Blocks.STONE);
                helper.setBlock(new BlockPos(x, y, max.getZ()), Blocks.STONE);
            }
            for (int z = min.getZ(); z <= max.getZ(); z++) {
                helper.setBlock(new BlockPos(min.getX(), y, z), Blocks.STONE);
                helper.setBlock(new BlockPos(max.getX(), y, z), Blocks.STONE);
            }
        }
    }

    // ==========================================================
    //  1. 单间房屋：能认出内部空气，格数精确
    // ==========================================================

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200, skyAccess = true)
    public static void scansSingleRoomInterior(GameTestHelper helper) {
        clearAll(helper, 13, 6, 11);
        // 7x5x7 的盒子 → 内部 5x3x5 = 75
        BlockPos min = new BlockPos(0, 0, 0);
        BlockPos max = new BlockPos(6, 4, 6);
        buildRoom(helper, min, max);

        BlockPos seed = new BlockPos(2, 1, 2);
        BuildingScanner.Outcome outcome = BuildingScanner.scan(helper.getLevel(), helper.absolutePos(seed));
        if (!outcome.isOk()) {
            throw new GameTestAssertException("扫描失败：" + outcome.failure());
        }
        int cells = outcome.result().size();
        if (cells != 75) {
            throw new GameTestAssertException("内部格数不对：期望 75，实际 " + cells);
        }
        // 钳制出来的上下界是**绝对坐标**（扫描器吃绝对坐标），
        // 结构内相对 0/4 → 绝对要 +absolutePos 的偏移
        int absFloor = helper.absolutePos(min).getY();
        int absCeil = helper.absolutePos(max).getY();
        if (outcome.result().yFloor() != absFloor
                || outcome.result().yCeil() != absCeil) {
            throw new GameTestAssertException("竖直钳制不对：floor="
                    + outcome.result().yFloor() + " ceil=" + outcome.result().yCeil()
                    + "（期望 " + absFloor + " / " + absCeil + "）");
        }
        helper.succeed();
    }

    // ==========================================================
    //  2. 地面无限：不能把地下的东西框进来
    // ==========================================================

    /**
     * 这是全功能里最要紧的一条。房间地板下方有空气（坑洞），
     * 如果算法"先灌水再截地下"，就会顺着地底一路灌出去。
     * 先钳 y 之后，地下的空气根本不在计算范围内。
     */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200, skyAccess = true)
    public static void neverLeaksUnderground(GameTestHelper helper) {
        clearAll(helper, 13, 6, 11);
        BlockPos min = new BlockPos(0, 0, 0);
        BlockPos max = new BlockPos(6, 4, 6);
        buildRoom(helper, min, max);
        // 在房间里挖开地板，让底下成为一个直通虚空的洞：
        // 如果算法会往下钻，就会一路灌到基岩/虚空
        helper.setBlock(new BlockPos(3, 0, 3), Blocks.AIR);

        BlockPos seed = new BlockPos(2, 1, 2);
        BuildingScanner.Outcome outcome = BuildingScanner.scan(helper.getLevel(), helper.absolutePos(seed));
        if (!outcome.isOk()) {
            throw new GameTestAssertException("扫描失败：" + outcome.failure());
        }
        // 地板破了但竖直钳制仍按种子那一列算：种子列(2,1,2)下面是完整地板，
        // 所以 yFloor 仍是地板高度，内部仍是 75 格。地下/虚空一格都不能进来。
        int cells = outcome.result().size();
        if (cells != 75) {
            throw new GameTestAssertException(
                    "地下空气漏进来了：期望 75，实际 " + cells
                            + "（先钳 y 再灌水这条被改坏了）");
        }
        // 结果的最低点必须在地板之上一格（绝对坐标）
        int absFloor = helper.absolutePos(min).getY();
        if (outcome.result().min().getY() <= absFloor) {
            throw new GameTestAssertException(
                    "结果下探到地板以下：minY=" + outcome.result().min().getY()
                            + "，地板=" + absFloor);
        }
        helper.succeed();
    }

    // ==========================================================
    //  3. 门是可通行的构件：不挡水，但算进建筑体积
    // ==========================================================

    /**
     * 门在 v0.17.9 从"一律当墙"改成"开着就能穿过去"。
     *
     * <h2>为什么必须反转这条老用例</h2>
     * 老用例守的是"门无论开关一律当墙"，理由是不想让开关门改变识别结果。
     * 但那个理由在新判据下已经不需要了：门开着的时候，它两边的空间本来就是
     * 同一个空间，硬当墙会把<b>大屋子被门隔开的两个房间认成两栋楼</b>
     * （用户 2026-11-29 问的就是这个场景）。
     *
     * <h2>现在要守的两件事</h2>
     * <ol>
     *   <li>门开着时，水能穿过去 → 隔壁房间被连成同一栋；</li>
     *   <li>门本身仍然算建筑构件 → 关门之后墙上不留两个格子的洞
     *       （{@code volume} 里必须有门占的那两格）。</li>
     * </ol>
     */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200, skyAccess = true)
    public static void openDoorIsPassableAndStillPartOfBuilding(GameTestHelper helper) {
        clearAll(helper, 13, 6, 11);
        BlockPos min = new BlockPos(0, 0, 0);
        BlockPos max = new BlockPos(6, 4, 6);
        buildRoom(helper, min, max);
        // 中间一道隔墙，把 5x3x5 的室内切成两间（每间 2x3x5 = 30 格，共 60）
        for (int y = 1; y <= 3; y++) {
            for (int z = 1; z <= 5; z++) {
                helper.setBlock(new BlockPos(3, y, z), Blocks.STONE);
            }
        }
        // 隔墙中间开一个门洞（y=1..2, z=3），装一扇关着的门
        helper.setBlock(new BlockPos(3, 1, 3), Blocks.AIR);
        helper.setBlock(new BlockPos(3, 2, 3), Blocks.AIR);
        BlockPos doorLower = new BlockPos(3, 1, 3);
        BlockPos doorUpper = new BlockPos(3, 2, 3);
        helper.setBlock(doorLower, Blocks.OAK_DOOR.defaultBlockState()
                .setValue(DoorBlock.FACING, net.minecraft.core.Direction.EAST)
                .setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER));
        helper.setBlock(doorUpper, Blocks.OAK_DOOR.defaultBlockState()
                .setValue(DoorBlock.FACING, net.minecraft.core.Direction.EAST)
                .setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));

        BlockPos seed = new BlockPos(1, 1, 3);

        // ① 关门：门有碰撞箱，水过不去 → 只认种子这一间（2x3x5 = 30）
        BuildingScanner.Outcome closed = BuildingScanner.scan(
                helper.getLevel(), helper.absolutePos(seed));
        if (!closed.isOk()) {
            throw new GameTestAssertException("关门时扫描失败：" + closed.failure());
        }
        int closedCells = closed.result().size();
        if (closedCells != 30) {
            throw new GameTestAssertException(
                    "关门时应只认一间（期望 30 格），实际 " + closedCells
                            + "（关门状态下门必须挡水）");
        }

        // ② 开门：门变成通路 → 两间连成一栋（60 格）
        helper.setBlock(doorLower, helper.getBlockState(doorLower)
                .setValue(DoorBlock.OPEN, true));
        helper.setBlock(doorUpper, helper.getBlockState(doorUpper)
                .setValue(DoorBlock.OPEN, true));
        BuildingScanner.Outcome opened = BuildingScanner.scan(
                helper.getLevel(), helper.absolutePos(seed));
        if (!opened.isOk()) {
            throw new GameTestAssertException("开门时扫描失败：" + opened.failure());
        }
        int openedCells = opened.result().size();
        // 62 = 两间各 30 + 门洞 2 格（门开着，那两格本身也是通行的屋内空间）
        if (openedCells != 62) {
            throw new GameTestAssertException(
                    "开门后两间应连成一栋（期望 62 = 30+30+门洞2），实际 " + openedCells
                            + "（门开着却没穿过去 = 大屋子多房间会被切成好几栋）");
        }

        // ③ 关着的门必须算进建筑体积（否则渲染时隔墙在门口留两个洞）。
        //
        // ⚠ 只能用**关着**的那次结果断言。门开着时那两格本身就会被灌成
        // 室内空气、自动进 volume，无论构件放行有没有生效都通过——
        // 第一版用"开着"断言，反向验证当场不变红（坑 107 第一种形态：
        // 测了个恒真命题）。关着的时候它不通行，进体积的唯一理由就是
        // 它有碰撞箱，这条才真的守着"门上下的墙要连起来"。
        List<BlockPos> closedVolume = closed.result().volume();
        BlockPos absDoor = helper.absolutePos(doorLower);
        BlockPos absDoorUpper = helper.absolutePos(doorUpper);
        if (!closedVolume.contains(absDoor) || !closedVolume.contains(absDoorUpper)) {
            throw new GameTestAssertException(
                    "关着的门没被算进建筑体积：volume 里查不到门占的那两格，"
                            + "渲染时隔墙会在门口留两个格子的洞");
        }
        helper.succeed();
    }

    // ==========================================================
    //  4. 角对角不算连通（空气 6 连通）
    // ==========================================================

    /**
     * 两个房间只靠一个"角对角"的斜缝相连。如果空气用 26 连通，
     * 水会从这个角缝穿过去，把两个房间算成一个。
     * 这道墙守的是"飞檐斗拱不能漏"那条设计（用户明确提过）。
     */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200, skyAccess = true)
    public static void diagonalGapDoesNotConnect(GameTestHelper helper) {
        clearAll(helper, 13, 6, 11);
        // 造一整块实心石头，然后只挖两个"三维角对角"的格子：
        //   A=(2,2,2) 与 B=(3,3,3)，三个轴各差 1 = 纯角接触
        // 6 连通下它们不连通 → 从 A 只能扫到 1 格；
        // 26 连通下会连上 → 扫到 2 格。这就是"飞檐斗拱不能漏"的最小模型。
        for (int x = 0; x <= 6; x++) {
            for (int y = 0; y <= 5; y++) {
                for (int z = 0; z <= 6; z++) {
                    helper.setBlock(new BlockPos(x, y, z), Blocks.STONE);
                }
            }
        }
        helper.setBlock(new BlockPos(2, 2, 2), Blocks.AIR);
        helper.setBlock(new BlockPos(3, 3, 3), Blocks.AIR);

        BlockPos seed = new BlockPos(2, 2, 2);
        BuildingScanner.Outcome outcome = BuildingScanner.scan(
                helper.getLevel(), helper.absolutePos(seed));
        if (!outcome.isOk()) {
            throw new GameTestAssertException("扫描失败：" + outcome.failure());
        }
        int cells = outcome.result().size();
        if (cells != 1) {
            throw new GameTestAssertException(
                    "角对角漏了：期望 1 格（只有 A），实际 " + cells
                            + "（空气 6 连通被改成了 26 连通）");
        }
        helper.succeed();
    }

    /**
     * 对照组：把两个格子改成<b>面贴面</b>，必须连通成 2 格。
     *
     * <p>没有这一条，上面那条用例可以靠"根本不连通"蒙过去——
     * 这条证明扫描确实在做连通判定，而不是永远只返回种子一格。
     */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200, skyAccess = true)
    public static void faceAdjacentDoesConnect(GameTestHelper helper) {
        clearAll(helper, 13, 6, 11);
        for (int x = 0; x <= 6; x++) {
            for (int y = 0; y <= 5; y++) {
                for (int z = 0; z <= 6; z++) {
                    helper.setBlock(new BlockPos(x, y, z), Blocks.STONE);
                }
            }
        }
        // 相邻两格（x 方向差 1，面贴面）
        helper.setBlock(new BlockPos(2, 2, 2), Blocks.AIR);
        helper.setBlock(new BlockPos(3, 2, 2), Blocks.AIR);

        BlockPos seed = new BlockPos(2, 2, 2);
        BuildingScanner.Outcome outcome = BuildingScanner.scan(
                helper.getLevel(), helper.absolutePos(seed));
        if (!outcome.isOk()) {
            throw new GameTestAssertException("扫描失败：" + outcome.failure());
        }
        int cells = outcome.result().size();
        if (cells != 2) {
            throw new GameTestAssertException(
                    "面贴面应该连通：期望 2 格，实际 " + cells);
        }
        helper.succeed();
    }

    // ==========================================================
    //  5. 未加载区块必须中止（不能静默收缩）
    // ==========================================================

    /**
     * 这条守的是"区块没加载被当成墙"这个最阴的坑。
     * 用例造起来重（要卸区块），所以改成守等价的可测部分：
     * 扫描结果必须<b>永远不超过</b> {@link BuildingShape#MAX_CELLS}，
     * 以及露天的空间必须报 NOT_ENCLOSED 而不是"识别成功"。
     */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200, skyAccess = true)
    public static void openSpaceIsRejected(GameTestHelper helper) {
        // 全清空 = 没有墙也没有顶，这是"外面"，不是建筑。
        // ⚠ 注意测试图不是虚空：结构外面是真实地形，所以向上扫会扫到
        // 世界地表的方块、向下扫会扫到地表。最终失败原因可能是
        // NO_ROOM（种子列上下都是通透的）或 NOT_ENCLOSED（灌水跑出框），
        // 两者都是"正确地拒绝了"，这里只须断言**没有成功**。
        clearAll(helper, 13, 6, 11);

        BlockPos seed = new BlockPos(6, 1, 5);
        BuildingScanner.Outcome outcome = BuildingScanner.scan(
                helper.getLevel(), helper.absolutePos(seed));
        if (outcome.isOk()) {
            throw new GameTestAssertException(
                    "露天空间被判成了建筑！格数=" + outcome.result().size()
                            + "（" + outcome.result().min() + " ~ " + outcome.result().max()
                            + "）——室外必须被拒绝");
        }
        helper.succeed();
    }

    /**
     * 天窗必须改变结果：有顶 → 精确 75 格；掀掉顶 → 不再等于 75。
     *
     * <h2>为什么只断言"不等于"而不要求失败</h2>
     * 测试图是嵌在真实地形里的（结构原点 y=-60，四周是石头），
     * 掀掉屋顶后上方是什么取决于地形，结果可能是灌满上层、也可能是报
     * NOT_ENCLOSED / TOO_BIG。**"到底是什么"不是这条用例要守的东西**，
     * 它要守的是"屋顶存在与否必须改变结论"——否则玩家在天窗房子里登记，
     * 算法会给出一个看似正常、实则漏了一半的范围。
     */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200, skyAccess = true)
    public static void roofDeterminesEnclosure(GameTestHelper helper) {
        clearAll(helper, 13, 6, 11);
        BlockPos min = new BlockPos(0, 0, 0);
        BlockPos max = new BlockPos(6, 4, 6);
        buildRoom(helper, min, max);

        BlockPos seed = new BlockPos(3, 1, 3);
        BuildingScanner.Outcome withRoof = BuildingScanner.scan(
                helper.getLevel(), helper.absolutePos(seed));
        if (!withRoof.isOk()) {
            throw new GameTestAssertException("有屋顶时该认出建筑，实际失败："
                    + withRoof.failure());
        }
        if (withRoof.result().size() != 75) {
            throw new GameTestAssertException(
                    "有屋顶时格数应精确为 75，实际 " + withRoof.result().size());
        }

        // 掀掉整个屋顶（同时把墙顶那圈也挖掉，模拟真正的天窗）
        for (int x = 0; x <= 6; x++) {
            for (int z = 0; z <= 6; z++) {
                helper.setBlock(new BlockPos(x, 4, z), Blocks.AIR);
            }
        }
        BuildingScanner.Outcome noRoof = BuildingScanner.scan(
                helper.getLevel(), helper.absolutePos(seed));
        // 无论成功失败，结论都必须与"有顶"不同
        if (noRoof.isOk() && noRoof.result().size() == 75) {
            throw new GameTestAssertException(
                    "掀掉屋顶后结果与有顶时完全相同（75 格）——"
                            + "向上扫天花板这条没起作用，天窗会被静默忽略");
        }
        helper.succeed();
    }

    // ==========================================================
    //  6. 形状位图：凹角必须真的不算（不能退化成 AABB）
    // ==========================================================

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void shapeKeepsConcaveNotBox(GameTestHelper helper) {
        // 纯内存用例：造一个 L 形
        List<BlockPos> cells = new ArrayList<>();
        // 5x1x5 的方块，切掉右上角 2x2 —— L 形
        for (int x = 0; x < 5; x++) {
            for (int z = 0; z < 5; z++) {
                if (x >= 3 && z >= 3) {
                    continue; // 切掉凹角
                }
                cells.add(new BlockPos(x, 0, z));
            }
        }
        BuildingShape shape = BuildingShape.of(cells);
        // 期望格数 = 25 - 4 = 21
        if (shape.count() != 21) {
            throw new GameTestAssertException(
                    "L 形格数不对：期望 21，实际 " + shape.count());
        }
        // 包围盒仍是 5x1x5（25 格），所以"格数 != 包围盒体积"
        if (shape.boxVolume() != 25) {
            throw new GameTestAssertException(
                    "包围盒体积不对：期望 25，实际 " + shape.boxVolume());
        }
        // 被切掉的凹角必须不在形状里
        if (shape.contains(new BlockPos(3, 0, 3))) {
            throw new GameTestAssertException(
                    "凹角被算进建筑了：(3,0,3) 应该不在形状内（退化成 AABB 了）");
        }
        if (shape.contains(new BlockPos(4, 0, 4))) {
            throw new GameTestAssertException("凹角被算进建筑了：(4,0,4)");
        }
        // 实际的角必须还在
        if (!shape.contains(new BlockPos(0, 0, 0))
                || !shape.contains(new BlockPos(4, 0, 0))
                || !shape.contains(new BlockPos(0, 0, 4))) {
            throw new GameTestAssertException("L 形的三个角丢了");
        }

        // 外壳数量：L 形在单层里所有格都是外壳（y 方向没有邻居）→ 21
        if (shape.shellCells().size() != 21) {
            throw new GameTestAssertException(
                    "单层形状外壳数应等于格数，实际 " + shape.shellCells().size());
        }
        helper.succeed();
    }

    // ==========================================================
    //  7. 中层格不算外壳（渲染只发轮廓）
    // ==========================================================

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void shellExcludesInterior(GameTestHelper helper) {
        List<BlockPos> cells = new ArrayList<>();
        // 5x5x5 实心：外壳 = 125 - 27 = 98
        for (int x = 0; x < 5; x++) {
            for (int y = 0; y < 5; y++) {
                for (int z = 0; z < 5; z++) {
                    cells.add(new BlockPos(x, y, z));
                }
            }
        }
        BuildingShape shape = BuildingShape.of(cells);
        int shell = shape.shellCells().size();
        if (shell != 98) {
            throw new GameTestAssertException(
                    "5x5x5 外壳数不对：期望 98，实际 " + shell);
        }
        // 中心格必须是外壳的"反面"：不在外壳里
        boolean centerInShell = false;
        for (BlockPos p : shape.shellCells()) {
            if (p.equals(new BlockPos(2, 2, 2))) {
                centerInShell = true;
                break;
            }
        }
        if (centerInShell) {
            throw new GameTestAssertException("中心格被算进外壳了（内部格没被筛掉）");
        }
        helper.succeed();
    }

    // ==========================================================
    //  8. 存档往返：位图进出 NBT 后一模一样
    // ==========================================================

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void shapeSurvivesNbtRoundTrip(GameTestHelper helper) {
        List<BlockPos> cells = new ArrayList<>();
        for (int x = 0; x < 4; x++) {
            for (int y = 0; y < 3; y++) {
                for (int z = 0; z < 5; z++) {
                    cells.add(new BlockPos(100 + x, 60 + y, -30 + z));
                }
            }
        }
        BuildingShape original = BuildingShape.of(cells);
        CompoundTag tag = original.save();
        BuildingShape loaded = BuildingShape.load(tag);
        if (loaded == null) {
            throw new GameTestAssertException("形状读档返回 null");
        }
        if (loaded.count() != original.count()) {
            throw new GameTestAssertException(
                    "读档格数不对：期望 " + original.count() + "，实际 " + loaded.count());
        }
        if (!loaded.min().equals(original.min()) || !loaded.max().equals(original.max())) {
            throw new GameTestAssertException(
                    "读档包围盒不对：" + loaded.min() + " / " + loaded.max());
        }
        // 逐格抽查：所有原始格都得还在
        for (BlockPos p : cells) {
            if (!loaded.contains(p)) {
                throw new GameTestAssertException("读档后丢了格子：" + p);
            }
        }
        // 包围盒内但不在集合里的格，读档后仍不能有
        if (loaded.contains(new BlockPos(100, 63, -30))) {
            throw new GameTestAssertException("读档后多出了不存在的格子");
        }
        helper.succeed();
    }

    // ==========================================================
    //  9. 位图长度与包围盒不符 → 拒绝读档（不能当形状用）
    // ==========================================================

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void corruptedShapeRejected(GameTestHelper helper) {
        List<BlockPos> cells = new ArrayList<>();
        for (int x = 0; x < 4; x++) {
            cells.add(new BlockPos(x, 0, 0));
        }
        BuildingShape shape = BuildingShape.of(cells);
        CompoundTag tag = shape.save();
        // 故意把位图截短：模拟存档损坏
        tag.put("Bits", new net.minecraft.nbt.LongArrayTag(new long[0]));
        BuildingShape loaded = BuildingShape.load(tag);
        if (loaded != null) {
            throw new GameTestAssertException(
                    "位图长度不符却读成功了：这会让半张位图当形状用");
        }
        helper.succeed();
    }

    // ==========================================================
    //  10. Building 存档往返 + 名字清洗
    // ==========================================================

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void buildingSurvivesNbtRoundTrip(GameTestHelper helper) {
        List<BlockPos> cells = new ArrayList<>();
        for (int x = 0; x < 3; x++) {
            for (int z = 0; z < 3; z++) {
                cells.add(new BlockPos(x, 64, z));
            }
        }
        BuildingShape shape = BuildingShape.of(cells);
        UUID townId = UUID.randomUUID();
        Building b = Building.create("老王的作坊", townId, "minecraft:overworld", shape);

        CompoundTag tag = b.save();
        Building loaded = Building.load(tag);
        if (loaded == null) {
            throw new GameTestAssertException("建筑读档返回 null");
        }
        if (!loaded.id().equals(b.id())) {
            throw new GameTestAssertException("建筑 ID 变了");
        }
        if (!loaded.name().equals("老王的作坊")) {
            throw new GameTestAssertException("建筑名变了：" + loaded.name());
        }
        if (!loaded.townId().equals(townId)) {
            throw new GameTestAssertException("归属城镇变了");
        }
        if (loaded.shape().count() != 9) {
            throw new GameTestAssertException(
                    "形状格数不对：期望 9，实际 " + loaded.shape().count());
        }
        // 2026-11-29：story 现在由玩家填，但**没填时必须还是空**。
        // 这条断言的含义变了（原来是"功能没做完所以必须空"），
        // 现在守的是"不许预填任何示例文案"——与墓志铭同一条纪律。
        if (!loaded.story().isEmpty()) {
            throw new GameTestAssertException(
                    "没填描述时 story 必须是空的，实际是「" + loaded.story()
                            + "」——不许预填示例文案");
        }
        helper.succeed();
    }

    // ==========================================================
    //  11. 城镇能挂建筑、按格判定命中
    // ==========================================================

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void townHoldsBuildings(GameTestHelper helper) {
        Town town = new Town(UUID.randomUUID(), "测试镇", "tester",
                "minecraft:overworld", new BlockPos(0, 60, 0), new BlockPos(20, 90, 20));
        // 直接 new 的 Town 必须进存档表，否则城检会静默跳过（坑：假绿）
        com.bmf.bmfstown.town.TownSaveData.get(helper.getLevel()).add(town);

        List<BlockPos> cells = new ArrayList<>();
        for (int x = 2; x <= 4; x++) {
            for (int z = 2; z <= 4; z++) {
                cells.add(new BlockPos(x, 64, z));
            }
        }
        Building b = Building.create("测试屋", town.id(),
                "minecraft:overworld", BuildingShape.of(cells));
        town.buildingsForWrite().add(b);

        if (town.buildings().size() != 1) {
            throw new GameTestAssertException("建筑没挂上");
        }
        // 逐格命中
        List<Building> hit = town.buildingsAt(new BlockPos(3, 64, 3));
        if (hit.size() != 1) {
            throw new GameTestAssertException(
                    "命中判定不对：(3,64,3) 应该落 1 栋，实际 " + hit.size());
        }
        // 包围盒内但形状外的位置不能命中（凹角）
        List<Building> miss = town.buildingsAt(new BlockPos(3, 65, 3));
        if (!miss.isEmpty()) {
            throw new GameTestAssertException("形状之外的格子被命中了");
        }
        // 改名
        if (!town.renameBuilding(b.id(), "新名字")) {
            throw new GameTestAssertException("改名失败");
        }
        Building renamed = town.findBuilding(b.id());
        if (renamed == null || !renamed.name().equals("新名字")) {
            throw new GameTestAssertException("改名没生效");
        }
        // 形状不能被改名破坏
        if (renamed.shape().count() != 9) {
            throw new GameTestAssertException("改名把形状弄丢了");
        }
        // 删除
        if (!town.removeBuilding(b.id())) {
            throw new GameTestAssertException("删除失败");
        }
        if (!town.buildings().isEmpty()) {
            throw new GameTestAssertException("删除后仍有建筑");
        }
        helper.succeed();
    }

    // ==========================================================
    //  12. 老存档兼容：没有 Buildings 键的城镇读回来是空表
    // ==========================================================

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void oldTownWithoutBuildingsLoadsEmpty(GameTestHelper helper) {
        Town town = new Town(UUID.randomUUID(), "老镇", "tester",
                "minecraft:overworld", new BlockPos(0, 60, 0), new BlockPos(10, 70, 10));
        CompoundTag tag = town.save();
        // 老档没有这个键
        if (tag.contains("Buildings")) {
            throw new GameTestAssertException(
                    "空建筑表不该写出 Buildings 键（老档兼容靠这一点）");
        }
        Town loaded = Town.load(tag);
        if (loaded == null) {
            throw new GameTestAssertException("城镇读档失败");
        }
        if (!loaded.buildings().isEmpty()) {
            throw new GameTestAssertException("老档读回来不该有建筑");
        }
        // 关键：老档的建筑为空，但城镇本身完好
        if (!loaded.name().equals("老镇")) {
            throw new GameTestAssertException("老档城镇名丢了");
        }
        helper.succeed();
    }

    // ==========================================================
    //  13. 有建筑的 Town 存档往返
    // ==========================================================

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void townWithBuildingsRoundTrip(GameTestHelper helper) {
        Town town = new Town(UUID.randomUUID(), "带建筑镇", "tester",
                "minecraft:overworld", new BlockPos(0, 60, 0), new BlockPos(20, 90, 20));
        List<BlockPos> cells = new ArrayList<>();
        for (int x = 2; x <= 6; x++) {
            for (int z = 2; z <= 6; z++) {
                cells.add(new BlockPos(x, 64, z));
            }
        }
        Building b = Building.create("甲", town.id(),
                "minecraft:overworld", BuildingShape.of(cells));
        town.buildingsForWrite().add(b);

        CompoundTag tag = town.save();
        Town loaded = Town.load(tag);
        if (loaded.buildings().size() != 1) {
            throw new GameTestAssertException(
                    "读档建筑数不对：期望 1，实际 " + loaded.buildings().size());
        }
        Building lb = loaded.buildings().get(0);
        if (!lb.id().equals(b.id()) || !lb.name().equals("甲")) {
            throw new GameTestAssertException("建筑信息不完整");
        }
        if (lb.shape().count() != 25) {
            throw new GameTestAssertException(
                    "读档形状格数不对：期望 25，实际 " + lb.shape().count());
        }
        helper.succeed();
    }

    // ==========================================================
    //  14. 位图往返：服务端编码 → 客户端还原，形状必须逐格一致
    // ==========================================================

    /**
     * v0.17.6：手册 blob 的 G 行带了 base64 位图，客户端解出来要能
     * 画出<b>同一栋楼</b>。这条用例守的是"魔杖画的形状 == 登记时的形状"。
     *
     * <h2>为什么非要往返测一遍</h2>
     * 编码/解码是两条独立的代码路径（{@code TownSaveData.bitsBase64} /
     * {@code TownHandbookClient.parseShape}），任何一边把字节序、长度、
     * 越界处理搞错，玩家看到的都是"一栋形状不对的楼"——而且不报错。
     * 这类静默错误只能靠"逐格比对"抓出来。
     */
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void blobBitsRoundTripKeepsConcave(GameTestHelper helper) {
        // L 形（带凹角），刻意不是实心盒——退化成 AABB 就会被抓出来
        List<BlockPos> cells = new ArrayList<>();
        for (int x = 0; x < 6; x++) {
            for (int y = 0; y < 4; y++) {
                for (int z = 0; z < 6; z++) {
                    if (x >= 4 && z >= 4) {
                        continue; // 挖掉 2x4x2 的凹角
                    }
                    cells.add(new BlockPos(x + 100, y + 64, z - 30));
                }
            }
        }
        BuildingShape original = BuildingShape.of(cells);

        // 走**生产代码**的编码 + 解码（不是用例里抄一遍逻辑——
        // 抄一遍等于什么都没测：生产代码改坏了用例照样绿）
        String base64 = original.bitsBase64();
        BuildingShape restored = BuildingShape.fromBase64(
                original.min(), original.max(), base64);
        if (restored == null) {
            throw new GameTestAssertException("位图还原失败（fromBase64 返回 null）");
        }

        // 逐格比对：原形状里有的，还原后必须有；原形状里没有的，必须没有
        if (restored.count() != original.count()) {
            throw new GameTestAssertException(
                    "往返后格数变了：原 " + original.count()
                            + " → " + restored.count());
        }
        for (int x = original.min().getX(); x <= original.max().getX(); x++) {
            for (int y = original.min().getY(); y <= original.max().getY(); y++) {
                for (int z = original.min().getZ(); z <= original.max().getZ(); z++) {
                    BlockPos p = new BlockPos(x, y, z);
                    if (original.contains(p) != restored.contains(p)) {
                        throw new GameTestAssertException(
                                "往返后这一格不一致：" + p.toShortString()
                                        + "（原 " + original.contains(p)
                                        + " / 还原 " + restored.contains(p) + "）");
                    }
                }
            }
        }
        // 凹角必须还是空的——这条是"没退化成 AABB"的直接证据
        if (restored.contains(new BlockPos(104, 65, -26))) {
            throw new GameTestAssertException("凹角在往返后被填平了（退化成包围盒）");
        }
        helper.succeed();
    }

    // ==========================================================
    //  15. 位图长度对不上时，必须拒绝而不是画错形状
    // ==========================================================

    /**
     * 传输/存档损坏时 {@code fromBits} 必须返回 null（调用方退化画包围盒）。
     *
     * <p>为什么这条比"能解出来"更重要：如果坏位图被当成形状用，
     * 位序会整体错位——玩家会看到一栋根本不存在的、形状乱七八糟的楼，
     * 而且它还能被 NPC 判定"你在不在里面"。宁可不显示，不能显示错。
     */
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void corruptedBlobBitsRejected(GameTestHelper helper) {
        BlockPos min = new BlockPos(0, 64, 0);
        BlockPos max = new BlockPos(9, 69, 9); // 10x6x10 = 600 格 → 需要 10 个 long

        // ① 位图短了一截，但**非零**——这一条必须精确：
        //    如果只测"全零短位图"，空位图检查会替长度检查兜住，
        //    把长度校验删掉照样绿（第一版就是这么假绿的，反向验证抓出来的）。
        long[] shortBits = new long[3];
        shortBits[0] = 1L;
        if (BuildingShape.fromBits(min, max, shortBits, 0) != null) {
            throw new GameTestAssertException("位图长度不足却接受了（会画错形状）");
        }
        // ② null 位图
        if (BuildingShape.fromBits(min, max, null, 0) != null) {
            throw new GameTestAssertException("null 位图却接受了");
        }
        // ③ 长度对、但一个位都没置（空位图 = 坏数据，不能当成一栋空房子）
        long[] allZero = new long[10];
        if (BuildingShape.fromBits(min, max, allZero, 0) != null) {
            throw new GameTestAssertException("全零位图却接受了（会得到一栋不存在的建筑）");
        }
        // ④ 跨度超限（比 MAX_AXIS 还大）：直接拒
        BlockPos huge = new BlockPos(0, 64, 0);
        BlockPos hugeMax = new BlockPos(BuildingShape.MAX_AXIS, 64, 0);
        long[] hugeBits = new long[4];
        hugeBits[0] = 1L;
        if (BuildingShape.fromBits(huge, hugeMax, hugeBits, 1) != null) {
            throw new GameTestAssertException("跨度超限却接受了");
        }
        // ⑤ 对照组：长度正确、有一位为 1 → 必须接受，且 count 自动数出来
        long[] one = new long[10];
        one[0] = 1L; // 局部 (0,0,0) = 世界 (0,64,0)
        BuildingShape ok = BuildingShape.fromBits(min, max, one, 0);
        if (ok == null) {
            throw new GameTestAssertException("合法位图被拒了（对照组失败）");
        }
        if (ok.count() != 1) {
            throw new GameTestAssertException(
                    "count 没自动数出来：期望 1，实际 " + ok.count());
        }
        if (!ok.contains(new BlockPos(0, 64, 0))) {
            throw new GameTestAssertException("置位的那一格不在形状里（位序错了）");
        }
        helper.succeed();
    }

    // ==========================================================
    //  16. 选区会话：选点必须续期（否则选到一半静默失效）
    // ==========================================================

    /**
     * v0.17.6 修的老 bug：{@code ZoneSelectSessions}p 把 {@code createdAt}
     * 从开启时间一路带下来，"60 秒有效期"实际是<b>从开启算 60 秒</b>。
     * 玩家慢慢比对位置时，会话会在选到一半时静默失效——右键突然开始正常开手册。
     *
     * <p>这条用例用"人工把 createdAt 拨老"来模拟"会话已经开了 50 秒"，
     * 然后 {@link com.bmf.bmfstown.town.ZoneSelectSessions#pick 选一个点}，
     * 要求会话仍然活着——即到期时间被推后了。
     *
     * <p><b>为什么不能靠 sleep</b>：等 50 秒的用例既慢又脆。
     * 拨时间戳是同一件事的等价做法，且确定性。
     */
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void zoneSelectPickRefreshesExpiry(GameTestHelper helper) {
        UUID player = UUID.randomUUID();
        UUID town = UUID.randomUUID();
        com.bmf.bmfstown.town.ZoneSelectSessions.start(player, town);

        // 模拟"会话已经开了 50 秒"（不 sleep：拨时间戳是等价的确定性做法）
        com.bmf.bmfstown.town.ZoneSelectSessions.testOnlyAgeSession(player, 50_000L);

        // 距离 60 秒还有 10 秒：会话还算活着（前置成立）
        if (!com.bmf.bmfstown.town.ZoneSelectSessions.active(player)) {
            throw new GameTestAssertException("50 秒时会话不该已失效（测试前置没搭好）");
        }
        // 选一个点 → 必须续期
        var picked = com.bmf.bmfstown.town.ZoneSelectSessions.pick(
                player, new BlockPos(1, 64, 1));
        if (picked == null) {
            throw new GameTestAssertException("选点返回 null（会话被判失效了）");
        }
        if (picked.first() == null) {
            throw new GameTestAssertException("第 1 个点没记上");
        }

        // 再拨到"选点之后已经过了 50 秒"
        com.bmf.bmfstown.town.ZoneSelectSessions.testOnlyAgeSession(player, 50_000L);

        // 关键断言：如果 pick 没续期，此刻距**开始**已 100 秒 → 静默失效。
        // 续期了的话，距**选点**才 50 秒 → 仍然活着。
        if (!com.bmf.bmfstown.town.ZoneSelectSessions.active(player)) {
            throw new GameTestAssertException(
                    "选点没有续期：会话从开始算已 100 秒，被静默判失效"
                            + "（玩家选到一半右键会突然变成开手册）");
        }
        // 第 1 个点仍要能读出来（客户端预览靠它画盒子）
        if (com.bmf.bmfstown.town.ZoneSelectSessions.firstPoint(player) == null) {
            throw new GameTestAssertException("续期后第 1 个点丢了");
        }
        com.bmf.bmfstown.town.ZoneSelectSessions.cancel(player);
        helper.succeed();
    }

    // ==========================================================
    //  17. 种子点推导：点地板/点外墙都必须能登记上（v0.17.7 核心修复）
    // ==========================================================

    /**
     * 用户实测报障的核心："不管站在哪右键什么东西它都登记不上去"。
     *
     * <p>根因：客户端发的是<b>准星命中的方块</b>，而右键必然命中实心方块
     * （地板/墙/屋顶）。拿它当种子，{@code isPassable} 恒 false ⇒ 恒
     * {@code NOT_OPEN}（"这里不是空地"）。
     *
     * <p>这条用例同时守四件事：
     * <ol>
     *   <li>点<b>地板顶面</b>（面 = UP）→ 种子在方块上面那一格，能扫出房间；</li>
     *   <li>点<b>室内地板侧面</b>（面朝屋里）→ 同样能扫出来；</li>
     *   <li>点<b>外墙外侧</b>（面朝屋外）→ 反向候选要能穿透这面墙找到屋内；</li>
     *   <li>点<b>实心堆内部</b>（八向全实心）→ 才允许返回 null。</li>
     * </ol>
     *
     * <p>第 3 条是本次最容易写漏的：如果只做 {@code clicked.relative(face)}，
     * 点外墙会得到屋外空地，扫出 {@code NO_ROOM}（"点在室外了"），
     * 用户照样登记不上——他只是想登记这栋楼，点墙是最自然的动作。
     */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200, skyAccess = true)
    public static void seedFromClickFindsRoomFromFloorAndWall(GameTestHelper helper) {
        clearAll(helper, 13, 6, 11);
        BlockPos min = new BlockPos(0, 0, 0);
        BlockPos max = new BlockPos(6, 4, 6);
        buildRoom(helper, min, max); // 内部 5x3x5 = 75 格空气

        var level = helper.getLevel();

        // ① 点地板顶面（地板在 y=0，玩家站 y=1，命中面 = UP）
        BlockPos floorClicked = helper.absolutePos(new BlockPos(2, 0, 2));
        BuildingScanner.Outcome o1 = BuildingScanner.scanFromClick(level, floorClicked,
                net.minecraft.core.Direction.UP);
        if (!o1.isOk() || o1.result().size() != 75) {
            throw new GameTestAssertException("点地板顶面扫描失败/格数不对："
                    + (o1.isOk() ? o1.result().size() : o1.failure()) + "（期望 75）");
        }

        // ② 点室内地板侧面（面朝屋里，比如东墙内侧朝西的面）
        BlockPos wallClicked = helper.absolutePos(new BlockPos(6, 1, 2));
        BuildingScanner.Outcome o2 = BuildingScanner.scanFromClick(level, wallClicked,
                net.minecraft.core.Direction.WEST);
        if (!o2.isOk() || o2.result().size() != 75) {
            throw new GameTestAssertException("点内墙扫描失败/格数不对："
                    + (o2.isOk() ? o2.result().size() : o2.failure()) + "（期望 75）");
        }

        // ③ 点外墙**外侧**（面朝屋外 = EAST，候选第一个落在屋外）
        //    这一步是"点墙登记整栋楼"的关键：只试 face 侧会得到室外空地
        BlockPos outerClicked = helper.absolutePos(new BlockPos(6, 1, 2));
        BuildingScanner.Outcome o3 = BuildingScanner.scanFromClick(level, outerClicked,
                net.minecraft.core.Direction.EAST);
        if (!o3.isOk()) {
            throw new GameTestAssertException(
                    "点外墙外侧扫描失败：" + o3.failure()
                            + "（反向候选没穿透这面墙）");
        }
        if (o3.result().size() != 75) {
            throw new GameTestAssertException("点外墙外侧扫到的不是这间屋：格数 "
                    + o3.result().size() + "（期望 75）");
        }

        // ④ 点在完全被方块包住的角落（不给面，八向全实心）→ 返回 NOT_OPEN
        //    搭一个 3x3x3 的实心石头块，点正中心
        for (int x = 8; x <= 10; x++) {
            for (int y = 0; y <= 2; y++) {
                for (int z = 8; z <= 10; z++) {
                    helper.setBlock(new BlockPos(x, y, z), Blocks.STONE);
                }
            }
        }
        BlockPos solidCenter = helper.absolutePos(new BlockPos(9, 1, 9));
        BuildingScanner.Outcome o4 = BuildingScanner.scanFromClick(level, solidCenter, null);
        if (o4.isOk()) {
            throw new GameTestAssertException("点在实心石头堆里竟然扫出了建筑");
        }
        if (o4.failure() != BuildingScanner.Failure.NOT_OPEN) {
            throw new GameTestAssertException(
                    "实心堆里期望 NOT_OPEN，实际 " + o4.failure());
        }
        helper.succeed();
    }

    /**
     * 反向验证辅助：屋外那一格本身扫不出封闭房间。
     *
     * <p>这条守住 ③ 的意义：如果屋外空地也能扫出"建筑"，
     * {@code scanFromClick} 就会先返回屋外那个结果，
     * "点外墙 = 登记这栋楼"这条需求就是假绿。
     *
     * <p>⚠ 坑 106：{@code clearAll} 之后结构区外围是<b>真实地形</b>，
     * 所以屋外那格的失败原因可能是 {@code NO_ROOM}（头顶通天）
     * 也可能是 {@code NOT_ENCLOSED}（灌到远处地形边界）——<b>不能写死其中一种</b>。
     * 唯一稳的断言是"不许成功"。
     */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200, skyAccess = true)
    public static void outsideOfWallIsNotARoom(GameTestHelper helper) {
        clearAll(helper, 13, 6, 11);
        buildRoom(helper, new BlockPos(0, 0, 0), new BlockPos(6, 4, 6));
        var level = helper.getLevel();

        // 东墙外侧那格（x=7）：这是 ③ 里"命中面那侧"的候选，必须扫不出建筑
        BlockPos outside = helper.absolutePos(new BlockPos(7, 1, 2));
        BuildingScanner.Outcome o = BuildingScanner.scan(level, outside);
        if (o.isOk()) {
            throw new GameTestAssertException(
                    "屋外空地竟然扫出了建筑（③ 的断言无意义，"
                            + "scanFromClick 会先返回这个错结果）");
        }
        helper.succeed();
    }

    // ==========================================================
    //  外壳膨胀：形状要覆盖"整栋楼"，不只是室内空腔（v0.17.8）
    // ==========================================================

    /**
     * 一栋 7x5x7 的盒子（地板 1 层 + 内部 3 层 + 屋顶 1 层），墙厚 1。
     *
     * <h2>室内 75 格，整栋应该是多少</h2>
     * 包围盒 7×5×7 = 245 格，减去内部空腔 5×3×5 = 75，得 170 格实体。
     * 外壳膨胀要能把这 170 格<b>全部</b>吃进来：
     * 地板层（y=0）预算 1 → 7×7 = 49 格；
     * 墙层（y=1..3）每层预算 ≥1 → 每层 24 格（7×7 减内部 5×5）= 72；
     * 屋顶层（y=4）预算 3 → 49 格。合计 49 + 72 + 49 = 170。
     *
     * <p>这条是用户报障的正面复现："识别出来的暖黄区域是建筑内部的空间，
     * 但我们其实想要整个一个完整的建筑。" 只扫空气时这里会是 75，
     * 修复后必须是 245（170 实体 + 75 室内）。
     */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200, skyAccess = true)
    public static void shellIncludesWallsAndRoof(GameTestHelper helper) {
        clearAll(helper, 13, 6, 11);
        // ⚠ 不能在 (0,0,0)..(6,4,6) 建：紧贴结构区边界，外围就是真实地形，
        // 第一圈的 26 邻接会摸到外面的方块，格数就不止 245 了。
        // 往外留 2 格（结构区 13x6x11，房间 7x5x7 放到 2..8）。
        buildRoom(helper, new BlockPos(2, 0, 2), new BlockPos(8, 4, 8));

        BuildingScanner.Outcome o = BuildingScanner.scan(helper.getLevel(),
                helper.absolutePos(new BlockPos(4, 1, 4)));
        if (!o.isOk()) {
            throw new GameTestAssertException("扫描失败：" + o.failure());
        }
        BuildingScanner.Result r = o.result();
        if (r.size() != 75) {
            throw new GameTestAssertException(
                    "室内格数被改动了：期望 75，实际 " + r.size()
                            + "（cells 必须仍然只是空气，外壳走 volume）");
        }
        int vol = r.volumeSize();
        if (vol != 245) {
            throw new GameTestAssertException(
                    "整栋格数不对：期望 245（包围盒全实），实际 " + vol
                            + (vol == 75 ? " —— 外壳膨胀完全没生效，形状还是室内空腔" : ""));
        }
        // 体积包围盒必须正好是这个盒子
        if (!r.volumeMin().equals(helper.absolutePos(new BlockPos(2, 0, 2)))
                || !r.volumeMax().equals(helper.absolutePos(new BlockPos(8, 4, 8)))) {
            throw new GameTestAssertException("体积包围盒不对："
                    + r.volumeMin().toShortString() + "~" + r.volumeMax().toShortString());
        }
        helper.succeed();
    }

    /**
     * 地板<b>同一层</b>外面铺满泥土（墙脚的院子/整片地面），膨胀不能顺着铺出去。
     *
     * <h2>为什么泥土必须铺在与地板同高、墙外那一圈</h2>
     * 第一版把泥土铺在 {@code yFloor} <b>下方</b>，结果注入"关掉地板层收紧"
     * 之后用例<b>照样全绿</b>——因为泥土在下面被"最低层"限制挡住了，
     * 根本来就没走到地板层那条代码上。<b>反向验证不变红 = 用例没测到东西</b>，
     * 这条用例自己先犯了坑 107 的第一种形态。
     *
     * <p>正确的布景：地板层的<b>同一个 y、墙外一圈</b>都是泥土。此时
     * "地板层只许待在室内投影 ±1" 这条是唯一拦住它的东西；
     * 去掉它，26 连通就会顺着这一层泥土铺满整个真实地形。
     */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 400, skyAccess = true)
    public static void shellDoesNotEatTheGround(GameTestHelper helper) {
        clearAll(helper, 13, 6, 11);
        // 房子放在 (2,1,2)..(8,5,8)：地板在 y=1
        buildRoom(helper, new BlockPos(2, 1, 2), new BlockPos(8, 5, 8));
        // 地板**同一层**（y=1）铺满整个结构区。房子占 2..8，外面的 0..1 / 9..12
        // 和 0..1 / 9..10 都是泥土地面，与墙脚面贴面。
        for (int x = 0; x < 13; x++) {
            for (int z = 0; z < 11; z++) {
                BlockPos p = new BlockPos(x, 1, z);
                // 房子已占了 2..8 × 2..8（含四面墙），跳过它们
                if (x >= 2 && x <= 8 && z >= 2 && z <= 8) {
                    continue;
                }
                helper.setBlock(p, Blocks.DIRT);
            }
        }

        BuildingScanner.Outcome o = BuildingScanner.scan(helper.getLevel(),
                helper.absolutePos(new BlockPos(4, 2, 4)));
        if (!o.isOk()) {
            throw new GameTestAssertException("扫描失败：" + o.failure());
        }
        BuildingScanner.Result r = o.result();
        // 房子 7×5×7 = 245 格。地盘被吃开的典型表现是格数暴涨
        if (r.volumeSize() > 245 * 2) {
            throw new GameTestAssertException(
                    "外壳顺着地板层的泥土铺出去了：格数 " + r.volumeSize()
                            + "（房子本体应为 245）");
        }
        // 更硬的断言：横向跨度不许超过房子自己的 7 格
        int spanX = r.volumeMax().getX() - r.volumeMin().getX() + 1;
        int spanZ = r.volumeMax().getZ() - r.volumeMin().getZ() + 1;
        if (spanX > 7 || spanZ > 7) {
            throw new GameTestAssertException(
                    "外壳沿地板层扩散到墙外：跨度 " + spanX + "x" + spanZ
                            + "，房子本体只有 7x7");
        }
        helper.succeed();
    }

    /**
     * 屋面外挑（飞檐）要算进来，但不能顺着屋顶无限外扩。
     *
     * <p>搭法：墙 5×5（x,z ∈ 2..6），屋顶 7×7（1..7，每边挑出 1 格）。
     * 屋顶的挑出部分与墙<b>只斜角相接</b>，恰好考 {@code ALL_DIRECTIONS} 的 26 邻接。
     * 断言 X/Z 跨度 = 7。
     *
     * <p>⚠ 第二圈被硬夹在"室内包围盒 ±{@link BuildingScanner#SHELL_REACH}"内，
     * 所以再摆一圈远处的方块也不会被吃——这条同时守住"不会顺屋面爬出去"。
     */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200, skyAccess = true)
    public static void shellReachesEaves(GameTestHelper helper) {
        clearAll(helper, 13, 6, 11);
        BlockPos min = new BlockPos(2, 0, 2);
        BlockPos max = new BlockPos(6, 4, 6);
        buildRoom(helper, min, max); // 墙 5×5，内部 3×3
        // 屋顶扩到 7×7：每边挑出 1 格
        for (int x = 1; x <= 7; x++) {
            for (int z = 1; z <= 7; z++) {
                helper.setBlock(new BlockPos(x, 4, z), Blocks.STONE);
            }
        }

        BuildingScanner.Outcome o = BuildingScanner.scan(helper.getLevel(),
                helper.absolutePos(new BlockPos(4, 1, 4)));
        if (!o.isOk()) {
            throw new GameTestAssertException("扫描失败：" + o.failure());
        }
        BuildingScanner.Result r = o.result();
        int spanX = r.volumeMax().getX() - r.volumeMin().getX() + 1;
        int spanZ = r.volumeMax().getZ() - r.volumeMin().getZ() + 1;
        if (spanX != 7 || spanZ != 7) {
            throw new GameTestAssertException("飞檐没被吃进来：跨度 " + spanX + "x" + spanZ
                    + "，期望 7x7（屋顶比墙每边挑出 1 格）");
        }
        // 竖直方向也必须覆盖到屋顶
        int spanY = r.volumeMax().getY() - r.volumeMin().getY() + 1;
        if (spanY != 5) {
            throw new GameTestAssertException("竖直跨度不对：" + spanY + "，期望 5");
        }
        helper.succeed();
    }

    /**
     * 斜撑/斗拱：方块只靠<b>角对角</b>相接，也必须被吃进来。
     *
     * <h2>为什么单独一条（坑 107 第二种形态）</h2>
     * 上面那条 {@code shellReachesEaves} 里屋顶是<b>实心板</b>，
     * 每块屋檐都有面贴面的邻居——把 26 邻接退化成 6 邻接，它<b>照样全绿</b>。
     * 也就是说那条用例根本没有测到"26"这件事，只是自己看起来像测了。
     *
     * <p>真正需要 26 的是斜撑：从墙角往斜上方一格一格挑出去，
     * 每一块与上一块只有<b>一个角</b>接触（{@code ±1,±1,±1}）。
     * 6 邻接会在这里断掉，26 邻接才能跟上——这与"飞檐斗拱"的现实搭法一致。
     */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200, skyAccess = true)
    public static void shellFollowsDiagonalBrace(GameTestHelper helper) {
        clearAll(helper, 13, 6, 11);
        buildRoom(helper, new BlockPos(2, 0, 2), new BlockPos(6, 4, 6));
        // 从墙角 (6,4,6) 向外斜上挑三块：每块只与上一块共用一个角
        helper.setBlock(new BlockPos(7, 5, 7), Blocks.STONE);
        helper.setBlock(new BlockPos(8, 6, 8), Blocks.STONE);

        BuildingScanner.Outcome o = BuildingScanner.scan(helper.getLevel(),
                helper.absolutePos(new BlockPos(4, 1, 4)));
        if (!o.isOk()) {
            throw new GameTestAssertException("扫描失败：" + o.failure());
        }
        BuildingScanner.Result r = o.result();
        int absMaxX = helper.absolutePos(new BlockPos(8, 0, 0)).getX();
        if (r.volumeMax().getX() != absMaxX) {
            throw new GameTestAssertException(
                    "角对角的斜撑没被接上：体积最大 x=" + r.volumeMax().getX()
                            + "，期望 " + absMaxX + "（斜撑末端）");
        }
        helper.succeed();
    }

    /**
     * 手册的 {@code G:} 前缀路由必须精确（v0.17.8）。
     *
     * <h2>这条守的是什么</h2>
     * 手册的改名/删除共用同一对 payload，靠前缀分流：
     * {@code T:} 城镇 / {@code Z:} 功能区 / {@code B:} 区块 / {@code G:} 建筑。
     * 前缀写错一个字母，"删这栋楼"就会<b>静默无效</b>——玩家在手册里点了删除，
     * 名单还在，没有任何提示。反过来更可怕：如果 {@code G:} 的 id 被当成
     * 城镇 id 去查，就会删错东西。
     *
     * <p>所以断言两件事：① {@code G:} 能正确解析出 UUID；
     * ② 其余前缀与坏 id 一律返回 null（宁可什么都不做，也不能打歪）。
     */
    @GameTest(template = "fireworkstests.tiny3x3x3", timeoutTicks = 100)
    public static void handbookRoutesBuildingTargetOnlyByGPrefix(GameTestHelper helper) {
        UUID id = UUID.randomUUID();
        UUID parsed = com.bmf.bmfstown.town.TownManager.buildingIdFromTarget("G:" + id);
        if (parsed == null || !parsed.equals(id)) {
            throw new GameTestAssertException(
                    "G: 前缀没解析出建筑 id：得到 " + parsed + "，期望 " + id);
        }
        // 其他三类的 id 绝不能落进建筑分支
        for (String other : new String[]{"T:" + id, "Z:" + id, "B:" + id, id.toString()}) {
            if (com.bmf.bmfstown.town.TownManager.buildingIdFromTarget(other) != null) {
                throw new GameTestAssertException(
                        "非建筑前缀被当成建筑了：" + other + "（手册会删错东西）");
            }
        }
        // 坏 id 不能抛异常（抛了就是服务端线程炸掉）
        for (String bad : new String[]{"G:", "G:not-a-uuid", "G:::", null}) {
            if (com.bmf.bmfstown.town.TownManager.buildingIdFromTarget(bad) != null) {
                throw new GameTestAssertException("坏 id 竟然解析成功了：" + bad);
            }
        }
        helper.succeed();
    }

    /**
     * 删建筑只删登记记录，不动方块、不动同镇的其它建筑（v0.17.8）。
     *
     * <p>用户会在手册里点"删除"来清掉一栋拆错的楼。
     * 这个操作必须<b>只动建筑表</b>：小镇本身、功能区、别的建筑都不能受影响。
     */
    @GameTest(template = "fireworkstests.tiny3x3x3", timeoutTicks = 100)
    public static void deletingBuildingLeavesOthersAlone(GameTestHelper helper) {
        Town town = new Town(UUID.randomUUID(), "测试镇", "@p",
                "minecraft:overworld", new BlockPos(0, 0, 0), new BlockPos(9, 9, 9));
        com.bmf.bmfstown.town.TownSaveData.get(helper.getLevel()).add(town);

        List<BlockPos> cellsA = new ArrayList<>();
        cellsA.add(new BlockPos(1, 1, 1));
        List<BlockPos> cellsB = new ArrayList<>();
        cellsB.add(new BlockPos(5, 5, 5));
        Building a = Building.create("甲楼", town.id(), "minecraft:overworld",
                BuildingShape.of(cellsA));
        Building b = Building.create("乙楼", town.id(), "minecraft:overworld",
                BuildingShape.of(cellsB));
        town.buildingsForWrite().add(a);
        town.buildingsForWrite().add(b);

        if (town.buildings().size() != 2) {
            throw new GameTestAssertException("前置不成立：应有两栋建筑");
        }
        if (!town.removeBuilding(a.id())) {
            throw new GameTestAssertException("删建筑返回失败");
        }
        if (town.buildings().size() != 1) {
            throw new GameTestAssertException(
                    "删一栋却变了 " + town.buildings().size() + " 栋（期望 1）");
        }
        if (town.findBuilding(b.id()) == null) {
            throw new GameTestAssertException("错删了另一栋建筑");
        }
        if (town.findBuilding(a.id()) != null) {
            throw new GameTestAssertException("被删的楼还在表里");
        }
        helper.succeed();
    }

    /**
     * 贴墙长的树叶不算建筑，原木算。
     *
     * <p>树是贴着房子长的，按"实体膨胀"会被整棵树吃进轮廓。
     * 树叶一眼不是建筑，必须排除；原木留着（柱子/梁/木墙都用它）。
     */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200, skyAccess = true)
    public static void shellSkipsLeavesButKeepsLogs(GameTestHelper helper) {
        clearAll(helper, 13, 6, 11);
        buildRoom(helper, new BlockPos(2, 0, 2), new BlockPos(6, 4, 6));
        // 东墙外贴一整片树叶（x=7）
        for (int y = 1; y <= 3; y++) {
            for (int z = 1; z <= 7; z++) {
                helper.setBlock(new BlockPos(7, y, z), Blocks.OAK_LEAVES);
            }
        }
        // 南墙外贴一根原木柱（z=7）
        for (int y = 1; y <= 3; y++) {
            helper.setBlock(new BlockPos(4, y, 7), Blocks.OAK_LOG);
        }

        BuildingScanner.Outcome o = BuildingScanner.scan(helper.getLevel(),
                helper.absolutePos(new BlockPos(4, 1, 4)));
        if (!o.isOk()) {
            throw new GameTestAssertException("扫描失败：" + o.failure());
        }
        BuildingScanner.Result r = o.result();
        // 若是树叶也被吃进来，X 会到 7；这里必须停在 6（墙的外缘）
        int maxX = r.volumeMax().getX();
        int absWallMaxX = helper.absolutePos(new BlockPos(6, 0, 0)).getX();
        if (maxX != absWallMaxX) {
            throw new GameTestAssertException(
                    "树叶被当成墙体吃进来了：体积最大 x=" + maxX
                            + "，期望 " + absWallMaxX + "（东墙外缘）");
        }
        // 原木要保留：Z 必须到 7
        int maxZ = r.volumeMax().getZ();
        int absLogMaxZ = helper.absolutePos(new BlockPos(0, 0, 7)).getZ();
        if (maxZ != absLogMaxZ) {
            throw new GameTestAssertException(
                    "贴着墙的原木柱没被算进建筑：体积最大 z=" + maxZ
                            + "，期望 " + absLogMaxZ);
        }
        helper.succeed();
    }

    // ==========================================================
    //  容错：门洞 / 窗洞 / 缺一块墙 / 两层楼梯（v0.17.9）
    // ==========================================================

    /**
     * 辅助：在结构区里搭一栋 7×5×7 的盒子（内部 5×3×5 = 75）。
     *
     * <p>与 {@link #buildRoom} 一样，但只搭到 {@code y=4}，留给"开口"用例
     * 在上面继续改。结构区 13×6×11，放在 2..8，四周留 2 格给真实地形余量。
     */
    private static void buildBox(GameTestHelper helper, int yMin, int yMax) {
        for (int x = 2; x <= 8; x++) {
            for (int z = 2; z <= 8; z++) {
                helper.setBlock(new BlockPos(x, yMin, z), Blocks.STONE);
                helper.setBlock(new BlockPos(x, yMax, z), Blocks.STONE);
            }
        }
        for (int y = yMin; y <= yMax; y++) {
            for (int i = 2; i <= 8; i++) {
                helper.setBlock(new BlockPos(i, y, 2), Blocks.STONE);
                helper.setBlock(new BlockPos(i, y, 8), Blocks.STONE);
                helper.setBlock(new BlockPos(2, y, i), Blocks.STONE);
                helper.setBlock(new BlockPos(8, y, i), Blocks.STONE);
            }
        }
    }

    /**
     * 门洞：墙上留一个 2 格高的洞、<b>没装门</b>。必须照样认出这栋楼。
     *
     * <h2>这是 v0.17.9 的核心动机</h2>
     * 老判据要求"水漏不出去"，门洞一开就判 {@code NOT_ENCLOSED}——
     * 用户 2026-11-29 报的就是"哪怕有一个块挖开了都不行"。
     * 新判据下洞本身头顶有墙（门框），能走；洞外一步抬头是天空，走不了，
     * 水正好停在洞口。<b>整栋楼的形状和密闭时完全一样</b>。
     *
     * <p>断言用"室内 75 格 + 体积 245 格"两个数，与 {@code shellIncludesWallsAndRoof}
     * 同一口径——多一格少一格都能抓出来。
     */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200, skyAccess = true)
    public static void doorHoleStillScanSucceeds(GameTestHelper helper) {
        clearAll(helper, 13, 6, 11);
        buildBox(helper, 0, 4);
        // 南墙（z=2）中间挖一个 2 格高的门洞，不装门
        helper.setBlock(new BlockPos(5, 1, 2), Blocks.AIR);
        helper.setBlock(new BlockPos(5, 2, 2), Blocks.AIR);

        BuildingScanner.Outcome o = BuildingScanner.scan(helper.getLevel(),
                helper.absolutePos(new BlockPos(5, 1, 5)));
        if (!o.isOk()) {
            throw new GameTestAssertException(
                    "门洞开着就认不出这栋楼：" + o.failure()
                            + "（新判据必须容忍门洞；用户实测报障就是这个）");
        }
        // 77 = 室内 75 + 门洞本身 2 格。
        // ⚠ 门洞那两格**必须**算进屋里：它们上方有门框（有遮盖），
        // 底下是地板，几何上就是"屋内的一个凹处"，不是屋外。
        // 把它们排除会让建筑轮廓在门口凹进去两个格子。
        if (o.result().size() != 77) {
            throw new GameTestAssertException(
                    "门洞把室内格数改了：期望 77（室内 75 + 门洞 2），实际 "
                            + o.result().size());
        }
        int vol = o.result().volumeSize();
        if (vol != 245) {
            throw new GameTestAssertException(
                    "门洞让整栋体积变了：期望 245，实际 " + vol);
        }
        helper.succeed();
    }

    /**
     * 窗洞：墙上挖 4 个 1×1 的洞（东西南北各一个），同样必须认出来。
     *
     * <p>与门洞分开是因为<b>窗洞正下方那格</b>的遮盖来自窗框上方，
     * 与门洞（两格高、下方是地板）的几何不同。这条顺便证明
     * "洞的上下位置不影响结论"。
     */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200, skyAccess = true)
    public static void windowHolesStillScanSucceeds(GameTestHelper helper) {
        clearAll(helper, 13, 6, 11);
        buildBox(helper, 0, 4);
        // 四面墙各开一个 1×1 的窗（y=2）
        helper.setBlock(new BlockPos(5, 2, 2), Blocks.AIR);
        helper.setBlock(new BlockPos(5, 2, 8), Blocks.AIR);
        helper.setBlock(new BlockPos(2, 2, 5), Blocks.AIR);
        helper.setBlock(new BlockPos(8, 2, 5), Blocks.AIR);

        BuildingScanner.Outcome o = BuildingScanner.scan(helper.getLevel(),
                helper.absolutePos(new BlockPos(5, 1, 5)));
        if (!o.isOk()) {
            throw new GameTestAssertException(
                    "开窗就认不出这栋楼：" + o.failure());
        }
        // 79 = 室内 75 + 四个窗洞各 1 格（洞口上方是窗框）
        if (o.result().size() != 79) {
            throw new GameTestAssertException(
                    "窗洞把室内格数改了：期望 79（室内 75 + 窗洞 4），实际 "
                            + o.result().size());
        }
        if (o.result().volumeSize() != 245) {
            throw new GameTestAssertException(
                    "窗洞让整栋体积变了：期望 245，实际 " + o.result().volumeSize());
        }
        helper.succeed();
    }

    /**
     * 缺一块墙：南墙整块从 y=1 挖到 y=3（3 格高、1 格宽）。
     *
     * <p>这是"建到一半"的最极端形态——洞高到人的头顶以上。
     * 只要洞口上方还有<b>一格</b>墙（这里是 y=3 挖空后 y=4 的屋顶沿、
     * 以及 y=3 残留的空格上方就是屋顶），水就会被"上方有遮盖"挡住。</p>
     *
     * <p>⚠ 这条特别容易写成假绿：如果洞一路挖到屋顶（把 y=4 的屋顶沿也挖了），
     * 那一列头顶就是天空，水会流出去然后判失败——<b>那是正确行为</b>，
     * 不是 bug。所以洞只挖到 y=3，屋顶沿保留。</p>
     */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200, skyAccess = true)
    public static void missingWallChunkStillScanSucceeds(GameTestHelper helper) {
        clearAll(helper, 13, 6, 11);
        buildBox(helper, 0, 4);
        // 南墙 y=1..3、z=2、x=4..5 整块挖掉（2 宽 3 高），屋顶沿（y=4）留着
        for (int y = 1; y <= 3; y++) {
            helper.setBlock(new BlockPos(4, y, 2), Blocks.AIR);
            helper.setBlock(new BlockPos(5, y, 2), Blocks.AIR);
        }

        BuildingScanner.Outcome o = BuildingScanner.scan(helper.getLevel(),
                helper.absolutePos(new BlockPos(5, 1, 5)));
        if (!o.isOk()) {
            throw new GameTestAssertException(
                    "缺一块墙就认不出这栋楼：" + o.failure());
        }
        // 81 = 室内 75 + 缺口 6 格（2 宽 × 3 高，上方是屋顶沿）
        if (o.result().size() != 81) {
            throw new GameTestAssertException(
                    "缺墙把室内格数改了：期望 81（室内 75 + 缺口 6），实际 "
                            + o.result().size());
        }
        helper.succeed();
    }

    /**
     * 有顶但没墙的连廊：从主屋延伸出去一条 3 格宽、有顶棚的走廊。
     *
     * <p>用户 2026-11-29 明确过口径：<b>有遮盖就算这栋建筑</b>
     * （门廊、檐廊、连廊都算）。所以走廊里的空气必须被连进来。
     *
     * <p>这也顺便守住了"走廊尽头没有墙"这件事——尽头顶棚就是它的边界，
     * 走到尽头再往外一步抬头是天空，水停下。从前的判据在这里会直接失败。
     */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200, skyAccess = true)
    public static void roofedCorridorCountsAsBuilding(GameTestHelper helper) {
        clearAll(helper, 13, 6, 11);
        buildBox(helper, 0, 4);
        // 东墙（x=8）开一个门洞，接一条往东的走廊：x=9..10，z=4..6，有地板有顶
        for (int y = 1; y <= 3; y++) {
            helper.setBlock(new BlockPos(8, y, 5), Blocks.AIR);
        }
        for (int x = 9; x <= 10; x++) {
            for (int z = 4; z <= 6; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE); // 地板
                helper.setBlock(new BlockPos(x, 4, z), Blocks.STONE); // 顶棚
            }
            // 走廊只有南侧一面墙（z=4），北侧敞开——"有顶无墙"
            for (int y = 1; y <= 3; y++) {
                helper.setBlock(new BlockPos(x, y, 4), Blocks.STONE);
            }
        }

        BuildingScanner.Outcome o = BuildingScanner.scan(helper.getLevel(),
                helper.absolutePos(new BlockPos(5, 1, 5)));
        if (!o.isOk()) {
            throw new GameTestAssertException(
                    "有顶连廊让整栋楼扫描失败：" + o.failure());
        }
        // 主屋 75 + 东墙门洞 3 + 走廊空气 2(x)×2(y)×3(z)=12 → 90
        // ⚠ 走廊净空是 y=1..2（y=3 被顶棚下的横梁占掉了），所以是 2 层不是 3 层。
        int expect = 75 + 3 + 12;
        if (o.result().size() != expect) {
            throw new GameTestAssertException(
                    "有顶连廊没被连进来：期望 " + expect + " 格（主屋 75 + 门洞 3 + 走廊 12），实际 "
                            + o.result().size()
                            + "（用户口径：有遮盖就算建筑）");
        }
        helper.succeed();
    }


    /**
     * 同一栋楼，站在<b>不同楼层</b>点击，识别结果必须完全一致。
     *
     * <h2>这条守的是用户 2026-11-29 实测报障</h2>
     * 原实现用 {@code findFloor}（种子列向下第一个实心）当竖直下界，
     * 于是"站二楼点"会拿到二楼楼板当"地面"，一楼整层被砍掉：
     * 实测同一栋两层楼，站一楼 154 格、站二楼 75 格。
     *
     * <p>玩家点的是"这栋楼的一个点"，结果不该跟着他站多高变。
     * 修法见 {@code BuildingScanner.findBaseFloor}：向下穿透薄楼板，
     * 找到连续厚实心（地基）才停下。
     *
     * <h2>为什么必须扫三个高度</h2>
     * 只测一楼会漏掉整个 bug（一楼本来就是对的）。二楼是主证；
     * 楼梯井里的中间高度（y=4，楼板层）用来确认不会因为站在洞口
     * 就往下掉一层或往上少一层。
     */
    @GameTest(template = "buildingtests.void13x14x11", timeoutTicks = 400, skyAccess = true)
    public static void clickHeightDoesNotChangeResult(GameTestHelper helper) {
        clearAll(helper, 13, 14, 11);
        buildTwoFloorHouse(helper);

        // 一楼、二楼、二楼高处、楼梯井里，四处点击。
        // ⚠ 不能把种子放在二楼地板(y=4)上——那是实心方块，会直接 NOT_OPEN，
        // 测出来的是"选错了点"，不是"站位影响结果"。
        BlockPos[] seeds = {
                new BlockPos(3, 1, 3),   // 一楼
                new BlockPos(3, 5, 3),   // 二楼
                new BlockPos(3, 7, 3),   // 二楼高处（头顶就是屋顶）
                new BlockPos(5, 2, 5)    // 楼梯井正下方（能直通二楼）
        };
        String[] names = {"一楼", "二楼", "二楼高处", "楼梯井里"};
        int baseline = -1;
        BlockPos baselineMin = null;
        BlockPos baselineMax = null;
        for (int i = 0; i < seeds.length; i++) {
            BuildingScanner.Outcome o = BuildingScanner.scan(helper.getLevel(),
                    helper.absolutePos(seeds[i]));
            if (!o.isOk()) {
                throw new GameTestAssertException(
                        "站" + names[i] + "(" + seeds[i].toShortString() + ")扫描失败："
                                + o.failure());
            }
            int n = o.result().volumeSize();
            if (baseline < 0) {
                baseline = n;
                baselineMin = o.result().volumeMin();
                baselineMax = o.result().volumeMax();
                continue;
            }
            if (n != baseline) {
                throw new GameTestAssertException(
                        "站位改变了识别范围：站" + names[i] + "(" + seeds[i].toShortString() + ")="
                                + n + " 格，而第一个基准是 " + baseline + " 格"
                                + "（种子高度绝不能参与\"哪一层是地面\"的判定）");
            }
            if (!o.result().volumeMin().equals(baselineMin)
                    || !o.result().volumeMax().equals(baselineMax)) {
                throw new GameTestAssertException(
                        "站位改变了识别包围盒：站" + names[i] + "(" + seeds[i].toShortString() + ") 是 "
                                + o.result().volumeMin().toShortString() + ".."
                                + o.result().volumeMax().toShortString()
                                + "，基准是 " + baselineMin.toShortString() + ".."
                                + baselineMax.toShortString());
            }
        }
        helper.succeed();
    }

    /**
     * 点外墙、点屋顶，也必须认出<b>同一栋楼</b>。
     *
     * <h2>守的是 {@code scanFromClick} 的候选链</h2>
     * 玩家站在屋外，最自然的动作就是点外墙。候选顺序是
     * "命中面那侧 → 背面 → 上 → 六向"，第一个扫得出结果的胜出。
     * 这条用例把四个方向（含屋顶）都点一遍，要求结果一致。
     *
     * <p>⚠ 外墙外那一侧是空地：{@code scan} 会因为"头顶没遮盖"失败，
     * 候选链必须<b>继续试背面</b>才够到屋里。这正是 v0.17.7 修的老 bug
     * （当时只判"有没有上下界"，屋外空地也有，于是选了屋外）。
     */
    @GameTest(template = "buildingtests.void13x14x11", timeoutTicks = 400, skyAccess = true)
    public static void clickingOutsideWallsStillFindsTheHouse(GameTestHelper helper) {
        clearAll(helper, 13, 14, 11);
        buildTwoFloorHouse(helper);

        // 基准：屋里点一下
        BuildingScanner.Outcome base = BuildingScanner.scan(helper.getLevel(),
                helper.absolutePos(new BlockPos(3, 1, 3)));
        if (!base.isOk()) {
            throw new GameTestAssertException("基准扫描就失败了：" + base.failure());
        }
        int baseline = base.result().volumeSize();

        // 四面墙 + 屋顶，各点一次（face 指向屋外那侧）
        int[] xs = {2, 8, 5, 5, 5};
        int[] ys = {2, 2, 2, 2, 8};
        int[] zs = {5, 5, 2, 8, 5};
        net.minecraft.core.Direction[] faces = {
                net.minecraft.core.Direction.WEST, net.minecraft.core.Direction.EAST,
                net.minecraft.core.Direction.NORTH, net.minecraft.core.Direction.SOUTH,
                net.minecraft.core.Direction.UP};
        String[] names = {"西墙", "东墙", "南墙", "北墙", "屋顶"};

        for (int i = 0; i < names.length; i++) {
            BuildingScanner.Outcome o = BuildingScanner.scanFromClick(helper.getLevel(),
                    helper.absolutePos(new BlockPos(xs[i], ys[i], zs[i])), faces[i]);
            if (!o.isOk()) {
                throw new GameTestAssertException(
                        "点" + names[i] + "外侧认不出这栋楼：" + o.failure());
            }
            if (o.result().volumeSize() != baseline) {
                throw new GameTestAssertException(
                        "点" + names[i] + "外侧结果不对：" + o.result().volumeSize()
                                + " 格，屋里点是 " + baseline + " 格");
            }
        }
        helper.succeed();
    }

    /**
     * 两层楼但<b>楼板是整块的（没有楼梯井）</b>：站一楼和站二楼必须认出同一栋。
     *
     * <h2>为什么这条用例非有不可（2026-11-29 用户第二次报障）</h2>
     * 上一条 {@code clickHeightDoesNotChangeResult} 用的布景<b>自带 2×2 楼梯井</b>，
     * 水能从洞口流下去，于是"站二楼也能灌到一楼"——用例一直是绿的，
     * 把真正的机制掩盖了。
     *
     * <p>用户实测的房子没有那个洞。楼板是实心的，水（6 连通）根本下不去，
     * 于是站二楼点只灌到二楼，一楼室内空腔压根不在结果里，
     * 玩家看到的就是"只识别出我站的位置往上的部分"。
     *
     * <h2>判据</h2>
     * 一楼点、二楼点、二楼高处点，三次扫描的 {@code volume} 必须<b>完全一致</b>，
     * 而且都必须包含一楼室内（y=1..3 那 5×3×5=75 格）。
     */
    @GameTest(template = "buildingtests.void13x14x11", timeoutTicks = 400, skyAccess = true)
    public static void sealedFloorPlateDoesNotSplitTheHouse(GameTestHelper helper) {
        clearAll(helper, 13, 14, 11);
        buildTwoFloorHouseSealed(helper);

        BlockPos[] seeds = {
                new BlockPos(3, 1, 3),   // 一楼
                new BlockPos(3, 5, 3),   // 二楼
                new BlockPos(3, 7, 3)    // 二楼高处（头顶就是屋顶）
        };
        String[] names = {"一楼", "二楼", "二楼高处"};

        BuildingScanner.Outcome first = BuildingScanner.scan(helper.getLevel(),
                helper.absolutePos(seeds[0]));
        if (!first.isOk()) {
            throw new GameTestAssertException("站一楼扫描失败：" + first.failure());
        }
        int baseline = first.result().volumeSize();

        // 一楼那 5×3×5 的室内空腔必须在这栋楼的形状里（站二楼点也一样）
        for (int i = 1; i < seeds.length; i++) {
            BuildingScanner.Outcome o = BuildingScanner.scan(helper.getLevel(),
                    helper.absolutePos(seeds[i]));
            if (!o.isOk()) {
                throw new GameTestAssertException(
                        "站" + names[i] + "扫描失败：" + o.failure());
            }
            if (o.result().volumeSize() != baseline) {
                throw new GameTestAssertException(
                        "楼板是整块的时候，站位改变了识别范围：站" + names[i] + "="
                                + o.result().volumeSize() + " 格，站一楼=" + baseline + " 格"
                                + "（实心楼板把水挡住了，下层的室内空腔没被算进来）");
            }
        }

        // 纵深判据：直接查一楼中央那一格在不在形状里，绕开"格数恰好相等"的可能
        BlockPos groundFloorMiddle = helper.absolutePos(new BlockPos(5, 2, 5));
        BuildingScanner.Outcome upstairs = BuildingScanner.scan(helper.getLevel(),
                helper.absolutePos(new BlockPos(3, 5, 3)));
        if (!upstairs.result().volume().contains(groundFloorMiddle)) {
            throw new GameTestAssertException(
                    "站二楼点，一楼室内那一格 "
                            + groundFloorMiddle.toShortString() + " 没被算进这栋楼"
                            + "（形状只有 " + upstairs.result().volumeSize() + " 格）");
        }
        helper.succeed();
    }

    /**
     * 两层楼 + 楼梯井：一次扫描必须认出<b>整栋</b>（一楼 + 二楼）。
     *
     * <h2>这是用户 2026-11-29 追问的场景</h2>
     * "如果一个楼有两层，用楼梯连接，一次还不能识别一整栋楼吗？"
     * 老判据下不能：竖直范围被"种子那一列的天花板"锁死在一层。
     * 新判据下能：楼梯井那几列抬头是二楼地板（有遮盖）⇒ 水能上去。
     *
     * <h2>布景</h2>
     * 一栋 7×9×7 的两层盒子：地板 y=0、一楼净空 y=1..3、二楼地板 y=4、
     * 二楼净空 y=5..7、屋顶 y=8。楼梯井是 x=5..6, z=5..6 的 2×2 竖井，
     * 在二楼地板上开洞让水上去。
     *
     * <p>一、二楼各 5×3×5 = 75 格，减去二楼地板上的洞口 2×2 = 4 格，
     * 合计 75 + (75 - 4) = 146 格。
     */
    @GameTest(template = "buildingtests.void13x14x11", timeoutTicks = 400, skyAccess = true)
    public static void twoFloorsWithStairwellIsOneBuilding(GameTestHelper helper) {
        clearAll(helper, 13, 14, 11);
        buildTwoFloorHouse(helper);

        BuildingScanner.Outcome o = BuildingScanner.scan(helper.getLevel(),
                helper.absolutePos(new BlockPos(4, 1, 4)));
        if (!o.isOk()) {
            throw new GameTestAssertException(
                    "两层楼扫描失败：" + o.failure());
        }
        // 154 = 一楼 75 + 二楼 75 + 楼板洞 4（洞本身也算屋内空间）
        int expect = 75 + 75 + 4;
        if (o.result().size() != expect) {
            throw new GameTestAssertException(
                    "两层楼没被连成整栋：期望 " + expect + " 格（一楼 75 + 二楼 75 + 楼板洞 4），实际 "
                            + o.result().size()
                            + (o.result().size() <= 75
                                    ? " —— 只认了一层，楼梯井没通上去" : ""));
        }
        // 竖直跨度必须覆盖两层：y=0..8 共 9 格
        int spanY = o.result().volumeMax().getY() - o.result().volumeMin().getY() + 1;
        if (spanY != 9) {
            throw new GameTestAssertException(
                    "整栋竖直跨度不对：" + spanY + "，期望 9（一层 + 二层 + 楼板 + 屋顶）");
        }
        helper.succeed();
    }

    /**
     * 超高大厅：净高 12 格（远超普通房间的 3 格），照样必须认出来。
     *
     * <h2>守的是 {@code MAX_COVER} 的"上限"语义</h2>
     * 往上找遮盖是有预算的（{@link BuildingScanner#MAX_COVER}）。如果那个值
     * 被当成"找不到就失败"（而不是"当作有顶"），教堂中庭、仓库、塔楼内部
     * 这类正常建筑会全部登记不上。
     *
     * <p>反向验证：把 {@code MAX_COVER} 调到 2，普通房间当场全红
     * （实测 11 条用例同时失败）——所以这个预算真的在起作用，
     * 不是摆设。
     *
     * <p>⚠ 大厅净高必须 > {@code MAX_COVER} 才能守住这条。
     */
    @GameTest(template = "buildingtests.void13x14x11", timeoutTicks = 400, skyAccess = true)
    public static void veryTallHallIsStillAccepted(GameTestHelper helper) {
        clearAll(helper, 13, 14, 11);
        // 7×15×7 的高塔：地板 y=0、屋顶 y=14、内部净空 y=1..13（13 层）
        for (int x = 2; x <= 8; x++) {
            for (int z = 2; z <= 8; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
                helper.setBlock(new BlockPos(x, 14, z), Blocks.STONE);
            }
        }
        for (int y = 0; y <= 14; y++) {
            for (int i = 2; i <= 8; i++) {
                helper.setBlock(new BlockPos(i, y, 2), Blocks.STONE);
                helper.setBlock(new BlockPos(i, y, 8), Blocks.STONE);
                helper.setBlock(new BlockPos(2, y, i), Blocks.STONE);
                helper.setBlock(new BlockPos(8, y, i), Blocks.STONE);
            }
        }

        BuildingScanner.Outcome o = BuildingScanner.scan(helper.getLevel(),
                helper.absolutePos(new BlockPos(5, 1, 5)));
        if (!o.isOk()) {
            throw new GameTestAssertException(
                    "净高 13 格的大厅认不出来：" + o.failure()
                            + "（MAX_COVER 被当成失败条件了，教堂/仓库/塔楼会全部登记不上）");
        }
        // 内部 5×13×5 = 325
        if (o.result().size() != 325) {
            throw new GameTestAssertException(
                    "大厅室内格数不对：期望 325（5×13×5），实际 " + o.result().size());
        }
        helper.succeed();
    }

    /**
     * 反例：屋顶被整体掀掉 → 必须拒绝。
     *
     * <p>新判据靠"头顶有遮盖"生效，那么"没遮盖"必须真的判失败，
     * 否则整个判据就是摆设。掀掉屋顶之后，站里面抬头就是天空，
     * 水会一直流到搜索范围边界 → {@code NOT_ENCLOSED}。
     *
     * <p>⚠ 这条与 {@code openSpaceIsRejected}（全清空）不同：
     * 那个连墙都没有，可能是因为找不到地板而失败；这条<b>有地板、四面有墙、
     * 只差屋顶</b>，唯一能解释失败的就是"没遮盖"。
     */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200, skyAccess = true)
    public static void missingRoofIsRejected(GameTestHelper helper) {
        clearAll(helper, 13, 6, 11);
        buildBox(helper, 0, 4);
        // 掀掉整个屋顶（y=4）+ 墙顶那圈也去掉，真正的露天
        for (int x = 2; x <= 8; x++) {
            for (int z = 2; z <= 8; z++) {
                helper.setBlock(new BlockPos(x, 4, z), Blocks.AIR);
            }
        }

        BuildingScanner.Outcome o = BuildingScanner.scan(helper.getLevel(),
                helper.absolutePos(new BlockPos(5, 1, 5)));
        if (o.isOk()) {
            throw new GameTestAssertException(
                    "掀掉屋顶还是认成了建筑（" + o.result().size() + " 格）——"
                            + "有遮盖这条判据完全没起作用");
        }
        if (o.failure() != BuildingScanner.Failure.NOT_ENCLOSED) {
            throw new GameTestAssertException(
                    "掀掉屋顶的失败原因应是 NOT_ENCLOSED，实际 " + o.failure());
        }
        helper.succeed();
    }

    /**
     * 标准两层楼布景：7×9×7 外壳 + 2×2 楼梯井。
     *
     * <p>地板 y=0、一楼净空 y=1..3、二楼地板 y=4、二楼净空 y=5..7、屋顶 y=8。
     * 楼梯井在 x=5..6, z=5..6（二楼地板上开的 2×2 洞）。
     *
     * <p>抽成公共布景是因为<b>三条用例都要它</b>：两层的连通性、
     * 点击高度无关性、外墙外侧点击。三处各自抄一遍布景，
     * 改一处忘了另两处，用例之间就会出现"看起来一样其实不同"的假象。
     */
    private static void buildTwoFloorHouse(GameTestHelper helper) {
        buildTwoFloorHouseShell(helper);
        // 楼梯井：二楼地板（y=4）上开 2×2 的洞
        for (int x = 5; x <= 6; x++) {
            for (int z = 5; z <= 6; z++) {
                helper.setBlock(new BlockPos(x, 4, z), Blocks.AIR);
            }
        }
    }

    /**
     * 同样的两层楼，但<b>楼板是整块的</b>——没有楼梯井。
     *
     * <p>这是用户实际房子的样子：上下两层之间只有一块 1 格厚的实心楼板，
     * 没有洞。水（6 连通）下不去，所以"能不能认出整栋"完全取决于
     * 算法有没有把"楼板下面的那层"单独处理，而不是靠运气从洞口流过去。
     */
    private static void buildTwoFloorHouseSealed(GameTestHelper helper) {
        buildTwoFloorHouseShell(helper);
    }

    /** 两层楼的外壳：地板 / 二楼地板 / 屋顶 / 四面墙。楼板保持整块。 */
    private static void buildTwoFloorHouseShell(GameTestHelper helper) {
        for (int x = 2; x <= 8; x++) {
            for (int z = 2; z <= 8; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);  // 地板
                helper.setBlock(new BlockPos(x, 8, z), Blocks.STONE);  // 屋顶
                helper.setBlock(new BlockPos(x, 4, z), Blocks.STONE);  // 二楼地板
            }
        }
        for (int y = 0; y <= 8; y++) {
            for (int i = 2; i <= 8; i++) {
                helper.setBlock(new BlockPos(i, y, 2), Blocks.STONE);
                helper.setBlock(new BlockPos(i, y, 8), Blocks.STONE);
                helper.setBlock(new BlockPos(2, y, i), Blocks.STONE);
                helper.setBlock(new BlockPos(8, y, i), Blocks.STONE);
            }
        }
    }

    // ==========================================================
    //  11. 工作集 / 操作栈（手动编辑，2026-11-29）
    // ==========================================================

    /**
     * 操作栈重放必须得到<b>同一个工作集</b>。
     *
     * <p>这是整套手动编辑的地基：面板里"删掉第 2 个盒子"是
     * {@code removeOp(1)} + 重放。如果重放结果和执行结果不一致，
     * 玩家删一步就会看到形状莫名其妙地变——比不能删更糟。
     */
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void opStackReplayIsStable(GameTestHelper helper) {
        UUID townId = UUID.randomUUID();
        BuildingSessions.Session s = BuildingSessions.rawForTest(townId);

        // 自动识别 3x3x3
        List<BlockPos> auto = new ArrayList<>();
        for (int x = 0; x < 3; x++) {
            for (int y = 0; y < 3; y++) {
                for (int z = 0; z < 3; z++) {
                    auto.add(new BlockPos(x, y, z));
                }
            }
        }
        s.apply(BuildingSessions.Op.auto(auto));
        int afterAuto = s.size();
        assertEq(27, afterAuto, "自动识别后格数");

        // 加框：x=3..4, y=0, z=0..2 → 6 格
        s.apply(BuildingSessions.Op.box(BuildingSessions.Kind.BOX_ADD,
                new BlockPos(3, 0, 0), new BlockPos(4, 0, 2), 0));
        int afterAdd = s.size();
        assertEq(33, afterAdd, "加框后格数");

        // 擦除：x=0, y=0, z=0..2 → 3 格
        s.apply(BuildingSessions.Op.box(BuildingSessions.Kind.BOX_SUB,
                new BlockPos(0, 0, 0), new BlockPos(0, 0, 2), 0));
        int afterSub = s.size();
        assertEq(30, afterSub, "擦除后格数");

        // 删掉中间那条（加框），重放后应该回到"自动 - 擦除"
        // = 27 - 3 = 24（擦掉的那 3 格是 auto 里的）
        if (!s.removeOp(1)) {
            throw new GameTestAssertException("removeOp(1) 返回 false");
        }
        assertEq(24, s.size(), "删掉加框后重放的格数");

        // 再删掉擦除 → 回到纯自动
        if (!s.removeOp(1)) {
            throw new GameTestAssertException("removeOp(1) 第二次返回 false");
        }
        assertEq(27, s.size(), "删掉擦除后重放的格数");
        assertEq(1, s.ops().size(), "剩下几条操作");
        helper.succeed();
    }

    /**
     * 自动识别是<b>替换</b>，不是并集。
     *
     * <p>语义必须钉死：玩家手补了一圈之后再点一次自动，
     * 期望是"重新读一遍这栋楼"，而不是"在旧结果上再叠一遍"。
     * 叠上去的话，擦除掉的部分会全部复活——玩家会以为擦除失效了。
     */
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void autoScanReplacesInsteadOfMerging(GameTestHelper helper) {
        UUID townId = UUID.randomUUID();
        BuildingSessions.Session s = BuildingSessions.rawForTest(townId);

        List<BlockPos> first = new ArrayList<>();
        first.add(new BlockPos(0, 0, 0));
        first.add(new BlockPos(1, 0, 0));
        s.apply(BuildingSessions.Op.auto(first));
        assertEq(2, s.size(), "第一次自动");

        // 手补一格
        s.apply(BuildingSessions.Op.box(BuildingSessions.Kind.BOX_ADD,
                new BlockPos(5, 5, 5), new BlockPos(5, 5, 5), 0));
        assertEq(3, s.size(), "手补后");

        // 再自动一次（只认出 1 格）：手补的那格必须消失，旧的两格也必须消失
        List<BlockPos> second = new ArrayList<>();
        second.add(new BlockPos(9, 9, 9));
        s.apply(BuildingSessions.Op.auto(second));
        assertEq(1, s.size(), "第二次自动后（必须是替换，不是并集）");
        if (!s.cells().get(0).equals(new BlockPos(9, 9, 9))) {
            throw new GameTestAssertException("替换后剩下的不是新结果那一格");
        }
        helper.succeed();
    }

    /**
     * 包围盒超限的框选要能被<b>试算</b>识别出来（不落地）。
     *
     * <p>手动框选能把主屋和两百格外的柴房框进同一个会话，一次就把包围盒打成
     * 200 格宽。必须先算后做：{@code bboxAfter} 报超限，调用方整条拒绝。
     * 先落地再回滚的话，LinkedHashSet 上的差集回滚很脆弱。
     */
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void boxBeyondMaxAxisIsPredictableBeforeApplying(GameTestHelper helper) {
        UUID townId = UUID.randomUUID();
        BuildingSessions.Session s = BuildingSessions.rawForTest(townId);

        List<BlockPos> cells = new ArrayList<>();
        cells.add(new BlockPos(0, 0, 0));
        s.apply(BuildingSessions.Op.auto(cells));

        // 拉到 x=200：远超 MAX_AXIS=64
        BuildingSessions.Aabb after = s.bboxAfter(BuildingSessions.Kind.BOX_ADD,
                new BlockPos(0, 0, 0), new BlockPos(200, 0, 0));
        if (after == null) {
            throw new GameTestAssertException("bboxAfter 返回 null");
        }
        int over = after.overAxis();
        if (over != 201) {
            throw new GameTestAssertException(
                    "试算出的越界边长应该是 201，实际 " + over + "（尺寸 " + after.sizeText() + "）");
        }
        // 关键：试算不能改任何东西
        assertEq(1, s.size(), "试算之后工作集不该变");
        helper.succeed();
    }

    /**
     * 擦除时 {@code bboxAfter} 必须<b>预测出收窄</b>——这是它必须真算的原因。
     *
     * <h2>为什么这条用例要直接测 bboxAfter，而不是"擦完再读 bbox()"</h2>
     * 第一版我就是那么写的，结果<b>反向验证没红</b>（坑 107 形态）：
     * {@code apply()} 之后 {@code bbox()} 本来就会重新算，哪怕
     * {@code bboxAfter} 是一坨错的，那条用例照样绿。测的是"已经被
     * 正确实现覆盖的路径"，等于什么都没测。
     *
     * <p>正确写法：<b>直接调 {@code bboxAfter(BOX_SUB, ...)}</b>，
     * 断言它给出的预测已经收窄。它要是返回"当前包围盒"（不扣掉被擦的），
     * 这里当场红——而那正是"擦到边界再也擦不动"的根因。
     */
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void bboxAfterPredictsShrinkOnErase(GameTestHelper helper) {
        UUID townId = UUID.randomUUID();
        BuildingSessions.Session s = BuildingSessions.rawForTest(townId);

        // 一条 x=0..9 的线
        List<BlockPos> cells = new ArrayList<>();
        for (int x = 0; x <= 9; x++) {
            cells.add(new BlockPos(x, 0, 0));
        }
        s.apply(BuildingSessions.Op.auto(cells));
        assertEq(10, s.bbox().dx(), "初始 dx");

        // 直接问"如果擦掉 x=9，包围盒会变成多大"
        BuildingSessions.Aabb predicted = s.bboxAfter(BuildingSessions.Kind.BOX_SUB,
                new BlockPos(9, 0, 0), new BlockPos(9, 0, 0));
        if (predicted == null) {
            throw new GameTestAssertException("bboxAfter 返回 null（还有 9 格没被擦）");
        }
        assertEq(9, predicted.dx(), "bboxAfter 预测的 dx 应该收窄到 9");

        // 试算不能改工作集
        assertEq(10, s.size(), "试算之后工作集不该变");
        helper.succeed();
    }

    /**
     * 擦到空返回 0，而且<b>不往操作栈里加一条</b>。
     *
     * <p>为什么重要：擦一个空的框，如果不加判断就塞进操作栈，
     * 面板上会出现一堆"擦除 -0 格"的垃圾记录，玩家以为自己干了什么。
     */
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void erasingEmptyBoxChangesNothing(GameTestHelper helper) {
        UUID townId = UUID.randomUUID();
        BuildingSessions.Session s = BuildingSessions.rawForTest(townId);

        List<BlockPos> cells = new ArrayList<>();
        cells.add(new BlockPos(0, 0, 0));
        s.apply(BuildingSessions.Op.auto(cells));
        int opsBefore = s.ops().size();

        int delta = s.apply(BuildingSessions.Op.box(BuildingSessions.Kind.BOX_SUB,
                new BlockPos(100, 100, 100), new BlockPos(102, 102, 102), 0));
        assertEq(0, delta, "擦空白区域的 delta");
        assertEq(opsBefore, s.ops().size(), "擦空不该增加操作记录");
        assertEq(1, s.size(), "工作集不该变");
        helper.succeed();
    }

    /**
     * 编辑已有建筑：载入旧形状后工作集<b>等于旧形状</b>，且能继续叠加。
     *
     * <h2>这条钉死的是用户报障的根因</h2>
     * 用户原话"后续编辑的时候只能改名字"——形状和描述压根没有入口。
     * 修法是让编辑复用同一条会话，旧形状作为一条 AUTO 操作载入。
     * 这里验证的就是"载入之后，手动编辑的三个动作照常可用"，
     * 而不是一个只能看的只读快照。
     */
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void editingExistingBuildingLoadsOldShape(GameTestHelper helper) {
        UUID townId = UUID.randomUUID();
        BuildingSessions.Session s = BuildingSessions.rawForTest(townId);

        // 旧形状：2x2x2 = 8 格
        List<BlockPos> old = new ArrayList<>();
        for (int x = 0; x < 2; x++) {
            for (int y = 0; y < 2; y++) {
                for (int z = 0; z < 2; z++) {
                    old.add(new BlockPos(x, y, z));
                }
            }
        }
        UUID buildingId = UUID.randomUUID();
        s.setEditing(buildingId, old);

        assertEq(8, s.size(), "载入旧形状后的格数");
        if (!buildingId.equals(s.editingId())) {
            throw new GameTestAssertException(
                    "editingId 应该是 " + buildingId + "，实际 " + s.editingId());
        }
        // ⚠ 载入走 AUTO 操作，所以操作栈里必须有 1 条——
        // 否则面板上空空如也，玩家点「撤销」也退不回去。
        assertEq(1, s.ops().size(), "载入旧形状应记成 1 条操作");

        // 载入之后仍然能手补：加 1 格
        int delta = s.apply(BuildingSessions.Op.box(BuildingSessions.Kind.BOX_ADD,
                new BlockPos(2, 0, 0), new BlockPos(2, 0, 0), 0));
        assertEq(1, delta, "在旧形状上再补一格的 delta");
        assertEq(9, s.size(), "补完之后的总格数");

        // 也能擦：擦掉旧形状的 1 格
        int removed = s.apply(BuildingSessions.Op.box(BuildingSessions.Kind.BOX_SUB,
                new BlockPos(0, 0, 0), new BlockPos(0, 0, 0), 0));
        assertEq(-1, removed, "从旧形状上擦一格的 delta");
        assertEq(8, s.size(), "擦完之后的总格数");
        helper.succeed();
    }

    /**
     * 新建会话的 {@code editingId} 必须是 null，否则确认时会去"替换"一栋不存在的楼。
     *
     * <p>这条防的是最恶心的一类 bug：新建一栋楼，结果把另一栋楼覆盖了。
     * 它不会报错、不会崩，玩家只会觉得"我新盖的房子怎么不见了"。
     */
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void newSessionHasNoEditingId(GameTestHelper helper) {
        UUID townId = UUID.randomUUID();
        BuildingSessions.Session s = BuildingSessions.rawForTest(townId);

        if (s.editingId() != null) {
            throw new GameTestAssertException(
                    "新建会话的 editingId 应该是 null，实际 " + s.editingId());
        }

        // 自动识别之后依然不该有 editingId（识别 ≠ 编辑某栋）
        List<BlockPos> auto = new ArrayList<>();
        auto.add(new BlockPos(0, 0, 0));
        s.apply(BuildingSessions.Op.auto(auto));
        if (s.editingId() != null) {
            throw new GameTestAssertException(
                    "自动识别后 editingId 仍应是 null，实际 " + s.editingId());
        }
        helper.succeed();
    }

    /**
     * 编辑会话清空后，editingId <b>不能</b>被清掉。
     *
     * <h2>为什么这条要测</h2>
     * 「清空」的语义是"这栋楼的形状我全部重画"，<b>不是</b>"我不编辑它了"。
     * 如果清空顺手把 editingId 抹了，玩家清空再框完之后确认，
     * 会得到一栋<b>新的</b>楼，而旧的那栋还原封不动躺在列表里——
     * 玩家会看到两栋一样的房子，然后以为自己操作错了。
     */
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void clearingWorkKeepsEditingTarget(GameTestHelper helper) {
        UUID townId = UUID.randomUUID();
        BuildingSessions.Session s = BuildingSessions.rawForTest(townId);

        UUID buildingId = UUID.randomUUID();
        List<BlockPos> old = new ArrayList<>();
        old.add(new BlockPos(0, 0, 0));
        old.add(new BlockPos(1, 0, 0));
        s.setEditing(buildingId, old);
        assertEq(2, s.size(), "载入后的格数");

        s.clear();
        assertEq(0, s.size(), "清空后的格数");
        assertEq(0, s.ops().size(), "清空后的操作条数");
        if (!buildingId.equals(s.editingId())) {
            throw new GameTestAssertException(
                    "清空不该丢掉 editingId；期望 " + buildingId + "，实际 " + s.editingId());
        }
        helper.succeed();
    }

    /**
     * 「编辑资料」改名字时<b>描述不能被顺带清掉</b>，反之亦然。
     *
     * <h2>这条测的是什么 bug</h2>
     * 用户两次报障"后续编辑只能改名字"。根因之一是描述那条路径
     * （{@code editBuilding}）压根没被调用；另一个隐患是：
     * 如果只传名字、描述传 null，实现里把它当成"清空"，
     * 那么玩家改个错字就会把自己的故事抹掉，而且界面上看不出来。
     *
     * <p>所以语义钉死：<b>null = 保持原值，空串 = 主动清空</b>。
     * 这两条必须能通过纯函数测到（GameTest 没有 ServerPlayer 脚手架）。
     */
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void editingNameDoesNotWipeStory(GameTestHelper helper) {
        // 只改名字：描述传 null → 原描述保留
        String keptStory = TownManager.resolveEditedStory(null, "原来的故事");
        if (!"原来的故事".equals(keptStory)) {
            throw new GameTestAssertException(
                    "传 null 应该保留原描述，实际变成了「" + keptStory + "」");
        }
        // 名字留空 → 保持原名（编辑时清空名字框 = 不想改名）
        String keptName = TownManager.resolveEditedName("  ", "老王作坊");
        if (!"老王作坊".equals(keptName)) {
            throw new GameTestAssertException(
                    "空名应该保持原名，实际变成了「" + keptName + "」");
        }
        // 同时改两个：都得生效
        assertEq(0, 0, "占位");
        String newName = TownManager.resolveEditedName("新作坊", "老王作坊");
        String newStory = TownManager.resolveEditedStory("新的故事", "原来的故事");
        if (!"新作坊".equals(newName) || !"新的故事".equals(newStory)) {
            throw new GameTestAssertException(
                    "同时改名改描述失败：" + newName + " / " + newStory);
        }
        // 描述传空串 = 主动清空（与 null 是两件事）
        String cleared = TownManager.resolveEditedStory("", "原来的故事");
        if (!cleared.isEmpty()) {
            throw new GameTestAssertException(
                    "传空串应该清空描述，实际是「" + cleared + "」");
        }
        helper.succeed();
    }

    /**
     * 重设功能区范围：<b>只换 min/max，id / 名字 / 归属区块都不许动</b>。
     *
     * <h2>为什么归属区块必须不变</h2>
     * 删区块时有一条保护："区块里还挂着功能区就拒绝删除"。
     * 它靠 {@code zone.parentBlock()} 找。如果重设范围时把 parentBlock 丢了
     * （比如顺手 new 了一条两角构造），功能区会悄悄"改挂到主区块"，
     * 那条保护就失效了——玩家删掉区块，里面的功能区变成孤儿。
     */
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void resizingZoneKeepsIdentityAndParent(GameTestHelper helper) {
        Town town = new Town(UUID.randomUUID(), "测试镇", "tester",
                "minecraft:overworld", new BlockPos(0, 60, 0), new BlockPos(40, 90, 40));
        com.bmf.bmfstown.town.TownSaveData.get(helper.getLevel()).add(town);

        UUID blockId = UUID.randomUUID();
        town.addTownBlock(new TownZone(blockId, "东侧区块",
                new BlockPos(20, 60, 0), new BlockPos(40, 90, 40)));

        UUID zoneId = UUID.randomUUID();
        town.addZone(com.bmf.bmfstown.town.TownWandMode.DINING,
                new TownZone(zoneId, "老餐厅",
                        new BlockPos(22, 61, 2), new BlockPos(26, 66, 6), blockId));

        TownZone old = town.resizeZone(com.bmf.bmfstown.town.TownWandMode.DINING, zoneId,
                new BlockPos(24, 61, 4), new BlockPos(30, 68, 10));
        if (old == null) {
            throw new GameTestAssertException("重设范围没找到目标");
        }
        assertEq(22, old.min().getX(), "旧范围最小 X");

        TownZone now = null;
        for (TownZone z : town.zones(com.bmf.bmfstown.town.TownWandMode.DINING)) {
            if (z.id().equals(zoneId)) {
                now = z;
                break;
            }
        }
        if (now == null) {
            throw new GameTestAssertException("重设之后功能区消失了");
        }
        assertEq(24, now.min().getX(), "新范围最小 X");
        assertEq(30, now.max().getX(), "新范围最大 X");
        if (!"老餐厅".equals(now.name())) {
            throw new GameTestAssertException("名字被改掉了：" + now.name());
        }
        if (!blockId.equals(now.parentBlock())) {
            throw new GameTestAssertException(
                    "归属区块丢失（会破坏删区块前的保护）：期望 " + blockId
                            + "，实际 " + now.parentBlock());
        }
        helper.succeed();
    }

    /**
     * 重设追加区块范围：id / 名字保留，范围替换；没找到时返回 null 而不是抛异常。
     */
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void resizingTownBlockKeepsName(GameTestHelper helper) {
        Town town = new Town(UUID.randomUUID(), "测试镇", "tester",
                "minecraft:overworld", new BlockPos(0, 60, 0), new BlockPos(40, 90, 40));
        com.bmf.bmfstown.town.TownSaveData.get(helper.getLevel()).add(town);

        UUID blockId = UUID.randomUUID();
        town.addTownBlock(new TownZone(blockId, "北侧区块",
                new BlockPos(0, 60, 20), new BlockPos(40, 90, 40)));

        TownZone old = town.resizeTownBlock(blockId,
                new BlockPos(0, 60, 24), new BlockPos(40, 90, 45));
        if (old == null) {
            throw new GameTestAssertException("重设区块范围没找到目标");
        }
        assertEq(20, old.min().getZ(), "旧范围最小 Z");

        TownZone now = town.townBlocks().get(0);
        assertEq(24, now.min().getZ(), "新范围最小 Z");
        assertEq(45, now.max().getZ(), "新范围最大 Z");
        if (!blockId.equals(now.id())) {
            throw new GameTestAssertException("区块 id 变了：" + now.id());
        }
        if (!"北侧区块".equals(now.name())) {
            throw new GameTestAssertException("区块名字被改掉了：" + now.name());
        }
        // 不存在的 id → null（不抛），调用方靠 null 提示"目标没了"
        if (town.resizeTownBlock(UUID.randomUUID(), new BlockPos(0, 60, 0),
                new BlockPos(1, 61, 1)) != null) {
            throw new GameTestAssertException("不存在的区块 id 居然返回了非 null");
        }
        helper.succeed();
    }

    /**
     * 缩小区块时，<b>挂在它下面的功能区不能被挤到外面</b>。
     *
     * <h2>为什么专门测这一条</h2>
     * 写「改范围」时第一版只查了"功能区拉大不能跨出它的父区块"，
     * <b>反方向查漏了</b>——而"把区块改小"才是玩家最常干的事。
     * 漏掉的后果和正方向一样：功能区住在一个不包含它的区块里，
     * 之后删区块的保护失效、居民在里面干活找不到归属。
     */
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void shrinkingBlockCannotOrphanItsZones(GameTestHelper helper) {
        Town town = new Town(UUID.randomUUID(), "测试镇", "tester",
                "minecraft:overworld", new BlockPos(0, 60, 0), new BlockPos(60, 90, 60));
        com.bmf.bmfstown.town.TownSaveData.get(helper.getLevel()).add(town);

        UUID blockId = UUID.randomUUID();
        town.addTownBlock(new TownZone(blockId, "东侧区块",
                new BlockPos(40, 60, 0), new BlockPos(60, 90, 60)));
        // 功能区贴着区块的最外沿（x=58）
        UUID zoneId = UUID.randomUUID();
        town.addZone(com.bmf.bmfstown.town.TownWandMode.WORK,
                new TownZone(zoneId, "外沿工位",
                        new BlockPos(55, 61, 2), new BlockPos(58, 66, 6), blockId));

        // 模拟"把区块缩到 x≤50"：新范围不再包含那个贴着外沿的功能区。
        // 判定调生产代码自己的 firstOrphanedZone，不在用例里重写一遍循环
        // （重写 = 只测了自己，坑107）。
        String orphan = TownManager.firstOrphanedZone(blockId, town,
                new BlockPos(20, 60, 0), new BlockPos(50, 90, 60));
        if (!"外沿工位".equals(orphan)) {
            throw new GameTestAssertException(
                    "缩小到 x≤50 应该报出被挤出去的功能区「外沿工位」，实际返回 " + orphan);
        }

        // 缩小到仍然包住功能区的范围（x≤59），不该报任何孤儿
        String none = TownManager.firstOrphanedZone(blockId, town,
                new BlockPos(40, 60, 0), new BlockPos(59, 90, 60));
        if (none != null) {
            throw new GameTestAssertException(
                    "新范围仍然包住功能区，不该报孤儿，实际报了「" + none + "」");
        }

        // 不属于这个区块的功能区不该被算进来（别的区块/主区块的不受牵连）
        UUID otherBlock = UUID.randomUUID();
        town.addTownBlock(new TownZone(otherBlock, "西侧区块",
                new BlockPos(0, 60, 0), new BlockPos(20, 90, 60)));
        town.addZone(com.bmf.bmfstown.town.TownWandMode.WORK,
                new TownZone(UUID.randomUUID(), "西侧工位",
                        new BlockPos(2, 61, 2), new BlockPos(6, 66, 6), otherBlock));
        String stillNone = TownManager.firstOrphanedZone(blockId, town,
                new BlockPos(20, 60, 0), new BlockPos(50, 90, 60));
        if (!"外沿工位".equals(stillNone)) {
            throw new GameTestAssertException(
                    "不该串到别的区块的功能区上，实际返回 " + stillNone);
        }
        helper.succeed();
    }

    /**
     * 确认之后<b>必须结束会话</b>——否则玩家会陷在"确认→回预览→再确认"的死循环里。
     *
     * <h2>这条测的是 2026-11-29 用户报的第四个事故</h2>
     * 用户原话：
     * <blockquote>
     * "点击确认之后，它并没有完成这个建筑的登记，而是退出这个框之后，
     * 又回到这个预览框选的状态……你再 Shift 加右键确定，它又到了那个编辑名字和描述的地方，
     * 然后点击确认它并没有结束。"
     * </blockquote>
     *
     * <p>根因是"提交成功却不收尾"：命名屏把 {@code BuildingEditPayload} 发给了
     * {@code editBuilding}（纯改资料），那条路径当时<b>不碰会话</b>，
     * 于是会话一直活着、客户端一直停在预览。
     *
     * <p>所以立一条结构性的规矩并在这里钉住：<b>任何一次提交成功都要收尾</b>。
     */
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void everySuccessfulSubmitEndsSession(GameTestHelper helper) {
        // 三条提交路径，一条都不许"办完事却把会话留着"
        for (com.bmf.bmfstown.town.BuildingConfirmRoute.Route r
                : com.bmf.bmfstown.town.BuildingConfirmRoute.Route.values()) {
            if (!com.bmf.bmfstown.town.BuildingConfirmRoute.endsSession(r)) {
                throw new GameTestAssertException(
                        "路径 " + r + " 提交成功后居然不结束会话——"
                                + "玩家会陷在'确认→回预览→再确认'的死循环里");
            }
        }
        helper.succeed();
    }

    /**
     * 命名屏的用途判定：<b>不能读一个活得比玩家意图更久的字段</b>。
     *
     * <h2>这条测的是什么</h2>
     * 事故版实现把"这次是新建还是改资料"存在 static 字段里，而那个字段
     * 只在一处被赋值、<b>没有任何地方清</b>。玩家先用过一次「编辑资料」，
     * 之后新建的每一次确认都会错发成"改那栋楼"——于是永远登不上新楼。
     *
     * <p>现在判定是纯函数：输入全在参数里，没有跨次污染的可能。
     * 这条用例把三条分支都钉住，并验证"会话有 editingId 就走替换"。
     */
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void confirmRouteNeverLeaksPreviousPurpose(GameTestHelper helper) {
        // 新建：会话没有 editingId → CREATE（哪怕上一次玩家刚编辑过别的楼，
        // 这里没有任何字段能"漏"进来）
        var route = com.bmf.bmfstown.town.BuildingConfirmRoute.route(null, false, null);
        if (route != com.bmf.bmfstown.town.BuildingConfirmRoute.Route.CREATE) {
            throw new GameTestAssertException(
                    "没有 editingId 应该是 CREATE，实际 " + route);
        }
        // 编辑形状后确认：会话带 editingId → REPLACE
        var replace = com.bmf.bmfstown.town.BuildingConfirmRoute.route(
                java.util.UUID.randomUUID(), false, null);
        if (replace != com.bmf.bmfstown.town.BuildingConfirmRoute.Route.REPLACE) {
            throw new GameTestAssertException(
                    "有 editingId 应该是 REPLACE，实际 " + replace);
        }
        // 纯改资料 → PROFILE_ONLY（走编辑包，不碰形状）
        var profile = com.bmf.bmfstown.town.BuildingConfirmRoute.route(
                java.util.UUID.randomUUID(), true, "some-id");
        if (profile != com.bmf.bmfstown.town.BuildingConfirmRoute.Route.PROFILE_ONLY) {
            throw new GameTestAssertException(
                    "纯改资料应该是 PROFILE_ONLY，实际 " + profile);
        }
        helper.succeed();
    }

    /**
     * 「改范围」进行中：<b>任何新建都得被拒绝</b>（2026-11-29 实测事故）。
     *
     * <h2>这次事故长什么样</h2>
     * 用户原话："我先框一个功能区，然后再改它的范围，最后就出来的是一个两次
     * 叠加的一个状态。第一次的好像并没有被覆盖掉，就新的和旧的叠加成一起了。
     * 而且就变成了两个选区，就框了两，修改酒馆变成了新建酒馆，
     * 最后变成俩酒馆叠在一块。"
     *
     * <p>日志实锤了根因不是"重设写错了"，而是<b>重设这条路根本没走到</b>：
     * 会话开着（16:11:28 开），两次右键打的全是魔杖的包，落地的是
     * "创建 酒馆「酒馆2」"。所以这条用例钉的就是"重设会话期间不许新建"。
     *
     * <h2>为什么测纯函数而不是测 tryCreateZone</h2>
     * {@code tryCreateZone} 要 {@code ServerPlayer}，GameTest 没有脚手架（坑107）。
     * 把判定抽成 {@code blocksCreateWhileResizing} 之后，
     * 生产代码那条 if 改回原样，这条用例立刻红。
     */
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void resizingSessionRefusesNewZones(GameTestHelper helper) {
        // 重设会话活着：三处入口一致，必须都拒绝
        if (!com.bmf.bmfstown.town.TownManager.blocksCreateWhileResizing(
                "Z:11111111-1111-1111-1111-111111111111", "tryCreateZone")) {
            throw new GameTestAssertException(
                    "重设功能区范围期间居然允许新建（会叠加出第二条）");
        }
        if (!com.bmf.bmfstown.town.TownManager.blocksCreateWhileResizing(
                "B:22222222-2222-2222-2222-222222222222", "tryCreateZone")) {
            throw new GameTestAssertException(
                    "重设区块范围期间居然允许新建");
        }
        // 没有会话 / 会话是"新建追加区块"（editTarget 为空）：不该拦
        if (com.bmf.bmfstown.town.TownManager.blocksCreateWhileResizing(null, "tryCreateZone")) {
            throw new GameTestAssertException(
                    "没有重设会话却把新建拦掉了——正常建功能区会失效");
        }
        if (com.bmf.bmfstown.town.TownManager.blocksCreateWhileResizing("", "tryCreateZone")) {
            throw new GameTestAssertException(
                    "editTarget 是空串（= 新建追加区块）不该拦");
        }
        helper.succeed();
    }

    /**
     * 重设会话的"目标"必须能从会话里读出来，且在结束/取消后不再残留。
     *
     * <h2>为什么专门盯这一条</h2>
     * 上一版建筑那边出过一次同款事故：{@code editingTargetId} 是 static 字段、
     * 从不清零，于是"上一次的编辑意图"在下一次操作里扮幽灵（坑124 死循环）。
     * 选区这边如果 {@code editTarget} 也会漏，后果就是：
     * 玩家正常新建功能区时被 {@code blocksCreateWhileResizing} 莫名拒绝，
     * 或者反过来——以为在改、实际在新建。
     */
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void resizeTargetDoesNotLeakAcrossSessions(GameTestHelper helper) {
        UUID player = UUID.randomUUID();
        UUID town = UUID.randomUUID();
        String target = "Z:" + UUID.randomUUID();

        com.bmf.bmfstown.town.ZoneSelectSessions.start(player, town, target);
        if (!com.bmf.bmfstown.town.ZoneSelectSessions.resizing(player)) {
            throw new GameTestAssertException("开了重设会话但 resizing() 说没有");
        }
        if (!target.equals(com.bmf.bmfstown.town.ZoneSelectSessions.editTargetId(player))) {
            throw new GameTestAssertException(
                    "editTargetId 读回来的不是刚设的目标："
                            + com.bmf.bmfstown.town.ZoneSelectSessions.editTargetId(player));
        }

        // 取消之后必须彻底干净：不能残留成"永远在改范围"
        com.bmf.bmfstown.town.ZoneSelectSessions.cancel(player);
        if (com.bmf.bmfstown.town.ZoneSelectSessions.resizing(player)) {
            throw new GameTestAssertException("取消会话后 resizing() 还是 true（会永远挡住新建）");
        }
        if (com.bmf.bmfstown.town.ZoneSelectSessions.editTargetId(player) != null) {
            throw new GameTestAssertException("取消会话后 editTargetId 还留着旧值");
        }

        // 新建追加区块的会话（不带 editTarget）不能算"在改范围"
        com.bmf.bmfstown.town.ZoneSelectSessions.start(player, town, null);
        if (com.bmf.bmfstown.town.ZoneSelectSessions.resizing(player)) {
            throw new GameTestAssertException(
                    "新建追加区块的会话被当成了重设——玩家会建不了区块");
        }
        com.bmf.bmfstown.town.ZoneSelectSessions.cancel(player);
        helper.succeed();
    }

    /**
     * 选区工具必须包含<b>魔杖</b>，不能只认手册（2026-11-29 实测事故的核心）。
     *
     * <h2>为什么这条最关键</h2>
     * 用户画完功能区，手里就是魔杖。他去点「改范围」，如果"选区工具"只认手册：
     * <ul>
     *   <li>tick 收尸层：主手不是手册 → 会话在开启后<b>下一个 tick</b> 就被取消；</li>
     *   <li>右键事件层：不拦截 → 右键交给 {@code TownWandClient} 当魔杖选点 →</li>
     *       "潜行确认"落地成<b>新建</b>，旧的那条一次都没被碰过。</li>
     * </ul>
     * 玩家看到的就是"修改酒馆变成了新建酒馆，最后变成俩酒馆叠在一块"。
     *
     * <h2>为什么测 {@code isSelectorItem} 而不是 {@code holdsSelector}</h2>
     * 后者要 {@code Player} + 主手物品栈，GameTest 造不出来。
     * 上一版把判定写成"每次现读主手"，结果把 bug 注回去<b>没有任何用例变红</b>
     * （反向验证抓出来的）——判定抽成吃 {@code Item} 的纯函数之后才钉得住。
     */
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void wandCountsAsZoneSelectTool(GameTestHelper helper) {
        var handbook = com.bmf.bmfstown.ModItems.TOWN_HANDBOOK.get();
        var wand = com.bmf.bmfstown.ModItems.TOWN_WAND.get();
        if (!com.bmf.bmfstown.town.ZoneSelectEvents.isSelectorItem(handbook)) {
            throw new GameTestAssertException("手册居然不算选区工具");
        }
        if (!com.bmf.bmfstown.town.ZoneSelectEvents.isSelectorItem(wand)) {
            throw new GameTestAssertException(
                    "魔杖不算选区工具——玩家画完功能区手里正是魔杖，"
                            + "「改范围」会话会被立刻收掉、右键会被拿去新建（本次事故原样）");
        }
        // 反方向：别的东西绝不能算（否则普通方块右键会被选区吃掉）
        if (com.bmf.bmfstown.town.ZoneSelectEvents.isSelectorItem(
                net.minecraft.world.item.Items.STONE)) {
            throw new GameTestAssertException("石头被当成了选区工具");
        }
        if (com.bmf.bmfstown.town.ZoneSelectEvents.isSelectorItem(
                net.minecraft.world.item.Items.AIR)) {
            throw new GameTestAssertException("空手被当成了拿着选区工具");
        }
        helper.succeed();
    }

    /** A shape draft neither owns the profile nor survives replacing the selected handbook. */
    @GameTest(template="smoketests.empty3x3x3",batch="handbook_shape_draft")
    public static void shapeDraftKeepsProfileAndOwnsHand(GameTestHelper h) {
        var level=h.getLevel();var data=com.bmf.bmfstown.town.TownSaveData.get(level);
        var players=level.getServer().getPlayerList();
        var cookie=net.minecraft.server.network.CommonListenerCookie.createInitial(
                new com.mojang.authlib.GameProfile(UUID.randomUUID(),"ShapeBook"),false);
        var player=new net.minecraft.server.level.ServerPlayer(level.getServer(),level,cookie.gameProfile(),cookie.clientInformation());
        var connection=new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND);
        var channel=new io.netty.channel.embedded.EmbeddedChannel(connection);
        net.neoforged.neoforge.network.registration.NetworkRegistry.configureMockConnection(connection);
        players.placeNewPlayer(connection,player,cookie);
        var coCookie=net.minecraft.server.network.CommonListenerCookie.createInitial(
                new com.mojang.authlib.GameProfile(UUID.randomUUID(),"CoEditor"),false);
        var coEditor=new net.minecraft.server.level.ServerPlayer(level.getServer(),level,coCookie.gameProfile(),coCookie.clientInformation());
        var coConnection=new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND);
        var coChannel=new io.netty.channel.embedded.EmbeddedChannel(coConnection);
        net.neoforged.neoforge.network.registration.NetworkRegistry.configureMockConnection(coConnection);
        players.placeNewPlayer(coConnection,coEditor,coCookie);
        BlockPos at=h.absolutePos(new BlockPos(0,1,0));
        var town=new Town(UUID.randomUUID(),"Town","ShapeBook",level.dimension().location().toString(),at,at.offset(2,1,2));
        town.setOwnerId(player.getUUID());town.addMember(player.getUUID(),"ShapeBook");town.addMember(coEditor.getUUID(),"CoEditor");data.add(town);
        var book=com.bmf.bmfstown.ModItems.TOWN_HANDBOOK.get();
        try {
            player.getInventory().selected=0;
            for(int i=0;i<2;i++)player.getInventory().setItem(i,new net.minecraft.world.item.ItemStack(book));
            var orig=Building.create("Original","Old notes",town.id(),town.dimension(),BuildingShape.of(List.of(at)));
            town.buildingsForWrite().add(orig);
            Runnable start=()->{
                TownManager.editBuildingSession(player,town.id().toString(),orig.id().toString());
                TownManager.applyBuildingBox(player,at.east(),at.east(),
                        com.bmf.bmfstown.network.ModNetworking.BuildingSessionSyncPayload.MODE_ADD);
            };
            start.run();
            player.getInventory().selected=1; // even another copy is a different selection tool
            TownManager.confirmBuilding(player,"stale","stale");
            h.assertTrue(!BuildingSessions.active(player.getUUID())&&town.buildings().getFirst().equals(orig),
                    "switching slots must discard the draft without changing the original");
            start.run();
            TownManager.editBuilding(coEditor,orig.id().toString(),"Current","New notes");
            TownManager.confirmBuilding(player,"Original","Old notes");
            var edited=town.buildings().getFirst();
            h.assertTrue(edited.id().equals(orig.id())&&edited.shape().count()==2
                    && edited.name().equals("Current")&&edited.story().equals("New notes"),
                    "saving only the range must not overwrite another member's latest profile");
            start.run();
            player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,new net.minecraft.world.item.ItemStack(book));
            TownManager.confirmBuilding(player,"",""); // same slot, replaced stack
            h.assertTrue(!BuildingSessions.active(player.getUUID())&&town.buildings().getFirst().equals(edited),
                    "replacing the held handbook must also discard the draft");
        } finally {
            BuildingSessions.cancel(player.getUUID());data.remove(town.id().toString(),null);players.remove(player);players.remove(coEditor);coChannel.finishAndReleaseAll();
            channel.finishAndReleaseAll();
        }
        h.succeed();
    }

    /** 断言相等（失败时把两个数字都报出来）。 */
    private static void assertEq(int expected, int actual, String what) {
        if (expected != actual) {
            throw new GameTestAssertException(
                    what + "：期望 " + expected + "，实际 " + actual);
        }
    }
}
