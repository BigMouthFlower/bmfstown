package com.bmf.bmfstown.mount;

import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.animal.horse.Horse;
import net.minecraft.world.level.pathfinder.Path;

import java.util.EnumSet;
import java.util.UUID;

/** A leashed horse normally stops around two blocks short. Finish the last steps after
 * the holder enters the stable, without taking over player leashes or moving the rider. */
public final class StableLeadGoal extends Goal {
    private final Horse horse;
    private UUID holder;
    private TownZone zone;
    private BlockPos goal;
    private long until;
    private Path route;
    private long nextPath;

    private StableLeadGoal(Horse horse) {
        this.horse = horse;
        setFlags(EnumSet.of(Flag.MOVE));
    }

    public static void guide(Horse horse, Resident leader, TownZone stable, BlockPos destination) {
        if (horse.getLeashHolder() != leader || !stable.contains(leader.blockPosition())
                || !stable.contains(destination) || stable.contains(horse.blockPosition())) return;
        StableLeadGoal last = null;
        for (var wrapped : horse.goalSelector.getAvailableGoals())
            if (wrapped.getGoal() instanceof StableLeadGoal found) { last = found; break; }
        if (last == null) {
            last = new StableLeadGoal(horse);
            horse.goalSelector.addGoal(1, last);
        }
        if (!destination.equals(last.goal)) last.route = null;
        last.holder = leader.getUUID();
        last.zone = stable;
        last.goal = destination;
        last.until = horse.level().getGameTime() + 15;
    }

    @Override public boolean canUse() {
        return holder != null && horse.level().getGameTime() <= until && horse.isAlive()
                && !horse.isVehicle() && !horse.isPassenger() && !horse.isOnFire()
                && horse.getLeashHolder() instanceof Resident rider && rider.isAlive()
                && rider.getUUID().equals(holder) && zone.contains(rider.blockPosition())
                && !zone.contains(horse.blockPosition()) && horse.level().hasChunkAt(goal);
    }

    @Override public boolean requiresUpdateEveryTick() { return true; }

    @Override public void tick() {
        if (!canUse()) return;
        // Entity.baseTick applies the vanilla short leash every tick, after EntityTickEvent.Pre.
        // Reuse the path in the goal phase; don't do a fresh search on every leash update.
        var nav = horse.getNavigation();
        long now = horse.level().getGameTime();
        if (now >= nextPath && (route == null || route.isDone())) {
            nextPath = now + 10;
            nav.stop();
            route = nav.createPath(goal, 0);
            if (route == null || !route.canReach()) {
                var entry = new java.util.HashSet<BlockPos>();
                for (var p : BlockPos.betweenClosed(goal.offset(-3,-1,-3), goal.offset(3,1,3)))
                    if (zone.contains(p) && horse.level().hasChunkAt(p) && nav.isStableDestination(p))
                        entry.add(p.immutable());
                route = entry.isEmpty() ? null : nav.createPath(entry, 0);
                if (route != null && !route.canReach()) route = null;
            }
        }
        if (route != null && !route.isDone()) nav.moveTo(route, Speeds.normal());
    }

    @Override public void stop() {
        if (horse.getNavigation().getPath() == route) horse.getNavigation().stop();
        holder = null;
        route = null;
        zone = null;
    }
}
