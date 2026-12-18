package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.LayeredCauldronBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;

/**
 * 水源站补水资源行为用例（2026-11-07 用户委托，决策 #34 验收）：
 * 箱里**只给空瓶不给水瓶**，考 NPC 的取水能力——
 * 取空瓶 → 寻路到登记的水源站 → 模拟装水（材料账做实）→ 回台酿造 → 入库。
 *
 * <p>四种形态各一测：水源方块（围栏防流溢）/ 橡树叶含水 / 红树叶含水 /
 * 含水炼药锅（3 格水恰好被 3 瓶取尽 → 断言空锅，账实相符的铁证）。
 * 订单用最便宜的迅捷药水（地狱疣+糖两步），成功口径 = 4 瓶盖章成品
 * （一套料 3 瓶酿 + 1 瓶手艺补，决策 #27）。
 *
 * <p>轮询统一 {@code helper.succeedWhen}（铁律：只抛 GameTestAssertException；
 * 硬断言用 helper.fail）。
 */
@GameTestHolder(BmfTown.MOD_ID)
public class AlchemistWaterTests {

    /** 水源站统一摆位：与酿造台（8,1,9）/箱子（2,1,9）对角，强迫 NPC 真寻路过去。 */
    private static final BlockPos STATION_REL = new BlockPos(2, 1, 2);

    /** 水源方块的防流溢围栏（水源会横向流动；底=地面、顶=空气，围住四面即可）。 */
    private static final BlockPos[] CURB = {
            new BlockPos(1, 1, 2), new BlockPos(3, 1, 2),
            new BlockPos(2, 1, 1), new BlockPos(2, 1, 3)
    };

    /** 水源方块：登记 → 取空瓶 → 装水 → 酿造 4 瓶；站本体（水源）不消耗。 */
    @GameTest(template = "water11x4x11", timeoutTicks = 24000)
    public static void refillFromWaterSourceBlock(GameTestHelper helper) {
        var s = baseScene(helper);
        for (BlockPos p : CURB) {
            helper.setBlock(p, Blocks.STONE_BRICKS);
        }
        helper.setBlock(STATION_REL, Blocks.WATER);
        registerStation(s, helper);
        AlchemyScaffold.spawnAlchemist(s, helper,
                "alch|minecraft:swiftness|none", new BlockPos(4, 1, 5));
        helper.succeedWhen(() -> {
            BlockState st = helper.getBlockState(STATION_REL);
            if (!(st.is(Blocks.WATER) && st.getFluidState().isSource())) {
                helper.fail("水源方块不应被消耗: " + st.getBlock());
            }
            assertFourStamped(s, helper);
        });
    }

    /** 橡树叶含水方块：同链路；树叶含水状态保持（无限水源，不消耗）。 */
    @GameTest(batch = "alchemy_workflow", template = "water11x4x11", timeoutTicks = 24000)
    public static void refillFromWaterloggedOakLeaves(GameTestHelper helper) {
        var s = baseScene(helper);
        helper.setBlock(STATION_REL, Blocks.OAK_LEAVES.defaultBlockState()
                .setValue(LeavesBlock.WATERLOGGED, true)
                .setValue(LeavesBlock.PERSISTENT, true)); // PERSISTENT 防衰减干扰
        registerStation(s, helper);
        AlchemyScaffold.spawnAlchemist(s, helper,
                "alch|minecraft:swiftness|none", new BlockPos(4, 1, 5));
        helper.succeedWhen(() -> {
            BlockState st = helper.getBlockState(STATION_REL);
            if (!st.is(Blocks.OAK_LEAVES)
                    || !st.getValue(LeavesBlock.WATERLOGGED)) {
                helper.fail("含水橡树叶不应被消耗: " + st.getBlock());
            }
            assertFourStamped(s, helper);
        });
    }

