package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL30;

import java.io.IOException;

/** Composite the finished world while its depth is available, before the HUD. */
@EventBusSubscriber(modid = BmfTown.MOD_ID, value = Dist.CLIENT)
public final class WorldVision {
    private static ShaderInstance vision;
    private static TextureTarget output;

    private WorldVision() {}

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        release();
    }

    private static void release() {
        if (output == null) return;
        output.destroyBuffers();
        output = null;
    }

    @SubscribeEvent
    public static void shaders(RegisterShadersEvent event) throws IOException {
        var id = ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "world_vision");
        event.registerShader(new ShaderInstance(event.getResourceProvider(), id, DefaultVertexFormat.POSITION),
                shader -> vision = shader);
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL || vision == null) return;
        var mc = Minecraft.getInstance();
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        float seconds = EclipsePreview.seconds(mc.level, partial);
        var effect = PhotokeratitisFog.effect(event.getCamera().getEntity());
        boolean fog = effect != null && IrisBridge.active();
        if (seconds < 0 && !fog) {
            release();
            return;
        }

        float end = fog ? PhotokeratitisFog.endDistance(effect, mc.gameRenderer.getRenderDistance()) : 0;
        float angle = mc.level.getSunAngle(partial);
        float tilt = seconds < 0 ? 0 : IrisBridge.sunTilt();
        vision.safeGetUniform("Sun").set(EclipsePreview.sun(angle, tilt));
        vision.safeGetUniform("SunAxis").set(0f, Mth.sin(tilt), Mth.cos(tilt));
        vision.safeGetUniform("Phase").set(EclipseTiming.cover(seconds), EclipseTiming.darkness(seconds),
                EclipseTiming.corona(seconds), end);
        vision.safeGetUniform("InverseViewProjection").set(new Matrix4f(event.getProjectionMatrix())
                .mul(event.getModelViewMatrix()).invert());
        composite(mc);
    }

    private static void composite(Minecraft mc) {
        var main = mc.getMainRenderTarget();
        int w = main.width, h = main.height;
        // Never sample a texture attached to the active draw framebuffer.
        if (output == null) output = new TextureTarget(w, h, false, Minecraft.ON_OSX);
        else if (output.width != w || output.height != h) output.resize(w, h, Minecraft.ON_OSX);
        var previous = RenderSystem.getShader();
        int color = RenderSystem.getShaderTexture(0);
        int depth = RenderSystem.getShaderTexture(1);
        output.bindWrite(false);
        RenderSystem.disableDepthTest();
        try {
            RenderSystem.setShaderTexture(0, main.getColorTextureId());
            RenderSystem.setShaderTexture(1, main.getDepthTextureId());
            RenderSystem.setShader(() -> vision);
            var quad = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION);
            quad.addVertex(-1,-1,0);
            quad.addVertex(1,-1,0);
            quad.addVertex(1,1,0);
            quad.addVertex(-1,1,0);
            BufferUploader.drawWithShader(quad.buildOrThrow());
            GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, output.frameBufferId);
            GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, main.frameBufferId);
            GlStateManager._glBlitFrameBuffer(0,0,w,h,0,0,w,h,GL30.GL_COLOR_BUFFER_BIT,GL30.GL_NEAREST);
        } finally {
            main.bindWrite(false);
            RenderSystem.setShaderTexture(0, color);
            RenderSystem.setShaderTexture(1, depth);
            RenderSystem.setShader(() -> previous);
            RenderSystem.enableDepthTest();
        }
    }
}
