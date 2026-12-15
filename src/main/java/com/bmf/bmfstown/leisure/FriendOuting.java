package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.preference.SocialPreferences;
import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.NavOps;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.social.DialogEngine;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/**
 * 一次结伴只占两个闲暇 Goal，不持有实体或区块。双方拿到 MOVE/LOOK 后才走近说话。
 * 一方失去控制、离场或超时，另一方在自己的下一次 tick 退出，不动抢占者的导航。
 */
final class FriendOuting implements LeisureActivity {
    static final int SEARCH_INTERVAL = 200;
    private static final int RETRY = 1200;
    private static final int JOIN = 40, MEET = 300, RESPONSE = 24, ANSWER = 80, TRAVEL = 480;
    private static final int WAIT_DISTANCE = 4;
    private enum Phase { JOINING, MEETING, INVITED, TRAVELLING, SHARING, DONE }

    private final UUID inviter;
    private final UUID friend;
    private final UUID town;
    private final long joinUntil;
    private Phase phase = Phase.JOINING;
    private long deadline;
    private long answerAt;
    private BlockPos sidestep;
    private static final double GAP = .9;
    private long conversation;
    private OutingDestination route;
    private long inviterTick;
    private long friendTick;
    private WalkProgress walk;
    private int inviterActiveTicks;
    private int friendActiveTicks;

    private FriendOuting(Resident a, Resident b, long now) {
        inviter = a.getUUID();
        friend = b.getUUID();
        town = a.getIdentity().townId();
        deadline = joinUntil = now + JOIN;
        inviterTick = friendTick = now;
    }

    static boolean seek(Resident a, ServerLevel level) {
        if (a.getRandom().nextDouble() >= .15 + .003 * a.axisValue(PersonalityAxis.SOCIAL)
                || !a.getLeisureGoal().availableForOuting(level) || a.boundTown() == null) return false;
        Resident chosen = null;
        double total = 0;
        int range = Config.INGAME_FRIEND_INVITE_RANGE.get();
        for (var b : level.getEntitiesOfClass(Resident.class, a.getBoundingBox().inflate(range, 6, range),
                b -> Resident.isSameTown(a, b) && EncounterGeometry.within(a, b, range, 6))) {
            if (!available(b, level)) continue;
            int rank = FamiliarFaces.rank(level, a, b);
            if (!nearEnough(a, b, rank)) continue;
            double weight = LeisureConversation.partnerWeight(a, b) * (rank >= 4 ? 1.5 : rank == 3 ? 1 : .4);
            total += weight;
            if (a.getRandom().nextDouble() * total < weight) chosen = b;
        }
        return chosen != null && reserve(a, chosen, level);
    }

    private static boolean available(Resident r, ServerLevel level) {
        return !r.getLeisureGoal().hasQueuedLeisure() && !RoadGreeting.occupied(r)
                && !r.isUsingItem() && !r.isInLava()
                && r.getLeisureGoal().availableForOuting(level);
    }

    private static boolean nearEnough(Resident a, Resident b, int rank) {
        int limit = rank >= 3 ? Config.INGAME_FRIEND_INVITE_RANGE.get()
                : Config.INGAME_ACQUAINTANCE_INVITE_RANGE.get();
        return rank >= 2 && EncounterGeometry.within(a, b, limit, 6);
    }

    /** 熟人只约无消费的公共场所；不绕过原有地点、空位和路径校验。 */
    static OutingDestination plan(ServerLevel level, Resident a, Resident b) {
        int rank = FamiliarFaces.rank(level, a, b);
        if (rank >= 3) return OutingDestination.choose(level, a, b);
        if (rank != 2) return null;
        var plaza = OutingDestination.Kind.PLAZA;
        var fire = OutingDestination.Kind.CAMPFIRE;
        boolean plazaFirst = a.getRandom().nextBoolean();
        var route = OutingDestination.plan(level, a, b, plazaFirst ? plaza : fire);
        return route == null ? OutingDestination.plan(level, a, b, plazaFirst ? fire : plaza) : route;
    }

    /** 服务端单线程：双边资格检查完毕才同时占用；没有只锁一边的中间回调。 */
    static boolean reserve(Resident a, Resident b, ServerLevel level) {
        if (!Resident.isSameTown(a, b) || a.boundTown() == null || a.boundTown() != b.boundTown()
                || !available(a, level) || !available(b, level)
                || !nearEnough(a, b, FamiliarFaces.rank(level, a, b))) return false;
        long now = level.getGameTime();
        var pair = new FriendOuting(a, b, now);
        a.getLeisureGoal().reserveOuting(pair, now + RETRY);
        b.getLeisureGoal().reserveOuting(pair, now + RETRY);
        return true;
    }

