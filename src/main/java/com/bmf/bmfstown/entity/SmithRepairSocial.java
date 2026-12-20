package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.domain.Events;
import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.leisure.FamiliarFaces;
import com.bmf.bmfstown.leisure.LifeStories;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;

/** Social effects belong to a completed resident repair, not an order, stage or preview. */
public final class SmithRepairSocial {
    private SmithRepairSocial() {}

    @Occurrence(value = "smith.repair.completed", topic = "smith.repair")
    public static void completed(ServerLevel level, Resident smith, Resident customer, ItemStack repaired) {
        if (repaired.isEmpty() || smith == customer || !smith.isAlive() || !customer.isAlive()
                || smith.isRemoved() || customer.isRemoved() || smith.level() != level || customer.level() != level) return;
        FamiliarFaces.afterSharedAction(level, smith, customer);
        if (customer.getProfession() != com.bmf.bmfstown.entity.profile.ProfessionType.WARRIOR) return;
        Events.happen(customer, level, EventType.SMITH_REPAIR_RECEIVED);
        Events.happen(smith, level, EventType.SMITH_REPAIR_COMPLETED);
        LifeStories.repaired(level, smith, repaired, true);
        LifeStories.repaired(level, customer, repaired, false);
    }
}
