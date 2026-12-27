package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.town.ForeignEconomy;
import com.bmf.bmfstown.town.ForeignGeography;
import com.bmf.bmfstown.town.ForeignVillageMarkets;
import com.google.gson.Gson;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** 独立纯数据测试：旧档 Gson、新枚举所有分支、物产/承载量、撮合守恒与未成交原因。 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ForeignSupplyTests {
    private static final Gson JSON = new Gson();

    private static UUID id(int n) {
        return new UUID(0x1000L + n, 0x2000L + n);
    }

    private static ForeignEconomy.SeasonInput input(long season, long seed) {
        var in = new ForeignEconomy.SeasonInput();
        in.season = season;
        in.seed = seed;
        in.allowExternalFounding = false;
        in.allowInternalConflict = false;
        return in;
    }

    @GameTest(template = "catalogtests.empty3x3x3", timeoutTicks = 200)
    public static void legacyGsonAndAllGoodBranches(GameTestHelper h) {
        // 旧档：只有旧 METAL 等旧枚举键，且 learnedProfessions 必须继续保留。
        UUID oldId = id(1);
        String oldJson = "{\"nextSeason\":5,\"nextShipmentId\":1,\"lastFoundingSeason\":-1,"
                + "\"towns\":{\"" + oldId + "\":{\"id\":\"" + oldId + "\","
                + "\"dimension\":\"minecraft:overworld\",\"x\":100,\"z\":100,"
                + "\"products\":[\"minecraft:raw_iron\",\"minecraft:oak_log\",\"minecraft:stone\"],"
                + "\"professions\":[\"smithing\"],\"learnedProfessions\":[\"smithing\"],"
                + "\"foundedSeason\":0,\"externalOrigin\":true,\"active\":true,"
                + "\"population\":20,\"peakPopulation\":20,\"capacityK\":100,\"recovery\":100,"
                + "\"shortage\":{\"METAL\":2},\"lastImport\":{\"METAL\":4},"
                + "\"trust\":{},\"villageMarket\":false,\"collapsedSeason\":-1,\"collapseReason\":\"\","
                + "\"protectedResidents\":0}}}";
        ForeignEconomy.WorldState old = JSON.fromJson(oldJson, ForeignEconomy.WorldState.class);
        h.assertTrue(old != null && old.towns.size() == 1 && old.nextSeason == 5,
                "旧存档 Gson 未能解析 METAL 枚举键");
        var town = old.towns.get(oldId);
        h.assertTrue(town.shortage.getOrDefault(ForeignEconomy.Good.METAL, 0) == 2
                && town.lastImport.getOrDefault(ForeignEconomy.Good.METAL, 0L) == 4L,
                "旧 METAL 库存/进口键丢失");
        var out = ForeignEconomy.advance(old, input(5, 11));
        h.assertTrue(out.applied && town.professions.contains(ForeignEconomy.PROF_SMITHING)
                        && town.learnedProfessions.contains(ForeignEconomy.PROF_SMITHING),
                "旧档已学职业在推进中被丢弃");

        // 新枚举所有分支：序号只追加、分类、价值、周期推进都能覆盖。
        h.assertTrue(ForeignEconomy.Good.FOOD.ordinal() == 0
                        && ForeignEconomy.Good.CRAFT.ordinal() == 4
                        && ForeignEconomy.Good.IRON.ordinal() == 5
                        && ForeignEconomy.Good.GOLD.ordinal() == 6
                        && ForeignEconomy.Good.COPPER.ordinal() == 7
                        && ForeignEconomy.Good.EMERALD.ordinal() == 8,
                "Good 旧序号被改变或追加顺序不一致");
        h.assertTrue(ForeignEconomy.classify("minecraft:raw_iron") == ForeignEconomy.Good.IRON
                        && ForeignEconomy.classify("minecraft:iron_ingot") == ForeignEconomy.Good.IRON
                        && ForeignEconomy.classify("minecraft:raw_gold") == ForeignEconomy.Good.GOLD
                        && ForeignEconomy.classify("minecraft:gold_ingot") == ForeignEconomy.Good.GOLD
                        && ForeignEconomy.classify("minecraft:raw_copper") == ForeignEconomy.Good.COPPER
                        && ForeignEconomy.classify("minecraft:copper_ingot") == ForeignEconomy.Good.COPPER
                        && ForeignEconomy.classify("minecraft:emerald") == ForeignEconomy.Good.EMERALD
                        && ForeignEconomy.classify("minecraft:coal") == ForeignEconomy.Good.METAL,
                "铁/金/铜/绿宝石/旧METAL 分类错误");
        for (ForeignEconomy.Good good : ForeignEconomy.Good.values()) {
            h.assertTrue(ForeignEconomy.value(good) > 0, "Good 分支缺交换价值: " + good);
        }

        String[] sample = {"minecraft:cow", "minecraft:oak_log", "minecraft:stone",
                "minecraft:coal", "minecraft:emerald", "minecraft:raw_iron",
                "minecraft:raw_gold", "minecraft:raw_copper", null};
        ForeignEconomy.WorldState all = new ForeignEconomy.WorldState();
        UUID allId = id(2);
        var allTown = ForeignEconomy.addTown(all, allId, "minecraft:overworld", 0, 0,
                java.util.Arrays.stream(sample).filter(java.util.Objects::nonNull).toList(),
                List.of("smithing", "carpentry", "masonry", "farming"), 30, 0, false);
        var allOut = ForeignEconomy.advance(all, input(0, 3));
        h.assertTrue(allOut.towns.size() == 1 && allOut.towns.getFirst().remainingSupply().size()
                        == ForeignEconomy.Good.values().length
                        && allOut.remainingSupply.containsKey(allId)
                        && allTown.capacityK >= 8 && allTown.capacityK <= 512,
                "新枚举任一分支未进入输出或承载量越界");

        // 新 WorldState 的 Gson 回环仍可解析全部枚举键。
        ForeignEconomy.WorldState round = JSON.fromJson(JSON.toJson(all), ForeignEconomy.WorldState.class);
        h.assertTrue(round != null && round.towns.containsKey(allId)
                        && round.towns.get(allId).shortage.keySet().stream()
                        .allMatch(java.util.Objects::nonNull),
                "新枚举 Gson 回环失败");
        h.succeed();
    }

    @GameTest(template = "catalogtests.empty3x3x3", timeoutTicks = 200)
    public static void capacityDifferentiatesWithoutCuttingPopulation(GameTestHelper h) {
        ForeignEconomy.WorldState state = new ForeignEconomy.WorldState();
        UUID a = id(10), b = id(11), c = id(12);
        // 两组同样 8 物产/4 职业，但资源组合不同；不应都饱和成同一 K。
        var ta = ForeignEconomy.addTown(state, a, "minecraft:overworld", 0, 0,
                List.of("minecraft:stone", "minecraft:cobblestone", "minecraft.granite", "minecraft:diorite",
                        "minecraft:andesite", "minecraft:tuff", "minecraft:calcite", "minecraft:gravel"),
                List.of("masonry", "scholar", "healing", "carpentry"), 60, 0, false);
        var tb = ForeignEconomy.addTown(state, b, "minecraft:overworld", 100, 0,
                List.of("minecraft:cow", "minecraft:sheep", "minecraft:chicken", "minecraft:pig",
                        "minecraft:oak_log", "minecraft:birch_log", "minecraft:stone", "minecraft:raw_iron"),
                List.of("farming", "carpentry", "masonry", "smithing"), 60, 0, false);
        int ka = ForeignEconomy.capacityOf(ta, 0);
        int kb = ForeignEconomy.capacityOf(tb, 0);
        h.assertTrue(ka != kb && ka >= 8 && ka <= 512 && kb >= 8 && kb <= 512,
                "同 8 物产 4 职业仍饱和趋同或越界: " + ka + "/" + kb);

        // 暂时进口只带来有界差异，不形成本地食物禀赋；过期消失。
        var tc = ForeignEconomy.addTown(state, c, "minecraft:overworld", 200, 0,
                List.of("minecraft:stone"), List.of("masonry"), 20, 0, false);
        int before = ForeignEconomy.capacityOf(tc, 10);
        tc.lastImport.put(ForeignEconomy.Good.FOOD, 10L);
        int imported = ForeignEconomy.capacityOf(tc, 10);
        int expired = ForeignEconomy.capacityOf(tc, 20);
        h.assertTrue(imported > before && expired == before && imported - before <= 10,
                "暂时进口差异未体现/未过期/越界");

        // 未知地理不判贫瘠：空的地理记录给中性基线而不是最低值。
        var unknown = ForeignEconomy.addTown(state, id(13), "minecraft:overworld", 300, 0,
                List.of(), List.of(), 20, 0, false);
        h.assertTrue(ForeignEconomy.capacityOf(unknown, 0) >= 8
                        && ForeignEconomy.capacityOf(unknown, 0) >= ForeignEconomy.capacityOf(
                        ForeignEconomy.addTown(new ForeignEconomy.WorldState(), id(14), "minecraft:overworld",
                                0, 0, List.of("minecraft:stone"), List.of(), 20, 0, false), 0) - 40,
                "未知地理被按极端贫瘠处理");

        // 承载量下降绝不直接裁人口。
        ta.population = 400;
        int popBefore = ta.population;
        ForeignEconomy.advance(state, input(0, 7));
        h.assertTrue(ta.population == popBefore, "承载量下降直接裁减了人口");
        h.succeed();
    }

    @GameTest(template = "catalogtests.empty3x3x3", timeoutTicks = 200)
    public static void geographyAndVillageMarketSeparation(GameTestHelper h) {
        var natural = new ForeignGeography("minecraft:overworld", 0, 0,
                List.of("minecraft:badlands", "minecraft:jungle"), List.of("minecraft:parrot"));
        h.assertTrue(natural.products().containsAll(List.of("minecraft:parrot", "minecraft:raw_gold",
                        "minecraft:bamboo", "minecraft:cocoa_beans"))
                        && natural.products().equals(natural.naturalProducts()) && !natural.unknown(),
                "自然物产来源异常");
        var unknown = new ForeignGeography("minecraft:overworld", 0, 0,
                List.of("custom:desert"), List.of());
        h.assertTrue(unknown.unknown() && !unknown.barren() && unknown.products().isEmpty(),
                "未知群系被判贫瘠或凭空空补货");
        var desert = new ForeignGeography("minecraft:overworld", 0, 0,
                List.of("minecraft:desert"), List.of("minecraft:rabbit"));
        h.assertTrue(desert.products().containsAll(List.of("minecraft:rabbit", "minecraft:sand",
                        "minecraft:sandstone", "minecraft:cactus")) && !desert.products().contains("minecraft:raw_gold"),
                "原版沙漠自然产物或旧档兼容被破坏");

        // 市场机会仅由真实可售与田地证据推导，与自然物产、职业分开；未知结构不补货。
        List<String> professionsOnly = ForeignVillageMarkets.marketGoods("minecraft:village_plains",
                List.of("minecraft:farmer", "minecraft:toolsmith"));
        h.assertTrue(professionsOnly.isEmpty()
                        && !professionsOnly.contains("minecraft:iron_ingot")
                        && !professionsOnly.contains("minecraft:wheat")
                        && !professionsOnly.contains("minecraft:bread"),
                "仅凭职业不应产铁或供应粮食: " + professionsOnly);

        for (String structure : List.of("minecraft:village_plains", "minecraft:village_desert",
                "minecraft:village_savanna", "minecraft:village_snowy", "minecraft:village_taiga")) {
            List<String> market = ForeignVillageMarkets.marketGoods(structure,
                    List.of("minecraft:bread"), List.of("minecraft:wheat"));
            h.assertTrue(market.contains("minecraft:bread") && market.contains("minecraft:wheat")
                            && !market.contains("minecraft:iron_ingot")
                            && !market.contains("minecraft:emerald"),
                    "活跃原版村庄市场未按真实可售面包与田地小麦供货: " + structure + " -> " + market);
        }
        h.assertTrue(ForeignVillageMarkets.marketGoods("custom:not_village",
                        List.of("minecraft:bread"), List.of("minecraft:wheat")).isEmpty(),
                "custom:not_village 被误认为村庄结构");
        h.succeed();
    }

    @GameTest(template = "catalogtests.empty3x3x3", timeoutTicks = 300)
    public static void tradeConservationSubstitutionAndNoDealStats(GameTestHelper h) {
        ForeignEconomy.WorldState state = new ForeignEconomy.WorldState();
        UUID smith = id(20), copper = id(21);
        // smith：有食物余量、无铁；铁匠缺铁造工具。copper：有铜、无食物。铜应可替代铁成交，金不可。
        var ts = ForeignEconomy.addTown(state, smith, "minecraft:overworld", 0, 0,
                List.of("minecraft:cow", "minecraft:stone"), List.of("smithing"), 24, 0, false);
        var tc = ForeignEconomy.addTown(state, copper, "minecraft:overworld", 1500, 0,
                List.of("minecraft:raw_copper", "minecraft:raw_gold"), List.of(), 24, 0, false);
        ts.trust.put(copper, 100);
        tc.trust.put(smith, 100);
        boolean shippedCopper = false, shippedGoldToSmith = false;
        long season = 0;
        for (long seed = 1; seed <= 80 && !shippedCopper; seed++) {
            var out = ForeignEconomy.advance(state, input(season++, seed));
            h.assertTrue(out.remainingSupply.size() == 2 && out.remainingNeed.size() == 2,
                    "SeasonOutput 未按镇暴露剩余外销/需求");
            for (var s : out.shipments) {
                if (s.departSeason == out.season) {
                    h.assertTrue(s.shipped == s.remaining + s.lost + delivered(s, out),
                            "在途发货数量不守恒: " + s.shipped + " != " + s.remaining + "+" + s.lost);
                }
            }
            for (var e : out.events) {
                if (e.type() == ForeignEconomy.EventType.SHIPMENT_DEPARTED) {
                    if (e.good() == ForeignEconomy.Good.COPPER && e.town().equals(copper)
                            && e.other().equals(smith)) shippedCopper = true;
                    if (e.good() == ForeignEconomy.Good.GOLD && e.town().equals(copper)
                            && e.other().equals(smith)) shippedGoldToSmith = true;
                }
            }
            if (shippedCopper) {
                h.assertTrue(out.remainingSupplyFor(smith).get(ForeignEconomy.Good.FOOD)
                                <= out.towns.stream().filter(t -> t.id().equals(smith)).findFirst().orElseThrow()
                                .supply().get(ForeignEconomy.Good.FOOD),
                        "发出货物未从剩余可外销中扣减");
            }
        }
        h.assertTrue(shippedCopper && !shippedGoldToSmith,
                "铜未作为铁替代成交或金被错误当铁");

        // 无互补：只有需求没有供给也能不成交并记录原因。
        ForeignEconomy.WorldState alone = new ForeignEconomy.WorldState();
        ForeignEconomy.addTown(alone, id(22), "minecraft:overworld", 0, 0,
                List.of("minecraft:stone"), List.of("smithing"), 20, 0, false);
        var lonely = ForeignEconomy.advance(alone, input(0, 5));
        h.assertTrue(lonely.noDealCount(ForeignEconomy.NoDealReason.NO_SUPPLIER) > 0
                        || !lonely.noDealReasons().isEmpty()
                        || lonely.towns.getFirst().need().get(ForeignEconomy.Good.IRON) > 0,
                "无供给需求未体现未成交原因");
        h.assertTrue(lonely.towns.getFirst().professions().contains("smithing")
                        && lonely.towns.getFirst().remainingNeed().size() == ForeignEconomy.Good.values().length,
                "铁匠金替铁/剩余需求未暴露");

        // 铁匠只有金时不能使用金，必须明确需求 IRON 且不获得铁矿类外销。
        ForeignEconomy.WorldState goldOnly = new ForeignEconomy.WorldState();
        var tg = ForeignEconomy.addTown(goldOnly, id(23), "minecraft:overworld", 0, 0,
                List.of("minecraft:cow", "minecraft:raw_gold"), List.of("smithing"), 30, 0, false);
        var goldOut = ForeignEconomy.advance(goldOnly, input(0, 9));
        h.assertTrue(tg.professions.contains("smithing")
                        && goldOut.towns.getFirst().need().get(ForeignEconomy.Good.IRON) > 0
                        && goldOut.towns.getFirst().remainingSupply().get(ForeignEconomy.Good.IRON) == 0
                        && goldOut.towns.getFirst().supply().get(ForeignEconomy.Good.GOLD) > 0,
                "铁匠只有金时错误用金替铁");
        h.succeed();
    }

    @GameTest(template = "catalogtests.empty3x3x3", timeoutTicks = 300)
    public static void noRandomLearningOldLearnedKeptAndImportsNotEndowment(GameTestHelper h) {
        ForeignEconomy.WorldState state = new ForeignEconomy.WorldState();
        UUID a = id(30), b = id(31);
        var ta = ForeignEconomy.addTown(state, a, "minecraft:overworld", 0, 0,
                List.of("minecraft:cow", "minecraft:oak_log"), List.of("carpentry"), 30, 0, false);
        var tb = ForeignEconomy.addTown(state, b, "minecraft:overworld", 1200, 0,
                List.of("minecraft:stone", "minecraft:raw_iron"), List.of("smithing"), 30, 0, false);
        ta.learnedProfessions.add("masonry");
        ta.trust.put(b, 100);
        tb.trust.put(a, 100);
        for (long season = 0; season < 30; season++) {
            var out = ForeignEconomy.advance(state, input(season, 17 + season));
            for (var e : out.events) {
                h.assertTrue(e.type() != ForeignEconomy.EventType.PROFESSION_LEARNED,
                        "贸易仍随机授予职业");
            }
        }
        h.assertTrue(ta.professions.contains("masonry"), "旧档已学职业未保留");
        h.assertTrue(ta.professions.contains("carpentry") && tb.professions.contains("smithing")
                        && ta.professions.size() == 2 && tb.professions.size() == 1,
                "贸易改变了职业集合");

        // 进口只用于消费加工：无本地食物的镇收到食物后仍无 FOOD 供给；本地禀赋不被改写。
        ForeignEconomy.WorldState imports = new ForeignEconomy.WorldState();
        UUID hungry = id(32);
        var th = ForeignEconomy.addTown(imports, hungry, "minecraft:overworld", 0, 0,
                List.of("minecraft:stone", "minecraft:oak_log"), List.of(), 20, 0, false);
        var in = input(0, 23);
        in.receipts.add(new ForeignEconomy.Receipt("imp-food", hungry, ForeignEconomy.ReceiptKind.GOODS_GAINED,
                ForeignEconomy.Good.FOOD, 20, "", "test"));
        var out = ForeignEconomy.advance(imports, in);
        h.assertTrue(th.products.equals(List.of("minecraft:stone", "minecraft:oak_log"))
                        && out.remainingSupplyFor(hungry).get(ForeignEconomy.Good.FOOD) == 0
                        && out.towns.getFirst().need().get(ForeignEconomy.Good.FOOD) == 0,
                "进口食物形成了本地农业/禀赋或未用于消费");
        h.succeed();
    }

    private static int delivered(ForeignEconomy.Shipment s, ForeignEconomy.SeasonOutput out) {
        int sum = 0;
        for (var e : out.events) {
            if (e.type() == ForeignEconomy.EventType.GOODS_ARRIVED
                    && ("shipment=" + s.id).equals(e.key()) && e.good() == s.good) {
                sum += e.amount();
            }
        }
        return sum;
    }
}
