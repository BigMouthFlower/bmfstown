package com.bmf.bmfstown.pet;

import com.bmf.bmfstown.entity.NavOps;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.TraitType;
import com.bmf.bmfstown.event.Occurrence;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.Wolf;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/** A dead knight dog keeps its bond (and both slots). An unloaded pet never schedules a return. */
public final class KnightDogs {
    private KnightDogs() {}

    public static boolean knight(Resident owner) {
        var traits = owner.getTraitState();
        return traits.hasTrait(TraitType.DOG_RIDER) && !traits.isMimicking()
                && !com.bmf.bmfstown.town.HostileEncounters.managedActor(owner);
    }

    public static Wolf mount(Resident owner) {
        if (!(owner.level() instanceof ServerLevel level) || !knight(owner)) return null;
        var data = CompanionData.get(level);
        UUID id = data.petOf(owner.getUUID());
        var dog = data.knightDogs.get(id);
        return dog != null && !dog.waiting() && level.getEntity(id) instanceof Wolf wolf
                && wolf.isAlive() && !Companions.playerOwned(wolf) ? wolf : null;
    }

    @Occurrence(value = "pet.knight.return_pending", topic = "pet", resumes = "pet.knight.arrive")
    static boolean fall(ServerLevel level, Animal animal) {
        var data = CompanionData.get(level);
        var old = data.knightDogs.get(animal.getUUID());
        if (old == null || !(animal instanceof Wolf wolf)) return false;
        if (old.waiting()) return true;
        CompoundTag saved = wolf.saveWithoutId(new CompoundTag());
        var appearance = new CompoundTag();
        // Whitelist visuals only. Never resurrect passengers, damage, inventory or leash state.
        for (String key : new String[]{"variant", "CollarColor", "CustomName", "CustomNameVisible"}) {
            if (saved.contains(key)) appearance.put(key, saved.get(key).copy());
        }
        data.knightDogs.put(wolf.getUUID(), new CompanionData.KnightDog(level.getGameTime() + 200L, appearance));
        data.setDirty();
        return true;
    }

    @Occurrence(value = "pet.knight.arrive", topic = "pet")
    static void ensure(Resident owner, ServerLevel level) {
        if (!owner.isAlive() || owner.isRemoved() || !owner.isAddedToLevel() || !knight(owner)
                || owner.getIdentity().isForeignVisitor() || owner.getIdentity().isWanderer()) return;
        var data = CompanionData.get(level);
        UUID id = data.petOf(owner.getUUID());
        var dog = data.knightDogs.get(id);
        // A legacy bond, including an unloaded ordinary wolf, is never replaced or promoted.
        if (id != null && (dog == null || !dog.waiting() || level.getGameTime() < dog.due())) return;
        if (data.pending(owner.getUUID()) != null) return;
        if (id != null) for (ServerLevel world : level.getServer().getAllLevels()) {
            if (world.getEntity(id) != null) return;
        }
        Wolf wolf = EntityType.WOLF.create(level);
        if (wolf == null) return;
        BlockPos spawn = safePlace(level, owner, wolf);
        if (spawn == null) return;
        Vec3 pos = Vec3.atBottomCenterOf(spawn);
        wolf.moveTo(pos.x, pos.y, pos.z, owner.getYRot(), wolf.getXRot());
        if (dog == null) {
            wolf.finalizeSpawn(level, level.getCurrentDifficultyAt(spawn), MobSpawnType.MOB_SUMMONED, null);
            wolf.setAge(0);
            AnimalNames.ensureNamed(wolf);
        } else {
            var fresh = wolf.saveWithoutId(new CompoundTag());
            fresh.merge(dog.appearance());
            wolf.load(fresh);
            wolf.setUUID(id);
        }
        wolf.setPersistenceRequired();
        if (!level.addFreshEntity(wolf)) return;
        if (!owner.isAlive() || !wolf.isAlive()
                || (dog == null ? !data.add(wolf.getUUID(), CompanionData.Bond.atHome(owner, null))
                : data.knightDogs.get(id) != dog)) {
            wolf.discard();
            return;
        }
        data.knightDogs.put(wolf.getUUID(), CompanionData.KnightDog.alive());
        data.setDirty();
        CompanionGoal.attach(wolf);
    }

    private static BlockPos safePlace(ServerLevel level, Resident owner, Wolf wolf) {
        for (BlockPos pos : BlockPos.withinManhattan(owner.blockPosition(), 3, 2, 3)) {
            if (!level.hasChunkAt(pos) || !level.getWorldBorder().isWithinBounds(pos)
                    || NavOps.hazardousColumn(level, pos) || !level.getFluidState(pos).isEmpty()
                    || !level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)) continue;
            var box = wolf.getDimensions(wolf.getPose()).makeBoundingBox(Vec3.atBottomCenterOf(pos));
            wolf.setPos(Vec3.atBottomCenterOf(pos));
            if (level.noCollision(wolf, box) && level.getEntities(wolf, box).isEmpty()
                    && owner.hasLineOfSight(wolf)) return pos.immutable();
        }
        return null;
    }
}
