package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.BmfTown;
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
import net.minecraft.util.Mth;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.AABB;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** 闲暇到广场，轮流用已有气泡谈起各自遇过的日常小事。 */
final class PlazaGatherActivity implements LeisureActivity {
    private static final int VISIT_TICKS = 1800;
    private static final double SPAR_MEETING_REACH = 1.5;
    private final TownZone requestedZone;
    private TownZone zone;
    private BlockPos spot;
    private int walkTicks;
    private int walkLimit = 300;
    private boolean gathered;
    private long leaveAt;
    private long visitDay;
    private UUID lastSpeaker;
    private Sparring sparring;

    PlazaGatherActivity() {
        this(null);
    }

    PlazaGatherActivity(TownZone requestedZone) {
        this.requestedZone = requestedZone;
    }

    private static boolean clearWeather(ServerLevel level) {
        return WeatherPref.current(level) == WeatherPref.CLEAR;
    }

    static boolean mayVisit(long lastDay, long today, boolean clear) {
        return clear && lastDay != today;
    }

    @Override
    public boolean canStart(Resident resident, ServerLevel level) {
        var town = resident.boundTown();
        this.visitDay = TownCalendar.absoluteDay(level);
        if (town == null || !resident.getMainHandItem().isEmpty()
                || !mayVisit(resident.getStatus().lastPlazaDay(), this.visitDay, clearWeather(level))) {
            return false;
        }
        var plazas = town.zones(TownWandMode.PLAZA);
        this.zone = this.requestedZone != null
                ? (plazas.contains(this.requestedZone) ? this.requestedZone : null)
                : plazas.stream().min(Comparator.comparingDouble(candidate -> center(candidate).distSqr(resident.blockPosition())))
                        .orElse(null);
        return this.zone != null;
    }

    @Override
    public boolean start(Resident resident, ServerLevel level) {
        if (this.spot != null) {
            traceTest(resident, "开始前往广场");
            return true;
        }
        BlockPos center = center(this.zone);
        var random = resident.getRandom();
        BlockPos around = center.offset(random.nextInt(5) - 2, 0, random.nextInt(5) - 2);
        this.spot = NavOps.findStandable(level, around, 6, this.zone.min().getY(), this.zone.max().getY(),
                null, this.zone::contains);
        return this.spot != null;
    }

    boolean prepareSparApproach(Resident resident, ServerLevel level) {
        if (!canStart(resident, level)) {
            return false;
        }
        BlockPos center = center(this.zone);
        this.spot = NavOps.findStandable(level, center, 8, this.zone.min().getY(), this.zone.max().getY(), null,
                pos -> this.zone.contains(pos) && NavOps.canReachStandingSpot(level, resident, pos, pathRange(resident, pos)));
        if (this.spot == null) {
            return false;
        }
        this.walkLimit += Mth.ceil(Math.sqrt(resident.blockPosition().distSqr(this.spot))) * 8;
        return true;
    }

    int walkLimit() {
        return this.walkLimit;
    }

    private static int pathRange(Resident resident, BlockPos target) {
        int needed = Mth.ceil(Math.sqrt(resident.blockPosition().distSqr(target))) + 10;
        return needed > resident.getAttributeValue(Attributes.FOLLOW_RANGE) ? needed : 0;
    }

    static boolean containsResident(TownZone zone, Resident resident) {
        return zone.contains(resident.blockPosition())
                || zone.contains(BlockPos.containing(resident.getX(), resident.getY() + 0.125, resident.getZ()));
    }

    static BlockPos center(TownZone zone) {
        BlockPos min = zone.min();
        BlockPos max = zone.max();
        return min.offset((max.getX() - min.getX()) / 2, (max.getY() - min.getY()) / 2,
                (max.getZ() - min.getZ()) / 2);
    }

