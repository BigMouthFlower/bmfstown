package com.bmf.bmfstown.town;

import com.bmf.bmfstown.network.ModNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * 城镇业务的唯一入口：创建、归属校验、改名、删除。
 *
 * <h2>为什么逻辑收在这里而不是散在物品/网络层</h2>
 * 魔杖确认、手册按钮最终都做同一件事——改 {@link TownSaveData}。
 * 收口在一个类里，规则（比如"子区域必须在城镇内"）只写一遍，
 * 哪个入口来调都不会漏。
 *
 * <h2>校验原则：服务端说了算</h2>
 * 手册 UI 只是"发起请求的遥控器"。改数据的每一个请求都在这里
 * 重新校验（ID 是否存在、名字是否合法），客户端不可信。
 */
public final class TownManager {

    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();

    /** 名字最长 24 个字，防止刷屏。 */
    private static final int MAX_NAME_LENGTH = 24;

    private TownManager() {
    }

    // ==========================================================
    //  创建
    // ==========================================================

    /**
     * 魔杖确认创建城镇。成功后清空魔杖选点，并给客户端推一份
     * 手册数据（open=true 让手册自动弹出，玩家立刻看到新城镇）。
     */
    public static void tryCreateTown(ServerPlayer player, BlockPos a, BlockPos b) {
        tryCreateTown(player, a, b, 50);
    }

    /** 建镇前必须先吃下白色种子；旧版年数参数不再改世界前史，保留重载兼容旧调用。 */
    public static void tryCreateTown(ServerPlayer player, BlockPos a, BlockPos b, int prehistoryYears) {
        ServerLevel level = player.serverLevel();
        if (!GuideProgress.get(level).hasEatenWhiteSeed(player)) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.town.need_white_seed"), false);
            return;
        }
        TownSaveData data = TownSaveData.get(level);

