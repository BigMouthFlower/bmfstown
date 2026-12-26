package com.bmf.bmfstown.town;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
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
    /** 物产与制成品类别；顺序固定，参与确定性排序。 */
    public enum Good { FOOD, WOOD, STONE, METAL, CRAFT }

    /** 专业标识统一归一到以下能力标签；未知专业保留原名但不驱动工艺。 */
    public static final String PROF_SMITHING = "smithing";
    public static final String PROF_CARPENTRY = "carpentry";
    public static final String PROF_MASONRY = "masonry";
    public static final String PROF_FARMING = "farming";
    public static final String PROF_SCHOLAR = "scholar";
    public static final String PROF_HEALING = "healing";

    public enum ReceiptKind {
        POPULATION_IN, POPULATION_OUT, GOODS_GAINED, GOODS_LOST,
        PROFESSION_GAINED, PROFESSION_LOST, ABANDONED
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
    }

    /** 可持久化城镇记录。字段可直接映射 NBT；存活状态、库存短缺仅保留短小派生量。 */
    public static final class TownState {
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
        /** 经济层 tryLearn 学到的能力标签；独立于名册重建保存，稳定有序，旧档缺字段时为空集。 */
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

    /** 输出用城镇只读快照。 */
    public record TownReport(UUID id, boolean active, boolean externalOrigin, long foundedSeason,
                             int population, int peakPopulation, int capacityK, int recovery,
                             Map<Good, Integer> supply, Map<Good, Integer> need,
                             Map<Good, Integer> shortage, List<String> professions) {
        public TownReport {
            supply = immutableGoods(supply);
            need = immutableGoods(need);
            shortage = immutableGoods(shortage);
            professions = professions == null ? List.of() : List.copyOf(professions);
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

        SeasonOutput(long season) {
            this.season = season;
        }
    }

    // ------------------------------------------------------------------ 领域常量与工具

    private static final int FAR = 12000;
    private static final long DOM_RETAIN = domain("retain");
    private static final long DOM_MATCH = domain("match");
    private static final long DOM_LEARN = domain("learn");
    private static final long DOM_INTERNAL = domain("internal");
    private static final long DOM_FOUND = domain("founding");
    private static final long DOM_SITE = domain("site");
    private static final long DOM_TOWN_ID = domain("town_id");

    private static final Set<String> FOOD = Set.of(
            "cow", "sheep", "pig", "chicken", "rabbit",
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
    private static final Set<String> METAL = Set.of(
            "raw_iron", "raw_copper", "raw_gold", "coal", "quartz", "glowstone_dust",
            "redstone", "lapis_lazuli", "diamond", "emerald", "amethyst_shard",
            "netherite_scrap", "iron_ingot", "copper_ingot", "gold_ingot",
            "iron_nugget", "copper_nugget", "gold_nugget", "flint", "charcoal");

    private static final Good[] CRAFT_INPUTS = {Good.WOOD, Good.STONE, Good.METAL};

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
        if (id.endsWith("_log") || id.endsWith("_stem") || id.equals("bamboo") || id.equals("cactus")) {
            return Good.WOOD;
        }
        if (STONE.contains(id)) return Good.STONE;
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
            case FOOD, WOOD, STONE -> 1;
            case METAL -> 2;
            case CRAFT -> 3;
        };
    }

    private static Good inputFor(String profession) {
        String p = normalizeProfession(profession);
        if (p.equals(PROF_SMITHING)) return Good.METAL;
        if (p.equals(PROF_CARPENTRY)) return Good.WOOD;
        if (p.equals(PROF_MASONRY)) return Good.STONE;
        return null;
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
        for (TownState t : state.towns.values()) {
            normalizeTown(t);
            if (t.active && t.population <= 0) {
                collapse(t, season, "empty", null, out);
            }
        }

        // 本季工作账
        Map<UUID, EnumMap<Good, Integer>> inflow = new HashMap<>();
        Map<UUID, EnumMap<Good, Integer>> withdrawn = new HashMap<>();
        for (TownState t : state.towns.values()) {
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
        for (TownState t : state.towns.values()) {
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

        // ---- 6. 共同期初状态上提出并匹配交易（双方接受、争用按可承诺余量）
        List<Market> active = new ArrayList<>();
        for (TownState t : state.towns.values()) {
            if (!t.active) continue;
            Market m = markets.get(t.id);
            if (m != null && m.town.population > 0) active.add(m);
        }
        List<Deal> deals = match(active, seed, season);
        List<Shipment> dispatchedNow = new ArrayList<>();
        List<Deal> executed = new ArrayList<>();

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
            if (legA || legB) executed.add(deal);
        }

        // ---- 9. 实际接触带来求学机会（确定性低概率，每镇每季至多学一项）
        Set<UUID> learned = new HashSet<>();
        for (Deal deal : executed) {
            tryLearn(state, markets, deal.from, deal.to, seed, season, learned, out);
            tryLearn(state, markets, deal.to, deal.from, seed, season, learned, out);
        }

        // ---- 10. 可选的外镇间实际冲突（前史用；普通袭击保留至少一名幸存者，不直接灭镇）
        if (input.allowInternalConflict && input.internalConflictOneIn > 0) {
            internalConflicts(active, state, seed, season, input.internalConflictOneIn, dispatchedNow, out);
        }

        // ---- 11. 独立外来新生机会
        if (input.allowExternalFounding) {
            maybeFoundExternal(state, input, season, seed, out);
        }

        // ---- 12. 结算本季短缺变化并写回
        for (TownState t : state.towns.values()) {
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
            case GOODS_GAINED -> {
                if (r.good() == null || r.amount() <= 0) {
                    out.events.add(new Event(EventType.RECEIPT_IGNORED, season, t.id, null, r.good(),
                            0, r.id(), "invalid_goods_gain"));
                    return;
                }
                inflow.get(t.id).put(r.good(), inflow.get(t.id).get(r.good()) + r.amount());
                out.events.add(new Event(EventType.GOODS_GAINED, season, t.id, null, r.good(),
                        r.amount(), r.note(), "receipt=" + r.id()));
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

    /** 承载量 K：环境物产、专业、近期实际交易、短缺与恢复状态；不由当前规模档位决定。只作试值。 */
    static int capacityOf(TownState t, long season) {
        Set<String> distinct = new HashSet<>();
        EnumSet<Good> kinds = EnumSet.noneOf(Good.class);
        if (t.products != null) {
            for (String p : t.products) {
                if (p == null || p.isEmpty()) continue;
                distinct.add(p.trim().toLowerCase(Locale.ROOT));
                Good g = classify(p);
                if (g != null) kinds.add(g);
            }
        }
        // 同类动物的种数只提供小幅缓冲，跨行业所需的互补物产才支持大型聚落。
        int envBase = 10 + 3 * Math.min(8, distinct.size()) + 12 * kinds.size();
        if (kinds.size() >= 3) envBase += 44;
        if (kinds.size() >= 4) envBase += 55;
        if (t.villageMarket) envBase += 6;
        double condition = 1.0 + 0.10 * Math.min(4, t.professions == null ? 0 : t.professions.size());
        int recent = 0;
        if (t.lastImport != null) {
            for (Good g : Good.values()) {
                if (t.lastImport.getOrDefault(g, Long.MIN_VALUE) >= season - 2) recent++;
            }
        }
        condition += 0.06 * Math.min(4, recent);
        if (recent >= 2) envBase += 24;
        boolean foodLocal = kinds.contains(Good.FOOD);
        boolean foodRecent = t.lastImport != null
                && t.lastImport.getOrDefault(Good.FOOD, Long.MIN_VALUE) >= season - 2;
        if (!foodLocal && !foodRecent) condition *= 0.8;
        int shortKinds = 0;
        if (t.shortage != null) {
            for (Good g : Good.values()) if (t.shortage.getOrDefault(g, 0) > 0) shortKinds++;
        }
        if (shortKinds > 0) {
            condition *= Math.max(0.55, 1.0 - 0.07 * shortKinds);
            if (t.shortage != null && t.shortage.getOrDefault(Good.FOOD, 0) > 0) condition *= 0.88;
        }
        condition = Math.max(0.40, Math.min(1.60, condition));
        double rec = Math.max(0, Math.min(100, t.recovery)) / 100.0;
        double recoveryFactor = 0.55 + 0.45 * rec;
        long k = Math.round(envBase * condition * recoveryFactor);
        return (int) Math.max(1L, Math.min(1_000_000L, k));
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

    private static Market buildMarket(TownState t, EnumMap<Good, Integer> inflow,
                                      EnumMap<Good, Integer> withdrawn, SeasonOutput out, long season) {
        Market m = new Market(t);
        if (t.products != null) {
            for (String p : t.products) {
                Good g = classify(p);
                if (g != null) m.local.add(g);
            }
        }
        int pop = Math.max(1, t.population);
        EnumMap<Good, Integer> left = newGoods();
        CopyGoods.copyInto(inflow, left);

        // 1. 食物：本地有食物禀赋则自给并有余；没有则需进口，未满足部分入短缺
        if (!m.local.contains(Good.FOOD)) {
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

        // 2. 专业：工艺需要原料；有本地禀赋、有本季流入或降级维持。一件原料不能供两用
        EnumMap<Good, Integer> inputCount = new EnumMap<>(Good.class);
        for (String prof : t.professions) {
            Good in = inputFor(prof);
            if (in != null) inputCount.merge(in, 1, Integer::sum);
        }
        int craftOutput = 0;
        for (Good g : CRAFT_INPUTS) {
            int count = inputCount.getOrDefault(g, 0);
            if (count == 0) continue;
            int needUnits = Math.max(1, ceilDiv(pop, 12));
            int full = craftFullOutput(pop);
            if (m.local.contains(g)) {
                craftOutput += count * full; // 本地原料由本地工艺消耗，下面扣减可外销余量
            } else {
                int avail = left.get(g);
                if (avail <= 0) {
                    m.need.put(g, m.need.get(g) + needUnits);
                    craftOutput += count * craftDowngradedOutput(pop); // 降级生产
                    for (String prof : t.professions) {
                        if (inputFor(prof) == g) m.idleCraftNames.add(prof);
                    }
                } else {
                    int used = Math.min(avail, needUnits);
                    left.put(g, avail - used);
                    int remaining = needUnits - used;
                    if (remaining > 0) m.need.put(g, m.need.get(g) + remaining);
                    int perProf = Math.max(1, (int) ((long) full * used / needUnits));
                    craftOutput += count * perProf;
                }
            }
        }

        // 3. 制成品需求与供给
        int craftDemand = Math.max(1, ceilDiv(pop, 30));
        int totalCraft = craftOutput + left.get(Good.CRAFT);
        left.put(Good.CRAFT, 0);
        if (totalCraft >= craftDemand) {
            m.supply.put(Good.CRAFT, m.supply.get(Good.CRAFT) + (totalCraft - craftDemand));
        } else {
            m.need.put(Good.CRAFT, m.need.get(Good.CRAFT) + (craftDemand - totalCraft));
        }

        // 4. 恢复所需材料（本地有禀赋时自给，不形成需求）
        if (t.recovery < 100) {
            int base = Math.max(1, ceilDiv(100 - t.recovery, 40));
            for (Good g : new Good[]{Good.WOOD, Good.STONE}) {
                if (m.local.contains(g)) continue;
                int used = consume(left, g, base);
                int rem = base - used;
                if (rem > 0) m.need.put(g, m.need.get(g) + rem);
            }
        }

        // 5. 本地原料可外销余量（先扣本地工艺实际耗用）
        for (Good g : CRAFT_INPUTS) {
            if (!m.local.contains(g)) continue;
            int base = 2 + ceilDiv(pop, 12);
            int use = 2 * inputCount.getOrDefault(g, 0);
            int surplus = Math.max(0, base - use);
            m.supply.put(g, m.supply.get(g) + surplus);
        }

        // 6. 本季流入的多余部分可原样转售/外运
        for (Good g : Good.values()) {
            if (left.get(g) > 0) m.supply.put(g, m.supply.get(g) + left.get(g));
        }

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
        final Good ga;
        final Good gb;
        final int travel;
        final long score;
        final long jitter;

        Cand(int ai, int bi, Good ga, Good gb, int travel, long score, long jitter) {
            this.ai = ai;
            this.bi = bi;
            this.ga = ga;
            this.gb = gb;
            this.travel = travel;
            this.score = score;
            this.jitter = jitter;
        }
    }

    /** 生成候选并一次性按固定优先级接受；只依赖冻结快照与确定性排序，对输入遍历顺序不敏感。 */
    private static List<Deal> match(List<Market> ms, long seed, long season) {
        List<Cand> candidates = new ArrayList<>();
        int n = ms.size();
        long seasonMix = mix64(season) ^ mix64(DOM_MATCH) ^ mix64(seed);
        for (int i = 0; i < n; i++) {
            Market a = ms.get(i);
            for (int j = i + 1; j < n; j++) {
                Market b = ms.get(j);
                if (!Objects.equals(a.town.dimension, b.town.dimension)) continue;
                long d2 = dist2(a.town, b.town);
                int travel = travelSeasons(d2);
                for (Good ga : Good.values()) {
                    if (a.remainingSupply.get(ga) <= 0 || b.remainingNeed.get(ga) <= 0) continue;
                    for (Good gb : Good.values()) {
                        if (gb == ga) continue;
                        if (b.remainingSupply.get(gb) <= 0 || a.remainingNeed.get(gb) <= 0) continue;
                        int[] q = quantities(
                                Math.min(a.remainingSupply.get(ga), b.remainingNeed.get(ga)),
                                Math.min(b.remainingSupply.get(gb), a.remainingNeed.get(gb)),
                                value(ga), value(gb));
                        if (q == null) continue;
                        long benefit = (long) q[0] * value(ga) + (long) q[1] * value(gb);
                        int ties = a.town.trust.getOrDefault(b.town.id, 0);
                        long score = benefit * (160L + ties) / (20L + travel * 10L);
                        long jitter = mix64(seasonMix ^ uuidMix(a.town.id)
                                ^ uuidMix(b.town.id) ^ ((long) ga.ordinal() * 31L + gb.ordinal()));
                        candidates.add(new Cand(i, j, ga, gb, travel, score, jitter));
                    }
                }
            }
        }
        candidates.sort(Comparator.<Cand>comparingLong(c -> -c.score)
                .thenComparingLong(c -> c.jitter)
                .thenComparingInt(c -> c.ai)
                .thenComparingInt(c -> c.bi)
                .thenComparingInt(c -> c.ga.ordinal())
                .thenComparingInt(c -> c.gb.ordinal()));
        List<Deal> deals = new ArrayList<>();
        for (Cand c : candidates) {
            Market a = ms.get(c.ai);
            Market b = ms.get(c.bi);
            int maxA = Math.min(a.remainingSupply.get(c.ga), b.remainingNeed.get(c.ga));
            int maxB = Math.min(b.remainingSupply.get(c.gb), a.remainingNeed.get(c.gb));
            int[] q = quantities(maxA, maxB, value(c.ga), value(c.gb));
            if (q == null) continue;
            a.remainingSupply.put(c.ga, a.remainingSupply.get(c.ga) - q[0]);
            b.remainingNeed.put(c.ga, b.remainingNeed.get(c.ga) - q[0]);
            b.remainingSupply.put(c.gb, b.remainingSupply.get(c.gb) - q[1]);
            a.remainingNeed.put(c.gb, a.remainingNeed.get(c.gb) - q[1]);
            deals.add(new Deal(a.town.id, b.town.id, c.ga, q[0], c.gb, q[1], c.travel));
        }
        return deals;
    }

    /** 以物易物数量：两边价值尽量接近，允许一个单位的取整误差，避免小宗交易死锁。 */
    private static int[] quantities(int maxQA, int maxQB, int vA, int vB) {
        if (maxQA <= 0 || maxQB <= 0 || vA <= 0 || vB <= 0) return null;
        long wantA = ((long) maxQB * vB + vA - 1) / vA; // ceil
        int qa = (int) Math.min(maxQA, Math.max(1L, wantA));
        int qb = (int) Math.min(maxQB, Math.max(1L, (long) qa * vA / vB));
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
            out.events.add(new Event(EventType.SHIPMENT_PARTIAL, season, fromId, toId, good, shipped,
                    "shipment=" + s.id, "promised=" + promised));
        }
        return true;
    }

    private static void tryLearn(WorldState state, Map<UUID, Market> markets,
                                 UUID learnerId, UUID teacherId, long seed, long season,
                                 Set<UUID> learned, SeasonOutput out) {
        if (learned.contains(learnerId)) return;
        TownState learner = state.towns.get(learnerId);
        TownState teacher = state.towns.get(teacherId);
        if (learner == null || teacher == null || !learner.active || !teacher.active) return;
        if (learner.population < 10 || !markets.containsKey(learnerId)) return;
        List<String> options = new ArrayList<>();
        for (String prof : teacher.professions) {
            String p = normalizeProfession(prof);
            if (!p.isEmpty() && !learner.professions.contains(p)) options.add(p);
        }
        if (options.isEmpty()) return;
        Rng rng = new Rng(seedFor(seed, DOM_LEARN, season, learnerId, uuidMix(teacherId) ^ uuidMix(learnerId)));
        String pick = options.get(rng.nextInt(options.size()));
        if (rng.nextInt(16) != 0) return;
        learner.professions.add(pick);
        if (learner.learnedProfessions == null) learner.learnedProfessions = new TreeSet<>();
        learner.learnedProfessions.add(pick);
        learned.add(learnerId);
        out.events.add(new Event(EventType.PROFESSION_LEARNED, season, learnerId, teacherId, null,
                0, pick, "from_trade"));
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
        for (var a : state.towns.values()) {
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
        for (TownState t : state.towns.values()) if (t.active) activeCount++;
        if (activeCount >= input.maxActiveTowns) return;
        if (state.towns.size() >= input.maxTowns) return;
        Rng rng = new Rng(seedFor(seed, DOM_FOUND, season, null, 0L));
        if (rng.nextInt(oneIn) != 0) return;

        List<TownState> active = new ArrayList<>();
        for (TownState t : state.towns.values()) if (t.active) active.add(t);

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
        if (chosenKinds.contains(Good.METAL)) profs.add(PROF_SMITHING);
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
        for (TownState t : state.towns.values()) {
            if (t.active) {
                active++;
                totalPop += t.population;
            } else {
                collapsed++;
            }
            Market m = markets == null || t.id == null ? null : markets.get(t.id);
            EnumMap<Good, Integer> supply = newGoods();
            EnumMap<Good, Integer> need = newGoods();
            if (m != null && t.active) {
                CopyGoods.copyInto(m.supply, supply);
                CopyGoods.copyInto(m.need, need);
            }
            EnumMap<Good, Integer> shortage = newGoods();
            for (Good g : Good.values()) shortage.put(g, Math.max(0, t.shortage.getOrDefault(g, 0)));
            out.towns.add(new TownReport(t.id, t.active, t.externalOrigin, t.foundedSeason,
                    t.population, t.peakPopulation, t.capacityK, t.recovery,
                    supply, need, shortage, new ArrayList<>(t.professions)));
        }
        for (Shipment s : state.shipments) out.shipments.add(s.copy());
        out.activeTowns = active;
        out.collapsedTowns = collapsed;
        out.totalPopulation = totalPop;
    }

    private static void normalizeTown(TownState t) {
        if (t.dimension == null) t.dimension = "";
        if (t.collapseReason == null) t.collapseReason = "";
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
            if (!n.isEmpty() && t.professions != null && t.professions.contains(n)) learnedNormalized.add(n);
        }
        t.learnedProfessions.clear();
        t.learnedProfessions.addAll(learnedNormalized);
        t.recovery = Math.max(0, Math.min(100, t.recovery));
        if (t.population < 0) t.population = 0;
        if (t.peakPopulation < t.population) t.peakPopulation = t.population;
        if (t.shortage != null) {
            t.shortage.entrySet().removeIf(e -> e.getValue() == null || e.getValue() <= 0);
        }
    }

    // ------------------------------------------------------------------ 基础工具

    private static EnumMap<Good, Integer> newGoods() {
        EnumMap<Good, Integer> m = new EnumMap<>(Good.class);
        for (Good g : Good.values()) m.put(g, 0);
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
