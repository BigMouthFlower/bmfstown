package com.bmf.bmfstown.eerie;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.network.LichenSync;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.UUID;

/** Holds server-owned scope and time, not entity state or block changes. */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class LichenPreview {
    public static final int RADIUS = 32, DURATION = 1200;
    private static ServerLevel world;
    private static UUID townId;
    private static LichenSync active;

    private LichenPreview() {}

    public static int start(ServerLevel level, BlockPos origin) {
        if (level.dimension() != Level.OVERWORLD || !HorrorContent.enabled(level)) return 0;
        Town town = TownSaveData.get(level).townAt(level, origin);
        world = level;
        townId = town == null ? null : town.id();
        active = scope(level.getGameTime(), origin, town);
        PacketDistributor.sendToPlayersInDimension(level, active);
        return 1;
    }

    public static int stop(ServerLevel level) {
        if (world != level) return 0;
        clear();
        PacketDistributor.sendToPlayersInDimension(level, new LichenSync(-1, BlockPos.ZERO));
        return 1;
    }

    public static LichenSync scope(long start, BlockPos origin, Town town) {
        if (town == null) return new LichenSync(start, origin);
        var boxes = new ArrayList<LichenSync.Box>();
        boxes.add(new LichenSync.Box(town.min(), town.max()));
        for (var block : town.townBlocks()) boxes.add(new LichenSync.Box(block.min(), block.max()));
        return new LichenSync(start, origin, boxes);
    }

    private static void clear() {
        world = null;
        active = null;
        townId = null;
    }

    @SubscribeEvent public static void unload(LevelEvent.Unload event) {
        if (event.getLevel() == world) clear();
    }

    @SubscribeEvent public static void tick(LevelTickEvent.Post event) {
        if (event.getLevel() != world) return;
        long age = world.getGameTime() - active.start();
        if (age < 0 || age >= DURATION) {
            stop(world);
        } else if (townId != null && age % 20 == 0) {
            // A changed boundary needs a new snapshot, not a new clock.
            var town = TownSaveData.get(world).findTown(townId);
            if (town == null) {
                stop(world);
                return;
            }
            var next = scope(active.start(), active.origin(), town);
            if (!next.equals(active)) {
                active = next;
                PacketDistributor.sendToPlayersInDimension(world, active);
            }
        }
    }

    private static void sync(PlayerEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && player.level() == world)
            PacketDistributor.sendToPlayer(player, active);
    }

    @SubscribeEvent public static void login(PlayerEvent.PlayerLoggedInEvent event) { sync(event); }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) { sync(event); }
    @SubscribeEvent public static void respawn(PlayerEvent.PlayerRespawnEvent event) { sync(event); }

    /** Shared curve for behavior, simulation and client poses; age is in game ticks. */
    public static double speedAt(double age) {
        if (age <= 200 || age >= DURATION) return 1;
        if (age < 400) return blend(1, .6, (age - 200) / 200);
        if (age < 600) return blend(.6, 0, (age - 400) / 200);
        if (age <= 900) return 0;
        if (age < 1100) return blend(0, .7, (age - 900) / 200);
        return blend(.7, 1, (age - 1100) / 100);
    }

    private static double blend(double from, double to, double t) {
        return from + (to - from) * t * t * (3 - 2 * t);
    }

    public static double rate(ServerLevel level, LivingEntity entity) {
        if (level != world || entity.level() != level || entity instanceof Player || !entity.isAlive()
                || !active.includesEntity(entity.blockPosition())) return 1;
        return speedAt(level.getGameTime() - active.start());
    }
}
