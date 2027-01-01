package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.Container;
import net.minecraft.world.item.*;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.items.*;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import java.util.*;

@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class KitchenRecipes {
    public record Dish(
            RecipeHolder<?> recipe,
            String type,
            ItemStack product,
            List<Ingredient> needs,
            int width,
            int height,
            ItemStack bowl,
            Ingredient tool) {}

    private static RecipeManager manager;
    private static List<Dish> cached = List.of();

    @SubscribeEvent
    public static void reloaded(OnDatapackSyncEvent e) {
        if (e.getPlayer() == null) {
            manager = null;
            ChefProducts.invalidate();
        }
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent e) {
        manager = null;
        cached = List.of();
        ChefProducts.invalidate();
    }

    public static List<Dish> dishes(ServerLevel l) {
        if (manager == l.getRecipeManager()) return cached;
        var list = new ArrayList<Dish>();
        for (var h : l.getRecipeManager().getRecipes()) {
            var r = h.value();
            String type = BuiltInRegistries.RECIPE_TYPE.getKey(r.getType()).toString();
            boolean cut = type.equals("farmersdelight:cutting"),
                    pot = type.equals("farmersdelight:cooking");
            if (!cut && !pot && !(r instanceof ShapedRecipe || r instanceof ShapelessRecipe))
                continue;
            ItemStack out = r.getResultItem(l.registryAccess());
            if (!ChefProducts.edible(out)) continue;
            var ingredients = List.copyOf(r.getIngredients());
            if (ingredients.isEmpty() || ingredients.size() > 9) continue;
            try {
                var bowl =
                        pot
                                ? (ItemStack) r.getClass().getMethod("getOutputContainer").invoke(r)
                                : ItemStack.EMPTY;
                var tool =
                        cut
                                ? (Ingredient) r.getClass().getMethod("getTool").invoke(r)
                                : Ingredient.EMPTY;
                int w =
                        r instanceof ShapedRecipe shaped
                                ? shaped.getWidth()
                                : Math.min(3, ingredients.size());
                int height =
                        r instanceof ShapedRecipe shaped
                                ? shaped.getHeight()
                                : (ingredients.size() + w - 1) / w;
                list.add(new Dish(h, type, out, ingredients, w, height, bowl.copy(), tool));
            } catch (ReflectiveOperationException ignored) {
            }
        }
        list.sort(Comparator.comparing(d -> d.recipe().id().toString()));
        manager = l.getRecipeManager();
        cached = List.copyOf(list);
        return cached;
    }

    /** Distinct real units per ingredient; no double-count if two requirements share a stack. */
    public static int[] select(Container b, List<Ingredient> needs) {
        int n = needs.size(), m = b.getContainerSize();
        int[] slots = new int[n], left = new int[m];
        Arrays.fill(slots, -1);
        List<Integer> required = new ArrayList<>();
        int[][] choices = new int[n][];
        for (int j = 0; j < m; j++) left[j] = b.getItem(j).getCount();
        for (int i = 0; i < n; i++) {
            var g = needs.get(i);
            if (g.isEmpty()) continue;
            var opts = new ArrayList<Integer>();
            for (int j = 0; j < m; j++) if (left[j] > 0 && g.test(b.getItem(j))) opts.add(j);
            if (opts.isEmpty()) return null;
            choices[i] = opts.stream().mapToInt(Integer::intValue).toArray();
            required.add(i);
        }
        required.sort(Comparator.comparingInt(i -> choices[i].length));
        List<List<Integer>> occupied = new ArrayList<>(m);
        for (int i = 0; i < m; i++) occupied.add(new ArrayList<>());
        for (int unit : required)
            if (!augment(unit, choices, left, slots, occupied, new boolean[m])) return null;
        return slots;
    }

    /** Bipartite capacity matching; at most one visit to each pantry slot per augmentation. */
    private static boolean augment(
            int ingredient,
            int[][] choices,
            int[] capacity,
            int[] slots,
            List<List<Integer>> occupants,
            boolean[] seen) {
        for (int slot : choices[ingredient]) {
            if (seen[slot]) continue;
            seen[slot] = true;
            var matched = occupants.get(slot);
            if (matched.size() < capacity[slot]) {
                matched.add(ingredient);
                slots[ingredient] = slot;
                return true;
            }
            for (int k = 0; k < matched.size(); k++) {
                int displaced = matched.get(k);
                if (augment(displaced, choices, capacity, slots, occupants, seen)) {
                    matched.set(k, ingredient);
                    slots[ingredient] = slot;
                    return true;
                }
            }
        }
        return false;
    }

    public static String type(net.minecraft.world.level.block.state.BlockState s) {
        return switch (BuiltInRegistries.BLOCK.getKey(s.getBlock()).toString()) {
            case "farmersdelight:cooking_pot" -> "farmersdelight:cooking";
            case "farmersdelight:cutting_board" -> "farmersdelight:cutting";
            case "minecraft:crafting_table" -> "minecraft:crafting";
            default -> "";
        };
    }

    public static Object call(BlockEntity b, String method, Class<?>[] params, Object... args)
            throws ReflectiveOperationException {
        return b.getClass().getMethod(method, params).invoke(b, args);
    }

    public static ItemStackHandler pot(BlockEntity b) throws ReflectiveOperationException {
        return (ItemStackHandler) call(b, "getInventory", new Class[0]);
    }

    public static boolean heated(BlockEntity b) throws ReflectiveOperationException {
        return (boolean) call(b, "isHeated", new Class[0]);
    }
}
