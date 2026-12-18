package com.bmf.bmfstown.entity;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.ai.goal.Goal;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;

/**
 * 归还待办执行 Goal（决策 #72，2026-11-17）。
 *
 * <p>背景：{@link JobKit#giveBack} 加了可达距离判定
 * （{@link JobKit#RETURN_REACH}）后，停工时人不在容器边就还不出货——
 * 旧版会"隔空放进去"（用户实测酒保在大厅停工、货进了十几格外的酒窖，
 * 开盖动画也在远处播，玩家看到的就是手一挥东西没了）。为守住
 * "下班不揣料"铁律又不违反物理真实，giveBack 够不着时挂
 * {@link Resident.PendingReturn}，本 Goal 负责走过去再还。
 *
 * <h2>运行节奏</h2>
 * <ol>
 *   <li>每 tick 先做<b>到位结算</b>：可达范围内的登记容器挨个卸
 *       （沿路路过箱子也顺手卸——接力归还的 Goal 版）；</li>
 *   <li>卸空 → 清待还、停导航，Goal 自然退出；</li>
 *   <li>还有剩 → 挑最近的未失败容器，交给 {@link NavOps} 绕路和限次重试。
 *       箱满或确实走不到时尝试下一个。全都失败时货物留在身上。</li>
 * </ol>
 *
 * <h2>优先级</h2>
 * 3：压过工作(4)与闲暇(5)——还完货再干别的；让位开门/逃跑(2)——
 * 先顾命，逃完回来接着还（待还在，Goal 会被重新选中）。
 *
 * <h2>生命周期注意</h2>
 * 私人背包的旧归还任务为内存态；重载后由原职业流程重新安排。
 * 炼金工坊的专属待还货物按原镇持久化，重载后仍尝试实际归还。
 */
public class ReturnCargoGoal extends Goal {

    private final Resident resident;
    private final WorkstationApproach workstation = new WorkstationApproach();

    /**
     * 自上次成功送达以来"收不进"的容器（满箱）。卸进任何一格就清空——
     * 满是动态的（别人可能取走东西），重置后值得再试。
     */
    private final Set<BlockPos> failed = new HashSet<>();

    private java.util.UUID workshopOwner;
    private Resident.PendingReturn workshopTask;
    private int retryWorkshopAt;
    private boolean workshopDue() {
        if (resident.tickCount < retryWorkshopAt || !(resident.level() instanceof ServerLevel level)) return false;
        var owner=resident.getIdentity().townId();
        if (!resident.workshopReturns.has(owner)) return false;
        var town=resident.boundTown();
        if (town==null) return false;
        for (long packed : town.workshop().containers) {
            var pos=BlockPos.of(packed);
            if (!level.hasChunkAt(pos)) continue;
            var container=JobKit.containerAt(level,pos);
            if (container!=null && resident.workshopReturns.fits(owner,container)) return true;
        }
        retryWorkshopAt=resident.tickCount+80;
        return false;
    }

    private boolean remaining(Resident.PendingReturn pending) {
        return workshopTask!=null ? resident.workshopReturns.has(workshopOwner)
                : JobKit.hasMatching(resident.getInventory(),pending.filter());
    }

    private void finishAttempt() {
        if (workshopTask!=null) {
            retryWorkshopAt=resident.tickCount+80;
            workshopTask=null;
            workstation.reset();
            failed.clear();
        } else resident.clearPendingReturn();
        resident.getNavigation().stop();
    }

    public ReturnCargoGoal(Resident resident) {
        this.resident = resident;
        this.setFlags(EnumSet.of(Goal.Flag.MOVE));
    }

    @Override
    public boolean canUse() {
        return this.resident.getPendingReturn() != null || workshopDue();
    }

    @Override
    public boolean canContinueToUse() {
        return workshopTask != null ? workshopOwner.equals(resident.getIdentity().townId()) && resident.workshopReturns.has(workshopOwner) && resident.boundTown() != null : this.resident.getPendingReturn() != null;
    }

