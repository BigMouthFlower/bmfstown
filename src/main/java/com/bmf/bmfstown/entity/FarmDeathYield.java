package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.BmfTown;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;

/** Only collect items that the real death of the assigned animal actually put in this world. */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class FarmDeathYield {
    private static final ThreadLocal<Strike> ACTIVE = new ThreadLocal<>();

    private static final class Strike {
        final Resident farmer;
        final Animal animal;
        Collection<ItemEntity> drops = List.of();

        Strike(Resident farmer, Animal animal) {
            this.farmer = farmer;
            this.animal = animal;
        }
    }

    @SubscribeEvent
    public static void observe(LivingDropsEvent event) {
        var strike = ACTIVE.get();
        if (strike != null && event.getEntity() == strike.animal
                && event.getSource().getEntity() == strike.farmer) {
            // Do not cancel or edit the event. Other mods can still remove, replace or cancel drops.
            strike.drops = event.getDrops();
        }
    }

    static List<ItemStack> collect(Resident farmer, Animal animal) {
        var state = new Strike(farmer, animal);
        var previous = ACTIVE.get();
        ACTIVE.set(state);
        try {
            farmer.doHurtTarget(animal);
        } finally {
            if (previous == null) ACTIVE.remove();
            else ACTIVE.set(previous);
        }
        var packed = new ArrayList<ItemStack>();
        if (animal.isAlive() || !(farmer.level() instanceof ServerLevel level)) return packed;
        for (var drop : state.drops) {
            if (!drop.isAlive() || drop.level() != level || level.getEntity(drop.getUUID()) != drop
                    || drop.getOwner() != null && drop.getOwner() != farmer
                    || drop.getTarget() != null && !farmer.getUUID().equals(drop.getTarget())) continue;
            var remainder = drop.getItem().copy();
            int n = FarmCrops.insert(farmer.getInventory(), remainder);
            if (n == 0) continue;
            packed.add(drop.getItem().copyWithCount(n));
            if (remainder.isEmpty()) drop.discard();
            else drop.setItem(remainder);
        }
        return packed;
    }

    private FarmDeathYield() {}
}