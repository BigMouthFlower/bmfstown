package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.entity.NavOps;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.entity.profile.WeatherPref;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Set;

/** 闲暇到广场，轮流用已有气泡谈起各自遇过的日常小事。 */
final class PlazaGatherActivity implements LeisureActivity {
    private static final int VISIT_TICKS = 1800;
    private static final double MEETING_REACH = 1.5;
    private static final double STAND_DRIFT = 1.35;
    private static final double PARTNER_REACH = 8.0;
    private static final int NEARBY_PLAZA_REACH = 16;
    private static final int OPEN_GATHERING_LIMIT = 6;
    private static final int MIN_TIME_TO_JOIN = 360;
    private final LeisureConversation conversation = new LeisureConversation(Friendships.Venue.PLAZA);
    private final TownZone requestedZone;
    private TownZone zone;
    private BlockPos spot;
    private int walkTicks;
    private long renewStandAt;
    private int walkLimit = 300;
    private boolean gathered;
    private boolean joiningExisting;
    private long leaveAt;
    private long visitDay;
    private Sparring sparring;
    private SparringAudience.Watch spectator;
    PlazaGatherActivity() {
        this(null);
    }

    PlazaGatherActivity(TownZone requestedZone) {
        this.requestedZone = requestedZone;
    }

    private static com.bmf.bmfstown.town.Town publicTown(Resident r,ServerLevel l){
        return r.getIdentity().isForeignVisitor()?com.bmf.bmfstown.town.GuestStay.leisureHost(l,r):r.boundTown();
    }

    private static boolean clearWeather(ServerLevel level) {
        return WeatherPref.current(level) == WeatherPref.CLEAR;
    }

    static boolean mayVisit(long lastDay, long today, boolean clear) {
        return clear && lastDay != today;
    }

    @Override
    public boolean canStart(Resident resident, ServerLevel level) {
        var town = publicTown(resident,level);
        this.visitDay = TownCalendar.absoluteDay(level);
        if (town == null || !resident.getMainHandItem().isEmpty()
                || !mayVisit(resident.getStatus().lastPlazaDay(), this.visitDay, clearWeather(level))) {
            return false;
        }
        var plazas = town.zones(TownWandMode.PLAZA);
        this.zone = this.requestedZone != null
                ? (plazas.contains(this.requestedZone) ? this.requestedZone : null)
                : plazas.stream().min(Comparator.comparingDouble(candidate -> center(candidate).distSqr(resident.blockPosition())))
                        .orElse(null);
        return this.zone != null;
    }

    @Override
    public boolean start(Resident resident, ServerLevel level) {
        if (this.spot != null) {
            traceTest(resident, "开始前往广场");
            if (LeisurePositions.holdPublic(level, resident, this.spot)) return true;
            this.spot = null;
            if (this.sparring != null && this.sparring.isTest()) {
                return prepareSparApproach(resident, level) && LeisurePositions.holdPublic(level, resident, this.spot);
            }
        }
        BlockPos center = center(this.zone);
        var random = resident.getRandom();
        BlockPos around = center.offset(random.nextInt(5) - 2, 0, random.nextInt(5) - 2);
        this.spot = NavOps.findStandable(level, around, 6, this.zone.min().getY(), this.zone.max().getY(),
                null, pos -> this.zone.contains(pos) && LeisurePositions.publicAvailable(level, resident, pos));
        return LeisurePositions.holdPublic(level, resident, this.spot);
    }