    @Override
    public void start() {
        this.failed.clear();
        if (workshopDue()) {
            var town=resident.boundTown(); workshopOwner=town.id();
            workshopTask=new Resident.PendingReturn(town.workshop().containers.stream().map(BlockPos::of).toList(), stack -> false);
        }
    }

    @Override
    public void stop() {
        this.workshopTask=null; this.workshopOwner=null;
        this.workstation.reset();
        this.resident.getNavigation().stop();
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void tick() {
        Resident.PendingReturn pending = workshopTask != null ? workshopTask : this.resident.getPendingReturn();
        if (pending == null
                || !(this.resident.level() instanceof ServerLevel level)) {
            return;
        }

        // ---- 1. 到位结算：可达范围内的容器挨个卸（沿路路过也顺手卸） ----
        settleInRange(level, pending);

        if (!remaining(pending)) {
            finishAttempt();
            return;
        }

        // ---- 2. 选下一个目标：最近的、没试死过的 ----
        BlockPos next = pickDest(pending);
        if (next == null) {
            // 池子全部试死（满/被拆）= #70 兜底口径：留身上，清待还
            finishAttempt();
            return;
        }
        // 到位后的卸货由下一刻按实时距离核对；卡住时让出目标。
        if (workshopTask != null && !level.hasChunkAt(next) || this.workstation.approach(this.resident, next, JobKit.RETURN_REACH,
                com.bmf.bmfstown.config.Speeds.normal()) == NavOps.Nav.STUCK) {
            this.failed.add(next);
        }
    }

    /** 可达范围内所有登记容器挨个卸；收不进的记失败名单，送达的清名单。 */
    private void settleInRange(ServerLevel level, Resident.PendingReturn pending) {
        double reachSqr = JobKit.RETURN_REACH * JobKit.RETURN_REACH;
        for (BlockPos pos : sortedByDistance(pending.pool())) {
            if (!remaining(pending)) {
                return; // 卸空了
            }
            if (pos.distSqr(this.resident.blockPosition()) > reachSqr) {
                break; // 后面只会更远
            }
            if (!NavOps.canInteract(this.resident, pos, JobKit.RETURN_REACH)) {
                continue;
            }
            Container target = JobKit.containerAt(level, pos);
            if (target == null) {
                this.failed.add(pos); // 被拆了：当次会话内别再选它
                continue;
            }
            if (workshopTask != null) {
                var town=resident.boundTown();
                if (town == null || !town.id().equals(workshopOwner) || !town.workshop().containers.contains(pos.asLong())) {
                    failed.add(pos); continue;
                }
                if (resident.workshopReturns.deliver(workshopOwner, target)) {
                    this.resident.containerFxOpenThenClose(level, pos, 10); failed.remove(pos);
                } else failed.add(pos);
                continue;
            }
            int before = JobKit.countMatching(this.resident.getInventory(), pending.filter());
            JobKit.unloadInto(target, this.resident.getInventory(), pending.filter());
            if (JobKit.countMatching(this.resident.getInventory(), pending.filter()) < before) {
                this.resident.containerFxOpenThenClose(level, pos, 10);
                this.failed.remove(pos);
            } else {
                this.failed.add(pos); // 收不进（满箱）
            }
        }
    }

    /** 池子里距离最近的、没试死过的容器；全试死返回 null。 */
    @Nullable
    private BlockPos pickDest(Resident.PendingReturn pending) {
        for (BlockPos pos : sortedByDistance(pending.pool())) {
            if (!this.failed.contains(pos)) {
                return pos;
            }
        }
        return null;
    }

    private java.util.List<BlockPos> sortedByDistance(java.util.List<BlockPos> pool) {
        java.util.List<BlockPos> sorted = new ArrayList<>(pool);
        sorted.sort(Comparator.comparingDouble(p -> p.distSqr(this.resident.blockPosition())));
        return sorted;
    }
}
