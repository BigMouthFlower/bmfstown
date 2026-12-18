package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.entity.profile.ProfessionType;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;

/** Goods in transit back to their workshop. Neither personal inventory nor available job inputs. */
final class WorkshopReturns {
    private final Map<UUID, List<ItemStack>> byOwner = new HashMap<>();
    UUID liveOwner; // Only for live alchemist cargo; the tavern shares the untagged work list.
    boolean has(UUID owner) { return owner != null && byOwner.containsKey(owner); }

    void take(UUID owner, List<ItemStack> cargo) {
        if (owner == null) return; // unidentifiable old cargo remains in its original compartment
        cargo.removeIf(ItemStack::isEmpty);
        if (!cargo.isEmpty()) {
            byOwner.computeIfAbsent(owner, k -> new ArrayList<>()).addAll(cargo);
            cargo.clear();
        }
    }

    void restore(Resident r) {
        // Old WorkCargo predates source tagging: keep legacy in-place, never infer from personal items.
        if (liveOwner != null && (!liveOwner.equals(r.getIdentity().townId())
                || r.getIdentity().profession()!=ProfessionType.ALCHEMIST)) {
            take(liveOwner,r.getWorkCargo());
            liveOwner=null;
        }
    }

    boolean fits(UUID owner, Container target) {
        var goods = byOwner.get(owner);
        if (goods == null) return false;
        for (int i=0; i<target.getContainerSize(); i++) {
            var slot=target.getItem(i);
            for (var item : goods) {
                if (!slot.isEmpty() && !ItemStack.isSameItemSameComponents(slot,item)) continue;
                int room=Math.min(target.getMaxStackSize(item),item.getMaxStackSize())-slot.getCount();
                int offered=Math.min(room,item.getCount());
                if (offered>0 && target.canPlaceItem(i,offered==item.getCount()?item:item.copyWithCount(offered))) return true;
            }
        }
        return false;
    }

    boolean deliver(UUID owner, Container target) {
        List<ItemStack> goods = byOwner.get(owner);
        if (goods == null) return false;
        boolean moved = false;
        for (var stack : goods) {
            int before = stack.getCount();
            for (int i=0; i<target.getContainerSize() && !stack.isEmpty(); i++)
                if (!target.getItem(i).isEmpty()) JobKit.storeInSlot(target, i, stack);
            JobKit.storeItem(target, stack);
            moved |= stack.getCount() < before;
        }
        goods.removeIf(ItemStack::isEmpty);
        if (goods.isEmpty()) byOwner.remove(owner);
        return moved;
    }

    void write(Resident r, CompoundTag tag) {
        if (liveOwner != null && !r.getWorkCargo().isEmpty()) tag.putUUID("AlchemyCargoSource",liveOwner);
        var list = new ListTag();
        byOwner.forEach((owner, goods) -> {
            for (var stack : goods) if (!stack.isEmpty()) {
                var item = new CompoundTag(); item.putUUID("Town", owner);
                item.put("Stack", stack.save(r.registryAccess())); list.add(item);
            }
        });
        if (!list.isEmpty()) tag.put("WorkshopReturns", list);
    }

    void read(Resident r, CompoundTag tag) {
        byOwner.clear();
        liveOwner=tag.hasUUID("AlchemyCargoSource") ? tag.getUUID("AlchemyCargoSource") : null;
        for (var element : tag.getList("WorkshopReturns", Tag.TAG_COMPOUND)) {
            var item=(CompoundTag)element;
            if (item.hasUUID("Town")) ItemStack.parse(r.registryAccess(),item.getCompound("Stack"))
                .filter(s -> !s.isEmpty()).ifPresent(s -> byOwner.computeIfAbsent(item.getUUID("Town"), k -> new ArrayList<>()).add(s));
        }
    }

    void drop(Resident r) {
        byOwner.values().forEach(goods -> goods.forEach(r::spawnAtLocation));
        byOwner.clear();
    }
}