    boolean awaiting(long now) {
        return phase == Phase.JOINING && now <= joinUntil;
    }

    boolean inviter(Resident r) {
        return inviter.equals(r.getUUID());
    }

    @Override public boolean canStart(Resident r, ServerLevel level) {
        return awaiting(level.getGameTime()) && (inviter(r) || friend.equals(r.getUUID()))
                && r.getLeisureGoal().availableDuringOuting(level);
    }

    @Override public boolean start(Resident r, ServerLevel level) {
        if (!canStart(r, level)) return false;
        r.getNavigation().stop();
        return true;
    }

    @Override public boolean tick(Resident r, ServerLevel level) {
        long now = level.getGameTime();
        boolean first = inviter(r);
        if (phase == Phase.DONE || now > deadline
                || !(level.getEntity(first ? friend : inviter) instanceof Resident peer)
                || r.isUsingItem() || peer.isUsingItem()
                || r.isInLava() || peer.isInLava()
                || !r.getLeisureGoal().availableDuringOuting(level)
                || !peer.getLeisureGoal().availableDuringOuting(level)
                || !town.equals(r.getIdentity().townId()) || !Resident.isSameTown(r, peer)
                || r.boundTown() == null || r.getLeisureGoal().currentVisit() != this) return finish(r);

        if (first) inviterTick = now;
        else friendTick = now;
        if (peer.getLeisureGoal().currentVisit() != this) {
            if (first && awaiting(now) && peer.getLeisureGoal().hasQueuedLeisure()) return true;
            return finish(r);
        }
        if (phase == Phase.JOINING) {
            phase = Phase.MEETING;
            deadline = now + MEET;
            friendTick = inviterTick = now;
        }
        if (now - Math.min(friendTick, inviterTick) > 5) return finish(r);

        if (phase == Phase.TRAVELLING) {
            if (!route.stillOpen(level, r.boundTown())) return finish(r);
            if (first && walk != null) walk.sample(r, peer, route.spot().getBottomCenter());
            if (route.arrived(r)) {
                if (!first || sidestep == null || !route.arrived(peer) || !crowded(r, peer)) r.getNavigation().stop();
                r.getLookControl().setLookAt(peer, 30, 30);
                // 到达只交接活动，真正的落座、点单、对话和奖励仍由各自原入口判定。
                if (!route.arrived(peer)) LeisureIcon.WAIT.signal(r);
                if (first && route.arrived(peer)) {
                    if (crowded(r, peer)) return separate(level, r, peer, true);
                    releaseStep(r);
                    if (!route.arrive(level, r, peer)) return finish(r);
                    if (route.kind() == OutingDestination.Kind.WALK) {
                        if (walk != null && walk.completed()) participated(level, r, peer);
                        return finish(r);
                    }
                    // 双方都已接手各自的普通活动；只保留本次邀约身份，不再控制行动。
                    phase = Phase.SHARING;
                    r.getLeisureGoal().shareVisit(this);
                    peer.getLeisureGoal().shareVisit(this);
                    return true;
                }
                return true;
            }
            if (shouldWait(r, peer, route)) {
                LeisureIcon.WAIT.signal(r);
                r.getNavigation().stop();
                r.getLookControl().setLookAt(peer, 30, 30);
                return true;
            }
            if (!advance(r, route.spot())) return false;
            if (!r.getNavigation().isDone())
                (route.kind() == OutingDestination.Kind.WALK ? LeisureIcon.WALK : LeisureIcon.OUTING).signal(r);
            return true;
        }

        r.getLookControl().setLookAt(peer, 30, 30);
        if (!faceToFace(r, peer)) {
            if (phase == Phase.INVITED) return finish(r);
            if (!first) return true;
            if (crowded(r, peer) && Math.abs(r.getY() - peer.getY()) <= 1.5)
                return separate(level, r, peer, false);
            releaseStep(r);
            return advance(r, peer.blockPosition());
        }
        r.getNavigation().stop();
        if (first) releaseStep(r);
        // 静止面对面时不能只转头、身体仍朝向上一次寻路目标。
        r.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, peer.getEyePosition());
        r.setYBodyRot(r.getYRot());
        if (first && phase == Phase.MEETING && DialogEngine.isMouthFree(r, now)
                && DialogEngine.isMouthFree(peer, now)) {
            route = plan(level, r, peer);
            if (route == null || !invite(r)) return finish(r);
            phase = Phase.INVITED;
            answerAt = now + RESPONSE;
            deadline = now + ANSWER;
        } else if (!first && phase == Phase.INVITED && now >= answerAt && DialogEngine.isMouthFree(r, now)) {
            int rank = FamiliarFaces.rank(level, r, peer);
            if (rank < 2) return finish(r);
            double probability = (rank == 2 ? .22 : rank == 3 ? .45 : .55)
                    + .0035 * r.axisValue(PersonalityAxis.SOCIAL)
                    + (SocialPreferences.admiresForSelection(r.effectivePreferenceViews(), peer) ? .06 : 0);
            boolean accepts = route.stillOpen(level, r.boundTown()) && r.getRandom().nextDouble() < probability;
            if (!answer(r, accepts)) return finish(r);
            // Declining does not imply dislike. Only project an acknowledged answer, without advancing RNG.
            if (((conversation ^ r.getUUID().getLeastSignificantBits()) & 1L) == 0)
                (accepts ? com.bmf.bmfstown.entity.LifeEmote.AGREE : com.bmf.bmfstown.entity.LifeEmote.THINK).show(r);
            if (!accepts) return finish(r);
            phase = Phase.TRAVELLING;
            if (route.kind() == OutingDestination.Kind.WALK) walk = new WalkProgress(peer, r);
            deadline = now + TRAVEL;
        }
        return true;
    }

    /** 各自进入活动后再运行一轮。只认可同一刻双方都在参与，任一方中断即撤销关联。 */
    boolean observeVisit(Resident r, ServerLevel level) {
        boolean first = inviter(r);
        long now = level.getGameTime();
        if (phase != Phase.SHARING || !(level.getEntity(first ? friend : inviter) instanceof Resident peer)
                || !peer.getLeisureGoal().sharingVisit(this)
                || !r.getLeisureGoal().eligibleForVisit(level) || !peer.getLeisureGoal().eligibleForVisit(level)
                || !town.equals(r.getIdentity().townId()) || !Resident.isSameTown(r, peer)
                || now - Math.min(inviterTick, friendTick) > 5 || !route.stillOpen(level, r.boundTown())) return false;
        boolean active = participating(r, level);
        if (first) {
            inviterActiveTicks = active ? inviterActiveTicks + 1 : 0;
            inviterTick = now;
        } else {
            friendActiveTicks = active ? friendActiveTicks + 1 : 0;
            friendTick = now;
        }
        if (inviterActiveTicks >= 2 && friendActiveTicks >= 2 && inviterTick == friendTick && participating(peer, level)) {
            participated(level, first ? r : peer, first ? peer : r);
            return false;
        }
        return true;
    }

    private boolean participating(Resident r, ServerLevel level) {
        var visit = r.getLeisureGoal().currentVisit();
        return switch (route.kind()) {
            case PLAZA -> !r.isPassenger() && visit instanceof PlazaGatherActivity plaza
                    && plaza.attending(r, level, route.zone());
            case TAVERN -> visit instanceof TavernVisitActivity tavern && tavern.enjoyingVisit(r, level, route.zone());
            case CAMPFIRE -> visit instanceof CampfireRestActivity fire && fire.stillSeated(r, level, route.anchor());
            case LIBRARY -> !r.isPassenger() && visit instanceof LibraryReadActivity books && books.readingAt(r, route.anchor());
            case WALK -> false; // 散步由同行行程结束判定，不移交场地活动。
        };
    }

    @Occurrence(value = "social.outing.participated", resumes = "social.outing.answer", topic = "social.outing")
    private void participated(ServerLevel level, Resident a, Resident b) {
        phase = Phase.DONE;
        // 无论是熟人还是朋友，参与本身不加交友分。共同活动日仍只按好友规则计。
        if (Friendships.get(level).areFriends(a.getUUID(), b.getUUID())) {
            Friendships.get(level).recordOutingDay(level, a, b, TownCalendar.absoluteDay(level));
        }
    }

    /** 仿照普通散步的水平一格要求，只累计在同行距离内向终点走的进度，不认瞬移。 */
    private static final class WalkProgress {
        private Vec3 lastA, lastB;
        private double progressA, progressB;
        private boolean interrupted;

        WalkProgress(Resident a, Resident b) {
            lastA = a.position();
            lastB = b.position();
        }

        void sample(Resident a, Resident b, Vec3 target) {
            if (interrupted) return;
            Vec3 nextA = a.position(), nextB = b.position();
            if (distance(lastA, nextA) > 1 || distance(lastB, nextB) > 1) {
                interrupted = true;
                return;
            }
            if (a.distanceToSqr(b) <= WAIT_DISTANCE * WAIT_DISTANCE) {
                progressA += distance(lastA, target) - distance(nextA, target);
                progressB += distance(lastB, target) - distance(nextB, target);
            }
            lastA = nextA;
            lastB = nextB;
        }

        private static double distance(Vec3 position, Vec3 target) {
            return Math.hypot(position.x - target.x, position.z - target.z);
        }

        boolean completed() {
            return !interrupted && progressA >= 1 && progressB >= 1;
        }
    }

    private static boolean crowded(Resident a, Resident b) {
        return a.position().subtract(b.position()).horizontalDistanceSqr() < GAP * GAP;
    }

    /** 邀请和到达共用一个临时落脚点；只让发起者让开，另一人停留，仍受原超时限制。 */
    private boolean separate(ServerLevel level, Resident a, Resident b, boolean atVenue) {
        if (sidestep == null) {
            a.getNavigation().stop();
            // 靠近时先挑离自己近但不穿过对方的格。到达后只能在原会合范围内挪动。
            var origin = atVenue ? route.spot() : b.blockPosition();
            var options = new java.util.ArrayList<BlockPos>();
            int radius = atVenue ? 1 : 2;
            for (int x = -radius; x <= radius; x++) for (int z = -radius; z <= radius; z++) {
                var p = origin.offset(x, 0, z);
                var center = p.getBottomCenter();
                double gap = center.subtract(b.position()).horizontalDistanceSqr();
                if (gap < (atVenue ? 1 : 1.4 * 1.4) || center.distanceToSqr(b.position()) > 9
                        || !a.boundTown().containsEntity(p) || p.equals(a.blockPosition())) continue;
                if (atVenue && (route.kind() == OutingDestination.Kind.PLAZA
                        || route.kind() == OutingDestination.Kind.TAVERN) && !route.zone().contains(p)) continue;
                if (atVenue && route.kind() == OutingDestination.Kind.LIBRARY
                        && !p.closerThan(route.anchor(), 2.5)) continue;
                if (LeisurePositions.available(level, a, p)) options.add(p);
            }
            options.sort(java.util.Comparator.comparingDouble(p -> a.distanceToSqr(p.getBottomCenter())));
            int checks = 0;
            for (var p : options) {
                if (++checks > 6) break;
                if (NavOps.canReachStandingSpot(level, a, p, 0) && LeisurePositions.hold(level, a, p)) {
                    sidestep = p;
                    break;
                }
            }
        }
        if (sidestep == null || !LeisurePositions.hold(level, a, sidestep)) return finish(a);
        // 坐标 moveTo 默认允许在邻格停止，挪一步时会原地烧尽重试；实际路径必须精确到脚格。
        if (NavOps.approachWithRange(a, sidestep, Speeds.normal(), false, 12) == NavOps.Nav.STUCK) return finish(a);
        return true;
    }

    private void releaseStep(Resident r) {
        if (sidestep == null || !inviter(r)) return;
        if (r.level() instanceof ServerLevel level) LeisurePositions.release(level, r, sidestep);
        sidestep = null;
    }

    static boolean faceToFace(Resident a, Resident b) {
        return !crowded(a, b) && EncounterGeometry.within(a, b, 3, 1.5)
                && EncounterGeometry.mutualSight(a, b);
    }

    static boolean shouldWait(Resident r, Resident peer, OutingDestination route) {
        var spot = route.spot().getBottomCenter();
        return r.distanceToSqr(peer) > WAIT_DISTANCE * WAIT_DISTANCE && r.distanceToSqr(spot) < peer.distanceToSqr(spot);
    }

    private boolean advance(Resident r, net.minecraft.core.BlockPos target) {
        if (!r.level().hasChunkAt(target)) return finish(r);
        if (NavOps.approachWithRange(r, target, Speeds.normal(), false, 0) == NavOps.Nav.STUCK) return finish(r);
        return true;
    }

    @Occurrence(value = "social.outing.invite", topic = "social.outing")
    private boolean invite(Resident speaker) {
        conversation = DialogEngine.newConversationId();
        return DialogEngine.sayDirect(speaker, Component.translatable(route.line()), conversation);
    }

    @Occurrence(value = "social.outing.answer", resumes = "social.outing.invite", topic = "social.outing")
    private boolean answer(Resident speaker, boolean accepts) {
        String line = accepts ? "dialog.bmfstown.outing.accept" : "dialog.bmfstown.outing.decline";
        return DialogEngine.sayDirect(speaker, Component.translatable(line), conversation);
    }

    void cancel() {
        phase = Phase.DONE;
    }

    private boolean finish(Resident r) {
        releaseStep(r);
        cancel();
        r.getNavigation().stop();
        return false;
    }

    @Override public void abort(Resident r, ServerLevel level) {
        finish(r);
    }
}
