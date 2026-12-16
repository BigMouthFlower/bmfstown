package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.HungerSystem;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

/** Real server AI, small dining zone and barrel. No player, time, sleep or path manipulation. */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ForagingTests {
    private static final String ROOM = "fireworkstests.room13x6x11";
    private static final BlockPos BARREL = new BlockPos(9, 1, 5);

    private record Dining(GameTestHelper h, Town town, Container box) {
        Resident serve(BlockPos start, int hunger, ItemStack food) {
            var r = h.spawn(ModEntities.RESIDENT.get(), start);
            r.setInvulnerable(true);
            r.getIdentity().setTownId(town.id());
            r.getStatus().setHunger(hunger);
            r.getInventory().setItem(0, food);
            r.syncClient();
            return r;
        }

        // Idle residents may receive an unrelated handwritten volume. Verify the
        // actual provisions transferred, not whether there is anything in the pack.
        boolean restocked(Resident r) {
            int beef = r.getInventory().countItem(Items.COOKED_BEEF);
            int cod = r.getInventory().countItem(Items.COOKED_COD);
            return beef + cod > 0 && beef + box.countItem(Items.COOKED_BEEF) == 8
                    && cod + box.countItem(Items.COOKED_COD) == 8;
        }

        void finish(Resident... residents) {
            for (var r : residents) r.discard();
            TownSaveData.get(h.getLevel()).remove(town.id().toString(), null);
            h.succeed();
        }
    }

    private static Dining dining(GameTestHelper h) {
        var level = h.getLevel();
        var town = new Town(UUID.randomUUID(), "Dining", "tester", level.dimension().location().toString(),
                h.absolutePos(new BlockPos(0, 0, 0)), h.absolutePos(new BlockPos(12, 5, 10)));
        town.addZone(TownWandMode.DINING, new TownZone(UUID.randomUUID(), "Dining",
                h.absolutePos(new BlockPos(7, 1, 4)), h.absolutePos(new BlockPos(10, 2, 6))));
        TownSaveData.get(level).add(town);
        // The shared template is empty. Without a floor residents fall one block below
        // the dining zone and reach nearby barrels only through the failed-path fallback.
        for (int x = 0; x <= 12; x++) {
            for (int z = 0; z <= 10; z++) h.setBlock(new BlockPos(x, 0, z), Blocks.SMOOTH_STONE);
        }
        h.setBlock(BARREL, Blocks.BARREL);
        var box = (Container) level.getBlockEntity(h.absolutePos(BARREL));
        box.setItem(0, new ItemStack(Items.COOKED_BEEF, 8));
        box.setItem(1, new ItemStack(Items.COOKED_COD, 8));
        return new Dining(h, town, box);
    }

    @GameTest(template = ROOM, timeoutTicks = 120)
    public static void stockedResidentsWaitWhileEmptyNeighborRestocks(GameTestHelper h) {
        var d = dining(h);
        var full = d.serve(new BlockPos(2, 1, 3), 19, new ItemStack(Items.MUSHROOM_STEW, 11));
        var other = d.serve(new BlockPos(2, 1, 6), 16, new ItemStack(Items.COOKED_BEEF));
        var empty = d.serve(new BlockPos(8, 1, 5), 19, ItemStack.EMPTY);
        // The actual pre-fix AI sent the first two to the dining area, then found no eligible slot.
        h.runAfterDelay(4, () -> {
            h.assertTrue(!full.isForaging(), "19/20 with eleven stews: must not depart for oversized meals");
            h.assertTrue(!other.isForaging(), "16/20 with steak: independent resident must wait too");
            h.assertTrue(empty.isForaging(), "empty backpack: future stock must still be collected");
        });
        h.runAfterDelay(75, () -> {
            h.assertTrue(full.getStatus().hunger() == 19 && full.getInventory().getItem(0).getCount() == 11,
                    "waiting must neither waste stew nor change hunger");
            h.assertTrue(empty.getStatus().hunger() == 19 && d.restocked(empty),
                    "empty neighbor must collect a reserve without eating too early");
            d.finish(full, other, empty);
        });
    }

    @GameTest(template = ROOM, timeoutTicks = 120)
    public static void stockedPackSurvivesReloadThenEatsAtActualDeficit(GameTestHelper h) {
        var d = dining(h);
        var r = d.serve(new BlockPos(2, 1, 3), 19, new ItemStack(Items.MUSHROOM_STEW, 11));
        CompoundTag save = r.saveWithoutId(new CompoundTag());
        r.discard();
        var reloaded = ModEntities.RESIDENT.get().create(h.getLevel());
        reloaded.load(save);
        h.assertTrue(h.getLevel().addFreshEntity(reloaded), "failed to restore saved resident");
        h.runAfterDelay(4, () -> {
            h.assertTrue(reloaded.getInventory().getItem(0).getCount() == 11 && !reloaded.isForaging(),
                    "reloaded 19/20 with 11 stew must wait, not depart");
            reloaded.getStatus().setHunger(14);
            reloaded.syncClient();
        });
        h.runAfterDelay(85, () -> {
            h.assertTrue(reloaded.getStatus().hunger() == 20, "14/20 must allow an actual meal despite supply cooldown");
            h.assertTrue(reloaded.getInventory().getItem(0).is(Items.MUSHROOM_STEW)
                    && reloaded.getInventory().getItem(0).getCount() == 10, "must consume exactly one of the old stews");
            d.finish(reloaded);
        });
    }

    @GameTest(template = ROOM, timeoutTicks = 120)
    public static void medicalExceptionStillAllowsMeal(GameTestHelper h) {
        var d = dining(h);
        var r = d.serve(new BlockPos(2, 1, 3), 16, new ItemStack(Items.COOKED_BEEF));
        r.setHealth(r.getMaxHealth() - 4);
        h.runAfterDelay(80, () -> {
            h.assertTrue(r.getStatus().hunger() == 20 && r.getInventory().countItem(Items.COOKED_BEEF) == 0,
                    "injury below regeneration threshold must still allow eating steak");
            d.finish(r);
        });
    }

    @GameTest(template = ROOM, timeoutTicks = 240)
    public static void fittingSupplementStillReachedFromOutside(GameTestHelper h) {
        var d = dining(h);
        var r = d.serve(new BlockPos(3, 1, 5), 19, new ItemStack(Items.MUSHROOM_STEW, 11));
        d.box().setItem(2, new ItemStack(Items.DRIED_KELP));
        h.runAfterDelay(4, () -> h.assertTrue(r.isForaging(), "one-point meal justifies the trip"));
        h.runAfterDelay(185, () -> {
            h.assertTrue(r.getStatus().hunger() == 20 && d.box().getItem(2).isEmpty(),
                    "a fitting meal must not be suppressed by an oversized reserve");
            h.assertTrue(r.getInventory().getItem(0).getCount() == 11, "must preserve existing stew");
            d.finish(r);
        });
    }

    @GameTest(template = ROOM, timeoutTicks = 120)
    public static void lastFittingMealGoneBeforePickup(GameTestHelper h) {
        var d = dining(h);
        var r = d.serve(new BlockPos(8, 1, 5), 19, new ItemStack(Items.MUSHROOM_STEW, 11));
        d.box().setItem(2, new ItemStack(Items.DRIED_KELP));
        h.runAfterDelay(4, () -> {
            h.assertTrue(r.isForaging(), "must have committed to the barrel before the other customer");
            d.box().removeItem(2, 1);
        });
        h.runAfterDelay(65, () -> {
            h.assertTrue(d.box().getItem(0).getCount() == 8 && d.box().getItem(1).getCount() == 8,
                    "a stocked resident may not replace a vanished meal with oversized stock");
            h.assertTrue(!r.isForaging(), "no repeated rush after stock changed underfoot");
            d.finish(r);
        });
    }

    @GameTest(template = ROOM, timeoutTicks = 120)
    public static void losingReserveDuringWaitDoesNotDelayRestocking(GameTestHelper h) {
        var d = dining(h);
        var r = d.serve(new BlockPos(8, 1, 5), 19, new ItemStack(Items.MUSHROOM_STEW, 11));
        h.runAfterDelay(4, () -> {
            h.assertTrue(!r.isForaging(), "no meal fits, so the resident should wait");
            r.getInventory().removeItem(0, 11);
        });
        h.runAfterDelay(25, () -> h.assertTrue(r.isForaging() || d.restocked(r),
                "next hunger check must start a real trip even during the supplement cooldown"));
        h.runAfterDelay(80, () -> {
            h.assertTrue(d.restocked(r) && r.getStatus().hunger() == 19,
                    "the optional supplement cooldown must not prevent a real restock");
            d.finish(r);
        });
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void missingContainerEndsWithoutInventingFood(GameTestHelper h) {
        var d = dining(h);
        d.box().clearContent(); // Removing a full barrel would scatter meals on the ground.
        h.setBlock(BARREL, Blocks.AIR);
        var r = d.serve(new BlockPos(8, 1, 5), 19, ItemStack.EMPTY);
        h.runAfterDelay(4, () -> {
            h.assertTrue(!r.isForaging(), "no container: trip must end");
            h.assertTrue(r.getStatus().hunger() == 19 && r.getInventory().getItems().stream().noneMatch(HungerSystem::isMeal),
                    "no container: no meal");
            d.finish(r);
        });
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void nonFoodContainerEndsWithoutTakingMaterials(GameTestHelper h) {
        var d = dining(h);
        d.box().clearContent();
        d.box().setItem(0, new ItemStack(Items.STONE, 5));
        var r = d.serve(new BlockPos(8, 1, 5), 19, ItemStack.EMPTY);
        h.runAfterDelay(4, () -> {
            h.assertTrue(!r.isForaging(), "no food: trip must end");
            h.assertTrue(r.getStatus().hunger() == 19 && r.getInventory().getItems().stream().noneMatch(HungerSystem::isMeal)
                            && r.getInventory().countItem(Items.STONE) == 0 && d.box().countItem(Items.STONE) == 5,
                    "no food: conserve non-food items");
            d.finish(r);
        });
    }

    @GameTest(template = ROOM, timeoutTicks = 250)
    public static void stationedWarriorResuppliesAndResumesPatrol(GameTestHelper h) {
        var d = dining(h);
        var r = d.serve(new BlockPos(2, 1, 5), 19, ItemStack.EMPTY);
        r.changeProfession(com.bmf.bmfstown.entity.profile.ProfessionType.WARRIOR);
        r.getTraitState().setTraitForCommand(com.bmf.bmfstown.entity.profile.TraitType.WALRUS);
        r.setWorkMode(com.bmf.bmfstown.entity.WorkMode.GUARD_POST, null, h.absolutePos(new BlockPos(2,1,5)));
        h.runAfterDelay(10, () -> h.assertTrue(r.isForaging() && !patrolRunning(r),
                "真实取食途中，巡逻不得抢占同一个导航器"));
        h.runAfterDelay(200, () -> {
            boolean stock = d.restocked(r), forage = r.isForaging(), patrol = patrolRunning(r);
            h.assertTrue(stock && !forage && patrol && r.getWorkMode() == com.bmf.bmfstown.entity.WorkMode.GUARD_POST,
                    "真实补餐成功并恢复原岗: stock=" + stock + " forage=" + forage + " patrol=" + patrol);
            d.finish(r);
        });
    }

    private static boolean patrolRunning(Resident r) {
        // 巡逻图标每 960 刻只短显，不能将任意一帧没有图标当作岗位未恢复。
        return r.goalSelector.getAvailableGoals().stream().filter(g -> g.isRunning()).anyMatch(g -> g.getGoal().getClass().getSimpleName().equals("GuardPostGoal"));
    }
}
