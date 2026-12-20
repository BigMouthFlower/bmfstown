package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.entity.profile.PersonalityFormulas;
import com.bmf.bmfstown.town.HostileEncounters;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;

/** Server-side scheduling only. Jobs call this at a safe boundary, never while carrying work. */
public final class WorkBreaks {
    static final String STATE = "bmfstown:work_break";
    private WorkBreaks() {}

    static boolean onProductionShift(Resident r, ServerLevel level) {
        if (!com.bmf.bmfstown.calendar.TownCalendar.get(level).isWorkday(level)) return false;
        int[] window = r.workWindow();
        long t = Math.floorMod(level.getDayTime(), 24000L);
        return window[0] <= window[1] ? t >= window[0] && t < window[1] : t >= window[0] || t < window[1];
    }

    private static boolean unavailable(Resident r, ServerLevel level) {
        return r.localDutyBlocked() || r.isSleepRoutineActive() || r.isSleeping()
                || r.isNightForMe(level) || r.isForaging() || !r.isAlive()
                || r.isUnderThreat() || r.getTarget() != null || r.hurtTime > 0
                || r.isShelterHazardEscaping() || r.isOnFire() || r.isInWaterOrBubble()
                || r.getPendingReturn() != null || r.getBookkeeperFindTarget() != null
                || r.getFollowResidentId() != null || WarriorDuty.local(r)
                || HostileEncounters.inBattle(level, r.boundTown());
    }

    public static boolean active(Resident r, ServerLevel level) {
        CompoundTag data = r.getPersistentData().getCompound(STATE);
        if (level.getGameTime() >= data.getLong("until")) return false;
        if (!r.getProfession().getSerializedName().equals(data.getString("job"))
                || Math.floorDiv(level.getDayTime(), 24000L) != data.getLong("day")
                || PersonalityFormulas.goofChance(r.axisValue(PersonalityAxis.FOCUS)) <= 0
                || unavailable(r, level)) {
            cancel(r);
            return false;
        }
        return true;
    }

    static void cancel(Resident r) {
        CompoundTag data = r.getPersistentData().getCompound(STATE);
        if (data.contains("until")) data.remove("until");
    }

    /** One tick of real writing or copying at a lectern, including fractional work credit.
     * Stored on the scholar, so switching manuscripts, crossing midnight or reloading a chunk
     * neither resets the interval nor creates a new opportunity. Finishing a book takes priority. */
    static boolean afterScholarWorkTick(Resident r, ServerLevel level) {
        int interval = Math.max(1, Config.CRAFT_TICKS_PER_ITEM.get());
        CompoundTag persistent = r.getPersistentData();
        CompoundTag data = persistent.getCompound(STATE);
        if (!persistent.contains(STATE)) persistent.put(STATE, data);
        int worked = Math.clamp(data.getInt("scholarWritingTicks"), 0, interval - 1) + 1;
        data.putInt("scholarWritingTicks", worked < interval ? worked : 0);
        return worked >= interval && defer(r, level, interval);
    }

    /** True means elective work should yield. A break is not a job, reservation or item transfer. */
    static boolean defer(Resident r, ServerLevel level, int interval) {
        return defer(r, level, interval, level.getRandom());
    }

    static boolean defer(Resident r, ServerLevel level, int interval, net.minecraft.util.RandomSource random) {
        if (active(r, level)) return true;
        long now = level.getGameTime();
        CompoundTag data = r.getPersistentData().getCompound(STATE);
        if (data.contains("next") && now < data.getLong("next")) return false;
        double chance = PersonalityFormulas.goofChance(r.axisValue(PersonalityAxis.FOCUS));
        if (chance <= 0 || unavailable(r, level)) return false;
        long next = now + Math.max(1, interval);
        data.putLong("next", next);
        r.getPersistentData().put(STATE, data);
        if (random.nextDouble() >= chance) return false;
        int min = Config.AXIS_GOOF_SESSION_MIN.get();
        int max = Math.max(min, Config.AXIS_GOOF_SESSION_MAX.get());
        int session = min + random.nextInt(max - min + 1);
        data.putLong("until", now + session);
        // Let a shift get some actual work after a successful break, even if poll/Goal restarted.
        data.putLong("next", now + session + Math.max(1, interval));
        data.putLong("day", Math.floorDiv(level.getDayTime(), 24000L));
        data.putString("job", r.getProfession().getSerializedName());
        return true;
    }
}
