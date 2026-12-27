package com.bmf.bmfstown.town;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.HashMap;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** The shared arrival timetable and each host's policy for future departures. */
public final class WandererState extends SavedData {
    public static final String DATA_NAME = "bmfstown_wanderers";
    public static final int DEFAULT_THRESHOLD = 30;
    private final Map<UUID, Boolean> spawning = new HashMap<>();
    private final Map<UUID, Integer> thresholds = new HashMap<>();
    // Members receive actual arrivals together at the end of the server tick. The journal is durable.
    final Map<UUID,List<Migrants.ArrivalNotice>> arrivals = new LinkedHashMap<>();
    private long nextArrivalDay = -1L;

    public static WandererState get(ServerLevel anyLevel) {
        return anyLevel.getServer().overworld().getDataStorage()
                .computeIfAbsent(new Factory<>(WandererState::new, WandererState::load), DATA_NAME);
    }

    public boolean isEnabled(UUID townId) {
        return spawning.getOrDefault(townId, true);
    }

    public void setEnabled(UUID townId, boolean enabled) {
        if (isEnabled(townId) == enabled) return;
        if (enabled) spawning.remove(townId);
        else spawning.put(townId, false);
        setDirty();
    }

    public int threshold(UUID townId) {
        return thresholds.getOrDefault(townId, DEFAULT_THRESHOLD);
    }

    public void setThreshold(UUID townId, int population) {
        if (population < 0) throw new IllegalArgumentException("negative immigration threshold");
        if (threshold(townId) == population) return;
        if (population == DEFAULT_THRESHOLD) thresholds.remove(townId);
        else thresholds.put(townId, population);
        setDirty();
    }

    public boolean accepts(UUID townId, int population) {
        return isEnabled(townId) && population < threshold(townId);
    }

    public long nextArrivalDay() { return nextArrivalDay; }

    public void setNextArrivalDay(long day) {
        nextArrivalDay = day;
        setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag tag, net.minecraft.core.HolderLookup.Provider registries) {
        var switches = new CompoundTag();
        spawning.forEach((id, value) -> switches.putBoolean(id.toString(), value));
        var limits = new CompoundTag();
        thresholds.forEach((id, value) -> limits.putInt(id.toString(), value));
        tag.put("Switches", switches);
        tag.put("Thresholds", limits);
        tag.putLong("NextArrivalDay", nextArrivalDay);
        return tag;
    }

    public static WandererState load(CompoundTag tag, net.minecraft.core.HolderLookup.Provider registries) {
        var state = new WandererState();
        // The old save had no manual/automatic provenance for false. Preserve false rather
        // than reopening a town against its residents' wishes. Do not import thresholdSeen.
        var switches = tag.getCompound("Switches");
        for (var key : switches.getAllKeys()) {
            try {
                if (switches.contains(key, Tag.TAG_BYTE) && !switches.getBoolean(key))
                    state.spawning.put(UUID.fromString(key), false);
            } catch (IllegalArgumentException ignored) {}
        }
        var limits = tag.getCompound("Thresholds");
        for (var key : limits.getAllKeys()) {
            try {
                if (limits.contains(key, Tag.TAG_INT) && limits.getInt(key) >= 0)
                    state.thresholds.put(UUID.fromString(key), limits.getInt(key));
            } catch (IllegalArgumentException ignored) {}
        }
        state.nextArrivalDay = tag.contains("NextArrivalDay") ? tag.getLong("NextArrivalDay") : -1L;
        return state;
    }
}
