package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RainShelterTests {
    @GameTest(template = "buildingtests.void13x14x11", skyAccess = true)
    public static void shelterRequiresRealRoofAndPublicSpace(GameTestHelper h) {
        var level = h.getLevel();
        var spot = h.absolutePos(new BlockPos(5, 1, 5));
        var town = new Town(UUID.randomUUID(), "Dry test", "fixture",
                level.dimension().location().toString(), h.absolutePos(BlockPos.ZERO),
                h.absolutePos(new BlockPos(12, 12, 10)));
        h.setBlock(5, 0, 5, Blocks.STONE);
        h.setBlock(5, 3, 5, Blocks.AIR);
        h.setBlock(5, 10, 5, Blocks.STONE);
        h.assertTrue(!RainShelter.covered(level, town, spot), "Distant ceiling is not a nearby eave");
        h.setBlock(5, 10, 5, Blocks.AIR);
        h.setBlock(5, 4, 5, Blocks.OAK_PLANKS);
        h.assertTrue(RainShelter.covered(level, town, spot), "A real nearby roof qualifies");
        h.assertTrue(!RainShelter.covered(level, town, spot.east()), "No roof directly over the street");
        town.addZone(TownWandMode.HOUSING, new TownZone(UUID.randomUUID(), "Home", spot, spot.above(3)));
        h.assertTrue(!RainShelter.covered(level, town, spot), "Do not commandeer a home as a public shelter");
        h.succeed();
    }
}
