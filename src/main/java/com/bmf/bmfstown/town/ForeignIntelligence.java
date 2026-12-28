package com.bmf.bmfstown.town;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 接待镇对远方人物的获知记录。获知与史实分开：本类只回答“谁被本镇认识、何时因何获知”，
 * 归属与生死每次读取时从当前外镇状态查询，不冻结认识时的快照。
 */
public final class ForeignIntelligence {
    public static final String ARRIVAL = "arrival";
    public static final String SETTLED = "settled";
    public static final String RETURN = "return";
    public static final String DEATH = "death";

    /** 一次获知：事件来源与发生日（世界绝对日）。 */
    public record Known(UUID hostId, UUID personId, String source, long day) {}

    /** 当前归属与生死；只由当前外镇/人物状态即时计算。 */
    public record PersonView(UUID id, String name, UUID origin, UUID home, UUID affiliation,
                             boolean leader, boolean alive, String status,
                             long knownDay, String knownSource) {}

    private static final String ROWS = "KnownPeople";
    private record FormerResident(String name, UUID origin, UUID settledTown, boolean dead, boolean confirmedExile) {}
    private final Map<UUID, FormerResident> former = new LinkedHashMap<>();

    void transferred(ForeignWorld.Person person) {
        if (byHost.values().stream().anyMatch(rows -> rows.containsKey(person.id)))
            former.putIfAbsent(person.id, new FormerResident(person.name == null ? "" : person.name, person.origin, null, false, true));
    }

    // A small identity pointer, never a second active person. Knowledge is separately gated per host.
    void migrationArchive(UUID id,String name,UUID origin){
        former.put(id,new FormerResident(name,origin,null,false,false));
    }

    String formerName(UUID person) {
        var prior = former.get(person);
        return prior == null || prior.name().isBlank() ? null : prior.name();
    }

    // The entity has already been admitted to the world; do not recreate an external person row.
    static void formerAdopted(ForeignVisitsData data, UUID person, UUID host, long day) {
        var prior = data.world.intelligence.former.get(person);
        if (prior == null || prior.dead() || prior.settledTown() != null) return;
        data.world.intelligence.former.put(person, new FormerResident(prior.name(), prior.origin(), host, false, prior.confirmedExile()));
        remember(data, host, person, SETTLED, day);
        var transit=data.world.migrants.active.get(person);
        var from=transit!=null?transit.from():prior.origin();
        if(from!=null)data.world.note(data, "settled", day, from, host, person, null, 0);
        data.setDirty();
    }

    static void formerDied(ForeignVisitsData data, UUID person, long day) {
        var prior = data.world.intelligence.former.get(person);
        if (prior == null || prior.dead()) return;
        data.world.intelligence.former.put(person, new FormerResident(prior.name(), prior.origin(), prior.settledTown(), true, prior.confirmedExile()));
        if (prior.settledTown() != null && prior.origin() != null)
            data.world.note(data, "death", day, prior.origin(), prior.settledTown(), person, null, 0);
        data.setDirty();
    }

    private final Map<UUID, Map<UUID, Known>> byHost = new LinkedHashMap<>();

    boolean isEmpty() {
        return byHost.values().stream().allMatch(Map::isEmpty);
    }

    static Known known(ForeignWorld world, UUID host, UUID person) {
        if (world == null || host == null || person == null) return null;
        var people = world.intelligence.byHost.get(host);
        return people == null ? null : people.get(person);
    }

    static Map<UUID, Known> forHost(ForeignWorld world, UUID host) {
        if (world == null || host == null) return Map.of();
        var people = world.intelligence.byHost.get(host);
        return people == null ? Map.of() : Collections.unmodifiableMap(people);
    }

    /** 首次获知优先保留；确知日期晚于原先的未知占位时可修正为真实日期。 */
    static void remember(ForeignWorld world, UUID host, UUID person, String source, long day) {
        if (world == null || host == null || person == null) return;
        Known next = new Known(host, person, source == null ? "" : source, day);
        var people = world.intelligence.byHost.computeIfAbsent(host, ignored -> new LinkedHashMap<>());
        Known old = people.get(person);
        if (old == null || old.day() == Long.MIN_VALUE && day != Long.MIN_VALUE
                || old.day() != Long.MIN_VALUE && day != Long.MIN_VALUE && day < old.day()) {
            people.put(person, next);
        }
    }

    public static void remember(ForeignVisitsData data, UUID host, UUID person, String source, long day) {
        if (data != null) remember(data.world, host, person, source, day);
    }

