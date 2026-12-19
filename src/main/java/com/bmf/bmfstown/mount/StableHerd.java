package com.bmf.bmfstown.mount;

import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.pet.KnightDogs;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.horse.Horse;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Global UUID ownership index; no copied entity NBT and no inference of death from an empty chunk. */
public final class StableHerd extends SavedData {
    public record Entry(UUID town, UUID zone, BlockPos home, UUID rider, boolean out) {
        boolean validRider(Resident resident) {
            return resident != null && resident.isAlive() && resident.getUUID().equals(rider)
                    && !KnightDogs.knight(resident) && !resident.getIdentity().isForeignVisitor()
                    && !resident.getIdentity().isWanderer() && town.equals(resident.getIdentity().townId())
                    && resident.getIdentity().profession() == com.bmf.bmfstown.entity.profile.ProfessionType.WARRIOR;
        }

        public TownZone stable(ServerLevel level) {
            Town host = TownSaveData.get(level).findTown(town);
            if (host == null || !host.dimension().equals(level.dimension().location().toString())) return null;
            for (TownZone z : host.zones(TownWandMode.STABLE)) if (z.id().equals(zone)) return z;
            return null;
        }
    }

    private final Map<UUID, Entry> horses = new HashMap<>();
    // The handler is active only for a registered mount, never for wild or player horses.
    final java.util.WeakHashMap<Horse, net.minecraft.world.phys.Vec3> inside = new java.util.WeakHashMap<>();
    private final Map<UUID, UUID> byRider = new HashMap<>();

