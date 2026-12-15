package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.SeatEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SeatHeadroomTests {
    @GameTest(template = "buildingtests.void13x14x11", skyAccess = true)
    public static void slabUnderCeilingCannotTrapPatron(GameTestHelper h) {
        for (int i=2; i<=8; i++) for (int j=2; j<=8; j++) h.setBlock(i,0,j,Blocks.STONE);
        var local = new BlockPos(5,2,5);
        var anchor = h.absolutePos(local);
        h.setBlock(local.below(), Blocks.BARREL);
        h.setBlock(local, Blocks.SPRUCE_SLAB);
        h.setBlock(local.above(2), Blocks.SPRUCE_PLANKS);
        Resident r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(4,1,5));
        r.setNoAi(true);
        h.assertTrue(!SeatEntity.usableFurniture(r,anchor) && SeatEntity.seat(r,anchor)==null,
                "bar top below loft ceiling has no passenger headroom");
        h.setBlock(local.above(2), Blocks.AIR);
        var seat = SeatEntity.seat(r,anchor);
        h.assertTrue(seat!=null && r.getVehicle()==seat, "unobstructed lower slab remains usable");
        r.stopRiding();
        h.setBlock(local.above(2), Blocks.SPRUCE_PLANKS);
        h.assertTrue(!seat.mountResident(r), "the player may have placed a roof while the patron was away");
        h.setBlock(local.above(2), Blocks.AIR);
        h.assertTrue(seat.mountResident(r), "empty original seat can be used again");
        h.setBlock(local.above(2), Blocks.SPRUCE_PLANKS);
        seat.tick();
        h.assertTrue(!r.isPassenger() && seat.isRemoved(), "roof placement invalidates occupied seat");
        h.assertTrue(!r.isInWall(), "dismount chooses available standing space, not the roof");
        h.succeed();
    }

    @GameTest(template = "buildingtests.void13x14x11", skyAccess = true)
    public static void eachStairFacesAwayFromItsHighHalf(GameTestHelper h) {
        int i = 0;
        for (var back : Direction.Plane.HORIZONTAL) {
            var local = new BlockPos(3 + 4 * (i % 2), 1, 3 + 4 * (i / 2));
            i++;
            var pos = h.absolutePos(local);
            h.setBlock(local.below(), Blocks.STONE);
            h.setBlock(local, Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, back));
            var boxes = h.getLevel().getBlockState(pos).getCollisionShape(h.getLevel(), pos).toAabbs();
            double dx = back.getStepX() * .25, dz = back.getStepZ() * .25;
            h.assertTrue(boxes.stream().anyMatch(box -> box.contains(.5 + dx, .75, .5 + dz))
                    && boxes.stream().noneMatch(box -> box.contains(.5 - dx, .75, .5 - dz)),
                    "fixture must have a high back and open front " + back);
            var rider = h.spawn(ModEntities.RESIDENT.get(), local.above());
            rider.setNoAi(true);
            rider.setYBodyRot(back.toYRot());
            var seat = SeatEntity.seat(rider, pos, pos.relative(back));
            h.assertTrue(seat != null, "valid stair " + back);
            h.runAfterDelay(27, () -> {
                float front = back.getOpposite().toYRot();
                h.assertTrue(rider.getVehicle() == seat && near(rider.yBodyRot, front) && near(rider.yHeadRot, front),
                        "stair back must override the activity target " + back);
            });
        }
        h.runAfterDelay(29, h::succeed);
    }

    @GameTest(template = "buildingtests.void13x14x11", skyAccess = true)
    public static void seatAnchorMayBeReservedByOnlyOneSeat(GameTestHelper h) {
        var local = new BlockPos(5, 1, 5);
        var pos = h.absolutePos(local);
        for (var at : new BlockPos[]{local, local.east(), local.south()}) h.setBlock(at.below(), Blocks.STONE);
        h.setBlock(local, Blocks.OAK_STAIRS);
        h.setBlock(local.east(), Blocks.SPRUCE_SLAB);
        var a = h.spawn(ModEntities.RESIDENT.get(), local.above());
        var b = h.spawn(ModEntities.RESIDENT.get(), local.east().above());
        a.setNoAi(true);
        b.setNoAi(true);
        var seat = SeatEntity.seat(a, pos);
        h.assertTrue(seat != null && SeatEntity.seat(b, pos) == null, "stair collision at late mount");
        a.stopRiding();
        h.assertTrue(SeatEntity.seat(b, pos) == null && seat.mountResident(a), "reserved while collecting drinks");
        var adjacent = SeatEntity.seat(b, pos.east());
        h.assertTrue(adjacent != null, "adjacent anchor is independent");
        adjacent.evict();
        seat.evict();
        var later = SeatEntity.seat(b, pos);
        h.assertTrue(later != null, "same tick reuse after eviction");
        var ground = SeatEntity.sitOnGround(a, pos.south());
        h.assertTrue(ground != null && SeatEntity.sitOnGround(b, pos.south()) == null, "ground anchor guarded too");
        h.succeed();
    }

    private static boolean near(float angle, float expected) {
        return Math.abs(Mth.wrapDegrees(angle - expected)) < 0.1F;
    }

    @GameTest(template = "buildingtests.void13x14x11", skyAccess = true)
    public static void seatedFocusTurnsBothAndReturnsToFire(GameTestHelper h) {
        for (int i = 2; i <= 8; i++) for (int j = 1; j <= 7; j++) h.setBlock(i, 0, j, Blocks.STONE);
        var hearth = new BlockPos(5, 1, 5);
        h.setBlock(hearth, Blocks.CAMPFIRE);
        var lhs = new BlockPos(3, 1, 3);
        var rhs = new BlockPos(7, 1, 3);
        var a = h.spawn(ModEntities.RESIDENT.get(), lhs);
        var b = h.spawn(ModEntities.RESIDENT.get(), rhs);
        var behind = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(2, 1, 2));
        for (Resident r : java.util.List.of(a, b, behind)) r.setNoAi(true);
        var left = SeatEntity.sitOnGround(a, h.absolutePos(lhs), h.absolutePos(hearth));
        var right = SeatEntity.sitOnGround(b, h.absolutePos(rhs), h.absolutePos(hearth));
        h.assertTrue(left != null && right != null, "both seats available");
        h.runAfterDelay(26, () -> {
            left.ping();
            right.ping();
            h.assertTrue(near(a.yBodyRot, -45) && near(b.yBodyRot, 45), "sit towards shared hearth");
            h.assertTrue(!SeatEntity.canConverse(a, behind) && !SeatEntity.canConverse(behind, a),
                    "cannot turn through a seat back");
            h.assertTrue(SeatEntity.canConverse(a, b), "diagonal neighbours can converse");
            SeatEntity.faceEachOther(a, b, 14);
        });
        h.runAfterDelay(35, () -> {
            h.assertTrue(near(a.yHeadRot, -90) && near(b.yHeadRot, 90), "both look at each other");
            h.assertTrue(near(a.yBodyRot, -63) && near(b.yBodyRot, 63), "bodies turn less than heads");
        });
        h.runAfterDelay(50, () -> {
            h.assertTrue(near(a.yBodyRot, -45) && near(a.yHeadRot, -45)
                    && near(b.yBodyRot, 45) && near(b.yHeadRot, 45), "return to fire on expiry");
            SeatEntity.faceEachOther(a, b, 60);
        });
        h.runAfterDelay(56, () -> {
            h.assertTrue(near(a.yHeadRot, -90), "second focus active");
            b.stopRiding();
        });
        h.runAfterDelay(63, () -> {
            h.assertTrue(!b.isPassenger() && a.getVehicle() == left && near(a.yHeadRot, -45),
                    "dismount cancels the other resident's focus");
            h.succeed();
        });
    }
}
