package com.bmf.bmfstown.trade;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
        return PAYMENTS.get(offer.category).stream().filter(m -> m.item != offer.item).toList();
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
