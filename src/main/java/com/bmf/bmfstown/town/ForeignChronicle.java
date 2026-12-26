package com.bmf.bmfstown.town;

import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.domain.AgingRolls;
import com.google.gson.Gson;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import static com.bmf.bmfstown.town.ForeignWorld.*;

/** 一个世界只推进一个未发布区域。后台拥有独立副本，保存点始终指向最近完整的季末。 */
public final class ForeignChronicle {
    private static final Gson JSON = new Gson();
    private static final int YEAR = TownCalendar.DAYS_PER_YEAR;
    private static final int BATCH = 512;
    int years;
    private final ForeignVillageMarkets villages = new ForeignVillageMarkets();
    private final List<Region> regions = new ArrayList<>();
    private Simulation current;
    private CompletableFuture<Simulation> job;
    private long started;
    private int samples;
    private double secondsPerSeason;
    private boolean failed;
    private final Map<UUID, CompoundTag> ready = new LinkedHashMap<>();

    public static void select(ServerLevel level, int years) {
        var data = ForeignVisitsData.get(level);
        var w = data.world;
        if (years < 50 || w.anchor != Long.MIN_VALUE || w.chronicle.years != 0 || !data.factions.isEmpty()) return;
        w.chronicle.years = years;
        data.setDirty();
    }

    record Region(String dimension, int x, int z) {
        boolean covers(Town host) {
            long dx = (long)x - ForeignGeography.centerX(host), dz = (long)z - ForeignGeography.centerZ(host);
            return dimension.equals(host.dimension()) && dx * dx + dz * dz <= (long)ForeignGeography.NEAR * ForeignGeography.NEAR;
        }
    }

    public static String progress(ServerLevel level, Town town) {
        var c = ForeignVisitsData.get(level).world.chronicle;
        var s = c.current;
        if (s == null || !s.region.covers(town)) return "";
        long remaining = c.failed ? -2 : s.done == s.total ? -1 : c.samples < 2 ? 0
                : Math.max(1, Math.round((s.total - s.done) * c.secondsPerSeason));
        return String.join("|", String.valueOf(s.done / 4), String.valueOf(s.total / 4),
                String.valueOf(s.done * 100 / s.total), String.valueOf(s.founded), String.valueOf(s.fallen),
                String.valueOf(s.people), String.valueOf(s.events), String.valueOf(remaining));
    }

