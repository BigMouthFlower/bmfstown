package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.entity.NavOps;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.SeatEntity;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.domain.Events;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.phys.AABB;

/** 闲逛抽中后，可在附近一堆点燃的营火旁坐一会儿。 */
public final class CampfireRestActivity implements LeisureActivity {
    private BlockPos fire;
    private BlockPos spot;
    private SeatEntity seat;
    private int walkTicks;
    private int restTicks;

    @Override
    public boolean canStart(Resident resident, ServerLevel level) {
        if (resident.getStatus().mood() < 40 || resident.isPassenger()) {
            return false;
        }
        BlockPos origin = resident.blockPosition();
        long day = TownCalendar.absoluteDay(level);
        double distance = 65;
        for (BlockPos pos : BlockPos.betweenClosed(origin.offset(-8, -8, -8), origin.offset(8, 8, 8))) {
            double candidateDistance = origin.distSqr(pos);
            if (candidateDistance > 64 || candidateDistance >= distance || !level.isLoaded(pos)
                    || !CampfireBlock.isLitCampfire(level.getBlockState(pos))
                    || resident.getStatus().visitedCampfire(day, pos)) {
                continue;
            }
            BlockPos open = findSeat(level, pos);
            if (open != null) {
                this.fire = pos.immutable();
                this.spot = open;
                distance = candidateDistance;
            }
        }
        return this.spot != null;
    }

    static BlockPos findSeat(ServerLevel level, BlockPos fire) {
        return NavOps.findStandable(level, fire, 2, fire.getY() - 1, fire.getY() + 1, fire,
                pos -> !pos.atY(fire.getY()).equals(fire) && seatOpen(level, pos));
    }

    private static boolean seatOpen(ServerLevel level, BlockPos pos) {
        return level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)
                && level.getEntitiesOfClass(SeatEntity.class, new AABB(pos)).isEmpty();
    }

    @Override
    public boolean start(Resident resident, ServerLevel level) {
        return this.spot != null;
    }

    @Override
    public boolean tick(Resident resident, ServerLevel level) {
        if (level.getGameTime() % 40 == 0 && !CampfireBlock.isLitCampfire(level.getBlockState(this.fire))) {
            abort(resident, level);
            return false;
        }
        if (this.seat != null) {
            if (resident.getVehicle() != this.seat || --this.restTicks <= 0) {
                abort(resident, level);
                return false;
            }
            this.seat.ping();
            return true;
        }
        NavOps.Nav nav = NavOps.approach(resident, this.spot, 0.85D, Speeds.normal());
        if (++this.walkTicks > 300 || nav == NavOps.Nav.STUCK) {
            abort(resident, level);
            return false;
        }
        if (nav != NavOps.Nav.ARRIVED) {
            return true;
        }
        if (!seatOpen(level, this.spot)) {
            this.spot = findSeat(level, this.fire);
            if (this.spot == null) {
                abort(resident, level);
                return false;
            }
            return true;
        }
        boolean seated = Events.happen(resident, level, EventType.CAMPFIRE_REST);
        if (!seated) {
            abort(resident, level);
        }
        return seated;
    }

    public static boolean sit(Resident resident, ServerLevel level, int minTicks, int maxTicks) {
        return resident.getLeisureGoal().sitAtCampfire(level, minTicks, maxTicks);
    }

    boolean takeSeat(Resident resident, ServerLevel level, int minTicks, int maxTicks) {
        long day = TownCalendar.absoluteDay(level);
        if (this.seat != null || !resident.blockPosition().equals(this.spot)
                || !CampfireBlock.isLitCampfire(level.getBlockState(this.fire))
                || resident.getStatus().visitedCampfire(day, this.fire)) {
            return false;
        }
        resident.getNavigation().stop();
        this.seat = SeatEntity.sitOnGround(resident, this.spot);
        if (this.seat == null) {
            return false;
        }
        this.seat.ping();
        this.restTicks = minTicks + level.random.nextInt(maxTicks - minTicks + 1);
        resident.getStatus().markCampfire(day, this.fire);
        return true;
    }

    @Override
    public void abort(Resident resident, ServerLevel level) {
        if (this.seat != null) {
            this.seat.evict();
            this.seat = null;
        }
        resident.getNavigation().stop();
    }
}
