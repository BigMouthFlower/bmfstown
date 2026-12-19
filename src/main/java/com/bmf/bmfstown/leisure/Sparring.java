package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.entity.StandingClaims;
import com.bmf.bmfstown.entity.profile.WeatherPref;
import com.bmf.bmfstown.town.TownWandMode;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.ToIntFunction;
import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.entity.NavOps;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.domain.Events;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.server.level.ServerLevel;

import java.util.UUID;

/** 一场比武由发起者推进，被邀者保留自己的广场活动。 */
final class Sparring {
    private static final double NEUTRAL_WILLINGNESS = .75;
    private static final WeakHashMap<ServerLevel, SceneBeat> SCENE_BEATS = new WeakHashMap<>();

    record Pair<T>(T challenger, T opponent) {}
    private record Scene(UUID town, UUID plaza) {}

    /** Deduplicate even if the chosen plaza host changes during this tick. No durable or world-wide cooldown. */
    static final class SceneBeat {
        private long tick = Long.MIN_VALUE;
        private final Set<Scene> attempted = new HashSet<>();

        boolean claim(long now, UUID town, UUID plaza) {
            if (now != tick) {
                tick = now;
                attempted.clear();
            }
            return attempted.add(new Scene(town, plaza));
        }
    }

    static boolean claimScene(ServerLevel level, UUID town, UUID plaza) {
        return SCENE_BEATS.computeIfAbsent(level, l -> new SceneBeat()).claim(level.getGameTime(), town, plaza);
    }

    private static int clampAxis(int axis) {
        return Math.clamp(axis, 0, 100);
    }

    static double challengeWeight(int axis) {
        return .50 + .01 * clampAxis(axis);
    }

    static double willingness(int axis) {
        return .50 + .005 * clampAxis(axis);
    }

    static double opportunity(int challenger, int opponent, int oneIn) {
        return Math.min(1, willingness(challenger) * willingness(opponent)
                / (NEUTRAL_WILLINGNESS * NEUTRAL_WILLINGNESS * Math.max(1, oneIn)));
    }

    /** One ordered pair, one combined roll. A failed offer never retries with any other person. */
    static <T> Pair<T> choosePair(List<T> candidates, ToIntFunction<T> axis, int oneIn, RandomSource random) {
        int size = candidates.size();
        if (size < 2) return null;
        int[] values = new int[size];
        double total = 0;
        for (int i = 0; i < size; i++) {
            values[i] = axis.applyAsInt(candidates.get(i));
            total += challengeWeight(values[i]);
        }
        double pick = random.nextDouble() * total;
        int first = 0;
        while (first < size - 1 && (pick -= challengeWeight(values[first])) >= 0) first++;
        int second = random.nextInt(size - 1);
        if (second >= first) second++;
        return random.nextDouble() < opportunity(values[first], values[second], oneIn)
                ? new Pair<>(candidates.get(first), candidates.get(second)) : null;
    }

    private final UUID initiator;
    private final UUID opponent;
    private enum Phase { GATHER, POSITION, PREPARE, EXCHANGE, RESULT, DONE }
    private static final int APPROACH = 300, QUEUE = 200, EXCHANGE = 20, RESULT = 40;
    private final UUID boutId = UUID.randomUUID();
    private Phase phase = Phase.POSITION;
    private int prepTicks;
    private boolean announced;
    private boolean settled;
    private long lastStep = Long.MIN_VALUE;
    private long moveUntil = Long.MIN_VALUE;
    private long waitSince = Long.MIN_VALUE;
    private long startedAt = Long.MIN_VALUE;
    private WeakReference<ServerLevel> world;
    private UUID town;
    private BlockPos sidestep;
    private BlockPos otherFoot;
    private SparringAudience audience;
    private boolean test;
    private long gatherDeadline = Long.MIN_VALUE;

    Sparring(UUID initiator, UUID opponent) {
        this.initiator = initiator;
        this.opponent = opponent;
    }

