package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.chronicle.Friendships.Pair;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.SeatEntity;
import com.bmf.bmfstown.event.Occurrence;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.CampfireBlockEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;

/** 一刻内只收集真实落座活动。收尾只核对活跃火旁的人，不扫描城镇，不借谈话间隔推算时长。 */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class SeatPresence {
    static final int REQUIRED_TICKS = 100;
    private static final Map<ServerLevel, Map<CampfireBlockEntity, Hearth>> ACTIVE = new IdentityHashMap<>();

    private SeatPresence() {}

    private record Seat(Resident resident, CampfireRestActivity visit, SeatEntity vehicle, UUID town) {
        boolean valid(ServerLevel level, BlockPos fire) {
            return resident.level() == level && resident.getVehicle() == vehicle && !resident.isRemoved()
                    && town.equals(resident.getIdentity().townId()) && resident.boundTown() != null
                    && resident.hurtTime == 0 && !resident.isOnFire() && !resident.isInLava()
                    && level.hasChunkAt(vehicle.blockPosition()) && visit.stillSeated(resident, level, fire);
        }
    }

    static final class Streak {
        private int ticks;
        private long last, day;
        private UUID town, lowSeat, highSeat;

        boolean count(long now, long today, UUID home, UUID first, UUID second) {
            if (ticks > 0 && now == last) return false;
            boolean continues = ticks > 0 && last + 1 == now && today == day && home.equals(town)
                    && first.equals(lowSeat) && second.equals(highSeat);
            last = now;
            day = today;
            town = home;
            lowSeat = first;
            highSeat = second;
            ticks = continues ? Math.min(ticks + 1, REQUIRED_TICKS + 1) : 1;
            return ticks == REQUIRED_TICKS;
        }
    }

    private static final class Hearth {
        final Map<UUID, Seat> heartbeats = new HashMap<>();
        final Map<Pair, Streak> streaks = new HashMap<>();
        long tick;

        void finish(ServerLevel level, CampfireBlockEntity fire, long day) {
            heartbeats.values().removeIf(seat -> !seat.valid(level, fire.getBlockPos()));
            for (var a : heartbeats.entrySet()) {
                for (var b : heartbeats.entrySet()) {
                    if (a.getKey().compareTo(b.getKey()) >= 0) continue;
                    Seat low = a.getValue(), high = b.getValue();
                    if (!low.town.equals(high.town) || !low.resident.hasLineOfSight(high.resident)
                            || !high.resident.hasLineOfSight(low.resident)) continue;
                    Pair pair = Pair.of(a.getKey(), b.getKey());
                    Streak streak = streaks.computeIfAbsent(pair, ignored -> new Streak());
                    if (streak.count(tick, day, low.town, low.vehicle.getUUID(), high.vehicle.getUUID())) {
                        completePairDay(level, pair, low.town, day);
                    }
                }
            }
            streaks.values().removeIf(streak -> streak.last != tick);
            heartbeats.clear();
        }
    }

    static void observe(Resident resident, ServerLevel level, CampfireRestActivity visit,
                        BlockPos pos, SeatEntity seat) {
        UUID town = resident.getIdentity().townId();
        if (town == null || resident.getIdentity().isForeignVisitor() || resident.hurtTime > 0
                || !level.hasChunkAt(pos) || !(level.getBlockEntity(pos) instanceof CampfireBlockEntity fire)) return;
        Hearth hearth = ACTIVE.computeIfAbsent(level, ignored -> new IdentityHashMap<>())
                .computeIfAbsent(fire, ignored -> new Hearth());
        if (hearth.tick != level.getGameTime()) hearth.heartbeats.clear();
        hearth.tick = level.getGameTime();
        hearth.heartbeats.put(resident.getUUID(), new Seat(resident, visit, seat, town));
    }

    @SubscribeEvent
    public static void endTick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        var fires = ACTIVE.get(level);
        if (fires == null) return;
        long day = TownCalendar.absoluteDay(level);
        fires.entrySet().removeIf(entry -> {
            var fire = entry.getKey();
            Hearth hearth = entry.getValue();
            if (hearth.tick != level.getGameTime() || fire.isRemoved() || !level.hasChunkAt(fire.getBlockPos())
                    || level.getBlockEntity(fire.getBlockPos()) != fire) return true;
            hearth.finish(level, fire, day);
            return hearth.streaks.isEmpty();
        });
        if (fires.isEmpty()) ACTIVE.remove(level);
    }

    /** 方块实体身份可区分同址重建；显式失效另覆盖同刻熄灭并重燃。 */
    public static void invalidate(CampfireBlockEntity fire) {
        var fires = ACTIVE.get(fire.getLevel());
        if (fires != null) fires.remove(fire);
    }

    @SubscribeEvent
    public static void unload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) ACTIVE.remove(level);
    }

    @Occurrence(value = "life.fire.shared_day", resumes = "leisure.campfire", topic = "life.familiar")
    private static boolean completePairDay(ServerLevel level, Pair pair, UUID town, long day) {
        return FamiliarFaces.get(level).remember(pair, town, day);
    }
}
