package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.chronicle.Friendships;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import com.bmf.bmfstown.entity.NavOps;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.SeatEntity;
import com.bmf.bmfstown.entity.StandingClaims;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.domain.Events;
import com.bmf.bmfstown.town.Town;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.DoubleSupplier;

/** 找镇内点燃的营火，在可达的空位上坐一会儿。 */
public final class CampfireRestActivity implements LeisureActivity {
    private static final double REACH = 1.10D;
    private static final double SEAT_HEIGHT_TOLERANCE = 0.125D;
    private static final int SEAT_WALK_LIMIT = 300;
    private static final int TOTAL_WALK_LIMIT = 600;
    private static final int JOIN_RADIUS = 10, JOIN_HEIGHT = 2, JOIN_MIN_REST = 300, JOIN_WALK_LIMIT = 160;
    private static final int JOIN_PATH_BUDGET = 4;
    private UUID companion;
    private UUID companionSeat;
    private long joinDay;

    static double joinChance(int social) {
        return .10 + .003 * Math.clamp(social, 0, 100);
    }

    /** One nearby opportunity from a genuinely occupied fire, never an invitation or an extra visit timer. */
    static CampfireRestActivity joinNearby(Resident resident, ServerLevel level, DoubleSupplier roll) {
        var town = resident.boundTown();
        if (town == null || resident.isPublicWatchUnsafe() || RoadGreeting.occupied(resident)) return null;
        long day = TownCalendar.absoluteDay(level);
        var peers = level.getEntitiesOfClass(Resident.class, resident.getBoundingBox().inflate(JOIN_RADIUS, JOIN_HEIGHT, JOIN_RADIUS),
                other -> Resident.isSameTown(resident, other) && !other.getIdentity().isForeignVisitor()
                        && other.getLeisureGoal().currentVisit() instanceof CampfireRestActivity visit
                        && visit.restTicks >= JOIN_MIN_REST && visit.stillSeated(other, level, visit.fire)
                        && EncounterGeometry.within(resident, other, JOIN_RADIUS, JOIN_HEIGHT)
                        && resident.blockPosition().distSqr(visit.fire) <= JOIN_RADIUS * JOIN_RADIUS
                        && resident.hasLineOfSight(other) && !resident.getStatus().visitedCampfire(day, visit.fire));
        var peer = peers.stream().min(Comparator.comparingDouble((Resident other) -> resident.distanceToSqr(other))
                .thenComparing(Resident::getUUID)).orElse(null);
        if (peer == null || roll.getAsDouble() >= joinChance(resident.axisValue(PersonalityAxis.SOCIAL))) return null;

        var existing = (CampfireRestActivity) peer.getLeisureGoal().currentVisit();
        var visit = new CampfireRestActivity();
        visit.town = town;
        visit.fire = existing.fire;
        visit.companion = peer.getUUID();
        visit.companionSeat = existing.seat.getUUID();
        visit.joinDay = day;
        visit.spot = visit.joinSpot(resident, level, peer);
        return visit.spot == null ? null : visit;
    }

    private Resident joiningCompanion(Resident resident, ServerLevel level) {
        if (joinDay != TownCalendar.absoluteDay(level) || town != resident.boundTown()
                || resident.getStatus().visitedCampfire(joinDay, fire)
                || !(level.getEntity(companion) instanceof Resident peer) || !Resident.isSameTown(resident, peer)
                || !(peer.getLeisureGoal().currentVisit() instanceof CampfireRestActivity visit)
                || !visit.stillSeated(peer, level, fire) || !companionSeat.equals(visit.seat.getUUID())) return null;
        return peer;
    }

