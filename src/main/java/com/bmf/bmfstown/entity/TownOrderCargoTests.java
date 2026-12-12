package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.BmfTown;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class TownOrderCargoTests {
    @GameTest(template = "fireworkstests.room13x6x11", batch = "alchemyCargo")
    public static void fullBagLeavesReadOnlyFurnaceResultsInPlace(GameTestHelper helper) {
        var pos = new net.minecraft.core.BlockPos(3, 1, 3);
        helper.setBlock(pos, net.minecraft.world.level.block.Blocks.FURNACE);
        var furnace = (net.minecraft.world.level.block.entity.FurnaceBlockEntity)
                helper.getLevel().getBlockEntity(helper.absolutePos(pos));
        var resident = helper.spawn(com.bmf.bmfstown.ModEntities.RESIDENT.get(), pos.east());
        var bag = resident.getInventory();
        for (var item : List.of(Items.IRON_INGOT, Items.GREEN_DYE)) {
            furnace.setItem(0, new ItemStack(Items.IRON_ORE, 64));
            furnace.setItem(1, new ItemStack(Items.COAL, 64));
            furnace.setItem(2, ItemStack.EMPTY);
            helper.assertTrue(!JobKit.hasSpaceFor(furnace, item), "输出空槽不可选作入库目标");
            var carried = new SimpleContainer(new ItemStack(Items.FIREWORK_ROCKET), new ItemStack(item));
            helper.assertTrue(!FireworksmanGoal.hasSpaceForAny(furnace, carried, true)
                            && !FireworksmanGoal.hasSpaceForAny(furnace, carried, false)
                            && FireworksmanGoal.hasSpaceForAny(new SimpleContainer(1), carried, true),
                    "烟火成品和余料不能反复选中拒收的炉子，但要接受正常空箱");
            furnace.setItem(2, new ItemStack(item, 3));
            helper.assertTrue(!JobKit.hasSpaceFor(furnace, item), "已有同类的输出槽也不允许合堆");
            for (int i = 0; i < bag.getContainerSize(); i++) {
                bag.setItem(i, new ItemStack(Items.STONE, 64));
            }
            helper.assertTrue(JobKit.takeIntoBag(resident, furnace, 2, 3) == 0
                            && furnace.getItem(2).getCount() == 3,
                    "满包不应先取出再尝试向熔炉结果槽退料");
            bag.setItem(0, new ItemStack(item, 63));
            helper.assertTrue(JobKit.takeIntoBag(resident, furnace, 2, 3) == 1
                            && furnace.getItem(2).getCount() == 2 && bag.getItem(0).getCount() == 64,
                    "背包只可合入一件时应留两件");
            bag.setItem(1, ItemStack.EMPTY);
            helper.assertTrue(JobKit.takeIntoBag(resident, furnace, 2, 2) == 2
                            && furnace.getItem(2).isEmpty() && bag.getItem(1).getCount() == 2,
                    "腾出空位后再取剩余两件");
        }
        helper.succeed();
    }

    @GameTest(template = "fireworkstests.room13x6x11", batch = "townProduction")
    public static void onlyStoredCargoCountsAndOverflowStaysPhysical(GameTestHelper helper) {
        var cargo = new ArrayList<>(List.of(new ItemStack(Items.REDSTONE_TORCH, 5)));
        var output = new SimpleContainer(1);
        output.setItem(0, new ItemStack(Items.REDSTONE_TORCH, 62));
        helper.assertTrue(WorkerGoal.unloadOrderCargo(output, cargo) == 2, "只交付实际入箱的两件");
        helper.assertTrue(output.getItem(0).getCount() == 64 && cargo.getFirst().getCount() == 3,
                "箱满后仍保留三件实物");
        helper.assertTrue(WorkerGoal.unloadOrderCargo(output, cargo) == 0, "重复尝试不能重复记账");
        output.clearContent();
        helper.assertTrue(WorkerGoal.unloadOrderCargo(output, cargo) == 3 && cargo.isEmpty(), "清箱后交付余货");
        helper.succeed();
    }
}
