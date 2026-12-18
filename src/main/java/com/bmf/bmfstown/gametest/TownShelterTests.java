package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.town.TownShelters;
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
public final class TownShelterTests {
    private static final String ROOM = "fireworkstests.room13x6x11";

    @GameTest(template = ROOM)
    public static void physicalBellsShareShelterStateOnlyWithinTheirTown(GameTestHelper h) {
        var level = h.getLevel();
        var towns = TownSaveData.get(level);
        var a0 = h.absolutePos(new BlockPos(2, 1, 2));
        var a1 = h.absolutePos(new BlockPos(5, 1, 5));
        var b0 = h.absolutePos(new BlockPos(9, 1, 2));
        var a = new Town(UUID.randomUUID(), "shelter-a", "a", level.dimension().location().toString(), a0, a1);
        var b = new Town(UUID.randomUUID(), "shelter-b", "b", level.dimension().location().toString(), b0, b0);
        towns.add(a);
        towns.add(b);
        try {
            level.setBlockAndUpdate(a0, Blocks.BELL.defaultBlockState());
            level.setBlockAndUpdate(a1, Blocks.BELL.defaultBlockState());
            level.setBlockAndUpdate(b0, Blocks.BELL.defaultBlockState());
            h.assertTrue(TownShelters.toggleAt(level, a0) == TownShelters.Toggle.NO_REGION, "No refuge, no activation");
            a.addZone(TownWandMode.SAFE_ZONE, new TownZone(UUID.randomUUID(), "refuge", a0, a1));
            h.assertTrue(TownShelters.toggleAt(level, a0) == TownShelters.Toggle.ENABLED, "Activate at first bell");
            h.assertTrue(TownShelters.active(level, a) && !TownShelters.active(level, b), "Town-local state");
            level.setBlockAndUpdate(a0, Blocks.AIR.defaultBlockState());
            h.assertTrue(TownShelters.toggleAt(level, a0) == TownShelters.Toggle.OUTSIDE && TownShelters.active(level, a),
                    "Breaking original bell must not clear refuge state");
            h.assertTrue(TownShelters.toggleAt(level, b0) == TownShelters.Toggle.NO_REGION && TownShelters.active(level, a),
                    "Other towns cannot change this state");
            h.assertTrue(TownShelters.toggleAt(level, a1) == TownShelters.Toggle.DISABLED && !TownShelters.active(level, a),
                    "Second bell can clear the same state");
        } finally {
            if (TownShelters.active(level, a)) TownShelters.toggleAt(level, a1);
            towns.remove(a.id().toString(), null);
            towns.remove(b.id().toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 240)
    public static void civilianWalksToReachableShelterWithoutTeleporting(GameTestHelper h) {
        var level = h.getLevel();
        var towns = TownSaveData.get(level);
        var start = h.absolutePos(new BlockPos(2, 1, 3));
        var bell = h.absolutePos(new BlockPos(2, 1, 7));
        var min = h.absolutePos(new BlockPos(7, 1, 2));
        var max = h.absolutePos(new BlockPos(10, 2, 5));
        var town = new Town(UUID.randomUUID(), "shelter-route", "a", level.dimension().location().toString(),
                h.absolutePos(new BlockPos(1, 1, 1)), h.absolutePos(new BlockPos(11, 4, 8)));
        var zone = new TownZone(UUID.randomUUID(), "reachable", min, max);
        town.addZone(TownWandMode.SAFE_ZONE, zone);
        towns.add(town);
        // Borrow only the template footprint; stamp an unobstructed, solid public route.
        for (int x = 1; x <= 11; x++) {
            for (int z = 1; z <= 6; z++) {
                h.setBlock(x, 0, z, Blocks.STONE);
                h.setBlock(x, 1, z, Blocks.AIR);
                h.setBlock(x, 2, z, Blocks.AIR);
                h.setBlock(x, 3, z, Blocks.AIR);
            }
        }
        h.setBlock(2, 0, 7, Blocks.STONE);
        level.setBlockAndUpdate(bell, Blocks.BELL.defaultBlockState());
        var resident = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(2, 1, 3));
        resident.getIdentity().setTownId(town.id());
        h.assertTrue(TownShelters.toggleAt(level, bell) == TownShelters.Toggle.ENABLED, "Refuge activated");
        h.runAfterDelay(1, () -> h.assertTrue(resident.blockPosition().distSqr(start) < 4, "No instantaneous jump"));
        h.succeedWhen(() -> {
            h.assertTrue(zone.contains(resident.blockPosition()), "Civilian must actually arrive within refuge, actual=" + resident.blockPosition() + " zone=" + zone.min() + ".." + zone.max() + " alive=" + resident.isAlive() + " bound=" + (resident.boundTown() == town) + " sleeping=" + resident.isSleeping());
            TownShelters.toggleAt(level, bell);
            towns.remove(town.id().toString(), null);
        });
    }
    @GameTest(template = ROOM, timeoutTicks = 420)
    public static void civilianEventuallyChecksNinthShelterAfterSealedNearerZones(GameTestHelper h) {
        var level = h.getLevel();
        var towns = TownSaveData.get(level);
        var bell = h.absolutePos(new BlockPos(1, 1, 7));
        var town = new Town(UUID.randomUUID(), "shelter-fair-sweep", "a", level.dimension().location().toString(),
                h.absolutePos(new BlockPos(1, 1, 1)), h.absolutePos(new BlockPos(11, 4, 8)));
        for (int x = 1; x <= 11; x++) for (int z = 1; z <= 8; z++) {
            h.setBlock(x, 0, z, Blocks.STONE);
            for (int y = 1; y <= 3; y++) h.setBlock(x, y, z, Blocks.AIR);
        }
        // Eight independently painted one-cell refuges: standable floors but each lacks headroom.
        for (int i = 0; i < 8; i++) {
            int x = 2 + i % 4, z = 2 + 3 * (i / 4);
            h.setBlock(x, 2, z, Blocks.STONE);
            var cell = h.absolutePos(new BlockPos(x, 1, z));
            town.addZone(TownWandMode.SAFE_ZONE, new TownZone(UUID.randomUUID(), "blocked-" + i, cell, cell));
        }
        var end = h.absolutePos(new BlockPos(10, 1, 4));
        var refuge = new TownZone(UUID.randomUUID(), "ninth", end, end);
        town.addZone(TownWandMode.SAFE_ZONE, refuge);
        towns.add(town);
        level.setBlockAndUpdate(bell, Blocks.BELL.defaultBlockState());
        var r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(2, 1, 4));
        r.getIdentity().setTownId(town.id());
        h.assertTrue(TownShelters.toggleAt(level, bell) == TownShelters.Toggle.ENABLED, "physical bell enables refuge");
        h.succeedWhen(() -> {
            h.assertTrue(refuge.contains(r.blockPosition()), "must walk into the ninth refuge at " + end + "; got " + r.blockPosition());
            TownShelters.toggleAt(level, bell);
            towns.remove(town.id().toString(), null);
        });
    }

}
