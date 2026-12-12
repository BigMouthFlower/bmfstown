package com.bmf.bmfstown.material;

import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.ModItems;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.Events;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.social.DialogEngine;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.unlock.UnlockState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import javax.annotation.Nullable;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** 石材家族由物品 ID 明确归类，知识随城镇保存。 */
@EventBusSubscriber
public final class MasonMaterials {
    public enum Family {
        BASIC("basic", true,
                "chiseled_stone_bricks", "cobblestone", "cobblestone_slab", "cobblestone_stairs",
                "cobblestone_wall", "smooth_stone", "smooth_stone_slab", "stone_brick_slab", "stone_brick_stairs",
                "stone_brick_wall", "stone_bricks", "stone", "stone_slab", "stone_stairs"),
        MOSSY("mossy", true,
                "mossy_cobblestone", "mossy_cobblestone_slab", "mossy_cobblestone_stairs",
                "mossy_cobblestone_wall", "mossy_stone_brick_slab", "mossy_stone_brick_stairs",
                "mossy_stone_brick_wall", "mossy_stone_bricks"),
        GRANITE("granite", false,
                "granite", "granite_slab", "granite_stairs", "granite_wall", "polished_granite",
                "polished_granite_slab", "polished_granite_stairs"),
        DIORITE("diorite", false,
                "diorite", "diorite_slab", "diorite_stairs", "diorite_wall", "polished_diorite",
                "polished_diorite_slab", "polished_diorite_stairs"),
        ANDESITE("andesite", false,
                "andesite", "andesite_slab", "andesite_stairs", "andesite_wall", "polished_andesite",
                "polished_andesite_slab", "polished_andesite_stairs"),
        DEEPSLATE("deepslate", false,
                "chiseled_deepslate", "cobbled_deepslate", "cobbled_deepslate_slab", "cobbled_deepslate_stairs",
                "cobbled_deepslate_wall", "deepslate_brick_slab", "deepslate_brick_stairs", "deepslate_brick_wall",
                "deepslate_bricks", "deepslate", "deepslate_tile_slab", "deepslate_tile_stairs",
                "deepslate_tile_wall", "deepslate_tiles", "polished_deepslate", "polished_deepslate_slab",
                "polished_deepslate_stairs", "polished_deepslate_wall"),
        TUFF("tuff", false,
                "chiseled_tuff_bricks", "chiseled_tuff", "polished_tuff", "polished_tuff_slab",
                "polished_tuff_stairs", "polished_tuff_wall", "tuff_brick_slab", "tuff_brick_stairs",
                "tuff_brick_wall", "tuff_bricks", "tuff", "tuff_slab", "tuff_stairs", "tuff_wall"),
        BLACKSTONE("blackstone", false,
                "blackstone", "blackstone_slab", "blackstone_stairs", "blackstone_wall",
                "chiseled_polished_blackstone", "polished_blackstone_brick_slab",
                "polished_blackstone_brick_stairs", "polished_blackstone_brick_wall", "polished_blackstone_bricks",
                "polished_blackstone", "polished_blackstone_slab", "polished_blackstone_stairs",
                "polished_blackstone_wall", "cracked_polished_blackstone_bricks"),
        BASALT("basalt", false,
                "basalt", "polished_basalt", "smooth_basalt");

        private final String key;
        private final boolean knownByDefault;
        private final String[] samples;

        Family(String key, boolean knownByDefault, String... samples) {
            this.key = key;
            this.knownByDefault = knownByDefault;
            this.samples = samples;
        }

        public String unlockId() {
            return "unlock.material." + this.key;
        }

        public String displayName() {
            return "material.bmfstown.family." + this.key;
        }

        private Component discoveryLine(boolean fromContainer) {
            String variant = this == BASALT && fromContainer ? "basalt_container" : this.key;
            return Component.translatable("dialog.bmfstown.mason.material_discovery." + variant);
        }

        public boolean knownByDefault() {
            return this.knownByDefault;
        }

        public boolean usesCommonStone() {
            return this != TUFF && this != BLACKSTONE && this != BASALT;
        }

        public boolean isKnown(ServerLevel level, UUID townId) {
            return this.knownByDefault || UnlockState.get(level).isUnlocked(townId, unlockId());
        }
    }

    private static final Map<ResourceLocation, Family> FAMILIES = buildIndex();

