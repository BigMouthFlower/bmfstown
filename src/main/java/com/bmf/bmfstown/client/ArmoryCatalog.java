package com.bmf.bmfstown.client;

import com.bmf.bmfstown.town.ArmoryOrders;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.ClientLanguage;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TridentItem;

/** Client catalog of legal target types; never holds or transfers a physical stack. */
@net.neoforged.fml.common.EventBusSubscriber(modid = com.bmf.bmfstown.BmfTown.MOD_ID, value = net.neoforged.api.distmarker.Dist.CLIENT)
final class ArmoryCatalog {
    record Entry(String id, ItemStack icon, String name, String terms, boolean ranged, boolean melee) {}
    private static final EnumMap<ArmoryOrders.Slot, List<Entry>> BY_SLOT = new EnumMap<>(ArmoryOrders.Slot.class);
    private static Language indexed;
    private static final java.util.concurrent.atomic.AtomicLong tagGeneration = new java.util.concurrent.atomic.AtomicLong();
    private static long indexedTags;

    @net.neoforged.bus.api.SubscribeEvent
    public static void tagsChanged(net.neoforged.neoforge.event.TagsUpdatedEvent event) {
        tagGeneration.incrementAndGet();
    }
    private ArmoryCatalog() {}

    static List<Entry> in(String slotKey) {
        var slot = ArmoryOrders.Slot.byKey(slotKey);
        if (slot == null) return List.of();
        var current = Language.getInstance();
        long tags = tagGeneration.get();
        if (indexed != current || indexedTags != tags) {
            var mc = Minecraft.getInstance();
            String active = mc.getLanguageManager().getSelected();
            Language en = "en_us".equals(active) ? current : ClientLanguage.loadFrom(mc.getResourceManager(), List.of("en_us"), false);
            Language zh = "zh_cn".equals(active) ? current : ClientLanguage.loadFrom(mc.getResourceManager(), List.of("zh_cn"), false);
            BY_SLOT.clear();
            for (var item : BuiltInRegistries.ITEM) {
                ItemStack icon = new ItemStack(item);
                var type = ArmoryOrders.slotFor(icon);
                if (type == null) continue;
                String id = ArmoryOrders.itemId(item);
                if (!ArmoryOrders.validTarget(type, id)) continue;
                var name = icon.getHoverName();
                String key = name.getContents() instanceof TranslatableContents t ? t.getKey() : icon.getDescriptionId();
                String terms = String.join("\n", id, name.getString(), en.getOrDefault(key, ""), zh.getOrDefault(key, "")).toLowerCase(Locale.ROOT);
                boolean bow = item instanceof net.minecraft.world.item.ProjectileWeaponItem;
                boolean thrown = item instanceof TridentItem || icon.canPerformAction(net.neoforged.neoforge.common.ItemAbilities.TRIDENT_THROW);
                BY_SLOT.computeIfAbsent(type, ignored -> new ArrayList<>()).add(new Entry(id, icon, name.getString(),
                        terms, bow || thrown, !bow && type == ArmoryOrders.Slot.WEAPON));
            }
            BY_SLOT.replaceAll((key, entries) -> entries.stream().sorted(Comparator.comparing(Entry::id)).toList());
            indexed = current;
            indexedTags = tags;
        }
        return BY_SLOT.getOrDefault(slot, List.of());
    }
}