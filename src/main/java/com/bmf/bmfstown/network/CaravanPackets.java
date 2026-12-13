package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.trade.CaravanTrade;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.UUID;

/** 客户端只能提交一次性票和动作，不能指定价款、货量、人物或动物。 */
public final class CaravanPackets {
    private CaravanPackets() {}

    public enum Action { BEFORE, NEXT, EXCHANGE, HELP, PRESENT, ANIMAL, ROB, SETTLE, REFRESH }

    public record Request(UUID ticket, int action) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "caravan_act"));
        public static final StreamCodec<ByteBuf, Request> CODEC = StreamCodec.of(
                (b, q) -> b.writeLong(q.ticket.getMostSignificantBits())
                        .writeLong(q.ticket.getLeastSignificantBits()).writeInt(q.action),
                b -> new Request(new UUID(b.readLong(), b.readLong()), b.readInt()));
        @Override public Type<Request> type() { return TYPE; }
    }

    public record Page(UUID ticket, UUID replyTo, String visitor, int stock, Component goods,
                       Component animal, String target, boolean local, boolean friend, boolean likes,
                       String denied, boolean settle, String message) implements CustomPacketPayload {
        public static final Type<Page> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "caravan_page"));
        public static final StreamCodec<ByteBuf, Page> CODEC = StreamCodec.of(
                (b, p) -> {
                    b.writeLong(p.ticket.getMostSignificantBits()).writeLong(p.ticket.getLeastSignificantBits());
                    b.writeBoolean(p.replyTo != null);
                    if (p.replyTo != null)
                        b.writeLong(p.replyTo.getMostSignificantBits()).writeLong(p.replyTo.getLeastSignificantBits());
                    ByteBufCodecs.STRING_UTF8.encode(b, p.visitor);
                    b.writeInt(p.stock);
                    var c = ComponentSerialization.TRUSTED_CONTEXT_FREE_STREAM_CODEC;
                    c.encode(b, p.goods);
                    c.encode(b, p.animal);
                    ByteBufCodecs.STRING_UTF8.encode(b, p.target);
                    b.writeBoolean(p.local).writeBoolean(p.friend).writeBoolean(p.likes);
                    ByteBufCodecs.STRING_UTF8.encode(b, p.denied);
                    b.writeBoolean(p.settle);
                    ByteBufCodecs.STRING_UTF8.encode(b, p.message);
                }, b -> {
                    UUID ticket = new UUID(b.readLong(), b.readLong());
                    UUID previous = b.readBoolean() ? new UUID(b.readLong(), b.readLong()) : null;
                    var s = ByteBufCodecs.STRING_UTF8;
                    var c = ComponentSerialization.TRUSTED_CONTEXT_FREE_STREAM_CODEC;
                    return new Page(ticket, previous, s.decode(b), b.readInt(), c.decode(b), c.decode(b),
                            s.decode(b), b.readBoolean(), b.readBoolean(), b.readBoolean(),
                            s.decode(b), b.readBoolean(), s.decode(b));
                });
        @Override public Type<Page> type() { return TYPE; }
    }

    public static void register(PayloadRegistrar registrar) {
        var optional = registrar.optional();
        optional.playToServer(Request.TYPE, Request.CODEC, (q, ctx) -> ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer player) CaravanTrade.handle(player, q);
        }));
        optional.playToClient(Page.TYPE, Page.CODEC, (page, ctx) -> ctx.enqueueWork(() ->
                com.bmf.bmfstown.client.CaravanScreen.show(page)));
    }
}
