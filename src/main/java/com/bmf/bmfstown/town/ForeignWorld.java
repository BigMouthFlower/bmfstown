package com.bmf.bmfstown.town;

import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.event.Occurrence;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 外镇共享的世界模型。与出访单同存档；在访领队的个人状态始终以实体为准。 */
public final class ForeignWorld {
    static final int MAX_TOWNS = 64; // 含已经覆灭的镇。存量过多只阻止新建，不删旧档。
    static final int MONTH = TownCalendar.DAYS_PER_MONTH;
    static final int SEASON = MONTH * 3;
    static final int BUDGET = 4;
    private static final long DAY = 24_000;
    private static final int[] POP_MIN = {8, 20, 50}, POP_MAX = {19, 49, 100};
    private static final int[] KEY_MIN = {2, 4, 8}, KEY_MAX = {4, 8, 15};
    private static final String ROOT = "World";
    private static final String[] FIRST = {"松", "白", "青", "晚", "秋", "云", "暮", "枫", "鸣", "碧", "赤", "江"};
    private static final String[] LAST = {"桥", "溪", "原", "泉", "岭", "渡", "谷", "林", "洲", "野", "川", "山"};

    static final class Place {
        final UUID id;
        final ForeignGeography geo;
        final long founded;
        final int scale;
        int population;
        long month;
        boolean fallen;
        boolean exiled;
        long fallenDay = Long.MIN_VALUE;
        String leaderName = "";
        boolean settled;
        Place(UUID id, ForeignGeography geo, long founded, int scale, int population, long month) {
            this.id = id;
            this.geo = geo;
            this.founded = founded;
            this.scale = scale;
            this.population = population;
            this.month = month;
        }
    }

    /** 原领队的完整档案仅存在 Faction；这里保存的只是其他长期人物。 */
    static final class Person {
        final UUID id;
        final UUID origin;
        final String name;
        final CompoundTag archive;
        UUID home;
        String activity;
        Person(UUID id, UUID origin, String name, CompoundTag archive, UUID home, String activity) {
            this.id = id;
            this.origin = origin;
            this.name = name;
            this.archive = archive;
            this.home = home;
            this.activity = activity;
        }
    }

    record Pair(UUID a, UUID b) {
        static Pair of(UUID a, UUID b) {
            return a.compareTo(b) > 0 ? new Pair(b, a) : new Pair(a, b);
        }
    }

    final Map<UUID, Place> places = new LinkedHashMap<>();
    final Map<UUID, Person> people = new LinkedHashMap<>();
    final Map<Pair, Integer> relations = new LinkedHashMap<>();
    final Map<UUID, String> localNames = new LinkedHashMap<>();
    final ForeignHistory history = new ForeignHistory();
    long anchor = Long.MIN_VALUE;
    int hostCursor;
    int townCursor;
    private boolean foundedThisPulse;

    void save(CompoundTag root) {
        if (anchor != Long.MIN_VALUE || !places.isEmpty() || !relations.isEmpty()) {
            root.put(ROOT, ForeignWorldStorage.write(this));
        }
    }

    void load(CompoundTag root) {
        if (root.contains(ROOT)) ForeignWorldStorage.read(this, root.getCompound(ROOT));
    }

    public static boolean hasProfile(ForeignVisitsData data, UUID id) {
        return data.world.places.containsKey(id);
    }

    public static boolean extinct(ForeignVisitsData data, UUID id) {
        Place p = data.world.places.get(id);
        return p != null && p.fallen;
    }

    static boolean absent(ForeignVisitsData data, UUID id) {
        var f = data.factions.get(id);
        var p = data.world.places.get(id);
        return f == null || f.deceased() || p != null && p.settled;
    }

    public static boolean nearby(ForeignVisitsData data, Town host, UUID id) {
        Place p = data.world.places.get(id);
        return p != null && !p.fallen && p.geo.visible(host, false);
    }

    static boolean exileAvailable(ForeignVisitsData data, Town host, UUID id) {
        Place p = data.world.places.get(id);
        return p != null && p.fallen && !absent(data, id) && !data.personIsAway(id) && p.geo.visible(host, false);
    }