    public static StableHerd get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(
                new Factory<>(StableHerd::new, StableHerd::load), "bmfstown_stables");
    }

    public Entry entry(Horse horse) { return horses.get(horse.getUUID()); }
    public UUID horseOf(Resident rider) { return horseOf(rider.getUUID()); }
    public UUID horseOf(UUID rider) { return byRider.get(rider); }

    public static boolean assignable(Resident rider, Town host) {
        return rider != null && rider.isAlive() && rider.isAddedToLevel() && !rider.isRemoved()
                && rider.getIdentity().profession() == com.bmf.bmfstown.entity.profile.ProfessionType.WARRIOR && !KnightDogs.knight(rider)
                && !rider.getIdentity().isForeignVisitor() && !rider.getIdentity().isWanderer()
                && host.id().equals(rider.getIdentity().townId());
    }

    private void put(UUID id, Entry next) {
        Entry previous = horses.remove(id);
        if (previous != null && previous.rider() != null) byRider.remove(previous.rider(), id);
        if (next != null) {
            horses.put(id, next);
            if (next.rider() != null) byRider.put(next.rider(), id);
        }
        setDirty();
    }

    /** Shared by the rack preview and the authoritative arrival check, including merchant deliveries. */
    public enum Registration {
        READY, INVALID, FOREIGN, REGISTERED, AWAY, BUSY, FOAL, UNTAMED, NEED_LEAD, TOO_FAR
    }

    public static boolean serviceReady(Horse horse) { return !horse.isBaby() && horse.isTamed(); }

    public Registration registration(Horse horse, Town town, TownZone zone, LivingEntity lead) {
        if (!(horse.level() instanceof ServerLevel level) || level != lead.level() || !lead.isAlive()
                || !horse.isAlive() || !horse.isAddedToLevel() || !zone.contains(horse.blockPosition())
                || !town.zones(TownWandMode.STABLE).contains(zone)
                || !town.dimension().equals(level.dimension().location().toString())) return Registration.INVALID;
        Entry old = entry(horse);
        if (old != null) {
            if (!old.town().equals(town.id())) return Registration.FOREIGN;
            if (old.zone().equals(zone.id()) && zone.contains(old.home())) return Registration.REGISTERED;
            if (old.out()) return Registration.AWAY;
        }
        if (horse.isVehicle() || horse.isPassenger()) return Registration.BUSY;
        if (!horse.isBaby() && !horse.isTamed()) return Registration.UNTAMED;
        if (horse.getLeashHolder() != lead) return Registration.NEED_LEAD;
        if (horse.distanceToSqr(lead) > 64) return Registration.TOO_FAR;
        return Registration.READY;
    }

    @Occurrence(value = "stable.register", topic = "stable")
    public boolean register(Horse horse, Town town, TownZone zone, LivingEntity lead) {
        if (registration(horse, town, zone, lead) != Registration.READY) return false;
        Entry old = entry(horse);
        put(horse.getUUID(), new Entry(town.id(), zone.id(), horse.blockPosition(), old == null ? null : old.rider(), false));
        horse.setPersistenceRequired();
        if (horse.level() instanceof net.minecraft.server.level.ServerLevel level) {
            com.bmf.bmfstown.town.GuideProgress.get(level).discoverWitnesses(level, "horses", horse, lead);
        }
        return true;
    }

    @Occurrence(value = "stable.assign", topic = "stable")
    public boolean assign(Horse horse, Town town, TownZone zone, Resident rider) {
        Entry old = entry(horse);
        if (old == null || !old.town().equals(town.id()) || !old.zone().equals(zone.id())
                || !zone.contains(old.home()) || !zone.contains(horse.blockPosition()) || horse.isVehicle() || !horse.isAlive()
                || horse.isPassenger() || old.out() || !town.zones(TownWandMode.STABLE).contains(zone)) return false;
        if (rider != null && (!serviceReady(horse) || !assignable(rider, town) || rider.level() != horse.level() || horseOf(rider) != null)) return false;
        if (rider == null && old.rider() == null) return false;
        put(horse.getUUID(), new Entry(old.town(), old.zone(), old.home(), rider == null ? null : rider.getUUID(), false));
        return true;
    }

    /** Retain ownership until the horse can be led to another stable, not a phantom rider slot. */
    void retireAssignment(Horse horse, Entry row, boolean out) {
        if (entry(horse) != row || row.rider() == null && out == row.out()) return;
        put(horse.getUUID(), new Entry(row.town(), row.zone(), row.home(), null, out));
    }

    void mark(Horse horse, boolean out) {
        Entry old = entry(horse);
        if (old != null && old.out() != out)
            put(horse.getUUID(), new Entry(old.town(), old.zone(), old.home(), old.rider(), out));
    }

    @Occurrence(value = "stable.loss", topic = "stable", resumes = "stable.register")
    public static void onDeath(LivingEntity victim) {
        if (!(victim.level() instanceof ServerLevel level)) return;
        if (victim instanceof Horse horse) {
            StableHerd herd = get(level);
            if (herd.entry(horse) != null) herd.put(horse.getUUID(), null);
        } else if (victim instanceof Resident resident) {
            StableHerd herd = get(level);
            UUID id = herd.horseOf(resident);
            Entry old = herd.horses.get(id);
            if (old != null) {
                herd.put(id, new Entry(old.town(), old.zone(), old.home(), null, true));
                if (level.getEntity(id) instanceof Horse horse && horse.getLeashHolder() == victim)
                    horse.dropLeash(true, false);
            }
        }
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        ListTag list = new ListTag();
        horses.forEach((id, horse) -> {
            CompoundTag row = new CompoundTag();
            row.putUUID("Horse", id);
            row.putUUID("Town", horse.town());
            row.putUUID("Zone", horse.zone());
            row.putLong("Home", horse.home().asLong());
            if (horse.rider() != null) row.putUUID("Rider", horse.rider());
            row.putBoolean("Out", horse.out());
            list.add(row);
        });
        tag.put("Horses", list);
        return tag;
    }

    static StableHerd load(CompoundTag tag, HolderLookup.Provider provider) {
        var herd = new StableHerd();
        for (Tag t : tag.getList("Horses", Tag.TAG_COMPOUND)) {
            CompoundTag row = (CompoundTag)t;
            if (!row.hasUUID("Horse") || !row.hasUUID("Town") || !row.hasUUID("Zone") || !row.contains("Home")) continue;
            UUID id = row.getUUID("Horse");
            if (herd.horses.containsKey(id)) continue;
            UUID rider = row.hasUUID("Rider") ? row.getUUID("Rider") : null;
            if (herd.byRider.containsKey(rider)) rider = null;
            herd.put(id, new Entry(row.getUUID("Town"), row.getUUID("Zone"), BlockPos.of(row.getLong("Home")),
                    rider, row.getBoolean("Out")));
        }
        herd.setDirty(false);
        return herd;
    }
}
