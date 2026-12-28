package com.bmf.bmfstown.town;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** 外镇名册与来访单，挂在主世界的独立存档。 */
public final class ForeignVisitsData extends SavedData {
    private static final String NAME = "bmfstown_foreign_visits";

    record Faction(UUID id, String name, UUID personId, CompoundTag person, boolean deceased) {}
    record Route(UUID factionId, UUID townId) {}
    record Visit(UUID id, Route route, long endsAt, Map<UUID, Boolean> remaining) {}
    final java.util.Set<UUID> survivingReturns = new java.util.HashSet<>();

    final Map<UUID, Faction> factions = new LinkedHashMap<>();
    final Map<Route, Long> nextVisit = new LinkedHashMap<>();
    final Map<ForeignCalendar.Key, ForeignCalendar.Appointment> calendar = new LinkedHashMap<>();
    final Map<UUID, Long> wandererDue = new LinkedHashMap<>();
    final Map<Route, Long> exileDue = new LinkedHashMap<>();
    final Map<Route, Long> extraDue = new LinkedHashMap<>();
    final Map<Route, Integer> completedYear = new LinkedHashMap<>();
    final Map<UUID, Visit> visits = new LinkedHashMap<>();
    // The archive belongs to the person, the physical entity to one dated visit.
    final Map<UUID, UUID> namedTravelers = new LinkedHashMap<>();
    final Map<UUID, PersonalJourneys.Booking> personalBookings = new LinkedHashMap<>();
    final Map<UUID, Long> soloCheckedDay = new LinkedHashMap<>();
    final java.util.Set<UUID> receivedExiles = new java.util.HashSet<>();
    UUID visitingPerson(Visit visit) {
        if (visit == null || !visit.remaining().containsValue(true)) return null;
        UUID explicit = namedTravelers.get(visit.id());
        if (explicit != null) return explicit;
        Faction faction = factions.get(visit.route().factionId());
        return faction == null ? null : faction.personId();
    }

    boolean visiting(UUID person) {
        return person != null && visits.values().stream().anyMatch(v -> person.equals(visitingPerson(v)));
    }

    final JourneyHistory journeys = new JourneyHistory();
    final ForeignWorld world = new ForeignWorld();
    final Map<UUID, Long> hostDue = new LinkedHashMap<>();
    final Map<UUID, Integer> alerts = new LinkedHashMap<>();
    final java.util.Set<UUID> libraries = new java.util.HashSet<>();
    long nextFounding = Long.MIN_VALUE;
    long lastClock = Long.MIN_VALUE;

    transient ServerLevel chronicleLevel;

    public static ForeignVisitsData get(ServerLevel level) {
        ServerLevel overworld = level.getServer().overworld();
        ForeignVisitsData data = overworld.getDataStorage().computeIfAbsent(
                new Factory<>(ForeignVisitsData::new, ForeignVisitsData::load), NAME);
        data.chronicleLevel = overworld;
        return data;
    }

    // 本趟的普通队员只有自身 UUID；具名者必须按出访单关联长期身份。未登记时不可猜。
    public UUID historyId(com.bmf.bmfstown.entity.Resident guest) {
        Visit visit = visits.get(guest.getIdentity().foreignVisitId());
        Boolean named = visit == null ? null : visit.remaining().get(guest.getUUID());
        if (named == null) return null;
        if (!named) return guest.getUUID();
        return visitingPerson(visit);
    }

    // 旧档离场者按已保存的长期编号查档。首次查询建立反向索引，其后不随历史行数扫描。
    private final Map<UUID, UUID> byPerson = new LinkedHashMap<>();

    void invalidatePersonIndex() {
        byPerson.clear();
    }

    public String archivedName(UUID person, HolderLookup.Provider registries) {
        var archived = world.people.get(person);
        if (archived != null) return archived.name.isBlank() ? null : archived.name;
        String former = world.intelligence.formerName(person);
        if (former != null) return former;
        if (byPerson.size() != factions.size()) {
            byPerson.clear();
            factions.values().forEach(f -> byPerson.put(f.personId(), f.id()));
        }
        Faction faction = factions.get(byPerson.get(person));
        if (faction == null || !person.equals(faction.personId())) return null;
        return archivedName(faction.person(), registries);
    }

