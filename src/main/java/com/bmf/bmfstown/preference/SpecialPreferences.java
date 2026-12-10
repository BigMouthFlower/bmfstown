package com.bmf.bmfstown.preference;

import java.util.List;
import java.util.Set;
import java.util.Map;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Block;

/** Registered preferences with no random pool. Traits grant IDs via the same resolver as ordinary choices.
 * The same ID may be an ingredient proof, an observed object and a placed block; it has one daily ledger. */
public final class SpecialPreferences {
    private SpecialPreferences() {}
    public record Definition(String id, String translation, TagKey<Item> items, TagKey<Block> blocks) {
        public Component name(){return Component.translatable(translation);}
        public boolean object(ItemStack stack) {
            // A spawn/debug egg is never a real egg, even if a pack puts it into a broad egg tag.
            return !stack.isEmpty() && !isManagementEgg(stack)
                && (stack.is(items) || (stack.getItem() instanceof BlockItem b && b.getBlock().defaultBlockState().is(blocks)));
        }
        public boolean environmental(ItemStack stack) {
            return object(stack) && !stack.has(DataComponents.FOOD) && stack.getUseAnimation()!=UseAnim.DRINK;
        }
    }
    private static final TagKey<Item> MANAGEMENT_EGGS=TagKey.create(Registries.ITEM,ResourceLocation.parse("c:spawn_eggs"));
    public static boolean isManagementEgg(ItemStack s){return s.getItem() instanceof SpawnEggItem || s.is(MANAGEMENT_EGGS);}
    private static Definition define(String path) {
        var tag=ResourceLocation.parse("bmfstown:preferences/special/"+path);
        return new Definition("bmfstown:special/"+path,"preference.bmfstown.special."+path,
            TagKey.create(Registries.ITEM,tag),TagKey.create(Registries.BLOCK,tag));
    }
    public static final Definition EGGS=define("all_eggs");
    public static final List<Definition> ALL=List.of(EGGS);
    private static final Map<String,Definition> BY_ID=ALL.stream().collect(java.util.stream.Collectors.toUnmodifiableMap(Definition::id,d->d));
    public static boolean known(String id){return BY_ID.containsKey(id);}
    public static boolean allowsEnvironmentalBlock(Block block){
        ItemStack s=block.asItem().getDefaultInstance();
        return s.isEmpty() || (!s.has(DataComponents.FOOD)&&s.getUseAnimation()!=UseAnim.DRINK
            && !(s.getItem() instanceof SpawnEggItem) && !s.is(MANAGEMENT_EGGS));
    }
    public static Set<String> itemMatches(ItemStack stack){
        if(stack.isEmpty())return Set.of();
        var result=new java.util.HashSet<String>();
        for(var definition:ALL)if(definition.environmental(stack))result.add(definition.id());
        return result;
    }
}
