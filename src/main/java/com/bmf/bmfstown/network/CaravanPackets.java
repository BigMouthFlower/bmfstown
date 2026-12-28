package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.trade.CaravanTrade;
import io.netty.buffer.ByteBuf;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Client requests indices and quantities to select; price, consumption and grants are server-owned. */
public final class CaravanPackets {
    private CaravanPackets() {}

    public enum Action { BEFORE, NEXT, EXCHANGE, HELP, PRESENT, ANIMAL, ROB, SETTLE, REFRESH, CHOOSE, ADD, REMOVE, CONFIRM, CANCEL, DECLINE_SETTLEMENT }

    /** Display only: low four stock bits stay with the lot. No new field or action on the wire. */
    public enum Robbery {
        READY(0, ""), MEMBER(16, "rob_member"), OUTSIDE(32, "rob_outside"),
        REPEAT(48, "rob_repeat"), FULL(64, "full"), GONE(80, "gone");

        private final int flag;
        private final String message;
        Robbery(int flag, String reason) {
            this.flag = flag;
            message = reason.isEmpty() ? "" : "caravan.bmfstown." + reason;
        }
        public int withStock(int stock) { return stock | flag; }
        public String message() { return message; }
    }

    public record Request(UUID ticket, int action, int index, int quantity) implements CustomPacketPayload {
        public Request(UUID ticket, int action) { this(ticket, action, -1, 0); }
        public static final Type<Request> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "caravan_barter_act"));
        public static final StreamCodec<ByteBuf, Request> CODEC = StreamCodec.of(
                (b, q) -> b.writeLong(q.ticket.getMostSignificantBits())
                        .writeLong(q.ticket.getLeastSignificantBits()).writeInt(q.action).writeInt(q.index).writeInt(q.quantity),
                b -> new Request(new UUID(b.readLong(), b.readLong()), b.readInt(), b.readInt(), b.readInt()));
        @Override public Type<Request> type() { return TYPE; }
    }

    public record OfferView(ItemStack goods, int remaining, int category) {}
    public record PaymentView(ItemStack item, int available, int selected, int due, int solo, int needed) {}

    private static ItemStack item(ByteBuf b) {
        int id = b.readInt(), count = b.readInt();
        var item = BuiltInRegistries.ITEM.byId(id);
        if (item == null || item == Items.AIR || count < 1 || count > 64) throw new DecoderException("Invalid barter item");
        return new ItemStack(item, count);
    }

    private static void item(ByteBuf b, ItemStack stack) {
        b.writeInt(BuiltInRegistries.ITEM.getId(stack.getItem())).writeInt(stack.getCount());
    }

    private static int length(ByteBuf b, int max) {
        int length = b.readUnsignedByte();
        if (length > max) throw new DecoderException("Invalid barter list length");
        return length;
    }

    public record Page(UUID ticket, UUID replyTo, String visitor, int stock, Component goods,
                       Component animal, String target, boolean local, boolean friend, boolean likes,
                       String denied, boolean settle, String message,
                       List<OfferView> offers, int offer, List<PaymentView> payments,
                       int readiness, boolean overflow, boolean confirming) implements CustomPacketPayload {
        public Page(UUID ticket, UUID replyTo, String visitor, int stock, Component goods, Component animal,
                    String target, boolean local, boolean friend, boolean likes, String denied, boolean settle, String message) {
            this(ticket, replyTo, visitor, stock, goods, animal, target, local, friend, likes,
                    denied, settle, message, List.of(), -1, List.of(), 0, false, false);
        }
        public String robberyDenied() {
            if (stock >= 0) {
                for (Robbery state : Robbery.values()) {
                    if ((stock & 0x70) == state.flag) return state.message;
                }
            }
            return Robbery.GONE.message();
        }

        public static final Type<Page> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "caravan_barter_page"));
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
                    b.writeByte(p.offers.size());
                    for (OfferView offer : p.offers) {
                        item(b, offer.goods());
                        b.writeInt(offer.remaining()).writeInt(offer.category());
                    }
                    b.writeInt(p.offer).writeByte(p.payments.size());
                    for (PaymentView pay : p.payments) {
                        item(b, pay.item());
                        b.writeInt(pay.available()).writeInt(pay.selected()).writeInt(pay.due())
                                .writeInt(pay.solo()).writeInt(pay.needed());
                    }
                    b.writeInt(p.readiness).writeBoolean(p.overflow).writeBoolean(p.confirming);
                }, b -> {
                    UUID ticket = new UUID(b.readLong(), b.readLong());
                    UUID previous = b.readBoolean() ? new UUID(b.readLong(), b.readLong()) : null;
                    var s = ByteBufCodecs.STRING_UTF8;
                    var c = ComponentSerialization.TRUSTED_CONTEXT_FREE_STREAM_CODEC;
                    String name = s.decode(b);
                    int stock = b.readInt();
                    Component goods = c.decode(b), animal = c.decode(b);
                    String target = s.decode(b);
                    boolean local = b.readBoolean(), friend = b.readBoolean(), likes = b.readBoolean();
                    String denied = s.decode(b);
                    boolean settle = b.readBoolean();
                    String message = s.decode(b);
                    List<OfferView> offers = new ArrayList<>();
                    for (int i = 0, n = length(b, 5); i < n; i++) offers.add(new OfferView(item(b), b.readInt(), b.readInt()));
                    int offer = b.readInt();
                    List<PaymentView> payments = new ArrayList<>();
                    for (int i = 0, n = length(b, 36); i < n; i++) payments.add(new PaymentView(item(b),
                            b.readInt(), b.readInt(), b.readInt(), b.readInt(), b.readInt()));
                    return new Page(ticket, previous, name, stock, goods, animal, target, local, friend, likes,
                            denied, settle, message, List.copyOf(offers), offer, List.copyOf(payments),
                            b.readInt(), b.readBoolean(), b.readBoolean());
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
