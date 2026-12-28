package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.chronicle.Friendships.Pair;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;

/** 仅把已在做事的本镇人按同处配对；不从职业、选区重叠或行走目标猜测参与。 */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class SharedPresence {
    private static final int STEP = 5;
    private static final Map<ServerLevel, SharedPresence> ACTIVE = new IdentityHashMap<>();
    private final Map<UUID, Work> working = new HashMap<>();
    private final Map<UUID, Look> looking = new HashMap<>();
    private final Map<Place, Map<UUID, Sample>> groups = new HashMap<>();
    private final Map<Pair, Streak> streaks = new HashMap<>();

    private SharedPresence() {}

    private enum Action { WORK, PLAZA, READING, DRINK }
    private record Place(Action activity, UUID town, UUID venue) {}
    private record Sample(Resident resident, Object participation, long tick) {}
    private record Look(UUID place, UUID town, BlockPos position, long tick, long day) {}

    private static final class Work {
        final BlockPos station;
        long tick;
        int consecutive;
        Work(BlockPos station) { this.station = station.immutable(); }
    }

    static final class Streak {
        private Place place;
        private Object low, high;
        private long last, day;
        private int samples;

        boolean count(Place site, Object a, Object b, long now, long today) {
            if (samples > 0 && now == last) return false;
            boolean continues = now - last == STEP && site.equals(place) && today == day && a == low && b == high;
            last = now;
            day = today;
            place = site;
            low = a;
            high = b;
            samples = continues ? samples + 1 : 1;
            return samples == (site.activity == Action.WORK ? 3 : 9);
        }
    }

    private static boolean safe(ServerLevel level, Resident r) {
        return r.level() == level && r.isAlive() && !r.isRemoved() && !r.isNoAi() && !r.isSleeping()
                && !r.getIdentity().isForeignVisitor() && r.getIdentity().townId() != null
                && !r.isOnFire() && !r.isInLava() && !r.isUnderThreat() && r.hurtTime == 0
                && r.boundTown() != null && r.boundTown().containsEntity(r.blockPosition());
    }

    /** 生产 Goal 已在工作位实际操作。断刻、换工作位或卸载使本段工时失效。 */
    public static void worked(Resident resident, BlockPos station) {
        record(resident,station,true);
    }

    /** Sitting with an active batch can count as working together, not as bodily labour. */
    public static void attending(Resident resident,BlockPos station) { record(resident,station,false); }

    private static void record(Resident resident,BlockPos station,boolean productive) {
        if (station == null || !(resident.level() instanceof ServerLevel level)
                || !resident.blockPosition().closerThan(station, 4) || !level.hasChunkAt(station)) return;
        if(productive) com.bmf.bmfstown.entity.profile.HungerSystem.worked(resident);
        var state = ACTIVE.computeIfAbsent(level, ignored -> new SharedPresence());
        long now = level.getGameTime();
        UUID id = resident.getUUID();
        Work work = state.working.get(id);
        if (work == null || now < work.tick || now - work.tick > 1 || !station.equals(work.station)) {
            work = new Work(station);
            state.working.put(id, work);
        }
        if (work.consecutive == 0 || work.tick != now) {
            work.tick = now;
            if (work.consecutive < 10 && ++work.consecutive == 10 && safe(level, resident)) {
                LifeStories.worked(level, resident);
            }
        }
    }

    private static boolean visible(Resident a, Resident b) {
        return EncounterGeometry.within(a, b, 6, 2.5) && EncounterGeometry.mutualSight(a, b);
    }

    /** 两人各自确认看过同一造物，且相隔不超过一秒、先到者仍在原处，才算共同参观。 */
    @Occurrence(value = "life.building.shared_day", resumes = "life.building.attention", topic = "life.familiar")
    public static void observeBuilding(ServerLevel level, Resident resident, UUID place) {
        if (place == null || !safe(level, resident)) return;
        long now = level.getGameTime(), day = TownCalendar.absoluteDay(level);
        UUID town = resident.getIdentity().townId();
        var state = ACTIVE.computeIfAbsent(level, ignored -> new SharedPresence());
        state.looking.forEach((id, seen) -> {
            if (!id.equals(resident.getUUID()) && seen.day == day && now >= seen.tick && now - seen.tick <= 20
                    && town.equals(seen.town) && place.equals(seen.place)
                    && level.getEntity(id) instanceof Resident other && safe(level, other)
                    && town.equals(other.getIdentity().townId()) && other.blockPosition().closerThan(seen.position, 1.5)
                    && visible(resident, other)) {
                FamiliarFaces.get(level).remember(Pair.of(id, resident.getUUID()), town, day);
            }
        });
        state.looking.put(resident.getUUID(), new Look(place, town, resident.blockPosition(), now, day));
    }

    @SubscribeEvent
    public static void observe(EntityTickEvent.Post event) {
        if (event.getEntity() instanceof Resident r && r.level() instanceof ServerLevel level) observeActivity(level, r);
    }

    static void observeActivity(ServerLevel level, Resident r) {
        long now = level.getGameTime();
        if (now % STEP != 0) return;
        var current = r.getLeisureGoal().currentVisit();
        if (current instanceof PlazaGatherActivity plaza) {
            var town = r.boundTown();
            if (town == null) return;
            for (var site : town.zones(com.bmf.bmfstown.town.TownWandMode.PLAZA)) {
                if (plaza.attending(r, level, site)) {
                    sample(level, r, Action.PLAZA, site, plaza);
                    break;
                }
            }
        } else if (current instanceof LibraryReadActivity reading) {
            var site = reading.readingRoom(r, level);
            if (site != null) sample(level, r, Action.READING, site, reading);
        } else if (current instanceof TavernVisitActivity tavern) {
            var site = tavern.afterDrink(r, level);
            if (site != null) sample(level, r, Action.DRINK, site, tavern);
        } else if (current == null) {
            var state = ACTIVE.get(level);
            if (state == null) return;
            Work work = state.working.get(r.getUUID());
            if (work != null && work.tick == now) sample(level, r, Action.WORK, null, work);
        }
    }

    private static void sample(ServerLevel level, Resident r, Action action, TownZone zone, Object participation) {
        if (!safe(level, r)) return;
        var state = ACTIVE.computeIfAbsent(level, ignored -> new SharedPresence());
        var site = new Place(action, r.getIdentity().townId(), zone == null ? null : zone.id());
        state.groups.computeIfAbsent(site, ignored -> new HashMap<>())
                .put(r.getUUID(), new Sample(r, participation, level.getGameTime()));
    }

    @Occurrence(value = "life.activity.shared_day", topic = "life.familiar")
    private void settle(ServerLevel level, Place place, Map<UUID, Sample> observers, long now, long day) {
        observers.values().removeIf(s -> s.tick != now || !safe(level, s.resident)
                || !place.town.equals(s.resident.getIdentity().townId()));
        for (var a : observers.entrySet()) {
            for (var b : observers.entrySet()) {
                if (a.getKey().compareTo(b.getKey()) >= 0) continue;
                Sample first = a.getValue(), second = b.getValue();
                if (first.participation instanceof Work x && second.participation instanceof Work y
                        && !x.station.closerThan(y.station, 7)) continue;
                if (!visible(first.resident, second.resident)) continue;
                Pair pair = Pair.of(a.getKey(), b.getKey());
                if (streaks.computeIfAbsent(pair, ignored -> new Streak())
                        .count(place, first.participation, second.participation, now, day)) {
                    FamiliarFaces.get(level).remember(pair, place.town, day);
                }
            }
        }
    }

    @SubscribeEvent
    public static void finish(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.getGameTime() % STEP != 0) return;
        var state = ACTIVE.get(level);
        if (state == null) return;
        long now = level.getGameTime(), day = TownCalendar.absoluteDay(level);
        state.groups.forEach((place, group) -> state.settle(level, place, group, now, day));
        state.groups.clear();
        state.streaks.values().removeIf(s -> s.last != now);
        state.working.values().removeIf(work -> work.tick != now);
        state.looking.values().removeIf(seen -> now < seen.tick || now - seen.tick > 20);
        if (state.streaks.isEmpty() && state.working.isEmpty() && state.looking.isEmpty()) ACTIVE.remove(level);
    }

    @SubscribeEvent
    public static void leave(EntityLeaveLevelEvent event) {
        if (!(event.getEntity() instanceof Resident r) || !(event.getLevel() instanceof ServerLevel level)) return;
        var state = ACTIVE.get(level);
        if (state == null) return;
        UUID id = r.getUUID();
        state.working.remove(id);
        state.looking.remove(id);
        state.groups.values().forEach(group -> group.remove(id));
        state.streaks.keySet().removeIf(pair -> pair.contains(id));
    }

    @SubscribeEvent
    public static void unload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) ACTIVE.remove(level);
    }
}