    boolean request(ForeignVisitsData data, ServerLevel level, Town host, long day) {
        if (current != null || regions.stream().anyMatch(r -> r.covers(host))) return true;
        int x = ForeignGeography.centerX(host), z = ForeignGeography.centerZ(host);
        Region region = new Region(host.dimension(), x, z);
        long seed = level.getSeed() ^ (long)x * 341873128712L ^ (long)z * 132897987541L ^ host.dimension().hashCode();
        var random = RandomSource.create(seed);
        var w = data.world;
        int nearby = (int)w.places.values().stream().filter(p -> p.geo.visible(host, false)).count();
        int room = MAX_TOWNS - (int)w.places.values().stream().filter(p -> !p.fallen).count();
        if (room <= 0) return true;
        int wanted = Math.min(room, 4 + random.nextInt(3) - nearby);
        var s = new Simulation();
        s.region = region;
        s.seed = seed;
        s.worldSeed = level.getSeed();
        s.mean = Config.LIFESPAN_MEAN_YEARS.get();
        s.sd = Config.LIFESPAN_SD_YEARS.get();
        s.minimum = Config.MIN_REMAINING_YEARS.get();
        s.ageCap = Config.AGE_CAP_YEARS.get();
        s.end = w.anchor + Math.floorDiv(day - w.anchor, SEASON) * SEASON;
        s.total = years * 4L + Math.max(0, (day - w.anchor) / SEASON);
        for (int i = 0; i < 24 * wanted && s.towns.size() < wanted; i++) {
            double angle = random.nextDouble() * Math.PI * 2;
            int distance = 2001 + random.nextInt(3999);
            int px = x + (int)Math.round(Math.cos(angle) * distance), pz = z + (int)Math.round(Math.sin(angle) * distance);
            if (Math.abs(px) > 29_999_850 || Math.abs(pz) > 29_999_850
                    || w.places.values().stream().anyMatch(p -> p.geo.dimension().equals(region.dimension)
                    && p.geo.distanceSquared(px,pz) < 4_000_000L)
                    || s.towns.stream().anyMatch(t -> t.geo.distanceSquared(px,pz) < 4_000_000L)) continue;
            Site t = new Site();
            t.geo = ForeignGeography.sample(level, px, pz);
            t.id = new UUID(random.nextLong(), random.nextLong());
            t.scale = random.nextInt(3);
            t.initial = t.pop = random.nextIntBetweenInclusive(POP_MIN[t.scale], POP_MAX[t.scale]);
            t.start = s.towns.isEmpty() ? 0 : random.nextInt((int)Math.min(Integer.MAX_VALUE, s.total / 2));
            t.hostile = nearby + s.towns.size() == 2;
            s.towns.add(t);
        }
        if (!s.towns.isEmpty() && nearby == 0) {
            for (int i = 0; i < 16 && s.candidates.size() < Math.min(6 - s.towns.size(), room - s.towns.size()); i++) {
                int px = x + random.nextIntBetweenInclusive(-4000,4000), pz = z + random.nextIntBetweenInclusive(-4000,4000);
                if (Math.abs(px) > 29_999_850 || Math.abs(pz) > 29_999_850
                        || s.towns.stream().anyMatch(t -> t.geo.distanceSquared(px,pz) < 4_000_000L)
                        || s.candidates.stream().anyMatch(g -> g.distanceSquared(px,pz) < 4_000_000L)
                        || w.places.values().stream().anyMatch(p -> p.geo.dimension().equals(region.dimension)
                        && p.geo.distanceSquared(px,pz) < 4_000_000L)) continue;
                s.candidates.add(ForeignGeography.sample(level, px, pz));
            }
        }
        if (s.towns.isEmpty()) regions.add(region);
        else current = s;
        data.setDirty();
        return true;
    }

    record Transfer(UUID from, long day, boolean exile) {}
    record Career(UUID id, long entry, long birth, long life, int profession) {}
    static final class Site {
        ForeignGeography geo;
        UUID id;
        int scale, pop, initial;
        double carry;
        long start;
        boolean hostile, external;
        UUID defeatedBy;
        long lostAt;
        List<Career> roster = new ArrayList<>();
    }

    static final class Simulation {
        Region region;
        long worldSeed, seed, end, done, total, people, events;
        int founded, fallen;
        double mean, sd;
        int minimum, ageCap;
        List<Site> towns = new ArrayList<>();
        TreeMap<UUID, Long> recovering = new TreeMap<>();
        TreeMap<UUID, UUID> origins = new TreeMap<>();
        TreeMap<UUID, Transfer> transfers = new TreeMap<>();
        List<ForeignGeography> candidates = new ArrayList<>();
        ForeignEconomy.WorldState market = new ForeignEconomy.WorldState();

        long date(long season) { return end - (total - season) * SEASON; }

        void recruit(Site site, long day, RandomSource r) {
            double life = AgingRolls.rollLifespanYears(r, mean, sd);
            int age = AgingRolls.rollWithinCap(r, AgingRolls.lifespanCapYears(life, minimum, ageCap));
            long birth = AgingRolls.birthDayFrom(day, age, AgingRolls.rollDayOffset(r, AgingRolls.maxDayOffset(life, age, minimum)));
            site.roster.add(new Career(new UUID(r.nextLong(),r.nextLong()), day, birth, (long)(life * YEAR),
                    r.nextInt(BACKGROUND_PROFESSIONS.length)));
            people++;
        }

