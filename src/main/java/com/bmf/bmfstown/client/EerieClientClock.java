package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.eerie.LichenPreview;
import com.bmf.bmfstown.eerie.PreviewBiology;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

/** Local creature simulation and renderer share one fractional clock. Network positions do not. */
@EventBusSubscriber(modid=BmfTown.MOD_ID, value=Dist.CLIENT)
public final class EerieClientClock {
    public interface RemoteLerp { void bmfstown$advanceNetworkPosition(); }
    private static final Map<LivingEntity, Phase> phases = new WeakHashMap<>();
    private static final class Phase { float from, rate; }
    private EerieClientClock() {}

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void tick(EntityTickEvent.Pre event) {
        if (!(event.getEntity() instanceof LivingEntity living) || !(living.level() instanceof ClientLevel level)) return;
        boolean eligible = PreviewBiology.eligible(living);
        double speed = eligible ? (EclipsePreview.held(living) ? 0 :
                LichenPreview.speedAt(LichenOverlay.age(level, living.blockPosition(), 0))) : 1;
        boolean run = PreviewBiology.shouldAdvance(living, speed, level.getGameTime());
        if (speed >= 1) {
            if (!phases.isEmpty()) phases.remove(living);
            return;
        }
        Phase phase = phases.computeIfAbsent(living, ignored -> new Phase());
        if (speed > 0) phase.from = (float)PreviewBiology.fraction(living);
        else phase.from = Math.min(1f, phase.from + phase.rate);
        phase.rate = (float)speed;
        if (run) return;
        // The client-level wrapper has already counted a tick. The local animation age counts
        // steps that actually ran, including after release, instead of jumping ahead at release.
        // It is never written to an entity save or sent to the server.
        --living.tickCount;
        if (living.hurtTime > 0) --living.hurtTime;
        if (!living.isControlledByLocalInstance() && !living.isPassenger())
            ((RemoteLerp)living).bmfstown$advanceNetworkPosition();
        event.setCanceled(true);
    }

    public static float renderPartial(Entity entity, float actual) {
        if (phases.isEmpty() || !(entity instanceof LivingEntity living)) return actual;
        Phase phase = phases.get(living);
        return phase == null ? actual : Math.min(1f, phase.from + actual * phase.rate);
    }

    @SubscribeEvent public static void leave(EntityLeaveLevelEvent event) {
        if (event.getLevel().isClientSide() && event.getEntity() instanceof LivingEntity living) phases.remove(living);
    }
    @SubscribeEvent public static void unload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) phases.keySet().removeIf(e -> e.level() == event.getLevel());
    }
}