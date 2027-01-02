package com.bmf.bmfstown.notice;

import com.bmf.bmfstown.BmfTown;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.WeakHashMap;

/** 通知同步与交互协议。全部有界：单包记录数、字符串长度与请求频率均受限。 */
public final class NoticePackets {
    private NoticePackets() {}

    public static final int MAX_RECORDS_PER_PACKET = 24;
    public static final int MAX_REMOVED_PER_PACKET = 64;

    public record Waypoint(UUID token, String dimension, BlockPos min, BlockPos max, String name) {
        void write(RegistryFriendlyByteBuf b) {
            b.writeUUID(token);
            b.writeUtf(dimension, 128);
            b.writeBlockPos(min);
            b.writeBlockPos(max);
            b.writeUtf(name, 64);
        }

        static Waypoint read(RegistryFriendlyByteBuf b) {
            return new Waypoint(b.readUUID(), b.readUtf(128), b.readBlockPos(), b.readBlockPos(), b.readUtf(64));
        }
    }

    // ---------------- S → C ----------------

    public record SyncPayload(long revision, boolean reset, boolean last, List<NoticeRecord> upserts,
                              List<Long> removed) implements CustomPacketPayload {
        public static final Type<SyncPayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "notice_sync"));
        public static final StreamCodec<RegistryFriendlyByteBuf, SyncPayload> CODEC = StreamCodec.of(
                (b, p) -> {
                    b.writeVarLong(p.revision);
                    b.writeBoolean(p.reset);
                    b.writeBoolean(p.last);
                    b.writeVarInt(p.upserts.size());
                    for (NoticeRecord r : p.upserts) r.write(b);
                    b.writeVarInt(p.removed.size());
                    for (Long id : p.removed) b.writeVarLong(id);
                },
                b -> {
                    long revision = b.readVarLong();
                    boolean reset = b.readBoolean();
                    boolean last = b.readBoolean();
                    int n = b.readVarInt();
                    if (n < 0 || n > MAX_RECORDS_PER_PACKET) throw new DecoderException("notice upserts out of range");
                    List<NoticeRecord> upserts = new ArrayList<>(n);
                    for (int i = 0; i < n; i++) upserts.add(NoticeRecord.read(b));
                    int m = b.readVarInt();
                    if (m < 0 || m > MAX_REMOVED_PER_PACKET) throw new DecoderException("notice removals out of range");
                    List<Long> removed = new ArrayList<>(m);
                    for (int i = 0; i < m; i++) removed.add(b.readVarLong());
                    return new SyncPayload(revision, reset, last, List.copyOf(upserts), List.copyOf(removed));
                });

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record FeedbackPayload(long noticeId, int argIndex, boolean ok, @Nullable NoticeNode message,
                                  @Nullable Waypoint waypoint) implements CustomPacketPayload {
        public static final Type<FeedbackPayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "notice_feedback"));
        public static final StreamCodec<RegistryFriendlyByteBuf, FeedbackPayload> CODEC = StreamCodec.of(
                (b, p) -> {
                    b.writeVarLong(p.noticeId);
                    b.writeVarInt(p.argIndex);
                    b.writeBoolean(p.ok);
                    b.writeBoolean(p.message != null);
                    if (p.message != null) p.message.write(b);
                    b.writeBoolean(p.waypoint != null);
                    if (p.waypoint != null) p.waypoint.write(b);
                },
                b -> {
                    long id = b.readVarLong();
                    int arg = b.readVarInt();
                    if (arg < 0 || arg > 64) throw new DecoderException("notice arg index out of range");
                    boolean ok = b.readBoolean();
                    NoticeNode msg = b.readBoolean() ? NoticeNode.read(b) : null;
                    Waypoint wp = b.readBoolean() ? Waypoint.read(b) : null;
                    return new FeedbackPayload(id, arg, ok, msg, wp);
                });

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record WaypointResultPayload(UUID token, boolean valid, @Nullable Waypoint waypoint) implements CustomPacketPayload {
        public static final Type<WaypointResultPayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "notice_waypoint_result"));
        public static final StreamCodec<RegistryFriendlyByteBuf, WaypointResultPayload> CODEC = StreamCodec.of(
                (b, p) -> {
                    b.writeUUID(p.token);
                    b.writeBoolean(p.valid);
                    b.writeBoolean(p.waypoint != null);
                    if (p.waypoint != null) p.waypoint.write(b);
                },
                b -> {
                    UUID token = b.readUUID();
                    boolean valid = b.readBoolean();
                    Waypoint wp = b.readBoolean() ? Waypoint.read(b) : null;
                    return new WaypointResultPayload(token, valid, wp);
                });

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    // ---------------- C → S ----------------

    public record RequestPayload() implements CustomPacketPayload {
        public static final Type<RequestPayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "notice_request"));
        public static final StreamCodec<RegistryFriendlyByteBuf, RequestPayload> CODEC =
                StreamCodec.unit(new RequestPayload());

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record MarkReadPayload(long noticeId, long revision) implements CustomPacketPayload {
        public static final Type<MarkReadPayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "notice_mark_read"));
        public static final StreamCodec<RegistryFriendlyByteBuf, MarkReadPayload> CODEC = StreamCodec.of(
                (b, p) -> {
                    b.writeVarLong(p.noticeId);
                    b.writeVarLong(p.revision);
                },
                b -> new MarkReadPayload(b.readVarLong(), b.readVarLong()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record MarkAllPayload(long revision) implements CustomPacketPayload {
        public static final Type<MarkAllPayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "notice_mark_all"));
        public static final StreamCodec<RegistryFriendlyByteBuf, MarkAllPayload> CODEC = StreamCodec.of(
                (b, p) -> b.writeVarLong(p.revision), b -> new MarkAllPayload(b.readVarLong()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record ActivatePayload(long noticeId, int argIndex) implements CustomPacketPayload {
        public static final Type<ActivatePayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "notice_activate"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ActivatePayload> CODEC = StreamCodec.of(
                (b, p) -> {
                    b.writeVarLong(p.noticeId);
                    b.writeVarInt(p.argIndex);
                },
                b -> new ActivatePayload(b.readVarLong(), b.readVarInt()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record WaypointCheckPayload(UUID token, long noticeId, int argIndex) implements CustomPacketPayload {
        public static final Type<WaypointCheckPayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "notice_waypoint_check"));
        public static final StreamCodec<RegistryFriendlyByteBuf, WaypointCheckPayload> CODEC = StreamCodec.of(
                (b, p) -> {
                    b.writeUUID(p.token);
                    b.writeVarLong(p.noticeId);
                    b.writeVarInt(p.argIndex);
                },
                b -> new WaypointCheckPayload(b.readUUID(), b.readVarLong(), b.readVarInt()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    // ---------------- 发送 ----------------

    private static final MapHolder THROTTLE = new MapHolder();

    private static final class MapHolder {
        final WeakHashMap<ServerPlayer, int[]> ticks = new WeakHashMap<>();

        boolean allow(ServerPlayer p, int slot, int gap) {
            int now = p.getServer().getTickCount();
            int[] arr = ticks.computeIfAbsent(p, k -> new int[]{-100, -100, -100, -100});
            if (now - arr[slot] >= 0 && now - arr[slot] < gap) return false;
            arr[slot] = now;
            return true;
        }
    }

    private static boolean canSend(ServerPlayer p, CustomPacketPayload.Type<?> type) {
        return p.connection != null && p.connection.getConnection() != null
                && p.connection.getConnection().isConnected()
                && NetworkRegistry.hasChannel(p.connection, type.id());
    }

    /** 把一次增量按单包上限切分：首包 reset、末包 last，便于限包长并防止乱序拼接。 */
    public static List<SyncPayload> buildSyncPackets(long revision, boolean reset,
                                                     List<NoticeRecord> upserts, List<Long> removed) {
        List<NoticeRecord> allUp = upserts == null ? Collections.emptyList() : upserts;
        List<Long> allRem = removed == null ? Collections.emptyList() : removed;
        int chunks = Math.max(1, Math.max((allUp.size() + MAX_RECORDS_PER_PACKET - 1) / MAX_RECORDS_PER_PACKET,
                (allRem.size() + MAX_REMOVED_PER_PACKET - 1) / MAX_REMOVED_PER_PACKET));
        List<SyncPayload> out = new ArrayList<>(chunks);
        for (int i = 0; i < chunks; i++) {
            int u0 = i * MAX_RECORDS_PER_PACKET;
            List<NoticeRecord> up = u0 >= allUp.size() ? List.of()
                    : allUp.subList(u0, Math.min(allUp.size(), u0 + MAX_RECORDS_PER_PACKET));
            int r0 = i * MAX_REMOVED_PER_PACKET;
            List<Long> rm = r0 >= allRem.size() ? List.of()
                    : allRem.subList(r0, Math.min(allRem.size(), r0 + MAX_REMOVED_PER_PACKET));
            out.add(new SyncPayload(revision, reset && i == 0, i == chunks - 1, List.copyOf(up), List.copyOf(rm)));
        }
        return out;
    }

    public static void sendDelta(ServerPlayer player, long revision, boolean reset,
                                 List<NoticeRecord> upserts, List<Long> removed) {
        if (!canSend(player, SyncPayload.TYPE)) return;
        for (SyncPayload packet : buildSyncPackets(revision, reset, upserts, removed)) {
            PacketDistributor.sendToPlayer(player, packet);
        }
    }

    public static void sendFeedback(ServerPlayer player, FeedbackPayload payload) {
        if (!canSend(player, FeedbackPayload.TYPE)) return;
        PacketDistributor.sendToPlayer(player, payload);
    }

    public static void sendWaypoint(ServerPlayer player, WaypointResultPayload payload) {
        if (!canSend(player, WaypointResultPayload.TYPE)) return;
        PacketDistributor.sendToPlayer(player, payload);
    }

    public static void sendPendingSoon() {
        // 变更在服务器 tick 末统一按玩家增量下发，避免同一刻多次发包。
    }

    // ---------------- 注册 ----------------

    public static void register(PayloadRegistrar registrar) {
        PayloadRegistrar r = registrar.optional();
        r.playToClient(SyncPayload.TYPE, SyncPayload.CODEC, (p, c) -> c.enqueueWork(
                () -> com.bmf.bmfstown.client.notice.ClientNotices.receive(p)));
        r.playToClient(FeedbackPayload.TYPE, FeedbackPayload.CODEC, (p, c) -> c.enqueueWork(
                () -> com.bmf.bmfstown.client.notice.ClientNotices.receiveFeedback(p)));
        r.playToClient(WaypointResultPayload.TYPE, WaypointResultPayload.CODEC, (p, c) -> c.enqueueWork(
                () -> com.bmf.bmfstown.client.NoticeWaypoint.receive(p)));
        r.playToServer(RequestPayload.TYPE, RequestPayload.CODEC, (p, c) -> c.enqueueWork(() -> {
            if (!(c.player() instanceof ServerPlayer player)) return;
            if (!THROTTLE.allow(player, 0, 5)) return;
            NoticeCenter.requestFull(player);
        }));
        r.playToServer(MarkReadPayload.TYPE, MarkReadPayload.CODEC, (p, c) -> c.enqueueWork(() -> {
            if (!(c.player() instanceof ServerPlayer player)) return;
            if (!THROTTLE.allow(player, 1, 1)) return;
            NoticeCenter.markRead(player, p.noticeId(), p.revision());
        }));
        r.playToServer(MarkAllPayload.TYPE, MarkAllPayload.CODEC, (p, c) -> c.enqueueWork(() -> {
            if (!(c.player() instanceof ServerPlayer player)) return;
            if (!THROTTLE.allow(player, 2, 2)) return;
            NoticeCenter.markAllRead(player, p.revision());
        }));
        r.playToServer(ActivatePayload.TYPE, ActivatePayload.CODEC, (p, c) -> c.enqueueWork(() -> {
            if (!(c.player() instanceof ServerPlayer player)) return;
            if (!THROTTLE.allow(player, 3, 2)) return;
            FeedbackPayload result = NoticeActions.activate(player, p.noticeId(), p.argIndex());
            if (result != null) sendFeedback(player, result);
        }));
        r.playToServer(WaypointCheckPayload.TYPE, WaypointCheckPayload.CODEC, (p, c) -> c.enqueueWork(() -> {
            if (!(c.player() instanceof ServerPlayer player)) return;
            if (!THROTTLE.allow(player, 3, 10)) return;
            sendWaypoint(player, NoticeActions.recheckWaypoint(player, p.token(), p.noticeId(), p.argIndex()));
        }));
    }
}
