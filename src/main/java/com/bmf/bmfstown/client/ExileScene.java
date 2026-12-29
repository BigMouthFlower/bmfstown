package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.eerie.ExilePreview;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.sound.PlaySoundEvent;
import org.joml.Vector3f;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** The local volume is real. Beyond the collision shell a camera ray resolves the lattice in world space. */
@EventBusSubscriber(modid = BmfTown.MOD_ID, value = Dist.CLIENT)
public final class ExileScene {
    private static final ResourceLocation FACE = ResourceLocation.withDefaultNamespace("textures/block/command_block_front.png");
    private static final int SILENCE = 1040;
    private static final int WAKE = 1100;
    private static final List<SoundInstance> voices = new ArrayList<>();
    private static ShaderInstance array;
    private static ClientLevel world;
    private static int age;

    private ExileScene() {}

    @SubscribeEvent
    public static void shaders(RegisterShadersEvent event) throws IOException {
        var id = ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "exile");
        event.registerShader(new ShaderInstance(event.getResourceProvider(), id, DefaultVertexFormat.POSITION),
                shader -> array = shader);
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL || array == null) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.level.dimension() != ExilePreview.LEVEL || mc.player == null) return;
        var camera = event.getCamera();
        var pos = camera.getPosition();
        var projection = event.getProjectionMatrix();
        var left = new Vector3f(camera.getLeftVector()).mul(-1f / projection.m00());
        var up = new Vector3f(camera.getUpVector()).mul(1f / projection.m11());
        array.safeGetUniform("ViewRight").set(left);
        array.safeGetUniform("ViewUp").set(up);
        array.safeGetUniform("ViewForward").set(camera.getLookVector());
        array.safeGetUniform("Eye").set((float)(pos.x - ExilePreview.centerX(mc.player.getBlockX()) - .5),
                (float)(pos.y - ExilePreview.FLOOR - 1.5), (float)(pos.z - .5));
        float t = age + event.getPartialTick().getGameTimeDeltaPartialTick(true);
        array.safeGetUniform("Clock").set(t / 20f, SILENCE / 20f, WAKE / 20f);
        var old = RenderSystem.getShader();
        int oldTexture = RenderSystem.getShaderTexture(0);
        RenderSystem.depthMask(false);
        RenderSystem.disableDepthTest();
        try {
            RenderSystem.setShaderTexture(0, FACE);
            RenderSystem.setShader(() -> array);
            var quad = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION);
            quad.addVertex(-1,-1,0);
            quad.addVertex(1,-1,0);
            quad.addVertex(1,1,0);
            quad.addVertex(-1,1,0);
            BufferUploader.drawWithShader(quad.buildOrThrow());
        } finally {
            RenderSystem.setShaderTexture(0, oldTexture);
            RenderSystem.setShader(() -> old);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
        }
    }

    @SubscribeEvent
    public static void music(PlaySoundEvent event) {
        if (world != null && event.getSound() != null && event.getSound().getSource() == SoundSource.MUSIC)
            event.setSound(null);
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        var current = mc.level != null && mc.level.dimension() == ExilePreview.LEVEL ? mc.level : null;
        if (current != world) {
            hush();
            world = current;
            age = 0;
            if (world != null) mc.getMusicManager().stopPlaying();
        }
        if (world == null || mc.player == null || mc.isPaused()) return;
        int tick = age++;
        if (tick == SILENCE) hush();
        if (tick < SILENCE) {
            if (tick == 0) {
                cue(SoundEvents.BEACON_AMBIENT, .46f, .57f, 0,0,0, true);
                cue(SoundEvents.CONDUIT_AMBIENT, .29f, .74f, 0,0,0, true);
                cue(SoundEvents.BEACON_DEACTIVATE, .44f, .56f, 0,0,0, false);
            }
            // A front crosses the chamber every eight seconds. Its sound travels across the listener.
            int phase = tick % 160;
            int side = (tick / 160) % 2 == 0 ? 1 : -1;
            if (phase == 55) cue(SoundEvents.RESPAWN_ANCHOR_CHARGE, .44f, .59f, -5*side,2,4,false);
            if (phase == 80) cue(SoundEvents.HEAVY_CORE_PLACE, .59f, .55f, 0,-1,0,false);
            if (phase == 90) cue(SoundEvents.CONDUIT_AMBIENT_SHORT, .42f, .69f, 6*side,-2,-4,false);
            if (tick % 73 == 0) cue(SoundEvents.WARDEN_HEARTBEAT, .23f, .63f,0,-4,0,false);
            if (tick % 11 == 0) {
                double a = tick * .367;
                cue(tick % 3 == 0 ? SoundEvents.VAULT_HIT : SoundEvents.COPPER_BULB_TURN_OFF,
                        .09f + .05f * (float)Math.sin(a), .8f + .3f * (float)Math.cos(a),
                        4*Math.sin(a), 3*Math.cos(a*4), 4*Math.cos(a), false);
            }
            if (tick == 437 || tick == 917) cue(SoundEvents.BEACON_ACTIVATE, .61f,.54f,0,3,0,false);
        } else if (tick >= WAKE && tick < WAKE + 80 && (tick-WAKE)%10 == 0) {
            int i = (tick-WAKE)/10;
            double a = i * Math.PI / 4;
            cue(SoundEvents.VAULT_CLOSE_SHUTTER, .39f, .63f + i*.075f,
                    1.6*Math.sin(a), 0, 1.6*Math.cos(a), false);
            if (i == 7) cue(SoundEvents.RESPAWN_ANCHOR_SET_SPAWN, .55f,.54f,0,0,0,false);
        }
    }

    private static void cue(SoundEvent sound, float gain, float pitch, double x, double y, double z, boolean loop) {
        boolean bed = x == 0 && y == 0 && z == 0;
        var listener = Minecraft.getInstance().player.position();
        var voice = new SimpleSoundInstance(sound.getLocation(), SoundSource.AMBIENT, gain, pitch,
                RandomSource.create(age), loop, 0, bed ? SoundInstance.Attenuation.NONE : SoundInstance.Attenuation.LINEAR,
                bed ? 0 : listener.x + x, bed ? 0 : listener.y + 1.5 + y, bed ? 0 : listener.z + z, bed);
        voices.add(voice);
        Minecraft.getInstance().getSoundManager().play(voice);
    }

    private static void hush() {
        var manager = Minecraft.getInstance().getSoundManager();
        voices.forEach(manager::stop);
        voices.clear();
    }
}
