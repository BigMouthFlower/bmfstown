package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.entity.profile.*;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.town.*;
import com.bmf.bmfstown.preference.food.FoodPreferenceIndex;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.AABB;

/** Physical kitchen worker. Every handoff takes a real stack; the furnace owns cooking time and fuel. */
public final class ChefGoal extends Goal {
    private final Resident r;
    private final WorkstationApproach approach = new WorkstationApproach();
    private BlockPos target, heat;
    private int action, slot, ticks;
    private String expected = "";
    private KitchenHandoff.Ticket ticket;
    private long next;
    private ItemStack expectedStack = ItemStack.EMPTY;

    public ChefGoal(Resident r) {
        this.r = r;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    private CompoundTag data() {
        return r.getPersistentData();
    }

    public static Long coord(CompoundTag n, String k) {
        return n.contains("Chef_" + k, Tag.TAG_LONG) ? n.getLong("Chef_" + k) : null;
    }

    private BlockPos pos(String k) {
        Long p = coord(data(), k);
        return p == null ? null : BlockPos.of(p);
    }

    private Town town() {
        return r.boundTown();
    }

    private ServerLevel level() {
        return (ServerLevel) r.level();
    }

    private Container box(BlockPos p) {
        if (p == null || town() == null || !town().contains(p)) return null;
        return KitchenLedger.isServing(level(), town(), p)
                ? KitchenLedger.counterBox(level(), town(), p)
                : WorkshopInventory.loadedContainer(level(), town(), p);
    }

    private AbstractFurnaceBlockEntity furnace() {
        var p = heat;
        if (p == null
                || !town().contains(p)
                || !town().workshop().stations.contains(p.asLong())
                || !level().hasChunkAt(p)) return null;
        var state = level().getBlockState(p);
        return (state.is(Blocks.SMOKER) || state.is(Blocks.FURNACE))
                        && level().getBlockEntity(p) instanceof AbstractFurnaceBlockEntity be
                ? be
                : null;
    }

    private boolean anotherBatch(AbstractFurnaceBlockEntity f) {
        return f != null && f.getPersistentData().hasUUID("BmfChef")
                && !r.getUUID().equals(f.getPersistentData().getUUID("BmfChef"));
    }

    // 1.21.1 furnaces use the recipe-type-specific burn value; smokers halve it.
    // Load a complete uninterrupted recipe's fuel, rather than repeatedly waiting for the
    // fire to go out and losing accumulated cooking progress on the next trip to storage.
    private int fuelUnits(AbstractFurnaceBlockEntity f, ItemStack fuel) {
        if (f == null || fuel.isEmpty() || f.getItem(0).isEmpty()) return 0;
        boolean smoke = level().getBlockState(heat).is(Blocks.SMOKER);
        var type = smoke ? net.minecraft.world.item.crafting.RecipeType.SMOKING
                : net.minecraft.world.item.crafting.RecipeType.SMELTING;
        int duration = fuel.getBurnTime(type);
        if (smoke) duration /= 2;
        if (duration <= 0) return 0;
        var recipe = level().getRecipeManager().getRecipeFor(type,
                new net.minecraft.world.item.crafting.SingleRecipeInput(f.getItem(0)), level());
        if (recipe.isEmpty()) return 0;
        long units = Math.max(1L, (recipe.get().value().getCookingTime() + (long) duration - 1) / duration);
        return units <= fuel.getMaxStackSize() ? (int)units : 0;
    }

    private static int availableFuel(Container b, ItemStack sample, int required) {
        int count = 0;
        for (int i = 0; i < b.getContainerSize() && count < required; i++) {
            var stack = b.getItem(i);
            if (ItemStack.isSameItemSameComponents(stack, sample)) count += stack.getCount();
        }
        return count;
    }

    private BlockPos selectHeat() {
        var z = data();
        if (z.contains("Chef_heat")
                && (z.contains("Chef_batch")
                        || carried() >= 0
                                && (z.getInt("Chef_kind") == 3 || z.getInt("Chef_kind") == 4)))
            return BlockPos.of(z.getLong("Chef_heat"));
        var primary = pos("station");
        if (primary == null
                || !town().workshop().stations.contains(primary.asLong())
                || !level().hasChunkAt(primary)
                || !ChefProducts.primary(level().getBlockState(primary))) return null;
        var o = order();
        BlockPos best = null;
        int high = Integer.MIN_VALUE;
        double bestD = Double.POSITIVE_INFINITY;
        for (long key : town().workshop().stations) {
            var p = BlockPos.of(key);
            if (!town().contains(p) || !level().hasChunkAt(p)) continue;
            var st = level().getBlockState(p);
            boolean smoke = st.is(Blocks.SMOKER);
            if (!smoke && !st.is(Blocks.FURNACE)) continue;
            if (!(level().getBlockEntity(p) instanceof AbstractFurnaceBlockEntity f)) continue;
            var owner = f.getPersistentData();
            if (owner.hasUUID("BmfChef") && !owner.getUUID("BmfChef").equals(r.getUUID())) {
                var id = owner.getUUID("BmfChef");
                var person = level().getEntity(id);
                var known = TownResidentDirectory.get(level()).resident(town().id(), id);
                boolean active =
                        person instanceof Resident other
                                ? other.isAlive()
                                        && other.getIdentity().profession() == ProfessionType.CHEF
                                        && town().id().equals(other.getIdentity().townId())
                                : known != null && known.profession() == ProfessionType.CHEF;
                if (active) continue;
                owner.remove("BmfChef");
                f.setChanged();
            }
            int score = owner.hasUUID("BmfChef") ? 20 : 0;
            if (o != null && ChefProducts.furnaceCatalog(level(), smoke).contains(o.product()))
                score += 8;
            if (p.equals(primary)) score += 2;
            if (smoke) score++;
            double d = primary.distSqr(p);
            if (score > high
                    || score == high && (d < bestD || d == bestD && p.asLong() < best.asLong())) {
                best = p;
                high = score;
                bestD = d;
            }
        }
        return best;
    }

    private boolean primary() {
        var p = pos("station");
        return p != null
                && town().contains(p)
                && town().workshop().stations.contains(p.asLong())
                && level().hasChunkAt(p)
                && ChefProducts.primary(level().getBlockState(p));
    }

    private boolean onDuty() {
        if (r.getIdentity().profession() != ProfessionType.CHEF
                || r.localDutyBlocked()
                || r.isSleeping()
                || r.isForaging()
                || town() == null
                || !r.getJobState().workerEnabled()) return false;
        long day = level().getDayTime() % 24000;
        int[] h = r.workWindow();
        return (h[0] <= h[1] ? day >= h[0] && day < h[1] : day >= h[0] || day < h[1])
                && com.bmf.bmfstown.calendar.TownCalendar.get(level()).isWorkday(level());
    }

    private boolean choose(BlockPos p, int a, int i, ItemStack s) {
        target = p;
        action = a;
        slot = i;
        expected = ChefProducts.key(s);
        expectedStack = s.copyWithCount(1);
        return true;
    }

    private void state(String k) {
        data().putLong("Chef_statusAt", level().getGameTime());
        if (!k.equals(data().getString("Chef_status"))) data().putString("Chef_status", k);
        WorkReasons.set(r, Component.translatable("gui.bmfstown.chef." + k));
    }

    private TownZone zone() {
        if (!data().hasUUID("Chef_zone")) return null;
        for (var z : town().zones(TownWandMode.DINING))
            if (z.id().equals(data().getUUID("Chef_zone"))) return z;
        return null;
    }

    private int carried() {
        return data().getInt("Chef_slot") - 1;
    }

    private ItemStack cargo() {
        int i = carried();
        return i >= 0 && i < r.getInventory().getContainerSize()
                ? r.getInventory().getItem(i)
                : ItemStack.EMPTY;
    }

    private BlockPos counter() {
        var z = zone();
        if (z == null) return null;
        return KitchenLedger.outputs(level(), town(), z).stream().findFirst().orElse(null);
    }

    private boolean source(BlockPos p) {
        return p != null
                && box(p) != null
                && !KitchenLedger.isServing(level(), town(), p)
                && !ChefProducts.station(level().getBlockState(p));
    }

    private TownProduction.Order order() {
        return TownProduction.get(level()).assigned(town().id(), r.getUUID());
    }

    @Override
    public boolean canUse() {
        if (!(r.level() instanceof ServerLevel) || !onDuty() || level().getGameTime() < next)
            return false;
        next = level().getGameTime() + 80;
        KitchenDemand.rotate(level(), town(), r);
        BlockPos dest = counter();
        if (dest == null && carried() < 0) {
            state("no_counter");
            return false;
        }
        heat = selectHeat();
        var f = furnace();
        ticket = null;
        var primaryPos = heat;
        if (f == null
                && data().contains("Chef_batch")
                && (primaryPos == null
                        || !town().workshop().stations.contains(primaryPos.asLong())
                        || level().hasChunkAt(primaryPos))) data().remove("Chef_batch");
        if (data().contains("Chef_batch")
                && f != null
                && f.getItem(0).isEmpty()
                && f.getItem(2).isEmpty()) {
            data().remove("Chef_batch");
            if (!anotherBatch(f)) {
                f.getPersistentData().remove("BmfChef");
                f.setChanged();
            }
        }
        if (carried() >= 0) {
            if (cargo().isEmpty()
                    || data().contains("Chef_sample")
                            && !ItemStack.isSameItemSameComponents(
                                    cargo(),
                                    ItemStack.parseOptional(
                                            level().registryAccess(),
                                            data().getCompound("Chef_sample")))
                    || !data().getString("Chef_item").equals(ChefProducts.key(cargo()))) {
                clearCarry();
                return false;
            }
            var pending =
                    data().hasUUID("Chef_requested")
                            ? TownProduction.get(level())
                                    .find(town().id(), data().getUUID("Chef_requested"))
                            : null;
            int kind = data().getInt("Chef_kind");
            if (kind == 11) {
                var pantry = pos("input");
                if (source(pantry)) return choose(pantry, 12, -1, cargo());
                state("no_input");
                return false;
            }
            boolean removed =
                    data().hasUUID("Chef_requested")
                            && (pending == null
                                    || !pending.open()
                                    || pending.reserved(r.getUUID()) <= 0);
            if ((kind == 3 || kind == 4)
                    && (f == null
                            || anotherBatch(f)
                            || kind == 3 && (!f.getItem(0).isEmpty() || !f.getItem(2).isEmpty())
                            || kind == 4 && (!f.getItem(1).isEmpty()
                                    || fuelUnits(f, cargo()) <= 0 || cargo().getCount() < fuelUnits(f, cargo()))
                            || removed
                            || dest == null
                            || kind == 3
                                    && KitchenLedger.policy(
                                                    KitchenLedger.settings(level(), town(), zone()))
                                            == KitchenLedger.Policy.DELIVERY)) {
                BlockPos from =
                        data().contains("Chef_cargoOrigin")
                                ? BlockPos.of(data().getLong("Chef_cargoOrigin"))
                                : null;
                if (!source(from)) from = pos(kind == 4 ? "fuel" : "input");
                if (source(from)) return choose(from, 10, -1, cargo());
                state("paused");
                return false;
            }
            if (data().getInt("Chef_kind") == 3 && f != null) return choose(heat, 6, -1, cargo());
            if (data().getInt("Chef_kind") == 4 && f != null) return choose(heat, 7, -1, cargo());
            if (data().getInt("Chef_kind") != 5) {
                state("paused");
                return false;
            }
            if (data().getInt("Chef_role") == 1 && !data().hasUUID("Chef_ticketOwner")) {
                if (!source(pos("input"))) {
                    state("no_input");
                    return false;
                }
                return choose(pos("input"), 9, -1, cargo());
            }
            if (dest == null) {
                state("no_counter");
                return false;
            }
            return choose(dest, 8, -1, cargo());
        }
        if (data().getInt("Chef_role") != 1 && source(pos("input"))) {
            ticket = KitchenHandoff.next(level(), town(), pos("input"), null, zone().id());
            if (ticket != null)
                return choose(
                        pos("input"), 5, ticket.slot(), box(pos("input")).getItem(ticket.slot()));
        }
        if (!primary()
                && data().getInt("Chef_role") != 2
                && KitchenLedger.policy(KitchenLedger.settings(level(), town(), zone()))
                        != KitchenLedger.Policy.DELIVERY) {
            state("no_station");
            return false;
        }
        if (data().contains("Chef_prep")) return false;
        var o = order();
        if (o != null && !o.open()) {
            TownProduction.get(level()).release(town().id(), o, r.getUUID());
            o = null;
        }
        if (o != null
                && KitchenHandoff.awaiting(level(), town(), pos("input"), r.getUUID(), o.id())) {
            state("courier");
            return false;
        }
        if (o == null
                && f != null
                && data().getInt("Chef_role") != 2
                && TownProduction.get(level()).entries(town().id()).stream()
                        .anyMatch(
                                e ->
                                        e.product().startsWith("cook|")
                                                && e.target() > e.delivered()
                                                && !e.status().equals("cancelled")
                                                && !e.status().equals("stock_covered"))) {
            var inventory = source(pos("input")) ? box(pos("input")) : null;
            var possible = new HashSet<String>();
            if (inventory != null) {
                boolean smoker = level().getBlockState(heat).is(Blocks.SMOKER);
                for (int i = 0; i < inventory.getContainerSize(); i++) {
                    var cooked = ChefProducts.result(level(), inventory.getItem(i), smoker);
                    if (ChefProducts.edible(cooked)) possible.add(ChefProducts.key(cooked));
                }
            }
            var ledger = TownProduction.get(level());
            var validProducts =
                    ChefProducts.furnaceCatalog(
                            level(), level().getBlockState(heat).is(Blocks.SMOKER));
            boolean clerk = ledger.hasBookkeeper(town().id(), level().getGameTime());
            o =
                    ledger.claim(
                            town().id(),
                            r.getUUID(),
                            r.getName().getString(),
                            x ->
                                    (clerk && possible.contains(x.product())
                                                    || r.getUUID().equals(x.assignee())
                                                            && validProducts.contains(x.product()))
                                            ? 1
                                            : 0);
        }
        String requested = o == null ? "" : o.product();
        var out = f == null ? ItemStack.EMPTY : f.getItem(2);
        boolean owns =
                f != null
                        && f.getPersistentData().hasUUID("BmfChef")
                        && r.getUUID().equals(f.getPersistentData().getUUID("BmfChef"));
        boolean idleFurnace = f != null && !f.getPersistentData().hasUUID("BmfChef");
        if (!out.isEmpty()
                && ChefProducts.edible(out)
                && (owns || idleFurnace && requested.isEmpty() && data().getInt("Chef_role") != 2)
                && (requested.isEmpty() || requested.equals(ChefProducts.key(out))))
            return choose(heat, 5, 2, out);
        var policy = KitchenLedger.policy(KitchenLedger.settings(level(), town(), zone()));
        if (f != null
                && !f.getItem(0).isEmpty()
                && (owns
                        || idleFurnace
                                && data().getInt("Chef_role") != 2
                                && policy != KitchenLedger.Policy.DELIVERY)) {
            var fuel = pos("fuel");
            if (f.getItem(1).isEmpty()
                    && !level().getBlockState(heat)
                            .getValue(net.minecraft.world.level.block.AbstractFurnaceBlock.LIT)
                    && source(fuel)) {
                var b = box(fuel);
                for (int i = 0; i < b.getContainerSize(); i++) {
                    var s = b.getItem(i);
                    if (s.isEmpty() || !f.canPlaceItem(1, s)) continue;
                    int needFuel = fuelUnits(f, s);
                    if (needFuel > 0 && availableFuel(b, s, needFuel) >= needFuel)
                        return choose(fuel, 4, i, s);
                }
            }
            state("waiting");
            return false;
        }
        if (!source(pos("input"))) {
            state("no_input");
            return false;
        }
        var need = KitchenDemand.count(level(), town(), zone());
        data().putInt("Chef_need", need.deficit());
        data().putInt("Chef_committed", need.committed());
        data().putInt("Chef_stocked", need.stocked());
        if (o == null && need.deficit() == 0) {
            if (data().getInt("Chef_role") != 1) {
                var counterBox = box(dest);
                int ret = KitchenReturns.next(level(), town(), zone(), counterBox, dest, need);
                if (ret >= 0 && free(box(pos("input")), counterBox.getItem(ret)) >= 0)
                    return choose(dest, 11, ret, counterBox.getItem(ret));
            }
            state("stocked");
            return false;
        }
        var b = box(pos("input"));
        if (o == null && data().getInt("Chef_role") == 1) {
            for (int i = 0; i < b.getContainerSize(); i++) {
                var ready = b.getItem(i);
                if (ChefProducts.ready(level(), ready)
                        && need.score(ready, false) != Integer.MIN_VALUE) {
                    state("courier");
                    return false;
                }
            }
        }
        int best = Integer.MIN_VALUE;
        int chosen = -1, kind = 0;
        for (int i = 0; i < b.getContainerSize(); i++) {
            var s = b.getItem(i);
            if (s.isEmpty()) continue;
            for (int a : new int[] {5, 3}) {
                if (a == 3
                        && (data().getInt("Chef_role") == 2
                                || f == null
                                || policy == KitchenLedger.Policy.DELIVERY
                                || !f.getItem(0).isEmpty()
                                || !f.getItem(2).isEmpty())) continue;
                var product =
                        a == 5
                                ? s
                                : ChefProducts.result(
                                        level(), s, level().getBlockState(heat).is(Blocks.SMOKER));
                if (a == 5 && (data().getInt("Chef_role") == 1 || !ChefProducts.ready(level(), s)))
                    continue;
                if (!ChefProducts.edible(product)
                        || (!requested.isEmpty() && !requested.equals(ChefProducts.key(product)))
                        || (a == 5 && o != null)) continue;
                if (o == null
                        && a == 3
                        && policy == KitchenLedger.Policy.FAVORITES
                        && !need.urgent()
                        && KitchenDemand.untouched(level(), town(), zone(), product)) continue;
                int likes = need.score(product, policy == KitchenLedger.Policy.FAVORITES);
                if (likes == Integer.MIN_VALUE) {
                    if (o == null) continue;
                    likes = 0;
                }
                int score = (a == 5 ? 1000 : 0) + likes;
                if (score > best) {
                    best = score;
                    chosen = i;
                    kind = a;
                }
            }
        }
        if (chosen < 0) {
            state(
                    o != null && policy == KitchenLedger.Policy.DELIVERY
                            ? "delivery_conflict"
                            : "no_food");
            if (o != null)
                TownProduction.get(level())
                        .report(
                                o,
                                "blocked",
                                Component.translatable(
                                        "gui.bmfstown.chef." + data().getString("Chef_status")));
            return false;
        }
        data().putString(
                        "Chef_why",
                        o != null
                                ? "reasonOrder"
                                : kind == 5
                                        ? "reasonReady"
                                        : need.urgent()
                                                ? "reasonHungry"
                                                : policy == KitchenLedger.Policy.FAVORITES
                                                        ? "reasonLikes"
                                                        : "reasonStock");
        data().putString(
                        "Chef_menu",
                        ChefProducts.key(
                                kind == 5
                                        ? b.getItem(chosen)
                                        : ChefProducts.result(
                                                level(),
                                                b.getItem(chosen),
                                                level().getBlockState(heat).is(Blocks.SMOKER))));
        return choose(pos("input"), kind, chosen, b.getItem(chosen));
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public boolean canContinueToUse() {
        return target != null && onDuty() && level().hasChunkAt(target) && town().contains(target);
    }

    @Override
    public void stop() {
        // Release only our transient operating claim; persisted batch/cargo stays intact.
        if (r.level() instanceof ServerLevel l && heat != null)
            WorkshopClaims.release(l, heat.asLong(), r.getUUID());
        WorkIcon.COOKING.set(r, false);
        target = null;
        ticks = 0;
        r.getNavigation().stop();
    }

    private void clearCarry() {
        if (data().hasUUID("Chef_ticketOwner") && town() != null)
            KitchenHandoff.arrived(level(), town(), r.getUUID());
        for (String s :
                List.of(
                        "Chef_slot",
                        "Chef_item",
                        "Chef_kind",
                        "Chef_order",
                        "Chef_sample",
                        "Chef_ticketOwner",
                        "Chef_cargoOrigin",
                        "Chef_requested")) data().remove(s);
    }

    @Override
    public void tick() {
        if (!canContinueToUse()) {
            target = null;
            WorkIcon.COOKING.set(r, false);
            return;
        }
        var at = approach.approach(r, target, 3, Config.STROLL_SPEED.get());
        if (at != NavOps.Nav.ARRIVED) {
            WorkIcon.COOKING.set(r, false);
            ticks = 0;
            if (at == NavOps.Nav.STUCK) target = null;
            return;
        }
        var f = furnace();
        if (f == null && (action == 6 || action == 7 || action == 4 || action == 3)) {
            target = null;
            return;
        }
        var b = box(target);
        boolean pickup = action <= 5 || action == 11;
        if (pickup) {
            if (action == 11) {
                if (b == null
                        || zone() == null
                        || !target.equals(counter())
                        || KitchenReturns.next(
                                        level(),
                                        town(),
                                        zone(),
                                        b,
                                        target,
                                        KitchenDemand.count(level(), town(), zone()))
                                != slot) {
                    target = null;
                    return;
                }
            } else if (action == 5 && f != null && target.equals(heat)) {
                if (f.getPersistentData().hasUUID("BmfChef")
                        && !r.getUUID().equals(f.getPersistentData().getUUID("BmfChef"))) {
                    target = null;
                    return;
                }
                b = f;
            } else if (!source(target)) {
                target = null;
                return;
            }
            if (b == null
                    || slot < 0
                    || slot >= b.getContainerSize()
                    || b.getItem(slot).isEmpty()
                    || !ItemStack.isSameItemSameComponents(expectedStack, b.getItem(slot))) {
                target = null;
                return;
            }
        }
        if (!pickup
                && (cargo().isEmpty()
                        || !ItemStack.isSameItemSameComponents(expectedStack, cargo()))) {
            target = null;
            return;
        }
        if (action == 6
                        && (anotherBatch(f) || !f.getItem(0).isEmpty() || !f.getItem(2).isEmpty())
                || (action == 7 || action == 4)
                        && (anotherBatch(f) || !f.getItem(1).isEmpty() || f.getItem(0).isEmpty())
                || (action == 8 || action == 9 || action == 10 || action == 12)
                        && (b == null
                                || action == 8 && !target.equals(counter())
                                || (action == 9 || action == 10 || action == 12) && !source(target)
                                || free(b, cargo()) < 0)) {
            target = null;
            return;
        }
        int empty = pickup ? emptySlot() : -1;
        if (pickup && empty < 0) {
            state("full");
            target = null;
            return;
        }
        if (action == 6 || action == 7 || action == 5 && target.equals(heat)) {
            if (WorkshopClaims.isTaken(level(), target.asLong(), r.getUUID())) {
                target = null;
                return;
            }
            WorkshopClaims.put(level(), target.asLong(), r.getUUID());
        }
        if (action == 6 && data().hasUUID("Chef_requested")) {
            var active =
                    TownProduction.get(level()).find(town().id(), data().getUUID("Chef_requested"));
            if (active == null || !active.open() || active.reserved(r.getUUID()) <= 0) {
                target = null;
                return;
            }
        }
        WorkIcon.COOKING.set(r, true);
        HungerSystem.worked(r);
        state("working");
        if (++ticks < ResidentEfficiency.timed(20, ResidentEfficiency.work(r, ProfessionType.CHEF)))
            return;
        if (pickup) {
            if ((action == 3 || action == 5)
                    && ticket == null
                    && target.equals(pos("input"))
                    && order() == null
                    && KitchenDemand.count(level(), town(), zone()).deficit() == 0) {
                target = null;
                return;
            }
            int units = 1;
            if (ticket != null) {
                var check =
                        KitchenHandoff.next(
                                level(),
                                town(),
                                target,
                                ticket.producer(),
                                zone() == null ? null : zone().id());
                if (check == null
                        || !check.order().equals(ticket.order())
                        || check.slot() != slot) {
                    target = null;
                    return;
                }
                units = check.count();
                if (units <= 0) {
                    target = null;
                    return;
                }
            }
            ItemStack removed;
            if (action == 4) {
                units = fuelUnits(f, expectedStack);
                if (units <= 0 || availableFuel(b, expectedStack, units) < units) {
                    target = null;
                    return;
                }
                removed = expectedStack.copyWithCount(0);
                int remaining = units;
                for (int i = 0; i < b.getContainerSize() && remaining > 0; i++) {
                    var stack = b.getItem(i);
                    if (!ItemStack.isSameItemSameComponents(stack, expectedStack)) continue;
                    var part = b.removeItem(i, remaining);
                    if (!part.isEmpty()) {
                        if (removed.isEmpty()) removed = part;
                        else removed.grow(part.getCount());
                        remaining -= part.getCount();
                    }
                }
            } else removed = b.removeItem(slot, units);
            if (!removed.isEmpty()) {
                r.getInventory().setItem(empty, removed);
                b.setChanged();
                if (action == 11) KitchenReturns.removed(level(), town(), zone(), b, removed);
                if ((action == 3 || action == 4) && heat != null)
                    data().putLong("Chef_heat", heat.asLong());
                data().putLong("Chef_cargoOrigin", target.asLong());
                var assigned = order();
                if ((action == 3 || action == 4) && assigned != null && assigned.open())
                    data().putUUID("Chef_requested", assigned.id());
                data().put("Chef_sample", removed.copyWithCount(1).save(level().registryAccess()));
                data().putInt("Chef_slot", empty + 1);
                data().putInt("Chef_kind", action);
                data().putString("Chef_item", ChefProducts.key(removed));
                if (ticket != null) {
                    KitchenHandoff.taken(
                            level(), town(), target, ticket, r.getUUID(), removed.getCount());
                    data().putUUID("Chef_order", ticket.order());
                    data().putUUID("Chef_ticketOwner", ticket.producer());
                }
                if (action == 5 && b == f) {
                    var o = order();
                    if (o != null && o.product().equals(ChefProducts.key(removed)))
                        data().putUUID("Chef_order", o.id());
                    if (f.getPersistentData().hasUUID("BmfChef")
                            && r.getUUID().equals(f.getPersistentData().getUUID("BmfChef"))
                            && data().getString("Chef_batch").equals(ChefProducts.key(removed))) {
                        com.bmf.bmfstown.book.KnowledgeWork.completed(r, ProfessionType.CHEF);
                        r.addSkillXp(
                                ProfessionType.CHEF.mainSkill(), Config.CRAFT_XP_PER_ITEM.get());
                        data().remove("Chef_batch");
                        f.getPersistentData().remove("BmfChef");
                    }
                }
            }
        } else if (action == 8 || action == 9 || action == 10 || action == 12) {
            int i = free(b, cargo());
            if (i >= 0) {
                var pack = cargo();
                var sample = pack.copyWithCount(1);
                int prior = pack.getCount();
                JobKit.storeItem(b, pack);
                int actual = prior - pack.getCount();
                var ledger = TownProduction.get(level());
                var owner =
                        data().hasUUID("Chef_ticketOwner")
                                ? data().getUUID("Chef_ticketOwner")
                                : r.getUUID();
                var o =
                        data().hasUUID("Chef_order")
                                ? ledger.find(town().id(), data().getUUID("Chef_order"))
                                : null;
                if (action == 8 && actual > 0) {
                    KitchenDemand.served(level(), town(), zone(), sample);
                    KitchenReturns.placed(level(), town(), zone(), b, sample, actual);
                }
                if (action != 10
                        && action != 12
                        && actual > 0
                        && o != null
                        && o.open()
                        && o.product().equals(expected)) {
                    if (action == 9) {
                        if (zone() != null)
                            KitchenHandoff.stage(
                                    level(), town(), target, o, owner, zone().id(), sample, actual);
                        else ledger.release(town().id(), o, owner);
                    } else {
                        ledger.deliver(
                                o,
                                owner,
                                Math.min(actual, Math.min(o.remaining(), o.reserved(owner))));
                        if (o.reserved(owner) == 0) ledger.release(town().id(), o, owner);
                        if (o.remaining() == 0)
                            com.bmf.bmfstown.town.ChefSignals.completed(level(), r);
                    }
                }
                if (pack.isEmpty()) {
                    if (action == 9) state("courier");
                    clearCarry();
                }
            }
        } else {
            int i = action == 6 ? 0 : 1;
            int finalFuel = i == 1 ? fuelUnits(f, cargo()) : 0;
            if (f.getItem(i).isEmpty() && f.canPlaceItem(i, cargo())
                    && (i == 0 || finalFuel > 0 && cargo().getCount() >= finalFuel)) {
                var item = r.getInventory().removeItem(carried(), i == 0 ? 1 : cargo().getCount());
                if (i == 0) {
                    data().putString(
                                    "Chef_batch",
                                    ChefProducts.key(
                                            ChefProducts.result(
                                                    level(),
                                                    item,
                                                    level().getBlockState(target)
                                                            .is(Blocks.SMOKER))));
                    TownResidentDirectory.observe(r);
                    f.getPersistentData().putUUID("BmfChef", r.getUUID());
                }
                f.setItem(i, item);
                f.setChanged();
                clearCarry();
            }
        }
        target = null;
    }

    private int emptySlot() {
        for (int i = 0; i < r.getInventory().getContainerSize(); i++)
            if (r.getInventory().getItem(i).isEmpty()) return i;
        return -1;
    }

    private static int free(Container b, ItemStack s) {
        for (int i = 0; i < b.getContainerSize(); i++) {
            var q = b.getItem(i);
            if (b.canPlaceItem(i, s)
                    && (q.isEmpty()
                            || ItemStack.isSameItemSameComponents(q, s)
                                    && q.getCount()
                                            < Math.min(q.getMaxStackSize(), b.getMaxStackSize())))
                return i;
        }
        return -1;
    }
}