    private BlockPos joinSpot(Resident resident, ServerLevel level, Resident peer) {
        var options = new ArrayList<BlockPos>();
        for (var p : BlockPos.betweenClosed(fire.offset(-2, -1, -2), fire.offset(2, 1, 2))) {
            if (p.getX() == fire.getX() && p.getZ() == fire.getZ() || p.distSqr(fire) > 9
                    || triedSeats.contains(p) || seatObstacle(level, p, town) != null
                    || !StandingClaims.available(level, resident, p)
                    || !SeatEntity.mayFaceFromGround(resident, p, fire, peer,
                            LeisureConversation.PARTNER_REACH, LeisureConversation.VERTICAL)) continue;
            options.add(p.immutable());
        }
        options.sort(Comparator.comparingInt((BlockPos p) -> Math.abs(p.getY() - fire.getY()))
                .thenComparingDouble(p -> resident.distanceToSqr(p.getBottomCenter())));
        if (options.isEmpty()) return null;
        var probe = new GroundPathNavigation(resident, level);
        var live = resident.getNavigation().getNodeEvaluator();
        probe.setCanOpenDoors(live.canOpenDoors());
        probe.setCanPassDoors(live.canPassDoors());
        probe.setCanFloat(live.canFloat());
        probe.setCanWalkOverFences(live.canWalkOverFences());
        int tried = 0;
        for (BlockPos p : options) {
            if (++tried > JOIN_PATH_BUDGET) break;
            if (withinSeatReach(resident, p) && NavOps.canInteract(resident, p, 2)) return p;
            var path = probe.createPath(p, 0);
            if (path != null && path.canReach() && path.getEndNode() != null && p.equals(path.getEndNode().asBlockPos())) return p;
        }
        return null;
    }
    private final boolean test;
    private final Set<BlockPos> triedSeats = new HashSet<>();
    private Town town;
    private BlockPos fire;
    private BlockPos spot;
    private SeatEntity seat;
    private int walkTicks;
    private int totalWalkTicks;
    private int travelAllowance;
    private int restTicks;
    private int seatedTicks;
    private final LeisureConversation conversation = new LeisureConversation(Friendships.Venue.CAMPFIRE);
    private UUID place;

    /** 两人赶到同一处营火后各自找空座。选座不发放收益。 */
    static CampfireRestActivity at(Resident resident, ServerLevel level, BlockPos fire, BlockPos exclude) {
        var visit = new CampfireRestActivity();
        visit.town = resident.boundTown();
        visit.fire = fire;
        if (visit.town == null || !visit.town.contains(fire) || !visit.isLit(level)
                || resident.getStatus().visitedCampfire(TownCalendar.absoluteDay(level), fire)) return null;
        if (exclude != null) visit.triedSeats.add(exclude);
        visit.spot = visit.chooseSeat(resident, level, fire);
        return visit.spot == null ? null : visit;
    }

    BlockPos seatSpot() {
        return spot;
    }

    static BlockPos sharedFire(ServerLevel level, Resident a, Resident b) {
        long day = TownCalendar.absoluteDay(level);
        var town = a.boundTown();
        return OutingDestination.nearbyBlocks(level, a, pos -> OutingDestination.inRange(pos, a, b)
                && town.contains(pos) && CampfireBlock.isLitCampfire(level.getBlockState(pos))
                && !a.getStatus().visitedCampfire(day, pos) && !b.getStatus().visitedCampfire(day, pos))
                .stream().findFirst().orElse(null);
    }

    public CampfireRestActivity() {
        this(false);
    }

    CampfireRestActivity(boolean test) {
        this.test = test;
    }

    @Override
    public boolean canStart(Resident resident, ServerLevel level) {
        if (resident.isPassenger()) {
            trace(resident, "正在骑乘");
            return false;
        }
        if (companion != null) {
            return joiningCompanion(resident, level) != null && spot != null
                    && seatObstacle(level, spot, town) == null && StandingClaims.available(level, resident, spot);
        }
        BlockPos origin = resident.blockPosition();
        this.town = resident.boundTown();
        long day = TownCalendar.absoluteDay(level);
        List<BlockPos> fires = litFires(level, origin, this.town);
        fires.removeIf(pos -> resident.getStatus().visitedCampfire(day, pos));
        fires.sort(Comparator.comparingDouble(origin::distSqr));
        for (BlockPos pos : fires) {
            BlockPos open = chooseSeat(resident, level, pos);
            if (open != null) {
                this.fire = pos;
                this.spot = open;
                return true;
            }
        }
        trace(resident, fires.isEmpty() ? "搜索范围内没有今天还能使用的点燃营火" : "营火旁找不到可达空位");
        return false;
    }

