package com.bmf.bmfstown.trade;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.network.CaravanPackets.Action;
import com.bmf.bmfstown.network.CaravanPackets.Page;
import com.bmf.bmfstown.network.CaravanPackets.Request;
import com.bmf.bmfstown.town.CaravanVisitTests;
import com.bmf.bmfstown.town.ForeignCommerce;
import com.bmf.bmfstown.town.ForeignEconomy;
import com.bmf.bmfstown.town.ForeignVisitsData;
import com.mojang.authlib.GameProfile;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.util.RandomSource;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ForeignTradeTests {
    private static final String ROOM = "smoketests.empty3x3x3";

    private static FakePlayer player(CaravanVisitTests.Fixture f) {
        var p = new FakePlayer(f.level(), new GameProfile(UUID.randomUUID(), "trader"));
        p.setPos(f.guest().position());
        return p;
    }

    private static Page open(CaravanVisitTests.Fixture f, FakePlayer p) {
        return CaravanTrade.page(p, f.guest(), f.host(), null, null, "");
    }

    private static Page select(FakePlayer p, Page page, Item item, Action action, int count) {
        for (int i = 0; i < page.payments().size(); i++) {
            if (page.payments().get(i).item().is(item)) {
                return CaravanTrade.perform(p, new Request(page.ticket(), action.ordinal(), i, count));
            }
        }
        throw new IllegalStateException("Missing selectable item " + item);
    }

    private static void offer(CaravanVisitTests.Fixture f, Item goods, int amount, int need, int remaining) {
        offer(f, goods, amount, need, remaining, BarterBalance.Category.MINERALS);
    }

    private static void offer(CaravanVisitTests.Fixture f, Item goods, int amount, int need, int remaining,
                              BarterBalance.Category category) {
        var data = CaravanCargo.get(f.level());
        var old = data.lots.get(f.visit());
        var offer = new CaravanCargo.Offer(goods, amount, category, need, remaining);
        var lot = new CaravanCargo.Lot(f.visit(), f.guest().getUUID(), f.host().id(), List.of(offer), f.guest().blockPosition());
        if (old != null) {
            lot.stock = old.stock;
            lot.animal = old.animal;
        }
        data.lots.put(f.visit(), lot);
        data.setDirty();
    }

    @GameTest(template = ROOM, batch = "barter")
    public static void marketQuoteLimitedBySupplyAndGap(GameTestHelper h) {
        Map<ForeignEconomy.Good, Integer> supply = new EnumMap<>(ForeignEconomy.Good.class);
        supply.put(ForeignEconomy.Good.WOOD, 5);
        supply.put(ForeignEconomy.Good.STONE, 0);
        Map<ForeignEconomy.Good, Integer> need = new EnumMap<>(ForeignEconomy.Good.class);
        need.put(ForeignEconomy.Good.IRON, 3);
        var offers = BarterBalance.generate(Set.of("minecraft:oak_log", "minecraft:stone"), List.of(),
                30, RandomSource.create(7), supply, need);
        int total = 0;
        for (var offer : offers) {
            h.assertTrue(offer.item == Items.OAK_LOG
                            && offer.category == BarterBalance.Category.MINERALS
                            && offer.amount > 0 && offer.remaining > 0
                            && BarterBalance.accepts(offer).stream().noneMatch(m -> m.item() == offer.item),
                    "报价须按可供物产与缺口分类");
            total += offer.amount * offer.remaining;
        }
        h.assertTrue(!offers.isEmpty() && total <= 5, "报价总量不得超过共享可供");
        h.assertTrue(BarterBalance.generate(Set.of("minecraft:oak_log"), List.of("minecraft:plains"),
                30, RandomSource.create(7), null, null).stream().anyMatch(o -> o.item == Items.OAK_LOG),
                "无市场旧档案保持原报价规则");
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "barter")
    public static void realPaymentRecordsManifestButPreviewAndFailureDoNot(GameTestHelper h) {
        try (var f = CaravanVisitTests.start(h)) {
            offer(f, Items.OAK_LOG, 4, 8, 2);
            var commerce = ForeignCommerce.of(ForeignVisitsData.get(f.level()));
            var poor = player(f);
            poor.getInventory().setItem(0, new ItemStack(Items.COPPER_INGOT, 3));
            var preview = select(poor, open(f, poor), Items.COPPER_INGOT, Action.ADD, 0);
            h.assertTrue(!commerce.hasReturnManifest(f.visit()), "预览不写返程清单");
            var failed = CaravanTrade.perform(poor, new Request(preview.ticket(), Action.EXCHANGE.ordinal()));
            h.assertTrue(failed.message().equals(CaravanTrade.key("payment"))
                            && !commerce.hasReturnManifest(f.visit()), "支付失败不写返程清单");

            var buyer = player(f);
            buyer.getInventory().setItem(0, new ItemStack(Items.COPPER_INGOT, 6));
            var chosen = select(buyer, open(f, buyer), Items.COPPER_INGOT, Action.ADD, 0);
            var done = CaravanTrade.perform(buyer, new Request(chosen.ticket(), Action.EXCHANGE.ordinal()));
            h.assertTrue(done.message().equals(CaravanTrade.key("done"))
                            && commerce.returnManifest(f.visit()).getOrDefault("minecraft:copper_ingot", 0) == 4
                            && commerce.returnManifestGoods(f.visit()).get(ForeignEconomy.Good.COPPER) == 4,
                    "真实成功付款才记录返程清单");
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void robberyDoesNotRecordManifest(GameTestHelper h) {
        try (var f = CaravanVisitTests.start(h)) {
            offer(f, Items.OAK_LOG, 4, 8, 2);
            var p = player(f);
            f.host().setOwnerId(p.getUUID());
            f.host().addMember(p.getUUID(), "robber");
            var reply = CaravanTrade.perform(p, new Request(open(f, p).ticket(), Action.ROB.ordinal()));
            var commerce = ForeignCommerce.of(ForeignVisitsData.get(f.level()));
            h.assertTrue(reply.message().equals(CaravanTrade.key("robbed"))
                            && !commerce.hasReturnManifest(f.visit()),
                    "劫掠不写返程清单");
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void arrowTradeKeepsEffectAndRejectsOtherPotions(GameTestHelper h) {
        try (var f = CaravanVisitTests.start(h)) {
            offer(f, Items.OAK_LOG, 4, 6, 1);
            var player = player(f);
            var poison = net.minecraft.world.item.alchemy.PotionContents.createItemStack(Items.TIPPED_ARROW,
                    net.minecraft.world.item.alchemy.Potions.POISON).copyWithCount(4);
            var slow = net.minecraft.world.item.alchemy.PotionContents.createItemStack(Items.TIPPED_ARROW,
                    net.minecraft.world.item.alchemy.Potions.SLOWNESS).copyWithCount(3);
            player.getInventory().setItem(0, poison);
            player.getInventory().setItem(1, slow);
            var page = open(f, player);
            var line = page.payments().stream().filter(v -> v.item().is(Items.TIPPED_ARROW)).findFirst().orElseThrow();
            h.assertTrue(line.available() == 3 && ItemStack.isSameItemSameComponents(line.item(), slow), "arrow quote effect");
            var chosen = select(player, page, Items.TIPPED_ARROW, Action.ADD, 0);
            var reply = CaravanTrade.perform(player, new Request(chosen.ticket(), Action.EXCHANGE.ordinal()));
            var commerce = ForeignCommerce.of(ForeignVisitsData.get(f.level()));
            h.assertTrue(reply.message().equals(CaravanTrade.key("done"))
                    && player.getInventory().getItem(0).getCount() == 4
                    && player.getInventory().getItem(1).getCount() == 1
                    && commerce.returnManifest(f.visit()).getOrDefault("minecraft:tipped_arrow/slowness", 0) == 2,
                    "wrong potion paid or missing manifest");
        }
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "barter")
    public static void realSeedAndSaplingPaymentsAreNotFieldsOrTimber(GameTestHelper h) {
        for (var item : List.of(Items.WHEAT_SEEDS, Items.OAK_SAPLING)) {
            try (var f = CaravanVisitTests.start(h)) {
                boolean fodder = item == Items.WHEAT_SEEDS;
                offer(f, Items.STONE, 1, 3, 1, fodder ? BarterBalance.Category.FOOD : BarterBalance.Category.BUILDING);
                var buyer = player(f);
                buyer.getInventory().setItem(0, new ItemStack(item, 5));
                var page = select(buyer, open(f, buyer), item, Action.ADD, 0);
                var done = CaravanTrade.perform(buyer, new Request(page.ticket(), Action.EXCHANGE.ordinal()));
                var goods = ForeignCommerce.of(ForeignVisitsData.get(f.level())).returnManifestGoods(f.visit());
                h.assertTrue(done.message().equals(CaravanTrade.key("done")) && buyer.getInventory().getItem(0).getCount() == 2
                        && goods.getOrDefault(fodder ? ForeignEconomy.Good.FODDER : ForeignEconomy.Good.KINDLING, 0) == 3
                        && goods.getOrDefault(ForeignEconomy.Good.WOOD, 0) == 0
                        && goods.getOrDefault(ForeignEconomy.Good.FOOD, 0) == 0, "seed or sapling receipt");
            }
        }
        h.succeed();
    }
}
