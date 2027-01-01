package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.profile.*;
import com.bmf.bmfstown.preference.food.FoodPreferenceIndex;
import com.bmf.bmfstown.town.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;

/** Physically carries the ingredients to a kitchen, operates the actual installed device, then carries its result. */
public final class ChefPrepGoal extends Goal {
    private final Resident r;
    private BlockPos target;
    private long next;
    private int work, phase, pickupSpace;
    private final Map<Integer, ItemStack> pickupPlan = new HashMap<>();
    private KitchenRecipes.Dish dish;
    private BlockPos device;
    private final WorkstationApproach approach = new WorkstationApproach();

    public ChefPrepGoal(Resident r) {
        this.r = r;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    private ServerLevel lvl() {
        return (ServerLevel) r.level();
    }

    private CompoundTag data() {
        return r.getPersistentData();
    }

    private BlockPos pos(String k) {
        var v = ChefGoal.coord(data(), k);
        return v == null ? null : BlockPos.of(v);
    }

    private Town town() {
        return r.boundTown();
    }

    private Container box(BlockPos p) {
        return p != null && town() != null && town().contains(p)
                ? WorkshopInventory.loadedContainer(lvl(), town(), p)
                : null;
    }

    private TownZone zone() {
        if (!data().hasUUID("Chef_zone")) return null;
        for (var z : town().zones(TownWandMode.DINING))
            if (z.id().equals(data().getUUID("Chef_zone"))) return z;
        return null;
    }

    private boolean duty() {
        if (!(r.level() instanceof ServerLevel)
                || r.getIdentity().profession() != ProfessionType.CHEF
                || r.localDutyBlocked()
                || r.isForaging()
                || r.isSleeping()
                || !r.getJobState().workerEnabled()
                || town() == null) return false;
        int[] h = r.workWindow();
        long t = lvl().getDayTime() % 24000;
        return (h[0] <= h[1] ? t >= h[0] && t < h[1] : t >= h[0] || t < h[1])
                && com.bmf.bmfstown.calendar.TownCalendar.get(lvl()).isWorkday(lvl());
    }

    private boolean source(BlockPos p) {
        return box(p) != null
                && !ChefProducts.station(lvl().getBlockState(p))
                && !KitchenLedger.isServing(lvl(), town(), p);
    }

    private String type() {
        var s = device;
        return s != null
                        && town().contains(s)
                        && town().workshop().stations.contains(s.asLong())
                        && lvl().hasChunkAt(s)
                ? KitchenRecipes.type(lvl().getBlockState(s))
                : "";
    }

    private boolean available(String k, BlockPos p) {
        if (k.equals("minecraft:crafting")) return true;
        var tile = lvl().getBlockEntity(p);
        if (tile == null) return false;
        try {
            if (k.equals("farmersdelight:cooking")) {
                if (!KitchenRecipes.heated(tile)) return false;
                var h = KitchenRecipes.pot(tile);
                for (int i = 0; i < h.getSlots(); i++)
                    if (!h.getStackInSlot(i).isEmpty()) return false;
                return true;
            }
            if (k.equals("farmersdelight:cutting"))
                return ((ItemStack) KitchenRecipes.call(tile, "getStoredItem", new Class[0]))
                        .isEmpty();
        } catch (ReflectiveOperationException e) {
            return false;
        }
        return false;
    }

    private BlockPos counter() {
        var z = zone();
        return z == null
                ? null
                : KitchenLedger.outputs(lvl(), town(), z).stream().findFirst().orElse(null);
    }

    private TownProduction.Order assigned() {
        return TownProduction.get(lvl()).assigned(town().id(), r.getUUID());
    }

    private boolean step(int action, BlockPos p) {
        phase = action;
        target = p;
        return true;
    }

    private void reset() {
        data().remove("Chef_prep");
        data().remove("Chef_ingredients");
        data().remove("Chef_prepPos");
        data().remove("Chef_pendingPot");
        data().remove("Chef_parts");
        data().remove("Chef_restore");
        data().remove("Chef_origin");
        data().remove("Chef_prepOrder");
    }

    private void abort() {
        if (data().getBoolean("Chef_pendingPot")) reset();
        else data().putBoolean("Chef_restore", true);
    }

    private boolean resume() {
        BlockPos p =
                data().contains("Chef_origin") ? BlockPos.of(data().getLong("Chef_origin")) : null;
        if (!source(p)) p = pos("input");
        return source(p) && step(4, p);
    }

    private boolean restore() {
        var b = box(target);
        if (!source(target) || b == null) return false;
        boolean pending = false, transferred = false;
        var parts = data().getCompound("Chef_parts");
        for (String k : new ArrayList<>(parts.getAllKeys())) {
            int i;
            try {
                i = Integer.parseInt(k);
            } catch (NumberFormatException e) {
                parts.remove(k);
                continue;
            }
            if (i < 0 || i >= r.getInventory().getContainerSize()) {
                parts.remove(k);
                continue;
            }
            var expected = ItemStack.parseOptional(lvl().registryAccess(), parts.getCompound(k));
            var s = r.getInventory().getItem(i);
            if (!ItemStack.isSameItemSameComponents(s, expected) || s.isEmpty()) {
                parts.remove(k);
                continue;
            }
            var unit = s.copyWithCount(1);
            JobKit.storeItem(b, unit);
            if (unit.isEmpty()) {
                r.getInventory().removeItem(i, 1);
                parts.remove(k);
                transferred = true;
            } else pending = true;
        }
        if (!pending) reset();
        return transferred;
    }

    @Override
    public boolean canUse() {
        if (!duty() || lvl().getGameTime() < next || data().contains("Chef_slot")) return false;
        next = lvl().getGameTime() + 80;
        if (data().getBoolean("Chef_restore")) return resume();
        if (data().contains("Chef_prep") && !data().getBoolean("Chef_pendingPot")) {
            var order =
                    data().hasUUID("Chef_prepOrder")
                            ? TownProduction.get(lvl())
                                    .find(town().id(), data().getUUID("Chef_prepOrder"))
                            : null;
            var staged = BlockPos.of(data().getLong("Chef_prepPos"));
            if (data().hasUUID("Chef_prepOrder") && (order == null || !order.open())
                    || !town().workshop().stations.contains(staged.asLong())
                    || lvl().hasChunkAt(staged)
                            && KitchenRecipes.type(lvl().getBlockState(staged)).isEmpty()) {
                abort();
                return resume();
            }
        }
        KitchenDemand.rotate(lvl(), town(), r);
        var primary = pos("station");
        if (primary == null
                || !town().workshop().stations.contains(primary.asLong())
                || !lvl().hasChunkAt(primary)
                || !ChefProducts.primary(lvl().getBlockState(primary))
                || counter() == null) return false;
        Map<String, BlockPos> optionsAt = new HashMap<>();
        for (long v : town().workshop().stations) {
            var p = BlockPos.of(v);
            if (!town().contains(p)
                    || !lvl().hasChunkAt(p)
                    || WorkshopClaims.isTaken(v, r.getUUID())
                    || WorkshopClaims.isTaken(lvl(), v, r.getUUID())) continue;
            String k = KitchenRecipes.type(lvl().getBlockState(p));
            if (!k.isEmpty()
                    && available(k, p)
                    && (!optionsAt.containsKey(k)
                            || primary.distSqr(p) < primary.distSqr(optionsAt.get(k))))
                optionsAt.put(k, p);
        }
        if (optionsAt.isEmpty() && !data().contains("Chef_prep")) return false;
        var pool = KitchenRecipes.dishes(lvl());
        var id = data().getString("Chef_prep");
        if (!id.isEmpty()) {
            device = BlockPos.of(data().getLong("Chef_prepPos"));
            String type = type();
            dish =
                    pool.stream()
                            .filter(d -> d.recipe().id().toString().equals(id))
                            .findFirst()
                            .orElse(null);
            if (dish == null || !type.equals(dish.type()) || !data().contains("Chef_prepPos")) {
                abort();
                return false;
            }
            if (data().getBoolean("Chef_pendingPot")) {
                try {
                    var be = lvl().getBlockEntity(device);
                    if (be == null) return false;
                    var h = KitchenRecipes.pot(be);
                    if (!h.getStackInSlot(8).is(dish.product().getItem())
                            || h.getStackInSlot(8).getCount() < dish.product().getCount()
                                    && !h.getStackInSlot(6).isEmpty()
                                    && !h.getStackInSlot(7).isEmpty()) {
                        boolean occupied = false;
                        for (int i = 0; i < 9; i++) occupied |= !h.getStackInSlot(i).isEmpty();
                        if (!occupied) reset();
                        return false;
                    }
                } catch (ReflectiveOperationException | RuntimeException e) {
                    return false;
                }
                return step(3, device);
            }
            if (!available(type, device)) {
                data().putString("Chef_status", "waiting");
                return false;
            }
            return step(2, device);
        }
        var policy = KitchenLedger.policy(KitchenLedger.settings(lvl(), town(), zone()));
        if (data().getInt("Chef_role") == 2
                || policy == KitchenLedger.Policy.DELIVERY
                || !source(pos("input"))) return false;
        var b = box(pos("input"));
        var need = KitchenDemand.count(lvl(), town(), zone());
        data().putInt("Chef_need", need.deficit());
        data().putInt("Chef_committed", need.committed());
        data().putInt("Chef_stocked", need.stocked());
        var o = assigned();
        if (o == null
                && TownProduction.get(lvl()).entries(town().id()).stream()
                        .anyMatch(
                                e ->
                                        e.product().startsWith("cook|")
                                                && e.target() > e.delivered()
                                                && !e.status().equals("cancelled")
                                                && !e.status().equals("stock_covered"))) {
            boolean clerk =
                    TownProduction.get(lvl()).hasBookkeeper(town().id(), lvl().getGameTime());
            Set<String> options = new HashSet<>(), feasible = new HashSet<>();
            for (var d : pool)
                if (optionsAt.containsKey(d.type())) {
                    String key = ChefProducts.key(d.product());
                    feasible.add(key);
                    if (select(b, d) != null) options.add(key);
                }
            o =
                    TownProduction.get(lvl())
                            .claim(
                                    town().id(),
                                    r.getUUID(),
                                    r.getName().getString(),
                                    x ->
                                            (clerk && options.contains(x.product())
                                                            || r.getUUID().equals(x.assignee())
                                                                    && feasible.contains(
                                                                            x.product()))
                                                    ? 1
                                                    : 0);
        }
        if (o != null && KitchenHandoff.awaiting(lvl(), town(), pos("input"), r.getUUID(), o.id()))
            return false;
        if (o == null) {
            if (need.deficit() == 0) return false;
            for (int i = 0; i < b.getContainerSize(); i++)
                if (ChefProducts.ready(lvl(), b.getItem(i))
                        && need.score(b.getItem(i), false) != Integer.MIN_VALUE) return false;
        }
        dish = null;
        int best = Integer.MIN_VALUE, bestTime = Integer.MAX_VALUE;
        boolean urgent = need.urgent();
        for (var d : pool) {
            if (!optionsAt.containsKey(d.type())
                    || o != null
                            && (!o.open() || !o.product().equals(ChefProducts.key(d.product())))
                    || select(b, d) == null) continue;
            if (o == null
                    && !urgent
                    && policy == KitchenLedger.Policy.FAVORITES
                    && KitchenDemand.untouched(lvl(), town(), zone(), d.product())) continue;
            int score = need.score(d.product(), policy == KitchenLedger.Policy.FAVORITES);
            if (score == Integer.MIN_VALUE) {
                if (o == null) continue;
                score = 0;
            }
            int time = d.type().equals("farmersdelight:cooking") ? estimate(d) : 60;
            boolean better =
                    urgent
                            ? (time + 20 < bestTime
                                    || Math.abs((long) time - bestTime) <= 20 && score > best)
                            : score > best || score == best && time < bestTime;
            if (better) {
                best = score;
                bestTime = time;
                dish = d;
                device = optionsAt.get(d.type());
            }
        }
        if (dish == null && o != null && o.open()) requestMissing(b, pool, optionsAt, o);
        else if (dish != null) {
            data().remove("Chef_missing");
            data().putString(
                            "Chef_why",
                            o != null
                                    ? "reasonOrder"
                                    : urgent
                                            ? "reasonHungry"
                                            : policy == KitchenLedger.Policy.FAVORITES
                                                    ? "reasonLikes"
                                                    : "reasonStock");
        }
        return dish != null && step(1, pos("input"));
    }

    /** Request only an actual single-type shortage against a real recipe. Never orders livestock or slaughter. */
    private void requestMissing(
            Container stock,
            List<KitchenRecipes.Dish> pool,
            Map<String, BlockPos> options,
            TownProduction.Order o) {
        var ledger = TownProduction.get(lvl());
        for (var d : pool) {
            if (!options.containsKey(d.type())
                    || !o.product().equals(ChefProducts.key(d.product()))) continue;
            var needs = needs(d);
            for (var item :
                    List.of(
                            net.minecraft.world.item.Items.EGG,
                            net.minecraft.world.item.Items.WHEAT,
                            net.minecraft.world.item.Items.CARROT,
                            net.minecraft.world.item.Items.POTATO,
                            net.minecraft.world.item.Items.BEETROOT)) {
                int n = 0;
                var other = new ArrayList<Ingredient>();
                for (var g : needs) {
                    if (!g.isEmpty()
                            && g.getItems().length == 1
                            && g.test(item.getDefaultInstance())) n++;
                    else other.add(g);
                }
                if (n == 0 || KitchenRecipes.select(stock, other) == null) continue;
                int deficit = n - WorkshopInventory.count(stock, item);
                if (deficit <= 0) continue;
                String id =
                        net.minecraft.core.registries.BuiltInRegistries.ITEM
                                .getKey(item)
                                .toString();
                data().putString("Chef_missing", id);
                data().putString("Chef_status", "no_food");
                ledger.report(
                        o,
                        "blocked",
                        net.minecraft.network.chat.Component.translatable(
                                "gui.bmfstown.chef.missing", item.getDescription(), deficit));
                if (ledger.hasBookkeeper(town().id(), lvl().getGameTime())) {
                    var key = "farm|" + id;
                    var req = new HashMap<String, Integer>();
                    req.put(key, deficit);
                    ledger.subtractOpenOrders(town().id(), req);
                    if (req.get(key) > 0) ledger.add(town().id(), key, req.get(key), false);
                }
                return;
            }
        }
    }

    private static int estimate(KitchenRecipes.Dish d) {
        try {
            return 60
                    + (int)
                            d.recipe()
                                    .value()
                                    .getClass()
                                    .getMethod("getCookTime")
                                    .invoke(d.recipe().value());
        } catch (ReflectiveOperationException ex) {
            return 260;
        }
    }

    private int personalTool(KitchenRecipes.Dish d) {
        if (d.tool().isEmpty()) return -1;
        for (int i = 0; i < r.getInventory().getContainerSize(); i++)
            if (d.tool().test(r.getInventory().getItem(i))) return i;
        return -1;
    }

    private int[] select(Container b, KitchenRecipes.Dish d) {
        var n = needs(d);
        int owned = personalTool(d);
        if (owned < 0) return KitchenRecipes.select(b, n);
        n.set(n.size() - 1, Ingredient.EMPTY);
        return KitchenRecipes.select(b, n);
    }

    private List<Ingredient> needs(KitchenRecipes.Dish d) {
        var n = new ArrayList<>(d.needs());
        if (!d.bowl().isEmpty())
            for (int serving = 0; serving < d.product().getCount(); serving++)
                n.add(Ingredient.of(d.bowl()));
        if (!d.tool().isEmpty()) n.add(d.tool());
        return n;
    }

    @Override
    public boolean canContinueToUse() {
        return target != null && duty() && town().contains(target) && lvl().hasChunkAt(target);
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void stop() {
        // Release only our transient operating claim; persisted batch/cargo stays intact.
        if (r.level() instanceof ServerLevel l && device != null)
            WorkshopClaims.release(l, device.asLong(), r.getUUID());
        WorkIcon.COOKING.set(r, false);
        r.getNavigation().stop();
        target = null;
        work = 0;
    }

    @Override
    public void tick() {
        if (!canContinueToUse()) {
            target = null;
            WorkIcon.COOKING.set(r, false);
            return;
        }
        if (phase == 4) {
            var route = approach.approach(r, target, 3, Config.STROLL_SPEED.get());
            if (route == NavOps.Nav.ARRIVED) {
                boolean returned = restore();
                WorkIcon.COOKING.set(r, returned);
                if (returned) HungerSystem.worked(r);
                target = null;
            } else if (route == NavOps.Nav.STUCK) target = null;
            return;
        }
        if (device == null
                || WorkshopClaims.isTaken(device.asLong(), r.getUUID())
                || WorkshopClaims.isTaken(lvl(), device.asLong(), r.getUUID())) {
            target = null;
            return;
        }
        WorkshopClaims.put(lvl(), device.asLong(), r.getUUID());
        var nav = approach.approach(r, target, 3, Config.STROLL_SPEED.get());
        if (nav != NavOps.Nav.ARRIVED) {
            WorkIcon.COOKING.set(r, false);
            work = 0;
            if (nav == NavOps.Nav.STUCK) target = null;
            return;
        }
        if (phase == 2 && !available(dish.type(), device)) {
            target = null;
            return;
        }
        if (!dish.type().equals(type()) || counter() == null || phase == 1 && !source(target)) {
            target = null;
            return;
        }
        if (phase == 1) {
            var stock = box(target);
            if (stock == null) {
                target = null;
                return;
            }
            if (work == 0) {
                int[] inputs = select(stock, dish);
                if (inputs == null) {
                    target = null;
                    return;
                }
                pickupPlan.clear();
                pickupSpace = 0;
                for (int i : inputs) {
                    if (i < 0) continue;
                    pickupSpace++;
                    var previous = pickupPlan.get(i);
                    if (previous == null) pickupPlan.put(i, stock.getItem(i).copyWithCount(1));
                    else previous.grow(1);
                }
            }
            for (var slot : pickupPlan.entrySet()) {
                var actual = stock.getItem(slot.getKey());
                var wanted = slot.getValue();
                if (actual.getCount() < wanted.getCount()
                        || !ItemStack.isSameItemSameComponents(actual, wanted)) {
                    target = null;
                    return;
                }
            }
            int free = 0;
            for (int i = 0; i < r.getInventory().getContainerSize(); i++)
                if (r.getInventory().getItem(i).isEmpty()) free++;
            if (pickupSpace > free) {
                target = null;
                return;
            }
        }
        WorkIcon.COOKING.set(r, true);
        HungerSystem.worked(r);
        if (++work
                < ResidentEfficiency.timed(
                        phase == 2 ? 60 : 15, ResidentEfficiency.work(r, ProfessionType.CHEF)))
            return;
        if (phase == 1) gather();
        else if (phase == 2) prepare();
        else collectPot();
        target = null;
    }

    private int empty() {
        for (int i = 0; i < r.getInventory().getContainerSize(); i++)
            if (r.getInventory().getItem(i).isEmpty()) return i;
        return -1;
    }

    private void gather() {
        if (assigned() == null && KitchenDemand.count(lvl(), town(), zone()).deficit() == 0) return;
        var b = box(target);
        var needs = needs(dish);
        int[] from = select(b, dish);
        if (from == null) return;
        List<Integer> free = new ArrayList<>();
        for (int i = 0; i < r.getInventory().getContainerSize(); i++)
            if (r.getInventory().getItem(i).isEmpty()) free.add(i);
        if (free.size() < Arrays.stream(from).filter(i -> i >= 0).count()) return;
        int[] slots = new int[from.length];
        Arrays.fill(slots, -1);
        int k = 0;
        for (int j = 0; j < from.length; j++)
            if (from[j] >= 0) {
                int i = free.get(k++);
                ItemStack unit = b.removeItem(from[j], 1);
                r.getInventory().setItem(i, unit);
                slots[j] = i;
            }
        b.setChanged();
        var parts = new CompoundTag();
        for (int slot : slots)
            if (slot >= 0)
                parts.put(
                        Integer.toString(slot),
                        r.getInventory()
                                .getItem(slot)
                                .copyWithCount(1)
                                .save(lvl().registryAccess()));
        data().put("Chef_parts", parts);
        data().putLong("Chef_origin", target.asLong());
        var active = assigned();
        if (active != null && active.open()) data().putUUID("Chef_prepOrder", active.id());
        int owned = personalTool(dish);
        if (owned >= 0 && !dish.tool().isEmpty() && slots[slots.length - 1] < 0)
            slots[slots.length - 1] = owned;
        data().putInt("Chef_yield", dish.product().getCount());
        data().putString("Chef_menu", ChefProducts.key(dish.product()));
        data().putIntArray("Chef_ingredients", slots);
        data().putString("Chef_prep", dish.recipe().id().toString());
        data().putLong("Chef_prepPos", device.asLong());
    }

    private void prepare() {
        if (data().hasUUID("Chef_prepOrder")) {
            var o = assigned();
            if (o == null || !o.open() || !o.id().equals(data().getUUID("Chef_prepOrder"))) {
                abort();
                return;
            }
        }
        int[] slots = data().getIntArray("Chef_ingredients");
        var needs = needs(dish);
        if (slots.length != needs.size()) {
            abort();
            return;
        }
        var facts = data().getCompound("Chef_parts");
        for (String k : facts.getAllKeys()) {
            int i = Integer.parseInt(k);
            if (i >= 0
                    && i < r.getInventory().getContainerSize()
                    && !ItemStack.isSameItemSameComponents(
                            r.getInventory().getItem(i),
                            ItemStack.parseOptional(
                                    lvl().registryAccess(), facts.getCompound(k)))) {
                abort();
                return;
            }
        }
        for (int j = 0; j < slots.length; j++)
            if (!needs.get(j).isEmpty()
                    && (slots[j] < 0
                            || slots[j] >= r.getInventory().getContainerSize()
                            || !needs.get(j).test(r.getInventory().getItem(slots[j])))) {
                abort();
                return;
            }
        String type = type();
        if (type.equals("minecraft:crafting")) {
            var items = new ArrayList<ItemStack>();
            for (int i = 0; i < dish.width() * dish.height(); i++)
                items.add(
                        i < slots.length && slots[i] >= 0
                                ? r.getInventory().getItem(slots[i]).copyWithCount(1)
                                : ItemStack.EMPTY);
            CraftingInput grid = CraftingInput.of(dish.width(), dish.height(), items);
            if (!(dish.recipe().value() instanceof CraftingRecipe recipe)
                    || !recipe.matches(grid, lvl())) {
                abort();
                return;
            }
            var out = recipe.assemble(grid, lvl().registryAccess());
            if (out.isEmpty()) {
                abort();
                return;
            }
            var remain = recipe.getRemainingItems(grid);
            for (int s : slots) if (s >= 0) r.getInventory().removeItem(s, 1);
            for (var x : remain) if (!x.isEmpty()) JobKit.stowOrDrop(r, x);
            reset();
            finish(out);
            return;
        }
        BlockEntity be = lvl().getBlockEntity(target);
        if (be == null) return;
        try {
            if (type.equals("farmersdelight:cooking")) {
                var h = KitchenRecipes.pot(be);
                if (h.getSlots() < 9 || !KitchenRecipes.heated(be)) return;
                for (int i = 0; i < 9; i++) if (!h.getStackInSlot(i).isEmpty()) return;
                if (!dish.bowl().isEmpty()
                        && !h.insertItem(
                                        7,
                                        dish.bowl().copyWithCount(dish.product().getCount()),
                                        true)
                                .isEmpty()) return;
                for (int n = 0; n < slots.length; n++) {
                    int dest = n < dish.needs().size() ? n : 7;
                    if (slots[n] < 0
                            || !h.insertItem(
                                            dest,
                                            r.getInventory().getItem(slots[n]).copyWithCount(1),
                                            true)
                                    .isEmpty()) return;
                }
                for (int n = 0; n < slots.length; n++) {
                    int dest = n < dish.needs().size() ? n : 7;
                    var back = h.insertItem(dest, r.getInventory().removeItem(slots[n], 1), false);
                    if (!back.isEmpty()) JobKit.stowOrDrop(r, back);
                }
                be.setChanged();
                data().putBoolean("Chef_pendingPot", true);
                return;
            }
            if (type.equals("farmersdelight:cutting")) {
                if (slots.length != 2) return;
                var raw = r.getInventory().getItem(slots[0]);
                var tool = r.getInventory().getItem(slots[1]);
                if (!(boolean)
                        KitchenRecipes.call(be, "canAddItem", new Class[] {ItemStack.class}, raw))
                    return;
                Set<UUID> old = new HashSet<>();
                AABB area = new AABB(target).inflate(1);
                for (var e : lvl().getEntitiesOfClass(ItemEntity.class, area)) old.add(e.getUUID());
                var back =
                        (ItemStack)
                                KitchenRecipes.call(
                                        be,
                                        "addItem",
                                        new Class[] {ItemStack.class},
                                        raw.copyWithCount(1));
                if (!back.isEmpty()) return;
                r.getInventory().removeItem(slots[0], 1);
                reset();
                if (!(boolean)
                        KitchenRecipes.call(
                                be,
                                "processStoredItemUsingTool",
                                new Class[] {ItemStack.class, Player.class},
                                tool,
                                null)) return;
                for (var e : lvl().getEntitiesOfClass(ItemEntity.class, area))
                    if (!old.contains(e.getUUID()) && e.getItem().is(dish.product().getItem())) {
                        var product = e.getItem().copy();
                        e.discard();
                        finish(product);
                        break;
                    }
            }
        } catch (ReflectiveOperationException ex) {
            abort();
        }
    }

    private void collectPot() {
        try {
            var be = lvl().getBlockEntity(target);
            if (be == null || empty() < 0) return;
            var h = KitchenRecipes.pot(be);
            if (h.getStackInSlot(8).is(dish.product().getItem())) {
                var stack = h.extractItem(8, dish.product().getCount(), false);
                if (!stack.isEmpty()) {
                    be.setChanged();
                    reset();
                    finish(stack);
                }
            }
        } catch (ReflectiveOperationException ex) {
            abort();
        }
    }

    private void finish(ItemStack stack) {
        int i = empty();
        if (i < 0) {
            JobKit.stowOrDrop(r, stack);
            return;
        }
        r.getInventory().setItem(i, stack);
        data().put("Chef_sample", stack.copyWithCount(1).save(lvl().registryAccess()));
        data().putInt("Chef_slot", i + 1);
        data().putString("Chef_item", ChefProducts.key(stack));
        data().putInt("Chef_kind", 5);
        var o = assigned();
        if (o != null && o.open() && o.product().equals(ChefProducts.key(stack)))
            data().putUUID("Chef_order", o.id());
        com.bmf.bmfstown.book.KnowledgeWork.completed(r, ProfessionType.CHEF);
        r.addSkillXp(ProfessionType.CHEF.mainSkill(), Config.CRAFT_XP_PER_ITEM.get());
    }
}
