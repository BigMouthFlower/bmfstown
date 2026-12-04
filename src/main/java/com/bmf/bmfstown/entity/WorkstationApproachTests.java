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
    public static void workbenchTriesNewSidesAfterBlockedInteraction(GameTestHelper helper) {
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
        helper.setBlock(stationPos, keg ? Blocks.BARREL : Blocks.CRAFTING_TABLE);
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
            NavOps.Nav result = keg ? approach.approachKeg(resident, station, 3.0D, Speeds.normal())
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
                // Simulate reaching the path endpoint so the test checks interaction and retry, not movement timing.
                resident.setPos(destination.getX() + 0.5D, destination.getY(), destination.getZ() + 0.5D);
                resident.setOnGround(true);
            }
        });
    }
}
