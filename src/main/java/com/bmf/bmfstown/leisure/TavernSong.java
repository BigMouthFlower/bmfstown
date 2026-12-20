package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.ModSounds;
import com.bmf.bmfstown.network.TavernBeatPayload;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.TavernDj;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.AABB;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;

/** 一场演唱共享一条时间线，前奏只播一次，每位镇民独立发声。 */
public final class TavernSong {
    private static final int FALLBACK_NOTE_TICKS = 7;
    private static final float[] FALLBACK_NOTES = {1.00F, 1.00F, 1.12F, 1.26F, 1.26F, 1.12F, 1.00F, 0.94F};

    public record Rules(int quietDays, int maxSingers, int introTicks, int phraseTicks, int duration,
                        SoundEvent fallbackIntro, SoundEvent fallbackVoice) {
        boolean canStartOnDay(long lastDay, long today) {
            return lastDay == Long.MIN_VALUE || today < lastDay || today - lastDay > quietDays;
        }

        boolean recruitmentBeat(int elapsed) {
            int vocalTick = elapsed - introTicks;
            return vocalTick >= phraseTicks && vocalTick % phraseTicks == 0
                    && phraseIndex(vocalTick) < ModSounds.TAVERN_PHRASES.size();
        }

        int phraseIndex(int vocalTick) {
            return vocalTick / phraseTicks;
        }

        boolean hasRoom(int joiningSingers) {
            return joiningSingers + 1 < maxSingers;
        }
    }

    private record Voice(int delay, float pitch) {}

    private final Resident lead;
    private final TownZone zone;
    private final Rules rules;
    private final long startsAt;
    private final boolean usePack;
    private final Map<Resident, Voice> chorus = new LinkedHashMap<>();
    private boolean stopped;

    private TavernSong(Resident lead, TownZone zone, Rules rules, long startsAt, boolean usePack) {
        this.lead = lead;
        this.zone = zone;
        this.rules = rules;
        this.startsAt = startsAt;
        this.usePack = usePack;
    }

    /** EventSpecs 是自然触发和管理员测试的共用入口。 */
    public static boolean start(Resident resident, ServerLevel level, Rules rules, int chance) {
        return resident.getLeisureGoal().startTavernSong(resident, level, rules, chance);
    }

    static TavernSong create(Resident lead, ServerLevel level, TownZone zone, Rules rules, int chance, boolean test) {
        var town = lead.boundTown();
        if (zone == null || town == null || !canSingHere(lead, zone)
                || lead.getLeisureGoal().isFollowingTavernSong()) {
            return null;
        }
        long day = TownCalendar.absoluteDay(level);
        if (!test && (!rules.canStartOnDay(town.lastTavernSongDay(), day)
                || chance <= 0 || level.random.nextInt(100) >= chance)) {
            return null;
        }
        if (isPerformingIn(level, zone) || TavernDj.isPlayingIn(level, zone)) {
            return null;
        }
        if (!test) {
            town.markTavernSongDay(day);
            TownSaveData.get(level).setDirty();
        }
        return new TavernSong(lead, zone, rules, level.getGameTime() + 1, Config.TAVERN_SONG_RESOURCE_PACK.get());
    }

    private static AABB area(ServerLevel level, TownZone zone) {
        BlockPos min = zone.min().atY(level.getMinBuildHeight());
        BlockPos max = zone.max().atY(level.getMaxBuildHeight() - 1);
        return AABB.encapsulatingFullBlocks(min, max);
    }

    /** 酒保点歌和镇民起唱共用，同一酒馆只留一场演唱。 */
    public static boolean isPerformingIn(ServerLevel level, TownZone zone) {
        return !level.getEntitiesOfClass(Resident.class, area(level, zone),
                resident -> resident.getLeisureGoal().isSingingIn(zone)).isEmpty();
    }

    boolean isIn(TownZone zone) {
        return this.zone.id().equals(zone.id()) && holds(this.lead);
    }

