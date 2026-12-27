package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.entity.NavOps;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public class HazardEscapeTests {
    @GameTest(template = "navopstests.room11x4x11")
    public static void escapeCampfire(GameTestHelper h) {
        escape(h, Blocks.CAMPFIRE, false);
    }

    @GameTest(template = "navopstests.room11x4x11")
    public static void escapeSoulCampfire(GameTestHelper h) {
        escape(h, Blocks.SOUL_CAMPFIRE, false);
    }

    @GameTest(template = "navopstests.room11x4x11")
    public static void escapeCampfireEdge(GameTestHelper h) {
        escape(h, Blocks.CAMPFIRE, true);
    }

    @GameTest(template = "navopstests.room11x4x11")
    public static void escapeMagma(GameTestHelper h) {
        escape(h, Blocks.MAGMA_BLOCK, false);
    }

    private static void floor(GameTestHelper h) {
        // A resident can walk off the old 9x9 platform before tick 20. Fill the template's
        // outer ring too, without replacing the GameTest control block or fixtures at its edge.
        for (int x = 0; x < 11; x++) {
            for (int z = 0; z < 11; z++) {
                BlockPos p = new BlockPos(x, 0, z);
                boolean interior = x > 0 && x < 10 && z > 0 && z < 10;
                if (interior || h.getLevel().getBlockState(h.absolutePos(p)).isAir()) h.setBlock(p, Blocks.STONE);
            }
        }
    }

    private static void escape(GameTestHelper h, Block hot, boolean edge) {
        floor(h);
        BlockPos center = new BlockPos(5, 1, 5);
        boolean magma = hot == Blocks.MAGMA_BLOCK;
        h.setBlock(magma ? center.below() : center, hot);
        BlockPos pos = h.absolutePos(center);
        var r = h.spawn(ModEntities.RESIDENT.get(), center.above());
        r.setPos(pos.getX() + (edge ? 1.08 : .5), pos.getY() + (magma ? 0 : .4375), pos.getZ() + .5);
        float initial = r.getHealth();
        h.assertTrue(r.getPathfindingMalus(PathType.DAMAGE_FIRE) < 0, "路径不得穿过火伤节点");
        h.assertTrue(r.getPathfindingMalus(PathType.DANGER_FIRE) >= 0, "必须仍能接近火堆");
        float[] escaped = {initial};
        h.runAtTickTime(20, () -> {
            h.assertTrue(r.isAlive() && !r.getBoundingBox().intersects(new AABB(pos)), "必须走离热源 " + r.position());
            h.assertTrue(r.getHealth() < initial, "应真实受到伤害");
            h.assertTrue(r.getY() >= pos.getY() && r.position().subtract(pos.getBottomCenter()).horizontalDistance() > .78,
                    "不能把单纯掉落当作走离 " + r.position());
            escaped[0] = r.getHealth();
        });
        h.runAtTickTime(60, () -> {
            h.assertTrue(r.isAlive() && r.getHealth() >= escaped[0], "走离后不能再次持续受到伤害");
            h.succeed();
        });
    }

    @GameTest(template = "navopstests.room11x4x11")
    public static void pathAvoidsBothFires(GameTestHelper h) {
        floor(h);
        BlockPos ordinary = new BlockPos(4, 1, 5);
        BlockPos soul = ordinary.east();
        h.setBlock(ordinary, Blocks.CAMPFIRE);
        h.setBlock(soul, Blocks.SOUL_CAMPFIRE);
        var r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(2, 1, 5));
        h.runAtTickTime(6, () -> {
            var path = r.getNavigation().createPath(h.absolutePos(new BlockPos(8, 1, 5)), 0);
            h.assertTrue(path != null && path.canReach(), "营火两侧有路，应能绕行");
            for (int i = 0; i < path.getNodeCount(); i++) {
                var p = path.getNodePos(i);
                h.assertFalse(NavOps.hazardousColumn(h.getLevel(), p), "路径不得直穿燃烧的火堆 " + p);
            }
            h.succeed();
        });
    }

    @GameTest(template = "navopstests.room11x4x11")
    public static void rejectHarmfulFeetHeadAndSupport(GameTestHelper h) {
        floor(h);
        BlockPos rel = new BlockPos(5, 1, 5);
        var pos = h.absolutePos(rel);
        for (Block block : new Block[]{Blocks.CAMPFIRE, Blocks.SOUL_CAMPFIRE, Blocks.MAGMA_BLOCK,
                Blocks.CACTUS, Blocks.WITHER_ROSE, Blocks.SWEET_BERRY_BUSH, Blocks.POWDER_SNOW,
                Blocks.LAVA, Blocks.FIRE, Blocks.SOUL_FIRE, Blocks.POINTED_DRIPSTONE}) {
            // 无法在任意地面放置的方块不驱动邻居更新，避免把掉落后的空气当作测试对象。
            if (block == Blocks.FIRE) h.setBlock(rel.below(), Blocks.NETHERRACK);
            if (block == Blocks.SOUL_FIRE) h.setBlock(rel.below(), Blocks.SOUL_SOIL);
            h.getLevel().setBlock(pos, block.defaultBlockState(), 2 | 16);
            h.assertTrue(NavOps.hazardousColumn(h.getLevel(), pos), "危险脚格 " + block);
            h.assertTrue(NavOps.hazardousColumn(h.getLevel(), pos.above()), "危险支撑 " + block);
            h.assertTrue(NavOps.hazardousColumn(h.getLevel(), pos.below()), "危险头顶 " + block);
            h.assertTrue(NavOps.findStandable(h.getLevel(), pos, 0, pos.getY(), pos.getY() + 1) == null,
                    "不得退回危险格或其顶面 " + block);
        }
        h.setBlock(rel, Blocks.CAMPFIRE.defaultBlockState().setValue(CampfireBlock.LIT, false));
        h.assertFalse(NavOps.hazardousColumn(h.getLevel(), pos), "熄灭的营火不能触发避险");
        h.setBlock(rel, Blocks.SOUL_CAMPFIRE);
        h.assertFalse(NavOps.hazardousColumn(h.getLevel(), pos.east()), "营火旁可以正常落座");
        h.succeed();
    }
}