    static String archivedName(CompoundTag archive, HolderLookup.Provider registries) {
        String json = archive.getString("CustomName");
        if (json.isBlank()) return null;
        try {
            var name = net.minecraft.network.chat.Component.Serializer.fromJson(json, registries);
            return name == null ? null : name.getString();
        } catch (RuntimeException malformed) {
            return null;
        }
    }

    int completedYear(Route route) {
        Integer year = this.completedYear.get(route);
        return year == null ? Integer.MIN_VALUE : year;
    }

    boolean completed(Route route, int year) {
        return year <= completedYear(route);
    }

    void markCompleted(Route route, int year) {
        int high = Math.max(completedYear(route), year);
        Integer previous = this.completedYear.put(route, high);
        boolean changed = previous == null || previous != high;
        if (this.calendar.entrySet().removeIf(entry -> {
            ForeignCalendar.Key key = entry.getKey();
            ForeignCalendar.State state = entry.getValue().state();
            return key.hostId().equals(route.townId()) && key.sourceId().equals(route.factionId())
                    && (state == ForeignCalendar.State.ARRIVED || state == ForeignCalendar.State.EXPIRED)
                    && key.year() < high;
        })) changed = true;
        if (changed) setDirty();
    }

    ForeignCalendar.Appointment pendingAppointment(Route route) {
        Long projected = this.nextVisit.get(route);
        ForeignCalendar.Appointment fallback = null;
        for (var appointment : this.calendar.values()) {
            if (!appointment.pending()
                    || !appointment.key().hostId().equals(route.townId())
                    || !appointment.key().sourceId().equals(route.factionId())) continue;
            if (projected != null && appointment.due() == projected) return appointment;
            if (fallback == null || appointment.key().year() < fallback.key().year()) fallback = appointment;
        }
        return fallback;
    }

    Route extraRoute(UUID hostId) {
        for (var route : this.extraDue.keySet()) {
            if (route.townId().equals(hostId)) return route;
        }
        return null;
    }

    /** 时间回拨后平移剩余等待，避免先前的预约和离场日期被卡在未来。 */
    void observeTime(long now) {
        if (this.lastClock != Long.MIN_VALUE && now < this.lastClock) {
            long delta = now - this.lastClock;
            long shiftedDay=Math.floorDiv(now,ForeignVisits.DAY)-Math.floorDiv(lastClock,ForeignVisits.DAY);
            journeys.readyDay.replaceAll((id,d)->d+shiftedDay);
            soloCheckedDay.replaceAll((id,d)->d+shiftedDay);
            this.hostDue.replaceAll((host, due) -> due + delta);
            this.wandererDue.replaceAll((host, due) -> due + delta);
            this.exileDue.replaceAll((route, due) -> due + delta);
            this.extraDue.replaceAll((route, due) -> due + delta);
            var shiftedNext = new LinkedHashMap<Route, Long>();
            for (var entry : this.nextVisit.entrySet()) {
                var appointment = pendingAppointment(entry.getKey());
                shiftedNext.put(entry.getKey(), appointment != null && !appointment.legacy()
                        ? entry.getValue() : entry.getValue() + delta);
            }
            this.nextVisit.clear();
            this.nextVisit.putAll(shiftedNext);
            if (!this.calendar.isEmpty()) {
                var shiftedCalendar = new LinkedHashMap<ForeignCalendar.Key, ForeignCalendar.Appointment>();
                long shiftDays = Math.floorDiv(delta, ForeignCalendar.DAY);
                for (var entry : this.calendar.entrySet()) {
                    var appointment = entry.getValue();
                    if (appointment.legacy() && appointment.pending()) {
                        shiftedCalendar.put(entry.getKey(), new ForeignCalendar.Appointment(
                                appointment.key(), appointment.season(), appointment.dayOfSeason(),
                                appointment.startDay() + shiftDays, appointment.endDay() + shiftDays,
                                appointment.due() + delta, appointment.state(), true));
                    } else {
                        shiftedCalendar.put(entry.getKey(), appointment);
                    }
                }
                this.calendar.clear();
                this.calendar.putAll(shiftedCalendar);
            }
            this.visits.replaceAll((id, visit) -> new Visit(
                    id, visit.route(), visit.endsAt() + delta, visit.remaining()));
            if (this.nextFounding != Long.MIN_VALUE) {
                this.nextFounding += delta;
            }
            setDirty();
        }
        this.lastClock = now;
    }

