package com.bmf.bmfstown.town;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;

/**
 * 玩家商队与外镇季度余量的共享账本：季末真实余量按来源/季号存档，
 * 到访按 visit 预留并随实际批次扣减；真实付款单独形成返程清单，
 * 只有正常返乡才在下一季进入来源消费/加工。旧档案没有市场快照时保持原路径。
 */
public final class ForeignCommerce {
    public static final String RECEIPT_PREFIX = "caravan-return:";
    private static final int MAX_CONCLUDED_MANIFESTS = 64;

    /** 一次来访从同季同来源共享供货里预留的尚未成交数量。 */
    public static final class Reservation {
        public UUID visit;
        public UUID source;
        public long season;
        public EnumMap<ForeignEconomy.Good, Integer> quantities = new EnumMap<>(ForeignEconomy.Good.class);

        public Reservation() {}

        public Reservation(UUID visit, UUID source, long season) {
            this.visit = visit;
            this.source = source;
            this.season = season;
        }
    }

    /** 一趟来访真实收到的付款清单；成功付款才追加，劫掠不写入。 */
    public static final class ReturnManifest {
        public UUID visit;
        public UUID source;
        public long season;
        public TreeMap<String, Integer> items = new TreeMap<>();
        public EnumMap<ForeignEconomy.Good, Integer> goods = new EnumMap<>(ForeignEconomy.Good.class);
        public boolean delivered;
        public boolean rejected;
        public boolean submitted;

        public ReturnManifest() {}
    }

    TreeMap<UUID, Reservation> reservations = new TreeMap<>();
    TreeMap<UUID, TreeMap<Long, EnumMap<ForeignEconomy.Good, Integer>>> usedSupply = new TreeMap<>();
    TreeMap<UUID, TreeMap<Long, EnumMap<ForeignEconomy.Good, Integer>>> usedNeed = new TreeMap<>();
    TreeMap<UUID, ReturnManifest> manifests = new TreeMap<>();

    public static ForeignCommerce of(ForeignVisitsData data) {
        if (data == null) return new ForeignCommerce();
        ForeignCommerce commerce = data.world.chronicle.commerce();
        if (commerce == null) return new ForeignCommerce();
        commerce.maintain(data);
        return commerce;
    }

    public static ForeignCommerce get(ServerLevel level) {
        return of(ForeignVisitsData.get(level));
    }

    public static ForeignEconomy.Good goodForItem(Item item) {
        if (item == null || item == Items.AIR) return null;
        ResourceLocation key = BuiltInRegistries.ITEM.getKey(item);
        return goodForId(key == null ? null : key.toString());
    }

    public static ForeignEconomy.Good goodForId(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String id = raw.trim().toLowerCase(Locale.ROOT);
        ForeignEconomy.Good known = ForeignEconomy.classify(id);
        if (known != null) return known;
        int colon = id.indexOf(':');
        if (colon >= 0) id = id.substring(colon + 1);
        return switch (id) {
            case "wheat_seeds", "melon_seeds", "pumpkin_seeds", "beetroot_seeds", "torchflower_seeds",
                    "pitcher_pod" -> ForeignEconomy.Good.FODDER;
            case "oak_sapling", "spruce_sapling", "birch_sapling", "jungle_sapling", "acacia_sapling",
                    "dark_oak_sapling", "cherry_sapling", "azalea", "flowering_azalea",
                    "mangrove_propagule" -> ForeignEconomy.Good.KINDLING;
            case "bread", "cooked_beef", "cooked_porkchop", "cooked_chicken", "baked_potato",
                 "cooked_cod", "cooked_salmon", "rabbit_stew", "mushroom_stew", "pumpkin_pie",
                 "cookie", "cake", "dried_kelp", "honey_bottle" -> ForeignEconomy.Good.FOOD;
            case "clay_ball", "terracotta", "deepslate", "cobbled_deepslate", "sandstone", "red_sandstone",
                 "smooth_sandstone", "cut_sandstone", "chiseled_sandstone", "granite", "diorite",
                 "andesite", "tuff", "calcite", "basalt", "blackstone" -> ForeignEconomy.Good.STONE;
            case "coal", "redstone", "lapis_lazuli", "amethyst_shard", "diamond", "quartz",
                 "glowstone_dust", "flint", "charcoal", "lead" -> ForeignEconomy.Good.METAL;
            case "copper_ingot", "copper_nugget", "raw_copper", "raw_copper_block", "copper_block",
                 "copper_ore", "deepslate_copper_ore" -> ForeignEconomy.Good.COPPER;
            case "iron_ingot", "iron_nugget", "raw_iron", "raw_iron_block", "iron_block",
                 "iron_ore", "deepslate_iron_ore" -> ForeignEconomy.Good.IRON;
            case "gold_ingot", "gold_nugget", "raw_gold", "raw_gold_block", "gold_block",
                 "gold_ore", "deepslate_gold_ore", "nether_gold_ore" -> ForeignEconomy.Good.GOLD;
            case "emerald", "emerald_block", "emerald_ore", "deepslate_emerald_ore" -> ForeignEconomy.Good.EMERALD;
            default -> id.endsWith("_log") || id.endsWith("_stem") || id.endsWith("_planks")
                    ? ForeignEconomy.Good.WOOD : null;
        };
    }

