package com.bmf.bmfstown.town;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;

/**
 * 外镇纯数据季演化引擎：物产与专业、供需、交易匹配、在途货物、承载量 K、峰值、恢复、
 * 实际冲突损失与覆灭、独立外来新生。前史与正式共用同一入口 {@link #advance}。
 *
 * <p>边界：不依赖 Minecraft 或项目内其他类；不生成实体、不加载区块。人口月增长由外部调用
 * ForeignPopulation 计算后，把三季合计增量放进 {@link SeasonInput#naturalGrowth} 合入；
 * 本类不重复实现逻辑斯蒂增长，只输出下一期可用的 {@code capacityK}。
 *
 * <p>持久化：{@link WorldState}、{@link TownState}、{@link Shipment} 全是公开字段的朴素记录，
 * 由区域存档保存。每季入参 {@link SeasonInput}，出参 {@link SeasonOutput}（事件、
 * 城镇快照、在途快照）。所有遍历按 UUID/字符串稳定排序，随机流只由种子、季号、领域、UUID 派生。</p>
 */
public final class ForeignEconomy {
    /**
     * 物产与制成品类别；顺序固定，参与确定性排序。
     * 旧存档的 FOOD/WOOD/STONE/METAL/CRAFT 序号保持 0..4；只在末尾追加细分物产。
     */
    public enum Good { FOOD, WOOD, STONE, METAL, CRAFT, IRON, GOLD, COPPER, EMERALD, TROPHY, FODDER, KINDLING }

    /** 季度撮合未成交原因；用于统计可解释的未成交，不表示硬距离或必然拒绝。 */
    public enum NoDealReason {
        NO_COMPLEMENTARITY, NO_SUPPLIER, NO_BUYER, LOW_TRUST, TRAVEL_RISK,
        INSUFFICIENT_SUPPLY, INSUFFICIENT_DEMAND, DIFFERENT_DIMENSION, DISPATCH_FAILED
    }

    /** 专业标识统一归一到以下能力标签；未知专业保留原名但不驱动工艺。 */
    public static final String PROF_SMITHING = "smithing";
    public static final String PROF_CARPENTRY = "carpentry";
    public static final String PROF_MASONRY = "masonry";
    public static final String PROF_FARMING = "farming";
    public static final String PROF_SCHOLAR = "scholar";
    public static final String PROF_HEALING = "healing";

    public enum ReceiptKind {
        POPULATION_IN, POPULATION_OUT, GOODS_GAINED, GOODS_LOST,
        PROFESSION_GAINED, PROFESSION_LOST, ABANDONED, CARAVAN_RETURNED
    }

    public enum EventType {
        GROWTH, CAPACITY_CHANGED, PEAK,
        SHORTAGE, SHORTAGE_RELIEVED, CRAFT_IDLE,
        SHIPMENT_DEPARTED, SHIPMENT_PARTIAL, SHIPMENT_FAILED,
        GOODS_ARRIVED, GOODS_DIVERTED, GOODS_LOST_IN_TRANSIT,
        GOODS_GAINED, GOODS_LOST, CARAVAN_RETURNED,
        RECOVERY_GAINED, RECOVERED, RECOVERY_DROPPED,
        CONFLICT, RAID, TRUCE,
        MIGRANTS_IN, MIGRANTS_OUT,
        PROFESSION_GAINED, PROFESSION_LOST, PROFESSION_RETAINED, PROFESSION_LEARNED,
        TOWN_COLLAPSED, EXTERNAL_TOWN_FOUNDED, RECEIPT_IGNORED
    }

    /**
     * 单条事件。key 为机器可读键：专业名、shipment=id、回执 id、旧 K 等；detail 为简短说明。
     * good/other 允许为 null；key/detail 永不为 null。
     */
    public record Event(EventType type, long season, UUID town, UUID other, Good good,
                        int amount, String key, String detail) {
        public Event {
            key = key == null ? "" : key;
            detail = detail == null ? "" : detail;
        }
    }

    /** 外部裁决的实际冲突结果。id 全局唯一，重复合入只生效一次。 */
    public record ConflictReport(String id, UUID attacker, UUID defender,
                                 int attackerLosses, int defenderLosses,
                                 Map<Good, Integer> attackerGoodsLost,
                                 Map<Good, Integer> defenderGoodsLost, String note) {
        public ConflictReport {
            id = id == null ? "" : id;
            note = note == null ? "" : note;
            attackerGoodsLost = cleanGoods(attackerGoodsLost);
            defenderGoodsLost = cleanGoods(defenderGoodsLost);
        }
    }

    /** 有唯一凭据的实体结果：迁入迁出、货物增减、专业得失、全部幸存者离散。 */
    public record Receipt(String id, UUID town, ReceiptKind kind, Good good,
                          int amount, String profession, String note) {
        public Receipt {
            id = id == null ? "" : id;
            profession = profession == null ? "" : profession;
            note = note == null ? "" : note;
        }
    }

    /** 在途损失。只对已出发未抵达的航次生效，数量夹在剩余量内，receiptId 幂等。 */
    public record TransitLoss(String receiptId, long shipmentId, int quantity) {}

    /** 发运前被外部拿走的货物（同季拦截、玩家取走等），导致承诺量只能部分发运。 */
    public record DispatchLoss(String receiptId, UUID town, Good good, int quantity) {}

    /** 新生选址候选（纯数据）；可由主控用地理采样提供，缺省时按邻近旧镇派生。 */
    public record SiteCandidate(String dimension, int x, int z, List<String> products) {
        public SiteCandidate {
            dimension = dimension == null ? "" : dimension;
            products = products == null ? List.of() : List.copyOf(products);
        }
    }

    /** 每季输入。除清单类字段外全部为纯数据。 */
    public static final class SeasonInput {
        /** 本季季号，必须等于 state.nextSeason；小于则视为重复调用不推进。 */
        public long season;
        public long seed;
        /** 独立外来新生机会；关闭后不会自动出现新镇。 */
        public boolean allowExternalFounding = true;
        /** 前史无独立冲突裁决时可开启外镇互袭；正式玩法默认关闭，冲突由 ConflictReport 输入。 */
        public boolean allowInternalConflict = false;
        public int maxTowns = 64;
        public int maxActiveTowns = 48;
        public int foundingCooldown = 24;
        public int foundingChanceOneIn = 320;
        public int internalConflictOneIn = 500;
        /** 外部用 ForeignPopulation.advance 得到的本季增量（非负）。 */
        public final TreeMap<UUID, Integer> naturalGrowth = new TreeMap<>();
        public final ArrayList<ConflictReport> conflicts = new ArrayList<>();
        public final ArrayList<Receipt> receipts = new ArrayList<>();
        public final ArrayList<TransitLoss> transitLosses = new ArrayList<>();
        public final ArrayList<DispatchLoss> dispatchLosses = new ArrayList<>();
        public final ArrayList<SiteCandidate> sites = new ArrayList<>();
        /** 本季按镇分配的村庄市场可供（仅来自实际可售/田地证据）；只作有限补缺，不改本地物产。 */
        final TreeMap<UUID, Integer> villageLimits = new TreeMap<>();
        public final TreeMap<UUID, TreeSet<String>> villageMarkets = new TreeMap<>();
        /** 同 villageMarkets 的兼容字段，读取时合并。 */
        public final TreeMap<UUID, TreeSet<String>> villageMarketGoods = new TreeMap<>();
        /** 同 villageMarkets 的兼容字段，读取时合并。 */
        public final TreeMap<UUID, TreeSet<String>> marketOpportunities = new TreeMap<>();

        /** 加入一座外镇本季获得的村庄市场货物；按镇去重、稳定排序。 */
        public void addVillageMarket(UUID town, Collection<String> goods) {
            if (town == null || goods == null) return;
            TreeSet<String> target = villageMarkets.computeIfAbsent(town, key -> new TreeSet<>());
            for (String good : goods) {
                if (good == null) continue;
                String id = good.trim().toLowerCase(Locale.ROOT);
                if (!id.isEmpty()) target.add(id);
            }
        }
    }

    /** 仅为真实参战的未具名幸存者保留首末季和同一地形的战斗次数。 */
    record Veteran(long first, long last, String terrain, int battles) {
        Veteran shift(long offset) { return new Veteran(first + offset, last + offset, terrain, battles); }
    }

    public static final class TownState {
        transient ForeignHabitat habitat;
        transient int huts;
        transient boolean peaceful;
        int unopenedCaches;
        int slowingArrows;
        int poisonArrows;
        transient long seasonDay;
        String trophy = "";
        int trophyCount;
        int encounters;
        final ArrayList<Veteran> survivors = new ArrayList<>();
        int casualties;
        int disruption;
        public final TreeMap<UUID, Integer> trust = new TreeMap<>();
        public int protectedResidents;
        public UUID grievance;
        public boolean villageMarket;
        public UUID id;
        public String dimension = "";
        public int x;
        public int z;
        public final ArrayList<String> products = new ArrayList<>();
        public final TreeSet<String> professions = new TreeSet<>();
        /** 旧档经济层学到的能力标签；保留并独立于名册重建，稳定有序，旧档缺字段时为空集。 */
        public TreeSet<String> learnedProfessions = new TreeSet<>();
        public long foundedSeason;
        public boolean externalOrigin;
        public boolean active = true;
        public long collapsedSeason = -1L;
        public String collapseReason = "";
        public int population;
        public int peakPopulation;
        public int capacityK;
        /** 0..100，受创下降，按季与照料/材料恢复；只影响 K 与恢复速度，不直接裁人。 */
        public int recovery = 100;
        /** 本季尚未满足的短缺量（按物类）。 */
        public final EnumMap<Good, Integer> shortage = new EnumMap<>(Good.class);
        /** 最近一次实际收到的物类季号，用于生活条件与恢复加成。 */
        public final EnumMap<Good, Long> lastImport = new EnumMap<>(Good.class);
        /** Gson 持久化：各季正式季末真实剩余可外销与剩余需求，按季号保存。 */
        public TreeMap<Long, EnumMap<Good, Integer>> remainingSupply = new TreeMap<>();
        public TreeMap<Long, EnumMap<Good, Integer>> remainingNeed = new TreeMap<>();
        /** Gson 持久化：各季实际入账的返乡流入（只来自真实成功付款并正常返乡）。 */
        public TreeMap<Long, EnumMap<Good, Integer>> returnedInflow = new TreeMap<>();

        /** 本季正式季末的真实剩余可外销快照；旧档缺字段时返回全零。 */
        public Map<Good, Integer> remainingSupplyAt(long season) {
            return seasonGoods(remainingSupply, season);
        }

        public Map<Good, Integer> remainingNeedAt(long season) {
            return seasonGoods(remainingNeed, season);
        }

        public Map<Good, Integer> returnedInflowAt(long season) {
            return seasonGoods(returnedInflow, season);
        }
    }

    /** 可持久化在途记录：出发、抵达、返程三阶段；抵达后保留到返程再删除。 */
    public static final class Shipment {
        public long id;
        public UUID origin;
        public UUID destination;
        public Good good;
        public int promised;
        public int shipped;
        public int remaining;
        public int lost;
        public long departSeason;
        public long arriveSeason;
        public long returnSeason;
        public boolean arrived;

        public Shipment copy() {
            Shipment s = new Shipment();
            s.id = id;
            s.origin = origin;
            s.destination = destination;
            s.good = good;
            s.promised = promised;
            s.shipped = shipped;
            s.remaining = remaining;
            s.lost = lost;
            s.departSeason = departSeason;
            s.arriveSeason = arriveSeason;
            s.returnSeason = returnSeason;
            s.arrived = arrived;
            return s;
        }
    }

    /** 可持久化世界记录：树映射保证 UUID 稳定顺序。 */
    public static final class WorldState {
        /** 下一个待处理季号，初始 0。 */
        public long nextSeason;
        public long nextShipmentId = 1L;
        /** 最近一次独立外来建镇季号；-1 表示尚未发生。 */
        public long lastFoundingSeason = -1L;
        public final TreeMap<UUID, TownState> towns = new TreeMap<>();
        public final ArrayList<Shipment> shipments = new ArrayList<>();
        /** 已合入回执/冲突/损失凭据 id，防重复结算。 */
        public final TreeSet<String> processedReceipts = new TreeSet<>();
    }

    /**
     * 输出用城镇只读快照。remainingSupply / remainingNeed 是本季内部撮合、发运扣减后
     * 仍可外销的余量与仍未被满足的需求，供玩家商队预留；supply / need 保留季初提出量。
     */
    public record TownReport(UUID id, boolean active, boolean externalOrigin, long foundedSeason,
                             int population, int peakPopulation, int capacityK, int recovery,
                             Map<Good, Integer> supply, Map<Good, Integer> need,
                             Map<Good, Integer> shortage, List<String> professions,
                             Map<Good, Integer> remainingSupply, Map<Good, Integer> remainingNeed) {
        public TownReport(UUID id, boolean active, boolean externalOrigin, long foundedSeason,
                          int population, int peakPopulation, int capacityK, int recovery,
                          Map<Good, Integer> supply, Map<Good, Integer> need,
                          Map<Good, Integer> shortage, List<String> professions) {
            this(id, active, externalOrigin, foundedSeason, population, peakPopulation, capacityK, recovery,
                    supply, need, shortage, professions, Map.of(), Map.of());
        }

        public TownReport {
            supply = immutableGoods(supply);
            need = immutableGoods(need);
            shortage = immutableGoods(shortage);
            professions = professions == null ? List.of() : List.copyOf(professions);
            remainingSupply = immutableGoods(remainingSupply);
            remainingNeed = immutableGoods(remainingNeed);
        }

        /** 本季剩余可外销（发运/损失后，供玩家商队预留）。 */
        public Map<Good, Integer> exportable() {
            return remainingSupply;
        }

        public Map<Good, Integer> exportableSurplus() {
            return remainingSupply;
        }

        /** 本季剩余需求（内部撮合后，供玩家商队预留）。 */
        public Map<Good, Integer> remainingDemand() {
            return remainingNeed;
        }

        public Map<Good, Integer> demand() {
            return remainingNeed;
        }
    }

