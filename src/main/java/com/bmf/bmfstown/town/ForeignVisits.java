package com.bmf.bmfstown.town;

import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.chronicle.Chronicle;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.domain.Events;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.server.level.ServerPlayer;
import com.bmf.bmfstown.chronicle.FriendLosses;
import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.trade.CaravanTrade;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 外镇来访的排期、现场实体与档案交接。 */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class ForeignVisits {
    static final long DAY = 24_000L;
    static final long STAY = 3 * DAY;
    private static final int PARTY_SIZE = 3;
    static final UUID WANDERER = new UUID(0L, 0L);
    private static final int PLAYER_RANGE = 96;

    private ForeignVisits() {}

    @SubscribeEvent
    public static void onLevelTick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level != level.getServer().overworld()) {
            return;
        }
        ForeignVisitsData data = ForeignVisitsData.get(level);
        long now = level.getDayTime();
        data.observeTime(now);
        if (level.getGameTime() % 40 != 0) {
            if (data.world.chronicle.pending() && level.getGameTime() % 4 == 0)
                data.world.chronicle.poll(data, level, false);
            return;
        }
        List<Town> towns = TownSaveData.get(level).allTowns();
        if (!towns.isEmpty() && data.world.anchor == Long.MIN_VALUE && data.factions.isEmpty())
            ForeignChronicle.select(level, 50);
        ForeignWorld.tick(data, level, towns, now);
        expireVisits(data, level, now);
        schedule(data, level, towns, now);
    }

    static void createFaction(ForeignVisitsData data, ServerLevel level, BlockPos pos, long now) {
        Resident person = newResident(level, pos, null);
        if (person == null) {
            return;
        }
        UUID factionId = UUID.randomUUID();
        data.factions.put(factionId, new ForeignVisitsData.Faction(factionId,
                Integer.toString(data.factions.size() + 1), UUID.randomUUID(), archive(person), false));
        data.nextFounding = now + 3 * DAY;
        data.setDirty();
    }

    static long interval(RandomSource random) {
        return (15 + random.nextInt(11)) * DAY;
    }

    static void schedule(ForeignVisitsData data, ServerLevel level, List<Town> towns, long now) {
        List<Town> hosts = towns.stream().filter(town -> !town.zones(TownWandMode.PLAZA).isEmpty()).toList();
        var activeHosts = new java.util.HashSet<UUID>();
        hosts.forEach(host -> activeHosts.add(host.id()));
        if (data.nextVisit.keySet().removeIf(route -> !activeHosts.contains(route.townId()))) data.setDirty();
        if (data.hostDue.keySet().removeIf(id -> !activeHosts.contains(id))) data.setDirty();
        if (data.alerts.keySet().removeIf(id -> !activeHosts.contains(id))) data.setDirty();
        for (Town host : hosts) {
            ServerLevel hostLevel = dimension(level, host);
            if (hostLevel == null) continue;
            List<ForeignVisitsData.Route> options = new ArrayList<>();
            for (var faction : data.factions.values()) {
                if (data == ForeignVisitsData.get(level) && !ForeignWorld.hasProfile(data, faction.id())) continue;
                if (ForeignWorld.hasProfile(data, faction.id()) && !ForeignWorld.eligible(data, host, faction.id())
                        && !ForeignWorld.exileAvailable(data, host, faction.id())) {
                    continue;
                }
                if (ForeignWorld.hasProfile(data, faction.id()) && !ForeignWorld.extinct(data, faction.id())
                        && ForeignWorld.tradePopulation(data, faction.id()) <= 1) continue;
                var route = new ForeignVisitsData.Route(faction.id(), host.id());
                if (!data.nextVisit.containsKey(route)) {
                    data.nextVisit.put(route, now + interval(level.getRandom()));
                    data.setDirty();
                }
                if (now >= data.nextVisit.get(route) && !data.personIsAway(faction.id())) options.add(route);
            }
            if (data.hostHasVisitors(host.id(), now) || !playerNearPlaza(hostLevel, host)) continue;
            if (!data.hostDue.containsKey(host.id())) {
                long next = data.nextVisit.entrySet().stream().filter(e -> e.getKey().townId().equals(host.id()))
                        .mapToLong(Map.Entry::getValue).min().orElseGet(() -> now + interval(level.getRandom()));
                data.hostDue.put(host.id(), next);
                data.setDirty();
            }
            long due = data.hostDue.get(host.id());
            if (now < due) continue;
            // 出发类型以本镇和预约日为种子；没有落脚点或区块未加载时重试不重抽。
            int kind = partyKind(host.id(), due);
            if (kind == 0 || options.isEmpty()) {
                beginVisit(data, hostLevel, host, new ForeignVisitsData.Route(WANDERER, host.id()), now, 1);
            } else {
                var origin = options.get(level.random.nextInt(options.size()));
                boolean solo = kind <= 2 || ForeignWorld.extinct(data, origin.factionId())
                        || ForeignWorld.hasProfile(data, origin.factionId())
                        && ForeignWorld.tradePopulation(data, origin.factionId()) <= PARTY_SIZE;
                beginVisit(data, hostLevel, host, origin, now, solo ? 1 : PARTY_SIZE);
            }
        }
    }

    static int partyKind(UUID host, long due) {
        return RandomSource.create(host.getMostSignificantBits() ^ host.getLeastSignificantBits() ^ due).nextInt(8);
    }

    /** 仅对镇主或明确登记成员在场的实际模拟刻计时。没有袭扰逻辑，时间跳跃不折算。 */
    @Occurrence(value = "visit.warning", topic = "visit")
    static void warning(ForeignVisitsData data, ServerLevel level, Town host, boolean hostile) {
        if (!hostile) {
            if (data.alerts.remove(host.id()) != null) data.setDirty();
            return;
        }
        Integer remaining = data.alerts.get(host.id());
        var present = level.players().stream().filter(p -> p.isAlive() && !p.isSpectator()
                && host.members().containsKey(p.getUUID())
                && host.containsEntity(p.blockPosition())).toList();
        if (present.isEmpty()) {
            if (remaining == null || remaining > 0 && remaining != 3 * DAY) {
                data.alerts.put(host.id(), remaining == null ? -1 : (int)(3 * DAY));
                data.setDirty();
            }
            return;
        }
        if (remaining != null && remaining == 0) return;
        if (remaining == null || remaining < 0) {
            for (var p : present) p.displayClientMessage(Component.translatable("town.bmfstown.foreign.warning", host.name()), false);
            data.alerts.put(host.id(), (int)(3 * DAY));
        } else {
            data.alerts.put(host.id(), Math.max(0, remaining - 40));
        }
        data.setDirty();
    }

    private static ServerLevel dimension(ServerLevel level, Town town) {
        for (ServerLevel candidate : level.getServer().getAllLevels()) {
            if (town.dimension().equals(candidate.dimension().location().toString())) {
                return candidate;
            }
        }
        return null;
    }

    private static boolean playerNearPlaza(ServerLevel level, Town host) {
        return level.players().stream().anyMatch(player -> !player.isSpectator()
                && host.zones(TownWandMode.PLAZA).stream().anyMatch(
                        zone -> center(zone).closerThan(player.blockPosition(), PLAYER_RANGE)));
    }

    static boolean beginVisit(ForeignVisitsData data, ServerLevel level, Town host,
                              ForeignVisitsData.Route route, long now) {
        return beginVisit(data, level, host, route, now, PARTY_SIZE);
    }

    @Occurrence(value = "visit.arrival", topic = "visit")
    static boolean beginVisit(ForeignVisitsData data, ServerLevel level, Town host,
                              ForeignVisitsData.Route route, long now, int count) {
        ForeignVisitsData.Faction faction = data.factions.get(route.factionId());
        boolean wanderer = WANDERER.equals(route.factionId());
        boolean exile = count == 1 && !wanderer && ForeignWorld.exileAvailable(data, host, route.factionId());
        if (count != 1 && count != PARTY_SIZE || (wanderer && count != 1)
                || (!wanderer && (faction == null
                    || !exile && ForeignWorld.hasProfile(data, faction.id()) && !ForeignWorld.eligible(data, host, faction.id())))
                || !route.townId().equals(host.id())
                || !host.dimension().equals(level.dimension().location().toString())
                || now < data.hostDue.getOrDefault(host.id(), Long.MIN_VALUE)
                || !wanderer && now < data.nextVisit.getOrDefault(route, Long.MAX_VALUE)
                || data.hostHasVisitors(host.id(), now) || !wanderer && data.personIsAway(faction.id())) {
            return false;
        }
        List<BlockPos> positions = spawnPositions(level, host, count);
        if (positions.size() < count) {
            return false;
        }
        if (!wanderer && !exile && ForeignWorld.hasProfile(data, faction.id())
                && ForeignWorld.tradePopulation(data, faction.id()) <= count) return false;
        if (!wanderer) {
            if (!ForeignLife.beforeDeparture(data, route.factionId(), Math.floorDiv(now, DAY))) {
                return false;
            }
            faction = data.factions.get(route.factionId());
            if (faction == null) {
                return false;
            }
            if (!exile && ForeignWorld.hasProfile(data, faction.id())
                    && ForeignWorld.tradePopulation(data, faction.id()) <= count) {
                return false;
            }
            ForeignWorld.prepareLeader(data, faction.id(), Math.floorDiv(now, DAY));
        }
        UUID visitId = UUID.randomUUID();
        List<Resident> party = new ArrayList<>();
        Map<UUID, Boolean> roster = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            boolean named = i == 0 && !wanderer && !ForeignWorld.absent(data, faction.id())
                    && (exile || !ForeignWorld.hasProfile(data, faction.id()) || !data.world.residents(faction.id()).isEmpty());
            Resident guest = newResident(level, positions.get(i), named ? faction.person() : null);
            if (guest == null) {
                return false;
            }
            guest.getIdentity().markForeignVisit(visitId, host.id());
            guest.setPersistenceRequired();
            GuestStay.prepare(guest, named, host, level, route.factionId());
            party.add(guest);
            roster.put(guest.getUUID(), named);
        }
        List<Resident> added = new ArrayList<>();
        for (Resident guest : party) {
            if (!level.addFreshEntity(guest)) {
                added.forEach(Resident::discard);
                return false;
            }
            added.add(guest);
        }
        long endsAt = now + STAY;
        data.visits.put(visitId, new ForeignVisitsData.Visit(visitId, route, endsAt, roster));
        long next = endsAt + interval(level.getRandom());
        data.hostDue.put(host.id(), next);
        if (!wanderer) data.nextVisit.put(route, next);
        if (!wanderer) ForeignWorld.arrival(data, host.id(), faction.id(), visitId, now);
        if (roster.containsValue(true)) {
            FriendLosses.claim(level, party.getFirst());
        }
        if (!wanderer && !exile && data == ForeignVisitsData.get(level) && ForeignWorld.hasProfile(data, faction.id())) {
            CaravanTrade.arrive(level, host, party.getFirst(), route.factionId());
            GuideProgress guide = GuideProgress.get(level);
            for (ServerPlayer player : level.players()) {
                if (hearsArrival(host, party.getFirst(), player)) {
                    guide.discover(player, "caravan");
                }
            }
        }
        data.setDirty();
        party.forEach(Resident::syncClient);
        Events.happen(party.getFirst(), level, EventType.FOREIGN_VISIT_ARRIVED);
        // 镇志：整队落地才算真实来访；按 visitId 去重，同一场只记一次。
        // 记队员姓名而不是人数——读档之后"3 人"看不出是谁来过。
        List<String> memberNames = new ArrayList<>();
        for (Resident guest : party) {
            memberNames.add(guest.getName().getString());
        }
        // 实体 UUID 每趟重建，只有本趟确实在场的具名者能沿用长期编号。不要反推旧记录。
        UUID leader = party.getFirst().getUUID();
        UUID person = Boolean.TRUE.equals(roster.get(leader)) ? faction.personId() : leader;
        List<Chronicle.Guest> guests = new ArrayList<>();
        for (Resident guest : party) {
            UUID id = guest == party.getFirst() ? person : guest.getUUID();
            com.bmf.bmfstown.chronicle.HistoryNames.arrived(level, id, guest);
            guests.add(new Chronicle.Guest(id, guest.getName().getString()));
        }
        Chronicle.addNamed(level, host.id(), "visit:" + visitId, "城镇",
                (wanderer ? "流浪者抵达「" : exile ? "流亡者抵达「" : count == 1 ? "外镇访客抵达「" : "外镇使团抵达「") + host.name() + "」，来客：" + String.join("、", memberNames),
                person, memberNames.getFirst(), null, "", guests);
        return true;
    }

    private static BlockPos center(TownZone zone) {
        return new BlockPos(zone.min().getX() + (zone.max().getX() - zone.min().getX()) / 2,
                zone.min().getY(), zone.min().getZ() + (zone.max().getZ() - zone.min().getZ()) / 2);
    }

    private static List<BlockPos> spawnPositions(ServerLevel level, Town host, int count) {
        for (TownZone zone : host.zones(TownWandMode.PLAZA)) {
            List<BlockPos> positions = new ArrayList<>();
            BlockPos center = center(zone);
            // 允许登记地板所在层，落脚格可以在它正上方。
            int top = Math.min(zone.max().getY() + 1, center.getY() + 12);
            for (BlockPos column : BlockPos.spiralAround(center, 8, Direction.EAST, Direction.SOUTH)) {
                if (column.getX() < zone.min().getX() || column.getX() > zone.max().getX()
                        || column.getZ() < zone.min().getZ() || column.getZ() > zone.max().getZ()
                        || !level.hasChunkAt(column) || !host.containsEntity(column)) {
                    continue;
                }
                for (int y = center.getY(); y <= top; y++) {
                    BlockPos feet = column.atY(y);
                    BlockPos floor = feet.below();
                    if (GuestStay.safeFloor(level, floor) && level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)
                            && level.isEmptyBlock(feet) && level.isEmptyBlock(feet.above())
                            && level.getEntities(null, new AABB(feet).expandTowards(0, 1, 0)).isEmpty()) {
                        positions.add(feet.immutable());
                        break;
                    }
                }
                if (positions.size() == count) {
                    return positions;
                }
            }
        }
        return List.of();
    }

    static Resident newResident(ServerLevel level, BlockPos pos, CompoundTag archive) {
        Resident resident = ModEntities.RESIDENT.get().create(level);
        if (resident == null) {
            return null;
        }
        if (archive == null) {
            resident.moveTo(pos.getBottomCenter());
            var difficulty = level.hasChunkAt(pos) ? level.getCurrentDifficultyAt(pos)
                    : new net.minecraft.world.DifficultyInstance(level.getDifficulty(), level.getDayTime(), 0L, 0);
            resident.finalizeSpawn(level, difficulty, MobSpawnType.MOB_SUMMONED, null);
            resident.getStatus().ensureGenerated(resident, level);
            resident.getTraitState().ensureTrait(resident.getRandom());
        } else {
            resident.load(archive.copy());
            resident.moveTo(pos.getBottomCenter());
        }
        return resident;
    }

    static CompoundTag archive(Resident resident) {
        CompoundTag tag = resident.saveWithoutId(new CompoundTag());
        for (String field : List.of("UUID", "Pos", "Motion", "Rotation", "FallDistance", "PortalCooldown",
                "leash", "Leash", "Passengers")) {
            tag.remove(field);
        }
        tag.remove("SleepingX");
        tag.remove("SleepingY");
        tag.remove("SleepingZ");
        tag.getCompound("NeoForgeData").remove(GuestStay.KEY);
        CompoundTag identity = tag.getCompound("Domains").getCompound("Identity");
        identity.remove("ForeignVisit");
        identity.remove("ForeignHostTown");
        return tag;
    }

    @SubscribeEvent
    public static void onEntityTick(EntityTickEvent.Pre event) {
        if (event.getEntity() instanceof Resident guest && guest.level() instanceof ServerLevel level
                && guest.getIdentity().isForeignVisitor()) {
            tickGuest(ForeignVisitsData.get(level), guest, level, level.getServer().overworld().getDayTime());
            if (guest.isRemoved()) {
                event.setCanceled(true);
            }
        }
    }

    @SubscribeEvent
    public static void onLoadedGuest(EntityJoinLevelEvent event) {
        if (event.loadedFromDisk() && event.getEntity() instanceof Resident guest
                && event.getLevel() instanceof ServerLevel level && guest.getIdentity().isForeignVisitor()
                && !current(level, guest.getIdentity().foreignVisitId(), guest.getUUID())) {
            // 旧实体不入图。仅清理仍由该失效访客占用、现场没有其他睡眠者的空床。
            guest.getSleepingPos().ifPresent(bed -> level.getServer().tell(new net.minecraft.server.TickTask(
                    level.getServer().getTickCount() + 1, () -> {
                if (level.hasChunkAt(bed) && !HousingZones.isBedOccupied(level, bed)
                        && level.getBlockState(bed).getBlock() instanceof net.minecraft.world.level.block.BedBlock) {
                    guest.stopSleeping();
                }
            })));
            event.setCanceled(true);
        }
    }

    private static ForeignVisitsData.Visit activeVisit(ForeignVisitsData data, Resident guest) {
        ForeignVisitsData.Visit visit = data.visits.get(guest.getIdentity().foreignVisitId());
        return visit != null && visit.remaining().containsKey(guest.getUUID()) ? visit : null;
    }

    /** 商队和交易会话必须同时验证出访单、有效期限和现场成员。 */
    public static boolean current(ServerLevel level, UUID visitId, UUID entityId) {
        var visit = ForeignVisitsData.get(level).visits.get(visitId);
        return visit != null && (level.getServer().overworld().getDayTime() < visit.endsAt()
                || com.bmf.bmfstown.trade.HorseDelivery.delivering(level, visitId, entityId))
                && visit.remaining().containsKey(entityId);
    }

    /** 当事人、实际来源及防卫例外已经过交易领域核实。 */
    @Occurrence(value = "visit.incident", topic = "visit", resumes = "visit.arrival")
    public static void incident(ServerLevel level, UUID visitId, UUID attacker, boolean robbery) {
        var data = ForeignVisitsData.get(level);
        var visit = data.visits.get(visitId);
        long now = level.getServer().overworld().getDayTime();
        if (attacker == null || visit == null || now >= visit.endsAt()
                || WANDERER.equals(visit.route().factionId())) return;
        ForeignWorld.adjust(data, visit.route().factionId(), visit.route().townId(), robbery ? -30 : -10, now);
    }

    public static Town host(Resident guest) {
        if (!(guest.level() instanceof ServerLevel level) || !guest.isAlive() || guest.isRemoved()
                || !guest.getIdentity().isForeignVisitor()) return null;
        var visit = activeVisit(ForeignVisitsData.get(level), guest);
        if (visit == null || !visit.route().townId().equals(guest.getIdentity().foreignHostTownId())
                || level.getServer().overworld().getDayTime() >= visit.endsAt()
                && !com.bmf.bmfstown.trade.HorseDelivery.delivering(level, visit.id(), guest.getUUID())) return null;
        Town host = TownSaveData.get(level).findTown(visit.route().townId());
        return host != null && host.dimension().equals(level.dimension().location().toString()) ? host : null;
    }

    /** 真实出访单中的派遣方；坐骑贸易可先校验接待镇和当前出访单。 */
    public static UUID factionId(Resident guest) {
        if (host(guest) == null || !(guest.level() instanceof ServerLevel level)) return null;
        var visit = activeVisit(ForeignVisitsData.get(level), guest);
        return visit == null || WANDERER.equals(visit.route().factionId()) ? null : visit.route().factionId();
    }

    /** 现场实体编号每次不同。仅长期外镇人物可进入好友账本。死亡完成也需要查询。 */
    public static UUID personId(Resident guest) {
        if (!(guest.level() instanceof ServerLevel level) || !guest.getIdentity().isForeignVisitor()) return null;
        var data = ForeignVisitsData.get(level);
        var visit = activeVisit(data, guest);
        if (visit == null || !Boolean.TRUE.equals(visit.remaining().get(guest.getUUID()))) return null;
        var faction = data.factions.get(visit.route().factionId());
        return faction == null ? null : faction.personId();
    }

    /** 只查真实在场的本人，不加载区块。 */
    public static Resident visitingFriend(ServerLevel level, UUID host, UUID person) {
        var data = ForeignVisitsData.get(level);
        for (var visit : data.visits.values()) {
            if (!host.equals(visit.route().townId())) continue;
            var faction = data.factions.get(visit.route().factionId());
            if (faction == null || !person.equals(faction.personId())) continue;
            for (var member : visit.remaining().entrySet()) {
                if (member.getValue() && level.getEntity(member.getKey()) instanceof Resident guest
                        && person.equals(personId(guest)) && host(guest) != null) return guest;
            }
        }
        return null;
    }

    public static boolean friends(Resident guest, Resident local) {
        var host = host(guest);
        return host != null && local != null && local.level() == guest.level() && local.isAlive()
                && host.id().equals(local.getIdentity().townId())
                && Friendships.get((ServerLevel)guest.level()).areFriends(personId(guest), local.getUUID());
    }

    public static boolean libraryOpen(ServerLevel level, UUID hostId) {
        return ForeignVisitsData.get(level).libraries.contains(hostId);
    }

    private static boolean authorized(ServerPlayer player, Town host) {
        return host != null && player.isAlive() && !player.isSpectator()
                && host.dimension().equals(player.level().dimension().location().toString())
                && host.isMember(player.getUUID());
    }

    public static boolean canSetLibraryOpen(ServerPlayer player, UUID hostId) {
        Town host = TownSaveData.get(player.serverLevel()).findTown(hostId);
        return authorized(player, host) && !host.zones(TownWandMode.WORK).isEmpty();
    }

    public static boolean setLibraryOpen(ServerPlayer player, UUID hostId, boolean open) {
        if (!canSetLibraryOpen(player, hostId)) return false;
        var data = ForeignVisitsData.get(player.serverLevel());
        if (open ? data.libraries.add(hostId) : data.libraries.remove(hostId)) data.setDirty();
        return true;
    }

    public static boolean canSettle(Resident guest) {
        Town town = host(guest);
        if (town == null || !town.containsEntity(guest.blockPosition())) return false;
        var data = ForeignVisitsData.get((ServerLevel)guest.level());
        UUID faction = activeVisit(data, guest).route().factionId();
        return WANDERER.equals(faction) || personId(guest) != null
                && (ForeignWorld.extinct(data, faction) || GuestStay.applied(guest));
    }

    /** 自愿定居时把长期编号转为真实本地实体编号；旧出访实体结束，不迁移账本键。 */
    @Occurrence(value = "visit.settle", topic = "visit", resumes = "visit.arrival")
    public static boolean settle(ServerPlayer player, Resident guest) {
        if (!canSettle(guest) || player.level() != guest.level() || !player.isCloseEnough(guest, 8.0D)
                || guest.isSleeping() || guest.isPassenger() || guest.isVehicle()) return false;
        ServerLevel level = player.serverLevel();
        Town town = host(guest);
        if (!authorized(player, town) || level.getEntity(guest.getUUID()) != guest) return false;
        var data = ForeignVisitsData.get(level);
        var visit = activeVisit(data, guest);
        UUID id = personId(guest);
        Resident local;
        if (id == null) {
            local = guest;
            local.getIdentity().endForeignVisit();
        } else {
            if (loadedGuest(level, id) != null || !ForeignWorld.hasProfile(data, visit.route().factionId())) return false;
            local = newResident(level, guest.blockPosition(), archive(guest));
            if (local == null) return false;
            local.setUUID(id);
            local.getIdentity().endForeignVisit();
            local.moveTo(guest.getX(), guest.getY(), guest.getZ(), guest.getYRot(), guest.getXRot());
            if (!level.addFreshEntity(local)) return false;
        }
        local.getIdentity().markArrival(com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(level));
        if (!TownMembership.join(level, local, town, player)) {
            if (local != guest) local.discard();
            else local.getIdentity().markForeignVisit(visit.id(), town.id());
            return false;
        }
        if (id != null) ForeignWorld.settled(data, visit.route().factionId(), town.id(), id,
                level.getServer().overworld().getDayTime());
        data.returnMember(visit, guest.getUUID(), null, false);
        GuestStay.release(guest);
        if (local != guest) guest.discard();
        return true;
    }

    /** 返回用于客户端快照的来源编号。没有来访记录时仍保留访客身份。 */
    public static String origin(Resident guest) {
        if (!guest.getIdentity().isForeignVisitor() || !(guest.level() instanceof ServerLevel level)) {
            return null;
        }
        ForeignVisitsData data = ForeignVisitsData.get(level);
        ForeignVisitsData.Visit visit = activeVisit(data, guest);
        ForeignVisitsData.Faction faction = visit == null ? null : data.factions.get(visit.route().factionId());
        if (visit != null && WANDERER.equals(visit.route().factionId())) return "bmfstown:wanderer";
        return faction == null ? "" : faction.name();
    }

    @Occurrence(value = "visit.departure", topic = "visit", resumes = "visit.arrival")
    static void tickGuest(ForeignVisitsData data, Resident guest, ServerLevel level, long now) {
        if (!guest.isAlive()) {
            return;
        }
        ForeignVisitsData.Visit visit = activeVisit(data, guest);
        if (visit == null) {
            GuestStay.release(guest);
            guest.discard();
            return;
        }
        Town host = TownSaveData.get(level).findTown(visit.route().townId().toString());
        if (host != null && host.dimension().equals(level.dimension().location().toString())
                && com.bmf.bmfstown.trade.HorseDelivery.delivering(level, visit.id(), guest.getUUID())) {
            com.bmf.bmfstown.trade.HorseDelivery.waitForHorse(level,visit.id(),guest);
            return;
        }
        if (now >= visit.endsAt() || host == null || !host.dimension().equals(level.dimension().location().toString())) {
            if (visit.remaining().size() == 1) {
                Events.happen(guest, level, EventType.FOREIGN_VISIT_DEPARTED);
            }
            GuestStay.release(guest);
            CompoundTag updated = Boolean.TRUE.equals(visit.remaining().get(guest.getUUID())) ? archive(guest) : null;
            data.returnMember(visit, guest.getUUID(), updated, false);
            guest.discard();
        } else if (guest.tickCount % 20 == 0) {
            GuestStay.tick(level, guest, host, Boolean.TRUE.equals(visit.remaining().get(guest.getUUID())));
        }
    }

    @Occurrence(value = "life.death.guest", topic = "life.death", resumes = "visit.arrival")
    public static void onGuestDeath(LivingEntity victim) {
        if (victim instanceof Resident guest && guest.level() instanceof ServerLevel level
                && guest.getIdentity().isForeignVisitor()) {
            ForeignVisitsData data = ForeignVisitsData.get(level);
            ForeignVisitsData.Visit visit = activeVisit(data, guest);
            if (visit != null) {
                CompoundTag updated = Boolean.TRUE.equals(visit.remaining().get(guest.getUUID())) ? archive(guest) : null;
                UUID person = personId(guest);
                if (person != null) FriendLosses.onDeath(level, visit.route().townId(), person, guest.getName().getString());
                GuestStay.release(guest);
                data.returnMember(visit, guest.getUUID(), updated, true);
            }
        }
    }

    @SubscribeEvent
    public static void onGuestUnload(EntityLeaveLevelEvent event) {
        if (event.getEntity() instanceof Resident guest && event.getLevel() instanceof ServerLevel level
                && guest.getRemovalReason() == Entity.RemovalReason.UNLOADED_TO_CHUNK
                && guest.getIdentity().isForeignVisitor()) {
            checkpointGuest(ForeignVisitsData.get(level), guest);
        }
    }

    @Occurrence(value = "visit.checkpoint", topic = "visit", resumes = "visit.arrival")
    static void checkpointGuest(ForeignVisitsData data, Resident guest) {
        ForeignVisitsData.Visit visit = data.visits.get(guest.getIdentity().foreignVisitId());
        if (visit != null && Boolean.TRUE.equals(visit.remaining().get(guest.getUUID()))) {
            data.checkpoint(visit, archive(guest));
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        ServerLevel overworld = event.getServer().overworld();
        if (overworld == null) {
            return;
        }
        ForeignVisitsData data = ForeignVisitsData.get(overworld);
        for (ForeignVisitsData.Visit visit : data.visits.values()) {
            for (var member : visit.remaining().entrySet()) {
                if (member.getValue() && loadedGuest(overworld, member.getKey()) instanceof Resident guest) {
                    checkpointGuest(data, guest);
                }
            }
        }
    }

    private static Entity loadedGuest(ServerLevel level, UUID member) {
        for (ServerLevel candidate : level.getServer().getAllLevels()) {
            Entity guest = candidate.getEntity(member);
            if (guest != null) {
                return guest;
            }
        }
        return null;
    }

    @Occurrence(value = "visit.expiry", topic = "visit", resumes = "visit.arrival")
    static void expireVisits(ForeignVisitsData data, ServerLevel level, long now) {
        for (ForeignVisitsData.Visit visit : List.copyOf(data.visits.values())) {
            if (now < visit.endsAt()) {
                continue;
            }
            for (UUID member : List.copyOf(visit.remaining().keySet())) {
                if (com.bmf.bmfstown.trade.HorseDelivery.delivering(level, visit.id(), member)) continue;
                if (loadedGuest(level, member) instanceof Resident guest && guest.level() instanceof ServerLevel guestLevel
                        && guest.isAlive()) {
                    tickGuest(data, guest, guestLevel, now);
                } else {
                    data.returnMember(visit, member, null, false);
                }
            }
        }
    }

    /** 仅在来访或最后一名活访客离场的表现阶段调用。 */
    public static void announce(Resident guest, String key) {
        if (!(guest.level() instanceof ServerLevel level)) {
            return;
        }
        ForeignVisitsData data = ForeignVisitsData.get(level);
        ForeignVisitsData.Visit visit = data.visits.get(guest.getIdentity().foreignVisitId());
        if (visit == null) {
            return;
        }
        Town host = TownSaveData.get(level).findTown(visit.route().townId().toString());
        ForeignVisitsData.Faction faction = data.factions.get(visit.route().factionId());
        if (host == null || faction == null && !WANDERER.equals(visit.route().factionId())) {
            return;
        }
        Component message = faction == null ? Component.translatable(
                "town.bmfstown.foreign.wanderer." + (key.endsWith("arrived") ? "arrived" : "departed"), host.name())
                : Component.translatable(key,
                Component.translatable("town.bmfstown.foreign.faction", faction.name()), host.name());
        for (var player : level.players()) {
            if (hearsArrival(host, guest, player)) {
                player.displayClientMessage(message, false);
            }
        }
    }

    /** 到访公告的实际接收者：镇内玩家，或访客附近的玩家。 */
    private static boolean hearsArrival(Town host, Resident guest, ServerPlayer player) {
        return host.containsEntity(player.blockPosition())
                || guest.blockPosition().closerThan(player.blockPosition(), PLAYER_RANGE);
    }
}
