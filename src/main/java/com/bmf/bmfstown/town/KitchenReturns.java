package com.bmf.bmfstown.town;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.*;
import com.bmf.bmfstown.preference.food.DiningMeal;

/** Surplus from previous days stays in real containers. A changed stock count invalidates the old maker's receipt. */
public final class KitchenReturns {
    private KitchenReturns() {}

    private static int actual(Container b, ItemStack sample) {
        int n = 0;
        for (int i = 0; i < b.getContainerSize(); i++) {
            var s = b.getItem(i);
            if (ItemStack.isSameItemSameComponents(s, sample)) n += s.getCount();
        }
        return n;
    }

    public static void placed(
            ServerLevel l, Town t, TownZone z, Container b, ItemStack s, int moved) {
        if (moved <= 0 || z == null) return;
        var cfg = KitchenLedger.settings(l, t, z);
        var rows = cfg.getCompound("CounterReceipts");
        Set<String> present = new HashSet<>();
        for (int i = 0; i < b.getContainerSize(); i++)
            if (!b.getItem(i).isEmpty()) present.add(ChefProducts.key(b.getItem(i)));
        for (String oldId : new ArrayList<>(rows.getAllKeys()))
            if (!present.contains(oldId)) rows.remove(oldId);
        String id = ChefProducts.key(s);
        var rec = rows.getCompound(id);
        int after = actual(b, s);
        var old = ItemStack.parseOptional(l.registryAccess(), rec.getCompound("item"));
        boolean contiguous =
                ItemStack.isSameItemSameComponents(old, s) && rec.getInt("after") == after - moved;
        long day = Math.floorDiv(l.getDayTime(), 24000L);
        int count = contiguous ? rec.getInt("supplied") + moved : moved;
        rec.putInt("supplied", count);
        rec.putInt("after", after);
        rec.putLong("day", day);
        rec.put("item", s.copyWithCount(1).save(l.registryAccess()));
        rows.put(id, rec);
        cfg.put("CounterReceipts", rows);
        KitchenLedger.write(l, t, z, cfg);
    }

    public static int next(
            ServerLevel l,
            Town t,
            TownZone z,
            Container b,
            BlockPos pos,
            KitchenDemand.Count need) {
        if (z == null || b == null || need.deficit() > 0) return -1;
        var cfg = KitchenLedger.settings(l, t, z);
        var rows = cfg.getCompound("CounterReceipts");
        long today = Math.floorDiv(l.getDayTime(), 24000L);
        int keep = Math.max(1, Math.max(need.guests().size(), cfg.getInt("usedPrev")));
        boolean changed = false;
        for (int i = 0; i < b.getContainerSize(); i++) {
            var item = b.getItem(i);
            if (item.isEmpty()) continue;
            String key = ChefProducts.key(item);
            if (!rows.contains(key)) continue;
            var row = rows.getCompound(key);
            if (today <= row.getLong("day")) continue;
            var sample = ItemStack.parseOptional(l.registryAccess(), row.getCompound("item"));
            if (!ItemStack.isSameItemSameComponents(item, sample)) continue;
            int total = actual(b, item);
            if (total != row.getInt("after")) {
                rows.remove(key);
                changed = true;
                continue;
            }
            if (need.stocked() > keep
                    && row.getInt("supplied") > 0
                    && total > DiningMeal.reservedAt(l, pos, item)) {
                if (changed) {
                    cfg.put("CounterReceipts", rows);
                    KitchenLedger.write(l, t, z, cfg);
                }
                return i;
            }
        }
        if (changed) {
            cfg.put("CounterReceipts", rows);
            KitchenLedger.write(l, t, z, cfg);
        }
        return -1;
    }

    public static void removed(ServerLevel l, Town t, TownZone z, Container b, ItemStack item) {
        var cfg = KitchenLedger.settings(l, t, z);
        var rows = cfg.getCompound("CounterReceipts");
        String key = ChefProducts.key(item);
        var row = rows.getCompound(key);
        int left = row.getInt("supplied") - 1;
        if (left <= 0) rows.remove(key);
        else {
            row.putInt("supplied", left);
            row.putInt("after", actual(b, item));
        }
        cfg.put("CounterReceipts", rows);
        KitchenLedger.write(l, t, z, cfg);
    }
}
