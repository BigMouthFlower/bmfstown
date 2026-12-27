package com.bmf.bmfstown.town;

import com.bmf.bmfstown.ModEffects;
import com.bmf.bmfstown.calendar.TownCalendar;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;

/** 首次成功食用只锁定共享纪元；区域的地理采样及推演从建镇成功开始。 */
public final class WhiteSeedOpening {
    public static final int MIN_YEARS = 50;
    public static final int MAX_YEARS = 250;
    public static final int TICKS_PER_SECOND = 20;

    private WhiteSeedOpening() {}

    /** 已锁定的全局 N；旧档只有 HistoryYears 时也沿用那个值。 */
    public static int lockedYears(ForeignVisitsData data) {
        if (data == null) return 0;
        int locked = data.world.whiteSeedYears;
        if (locked <= 0) locked = data.world.chronicle.years;
        return Math.max(0, locked);
    }

    /** 新档首次食用只锁定全世界纪元；这里不做区域采样。 */
    public static int consume(ServerPlayer player) {
        return consume(player, ForeignVisitsData.get(player.serverLevel()), TownCalendar.get(player.serverLevel()));
    }

    public static int consume(ServerPlayer player, ForeignVisitsData data) {
        return consume(player, data, new TownCalendar());
    }

    static int consume(ServerPlayer player, ForeignVisitsData data, TownCalendar calendar) {
        ServerLevel level = player.serverLevel();
        ForeignWorld world = data.world;
        int years = lockedYears(data);
        boolean firstLock = years <= 0;
        if (firstLock) {
            years = level.getRandom().nextIntBetweenInclusive(MIN_YEARS, MAX_YEARS);
            world.whiteSeedYears = years;
            data.setDirty();
        } else if (world.whiteSeedYears <= 0) {
            world.whiteSeedYears = years;
            data.setDirty();
        }

        if (firstLock && !hasExistingWorld(data)) {
            world.chronicle.years = years;
            long day = GuideProgress.seedDay(level.getServer().overworld());
            world.anchor = day;
            calendar.establishEra(level.getServer().overworld(), day, years);
        }

        applyEffect(player, years);
        GuideProgress.get(level).markWhiteSeedEaten(player);
        data.setDirty();
        return years;
    }

    /** 旧档已存在的外镇世界或已选定的前史都算既有世界，不能重演。 */
    static boolean hasExistingWorld(ForeignVisitsData data) {
        ForeignWorld world = data.world;
        if (world.chronicle.established()) return true;
        return world.anchor != Long.MIN_VALUE
                || !world.places.isEmpty()
                || !world.people.isEmpty()
                || !world.relations.isEmpty()
                || !world.discovered.isEmpty()
                || !world.hostFirstDay.isEmpty()
                || !world.nativeDeaths.isEmpty()
                || world.history.size() > 0
                || !data.factions.isEmpty();
    }

    private static void applyEffect(ServerPlayer player, int years) {
        long ticks = (long) Math.max(1, years) * TICKS_PER_SECOND;
        int duration = (int) Math.min(Integer.MAX_VALUE, ticks);
        player.removeEffect(ModEffects.PHOTOKERATITIS);
        player.addEffect(new MobEffectInstance(ModEffects.PHOTOKERATITIS, duration, 0));
    }
}
