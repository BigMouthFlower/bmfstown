package com.bmf.bmfstown.town;

import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.*;
import com.bmf.bmfstown.preference.food.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;

/** Low-frequency shared census. A resident contributes to exactly one nearby serving destination.
 * Counts are plans only: they neither remove food nor reserve a resident's right to eat elsewhere. */
@net.neoforged.fml.common.EventBusSubscriber(modid = com.bmf.bmfstown.BmfTown.MOD_ID)
public final class KitchenDemand {
    private KitchenDemand() {}

    private record Index(long tick, Map<UUID, List<Resident>> guests, List<Resident> cooks) {}

    private static final Map<ServerLevel, Map<UUID, Index>> indexes = new WeakHashMap<>();

    private record Route(BlockPos from, int signature, long at, BlockPos counter) {}

    private record Probe(UUID person, UUID town, Set<BlockPos> ends, int signature) {}

    private static class Routes {
        final Map<UUID, Route> known = new HashMap<>();
        final LinkedHashMap<UUID, Probe> queue = new LinkedHashMap<>();
    }

    private static final Map<ServerLevel, Routes> routes = new WeakHashMap<>();

    private static BlockPos reachable(
            ServerLevel l, Town town, Resident r, Set<BlockPos> counters) {
        if (counters.isEmpty()) return null;
        BlockPos closest = null;
        double distance = Double.POSITIVE_INFINITY;
        for (var p : counters) {
            double d = p.distSqr(r.blockPosition());
            if (d < distance && com.bmf.bmfstown.entity.NavOps.canInteract(r, p, 3)) {
                distance = d;
                closest = p;
            }
        }
        if (closest != null) return closest;
        var state = routes.computeIfAbsent(l, k -> new Routes());
        var old = state.known.get(r.getUUID());
        int sig = counters.hashCode();
        long now = l.getGameTime();
        if (old != null
                && old.signature == sig
                && old.from.distSqr(r.blockPosition()) <= 16
                && now >= old.at
                && now - old.at < 400)
            return old.counter != null && counters.contains(old.counter) ? old.counter : null;
        state.queue.put(r.getUUID(), new Probe(r.getUUID(), town.id(), counters, sig));
        return null;
    }

    /** Navigation is asked for a path but never started. Multiple kitchens share this bounded queue. */
    @net.neoforged.bus.api.SubscribeEvent
    public static void resolveRoutes(net.neoforged.neoforge.event.tick.LevelTickEvent.Post ev) {
        if (!(ev.getLevel() instanceof ServerLevel l)) return;
        var s = routes.get(l);
        if (s == null) return;
        if (l.getGameTime() % 1200 == 0)
            s.known.entrySet().removeIf(e -> l.getGameTime() - e.getValue().at > 1200);
        for (int n = 0; n < 2 && !s.queue.isEmpty(); n++) {
            var entry = s.queue.pollFirstEntry();
            var q = entry.getValue();
            if (!(l.getEntity(q.person) instanceof Resident r)
                    || !r.isAlive()
                    || r.isSleeping()
                    || !q.town.equals(r.getIdentity().townId())) continue;
            Set<BlockPos> loaded = new LinkedHashSet<>();
            for (var p : q.ends) if (l.hasChunkAt(p)) loaded.add(p);
            BlockPos dest = null;
            if (!loaded.isEmpty()) {
                var path = r.getNavigation().createPath(loaded, 1);
                if (path != null && path.canReach() && loaded.contains(path.getTarget()))
                    dest = path.getTarget();
            }
            s.known.put(q.person, new Route(r.blockPosition(), q.signature, l.getGameTime(), dest));
        }
    }

