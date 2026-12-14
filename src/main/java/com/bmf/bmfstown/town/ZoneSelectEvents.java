package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.network.MasonDecorationNetwork;
import com.bmf.bmfstown.network.ModNetworking;
import net.minecraft.core.BlockPos;

import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.neoforged.bus.api.EventPriority;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/**
 * 空手选区的事件接线（v0.9.1 不连续选区）。
 *
 * <h2>交互表（会话激活时）</h2>
 * <table>
 *   <tr><th>操作</th><th>效果</th></tr>
 *   <tr><td>装饰委托（独立用途）</td><td>主手空手右键两角；潜行空手右键取消；拿起物品退出</td></tr>
 *   <tr><td>手持手册/魔杖右键方块</td><td>依次选第 1、第 2 个角；两点齐 → 立即落地（新建追加区块或重设已有目标范围）</td></tr>
 *   <tr><td>主手换成别的物品</td><td><b>取消选区</b>（与魔杖"离开主手即作废"同款，用户定稿）</td></tr>
 * </table>
 *
 * <h2>为什么两点齐就立即落地</h2>
 * 魔杖走客户端确认包是因为服务端读潜行与使用包竞速；
 * 手册选区把确认并入"第二个点"——按钮本身就是明确意图，不存在手滑确认问题。
 * 取消与魔杖同款："离开主手即作废"（{@link #onPlayerTick}），没有潜行竞态。
 *
 * <h2>⚠ 为什么选区工具必须包含魔杖（2026-11-29 用户实测事故）</h2>
 * 第一版只认手册。可玩家画完功能区**手里就是魔杖**，于是"改范围"点开之后，
 * 右键全被 {@code TownWandClient} 接管成"魔杖选点 → 潜行确认 → 新建功能区"，
 * 旧的那条一次都没被碰过——玩家看到的是"改酒馆变成了新建酒馆，两个叠一块"。
 * 日志实锤：会话开着（16:11:28），两次右键打的全是魔杖的包（16:11:32/38），
 * 落地的是 {@code 创建 酒馆「酒馆2」}。
 *
 * <p>更糟的是 {@link #onPlayerTick} 原来只认手册：主手拿着魔杖时，
 * 会话在开启后的下一个 tick 就被自己收掉了——玩家连"会话还在不在"都看不出来。
 * 所以"工具判定"必须是一处、且包含魔杖，事件层与 tick 收尸层共用它。
 *
 * <h2>为什么要求主手拿着选区工具</h2>
 * 会话激活时会拦截右键（取消事件）——如果手里拿着方块/食物不拦截，
 * 一次右键既是"选点"又是"放置"就乱了。所以非选区工具时整个会话静默让路。
 */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class ZoneSelectEvents {

    private ZoneSelectEvents() {
    }

    /**
     * 主手上是不是"选区工具"（手册或魔杖）。公开给网络层做包级校验。
     *
     * <h2>为什么抽成一处、为什么魔杖也算</h2>
     * 以前这个判断在事件层写"必须是手册"、在 tick 层又写了一遍"必须是手册"。
     * 两处同款错误叠在一起，后果是：玩家画完功能区手里拿着魔杖去点「改范围」，
     * 事件层放行（不拦截，右键交给魔杖去新建），tick 层立刻把会话收掉——
     * 玩家看到"改酒馆变成了新建酒馆还叠了两个"（2026-11-29 实测）。
     * 现在只写一次，加工具时改这一处。
     */
    public static boolean holdsSelector(Player player) {
        return isSelectorItem(player.getMainHandItem().getItem());
    }

    /**
     * 这个东西算不算"选区工具"。
     *
     * <h2>为什么单独抽成只吃 {@link Item} 的纯函数</h2>
     * 判定本身只是一句话（手册或魔杖），但它的后果很重：漏掉魔杖 =
     * 「改范围」期间右键被魔杖抢走 = 玩家以为在改、实际在新建（2026-11-29 事故）。
     *
     * <p>而 {@link #holdsSelector} 要 {@code Player} 和主手物品栈，
     * GameTest 里造不出来——上一版就是这样：把 bug 注回去<b>没有任何用例变红</b>
     * （反向验证抓出来的，坑107 的典型形态）。抽成吃 {@code Item} 的纯函数之后，
     * 用例可以直接拿 {@code ModItems} 的两个物品去问，bug 就钉得住了。
     */
    public static boolean isSelectorItem(Item item) {
        return item instanceof TownHandbookItem || item instanceof TownWandItem;
    }

    /**
     * 收一个选点，选满两个就立即落地。
     *
     * <h2>为什么抽出来给两条路共用</h2>
     * 有两类调用方：
     * <ol>
     *   <li><b>原版右键事件</b>（{@link #onRightClickBlock}）——手册在手时走这条；</li>
     *   <li><b>客户端选点包</b>（{@code ZoneSelectPointPayload}）——魔杖在手时走这条。</li>
     * </ol>
     * 魔杖不能走原版事件：1.20.5+ 服务端会<b>静默拒绝</b>够不到的方块的使用请求
     * （选高处房间的角块时第 2 点悄悄丢了，这正是当年魔杖改走客户端包的原因）。
     * 两条路必须落到同一段逻辑，否则"手册能选、魔杖选不上"这种偏差
     * 会在下一次改代码时又冒出来。
     *
     * @return true = 这一次点击被选区吃掉了（调用方应取消原版交互）
     */
    public static boolean handlePoint(ServerPlayer player, BlockPos pos) {
        UUID playerId = player.getUUID();
        if (!ZoneSelectSessions.active(playerId)) {
            return false;
        }
        // 魔杖的客户端选点包只允许通用地块会话，不能改写装饰委托。
        if (MasonDecorationNetwork.isSelecting(player)) return false;
        ZoneSelectSessions.Session session = ZoneSelectSessions.pick(playerId, pos);
        if (session == null) {
            return false; // 理论不可达（active 已判）
        }
        if (session.second() == null) {
            // 还差一个点：报第 1 点
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.zoneblock.point1",
                    TownWandItem.fmt(pos)), true);
            // v0.17.6：把第 1 点推给客户端，让它开始画"第 1 点 + 准心"的预览。
            // 不推的话选区模式下世界里什么都不显示（用户点名的"摸着黑"）。
            ModNetworking.sendZoneSelectSync(player, true);
            return true;
        }

        // 两点齐 → 立即落地（会话由 TownManager 结束）
        // 两种用途共用这条链路，只有"确认"那一步分叉：
        // editTarget == null → 新建追加区块；否则 → 把范围写回那个已有目标。
        String editTarget = session.editTarget();
        if (editTarget == null) {
            TownManager.confirmAppendBlock(player, session.townId(),
                    session.first(), session.second());
        } else {
            TownManager.confirmResizeZone(player, session.townId(), editTarget,
                    session.first(), session.second());
        }
        return true;
    }

    // 先于开门、开容器、叫醒镇民等普通交互。客户端预测见 TownWandClient。
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onDecorationClick(PlayerInteractEvent.RightClickBlock event) {
        if (event.getHand() == InteractionHand.MAIN_HAND
                && event.getEntity() instanceof ServerPlayer player
                && MasonDecorationNetwork.pick(player, event.getPos(), event.getFace())) {
            event.setCancellationResult(InteractionResult.CONSUME);
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (event.getLevel().isClientSide()) {
            return;
        }
        if (event.getHand() != InteractionHand.MAIN_HAND) {
            return; // 只认主手，副手点选不算
        }
        Player player = event.getEntity();
        if (!ZoneSelectSessions.active(player.getUUID())) {
            return;
        }
        // 会话激活且**主手拿着选区工具**才拦截——工具就是选区工具（用户定稿）
        if (!holdsSelector(player)) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.zoneblock.need_handbook"), true);
            return; // 不拦截：手里的东西正常用
        }
        // 会话激活：这一下右键只属于选区（拦截后手册不会打开屏幕、魔杖不会选点）
        event.setCanceled(true);
        if (player instanceof ServerPlayer serverPlayer) {
            handlePoint(serverPlayer, event.getPos());
        }
    }

    /** 登出清会话（会话本来就只存内存，这里只是显式收尸）。 */
    @SubscribeEvent
    public static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            MasonDecorationNetwork.forget(player);
            ZoneSelectSessions.cancel(player.getUUID());
        }
    }

    /**
     * 离开选区工具即取消（用户定稿，与魔杖"离开主手即作废"同款）：
     * 会话激活期间每 tick 检查主手——不再是手册/魔杖就取消并提示。
     *
     * <p>⚠ 这里必须和 {@link #holdsSelector} 用同一套口径。以前这一处只认手册，
     * 于是拿着魔杖开「改范围」会在开启后的下一个 tick 被自己收尸。
     *
     * <p>⚠ v0.17.10 补宽限：会话刚开的前 {@link #GRACE_MS} 毫秒内不判。
     * 玩家从手册点「改范围」时，屏幕一关、主手可能还是空的（刚放下方块），
     * 严格判定会让他<b>刚点完就收到"已取消"</b>——看起来像按钮坏了。
     * 给他一点时间把手册/魔杖拿起来。
     */
    private static final long GRACE_MS = 4_000L;

    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (event.getEntity().level().isClientSide()
                || !(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        UUID playerId = player.getUUID();
        MasonDecorationNetwork.tickSelection(player, GRACE_MS);
        if (!ZoneSelectSessions.active(playerId) || MasonDecorationNetwork.isSelecting(player)) {
            return;
        }
        if (holdsSelector(player)) {
            return; // 选区工具还在主手：选区继续
        }
        if (ZoneSelectSessions.ageMs(playerId) < GRACE_MS) {
            return; // 刚开：给玩家把手册/魔杖拿起来的时间，别一开就报"已取消"
        }
        ZoneSelectSessions.cancel(playerId);
        ModNetworking.sendZoneSelectSync(player, false);
        player.displayClientMessage(Component.translatable(
                "msg.bmfstown.zoneblock.canceled"), true);
    }
}