        Town overlap = data.findOverlapping(level.dimension().location().toString(), a, b);
        if (overlap != null) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.town.overlap", overlap.name()), false);
            return;
        }

        // 默认名是"数据"不是"文案"——定下来就存进存档了，
        // 所以在服务端取译文定稿（单人 = 客户端语言；专用服 = 服务端语言）
        String name = Component.translatable("name.bmfstown.town.default",
                data.townCount() + 1).getString();
        Town town = new Town(UUID.randomUUID(), name,
                player.getName().getString(),
                level.dimension().location().toString(), a, b);
        // 领地权限（v0.11.1）：建镇人 = 创建者（唯一可解散），也是初始成员
        town.setOwnerId(player.getUUID());
        town.addMember(player.getUUID(), player.getName().getString());
        data.add(town);
        var foreign = ForeignVisitsData.get(level);
        if (foreign.world.chronicle.years > 0) {
            foreign.world.chronicle.request(foreign, level, town, GuideProgress.seedDay(level.getServer().overworld()));
        }
        GuideProgress.get(level).discover(player, "permissions");

        player.displayClientMessage(Component.translatable(
                "msg.bmfstown.town.created", name,
                TownWandItem.fmt(town.min()), TownWandItem.fmt(town.max())), false);
        if (town.min().getY() == town.max().getY()) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.zone.flat_hint"), false);
        }
        ModNetworking.sendHandbookSync(player, true);
    }

    /**
     * 魔杖确认创建子区域（就餐区/住宅/工作区）。
     * 规则：整个选区必须完整落在同维度某城镇的**某个区块**（0 号外框或追加区块）内，
     * 功能区归属于该区块（v0.9.1 不连续选区）。
     */
    public static void tryCreateZone(ServerPlayer player, TownWandMode mode, BlockPos a, BlockPos b) {
        // ⚠ 硬挡：正在「改范围」的时候不许新建功能区（2026-11-29 实测事故）。
        // 玩家点「改范围」后以为在改旧的，如果这时走成了新建，
        // 结果是"多出一条新的、旧的纹丝不动"，两条叠在一起。
        // 客户端已经让路（TownWandClient 在选区会话中不接管右键），
        // 但网络包可能延迟或从别的入口进来，服务端必须自己再挡一次。
        if (blocksCreateWhileResizing(ZoneSelectSessions.editTargetId(player.getUUID()), "")) {
            String resizing = ZoneSelectSessions.editTargetId(player.getUUID());
            UUID editingTown = ZoneSelectSessions.townId(player.getUUID());
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.zoneblock.busy_resizing",
                    targetNameOrUnknown(editingTown == null ? null
                            : TownSaveData.get(player.serverLevel())
                                    .findTown(editingTown.toString()), resizing)), true);
            return;
        }
        ServerLevel level = player.serverLevel();
        TownSaveData data = TownSaveData.get(level);

        Town town = data.findContaining(level.dimension().location().toString(), a, b);
        if (town == null) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.zone.need_town",
                    Component.translatable(mode.displayName()),
                    Component.translatable(mode.displayName())), false);
            return;
        }
        // 判定归属区块：0 号外框优先，其次追加区块
        TownZone probe = new TownZone(UUID.randomUUID(), "", a, b);
        UUID parentBlock = null;
        if (!probe.inside(town.min(), town.max())) {
            for (TownZone block : town.townBlocks()) {
                if (probe.inside(block.min(), block.max())) {
                    parentBlock = block.id();
                    break;
                }
            }
        }

        // 默认名是"数据"不是"文案"——定下来就存进存档了，
        // 所以在服务端取译文定稿（单人 = 客户端语言；专用服 = 服务端语言）
        String kindName = Component.translatable(mode.displayName()).getString();
        String name = Component.translatable("name.bmfstown.zone.default",
                kindName, town.zones(mode).size() + 1).getString();
        TownZone created = new TownZone(UUID.randomUUID(), name, a, b, parentBlock);
        town.addZone(mode, created);
        data.setDirty();
        // 排障好帮手：范围对不对，一眼从日志看出（历史上 1x1x1 的锅不止一次）
        LOGGER.info("[BmfTown] {} 创建 {}「{}」范围 {}~{}",
                player.getName().getString(),
                kindName, name,
                created.min().toShortString(), created.max().toShortString());
        // 两点同高 = 薄片选区：床/箱子都放在地板"上面"一格，薄片里扫不到。
        // 不替玩家改范围，只提醒一句，要不要重选由玩家决定。
        if (created.min().getY() == created.max().getY()) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.zone.flat_hint"), false);
        }

        player.displayClientMessage(Component.translatable(
                "msg.bmfstown.zone.created", town.name(),
                Component.translatable(mode.displayName()), name), false);
        ModNetworking.sendHandbookSync(player, true);
    }

    // ==========================================================
    //  追加城镇区块（v0.9.1 不连续选区）
    // ==========================================================

    /**
     * 手册"增加选区"按钮：开启空手选区会话；**会话已激活时再点 = 取消**（可靠的取消通道，
     * 不依赖潜行竞速）。之后空手右键两个角 → {@link #confirmAppendBlock}；Shift+右键方块也可取消。
     */
    public static void startAppendBlock(ServerPlayer player, String townIdText) {
        // 与工坊登记会话互斥（都拦手册右键）
        if (RegisterSessions.cancel(player.getUUID())) {
            ModNetworking.sendRegisterSessionSync(player, false, "");
        }
        // 与建筑登记会话互斥（v0.17.6 补齐：三者都在拦手册右键）
        if (BuildingSessions.cancel(player.getUUID())) {
            ModNetworking.sendBuildingSync(player, false, "");
        }
        if (ZoneSelectSessions.cancel(player.getUUID())) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.zoneblock.canceled"), true);
            return;
        }
        Town town = TownSaveData.get(player.serverLevel()).findTown(townIdText);
        if (town == null) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.town.gone"), true);
            return;
        }
        if (!town.canManage(player)) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.town.not_member", town.name()), true);
            return;
        }
        if (!town.dimension().equals(player.serverLevel().dimension().location().toString())) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.zoneblock.wrong_dim"), true);
            return;
        }
        ZoneSelectSessions.start(player.getUUID(), town.id());
        ModNetworking.sendZoneSelectSync(player, true);
        player.displayClientMessage(Component.translatable(
                "msg.bmfstown.zoneblock.started", town.name()), false);
        player.displayClientMessage(Component.translatable(
                "msg.bmfstown.zoneblock.hint"), false);
    }

    /**
     * 空手选满两个角后创建追加区块。
     * 规则：同维度；与**任何**城镇的**任何**区块（含自己的）不重叠。
     * 成功后会话结束、推手册数据（open=true 让手册自动弹回）。
     */
    public static void confirmAppendBlock(ServerPlayer player, java.util.UUID townId,
                                          BlockPos a, BlockPos b) {
        ServerLevel level = player.serverLevel();
        TownSaveData data = TownSaveData.get(level);
        Town town = data.findTown(townId.toString());
        if (town != null && !town.canManage(player)) {
            ZoneSelectSessions.cancel(player.getUUID());
            ModNetworking.sendZoneSelectSync(player, false);
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.town.not_member", town.name()), true);
            return;
        }
        if (town == null) {
            ZoneSelectSessions.cancel(player.getUUID());
            ModNetworking.sendZoneSelectSync(player, false);
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.town.gone"), true);
            return;
        }

        Town overlap = data.findOverlapping(level.dimension().location().toString(), a, b);
        if (overlap != null && !overlap.id().equals(town.id())) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.town.overlap", overlap.name()), false);
            return;
        }
        // 与自己已有区块重叠也拒绝（区块相叠没有语义）
        if (boxesTouchSelf(town, a, b)) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.zoneblock.self_overlap"), true);
            return;
        }

        String name = Component.translatable("name.bmfstown.townblock.default",
                town.townBlocks().size() + 2).getString();
        TownZone created = new TownZone(java.util.UUID.randomUUID(), name, a, b);
        town.addTownBlock(created);
        data.setDirty();
        ZoneSelectSessions.cancel(player.getUUID());
        ModNetworking.sendZoneSelectSync(player, false);
        LOGGER.info("[BmfTown] {} 为城镇「{}」追加区块「{}」范围 {}~{}",
                player.getName().getString(), town.name(), name,
                created.min().toShortString(), created.max().toShortString());
        player.displayClientMessage(Component.translatable(
                "msg.bmfstown.zoneblock.created", town.name(), name,
                TownWandItem.fmt(created.min()), TownWandItem.fmt(created.max())), false);
        if (created.min().getY() == created.max().getY()) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.zone.flat_hint"), false);
        }
        ModNetworking.sendHandbookSync(player, true);
    }

    // ==========================================================
    //  改范围（v0.17.9）：功能区 / 追加区块整体重框
    // ==========================================================

    /**
     * 手册「改范围」按钮：开启选区会话，<b>选完的两个角写回已有目标</b>。
     *
     * <h2>为什么复用 {@link ZoneSelectSessions} 而不是新造一套</h2>
     * 玩家在这里做的事和「增加选区」完全一样：进世界、空手点两下、看预览。
     * 差别只在最后那一步——一个是新建、一个是替换。会话多带一个
     * {@code editTarget} 字段就够，选点/预览/取消/超时全部免费复用。
     *
     * <h2>为什么只做整体重框</h2>
     * 功能区是 AABB 两个角，要"加框/擦除"就得把它变成多个盒子的集合，
     * 而 {@code zone.contains()} 有十几个下游消费者。用户明确表态先不要
     * 那个复杂度，所以这里只换 min/max，id / 名字 / 归属区块都保留。
     *
     * @param targetId 手册的 {@code "Z:uuid"}（功能区）或 {@code "B:uuid"}（追加区块）
     */
    public static void startResizeZone(ServerPlayer player, String townIdText, String targetId) {
        if (targetId == null || !(targetId.startsWith("Z:") || targetId.startsWith("B:"))) {
            return;
        }
        // 与另外三个会话互斥（它们都要拦手册右键）
        if (RegisterSessions.cancel(player.getUUID())) {
            ModNetworking.sendRegisterSessionSync(player, false, "");
        }
        if (BuildingSessions.cancel(player.getUUID())) {
            ModNetworking.sendBuildingSync(player, false, "");
        }
        TownSaveData data = TownSaveData.get(player.serverLevel());
        Town town = data.findTown(townIdText);
        if (town == null) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.town.gone"), true);
            return;
        }
        if (!town.canManage(player)) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.town.not_member", town.name()), true);
            return;
        }
        if (!town.dimension().equals(player.serverLevel().dimension().location().toString())) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.zoneblock.wrong_dim"), true);
            return;
        }
        // 目标必须真的存在，否则选完两个角才发现没处写，玩家的时间白费
        if (resizeTargetOf(town, targetId) == null) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.zoneblock.gone"), true);
            return;
        }
        // 再点一次同一个目标 = 取消（与「增加选区」同款可靠取消通道）
        String current = ZoneSelectSessions.editTarget(player.getUUID());
        if (ZoneSelectSessions.active(player.getUUID()) && targetId.equals(current)) {
            ZoneSelectSessions.cancel(player.getUUID());
            ModNetworking.sendZoneSelectSync(player, false);
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.zoneblock.canceled"), true);
            return;
        }
        ZoneSelectSessions.start(player.getUUID(), town.id(), targetId);
        ModNetworking.sendZoneSelectSync(player, true);
        player.displayClientMessage(Component.translatable(
                "msg.bmfstown.zoneblock.resizing", targetNameOf(town, targetId)), false);
        player.displayClientMessage(Component.translatable(
                "msg.bmfstown.zoneblock.hint"), false);
    }

    /** 这次重框的目标类型与旧范围（校验用）；找不到返回 null。 */
    @Nullable
    private static TownZone resizeTargetOf(Town town, String targetId) {
        UUID id;
        try {
            id = UUID.fromString(targetId.substring(2));
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (targetId.startsWith("B:")) {
            for (TownZone b : town.townBlocks()) {
                if (b.id().equals(id)) {
                    return b;
                }
            }
            return null;
        }
        for (TownWandMode mode : TownWandMode.values()) {
            for (TownZone z : town.zones(mode)) {
                if (z.id().equals(id)) {
                    return z;
                }
            }
        }
        return null;
    }

    /** 目标显示名（提示语用）；找不到给个中性词。 */
    private static String targetNameOf(Town town, String targetId) {
        return targetNameOrUnknown(town, targetId);
    }

    /**
     * 同上，但 {@code town} 允许为 null（城镇这期间被删了）。
     *
     * <p>提示语只是告诉玩家"你正在改的是哪一条"，目标没了也不该让
     * 这条提示路径抛 NPE——那样玩家的右键会静默变成"什么都没发生"。
     */
    private static String targetNameOrUnknown(@Nullable Town town, String targetId) {
        if (town == null) {
            return "?";
        }
        TownZone z = resizeTargetOf(town, targetId);
        return z == null ? "?" : z.name();
    }

    /**
     * "现在这个入口能不能新建功能区"——正在改范围时一律不许。
     *
     * <h2>为什么抽成纯函数（坑107）</h2>
     * 这段判定的真身埋在 {@link #tryCreateZone} 里，而那条路要 {@code ServerPlayer}
     * 脚手架（GameTest 里没有）。不抽出来的话，用例只能自己写一遍
     * "editTarget 非空 → 不许"，那就成了"只测了自己写的 if"，
     * 生产代码改回原样用例照样绿。
     *
     * @param resizingEditTarget 会话当前的重设目标（{@code "Z:uuid"}/{@code "B:uuid"}），
     *                           没有会话或会话是"新建追加区块"时为 {@code null}
     * @param entry              入口标识（只用于阅读日志/报错，不参与判定）
     * @return true = 拒绝这次新建
     */
    public static boolean blocksCreateWhileResizing(@Nullable String resizingEditTarget,
                                                    String entry) {
        return resizingEditTarget != null && !resizingEditTarget.isEmpty();
    }

    /**
     * 选完两个角 → 把范围写回已有目标。
     *
     * <h2>三道校验（整条拒绝，绝不静默截断）</h2>
     * <ol>
     *   <li>目标还在（可能在这期间被删了）；</li>
     *   <li>新范围与<b>别的</b>城镇不重叠；</li>
     *   <li>功能区的<b>归属区块</b>没变——否则等于把一个功能区搬到了另一个区块里，
     *       而"区块里还有功能区就不能删"的删除保护会跟着错位。</li>
     * </ol>
     *
     * <p>第 3 条是这次最容易漏的：玩家把功能区框架拉大，一不小心跨出了
     * 它挂着的追加区块。静默允许的话，那条功能区就"住在一个不包含它的区块里"，
     * 之后删区块时保护失效、居民在里面干活却找不到归属。
     */
    public static void confirmResizeZone(ServerPlayer player, java.util.UUID townId,
                                         String targetId, BlockPos a, BlockPos b) {
        ServerLevel level = player.serverLevel();
        TownSaveData data = TownSaveData.get(level);
        Town town = data.findTown(townId.toString());
        if (town == null || !town.canManage(player)) {
            ZoneSelectSessions.cancel(player.getUUID());
            ModNetworking.sendZoneSelectSync(player, false);
            player.displayClientMessage(Component.translatable(
                    town == null ? "msg.bmfstown.town.gone" : "msg.bmfstown.town.not_member",
                    town == null ? "" : town.name()), true);
            return;
        }
        TownZone old = resizeTargetOf(town, targetId);
        if (old == null) {
            ZoneSelectSessions.cancel(player.getUUID());
            ModNetworking.sendZoneSelectSync(player, false);
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.zoneblock.gone"), true);
            return;
        }

        // 越界检查：新范围必须仍落在本镇（外框或某个追加区块）里
        TownZone probe = new TownZone(old.id(), old.name(), a, b, old.parentBlock());
        if (!probe.inside(town.min(), town.max())) {
            boolean inSomeBlock = false;
            for (TownZone block : town.townBlocks()) {
                if (probe.inside(block.min(), block.max())) {
                    inSomeBlock = true;
                    break;
                }
            }
            if (!inSomeBlock) {
                player.displayClientMessage(Component.translatable(
                        "msg.bmfstown.zone.need_town",
                        Component.translatable("gui.bmfstown.handbook.zone_resize"),
                        Component.translatable("gui.bmfstown.handbook.zone_resize")), true);
                return;
            }
        }
        // 与别的城镇重叠一律拒绝（自家 overlap 允许：重框本来就可能挪动）
        Town overlap = data.findOverlapping(level.dimension().location().toString(), a, b);
        if (overlap != null && !overlap.id().equals(town.id())) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.town.overlap", overlap.name()), false);
            return;
        }

        boolean isBlock = targetId.startsWith("B:");
        // 功能区的归属区块必须保持不变（见方法注释第 3 条）
        if (!isBlock && old.parentBlock() != null) {
            TownZone parent = null;
            for (TownZone block : town.townBlocks()) {
                if (block.id().equals(old.parentBlock())) {
                    parent = block;
                    break;
                }
            }
            if (parent != null && !probe.inside(parent.min(), parent.max())) {
                player.displayClientMessage(Component.translatable(
                        "msg.bmfstown.zoneblock.out_of_parent", parent.name()), true);
                return;
            }
        }
        // 反方向同样要拦：区块缩小不能把自己的功能区挤到外面去。
        // 只查一个方向是不够的——两个方向的后果一样（功能区住在不包含它的区块里），
        // 但"缩小区块"才是玩家最常干的事，漏了这条等于保护形同虚设。
        if (isBlock) {
            String orphan = firstOrphanedZone(old.id(), town, probe.min(), probe.max());
            if (orphan != null) {
                player.displayClientMessage(Component.translatable(
                        "msg.bmfstown.zoneblock.block_shrinks_past_zone", orphan), true);
                return;
            }
        }

        TownZone replaced;
        if (isBlock) {
            replaced = town.resizeTownBlock(old.id(), a, b);
        } else {
            TownWandMode kind = kindOf(town, old.id());
            replaced = kind == null ? null : town.resizeZone(kind, old.id(), a, b);
        }
        if (replaced == null) {
            ZoneSelectSessions.cancel(player.getUUID());
            ModNetworking.sendZoneSelectSync(player, false);
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.zoneblock.gone"), true);
            return;
        }

        data.setDirty();
        ZoneSelectSessions.cancel(player.getUUID());
        ModNetworking.sendZoneSelectSync(player, false);
        LOGGER.info("[BmfTown] {} 重设{}「{}」范围 {}~{} → {}~{}",
                player.getName().getString(), isBlock ? "区块" : "功能区",
                replaced.name(),
                replaced.min().toShortString(), replaced.max().toShortString(),
                probe.min().toShortString(), probe.max().toShortString());
        player.displayClientMessage(Component.translatable(
                "msg.bmfstown.zoneblock.resized", replaced.name(),
                TownWandItem.fmt(probe.min()), TownWandItem.fmt(probe.max())), false);
        if (probe.min().getY() == probe.max().getY()) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.zone.flat_hint"), false);
        }
        ModNetworking.sendHandbookSync(player, true);
    }

    /**
     * 把区块改到新范围后，<b>第一个会被挤到外面的功能区名</b>；没有则返回 null。
     *
     * <h2>为什么抽成纯函数</h2>
     * 这段判定是"缩小区块不能制造孤儿功能区"的唯一守卫。埋在
     * {@code confirmResizeZone} 里的话，GameTest 没有 {@code ServerPlayer}
     * 脚手架就永远测不到——用例只能自己把循环抄一遍，那就是只测了自己（坑107）。
     */
    @Nullable
    public static String firstOrphanedZone(UUID blockId, Town town,
                                           BlockPos newMin, BlockPos newMax) {
        for (TownWandMode mode : TownWandMode.values()) {
            for (TownZone z : town.zones(mode)) {
                if (!blockId.equals(z.parentBlock())) {
                    continue;
                }
                if (!z.inside(newMin, newMax)) {
                    return z.name();
                }
            }
        }
        return null;
    }

    /** 某功能区属于哪个 kind 分类（重框时要按 kind 找到列表）。 */
    @Nullable
    private static TownWandMode kindOf(Town town, UUID zoneId) {
        for (TownWandMode mode : TownWandMode.values()) {
            for (TownZone z : town.zones(mode)) {
                if (z.id().equals(zoneId)) {
                    return mode;
                }
            }
        }
        return null;
    }

    /** 新选区是否与已有追加区块重叠。 */
    private static boolean boxesTouchSelf(Town town, BlockPos a, BlockPos b) {
        Town probe = new Town(java.util.UUID.randomUUID(), "检查用", "",
                town.dimension(), a, b);
        for (TownZone block : town.townBlocks()) {
            if (probe.boxOverlaps(block.min(), block.max())) {
                return true;
            }
        }
        return false;
    }

    // ==========================================================
    //  工坊登记会话（v0.12 工人重做，城镇级）
    // ==========================================================

    /**
     * 手册城镇页「登记方块」按钮：开启（或取消）登记会话。
     * 会话中手持手册在**城镇范围内**右键箱子=登记仓储、右键工作台=登记岗位
     * （再点取消）；收起手册结束。不依赖任何子区域（用户拍板：工坊区是纯手续）。
     * 与追加区块选区会话互斥。
     */
    public static void toggleRegisterSession(ServerPlayer player, String townIdText) {
        // 再点一次按钮 = 结束会话（可靠的取消通道，与追加选区同款）
        if (RegisterSessions.cancel(player.getUUID())) {
            ModNetworking.sendRegisterSessionSync(player, false, "");
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.register.canceled"), true);
            return;
        }
        Town town = TownSaveData.get(player.serverLevel()).findTown(townIdText);
        if (town == null) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.town.gone"), true);
            return;
        }
        if (!town.canManage(player)) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.town.not_member", town.name()), true);
            return;
        }
        if (!town.dimension().equals(player.serverLevel().dimension().location().toString())) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.zoneblock.wrong_dim"), true);
            return;
        }
        // 与选区会话互斥（两个会话都要拦右键，同开必乱）
        if (ZoneSelectSessions.cancel(player.getUUID())) {
            ModNetworking.sendZoneSelectSync(player, false);
        }
        // 与建筑登记会话互斥（v0.17.6 补齐）
        if (BuildingSessions.cancel(player.getUUID())) {
            ModNetworking.sendBuildingSync(player, false, "");
        }
        RegisterSessions.start(player.getUUID(), town.id());
        ModNetworking.sendRegisterSessionSync(player, true, town.id().toString());
        player.displayClientMessage(Component.translatable(
                "msg.bmfstown.register.started", town.name()), false);
        player.displayClientMessage(Component.translatable(
                "msg.bmfstown.register.hint"), false);
    }

    // ==========================================================
    //  建筑登记（v0.17.5）
    // ==========================================================

    /**
     * 手册「登记建筑」按钮：开启（或取消）建筑登记会话。
     *
     * <p>与工坊登记、追加区块选区<b>三者互斥</b>——它们都要拦右键，
     * 同开必乱。这条规则与 v0.12 那两个会话完全同款。
     */
    public static void toggleBuildingSession(ServerPlayer player, String townIdText) {
        toggleBuildingSession(player, townIdText,
                ModNetworking.BuildingSessionSyncPayload.MODE_AUTO);
    }

    /**
     * 手册「登记建筑」按钮：开启（或取消）建筑登记会话，并指定<b>起始模式</b>。
     *
     * <h2>为什么要能指定起始模式（2026-11-29 用户报障）</h2>
     * 用户原话："选择登记建筑的时候默认还是自动识别。"
     *
     * <p>对山坡错层、墙体太稀的自建房，自动识别本来就注定失败。
     * 让玩家一进门就撞一次失败、再去手册里找"切换模式"的按钮，
     * 等于把"我不知道有这个功能"变成了默认体验。
     * 所以入口直接分成「自动识别」与「手动框选」两枚按钮，
     * 后者一进来就是加框，右键第一下就开始定角。
     */
    public static void toggleBuildingSession(ServerPlayer player, String townIdText,
                                             byte startMode) {
        // 再点一次 = 取消（可靠的取消通道，不依赖潜行竞速）
        if (BuildingSessions.cancel(player.getUUID())) {
            ModNetworking.sendBuildingSync(player, false, "");
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.building.canceled"), true);
            return;
        }
        Town town = TownSaveData.get(player.serverLevel()).findTown(townIdText);
        if (town == null) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.town.gone"), true);
            return;
        }
        if (!town.canManage(player)) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.town.not_member", town.name()), true);
            return;
        }
        if (!town.dimension().equals(player.serverLevel().dimension().location().toString())) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.zoneblock.wrong_dim"), true);
            return;
        }
        // 互斥：另外两个会话都关掉（它们各自都要拦右键）
        if (RegisterSessions.cancel(player.getUUID())) {
            ModNetworking.sendRegisterSessionSync(player, false, "");
        }
        if (ZoneSelectSessions.cancel(player.getUUID())) {
            ModNetworking.sendZoneSelectSync(player, false);
        }
        BuildingSessions.start(player, town.id());
        // 起始模式由入口决定（自动识别 / 手动框选）。
        // ⚠ 必须在 start 之后、下发 sync 之前设置，否则客户端收到的
        // 还是默认的 AUTO，"手动框选"入口等于没生效。
        byte mode = normalizeMode(startMode);
        BuildingSessions.Session started = BuildingSessions.get(player.getUUID());
        if (started != null) {
            started.setMode(mode);
        }
        ModNetworking.sendBuildingSync(player, true, town.id().toString(), mode);
        player.displayClientMessage(Component.translatable(
                mode == ModNetworking.BuildingSessionSyncPayload.MODE_AUTO
                        ? "msg.bmfstown.building.started"
                        : "msg.bmfstown.building.started_box", town.name()), false);
        player.displayClientMessage(Component.translatable(
                "msg.bmfstown.building.hint"), false);
    }

    /**
     * 手册建筑页「编辑」：把<b>已有</b>建筑载入会话工作集，进世界改形状/名字/描述。
     *
     * <h2>为什么必须有这条（用户 2026-11-29 报障）</h2>
     * 用户原话："在后续编辑的时候只能改名字"。原因是建筑页选中一栋楼后
     * 只有「改名 / 删除」两个按钮——形状和描述压根没有入口。
     *
     * <p>做法是复用同一条登记会话：把旧形状当作一条 AUTO 操作塞进工作集，
     * 于是加框/擦除/撤销/清空/三道校验全部免费可用；确认时再按
     * {@link BuildingSessions.Session#editingId()} 决定"替换还是新增"。
     *
     * <p>与「登记建筑」的区别只有两点：会话带 editingId，
     * 且名字/描述预填成旧值（由 {@code pushEditIdentity} 单独推给命名屏）。
     */
    public static void editBuildingSession(ServerPlayer player, String townIdText,
                                           String buildingIdText) {
        Town town = TownSaveData.get(player.serverLevel()).findTown(townIdText);
        if (town == null) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.town.gone"), true);
            return;
        }
        if (!town.canManage(player)) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.town.not_member", town.name()), true);
            return;
        }
        if (!town.dimension().equals(player.serverLevel().dimension().location().toString())) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.zoneblock.wrong_dim"), true);
            return;
        }
        UUID bid;
        try {
            bid = UUID.fromString(buildingIdText);
        } catch (IllegalArgumentException e) {
            return;
        }
        Building target = null;
        for (Building b : town.buildings()) {
            if (b.id().equals(bid)) {
                target = b;
                break;
            }
        }
        if (target == null) {
            return; // 刚被别人删掉：静默，下次同步就看不到了
        }

        // 互斥：另外两个会话都关掉（它们各自都要拦右键）
        if (RegisterSessions.cancel(player.getUUID())) {
            ModNetworking.sendRegisterSessionSync(player, false, "");
        }
        if (ZoneSelectSessions.cancel(player.getUUID())) {
            ModNetworking.sendZoneSelectSync(player, false);
        }
        BuildingSessions.start(player, town.id());
        BuildingSessions.Session session = BuildingSessions.get(player.getUUID());
        if (session == null) {
            return;
        }
        // ⚠ 用 allCells()：形状里每一格都算，不能用 shellCells()——
        // 那只是渲染用的外壳，载进工作集再确认会静默丢掉内部的格。
        session.setEditing(target.id(), target.shape().allCells());
        session.setYRange(target.shape().min().getY(), target.shape().max().getY());
        BuildingSessions.touch(player.getUUID());

        ModNetworking.sendBuildingSync(player, true, town.id().toString());
        pushWorkPreview(player, session);
        pushEditState(player, session);
        // 名字与描述预填给命名屏（客户端不知道档里写的什么）
        pushEditIdentity(player, target.name(), target.story());
        player.displayClientMessage(Component.translatable(
                "msg.bmfstown.building.edit_started", target.name(),
                target.shape().count()), false);
        player.displayClientMessage(Component.translatable(
                "msg.bmfstown.building.hint"), false);
    }

    /** 把"正在编辑哪栋楼、它原来叫什么写了什么"推给客户端（命名屏预填用）。 */
    private static void pushEditIdentity(ServerPlayer player, String name, String story) {
        ModNetworking.sendBuildingEditIdentity(player, name, story);
    }

    /**
     * 会话中右键方块（自动模式）：扫描整栋，结果<b>替换</b>工作集。
     *
     * <p><b>只扫描、只预览，不落档。</b>确认走 {@link #confirmBuilding}。
     *
     * <h2>种子点是"面外侧那一格"，不是命中方块本身（v0.17.7）</h2>
     * 右键一定命中实心方块（地板/墙/屋顶），拿它当种子 100% 报
     * {@code NOT_OPEN}（"这里不是空地"）——用户实测"在哪都登记不上"就是这个。
     * 由 {@link BuildingScanner#seedFromClick} 从"命中方块 + 面"推出真种子。
     *
     * <h2>为什么失败时要切到加框（用户 2026-11-29）</h2>
     * 用户原话："一些玩家做的不规则在山坡的建筑、还有一些墙体太缺少的不好用。"
     * 这两类<b>算法救不了</b>：山坡错层够不着、棚子没有顶。
     * 以前失败只是弹一句"头顶没有遮盖"然后什么都不给——
     * 玩家手里有答案，却没有笔。现在<b>失败即引导</b>：
     * 自动切到加框模式，告诉他可以直接框。
     */
    public static void scanBuilding(ServerPlayer player, BlockPos clicked,
                                    @Nullable net.minecraft.core.Direction face) {
        BuildingSessions.Session session = BuildingSessions.get(player.getUUID());
        if (session == null) {
            return;
        }
        ServerLevel level = player.serverLevel();
        Town town = TownSaveData.get(level).findTown(session.townId().toString());
        if (town == null) {
            BuildingSessions.cancel(player.getUUID());
            ModNetworking.sendBuildingSync(player, false, "");
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.town.gone"), true);
            return;
        }
        // 范围判定看**玩家点的那一格**：外墙点上去，楼毫无疑问是自己镇的
        if (!town.contains(clicked)) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.building.outside"), true);
            return;
        }

        // 从"命中方块 + 命中面"推种子并扫描：点击地板/内墙/外墙外侧都能认出这栋楼
        BuildingScanner.Outcome outcome = BuildingScanner.scanFromClick(level, clicked, face);
        if (!outcome.isOk()) {
            player.displayClientMessage(failureMessage(outcome), true);
            // 失败即引导：自动切到加框，并把右键行为改成"框范围"
            setBuildingMode(player, ModNetworking.BuildingSessionSyncPayload.MODE_ADD);
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.building.fail.switch_to_box"), false);
            return;
        }
        BuildingScanner.Result r = outcome.result();

        // ⚠ 形状用 volume（室内 + 墙/屋顶/飞檐），不是 cells（室内空气）。
        // 用 cells 得到的是"屋里那一坨"，玩家看到暖黄区域只覆盖空腔，
        // 与"这栋楼"不是一回事（用户实测报障）。cells 只保留给连通性判定与老用例。
        if (r.volume().isEmpty()) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.building.fail.no_room"), true);
            setBuildingMode(player, ModNetworking.BuildingSessionSyncPayload.MODE_ADD);
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.building.fail.switch_to_box"), false);
            return;
        }

        // 单轴跨度超限：位图存不下，也不该算一栋楼
        BuildingSessions.Aabb box = bboxOf(r.volume());
        if (box == null) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.building.fail.unknown"), true);
            return;
        }
        if (box.overAxis() > 0) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.building.too_wide",
                    box.sizeText(), BuildingShape.MAX_AXIS), true);
            return;
        }

        // 自动识别 = 替换。丢掉之前手补/手擦的一切，这是"重扫一遍"的语义。
        int delta = session.apply(BuildingSessions.Op.auto(r.volume()));
        session.setYRange(r.yFloor(), r.yCeil());
        BuildingSessions.touch(player.getUUID());

        pushWorkPreview(player, session);

        LOGGER.info("[BmfTown] {} 扫描建筑：{} 格，范围 {}~{}，y 钳制 {}/{}",
                player.getName().getString(), session.size(),
                box.min().toShortString(), box.max().toShortString(),
                r.yFloor(), r.yCeil());
        pushEditState(player, session);
        player.displayClientMessage(Component.translatable(
                "msg.bmfstown.building.scanned", box.sizeText(),
                session.size()), false);
    }

    // ==========================================================
    //  手动编辑（2026-11-29）：切模式 / 加框 / 擦除 / 撤销 / 清空
    // ==========================================================

    /**
     * 切换编辑模式。
     *
     * <p><b>模式归服务端管</b>：客户端发"我要切到加框"，服务端改完同步回去。
     * 客户端不自己改本地状态——否则连点两下手册按钮、或者丢一个包，
     * 就会出现"面板显示擦除、服务端还在加框"，玩家连擦五次没反应。
     */
    public static void setBuildingMode(ServerPlayer player, byte mode) {
        BuildingSessions.Session session = BuildingSessions.get(player.getUUID());
        if (session == null) {
            return;
        }
        byte m = normalizeMode(mode);
        session.setMode(m);
        BuildingSessions.touch(player.getUUID());
        ModNetworking.sendBuildingSync(player, true, session.townId().toString(), m);
        pushEditState(player, session);
    }

    private static byte normalizeMode(byte mode) {
        if (mode == ModNetworking.BuildingSessionSyncPayload.MODE_ADD
                || mode == ModNetworking.BuildingSessionSyncPayload.MODE_SUB) {
            return mode;
        }
        return ModNetworking.BuildingSessionSyncPayload.MODE_AUTO;
    }

    /**
     * 应用一个手动框选（加 / 擦）。
     *
     * <h2>三道校验，任何一道不过就<b>整条拒绝</b></h2>
     * <ol>
     *   <li><b>框必须整个落在城镇内</b>。自动识别时只要命中的那一格在镇内即可
     *       （外墙点上去，楼毫无疑问是自己镇的）；但手动框选可以伸到镇外，
     *       不检查的话玩家能把隔壁镇的山圈进自己镇的"建筑"里。</li>
     *   <li><b>操作后包围盒单边 ≤ {@link BuildingShape#MAX_AXIS}</b>。
     *       手动模式比自动模式容易爆得多——自动识别天然受限于"一栋楼的物理尺寸"，
     *       手动能把主屋和山下的柴房框进同一个会话。超限必须<b>拒绝并报数字</b>，
     *       绝不静默截断（"框了一下结果少了一半"比拒绝更糟）。</li>
     *   <li><b>擦除不能擦空</b>。一格都没擦到时提示，否则玩家以为"没生效"然后反复擦。</li>
     * </ol>
     */
    public static void applyBuildingBox(ServerPlayer player, BlockPos a, BlockPos b, byte mode) {
        BuildingSessions.Session session = BuildingSessions.get(player.getUUID());
        if (session == null) {
            return;
        }
        byte m = normalizeMode(mode);
        if (m == ModNetworking.BuildingSessionSyncPayload.MODE_AUTO) {
            return; // 自动模式没有"框"这个动作
        }
        ServerLevel level = player.serverLevel();
        Town town = TownSaveData.get(level).findTown(session.townId().toString());
        if (town == null) {
            BuildingSessions.cancel(player.getUUID());
            ModNetworking.sendBuildingSync(player, false, "");
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.town.gone"), true);
            return;
        }

        // 校验 1：整框在城镇内（只看两个角即可——镇是 AABB）
        if (!town.contains(a) || !town.contains(b)) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.building.box_outside"), true);
            return;
        }

        BuildingSessions.Kind kind = m == ModNetworking.BuildingSessionSyncPayload.MODE_SUB
                ? BuildingSessions.Kind.BOX_SUB
                : BuildingSessions.Kind.BOX_ADD;

        // 先试算包围盒（不落地），超限就整条拒绝
        BuildingSessions.Aabb after = session.bboxAfter(kind, a, b);
        if (after != null) {
            if (after.overAxis() > 0) {
                player.displayClientMessage(Component.translatable(
                        "msg.bmfstown.building.box_too_wide",
                        after.sizeText(), BuildingShape.MAX_AXIS), true);
                return;
            }
            if ((long) after.dx() * after.dy() * after.dz() > BuildingShape.MAX_CELLS) {
                player.displayClientMessage(Component.translatable(
                        "msg.bmfstown.building.box_too_many",
                        after.sizeText(), BuildingShape.MAX_CELLS), true);
                return;
            }
        }

        int delta = session.apply(BuildingSessions.Op.box(kind, a, b, 0));
        BuildingSessions.touch(player.getUUID());

        // 校验 3：擦到空要说出来
        if (delta == 0) {
            if (kind == BuildingSessions.Kind.BOX_SUB) {
                player.displayClientMessage(Component.translatable(
                        "msg.bmfstown.building.box_nothing_to_erase"), true);
            } else {
                player.displayClientMessage(Component.translatable(
                        "msg.bmfstown.building.box_already_inside"), true);
            }
            return;
        }

        pushWorkPreview(player, session);
        pushEditState(player, session);
        String size = session.ops().get(session.ops().size() - 1).boxSize();
        player.displayClientMessage(kind == BuildingSessions.Kind.BOX_SUB
                ? Component.translatable("msg.bmfstown.building.box_erased",
                        size, -delta, session.size())
                : Component.translatable("msg.bmfstown.building.box_added",
                        size, delta, session.size()), false);
    }

    /**
     * 撤销操作栈里的一条（{@code index < 0} = 最后一条）。
     *
     * <p>为什么不是"只能撤销上一步"：面板里每条操作都能点掉，
     * 玩家真实场景是"框错了三个里中间那个"，只能倒着撤销等于要重做两次。
     */
    public static void undoBuildingOp(ServerPlayer player, int index) {
        BuildingSessions.Session session = BuildingSessions.get(player.getUUID());
        if (session == null) {
            return;
        }
        java.util.List<BuildingSessions.Op> ops = session.ops();
        if (ops.isEmpty()) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.building.nothing_to_undo"), true);
            return;
        }
        int target = index < 0 ? ops.size() - 1 : index;
        if (!session.removeOp(target)) {
            return;
        }
        BuildingSessions.touch(player.getUUID());
        pushWorkPreview(player, session);
        pushEditState(player, session);
        player.displayClientMessage(Component.translatable(
                "msg.bmfstown.building.undone", session.size()), true);
    }

    /** 清空工作集与操作栈。这是从一次大失误里退出来的唯一出口。 */
    public static void clearBuildingWork(ServerPlayer player) {
        BuildingSessions.Session session = BuildingSessions.get(player.getUUID());
        if (session == null) {
            return;
        }
        session.clear();
        BuildingSessions.touch(player.getUUID());
        ModNetworking.sendPreviewClear(player);
        pushEditState(player, session);
        player.displayClientMessage(Component.translatable(
                "msg.bmfstown.building.cleared"), true);
    }

    /** 把工作集算成形状推给客户端画（面板与预览共用同一份数据）。 */
    private static void pushWorkPreview(ServerPlayer player, BuildingSessions.Session session) {
        BuildingShape shape = shapeOf(session);
        if (shape == null) {
            ModNetworking.sendPreviewClear(player);
            return;
        }
        ModNetworking.sendBuildingPreview(player, shape);
    }

    /**
     * 工作集 → 形状；空集或超限返回 null。
     *
     * <p>超限在每次操作时就拒了，所以这里返回 null 基本只剩"空集"一种情况。
     * 但<b>还是再判一次</b>：操作栈可以重放，重放后包围盒是重新算出来的，
     * 万一某条路径漏了校验，这里必须兜住，不能让 {@code BuildingShape.of}
     * 抛异常炸掉服务端线程。
     */
    @Nullable
    private static BuildingShape shapeOf(BuildingSessions.Session session) {
        if (!session.hasResult()) {
            return null;
        }
        try {
            return BuildingShape.of(session.cells());
        } catch (IllegalArgumentException e) {
            LOGGER.warn("[BmfTown] 工作集超限，无法构造形状：{}", e.getMessage());
            return null;
        }
    }

    /** 把会话状态（模式 + 工作集 + 操作列表）推给客户端的面板。 */
    private static void pushEditState(ServerPlayer player, BuildingSessions.Session session) {
        BuildingSessions.Aabb box = session.bbox();
        ModNetworking.sendBuildingEditState(player,
                session.townId().toString(),
                session.mode(),
                session.size(),
                box == null ? "" : box.sizeText(),
                session.ops());
    }

    /** 格表 → 包围盒。 */
    @Nullable
    private static BuildingSessions.Aabb bboxOf(java.util.List<BlockPos> cells) {
        if (cells.isEmpty()) {
            return null;
        }
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (BlockPos p : cells) {
            minX = Math.min(minX, p.getX());
            minY = Math.min(minY, p.getY());
            minZ = Math.min(minZ, p.getZ());
            maxX = Math.max(maxX, p.getX());
            maxY = Math.max(maxY, p.getY());
            maxZ = Math.max(maxZ, p.getZ());
        }
        return new BuildingSessions.Aabb(new BlockPos(minX, minY, minZ),
                new BlockPos(maxX, maxY, maxZ));
    }

    /**
     * 主动退出建筑登记会话（v0.17.7：补上"退得出去"）。
     *
     * <h2>为什么必须有一条不依赖"跑回手册点按钮"的出口</h2>
     * 会话期间手册右键被本功能接管，打开手册的按钮点不到，
     * 而原版没有"再按一次同一个按钮"这种便利——用户实测吐槽
     * "切到别的物品再切回来，它一直锁在那儿，得等很久才恢复，根本没有退出机制"。
     * 所以出口做成三条，任一条都能立刻结束：
     * <ol>
     *   <li>对着空气右键（不瞄准任何方块）；</li>
     *   <li>按 Esc 或打开任何界面（背包/Esc）→ 客户端主动发退出包；</li>
     *   <li>主手不再是手册（切换物品栏/丢出手册）→ 服务端每 tick 收尸。</li>
     * </ol>
     *
     * @return true = 之前确实有会话
     */
    public static boolean exitBuildingSession(ServerPlayer player) {
        if (!BuildingSessions.cancel(player.getUUID())) {
            return false;
        }
        ModNetworking.sendBuildingSync(player, false, "");
        player.displayClientMessage(Component.translatable(
                "msg.bmfstown.building.canceled"), true);
        return true;
    }

    /**
     * 确认登记当前扫描结果。
     *
     * <p>名字走默认名"n 号建筑"——与功能区同一套命名风格。
     * 用户拍板"名字必填"，所以这里必须给一个，不能空着。
     */
    public static void confirmBuilding(ServerPlayer player) {
        confirmBuilding(player, null, null);
    }

    /**
     * 确认登记（带名字与描述）。
     *
     * @param name  玩家填的名字；null / 空白 = 用默认名"n 号建筑"
     * @param story 玩家填的描述；null / 空白 = 空（不预填任何示例文案）
     */
    public static void confirmBuilding(ServerPlayer player, @Nullable String name,
                                       @Nullable String story) {
        BuildingSessions.Session session = BuildingSessions.get(player.getUUID());
        if (session == null) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.building.no_session"), true);
            return;
        }
        if (!session.heldBy(player)) {
            BuildingSessions.cancel(player.getUUID());
            ModNetworking.sendBuildingSync(player, false, "");
            player.displayClientMessage(Component.translatable("msg.bmfstown.building.canceled"),true);
            return;
        }
        if (!session.hasResult()) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.building.no_result"), true);
            return;
        }
        ServerLevel level = player.serverLevel();
        TownSaveData data = TownSaveData.get(level);
        Town town = data.findTown(session.townId().toString());
        if (town == null) {
            BuildingSessions.cancel(player.getUUID());
            ModNetworking.sendBuildingSync(player, false, "");
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.town.gone"), true);
            return;
        }
        if (!town.canManage(player)) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.town.not_member", town.name()), true);
            return;
        }

        BuildingShape shape = shapeOf(session);
        if (shape == null) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.building.fail.unknown"), true);
            return;
        }

        String finalStory = cleanStory(story);

        UUID editingId = session.editingId();
        if (editingId != null) {
            // ---- 编辑已有建筑：仅替换形状；身份、登记时间及当前资料不动 ----
            java.util.List<Building> list = town.buildingsForWrite();
            for (int i = 0; i < list.size(); i++) {
                Building old = list.get(i);
                if (!old.id().equals(editingId)) {
                    continue;
                }
                // The boundary confirmation does not own profile data. Preserve edits made
                // by another member while this selection was open.
                String newName = old.name();
                String newStory = old.story();
                Building updated = new Building(old.id(), newName, old.townId(),
                        old.dimension(), shape, newStory, old.createdAt());
                list.set(i, updated);

                BuildingSessions.cancel(player.getUUID());
                ModNetworking.sendBuildingSync(player, false, "");
                data.setDirty();
                LOGGER.info("[BmfTown] {} 修改建筑「{}」：{}，描述 {} 字",
                        player.getName().getString(), newName, shape.sizeText(),
                        newStory.length());
                player.displayClientMessage(Component.translatable(
                        "msg.bmfstown.building.updated", newName,
                        shape.sizeText()), false);
                ModNetworking.sendHandbookSync(player, true);
                return;
            }
            // 目标建筑在会话期间被删了：退回"新建"，别让玩家的框选白费
            LOGGER.warn("[BmfTown] 编辑目标 {} 已不存在，改为新建", editingId);
        }

        // 默认名是"数据"不是"文案"——存进档就定了，所以在服务端取译文定稿
        String finalName = cleanName(name);
        if (finalName.isEmpty()) {
            finalName = Component.translatable("name.bmfstown.building.default",
                    town.buildings().size() + 1).getString();
        }

        Building building = Building.create(finalName, finalStory, town.id(),
                level.dimension().location().toString(), shape);
        town.buildingsForWrite().add(building);
        data.setDirty();
        GuideProgress.get(level).discover(player, "building_perception");

        BuildingSessions.cancel(player.getUUID());
        ModNetworking.sendBuildingSync(player, false, "");
        LOGGER.info("[BmfTown] {} 在城镇「{}」登记建筑「{}」：{}，描述 {} 字",
                player.getName().getString(), town.name(), finalName,
                building.sizeText(), finalStory.length());
        player.displayClientMessage(Component.translatable(
                "msg.bmfstown.building.created", finalName, building.sizeText()), false);
        ModNetworking.sendHandbookSync(player, true);
    }

    /**
     * 名字清洗：去空白、截到上限。
     *
     * <p>不做"过滤脏词"之类的事情——这是单人/好友服的东西，
     * 玩家给自己房子起什么名是他的自由。只做长度与首尾空白处理。
     */
    private static String cleanName(@Nullable String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.strip();
        if (s.length() > Building.MAX_NAME_LENGTH) {
            s = s.substring(0, Building.MAX_NAME_LENGTH);
        }
        return s;
    }

    /**
     * 描述清洗：<b>保留换行</b>（描述是几段话，折掉就毁了排版），只截长度。
     *
     * <h2>为什么和 {@code sanitizeBlobText} 不是一回事</h2>
     * 那个函数把换行换成空格、竖线换全角——因为 blob 是<b>一行一条记录</b>，
     * 玩家文本里的换行/竖线会把整行拆错。
     * 但描述现在<b>已经不走 blob 了</b>（改按需拉取，见
     * {@code BuildingStoryRequestPayload}），所以它不需要为分隔符让步。
     * <b>换行是内容</b>：玩家写三段话，就该是三段。
     */
    private static String cleanStory(@Nullable String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.replace("\r\n", "\n").replace('\r', '\n').strip();
        if (s.length() > Building.MAX_STORY_LENGTH) {
            s = s.substring(0, Building.MAX_STORY_LENGTH);
        }
        return s;
    }

    /**
     * 「编辑已有建筑」时，提交的名字怎么落：<b>空 = 保持原名</b>。
     *
     * <h2>为什么单独抽成纯函数</h2>
     * 这条规则有<b>两个调用方</b>（{@code confirmBuilding} 的编辑分支、
     * {@code editBuilding}），而它们各自都被那个 bug 踩过一次
     * （用户两次报障"只能改名字"）。写两遍必然改一忘一（坑107）。
     *
     * <p>抽出来还有个好处：GameTest 没有 {@code ServerPlayer} 脚手架，
     * 这个语义只有抽成纯函数才测得动。
     */
    public static String resolveEditedName(@Nullable String submitted, String oldName) {
        String n = cleanName(submitted);
        return n.isEmpty() ? oldName : n;
    }

    /**
     * 「编辑已有建筑」时，提交的描述怎么落。
     *
     * <p>⚠ <b>{@code null} 与空串是两件事</b>：
     * {@code null} = 这次请求没带描述字段，保持原值；
     * 空串 = 玩家把描述删光了，<b>主动清空</b>。
     * 合并这两个语义会导致"改个名字顺手把描述清掉"。
     */
    public static String resolveEditedStory(@Nullable String submitted, String oldStory) {
        return submitted == null ? oldStory : cleanStory(submitted);
    }

    /**
     * 把某栋建筑的描述发给客户端（按需拉取，回应
     * {@code BuildingStoryRequestPayload}）。
     *
     * <p>找不到建筑就静默——这是"打开详情页顺带拉一下"的辅助请求，
     * 弹一句"没找到"只会打断玩家看列表。
     */
    public static void sendBuildingStory(ServerPlayer player, String buildingIdText) {
        UUID id;
        try {
            id = UUID.fromString(buildingIdText);
        } catch (IllegalArgumentException e) {
            return;
        }
        TownSaveData data = TownSaveData.get(player.serverLevel());
        for (Town town : data.allTowns()) {
            for (Building b : town.buildings()) {
                if (b.id().equals(id)) {
                    ModNetworking.sendBuildingStory(player, buildingIdText, b.story());
                    return;
                }
            }
        }
    }

    /**
     * 把某栋楼的原名字 + 原描述发给客户端（回应
     * {@code BuildingProfileRequestPayload}，给命名屏预填）。
     *
     * <p>与 {@link #sendBuildingStory} 分开：那条只发描述、给详情页展示用；
     * 这条连名字一起发，因为要开的是<b>可编辑的命名屏</b>。
     */
    public static void sendBuildingProfile(ServerPlayer player, String buildingIdText) {
        UUID id;
        try {
            id = UUID.fromString(buildingIdText);
        } catch (IllegalArgumentException e) {
            return;
        }
        TownSaveData data = TownSaveData.get(player.serverLevel());
        for (Town town : data.allTowns()) {
            for (Building b : town.buildings()) {
                if (b.id().equals(id)) {
                    ModNetworking.sendBuildingProfile(player, buildingIdText,
                            b.name(), b.story());
                    return;
                }
            }
        }
    }

    /**
     * 改建筑的名字 / 描述（手册详情页）。
     *
     * <p>名字为空时<b>保持原名</b>而不是清空——手动编辑界面的"保存"
     * 不该因为玩家清空了名字框就把楼变成无名。描述可以清空，那是刻意的。
     */
    public static void editBuilding(ServerPlayer player, String buildingIdText,
                                    @Nullable String name, @Nullable String story) {
        UUID id;
        try {
            id = UUID.fromString(buildingIdText);
        } catch (IllegalArgumentException e) {
            return;
        }
        ServerLevel level = player.serverLevel();
        TownSaveData data = TownSaveData.get(level);
        for (Town town : data.allTowns()) {
            if (!town.canManage(player)) {
                continue;
            }
            java.util.List<Building> list = town.buildingsForWrite();
            for (int i = 0; i < list.size(); i++) {
                Building b = list.get(i);
                if (!b.id().equals(id)) {
                    continue;
                }
                String newName = resolveEditedName(name, b.name());
                String newStory = resolveEditedStory(story, b.story());
                list.set(i, new Building(b.id(), newName, b.townId(), b.dimension(),
                        b.shape(), newStory, b.createdAt()));
                data.setDirty();

                // ⚠ 必须结束会话（2026-11-29 死循环事故的第二条腿）。
                // 这个方法原本只从手册「编辑资料」进来，那时压根没有会话，所以
                // 不碰会话是对的。但命名屏复用之后，"确认登记"也可能错发到这条路径上——
                // 一旦如此：只改资料、不收会话、客户端回到预览、玩家再点确认，
                // 永远登不上那栋楼。规则见 BuildingConfirmRoute.endsSession()。
                if (BuildingSessions.cancel(player.getUUID())) {
                    ModNetworking.sendBuildingSync(player, false, "");
                }

                // 客户端描述缓存要一起更新，否则详情页还显示改之前的旧描述
                // （它不会被 sendHandbookSync 刷新——story 不在那个 blob 里，见坑120）
                ModNetworking.sendBuildingStory(player, b.id().toString(), newStory);
                ModNetworking.sendHandbookSync(player, false);
                player.displayClientMessage(Component.translatable(
                        "msg.bmfstown.building.edited", newName), true);
                return;
            }
        }
        // 没找到：以前是<b>彻底静默</b>，玩家点确认后什么都没发生，
        // 分不清"存了"还是"没存"。现在明说，并顺手收掉可能残留的会话。
        if (BuildingSessions.cancel(player.getUUID())) {
            ModNetworking.sendBuildingSync(player, false, "");
        }
        LOGGER.warn("[BmfTown] {} 改建筑失败：找不到 id={}",
                player.getName().getString(), buildingIdText);
        player.displayClientMessage(Component.translatable(
                "msg.bmfstown.building.edit_gone"), true);
    }

    /**
     * 手册 targetId → 建筑 UUID；不是建筑目标或格式坏了返回 null。
     *
     * <h2>为什么要单独抽出来</h2>
     * 手册用同一对 {@code HandbookRenamePayload / HandbookDeletePayload} 承载
     * 城镇、区块、功能区、建筑四种目标，靠 <b>前缀</b> 路由：
     * {@code T:} 城镇 / {@code Z:} 功能区 / {@code B:} 区块 / {@code G:} 建筑。
     *
     * <p>前缀拼错、或 UUID 解析抛异常，都会让"删一栋楼"变成无效操作
     * （或者更糟：静默什么都没发生，玩家以为删掉了）。GameTest 没有
     * {@code ServerPlayer} 脚手架，所以把这段解析抽成纯函数，
     * 用例才能测到<b>真正跑在服务器上的那份代码</b>，而不是在用例里抄一遍。
     *
     * @return 建筑 UUID；{@code null} = 不是 {@code G:} 目标，或 UUID 非法
     */
    @Nullable
    public static UUID buildingIdFromTarget(String targetId) {
        if (targetId == null || !targetId.startsWith("G:")) {
            return null;
        }
        try {
            return UUID.fromString(targetId.substring(2));
        } catch (IllegalArgumentException e) {
            return null; // 坏 id：静默拒绝，绝不让解析异常炸掉服务端线程
        }
    }

    /** 删除建筑（手册按钮）。 */
    public static void deleteBuilding(ServerPlayer player, String buildingIdText) {
        TownSaveData data = TownSaveData.get(player.serverLevel());
        UUID buildingId;
        try {
            buildingId = UUID.fromString(buildingIdText);
        } catch (IllegalArgumentException e) {
            return;
        }
        for (Town town : data.allTowns()) {
            Building b = town.findBuilding(buildingId);
            if (b == null) {
                continue;
            }
            if (!town.canManage(player)) {
                player.displayClientMessage(Component.translatable(
                        "msg.bmfstown.town.not_member", town.name()), false);
                return;
            }
            town.removeBuilding(buildingId);
            data.setDirty();
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.building.deleted", b.name()), false);
            ModNetworking.sendHandbookSync(player, false);
            return;
        }
    }

    /** 给建筑改名（手册按钮）。 */
    public static void renameBuilding(ServerPlayer player, String buildingIdText, String newName) {
        String clean = newName == null ? "" : newName.trim();
        if (clean.isEmpty()) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.name.empty"), false);
            return;
        }
        if (clean.length() > Building.MAX_NAME_LENGTH) {
            clean = clean.substring(0, Building.MAX_NAME_LENGTH);
        }
        TownSaveData data = TownSaveData.get(player.serverLevel());
        UUID buildingId;
        try {
            buildingId = UUID.fromString(buildingIdText);
        } catch (IllegalArgumentException e) {
            return;
        }
        for (Town town : data.allTowns()) {
            if (town.findBuilding(buildingId) == null) {
                continue;
            }
            if (!town.canManage(player)) {
                player.displayClientMessage(Component.translatable(
                        "msg.bmfstown.town.not_member", town.name()), false);
                return;
            }
            if (town.renameBuilding(buildingId, clean)) {
                data.setDirty();
                ModNetworking.sendHandbookSync(player, false);
            }
            return;
        }
    }

    /** 把扫描失败原因翻成玩家看得懂的一句话。 */
    private static Component failureMessage(BuildingScanner.Outcome outcome) {
        BuildingScanner.Failure f = outcome.failure();
        if (f == null) {
            return Component.translatable("msg.bmfstown.building.fail.unknown");
        }
        return switch (f) {
            case NOT_OPEN -> Component.translatable("msg.bmfstown.building.fail.not_open");
            case NO_ROOM -> Component.translatable("msg.bmfstown.building.fail.no_room");
            case TOO_BIG -> Component.translatable("msg.bmfstown.building.fail.too_big");
            case NOT_ENCLOSED -> Component.translatable(
                    "msg.bmfstown.building.fail.not_enclosed");
            case UNLOADED -> Component.translatable("msg.bmfstown.building.fail.unloaded");
        };
    }

    // ==========================================================
    //  手册操作（改名/删除）
    // ==========================================================

    /** ID 约定："T:uuid" = 城镇，"Z:uuid" = 子区域。 */
    public static void rename(ServerPlayer player, String targetId, String newName) {
        String clean = newName == null ? "" : newName.trim();
        if (clean.isEmpty()) {
            player.displayClientMessage(Component.translatable("msg.bmfstown.name.empty"), false);
            return;
        }
        if (clean.length() > MAX_NAME_LENGTH) {
            clean = clean.substring(0, MAX_NAME_LENGTH);
        }

        TownSaveData data = TownSaveData.get(player.serverLevel());
        if (targetId.startsWith("T:")) {
            // 城镇、子区域和区块改名都按实际所属镇复核管理权。
            Town town = data.findTown(targetId.substring(2));
            if (town != null && !town.canManage(player)) {
                player.displayClientMessage(Component.translatable(
                        "msg.bmfstown.town.not_member", town.name()), false);
                return;
            }
            if (!data.rename(targetId.substring(2), null, clean)) {
                return; // 目标已不存在（可能被别人删了），静默忽略
            }
        } else if (targetId.startsWith("Z:")) {
            // 改子区域：townId 不参与查找，按 zoneId 全域找
            Town host = findZoneHost(data, targetId.substring(2));
            if (host != null && !host.canManage(player)) {
                player.displayClientMessage(Component.translatable(
                        "msg.bmfstown.town.not_member", host.name()), false);
                return;
            }
            if (!data.rename("-", targetId.substring(2), clean)) {
                return;
            }
        } else if (targetId.startsWith("B:")) {
            // 改城镇区块名（v0.9.1）：townId 不参与查找，全域按区块 id 找
            Town host = findBlockHost(data, targetId.substring(2));
            if (host != null && !host.canManage(player)) {
                player.displayClientMessage(Component.translatable(
                        "msg.bmfstown.town.not_member", host.name()), false);
                return;
            }
            if (!data.renameBlockAny(targetId.substring(2), clean)) {
                return;
            }
        } else if (targetId.startsWith("G:")) {
            // 改建筑名（v0.17.8）。走 buildingIdFromTarget 统一解析，
            // 保证手册这四个前缀只有一处口径（坏 id 一律静默拒绝）。
            UUID bid = buildingIdFromTarget(targetId);
            if (bid == null) {
                return;
            }
            renameBuilding(player, bid.toString(), clean);
            return;
        } else {
            return;
        }
        ModNetworking.sendHandbookSync(player, false); // 刷新打开中的手册
    }

    public static void delete(ServerPlayer player, String targetId) {
        TownSaveData data = TownSaveData.get(player.serverLevel());
        boolean ok = false;
        // Disband requires a fresh player-bound server challenge (handbook and command).
        if (targetId.startsWith("T:")) {
            Town town = data.findTown(targetId.substring(2));
            if (town != null) com.bmf.bmfstown.network.TownMemberPackets.challenge(player, town);
            return;
        } else if (targetId.startsWith("Z:")) {
            java.util.UUID zoneId = java.util.UUID.fromString(targetId.substring(2));
            Town host = null;
            for (Town town : data.allTowns()) {
                for (TownZone zone : town.allZones()) {
                    if (zone.id().equals(zoneId)) {
                        host = town;
                        break;
                    }
                }
                if (host != null) {
                    break;
                }
            }
            if (host != null && !host.canManage(player)) {
                player.displayClientMessage(Component.translatable(
                        "msg.bmfstown.town.not_member", host.name()), false);
                return;
            }
            ok = data.remove("-", targetId.substring(2));
        } else if (targetId.startsWith("B:")) {
            // 删城镇区块：区块下还挂着功能区时拒绝并提示
            for (Town town : data.allTowns()) {
                for (TownZone block : town.townBlocks()) {
                    if (targetId.substring(2).equals(block.id().toString())) {
                        if (!town.canManage(player)) {
                            player.displayClientMessage(Component.translatable(
                                    "msg.bmfstown.town.not_member", town.name()), false);
                            return;
                        }
                        if (town.countZonesInBlock(block.id()) > 0) {
                            player.displayClientMessage(Component.translatable(
                                    "msg.bmfstown.zoneblock.has_children"), false);
                            return;
                        }
                        ok = data.removeBlock(town.id(), block.id());
                        break;
                    }
                }
            }
        } else if (targetId.startsWith("G:")) {
            // 删建筑（v0.17.8）：删楼不删方块，只把登记记录去掉
            UUID bid = buildingIdFromTarget(targetId);
            if (bid == null) {
                return;
            }
            deleteBuilding(player, bid.toString());
            return;
        } else {
            return;
        }
        if (ok) {
            ModNetworking.sendHandbookSync(player, false);
        }
    }

    /** 反查子区域宿主城镇（找不到返回 null）。 */
    private static Town findZoneHost(TownSaveData data, String zoneIdText) {
        java.util.UUID zoneId;
        try {
            zoneId = java.util.UUID.fromString(zoneIdText);
        } catch (IllegalArgumentException e) {
            return null;
        }
        for (Town town : data.allTowns()) {
            for (TownZone zone : town.allZones()) {
                if (zone.id().equals(zoneId)) {
                    return town;
                }
            }
        }
        return null;
    }

    /** 反查城镇区块宿主城镇（找不到返回 null）。 */
    private static Town findBlockHost(TownSaveData data, String blockIdText) {
        java.util.UUID blockId;
        try {
            blockId = java.util.UUID.fromString(blockIdText);
        } catch (IllegalArgumentException e) {
            return null;
        }
        for (Town town : data.allTowns()) {
            for (TownZone block : town.townBlocks()) {
                if (block.id().equals(blockId)) {
                    return town;
                }
            }
        }
        return null;
    
}
}
