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
            if (lot.horseOrder == null && seller(level, town, lot)) return lot.visit;
        }
        return null;
    }

    /** Pin only the real delivery merchant, not the rest of the visiting party. */
    public static boolean delivering(ServerLevel level, UUID visit, UUID merchant) {
        var lot = CaravanCargo.get(level).lots.get(visit);
        return lot != null && lot.horseOrder != null && lot.merchant.equals(merchant);
    }

    /** Do not let the merchant walk off alone if the other side of a chunk boundary stops ticking. */
    public static void waitForHorse(ServerLevel level, UUID visit, Resident merchant) {
        var lot = CaravanCargo.get(level).lots.get(visit);
        if (lot != null && lot.horseOrder != null && !(level.getEntity(lot.horseOrder) instanceof Horse))
            merchant.getNavigation().stop();
    }

    public static UUID activeOrder(ServerPlayer p, Town town) {
        for (var lot : CaravanCargo.get(p.serverLevel()).lots.values())
            if (lot.host.equals(town.id()) && p.getUUID().equals(lot.horseBuyer) && lot.horseOrder != null)
                return lot.horseOrder;
        return null;
    }

    public static String withdraw(ServerPlayer p, Town town, UUID horse) {
        var level = p.serverLevel();
        for (var lot : CaravanCargo.get(level).lots.values())
            if (lot.host.equals(town.id()) && p.getUUID().equals(lot.horseBuyer) && horse.equals(lot.horseOrder)) {
                cancel(level, lot, "withdrawn");
                return "withdrawn";
            }
        return "changed";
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
        if (event.isMounting() && ((event.getEntityBeingMounted() instanceof Horse h && h.isBaby()
                && h.level() instanceof ServerLevel level && StableHerd.get(level).entry(h) != null) || inTransit(event.getEntityMounting()) || inTransit(event.getEntityBeingMounted())))
            event.setCanceled(true);
    }
    @SubscribeEvent public static void portal(EntityTravelToDimensionEvent event) {
        if (inTransit(event.getEntity())) event.setCanceled(true);
    }

    private static boolean buyer(ServerPlayer player, Town town) {
        return player != null && !player.hasDisconnected() && player.isAlive() && !player.isSpectator()
                && town.canManage(player);
    }

    @Occurrence(value = "stable.order", topic = "stable")
    public static String order(ServerPlayer customer, Town town, TownZone zone, BlockPos rack, UUID visit, int price) {
        ServerLevel level = customer.serverLevel();
        var cargo = CaravanCargo.get(level);
        var lot = cargo.lots.get(visit);
        if (!buyer(customer, town) || !rack.closerToCenterThan(customer.position(), 6) || !level.hasChunkAt(rack)
                || !level.getBlockState(rack).is(ModBlocks.TACK_RACK.get()) || !zone.contains(rack)
                || !town.zones(TownWandMode.STABLE).contains(zone)
                || !seller(level, town, lot) || lot.horseOrder != null || price != Config.STABLE_HORSE_IRON.get()) return "changed";
        if (!new TradeInventory(customer.getInventory()).pay(Items.IRON_INGOT, price)) return "payment";
        Resident merchant = (Resident)level.getEntity(lot.merchant);
        Horse horse = EntityType.HORSE.create(level);
        if (horse == null) return "route";
        BlockPos origin = landing(horse, level, merchant.blockPosition(), town, zone, false);
        if (origin == null) return "route";
        horse.moveTo(origin.getBottomCenter());
        // The validated landing has a sturdy floor. GroundPathNavigation otherwise refuses
        // to search for a prospective entity that has not yet taken its first physics tick.
        horse.setOnGround(true);
        BlockPos destination = landing(horse, level, rack, town, zone, true);
        if (destination == null) {
            // A bounded immediate search is not proof of failure, especially with a long detour.
            var pads = landingPads(horse,level,rack,town,zone,true);
            if (pads.isEmpty()) return "route";
            destination = pads.getFirst();
        }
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
        horse.getPersistentData().put(KEY, tag);
        lot.horseOrder = horse.getUUID();
        lot.horseBuyer = customer.getUUID();
        lot.reuniteHorse = false;
        if (!level.addFreshEntity(horse)) {
            lot.horseOrder = null;
            lot.horseBuyer = null;
            return "route";
        }
        cargo.setDirty();
        horse.setLeashedTo(merchant, true);
        return "ordered";
    }

    static BlockPos landing(Horse horse, ServerLevel level, BlockPos center, Town host, TownZone zone,
                                    boolean destination) {
        var pads = landingPads(horse,level,center,host,zone,destination);
        if (pads.isEmpty() || !destination) return pads.isEmpty() ? null : pads.getFirst();
        // Cost limited to one native search, not the first N candidates. Wide horses
        // cannot use a player's one-block doorway; test the path using their actual body.
        var path = DeliveryWalk.exact(level,horse,new java.util.LinkedHashSet<>(pads));
        return path == null ? null : path.getTarget();
    }

    private static java.util.List<BlockPos> landingPads(Horse horse, ServerLevel level, BlockPos center, Town host,
                                                       TownZone zone, boolean destination) {
        var choices = new java.util.ArrayList<BlockPos>();
        for (BlockPos p : BlockPos.withinManhattan(center, 3, 2, 3)) {
            if (!host.containsEntity(p) || zone.contains(p) != destination
                    || !level.hasChunksAt(p.offset(-1, 0, -1), p.offset(1, 0, 1))
                    || NavOps.hazardousColumn(level, p) || !level.getFluidState(p).isEmpty()
                    || !level.getBlockState(p.below()).isFaceSturdy(level, p.below(), Direction.UP)) continue;
            var box = horse.getDimensions(horse.getPose()).makeBoundingBox(p.getBottomCenter());
            if (!level.noCollision(horse, box) || !level.getEntities(horse, box).isEmpty()) continue;
            choices.add(p.immutable());
        }
        if (destination) {
            var middle = zone.min().getCenter().lerp(zone.max().getCenter(), .5);
            choices.sort(java.util.Comparator.comparingDouble(p -> p.distToCenterSqr(middle)));
        }
        return choices;
    }

    private static void cancel(ServerLevel level, CaravanCargo.Lot lot, String reason) {
        if (lot.horseOrder == null) return;
        var id = lot.horseOrder;
        UUID buyerId = lot.horseBuyer;
        lot.horseOrder = null;
        lot.horseBuyer = null;
        CaravanCargo.get(level).setDirty();
        for (var dimension : level.getServer().getAllLevels()) {
            if (dimension.getEntity(id) instanceof Horse horse && inTransit(horse)) {
                if (StableHerd.get(dimension).entry(horse) == null) dismiss(horse);
                else horse.getPersistentData().remove(KEY);
            }
        }
        if (buyerId != null) {
            com.bmf.bmfstown.notice.NoticeSources.tradeResult(level, buyerId, lot.host,
                    "stable.bmfstown." + reason);
        }
    }

    @SubscribeEvent public static void logout(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        for (var lot : CaravanCargo.get(player.serverLevel()).lots.values())
            if (player.getUUID().equals(lot.horseBuyer)) {
                player.getPersistentData().putBoolean("BmfCancelledHorseOnLogout",true);
                cancel(player.serverLevel(), lot, "offline");
            }
    }

    @SubscribeEvent public static void login(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer p && p.getPersistentData().getBoolean("BmfCancelledHorseOnLogout")) {
            p.getPersistentData().remove("BmfCancelledHorseOnLogout");
        }
    }

    @SubscribeEvent public static void removed(net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent event) {
        // A chunk save or dimension unload is not death. Never release another order's reservation.
        var e = event.getEntity();
        if (!(event.getLevel() instanceof ServerLevel level) || e.getRemovalReason() == null
                || !(e instanceof Resident r && r.getIdentity().isForeignVisitor() || inTransit(e))) return;
        if (e.getRemovalReason() == Entity.RemovalReason.UNLOADED_TO_CHUNK || e.getRemovalReason() == Entity.RemovalReason.UNLOADED_WITH_PLAYER) {
            for (var lot : CaravanCargo.get(level).lots.values())
                if (lot.horseOrder != null && (e.getUUID().equals(lot.horseOrder) || e.getUUID().equals(lot.merchant))) {
                    lot.reuniteHorse = true;
                    CaravanCargo.get(level).setDirty();
                }
            return;
        }
        if (!e.getRemovalReason().shouldDestroy()) return;
        for (var lot : CaravanCargo.get(level).lots.values())
            if (lot.horseOrder != null && (e.getUUID().equals(lot.horseOrder) || e.getUUID().equals(lot.merchant)))
                cancel(level, lot, "lost");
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
        if (lot.horseBuyer == null) { lot.horseBuyer = buyerId; cargo.setDirty(); } // migrate loaded legacy orders
        if (!buyerId.equals(lot.horseBuyer) || zone == null) { cancel(level, lot, "destination_changed"); return; }
        if (!buyer(customer, host)) { cancel(level, lot, customer == null ? "offline" : "buyer_changed"); return; }
        if (!horse.isAlive() || horse.isVehicle() || horse.isPassenger()) { cancel(level, lot, "lost"); return; }
        if (!level.hasChunkAt(rack) || merchant == null) { horse.getNavigation().stop(); return; } // streaming pause; no force load
        if (!level.getBlockState(rack).is(ModBlocks.TACK_RACK.get())) { cancel(level, lot, "destination_changed"); return; }
        if (!seller(level, host, lot)) { cancel(level, lot, "seller_changed"); return; }
        var holder = horse.getLeashHolder();
        if (holder != merchant) {
            if (holder == null && merchant.distanceToSqr(horse) <= 49) horse.setLeashedTo(merchant, true);
            else if (holder == null && lot.reuniteHorse) {
                if (horse.tickCount % 10 == 0)
                    deliveryProgress(customer,tag,DeliveryWalk.walk(level,merchant,merchant,horse.blockPosition(),null));
                return;
            } else { cancel(level, lot, "lead_lost"); return; }
        }
        if (lot.reuniteHorse) { lot.reuniteHorse = false; cargo.setDirty(); }
        if (zone.contains(horse.blockPosition()) && zone.contains(merchant.blockPosition())) {
            int price = tag.getInt("Iron");
            if (price <= 0 || price != Config.STABLE_HORSE_IRON.get()) { cancel(level, lot, "changed"); return; }
            if (!new TradeInventory(customer.getInventory()).pay(Items.IRON_INGOT, price)) { cancel(level, lot, "funds"); return; }
            if (!deliver(customer, host, zone, lot, merchant, horse, price)) cancel(level, lot, "destination_changed");
            return;
        }
        if (horse.tickCount % 10 != 0) return;
        if (merchant.distanceToSqr(horse) > 25) merchant.getNavigation().stop();
        else if (!zone.contains(merchant.blockPosition()) || merchant.blockPosition().distSqr(goal) > 1) {
            if (!zone.contains(horse.blockPosition())) {
                var walk = DeliveryWalk.walk(level,merchant,horse,goal,zone);
                deliveryProgress(customer,tag,walk);
            } else if (!zone.contains(merchant.blockPosition())) {
                deliveryProgress(customer,tag,DeliveryWalk.walk(level,merchant,merchant,horse.blockPosition(),zone));
            }
        }
        StableLeadGoal.guide(horse, merchant, zone, goal);
    }

    private static void deliveryProgress(ServerPlayer customer, CompoundTag tag, DeliveryWalk.Result result) {
        if (result == DeliveryWalk.Result.BLOCKED && !tag.getBoolean("Obstruction")) {
            tag.putBoolean("Obstruction",true);
            com.bmf.bmfstown.notice.NoticeSources.tradeResult((ServerLevel) customer.level(),
                    customer.getUUID(), null, "stable.bmfstown.obstructed");
        } else if (result == DeliveryWalk.Result.MOVING) tag.remove("Obstruction");
    }

    @Occurrence(value = "stable.deliver", topic = "stable", resumes = "stable.order")
    static boolean deliver(ServerPlayer player, Town town, TownZone zone, CaravanCargo.Lot lot,
                           Resident merchant, Horse horse, int price) {
        if (lot.horseSold || !horse.getUUID().equals(lot.horseOrder) || lot.horseBuyer != null && !lot.horseBuyer.equals(player.getUUID())
                || price <= 0 || !zone.contains(merchant.blockPosition())) return false;
        var plan = new TradeInventory(player.getInventory());
        if (!plan.pay(Items.IRON_INGOT, price)) return false;
        var level = (ServerLevel)horse.level();
        if (!StableHerd.get(level).register(horse, town, zone, merchant)) return false;
        lot.horseOrder = null;
        lot.horseBuyer = null;
        lot.horseSold = true;
        CaravanCargo.get(level).setDirty();
        horse.getPersistentData().remove(KEY);
        plan.apply();
        // A horse is a delivered animal, not a virtual economic good. Record only the successful
        // cash-on-delivery settlement, never an order, reservation, or failed registration.
        UUID source = lot.faction != null ? lot.faction : ForeignVisits.factionId(merchant);
        com.bmf.bmfstown.town.ForeignLocalChronicle.trade(level, town, lot.visit, source,
                "horse:" + horse.getUUID(), "horse",
                new com.bmf.bmfstown.chronicle.CaravanReceipt(player.getGameProfile().getName(),
                        java.util.List.of(com.bmf.bmfstown.chronicle.CaravanReceipt.line(
                                Items.IRON_INGOT.getDefaultInstance(), price)), java.util.List.of(),
                        horse.getType().getDescriptionId(), town.name()));
        horse.dropLeash(true, false);
        merchant.getNavigation().stop();
        player.inventoryMenu.broadcastChanges();
        if (player.containerMenu != player.inventoryMenu) player.containerMenu.broadcastFullState();
        com.bmf.bmfstown.notice.NoticeSources.tradeResult((ServerLevel) player.level(),
                player.getUUID(), town.id(), "stable.bmfstown.delivered", price);
        return true;
    }

    private static void dismiss(Horse horse) {
        horse.dropLeash(true, false);
        horse.discard();
    }
}