    /** 每季输出：事件顺序稳定，城镇按 UUID 排序，在途为副本。 */
    public static final class SeasonOutput {
        public final long season;
        /** false 表示季号早于 state.nextSeason，重复调用未推进。 */
        public boolean applied = true;
        public final ArrayList<Event> events = new ArrayList<>();
        public final ArrayList<TownReport> towns = new ArrayList<>();
        public final ArrayList<Shipment> shipments = new ArrayList<>();
        public int activeTowns;
        public int collapsedTowns;
        public int totalPopulation;
        /** 按镇本季剩余可外销（发运/损失后，供玩家商队预留），每镇按 Good 全量列出。 */
        public final TreeMap<UUID, EnumMap<Good, Integer>> remainingSupply = new TreeMap<>();
        /** 按镇本季剩余需求（内部撮合后，供玩家商队预留），每镇按 Good 全量列出。 */
        public final TreeMap<UUID, EnumMap<Good, Integer>> remainingNeed = new TreeMap<>();
        /** 同 remainingSupply / remainingNeed 的别名，便于按“可外销/需求”读取。 */
        public final TreeMap<UUID, EnumMap<Good, Integer>> exportableSupply = remainingSupply;
        public final TreeMap<UUID, EnumMap<Good, Integer>> remainingDemand = remainingNeed;
        /** 本季实际入账的返乡流入（仅活跃来源、真实凭据、正常返乡）。 */
        public final TreeMap<UUID, EnumMap<Good, Integer>> returnedInflow = new TreeMap<>();
        /** 未成交原因统计：机器可读小写原因键 → 次数。 */
        public final LinkedHashMap<String, Integer> noDealReasons = new LinkedHashMap<>();
        /** 同一统计的强类型视图。 */
        public final EnumMap<NoDealReason, Integer> noDealReasonCounts = new EnumMap<>(NoDealReason.class);

        SeasonOutput(long season) {
            this.season = season;
        }

        public void recordNoDeal(NoDealReason reason, int count) {
            if (reason == null || count <= 0) return;
            noDealReasonCounts.merge(reason, count, Integer::sum);
            noDealReasons.merge(reason.name().toLowerCase(Locale.ROOT), count, Integer::sum);
        }

        public int noDealCount(NoDealReason reason) {
            return reason == null ? 0 : noDealReasonCounts.getOrDefault(reason, 0);
        }

        public int noDealCount(String reason) {
            return reason == null ? 0 : noDealReasons.getOrDefault(reason.toLowerCase(Locale.ROOT), 0);
        }

        public Map<Good, Integer> remainingSupplyFor(UUID town) {
            EnumMap<Good, Integer> m = remainingSupply.get(town);
            return m == null ? Map.of() : immutableGoods(m);
        }

        public Map<Good, Integer> remainingNeedFor(UUID town) {
            EnumMap<Good, Integer> m = remainingNeed.get(town);
            return m == null ? Map.of() : immutableGoods(m);
        }

        public Map<Good, Integer> exportableFor(UUID town) {
            return remainingSupplyFor(town);
        }

        public Map<Good, Integer> demandFor(UUID town) {
            return remainingNeedFor(town);
        }

        public Map<Good, Integer> returnedInflowFor(UUID town) {
            EnumMap<Good, Integer> m = returnedInflow.get(town);
            return m == null ? Map.of() : immutableGoods(m);
        }

        public Map<String, Integer> noDealReasons() {
            return Collections.unmodifiableMap(noDealReasons);
        }

        public Map<NoDealReason, Integer> noDealReasonCounts() {
            return Collections.unmodifiableMap(noDealReasonCounts);
        }
    }

    // ------------------------------------------------------------------ 领域常量与工具

    private static final int FAR = 12000;
    private static final long DOM_RETAIN = domain("retain");
    private static final long DOM_MATCH = domain("match");
    private static final long DOM_INTERNAL = domain("internal");
    private static final long DOM_FOUND = domain("founding");
    private static final long DOM_SITE = domain("site");
    private static final long DOM_TOWN_ID = domain("town_id");

    private static final Set<String> COOKABLE = Set.of("minecraft:cow", "minecraft:sheep", "minecraft:pig",
            "minecraft:mooshroom", "minecraft:rabbit", "minecraft:chicken", "minecraft:cod", "minecraft:salmon",
            "minecraft:potato", "minecraft:kelp");
    private static final Set<String> FOOD = Set.of(
            "cow", "sheep", "pig", "chicken", "rabbit", "mooshroom",
            "pumpkin", "sweet_berries", "apple", "wheat", "melon", "melon_slice",
            "cod", "salmon", "tropical_fish", "pufferfish",
            "red_mushroom", "brown_mushroom", "glow_berries", "chorus_fruit", "cocoa_beans",
            "kelp", "beetroot", "potato", "carrot");
    private static final Set<String> STONE = Set.of(
            "stone", "cobblestone", "sandstone", "red_sandstone", "smooth_sandstone",
            "cut_sandstone", "chiseled_sandstone", "terracotta", "blackstone",
            "polished_blackstone", "basalt", "smooth_basalt", "polished_basalt",
            "deepslate", "cobbled_deepslate", "granite", "diorite", "andesite",
            "tuff", "calcite", "dripstone_block", "sand", "red_sand", "gravel",
            "clay", "snow_block", "ice", "packed_ice", "pointed_dripstone",
            "moss_block", "netherrack", "end_stone", "soul_sand", "soul_soil");
    /** 旧通用金属/其他矿物；保留给旧档与未细分矿石，不再吞并铁金铜绿宝石。 */
    private static final Set<String> METAL = Set.of(
            "coal", "quartz", "glowstone_dust", "lapis_lazuli", "diamond",
            "amethyst_shard", "netherite_scrap", "flint", "charcoal");
    private static final Set<String> IRON = Set.of(
            "raw_iron", "raw_iron_block", "iron_ingot", "iron_nugget", "iron_ore",
            "deepslate_iron_ore", "iron_block");
    private static final Set<String> GOLD = Set.of(
            "raw_gold", "raw_gold_block", "gold_ingot", "gold_nugget", "gold_ore",
            "deepslate_gold_ore", "nether_gold_ore", "gold_block");
    private static final Set<String> COPPER = Set.of(
            "raw_copper", "raw_copper_block", "copper_ingot", "copper_nugget", "copper_ore",
            "deepslate_copper_ore", "copper_block");
    private static final Set<String> EMERALD = Set.of(
            "emerald", "emerald_block", "emerald_ore", "deepslate_emerald_ore");

    private static final Good[] CRAFT_INPUTS = {
            Good.WOOD, Good.STONE, Good.METAL, Good.IRON, Good.GOLD, Good.COPPER, Good.EMERALD};
    private static final Good[] PRODUCTION_INPUTS = {Good.WOOD, Good.STONE, Good.IRON};

    private static final Set<String> CROP_IDS = Set.of(
            "wheat", "carrot", "potato", "beetroot", "pumpkin", "melon", "melon_slice",
            "sweet_berries", "apple", "cocoa_beans");
    private static final Set<String> LIVESTOCK_IDS = Set.of(
            "cow", "sheep", "pig", "chicken", "rabbit", "horse", "donkey", "mule", "llama");
    private static final Set<String> FISH_IDS = Set.of(
            "cod", "salmon", "tropical_fish", "pufferfish");

    private ForeignEconomy() {}