    public static void remember(ForeignVisitsData data, Town host, UUID person, String source, long day) {
        if (data != null && host != null) remember(data.world, host.id(), person, source, day);
    }

    public static boolean knows(ForeignVisitsData data, UUID host, UUID person) {
        return data != null && known(data.world, host, person) != null;
    }

    public static boolean knows(ForeignVisitsData data, Town host, UUID person) {
        return host != null && knows(data, host.id(), person);
    }

    public static Known known(ForeignVisitsData data, UUID host, UUID person) {
        return data == null ? null : known(data.world, host, person);
    }

    public static Long knownDay(ForeignVisitsData data, UUID host, UUID person) {
        Known k = known(data, host, person);
        return k == null ? null : k.day();
    }

    public static String knownSource(ForeignVisitsData data, UUID host, UUID person) {
        Known k = known(data, host, person);
        return k == null ? null : k.source();
    }

    public static Map<UUID, Known> knownTo(ForeignVisitsData data, Town host) {
        return data == null || host == null ? Map.of() : forHost(data.world, host.id());
    }

    public static Map<UUID, Known> knownTo(ForeignVisitsData data, UUID host) {
        return data == null ? Map.of() : forHost(data.world, host);
    }

    /** 从当前外镇状态解析认识的人现在的归属与生死；未认识返回 null。 */
    public static PersonView view(ForeignVisitsData data, UUID host, UUID person) {
        Known k = known(data, host, person);
        if (k == null) return null;
        ForeignWorld w = data.world;
        ForeignVisitsData.Faction leader = null;
        for (var faction : data.factions.values()) {
            if (person.equals(faction.personId())) {
                leader = faction;
                break;
            }
        }
        ForeignWorld.Person archived = w.people.get(person);
        String name = archived != null && archived.name != null ? archived.name : "";
        UUID origin = archived == null ? null : archived.origin;
        if (leader != null) {
            ForeignWorld.Place p = w.places.get(leader.id());
            if (name.isBlank() && p != null) name = p.leaderName == null ? "" : p.leaderName;
            if (origin == null) origin = p != null ? p.leaderOrigin : leader.id();
            boolean settled = p != null && p.settled;
            boolean alive = !leader.deceased();
            String status;
            if (!alive) status = "dead";
            else if (settled) status = "settled";
            else if (data.personIsAway(leader.id())) status = "travelling";
            else if (p != null && p.fallen) status = "exile";
            else status = "home";
            UUID affiliation = alive && !"settled".equals(status) && !"exile".equals(status)
                    ? leader.id() : origin;
            return new PersonView(person, name, origin,
                    alive && !"settled".equals(status) ? leader.id() : null,
                    affiliation, true, alive, status, k.day(), k.source());
        }
        boolean died = w.history.hasFact(person, "death") || w.history.hasFact(person,"migrant_died");
        boolean settled = w.history.hasFact(person, "settled");
        if (archived == null) {
            String status = died ? "dead" : settled ? "settled" : "unknown";
            var prior = w.intelligence.former.get(person);
            if (prior != null) {
                name = prior.name();
                origin = prior.origin();
                died = died || prior.dead();
                settled = settled || prior.settledTown() != null;
                var transit=w.migrants.active.get(person);
                boolean recordedExile=prior.confirmedExile() || w.history.livingExiles().stream().anyMatch(f->person.equals(f.person()) && "exile".equals(f.kind()));
                status = died ? "dead" : settled ? "settled" : recordedExile ? "exile" : transit!=null ? "travelling" : "unknown";
                UUID affiliation = settled && prior.settledTown() != null ? prior.settledTown() : origin;
                return new PersonView(person, name, origin, null, affiliation, false, !died, status, k.day(), k.source());
            }
            return new PersonView(person, name, origin, null, origin, false, !died, status, k.day(), k.source());
        }
        UUID home = archived.home;
        // 活人档案 home 非空；只有归档已清空 home（死亡/定居移出）才按史实判定终态。
        died = home == null && died;
        settled = home == null && settled;
        if (died) {
            return new PersonView(person, name, origin, null, origin, false, false, "dead", k.day(), k.source());
        }
        if (settled) {
            UUID to = w.history.factTown(person, "settled");
            return new PersonView(person, name, origin, null, to == null ? origin : to,
                    false, true, "settled", k.day(), k.source());
        }
        if (home == null) {
            ForeignWorld.Place p = origin == null ? null : w.places.get(origin);
            boolean documented=w.history.livingExiles().stream().anyMatch(f->person.equals(f.person()) && "exile".equals(f.kind()));
            String status = documented || !archived.seekingRefuge && p != null && p.fallen ? "exile" : "unknown";
            return new PersonView(person, name, origin, null, origin, false, true, status, k.day(), k.source());
        }
        String status = data.visiting(person) ? "travelling" : origin != null && origin.equals(home) ? "home" : "moved";
        return new PersonView(person, name, origin, home, home, false, true, status, k.day(), k.source());
    }

