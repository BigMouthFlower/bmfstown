package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.gametest.AlchemyScaffold;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownProduction;
import com.bmf.bmfstown.town.TownSaveData;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class WorkReasonsTests {
    private static final String ROOM = "fireworkstests.room13x6x11";

    @GameTest(template = ROOM, batch = "workReasons")
    public static void reasonKeysAndOrderLifecycle(GameTestHelper helper) {
        Component path = WorkReasons.reason("path", Component.literal("bench"));
        helper.assertTrue(hasKey(path, "gui.bmfstown.work.reason.path"), "path key");
        helper.assertTrue(hasKey(WorkReasons.reason("station", Component.literal("bench")),
                "gui.bmfstown.work.reason.station"), "station key");
        helper.assertTrue(hasKey(WorkReasons.reason("missing", Component.literal("iron")),
                "gui.bmfstown.work.reason.missing"), "missing key");
        helper.assertTrue(hasKey(WorkReasons.reason("storage"), "gui.bmfstown.work.reason.storage"), "storage key");
        helper.assertTrue(hasKey(WorkReasons.reason("perk", Component.literal("wiring")),
                "gui.bmfstown.work.reason.perk"), "perk key");
        helper.assertTrue(hasKey(WorkReasons.reason("busy", Component.literal("bench")),
                "gui.bmfstown.work.reason.busy"), "busy key");

        Resident resident = helper.spawn(ModEntities.RESIDENT.get(), new BlockPos(3, 1, 3));
        helper.assertTrue(WorkReasons.get(resident).getString().isEmpty(), "default reason is empty");
        WorkReasons.set(resident, Component.literal("waiting"));
        helper.assertTrue(WorkReasons.get(resident).getString().equals("waiting"), "stored reason is returned");
        WorkReasons.set(resident, Component.empty());
        helper.assertTrue(WorkReasons.get(resident).getString().isEmpty(), "empty reason clears");
        WorkReasons.set(resident, Component.literal("again"));
        resident.discard();
        helper.assertTrue(WorkReasons.get(resident).getString().isEmpty(), "removed resident reason is dropped");

        var setup = AlchemyScaffold.prepareTown(helper, new BlockPos(1, 0, 1), new BlockPos(11, 0, 9), 0);
        var level = helper.getLevel();
        var production = TownProduction.get(level);
        Town town = setup.town();
        var order = production.add(town.id(), "minecraft:lever", 1, false);
        var entry = production.entries(town.id()).getFirst();
        helper.assertTrue(WorkReasons.order(level, town.id(), entry).getString().isEmpty(), "waiting has no reason");
        production.report(order, "materials", WorkReasons.reason("missing", Component.literal("Stick")));
        entry = production.entries(town.id()).getFirst();
        helper.assertTrue(hasKey(WorkReasons.order(level, town.id(), entry),
                "gui.bmfstown.work.reason.missing"), "blocked order exposes stored reason");
        UUID worker = UUID.randomUUID();
        production.claim(town.id(), worker, "A", ignored -> 1);
        helper.assertTrue(order.blockedReason().getString().isEmpty() && WorkReasons.order(level, town.id(),
                production.entries(town.id()).getFirst()).getString().isEmpty(), "claim clears old reason");
        production.report(order, "storage", WorkReasons.reason("storage"));
        helper.assertTrue(hasKey(WorkReasons.order(level, town.id(),
                production.entries(town.id()).getFirst()), "gui.bmfstown.work.reason.storage"), "storage reason");
        production.clearReport(order);
        helper.assertTrue(WorkReasons.order(level, town.id(),
                production.entries(town.id()).getFirst()).getString().isEmpty(), "clearReport removes reason");
        production.report(order, "storage", WorkReasons.reason("storage"));
        production.cancel(town.id(), order.id());
        helper.assertTrue(WorkReasons.order(level, town.id(),
                production.entries(town.id()).getFirst()).getString().isEmpty(), "cancelled order has no reason");
        var done = new TownProduction.Entry(order.id(), order.product(), 1, 1, 0, false, "done", "");
        helper.assertTrue(WorkReasons.order(level, town.id(), done).getString().isEmpty(), "done has no reason");
        var working = new TownProduction.Entry(order.id(), order.product(), 1, 0, 1, false, "working", "");
        helper.assertTrue(WorkReasons.order(level, town.id(), working).getString().isEmpty(), "working has no reason");
        TownSaveData.get(level).remove(town.id().toString(), null);
        helper.succeed();
    }

    @GameTest(template = ROOM, batch = "workReasons", timeoutTicks = 400)
    public static void workerMissingMaterialsBeforeClaimListsDeficit(GameTestHelper helper) {
        var setup = AlchemyScaffold.prepareTown(helper, new BlockPos(1, 0, 1), new BlockPos(11, 0, 9), 0);
        var level = helper.getLevel();
        var production = TownProduction.get(level);
        Town town = setup.town();
        Resident clerk = producer(helper, town, ProfessionType.BOOKKEEPER, new BlockPos(7, 1, 5));
        Resident worker = producer(helper, town, ProfessionType.WORKER, new BlockPos(4, 1, 5));
        var order = production.add(town.id(), "minecraft:redstone_torch", 1, false);
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(production.entries(town.id()).getFirst().status().equals("materials"),
                        "wait for capacity shortage"))
                .thenExecute(() -> {
                    var entry = production.entries(town.id()).getFirst();
                    Component reason = WorkReasons.order(level, town.id(), entry);
                    helper.assertTrue(hasKey(reason, "gui.bmfstown.work.reason.missing"), "order missing reason");
                    helper.assertTrue(hasKey(reason, "item.minecraft.stick") && hasKey(reason, "item.minecraft.redstone"),
                            "order lists concrete missing materials");
                    helper.assertTrue(hasKey(reason, "gui.bmfstown.work.reason.count"), "order includes quantity deficit");
                    Component personal = WorkReasons.get(worker);
                    helper.assertTrue(hasKey(personal, "gui.bmfstown.work.reason.missing")
                                    && hasKey(personal, "item.minecraft.stick")
                                    && hasKey(personal, "item.minecraft.redstone"),
                            "personal reason shares concrete missing materials");
                    production.cancel(town.id(), order.id());
                    worker.discard();
                    clerk.discard();
                    TownSaveData.get(level).remove(town.id().toString(), null);
                }).thenSucceed();
    }

    @GameTest(template = ROOM, batch = "workReasons", timeoutTicks = 400)
    public static void workerReportsPerkAndRecipeReasons(GameTestHelper helper) {
        var setup = AlchemyScaffold.prepareTown(helper, new BlockPos(1, 0, 1), new BlockPos(11, 0, 9), 0);
        var level = helper.getLevel();
        var production = TownProduction.get(level);
        Town town = setup.town();
        Resident clerk = producer(helper, town, ProfessionType.BOOKKEEPER, new BlockPos(7, 1, 5));
        Resident worker = producer(helper, town, ProfessionType.WORKER, new BlockPos(4, 1, 5));
        var perkOrder = production.add(town.id(), "minecraft:repeater", 1, false);
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(hasKey(
                        WorkReasons.order(level, town.id(), production.entries(town.id()).getFirst()),
                        "gui.bmfstown.work.reason.perk"), "wait for missing worker perk"))
                .thenExecute(() -> {
                    Component reason = WorkReasons.order(level, town.id(),
                            production.entries(town.id()).getFirst());
                    helper.assertTrue(hasKey(reason, "gui.bmfstown.resident.perk.wbname.1.0"),
                            "perk reason names the wiring branch");
                    helper.assertTrue(hasKey(WorkReasons.get(worker), "gui.bmfstown.work.reason.perk"),
                            "worker personal perk reason");
                    production.cancel(town.id(), perkOrder.id());
                    production.add(town.id(), "bmfstown:missing_recipe", 1, false);
                })
                .thenWaitUntil(() -> helper.assertTrue(hasKey(
                        WorkReasons.order(level, town.id(), production.entries(town.id()).getLast()),
                        "gui.bmfstown.work.reason.recipe"), "wait for missing worker recipe"))
                .thenExecute(() -> {
                    for (var entry : production.entries(town.id())) {
                        production.cancel(town.id(), entry.id());
                    }
                    worker.discard();
                    clerk.discard();
                    TownSaveData.get(level).remove(town.id().toString(), null);
                }).thenSucceed();
    }

    @GameTest(template = ROOM, batch = "workReasons", timeoutTicks = 650)
    public static void workerDistinguishesMissingStationPathAndBusy(GameTestHelper helper) {
        var setup = AlchemyScaffold.prepareTown(helper, new BlockPos(1, 0, 1), new BlockPos(11, 0, 9), 0);
        var level = helper.getLevel();
        var production = TownProduction.get(level);
        Town town = setup.town();
        Resident clerk = producer(helper, town, ProfessionType.BOOKKEEPER, new BlockPos(7, 1, 5));
        var chest = setup.chest(helper);
        chest.setItem(0, new ItemStack(Items.STICK));
        chest.setItem(1, new ItemStack(Items.COBBLESTONE));
        var order = production.add(town.id(), "minecraft:lever", 1, false);
        Resident first = producer(helper, town, ProfessionType.WORKER, new BlockPos(4, 1, 5));
        BlockPos tableRel = new BlockPos(6, 1, 6);
        BlockPos tableAbs = helper.absolutePos(tableRel);
        Resident[] second = new Resident[1];
        Resident[] third = new Resident[1];
        UUID[] otherClaim = new UUID[1];
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(production.entries(town.id()).getFirst().status().equals("station"),
                        "wait for missing workstation"))
                .thenExecute(() -> {
                    Component station = WorkReasons.order(level, town.id(),
                            production.entries(town.id()).getFirst());
                    helper.assertTrue(hasKey(station, "gui.bmfstown.work.reason.station")
                            && hasKey(station, "block.minecraft.crafting_table"),
                            "no workstation reports station reason");
                    first.discard();
                    helper.setBlock(tableRel, Blocks.CRAFTING_TABLE);
                    town.workshop().stations.add(tableAbs.asLong());
                    second[0] = producer(helper, town, ProfessionType.WORKER, new BlockPos(4, 1, 5));
                    NavOps.blacklist(second[0], tableAbs);
                })
                .thenWaitUntil(() -> helper.assertTrue(hasKey(
                        WorkReasons.order(level, town.id(), production.entries(town.id()).getFirst()),
                        "gui.bmfstown.work.reason.path"), "wait for unreachable workstation"))
                .thenExecute(() -> {
                    second[0].discard();
                    otherClaim[0] = UUID.randomUUID();
                    WorkshopClaims.put(tableAbs.asLong(), otherClaim[0]);
                    third[0] = producer(helper, town, ProfessionType.WORKER, new BlockPos(4, 1, 5));
                })
                .thenWaitUntil(() -> helper.assertTrue(hasKey(
                        WorkReasons.order(level, town.id(), production.entries(town.id()).getFirst()),
                        "gui.bmfstown.work.reason.busy"), "wait for occupied workstation"))
                .thenExecute(() -> {
                    Component busy = WorkReasons.order(level, town.id(),
                            production.entries(town.id()).getFirst());
                    helper.assertTrue(hasKey(busy, "block.minecraft.crafting_table"),
                            "busy names the workstation");
                    WorkshopClaims.release(tableAbs.asLong(), otherClaim[0]);
                    production.cancel(town.id(), order.id());
                    if (third[0] != null) {
                        third[0].discard();
                    }
                    clerk.discard();
                    TownSaveData.get(level).remove(town.id().toString(), null);
                }).thenSucceed();
    }

    @GameTest(template = ROOM, batch = "workReasons", timeoutTicks = 700)
    public static void alchemistMissingMaterialsListsDeficit(GameTestHelper helper) {
        var setup = AlchemyScaffold.prepareTown(helper, new BlockPos(1, 0, 1), new BlockPos(11, 0, 9), 1);
        var level = helper.getLevel();
        var production = TownProduction.get(level);
        Town town = setup.town();
        Resident clerk = producer(helper, town, ProfessionType.BOOKKEEPER, new BlockPos(6, 1, 5));
        Resident alchemist = producer(helper, town, ProfessionType.ALCHEMIST, new BlockPos(9, 1, 8));
        var order = production.add(town.id(), "alch|minecraft:swiftness|none", 4, false);
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(
                        hasKey(WorkReasons.order(level, town.id(), production.entries(town.id()).getFirst()),
                                "gui.bmfstown.work.reason.missing"), "wait for alchemy shortage reason"))
                .thenExecute(() -> {
                    Component reason = WorkReasons.order(level, town.id(),
                            production.entries(town.id()).getFirst());
                    helper.assertTrue(hasKey(reason, "item.minecraft.potion.effect.water")
                                    && hasKey(reason, "item.minecraft.nether_wart")
                                    && hasKey(reason, "item.minecraft.sugar")
                                    && hasKey(reason, "item.minecraft.blaze_powder"),
                            "alchemy reason names all missing ingredients");
                    helper.assertTrue(hasKey(reason, "gui.bmfstown.work.reason.count"), "alchemy reason has deficit");
                    Component personal = WorkReasons.get(alchemist);
                    helper.assertTrue(hasKey(personal, "item.minecraft.potion.effect.water")
                            && hasKey(personal, "item.minecraft.sugar"), "alchemist personal reason shared");
                    production.cancel(town.id(), order.id());
                    alchemist.discard();
                    clerk.discard();
                    TownSaveData.get(level).remove(town.id().toString(), null);
                }).thenSucceed();
    }

    @GameTest(template = ROOM, batch = "workReasons", timeoutTicks = 400)
    public static void fireworksMissingMaterialsListsDeficit(GameTestHelper helper) {
        var setup = AlchemyScaffold.prepareTown(helper, new BlockPos(1, 0, 1), new BlockPos(11, 0, 9), 0);
        var level = helper.getLevel();
        var production = TownProduction.get(level);
        Town town = setup.town();
        Resident clerk = producer(helper, town, ProfessionType.BOOKKEEPER, new BlockPos(7, 1, 5));
        Resident artisan = producer(helper, town, ProfessionType.FIREWORKSMAN, new BlockPos(4, 1, 5));
        var order = production.add(town.id(), "fw|2|2,14,-,n", 3, false);
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(production.entries(town.id()).getFirst().status().equals("materials"),
                        "wait for fireworks shortage"))
                .thenExecute(() -> {
                    Component reason = WorkReasons.order(level, town.id(),
                            production.entries(town.id()).getFirst());
                    helper.assertTrue(hasKey(reason, "gui.bmfstown.work.reason.missing")
                                    && hasKey(reason, "item.minecraft.paper")
                                    && hasKey(reason, "item.minecraft.gunpowder")
                                    && hasKey(reason, "item.minecraft.red_dye")
                                    && hasKey(reason, "item.minecraft.gold_nugget"),
                            "fireworks reason names all missing materials");
                    helper.assertTrue(hasKey(reason, "gui.bmfstown.work.reason.count"), "fireworks deficit count");
                    Component personal = WorkReasons.get(artisan);
                    helper.assertTrue(hasKey(personal, "item.minecraft.paper")
                            && hasKey(personal, "item.minecraft.gunpowder"), "artisan personal reason shared");
                    production.cancel(town.id(), order.id());
                    artisan.discard();
                    clerk.discard();
                    TownSaveData.get(level).remove(town.id().toString(), null);
                }).thenSucceed();
    }

    @GameTest(template = ROOM, batch = "workReasons")
    public static void unloadedSupplyBoxDoesNotVanishOrBecomeMissing(GameTestHelper helper) {
        var setup = AlchemyScaffold.prepareTown(helper, new BlockPos(1, 0, 1), new BlockPos(11, 0, 9), 0);
        var town = setup.town();
        var level = helper.getLevel();
        var worker = producer(helper, town, ProfessionType.WORKER, new BlockPos(3,1,3));
        var pos = helper.absolutePos(new BlockPos(1_000_000, 0, 1_000_000));
        helper.assertTrue(!level.hasChunkAt(pos), "fixture chunk must not be loaded");
        var boxes = town.workshop().containers;
        boxes.add(pos.asLong());
        Component shortage = WorkReasons.missing(java.util.List.of(WorkReasons.counted(WorkReasons.item(Items.STICK), 2)));
        helper.assertTrue(!JobKit.validContainers(level, town.workshop()).contains(pos)
                && boxes.contains(pos.asLong()) && !level.hasChunkAt(pos), "do not unregister or load unseen stock");
        helper.assertTrue(hasKey(WorkReasons.stockReason(level,worker,shortage), "gui.bmfstown.work.reason.stock_unknown"), "partial stock is unknown");
        boxes.remove(pos.asLong());
        helper.assertTrue(WorkReasons.stockReason(level,worker,shortage) == shortage, "fully observed stock gives exact deficit");
        boxes.clear();
        helper.assertTrue(hasKey(WorkReasons.stockReason(level,worker,shortage), "gui.bmfstown.work.reason.no_supply_box"), "no registration is not a stock count");
        WorkReasons.set(worker, shortage);
        worker.changeProfession(ProfessionType.SCHOLAR);
        helper.assertTrue(WorkReasons.get(worker).getString().isEmpty(), "old profession warning must not carry over");
        worker.discard();
        TownSaveData.get(level).remove(town.id().toString(), null);
        helper.succeed();
    }

    @GameTest(template = ROOM, batch = "workReasons")
    public static void interruptedWorkerKeepsReturnRecipeAfterStop(GameTestHelper helper) {
        var setup = AlchemyScaffold.prepareTown(helper, new BlockPos(1, 0, 1), new BlockPos(11, 0, 9), 0);
        var town = setup.town();
        var level = helper.getLevel();
        var worker = producer(helper, town, ProfessionType.WORKER, new BlockPos(10,1,2));
        var inv = worker.getInventory();
        inv.clearContent();
        inv.setItem(0,new ItemStack(Items.STICK, 3));
        inv.setItem(1,new ItemStack(Items.REDSTONE, 5));
        inv.setItem(2,new ItemStack(Items.APPLE, 1));
        var chest = setup.chest(helper);
        chest.clearContent();
        var recipe = new com.bmf.bmfstown.entity.profile.WorkshopCraft(Items.REDSTONE_TORCH,1,0,java.util.List.of(
                new com.bmf.bmfstown.entity.profile.WorkshopCraft.Req(net.minecraft.world.item.crafting.Ingredient.of(Items.STICK),1),
                new com.bmf.bmfstown.entity.profile.WorkshopCraft.Req(net.minecraft.world.item.crafting.Ingredient.of(Items.REDSTONE),1)));
        var production = TownProduction.get(level);
        var order = production.add(town.id(),"minecraft:redstone_torch",1,false);
        worker.getJobState().setTownOrder(town.id(), order.id());
        var goal = new WorkerGoal(worker);
        // Seed a worker with an already active recipe, then run the production cancellation/stop/recovery sequence.
        try {
            for (var property : java.util.Map.of("townWork", (Object)true, "townId", town.id(), "townOrder", order, "craft", recipe).entrySet()) {
                var f = WorkerGoal.class.getDeclaredField(property.getKey());
                f.setAccessible(true);
                f.set(goal, property.getValue());
            }
        } catch (ReflectiveOperationException ex) { throw new AssertionError(ex); }
        production.cancel(town.id(),order.id());
        goal.stop();
        helper.assertTrue(worker.getPendingReturn()!=null && chest.countItem(Items.REDSTONE)==0, "distant return remains queued, not teleported");
        var near = helper.absolutePos(setup.chestRel().east());
        worker.setPos(near.getX()+0.5, near.getY(), near.getZ()+0.5);
        var returns = new ReturnCargoGoal(worker);
        returns.start();
        returns.tick();
        returns.tick();
        helper.assertTrue(worker.getPendingReturn()==null && chest.countItem(Items.STICK)==3 && chest.countItem(Items.REDSTONE)==5
                && inv.countItem(Items.REDSTONE)==0 && inv.countItem(Items.STICK)==0, "return both ingredients once after craft reset");
        helper.assertTrue(inv.countItem(Items.APPLE)==1 && chest.countItem(Items.REDSTONE_TORCH)==0 && inv.countItem(Items.REDSTONE_TORCH)==0,
                "leave personal property, do not issue a product for a cancelled order");
        worker.discard();
        TownSaveData.get(level).remove(town.id().toString(),null);
        helper.succeed();
    }

    private static Resident producer(GameTestHelper helper, Town town, ProfessionType profession, BlockPos pos) {
        Resident resident = helper.spawn(ModEntities.RESIDENT.get(), pos);
        resident.getIdentity().setProfession(profession);
        resident.getIdentity().setTownId(town.id());
        resident.getStatus().setAxis(PersonalityAxis.FOCUS, PersonalityAxis.NEUTRAL);
        resident.getJobState().setTakesTownOrders(TownProduction.isProducer(profession));
        resident.syncClient();
        return resident;
    }

    private static boolean hasKey(Component component, String key) {
        if (component.getContents() instanceof TranslatableContents translatable) {
            if (translatable.getKey().equals(key)) {
                return true;
            }
            for (Object arg : translatable.getArgs()) {
                if (arg instanceof Component child && hasKey(child, key)) {
                    return true;
                }
            }
        }
        for (Component sibling : component.getSiblings()) {
            if (hasKey(sibling, key)) {
                return true;
            }
        }
        return false;
    }
}