    void checkpoint(Visit visit, CompoundTag archive) {
        Faction faction = this.factions.get(visit.route().factionId());
        UUID id = visitingPerson(visit);
        if (archive != null && faction != null && id != null && !id.equals(faction.personId())) {
            var record = world.people.get(id);
            if (record != null) {
                for (String key : java.util.List.copyOf(record.archive.getAllKeys())) record.archive.remove(key);
                record.archive.merge(archive);
                setDirty();
            }
            return;
        }
        if (faction != null && archive != null) {
            this.factions.put(faction.id(), new Faction(faction.id(), faction.name(), faction.personId(),
                    archive, faction.deceased()));
            setDirty();
        }
    }

    boolean hostHasVisitors(UUID townId, long now) {
        return this.visits.values().stream().anyMatch(
                visit -> visit.route().townId().equals(townId) && now < visit.endsAt());
    }

    boolean personIsAway(UUID factionId) {
        var place = world.places.get(factionId);
        Faction f = factions.get(factionId);
        UUID leader = f == null ? null : f.personId();
        return world.returning.values().stream().anyMatch(r -> factionId.equals(r.contract().faction()) && r.contract().person() != null)
                || (place != null && place.expeditionPerson != null) || this.visits.values().stream().anyMatch(
                visit -> leader != null && visit.route().factionId().equals(factionId) && leader.equals(visitingPerson(visit)));
    }

    void returnMember(Visit visit, UUID entityId, CompoundTag archive, boolean died) {
        returnMember(visit, entityId, archive, died, !died);
    }