    public static boolean eligible(ForeignVisitsData data, Town host, UUID id) {
        return nearby(data, host, id) && relation(data, id, host.id()) > -50;
    }

    public static int relation(ForeignVisitsData data, UUID a, UUID b) {
        return data.world.relations.getOrDefault(Pair.of(a, b), 0);
    }

    /** 仅限有真实归属的双边关系。没有接待镇、本人或流浪者不参与。 */
    @Occurrence(value = "foreign.relation", topic = "foreign")
    public static void adjust(ForeignVisitsData data, UUID a, UUID b, int delta, long now) {
        if (a == null || b == null || a.equals(b) || delta == 0
                || !data.factions.containsKey(a) && !data.factions.containsKey(b)) return;
        ForeignWorld w = data.world;
        int current = relation(data, a, b);
        int updated = Math.clamp((long)current + delta, -100, 100);
        if (current == updated) return;
        w.relations.put(Pair.of(a, b), updated);
        w.note(data, "relation", now / DAY, a, b, null, null, updated);
    }

    public static Set<String> products(ForeignVisitsData data, UUID id) {
        ForeignWorld w = data.world;
        Place p = w.places.get(id);
        if (p == null || p.fallen) return Set.of();
        var result = new LinkedHashSet<>(p.geo.products());
        for (Person person : w.residents(id)) {
            if (!person.activity.isEmpty()) result.add(person.activity);
        }
        return Collections.unmodifiableSet(result);
    }

    List<Person> residents(UUID home) {
        return people.values().stream().filter(person -> home.equals(person.home)).toList();
    }

    String name(ForeignVisitsData data, UUID id, String fallback) {
        if (id == null) return fallback;
        var faction = data.factions.get(id);
        return faction != null ? faction.name() : localNames.getOrDefault(id, fallback);
    }

    private boolean note(ForeignVisitsData data, String kind, long day, UUID from, UUID to, UUID person,
                         UUID visit, int amount) {
        Place first = places.get(from), second = places.get(to);
        if (first != null) day = Math.max(day, first.founded);
        if (second != null) day = Math.max(day, second.founded);
        String fallback = people.containsKey(person) ? people.get(person).name
                : person != null && first != null ? first.leaderName : "";
        boolean added = history.add(new ForeignHistory.Fact(kind, day, from, to, person, visit, amount,
                name(data, from, ""), name(data, to, ""), fallback));
        if (added) data.setDirty();
        return added;
    }

    @Occurrence(value = "foreign.visit", topic = "foreign", resumes = "visit.arrival")
    static void arrival(ForeignVisitsData data, UUID host, UUID faction, UUID visit, long now) {
        var f = data.factions.get(faction);
        if (f == null || !hasProfile(data, faction)) return;
        data.world.note(data, "arrival", now / DAY, faction, host, absent(data, faction) ? null : f.personId(), visit, 0);
    }

    @Occurrence(value = "foreign.settlement", topic = "foreign", resumes = "visit.arrival")
    static void settled(ForeignVisitsData data, UUID source, UUID host, UUID person, long now) {
        Place p = data.world.places.get(source);
        var f = data.factions.get(source);
        if (p == null || f == null || !f.personId().equals(person) || p.settled || f.deceased()) return;
        p.settled = true;
        if (!p.fallen) p.population = Math.max(0, p.population - 1);
        data.world.note(data, "settled", now / DAY, source, host, person, null, 0);
    }

    @Occurrence(value = "foreign.homecoming", topic = "foreign", resumes = "visit.arrival")
    static void returned(ForeignVisitsData data, ForeignVisitsData.Visit visit, boolean died, long now) {
        UUID id = visit.route().factionId();
        Place p = data.world.places.get(id);
        var f = data.factions.get(id);
        if (p == null || f == null || p.settled) return;
        if (p.fallen && !died) {
            if (p.exiled) return;
            p.exiled = true;
        }
        String kind = died ? "death" : p.fallen ? "exile" : "return";
        long day = (now == Long.MIN_VALUE ? visit.endsAt() : now) / DAY;
        if (data.world.note(data, kind, day, id, visit.route().townId(), f.personId(), visit.id(), 0)
                && died && !p.fallen) p.population = Math.max(0, p.population - 1);
    }

