package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.town.TownZone;
import it.unimi.dsi.fastutil.longs.Long2ByteLinkedOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;
import java.util.*;

/** Sparse observations per registered field. An observation is a hint, never authority to harvest. */
public final class FarmPlants extends SavedData {
    private final Map<UUID, Long2ByteLinkedOpenHashMap> byZone = new HashMap<>();

    public static FarmPlants get(ServerLevel level) {
        return level.getDataStorage()
                .computeIfAbsent(
                        new Factory<>(FarmPlants::new, FarmPlants::load),
                        "bmfstown_observed_crops");
    }

    public void observe(TownZone z, BlockPos p, BlockState state) {
        int code = 0;
        for (var crop : FarmCrops.Crop.values())
            if (state.is(crop.block)
                    || (crop == FarmCrops.Crop.GLOW && state.is(Blocks.CAVE_VINES_PLANT))) {
                code = crop.ordinal() + 1;
                break;
            }
        var entries = byZone.get(z.id());
        if (code == 0) {
            if (entries != null && entries.remove(p.asLong()) != 0) {
                if (entries.isEmpty()) byZone.remove(z.id());
                setDirty();
            }
            return;
        }
        if (entries == null) {
            entries = new Long2ByteLinkedOpenHashMap();
            byZone.put(z.id(), entries);
        }
        if (entries.put(p.asLong(), (byte) code) != code) setDirty();
    }

    public int size(UUID z) {
        var entries = byZone.get(z);
        return entries == null ? 0 : entries.size();
    }

    public BlockPos next(UUID z) {
        var entries = byZone.get(z);
        if (entries == null || entries.isEmpty()) return null;
        long key = entries.firstLongKey();
        entries.getAndMoveToLast(key);
        return BlockPos.of(key);
    }

    public CompoundTag save(CompoundTag tag, HolderLookup.Provider regs) {
        var zones = new ListTag();
        byZone.forEach(
                (z, entries) -> {
                    var n = new CompoundTag();
                    n.putUUID("Zone", z);
                    n.putLongArray("Pos", entries.keySet().toLongArray());
                    n.putByteArray("Kind", entries.values().toByteArray());
                    zones.add(n);
                });
        tag.put("Fields", zones);
        return tag;
    }

    public static FarmPlants load(CompoundTag n, HolderLookup.Provider regs) {
        var d = new FarmPlants();
        for (var t : n.getList("Fields", 10)) {
            var e = (CompoundTag) t;
            if (!e.hasUUID("Zone")) continue;
            var k = e.getLongArray("Pos");
            var v = e.getByteArray("Kind");
            var field = new Long2ByteLinkedOpenHashMap();
            for (int i = 0; i < Math.min(k.length, v.length); i++)
                if (v[i] > 0 && v[i] <= FarmCrops.Crop.values().length) field.put(k[i], v[i]);
            if (!field.isEmpty()) d.byZone.put(e.getUUID("Zone"), field);
        }
        return d;
    }
}
