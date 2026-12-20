package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.town.GuardSquads;
import com.bmf.bmfstown.town.HostileEncounters;
import net.minecraft.server.level.ServerLevel;

/** Calendar uses world time; only explicitly assigned local warriors take scheduled shifts. */
public final class WarriorDuty {
    private WarriorDuty() {}
    public static boolean local(Resident r) {
        return r.level() instanceof ServerLevel && r.getIdentity().profession() == com.bmf.bmfstown.entity.profile.ProfessionType.WARRIOR && r.getIdentity().townId() != null
                && !r.getIdentity().isForeignVisitor() && !r.getIdentity().isWanderer();
    }
    public static boolean onShift(boolean night, long time) {
        return night == (Math.floorMod(time, 24000L) >= 12000L);
    }
    public static boolean scheduled(Resident r) {
        return local(r) && onShift(GuardSquads.night(r), r.level().getDayTime());
    }
    private record Battle(long tick, boolean active) {}
    private static final java.util.Map<com.bmf.bmfstown.town.Town,Battle> CACHE = new java.util.WeakHashMap<>();
    public static boolean mobilized(Resident r) {
        if (!local(r) || !(r.level() instanceof ServerLevel level)) return false;
        var town = r.boundTown();
        if (town == null || !town.containsEntity(r.blockPosition())) return false;
        long tick = level.getGameTime();
        var state = CACHE.get(town);
        if (state == null || state.tick() != tick) {
            state = new Battle(tick, HostileEncounters.inBattle(level,town)); CACHE.put(town,state);
        }
        return state.active();
    }
    public static boolean errandsBlocked(Resident r) {
        return r.getWorkMode() == WorkMode.FOLLOW || mobilized(r);
    }
    public static boolean active(Resident r) {
        return local(r) && (r.getWorkMode() == WorkMode.FOLLOW || scheduled(r) || mobilized(r));
    }
    public static int sleepStart(boolean night) { return night ? 2000 : 14000; }
    public static int sleepEnd(boolean night) { return sleepStart(night) + 8000; }
    public static int period(long time, int start) { return (int)Math.floorDiv(time-start,24000L); }
}