    private static EnumMap<ForeignEconomy.Good, Integer> zeros() {
        EnumMap<ForeignEconomy.Good, Integer> map = new EnumMap<>(ForeignEconomy.Good.class);
        for (ForeignEconomy.Good good : ForeignEconomy.Good.values()) map.put(good, 0);
        return map;
    }

    private static EnumMap<ForeignEconomy.Good, Integer> copyGoods(Map<ForeignEconomy.Good, Integer> src) {
        EnumMap<ForeignEconomy.Good, Integer> map = zeros();
        if (src != null) {
            for (ForeignEconomy.Good good : ForeignEconomy.Good.values()) {
                Integer value = src.get(good);
                map.put(good, Math.max(0, value == null ? 0 : value));
            }
        }
        return map;
    }

    private static Map<ForeignEconomy.Good, Integer> frozen(Map<ForeignEconomy.Good, Integer> src) {
        return Collections.unmodifiableMap(copyGoods(src));
    }

    private void ensureMaps() {
        if (reservations == null) reservations = new TreeMap<>();
        if (usedSupply == null) usedSupply = new TreeMap<>();
        if (usedNeed == null) usedNeed = new TreeMap<>();
        if (manifests == null) manifests = new TreeMap<>();
        reservations.entrySet().removeIf(e -> e.getKey() == null || e.getValue() == null);
        for (Reservation r : reservations.values()) {
            if (r.quantities == null) r.quantities = new EnumMap<>(ForeignEconomy.Good.class);
            r.quantities.entrySet().removeIf(e -> e.getKey() == null || e.getValue() == null || e.getValue() <= 0);
        }
        manifests.entrySet().removeIf(e -> e.getKey() == null || e.getValue() == null);
        for (ReturnManifest m : manifests.values()) {
            if (m.items == null) m.items = new TreeMap<>();
            if (m.goods == null) m.goods = new EnumMap<>(ForeignEconomy.Good.class);
        }
    }

    private static boolean concluded(ReturnManifest manifest) {
        return manifest != null && (manifest.rejected || (manifest.delivered && manifest.submitted));
    }

    private static long latestKey(ForeignEconomy.TownState row) {
        if (row == null) return Long.MIN_VALUE;
        long latest = Long.MIN_VALUE;
        if (row.remainingSupply != null) {
            for (Long season : row.remainingSupply.keySet()) if (season != null && season > latest) latest = season;
        }
        if (row.remainingNeed != null) {
            for (Long season : row.remainingNeed.keySet()) if (season != null && season > latest) latest = season;
        }
        return latest;
    }

    private boolean hasReservationRef(UUID source, long season) {
        for (Reservation r : reservations.values()) {
            if (r == null || !Objects.equals(r.source, source) || r.season != season || r.quantities == null) continue;
            for (Integer amount : r.quantities.values()) if (amount != null && amount > 0) return true;
        }
        return false;
    }

