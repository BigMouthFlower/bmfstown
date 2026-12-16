package com.bmf.bmfstown.pet;

import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** One world-wide ledger. Loading an entity never creates a second animal or infers a death. */
final class CompanionData extends SavedData {
    private final Map<UUID, Bond> pets = new LinkedHashMap<>();
    private final Map<UUID, UUID> owners = new HashMap<>();
    private final Map<UUID, Loss> unread = new LinkedHashMap<>();

    // Only an accepted death may turn a reserved canine bond into a pending respawn.
    record KnightDog(long due, CompoundTag appearance) {
        boolean waiting() { return due >= 0; }
        static KnightDog alive() { return new KnightDog(-1, new CompoundTag()); }
    }
    final Map<UUID, KnightDog> knightDogs = new HashMap<>();

    void endKnight(UUID pet) {
        KnightDog dog = knightDogs.remove(pet);
        if (dog == null) return;
        if (dog.waiting()) {
            Bond old = pets.remove(pet);
            if (old != null) owners.remove(old.owner(), pet);
        }
        setDirty();
    }

    record Bond(UUID owner, UUID town, UUID house, UUID bereavement) {
        static Bond atHome(Resident owner, UUID death) {
            return new Bond(owner.getUUID(), owner.getIdentity().townId(),
                    owner.getIdentity().housingZoneId(), death);
        }

        TownZone home(ServerLevel level) {
            if (town == null || house == null) return null;
            var place = TownSaveData.get(level).findTown(town);
            if (place == null || !place.dimension().equals(level.dimension().location().toString())) return null;
            for (var zone : place.zones(TownWandMode.HOUSING)) if (zone.id().equals(house)) return zone;
            return null;
        }
    }

    record Loss(UUID animal, String name, String species, long day) {}

    static CompanionData get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(CompanionData::new, CompanionData::load), "bmfstown_companions");
    }

    Bond lookup(UUID pet) { return pets.get(pet); }
    UUID petOf(UUID owner) { return owners.get(owner); }
    Loss pending(UUID owner) { return unread.get(owner); }

    boolean add(UUID pet, Bond bond) {
        if (pets.containsKey(pet) || owners.containsKey(bond.owner()) || unread.containsKey(bond.owner())) return false;
        pets.put(pet, bond);
        owners.put(bond.owner(), pet);
        setDirty();
        return true;
    }

    void updateHome(Resident owner, UUID death) {
        UUID pet = petOf(owner.getUUID());
        if (pet == null) return;
        Bond old = pets.get(pet);
        if (old.bereavement() != null) return;
        if (death == null && Objects.equals(old.town(), owner.getIdentity().townId())
                && Objects.equals(old.house(), owner.getIdentity().housingZoneId())) return;
        pets.put(pet, Bond.atHome(owner, death));
        setDirty();
    }

    UUID lose(Loss loss) {
        Bond bond = pets.remove(loss.animal());
        if (bond == null) return null;
        owners.remove(bond.owner());
        if (bond.bereavement() == null) unread.put(bond.owner(), loss);
        setDirty();
        return bond.owner();
    }

    void acknowledge(UUID owner, Loss loss) {
        if (unread.remove(owner, loss)) setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        var entries = new ListTag();
        pets.forEach((id, bond) -> {
            var t = new CompoundTag();
            t.putUUID("Animal", id);
            t.putUUID("Owner", bond.owner());
            if (bond.town() != null) t.putUUID("Town", bond.town());
            if (bond.house() != null) t.putUUID("House", bond.house());
            if (bond.bereavement() != null) t.putUUID("Bereavement", bond.bereavement());
            KnightDog dog = knightDogs.get(id);
            if (dog != null) {
                t.putLong("DogReturn", dog.due());
                if (dog.waiting()) t.put("DogAppearance", dog.appearance().copy());
            }
            entries.add(t);
        });
        tag.put("Bonds", entries);
        var pending = new ListTag();
        unread.forEach((id, loss) -> {
            var t = new CompoundTag();
            t.putUUID("Owner", id);
            t.putUUID("Animal", loss.animal());
            t.putLong("Day", loss.day());
            t.putString("Name", loss.name());
            t.putString("Species", loss.species());
            pending.add(t);
        });
        tag.put("Unread", pending);
        return tag;
    }

    static CompanionData load(CompoundTag tag, HolderLookup.Provider registries) {
        var data = new CompanionData();
        for (Tag element : tag.getList("Bonds", Tag.TAG_COMPOUND)) {
            var t = (CompoundTag) element;
            if (!t.hasUUID("Animal") || !t.hasUUID("Owner")) continue;
            if (data.add(t.getUUID("Animal"), new Bond(t.getUUID("Owner"),
                    t.hasUUID("Town") ? t.getUUID("Town") : null,
                    t.hasUUID("House") ? t.getUUID("House") : null,
                    t.hasUUID("Bereavement") ? t.getUUID("Bereavement") : null))
                    && t.contains("DogReturn", Tag.TAG_LONG) && !t.hasUUID("Bereavement")) {
                data.knightDogs.put(t.getUUID("Animal"),
                        new KnightDog(t.getLong("DogReturn"), t.getCompound("DogAppearance").copy()));
            }
        }
        for (Tag element : tag.getList("Unread", Tag.TAG_COMPOUND)) {
            var t = (CompoundTag) element;
            if (t.hasUUID("Owner") && t.hasUUID("Animal")) data.unread.putIfAbsent(t.getUUID("Owner"),
                    new Loss(t.getUUID("Animal"), t.getString("Name"), t.getString("Species"), t.getLong("Day")));
        }
        data.setDirty(false);
        return data;
    }
}
