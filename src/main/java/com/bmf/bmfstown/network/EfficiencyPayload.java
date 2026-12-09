package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.profile.EfficiencyResult;
import com.bmf.bmfstown.menu.ResidentMenu;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/** Sent only to the player with this resident menu open. Never enters save NBT or entity tracking. */
public record EfficiencyPayload(int container, String profession, EfficiencyResult result) implements CustomPacketPayload {
    static final Type<EfficiencyPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "efficiency"));
    private static final StreamCodec<ByteBuf, EfficiencyResult.Row> ROW = StreamCodec.composite(
            ByteBufCodecs.idMapper(i -> EfficiencyResult.Op.values()[i], Enum::ordinal), EfficiencyResult.Row::op,
            ByteBufCodecs.stringUtf8(128), EfficiencyResult.Row::name,
            ByteBufCodecs.stringUtf8(128), EfficiencyResult.Row::detail,
            ByteBufCodecs.DOUBLE, EfficiencyResult.Row::value, EfficiencyResult.Row::new);
    public static final StreamCodec<ByteBuf, EfficiencyResult> RESULT = StreamCodec.composite(
            ROW.apply(ByteBufCodecs.list(64)), EfficiencyResult::rows,
            ByteBufCodecs.DOUBLE, EfficiencyResult::total, EfficiencyResult::new);
    private static final StreamCodec<ByteBuf, EfficiencyPayload> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, EfficiencyPayload::container, ByteBufCodecs.stringUtf8(32), EfficiencyPayload::profession,
            RESULT, EfficiencyPayload::result, EfficiencyPayload::new);
    @Override public Type<EfficiencyPayload> type() { return TYPE; }
    static void register(PayloadRegistrar registrar) {
        registrar.playToClient(TYPE, CODEC, (msg, ctx) -> ctx.enqueueWork(() -> {
            if (ctx.player().containerMenu instanceof ResidentMenu menu && menu.containerId == msg.container())
                menu.acceptEfficiency(msg);
        }));
    }
}
