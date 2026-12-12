package com.bmf.bmfstown.town;

import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.chronicle.Chronicle;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.domain.Events;
import net.minecraft.world.entity.LivingEntity;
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
    private static final int FACTION_LIMIT = 3;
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
            return;
        }
        List<Town> towns = TownSaveData.get(level).allTowns();
        if (!towns.isEmpty() && data.factions.size() < FACTION_LIMIT && now >= data.nextFounding) {
            createFaction(data, level, level.getSharedSpawnPos(), now);
        }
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
        if (data.nextVisit.keySet().removeIf(route -> hosts.stream().noneMatch(t -> t.id().equals(route.townId())))) {
            data.setDirty();
        }
        for (Town host : hosts) {
            ServerLevel hostLevel = dimension(level, host);
            if (hostLevel == null) {
                continue;
            }
            boolean ready = !data.hostHasVisitors(host.id(), now) && playerNearPlaza(hostLevel, host);
            for (ForeignVisitsData.Faction faction : data.factions.values()) {
                ForeignVisitsData.Route route = new ForeignVisitsData.Route(faction.id(), host.id());
                Long due = data.nextVisit.get(route);
                if (due == null) {
                    data.nextVisit.put(route, now + interval(level.getRandom()));
                    data.setDirty();
                } else if (ready && now >= due && beginVisit(data, hostLevel, host, route, now)) {
                    ready = false;
                }
            }
        }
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

    @Occurrence(value = "visit.arrival", topic = "visit")
    static boolean beginVisit(ForeignVisitsData data, ServerLevel level, Town host,
                              ForeignVisitsData.Route route, long now) {
        ForeignVisitsData.Faction faction = data.factions.get(route.factionId());
        if (faction == null || !route.townId().equals(host.id())
                || !host.dimension().equals(level.dimension().location().toString())
                || now < data.nextVisit.getOrDefault(route, Long.MAX_VALUE)
                || data.hostHasVisitors(host.id(), now) || data.personIsAway(faction.id())) {
            return false;
        }
        List<BlockPos> positions = spawnPositions(level, host);
        if (positions.size() < PARTY_SIZE) {
            return false;
        }
        UUID visitId = UUID.randomUUID();
        List<Resident> party = new ArrayList<>();
        Map<UUID, Boolean> roster = new LinkedHashMap<>();
        for (int i = 0; i < PARTY_SIZE; i++) {
            boolean named = i == 0 && !faction.deceased();
            Resident guest = newResident(level, positions.get(i), named ? faction.person() : null);
            if (guest == null) {
                return false;
            }
            guest.getIdentity().markForeignVisit(visitId, host.id());
            guest.setPersistenceRequired();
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
        data.nextVisit.put(route, endsAt + interval(level.getRandom()));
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
                "外镇使团抵达「" + host.name() + "」，来客：" + String.join("、", memberNames),
                person, memberNames.getFirst(), null, "", guests);
        return true;
    }

    private static BlockPos center(TownZone zone) {
        return new BlockPos(zone.min().getX() + (zone.max().getX() - zone.min().getX()) / 2,
                zone.min().getY(), zone.min().getZ() + (zone.max().getZ() - zone.min().getZ()) / 2);
    }

    private static List<BlockPos> spawnPositions(ServerLevel level, Town host) {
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
                    if (level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)
                            && level.isEmptyBlock(feet) && level.isEmptyBlock(feet.above())
                            && level.getEntities(null, new AABB(feet).expandTowards(0, 1, 0)).isEmpty()) {
                        positions.add(feet.immutable());
                        break;
                    }
                }
                if (positions.size() == PARTY_SIZE) {
                    return positions;
                }
            }
        }
        return List.of();
    }

    private static Resident newResident(ServerLevel level, BlockPos pos, CompoundTag archive) {
        Resident resident = ModEntities.RESIDENT.get().create(level);
        if (resident == null) {
            return null;
        }
        if (archive == null) {
            resident.moveTo(pos.getBottomCenter());
            resident.finalizeSpawn(level, level.getCurrentDifficultyAt(pos), MobSpawnType.MOB_SUMMONED, null);
            resident.getStatus().ensureGenerated(resident, level);
        } else {
            resident.load(archive.copy());
            resident.moveTo(pos.getBottomCenter());
        }
        return resident;
    }

    private static CompoundTag archive(Resident resident) {
        CompoundTag tag = resident.saveWithoutId(new CompoundTag());
        for (String field : List.of("UUID", "Pos", "Motion", "Rotation", "FallDistance", "PortalCooldown",
                "leash", "Leash", "Passengers")) {
            tag.remove(field);
        }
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
                && activeVisit(ForeignVisitsData.get(level), guest) == null) {
            event.setCanceled(true);
        }
    }

    private static ForeignVisitsData.Visit activeVisit(ForeignVisitsData data, Resident guest) {
        ForeignVisitsData.Visit visit = data.visits.get(guest.getIdentity().foreignVisitId());
        return visit != null && visit.remaining().containsKey(guest.getUUID()) ? visit : null;
    }

    /** 返回用于客户端快照的来源编号。没有来访记录时仍保留访客身份。 */
    public static String origin(Resident guest) {
        if (!guest.getIdentity().isForeignVisitor() || !(guest.level() instanceof ServerLevel level)) {
            return null;
        }
        ForeignVisitsData data = ForeignVisitsData.get(level);
        ForeignVisitsData.Visit visit = activeVisit(data, guest);
        ForeignVisitsData.Faction faction = visit == null ? null : data.factions.get(visit.route().factionId());
        return faction == null ? "" : faction.name();
    }

    @Occurrence(value = "visit.departure", topic = "visit", resumes = "visit.arrival")
    static void tickGuest(ForeignVisitsData data, Resident guest, ServerLevel level, long now) {
        if (!guest.isAlive()) {
            return;
        }
        ForeignVisitsData.Visit visit = activeVisit(data, guest);
        if (visit == null) {
            guest.discard();
            return;
        }
        Town host = TownSaveData.get(level).findTown(visit.route().townId().toString());
        if (now >= visit.endsAt() || host == null || !host.dimension().equals(level.dimension().location().toString())) {
            if (visit.remaining().size() == 1) {
                Events.happen(guest, level, EventType.FOREIGN_VISIT_DEPARTED);
            }
            CompoundTag updated = Boolean.TRUE.equals(visit.remaining().get(guest.getUUID())) ? archive(guest) : null;
            data.returnMember(visit, guest.getUUID(), updated, false);
            guest.discard();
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
        if (host == null || faction == null) {
            return;
        }
        Component message = Component.translatable(key,
                Component.translatable("town.bmfstown.foreign.faction", faction.name()), host.name());
        for (var player : level.players()) {
            if (host.containsEntity(player.blockPosition())
                    || guest.blockPosition().closerThan(player.blockPosition(), PLAYER_RANGE)) {
                player.displayClientMessage(message, false);
            }
        }
    }
}
