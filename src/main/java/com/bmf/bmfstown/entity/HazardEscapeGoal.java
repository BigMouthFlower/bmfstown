package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.config.Speeds;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;

/** 被推上营火、脚下点火等情况：优先走离实际接触的危险格，不更改原版伤害。 */
final class HazardEscapeGoal extends Goal {
    private final Resident resident;
    private boolean active;
    private int cooldown;

    HazardEscapeGoal(Resident resident) {
        this.resident = resident;
        // 给 FloatGoal 留下 JUMP，落入熔岩时仍能浮起。
        setFlags(EnumSet.of(Flag.MOVE));
    }

    boolean active() {
        return active;
    }

    @Override
    public boolean canUse() {
        if (resident.isPassenger() && !(resident.getVehicle() instanceof SeatEntity)) return false;
        // entityInside 取整个碰撞箱。只看 blockPosition 会漏掉脚踩矮营火及跨格擦边。
        AABB box = resident.getBoundingBox();
        var level = resident.level();
        var pos = new BlockPos.MutableBlockPos();
        int bottom = Mth.floor(box.minY + .001);
        int top = Mth.floor(box.maxY - .001);
        for (int x = Mth.floor(box.minX + .001); x <= Mth.floor(box.maxX - .001); x++) {
            for (int z = Mth.floor(box.minZ + .001); z <= Mth.floor(box.maxZ - .001); z++) {
                if (!level.hasChunkAt(pos.set(x, bottom, z))) continue;
                // 岩浆块是 stepOn 伤害：脚与支撑面齐平，不在碰撞箱内。
                if (box.minY - bottom < .001 && level.getBlockState(pos.set(x, bottom - 1, z)).is(Blocks.MAGMA_BLOCK)) {
                    return true;
                }
                for (int y = bottom; y <= top; y++) {
                    if (NavOps.dangerous(level.getBlockState(pos.set(x, y, z)))) return true;
                }
            }
        }
        return false;
    }

    @Override
    public void start() {
        active = true;
        cooldown = 0;
        resident.wakeUpForThreat();
        if (resident.getVehicle() instanceof SeatEntity seat) seat.evict();
        resident.getNavigation().stop();
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void tick() {
        var navigation = resident.getNavigation();
        var level = resident.level();
        BlockPos from = resident.blockPosition();
        // 擦边时中心格已安全，原版会判断「已到达」。仍需向格心挪开这几厘米。
        if (NavOps.isStandable(level, from)) {
            navigation.stop();
            resident.getMoveControl().setWantedPosition(from.getX() + .5, from.getY(), from.getZ() + .5, Speeds.hurry());
            return;
        }
        if (!resident.onGround() && !resident.isInLiquid() && !resident.isInPowderSnow) return;
        if (cooldown-- > 0) return;
        cooldown = 9;
        // 仅在危险接触时做一次多目标寻路，而不是给每个候选点单独建路。
        Set<BlockPos> exits = new HashSet<>();
        for (BlockPos p : BlockPos.betweenClosed(from.offset(-2, -1, -2), from.offset(2, 1, 2))) {
            if (NavOps.isStandable(level, p)) exits.add(p.immutable());
        }
        navigation.stop();
        if (exits.isEmpty()) return;
        var path = navigation.createPath(exits, 0);
        if (path != null && path.canReach()) navigation.moveTo(path, Speeds.hurry());
    }

    @Override
    public void stop() {
        active = false;
        resident.getNavigation().stop();
    }
}
