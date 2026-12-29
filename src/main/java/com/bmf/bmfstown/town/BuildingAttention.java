package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.social.DialogEngine;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

import java.util.UUID;
import java.util.WeakHashMap;

/** An optional, transient visual result of successfully seeing a recent construction edit. */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class BuildingAttention {
    private static final long DURATION = 20;
    private static final long COOLDOWN = 1200;
    private static final WeakHashMap<Resident, Seen> VISUAL = new WeakHashMap<>();
    private record Seen(UUID town, BuildingPerception.Observation source, long started, long gestureUntil) {}
    private BuildingAttention() {}

    @Occurrence("life.building.attention")
    public static void onObserved(ServerLevel level, Resident resident, BuildingPerception.Observation source) {
        TownBuildingHazards.observed(level,resident,source);
        UUID town = resident.getIdentity().townId();
        long now = level.getGameTime();
        if (town == null || unavailable(resident, now)
                || !BuildingPerception.get(level).isRecentVisibleEdit(level, town, source)) return;
        long gestureUntil = resident.lifeGestureUntil();
        if (gestureUntil <= now) return;
        // 真正看见的建筑与图标抽样分开：没亮图标也看见了，空选目标不算。
        com.bmf.bmfstown.leisure.SharedPresence.observeBuilding(level, resident, source.place());
        com.bmf.bmfstown.leisure.LifeStories.observedBuilding(level, resident,
                net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(level.getBlockState(source.feature()).getBlock()));
        long day = Math.floorDiv(level.getDayTime(), 24000);
        Seen previous = VISUAL.get(resident);
        if (previous != null && (now < previous.started() || now - previous.started() < COOLDOWN)) return;
        // A separate deterministic sample; never consume the gameplay RNG.
        long seed = resident.getUUID().getMostSignificantBits() ^ resident.getUUID().getLeastSignificantBits()
                ^ source.place().getMostSignificantBits() ^ source.place().getLeastSignificantBits() ^ day;
        seed ^= seed >>> 33;
        seed *= 0xff51afd7ed558ccdL;
        seed ^= seed >>> 33;
        if ((seed & 3L) != 0L) return;
        VISUAL.put(resident, new Seen(town, source, now, gestureUntil));
        resident.setLifeAttentionUntil(Math.min(now + DURATION, gestureUntil));
    }

    private static boolean unavailable(Resident resident, long tick) {
        return resident.isLifeGestureUnsafe() || resident.isWorkerVisual() || resident.isScholarVisual()
                || !DialogEngine.isMouthFree(resident, tick);
    }

    @SubscribeEvent
    public static void tick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Resident resident) || !(resident.level() instanceof ServerLevel level)
                || resident.lifeAttentionUntil() == 0L) return;
        long now = level.getGameTime();
        Seen seen = VISUAL.get(resident);
        if (seen == null || resident.lifeAttentionUntil() <= now || now < seen.started()
                || resident.lifeGestureUntil() != seen.gestureUntil()
                || unavailable(resident, now) || !seen.town().equals(resident.getIdentity().townId())
                || !BuildingPerception.get(level).isRecentVisibleEdit(level, seen.town(), seen.source())) {
            resident.setLifeAttentionUntil(0L);
        }
    }
}
