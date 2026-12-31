package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.eerie.Eclipse;
import com.bmf.bmfstown.network.EclipseSync;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.sound.PlaySoundEvent;
import org.joml.Vector3f;

import net.minecraft.world.entity.LivingEntity;


/** The server clock and actual stopped mobs drive all local visual and sound effects. */
@EventBusSubscriber(modid = BmfTown.MOD_ID, value = Dist.CLIENT)
public final class EclipsePreview {
    private static ClientLevel world;
    private static long start;

    private EclipsePreview() {}

    public static void sync(EclipseSync update) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null || level.dimension() != Level.OVERWORLD || update.start() < 0) {
            stop();
            return;
        }
        if (world != level || start != update.start()) {
            stop();
            world = level;
            start = update.start();
        }
    }

    static boolean held(LivingEntity being) {
        return world != null && being.level() == world && Eclipse.heldAt(being, world.getGameTime() - start);
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        if (world != null && (Minecraft.getInstance().level != world
                || world.getGameTime() - start >= Eclipse.DURATION * 20)) stop();
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        stop();
    }

    private static void stop() {
        world = null;

        EclipseGaze.release();
    }

    static Vector3f sun(float angle, float tilt) {
        return new Vector3f(-Mth.sin(angle), Mth.cos(angle)*Mth.cos(tilt), -Mth.cos(angle)*Mth.sin(tilt));
    }

    static float seconds(ClientLevel level, float partial) {
        return world != null && level == world ? (Math.max(0L, level.getGameTime() - start) + partial) / 20f : -1;
    }

    @SubscribeEvent
    public static void hush(PlaySoundEvent event) {
        if (world == null) return;
        long age = world.getGameTime() - start;
        if (age < 260 || age >= 840 || event.getSound() == null) return;
        var source = event.getSound().getSource();
        if (source == SoundSource.NEUTRAL || (age >= 400 && source == SoundSource.BLOCKS))
            event.setSound(null);
    }
}
