package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.client.EclipsePreview;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/** A world update sets the clock. Individual changes go only to players tracking that mob. */
public record EclipseSync(long start, int entityId, boolean watching) implements CustomPacketPayload {
    private static final Type<EclipseSync> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "eclipse"));
    private static final StreamCodec<ByteBuf, EclipseSync> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_LONG, EclipseSync::start, ByteBufCodecs.VAR_INT, EclipseSync::entityId,
            ByteBufCodecs.BOOL, EclipseSync::watching, EclipseSync::new);

    @Override public Type<EclipseSync> type() { return TYPE; }

    static void register(PayloadRegistrar registrar) {
        registrar.playToClient(TYPE, CODEC, (msg, ctx) -> ctx.enqueueWork(() -> EclipsePreview.sync(msg)));
    }
}
