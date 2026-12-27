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
public record ForeignGeography(String dimension, int x, int z, List<String> biomes, List<String> products,
                               List<ForeignHabitat.Point> samples) {
    public ForeignGeography(String dimension, int x, int z, List<String> biomes, List<String> products) {
        this(dimension, x, z, biomes, products, List.of());
    }
    static final int NEAR = 6000;
    static final int FAR = 12000;
    // 新镇和旧镇都从已知群系补齐原生物产；沿用原采样得到的动物和物产，不重采区块。
    // products 只记录自然来源（种子群系的原生动物/野生材料），村庄市场机会另由
    // ForeignVillageMarkets 保存，避免把交易来的作物误当成本地农业或畜牧禀赋。
    public ForeignGeography {
        samples = samples == null ? List.of() : List.copyOf(samples);
        biomes = List.copyOf(biomes);
        var observed = new LinkedHashSet<String>();
        var expected = new LinkedHashSet<String>();
        for (var point : samples) {
            observed.add(point.biome());
            expected.addAll(point.resources());
        }
        if (!expected.equals(new LinkedHashSet<>(products))) samples = List.of();
        if (!observed.equals(new LinkedHashSet<>(biomes))) samples = List.of();
        Set<String> goods = new LinkedHashSet<>(products);
        for (String biome : biomes) {
            if (samples.isEmpty() && biome.startsWith("minecraft:")) materials(biome.substring("minecraft:".length()), goods);
        }
        products = List.copyOf(goods);
    }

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
        return visible(host.dimension(), centerX(host), centerZ(host), extended);
    }
    boolean visible(String dimension, int x, int z, boolean extended) {
        int radius = extended ? FAR : NEAR;
        return this.dimension.equals(dimension) && distanceSquared(x, z) <= (long) radius * radius;
    }

    /** 自然物产（种子群系可证实的动物、野生材料与稳定常见怪物特产），不含村庄市场机会。 */
    public List<String> naturalProducts() {
        return products;
    }

    /** 其中仅来自群系稳定常见怪物掉落的地方特产机会；不代表农业、畜牧或矿产禀赋。 */
    public List<String> specialtyProducts() {
        List<String> special = new java.util.ArrayList<>();
        for (String product : products) {
            if (product != null && STABLE_DROP_IDS.contains(product)) special.add(product);
        }
        return List.copyOf(special);
    }

    /** 常见怪物稳定掉落映射；刻意排除僵尸等稀少农作物/矿物掉落。 */
    public static List<String> stableMonsterDrops(String entityPath) {
        if (entityPath == null) return List.of();
        String path = entityPath.trim().toLowerCase(java.util.Locale.ROOT);
        int colon = path.indexOf(':');
        if (colon >= 0) path = path.substring(colon + 1);
        return COMMON_MONSTER_DROPS.getOrDefault(path, List.of());
    }

    /** 没有任何可识别的原版群系线索：未知，不得据此判定为贫瘠。 */
    public boolean unknown() {
        boolean recognized = false;
        for (String biome : biomes) {
            if (biome == null || !biome.startsWith("minecraft:")) continue;
            String path = biome.substring("minecraft:".length());
            if (path.equals("the_void")) continue;
            recognized = true;
            break;
        }
        return !recognized;
    }

    public boolean known() {
        return !unknown();
    }

    /** 已识别群系且确实没有可列出的自然物产；未知群系不落入此判定。 */
    public boolean barren() {
        return known() && products.isEmpty();
    }

    /** 用生成器查询基础地形。采样不修改远处区块状态，也不加载区块。 */
    static ForeignGeography sample(ServerLevel level, int x, int z) {
        var source = level.getChunkSource();
        return sample(level, source.getGenerator(), source.randomState(), level.getSeed(), x, z);
    }

    static ForeignGeography sample(ServerLevel level, net.minecraft.world.level.chunk.ChunkGenerator generator,
                                   net.minecraft.world.level.levelgen.RandomState state, long seed, int x, int z) {
        var biomes = generator.getBiomeSource();
        var sampler = state.sampler();
        Set<String> found = new LinkedHashSet<>();
        Set<String> goods = new LinkedHashSet<>();
        var points = new java.util.ArrayList<ForeignHabitat.Point>();
        for (int[] offset : new int[][] {{0, 0}, {-128, 0}, {128, 0}, {0, -128}, {0, 128}}) {
            int px = x + offset[0], pz = z + offset[1];
            int y = generator.getBaseHeight(px, pz,
                    net.minecraft.world.level.levelgen.Heightmap.Types.OCEAN_FLOOR_WG, level, state) - 1;
            int qx = QuartPos.fromBlock(px), qz = QuartPos.fromBlock(pz);
            var biome = biomes.getNoiseBiome(qx, QuartPos.fromBlock(y), qz, sampler);
            ResourceLocation id = biome.unwrapKey().map(key -> key.location()).orElse(null);
            if (id == null || !"minecraft".equals(id.getNamespace())) continue;
            found.add(id.toString());
            // 海底高度和液面分开，淹没的采样点不能同时当牧场。
            boolean submerged = level.dimension() == net.minecraft.world.level.Level.OVERWORLD
                    && generator.getBaseHeight(px, pz, net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE_WG,
                    level, state) > y + 1;
            var local = new LinkedHashSet<String>();
            materials(id.getPath(), local);
            local.removeAll(List.of("minecraft:raw_gold", "minecraft:raw_iron", "minecraft:coal"));
            if (submerged) local.removeIf(item -> item.endsWith("_log") || item.equals("minecraft:apple")
                    || item.equals("minecraft:sweet_berries") || item.equals("minecraft:pumpkin")
                    || item.equals("minecraft:melon_slice") || item.equals("minecraft:cactus"));
            else local.remove("minecraft:kelp");
            var enemies = new LinkedHashSet<String>();
            for (var category : new MobCategory[]{MobCategory.CREATURE, MobCategory.WATER_CREATURE,
                    MobCategory.WATER_AMBIENT, MobCategory.AXOLOTLS, MobCategory.MONSTER}) {
                for (var spawn : biome.value().getMobSettings().getMobs(category).unwrap()) {
                    var type = BuiltInRegistries.ENTITY_TYPE.getKey(spawn.type);
                    if (!"minecraft".equals(type.getNamespace())) continue;
                    if (category == MobCategory.MONSTER) {
                        if (submerged && !type.getPath().equals("drowned") && !type.getPath().equals("guardian")) continue;
                        if (!submerged && type.getPath().equals("drowned")) continue;
                        enemies.add(type.getPath());
                    } else {
                        if (category == MobCategory.CREATURE && submerged) continue;
                        if (category != MobCategory.CREATURE && !submerged) continue;
                        local.add(type.toString());
                    }
                }
            }
            var underground = biomes.getNoiseBiome(qx, QuartPos.fromBlock(Math.min(48, y - 1)), qz, sampler);
            if (!submerged && ForeignHabitat.hasGrass(biome.value())) {
                local.add("minecraft:wheat_seeds");
                local.add("minecraft:wheat");
            }
            var deep = biomes.getNoiseBiome(qx, QuartPos.fromBlock(Math.min(16, y - 1)), qz, sampler);
            boolean slimeChunk = net.minecraft.world.level.levelgen.WorldgenRandom.seedSlimeChunk(
                    px >> 4, pz >> 4, seed, 987234911L).nextInt(10) == 0
                    && deep.value().getMobSettings().getMobs(MobCategory.MONSTER).unwrap().stream()
                    .anyMatch(spawn -> spawn.type == net.minecraft.world.entity.EntityType.SLIME);
            if (submerged && slimeChunk) enemies.add("slime");
            var ores = ForeignHabitat.ores(biome.value(), underground.value(), y);
            local.addAll(ores);
            goods.addAll(local);
            points.add(new ForeignHabitat.Point(id.toString(), y, List.copyOf(local), List.copyOf(enemies),
                    ForeignHabitat.feature(underground.value(), "ore_copper_large"),
                    y > 32 && ForeignHabitat.feature(biome.value(), "ore_gold_extra"),
                    !submerged && biome.is(net.minecraft.tags.BiomeTags.ALLOWS_SURFACE_SLIME_SPAWNS), slimeChunk));
        }
        return new ForeignGeography(level.dimension().location().toString(), x, z,
                List.copyOf(found), List.copyOf(goods), points);
    }

    // 只列稳定、常见且不冒充食物/农作物的掉落；僵尸的胡萝卜、马铃薯、铁锭等稀少掉落不在此列。
    private static final java.util.Map<String, List<String>> COMMON_MONSTER_DROPS = java.util.Map.ofEntries(
            java.util.Map.entry("zombie", List.of("minecraft:rotten_flesh")),
            java.util.Map.entry("husk", List.of("minecraft:rotten_flesh")),
            java.util.Map.entry("drowned", List.of("minecraft:rotten_flesh")),
            java.util.Map.entry("zombie_villager", List.of("minecraft:rotten_flesh")),
            java.util.Map.entry("zoglin", List.of("minecraft:rotten_flesh")),
            java.util.Map.entry("skeleton", List.of("minecraft:bone", "minecraft:arrow")),
            java.util.Map.entry("stray", List.of("minecraft:bone", "minecraft:arrow")),
            java.util.Map.entry("bogged", List.of("minecraft:bone", "minecraft:arrow")),
            java.util.Map.entry("wither_skeleton", List.of("minecraft:bone")),
            java.util.Map.entry("creeper", List.of("minecraft:gunpowder")),
            java.util.Map.entry("spider", List.of("minecraft:string")),
            java.util.Map.entry("cave_spider", List.of("minecraft:string")),
            java.util.Map.entry("enderman", List.of("minecraft:ender_pearl")),
            java.util.Map.entry("slime", List.of("minecraft:slime_ball")),
            java.util.Map.entry("magma_cube", List.of("minecraft:magma_cream")),
            java.util.Map.entry("blaze", List.of("minecraft:blaze_rod")),
            java.util.Map.entry("ghast", List.of("minecraft:ghast_tear", "minecraft:gunpowder")),
            java.util.Map.entry("guardian", List.of("minecraft:prismarine_shard", "minecraft:prismarine_crystals")),
            java.util.Map.entry("elder_guardian", List.of("minecraft:prismarine_shard", "minecraft:prismarine_crystals")),
            java.util.Map.entry("phantom", List.of("minecraft:phantom_membrane")),
            java.util.Map.entry("shulker", List.of("minecraft:shulker_shell")));
    private static final Set<String> STABLE_DROP_IDS = COMMON_MONSTER_DROPS.values().stream()
            .flatMap(List::stream).collect(java.util.stream.Collectors.toUnmodifiableSet());

    // 群系提供自然物产线索，不断言远处的某个方块存在，更不生成库存；农作物由活跃村庄
    // 市场机会另行表达，这里不凭僵尸掉落或猜测写入农业/畜牧。
    private static void materials(String biome, Set<String> goods) {
        String[] resources = switch (biome) {
            case "mangrove_swamp" -> new String[]{"mangrove_log", "mud", "clay"};
            case "swamp" -> new String[]{"oak_log", "clay", "lily_pad"};
            case "cherry_grove" -> new String[]{"cherry_log", "pink_petals"};
            case "desert" -> new String[]{"sand", "sandstone", "cactus"};
            case "beach", "snowy_beach" -> new String[]{"sand", "sandstone", "gravel"};
            case "badlands", "eroded_badlands", "wooded_badlands" ->
                    new String[]{"red_sand", "terracotta", "raw_gold"};
            case "jungle", "bamboo_jungle", "sparse_jungle" ->
                    new String[]{"jungle_log", "bamboo", "cocoa_beans", "melon_slice"};
            case "savanna", "savanna_plateau", "windswept_savanna" -> new String[]{"acacia_log", "stone"};
            case "taiga", "snowy_taiga" -> new String[]{"spruce_log", "stone", "sweet_berries"};
            case "old_growth_pine_taiga", "old_growth_spruce_taiga" ->
                    new String[]{"spruce_log", "stone", "sweet_berries", "podzol"};
            case "grove" -> new String[]{"spruce_log", "stone", "snow_block"};
            case "birch_forest", "old_growth_birch_forest" -> new String[]{"birch_log", "dirt"};
            case "dark_forest" -> new String[]{"dark_oak_log", "red_mushroom", "brown_mushroom", "apple"};
            case "mushroom_fields" -> new String[]{"red_mushroom", "brown_mushroom"};
            case "forest", "flower_forest" -> new String[]{"oak_log", "birch_log", "apple"};
            case "plains", "meadow" -> new String[]{"oak_log", "dirt", "pumpkin"};
            case "sunflower_plains" -> new String[]{"oak_log", "dirt", "sunflower", "pumpkin"};
            case "windswept_forest" -> new String[]{"oak_log", "dirt", "spruce_log"};
            case "snowy_slopes", "snowy_plains" -> new String[]{"snow_block", "ice"};
            case "ice_spikes", "frozen_peaks" -> new String[]{"snow_block", "ice", "packed_ice"};
            case "windswept_gravelly_hills", "stony_shore" -> new String[]{"stone", "gravel", "coal"};
            case "windswept_hills", "jagged_peaks" -> new String[]{"stone", "coal", "raw_iron"};
            case "stony_peaks" -> new String[]{"stone", "raw_iron", "calcite"};
            case "lush_caves" -> new String[]{"stone", "moss_block", "glow_berries", "clay"};
            case "dripstone_caves" -> new String[]{"stone", "pointed_dripstone"};
            case "deep_dark" -> new String[]{"stone"};
            case "river" -> new String[]{"sand", "gravel", "sugar_cane", "clay"};
            case "frozen_river" -> new String[]{"sand", "gravel", "ice"};
            case "frozen_ocean", "deep_frozen_ocean" -> new String[]{"sand", "gravel", "packed_ice"};
            case "warm_ocean" -> new String[]{"sand", "gravel"};
            case "ocean", "deep_ocean", "cold_ocean", "deep_cold_ocean", "lukewarm_ocean",
                    "deep_lukewarm_ocean" -> new String[]{"sand", "gravel", "kelp"};
            case "crimson_forest" -> new String[]{"crimson_stem", "netherrack", "glowstone_dust"};
            case "warped_forest" -> new String[]{"warped_stem", "netherrack", "glowstone_dust"};
            case "soul_sand_valley" -> new String[]{"soul_sand", "soul_soil", "basalt"};
            case "basalt_deltas" -> new String[]{"basalt", "blackstone"};
            case "nether_wastes" -> new String[]{"netherrack", "quartz", "glowstone_dust"};
            case "end_highlands" -> new String[]{"end_stone", "chorus_fruit"};
            case "end_midlands", "end_barrens", "small_end_islands", "the_end" -> new String[]{"end_stone"};
            default -> new String[]{};
        };
        for (String resource : resources) goods.add("minecraft:" + resource);
    }
}
