package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.Resident;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.level.Level;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderLivingEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

import java.util.IdentityHashMap;
import java.util.Map;

/** The local renderer owns the pose. Only a private single-player rehearsal may suspend simulation. */
@EventBusSubscriber(modid = BmfTown.MOD_ID, value = Dist.CLIENT)
public final class EclipseGaze {
    private EclipseGaze() {}

    private record Hold(IntegratedServer server, boolean people) {}
    private static volatile Hold hold;
    private static final Map<LivingEntity, Pose> poses = new IdentityHashMap<>();

    static void update(IntegratedServer server, float seconds, float elevation) {
        hold = server != null && elevation > 0 && EclipseTiming.gaze(seconds, false) > 0
                ? new Hold(server, EclipseTiming.gaze(seconds, true) > 0) : null;
    }

    static void release() {
        hold = null;
        restoreAll();
    }

    private static boolean person(Mob mob) {
        return mob instanceof Resident || mob instanceof AbstractVillager;
    }

    private static boolean bystander(Mob mob) {
        return (person(mob) || mob instanceof Animal) && !(mob instanceof Enemy)
                && mob.isAlive() && !mob.isSleeping() && !mob.isPassenger() && !mob.isVehicle()
                && !mob.isInWaterOrBubble() && !mob.isInLava() && !mob.isOnFire()
                && !mob.isInPowderSnow && mob.hurtTime == 0 && mob.getTarget() == null;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void pause(EntityTickEvent.Pre event) {
        Hold active = hold;
        if (active == null || !(event.getEntity() instanceof Mob mob)
                || !(mob.level() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD
                || level.getServer() != active.server || active.server.isPublished()
                || active.server.getPlayerCount() != 1 || !mob.onGround() || !bystander(mob)
                || (person(mob) && !active.people) || mob.getLastHurtByMob() != null) return;
        // Preserve the current navigation, goals and NoAI flag for the first subsequent normal tick.
        event.setCanceled(true);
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
        if (!(event.getEntity() instanceof Mob mob) || !(mob.level() instanceof ClientLevel level)) return;
        float partial = event.getPartialTick();
        float seconds = EclipsePreview.seconds(level, partial);
        if (seconds < 0 || ResidentPortrait.rendering() || !bystander(mob)) return;
        float mix = EclipseTiming.gaze(seconds, person(mob));
        if (mix <= 0) return;
        var sun = EclipsePreview.sun(level.getSunAngle(partial), IrisBridge.sunTilt());
        if (sun.y <= 0) return;
        poses.put(mob, new Pose(mob));
        float horizontal = Mth.sqrt(sun.x * sun.x + sun.z * sun.z);
        float body = Mth.rotLerp(partial, mob.yBodyRotO, mob.yBodyRot);
        float head = Mth.rotLerp(partial, mob.yHeadRotO, mob.yHeadRot);
        // At the zenith azimuth is undefined. Keep each actor facing its own way instead of flipping at noon.
        float yaw = (float) Math.toDegrees(Math.atan2(-sun.x, sun.z));
        float turn = Mth.clamp(horizontal / .08f, 0f, 1f);
        float target = Mth.rotLerp(turn, body, yaw);
        float pitch = (float) -Math.toDegrees(Math.atan2(sun.y, horizontal));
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