    private boolean pruneLedger(TreeMap<UUID, TreeMap<Long, EnumMap<ForeignEconomy.Good, Integer>>> ledger,
                                ForeignEconomy.WorldState state, long globalLatest) {
        if (ledger == null) return false;
        boolean changed = false;
        var sourceIt = ledger.entrySet().iterator();
        while (sourceIt.hasNext()) {
            var entry = sourceIt.next();
            UUID source = entry.getKey();
            TreeMap<Long, EnumMap<ForeignEconomy.Good, Integer>> seasons = entry.getValue();
            if (source == null || seasons == null || seasons.isEmpty()) {
                sourceIt.remove();
                changed = true;
                continue;
            }
            long sourceLatest = globalLatest;
            if (state != null && state.towns != null) {
                long rowLatest = latestKey(state.towns.get(source));
                if (rowLatest != Long.MIN_VALUE) sourceLatest = rowLatest;
            }
            if (sourceLatest != Long.MIN_VALUE) {
                var seasonIt = seasons.entrySet().iterator();
                while (seasonIt.hasNext()) {
                    var seasonEntry = seasonIt.next();
                    Long season = seasonEntry.getKey();
                    if (season == null) {
                        seasonIt.remove();
                        changed = true;
                        continue;
                    }
                    if (season < sourceLatest && !hasReservationRef(source, season)) {
                        seasonIt.remove();
                        changed = true;
                    }
                }
            }
            if (seasons.isEmpty()) {
                sourceIt.remove();
                changed = true;
            }
        }
        return changed;
    }

    private void pruneConcludedManifests() {
        List<Map.Entry<UUID, ReturnManifest>> done = new ArrayList<>();
        for (var entry : manifests.entrySet()) {
            if (entry.getValue() != null && concluded(entry.getValue())) done.add(entry);
        }
        if (done.size() <= MAX_CONCLUDED_MANIFESTS) return;
        done.sort(Comparator.comparingLong((Map.Entry<UUID, ReturnManifest> e) -> e.getValue().season)
                .thenComparing(e -> String.valueOf(e.getKey())));
        int remove = done.size() - MAX_CONCLUDED_MANIFESTS;
        for (int i = 0; i < remove; i++) manifests.remove(done.get(i).getKey());
    }

    /**
     * 归一存档账本：过季且无在途预留引用的已用可供/缺口清理，已结案返程单按季裁剪，
     * 在途预留及其货量独立保留以支持跨季按预留成交。返回是否发生裁剪。
     */
    boolean normalize(ForeignEconomy.WorldState state) {
        ensureMaps();
        long globalLatest = Long.MIN_VALUE;
        if (state != null && state.towns != null) {
            for (ForeignEconomy.TownState row : state.towns.values()) {
                long latest = latestKey(row);
                if (latest > globalLatest) globalLatest = latest;
            }
        }
        boolean changed = pruneLedger(usedSupply, state, globalLatest);
        changed |= pruneLedger(usedNeed, state, globalLatest);
        int before = manifests.size();
        if (globalLatest != Long.MIN_VALUE) {
            long cutoff = globalLatest;
            manifests.entrySet().removeIf(e -> {
                ReturnManifest manifest = e.getValue();
                return manifest == null || (concluded(manifest) && manifest.season < cutoff);
            });
        } else {
            manifests.entrySet().removeIf(e -> e.getValue() == null);
        }
        if (manifests.size() != before) changed = true;
        int concludedBefore = 0;
        for (ReturnManifest manifest : manifests.values()) if (concluded(manifest)) concludedBefore++;
        pruneConcludedManifests();
        if (concludedBefore > MAX_CONCLUDED_MANIFESTS) changed = true;
        return changed;
    }

    private void maintain(ForeignVisitsData data) {
        ensureMaps();
        if (data == null) return;
        if (normalize(data.world.chronicle.liveEconomy())) data.setDirty();
    }

    private ForeignEconomy.TownState row(ForeignVisitsData data, UUID source) {
        if (data == null || source == null) return null;
        return data.world.chronicle.liveEconomy().towns.get(source);
    }

    private static EnumMap<ForeignEconomy.Good, Integer> snapshot(TreeMap<Long, EnumMap<ForeignEconomy.Good, Integer>> history,
                                                                 long season) {
        if (history == null) return null;
        EnumMap<ForeignEconomy.Good, Integer> goods = history.get(season);
        return goods == null ? null : copyGoods(goods);
    }