    /** 由主世界来访排期的 40 刻脉冲驱动。无人在场或所有本镇已移除也继续推进。 */
    static void tick(ForeignVisitsData data, ServerLevel level, List<Town> hosts, long now) {
        ForeignWorld w = data.world;
        if (hosts.isEmpty() && w.places.isEmpty() && data.factions.isEmpty()) return;
        long day = now / DAY;
        if (w.anchor == Long.MIN_VALUE) {
            w.anchor = day;
            data.setDirty();
        }
        w.foundedThisPulse = false;
        if (!hosts.isEmpty()) {
            Town host = hosts.get(Math.floorMod(w.hostCursor++, hosts.size()));
            if (!host.name().equals(w.localNames.put(host.id(), host.name()))) data.setDirty();
            w.discover(data, level, hosts, host, day);
        }
        var available = new ArrayList<>(w.places.values());
        for (int i = 0; i < Math.min(available.size(), BUDGET); i++) {
            var place = available.get(Math.floorMod(w.townCursor++, available.size()));
            if (!place.fallen) w.advance(data, level, place, day);
        }
    }

    private static ServerLevel dimension(ServerLevel level, String dimension) {
        for (ServerLevel candidate : level.getServer().getAllLevels()) {
            if (candidate.dimension().location().toString().equals(dimension)) return candidate;
        }
        return null;
    }

    // 旧档优先按实际在途接待镇、其次已有预约确定维度；不改旧档领队、约期和访客。
    private void discover(ForeignVisitsData data, ServerLevel level, List<Town> hosts, Town host, long day) {
        var old = data.factions.values().stream().filter(f -> !places.containsKey(f.id())).findFirst().orElse(null);
        if (old != null) {
            var target = data.visits.values().stream().map(ForeignVisitsData.Visit::route)
                    .filter(r -> r.factionId().equals(old.id())).findFirst().orElseGet(() ->
                            data.nextVisit.keySet().stream().filter(r -> r.factionId().equals(old.id())).findFirst().orElse(null));
            if (target != null) {
                host = hosts.stream().filter(h -> h.id().equals(target.townId())).findFirst().orElse(host);
            }
        }
        ServerLevel actual = dimension(level, host.dimension());
        if (actual == null) return;
        int x = ForeignGeography.centerX(host), z = ForeignGeography.centerZ(host);
        int target = 4 + Math.floorMod((int)level.getSeed() ^ Math.floorDiv(x, 6000) * 31 ^ Math.floorDiv(z, 6000), 3);
        boolean ancient = true;
        if (old == null) {
            if (data.factions.size() >= MAX_TOWNS) return;
            int count = 0;
            for (Place p : places.values()) {
                if (!p.geo.visible(host, false)) continue;
                if (p.fallen) {
                    // 补入的是新建立的镇，而非一座假装早已有之的旧镇。
                    if (day < p.fallenDay + SEASON) return;
                    ancient = false;
                } else if (++count >= target) return;
            }
        }
        long seed = level.getSeed() ^ (long)x * 341873128712L ^ (long)z * 132897987541L ^ places.size();
        RandomSource r = RandomSource.create(seed);
        long founded = ancient ? Math.min(day, anchor - 1 - r.nextInt(TownCalendar.DAYS_PER_YEAR)) : day;
        found(data, actual, x, z, old, founded, day, r, ancient);
    }