    private static Index census(ServerLevel l, Town t) {
        var cache = indexes.computeIfAbsent(l, x -> new HashMap<>());
        if (cache.size() > 1)
            cache.entrySet().removeIf(e -> l.getGameTime() - e.getValue().tick > 1200);
        var old = cache.get(t.id());
        if (old != null && l.getGameTime() >= old.tick && l.getGameTime() - old.tick < 80)
            return old;
        Map<TownZone, BlockPos> zones = new LinkedHashMap<>();
        t.zones(TownWandMode.DINING).stream()
                .sorted(Comparator.comparing(TownZone::id))
                .forEach(
                        z -> {
                            var p = KitchenLedger.outputs(l, t, z);
                            if (!p.isEmpty()) zones.put(z, p.getFirst());
                        });
        Map<BlockPos, TownZone> lookup = new HashMap<>();
        zones.forEach((z, p) -> lookup.putIfAbsent(p, z));
        Set<BlockPos> ends = Set.copyOf(lookup.keySet());
        Map<UUID, List<Resident>> guests = new HashMap<>();
        List<Resident> cooks = new ArrayList<>();
        for (var m : TownResidentDirectory.get(l).residents(t.id())) {
            if (!(l.getEntity(m.id()) instanceof Resident r)
                    || !r.isAlive()
                    || !t.id().equals(r.getIdentity().townId())
                    || !t.contains(r.blockPosition())) continue;
            if (r.getIdentity().profession() == ProfessionType.CHEF) cooks.add(r);
            if (r.getStatus().hungerMissing() <= 0 || r.isSleeping() || r.isPassenger()) continue;
            TownZone best = lookup.get(reachable(l, t, r, ends));
            if (best != null) guests.computeIfAbsent(best.id(), x -> new ArrayList<>()).add(r);
        }
        var idx = new Index(l.getGameTime(), guests, cooks);
        cache.put(t.id(), idx);
        return idx;
    }

    private static final Map<ServerLevel, Map<UUID, Long>> waits = new WeakHashMap<>();

    /** Keep a batch with its original restaurant. Otherwise choose the longest uncovered waiting demand. */
    public static void rotate(ServerLevel l, Town t, Resident chef) {
        var n = chef.getPersistentData();
        if (n.contains("Chef_slot")
                || n.contains("Chef_prep")
                || n.contains("Chef_batch")
                || !n.contains("Chef_zones")) return;
        var list = n.getCompound("Chef_zones");
        if (list.isEmpty()) {
            n.remove("Chef_zone");
            return;
        }
        TownZone best = null;
        long oldest = Long.MAX_VALUE;
        var clock = waits.computeIfAbsent(l, k -> new HashMap<>());
        for (var z : t.zones(TownWandMode.DINING)) {
            if (!list.getBoolean(z.id().toString()) || KitchenLedger.outputs(l, t, z).isEmpty())
                continue;
            var check = count(l, t, z);
            if (check.deficit() == 0) {
                clock.remove(z.id());
                continue;
            }
            long since = clock.computeIfAbsent(z.id(), k -> l.getGameTime());
            if (since < oldest
                    || (since == oldest && (best == null || z.id().compareTo(best.id()) < 0))) {
                best = z;
                oldest = since;
            }
        }
        if (best != null) n.putUUID("Chef_zone", best.id());
        else if (!n.hasUUID("Chef_zone") || !list.getBoolean(n.getUUID("Chef_zone").toString()))
            for (var z : t.zones(TownWandMode.DINING))
                if (list.getBoolean(z.id().toString())) {
                    n.putUUID("Chef_zone", z.id());
                    break;
                }
    }

    private record Pressure(boolean urgent, int clear, long time) {}

    private static final Map<ServerLevel, Map<UUID, Pressure>> history = new WeakHashMap<>();

