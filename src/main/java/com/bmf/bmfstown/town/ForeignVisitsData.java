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

    final Map<UUID, Faction> factions = new LinkedHashMap<>();
    final Map<Route, Long> nextVisit = new LinkedHashMap<>();
    final Map<UUID, Visit> visits = new LinkedHashMap<>();
    final ForeignWorld world = new ForeignWorld();
    final Map<UUID, Long> hostDue = new LinkedHashMap<>();
    final Map<UUID, Integer> alerts = new LinkedHashMap<>();
    final java.util.Set<UUID> libraries = new java.util.HashSet<>();
    long nextFounding = Long.MIN_VALUE;
    long lastClock = Long.MIN_VALUE;

    public static ForeignVisitsData get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(
                new Factory<>(ForeignVisitsData::new, ForeignVisitsData::load), NAME);
    }

    // 本趟的普通队员只有自身 UUID；具名者必须按出访单关联长期身份。未登记时不可猜。
    public UUID historyId(com.bmf.bmfstown.entity.Resident guest) {
        Visit visit = visits.get(guest.getIdentity().foreignVisitId());
        Boolean named = visit == null ? null : visit.remaining().get(guest.getUUID());
        if (named == null) return null;
        if (!named) return guest.getUUID();
        Faction faction = factions.get(visit.route().factionId());
        return faction == null ? null : faction.personId();
    }

    // 旧档离场者按已保存的长期编号查档。首次查询建立反向索引，其后不随历史行数扫描。
    private final Map<UUID, UUID> byPerson = new LinkedHashMap<>();

    void invalidatePersonIndex() {
        byPerson.clear();
    }

    public String archivedName(UUID person, HolderLookup.Provider registries) {
        var archived = world.people.get(person);
        if (archived != null) return archived.name.isBlank() ? null : archived.name;
        if (byPerson.size() != factions.size()) {
            byPerson.clear();
            factions.values().forEach(f -> byPerson.put(f.personId(), f.id()));
        }
        Faction faction = factions.get(byPerson.get(person));
        if (faction == null || !person.equals(faction.personId())) return null;
        String json = faction.person().getString("CustomName");
        if (json.isBlank()) return null;
        try {
            var name = net.minecraft.network.chat.Component.Serializer.fromJson(json, registries);
            return name == null ? null : name.getString();
        } catch (RuntimeException malformed) {
            return null;
        }
    }

    /** 时间回拨后平移剩余等待，避免先前的预约和离场日期被卡在未来。 */
    void observeTime(long now) {
        if (this.lastClock != Long.MIN_VALUE && now < this.lastClock) {
            long delta = now - this.lastClock;
            this.hostDue.replaceAll((host, due) -> due + delta);
            this.nextVisit.replaceAll((route, due) -> due + delta);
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
        return world.returning.values().stream().anyMatch(r -> factionId.equals(r.contract().faction()) && r.contract().person() != null)
                || (place != null && place.expeditionPerson != null) || this.visits.values().stream().anyMatch(
                visit -> visit.route().factionId().equals(factionId) && visit.remaining().containsValue(true));
    }

    void returnMember(Visit visit, UUID entityId, CompoundTag archive, boolean died) {
        Boolean named = visit.remaining().remove(entityId);
        if (named == null) {
            return;
        }
        if (named) {
            Faction faction = this.factions.get(visit.route().factionId());
            if (faction != null) {
                this.factions.put(faction.id(), new Faction(faction.id(), faction.name(), faction.personId(),
                        archive == null ? faction.person() : archive, died));
                ForeignWorld.returned(this, visit, died, lastClock);
                var place = world.places.get(faction.id());
                if (place != null && (died || place.settled)) world.replaceLeader(this, place);
            }
        }
        if (!named && died && !ForeignVisits.WANDERER.equals(visit.route().factionId())) {
            ForeignWorld.nativeCasualty(this, visit.route().factionId(), entityId);
        }
        if (visit.remaining().isEmpty()) {
            this.visits.remove(visit.id());
        }
        setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag root, HolderLookup.Provider registries) {
        world.save(root);
        ListTag hosts = new ListTag();
        var ids = new java.util.LinkedHashSet<>(hostDue.keySet());
        ids.addAll(libraries);
        ids.addAll(alerts.keySet());
        for (UUID id : ids) {
            CompoundTag entry = new CompoundTag();
            entry.putUUID("Host", id);
            if (hostDue.containsKey(id)) entry.putLong("Next", hostDue.get(id));
            if (alerts.containsKey(id)) entry.putInt("Warning", alerts.get(id));
            if (libraries.contains(id)) entry.putBoolean("Library", true);
            hosts.add(entry);
        }
        root.put("Receptions", hosts);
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
        ListTag routesTag = new ListTag();
        this.nextVisit.forEach((route, due) -> {
            CompoundTag entry = saveRoute(route);
            entry.putLong("Due", due);
            routesTag.add(entry);
        });
        root.put("Routes", routesTag);
        ListTag visitsTag = new ListTag();
        for (Visit visit : this.visits.values()) {
            CompoundTag entry = saveRoute(visit.route());
            entry.putUUID("Id", visit.id());
            entry.putLong("EndsAt", visit.endsAt());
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
            }
        }
        for (Tag item : root.getList("Receptions", Tag.TAG_COMPOUND)) {
            CompoundTag entry = (CompoundTag) item;
            if (!entry.hasUUID("Host")) continue;
            UUID host = entry.getUUID("Host");
            if (entry.contains("Next")) data.hostDue.put(host, entry.getLong("Next"));
            if (entry.contains("Warning")) data.alerts.put(host, Math.max(-1, entry.getInt("Warning")));
            if (entry.getBoolean("Library")) data.libraries.add(host);
        }
        data.world.load(root);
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
