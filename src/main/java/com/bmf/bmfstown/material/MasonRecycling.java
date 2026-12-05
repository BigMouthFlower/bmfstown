package com.bmf.bmfstown.material;

import com.bmf.bmfstown.ModItems;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.Perks;
import com.bmf.bmfstown.material.MasonMaterials.Family;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

/** 专业回收白名单。数值以 1.21.1 的最低制造成本为上限。 */
public final class MasonRecycling {
    public enum Specialty {
        COPPER(Perks.METALLURGY, () -> Items.COPPER_INGOT),
        QUARTZ(Perks.CRYSTALLOGRAPHY, () -> Items.QUARTZ),
        PRISMARINE(Perks.CRYSTALLOGRAPHY, () -> Items.PRISMARINE_SHARD),
        GLASS(Perks.SILICATE_TECHNOLOGY, ModItems.MATERIAL_SAND),
        TUFF(Family.TUFF, () -> Items.TUFF),
        BLACKSTONE(Family.BLACKSTONE, () -> Items.BLACKSTONE),
        BASALT(Family.BASALT, () -> Items.BASALT);

        @Nullable private final String branch;
        @Nullable private final Family discovery;
        private final Supplier<Item> output;

        Specialty(String branch, Supplier<Item> output) {
            this.branch = branch;
            this.discovery = null;
            this.output = output;
        }

        Specialty(Family discovery, Supplier<Item> output) {
            this.branch = null;
            this.discovery = discovery;
            this.output = output;
        }

        public Item output() {
            return this.output.get();
        }
    }

    public record Rule(Item input, Item output, int batch, int amount, @Nullable Specialty specialty) {}

    private static final Map<Item, Rule> SPECIALTIES = build();

