package com.bmf.bmfstown.preference.food;

import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.SeatEntity;
import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.town.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.AABB;
import java.util.*;

/** Transient booking and table service. A booking never owns an item. Once collected,
 * a meal is an ordinary inventory item and survives unloading without another debit. */
public final class DiningMeal {
    private enum Phase {
        IDLE,
        BOX,
        CHAIR,
        EATING
    }

    private Phase phase = Phase.IDLE;
    private UUID zone, town;
    private BlockPos box, chair;
    private ItemStack dish = ItemStack.EMPTY;
    private int slot = -1;
    private long retry, deadline, searchOffset, started;
    private long waitForFooting = Long.MIN_VALUE;
    private SeatEntity mounted;
    private UUID finishedPeer;
    private long peerDay;
    private int peerEntity;

    private final VesselReturns vessels = new VesselReturns();
    private record Remainder(UUID town, UUID zone, BlockPos box, int slot, ItemStack hand) {}
    private Remainder remainder;

    public void deposited(Resident r, int slot, ItemStack hand) {
        var ready = remainder;
        remainder = null;
        if (ready != null && ready.slot == slot && ready.hand == hand)
            vessels.track(r, ready.town, ready.zone, ready.box, slot, r.getInventory().getItem(slot));
    }

    public void inventoryChanged(Resident r) { vessels.inventoryChanged(r); }

    public void saveReturns(Resident r, net.minecraft.nbt.CompoundTag n) { vessels.save(r,n); }
    public void loadReturns(Resident r, net.minecraft.nbt.CompoundTag n) { vessels.load(r,n); }

    public boolean engaged() {
        return active() || vessels.walking();
    }

    private record Claim(UUID holder, long expires, BlockPos box, ItemStack dish) {}

    private static final Map<ServerLevel, Map<BlockPos, Claim>> reservations = new WeakHashMap<>();

    private static Map<BlockPos, Claim> claims(ServerLevel l) {
        return reservations.computeIfAbsent(l, k -> new HashMap<>());
    }

    private static BlockPos counterKey(ServerLevel l, BlockPos p) {
        if (!l.hasChunkAt(p)) return p;
        var state = l.getBlockState(p);
        if (state.getBlock() instanceof ChestBlock
                && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            var partner = p.relative(ChestBlock.getConnectedDirection(state));
            if (partner.compareTo(p) < 0) return partner;
        }
        return p;
    }

    /** Reservations are not inventory. Count only living diners still on their way to pick up this actual dish. */
    public static int reservedAt(ServerLevel l, BlockPos at, ItemStack stack) {
        if (stack.isEmpty()) return 0;
        var key = counterKey(l, at);
        long now = l.getGameTime();
        int count = 0;
        for (var entry : claims(l).entrySet()) {
            var c = entry.getValue();
            if (c.expires < now
                    || c.dish.isEmpty()
                    || !ItemStack.isSameItemSameComponents(c.dish, stack)) continue;
            if (!key.equals(counterKey(l, c.box))
                    || !(l.getEntity(c.holder) instanceof Resident r)
                    || !r.isAlive()) continue;
            var m = r.diningMeal();
            if (m.phase == Phase.BOX && entry.getKey().equals(m.chair)) count++;
        }
        return count;
    }

    public boolean active() {
        return phase != Phase.IDLE;
    }

    public boolean seated() {
        return phase == Phase.EATING;
    }

    public void reset(Resident r) {
        if (!active()) return;
        if (r.level() instanceof ServerLevel l && chair != null) {
            var m = claims(l);
            var c = m.get(chair);
            if (c != null && c.holder.equals(r.getUUID())) m.remove(chair);
        }
        if (mounted != null && r.getVehicle() == mounted) mounted.evict();
        if (!seated()) r.getNavigation().stop();
        mounted = null;
        phase = Phase.IDLE;
        chair = null;
        box = null;
        slot = -1;
        finishedPeer = null;
        dish = ItemStack.EMPTY;
        retry = r.level().getGameTime() + 80;
    }

