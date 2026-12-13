package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.SkillType;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.BeforeBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

/** 实际的实体存读与服务端 AI；未模拟的日期在夹具中构造，不推进真实世界。 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ResidentPauseTests {
    private static final String ROOM = "smoketests.empty3x3x3";
    private static final String BATCH = "resident_local_pause";
    private static long originalTime;

    @BeforeBatch(batch = BATCH)
    public static void setup(ServerLevel level) {
        originalTime = level.getDayTime();
        level.setDayTime(100L * 24000L + 2500L);
    }

    @AfterBatch(batch = BATCH)
    public static void restore(ServerLevel level) {
        level.setDayTime(originalTime);
    }

    /** 独立触发同一个生产入口，不将测试访客放进真实访问总账。 */
    private static final class Probe extends Resident {
        Probe(ServerLevel level) {
            super(ModEntities.RESIDENT.get(), level);
        }
        void step() {
            customServerAiStep();
        }
    }

    private static CompoundTag saved(ServerLevel level, long elapsedTicks, int personalDay, boolean legacy) {
        Probe resident = new Probe(level);
        resident.getStatus().ensureGenerated(resident, level);
        resident.getStatus().setMood(63);
        resident.getStatus().setHunger(19);
        resident.getInventory().setItem(0, new ItemStack(Items.BREAD, 2));
        CompoundTag tag = resident.saveWithoutId(new CompoundTag());
        CompoundTag status = tag.getCompound("Domains").getCompound("Status");
        status.putInt("LastSettledDay", personalDay);
        status.putInt("SettleOffset", 0);
        status.putInt("LastFedDay", personalDay);
        status.putInt("LastSleptNightK", personalDay - 1);
        status.putInt("SleepChargedNightK", personalDay - 1);
        status.putInt("DailyDelta", 5);
        if (!legacy) {
            status.putLong("LastSimulationTick", level.getGameTime() - elapsedTicks);
            status.putLong("LastSimulationTime", personalDay * 24000L + 2000L);
        }
        return tag;
    }

    private static Probe load(GameTestHelper h, CompoundTag tag) {
        Probe r = new Probe(h.getLevel());
        r.load(tag);
        r.setPos(h.absolutePos(new BlockPos(1, 1, 1)).getCenter());
        return r;
    }

    @GameTest(template = ROOM, batch = BATCH)
    public static void gapIsPersonalNotTownWide(GameTestHelper h) {
        var level = h.getLevel();
        var absent = load(h, saved(level, 12L * 24000L, 88, false));
        var present = load(h, saved(level, 1L, 88, false));
        absent.step();
        present.step();
        var status = absent.getStatus().save();
        h.assertTrue(status.getInt("LastSettledDay") == 100 && status.getInt("SleepChargedNightK") == 99,
                "missed boundaries must be consumed without replay");
        h.assertTrue(status.getInt("LastSleptNightK") == 87 && status.getInt("LastFedDay") == 88
                && status.getInt("PausedFoodDays") == 12, "do not invent sleep or meals");
        h.assertTrue(status.getInt("DailyDelta") == 0 && absent.getStatus().mood() == 63
                && absent.getStatus().thoughts().isEmpty(), "absence created a reaction");
        h.assertTrue(absent.getStatus().hunger() == 19 && absent.getInventory().countItem(Items.BREAD) == 2,
                "offline time consumed provisions");
        h.assertTrue(!present.getStatus().thoughts().isEmpty(), "daytime jump on a ticking neighbor must still settle");
        var restored = load(h, absent.saveWithoutId(new CompoundTag()));
        restored.step();
        h.assertTrue(restored.getStatus().save().getInt("PausedFoodDays") == 12
                && restored.getStatus().thoughts().isEmpty(), "reload replayed the gap");
        h.succeed();
    }

    @GameTest(template = ROOM, batch = BATCH)
    public static void legacyAgeAndSleepAreNotReplayed(GameTestHelper h) {
        var tag = saved(h.getLevel(), 0L, 10, true);
        CompoundTag identity = tag.getCompound("Domains").getCompound("Identity");
        identity.putLong("BirthDay", -6000L);
        identity.putLong("LifespanDays", 6050L);
        var r = load(h, tag);
        r.step();
        h.assertTrue(!r.isDeadOrDying() && r.getHealth() > 0F, "returning must not simulate an old-age death");
        h.assertTrue(r.getIdentity().birthDay() == -6000L && r.getIdentity().lifespanDays() == 6050L,
                "calendar and lifespan must remain factual");
        h.assertTrue(r.getStatus().thoughts().isEmpty()
                && r.getStatus().save().getInt("SleepChargedNightK") == 99, "legacy accumulated sleepless nights");
        h.succeed();
    }

    @GameTest(template = ROOM, batch = BATCH)
    public static void sameDayUnloadPreservesAllowanceAndGrace(GameTestHelper h) {
        var tag = saved(h.getLevel(), 5000L, 100, false);
        var status = tag.getCompound("Domains").getCompound("Status");
        status.putInt("Hunger", 0);
        long now = h.getLevel().getDayTime();
        status.putLong("LastSimulationTime", now - 2000L);
        tag.putLong("HungerZeroSince", now - 2100L);
        var r = load(h, tag);
        r.getInventory().clearContent();
        r.step();
        var out = r.saveWithoutId(new CompoundTag());
        h.assertTrue(out.getLong("HungerZeroSince") == now - 101L, "active grace changed during absence");
        h.assertTrue(r.getStatus().thoughts().isEmpty() && r.getStatus().save().getInt("DailyDelta") == 5,
                "same-day load must not reset daily limits or starve");
        h.succeed();
    }

    @GameTest(template = ROOM, batch = BATCH)
    public static void guestIsNotAHostWorker(GameTestHelper h) {
        var r = load(h, saved(h.getLevel(), 1L, 100, false));
        r.getIdentity().setProfession(ProfessionType.BOOKKEEPER);
        r.syncClient();
        var job = new com.bmf.bmfstown.entity.BookkeeperGoal(r);
        r.setBookkeeperFindTarget(r.blockPosition());
        h.assertTrue(job.canUse() && job.canContinueToUse(), "local bookkeeper should accept this task");
        r.setBookkeeperFindTarget(null);
        r.getIdentity().markForeignVisit(UUID.randomUUID(), UUID.randomUUID());
        int before = r.getGrowth().skillXp(SkillType.BOOKKEEPING);
        for (int tick = 1; tick <= 105; tick++) {
            r.tickCount = tick;
            r.step();
        }
        r.setBookkeeperFindTarget(r.blockPosition());
        h.assertTrue(!r.jobSuspended() && !r.isForaging() && !job.canUse() && !job.canContinueToUse(),
                "a guest cannot take local jobs even outside temporary schedule interruptions");
        h.assertTrue(r.getGrowth().skillXp(SkillType.BOOKKEEPING) == before, "host must not train visitor as bookkeeper");
        h.succeed();
    }
}