    /** 红树叶含水方块（红树林口径，1.21 唯一天然生成含水树叶的树种）：同链路。 */
    @GameTest(template = "water11x4x11", timeoutTicks = 24000)
    public static void refillFromWaterloggedMangroveLeaves(GameTestHelper helper) {
        var s = baseScene(helper);
        helper.setBlock(STATION_REL, Blocks.MANGROVE_LEAVES.defaultBlockState()
                .setValue(LeavesBlock.WATERLOGGED, true)
                .setValue(LeavesBlock.PERSISTENT, true));
        registerStation(s, helper);
        AlchemyScaffold.spawnAlchemist(s, helper,
                "alch|minecraft:swiftness|none", new BlockPos(4, 1, 5));
        helper.succeedWhen(() -> {
            BlockState st = helper.getBlockState(STATION_REL);
            if (!st.is(Blocks.MANGROVE_LEAVES)
                    || !st.getValue(LeavesBlock.WATERLOGGED)) {
                helper.fail("含水红树叶不应被消耗: " + st.getBlock());
            }
            assertFourStamped(s, helper);
        });
    }

    /**
     * 含水炼药锅（3 格水）：账实相符铁证——3 瓶缺口恰好取尽 3 格水，
     * 断言成品 4 瓶 **且** 锅变成空锅（Blocks.CAULDRON）。
     */
    @GameTest(batch = "alchemy_refill_cauldron", template = "water11x4x11", timeoutTicks = 24000)
    public static void refillDrainsWaterCauldron(GameTestHelper helper) {
        var s = baseScene(helper);
        helper.setBlock(STATION_REL, Blocks.WATER_CAULDRON.defaultBlockState()
                .setValue(LayeredCauldronBlock.LEVEL, 3));
        registerStation(s, helper);
        var brewer = AlchemyScaffold.spawnAlchemist(s, helper,
                "alch|minecraft:swiftness|none", new BlockPos(4, 1, 5));
        // This fixture exercises finite water accounting, not the random shift of a late riser.
        brewer.getStatus().setAxis(com.bmf.bmfstown.entity.profile.PersonalityAxis.CHRONO, 50);
        helper.succeedWhen(() -> {
            // 先等成品（批量完成前锅可能还没被动过）
            if (AlchemyScaffold.countStamped(s, helper, Items.POTION) < 4) {
                if (helper.getTick() < 23990) throw new GameTestAssertException("等待补水酿造");
                throw new GameTestAssertException("等待空瓶补水链产出 4 瓶盖章迅捷药水"
                        + "; dayTime=" + helper.getLevel().getDayTime()
                        + "; work=" + java.util.Arrays.toString(brewer.workWindow())
                        + "; relativePos=" + helper.relativePos(brewer.blockPosition())
                        + "; alive=" + brewer.isAlive() + "; suspended=" + brewer.jobSuspended()
                        + "; water=" + helper.getBlockState(STATION_REL)
                        + "; stamped=" + AlchemyScaffold.countStamped(s, helper, Items.POTION)
                        + "; chestFuel=" + AlchemyScaffold.countInChest(s, helper, Items.BLAZE_POWDER));
            }
            BlockState st = helper.getBlockState(STATION_REL);
            if (!st.is(Blocks.CAULDRON)) {
                helper.fail("3 格水应被 3 瓶取尽变空锅，实际: " + st.getBlock());
            }
        });
    }

    /**
     * 两步腐化链订单（瞬间伤害）+ 只给空瓶（2026-11-07 用户实测场景）：
     * 伤害=两步链（地狱疣→中间药→腐蛛眼），比普通药水多要链料——
     * 验证 #34 补水与 #35 目录泛化**叠加**端到端：取空瓶→装水→三步酿造→4 瓶入库。
     * 箱里把两步链两种可能路径的料都备齐（蜘蛛眼/腐蛛眼/闪烁西瓜）。
     */
    @GameTest(template = "water11x4x11", timeoutTicks = 24000)
    public static void refillFeedsTwoStepHarming(GameTestHelper helper) {
        var s = baseScene(helper);
        var chest = s.chest(helper);
        chest.setItem(4, new ItemStack(Items.SPIDER_EYE));
        chest.setItem(5, new ItemStack(Items.FERMENTED_SPIDER_EYE));
        chest.setItem(6, new ItemStack(Items.GLISTERING_MELON_SLICE));
        chest.setChanged();
        for (BlockPos p : CURB) {
            helper.setBlock(p, Blocks.STONE_BRICKS);
        }
        helper.setBlock(STATION_REL, Blocks.WATER);
        registerStation(s, helper);
        AlchemyScaffold.spawnAlchemist(s, helper,
                "alch|minecraft:harming|none", new BlockPos(4, 1, 5));
        helper.succeedWhen(() -> {
            if (AlchemyScaffold.countStamped(s, helper, Items.POTION,
                    net.minecraft.world.effect.MobEffects.HARM) < 4) {
                throw new GameTestAssertException(
                        "等待空瓶补水链产出 4 瓶盖章瞬间伤害（两步腐化链 + 补水叠加）");
            }
        });
    }

