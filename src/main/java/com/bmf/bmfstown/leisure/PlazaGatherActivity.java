package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.entity.NavOps;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.domain.EventSpecs;
import com.bmf.bmfstown.entity.domain.MemoryState;
import com.bmf.bmfstown.entity.profile.WeatherPref;
import com.bmf.bmfstown.social.DialogEngine;
import com.bmf.bmfstown.social.DialogRegistry;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.AABB;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** 黄昏到广场，轮流用已有气泡谈起各自遇过的日常小事。 */
final class PlazaGatherActivity implements LeisureActivity {
    private TownZone zone;
    private BlockPos spot;
    private int walkTicks;
    private boolean gathered;
    private long visitDay;
    private UUID lastSpeaker;
    private Sparring sparring;

    static boolean withinWindow(long dayTime, int start, int end) {
        long time = Math.floorMod(dayTime, 24000L);
        return time >= start && time < end;
    }

    private static boolean weatherAndTime(ServerLevel level) {
        // 社交窗口跟世界时钟对齐，每个人的作息偏移只管自己的睡觉和上班。
        return withinWindow(level.getDayTime(), Config.PLAZA_START.get(), Config.PLAZA_END.get())
                && WeatherPref.current(level) == WeatherPref.CLEAR;
    }

    static boolean mayVisit(int mood, int minimum, long lastDay, long today, boolean clear) {
        return clear && mood >= minimum && lastDay != today;
    }

    @Override
    public boolean canStart(Resident resident, ServerLevel level) {
        var town = resident.boundTown();
        this.visitDay = TownCalendar.absoluteDay(level);
        if (town == null || !resident.getMainHandItem().isEmpty()
                || !mayVisit(resident.getStatus().mood(), Config.PLAZA_MIN_MOOD.get(),
                        resident.getStatus().lastPlazaDay(), this.visitDay, weatherAndTime(level))) {
            return false;
        }
        this.zone = town.zones(TownWandMode.PLAZA).stream()
                .min(Comparator.comparingDouble(candidate -> center(candidate).distSqr(resident.blockPosition())))
                .orElse(null);
        return this.zone != null;
    }

    @Override
    public boolean start(Resident resident, ServerLevel level) {
        BlockPos center = center(this.zone);
        var random = resident.getRandom();
        BlockPos around = center.offset(random.nextInt(5) - 2, 0, random.nextInt(5) - 2);
        this.spot = NavOps.findStandable(level, around, 6, this.zone.min().getY(), this.zone.max().getY(),
                null, this.zone::contains);
        return this.spot != null;
    }

    private static BlockPos center(TownZone zone) {
        BlockPos min = zone.min();
        BlockPos max = zone.max();
        return min.offset((max.getX() - min.getX()) / 2, (max.getY() - min.getY()) / 2,
                (max.getZ() - min.getZ()) / 2);
    }

    @Override
    public boolean tick(Resident resident, ServerLevel level) {
        var town = resident.boundTown();
        if (town == null || !weatherAndTime(level) || TownCalendar.absoluteDay(level) != this.visitDay
                || !town.zones(TownWandMode.PLAZA).contains(this.zone)) {
            abort(resident, level);
            return false;
        }
        if (!this.gathered) {
            NavOps.Nav nav = NavOps.approach(resident, this.spot, 0.85D, Speeds.normal());
            if (++this.walkTicks > 300 || nav == NavOps.Nav.STUCK) {
                abort(resident, level);
                return false;
            }
            if (nav == NavOps.Nav.ARRIVED && this.zone.contains(resident.blockPosition())) {
                this.gathered = true;
                resident.getNavigation().stop();
                resident.getStatus().markPlazaVisit(this.visitDay);
            }
            return true;
        }

        if (this.sparring != null) {
            if (this.sparring.tick(resident, level, this.zone, this.visitDay)) {
                return true;
            }
            this.sparring = null;
        }
        if (level.getGameTime() % Config.PLAZA_TALK_INTERVAL.get() == 0) {
            converse(resident, level);
        }
        return true;
    }

    private void converse(Resident resident, ServerLevel level) {
        List<Resident> gathering = participants(resident, level);
        gathering.sort(Comparator.comparing(Resident::getUUID));
        if (!gathering.contains(resident) || !maySpeak(gathering.size()) || gathering.getFirst() != resident) {
            return;
        }
        if (level.random.nextInt(Config.PLAZA_SPAR_ONE_IN.get()) == 0 && trySpar(level, gathering)) {
            return;
        }
        talk(level, gathering);
    }