    private static Map<ForeignEconomy.Good, Integer> usage(
            TreeMap<UUID, TreeMap<Long, EnumMap<ForeignEconomy.Good, Integer>>> ledger, UUID source, long season) {
        if (ledger == null || source == null) return null;
        TreeMap<Long, EnumMap<ForeignEconomy.Good, Integer>> seasons = ledger.get(source);
        return seasons == null ? null : seasons.get(season);
    }

    private static EnumMap<ForeignEconomy.Good, Integer> usageOrCreate(
            TreeMap<UUID, TreeMap<Long, EnumMap<ForeignEconomy.Good, Integer>>> ledger, UUID source, long season) {
        return ledger.computeIfAbsent(source, key -> new TreeMap<>())
                .computeIfAbsent(season, key -> zeros());
    }

    /** 该来源已记录的最新正式季末（含前史发布平移后的季号）；无快照返回 Long.MIN_VALUE。 */
    public long latestSeason(ForeignVisitsData data, UUID source) {
        ForeignEconomy.TownState row = row(data, source);
        if (row == null) return Long.MIN_VALUE;
        long latest = Long.MIN_VALUE;
        if (row.remainingSupply != null) {
            for (Long season : row.remainingSupply.keySet()) if (season != null && season > latest) latest = season;
        }
        if (row.remainingNeed != null) {
            for (Long season : row.remainingNeed.keySet()) if (season != null && season > latest) latest = season;
        }
        return latest;
    }

    public boolean hasMarket(ForeignVisitsData data, UUID source, long season) {
        if (source == null || season == Long.MIN_VALUE) return false;
        maintain(data);
        ForeignEconomy.TownState row = row(data, source);
        return row != null && ((row.remainingSupply != null && row.remainingSupply.containsKey(season))
                || (row.remainingNeed != null && row.remainingNeed.containsKey(season)));
    }

    public Map<ForeignEconomy.Good, Integer> remainingSupply(ForeignVisitsData data, UUID source, long season) {
        maintain(data);
        return frozen(snapshot(row(data, source) == null ? null : row(data, source).remainingSupply, season));
    }

    public Map<ForeignEconomy.Good, Integer> remainingNeed(ForeignVisitsData data, UUID source, long season) {
        maintain(data);
        return frozen(snapshot(row(data, source) == null ? null : row(data, source).remainingNeed, season));
    }

    public Map<ForeignEconomy.Good, Integer> usedSupply(UUID source, long season) {
        ensureMaps();
        return frozen(usage(usedSupply, source, season));
    }

    public Map<ForeignEconomy.Good, Integer> usedNeed(UUID source, long season) {
        ensureMaps();
        return frozen(usage(usedNeed, source, season));
    }

    private int reserved(ForeignCommerce.Reservation skip, UUID source, long season, ForeignEconomy.Good good) {
        ensureMaps();
        int sum = 0;
        for (Reservation r : reservations.values()) {
            if (r == null || r == skip || !Objects.equals(r.source, source) || r.season != season) continue;
            Integer value = r.quantities == null ? null : r.quantities.get(good);
            if (value != null && value > 0) sum += value;
        }
        return sum;
    }

    /** 同季同来源共享可供：季末真实余量扣除已成交/劫掠批次和仍有效到访预留。 */
    public Map<ForeignEconomy.Good, Integer> availableSupply(ForeignVisitsData data, UUID source, long season) {
        maintain(data);
        ForeignEconomy.TownState row = row(data, source);
        EnumMap<ForeignEconomy.Good, Integer> snap = snapshot(row == null ? null : row.remainingSupply, season);
        if (snap == null) return frozen(null);
        EnumMap<ForeignEconomy.Good, Integer> result = zeros();
        for (ForeignEconomy.Good good : ForeignEconomy.Good.values()) {
            int used = value(usage(usedSupply, source, season), good);
            int reserved = reserved(null, source, season, good);
            result.put(good, Math.max(0, snap.getOrDefault(good, 0) - used - reserved));
        }
        return Collections.unmodifiableMap(result);
    }

