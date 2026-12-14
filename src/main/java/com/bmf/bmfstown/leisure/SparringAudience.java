package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.entity.NavOps;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.preference.PreferenceContent;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** One public bout, not a world-wide subscription. Invitations and watching never award a result. */
final class SparringAudience {
    private final UUID left;
    private final UUID right;
    private final Map<UUID, Watch> guests = new LinkedHashMap<>();
    private long heartbeat;
    private int frame;
    private boolean exchanging;
    private boolean closed;
    private UUID winner;
    private long reactionEnds;

    private SparringAudience(ServerLevel level, Resident a, Resident b) {
        left = a.getUUID();
        right = b.getUUID();
        heartbeat = level.getGameTime();
    }

    /** One local notice. The offer is optional and cannot take MOVE from a higher priority goal. */
    static SparringAudience begin(ServerLevel level, Resident a, Resident b, TownZone zone) {
        var audience = new SparringAudience(level, a, b);
        int limit = Config.SPARRING_AUDIENCE_LIMIT.get();
        if (limit == 0) return audience;
        int radius = Config.SPARRING_AUDIENCE_RANGE.get();
        Vec3 center = a.position().lerp(b.position(), .5);
        var nearby = level.getEntitiesOfClass(Resident.class, new AABB(center, center).inflate(radius, 4, radius),
                r -> r != a && r != b && r.isAlive() && Resident.isSameTown(a, r)
                        && r.distanceToSqr(center) <= radius * radius);
        nearby.sort(Comparator.comparingDouble(r -> r.distanceToSqr(center)));
        // Avoid common through routes, including the next few steps already planned by passers-by.
        var traffic = new java.util.HashSet<BlockPos>();
        for (Resident r : nearby) {
            Path path = r.getNavigation().getPath();
            if (path == null) continue;
            for (int i = path.getNextNodeIndex(); i < Math.min(path.getNextNodeIndex() + 4, path.getNodeCount()); i++)
                traffic.add(path.getNodePos(i));
        }
        for (Resident r : nearby) {
            var goal = r.getLeisureGoal();
            if (!goal.mayNoticeBout(level, zone)) continue;
            boolean present = goal.currentVisit() instanceof PlazaGatherActivity;
            if (r.getRandom().nextDouble() >= interest(level, r, a, b, present)) continue;
            var spot = audience.findSpot(level, r, a, b, zone, center, traffic);
            if (spot == null) continue;
            var watch = audience.new Watch(spot);
            goal.offerWatch(level, watch);
            audience.guests.put(r.getUUID(), watch);
            if (audience.guests.size() >= limit) break;
        }
        return audience;
    }

    private static double interest(ServerLevel level, Resident viewer, Resident a, Resident b, boolean attending) {
        double chance = attending ? .65 : .32;
        chance += .004 * (viewer.axisValue(PersonalityAxis.CURIOUS) - 50);
        chance += .004 * (viewer.axisValue(PersonalityAxis.SOCIAL) - 50);
        if (viewer.likesPreferenceAny(Set.of(PreferenceContent.id("hobby", PreferenceActivities.SPARRING)))) chance += .25;
        var bonds = Friendships.get(level);
        if (friend(bonds, viewer, a) || friend(bonds, viewer, b)) chance += .20;
        return Math.clamp(chance, .05, 1);
    }

    private static boolean friend(Friendships data, Resident viewer, Resident participant) {
        var bond = data.bond(viewer.getUUID(), participant.getUUID());
        return bond != null && bond.stage().ordinal() >= Friendships.Stage.FRIEND.ordinal();
    }

