package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.ModDataComponents;
import com.bmf.bmfstown.alchemy.PurityRules;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.profile.SkillType;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.gametest.AlchemyScaffold;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.FireworkExplosion;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class TownProductionTests {
    private static final String ROOM = "fireworkstests.room13x6x11";
    private static final String TORCH = "minecraft:redstone_torch";
    private static final String LEVER = "minecraft:lever";

    @GameTest(template=ROOM,batch="townProduction")
    public static void personalFarmOrderStaysUniqueAndReserved(GameTestHelper h) {
        var data=new TownProduction();
        var town=java.util.UUID.randomUUID();var first=java.util.UUID.randomUUID();var second=java.util.UUID.randomUUID();
        String wheat="farm|minecraft:wheat";
        var generic=data.add(town,wheat,8,false);
        var targeted=data.addAssigned(town,wheat,4,first);
        h.assertTrue(data.claim(town,second,"B",o->1)==generic,"Another worker can only claim the public commission");
        h.assertTrue(data.claim(town,first,"A",o->4)==targeted,"Assigned commissions precede older public work");
        h.assertTrue(!data.reassign(town,targeted.id(),second),"Cannot move an active batch to another worker");
        data.stage(targeted,first,2);
        var saved=data.save(new CompoundTag(),h.getLevel().registryAccess());
        var restored=TownProduction.load(saved,h.getLevel().registryAccess());
        var same=restored.find(town,targeted.id());
        h.assertTrue(same!=null && first.equals(same.assignee()) && same.reserved(first)==4,"Identity and reservation survive reload");
        h.assertTrue(!restored.revise(town,same.id(),4,3),"Cannot reduce below already reserved material");
        h.assertTrue(restored.revise(town,same.id(),4,6) && !restored.revise(town,same.id(),4,7),"A stale editor cannot overwrite a newer target");
        h.assertTrue(restored.revise(town,same.id(),6,4),"Changing the target preserves the same order");
        restored.deliver(same,first,2);restored.release(town,same,first);
        h.assertTrue(same.remaining()==2 && restored.reassign(town,same.id(),second),"Partial delivery leaves exactly two to reassign");
        var cook=restored.addAssigned(town,"cook|minecraft:cooked_salmon",3,first);
        h.assertTrue(restored.claim(town,first,"A",o->o==cook?1:0)==cook,"A cook may reserve one intact serving");
        restored.deliver(cook,first,7);restored.deliver(cook,first,7);
        h.assertTrue(cook.remaining()==2 && cook.inFlight()==0,"A delivery cannot exceed the reservation or replay twice");
        h.assertTrue(restored.claim(town,first,"A",o->o==cook?1:0)==cook,"One remaining serving reserved");
        restored.releaseLivelihoodClaim(town,first);restored.releaseLivelihoodClaim(town,first);
        h.assertTrue(cook.inFlight()==0 && cook.remaining()==2 && cook.assignee().equals(first) && restored.reassign(town,cook.id(),second),"Resignation does not deliver or delete work; it can now be reassigned");
        h.assertTrue(restored.addAssigned(town,"minecraft:torch",1,first)==null,"Cannot assign legacy workshop products through livelihood API");
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "townProduction")
    public static void registeredOnlyFindChecksLiveContents(GameTestHelper helper) {
        var setup = setup(helper);
        var level = helper.getLevel();
        BlockPos privateBox = new BlockPos(4, 1, 5);
        helper.setBlock(privateBox, Blocks.BARREL);
        var privateStock = (BarrelBlockEntity) level.getBlockEntity(helper.absolutePos(privateBox));
        privateStock.setItem(0, new ItemStack(Items.REDSTONE, 9));
        BlockPos from = helper.absolutePos(new BlockPos(5, 1, 5));
        helper.assertTrue(TownCensusManager.find(level, setup.town(), from, Items.REDSTONE) == null,
                "未登记容器不能成为寻物目标");
        var chest = setup.chest(helper);
        chest.setItem(0, new ItemStack(Items.REDSTONE));
        helper.assertTrue(helper.absolutePos(setup.chestRel()).equals(
                TownCensusManager.find(level, setup.town(), from, Items.REDSTONE)), "最近的可用登记箱应返回");
        chest.setItem(0, ItemStack.EMPTY);
        helper.assertTrue(TownCensusManager.find(level, setup.town(), from, Items.REDSTONE) == null,
                "移走物资后旧位置不可用于带路");
        helper.succeed();
    }

    @GameTest(template = ROOM, batch = "townProduction")
    public static void stockRuleCountsOnOrderOnceAndSkipsUnloadedStorage(GameTestHelper helper) {
        var setup = setup(helper);
        var level = helper.getLevel();
        Town town = setup.town();
        TownProduction data = new TownProduction();
        helper.assertTrue(data.setRule(town.id(), TORCH, 16, 32), "应接受合法补库存目标");
        setup.chest(helper).setItem(0, new ItemStack(Items.REDSTONE_TORCH, 12));
        BlockPos unloaded = helper.absolutePos(setup.chestRel()).offset(4096, 0, 4096);
        town.workshop().containers.add(unloaded.asLong());
        data.replenish(level, town);
        helper.assertTrue(data.entries(town.id()).isEmpty(), "有未加载登记箱时不能把库存当零");
        helper.assertTrue(data.lastStock(town.id(), TORCH) == -1, "未完成盘点应显示未知库存");
        helper.assertTrue(town.workshop().containers.contains(unloaded.asLong()), "未加载不应删除登记");
        town.workshop().containers.remove(unloaded.asLong());
        data.add(town.id(), TORCH, 7, false);
        data.replenish(level, town);
        data.replenish(level, town);
        var rows = data.entries(town.id());
        helper.assertTrue(data.lastStock(town.id(), TORCH) == 12, "库存图只显示真实现货");
        helper.assertTrue(rows.size() == 2 && rows.getLast().automatic() && rows.getLast().target() == 13,
                "补库存只生成一单，目标为 32 - 现货12 - 手工单7");
        helper.succeed();
    }

    @GameTest(template = ROOM, batch = "townProduction")
    public static void parallelReservationsSurviveReload(GameTestHelper helper) {
        var level = helper.getLevel();
        TownProduction data = new TownProduction();
        UUID town = UUID.randomUUID();
        UUID otherTown = UUID.randomUUID();
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID c = UUID.randomUUID();
        var order = data.add(town, TORCH, 5, false);
        helper.assertTrue(data.claim(town, a, "A", ignored -> 3) == order, "第一位工人可以认领");
        helper.assertTrue(data.claim(town, b, "B", ignored -> 3) == order, "第二名工人可以并行认领余量");
        helper.assertTrue(order.reserved(a) == 3 && order.reserved(b) == 2 && order.inFlight() == 5,
                "最后一批只能领尚未被占用的数量");
        helper.assertTrue(data.claim(town, c, "C", ignored -> 3) == null, "已分完的单不能重复领");
        helper.assertTrue(data.find(otherTown, order.id()) == null, "其他镇不能查询这张订单");
        data.deliver(order, a, 2);
        var loaded = TownProduction.load(data.save(new CompoundTag(), level.registryAccess()), level.registryAccess());
        order = loaded.assigned(town, a);
        loaded.deliver(order, c, 2);
        helper.assertTrue(order.remaining() == 3 && order.inFlight() == 3 && order.reserved(a) == 1,
                "读档保留剩余在途数量，只认已领批次的交付");
        loaded.deliver(order, a, 1);
        loaded.release(town, order, a);
        loaded.deliver(order, b, 2);
        loaded.release(town, order, b);
        helper.assertTrue(!order.open() && loaded.assigned(town, a) == null, "交付完成后应释放认领");
        helper.succeed();
    }

    @GameTest(template = ROOM, batch = "townProduction")
    public static void stockOrderTracksStockAndPreservesAlreadyMadeGoods(GameTestHelper helper) {
        var setup = setup(helper);
        var level = helper.getLevel();
        var town = setup.town();
        var data = new TownProduction();
        var chest = setup.chest(helper);
        data.setRule(town.id(), LEVER, 32, 32);
        chest.setItem(0, new ItemStack(Items.LEVER, 25));
        var manual = data.add(town.id(), LEVER, 2, false);
        data.replenish(level, town);
        var auto = data.find(town.id(), data.entries(town.id()).getLast().id());
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        data.claim(town.id(), a, "A", order -> order == auto ? 3 : 0);
        data.claim(town.id(), b, "B", order -> order == auto ? 3 : 0);
        data.stage(auto, a, 1);
        chest.setItem(0, new ItemStack(Items.LEVER, 28));
        data.replenish(level, town);
        helper.assertTrue(auto.remaining() == 2 && auto.reserved(a) == 2 && auto.reserved(b) == 0,
                "归还部分库存应复算缺口，保住成品并收回多余认领");
        chest.setItem(0, new ItemStack(Items.LEVER, 24));
        data.replenish(level, town);
        helper.assertTrue(auto.remaining() == 6 && data.entries(town.id()).size() == 2,
                "再次拿走现货，应扩大原补单而非重复下单");
        chest.setItem(0, new ItemStack(Items.LEVER, 32));
        data.replenish(level, town);
        helper.assertTrue(!auto.open() && auto.reserved(a) == 1 && auto.reserved(b) == 0
                && manual.remaining() == 2, "已达标应结束补单，保留实际成品和手工单");
        var restored = TownProduction.load(data.save(new CompoundTag(), level.registryAccess()), level.registryAccess());
        var closed = restored.assigned(town.id(), a);
        helper.assertTrue(closed != null && !closed.open() && closed.reserved(a) == 1
                && restored.entries(town.id()).getLast().status().equals("stock_covered"), "读档保留达标状态及在途成品");
        restored.deliver(closed, a, 1);
        helper.assertTrue(restored.entries(town.id()).getLast().delivered() == 1, "已做成品仍可正常交付一次");
        helper.succeed();
    }

    @GameTest(template = ROOM, batch = "townProduction", timeoutTicks = 2200)
    public static void restoringStockStopsAnActiveWorkerBeforeNextCraft(GameTestHelper helper) {
        var setup = setup(helper);
        var level = helper.getLevel();
        var town = setup.town();
        var production = TownProduction.get(level);
        var chest = setup.chest(helper);
        BlockPos table = new BlockPos(6, 1, 6);
        helper.setBlock(table, Blocks.CRAFTING_TABLE);
        town.workshop().stations.add(helper.absolutePos(table).asLong());
        Resident clerk = producer(helper, town, ProfessionType.BOOKKEEPER, new BlockPos(7, 1, 5));
        Resident worker = producer(helper, town, ProfessionType.WORKER, new BlockPos(5, 1, 6));
        production.setRule(town.id(), LEVER, 32, 32);
        chest.setItem(0, new ItemStack(Items.LEVER, 20));
        chest.setItem(1, new ItemStack(Items.STICK, 16));
        chest.setItem(2, new ItemStack(Items.COBBLESTONE, 16));
        production.replenish(level, town);
        var order = production.find(town.id(), production.entries(town.id()).getFirst().id());
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(!worker.townOrderCargo().isEmpty(), "等待工人做出本批第一件"))
                .thenExecute(() -> {
                    helper.assertTrue(worker.townOrderCargo().stream().mapToInt(ItemStack::getCount).sum() == 1,
                            "在第一件完成后、整批完成前归还现货");
                    chest.setItem(0, new ItemStack(Items.LEVER, 31));
                    production.replenish(level, town);
                    helper.assertTrue(order.open() && order.remaining() == 1, "还缺的一件已做出，订单等它入库");
                })
                .thenWaitUntil(() -> helper.assertTrue(!order.open() && production.assigned(town.id(), worker.getUUID()) == null,
                        "等待订单收尾释放"))
                .thenExecute(() -> {
                    helper.assertTrue(WorkshopInventory.count(chest, Items.LEVER) == 32,
                            "只应送回已做的第一件，剩余认领不再制作");
                    helper.assertTrue(production.entries(town.id()).getFirst().delivered() == 1, "归还的库存不计入工人交付");
                    worker.discard();
                    clerk.discard();
                    TownSaveData.get(level).remove(town.id().toString(), null);
                }).thenSucceed();
    }

    @GameTest(template = ROOM, batch = "townProduction", timeoutTicks = 2000)
    public static void workerActuallyCraftsAndDoesNotCountOldItems(GameTestHelper helper) {
        var setup = setup(helper);
        var level = helper.getLevel();
        Town town = setup.town();
        var data = TownProduction.get(level);
        BlockPos table = new BlockPos(6, 1, 6);
        helper.setBlock(table, Blocks.CRAFTING_TABLE);
        town.workshop().stations.add(helper.absolutePos(table).asLong());
        BlockPos secondTable = new BlockPos(8, 1, 6);
        helper.setBlock(secondTable, Blocks.CRAFTING_TABLE);
        town.workshop().stations.add(helper.absolutePos(secondTable).asLong());
        Resident bookkeeper = helper.spawn(ModEntities.RESIDENT.get(), new BlockPos(7, 1, 5));
        bookkeeper.getIdentity().setProfession(ProfessionType.BOOKKEEPER);
        bookkeeper.getIdentity().setTownId(town.id());
        bookkeeper.syncClient();
        Resident worker = helper.spawn(ModEntities.RESIDENT.get(), new BlockPos(5, 1, 6));
        worker.getIdentity().setProfession(ProfessionType.WORKER);
        worker.getIdentity().setTownId(town.id());
        worker.getStatus().setAxis(PersonalityAxis.FOCUS, PersonalityAxis.NEUTRAL);
        worker.getJobState().setOrderItem(TORCH);
        worker.getJobState().setTakesTownOrders(true);
        worker.getInventory().addItem(new ItemStack(Items.REDSTONE_TORCH, 7));
        worker.syncClient();
        Resident other = producer(helper, town, ProfessionType.WORKER, new BlockPos(9, 1, 5));
        var order = data.add(town.id(), TORCH, 5, false);
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(data.entries(town.id()).getFirst().status().equals("materials"), "缺料应可见"))
                .thenExecute(() -> {
                    helper.assertTrue(order.remaining() == 5, "没取到真实材料时不能计入成品");
                    helper.assertTrue(worker.getGrowth().skillXp(SkillType.CRAFTING) == 0
                            && other.getGrowth().skillXp(SkillType.CRAFTING) == 0, "缺料不能预发合成经验");
                    setup.chest(helper).setItem(0, new ItemStack(Items.STICK, 5));
                    setup.chest(helper).setItem(1, new ItemStack(Items.REDSTONE, 5));
                })
                .thenWaitUntil(() -> helper.assertTrue(order.reserved(worker.getUUID()) > 0
                        && order.reserved(other.getUUID()) > 0, "两个真实工人应同时领到同一订单的任务"))
                .thenWaitUntil(() -> helper.assertTrue(!order.open(), "等待工人实际送货"))
                .thenExecute(() -> {
                    helper.assertTrue(WorkshopInventory.count(setup.chest(helper), Items.REDSTONE_TORCH) == 5,
                            "登记箱只收到本单的新火把");
                    helper.assertTrue(WorkshopInventory.count(worker.getInventory(), Items.REDSTONE_TORCH) == 7,
                            "工人原有的火把不应被当作订单产物");
                    helper.assertTrue(worker.getGrowth().skillXp(SkillType.CRAFTING)
                            + other.getGrowth().skillXp(SkillType.CRAFTING) == 5 * Config.CRAFT_XP_PER_ITEM.get(),
                            "两人合做五件，只结算五次合成经验");
                    worker.discard();
                    other.discard();
                    bookkeeper.discard();
                    TownSaveData.get(level).remove(town.id().toString(), null);
                })
                .thenSucceed();
    }

    @GameTest(template = ROOM, batch = "townProduction", timeoutTicks = 2000)
    public static void workerUsesComplementaryHeldAndStoredMaterials(GameTestHelper helper) {
        verifySplitMaterials(helper, false);
    }

    @GameTest(template = ROOM, batch = "townProduction", timeoutTicks = 2000)
    public static void workerFinishesFetchingAcrossSeparateBoxes(GameTestHelper helper) {
        verifySplitMaterials(helper, true);
    }

    private static void verifySplitMaterials(GameTestHelper helper, boolean twoBoxes) {
        var setup = setup(helper);
        var level = helper.getLevel();
        var town = setup.town();
        var chest = setup.chest(helper);
        var table = new BlockPos(6, 1, 6);
        helper.setBlock(table, Blocks.CRAFTING_TABLE);
        town.workshop().stations.add(helper.absolutePos(table).asLong());
        var clerk = producer(helper, town, ProfessionType.BOOKKEEPER, new BlockPos(7, 1, 5));
        var worker = producer(helper, town, ProfessionType.WORKER, new BlockPos(5, 1, 6));
        worker.getStatus().setAxis(PersonalityAxis.CHRONO, PersonalityAxis.NEUTRAL);
        worker.getTraitState().setTraitForCommand(com.bmf.bmfstown.entity.profile.TraitType.GHOSTWRITER);
        worker.syncClient();
        if (twoBoxes) {
            var pos = new BlockPos(9, 1, 7);
            helper.setBlock(pos, Blocks.BARREL);
            town.workshop().containers.add(helper.absolutePos(pos).asLong());
            ((BarrelBlockEntity) level.getBlockEntity(helper.absolutePos(pos))).setItem(0, new ItemStack(Items.STICK));
        } else {
            worker.getInventory().addItem(new ItemStack(Items.STICK));
        }
        chest.setItem(0, new ItemStack(Items.REDSTONE));
        var data = TownProduction.get(level);
        var order = data.add(town.id(), TORCH, 1, false);
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(!order.open(), "互补库存应能合成并实际交付一支红石火把"))
                .thenExecute(() -> {
                    for (var ingredient : java.util.List.of(Items.STICK, Items.REDSTONE)) {
                        int stocked = WorkshopInventory.positions(town).stream()
                                .map(pos -> WorkshopInventory.loadedContainer(level, town, pos))
                                .filter(java.util.Objects::nonNull)
                                .mapToInt(c -> WorkshopInventory.count(c, ingredient)).sum();
                        helper.assertTrue(stocked == 0 && WorkshopInventory.count(worker.getInventory(), ingredient) == 0,
                                "one stick and one dust must be consumed exactly once");
                    }
                    int delivered = WorkshopInventory.positions(town).stream()
                            .map(p -> WorkshopInventory.loadedContainer(level, town, p)).filter(java.util.Objects::nonNull)
                            .mapToInt(c -> WorkshopInventory.count(c, Items.REDSTONE_TORCH)).sum();
                    helper.assertTrue(delivered == 1 && worker.getGrowth().skillXp(SkillType.CRAFTING)
                            == Config.CRAFT_XP_PER_ITEM.get(), "应有一支真实入库的成品和一次经验");
                    worker.discard();
                    clerk.discard();
                    TownSaveData.get(level).remove(town.id().toString(), null);
                }).thenSucceed();
    }

    @GameTest(template = ROOM, batch = "townProduction", timeoutTicks = 8000)
    public static void townAlchemyDeliversRequestedBottle(GameTestHelper helper) {
        verifyTownAlchemy(helper, false);
    }

    @GameTest(template = ROOM, batch = "townProduction", timeoutTicks = 8000)
    public static void alchemyRestockStopsAfterDelivery(GameTestHelper helper) {
        verifyTownAlchemy(helper, true);
    }

    private static void verifyTownAlchemy(GameTestHelper helper, boolean restock) {
        var setup = AlchemyScaffold.prepareTown(helper, new BlockPos(1, 0, 1), new BlockPos(11, 0, 9), 1);
        AlchemyScaffold.stockChest(setup, helper, false, 1);
        var level = helper.getLevel();
        Resident clerk = producer(helper, setup.town(), ProfessionType.BOOKKEEPER, new BlockPos(6, 1, 5));
        Resident alchemist = producer(helper, setup.town(), ProfessionType.ALCHEMIST, new BlockPos(4, 1, 5));
        var production = TownProduction.get(level);
        // 两组任务把炼金与合成档位对调，成品纯度区间互不重叠。
        int startAlchemy = restock ? 7500 : 0;
        int startCrafting = restock ? 0 : 7500;
        alchemist.getGrowth().setSkillXp(SkillType.ALCHEMY, startAlchemy);
        alchemist.getGrowth().setSkillXp(SkillType.CRAFTING, startCrafting);
        alchemist.syncClient();
        String key = "alch|minecraft:swiftness|long+splash";
        helper.assertTrue(com.bmf.bmfstown.alchemy.AlchemyCatalog.canOrder(level, null, key), "延时喷溅应为可合成配方");
        helper.assertTrue(!com.bmf.bmfstown.alchemy.AlchemyCatalog.canOrder(level, null, "alch|minecraft:swiftness|long+strong"), "不能同时延时和强化");
        var order = createSpecialtyOrder(setup.town(), level, key, 4, restock);
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(!order.open(), "等炼金术士交付镇级药水单"))
                .thenExecute(() -> {
                    helper.assertTrue(AlchemyScaffold.countStamped(setup, helper, Items.SPLASH_POTION) == 4,
                            "应有四瓶真正入库的定制喷溅药水");
                    helper.assertTrue(alchemist.getGrowth().skillXp(SkillType.ALCHEMY)
                            == startAlchemy + 4 * Config.CRAFT_XP_PER_BREW_STEP.get()
                            && alchemist.getGrowth().skillXp(SkillType.CRAFTING) == startCrafting,
                            "四步整批只结算一次炼金经验");
                    var chest = setup.chest(helper);
                    int checked = 0;
                    for (int i = 0; i < chest.getContainerSize(); i++) {
                        var bottle = chest.getItem(i);
                        if (!bottle.is(Items.SPLASH_POTION)) continue;
                        Float purity = bottle.get(ModDataComponents.PURITY.get());
                        helper.assertTrue(purity != null && (restock ? purity >= 0.8F : purity <= 0.7F),
                                "纯度只读炼金段位，不借用合成经验：" + purity);
                        checked++;
                    }
                    helper.assertTrue(checked == 4, "四瓶成品分别核对纯度");
                    if (restock) {
                        production.replenish(level, setup.town());
                        helper.assertTrue(production.lastStock(setup.town().id(), key) == 4
                                && production.entries(setup.town().id()).size() == 1, "入库的四瓶应满足补货规则");
                    }
                    helper.assertTrue(alchemist.getJobState().orderItem().isEmpty(), "镇订单不能改写个人订单");
                    alchemist.discard();
                    clerk.discard();
                    TownSaveData.get(level).remove(setup.town().id().toString(), null);
                }).thenSucceed();
    }

    @GameTest(template = ROOM, batch = "townProduction", timeoutTicks = 3500)
    public static void townFireworksDeliversConfiguredStars(GameTestHelper helper) {
        verifyTownFireworks(helper, false);
    }

    @GameTest(template = ROOM, batch = "townProduction", timeoutTicks = 3500)
    public static void fireworksRestockStopsAfterDelivery(GameTestHelper helper) {
        verifyTownFireworks(helper, true);
    }

    private static void verifyTownFireworks(GameTestHelper helper, boolean restock) {
        var setup = setup(helper);
        var level = helper.getLevel();
        BlockPos table = new BlockPos(6, 1, 6);
        helper.setBlock(table, Blocks.CRAFTING_TABLE);
        setup.town().workshop().stations.add(helper.absolutePos(table).asLong());
        var chest = setup.chest(helper);
        chest.setItem(0, new ItemStack(Items.PAPER, 3));
        chest.setItem(1, new ItemStack(Items.GUNPOWDER, 9));
        chest.setItem(2, new ItemStack(Items.RED_DYE, 3));
        chest.setItem(3, new ItemStack(Items.GOLD_NUGGET, 3));
        Resident clerk = producer(helper, setup.town(), ProfessionType.BOOKKEEPER, new BlockPos(7, 1, 5));
        Resident artisan = producer(helper, setup.town(), ProfessionType.FIREWORKSMAN, new BlockPos(5, 1, 5));
        String key = "fw|2|2,14,-,n";
        var order = createSpecialtyOrder(setup.town(), level, key, 3, restock);
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(!order.open(), "等烟火工匠交付镇级烟火单"))
                .thenExecute(() -> {
                    helper.assertTrue(WorkshopInventory.count(chest, Items.FIREWORK_ROCKET) == 3, "只应该实际制作一套火箭");
                    helper.assertTrue(artisan.getGrowth().skillXp(SkillType.FIREWORKS)
                            == Config.FIREWORK_XP_PER_ITEM.get()
                            && artisan.getGrowth().skillXp(SkillType.CRAFTING) == 0,
                            "造星不结算，三支成品只结算一次烟火制作经验");
                    var fireworks = java.util.stream.IntStream.range(0, chest.getContainerSize()).mapToObj(chest::getItem)
                            .filter(stack -> stack.is(Items.FIREWORK_ROCKET)).findFirst().orElseThrow().get(DataComponents.FIREWORKS);
                    helper.assertTrue(fireworks.flightDuration() == 2 && fireworks.explosions().size() == 1
                            && fireworks.explosions().getFirst().shape() == FireworkExplosion.Shape.STAR,
                            "产物要保留火药档位与星形配置");
                    if (restock) {
                        var production = TownProduction.get(level);
                        production.replenish(level, setup.town());
                        helper.assertTrue(production.lastStock(setup.town().id(), key) == 3
                                && production.entries(setup.town().id()).size() == 1, "入库的烟花应满足原配方的补货规则");
                    }
                    helper.assertTrue(artisan.getJobState().orderItem().isEmpty(), "镇订单不能改写个人订单");
                    artisan.discard();
                    clerk.discard();
                    TownSaveData.get(level).remove(setup.town().id().toString(), null);
                }).thenSucceed();
    }

    private static TownProduction.Order createSpecialtyOrder(Town town, net.minecraft.server.level.ServerLevel level,
            String key, int count, boolean restock) {
        var production = TownProduction.get(level);
        if (!restock) {
            return production.add(town.id(), key, count, false);
        }
        production.setRule(town.id(), key, count, count);
        production.replenish(level, town);
        return production.find(town.id(), production.entries(town.id()).getFirst().id());
    }

    @GameTest(template = ROOM, batch = "townProduction")
    public static void configuredStockCountsOnlyMatchingProducts(GameTestHelper helper) {
        var setup = setup(helper);
        var town = setup.town();
        var chest = setup.chest(helper);
        var production = new TownProduction();
        var level = helper.getLevel();
        String potion = "alch|minecraft:swiftness|long+splash";
        String firework = "fw|2|2,14,-,n";
        production.setRule(town.id(), potion, 4, 4);
        production.setRule(town.id(), firework, 3, 3);
        var longPotion = net.minecraft.world.item.alchemy.Potions.LONG_SWIFTNESS;
        var brewing = net.minecraft.world.item.alchemy.PotionContents.createItemStack(Items.SPLASH_POTION, longPotion);
        PurityRules.stamp(brewing, 0.75F, null);
        chest.setItem(0, brewing);
        var legacy = brewing.copy();
        legacy.remove(ModDataComponents.ALCHEMY_FORMULA.get());
        chest.setItem(1, legacy);
        var wrongForm = net.minecraft.world.item.alchemy.PotionContents.createItemStack(Items.POTION, longPotion);
        PurityRules.stamp(wrongForm, 0.75F, null);
        chest.setItem(2, wrongForm);
        chest.setItem(3, net.minecraft.world.item.alchemy.PotionContents.createItemStack(Items.SPLASH_POTION,
                net.minecraft.world.item.alchemy.Potions.SWIFTNESS));
        var rocket = com.bmf.bmfstown.fireworks.FireworksCatalog.displayStack(firework);
        rocket.set(ModDataComponents.FIREWORKS_MARK.get(), new com.bmf.bmfstown.fireworks.FireworksMark(true, false, false));
        chest.setItem(4, rocket.copyWithCount(2));
        chest.setItem(5, com.bmf.bmfstown.fireworks.FireworksCatalog.displayStack("fw|1|2,14,-,n").copyWithCount(8));
        chest.setItem(6, com.bmf.bmfstown.fireworks.FireworksCatalog.displayStack("fw|2|2,11,-,n").copyWithCount(8));
        production.replenish(level, town);
        helper.assertTrue(production.lastStock(town.id(), potion) == 2, "只应统计配方和瓶形都相同的药水，包括可辨认的旧瓶");
        helper.assertTrue(production.lastStock(town.id(), firework) == 2, "火药、颜色和星规格都须匹配，工匠章不影响盘点");
        chest.setItem(7, rocket.copy());
        production.replenish(level, town);
        helper.assertTrue(production.entries(town.id()).stream().anyMatch(row -> row.product().equals(firework)
                && row.status().equals("stock_covered")), "补回正确烟花后应撤掉尚未制作的补单");
        helper.succeed();
    }

    private static Resident producer(GameTestHelper helper, Town town, ProfessionType profession, BlockPos pos) {
        Resident resident = helper.spawn(ModEntities.RESIDENT.get(), pos);
        resident.getIdentity().setProfession(profession);
        resident.getIdentity().setTownId(town.id());
        resident.getStatus().setAxis(PersonalityAxis.FOCUS, PersonalityAxis.NEUTRAL);
        resident.getJobState().setTakesTownOrders(TownProduction.isProducer(profession));
        resident.syncClient();
        return resident;
    }

    private static AlchemyScaffold.Setup setup(GameTestHelper helper) {
        return AlchemyScaffold.prepareTown(helper, new BlockPos(1, 1, 1), new BlockPos(11, 1, 9), 0);
    }
}
