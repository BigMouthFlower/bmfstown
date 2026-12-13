package com.bmf.bmfstown.town;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

import java.util.List;
import java.util.UUID;

/** 只扩充外镇存档的新子树。不重写出访单格式，不用枚举序号表示历史类型。 */
final class ForeignWorldStorage {
    private ForeignWorldStorage() {}

    static CompoundTag write(ForeignWorld world) {
        var root = new CompoundTag();
        root.putLong("Anchor", world.anchor);
        root.putInt("NextHost", world.hostCursor);
        root.putInt("NextTown", world.townCursor);
        ListTag places = new ListTag();
        for (var p : world.places.values()) {
            var row = new CompoundTag();
            row.putUUID("Id", p.id);
            row.putString("Dimension", p.geo.dimension());
            row.putInt("X", p.geo.x());
            row.putInt("Z", p.geo.z());
            row.put("Biomes", strings(p.geo.biomes()));
            row.put("Products", strings(p.geo.products()));
            row.putLong("Founded", p.founded);
            row.putInt("Scale", p.scale);
            row.putInt("Population", p.population);
            row.putLong("Month", p.month);
            row.putBoolean("Fallen", p.fallen);
            row.putBoolean("Exiled", p.exiled);
            row.putLong("FallenDay", p.fallenDay);
            row.putString("LeaderName", p.leaderName);
            row.putBoolean("Settled", p.settled);
            places.add(row);
        }
        root.put("Places", places);
        ListTag people = new ListTag();
        for (var p : world.people.values()) {
            var row = new CompoundTag();
            row.putUUID("Id", p.id);
            row.putUUID("Origin", p.origin);
            if (p.home != null) row.putUUID("Home", p.home);
            row.putString("Name", p.name);
            row.putString("Activity", p.activity);
            row.put("Archive", p.archive.copy());
            people.add(row);
        }
        root.put("People", people);
        ListTag relations = new ListTag();
        world.relations.forEach((key, score) -> {
            var row = new CompoundTag();
            row.putUUID("A", key.a());
            row.putUUID("B", key.b());
            row.putInt("Score", score);
            relations.add(row);
        });
        root.put("Relations", relations);
        ListTag hosts = new ListTag();
        world.localNames.forEach((id, name) -> {
            var row = new CompoundTag();
            row.putUUID("Id", id);
            row.putString("Name", name);
            hosts.add(row);
        });
        root.put("Hosts", hosts);
        world.history.save(root);
        return root;
    }

    static void read(ForeignWorld world, CompoundTag root) {
        world.anchor = root.contains("Anchor") ? root.getLong("Anchor") : Long.MIN_VALUE;
        world.hostCursor = root.getInt("NextHost");
        world.townCursor = root.getInt("NextTown");
        for (Tag raw : root.getList("Places", Tag.TAG_COMPOUND)) {
            CompoundTag row = (CompoundTag) raw;
            if (!row.hasUUID("Id") || row.getString("Dimension").isBlank()) continue;
            var geo = new ForeignGeography(row.getString("Dimension"), row.getInt("X"), row.getInt("Z"),
                    strings(row, "Biomes"), strings(row, "Products"));
            var p = new ForeignWorld.Place(row.getUUID("Id"), geo, row.getLong("Founded"),
                    Math.clamp(row.getInt("Scale"), 0, 2), row.getInt("Population"), row.getLong("Month"));
            p.fallen = row.getBoolean("Fallen");
            p.exiled = row.getBoolean("Exiled");
            p.fallenDay = row.contains("FallenDay") ? row.getLong("FallenDay") : Long.MIN_VALUE;
            p.leaderName = row.getString("LeaderName");
            p.settled = row.getBoolean("Settled");
            world.places.put(p.id, p);
        }
        for (Tag raw : root.getList("People", Tag.TAG_COMPOUND)) {
            CompoundTag row = (CompoundTag) raw;
            if (!row.hasUUID("Id") || !row.hasUUID("Origin")) continue;
            UUID id = row.getUUID("Id");
            world.people.put(id, new ForeignWorld.Person(id, row.getUUID("Origin"), row.getString("Name"),
                    row.getCompound("Archive").copy(), ForeignHistory.uuid(row, "Home"), row.getString("Activity")));
        }
        for (Tag raw : root.getList("Relations", Tag.TAG_COMPOUND)) {
            CompoundTag row = (CompoundTag) raw;
            if (!row.hasUUID("A") || !row.hasUUID("B")) continue;
            world.relations.put(ForeignWorld.Pair.of(row.getUUID("A"), row.getUUID("B")),
                    Math.clamp(row.getInt("Score"), -100, 100));
        }
        for (Tag raw : root.getList("Hosts", Tag.TAG_COMPOUND)) {
            CompoundTag row = (CompoundTag) raw;
            if (row.hasUUID("Id")) world.localNames.put(row.getUUID("Id"), row.getString("Name"));
        }
        world.history.load(root);
    }

    private static ListTag strings(List<String> list) {
        ListTag rows = new ListTag();
        list.forEach(s -> rows.add(StringTag.valueOf(s)));
        return rows;
    }

    private static List<String> strings(CompoundTag row, String key) {
        return row.getList(key, Tag.TAG_STRING).stream().map(Tag::getAsString).toList();
    }
}
