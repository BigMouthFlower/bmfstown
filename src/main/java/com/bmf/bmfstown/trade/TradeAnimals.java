package com.bmf.bmfstown.trade;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.pet.Companions;
import com.bmf.bmfstown.town.ForeignVisits;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownWandMode;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityMountEvent;
import net.neoforged.neoforge.event.entity.EntityTravelToDimensionEvent;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/** 在架动物只认货单上的实体，未装载时不寻回、不补生，重新加载再核验。 */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class TradeAnimals {
    private TradeAnimals() {}
    static final String MARK = "BmfCaravanVisit";
    static final List<EntityType<? extends Animal>> TYPES = List.of(
            EntityType.CAT, EntityType.WOLF, EntityType.FOX, EntityType.RABBIT, EntityType.PARROT, EntityType.COW);

    static void stage(ServerLevel level, Town host, CaravanCargo.Lot lot, Set<String> products) {
        var local = TYPES.stream().filter(t -> products.contains(BuiltInRegistries.ENTITY_TYPE.getKey(t).toString())).toList();
        if (local.isEmpty() && lot.quotaBound()) return;
        var pool = local.isEmpty() ? TYPES : local;
        Animal animal = pool.get(level.random.nextInt(pool.size())).create(level);
        if (animal == null) return;
        for (BlockPos candidate : BlockPos.spiralAround(lot.plaza, 5, Direction.EAST, Direction.SOUTH)) {
            BlockPos pos = candidate.immutable();
            if (!host.containsEntity(pos) || !level.hasChunkAt(pos)
                    || host.zones(TownWandMode.PLAZA).stream().noneMatch(zone ->
                    zone.contains(pos) || zone.contains(pos.below()))) continue;
            var floor = level.getBlockState(pos.below());
            if (!floor.isFaceSturdy(level, pos.below(), Direction.UP) || !floor.getFluidState().isEmpty()
                    || floor.is(Blocks.MAGMA_BLOCK) || floor.is(Blocks.CAMPFIRE) || floor.is(Blocks.SOUL_CAMPFIRE)
                    || floor.is(Blocks.CACTUS) || !level.isEmptyBlock(pos) || !level.isEmptyBlock(pos.above())) continue;
            animal.moveTo(pos.getBottomCenter());
            var box = animal.getBoundingBox().inflate(.05, 0, .05);
            if (!level.hasChunksAt(BlockPos.containing(box.minX, box.minY, box.minZ),
                    BlockPos.containing(box.maxX, box.maxY, box.maxZ))
                    || !level.noCollision(animal, box) || !level.getEntities(null, box).isEmpty()) continue;
            animal.finalizeSpawn(level, level.getCurrentDifficultyAt(pos), MobSpawnType.MOB_SUMMONED, null);
            if (owned(animal)) return;
            animal.setPersistenceRequired();
            if (animal.canPickUpLoot()) {
                animal.getPersistentData().putBoolean("BmfCaravanLoot", true);
                animal.setCanPickUpLoot(false);
            }
            animal.addTag(MARK);
            animal.getPersistentData().putUUID(MARK, lot.visit);
            animal.restrictTo(lot.plaza, 5);
            lot.animal = animal.getUUID();
            lot.stock |= CaravanCargo.ANIMAL;
            if (!level.addFreshEntity(animal)) {
                lot.animal = null;
                lot.stock &= ~CaravanCargo.ANIMAL;
            }
            return;
        }
    }

    static boolean owned(Animal animal) {
        return animal instanceof OwnableEntity pet && pet.getOwnerUUID() != null || Companions.registered(animal);
    }

    static boolean marked(Entity entity) {
        return entity instanceof Animal && entity.getTags().contains(MARK) && entity.getPersistentData().hasUUID(MARK);
    }

    static boolean matches(Animal animal, CaravanCargo.Lot lot) {
        return lot != null && lot.available(CaravanCargo.ANIMAL) && animal.getUUID().equals(lot.animal)
                && marked(animal) && animal.getPersistentData().getUUID(MARK).equals(lot.visit);
    }

    static void release(Animal animal) {
        if (animal.getPersistentData().getBoolean("BmfCaravanLoot")) {
            animal.setCanPickUpLoot(true);
            animal.getPersistentData().remove("BmfCaravanLoot");
        }
        animal.removeTag(MARK);
        animal.getPersistentData().remove(MARK);
        animal.clearRestriction();
    }

    static String check(Animal animal, CaravanCargo.Lot lot, ServerPlayer player) {
        if (animal == null || !matches(animal, lot) || !animal.isAlive()) return CaravanTrade.key("missing");
        if (owned(animal) || animal.isPassenger() || animal.isVehicle() || animal.getLeashData() != null)
            return CaravanTrade.key("occupied");
        if (player != null) {
            if (!animal.canBeLeashed()) return CaravanTrade.key("unleashable");
            if (player.level() != animal.level()) return CaravanTrade.key("missing");
            if (player.distanceToSqr(animal) > 49) return CaravanTrade.key("near");
            if (!player.hasLineOfSight(animal)) return CaravanTrade.key("animal_sight");
        }
        return "";
    }

    @SubscribeEvent
    public static void interact(PlayerInteractEvent.EntityInteract event) {
        if (marked(event.getTarget())) {
            event.setCancellationResult(InteractionResult.CONSUME);
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void specific(PlayerInteractEvent.EntityInteractSpecific event) {
        if (marked(event.getTarget())) {
            event.setCancellationResult(InteractionResult.CONSUME);
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void ride(EntityMountEvent event) {
        if (event.isMounting() && marked(event.getEntityMounting())) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void portal(EntityTravelToDimensionEvent event) {
        if (marked(event.getEntity())) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void target(LivingChangeTargetEvent event) {
        if (event.getNewAboutToBeSetTarget() != null && marked(event.getEntity())) event.setCanceled(true);
    }

    private static CaravanCargo.Lot current(ServerLevel level, Animal animal) {
        UUID visit = animal.getPersistentData().getUUID(MARK);
        var lot = CaravanCargo.get(level).lots.get(visit);
        return matches(animal, lot) && ForeignVisits.current(level, visit, lot.merchant) ? lot : null;
    }

    @SubscribeEvent
    public static void loaded(EntityJoinLevelEvent event) {
        if (!event.loadedFromDisk() || !(event.getLevel() instanceof ServerLevel level)
                || !(event.getEntity() instanceof Animal a) || !marked(a)) return;
        if (owned(a)) {
            release(a);
            return;
        }
        var lot = current(level, a);
        if (lot == null) event.setCanceled(true);
        else a.restrictTo(lot.plaza, 5);
    }

    @SubscribeEvent
    public static void wander(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Animal a) || !(a.level() instanceof ServerLevel level)
                || (a.tickCount + a.getId()) % 20 != 0 || !marked(a)) return;
        if (owned(a)) {
            release(a);
            return;
        }
        var lot = current(level, a);
        if (lot == null) {
            a.discard();
            return;
        }
        if (a.isOnFire() || a.isInWater() || a.getLastHurtByMob() != null || a.hurtTime > 0) return;
        if (!a.blockPosition().closerThan(lot.plaza, 6) && level.hasChunkAt(lot.plaza))
            a.getNavigation().moveTo(lot.plaza.getX() + .5, lot.plaza.getY(), lot.plaza.getZ() + .5, com.bmf.bmfstown.config.Speeds.normal());
    }

    @SubscribeEvent
    public static void cleanup(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level != level.getServer().overworld()
                || level.getGameTime() % 40 != 0) return;
        var data = CaravanCargo.get(level);
        for (var lot : List.copyOf(data.lots.values())) {
            if (ForeignVisits.current(level, lot.visit, lot.merchant)) continue;
            if (lot.available(CaravanCargo.ANIMAL) && lot.animal != null) {
                for (ServerLevel dimension : level.getServer().getAllLevels()) {
                    if (dimension.getEntity(lot.animal) instanceof Animal a && matches(a, lot)) {
                        if (owned(a)) release(a);
                        else a.discard();
                    }
                }
            }
            data.lots.remove(lot.visit);
            data.setDirty();
        }
        if (data.claims.removeIf(c -> !data.lots.containsKey(c.visit())
                && !ForeignVisits.current(level, c.visit(), c.victim()))) data.setDirty();
    }
}