    void returnMember(Visit visit, UUID entityId, CompoundTag archive, boolean died, boolean returning) {
        UUID traveler = visitingPerson(visit);
        Boolean named = visit.remaining().remove(entityId);
        if (named == null) {
            return;
        }
        if (named) {
            long time=chronicleLevel==null?lastClock:chronicleLevel.getDayTime();
            journeys.returned(visit.id(),traveler,Math.floorDiv(time==Long.MIN_VALUE?visit.endsAt():time,ForeignVisits.DAY),died || !returning);
        }
        if (returning && !died) survivingReturns.add(visit.id());
        if (named) {
            Faction faction = this.factions.get(visit.route().factionId());
            var local = traveler == null || faction == null || traveler.equals(faction.personId()) ? null : world.people.get(traveler);
            if (local != null) {
                if (archive != null) {
                    for (String key : java.util.List.copyOf(local.archive.getAllKeys())) local.archive.remove(key);
                    local.archive.merge(archive);
                }
                long time = chronicleLevel == null ? lastClock : chronicleLevel.getDayTime();
                long day = Math.floorDiv(time == Long.MIN_VALUE ? visit.endsAt() : time, ForeignVisits.DAY);
                var home = world.places.get(faction.id());
                if (home != null && !home.fallen) local.lastMonth = Math.max(local.lastMonth, ForeignWorld.monthOf(home, day));
                if (died || !returning || home == null || home.fallen) {
                    if ((died || !returning) && home != null && !home.fallen && faction.id().equals(local.home)) ForeignWorld.decrement(home);
                    local.home = null;
                    if (!returning && !died) ForeignIntelligence.remember(this,visit.route().townId(),traveler,ForeignIntelligence.SETTLED,day);
                    local.seekingRefuge = returning && !died && home != null && home.fallen;
                    if (local.seekingRefuge) { local.refugeDimension=home.geo.dimension(); local.refugeX=home.geo.x(); local.refugeZ=home.geo.z(); }
                }
                String kind = died ? "death" : !returning ? "settled" : local.seekingRefuge ? "exile" : "return";
                world.note(this, kind, day, faction.id(), visit.route().townId(), traveler, visit.id(), 0);
            } else if (faction != null && (traveler == null || faction.personId().equals(traveler))) {
                this.factions.put(faction.id(), new Faction(faction.id(), faction.name(), faction.personId(),
                        archive == null ? faction.person() : archive, died));
                // Entity ticks can precede the clock observer after a sleep or time jump.
                long eventTime = chronicleLevel != null ? chronicleLevel.getDayTime() : lastClock;
                ForeignWorld.returned(this, visit, died, eventTime);
                var place = world.places.get(faction.id());
                if (place != null && (died || place.settled)) world.replaceLeader(this, place);
            }
        }
        if (!named && died && !ForeignVisits.WANDERER.equals(visit.route().factionId())) {
            ForeignWorld.nativeCasualty(this, visit.route().factionId(), entityId);
        }
        if (visit.remaining().isEmpty()) {
            UUID source = visit.route().factionId();
            boolean survived = survivingReturns.remove(visit.id());
            ForeignCommerce.homecoming(this, visit, !survived, world.places.get(source), factions.get(source));
            ForeignLocalChronicle.completedVisit(this, visit, survived);
            this.visits.remove(visit.id());
            namedTravelers.remove(visit.id());
        }
        setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag root, HolderLookup.Provider registries) {
        world.save(root);
        journeys.save(root);
        ListTag hosts = new ListTag();
        var ids = new java.util.LinkedHashSet<>(hostDue.keySet());
        ids.addAll(libraries);
        ids.addAll(soloCheckedDay.keySet());
        ids.addAll(alerts.keySet());
        for (UUID id : ids) {
            CompoundTag entry = new CompoundTag();
            entry.putUUID("Host", id);
            if (hostDue.containsKey(id)) entry.putLong("Next", hostDue.get(id));
            if (soloCheckedDay.containsKey(id)) entry.putLong("LastPersonalDay", soloCheckedDay.get(id));
            if (alerts.containsKey(id)) entry.putInt("Warning", alerts.get(id));
            if (libraries.contains(id)) entry.putBoolean("Library", true);
            hosts.add(entry);
        }
        root.put("Receptions", hosts);
        ListTag bookings = new ListTag();
        for (var b:personalBookings.values()) {
            CompoundTag row=new CompoundTag();
            row.putUUID("Person",b.person()); row.putUUID("Source",b.source()); row.putUUID("Host",b.host());
            row.putLong("Day",b.day()); bookings.add(row);
        }
        root.put("PersonalBookings",bookings);
        root.putLong("NextFounding", this.nextFounding);
        root.putLong("LastClock", this.lastClock);
        ListTag factionsTag = new ListTag();
        for (Faction faction : this.factions.values()) {
            CompoundTag entry = new CompoundTag();
            entry.putUUID("Id", faction.id());
            entry.putString("Name", faction.name());
            entry.putUUID("PersonId", faction.personId());
            entry.put("Person", faction.person());
            entry.putBoolean("Deceased", faction.deceased());
            factionsTag.add(entry);
        }
        root.put("Factions", factionsTag);
        ListTag received = new ListTag();
        for (UUID id : receivedExiles) {
            CompoundTag arrival = new CompoundTag(); arrival.putUUID("Source", id); received.add(arrival);
        }
        root.put("ReceivedExiles", received);
        ListTag routesTag = new ListTag();
        this.nextVisit.forEach((route, due) -> {
            CompoundTag entry = saveRoute(route);
            entry.putLong("Due", due);
            routesTag.add(entry);
        });
        root.put("Routes", routesTag);
        ListTag calendarTag = new ListTag();
        for (ForeignCalendar.Appointment appointment : this.calendar.values()) {
            CompoundTag entry = new CompoundTag();
            entry.putUUID("Host", appointment.key().hostId());
            entry.putUUID("Source", appointment.key().sourceId());
            entry.putInt("Year", appointment.key().year());
            entry.putInt("Season", appointment.season());
            entry.putInt("Day", appointment.dayOfSeason());
            entry.putLong("StartDay", appointment.startDay());
            entry.putLong("EndDay", appointment.endDay());
            entry.putLong("Due", appointment.due());
            entry.putString("State", appointment.state().name());
            entry.putBoolean("Legacy", appointment.legacy());
            calendarTag.add(entry);
        }
        root.put("Calendar", calendarTag);
        ListTag completedTag = new ListTag();
        this.completedYear.forEach((route, year) -> {
            CompoundTag entry = saveRoute(route);
            entry.putInt("Year", year);
            completedTag.add(entry);
        });
        root.put("Completed", completedTag);
        ListTag exilesTag = new ListTag();
        this.exileDue.forEach((route, due) -> {
            CompoundTag entry = saveRoute(route);
            entry.putLong("Due", due);
            exilesTag.add(entry);
        });
        root.put("Exiles", exilesTag);
        ListTag extrasTag = new ListTag();
        this.extraDue.forEach((route, due) -> {
            CompoundTag entry = saveRoute(route);
            entry.putLong("Due", due);
            extrasTag.add(entry);
        });
        root.put("Extras", extrasTag);
        ListTag wanderersTag = new ListTag();
        this.wandererDue.forEach((host, due) -> {
            CompoundTag entry = new CompoundTag();
            entry.putUUID("Host", host);
            entry.putLong("Due", due);
            wanderersTag.add(entry);
        });
        root.put("Wanderers", wanderersTag);
        ListTag visitsTag = new ListTag();
        for (Visit visit : this.visits.values()) {
            CompoundTag entry = saveRoute(visit.route());
            entry.putUUID("Id", visit.id());
            entry.putLong("EndsAt", visit.endsAt());
            UUID traveler = namedTravelers.get(visit.id());
            if (traveler != null) entry.putUUID("Traveler", traveler);
            entry.putBoolean("SurvivingReturn", survivingReturns.contains(visit.id()));
            ListTag members = new ListTag();
            visit.remaining().forEach((id, named) -> {
                CompoundTag member = new CompoundTag();
                member.putUUID("Entity", id);
                member.putBoolean("Named", named);
                members.add(member);
            });
            entry.put("Members", members);
            visitsTag.add(entry);
        }
        root.put("Visits", visitsTag);
        return root;
    }

