package com.bmf.bmfstown.client;

import com.bmf.bmfstown.network.TavernBeatPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.sounds.JOrbisAudioStream;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

/** Presence is a property of this listener's loaded packs, not of the world or the singer. */
public final class TavernBeatClient {
    private TavernBeatClient() {}
    // SoundManager replaces these event objects on reload. Never retain bytes, streams or a negative result across packs.
    private static final Map<WeighedSoundEvents, Map<ResourceLocation, Boolean>> VALID = new WeakHashMap<>();

    public static void play(TavernBeatPayload beat) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || !mc.level.dimension().location().equals(beat.dimension())) return;
        var manager = mc.getSoundManager();
        var event = manager.getSoundEvent(beat.sample());
        if (event != null && event.getWeight() > 0) {
            var clip = event.getSound(RandomSource.create(beat.seed()));
            if (clip != SoundManager.EMPTY_SOUND && clip != SoundManager.INTENTIONALLY_EMPTY_SOUND
                    && VALID.computeIfAbsent(event, k -> new HashMap<>()).computeIfAbsent(clip.getPath(), TavernBeatClient::decodable)) {
                if (beat.onset()) {
                    // Same event + seed resolves the same validated clip, including a chorus-to-phrase alias.
                    BuiltInRegistries.SOUND_EVENT.getOptional(beat.sample()).ifPresent(s ->
                            manager.play(new SimpleSoundInstance(s, SoundSource.NEUTRAL, beat.sampleVolume(), beat.samplePitch(),
                                    RandomSource.create(beat.seed()), beat.pos().x, beat.pos().y, beat.pos().z)));
                }
                return;
            }
        }
        BuiltInRegistries.SOUND_EVENT.getOptional(beat.fallback()).ifPresent(s ->
                mc.level.playLocalSound(beat.pos().x, beat.pos().y, beat.pos().z, s, SoundSource.NEUTRAL,
                        beat.noteVolume(), beat.notePitch(), false));
    }

    // This optional pack may be incomplete or contain a broken OGG. Probe one PCM block once per loaded file.
    private static boolean decodable(ResourceLocation file) {
        var resource = Minecraft.getInstance().getResourceManager().getResource(file);
        if (resource.isEmpty()) return false;
        try (var in = resource.get().open(); var stream = new JOrbisAudioStream(in)) {
            var first = stream.read(512);
            return first.hasRemaining() && stream.getFormat().getChannels() <= 2;
        } catch (IOException | RuntimeException invalid) {
            return false;
        }
    }
}
