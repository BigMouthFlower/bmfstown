package com.bmf.bmfstown.preference.food;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.SeatEntity;
import com.bmf.bmfstown.town.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.world.Container;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.*;
import java.util.*;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DiningMealTests {
    private static final String ROOM = "fireworkstests.room13x6x11";
    // Dining depends on the actual day. Other tests deliberately advance or rewind the shared
    // ServerLevel calendar, which must not simulate a time rollback during this normal-path test.
    private static final String BATCH = "livelihoodDining";
    private static long previousDayTime, previousGameTime;

    @BeforeBatch(batch = BATCH)
    public static void diningDay(net.minecraft.server.level.ServerLevel l) {
        previousDayTime = l.getDayTime();
        previousGameTime = l.getGameTime();
        l.setDayTime(previousDayTime - Math.floorMod(previousDayTime, 24000L) + 4000L);
    }

    @AfterBatch(batch = BATCH)
    public static void restoreDay(net.minecraft.server.level.ServerLevel l) {
        l.setDayTime(previousDayTime + Math.max(0L, l.getGameTime() - previousGameTime));
    }

    private record Place(Town t, TownZone z, BlockPos box, BlockPos chair, Container c) {}

    private static Place place(GameTestHelper h, boolean register) {
        var l = h.getLevel();
        for (int x = 1; x <= 8; x++)
            for (int z = 1; z <= 7; z++) {
                h.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
                for (int y = 1; y <= 4; y++) h.setBlock(new BlockPos(x, y, z), Blocks.AIR);
            }
        var a = h.absolutePos(new BlockPos(2, 1, 2));
        var b = a.offset(4, 1, 2);
        var t =
                new Town(
                        UUID.randomUUID(),
                        "Dining",
                        "test",
                        l.dimension().location().toString(),
                        a.below(),
                        b.above());
        TownSaveData.get(l).add(t);
        var z = new TownZone(UUID.randomUUID(), "tables", a, b);
        t.addZone(TownWandMode.DINING, z);
        var chair = a.offset(2, 0, 0);
        l.setBlockAndUpdate(a, Blocks.BARREL.defaultBlockState());
        l.setBlockAndUpdate(chair, Blocks.OAK_SLAB.defaultBlockState());
        t.workshop().containers.add(a.asLong());
        var c = (Container) l.getBlockEntity(a);
        c.setItem(0, new ItemStack(Items.BREAD, 2));
        if (register) {
            var n = new CompoundTag();
            n.putLong("output", a.asLong());
            KitchenLedger.write(l, t, z, n);
        }
        return new Place(t, z, a, chair, c);
    }

    private static Resident eater(GameTestHelper h, Place p) {
        return eater(h, p, new BlockPos(3, 1, 2));
    }

    private static Resident eater(GameTestHelper h, Place p, BlockPos start) {
        var r = h.spawn(ModEntities.RESIDENT.get(), start);
        r.getIdentity().setTownId(p.t.id());
        r.setInvulnerable(true);
        // Fresh GameTest spawns have not yet run gravity; the fixture supplies a real stone floor.
        r.setOnGround(true);
        // This fixture is for daily dining, not a teleport, forced movement or mandatory diet
        // trait.
        r.getTraitState().setTraitForCommand(com.bmf.bmfstown.entity.profile.TraitType.SELFLESS);
        r.getStatus().setHunger(15);
        r.getInventory().setItem(0, new ItemStack(Items.CARROT));
        var save = new CompoundTag();
        var pref = new CompoundTag();
        var ids = new ListTag();
        pref.putInt("Version", 1);
        for (var id :
                List.of(
                        "item/minecraft/bread",
                        "type/bread",
                        "ingredient/minecraft/wheat",
                        "item/minecraft/mushroom_stew")) {
            var n = new CompoundTag();
            n.putString("Id", FoodPreferenceIndex.PREFIX + id);
            n.putBoolean("Likes", true);
            ids.add(n);
        }
        pref.put("Base", ids);
        save.put("PreferenceState", pref);
        r.getPrefs().preferenceState().load(save, false);
        for (int dt : new int[] {1, 2, 4, 8, 16})
            h.runAfterDelay(
                    dt,
                    () -> {
                        if (r.isAlive())
                            org.slf4j.LoggerFactory.getLogger("BmfDiningTest")
                                    .info(
                                            "entry={} actor={} {}",
                                            p.t.id(),
                                            r.getUUID(),
                                            state(p, r));
                    });
        return r;
    }

    private static Object field(Object a, String key) {
        try {
            var f = a.getClass().getDeclaredField(key);
            f.setAccessible(true);
            return f.get(a);
        } catch (ReflectiveOperationException e) {
            return "?";
        }
    }

    private static String state(Place p, Resident r) {
        var l = (net.minecraft.server.level.ServerLevel) r.level();
        return "tick="
                + r.tickCount
                + ", ground="
                + r.onGround()
                + ", dayTick="
                + (l.getDayTime() % 24000L)
                + ", difficulty="
                + l.getDifficulty()
                + ", mount="
                + (r.getVehicle() == null ? "none" : r.getVehicle().getType())
                + ", foreign="
                + r.getIdentity().isForeignVisitor()
                + ", clerk="
                + r.getBookkeeperFindTarget()
                + ", duty="
                + com.bmf.bmfstown.entity.WarriorDuty.mobilized(r)
                + ", sleepState="
                + field(r, "sleepState")
                + ", forage="
                + field(r, "forageState")
                + ", selectPhase="
                + field(r.diningMeal(), "phase")
                + ", nextScan="
                + field(r.diningMeal(), "retry")
                + ", gt="
                + l.getGameTime()
                + ", cooldown="
                + field(r, "eatCooldown")
                + ", airborneY="
                + r.getY()
                + ", hazard="
                + r.getTarget()
                + ", shelterGoal="
                + field(r, "shelterGoal")
                + ", target="
                + (r.getNavigation().getPath() == null
                        ? "none"
                        : r.getNavigation().getPath().getTarget())
                + ", distBox="
                + Math.round(Math.sqrt(p.box.distToCenterSqr(r.position())) * 10) / 10.0
                + ", hunger="
                + r.getStatus().hunger()
                + ", hp="
                + r.getHealth()
                + "/"
                + r.getMaxHealth()
                + ", threat="
                + r.isUnderThreat()
                + ", sleep="
                + r.isSleeping()
                + ", policy="
                + r.getWorkMode()
                + ", town="
                + (r.boundTown() == p.t)
                + ", likes="
                + FoodPreferenceIndex.likes(r, new ItemStack(Items.BREAD))
                + ", rank="
                + MealStock.rank(r, new ItemStack(Items.BREAD), false)
                + ", counter="
                + KitchenLedger.outputs(l, p.t, p.z)
                + ", usableSeat="
                + SeatEntity.usableFurniture(r, p.chair)
                + ", active="
                + r.diningMeal().active()
                + ", seated="
                + r.diningMeal().seated()
                + ", using="
                + r.getUseItem()
                + ", stock="
                + p.c.getItem(0)
                + ", pack="
                + r.getInventory().getItem(0)
                + "/"
                + r.getInventory().getItem(1);
    }

    @GameTest(batch = BATCH, template = ROOM, timeoutTicks = 240)
    public static void seatAndOneServingBeforePackedRation(GameTestHelper h) {
        var p = place(h, true);
        var r = eater(h, p);
        r.getStatus().setHunger(20);
        h.startSequence()
                .thenWaitUntil(
                        () -> {
                            if (!settled(r))
                                throw new GameTestAssertException(
                                        "waiting for settled resident: " + state(p, r));
                        })
                .thenExecute(() -> r.getStatus().setHunger(15))
                .thenWaitUntil(
                        () -> {
                            if (!(r.getVehicle() instanceof SeatEntity)
                                    || !r.isUsingItem()
                                    || !r.getUseItem().is(Items.BREAD))
                                throw new GameTestAssertException(
                                        "waiting for actual seated bread bite: " + state(p, r));
                            h.assertTrue(
                                    p.c.getItem(0).getCount() == 1,
                                    "one serving removed, not a supply stack");
                        })
                .thenWaitUntil(
                        () -> {
                            if (r.getStatus().hunger() != 20)
                                throw new GameTestAssertException("waiting for food settlement");
                        })
                .thenExecute(
                        () -> {
                            h.assertTrue(
                                    !r.isPassenger()
                                            && r.getInventory().getItem(0).is(Items.CARROT)
                                            && p.c.getItem(0).getCount() == 1,
                                    "released seat; existing ration and second serving untouched");
                            r.discard();
                        })
                .thenSucceed();
    }

    @GameTest(batch = BATCH, template = ROOM)
    public static void registeringAndUnregisteringCounterDoesNotConsumeFood(GameTestHelper h) {
        var p = place(h, false);
        var r = eater(h, p);
        var l = h.getLevel();
        h.assertFalse(
                DiningMeal.serving(l, p.t, p.box), "unregistered cabinet is not a serving counter");
        h.assertFalse(
                r.diningMeal().handle(r, true), "old dining zone must not steal resident routine");
        var n = new CompoundTag();
        n.putLong("output", p.box.asLong());
        KitchenLedger.write(l, p.t, p.z, n);
        h.assertTrue(
                DiningMeal.serving(l, p.t, p.box),
                "registered cabinet excluded from ordinary stocking");
        p.t.workshop().containers.remove(p.box.asLong());
        h.assertFalse(
                DiningMeal.serving(l, p.t, p.box),
                "explicit supply assignment alone cannot register a private container");
        p.t.workshop().containers.add(p.box.asLong());
        KitchenLedger.write(l, p.t, p.z, new CompoundTag());
        h.assertFalse(DiningMeal.serving(l, p.t, p.box), "removed counter released immediately");
        h.assertTrue(p.c.getItem(0).getCount() == 2, "policy edits do not move items");
        r.discard();
        h.succeed();
    }

    @GameTest(batch = BATCH, template = ROOM, timeoutTicks = 220)
    public static void removedSeatBeforePickupNeverChargesCounter(GameTestHelper h) {
        var p = place(h, true);
        var r = eater(h, p);
        h.assertTrue(
                r.diningMeal().handle(r, true), "availability can claim but must not take food");
        var l = h.getLevel();
        l.setBlockAndUpdate(p.chair, Blocks.AIR.defaultBlockState());
        h.startSequence()
                .thenWaitUntil(
                        () -> {
                            if (r.getStatus().hunger() == 15)
                                throw new GameTestAssertException(
                                        "waiting for ordinary ration fallback");
                            h.assertTrue(
                                    p.c.getItem(0).getCount() == 2,
                                    "seat removed before collection: no serving debit");
                            h.assertFalse(r.isPassenger(), "no phantom chair");
                            r.discard();
                        })
                .thenSucceed();
    }

    @GameTest(batch = BATCH, template = ROOM, timeoutTicks = 200)
    public static void playerTakesLastServingBeforeCollection(GameTestHelper h) {
        var p = place(h, true);
        var r = eater(h, p);
        h.assertTrue(
                r.diningMeal().handle(r, true), "availability can reserve but cannot own the food");
        h.assertTrue(
                DiningMeal.reservedAt(h.getLevel(), p.box, new ItemStack(Items.BREAD)) == 1,
                "one pending portion, until actual pickup");
        h.assertTrue(
                DiningMeal.reservedAt(h.getLevel(), p.box, new ItemStack(Items.CARROT)) == 0,
                "other foods are not reserved");
        var removed = p.c.removeItem(0, 2);
        p.c.setChanged();
        h.startSequence()
                .thenWaitUntil(
                        () -> {
                            if (r.getStatus().hunger() == 15)
                                throw new GameTestAssertException(
                                        "waiting for carried ration: " + state(p, r));
                            h.assertTrue(
                                    DiningMeal.reservedAt(
                                                    h.getLevel(), p.box, new ItemStack(Items.BREAD))
                                            == 0,
                                    "cancelled claim released");
                            h.assertTrue(
                                    removed.getCount() == 2
                                            && p.c.getItem(0).isEmpty()
                                            && r.getInventory().getItem(1).isEmpty()
                                            && !r.isPassenger(),
                                    "player retained all portions, no extra copy or phantom dinner");
                            r.discard();
                        })
                .thenSucceed();
    }

    @GameTest(batch = BATCH, template = ROOM, timeoutTicks = 240)
    public static void firstGravityTickIsNotEvidenceOfAnUnreachableDiningRoom(GameTestHelper h) {
        var p = place(h, true);
        var r = eater(h, p);
        r.setPos(r.getX(), r.getY() + 0.15, r.getZ());
        r.setOnGround(false);
        h.startSequence()
                .thenWaitUntil(
                        () -> {
                            if (!r.diningMeal().seated()
                                    || !r.isUsingItem()
                                    || !r.getUseItem().is(Items.BREAD))
                                throw new GameTestAssertException(
                                        "waiting for landing and a real meal: " + state(p, r));
                        })
                .thenWaitUntil(
                        () -> {
                            if (r.getStatus().hunger() != 20)
                                throw new GameTestAssertException("waiting for actual consumption");
                            h.assertTrue(
                                    p.c.getItem(0).getCount() == 1
                                            && r.getInventory().getItem(0).is(Items.CARROT),
                                    "after a short real fall, packed ration remains intact");
                            r.discard();
                        })
                .thenSucceed();
    }

    @GameTest(batch = BATCH, template = ROOM, timeoutTicks = 220)
    public static void emptyPackAndEmptyStomachCanEatActualCounterMeal(GameTestHelper h) {
        var p = place(h, true);
        var r = eater(h, p);
        r.getInventory().clearContent();
        r.getStatus().setHunger(0);
        h.startSequence()
                .thenWaitUntil(
                        () -> {
                            if (!r.isUsingItem() || !r.getUseItem().is(Items.BREAD))
                                throw new GameTestAssertException(
                                        "the empty pack must not mask real nearby food: "
                                                + state(p, r));
                        })
                .thenWaitUntil(
                        () -> {
                            if (r.getStatus().hunger() < 5)
                                throw new GameTestAssertException(
                                        "waiting for actual food: " + state(p, r));
                            h.assertTrue(
                                    p.c.getItem(0).getCount() == 1,
                                    "standby rations not drained even when empty");
                            r.discard();
                        })
                .thenSucceed();
    }

    @GameTest(batch = BATCH, template = ROOM, timeoutTicks = 220)
    public static void injuredDinerUsesCarriedRationInsteadOfDetour(GameTestHelper h) {
        var p = place(h, true);
        var r = eater(h, p);
        r.setHealth(r.getMaxHealth() - 2);
        h.startSequence()
                .thenWaitUntil(
                        () -> {
                            if (!r.isUsingItem() || !r.getUseItem().is(Items.CARROT))
                                throw new GameTestAssertException(
                                        "waiting for real urgent packed carrot: " + state(p, r));
                            h.assertTrue(
                                    !r.isPassenger() && p.c.getItem(0).getCount() == 2,
                                    "injury prioritizes food in hand, no counter debit");
                            r.discard();
                        })
                .thenSucceed();
    }

    @GameTest(batch = BATCH, template = ROOM, timeoutTicks = 360)
    public static void mushroomStewReturnsRealBowlAtCounter(GameTestHelper h) {
        var base = place(h, true);
        var p = new Place(base.t, base.z, base.box, base.box.east(4), base.c);
        var r = eater(h, p);
        r.getStatus().setHunger(20);
        // Real client restaurant put the seat beyond hand reach of the counter. Returning now needs
        // a second genuine walk.
        h.getLevel().setBlockAndUpdate(base.chair, Blocks.AIR.defaultBlockState());
        h.getLevel().setBlockAndUpdate(p.chair, Blocks.OAK_SLAB.defaultBlockState());
        p.c.setItem(0, new ItemStack(Items.MUSHROOM_STEW));
        p.c.setChanged();
        // Start with a physically grounded, awake diner. Never pre-book a chair before the first
        // gravity tick.
        h.startSequence()
                .thenWaitUntil(
                        () -> {
                            if (!settled(r))
                                throw new GameTestAssertException(
                                        "waiting for grounded diner: " + state(p, r));
                        })
                .thenExecute(
                        () -> {
                            r.getStatus().setHunger(14);
                            h.assertTrue(
                                    FoodPreferenceIndex.likes(r, p.c.getItem(0))
                                            && MealStock.rank(r, p.c.getItem(0), false) < 6000,
                                    "fixture must actually like and need stew: " + state(p, r));
                        })
                .thenWaitUntil(
                        () -> {
                            if (!r.diningMeal().seated()
                                    || !r.isUsingItem()
                                    || !r.getUseItem().is(Items.MUSHROOM_STEW))
                                throw new GameTestAssertException(
                                        "waiting for real seated stew: " + state(p, r));
                            h.assertTrue(p.c.isEmpty(), "no bowl credited before eating");
                        })
                .thenWaitUntil(
                        () -> {
                            if (r.getStatus().hunger() != 20 || p.c.countItem(Items.BOWL) != 1)
                                throw new GameTestAssertException(
                                        "waiting for returned bowl: " + state(p, r));
                            h.assertTrue(
                                    !r.isPassenger()
                                            && r.getInventory().countItem(Items.BOWL) == 0
                                            && r.getInventory().getItem(0).is(Items.CARROT),
                                    "same vessel moved once; personal ration intact");
                            r.discard();
                        })
                .thenSucceed();
    }

    @GameTest(batch = BATCH, template = ROOM, timeoutTicks = 1940)
    public static void fullCounterNeverDestroysReturnedDish(GameTestHelper h) {
        var base = place(h, true);
        var p = new Place(base.t, base.z, base.box, base.box.east(4), base.c);
        var r = eater(h, p);
        r.getStatus().setHunger(20);
        // Real client restaurant put the seat beyond hand reach of the counter. Returning now needs
        // a second genuine walk.
        h.getLevel().setBlockAndUpdate(base.chair, Blocks.AIR.defaultBlockState());
        h.getLevel().setBlockAndUpdate(p.chair, Blocks.OAK_SLAB.defaultBlockState());
        p.c.setItem(0, new ItemStack(Items.MUSHROOM_STEW));
        p.c.setChanged();
        // Start with a physically grounded, awake diner. Never pre-book a chair before the first
        // gravity tick.
        h.startSequence()
                .thenWaitUntil(
                        () -> {
                            if (!settled(r))
                                throw new GameTestAssertException(
                                        "waiting for grounded diner: " + state(p, r));
                        })
                .thenExecute(
                        () -> {
                            r.getStatus().setHunger(14);
                            h.assertTrue(
                                    FoodPreferenceIndex.likes(r, p.c.getItem(0))
                                            && MealStock.rank(r, p.c.getItem(0), false) < 6000,
                                    "fixture must actually like and need stew: " + state(p, r));
                        })
                .thenWaitUntil(
                        () -> {
                            if (!r.diningMeal().seated() || !r.isUsingItem())
                                throw new GameTestAssertException(
                                        "waiting for real seated pickup: " + state(p, r));
                        })
                .thenExecute(
                        () -> {
                            for (int i = 0; i < p.c.getContainerSize(); i++)
                                p.c.setItem(i, new ItemStack(Items.COBBLESTONE, 64));
                            p.c.setChanged();
                        })
                .thenWaitUntil(
                        () -> {
                            if (r.getStatus().hunger() != 20 || r.diningMeal().engaged())
                                throw new GameTestAssertException(
                                        "waiting for real return attempt");
                            h.assertTrue(
                                    p.c.countItem(Items.BOWL) == 0
                                            && r.getInventory().countItem(Items.BOWL) == 1,
                                    "one real bowl remains with resident if cabinet full");
                            h.assertTrue(
                                    p.c.countItem(Items.COBBLESTONE) == 64 * p.c.getContainerSize(),
                                    "existing stock unchanged");
                            var q = (Map<?,?>)field(field(r.diningMeal(),"vessels"),"receipts");
                            if (q.isEmpty() || (int)field(q.values().iterator().next(),"failures")==0)
                                throw new GameTestAssertException("full cabinet has not yet blocked a real return attempt");
                        })
                .thenExecute(()->r.setNoAi(true))
                .thenIdle(1240)
                .thenExecute(()->{
                    // Hold AI between two genuine actions, not extra world-time or an injected success.
                    r.setNoAi(false);
                    p.c.setItem(1, ItemStack.EMPTY);
                    p.c.setChanged();
                })
                .thenWaitUntil(() -> {
                    if (p.c.countItem(Items.BOWL) != 1)
                        throw new GameTestAssertException("cabinet freed but real bowl not returned: " + state(p,r));
                    h.assertTrue(r.getInventory().countItem(Items.BOWL) == 0, "only existing bowl moved");
                    r.discard();
                })
                .thenSucceed();
    }

    @GameTest(batch = BATCH, template = ROOM, timeoutTicks = 520)
    public static void twoRealMealsKeepTwoSeparateDebts(GameTestHelper h) {
        var p = place(h,true);
        var r = eater(h,p);
        r.getStatus().setHunger(20);
        var inv = r.getInventory();
        inv.setItem(6,new ItemStack(Items.BOWL,7));
        for (int i=0; i<p.c.getContainerSize(); i++) p.c.setItem(i,new ItemStack(Items.STONE,64));
        p.c.setItem(0,new ItemStack(Items.MUSHROOM_STEW));
        var seq=h.startSequence().thenWaitUntil(()->{
            if (!settled(r)) throw new GameTestAssertException("awaiting first meal setup");
        });
        for (int i=0;i<2;i++) {
            int eaten=i+1;
            if (i==1) seq.thenWaitUntil(()->{
                if (!settled(r) || (int)field(r,"eatCooldown")>0 || h.getLevel().getGameTime()<(long)field(r.diningMeal(),"retry"))
                    throw new GameTestAssertException("waiting for normal interval before a second meal");
            });
            seq.thenExecute(()->{
                p.c.setItem(0,new ItemStack(Items.MUSHROOM_STEW)); r.getStatus().setHunger(14);
            }).thenWaitUntil(()->{
                if (!r.diningMeal().seated() || !r.isUsingItem())
                    throw new GameTestAssertException("waiting for real soup "+eaten+": "+state(p,r));
            }).thenExecute(()->p.c.setItem(0,new ItemStack(Items.STONE,64)))
              .thenWaitUntil(()->{
                if (r.getStatus().hunger()!=20 || inv.countItem(Items.BOWL)!=7+eaten)
                    throw new GameTestAssertException("waiting for finished soup "+eaten);
            });
        }
        seq.thenExecute(()->{
            var n=r.saveWithoutId(new CompoundTag());
            h.assertTrue(n.getList("DiningVesselReturns",Tag.TAG_COMPOUND).size()==2, "both real claims saved");
            r.load(n);
            h.assertTrue(inv.getItem(6).getCount()==7,"same private stock after reload");
            p.c.setItem(0, ItemStack.EMPTY);
        }).thenWaitUntil(()->{
            if (p.c.countItem(Items.BOWL)!=2) throw new GameTestAssertException("both bowls due: "+state(p,r));
            h.assertTrue(inv.getItem(6).getCount()==7 && inv.countItem(Items.BOWL)==7,
                    "only individual counter dishes returned, no private stock");
            r.discard();
        }).thenSucceed();
    }

    @GameTest(batch = BATCH, template = ROOM)
    public static void deferredVesselsNeverClaimPrivateReplacements(GameTestHelper h) {
        // Unit-level custody counterexample: pass actual inventory through the same return and NBT pathways.
        var p = place(h,true);
        var r = eater(h,p);
        r.setNoAi(true);
        var inv=r.getInventory();
        var tracked=new VesselReturns();
        var actual=new ItemStack(Items.BOWL);
        inv.setItem(3,actual); tracked.track(r,p.t.id(),p.z.id(),p.box,3,actual);
        r.setHealth(r.getMaxHealth()-3);
        h.assertFalse(tracked.tick(r,true),"injury does not own the routine");
        h.assertTrue(tracked.pending()&&!tracked.walking(),"suspended duty remains");
        var n=new CompoundTag();
        tracked.save(r,n);
        var restored=new VesselReturns();
        restored.load(r,n); h.assertTrue(restored.pending(),"actual occupied slot survives reload");
        var moved=inv.removeItemNoUpdate(3);
        inv.setItem(8,moved);
        inv.setItem(3,new ItemStack(Items.BOWL));
        r.setHealth(r.getMaxHealth());
        restored.tick(r,true);
        h.assertFalse(restored.pending(),"equal private substitute is not the borrowed vessel");
        h.assertTrue(inv.countItem(Items.BOWL)==2 && p.c.countItem(Items.BOWL)==0,"neither vessel was touched");
        // Mixing is legal; once someone removes a portion we cannot prove which bowl is left.
        tracked.track(r,p.t.id(),p.z.id(),p.box,8,moved);
        moved.grow(2); tracked.inventoryChanged(r);
        inv.removeItem(8,1); tracked.inventoryChanged(r);
        h.assertFalse(tracked.pending(),"partial withdrawal from a mixed stack cancels the ambiguous claim");
        h.assertTrue(inv.countItem(Items.BOWL)==3 && p.c.countItem(Items.BOWL)==0,"no substitution");
        var clean=new CompoundTag();
        tracked.save(r,clean);
        h.assertFalse(clean.contains("DiningVesselReturns"),"cannot resurrect stale receipt during entity save");
        r.discard();h.succeed();
    }

    @GameTest(batch = BATCH, template = ROOM)
    public static void withdrawnDiningCounterCancelsOnlyTheReceipt(GameTestHelper h) {
        var p=place(h,true);var r=eater(h,p); r.setNoAi(true);
        var q = new VesselReturns();var actual=new ItemStack(Items.GLASS_BOTTLE);
        r.getInventory().setItem(3,actual);q.track(r,p.t.id(),p.z.id(),p.box,3,actual);
        KitchenLedger.write(h.getLevel(),p.t,p.z,new CompoundTag());
        q.tick(r,true);
        h.assertFalse(q.pending(),"withdrawn counter no longer receives this vessel");
        h.assertTrue(r.getInventory().getItem(3)==actual && p.c.countItem(Items.GLASS_BOTTLE)==0,
                "revocation, not confiscation");
        var removed = new VesselReturns();
        var n=new CompoundTag(); n.putLong("output",p.box.asLong()); KitchenLedger.write(h.getLevel(),p.t,p.z,n);
        removed.track(r,p.t.id(),p.z.id(),p.box,3,actual);
        p.t.zonesForWrite(TownWandMode.DINING).remove(p.z);
        removed.tick(r,true);
        h.assertFalse(removed.pending(),"removed zone invalidates original authority");
        var otherTown = new VesselReturns();
        p.t.addZone(TownWandMode.DINING,p.z);
        otherTown.track(r,p.t.id(),p.z.id(),p.box,3,actual);
        r.getIdentity().setTownId(UUID.randomUUID());otherTown.tick(r,true);
        h.assertFalse(otherTown.pending(),"old town no longer authorized");
        h.assertTrue(r.getInventory().getItem(3)==actual,"no cross-town delivery");
        r.discard();h.succeed();
    }

    private static boolean settled(Resident r) {
        return r.tickCount >= 4
                && r.onGround()
                && !r.isPassenger()
                && !r.isSleeping()
                && !r.isUnderThreat()
                && "AWAKE".equals(String.valueOf(field(r, "sleepState")));
    }

    @GameTest(batch = BATCH, template = ROOM, timeoutTicks = 300)
    public static void twoSeatedMealsCreditOnceAfterBothSwallow(GameTestHelper h) {
        var p = place(h, true);
        var l = h.getLevel();
        var facing = net.minecraft.world.level.block.StairBlock.FACING;
        l.setBlockAndUpdate(
                p.chair,
                Blocks.OAK_STAIRS
                        .defaultBlockState()
                        .setValue(facing, net.minecraft.core.Direction.NORTH));
        l.setBlockAndUpdate(
                p.chair.south(2),
                Blocks.OAK_STAIRS
                        .defaultBlockState()
                        .setValue(facing, net.minecraft.core.Direction.SOUTH));
        var a = eater(h, p);
        var b = eater(h, p, new BlockPos(3, 1, 3));
        var bonds = com.bmf.bmfstown.chronicle.Friendships.get(l);
        long mealDay = Math.floorDiv(l.getDayTime(), 24000L);
        bonds.record(l, a, b, mealDay - 1L);
        a.getStatus().setHunger(20);
        b.getStatus().setHunger(20);
        h.startSequence()
                .thenWaitUntil(
                        () -> {
                            if (!settled(a) || !settled(b))
                                throw new GameTestAssertException(
                                        "waiting for physically settled residents: "
                                                + state(p, a)
                                                + "; "
                                                + state(p, b));
                        })
                .thenExecute(
                        () -> {
                            a.getStatus().setHunger(15);
                            b.getStatus().setHunger(15);
                        })
                .thenWaitUntil(
                        () -> {
                            if (!(a.getVehicle() instanceof SeatEntity)
                                    || !(b.getVehicle() instanceof SeatEntity)
                                    || !a.isUsingItem()
                                    || !b.isUsingItem())
                                throw new GameTestAssertException(
                                        "waiting for diners: " + state(p, a) + "; " + state(p, b));
                            var ca = (BlockPos) field(a.diningMeal(), "chair");
                            var cb = (BlockPos) field(b.diningMeal(), "chair");
                            if (!a.blockPosition().equals(ca)
                                    || !b.blockPosition().equals(cb)
                                    || !a.hasLineOfSight(b)
                                    || !SeatEntity.canConverse(a, b))
                                throw new GameTestAssertException(
                                        "wait for physically seated, facing and visible diners: "
                                                + state(p, a)
                                                + " / "
                                                + state(p, b));
                            h.assertTrue(
                                    Math.floorDiv(l.getDayTime(), 24000L) == mealDay,
                                    "unchanged calendar during normal meal");
                            h.assertFalse(
                                    a.getVehicle() == b.getVehicle(),
                                    "separate chairs, separate portions");
                            h.assertTrue(
                                    p.c.getItem(0).isEmpty(), "exactly two counter servings taken");
                            var before = bonds.bond(a.getUUID(), b.getUUID());
                            h.assertTrue(
                                    before != null && before.jointDays() == 0,
                                    "neither pickup nor biting is a completed shared activity");
                        })
                .thenWaitUntil(
                        () -> {
                            if (a.getStatus().hunger() != 20 || b.getStatus().hunger() != 20)
                                throw new GameTestAssertException(
                                        "both meals must actually finish");
                            var bond = bonds.bond(a.getUUID(), b.getUUID());
                            if (bond == null || bond.jointDays() != 1)
                                throw new GameTestAssertException(
                                        "expected one joint meal day after both real bites; initialDay="
                                                + mealDay
                                                + ", nowDay="
                                                + Math.floorDiv(l.getDayTime(), 24000L)
                                                + ", bond="
                                                + bond
                                                + ", actual="
                                                + state(p, a)
                                                + " / "
                                                + state(p, b));
                        })
                .thenExecute(
                        () -> {
                            h.assertTrue(
                                    a.getInventory().getItem(0).is(Items.CARROT)
                                            && b.getInventory().getItem(0).is(Items.CARROT),
                                    "both personal rations intact");
                            a.discard();
                            b.discard();
                        })
                .thenSucceed();
    }

    @GameTest(batch = BATCH, template = ROOM, timeoutTicks = 320)
    public static void interruptOneDinerNoSharedMealDay(GameTestHelper h) {
        var p = place(h, true);
        var l = h.getLevel();
        var facing = net.minecraft.world.level.block.StairBlock.FACING;
        l.setBlockAndUpdate(
                p.chair,
                Blocks.OAK_STAIRS
                        .defaultBlockState()
                        .setValue(facing, net.minecraft.core.Direction.NORTH));
        l.setBlockAndUpdate(
                p.chair.south(2),
                Blocks.OAK_STAIRS
                        .defaultBlockState()
                        .setValue(facing, net.minecraft.core.Direction.SOUTH));
        var a = eater(h, p);
        var b = eater(h, p, new BlockPos(3, 1, 3));
        var bonds = com.bmf.bmfstown.chronicle.Friendships.get(l);
        bonds.record(l, a, b, Math.floorDiv(l.getDayTime(), 24000L) - 1L);
        a.getStatus().setHunger(20);
        b.getStatus().setHunger(20);
        h.startSequence()
                .thenWaitUntil(
                        () -> {
                            if (!settled(a) || !settled(b))
                                throw new GameTestAssertException(
                                        "waiting for physically settled residents: "
                                                + state(p, a)
                                                + "; "
                                                + state(p, b));
                        })
                .thenExecute(
                        () -> {
                            a.getStatus().setHunger(15);
                            b.getStatus().setHunger(15);
                        })
                .thenWaitUntil(
                        () -> {
                            if (!a.diningMeal().seated()
                                    || !b.diningMeal().seated()
                                    || !a.isUsingItem()
                                    || !b.isUsingItem())
                                throw new GameTestAssertException("waiting for actual overlap");
                        })
                .thenExecute(
                        () -> {
                            // A real seat disappears during the other resident's bite; it is no
                            // longer a shared seated completion.
                            BlockPos lost =
                                    b.distanceToSqr(p.chair.getCenter())
                                                    < b.distanceToSqr(p.chair.south(2).getCenter())
                                            ? p.chair
                                            : p.chair.south(2);
                            l.setBlockAndUpdate(lost, Blocks.AIR.defaultBlockState());
                        })
                .thenWaitUntil(
                        () -> {
                            if (a.getStatus().hunger() != 20 || b.getStatus().hunger() != 20)
                                throw new GameTestAssertException(
                                        "waiting for real nutrition, not an injected completion");
                            var bond = bonds.bond(a.getUUID(), b.getUUID());
                            h.assertTrue(
                                    bond != null && bond.jointDays() == 0,
                                    "two paid portions are not automatically a joint meal");
                            h.assertTrue(p.c.isEmpty(), "seat loss never debits either meal twice");
                            a.discard();
                            b.discard();
                        })
                .thenSucceed();
    }

    @GameTest(batch = BATCH, template = ROOM)
    public static void differentFloorAndDistantSeatsNotSameTable(GameTestHelper h) {
        var a = BlockPos.ZERO;
        h.assertTrue(
                DiningMeal.neighbors(a, a.east()) && DiningMeal.neighbors(a, a.north(2)),
                "next to or across table");
        h.assertFalse(
                DiningMeal.neighbors(a, a.above())
                        || DiningMeal.neighbors(a, a)
                        || DiningMeal.neighbors(a, a.east(3))
                        || DiningMeal.neighbors(a, a.east().south()),
                "floor, same seat, distant or diagonal");
        h.succeed();
    }
}
