package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.town.Town;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

import java.util.Comparator;

/** A description of labour already performed, never a second inventory.
 * A customer may leave the bench; all live station leases are still released normally. */
final class SmithRepairProgress {
    private static final String KEY = "BmfSmithRepairWork";
    private SmithRepairProgress() {}

    private static String key(EquipmentRepairRules.SlotRef slot) {
        return slot.equipment() == null ? "inv_" + slot.inventorySlot() : slot.equipment().getName();
    }
    private static CompoundTag book(Resident customer) { return customer.getPersistentData().getCompound(KEY); }

    static void clear(Resident customer, EquipmentRepairRules.SlotRef slot) {
        var data = book(customer);
        data.remove(key(slot));
        if (data.isEmpty()) customer.getPersistentData().remove(KEY);
    }

    static CompoundTag match(ServerLevel level, Resident customer, EquipmentRepairCoordinator.Session session) {
        var note = book(customer).getCompound(key(session.slot()));
        if (note.isEmpty() || !note.hasUUID("Town") || !note.getUUID("Town").equals(session.townId())
                || !note.getString("Dimension").equals(level.dimension().location().toString())) return null;
        var expected = ItemStack.parseOptional(level.registryAccess(), note.getCompound("Expected"));
        if (!EquipmentRepairRules.stillMatches(customer, session.slot(), expected)) return null;
        return note;
    }

    /** Serialize the expected stack only when the operation starts/changes, not every tick.
     * The only writer of this transient view is the smith holding a validated session. */
    static CompoundTag start(ServerLevel level, Resident customer, EquipmentRepairCoordinator.Session session,
                             String heat, int total) {
        var note = new CompoundTag();
        note.putUUID("Town", session.townId()); note.putString("Dimension", level.dimension().location().toString());
        note.put("Expected",session.expected().save(level.registryAccess()));
        note.putInt("Total",total); note.putString("Heat",heat==null?"":heat);
        note.putString("Equipment",session.slot().equipment()==null?"":session.slot().equipment().getName());
        note.putInt("Inventory",session.slot().inventorySlot());
        var data = book(customer);
        data.put(key(session.slot()), note);
        customer.getPersistentData().put(KEY, data);
        return note;
    }

    private static EquipmentRepairRules.SlotRef slot(CompoundTag n) {
        String name=n.getString("Equipment");
        if (name.isEmpty()) return EquipmentRepairRules.SlotRef.ofInventory(n.getInt("Inventory"));
        for (var value:EquipmentSlot.values()) if(value.getName().equals(name)) return EquipmentRepairRules.SlotRef.ofEquipment(value);
        return null;
    }

    /** A paid-for automatic finishing step may still need attention even after durability has
     * recovered. It does not require additional stock and never calls repair again. */
    static EquipmentRepairRules.CustomerPlan pendingHeat(ServerLevel level, Town town, Resident customer) {
        if (!customer.getPersistentData().contains(KEY, Tag.TAG_COMPOUND)) return null;
        var data=book(customer);
        for (String key : new java.util.TreeSet<>(data.getAllKeys())) {
            var n=data.getCompound(key);
            var slot=slot(n);
            if(slot==null || !n.hasUUID("Town") || !town.id().equals(n.getUUID("Town"))
                    || !n.getString("Dimension").equals(level.dimension().location().toString())
                    || !EquipmentRepairRules.stillMatches(customer,slot,ItemStack.parseOptional(level.registryAccess(),n.getCompound("Expected")))){
                data.remove(key);
                continue;
            }
            var heat=n.getString("Heat");
            if(!"temper".equals(heat) && !"quench".equals(heat)) continue;
            var gear=EquipmentRepairRules.stackAt(customer,slot);
            for(var smith:EquipmentRepairRules.availableBlacksmiths(level,town,customer)) {
                if (!SmithWork.allowed(smith,heat) || !SmithFacilities.missing(smith,heat).isEmpty()) continue;
                var anvil=EquipmentRepairRules.findTownAnvils(level,town).stream()
                        .filter(p->!NavOps.blocked(customer,p) && !NavOps.blocked(smith,p)
                                && !EquipmentRepairCoordinator.anvilBusy(level,p) && !SmithFacilities.occupied(level,p,smith))
                        .min(Comparator.comparingDouble(p->customer.blockPosition().distSqr(p))).orElse(null);
                if (anvil!=null) return new EquipmentRepairRules.CustomerPlan(anvil,smith.getUUID(),slot,gear.copy());
            }
        }
        if (data.isEmpty()) customer.getPersistentData().remove(KEY);
        return null;
    }

    static EquipmentRepairRules.CustomerPlan next(ServerLevel l,Town t,Resident customer) {
        var heat=pendingHeat(l,t,customer);
        return heat!=null ? heat : EquipmentRepairRules.planCustomer(l,t,customer).plan();
    }

    static boolean canStart(ServerLevel l,Town t,Resident customer,EquipmentRepairRules.CustomerPlan p,boolean rider) {
        if (p==null) return false;
        var note=book(customer).getCompound(key(p.slot()));
        if (!note.getString("Heat").isEmpty()) {
            var available=pendingHeat(l,t,customer);
            return available!=null && available.blacksmithId().equals(p.blacksmithId())
                    && available.anvilPos().equals(p.anvilPos()) && available.slot().equals(p.slot())
                    && EquipmentRepairRules.stillMatches(customer,p.slot(),p.expected())
                        && com.bmf.bmfstown.town.ArmoryOrders.repairEnabled(l,t.id(),customer.getUUID())
                        && EquipmentRepairRules.safe(customer,rider);
        }
        return EquipmentRepairRules.planStillUsable(l,t,customer,p,rider);
    }
}
