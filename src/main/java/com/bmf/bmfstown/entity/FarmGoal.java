package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.entity.profile.*;
import com.bmf.bmfstown.town.*;
import com.bmf.bmfstown.config.Speeds;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.*;
import net.minecraft.world.item.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.animal.*;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.phys.AABB;
import net.minecraft.sounds.SoundSource;
import java.util.*;

public final class FarmGoal extends Goal {
    private final Resident r;
    private long retry;
    private int ticks, index;
    private TownZone z;
    private Town t;
    private BlockPos target;
    private Entity animal;
    private FarmCrops.Crop crop;
    private Item input;
    private Item product;
    private String action = "";
    private TownProduction.Order order;
    private boolean done;
    private static final Map<ServerLevel, Map<Object, java.lang.ref.WeakReference<FarmGoal>>>
            taken = new WeakHashMap<>();
    private static final Map<ServerLevel, Long> cleaned = new WeakHashMap<>();
    private Object lock;
    private long revision;
    private TownZone destination;
    private boolean onePass;
    private String blocker = "wait";

    private void note(String k) {
        if (blocker.equals("wait")) blocker = k;
    }

    private Component reason() {
        return Component.translatable("gui.bmfstown.farm." + blocker);
    }

    private FarmRepairs.Loss damage;

    private int issued(Item i) {
        if (i == null) return 0;
        var key = BuiltInRegistries.ITEM.getKey(i).toString();
        return Math.min(
                FarmPlan.count(r.getInventory(), i), plan().getCompound("Inputs").getInt(key));
    }

    private void markInput(Item i, int delta) {
        var p = plan();
        var tag = p.getCompound("Inputs");
        var k = BuiltInRegistries.ITEM.getKey(i).toString();
        int n = Math.max(0, tag.getInt(k) + delta);
        if (n == 0) tag.remove(k);
        else tag.putInt(k, n);
        p.put("Inputs", tag);
    }

    private boolean repairs(ServerLevel l, CompoundTag p, Container box) {
        var ledger = FarmRepairs.get(l);
        var loss = ledger.next(z.id());
        if (loss == null
                || !z.contains(loss.soil().above())
                || !FarmPlan.allowed(p, loss.crop().name())
                || !ledger.safe(l, loss)) return false;
        Item missing = null;
        if (issued(loss.crop().seed) < 1) missing = loss.crop().seed;
        else if (!loss.harvested() && !hasHoe(r.getInventory())) {
            for (int i = 0; i < box.getContainerSize(); i++)
                if (box.getItem(i).getItem() instanceof HoeItem) {
                    missing = box.getItem(i).getItem();
                    break;
                }
            if (missing == null) {
                note("need_hoe");
                return false;
            }
        }
        if (missing != null) {
            if (FarmPlan.slot(box, missing) < 0
                    || !FarmCrops.fits(r.getInventory(), List.of(new ItemStack(missing)))) {
                note("need_seed");
                return false;
            }
            action = "fetch";
            input = missing;
            target = BlockPos.of(p.getLong("Box"));
            return true;
        }
        if (!claim(loss.soil())) return false;
        action = "repair";
        damage = loss;
        target = loss.soil();
        return true;
    }

    private static boolean hasHoe(Container c) {
        for (int i = 0; i < c.getContainerSize(); i++)
            if (c.getItem(i).getItem() instanceof HoeItem) return true;
        return false;
    }

    private boolean escorting() {
        return action.equals("transfer") || action.equals("return");
    }

    private boolean roamingAllowed(Animal a, TownZone home) {
        if (a.isBaby() || FarmPlan.protectedAnimal(a) || !t.contains(a.blockPosition()))
            return false;
        var m = a.getPersistentData();
        return m.hasUUID("FarmTown")
                && m.hasUUID("FarmZone")
                && t.id().equals(m.getUUID("FarmTown"))
                && home.id().equals(m.getUUID("FarmZone"));
    }

    private boolean escort(Animal a, TownZone to, String act) {
        if (!pick(a, act, null, null)) return false;
        destination = to;
        return true;
    }

    private BlockPos escortPos;