        Simulation run(int budget) {
            long limit = Math.min(total, done + budget);
            while (done < limit) {
                for (var site : towns) {
                    if (done < site.start || site.pop == 0) continue;
                    long day = date(done);
                    var r = RandomSource.create(seed ^ site.id.getLeastSignificantBits() ^ done * 0x9E3779B97F4A7C15L);
                    if (done == site.start && !site.external) {
                        founded++;
                        events++;
                        int n = r.nextIntBetweenInclusive(KEY_MIN[site.scale], KEY_MAX[site.scale]);
                        for (int i = 0; i < n; i++) recruit(site, day, r);
                    }
                    var row = market.towns.get(site.id);
                    int k = row != null ? row.capacityK : ForeignPopulation.capacity(POP_MAX[site.scale], site.geo.products());
                    for (long month = day + MONTH; month <= day + SEASON; month += MONTH) {
                        Career leader = site.roster.isEmpty() ? null : site.roster.getFirst();
                        for (var it = site.roster.iterator(); it.hasNext();) {
                            Career person = it.next();
                            if (person.birth + person.life > month) continue;
                            it.remove();
                            origins.remove(person.id);
                            transfers.remove(person.id);
                            recovering.remove(person.id);
                            if (site.pop > 1) site.pop--;
                        }
                        if (leader != null && (site.roster.isEmpty() || site.roster.getFirst() != leader)) {
                            events++;
                            site.roster.sort(Comparator.comparing(Career::id));
                        }
                        var growth = ForeignPopulation.advance(site.pop, site.carry, k, MONTHLY_R, 1);
                        site.pop = growth.population();
                        site.carry = growth.carry();
                        if (site.pop < POP_MIN[site.scale])
                            for (Career c : site.roster) recovering.merge(c.id, 1L, Long::sum);
                        if (site.roster.size() < rosterTarget(site.scale, site.pop)) recruit(site, month, r);
                    }
                }
                economy(this);
                done++;
            }
            return this;
        }
    }

    boolean pending() { return current != null; }

    void poll(ForeignVisitsData data, ServerLevel level, boolean publishReady) {
        if (level.getGameTime() % 40 == 0 && !data.world.places.isEmpty()) {
            villages.observe(level, level.getDayTime() / 24000L);
        }
        var s = current;
        if (s == null) return;
        if (job != null) {
            if (!job.isDone()) return;
            try {
                Simulation next = job.join();
                if (current != s || next.seed != s.seed || next.done <= s.done) return;
                current = next;
                secondsPerSeason = (System.nanoTime() - started) / 1e9 / (next.done - s.done);
                samples++;
                failed = false;
                data.setDirty();
            } catch (CompletionException error) {
                if (!failed) com.mojang.logging.LogUtils.getLogger().error("Foreign timeline batch failed", error);
                failed = true;
            } finally {
                job = null;
            }
            s = current;
        }
        if (s.done < s.total) {
            Simulation checkpoint = s;
            started = System.nanoTime();
            job = CompletableFuture.supplyAsync(() -> JSON.fromJson(JSON.toJson(checkpoint), Simulation.class).run(BATCH));
            return;
        }
        var actual = dimension(level, s.region.dimension);
        if (actual == null) return;
        int budget = 4;
        for (Site site : s.towns) {
            for (Career person : site.roster) {
                if (ready.containsKey(person.id)) continue;
                var resident = ForeignVisits.newResident(actual, BlockPos.ZERO, null);
                if (resident == null) return;
                resident.getIdentity().setProfession(BACKGROUND_PROFESSIONS[person.profession]);
                var archive = ForeignVisits.archive(resident);
                var identity = archive.getCompound("Domains").getCompound("Identity");
                identity.putLong("BirthDay", person.birth);
                identity.putLong("LifespanDays", person.life);
                identity.putLong("ArrivalDay", person.entry);
                long slow = s.recovering.getOrDefault(person.id, 0L);
                practice(archive, (s.end - person.entry) / MONTH - slow, false);
                practice(archive, slow, true);
                ready.put(person.id, archive);
                data.setDirty();
                if (--budget == 0) return;
            }
        }
        if (!publishReady) return;
        publish(data, actual, s);
        regions.add(s.region);
        ready.clear();
        current = null;
        samples = 0;
        data.setDirty();
    }

