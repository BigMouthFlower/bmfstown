package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.town.*;
import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.*;
import net.minecraft.world.*;
import net.minecraft.world.item.*;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.entity.TamableAnimal;
import java.util.*;

public final class FarmPlan {
    public static CompoundTag root(Resident r) {
        var data = r.getPersistentData();
        if (!data.contains("FarmPlans", 10)) data.put("FarmPlans", new CompoundTag());
        return data.getCompound("FarmPlans");
    }

    public static CompoundTag plan(Resident r, UUID zone) {
        var n = root(r).getCompound(zone.toString());
        if (n.contains("Species") && r.level() instanceof ServerLevel l)
            FarmRules.get(l).read(zone, n.getString("Species"), n);
        return n;
    }

    public static Town town(ServerLevel l, Resident r) {
        var id = r.getIdentity().townId();
        return id == null ? null : TownSaveData.get(l).findTown(id.toString());
    }

    public static Container box(ServerLevel l, Town t, CompoundTag p) {
        if (!p.contains("Box")) return null;
        var b = BlockPos.of(p.getLong("Box"));
        if (!t.contains(b) || !t.workshop().containers.contains(b.asLong()) || !l.hasChunkAt(b))
            return null;
        return l.getBlockEntity(b) instanceof Container c ? c : null;
    }

    public static int count(Container c, Item item) {
        int n = 0;
        for (int i = 0; i < c.getContainerSize(); i++)
            if (c.getItem(i).is(item)) n += c.getItem(i).getCount();
        return n;
    }

    public static int slot(Container c, Item item) {
        for (int i = 0; i < c.getContainerSize(); i++) if (c.getItem(i).is(item)) return i;
        return -1;
    }

    public static boolean protectedAnimal(Animal a) {
        return com.bmf.bmfstown.pet.Companions.registered(a)
                || a.hasCustomName()
                || a.isLeashed()
                || a.isVehicle()
                || a.isPassenger()
                || a instanceof TamableAnimal
                || a instanceof AbstractHorse
                || a.getPersistentData().getBoolean("FarmProtected");
    }

    public static boolean ambiguous(Animal a, Town t) {
        return !a.getPersistentData().hasUUID("FarmZone")
                && t.zones(TownWandMode.PASTURE).stream()
                                .filter(z -> z.contains(a.blockPosition()))
                                .limit(2)
                                .count()
                        > 1;
    }

    public static boolean countsIn(Animal a, Town t, TownZone z) {
        var tag = a.getPersistentData();
        return a.isAlive()
                && z.contains(a.blockPosition())
                && (tag.hasUUID("FarmZone")
                        ? tag.hasUUID("FarmTown")
                                && t.id().equals(tag.getUUID("FarmTown"))
                                && z.id().equals(tag.getUUID("FarmZone"))
                        : !ambiguous(a, t));
    }

    public static List<TownZone> zones(Town t) {
        var z = new ArrayList<>(t.zones(TownWandMode.FIELD));
        z.addAll(t.zones(TownWandMode.PASTURE));
        return z;
    }

    public static String kind(Town t, TownZone z) {
        return t.zones(TownWandMode.PASTURE).contains(z) ? "pasture" : "field";
    }

    public static boolean allowed(CompoundTag p, String key) {
        return p.getBoolean("Do" + key);
    }
}
