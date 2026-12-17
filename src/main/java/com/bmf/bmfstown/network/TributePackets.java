package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.mixin.RavagerClockAccessor;
import com.bmf.bmfstown.town.HostileEncounters;
import io.netty.buffer.ByteBuf;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.monster.Ravager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** 只公布当时的需求视图；客户端只可回送服务端授权票号及两个明确操作。 */
public final class TributePackets {
    private static final int MAX_LINES = 64;
    private static final long MAX_TICKS = 24_000L * 30;
    private TributePackets() {}

    private static <T extends CustomPacketPayload> CustomPacketPayload.Type<T> id(String path) {
        return new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, path));
    }

    public record Line(ItemStack type, int needed, int held) {
        public Line {
            Objects.requireNonNull(type);
            if (type.isEmpty() || needed < 1 || held < 0) throw new IllegalArgumentException("Illegal tribute row");
            type = new ItemStack(type.getItem());
        }
        @Override public ItemStack type() { return type.copy(); }
    }

    public record Page(UUID ticket, List<Line> lines, long remainingTicks) implements CustomPacketPayload {
        public Page {
            Objects.requireNonNull(ticket);
            lines = List.copyOf(lines);
            if (lines.size() > MAX_LINES || remainingTicks < 0 || remainingTicks > MAX_TICKS) {
                throw new IllegalArgumentException("Illegal tribute view");
            }
        }
        public static final Type<Page> TYPE = id("tribute_page");
        public static final StreamCodec<ByteBuf, Page> CODEC = StreamCodec.of((b, p) -> {
            writeUuid(b, p.ticket);
            b.writeLong(p.remainingTicks).writeByte(p.lines.size());
            for (var line : p.lines) b.writeInt(BuiltInRegistries.ITEM.getId(line.type.getItem()))
                    .writeInt(line.needed).writeInt(line.held);
        }, b -> {
            UUID ticket = readUuid(b);
            long duration = b.readLong();
            int size = b.readUnsignedByte();
            if (size > MAX_LINES || duration < 0 || duration > MAX_TICKS) throw new DecoderException("Illegal tribute view");
            var entries = new ArrayList<Line>(size);
            for (int i = 0; i < size; i++) {
                int itemId = b.readInt(), need = b.readInt(), hold = b.readInt();
                var item = itemId < 0 ? null : BuiltInRegistries.ITEM.byId(itemId);
                if (item == null || item == Items.AIR || need < 1 || hold < 0) throw new DecoderException("Illegal tribute row");
                entries.add(new Line(new ItemStack(item), need, hold));
            }
            return new Page(ticket, entries, duration);
        });
        @Override public Type<Page> type() { return TYPE; }
    }

    public record Action(UUID ticket, boolean refuse) implements CustomPacketPayload {
        public static final Type<Action> TYPE = id("tribute_act");
        public static final StreamCodec<ByteBuf, Action> CODEC = StreamCodec.of(
                (b, a) -> { writeUuid(b, a.ticket); b.writeBoolean(a.refuse); },
                b -> new Action(readUuid(b), b.readBoolean()));
        @Override public Type<Action> type() { return TYPE; }
    }

    public record Result(UUID ticket, boolean refused, int status) implements CustomPacketPayload {
        public static final Type<Result> TYPE = id("tribute_result");
        public static final StreamCodec<ByteBuf, Result> CODEC = StreamCodec.of(
                (b, r) -> { writeUuid(b, r.ticket); b.writeBoolean(r.refused).writeByte(r.status); },
                b -> {
                    UUID ticket = readUuid(b);
                    boolean refused = b.readBoolean();
                    int status = b.readUnsignedByte();
                    if (status > 3) throw new DecoderException("Illegal tribute outcome");
                    return new Result(ticket, refused, status);
                });
        @Override public Type<Result> type() { return TYPE; }
    }

    /** 仅同步本次外镇入侵劫掠兽的演出，既不传送实体也不触发额外伤害。 */
    public record RavagerClock(int entityId, UUID uuid, int stun, int roar) implements CustomPacketPayload {
        public static final Type<RavagerClock> TYPE = id("raid_ravager_clock");
        public static final StreamCodec<ByteBuf, RavagerClock> CODEC = StreamCodec.of(
                (b, x) -> {
                    b.writeInt(x.entityId);
                    writeUuid(b, x.uuid);
                    b.writeByte(x.stun).writeByte(x.roar);
                }, b -> new RavagerClock(b.readInt(), readUuid(b), b.readUnsignedByte(), b.readUnsignedByte()));
        @Override public Type<RavagerClock> type() { return TYPE; }
    }

    public static void ravagerClock(ServerPlayer viewer, Ravager beast, boolean active) {
        if (viewer.connection == null || !NetworkRegistry.hasChannel(viewer.connection, RavagerClock.TYPE.id())) return;
        PacketDistributor.sendToPlayer(viewer, new RavagerClock(beast.getId(), beast.getUUID(),
                active ? Math.clamp(beast.getStunnedTick(), 0, 40) : 0,
                active ? Math.clamp(beast.getRoarTick(), 0, 20) : 0));
    }

    private static void writeUuid(ByteBuf b, UUID id) {
        b.writeLong(id.getMostSignificantBits()).writeLong(id.getLeastSignificantBits());
    }

    private static UUID readUuid(ByteBuf b) { return new UUID(b.readLong(), b.readLong()); }

    public static void show(ServerPlayer player, UUID ticket, List<Line> lines, long deadlineInTicks) {
        if (player.connection != null) PacketDistributor.sendToPlayer(player, new Page(ticket, lines,
                Math.clamp(deadlineInTicks, 0L, MAX_TICKS)));
    }

    public static void register(PayloadRegistrar registrar) {
        var optional = registrar.optional();
        optional.playToClient(RavagerClock.TYPE, RavagerClock.CODEC, (clock, ctx) -> ctx.enqueueWork(() -> {
            var level = ctx.player().level();
            if (!level.isClientSide || clock.stun > 40 || clock.roar > 20
                    || !(level.getEntity(clock.entityId) instanceof Ravager beast)
                    || !clock.uuid.equals(beast.getUUID())) return;
            var clocks = (RavagerClockAccessor) beast;
            clocks.bmfstown$setStun(clock.stun);
            clocks.bmfstown$setRoar(clock.roar);
        }));
        optional.playToClient(Page.TYPE, Page.CODEC, (page, ctx) -> ctx.enqueueWork(() ->
                com.bmf.bmfstown.client.TributeScreen.show(page)));
        optional.playToClient(Result.TYPE, Result.CODEC, (result, ctx) -> ctx.enqueueWork(() ->
                com.bmf.bmfstown.client.TributeScreen.result(result)));
        optional.playToServer(Action.TYPE, Action.CODEC, (action, ctx) -> ctx.enqueueWork(() -> {
            if (!(ctx.player() instanceof ServerPlayer player)) return;
            int code = action.refuse() ? HostileEncounters.refuse(player, action.ticket())
                    : HostileEncounters.pay(player, action.ticket());
            PacketDistributor.sendToPlayer(player, new Result(action.ticket(), action.refuse(),
                    code >= 0 && code <= 3 ? code : 1));
        }));
    }
}