    public record Count(
            List<Resident> guests,
            int stocked,
            int committed,
            int baseline,
            int deficit,
            boolean urgent) {
        public int covered(ItemStack food) {
            int c = 0;
            for (var r : guests)
                if (MealStock.rank(r, food, HungerSystem.allowOverflow(r)) < 6000) c++;
            return c;
        }

        public int score(ItemStack food, boolean favorites) {
            int likes = 0, eligible = 0;
            long longest = 0;
            for (var r : guests) {
                int rank = MealStock.rank(r, food, HungerSystem.allowOverflow(r));
                if (rank >= MealStock.FUTURE_ONLY || rank >= 6000) continue;
                eligible++;
                if (FoodPreferenceIndex.likes(r, food)) {
                    likes++;
                    long last = r.getPersistentData().getLong("Kitchen_lastFav");
                    longest =
                            Math.max(
                                    longest,
                                    last == 0
                                            ? 7 * 24000L
                                            : Math.min(
                                                    7 * 24000L,
                                                    Math.max(0L, r.level().getGameTime() - last)));
                }
            }
            if (eligible == 0) return Integer.MIN_VALUE;
            return eligible
                    + (favorites ? 16 : 3) * likes
                    + (int) (longest / 24000L) * (favorites ? 3 : 1);
        }
    }

    public static Count count(ServerLevel l, Town t, TownZone z) {
        var index = census(l, t);
        var guests =
                index.guests.getOrDefault(z.id(), List.of()).stream()
                        .filter(
                                r ->
                                        r.isAlive()
                                                && !r.isRemoved()
                                                && l.getEntity(r.getUUID()) == r
                                                && t.id().equals(r.getIdentity().townId())
                                                && t.contains(r.blockPosition())
                                                && r.getStatus().hungerMissing() > 0)
                        .toList();
        int existing = 0, committed = 0;
        Set<Long> devices = new HashSet<>(), pantries = new HashSet<>();
        for (var pos : KitchenLedger.outputs(l, t, z)) {
            var b = KitchenLedger.counterBox(l, t, pos);
            if (b != null)
                for (int i = 0; i < b.getContainerSize(); i++) {
                    var s = b.getItem(i);
                    if (ChefProducts.edible(s)
                            && (guests.isEmpty()
                                    || guests.stream()
                                            .anyMatch(
                                                    r ->
                                                            MealStock.rank(
                                                                            r,
                                                                            s,
                                                                            HungerSystem
                                                                                    .allowOverflow(
                                                                                            r))
                                                                    < 6000)))
                        existing += s.getCount();
                }
        }
        for (var chef : index.cooks) {
            if (chef.isRemoved()
                    || chef.getIdentity().profession() != ProfessionType.CHEF
                    || l.getEntity(chef.getUUID()) != chef
                    || !t.id().equals(chef.getIdentity().townId())) continue;
            var n = chef.getPersistentData();
            if (!n.hasUUID("Chef_zone") || !z.id().equals(n.getUUID("Chef_zone"))) continue;
            if (n.contains("Chef_input") && pantries.add(n.getLong("Chef_input")))
                committed +=
                        KitchenHandoff.staged(l, t, BlockPos.of(n.getLong("Chef_input")), z.id());
            int kind = n.getInt("Chef_kind");
            if (n.contains("Chef_slot") && (kind == 3 || kind == 5)) {
                int i = n.getInt("Chef_slot") - 1;
                if (i >= 0 && i < chef.getInventory().getContainerSize()) {
                    var cargo = chef.getInventory().getItem(i);
                    if (!cargo.isEmpty()
                            && n.getString("Chef_item").equals(ChefProducts.key(cargo))
                            && (!n.contains("Chef_sample") || ItemStack.isSameItemSameComponents(
                                    cargo, ItemStack.parseOptional(l.registryAccess(), n.getCompound("Chef_sample"))))) {
                        committed += cargo.getCount();
                    }
                }
            }
            if (n.contains("Chef_prep")) committed += Math.max(1, n.getInt("Chef_yield"));
            String heat = n.contains("Chef_heat") ? "Chef_heat" : "Chef_station";
            if (n.contains(heat)) {
                var p = BlockPos.of(n.getLong(heat));
                if (l.hasChunkAt(p)
                        && l.getBlockEntity(p) instanceof AbstractFurnaceBlockEntity f
                        && f.getPersistentData().hasUUID("BmfChef")
                        && chef.getUUID().equals(f.getPersistentData().getUUID("BmfChef"))
                        && devices.add(p.asLong())) {
                    if (ChefProducts.edible(f.getItem(2))) committed += f.getItem(2).getCount();
                    var result =
                            ChefProducts.result(
                                    l,
                                    f.getItem(0),
                                    l.getBlockState(p)
                                            .is(net.minecraft.world.level.block.Blocks.SMOKER));
                    if (ChefProducts.edible(result))
                        committed += result.getCount() * f.getItem(0).getCount();
                }
            }
        }
        var facts = KitchenLedger.settings(l, t, z);
        long day = l.getDayTime() / 24000L, recorded = facts.getLong("usedDay");
        int baseline =
                recorded == day
                        ? facts.getInt("usedPrev")
                        : recorded + 1 == day ? facts.getInt("used") : 0;
        if (guests.isEmpty()) baseline = 0;
        int gap = net(guests.size(), baseline, existing, committed);
        var state = history.computeIfAbsent(l, x -> new HashMap<>());
        var prior = state.get(z.id());
        long now = l.getGameTime();
        boolean immediate = !guests.isEmpty() && existing + committed == 0 && gap > 0;
        if (immediate) prior = new Pressure(true, 0, now);
        else if (prior == null || now < prior.time) prior = new Pressure(false, 0, now);
        else if (now - prior.time >= 80) {
            int clear = gap == 0 ? Math.min(2, prior.clear + 1) : 0;
            prior = new Pressure(prior.urgent && clear < 2, clear, now);
        }
        state.put(z.id(), prior);
        return new Count(guests, existing, committed, baseline, gap, prior.urgent);
    }

