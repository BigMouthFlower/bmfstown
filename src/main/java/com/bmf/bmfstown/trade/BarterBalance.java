package com.bmf.bmfstown.trade;

import com.bmf.bmfstown.town.ForeignCommerce;
import com.bmf.bmfstown.town.ForeignEconomy;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Visit-local balance. Relative weights never cross categories and never leave the server. */
final class BarterBalance {
    private BarterBalance() {}

    enum Category { FOOD, MINERALS, BUILDING }

    static final int MAX_OFFERS = 5;
    static final int MAX_NEED = 256;
    static final int MAX_BATCHES = 5;
    static final int MAX_SELECTED = MAX_NEED;
    record Material(Item item, int weight) {}
    record Line(Item item, int selected, int weight) {}
    record Plan(int offered, int charged, List<Integer> counts) {
        boolean serious(int need) { return offered >= need && charged - need >= Math.max(6, (need + 1) / 2); }
    }

    static final Map<Category, List<Material>> PAYMENTS = Map.of(
            Category.FOOD, List.of(new Material(Items.WHEAT, 1), new Material(Items.CARROT, 1),
                    new Material(Items.POTATO, 1), new Material(Items.BEETROOT, 1), new Material(Items.APPLE, 2),
                    new Material(Items.BREAD, 3), new Material(Items.COOKED_BEEF, 4), new Material(Items.COOKED_PORKCHOP, 4),
                    new Material(Items.COOKED_CHICKEN, 3), new Material(Items.BAKED_POTATO, 2),
                    new Material(Items.COOKED_COD, 3), new Material(Items.COOKED_SALMON, 4)),
            Category.MINERALS, List.of(new Material(Items.COAL, 1), new Material(Items.COPPER_INGOT, 2),
                    new Material(Items.IRON_INGOT, 4), new Material(Items.GOLD_INGOT, 6),
                    new Material(Items.REDSTONE, 1), new Material(Items.LAPIS_LAZULI, 2),
                    new Material(Items.AMETHYST_SHARD, 3), new Material(Items.DIAMOND, 48)),
            Category.BUILDING, List.of(new Material(Items.COBBLESTONE, 1), new Material(Items.COBBLED_DEEPSLATE, 1),
                    new Material(Items.STONE, 2), new Material(Items.SAND, 1), new Material(Items.GRAVEL, 1),
                    new Material(Items.OAK_LOG, 3), new Material(Items.SPRUCE_LOG, 3), new Material(Items.BIRCH_LOG, 3),
                    new Material(Items.JUNGLE_LOG, 3), new Material(Items.ACACIA_LOG, 3),
                    new Material(Items.DARK_OAK_LOG, 3), new Material(Items.MANGROVE_LOG, 4), new Material(Items.CHERRY_LOG, 4),
                    new Material(Items.CLAY_BALL, 2), new Material(Items.TERRACOTTA, 3), new Material(Items.DEEPSLATE, 2)));

    static List<Material> accepts(CaravanCargo.Offer offer) {
        var choices = new java.util.ArrayList<>(PAYMENTS.get(offer.category));
        if (offer.category == Category.FOOD) {
            for (Item seed : List.of(Items.WHEAT_SEEDS, Items.MELON_SEEDS, Items.PUMPKIN_SEEDS,
                    Items.BEETROOT_SEEDS, Items.TORCHFLOWER_SEEDS, Items.PITCHER_POD))
                choices.add(new Material(seed, 1));
        } else if (offer.category == Category.BUILDING) {
            for (Item sapling : List.of(Items.OAK_SAPLING, Items.SPRUCE_SAPLING, Items.BIRCH_SAPLING,
                    Items.JUNGLE_SAPLING, Items.ACACIA_SAPLING, Items.DARK_OAK_SAPLING, Items.CHERRY_SAPLING,
                    Items.AZALEA, Items.FLOWERING_AZALEA, Items.MANGROVE_PROPAGULE))
                choices.add(new Material(sapling, 1));
        }
        if (offer.category != Category.FOOD) choices.add(new Material(Items.TIPPED_ARROW, 3));
        return choices.stream().filter(m -> m.item != offer.item).toList();
    }

    // 同一报价最多一种药箭，保持客户端按物品选取与实际组件一致。
    static net.minecraft.world.item.ItemStack paymentStack(CaravanCargo.Offer offer, Item item) {
        if (item != Items.TIPPED_ARROW) return new net.minecraft.world.item.ItemStack(item);
        return net.minecraft.world.item.alchemy.PotionContents.createItemStack(item,
                offer.category == Category.MINERALS ? net.minecraft.world.item.alchemy.Potions.SLOWNESS
                        : net.minecraft.world.item.alchemy.Potions.POISON);
    }

