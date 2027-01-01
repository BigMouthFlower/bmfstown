package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.town.*;
import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.*;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.BlockEvent;
import java.util.*;

@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class FarmRepairs extends SavedData {
    public record Loss(UUID zone, BlockPos soil, FarmCrops.Crop crop, boolean harvested) {}

    private final Map<Long, Loss> losses = new HashMap<>();
    private final Map<UUID, LinkedHashSet<Long>> byZone = new HashMap<>();

    public static FarmRepairs get(ServerLevel l) {
        return l.getDataStorage()
                .computeIfAbsent(
                        new Factory<>(FarmRepairs::new, FarmRepairs::load),
                        "bmfstown_trampled_crops");
    }

    private void put(Loss e) {
        remove(e.soil.asLong());
        losses.put(e.soil.asLong(), e);
        byZone.computeIfAbsent(e.zone, k -> new LinkedHashSet<>()).add(e.soil.asLong());
        setDirty();
    }

    private void remove(long key) {
        var old = losses.remove(key);
        if (old != null) {
            var ids = byZone.get(old.zone);
            ids.remove(key);
            if (ids.isEmpty()) byZone.remove(old.zone);
            setDirty();
        }
    }

    public Loss next(UUID zone) {
        var ids = byZone.get(zone);
        if (ids == null || ids.isEmpty()) return null;
        var key = ids.iterator().next();
        ids.remove(key);
        ids.add(key);
        return losses.get(key);
    }

    public boolean matches(Loss e) {
        return e != null && e.equals(losses.get(e.soil.asLong()));
    }

    public CompoundTag save(CompoundTag tag, HolderLookup.Provider reg) {
        var list = new ListTag();
        for (var e : losses.values()) {
            var n = new CompoundTag();
            n.putUUID("Zone", e.zone);
            n.putLong("Soil", e.soil.asLong());
            n.putString("Crop", e.crop.name());
            n.putBoolean("Harvested", e.harvested);
            list.add(n);
        }
        tag.put("Pending", list);
        return tag;
    }

    public static FarmRepairs load(CompoundTag tag, HolderLookup.Provider reg) {
        var d = new FarmRepairs();
        for (var v : tag.getList("Pending", 10)) {
            var n = (CompoundTag) v;
            try {
                d.put(
                        new Loss(
                                n.getUUID("Zone"),
                                BlockPos.of(n.getLong("Soil")),
                                FarmCrops.Crop.valueOf(n.getString("Crop")),
                                n.getBoolean("Harvested")));
            } catch (IllegalArgumentException ignored) {
            }
        }
        return d;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void trampled(BlockEvent.FarmlandTrampleEvent event) {
        if (!(event.getLevel() instanceof ServerLevel l)) return;
        var pos = event.getPos();
        var plant = pos.above();
        if (!l.getBlockState(pos).is(Blocks.FARMLAND)) return;
        var crop =
                Arrays.stream(FarmCrops.Crop.values())
                        .filter(
                                c ->
                                        c.block instanceof CropBlock
                                                && l.getBlockState(plant).is(c.block))
                        .findFirst()
                        .orElse(null);
        if (crop == null) return;
        var t = TownSaveData.get(l).townAt(l, plant);
        if (t == null) return;
        var zones = t.zones(TownWandMode.FIELD).stream().filter(z -> z.contains(plant)).toList();
        if (zones.size() == 1)
            get(l).put(new Loss(zones.getFirst().id(), pos.immutable(), crop, false));
    }

    private static void invalidate(BlockEvent event) {
        if (event.getLevel() instanceof ServerLevel l) {
            var d = get(l);
            d.remove(event.getPos().asLong());
            d.remove(event.getPos().below().asLong());
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void placed(BlockEvent.EntityPlaceEvent e) {
        invalidate(e);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void broken(BlockEvent.BreakEvent e) {
        invalidate(e);
    }

    public void awaitSeed(UUID zone, BlockPos harvested, FarmCrops.Crop crop) {
        put(new Loss(zone, harvested.below(), crop, true));
    }

    private static boolean wet(ServerLevel l, BlockPos b) {
        for (var p : BlockPos.betweenClosed(b.offset(-4, 0, -4), b.offset(4, 1, 4)))
            if (l.hasChunkAt(p) && l.getFluidState(p).is(FluidTags.WATER)) return true;
        return l.isRainingAt(b.above());
    }

    public boolean safe(ServerLevel l, Loss e) {
        return matches(e)
                && l.hasChunkAt(e.soil)
                && l.isEmptyBlock(e.soil.above())
                && (e.harvested
                        ? l.getBlockState(e.soil).is(Blocks.FARMLAND)
                        : l.getBlockState(e.soil).is(Blocks.DIRT) && wet(l, e.soil));
    }

    public boolean restore(ServerLevel l, Resident r, Loss e, Container inv) {
        if (!safe(l, e) || !e.soil.closerToCenterThan(r.position(), 3.5)) return false;
        int seed = FarmPlan.slot(inv, e.crop.seed), tool = -1;
        for (int i = 0; i < inv.getContainerSize(); i++)
            if (inv.getItem(i).getItem() instanceof HoeItem) {
                tool = i;
                break;
            }
        if (seed < 0 || !e.harvested && tool < 0) return false;
        if (!e.harvested && !l.setBlock(e.soil, Blocks.FARMLAND.defaultBlockState(), 3))
            return false;
        var plant = e.crop.block.defaultBlockState();
        if (!l.isEmptyBlock(e.soil.above())
                || !plant.canSurvive(l, e.soil.above())
                || !l.setBlock(e.soil.above(), plant, 3)) {
            if (!e.harvested
                    && l.getBlockState(e.soil).is(Blocks.FARMLAND)
                    && l.isEmptyBlock(e.soil.above()))
                l.setBlock(e.soil, Blocks.DIRT.defaultBlockState(), 3);
            return false;
        }
        inv.removeItem(seed, 1);
        if (!e.harvested) inv.getItem(tool).hurtAndBreak(1, l, null, k -> {});
        inv.setChanged();
        remove(e.soil.asLong());
        return true;
    }
}
