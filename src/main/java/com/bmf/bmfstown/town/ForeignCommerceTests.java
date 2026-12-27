package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.google.gson.Gson;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 2F 纯数据/存档单测：季末余量跨重载、同季共享限额、返乡凭据与下一季流入。 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ForeignCommerceTests {
    private static final Gson JSON = new Gson();

    private static UUID id(int n) {
        return new UUID(0x3000L + n, 0x4000L + n);
    }

    private static ForeignEconomy.SeasonInput input(long season) {
        var in = new ForeignEconomy.SeasonInput();
        in.season = season;
        in.seed = 41 + season;
        in.allowExternalFounding = false;
        in.allowInternalConflict = false;
        return in;
    }

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void seasonRemainingPersistsAndQuotaIsSharedPerVisit(GameTestHelper h) {
        var data = new ForeignVisitsData();
        data.world.anchor = 0;
        var state = data.world.chronicle.liveEconomy();
        UUID source = id(1);
        ForeignEconomy.addTown(state, source, "minecraft:overworld", 0, 0,
                List.of("minecraft:oak_log", "minecraft:stone", "minecraft:wheat"),
                List.of("carpentry"), 30, 0, false);
        var out = ForeignEconomy.advance(state, input(0));
        int wood = out.remainingSupplyFor(source).get(ForeignEconomy.Good.WOOD);
        h.assertTrue(wood > 0, "季末应输出真实剩余可供");
        var commerce = ForeignCommerce.of(data);
        long season = commerce.latestSeason(data, source);
        h.assertTrue(season == 0 && commerce.hasMarket(data, source, season), "季末余量应记入来源季号");
        h.assertTrue(commerce.availableSupply(data, source, season).get(ForeignEconomy.Good.WOOD) == wood,
                "初始共享可供应等于季末余量");

        UUID first = UUID.randomUUID();
        var grant = commerce.reserve(data, first, source, season,
                Map.of(ForeignEconomy.Good.WOOD, wood));
        h.assertTrue(grant.get(ForeignEconomy.Good.WOOD) == wood
                        && commerce.availableSupply(data, source, season).get(ForeignEconomy.Good.WOOD) == 0,
                "按 visit 预留应占用共享可供");
        var again = commerce.reserve(data, first, source, season,
                Map.of(ForeignEconomy.Good.WOOD, wood));
        h.assertTrue(again.get(ForeignEconomy.Good.WOOD) == wood
                        && commerce.availableSupply(data, source, season).get(ForeignEconomy.Good.WOOD) == 0,
                "重入同一 visit 不应重复预留");
        h.assertTrue(commerce.consumeBatch(data, first, source, season, ForeignEconomy.Good.WOOD, 1)
                        && commerce.usedSupply(source, season).get(ForeignEconomy.Good.WOOD) == 1
                        && commerce.reservedSupply(first).get(ForeignEconomy.Good.WOOD) == wood - 1,
                "实际批次应扣减共享可供");
        h.assertTrue(!commerce.consumeBatch(data, first, source, season, ForeignEconomy.Good.WOOD, wood + 1)
                        && commerce.usedSupply(source, season).get(ForeignEconomy.Good.WOOD) == 1,
                "超量批次拒绝且不写入");

        commerce.releaseVisit(data, first);
        UUID second = UUID.randomUUID();
        var next = commerce.reserve(data, second, source, season, Map.of(ForeignEconomy.Good.WOOD, wood));
        h.assertTrue(next.get(ForeignEconomy.Good.WOOD) == wood - 1,
                "未售预留释放后同季同来源仍共享剩余，不重复卖");
        h.assertTrue(!commerce.consumeBatch(data, second, source, season, ForeignEconomy.Good.WOOD, wood),
                "已售批次不能由下一趟重复扣售");

        var round = JSON.fromJson(JSON.toJson(state), ForeignEconomy.WorldState.class);
        h.assertTrue(round.towns.get(source).remainingSupplyAt(0).get(ForeignEconomy.Good.WOOD) == wood,
                "Gson 回环保留季末真实余量");
        var tag = data.save(new CompoundTag(), h.getLevel().registryAccess());
        var loaded = ForeignVisitsData.load(tag, h.getLevel().registryAccess());
        var loadedCommerce = ForeignCommerce.of(loaded);
        h.assertTrue(loadedCommerce.usedSupply(source, 0).get(ForeignEconomy.Good.WOOD) == 1
                        && loadedCommerce.reservedSupply(second).get(ForeignEconomy.Good.WOOD) == wood - 1
                        && loadedCommerce.availableSupply(loaded, source, 0).get(ForeignEconomy.Good.WOOD) == 0,
                "跨重载保留余量、已售与按 visit 的预留");
        h.succeed();
    }

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void onlyNormalHomecomingEntersNextSeasonOnce(GameTestHelper h) {
        UUID source = id(2), host = UUID.randomUUID();
        var data = new ForeignVisitsData();
        data.world.anchor = 0;
        var geo = new ForeignGeography("minecraft:overworld", 10, 10, List.of("minecraft:plains"),
                List.of("minecraft:wheat", "minecraft:oak_log", "minecraft:stone"));
        var place = new ForeignWorld.Place(source, geo, 0, 2, 30, 0);
        data.world.places.put(source, place);
        var faction = new ForeignVisitsData.Faction(source, "源镇", UUID.randomUUID(), new CompoundTag(), false);
        data.factions.put(source, faction);
        var state = data.world.chronicle.liveEconomy();
        ForeignEconomy.addTown(state, source, "minecraft:overworld", 10, 10,
                List.of("minecraft:wheat", "minecraft:oak_log", "minecraft:stone"), List.of(), 20, 0, false);
        var commerce = ForeignCommerce.of(data);
        var route = new ForeignVisitsData.Route(source, host);

        UUID diedVisit = UUID.randomUUID();
        commerce.recordPayment(data, diedVisit, source, 0, Map.of(Items.COPPER_INGOT, 6), true);
        h.assertTrue(commerce.hasReturnManifest(diedVisit)
                        && commerce.deliveredReturns().isEmpty(),
                "滞留未返乡不入下一季");
        complete(data, new ForeignVisitsData.Visit(diedVisit, route, 300L,
                Map.of(UUID.randomUUID(), false)), true);
        h.assertTrue(commerce.returnRejected(diedVisit) && !commerce.returnDelivered(diedVisit)
                        && commerce.deliveredReturns().isEmpty(), "死亡不算正常返乡");

        UUID normalVisit = UUID.randomUUID();
        commerce.recordPayment(data, normalVisit, source, 0, Map.of(Items.IRON_INGOT, 4), true);
        commerce.recordArrows(data, normalVisit, source, 0,
                net.minecraft.world.item.alchemy.PotionContents.createItemStack(Items.TIPPED_ARROW,
                        net.minecraft.world.item.alchemy.Potions.POISON), 2);
        h.assertTrue(state.towns.get(source).poisonArrows == 0, "cargo not home");
        var normal = new ForeignVisitsData.Visit(normalVisit, route, 400L, Map.of(UUID.randomUUID(), true));
        complete(data, normal, false);
        h.assertTrue(state.towns.get(source).poisonArrows == 2, "duplicate poison arrows");
        h.assertTrue(commerce.returnDelivered(normalVisit) && commerce.deliveredReturns().size() == 1,
                "正常返乡只交付一次");
        var returns = commerce.deliveredReturns();
        var in = input(0);
        for (var manifest : returns) commerce.addReturnReceipts(manifest, in);
        var out = ForeignEconomy.advance(state, in);
        h.assertTrue(out.returnedInflowFor(source).get(ForeignEconomy.Good.IRON) == 4
                        && state.towns.get(source).returnedInflowAt(0).get(ForeignEconomy.Good.IRON) == 4,
                "下一季实际返乡流入应按真实付款入账");
        h.assertTrue(out.remainingSupplyFor(source).get(ForeignEconomy.Good.IRON) == 0
                        && state.towns.get(source).products.equals(
                        List.of("minecraft:wheat", "minecraft:oak_log", "minecraft:stone")),
                "返乡流入只进消费加工，不变本土生产");
        commerce.markSubmitted(returns);
        h.assertTrue(commerce.returnSubmitted(normalVisit), "提交后不重复带入下一季");

        UUID fallenVisit = UUID.randomUUID();
        commerce.recordPayment(data, fallenVisit, source, 1, Map.of(Items.COPPER_INGOT, 2), true);
        place.fallen = true;
        place.exiled = false;
        complete(data, new ForeignVisitsData.Visit(fallenVisit, route, 500L,
                Map.of(UUID.randomUUID(), false)), false);
        h.assertTrue(commerce.returnRejected(fallenVisit) && !commerce.returnDelivered(fallenVisit),
                "来源覆灭不算正常返乡");
        place.fallen = false;
        place.exiled = false;

        UUID unknown = UUID.randomUUID();
        commerce.recordPayment(data, unknown, id(99), 1, Map.of(Items.BREAD, 3), true);
        complete(data, new ForeignVisitsData.Visit(unknown,
                new ForeignVisitsData.Route(id(99), host), 600L, Map.of(UUID.randomUUID(), false)), false);
        h.assertTrue(commerce.returnRejected(unknown), "旧档/未知来源不进入返乡流入");

        var tag = data.save(new CompoundTag(), h.getLevel().registryAccess());
        var loaded = ForeignVisitsData.load(tag, h.getLevel().registryAccess());
        var loadedCommerce = ForeignCommerce.of(loaded);
        h.assertTrue(loadedCommerce.returnDelivered(normalVisit) && loadedCommerce.returnRejected(diedVisit)
                        && loadedCommerce.returnRejected(unknown)
                        && loadedCommerce.returnManifest(normalVisit).get("minecraft:iron_ingot") == 4,
                "返乡凭据与返程清单跨重载保留");
        h.succeed();
    }
    private static void complete(ForeignVisitsData data, ForeignVisitsData.Visit visit, boolean died) {
        var members = new java.util.LinkedHashMap<>(visit.remaining());
        var live = new ForeignVisitsData.Visit(visit.id(), visit.route(), visit.endsAt(), members);
        data.visits.put(live.id(), live);
        for (var member : java.util.List.copyOf(members.keySet())) data.returnMember(live, member, null, died);
    }

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void caravanReturnIsIndependentOfMemberOrderAndSurvivesReload(GameTestHelper h) {
        for (boolean named : List.of(false, true)) for (boolean firstReturns : List.of(false, true)) {
            var data = new ForeignVisitsData();
            UUID source = UUID.randomUUID(), host = UUID.randomUUID(), vid = UUID.randomUUID();
            UUID first = UUID.randomUUID(), second = UUID.randomUUID();
            var geo = new ForeignGeography("minecraft:overworld", 10, 10,
                    List.of("minecraft:plains"), List.of("minecraft:wheat"));
            var place = new ForeignWorld.Place(source, geo, 0, 2, 30, 0);
            data.world.places.put(source, place);
            data.factions.put(source, new ForeignVisitsData.Faction(source, "source", UUID.randomUUID(), new CompoundTag(), false));
            var commerce = ForeignCommerce.of(data);
            commerce.recordPayment(data, vid, source, 0, Map.of(Items.IRON_INGOT, 4), true);
            var members = new java.util.LinkedHashMap<UUID, Boolean>();
            members.put(first, named); members.put(second, false);
            var party = new ForeignVisitsData.Visit(vid, new ForeignVisitsData.Route(source, host), 300L, members);
            data.visits.put(vid, party);
            data.returnMember(party, first, null, !firstReturns);
            h.assertTrue(!commerce.returnDelivered(vid) && !commerce.returnRejected(vid), "first member never settles the visit");
            data = ForeignVisitsData.load(data.save(new CompoundTag(), h.getLevel().registryAccess()), h.getLevel().registryAccess());
            commerce = ForeignCommerce.of(data);
            party = data.visits.get(vid);
            h.assertTrue(party != null, "remaining party persists");
            data.returnMember(party, second, null, firstReturns);
            h.assertTrue(commerce.returnDelivered(vid) && commerce.deliveredReturns().size() == 1, "a surviving member completes the trade");
            data.returnMember(party, second, null, firstReturns);
            h.assertTrue(commerce.deliveredReturns().size() == 1 && !data.visits.containsKey(vid), "duplicate callback cannot produce extra receipt");
        }
        h.succeed();
    }

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void homecomingUsesCurrentWorldClockNotPreviousObservedClock(GameTestHelper h) {
        var level = h.getLevel().getServer().overworld();
        long actual = level.getDayTime(), day = actual / 24_000L;
        for (boolean attached : List.of(false, true)) {
            var data = new ForeignVisitsData();
            if (attached) data.chronicleLevel = level;
            data.lastClock = actual - 3 * 24_000L;
            UUID source = UUID.randomUUID(), host = UUID.randomUUID(), vid = UUID.randomUUID();
            UUID leader = UUID.randomUUID(), namedEntity = UUID.randomUUID(), ordinary = UUID.randomUUID();
            var geo = new ForeignGeography("minecraft:overworld", 10, 10,
                    List.of("minecraft:plains"), List.of("minecraft:wheat"));
            data.world.places.put(source, new ForeignWorld.Place(source, geo, day - 100, 2, 30, 0));
            data.factions.put(source, new ForeignVisitsData.Faction(source, "source", leader, new CompoundTag(), false));
            var members = new java.util.LinkedHashMap<UUID, Boolean>();
            members.put(namedEntity, true);
            members.put(ordinary, false);
            var party = new ForeignVisitsData.Visit(vid, new ForeignVisitsData.Route(source, host), actual, members);
            data.visits.put(vid, party);
            data.returnMember(party, namedEntity, null, false);
            long expected = (attached ? actual : data.lastClock) / 24_000L;
            h.assertTrue(data.world.history.all().stream().anyMatch(fact -> "return".equals(fact.kind())
                    && vid.equals(fact.visit()) && leader.equals(fact.person()) && fact.day() == expected),
                    attached ? "live departure must use current overworld clock" : "detached fixture retains observed clock");
        }
        h.succeed();
    }
}