    private static final Set<Item> STANDARD = Set.of(Items.OAK_LOG, Items.SPRUCE_LOG, Items.BIRCH_LOG, Items.DIRT,
            Items.SAND, Items.GRAVEL, Items.STONE, Items.COBBLESTONE, Items.SNOW_BLOCK, Items.BAMBOO, Items.NETHERRACK,
            Items.WHEAT, Items.CARROT, Items.POTATO, Items.BEETROOT, Items.SUGAR_CANE, Items.KELP, Items.SWEET_BERRIES);
    private static final Set<Item> LARGE_VALUE = Set.of(Items.BLUE_ICE, Items.AMETHYST_SHARD, Items.GOLD_INGOT,
            Items.RAW_GOLD, Items.RAW_IRON, Items.HONEYCOMB, Items.PRISMARINE_SHARD, Items.NAUTILUS_SHELL, Items.GLOWSTONE_DUST);
    // No processed merchandise, special books, templates, pottery sherds or artifact items.
    private static final Set<Item> OFFERABLE = Set.of(Items.OAK_LOG, Items.SPRUCE_LOG, Items.BIRCH_LOG, Items.DIRT,
            Items.SAND, Items.GRAVEL, Items.STONE, Items.COBBLESTONE, Items.SNOW_BLOCK, Items.BAMBOO, Items.NETHERRACK,
            Items.WHEAT, Items.CARROT, Items.POTATO, Items.BEETROOT, Items.SUGAR_CANE, Items.KELP, Items.SWEET_BERRIES,
            Items.MANGROVE_LOG, Items.MUD, Items.CLAY, Items.CHERRY_LOG, Items.PINK_PETALS, Items.SANDSTONE, Items.RED_SAND,
            Items.TERRACOTTA, Items.JUNGLE_LOG, Items.COCOA_BEANS, Items.ACACIA_LOG, Items.DARK_OAK_LOG,
            Items.RED_MUSHROOM, Items.BROWN_MUSHROOM, Items.ICE, Items.PACKED_ICE, Items.BLUE_ICE, Items.PUMPKIN,
            Items.CRIMSON_STEM, Items.WARPED_STEM, Items.SOUL_SAND, Items.SOUL_SOIL, Items.BASALT, Items.BLACKSTONE,
            Items.END_STONE, Items.CACTUS, Items.RAW_COPPER, Items.RAW_IRON,
            Items.RAW_GOLD, Items.AMETHYST_SHARD, Items.COAL, Items.HONEYCOMB, Items.PRISMARINE_SHARD,
            Items.NAUTILUS_SHELL, Items.GLOWSTONE_DUST, Items.OBSIDIAN, Items.COBBLED_DEEPSLATE, Items.PODZOL,
            Items.MELON_SLICE, Items.SEAGRASS, Items.DEAD_BUSH, Items.MOSS_BLOCK, Items.GLOW_BERRIES, Items.POINTED_DRIPSTONE,
            Items.BONE, Items.ARROW, Items.STRING, Items.REDSTONE, Items.GUNPOWDER, Items.EMERALD,
            Items.LILY_PAD, Items.SLIME_BALL, Items.SUNFLOWER, Items.CALCITE, Items.QUARTZ, Items.CHORUS_FRUIT);

    static boolean validGoods(Item item) { return OFFERABLE.contains(item); }