    private List<Resident> participants(Resident resident, ServerLevel level) {
        return level.getEntitiesOfClass(Resident.class, AABB.encapsulatingFullBlocks(this.zone.min(), this.zone.max()),
                other -> Resident.isSameTown(resident, other) && other.isAlive()
                        && this.zone.contains(other.blockPosition()) && other.getLeisureGoal().gatheringIn(this.zone));
    }

    boolean testTalk(Resident resident, ServerLevel level) {
        if (!readyForTest(resident, level)) {
            return false;
        }
        List<Resident> gathering = participants(resident, level);
        return maySpeak(gathering.size()) && talk(level, gathering);
    }

    boolean testSpar(Resident resident, ServerLevel level) {
        if (!readyForTest(resident, level) || !canSpar(resident)) {
            return false;
        }
        return participants(resident, level).stream().filter(other -> other != resident && canSpar(other))
                .min(Comparator.comparingDouble(resident::distanceToSqr))
                .map(opponent -> {
                    startSpar(resident, opponent);
                    return true;
                }).orElse(false);
    }

    private boolean readyForTest(Resident resident, ServerLevel level) {
        var town = resident.boundTown();
        return this.gathered && !isSparring() && town != null && this.zone.contains(resident.blockPosition())
                && town.zones(TownWandMode.PLAZA).contains(this.zone) && weatherAndTime(level)
                && TownCalendar.absoluteDay(level) == this.visitDay;
    }

    private boolean talk(ServerLevel level, List<Resident> gathering) {
        for (Resident speaker : gathering) {
            if (speaker.getUUID().equals(this.lastSpeaker) || speaker.getLeisureGoal().isSparring()) {
                continue;
            }
            var impression = speaker.getMemoryState().impressions().stream()
                    .filter(memory -> EventSpecs.plazaTopic(memory.type()) != null)
                    .max(Comparator.comparingInt(MemoryState.Impression::day)).orElse(null);
            if (impression == null) {
                continue;
            }
            this.lastSpeaker = speaker.getUUID();
            return speak(speaker, level, impression);
        }
        this.lastSpeaker = null;
        return false;
    }

    static boolean maySpeak(int residents) {
        return residents >= 2;
    }

    private static boolean speak(Resident speaker, ServerLevel level, MemoryState.Impression impression) {
        EventType topic = EventSpecs.plazaTopic(impression.type());
        String variant = topic == EventType.WEATHER_NEUTRAL ? WeatherPref.current(level).name() : null;
        var line = DialogRegistry.pick(DialogRegistry.matching(topic, variant, speaker), level.random);
        if (line == null) {
            return false;
        }
        if (!line.withItem()) {
            return DialogEngine.sayDirect(speaker, Component.translatable(line.key()));
        }
        ResourceLocation item = ResourceLocation.tryParse(impression.itemId());
        if (item != null && BuiltInRegistries.ITEM.containsKey(item)) {
            return DialogEngine.sayDirect(speaker,
                    Component.translatable(line.key(), BuiltInRegistries.ITEM.get(item).getDescription()));
        }
        return false;
    }

    private boolean trySpar(ServerLevel level, List<Resident> gathering) {
        var eligible = gathering.stream().filter(this::canSpar).toList();
        if (eligible.size() < 2) {
            return false;
        }
        Resident first = eligible.get(level.random.nextInt(eligible.size()));
        var others = eligible.stream().filter(r -> r != first).toList();
        Resident second = others.get(level.random.nextInt(others.size()));
        startSpar(first, second);
        return true;
    }

    private boolean canSpar(Resident resident) {
        return Sparring.eligible(resident, this.visitDay) && !resident.getLeisureGoal().isSparring();
    }

    private static void startSpar(Resident first, Resident second) {
        var bout = new Sparring(first.getUUID(), second.getUUID());
        first.getLeisureGoal().joinSparring(bout);
        second.getLeisureGoal().joinSparring(bout);
    }

    boolean gatheringIn(TownZone zone) {
        return this.gathered && this.zone.equals(zone);
    }

    boolean isSparring() {
        return this.sparring != null;
    }

    void joinSparring(Sparring bout) {
        this.sparring = bout;
    }

    @Override
    public void abort(Resident resident, ServerLevel level) {
        if (this.sparring != null) {
            this.sparring.cancel();
            this.sparring = null;
        }
        this.gathered = false;
        resident.getNavigation().stop();
    }
}
