package com.bmf.bmfstown.entity.domain;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.entity.SmithRepairSocial;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.leisure.FamiliarFaces;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

/** Observes the social effect boundary without fabricating a production repair. */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SmithRepairSocialTests {
    @GameTest(template = "smoketests.empty3x3x3", batch = "smithSocialRepair")
    public static void smithRepairMoodIsDailyAcrossSmithsAndFamiliarityIsPairwise(GameTestHelper h) {
        var level = h.getLevel();
        long savedTime = level.getDayTime();
        long faceDay = FamiliarFaces.get(level).save(new net.minecraft.nbt.CompoundTag(),
                level.registryAccess()).getLong("Day");
        long day = Math.max(faceDay, com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(level));
        if (day > com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(level)) level.setDayTime(day * 24000L + 6000L);
        try {
            verifyHandoff(h, level);
        } finally {
            level.setDayTime(savedTime);
        }
        h.succeed();
    }

    private static void verifyHandoff(GameTestHelper h, net.minecraft.server.level.ServerLevel level) {
        var smith = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(0, 1, 0));
        var other = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(0, 1, 1));
        var customer = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(1, 1, 0));
        var town = UUID.randomUUID();
        for (var r : java.util.List.of(smith, other, customer)) {
            r.setNoAi(true);
            r.getIdentity().setTownId(town);
            r.getIdentity().setProfession(r == customer ? ProfessionType.WARRIOR : ProfessionType.BLACKSMITH);
            r.getStatus().ensureGenerated(r, level);
        }
        int mood = customer.getStatus().baseMood(), smithMood = smith.getStatus().baseMood();
        h.assertTrue(FamiliarFaces.rank(level, smith, customer) == 0, "no contact before repair");
        SmithRepairSocial.completed(level, smith, customer, ItemStack.EMPTY);
        h.assertTrue(customer.getStatus().baseMood() == mood, "empty outcome grants nothing");
        var gear = new ItemStack(Items.IRON_CHESTPLATE);
        SmithRepairSocial.completed(level, smith, customer, gear);
        h.assertTrue(customer.getStatus().baseMood() == mood + 3, "first repair gives exactly three mood");
        h.assertTrue(smith.getStatus().baseMood() == smithMood, "the smith receives no mood");
        h.assertTrue(FamiliarFaces.rank(level, smith, customer) == 1, "successful handoff is a meeting");
        SmithRepairSocial.completed(level, smith, customer, gear);
        h.assertTrue(FamiliarFaces.rank(level, smith, customer) == 1, "one day of meeting per pair");
        SmithRepairSocial.completed(level, other, customer, gear);
        h.assertTrue(customer.getStatus().baseMood() == mood + 3 && FamiliarFaces.rank(level, other, customer) == 1,
                "another smith can become familiar but cannot grant a second mood reward");
    }

    private SmithRepairSocialTests() {}
}
