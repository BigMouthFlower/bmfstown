package com.bmf.bmfstown.entity;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import java.util.UUID;

/** Each pasture and species has one livestock target and one slaughter permission shared by its workers. */
public final class FarmRules extends SavedData {
    private CompoundTag zones = new CompoundTag();

    public static FarmRules get(ServerLevel l) {
        return l.getDataStorage()
                .computeIfAbsent(
                        new Factory<>(FarmRules::new, FarmRules::load),
                        "bmfstown_pasture_policies");
    }

    private CompoundTag rule(UUID id, String species) {
        return zones.getCompound(id.toString()).getCompound(species);
    }

    /** Shared unfinished slaughter, scoped to this registered pasture and species. */
    public UUID cullTarget(UUID zone, String species) {
        var r = rule(zone, species);
        return r.hasUUID("CullTarget") ? r.getUUID("CullTarget") : null;
    }

    public void cullTarget(UUID zone, String species, UUID target) {
        if (java.util.Objects.equals(cullTarget(zone,species),target)) return;
        var r=rule(zone,species);
        if (!r.getBoolean("Meat")) return;
        if (target == null) r.remove("CullTarget");
        else r.putUUID("CullTarget",target);
        setDirty();
    }

    public void read(UUID id, String species, CompoundTag draft) {
        var x = rule(id, species);
        draft.putLong("HerdRev", x.getLong("Rev"));
        draft.putInt("Head", x.getInt("Head"));
        draft.putBoolean("Meat", x.getBoolean("Meat"));
    }

    public boolean install(UUID id, String species, CompoundTag draft) {
        var rule = rule(id, species);
        if (draft.getLong("HerdRev") != rule.getLong("Rev")) return false;
        if (draft.getInt("Head") == rule.getInt("Head")
                && draft.getBoolean("Meat") == rule.getBoolean("Meat")) return true;
        var all = zones.getCompound(id.toString());
        all.put(species, rule);
        zones.put(id.toString(), all);
        rule.remove("CullTarget");
        rule.putLong("Rev", rule.getLong("Rev") + 1);
        rule.putInt("Head", draft.getInt("Head"));
        rule.putBoolean("Meat", draft.getBoolean("Meat"));
        setDirty();
        return true;
    }

    public CompoundTag save(CompoundTag n, HolderLookup.Provider reg) {
        n.put("Zones", zones);
        return n;
    }

    public static FarmRules load(CompoundTag n, HolderLookup.Provider reg) {
        var d = new FarmRules();
        d.zones = n.getCompound("Zones");
        return d;
    }
}