    /**
     * 用户实测对照（2026-11-07 决策 #37）：箱里"有蜘蛛眼、**没腐蛛眼**"——
     * 瞬间伤害=两步链（地狱疣→中间药→腐蛛眼），链料缺一样 NPC 就该停等；
     * 水瓶已先装好在背包是正常中间态（先取水再取料的既定次序）。
     * 柔性选链（#37）下箱里有蜘蛛眼 → 走剧毒路径，仍因缺腐蛛眼停等；
     * 断言 600t 内不得产出瞬间伤害（缺腐蛛眼能酿出=有 bug）。
     * 正路径（料全齐）用例见 {@link #refillFeedsTwoStepHarming}。
     */
    @GameTest(template = "water11x4x11", timeoutTicks = 700)
    public static void harmingStallsWithoutFSE(GameTestHelper helper) {
        var s = baseScene(helper);
        var chest = s.chest(helper);
        chest.setItem(4, new ItemStack(Items.SPIDER_EYE)); // 蜘蛛眼有
        // 刻意不给腐蛛眼（FERMENTED_SPIDER_EYE）
        for (BlockPos p : CURB) {
            helper.setBlock(p, Blocks.STONE_BRICKS);
        }
        helper.setBlock(STATION_REL, Blocks.WATER);
        registerStation(s, helper);
        AlchemyScaffold.spawnAlchemist(s, helper,
                "alch|minecraft:harming|none", new BlockPos(4, 1, 5));
        helper.startSequence().thenExecuteAfter(600, () -> {
            if (AlchemyScaffold.countStamped(s, helper, Items.POTION,
                    net.minecraft.world.effect.MobEffects.HARM) >= 1) {
                helper.fail("缺腐蛛眼不应产出瞬间伤害（NPC 应停等，点名播报腐蛛眼）");
            }
        }).thenSucceed();
    }

    /** Finite water must stay work stock across a real goal stop away from the chest. */
    @GameTest(batch = "alchemy_finite_water_resume", template = "water11x4x11", timeoutTicks = 5000)
    public static void finiteWaterSurvivesInterruptedRefillAwayFromChest(GameTestHelper helper) {
        var base = AlchemyScaffold.prepareTown(helper,
                new BlockPos(1, 0, 1), new BlockPos(9, 0, 9), 1);
        // Place the registered chest diagonally across from the cauldron so that an
        // adjacent pause cannot hit the legitimate return range even after a few ticks.
        helper.setBlock(base.chestRel(), Blocks.AIR);
        base.town().workshop().containers.remove(helper.absolutePos(base.chestRel()).asLong());
        var chestRel = new BlockPos(9, 1, 9);
        helper.setBlock(chestRel, Blocks.CHEST);
        base.town().workshop().containers.add(helper.absolutePos(chestRel).asLong());
        var s = new AlchemyScaffold.Setup(base.town(), base.residents(), base.standRels(),
                chestRel, base.floorMin(), base.floorMax());
        stockEmpties(s, helper);
        var chest = s.chest(helper);
        chest.setItem(2, new ItemStack(Items.GOLDEN_CARROT));
        chest.setChanged();
        helper.setBlock(STATION_REL, Blocks.WATER_CAULDRON.defaultBlockState()
                .setValue(LayeredCauldronBlock.LEVEL, 3));
        registerStation(s, helper);

        var brewer = AlchemyScaffold.spawnAlchemist(s, helper,
                "alch|minecraft:night_vision|none", new BlockPos(4, 1, 5));
        brewer.getTraitState().setTraitForCommand(com.bmf.bmfstown.entity.profile.TraitType.GHOSTWRITER);
        brewer.getStatus().setAxis(com.bmf.bmfstown.entity.profile.PersonalityAxis.CHRONO, 50);
        brewer.getStatus().setHunger(com.bmf.bmfstown.entity.domain.Status.MAX_HUNGER);
        var lunch = new ItemStack(Items.GOLDEN_CARROT);
        lunch.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,
                net.minecraft.network.chat.Component.literal("Personal lunch"));
        brewer.getInventory().setItem(0, lunch.copy());