    @Occurrence(value="tavern.perform", resumes="tavern.song", topic="tavern.singing")
    boolean tick(ServerLevel level, TownZone currentZone) {
        if (!this.zone.equals(currentZone) || !active(level)) {
            stop();
            return false;
        }
        int elapsed = (int) (level.getGameTime() - this.startsAt);
        if (elapsed < 0) {
            return true;
        }
        this.chorus.keySet().removeIf(singer -> {
            if (canSingHere(singer, this.zone)) {
                return false;
            }
            singer.getLeisureGoal().leaveTavernChorus(this);
            return true;
        });
        if (this.rules.recruitmentBeat(elapsed)) {
            recruit(level);
        }
        if (elapsed < this.rules.introTicks()) {
            if (elapsed % 15 == 0) {
                beat(this.lead, level, ModSounds.TAVERN_INTRO.get(), elapsed == 0, .9F, 1F,
                        this.rules.fallbackIntro(), .65F, FALLBACK_NOTES[(elapsed / 15) % FALLBACK_NOTES.length]);
            }
            return true;
        }
        int vocalTick = elapsed - this.rules.introTicks();
        playVoice(this.lead, level, vocalTick, 1F);
        this.chorus.forEach((singer, voice) -> playVoice(singer, level, vocalTick - voice.delay(), voice.pitch()));
        return true;
    }

    private void playVoice(Resident singer, ServerLevel level, int vocalTick, float pitch) {
        if (vocalTick < 0 || this.rules.phraseIndex(vocalTick) >= ModSounds.TAVERN_PHRASES.size()) {
            return;
        }
        int inPhrase = vocalTick % this.rules.phraseTicks();
        if (inPhrase == 0) PreferenceActivities.observed(singer, PreferenceActivities.SINGING);
        if (inPhrase % FALLBACK_NOTE_TICKS == 0 && inPhrase / FALLBACK_NOTE_TICKS < FALLBACK_NOTES.length) {
            boolean leadVoice = singer == this.lead;
            var phrases = leadVoice ? ModSounds.TAVERN_PHRASES : ModSounds.TAVERN_CHORUS_PHRASES;
            beat(singer, level, phrases.get(this.rules.phraseIndex(vocalTick)).get(), inPhrase == 0,
                    leadVoice ? .9F : .5F, pitch, this.rules.fallbackVoice(), leadVoice ? .8F : .58F,
                    pitch * FALLBACK_NOTES[inPhrase / FALLBACK_NOTE_TICKS]);
        }
    }

    void recruit(ServerLevel level) {
        if (!this.rules.hasRoom(this.chorus.size())) {
            return;
        }
        var candidates = level.getEntitiesOfClass(Resident.class, area(level, this.zone),
                other -> other != this.lead && canSingHere(other, this.zone)
                        && !other.getLeisureGoal().isSinging() && !other.getLeisureGoal().isFollowingTavernSong()
                        && !other.isSleepRoutineActive() && !other.isForaging() && !other.isUsingItem());
        candidates.stream().min(Comparator.comparingDouble(this.lead::distanceToSqr)).ifPresent(singer -> {
            this.chorus.put(singer, new Voice(1 + level.random.nextInt(3), 1F + (level.random.nextFloat() - .5F) * .04F));
            singer.getLeisureGoal().joinTavernChorus(this);
            singer.getNavigation().stop();
        });
    }

    private boolean active(ServerLevel level) {
        return !this.stopped && this.lead.level() == level && canSingHere(this.lead, this.zone)
                && level.getGameTime() < this.startsAt + this.rules.duration();
    }

    boolean holds(Resident singer) {
        return singer.level() instanceof ServerLevel level && active(level)
                && (singer == this.lead || this.chorus.containsKey(singer) && canSingHere(singer, this.zone));
    }

    private static boolean canSingHere(Resident singer, TownZone zone) {
        return singer.isAlive() && !singer.isRemoved() && !singer.isSleeping()
                && !singer.isUnderThreat() && TavernVisitActivity.zoneContainsXZ(zone, singer.blockPosition());
    }

    void stop() {
        this.stopped = true;
        this.chorus.keySet().forEach(singer -> singer.getLeisureGoal().leaveTavernChorus(this));
        this.chorus.clear();
    }

    private void beat(Resident singer, ServerLevel level, SoundEvent sample, boolean onset, float sampleVolume,
                      float samplePitch, SoundEvent fallback, float noteVolume, float notePitch) {
        if (!this.usePack) {
            level.playSound(null, singer.getX(), singer.getY(), singer.getZ(), fallback, SoundSource.NEUTRAL, noteVolume, notePitch);
            return;
        }
        // A fixed seed per singer and phrase keeps every beat on the same weighted sample variant.
        long seed = this.startsAt ^ singer.getUUID().getLeastSignificantBits() ^ sample.getLocation().hashCode();
        TavernBeatPayload.send(level, singer.position(), sample, onset, sampleVolume, samplePitch,
                fallback, noteVolume, notePitch, seed);
    }
}