    /** 只是本人本次空闲决策的可选去处，不替旁人排程、不改工作/睡眠窗口。 */
    static PlazaGatherActivity joinNearby(Resident resident, ServerLevel level, long day) {
        if (resident.boundTown() == null || !resident.getMainHandItem().isEmpty()
                || !mayVisit(resident.getStatus().lastPlazaDay(), day, clearWeather(level))) return null;
        var nearby = level.getEntitiesOfClass(Resident.class,
                resident.getBoundingBox().inflate(NEARBY_PLAZA_REACH, 4.0, NEARBY_PLAZA_REACH),
                other -> other != resident && other.isAlive() && Resident.isSameTown(resident, other)
                        && !other.getIdentity().isForeignVisitor()
                        && other.distanceToSqr(resident) <= NEARBY_PLAZA_REACH * NEARBY_PLAZA_REACH);
        var bonds = Friendships.get(level);
        var candidates = new LinkedHashMap<TownZone, Boolean>();
        var anchors = new LinkedHashMap<TownZone, Resident>();
        for (var other : nearby) {
            var open = other.getLeisureGoal().openPlaza(level.getGameTime());
            if (open == null || !containsResident(open, other)) continue;
            var bond = bonds.bond(resident.getUUID(), other.getUUID());
            boolean friend = bond != null && bond.stage().ordinal() >= Friendships.Stage.FRIEND.ordinal();
            Boolean earlierFriend = candidates.get(open);
            Resident earlier = anchors.get(open);
            if (earlier == null || (friend && !earlierFriend)
                    || (friend == earlierFriend && other.distanceToSqr(resident) < earlier.distanceToSqr(resident))) {
                anchors.put(open, other);
                candidates.put(open, friend);
            }
        }
        var ordered = new ArrayList<>(candidates.entrySet());
        ordered.sort(Comparator.<Map.Entry<TownZone, Boolean>, Boolean>comparing(Map.Entry::getValue).reversed()
                .thenComparingDouble(entry -> center(entry.getKey()).distSqr(resident.blockPosition())));
        int remainingPaths = 6;
        for (var candidate : ordered) {
            if (level.random.nextDouble() >= (candidate.getValue() ? 0.50 : 0.25)) continue;
            var activity = new PlazaGatherActivity(candidate.getKey());
            if (!activity.canStart(resident, level)) continue;
            var anchor = anchors.get(candidate.getKey()).blockPosition();
            // 只优先加入仍有空间且能到达的广场；失败退回普通休闲抽取。
            if (activity.participants(resident, level).size() >= OPEN_GATHERING_LIMIT) continue;
            int lowY = Math.max(activity.zone.min().getY(), anchor.getY() - 1);
            int highY = Math.min(activity.zone.max().getY(), anchor.getY() + 1);
            Set<BlockPos> tried = new HashSet<>();
            while (remainingPaths > 0) {
                BlockPos stand = NavOps.findStandable(level, anchor, 6, lowY, highY, null,
                        pos -> activity.zone.contains(pos) && !tried.contains(pos)
                                && LeisurePositions.publicAvailable(level, resident, pos));
                if (stand == null) break;
                remainingPaths--;
                if (NavOps.canReachStandingSpot(level, resident, stand, pathRange(resident, stand))) {
                    activity.spot = stand;
                    break;
                }
                tried.add(stand);
            }
            if (activity.spot != null) {
                activity.joiningExisting = true;
                return activity;
            }
        }
        return null;
    }

    TownZone openPlaza(long tick) {
        return this.gathered && spectator == null && !this.isSparring() && this.leaveAt - tick >= MIN_TIME_TO_JOIN ? this.zone : null;
    }

    boolean prepareSparApproach(Resident resident, ServerLevel level) {
        if (!canStart(resident, level)) {
            return false;
        }
        BlockPos center = center(this.zone);
        this.spot = NavOps.findStandable(level, center, 8, this.zone.min().getY(), this.zone.max().getY(), null,
                pos -> this.zone.contains(pos) && LeisurePositions.publicAvailable(level, resident, pos)
                        && NavOps.canReachStandingSpot(level, resident, pos, pathRange(resident, pos)));
        if (this.spot == null) {
            return false;
        }
        this.walkLimit = 300 + Mth.ceil(Math.sqrt(resident.blockPosition().distSqr(this.spot))) * 8;
        return true;
    }

    int walkLimit() {
        return this.walkLimit;
    }

    private static int pathRange(Resident resident, BlockPos target) {
        int needed = Mth.ceil(Math.sqrt(resident.blockPosition().distSqr(target))) + 10;
        return needed > resident.getAttributeValue(Attributes.FOLLOW_RANGE) ? needed : 0;
    }

    static boolean containsResident(TownZone zone, Resident resident) {
        return zone.contains(resident.blockPosition())
                || zone.contains(BlockPos.containing(resident.getX(), resident.getY() + 0.125, resident.getZ()));
    }