        var water = net.minecraft.world.item.alchemy.PotionContents.createItemStack(Items.POTION,
                net.minecraft.world.item.alchemy.Potions.WATER);
        java.util.function.Predicate<ItemStack> isWater = stack -> ItemStack.isSameItemSameComponents(stack, water);
        java.util.function.IntSupplier personalWater = () -> java.util.stream.IntStream
                .range(0, brewer.getInventory().getContainerSize())
                .map(i -> { var stack = brewer.getInventory().getItem(i); return isWater.test(stack) ? stack.getCount() : 0; })
                .sum();
        java.util.function.IntSupplier pendingWater = () -> {
            var tag = brewer.saveWithoutId(new net.minecraft.nbt.CompoundTag());
            int count = 0;
            for (var entry : tag.getList("WorkshopReturns", net.minecraft.nbt.Tag.TAG_COMPOUND)) {
                var queued = (net.minecraft.nbt.CompoundTag) entry;
                if (!queued.hasUUID("Town") || !s.town().id().equals(queued.getUUID("Town"))) continue;
                var stack = ItemStack.parse(brewer.registryAccess(), queued.getCompound("Stack")).orElse(ItemStack.EMPTY);
                if (isWater.test(stack)) count += stack.getCount();
            }
            return count;
        };
        var chestBefore = new java.util.ArrayList<ItemStack>();
        var stand = s.stand(helper, s.standRels().getFirst());
        var resumedIntoRealStand = new boolean[1];
        helper.onEachTick(() -> {
            for (int i = 0; i < 3; i++) if (isWater.test(stand.getItem(i))) resumedIntoRealStand[0] = true;
        });
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(helper.getBlockState(STATION_REL).is(Blocks.CAULDRON)
                                && brewer.getWorkCargo().stream().filter(isWater).mapToInt(ItemStack::getCount).sum() == 3,
                        "fixture must physically fill exactly three work bottles before interruption"))
                .thenExecute(() -> {
                    helper.assertTrue(!com.bmf.bmfstown.entity.NavOps.canInteract(brewer,
                                    helper.absolutePos(s.chestRel()), com.bmf.bmfstown.entity.JobKit.RETURN_REACH),
                            "fixture must pause away from the registered chest");
                    helper.assertTrue(!resumedIntoRealStand[0] && personalWater.getAsInt() == 0,
                            "test must interrupt before depositing water or changing personal inventory");
                    for (int i = 0; i < chest.getContainerSize(); i++) chestBefore.add(chest.getItem(i).copy());
                    brewer.getJobState().setWorkerEnabled(false);
                })
                .thenExecuteAfter(6, () -> {
                    for (int i = 0; i < chest.getContainerSize(); i++) {
                        helper.assertTrue(ItemStack.matches(chestBefore.get(i), chest.getItem(i)),
                                "interrupt must not debit or return work stock to a chest out of reach");
                    }
                    helper.assertTrue(!resumedIntoRealStand[0] && personalWater.getAsInt() == 0
                                    && brewer.getWorkCargo().stream().noneMatch(isWater) && pendingWater.getAsInt() == 3,
                            "stopping away from the chest must preserve the three water bottles in saved town-owned cargo, never personal stock");
                    brewer.getJobState().setWorkerEnabled(true);
                })
                .thenWaitUntil(() -> helper.assertTrue(AlchemyScaffold.countStamped(s, helper, Items.POTION,
                                net.minecraft.world.effect.MobEffects.NIGHT_VISION) >= 4,
                        "after re-enabling work, resume the original finite-water batch and deposit its actual products"))
                .thenExecuteAfter(100, () -> {
                    helper.assertTrue(resumedIntoRealStand[0], "recovered water must enter an actual brewing stand");
                    helper.assertTrue(AlchemyScaffold.countStamped(s, helper, Items.POTION,
                                    net.minecraft.world.effect.MobEffects.NIGHT_VISION) == 4,
                            "exactly one four-bottle batch may be delivered");
                    helper.assertTrue(helper.getBlockState(STATION_REL).is(Blocks.CAULDRON)
                                    && personalWater.getAsInt() == 0
                                    && brewer.getWorkCargo().stream().noneMatch(isWater) && pendingWater.getAsInt() == 0
                                    && ItemStack.matches(lunch, brewer.getInventory().getItem(0)),
                            "finite water must be consumed once, with no stranded water or diversion of identical personal food");
                })
                .thenSucceed();
    }

    /** Old cargo still loads; saved pending returns stay segregated by owner town and from private inventory. */
    @GameTest(batch = "alchemy_saved_returns", template = "water11x4x11", timeoutTicks = 1200)
    public static void savedWorkshopReturnsKeepTownAndInventoryBoundaries(GameTestHelper helper) {
        var scene = AlchemyScaffold.prepareTown(helper,
                new BlockPos(1, 0, 1), new BlockPos(9, 0, 9), 1);
        var level = helper.getLevel();
        var chest = scene.chest(helper);
        var brewer = AlchemyScaffold.spawnAlchemist(scene, helper,
                "alch|minecraft:night_vision|none", scene.chestRel().north());
        brewer.getTraitState().setTraitForCommand(com.bmf.bmfstown.entity.profile.TraitType.GHOSTWRITER);
        brewer.getStatus().setHunger(com.bmf.bmfstown.entity.domain.Status.MAX_HUNGER);
        brewer.getJobState().setWorkerEnabled(false);
        var lunch = new ItemStack(Items.BREAD);
        brewer.getInventory().setItem(0, lunch.copy());
        brewer.getWorkCargo().add(new ItemStack(Items.PAPER, 4));

        var old = brewer.saveWithoutId(new net.minecraft.nbt.CompoundTag()).copy();
        helper.assertTrue(!old.contains("WorkshopReturns"), "fresh state must not add an empty saved field");
        brewer.getJobState().setTakesTownOrders(true);
        brewer.load(old.copy());
        helper.assertTrue(brewer.getWorkCargo().stream().filter(s -> s.is(Items.PAPER))
                                .mapToInt(ItemStack::getCount).sum() == 4
                        && ItemStack.matches(lunch, brewer.getInventory().getItem(0)),
                "legacy NBT without WorkshopReturns preserves existing work cargo and personal stock");
        helper.assertTrue(!brewer.getJobState().takesTownOrders() && !brewer.getJobState().workerEnabled(),
                "loading a job state replaces absent keys instead of retaining a later order opt-in");
        var localOwner = scene.town().id();
        var otherOwner = java.util.UUID.randomUUID();
        var entries = new net.minecraft.nbt.ListTag();
        java.util.function.BiConsumer<java.util.UUID, ItemStack> add = (owner, stack) -> {
            var row = new net.minecraft.nbt.CompoundTag();
            row.putUUID("Town", owner);
            row.put("Stack", stack.save(brewer.registryAccess()));
            entries.add(row);
        };
        add.accept(localOwner, new ItemStack(Items.PRISMARINE_SHARD, 2));
        add.accept(otherOwner, new ItemStack(Items.AMETHYST_SHARD, 3));
        old.put("WorkshopReturns", entries);
        brewer.load(old.copy());
        var persisted = brewer.saveWithoutId(new net.minecraft.nbt.CompoundTag());
        var savedRows = persisted.getList("WorkshopReturns", net.minecraft.nbt.Tag.TAG_COMPOUND);
        helper.assertTrue(savedRows.size() == 2 && savedRows.containsAll(entries),
                "both recorded owner compartments with exact item counts must survive a clean save");
        brewer.load(persisted);
        var deathSite = new net.minecraft.core.BlockPos[1];
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(com.bmf.bmfstown.town.WorkshopInventory.count(chest,
                                Items.PRISMARINE_SHARD) == 2,
                        "only goods owned by the current town may unload into its reachable registered chest"))
                .thenExecuteAfter(25, () -> {
                    var remainder = brewer.saveWithoutId(new net.minecraft.nbt.CompoundTag())
                            .getList("WorkshopReturns", net.minecraft.nbt.Tag.TAG_COMPOUND);
                    helper.assertTrue(com.bmf.bmfstown.town.WorkshopInventory.count(chest, Items.PRISMARINE_SHARD) == 2
                                    && com.bmf.bmfstown.town.WorkshopInventory.count(chest, Items.AMETHYST_SHARD) == 0
                                    && remainder.size() == 1 && remainder.getCompound(0).hasUUID("Town")
                                    && remainder.getCompound(0).getUUID("Town").equals(otherOwner),
                            "after settlement, exactly the other town's cargo remains, not a duplicate receipt");
                    helper.assertTrue(brewer.getWorkCargo().stream().filter(s -> s.is(Items.PAPER))
                                    .mapToInt(ItemStack::getCount).sum() == 4
                                    && ItemStack.matches(lunch, brewer.getInventory().getItem(0)),
                            "settlement must not consume old work cargo or personal inventory");
                    deathSite[0] = brewer.blockPosition();
                    brewer.hurt(level.damageSources().genericKill(), Float.MAX_VALUE);
                    helper.assertTrue(!brewer.isAlive(), "actual resident death must happen");
                })
                .thenExecuteAfter(4, () -> {
                    int returnedOnDeath = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                                    new net.minecraft.world.phys.AABB(deathSite[0]).inflate(3),
                                    e -> e.getItem().is(Items.AMETHYST_SHARD))
                            .stream().mapToInt(e -> e.getItem().getCount()).sum();
                    helper.assertTrue(returnedOnDeath == 3
                                    && brewer.saveWithoutId(new net.minecraft.nbt.CompoundTag())
                                            .getList("WorkshopReturns", net.minecraft.nbt.Tag.TAG_COMPOUND).isEmpty()
                                    && com.bmf.bmfstown.town.WorkshopInventory.count(chest, Items.PRISMARINE_SHARD) == 2,
                            "unreturned goods drop exactly once at death and do not affect the already delivered cargo");
                }).thenSucceed();
    }

    // ==========================================================
    //  场景脚手架（本地件：水箱不带水瓶，只给空瓶）
    // ==========================================================

    /** 地面+箱子+1 酿造台+镇（复用 AlchemyScaffold），登记表先不挂水源站。 */
    private static AlchemyScaffold.Setup baseScene(GameTestHelper helper) {
        var s = AlchemyScaffold.prepareTown(helper,
                new BlockPos(1, 0, 1), new BlockPos(9, 0, 9), 1);
        stockEmpties(s, helper);
        return s;
    }

    /**
     * 箱料：空瓶 ×8 + 地狱疣 + 糖 + 烈焰粉 ×4——**刻意不给水瓶**（考验取水）。
     * 余量放大（2026-11-16 #68 回归实证）：并行的其他测试镇推日 → 全局日翻动
     * → 本镇炼金个人工作窗瞬间出窗 → stop() 释放认领 → mixin 把酿造台燃料
     * 计数清零（防白嫖）→ 重开工"定点补燃料"要新烈焰粉——只给 1 根必被
     * 重启风暴饿死（canContinueToUse 纯时序抖动，非用例目标）。测试意图
     * （无水瓶靠水源站补水）不受影响。
     */
    private static void stockEmpties(AlchemyScaffold.Setup s, GameTestHelper helper) {
        var chest = s.chest(helper);
        chest.setItem(0, new ItemStack(Items.GLASS_BOTTLE, 8));
        chest.setItem(1, new ItemStack(Items.NETHER_WART));
        chest.setItem(2, new ItemStack(Items.SUGAR));
        chest.setItem(3, new ItemStack(Items.BLAZE_POWDER, 4));
        chest.setChanged();
    }

    private static void registerStation(AlchemyScaffold.Setup s, GameTestHelper helper) {
        s.town().workshop().waterSources.add(helper.absolutePos(STATION_REL).asLong());
    }

    /** 成功口径：4 瓶盖章迅捷药水（迅捷有 customEffects，countStamped 可识别）。 */
    private static void assertFourStamped(AlchemyScaffold.Setup s, GameTestHelper helper) {
        if (AlchemyScaffold.countStamped(s, helper, Items.POTION) < 4) {
            throw new GameTestAssertException(
                    "等待空瓶补水链产出 4 瓶盖章迅捷药水（取空瓶→水源站装水→酿造→入库）");
        }
    }
}
