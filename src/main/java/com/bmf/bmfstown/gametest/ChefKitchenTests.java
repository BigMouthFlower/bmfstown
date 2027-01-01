package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.*;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.town.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.*;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.neoforge.gametest.*;
import java.util.*;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ChefKitchenTests {
    private static final String ROOM = "alchemyflowtests.multi13x4x11";

    @GameTest(template = ROOM)
    public static void equivalentSlotsCannotDoubleCountMissingUnits(GameTestHelper h) {
        var c = new SimpleContainer(2);
        var wheat = Ingredient.of(Items.WHEAT);
        c.setItem(0, new ItemStack(Items.WHEAT, 2));
        var needs = List.of(wheat, wheat, wheat);
        h.assertTrue(
                KitchenRecipes.select(c, needs) == null,
                "Two wheat cannot make a three-wheat loaf");
        c.setItem(1, new ItemStack(Items.WHEAT));
        var chosen = KitchenRecipes.select(c, needs);
        h.assertTrue(
                chosen != null
                        && chosen.length == 3
                        && Arrays.stream(chosen).filter(x -> x == 0).count() == 2
                        && Arrays.stream(chosen).filter(x -> x == 1).count() == 1,
                "All three real units must be used once; identical wheat may be assigned in any order");
        c.setItem(0, Items.CARROT.getDefaultInstance());
        c.setItem(1, Items.POTATO.getDefaultInstance());
        h.assertTrue(
                Arrays.equals(
                        new int[] {1, 0},
                        KitchenRecipes.select(
                                c,
                                List.of(
                                        Ingredient.of(Items.CARROT, Items.POTATO),
                                        Ingredient.of(Items.CARROT)))),
                "Overlapping ingredient tags must find a valid assignment");
        h.assertTrue(
                KitchenDemand.net(4, 0, 1, 1) == 2 && KitchenDemand.net(8, 0, 6, 3) == 0,
                "Existing/in-flight portions must be counted only once");
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void idleChefAndDuplicateLaborClaimsMatchRealExhaustion(GameTestHelper h) {
        var r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(4, 1, 5));
        r.getIdentity().setProfession(ProfessionType.CHEF);
        r.setNoAi(true);
        var food = r.getStatus().nutrition();
        food.setExhaustion(0);
        var cfg = com.bmf.bmfstown.config.Config.WORK_EXHAUSTION;
        double normal = cfg.get();
        h.runAfterDelay(
                6,
                () -> {
                    h.assertTrue(
                            !r.getStatus().save().contains("LastNutritionWork"),
                            "Standing without a task cannot accrue work");
                    float initial = food.getExhaustionLevel();
                    com.bmf.bmfstown.entity.profile.HungerSystem.worked(r);
                    float first = food.getExhaustionLevel();
                    com.bmf.bmfstown.entity.profile.HungerSystem.worked(r);
                    h.assertTrue(
                            Math.abs(first - initial - normal) < .00001
                                    && food.getExhaustionLevel() == first,
                            "A genuine labor tick is counted once");
                    BmfTown.LOGGER.info(
                            "[KitchenLabor] idleEffectiveTicks=0 chargeOne={} chargeSameTickAgain={}",
                            first - initial,
                            food.getExhaustionLevel() - first);
                });
        h.runAfterDelay(
                8,
                () -> {
                    float before = food.getExhaustionLevel();
                    try {
                        cfg.set(0D);
                        com.bmf.bmfstown.entity.profile.HungerSystem.worked(r);
                        h.assertTrue(
                                food.getExhaustionLevel() == before,
                                "Zero labor coefficient means zero work exhaustion");
                        BmfTown.LOGGER.info(
                                "[KitchenLabor] zeroCoefficientDelta={}",
                                food.getExhaustionLevel() - before);
                    } finally {
                        cfg.set(normal);
                    }
                    h.succeed();
                });
    }

    @GameTest(template = ROOM, batch = "workInteraction", timeoutTicks = 2200)
    public static void chefCarriesOneRealSalmonThroughSmokerToLunchCounter(GameTestHelper h) {
        var f = AlchemyScaffold.prepareTown(h, new BlockPos(1, 0, 1), new BlockPos(11, 0, 9), 0);
        var town = f.town();
        var l = h.getLevel();
        var stove = new BlockPos(8, 1, 7);
        var serving = new BlockPos(7, 1, 3);
        h.setBlock(stove, Blocks.SMOKER);
        h.setBlock(serving, Blocks.BARREL);
        var stoveAbs = h.absolutePos(stove);
        var dest = h.absolutePos(serving);
        var input = h.absolutePos(f.chestRel());
        town.workshop().stations.add(stoveAbs.asLong());
        town.workshop().containers.add(dest.asLong());
        var z = new TownZone(UUID.randomUUID(), "Kitchen table", dest, dest);
        town.addZone(TownWandMode.DINING, z);
        var cfg = new CompoundTag();
        cfg.putLong("output", dest.asLong());
        KitchenLedger.write(l, town, z, cfg);
        f.chest(h).setItem(0, new ItemStack(Items.SALMON));
        f.chest(h).setItem(1, new ItemStack(Items.COAL));
        var r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(4, 1, 5));
        r.getIdentity().setProfession(ProfessionType.CHEF);
        r.getIdentity().setTownId(town.id());
        r.getJobState().setWorkerEnabled(true);
        r.syncClient();
        r.getPersistentData().putUUID("Chef_zone", z.id());
        r.getPersistentData().putLong("Chef_input", input.asLong());
        r.getPersistentData().putLong("Chef_fuel", input.asLong());
        r.getPersistentData().putLong("Chef_station", stoveAbs.asLong());
        var orders = TownProduction.get(l);
        var o = orders.addAssigned(town.id(), "cook|minecraft:cooked_salmon", 1, r.getUUID());
        h.succeedWhen(
                () -> {
                    var b = WorkshopInventory.loadedContainer(l, town, dest);
                    h.assertTrue(
                            WorkshopInventory.count(b, Items.COOKED_SALMON) == 1
                                    && o.remaining() == 0,
                            "Order requires a physical cooked salmon delivered by the worker");
                    h.assertTrue(
                            f.chest(h).getItem(0).isEmpty() && f.chest(h).getItem(1).isEmpty(),
                            "Ingredient+fuel must leave registered source");
                    BmfTown.LOGGER.info(
                            "[KitchenReceipt] device=smoker consumedSalmon=1 consumedCoal=1 served={} remaining={} chef={}",
                            WorkshopInventory.count(b, Items.COOKED_SALMON),
                            o.remaining(),
                            r.getUUID());
                });
    }

    @GameTest(template = ROOM, batch = "workInteraction", timeoutTicks = 2200)
    public static void prepAndCourierMoveExactlyOneOrderThroughSharedPantry(GameTestHelper h) {
        var f = AlchemyScaffold.prepareTown(h, new BlockPos(1, 0, 1), new BlockPos(11, 0, 9), 0);
        var town = f.town();
        var l = h.getLevel();
        var stove = new BlockPos(8, 1, 7);
        var serving = new BlockPos(7, 1, 3);
        h.setBlock(stove, Blocks.SMOKER);
        h.setBlock(serving, Blocks.BARREL);
        var stoveAbs = h.absolutePos(stove);
        var dest = h.absolutePos(serving);
        var input = h.absolutePos(f.chestRel());
        town.workshop().stations.add(stoveAbs.asLong());
        town.workshop().containers.add(dest.asLong());
        var z = new TownZone(UUID.randomUUID(), "Kitchen table", dest, dest);
        town.addZone(TownWandMode.DINING, z);
        var cfg = new CompoundTag();
        cfg.putLong("output", dest.asLong());
        KitchenLedger.write(l, town, z, cfg);
        f.chest(h).setItem(0, new ItemStack(Items.SALMON));
        f.chest(h).setItem(1, new ItemStack(Items.COAL));
        var r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(4, 1, 5));
        r.getIdentity().setProfession(ProfessionType.CHEF);
        r.getIdentity().setTownId(town.id());
        r.getJobState().setWorkerEnabled(true);
        r.syncClient();
        r.getPersistentData().putUUID("Chef_zone", z.id());
        r.getPersistentData().putLong("Chef_input", input.asLong());
        r.getPersistentData().putLong("Chef_fuel", input.asLong());
        r.getPersistentData().putLong("Chef_station", stoveAbs.asLong());
        r.getPersistentData().putInt("Chef_role", 1);
        var courier = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(5, 1, 5));
        courier.getIdentity().setProfession(ProfessionType.CHEF);
        courier.getIdentity().setTownId(town.id());
        courier.getJobState().setWorkerEnabled(true);
        courier.syncClient();
        TownResidentDirectory.observe(r);
        TownResidentDirectory.observe(courier);
        var cd = courier.getPersistentData();
        cd.putInt("Chef_role", 2);
        cd.putLong("Chef_station", stoveAbs.asLong());
        cd.putLong("Chef_input", input.asLong());
        cd.putUUID("Chef_zone", z.id());
        boolean[] seen = {false, false};
        h.onEachTick(
                () -> {
                    if (KitchenHandoff.staged(l, town, input, z.id()) > 0) seen[0] = true;
                    if (cd.hasUUID("Chef_ticketOwner")
                            && r.getUUID().equals(cd.getUUID("Chef_ticketOwner"))) seen[1] = true;
                });
        var orders = TownProduction.get(l);
        var o = orders.addAssigned(town.id(), "cook|minecraft:cooked_salmon", 1, r.getUUID());
        h.succeedWhen(
                () -> {
                    var b = WorkshopInventory.loadedContainer(l, town, dest);
                    h.assertTrue(
                            WorkshopInventory.count(b, Items.COOKED_SALMON) == 1
                                    && o.remaining() == 0
                                    && seen[0]
                                    && seen[1],
                            "Order requires a physical cooked salmon delivered by the worker");
                    h.assertTrue(
                            f.chest(h).getItem(0).isEmpty() && f.chest(h).getItem(1).isEmpty(),
                            "Ingredient+fuel must leave registered source");
                    BmfTown.LOGGER.info(
                            "[KitchenReceipt] mode=prep-and-courier stagedSeen=true carrierSeen=true consumedSalmon=1 consumedCoal=1 served={} remaining={} chef={}",
                            WorkshopInventory.count(b, Items.COOKED_SALMON),
                            o.remaining(),
                            r.getUUID());
                });
    }

    @GameTest(template = ROOM)
    public static void unregisteredOldFurnaceIsNotTakenOverAndCounterStaysSeparate(
            GameTestHelper h) {
        var f = AlchemyScaffold.prepareTown(h, new BlockPos(1, 0, 1), new BlockPos(11, 0, 9), 0);
        var t = f.town();
        var l = h.getLevel();
        var p = h.absolutePos(f.chestRel());
        var z = new TownZone(UUID.randomUUID(), "dining", p, p);
        t.addZone(TownWandMode.DINING, z);
        h.assertTrue(
                KitchenLedger.outputs(l, t, z).isEmpty(),
                "Old dining zones have no implicit counter");
        var cfg = new CompoundTag();
        cfg.putLong("output", p.asLong());
        KitchenLedger.write(l, t, z, cfg);
        h.assertTrue(KitchenLedger.isServing(l, t, p), "Explicit counter is serving storage");
        h.setBlock(f.chestRel(), Blocks.SMOKER);
        h.assertTrue(
                !KitchenLedger.isServing(l, t, p) && !t.workshop().stations.contains(p.asLong()),
                "A station replacement does not grant permission");
        h.succeed();
    }

    private static int xpBefore;

    @BeforeBatch(batch = "chefZeroXp")
    public static void disableChefExperience(net.minecraft.server.level.ServerLevel l) {
        xpBefore = com.bmf.bmfstown.config.Config.CRAFT_XP_PER_ITEM.get();
        com.bmf.bmfstown.config.Config.CRAFT_XP_PER_ITEM.set(0);
    }

    @AfterBatch(batch = "chefZeroXp")
    public static void restoreChefExperience(net.minecraft.server.level.ServerLevel l) {
        com.bmf.bmfstown.config.Config.CRAFT_XP_PER_ITEM.set(xpBefore);
    }

    @GameTest(template = ROOM, batch = "chefZeroXp", timeoutTicks = 2300)
    public static void actualLoafStillFinishesWithZeroConfiguredExperience(GameTestHelper h) {
        cookDevice(h, "table", 0);
    }

    @GameTest(template = ROOM, batch = "workInteraction", timeoutTicks = 2100)
    public static void chefCraftsBreadAtRegisteredTableWithThreeRealWheat(GameTestHelper h) {
        cookDevice(h, "table");
    }

    @GameTest(template = ROOM, batch = "workInteraction", timeoutTicks = 2600)
    public static void installedPotRequiresRealHeatingAndBowl(GameTestHelper h) {
        cookDevice(h, "pot");
    }

    @GameTest(template = ROOM, batch = "workInteraction", timeoutTicks = 2200)
    public static void installedBoardRequiresRealKnifeAndConservesSecondaryDrops(GameTestHelper h) {
        cookDevice(h, "board");
    }

    @GameTest(template = ROOM, batch = "workInteraction", timeoutTicks = 2100)
    public static void expertChefUsesSameBreadRecipeAndFewerRealWorkTicks(GameTestHelper h) {
        cookDevice(h, "table", 7500);
    }

    private static void cookDevice(GameTestHelper h, String kind) {
        cookDevice(h, kind, 0);
    }

    private static void cookDevice(GameTestHelper h, String kind, int xp) {
        var l = h.getLevel();
        boolean fd = net.neoforged.fml.ModList.get().isLoaded("farmersdelight");
        if (!kind.equals("table") && !fd) {
            h.assertTrue(
                    KitchenRecipes.dishes(l).stream()
                            .noneMatch(d -> d.type().startsWith("farmersdelight:")),
                    "Vanilla-only environment must not expose FD recipes");
            BmfTown.LOGGER.info(
                    "[KitchenReceipt] device={} compat=not-installed; checked absence only", kind);
            h.succeed();
            return;
        }
        var f = AlchemyScaffold.prepareTown(h, new BlockPos(1, 0, 1), new BlockPos(11, 0, 9), 0);
        var town = f.town();
        var input = h.absolutePos(f.chestRel());
        var at = new BlockPos(6, 1, 7);
        var serving = new BlockPos(7, 1, 3);
        var dest = h.absolutePos(serving);
        var device = h.absolutePos(at);
        var registry = net.minecraft.core.registries.BuiltInRegistries.BLOCK;
        var items = net.minecraft.core.registries.BuiltInRegistries.ITEM;
        var product =
                kind.equals("table")
                        ? Items.BREAD
                        : kind.equals("pot")
                                ? Items.BEETROOT_SOUP
                                : items.get(
                                        net.minecraft.resources.ResourceLocation.parse(
                                                "farmersdelight:cooked_salmon_slice"));
        var block =
                kind.equals("table")
                        ? Blocks.CRAFTING_TABLE
                        : registry.get(
                                net.minecraft.resources.ResourceLocation.parse(
                                        "farmersdelight:"
                                                + (kind.equals("pot")
                                                        ? "cooking_pot"
                                                        : "cutting_board")));
        h.setBlock(at, block);
        h.setBlock(serving, Blocks.BARREL);
        town.workshop().stations.add(device.asLong());
        var assignedStation = device;
        if (!kind.equals("pot")) {
            var primary = new BlockPos(8, 1, 7);
            h.setBlock(primary, Blocks.SMOKER);
            assignedStation = h.absolutePos(primary);
            town.workshop().stations.add(assignedStation.asLong());
        }
        town.workshop().containers.add(dest.asLong());
        var z = new TownZone(UUID.randomUUID(), "Kitchen table", dest, dest);
        town.addZone(TownWandMode.DINING, z);
        var cfg = new CompoundTag();
        cfg.putLong("output", dest.asLong());
        KitchenLedger.write(l, town, z, cfg);
        var raw =
                kind.equals("pot")
                        ? Items.BEETROOT
                        : kind.equals("table") ? Items.WHEAT : Items.COOKED_SALMON;
        f.chest(h).setItem(0, new ItemStack(raw, kind.equals("board") ? 1 : 3));
        if (kind.equals("pot")) {
            h.runAfterDelay(
                    200,
                    () -> {
                        h.assertTrue(
                                WorkshopInventory.count(f.chest(h), raw) == 3,
                                "An unheated pot may not consume beets");
                        h.setBlock(at.below(), Blocks.CAMPFIRE);
                    });
            h.runAfterDelay(
                    360,
                    () -> {
                        h.assertTrue(
                                WorkshopInventory.count(f.chest(h), raw) == 3,
                                "Without an actual serving bowl no beets may be committed");
                        f.chest(h).setItem(1, new ItemStack(Items.BOWL));
                    });
        }
        if (kind.equals("board"))
            h.runAfterDelay(
                    220,
                    () -> {
                        h.assertTrue(
                                WorkshopInventory.count(f.chest(h), raw) == 1,
                                "Without a compatible tool the real fish remains untouched");
                        f.chest(h)
                                .setItem(
                                        1,
                                        new ItemStack(
                                                items.get(
                                                        net.minecraft.resources.ResourceLocation
                                                                .parse(
                                                                        "farmersdelight:iron_knife"))));
                    });
        var r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(4, 1, 5));
        r.getIdentity().setProfession(ProfessionType.CHEF);
        r.getIdentity().setTownId(town.id());
        r.getJobState().setWorkerEnabled(true);
        r.syncClient();
        r.getPersistentData().putUUID("Chef_zone", z.id());
        r.getPersistentData().putLong("Chef_input", input.asLong());
        r.getPersistentData().putLong("Chef_station", assignedStation.asLong());
        r.getGrowth().setSkillXp(ProfessionType.CHEF.mainSkill(), xp);
        long[] last = {Long.MIN_VALUE};
        int[] phases = new int[3];
        float[] exhaustion = {r.getStatus().nutrition().getExhaustionLevel()};
        boolean[] checking = {true};
        h.onEachTick(
                () -> {
                    if (!checking[0]) return;
                    var status = r.getStatus().save();
                    long pulse =
                            status.contains("LastNutritionWork")
                                    ? status.getLong("LastNutritionWork")
                                    : Long.MIN_VALUE;
                    float curr = r.getStatus().nutrition().getExhaustionLevel();
                    if (pulse != Long.MIN_VALUE && pulse != last[0]) {
                        last[0] = pulse;
                        var data = r.getPersistentData();
                        if (data.getBoolean("Chef_pendingPot")) phases[2]++;
                        else if (data.contains("Chef_prep")) phases[1]++;
                        else phases[0]++;
                    }
                    exhaustion[0] = curr;
                });
        var ledger = TownProduction.get(l);
        var order =
                ledger.addAssigned(
                        town.id(), ChefProducts.key(product.getDefaultInstance()), 1, r.getUUID());
        h.succeedWhen(
                () -> {
                    var b = WorkshopInventory.loadedContainer(l, town, dest);
                    h.assertTrue(
                            WorkshopInventory.count(b, product) == (kind.equals("board") ? 2 : 1)
                                    && order.remaining() == 0,
                            "Must deliver actual device output; no direct generation");
                    int xpFinal = r.getGrowth().skillXp(ProfessionType.CHEF.mainSkill());
                    int configured = com.bmf.bmfstown.config.Config.CRAFT_XP_PER_ITEM.get();
                    if (configured == 0) {
                        h.assertTrue(
                                xpFinal == xp,
                                "Zero XP setting cannot give minimum XP, even when the meal reaches the counter");
                        BmfTown.LOGGER.info(
                                "[KitchenLabor] realBatch={} realOutput={} zeroConfiguredXpDelta={}",
                                kind,
                                WorkshopInventory.count(b, product),
                                xpFinal - xp);
                    }
                    checking[0] = false;
                    if (kind.equals("table")) {
                        h.assertTrue(
                                xp == 0 ? phases[1] >= 75 : phases[1] <= 65 && phases[1] >= 20,
                                "Counting the exact same real three-wheat work cycle, novice/expert labor pulses="
                                        + phases[1]);
                    }
                    BmfTown.LOGGER.info(
                            "[KitchenLabor] device={} startingXp={} activePrepTicks={} otherActiveTicks={} pendingPotTouchTicks={} finalExhaustion={} workExhaustionPerActiveTick={}",
                            kind,
                            xp,
                            phases[1],
                            phases[0],
                            phases[2],
                            exhaustion[0],
                            com.bmf.bmfstown.config.Config.WORK_EXHAUSTION.get());
                    h.assertTrue(
                            WorkshopInventory.count(f.chest(h), raw) == 0,
                            "Raw items consumed exactly once");
                    if (kind.equals("pot"))
                        h.assertTrue(
                                WorkshopInventory.count(f.chest(h), Items.BOWL) == 0,
                                "Bowl consumed by real pot");
                    if (kind.equals("board")) {
                        var drops =
                                l.getEntitiesOfClass(
                                        net.minecraft.world.entity.item.ItemEntity.class,
                                        new net.minecraft.world.phys.AABB(device).inflate(4),
                                        e -> e.getItem().is(Items.BONE_MEAL));
                        h.assertTrue(
                                drops.size() == 1,
                                "Native board secondary output must not be deleted");
                    }
                    BmfTown.LOGGER.info(
                            "[KitchenReceipt] device={} remainingRaw={} served={} orderRemaining={} chef={}",
                            kind,
                            WorkshopInventory.count(f.chest(h), raw),
                            WorkshopInventory.count(b, product),
                            order.remaining(),
                            r.getUUID());
                });
    }

    @GameTest(template = ROOM)
    public static void canceledOrComponentSwappedFoodCannotSettleCourierReceipt(GameTestHelper h) {
        var f = AlchemyScaffold.prepareTown(h, new BlockPos(1, 0, 1), new BlockPos(11, 0, 9), 0);
        var t = f.town();
        var l = h.getLevel();
        var box = f.chest(h);
        var p = h.absolutePos(f.chestRel());
        var chef = UUID.randomUUID();
        var ledger = TownProduction.get(l);
        var o = ledger.addAssigned(t.id(), "cook|minecraft:bread", 2, chef);
        ledger.claim(t.id(), chef, "Kitchen", x -> 2);
        var original = new ItemStack(Items.BREAD, 2);
        original.set(
                net.minecraft.core.component.DataComponents.CUSTOM_NAME,
                net.minecraft.network.chat.Component.literal("Test loaf"));
        box.setItem(0, original.copy());
        KitchenHandoff.stage(l, t, p, o, chef, UUID.randomUUID(), original, 2);
        var ticket = KitchenHandoff.next(l, t, p, null);
        h.assertTrue(
                ticket != null && ticket.count() == 2 && o.remaining() == 2,
                "A staging receipt is not a sale, a delivery or another inventory");
        box.setItem(0, new ItemStack(Items.BREAD, 2));
        h.assertTrue(
                KitchenHandoff.next(l, t, p, null) == null,
                "An unrelated bread stack cannot settle the batch");
        box.setItem(0, original.copy());
        KitchenHandoff.stage(l, t, p, o, chef, UUID.randomUUID(), original, 2);
        ledger.cancel(t.id(), o.id());
        h.assertTrue(
                KitchenHandoff.next(l, t, p, null) == null && box.getItem(0).getCount() == 2,
                "Cancel must not remove real food or grant delivery");
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "workInteraction", timeoutTicks = 2100)
    public static void autonomousDeliveryOnlyMovesExistingBreadAndLeavesRawFish(GameTestHelper h) {
        var f = AlchemyScaffold.prepareTown(h, new BlockPos(1, 0, 1), new BlockPos(11, 0, 9), 0);
        var t = f.town();
        var l = h.getLevel();
        var inp = h.absolutePos(f.chestRel());
        var smoke = new BlockPos(8, 1, 7);
        var service = new BlockPos(7, 1, 3);
        var dest = h.absolutePos(service);
        var stove = h.absolutePos(smoke);
        h.setBlock(smoke, Blocks.SMOKER);
        h.setBlock(service, Blocks.BARREL);
        t.workshop().stations.add(stove.asLong());
        t.workshop().containers.add(dest.asLong());
        var zone = new TownZone(UUID.randomUUID(), "Dining", dest, dest);
        t.addZone(TownWandMode.DINING, zone);
        var cfg = new CompoundTag();
        cfg.putLong("output", dest.asLong());
        cfg.putInt("policy", KitchenLedger.Policy.DELIVERY.ordinal());
        KitchenLedger.write(l, t, zone, cfg);
        var shopper = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(7, 1, 5));
        shopper.getIdentity().setTownId(t.id());
        shopper.syncClient();
        shopper.setNoAi(true);
        shopper.getStatus().setHunger(13);
        TownResidentDirectory.observe(shopper);
        var r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(4, 1, 5));
        r.getIdentity().setProfession(ProfessionType.CHEF);
        r.getIdentity().setTownId(t.id());
        r.getJobState().setWorkerEnabled(true);
        r.syncClient();
        TownResidentDirectory.observe(r);
        r.getPersistentData().putUUID("Chef_zone", zone.id());
        r.getPersistentData().putLong("Chef_input", inp.asLong());
        r.getPersistentData().putLong("Chef_fuel", inp.asLong());
        r.getPersistentData().putLong("Chef_station", stove.asLong());
        f.chest(h).setItem(0, new ItemStack(Items.BREAD));
        f.chest(h).setItem(1, new ItemStack(Items.SALMON));
        f.chest(h).setItem(2, new ItemStack(Items.COAL));
        h.succeedWhen(
                () -> {
                    var b = WorkshopInventory.loadedContainer(l, t, dest);
                    h.assertTrue(
                            WorkshopInventory.count(b, Items.BREAD) == 1,
                            "The real ready meal must be delivered");
                    h.assertTrue(
                            WorkshopInventory.count(f.chest(h), Items.SALMON) == 1
                                    && WorkshopInventory.count(f.chest(h), Items.COAL) == 1
                                    && WorkshopInventory.count(b, Items.COOKED_SALMON) == 0,
                            "Delivery policy must not cook incidental raw fish");
                    BmfTown.LOGGER.info(
                            "[KitchenReceipt] mode=delivery readyBread=1 rawSalmon=1 coal=1");
                });
    }

    @GameTest(template = ROOM, batch = "workInteraction")
    public static void twoRestaurantsDoNotDoubleBookDinersOrCountWrongTownCargo(GameTestHelper h) {
        var f = AlchemyScaffold.prepareTown(h, new BlockPos(1, 0, 1), new BlockPos(11, 0, 9), 0);
        var t = f.town();
        var l = h.getLevel();
        TownZone[] zones = new TownZone[2];
        BlockPos[] counter = new BlockPos[2];
        for (int k = 0; k < 2; k++) {
            var at = new BlockPos(k == 0 ? 3 : 10, 1, 4);
            counter[k] = h.absolutePos(at);
            h.setBlock(at, Blocks.BARREL);
            t.workshop().containers.add(counter[k].asLong());
            zones[k] = new TownZone(UUID.randomUUID(), "Test dining " + k, counter[k], counter[k]);
            t.addZone(TownWandMode.DINING, zones[k]);
            var n = new CompoundTag();
            n.putLong("output", counter[k].asLong());
            KitchenLedger.write(l, t, zones[k], n);
        }
        for (int k = 0; k < 5; k++) {
            int x = k == 4 ? 10 : 3;
            var g = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(x, 1, 5));
            g.setNoAi(true);
            g.getIdentity().setTownId(t.id());
            g.getStatus().setHunger(12);
            TownResidentDirectory.observe(g);
        }
        var chef = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(3, 1, 6));
        chef.setNoAi(true);
        chef.getIdentity().setTownId(t.id());
        chef.getIdentity().setProfession(ProfessionType.CHEF);
        chef.getStatus().setHunger(20);
        TownResidentDirectory.observe(chef);
        var n = chef.getPersistentData();
        n.putUUID("Chef_zone", zones[0].id());
        n.putInt("Chef_slot", 1);
        n.putInt("Chef_kind", 5);
        n.putString("Chef_item", "cook|minecraft:bread");
        chef.getInventory().setItem(0, new ItemStack(Items.BREAD));
        var b = WorkshopInventory.loadedContainer(l, t, counter[0]);
        b.setItem(0, new ItemStack(Items.BREAD));
        var first = KitchenDemand.count(l, t, zones[0]);
        var other = KitchenDemand.count(l, t, zones[1]);
        h.assertTrue(
                first.guests().size() == 4
                        && first.stocked() == 1
                        && first.committed() == 1
                        && first.deficit() == 2
                        && other.guests().size() == 1
                        && other.deficit() == 1,
                "Four actual diners with one cooked portion and one shipment; got guests="
                        + first.guests().size()
                        + "/"
                        + other.guests().size()
                        + " stocked="
                        + first.stocked()
                        + " transit="
                        + first.committed()
                        + " deficits="
                        + first.deficit()
                        + "/"
                        + other.deficit());
        b.setItem(1, new ItemStack(Items.BREAD, 2));
        h.assertTrue(
                KitchenDemand.count(l, t, zones[0]).deficit() == 0, "Outside supply covers demand");
        b.removeItem(1, 1);
        h.assertTrue(
                KitchenDemand.count(l, t, zones[0]).deficit() == 1,
                "A real withdrawal opens exactly one gap");
        BmfTown.LOGGER.info(
                "[KitchenReceipt] mode=two-zones unmatched=2+1 afterPhysicalRestock=0 afterWithdrawal=1");
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void surplusReturnRequiresAnUnchangedEarlierRestaurantDelivery(GameTestHelper h) {
        var f = AlchemyScaffold.prepareTown(h, new BlockPos(1, 0, 1), new BlockPos(11, 0, 9), 0);
        var t = f.town();
        var l = h.getLevel();
        var p = h.absolutePos(f.chestRel());
        var z = new TownZone(UUID.randomUUID(), "Dinner", p, p);
        t.addZone(TownWandMode.DINING, z);
        var b = f.chest(h);
        b.setItem(0, new ItemStack(Items.BREAD, 3));
        var cfg = new CompoundTag();
        cfg.putLong("output", p.asLong());
        KitchenLedger.write(l, t, z, cfg);
        var counts = KitchenDemand.count(l, t, z);
        h.assertTrue(
                KitchenReturns.next(l, t, z, b, p, counts) < 0,
                "Player contributions have no kitchen return receipt");
        KitchenReturns.placed(l, t, z, b, b.getItem(0), 2);
        h.assertTrue(
                KitchenReturns.next(l, t, z, b, p, counts) < 0,
                "Do not carry freshly delivered meals straight back");
        cfg = KitchenLedger.settings(l, t, z);
        cfg.getCompound("CounterReceipts")
                .getCompound("cook|minecraft:bread")
                .putLong("day", Math.floorDiv(l.getDayTime(), 24000L) - 1);
        KitchenLedger.write(l, t, z, cfg);
        h.assertTrue(
                KitchenReturns.next(l, t, z, b, p, counts) == 0,
                "Only observed surplus from a previous day is eligible");
        b.removeItem(0, 1);
        h.assertTrue(
                KitchenReturns.next(l, t, z, b, p, KitchenDemand.count(l, t, z)) < 0,
                "A changed pantry invalidates the old return receipt rather than taking replacement goods");
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void secondHalfOfServiceChestCannotAlsoBeARawSourceOrAnotherRestaurant(
            GameTestHelper h) {
        var l = h.getLevel();
        var f = AlchemyScaffold.prepareTown(h, new BlockPos(1, 0, 1), new BlockPos(11, 0, 9), 0);
        var t = f.town();
        var a = new BlockPos(5, 1, 4);
        var b = a.east();
        var A = h.absolutePos(a);
        var B = h.absolutePos(b);
        var st =
                Blocks.CHEST
                        .defaultBlockState()
                        .setValue(
                                net.minecraft.world.level.block.ChestBlock.FACING,
                                net.minecraft.core.Direction.NORTH);
        h.setBlock(
                a,
                st.setValue(
                        net.minecraft.world.level.block.ChestBlock.TYPE,
                        net.minecraft.world.level.block.state.properties.ChestType.LEFT));
        h.setBlock(
                b,
                st.setValue(
                        net.minecraft.world.level.block.ChestBlock.TYPE,
                        net.minecraft.world.level.block.state.properties.ChestType.RIGHT));
        t.workshop().containers.add(A.asLong());
        t.workshop().containers.add(B.asLong());
        var z = new TownZone(UUID.randomUUID(), "A", A, B);
        var z2 = new TownZone(UUID.randomUUID(), "B", A, B);
        t.addZone(TownWandMode.DINING, z);
        t.addZone(TownWandMode.DINING, z2);
        var cfg = new CompoundTag();
        cfg.putLong("output", A.asLong());
        KitchenLedger.write(l, t, z, cfg);
        ((net.minecraft.world.Container) l.getBlockEntity(B))
                .setItem(1, new ItemStack(Items.BREAD, 3));
        h.assertTrue(
                KitchenLedger.isServing(l, t, B) && !KitchenLedger.validCounter(l, t, z2, B),
                "The other half is the same actual serving inventory");
        h.assertTrue(
                WorkshopInventory.count(KitchenLedger.counterBox(l, t, A), Items.BREAD) == 3,
                "Food supplied to the far half must count");
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void chefArtLayersFollowRealFireSoupAndCompletedOrders(GameTestHelper h) {
        var f = AlchemyScaffold.prepareTown(h, new BlockPos(1, 0, 1), new BlockPos(11, 0, 9), 0);
        var t = f.town();
        var l = h.getLevel();
        var stove = new BlockPos(8, 1, 7);
        h.setBlock(stove, Blocks.SMOKER);
        var stoveAbs = h.absolutePos(stove);
        t.workshop().stations.add(stoveAbs.asLong());
        var chef = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(4, 1, 5));
        chef.setNoAi(true);
        chef.getIdentity().setTownId(t.id());
        chef.getIdentity().setProfession(ProfessionType.CHEF);
        TownResidentDirectory.observe(chef);
        var n = chef.getPersistentData();
        var zone = new TownZone(UUID.randomUUID(), "Art kitchen", stoveAbs, stoveAbs);
        t.addZone(TownWandMode.DINING, zone);
        n.putUUID("Chef_zone", zone.id());
        var furnace =
                (net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity)
                        l.getBlockEntity(stoveAbs);
        furnace.getPersistentData().putUUID("BmfChef", chef.getUUID());
        h.assertTrue(
                !com.bmf.bmfstown.town.ChefSignals.fire(l, t, chef, n),
                "An unlit smoker must not show fire");
        l.setBlock(
                stoveAbs,
                Blocks.SMOKER
                        .defaultBlockState()
                        .setValue(
                                net.minecraft.world.level.block.AbstractFurnaceBlock.LIT, true),
                2);
        h.assertTrue(
                com.bmf.bmfstown.town.ChefSignals.fire(l, t, chef, n),
                "A lit smoker owned by this cook shows fire");
        l.setBlock(
                stoveAbs,
                Blocks.SMOKER
                        .defaultBlockState()
                        .setValue(
                                net.minecraft.world.level.block.AbstractFurnaceBlock.LIT, false),
                2);
        h.assertTrue(
                !com.bmf.bmfstown.town.ChefSignals.fire(l, t, chef, n),
                "Extinguishing the smoker clears fire");
        n.putBoolean("Chef_pendingPot", true);
        h.assertTrue(
                !com.bmf.bmfstown.town.ChefSignals.soup(l, t, n),
                "A pending flag without a real heated pot dish cannot invent soup");
        n.remove("Chef_pendingPot");

        // The receipt is a per-game-day history: every genuine completion counts once and
        // survives new batches, cancellations of other orders and device/zone switches,
        // until the next game day resets it. An old save without records starts at zero.
        h.assertTrue(
                com.bmf.bmfstown.town.ChefSignals.slips(l, n) == 0
                        && !com.bmf.bmfstown.town.ChefSignals.done(l, t, n),
                "An old save without slip records initializes at zero");
        var ledger = TownProduction.get(l);
        var order = ledger.add(t.id(), "cook|minecraft:bread", 1, false);
        h.assertTrue(order != null, "A real order can be created");
        var claimed = ledger.claim(t.id(), chef.getUUID(), "Cook", x -> 1);
        h.assertTrue(claimed != null && claimed.id().equals(order.id()), "The order is claimed");
        ledger.deliver(claimed, chef.getUUID(), 1);
        h.assertTrue(claimed.remaining() == 0, "The real delivery completes the order");
        com.bmf.bmfstown.town.ChefSignals.completed(l, chef);
        h.assertTrue(
                com.bmf.bmfstown.town.ChefSignals.done(l, t, n)
                        && com.bmf.bmfstown.town.ChefSignals.slips(l, n) == 1,
                "The first genuinely completed order pins one receipt for the whole day");

        // A later cancellation of a different order must not erase today's history.
        var cancelled = ledger.add(t.id(), "cook|minecraft:bread", 1, false);
        h.assertTrue(cancelled != null, "A second order can be created");
        ledger.cancel(t.id(), cancelled.id());
        h.assertTrue(
                com.bmf.bmfstown.town.ChefSignals.done(l, t, n)
                        && com.bmf.bmfstown.town.ChefSignals.slips(l, n) == 1,
                "Cancelling another order keeps the completed-order history");
        ledger.release(t.id(), cancelled, chef.getUUID());

        com.bmf.bmfstown.town.ChefSignals.completed(l, chef);
        h.assertTrue(com.bmf.bmfstown.town.ChefSignals.slips(l, n) == 2, "The second completion stacks a second receipt");
        n.putBoolean("Chef_pendingPot", true);
        h.assertTrue(
                com.bmf.bmfstown.town.ChefSignals.done(l, t, n)
                        && com.bmf.bmfstown.town.ChefSignals.slips(l, n) == 2,
                "Starting a new batch keeps the day's completed-order history");
        n.remove("Chef_pendingPot");
        n.putString("Chef_prep", "anything");
        h.assertTrue(
                com.bmf.bmfstown.town.ChefSignals.slips(l, n) == 2,
                "Device and prep changes never erase today's history");
        n.remove("Chef_prep");

        // Crossing into the next game day (sleep, multi-day skip, time adjustment) resets
        // the receipts; the absolute-day comparison follows the world clock.
        long before = l.getDayTime();
        l.setDayTime(before + 24000L);
        h.assertTrue(
                !com.bmf.bmfstown.town.ChefSignals.done(l, t, n)
                        && com.bmf.bmfstown.town.ChefSignals.slips(l, n) == 0,
                "The next game day clears the receipts automatically");
        l.setDayTime(before);
        var next = ledger.add(t.id(), "cook|minecraft:bread", 1, false);
        h.assertTrue(next != null, "A new-day order can be created");
        com.bmf.bmfstown.town.ChefSignals.completed(l, chef);
        h.assertTrue(
                com.bmf.bmfstown.town.ChefSignals.done(l, t, n)
                        && com.bmf.bmfstown.town.ChefSignals.slips(l, n) == 1,
                "The first completion of the new day starts a fresh count at one");
        // The three artwork layers are independent: receipts, fire and soup can coexist.
        l.setBlock(
                stoveAbs,
                Blocks.SMOKER
                        .defaultBlockState()
                        .setValue(
                                net.minecraft.world.level.block.AbstractFurnaceBlock.LIT, true),
                2);
        h.assertTrue(
                com.bmf.bmfstown.town.ChefSignals.fire(l, t, chef, n)
                        && com.bmf.bmfstown.town.ChefSignals.done(l, t, n),
                "The receipt and the live fire layer coexist");
        l.setBlock(
                stoveAbs,
                Blocks.SMOKER
                        .defaultBlockState()
                        .setValue(
                                net.minecraft.world.level.block.AbstractFurnaceBlock.LIT, false),
                2);
        h.succeed();
    }
    private static com.bmf.bmfstown.entity.Resident competingCook(GameTestHelper h, Town t, TownZone z, BlockPos stove, BlockPos pantry) {
        var r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(4, 1, 7));
        r.setNoAi(true);
        r.getIdentity().setTownId(t.id());
        r.changeProfession(ProfessionType.CHEF);
        // The scaffold chooses 2500; neutralize this fixture's randomized work schedule.
        r.getStatus().setAxis(com.bmf.bmfstown.entity.profile.PersonalityAxis.CHRONO,
                com.bmf.bmfstown.entity.profile.PersonalityAxis.NEUTRAL);
        r.getJobState().setWorkerEnabled(true);
        r.getPersistentData().putUUID("Chef_zone", z.id());
        r.getPersistentData().putLong("Chef_input", pantry.asLong());
        r.getPersistentData().putLong("Chef_station", stove.asLong());
        r.getPersistentData().putLong("Chef_fuel", pantry.asLong());
        r.syncClient();
        TownResidentDirectory.observe(r);
        return r;
    }

    private static void drive(com.bmf.bmfstown.entity.ChefGoal goal) {
        for (int i = 0; i < 180 && goal.canContinueToUse(); i++) goal.tick();
        goal.stop();
    }

    @GameTest(template = ROOM, batch = "workInteraction")
    public static void inFlightRawCannotReplaceOtherCookOrUseFinishedSmoker(GameTestHelper h) {
        var f = AlchemyScaffold.prepareTown(h, new BlockPos(1,0,1), new BlockPos(11,0,9), 0);
        var l=h.getLevel(); var t=f.town();
        var stoveRel=new BlockPos(5,1,7); var destRel=new BlockPos(4,1,5);
        var stove=h.absolutePos(stoveRel); var dest=h.absolutePos(destRel); var pantry=h.absolutePos(f.chestRel());
        h.setBlock(stoveRel, Blocks.SMOKER); h.setBlock(destRel, Blocks.BARREL);
        t.workshop().stations.add(stove.asLong()); t.workshop().containers.add(dest.asLong());
        var z = new TownZone(UUID.randomUUID(), "Kitchen", dest, dest); t.addZone(TownWandMode.DINING,z);
        var cfg = new CompoundTag(); cfg.putLong("output",dest.asLong()); KitchenLedger.write(l,t,z,cfg);
        var owner=competingCook(h,t,z,stove,pantry); var entrant=competingCook(h,t,z,stove,pantry);
        var raw=Items.SALMON.getDefaultInstance(); entrant.getInventory().setItem(0,raw.copy());
        var carry=entrant.getPersistentData();
        carry.putInt("Chef_slot",1); carry.putInt("Chef_kind",3); carry.putLong("Chef_heat",stove.asLong());
        carry.putLong("Chef_cargoOrigin",pantry.asLong()); carry.putString("Chef_item",ChefProducts.key(raw));
        var be=(net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity) l.getBlockEntity(stove);
        var attempt=new com.bmf.bmfstown.entity.ChefGoal(entrant);
        h.assertTrue(attempt.canUse(),"Loaded courier must select its original empty smoker");
        be.getPersistentData().putUUID("BmfChef",owner.getUUID());
        be.setItem(2,Items.COOKED_COD.getDefaultInstance());
        drive(attempt);
        h.assertTrue(be.getItem(0).isEmpty() && be.getItem(2).is(Items.COOKED_COD)
                 && owner.getUUID().equals(be.getPersistentData().getUUID("BmfChef")),
                "Stale input delivery overwrote another cook's completed batch");
        var reroute=new com.bmf.bmfstown.entity.ChefGoal(entrant);
        h.assertTrue(reroute.canUse(),"Stale cargo must be recoverable");
        drive(reroute);
        h.assertTrue(WorkshopInventory.count(f.chest(h),Items.SALMON)==1 && entrant.getInventory().getItem(0).isEmpty(),
                "Contested ingredient was neither delivered nor returned exactly once");
        BmfTown.LOGGER.info("[R2Cook] loaded-salmon=1 entered-other-smoker=0 returned-to-source=1 other-cooked-cod=1 owner-preserved=true");
        h.succeed();
    }

    @GameTest(template = ROOM,batch = "workInteraction")
    public static void twoScheduledCooksRespectRealCounterRefillsAndWithdrawals(GameTestHelper h) {
        var f=AlchemyScaffold.prepareTown(h,new BlockPos(1,0,1),new BlockPos(11,0,9),0);
        var l=h.getLevel(); var t=f.town(); var destRel=new BlockPos(4,1,5); var stoveRel=new BlockPos(5,1,7);
        var dest=h.absolutePos(destRel); var pantry=h.absolutePos(f.chestRel()); var stove=h.absolutePos(stoveRel);
        h.setBlock(destRel,Blocks.BARREL); h.setBlock(stoveRel,Blocks.SMOKER); t.workshop().containers.add(dest.asLong()); t.workshop().stations.add(stove.asLong());
        var z=new TownZone(UUID.randomUUID(),"Dining",dest,dest); t.addZone(TownWandMode.DINING,z);
        var cfg=new CompoundTag(); cfg.putLong("output",dest.asLong()); cfg.putInt("policy",KitchenLedger.Policy.DELIVERY.ordinal()); KitchenLedger.write(l,t,z,cfg);
        var a=competingCook(h,t,z,stove,pantry); var b=competingCook(h,t,z,stove,pantry);
        a.getStatus().setHunger(20); b.getStatus().setHunger(20); var g=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(4,1,6)); g.setNoAi(true); g.getIdentity().setTownId(t.id()); g.getStatus().setHunger(13); TownResidentDirectory.observe(g);
        var box=KitchenLedger.counterBox(l,t,dest); f.chest(h).setItem(0,new ItemStack(Items.BREAD,2));
        var first=new com.bmf.bmfstown.entity.ChefGoal(a); var second=new com.bmf.bmfstown.entity.ChefGoal(b);
        boolean planA=first.canUse(), planB=second.canUse();
        h.assertTrue(planA && planB,"Both cooks should initially plan for the one hungry resident: "
                + "dayTick=" + Math.floorMod(l.getDayTime(),24000L)
                + " workWindows=" + Arrays.toString(a.workWindow()) + "/" + Arrays.toString(b.workWindow())
                + " planned=" + planA + "/" + planB
                + " deficit=" + KitchenDemand.count(l,t,z).deficit());
        box.setItem(0,new ItemStack(Items.BREAD));
        drive(first);drive(second);
        h.assertTrue(WorkshopInventory.count(f.chest(h),Items.BREAD)==2 && !a.getPersistentData().contains("Chef_slot") && !b.getPersistentData().contains("Chef_slot"),
                "Refill should prevent both stale acquisitions before any stack moves");
        box.removeItem(0,1); first=new com.bmf.bmfstown.entity.ChefGoal(a); second=new com.bmf.bmfstown.entity.ChefGoal(b);
        h.assertTrue(first.canUse() && second.canUse(),"Removing that portion must reopen the deficit");
        drive(first); drive(second);
        var counts=KitchenDemand.count(l,t,z);
        h.assertTrue(WorkshopInventory.count(f.chest(h),Items.BREAD)==1 && counts.committed()==1 && counts.deficit()==0,
                "The second acquisition must recheck the first cook's actual cargo");
        a.changeProfession(ProfessionType.FARMER);
        h.assertTrue(KitchenDemand.count(l,t,z).committed()==0,"Reassigned cook cannot promise a delivery while absent from the profession");
        a.changeProfession(ProfessionType.CHEF);
        int slot=a.getPersistentData().getInt("Chef_slot")-1;
        var bread=a.getInventory().removeItemNoUpdate(slot);
        a.getInventory().setItem(slot,Items.STICK.getDefaultInstance());
        h.assertTrue(KitchenDemand.count(l,t,z).committed()==0,"Unrelated replacement cannot count as food in transit");
        a.getInventory().setItem(slot,bread);
        var delivery=new com.bmf.bmfstown.entity.ChefGoal(a);
        h.assertTrue(delivery.canUse(),"Cook must resume real delivery");drive(delivery);
        h.assertTrue(WorkshopInventory.count(box,Items.BREAD)==1 && WorkshopInventory.count(f.chest(h),Items.BREAD)==1
                    && !a.getPersistentData().contains("Chef_slot") && !b.getPersistentData().contains("Chef_slot"),"One withdrawal gives one completed shipment");
        BmfTown.LOGGER.info("[R2Cook] two-plans external-refill=1 pickups-after-refill=0 external-withdrawal=1 in-flight=1 duplicate-pickups=0 final-counter=1 final-pantry=1");
        h.succeed();
    }


    @GameTest(template = ROOM, batch = "workInteraction")
    public static void returningIngredientsNeedsARealTransferAndStopsAfterReassignment(GameTestHelper h) {
        var f=AlchemyScaffold.prepareTown(h,new BlockPos(1,0,1),new BlockPos(11,0,9),0);
        var l=h.getLevel(); var t=f.town(); var pantry=h.absolutePos(f.chestRel());
        var z=new TownZone(UUID.randomUUID(),"Kitchen",pantry,pantry); t.addZone(TownWandMode.DINING,z);
        var chef=competingCook(h,t,z,pantry,pantry); var cargo=Items.WHEAT.getDefaultInstance();
        var n=chef.getPersistentData(); n.putBoolean("Chef_restore",true); n.putLong("Chef_origin",pantry.asLong());
        var parts=new CompoundTag(); parts.put("0",cargo.save(l.registryAccess())); n.put("Chef_parts",parts);
        chef.getInventory().setItem(0,cargo.copy()); var b=f.chest(h);
        for(int i=0;i<b.getContainerSize();i++) b.setItem(i,new ItemStack(Items.STONE,64));
        var first=new com.bmf.bmfstown.entity.ChefPrepGoal(chef);
        h.assertTrue(first.canUse(),"Need to resolve an interrupted pending return"); first.tick(); first.stop();
        h.assertTrue(!chef.getStatus().save().contains("LastNutritionWork") && chef.getInventory().getItem(0).is(Items.WHEAT) && n.getBoolean("Chef_restore"),
                "Full inventory cannot count an unsuccessful return as effective labor");
        b.removeItemNoUpdate(0); var second=new com.bmf.bmfstown.entity.ChefPrepGoal(chef);
        h.assertTrue(second.canUse(),"Now an actual delivery is possible");
        chef.changeProfession(ProfessionType.FARMER); second.tick(); second.stop();
        h.assertTrue(!chef.getStatus().save().contains("LastNutritionWork") && chef.getInventory().getItem(0).is(Items.WHEAT) && WorkshopInventory.count(b,Items.WHEAT)==0,
                "Reassigned cook may not charge another profession or complete a stale transfer");
        chef.changeProfession(ProfessionType.CHEF); var third=new com.bmf.bmfstown.entity.ChefPrepGoal(chef); h.assertTrue(third.canUse(),"Original cook job should resume");
        third.tick(); third.stop();
        h.assertTrue(chef.getInventory().getItem(0).isEmpty() && WorkshopInventory.count(b,Items.WHEAT)==1 && !n.contains("Chef_restore") && chef.getStatus().save().contains("LastNutritionWork"),
                "A real return should debit and credit exactly once");
        BmfTown.LOGGER.info("[R2CookLabor] full-pantry-pulses=0 stale-role-pulses=0 resumed-returns=1 active-pulses=1");
        h.succeed();
    }


    @GameTest(template = ROOM, batch = "workInteraction", timeoutTicks = 6000)
    public static void autonomousCooksShareOneSmokerAndSettleOnlyOwnOrders(GameTestHelper h) {
        var f=AlchemyScaffold.prepareTown(h,new BlockPos(1,0,1),new BlockPos(11,0,9),0);
        var l=h.getLevel(); var t=f.town(); var destRel=new BlockPos(7,1,3); var stoveRel=new BlockPos(8,1,7);
        var dest=h.absolutePos(destRel); var pantry=h.absolutePos(f.chestRel()); var stove=h.absolutePos(stoveRel);
        h.setBlock(destRel,Blocks.BARREL); h.setBlock(stoveRel,Blocks.SMOKER); t.workshop().containers.add(dest.asLong()); t.workshop().stations.add(stove.asLong());
        var z=new TownZone(UUID.randomUUID(),"Single smoker",dest,dest); t.addZone(TownWandMode.DINING,z);
        var cfg=new CompoundTag(); cfg.putLong("output",dest.asLong()); KitchenLedger.write(l,t,z,cfg);
        var a=competingCook(h,t,z,stove,pantry); var b=competingCook(h,t,z,stove,pantry);
        a.setNoAi(false); b.setNoAi(false);
        f.chest(h).setItem(0,new ItemStack(Items.COD)); f.chest(h).setItem(1,new ItemStack(Items.SALMON)); f.chest(h).setItem(2,new ItemStack(Items.COAL,2));
        var ledger=TownProduction.get(l); var oa=ledger.addAssigned(t.id(),"cook|minecraft:cooked_cod",1,a.getUUID()); var ob=ledger.addAssigned(t.id(),"cook|minecraft:cooked_salmon",1,b.getUUID());
        Set<UUID> owners=new HashSet<>(); var furnace=(net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity)l.getBlockEntity(stove);
        h.onEachTick(()->{var n=furnace.getPersistentData(); if(n.hasUUID("BmfChef")) owners.add(n.getUUID("BmfChef"));});
        h.succeedWhen(()->{
            var counter=KitchenLedger.counterBox(l,t,dest);
            h.assertTrue(oa.remaining()==0 && ob.remaining()==0 && WorkshopInventory.count(counter,Items.COOKED_SALMON)==1 && WorkshopInventory.count(counter,Items.COOKED_COD)==1,
                    "Two independent chefs must each finish their own order in the shared smoker; outstanding="+oa.remaining()+"/"+ob.remaining());
            h.assertTrue(owners.contains(a.getUUID()) && owners.contains(b.getUUID()) && WorkshopInventory.count(f.chest(h),Items.SALMON)==0 && WorkshopInventory.count(f.chest(h),Items.COD)==0,
                    "Both real furnace batches and finite input stock must reconcile");
            BmfTown.LOGGER.info("[R2Cook] autonomous-two-orders owners={} cod=1 salmon=1 physical-deliveries=2 outstanding=0/0",owners.size());
        });
    }


    @GameTest(template = ROOM, batch = "workInteraction", timeoutTicks = 3000)
    public static void shortFuelStacksWaitForEnoughHeatAndSmokeRealBeef(GameTestHelper h) {
        var f=AlchemyScaffold.prepareTown(h,new BlockPos(1,0,1),new BlockPos(11,0,9),0);
        var l=h.getLevel(); var t=f.town();
        var destRel=new BlockPos(7,1,3); var stoveRel=new BlockPos(8,1,7);
        var dest=h.absolutePos(destRel); var pantry=h.absolutePos(f.chestRel()); var stove=h.absolutePos(stoveRel);
        h.setBlock(destRel,Blocks.BARREL); h.setBlock(stoveRel,Blocks.SMOKER);
        t.workshop().containers.add(dest.asLong()); t.workshop().stations.add(stove.asLong());
        var z=new TownZone(UUID.randomUUID(),"Short fuel",dest,dest); t.addZone(TownWandMode.DINING,z);
        var cfg=new CompoundTag(); cfg.putLong("output",dest.asLong()); KitchenLedger.write(l,t,z,cfg);
        var r=competingCook(h,t,z,stove,pantry); r.setNoAi(false);
        f.chest(h).setItem(0,Items.BEEF.getDefaultInstance());
        // Each stick burns 50 ticks in the smoker; the real beef recipe needs 100 ticks.
        f.chest(h).setItem(1,Items.STICK.getDefaultInstance());
        var ledger=TownProduction.get(l); var o=ledger.addAssigned(t.id(),"cook|minecraft:cooked_beef",1,r.getUUID());
        var be=(net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity)l.getBlockEntity(stove);
        boolean[] added={false};
        h.runAfterDelay(700,()->{
            h.assertTrue(be.getItem(0).is(Items.BEEF) && !l.getBlockState(stove).getValue(net.minecraft.world.level.block.AbstractFurnaceBlock.LIT)
                    && WorkshopInventory.count(f.chest(h),Items.STICK)==1 && o.remaining()==1,
                    "One short fuel unit should remain in pantry; no repeated useless ignition");
            f.chest(h).setItem(2,Items.STICK.getDefaultInstance()); added[0]=true;
        });
        h.succeedWhen(()->{
            var counter=KitchenLedger.counterBox(l,t,dest);
            h.assertTrue(added[0] && o.remaining()==0 && WorkshopInventory.count(counter,Items.COOKED_BEEF)==1,
                    "Two sticks in separate source slots must turn exactly one real beef into steak");
            h.assertTrue(be.getItem(0).isEmpty() && be.getItem(1).isEmpty()
                    && WorkshopInventory.count(f.chest(h),Items.STICK)==0
                    && WorkshopInventory.count(f.chest(h),Items.BEEF)==0,
                    "Both actual short fuel units must be debited once, not generated or consumed prematurely");
            BmfTown.LOGGER.info("[R2CookFuel] oneStickBeforeRestock=1 splitRestock=1 finalSticks=0 steak=1 order=0");
        });
    }

}
