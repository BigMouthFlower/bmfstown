package com.bmf.bmfstown.town;

import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import java.util.*;

/** Per-zone policy and explicitly selected service counter; not a second order queue. */
public final class KitchenLedger extends SavedData {
    public enum Policy {
        BALANCED,
        DELIVERY,
        FAVORITES
    }

    private final CompoundTag towns;

    public KitchenLedger() {
        this(new CompoundTag());
    }

    private KitchenLedger(CompoundTag data) {
        towns = data;
    }

    public static KitchenLedger get(ServerLevel l) {
        return l.getServer()
                .overworld()
                .getDataStorage()
                .computeIfAbsent(
                        new Factory<>(KitchenLedger::new, (n, p) -> new KitchenLedger(n.copy())),
                        "bmfstown_kitchens");
    }

    public CompoundTag save(CompoundTag n, HolderLookup.Provider p) {
        n.merge(towns);
        return n;
    }

    public static CompoundTag settings(ServerLevel l, Town t, TownZone z) {
        return get(l).towns.getCompound(t.id().toString()).getCompound(z.id().toString()).copy();
    }

    public static void write(ServerLevel l, Town t, TownZone z, CompoundTag config) {
        var d = get(l);
        var n = d.towns.getCompound(t.id().toString());
        n.put(z.id().toString(), config.copy());
        d.towns.put(t.id().toString(), n);
        d.setDirty();
    }

    static CompoundTag movements(ServerLevel l, Town t) {
        var d = get(l);
        var n = d.towns.getCompound("transit");
        if (!d.towns.contains("transit")) d.towns.put("transit", n);
        var row = n.getCompound(t.id().toString());
        if (!n.contains(t.id().toString())) n.put(t.id().toString(), row);
        return row;
    }

    public static Policy policy(CompoundTag n) {
        int i = n.getInt("policy");
        return i >= 0 && i < 3 ? Policy.values()[i] : Policy.BALANCED;
    }

    public static List<BlockPos> outputs(ServerLevel l, Town t, TownZone z) {
        var n = settings(l, t, z);
        if (!n.contains("output", Tag.TAG_LONG)) return List.of();
        var p = BlockPos.of(n.getLong("output"));
        return validCounter(l, t, z, p) ? List.of(p) : List.of();
    }

    private static BlockPos partner(ServerLevel l, BlockPos p) {
        if (!l.hasChunkAt(p)) return p;
        var st = l.getBlockState(p);
        if (st.getBlock() instanceof net.minecraft.world.level.block.ChestBlock
                && st.getValue(net.minecraft.world.level.block.ChestBlock.TYPE)
                        != net.minecraft.world.level.block.state.properties.ChestType.SINGLE)
            return p.relative(net.minecraft.world.level.block.ChestBlock.getConnectedDirection(st));
        return p;
    }

    private static boolean sameBox(ServerLevel l, BlockPos a, BlockPos b) {
        return a.equals(b)
                || a.distManhattan(b) == 1 && (partner(l, a).equals(b) || partner(l, b).equals(a));
    }

    public static net.minecraft.world.Container counterBox(ServerLevel l, Town t, BlockPos p) {
        if (WorkshopInventory.loadedContainer(l, t, p) == null || !l.hasChunkAt(partner(l, p)))
            return null;
        return partner(l, p).equals(p)
                ? WorkshopInventory.loadedContainer(l, t, p)
                : net.minecraft.world.level.block.entity.HopperBlockEntity.getContainerAt(l, p);
    }

    public static boolean validCounter(ServerLevel l, Town t, TownZone z, BlockPos p) {
        for (var other : t.zones(TownWandMode.DINING))
            if (!other.id().equals(z.id())) {
                var old = settings(l, t, other);
                if (old.contains("output", Tag.TAG_LONG)
                        && sameBox(l, BlockPos.of(old.getLong("output")), p)) return false;
            }
        return z.contains(p)
                && t.contains(p)
                && counterBox(l, t, p) != null
                && !ChefProducts.station(l.getBlockState(p));
    }

    public static boolean isServing(ServerLevel l, Town t, BlockPos p) {
        for (var z : t.zones(TownWandMode.DINING)) {
            var row = settings(l, t, z);
            if (row.contains("output", Tag.TAG_LONG)) {
                var at = BlockPos.of(row.getLong("output"));
                if (z.contains(at)
                        && t.contains(at)
                        && t.workshop().containers.contains(at.asLong())
                        && sameBox(l, at, p)
                        && (!l.hasChunkAt(at)
                                || WorkshopInventory.loadedContainer(l, t, at) != null
                                        && !ChefProducts.station(l.getBlockState(at)))) return true;
            }
        }
        return false;
    }
}
