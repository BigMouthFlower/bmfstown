package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.UUID;

/** 用管理员入口固定到场条件，仍由真实广场活动从世界收集参与者、轮流发言。 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PlazaRosterTests {
    @GameTest(template = "fireworkstests.room13x6x11", batch = "plazaRoster")
    public static void twoActualParticipantsCanAnswer(GameTestHelper h) {
        var level = h.getLevel();
        long time = level.getDayTime();
        float rain = level.getRainLevel(1);
        BlockPos feet = new BlockPos(1, 1, 1);
        for (int x = 1; x <= 5; x++) for (int z = 1; z <= 4; z++) {
            h.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            h.setBlock(new BlockPos(x, 1, z), Blocks.AIR);
            h.setBlock(new BlockPos(x, 2, z), Blocks.AIR);
        }
        var spot = h.absolutePos(feet);
        var max = h.absolutePos(new BlockPos(5, 1, 4));
        var town = new Town(UUID.randomUUID(), "Plaza", "GameTest",
                level.dimension().location().toString(), spot.below(), max.above());
        var zone = new TownZone(UUID.randomUUID(), "Plaza", spot, max);
        town.addZone(TownWandMode.PLAZA, zone);
        var towns = TownSaveData.get(level);
        towns.add(town);
        try {
            level.setDayTime(time - Math.floorMod(time, 24000L) + 6000);
            level.setRainLevel(0);
            Resident a = h.spawn(ModEntities.RESIDENT.get(), feet);
            Resident b = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(2, 1, 3));
            Resident idle = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(2, 1, 4));
            idle.getIdentity().setTownId(town.id());
            idle.getMemoryState().addImpression("starving", 1, 35, "");
            for (Resident r : List.of(a, b)) {
                r.getIdentity().setTownId(town.id());
                r.setNoAi(false);
                var goal = r.getLeisureGoal();
                h.assertTrue(goal.requestSocialTest(LeisureGoal.SocialTest.PLAZA, level) == LeisureGoal.TestResult.QUEUED
                        && goal.canUse(), "应能开始广场活动");
                goal.start();
                var visit = (PlazaGatherActivity) goal.currentVisit();
                r.moveTo(visit.gatheringSpot().getBottomCenter());
                goal.tick();
                h.assertTrue(goal.gatheringIn(zone), "应实际到场");
                r.getMemoryState().addImpression("starving", 1, 35, "");
            }
            h.assertTrue(!a.getBoundingBox().intersects(b.getBoundingBox()), "两位参与者不占同一脚位");
            var data = Friendships.get(level);
            h.assertTrue(!Resident.isSameTown(a, a), "广场不能改变同镇判定的排己语义");
            h.assertTrue(a.getLeisureGoal().requestSocialTest(LeisureGoal.SocialTest.TALK, level)
                    == LeisureGoal.TestResult.STARTED, "仅有两人聚集时，主持者也必须在参与名单内");
            h.assertTrue(!data.hasMet(a.getUUID(), b.getUUID()), "只有开场不能相识");
            h.assertTrue(a.getLeisureGoal().requestSocialTest(LeisureGoal.SocialTest.TALK, level)
                    == LeisureGoal.TestResult.STARTED, "另一人应能接话");
            h.assertTrue(data.days(a.getUUID(), b.getUUID()) == 1, "应只给实际交谈的两人记一天");
            h.assertTrue(!data.hasMet(a.getUUID(), idle.getUUID()) && !data.hasMet(b.getUUID(), idle.getUUID()),
                    "同镇且同地点但未参与广场活动者只能旁听");
        } finally {
            towns.remove(town.id().toString(), null);
            level.setDayTime(time);
            level.setRainLevel(rain);
        }
        h.succeed();
    }
}