    private void publish(ForeignVisitsData data, ServerLevel level, Simulation s) {
        ForeignWorld w = data.world;
        merge(s);
        for (Site t : s.towns) {
            var p = new Place(t.id, t.geo, s.date(t.start), t.scale, t.pop, (s.total - t.start) * 3);
            p.hostile = t.hostile;
            if (t.defeatedBy != null) {
                p.fallen = true;
                p.fallenDay = t.lostAt;
                w.places.put(p.id, p);
                data.factions.put(p.id, new ForeignVisitsData.Faction(p.id,
                        w.freshName(data, RandomSource.create(p.id.getMostSignificantBits())),
                        new UUID(t.id.getLeastSignificantBits(), t.id.getMostSignificantBits()), new CompoundTag(), true));
                w.note(data, "prehistory", p.founded, p.id, null, null, null, t.initial);
                continue;
            }
            var row = live.towns.get(t.id);
            p.seasonalCapacity = row.capacityK;
            row.trust.forEach((other, trust) -> {
                if (trust != 0) w.relations.put(Pair.of(p.id, other), trust);
            });
            p.populationCarry = t.carry;
            p.recruitmentMonth = p.leaderMonth = p.month;
            w.places.put(t.id, p);
            String name = w.freshName(data, RandomSource.create(t.id.getMostSignificantBits()));
            Career first = t.roster.getFirst();
            data.factions.put(t.id, new ForeignVisitsData.Faction(t.id, name, first.id, ready.get(first.id), false));
            p.leaderOrigin = s.origins.getOrDefault(first.id, p.id);
            p.leaderName = Objects.requireNonNullElse(data.archivedName(first.id, level.registryAccess()), "");
            for (var c : t.roster) {
                if (c == first) continue;
                var archive = ready.get(c.id);
                var actor = net.minecraft.network.chat.Component.Serializer.fromJson(archive.getString("CustomName"), level.registryAccess());
                var person = new Person(c.id, s.origins.getOrDefault(c.id, t.id), actor == null ? "" : actor.getString(), archive, t.id);
                person.lastMonth = p.month;
                w.people.put(c.id, person);
            }
            w.note(data, "prehistory", p.founded, p.id, null, null, null, t.initial);
            if (p.population != t.initial)
                w.note(data, "population", s.end, p.id, null, null, null, p.population - t.initial);
        }
        for (Site t : s.towns) {
            if (t.defeatedBy != null) w.note(data, "fall", t.lostAt, t.id, t.defeatedBy, null, null, 0);
            for (var c : t.roster) {
                var transfer = s.transfers.get(c.id);
                if (transfer != null)
                    w.note(data, transfer.exile ? "refuge" : "migration", transfer.day, transfer.from, t.id, c.id, null, 0);
            }
        }
    }

    void write(CompoundTag root) {
        villages.write(root);
        root.putByteArray("SeasonalTrade", JSON.toJson(live).getBytes(StandardCharsets.UTF_8));
        if (years != 0) root.putInt("HistoryYears", years);
        root.putByteArray("Regions", JSON.toJson(regions).getBytes(StandardCharsets.UTF_8));
        if (current != null) {
            root.putByteArray("PendingRegion", JSON.toJson(current).getBytes(StandardCharsets.UTF_8));
            CompoundTag archives = new CompoundTag();
            ready.forEach((id, tag) -> archives.put(id.toString(), tag.copy()));
            root.put("PendingPeople", archives);
        }
    }

    void read(CompoundTag root) {
        villages.read(root);
        if (root.contains("SeasonalTrade"))
            live = JSON.fromJson(new String(root.getByteArray("SeasonalTrade"), StandardCharsets.UTF_8), ForeignEconomy.WorldState.class);
        years = root.getInt("HistoryYears");
        if (root.contains("Regions"))
            regions.addAll(Arrays.asList(JSON.fromJson(new String(root.getByteArray("Regions"), StandardCharsets.UTF_8), Region[].class)));
        if (root.contains("PendingRegion")) {
            current = JSON.fromJson(new String(root.getByteArray("PendingRegion"), StandardCharsets.UTF_8), Simulation.class);
            CompoundTag archives = root.getCompound("PendingPeople");
            for (String id : archives.getAllKeys()) ready.put(UUID.fromString(id), archives.getCompound(id));
        }
    }

    private ForeignEconomy.WorldState live = new ForeignEconomy.WorldState();
    private static ForeignEconomy.SeasonInput input(ForeignEconomy.WorldState state, long seed) {
        var in = new ForeignEconomy.SeasonInput();
        in.seed = seed;
        in.season = state.nextSeason;
        in.allowInternalConflict = true;
        in.allowExternalFounding = false;
        in.maxActiveTowns = MAX_TOWNS;
        in.maxTowns = Integer.MAX_VALUE;
        return in;
    }