    @Occurrence(value = "foreign.founding", topic = "foreign")
    private boolean found(ForeignVisitsData data, ServerLevel level, int cx, int cz,
                          ForeignVisitsData.Faction old, long founded, long day, RandomSource r, boolean ancient) {
        if (foundedThisPulse || old == null && data.factions.size() >= MAX_TOWNS) return false;
        String dimension = level.dimension().location().toString();
        for (int trial = 0; trial < 24; trial++) {
            double angle = r.nextDouble() * Math.PI * 2;
            int distance = 2001 + r.nextInt(3999);
            int x = cx + (int)Math.round(Math.cos(angle) * distance);
            int z = cz + (int)Math.round(Math.sin(angle) * distance);
            if (Math.abs(x) > 29_999_850 || Math.abs(z) > 29_999_850) continue;
            if (old == null && places.values().stream().anyMatch(p -> dimension.equals(p.geo.dimension())
                    && p.geo.distanceSquared(x, z) < 2_000L * 2_000)) continue;
            var f = old;
            if (f == null) {
                var leader = ForeignVisits.newResident(level, BlockPos.ZERO, null);
                if (leader == null) return false;
                f = new ForeignVisitsData.Faction(UUID.randomUUID(), freshName(data, r),
                        UUID.randomUUID(), ForeignVisits.archive(leader), false);
            }
            int scale = r.nextInt(3);
            int pop = r.nextIntBetweenInclusive(POP_MIN[scale], POP_MAX[scale]);
            var p = new Place(f.id(), ForeignGeography.sample(level, x, z), founded,
                    scale, pop, Math.max(0, (day - founded) / MONTH));
            data.factions.put(f.id(), f);
            places.put(p.id, p);
            String leaderName = data.archivedName(f.personId(), level.registryAccess());
            if (leaderName != null) p.leaderName = leaderName;
            int count = r.nextIntBetweenInclusive(KEY_MIN[scale], KEY_MAX[scale]);
            for (int i = f.deceased() ? 0 : 1; i < count; i++) {
                var resident = ForeignVisits.newResident(level, BlockPos.ZERO, null);
                if (resident == null) break;
                UUID id = UUID.randomUUID();
                people.put(id, new Person(id, p.id, resident.getName().getString(),
                        ForeignVisits.archive(resident), p.id, activity(r)));
            }
            foundedThisPulse = true;
            note(data, ancient ? "prehistory" : "founding", p.founded, p.id, null, null, null, p.population);
            if (ancient && p.founded + MONTH < anchor) {
                int change = p.population < POP_MAX[scale] ? 1 : -1;
                p.population += change;
                note(data, "early", p.founded + MONTH, p.id, null, null, null, change);
            }
            return true;
        }
        return false;
    }

    private String freshName(ForeignVisitsData data, RandomSource r) {
        int start = r.nextInt(FIRST.length * LAST.length);
        for (int i = 0; i < FIRST.length * LAST.length; i++) {
            int n = (start + i) % (FIRST.length * LAST.length);
            String name = FIRST[n / LAST.length] + LAST[n % LAST.length];
            if (!localNames.containsValue(name)
                    && data.factions.values().stream().noneMatch(f -> f.name().equals(name))) return name;
        }
        return Integer.toString(data.factions.size() + 1);
    }

    private String activity(RandomSource r) {
        return switch (r.nextInt(5)) {
            case 0 -> "minecraft:book";
            case 1 -> "minecraft:bricks";
            case 2 -> "minecraft:bread";
            case 3 -> "minecraft:paper";
            default -> "minecraft:flower_pot";
        };
    }

    /** high-water mark：跳过多个月只进行本次变化和最多一次季节事件。 */
    @Occurrence(value = "foreign.month", topic = "foreign")
    private void advance(ForeignVisitsData data, ServerLevel level, Place p, long day) {
        long month = Math.floorDiv(day - p.founded, MONTH);
        if (month <= p.month) return;
        boolean season = month / (SEASON / MONTH) > p.month / (SEASON / MONTH);
        p.month = month;
        data.setDirty();
        var r = RandomSource.create(level.getSeed() ^ p.id.getLeastSignificantBits() ^ (month * 0x9E3779B97F4A7C15L));
        int population = Math.clamp(p.population + r.nextInt(3) - 1, POP_MIN[p.scale], POP_MAX[p.scale]);
        if (population != p.population) {
            note(data, "population", day, p.id, null, null, null, population - p.population);
            p.population = population;
        }
        var peopleHere = residents(p.id);
        if (!peopleHere.isEmpty()) {
            var person = peopleHere.get(r.nextInt(peopleHere.size()));
            person.activity = activity(r);
        }
        if (season) season(data, level, p, day, r);
    }

