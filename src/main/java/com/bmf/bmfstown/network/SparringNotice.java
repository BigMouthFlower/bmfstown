package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.UUID;

/** A temporary place marker, never a resident speech line, command, or dialogue-history entry. */
public record SparringNotice(UUID bout, Vec3 spot, long until, String dimension) implements CustomPacketPayload {
    public static final Type<SparringNotice> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
            BmfTown.MOD_ID, "sparring_notice"));
    public static final StreamCodec<ByteBuf, SparringNotice> CODEC = StreamCodec.of((buf, note) -> {
        buf.writeLong(note.bout.getMostSignificantBits());
        buf.writeLong(note.bout.getLeastSignificantBits());
        buf.writeDouble(note.spot.x);
        buf.writeDouble(note.spot.y);
        buf.writeDouble(note.spot.z);
        buf.writeLong(note.until);
        net.minecraft.network.codec.ByteBufCodecs.STRING_UTF8.encode(buf, note.dimension);
    }, buf -> new SparringNotice(new UUID(buf.readLong(), buf.readLong()),
            new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble()), buf.readLong(),
            net.minecraft.network.codec.ByteBufCodecs.STRING_UTF8.decode(buf)));

    @Override public Type<SparringNotice> type() { return TYPE; }

    static void register(PayloadRegistrar registrar) {
        registrar.optional().playToClient(TYPE, CODEC, (message, ctx) -> ctx.enqueueWork(() -> {
            var player = ctx.player();
            if (player == null || !player.level().dimension().location().toString().equals(message.dimension)) return;
            com.bmf.bmfstown.client.speech.SpeechOverlay.sparNotice(message.bout, message.spot, message.until);
        }));
    }

    public boolean send(ServerPlayer player) {
        var connection = player.connection;
        if (connection == null || !connection.getConnection().isConnected()
                || !NetworkRegistry.hasChannel(connection, TYPE.id())) return false;
        PacketDistributor.sendToPlayer(player, this);
        return true;
    }
}