    private static ForeignEconomy.TownState sync(ForeignEconomy.WorldState state, UUID id, ForeignGeography geo,
                                                int population, Collection<String> jobs) {
        var row = state.towns.get(id);
        if (row == null) row = ForeignEconomy.addTown(state, id, geo.dimension(), geo.x(), geo.z(),
                geo.products(), jobs, population, state.nextSeason, false);
        row.population = population;
        row.professions.clear();
        if (row.learnedProfessions != null) row.professions.addAll(row.learnedProfessions);
        for (var job : jobs) {
            String profession = ForeignEconomy.normalizeProfession(job);
            if (!profession.isBlank()) row.professions.add(profession);
        }
        return row;
    }

    private static String profession(CompoundTag archive) {
        return archive.getCompound("Domains").getCompound("Identity").getString("Profession");
    }

    private static void economy(Simulation s) {
        var in = input(s.market, s.seed);
        for (Site t : s.towns) {
            if (t.start > s.done || t.pop == 0) continue;
            var jobs = t.roster.stream().map(c -> BACKGROUND_PROFESSIONS[c.profession].getSerializedName()).toList();
            var row = sync(s.market, t.id, t.geo, t.pop, jobs);
            row.protectedResidents = t.roster.size();
        }
        if (!s.candidates.isEmpty() && s.done + 1 < s.total) {
            in.allowExternalFounding = true;
            for (var geo : s.candidates)
                in.sites.add(new ForeignEconomy.SiteCandidate(geo.dimension(), geo.x(), geo.z(), geo.products()));
        }
        var out = ForeignEconomy.advance(s.market, in);
        for (var e : out.events) {
            switch (e.type()) {
                case EXTERNAL_TOWN_FOUNDED -> {
                    var row = s.market.towns.get(e.town());
                    var geo = s.candidates.stream().filter(g -> g.x() == row.x && g.z() == row.z).findFirst().orElseThrow();
                    s.candidates.remove(geo);
                    var site = new Site();
                    site.id = row.id;
                    site.geo = geo;
                    site.pop = site.initial = row.population;
                    site.start = s.done + 1;
                    site.external = true;
                    var draw = RandomSource.create(row.id.getLeastSignificantBits());
                    int count = draw.nextIntBetweenInclusive(KEY_MIN[site.scale], KEY_MAX[site.scale]);
                    for (int i = 0; i < count; i++) s.recruit(site, s.date(site.start), draw);
                    s.towns.add(site);
                    s.founded++;
                    s.events++;
                }
                case TOWN_COLLAPSED -> {
                    var lost = s.towns.stream().filter(t -> t.id.equals(e.town())).findFirst().orElseThrow();
                    lost.defeatedBy = e.other();
                    lost.lostAt = s.date(s.done + 1);
                    s.fallen++;
                    s.events++;
                }
                case RAID, TRUCE, GOODS_ARRIVED -> {
                    int delta = e.type() == ForeignEconomy.EventType.RAID ? -20 : e.type() == ForeignEconomy.EventType.TRUCE ? e.amount() : 1;
                    var row = s.market.towns.get(e.town());
                    var other = s.market.towns.get(e.other());
                    if (row != null && other != null) {
                        int trust = Math.clamp((long)row.trust.getOrDefault(other.id, 0) + delta, -100, 100);
                        row.trust.put(other.id, trust);
                        other.trust.put(row.id, trust);
                        s.events++;
                    }
                }
                default -> {}
            }
        }
        for (Site t : s.towns) {
            var row = s.market.towns.get(t.id);
            if (row != null) t.pop = row.population;
        }
        long day = s.date(s.done + 1);
        var ordered = s.towns.stream().filter(t -> t.start <= s.done).sorted(Comparator.comparing(t -> t.id)).toList();
        var moved = new HashSet<UUID>();
        for (Site t : ordered) {
            if (t.roster.isEmpty() || t.defeatedBy == null) continue;
            for (Career c : t.roster.stream().skip(1).sorted(Comparator.comparing(Career::id)).toList()) {
                var target = ordered.stream().filter(q -> q.pop > 0 && !q.id.equals(t.defeatedBy)
                        && q.geo.dimension().equals(t.geo.dimension())
                        && q.geo.distanceSquared(t.geo.x(), t.geo.z()) <= (long)ForeignGeography.FAR * ForeignGeography.FAR
                        && room(q.pop, q.scale, q.roster.size(), s.market.towns.get(q.id).capacityK)).findFirst().orElse(null);
                if (target != null) relocate(s, t, target, c, day, true, moved);
                else {
                    s.origins.remove(c.id);
                    s.transfers.remove(c.id);
                    s.recovering.remove(c.id);
                }
            }
            s.recovering.remove(t.roster.getFirst().id);
            t.roster.clear();
        }
        for (Site t : ordered) {
            if (t.pop <= POP_MIN[t.scale]) continue;
            var draw = migrationDraw(s.worldSeed, t.id, day);
            if (draw.nextInt(4) != 0) continue;
            var locals = t.roster.stream().skip(1).filter(c -> !moved.contains(c.id))
                    .sorted(Comparator.comparing(Career::id)).toList();
            if (locals.isEmpty()) continue;
            Site target = destination(ordered, t.geo, t.id, q -> q.id, q -> q.geo, q -> q.pop,
                    q -> s.market.towns.get(q.id).capacityK, q -> s.market.towns.get(t.id).trust.getOrDefault(q.id, 0),
                    q -> q.pop > 0 && room(q.pop, q.scale, q.roster.size(), s.market.towns.get(q.id).capacityK));
            if (target == null) continue;
            Career c = locals.get(draw.nextInt(locals.size()));
            t.roster.remove(c);
            t.pop--;
            s.market.towns.get(t.id).population--;
            relocate(s, t, target, c, day, false, moved);
        }
    }

