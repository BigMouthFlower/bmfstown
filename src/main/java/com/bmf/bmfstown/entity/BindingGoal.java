package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.book.BindingOrders;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownProduction;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.level.block.Blocks;

import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

/**
 * Scholar bookbinding at a library lectern during work hours.
 * Personal commissions take priority; a town's bookkeeper plan only runs
 * while a bookkeeper is currently on duty.
 */
public class BindingGoal extends Goal {
    private static final double OPEN_RANGE = 3.0D;
    private static final int IDLE_RETRY_TICKS = 100;
    private static final int WORK_INTERVAL_TICKS = 20;

    private final Resident resident;
    private final WorkstationApproach workstation = new WorkstationApproach();
    private BlockPos lecternPos;
    private long retryWorkAt;
    private long nextWorkAt;

    public BindingGoal(Resident resident) {
        this.resident = resident;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        if (this.resident.localDutyBlocked()) {
            return false;
        }
        if (this.resident.getProfession() != ProfessionType.SCHOLAR
                || !this.resident.isAlive() || this.resident.isSleeping()
                || this.resident.isForaging() || this.resident.getFollowResidentId() != null) {
            return false;
        }
        WorkMode mode = this.resident.getWorkMode();
        if (mode != WorkMode.WRITE && mode != WorkMode.COPY) {
            return false;
        }
        ServerLevel level = serverLevel();
        if (level == null) {
            return false;
        }
        if (!TownCalendar.get(level).isWorkday(level) || !inWorkHours(level)) {
            return false;
        }
        if (level.getGameTime() < this.retryWorkAt) {
            return false;
        }
        if (WorkBreaks.active(this.resident, level)) {
            return false;
        }
        Town town = townOf(level);
        if (town == null || !BindingOrders.hasAssignedWork(level, town, this.resident)) return false;
        if (!BindingOrders.hasActionableWork(level, town, this.resident)) {
            this.retryWorkAt = level.getGameTime() + 40;
            return false;
        }
        if (!validLectern(level, this.lecternPos) && !claimLectern(level)) {
            return false;
        }
        return true;
    }

    @Override
    public boolean canContinueToUse() {
        if (this.resident.localDutyBlocked()) {
            return false;
        }
        if (this.resident.getProfession() != ProfessionType.SCHOLAR
                || !this.resident.isAlive() || this.resident.isSleeping()
                || this.resident.isForaging() || this.resident.getFollowResidentId() != null) {
            return false;
        }
        WorkMode mode = this.resident.getWorkMode();
        if (mode != WorkMode.WRITE && mode != WorkMode.COPY) {
            return false;
        }
        ServerLevel level = serverLevel();
        if (level == null) {
            return false;
        }
        if (!TownCalendar.get(level).isWorkday(level) || !inWorkHours(level)) {
            return false;
        }
        if (level.getGameTime() < this.retryWorkAt) {
            return false;
        }
        if (WorkBreaks.active(this.resident, level)) {
            return false;
        }
        Town town = townOf(level);
        return town != null && BindingOrders.hasAssignedWork(level, town, this.resident);
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void start() {
        this.workstation.reset();
        this.nextWorkAt = 0L;
    }

    @Override
    public void stop() {
        this.workstation.reset();
        this.resident.getNavigation().stop();
        this.lecternPos = null;
        this.nextWorkAt = 0L;
    }

    @Override
    public void tick() {
        ServerLevel level = serverLevel();
        if (level == null) {
            return;
        }
        Town town = townOf(level);
        if (town == null) {
            this.retryWorkAt = level.getGameTime() + IDLE_RETRY_TICKS;
            return;
        }
        if (!validLectern(level, this.lecternPos)) {
            this.workstation.reset();
            if (!claimLectern(level)) {
                this.retryWorkAt = level.getGameTime() + IDLE_RETRY_TICKS;
                return;
            }
        }
        NavOps.Nav nav = this.workstation.work(this.resident, this.lecternPos,
                OPEN_RANGE, Config.STROLL_SPEED.get());
        if (nav == NavOps.Nav.STUCK) {
            WorkReasons.set(resident, WorkReasons.reason("path", Blocks.LECTERN.getName()));
            this.lecternPos = null;
            this.workstation.reset();
            this.retryWorkAt = level.getGameTime() + IDLE_RETRY_TICKS;
            return;
        }
        if (nav != NavOps.Nav.ARRIVED) {
            return;
        }
        long now = level.getGameTime();
        if (now < this.nextWorkAt) {
            return;
        }
        boolean processed = BindingOrders.processNext(level, town, this.resident);
        if (processed) {
            com.bmf.bmfstown.book.KnowledgeWork.completed(resident,com.bmf.bmfstown.entity.profile.ProfessionType.SCHOLAR);
            WorkReasons.clear(resident);
            this.nextWorkAt = now + WORK_INTERVAL_TICKS;
        } else {
            this.workstation.reset();
            this.retryWorkAt = now + IDLE_RETRY_TICKS;
        }
    }

    private boolean inWorkHours(ServerLevel level) {
        long time = level.getDayTime() % 24000L;
        int[] window = this.resident.scholarWorkWindow();
        int start = window[0];
        int end = window[1];
        return start <= end ? (time >= start && time < end) : (time >= start || time < end);
    }

    private Town townOf(ServerLevel level) {
        UUID townId = this.resident.getIdentity().townId();
        if (townId == null) {
            return null;
        }
        Town town = TownSaveData.get(level).findTown(townId);
        if (town == null || !town.dimension().equals(level.dimension().location().toString())) {
            return null;
        }
        return town;
    }

    private boolean validLectern(ServerLevel level, BlockPos pos) {
        return pos != null && level.hasChunkAt(pos)
                && level.getBlockState(pos).getBlock() == Blocks.LECTERN
                && inLibrary(level, pos)
                && !NavOps.blocked(this.resident, pos)
                && !StandingClaims.inUse(level, pos, this.resident);
    }

    private boolean claimLectern(ServerLevel level) {
        Town town = townOf(level);
        if (town == null) {
            return false;
        }
        String reason = "station";
        for (TownZone zone : town.zones(TownWandMode.WORK)) {
            for (BlockPos pos : TownZone.iterate(zone)) {
                if (!level.hasChunkAt(pos)) {
                    continue;
                }
                if (level.getBlockState(pos).getBlock() != Blocks.LECTERN) {
                    continue;
                }
                if (NavOps.blocked(this.resident, pos)
                        || StandingClaims.inUse(level, pos, this.resident)) {
                    reason = NavOps.blocked(resident, pos) ? "path" : "busy";
                    continue;
                }
                this.lecternPos = pos.immutable();
                return true;
            }
        }
        WorkReasons.set(resident, WorkReasons.reason(reason, Blocks.LECTERN.getName()));
        return false;
    }

    private boolean inLibrary(ServerLevel level, BlockPos pos) {
        Town town = townOf(level);
        if (town == null) {
            return false;
        }
        for (TownZone zone : town.zones(TownWandMode.WORK)) {
            if (zone.contains(pos)) {
                return true;
            }
        }
        return false;
    }

    private ServerLevel serverLevel() {
        return this.resident.level() instanceof ServerLevel level ? level : null;
    }
}
