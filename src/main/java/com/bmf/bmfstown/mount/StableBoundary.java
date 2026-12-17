package com.bmf.bmfstown.mount;

import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.NavOps;
import com.bmf.bmfstown.entity.Resident;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.animal.horse.Horse;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class StableBoundary {
    // 给现役骑手留出亲自牵回的机会，失联/无路时不要无限等。状态按活实体保留，不下档。
    private static final java.util.Map<Horse, Long> RETURN_GRACE = new java.util.WeakHashMap<>();

    private StableBoundary() {}

    @SubscribeEvent
    public static void before(EntityTickEvent.Pre event) {
        if (!(event.getEntity() instanceof Horse horse) || !(horse.level() instanceof ServerLevel level)
                || !horse.isAlive()) return;
        StableHerd herd = StableHerd.get(level);
        var entry = herd.entry(horse);
        if (entry == null) return;
        herd.inside.remove(horse);
        var zone = entry.stable(level);
        boolean missingHome = zone == null || !zone.contains(entry.home());
        // A temporarily absent horse/rider (unloaded chunk, portal) is not proof of a lost assignment.
        if (zone == null) {
            var host = com.bmf.bmfstown.town.TownSaveData.get(level).findTown(entry.town());
            if (host != null && !host.dimension().equals(level.dimension().location().toString())) return;
        }
        var assigned = entry.rider() == null ? null : level.getEntity(entry.rider());
        if (missingHome || assigned instanceof Resident rider && !entry.validRider(rider)) {
            if (horse.getLeashHolder() instanceof Resident r && r.getUUID().equals(entry.rider()))
                horse.dropLeash(true, false);
            if (assigned instanceof Resident r && r.getVehicle() == horse) r.stopRiding();
            herd.retireAssignment(horse, entry, !missingHome && entry.out());
            RETURN_GRACE.remove(horse);
            if (missingHome) return;
            entry = herd.entry(horse);
        }
        if (horse.isVehicle() || horse.isPassenger() || horse.getLeashData() != null) {
            RETURN_GRACE.remove(horse);
            return;
        }
        if (zone.contains(horse.blockPosition())) {
            RETURN_GRACE.remove(horse);
            herd.inside.put(horse, horse.position());
            herd.mark(horse, false);
            var target = horse.getNavigation().getTargetPos();
            if (target != null && !zone.contains(target)) horse.getNavigation().stop();
        } else if (horse.tickCount % 20 == 0) {
            // A mounted warrior is responsible for the return; an unmounted horse can find its
            // way back after its rider dies, the player lets go, or the rider cannot reach it.
            if (entry.out() && entry.rider() != null && level.getEntity(entry.rider()) instanceof Resident rider
                    && entry.validRider(rider) && rider.distanceToSqr(horse) <= 32 * 32
                    && !rider.isSleepRoutineActive()) {
                long expiry = RETURN_GRACE.computeIfAbsent(horse, ignored -> level.getGameTime() + 240L);
                if (level.getGameTime() < expiry) return;
            }
            var p = entry.home();
            if (level.hasChunkAt(p) && !NavOps.hazardousColumn(level, p))
                horse.getNavigation().moveTo(p.getX() + .5, p.getY(), p.getZ() + .5, Speeds.normal());
        }
    }

    @SubscribeEvent
    public static void after(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Horse horse) || !(horse.level() instanceof ServerLevel level)
                || !horse.isAlive() || horse.isVehicle() || horse.isPassenger() || horse.getLeashData() != null) return;
        StableHerd herd = StableHerd.get(level);
        Vec3 prior = herd.inside.remove(horse);
        if (prior == null || horse.distanceToSqr(prior) > 4) return;
        var entry = herd.entry(horse);
        var zone = entry == null ? null : entry.stable(level);
        if (zone == null || zone.contains(horse.blockPosition()) || !zone.contains(BlockPos.containing(prior))) return;
        // Roll back only this animal's own step; do not teleport across obstacles or unloaded chunks.
        if (level.noCollision(horse, horse.getBoundingBox().move(prior.subtract(horse.position())))) {
            horse.setPos(prior);
            horse.setDeltaMovement(Vec3.ZERO);
            horse.getNavigation().stop();
        }
    }
}