    static boolean arrivedAtGathering(Resident resident, ServerLevel level, TownZone zone, BlockPos spot) {
        double squared = resident.distanceToSqr(spot.getBottomCenter());
        return LeisurePositions.publicFloor(level, spot) && containsResident(zone, resident)
                && Math.abs(resident.getY() - spot.getY()) <= 0.25
                && squared <= MEETING_REACH * MEETING_REACH
                && (squared <= 0.85 * 0.85 || level.clip(new ClipContext(resident.position().add(0, .4, 0),
                        spot.getBottomCenter().add(0, .4, 0), ClipContext.Block.COLLIDER,
                        ClipContext.Fluid.NONE, resident)).getType() == HitResult.Type.MISS);
    }

    static BlockPos center(TownZone zone) {
        BlockPos min = zone.min();
        BlockPos max = zone.max();
        return min.offset((max.getX() - min.getX()) / 2, (max.getY() - min.getY()) / 2,
                (max.getZ() - min.getZ()) / 2);
    }

    @Override
    public boolean tick(Resident resident, ServerLevel level) {
        var town = publicTown(resident,level);
        if (town == null || !clearWeather(level) || TownCalendar.absoluteDay(level) != this.visitDay
                || !town.zones(TownWandMode.PLAZA).contains(this.zone)) {
            traceTest(resident, "广场活动条件变动，取消");
            abort(resident, level);
            return false;
        }
        long now = level.getGameTime();
        if (spectator != null) {
            if (now >= leaveAt) {
                abort(resident, level);
                return false;
            }
            if (spectator.tick(resident, level)) return true;
            spectator = null;
            renewStandAt = 0;
        }
        if ((!this.gathered || this.sparring == null) && now >= this.renewStandAt) {
            this.renewStandAt = now + 12;
            if (!LeisurePositions.holdPublic(level, resident, this.spot)) {
                BlockPos former = this.spot;
                this.spot = NavOps.findStandable(level, former, 3, this.zone.min().getY(), this.zone.max().getY(),
                        former, pos -> this.zone.contains(pos) && LeisurePositions.publicAvailable(level, resident, pos));
                LeisurePositions.release(level, resident, former);
                if (!LeisurePositions.holdPublic(level, resident, this.spot)) {
                    abort(resident, level);
                    return false;
                }
            }
        }
        if (!this.gathered) {
            boolean sparTest = this.sparring != null && this.sparring.isTest();
            boolean arrived = arrivedAtGathering(resident, level, this.zone, this.spot)
                    && (sparTest || LeisurePositions.arrived(resident, this.spot));
            int range = sparTest ? pathRange(resident, this.spot) : 0;
            NavOps.Nav nav = NavOps.approachWithRange(resident, this.spot, Speeds.normal(), arrived, range);
            if (++this.walkTicks > this.walkLimit || nav == NavOps.Nav.STUCK) {
                traceTest(resident, nav == NavOps.Nav.STUCK ? "前往广场寻路卡住" : "前往广场超时");
                abort(resident, level);
                return false;
            }
            if (nav == NavOps.Nav.ARRIVED) {
                if (this.joiningExisting) {
                    var group = participants(resident, level);
                    if (group.size() >= OPEN_GATHERING_LIMIT || group.stream().noneMatch(
                            other -> this.zone.equals(other.getLeisureGoal().openPlaza(level.getGameTime()))
                                    && resident.distanceToSqr(other) <= PARTNER_REACH * PARTNER_REACH)) {
                        abort(resident, level);
                        return false;
                    }
                }
                this.gathered = true;
                PreferenceActivities.observed(resident, PreferenceActivities.GATHERING);
                this.leaveAt = level.getGameTime() + VISIT_TICKS;
                resident.getNavigation().stop();
                resident.getStatus().markPlazaVisit(this.visitDay);
                traceTest(resident, "已到广场，等待会合");
            }
            return true;
        }

        if (this.sparring != null) {
            if (this.sparring.tick(resident, level, this.zone, this.visitDay)) {
                return true;
            }
            if (this.sparring.isSettled()) {
                traceTest(resident, "比武收尾完成，结束本次广场活动");
                abort(resident, level);
                return false;
            }
            this.sparring = null;
        }
        if (level.getGameTime() >= this.leaveAt) {
            conversation.interrupt("VISIT_ENDED");
            abort(resident, level);
            return false;
        }
        if (this.sparring == null && !atSpeakingSpot(resident)) {
            this.conversation.interrupt("MOVING");
            if (NavOps.approachWithRange(resident, this.spot, Speeds.normal(),
                    LeisurePositions.arrived(resident, this.spot), 0) == NavOps.Nav.STUCK) {
                abort(resident, level);
                return false;
            }
            return true;
        }
        if (containsResident(zone, resident)) LeisureIcon.PLAZA.signal(resident);
        conversation.maintainFocus(level.getGameTime());
        if (conversation.due(level.getGameTime())) {
            converse(resident, level);
        }
        return true;
    }

