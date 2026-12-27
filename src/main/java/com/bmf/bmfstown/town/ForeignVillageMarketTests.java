package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.StringTag;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/** 2B-D：村庄市场真实证据、有限补缺支付与群系怪物特产边界。 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ForeignVillageMarketTests {
    private static final String TEMPLATE = "smoketests.empty3x3x3";

    private static ForeignEconomy.SeasonInput input(long season, long seed) {
        var in = new ForeignEconomy.SeasonInput();
        in.season = season;
        in.seed = seed;
        in.allowExternalFounding = false;
        in.allowInternalConflict = false;
        return in;
    }

    private static CompoundTag root(long structureDay, long workDay, long sellerDay, long farmDay,
                                    long allocatedDay, UUID place, List<String> professions,
                                    List<String> sellable, List<String> farmed) {
        CompoundTag root = new CompoundTag();
        CompoundTag markets = new CompoundTag();
        markets.putInt("Version", 1);
        ListTag rows = new ListTag();
        CompoundTag row = new CompoundTag();
        row.putString("Key", "minecraft:overworld|0,0|minecraft:village_plains");
        row.putString("Dimension", "minecraft:overworld");
        row.putString("Structure", "minecraft:village_plains");
        row.putInt("ChunkX", 0);
        row.putInt("ChunkZ", 0);
        row.putInt("MinX", 0);
        row.putInt("MinY", 60);
        row.putInt("MinZ", 0);
        row.putInt("MaxX", 4);
        row.putInt("MaxY", 64);
        row.putInt("MaxZ", 4);
        row.putLong("StructureDay", structureDay);
        row.putLong("WorkDay", workDay);
        row.putInt("Workers", 1);
        row.putLong("SellerDay", sellerDay);
        row.putLong("FarmDay", farmDay);
        ListTag prof = new ListTag();
        for (String value : professions) prof.add(StringTag.valueOf(value));
        row.put("Professions", prof);
        ListTag sell = new ListTag();
        for (String value : sellable) sell.add(StringTag.valueOf(value));
        row.put("Sellable", sell);
        ListTag farm = new ListTag();
        for (String value : farmed) farm.add(StringTag.valueOf(value));
        row.put("Farmed", farm);
        row.putLong("AllocatedDay", allocatedDay);
        row.putUUID("AllocatedPlace", place);
        rows.add(row);
        markets.put("Villages", rows);
        root.put("VillageMarkets", markets);
        return root;
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public static void villageGoodsRequireActualEvidenceAndExpire(GameTestHelper h) {
        UUID place = new UUID(0x5000L, 0x6000L);
        ForeignVillageMarkets markets = new ForeignVillageMarkets();
        markets.read(root(100, 100, 100, 100, 100, place,
                List.of("minecraft:farmer", "minecraft:toolsmith"),
                List.of("minecraft:bread"), List.of("minecraft:wheat")));
        var goods = markets.marketOpportunities(100).get(place);
        h.assertTrue(goods != null && goods.containsAll(Set.of("minecraft:bread", "minecraft:wheat")),
                "实际可售与田地证据未进入市场机会: " + goods);
        h.assertTrue(!goods.contains("minecraft:emerald") && !goods.contains("minecraft:iron_ingot")
                        && !goods.contains("minecraft:carrot"),
                "职业/结构猜测或村民收购物被当成了销售: " + goods);

        // 只有职业没有可售或田地证据：结构猜测不得供货。
        ForeignVillageMarkets guessed = new ForeignVillageMarkets();
        guessed.read(root(100, 100, 100, 100, 100, place,
                List.of("minecraft:farmer", "minecraft:toolsmith"), List.of(), List.of()));
        h.assertTrue(guessed.marketOpportunities(100).isEmpty(), "空职业/结构猜测产生了供货");

        // 结构与工作仍新鲜，但货物证据超过 TTL：不再供货。
        ForeignVillageMarkets expired = new ForeignVillageMarkets();
        expired.read(root(200, 200, 100, 100, 200, place,
                List.of("minecraft:farmer"), List.of("minecraft:bread"), List.of("minecraft:wheat")));
        h.assertTrue(expired.activeVillages(200) == 1 && expired.marketOpportunities(200).isEmpty(),
                "过期市场证据仍供货或活跃证据被误判");

        h.assertTrue(ForeignVillageMarkets.marketGoods("minecraft:village_plains",
                        List.of("minecraft:farmer", "minecraft:toolsmith")).isEmpty(),
                "静态市场货物仍按职业反推销售");
        h.assertTrue(ForeignVillageMarkets.marketGoods("minecraft:village_plains",
                        List.of("minecraft:bread"), List.of("minecraft:wheat"))
                        .equals(List.of("minecraft:bread", "minecraft:wheat")),
                "静态市场货物未按真实证据汇总");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public static void limitedShortageReliefRequiresPaymentAndIsTemporary(GameTestHelper h) {
        UUID marketTown = new UUID(0x5001L, 0x6001L);
        UUID baselineTown = new UUID(0x5002L, 0x6002L);
        UUID poorTown = new UUID(0x5003L, 0x6003L);

        ForeignEconomy.WorldState withMarket = new ForeignEconomy.WorldState();
        var town = ForeignEconomy.addTown(withMarket, marketTown, "minecraft:overworld", 0, 0,
                List.of("minecraft:stone"), List.of(), 20, 0, false);
        var in = input(0, 7);
        in.addVillageMarket(marketTown, List.of("minecraft:wheat"));
        var out = ForeignEconomy.advance(withMarket, in);

        ForeignEconomy.WorldState baseline = new ForeignEconomy.WorldState();
        ForeignEconomy.addTown(baseline, baselineTown, "minecraft:overworld", 0, 0,
                List.of("minecraft:stone"), List.of(), 20, 0, false);
        var baseOut = ForeignEconomy.advance(baseline, input(0, 7));

        int baseNeed = baseOut.towns.getFirst().need().get(ForeignEconomy.Good.FOOD);
        int need = out.towns.getFirst().need().get(ForeignEconomy.Good.FOOD);
        int baseStone = baseOut.remainingSupplyFor(baselineTown).get(ForeignEconomy.Good.STONE);
        int stone = out.remainingSupplyFor(marketTown).get(ForeignEconomy.Good.STONE);
        h.assertTrue(baseNeed == 4 && need == 2 && out.remainingNeedFor(marketTown)
                        .get(ForeignEconomy.Good.FOOD) == 2,
                "村庄市场未只作有限补缺: " + baseNeed + " -> " + need);
        h.assertTrue(baseStone > stone && out.remainingSupplyFor(marketTown)
                        .get(ForeignEconomy.Good.FOOD) == 0,
                "补缺缺少对应支付或把补入货物当成本地可外销: " + baseStone + "/" + stone);
        h.assertTrue(town.products.equals(List.of("minecraft:stone")),
                "村庄市场永久改写了本地物产");
        boolean paid = out.events.stream().anyMatch(e -> e.type() == ForeignEconomy.EventType.GOODS_LOST
                && "village_market_payment".equals(e.key()) && marketTown.equals(e.town())
                && e.good() == ForeignEconomy.Good.STONE && e.amount() == 2);
        boolean relief = out.events.stream().anyMatch(e -> e.type() == ForeignEconomy.EventType.GOODS_GAINED
                && "village_market".equals(e.key()) && marketTown.equals(e.town())
                && e.good() == ForeignEconomy.Good.FOOD && e.amount() == 2);
        h.assertTrue(paid && relief, "有限补缺缺少支付或去向记录");

        // 下一季不再提供市场机会：仍缺食物，支付货物恢复为本地可外销，未永久赋予生产。
        var next = ForeignEconomy.advance(withMarket, input(1, 8));
        h.assertTrue(next.towns.getFirst().need().get(ForeignEconomy.Good.FOOD) == 4
                        && next.remainingSupplyFor(marketTown).get(ForeignEconomy.Good.STONE) == baseStone
                        && town.products.equals(List.of("minecraft:stone")),
                "村庄补缺跨季变成永久本地生产或支付未恢复");

        // 没有可支付余量的城镇不能白拿；未知货物也不改变供需。
        ForeignEconomy.WorldState poor = new ForeignEconomy.WorldState();
        ForeignEconomy.addTown(poor, poorTown, "minecraft:overworld", 0, 0,
                List.of(), List.of(), 20, 0, false);
        var poorIn = input(0, 7);
        poorIn.addVillageMarket(poorTown, List.of("minecraft:wheat", "custom:mystery"));
        var poorOut = ForeignEconomy.advance(poor, poorIn);
        h.assertTrue(poorOut.towns.getFirst().need().get(ForeignEconomy.Good.FOOD) == 4
                        && poorOut.events.stream().noneMatch(e -> "village_market".equals(e.key())),
                "无支付或未知货物仍获得了免费补缺");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public static void monsterDropsAreSpecialtyNotAgriculture(GameTestHelper h) {
        h.assertTrue(ForeignGeography.stableMonsterDrops("zombie").equals(List.of("minecraft:rotten_flesh"))
                        && ForeignGeography.stableMonsterDrops("creeper").contains("minecraft:gunpowder")
                        && ForeignGeography.stableMonsterDrops("farmer").isEmpty(),
                "常见怪物稳定掉落映射异常或包含了非怪物");
        h.assertTrue(!ForeignGeography.stableMonsterDrops("zombie").contains("minecraft:carrot")
                        && !ForeignGeography.stableMonsterDrops("zombie").contains("minecraft:potato")
                        && !ForeignGeography.stableMonsterDrops("zombie").contains("minecraft:iron_ingot")
                        && ForeignEconomy.classify("minecraft:rotten_flesh") == null,
                "怪物稀少掉落被推导成农业/矿产或食物");

        var geo = new ForeignGeography("minecraft:overworld", 0, 0,
                List.of("minecraft:plains"), List.of("minecraft:rotten_flesh", "minecraft:bone"));
        h.assertTrue(geo.specialtyProducts().containsAll(List.of("minecraft:rotten_flesh", "minecraft:bone"))
                        && !geo.specialtyProducts().contains("minecraft:pumpkin")
                        && geo.products().equals(geo.naturalProducts()),
                "怪物特产与农业/自然物产混淆");
        var unknown = new ForeignGeography("minecraft:overworld", 0, 0, List.of("custom:desert"), List.of());
        h.assertTrue(unknown.unknown() && !unknown.barren() && unknown.products().isEmpty(),
                "未知未探索地理被惩罚或凭空补货");
        h.succeed();
    }

    private static ForeignHabitat.Point point(boolean plains) {
        return new ForeignHabitat.Point(plains ? "minecraft:plains" : "minecraft:desert", 65,
                plains ? List.of("minecraft:cow", "minecraft:wheat", "minecraft:oak_log")
                        : List.of("minecraft:rabbit"), List.of("husk"), false, false, false, false);
    }

    private static ForeignGeography landscape(int plains) {
        var samples = java.util.stream.IntStream.range(0, 5).mapToObj(i -> point(i < plains)).toList();
        return new ForeignGeography("minecraft:overworld", 0, 0,
                samples.stream().map(ForeignHabitat.Point::biome).distinct().toList(),
                samples.stream().flatMap(p -> p.resources().stream()).distinct().toList(), samples);
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public static void localFoodAndImportBoundaries(GameTestHelper h) {
        h.assertTrue(ForeignVisitsData.archivedName(new CompoundTag(), h.getLevel().registryAccess()) == null,
                "blank name blocked publication");
        var rich = ForeignHabitat.evaluate(landscape(5));
        var mixed = ForeignHabitat.evaluate(landscape(1));
        var dry = ForeignHabitat.evaluate(landscape(0));
        h.assertTrue(rich.food(true) > mixed.food(true) && mixed.food(true) > dry.food(true)
                && dry.food(true) == 5 && dry.herds() == 0, "coverage, rabbit or herd");
        h.assertTrue(!ForeignHabitat.feed("cow", List.of("minecraft:carrot"))
                && ForeignHabitat.feed("cow", List.of("minecraft:wheat"))
                && !ForeignHabitat.feed("pig", List.of("minecraft:wheat")), "wrong feed");
        h.assertTrue(ForeignHabitat.evaluate(new ForeignGeography("minecraft:overworld", 1, 1,
                List.of("minecraft:plains"), List.of())) == null, "legacy coverage invented");
        var world = new ForeignEconomy.WorldState();
        var id = new java.util.UUID(7, 3);
        var town = ForeignEconomy.addTown(world, id, "minecraft:overworld", 0, 0,
                landscape(0).products(), List.of("farming"), 100, 0, false);
        town.habitat = dry;
        var input = new ForeignEconomy.SeasonInput();
        input.season = world.nextSeason;
        var result = ForeignEconomy.advance(world, input);
        h.assertTrue(result.applied && town.shortage.getOrDefault(ForeignEconomy.Good.FOOD, 0) > 0,
                "wild rabbit fed a whole town");
        var defended = new ForeignEconomy.TownState();
        defended.id = id;
        defended.population = town.population = 500;
        defended.recovery = town.recovery = 100;
        defended.habitat = dry;
        defended.professions.add("warrior");
        town.casualties = town.encounters = 0;
        town.survivors.clear();
        for (int season = 0; season < 400; season++) {
            ForeignEconomy.encounter(town, 1, season);
            ForeignEconomy.encounter(defended, 1, season);
        }
        h.assertTrue(town.casualties > defended.casualties && !defended.survivors.isEmpty() && town.encounters == defended.encounters,
                "defence " + town.casualties + "/" + defended.casualties + " survivors " + defended.survivors.size());
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void animalEvidenceAndSeasonalSlimeConditions(GameTestHelper h) {
        var place = UUID.randomUUID();
        for (int count : new int[]{1, 2}) for (String crop : List.of("minecraft:wheat", "minecraft:carrot")) {
            var data = root(100, 100, 100, 100, 100, place, List.of("minecraft:farmer"), List.of(), List.of(crop));
            var village = data.getCompound("VillageMarkets").getList("Villages", Tag.TAG_COMPOUND).getCompound(0);
            village.putString("Structure", "minecraft:village_desert");
            village.putLong("HerdDay", 100);
            var herds = new CompoundTag();
            herds.putInt("cow", count);
            herds.putInt("goat", count);
            village.put("Herds", herds);
            var market = new ForeignVillageMarkets();
            market.read(data);
            var saved = new CompoundTag();
            market.write(saved);
            market.read(saved);
            var goods = market.goodsFor(place, 100);
            h.assertTrue(goods.contains("minecraft:cow") == (count == 2 && crop.endsWith("wheat"))
                    && !goods.contains("minecraft:goat") && !goods.contains("minecraft:mutton"), "herd or feed");
        }
        var draw = new java.util.SplittableRandom(7);
        int hits = 0;
        for (int i = 0; i < 200; i++) {
            if (ForeignHabitat.surfaceSlime(65, 0, 1, draw)) hits++;
            h.assertTrue(!ForeignHabitat.surfaceSlime(65, 0, 0, draw)
                    && !ForeignHabitat.surfaceSlime(65, 8, 1, draw)
                    && !ForeignHabitat.surfaceSlime(50, 0, 1, draw)
                    && !ForeignHabitat.surfaceSlime(70, 0, 1, draw), "surface slime");
        }
        h.assertTrue(hits > 0 && hits < 200, "no conditional spawn");
        h.succeed();
    }

    private static ForeignHabitat habitat(String biome, int height, List<String> resources,
                                            boolean copper, boolean gold) {
        var pt = new ForeignHabitat.Point("minecraft:" + biome, height, resources, List.of(), copper, gold, false, false);
        return ForeignHabitat.evaluate(new ForeignGeography("minecraft:overworld", 0, 0,
                List.of(pt.biome()), resources, java.util.Collections.nCopies(5, pt)));
    }

    @GameTest(template = TEMPLATE)
    public static void oreSourcesToolsAndFoodGrades(GameTestHelper h) {
        var registry = h.getLevel().registryAccess().registryOrThrow(net.minecraft.core.registries.Registries.BIOME);
        var plains = registry.getOrThrow(net.minecraft.world.level.biome.Biomes.PLAINS);
        var badlands = registry.getOrThrow(net.minecraft.world.level.biome.Biomes.BADLANDS);
        var peaks = registry.getOrThrow(net.minecraft.world.level.biome.Biomes.JAGGED_PEAKS);
        var cave = registry.getOrThrow(net.minecraft.world.level.biome.Biomes.DRIPSTONE_CAVES);
        h.assertTrue(ForeignHabitat.hasGrass(plains)
                && ForeignHabitat.hasGrass(registry.getOrThrow(net.minecraft.world.level.biome.Biomes.SAVANNA))
                && ForeignHabitat.hasGrass(registry.getOrThrow(net.minecraft.world.level.biome.Biomes.TAIGA))
                && !ForeignHabitat.hasGrass(registry.getOrThrow(net.minecraft.world.level.biome.Biomes.DESERT)),
                "grass generation mistaken for desert farming");
        var normal = habitat("plains", 65, ForeignHabitat.ores(plains, plains, 65), false, false);
        var high = habitat("jagged_peaks", 170, ForeignHabitat.ores(peaks, plains, 170), false, false);
        var gold = habitat("badlands", 86, ForeignHabitat.ores(badlands, plains, 86),
                false, ForeignHabitat.feature(badlands, "ore_gold_extra"));
        var copper = habitat("plains", 65, ForeignHabitat.ores(plains, cave, 65),
                ForeignHabitat.feature(cave, "ore_copper_large"), false);
        h.assertTrue(high.iron() > normal.iron() && high.coal() > normal.coal()
                && high.emerald() > 0 && normal.emerald() == 0 && copper.copper() > normal.copper(),
                "vertical bands or underground features");
        h.assertTrue(gold.yieldFor(ForeignEconomy.Good.GOLD, false, false, 100) == 0
                && gold.yieldFor(ForeignEconomy.Good.GOLD, false, true, 100)
                > normal.yieldFor(ForeignEconomy.Good.GOLD, false, true, 100), "gold extraction");
        var goat = habitat("jagged_peaks", 140, List.of("minecraft:goat", "minecraft:coal",
                "minecraft:raw_iron"), false, false);
        var island = habitat("mushroom_fields", 66, List.of("minecraft:mooshroom"), false, false);
        var bowl = habitat("mushroom_fields", 66, List.of("minecraft:mooshroom", "minecraft:oak_log"), false, false);
        h.assertTrue(goat.food(true) == 0 && goat.milk(true) && !goat.milk(false)
                && !island.milk(true) && island.food(false) < bowl.food(false) && island.danger() == 0,
                "milk, meat or bowl conditions");
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void importsCannotRewriteBiomeAfterReload(GameTestHelper h) {
        var geo = landscape(0);
        var id = UUID.randomUUID();
        var world = new ForeignWorld();
        world.places.put(id, new ForeignWorld.Place(id, geo, 0, 2, 100, 0));
        var market = world.chronicle.liveEconomy();
        var town = ForeignEconomy.addTown(market, id, geo.dimension(), 0, 0, geo.products(),
                List.of("farming", "carpentry"), 100, 0, false);
        town.habitat = ForeignHabitat.evaluate(geo);
        for (int season = 0; season < 20; season++) {
            var input = input(season, 17);
            for (String item : List.of("wheat", "carrot", "cow", "oak_log", "wheat_seeds", "oak_sapling")) {
                var kind = ForeignCommerce.goodForId("minecraft:" + item);
                h.assertTrue(kind != null, "import omitted " + item);
                input.receipts.add(new ForeignEconomy.Receipt(item + season, id,
                        ForeignEconomy.ReceiptKind.GOODS_GAINED, kind, 30, "", item));
            }
            var output = ForeignEconomy.advance(market, input);
            h.assertTrue(output.applied && output.towns.getFirst().need().get(ForeignEconomy.Good.FOOD) == 0
                    && output.remainingSupplyFor(id).get(ForeignEconomy.Good.WOOD) == 0, "consumption or export");
        }
        var copy = new ForeignWorld();
        ForeignWorldStorage.read(copy, ForeignWorldStorage.write(world));
        var restored = copy.places.get(id).geo;
        var state = copy.chronicle.liveEconomy();
        var row = state.towns.get(id);
        row.habitat = ForeignHabitat.evaluate(restored);
        var out = ForeignEconomy.advance(state, input(20, 17));
        h.assertTrue(restored.equals(geo) && row.products.equals(geo.products()) && row.habitat.fields() == 0
                && row.habitat.herds() == 0 && row.habitat.timber() == 0
                && out.towns.getFirst().need().get(ForeignEconomy.Good.FOOD) > 0
                && out.towns.getFirst().need().get(ForeignEconomy.Good.WOOD) > 0, "imports persisted as production");
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void specialistNeedsRepeatedEncountersAndActualCargo(GameTestHelper h) {
        var id = new UUID(7, 19);
        var model = landscape(0);
        var data = new ForeignVisitsData();
        data.world.places.put(id, new ForeignWorld.Place(id, model, 0, 1, 40, 0));
        var state = data.world.chronicle.liveEconomy();
        var row = ForeignEconomy.addTown(state, id, model.dimension(), 0, 0, model.products(), List.of("warrior"), 40, 0, false);
        row.habitat = ForeignHabitat.evaluate(model);
        row.peaceful = true;
        for (int season = 0; season < 100; season++) ForeignEconomy.encounter(row, 7, season);
        h.assertTrue(row.encounters == 0 && row.survivors.isEmpty(), "spawn-based combat skill");
        row.peaceful = false;
        for (int season = 100; season < 200; season++) ForeignEconomy.encounter(row, 7, season);
        h.assertTrue(row.survivors.stream().anyMatch(v -> v.battles() > 1 && v.terrain().equals("minecraft:desert"))
                && row.trophyCount == 0, "husk rare drops or missing practice");
        row.trophy = "minecraft:bone";
        row.trophyCount = 1;
        h.assertTrue(!ForeignWorld.products(data, id).contains(row.trophy)
                && ForeignWorld.tradeProducts(data, id).contains(row.trophy), "cargo leaked into native supply");
        var tag = new CompoundTag();
        data.world.chronicle.write(tag);
        var restored = new ForeignChronicle();
        restored.read(tag);
        h.assertTrue(restored.liveEconomy().towns.get(id).survivors.equals(row.survivors), "combat data reload");
        var old = new CompoundTag();
        old.putByteArray("SeasonalTrade", ("{\"towns\":{\"" + id + "\":{\"id\":\"" + id
                + "\",\"survivors\":[7]}}}").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var legacy = new ForeignChronicle();
        legacy.read(old);
        var veteran = legacy.liveEconomy().towns.get(id).survivors.getFirst();
        h.assertTrue(veteran.first() == 7 && veteran.terrain().isEmpty(), "legacy skill invented");
        row.trophyCount = 0;
        h.assertTrue(!ForeignWorld.tradeProducts(data, id).contains(row.trophy), "empty lot refilled");
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void suppliedFeedAndFuelExpireWithTheBatch(GameTestHelper h) {
        var livestock = List.of("minecraft:chicken");
        var model = habitat("plains", 65, livestock, false, false);
        var state = new ForeignEconomy.WorldState();
        var id = new UUID(13, 7);
        var row = ForeignEconomy.addTown(state, id, "minecraft:overworld", 0, 0, livestock, List.of(), 100, 0, false);
        row.habitat = model;
        var start = ForeignEconomy.advance(state, input(0, 123)).towns.getFirst().need().get(ForeignEconomy.Good.FOOD);
        var season = input(1, 123);
        for (var kind : List.of(ForeignEconomy.Good.FODDER, ForeignEconomy.Good.KINDLING))
            season.receipts.add(new ForeignEconomy.Receipt(kind.name(), id, ForeignEconomy.ReceiptKind.CARAVAN_RETURNED,
                    kind, 4, "", ""));
        var current = ForeignEconomy.advance(state, season).towns.getFirst();
        var after = ForeignEconomy.advance(state, input(2, 123)).towns.getFirst();
        h.assertTrue(current.need().get(ForeignEconomy.Good.FOOD) == start - 4
                && after.need().get(ForeignEconomy.Good.FOOD) == start
                && row.products.equals(livestock) && row.habitat.herds() == 0
                && row.habitat.timber() == 0, "one shipment became permanent feed or timber");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public static void unrelatedSellerAndFarmEvidenceCannotResurrectExpiredGoods(GameTestHelper h) {
        UUID place = UUID.randomUUID();
        var markets = new ForeignVillageMarkets();
        var initial = root(109, 100, 100, 100, 109, place,
                List.of("minecraft:farmer"), List.of("minecraft:bread"), List.of("minecraft:carrot", "minecraft:wheat"));
        var row = initial.getCompound("VillageMarkets").getList("Villages", Tag.TAG_COMPOUND).getCompound(0);
        var farmDays = new CompoundTag();
        farmDays.putLong("minecraft:carrot", 109); farmDays.putLong("minecraft:wheat", 100);
        row.put("FarmDays", farmDays); row.putLong("FarmDay", 109);
        markets.read(initial);
        try {
            var record = ForeignVillageMarkets.class.getDeclaredMethod("recordWorkAt", String.class, int.class, int.class,
                    String.class, java.util.Collection.class, long.class);
            record.setAccessible(true);
            record.invoke(markets, "minecraft:overworld", 1, 1, "minecraft:librarian", List.of("minecraft:book"), 109L);
            record.invoke(markets, "minecraft:overworld", 1, 1, "minecraft:farmer", List.of(), 109L);
        } catch (ReflectiveOperationException err) { throw new AssertionError(err); }
        var fresh = markets.marketOpportunities(109).get(place);
        h.assertTrue(fresh != null && fresh.contains("minecraft:book") && fresh.contains("minecraft:carrot")
                && !fresh.contains("minecraft:bread") && !fresh.contains("minecraft:wheat"), "only directly fresh goods");
        var tag = new CompoundTag();
        markets.write(tag);
        var restored = new ForeignVillageMarkets();
        restored.read(tag);
        h.assertTrue(fresh.equals(restored.marketOpportunities(109).get(place)), "freshness survives reload");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public static void supportedAnimalFoodMatchesVanillaTags(GameTestHelper h) {
        var tags = java.util.Map.of("cow", net.minecraft.tags.ItemTags.COW_FOOD,
                "sheep", net.minecraft.tags.ItemTags.SHEEP_FOOD,
                "goat", net.minecraft.tags.ItemTags.GOAT_FOOD,
                "pig", net.minecraft.tags.ItemTags.PIG_FOOD,
                "chicken", net.minecraft.tags.ItemTags.CHICKEN_FOOD,
                "rabbit", net.minecraft.tags.ItemTags.RABBIT_FOOD);
        for (var entry : tags.entrySet()) {
            for (var item : net.minecraft.core.registries.BuiltInRegistries.ITEM) {
                String id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item).toString();
                if (!id.startsWith("minecraft:")) continue;
                boolean nativeFood = new net.minecraft.world.item.ItemStack(item).is(entry.getValue());
                h.assertTrue(nativeFood == ForeignHabitat.feed(entry.getKey(), List.of(id)),
                        entry.getKey() + " vanilla food mismatch " + id);
            }
        }
        for (var item : List.of("minecraft:torchflower_seeds", "minecraft:pitcher_pod"))
            h.assertTrue(ForeignHabitat.feed("chicken", List.of(item)), "vanilla chicken food");
        h.assertTrue(ForeignHabitat.feed("rabbit", List.of("minecraft:golden_carrot")), "vanilla rabbit food");
        h.succeed();
    }
}