    static Sparring afterArrival(Resident first, Resident second, long gatherUntil) {
        var bout = new Sparring(first.getUUID(), second.getUUID());
        bout.test = true;
        bout.phase = Phase.GATHER;
        bout.gatherDeadline = gatherUntil;
        return bout;
    }

    boolean isTest() {
        return this.test;
    }

    static boolean eligible(Resident resident, long day) {
        return resident.isAlive() && resident.getHealth() > resident.getMaxHealth() * 0.5F
                && resident.getStatus().lastSparDay() != day
                && resident.getTarget() == null;
    }

    boolean tick(Resident resident, ServerLevel level, TownZone zone, long day) {
        if (phase == Phase.DONE) return false;
        long now = level.getGameTime();
        boolean leads = initiator.equals(resident.getUUID());
        if ((!leads && !opponent.equals(resident.getUUID())) || initiator.equals(opponent)
                || !(level.getEntity(leads ? opponent : initiator) instanceof Resident other)
                || !Resident.isSameTown(resident, other)
                || !other.getLeisureGoal().hasSparReservation(this, now)
                || !resident.getLeisureGoal().hasSparReservation(this, now)) return stop(resident, "预约失效");
        if (phase == Phase.GATHER) {
            if (now > gatherDeadline) return stop(resident, "等候会合超时");
            if (!leads || !other.getLeisureGoal().gatheringIn(zone)) return true;
            phase = Phase.POSITION;
        }
        if (!leads) {
            // 发起者被卸载或长时间没有推进时，被邀者不能一直占着广场。
            return lastStep == Long.MIN_VALUE || now - lastStep <= 2 || stop(resident, "发起者未到场");
        }
        if (lastStep == now) return true;
        if (lastStep != Long.MIN_VALUE && now != lastStep + 1) return stop(resident, "切磋中断");
        lastStep = now;
        if (phase == Phase.RESULT) {
            if (now - startedAt >= prepTicks + EXCHANGE + RESULT) return stop(resident, "散场");
            return true;
        }
        if (!ready(level, zone, day, resident) || !ready(level, zone, day, other)) {
            return stop(resident, "失去比武资格或场地无效");
        }
        if (world == null) {
            world = new WeakReference<>(level);
            town = resident.getIdentity().townId();
            moveUntil = now + APPROACH;
        }
        if (world.get() != level || !town.equals(resident.getIdentity().townId()))
            return stop(resident, "不在原城镇");
        other.getNavigation().stop();
        if (!inPosition(resident, other)) {
            if (phase != Phase.POSITION || now > moveUntil) return stop(resident, "站位或视线已失效");
            return approach(level, zone, resident, other);
        }
        resident.getNavigation().stop();
        if (phase == Phase.POSITION) {
            BlockPos left = feet(resident), right = feet(other);
            if (sidestep != null && !sidestep.equals(left)) LeisurePositions.release(level, resident, sidestep);
            if (otherFoot != null && !otherFoot.equals(right)) LeisurePositions.release(level, other, otherFoot);
            sidestep = left;
            otherFoot = right;
        }
        if (!feet(resident).equals(sidestep) || !feet(other).equals(otherFoot)
                || !LeisurePositions.publicFloor(level, sidestep) || !LeisurePositions.publicFloor(level, otherFoot)
                || !StandingClaims.holdLeisure(level, resident, sidestep)
                || !StandingClaims.holdLeisure(level, other, otherFoot)) return stop(resident, "脚格被占用");
        face(resident, other);
        face(other, resident);
        if (phase == Phase.POSITION && !prepare(level, zone, resident, other, now)) {
            if (now - waitSince >= QUEUE) return stop(resident, "同镇其他场次预告中");
            return true;
        }
        int age = (int) (now - startedAt);
        if (audience != null) audience.tick(level, resident, other, age >= prepTicks);
        if (age < prepTicks) {
            if (announced) SparringCues.tick(level, town, boutId, age, prepTicks);
            LeisureIcon.PREPARE.signal(resident);
            LeisureIcon.PREPARE.signal(other);
        } else if (age < prepTicks + EXCHANGE) {
            if (phase == Phase.PREPARE) {
                phase = Phase.EXCHANGE;
                if (announced) SparringCues.begin(level, town, boutId);
                resident.swing(InteractionHand.MAIN_HAND, true);
                traceTest(resident, "正式交手");
            }
            if (age == prepTicks + EXCHANGE / 2) other.swing(InteractionHand.MAIN_HAND, true);
            LeisureIcon.SPAR.signal(resident);
            LeisureIcon.SPAR.signal(other);
        } else {
            // 双方完整走完准备和交手，先封口再结算；不以预告、举手或挥手作为成功依据。
            phase = Phase.RESULT;
            boolean firstWins = level.random.nextBoolean();
            settled = perform(resident, other, level, day, firstWins);
            if (!settled) return stop(resident, "结算条件已失效");
            if (audience != null) audience.finish(level, resident, other, firstWins ? resident : other);
            audience = null;
            traceTest(resident, "比武已结算");
        }
        return true;
    }

