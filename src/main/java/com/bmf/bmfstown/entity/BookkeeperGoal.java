package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.network.BookkeepingDesk;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;
import org.jetbrains.annotations.Nullable;

import java.util.EnumSet;

/**
 * 簿记员的"带路"Goal（v0.8.1）：走到目标容器旁，对它撒 10 秒绿色粒子
 * （原版堆肥"施肥"粒子），玩家跟着走就能找到东西。
 *
 * <h2>触发</h2>
 * 面板查询弹层里点了某个物品 → 服务端在簿记员身上挂目标（
 * {@link Resident#setBookkeeperFindTarget}），本 Goal 的 canUse 立即激活。
 * 到达并撒完粒子后自动清目标收工。
 *
 * <h2>边界</h2>
 * 带路是一次性差事：不挡吃饭睡觉（睡眠 Goal 照常），觅食优先；
 * 玩家跟不上就自己看 F3 坐标——簿记员不等人的（v1 简化）。
 */
public class BookkeeperGoal extends Goal {

    /** 到达判定距离（格）。 */
    private static final double ARRIVE_RANGE = 3.0D;

    /** 到达后撒粒子的时长（tick）：10 秒。 */
    private static final int MARK_TICKS = 200;

    /** 撒粒子的间隔（tick）。 */
    private static final int PARTICLE_INTERVAL = 5;

    private final Resident resident;
    private final WorkstationApproach workstation = new WorkstationApproach();
    private boolean running;
    private int markTimer;
    private int particleCooldown;

    /** 正在执行的差事目标：撒粒子途中被换单时用于识别并丢弃旧进度。 */
    @Nullable
    private BlockPos activeTarget;
    /** 本次差事是否因寻路失败结束；stop 时保留该原因，其余正常收尾清除。 */
    private boolean blocked;

    public BookkeeperGoal(Resident resident) {
        this.resident = resident;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        if (this.resident.localDutyBlocked()) {
            return false; // 城外回城期间挂起（2026-11-19 #91b）
        }
        return this.resident.getProfession()
                == com.bmf.bmfstown.entity.profile.ProfessionType.BOOKKEEPER
                && this.resident.getBookkeeperFindTarget() != null
                // 夜里被点单时服务端会先 wakeUpForErrand() 叫醒（用户定稿：叫醒就去带路）
                && !this.resident.isSleeping()
                && !this.resident.isForaging();
    }