    boolean mayWatch(Resident resident, ServerLevel level, TownZone plaza) {
        // A gathered resident can have moved off the original gathering tile; participation
        // and being inside this plaza are required, not ownership of that old location.
        return gatheringIn(plaza, level.getGameTime()) && !isSparring()
                && !conversation.awaitingReply() && containsResident(plaza, resident);
    }

    void observe(Resident resident, ServerLevel level, SparringAudience.Watch watch) {
        conversation.interrupt();
        spectator = watch;
        if (!spot.equals(watch.position())) LeisurePositions.release(level, resident, spot);
        resident.getNavigation().stop();
    }

    int knownConversationTicksLeft(long now) {
        return !gathered || leaveAt <= 0 ? -1 : (int) Math.clamp(leaveAt - now, 0L, Integer.MAX_VALUE);
    }

    boolean watching(SparringAudience.Watch watch, long now) {
        return spectator == watch && gathered && leaveAt > now;
    }

    private void converse(Resident resident, ServerLevel level) {
        List<Resident> gathering = conversationParticipants(resident, level);
        if (PlaceConversationHosts.choose(level, gathering, zone.id(), other -> chatVisit(other, level.getGameTime())) != resident) {
            this.conversation.interrupt("HOST_OR_ROSTER");
            return;
        }
        if (!PlaceConversationHosts.claim(level, zone.id())) return;
        if (!conversation.awaitingReply() && level.getGameTime() % Config.PLAZA_TALK_INTERVAL.get() == 0
                && Sparring.claimScene(level, resident.getIdentity().townId(), zone.id())
                && trySpar(level, gathering)) {
            this.conversation.interrupt();
            return;
        }
        talk(level, gathering, level.random::nextDouble);
    }

    List<Resident> conversationParticipants(Resident resident, ServerLevel level) {
        List<Resident> gathering = participants(resident, level);
        // 赶回本人站位的人不是这一拍的参与者（也不会进入 converse 自己主持）。
        gathering.removeIf(other -> !other.getIdentity().isForeignVisitor() && chatVisit(other, level.getGameTime()) == null);
        return gathering;
    }

    private boolean atSpeakingSpot(Resident resident) {
        return spot != null && resident.distanceToSqr(spot.getBottomCenter()) <= STAND_DRIFT * STAND_DRIFT;
    }

    private static LeisureConversation chatVisit(Resident resident, long tick) {
        if (resident.getIdentity().isForeignVisitor()
                || !(resident.getLeisureGoal().currentVisit() instanceof PlazaGatherActivity visit)
                || !visit.gatheringIn(visit.zone, tick) || visit.isSparring() || !visit.atSpeakingSpot(resident)) return null;
        return visit.conversation;
    }

    private List<Resident> participants(Resident resident, ServerLevel level) {
        return level.getEntitiesOfClass(Resident.class, AABB.encapsulatingFullBlocks(this.zone.min(), this.zone.max()),
                // isSameTown 有意排除自身；参与者集合则必须包含本轮主持人。
                other -> other.isAlive() && containsResident(this.zone, other)
                        && (other.getIdentity().isForeignVisitor()
                            ? !other.isSleeping() && !other.isPassenger() && other.getTarget() == null
                                && Friendships.compatible(resident, other)
                            : (other == resident || Resident.isSameTown(resident, other))
                                && other.getLeisureGoal().gatheringIn(this.zone, level.getGameTime())));
    }