    private void moveAnimal() {
        if (!(animal instanceof Animal a)
                || destination == null
                || a.getType() != pastureType(plan())
                || !roamingAllowed(a, z)
                || !t.zones(TownWandMode.PASTURE).contains(destination)) {
            done = true;
            return;
        }
        if (action.equals("transfer")
                && (!plan().hasUUID("Dest")
                        || !destination.id().equals(plan().getUUID("Dest"))
                        || plan().getInt("MoveLeft") < 1)) {
            done = true;
            return;
        }
        if (destination.contains(a.blockPosition()) && destination.contains(r.blockPosition())) {
            if (action.equals("transfer")) {
                a.getPersistentData().putUUID("FarmZone", destination.id());
                plan().putInt("MoveLeft", Math.max(0, plan().getInt("MoveLeft") - 1));
                plan().getCompound("Roster").remove(a.getUUID().toString());
            }
            done = true;
            return;
        }
        if (a.distanceToSqr(r) > 36) {
            var n = NavOps.approach(r, a.blockPosition(), 2.8, Speeds.normal());
            if (n == NavOps.Nav.STUCK) done = true;
            return;
        }
        if (escortPos == null) {
            var mid =
                    new BlockPos(
                            (destination.min().getX() + destination.max().getX()) / 2,
                            (destination.min().getY() + destination.max().getY()) / 2,
                            (destination.min().getZ() + destination.max().getZ()) / 2);
            if (!level().hasChunkAt(mid)) {
                done = true;
                return;
            }
            escortPos =
                    NavOps.findStandable(
                            level(),
                            mid,
                            4,
                            destination.min().getY(),
                            destination.max().getY(),
                            null,
                            destination::contains);
            if (escortPos == null) {
                done = true;
                return;
            }
        }
        if (r.tickCount % 10 == 0 || r.getNavigation().isDone()) {
            r.getNavigation()
                    .moveTo(
                            escortPos.getX() + .5,
                            escortPos.getY(),
                            escortPos.getZ() + .5,
                            Speeds.normal());
            if (!a.getNavigation().moveTo(r, Speeds.normal())
                    && !destination.contains(a.blockPosition())) done = true;
            if (destination.contains(r.blockPosition()))
                a.getNavigation()
                        .moveTo(
                                escortPos.getX() + .5,
                                escortPos.getY(),
                                escortPos.getZ() + .5,
                                Speeds.normal());
        }
    }

