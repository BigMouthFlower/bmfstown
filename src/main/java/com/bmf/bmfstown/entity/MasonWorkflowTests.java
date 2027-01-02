package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.ModItems;
import com.bmf.bmfstown.entity.profile.Perks;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.SkillType;
import com.bmf.bmfstown.entity.profile.TraitType;
import com.bmf.bmfstown.material.MasonMaterials;
import com.bmf.bmfstown.material.MasonRecycling;
import com.bmf.bmfstown.gametest.NoticeTests;
import com.bmf.bmfstown.gametest.SpeechTests.Ear;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.unlock.UnlockState;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.StonecutterMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MasonWorkflowTests {
    private static final String ROOM = "fireworkstests.room13x6x11";
    private static final BlockPos POST = new BlockPos(5, 1, 4);
    private static final BlockPos FIRST = new BlockPos(4, 1, 4);
    private static final BlockPos SECOND = new BlockPos(6, 1, 4);

    @GameTest(template = ROOM)
    public static void lockedExchangeRejectsTakeAndShiftMove(GameTestHelper helper) {
        var scene = scene(helper);
        var level = helper.getLevel();
        var player = helper.makeMockPlayer(GameType.SURVIVAL);
        var menu = new StonecutterMenu(1, player.getInventory(), ContainerLevelAccess.create(level, scene.post()));
        menu.getSlot(StonecutterMenu.INPUT_SLOT).set(new ItemStack(ModItems.MATERIAL_STONE.get(), 2));
        int granite = indexOf(helper, menu, Items.GRANITE);
        menu.clickMenuButton(player, granite);
        helper.assertTrue(!menu.getSlot(StonecutterMenu.RESULT_SLOT).hasItem(), "Unknown stone must not produce a result");
        helper.assertTrue(menu.quickMoveStack(player, StonecutterMenu.RESULT_SLOT).isEmpty(), "Shift move denied before discovery");
        var unlocks = UnlockState.get(level);
        String family = MasonMaterials.Family.GRANITE.unlockId();
        helper.assertTrue(unlocks.unlockIfNew(level, scene.town().id(), family), "Discover granite in this town");
        menu.clickMenuButton(player, granite);
        helper.assertTrue(menu.getSlot(StonecutterMenu.RESULT_SLOT).getItem().is(Items.GRANITE), "Discovery opens result");
        unlocks.lock(level, scene.town().id(), family);
        helper.assertTrue(!menu.getSlot(StonecutterMenu.RESULT_SLOT).mayPickup(player), "Stale result must not be picked up");
        helper.assertTrue(menu.quickMoveStack(player, StonecutterMenu.RESULT_SLOT).isEmpty(), "Stale shift move denied");
        helper.assertTrue(menu.getSlot(StonecutterMenu.INPUT_SLOT).getItem().getCount() == 2, "Denial cannot spend currency");
        menu.clickMenuButton(player, indexOf(helper, menu, Items.STONE));
        helper.assertTrue(menu.getSlot(StonecutterMenu.RESULT_SLOT).getItem().is(Items.STONE), "Basic stone stays available");
        for (int slot = 0; slot < player.getInventory().items.size(); slot++) {
            player.getInventory().setItem(slot, new ItemStack(Items.DIRT, 64));
        }
        player.getInventory().setItem(0, new ItemStack(Items.STONE_SLAB, 63));
        menu.clickMenuButton(player, indexOf(helper, menu, Items.STONE_SLAB));
        helper.assertTrue(menu.quickMoveStack(player, StonecutterMenu.RESULT_SLOT).isEmpty()
                && player.getInventory().getItem(0).getCount() == 63
                && menu.getSlot(StonecutterMenu.INPUT_SLOT).getItem().getCount() == 2,
                "An output of two pieces must not start a shift move with room for only one");
        helper.succeed();
    }

    @GameTest(template = ROOM)
    public static void miningSampleInBackpackUnlocksOnlyItsTown(GameTestHelper helper) {
        var scene = scene(helper);
        var level = helper.getLevel();
        int[] notices = {0, 0};
        var player = new net.neoforged.neoforge.common.util.FakePlayer(level,
                new com.mojang.authlib.GameProfile(UUID.randomUUID(), "mason_sample")) {
            @Override
            public void playNotifySound(SoundEvent sound, SoundSource source, float volume, float pitch) {
                if (sound == SoundEvents.EXPERIENCE_ORB_PICKUP) {
                    notices[1]++;
                }
            }
        };
        player.setPos(scene.post().getX() + 0.5, scene.post().getY(), scene.post().getZ() + 0.5);
        level.addNewPlayer(player);
        scene.town().addMember(player.getUUID(), "member");
        try (var ear = new Ear(level, scene.mason().position())) {
            player.getInventory().setItem(15, new ItemStack(Items.BASALT));
            com.bmf.bmfstown.unlock.JobHints.sense(scene.mason(), level);
            var unlocks = UnlockState.get(level);
            String family = MasonMaterials.Family.BASALT.unlockId();
            helper.assertTrue(unlocks.isUnlocked(scene.town().id(), family), "Sample in unselected inventory slot is noticed");
            helper.assertTrue(!unlocks.isUnlocked(UUID.randomUUID(), family), "Discovery is town-local");
            helper.assertTrue(player.getInventory().getItem(15).getCount() == 1, "Sample must remain in inventory");
            helper.assertTrue(discoveries(scene, ear).size() == 1
                            && NoticeTests.countKey(level, player.getUUID(),
                                    "material.bmfstown.family.basalt") == 1 && notices[1] == 1,
                    "A material discovery sends a mason line, one knowledge notice and unlock chime together");
            helper.assertTrue(discoveries(scene, ear).getFirst()
                    .contains("dialog.bmfstown.mason.material_discovery.basalt\""),
                    "The backpack discovery uses the basalt line addressed to the player");
            com.bmf.bmfstown.unlock.JobHints.sense(scene.mason(), level);
            helper.assertTrue(discoveries(scene, ear).size() == 1
                            && NoticeTests.countKey(level, player.getUUID(),
                                    "material.bmfstown.family.basalt") == 1 && notices[1] == 1,
                    "A known family must not announce again");
            var chest = box(helper, FIRST);
            chest.setItem(0, new ItemStack(Items.TUFF));
            helper.assertTrue(!MasonMaterials.inspectContainer(level, scene.mason(), helper.absolutePos(FIRST), chest)
                    && !unlocks.isUnlocked(scene.town().id(), MasonMaterials.Family.TUFF.unlockId()),
                    "When the mason is still speaking, leave the new sample for the next discovery");
        } finally {
            level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
        }
        helper.succeed();
    }

    @GameTest(template = ROOM)
    public static void aCrateDiscoveryAlsoCreatesABubble(GameTestHelper helper) {
        var scene = scene(helper);
        var chest = box(helper, FIRST);
        chest.setItem(0, new ItemStack(Items.BLACKSTONE_SLAB));
        chest.setItem(1, new ItemStack(Items.TUFF));
        var level = helper.getLevel();
        try (var ear = new Ear(level, scene.mason().position())) {
            helper.assertTrue(MasonMaterials.inspectContainer(level, scene.mason(), helper.absolutePos(FIRST), chest),
                    "A mason can announce samples found in the crate");
            var unlocks = UnlockState.get(level);
            helper.assertTrue(discoveries(scene, ear).size() == 1
                    && unlocks.isUnlocked(scene.town().id(), MasonMaterials.Family.BLACKSTONE.unlockId())
                    && unlocks.isUnlocked(scene.town().id(), MasonMaterials.Family.TUFF.unlockId()),
                    "New families from the same inspection share a spoken line and unlock together");
        }
        helper.succeed();
    }

    @GameTest(template = ROOM)
    public static void basaltFoundInCrateUsesItsOwnLine(GameTestHelper helper) {
        var scene = scene(helper);
        var chest = box(helper, FIRST);
        chest.setItem(0, new ItemStack(Items.POLISHED_BASALT));
        var level = helper.getLevel();
        try (var ear = new Ear(level, scene.mason().position())) {
            helper.assertTrue(MasonMaterials.inspectContainer(level, scene.mason(), helper.absolutePos(FIRST), chest)
                    && UnlockState.get(level).isUnlocked(scene.town().id(), MasonMaterials.Family.BASALT.unlockId()),
                    "A polished basalt sample unlocks the basalt family");
            var bubbles = discoveries(scene, ear);
            helper.assertTrue(bubbles.size() == 1 && bubbles.getFirst()
                    .contains("dialog.bmfstown.mason.material_discovery.basalt_container\""),
                    "A crate discovery uses the basalt line referring to the material itself");
        }
        helper.succeed();
    }

    private static java.util.List<String> discoveries(Scene scene, Ear ear) {
        return ear.linesFrom(scene.mason()).stream()
                .filter(text -> text.contains("dialog.bmfstown.mason.material_discovery")).toList();
    }

    @GameTest(template = ROOM)
    public static void crossBoxPlanReturnsOnlyCollectedStacksAfterReload(GameTestHelper helper) {
        var scene = scene(helper);
        var level = helper.getLevel();
        var goal = scene.mason().stonemasonGoalForTest();
        var first = box(helper, FIRST);
        var second = box(helper, SECOND);
        first.setItem(0, new ItemStack(Items.COBBLESTONE_SLAB));
        second.setItem(0, new ItemStack(Items.ANDESITE_SLAB));
        selectAdept(scene.mason(), Perks.HOMOGENIZATION);
        var plan = MasonSalvagePlanner.plan(level, scene.mason(), scene.town(), scene.post());
        helper.assertTrue(plan != null && plan.pickups().size() == 2 && plan.rounds().getFirst().count() == 1,
                "One slab from each box should form one currency unit");
        var pickup = plan.pickups().getFirst();
        Container actual = JobKit.containerAt(level, pickup.pos());
        Item takenItem = actual.getItem(0).getItem();
        helper.assertTrue(goal.take(actual, pickup), "First box must be physically debited");
        helper.assertTrue(actual.getItem(0).isEmpty(), "First box has been taken");
        var later = plan.pickups().getLast();
        Container changed = JobKit.containerAt(level, later.pos());
        changed.setItem(0, ItemStack.EMPTY);
        helper.assertTrue(!goal.take(changed, later), "Second box was emptied by somebody else");
        CompoundTag save = new CompoundTag();
        goal.saveCargo(save);
        goal.loadCargo(save);
        goal.recoverCargo(level);
        goal.recoverCargo(level);
        helper.assertTrue(actual.getItem(0).is(takenItem) && actual.getItem(0).getCount() == 1,
                "Reload returns exactly the material actually taken");
        helper.assertTrue(changed.getItem(0).isEmpty(), "The never-collected slab must not be restored");
        helper.succeed();
    }

    @GameTest(template = ROOM)
    public static void batchPlanUsesTwoOrdinaryRounds(GameTestHelper helper) {
        var scene = scene(helper);
        var chest = box(helper, FIRST);
        chest.setItem(0, new ItemStack(Items.STONE_BRICKS, 16));
        var level = helper.getLevel();
        var regular = MasonSalvagePlanner.plan(level, scene.mason(), scene.town(), scene.post());
        helper.assertTrue(regular != null && regular.rounds().size() == 1 && regular.rounds().getFirst().count() == 8,
                "Ordinary trip carries the existing eight batches");
        selectAdept(scene.mason(), Perks.BATCH_PROCESSING);
        var batch = MasonSalvagePlanner.plan(level, scene.mason(), scene.town(), scene.post());
        helper.assertTrue(batch != null && batch.pickups().size() == 1 && batch.rounds().size() == 2,
                "Batch processing collects both rounds in one trip");
        helper.assertTrue(batch.rounds().stream().allMatch(r -> r.inputCount() == 8 && r.count() == 8),
                "Each round keeps its own input and output count");
        helper.succeed();
    }

    @GameTest(template = ROOM)
    public static void specialtyExperienceCommitsOnceAndRespecReturnsSecondRound(GameTestHelper helper) {
        var scene = scene(helper);
        var level = helper.getLevel();
        var mason = scene.mason();
        // This empty template has no floor: provide a legal working tile for the manual goal ticks.
        helper.setBlock(POST.south().below(), Blocks.SMOOTH_STONE);
        var goal = mason.stonemasonGoalForTest();
        var chest = box(helper, FIRST);
        chest.setItem(0, new ItemStack(Items.COPPER_BLOCK, 16));
        selectAdept(mason, Perks.BATCH_PROCESSING);
        mason.getGrowth().setPerkChoice(ProfessionType.STONEMASON, Perks.NODE_SM_MASTER, Perks.METALLURGY);
        mason.getGrowth().setSkillXp(SkillType.MASONRY, 2400);
        mason.getStatus().setAxis(com.bmf.bmfstown.entity.profile.PersonalityAxis.FOCUS, 60);
        long originalTime = level.getDayTime();
        try {
            long atWork = originalTime - Math.floorMod(originalTime, 24000L) + mason.workWindow()[0] + 1;
            level.setDayTime(atWork);
            var calendar = com.bmf.bmfstown.calendar.TownCalendar.get(level);
            while (!calendar.isWorkday(level)) {
                atWork += 24000L;
                level.setDayTime(atWork);
            }
            helper.assertTrue(goal.canUse(), "The qualified mason should claim the cutter");
            goal.start();
            int expected = 2400 + 72 * com.bmf.bmfstown.config.Config.SALVAGE_XP_PER_UNIT.get();
            int remainingTicks = 900;
            while (goal.testSnapshot().pendingOut() == 0 && remainingTicks-- > 0) {
                goal.tick();
            }
            helper.assertTrue(goal.testSnapshot().heldCount() == 8, "First round commits, the second is still held");
            helper.assertTrue(mason.getGrowth().skillXp(SkillType.MASONRY) == expected, "Award actual output experience once");
            helper.assertTrue(mason.getGrowth().skillXp(SkillType.CRAFTING) == 0, "石工不再增长合成经验");
            mason.getGrowth().setPerkChoice(ProfessionType.STONEMASON, Perks.NODE_SM_MASTER, Perks.CRYSTALLOGRAPHY);
            goal.tick();
            goal.stop();
            helper.assertTrue(chest.getItem(0).is(Items.COPPER_BLOCK) && chest.getItem(0).getCount() == 8,
                    "Only the unprocessed blocks return");
            int ingots = 0;
            for (int slot = 0; slot < chest.getContainerSize(); slot++) {
                if (chest.getItem(slot).is(Items.COPPER_INGOT)) {
                    ingots += chest.getItem(slot).getCount();
                }
            }
            helper.assertTrue(ingots == 72 && mason.getGrowth().skillXp(SkillType.MASONRY) == expected,
                    "Respec protects the completed output without awarding experience again");
        } finally {
            level.setDayTime(originalTime);
        }
        helper.succeed();
    }

    @GameTest(template = ROOM)
    public static void eachSpecialtyIsSelectableAndUsesAuditedRecipes(GameTestHelper helper) {
        var mason = scene(helper).mason();
        var level = helper.getLevel();
        String node = Perks.NODE_SM_MASTER;
        mason.getGrowth().setSkillXp(SkillType.MASONRY, 2400);
        String[] branches = {Perks.METALLURGY, Perks.CRYSTALLOGRAPHY, Perks.SILICATE_TECHNOLOGY};
        Item[] inputs = {Items.CUT_COPPER_SLAB, Items.PRISMARINE_BRICK_SLAB, Items.RED_STAINED_GLASS_PANE};
        int[] sizes = {8, 2, 32};
        int[] counts = {9, 9, 3};
        for (int i = 0; i < branches.length; i++) {
            var rule = MasonRecycling.ruleOf(new ItemStack(inputs[i]));
            helper.assertTrue(rule != null && rule.batch() == sizes[i] && rule.amount() == counts[i], "Audited ratio");
            helper.assertTrue(!MasonRecycling.canUse(level, mason, rule), "Specialty is required");
            helper.assertTrue(Perks.canChoose(mason.getIdentity(), mason.getGrowth(), null, node, branches[i]), "Legal master option");
            mason.getGrowth().setPerkChoice(ProfessionType.STONEMASON, node, branches[i]);
            helper.assertTrue(MasonRecycling.canUse(level, mason, rule), "Active recipe audit must allow the selected specialty");
            if (branches[i].equals(Perks.CRYSTALLOGRAPHY)) {
                var quartz = MasonRecycling.ruleOf(new ItemStack(Items.QUARTZ_SLAB));
                helper.assertTrue(quartz != null && quartz.amount() == 2 && MasonRecycling.canUse(level, mason, quartz),
                        "Crystallography also covers quartz, including the installed recipe set");
            }
        }
        mason.getGrowth().setSkillXp(SkillType.MASONRY, 7500);
        helper.assertTrue(!Perks.canChoose(mason.getIdentity(), mason.getGrowth(), TraitType.FOOL_SAGE, node, "made_up"),
                "Even at maximum tier, an unknown branch must be rejected");
        helper.succeed();
    }

    @GameTest(template = ROOM)
    public static void localStoneRecoveryRequiresDiscoveryAndCannotUseCommonStone(GameTestHelper helper) {
        var scene = scene(helper);
        var level = helper.getLevel();
        var unlocks = UnlockState.get(level);
        var player = helper.makeMockPlayer(GameType.SURVIVAL);
        var menu = new StonecutterMenu(1, player.getInventory(), ContainerLevelAccess.create(level, scene.post()));
        var commonStone = new ItemStack(ModItems.MATERIAL_STONE.get());
        menu.getSlot(StonecutterMenu.INPUT_SLOT).set(commonStone.copy());
        for (var recipe : menu.getRecipes()) {
            var family = MasonMaterials.familyOf(recipe.value().getResultItem(level.registryAccess()));
            helper.assertTrue(family == null || family.usesCommonStone(), "Dedicated families have no common-stone recipe");
        }
        Item[] sources = {Items.TUFF, Items.BLACKSTONE, Items.BASALT};
        Item[] products = {Items.TUFF_BRICK_SLAB, Items.CRACKED_POLISHED_BLACKSTONE_BRICKS, Items.SMOOTH_BASALT};
        int[] batch = {2, 1, 1};
        var chest = box(helper, FIRST);
        for (int i = 0; i < sources.length; i++) {
            var raw = new ItemStack(sources[i]);
            var product = new ItemStack(products[i], batch[i]);
            var family = MasonMaterials.familyOf(product);
            var rule = MasonRecycling.ruleOf(product);
            helper.assertTrue(family != null && rule != null && rule.output() == sources[i]
                    && rule.batch() == batch[i] && rule.amount() == 1, "Audited same-family recovery");
            helper.assertTrue(MasonRecycling.ruleOf(raw) == null, "Recovered raw material is never recycled again");
            helper.assertTrue(!MasonRecycling.canUse(level, scene.mason(), rule), "Discovery is required");
            chest.setItem(0, product);
            var inspection = MasonSalvagePlanner.plan(level, scene.mason(), scene.town(), scene.post());
            helper.assertTrue(inspection != null && inspection.rounds().isEmpty(), "Unknown sample gets inspected before pickup");
            unlocks.unlockIfNew(level, scene.town().id(), family.unlockId());
            var plan = MasonSalvagePlanner.plan(level, scene.mason(), scene.town(), scene.post());
            helper.assertTrue(plan != null && plan.rounds().size() == 1 && plan.rounds().getFirst().output() == sources[i],
                    "Recovery is available after discovery at base skill");
            helper.assertTrue(!MasonMaterials.canExchange(level, scene.post(), commonStone, raw),
                    "Even a discovered family cannot be manufactured from common stone");
            helper.assertTrue(MasonMaterials.canExchange(level, scene.post(), raw, product), "Vanilla inputs remain permitted");
            unlocks.lock(level, scene.town().id(), family.unlockId());
            helper.assertTrue(!MasonRecycling.canUse(level, scene.mason(), rule), "Relock also blocks the selected rule");
        }
        helper.succeed();
    }

    private static int indexOf(GameTestHelper helper, StonecutterMenu menu, Item output) {
        for (int index = 0; index < menu.getRecipes().size(); index++) {
            if (menu.getRecipes().get(index).value().getResultItem(helper.getLevel().registryAccess()).is(output)) {
                return index;
            }
        }
        throw new AssertionError("Missing stonecutting output " + output);
    }

    private record Scene(Town town, Resident mason, BlockPos post) {}

    private static Scene scene(GameTestHelper helper) {
        var level = helper.getLevel();
        helper.setBlock(POST, Blocks.STONECUTTER);
        helper.setBlock(FIRST, Blocks.BARREL);
        helper.setBlock(SECOND, Blocks.BARREL);
        Town town = new Town(UUID.randomUUID(), "Mason test", "tester", level.dimension().location().toString(),
                helper.absolutePos(new BlockPos(1, 0, 1)), helper.absolutePos(new BlockPos(10, 4, 8)));
        TownSaveData.get(level).add(town);
        BlockPos post = helper.absolutePos(POST);
        town.workshop().stations.add(post.asLong());
        town.workshop().containers.add(helper.absolutePos(FIRST).asLong());
        town.workshop().containers.add(helper.absolutePos(SECOND).asLong());
        Resident mason = helper.spawn(ModEntities.RESIDENT.get(), new BlockPos(5, 1, 5));
        mason.getIdentity().setTownId(town.id());
        mason.getIdentity().setProfession(ProfessionType.STONEMASON);
        mason.syncClient();
        return new Scene(town, mason, post);
    }

    private static Container box(GameTestHelper helper, BlockPos pos) {
        return JobKit.containerAt(helper.getLevel(), helper.absolutePos(pos));
    }

    private static void selectAdept(Resident mason, String branch) {
        mason.getGrowth().setPerkChoice(ProfessionType.STONEMASON, Perks.NODE_SM_ADEPT, branch);
    }
}