    /** 同季同来源共享缺口：季末剩余需求扣除已由真实成交支付满足的部分。 */
    public Map<ForeignEconomy.Good, Integer> availableNeed(ForeignVisitsData data, UUID source, long season) {
        maintain(data);
        ForeignEconomy.TownState row = row(data, source);
        EnumMap<ForeignEconomy.Good, Integer> snap = snapshot(row == null ? null : row.remainingNeed, season);
        if (snap == null) return frozen(null);
        EnumMap<ForeignEconomy.Good, Integer> result = zeros();
        for (ForeignEconomy.Good good : ForeignEconomy.Good.values()) {
            int used = value(usage(usedNeed, source, season), good);
            result.put(good, Math.max(0, snap.getOrDefault(good, 0) - used));
        }
        return Collections.unmodifiableMap(result);
    }

    private static int value(Map<ForeignEconomy.Good, Integer> map, ForeignEconomy.Good good) {
        if (map == null) return 0;
        Integer value = map.get(good);
        return value == null ? 0 : value;
    }

    /** 按 visit 预留本趟最多可卖的各类数量；重复进入同一 visit 返回原预留，不重复写。 */
    public Map<ForeignEconomy.Good, Integer> reserve(ForeignVisitsData data, UUID visit, UUID source, long season,
                                                     Map<ForeignEconomy.Good, Integer> wanted) {
        maintain(data);
        if (visit == null || source == null || season == Long.MIN_VALUE) return frozen(null);
        Reservation existing = reservations.get(visit);
        if (existing != null) return frozen(existing.quantities);
        if (!hasMarket(data, source, season)) return frozen(null);
        Map<ForeignEconomy.Good, Integer> avail = availableSupply(data, source, season);
        EnumMap<ForeignEconomy.Good, Integer> grant = zeros();
        boolean any = false;
        for (ForeignEconomy.Good good : ForeignEconomy.Good.values()) {
            int want = wanted == null ? 0 : Math.max(0, wanted.getOrDefault(good, 0));
            int take = Math.min(want, avail.getOrDefault(good, 0));
            grant.put(good, take);
            if (take > 0) any = true;
        }
        if (!any) return frozen(grant);
        Reservation r = new Reservation(visit, source, season);
        r.quantities = grant;
        reservations.put(visit, r);
        if (data != null) data.setDirty();
        return frozen(grant);
    }

    /**
     * 实际成交/劫掠一批时核销共享可供。旧批次（无预留/无市场快照）不追扣；
     * 超量、来源/季号不符或余量不足时拒绝且不写入任何状态。
     */
    public boolean consumeBatch(ForeignVisitsData data, UUID visit, UUID source, long season,
                                ForeignEconomy.Good good, int amount) {
        maintain(data);
        if (source == null || good == null || amount <= 0) return false;
        ForeignEconomy.TownState row = row(data, source);
        EnumMap<ForeignEconomy.Good, Integer> snap = snapshot(row == null ? null : row.remainingSupply, season);
        int usedValue = value(usage(usedSupply, source, season), good);
        Reservation r = visit == null ? null : reservations.get(visit);
        if (r != null) {
            if (!Objects.equals(r.source, source) || r.season != season) return false;
            if (r.quantities == null) return false;
            int own = r.quantities.getOrDefault(good, 0);
            if (own < amount) return false;
            // 预约单独立保存了本趟合法货量；跨季后旧季快照已裁剪时仍按预约单扣减。
            if (snap != null && snap.getOrDefault(good, 0) - usedValue < amount) return false;
        } else {
            if (snap == null) return false;
            int snapshotValue = snap.getOrDefault(good, 0);
            if (snapshotValue - usedValue < amount) return false;
            int others = reserved(null, source, season, good);
            if (snapshotValue - usedValue - others < amount) return false;
        }
        EnumMap<ForeignEconomy.Good, Integer> used = usageOrCreate(usedSupply, source, season);
        used.put(good, usedValue + amount);
        if (r != null) {
            int left = r.quantities.getOrDefault(good, 0) - amount;
            if (left > 0) r.quantities.put(good, left);
            else r.quantities.remove(good);
            if (r.quantities.isEmpty()) reservations.remove(visit);
        }
        data.setDirty();
        maintain(data);
        return true;
    }

