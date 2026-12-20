package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.client.speech.SpeechOverlay;
import com.bmf.bmfstown.entity.LifeEmote;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.WorkIcon;
import com.bmf.bmfstown.entity.LifeGestures;
import com.bmf.bmfstown.leisure.LeisureIcon;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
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
    private static final ResourceLocation WORK = icon("worker");
    private static final ResourceLocation FIREWORKS = icon("fireworksman");
    private static final ResourceLocation BREW = icon("alchemist");
    private static final ResourceLocation MASONRY = icon("stonemason");
    private static final ResourceLocation FIND = icon("bookkeeper");
    private static final ResourceLocation TAVERN = icon("tavernkeep");
    private static final ResourceLocation PATROL = icon("warrior");
    private static final ResourceLocation MUSIC = icon("music");
    private static final ResourceLocation[] SMITH = {icon("smith_repair"), icon("smith_heat"), icon("smith_hammer"), icon("smith_temper"), icon("smith_quench"), icon("smith_laminate"), icon("smith_assemble"), icon("smith_dismantle"), icon("smith_wait")};
    private static final ResourceLocation ADMIRE = icon("admire");
    private static final ResourceLocation AGREE = icon("agree");
    private static final ResourceLocation PUZZLED = icon("puzzled");
    private static final ResourceLocation DISPLEASED = icon("displeased");
    private static final ResourceLocation THINK = icon("think");
    private static final ResourceLocation ATTENTION = icon("attention");
    private static final ResourceLocation OBSERVE = icon("leisure_observe");
    private static final ResourceLocation[] LEISURE = java.util.Arrays.stream(LeisureIcon.values())
            .map(action -> icon("leisure_" + action.name().toLowerCase(java.util.Locale.ROOT)))
            .toArray(ResourceLocation[]::new);
    // Physical dimensions are fixed; UVs span the entire 36×40 PNG.
    private static final float HALF_WIDTH = 0.225F;
    private static final float HEIGHT = 0.5F;

    static ResourceLocation icon(String name) {
        return ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "textures/gui/" + name + "_bubble.png");
    }

    private WorkerBubbleClient() {}

    private static ResourceLocation workTexture(WorkIcon work) {
        return switch (work) {
            case null -> null;
            case CRAFT -> WORK;
            case FIREWORKS -> FIREWORKS;
            case BREW -> BREW;
            case MASONRY -> MASONRY;
            case FIND -> FIND;
            case TAVERN -> TAVERN;
            case PATROL -> PATROL;
            case MUSIC -> MUSIC;
            case SMITH_REPAIR, SMITH_HEAT, SMITH_HAMMER, SMITH_TEMPER, SMITH_QUENCH, SMITH_LAMINATE, SMITH_ASSEMBLE, SMITH_DISMANTLE, SMITH_WAIT -> SMITH[work.ordinal() - WorkIcon.SMITH_REPAIR.ordinal()];
        };
    }

    private static ResourceLocation reactionTexture(Resident resident, long now) {
        long remaining = resident.lifeAttentionUntil() - now;
        if (remaining > 0 && remaining <= 20) return ATTENTION;
        return switch (LifeEmote.visible(resident.lifeEmote(), now)) {
            case null -> null;
            case ADMIRE -> ADMIRE;
            case AGREE -> AGREE;
            case PUZZLED, AMNESIA -> PUZZLED;
            case FLASH -> ATTENTION;
            case CELEBRATE -> ADMIRE;
            case DISPLEASED -> DISPLEASED;
            case THINK -> THINK;
        };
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
        ResourceLocation texture = outcome ? (emote == LifeEmote.FLASH ? ATTENTION : ADMIRE)
                : ScholarBubbleClient.workIcon(resident);
        if (!outcome && texture == null) texture = workTexture(WorkIcon.fromId(resident.workIconId()));
        if (texture == null) {
            if (resident.hurtTime > 0 || resident.distanceToSqr(mc.player) > 24.0D * 24.0D) return;
            LeisureIcon action = LeisureIcon.visible(resident.leisureIcon(), now);
            // A short live scene shares the speech slot's side anchor, not the speech text area.
            texture = action != null && action.isBoutScene() ? LEISURE[action.ordinal()] : reactionTexture(resident, now);
            if (texture == null) {
                if (speechWidth > 0) return;
                long left = resident.lifeGestureUntil() - now;
                if ((resident.lifeGestureAim() >>> 24) == LifeGestures.OBSERVE && left > 0 && left <= 18) {
                    texture = OBSERVE;
                } else {
                    if (action == null) return;
                    texture = LEISURE[action.ordinal()];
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
        // Use the event's buffer; its owner flushes this very RenderType.
        VertexConsumer vc = event.getMultiBufferSource().getBuffer(RenderType.text(texture));
        int light = LightTexture.FULL_BRIGHT;
        vertex(vc, m, -HALF_WIDTH, 0F, 0F, 1F, light);
        vertex(vc, m, HALF_WIDTH, 0F, 1F, 1F, light);
        vertex(vc, m, HALF_WIDTH, -HEIGHT, 1F, 0F, light);
        vertex(vc, m, -HALF_WIDTH, -HEIGHT, 0F, 0F, light);
        pose.popPose();
    }

    private static void vertex(VertexConsumer vc, Matrix4f m, float x, float y, float u, float v, int light) {
        vc.addVertex(m, x, y, 0F).setColor(255, 255, 255, 255).setUv(u, v).setLight(light);
    }
}
