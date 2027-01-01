package com.bmf.bmfstown.town;

import com.bmf.bmfstown.ModDataComponents;
import com.bmf.bmfstown.alchemy.AlchemyCatalog;
import com.bmf.bmfstown.alchemy.PurityRules;
import com.bmf.bmfstown.entity.profile.WorkshopCrafts;
import com.bmf.bmfstown.fireworks.FireworksCatalog;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Counter for one budgeted inventory pass. Recipe identity excludes maker and perk marks. */
final class StockRecipes {
    private record Key(Item item, Object recipe) {}
    private record LegacyPotion(List<MobEffectInstance> effects, float purity) {}

    private final Map<Item, Map<Object, List<String>>> products = new HashMap<>();
    private final Map<LegacyPotion, Optional<ResourceLocation>> legacy = new HashMap<>();
    final Map<String, Integer> totals = new HashMap<>();

    StockRecipes(ServerLevel level, Iterable<TownProduction.Rule> rules) {
        for (var rule : rules) {
            Key key = expected(level, rule.product());
            if (key != null) {
                products.computeIfAbsent(key.item(), ignored -> new HashMap<>())
                        .computeIfAbsent(key.recipe(), ignored -> new ArrayList<>()).add(rule.product());
                totals.put(rule.product(), 0);
            }
        }
    }

    private static Key expected(ServerLevel level, String product) {
        return switch (TownProduction.professionFor(product)) {
            case FARMER, CHEF -> {
                var id=ResourceLocation.tryParse(product.substring(5));
                var item=id==null?Items.AIR:BuiltInRegistries.ITEM.get(id);
                yield item==Items.AIR?null:new Key(item,null);
            }
            case ALCHEMIST -> {
                var recipe = AlchemyCatalog.resolve(level, product);
                if (recipe == null) {
                    yield null;
                }
                String modifier = product.substring(product.lastIndexOf('|') + 1);
                Item item = modifier.endsWith("lingering") ? Items.LINGERING_POTION
                        : modifier.endsWith("splash") ? Items.SPLASH_POTION : Items.POTION;
                var potion = recipe.finalPotion(modifier);
                yield potion == null ? null : new Key(item, potion.unwrapKey().orElseThrow().location());
            }
            case FIREWORKSMAN -> {
                var rocket = FireworksCatalog.displayStack(product);
                yield rocket.isEmpty() ? null : new Key(Items.FIREWORK_ROCKET, rocket.get(DataComponents.FIREWORKS));
            }
            default -> new Key(WorkshopCrafts.BuiltInItemKey.item(product), null);
        };
    }

    void count(ItemStack stack) {
        var variants = products.get(stack.getItem());
        if (stack.isEmpty() || variants == null) {
            return;
        }
        List<String> generic = variants.get(null);
        add(generic, stack.getCount());
        if (variants.size() > (generic == null ? 0 : 1)) {
            Object recipe = stack.is(Items.FIREWORK_ROCKET) ? stack.get(DataComponents.FIREWORKS) : potionFormula(stack);
            if (recipe != null) {
                add(variants.get(recipe), stack.getCount());
            }
        }
    }

    private void add(List<String> matches, int count) {
        if (matches != null) {
            for (String product : matches) {
                totals.merge(product, count, Integer::sum);
            }
        }
    }

    private ResourceLocation potionFormula(ItemStack stack) {
        var contents = stack.getOrDefault(DataComponents.POTION_CONTENTS, PotionContents.EMPTY);
        var actual = contents.potion().flatMap(potion -> potion.unwrapKey());
        if (actual.isPresent()) {
            return contents.customEffects().isEmpty() ? actual.get().location() : null;
        }
        ResourceLocation stamped = stack.get(ModDataComponents.ALCHEMY_FORMULA.get());
        if (stamped != null) {
            return stamped;
        }
        Float purity = stack.get(ModDataComponents.PURITY.get());
        if (purity == null || contents.customEffects().isEmpty()) {
            return null;
        }
        return legacy.computeIfAbsent(new LegacyPotion(contents.customEffects(), purity), StockRecipes::inferLegacy).orElse(null);
    }

    /** Older stamped bottles dropped the original potion. Count them only if one formula fits. */
    private static Optional<ResourceLocation> inferLegacy(LegacyPotion bottle) {
        ResourceLocation match = null;
        boolean impure = PurityRules.isImpure(bottle.purity());
        for (var entry : BuiltInRegistries.POTION.entrySet()) {
            List<MobEffectInstance> effects = entry.getValue().getEffects();
            if (!matches(bottle, effects, bottle.purity(), 0) && !matches(bottle, effects, bottle.purity(), 1)
                    && !(impure && (matches(bottle, effects, bottle.purity() * 2.0, 0)
                    || matches(bottle, effects, bottle.purity() * 2.0, 1)))) {
                continue;
            }
            if (match != null) {
                return Optional.empty();
            }
            match = entry.getKey().location();
        }
        return Optional.ofNullable(match);
    }

    private static boolean matches(LegacyPotion bottle, List<MobEffectInstance> expected, double factor, int bonus) {
        if (bottle.effects().size() != expected.size()) {
            return false;
        }
        for (int i = 0; i < expected.size(); i++) {
            MobEffectInstance base = expected.get(i);
            MobEffectInstance effect = bottle.effects().get(i);
            int duration = PurityRules.isImpure(bottle.purity())
                    ? Math.max(1, (int) Math.round(base.getDuration() * factor)) : base.getDuration();
            if (!effect.getEffect().equals(base.getEffect()) || effect.getAmplifier() != base.getAmplifier() + bonus
                    || effect.getDuration() != duration) {
                return false;
            }
        }
        return true;
    }
}