    static List<CaravanCargo.Offer> generate(Set<String> products, List<String> regions, int population, RandomSource rng) {
        var common = new ArrayList<Item>();
        var distinct = new ArrayList<Item>();
        products.stream().sorted().map(ResourceLocation::tryParse).filter(id -> id != null && id.getNamespace().equals("minecraft"))
                .map(BuiltInRegistries.ITEM::get).filter(OFFERABLE::contains).distinct()
                .forEach(item -> (STANDARD.contains(item) ? common : distinct).add(item));
        var result = new ArrayList<CaravanCargo.Offer>();
        if (common.isEmpty() && distinct.isEmpty()) return List.of();
        int band = population < 20 ? 0 : population < 50 ? 1 : 2;
        int entries = Math.min(MAX_OFFERS, 1 + band + rng.nextInt(band == 0 ? 2 : 3));
        for (int i = 0; i < entries && !(common.isEmpty() && distinct.isEmpty()); i++) {
            // Keep one approachable lot if local ordinary products exist; give specialty the next slot.
            var pool = i == 0 && !common.isEmpty() ? common
                    : !distinct.isEmpty() && (common.isEmpty() || i == 1 || rng.nextBoolean()) ? distinct : common;
            if (pool.isEmpty()) pool = distinct;
            Item goods = pool.remove(rng.nextInt(pool.size()));
            int grade = STANDARD.contains(goods) ? 0 : LARGE_VALUE.contains(goods) ? 2 : 1;
            if (i > 0 && band > 0 && grade == 0 && rng.nextInt(3) == 0) grade = 1;
            int lots = Math.min(MAX_BATCHES, 1 + band + rng.nextInt(2));
            int amount = switch (grade) {
                case 0 -> 8 + 2 * (band + rng.nextInt(3));
                case 1 -> 8 + 2 * (band + rng.nextInt(4));
                default -> 3 + band + rng.nextInt(4);
            };
            if (i == 0 && grade == 0) amount = 8 + 2 * rng.nextInt(3);
            int base = switch (grade) {
                case 0 -> amount + 3;
                case 1 -> 2 * amount + 12;
                default -> 7 * amount + 12;
            };
            int need = base + rng.nextInt(5) - 2;
            Category category = demand(products, regions, goods, rng);
            result.add(new CaravanCargo.Offer(goods, amount, category, need, lots));
        }
        return List.copyOf(result);
    }

    /**
     * 按来源本季正式季末的真实可供与剩余缺口报价：只提供本地还有可供的物产，
     * 批次数量不超过共享余量，付款类别优先对应仍未被满足的缺口。
     * supply 为 null 时保持旧档案兼容，走原有按物产/群系生成规则。
     */
    static List<CaravanCargo.Offer> generate(Set<String> products, List<String> regions, int population,
                                             RandomSource rng, Map<ForeignEconomy.Good, Integer> supply,
                                             Map<ForeignEconomy.Good, Integer> need) {
        if (supply == null) return generate(products, regions, population, rng);
        TreeMap<ForeignEconomy.Good, List<Item>> byGood = new TreeMap<>();
        if (products != null) {
            products.stream().sorted().map(ResourceLocation::tryParse)
                    .filter(id -> id != null && id.getNamespace().equals("minecraft"))
                    .map(BuiltInRegistries.ITEM::get).filter(OFFERABLE::contains)
                    .forEach(item -> {
                        ForeignEconomy.Good good = ForeignCommerce.goodForItem(item);
                        if (good != null && supply.getOrDefault(good, 0) > 0) {
                            List<Item> items = byGood.computeIfAbsent(good, key -> new ArrayList<>());
                            if (!items.contains(item)) items.add(item);
                        }
                    });
        }
        if (byGood.isEmpty()) return List.of();
        List<ForeignEconomy.Good> pool = new ArrayList<>(byGood.keySet());
        EnumMap<ForeignEconomy.Good, Integer> left = new EnumMap<>(ForeignEconomy.Good.class);
        for (var entry : byGood.entrySet()) left.put(entry.getKey(), Math.max(1, supply.getOrDefault(entry.getKey(), 0)));
        int band = population < 20 ? 0 : population < 50 ? 1 : 2;
        int entries = Math.min(MAX_OFFERS, Math.min(pool.size(), 1 + band + rng.nextInt(band == 0 ? 2 : 3)));
        var result = new ArrayList<CaravanCargo.Offer>();
        for (int i = 0; i < entries && !pool.isEmpty(); i++) {
            ForeignEconomy.Good good = pool.remove(rng.nextInt(pool.size()));
            List<Item> candidates = byGood.get(good);
            Item goods = candidates.get(rng.nextInt(candidates.size()));
            int grade = STANDARD.contains(goods) ? 0 : LARGE_VALUE.contains(goods) ? 2 : 1;
            if (i > 0 && band > 0 && grade == 0 && rng.nextInt(3) == 0) grade = 1;
            int available = Math.max(1, left.getOrDefault(good, 1));
            int wantedLots = Math.min(MAX_BATCHES, 1 + band + rng.nextInt(2));
            int lots = Math.max(1, Math.min(wantedLots, available));
            int desired = switch (grade) {
                case 0 -> 8 + 2 * (band + rng.nextInt(3));
                case 1 -> 8 + 2 * (band + rng.nextInt(4));
                default -> 3 + band + rng.nextInt(4);
            };
            if (i == 0 && grade == 0) desired = 8 + 2 * rng.nextInt(3);
            int amount = Math.max(1, Math.min(Math.min(64, desired), available / lots));
            lots = Math.max(1, Math.min(lots, available / amount));
            int total = amount * lots;
            if (total <= 0) continue;
            left.put(good, Math.max(0, available - total));
            int base = switch (grade) {
                case 0 -> amount + 3;
                case 1 -> 2 * amount + 12;
                default -> 7 * amount + 12;
            };
            int needValue = Math.max(1, Math.min(MAX_NEED, base + rng.nextInt(5) - 2));
            Category category = marketDemand(products, regions, need, goods, rng);
            result.add(new CaravanCargo.Offer(goods, amount, category, needValue, lots));
        }
        return List.copyOf(result);
    }

