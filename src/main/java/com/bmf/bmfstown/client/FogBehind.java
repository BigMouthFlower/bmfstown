package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.eerie.FogBehindSpace;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;


import java.util.function.Predicate;

/** A private visual opportunity while the local player uses an actual indoor chest. */
@EventBusSubscriber(modid = BmfTown.MOD_ID, value = Dist.CLIENT)
public final class FogBehind {
    private static ClientLevel world;
    private static BlockPos pending, lastChest;
    private static long clickedAt;
    private static ContainerScreen menu;
    private static boolean indoor;
    private static final double SESSION_RADIUS_SQ = 49;

    private FogBehind() {}

    /** ChestMenu on its own also backs barrels and other containers. Pair the real click with its screen. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void click(PlayerInteractEvent.RightClickBlock e) {
        if (!FogContentClient.enabled()) return;
        if (!(e.getLevel() instanceof ClientLevel level) || e.getEntity() != Minecraft.getInstance().player) return;
        if (world != level) reset();
        world = level;
        BlockPos pos = e.getPos();
        pending = level.getBlockState(pos).getBlock() instanceof ChestBlock ? pos.immutable() : null;
        clickedAt = level.getGameTime();
    }

    static boolean isOpen(ClientLevel level, LocalPlayer player) {
        if (world != level || !(Minecraft.getInstance().screen instanceof ContainerScreen opened)
                || opened.getMenu() != player.containerMenu) {
            menu = null;
            return false;
        }
        if (opened != menu) {
            menu = opened;
            long elapsed = level.getGameTime() - clickedAt;
            indoor = pending != null && elapsed >= 0 && elapsed <= 60 && player.canInteractWithBlock(pending, 1)
                    && level.hasChunkAt(pending) && level.getBlockState(pending).getBlock() instanceof ChestBlock
                    && FogBehindSpace.sheltered(level, player);
            if (indoor) lastChest = pending;
            pending = null;
        }
        return indoor && lastChest != null && level.hasChunkAt(lastChest)
                && level.getBlockState(lastChest).getBlock() instanceof ChestBlock && player.canInteractWithBlock(lastChest, 1);
    }

    /** Remains an activity between openings of neighboring chests. It never opens or changes a container. */
    static boolean inActivity(ClientLevel level, LocalPlayer player) {
        if (isOpen(level, player)) return true;
        if (world != level || lastChest == null) return false;
        if (Vec3.atCenterOf(lastChest).distanceToSqr(player.position()) <= SESSION_RADIUS_SQ) return true;
        lastChest = null;
        return false;
    }

    static Vec3 find(ClientLevel level, LocalPlayer player, Predicate<Vec3> hidden) {
        if (!isOpen(level, player) || !player.onGround() || player.isPassenger() || player.isSwimming()
                || player.isSleeping() || !player.isAlive() || player.isSpectator()) return null;
        return FogBehindSpace.find(level, player, hidden);
    }

    static void reset() {
        world = null;
        pending = null;
        lastChest = null;
        clickedAt = 0;
        menu = null;
        indoor = false;
    }
}