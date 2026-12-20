package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.config.Speeds;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.Path;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.HashSet;
import java.util.Set;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public class WorkstationApproachTests {
    @GameTest(template = "navopstests.room11x4x11", timeoutTicks = 240)
    public static void kegTriesNewSidesAfterBlockedInteraction(GameTestHelper helper) {
        checkAlternateStands(helper, true);
    }

    @GameTest(template = "navopstests.room11x4x11", timeoutTicks = 240)
    public static void containerTriesNewSidesAfterBlockedInteraction(GameTestHelper helper) {
        checkAlternateStands(helper, false);
    }

    private static void checkAlternateStands(GameTestHelper helper, boolean keg) {
        for (int x = 1; x <= 9; x++) {
            for (int z = 1; z <= 9; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.SMOOTH_STONE);
            }
        }
        BlockPos stationPos = new BlockPos(5, 1, 5);
        BlockPos station = helper.absolutePos(stationPos);
        helper.setBlock(stationPos, keg ? Blocks.BARREL : Blocks.CHEST);
        for (int z = 4; z <= 6; z++) {
            helper.setBlock(new BlockPos(4, 1, z), Blocks.BARREL);
            helper.setBlock(new BlockPos(4, 2, z), Blocks.BARREL);
        }
        BlockPos start = new BlockPos(3, 1, 5);
        Resident resident = helper.spawn(ModEntities.RESIDENT.get(), start);
        WorkstationApproach approach = new WorkstationApproach();
        Set<BlockPos> destinations = new HashSet<>();
        Path[] lastIssued = {null};
        helper.runAtTickTime(5, () -> {
            resident.setNoAi(true);
            BlockPos startPos = helper.absolutePos(start);
            resident.setPos(startPos.getX() + 0.5D, startPos.getY(), startPos.getZ() + 0.5D);
            resident.setOnGround(true);
            resident.getNavigation().stop();
            destinations.add(startPos);
            if (NavOps.canInteract(resident, station, 3.0D)) {
                helper.fail("测试起点应被桶排挡住");
            }
        });
        helper.onEachTick(() -> {
            if (helper.getTick() <= 5) {
                return;
            }
            NavOps.Nav result = keg ? approach.work(resident, station, 3.0D, Speeds.normal())
                    : approach.approach(resident, station, 3.0D, Speeds.normal());
            if (result == NavOps.Nav.STUCK) {
                helper.fail("桶排侧面仍有可操作的站位，已经尝试 " + destinations);
            }
            if (result == NavOps.Nav.ARRIVED) {
                if (!NavOps.canInteract(resident, station, 3.0D) || destinations.size() < 3) {
                    helper.fail("应依次排除被挡的站位，再从另一侧操作目标");
                }
                if (destinations.stream().anyMatch(pos -> NavOps.blocked(resident, pos))) {
                    helper.fail("交互失败的站位不应加入全局寻路黑名单");
                }
                helper.succeed();
                return;
            }
            var path = resident.getNavigation().getPath();
            if (path != null && !path.isDone() && path != lastIssued[0]) {
                lastIssued[0] = path;
                BlockPos destination = path.getTarget();
                if (!destinations.add(destination)) {
                    helper.fail("本次交互重复选择失败站位 " + destination.toShortString());
                }
                if (keg && destinations.size() == 2) {
                    // A block placed after route planning must force a new side without poisoning the route.
                    helper.getLevel().setBlockAndUpdate(destination, Blocks.BARREL.defaultBlockState());
                    return;
                }
                // Simulate reaching the path endpoint so the test checks interaction and retry, not movement timing.
                resident.setPos(destination.getX() + 0.5D, destination.getY(), destination.getZ() + 0.5D);
                resident.setOnGround(true);
            }
        });
    }

    @GameTest(template = "navopstests.room11x4x11")
    public static void leisureAndDutyShareStandingClaims(GameTestHelper h) {
        var level = h.getLevel();
        var x = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(2, 1, 2));
        var y = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(3, 1, 2));
        var tile = h.absolutePos(new BlockPos(4, 1, 4));
        var target = tile.north();
        h.assertTrue(StandingClaims.holdLeisure(level, x, tile)
                && !StandingClaims.holdWork(level, y, tile, target), "读者已在前往的格子不能派人工作");
        StandingClaims.releaseLeisure(level, x, tile);
        h.assertTrue(StandingClaims.holdWork(level, y, tile, target)
                && !StandingClaims.holdLeisure(level, x, tile), "同刻释放，后到的阅读不能抢工位");
        h.assertTrue(StandingClaims.holdLeisure(level, y, tile), "职业切换，允许同人切换用途");
        StandingClaims.release(level, y.getUUID(), tile, target);
        h.assertTrue(!StandingClaims.available(level, x, tile), "旧工作结束不能清除新活动");
        h.assertTrue(StandingClaims.holdWork(level, y, tile, target), "可转入工作");
        StandingClaims.releaseLeisure(level, y, tile);
        h.assertTrue(!StandingClaims.available(level, x, tile), "旧闲暇结束不能清除新工作");
        h.runAtTickTime(13, () -> {
            h.assertTrue(StandingClaims.available(level, x, tile), "停止心跳后工作短租约自行过期");
            h.succeed();
        });
    }

    @GameTest(template = "navopstests.room11x4x11")
    public static void benchPathEndsAtChosenOperatorTile(GameTestHelper h) {
        BlockPos bench = new BlockPos(5, 1, 5);
        for (int x = 1; x <= 9; x++) {
            for (int z = 1; z <= 9; z++) h.setBlock(new BlockPos(x, 0, z), Blocks.SMOOTH_STONE);
        }
        h.setBlock(bench, Blocks.CRAFTING_TABLE);
        Resident worker = h.spawn(ModEntities.RESIDENT.get(), bench.west(3));
        // This checks the path selected for one explicit operator, not the random idle Goal.
        worker.setNoAi(true);
        var work = new WorkstationApproach();
        h.runAtTickTime(3, () -> {
            worker.setOnGround(true);
            BlockPos target = h.absolutePos(bench), stand = h.absolutePos(bench.west());
            h.assertTrue(work.work(worker, target, 3, Speeds.normal()) == NavOps.Nav.MOVING,
                    "The worker must first walk to the position");
            var path = worker.getNavigation().getPath();
            h.assertTrue(path != null && stand.equals(path.getTarget()), "Expected west tile "+stand+", got "+(path==null?"no path":path.getTarget()));
            var end = path.getEndNode();
            h.assertTrue(end != null && stand.equals(end.asBlockPos()),
                    "A reachable operator tile must not accept the vanilla path ending one block short");
            work.reset();
            worker.discard();
            h.succeed();
        });
    }

    @GameTest(template = "navopstests.room11x4x11")
    public static void adjacentWorkIsExclusiveAndRevalidated(GameTestHelper h) {
        BlockPos bench = new BlockPos(5, 1, 5);
        for (int x = 2; x <= 8; x++) {
            for (int z = 2; z <= 8; z++) h.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
        }
        h.setBlock(bench, Blocks.CRAFTING_TABLE);
        BlockPos target = h.absolutePos(bench);
        Resident a = h.spawn(ModEntities.RESIDENT.get(), bench.west());
        Resident b = h.spawn(ModEntities.RESIDENT.get(), bench.east());
        var left = new WorkstationApproach();
        var right = new WorkstationApproach();
        h.assertTrue(left.work(a, target, 3, 1) == NavOps.Nav.ARRIVED
                && right.work(b, target, 3, 1) == NavOps.Nav.MOVING && !right.operating(),
                "即使另一侧空着，一台设备也只能有一名操作者");
        h.assertTrue(StandingClaims.inUse(h.getLevel(), target, b)
                && StandingClaims.available(h.getLevel(), a, target.east()),
                "等待者不预占空位");
        left.reset();
        right.reset();
        h.assertTrue(right.work(b, target, 3, 1) == NavOps.Nav.ARRIVED, "结束后同刻可转交设备");
        b.moveTo(h.absolutePos(bench.east(2)).getBottomCenter());
        h.assertTrue(NavOps.canInteract(b, target, 3)
                && right.work(b, target, 3, 1) == NavOps.Nav.MOVING && !right.operating(),
                "在旧交互半径内被挤开也要停止工作");
        a.moveTo(b.position());
        Resident third = h.spawn(ModEntities.RESIDENT.get(), bench.east());
        var spare = new WorkstationApproach();
        h.assertTrue(spare.work(third, target, 3, 1) != NavOps.Nav.ARRIVED,
                "暂时离岗后保留的原站位不能被重复占用");
        right.reset();
        spare.reset();
        h.assertTrue(spare.work(third, target, 3, 1) == NavOps.Nav.ARRIVED, "撤销后开放原站位");
        a.moveTo(third.position());
        h.assertTrue(spare.work(third, target, 3, 1) != NavOps.Nav.ARRIVED && !spare.operating(),
                "重叠时不继续工作");
        h.setBlock(bench, Blocks.AIR);
        h.assertTrue(spare.work(third, target, 3, 1) == NavOps.Nav.STUCK, "工作台拆除时不继续工作");
        left.reset();
        h.succeed();
    }

    @GameTest(template = "navopstests.room11x4x11")
    public static void fullBagDoesNotDestroySupplies(GameTestHelper h) {
        var setup = com.bmf.bmfstown.gametest.AlchemyScaffold.prepareTown(h,
                new BlockPos(1, 0, 1), new BlockPos(9, 0, 9), 0);
        var town = setup.town();
        town.addZone(com.bmf.bmfstown.town.TownWandMode.WORK,
                new com.bmf.bmfstown.town.TownZone(java.util.UUID.randomUUID(), "藏书楼", town.min(), town.max()));
        var chest = setup.chest(h);
        var book = net.minecraft.world.item.Items.BOOK;
        var ink = net.minecraft.world.item.Items.INK_SAC;
        chest.setItem(0, new net.minecraft.world.item.ItemStack(book));
        chest.setItem(1, new net.minecraft.world.item.ItemStack(ink));
        var r = h.spawn(ModEntities.RESIDENT.get(), setup.chestRel().north());
        r.getIdentity().setTownId(town.id());
        r.getIdentity().setProfession(com.bmf.bmfstown.entity.profile.ProfessionType.SCHOLAR);
        r.setWorkMode(WorkMode.WRITE, null, null);
        r.syncClient();
        var bag = r.getInventory();
        for (int slot = 0; slot < bag.getContainerSize() - 1; slot++) {
            bag.setItem(slot, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COBBLESTONE, 64));
        }
        var goal = new ScholarGoal(r);
        goal.start();
        goal.tick(); // 到达料箱
        goal.tick(); // 开盖，但尚未取料
        var libraries = town.zonesForWrite(com.bmf.bmfstown.town.TownWandMode.WORK);
        var original = java.util.List.copyOf(libraries);
        libraries.clear();
        for (int i = 0; i < 15; i++) goal.tick();
        h.assertTrue(chest.countItem(book) == 1 && chest.countItem(ink) == 1
                && bag.countItem(book) == 0, "撤掉图书馆后不得从已开盖的旧料箱继续取书墨");
        libraries.addAll(original);
        for (int i = 0; i < 150; i++) goal.tick();
        h.assertTrue(chest.countItem(book) == 0 && bag.countItem(book) == 1
                && chest.countItem(ink) == 1 && bag.countItem(ink) == 0, "只剩一个空位时墨囊留在箱内");
        bag.setItem(0, net.minecraft.world.item.ItemStack.EMPTY);
        for (int i = 0; i < 150; i++) goal.tick();
        h.assertTrue(chest.countItem(ink) == 0 && bag.countItem(ink) == 1
                && bag.countItem(book) == 1 && r.getWritingBook().isEmpty(), "腾出格子只补缺料，无讲台不扣料");
        goal.stop();
        h.succeed();
    }

    @GameTest(template = "navopstests.room11x4x11")
    public static void twoWritersResumeActualManuscripts(GameTestHelper h) {
        var setup = com.bmf.bmfstown.gametest.AlchemyScaffold.prepareTown(h,
                new BlockPos(1, 0, 1), new BlockPos(9, 0, 9), 0);
        var town = setup.town();
        town.addZone(com.bmf.bmfstown.town.TownWandMode.WORK,
                new com.bmf.bmfstown.town.TownZone(java.util.UUID.randomUUID(), "藏书楼", town.min(), town.max()));
        BlockPos north = new BlockPos(5, 1, 3);
        BlockPos south = new BlockPos(5, 1, 6);
        h.setBlock(north, Blocks.LECTERN);
        var a = h.spawn(ModEntities.RESIDENT.get(), north.west());
        var b = h.spawn(ModEntities.RESIDENT.get(), south.west());
        var data = com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get();
        for (var r : java.util.List.of(a, b)) {
            r.getIdentity().setTownId(town.id());
            r.getIdentity().setProfession(com.bmf.bmfstown.entity.profile.ProfessionType.SCHOLAR);
            // Isolate the writing/lectern assertions from elective breaks.
            r.getStatus().setAxis(com.bmf.bmfstown.entity.profile.PersonalityAxis.FOCUS, 50);
            r.setWorkMode(WorkMode.WRITE, null, null);
            r.syncClient();
            var draft = new com.bmf.bmfstown.book.BookDraft.Perk("test_warrior", "warrior", 0, 30);
            var book = new net.minecraft.world.item.ItemStack(com.bmf.bmfstown.ModItems.WRITING_BOOK.get());
            book.set(data, com.bmf.bmfstown.book.BookContent.startWriting(town.id(),
                    r.getName().getString(), draft, 5000));
            r.setWritingBook(book);
        }
        var first = new ScholarGoal(a);
        var second = new ScholarGoal(b);
        first.start();
        second.start();
        var waitingDraft = b.getWritingBook();
        for (int i = 0; i < 12; i++) {
            first.tick();
            second.tick();
        }
        h.assertTrue(a.isScholarVisual() && !b.isScholarVisual() && b.getWritingBook() == waitingDraft
                && waitingDraft.get(data).progress() == 0, "单个讲台不共享，等待者原稿不丢且未推进");
        h.setBlock(south, Blocks.LECTERN);
        for (int i = 0; i < 125; i++) {
            first.tick();
            second.tick();
        }
        h.assertTrue(a.isScholarVisual() && b.isScholarVisual()
                && a.getWritingBook().get(data).progress() > 0 && b.getWritingBook().get(data).progress() > 0,
                "两名学者应使用各自面前的讲台");
        var manuscript = a.getWritingBook();
        var progress = manuscript.get(data).progress();
        a.moveTo(h.absolutePos(north.west(2)).getBottomCenter());
        for (int i = 0; i < 8; i++) first.tick();
        h.assertTrue(!a.isScholarVisual() && manuscript.get(data).progress() == progress, "未归位时停笔，不涨进度");
        a.moveTo(h.absolutePos(north.west()).getBottomCenter());
        for (int i = 0; i < 20; i++) first.tick();
        h.assertTrue(a.isScholarVisual() && manuscript == a.getWritingBook()
                && manuscript.get(data).progress() > progress, "归位后从原稿续写");
        var libraries = town.zonesForWrite(com.bmf.bmfstown.town.TownWandMode.WORK);
        var original = java.util.List.copyOf(libraries);
        libraries.clear();
        long stopped = manuscript.get(data).progress();
        for (int i = 0; i < 12; i++) first.tick();
        h.assertTrue(!a.isScholarVisual() && a.getWritingBook() == manuscript
                && manuscript.get(data).progress() == stopped, "撤掉图书馆但保留原讲台，旧认领必须停笔且保稿");
        libraries.addAll(original);
        for (int i = 0; i < 125; i++) first.tick();
        h.assertTrue(a.isScholarVisual() && a.getWritingBook() == manuscript
                && manuscript.get(data).progress() > stopped, "重划后仍可继续原稿");
        h.setBlock(north, Blocks.STONE);
        first.tick();
        h.assertTrue(!a.isScholarVisual(), "讲台被替换须停笔");
        first.stop();
        second.stop();
        h.succeed();
    }
}
