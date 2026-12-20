package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.domain.Events;
import com.bmf.bmfstown.material.MasonDecorationJobs;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;

import java.util.EnumSet;

/** Applies confirmed surface edits one at a time, from an actual working position. */
final class MasonDecorationGoal extends Goal {
    private static final double REACH = 3.0;
    private static final int WORK_TICKS = 16;
    private static final int APPROACH_LIMIT = 160;
    private final Resident resident;
    private final StonemasonGoal salvage;
    private final WorkstationApproach approach = new WorkstationApproach();
    private MasonDecorationJobs.Job job;
    private BlockPos target;
    private int approached;
    private int working;

    MasonDecorationGoal(Resident resident, StonemasonGoal salvage) {
        this.resident = resident;
        this.salvage = salvage;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        if (!(resident.level() instanceof ServerLevel level)
                || resident.getProfession() != ProfessionType.STONEMASON || resident.isSleeping()
                || resident.getTarget() != null || salvage.hasCargo()) {
            return false;
        }
        job = MasonDecorationJobs.get(level.getServer()).job(resident.getUUID());
        return job != null && job.next(level) != null
                && (!WorkBreaks.onProductionShift(resident, level)
                    || !WorkBreaks.defer(resident, level, Math.max(100, Config.SALVAGE_TICKS_PER_BATCH.get())));
    }

    @Override
    public boolean canContinueToUse() {
        return job != null && job.canWork() && resident.getProfession() == ProfessionType.STONEMASON
                && !resident.isSleeping() && resident.getTarget() == null
                && resident.level() instanceof ServerLevel level
                && MasonDecorationJobs.get(level.getServer()).available() && job.next(level) != null;
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    @Occurrence("mason.swing")
    public void tick() {
        if (!(resident.level() instanceof ServerLevel level) || job == null
                || !MasonDecorationJobs.get(level.getServer()).available()) {
            WorkIcon.MASONRY.set(resident, false);
            return;
        }
        BlockPos next = job.next(level);
        if (next == null) {
            WorkIcon.MASONRY.set(resident, false);
            return;
        }
        if (!next.equals(target)) {
            target = next;
            approach.reset();
            approached = 0;
            working = 0;
        }
        if (!NavOps.canInteract(resident, target, REACH)) {
            WorkIcon.MASONRY.set(resident, false);
            if (++approached > APPROACH_LIMIT) {
                WorkReasons.set(resident, WorkReasons.reason("path",
                        Component.translatable("work.bmfstown.label.masonry_target")));
                job.work(level, false);
                return;
            }
            // The ground navigator cannot choose a new stand mid-fall; keep the current plan until landing.
            if (!resident.onGround() && !resident.isInLiquid() && !resident.isPassenger()) {
                return;
            }
            if (approach.approach(resident, target, REACH, Config.STROLL_SPEED.get()) == NavOps.Nav.STUCK) {
                WorkReasons.set(resident, WorkReasons.reason("path",
                        Component.translatable("work.bmfstown.label.masonry_target")));
                job.work(level, false);
            }
            return;
        }
        resident.getNavigation().stop();
        WorkReasons.clear(resident);
        WorkIcon.MASONRY.set(resident, true);
        com.bmf.bmfstown.leisure.SharedPresence.worked(resident, target);
        WorkPosition.face(resident, target);
        if (++working == 1) {
            Events.happen(resident, level, EventType.MASON_DECORATION_SWING);
        }
        if (working >= WORK_TICKS) {
            WorkReasons.clear(resident);
            job.work(level, true);
        }
    }

    @Override
    public void stop() {
        WorkIcon.MASONRY.set(resident, false);
        resident.getNavigation().stop();
        approach.reset();
        target = null;
        job = null;
    }
}