    public void recordArrows(ForeignVisitsData data, UUID visit, UUID source, long season,
                             net.minecraft.world.item.ItemStack stack, int count) {
        if (count <= 0 || visit == null || source == null) return;
        var potion = stack.getOrDefault(net.minecraft.core.component.DataComponents.POTION_CONTENTS,
                net.minecraft.world.item.alchemy.PotionContents.EMPTY).potion().orElse(null);
        if (potion != net.minecraft.world.item.alchemy.Potions.SLOWNESS && potion != net.minecraft.world.item.alchemy.Potions.POISON) return;
        if (!net.minecraft.world.item.ItemStack.isSameItemSameComponents(stack,
                net.minecraft.world.item.alchemy.PotionContents.createItemStack(Items.TIPPED_ARROW, potion))) return;
        ensureMaps();
        var manifest = manifests.computeIfAbsent(visit, key -> {
            var m = new ReturnManifest();
            m.visit = visit;
            m.source = source;
            m.season = season;
            return m;
        });
        if (manifest.delivered || manifest.rejected || !source.equals(manifest.source)) return;
        manifest.items.merge(potion == net.minecraft.world.item.alchemy.Potions.SLOWNESS
                ? "minecraft:tipped_arrow/slowness" : "minecraft:tipped_arrow/poison", count, Integer::sum);
        data.setDirty();
    }

    /** 真实成功付款后追加返程清单；preview、拒绝、支付失败和劫掠均不调用这里。 */
    public void recordPayment(ForeignVisitsData data, UUID visit, UUID source, long season,
                              Map<Item, Integer> paid, boolean barter) {
        ensureMaps();
        if (visit == null || source == null || paid == null || paid.isEmpty()) return;
        maintain(data);
        ReturnManifest manifest = manifests.get(visit);
        if (manifest == null) {
            manifest = new ReturnManifest();
            manifest.visit = visit;
            manifest.source = source;
            manifest.season = season;
            manifests.put(visit, manifest);
        } else if (season > manifest.season && !manifest.delivered && !manifest.rejected) {
            manifest.season = season;
        }
        if (manifest.delivered || manifest.rejected) return;
        if (manifest.items == null) manifest.items = new TreeMap<>();
        if (manifest.goods == null) manifest.goods = new EnumMap<>(ForeignEconomy.Good.class);
        for (Map.Entry<Item, Integer> entry : paid.entrySet()) {
            Item item = entry.getKey();
            int count = entry.getValue() == null ? 0 : entry.getValue();
            if (item == null || item == Items.AIR || count <= 0) continue;
            ResourceLocation key = BuiltInRegistries.ITEM.getKey(item);
            if (key != null) manifest.items.merge(key.toString(), count, Integer::sum);
            ForeignEconomy.Good good = goodForItem(item);
            if (good == null) continue;
            manifest.goods.merge(good, count, Integer::sum);
            if (barter) consumeNeed(data, source, season, good, count);
        }
        data.setDirty();
    }

    private void consumeNeed(ForeignVisitsData data, UUID source, long season, ForeignEconomy.Good good, int count) {
        if (count <= 0 || !hasMarket(data, source, season)) return;
        ForeignEconomy.TownState row = row(data, source);
        EnumMap<ForeignEconomy.Good, Integer> snap = snapshot(row == null ? null : row.remainingNeed, season);
        if (snap == null) return;
        int left = snap.getOrDefault(good, 0) - value(usage(usedNeed, source, season), good);
        int take = Math.min(count, Math.max(0, left));
        if (take <= 0) return;
        EnumMap<ForeignEconomy.Good, Integer> used = usageOrCreate(usedNeed, source, season);
        used.put(good, used.getOrDefault(good, 0) + take);
    }

    public void releaseVisit(ForeignVisitsData data, UUID visit) {
        ensureMaps();
        if (visit == null) return;
        if (reservations.remove(visit) != null && data != null) data.setDirty();
        maintain(data);
    }

    /**
     * 全队终结时由 ForeignVisitsData.returnMember 调用。无一成员正常返乡、来源覆灭或未知来源取消返程；
     * 只有正常返乡把清单置为待入下一季，重复调用不重复生效。
     */
    public static void homecoming(ForeignVisitsData data, ForeignVisitsData.Visit visit, boolean died,
                                  ForeignWorld.Place place, ForeignVisitsData.Faction faction) {
        if (data == null) return;
        ForeignCommerce.of(data).recordHomecoming(data, visit, died, place, faction);
    }