    private static Map<ResourceLocation, Family> buildIndex() {
        Map<ResourceLocation, Family> result = new HashMap<>();
        for (Family family : Family.values()) {
            for (String sample : family.samples) {
                ResourceLocation id = ResourceLocation.withDefaultNamespace(sample);
                if (result.putIfAbsent(id, family) != null) {
                    throw new IllegalStateException("Duplicate mason material: " + id);
                }
            }
        }
        return Map.copyOf(result);
    }

    @Nullable
    public static Family familyOf(ItemStack stack) {
        return stack.isEmpty() ? null : FAMILIES.get(BuiltInRegistries.ITEM.getKey(stack.getItem()));
    }

    public static boolean isNewSample(ServerLevel level, Town town, ItemStack stack) {
        Family family = familyOf(stack);
        return family != null && !family.isKnown(level, town.id());
    }

    @Nullable
    private static Town residentTown(ServerLevel level, Resident resident) {
        var id = resident.getIdentity().townId();
        if (id == null || resident.getIdentity().profession() != ProfessionType.STONEMASON) {
            return null;
        }
        Town town = TownSaveData.get(level).findTown(id.toString());
        return town != null && town.dimension().equals(level.dimension().location().toString())
                && town.contains(resident.blockPosition()) ? town : null;
    }

    public static void sense(Resident resident, ServerLevel level, double rangeSquared) {
        Town town = residentTown(level, resident);
        if (town == null || !DialogEngine.isMouthFree(resident, level.getGameTime())) {
            return;
        }
        UnlockState state = UnlockState.get(level);
        EnumSet<Family> discoveries = EnumSet.noneOf(Family.class);
        for (var player : level.players()) {
            if (player.isSpectator() || !town.contains(player.blockPosition())
                    || resident.distanceToSqr(player) >= rangeSquared) {
                continue;
            }
            collectUnknown(player.getInventory(), state, town, discoveries);
        }
        discover(resident, level, state, town, discoveries, false);
    }

    /** False if the mason must finish speaking before these samples can be processed. */
    public static boolean inspectContainer(ServerLevel level, Resident resident, BlockPos pos, Container container) {
        Town town = residentTown(level, resident);
        if (town == null || !town.contains(pos) || !town.workshop().containers.contains(pos.asLong())) {
            return true;
        }
        UnlockState state = UnlockState.get(level);
        EnumSet<Family> discoveries = EnumSet.noneOf(Family.class);
        collectUnknown(container, state, town, discoveries);
        return discover(resident, level, state, town, discoveries, true);
    }

    private static void collectUnknown(Container container, UnlockState state, Town town,
            EnumSet<Family> discoveries) {
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            Family family = familyOf(container.getItem(slot));
            if (family != null && !family.knownByDefault() && !state.isUnlocked(town.id(), family.unlockId())) {
                discoveries.add(family);
            }
        }
    }

    @Occurrence("mason.discovery")
    private static boolean discover(Resident resident, ServerLevel level, UnlockState state, Town town,
            EnumSet<Family> discoveries, boolean fromContainer) {
        if (discoveries.isEmpty()) {
            return true;
        }
        // Keep one readable line when one inspection discovers several families.
        Component line = discoveries.iterator().next().discoveryLine(fromContainer);
        if (!Events.presentOpening(resident, EventType.MASON_MATERIAL_DISCOVERY, line)) {
            return false;
        }
        for (Family family : discoveries) {
            state.unlockIfNew(level, town.id(), family.unlockId());
        }
        return true;
    }

    public static boolean canExchange(ServerLevel level, BlockPos pos, ItemStack input, ItemStack output) {
        if (!input.is(ModItems.MATERIAL_STONE.get())) {
            return true;
        }
        if (!level.hasChunkAt(pos) || !level.getBlockState(pos).is(Blocks.STONECUTTER)) {
            return false;
        }
        Town town = TownSaveData.get(level).townAt(level, pos);
        Family family = familyOf(output);
        return town != null && family != null && family.usesCommonStone() && family.isKnown(level, town.id());
    }

    @SubscribeEvent
    public static void refreshOpenMenu(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof net.minecraft.server.level.ServerPlayer player
                && player.tickCount % 5 == 0 && player.containerMenu instanceof MasonStonecutter menu) {
            menu.bmfstown$refreshMaterials(player);
        }
    }

    private MasonMaterials() {}
}
