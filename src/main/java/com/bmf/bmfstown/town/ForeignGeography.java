package com.bmf.bmfstown.town;

import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.MobCategory;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 虚拟位置只供同维度的直线距离、方位和群系采样；不是传送目标。 */
record ForeignGeography(String dimension, int x, int z, List<String> biomes, List<String> products) {
    static final int NEAR = 6000;
    static final int FAR = 12000;
    static int centerX(Town town) {
        return (int) Math.floorDiv((long) town.min().getX() + town.max().getX(), 2L);
    }
    static int centerZ(Town town) {
        return (int) Math.floorDiv((long) town.min().getZ() + town.max().getZ(), 2L);
    }
    long distanceSquared(int otherX, int otherZ) {
        long dx = (long) x - otherX;
        long dz = (long) z - otherZ;
        return dx * dx + dz * dz;
    }
    long distanceSquared(Town host) {
        return distanceSquared(centerX(host), centerZ(host));
    }
    boolean visible(Town host, boolean extended) {
        int radius = extended ? FAR : NEAR;
        return dimension.equals(host.dimension()) && distanceSquared(host) <= (long) radius * radius;
    }

    /** 不读 Level#getBiome、方块、高度图或结构。采样不修改远处的区块状态。 */
    static ForeignGeography sample(ServerLevel level, int x, int z) {
        var source = level.getChunkSource();
        var biomes = source.getGenerator().getBiomeSource();
        var sampler = source.randomState().sampler();
        Set<String> found = new LinkedHashSet<>();
        Set<String> goods = new LinkedHashSet<>();
        for (int[] offset : new int[][] {{0, 0}, {-128, 0}, {128, 0}, {0, -128}, {0, 128}}) {
            var biome = biomes.getNoiseBiome(QuartPos.fromBlock(x + offset[0]),
                    QuartPos.fromBlock(level.getSeaLevel() + 1), QuartPos.fromBlock(z + offset[1]), sampler);
            ResourceLocation id = biome.unwrapKey().map(key -> key.location()).orElse(null);
            if (id == null || !"minecraft".equals(id.getNamespace()) || !found.add(id.toString())) continue;
            for (var spawn : biome.value().getMobSettings().getMobs(MobCategory.CREATURE).unwrap()) {
                var type = BuiltInRegistries.ENTITY_TYPE.getKey(spawn.type);
                if ("minecraft".equals(type.getNamespace())) goods.add(type.toString());
            }
            materials(id.getPath(), goods);
        }
        return new ForeignGeography(level.dimension().location().toString(), x, z,
                List.copyOf(found), List.copyOf(goods));
    }

    // 群系提供物产线索，不断言远处的某个方块存在，更不生成库存。
    private static void materials(String biome, Set<String> goods) {
        String[] blocks = switch (biome) {
            case "mangrove_swamp" -> new String[]{"mangrove_log", "mud"};
            case "swamp" -> new String[]{"oak_log", "clay"};
            case "cherry_grove" -> new String[]{"cherry_log", "pink_petals"};
            case "desert", "beach" -> new String[]{"sand", "sandstone"};
            case "badlands", "eroded_badlands", "wooded_badlands" -> new String[]{"red_sand", "terracotta"};
            case "jungle", "bamboo_jungle", "sparse_jungle" -> new String[]{"jungle_log", "bamboo"};
            case "savanna", "savanna_plateau", "windswept_savanna" -> new String[]{"acacia_log", "stone"};
            case "taiga", "snowy_taiga", "old_growth_pine_taiga", "old_growth_spruce_taiga", "grove" ->
                    new String[]{"spruce_log", "stone"};
            case "birch_forest", "old_growth_birch_forest" -> new String[]{"birch_log", "dirt"};
            case "dark_forest" -> new String[]{"dark_oak_log", "red_mushroom"};
            case "forest", "flower_forest" -> new String[]{"oak_log", "birch_log"};
            case "plains", "sunflower_plains", "meadow", "windswept_forest" -> new String[]{"oak_log", "dirt"};
            case "snowy_slopes", "snowy_plains", "ice_spikes", "frozen_peaks" -> new String[]{"snow_block", "ice"};
            case "crimson_forest" -> new String[]{"crimson_stem", "netherrack"};
            case "warped_forest" -> new String[]{"warped_stem", "netherrack"};
            case "soul_sand_valley" -> new String[]{"soul_sand", "soul_soil"};
            case "basalt_deltas" -> new String[]{"basalt", "blackstone"};
            case "nether_wastes" -> new String[]{"netherrack"};
            case "end_midlands", "end_highlands", "end_barrens", "small_end_islands", "the_end" -> new String[]{"end_stone"};
            case "the_void" -> new String[]{};
            default -> biome.contains("ocean") || biome.contains("river")
                    ? new String[]{"sand", "gravel"} : new String[]{"stone"};
        };
        for (String block : blocks) goods.add("minecraft:" + block);
    }
}
