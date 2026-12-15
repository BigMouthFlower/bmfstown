package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.entity.Resident;
import net.minecraft.server.level.ServerLevel;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Function;

/** Hosts coordinate a scene, not a speaker slot. A new arrival cannot steal a live turn. */
final class PlaceConversationHosts {
    private static final WeakHashMap<ServerLevel, Beat> BEATS = new WeakHashMap<>();

    private PlaceConversationHosts() {}

    static Resident choose(ServerLevel level, List<Resident> group, UUID place,
                           Function<Resident, LeisureConversation> visit) {
        if (group.size() < 2) return null;
        Resident first = null;
        Resident continuing = null;
        for (Resident candidate : group) {
            var chat = visit.apply(candidate);
            if (chat == null) continue; // Visitors may speak; they never host.
            if (first == null || earlier(candidate, first)) first = candidate;
            if ((continuing == null || earlier(candidate, continuing))
                    && chat.hasLiveTurn(level, group, place)) continuing = candidate;
        }
        return continuing != null ? continuing : first;
    }

    private static boolean earlier(Resident a, Resident b) {
        return a.getUUID().compareTo(b.getUUID()) < 0;
    }

    /** One natural dispatch per venue and tick even if the eligible host changes in-tick. */
    static boolean claim(ServerLevel level, UUID place) {
        return BEATS.computeIfAbsent(level, ignored -> new Beat()).claim(level.getGameTime(), place);
    }

    static final class Beat {
        private final Set<UUID> scenes = new HashSet<>();
        private long lastTick = Long.MIN_VALUE;

        boolean claim(long tick, UUID place) {
            if (tick != lastTick) {
                scenes.clear();
                lastTick = tick;
            }
            return scenes.add(place);
        }
    }
}
