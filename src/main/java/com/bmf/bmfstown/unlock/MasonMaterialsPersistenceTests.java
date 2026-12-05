package com.bmf.bmfstown.unlock;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.material.MasonMaterials;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MasonMaterialsPersistenceTests {
    @GameTest(template = "salvagetests.empty3x3x3")
    public static void oldTownMigrationDoesNotSeedNewOrRelockedTowns(GameTestHelper helper) {
        var level = helper.getLevel();
        var townData = TownSaveData.get(level);
        var oldTown = town(helper, 0);
        var newTown = town(helper, 7);
        var state = new UnlockState();
        var granite = MasonMaterials.Family.GRANITE.unlockId();
        townData.add(oldTown);
        try {
            state.migrateMasonMaterials(level);
            helper.assertTrue(state.isUnlocked(oldTown.id(), granite), "Upgrade preserves legacy exchange");
            for (var family : MasonMaterials.Family.values()) {
                if (!family.usesCommonStone()) {
                    helper.assertTrue(!state.isUnlocked(oldTown.id(), family.unlockId()),
                            "Legacy exchange does not seed new family recovery knowledge");
                }
            }
            helper.assertTrue(state.save(new CompoundTag(), level.registryAccess()).getBoolean("MasonMaterialsMigrated"),
                    "Migration flag persists alongside unlocks");
            townData.add(newTown);
            state.lock(level, oldTown.id(), granite);
            state.migrateMasonMaterials(level);
            helper.assertTrue(!state.isUnlocked(oldTown.id(), granite), "Migration must not override a deliberate relock");
            helper.assertTrue(!state.isUnlocked(newTown.id(), granite), "New towns learn separately after upgrade");
        } finally {
            townData.remove(oldTown.id().toString(), null);
            townData.remove(newTown.id().toString(), null);
        }
        helper.succeed();
    }

    private static Town town(GameTestHelper helper, int x) {
        return new Town(UUID.randomUUID(), "Migration test", "tester",
                helper.getLevel().dimension().location().toString(),
                helper.absolutePos(new BlockPos(x, 0, 0)), helper.absolutePos(new BlockPos(x + 3, 4, 3)));
    }
}
