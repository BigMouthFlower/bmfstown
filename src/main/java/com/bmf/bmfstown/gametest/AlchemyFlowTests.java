package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.AlchemistGoal;
import com.bmf.bmfstown.entity.JobKit;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.neoforged.neoforge.gametest.GameTestHolder;

/**
 * 炼金行为端到端用例（2026-11-07 用户委托清单的"行为类"部分）：
 * 滞留全链、换单复用、多人抢台。
 *
 * <p>轮询统一用 {@code helper.succeedWhen}（每 tick 跑一次 criterion，
 * 抛异常=继续等，全过=测试成功；硬断言用 {@code helper.fail} 即刻判负）。
 * {@code startSequence().thenWaitUntil} 的异常会炸服务器，禁用。
 */
@GameTestHolder(BmfTown.MOD_ID)
public class AlchemyFlowTests {

    private static final net.minecraft.core.Holder<net.minecraft.world.item.alchemy.Potion> SWIFT =
            Potions.SWIFTNESS;

    @GameTest(template = "multi13x4x11", batch = "workInteraction", timeoutTicks = 2800)
    public static void returnsToBrewingStandBeforeLoadingDistantSupplies(GameTestHelper helper) {
        var setup = AlchemyScaffold.prepareTown(helper, new BlockPos(1, 0, 1), new BlockPos(11, 0, 9), 1);
        AlchemyScaffold.stockChest(setup, helper, false, 1);
        BlockPos standRel = setup.standRels().getFirst();
        BlockPos stand = helper.absolutePos(standRel);
        BlockPos box = helper.absolutePos(setup.chestRel());
        helper.assertTrue(box.distSqr(stand) >= 64, "原料箱必须离酿造台至少八格");
        var resident = AlchemyScaffold.spawnAlchemist(setup, helper, "alch|minecraft:swiftness|none",
                standRel.offset(0, 0, -2));
        boolean[] pickedUpAwayFromStand = {false};
        Boolean[] atStandOnFirstLoad = {null};
        helper.succeedWhen(() -> {
            if (!pickedUpAwayFromStand[0] && setup.chest(helper).getItem(0).isEmpty()) {
                if (resident.blockPosition().closerThan(stand, 4.0)) {
                    helper.fail("拿走第一瓶时应仍远离酿造台");
                }
                pickedUpAwayFromStand[0] = true;
            }
            var station = setup.stand(helper, standRel);
            if (atStandOnFirstLoad[0] == null && station != null && !station.getItem(0).isEmpty()) {
                atStandOnFirstLoad[0] = com.bmf.bmfstown.entity.NavOps.canInteract(resident, stand, 3.0);
            }
            helper.assertTrue(pickedUpAwayFromStand[0] && atStandOnFirstLoad[0] != null, "等待远处取料后投瓶");
            helper.assertTrue(Boolean.TRUE.equals(atStandOnFirstLoad[0]), "投瓶那一刻炼金术士还没走回酿造台");
        });
    }

    @GameTest(template = "flow11x4x11", batch = "workInteraction")
    public static void interruptedCargoCannotReturnThroughWall(GameTestHelper helper) {
        var level = helper.getLevel();
        BlockPos chest = new BlockPos(6, 1, 5);
        helper.setBlock(chest, net.minecraft.world.level.block.Blocks.CHEST);
        var resident = helper.spawn(com.bmf.bmfstown.ModEntities.RESIDENT.get(), new BlockPos(4, 1, 5));
        BlockPos wall = chest.west();
        helper.setBlock(wall, net.minecraft.world.level.block.Blocks.STONE);
        helper.setBlock(wall.above(), net.minecraft.world.level.block.Blocks.STONE);
        resident.getInventory().addItem(new ItemStack(Items.BLAZE_POWDER));
        var positions = java.util.List.of(helper.absolutePos(chest));
        helper.assertTrue(!com.bmf.bmfstown.entity.JobKit.giveBack(level, resident, positions, stack -> stack.is(Items.BLAZE_POWDER)),
                "隔墙的箱子不能即时退料");
        helper.setBlock(wall, net.minecraft.world.level.block.Blocks.AIR);
        helper.setBlock(wall.above(), net.minecraft.world.level.block.Blocks.AIR);
        helper.assertTrue(com.bmf.bmfstown.entity.JobKit.giveBack(level, resident, positions, stack -> stack.is(Items.BLAZE_POWDER)),
                "撤墙后同一只箱子应可正常退料");
        helper.succeed();
    }