    public boolean returnVessel(Resident r, boolean eligible) {
        return !active() && vessels.tick(r, eligible);
    }

    public static boolean serving(ServerLevel l, Town t, BlockPos pos) {
        if (t == null || !l.hasChunkAt(pos)) return false;
        if (KitchenLedger.isServing(l, t, pos)) return true;
        var state = l.getBlockState(pos);
        return state.getBlock() instanceof ChestBlock
                && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE
                && KitchenLedger.isServing(
                        l, t, pos.relative(ChestBlock.getConnectedDirection(state)));
    }

    private static Container chest(ServerLevel l, BlockPos b) {
        if (!l.hasChunkAt(b)) return null;
        var state = l.getBlockState(b);
        if (state.getBlock() instanceof ChestBlock
                && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE
                && !l.hasChunkAt(b.relative(ChestBlock.getConnectedDirection(state)))) return null;
        return l.getBlockEntity(b) instanceof Container
                ? HopperBlockEntity.getContainerAt(l, b)
                : null;
    }

    private static int liked(Resident r, Container c, ItemStack wanted) {
        if (c == null) return -1;
        for (int i = 0; i < c.getContainerSize(); i++) {
            var a = c.getItem(i);
            if (!a.isEmpty()
                    && (wanted.isEmpty() || ItemStack.isSameItemSameComponents(a, wanted))
                    && FoodPreferenceIndex.likes(r, a)
                    && MealStock.rank(r, a, false) < 6000) return i;
        }
        return -1;
    }

    private static boolean walk(Resident r, BlockPos b, double reach) {
        if (b.closerToCenterThan(r.position(), reach)) return true;
        var path = r.getNavigation().createPath(b, 1);
        return path != null
                && path.canReach()
                && r.getNavigation().moveTo(path, com.bmf.bmfstown.config.Speeds.normal());
    }

    private boolean select(Resident r, ServerLevel l, Town t) {
        long now = l.getGameTime();
        if (now < retry) return false;
        retry = now + 80 + (r.getId() & 31);
        var claims = claims(l);
        // Unloading/replacing an entity does not transfer its transient booking to a new instance.
        claims.entrySet()
                .removeIf(
                        entry -> {
                            var c = entry.getValue();
                            return c.expires < now
                                    || !(l.getEntity(c.holder) instanceof Resident rr)
                                    || !rr.isAlive()
                                    || !entry.getKey().equals(rr.diningMeal().chair);
                        });
        var zones = new ArrayList<>(t.zones(TownWandMode.DINING));
        zones.sort(Comparator.comparingDouble(z -> z.min().distSqr(r.blockPosition())));
        for (var z : zones)
            for (var b : KitchenLedger.outputs(l, t, z)) {
                if (!z.contains(b)) continue;
                var c = chest(l, b);
                int index = -1;
                if (c != null)
                    for (int i = 0; i < c.getContainerSize(); i++) {
                        var stack = c.getItem(i);
                        if (stack.isEmpty()
                                || !FoodPreferenceIndex.likes(r, stack)
                                || MealStock.rank(r, stack, false) >= 6000) continue;
                        int booked = reservedAt(l, b, stack);
                        int available = 0;
                        for (int j = 0; j < c.getContainerSize(); j++)
                            if (ItemStack.isSameItemSameComponents(c.getItem(j), stack))
                                available += c.getItem(j).getCount();
                        if (available > booked) {
                            index = i;
                            break;
                        }
                    }
                if (index < 0) continue;
                long dx = (long) z.max().getX() - z.min().getX() + 1,
                        dz = (long) z.max().getZ() - z.min().getZ() + 1;
                long plane = dx * dz, volume = plane * ((long) z.max().getY() - z.min().getY() + 1);
                if (volume <= 0) continue;
                var seats = new LinkedHashSet<BlockPos>();
                // Large regions often begin far below or away from the serving counter: check its
                // immediate surroundings first.
                // Keep the same total budget and advance the remaining strip fairly across the
                // entire zone.
                int nearby = volume > 512 ? 147 : 0;
                for (int i = 0; i < nearby; i++)
                    consider(
                            l, r, z, b.offset(i % 7 - 3, i / 49 - 1, i / 7 % 7 - 3), claims, seats);
                for (long i = 0; i < Math.min(volume, 512 - nearby); i++) {
                    long j = Math.floorMod(searchOffset + i, volume);
                    consider(
                            l,
                            r,
                            z,
                            z.min()
                                    .offset(
                                            (int) (j % dx),
                                            (int) (j / plane),
                                            (int) ((j / dx) % dz)),
                            claims,
                            seats);
                }
                if (seats.isEmpty()) continue;
                // Ground navigation cannot certify any path on the first gravity tick or just above
                // the ground.
                // If there really is suitable food and seating, wait briefly for actual footing;
                // never pin an airborne resident.
                if (!r.onGround()
                        && !r.isInWater()
                        && !r.isInLava()
                        && r.getDeltaMovement().y <= 0
                        && l.getBlockCollisions(r, r.getBoundingBox().move(0, -1, 0))
                                .iterator()
                                .hasNext()
                        && (waitForFooting == Long.MIN_VALUE || now > waitForFooting + 80)) {
                    waitForFooting = now + 6;
                    retry = now;
                    return true;
                }
                // One reachability query for the available seats, not a path search per tile.
                var reach = r.getNavigation().createPath(seats, 1);
                BlockPos best = reach != null && reach.canReach() ? reach.getTarget() : null;
                if (best == null || !seats.contains(best) || !walk(r, b, 2.4)) continue;
                phase = Phase.BOX;
                chair = best;
                box = b;
                zone = z.id();
                town = t.id();
                dish = c.getItem(index).copyWithCount(1);
                deadline = now + 1200;
                claims.put(chair, new Claim(r.getUUID(), deadline, box, dish));
                return true;
            }
        searchOffset += 365;
        return false;
    }