    private static List<BlockPos> litFires(ServerLevel level, BlockPos origin, Town town) {
        var chunks = new HashSet<ChunkPos>();
        if (town == null) {
            addChunks(chunks, origin.offset(-8, 0, -8), origin.offset(8, 0, 8));
        } else {
            addChunks(chunks, town.min(), town.max());
            for (var block : town.townBlocks()) {
                addChunks(chunks, block.min(), block.max());
            }
        }
        var fires = new ArrayList<BlockPos>();
        for (ChunkPos pos : chunks) {
            var chunk = level.getChunkSource().getChunkNow(pos.x, pos.z);
            if (chunk == null) {
                continue;
            }
            for (BlockPos fire : chunk.getBlockEntitiesPos()) {
                if ((town == null ? origin.distSqr(fire) <= 64 : town.contains(fire))
                        && CampfireBlock.isLitCampfire(chunk.getBlockState(fire))) {
                    fires.add(fire);
                }
            }
        }
        return fires;
    }

    private static void addChunks(Set<ChunkPos> chunks, BlockPos min, BlockPos max) {
        int maxX = SectionPos.blockToSectionCoord(max.getX());
        int maxZ = SectionPos.blockToSectionCoord(max.getZ());
        for (int x = SectionPos.blockToSectionCoord(min.getX()); x <= maxX; x++) {
            for (int z = SectionPos.blockToSectionCoord(min.getZ()); z <= maxZ; z++) {
                chunks.add(new ChunkPos(x, z));
            }
        }
    }

    static BlockPos findSeat(Resident resident, ServerLevel level, BlockPos fire) {
        return findSeat(resident, level, fire, Set.of());
    }

    static BlockPos findSeat(Resident resident, ServerLevel level, BlockPos fire, Set<BlockPos> triedSeats) {
        return findSeat(resident, level, fire, triedSeats, resident.boundTown(), false);
    }

    private BlockPos chooseSeat(Resident resident, ServerLevel level, BlockPos fire) {
        return findSeat(resident, level, fire, this.triedSeats, this.town, this.test);
    }

    private static BlockPos findSeat(Resident resident, ServerLevel level, BlockPos fire,
                                     Set<BlockPos> triedSeats, Town town, boolean traceCandidates) {
        var candidates = traceCandidates ? new ArrayList<String>() : null;
        BlockPos selected = NavOps.spotNear(level, resident, fire, 2, 1, 3D, true, pos -> {
            String obstacle = triedSeats.contains(pos) ? "本次试过" : seatObstacle(level, pos, town);
            if (candidates != null) {
                candidates.add(pos.toShortString() + " " + (obstacle == null ? "待检查寻路" : obstacle));
            }
            return obstacle == null;
        }, pos -> withinSeatReach(resident, pos), searchRange(resident, fire, town));
        if (candidates != null) {
            BmfTown.LOGGER.info("[围火测试] {} 搜索营火 {}，选中 {}，候选 {}",
                    resident.getName().getString(), fire.toShortString(), selected, candidates);
        }
        return selected;
    }

