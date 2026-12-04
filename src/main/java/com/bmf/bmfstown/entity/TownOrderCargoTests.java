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