    private void recordHomecoming(ForeignVisitsData data, ForeignVisitsData.Visit visit, boolean died,
                                  ForeignWorld.Place place, ForeignVisitsData.Faction faction) {
        ensureMaps();
        if (visit == null) return;
        releaseVisit(data, visit.id());
        ReturnManifest manifest = manifests.get(visit.id());
        if (manifest == null || manifest.delivered || manifest.rejected) return;
        // A visit may return safely even if its leader died or settled.
        boolean normal = !died && place != null && faction != null
                && !place.fallen && visit.route() != null
                && Objects.equals(visit.route().factionId(), manifest.source);
        if (normal) {
            manifest.delivered = true;
            var town = row(data, manifest.source);
            if (town != null && manifest.items != null) {
                town.slowingArrows += manifest.items.getOrDefault("minecraft:tipped_arrow/slowness", 0);
                town.poisonArrows += manifest.items.getOrDefault("minecraft:tipped_arrow/poison", 0);
            }
        }
        else manifest.rejected = true;
        if (data != null) data.setDirty();
    }

    /** 下一次季推进要带入的已正常返乡清单；未提交的按稳定顺序返回。 */
    List<ReturnManifest> deliveredReturns() {
        ensureMaps();
        List<ReturnManifest> result = new ArrayList<>();
        for (ReturnManifest manifest : manifests.values()) {
            if (manifest != null && manifest.delivered && !manifest.submitted && !manifest.rejected
                    && manifest.source != null) result.add(manifest);
        }
        return result;
    }

    void addReturnReceipts(ReturnManifest manifest, ForeignEconomy.SeasonInput input) {
        if (manifest == null || input == null || manifest.source == null || manifest.goods == null) return;
        for (ForeignEconomy.Good good : ForeignEconomy.Good.values()) {
            int amount = manifest.goods.getOrDefault(good, 0);
            if (amount <= 0) continue;
            input.receipts.add(new ForeignEconomy.Receipt(
                    RECEIPT_PREFIX + manifest.visit + ":" + good.name(), manifest.source,
                    ForeignEconomy.ReceiptKind.CARAVAN_RETURNED, good, amount, "", "caravan_return"));
        }
    }

    void markSubmitted(List<ReturnManifest> returns) {
        if (returns == null) return;
        for (ReturnManifest manifest : returns) if (manifest != null) manifest.submitted = true;
    }

    public Map<String, Integer> returnManifest(UUID visit) {
        ensureMaps();
        ReturnManifest manifest = visit == null ? null : manifests.get(visit);
        if (manifest == null || manifest.items == null) return Map.of();
        return Collections.unmodifiableMap(new TreeMap<>(manifest.items));
    }

    public Map<ForeignEconomy.Good, Integer> returnManifestGoods(UUID visit) {
        ensureMaps();
        ReturnManifest manifest = visit == null ? null : manifests.get(visit);
        return frozen(manifest == null ? null : manifest.goods);
    }

    public boolean hasReturnManifest(UUID visit) {
        ensureMaps();
        return visit != null && manifests.containsKey(visit);
    }

    public boolean returnDelivered(UUID visit) {
        ensureMaps();
        ReturnManifest manifest = visit == null ? null : manifests.get(visit);
        return manifest != null && manifest.delivered;
    }

    public boolean returnRejected(UUID visit) {
        ensureMaps();
        ReturnManifest manifest = visit == null ? null : manifests.get(visit);
        return manifest != null && manifest.rejected;
    }

    public boolean returnSubmitted(UUID visit) {
        ensureMaps();
        ReturnManifest manifest = visit == null ? null : manifests.get(visit);
        return manifest != null && manifest.submitted;
    }

    public Map<ForeignEconomy.Good, Integer> reservedSupply(UUID visit) {
        ensureMaps();
        Reservation reservation = visit == null ? null : reservations.get(visit);
        return frozen(reservation == null ? null : reservation.quantities);
    }

    public long reservationSeason(UUID visit) {
        ensureMaps();
        Reservation reservation = visit == null ? null : reservations.get(visit);
        return reservation == null ? Long.MIN_VALUE : reservation.season;
    }

    public UUID reservationSource(UUID visit) {
        ensureMaps();
        Reservation reservation = visit == null ? null : reservations.get(visit);
        return reservation == null ? null : reservation.source;
    }

    public boolean hasReservation(UUID visit) {
        ensureMaps();
        return visit != null && reservations.containsKey(visit);
    }
}
