package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/** One nearby musical beat, not a song process: the server still owns starts, rests and interruptions. */
public record TavernBeatPayload(ResourceLocation dimension, Vec3 pos, ResourceLocation sample, boolean onset,
                                float sampleVolume, float samplePitch, ResourceLocation fallback,
                                float noteVolume, float notePitch, long seed) implements CustomPacketPayload {
    public static final Type<TavernBeatPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "tavern_beat"));
    private static final StreamCodec<ByteBuf, TavernBeatPayload> CODEC = StreamCodec.of((b, m) -> {
        ResourceLocation.STREAM_CODEC.encode(b, m.dimension);
        b.writeDouble(m.pos.x); b.writeDouble(m.pos.y); b.writeDouble(m.pos.z);
        ResourceLocation.STREAM_CODEC.encode(b, m.sample);
        b.writeBoolean(m.onset); b.writeFloat(m.sampleVolume); b.writeFloat(m.samplePitch);
        ResourceLocation.STREAM_CODEC.encode(b, m.fallback);
        b.writeFloat(m.noteVolume); b.writeFloat(m.notePitch); b.writeLong(m.seed);
    }, b -> new TavernBeatPayload(ResourceLocation.STREAM_CODEC.decode(b),
            new Vec3(b.readDouble(), b.readDouble(), b.readDouble()), ResourceLocation.STREAM_CODEC.decode(b),
            b.readBoolean(), b.readFloat(), b.readFloat(), ResourceLocation.STREAM_CODEC.decode(b),
            b.readFloat(), b.readFloat(), b.readLong()));

    @Override public Type<TavernBeatPayload> type() { return TYPE; }

    static void register(PayloadRegistrar registrar) {
        registrar.optional().playToClient(TYPE, CODEC, (m, ctx) -> ctx.enqueueWork(() ->
                com.bmf.bmfstown.client.TavernBeatClient.play(m)));
    }

    public static void send(ServerLevel level, Vec3 pos, SoundEvent sample, boolean onset, float sampleVolume,
                            float samplePitch, SoundEvent fallback, float noteVolume, float notePitch, long seed) {
        double range = Math.max(sample.getRange(sampleVolume), fallback.getRange(noteVolume));
        var beat = new TavernBeatPayload(level.dimension().location(), pos, sample.getLocation(), onset,
                sampleVolume, samplePitch, fallback.getLocation(), noteVolume, notePitch, seed);
        for (var player : level.players()) {
            if (player.distanceToSqr(pos) >= range * range || player.connection == null) continue;
            if (NetworkRegistry.hasChannel(player.connection, TYPE.id())) {
                PacketDistributor.sendToPlayer(player, beat);
            } else {
                // Players without the optional payload hear the old positional melody.
                player.connection.send(new ClientboundSoundPacket(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(fallback),
                        SoundSource.NEUTRAL, pos.x, pos.y, pos.z, noteVolume, notePitch, level.random.nextLong()));
            }
        }
    }
}