    boolean testTalk(Resident resident, ServerLevel level) {
        if (!readyForTest(resident, level)) {
            return false;
        }
        List<Resident> gathering = participants(resident, level);
        return maySpeak(gathering.size()) && com.bmf.bmfstown.social.DialogEngine.diagnostic(
                () -> talk(level, gathering, () -> 0));
    }

    boolean canReserveSpar(Resident resident, ServerLevel level, TownZone zone) {
        var town = resident.boundTown();
        return spectator == null && this.sparring == null && zone.equals(this.zone) && town != null
                && town.zones(TownWandMode.PLAZA).contains(zone) && clearWeather(level)
                && TownCalendar.absoluteDay(level) == this.visitDay && Sparring.eligible(resident, this.visitDay)
                && (this.gathered || NavOps.canReachStandingSpot(level, resident, this.spot, pathRange(resident, this.spot)));
    }

    private boolean readyForTest(Resident resident, ServerLevel level) {
        var town = resident.boundTown();
        return this.gathered && spectator == null && !isSparring() && town != null && containsResident(this.zone, resident)
                && town.zones(TownWandMode.PLAZA).contains(this.zone) && clearWeather(level)
                && TownCalendar.absoluteDay(level) == this.visitDay;
    }

    boolean talk(ServerLevel level, List<Resident> gathering, java.util.function.DoubleSupplier roll) {
        return this.conversation.talkAt(level, gathering, zone == null ? null : zone.id(), roll);
    }

    static boolean maySpeak(int residents) {
        return residents >= 2;
    }

    private boolean trySpar(ServerLevel level, List<Resident> gathering) {
        var eligible = gathering.stream().filter(r -> !r.getLeisureGoal().isSparring()
                && Sparring.ready(level, zone, visitDay, r)).toList();
        var pair = Sparring.choosePair(eligible, r -> r.axisValue(PersonalityAxis.WARLIKE),
                Config.PLAZA_SPAR_ONE_IN.get(), level.random);
        if (pair == null) return false;
        startSpar(pair.challenger(), pair.opponent());
        return true;
    }

    private static void startSpar(Resident first, Resident second) {
        var bout = new Sparring(first.getUUID(), second.getUUID());
        first.getLeisureGoal().joinSparring(bout);
        second.getLeisureGoal().joinSparring(bout);
    }

    BlockPos gatheringSpot() { return spot; }

    boolean gatheringIn(TownZone zone) {
        return this.gathered && spectator == null && this.zone.equals(zone);
    }

    boolean gatheringIn(TownZone zone, long tick) {
        return this.gathered && spectator == null && this.leaveAt > tick && this.zone.equals(zone);
    }

    boolean attending(Resident resident, ServerLevel level, TownZone destination) {
        return gatheringIn(destination, level.getGameTime()) && !isSparring()
                && level.hasChunkAt(spot) && arrivedAtGathering(resident, level, destination, spot);
    }

    boolean isSparring() {
        return this.sparring != null;
    }

    void joinSparring(Sparring bout) {
        this.conversation.interrupt();
        this.sparring = bout;
    }

    boolean waitingFor(Sparring bout) {
        return this.sparring == bout;
    }

    boolean hasLiveReservation() {
        return this.sparring != null && !this.sparring.isDone();
    }

    void cancelSparring() {
        if (this.sparring != null) {
            this.sparring.cancel();
            this.sparring = null;
        }
    }

    void traceTest(Resident resident, String phase) {
        if (this.sparring != null && this.sparring.isTest()) {
            BmfTown.LOGGER.info("[比武测试] {} {}，镇民 {}，广场 {}，落脚点 {}",
                    resident.getName().getString(), phase, resident.position(), this.zone.name(), this.spot);
        }
    }

    @Override
    public void abort(Resident resident, ServerLevel level) {
        cancelSparring();
        if (spectator != null) {
            spectator.abort(resident, level);
            spectator = null;
        }
        this.conversation.reset();
        this.gathered = false;
        LeisurePositions.release(level, resident, this.spot);
        resident.getNavigation().stop();
    }
}