    /** 滞留全链：取料→疣→主料→火药→龙息→收瓶（玻璃瓶不残留）→4 瓶盖章入库。 */
    @GameTest(template = "flow11x4x11", timeoutTicks = 24000)
    public static void lingeringChainFullFlow(GameTestHelper helper) {
        var s = AlchemyScaffold.prepareTown(helper, new BlockPos(1, 0, 1), new BlockPos(9, 0, 9), 1);
        AlchemyScaffold.stockChest(s, helper, true, 1);
        AlchemyScaffold.spawnAlchemist(s, helper,
                "alch|minecraft:swiftness|lingering", new BlockPos(4, 1, 5));
        helper.succeedWhen(() -> {
            if (AlchemyScaffold.countStamped(s, helper, Items.LINGERING_POTION) < 4) {
                throw new net.minecraft.gametest.framework.GameTestAssertException("等待滞留成品 4 瓶");
            }
            var stand = s.stand(helper, s.standRels().get(0));
            for (int i = 0; i < 3; i++) {
                if (!stand.getItem(i).isEmpty()) {
                    helper.fail("瓶槽未清空: slot " + i + " = " + stand.getItem(i).getItem());
                }
            }
            if (!stand.getItem(3).isEmpty()) {
                helper.fail("料槽残留（龙息玻璃瓶未收走）: " + stand.getItem(3).getItem());
            }
        });
    }

    /** 换单立即生效 + 复用：延时链第二步完成后改喷溅——基础药**不重酿**，直接转火药。 */
    @GameTest(template = "splash11x4x11", timeoutTicks = 24000)
    public static void orderChangeReuseMidChain(GameTestHelper helper) {
        var s = AlchemyScaffold.prepareTown(helper, new BlockPos(1, 0, 1), new BlockPos(9, 0, 9), 1);
        AlchemyScaffold.stockChest(s, helper, false, 1); // 无龙息：断掉"重开滞留链"的退路
        var r = AlchemyScaffold.spawnAlchemist(s, helper,
                "alch|minecraft:swiftness|long", new BlockPos(4, 1, 5));
        helper.succeedWhen(() -> {
            // 成品优先：出了 4 瓶喷溅就直接终检（镇民入库后会立刻开下一轮，
            // 台子状态会往前走——先撞"等待基础药"分支就永远到不了成品检查）
            int splashDone = AlchemyScaffold.countStamped(s, helper, Items.SPLASH_POTION);
            if (splashDone >= 4) {
                if (AlchemyScaffold.countInChest(s, helper, Items.SUGAR) != 0) {
                    helper.fail("糖有剩余 = 链被重开（基础药未复用）");
                }
                if (AlchemyScaffold.countInChest(s, helper, Items.NETHER_WART) != 0) {
                    helper.fail("地狱疣有剩余");
                }
                if (AlchemyScaffold.countStamped(s, helper, Items.POTION) != 0) {
                    helper.fail("不应产出普通瓶成品");
                }
                return; // 全过 → succeed
            }
            var stand = s.stand(helper, s.standRels().get(0));
            if (stand == null || stand.getItem(0).isEmpty() || !stand.getItem(0).is(Items.POTION)) {
                throw new net.minecraft.gametest.framework.GameTestAssertException("等待基础药上瓶（stand=" + describeStand(stand) + "）");
            }
            var c = stand.getItem(0).getOrDefault(DataComponents.POTION_CONTENTS,
                    PotionContents.EMPTY);
            if (c.potion().orElse(null) != SWIFT) {
                throw new net.minecraft.gametest.framework.GameTestAssertException("等待基础药上瓶（stand=" + describeStand(stand) + "）");
            }
            if (!"alch|minecraft:swiftness|splash"
                    .equals(r.getJobState().orderItem())) {
                r.getJobState().setOrderItem("alch|minecraft:swiftness|splash");
            }
            throw new net.minecraft.gametest.framework.GameTestAssertException("换单完成，等待喷溅成品 4 瓶");
        });
    }

    /** 多人抢台：两镇民三台——应各占一台并行生产，互不抢锁。 */
    @GameTest(template = "multi13x4x11", timeoutTicks = 30000)
    public static void multiResidentClaimDifferentStands(GameTestHelper helper) {
        var s = AlchemyScaffold.prepareTown(helper, new BlockPos(1, 0, 1), new BlockPos(11, 0, 9), 3);
        AlchemyScaffold.stockChest(s, helper, true, 2);
        AlchemyScaffold.spawnAlchemist(s, helper,
                "alch|minecraft:swiftness|splash", new BlockPos(3, 1, 4));
        AlchemyScaffold.spawnAlchemist(s, helper,
                "alch|minecraft:swiftness|splash", new BlockPos(5, 1, 4));
        int[] maxClaims = {0};
        helper.succeedWhen(() -> {
            int c = 0;
            for (BlockPos p : s.standRels()) {
                if (AlchemistGoal.claimedResidentAt(helper.absolutePos(p)) != null) {
                    c++;
                }
            }
            if (c > maxClaims[0]) {
                maxClaims[0] = c;
            }
            if (AlchemyScaffold.countStamped(s, helper, Items.SPLASH_POTION) < 8) {
                throw new net.minecraft.gametest.framework.GameTestAssertException("等待 8 瓶（两镇民各 4）");
            }
            if (maxClaims[0] < 2) {
                helper.fail("从未同时占用 ≥2 台（抢台失效），最大同时占用=" + maxClaims[0]);
            }
        });
    }

