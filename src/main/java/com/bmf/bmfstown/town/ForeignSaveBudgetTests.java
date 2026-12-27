package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/** 存档容量专项：长期季推进快照有界、旧档归一、跨季预留守恒与账本裁剪。 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ForeignSaveBudgetTests {
    private static final String TEMPLATE = "smoketests.empty3x3x3";

    private static UUID id(int n) {
        return new UUID(0x5000L + n, 0x6000L + n);
    }

    private static ForeignEconomy.SeasonInput input(long season) {
        var in = new ForeignEconomy.SeasonInput();
        in.season = season;
        in.seed = 73 + season;
        in.allowExternalFounding = false;
        in.allowInternalConflict = false;
        return in;
    }

    private static EnumMap<ForeignEconomy.Good, Integer> goods(ForeignEconomy.Good good, int amount) {
        EnumMap<ForeignEconomy.Good, Integer> map = new EnumMap<>(ForeignEconomy.Good.class);
        for (ForeignEconomy.Good value : ForeignEconomy.Good.values()) map.put(value, 0);
        map.put(good, amount);
        return map;
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 400)
    public static void seasonsKeepOnlyLatestSnapshotAndLegacyLoadNormalizes(GameTestHelper h) {
        var data = new ForeignVisitsData();
        data.world.anchor = 0;
        var state = data.world.chronicle.liveEconomy();
        UUID source = id(1);
        ForeignEconomy.addTown(state, source, "minecraft:overworld", 0, 0,
                List.of("minecraft:oak_log", "minecraft:stone", "minecraft:wheat"),
                List.of("smithing"), 30, 0, false);
        for (long season = 0; season < 300; season++) {
            var out = ForeignEconomy.advance(state, input(season));
            h.assertTrue(out.applied && state.nextSeason == season + 1, "季度应逐季推进");
        }
        var row = state.towns.get(source);
        h.assertTrue(row.remainingSupply.size() == 1 && row.remainingSupply.containsKey(299L)
                        && row.remainingNeed.size() == 1 && row.remainingNeed.containsKey(299L)
                        && row.returnedInflow.size() <= 1,
                "长期推进后每镇三份季度表必须只保留最新季快照");

        var legacy = new ForeignVisitsData();
        legacy.world.anchor = 0;
        var oldState = legacy.world.chronicle.liveEconomy();
        UUID old = id(2);
        ForeignEconomy.addTown(oldState, old, "minecraft:overworld", 10, 10,
                List.of("minecraft:oak_log", "minecraft:stone", "minecraft:wheat"),
                List.of(), 30, 0, false);
        var oldTown = oldState.towns.get(old);
        for (long season = 0; season <= 120; season++) {
            oldTown.remainingSupply.put(season, goods(ForeignEconomy.Good.WOOD, season == 120 ? 9 : 1));
            oldTown.remainingNeed.put(season, goods(ForeignEconomy.Good.IRON, 3));
            oldTown.returnedInflow.put(season, goods(ForeignEconomy.Good.FOOD, 1));
        }
        oldState.nextSeason = 121;
        var legacyCommerce = ForeignCommerce.of(legacy);
        UUID oldVisit = id(20);
        UUID reservation = id(21);
        legacyCommerce.usedSupply.put(old, seasonMap(0L, goods(ForeignEconomy.Good.WOOD, 4)));
        legacyCommerce.usedSupply.get(old).put(119L, goods(ForeignEconomy.Good.WOOD, 2));
        legacyCommerce.usedSupply.get(old).put(120L, goods(ForeignEconomy.Good.WOOD, 1));
        legacyCommerce.usedNeed.put(old, seasonMap(0L, goods(ForeignEconomy.Good.IRON, 2)));
        var concluded = new ForeignCommerce.ReturnManifest();
        concluded.visit = oldVisit;
        concluded.source = old;
        concluded.season = 0;
        concluded.delivered = true;
        concluded.submitted = true;
        legacyCommerce.manifests.put(oldVisit, concluded);
        var inFlight = new ForeignCommerce.Reservation(reservation, old, 119);
        inFlight.quantities = goods(ForeignEconomy.Good.WOOD, 7);
        legacyCommerce.reservations.put(reservation, inFlight);

        var tag = legacy.save(new CompoundTag(), h.getLevel().registryAccess());
        var loaded = ForeignVisitsData.load(tag, h.getLevel().registryAccess());
        var loadedState = loaded.world.chronicle.liveEconomy();
        var loadedTown = loadedState.towns.get(old);
        h.assertTrue(loadedTown.remainingSupply.size() == 1 && loadedTown.remainingSupply.containsKey(120L)
                        && loadedTown.remainingNeed.size() == 1 && loadedTown.remainingNeed.containsKey(120L)
                        && loadedTown.returnedInflow.size() == 1 && loadedTown.returnedInflow.containsKey(120L),
                "旧档加载应裁掉多季快照而保留最新已完成季");
        var loadedCommerce = ForeignCommerce.of(loaded);
        h.assertTrue(!loadedCommerce.hasReturnManifest(oldVisit), "旧档已结案返程单应在加载时裁剪");
        h.assertTrue(loadedCommerce.hasReservation(reservation)
                        && loadedCommerce.reservedSupply(reservation).get(ForeignEconomy.Good.WOOD) == 7
                        && loadedCommerce.usedSupply(old, 119).get(ForeignEconomy.Good.WOOD) == 2
                        && loadedCommerce.usedSupply(old, 0).get(ForeignEconomy.Good.WOOD) == 0
                        && loadedCommerce.usedNeed(old, 0).get(ForeignEconomy.Good.IRON) == 0,
                "旧档归一应保留在途预留货量及引用中的旧季已用，清理无引用旧季");
        h.assertTrue(loadedCommerce.consumeBatch(loaded, reservation, old, 119,
                        ForeignEconomy.Good.WOOD, 7)
                        && !loadedCommerce.hasReservation(reservation),
                "跨季成交应按旧档保留的预留单扣减而不是因快照裁剪失败");
        h.assertTrue(loadedCommerce.usedSupply(old, 119).get(ForeignEconomy.Good.WOOD) == 0,
                "在途预留结清后过季已用账应清理");
        h.succeed();
    }

    private static TreeMap<Long, EnumMap<ForeignEconomy.Good, Integer>> seasonMap(
            Long season, EnumMap<ForeignEconomy.Good, Integer> value) {
        TreeMap<Long, EnumMap<ForeignEconomy.Good, Integer>> map = new TreeMap<>();
        map.put(season, value);
        return map;
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 300)
    public static void crossSeasonReservationConservesSupplyAndCleansLedgers(GameTestHelper h) {
        var data = new ForeignVisitsData();
        data.world.anchor = 0;
        var state = data.world.chronicle.liveEconomy();
        UUID source = id(3);
        ForeignEconomy.addTown(state, source, "minecraft:overworld", 0, 0,
                List.of("minecraft:oak_log", "minecraft:stone", "minecraft:wheat"),
                List.of("smithing"), 30, 0, false);
        var first = ForeignEconomy.advance(state, input(0));
        int wood = first.remainingSupplyFor(source).get(ForeignEconomy.Good.WOOD);
        h.assertTrue(wood >= 4, "测试镇应有足够林木余量: " + wood);
        var commerce = ForeignCommerce.of(data);
        UUID visit = id(10);
        var grant = commerce.reserve(data, visit, source, 0, Map.of(ForeignEconomy.Good.WOOD, wood));
        h.assertTrue(grant.get(ForeignEconomy.Good.WOOD) == wood, "首季应按余量完成预留");
        UUID payer = id(11);
        commerce.recordPayment(data, payer, source, 0, Map.of(Items.IRON_INGOT, 2), true);
        h.assertTrue(commerce.usedNeed(source, 0).get(ForeignEconomy.Good.IRON) == 2,
                "付款应核销本季来源缺口");

        var second = ForeignEconomy.advance(state, input(1));
        h.assertTrue(second.applied && !state.towns.get(source).remainingSupply.containsKey(0L)
                        && state.towns.get(source).remainingSupply.containsKey(1L),
                "进入下一季后旧季快照应被替换");
        h.assertTrue(commerce.reservedSupply(visit).get(ForeignEconomy.Good.WOOD) == wood
                        && commerce.reservationSeason(visit) == 0,
                "季末归一不得抹掉既有合法在途预留单货量");

        UUID late = id(12);
        var blocked = commerce.reserve(data, late, source, 0, Map.of(ForeignEconomy.Good.WOOD, 1));
        h.assertTrue(blocked.get(ForeignEconomy.Good.WOOD) == 0 && !commerce.hasReservation(late),
                "旧季不可再被新来访重售");
        h.assertTrue(commerce.availableSupply(data, source, 1).get(ForeignEconomy.Good.WOOD)
                        == second.remainingSupplyFor(source).get(ForeignEconomy.Good.WOOD),
                "新季共享可供不被旧季预留误扣");

        h.assertTrue(commerce.consumeBatch(data, visit, source, 0, ForeignEconomy.Good.WOOD, 2)
                        && commerce.reservedSupply(visit).get(ForeignEconomy.Good.WOOD) == wood - 2
                        && commerce.usedSupply(source, 0).get(ForeignEconomy.Good.WOOD) == 2
                        && commerce.usedNeed(source, 0).get(ForeignEconomy.Good.IRON) == 2,
                "跨季成交应按预留单扣减且旧季引用尚在时保留已用账");
        h.assertTrue(!commerce.consumeBatch(data, visit, source, 0, ForeignEconomy.Good.WOOD, wood - 1)
                        && commerce.reservedSupply(visit).get(ForeignEconomy.Good.WOOD) == wood - 2,
                "超过预留单的跨季扣减必须拒绝且不改状态");
        h.assertTrue(commerce.consumeBatch(data, visit, source, 0, ForeignEconomy.Good.WOOD, wood - 2)
                        && !commerce.hasReservation(visit)
                        && commerce.usedSupply(source, 0).get(ForeignEconomy.Good.WOOD) == 0
                        && commerce.usedNeed(source, 0).get(ForeignEconomy.Good.IRON) == 0,
                "在途预留结清后过季已用可供/缺口账应清理");
        h.assertTrue(!commerce.consumeBatch(data, visit, source, 0, ForeignEconomy.Good.WOOD, 1),
                "已结清预留不能再成交");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 400)
    public static void prehistoryHundredsOfSeasonsKeepsSnapshotsBounded(GameTestHelper h) {
        var sim = new ForeignChronicle.Simulation();
        sim.region = new ForeignChronicle.Region("minecraft:overworld", 0, 0);
        sim.seed = 12345L;
        sim.worldSeed = 99L;
        sim.mean = 60;
        sim.sd = 15;
        sim.minimum = 0;
        sim.ageCap = 120;
        sim.total = 400;
        sim.end = 400L * ForeignWorld.SEASON;
        var site = new ForeignChronicle.Site();
        site.geo = new ForeignGeography("minecraft:overworld", 100, 100, List.of("minecraft:plains"),
                List.of("minecraft:wheat", "minecraft:oak_log", "minecraft:stone"));
        site.id = id(30);
        site.scale = 1;
        site.pop = site.initial = 30;
        site.start = 0;
        sim.towns.add(site);
        sim.run(400);
        h.assertTrue(sim.done == 400 && sim.market.nextSeason == 400, "前史必须按季完整推进");
        for (var row : sim.market.towns.values()) {
            h.assertTrue(row.remainingSupply.size() <= 1 && row.remainingNeed.size() <= 1
                            && row.returnedInflow.size() <= 1,
                    "前史数百季不应累积无用季度快照");
        }
        h.succeed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 300)
    public static void concludedReturnsArePrunedAndReentrantHomecomingIsSafe(GameTestHelper h) {
        UUID source = id(4), host = UUID.randomUUID();
        var data = new ForeignVisitsData();
        data.world.anchor = 0;
        var geo = new ForeignGeography("minecraft:overworld", 10, 10, List.of("minecraft:plains"),
                List.of("minecraft:wheat", "minecraft:oak_log", "minecraft:stone"));
        var place = new ForeignWorld.Place(source, geo, 0, 2, 30, 0);
        data.world.places.put(source, place);
        data.factions.put(source, new ForeignVisitsData.Faction(source, "源镇", UUID.randomUUID(),
                new CompoundTag(), false));
        var state = data.world.chronicle.liveEconomy();
        ForeignEconomy.addTown(state, source, "minecraft:overworld", 10, 10,
                List.of("minecraft:wheat", "minecraft:oak_log", "minecraft:stone"), List.of(), 20, 0, false);
        var commerce = ForeignCommerce.of(data);
        var route = new ForeignVisitsData.Route(source, host);
        for (long season = 0; season < 80; season++) {
            UUID visit = UUID.randomUUID();
            commerce.recordPayment(data, visit, source, season, Map.of(Items.COPPER_INGOT, 2), false);
            var itinerary = new ForeignVisitsData.Visit(visit, route, 300L + season * 24000L,
                    new java.util.LinkedHashMap<>(Map.of(UUID.randomUUID(), false)));
            data.visits.put(visit, itinerary);
            UUID member = itinerary.remaining().keySet().iterator().next();
            data.returnMember(itinerary, member, null, false);
            data.returnMember(itinerary, member, null, false);
            h.assertTrue(commerce.returnDelivered(visit) && commerce.deliveredReturns().size() == 1,
                    "正常返乡回调重入应幂等且只交付一次");
            ForeignEconomy.advance(state, input(season));
            commerce.markSubmitted(commerce.deliveredReturns());
            commerce.availableSupply(data, source, season);
            h.assertTrue(commerce.manifests.size() <= 2,
                    "已结案返程单不应随季无限堆积: " + commerce.manifests.size());
        }
        h.assertTrue(commerce.manifests.size() <= 2, "多季返乡后已结案返程单应保持有界");
        h.succeed();
    }
}
