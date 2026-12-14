package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.network.SparringNotice;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * One announcement per town, advanced only by its current bout on the server thread.
 * No scheduled audio or client-side melody to replay after abort. The notice and its
 * location survive muted audio, but never outlive the preparation stage.
 */
final class SparringCues {
    private static final Map<ServerLevel, Map<UUID, Countdown>> ACTIVE = new WeakHashMap<>();
    private static final float[] PITCH = {0.75F, 0.94494F, 1.12373F, 1.26134F};
    private static final int[] PERCENT = {0, 35, 63, 85};

    private static final class Countdown {
        final SparringNotice notice;
        // UUID + connection's current player entity id, not a reference keeping a level alive.
        final Map<UUID, Integer> announced = new HashMap<>();
        long expires;
        boolean started;
        boolean audible = Config.SPARRING_CUES_ENABLED.get();
        int played = -1;

        Countdown(ServerLevel level, UUID bout, Vec3 midpoint, int duration) {
            notice = new SparringNotice(bout, midpoint, level.getGameTime() + duration,
                    level.dimension().location().toString());
            expires = notice.until() + 20; // Fallback if the controller was unloaded.
        }

        void refresh(ServerLevel level, Town town) {
            // A dimension transfer unloads the client HUD. Re-announce if the same id returns.
            announced.keySet().removeIf(id -> !(level.getEntity(id) instanceof ServerPlayer));
            for (ServerPlayer player : level.players()) {
                UUID id = player.getUUID();
                if (!inside(level, town, player)) {
                    if (announced.remove(id) != null) clearFor(player);
                } else if (!Integer.valueOf(player.getId()).equals(announced.get(id)) && notice.send(player)) {
                    announced.put(id, player.getId());
                }
            }
        }

        void clear(ServerLevel level) {
            if (announced.isEmpty()) return;
            for (ServerPlayer player : level.players()) {
                if (announced.containsKey(player.getUUID())) clearFor(player);
            }
            announced.clear();
        }

        private void clearFor(ServerPlayer player) {
            new SparringNotice(notice.bout(), notice.spot(), Long.MIN_VALUE, notice.dimension()).send(player);
        }
    }

    static boolean start(ServerLevel level, UUID town, UUID bout, Vec3 midpoint, int duration) {
        if (town == null || bout == null || duration <= 0 || !Config.SPARRING_PREP_ENABLED.get()) return false;
        Town home = localTown(level, town);
        if (home == null) return false;
        var active = ACTIVE.computeIfAbsent(level, ignored -> new HashMap<>());
        active.values().removeIf(cue -> level.getGameTime() >= cue.expires);
        var current = active.get(town);
        if (current != null) return !current.started && current.notice.bout().equals(bout);
        var cue = new Countdown(level, bout, midpoint, duration);
        active.put(town, cue);
        cue.refresh(level, home);
        return true;
    }

    private static Town localTown(ServerLevel level, UUID id) {
        Town town = TownSaveData.get(level).findTown(id);
        return town != null && town.dimension().equals(level.dimension().location().toString()) ? town : null;
    }

    private static boolean inside(ServerLevel level, Town town, ServerPlayer player) {
        return player.serverLevel() == level && !player.isRemoved() && town.contains(player.blockPosition());
    }

    static void tick(ServerLevel level, UUID town, UUID bout, int age, int duration) {
        if (age < 0 || age >= duration) return;
        Countdown cue = current(level, town, bout);
        if (cue == null) return;
        cue.audible &= Config.SPARRING_CUES_ENABLED.get();
        int note = PERCENT.length - 1;
        while (note > 0 && age * 100 < duration * PERCENT[note]) note--;
        boolean refresh = age > 0 && age % 5 == 0;
        if (!refresh && note <= cue.played) return;
        Town home = localTown(level, town);
        if (home == null) {
            cancel(level, town, bout);
            return;
        }
        if (refresh) cue.refresh(level, home);
        if (note <= cue.played) return;
        // If a tick was skipped never send several overdue pitches in the same frame.
        cue.played = note;
        if (cue.audible) play(level, home, PITCH[note], false);
    }

    /** Called only once both fighters have actually entered the bout, never on a timer alone. */
    static void begin(ServerLevel level, UUID town, UUID bout) {
        Countdown cue = current(level, town, bout);
        if (cue == null) return;
        cue.started = true;
        cue.clear(level);
        cue.expires = level.getGameTime() + 10; // Keep another opener off the tail.
        Town home = localTown(level, town);
        if (home != null && cue.audible && Config.SPARRING_CUES_ENABLED.get()) play(level, home, 1.50F, true);
    }

    static void cancel(ServerLevel level, UUID town, UUID bout) {
        var active = ACTIVE.get(level);
        if (active == null) return;
        var cue = active.get(town);
        if (cue == null || cue.started || !cue.notice.bout().equals(bout)) return;
        active.remove(town);
        cue.clear(level);
    }

    private static Countdown current(ServerLevel level, UUID town, UUID bout) {
        var active = ACTIVE.get(level);
        var cue = active == null ? null : active.get(town);
        if (cue == null || cue.started || !cue.notice.bout().equals(bout)) return null;
        if (level.getGameTime() >= cue.expires) {
            active.remove(town);
            cue.clear(level);
            return null;
        }
        return cue;
    }

    private static void play(ServerLevel level, Town town, float pitch, boolean starting) {
        var note = starting ? SoundEvents.NOTE_BLOCK_PLING.value() : SoundEvents.NOTE_BLOCK_HARP.value();
        for (var player : level.players()) {
            if (inside(level, town, player)) {
                player.playNotifySound(note, SoundSource.PLAYERS, starting ? 0.50F : 0.40F, pitch);
            }
        }
    }

    private SparringCues() {}
}