    private static void relocate(Simulation s, Site from, Site to, Career c, long day, boolean exile, Set<UUID> moved) {
        to.roster.add(c);
        to.pop++;
        s.market.towns.get(to.id).population++;
        s.origins.putIfAbsent(c.id, from.id);
        s.transfers.put(c.id, new Transfer(from.id, day, exile));
        moved.add(c.id);
        s.events++;
    }

    private static RandomSource migrationDraw(long seed, UUID id, long day) {
        return RandomSource.create(seed ^ id.getLeastSignificantBits() ^ day * 0x9E3779B97F4A7C15L);
    }

    private static boolean room(int population, int scale, int named, int capacity) {
        return population < capacity && named < Math.max(KEY_MAX[scale], population / 10 + 2);
    }

    private static <T> T destination(List<T> towns, ForeignGeography from, UUID origin, Function<T, UUID> id,
                                     Function<T, ForeignGeography> geo, ToIntFunction<T> population,
                                     ToIntFunction<T> capacity, ToIntFunction<T> trust, Predicate<T> available) {
        return towns.stream().filter(q -> !origin.equals(id.apply(q)) && from.dimension().equals(geo.apply(q).dimension())
                        && trust.applyAsInt(q) >= 0 && available.test(q))
                .max(Comparator.comparingDouble(q -> trust.applyAsInt(q)
                        + 100.0 * (capacity.applyAsInt(q) - population.applyAsInt(q)) / capacity.applyAsInt(q)
                        - Math.sqrt(from.distanceSquared(geo.apply(q).x(), geo.apply(q).z())) / 1000.0)).orElse(null);
    }

    private void merge(Simulation s) {
        long shift = live.nextSeason - s.market.nextSeason;
        for (var row : s.market.towns.values()) {
            row.foundedSeason += shift;
            row.lastImport.replaceAll((g, n) -> n + shift);
            live.towns.put(row.id, row);
        }
        for (var ship : s.market.shipments) {
            ship.id = live.nextShipmentId++;
            ship.departSeason += shift;
            ship.arriveSeason += shift;
            ship.returnSeason += shift;
            live.shipments.add(ship);
        }
    }

    int peak(UUID id) {
        var row = live.towns.get(id);
        return row == null ? 0 : row.peakPopulation;
    }

