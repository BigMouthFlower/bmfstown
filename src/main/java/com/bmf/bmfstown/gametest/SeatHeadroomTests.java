package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.SeatEntity;
import net.minecraft.core.BlockPos;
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
}