    private static void consider(
            ServerLevel l,
            Resident r,
            TownZone z,
            BlockPos pos,
            Map<BlockPos, Claim> claims,
            Set<BlockPos> seats) {
        if (z.contains(pos)
                && !claims.containsKey(pos)
                && l.hasChunkAt(pos)
                && SeatEntity.usableFurniture(r, pos)
                && l.getEntitiesOfClass(SeatEntity.class, new AABB(pos)).isEmpty()) seats.add(pos);
    }

    public boolean handle(Resident r, boolean eligible) {
        if (!(r.level() instanceof ServerLevel l)) return false;
        long now = l.getGameTime();
        if (!active() && (!eligible || now < retry || r.getStatus().hungerMissing() <= 0))
            return false;
        var t = r.boundTown();
        if (!eligible
                || t == null
                || r.getStatus().hungerMissing() <= 0
                || r.isUnderThreat()
                || r.isSleeping()
                || (r.isPassenger() && r.getVehicle() != mounted)) {
            reset(r);
            return false;
        }
        if (!active()) {
            if (!r.onGround() && now < waitForFooting) return true;
            if (r.onGround()) waitForFooting = Long.MIN_VALUE;
            return select(r, l, t);
        }
        if (!town.equals(t.id()) || now > deadline || !l.hasChunkAt(chair) || !l.hasChunkAt(box)) {
            reset(r);
            return false;
        }
        if (seated()) {
            if (r.getVehicle() != mounted || !SeatEntity.usableFurniture(r, chair)) {
                reset(r);
                return false;
            }
            mounted.ping();
            return false;
        }
        if (phase == Phase.CHAIR) {
            // Carrying the already collected portion to the seat keeps the collection icon, not a new pickup.
            com.bmf.bmfstown.leisure.LeisureIcon.COLLECT.signal(r);
        }
        if (now % 5 != 0) return true;
        var z =
                t.zones(TownWandMode.DINING).stream()
                        .filter(v -> v.id().equals(zone))
                        .findFirst()
                        .orElse(null);
        if (z == null || !z.contains(chair) || !KitchenLedger.outputs(l, t, z).contains(box)) {
            reset(r);
            return false;
        }
        BlockPos target = phase == Phase.BOX ? box : chair;
        if (!target.closerToCenterThan(r.position(), phase == Phase.BOX ? 2.4 : 1.8)) {
            if (r.getNavigation().isDone() && !walk(r, target, phase == Phase.BOX ? 2.4 : 1.8)) {
                reset(r);
                return false;
            }
            return true;
        }

        if (phase == Phase.BOX) {
            if (!SeatEntity.usableFurniture(r, chair)
                    || !l.getEntitiesOfClass(SeatEntity.class, new AABB(chair)).isEmpty()) {
                reset(r);
                return false;
            }
            var hit =
                    l.clip(
                            new net.minecraft.world.level.ClipContext(
                                    r.getEyePosition(),
                                    box.getCenter(),
                                    net.minecraft.world.level.ClipContext.Block.COLLIDER,
                                    net.minecraft.world.level.ClipContext.Fluid.NONE,
                                    r));
            if (hit.getType() != net.minecraft.world.phys.HitResult.Type.MISS
                    && !box.equals(hit.getBlockPos())) {
                reset(r);
                return false;
            }
            if (!chair.closerToCenterThan(r.position(), 1.8)) {
                var toSeat = r.getNavigation().createPath(chair, 1);
                if (toSeat == null || !toSeat.canReach()) {
                    reset(r);
                    return false;
                }
            }
            var c = chest(l, box);
            int i = liked(r, c, dish);
            var inv = r.getInventory();
            slot = -1;
            for (int j = 0; j < inv.getContainerSize(); j++)
                if (inv.getItem(j).isEmpty()) {
                    slot = j;
                    break;
                }
            if (i < 0 || slot < 0) {
                reset(r);
                return false;
            }
            var portion = c.removeItem(i, 1);
            if (portion.isEmpty()) {
                reset(r);
                return false;
            }
            inv.setItem(slot, portion);
            c.setChanged();
            // Only a real hand-off from the serving counter counts as collecting the meal.
            com.bmf.bmfstown.leisure.LeisureIcon.COLLECT.signal(r);
            phase = Phase.CHAIR;
            claims(l).put(chair, new Claim(r.getUUID(), deadline, box, ItemStack.EMPTY));
            if (!walk(r, chair, 1.8)) {
                reset(r);
                return false;
            }
            return true;
        }
        if (!SeatEntity.usableFurniture(r, chair)
                || !ItemStack.isSameItemSameComponents(r.getInventory().getItem(slot), dish)) {
            reset(r);
            return false;
        }
        var trace =
                l.clip(
                        new net.minecraft.world.level.ClipContext(
                                r.getEyePosition(),
                                chair.getCenter(),
                                net.minecraft.world.level.ClipContext.Block.COLLIDER,
                                net.minecraft.world.level.ClipContext.Fluid.NONE,
                                r));
        if (trace.getType() != net.minecraft.world.phys.HitResult.Type.MISS
                && !chair.equals(trace.getBlockPos())) {
            reset(r);
            return false;
        }
        mounted = SeatEntity.seat(r, chair);
        if (mounted == null) {
            reset(r);
            return false;
        }
        phase = Phase.EATING;
        started = now;
        r.getNavigation().stop();
        return false;
    }