    void season(ForeignVisitsData data, ServerLevel level, long day) {
        var w = data.world;
        var in = input(live, level.getSeed());
        var active = w.places.values().stream().filter(p -> !p.fallen && p.founded <= day)
                .sorted(Comparator.comparing(p -> p.id)).toList();
        for (var row : live.towns.values()) {
            var p = w.places.get(row.id);
            if (p == null || p.fallen) row.active = false;
        }
        var markets = villages.allocation(active, day);
        for (var p : active) {
            var jobs = new ArrayList<String>();
            for (var person : w.residents(p.id)) jobs.add(profession(person.archive));
            if (!absent(data, p.id) && !data.personIsAway(p.id) && p.expeditionPerson == null)
                jobs.add(profession(data.factions.get(p.id).person()));
            var row = sync(live, p.id, p.geo, p.population, jobs);
            row.villageMarket = markets.contains(p.id);
            row.protectedResidents = w.residents(p.id).size() + (absent(data,p.id) ? 0 : 1);
            for (var q : active) if (p != q && p.geo.dimension().equals(q.geo.dimension()))
                row.trust.put(q.id, relation(data, p.id, q.id));
        }
        if (current == null && !w.foundedThisPulse && active.size() < MAX_TOWNS && !regions.isEmpty()) {
            var rng = RandomSource.create(level.getSeed() ^ day * 0x9e3779b97f4a7c15L);
            var region = regions.get(rng.nextInt(regions.size()));
            ServerLevel actual = dimension(level, region.dimension);
            if (actual != null) {
                for (int i = 0; i < 6; i++) {
                    int x = region.x + rng.nextIntBetweenInclusive(-4000, 4000);
                    int z = region.z + rng.nextIntBetweenInclusive(-4000, 4000);
                    if (Math.abs(x) > 29_999_850 || Math.abs(z) > 29_999_850 || w.places.values().stream().anyMatch(
                            p -> p.geo.dimension().equals(region.dimension) && p.geo.distanceSquared(x, z) < 4_000_000L)) continue;
                    var geo = ForeignGeography.sample(actual, x, z);
                    in.sites.add(new ForeignEconomy.SiteCandidate(geo.dimension(), x, z, geo.products()));
                }
                in.allowExternalFounding = !in.sites.isEmpty();
            }
        }
        var out = ForeignEconomy.advance(live, in);
        for (var p : active) {
            var row = live.towns.get(p.id);
            p.population = row.population;
            p.seasonalCapacity = row.capacityK;
        }
        for (var e : out.events) {
            switch (e.type()) {
                case EXTERNAL_TOWN_FOUNDED -> {
                    var row = live.towns.get(e.town());
                    var actual = dimension(level, row.dimension);
                    if (actual == null || !w.found(data, actual, row.x, row.z, null, day, day,
                            RandomSource.create(row.id.getLeastSignificantBits()), false, row)) live.towns.remove(row.id);
                }
                case TOWN_COLLAPSED -> w.fall(data, w.places.get(e.town()), w.places.get(e.other()), day);
                case TRUCE -> adjust(data, e.town(), e.other(), e.amount(), day * 24000L);
                case RAID -> {
                    adjust(data, e.town(), e.other(), -20, day * 24000L);
                    w.note(data, "conflict", day, e.town(), e.other(), null, null, e.amount());
                }
                case CONFLICT -> w.note(data, "loss", day, e.town(), e.other(), null, null, e.amount());
                case GOODS_ARRIVED -> {
                    adjust(data, e.town(), e.other(), 1, day * 24000L);
                    w.note(data, "delivery", day, e.town(), e.other(), null, null, e.amount());
                }
                default -> {}
            }
        }
        var moved = new HashSet<UUID>();
        for (var p : active) {
            var r = migrationDraw(level.getSeed(), p.id, day);
            if (p.fallen) continue;
            var locals = w.residents(p.id).stream().filter(a -> !moved.contains(a.id))
                    .sorted(Comparator.comparing(a -> a.id)).toList();
            if (locals.isEmpty() || p.population <= POP_MIN[p.scale] || r.nextInt(4) != 0) continue;
            var target = destination(active, p.geo, p.id, q -> q.id, q -> q.geo, q -> q.population,
                    ForeignWorld::capacity, q -> relation(data, p.id, q.id),
                    q -> !q.fallen && room(q.population, q.scale, w.residents(q.id).size() + (absent(data,q.id) ? 0 : 1), capacity(q)));
            if (target == null) continue;
            var actor = locals.get(r.nextInt(locals.size()));
            if (w.move(data, actor, p, target, day, false)) moved.add(actor.id);
        }
    }

}