    @Override
    public boolean canContinueToUse() {
        if (this.resident.localDutyBlocked()) {
            return false; // 城外回城期间挂起（2026-11-19 #91b）
        }
        return this.resident.getBookkeeperFindTarget() != null
                && this.resident.getProfession()
                == com.bmf.bmfstown.entity.profile.ProfessionType.BOOKKEEPER;
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void start() {
        this.running = true;
        this.blocked = false;
        WorkReasons.clear(this.resident);
        // 清残留计时器：上次标记中途被顶会留下 markTimer，
        // 不清的话新差事直接跳进"撒粒子"分支原地站桩（v0.8.1 实测 bug）
        this.markTimer = 0;
        this.particleCooldown = 0;
        BlockPos target = this.resident.getBookkeeperFindTarget();
        this.activeTarget = target;
        WorkIcon.FIND.set(resident, true);
        com.mojang.logging.LogUtils.getLogger().info(
                "[BmfTown][簿记] {} 接单出发 → {}（开始计算路径）",
                this.resident.getName().getString(), target.toShortString());
        this.resident.getNavigation().moveTo(
                target.getX() + 0.5D, target.getY(), target.getZ() + 0.5D,
                com.bmf.bmfstown.config.Config.STROLL_SPEED.get());
        com.mojang.logging.LogUtils.getLogger().debug(
                "[BmfTown][簿记] {} 带路出发 → {}", this.resident.getName().getString(),
                target.toShortString());
    }

    @Override
    public void stop() {
        WorkIcon.FIND.set(resident, false);
        if (!this.blocked) {
            WorkReasons.clear(this.resident);
        }
        this.workstation.reset();
        if (this.running) {
            com.mojang.logging.LogUtils.getLogger().info(
                    "[BmfTown][簿记] {} 带路结束（撒粒子剩余={} tick）",
                    this.resident.getName().getString(), Math.max(this.markTimer, 0));
        }
        if (this.running) this.resident.getNavigation().stop();
        this.running = false;
    }

    @Override
    public void tick() {
        BlockPos target = this.resident.getBookkeeperFindTarget();
        if (target == null) {
            WorkIcon.FIND.set(resident, false);
            return;
        }
        ServerLevel level = (ServerLevel) this.resident.level();

        // 撒粒子途中被换单（玩家又点了新物品）：Goal 没有重启，残留的
        // markTimer 会朝新目标撒粒子并用 navigation.stop() 把人钉在原地——
        // "先亮绿光几秒后才走"实测根因。目标一变立即丢弃旧进度重新走。
        if (!target.equals(this.activeTarget)) {
            this.activeTarget = target;
            this.markTimer = 0;
            this.particleCooldown = 0;
            this.resident.getNavigation().moveTo(
                    target.getX() + 0.5D, target.getY(), target.getZ() + 0.5D,
                    com.bmf.bmfstown.config.Config.STROLL_SPEED.get());
            com.mojang.logging.LogUtils.getLogger().info(
                    "[BmfTown][簿记] {} 换单 → {}（重新出发）",
                    this.resident.getName().getString(), target.toShortString());
        }

        if (markTimer > 0) {
            // 已到达：持续撒施肥绿粒子
            if (markTimer == MARK_TICKS - 1) {
                com.mojang.logging.LogUtils.getLogger().info(
                        "[BmfTown][簿记] {} 到达目标，开始标记", this.resident.getName().getString());
            }
            com.bmf.bmfstown.entity.profile.HungerSystem.worked(this.resident);
            markTimer--;
            if (--this.particleCooldown <= 0) {
                this.particleCooldown = PARTICLE_INTERVAL;
                level.sendParticles(ParticleTypes.COMPOSTER,
                        target.getX() + 0.5D, target.getY() + 0.6D, target.getZ() + 0.5D,
                        3, 0.3D, 0.3D, 0.3D, 0.0D);
            }
            this.resident.getNavigation().stop();
            if (markTimer <= 0) {
                WorkIcon.FIND.set(resident, false);
                WorkReasons.clear(this.resident);
                com.bmf.bmfstown.book.KnowledgeWork.completed(resident,com.bmf.bmfstown.entity.profile.ProfessionType.BOOKKEEPER);
                BookkeepingDesk.finish(resident, null);
                this.resident.setBookkeeperFindTarget(null); // 差事完成
            }
            return;
        }

        // 前往目标容器（NavOps：有限重试，到不了就放弃这趟差事）
        NavOps.Nav nav = this.workstation.approach(this.resident, target,
                BookkeepingDesk.meeting(resident) ? 2.25D : ARRIVE_RANGE,
                com.bmf.bmfstown.config.Config.STROLL_SPEED.get());
        if (nav == NavOps.Nav.STUCK) {
            this.blocked = true;
            var targetName = level.hasChunkAt(target) ? level.getBlockState(target).getBlock().getName()
                    : net.minecraft.network.chat.Component.translatable("work.bmfstown.label.chest");
            WorkReasons.recent(this.resident, WorkReasons.reason(level.hasChunkAt(target) ? "path" : "target_unloaded", targetName));
            WorkIcon.FIND.set(resident, false);
            BookkeepingDesk.finish(resident, "blocked");
            this.resident.setBookkeeperFindTarget(null); // 差事作废，下轮换目标
            return;
        }
        if (nav != NavOps.Nav.ARRIVED) {
            return;
        }
        WorkReasons.clear(this.resident);
        if (BookkeepingDesk.meet(resident)) return;
        this.markTimer = MARK_TICKS;
        this.particleCooldown = 0;
    }
}
