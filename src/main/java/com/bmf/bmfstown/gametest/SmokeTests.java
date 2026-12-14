package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModItems;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;

import java.util.List;

/**
 * GameTest 冒烟用例（2026-11-07 架子立项）：验证"无头服务器 → 测试结构 → 断言 → 报告"
 * 整条管线能跑。真正的炼金用例在 {@link AlchemyFlowTests}（搭完脚手架后补）。
 */
@GameTestHolder(BmfTown.MOD_ID)
public class SmokeTests {

    @GameTest(template = "empty3x3x3", timeoutTicks = 200)
    public static void smokePlaceBrewingStand(GameTestHelper helper) {
        // GameTestHelper 的方法吃的是**结构内相对坐标**，不要 absolutePos 再转一遍
        BlockPos pos = new BlockPos(1, 1, 1);
        helper.setBlock(pos, Blocks.BREWING_STAND);
        helper.assertBlock(pos, b -> b == Blocks.BREWING_STAND, "酿造台未放置");
        helper.succeed();
    }

    @GameTest(template = "empty3x3x3", timeoutTicks = 100)
    public static void survivalTownRecipes(GameTestHelper helper) {
        var empty = ItemStack.EMPTY;
        var stick = new ItemStack(Items.STICK);
        var paper = new ItemStack(Items.PAPER);
        checkTownRecipe(helper, ModItems.TOWN_WAND.get(), "town_wand", CraftingInput.of(3, 3, List.of(
                empty, empty, new ItemStack(Items.COPPER_INGOT),
                empty, stick, empty,
                stick, empty, empty)));
        checkTownRecipe(helper, ModItems.TOWN_HANDBOOK.get(), "town_handbook",
                CraftingInput.of(2, 1, List.of(paper, new ItemStack(Items.BOOK))));
        checkTownRecipe(helper, ModItems.BULLETIN_BOARD.get(), "bulletin_board", CraftingInput.of(3, 3, List.of(
                empty, paper, empty,
                empty, new ItemStack(Items.BIRCH_SIGN), empty,
                new ItemStack(Items.SPRUCE_PLANKS), new ItemStack(Items.BIRCH_PLANKS), new ItemStack(Items.OAK_PLANKS))));
        checkTownRecipe(helper, ModItems.BOOKKEEPING_DESK.get(), "bookkeeping_desk", CraftingInput.of(3, 3, List.of(
                empty, new ItemStack(Items.BOOK), new ItemStack(Items.FEATHER),
                new ItemStack(Items.SPRUCE_PLANKS), new ItemStack(Items.CHEST), new ItemStack(Items.OAK_PLANKS),
                new ItemStack(Items.OAK_PLANKS), new ItemStack(Items.OAK_PLANKS), new ItemStack(Items.OAK_PLANKS))));
        checkTownRecipe(helper, ModItems.WALL_CALENDAR.get(), "wall_calendar",
                CraftingInput.of(1, 3, List.of(stick, new ItemStack(Items.CLOCK), paper)));
        helper.succeed();
    }

    private static void checkTownRecipe(GameTestHelper helper, Item result, String path, CraftingInput input) {
        var level = helper.getLevel();
        var recipeId = ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, path);
        var recipe = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, level, recipeId);
        helper.assertTrue(recipe.isPresent() && recipe.get().id().equals(recipeId),
                "工作台未匹配配方 " + recipeId);
        var output = recipe.orElseThrow().value().assemble(input, level.registryAccess());
        helper.assertTrue(output.is(result) && output.getCount() == 1, "配方产物不正确 " + recipeId);

        var advancementId = ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "recipes/misc/" + path);
        var advancement = level.getServer().getAdvancements().get(advancementId);
        helper.assertTrue(advancement != null && advancement.value().rewards().recipes().contains(recipeId),
                "配方书未登记解锁 " + recipeId);
    }
}