    private static BlockPos feet(Resident r) {
        return BlockPos.containing(r.getX(), r.getY() + .125, r.getZ());
    }

    static boolean ready(ServerLevel level, TownZone zone, long day, Resident r) {
        var home = r.boundTown();
        var foot = feet(r);
        return eligible(r, day) && r.level() == level && !r.isRemoved() && !r.isSleeping() && !r.isPassenger()
                && !r.isUnderThreat() && !r.isOnFire() && !r.isInLava() && !r.isUsingItem() && r.hurtTime == 0
                && !r.getIdentity().isForeignVisitor() && home != null && home.zones(TownWandMode.PLAZA).contains(zone)
                && TownCalendar.absoluteDay(level) == day && WeatherPref.current(level) == WeatherPref.CLEAR
                && r.getLeisureGoal().gatheringIn(zone) && PlazaGatherActivity.containsResident(zone, r)
                && level.hasChunkAt(foot) && !NavOps.hazardousColumn(level, foot);
    }

    static boolean inPosition(Resident a, Resident b) {
        return !feet(a).equals(feet(b)) && a.distanceToSqr(b) <= 4
                && a.position().subtract(b.position()).horizontalDistanceSqr() >= .95 * .95
                && Math.abs(a.getY() - b.getY()) <= .55 && grounded(a) && grounded(b)
                && a.hasLineOfSight(b) && b.hasLineOfSight(a);
    }

    private static boolean grounded(Resident r) {
        var box = r.getBoundingBox().deflate(.03, 0, .03);
        return r.level().getBlockCollisions(r, box.move(0, -.13, 0)).iterator().hasNext()
                && !r.level().getBlockCollisions(r, box).iterator().hasNext();
    }

    private static void face(Resident self, Resident peer) {
        self.lookAt(EntityAnchorArgument.Anchor.EYES, peer.getEyePosition());
        self.setYBodyRot(self.getYRot());
        self.getLookControl().setLookAt(peer, 35, 30);
    }

    /** 只移动发起者，最多八条候选路径；路径终点为脚格本身而不是相邻一格。 */
    private boolean approach(ServerLevel level, TownZone zone, Resident a, Resident b) {
        if (sidestep == null) {
            var options = new ArrayList<BlockPos>();
            var origin = feet(b);
            for (int x = -2; x <= 2; ++x) for (int z = -2; z <= 2; ++z) {
                var pos = origin.offset(x, 0, z);
                double distance = pos.getBottomCenter().distanceToSqr(b.position());
                if (distance < 1 || distance > 4 || !zone.contains(pos) || pos.equals(origin)
                        || !LeisurePositions.publicAvailable(level, a, pos)) continue;
                var sight = new ClipContext(pos.getBottomCenter().add(0, a.getEyeHeight(), 0), b.getEyePosition(),
                        ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, a);
                if (level.clip(sight).getType() == HitResult.Type.MISS) options.add(pos);
            }
            options.sort(Comparator.comparingDouble(p -> a.distanceToSqr(p.getBottomCenter())
                    + 4 * Math.abs(1.5 - p.getBottomCenter().distanceTo(b.position()))));
            a.getNavigation().stop();
            int attempts = 0;
            for (var p : options) {
                if (++attempts > 8) break;
                if (NavOps.canReachStandingSpot(level, a, p, 0) && LeisurePositions.holdPublic(level, a, p)) {
                    sidestep = p;
                    break;
                }
            }
        }
        if (sidestep == null || !LeisurePositions.holdPublic(level, a, sidestep)
                || NavOps.approachWithRange(a, sidestep, Speeds.normal(), false, 24) == NavOps.Nav.STUCK)
            return stop(a, "没有相互可见的安全站位");
        return true;
    }