    private static CompoundTag saveRoute(Route route) {
        CompoundTag entry = new CompoundTag();
        entry.putUUID("Faction", route.factionId());
        entry.putUUID("Town", route.townId());
        return entry;
    }

    private static Route loadRoute(CompoundTag tag) {
        return tag.hasUUID("Faction") && tag.hasUUID("Town")
                ? new Route(tag.getUUID("Faction"), tag.getUUID("Town")) : null;
    }

    public static ForeignVisitsData load(CompoundTag root, HolderLookup.Provider registries) {
        ForeignVisitsData data = new ForeignVisitsData();
        data.nextFounding = root.contains("NextFounding") ? root.getLong("NextFounding") : Long.MIN_VALUE;
        data.journeys.load(root);
        data.lastClock = root.contains("LastClock") ? root.getLong("LastClock") : Long.MIN_VALUE;
        for (Tag item : root.getList("Factions", Tag.TAG_COMPOUND)) {
            CompoundTag tag = (CompoundTag) item;
            if (tag.hasUUID("Id") && tag.hasUUID("PersonId") && tag.contains("Person", Tag.TAG_COMPOUND)) {
                UUID id = tag.getUUID("Id");
                data.factions.put(id, new Faction(id, tag.getString("Name"), tag.getUUID("PersonId"),
                        tag.getCompound("Person"), tag.getBoolean("Deceased")));
            }
        }
        for (Tag item : root.getList("Routes", Tag.TAG_COMPOUND)) {
            CompoundTag tag = (CompoundTag) item;
            Route route = loadRoute(tag);
            if (route != null && data.factions.containsKey(route.factionId())) {
                data.nextVisit.put(route, tag.getLong("Due"));
            }
        }
        for (Tag item : root.getList("Calendar", Tag.TAG_COMPOUND)) {
            CompoundTag tag = (CompoundTag) item;
            if (!tag.hasUUID("Host") || !tag.hasUUID("Source")) continue;
            try {
                ForeignCalendar.State state = ForeignCalendar.State.valueOf(tag.getString("State"));
                ForeignCalendar.Key key = new ForeignCalendar.Key(
                        tag.getUUID("Host"), tag.getUUID("Source"), tag.getInt("Year"));
                data.calendar.put(key, new ForeignCalendar.Appointment(key,
                        tag.getInt("Season"), tag.getInt("Day"),
                        tag.getLong("StartDay"), tag.getLong("EndDay"),
                        tag.getLong("Due"), state, tag.getBoolean("Legacy")));
            } catch (IllegalArgumentException malformed) {
                // Ignore unknown or corrupt calendar rows without guessing a public reason.
            }
        }
        for (Tag item : root.getList("Completed", Tag.TAG_COMPOUND)) {
            CompoundTag tag = (CompoundTag) item;
            Route route = loadRoute(tag);
            if (route != null && data.factions.containsKey(route.factionId()) && tag.contains("Year")) {
                int year = tag.getInt("Year");
                data.completedYear.put(route, Math.max(data.completedYear(route), year));
            }
        }
        for (Tag item : root.getList("Exiles", Tag.TAG_COMPOUND)) {
            CompoundTag tag = (CompoundTag) item;
            Route route = loadRoute(tag);
            if (route != null && data.factions.containsKey(route.factionId()) && tag.contains("Due")) {
                data.exileDue.put(route, tag.getLong("Due"));
            }
        }
        for (Tag item : root.getList("Extras", Tag.TAG_COMPOUND)) {
            CompoundTag tag = (CompoundTag) item;
            Route route = loadRoute(tag);
            if (route != null && data.factions.containsKey(route.factionId()) && tag.contains("Due")) {
                data.extraDue.put(route, tag.getLong("Due"));
            }
        }
        for (Tag item : root.getList("Wanderers", Tag.TAG_COMPOUND)) {
            CompoundTag tag = (CompoundTag) item;
            if (tag.hasUUID("Host") && tag.contains("Due")) {
                data.wandererDue.put(tag.getUUID("Host"), tag.getLong("Due"));
            }
        }
        // Old saves kept every terminal calendar row. Keep only each route's high-water mark
        // plus at most its newest terminal row, so rollback deduplication and bounded storage agree.
        for (var entry : data.calendar.entrySet()) {
            var appointment = entry.getValue();
            if (appointment.state() == ForeignCalendar.State.ARRIVED
                    || appointment.state() == ForeignCalendar.State.EXPIRED) {
                Route route = new Route(appointment.key().sourceId(), appointment.key().hostId());
                if (data.factions.containsKey(route.factionId())) {
                    data.completedYear.put(route, Math.max(data.completedYear(route), appointment.key().year()));
                }
            }
        }
        data.calendar.entrySet().removeIf(entry -> {
            var key = entry.getKey();
            var state = entry.getValue().state();
            if (state != ForeignCalendar.State.ARRIVED && state != ForeignCalendar.State.EXPIRED) return false;
            Route route = new Route(key.sourceId(), key.hostId());
            return key.year() < data.completedYear(route);
        });
        for (Tag item : root.getList("Visits", Tag.TAG_COMPOUND)) {
            CompoundTag tag = (CompoundTag) item;
            Route route = loadRoute(tag);
            if (route == null || !tag.hasUUID("Id") || (!data.factions.containsKey(route.factionId()) && !ForeignVisits.WANDERER.equals(route.factionId()))) {
                continue;
            }
            Map<UUID, Boolean> members = new LinkedHashMap<>();
            for (Tag memberTag : tag.getList("Members", Tag.TAG_COMPOUND)) {
                CompoundTag member = (CompoundTag) memberTag;
                if (member.hasUUID("Entity")) {
                    members.put(member.getUUID("Entity"), member.getBoolean("Named"));
                }
            }
            if (!members.isEmpty()) {
                UUID id = tag.getUUID("Id");
                data.visits.put(id, new Visit(id, route, tag.getLong("EndsAt"), members));
                if (tag.hasUUID("Traveler")) data.namedTravelers.put(id,tag.getUUID("Traveler"));
                if (tag.getBoolean("SurvivingReturn")) data.survivingReturns.add(id);
            }
        }
        for (Tag item : root.getList("Receptions", Tag.TAG_COMPOUND)) {
            CompoundTag entry = (CompoundTag) item;
            if (!entry.hasUUID("Host")) continue;
            UUID host = entry.getUUID("Host");
            if (entry.contains("LastPersonalDay")) data.soloCheckedDay.put(host,entry.getLong("LastPersonalDay"));
            if (entry.contains("Next")) data.hostDue.put(host, entry.getLong("Next"));
            if (entry.contains("Warning")) data.alerts.put(host, Math.max(-1, entry.getInt("Warning")));
            if (entry.getBoolean("Library")) data.libraries.add(host);
        }
        for (Tag t:root.getList("PersonalBookings",Tag.TAG_COMPOUND)) {
            CompoundTag row=(CompoundTag)t;
            if(row.hasUUID("Person") && row.hasUUID("Source") && row.hasUUID("Host")) {
                UUID person=row.getUUID("Person");
                data.personalBookings.put(person,new PersonalJourneys.Booking(person,row.getUUID("Source"),row.getUUID("Host"),row.getLong("Day")));
            }
        }
        for (Tag t : root.getList("ReceivedExiles",Tag.TAG_COMPOUND)) {
            CompoundTag row = (CompoundTag)t;
            if (row.hasUUID("Source")) data.receivedExiles.add(row.getUUID("Source"));
        }
        data.world.load(root);
        // Only dated receipts for this exact living leader, after the recorded fall, establish
        // a legacy refugee visit. A future scheduled exileDue did not mean anyone had arrived.
        if (!root.contains("ReceivedExiles")) {
            for (var place:data.world.places.values()) {
                var faction=data.factions.get(place.id);
                if(!place.fallen || faction==null || place.fallenDay<0)continue;
                if(data.world.history.forTown(place.id).stream().anyMatch(f ->
                        "arrival".equals(f.kind()) && f.day()>place.fallenDay && place.id.equals(f.from())
                        && faction.personId().equals(f.person()) && f.to()!=null && !data.factions.containsKey(f.to())))
                    data.receivedExiles.add(place.id);
            }
        }
        // Only actual visits and stored two-sided relations prove an old local town already met
        // a faction. Routes include prospective appointments and must not reveal undiscovered places.
        if (!root.getCompound("World").contains("Discovered")) {
            for (var visit : data.visits.values())
                ForeignWorld.markKnown(data, visit.route().townId(), visit.route().factionId(), Long.MIN_VALUE);
            for (var pair : data.world.relations.keySet()) {
                boolean a = data.factions.containsKey(pair.a()), b = data.factions.containsKey(pair.b());
                if (a != b) ForeignWorld.markKnown(data, a ? pair.b() : pair.a(), a ? pair.a() : pair.b(), Long.MIN_VALUE);
            }
            for (UUID faction : data.factions.keySet()) {
                for (var fact : data.world.history.forTown(faction)) {
                    UUID peer = faction.equals(fact.from()) ? fact.to() : fact.from();
                    if (peer != null && !data.factions.containsKey(peer)) {
                        if (switch (fact.kind()) {
                            case "arrival", "return", "death", "settled", "relation", "exile" -> true;
                            default -> false;
                        }) ForeignWorld.markKnown(data, peer, faction, Long.MIN_VALUE);
                    }
                }
            }
        }
        for (var person : data.world.people.values())
            if (com.bmf.bmfstown.entity.domain.TraitState.migrateRetiredArchive(person.archive, person.id)) data.setDirty();
        for (var faction : data.factions.values())
            if (com.bmf.bmfstown.entity.domain.TraitState.migrateRetiredArchive(faction.person(), faction.personId())) data.setDirty();
        return data;
    }
}
