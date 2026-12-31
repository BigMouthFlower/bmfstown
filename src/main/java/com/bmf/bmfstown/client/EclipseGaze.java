package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.eerie.Eclipse;
import net.minecraft.client.Minecraft;
import com.bmf.bmfstown.mixin.EerieHeadParts;
import net.minecraft.client.model.HeadedModel;
import net.minecraft.client.model.HierarchicalModel;
import net.minecraft.client.model.EntityModel;
import java.util.WeakHashMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;


import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderLivingEvent;

import java.util.IdentityHashMap;
import java.util.Map;

/** Pose only the bystanders that the server actually stopped. */
@EventBusSubscriber(modid = BmfTown.MOD_ID, value = Dist.CLIENT)
public final class EclipseGaze {
    private EclipseGaze() {}

    private static final Map<LivingEntity, Pose> poses = new IdentityHashMap<>();

    static void release() {
        restoreAll();
    }

    // Cache model, not entity type: custom renderers may replace their models on resource reload.
    private static final Map<EntityModel<?>, Boolean> heads = new WeakHashMap<>();

    private static boolean canLook(EntityModel<?> model) {
        return heads.computeIfAbsent(model, m -> m instanceof HeadedModel || (m instanceof EerieHeadParts parts && parts.bmfstown$headParts().iterator().hasNext())
                || (m instanceof HierarchicalModel<?> h && h.getAnyDescendantWithName("head").isPresent()));
    }

    private record Pose(float body, float oldBody, float head, float oldHead, float pitch, float oldPitch) {
        Pose(LivingEntity mob) {
            this(mob.yBodyRot, mob.yBodyRotO, mob.yHeadRot, mob.yHeadRotO, mob.getXRot(), mob.xRotO);
        }

        void restore(LivingEntity mob) {
            mob.yBodyRot = body;
            mob.yBodyRotO = oldBody;
            mob.yHeadRot = head;
            mob.yHeadRotO = oldHead;
            mob.setXRot(pitch);
            mob.xRotO = oldPitch;
        }
    }

    static boolean posing(LivingEntity mob) {
        return poses.containsKey(mob);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void look(RenderLivingEvent.Pre<?, ?> event) {
        var mob = event.getEntity();
        if (!(mob.level() instanceof ClientLevel level)) return;
        float partial = event.getPartialTick();
        float seconds = EclipsePreview.seconds(level, Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(true));
        if (seconds < 0 || ResidentPortrait.rendering() || !EclipsePreview.held(mob)
                || mob.isSleeping() || !canLook(event.getRenderer().getModel())) return;
        float mix = EclipseTiming.gaze(seconds, Eclipse.person(mob));
        if (mix <= 0) return;
        var sun = EclipsePreview.sun(level.getSunAngle(partial), IrisBridge.sunTilt());
        // Underground observers and night-time command previews use the solar azimuth too.
        // Keep the head above the horizon when the real celestial direction points downward.
        float solarHeight = Math.max(0.12f, Math.abs(sun.y));
        poses.put(mob, new Pose(mob));
        float horizontal = Mth.sqrt(sun.x * sun.x + sun.z * sun.z);
        float body = Mth.rotLerp(partial, mob.yBodyRotO, mob.yBodyRot);
        float head = Mth.rotLerp(partial, mob.yHeadRotO, mob.yHeadRot);
        // At the zenith azimuth is undefined. Keep each actor facing its own way instead of flipping at noon.
        float yaw = (float) Math.toDegrees(Math.atan2(-sun.x, sun.z));
        float turn = Mth.clamp(horizontal / .08f, 0f, 1f);
        float target = Mth.rotLerp(turn, body, yaw);
        float pitch = (float) -Math.toDegrees(Math.atan2(solarHeight, horizontal));
        mob.yBodyRotO = mob.yBodyRot = Mth.rotLerp(mix, body, target);
        mob.yHeadRotO = mob.yHeadRot = Mth.rotLerp(mix, head, target);
        mob.xRotO = Mth.lerp(mix, Mth.lerp(partial, mob.xRotO, mob.getXRot()), pitch);
        mob.setXRot(mob.xRotO);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void restore(RenderLivingEvent.Post<?, ?> event) {
        var mob = event.getEntity();
        Pose pose = poses.remove(mob);
        if (pose != null) pose.restore(mob);
    }

    @SubscribeEvent
    public static void endFrame(RenderFrameEvent.Post event) {
        // A later listener can cancel rendering and suppress RenderLivingEvent.Post.
        if (!poses.isEmpty()) restoreAll();
    }

    private static void restoreAll() {
        poses.forEach((mob, pose) -> pose.restore(mob));
        poses.clear();
    }
}