    private BlockPos findSpot(ServerLevel level, Resident r, Resident a, Resident b, TownZone zone,
                              Vec3 center, Set<BlockPos> traffic) {
        List<BlockPos> choices = new ArrayList<>(33);
        choices.add(BlockPos.containing(r.getX(), r.getY() + .125, r.getZ()));
        for (int ring : new int[]{3, 5}) {
            for (int i = 0; i < 16; i++) {
                double angle = i * Math.PI / 8;
                choices.add(BlockPos.containing(center.add(Math.cos(angle) * ring, .125, Math.sin(angle) * ring)));
            }
        }
        choices.sort(Comparator.comparingDouble(p -> r.distanceToSqr(p.getBottomCenter())));
        for (var pos : choices) {
            var point = pos.getBottomCenter();
            if (!zone.contains(pos) || traffic.contains(pos) || !outside(point, center)
                    || point.distanceToSqr(center) > 5.5 * 5.5
                    || guests.values().stream().anyMatch(w -> w.spot.distSqr(pos) < 4)
                    || !LeisurePositions.publicAvailable(level, r, pos)
                    || nearDoor(level, pos)) continue;
            Vec3 eye = point.add(0, r.getEyeHeight(), 0);
            if (clear(level, r, eye, a) && clear(level, r, eye, b)
                    && LeisurePositions.holdPublic(level, r, pos)) return pos.immutable();
        }
        return null;
    }

    private static boolean outside(Vec3 point, Vec3 center) {
        return point.subtract(center).horizontalDistanceSqr() >= 2.5 * 2.5;
    }

    private static boolean nearDoor(ServerLevel level, BlockPos at) {
        for (var side : Direction.Plane.HORIZONTAL) {
            BlockPos next = at.relative(side);
            if (!level.hasChunkAt(next) || level.getBlockState(next).is(BlockTags.DOORS)) return true;
        }
        return false;
    }

    private static boolean clear(ServerLevel level, Resident watcher, Vec3 eye, Resident target) {
        return level.clip(new ClipContext(eye, target.getEyePosition(), ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, watcher)).getType() == HitResult.Type.MISS;
    }

    void tick(ServerLevel level, Resident a, Resident b, boolean exchanging) {
        if (closed) return;
        heartbeat = level.getGameTime();
        this.exchanging = exchanging;
        ++frame;
    }

    @Occurrence(value = "life.spar.witness", resumes = "leisure.spar")
    void finish(ServerLevel level, Resident a, Resident b, Resident winner) {
        if (closed || !left.equals(a.getUUID()) || !right.equals(b.getUUID()) || winner != a && winner != b) return;
        closed = true;
        this.winner = winner.getUUID();
        reactionEnds = level.getGameTime() + 28;
        for (var entry : guests.entrySet()) {
            if (!(level.getEntity(entry.getKey()) instanceof Resident viewer)) continue;
            var watch = entry.getValue();
            if (watch.stopped || !exchanging || watch.seen < 4 || watch.lastSeen < frame - 1
                    || !viewer.getLeisureGoal().watchingNow(watch, level)
                    || !watch.sees(level, viewer, a, b)) continue;
            watch.witness = true;
            LifeStories.witnessed(level, viewer, LifeStories.Kind.WATCH);
        }
    }

    void cancel() {
        closed = true;
    }

    /** A leisure-only activity. No held item, equipment, work order or record is changed by travel. */
    final class Watch implements LeisureActivity {
        private final BlockPos spot;
        private int seen;
        private int lastSeen = -1;
        private long renewAt;
        private boolean stopped;
        private boolean witness;
        private Path checked;

        private Watch(BlockPos spot) {
            this.spot = spot;
        }

        BlockPos position() { return spot; }

        void withdraw(Resident viewer, ServerLevel level) {
            if (stopped) return;
            stopped = true;
            checked = null;
            LeisurePositions.release(level, viewer, spot);
        }

        boolean pending(long now) {
            return !closed && !stopped && now >= heartbeat && now - heartbeat <= 3;
        }

        @Override
        public boolean canStart(Resident viewer, ServerLevel level) {
            return pending(level.getGameTime()) && viewer.getLeisureGoal().watchSafe(level);
        }

