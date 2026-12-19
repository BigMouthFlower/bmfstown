package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.menu.ResidentMenu;
import com.bmf.bmfstown.town.GuideDiscovery;
import com.bmf.bmfstown.town.GuideProgress;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/** 新手指南的个人发现/已读同步与读取标记。 */
public final class GuidePackets {

    private GuidePackets() {}

    public record Sync(String discovered, String read) implements CustomPacketPayload {
        public static final Type<Sync> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "guide_sync"));
        public static final StreamCodec<ByteBuf, Sync> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, Sync::discovered,
                ByteBufCodecs.STRING_UTF8, Sync::read,
                Sync::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record Request() implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "guide_request"));
        public static final StreamCodec<ByteBuf, Request> CODEC = StreamCodec.unit(new Request());

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record Read(String entryId) implements CustomPacketPayload {
        public static final Type<Read> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "guide_read"));
        public static final StreamCodec<ByteBuf, Read> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, Read::entryId,
                Read::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record Discover(String ids) implements CustomPacketPayload {
        public static final Type<Discover> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "guide_discover"));
        public static final StreamCodec<ByteBuf, Discover> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, Discover::ids,
                Discover::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 客户端只报告正在查看的镇民实体 ID；发现内容由服务端读取实体权威数据后决定。 */
    public record ObserveResident(int entityId) implements CustomPacketPayload {
        public static final Type<ObserveResident> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "guide_observe_resident"));
        public static final StreamCodec<ByteBuf, ObserveResident> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, ObserveResident::entityId,
                ObserveResident::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    static void register(PayloadRegistrar registrar) {
        var optional = registrar.optional();
        optional.playToClient(Sync.TYPE, Sync.CODEC, (payload, ctx) -> ctx.enqueueWork(() ->
                com.bmf.bmfstown.client.GuideClient.handleSync(payload)));
        optional.playToServer(Request.TYPE, Request.CODEC, (payload, ctx) -> ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer player) {
                GuideProgress data = GuideProgress.get(player.serverLevel());
                if (!data.discover(player, GuideDiscovery.fromPlayerWithTown(player))) {
                    sendSync(player);
                }
            }
        }));
        optional.playToServer(Read.TYPE, Read.CODEC, (payload, ctx) -> ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer player) {
                GuideProgress.get(player.serverLevel()).markRead(player, payload.entryId());
            }
        }));
        optional.playToServer(Discover.TYPE, Discover.CODEC, (payload, ctx) -> {
            // 旧客户端上报协议保留兼容，但内容不再作为发现依据；所有发现必须由服务端核实。
        });
        optional.playToServer(ObserveResident.TYPE, ObserveResident.CODEC, (payload, ctx) -> ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer player) {
                var level = player.serverLevel();
                if (level.getEntity(payload.entityId()) instanceof Resident resident
                        && GuideDiscovery.canObserveResidentFromMenu(player, resident)) {
                    GuideProgress.get(level).discoverFromResidentPanel(player, resident);
                }
            }
        }));
    }

    public static void sendSync(ServerPlayer player) {
        if (player == null || player.connection == null
                || player.connection.getConnection() == null
                || !player.connection.getConnection().isConnected()
                || !NetworkRegistry.hasChannel(player.connection, Sync.TYPE.id())) return;
        GuideProgress data = GuideProgress.get(player.serverLevel());
        PacketDistributor.sendToPlayer(player, new Sync(
                String.join(",", data.discoveredList(player.getUUID())),
                String.join(",", data.readList(player.getUUID()))));
    }
}
