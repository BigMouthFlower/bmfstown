package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/** A still, client-only figure. No entity, light source or world effect is needed. */
@EventBusSubscriber(modid = BmfTown.MOD_ID, value = Dist.CLIENT)
public final class FogWatcherRender {
    private static final ResourceLocation SKIN = ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID,
            "textures/entity/resident_skins/sp1/herobrine.png");
    private static final ResourceLocation EYES = ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID,
            "textures/eerie/fog/eyes.png");
    private static ModelPart body, head;
    private static RenderType skinPass, eyePass;

    private FogWatcherRender() {}

    /** Prepare both textures and a private static wide-arm mesh during ordinary renderer loading. */
    @SubscribeEvent
    public static void prepare(EntityRenderersEvent.AddLayers event) {
        var textures = Minecraft.getInstance().getTextureManager();
        textures.getTexture(SKIN);
        textures.getTexture(EYES);
        var mesh = event.getEntityModels().bakeLayer(ModelLayers.PLAYER);
        mesh.getChild("ear").visible = false;
        mesh.getChild("cloak").visible = false;
        head = mesh.getChild("head");
        body = mesh;
        // Ordinary opaque depth, face culling and vanilla fog; transparent mask texels write nothing.
        skinPass = RenderType.entityCutout(SKIN);
        eyePass = RenderType.entityCutout(EYES);
    }

    static void draw(RenderLevelStageEvent event, Vec3 feet, float fixedYaw, boolean eyesOnly) {
        var mc = Minecraft.getInstance();
        if (body == null || mc.level == null) return;
        Vec3 camera = event.getCamera().getPosition();
        var pose = event.getPoseStack();
        var buffers = mc.renderBuffers().bufferSource();
        var pass = eyesOnly ? eyePass : skinPass;
        int light = eyesOnly ? LightTexture.FULL_BRIGHT
                : LevelRenderer.getLightColor(mc.level, BlockPos.containing(feet.x, feet.y + 1.62, feet.z));
        pose.pushPose();
        try {
            pose.translate(feet.x - camera.x, feet.y - camera.y, feet.z - camera.z);
            pose.mulPose(Axis.YP.rotationDegrees(180F - fixedYaw));
            // Match the vanilla standing player renderer, including its body-to-world scale.
            pose.scale(-0.9375F, -0.9375F, 0.9375F);
            pose.translate(0.0F, -1.501F, 0.0F);
            (eyesOnly ? head : body).render(pose, buffers.getBuffer(pass), light, OverlayTexture.NO_OVERLAY);
            buffers.endBatch(pass);
        } finally {
            pose.popPose();
        }
    }
}