    /** 水瓶直酿全链（决策 #36）：虚弱=水瓶+腐蛛眼（1.21 底药是水不是粗制）。
     *  箱里**刻意不给地狱疣**——验证步链跳过地狱疣步、水瓶直接上主料。 */
    @GameTest(template = "flow11x4x11", timeoutTicks = 24000)
    public static void weaknessWaterDirectFlow(GameTestHelper helper) {
        var s = AlchemyScaffold.prepareTown(helper, new BlockPos(1, 0, 1), new BlockPos(9, 0, 9), 1);
        var chest = s.chest(helper);
        int slot = 0;
        for (int i = 0; i < 3 && slot < chest.getContainerSize(); i++, slot++) {
            chest.setItem(slot, PotionContents.createItemStack(Items.POTION, Potions.WATER));
        }
        chest.setItem(slot++, new ItemStack(Items.FERMENTED_SPIDER_EYE));
        chest.setItem(slot, new ItemStack(Items.BLAZE_POWDER));
        chest.setChanged();
        var brewer = AlchemyScaffold.spawnAlchemist(s, helper,
                "alch|minecraft:weakness|none", new BlockPos(4, 1, 5));
        helper.succeedWhen(() -> {
            if (AlchemyScaffold.countStamped(s, helper, Items.POTION,
                    net.minecraft.world.effect.MobEffects.WEAKNESS) < 4) {
                throw new net.minecraft.gametest.framework.GameTestAssertException(
                        "等待水瓶直酿 4 瓶盖章虚弱药水");
            }
            int credited = 0;
            for (net.minecraft.world.Container stock : java.util.List.<net.minecraft.world.Container>of(chest, brewer.getInventory())) {
                for (int slotIndex = 0; slotIndex < stock.getContainerSize(); slotIndex++) {
                    if (brewer.getUUID().equals(com.bmf.bmfstown.workmanship.WorkCredit.maker(stock.getItem(slotIndex)))) credited++;
                }
            }
            helper.assertTrue(credited == 4, "Each real brewed bottle and the fourth finished bottle retain the active maker");
        });
    }

    /** 直接走 Goal 的认领/中断路径，不等随机作息；单独批次，绝不改其他测试的时钟。 */
    private static AlchemistGoal claimForTest(GameTestHelper helper, com.bmf.bmfstown.entity.Resident resident) {
        resident.setNoAi(true);
        var level = helper.getLevel();
        long time = level.getDayTime();
        try {
            level.setDayTime(time + 1800); // 脚手架 2500 + 1800，覆盖最晚开工的镇民
            var goal = new AlchemistGoal(resident);
            helper.assertTrue(goal.canUse(), "应能认领酿造台");
            return goal;
        } finally {
            level.setDayTime(time);
        }
    }

    @GameTest(template = "multi13x4x11", batch = "alchemyCargo")
    public static void interruptedAlchemyRefundKeepsLegacyWater(GameTestHelper helper) {
        var s = AlchemyScaffold.prepareTown(helper, new BlockPos(1, 0, 1), new BlockPos(11, 0, 9), 1);
        var resident = AlchemyScaffold.spawnAlchemist(s, helper, "alch|minecraft:swiftness|splash",
                s.chestRel().north());
        var goal = claimForTest(helper, resident);
        var water = PotionContents.createItemStack(Items.POTION, Potions.WATER);
        water.setCount(3); // 旧 WorkCargo 中真实存在的一堆三瓶
        resident.getWorkCargo().add(water);
        resident.getJobState().setWorkerEnabled(false);
        goal.stop();
        helper.assertTrue(AlchemyScaffold.countInChest(s, helper, Items.POTION) == 3
                        && resident.getWorkCargo().isEmpty() && resident.getInventory().isEmpty(),
                "退给真实箱子必须三瓶齐全，货列和背包不留副本");
        helper.succeed();
    }