    @Occurrence(value = "leisure.spar.prepare", topic = "leisure.spar")
    private boolean prepare(ServerLevel level, TownZone zone, Resident a, Resident b, long now) {
        prepTicks = Config.SPARRING_PREP_ENABLED.get() ? Config.SPARRING_PREP_SECONDS.get() * 20 : 0;
        if (prepTicks > 0) {
            if (waitSince == Long.MIN_VALUE) waitSince = now;
            if ((now - waitSince) % 10 != 0 || !SparringCues.start(level, town, boutId,
                    a.position().lerp(b.position(), 0.5), prepTicks)) return false;
            announced = true;
        }
        phase = Phase.PREPARE;
        startedAt = now;
        audience = SparringAudience.begin(level, a, b, zone);
        traceTest(a, "双方就位");
        return true;
    }

    private boolean stop(Resident resident, String reason) {
        traceTest(resident, reason);
        cancel();
        resident.getNavigation().stop();
        return false;
    }

    private void traceTest(Resident resident, String phase) {
        if (this.test) {
            BmfTown.LOGGER.info("[比武测试] {} {}，位置 {}", resident.getName().getString(), phase, resident.position());
        }
    }

    @Occurrence(value = "leisure.spar", resumes = "leisure.spar.prepare", topic = "leisure.spar")
    static boolean perform(Resident first, Resident second, ServerLevel level, long day, boolean firstWins) {
        if (first == second || first.level() != level || second.level() != level
                || !eligible(first, day) || !eligible(second, day)) return false;
        Resident winner = firstWins ? first : second;
        Resident loser = firstWins ? second : first;
        winner.getStatus().markSpar(day);
        PreferenceActivities.observed(winner, PreferenceActivities.SPARRING);
        PreferenceActivities.observed(loser, PreferenceActivities.SPARRING);
        loser.getStatus().markSpar(day);
        LifeStories.witnessed(level, winner, LifeStories.Kind.SPAR);
        LifeStories.witnessed(level, loser, LifeStories.Kind.SPAR);
        Events.happenWith(winner, level, EventType.SPAR_WON, null,
                new Events.Args(null, loser.getName().getString(), null, null, loser.getUUID().toString(), null,
                        java.util.List.of(loser.getDisplayName()), loser.getUUID()));
        Events.happenWith(loser, level, EventType.SPAR_LOST, null,
                new Events.Args(null, winner.getName().getString(), null, null, winner.getUUID().toString()).withPerson(winner.getUUID()));
        Friendships.get(level).jointActivity(level, first, second, day, Friendships.JointActivity.SPARRING);
        com.bmf.bmfstown.town.GuideProgress.get(level).discoverWitnesses(level, "sparring", first, second);
        return true;
    }

    void cancel() {
        if (phase == Phase.DONE) return;
        phase = Phase.DONE;
        if (audience != null) audience.cancel();
        audience = null;
        ServerLevel level = world == null ? null : world.get();
        if (level == null) return;
        if (announced) SparringCues.cancel(level, town, boutId);
        if (sidestep != null && level.getEntity(initiator) instanceof Resident a) LeisurePositions.release(level, a, sidestep);
        if (otherFoot != null && level.getEntity(opponent) instanceof Resident b) LeisurePositions.release(level, b, otherFoot);
    }

    boolean isDone() {
        return phase == Phase.DONE;
    }

    boolean isSettled() {
        return this.settled;
    }
}
