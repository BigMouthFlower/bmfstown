package com.bmf.bmfstown.preference.food;

import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.WorkMode;
import com.bmf.bmfstown.town.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.HitResult;

/** Receipts identify already existing inventory contents. They are never item storage
 * and cannot recreate a missing vessel. An unreachable cabinet is not a reason to stop living. */
final class VesselReturns {
    private static final String KEY = "DiningVesselReturns";
    private static final class Receipt {
        final UUID town, zone;
        final String dimension;
        final BlockPos box;
        final int slot;
        final ItemStack ref, kind;
        long next;
        int failures, lastCount;

        Receipt(UUID town, UUID zone, String dim, BlockPos box, int slot, ItemStack ref) {
            this.town = town; this.zone = zone; dimension = dim; this.box = box; this.slot = slot;
            this.ref = ref; kind = ref.copyWithCount(1); lastCount = ref.getCount();
        }
        boolean matches(Resident r) {
            var stack = r.getInventory().getItem(slot);
            if (stack != ref || stack.isEmpty() || stack.getCount() < lastCount ||
                    !ItemStack.isSameItemSameComponents(stack, kind)) return false;
            lastCount = stack.getCount();
            return true;
        }
    }

    // At most one owed vessel per distinct original meal slot. Other bowls may stack on top;
    // we never take more than one, and replacing the stack even with an identical bowl cancels it.
    private final Map<Integer, Receipt> receipts = new LinkedHashMap<>();
    private Receipt walking;
    private Path owned;
    private long walkStart, wake;
    boolean pending() { return !receipts.isEmpty(); }
    boolean walking() { return walking != null; }

    void track(Resident r, UUID town, UUID zone, BlockPos box, int slot, ItemStack deposited) {
        if (slot < 0 || deposited.isEmpty() || r.getInventory().getItem(slot) != deposited) return;
        receipts.put(slot, new Receipt(town, zone, r.level().dimension().location().toString(),
                box, slot, deposited));
        wake = 0;
    }

    void inventoryChanged(Resident r) {
        if (receipts.isEmpty()) return;
        // If any part of a merged stack was taken, the remaining items could all be personal.
        receipts.values().removeIf(q -> !q.matches(r));
        if (walking != null && receipts.get(walking.slot) != walking) release(r);
    }

    void save(Resident r, CompoundTag tag) {
        var entries = new ListTag();
        for (Receipt q : receipts.values()) {
            if (!q.matches(r)) continue;
            var n = new CompoundTag();
            n.putUUID("Town", q.town); n.putUUID("Zone", q.zone);
            n.putString("Dimension", q.dimension); n.putLong("Counter", q.box.asLong());
            n.putInt("Slot", q.slot); n.put("Kind", q.kind.save(r.registryAccess())); entries.add(n);
        }
        if (!entries.isEmpty()) tag.put(KEY, entries); else tag.remove(KEY);
    }

    void load(Resident r, CompoundTag tag) {
        receipts.clear(); walking = null; owned = null; wake = 0;
        var entries = tag.getList(KEY, Tag.TAG_COMPOUND);
        for (int i = 0; i < Math.min(entries.size(), r.getInventory().getContainerSize()); ++i) {
            var n = entries.getCompound(i); int slot = n.getInt("Slot");
            if (!n.contains("Slot", Tag.TAG_INT) || slot < 0 || slot >= r.getInventory().getContainerSize()
                    || !n.hasUUID("Town") || !n.hasUUID("Zone") || !n.contains("Counter", Tag.TAG_LONG)
                    || n.getString("Dimension").isEmpty()) continue;
            var original = ItemStack.parseOptional(r.registryAccess(), n.getCompound("Kind"));
            var actual = r.getInventory().getItem(slot);
            if (original.isEmpty() || actual.isEmpty() || !ItemStack.isSameItemSameComponents(original, actual)) continue;
            receipts.putIfAbsent(slot, new Receipt(n.getUUID("Town"), n.getUUID("Zone"), n.getString("Dimension"),
                    BlockPos.of(n.getLong("Counter")), slot, actual));
        }
    }

