package com.bmf.bmfstown.eerie;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.network.EclipseSync;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** The preview clock belongs to the overworld, not a town, observer or target list. */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class Eclipse {
    public static final int ANIMALS = 11, PEOPLE = 16, RELEASE = 44, DURATION = 60;
    private static Eclipse active;
    private final ServerLevel level;
    private final long start;

    private Eclipse(ServerLevel level) {
        this.level = level;
        this.start = level.getGameTime();
    }

    public static int start(ServerLevel level) {
        if (level.dimension() != Level.OVERWORLD || !HorrorContent.enabled(level)) return 0;
        active = new Eclipse(level);
        PacketDistributor.sendToPlayersInDimension(level, active.clock());
        return 1;
    }

    public static int stop(ServerLevel level) {
        if (active == null || active.level != level) return 0;
        active = null;
        PacketDistributor.sendToPlayersInDimension(level, new EclipseSync(-1, -1, false));
        return 1;
    }

    private EclipseSync clock() { return new EclipseSync(start, -1, true); }

    public static boolean person(LivingEntity being) {
        return being instanceof Resident || being instanceof AbstractVillager;
    }

    public static boolean heldAt(LivingEntity being, long age) {
        return being.isAlive() && !(being instanceof Player) && !(being instanceof ArmorStand)
                && age >= (person(being) ? PEOPLE : ANIMALS) * 20L && age < RELEASE * 20L;
    }

    public static float rate(ServerLevel level, LivingEntity being) {
        return active != null && active.level == level && heldAt(being, level.getGameTime() - active.start) ? 0F : 1F;
    }

    @SubscribeEvent public static void unload(LevelEvent.Unload event) {
        if (active != null && active.level == event.getLevel()) active = null;
    }

    @SubscribeEvent public static void endTick(LevelTickEvent.Post event) {
        if (active != null && event.getLevel() == active.level
                && active.level.getGameTime() - active.start >= DURATION * 20L) stop(active.level);
    }

    private static void sync(PlayerEvent event) {
        if (active != null && event.getEntity() instanceof ServerPlayer player && player.level() == active.level)
            PacketDistributor.sendToPlayer(player, active.clock());
    }
    @SubscribeEvent public static void login(PlayerEvent.PlayerLoggedInEvent event) { sync(event); }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) { sync(event); }
    @SubscribeEvent public static void respawn(PlayerEvent.PlayerRespawnEvent event) { sync(event); }
}