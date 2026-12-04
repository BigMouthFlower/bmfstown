package com.bmf.bmfstown.entity;

import net.minecraft.core.BlockPos;

import java.util.HashSet;
import java.util.Set;

/** Walks to a position from which a resident can operate a fixed block. */
final class WorkstationApproach {
    private static final double STAND_TOLERANCE = 0.8D;
    private static final double REACH_MARGIN = 0.1D;

    private final Set<BlockPos> tried = new HashSet<>();
    private BlockPos target;
    private BlockPos stand;
    private boolean lookingForStand;

    NavOps.Nav approach(Resident resident, BlockPos station, double reach, double speed) {
        if (!begin(resident, station)) {
            return NavOps.Nav.STUCK;
        }
        if (NavOps.canInteract(resident, station, reach)) {
            reset();
            return NavOps.finishApproach(resident, station);
        }
        if (NavOps.blocked(resident, station)) {
            reset();
            return NavOps.Nav.STUCK;
        }
        if (!this.lookingForStand) {
            boolean stoppedInReach = resident.getNavigation().isDone()
                    && NavOps.withinInteractionRange(resident, station, reach);
            if (!stoppedInReach && NavOps.approachWithRange(resident, station, speed, false, 0, false)
                    == NavOps.Nav.MOVING) {
                return NavOps.Nav.MOVING;
            }
            this.tried.add(resident.blockPosition());
            this.lookingForStand = true;
        }
        return approachStand(resident, station, reach, speed, 2, 2, STAND_TOLERANCE, true, true);
    }

    NavOps.Nav approachKeg(Resident resident, BlockPos station, double reach, double speed) {
        return approachFromSide(resident, station, reach, speed, 2, 2, reach, false, true);
    }

    NavOps.Nav approachWater(Resident resident, BlockPos station, double reach, double speed, int radius) {
        return approachFromSide(resident, station, reach, speed, radius, 1, 1.5D, true, false);
    }

    private NavOps.Nav approachFromSide(Resident resident, BlockPos station, double reach, double speed,
                                       int radius, int height, double nearStand,
                                       boolean allowAbove, boolean requireSight) {
        if (!begin(resident, station)) {
            return NavOps.Nav.STUCK;
        }
        return approachStand(resident, station, reach, speed, radius, height, nearStand, allowAbove, requireSight);
    }

    private NavOps.Nav approachStand(Resident resident, BlockPos station, double reach, double speed,
                                     int radius, int height, double nearStand,
                                     boolean allowAbove, boolean requireSight) {
        if (this.stand == null) {
            // Keep the candidate inside the reach boundary so a small movement won't spoil the interaction.
            this.stand = NavOps.interactionSpot(resident, station, radius, height,
                    reach - REACH_MARGIN, allowAbove, this.tried);
            if (this.stand == null) {
                resident.getNavigation().stop();
                NavOps.blacklist(resident, station);
                reset();
                return NavOps.Nav.STUCK;
            }
        }
        BlockPos feet = resident.blockPosition();
        boolean heightFits = allowAbove || feet.getY() <= this.stand.getY();
        boolean canUse = requireSight ? NavOps.canInteract(resident, station, reach)
                : NavOps.withinInteractionRange(resident, station, reach);
        boolean closeToStand = feet.closerThan(this.stand, nearStand);
        // Reaching the selected stand ends the walk even if its interaction ray is now obstructed.
        boolean atStand = heightFits && Math.abs(resident.getY() - this.stand.getY()) < STAND_TOLERANCE
                && this.stand.distToCenterSqr(resident.getX(), this.stand.getY() + 0.5D, resident.getZ())
                        < STAND_TOLERANCE * STAND_TOLERANCE;
        NavOps.Nav walk = atStand ? NavOps.finishApproach(resident, this.stand)
                : NavOps.approachWithRange(resident, this.stand, speed, heightFits && closeToStand && canUse, 0, false);
        if (walk == NavOps.Nav.ARRIVED && canUse) {
            // Reuse this stand for successive actions at the same block (e.g. a keg pour every few ticks).
            this.tried.clear();
            return NavOps.Nav.ARRIVED;
        }
        if (walk != NavOps.Nav.MOVING) {
            // An unusable interaction position is local to this visit. It remains a valid path node.
            this.tried.add(this.stand);
            if (walk == NavOps.Nav.ARRIVED) {
                this.tried.add(feet);
            }
            this.stand = null;
        }
        return NavOps.Nav.MOVING;
    }

    private boolean begin(Resident resident, BlockPos station) {
        if (station == null || !resident.level().hasChunkAt(station)) {
            reset();
            return false;
        }
        if (!station.equals(this.target)) {
            reset();
            this.target = station.immutable();
        }
        return true;
    }

    void reset() {
        this.target = null;
        this.stand = null;
        this.lookingForStand = false;
        this.tried.clear();
    }
}