    @GameTest(template = "multi13x4x11", batch = "alchemyCargo")
    public static void oldInventoryWaterSurvivesPartialUnload(GameTestHelper helper) {
        var s = AlchemyScaffold.prepareTown(helper, new BlockPos(1, 0, 1), new BlockPos(11, 0, 9), 1);
        var original = new com.bmf.bmfstown.entity.profile.ResidentInventory();
        var water = PotionContents.createItemStack(Items.POTION, Potions.WATER);
        water.setCount(3);
        original.setItem(0, water);
        var registries = helper.getLevel().registryAccess();
        var loaded = new com.bmf.bmfstown.entity.profile.ResidentInventory();
        loaded.load(original.save(registries), registries);
        helper.assertTrue(loaded.getItem(0).getCount() == 3, "原有背包应确实载入超栈水瓶");
        var chest = s.chest(helper);
        for (int i = 1; i < chest.getContainerSize(); i++) {
            chest.setItem(i, new ItemStack(Items.STONE));
        }
        JobKit.unloadInto(chest, loaded, stack -> true);
        JobKit.unloadInto(chest, loaded, stack -> true); // 满箱重试仍不可扣料
        helper.assertTrue(AlchemyScaffold.countInChest(s, helper, Items.POTION) == 1
                        && loaded.getItem(0).getCount() == 2,
                "只剩一格应入一留二");
        chest.setItem(1, ItemStack.EMPTY);
        chest.setItem(2, ItemStack.EMPTY);
        JobKit.unloadInto(chest, loaded, stack -> true);
        helper.assertTrue(AlchemyScaffold.countInChest(s, helper, Items.POTION) == 3 && loaded.isEmpty(),
                "恢复空间后余量应无损入库");
        helper.succeed();
    }

    @GameTest(template = "multi13x4x11", batch = "alchemyCargo")
    public static void ordinaryCargoRespectsContainerLimits(GameTestHelper helper) {
        var target = new net.minecraft.world.SimpleContainer(3) {
            @Override public boolean canPlaceItem(int slot, ItemStack stack) {
                return slot != 0;
            }
            @Override public int getMaxStackSize(ItemStack stack) {
                return 8;
            }
        };
        target.setItem(1, new ItemStack(Items.SUGAR, 7));
        var sugar = new ItemStack(Items.SUGAR, 12);
        JobKit.storeItem(target, sugar);
        helper.assertTrue(target.getItem(0).isEmpty() && target.getItem(1).getCount() == 8
                        && target.getItem(2).getCount() == 8 && sugar.getCount() == 3,
                "禁槽不写，普通堆只补至容器上限，余量保留");
        helper.succeed();
    }

    @GameTest(template = "multi13x4x11", batch = "alchemyCargo")
    public static void alchemyResumeDoesNotTakeTheOtherBatch(GameTestHelper helper) {
        var s = AlchemyScaffold.prepareTown(helper, new BlockPos(1, 0, 1), new BlockPos(11, 0, 9), 1);
        AlchemyScaffold.stockChest(s, helper, false, 1); // 另一位镇民的一套完整原料
        s.chest(helper).setItem(13, new ItemStack(Items.SUGAR)); // 续作只差这一步
        var stand = s.stands(helper).getFirst();
        for (int i = 0; i < 3; i++) {
            stand.setItem(i, PotionContents.createItemStack(Items.POTION, Potions.AWKWARD));
        }
        var resident = AlchemyScaffold.spawnAlchemist(s, helper, "alch|minecraft:swiftness|splash",
                s.standRels().getFirst().north());
        var goal = claimForTest(helper, resident);
        goal.start();
        goal.tick(); // 按台上三瓶粗制药水续作
        goal.tick(); // 只缺糖
        goal.tick(); // 找到柜子
        resident.moveTo(helper.absolutePos(s.chestRel().north()).getBottomCenter());
        for (int i = 0; i < 14; i++) {
            goal.tick();
        }
        var cargo = resident.getWorkCargo();
        helper.assertTrue(cargo.size() == 1 && cargo.getFirst().is(Items.SUGAR) && cargo.getFirst().getCount() == 1
                        && AlchemyScaffold.countInChest(s, helper, Items.POTION) == 3
                        && AlchemyScaffold.countInChest(s, helper, Items.SUGAR) == 1
                        && AlchemyScaffold.countInChest(s, helper, Items.BLAZE_POWDER) == 1,
                "补糖不得重复拿糖，或顺带拿走另一炉的原料");
        resident.getJobState().setWorkerEnabled(false);
        goal.stop();
        helper.succeed();
    }

    private static String describeStand(
            net.minecraft.world.level.block.entity.BrewingStandBlockEntity stand) {
        if (stand == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < 5; i++) {
            ItemStack st = stand.getItem(i);
            sb.append(st.isEmpty() ? "-" : st.getItem().toString());
            if (i < 4) {
                sb.append(", ");
            }
        }
        return sb.append("]").toString();
    }
}
