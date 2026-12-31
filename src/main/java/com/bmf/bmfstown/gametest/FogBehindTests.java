package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.eerie.FogBehindSpace;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class FogBehindTests {
    @GameTest(template = "fireworkstests.room13x6x11", skyAccess = true)
    public static void fixedHiddenFloorNoSideSearch(GameTestHelper test) {
        for (int x=3; x<=7; x++) for (int z=3; z<=7; z++) {
            test.setBlock(x, 0, z, Blocks.STONE);
            for (int y=1; y<=3; y++) test.setBlock(x, y, z, Blocks.AIR);
        }
        var p = test.makeMockPlayer(GameType.SURVIVAL);
        Vec3 start = Vec3.atBottomCenterOf(test.absolutePos(new BlockPos(5,1,5)));
        p.setPos(start); p.setYRot(0);
        var level = test.getLevel();
        Vec3 initial = FogBehindSpace.find(level,p,v -> true);
        test.assertTrue(initial != null && Math.abs(initial.x-start.x)<1e-6 && Math.abs(initial.z-start.z+.89)<1e-6,
                "the single supported position is 0.89 blocks behind, not beside the player");
        test.assertTrue(FogBehindSpace.find(level,p,v -> false)==null, "reject a position already visible to the camera");
        test.setBlock(5,2,4,Blocks.STONE);
        test.assertTrue(FogBehindSpace.find(level,p,v -> true)==null, "back to a wall: no alternative position");
        test.setBlock(5,2,4,Blocks.AIR);
        test.setBlock(5,0,4,Blocks.AIR);
        test.assertTrue(FogBehindSpace.find(level,p,v -> true)==null, "no hanging over a missing floor");
        test.setBlock(5,0,4,Blocks.STONE);
        test.setBlock(5,1,4,Blocks.WATER);
        test.assertTrue(FogBehindSpace.find(level,p,v -> true)==null, "no standing in a submerged space");
        test.succeed();
    }
}