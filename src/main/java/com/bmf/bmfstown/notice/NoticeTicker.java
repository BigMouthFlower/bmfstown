package com.bmf.bmfstown.notice;

import com.bmf.bmfstown.BmfTown;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** 通知系统服务器末段统一刷出增量，并驱动低频状态检测（历法、战争等）。 */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class NoticeTicker {
    private NoticeTicker() {}

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        NoticeCenter.flush(event.getServer());
        NoticeSources.calendarTick(event.getServer());
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            NoticeCenter.requestFull(player);
        }
    }
}