        @Override
        public boolean start(Resident viewer, ServerLevel level) {
            if (!canStart(viewer, level) || !LeisurePositions.holdPublic(level, viewer, spot)) return false;
            viewer.getNavigation().stop();
            return true;
        }

        @Override
        public boolean tick(Resident viewer, ServerLevel level) {
            long now = level.getGameTime();
            if (stopped || !viewer.getLeisureGoal().watchSafe(level)
                    || !(level.getEntity(left) instanceof Resident a) || !(level.getEntity(right) instanceof Resident b)
                    || !a.isAlive() || !b.isAlive() || !Resident.isSameTown(viewer, a)
                    || !Resident.isSameTown(viewer, b)) return end(viewer, level);
            if (closed) {
                if (!witness || now >= reactionEnds || !LeisurePositions.arrived(viewer, spot)) return end(viewer, level);
                var victor = winner.equals(left) ? a : b;
                if (!viewer.hasLineOfSight(victor)) return end(viewer, level);
                viewer.getLookControl().setLookAt(victor, 28F, 20F);
                LeisureIcon.WATCH.signal(viewer);
                return true;
            }
            if (!pending(now) || now >= renewAt && !LeisurePositions.holdPublic(level, viewer, spot)) return end(viewer, level);
            if (now >= renewAt) renewAt = now + 10;
            var center = a.position().lerp(b.position(), .5);
            if (!outside(spot.getBottomCenter(), center)) return end(viewer, level);
            if (!LeisurePositions.arrived(viewer, spot)) {
                seen = 0;
                if (NavOps.approachWithRange(viewer, spot, Speeds.normal(), false, 24) == NavOps.Nav.STUCK)
                    return end(viewer, level);
                var path = viewer.getNavigation().getPath();
                if (path != null && path != checked) {
                    checked = path;
                    double distance = Math.min(viewer.position().subtract(center).horizontalDistanceSqr(), 4);
                    for (int i = path.getNextNodeIndex(); i < path.getNodeCount(); i++) {
                        double next = path.getNodePos(i).getBottomCenter().subtract(center).horizontalDistanceSqr();
                        if (next + .05 < distance) return end(viewer, level);
                        distance = Math.min(next, 4);
                    }
                }
                return true;
            }
            viewer.getNavigation().stop();
            var focus = a.getEyePosition().lerp(b.getEyePosition(), .5);
            viewer.getLookControl().setLookAt(focus.x, focus.y, focus.z, 30F, 25F);
            if (!sees(level, viewer, a, b)) {
                seen = 0;
                return true;
            }
            LeisureIcon.WATCH.signal(viewer);
            if (exchanging && frame != lastSeen) {
                seen = lastSeen == frame - 1 ? seen + 1 : 1;
                lastSeen = frame;
            }
            return true;
        }

        private boolean sees(ServerLevel level, Resident r, Resident a, Resident b) {
            if (!LeisurePositions.arrived(r, spot) || !LeisurePositions.publicAvailable(level, r, spot)
                    || !outside(r.position(), a.position().lerp(b.position(), .5))
                    || r.distanceToSqr(a) > 64 || r.distanceToSqr(b) > 64) return false;
            Vec3 forward = Vec3.directionFromRotation(r.getXRot(), r.getYHeadRot());
            var eyes = r.getEyePosition();
            return forward.dot(a.getEyePosition().subtract(eyes).normalize()) >= .5
                    && forward.dot(b.getEyePosition().subtract(eyes).normalize()) >= .5
                    && r.hasLineOfSight(a) && r.hasLineOfSight(b);
        }

        private boolean end(Resident viewer, ServerLevel level) {
            abort(viewer, level);
            return false;
        }

        @Override
        public void abort(Resident viewer, ServerLevel level) {
            if (stopped) return;
            withdraw(viewer, level);
            viewer.getNavigation().stop();
        }
    }
}
