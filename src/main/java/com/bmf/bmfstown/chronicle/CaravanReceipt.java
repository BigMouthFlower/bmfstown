package com.bmf.bmfstown.chronicle;

import com.google.gson.Gson;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import java.util.List;

/** Only committed inventory movements or witnessed non-commercial outcomes, never a quoted price.
 * Item stacks here are the plain, server-validated barter stacks, including the actual tipped-arrow variant. */
public record CaravanReceipt(String actor, List<Line> paid, List<Line> received, String animal, String keeper) {
    private static final Gson JSON = new Gson();
    public record Line(String label, int count) {}
    public static Line line(ItemStack stack, int count) {
        // Capture the component's actual item name. Some item classes (notably tipped arrows)
        // select a more specific translation key using components on the paid stack.
        var name = stack.getHoverName();
        if (name.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents translated
                && translated.getArgs().length == 0 && name.getSiblings().isEmpty())
            return new Line(translated.getKey(), count);
        return new Line(stack.getDescriptionId(), count);
    }
    public String encode() { return JSON.toJson(this); }
    public static String render(String action, String place, String json) {
        try {
            var r = JSON.fromJson(json, CaravanReceipt.class);
            if (r == null || r.actor == null || r.paid == null || r.received == null) return "";
            String key = "chronicle.bmfstown.foreign.deal_" + action;
            if ("adopt".equals(action)) {
                key += r.paid.isEmpty() ? "_free" : "_paid";
            }
            return Component.translatable(key, r.actor, place, items(r.paid), items(r.received),
                    label(r.animal), r.keeper == null ? "" : r.keeper).getString();
        } catch (RuntimeException invalid) { return ""; }
    }
    private static String label(String key) {
        if (key == null || key.isBlank()) return "";
        if (!net.minecraft.locale.Language.getInstance().has(key))
            return Component.translatable("chronicle.bmfstown.foreign.unknown_item").getString();
        return Component.translatable(key).getString();
    }
    private static String items(List<Line> lines) {
        var pieces = new java.util.ArrayList<String>();
        for (var line : lines) {
            if (line == null || line.count <= 0 || line.label == null || line.label.isBlank()) return "";
            String unit = "receipt_item";
            if (line.label.equals("item.minecraft.arrow") || line.label.startsWith("item.minecraft.tipped_arrow")
                    || line.label.equals("item.minecraft.spectral_arrow")) unit = "receipt_arrow";
            else if (line.label.equals("item.minecraft.feather") || line.label.equals("item.minecraft.lead")
                    || line.label.equals("item.minecraft.stick") || line.label.equals("item.minecraft.bamboo"))
                unit = "receipt_long";
            pieces.add(Component.translatable("chronicle.bmfstown.foreign." + unit, label(line.label), line.count).getString());
        }
        return String.join(Component.translatable("chronicle.bmfstown.foreign.receipt_separator").getString(), pieces);
    }
}
