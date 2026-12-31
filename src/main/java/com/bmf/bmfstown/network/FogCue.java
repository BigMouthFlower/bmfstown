package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.client.FogEncounter;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/** One administrator-requested opportunity, delivered only to the invoking player. */
public record FogCue(int mode) implements CustomPacketPayload {
    private static final Type<FogCue> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID,"fog_cue"));
    private static final StreamCodec<ByteBuf,FogCue> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT,FogCue::mode,FogCue::new);

    public FogCue {
        if (mode < 0 || mode > 5) throw new IllegalArgumentException("Invalid fog preview mode");
    }

    public static int send(ServerPlayer player, int mode) {
        if (mode != 0 && !com.bmf.bmfstown.eerie.HorrorContent.enabled(player.server)) return 0;
        PacketDistributor.sendToPlayer(player,new FogCue(mode));
        return 1;
    }

    @Override public Type<FogCue> type() { return TYPE; }
    static void register(PayloadRegistrar registrar) {
        registrar.playToClient(TYPE,CODEC,(msg,ctx) -> ctx.enqueueWork(() -> FogEncounter.command(msg.mode())));
    }
}