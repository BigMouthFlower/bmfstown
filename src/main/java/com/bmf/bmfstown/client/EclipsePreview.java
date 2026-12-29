package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.commands.Commands;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.sound.PlaySoundEvent;
import org.joml.Vector3f;

/** Local rehearsal. The private integrated server can pause bystanders without saving a new AI state. */
@EventBusSubscriber(modid = BmfTown.MOD_ID, value = Dist.CLIENT)
public final class EclipsePreview {
    private static ClientLevel world;
    private static int age;

    private EclipsePreview() {}

    @SubscribeEvent
    public static void register(RegisterClientCommandsEvent event) {
        var eclipse = Commands.literal("eclipse")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("start").executes(context -> {
                    var level = Minecraft.getInstance().level;
                    if (level == null || level.dimension() != Level.OVERWORLD) return 0;
                    stop();
                    world = level;
                    age = 0;
                    return 1;
                }))
                .then(Commands.literal("stop").executes(context -> {
                    stop();
                    return 1;
                }));
        event.getDispatcher().register(Commands.literal(BmfTown.MOD_ID).then(eclipse));
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        if (world == null) return;
        var mc = Minecraft.getInstance();
        if (mc.level != world || mc.player == null || (!mc.isPaused() && ++age >= 1200)) {
            stop();
            return;
        }
        EclipseGaze.update(mc.getSingleplayerServer(), age / 20f, sun(world.getSunAngle(0), IrisBridge.sunTilt()).y);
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
        return world != null && level == world ? (age + partial) / 20f : -1;
    }

    @SubscribeEvent
    public static void hush(PlaySoundEvent event) {
        if (world == null || age < 260 || age >= 840 || event.getSound() == null) return;
        var source = event.getSound().getSource();
        if (source == SoundSource.NEUTRAL || (age >= 400 && source == SoundSource.BLOCKS))
            event.setSound(null);
    }
}
