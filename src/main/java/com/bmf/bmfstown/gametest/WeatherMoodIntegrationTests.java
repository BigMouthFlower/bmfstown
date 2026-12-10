package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.entity.profile.WeatherPref;
import com.bmf.bmfstown.preference.PreferenceContent;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** 验证真正的居民感知路径，不直接调用喜好匹配或结算函数。 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class WeatherMoodIntegrationTests {
    private WeatherMoodIntegrationTests() {}

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 120)
    public static void actualWeatherSenseAndIndependentDayLedger(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        long oldTime = level.getDayTime();
        float oldRain = level.getRainLevel(1f);
        level.setRainLevel(1f);
        float oldThunder = level.getThunderLevel(1f);
        Resident r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(1, 1, 1));
        int x = r.blockPosition().getX(), z = r.blockPosition().getZ();
        BlockPos pos = new BlockPos(x, 120, z);
        BlockPos roof = pos.above(3);
        var oldRoof = level.getBlockState(roof);
        try {
            r.setNoAi(true);
            r.moveTo(x + .5, pos.getY(), z + .5, 0f, 0f);
            r.getStatus().ensureGenerated(r, level);
            r.getStatus().setAxis(PersonalityAxis.HOPE, 50);
            r.getStatus().setAxis(PersonalityAxis.COURAGE, 50);
            r.getStatus().setMood(50);
            ListTag base = new ListTag();
            base.add(entry("rain", true));
            base.add(entry("thunder", false));
            CompoundTag v1 = new CompoundTag(), owner = new CompoundTag();
            v1.putInt("Version", 1);
            v1.put("Base", base);
            owner.put("PreferenceState", v1);
            r.getPrefs().preferenceState().load(owner, false);
            r.refreshPreferences(level);
            h.assertTrue(r.getStatus().mood() == 50, "载入和解析不能产生奖励");
            level.setRainLevel(1f); level.setThunderLevel(0f);
            h.assertTrue(WeatherPref.experiencedAt(level, pos) == WeatherPref.RAIN,
                    "平原实机雨条件不成立: " + level.getBiome(pos).unwrapKey());
            level.setBlockAndUpdate(roof, Blocks.STONE.defaultBlockState());
            scan(h, r, level, 50, "屋檐不生雨奖");
            level.setBlockAndUpdate(roof, oldRoof);
            scan(h, r, level, 53, "首日端到端喜欢雨+3");
            scan(h, r, level, 53, "相同天气同日只结算一次");
            level.setThunderLevel(1f);
            scan(h, r, level, 50, "同日另一个天气独立厌雷-3");
            scan(h, r, level, 50, "重复雷暴不扣分");
            level.setDayTime(oldTime + 24000L);
            scan(h, r, level, 47, "跨日相同雷暴无需先转天晴");
        } finally {
            level.setBlockAndUpdate(roof, oldRoof);
            level.setRainLevel(oldRain);
            level.setThunderLevel(oldThunder);
            level.setDayTime(oldTime);
            r.discard();
        }
        h.succeed();
    }
    private static CompoundTag entry(String weather, boolean likes) {
        CompoundTag tag = new CompoundTag();
        tag.putString("Id", PreferenceContent.own("weather", weather)); tag.putBoolean("Likes", likes);
        return tag;
    }
    private static void scan(GameTestHelper h, Resident r, ServerLevel level, int expected, String context) {
        for (int i = 0; i < 100; i++) r.getStatus().tickSenses(r, level);
        int actual = r.getStatus().mood();
        BmfTown.LOGGER.info("[PreferenceWeatherMoodQA] {} day={} emotion={} expected={}",
                context, Math.floorDiv(level.getDayTime(), 24000L), actual, expected);
        h.assertTrue(actual == expected, context + ": expected=" + expected + " actual=" + actual);
    }
}
