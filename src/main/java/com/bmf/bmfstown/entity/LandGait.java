package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.config.Speeds;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.pathfinder.Path;

/** Land gait belongs to the current movement request, never to its numerical path speed. */
public final class LandGait {
    private LandGait() {}

    /** Separate start and stop radii; the follower's own arrival radius controls when to stop walking. */
    public static boolean followSprint(boolean running, double squaredDistance) {
        double radius = running ? 6.0 : 10.0;
        return squaredDistance > radius * radius;
    }

    static void path(Resident r, boolean sprint) {
        if (r.getNavigation() instanceof ResidentGroundNavigation n) n.sprintRoute = sprint && !n.isDone();
    }

    static void follow(Resident r, Entity target) {
        if (r.getNavigation() instanceof ResidentGroundNavigation n)
            path(r, followSprint(n.sprintRoute, r.distanceToSqr(target)));
    }

    public static boolean route(Resident r, Path route) {
        boolean ok = r.getNavigation().moveTo(route, Speeds.normal());
        if (ok) path(r, true);
        return ok;
    }

    public static boolean to(Mob mob, Entity target) {
        boolean ok = mob.getNavigation().moveTo(target, mob instanceof Resident ? Speeds.normal() : Speeds.hurry());
        if (ok && mob instanceof Resident r) path(r, true);
        return ok;
    }

    public static boolean to(Mob mob, double x, double y, double z) {
        boolean ok = mob.getNavigation().moveTo(x, y, z, mob instanceof Resident ? Speeds.normal() : Speeds.hurry());
        if (ok && mob instanceof Resident r) path(r, true);
        return ok;
    }

    static NavOps.Nav returnTo(Resident r, net.minecraft.core.BlockPos pos, double range) {
        NavOps.Nav result = NavOps.approach(r, pos, range, Speeds.normal());
        if (result == NavOps.Nav.MOVING && pos.equals(r.getNavigation().getTargetPos())) path(r, true);
        return result;
    }

    static boolean eligible(Resident r) {
        return !r.isPassenger() && !r.isSleeping() && !r.isInWater() && !r.isInLava()
                && !r.isSwimming() && !r.isNoAi() && r.isAlive() && r.getStatus().hunger() > 6;
    }
}