    private static Category marketDemand(Set<String> products, List<String> regions,
                                         Map<ForeignEconomy.Good, Integer> need, Item goods, RandomSource rng) {
        int[] weight = {0, 0, 0};
        if (need != null) {
            for (ForeignEconomy.Good good : ForeignEconomy.Good.values()) {
                int amount = Math.max(0, need.getOrDefault(good, 0));
                if (amount <= 0) continue;
                Category category = categoryOf(good);
                weight[category.ordinal()] += amount;
            }
        }
        int total = weight[0] + weight[1] + weight[2];
        if (total <= 0) return demand(products, regions, goods, rng);
        int pick = rng.nextInt(total);
        for (Category kind : Category.values()) if ((pick -= weight[kind.ordinal()]) < 0) return kind;
        throw new IllegalStateException("No market barter category");
    }

    private static Category categoryOf(ForeignEconomy.Good good) {
        return switch (good) {
            case FOOD, FODDER -> Category.FOOD;
            case WOOD, STONE, CRAFT, KINDLING -> Category.BUILDING;
            case METAL, IRON, COPPER, GOLD, EMERALD, TROPHY -> Category.MINERALS;
        };
    }

    private static Category demand(Set<String> products, List<String> regions, Item goods, RandomSource rng) {
        int[] weight = {5, 5, 5};
        for (Category kind : Category.values()) {
            long nativeCount = PAYMENTS.get(kind).stream().map(m -> BuiltInRegistries.ITEM.getKey(m.item).toString())
                    .filter(products::contains).count();
            weight[kind.ordinal()] = Math.max(2, weight[kind.ordinal()] - (int) Math.min(3, nativeCount));
        }
        for (String b : regions) {
            if (b.contains("desert") || b.contains("badlands") || b.contains("snow") || b.contains("ice")
                    || b.contains("end_") || b.endsWith(":the_end") || b.contains("nether") || b.contains("crimson_")
                    || b.contains("warped_") || b.contains("soul_sand") || b.contains("basalt_")) weight[0] += 3;
            else if (b.contains("ocean") || b.contains("river") || b.contains("beach")) weight[1] += 3;
            else if (b.contains("plains") || b.contains("meadow")) weight[2] += 2;
            else if (b.contains("jungle") || b.contains("forest") || b.contains("swamp")) weight[1] += 2;
        }
        for (Category kind : Category.values()) if (PAYMENTS.get(kind).stream().anyMatch(m -> m.item == goods))
            weight[kind.ordinal()] = Math.max(1, weight[kind.ordinal()] - 2);
        int pick = rng.nextInt(weight[0] + weight[1] + weight[2]);
        for (Category kind : Category.values()) if ((pick -= weight[kind.ordinal()]) < 0) return kind;
        throw new IllegalStateException("No barter category");
    }

    /** Exact bounded subset sum; excess is the least possible among actively selected pieces. */
    static Plan plan(int need, List<Line> lines) {
        int maxWeight = lines.stream().mapToInt(Line::weight).max().orElse(1);
        int offered = lines.stream().mapToInt(l -> l.selected * l.weight).sum();
        if (offered < need) return new Plan(offered, 0, java.util.Collections.nCopies(lines.size(), 0));
        int limit = need + maxWeight - 1;
        int[][] best = new int[limit + 1][];
        best[0] = new int[lines.size()];
        for (int i = 0; i < lines.size(); i++) {
            Line line = lines.get(i);
            // Descending passes make each handled unit usable only once.
            for (int count = 0; count < Math.min(line.selected, limit / line.weight); count++) {
                for (int v = limit; v >= line.weight; v--) {
                    if (best[v] != null || best[v - line.weight] == null) continue;
                    best[v] = best[v - line.weight].clone();
                    best[v][i]++;
                }
            }
        }
        for (int v = need; v <= limit; v++) if (best[v] != null)
            return new Plan(offered, v, java.util.Arrays.stream(best[v]).boxed().toList());
        throw new IllegalStateException("Unreachable barter threshold");
    }

    static int pieces(int need, int weight) { return Math.max(0, (need + weight - 1) / weight); }
}
