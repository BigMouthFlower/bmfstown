package com.bmf.bmfstown.town;

import java.util.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.*;
import net.minecraft.world.item.crafting.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

public final class ChefProducts {
    private ChefProducts() {}

    public static boolean primary(BlockState state) {
        return state.is(Blocks.SMOKER)
                || BuiltInRegistries.BLOCK
                        .getKey(state.getBlock())
                        .toString()
                        .equals("farmersdelight:cooking_pot");
    }

    public static boolean station(BlockState state) {
        var id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        return state.is(Blocks.CRAFTING_TABLE)
                || state.is(Blocks.SMOKER)
                || state.is(Blocks.FURNACE)
                || id.equals("farmersdelight:cooking_pot")
                || id.equals("farmersdelight:cutting_board");
    }

    public static String key(ItemStack s) {
        return "cook|" + BuiltInRegistries.ITEM.getKey(s.getItem());
    }

    public static boolean edible(ItemStack s) {
        var f = s.getFoodProperties(null);
        return f != null && f.nutrition() > 0;
    }

    /** A raw ingredient with a distinct edible smoking result is pantry stock, not a prepared meal. */
    public static boolean ready(ServerLevel l, ItemStack s) {
        if (!edible(s)) return false;
        var cooked = result(l, s, true);
        return !edible(cooked) || ItemStack.isSameItemSameComponents(s, cooked);
    }

    public static ItemStack result(ServerLevel l, ItemStack in, boolean smoke) {
        if (in.isEmpty()) return ItemStack.EMPTY;
        var input = new SingleRecipeInput(in);
        if (smoke)
            return l.getRecipeManager()
                    .getRecipeFor(RecipeType.SMOKING, input, l)
                    .map(r -> r.value().assemble(input, l.registryAccess()))
                    .orElse(ItemStack.EMPTY);
        return l.getRecipeManager()
                .getRecipeFor(RecipeType.SMELTING, input, l)
                .map(r -> r.value().assemble(input, l.registryAccess()))
                .orElse(ItemStack.EMPTY);
    }

    private static RecipeManager manager;
    private static Set<String> smoked = Set.of(), roasted = Set.of();

    public static void invalidate() {
        manager = null;
        smoked = Set.of();
        roasted = Set.of();
    }

    public static Set<String> furnaceCatalog(ServerLevel l, boolean smoke) {
        if (manager != l.getRecipeManager()) {
            var sm = new TreeSet<String>();
            var ro = new TreeSet<String>();
            for (var h : l.getRecipeManager().getAllRecipesFor(RecipeType.SMOKING)) {
                var out = h.value().getResultItem(l.registryAccess());
                if (edible(out)) sm.add(key(out));
            }
            for (var h : l.getRecipeManager().getAllRecipesFor(RecipeType.SMELTING)) {
                var out = h.value().getResultItem(l.registryAccess());
                if (edible(out)) ro.add(key(out));
            }
            smoked = Set.copyOf(sm);
            roasted = Set.copyOf(ro);
            manager = l.getRecipeManager();
        }
        return smoke ? smoked : roasted;
    }

    public static List<String> catalog(ServerLevel l, Town t) {
        boolean smoke = false, furnace = false;
        Set<String> devices = new HashSet<>();
        for (long x : t.workshop().stations) {
            var p = net.minecraft.core.BlockPos.of(x);
            if (!l.hasChunkAt(p)) continue;
            var s = l.getBlockState(p);
            devices.add(KitchenRecipes.type(s));
            smoke |= s.is(Blocks.SMOKER);
            furnace |= s.is(Blocks.FURNACE);
        }
        Set<String> keys = new TreeSet<>();
        for (var dish : KitchenRecipes.dishes(l))
            if (devices.contains(dish.type())) keys.add(key(dish.product()));
        if (smoke) keys.addAll(furnaceCatalog(l, true));
        if (furnace) keys.addAll(furnaceCatalog(l, false));
        return List.copyOf(keys);
    }
}
