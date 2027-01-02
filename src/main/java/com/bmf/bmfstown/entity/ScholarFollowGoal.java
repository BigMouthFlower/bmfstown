package com.bmf.bmfstown.entity;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;

import java.util.EnumSet;

/**
 * 学者跟随（v0.11，途径 B 的移动层）：跟着城镇中指定的镇民（复用
 * "模仿特性"式的贴身观察思路——跟在人家身边，自然看到工作）。
 *
 * <p>目标由卡点时的自动选择设定（{@link ScholarGoal}：优先该职业传奇，
 * 否则该职业任意从业者）；跟随期间不写书（ScholarGoal 让位）。
 */
public class ScholarFollowGoal extends Goal {

    private final Resident resident;

    public ScholarFollowGoal(Resident resident) {
        this.resident = resident;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        return this.resident.getProfession() == com.bmf.bmfstown.entity.profile.ProfessionType.SCHOLAR
                && this.resident.getFollowResidentId() != null;
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void tick() {
        if (!(this.resident.level() instanceof ServerLevel level)) {
            return;
        }
        var targetId = this.resident.getFollowResidentId();
        if (targetId == null) {
            return;
        }
        var target = findTarget(level, targetId);
        if (target == null || !PracticeObserver.isEligibleMentor(this.resident, target)) {
            this.resident.setFollowResidentId(null);
            return;
        }
        // Real mentor-following practice signals the study cap through the shared icon slot.
        com.bmf.bmfstown.leisure.LeisureIcon.STUDY.signal(this.resident);
        double dist = this.resident.distanceToSqr(target);
        if (dist > 6.0D * 6.0D) {
            boolean sprint = LandGait.followSprint(this.resident.isSprinting(), dist);
            if (this.resident.getNavigation().isDone() || this.resident.tickCount % 10 == 0)
                this.resident.getNavigation().moveTo(target, com.bmf.bmfstown.config.Speeds.normal());
            LandGait.path(this.resident, sprint);
        } else {
            this.resident.getNavigation().stop();
            this.resident.getLookControl().setLookAt(target);
        }
    }

    @Override public void stop() { this.resident.getNavigation().stop(); }

    private Resident findTarget(ServerLevel level, java.util.UUID id) {
        var loaded = level.getEntity(id);
        return loaded instanceof Resident candidate && candidate.isAlive()
                && candidate.getBoundingBox().intersects(resident.getBoundingBox().inflate(64D))
                ? candidate : null;
    }
}
