package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.town.ForeignDiplomacy;
import com.bmf.bmfstown.town.TownSaveData;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** 查询指定本镇的公开外交视图；不传虚拟坐标或可被跟踪的实体引用。 */
public final class DiplomacyPackets {
    private static final int ROWS = 12;
    private static final int MAX_PAGE = 1_000_000;
    private static final int QUERY_COOLDOWN = 3;
    private static final Map<UUID, Long> LAST_QUERY = new HashMap<>();
    private static final Map<UUID, Long> LAST_PROGRESS = new HashMap<>();
    private static final StreamCodec<ByteBuf, Optional<UUID>> FOREIGN_ID =
            ByteBufCodecs.optional(UUIDUtil.STREAM_CODEC);

    private DiplomacyPackets() {}

    public record Request(UUID host, Optional<UUID> foreignId, boolean extended, int page, int token, int libraryAction)
            implements CustomPacketPayload {
        public static final Type<Request> TYPE = typeFor("diplomacy_request");
        public static final StreamCodec<ByteBuf, Request> STREAM_CODEC = StreamCodec.composite(
                UUIDUtil.STREAM_CODEC, Request::host,
                FOREIGN_ID, Request::foreignId,
                ByteBufCodecs.BOOL, Request::extended,
                ByteBufCodecs.VAR_INT, Request::page,
                ByteBufCodecs.VAR_INT, Request::token,
                ByteBufCodecs.VAR_INT, Request::libraryAction,
                Request::new);
        @Override public Type<Request> type() { return TYPE; }
    }

    public record NeighborRow(UUID id, String name, int blocks) {
        private static final StreamCodec<ByteBuf, NeighborRow> CODEC = StreamCodec.composite(
                UUIDUtil.STREAM_CODEC, NeighborRow::id, ByteBufCodecs.stringUtf8(256), NeighborRow::name,
                ByteBufCodecs.VAR_INT, NeighborRow::blocks, NeighborRow::new);
    }

    public record Response(int token, boolean allowed, int pages, int libraryFlags, List<NeighborRow> neighbors,
                           List<Component> details, String progress) implements CustomPacketPayload {
        public static final Type<Response> TYPE = typeFor("diplomacy_page");
        /** 保留既有六参构造，旧调用无需关心进度字段。 */
        public Response(int token, boolean allowed, int pages, int libraryFlags, List<NeighborRow> neighbors,
                        List<Component> details) {
            this(token, allowed, pages, libraryFlags, neighbors, details, "");
        }
        private static final StreamCodec<ByteBuf, List<NeighborRow>> NEIGHBORS =
                NeighborRow.CODEC.apply(ByteBufCodecs.list(ROWS));
        private static final StreamCodec<RegistryFriendlyByteBuf, List<Component>> DETAILS =
                ComponentSerialization.STREAM_CODEC.apply(ByteBufCodecs.list(48));
        public static final StreamCodec<RegistryFriendlyByteBuf, Response> STREAM_CODEC = StreamCodec.of(
                (buf, value) -> {
                    ByteBufCodecs.VAR_INT.encode(buf, value.token());
                    buf.writeBoolean(value.allowed());
                    ByteBufCodecs.VAR_INT.encode(buf, value.pages());
                    ByteBufCodecs.VAR_INT.encode(buf, value.libraryFlags());
                    NEIGHBORS.encode(buf, value.neighbors());
                    DETAILS.encode(buf, value.details());
                    ByteBufCodecs.STRING_UTF8.encode(buf, value.progress() == null ? "" : value.progress());
                },
                buf -> new Response(
                        ByteBufCodecs.VAR_INT.decode(buf),
                        buf.readBoolean(),
                        ByteBufCodecs.VAR_INT.decode(buf),
                        ByteBufCodecs.VAR_INT.decode(buf),
                        NEIGHBORS.decode(buf),
                        DETAILS.decode(buf),
                        ByteBufCodecs.STRING_UTF8.decode(buf)));
        // Detail page: ordinary text lines. List page: two translated labels per row in the
        // same bounded component stream. A pre-refresh peer transmits an empty list here.
        private Component column(int row, int column) {
            return row >= 0 && row < neighbors.size() && details.size() == neighbors.size() * 2
                    ? details.get(row * 2 + column) : Component.empty();
        }
        public Component standing(int row) { return column(row, 0); }
        public Component geography(int row) { return column(row, 1); }
        public boolean libraryOpen() { return (libraryFlags & 1) != 0; }
        public boolean mayConfigureLibrary() { return (libraryFlags & 2) != 0; }
        @Override public Type<Response> type() { return TYPE; }
    }