    private List<Place> peers(Place p, long day) {
        return places.values().stream().filter(q -> q != p && !q.fallen && q.founded <= day
                && q.geo.dimension().equals(p.geo.dimension())
                && q.geo.distanceSquared(p.geo.x(), p.geo.z()) <= (long)ForeignGeography.FAR * ForeignGeography.FAR).toList();
    }

    /** 冲突和往来只影响双方；极少数冲突导致覆灭，不为玩家创建战争或袭扰。 */
    @Occurrence(value = "foreign.season", topic = "foreign")
    private void season(ForeignVisitsData data, ServerLevel level, Place p, long day, RandomSource r) {
        if (r.nextInt(200) == 0 && data.factions.size() < MAX_TOWNS && !foundedThisPulse) {
            ServerLevel actual = dimension(level, p.geo.dimension());
            if (actual != null) found(data, actual, p.geo.x(), p.geo.z(), null, day, day, r, false);
        }
        List<Place> other = peers(p, day);
        if (other.isEmpty()) return;
        Place q = other.get(r.nextInt(other.size()));
        int roll = r.nextInt(100);
        if (roll < 10) {
            adjust(data, p.id, q.id, -20, day * DAY);
            note(data, "conflict", day, p.id, q.id, null, null, 0);
            if (r.nextInt(200) == 0) fall(data, p, q, day);
        } else if (roll < 35) {
            List<Person> pool = residents(p.id);
            if (pool.size() + (absent(data, p.id) ? 0 : 1) > KEY_MIN[p.scale]) {
                Person person = pool.get(r.nextInt(pool.size()));
                move(data, person, p, q, day, false);
            }
        } else if (roll < 70) {
            adjust(data, p.id, q.id, r.nextBoolean() ? 5 : -5, day * DAY);
        }
    }

    @Occurrence(value = "foreign.migration", topic = "foreign")
    boolean move(ForeignVisitsData data, Person person, Place from, Place to, long day, boolean exile) {
        if (from == to || !from.id.equals(person.home) || !from.geo.dimension().equals(to.geo.dimension())
                || to.fallen || from.fallen != exile || day < Math.max(from.founded, to.founded)
                || residents(to.id).size() + (absent(data, to.id) ? 0 : 1) >= KEY_MAX[to.scale]
                || to.population >= POP_MAX[to.scale] || !exile && from.population <= POP_MIN[from.scale]) return false;
        person.home = to.id;
        if (!exile) from.population--;
        to.population++;
        note(data, exile ? "refuge" : "migration", day, from.id, to.id, person.id, null, 0);
        return true;
    }

    @Occurrence(value = "foreign.fall", topic = "foreign")
    void fall(ForeignVisitsData data, Place p, Place other, long day) {
        if (p.fallen || p == other || p.founded > day || other.founded > day) return;
        p.fallen = true;
        p.fallenDay = day;
        p.population = 0;
        note(data, "fall", day, p.id, other.id, null, null, 0);
        // 领队由出访单托管：在外不改档、不复制造人。原镇不再发出下一趟。
        if (!data.personIsAway(p.id) && !absent(data, p.id)) {
            p.exiled = true;
            note(data, "exile", day, p.id, null, data.factions.get(p.id).personId(), null, 0);
        }
        List<Place> targets = peers(p, day);
        for (Person person : residents(p.id)) {
            boolean taken = false;
            for (Place target : targets) {
                if (target != other && move(data, person, p, target, day, true)) {
                    taken = true;
                    break;
                }
            }
            if (!taken) {
                person.home = null;
                note(data, "exile", day, p.id, null, person.id, null, 0);
            }
        }
    }
}