    public FarmGoal(Resident r) {
        this.r = r;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    private ServerLevel level() {
        return (ServerLevel) r.level();
    }

    private boolean duty() {
        if (r.getProfession() != ProfessionType.FARMER
                || r.isSleeping()
                || !r.getJobState().workerEnabled()
                || !com.bmf.bmfstown.calendar.TownCalendar.get(level()).isWorkday(level())
                || r.localDutyBlocked()
                || r.isForaging()
                || r.getTarget() != null) return false;
        int[] w = r.workWindow();
        long d = Math.floorMod(level().getDayTime(), 24000);
        return w[0] <= w[1] ? d >= w[0] && d < w[1] : d >= w[0] || d < w[1];
    }

    private CompoundTag plan() {
        return FarmPlan.plan(r, z.id());
    }

    private boolean claim(Object k) {
        var m = taken.computeIfAbsent(level(), l -> new HashMap<>());
        long now = level().getGameTime();
        if (now - cleaned.getOrDefault(level(), now - 600L) >= 600) {
            m.values()
                    .removeIf(
                            ref -> {
                                var g = ref.get();
                                return g == null || g.r.isRemoved() || !g.r.isAlive();
                            });
            cleaned.put(level(), now);
        }
        var ref = m.get(k);
        var o = ref == null ? null : ref.get();
        if (o != null && o.r.isAlive() && !o.r.isRemoved()) return false;
        lock = k;
        m.put(k, new java.lang.ref.WeakReference<>(this));
        return true;
    }

    public boolean requiresUpdateEveryTick() {
        return true;
    }

    public boolean canUse() {
        if (!(r.level() instanceof ServerLevel l) || r.tickCount < retry || !duty()) return false;
        retry = r.tickCount + 30;
        t = FarmPlan.town(l, r);
        if (t == null) return false;
        var zones = FarmPlan.zones(t);
        var data = TownProduction.get(l);
        var cargo = FarmPlan.root(r).getCompound("Cargo");
        order = data.assigned(t.id(), r.getUUID());
        if (order != null && !order.product().startsWith("farm|")) return false;
        done = false;
        ticks = 0;
        onePass = false;
        blocker = "wait";
        escortPos = null;
        destination = null;
        animal = null;
        crop = null;
        input = null;
        product = null;
        if (cargo.hasUUID("Zone")) {
            for (var zone : zones)
                if (zone.id().equals(cargo.getUUID("Zone"))) {
                    z = zone;
                    if (FarmPlan.box(l, t, plan()) != null) {
                        action = "deliver";
                        target = BlockPos.of(plan().getLong("Box"));
                        return true;
                    }
                } // Cargo is actual inventory; losing authorization never deletes it.
            FarmPlan.root(r).remove("Cargo");
            if (order != null) data.release(t.id(), order, r.getUUID());
            return false;
        }
        if (zones.isEmpty()) {
            WorkReasons.set(r, Component.translatable("gui.bmfstown.farm.zone_help"));
            return false;
        }
        inspectStock(false);
        if (order == null)
            order =
                    data.claim(
                            t.id(),
                            r.getUUID(),
                            r.getName().getString(),
                            o ->
                                    zones.stream().anyMatch(zone -> serves(o.product(), zone))
                                            ? Math.min(8, o.remaining())
                                            : 0);
        for (int j = 0; j < zones.size(); j++) {
            z = zones.get(Math.floorMod(index + j, zones.size()));
            var p = plan();
            if (p.getBoolean("Paused")) {
                note("paused");
                continue;
            }
            Container c = FarmPlan.box(l, t, p);
            if (c == null) {
                note("no_assignment");
                continue;
            }
            if (FarmPlan.kind(t, z).equals("field") ? field(l, p, c) : herd(l, p, c)) {
                revision = p.getLong("Rev");
                index = (index + j + 1) % zones.size();
                WorkReasons.clear(r);
                return true;
            }
        }
        if (!stockKnown) note("partial_stock");
        WorkReasons.set(r, reason());
        if (order != null) {
            data.report(order, "station", reason());
            data.release(t.id(), order, r.getUUID());
            order = null;
        }
        return false;
    }

    private boolean serves(String key, TownZone zone) {
        if (!key.startsWith("farm|")) return false;
        var p = FarmPlan.plan(r, zone.id());
        if (p.getBoolean("Paused") || FarmPlan.box(level(), t, p) == null) return false;
        if (FarmPlan.kind(t, zone).equals("field")) {
            for (var c : FarmCrops.Crop.values())
                if (FarmProducts.key(c.product).equals(key)) return FarmPlan.allowed(p, c.name());
            return false;
        }
        var type = pastureType(p);
        boolean parts = p.getBoolean("Products");
        if (type == EntityType.COW && parts && key.equals(FarmProducts.key(Items.MILK_BUCKET))
                || type == EntityType.CHICKEN && parts && key.equals(FarmProducts.key(Items.EGG)))
            return true;
        if (type == EntityType.SHEEP && parts) {
            for (var color : DyeColor.values())
                if (key.equals("farm|minecraft:" + color.getName() + "_wool")) return true;
        }
        return p.getBoolean("Meat")
                && p.getInt("Head") > 0
                && key.equals(
                        FarmProducts.key(
                                type == EntityType.COW
                                        ? Items.BEEF
                                        : type == EntityType.SHEEP
                                                ? Items.MUTTON
                                                : type == EntityType.CHICKEN
                                                        ? Items.CHICKEN
                                                        : Items.PORKCHOP));
    }

    private record Stock(long sampled, boolean known, Map<Item, Long> counts) {}

    private static final Map<ServerLevel, Map<UUID, Stock>> stockCache = new WeakHashMap<>();
    private Map<Item, Long> registeredStock = Map.of();
    private boolean stockKnown;

    private void inspectStock(boolean recheck) {
        long now = level().getGameTime();
        var byTown = stockCache.computeIfAbsent(level(), unused -> new HashMap<>());
        var snap = byTown.get(t.id());
        if (recheck || snap == null || now < snap.sampled || now - snap.sampled >= 30) {
            var counts = new HashMap<Item, Long>();
            boolean known = true;
            for (long pos : t.workshop().containers) {
                var b = BlockPos.of(pos);
                if (!t.contains(b)) continue;
                if (!level().hasChunkAt(b)) {
                    known = false;
                    continue;
                }
                if (!(level().getBlockEntity(b) instanceof Container box)) continue;
                for (int j = 0; j < box.getContainerSize(); j++) {
                    var stack = box.getItem(j);
                    if (!stack.isEmpty())
                        counts.merge(stack.getItem(), (long) stack.getCount(), Long::sum);
                }
            }
            snap = new Stock(now, known, counts);
            byTown.put(t.id(), snap);
            if (byTown.size() > 32) byTown.values().removeIf(x -> now - x.sampled() > 1200);
        }
        registeredStock = snap.counts();
        stockKnown = snap.known();
    }

    private boolean needed(Item i, Container c) {
        return order != null
                ? order.product().equals(FarmProducts.key(i))
                : stockKnown && registeredStock.getOrDefault(i, 0L) < plan().getInt("Stock");
    }

    private boolean field(ServerLevel l, CompoundTag p, Container c) {
        long dx = (long) z.max().getX() - z.min().getX() + 1,
                dy = (long) z.max().getY() - z.min().getY() + 1,
                dz = (long) z.max().getZ() - z.min().getZ() + 1;
        long size = dx * dz * dy;
        if (size <= 0) return false;
        if (repairs(l, p, c)) return true;
        FarmRound.expand(z, p);
        var queue = p.getList("Queue", 10);
        if (!queue.isEmpty()) {
            onePass = true;
            int tries = Math.min(96, queue.size());
            for (int i = 0; i < tries && !queue.isEmpty(); i++) {
                var e = queue.getCompound(0);
                var b = BlockPos.of(e.getLong("P"));
                FarmCrops.Crop c0;
                try {
                    c0 = FarmCrops.Crop.valueOf(e.getString("C"));
                } catch (IllegalArgumentException ex) {
                    queue.remove(0);
                    continue;
                }
                if (!l.hasChunkAt(b)) {
                    queue.add(queue.remove(0));
                    continue;
                }
                if (!z.contains(b)
                        || !FarmPlan.allowed(p, c0.name())
                        || !c0.mature(l.getBlockState(b))) {
                    queue.remove(0);
                    continue;
                }
                if (claim(b)) {
                    crop = c0;
                    target = b;
                    product = c0.product;
                    action = "harvest";
                    return true;
                }
                queue.add(queue.remove(0));
            }
            return false;
        }
        if (!p.getList("Sections", 10).isEmpty()) return false;
        onePass = false;
        var remembered = FarmPlants.get(l);
        for (int k = 0, n = Math.min(8, remembered.size(z.id())); k < n; k++) {
            var b = remembered.next(z.id());
            if (b == null || !z.contains(b) || !l.hasChunkAt(b)) continue;
            if (consider(l, b, p, c, remembered)) return true;
        }
        long left = size;
        long cursor = Math.floorMod(p.getLong("Cursor"), size);
        for (int i = 0; i < Math.min(96L, Math.min(size, left)); i++) {
            long n = (cursor + i) % size;
            BlockPos b = z.min().offset((int) (n % dx), (int) (n / dx / dz), (int) (n / dx % dz));
            p.putLong("Cursor", (n + 1) % size);
            if (!l.hasChunkAt(b)) continue;
            if (consider(l, b, p, c, remembered)) return true;
        }
        return false;
    }

    private boolean consider(
            ServerLevel l, BlockPos b, CompoundTag p, Container c, FarmPlants memory) {
        var s = l.getBlockState(b);
        memory.observe(z, b, s);
        for (var v : FarmCrops.Crop.values())
            if (FarmPlan.allowed(p, v.name()) && v.mature(s) && needed(v.product, c) && claim(b)) {
                target = b;
                crop = v;
                product = v.product;
                action = "harvest";
                return true;
            }
        return false;
    }

    private boolean herd(ServerLevel l, CompoundTag p, Container box) {
        var aabb = AABB.encapsulatingFullBlocks(z.min(), z.max());
        var animals =
                l.getEntitiesOfClass(
                        Animal.class, aabb, a -> z.contains(a.blockPosition()) && a.isAlive());
        if (!p.contains("Roster")) p.put("Roster", new CompoundTag());
        var roster = p.getCompound("Roster");
        for (var a : animals) {
            if (a.getType() != pastureType(p) || FarmPlan.protectedAnimal(a)) continue;
            var info = a.getPersistentData();
            if (!info.hasUUID("FarmZone")
                    && t.zones(TownWandMode.PASTURE).stream()
                                    .filter(other -> other.contains(a.blockPosition()))
                                    .count()
                            == 1) {
                info.putUUID("FarmZone", z.id());
                info.putUUID("FarmTown", t.id());
            }
            if (roamingAllowed(a, z)) roster.putBoolean(a.getUUID().toString(), true);
        }
        for (var key : new ArrayList<>(roster.getAllKeys())) {
            UUID id;
            try {
                id = UUID.fromString(key);
            } catch (IllegalArgumentException ex) {
                roster.remove(key);
                continue;
            }
            var ent = l.getEntity(id);
            if (!(ent instanceof Animal a) || a.getType() != pastureType(p)) continue;
            if (!roamingAllowed(a, z)) {
                if (!a.isAlive()
                        || a.getPersistentData().hasUUID("FarmZone")
                                && !a.getPersistentData().getUUID("FarmZone").equals(z.id()))
                    roster.remove(key);
                continue;
            }
            if (p.hasUUID("Dest") && p.getInt("MoveLeft") > 0) {
                var dest =
                        t.zones(TownWandMode.PASTURE).stream()
                                .filter(
                                        other ->
                                                !z.id().equals(other.id())
                                                        && other.id().equals(p.getUUID("Dest")))
                                .findFirst()
                                .orElse(null);
                if (dest != null && escort(a, dest, "transfer")) return true;
            }
            if (p.getBoolean("Retrieve")
                    && !z.contains(a.blockPosition())
                    && escort(a, z, "return")) return true;
        }
        if (pastureType(p) == EntityType.CHICKEN
                && p.getBoolean("Products")
                && needed(Items.EGG, box))
            for (var egg :
                    l.getEntitiesOfClass(
                            ItemEntity.class,
                            aabb,
                            e ->
                                    e.isAlive()
                                            && e.getItem().is(Items.EGG)
                                            && e.getOwner() == null
                                            && e.getAge() > 10))
                if (pick(egg, "egg", Items.EGG, null)) return true;
        var type = pastureType(p);
        long count = 0, adults = 0, allAdults = 0;
        int loving = 0, eligiblePairs = 0;
        for (var x : animals) {
            if (x.getType() != type || !FarmPlan.countsIn(x, t, z)) continue;
            count++;
            if (!x.isBaby()) allAdults++;
            if (!x.isBaby() && roamingAllowed(x, z)) {
                adults++;
                if (x.isInLove()) loving++;
                if (x.getAge() == 0 && (x.isInLove() || x.canFallInLove())) eligiblePairs++;
            }
        }
        boolean allLoaded =
                l.hasChunksAt(z.min(), z.max())
                        && animals.stream()
                                .noneMatch(x -> x.getType() == type && FarmPlan.ambiguous(x, t));
        if (!allLoaded) note("partial_herd");
        var herdRules=FarmRules.get(l);
        String herdSpecies=p.getString("Species");
        UUID continuing=herdRules.cullTarget(z.id(),herdSpecies);
        if (continuing!=null && allLoaded) {
            var e=l.getEntity(continuing);
            if (!(e instanceof Animal a) || !a.isAlive() || !z.contains(a.blockPosition())
                    || a.getType()!=type || !roamingAllowed(a,z)) {
                herdRules.cullTarget(z.id(),herdSpecies,null);
                continuing=null;
            }
        }
        for (var a : animals) {
            if (FarmPlan.protectedAnimal(a)
                    || a.isBaby()
                    || !a.getType().equals(pastureType(p))
                    || !roamingAllowed(a, z)) continue;
            if (p.getBoolean("Products") && a instanceof Sheep sheep && sheep.readyForShearing()) {
                Item wool =
                        BuiltInRegistries.ITEM.get(
                                ResourceLocation.withDefaultNamespace(
                                        sheep.getColor().getName() + "_wool"));
                if (needed(wool, box) && setup(a, "shear", wool, Items.SHEARS, box)) return true;
            }
            if (p.getBoolean("Products")
                    && a.getType() == EntityType.COW
                    && needed(Items.MILK_BUCKET, box)
                    && setup(a, "milk", Items.MILK_BUCKET, Items.BUCKET, box)) return true;
            if (!allLoaded) continue;
            if (p.getBoolean("Tend")
                    && (order == null
                            || meat(a) != null && order.product().equals(FarmProducts.key(meat(a))))
                    && breedLimit(p, a, box) > count
                    && a.canFallInLove()
                    && a.getAge() == 0) {
                if (loving >= 2) continue;
                if (eligiblePairs < 2) {
                    note("pair");
                    continue;
                }
                boolean hasFood = false;
                for (String key : plan().getCompound("Inputs").getAllKeys()) {
                    var food = BuiltInRegistries.ITEM.get(ResourceLocation.parse(key));
                    if (issued(food) > 0
                            && a.isFood(food.getDefaultInstance())
                            && setup(a, "feed", null, food, box)) return true;
                }
                for (int i = 0; i < box.getContainerSize(); i++) {
                    var food = box.getItem(i);
                    if (!food.isEmpty() && a.isFood(food)) {
                        hasFood = true;
                        if (setup(a, "feed", null, food.getItem(), box)) return true;
                    }
                }
                if (!hasFood) note("need_feed");
            }
            Item meat = meat(a);
            if (meat != null
                    && p.getBoolean("Meat")
                    && p.getInt("Head") > 0
                    && count > p.getInt("Head")
                    && adults > 2
                    && allAdults > p.getInt("Head")
                    && (continuing==null || continuing.equals(a.getUUID()))
                    && needed(meat, box)
                    && pick(a, "cull", meat, null)) {
                herdRules.cullTarget(z.id(),herdSpecies,a.getUUID());
                return true;
            }
        }
        return false;
    }

    public static EntityType<?> pastureType(CompoundTag p) {
        return switch (p.getString("Species")) {
            case "cow" -> EntityType.COW;
            case "sheep" -> EntityType.SHEEP;
            case "chicken" -> EntityType.CHICKEN;
            case "pig" -> EntityType.PIG;
            default -> null;
        };
    }

    static Item meat(Animal a) {
        return a.getType() == EntityType.COW
                ? Items.BEEF
                : a.getType() == EntityType.PIG
                        ? Items.PORKCHOP
                        : a.getType() == EntityType.CHICKEN
                                ? Items.CHICKEN
                                : a.getType() == EntityType.SHEEP ? Items.MUTTON : null;
    }

    private long breedLimit(CompoundTag p, Animal a, Container box) {
        long head = p.getInt("Head");
        Item m = meat(a);
        return head >= 2 && p.getBoolean("Meat") && m != null && needed(m, box) ? head + 1 : head;
    }

    private boolean setup(Animal a, String act, Item out, Item in, Container box) {
        if ((in == Items.SHEARS ? FarmPlan.slot(r.getInventory(), in) >= 0 : issued(in) > 0))
            return pick(a, act, out, in);
        if (FarmPlan.slot(box, in) < 0
                || !FarmCrops.fits(r.getInventory(), List.of(new ItemStack(in)))) return false;
        input = in;
        action = "fetch";
        target = BlockPos.of(plan().getLong("Box"));
        return true;
    }

    private boolean pick(Entity a, String act, Item out, Item in) {
        if (!claim(a.getUUID())) return false;
        animal = a;
        target = a.blockPosition();
        action = act;
        product = out;
        input = in;
        return true;
    }

    public boolean canContinueToUse() {
        return !done
                && duty()
                && t == FarmPlan.town(level(), r)
                && FarmPlan.zones(t).contains(z)
                && (action.equals("deliver") || revision == plan().getLong("Rev"))
                && FarmPlan.box(level(), t, plan()) != null
                && (animal == null
                        || animal.isAlive() && (escorting() || z.contains(animal.blockPosition())));
    }

    public void tick() {
        if (!canContinueToUse()) {
            WorkIcon.FARMING.set(r, false);
            done = true;
            return;
        }
        var box = FarmPlan.box(level(), t, plan());
        if (box == null) {
            WorkIcon.FARMING.set(r, false);
            done = true;
            return;
        }
        if (escorting()) {
            WorkIcon.FARMING.set(r, false);
            moveAnimal();
            return;
        }
        if (animal != null) target = animal.blockPosition();
        if (!level().hasChunkAt(target)) {
            done = true;
            return;
        }
        var nav = NavOps.approach(r, target, 2.95, Speeds.normal());
        if (nav == NavOps.Nav.STUCK) {
            WorkReasons.set(r, Component.translatable("gui.bmfstown.farm.unreachable"));
            done = true;
            return;
        }
        if (nav != NavOps.Nav.ARRIVED) {
            WorkIcon.FARMING.set(r, false);
            ticks = 0;
            return;
        }
        if (animal != null) r.getLookControl().setLookAt(animal);
        else
            r.getLookControl()
                    .setLookAt(target.getX() + .5, target.getY() + .5, target.getZ() + .5);
        if (action.equals("feed") || action.equals("cull")
                ? !validAnimalWork(box)
                : !validAction(box)) {
            done = true;
            return;
        }
        WorkIcon.FARMING.set(r, true);
        HungerSystem.worked(r);
        if (++ticks
                < ResidentEfficiency.timed(24, ResidentEfficiency.work(r, ProfessionType.FARMER)))
            return;
        if (order == null && !onePass && (product != null || action.equals("feed")))
            inspectStock(true);
        if (!validAction(box)) {
            done = true;
            return;
        }
        var inv = r.getInventory();
        List<ItemStack> out = new ArrayList<>();
        boolean success = false;
        switch (action) {
            case "deliver" -> {
                deliver(box);
                done = true;
                return;
            }
            case "fetch" -> {
                int slot = FarmPlan.slot(box, input);
                if (slot >= 0) {
                    var one = box.removeItem(slot, 1);
                    var left = inv.addItem(one);
                    if (!left.isEmpty()) {
                        if (FarmCrops.insert(box, left) == 0) r.spawnAtLocation(left);
                    } else markInput(input, 1);
                    box.setChanged();
                }
                done = true;
                return;
            }
            case "repair" -> {
                success = FarmRepairs.get(level()).restore(level(), r, damage, inv);
                if (success) markInput(damage.crop().seed, -1);
            }
            case "harvest" -> out.addAll(FarmCrops.harvest(level(), r, target, crop, inv, z.id()));
            case "egg" -> {
                var egg = (ItemEntity) animal;
                if (FarmCrops.fits(inv, List.of(egg.getItem()))) {
                    out.add(egg.getItem().copy());
                    egg.discard();
                }
            }
            case "milk" -> {
                if (FarmCrops.fits(inv, List.of(new ItemStack(Items.MILK_BUCKET)))) {
                    inv.removeItem(FarmPlan.slot(inv, input), 1);
                    markInput(input, -1);
                    out.add(new ItemStack(Items.MILK_BUCKET));
                    r.playSound(net.minecraft.sounds.SoundEvents.COW_MILK, 1, 1);
                }
            }
            case "feed" -> {
                var a = (Animal) animal;
                inv.removeItem(FarmPlan.slot(inv, input), 1);
                markInput(input, -1);
                a.setInLove(null);
                success = a.isInLove();
            }
            case "shear", "cull" -> {
                var a = (Animal) animal;
                if (a.captureDrops() != null) {
                    done = true;
                    return;
                }
                if (!FarmCrops.fits(box, List.of(new ItemStack(product)))
                        || !FarmCrops.fits(inv, List.of(new ItemStack(product)))) {
                    done = true;
                    return;
                }
                if (action.equals("cull")) {
                    var packed = FarmDeathYield.collect(r, a);
                    if (!a.isAlive()) FarmRules.get(level()).cullTarget(z.id(),plan().getString("Species"),null);
                    if (!packed.isEmpty()) {
                        recordCargo(packed);
                        success = true;
                    }
                } else {
                    var captured = new ArrayList<ItemEntity>();
                    a.captureDrops(captured);
                    try {
                        ((Sheep) a).shear(SoundSource.NEUTRAL);
                        var tool = inv.getItem(FarmPlan.slot(inv, input));
                        tool.hurtAndBreak(1, level(), null, it -> {});
                        inv.setChanged();
                    } finally {
                        a.captureDrops(null);
                        for (var e : captured) if (!e.getItem().isEmpty()) out.add(e.getItem().copy());
                    }
                }
            }
        }
        if (!out.isEmpty()) {
            if (onePass && crop != null)
                plan().getList("Queue", 10)
                        .removeIf(e -> ((CompoundTag) e).getLong("P") == target.asLong());
            carry(out);
            success = true;
        }
        if (success && !(action.equals("repair") && damage.harvested())) {
            r.addSkillXp(
                    ProfessionType.FARMER.mainSkill(),
                    com.bmf.bmfstown.config.Config.CRAFT_XP_PER_ITEM.get());
            com.bmf.bmfstown.book.KnowledgeWork.completed(r, ProfessionType.FARMER);
        }
        done = true;
    }

    /** Invalidate interrupted animal work immediately; count the whole herd only at completion. */
    private boolean validAnimalWork(Container box) {
        if (!(animal instanceof Animal a) || !a.isAlive() || a.isBaby()
                || !roamingAllowed(a, z) || a.getType() != pastureType(plan())) return false;
        if (order != null && (!order.open() || order.reserved(r.getUUID()) <= 0
                || TownProduction.get(level()).assigned(t.id(), r.getUUID()) != order)) return false;
        if (action.equals("feed")) {
            return plan().getBoolean("Tend") && a.getAge() == 0 && a.canFallInLove()
                    && input != null && issued(input) > 0;
        }
        return plan().getBoolean("Meat") && plan().getInt("Head") > 0
                && product != null && needed(product, box);
    }

    private boolean validAction(Container box) {
        var inv = r.getInventory();
        var p = plan();
        if (action.equals("deliver")) return true;
        if (action.equals("repair"))
            return damage != null
                    && FarmPlan.allowed(p, damage.crop().name())
                    && FarmRepairs.get(level()).safe(level(), damage)
                    && (damage.harvested() || hasHoe(inv))
                    && issued(damage.crop().seed) > 0;
        if (action.equals("fetch")) return FarmPlan.slot(box, input) >= 0;
        if (!onePass
                && order != null
                && (!order.open()
                        || order.reserved(r.getUUID()) <= 0
                        || TownProduction.get(level()).assigned(t.id(), r.getUUID()) != order))
            return false;
        if (product != null && !onePass && !needed(product, box)) return false;
        if (action.equals("harvest"))
            return FarmPlan.allowed(p, crop.name())
                    && crop.mature(level().getBlockState(target))
                    && FarmCrops.fits(box, List.of(new ItemStack(product)));
        if (action.equals("egg"))
            return p.getBoolean("Products") && ((ItemEntity) animal).getItem().is(Items.EGG);
        if (!(animal instanceof Animal a)
                || a.isBaby()
                || !roamingAllowed(a, z)
                || a.getType() != pastureType(p)
                || input != null
                        && (FarmPlan.slot(inv, input) < 0
                                || input != Items.SHEARS && issued(input) <= 0)) return false;
        if (action.equals("milk") || action.equals("shear"))
            return p.getBoolean("Products")
                    && (action.equals("milk") || ((Sheep) a).readyForShearing());
        if (!level().hasChunksAt(z.min(), z.max())) return false;
        var all =
                level().getEntitiesOfClass(
                                Animal.class,
                                AABB.encapsulatingFullBlocks(z.min(), z.max()),
                                x ->
                                        x.isAlive()
                                                && x.getType() == a.getType()
                                                && z.contains(x.blockPosition()));
        if (all.stream().anyMatch(x -> FarmPlan.ambiguous(x, t))) return false;
        all.removeIf(x -> !FarmPlan.countsIn(x, t, z));
        return action.equals("feed")
                ? p.getBoolean("Tend")
                        && all.size() < breedLimit(p, a, box)
                        && a.getAge() == 0
                        && a.canFallInLove()
                        && all.stream().filter(Animal::isInLove).count() < 2
                : action.equals("cull")
                        && p.getBoolean("Meat")
                        && p.getInt("Head") > 0
                        && all.size() > p.getInt("Head")
                        && all.stream().filter(x -> !x.isBaby()).count() > p.getInt("Head")
                        && all.stream().filter(x -> !x.isBaby() && roamingAllowed(x, z)).count()
                                > 2;
    }

    private void carry(List<ItemStack> stacks) {
        var packed = new ArrayList<ItemStack>();
        for (var s : stacks) {
            var left = r.getInventory().addItem(s.copy());
            int n = s.getCount() - left.getCount();
            if (n > 0) packed.add(s.copyWithCount(n));
            if (!left.isEmpty()) r.spawnAtLocation(left);
        }
        if (!packed.isEmpty()) recordCargo(packed);
    }

    private void recordCargo(List<ItemStack> packed) {
        CompoundTag cargo = new CompoundTag(), counts = new CompoundTag();
        var items = new ListTag();
        for (var stack : packed) {
            String k = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            counts.putInt(k, counts.getInt(k) + stack.getCount());
            items.add(stack.save(level().registryAccess()));
        }
        cargo.putUUID("Zone", z.id());
        cargo.put("Stacks", items);
        if (order != null) {
            cargo.putUUID("Order", order.id());
            TownProduction.get(level())
                    .stage(
                            order,
                            r.getUUID(),
                            Math.min(
                                    order.remaining(),
                                    counts.getInt(order.product().substring(5))));
        }
        FarmPlan.root(r).put("Cargo", cargo);
    }

    private void deliver(Container box) {
        var cargo = FarmPlan.root(r).getCompound("Cargo");
        var items = cargo.getList("Stacks", 10);
        var inv = r.getInventory();
        int credited = 0;
        boolean full = false;
        for (int j = items.size() - 1; j >= 0; j--) {
            ItemStack promised =
                    ItemStack.parseOptional(level().registryAccess(), items.getCompound(j));
            int need = promised.getCount(), available = 0;
            for (int i = 0; i < inv.getContainerSize() && need > 0; i++) {
                var slot = inv.getItem(i);
                if (!ItemStack.isSameItemSameComponents(slot, promised)) continue;
                int offered = Math.min(need, slot.getCount());
                available += offered;
                var take = slot.copyWithCount(offered);
                int n = FarmCrops.insert(box, take);
                if (n < offered) full = true;
                if (n == 0) continue;
                inv.removeItem(i, n);
                need -= n;
                if (order != null
                        && cargo.hasUUID("Order")
                        && order.id().equals(cargo.getUUID("Order"))
                        && order.product().equals(FarmProducts.key(promised.getItem())))
                    credited += n;
            }
            if (need > 0 && available > 0 && full)
                items.set(j, promised.copyWithCount(need).save(level().registryAccess()));
            else items.remove(j);
        }
        if (order != null && credited > 0)
            TownProduction.get(level())
                    .deliver(order, r.getUUID(), Math.min(credited, order.remaining()));
        if (items.isEmpty()) FarmPlan.root(r).remove("Cargo");
        if (stockCache.containsKey(level())) stockCache.get(level()).remove(t.id());
        if (full) {
            retry = r.tickCount + 100;
            WorkReasons.set(r, Component.translatable("gui.bmfstown.farm.full"));
        }
    }

    public void stop() {
        WorkIcon.FARMING.set(r, false);
        if (lock != null) {
            var by = taken.get(level());
            var ref = by == null ? null : by.get(lock);
            if (ref != null && ref.get() == this) by.remove(lock);
            lock = null;
        }
        r.getNavigation().stop();
        if (escorting() && animal instanceof Animal a && !a.isRemoved()) a.getNavigation().stop();
        if (order != null && !FarmPlan.root(r).contains("Cargo"))
            TownProduction.get(level()).release(t.id(), order, r.getUUID());
        order = null;
        animal = null;
        crop = null;
        ticks = 0;
    }
}