    private void release(Resident r) {
        if (owned != null && r.getNavigation().getPath() == owned) r.getNavigation().stop();
        walking = null; owned = null;
    }
    private boolean pause(Resident r, Receipt q, long now) {
        release(r);
        q.next = now + Math.min(400L, 20L << (q.failures = Math.min(5, q.failures + 1)));
        return false;
    }
    private boolean drop(Resident r, Receipt q) {
        release(r); receipts.remove(q.slot); return false;
    }

    boolean tick(Resident r, boolean eligible) {
        if (!pending() || !(r.level() instanceof ServerLevel level)) return false;
        long now = level.getGameTime();
        if (!eligible || r.getHealth() < r.getMaxHealth() || r.getTarget() != null || r.isUnderThreat()
                || r.isSleeping() || r.isPassenger() || r.getStatus().hunger() <= 6 || r.getWorkMode() == WorkMode.FOLLOW) {
            release(r); wake = now + 20; return false;
        }
        if (now < wake) return walking();
        wake = now + 5;
        Receipt q = walking;
        if (q == null) {
            for (var pending : receipts.values()) if (now >= pending.next) { q = pending; break; }
        }
        if (q == null) return false;
        if (!q.matches(r) || !q.town.equals(r.getIdentity().townId())) return drop(r, q);
        if (!level.dimension().location().toString().equals(q.dimension)) return pause(r, q, now);
        var t = r.boundTown();
        if (t == null) return drop(r, q);
        final UUID expected = q.zone;
        var z = t.zones(TownWandMode.DINING).stream().filter(v -> expected.equals(v.id())).findFirst().orElse(null);
        if (z == null || !z.contains(q.box) || !t.contains(q.box)
                || !t.workshop().containers.contains(q.box.asLong())) return drop(r, q);
        var n = KitchenLedger.settings(level, t, z);
        if (!n.contains("output", Tag.TAG_LONG) || n.getLong("output") != q.box.asLong()) return drop(r, q);
        if (!level.hasChunkAt(q.box)) return pause(r, q, now);
        var st = level.getBlockState(q.box);
        if (st.getBlock() instanceof ChestBlock && st.getValue(ChestBlock.TYPE) != ChestType.SINGLE
                && !level.hasChunkAt(q.box.relative(ChestBlock.getConnectedDirection(st)))) return pause(r, q, now);
        if (!(level.getBlockEntity(q.box) instanceof Container)) return drop(r, q);
        if (!KitchenLedger.validCounter(level, t, z, q.box)) return pause(r, q, now);
        var container = KitchenLedger.counterBox(level, t, q.box);
        int dest = acceptingSlot(container, q.kind);
        if (dest < 0) return pause(r, q, now);
        if (!q.box.closerToCenterThan(r.position(), 2.4)) {
            if (walking == q && (now - walkStart >= 1200 || r.getNavigation().getPath() != owned ||
                    r.getNavigation().isDone())) return pause(r, q, now);
            if (walking == q) return true;
            if (!r.onGround() && !r.isInWater()) return pause(r, q, now);
            var p = r.getNavigation().createPath(q.box, 1);
            if (p == null || !p.canReach() || !r.getNavigation().moveTo(p, com.bmf.bmfstown.config.Speeds.normal()))
                return pause(r, q, now);
            walking = q; walkStart = now; owned = r.getNavigation().getPath(); return true;
        }
        var trace = level.clip(new ClipContext(r.getEyePosition(), q.box.getCenter(), ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, r));
        if (trace.getType() != HitResult.Type.MISS && !q.box.equals(trace.getBlockPos())) return pause(r, q, now);
        var old = container.getItem(dest);
        // Remove the receipt before inventory change hooks, then transfer the actual item once.
        drop(r, q);
        var one = r.getInventory().removeItem(q.slot, 1);
        if (one.isEmpty()) return false;
        if (old.isEmpty()) container.setItem(dest, one); else old.grow(one.getCount());
        container.setChanged();
        return false;
    }

    private static int acceptingSlot(Container c, ItemStack kind) {
        if (c == null) return -1;
        for (int i = 0; i < c.getContainerSize(); ++i) {
            var s = c.getItem(i);
            if (c.canPlaceItem(i, kind) && (s.isEmpty() || ItemStack.isSameItemSameComponents(s, kind)
                    && s.getCount() < Math.min(c.getMaxStackSize(), s.getMaxStackSize()))) return i;
        }
        return -1;
    }
}
