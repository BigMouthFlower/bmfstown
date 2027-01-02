package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.client.speech.SpeechOverlay;
import com.bmf.bmfstown.client.ui.BubbleLayout;
import com.bmf.bmfstown.client.ui.TownIcons;
import com.bmf.bmfstown.entity.LifeEmote;
import com.bmf.bmfstown.entity.LifeGestures;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.WorkIcon;
import com.bmf.bmfstown.leisure.LeisureIcon;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLivingEvent;
import org.joml.Matrix4f;

/** One world-space icon slot per resident, independent of speech and gesture playback. */
@EventBusSubscriber(modid = BmfTown.MOD_ID, value = Dist.CLIENT)
public final class WorkerBubbleClient {
    private static final ResourceLocation[] LEISURE = java.util.Arrays.stream(LeisureIcon.values())
            .map(TownIcons::leisure)
            .toArray(ResourceLocation[]::new);
    // Physical dimensions are fixed; the frame fills the slot and the core art is placed at its designed offset.
    private static final float HEIGHT = BubbleLayout.WORLD_HEIGHT;
    private static final float HALF_WIDTH = HEIGHT * TownIcons.BUBBLE_WIDTH / (float) TownIcons.BUBBLE_HEIGHT / 2F;

    private WorkerBubbleClient() {}

    private static ResourceLocation workTexture(WorkIcon work) {
        return TownIcons.work(work);
    }

    private static ResourceLocation reactionTexture(Resident resident, long now) {
        long remaining = resident.lifeAttentionUntil() - now;
        if (remaining > 0 && remaining <= 20) return TownIcons.emote(LifeEmote.FLASH);
        return TownIcons.emote(LifeEmote.visible(resident.lifeEmote(), now));
    }

    @SubscribeEvent
    public static void render(RenderLivingEvent.Post<?, ?> event) {
        if (!(event.getEntity() instanceof Resident resident)) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.level != resident.level() || mc.player == null || mc.options.hideGui
                || mc.screen != null || ResidentPortrait.rendering()
                || TownPhotoScreen.active() || resident.isInvisibleTo(mc.player)
                || resident.distanceToSqr(mc.player) > 64.0D * 64.0D) return;
        long now = mc.level.getGameTime();
        float speechWidth = SpeechOverlay.overheadHalfWidth(resident);
        LifeEmote emote = LifeEmote.visible(resident.lifeEmote(), now);
        boolean outcome = emote != null && emote.outcomePriority();
        if (!outcome && (!resident.isAlive() || resident.isSleeping() || resident.isOnFire())) return;
        ResourceLocation icon = outcome ? TownIcons.emote(emote == LifeEmote.FLASH ? LifeEmote.FLASH : LifeEmote.ADMIRE)
                : ScholarBubbleClient.workIcon(resident);
        if (!outcome && icon == null) icon = workTexture(WorkIcon.fromId(resident.workIconId()));
        if (icon == null) {
            if (resident.hurtTime > 0 || resident.distanceToSqr(mc.player) > 24.0D * 24.0D) return;
            LeisureIcon action = LeisureIcon.visible(resident.leisureIcon(), now);
            // A short live scene shares the speech slot's side anchor, not the speech text area.
            icon = action != null && action.isBoutScene() ? LEISURE[action.ordinal()] : reactionTexture(resident, now);
            if (icon == null) {
                if (speechWidth > 0) return;
                long left = resident.lifeGestureUntil() - now;
                if ((resident.lifeGestureAim() >>> 24) == LifeGestures.OBSERVE && left > 0 && left <= 18) {
                    icon = TownIcons.observe();
                } else {
                    if (action == null) return;
                    icon = LEISURE[action.ordinal()];
                }
            }
        } else if ((!outcome && speechWidth > 0)
                || (outcome && resident.distanceToSqr(mc.player) > 24.0D * 24.0D)) return;
        PoseStack pose = event.getPoseStack();
        pose.pushPose();
        // Above the vanilla name-tag baseline, under the separate speech slot when it is available.
        pose.translate(0, resident.getBbHeight() + 0.58, 0);
        pose.mulPose(mc.getEntityRenderDispatcher().cameraOrientation());
        // Keep a brief response or bout cue next to its spoken line rather than burying it for 6–12 s.
        if (speechWidth > 0) pose.translate(-speechWidth - HALF_WIDTH - 0.05F, 0.07F, 0);
        pose.scale(1.0F, -1.0F, 1.0F);
        Matrix4f m = pose.last().pose();
        // Use the event's buffer; its owner flushes both layers in this submission order.
        MultiBufferSource buffers = event.getMultiBufferSource();
        int light = LightTexture.FULL_BRIGHT;
        BubbleLayout.Quad frameQuad = BubbleLayout.frameQuad();
        VertexConsumer frame = buffers.getBuffer(RenderType.text(TownIcons.bubbleFrame()));
        quad(frame, m, frameQuad, light, BubbleLayout.FRAME_Z);
        // Layout proportions place the core quad; the standalone 16x16 texture is sampled over its full 0..1 UV.
        BubbleLayout.Quad coreQuad = BubbleLayout.coreQuad();
        VertexConsumer core = buffers.getBuffer(RenderType.text(icon));
        quad(core, m, coreQuad, light, BubbleLayout.CORE_Z);
        pose.popPose();
    }

    private static void quad(VertexConsumer vc, Matrix4f m, BubbleLayout.Quad q, int light, float z) {
        vertex(vc, m, q.left(), q.bottom(), z, q.u0(), q.v1(), light);
        vertex(vc, m, q.right(), q.bottom(), z, q.u1(), q.v1(), light);
        vertex(vc, m, q.right(), q.top(), z, q.u1(), q.v0(), light);
        vertex(vc, m, q.left(), q.top(), z, q.u0(), q.v0(), light);
    }

    private static void vertex(VertexConsumer vc, Matrix4f m, float x, float y, float z, float u, float v, int light) {
        vc.addVertex(m, x, y, z).setColor(255, 255, 255, 255).setUv(u, v).setLight(light);
    }
}
