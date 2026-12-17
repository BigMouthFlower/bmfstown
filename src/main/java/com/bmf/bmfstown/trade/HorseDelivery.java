package com.bmf.bmfstown.trade;

import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.block.ModBlocks;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.NavOps;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.mount.StableHerd;
import com.bmf.bmfstown.mount.StableLeadGoal;
import com.bmf.bmfstown.town.ForeignVisits;
import com.bmf.bmfstown.town.ForeignVisitsData;
import com.bmf.bmfstown.town.ForeignWorld;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.animal.horse.Horse;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityMountEvent;
import net.neoforged.neoforge.event.entity.EntityTravelToDimensionEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

import java.util.UUID;

/** One physical horse per visiting caravan, cash on delivery. No payment or catch-up while unloaded. */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class HorseDelivery {
    private static final String KEY = "BmfHorseOrder";
    private HorseDelivery() {}

    private static boolean seller(ServerLevel level, Town town, CaravanCargo.Lot lot) {
        if (lot == null || lot.horseSold || !lot.host.equals(town.id())
                || !(level.getEntity(lot.merchant) instanceof Resident merchant)
                || ForeignVisits.host(merchant) != town || !lot.visit.equals(merchant.getIdentity().foreignVisitId())
                || !merchant.isAlive() || merchant.isSleeping() || merchant.isPassenger()
                || merchant.isUnderThreat() || merchant.isOnFire()) return false;
        UUID faction = ForeignVisits.factionId(merchant);
        var data = ForeignVisitsData.get(level);
        // The normal diplomatic starting point is zero, not +1. eligible also checks prior
        // discovery, actual visibility, survival and the hostile boundary.
        return faction != null && ForeignWorld.eligible(data, town, faction)
                && ForeignWorld.relation(data, faction, town.id()) >= 0
                && ForeignWorld.products(data, faction).contains("minecraft:horse");
    }

    public static UUID available(ServerLevel level, Town town) {
        var cargo = CaravanCargo.get(level);
        for (var lot : cargo.lots.values()) {
            if (!lot.host.equals(town.id())) continue;
            // An unloaded delivery cannot tick its own timeout. Persist the same deadline on
            // the lot. Returning orphan horses are dismissed by the existing UUID check.
            if (lot.horseOrder != null) {
                if (lot.horseUntil == 0) {
                    var old = level.getEntity(lot.horseOrder);
                    long due = inTransit(old) ? old.getPersistentData().getCompound(KEY).getLong("Until") : 0;
                    lot.horseUntil = due > 0 ? due : level.getGameTime() + 1800L; // pre-upgrade order
                    cargo.setDirty();
                } else if (level.getGameTime() > lot.horseUntil) {
                    lot.horseOrder = null;
                    lot.horseUntil = 0;
                    cargo.setDirty();
                }
            }
            if (lot.horseOrder == null && seller(level, town, lot)) return lot.visit;
        }
        return null;
    }

    public static boolean inTransit(Entity entity) {
        return entity instanceof Horse && entity.getPersistentData().contains(KEY);
    }

    @SubscribeEvent public static void use(PlayerInteractEvent.EntityInteract event) {
        if (inTransit(event.getTarget())) {
            event.setCancellationResult(InteractionResult.CONSUME);
            event.setCanceled(true);
        }
    }
    @SubscribeEvent public static void usePart(PlayerInteractEvent.EntityInteractSpecific event) {
        if (inTransit(event.getTarget())) {
            event.setCancellationResult(InteractionResult.CONSUME);
            event.setCanceled(true);
        }
    }
    @SubscribeEvent public static void ride(EntityMountEvent event) {
        if (event.isMounting() && (inTransit(event.getEntityMounting()) || inTransit(event.getEntityBeingMounted())))
            event.setCanceled(true);
    }
    @SubscribeEvent public static void portal(EntityTravelToDimensionEvent event) {
        if (inTransit(event.getEntity())) event.setCanceled(true);
    }

    private static boolean buyer(ServerPlayer player, ServerLevel level, Town town, BlockPos rack) {
        return player != null && !player.hasDisconnected() && player.level() == level && player.isAlive()
                && !player.isSpectator() && (town.isMember(player.getUUID()) || player.getUUID().equals(town.ownerId()))
                && rack.closerToCenterThan(player.position(), 12) && level.hasChunkAt(rack)
                && level.getBlockState(rack).is(ModBlocks.TACK_RACK.get());
    }

    @Occurrence(value = "stable.order", topic = "stable")
    public static String order(ServerPlayer customer, Town town, TownZone zone, BlockPos rack, UUID visit, int price) {
        ServerLevel level = customer.serverLevel();
        var cargo = CaravanCargo.get(level);
        var lot = cargo.lots.get(visit);
        if (!buyer(customer, level, town, rack) || !zone.contains(rack)
                || !town.zones(TownWandMode.STABLE).contains(zone)
                || !seller(level, town, lot) || lot.horseOrder != null || price != Config.STABLE_HORSE_IRON.get()) return "changed";
        if (!new TradeInventory(customer.getInventory()).pay(Items.IRON_INGOT, price)) return "payment";
        Resident merchant = (Resident)level.getEntity(lot.merchant);
        if (!rack.closerToCenterThan(merchant.position(), 64)) return "route";
        Horse horse = EntityType.HORSE.create(level);
        if (horse == null) return "route";
        BlockPos origin = landing(horse, level, merchant.blockPosition(), town, zone, false);
        if (origin == null) return "route";
        horse.moveTo(origin.getBottomCenter());
        // The validated landing has a sturdy floor. GroundPathNavigation otherwise refuses
        // to search for a prospective entity that has not yet taken its first physics tick.
        horse.setOnGround(true);
        BlockPos destination = landing(horse, level, rack, town, zone, true);
        if (destination == null) return "route";
        var route = merchant.getNavigation().createPath(destination, 0, 68);
        if (route == null || !route.canReach()) return "route";
        horse.finalizeSpawn(level, level.getCurrentDifficultyAt(origin), MobSpawnType.MOB_SUMMONED, null);
        horse.setAge(0);
        horse.setTamed(true);
        horse.setPersistenceRequired();
        CompoundTag tag = new CompoundTag();
        tag.putUUID("Visit", visit);
        tag.putUUID("Buyer", customer.getUUID());
        tag.putUUID("Zone", zone.id());
        tag.putLong("Rack", rack.asLong());
        tag.putLong("Destination", destination.asLong());
        tag.putInt("Iron", price);
        tag.putLong("Until", level.getGameTime() + 1800);
        horse.getPersistentData().put(KEY, tag);
        lot.horseOrder = horse.getUUID();
        lot.horseUntil = tag.getLong("Until");
        if (!level.addFreshEntity(horse)) {
            lot.horseOrder = null;
            lot.horseUntil = 0;
            return "route";
        }
        cargo.setDirty();
        horse.setLeashedTo(merchant, true);
        merchant.getNavigation().moveTo(route, Speeds.normal());
        return "ordered";
    }

    static BlockPos landing(Horse horse, ServerLevel level, BlockPos center, Town host, TownZone zone,
                                    boolean destination) {
        var choices = new java.util.ArrayList<BlockPos>();
        for (BlockPos p : BlockPos.withinManhattan(center, 3, 2, 3)) {
            if (!host.containsEntity(p) || zone.contains(p) != destination
                    || !level.hasChunksAt(p.offset(-1, 0, -1), p.offset(1, 0, 1))
                    || NavOps.hazardousColumn(level, p) || !level.getFluidState(p).isEmpty()
                    || !level.getBlockState(p.below()).isFaceSturdy(level, p.below(), Direction.UP)) continue;
            var box = horse.getDimensions(horse.getPose()).makeBoundingBox(p.getBottomCenter());
            if (!level.noCollision(horse, box) || !level.getEntities(horse, box).isEmpty()) continue;
            if (!destination) return p.immutable();
            choices.add(p.immutable());
        }
        // Prefer a point inside, not the nearest tile next to the door. A person may fit
        // through a one-block gap where a horse cannot follow. Bound the search per click.
        var middle = zone.min().getCenter().lerp(zone.max().getCenter(), .5);
        choices.sort(java.util.Comparator.comparingDouble(p -> p.distToCenterSqr(middle)));
        for (int n = 0; n < Math.min(8, choices.size()); n++) {
            var p = choices.get(n);
            var path = horse.getNavigation().createPath(p, 0, 68);
            if (path != null && path.canReach()) return p;
        }
        return null;
    }

    @SubscribeEvent public static void lead(EntityTickEvent.Pre event) {
        if (!(event.getEntity() instanceof Horse horse) || !inTransit(horse)
                || !(horse.level() instanceof ServerLevel level)) return;
        var tag = horse.getPersistentData().getCompound(KEY);
        if (!tag.hasUUID("Visit") || !tag.hasUUID("Buyer") || !tag.hasUUID("Zone")) {
            if (StableHerd.get(level).entry(horse) == null) dismiss(horse);
            else horse.getPersistentData().remove(KEY);
            return;
        }
        var cargo = CaravanCargo.get(level);
        var lot = cargo.lots.get(tag.getUUID("Visit"));
        if (lot == null || !horse.getUUID().equals(lot.horseOrder)) {
            if (StableHerd.get(level).entry(horse) == null) dismiss(horse);
            else horse.getPersistentData().remove(KEY);
            return;
        }
        UUID buyerId = tag.getUUID("Buyer");
        var customer = level.getServer().getPlayerList().getPlayer(buyerId);
        Town host = com.bmf.bmfstown.town.TownSaveData.get(level).findTown(lot.host);
        var merchant = level.getEntity(lot.merchant) instanceof Resident r ? r : null;
        BlockPos rack = BlockPos.of(tag.getLong("Rack"));
        BlockPos goal = BlockPos.of(tag.getLong("Destination"));
        TownZone zone = host == null ? null : host.zones(TownWandMode.STABLE).stream()
                .filter(z -> z.id().equals(tag.getUUID("Zone")) && z.contains(rack) && z.contains(goal))
                .findFirst().orElse(null);
        boolean valid = horse.isAlive() && merchant != null && zone != null && seller(level, host, lot)
                && level.getGameTime() <= tag.getLong("Until") && buyer(customer, level, host, rack)
                && merchant.distanceToSqr(horse) < 81 && !horse.isVehicle() && !horse.isPassenger();
        if (valid && horse.getLeashHolder() == null && horse.tickCount < 10) horse.setLeashedTo(merchant, true);
        if (valid && horse.getLeashHolder() == merchant) {
            if (zone.contains(horse.blockPosition()) && zone.contains(merchant.blockPosition())) {
                int price = tag.getInt("Iron");
                if (price == Config.STABLE_HORSE_IRON.get() && deliver(customer, host, zone, lot, merchant, horse, price)) return;
            } else {
                if (horse.tickCount % 10 == 0) {
                    if (merchant.distanceToSqr(horse) > 25) merchant.getNavigation().stop();
                    else merchant.getNavigation().moveTo(goal.getX()+.5, goal.getY(), goal.getZ()+.5, 0, Speeds.normal());
                    StableLeadGoal.guide(horse, merchant, zone, goal);
                }
                return;
            }
        }
        lot.horseOrder = null;
        lot.horseUntil = 0;
        cargo.setDirty();
        if (customer != null) customer.displayClientMessage(Component.translatable("stable.bmfstown.cancelled"), false);
        dismiss(horse);
    }

    @Occurrence(value = "stable.deliver", topic = "stable", resumes = "stable.order")
    static boolean deliver(ServerPlayer player, Town town, TownZone zone, CaravanCargo.Lot lot,
                           Resident merchant, Horse horse, int price) {
        if (lot.horseSold || !horse.getUUID().equals(lot.horseOrder) || player.containerMenu != player.inventoryMenu
                || price <= 0 || !zone.contains(merchant.blockPosition())) return false;
        var plan = new TradeInventory(player.getInventory());
        if (!plan.pay(Items.IRON_INGOT, price)) return false;
        var level = player.serverLevel();
        if (!StableHerd.get(level).register(horse, town, zone, merchant)) return false;
        lot.horseOrder = null;
        lot.horseUntil = 0;
        lot.horseSold = true;
        CaravanCargo.get(level).setDirty();
        horse.getPersistentData().remove(KEY);
        plan.apply();
        horse.dropLeash(true, false);
        merchant.getNavigation().stop();
        player.inventoryMenu.broadcastChanges();
        player.displayClientMessage(Component.translatable("stable.bmfstown.delivered", price), false);
        return true;
    }

    private static void dismiss(Horse horse) {
        horse.dropLeash(true, false);
        horse.discard();
    }
}
