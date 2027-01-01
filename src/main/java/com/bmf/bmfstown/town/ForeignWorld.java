package com.bmf.bmfstown.town;

import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.SkillTiers;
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
    static final int REGIONAL_TOWN_CAPACITY = 64; // 既有新镇生成保护仅作用于本邻域。
    boolean fullRegion(String dim, int x, int z) {
        return places.values().stream().filter(p -> !p.fallen && p.geo.visible(dim, x, z, false))
                .limit(REGIONAL_TOWN_CAPACITY).count() == REGIONAL_TOWN_CAPACITY;
    }
    static final int MONTH = TownCalendar.DAYS_PER_MONTH;
    static final int SEASON = MONTH * 3;
    static final int BUDGET = 4;
    private static final long DAY = 24_000;
    static final int[] POP_MIN = {8, 20, 50}, POP_MAX = {19, 49, 100};
    static final int[] KEY_MIN = {2, 4, 8}, KEY_MAX = {4, 8, 15};
    /** Conservative, reversible first-pass rate; full integer and fractional rounds persist. */
    static final double MONTHLY_R = 0.20;
    // 首次晋级需在家练习 10 个月（80 个游戏日）；重创期减半，按整月结算不受分批影响。
    static final int ARCHIVE_PRACTICE_PER_MONTH = 10;
    static final ProfessionType[] BACKGROUND_PROFESSIONS = {ProfessionType.WARRIOR,
            ProfessionType.WORKER, ProfessionType.BOOKKEEPER, ProfessionType.SCHOLAR,
            ProfessionType.STONEMASON, ProfessionType.TAVERNKEEP, ProfessionType.ALCHEMIST,
            ProfessionType.FIREWORKSMAN, ProfessionType.BLACKSMITH, ProfessionType.FARMER, ProfessionType.CHEF};
    // Preserve the original draw for initial careers. Later specializations use local resources.
    static final int INITIAL_CAREER_COUNT = 9;
    private static final int CATCH_UP = 48;
    private static final String ROOT = "World";
    private static final String[] FIRST = {"松", "白", "青", "晚", "秋", "云", "暮", "枫", "鸣", "碧", "赤", "江"};
    private static final String[] LAST = {"桥", "溪", "原", "泉", "岭", "渡", "谷", "林", "洲", "野", "川", "山"};

    static final class Place {
        final UUID id;
        final ForeignGeography geo;
        final long founded;
        final int scale;
        int population;
        double populationCarry;
        long month;
        boolean hostile;

        int seasonalCapacity;
        long leaderMonth = Long.MIN_VALUE;
        long recruitmentMonth = Long.MIN_VALUE;
        UUID expeditionToken;
        UUID expeditionPerson;
        UUID expeditionEntity;
        boolean fallen;
        boolean exiled;
        long fallenDay = Long.MIN_VALUE;
        String leaderName = "";
        UUID leaderOrigin;
        boolean settled;
        Place(UUID id, ForeignGeography geo, long founded, int scale, int population, long month) {
            this.id = id;
            this.geo = geo;
            this.founded = founded;
            this.scale = scale;
            this.population = population;
            this.month = month;
            this.leaderOrigin = id;
        }
    }

    /** 原领队的完整档案仅存在 Faction；这里保存的只是其他长期人物。 */
    static final class Person {
        final UUID id;
        final UUID origin;
        final String name;
        final CompoundTag archive;
        UUID home;
        boolean rememberedCommon, seekingRefuge;
        String refugeDimension="";
        int refugeX,refugeZ;
        long lastMonth = Long.MIN_VALUE;
        Person(UUID id, UUID origin, String name, CompoundTag archive, UUID home) {
            this.id = id;
            this.origin = origin;
            this.name = name;
            this.archive = archive;
            this.home = home;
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
    /** KnownDate is local to a pair, not a property of a global foreign place. */
    final Map<ForeignVisitsData.Route, Long> discovered = new LinkedHashMap<>();
    final Map<UUID, Long> hostFirstDay = new LinkedHashMap<>();
    final Map<UUID, Long> hostRevealMonth = new LinkedHashMap<>();
    record Returning(UUID host, UUID battle, Expedition contract, boolean fleeing) {}
    // Away even after the demand ticket closes; a fleeing named envoy may not be cloned as raid leader.
    final Map<UUID, Returning> returning = new LinkedHashMap<>();
    final Set<UUID> nativeDeaths = new LinkedHashSet<>();
    final ForeignHistory history = new ForeignHistory();
    final MigrationLedger migrants = new MigrationLedger();
    /** 每接待镇按人记录获知来源与日期；与史实分开，归属和生死读取时现查。 */
    final ForeignIntelligence intelligence = new ForeignIntelligence();
    long anchor = Long.MIN_VALUE;
    int hostCursor;
    int townCursor;
    boolean foundedThisPulse;
    final ForeignChronicle chronicle = new ForeignChronicle();
    int whiteSeedYears;
    long seasonDay = Long.MIN_VALUE;

    void save(CompoundTag root) {
        migrants.write(root);
        if (whiteSeedYears != 0 || chronicle.years != 0 || anchor != Long.MIN_VALUE || !places.isEmpty() || !relations.isEmpty() || !discovered.isEmpty()
                || !hostFirstDay.isEmpty() || !nativeDeaths.isEmpty() || !intelligence.isEmpty() || !people.isEmpty() || !history.all().isEmpty()) {
            root.put(ROOT, ForeignWorldStorage.write(this));
        }
    }

    void load(CompoundTag root) {
        migrants.read(root);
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

    public static boolean known(ServerLevel level, Town host, UUID id) {
        return known(ForeignVisitsData.get(level), host, id);
    }

    static boolean known(ForeignVisitsData data, Town host, UUID id) {
        return data.world.discovered.containsKey(new ForeignVisitsData.Route(id, host.id()));
    }

    static void markKnown(ForeignVisitsData data, UUID host, UUID id, long day) {
        if (data.factions.containsKey(id) && host != null && !data.factions.containsKey(host)
                && data.world.discovered.putIfAbsent(new ForeignVisitsData.Route(id, host), day) == null)
            data.setDirty();
        // 旧档迁移沿用到访单作主客证据时，具名本人在队的真实行程同时恢复人物获知。
        if (day == Long.MIN_VALUE && data.factions.containsKey(id) && host != null
                && !data.factions.containsKey(host)) {
            var faction = data.factions.get(id);
            if (faction == null || faction.personId() == null || absent(data, id)) return;
            for (var visit : data.visits.values()) {
                if (visit.route().factionId().equals(id) && visit.route().townId().equals(host)
                        && visit.remaining().containsValue(true)) {
                    long seen = Math.floorDiv(visit.endsAt(), DAY) - ForeignVisits.STAY / DAY;
                    ForeignIntelligence.remember(data, host, faction.personId(),
                            ForeignIntelligence.ARRIVAL, seen);
                }
            }
        }
    }

    public static void markKnown(ServerLevel level, Town host, UUID id) {
        markKnown(ForeignVisitsData.get(level), host.id(), id, TownCalendar.absoluteDay(level.getServer().overworld()));
    }

    /** 本镇是否认识该人物；只查按人获知记录，不把已知镇或史实自动当成熟人。 */
    public static boolean knownPerson(ServerLevel level, Town host, UUID person) {
        return ForeignIntelligence.knows(ForeignVisitsData.get(level), host, person);
    }

    static boolean knownPerson(ForeignVisitsData data, Town host, UUID person) {
        return ForeignIntelligence.knows(data, host, person);
    }

    static boolean knownPerson(ForeignVisitsData data, UUID host, UUID person) {
        return ForeignIntelligence.knows(data, host, person);
    }

    public static Long knownPersonDay(ForeignVisitsData data, Town host, UUID person) {
        return host == null ? null : ForeignIntelligence.knownDay(data, host.id(), person);
    }

    public static String knownPersonSource(ForeignVisitsData data, Town host, UUID person) {
        return host == null ? null : ForeignIntelligence.knownSource(data, host.id(), person);
    }

    public static boolean hostilityEnabled() { return Config.FOREIGN_ALLOWED_HOSTILE.get(); }

    public static boolean raidEligible(ServerLevel level, Town host, UUID id) {
        return raidEligible(ForeignVisitsData.get(level), host, id,
                TownCalendar.absoluteDay(level.getServer().overworld()), hostilityEnabled());
    }

    static boolean raidEligible(ForeignVisitsData data, Town host, UUID id, long day, boolean enabled) {
        if (!enabled || !nearby(data, host, id) || relation(data, id, host.id()) > -50) return false;
        var seen = data.world.discovered.get(new ForeignVisitsData.Route(id, host.id()));
        // Unknowns never issue demands; preserved real prior relationships need no new grace period.
        return seen != null && (seen == Long.MIN_VALUE || day >= seen + MONTH);
    }

    public static boolean nearby(ForeignVisitsData data, Town host, UUID id) {
        Place p = data.world.places.get(id);
        return p != null && !p.fallen && p.geo.visible(host, false);
    }

    static boolean exileAvailable(ForeignVisitsData data, Town host, UUID id) {
        Place p = data.world.places.get(id);
        return p != null && p.fallen && (!p.hostile || known(data, host, id)) && !absent(data, id)
                && !data.personIsAway(id) && p.geo.visible(host, false);
    }

    public static boolean eligible(ForeignVisitsData data, Town host, UUID id) {
        return known(data, host, id) && nearby(data, host, id) && relation(data, id, host.id()) > -50;
    }

    public static int relation(ForeignVisitsData data, UUID a, UUID b) {
        Integer saved = data.world.relations.get(Pair.of(a, b));
        if (saved != null) return saved;
        Place left = data.world.places.get(a), right = data.world.places.get(b);
        // This default applies only to newly generated hostile factions facing a local town,
        // never between simulated foreign towns or over a genuine prior saved relationship.
        if (left != null && left.hostile && !data.factions.containsKey(b)
                || right != null && right.hostile && !data.factions.containsKey(a)) return -60;
        return 0;
    }

    static String dispositionKey(int score) {
        return score <= -50 ? "hostile" : score > 0 ? "friendly" : "neutral";
    }

    /** 仅限有真实归属的双边关系。没有接待镇、本人或流浪者不参与。 */
    @Occurrence(value = "foreign.relation", topic = "foreign")
    public static void adjust(ForeignVisitsData data, UUID a, UUID b, int delta, long now) {
        adjust(data, a, b, delta, now, false);
    }

    static void adjustForDelivery(ForeignVisitsData data, UUID recipient, UUID sender, long now) {
        adjust(data, recipient, sender, 1, now, true);
    }

    private static void adjust(ForeignVisitsData data, UUID a, UUID b, int delta, long now, boolean delivery) {
        if (a == null || b == null || a.equals(b) || delta == 0
                || !data.factions.containsKey(a) && !data.factions.containsKey(b)) return;
        ForeignWorld w = data.world;
        int current = relation(data, a, b);
        int updated = Math.clamp((long)current + delta, -100, 100);
        if (current == updated) return;
        if (data.factions.containsKey(a) != data.factions.containsKey(b)) {
            UUID source = data.factions.containsKey(a) ? a : b;
            markKnown(data, source.equals(a) ? b : a, source, now / DAY);
        }
        w.relations.put(Pair.of(a, b), updated);
        String kind = delivery && dispositionKey(current).equals(dispositionKey(updated))
                ? "relation_trade" : "relation";
        w.note(data, kind, now / DAY, a, b, null, null, updated, null, current, false);
    }

    /** 城镇的原生物产（含畜牧），不是任一人物的产出或本趟库存。 */
    public static Set<String> products(ForeignVisitsData data, UUID id) {
        Place p = data.world.places.get(id);
        if (p == null || p.fallen) return Set.of();
        return Collections.unmodifiableSet(new LinkedHashSet<>(p.geo.products()));
    }

    public static Set<String> tradeProducts(ForeignVisitsData data, UUID id) {
        var local = new LinkedHashSet<>(products(data, id));
        Place place = data.world.places.get(id);
        if (place == null || place.fallen) return Set.of();
        local.removeIf(item -> ForeignEconomy.classify(item) == ForeignEconomy.Good.TROPHY);
        var row = data.world.chronicle.liveEconomy().towns.get(id);
        if (row != null && row.trophyCount > 0 && row.trophy != null && !row.trophy.isBlank()) local.add(row.trophy);
        return Collections.unmodifiableSet(local);
    }

    public static int tradePopulation(ForeignVisitsData data, UUID id) {
        Place p = data.world.places.get(id);
        return p == null || p.fallen ? 0 : Math.max(0, p.population);
    }

    public static List<String> tradeRegions(ForeignVisitsData data, UUID id) {
        Place p = data.world.places.get(id);
        return p == null || p.fallen ? List.of() : p.geo.biomes();
    }

    List<Person> residents(UUID home) {
        return people.values().stream().filter(person -> !person.rememberedCommon && home.equals(person.home))
                .sorted(java.util.Comparator.comparing(person -> person.id)).toList();
    }

    List<Person> residentCommons(UUID home) {
        return people.values().stream().filter(p->p.rememberedCommon && home.equals(p.home))
                .sorted(java.util.Comparator.comparing(p->p.id)).toList();
    }

    String name(ForeignVisitsData data, UUID id, String fallback) {
        if (id == null) return fallback;
        var faction = data.factions.get(id);
        return faction != null ? faction.name() : localNames.getOrDefault(id, fallback);
    }

    boolean note(ForeignVisitsData data, String kind, long day, UUID from, UUID to, UUID person,
                         UUID visit, int amount) {
        return note(data, kind, day, from, to, person, visit, amount, null, null, false);
    }

    boolean note(ForeignVisitsData data, String kind, long day, UUID from, UUID to, UUID person,
                 UUID visit, int amount, ForeignEconomy.Good good, Integer before, boolean sinceFounding) {
        Place first = places.get(from), second = places.get(to);
        if (first != null) day = Math.max(day, first.founded);
        if (second != null) day = Math.max(day, second.founded);
        String fallback = person == null ? "" : data.world.intelligence.formerName(person);
        if (person != null && people.containsKey(person)) fallback = people.get(person).name;
        if (fallback == null && first != null) {
            var faction = data.factions.get(from);
            if (faction != null && person.equals(faction.personId())) fallback = first.leaderName;
        }
        if (fallback == null) fallback = "";
        var fact = new ForeignHistory.Fact(kind, day, from, to, person, visit, amount,
                name(data, from, ""), name(data, to, ""), fallback, good, before, sinceFounding);
        boolean added = history.add(fact);
        if (added) {
            data.setDirty();
            ForeignLocalChronicle.mirror(data, fact);
        }
        return added;
    }

    @Occurrence(value = "foreign.visit", topic = "foreign", resumes = "visit.arrival")
    static void arrival(ForeignVisitsData data, UUID host, UUID faction, UUID visit, long now) {
        var f = data.factions.get(faction);
        var party = data.visits.get(visit);
        if (f == null || !hasProfile(data, faction) || party == null
                || !party.route().factionId().equals(faction) || !party.route().townId().equals(host)) return;
        markKnown(data, host, faction, now / DAY);
        // 最后一名重要人物留守时，只有普通队员抵达，不能把在家的领队写进来访史。
        // 获知同样要求队伍里真实有具名本人；匿名商队只让本镇知道该势力，不冒充认识领队。
        UUID leader = party.remaining().containsValue(true) ? data.visitingPerson(party) : null;
        if (leader != null) {
            ForeignIntelligence.remember(data, host, leader, ForeignIntelligence.ARRIVAL, now / DAY);
            var actor=data.world.people.get(leader);
            var archive=actor!=null?actor.archive:f.person();
            var job=archive.getCompound("Domains").getCompound("Identity").getString("Profession");
            if(!job.isBlank())ForeignCulture.witness(data,host,leader,new ForeignCulture.Fact("employment",now/DAY,"",host,job));
        }
        data.world.note(data, "arrival", now / DAY, faction, host, leader, visit, 0);
        ForeignLocalChronicle.contact(data, host, faction, now / DAY);
    }

    @Occurrence(value = "foreign.settlement", topic = "foreign", resumes = "visit.arrival")
    static void settled(ForeignVisitsData data, UUID source, UUID host, UUID person, long now) {
        Place p = data.world.places.get(source);
        var f = data.factions.get(source);
        if (p == null || f == null || !f.personId().equals(person) || p.settled || f.deceased()) return;
        p.settled = true;
        if (!p.fallen) p.population = Math.max(1, p.population - 1);
        markKnown(data, host, source, now / DAY);
        ForeignIntelligence.remember(data, host, person, ForeignIntelligence.SETTLED, now / DAY);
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
        p.leaderMonth = Math.max(p.leaderMonth, monthOf(p, day));
        if (data.world.note(data, kind, day, id, visit.route().townId(), f.personId(), visit.id(), 0)
                && died && !p.fallen) decrement(p);
    }

    /** 由主世界来访排期的 40 刻脉冲驱动。无人在场或所有本镇已移除也继续推进。 */
    static void tick(ForeignVisitsData data, ServerLevel level, List<Town> hosts, long now) {
        tick(data, level, hosts, now, net.minecraft.Util.backgroundExecutor());
    }

    static void tick(ForeignVisitsData data, ServerLevel level, List<Town> hosts, long now,
                     java.util.concurrent.Executor executor) {
        ForeignWorld w = data.world;
        if (hosts.isEmpty() && w.places.isEmpty() && data.factions.isEmpty() && !w.chronicle.pending()) return;
        long day = now / DAY;
        if (w.anchor == Long.MIN_VALUE) {
            w.anchor = day;
            data.setDirty();
        }
        w.foundedThisPulse = false;
        w.chronicle.poll(data, level, true, executor);
        if (!hosts.isEmpty()) {
            Town host = hosts.get(Math.floorMod(w.hostCursor++, hosts.size()));
            if (!host.name().equals(w.localNames.put(host.id(), host.name()))) data.setDirty();
            w.discover(data, level, hosts, host, day);
            w.reveal(data, host, day, hostilityEnabled());
        }
        w.simulate(data, level, day);
        var available = new ArrayList<>(w.places.values());
        for (int i = 0; i < Math.min(available.size(), BUDGET); i++) {
            var p = available.get(Math.floorMod(w.townCursor++, available.size()));
            if (!p.fallen) {
                long through = Math.min(Math.min(day, w.seasonDay + SEASON - 1), p.founded + (p.month + 1) * MONTH - 1);
                ForeignLife.advance(data, p, through);
                w.replaceLeader(data, p);
            }
        }
    }

    // 先处理全区最早的待办日期。同一天所有镇结算完才交换货物，重载从上次完整日期继续。
    private void simulate(ForeignVisitsData data, ServerLevel level, long day) {
        if (places.isEmpty()) return;
        if (seasonDay == Long.MIN_VALUE) {
            long start = places.values().stream().filter(p -> !p.fallen)
                    .mapToLong(p -> p.founded + p.month * MONTH).min().orElse(day);
            seasonDay = anchor + Math.floorDiv(start - anchor, SEASON) * SEASON;
            data.setDirty();
        }
        var active = places.values().stream().filter(p -> !p.fallen)
                .sorted(java.util.Comparator.comparing(p -> p.id)).toList();
        if (active.isEmpty()) return;
        int budget = CATCH_UP;
        while (budget > 0) {
            long next = seasonDay + SEASON;
            for (Place p : active) if (!p.fallen)
                next = Math.min(next, p.founded + (p.month + 1) * MONTH);
            if (next > day) break;
            for (Place p : active) {
                if (p.fallen || p.founded + (p.month + 1) * MONTH != next) continue;
                advance(data, level, p, next);
                budget--;
            }
            if (next == seasonDay + SEASON) {
                seasonDay = next;
                chronicle.season(data, level, next);
                data.setDirty();
                budget--;
                if (foundedThisPulse) break;
            }
        }
    }

    static ServerLevel dimension(ServerLevel level, String dimension) {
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
        if (old == null && chronicle.years > 0 && chronicle.request(data, actual, host, day)) return;
        int target = 4 + Math.floorMod((int)level.getSeed() ^ Math.floorDiv(x, 6000) * 31 ^ Math.floorDiv(z, 6000), 3);
        boolean ancient = true;
        if (old == null) {
            if (fullRegion(host.dimension(), x, z)) return;
            int count = 0;
            boolean hasEnemy = false;
            for (Place p : places.values()) {
                if (!p.geo.visible(host, false)) continue;
                if (p.fallen) {
                    // 补入的是新建立的镇，而非一座假装早已有之的旧镇。
                    if (day < p.fallenDay + SEASON) return;
                    ancient = false;
                } else {
                    count++;
                    hasEnemy |= p.hostile || relation(data, p.id, host.id()) <= -50;
                }
            }
            if (count >= target) {
                // A full legacy region predates hostile factions. With explicit opt-in, add
                // at most one newer candidate instead of quietly turning an old friend hostile.
                if (hasEnemy || !hostilityEnabled()) return;
                ancient = false;
            }
        }
        long seed = level.getSeed() ^ (long)x * 341873128712L ^ (long)z * 132897987541L ^ places.size();
        RandomSource r = RandomSource.create(seed);
        long founded = ancient ? Math.min(day, anchor - 1 - r.nextInt(TownCalendar.DAYS_PER_YEAR)) : day;
        found(data, actual, x, z, old, founded, day, r, ancient, null);
    }

    /** Friendly regional records remain discoverable on the normal pulse. Unknown enemy history stays backstage. */
    void reveal(ForeignVisitsData data, Town host, long day, boolean enabled) {
        Long first = hostFirstDay.get(host.id());
        if (first == null) {
            hostFirstDay.put(host.id(), day);
            data.setDirty();
            first = day;
        }
        for (Place p : places.values()) {
            if (!p.hostile && !p.fallen && p.geo.visible(host, false))
                markKnown(data, host.id(), p.id, day);
        }
        long elapsedMonth = Math.floorDiv(day - first, MONTH);
        if (!enabled || elapsedMonth < 1 || elapsedMonth <= hostRevealMonth.getOrDefault(host.id(), 0L)) return;
        var options = places.values().stream().filter(p -> p.hostile && !p.fallen && p.geo.visible(host, false)
                && !known(data, host, p.id)).toList();
        if (options.isEmpty()) return;
        var r = RandomSource.create(host.id().getLeastSignificantBits() ^ (elapsedMonth * 0x9e3779b97f4a7c15L));
        Place best = null;
        double priority = Double.POSITIVE_INFINITY;
        for (Place p : options) {
            double draw = -Math.log(Math.max(Double.MIN_VALUE, r.nextDouble()))
                    * Math.max(1d, Math.sqrt(p.geo.distanceSquared(host)));
            if (draw < priority) { best = p; priority = draw; }
        }
        if (best != null) {
            markKnown(data, host.id(), best.id, day);
            hostRevealMonth.put(host.id(), elapsedMonth);
        }
    }

    @Occurrence(value = "foreign.founding", topic = "foreign")
    boolean found(ForeignVisitsData data, ServerLevel level, int cx, int cz,
                          ForeignVisitsData.Faction old, long founded, long day, RandomSource r, boolean ancient, ForeignEconomy.TownState immigrant) {
        if (foundedThisPulse || old == null && fullRegion(level.dimension().location().toString(), cx, cz)) return false;
        String dimension = level.dimension().location().toString();
        for (int trial = 0; trial < 24; trial++) {
            double angle = r.nextDouble() * Math.PI * 2;
            int distance = 2001 + r.nextInt(3999);
            int x = immigrant == null ? cx + (int)Math.round(Math.cos(angle) * distance) : immigrant.x;
            int z = immigrant == null ? cz + (int)Math.round(Math.sin(angle) * distance) : immigrant.z;
            if (Math.abs(x) > 29_999_850 || Math.abs(z) > 29_999_850) continue;
            if (old == null && places.values().stream().anyMatch(p -> dimension.equals(p.geo.dimension())
                    && p.geo.distanceSquared(x, z) < 2_000L * 2_000)) continue;
            var f = old;
            if (f == null) {
                var leader = ForeignVisits.newResident(level, BlockPos.ZERO, null);
                if (leader == null) return false;
                assignBackgroundProfession(leader, r);
                f = new ForeignVisitsData.Faction(immigrant == null ? UUID.randomUUID() : immigrant.id, freshName(data, r),
                        new UUID(r.nextLong(), r.nextLong()), ForeignVisits.archive(leader), false);
            }
            if (immigrant != null) setAge(f.person(), founded, RandomSource.create(f.personId().getLeastSignificantBits()));
            int scale = immigrant == null ? r.nextInt(3) : 0;
            int pop = immigrant == null ? r.nextIntBetweenInclusive(POP_MIN[scale], POP_MAX[scale]) : immigrant.population;
            var p = new Place(f.id(), ForeignGeography.sample(level, x, z), founded,
                    scale, pop, Math.max(0, (day - founded) / MONTH));
            // Ensure a region can discover an actual enemy once the switch is enabled, without
            // touching previously created profiles. The initial friendly route remains available.
            if (old == null) {
                var nearby = places.values().stream().filter(q -> !q.fallen && q.geo.dimension().equals(dimension)
                        && q.geo.distanceSquared(cx, cz) <= (long)ForeignGeography.NEAR * ForeignGeography.NEAR).toList();
                p.hostile = nearby.size() >= 2 && nearby.stream().noneMatch(q -> q.hostile);
            }
            p.leaderMonth = p.month;
            p.recruitmentMonth = p.month;
            data.factions.put(f.id(), f);
            places.put(p.id, p);
            String leaderName = data.archivedName(f.personId(), level.registryAccess());
            if (leaderName != null) p.leaderName = leaderName;
            int count = r.nextIntBetweenInclusive(KEY_MIN[scale], KEY_MAX[scale]);
            for (int i = f.deceased() ? 0 : 1; i < count; i++) {
                var resident = ForeignVisits.newResident(level, BlockPos.ZERO, null);
                if (resident == null) break;
                assignBackgroundProfession(resident, r);
                UUID id = new UUID(r.nextLong(), r.nextLong());
                var person = new Person(id, p.id, resident.getName().getString(), ForeignVisits.archive(resident), p.id);
                if (immigrant != null) setAge(person.archive, founded, RandomSource.create(id.getLeastSignificantBits()));
                person.lastMonth = p.month;
                people.put(id, person);
            }
            foundedThisPulse = true;
            note(data, ancient ? "prehistory" : "founding", p.founded, p.id, null, null, null, p.population);
            if (ancient && p.founded + MONTH < anchor) {
                int change = p.population < POP_MAX[scale] ? 1 : -1;
                p.population += change;
                note(data, "early", p.founded + MONTH, p.id, null, null, null, change, null, p.population - change, false);
            }
            return true;
        }
        return false;
    }

    String freshName(ForeignVisitsData data, RandomSource r) {
        int start = r.nextInt(FIRST.length * LAST.length);
        for (int i = 0; i < FIRST.length * LAST.length; i++) {
            int n = (start + i) % (FIRST.length * LAST.length);
            String name = FIRST[n / LAST.length] + LAST[n % LAST.length];
            if (!localNames.containsValue(name)
                    && data.factions.values().stream().noneMatch(f -> f.name().equals(name))) return name;
        }
        return Integer.toString(data.factions.size() + 1);
    }

    static long monthOf(Place p, long day) {
        return Math.max(0, Math.floorDiv(day - p.founded, MONTH));
    }

    /** 创镇上限叠加已存本地物产类别；只影响后续增长和迁入上限，不改初始规模或旧档。 */
    static int capacity(Place p) {
        return p.seasonalCapacity > 0 ? p.seasonalCapacity : ForeignPopulation.capacity(POP_MAX[p.scale], p.geo.products());
    }

    static int populationStep(Place p, long months) {
        return populationStep(p, months, capacity(p));
    }

    static int populationStep(Place p, long months, int capacity) {
        int before = p.population;
        if (p.fallen || months <= 0) return 0;
        var result = ForeignPopulation.advance(p.population, p.populationCarry, capacity, MONTHLY_R, months);
        p.population = result.population();
        p.populationCarry = result.carry();
        return p.population - before;
    }

    static void decrement(Place p) {
        if (p.population > 1) p.population--;
    }

    @Occurrence(value = "foreign.month", topic = "foreign")
    private void advance(ForeignVisitsData data, ServerLevel level, Place p, long day) {
        long updated = ForeignSeasons.next(p.month, monthOf(p, day), 1);
        if (updated <= p.month) return;
        p.month = updated;
        ForeignLife.advance(data, p, day);
        int change = populationStep(p, 1);
        advanceArchive(data, p, day);
        if (change != 0) note(data, "population", day, p.id, null, null, null, change, null, p.population - change, false);
        replenish(data, level, p);
        data.setDirty();
    }

    static int rosterTarget(int scale, int population) {
        return Math.min(Math.max(KEY_MIN[scale], population / 10), Math.max(1, population - 1));
    }

    private void replenish(ForeignVisitsData data, ServerLevel level, Place p) {
        if (p.recruitmentMonth >= p.month) return;
        p.recruitmentMonth = p.month;
        data.setDirty();
        int living = residents(p.id).size() + (absent(data, p.id) ? 0 : 1);
        if (living >= rosterTarget(p.scale, p.population)) return;
        ServerLevel actual = dimension(level, p.geo.dimension());
        if (actual == null) return;
        // A slot on a caravan or battlefield is not an unassigned resident to turn into a new person.
        if(Migrants.ordinary(data,p.id)<=0){
            var remembered=residentCommons(p.id).stream().filter(a->!ForeignLife.away(data,p,a.id)).findFirst().orElse(null);
            if(remembered!=null){
                remembered.rememberedCommon=false;
                remembered.lastMonth=p.month;
                replaceLeader(data,p);
            }
            return;
        }
        // Real standard identity generation, transient only, never added to a level.
        var resident = ForeignVisits.newResident(actual, BlockPos.ZERO, null);
        if (resident == null) return;
        assignBackgroundProfession(resident,
                RandomSource.create(p.id.getLeastSignificantBits() ^ (p.month * 0x9e3779b97f4a7c15L)));
        var draw = RandomSource.create(p.id.getMostSignificantBits() ^ Long.rotateLeft(p.month, 23));
        UUID id = new UUID(draw.nextLong(), draw.nextLong());
        var archive = ForeignVisits.archive(resident);
        long entry = p.founded + p.month * MONTH;
        setAge(archive, entry, draw);
        var person = new Person(id, p.id, resident.getName().getString(), archive, p.id);
        person.lastMonth = p.month;
        people.put(id, person);
        replaceLeader(data, p);
    }

    private static void assignBackgroundProfession(com.bmf.bmfstown.entity.Resident resident, RandomSource random) {
        // A foreign occupation is not a novel unlock or quota for any local player settlement.
        resident.getIdentity().setProfession(BACKGROUND_PROFESSIONS[random.nextInt(INITIAL_CAREER_COUNT)]);
    }

    private static void setAge(CompoundTag archive, long entry, RandomSource draw) {
        var generated = new com.bmf.bmfstown.entity.domain.Identity();
        generated.ensureAging(entry, draw);
        var identity = archive.getCompound("Domains").getCompound("Identity");
        identity.putLong("BirthDay", generated.birthDay());
        identity.putLong("LifespanDays", generated.lifespanDays());
        identity.putLong("ArrivalDay", entry);
    }

    private void advanceArchive(ForeignVisitsData data, Place p, long day) {
        // 旧档领队已故或迁居时，即使存量候选早已满，也要接替。不改变在途身份。
        replaceLeader(data, p);
        prepareLeader(data, p.id, day);
        for (Person person : residents(p.id)) {
            if (person.lastMonth >= p.month) continue;
            if (ForeignLife.away(data,p,person.id)) {person.lastMonth=p.month;continue;}
            if (person.lastMonth != Long.MIN_VALUE)
                practice(person.archive, p.month - person.lastMonth, p.population < POP_MIN[p.scale]);
            person.lastMonth = p.month;
        }
    }

    /** Settle at home before a real departure; callers must not detach and reuse this tag. */
    static void prepareLeader(ForeignVisitsData data, UUID id, long day) {
        var p = data.world.places.get(id);
        var f = data.factions.get(id);
        if (p == null || f == null || p.fallen || absent(data, id) || data.personIsAway(id)) return;
        long end = monthOf(p, day);
        if (p.leaderMonth == Long.MIN_VALUE) {
            p.leaderMonth = end;
            data.setDirty();
        } else if (end > p.leaderMonth) {
            practice(f.person(), end - p.leaderMonth, p.population < POP_MIN[p.scale]);
            p.leaderMonth = end;
            data.setDirty();
        }
    }

    /** Do not replay skill advancement events, grant perks, transform gear, or invent achievements. */
    static void practice(CompoundTag archive, long months, boolean recovering) {
        var domains = archive.getCompound("Domains");
        var job = ProfessionType.byName(domains.getCompound("Identity").getString("Profession"));
        if (!job.isReal() || job.mainSkill() == null || !domains.contains("Growth")) return;
        var growth = domains.getCompound("Growth");
        var skills = growth.getCompound("Skills");
        String key = job.mainSkill().getSerializedName();
        int old = Math.max(0, skills.getInt(key));
        if (!growth.getBoolean("ProductionSkillsSplit")) {
            // 旧外镇档案可能从未实体化过；复用现行拆分规则，避免练习从零开始被旧合成经验覆盖。
            var migrated = new com.bmf.bmfstown.entity.domain.Growth();
            migrated.loadFrom(growth, job);
            old = migrated.skillXp(job.mainSkill());
        }
        // 等级和可选节点都由真实经验派生；不替玩家选分支、不派发本镇晋级事件。
        int max = SkillTiers.floorXp(SkillTiers.MAX_TIER);
        if (old >= max || months <= 0) return; // 已有超额经验不回退
        int rate = recovering ? ARCHIVE_PRACTICE_PER_MONTH / 2 : ARCHIVE_PRACTICE_PER_MONTH;
        int updated = (int)Math.min(max, old + Math.min(months, max) * rate);
        skills.putInt(key, updated);
        growth.put("Skills", skills);
    }

    void replaceLeader(ForeignVisitsData data, Place p) {
        var current = data.factions.get(p.id);
        if (current == null || p.fallen || !absent(data, p.id) || data.personIsAway(p.id)) return;
        var options = residents(p.id).stream().filter(a->!ForeignLife.away(data,p,a.id) && !migrants.active.containsKey(a.id)).toList();
        if (options.isEmpty()) return;
        // Stable slot rotation for deterministic save/reload. An old person remains in archival access.
        Person next = options.stream().min(java.util.Comparator.comparing(person -> person.id)).orElseThrow();
        if (!people.containsKey(current.personId())) {
            people.put(current.personId(), new Person(current.personId(), p.leaderOrigin, p.leaderName,
                    current.person(), null));
        }
        people.remove(next.id);
        data.factions.put(p.id, new ForeignVisitsData.Faction(p.id, current.name(), next.id, next.archive, false));
        p.leaderMonth = next.lastMonth == Long.MIN_VALUE ? p.month : next.lastMonth;
        p.leaderName = next.name;
        p.leaderOrigin = next.origin;
        p.settled = false;
        data.invalidatePersonIndex();
        data.setDirty();
    }

    public record Expedition(UUID faction, UUID person, UUID token, CompoundTag archive) {}

    static RaidForces raidForces(ServerLevel level, UUID id) {
        var data = ForeignVisitsData.get(level);
        var p = data.world.places.get(id);
        if (p == null || p.fallen) return new RaidForces(0, 0);
        return RaidForces.plan(p.population, Migrants.ordinary(data,id));
    }

    public static int availableNativePopulation(ServerLevel level, UUID faction) {
        return Migrants.ordinary(ForeignVisitsData.get(level),faction);
    }

    static int availableNativePopulation(ForeignVisitsData data, UUID faction) {
        return availableNativePopulation(data, faction, data.world.residents(faction).size());
    }

    static int availableNativePopulation(ForeignVisitsData data, UUID faction,int named) {
        var p = data.world.places.get(faction);
        if (p == null || p.fallen) return 0;
        int away = (int)data.world.returning.values().stream().filter(r -> faction.equals(r.contract().faction())
                && r.contract().person() == null).count();
        return Math.max(0, p.population - away - Math.max(1, named + data.world.residentCommons(faction).size() + (absent(data, faction) ? 0 : 1)));
    }

    public static Expedition startExpedition(ServerLevel level, UUID faction, boolean sendsImportant) {
        return startExpedition(ForeignVisitsData.get(level), faction,
                TownCalendar.absoluteDay(level.getServer().overworld()), sendsImportant);
    }

    static Expedition startExpedition(ForeignVisitsData data, UUID faction, long day, boolean sendsImportant) {
        var p = data.world.places.get(faction);
        if (p == null || p.fallen || p.expeditionToken != null || sendsImportant && data.personIsAway(faction)) return null;
        if (sendsImportant && !ForeignLife.beforeDeparture(data, faction, day)) return null;
        data.world.replaceLeader(data, p);
        var f = data.factions.get(faction);
        if (f == null || sendsImportant && (absent(data, faction) || ForeignLife.away(data,p,f.personId()) || data.world.residents(faction).stream().noneMatch(a->!ForeignLife.away(data,p,a.id))
                || p.population <= 1)) return null; // last important person stays behind
        if (sendsImportant) prepareLeader(data, faction, day);
        p.expeditionToken = UUID.randomUUID();
        p.expeditionPerson = sendsImportant ? f.personId() : null;
        data.setDirty();
        return new Expedition(faction, p.expeditionPerson, p.expeditionToken,
                sendsImportant ? f.person().copy() : null);
    }

    public static boolean bindExpedition(ServerLevel level, Expedition expedition, UUID entity) {
        var data = ForeignVisitsData.get(level);
        var p = data.world.places.get(expedition.faction());
        if (entity == null || !matches(p, expedition) || expedition.person() == null
                || p.expeditionEntity != null && !p.expeditionEntity.equals(entity)) return false;
        p.expeditionEntity = entity;
        data.setDirty();
        return true;
    }

    private static boolean matches(Place place, Expedition ticket) {
        return place != null && ticket.token() != null && ticket.token().equals(place.expeditionToken)
                && java.util.Objects.equals(ticket.person(), place.expeditionPerson);
    }

    public static boolean finishExpedition(ServerLevel level, Expedition expedition, CompoundTag archive, boolean died) {
        return finishExpedition(ForeignVisitsData.get(level), expedition, archive, died,
                TownCalendar.absoluteDay(level.getServer().overworld()));
    }

    static boolean finishExpedition(ForeignVisitsData data, Expedition expedition, CompoundTag archive, boolean died, long day) {
        var p = data.world.places.get(expedition.faction());
        if (!matches(p, expedition)) return false;
        var f = data.factions.get(p.id);
        if (expedition.person() != null && (f == null || !f.personId().equals(expedition.person()))) return false;
        UUID entity = p.expeditionEntity;
        p.expeditionToken = null;
        p.expeditionPerson = null;
        p.expeditionEntity = null;
        settlePerson(data, expedition, archive, died, day, p, f, entity);
        data.setDirty();
        return true;
    }

    static boolean startReturn(ForeignVisitsData data, UUID actor, Returning r) {
        var p = data.world.places.get(r.contract().faction());
        if (!matches(p, r.contract()) || data.world.returning.containsKey(actor)
                || p.expeditionEntity != null && !actor.equals(p.expeditionEntity)) return false;
        data.world.returning.put(actor, r);
        p.expeditionToken = null;
        p.expeditionPerson = null;
        p.expeditionEntity = null;
        data.setDirty();
        return true;
    }

    static boolean finishReturn(ForeignVisitsData data, UUID actor, Returning r, CompoundTag archive, boolean died, long day) {
        if (!data.world.returning.remove(actor, r)) return false;
        var contract = r.contract();
        var p = data.world.places.get(contract.faction());
        var f = data.factions.get(contract.faction());
        if (p != null && contract.person() != null && f != null && f.personId().equals(contract.person()))
            settlePerson(data, contract, archive, died, day, p, f, actor);
        else if (died && contract.person() == null) nativeCasualty(data, contract.faction(), actor);
        data.setDirty();
        return true;
    }

    private static void settlePerson(ForeignVisitsData data, Expedition expedition, CompoundTag archive,
                                     boolean died, long day, Place p, ForeignVisitsData.Faction f, UUID entity) {
        if (expedition.person() != null) {
            data.factions.put(f.id(), new ForeignVisitsData.Faction(f.id(), f.name(), f.personId(),
                    archive != null ? archive.copy() : f.person(), f.deceased() || died));
            p.leaderMonth = Math.max(p.leaderMonth, monthOf(p, day));
            if (died && data.world.note(data, "death", day, p.id, null, f.personId(), expedition.token(), 0)
                    && !p.fallen) {
                // Expedition deaths use the lease for idempotency, plus actor UUID if available.
                if (entity == null || data.world.nativeDeaths.add(entity)) decrement(p);
            } else if (!died && p.fallen && !p.exiled && !f.deceased()) {
                p.exiled = true;
                data.world.note(data, "exile", day, p.id, null, f.personId(), expedition.token(), 0);
            }
            data.world.replaceLeader(data, p);
        }
    }

    public static boolean nativeCasualty(ServerLevel level, UUID faction, UUID entity) {
        return nativeCasualty(ForeignVisitsData.get(level), faction, entity);
    }

    static boolean nativeCasualty(ForeignVisitsData data, UUID faction, UUID entity) {
        var p = data.world.places.get(faction);
        // Callers prove a true death, accepted roster identity and native status.
        if (p == null || p.fallen || entity == null || entity.equals(p.expeditionEntity)
                || !data.world.nativeDeaths.add(entity)) return false;
        decrement(p);
        data.setDirty();
        return true;
    }

    private List<Place> peers(Place p, long day) {
        return places.values().stream().filter(q -> q != p && !q.fallen && q.founded <= day
                && q.geo.dimension().equals(p.geo.dimension())
                && q.geo.distanceSquared(p.geo.x(), p.geo.z()) <= (long)ForeignGeography.FAR * ForeignGeography.FAR)
                .sorted(java.util.Comparator.comparing(q -> q.id)).toList();
    }

    @Occurrence(value = "foreign.migration", topic = "foreign")
    boolean move(ForeignVisitsData data, Person person, Place from, Place to, long day, boolean exile) {
        boolean inRefuge=exile && person.seekingRefuge && person.home==null;
        if (migrants.active.containsKey(person.id) || from == to || (!inRefuge && !from.id.equals(person.home)) || !from.geo.dimension().equals(to.geo.dimension())
                || !inRefuge && ForeignLife.away(data,from,person.id)
                || to.fallen || !inRefuge && from.fallen != exile || day < Math.max(from.founded, to.founded)
                || !person.rememberedCommon && residents(to.id).size() + (absent(data, to.id) ? 0 : 1) >= Math.max(KEY_MAX[to.scale], to.population / 10 + 2)
                || to.population >= capacity(to) || !exile && from.population <= POP_MIN[from.scale]) return false;
        if (!exile && person.lastMonth != Long.MIN_VALUE && monthOf(from, day) > person.lastMonth) {
            practice(person.archive, monthOf(from, day) - person.lastMonth, from.population < POP_MIN[from.scale]);
        }
        person.home = to.id;
        person.seekingRefuge=false;
        person.lastMonth = monthOf(to, day);
        if (!exile) from.population--;
        to.population++;
        if(inRefuge){
            var row=chronicle.liveEconomy().towns.get(to.id);if(row!=null)row.population=to.population;
        }
        note(data, exile ? "refuge" : "migration", day, from.id, to.id, person.id, null, 0);
        return true;
    }

    /** A physical traveller without a surviving home can use the same refuge slots as survivors of a fall.
     * If none is available, retain the person for a later season or normal settlement departure. */
    java.util.Set<UUID> findRefuge(ForeignVisitsData d,long day) {
        var moved=new java.util.HashSet<UUID>();
        for(var fact:List.copyOf(history.livingExiles())) {
            var person=people.get(fact.person()); var from=places.get(fact.from());
            if(person==null || !person.seekingRefuge || person.home!=null || migrants.active.containsKey(person.id))continue;
            long due=ForeignLife.endDay(d,person.archive,person.id,day);
            if(due<=day){
                person.seekingRefuge=false;
                note(d,"death",due,fact.from(),null,person.id,null,0);
                continue;
            }
            if(from!=null){
                for(var to:peers(from,day)) {
                    if(relation(d,from.id,to.id)>=0 && move(d,person,from,to,day,true)){moved.add(person.id);break;}
                }
            } else if(!person.refugeDimension.isEmpty()){
                // Lost place record: the last actual entity position is a valid regional reference, not a fictional birthplace.
                var dest=places.values().stream().filter(q->!q.fallen && q.founded<=day && d.factions.containsKey(q.id)
                        && q.geo.visible(person.refugeDimension,person.refugeX,person.refugeZ,true)
                        && relation(d,fact.from(),q.id)>=0 && q.population<capacity(q)
                        && (person.rememberedCommon || residents(q.id).size()+(absent(d,q.id)?0:1)<Math.max(KEY_MAX[q.scale],q.population/10+2)))
                        .min(java.util.Comparator.comparingLong((Place q)->q.geo.distanceSquared(person.refugeX,person.refugeZ)).thenComparing(q->q.id)).orElse(null);
                if(dest!=null){
                    person.home=dest.id;person.lastMonth=monthOf(dest,day);person.seekingRefuge=false;person.refugeDimension="";
                    dest.population++;
                    var row=chronicle.liveEconomy().towns.get(dest.id);if(row!=null)row.population=dest.population;
                    note(d,"refuge",day,fact.from(),dest.id,person.id,null,0);
                    moved.add(person.id);
                }
            }
        }
        return moved;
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
        var displaced=new java.util.ArrayList<>(residents(p.id));
        displaced.addAll(residentCommons(p.id));
        for (Person person : displaced) {
            if(ForeignLife.away(data,p,person.id))continue;
            boolean taken = false;
            for (Place target : targets) {
                if (target != other && move(data, person, p, target, day, true)) {
                    taken = true;
                    break;
                }
            }
            if (!taken) {
                person.home = null;person.seekingRefuge=true;
                person.refugeDimension=p.geo.dimension();person.refugeX=p.geo.x();person.refugeZ=p.geo.z();
                note(data, "exile", day, p.id, null, person.id, null, 0);
            }
        }
    }
}