    /** 外交页打开期间的轻量进度刷新请求；只带本镇与界面代次，不重复拉整页资料。 */
    public record ProgressRequest(UUID host, int token) implements CustomPacketPayload {
        public static final Type<ProgressRequest> TYPE = typeFor("diplomacy_progress_request");
        public static final StreamCodec<ByteBuf, ProgressRequest> STREAM_CODEC = StreamCodec.composite(
                UUIDUtil.STREAM_CODEC, ProgressRequest::host,
                ByteBufCodecs.VAR_INT, ProgressRequest::token,
                ProgressRequest::new);
        @Override public Type<ProgressRequest> type() { return TYPE; }
    }

    public record ProgressResponse(int token, boolean allowed, String progress) implements CustomPacketPayload {
        public static final Type<ProgressResponse> TYPE = typeFor("diplomacy_progress");
        public static final StreamCodec<ByteBuf, ProgressResponse> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, ProgressResponse::token,
                ByteBufCodecs.BOOL, ProgressResponse::allowed,
                ByteBufCodecs.stringUtf8(4096), ProgressResponse::progress,
                ProgressResponse::new);
        @Override public Type<ProgressResponse> type() { return TYPE; }
    }

    private static <T extends CustomPacketPayload> CustomPacketPayload.Type<T> typeFor(String name) {
        return new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, name));
    }

    public static void register(PayloadRegistrar registrar) {
        var optional = registrar.optional();
        optional.playToServer(Request.TYPE, Request.STREAM_CODEC, (request, context) ->
                context.enqueueWork(() -> {
                    if (!(context.player() instanceof ServerPlayer player)
                            || !net.neoforged.neoforge.network.registration.NetworkRegistry.hasChannel(player.connection, Response.TYPE.id())) return;
                    long now = player.getServer().overworld().getGameTime();
                    Long previous = LAST_QUERY.get(player.getUUID());
                    if (previous != null && now >= previous && now - previous < QUERY_COOLDOWN) return;
                    LAST_QUERY.put(player.getUUID(), now);
                    PacketDistributor.sendToPlayer(player, pageFor(player, request));
                }));
        optional.playToClient(Response.TYPE, Response.STREAM_CODEC, (response, context) ->
                context.enqueueWork(() -> com.bmf.bmfstown.client.DiplomacyScreen.accept(response)));
        optional.playToServer(ProgressRequest.TYPE, ProgressRequest.STREAM_CODEC, (request, context) ->
                context.enqueueWork(() -> {
                    if (!(context.player() instanceof ServerPlayer player)
                            || !net.neoforged.neoforge.network.registration.NetworkRegistry.hasChannel(player.connection, ProgressResponse.TYPE.id())) return;
                    long now = player.getServer().overworld().getGameTime();
                    Long previous = LAST_PROGRESS.get(player.getUUID());
                    if (previous != null && now >= previous && now - previous < QUERY_COOLDOWN) return;
                    LAST_PROGRESS.put(player.getUUID(), now);
                    PacketDistributor.sendToPlayer(player, progressFor(player, request));
                }));
        optional.playToClient(ProgressResponse.TYPE, ProgressResponse.STREAM_CODEC, (response, context) ->
                context.enqueueWork(() -> com.bmf.bmfstown.client.DiplomacyScreen.acceptProgress(response)));
    }

    @net.neoforged.fml.common.EventBusSubscriber(modid = BmfTown.MOD_ID)
    public static final class Sessions {
        @net.neoforged.bus.api.SubscribeEvent
        public static void loggedOut(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent event) {
            LAST_QUERY.remove(event.getEntity().getUUID());
            LAST_PROGRESS.remove(event.getEntity().getUUID());
        }
    }

    public static Response pageFor(ServerPlayer player, Request request) {
        var town = TownSaveData.get(player.serverLevel()).findTown(request.host());
        if (town == null || !town.isMember(player.getUUID()) || request.page() < 0 || request.page() > MAX_PAGE) {
            return new Response(request.token(), false, 1, 0, List.of(), List.of());
        }
        var location = ResourceLocation.tryParse(town.dimension());
        var world = location == null ? null : player.getServer().getLevel(ResourceKey.create(Registries.DIMENSION, location));
        if (world == null) return new Response(request.token(), false, 1, 0, List.of(), List.of());
        if (request.libraryAction() != -1) {
            if (request.foreignId().isPresent() || request.libraryAction() < 0 || request.libraryAction() > 1
                    || !com.bmf.bmfstown.town.ForeignVisits.setLibraryOpen(player, town.id(), request.libraryAction() == 1)) {
                return new Response(request.token(), false, 1, 0, List.of(), List.of());
            }
            com.bmf.bmfstown.town.GuideProgress.get(player.serverLevel()).discover(player, "library_exchange");
        }
        int libraryFlags = (com.bmf.bmfstown.town.ForeignVisits.libraryOpen(world, town.id()) ? 1 : 0)
                | (com.bmf.bmfstown.town.ForeignVisits.canSetLibraryOpen(player, town.id()) ? 2 : 0);
        String progress = progress(world, town);
        if (request.foreignId().isPresent()) {
            var page = ForeignDiplomacy.detail(world, town, request.extended(), request.foreignId().orElseThrow(), request.page());
            if (page == null || page.totalPages() == 0) return new Response(request.token(), false, 1, 0, List.of(), List.of());
            return new Response(request.token(), true, Math.max(1, page.totalPages()), libraryFlags, List.of(), List.copyOf(page.lines()), progress);
        }
        var neighbors = ForeignDiplomacy.neighbors(world, town, request.extended());
        int from = Math.min(neighbors.size(), request.page() * ROWS);
        var rows = neighbors.subList(from, Math.min(neighbors.size(), from + ROWS)).stream()
                .map(row -> new NeighborRow(row.id(), row.name(), row.blocks())).toList();
        var labels = new java.util.ArrayList<Component>(2 * rows.size());
        for (var row : rows) {
            var overview = ForeignDiplomacy.overview(world, town, request.extended(), row.id());
            labels.add(overview.standing());
            labels.add(overview.geography());
        }
        return new Response(request.token(), true, Math.max(1, (neighbors.size() + ROWS - 1) / ROWS),
                libraryFlags, rows, List.copyOf(labels), progress);
    }

    public static ProgressResponse progressFor(ServerPlayer player, ProgressRequest request) {
        var town = TownSaveData.get(player.serverLevel()).findTown(request.host());
        if (town == null || !town.isMember(player.getUUID())) {
            return new ProgressResponse(request.token(), false, "");
        }
        var location = ResourceLocation.tryParse(town.dimension());
        var world = location == null ? null : player.getServer().getLevel(ResourceKey.create(Registries.DIMENSION, location));
        if (world == null) return new ProgressResponse(request.token(), false, "");
        return new ProgressResponse(request.token(), true, progress(world, town));
    }

    private static String progress(net.minecraft.server.level.ServerLevel world, com.bmf.bmfstown.town.Town town) {
        String text = com.bmf.bmfstown.town.ForeignChronicle.progress(world, town);
        return text == null ? "" : text;
    }
}