    public int mealSlot(Resident r) {
        return seated()
                        && slot >= 0
                        && ItemStack.isSameItemSameComponents(r.getInventory().getItem(slot), dish)
                ? slot
                : -1;
    }

    public void duringBite(Resident r) {
        if (!seated()) return;
        if (r.isUnderThreat()
                || r.isSleeping()
                || r.boundTown() == null
                || !r.boundTown().id().equals(town)
                || mounted == null
                || r.getVehicle() != mounted
                || !SeatEntity.usableFurniture(r, chair)) {
            reset(r);
            return;
        }
        mounted.ping();
    }

    @Occurrence(value = "dining.shared_meal", topic = "social")
    public void finished(Resident r, ServerLevel l, ItemStack consumed) {
        var t = r.boundTown();
        if (!seated()
                || r.getVehicle() != mounted
                || r.isUnderThreat()
                || t == null
                || !town.equals(r.getIdentity().townId()) || !t.containsEntity(r.blockPosition())
                || !SeatEntity.usableFurniture(r, chair)
                || !ItemStack.isSameItemSameComponents(consumed, dish)) {
            reset(r);
            return;
        }
        var z =
                t.zones(TownWandMode.DINING).stream()
                        .filter(v -> zone.equals(v.id()) && v.contains(chair))
                        .findFirst()
                        .orElse(null);
        if (z == null) {
            reset(r);
            return;
        }
        KitchenDemand.finished(l, t, z, r, FoodPreferenceIndex.likes(r, consumed));
        var actual = r.getMainHandItem();
        if (!actual.isEmpty()
                && !ItemStack.isSameItemSameComponents(actual, consumed)
                && actual.getFoodProperties(r) == null) {
            remainder = new Remainder(town, zone, box, slot, actual);
        }
        long day = Math.floorDiv(l.getDayTime(), 24000L);
        if (finishedPeer != null) {
            if (day >= peerDay
                    && l.getEntity(finishedPeer) instanceof Resident other
                    && other.isAlive()
                    && other.getId() == peerEntity
                    && other.level() == l && !other.isRemoved() && Resident.isSameTown(r, other)
                    && t.containsEntity(other.blockPosition()))
                Friendships.get(l)
                        .jointActivity(l, r, other, day, Friendships.JointActivity.SHARED_MEAL);
        } else {
            var diners = l.getEntitiesOfClass(Resident.class, r.getBoundingBox().inflate(3, 1, 3));
            diners.removeIf(
                    v -> {
                        var o = v.diningMeal();
                        return !Resident.isSameTown(r, v) || !v.isAlive() || v.isRemoved()
                                || v.level() != l || !t.containsEntity(v.blockPosition())
                                || !o.seated()
                                || v.getVehicle() != o.mounted
                                || !v.isUsingItem()
                                || o.finishedPeer != null
                                || !zone.equals(o.zone)
                                || !town.equals(o.town)
                                || o.started >= l.getGameTime()
                                || !neighbors(chair, o.chair)
                                || !r.hasLineOfSight(v)
                                || !SeatEntity.canConverse(r, v);
                    });
            diners.sort(
                    Comparator.<Resident>comparingInt(
                                    v -> opposite(l, chair, v.diningMeal().chair) ? 0 : 1)
                            .thenComparingDouble(v -> r.distanceToSqr(v))
                            .thenComparing(Resident::getUUID));
            if (!diners.isEmpty()) {
                var o = diners.get(0).diningMeal();
                o.finishedPeer = r.getUUID();
                o.peerEntity = r.getId();
                o.peerDay = day;
            }
        }
        reset(r);
    }

    private static boolean opposite(ServerLevel l, BlockPos a, BlockPos b) {
        var sa = l.getBlockState(a);
        var sb = l.getBlockState(b);
        var f = net.minecraft.world.level.block.StairBlock.FACING;
        return sa.hasProperty(f)
                && sb.hasProperty(f)
                && sa.getValue(f) == sb.getValue(f).getOpposite()
                && a.relative(sa.getValue(f).getOpposite(), a.distManhattan(b)).equals(b);
    }

    static boolean neighbors(BlockPos a, BlockPos b) {
        int dist = Math.abs(a.getX() - b.getX()) + Math.abs(a.getZ() - b.getZ());
        return a.getY() == b.getY()
                && dist > 0
                && dist <= 2
                && (a.getX() == b.getX() || a.getZ() == b.getZ());
    }
}
