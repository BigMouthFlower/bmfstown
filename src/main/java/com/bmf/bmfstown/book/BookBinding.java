package com.bmf.bmfstown.book;

import com.bmf.bmfstown.ModDataComponents;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;

/** The binding is cosmetic and belongs to this particular physical copy. */
public final class BookBinding {
    private static final String KEY = "bmfstown:book_inlay";
    public enum Theme { NONE, ORDINARY, ALCHEMY, KNOWLEDGE, HORROR }
    public enum Inlay {
        NONE(null), EMERALD(Items.EMERALD), LAPIS(Items.LAPIS_LAZULI), GOLD(Items.GOLD_INGOT),
        DIAMOND(Items.DIAMOND), NETHERITE(Items.NETHERITE_INGOT), IRON(Items.IRON_INGOT), AMETHYST(Items.AMETHYST_SHARD);
        final Item sample;
        Inlay(Item sample) { this.sample = sample; }
        public static Inlay of(ItemStack sample) {
            for (Inlay i : values()) if (i.sample != null && sample.is(i.sample)) return i;
            return NONE;
        }
        String key() { return name().toLowerCase(java.util.Locale.ROOT); }
    }
    private BookBinding() {}
    private static final String PAID = "bmfstown:paid_inlay";

    public static Item material(Inlay inlay) {
        return inlay == Inlay.NONE ? Items.AIR : inlay.sample;
    }

    /** Trial ornaments from old saves must never yield a free ingot or gem. */
    public static ItemStack applyPaid(ItemStack book, Inlay replacement) {
        if (theme(book) == Theme.NONE || book.getCount() != 1) return ItemStack.EMPTY;
        Inlay old = inlay(book);
        boolean paid = old != Inlay.NONE && old.key().equals(book
                .getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getString(PAID));
        set(book, replacement);
        CustomData.update(DataComponents.CUSTOM_DATA, book, tag -> {
            if (replacement == Inlay.NONE) tag.remove(PAID);
            else tag.putString(PAID, replacement.key());
        });
        return paid ? new ItemStack(material(old)) : ItemStack.EMPTY;
    }
    public static Theme theme(ItemStack stack) {
        if (!(stack.getItem() instanceof FinishedBookItem)) return Theme.NONE;
        var c = stack.get(ModDataComponents.BOOK_CONTENT.get());
        if (c == null || !c.isFinished()) return Theme.NONE;
        return switch(c.draft()) {
            case BookDraft.Idle i -> Theme.ORDINARY;
            case BookDraft.Perk p -> Theme.KNOWLEDGE;
            case BookDraft.Unlock u -> FinishedBookItem.isHorrorVolume(u.unlockId()) ? Theme.HORROR
                : com.bmf.bmfstown.alchemy.ModPotions.SECRETS.containsKey(u.unlockId()) ? Theme.ALCHEMY : Theme.ORDINARY;
        };
    }
    public static Inlay inlay(ItemStack s) {
        var data=s.get(DataComponents.CUSTOM_DATA);
        if (data != null) {
            String key=data.copyTag().getString(KEY);
            for (var i: Inlay.values()) if (i.key().equals(key)) return i;
        }
        return Inlay.NONE;
    }
    public static void set(ItemStack s, Inlay i) {
        if (theme(s)==Theme.NONE) return;
        CustomData.update(DataComponents.CUSTOM_DATA, s, t->{if(i==Inlay.NONE)t.remove(KEY);else t.putString(KEY,i.key());});
    }
    public static int appearance(ItemStack s) {
        var t = theme(s);
        return t == Theme.NONE ? 0 : t.ordinal()*8 + inlay(s).ordinal();
    }
}
