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
    private static final Gson JSON = new com.google.gson.GsonBuilder()
            .registerTypeAdapter(ForeignEconomy.Veteran.class,
                    (com.google.gson.JsonDeserializer<ForeignEconomy.Veteran>) (element, type, context) -> {
                        // 只有季号的旧记录不具备环境专攻证据。
                        if (element.isJsonPrimitive()) {
                            long season = element.getAsLong();
                            return new ForeignEconomy.Veteran(season, season, "", 1);
                        }
                        var row = element.getAsJsonObject();
                        return new ForeignEconomy.Veteran(row.get("first").getAsLong(), row.get("last").getAsLong(),
                                row.get("terrain").getAsString(), row.get("battles").getAsInt());
                    }).create();
    private static final int YEAR = TownCalendar.DAYS_PER_YEAR;
    private static final int BATCH = 512;
    int years;
    private final ForeignVillageMarkets villages = new ForeignVillageMarkets();
    private final List<Region> regions = new ArrayList<>();
    private record Request(Region region, long day) {}
    // FIFO：同一区域只请求一次，已开始的一批不被后续玩家占用或重置。
    private final LinkedHashMap<Region, Request> waiting = new LinkedHashMap<>();
    private final Set<Region> checked = new HashSet<>();
    private Simulation current;
    private CompletableFuture<Simulation> job;
    private long started;
    private int samples;
    private double secondsPerSeason;
    private boolean failed;
    private final Map<UUID, CompoundTag> ready = new LinkedHashMap<>();
    ForeignCulture culture = new ForeignCulture();
    private ForeignCommerce commerce = new ForeignCommerce();

    public ForeignCommerce commerce() { return commerce; }

    public ForeignEconomy.WorldState liveEconomy() { return live; }

    public static void select(ServerLevel level, int years) {
        var data = ForeignVisitsData.get(level);
        var w = data.world;
        if (years < 50 || w.anchor != Long.MIN_VALUE || w.chronicle.years != 0 || !data.factions.isEmpty()) return;
        w.chronicle.years = years;
        data.setDirty();
    }

    record Region(String dimension, int x, int z) {
        boolean covers(Town host) {
            return covers(host.dimension(), ForeignGeography.centerX(host), ForeignGeography.centerZ(host));
        }
        boolean covers(String dimension, int x, int z) {
            long dx = (long)x - this.x, dz = (long)z - this.z;
            return this.dimension.equals(dimension)
                    && dx * dx + dz * dz <= (long)ForeignGeography.NEAR * ForeignGeography.NEAR;
        }
    }

    /** 世界已存在前史目标、进行中的推演或已完成过的区域。 */
    boolean established() {
        return years != 0 || current != null || !regions.isEmpty();
    }

    public static String progress(ServerLevel level, Town town) {
        var c = ForeignVisitsData.get(level).world.chronicle;
        var s = c.current;
        if (s == null || town == null || !s.region.equals(centerOf(town))) return "";
        long remaining = c.failed ? -2 : s.done == s.total ? -1 : c.samples < 2 ? 0
                : Math.max(1, Math.round((s.total - s.done) * c.secondsPerSeason));
        return String.join("|", String.valueOf(s.done / 4), String.valueOf(s.total / 4),
                String.valueOf(s.done * 100 / s.total), String.valueOf(s.founded), String.valueOf(s.fallen),
                String.valueOf(s.people), String.valueOf(s.events), String.valueOf(remaining));
    }

    boolean request(ForeignVisitsData data, ServerLevel level, Town host, long day) {
        return request(data, level, host.dimension(),
                ForeignGeography.centerX(host), ForeignGeography.centerZ(host), day);
    }

    /** 按实际维度和中心坐标请求前史，不需要伪造一座本镇。 */
    public boolean request(ForeignVisitsData data, ServerLevel level, String dimension, int cx, int cz, long day) {
        if (years <= 0 || !level.dimension().location().toString().equals(dimension)) return false;
        Region region = new Region(dimension, cx, cz);
        if (checked.contains(region) || regions.contains(region) || current != null && current.region.equals(region)) return true;
        if (waiting.putIfAbsent(region, new Request(region, day)) == null) data.setDirty();
        if (current == null) beginNext(data, level);
        return true;
    }

    private static Region centerOf(Town host) {
        return new Region(host.dimension(), ForeignGeography.centerX(host), ForeignGeography.centerZ(host));
    }

    boolean pendingFor(Town host) {
        if (host == null) return false;
        Region region = centerOf(host);
        return waiting.containsKey(region) || current != null && current.region.equals(region);
    }

    /** 每脉冲最多启动一项；同一区域取得完全相同的已发布文明，不复制人口和历史。 */
    private void beginNext(ForeignVisitsData data, ServerLevel level) {
        if (waiting.isEmpty() || current != null) return;
        for (var it = waiting.entrySet().iterator(); it.hasNext();) {
            var entry = it.next();
            var request = entry.getValue();
            var actual = dimension(level, request.region.dimension);
            if (actual == null) continue;
            it.remove();
            begin(data, actual, request.region, request.day);
            return;
        }
    }

    // 等面积极坐标分层估计新增环带占比；采样区域相交不意味着另一半已有外镇。
    // 此处只估计目标密度；每个实际选址仍检查真实共享位置和完整区域边界。
    static int uncoveredDemand(List<Region> surveyed, Region region, int target) {
        int outside = 0;
        for (int ring = 0; ring < 4; ring++) {
            double radius = Math.sqrt(2001.0 * 2001 + (ring + 0.5) / 4 * (5999.0 * 5999 - 2001.0 * 2001));
            for (int ray = 0; ray < 24; ray++) {
                double angle = (ray + (ring % 2) * 0.5) * Math.PI / 12;
                int px = region.x + (int)Math.round(radius * Math.cos(angle));
                int pz = region.z + (int)Math.round(radius * Math.sin(angle));
                if (!surveyedAt(surveyed, region.dimension, px, pz)) outside++;
            }
        }
        return (int)Math.round(target * outside / 96.0);
    }

    private static boolean surveyedAt(List<Region> surveyed, String dimension, int x, int z) {
        return surveyed.stream().anyMatch(r -> r.covers(dimension, x, z));
    }

    private void begin(ForeignVisitsData data, ServerLevel level, Region region, long day) {
        String dimension = region.dimension;
        int x = region.x, z = region.z;
        long seed = level.getSeed() ^ (long)x * 341873128712L ^ (long)z * 132897987541L ^ dimension.hashCode();
        var random = RandomSource.create(seed);
        var w = data.world;
        if (w.anchor == Long.MIN_VALUE) {
            w.anchor = day;
            data.setDirty();
        }
        int nearby = (int)w.places.values().stream().filter(p -> p.geo.visible(dimension, x, z, false)).count();
        int target = 4 + random.nextInt(3);
        int alreadyOutside = (int)w.places.values().stream()
                .filter(p -> p.geo.visible(dimension, x, z, false) && !surveyedAt(regions, dimension, p.geo.x(), p.geo.z())).count();
        int wanted = Math.max(0, Math.max(target - nearby, uncoveredDemand(regions, region, target) - alreadyOutside));
        var s = new Simulation();
        s.region = region;
        s.seed = seed;
        s.worldSeed = level.getSeed();
        s.specialChance = Config.SCHOLAR_PERK_BOOK_CHANCE.get();
        s.literacyCost = Config.LEISURE_LITERACY_COST.get();
        s.peaceful = level.getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL;
        s.mean = Config.LIFESPAN_MEAN_YEARS.get();
        s.sd = Config.LIFESPAN_SD_YEARS.get();
        s.minimum = Config.MIN_REMAINING_YEARS.get();
        s.ageCap = Config.AGE_CAP_YEARS.get();
        long elapsedSeasons = Math.max(0, (day - w.anchor) / SEASON);
        s.end = w.anchor + elapsedSeasons * SEASON;
        s.total = years * 4L + elapsedSeasons;
        for (int i = 0; i < 24 * wanted && s.towns.size() < wanted; i++) {
            double angle = random.nextDouble() * Math.PI * 2;
            int distance = 2001 + random.nextInt(3999);
            int px = x + (int)Math.round(Math.cos(angle) * distance), pz = z + (int)Math.round(Math.sin(angle) * distance);
            if (Math.abs(px) > 29_999_850 || Math.abs(pz) > 29_999_850
                    || surveyedAt(regions, dimension, px, pz)
                    || w.places.values().stream().anyMatch(p -> p.geo.dimension().equals(region.dimension)
                    && p.geo.distanceSquared(px,pz) < 4_000_000L)
                    || s.towns.stream().anyMatch(t -> t.geo.distanceSquared(px,pz) < 4_000_000L)) continue;
            Site t = new Site();
            t.geo = new ForeignGeography(dimension, px, pz, List.of(), List.of());
            t.id = new UUID(random.nextLong(), random.nextLong());
            t.scale = random.nextInt(3);
            t.initial = t.pop = random.nextIntBetweenInclusive(POP_MIN[t.scale], POP_MAX[t.scale]);
            t.start = s.towns.isEmpty() ? 0 : random.nextInt((int)Math.min(Integer.MAX_VALUE, s.total / 2));
            t.hostile = nearby + s.towns.size() == 2;
            s.towns.add(t);
        }
        if (!s.towns.isEmpty() && nearby == 0) {
            for (int i = 0; i < 16 && s.candidates.size() < 6 - s.towns.size(); i++) {
                int px = x + random.nextIntBetweenInclusive(-4000,4000), pz = z + random.nextIntBetweenInclusive(-4000,4000);
                if (Math.abs(px) > 29_999_850 || Math.abs(pz) > 29_999_850
                        || surveyedAt(regions, dimension, px, pz)
                        || s.towns.stream().anyMatch(t -> t.geo.distanceSquared(px,pz) < 4_000_000L)
                        || s.candidates.stream().anyMatch(g -> g.distanceSquared(px,pz) < 4_000_000L)
                        || w.places.values().stream().anyMatch(p -> p.geo.dimension().equals(region.dimension)
                        && p.geo.distanceSquared(px,pz) < 4_000_000L)) continue;
                s.candidates.add(new ForeignGeography(dimension, px, pz, List.of(), List.of()));
            }
        }
        if (s.towns.isEmpty()) checked.add(region);
        else {
            s.surveysNeeded = s.towns.size() + s.candidates.size();
            current = s;
        }
        data.setDirty();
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
        boolean peaceful;
        long worldSeed, seed, end, done, total, people, events;
        int founded, fallen, surveyed, surveysNeeded;
        double mean, sd;
        int minimum, ageCap;
        List<Site> towns = new ArrayList<>();
        ForeignCulture culture = new ForeignCulture();
        int specialChance=30, literacyCost=5;
        TreeMap<UUID,String> scholarNotes=new TreeMap<>();
        TreeMap<UUID,String> names=new TreeMap<>();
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
                    r.nextInt(ForeignWorld.INITIAL_CAREER_COUNT)));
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

    boolean pending() { return current != null || !waiting.isEmpty(); }

    void poll(ForeignVisitsData data, ServerLevel level, boolean publishReady) {
        poll(data, level, publishReady, net.minecraft.Util.backgroundExecutor());
    }

    void poll(ForeignVisitsData data, ServerLevel level, boolean publishReady, java.util.concurrent.Executor executor) {
        if (level.getGameTime() % 40 == 0 && !data.world.places.isEmpty()) {
            villages.observe(level, level.getDayTime() / 24000L);
        }
        if (current == null) beginNext(data, level);
        var s = current;
        if (s == null) return;
        // 生成器地形读取只在服务端线程进行，单次轮询只采一个地点，不强制加载区块。
        if (s.surveyed < s.surveysNeeded) {
            var actual = dimension(level, s.region.dimension);
            if (actual == null) return;
            int i = s.surveyed;
            var pos = i < s.towns.size() ? s.towns.get(i).geo : s.candidates.get(i - s.towns.size());
            var sampled = ForeignGeography.sample(actual, pos.x(), pos.z());
            if (i < s.towns.size()) s.towns.get(i).geo = sampled;
            else s.candidates.set(i - s.towns.size(), sampled);
            s.surveyed++;
            data.setDirty();
            return;
        }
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
            job = CompletableFuture.supplyAsync(() -> JSON.fromJson(JSON.toJson(checkpoint), Simulation.class).run(BATCH), executor);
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
                String cultureName=s.names.get(person.id);
                if(cultureName!=null&&!cultureName.isBlank())resident.setCustomName(net.minecraft.network.chat.Component.literal(cultureName));
                String notes=s.scholarNotes.get(person.id);
                if(notes!=null)resident.getKnowledge().loadFrom(ForeignCultureBridge.parseKnowledge(notes));
                var archive = ForeignVisits.archive(resident);
                var identity = archive.getCompound("Domains").getCompound("Identity");
                identity.putLong("BirthDay", person.birth);
                identity.putLong("LifespanDays", person.life);
                identity.putLong("ArrivalDay", person.entry);
                ForeignCareers.applyXp(s,person,archive);
                ready.put(person.id, archive);
                data.setDirty();
                if (--budget == 0) return;
            }
        }
        if (!publishReady) return;
        publish(data, actual, s);
        if (ForeignVisitsData.get(actual) == data) {
            for (var guest : Wanderers.wanderers(actual)) Wanderers.assignOrigin(actual, guest);
        }
        regions.add(s.region);
        ready.clear();
        current = null;
        samples = 0;
        data.setDirty();
    }

    private void publish(ForeignVisitsData data, ServerLevel level, Simulation s) {
        ForeignWorld w = data.world;
        merge(s);
        culture.shelves.putAll(s.culture.shelves);
        culture.careers.putAll(s.culture.careers);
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
                var actor = ForeignVisitsData.archivedName(archive, level.registryAccess());
                var person = new Person(c.id, s.origins.getOrDefault(c.id, t.id), Objects.requireNonNullElse(actor, ""), archive, t.id);
                person.lastMonth = p.month;
                w.people.put(c.id, person);
            }
            w.note(data, "prehistory", p.founded, p.id, null, null, null, t.initial);
            if (p.population != t.initial)
                w.note(data, "population", s.end, p.id, null, null, null, p.population - t.initial, null, t.initial, true);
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
        if(!culture.shelves.isEmpty()||!culture.observed.isEmpty())root.putByteArray("Culture",JSON.toJson(culture).getBytes(StandardCharsets.UTF_8));
        root.putByteArray("SeasonalTrade", JSON.toJson(live).getBytes(StandardCharsets.UTF_8));
        root.putByteArray("Commerce", JSON.toJson(commerce).getBytes(StandardCharsets.UTF_8));
        if (years != 0) root.putInt("HistoryYears", years);
        if (!waiting.isEmpty()) root.putByteArray("RegionQueue", JSON.toJson(waiting.values()).getBytes(StandardCharsets.UTF_8));
        if (!checked.isEmpty()) root.putByteArray("ExaminedCenters", JSON.toJson(checked).getBytes(StandardCharsets.UTF_8));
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
        culture=root.contains("Culture")?JSON.fromJson(new String(root.getByteArray("Culture"),StandardCharsets.UTF_8),ForeignCulture.class):new ForeignCulture();
        if (root.contains("SeasonalTrade"))
            live = JSON.fromJson(new String(root.getByteArray("SeasonalTrade"), StandardCharsets.UTF_8), ForeignEconomy.WorldState.class);
        if (root.contains("Commerce")) {
            try {
                ForeignCommerce loaded = JSON.fromJson(new String(root.getByteArray("Commerce"), StandardCharsets.UTF_8),
                        ForeignCommerce.class);
                if (loaded != null) commerce = loaded;
            } catch (RuntimeException ignored) {
                commerce = new ForeignCommerce();
            }
        }
        years = root.getInt("HistoryYears");
        if (root.contains("Regions"))
            regions.addAll(Arrays.asList(JSON.fromJson(new String(root.getByteArray("Regions"), StandardCharsets.UTF_8), Region[].class)));
        if (root.contains("RegionQueue"))
            for (Request r : JSON.fromJson(new String(root.getByteArray("RegionQueue"), StandardCharsets.UTF_8), Request[].class))
                waiting.putIfAbsent(r.region, r);
        if (root.contains("ExaminedCenters")) checked.addAll(Arrays.asList(JSON.fromJson(
                new String(root.getByteArray("ExaminedCenters"), StandardCharsets.UTF_8), Region[].class)));
        if (root.contains("PendingRegion")) {
            current = JSON.fromJson(new String(root.getByteArray("PendingRegion"), StandardCharsets.UTF_8), Simulation.class);
            CompoundTag archives = root.getCompound("PendingPeople");
            for (String id : archives.getAllKeys()) ready.put(UUID.fromString(id), archives.getCompound(id));
        }
        // 旧档加载归一：季度供需与返乡流入只保留最新已完成季，避免历史季数放大存档。
        normalizeEconomy(live);
        if (current != null) normalizeEconomy(current.market);
        if (commerce == null) commerce = new ForeignCommerce();
        commerce.normalize(live);
    }

    private static void normalizeEconomy(ForeignEconomy.WorldState state) {
        if (state == null || state.towns == null) return;
        for (var town : state.towns.values()) {
            if (town == null) continue;
            town.remainingSupply = latestOnly(town.remainingSupply);
            town.remainingNeed = latestOnly(town.remainingNeed);
            town.returnedInflow = latestOnly(town.returnedInflow);
        }
    }

    private static TreeMap<Long, EnumMap<ForeignEconomy.Good, Integer>> latestOnly(
            TreeMap<Long, EnumMap<ForeignEconomy.Good, Integer>> history) {
        TreeMap<Long, EnumMap<ForeignEconomy.Good, Integer>> result = new TreeMap<>();
        if (history == null) return result;
        Long latest = null;
        for (Long season : history.keySet()) {
            if (season != null && (latest == null || season > latest)) latest = season;
        }
        if (latest == null) return result;
        EnumMap<ForeignEconomy.Good, Integer> goods = history.get(latest);
        if (goods == null) return result;
        EnumMap<ForeignEconomy.Good, Integer> copy = new EnumMap<>(ForeignEconomy.Good.class);
        for (ForeignEconomy.Good good : ForeignEconomy.Good.values()) {
            Integer amount = goods.get(good);
            copy.put(good, amount == null ? 0 : Math.max(0, amount));
        }
        result.put(latest, copy);
        return result;
    }

    private ForeignEconomy.WorldState live = new ForeignEconomy.WorldState();
    private static ForeignEconomy.SeasonInput input(ForeignEconomy.WorldState state, long seed) {
        var in = new ForeignEconomy.SeasonInput();
        in.seed = seed;
        in.season = state.nextSeason;
        in.allowInternalConflict = true;
        in.allowExternalFounding = false;
        // 活跃数约束按选址所在邻域检查；远处区域不占此地名额。
        in.maxActiveTowns = Integer.MAX_VALUE;
        in.maxTowns = Integer.MAX_VALUE;
        return in;
    }

    private static ForeignEconomy.TownState sync(ForeignEconomy.WorldState state, UUID id, ForeignGeography geo,
                                                int population, Collection<String> jobs) {
        var row = state.towns.get(id);
        if (row == null) row = ForeignEconomy.addTown(state, id, geo.dimension(), geo.x(), geo.z(),
                geo.products(), jobs, population, state.nextSeason, false);
        row.habitat = ForeignHabitat.evaluate(geo);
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
            row.seasonDay = s.date(s.done + 1);
            row.peaceful = s.peaceful;
            row.protectedResidents = t.roster.size();
        }
        if (!s.candidates.isEmpty() && s.done + 1 < s.total) {
            in.allowExternalFounding = true;
            for (var geo : s.candidates)
                in.sites.add(new ForeignEconomy.SiteCandidate(geo.dimension(), geo.x(), geo.z(), geo.products()));
        }
        var out = ForeignEconomy.advance(s.market, in);
        if(out.applied)ForeignCultureBridge.prehistory(s,out.events);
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
            if (draw.nextInt(s.market.towns.get(t.id).disruption > 0 ? 2 : 4) != 0) continue;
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
            row.survivors.replaceAll(veteran -> veteran.shift(shift));
            row.lastImport.replaceAll((g, n) -> n + shift);
            if (row.remainingSupply != null) row.remainingSupply = shiftSeasons(row.remainingSupply, shift);
            if (row.remainingNeed != null) row.remainingNeed = shiftSeasons(row.remainingNeed, shift);
            if (row.returnedInflow != null) row.returnedInflow = shiftSeasons(row.returnedInflow, shift);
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

    private static TreeMap<Long, EnumMap<ForeignEconomy.Good, Integer>> shiftSeasons(
            TreeMap<Long, EnumMap<ForeignEconomy.Good, Integer>> history, long shift) {
        TreeMap<Long, EnumMap<ForeignEconomy.Good, Integer>> shifted = new TreeMap<>();
        if (history != null) history.forEach((season, goods) -> shifted.put(season + shift, goods));
        return shifted;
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
        var marketGoods = villages.marketOpportunities(day);
        in.villageLimits.putAll(villages.limits(day));
        var surveys = villages.survey(active, level);
        for (var p : active) {
            var jobs = new ArrayList<String>();
            for (var person : w.residents(p.id)) if(ForeignCareers.present(data,p,person,day))jobs.add(profession(person.archive));
            if (!absent(data, p.id) && !data.personIsAway(p.id) && p.expeditionPerson == null)
                jobs.add(profession(data.factions.get(p.id).person()));
            var row = sync(live, p.id, p.geo, p.population, jobs);
            var survey = surveys.get(p.id);
            row.unopenedCaches = survey == null ? 0 : survey.caches();
            row.huts = survey == null ? 0 : survey.huts();
            row.seasonDay = day;
            row.peaceful = level.getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL;
            row.villageMarket = markets.contains(p.id);
            var goods = marketGoods.get(p.id);
            if (goods != null && !goods.isEmpty()) in.addVillageMarket(p.id, goods);
            int livingArchives=w.residents(p.id).size()+w.residentCommons(p.id).size()+(absent(data,p.id)?0:1);
            int normalPool=Math.max(0,p.population-Math.max(1,livingArchives));
            // Visitors, army members and reserved seats are not at home to suffer another background loss.
            row.protectedResidents=livingArchives+Math.max(0,normalPool-Migrants.ordinary(data,p.id));
            row.trust.clear(); // 零关系为默认值，无需为世界各地不相识的镇两两建档。
        }
        for (var pair : w.relations.entrySet()) {
            if (pair.getValue() == 0) continue;
            var a = live.towns.get(pair.getKey().a());
            var b = live.towns.get(pair.getKey().b());
            if (a != null && b != null && a.active && b.active && a.dimension.equals(b.dimension)) {
                a.trust.put(b.id, pair.getValue());
                b.trust.put(a.id, pair.getValue());
            }
        }
        if (current == null && !w.foundedThisPulse && !regions.isEmpty()) {
            var rng = RandomSource.create(level.getSeed() ^ day * 0x9e3779b97f4a7c15L);
            var region = regions.get(rng.nextInt(regions.size()));
            ServerLevel actual = dimension(level, region.dimension);
            if (actual != null && !w.fullRegion(region.dimension, region.x, region.z)) {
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
        var returns = commerce.deliveredReturns();
        for (var manifest : returns) commerce.addReturnReceipts(manifest, in);
        var out = ForeignEconomy.advance(live, in);
        if (out.applied) {
            ForeignCultureBridge.current(culture,live,data,active,day,out.events);
            commerce.markSubmitted(returns);
        }
        if (commerce.normalize(live)) data.setDirty();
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
                    w.note(data, "conflict", day, e.town(), e.other(), null, null, e.amount(), e.good(), null, false);
                }
                case GOODS_LOST_IN_TRANSIT -> w.note(data, "goods_lost_in_transit", day, e.town(), e.other(), null, null, e.amount(), e.good(), null, false);
                case GOODS_DIVERTED -> w.note(data, "goods_diverted", day, e.town(), e.other(), null, null, e.amount(), e.good(), null, false);
                case GOODS_LOST -> {
                    // Economy also emits this type for everyday expenditure. Only the explicit lost shipment is news.
                    if ("both_ends_fallen".equals(e.detail()) && e.other() != null)
                        w.note(data, "cargo_lost", day, e.town(), e.other(), null, null, e.amount(), e.good(), null, false);
                }
                case CONFLICT -> w.note(data, "loss", day, e.town(), e.other(), null, null, e.amount());
                case GOODS_ARRIVED -> {
                    adjustForDelivery(data, e.town(), e.other(), day * 24000L);
                    w.note(data, "delivery", day, e.town(), e.other(), null, null, e.amount(), e.good(), null, false);
                }
                default -> {}
            }
        }
        var moved = w.findRefuge(data,day);
        for (var p : active) {
            var r = migrationDraw(level.getSeed(), p.id, day);
            if (p.fallen) continue;
            var locals = w.residents(p.id).stream().filter(a -> !moved.contains(a.id) && !ForeignLife.away(data,p,a.id))
                    .sorted(Comparator.comparing(a -> a.id)).toList();
            if (locals.isEmpty() || p.population <= POP_MIN[p.scale] || r.nextInt(live.towns.get(p.id).disruption > 0 ? 2 : 4) != 0) continue;
            var target = destination(active, p.geo, p.id, q -> q.id, q -> q.geo, q -> q.population,
                    ForeignWorld::capacity, q -> relation(data, p.id, q.id),
                    q -> !q.fallen && room(q.population, q.scale, w.residents(q.id).size() + (absent(data,q.id) ? 0 : 1), capacity(q)));
            if (target == null) continue;
            var actor = locals.get(r.nextInt(locals.size()));
            if (w.move(data, actor, p, target, day, false)) moved.add(actor.id);
        }
    }

}
