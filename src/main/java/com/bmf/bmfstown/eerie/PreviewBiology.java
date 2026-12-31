package com.bmf.bmfstown.eerie;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.SeatEntity;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingKnockBackEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

/** Preview time affects the creature's own ticks; world, passenger tree and death processing stay live. */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class PreviewBiology {
    private PreviewBiology() {}

    // Physical client and logical server may share a JVM but never a map. Keys are never saved.
    private static final Map<LivingEntity, PreviewStepClock> SERVER = new WeakHashMap<>();
    private static final Map<LivingEntity, PreviewStepClock> CLIENT = new WeakHashMap<>();
    private static final Set<LivingEntity> CLIENT_HELD = Collections.newSetFromMap(new WeakHashMap<>());

    public static boolean eligible(Entity entity) {
        return entity instanceof LivingEntity living && !(entity instanceof Player)
                && !(entity instanceof ArmorStand) && !living.isRemoved() && living.isAlive()
                && !living.isDeadOrDying();
    }

    public static double rate(Entity entity) {
        if (!(entity.level() instanceof ServerLevel level) || !eligible(entity)) return 1;
        LivingEntity living = (LivingEntity) entity;
        return Math.min(Eclipse.rate(level, living), LichenPreview.rate(level, living));
    }

    /** Full stop only. Suppress received momentum, not injury or any unheld contact partner. */
    public static boolean fullyHeld(Entity entity) {
        if (!eligible(entity)) return false;
        return entity.level().isClientSide() ? CLIENT_HELD.contains(entity) : rate(entity) <= 0;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void knockback(LivingKnockBackEvent event) {
        if (fullyHeld(event.getEntity())) event.setCanceled(true);
    }

    /** Call only on the owning side's game thread; repeated queries for a tick do not double debit. */
    public static boolean shouldAdvance(LivingEntity living, double rate, long worldTick) {
        boolean clientSide = living.level().isClientSide();
        var clocks = clientSide ? CLIENT : SERVER;
        // Local mount simulation and incoming client contact may both call push between creature ticks.
        if (clientSide) {
            if (rate <= 0 && eligible(living)) CLIENT_HELD.add(living);
            else if (!CLIENT_HELD.isEmpty()) CLIENT_HELD.remove(living);
        }
        if (rate >= 1 || !eligible(living)) {
            if (!clocks.isEmpty()) clocks.remove(living);
            return true;
        }
        if (rate <= 0) {
            if (!clocks.isEmpty()) clocks.remove(living);
            return false;
        }
        return clocks.computeIfAbsent(living, e ->
                new PreviewStepClock((e.getUUID().getLeastSignificantBits() & 1023L) / 1024.0))
                .advance(worldTick, rate);
    }

    /** Unspent fraction of the creature's next step (game thread only). */
    public static double fraction(LivingEntity living) {
        var clock = (living.level().isClientSide() ? CLIENT : SERVER).get(living);
        return clock == null ? 0 : clock.fraction();
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void tick(EntityTickEvent.Pre event) {
        if (!(event.getEntity() instanceof LivingEntity living) || !(living.level() instanceof ServerLevel level)) return;
        if (shouldAdvance(living, rate(living), level.getGameTime())) return;
        // Leave ordinary damage and recovery from an external hit possible while AI is stopped.
        if (living.invulnerableTime > 0) --living.invulnerableTime;
        if (living.hurtTime > 0) --living.hurtTime;
        // Only renew an existing seat reservation. Its own tick still checks the chair and rider.
        if (living.getVehicle() instanceof SeatEntity seat) seat.ping();
        // Do not erase target, navigation, velocity, noAI or noGravity. Skipped physics adds no fall.
        event.setCanceled(true);
    }

    @SubscribeEvent
    public static void leave(EntityLeaveLevelEvent event) {
        if (event.getEntity() instanceof LivingEntity living) {
            if (event.getLevel().isClientSide()) CLIENT_HELD.remove(living);
            (event.getLevel().isClientSide() ? CLIENT : SERVER).remove(living);
        }
    }

    @SubscribeEvent
    public static void unload(LevelEvent.Unload event) {
        var clocks = event.getLevel().isClientSide() ? CLIENT : SERVER;
        clocks.keySet().removeIf(living -> living.level() == event.getLevel());
        if (event.getLevel().isClientSide()) CLIENT_HELD.removeIf(living -> living.level() == event.getLevel());
    }
}