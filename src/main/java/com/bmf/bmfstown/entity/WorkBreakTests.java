package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Server scheduler contracts, separate from natural player-observed frequency. */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class WorkBreakTests {
    private static final String ROOM = "smoketests.empty3x3x3";
    private WorkBreakTests() {}

    private static Resident smith(GameTestHelper h) {
        Resident r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(1,1,1));
        r.getIdentity().setProfession(ProfessionType.BLACKSMITH);
        r.getStatus().setAxis(PersonalityAxis.CHRONO, 50);
        r.getStatus().setAxis(PersonalityAxis.FOCUS, 0);
        r.syncClient();
        return r;
    }

    private static void duringWorkday(GameTestHelper h, Runnable body) {
        ServerLevel level = h.getLevel();
        long prior = level.getDayTime();
        try {
            // Synchronous: no tick or yield while the fixture uses its local time of day.
            level.setDayTime(Math.floorDiv(prior, 24000L) * 24000L + 6000L);
            body.run();
        } finally {
            level.setDayTime(prior);
        }
        h.succeed();
    }

    private static CompoundTag state(Resident r) {
        return r.getPersistentData().getCompound(WorkBreaks.STATE);
    }

    private static void beginSavedWindow(Resident r, ServerLevel level) {
        CompoundTag data = new CompoundTag();
        data.putLong("until", level.getGameTime()+400);
        data.putLong("next", level.getGameTime()+600);
        data.putLong("day", Math.floorDiv(level.getDayTime(), 24000L));
        data.putString("job", r.getProfession().getSerializedName());
        r.getPersistentData().put(WorkBreaks.STATE, data);
    }

    @GameTest(template = ROOM)
    public static void focusThresholdDoesNotOpenBreakOrClaimWork(GameTestHelper h) {
        duringWorkday(h, () -> {
            Resident r = smith(h);
            for (int focus : new int[]{40, 50, 100}) {
                r.getStatus().setAxis(PersonalityAxis.FOCUS, focus);
                for (int i=0; i<16; ++i) {
                    h.assertFalse(WorkBreaks.defer(r,h.getLevel(),80),"A focused worker deferred at "+focus);
                }
                h.assertFalse(WorkBreaks.active(r,h.getLevel()),"Unscheduled focused-worker break");
            }
        });
    }

    @GameTest(template = ROOM)
    public static void oneOpportunitySurvivesGoalRestartAndEntityReload(GameTestHelper h) {
        duringWorkday(h, () -> {
            ServerLevel level = h.getLevel();
            double chance = com.bmf.bmfstown.entity.profile.PersonalityFormulas.goofChance(0);
            for (boolean expected : new boolean[]{false,true}) {
                if (expected && chance <= 0 || !expected && chance >= 1) continue;
                long seed = 0;
                while (seed < 65536 && (RandomSource.create(seed).nextDouble() < chance) != expected) ++seed;
                h.assertTrue(seed < 65536,"No deterministic fixture seed for "+chance);
                RandomSource actual = RandomSource.create(seed);
                RandomSource reference = RandomSource.create(seed);
                reference.nextDouble();
                Resident r = smith(h);
                boolean result = WorkBreaks.defer(r,level,80,actual);
                h.assertTrue(result == expected,"Wrong first draw for seed "+seed);
                if (chance == 0) {
                    h.assertFalse(WorkBreaks.active(r,level),"Configured zero chance opened a break");
                    continue;
                }
                CompoundTag saved = state(r).copy();
                h.assertTrue(saved.getLong("next") >= level.getGameTime()+80,
                        "A work opportunity did not schedule its next eligible time");
                if (result) {
                    int lo = Config.AXIS_GOOF_SESSION_MIN.get();
                    int duration = lo + reference.nextInt(Math.max(1, Config.AXIS_GOOF_SESSION_MAX.get()-lo+1));
                    h.assertTrue(saved.getLong("until") == level.getGameTime()+duration,
                            "Break length diverges from configured range");
                }
                for (int i=0; i<32; ++i) {
                    h.assertTrue(WorkBreaks.defer(r,level,80,actual) == result,"Repeated poll changed its decision");
                }
                h.assertTrue(saved.equals(state(r)),"Polling advanced persisted decision/deadline");
                CompoundTag serialized = r.saveWithoutId(new CompoundTag());
                // Load into a different unregistered entity: no duplicate UUID or chunk mutation.
                Resident restored = ModEntities.RESIDENT.get().create(level);
                h.assertTrue(restored != null,"Could not create fixture resident");
                restored.load(serialized);
                h.assertTrue(saved.equals(state(restored)),"Reload lost the cooldown/window");
                h.assertTrue(WorkBreaks.defer(restored,level,80,actual) == result && saved.equals(state(restored)),
                        "Reload offered an extra draw or ended the active window");
                h.assertTrue(actual.nextLong() == reference.nextLong(),"Restart/reload consumed extra random numbers");
            }
        });
    }

    @GameTest(template = ROOM)
    public static void staleWindowDoesNotSurviveDayOrProfessionChange(GameTestHelper h) {
        duringWorkday(h, () -> {
            ServerLevel level = h.getLevel();
            Resident r = smith(h);
            beginSavedWindow(r,level);
            if (Config.AXIS_GOOF_PERCENT.get() == 0) {
                h.assertFalse(WorkBreaks.active(r,level),"Configured zero chance retained a legacy break");
                return;
            }
            h.assertTrue(WorkBreaks.active(r,level),"Known valid saved window was ignored");
            level.setDayTime(level.getDayTime()+24000);
            h.assertFalse(WorkBreaks.active(r,level),"Previous workday window leaked into next day");

            beginSavedWindow(r,level);
            r.changeProfession(ProfessionType.ALCHEMIST);
            r.syncClient();
            h.assertFalse(WorkBreaks.active(r,level),"Occupation change retained old job's break");
            r.changeProfession(ProfessionType.BLACKSMITH);
            r.syncClient();
            h.assertFalse(WorkBreaks.active(r,level),"Changing back resurrected a cancelled break");
        });
    }

    @GameTest(template = ROOM)
    public static void dangerAndExpiryReleaseTheWorker(GameTestHelper h) {
        duringWorkday(h, () -> {
            ServerLevel level = h.getLevel();
            Resident r = smith(h);
            beginSavedWindow(r,level);
            state(r).putLong("until",level.getGameTime());
            h.assertFalse(WorkBreaks.active(r,level),"Deadline must be exclusive");

            beginSavedWindow(r,level);
            r.hurtTime = 4;
            h.assertFalse(WorkBreaks.active(r,level),"An injured resident stayed on break");
            r.hurtTime = 0;
            h.assertFalse(WorkBreaks.active(r,level),"Interrupted break resumed after danger");
        });
    }
}
