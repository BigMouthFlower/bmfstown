package com.bmf.bmfstown.entity;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.LecternBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * A production bench needs a free place for the operator, not just a usable interaction ray.
 * This lease covers both feet and machine, not ingredients or orders. Server thread only.
 */
final class WorkPosition {
    private static final int OCCUPANT_GRACE = 10;
    private static final int MAX_BLOCKED = 120;
    private final Set<BlockPos> rejected = new HashSet<>();
    private ServerLevel level;
    private BlockPos target;
    private BlockPos stand;
    private UUID owner;
    private long retryAt;
    private long obstructedSince = -1;
    private long waitingSince = -1;
    private boolean ready;

    boolean ready() {
        return ready;
    }

    void clear() {
        release();
        level = null;
        target = null;
        owner = null;
        rejected.clear();
        retryAt = 0;
        waitingSince = -1;
    }

    private void release() {
        if (stand != null) StandingClaims.release(level, owner, stand, target);
        stand = null;
        ready = false;
        obstructedSince = -1;
    }

    NavOps.Nav approach(Resident actor, BlockPos station, double reach, double speed) {
        ready = false;
        if (!(actor.level() instanceof ServerLevel world) || station == null || !world.hasChunkAt(station)
                || world.getBlockState(station).isAir()) {
            clear();
            return NavOps.Nav.STUCK;
        }
        if (level != world || !station.equals(target) || !actor.getUUID().equals(owner)) {
            clear();
            level = world;
            target = station.immutable();
            owner = actor.getUUID();
            // Do not let an earlier path (e.g. to a chest) carry the actor onto the machine.
            actor.getNavigation().stop();
        }
        long now = world.getGameTime();
        if (stand != null) {
            if (!StandingClaims.available(world, actor, stand) || !valid(actor, stand)) {
                actor.getNavigation().stop();
                release();
            }
        }
        if (stand == null) {
            if (now < retryAt) return NavOps.Nav.MOVING;
            stand = choose(actor);
            if (stand == null) {
                if (waitingSince < 0) waitingSince = now;
                if (now - waitingSince >= MAX_BLOCKED) {
                    NavOps.blacklist(actor, target);
                    clear();
                    return NavOps.Nav.STUCK;
                }
                retryAt = now + NavOps.RETRY_TICKS;
                return NavOps.Nav.MOVING;
            }
        }
        if (!StandingClaims.holdWork(level, actor, stand, target)) {
            // Another operator already owns this machine, even if its far side is empty.
            // Wait without owning either resource or blacklisting a perfectly valid path.
            actor.getNavigation().stop();
            release();
            if (waitingSince < 0) waitingSince = now;
            if (now - waitingSince >= MAX_BLOCKED) {
                clear();
                return NavOps.Nav.STUCK;
            }
            retryAt = now + NavOps.RETRY_TICKS;
            return NavOps.Nav.MOVING;
        }
        if (!atStand(actor)) {
            NavOps.Nav nav = NavOps.approachWithRange(actor, stand, speed, false, 0, false);
            if (nav == NavOps.Nav.STUCK) reject(actor, now);
            return NavOps.Nav.MOVING;
        }
        NavOps.finishApproach(actor, stand);
        if (!NavOps.canInteract(actor, target, reach)) {
            reject(actor, now);
            return NavOps.Nav.MOVING;
        }
        if (occupied(actor, actor.getBoundingBox())) {
            if (obstructedSince < 0) obstructedSince = now;
            if (now - obstructedSince >= OCCUPANT_GRACE) reject(actor, now);
            return NavOps.Nav.MOVING;
        }
        obstructedSince = waitingSince = -1;
        rejected.clear();
        face(actor, target);
        ready = true;
        return NavOps.Nav.ARRIVED;
    }

    private void reject(Resident actor, long now) {
        rejected.add(stand);
        actor.getNavigation().stop();
        release();
        retryAt = now + NavOps.RETRY_TICKS;
    }

    private boolean atStand(Resident actor) {
        return actor.blockPosition().equals(stand) && Math.abs(actor.getY() - stand.getY()) < .45
                && Vec3.atBottomCenterOf(stand).distanceToSqr(actor.position()) <= .50
                && Vec3.atBottomCenterOf(target).subtract(actor.position()).horizontalDistanceSqr() <= 3.6;
    }

    private BlockPos choose(Resident actor) {
        BlockPos best = null;
        double score = Double.MAX_VALUE;
        var state = level.getBlockState(target);
        var front = state.getBlock() instanceof LecternBlock ? target.relative(state.getValue(LecternBlock.FACING)) : null;
        for (int dy = 0; dy >= -1; dy--) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dz == 0) continue;
                    BlockPos p = target.offset(dx, dy, dz);
                    if (rejected.contains(p) || !StandingClaims.available(level, actor, p) || NavOps.blocked(actor, p)
                            || !valid(actor, p) || occupied(actor, actor.getDimensions(actor.getPose())
                            .makeBoundingBox(Vec3.atBottomCenterOf(p)))) continue;
                    double rank = Math.abs(dy) * 12 + (dx != 0 && dz != 0 ? 8 : 0)
                            + (nearDoor(p) ? 30 : 0) + (p.equals(actor.blockPosition()) ? -6 : 0)
                            + (p.equals(front) ? -3 : 0)
                            + Math.sqrt(Vec3.atBottomCenterOf(p).distanceToSqr(actor.position()));
                    if (rank < score) {
                        best = p;
                        score = rank;
                    }
                }
            }
        }
        return best;
    }

    private boolean nearDoor(BlockPos p) {
        for (Direction side : Direction.Plane.HORIZONTAL) {
            BlockPos adjacent = p.relative(side);
            if (level.hasChunkAt(adjacent) && level.getBlockState(adjacent).is(BlockTags.DOORS)) return true;
        }
        return false;
    }

    private boolean valid(Resident actor, BlockPos p) {
        if (NavOps.hazardousColumn(level, p)
                || !level.getBlockState(p.below()).isFaceSturdy(level, p.below(), Direction.UP)
                || !level.getFluidState(p).isEmpty()) return false;
        var feet = level.getBlockState(p);
        if (!feet.getCollisionShape(level, p).isEmpty() && !feet.is(BlockTags.WOOL_CARPETS)) return false;
        if (!level.getBlockState(p.above()).getCollisionShape(level, p.above()).isEmpty()) return false;
        var hit = level.clip(new ClipContext(Vec3.atBottomCenterOf(p).add(0, actor.getEyeHeight(), 0),
                Vec3.atCenterOf(target), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, actor));
        return hit.getType() == HitResult.Type.MISS || hit.getBlockPos().equals(target);
    }

    private static boolean occupied(Resident actor, AABB box) {
        return !actor.level().getEntitiesOfClass(LivingEntity.class, box.deflate(.015),
                other -> other != actor && other.isAlive() && !other.isSpectator()).isEmpty();
    }

    static void face(Resident actor, BlockPos target) {
        double dx = target.getX() + .5 - actor.getX();
        double dz = target.getZ() + .5 - actor.getZ();
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float turn = Mth.approachDegrees(actor.yBodyRot, yaw, 35F);
        actor.setYRot(turn);
        actor.setYBodyRot(turn);
        actor.getLookControl().setLookAt(target.getX() + .5, target.getY() + .75, target.getZ() + .5, 35F, 25F);
    }
}
