package com.bmf.bmfstown.town;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;

/** A receipt on the real authorized pantry, not another inventory. Canceled orders never earn delivery. */
public final class KitchenHandoff {
    private static final String KEY = "BmfKitchenHandoff";

    public record Ticket(UUID order, UUID producer, String product, int count, int slot) {}

    public static void stage(
            ServerLevel l,
            Town t,
            BlockPos p,
            TownProduction.Order o,
            UUID worker,
            UUID zone,
            ItemStack item,
            int count) {
        if (count <= 0 || o == null || !o.open() || !l.hasChunkAt(p)) return;
        var be = l.getBlockEntity(p);
        if (be == null) return;
        var n = be.getPersistentData().getCompound(KEY);
        var row = n.getCompound(worker.toString());
        if (!row.hasUUID("order") || !o.id().equals(row.getUUID("order"))) row = new CompoundTag();
        row.putUUID("order", o.id());
        row.putUUID("worker", worker);
        row.putString("product", o.product());
        row.putUUID("zone", zone);
        row.put("sample", item.copyWithCount(1).save(l.registryAccess()));
        row.putInt("units", Math.min(o.reserved(worker), row.getInt("units") + count));
        n.put(worker.toString(), row);
        be.getPersistentData().put(KEY, n);
        be.setChanged();
    }

    public static int staged(ServerLevel l, Town t, BlockPos p, UUID zone) {
        if (!l.hasChunkAt(p)) return 0;
        var be = l.getBlockEntity(p);
        var b = WorkshopInventory.loadedContainer(l, t, p);
        if (be == null || b == null) return 0;
        var data = be.getPersistentData().getCompound(KEY);
        int total = 0;
        int[] used = new int[b.getContainerSize()];
        for (String k : data.getAllKeys()) {
            var row = data.getCompound(k);
            if (!row.hasUUID("zone") || !zone.equals(row.getUUID("zone")) || !row.hasUUID("order"))
                continue;
            var o = TownProduction.get(l).find(t.id(), row.getUUID("order"));
            if (o == null || !o.open()) continue;
            var sample = ItemStack.parseOptional(l.registryAccess(), row.getCompound("sample"));
            int n = row.getInt("units");
            for (int i = 0; i < used.length && n > 0; i++) {
                var stack = b.getItem(i);
                if (ItemStack.isSameItemSameComponents(stack, sample)) {
                    int q = Math.min(n, stack.getCount() - used[i]);
                    used[i] += q;
                    n -= q;
                    total += q;
                }
            }
        }
        return total;
    }

    public static Ticket next(ServerLevel l, Town t, BlockPos p, UUID onlyWorker) {
        return next(l, t, p, onlyWorker, null);
    }

    public static Ticket next(ServerLevel l, Town t, BlockPos p, UUID onlyWorker, UUID zone) {
        if (p == null || !l.hasChunkAt(p)) return null;
        var b = WorkshopInventory.loadedContainer(l, t, p);
        var be = l.getBlockEntity(p);
        if (be == null || b == null) return null;
        var n = be.getPersistentData().getCompound(KEY);
        for (String id : new TreeSet<>(n.getAllKeys())) {
            var row = n.getCompound(id);
            if (!row.hasUUID("order") || !row.hasUUID("worker")) {
                n.remove(id);
                be.setChanged();
                continue;
            }
            var owner = row.getUUID("worker");
            var order = TownProduction.get(l).find(t.id(), row.getUUID("order"));
            if (order == null || !order.open() || order.reserved(owner) <= 0) {
                n.remove(id);
                be.setChanged();
                continue;
            }
            if (onlyWorker != null && !onlyWorker.equals(owner)
                    || zone != null && (!row.hasUUID("zone") || !zone.equals(row.getUUID("zone"))))
                continue;
            var sample = ItemStack.parseOptional(l.registryAccess(), row.getCompound("sample"));
            for (int i = 0; i < b.getContainerSize(); i++)
                if (!sample.isEmpty() && ItemStack.isSameItemSameComponents(b.getItem(i), sample))
                    return new Ticket(
                            order.id(),
                            owner,
                            order.product(),
                            Math.min(row.getInt("units"), b.getItem(i).getCount()),
                            i);
            n.remove(id);
            be.setChanged();
        }
        return null;
    }

    public static boolean awaiting(ServerLevel l, Town t, BlockPos p, UUID producer, UUID order) {
        var staged = next(l, t, p, producer);
        if (staged != null && staged.order.equals(order)) return true;
        var entries = KitchenLedger.movements(l, t);
        for (String id : new ArrayList<>(entries.getAllKeys())) {
            var tag = entries.getCompound(id);
            if (!tag.hasUUID("owner")
                    || !producer.equals(tag.getUUID("owner"))
                    || !tag.hasUUID("order")
                    || !order.equals(tag.getUUID("order"))) continue;
            var carrier = UUID.fromString(id);
            var entity = l.getEntity(carrier);
            if (entity == null) {
                var known = TownResidentDirectory.get(l).resident(t.id(), carrier);
                if (known != null
                        && known.profession()
                                == com.bmf.bmfstown.entity.profile.ProfessionType.CHEF) return true;
                entries.remove(id);
                KitchenLedger.get(l).setDirty();
                continue;
            }
            if (entity instanceof com.bmf.bmfstown.entity.Resident r
                    && r.isAlive()
                    && r.getIdentity().profession()
                            == com.bmf.bmfstown.entity.profile.ProfessionType.CHEF
                    && t.id().equals(r.getIdentity().townId())
                    && r.getPersistentData().hasUUID("Chef_order")
                    && r.getPersistentData().getUUID("Chef_order").equals(order)) return true;
            entries.remove(id);
            KitchenLedger.get(l).setDirty();
        }
        return false;
    }

    public static void arrived(ServerLevel l, Town t, UUID carrier) {
        KitchenLedger.movements(l, t).remove(carrier.toString());
        KitchenLedger.get(l).setDirty();
    }

    public static void taken(
            ServerLevel l, Town t, BlockPos p, Ticket ticket, UUID carrier, int actual) {
        if (!l.hasChunkAt(p)) return;
        var be = l.getBlockEntity(p);
        if (be == null) return;
        var n = be.getPersistentData().getCompound(KEY);
        var row = n.getCompound(ticket.producer.toString());
        if (!row.hasUUID("order") || !ticket.order.equals(row.getUUID("order"))) return;
        var receipt = new CompoundTag();
        receipt.putUUID("owner", ticket.producer);
        receipt.putUUID("order", ticket.order);
        receipt.putInt("units", actual);
        KitchenLedger.movements(l, t).put(carrier.toString(), receipt);
        KitchenLedger.get(l).setDirty();
        int left = row.getInt("units") - actual;
        if (left <= 0) n.remove(ticket.producer.toString());
        else row.putInt("units", left);
        be.setChanged();
    }
}
