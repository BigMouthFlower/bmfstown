package com.bmf.bmfstown.eerie;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.SeatEntity;
import com.bmf.bmfstown.network.EclipseSync;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.HashSet;
import java.util.Set;

/** One transient preview per overworld. No saved AI flags or changes to story progress. */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class Eclipse {
    public static final int ANIMALS = 11, PEOPLE = 16, RELEASE = 44, DURATION = 60;
    private static Eclipse active;
    private final ServerLevel level;
    private final long start;
    private final Set<Mob> watching = new HashSet<>();

    private Eclipse(ServerLevel level) {
        this.level = level;
        this.start = level.getGameTime();
    }

    public static int start(ServerLevel level) {
        if (level.dimension() != Level.OVERWORLD) return 0;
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

    private EclipseSync clock() {
        return new EclipseSync(start, -1, true);
    }

    @SubscribeEvent
    public static void unload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level && active != null && active.level == level) active = null;
    }

    @SubscribeEvent
    public static void endTick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level) || active == null || level != active.level) return;
        if (level.getGameTime() - active.start >= DURATION * 20) {
            stop(level);
            return;
        }
        // Passengers and unloaded mobs no longer receive their own EntityTickEvent.Pre.
        active.watching.removeIf(mob -> {
            if (mob.isRemoved()) return true;
            if (!mob.isPassenger()) return false;
            active.notifyTrackers(mob, false);
            return true;
        });
    }

    private static void sync(ServerPlayer player) {
        if (active != null && player.level() == active.level) PacketDistributor.sendToPlayer(player, active.clock());
    }

    @SubscribeEvent public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) sync(player);
    }

    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) sync(player);
    }

    @SubscribeEvent public static void respawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) sync(player);
    }

    @SubscribeEvent public static void track(PlayerEvent.StartTracking event) {
        if (active != null && event.getEntity() instanceof ServerPlayer player
                && event.getTarget() instanceof Mob mob && active.watching.contains(mob)) {
            PacketDistributor.sendToPlayer(player, new EclipseSync(active.start, mob.getId(), true));
        }
    }

    private void notifyTrackers(Mob mob, boolean held) {
        PacketDistributor.sendToPlayersTrackingEntity(mob, new EclipseSync(start, mob.getId(), held));
    }

    private boolean ready(Mob mob) {
        long age = level.getGameTime() - start;
        boolean person = mob instanceof Resident || mob instanceof AbstractVillager;
        return age >= (person ? PEOPLE : ANIMALS) * 20 && age < RELEASE * 20
                && (person || mob instanceof Animal) && !(mob instanceof Enemy)
                && Mth.cos(level.getSunAngle(0)) > 0
                && mob.isAlive() && !mob.isSleeping() && !mob.isVehicle()
                && !mob.isInWaterOrBubble() && !mob.isInLava() && !mob.isOnFire() && !mob.isInPowderSnow
                && mob.hurtTime == 0 && mob.getTarget() == null && mob.getLastHurtByMob() == null;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void pause(EntityTickEvent.Pre event) {
        var entity = event.getEntity();
        if (!(entity.level() instanceof ServerLevel level) || active == null || active.level != level) return;
        // A seated resident ticks through its vehicle. End only the campfire visit, via its normal cleanup.
        if (entity instanceof SeatEntity seat && seat.getFirstPassenger() instanceof Resident rider
                && active.ready(rider) && rider.getLeisureGoal() != null) {
            rider.getLeisureGoal().interruptCampfire();
            if (seat.isRemoved()) event.setCanceled(true);
            return;
        }
        if (!(entity instanceof Mob mob)) return;
        if (!mob.onGround() || mob.isPassenger() || !active.ready(mob)
                || !level.getFluidState(mob.blockPosition()).isEmpty()
                || level.noCollision(mob, mob.getBoundingBox().move(0, -0.05, 0))) {
            if (active.watching.remove(mob)) active.notifyTrackers(mob, false);
            return;
        }
        // Keep the pending path intact. Suppress residual movement and resume normal AI on the next free tick.
        if (active.watching.add(mob)) active.notifyTrackers(mob, true);
        mob.setDeltaMovement(0, 0, 0);
        event.setCanceled(true);
    }
}
