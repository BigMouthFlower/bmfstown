package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.network.GuidePackets;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** 玩家首次进入世界时赠送建镇工具并同步指南进度；接触物品/配方的事件只做按次核对，不每刻扫描。 */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class GuideEvents {

    private GuideEvents() {}

    @SubscribeEvent
    public static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            GuideProgress data = GuideProgress.get(player.serverLevel());
            if (!data.giftIfNeeded(player)) {
                var overworld = player.serverLevel().getServer().overworld();
                data.checkDailySeed(player, ForeignVisitsData.get(overworld), GuideProgress.seedDay(overworld));
            }
            if (!data.discover(player, GuideDiscovery.fromPlayerWithTown(player))) {
                GuidePackets.sendSync(player);
            }
        }
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        var overworld = event.getServer().overworld();
        GuideProgress.get(overworld).checkOnlineSeeds(overworld);
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            var overworld = player.serverLevel().getServer().overworld();
            GuideProgress.get(overworld).checkDailySeed(player, ForeignVisitsData.get(overworld),
                    GuideProgress.seedDay(overworld));
        }
    }

    @SubscribeEvent
    public static void onItemCrafted(PlayerEvent.ItemCraftedEvent event) {
        refreshWithResult(event.getEntity(), event.getCrafting());
    }

    @SubscribeEvent
    public static void onItemSmelted(PlayerEvent.ItemSmeltedEvent event) {
        refreshWithResult(event.getEntity(), event.getSmelting());
    }

    @SubscribeEvent
    public static void onItemPickup(ItemEntityPickupEvent.Post event) {
        if (event.getPlayer() instanceof ServerPlayer player) {
            GuideProgress.get(player.serverLevel()).refreshPlayerDiscoveries(player);
        }
    }

    @SubscribeEvent
    public static void onContainerClosed(PlayerContainerEvent.Close event) {
        refresh(event.getEntity());
    }

    private static void refresh(net.minecraft.world.entity.Entity entity) {
        if (entity instanceof ServerPlayer player) {
            GuideProgress.get(player.serverLevel()).refreshPlayerDiscoveries(player);
        }
    }

    /** 事件产物可能因满包等原因未进入背包，直接核对事件给出的实际产物。 */
    private static void refreshWithResult(net.minecraft.world.entity.Entity entity, ItemStack result) {
        if (entity instanceof ServerPlayer player) {
            GuideProgress data = GuideProgress.get(player.serverLevel());
            var ids = new java.util.LinkedHashSet<>(GuideDiscovery.fromPlayer(player));
            ids.addAll(GuideDiscovery.fromStack(result));
            data.discover(player, ids);
        }
    }
}
