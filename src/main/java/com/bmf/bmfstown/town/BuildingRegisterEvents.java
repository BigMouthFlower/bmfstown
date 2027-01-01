package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.network.ModNetworking;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.UUID;

/**
 * 建筑登记的服务端兜底接线（v0.17.7）。
 *
 * <h2>为什么要有这个类</h2>
 * 建筑登记跟"工坊登记"、"追加区块选区"是同一套会话心智：<b>收起手册即结束</b>。
 * 但 v0.17.5 只写了客户端那半截（右键拦截），漏了服务端每 tick 的收尸——
 * 结果主手换成别的物品后会话还活着，认领右键的行为一直保持，
 * 玩家必须干等 180 秒超时才恢复（用户实测报障原话：
 * "切到别的物品切回来它一直锁在那个地方，要锁很久它才恢复，
 * 根本就没有退出的机制"）。
 *
 * <p>本类补齐这一条，并且是**权威**的那一条：客户端那边也发退出包（为了手感即时），
 * 但这里不依赖客户端守信——切物品、丢手册、掉线重连都不会留下锁死的会话。
 *
 * <p>与 {@link ZoneSelectEvents}、{@link WorkshopRegisterEvents} 同款做法，
 * 三个会话的收尸逻辑长得一样，改的时候一起看，别只修一处。
 */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class BuildingRegisterEvents {

    private BuildingRegisterEvents() {
    }

    /** 登出清会话（会话只存内存，这里只是显式收尸）。 */
    @SubscribeEvent
    public static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        BuildingSessions.cancel(event.getEntity().getUUID());
    }

    /**
     * 收起手册即结束建筑登记（用户定稿，与工坊登记/追加区块同款）：
     * 会话激活期间每 tick 检查主手——不再是城镇手册就结束并提示。
     *
     * <p>不刷"你退出了"的提示，只在确实有会话时提示一次；
     * 超时静默失效的场合 {@code cancel} 返回 false，此时不提示（别让玩家困惑）。
     */
    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (event.getEntity().level().isClientSide()
                || !(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        UUID playerId = player.getUUID();
        BuildingSessions.Session session=BuildingSessions.get(playerId);
        if (session==null) {
            return;
        }
        if (session.heldBy(player)) {
            return; // 手册还在主手：登记继续
        }
        // 主手换了东西：权威收尸（会话 + 客户端镜像 + 提示，三件一起做）
        BuildingSessions.cancel(playerId);
        ModNetworking.sendBuildingSync(player, false, "");
        player.displayClientMessage(Component.translatable(
                "msg.bmfstown.building.canceled"), true);
    }
}