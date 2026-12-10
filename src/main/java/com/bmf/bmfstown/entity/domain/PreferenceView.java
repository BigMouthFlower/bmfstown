package com.bmf.bmfstown.entity.domain;

import java.util.List;
import java.util.ArrayList;
import java.util.Objects;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;

/** Authoritative effective preference, sent as display data rather than resolved again on the client. */
public record PreferenceView(String id, String category, boolean liked, String source, Component name) {
    private static final String FIELD = "EffectivePreferences";

    public PreferenceView {
        Objects.requireNonNull(id);
        Objects.requireNonNull(category);
        Objects.requireNonNull(source);
        name = Objects.requireNonNull(name).copy();
    }

    static void write(CompoundTag out, List<PreferenceView> views) {
        if (views == null) return; // no snapshot yet; distinct from a resident with no active preferences
        ListTag rows = new ListTag();
        for (PreferenceView v : views) {
            CompoundTag row = new CompoundTag();
            row.putString("Id", v.id);
            row.putString("Category", v.category);
            row.putBoolean("Liked", v.liked);
            row.putString("Source", v.source);
            row.put("Name", ComponentSerialization.CODEC.encodeStart(NbtOps.INSTANCE, v.name).getOrThrow());
            rows.add(row);
        }
        out.put(FIELD, rows);
    }

    static List<PreferenceView> read(CompoundTag in) {
        if (!in.contains(FIELD, Tag.TAG_LIST)) return null;
        ListTag rows = in.getList(FIELD, Tag.TAG_COMPOUND);
        List<PreferenceView> result = new ArrayList<>(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            CompoundTag r = rows.getCompound(i);
            if (r.getString("Id").isEmpty() || r.getString("Category").isEmpty()
                    || r.getString("Source").isEmpty() || !r.contains("Liked", Tag.TAG_BYTE)
                    || !r.contains("Name")) continue;
            ComponentSerialization.CODEC.parse(NbtOps.INSTANCE, r.get("Name")).result().ifPresent(n ->
                    result.add(new PreferenceView(r.getString("Id"), r.getString("Category"),
                            r.getBoolean("Liked"), r.getString("Source"), n)));
        }
        return List.copyOf(result);
    }
}
