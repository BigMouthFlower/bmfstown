package com.bmf.bmfstown.material;

import com.bmf.bmfstown.material.MasonRecycling.Specialty;
import com.mojang.logging.LogUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeManager;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;

import java.util.EnumSet;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;

/** 核验生效的制造配方，数据包出现更便宜的路径时暂缓对应专业回收。 */
@EventBusSubscriber
final class MasonRecipeBalance {
    private static final int UNIT = 8;
    private static RecipeManager checkedManager;
    private static EnumSet<Specialty> unsafe = EnumSet.noneOf(Specialty.class);

    static boolean allows(ServerLevel level, Specialty specialty) {
        if (checkedManager != level.getRecipeManager()) {
            audit(level);
        }
        return !unsafe.contains(specialty);
    }

    @SubscribeEvent
    public static void onDatapackSync(OnDatapackSyncEvent event) {
        if (event.getPlayer() == null) {
            checkedManager = null;
        }
    }

    private static void audit(ServerLevel level) {
        RecipeManager manager = level.getRecipeManager();
        EnumSet<Specialty> failed = EnumSet.noneOf(Specialty.class);
        Map<Specialty, Map<Item, Integer>> bySpecialty = new EnumMap<>(Specialty.class);
        for (Specialty specialty : Specialty.values()) {
            bySpecialty.put(specialty, weights(specialty));
        }
        for (var holder : manager.getRecipes()) {
            var recipe = holder.value();
            ItemStack output;
            try {
                output = recipe.getResultItem(level.registryAccess());
            } catch (RuntimeException exception) {
                // Some optional processing serializers require a loaded mod config even to display a result.
                LogUtils.getLogger().debug("[BmfTown] Recipe {} has no readable catalog result", holder.id(), exception);
                continue;
            }
            if (output.isEmpty()) {
                continue;
            }
            for (var entry : bySpecialty.entrySet()) {
                Specialty specialty = entry.getKey();
                Map<Item, Integer> weights = entry.getValue();
                int resultValue = weights.getOrDefault(output.getItem(), 0) * output.getCount();
                if (resultValue == 0 || failed.contains(specialty)) {
                    continue;
                }
                int cost = 0;
                for (Ingredient ingredient : recipe.getIngredients()) {
                    int cheapest = Integer.MAX_VALUE;
                    for (ItemStack input : ingredient.getItems()) {
                        cheapest = Math.min(cheapest, weights.getOrDefault(input.getItem(), 0));
                    }
                    if (cheapest != Integer.MAX_VALUE) {
                        cost += cheapest;
                    }
                }
                if (cost < resultValue && failed.add(specialty)) {
                    LogUtils.getLogger().warn("[BmfTown] {} recycling paused: recipe {} outputs {} units from {}",
                            specialty, holder.id(), resultValue, cost);
                }
            }
        }
        unsafe = failed;
        checkedManager = manager;
    }

    private static Map<Item, Integer> weights(Specialty specialty) {
        Map<Item, Integer> weights = new HashMap<>();
        int outputWeight = specialty == Specialty.GLASS ? 4 * UNIT : UNIT;
        weights.put(specialty.output(), outputWeight);
        for (var rule : MasonRecycling.specialties()) {
            if (rule.specialty() == specialty) {
                weights.put(rule.input(), outputWeight * rule.amount() / rule.batch());
            }
        }
        switch (specialty) {
            case COPPER -> {
                weights.put(Items.RAW_COPPER, UNIT);
                weights.put(Items.RAW_COPPER_BLOCK, 9 * UNIT);
                weights.put(Items.COPPER_ORE, UNIT);
                weights.put(Items.DEEPSLATE_COPPER_ORE, UNIT);
            }
            case QUARTZ -> weights.put(Items.NETHER_QUARTZ_ORE, UNIT);
            case GLASS -> {
                weights.put(Items.SAND, UNIT);
                weights.put(Items.RED_SAND, UNIT);
                for (var rule : SalvageRecipes.all()) {
                    if (rule.line() == SalvageRecipes.Line.SAND) {
                        weights.put(rule.item(), outputWeight * rule.amount() / rule.batch());
                    }
                }
            }
            case PRISMARINE, TUFF, BLACKSTONE, BASALT -> {}
        }
        return weights;
    }

    private MasonRecipeBalance() {}
}