    public static int net(int immediate, int recent, int stocked, int committed) {
        return Math.max(0, Math.max(immediate, recent) - stocked - committed);
    }

    /** In favorites mode, one minimal trial is enough until the standing portion actually leaves. */
    public static boolean untouched(ServerLevel l, Town t, TownZone z, ItemStack item) {
        var n = KitchenLedger.settings(l, t, z).getCompound("Trials");
        String k = ChefProducts.key(item);
        if (!n.contains(k)) return false;
        int have = 0;
        for (var p : KitchenLedger.outputs(l, t, z)) {
            var b = KitchenLedger.counterBox(l, t, p);
            if (b != null) have += WorkshopInventory.count(b, item.getItem());
        }
        return have > 0 && have >= n.getInt(k);
    }

    public static void served(ServerLevel l, Town t, TownZone z, ItemStack food) {
        if (z == null) return;
        var cfg = KitchenLedger.settings(l, t, z);
        if (KitchenLedger.policy(cfg) != KitchenLedger.Policy.FAVORITES) return;
        var records = cfg.getCompound("Trials");
        int have = 0;
        for (var p : KitchenLedger.outputs(l, t, z)) {
            var b = KitchenLedger.counterBox(l, t, p);
            if (b != null) have += WorkshopInventory.count(b, food.getItem());
        }
        if (have > 0) records.putInt(ChefProducts.key(food), have);
        cfg.put("Trials", records);
        KitchenLedger.write(l, t, z, cfg);
    }

    @net.neoforged.bus.api.SubscribeEvent
    public static void unload(net.neoforged.neoforge.event.level.LevelEvent.Unload e) {
        if (e.getLevel() instanceof ServerLevel l) {
            indexes.remove(l);
            waits.remove(l);
            history.remove(l);
            routes.remove(l);
        }
    }

    public static void finished(
            ServerLevel l, Town t, TownZone zone, Resident eater, boolean liked) {
        if (t == null || zone == null || !t.id().equals(eater.getIdentity().townId())) return;
        var cfg = KitchenLedger.settings(l, t, zone);
        long day = l.getDayTime() / 24000L;
        long prev = cfg.getLong("usedDay");
        if (prev != day) {
            cfg.putInt("usedPrev", prev + 1 == day ? cfg.getInt("used") : 0);
            cfg.putInt("used", 0);
            cfg.putLong("usedDay", day);
        }
        cfg.putInt("used", cfg.getInt("used") + 1);
        KitchenLedger.write(l, t, zone, cfg);
        if (liked) eater.getPersistentData().putLong("Kitchen_lastFav", l.getGameTime());
    }
}
