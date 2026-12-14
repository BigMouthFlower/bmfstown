package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.leisure.RoadGreeting;
import com.bmf.bmfstown.town.BuildingPerception;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/**
 * One short visual lease per actor. No MOVE/LOOK claims, route edits, speech, rewards or saved state.
 * Only the direction and absolute expiry reach tracking clients, never the underlying memory.
 */
public final class LifeGestures {
    public static final int NOD = 1, OBSERVE = 2, RECALL = 3;

    private LifeGestures() {}

    public static int duration(int kind) {
        return switch (kind) {
            case NOD -> 14;
            case OBSERVE -> 18;
            case RECALL -> 12;
            default -> 0;
        };
    }

    static final class Lease {
        final long token;
        final int kind;
        final Resident other;
        final BlockPos feature;
        final java.util.UUID town;
        final long end;
        final net.minecraft.world.level.block.state.BlockState state;

        Lease(long token, int kind, Resident actor, Resident other, BlockPos feature) {
            this.token = token;
            this.kind = kind;
            this.other = other;
            this.feature = feature;
            this.town = actor.getIdentity().townId();
            this.end = actor.level().getGameTime() + duration(kind);
            this.state = feature == null ? null : actor.level().getBlockState(feature);
        }
    }

    public static long tryNod(Resident actor, Resident target) {
        if (actor == target || target == null || !actor.isFreeStrolling() || !target.isFreeStrolling()
                || target.level() != actor.level() || target.lifeGesture != null || target.isLifeGestureUnsafe()
                || actor.getIdentity().townId() == null
                || !actor.getIdentity().townId().equals(target.getIdentity().townId())) return 0;
        return begin(actor, NOD, target, null);
    }

    public static long tryRecall(Resident actor, BlockPos shelf) {
        return begin(actor, RECALL, null, shelf);
    }

    static long tryObserve(Resident actor, BlockPos feature) {
        return begin(actor, OBSERVE, null, feature);
    }

    private static long begin(Resident actor, int kind, Resident other, BlockPos feature) {
        if (!(actor.level() instanceof ServerLevel level) || actor.lifeGesture != null
                || actor.isLifeGestureUnsafe() || actor.getIdentity().townId() == null) return 0;
        if (kind != NOD && RoadGreeting.occupied(actor)) return 0;
        if (other == null && (feature == null || !BuildingPerception.canSee(level, actor.getEyePosition(), feature))) return 0;
        if (kind == RECALL && !level.getBlockState(feature).is(net.minecraft.world.level.block.Blocks.CHISELED_BOOKSHELF)) return 0;
        if (other != null && (!actor.hasLineOfSight(other) || other.distanceToSqr(actor) > 36.0)) return 0;
        Lease lease = new Lease(++actor.lifeGestureSequence, kind, actor, other,
                feature == null ? null : feature.immutable());
        actor.lifeGesture = lease;
        syncAim(actor, lease);
        return lease.token;
    }

    private static void syncAim(Resident actor, Lease lease) {
        Vec3 at = lease.other == null ? Vec3.atCenterOf(lease.feature) : lease.other.getEyePosition();
        Vec3 delta = at.subtract(actor.getEyePosition());
        // Degrees in signed 16-bit yaw and signed 8-bit pitch.
        int yaw = (int) Math.round(Math.toDegrees(Math.atan2(-delta.x, delta.z)));
        int pitch = (int) Math.round(Math.toDegrees(Math.atan2(-delta.y, delta.horizontalDistance())));
        actor.syncLifeGesture((lease.kind << 24) | ((yaw & 0xffff) << 8) | (pitch & 0xff), lease.end);
    }

    public static boolean isActive(Resident actor, long token) {
        Lease lease = actor.lifeGesture;
        return lease != null && lease.token == token && actor.level().getGameTime() < lease.end
                && !actor.isLifeGestureUnsafe();
    }

    public static void cancelNod(Resident actor, long token) {
        cancel(actor, token, NOD);
    }

    public static void cancelRecall(Resident actor, long token) {
        cancel(actor, token, RECALL);
    }

    private static void cancel(Resident actor, long token, int kind) {
        Lease lease = actor.lifeGesture;
        if (lease != null && lease.token == token && lease.kind == kind) reset(actor);
    }

    static void reset(Resident actor) {
        actor.lifeGesture = null;
        actor.syncLifeGesture(0, 0L);
        actor.setLifeAttentionUntil(0L);
    }

    static void tick(Resident actor, ServerLevel level) {
        Lease lease = actor.lifeGesture;
        if (lease == null) return;
        if (!isActive(actor, lease.token) || !lease.town.equals(actor.getIdentity().townId())) {
            reset(actor);
            return;
        }
        if (lease.other != null) {
            Resident other = lease.other;
            if (!actor.isFreeStrolling() || !other.isFreeStrolling() || other.level() != level
                    || other.isLifeGestureUnsafe() || !lease.town.equals(other.getIdentity().townId())
                    || actor.distanceToSqr(other) > 36.0 || !actor.hasLineOfSight(other)) {
                reset(actor);
                return;
            }
        } else if (!level.hasChunkAt(lease.feature) || level.getBlockState(lease.feature) != lease.state
                || !BuildingPerception.canSee(level, actor.getEyePosition(), lease.feature)) {
            reset(actor);
            return;
        }
        if ((lease.end - level.getGameTime()) % 4 == 0) syncAim(actor, lease);
    }
}