    public static List<PersonView> views(ForeignVisitsData data, UUID host) {
        List<PersonView> out = new ArrayList<>();
        for (UUID person : forHost(data == null ? null : data.world, host).keySet()) {
            PersonView view = view(data, host, person);
            if (view != null) out.add(view);
        }
        return out;
    }

    /** 已知需求来自该外镇当前季节经济状态；未知或无法读取时为空，绝不编造。 */
    public static Map<ForeignEconomy.Good, Integer> needs(ForeignVisitsData data, UUID place) {
        if (data == null || place == null || !data.world.places.containsKey(place)) return Map.of();
        try {
            Field field = ForeignChronicle.class.getDeclaredField("live");
            field.setAccessible(true);
            Object value = field.get(data.world.chronicle);
            if (value instanceof ForeignEconomy.WorldState state) {
                ForeignEconomy.TownState row = state.towns.get(place);
                if (row != null && row.shortage != null) {
                    Map<ForeignEconomy.Good, Integer> out = new LinkedHashMap<>();
                    for (var e : row.shortage.entrySet())
                        if (e.getKey() != null && e.getValue() != null && e.getValue() > 0)
                            out.put(e.getKey(), e.getValue());
                    return Collections.unmodifiableMap(out);
                }
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // 测试夹具或尚无经济快照时保持未知，不编需求。
        }
        return Map.of();
    }

    public static Map<ForeignEconomy.Good, Integer> knownNeeds(ForeignVisitsData data, UUID place) {
        return needs(data, place);
    }

    void save(CompoundTag root) {
        ListTag rows = new ListTag();
        for (var host : byHost.entrySet()) {
            for (Known k : host.getValue().values()) {
                CompoundTag row = new CompoundTag();
                row.putUUID("Host", k.hostId());
                row.putUUID("Person", k.personId());
                row.putString("Source", k.source());
                row.putLong("Day", k.day());
                var prior = former.get(k.personId());
                if (prior != null) {
                    row.putString("FormerName", prior.name());
                    if(prior.origin()!=null) row.putUUID("FormerOrigin", prior.origin());
                    if (prior.settledTown() != null) row.putUUID("FormerSettled", prior.settledTown());
                    row.putBoolean("FormerDead", prior.dead());
                    if(prior.confirmedExile())row.putBoolean("FormerConfirmedExile",true);
                }
                rows.add(row);
            }
        }
        root.put(ROWS, rows);
    }

    void read(CompoundTag root, ForeignWorld world) {
        byHost.clear();
        former.clear();
        if (root.contains(ROWS)) {
            for (Tag raw : root.getList(ROWS, Tag.TAG_COMPOUND)) {
                CompoundTag row = (CompoundTag) raw;
                if (!row.hasUUID("Host") || !row.hasUUID("Person")) continue;
                if (row.contains("FormerName"))
                    former.put(row.getUUID("Person"), new FormerResident(row.getString("FormerName"), row.hasUUID("FormerOrigin")?row.getUUID("FormerOrigin"):null,
                            row.hasUUID("FormerSettled") ? row.getUUID("FormerSettled") : null, row.getBoolean("FormerDead"),row.getBoolean("FormerConfirmedExile")));
                remember(world, row.getUUID("Host"), row.getUUID("Person"),
                        row.getString("Source"), row.getLong("Day"));
            }
            return;
        }
        restoreEvidence(world);
    }

    /** 旧档没有人物情报子树时，仅按真实主客到访历史恢复，不把预排路引或传闻当认识。 */
    private void restoreEvidence(ForeignWorld world) {
        for (ForeignHistory.Fact fact : world.history.all()) {
            if (fact.person() == null || fact.to() == null) continue;
            String kind = fact.kind();
            if (!kind.equals(ARRIVAL) && !kind.equals(SETTLED) && !kind.equals(RETURN) && !kind.equals(DEATH))
                continue;
            // 主客证据里的目标必须是本地区/玩家的接待镇，而不是另一座外镇。
            if (world.places.containsKey(fact.to())) continue;
            remember(world, fact.to(), fact.person(), kind, fact.day());
        }
    }
}
