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

    static void schedule(ForeignVisitsData data, ServerLevel level, List<Town> towns, long now) {
        long epoch = com.bmf.bmfstown.calendar.TownCalendar.get(level).epochDay(level);
        long nowDay = Math.floorDiv(now, DAY);
        int currentYear = ForeignCalendar.yearOf(epoch, nowDay);
        java.util.Set<UUID> activeHosts = new java.util.HashSet<>();
        towns.forEach(town -> activeHosts.add(town.id()));
        // 无广场只是暂时不能接待，不等于解散；只有镇本身消失才清掉它的排期。
        if (data.nextVisit.keySet().removeIf(route -> !activeHosts.contains(route.townId())
                || !data.factions.containsKey(route.factionId()))) data.setDirty();
        if (data.hostDue.keySet().removeIf(id -> !activeHosts.contains(id))) data.setDirty();
        if (data.wandererDue.keySet().removeIf(id -> !activeHosts.contains(id))) data.setDirty();
        if (data.alerts.keySet().removeIf(id -> !activeHosts.contains(id))) data.setDirty();
        if (data.exileDue.keySet().removeIf(route -> !activeHosts.contains(route.townId())
                || !data.factions.containsKey(route.factionId()))) data.setDirty();
        if (data.extraDue.keySet().removeIf(route -> !activeHosts.contains(route.townId())
                || !data.factions.containsKey(route.factionId()))) data.setDirty();
        if (data.completedYear.keySet().removeIf(route -> !activeHosts.contains(route.townId())
                || !data.factions.containsKey(route.factionId()))) data.setDirty();
        if (data.calendar.values().removeIf(appointment -> !activeHosts.contains(appointment.key().hostId())
                || !data.factions.containsKey(appointment.key().sourceId()))) data.setDirty();
        if (data.personalBookings.values().removeIf(b->!activeHosts.contains(b.host()) || !data.world.places.containsKey(b.source()))) data.setDirty();
        if(data.soloCheckedDay.keySet().removeIf(id->!activeHosts.contains(id))) data.setDirty();
        for (Town host : towns) {
            ServerLevel hostLevel = dimension(level, host);
            if (hostLevel == null) continue;
            List<ForeignVisitsData.Route> routes = new ArrayList<>();
            List<ForeignVisitsData.Route> exiles = new ArrayList<>();
            for (var faction : data.factions.values()) {
                UUID sourceId = faction.id();
                if (data == ForeignVisitsData.get(level) && !ForeignWorld.hasProfile(data, sourceId)) continue;
                boolean profile = ForeignWorld.hasProfile(data, sourceId);
                if (profile && ForeignWorld.extinct(data, sourceId)) {
                    if (ForeignWorld.exileAvailable(data, host, sourceId)) {
                        var route = new ForeignVisitsData.Route(sourceId, host.id());
                        exiles.add(route);
                        cancelAnnualReservation(data, route);
                    }
                    continue;
                }
                if (profile && !ForeignWorld.eligible(data, host, sourceId)) continue;
                if (profile && ForeignWorld.tradePopulation(data, sourceId) <= 1) continue;
                var route = new ForeignVisitsData.Route(sourceId, host.id());
                routes.add(route);
                if(!host.zones(TownWandMode.PLAZA).isEmpty())ensureAppointment(data, level, host, route, epoch, now, nowDay, currentYear);
            }
            if (!playerNearReception(hostLevel,host) && !(receptions(host).isEmpty() && hostLevel.players().stream().anyMatch(player->!player.isSpectator() && host.containsEntity(player.blockPosition())))) continue;
            routes.sort(java.util.Comparator.comparing(ForeignVisitsData.Route::factionId));
            for (var route : routes) {
                var a = data.pendingAppointment(route);
                if (playerNearPlaza(hostLevel,host) && a != null && a.pending() && a.due() <= now
                        && data.nextVisit.getOrDefault(route,Long.MAX_VALUE)<=now)
                    beginVisit(data,hostLevel,host,route,now,annualPartySize(data,route.factionId()));
            }
            for (var route : exiles) {
                if (!data.receivedExiles.contains(route.factionId()) && ForeignWorld.exileAvailable(data,host,route.factionId()))
                    beginVisit(data,hostLevel,host,route,now,1);
            }
            for(var route:routes) {
                Long due=data.extraDue.get(route);
                if(due!=null && now>=due) {
                    var f=data.factions.get(route.factionId());
                    if(f!=null) data.personalBookings.putIfAbsent(f.personId(),new PersonalJourneys.Booking(f.personId(),f.id(),host.id(),Math.floorDiv(due,DAY)));
                    data.extraDue.remove(route); data.setDirty();
                }
            }
            PersonalJourneys.consider(data,hostLevel,host,routes,now);

        }
    }

    private static int annualPartySize(ForeignVisitsData data, UUID factionId) {
        if (ForeignWorld.hasProfile(data, factionId)
                && ForeignWorld.tradePopulation(data, factionId) <= PARTY_SIZE) return 1;
        return PARTY_SIZE;
    }

    private static boolean extraSourceEligible(ForeignVisitsData data, Town host,
                                               ForeignVisitsData.Route route) {
        UUID source = route.factionId();
        if (WANDERER.equals(source) || !route.townId().equals(host.id())
                || !data.factions.containsKey(source) || !ForeignWorld.known(data, host, source)
                || ForeignWorld.extinct(data, source)
                || ForeignWorld.relation(data, source, host.id()) <= -50) return false;
        return !ForeignWorld.hasProfile(data, source)
                || ForeignWorld.eligible(data, host, source) && ForeignWorld.tradePopulation(data, source) > 1;
    }

    private static void cancelAnnualReservation(ForeignVisitsData data, ForeignVisitsData.Route route) {
        boolean changed = data.nextVisit.remove(route) != null;
        changed |= data.calendar.entrySet().removeIf(entry -> {
            ForeignCalendar.Key key = entry.getKey();
            ForeignCalendar.State state = entry.getValue().state();
            return key.hostId().equals(route.townId()) && key.sourceId().equals(route.factionId())
                    && (state == ForeignCalendar.State.SCHEDULED
                    || state == ForeignCalendar.State.LANDING_FAILED
                    || state == ForeignCalendar.State.OVERDUE);
        });
        if (changed) data.setDirty();
    }

    private static void ensureAppointment(ForeignVisitsData data, ServerLevel level, Town host,
                                          ForeignVisitsData.Route route, long epoch, long now,
                                          long nowDay, int currentYear) {
        UUID source = route.factionId();
        var pending = data.pendingAppointment(route);
        if (pending != null && pending.key().year() < currentYear && nowDay >= pending.endDay()) {
            data.calendar.put(pending.key(), new ForeignCalendar.Appointment(
                    pending.key(), pending.season(), pending.dayOfSeason(), pending.startDay(), pending.endDay(),
                    pending.due(), ForeignCalendar.State.EXPIRED, pending.legacy()));
            ForeignLocalChronicle.scheduleOutcome(data, route, pending.key().year(), nowDay, true);
            data.markCompleted(route, pending.key().year());
            Long projected = data.nextVisit.get(route);
            if (projected != null && projected == pending.due()) data.nextVisit.remove(route);
            data.setDirty();
            // 先留下可见的过期/取消结果；后续脉冲再为这条商路排下一访，不静默顶替旧逾期。
            return;
        }
        Long due = data.nextVisit.get(route);
        if (due != null) {
            if (pending != null && pending.due() == due) return;
            if (pending != null) {
                data.calendar.put(pending.key(), new ForeignCalendar.Appointment(
                        pending.key(), pending.season(), pending.dayOfSeason(), pending.startDay(), pending.endDay(),
                        due, pending.state(), pending.legacy()));
                data.setDirty();
                return;
            }
            long dueDay = Math.floorDiv(due, DAY);
            int year = ForeignCalendar.yearOf(epoch, dueDay);
            if (data.completed(route, year)) {
                data.nextVisit.remove(route);
                data.setDirty();
                return;
            }
            ForeignCalendar.Key key = new ForeignCalendar.Key(host.id(), source, year);
            var existing = data.calendar.get(key);
            if (existing != null && (existing.state() == ForeignCalendar.State.ARRIVED
                    || existing.state() == ForeignCalendar.State.EXPIRED)) {
                return;
            }
            ForeignCalendar.Window w = new ForeignCalendar.Window(year,
                    ForeignCalendar.seasonOfDay(epoch, dueDay),
                    ForeignCalendar.dayOfYear(epoch, dueDay) % ForeignCalendar.DAYS_PER_SEASON,
                    dueDay, dueDay + 1);
            data.calendar.put(key, new ForeignCalendar.Appointment(key, w.season(), w.dayOfSeason(),
                    w.startDay(), w.endDay(), due, ForeignCalendar.State.SCHEDULED, true));
            data.setDirty();
            return;
        }
        if (pending != null) {
            data.nextVisit.put(route, pending.due());
            data.setDirty();
            return;
        }
        int lastCompleted = data.completedYear(route);
        if (lastCompleted != Integer.MIN_VALUE) {
            int year = Math.max(lastCompleted + 1, currentYear);
            ForeignCalendar.Window w = nextWindow(data, epoch, source, host.id(), year, nowDay + 1);
            ForeignCalendar.Key key = new ForeignCalendar.Key(host.id(), source, w.year());
            data.calendar.put(key, new ForeignCalendar.Appointment(key, w.season(), w.dayOfSeason(),
                    w.startDay(), w.endDay(), w.startTick(), ForeignCalendar.State.SCHEDULED, false));
            data.nextVisit.put(route, w.startTick());
            data.setDirty();
            return;
        }
        ForeignCalendar.Window w = nextWindow(data, epoch, source, host.id(), currentYear, nowDay);
        ForeignCalendar.Key key = new ForeignCalendar.Key(host.id(), source, w.year());
        data.calendar.put(key, new ForeignCalendar.Appointment(key, w.season(), w.dayOfSeason(),
                w.startDay(), w.endDay(), w.startTick(), ForeignCalendar.State.SCHEDULED, false));
        data.nextVisit.put(route, w.startTick());
        data.setDirty();
    }

    private static ForeignCalendar.Window nextWindow(ForeignVisitsData data, long epoch, UUID source,
                                                      UUID host, int fromYear, long minStartDay) {
        ForeignVisitsData.Route route = new ForeignVisitsData.Route(source, host);
        int year = fromYear;
        for (int guard = 0; guard < 10_000; guard++, year++) {
            ForeignCalendar.Window w = ForeignCalendar.window(epoch, source, host, year);
            if (w.startDay() < minStartDay || data.completed(route, year)) continue;
            var existing = data.calendar.get(new ForeignCalendar.Key(host, source, year));
            if (existing != null && (existing.state() == ForeignCalendar.State.ARRIVED
                    || existing.state() == ForeignCalendar.State.EXPIRED)) continue;
            return w;
        }
        return ForeignCalendar.window(epoch, source, host, year);
    }

    /** 外交只读年历投影。 */
    public static ForeignCalendar.CalendarView calendarView(ServerLevel level, Town host) {
        return ForeignCalendar.view(level, host);
    }

    public static ForeignCalendar.CalendarView calendar(ServerLevel level, Town host) {
        return calendarView(level, host);
    }

    public static ForeignCalendar.CalendarView calendarView(ForeignVisitsData data, ServerLevel level, Town host) {
        return ForeignCalendar.view(data, level, host);
    }

    public static ForeignCalendar.CalendarView calendarView(ForeignVisitsData data, ServerLevel level, Town host, long now) {
        return ForeignCalendar.view(data, level, host, now);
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

    private static List<TownZone> receptions(Town host) {
        List<TownZone> zones = new ArrayList<>(host.zones(TownWandMode.PLAZA));
        zones.addAll(host.zones(TownWandMode.TAVERN)); zones.addAll(host.zones(TownWandMode.WORK));
        return zones;
    }

    private static boolean playerNearReception(ServerLevel level,Town host) {
        var zones = receptions(host);
        return level.players().stream().anyMatch(p->!p.isSpectator() && zones.stream().anyMatch(z->center(z).closerThan(p.blockPosition(),PLAYER_RANGE)));
    }

    private static boolean playerNearPlaza(ServerLevel level, Town host) {
        return level.players().stream().anyMatch(player -> !player.isSpectator()
                && host.zones(TownWandMode.PLAZA).stream().anyMatch(
                        zone -> center(zone).closerThan(player.blockPosition(), PLAYER_RANGE)));
    }

    /**
     * 3 人使团入口；语义与带 count 的真实创建入口一致，2F 只能在本方法返回 true 后接入商品/交易。
     */
    static boolean beginVisit(ForeignVisitsData data, ServerLevel level, Town host,
                              ForeignVisitsData.Route route, long now) {
        return beginVisit(data, level, host, route, now, PARTY_SIZE);
    }

    static boolean beginVisit(ForeignVisitsData data, ServerLevel level, Town host,
                              ForeignVisitsData.Route route, long now, int count) {
        return beginVisit(data, level, host, route, now, count, false);
    }

    /**
     * 真实创建一趟来访：只有校验通过、全部实体成功加入世界并写入来访单后才返回 true。
     * 返回 true 时本次 visit 的商品/商队与交易会话已可立即使用（{@link #current} 可查到）；
     * 返回 false 不会推进预约、不会重抽来源或窗口，调用方不得据此创建商品或扣减库存。
     * {@code extra} 明确标记不占年度、不带货的额外具名独行拜会。
     */
    static boolean beginVisit(ForeignVisitsData data, ServerLevel level, Town host,
                              ForeignVisitsData.Route route, long now, int count, boolean extra) {
        return beginForPerson(data,level,host,route,now,count,extra,null);
    }

    @Occurrence(value = "visit.arrival", topic = "visit")
    static boolean beginForPerson(ForeignVisitsData data, ServerLevel level, Town host,
                                  ForeignVisitsData.Route route, long now, int count, boolean extra, UUID invited) {
        ForeignVisitsData.Faction faction = data.factions.get(route.factionId());
        boolean wanderer = WANDERER.equals(route.factionId());
        boolean extraVisit = extra && count == 1 && !wanderer;
        boolean exile = !extraVisit && count == 1 && !wanderer
                && ForeignWorld.exileAvailable(data, host, route.factionId());
        boolean annual = !wanderer && !extraVisit && !exile;
        long epoch = com.bmf.bmfstown.calendar.TownCalendar.get(level).epochDay(level);
        long nowDay = Math.floorDiv(now, DAY);
        var appointment = annual ? data.pendingAppointment(route) : null;
        if (annual) {
            int currentYear = ForeignCalendar.yearOf(epoch, nowDay);
            var currentKey = new ForeignCalendar.Key(host.id(), route.factionId(), currentYear);
            var current = data.calendar.get(currentKey);
            if (data.completed(route, currentYear)
                    || current != null && (current.state() == ForeignCalendar.State.ARRIVED
                    || current.state() == ForeignCalendar.State.EXPIRED)) return false;
            if (appointment != null) {
                if (data.completed(route, appointment.key().year())) return false;
                var done = data.calendar.get(appointment.key());
                if (done != null && (done.state() == ForeignCalendar.State.ARRIVED
                        || done.state() == ForeignCalendar.State.EXPIRED)) return false;
            }
        }
        if (count != 1 && count != PARTY_SIZE || (wanderer && count != 1)
                || extra && !extraVisit
                || !extraVisit && !exile && !wanderer && ForeignWorld.extinct(data,route.factionId())
                || (!wanderer && (faction == null
                    || !exile && ForeignWorld.hasProfile(data, faction.id()) && !ForeignWorld.eligible(data, host, faction.id())))
                || !route.townId().equals(host.id())
                || !host.dimension().equals(level.dimension().location().toString())
                || wanderer
                || annual && now < data.nextVisit.getOrDefault(route, Long.MAX_VALUE)
                || exile && data.receivedExiles.contains(route.factionId())
                || extraVisit && (invited == null || !extraSourceEligible(data,host,route))
                || !extraVisit && data.personIsAway(route.factionId())
                || annual && data.visits.values().stream().anyMatch(v -> v.route().equals(route)
                        && !data.namedTravelers.containsKey(v.id()) && !v.remaining().isEmpty())) {
            return false;
        }
        List<BlockPos> positions = spawnPositions(level, host, count, extraVisit || exile ? receptions(host) : host.zones(TownWandMode.PLAZA));
        if (positions.isEmpty() && extraVisit && receptions(host).isEmpty()) positions=personalLanding(level,host);
        if (positions.size() < count) {
            if (annual && !host.zones(TownWandMode.PLAZA).isEmpty()) {
                markLandingFailed(data, host, route, now, epoch, nowDay);
            }
            return false;
        }
        if (!wanderer && !exile && ForeignWorld.hasProfile(data, faction.id())
                && ForeignWorld.tradePopulation(data, faction.id()) <= count) return false;
        if (!wanderer && (!extraVisit || faction.personId().equals(invited))) {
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
        UUID namedId = extraVisit ? invited : faction.personId();
        var actualTraveler = data.world.people.get(namedId);
        boolean isLeader = namedId != null && namedId.equals(faction.personId());
        if (extraVisit && !PersonalJourneys.eligible(data,route.factionId(),namedId,nowDay)) return false;
        boolean sendNamed = extraVisit || !ForeignWorld.absent(data,faction.id()) && (exile
                || !ForeignWorld.hasProfile(data,faction.id()) || data.world.residents(faction.id()).stream().anyMatch(p->!data.visiting(p.id)));
        if(!exile && ForeignWorld.hasProfile(data,faction.id())
                && count-(sendNamed?1:0)>Migrants.ordinary(data,faction.id()))return false;
        CompoundTag namedArchive = !sendNamed ? null : isLeader ? faction.person() : actualTraveler.archive;
        UUID visitId = UUID.randomUUID();
        List<Resident> party = new ArrayList<>();
        Map<UUID, Boolean> roster = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            boolean named = i==0 && sendNamed;
            Resident guest = newResident(level, positions.get(i), named ? namedArchive : null);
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
        long endsAt = now + DAY * (extraVisit ? com.bmf.bmfstown.config.Config.FOREIGN_PERSONAL_DAYS.get()
                : com.bmf.bmfstown.config.Config.FOREIGN_CARAVAN_DAYS.get());
        data.visits.put(visitId, new ForeignVisitsData.Visit(visitId, route, endsAt, roster));
        if (extraVisit) {
            data.namedTravelers.put(visitId,namedId);
            data.journeys.arrive(visitId,namedId,host.id());
        }
        if (exile) data.receivedExiles.add(faction.id());
        if (annual) {
            var completed = data.pendingAppointment(route);
            ForeignCalendar.Key completedKey;
            if (completed != null) {
                completedKey = completed.key();
                data.calendar.put(completedKey, new ForeignCalendar.Appointment(completedKey,
                        completed.season(), completed.dayOfSeason(), completed.startDay(), completed.endDay(),
                        completed.due(), ForeignCalendar.State.ARRIVED, completed.legacy()));
            } else {
                int year = ForeignCalendar.yearOf(epoch, nowDay);
                completedKey = new ForeignCalendar.Key(host.id(), route.factionId(), year);
                ForeignCalendar.Window w = new ForeignCalendar.Window(year,
                        ForeignCalendar.seasonOfDay(epoch, nowDay),
                        ForeignCalendar.dayOfYear(epoch, nowDay) % ForeignCalendar.DAYS_PER_SEASON,
                        nowDay, nowDay + 1);
                data.calendar.put(completedKey, new ForeignCalendar.Appointment(completedKey,
                        w.season(), w.dayOfSeason(), w.startDay(), w.endDay(),
                        data.nextVisit.getOrDefault(route, now), ForeignCalendar.State.ARRIVED, true));
            }
            data.markCompleted(route, completedKey.year());
            ForeignCalendar.Window w = nextWindow(data, epoch, route.factionId(), host.id(),
                    completedKey.year() + 1, nowDay + 1);
            ForeignCalendar.Key nextKey = new ForeignCalendar.Key(host.id(), route.factionId(), w.year());
            data.calendar.put(nextKey, new ForeignCalendar.Appointment(nextKey, w.season(), w.dayOfSeason(),
                    w.startDay(), w.endDay(), w.startTick(), ForeignCalendar.State.SCHEDULED, false));
            data.nextVisit.put(route, w.startTick());
        }
        if (!wanderer) ForeignWorld.arrival(data, host.id(), faction.id(), visitId, now);
        if (data == ForeignVisitsData.get(level)) {
            for (Resident guest : party) GuestStay.afterArrival(level, guest, host, route.factionId());
        }
        if (roster.containsValue(true)) {
            FriendLosses.claim(level, party.getFirst());
        }
        if (annual && data == ForeignVisitsData.get(level) && ForeignWorld.hasProfile(data, faction.id())) {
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
        UUID person = Boolean.TRUE.equals(roster.get(leader)) ? namedId : leader;
        List<Chronicle.Guest> guests = new ArrayList<>();
        for (Resident guest : party) {
            UUID id = guest == party.getFirst() ? person : guest.getUUID();
            com.bmf.bmfstown.chronicle.HistoryNames.arrived(level, id, guest);
            guests.add(new Chronicle.Guest(id, guest.getName().getString()));
        }
        String visitLabel = wanderer ? "流浪者" : faction.name() + (exile ? "的流亡者"
                : annual ? "商队" : extraVisit ? "的独行访客" : "的访客");
        String arrivalKind = wanderer ? "arrival_wanderer" : exile ? "arrival_exile"
                : annual ? "arrival_annual" : extraVisit ? "arrival_extra" : "arrival_guest";
        Chronicle.addLocalizedNamed(level, host.id(), "visit:" + visitId, "外交",
                visitLabel + "抵达「" + host.name() + "」，来客：" + String.join("、", memberNames),
                person, memberNames.getFirst(), null, "", guests, "chronicle.bmfstown.foreign." + arrivalKind,
                java.util.stream.Stream.concat(java.util.stream.Stream.of(wanderer ? "" : faction.name(), host.name()),
                        memberNames.stream()).toList());
        return true;
    }

    private static void markLandingFailed(ForeignVisitsData data, Town host,
                                          ForeignVisitsData.Route route, long now, long epoch, long nowDay) {
        var appointment = data.pendingAppointment(route);
        if (appointment != null) {
            data.calendar.put(appointment.key(), new ForeignCalendar.Appointment(appointment.key(),
                    appointment.season(), appointment.dayOfSeason(), appointment.startDay(), appointment.endDay(),
                    appointment.due(), ForeignCalendar.State.LANDING_FAILED, appointment.legacy()));
            ForeignLocalChronicle.scheduleOutcome(data, route, appointment.key().year(), nowDay, false);
            data.setDirty();
            return;
        }
        Long projected = data.nextVisit.get(route);
        long due = projected != null ? projected : now;
        long dueDay = Math.floorDiv(due, DAY);
        int year = ForeignCalendar.yearOf(epoch, dueDay);
        ForeignCalendar.Key key = new ForeignCalendar.Key(host.id(), route.factionId(), year);
        if (data.completed(route, year)) return;
        var existing = data.calendar.get(key);
        if (existing != null && (existing.state() == ForeignCalendar.State.ARRIVED
                || existing.state() == ForeignCalendar.State.EXPIRED)) return;
        ForeignCalendar.Window w = new ForeignCalendar.Window(year,
                ForeignCalendar.seasonOfDay(epoch, dueDay),
                ForeignCalendar.dayOfYear(epoch, dueDay) % ForeignCalendar.DAYS_PER_SEASON,
                dueDay, dueDay + 1);
        data.calendar.put(key, new ForeignCalendar.Appointment(key, w.season(), w.dayOfSeason(),
                w.startDay(), w.endDay(), due, ForeignCalendar.State.LANDING_FAILED, true));
        ForeignLocalChronicle.scheduleOutcome(data, route, year, nowDay, false);
        data.setDirty();
    }

    private static BlockPos center(TownZone zone) {
        return new BlockPos(zone.min().getX() + (zone.max().getX() - zone.min().getX()) / 2,
                zone.min().getY(), zone.min().getZ() + (zone.max().getZ() - zone.min().getZ()) / 2);
    }

    /** With no public area, friends and peers may still call. Reuse the same checked ground
     * as plaza reception, near an actual in-town player; never materialize inside a home. */
    private static List<BlockPos> personalLanding(ServerLevel level,Town host) {
        for(var player:level.players()) {
            var near=player.blockPosition();
            if(player.isSpectator() || !host.containsEntity(near))continue;
            for(BlockPos col:BlockPos.spiralAround(near,8,Direction.EAST,Direction.SOUTH)) {
                if(!level.hasChunkAt(col))continue;
                for(int dy:new int[]{0,1,-1,2,-2}) {
                    var pos=col.offset(0,dy,0).immutable();
                    if(host.containsEntity(pos) && host.zones(TownWandMode.HOUSING).stream().noneMatch(z->z.contains(pos) || z.contains(pos.below()))
                            && safeLanding(level,pos)) return List.of(pos);
                }
            }
        }
        return List.of();
    }

    private static boolean safeLanding(ServerLevel level,BlockPos feet) {
        var floor=feet.below();
        return GuestStay.safeFloor(level,floor) && level.getBlockState(floor).isFaceSturdy(level,floor,Direction.UP)
                && level.isEmptyBlock(feet) && level.isEmptyBlock(feet.above())
                && level.getEntities(null,new AABB(feet).expandTowards(0,1,0)).isEmpty();
    }

    static List<BlockPos> spawnPositions(ServerLevel level, Town host, int count) {
        return spawnPositions(level,host,count,host.zones(TownWandMode.PLAZA));
    }
    private static List<BlockPos> spawnPositions(ServerLevel level,Town host,int count,List<TownZone> zones) {
        for (TownZone zone : zones) {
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
                    if (safeLanding(level,feet)) {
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
                && activeVisit(ForeignVisitsData.get(level),guest)==null) {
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
        return data.visitingPerson(visit);
    }

    /** 只查真实在场的本人，不加载区块。 */
    public static Resident visitingFriend(ServerLevel level, UUID host, UUID person) {
        var data = ForeignVisitsData.get(level);
        for (var visit : data.visits.values()) {
            if (!host.equals(visit.route().townId())) continue;
            var faction = data.factions.get(visit.route().factionId());
            if (faction == null || !person.equals(data.visitingPerson(visit))) continue;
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
        if (guest.getPersistentData().getCompound(GuestStay.KEY).getBoolean("SettlementDeclined")) return false;
        return WANDERER.equals(faction) || personId(guest) != null
                && (ForeignWorld.extinct(data, faction) || data.journeys.offered(guest.getIdentity().foreignVisitId()));
    }

    public static boolean declineSettlement(ServerPlayer player,Resident guest){
        if(!canSettle(guest) || !authorized(player,host(guest)) || player.level()!=guest.level()
                || !player.isCloseEnough(guest,8.0D) || player.serverLevel().getEntity(guest.getUUID())!=guest)return false;
        var state=guest.getPersistentData().getCompound(GuestStay.KEY);
        state.putBoolean("SettlementDeclined",true);guest.getPersistentData().put(GuestStay.KEY,state);
        var d=ForeignVisitsData.get(player.serverLevel());
        var stay=d.journeys.active.get(guest.getIdentity().foreignVisitId());
        if(stay!=null){stay.offered=false;stay.decided=true;d.setDirty();}
        return true;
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
            if (!GuestStay.beforeSettlement(level,guest)) return false;
            local = newResident(level, guest.blockPosition(), archive(guest));
            if (local == null) return false;
            local.setUUID(id);
            local.getIdentity().endForeignVisit();
            var actor=data.world.people.get(id);
            var home=data.world.places.get(visit.route().factionId());
            UUID birth=actor!=null?actor.origin:home!=null?home.leaderOrigin:null;
            if(birth!=null)local.getIdentity().recordOrigin(birth,data.world.name(data,birth,""));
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
        ForeignLocalChronicle.settlement(level, town, visit, local);
        if(id!=null)data.personalBookings.remove(id);
        data.returnMember(visit, guest.getUUID(), id==null?null:archive(guest), false, false);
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
            GuestStay.beforeReturn(level,guest);
            GuestStay.release(guest);
            CompoundTag updated = Boolean.TRUE.equals(visit.remaining().get(guest.getUUID())) ? archive(guest) : null;
            data.returnMember(visit, guest.getUUID(), updated, false);
            guest.discard();
        } else if (guest.tickCount % 20 == 0) {
            data.journeys.observe(data,level,host,visit,guest,now);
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
                GuestStay.beforeDeparture(level,guest);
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
                    UUID id = data.visitingPerson(visit);
                    if (Boolean.TRUE.equals(visit.remaining().get(member)) && id != null) {
                        var f = data.factions.get(visit.route().factionId());
                        var record = data.world.people.get(id);
                        CompoundTag archive = f != null && id.equals(f.personId()) ? f.person() : record == null ? null : record.archive;
                        if (archive != null && GuestStay.requiresPhysicalReturn(archive)) continue;
                    }
                    // Unloaded visitors without physical custody can complete return from their last checkpoint.
                    data.returnMember(visit, member, null, loadedGuest(level, member) instanceof Resident);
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
