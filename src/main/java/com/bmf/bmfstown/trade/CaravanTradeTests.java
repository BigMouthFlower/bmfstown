package com.bmf.bmfstown.trade;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.network.CaravanPackets.Action;
import com.bmf.bmfstown.network.CaravanPackets.Page;
import com.bmf.bmfstown.network.CaravanPackets.Request;
import com.bmf.bmfstown.pet.Companions;
import com.bmf.bmfstown.town.CaravanVisitTests;
import com.bmf.bmfstown.town.CaravanVisitTests.Fixture;
import com.bmf.bmfstown.town.ForeignVisits;
import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.Wolf;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.util.RandomSource;
import java.util.List;
import java.util.Set;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CaravanTradeTests {
    private static final String ROOM = "smoketests.empty3x3x3";

    private static FakePlayer player(Fixture f) {
        var p = new FakePlayer(f.level(), new GameProfile(UUID.randomUUID(), "trader"));
        p.setPos(f.guest().position());
        return p;
    }

    private static Page open(Fixture f, FakePlayer p) {
        return CaravanTrade.page(p, f.guest(), f.host(), null, null, "");
    }

    private static Page send(FakePlayer p, Page page, Action a) {
        return CaravanTrade.perform(p, new Request(page.ticket(), a.ordinal()));
    }

    private static void lot(Fixture f, Item goods, int amount, int need, int remaining) {
        var data = CaravanCargo.get(f.level());
        var old = data.lots.get(f.visit());
        var offer = new CaravanCargo.Offer(goods, amount, BarterBalance.Category.MINERALS, need, remaining);
        var lot = new CaravanCargo.Lot(f.visit(), f.guest().getUUID(), f.host().id(), List.of(offer), f.guest().blockPosition());
        if (old != null) {
            lot.stock = old.stock;
            lot.animal = old.animal;
        }
        data.lots.put(f.visit(), lot);
        data.setDirty();
    }

    private static Page select(FakePlayer p, Page page, Item item, Action action, int count) {
        for (int i = 0; i < page.payments().size(); i++) {
            if (page.payments().get(i).item().is(item)) {
                return CaravanTrade.perform(p, new Request(page.ticket(), action.ordinal(), i, count));
            }
        }
        throw new IllegalStateException("Missing selectable item " + item);
    }

    @GameTest(template = ROOM)
    public static void oneOfferTwoPlayersAndReload(GameTestHelper h) {
        try (var f = CaravanVisitTests.start(h)) {
            lot(f, Items.OAK_LOG, 4, 8, 1);
            var a = player(f);
            var b = player(f);
            a.getInventory().setItem(0, new ItemStack(Items.COPPER_INGOT, 6));
            b.getInventory().setItem(0, new ItemStack(Items.COPPER_INGOT, 6));
            var first = select(a, open(f, a), Items.COPPER_INGOT, Action.ADD, 0);
            var second = select(b, open(f, b), Items.COPPER_INGOT, Action.ADD, 0);
            var bytes = Unpooled.buffer();
            try {
                Page.CODEC.encode(bytes, first);
                var shown = Page.CODEC.decode(bytes);
                h.assertTrue(shown.ticket().equals(first.ticket()) && shown.readiness() == 100
                        && shown.offers().getFirst().goods().is(Items.OAK_LOG)
                        && shown.payments().getFirst().due() == 4 && bytes.readableBytes() == 0, "报价编解码");
                Request.CODEC.encode(bytes, new Request(first.ticket(), Action.EXCHANGE.ordinal()));
                var response = CaravanTrade.perform(a, Request.CODEC.decode(bytes));
                h.assertTrue(response.message().equals(CaravanTrade.key("done")), "首次有效兑换：" + response.message());
            } finally { bytes.release(); }
            h.assertTrue(send(a, first, Action.EXCHANGE) == null, "重复包无效");
            h.assertTrue(send(b, second, Action.EXCHANGE).message().equals(CaravanTrade.key("gone")), "并发票无余量");
            h.assertTrue(a.getInventory().countItem(Items.COPPER_INGOT) == 2
                    && b.getInventory().countItem(Items.COPPER_INGOT) == 6
                    && a.getInventory().countItem(Items.OAK_LOG) == 4 && b.getInventory().countItem(Items.OAK_LOG) == 0,
                    "只有胜者付款和收货");
            var reg = f.level().registryAccess();
            var data = CaravanCargo.get(f.level());
            var restored = CaravanCargo.load(data.save(new CompoundTag(), reg), reg);
            h.assertTrue(!restored.lots.get(f.visit()).available(CaravanCargo.EXCHANGE)
                            && restored.lots.get(f.visit()).offers.getFirst().need == 8, "报价持久化，重读不能补货");
            CaravanTrade.arrive(f.level(), f.host(), f.guest(), f.faction());
            h.assertTrue(send(a, open(f, a), Action.ROB).message().equals(CaravanTrade.key("gone")), "售出不能重复抢");
            h.assertTrue(f.relation() == 0, "无效抢夺不扣关系");
        }
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "barter")
    public static void mixedAndExactDiamondLeavesIron(GameTestHelper h) {
        try (var f = CaravanVisitTests.start(h)) {
            var a = player(f);
            lot(f, Items.CHERRY_LOG, 12, 48, 2);
            a.getInventory().setItem(0, new ItemStack(Items.IRON_INGOT, 11));
            a.getInventory().setItem(1, new ItemStack(Items.DIAMOND, 1));
            a.getInventory().setItem(2, new ItemStack(Items.BREAD, 32));
            var first = select(a, open(f, a), Items.IRON_INGOT, Action.ADD, 0);
            h.assertTrue(first.readiness() == 91 && first.payments().stream().noneMatch(r -> r.item().is(Items.BREAD)),
                    "不跨类别，11 铁尚未足额");
            first = select(a, first, Items.DIAMOND, Action.ADD, 1);
            h.assertTrue(first.payments().stream().anyMatch(r -> r.item().is(Items.IRON_INGOT) && r.selected() == 11 && r.due() == 0),
                    "选过但没用上的贵材不扣");
            h.assertTrue(send(a, first, Action.EXCHANGE).message().equals(CaravanTrade.key("done"))
                    && a.getInventory().countItem(Items.IRON_INGOT) == 11
                    && a.getInventory().countItem(Items.DIAMOND) == 0
                    && a.getInventory().countItem(Items.CHERRY_LOG) == 12, "一颗足额钻石");
            a.getInventory().setItem(3, new ItemStack(Items.COPPER_INGOT, 3));
            var mixed = select(a, open(f, a), Items.IRON_INGOT, Action.ADD, 0);
            mixed = select(a, mixed, Items.COPPER_INGOT, Action.ADD, 0);
            h.assertTrue(send(a, mixed, Action.EXCHANGE).message().equals(CaravanTrade.key("done"))
                    && a.getInventory().countItem(Items.IRON_INGOT) == 0
                    && a.getInventory().countItem(Items.COPPER_INGOT) == 1
                    && a.getInventory().countItem(Items.CHERRY_LOG) == 24, "不同物品同类补足，按最少溢出结算");
        }
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "barter")
    public static void refusesStaleOverflowAndKeepsSpecialData(GameTestHelper h) {
        try (var f = CaravanVisitTests.start(h)) {
            lot(f, Items.BAMBOO, 10, 12, 2);
            var a = player(f);
            a.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 2));
            var special = new ItemStack(Items.GOLD_INGOT, 16);
            special.set(DataComponents.CUSTOM_NAME, Component.literal("Keep"));
            a.getInventory().setItem(1, special);
            var quote = select(a, open(f, a), Items.DIAMOND, Action.ADD, 0);
            h.assertTrue(quote.overflow() && quote.payments().stream().noneMatch(r -> r.item().is(Items.GOLD_INGOT) && r.available() > 0),
                    "确有溢出，命名材料不列入");
            var warning = send(a, quote, Action.EXCHANGE);
            h.assertTrue(warning.confirming() && a.getInventory().countItem(Items.DIAMOND) == 2, "第一次不扣款");
            var cancel = send(a, warning, Action.CANCEL);
            h.assertTrue(!cancel.confirming() && send(a, warning, Action.CONFIRM) == null, "取消令旧票过期");
            warning = send(a, cancel, Action.EXCHANGE);
            a.getInventory().setItem(3, new ItemStack(Items.STICK));
            var stale = send(a, warning, Action.CONFIRM);
            h.assertTrue(!stale.confirming() && stale.message().equals(CaravanTrade.key("selection_changed"))
                    && a.getInventory().countItem(Items.DIAMOND) == 2, "背包变化必须重新确认");
            warning = send(a, select(a, stale, Items.DIAMOND, Action.ADD, 1), Action.EXCHANGE);
            h.assertTrue(send(a, warning, Action.CONFIRM).message().equals(CaravanTrade.key("done"))
                    && a.getInventory().countItem(Items.DIAMOND) == 1
                    && a.getInventory().countItem(Items.BAMBOO) == 10, "第二确认只结算一次");
        }
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "barter")
    public static void noOrdinaryPaymentLostWhenFullOrOfferChanges(GameTestHelper h) {
        try (var f = CaravanVisitTests.start(h)) {
            lot(f, Items.BAMBOO, 10, 12, 2);
            var a = player(f);
            var b = player(f);
            for (int i = 0; i < 36; i++) a.getInventory().setItem(i, new ItemStack(Items.DIRT, 64));
            a.getInventory().setItem(0, new ItemStack(Items.COPPER_INGOT, 32));
            b.getInventory().setItem(0, new ItemStack(Items.COPPER_INGOT, 10));
            var chosen = select(a, open(f, a), Items.COPPER_INGOT, Action.ADD, 0);
            var full = send(a, chosen, Action.EXCHANGE);
            h.assertTrue(full.message().equals(CaravanTrade.key("full")) && full.offers().getFirst().remaining() == 2
                    && a.getInventory().countItem(Items.COPPER_INGOT) == 32 && a.getInventory().countItem(Items.BAMBOO) == 0,
                    "整包无空间不吞供品，不动批数");
            var placed = send(b, select(b, open(f, b), Items.COPPER_INGOT, Action.ADD, 0), Action.EXCHANGE);
            h.assertTrue(placed.message().equals(CaravanTrade.key("done")) && placed.offers().getFirst().remaining() == 1,
                    "另一人可买一批");
            var stale = send(a, full, Action.EXCHANGE);
            h.assertTrue(stale.message().equals(CaravanTrade.key("selection_changed")) && stale.readiness() == 0
                    && a.getInventory().countItem(Items.COPPER_INGOT) == 32 && stale.offers().getFirst().remaining() == 1,
                    "旧货单预览不直接结算");
        }
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "barter")
    public static void geographicalCargoScaleAndEmptyPool(GameTestHelper h) {
        var resources = Set.of("minecraft:oak_log", "minecraft:dirt", "minecraft:stone", "minecraft:cactus",
                "minecraft:terracotta", "minecraft:raw_gold", "minecraft:red_sand");
        int smallEntries = 0, bigEntries = 0, smallLots = 0, bigLots = 0, desertFood = 0, groveFood = 0;
        boolean smallSpecial = false;
        for (int i = 0; i < 137; i++) {
            var small = BarterBalance.generate(resources, List.of("minecraft:desert", "minecraft:badlands"), 9, RandomSource.create(i));
            var big = BarterBalance.generate(resources, List.of("minecraft:desert", "minecraft:badlands"), 80, RandomSource.create(i));
            var grove = BarterBalance.generate(resources, List.of("minecraft:birch_forest","minecraft:cherry_grove"), 9, RandomSource.create(i));
            smallEntries += small.size(); bigEntries += big.size();
            smallLots += small.stream().mapToInt(o -> o.remaining).sum(); bigLots += big.stream().mapToInt(o -> o.remaining).sum();
            if (small.stream().anyMatch(o -> o.item == Items.CACTUS || o.item == Items.RED_SAND
                    || o.item == Items.RAW_GOLD || o.item == Items.TERRACOTTA)) smallSpecial = true;
            desertFood += (int) small.stream().filter(o -> o.category == BarterBalance.Category.FOOD).count();
            groveFood += (int) grove.stream().filter(o -> o.category == BarterBalance.Category.FOOD).count();
            for (var group : List.of(small, big, grove)) for (var o : group)
                h.assertTrue(BarterBalance.accepts(o).stream().noneMatch(m -> m.item() == o.item), "不得用同种物品互换");
        }
        h.assertTrue(smallSpecial && smallEntries < bigEntries && smallLots < bigLots && desertFood > groveFood,
                "小镇仍有特产、大镇更多批次、地区影响需求");
        h.assertTrue(BarterBalance.generate(Set.of("minecraft:rabbit", "minecraft:angler_pottery_sherd", "minecraft:diamond_sword"),
                List.of(), 90, RandomSource.create(9)).isEmpty(), "动物、陶片和装备不得填充空池");
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "barter")
    public static void legacyConsumedStaysGoneAndNoCopies(GameTestHelper h) {
        try (var f = CaravanVisitTests.start(h)) {
            var data = CaravanCargo.get(f.level());
            var root = data.save(new CompoundTag(), f.level().registryAccess());
            var lots = root.getList("Lots", net.minecraft.nbt.Tag.TAG_COMPOUND);
            for (int i = 0; i < lots.size(); i++) {
                var row = lots.getCompound(i);
                if (!row.getUUID("Visit").equals(f.visit())) continue;
                row.remove("Offers");
                row.putString("Logs", "minecraft:oak_log");
                row.putInt("Stock", CaravanCargo.HELP);
                var opened = CaravanCargo.load(root, f.level().registryAccess()).lots.get(f.visit());
                h.assertTrue(opened.offers.isEmpty() && opened.available(CaravanCargo.HELP), "已消费旧货不补，求助不受影响");
                row.putInt("Stock", CaravanCargo.EXCHANGE | CaravanCargo.HELP);
                opened = CaravanCargo.load(root, f.level().registryAccess()).lots.get(f.visit());
                h.assertTrue(opened.offers.size() == 1 && opened.offers.getFirst().amount == 4
                        && opened.offers.getFirst().remaining == 1, "未消费旧货只保留原本一批");
                h.succeed();
                return;
            }
            throw new IllegalStateException("Missing test lot");
        }
    }

    @GameTest(template = ROOM)
    public static void noLossNoSpaceOrChangedAuthority(GameTestHelper h) {
        try (var f = CaravanVisitTests.start(h)) {
            var a = player(f);
            var inv = a.getInventory();
            for (int i = 0; i < 36; i++) inv.setItem(i, new ItemStack(Items.DIRT, 64));
            inv.setItem(0, new ItemStack(Items.BREAD, 4));
            var result = send(a, open(f, a), Action.HELP);
            h.assertTrue(result.message().equals(CaravanTrade.key("full")) && inv.countItem(Items.BREAD) == 4,
                    "满包拒绝且不吞物：" + result.message());
            inv.setItem(0, new ItemStack(Items.BREAD, 3));
            inv.getItem(0).set(DataComponents.CUSTOM_NAME, Component.literal("Keep"));
            h.assertTrue(send(a, result, Action.HELP).message().equals(CaravanTrade.key("payment"))
                    && inv.countItem(Items.BREAD) == 3, "不消费改名物品");
            inv.setItem(0, new ItemStack(Items.BREAD, 3));
            send(a, open(f, a), Action.HELP);
            h.assertTrue(inv.countItem(Items.HONEYCOMB) == 2 && inv.countItem(Items.BREAD) == 0, "精确腾出一格");
            inv.setItem(1, ItemStack.EMPTY);
            var ticket = open(f, a);
            f.host().addMember(UUID.randomUUID(), "other");
            h.assertTrue(send(a, ticket, Action.PRESENT).stock() != -2 && inv.countItem(Items.FEATHER) == 2, "非成员可接受访客赠礼");
            for(int i=0;i<36;i++) if(inv.getItem(i).is(Items.FEATHER)) inv.setItem(i,ItemStack.EMPTY);
            f.host().addMember(a.getUUID(), "buyer");
            ticket = open(f, a);
            a.setPos(a.position().add(9, 0, 0));
            var tooFar = send(a, ticket, Action.PRESENT);
            h.assertTrue(tooFar.stock() == -2 && tooFar.message().equals(CaravanTrade.key("visitor_far"))
                    && inv.countItem(Items.FEATHER) == 0, "拒绝时准确说明远离访客（不是动物）");
            a.setPos(f.guest().position());
            ticket = open(f, a);
            f.end();
            h.assertTrue(send(a, ticket, Action.PRESENT).stock() == -2 && inv.countItem(Items.FEATHER) == 0, "离场拒绝");
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void disconnectedOrExpiredGuestCannotClaim(GameTestHelper h) {
        try (var f = CaravanVisitTests.start(h)) {
            var first = player(f);
            var session = open(f, first);
            first.disconnect();
            h.assertTrue(send(first, session, Action.PRESENT).stock() == -2
                    && first.getInventory().countItem(Items.FEATHER) == 0, "断线不交付");
            var second = player(f);
            session = open(f, second);
            ForeignVisits.onGuestDeath(f.guest());
            h.assertTrue(send(second, session, Action.PRESENT).stock() == -2
                    && second.getInventory().countItem(Items.FEATHER) == 0, "死亡收单后不交付");
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void robberyConsumesSameLot(GameTestHelper h) {
        try (var f = CaravanVisitTests.start(h)) {
            var a = player(f);
            lot(f, Items.OAK_LOG, 4, 8, 1);
            h.assertTrue(send(a, open(f, a), Action.ROB).message().equals(CaravanTrade.key("rob_member")),
                    "旧镇开放读取不是外交授权");
            f.host().setOwnerId(a.getUUID());
            f.host().addMember(a.getUUID(), "registered");
            var reply = send(a, open(f, a), Action.ROB);
            h.assertTrue(f.relation() == -30 && a.getInventory().countItem(Items.OAK_LOG) == 4, "仅实际抢夺扣关系");
            send(a, reply, Action.ROB);
            h.assertTrue(f.relation() == -30 && a.getInventory().countItem(Items.OAK_LOG) == 4, "重复无效");
            send(a, open(f, a), Action.PRESENT);
            send(a, open(f, a), Action.PRESENT);
            h.assertTrue(a.getInventory().countItem(Items.FEATHER) == 2, "有限赠礼");
        }
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "barter")
    public static void robberyPreviewMatchesAuthorityAndSpace(GameTestHelper h) {
        try (var f = CaravanVisitTests.start(h)) {
            var p = player(f);
            var inv = p.getInventory();
            lot(f, Items.OAK_LOG, 4, 8, 2);
            var data = CaravanCargo.get(f.level());
            var offer = data.lots.get(f.visit()).offers.getFirst();
            var start = open(f, p);
            var bytes = Unpooled.buffer();
            try {
                Page.CODEC.encode(bytes, start);
                var view = Page.CODEC.decode(bytes);
                h.assertTrue(view.robberyDenied().equals(CaravanTrade.key("rob_member"))
                        && (view.stock() & CaravanTrade.SWAP) != 0 && (view.stock() & CaravanTrade.GIFT) != 0
                        && bytes.readableBytes() == 0, "开放镇能交易，但抢夺须登记；不影响货单和赠礼位");
            } finally { bytes.release(); }
            f.host().addMember(UUID.randomUUID(), "other");
            f.host().addMember(p.getUUID(), "guest");
            var ready = send(p, start, Action.REFRESH);
            h.assertTrue(ready.robberyDenied().isEmpty(), "登记后刷新");
            f.host().removeMember(p.getUUID());
            h.assertTrue(send(p, ready, Action.ROB).message().equals(CaravanTrade.key("rob_member")),
                    "确认时已撤权，不能凭旧预览成交");
            f.host().setOwnerId(p.getUUID());
            h.assertTrue(open(f,p).robberyDenied().equals(CaravanTrade.key("rob_member")), "历史创建者不能抢夺");
            f.host().addMember(p.getUUID(), "participant");
            p.setPos(f.guest().position().add(4, 0, 0));
            h.assertTrue(open(f, p).robberyDenied().equals(CaravanTrade.key("rob_outside")),
                    "距访客四格但已出镇，单独说明镇界条件");
            p.setPos(f.guest().position());
            var outdated = open(f, p);
            for (int j = 0; j < 36; j++) inv.setItem(j, new ItemStack(Items.DIRT, 64));
            inv.setItem(0, new ItemStack(Items.OAK_LOG, 61));
            var full = send(p, outdated, Action.ROB);
            h.assertTrue(full.message().equals(CaravanTrade.key("selection_changed"))
                    && full.robberyDenied().equals(CaravanTrade.key("full")), "背包变化要复核，预览容不下整批");
            h.assertTrue(send(p, full, Action.ROB).message().equals(CaravanTrade.key("full"))
                    && inv.countItem(Items.OAK_LOG) == 61 && offer.remaining == 2 && f.relation() == 0
                    && data.claims.stream().noneMatch(c -> c.visit().equals(f.visit())), "部分可叠放不能拆批，拒绝无影响");
            inv.setItem(0, new ItemStack(Items.OAK_LOG, 60));
            var fits = open(f, p);
            h.assertTrue(fits.robberyDenied().isEmpty() && inv.countItem(Items.OAK_LOG) == 60,
                    "没有空格但可整批叠放，预览不入账");
            var done = send(p, fits, Action.ROB);
            h.assertTrue(done.message().equals(CaravanTrade.key("robbed"))
                    && inv.countItem(Items.OAK_LOG) == 64 && offer.remaining == 1 && f.relation() == -30,
                    "确认只得一批，恰好叠满，不扣支付物");
        }
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "barter")
    public static void robberyRaceReplayAndReload(GameTestHelper h) {
        try (var f = CaravanVisitTests.start(h)) {
            var a = player(f);
            var b = player(f);
            f.host().addMember(a.getUUID(), "A");
            f.host().addMember(b.getUUID(), "B");
            lot(f, Items.OAK_LOG, 4, 8, 2);
            var data = CaravanCargo.get(f.level());
            var offer = data.lots.get(f.visit()).offers.getFirst();
            a.getInventory().setItem(0, new ItemStack(Items.COPPER_INGOT, 6));
            var aa = select(a, open(f, a), Items.COPPER_INGOT, Action.ADD, 0);
            var bb = open(f, b);
            var done = send(a, aa, Action.ROB);
            h.assertTrue(done.robberyDenied().equals(CaravanTrade.key("rob_repeat"))
                    && done.message().equals(CaravanTrade.key("robbed"))
                    && a.getInventory().countItem(Items.COPPER_INGOT) == 6, "已选交付物不扣，告知本趟限次");
            h.assertTrue(send(a, aa, Action.ROB) == null
                    && send(a, done, Action.ROB).message().equals(CaravanTrade.key("rob_repeat"))
                    && open(f, a).robberyDenied().equals(CaravanTrade.key("rob_repeat")), "重放、刷新、重新会面都不刷次数");
            var updated = send(b, bb, Action.ROB);
            h.assertTrue(updated.message().equals(CaravanTrade.key("selection_changed"))
                    && updated.robberyDenied().isEmpty() && b.getInventory().countItem(Items.OAK_LOG) == 0
                    && a.getInventory().countItem(Items.OAK_LOG) == 4 && offer.remaining == 1 && f.relation() == -30,
                    "另一名成员的旧票不消费；不能因第一名玩家操作而锁住整镇");
            h.assertTrue(send(b, updated, Action.ROB).message().equals(CaravanTrade.key("robbed"))
                    && b.getInventory().countItem(Items.OAK_LOG) == 4 && f.relation() == -60, "独立确认最后一批");
            var reg = f.level().registryAccess();
            var restored = CaravanCargo.load(data.save(new CompoundTag(), reg), reg);
            h.assertTrue(restored.claims.contains(new CaravanCargo.Claim(f.visit(), f.guest().getUUID(), a.getUUID(), true))
                    && restored.claims.contains(new CaravanCargo.Claim(f.visit(), f.guest().getUUID(), b.getUUID(), true))
                    && !restored.lots.get(f.visit()).available(CaravanCargo.EXCHANGE), "读档保留两笔归责和售罄状态");
        }
        h.succeed();
    }

    private static Animal stage(GameTestHelper h, Fixture f, EntityType<? extends Animal> type) {
        var lot = CaravanCargo.get(f.level()).lots.get(f.visit());
        if (lot.animal != null && f.level().getEntity(lot.animal) instanceof Animal a) a.discard();
        var animal = h.spawn(type, new BlockPos(2, 1, 1));
        animal.addTag(TradeAnimals.MARK);
        animal.getPersistentData().putUUID(TradeAnimals.MARK, f.visit());
        lot.animal = animal.getUUID();
        lot.stock |= CaravanCargo.ANIMAL;
        return animal;
    }

    @GameTest(template = ROOM)
    public static void animalRangeDoesNotMaskOwnershipOrCharge(GameTestHelper h) {
        try (var f = CaravanVisitTests.start(h)) {
            var buyer = player(f);
            var wolf = (Wolf) stage(h, f, EntityType.WOLF);
            wolf.setPos(buyer.position().add(0, 8, 0));
            buyer.getInventory().setItem(0, new ItemStack(Items.CARROT, 4));
            buyer.getInventory().setItem(1, new ItemStack(Items.LEAD));
            var offer = open(f, buyer);
            h.assertTrue(offer.denied().equals(CaravanTrade.key("near")), "访客在身边，动物超过七格");
            wolf.tame(player(f));
            var result = send(buyer, offer, Action.ANIMAL);
            h.assertTrue(result.message().equals(CaravanTrade.key("occupied"))
                            && buyer.getInventory().countItem(Items.CARROT) == 4
                            && buyer.getInventory().countItem(Items.LEAD) == 1,
                    "已经不能交接时不误报距离，拒绝不扣费");
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void everySpeciesActuallyLeashes(GameTestHelper h) {
        try (var f = CaravanVisitTests.start(h)) {
            var a = player(f);
            for (var type : TradeAnimals.TYPES) {
                Animal animal = stage(h, f, type);
                a.getInventory().setItem(0, new ItemStack(Items.CARROT, 4));
                var refused = send(a, open(f, a), Action.ANIMAL);
                h.assertTrue(refused.message().equals(CaravanTrade.key("lead"))
                        && a.getInventory().countItem(Items.CARROT) == 4, type + "无绳不扣款：" + refused.message());
                a.getInventory().setItem(1, new ItemStack(Items.LEAD));
                var response = send(a, refused, Action.ANIMAL);
                h.assertTrue(animal.getLeashHolder() == a && !TradeAnimals.marked(animal)
                        && a.getInventory().countItem(Items.CARROT) == 0 && a.getInventory().countItem(Items.LEAD) == 0,
                        type + "交付并系绳：" + response.message());
                h.assertTrue(type == EntityType.COW || animal.hasCustomName(), "伴宠物种完成服务端取名");
                var nbt = animal.saveWithoutId(new CompoundTag());
                Animal copy = type.create(f.level());
                copy.load(nbt);
                h.assertTrue(!TradeAnimals.marked(copy) && copy.getLeashData() != null, type + "成交重读无寄售标记");
                animal.discard();
            }
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void noOwnershipOverwrite(GameTestHelper h) {
        try (var f = CaravanVisitTests.start(h)) {
            var a = player(f);
            var b = player(f);
            var wolf = (Wolf)stage(h, f, EntityType.WOLF);
            a.getInventory().setItem(0, new ItemStack(Items.CARROT, 4));
            a.getInventory().setItem(1, new ItemStack(Items.LEAD));
            var ticket = open(f, a);
            wolf.tame(b);
            var response = send(a, ticket, Action.ANIMAL);
            h.assertTrue(response.message().equals(CaravanTrade.key("occupied"))
                    && b.getUUID().equals(wolf.getOwnerUUID()) && !wolf.isLeashed()
                    && a.getInventory().countItem(Items.CARROT) == 4, "成交前重新验证原主");
            f.end();
            h.assertTrue(TradeAnimals.owned(wolf), "离场不能清已归属的动物");
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void localAdoptionAndNoSecondPet(GameTestHelper h) {
        try (var f = CaravanVisitTests.start(h)) {
            var a = player(f);
            var local = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(1, 1, 1));
            local.getIdentity().setTownId(f.host().id());
            var animal = stage(h, f, EntityType.CAT);
            a.getInventory().setItem(0, new ItemStack(Items.CARROT, 8));
            Page offer = CaravanTrade.page(a, f.guest(), f.host(), local.getUUID(), null, "");
            h.assertTrue(offer.local() && offer.denied().isEmpty(), "实际接收人有名额：" + offer.denied());
            var original = animal.position();
            animal.setPos(original.add(0, 15, 0));
            var escaped = send(a, offer, Action.ANIMAL);
            h.assertTrue(escaped.message().equals(CaravanTrade.key("away")) && !Companions.registered(animal)
                    && a.getInventory().countItem(Items.CARROT) == 8, "离开广场的动物不能远程成交");
            animal.setPos(original);
            offer = CaravanTrade.page(a, f.guest(), f.host(), local.getUUID(), null, "");
            var response = send(a, offer, Action.ANIMAL);
            h.assertTrue(Companions.registered(animal) && Companions.hasPet(local)
                    && !TradeAnimals.marked(animal) && !animal.isLeashed() && a.getInventory().countItem(Items.CARROT) == 4,
                    "已收养：" + response.message());
            TradeAnimals.release(animal);
            var lot = CaravanCargo.get(f.level()).lots.get(f.visit());
            lot.animal = null;
            stage(h, f, EntityType.WOLF);
            var second = CaravanTrade.page(a, f.guest(), f.host(), local.getUUID(), null, "");
            h.assertTrue(!second.denied().isEmpty(), "预览显示满额");
            send(a, second, Action.ANIMAL);
            h.assertTrue(a.getInventory().countItem(Items.CARROT) == 4, "满额不支付");
            f.end();
            h.assertTrue(animal.isAlive() && Companions.registered(animal), "访客离场不带走成交伴宠");
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void crossTownFriendMayReceiveGift(GameTestHelper h) {
        try (var f = CaravanVisitTests.start(h)) {
            var viewer = player(f);
            var local = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(1, 1, 1));
            local.getIdentity().setTownId(f.host().id());
            var friendships = com.bmf.bmfstown.chronicle.Friendships.get(f.level());
            for (int day = 1; day <= 4; day++) {
                if (day % 2 == 1) friendships.record(f.level(), f.guest(), local, day, true);
                else friendships.record(f.level(), local, f.guest(), day, true);
            }
            h.assertTrue(ForeignVisits.friends(f.guest(), local), "跨镇双向好友");
            var animal = stage(h, f, EntityType.PARROT);
            animal.setCustomName(Component.literal("留名"));
            var preview = send(viewer, open(f, viewer), Action.NEXT);
            h.assertTrue(preview.friend() && preview.denied().isEmpty(), "好友显示赠送报价");
            var reply = send(viewer, preview, Action.ANIMAL);
            h.assertTrue(Companions.registered(animal) && viewer.getInventory().isEmpty()
                    && animal.getName().getString().equals("留名") && !TradeAnimals.marked(animal),
                    "无支付、保留旧名、实际登记：" + reply.message());
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void carriedByVisitorButNotOwnedByVisitor(GameTestHelper h) {
        try (var f = CaravanVisitTests.start(h)) {
            var lot = CaravanCargo.get(f.level()).lots.get(f.visit());
            h.assertTrue(lot.animal != null && f.level().getEntity(lot.animal) instanceof Animal, "实际广场生成");
            var a = (Animal) f.level().getEntity(lot.animal);
            h.assertTrue(TradeAnimals.matches(a, lot) && a.hasRestriction() && !a.isLeashed(), "在架仅绑定广场");
            var denied = new net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.EntityInteract(
                    player(f), net.minecraft.world.InteractionHand.MAIN_HAND, a);
            TradeAnimals.interact(denied);
            h.assertTrue(denied.isCanceled(), "成交前不可直接拿走");
            var tag = a.saveWithoutId(new CompoundTag());
            var reload = (Animal)a.getType().create(f.level());
            reload.load(tag);
            f.end();
            var event = new net.neoforged.neoforge.event.entity.EntityJoinLevelEvent(reload, f.level(), true);
            TradeAnimals.loaded(event);
            h.assertTrue(event.isCanceled(), "未成交动物过期重载拒绝");
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void blameOnlyKnownSource(GameTestHelper h) {
        try (var f = CaravanVisitTests.start(h)) {
            var a = player(f);
            var outsider = player(f);
            f.host().setOwnerId(a.getUUID());
            f.host().addMember(a.getUUID(), "registered");
            var animal = stage(h, f, EntityType.COW);
            var damage = f.level().damageSources();
            h.assertTrue(CaravanIncidents.source(damage.fall()) == null
                    && CaravanIncidents.source(damage.playerAttack(a)) == a, "环境与直接来源");
            animal.hurt(damage.playerAttack(outsider), 1);
            h.assertTrue(f.relation() == 0, "无关玩家不得牵连");
            a.setPos(f.guest().position().add(12, 0, 0));
            h.assertTrue(!CaravanIncidents.responsible(f.host(), a), "镇外来源不猜测归责");
            a.setPos(f.guest().position());
            animal.invulnerableTime = 0;
            animal.hurt(damage.playerAttack(a), 1);
            h.assertTrue(f.relation() == -10, "实际损伤受托动物：" + f.relation());
            animal.invulnerableTime = 0;
            animal.hurt(damage.playerAttack(a), 1);
            h.assertTrue(f.relation() == -10, "同人同趟同对象去重");
            a.setLastHurtByMob(f.guest());
            f.guest().hurt(damage.playerAttack(a), 1);
            h.assertTrue(f.relation() == -10, "实际防卫豁免");
            a.setLastHurtByMob(null);
            f.guest().invulnerableTime = 0;
            f.guest().hurt(damage.playerAttack(a), 1);
            h.assertTrue(f.relation() == -20, "访客另计：" + f.relation());
        }
        h.succeed();
    }
}