    @Override
    public boolean tick(Resident resident, ServerLevel level) {
        var town = resident.boundTown();
        if (town == null || !clearWeather(level) || TownCalendar.absoluteDay(level) != this.visitDay
                || !town.zones(TownWandMode.PLAZA).contains(this.zone)) {
            traceTest(resident, "广场活动条件变动，取消");
            abort(resident, level);
            return false;
        }
        if (!this.gathered) {
            boolean sparTest = this.sparring != null && this.sparring.isTest();
            double reach = sparTest ? SPAR_MEETING_REACH : 0.85;
            boolean arrived = containsResident(this.zone, resident)
                    && Math.abs(resident.getY() - this.spot.getY()) <= 0.25
                    && resident.distanceToSqr(this.spot.getBottomCenter()) <= reach * reach;
            int range = sparTest ? pathRange(resident, this.spot) : 0;
            NavOps.Nav nav = NavOps.approachWithRange(resident, this.spot, Speeds.normal(), arrived, range);
            if (++this.walkTicks > this.walkLimit || nav == NavOps.Nav.STUCK) {
                traceTest(resident, nav == NavOps.Nav.STUCK ? "前往广场寻路卡住" : "前往广场超时");
                abort(resident, level);
                return false;
            }
            if (nav == NavOps.Nav.ARRIVED) {
                this.gathered = true;
                PreferenceActivities.observed(resident, PreferenceActivities.GATHERING);
                this.leaveAt = level.getGameTime() + VISIT_TICKS;
                resident.getNavigation().stop();
                resident.getStatus().markPlazaVisit(this.visitDay);
                traceTest(resident, "已到广场，等待会合");
            }
            return true;
        }

        if (this.sparring != null) {
            if (this.sparring.tick(resident, level, this.zone, this.visitDay)) {
                return true;
            }
            if (this.sparring.isSettled()) {
                traceTest(resident, "比武收尾完成，结束本次广场活动");
                abort(resident, level);
                return false;
            }
            this.sparring = null;
        }
        if (level.getGameTime() >= this.leaveAt) {
            abort(resident, level);
            return false;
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
                        && containsResident(this.zone, other) && other.getLeisureGoal().gatheringIn(this.zone));
    }

    boolean testTalk(Resident resident, ServerLevel level) {
        if (!readyForTest(resident, level)) {
            return false;
        }
        List<Resident> gathering = participants(resident, level);
        return maySpeak(gathering.size()) && talk(level, gathering);
    }

    boolean canReserveSpar(Resident resident, ServerLevel level, TownZone zone) {
        var town = resident.boundTown();
        return this.sparring == null && zone.equals(this.zone) && town != null
                && town.zones(TownWandMode.PLAZA).contains(zone) && clearWeather(level)
                && TownCalendar.absoluteDay(level) == this.visitDay && Sparring.eligible(resident, this.visitDay)
                && (this.gathered || NavOps.canReachStandingSpot(level, resident, this.spot, pathRange(resident, this.spot)));
    }

    private boolean readyForTest(Resident resident, ServerLevel level) {
        var town = resident.boundTown();
        return this.gathered && !isSparring() && town != null && containsResident(this.zone, resident)
                && town.zones(TownWandMode.PLAZA).contains(this.zone) && clearWeather(level)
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
        String variant = null;
        if (topic == EventType.WEATHER_NEUTRAL) {
            WeatherPref local = WeatherPref.experiencedAt(level, speaker.blockPosition());
            if (local == null) {
                return false;
            }
            variant = local.name();
        }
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

    boolean waitingFor(Sparring bout) {
        return this.sparring == bout;
    }

    boolean hasLiveReservation() {
        return this.sparring != null && !this.sparring.isDone();
    }

    void cancelSparring() {
        if (this.sparring != null) {
            this.sparring.cancel();
            this.sparring = null;
        }
    }

    void traceTest(Resident resident, String phase) {
        if (this.sparring != null && this.sparring.isTest()) {
            BmfTown.LOGGER.info("[比武测试] {} {}，镇民 {}，广场 {}，落脚点 {}",
                    resident.getName().getString(), phase, resident.position(), this.zone.name(), this.spot);
        }
    }

    @Override
    public void abort(Resident resident, ServerLevel level) {
        cancelSparring();
        this.gathered = false;
        resident.getNavigation().stop();
    }
}