    /** 外部构造城镇并登记到世界；K 按初始状态估算。 */
    public static TownState addTown(WorldState state, UUID id, String dimension, int x, int z,
                                    List<String> products, Collection<String> professions,
                                    int population, long season, boolean externalOrigin) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(id, "id");
        if (state.towns.containsKey(id)) throw new IllegalArgumentException("duplicate town id: " + id);
        TownState t = new TownState();
        t.id = id;
        t.dimension = dimension == null ? "" : dimension;
        t.x = x;
        t.z = z;
        if (products != null) {
            for (String p : products) if (p != null && !p.isEmpty()) t.products.add(p);
        }
        if (professions != null) {
            for (String p : professions) {
                String n = normalizeProfession(p);
                if (!n.isEmpty()) t.professions.add(n);
            }
        }
        t.population = Math.max(1, population);
        t.peakPopulation = t.population;
        t.foundedSeason = season;
        t.externalOrigin = externalOrigin;
        t.active = true;
        t.recovery = 100;
        t.capacityK = capacityOf(t, season);
        state.towns.put(id, t);
        return t;
    }

    /** 物产 id 归类；未知物产返回 null（不参与交易，但仍计地方物产丰富度）。 */
    public static Good classify(String product) {
        if (product == null) return null;
        String id = product.trim().toLowerCase(Locale.ROOT);
        if (id.isEmpty()) return null;
        int colon = id.indexOf(':');
        if (colon >= 0) id = id.substring(colon + 1);
        if (FOOD.contains(id)) return Good.FOOD;
        if (Set.of("string", "bone", "arrow", "gunpowder", "slime_ball", "redstone").contains(id)) return Good.TROPHY;
        if (id.endsWith("_log") || id.endsWith("_stem") || id.equals("bamboo") || id.equals("cactus")) {
            return Good.WOOD;
        }
        if (STONE.contains(id)) return Good.STONE;
        if (EMERALD.contains(id) || id.endsWith("_emerald_ore")) return Good.EMERALD;
        if (IRON.contains(id) || id.endsWith("_iron_ore")) return Good.IRON;
        if (GOLD.contains(id) || id.endsWith("_gold_ore")) return Good.GOLD;
        if (COPPER.contains(id) || id.endsWith("_copper_ore")) return Good.COPPER;
        if (METAL.contains(id) || id.endsWith("_ore") || id.startsWith("raw_")) return Good.METAL;
        return null;
    }

    /** 专业名归一为能力标签。 */
    public static String normalizeProfession(String raw) {
        if (raw == null) return "";
        String p = raw.trim().toLowerCase(Locale.ROOT);
        if (p.isEmpty()) return "";
        int colon = p.indexOf(':');
        if (colon >= 0) p = p.substring(colon + 1);
        if (p.contains("smith") || p.contains("forge") || p.contains("metal")) return PROF_SMITHING;
        if (p.contains("carpent") || p.contains("wood") || p.contains("weav") || p.contains("tailor")) {
            return PROF_CARPENTRY;
        }
        if (p.contains("mason") || p.contains("stone")) return PROF_MASONRY;
        if (p.contains("farm") || p.contains("herb") || p.contains("cook") || p.contains("gather")) {
            return PROF_FARMING;
        }
        if (p.contains("scholar") || p.contains("librarian") || p.contains("scribe") || p.contains("teach")) {
            return PROF_SCHOLAR;
        }
        if (p.contains("heal") || p.contains("doctor") || p.contains("medic") || p.contains("nurse")) {
            return PROF_HEALING;
        }
        return p;
    }

    /** 交换比例（只用于实物易货数量平衡，不是可储财富）。 */
    public static int value(Good good) {
        if (good == null) return 0;
        return switch (good) {
            case FOOD, WOOD, STONE, FODDER, KINDLING -> 1;
            case METAL, IRON, COPPER -> 2;
            case GOLD, CRAFT, EMERALD -> 3;
            case TROPHY -> 2;
        };
    }

    /** 职业主输入：铁匠专要铁（旧通用 METAL 仅作兼容），不得以金替铁。 */
    private static Good inputFor(String profession) {
        String p = normalizeProfession(profession);
        if (p.equals(PROF_SMITHING)) return Good.IRON;
        if (p.equals(PROF_CARPENTRY)) return Good.WOOD;
        if (p.equals(PROF_MASONRY)) return Good.STONE;
        return null;
    }

    /** 撮合时需求方可接受的供给品类：同类优先；铁可用铜降级替代，绝不以金替铁。 */
    private static boolean acceptsSubstitute(Good need, Good supplied) {
        if (need == null || supplied == null) return false;
        if (need == supplied) return true;
        return switch (need) {
            case IRON -> supplied == Good.COPPER;
            case METAL -> supplied == Good.IRON || supplied == Good.COPPER;
            case COPPER -> false;
            default -> false;
        };
    }

    private static boolean hasProfession(TownState t, String canonical) {
        for (String p : t.professions) if (canonical.equals(normalizeProfession(p))) return true;
        return false;
    }

    // ------------------------------------------------------------------ 主入口

    /** 推进一季。季度顺序：合入凭据与抵达 → 恢复与 K/峰值 → 提出供需 → 匹配 → 出发/在途/返程 → 冲突 → 新生。 */
    public static SeasonOutput advance(WorldState state, SeasonInput input) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(input, "input");
        if (input.season < state.nextSeason) {
            SeasonOutput duplicate = new SeasonOutput(input.season);
            duplicate.applied = false;
            fillReports(state, duplicate, null);
            return duplicate;
        }
        if (input.season > state.nextSeason) {
            throw new IllegalArgumentException("season gap: expected " + state.nextSeason + ", got " + input.season);
        }
        if (state.nextShipmentId < 1L) state.nextShipmentId = 1L;
        if (state.shipments == null || state.towns == null || state.processedReceipts == null) {
            throw new IllegalStateException("world state collections missing");
        }
        long season = input.season;
        long seed = input.seed;
        SeasonOutput out = new SeasonOutput(season);

        state.shipments.sort(Comparator.comparingLong(s -> s.id));

        if (input.allowInternalConflict) disputes(state, input, out);
        // ---- 0. 归一已存状态
        for (TownState t : townsByUuid(state.towns)) {
            normalizeTown(t);
            if (t.active && t.population <= 0) {
                collapse(t, season, "empty", null, out);
            }
        }

        // 本季工作账
        Map<UUID, EnumMap<Good, Integer>> inflow = new HashMap<>();
        Map<UUID, EnumMap<Good, Integer>> withdrawn = new HashMap<>();
        for (TownState t : townsByUuid(state.towns)) {
            if (!t.active) continue;
            inflow.put(t.id, newGoods());
            withdrawn.put(t.id, newGoods());
        }
        Set<String> seenThisCall = new HashSet<>();

        // ---- 1. 合入唯一凭据的实体结果与冲突（按 id 稳定排序）
        List<Pending> pending = new ArrayList<>();
        for (Receipt r : input.receipts) {
            if (r == null || r.id().isEmpty()) continue;
            pending.add(new Pending(r.id(), r, null));
        }
        for (ConflictReport c : input.conflicts) {
            if (c == null || c.id().isEmpty()) continue;
            pending.add(new Pending(c.id(), null, c));
        }
        pending.sort(Comparator.comparing(Pending::id).thenComparingInt(p -> p.conflict() == null ? 1 : 0));
        for (Pending p : pending) {
            if (!seenThisCall.add(p.id())) continue;
            if (state.processedReceipts.contains(p.id())) continue;
            state.processedReceipts.add(p.id());
            if (p.receipt() != null) applyReceipt(state, p.receipt(), season, seed, inflow, withdrawn, out);
            else applyConflict(state, p.conflict(), season, withdrawn, out);
        }

        // ---- 2. 外部人口增长（ForeignPopulation 结果）仅合入非负增量
        for (Map.Entry<UUID, Integer> e : input.naturalGrowth.entrySet()) {
            if (e == null || e.getKey() == null || e.getValue() == null || e.getValue() <= 0) continue;
            TownState t = state.towns.get(e.getKey());
            if (t == null || !t.active) continue;
            int add = e.getValue();
            t.population += add;
            out.events.add(new Event(EventType.GROWTH, season, t.id, null, null, add, "external", ""));
        }

        // ---- 3. 在途损失（幂等、只记一次）
        List<TransitLoss> losses = new ArrayList<>();
        for (TransitLoss l : input.transitLosses) {
            if (l == null || l.receiptId() == null || l.receiptId().isEmpty() || l.quantity() <= 0) continue;
            losses.add(l);
        }
        losses.sort(Comparator.comparing(TransitLoss::receiptId).thenComparingLong(TransitLoss::shipmentId));
        for (TransitLoss l : losses) {
            if (!seenThisCall.add(l.receiptId())) continue;
            if (state.processedReceipts.contains(l.receiptId())) continue;
            state.processedReceipts.add(l.receiptId());
            Shipment s = findShipment(state, l.shipmentId());
            if (s == null || s.arrived || s.remaining <= 0 || s.good == null) {
                out.events.add(new Event(EventType.RECEIPT_IGNORED, season, null, null, null, 0,
                        l.receiptId(), "transit_target_unavailable"));
                continue;
            }
            int lost = Math.min(l.quantity(), s.remaining);
            s.remaining -= lost;
            s.lost += lost;
            out.events.add(new Event(EventType.GOODS_LOST_IN_TRANSIT, season, s.origin, s.destination,
                    s.good, lost, l.receiptId(), "shipment=" + s.id));
        }

        // ---- 4. 抵达（送货/改道）与返程
        processArrivalsAndReturns(state, season, inflow, out);

        // ---- 5. 恢复、K/峰值、构建本季市场
        TreeMap<UUID, Market> markets = new TreeMap<>();
        for (TownState t : townsByUuid(state.towns)) {
            if (!t.active) continue;
            EnumMap<Good, Integer> in = inflow.get(t.id);
            if (in == null) {
                in = newGoods();
                inflow.put(t.id, in);
            }
            for (Good g : Good.values()) {
                if (in.get(g) > 0) t.lastImport.put(g, season);
            }
            recoveryTick(t, season, out);
            encounter(t, seed, season);
            int oldK = t.capacityK;
            int newK = capacityOf(t, season);
            t.capacityK = newK;
            if (oldK > 0 && oldK != newK) {
                out.events.add(new Event(EventType.CAPACITY_CHANGED, season, t.id, null, null,
                        newK, String.valueOf(oldK), ""));
            }
            if (t.population > t.peakPopulation) {
                t.peakPopulation = t.population;
                out.events.add(new Event(EventType.PEAK, season, t.id, null, null,
                        t.peakPopulation, "", ""));
            }
            Market m = buildMarket(t, inflow.get(t.id), withdrawn.get(t.id), out, season);
            markets.put(t.id, m);
        }

        // ---- 5b. 村庄市场只作有限补缺：有对应支付与明确去向，不形成本地物产或可外销余量
        applyVillageMarkets(input, markets, season, out);

        // ---- 6. 共同期初状态上提出并匹配交易（双方接受、争用按可承诺余量）
        List<Market> active = new ArrayList<>();
        for (TownState t : townsByUuid(state.towns)) {
            if (!t.active) continue;
            Market m = markets.get(t.id);
            if (m != null && m.town.population > 0) active.add(m);
        }
        List<Deal> deals = match(active, seed, season, out);
        List<Shipment> dispatchedNow = new ArrayList<>();

        // ---- 7. 出发前损失（有凭据），可令承诺量只能部分发运
        List<DispatchLoss> dispatch = new ArrayList<>();
        for (DispatchLoss d : input.dispatchLosses) {
            if (d == null || d.receiptId() == null || d.receiptId().isEmpty() || d.quantity() <= 0) continue;
            dispatch.add(d);
        }
        dispatch.sort(Comparator.comparing(DispatchLoss::receiptId)
                .thenComparing(d -> d.town() == null ? new UUID(0L, 0L) : d.town())
                .thenComparingInt(d -> d.good() == null ? -1 : d.good().ordinal()));
        for (DispatchLoss d : dispatch) {
            if (!seenThisCall.add(d.receiptId())) continue;
            if (state.processedReceipts.contains(d.receiptId())) continue;
            state.processedReceipts.add(d.receiptId());
            TownState t = d.town() == null ? null : state.towns.get(d.town());
            Market m = t == null ? null : markets.get(t.id);
            if (t == null || !t.active || m == null || d.good() == null) {
                out.events.add(new Event(EventType.RECEIPT_IGNORED, season, d.town(), null, d.good(),
                        0, d.receiptId(), "dispatch_target_unavailable"));
                continue;
            }
            m.dispatchLoss.put(d.good(), m.dispatchLoss.get(d.good()) + d.quantity());
            m.departPool.put(d.good(), Math.max(0, m.departPool.get(d.good()) - d.quantity()));
            out.events.add(new Event(EventType.GOODS_LOST, season, t.id, null, d.good(),
                    d.quantity(), d.receiptId(), "dispatch_loss"));
        }

        // ---- 8. 按出发兑现：承诺 10 只装 6 时只扣 6，接收方抵达前仍短缺
        for (Deal deal : deals) {
            boolean legA = dispatchLeg(state, markets, deal.from, deal.to, deal.goodFrom, deal.qtyFrom,
                    deal.travel, season, out, dispatchedNow);
            boolean legB = dispatchLeg(state, markets, deal.to, deal.from, deal.goodTo, deal.qtyTo,
                    deal.travel, season, out, dispatchedNow);
        }

        // ---- 9. 贸易不再随机授予职业；旧档 learnedProfessions 由 normalizeTown 保留。
        // ---- 10. 可选的外镇间实际冲突（前史用；普通袭击保留至少一名幸存者，不直接灭镇）
        if (input.allowInternalConflict && input.internalConflictOneIn > 0) {
            internalConflicts(active, state, seed, season, input.internalConflictOneIn, dispatchedNow, out);
        }

        // ---- 11. 独立外来新生机会
        if (input.allowExternalFounding) {
            maybeFoundExternal(state, input, season, seed, out);
        }

        // ---- 12. 结算本季短缺变化并写回
        for (TownState t : townsByUuid(state.towns)) {
            if (!t.active) {
                t.shortage.clear();
                continue;
            }
            Market m = markets.get(t.id);
            if (m == null) continue;
            EnumMap<Good, Integer> old = new EnumMap<>(Good.class);
            for (Good g : Good.values()) old.put(g, t.shortage.getOrDefault(g, 0));
            t.shortage.clear();
            for (Good g : Good.values()) {
                int now = Math.max(0, m.need.get(g));
                int was = old.get(g);
                if (now > 0) t.shortage.put(g, now);
                if (now > was) {
                    out.events.add(new Event(EventType.SHORTAGE, season, t.id, null, g,
                            now, "now=" + now, "was=" + was));
                } else if (now < was) {
                    out.events.add(new Event(EventType.SHORTAGE_RELIEVED, season, t.id, null, g,
                            was - now, "now=" + now, "was=" + was));
                }
            }
        }

        state.nextSeason = season + 1;
        fillReports(state, out, markets);
        recordSeason(state, out, season);
        return out;
    }

    // ------------------------------------------------------------------ 凭据/冲突结算

    private record Pending(String id, Receipt receipt, ConflictReport conflict) {}

    private static void applyReceipt(WorldState state, Receipt r, long season, long seed,
                                     Map<UUID, EnumMap<Good, Integer>> inflow,
                                     Map<UUID, EnumMap<Good, Integer>> withdrawn,
                                     SeasonOutput out) {
        TownState t = r.town() == null ? null : state.towns.get(r.town());
        if (t == null || !t.active) {
            out.events.add(new Event(EventType.RECEIPT_IGNORED, season, r.town(), null, r.good(),
                    0, r.id(), "unknown_or_inactive_town"));
            return;
        }
        if (r.kind() == null) {
            out.events.add(new Event(EventType.RECEIPT_IGNORED, season, t.id, null, r.good(),
                    0, r.id(), "missing_kind"));
            return;
        }
        switch (r.kind()) {
            case POPULATION_IN -> {
                int add = Math.max(0, r.amount());
                if (add <= 0) return;
                t.population += add;
                out.events.add(new Event(EventType.MIGRANTS_IN, season, t.id, null, null,
                        add, r.note(), "receipt=" + r.id()));
            }
            case POPULATION_OUT -> {
                int rem = Math.min(t.population, Math.max(0, r.amount()));
                if (rem <= 0) return;
                t.population -= rem;
                out.events.add(new Event(EventType.MIGRANTS_OUT, season, t.id, null, null,
                        rem, r.note(), "receipt=" + r.id()));
                if (t.population <= 0) collapse(t, season, "dispersed", null, out);
            }
            case GOODS_GAINED, CARAVAN_RETURNED -> {
                if (r.good() == null || r.amount() <= 0) {
                    out.events.add(new Event(EventType.RECEIPT_IGNORED, season, t.id, null, r.good(),
                            0, r.id(), r.kind() == ReceiptKind.CARAVAN_RETURNED
                            ? "invalid_return_inflow" : "invalid_goods_gain"));
                    return;
                }
                inflow.get(t.id).put(r.good(), inflow.get(t.id).get(r.good()) + r.amount());
                if (r.kind() == ReceiptKind.CARAVAN_RETURNED) {
                    out.returnedInflow.computeIfAbsent(t.id, key -> newGoods())
                            .merge(r.good(), r.amount(), Integer::sum);
                }
                out.events.add(new Event(EventType.GOODS_GAINED, season, t.id, null, r.good(),
                        r.amount(), r.kind() == ReceiptKind.CARAVAN_RETURNED ? "caravan_return" : r.note(),
                        "receipt=" + r.id()));
            }
            case GOODS_LOST -> {
                if (r.good() == null || r.amount() <= 0) {
                    out.events.add(new Event(EventType.RECEIPT_IGNORED, season, t.id, null, r.good(),
                            0, r.id(), "invalid_goods_loss"));
                    return;
                }
                withdrawn.get(t.id).put(r.good(), withdrawn.get(t.id).get(r.good()) + r.amount());
                out.events.add(new Event(EventType.GOODS_LOST, season, t.id, null, r.good(),
                        r.amount(), r.note(), "receipt=" + r.id()));
            }
            case PROFESSION_GAINED -> {
                String prof = normalizeProfession(r.profession());
                if (prof.isEmpty()) return;
                boolean added = t.professions.add(prof);
                out.events.add(new Event(EventType.PROFESSION_GAINED, season, t.id, null, null,
                        0, prof, added ? "receipt=" + r.id() : "already_present"));
            }
            case PROFESSION_LOST -> {
                String prof = normalizeProfession(r.profession());
                if (prof.isEmpty()) return;
                if (!t.professions.contains(prof)) {
                    if (t.learnedProfessions != null) t.learnedProfessions.remove(prof);
                    return;
                }
                double chance = t.population >= 20 ? 0.5 : t.population >= 10 ? 0.3 : 0.1;
                double roll = new Rng(seedFor(seed, DOM_RETAIN, season, t.id, hashString(prof))).nextDouble();
                if (roll < chance) {
                    out.events.add(new Event(EventType.PROFESSION_RETAINED, season, t.id, null, null,
                            0, prof, "apprentice_takeover"));
                } else {
                    t.professions.remove(prof);
                    if (t.learnedProfessions != null) t.learnedProfessions.remove(prof);
                    out.events.add(new Event(EventType.PROFESSION_LOST, season, t.id, null, null,
                            0, prof, "master_lost"));
                }
            }
            case ABANDONED -> {
                int before = t.population;
                if (before > 0) {
                    out.events.add(new Event(EventType.MIGRANTS_OUT, season, t.id, null, null,
                            before, r.note(), "all_survivors_left"));
                }
                t.population = 0;
                collapse(t, season, "dispersed", null, out);
            }
        }
    }

    private static void applyConflict(WorldState state, ConflictReport c, long season,
                                      Map<UUID, EnumMap<Good, Integer>> withdrawn,
                                      SeasonOutput out) {
        TownState d = c.defender() == null ? null : state.towns.get(c.defender());
        if (d == null || !d.active) {
            out.events.add(new Event(EventType.RECEIPT_IGNORED, season, c.attacker(), c.defender(), null,
                    0, c.id(), "conflict_target_unavailable"));
            return;
        }
        TownState a = c.attacker() == null ? null : state.towns.get(c.attacker());
        // 攻击方可以是玩家/实体等未登记为外镇的一方：仅当它是活跃外镇时才回写其损失。
        boolean attackerActive = a != null && a.active && !a.id.equals(d.id);
        // 先记货物损失（实际被夺/毁）
        if (attackerActive) {
            for (Map.Entry<Good, Integer> e : c.attackerGoodsLost().entrySet()) {
                if (e.getValue() == null || e.getValue() <= 0) continue;
                withdrawn.get(a.id).put(e.getKey(), withdrawn.get(a.id).get(e.getKey()) + e.getValue());
                out.events.add(new Event(EventType.GOODS_LOST, season, a.id, d.id, e.getKey(),
                        e.getValue(), "conflict", "report=" + c.id()));
            }
        }
        for (Map.Entry<Good, Integer> e : c.defenderGoodsLost().entrySet()) {
            if (e.getValue() == null || e.getValue() <= 0) continue;
            withdrawn.get(d.id).put(e.getKey(), withdrawn.get(d.id).get(e.getKey()) + e.getValue());
            out.events.add(new Event(EventType.GOODS_LOST, season, d.id, c.attacker(), e.getKey(),
                    e.getValue(), "conflict", "report=" + c.id()));
        }
        int beforeD = d.population;
        int lossD = Math.max(0, Math.min(beforeD, c.defenderLosses()));
        if (lossD > 0) {
            d.population -= lossD;
            out.events.add(new Event(EventType.CONFLICT, season, d.id, c.attacker(), null,
                    lossD, "defender", c.note().isEmpty() ? "report=" + c.id() : c.note()));
            dropRecovery(d, d.id, c.attacker(), shock(lossD, beforeD, 15, 60), "conflict", season, out);
        }
        int beforeA = attackerActive ? a.population : 0;
        int lossA = attackerActive ? Math.max(0, Math.min(beforeA, c.attackerLosses())) : 0;
        if (lossA > 0) {
            a.population -= lossA;
            out.events.add(new Event(EventType.CONFLICT, season, a.id, d.id, null,
                    lossA, "attacker", c.note().isEmpty() ? "report=" + c.id() : c.note()));
            dropRecovery(a, a.id, d.id, shock(lossA, beforeA, 15, 60), "conflict", season, out);
        }
        // 只有全部人口实际死亡/离散才覆灭
        if (a != null && attackerActive && a.population <= 0) collapse(a, season, "conflict", d.id, out);
        if (d.population <= 0) collapse(d, season, "conflict", c.attacker(), out);
    }

    private static int shock(int loss, int before, int base, int scale) {
        if (before <= 0 || loss <= 0) return 0;
        double ratio = (double) loss / before;
        int s = base + (int) Math.round(scale * ratio);
        return Math.max(0, Math.min(80, s));
    }

    private static void dropRecovery(TownState t, UUID town, UUID other, int amount,
                                     String key, long season, SeasonOutput out) {
        if (t == null || !t.active || amount <= 0) return;
        int before = t.recovery;
        t.recovery = Math.max(0, t.recovery - amount);
        int actual = before - t.recovery;
        if (actual > 0) {
            out.events.add(new Event(EventType.RECOVERY_DROPPED, season, town, other, null,
                    actual, key, "to=" + t.recovery));
        }
    }

    private static void collapse(TownState t, long season, String reason, UUID by, SeasonOutput out) {
        if (!t.active) return;
        int before = t.population;
        t.active = false;
        t.population = 0;
        t.collapsedSeason = season;
        t.collapseReason = reason == null ? "" : reason;
        t.shortage.clear();
        t.lastImport.clear();
        out.events.add(new Event(EventType.TOWN_COLLAPSED, season, t.id, by, null,
                0, t.collapseReason, "population=" + before));
    }

    // ------------------------------------------------------------------ 在途、抵达与返程

    private static Shipment findShipment(WorldState state, long id) {
        for (Shipment s : state.shipments) if (s.id == id) return s;
        return null;
    }

    private static void processArrivalsAndReturns(WorldState state, long season,
                                                  Map<UUID, EnumMap<Good, Integer>> inflow,
                                                  SeasonOutput out) {
        List<Long> removeIds = new ArrayList<>();
        for (Shipment s : state.shipments) {
            if (s.good == null) continue;
            if (!s.arrived && s.arriveSeason <= season) {
                s.arrived = true;
                int deliver = Math.max(0, s.remaining);
                s.remaining = 0;
                TownState dest = state.towns.get(s.destination);
                TownState origin = state.towns.get(s.origin);
                if (deliver > 0) {
                    if (dest != null && dest.active) {
                        inflow.get(dest.id).put(s.good, inflow.get(dest.id).get(s.good) + deliver);
                        out.events.add(new Event(EventType.GOODS_ARRIVED, season, dest.id, s.origin,
                                s.good, deliver, "shipment=" + s.id, "lostOnWay=" + s.lost));
                    } else if (origin != null && origin.active) {
                        inflow.get(origin.id).put(s.good, inflow.get(origin.id).get(s.good) + deliver);
                        out.events.add(new Event(EventType.GOODS_DIVERTED, season, origin.id, s.destination,
                                s.good, deliver, "shipment=" + s.id, "destination_fallen"));
                    } else {
                        out.events.add(new Event(EventType.GOODS_LOST, season, s.origin, s.destination,
                                s.good, deliver, "shipment=" + s.id, "both_ends_fallen"));
                    }
                }
            }
            if (s.arrived && s.returnSeason <= season) {
                out.events.add(new Event(EventType.CARAVAN_RETURNED, season, s.origin, s.destination,
                        s.good, 0, "shipment=" + s.id, ""));
                removeIds.add(s.id);
            }
        }
        if (!removeIds.isEmpty()) {
            Set<Long> remove = new HashSet<>(removeIds);
            state.shipments.removeIf(s -> remove.contains(s.id));
        }
    }

    // ------------------------------------------------------------------ 恢复与承载量

    private static void recoveryTick(TownState t, long season, SeasonOutput out) {
        if (t.recovery >= 100) {
            t.recovery = 100;
            return;
        }
        int gain = 4;
        if (hasProfession(t, PROF_HEALING)) gain += 3;
        boolean materials = hasLocalKind(t, Good.WOOD) || hasLocalKind(t, Good.STONE)
                || t.lastImport.getOrDefault(Good.WOOD, Long.MIN_VALUE) >= season - 1
                || t.lastImport.getOrDefault(Good.STONE, Long.MIN_VALUE) >= season - 1;
        if (materials) gain += 3;
        if (t.shortage.getOrDefault(Good.FOOD, 0) > 0) gain = Math.max(1, gain / 2);
        int before = t.recovery;
        t.recovery = Math.min(100, before + gain);
        if (t.recovery > before) {
            out.events.add(new Event(EventType.RECOVERY_GAINED, season, t.id, null, null,
                    t.recovery - before, "to=" + t.recovery, ""));
            if (t.recovery == 100) {
                out.events.add(new Event(EventType.RECOVERED, season, t.id, null, null, 100, "", ""));
            }
        }
    }

    /**
     * 承载量 K：按真实可持续资源种类组合、专业与暂时进口差异计算，有界且不直接裁人口。
     * 不再对 8 物产 / 4 职业做封顶饱和；未知地理只给中性基线，不按贫瘠惩罚。
     * 进口只作为暂时贸易缓冲，不视为本地食物/农业/畜牧禀赋。
     */
    public static int capacityOf(TownState t, long season) {
        if (t == null) return 1;
        TreeSet<String> distinct = new TreeSet<>();
        EnumMap<Good, Integer> counts = new EnumMap<>(Good.class);
        int unknown = 0;
        int crops = 0, livestock = 0, fish = 0, otherFood = 0;
        if (t.products != null) {
            for (String p : t.products) {
                if (p == null || p.isEmpty()) continue;
                String id = p.trim().toLowerCase(Locale.ROOT);
                if (!distinct.add(id)) continue;
                Good g = classify(p);
                if (g == null) {
                    unknown++;
                    continue;
                }
                counts.merge(g, 1, Integer::sum);
                String path = id;
                int colon = path.indexOf(':');
                if (colon >= 0) path = path.substring(colon + 1);
                if (g == Good.FOOD) {
                    if (CROP_IDS.contains(path)) crops++;
                    else if (LIVESTOCK_IDS.contains(path)) livestock++;
                    else if (FISH_IDS.contains(path)) fish++;
                    else otherFood++;
                }
            }
        }
        boolean noEvidence = distinct.isEmpty();
        // 未知/无地理记录：中性基线，避免把未知判成贫瘠；有记录时按实际资源加权。
        int env = noEvidence ? 34 : 14;
        env += resourceWeight(counts.getOrDefault(Good.FOOD, 0), 22);
        env += resourceWeight(counts.getOrDefault(Good.WOOD, 0), 14);
        env += resourceWeight(counts.getOrDefault(Good.STONE, 0), 12);
        env += resourceWeight(counts.getOrDefault(Good.IRON, 0), 16);
        env += resourceWeight(counts.getOrDefault(Good.COPPER, 0), 10);
        env += resourceWeight(counts.getOrDefault(Good.GOLD, 0), 7);
        env += resourceWeight(counts.getOrDefault(Good.EMERALD, 0), 5);
        env += resourceWeight(counts.getOrDefault(Good.METAL, 0), 6);
        env += resourceWeight(counts.getOrDefault(Good.CRAFT, 0), 8);
        // 未知非空物产也保留少量多样性，不判零/贫瘠。
        env += Math.min(6, unknown * 2);

        // 真实组合互补：只有实际存在的可持续门类组合才产生加成。
        boolean food = counts.getOrDefault(Good.FOOD, 0) > 0;
        boolean wood = counts.getOrDefault(Good.WOOD, 0) > 0;
        boolean stone = counts.getOrDefault(Good.STONE, 0) > 0;
        boolean iron = counts.getOrDefault(Good.IRON, 0) > 0;
        if (food && wood) env += 5;
        if (food && stone) env += 3;
        if (wood && stone) env += 5;
        if (food && crops > 0 && livestock > 0) env += 7;
        if (food && fish > 0) env += Math.min(5, 2 + fish * 2);
        if (iron && (wood || stone)) env += 6;
        if (counts.getOrDefault(Good.COPPER, 0) > 0 && iron) env += 3;
        if (counts.getOrDefault(Good.CRAFT, 0) > 0 && (wood || iron)) env += 4;

        // 专业按实际匹配的资源产生差异，同数量不同组合不再趋同。
        Set<String> seenProf = new HashSet<>();
        if (t.professions != null) {
            for (String raw : t.professions) {
                String prof = normalizeProfession(raw);
                if (prof.isEmpty() || !seenProf.add(prof)) continue;
                switch (prof) {
                    case PROF_FARMING -> env += food ? (crops > 0 ? 13 : 10) : 2;
                    case PROF_CARPENTRY -> env += wood ? 9 : 2;
                    case PROF_MASONRY -> env += stone ? 8 : 2;
                    case PROF_SMITHING -> env += counts.getOrDefault(Good.IRON, 0) > 0 ? 10
                            : counts.getOrDefault(Good.COPPER, 0) > 0 ? 4 : 2;
                    case PROF_SCHOLAR -> env += 5;
                    case PROF_HEALING -> env += 4;
                    default -> env += 2;
                }
            }
        }
        // 活跃村庄市场是市场机会而非自然禀赋，只给有限加成。
        if (t.villageMarket) env += 5;

        // 暂时进口差异：只形成本季/近期缓冲，过期消失，绝不顶替本地食物或资源禀赋。
        int recent = 0;
        if (t.lastImport != null) {
            for (Good g : Good.values()) {
                Long at = t.lastImport.get(g);
                if (at != null && at >= season - 2) recent++;
            }
        }
        env += Math.min(10, recent * 2);
        if (recent > 0 && t.villageMarket) env += 1;

        // 没有本地食物禀赋时只按结构性条件折减；进口食物不解除这一条件。
        double condition = 1.0;
        if (!noEvidence && !food) condition *= 0.86;
        int shortKinds = 0;
        if (t.shortage != null) {
            for (Good g : Good.values()) {
                Integer v = t.shortage.get(g);
                if (v != null && v > 0) shortKinds++;
            }
        }
        if (shortKinds > 0) {
            condition *= Math.max(0.65, 1.0 - 0.06 * shortKinds);
            Integer foodShort = t.shortage == null ? null : t.shortage.get(Good.FOOD);
            if (foodShort != null && foodShort > 0) condition *= 0.90;
        }
        double rec = Math.max(0, Math.min(100, t.recovery)) / 100.0;
        double recoveryFactor = 0.65 + 0.35 * rec;
        if (t.habitat != null) {
            int support = t.habitat.food(hasProfession(t, PROF_FARMING));
            env = Math.min(env, 24 + support * 5) + 2 * t.habitat.timber() + Math.min(25, support / 2);
            env -= t.disruption;
        }
        long k = Math.round(env * condition * recoveryFactor);
        return (int) Math.max(8L, Math.min(512L, k));
    }

    private static int resourceWeight(int count, int firstWeight) {
        int total = 0;
        int next = firstWeight;
        for (int i = 0; i < count; i++) {
            total += Math.max(1, next);
            next /= 2;
        }
        return total;
    }

    // ------------------------------------------------------------------ 本季供需（可供、想换、暂缺）

    private static final class Market {
        final TownState town;
        final EnumSet<Good> local = EnumSet.noneOf(Good.class);
        final EnumMap<Good, Integer> supply = newGoods();
        final EnumMap<Good, Integer> need = newGoods();
        final EnumMap<Good, Integer> remainingSupply = newGoods();
        final EnumMap<Good, Integer> remainingNeed = newGoods();
        final EnumMap<Good, Integer> departPool = newGoods();
        final EnumMap<Good, Integer> dispatchLoss = newGoods();
        final ArrayList<String> idleCraftNames = new ArrayList<>();

        Market(TownState town) {
            this.town = town;
        }
    }

    static void encounter(TownState t, long seed, long season) {
        t.disruption = 0;
        t.trophy = "";
        t.trophyCount = 0;
        if (t.peaceful || t.habitat == null || t.habitat.danger() == 0 && t.huts == 0) return;
        int available = t.population - Math.max(1, t.protectedResidents);
        t.survivors.removeIf(veteran -> veteran.first() < season - 160);
        while (t.survivors.size() > Math.max(0, available)) t.survivors.remove(0);
        if (available <= 0) return;
        var rng = new java.util.SplittableRandom(seed ^ t.id.getLeastSignificantBits()
                ^ Long.rotateLeft(t.id.getMostSignificantBits(), 17) ^ season * 0x9e3779b97f4a7c15L);
        int roll = rng.nextInt(40);
        if (roll >= t.habitat.danger() + Math.min(6, 2 * t.huts)) return;
        var threat = t.habitat.threat(roll, t.seasonDay, rng);
        if (threat == null) return;
        t.encounters++;
        int defence = (t.professions.contains("warrior") ? 35 : 0) + t.recovery / 5
                + Math.min(12, 24 * t.survivors.size() / available);
        if ((threat.mob().equals("bogged") || threat.mob().equals("witch") || threat.mob().equals("cave_spider"))
                && t.habitat.milk(hasProfession(t, PROF_SMITHING))) defence += 8;
        if (t.slowingArrows > 0) {
            t.slowingArrows--;
            defence += 20;
        } else if (t.poisonArrows > 0 && Set.of("creeper", "pillager", "slime").contains(threat.mob())) {
            t.poisonArrows--;
            defence += 10;
        }
        t.disruption = Math.max(1, (100 - defence) / 20);
        int veteran = -1;
        for (int i = 0; i < t.survivors.size(); i++) {
            if (t.survivors.get(i).terrain().equals(threat.terrain())) {
                veteran = i;
                break;
            }
        }
        if (veteran >= 0 && t.survivors.size() < available && rng.nextBoolean()) veteran = -1;
        if (rng.nextInt(100) < Math.max(1, 38 - defence)) {
            t.population--;
            t.casualties++;
            if (veteran >= 0) t.survivors.remove(veteran);
            else if (t.survivors.size() >= available) t.survivors.remove(0);
            t.recovery = Math.max(0, t.recovery - 5);
        } else {
            if (veteran >= 0) {
                var trained = t.survivors.remove(veteran);
                t.survivors.add(new Veteran(trained.first(), season, trained.terrain(), trained.battles() + 1));
            } else if (t.survivors.size() < available) {
                t.survivors.add(new Veteran(season, season, threat.terrain(), 1));
            }
            // 仅取胜后可搬运的一类普通掉落。没有玩家参与，不触发玩家限定池。
            t.trophy = switch (threat.mob()) {
                case "creeper" -> "minecraft:gunpowder";
                case "spider", "cave_spider" -> "minecraft:string";
                case "slime" -> "minecraft:slime_ball";
                case "skeleton", "stray", "bogged" -> rng.nextBoolean() ? "minecraft:bone" : "minecraft:arrow";
                case "witch" -> "minecraft:redstone";
                default -> "";
            };
            if (!t.trophy.isEmpty()) t.trophyCount = threat.mob().equals("witch") ? rng.nextInt(4, 9) : rng.nextInt(3);
            if (t.trophyCount == 0) t.trophy = "";
        }
    }

    private static int output(TownState t, Good good) {
        int base = 2 + ceilDiv(Math.max(1, t.population), 12);
        if (t.habitat == null) return base;
        return Math.max(0, Math.min(base, t.habitat.yieldFor(good, hasProfession(t, PROF_MASONRY),
                hasProfession(t, PROF_SMITHING), t.population)) - t.disruption);
    }

    private static Market buildMarket(TownState t, EnumMap<Good, Integer> inflow,
                                      EnumMap<Good, Integer> withdrawn, SeasonOutput out, long season) {
        Market m = new Market(t);
        if (t.products != null) {
            for (String p : t.products) {
                Good g = classify(p);
                if (g != null) m.local.add(g);
            }
        }
        if (t.trophyCount > 0) m.supply.put(Good.TROPHY, t.trophyCount);
        int pop = Math.max(1, t.population);
        EnumMap<Good, Integer> left = newGoods();
        CopyGoods.copyInto(inflow, left);

        // 1. 食物：只认自然来源的本地食物禀赋；进口食物只用于消费，不形成本地农业/畜牧。
        if (t.habitat != null) {
            int required = ceilDiv(pop, 5);
            int harvest = Math.max(0, t.habitat.food(hasProfession(t, PROF_FARMING)) - t.disruption);
            // 进口木料可以当季制碗补缺，不形成林业，也不把补缺转为外销量。
            if (t.habitat.timber() == 0 && t.habitat.stew() > 0 && harvest < required
                    && consume(left, Good.WOOD, 1) > 0)
                harvest += Math.min(required - harvest, t.habitat.stew());
            int balance = Math.min(harvest, required + ceilDiv(pop, 10)) - required;
            if (balance > 0) m.supply.put(Good.FOOD, balance);
            if (balance < 0) {
                int deficit = -balance;
                // 返程带回的种子可短期饲喂本地鸡群。树苗每株可提供半次普通熔炉加工。
                if (t.products.contains("minecraft:chicken")) {
                    int pairs = Math.min(deficit, Math.min(t.habitat.forage(), left.get(Good.FODDER) / 2));
                    deficit -= consume(left, Good.FODDER, 2 * pairs) / 2;
                }
                if (t.habitat.forage() > 0 && t.products.stream().anyMatch(COOKABLE::contains)) {
                    int cooked = Math.min(deficit, Math.min(t.habitat.forage(), left.get(Good.KINDLING) / 2));
                    deficit -= consume(left, Good.KINDLING, 2 * cooked) / 2;
                }
                m.need.put(Good.FOOD, deficit - consume(left, Good.FOOD, deficit));
            }
            for (Good g : CRAFT_INPUTS) {
                if (output(t, g) == 0) m.local.remove(g);
            }
        } else if (!m.local.contains(Good.FOOD) || t.products.stream().filter(p -> classify(p) == Good.FOOD)
                .allMatch(p -> p.equals("minecraft:rabbit") || p.equals("minecraft:pufferfish"))) {
            int foodNeed = ceilDiv(pop, 5);
            int used = consume(left, Good.FOOD, foodNeed);
            foodNeed -= used;
            if (foodNeed > 0) m.need.put(Good.FOOD, m.need.get(Good.FOOD) + foodNeed);
        } else {
            int units = ceilDiv(pop, 5);
            int surplus = Math.max(2, ceilDiv(units, 3));
            if (hasProfession(t, PROF_FARMING)) surplus += Math.max(1, ceilDiv(pop, 20));
            m.supply.put(Good.FOOD, m.supply.get(Good.FOOD) + surplus);
        }
        left.put(Good.FOOD, 0);

        // 2. 专业工艺：本地自然禀赋/本季进口原料可用于加工；进口原料仅消费加工。
        //    铁匠主输入是 IRON，铜可降级替代，金绝不能替铁。
        EnumMap<Good, Integer> inputCount = new EnumMap<>(Good.class);
        if (t.professions != null) {
            for (String prof : t.professions) {
                Good in = inputFor(prof);
                if (in != null) inputCount.merge(in, 1, Integer::sum);
            }
        }
        EnumMap<Good, Integer> localCopperUse = new EnumMap<>(Good.class);
        int craftOutput = 0;
        for (Good g : PRODUCTION_INPUTS) {
            int count = inputCount.getOrDefault(g, 0);
            if (count == 0) continue;
            int needUnits = Math.max(1, ceilDiv(pop, 12));
            int full = craftFullOutput(pop);
            boolean localPrimary = m.local.contains(g);
            if (t.habitat != null && localPrimary) {
                int used = Math.min(needUnits, output(t, g));
                int missing = needUnits - used;
                int imported = consume(left, g, missing);
                if (missing > imported) m.need.merge(g, missing - imported, Integer::sum);
                craftOutput += count * full * (used + imported) / needUnits;
                continue;
            }
            if (localPrimary) {
                craftOutput += count * full; // 本地原料由本地工艺消耗，下面扣减可外销余量
                continue;
            }
            Good primarySource = left.get(g) > 0 ? g : null;
            if (primarySource != null) {
                int avail = left.get(primarySource);
                int used = Math.min(avail, needUnits);
                left.put(primarySource, avail - used);
                int remaining = needUnits - used;
                if (remaining > 0) m.need.merge(g, remaining, Integer::sum);
                int perProf = Math.max(1, (int) ((long) full * used / needUnits));
                craftOutput += count * perProf;
                continue;
            }
            if (g == Good.IRON) {
                boolean localCopper = m.local.contains(Good.COPPER);
                int copperAvail = localCopper ? Math.min(needUnits, output(t, Good.COPPER)) : left.get(Good.COPPER);
                if (copperAvail > 0) {
                    int used = Math.min(copperAvail, needUnits);
                    if (!localCopper) left.put(Good.COPPER, left.get(Good.COPPER) - used);
                    else localCopperUse.merge(Good.COPPER, count, Integer::sum);
                    int remaining = needUnits - used;
                    if (remaining > 0) m.need.merge(Good.IRON, remaining, Integer::sum);
                    int perProf = Math.max(1, (int) ((long) craftDowngradedOutput(pop) * used / needUnits));
                    craftOutput += count * perProf;
                    continue;
                }
            }
            // 无可用原料：降级维持并明确提出需求，不能拿金等其他金属冒充铁。
            m.need.merge(g, needUnits, Integer::sum);
            craftOutput += count * craftDowngradedOutput(pop);
            if (t.professions != null) {
                for (String prof : t.professions) {
                    if (prof != null && inputFor(prof) == g) m.idleCraftNames.add(prof);
                }
            }
        }

        // 3. 制成品：进口成品只抵消费需求；剩余可外销只能是本地工艺产出。
        int craftDemand = Math.max(1, ceilDiv(pop, 30));
        int localCraft = craftOutput;
        int importedCraft = left.get(Good.CRAFT);
        left.put(Good.CRAFT, 0);
        int remainingDemand = craftDemand;
        int usedLocal = Math.min(localCraft, remainingDemand);
        remainingDemand -= usedLocal;
        int usedImported = Math.min(importedCraft, remainingDemand);
        remainingDemand -= usedImported;
        if (remainingDemand > 0) m.need.merge(Good.CRAFT, remainingDemand, Integer::sum);
        int craftSurplus = localCraft - usedLocal;
        if (craftSurplus > 0) m.supply.merge(Good.CRAFT, craftSurplus, Integer::sum);

        // 4. 恢复所需材料（本地自然禀赋自给；进口只供消费）
        if (t.recovery < 100) {
            int base = Math.max(1, ceilDiv(100 - t.recovery, 40));
            for (Good g : new Good[]{Good.WOOD, Good.STONE}) {
                if (m.local.contains(g)) continue;
                int used = consume(left, g, base);
                int rem = base - used;
                if (rem > 0) m.need.put(g, m.need.get(g) + rem);
            }
        }

        // 5. 本地自然原料可外销余量（先扣本地工艺实际耗用），含细分铁金铜绿宝石。
        for (Good g : CRAFT_INPUTS) {
            if (!m.local.contains(g)) continue;
            int base = output(t, g);
            int use = 2 * inputCount.getOrDefault(g, 0);
            if (g == Good.COPPER) use += 2 * localCopperUse.getOrDefault(Good.COPPER, 0);
            if (t.habitat != null && (inputCount.containsKey(g) || localCopperUse.containsKey(g)))
                use = ceilDiv(pop, 12);
            int surplus = Math.max(0, base - use);
            if (surplus > 0) m.supply.merge(g, surplus, Integer::sum);
        }
        // 6. 进口多余部分只用于消费/加工：不得形成本地禀赋、农业畜牧或转售外销。
        // 7. 已确认的实物损失（冲突/回执）先从可售余量扣除；不裁人口
        for (Good g : Good.values()) {
            int lost = withdrawn.get(g);
            if (lost > 0) m.supply.put(g, Math.max(0, m.supply.get(g) - lost));
        }

        for (Good g : Good.values()) {
            m.supply.put(g, Math.max(0, m.supply.get(g)));
            m.need.put(g, Math.max(0, m.need.get(g)));
        }
        CopyGoods.copyInto(m.supply, m.remainingSupply);
        CopyGoods.copyInto(m.need, m.remainingNeed);
        CopyGoods.copyInto(m.supply, m.departPool);

        for (String prof : m.idleCraftNames) {
            out.events.add(new Event(EventType.CRAFT_IDLE, season, t.id, null, inputFor(prof), 0,
                    prof, "no_input"));
        }
        return m;
    }

    private static int craftFullOutput(int pop) {
        return Math.max(3, ceilDiv(pop, 10));
    }

    private static int craftDowngradedOutput(int pop) {
        return Math.max(2, ceilDiv(pop, 20));
    }

    private static int consume(EnumMap<Good, Integer> left, Good g, int want) {
        int avail = left.get(g);
        int used = Math.min(avail, Math.max(0, want));
        left.put(g, avail - used);
        return used;
    }

    // ------------------------------------------------------------------ 交易匹配

    private static final int VILLAGE_MARKET_LIMIT_PER_GOOD = 2;
    private static final int VILLAGE_MARKET_LIMIT_PER_TOWN = 4;

    private static final class PaymentPlan {
        final EnumMap<Good, Integer> goods;

        PaymentPlan(EnumMap<Good, Integer> goods) {
            this.goods = goods;
        }
    }

    /**
     * 村庄市场在供需匹配前仅缓解本季真实短缺：每处外镇每类至多补 2、每镇至多 4。
     * 补入货物只减少需求，不写入 products/supply/remainingSupply；支付从本镇可外销余量
     * 按价值扣除，并记录实际去向（受益镇）与支付事件。未知货物或无支付能力时不补。
     */
    private static void applyVillageMarkets(SeasonInput input, Map<UUID, Market> markets,
                                            long season, SeasonOutput out) {
        if (input == null || markets == null) return;
        TreeMap<UUID, TreeSet<String>> merged = new TreeMap<>();
        mergeMarketGoods(merged, input.villageMarkets);
        mergeMarketGoods(merged, input.villageMarketGoods);
        mergeMarketGoods(merged, input.marketOpportunities);
        if (merged.isEmpty()) return;
        for (Map.Entry<UUID, TreeSet<String>> entry : merged.entrySet()) {
            UUID townId = entry.getKey();
            Market m = townId == null ? null : markets.get(townId);
            if (m == null || !m.town.active) continue;
            int townLimit = Math.min(VILLAGE_MARKET_LIMIT_PER_TOWN,
                    input.villageLimits.getOrDefault(townId, VILLAGE_MARKET_LIMIT_PER_TOWN));
            for (String raw : entry.getValue()) {
                if (townLimit <= 0) break;
                Good supplied = classify(raw);
                if (supplied == null) continue;
                Good target = villageMarketTarget(m, supplied);
                if (target == null) continue;
                int needLeft = m.need.getOrDefault(target, 0);
                if (needLeft <= 0) continue;
                int cap = Math.min(Math.min(needLeft, VILLAGE_MARKET_LIMIT_PER_GOOD), townLimit);
                for (int units = cap; units > 0; units--) {
                    PaymentPlan plan = planVillagePayment(m, supplied, target, units);
                    if (plan == null) continue;
                    for (Map.Entry<Good, Integer> pay : plan.goods.entrySet()) {
                        Good good = pay.getKey();
                        int count = pay.getValue();
                        m.supply.put(good, Math.max(0, m.supply.getOrDefault(good, 0) - count));
                        m.remainingSupply.put(good, Math.max(0, m.remainingSupply.getOrDefault(good, 0) - count));
                        m.departPool.put(good, Math.max(0, m.departPool.getOrDefault(good, 0) - count));
                    }
                    m.need.put(target, Math.max(0, m.need.getOrDefault(target, 0) - units));
                    m.remainingNeed.put(target, Math.max(0, m.remainingNeed.getOrDefault(target, 0) - units));
                    m.town.lastImport.put(target, season);
                    townLimit -= units;
                    StringBuilder paid = new StringBuilder();
                    for (Map.Entry<Good, Integer> pay : plan.goods.entrySet()) {
                        if (!paid.isEmpty()) paid.append('+');
                        paid.append(pay.getKey().name().toLowerCase(Locale.ROOT)).append('x').append(pay.getValue());
                        out.events.add(new Event(EventType.GOODS_LOST, season, m.town.id, null, pay.getKey(),
                                pay.getValue(), "village_market_payment",
                                "relief=" + target.name().toLowerCase(Locale.ROOT) + "x" + units));
                    }
                    out.events.add(new Event(EventType.GOODS_GAINED, season, m.town.id, null, target, units,
                            "village_market", "paid=" + paid));
                    break;
                }
            }
        }
    }

    private static void mergeMarketGoods(TreeMap<UUID, TreeSet<String>> merged,
                                         Map<UUID, ? extends Collection<String>> source) {
        if (source == null) return;
        for (Map.Entry<UUID, ? extends Collection<String>> entry : source.entrySet()) {
            if (entry == null || entry.getKey() == null || entry.getValue() == null) continue;
            TreeSet<String> target = merged.computeIfAbsent(entry.getKey(), key -> new TreeSet<>());
            for (String good : entry.getValue()) {
                if (good == null) continue;
                String id = good.trim().toLowerCase(Locale.ROOT);
                if (!id.isEmpty()) target.add(id);
            }
        }
    }

    private static Good villageMarketTarget(Market m, Good supplied) {
        if (m.need.getOrDefault(supplied, 0) > 0) return supplied;
        for (Good need : Good.values()) {
            if (m.need.getOrDefault(need, 0) > 0 && acceptsSubstitute(need, supplied)) return need;
        }
        return null;
    }

    private static PaymentPlan planVillagePayment(Market m, Good supplied, Good target, int units) {
        long remainingValue = (long) units * value(target);
        if (remainingValue <= 0) return null;
        EnumMap<Good, Integer> plan = new EnumMap<>(Good.class);
        List<Good> options = new ArrayList<>(List.of(Good.values()));
        options.sort(Comparator.<Good>comparingInt(ForeignEconomy::value).thenComparingInt(Enum::ordinal));
        for (Good pay : options) {
            if (remainingValue <= 0) break;
            if (pay == target || pay == supplied) continue;
            int available = m.remainingSupply.getOrDefault(pay, 0);
            if (available <= 0) continue;
            int unitValue = value(pay);
            if (unitValue <= 0) continue;
            int wanted = (int) Math.min(available, (remainingValue + unitValue - 1) / unitValue);
            if (wanted <= 0) continue;
            plan.put(pay, wanted);
            remainingValue -= (long) wanted * unitValue;
        }
        return remainingValue > 0 ? null : new PaymentPlan(plan);
    }

    private static final class Deal {
        final UUID from;
        final UUID to;
        final Good goodFrom;
        final int qtyFrom;
        final Good goodTo;
        final int qtyTo;
        final int travel;

        Deal(UUID from, UUID to, Good goodFrom, int qtyFrom, Good goodTo, int qtyTo, int travel) {
            this.from = from;
            this.to = to;
            this.goodFrom = goodFrom;
            this.qtyFrom = qtyFrom;
            this.goodTo = goodTo;
            this.qtyTo = qtyTo;
            this.travel = travel;
        }
    }

    private static final class Cand {
        final int ai;
        final int bi;
        final Good supplyA;
        final Good needB;
        final Good supplyB;
        final Good needA;
        final int travel;
        final long score;
        final long jitter;
        final int trust;

        Cand(int ai, int bi, Good supplyA, Good needB, Good supplyB, Good needA,
             int travel, long score, long jitter, int trust) {
            this.ai = ai;
            this.bi = bi;
            this.supplyA = supplyA;
            this.needB = needB;
            this.supplyB = supplyB;
            this.needA = needA;
            this.travel = travel;
            this.score = score;
            this.jitter = jitter;
            this.trust = trust;
        }
    }

    /**
     * 生成候选并一次性按固定优先级接受；只依赖冻结快照与确定性排序，对输入遍历顺序不敏感。
     * 只按供需互补、信任与路程风险决定是否成交；没有硬距离阈值，允许不成交后尝试替代。
     */
    private static List<Deal> match(List<Market> ms, long seed, long season, SeasonOutput out) {
        // 配对基准固定为 UUID 升序，避免反转遍历时 a/b 角色互换导致 jitter 与并列排序漂移。
        ms.sort(Comparator.comparing((Market m) -> m.town.id,
                Comparator.nullsFirst(Comparator.naturalOrder())));
        List<Cand> candidates = new ArrayList<>();
        int n = ms.size();
        long seasonMix = mix64(season) ^ mix64(DOM_MATCH) ^ mix64(seed);
        for (int i = 0; i < n; i++) {
            Market a = ms.get(i);
            for (int j = i + 1; j < n; j++) {
                Market b = ms.get(j);
                if (!Objects.equals(a.town.dimension, b.town.dimension)) {
                    if (hasAny(a.remainingSupply) && hasAny(b.remainingNeed)
                            || hasAny(b.remainingSupply) && hasAny(a.remainingNeed)) {
                        out.recordNoDeal(NoDealReason.DIFFERENT_DIMENSION, 1);
                    }
                    continue;
                }
                long d2 = dist2(a.town, b.town);
                int travel = travelSeasons(d2); // 距离只影响在途时长与风险，不设可达阈值
                int trust = trustBetween(a.town, b.town);
                boolean anyPairCandidate = false;
                for (Good needB : Good.values()) {
                    if (b.remainingNeed.getOrDefault(needB, 0) <= 0) continue;
                    for (Good supplyA : Good.values()) {
                        if (a.remainingSupply.getOrDefault(supplyA, 0) <= 0) continue;
                        if (!acceptsSubstitute(needB, supplyA)) continue;
                        for (Good needA : Good.values()) {
                            if (a.remainingNeed.getOrDefault(needA, 0) <= 0) continue;
                            for (Good supplyB : Good.values()) {
                                if (b.remainingSupply.getOrDefault(supplyB, 0) <= 0) continue;
                                if (supplyA == supplyB) continue;
                                if (!acceptsSubstitute(needA, supplyB)) continue;
                                int[] q = quantities(
                                        Math.min(a.remainingSupply.get(supplyA), b.remainingNeed.get(needB)),
                                        Math.min(b.remainingSupply.get(supplyB), a.remainingNeed.get(needA)),
                                        value(supplyA), value(supplyB));
                                if (q == null) continue;
                                anyPairCandidate = true;
                                long benefit = (long) q[0] * value(supplyA) + (long) q[1] * value(supplyB);
                                if (supplyA != needB || supplyB != needA) benefit = Math.max(1L, benefit * 3L / 4L);
                                long score = benefit * (160L + Math.max(-100, trust)) / (20L + travel * 10L);
                                long jitter = mix64(seasonMix ^ uuidMix(a.town.id)
                                        ^ uuidMix(b.town.id)
                                        ^ ((long) supplyA.ordinal() * 31L + needB.ordinal() * 7L
                                        + supplyB.ordinal() * 131L + needA.ordinal() * 17L));
                                candidates.add(new Cand(i, j, supplyA, needB, supplyB, needA,
                                        travel, score, jitter, trust));
                            }
                        }
                    }
                }
                if (!anyPairCandidate && (hasAny(a.remainingNeed) || hasAny(b.remainingNeed))) {
                    out.recordNoDeal(NoDealReason.NO_COMPLEMENTARITY, 1);
                }
            }
        }
        candidates.sort(Comparator.<Cand>comparingLong(c -> -c.score)
                .thenComparingLong(c -> c.jitter)
                .thenComparingInt(c -> c.ai)
                .thenComparingInt(c -> c.bi)
                .thenComparingInt(c -> c.supplyA.ordinal())
                .thenComparingInt(c -> c.needB.ordinal())
                .thenComparingInt(c -> c.supplyB.ordinal())
                .thenComparingInt(c -> c.needA.ordinal()));
        List<Deal> deals = new ArrayList<>();
        for (Cand c : candidates) {
            Market a = ms.get(c.ai);
            Market b = ms.get(c.bi);
            int maxA = Math.min(a.remainingSupply.getOrDefault(c.supplyA, 0),
                    b.remainingNeed.getOrDefault(c.needB, 0));
            int maxB = Math.min(b.remainingSupply.getOrDefault(c.supplyB, 0),
                    a.remainingNeed.getOrDefault(c.needA, 0));
            int[] q = quantities(maxA, maxB, value(c.supplyA), value(c.supplyB));
            if (q == null) {
                out.recordNoDeal(NoDealReason.INSUFFICIENT_SUPPLY, 1);
                continue;
            }
            // 确定性接受判定：低信任或长路程风险可拒绝本候选，允许后续替代候选成交。
            double accept = acceptance(c.trust, c.travel);
            long rollSeed = seedFor(seed, DOM_MATCH, season, a.town.id,
                    uuidMix(b.town.id) ^ mix64(((long) c.supplyA.ordinal() << 24)
                            ^ ((long) c.needB.ordinal() << 16) ^ ((long) c.supplyB.ordinal() << 8)
                            ^ c.needA.ordinal()));
            double roll = new Rng(rollSeed).nextDouble();
            if (roll >= accept) {
                out.recordNoDeal(c.trust < 0 ? NoDealReason.LOW_TRUST : NoDealReason.TRAVEL_RISK, 1);
                continue;
            }
            a.remainingSupply.put(c.supplyA, a.remainingSupply.get(c.supplyA) - q[0]);
            b.remainingNeed.put(c.needB, b.remainingNeed.get(c.needB) - q[0]);
            b.remainingSupply.put(c.supplyB, b.remainingSupply.get(c.supplyB) - q[1]);
            a.remainingNeed.put(c.needA, a.remainingNeed.get(c.needA) - q[1]);
            deals.add(new Deal(a.town.id, b.town.id, c.supplyA, q[0], c.supplyB, q[1], c.travel));
        }
        // 按剩余供需统计没有对手方的未成交原因（不设硬距离上限）。
        for (Market m : ms) {
            for (Good need : Good.values()) {
                if (m.remainingNeed.getOrDefault(need, 0) <= 0) continue;
                boolean supplier = false;
                for (Market other : ms) {
                    if (other == m || !Objects.equals(other.town.dimension, m.town.dimension)) continue;
                    for (Good supplied : Good.values()) {
                        if (other.remainingSupply.getOrDefault(supplied, 0) > 0
                                && acceptsSubstitute(need, supplied)) {
                            supplier = true;
                            break;
                        }
                    }
                    if (supplier) break;
                }
                if (!supplier) out.recordNoDeal(NoDealReason.NO_SUPPLIER, 1);
            }
            for (Good supply : Good.values()) {
                if (m.remainingSupply.getOrDefault(supply, 0) <= 0) continue;
                boolean buyer = false;
                for (Market other : ms) {
                    if (other == m || !Objects.equals(other.town.dimension, m.town.dimension)) continue;
                    for (Good need : Good.values()) {
                        if (other.remainingNeed.getOrDefault(need, 0) > 0
                                && acceptsSubstitute(need, supply)) {
                            buyer = true;
                            break;
                        }
                    }
                    if (buyer) break;
                }
                if (!buyer) out.recordNoDeal(NoDealReason.NO_BUYER, 1);
            }
        }
        return deals;
    }

    private static boolean hasAny(EnumMap<Good, Integer> goods) {
        for (Good g : Good.values()) if (goods.getOrDefault(g, 0) > 0) return true;
        return false;
    }

    private static int trustBetween(TownState a, TownState b) {
        int ab = a.trust == null ? 0 : a.trust.getOrDefault(b.id, 0);
        int ba = b.trust == null ? 0 : b.trust.getOrDefault(a.id, 0);
        return Math.max(-100, Math.min(100, (ab + ba) / 2));
    }

    /** 信任越高越愿成交；路程只作为平滑风险衰减，不产生硬的不可达阈值。 */
    private static double acceptance(int trust, int travel) {
        if (trust <= -50) return 0.0;
        double base = 0.80 + Math.max(-100, Math.min(100, trust)) * 0.008;
        double risk = 1.0 / (1.0 + 0.20 * Math.max(0, travel - 1));
        return Math.max(0.02, Math.min(0.98, base * risk));
    }

    /** 以物易物数量：两边价值尽量接近，允许一个单位的取整误差，避免小宗交易死锁。 */
    private static int[] quantities(int maxQA, int maxQB, int vA, int vB) {
        if (maxQA <= 0 || maxQB <= 0 || vA <= 0 || vB <= 0) return null;
        long wantA = ((long) maxQB * vB + vA - 1) / vA; // ceil
        int qa = (int) Math.min(maxQA, Math.max(1L, wantA));
        long wantB = ((long) qa * vA + vB - 1) / vB;
        int qb = (int) Math.min(maxQB, Math.max(1L, wantB));
        if (qa < 1 || qb < 1) return null;
        return new int[]{qa, qb};
    }

    private static boolean dispatchLeg(WorldState state, Map<UUID, Market> markets,
                                       UUID fromId, UUID toId, Good good, int promised, int travel,
                                       long season, SeasonOutput out, List<Shipment> dispatchedNow) {
        if (good == null || promised <= 0) return false;
        Market from = markets.get(fromId);
        Market to = markets.get(toId);
        if (from == null || to == null || !from.town.active || !to.town.active) return false;
        int pool = Math.max(0, from.departPool.get(good));
        int shipped = Math.min(promised, pool);
        if (shipped > 0) from.departPool.put(good, pool - shipped);
        if (shipped <= 0) {
            out.recordNoDeal(NoDealReason.DISPATCH_FAILED, 1);
            out.events.add(new Event(EventType.SHIPMENT_FAILED, season, fromId, toId, good, 0,
                    "", "promised=" + promised));
            return false;
        }
        Shipment s = new Shipment();
        s.id = state.nextShipmentId++;
        s.origin = fromId;
        s.destination = toId;
        s.good = good;
        s.promised = promised;
        s.shipped = shipped;
        s.remaining = shipped;
        s.lost = 0;
        s.departSeason = season;
        s.arriveSeason = season + Math.max(1, travel);
        s.returnSeason = s.arriveSeason + Math.max(1, travel);
        s.arrived = false;
        state.shipments.add(s);
        dispatchedNow.add(s);
        out.events.add(new Event(EventType.SHIPMENT_DEPARTED, season, fromId, toId, good, shipped,
                "shipment=" + s.id, "arrive=" + s.arriveSeason + ";promised=" + promised));
        if (shipped < promised) {
            out.recordNoDeal(NoDealReason.INSUFFICIENT_SUPPLY, 1);
            out.events.add(new Event(EventType.SHIPMENT_PARTIAL, season, fromId, toId, good, shipped,
                    "shipment=" + s.id, "promised=" + promised));
        }
        return true;
    }

    private static boolean transferredThisSeason(UUID from, UUID to, Good good, List<Shipment> shipped) {
        for (Shipment s : shipped) {
            if (s.shipped > 0 && s.good == good && from.equals(s.origin) && to.equals(s.destination)) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ 可选外镇间冲突（前史）

    // 只有此前实际发生过劫掠且争端未解决，才存在下一季的报复选择。
    private static void disputes(WorldState state, SeasonInput input, SeasonOutput out) {
        var pending = new TreeMap<UUID, UUID>();
        for (var a : townsByUuid(state.towns)) {
            if (a.active && a.grievance != null) pending.put(a.id, a.grievance);
            a.grievance = null;
        }
        var engaged = new HashSet<UUID>();
        for (var entry : pending.entrySet()) {
            var a = state.towns.get(entry.getKey());
            if (!a.active) continue;
            var b = state.towns.get(entry.getValue());
            if (b == null || !b.active || !a.dimension.equals(b.dimension)) continue;
            if (engaged.contains(a.id) || engaged.contains(b.id)) {
                a.grievance = b.id;
                continue;
            }
            int opinion = a.trust.getOrDefault(b.id, 0);
            var draw = new Rng(seedFor(input.seed, DOM_INTERNAL, input.season, a.id, uuidMix(b.id)));
            int reserve = Math.max(0, a.population - a.protectedResidents);
            int defenders = Math.max(0, b.population - b.protectedResidents);
            int force = reserve / 3;
            if (opinion >= 0 || force == 0 || defenders == 0 || a.recovery < 35
                    || draw.nextInt(100) >= Math.min(90, -opinion + (a.professions.contains("warrior") ? 25 : 0))) {
                out.events.add(new Event(EventType.TRUCE, input.season, a.id, b.id, null, 5, "withdraw", ""));
                continue;
            }
            // 动员只涉及普通人口。重要人物仍由档案持有，出访者不参加后台作战。
            int lossA = Math.min(force, 1 + draw.nextInt(Math.max(1, defenders / 5)));
            int lossB = Math.min(defenders, 1 + draw.nextInt(force));
            engaged.add(a.id);
            engaged.add(b.id);
            a.population -= lossA;
            b.population -= lossB;
            dropRecovery(a, a.id, b.id, shock(lossA, reserve, 10, 35), "reprisal", input.season, out);
            dropRecovery(b, b.id, a.id, shock(lossB, defenders, 15, 65), "reprisal", input.season, out);
            out.events.add(new Event(EventType.CONFLICT, input.season, a.id, b.id, null, lossA, "reprisal", ""));
            out.events.add(new Event(EventType.CONFLICT, input.season, b.id, a.id, null, lossB, "defence", ""));
            if (lossB == defenders && b.recovery < 35 && (b.population <= 1 || lossB > b.population * 2)) {
                // 只有普通人口损失殆尽且组织瓦解才撤离，具名幸存者由所属区域逐一安置。
                collapse(b, input.season, "dispersed", a.id, out);
            } else {
                b.grievance = a.id;
            }
        }
    }

    private static void internalConflicts(List<Market> active, WorldState state, long seed, long season,
                                          int oneIn, List<Shipment> dispatchedNow, SeasonOutput out) {
        int n = active.size();
        for (int i = 0; i < n; i++) {
            Market a = active.get(i);
            if (!a.town.active) continue;
            for (int j = i + 1; j < n; j++) {
                Market b = active.get(j);
                if (!b.town.active) continue;
                if (!Objects.equals(a.town.dimension, b.town.dimension)) continue;
                if (dist2(a.town, b.town) > (long) FAR * FAR) continue;
                Rng roll = new Rng(seedFor(seed, DOM_INTERNAL, season, a.town.id, uuidMix(b.town.id)));
                if (a.town.trust.getOrDefault(b.town.id, 0) > 0 || roll.nextInt(oneIn) != 0) continue;
                Good aToB = raidGood(a.town, a, b.town, b, dispatchedNow);
                Good bToA = raidGood(b.town, b, a.town, a, dispatchedNow);
                if (aToB == null && bToA == null) continue;
                boolean aAttacks = aToB != null && (bToA == null || roll.nextBoolean());
                Market attacker = aAttacks ? a : b;
                Market defender = aAttacks ? b : a;
                Good good = aAttacks ? aToB : bToA;
                conductRaid(attacker, defender, good, roll, season, out);
            }
        }
    }

    private static Good raidGood(TownState attacker, Market am, TownState defender, Market dm,
                                 List<Shipment> dispatchedNow) {
        if (attacker.population < 12 || attacker.recovery < 60) return null;
        if (defender.population < 2 || !defender.active) return null;
        Good best = null;
        int bestScore = 0;
        for (Good g : Good.values()) {
            if (am.need.get(g) <= 0) continue;
            int spare = dm.departPool.get(g);
            if (spare < 3) continue;
            if (transferredThisSeason(defender.id, attacker.id, g, dispatchedNow)) continue; // 已在上商路，不抢
            int score = Math.min(am.need.get(g), spare);
            if (score > bestScore) {
                bestScore = score;
                best = g;
            }
        }
        return best;
    }

    private static void conductRaid(Market am, Market dm, Good good, Rng rng, long season, SeasonOutput out) {
        TownState atk = am.town;
        TownState def = dm.town;
        int spare = dm.departPool.get(good);
        int want = Math.max(1, 2 + atk.population / 25);
        int stolen = Math.min(spare, want);
        dm.departPool.put(good, spare - stolen);
        am.need.put(good, Math.max(0, am.need.get(good) - stolen));
        atk.lastImport.put(good, season);
        def.grievance = atk.id;
        out.events.add(new Event(EventType.RAID, season, atk.id, def.id, good, stolen,
                "internal", "need"));
        int beforeA = atk.population;
        int beforeD = def.population;
        int lossA = Math.min(Math.max(0, beforeA - Math.max(1, atk.protectedResidents)),
                Math.max(1, (int) Math.ceil(beforeA * (0.015 + 0.02 * rng.nextDouble()))));
        int lossD = Math.min(Math.max(0, beforeD - Math.max(1, def.protectedResidents)),
                Math.max(1, (int) Math.ceil(beforeD * (0.02 + 0.03 * rng.nextDouble()))));
        atk.population = beforeA - lossA;
        def.population = beforeD - lossD;
        if (lossA > 0) {
            out.events.add(new Event(EventType.CONFLICT, season, atk.id, def.id, null,
                    lossA, "internal_raid_attacker", ""));
            dropRecovery(atk, atk.id, def.id, Math.min(30, 8 + (int) Math.round(30.0 * lossA / beforeA)),
                    "internal_raid", season, out);
        }
        if (lossD > 0) {
            out.events.add(new Event(EventType.CONFLICT, season, def.id, atk.id, null,
                    lossD, "internal_raid_defender", ""));
            dropRecovery(def, def.id, atk.id, Math.min(55, 12 + (int) Math.round(50.0 * lossD / beforeD)),
                    "internal_raid", season, out);
        }
    }

    // ------------------------------------------------------------------ 独立外来新生

    private static void maybeFoundExternal(WorldState state, SeasonInput input, long season,
                                           long seed, SeasonOutput out) {
        int oneIn = input.foundingChanceOneIn;
        if (oneIn <= 0) return;
        if (state.lastFoundingSeason >= 0 && season - state.lastFoundingSeason < input.foundingCooldown) return;
        int activeCount = 0;
        for (TownState t : townsByUuid(state.towns)) if (t.active) activeCount++;
        if (activeCount >= input.maxActiveTowns) return;
        if (state.towns.size() >= input.maxTowns) return;
        Rng rng = new Rng(seedFor(seed, DOM_FOUND, season, null, 0L));
        if (rng.nextInt(oneIn) != 0) return;

        List<TownState> active = new ArrayList<>();
        for (TownState t : townsByUuid(state.towns)) if (t.active) active.add(t);

        List<SiteCandidate> pool = new ArrayList<>();
        for (SiteCandidate s : input.sites) {
            if (s != null) pool.add(s);
        }
        if (pool.isEmpty()) {
            if (active.isEmpty()) return;
            int bases = 0;
            for (TownState base : active) {
                if (bases >= 3) break;
                for (int k = 0; k < 2; k++) {
                    double angle = rng.nextDouble() * Math.PI * 2.0;
                    int radius = 700 + rng.nextInt(1700);
                    int sx = base.x + (int) Math.round(Math.cos(angle) * radius);
                    int sz = base.z + (int) Math.round(Math.sin(angle) * radius);
                    pool.add(new SiteCandidate(base.dimension, sx, sz, new ArrayList<>(base.products)));
                }
                bases++;
            }
        }
        if (pool.isEmpty()) return;

        // 选址评分：物产多样性、对邻近镇短缺的互补、聚落拥挤与危险；按稳定键打破平局
        SiteCandidate chosen = null;
        long chosenScore = Long.MIN_VALUE;
        EnumSet<Good> chosenKinds = null;
        for (SiteCandidate site : pool) {
            if (site.dimension().isEmpty()) continue;
            int nearby = 0;
            boolean tooClose = false;
            long siteScore = 0;
            EnumSet<Good> kinds = EnumSet.noneOf(Good.class);
            Set<String> distinct = new HashSet<>();
            for (String p : site.products()) {
                if (p == null || p.isEmpty()) continue;
                distinct.add(p.trim().toLowerCase(Locale.ROOT));
                Good g = classify(p);
                if (g != null) kinds.add(g);
            }
            siteScore += kinds.size() * 2L + Math.min(6, distinct.size());
            for (TownState t : active) {
                if (!Objects.equals(t.dimension, site.dimension())) continue;
                long d2 = dist2(t.x, t.z, site.x(), site.z());
                if (d2 <= 300L * 300L) {
                    tooClose = true;
                    break;
                }
                if (d2 <= (long) FAR * FAR) {
                    nearby++;
                    for (Good g : kinds) {
                        if (t.shortage.getOrDefault(g, 0) > 0) siteScore += 2L;
                    }
                    if (t.recovery < 50) siteScore -= 2L;
                }
            }
            if (tooClose) continue;
            if (!active.isEmpty() && (nearby < 1 || nearby > 6)) continue;
            if (siteScore < 1L) continue;
            if (chosen == null || siteScore > chosenScore
                    || (siteScore == chosenScore && siteBefore(site, chosen))) {
                chosen = site;
                chosenScore = siteScore;
                chosenKinds = kinds;
            }
        }
        if (chosen == null || chosenKinds == null) return;

        UUID id;
        int salt = 0;
        do {
            long hi = mix64(seed ^ DOM_TOWN_ID ^ mix64(season) ^ mix64(((long) chosen.x() << 32) ^ (chosen.z() & 0xffffffffL)) ^ mix64(salt * 2L));
            long lo = mix64(hi ^ mix64(salt * 2L + 1L) ^ DOM_TOWN_ID);
            id = new UUID(hi, lo);
            salt++;
        } while ((id.getMostSignificantBits() == 0L && id.getLeastSignificantBits() == 0L)
                || state.towns.containsKey(id));

        int pop = 8 + rng.nextInt(8);
        List<String> profs = new ArrayList<>();
        if (chosenKinds.contains(Good.IRON) || chosenKinds.contains(Good.COPPER)) profs.add(PROF_SMITHING);
        if (chosenKinds.contains(Good.WOOD)) profs.add(PROF_CARPENTRY);
        if (chosenKinds.contains(Good.STONE)) profs.add(PROF_MASONRY);
        if (chosenKinds.contains(Good.FOOD)) profs.add(PROF_FARMING);
        List<String> starting = new ArrayList<>();
        if (!profs.isEmpty() && rng.nextInt(100) < 60) starting.add(profs.get(rng.nextInt(profs.size())));
        if (rng.nextInt(100) < 12) starting.add(PROF_SCHOLAR);

        addTown(state, id, chosen.dimension(), chosen.x(), chosen.z(), chosen.products(),
                starting, pop, season, true);
        state.lastFoundingSeason = season;
        out.events.add(new Event(EventType.EXTERNAL_TOWN_FOUNDED, season, id, null, null, pop,
                "external", "independent;score=" + chosenScore + ";x=" + chosen.x() + ";z=" + chosen.z()));
    }

    private static boolean siteBefore(SiteCandidate a, SiteCandidate b) {
        int c = a.dimension().compareTo(b.dimension());
        if (c != 0) return c < 0;
        c = Integer.compare(a.x(), b.x());
        if (c != 0) return c < 0;
        c = Integer.compare(a.z(), b.z());
        if (c != 0) return c < 0;
        String pa = String.join(",", a.products());
        String pb = String.join(",", b.products());
        return pa.compareTo(pb) < 0;
    }

    // ------------------------------------------------------------------ 输出快照与归一

    private static void fillReports(WorldState state, SeasonOutput out, Map<UUID, Market> markets) {
        out.towns.clear();
        out.shipments.clear();
        int active = 0;
        int collapsed = 0;
        int totalPop = 0;
        for (TownState t : townsByUuid(state.towns)) {
            if (t.active) {
                active++;
                totalPop += t.population;
            } else {
                collapsed++;
            }
            Market m = markets == null || t.id == null ? null : markets.get(t.id);
            EnumMap<Good, Integer> supply = newGoods();
            EnumMap<Good, Integer> need = newGoods();
            EnumMap<Good, Integer> remainingSupply = newGoods();
            EnumMap<Good, Integer> remainingNeed = newGoods();
            if (m != null && t.active) {
                CopyGoods.copyInto(m.supply, supply);
                CopyGoods.copyInto(m.need, need);
                CopyGoods.copyInto(m.departPool, remainingSupply);
                CopyGoods.copyInto(m.remainingNeed, remainingNeed);
            }
            EnumMap<Good, Integer> shortage = newGoods();
            for (Good g : Good.values()) shortage.put(g, Math.max(0, t.shortage.getOrDefault(g, 0)));
            out.towns.add(new TownReport(t.id, t.active, t.externalOrigin, t.foundedSeason,
                    t.population, t.peakPopulation, t.capacityK, t.recovery,
                    supply, need, shortage, new ArrayList<>(t.professions),
                    remainingSupply, remainingNeed));
            if (t.id != null) {
                out.remainingSupply.put(t.id, newGoodsCopy(remainingSupply));
                out.remainingNeed.put(t.id, newGoodsCopy(remainingNeed));
            }
        }
        for (Shipment s : state.shipments) out.shipments.add(s.copy());
        out.shipments.sort(Comparator.comparingLong(s -> s.id));
        out.activeTowns = active;
        out.collapsedTowns = collapsed;
        out.totalPopulation = totalPop;
    }

    /**
     * 只保留最新已完成季的余量、需求与返乡流入快照，避免前史/长期存档按季无限累积。
     * 旧档的多季快照由加载归一裁剪；历史事实与推演季号不经此处截短。
     */
    private static void recordSeason(WorldState state, SeasonOutput out, long season) {
        for (TownState t : townsByUuid(state.towns)) {
            if (t == null || t.id == null) continue;
            if (t.remainingSupply == null) t.remainingSupply = new TreeMap<>();
            if (t.remainingNeed == null) t.remainingNeed = new TreeMap<>();
            if (t.returnedInflow == null) t.returnedInflow = new TreeMap<>();
            t.remainingSupply.clear();
            t.remainingNeed.clear();
            t.returnedInflow.clear();
            t.remainingSupply.put(season, newGoodsCopy(out.remainingSupply.get(t.id)));
            t.remainingNeed.put(season, newGoodsCopy(out.remainingNeed.get(t.id)));
            EnumMap<Good, Integer> inflow = out.returnedInflow.get(t.id);
            if (inflow != null) t.returnedInflow.put(season, newGoodsCopy(inflow));
        }
    }

    private static Map<Good, Integer> seasonGoods(TreeMap<Long, EnumMap<Good, Integer>> history, long season) {
        if (history == null) return immutableGoods(null);
        EnumMap<Good, Integer> goods = history.get(season);
        return immutableGoods(goods);
    }

    private static void normalizeTown(TownState t) {
        if (t.dimension == null) t.dimension = "";
        if (t.collapseReason == null) t.collapseReason = "";
        if (t.remainingSupply == null) t.remainingSupply = new TreeMap<>();
        if (t.remainingNeed == null) t.remainingNeed = new TreeMap<>();
        if (t.returnedInflow == null) t.returnedInflow = new TreeMap<>();
        if (t.products != null) t.products.removeIf(p -> p == null || p.isEmpty());
        if (t.professions != null) {
            TreeSet<String> normalized = new TreeSet<>();
            for (String p : t.professions) {
                String n = normalizeProfession(p);
                if (!n.isEmpty()) normalized.add(n);
            }
            t.professions.clear();
            t.professions.addAll(normalized);
        }
        if (t.learnedProfessions == null) t.learnedProfessions = new TreeSet<>();
        TreeSet<String> learnedNormalized = new TreeSet<>();
        for (String p : t.learnedProfessions) {
            String n = normalizeProfession(p);
            if (!n.isEmpty()) learnedNormalized.add(n);
        }
        t.learnedProfessions.clear();
        t.learnedProfessions.addAll(learnedNormalized);
        // 保留旧档已学职业：旧档 learnedProfessions 即使名册缺项也继续生效，不被清洗丢弃。
        if (t.professions != null) t.professions.addAll(learnedNormalized);
        t.recovery = Math.max(0, Math.min(100, t.recovery));
        if (t.population < 0) t.population = 0;
        if (t.peakPopulation < t.population) t.peakPopulation = t.population;
        if (t.shortage != null) {
            t.shortage.entrySet().removeIf(e -> e.getValue() == null || e.getValue() <= 0);
        }
    }

    // ------------------------------------------------------------------ 基础工具

    /** 显式按城镇 UUID 升序返回引用列表，不依赖 Map.values() 的遍历顺序，也不复制城镇对象。 */
    private static List<TownState> townsByUuid(Map<UUID, TownState> towns) {
        List<TownState> ordered = new ArrayList<>(towns.values());
        ordered.sort(Comparator.comparing((TownState t) -> t.id,
                Comparator.nullsFirst(Comparator.naturalOrder())));
        return ordered;
    }

    private static EnumMap<Good, Integer> newGoods() {
        EnumMap<Good, Integer> m = new EnumMap<>(Good.class);
        for (Good g : Good.values()) m.put(g, 0);
        return m;
    }

    private static EnumMap<Good, Integer> newGoodsCopy(EnumMap<Good, Integer> src) {
        EnumMap<Good, Integer> m = newGoods();
        CopyGoods.copyInto(src, m);
        return m;
    }

    private static final class CopyGoods {
        static void copyInto(EnumMap<Good, Integer> from, EnumMap<Good, Integer> to) {
            for (Good g : Good.values()) {
                int v = from == null ? 0 : from.getOrDefault(g, 0);
                to.put(g, Math.max(0, v));
            }
        }
    }

    private static int ceilDiv(int a, int b) {
        if (a <= 0) return 0;
        return (int) (((long) a + b - 1L) / b);
    }

    private static long dist2(TownState a, TownState b) {
        return dist2(a.x, a.z, b.x, b.z);
    }

    private static long dist2(int ax, int az, int bx, int bz) {
        long dx = (long) ax - bx;
        long dz = (long) az - bz;
        return dx * dx + dz * dz;
    }

    /** 距离只体现为在途时长与候选排序成本，不设可达上限。 */
    private static int travelSeasons(long distSquared) {
        double dist = Math.sqrt((double) Math.max(0L, distSquared));
        return Math.max(1, (int) Math.ceil(dist / 3000.0));
    }

    private static boolean hasLocalKind(TownState t, Good kind) {
        if (t.products == null) return false;
        for (String p : t.products) if (classify(p) == kind) return true;
        return false;
    }

    private static Map<Good, Integer> cleanGoods(Map<Good, Integer> src) {
        if (src == null || src.isEmpty()) return Map.of();
        EnumMap<Good, Integer> copy = new EnumMap<>(Good.class);
        for (Map.Entry<Good, Integer> e : src.entrySet()) {
            if (e.getKey() != null && e.getValue() != null && e.getValue() > 0) copy.put(e.getKey(), e.getValue());
        }
        return Collections.unmodifiableMap(copy);
    }

    private static Map<Good, Integer> immutableGoods(Map<Good, Integer> src) {
        if (src == null) return Map.of();
        EnumMap<Good, Integer> copy = new EnumMap<>(Good.class);
        for (Good g : Good.values()) copy.put(g, Math.max(0, src.getOrDefault(g, 0)));
        return Collections.unmodifiableMap(copy);
    }

    // ---- 确定性随机：SplitMix64 + 领域/季号/UUID 派生，不依赖 JDK Random 序列

    private static final class Rng {
        private long state;

        Rng(long seed) {
            this.state = seed;
        }

        long nextLong() {
            state += 0x9E3779B97F4A7C15L;
            long z = state;
            z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
            z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
            return z ^ (z >>> 31);
        }

        int nextInt(int bound) {
            if (bound <= 0) throw new IllegalArgumentException("bound must be positive");
            return (int) ((nextLong() >>> 1) % bound);
        }

        double nextDouble() {
            return (nextLong() >>> 11) * 0x1.0p-53;
        }

        boolean nextBoolean() {
            return (nextLong() & 1L) != 0L;
        }
    }

    private static long mix64(long z) {
        z += 0x9E3779B97F4A7C15L;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private static long uuidMix(UUID id) {
        if (id == null) return 0L;
        return mix64(id.getMostSignificantBits() ^ mix64(id.getLeastSignificantBits()));
    }

    private static long seedFor(long seed, long domain, long season, UUID a, long extra) {
        long h = mix64(seed ^ domain);
        h = mix64(h ^ season);
        h = mix64(h ^ uuidMix(a));
        return mix64(h ^ extra);
    }

    private static long domain(String text) {
        long h = 0xcbf29ce484222325L;
        for (int i = 0; i < text.length(); i++) {
            h ^= text.charAt(i);
            h *= 0x100000001b3L;
        }
        return mix64(h);
    }

    private static long hashString(String text) {
        long h = 0xcbf29ce484222325L;
        if (text != null) {
            for (int i = 0; i < text.length(); i++) {
                h ^= text.charAt(i);
                h *= 0x100000001b3L;
            }
        }
        return h;
    }
}