    private static String seatObstacle(ServerLevel level, BlockPos pos, Town town) {
        if (!level.hasChunkAt(pos)) {
            return "区块未加载";
        }
        if (town != null && !town.containsEntity(pos)) {
            return "座位在城镇外";
        }
        if (NavOps.hazardousColumn(level, pos)) {
            return "座位接触危险方块";
        }
        if (!level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)) {
            return "脚下支撑不足";
        }
        if (!level.getBlockState(pos).getCollisionShape(level, pos).isEmpty()
                || !level.getBlockState(pos.above()).getCollisionShape(level, pos.above()).isEmpty()) {
            return "座位或头顶有碰撞";
        }
        return level.getEntitiesOfClass(SeatEntity.class, new AABB(pos)).isEmpty() ? null : "座位被占";
    }

    @Override
    public boolean start(Resident resident, ServerLevel level) {
        if (this.spot == null) {
            return false;
        }
        this.travelAllowance = Math.max(0, Mth.ceil(Math.sqrt(resident.blockPosition().distSqr(this.fire)) - 8)) * 8;
        trace(resident, "开始走向座位");
        return true;
    }

    @Override
    public boolean tick(Resident resident, ServerLevel level) {
        if (level.getGameTime() % 40 == 0 && (!isLit(level)
                || this.town != resident.boundTown() || this.town != null && !this.town.contains(this.fire))) {
            trace(resident, "营火熄灭、被移除或已不在活动范围内");
            abort(resident, level);
            return false;
        }
        if (this.seat != null) {
            if (resident.getVehicle() != this.seat || !isLit(level) || NavOps.hazardousColumn(level, this.spot)
                    || --this.restTicks <= 0) {
                trace(resident, this.restTicks <= 0 ? "坐满时长" : "座位已失效");
                conversation.interrupt(this.restTicks <= 0 ? "VISIT_ENDED" : "SEAT_OR_FIRE");
                abort(resident, level);
                return false;
            }
            LeisureIcon.FIRE.signal(resident);
            if (++seatedTicks == 100 && stillSeated(resident, level, fire)) {
                LifeStories.witnessed(level, resident, LifeStories.Kind.FIRE);
            }
            this.seat.ping();
            SeatPresence.observe(resident, level, this, this.fire, this.seat);
            conversation.maintainFocus(level.getGameTime());
            if (conversation.due(level.getGameTime())) converse(resident, level, level.random::nextDouble, true);
            return true;
        }
        if (companion != null && (totalWalkTicks >= JOIN_WALK_LIMIT || joiningCompanion(resident, level) == null)) {
            abort(resident, level);
            return false;
        }
        if (++this.totalWalkTicks > TOTAL_WALK_LIMIT + this.travelAllowance) {
            trace(resident, "本次找座总时间用完");
            abort(resident, level);
            return false;
        }
        if (++this.walkTicks > SEAT_WALK_LIMIT + this.travelAllowance) {
            return tryAnotherSeat(resident, level, "走向座位超时");
        }
        String obstacle = seatObstacle(level, this.spot, this.town);
        if (companion != null && !StandingClaims.available(level, resident, this.spot)) obstacle = "落脚点被占";
        if (obstacle != null) {
            return tryAnotherSeat(resident, level, obstacle);
        }
        NavOps.Nav nav = NavOps.approachWithRange(resident, this.spot, Speeds.normal(),
                withinSeatReach(resident, this.spot), searchRange(resident, this.spot, this.town));
        if (nav == NavOps.Nav.STUCK) {
            return tryAnotherSeat(resident, level, "寻路卡住");
        }
        if (nav != NavOps.Nav.ARRIVED) {
            if (this.test && this.walkTicks % 60 == 0) {
                BmfTown.LOGGER.info("[围火测试] {} 正在走位 {} 刻，镇民 {}，座位 {}，距离 {}，导航结束 {}，导航目标 {}",
                        resident.getName().getString(), this.walkTicks, resident.position(), this.spot,
                        Math.sqrt(resident.distanceToSqr(this.spot.getBottomCenter())), resident.getNavigation().isDone(),
                        resident.getNavigation().getTargetPos());
            }
            return true;
        }
        if (tryCampfireRest(resident, level)) {
            return true;
        }
        if (!isLit(level)
                || resident.getStatus().visitedCampfire(TownCalendar.absoluteDay(level), this.fire)) {
            trace(resident, "结算时营火已灭或当日已坐过");
            abort(resident, level);
            return false;
        }
        return tryAnotherSeat(resident, level, "已到位但落座结算未通过");
    }

    int knownConversationTicksLeft() {
        return seat == null ? -1 : Math.max(0, restTicks);
    }

    boolean stillSeated(Resident r, ServerLevel level, BlockPos target) {
        return target.equals(fire) && seat != null && seat.isAlive() && r.getVehicle() == seat
                && r.isAlive() && !r.isSleeping() && !r.isUnderThreat() && restTicks > 0
                && town == r.boundTown() && (town == null || town.contains(fire)) && isLit(level)
                && !NavOps.hazardousColumn(level, spot);
    }

    /** 主持必须真实同火在座；仍有效的会话先完成，再按 UUID 选新主持。 */
    boolean converse(Resident resident, ServerLevel level, java.util.function.DoubleSupplier roll) {
        return converse(resident, level, roll, false);
    }

    private boolean converse(Resident resident, ServerLevel level, java.util.function.DoubleSupplier roll,
                             boolean natural) {
        var group = level.getEntitiesOfClass(Resident.class, new AABB(fire).inflate(4),
                other -> (other == resident || Resident.isSameTown(resident, other))
                        && other.getLeisureGoal().currentVisit() instanceof CampfireRestActivity visit
                        && visit.stillSeated(other, level, fire));
        if (place == null) {
            String key = "fire/" + level.dimension().location() + "/" + resident.getIdentity().townId() + "/" + fire.asLong();
            place = UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
        }
        if (PlaceConversationHosts.choose(level, group, place,
                other -> ((CampfireRestActivity) other.getLeisureGoal().currentVisit()).conversation) != resident) {
            conversation.interrupt("HOST_OR_ROSTER");
            return false;
        }
        if (natural && !PlaceConversationHosts.claim(level, place)) return false;
        return conversation.talkAt(level, group, place, roll);
    }

    /** 同一次落座先结算围火；偏好有独立的每日额度，不随另一堆火重新发放。 */
    @Occurrence("leisure.campfire")
    private static boolean tryCampfireRest(Resident resident, ServerLevel level) {
        if (!Events.happen(resident, level, EventType.CAMPFIRE_REST)) return false;
        PreferenceActivities.observed(resident, PreferenceActivities.CAMPFIRE);
        return true;
    }

    private boolean tryAnotherSeat(Resident resident, ServerLevel level, String reason) {
        trace(resident, reason + "，尝试换座");
        this.triedSeats.add(this.spot);
        resident.getNavigation().stop();
        var peer = companion == null ? null : joiningCompanion(resident, level);
        this.spot = companion == null ? chooseSeat(resident, level, this.fire)
                : peer == null ? null : joinSpot(resident, level, peer);
        this.walkTicks = 0;
        trace(resident, this.spot == null ? "找不到替代空位" : "已换座");
        return this.spot != null;
    }

    public static boolean sit(Resident resident, ServerLevel level, int minTicks, int maxTicks) {
        return resident.getLeisureGoal().sitAtCampfire(level, minTicks, maxTicks);
    }

    boolean takeSeat(Resident resident, ServerLevel level, int minTicks, int maxTicks) {
        long day = TownCalendar.absoluteDay(level);
        if (this.seat != null || !withinSeatReach(resident, this.spot) || seatObstacle(level, this.spot, this.town) != null
                || !isLit(level)
                || resident.getStatus().visitedCampfire(day, this.fire)) {
            return false;
        }
        resident.getNavigation().stop();
        this.seat = SeatEntity.sitOnGround(resident, this.spot, this.fire);
        if (this.seat == null) {
            trace(resident, "座位实体创建或骑乘失败");
            return false;
        }
        this.seat.ping();
        this.restTicks = minTicks + level.random.nextInt(maxTicks - minTicks + 1);
        resident.getStatus().markCampfire(day, this.fire);
        trace(resident, "已落座");
        return true;
    }

    private static boolean withinSeatReach(Resident resident, BlockPos pos) {
        return Math.abs(resident.getY() - pos.getY()) <= SEAT_HEIGHT_TOLERANCE
                && resident.distanceToSqr(pos.getBottomCenter()) <= REACH * REACH;
    }

    private boolean isLit(ServerLevel level) {
        return level.hasChunkAt(this.fire) && CampfireBlock.isLitCampfire(level.getBlockState(this.fire));
    }

    private static int searchRange(Resident resident, BlockPos target, Town town) {
        if (town == null) {
            return 0;
        }
        int needed = Mth.ceil(Math.sqrt(resident.blockPosition().distSqr(target))) + 10;
        return needed > resident.getAttributeValue(Attributes.FOLLOW_RANGE) ? needed : 0;
    }

    private void trace(Resident resident, String phase) {
        if (this.test) {
            BmfTown.LOGGER.info("[围火测试] {} {}，心情 {}，镇民 {}，营火 {}，座位 {}",
                    resident.getName().getString(), phase, resident.getMood(),
                    resident.position(), this.fire, this.spot);
        }
    }

    void interrupted(Resident resident) {
        trace(resident, this.seat == null ? "落座前休闲活动被中断" : "落座后休闲活动被中断");
    }

    @Override
    public void abort(Resident resident, ServerLevel level) {
        seatedTicks = 0;
        conversation.reset();
        if (this.seat != null) {
            this.seat.evict();
            this.seat = null;
        }
        resident.getNavigation().stop();
    }
}