    private static Map<Item, Rule> build() {
        Map<Item, Rule> rules = new HashMap<>();
        add(rules, Specialty.COPPER, 4, 9,
                "chiseled_copper", "copper_grate", "cut_copper", "cut_copper_stairs", "exposed_chiseled_copper",
                "exposed_copper_grate", "exposed_cut_copper", "exposed_cut_copper_stairs",
                "oxidized_chiseled_copper", "oxidized_copper_grate", "oxidized_cut_copper",
                "oxidized_cut_copper_stairs", "waxed_chiseled_copper", "waxed_copper_grate", "waxed_cut_copper",
                "waxed_cut_copper_stairs", "waxed_exposed_chiseled_copper", "waxed_exposed_copper_grate",
                "waxed_exposed_cut_copper", "waxed_exposed_cut_copper_stairs", "waxed_oxidized_chiseled_copper",
                "waxed_oxidized_copper_grate", "waxed_oxidized_cut_copper", "waxed_oxidized_cut_copper_stairs",
                "waxed_weathered_chiseled_copper", "waxed_weathered_copper_grate", "waxed_weathered_cut_copper",
                "waxed_weathered_cut_copper_stairs", "weathered_chiseled_copper", "weathered_copper_grate",
                "weathered_cut_copper", "weathered_cut_copper_stairs");
        add(rules, Specialty.COPPER, 1, 9,
                "copper_block", "exposed_copper", "oxidized_copper", "waxed_copper_block", "waxed_exposed_copper",
                "waxed_oxidized_copper", "waxed_weathered_copper", "weathered_copper");
        add(rules, Specialty.COPPER, 8, 9,
                "cut_copper_slab", "exposed_cut_copper_slab", "oxidized_cut_copper_slab", "waxed_cut_copper_slab",
                "waxed_exposed_cut_copper_slab", "waxed_oxidized_cut_copper_slab",
                "waxed_weathered_cut_copper_slab", "weathered_cut_copper_slab");
        add(rules, Specialty.QUARTZ, 1, 4,
                "chiseled_quartz_block", "quartz_block", "quartz_bricks", "quartz_pillar", "quartz_stairs",
                "smooth_quartz", "smooth_quartz_stairs");
        add(rules, Specialty.QUARTZ, 1, 2,
                "quartz_slab", "smooth_quartz_slab");
        add(rules, Specialty.PRISMARINE, 1, 4,
                "prismarine", "prismarine_stairs", "prismarine_wall");
        add(rules, Specialty.PRISMARINE, 2, 9,
                "prismarine_brick_slab");
        add(rules, Specialty.PRISMARINE, 1, 9,
                "prismarine_brick_stairs", "prismarine_bricks");
        add(rules, Specialty.PRISMARINE, 1, 2,
                "prismarine_slab");
        add(rules, Specialty.GLASS, 4, 1,
                "black_stained_glass", "blue_stained_glass", "brown_stained_glass", "cyan_stained_glass", "glass",
                "gray_stained_glass", "green_stained_glass", "light_blue_stained_glass", "light_gray_stained_glass",
                "lime_stained_glass", "magenta_stained_glass", "orange_stained_glass", "pink_stained_glass",
                "purple_stained_glass", "red_stained_glass", "white_stained_glass", "yellow_stained_glass");
        add(rules, Specialty.GLASS, 32, 3,
                "black_stained_glass_pane", "blue_stained_glass_pane", "brown_stained_glass_pane",
                "cyan_stained_glass_pane", "glass_pane", "gray_stained_glass_pane", "green_stained_glass_pane",
                "light_blue_stained_glass_pane", "light_gray_stained_glass_pane", "lime_stained_glass_pane",
                "magenta_stained_glass_pane", "orange_stained_glass_pane", "pink_stained_glass_pane",
                "purple_stained_glass_pane", "red_stained_glass_pane", "white_stained_glass_pane",
                "yellow_stained_glass_pane");
        add(rules, Specialty.TUFF, 1, 1,
                "chiseled_tuff", "chiseled_tuff_bricks", "polished_tuff", "polished_tuff_stairs",
                "polished_tuff_wall", "tuff_bricks", "tuff_brick_stairs", "tuff_brick_wall", "tuff_stairs", "tuff_wall");
        add(rules, Specialty.TUFF, 2, 1, "tuff_slab", "polished_tuff_slab", "tuff_brick_slab");
        add(rules, Specialty.BLACKSTONE, 1, 1,
                "blackstone_stairs", "blackstone_wall", "chiseled_polished_blackstone",
                "cracked_polished_blackstone_bricks", "polished_blackstone", "polished_blackstone_stairs",
                "polished_blackstone_wall", "polished_blackstone_bricks", "polished_blackstone_brick_stairs",
                "polished_blackstone_brick_wall");
        add(rules, Specialty.BLACKSTONE, 2, 1,
                "blackstone_slab", "polished_blackstone_slab", "polished_blackstone_brick_slab");
        add(rules, Specialty.BASALT, 1, 1, "polished_basalt", "smooth_basalt");
        return Map.copyOf(rules);
    }

    private static void add(Map<Item, Rule> rules, Specialty specialty, int batch, int amount, String... paths) {
        for (String path : paths) {
            Item input = BuiltInRegistries.ITEM.get(ResourceLocation.withDefaultNamespace(path));
            if (input == Items.AIR || rules.putIfAbsent(input,
                    new Rule(input, specialty.output(), batch, amount, specialty)) != null) {
                throw new IllegalStateException("Invalid mason recycling input: " + path);
            }
        }
    }

    @Nullable
    public static Rule ruleOf(ItemStack stack) {
        SalvageRecipes.Rule ordinary = SalvageRecipes.ruleOf(stack);
        if (ordinary != null) {
            return new Rule(ordinary.item(), ordinary.line().item(), ordinary.batch(), ordinary.amount(), null);
        }
        return stack.isEmpty() ? null : SPECIALTIES.get(stack.getItem());
    }

    public static boolean canUse(ServerLevel level, Resident resident, Rule rule) {
        var specialty = rule.specialty();
        if (specialty == null) {
            return true;
        }
        var townId = resident.getIdentity().townId();
        boolean authorized = specialty.discovery != null
                ? townId != null && specialty.discovery.isKnown(level, townId)
                : resident.hasPerk(Perks.NODE_SM_MASTER, specialty.branch);
        return authorized && MasonRecipeBalance.allows(level, specialty);
    }

    static Iterable<Rule> specialties() {
        return SPECIALTIES.values();
    }

    private MasonRecycling() {}
}
