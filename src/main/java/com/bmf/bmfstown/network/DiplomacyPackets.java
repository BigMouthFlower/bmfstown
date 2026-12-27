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

    public record Request(UUID host, Optional<UUID> foreignId, boolean extended, int page, int token,
                          int libraryAction, boolean calendar) implements CustomPacketPayload {
        public static final Type<Request> TYPE = typeFor("diplomacy_request");
        /** 保留既有六参构造：默认仍是邻镇列表。 */
        public Request(UUID host, Optional<UUID> foreignId, boolean extended, int page, int token, int libraryAction) {
            this(host, foreignId, extended, page, token, libraryAction, false);
        }
        public Request(UUID host, Optional<UUID> foreignId, boolean extended, boolean calendar,
                       int page, int token, int libraryAction) {
            this(host, foreignId, extended, page, token, libraryAction, calendar);
        }
        public static final StreamCodec<ByteBuf, Request> STREAM_CODEC = StreamCodec.of(
                (buf, value) -> {
                    UUIDUtil.STREAM_CODEC.encode(buf, value.host());
                    FOREIGN_ID.encode(buf, value.foreignId());
                    buf.writeBoolean(value.extended());
                    ByteBufCodecs.VAR_INT.encode(buf, value.page());
                    ByteBufCodecs.VAR_INT.encode(buf, value.token());
                    ByteBufCodecs.VAR_INT.encode(buf, value.libraryAction());
                    buf.writeBoolean(value.calendar());
                },
                buf -> new Request(
                        UUIDUtil.STREAM_CODEC.decode(buf),
                        FOREIGN_ID.decode(buf),
                        buf.readBoolean(),
                        ByteBufCodecs.VAR_INT.decode(buf),
                        ByteBufCodecs.VAR_INT.decode(buf),
                        ByteBufCodecs.VAR_INT.decode(buf),
                        buf.readBoolean()));
        @Override public Type<Request> type() { return TYPE; }
    }

    public record NeighborRow(UUID id, String name, int blocks) {
        private static final StreamCodec<ByteBuf, NeighborRow> CODEC = StreamCodec.composite(
                UUIDUtil.STREAM_CODEC, NeighborRow::id, ByteBufCodecs.stringUtf8(256), NeighborRow::name,
                ByteBufCodecs.VAR_INT, NeighborRow::blocks, NeighborRow::new);
    }

    public record CalendarRow(UUID id, String name, Component line) {
        private static final StreamCodec<RegistryFriendlyByteBuf, CalendarRow> CODEC = StreamCodec.of(
                (buf, row) -> {
                    UUIDUtil.STREAM_CODEC.encode(buf, row.id());
                    ByteBufCodecs.stringUtf8(256).encode(buf, row.name() == null ? "" : row.name());
                    ComponentSerialization.STREAM_CODEC.encode(buf, row.line() == null ? Component.empty() : row.line());
                },
                buf -> new CalendarRow(
                        UUIDUtil.STREAM_CODEC.decode(buf),
                        ByteBufCodecs.stringUtf8(256).decode(buf),
                        ComponentSerialization.STREAM_CODEC.decode(buf)));
    }

    public record Response(int token, boolean allowed, int pages, int libraryFlags, List<NeighborRow> neighbors,
                           List<Component> details, String progress, List<CalendarRow> calendar,
                           List<Component> calendarMessages) implements CustomPacketPayload {
        public Response {
            neighbors = neighbors == null ? List.of() : List.copyOf(neighbors);
            details = details == null ? List.of() : List.copyOf(details);
            progress = progress == null ? "" : progress;
            calendar = calendar == null ? List.of() : List.copyOf(calendar);
            calendarMessages = calendarMessages == null ? List.of() : List.copyOf(calendarMessages);
        }
        public static final Type<Response> TYPE = typeFor("diplomacy_page");
        /** 保留既有六参构造，旧调用无需关心进度与季历字段。 */
        public Response(int token, boolean allowed, int pages, int libraryFlags, List<NeighborRow> neighbors,
                        List<Component> details) {
            this(token, allowed, pages, libraryFlags, neighbors, details, "", List.of(), List.of());
        }
        public Response(int token, boolean allowed, int pages, int libraryFlags, List<NeighborRow> neighbors,
                        List<Component> details, String progress) {
            this(token, allowed, pages, libraryFlags, neighbors, details, progress, List.of(), List.of());
        }
        public Response(int token, boolean allowed, int pages, int libraryFlags, List<NeighborRow> neighbors,
                        List<Component> details, List<CalendarRow> calendar) {
            this(token, allowed, pages, libraryFlags, neighbors, details, "", calendar, List.of());
        }
        public Response(int token, boolean allowed, int pages, int libraryFlags, List<NeighborRow> neighbors,
                        List<Component> details, String progress, List<CalendarRow> calendar) {
            this(token, allowed, pages, libraryFlags, neighbors, details, progress, calendar, List.of());
        }
        public Response(int token, boolean allowed, int pages, int libraryFlags, List<NeighborRow> neighbors,
                        List<Component> details, List<CalendarRow> calendar, List<Component> calendarMessages) {
            this(token, allowed, pages, libraryFlags, neighbors, details, "", calendar, calendarMessages);
        }
        private static final StreamCodec<ByteBuf, List<NeighborRow>> NEIGHBORS =
                NeighborRow.CODEC.apply(ByteBufCodecs.list(ROWS));
        private static final StreamCodec<RegistryFriendlyByteBuf, List<Component>> DETAILS =
                ComponentSerialization.STREAM_CODEC.apply(ByteBufCodecs.list(48));
        private static final StreamCodec<RegistryFriendlyByteBuf, List<CalendarRow>> CALENDAR =
                CalendarRow.CODEC.apply(ByteBufCodecs.list(ROWS));
        private static final StreamCodec<RegistryFriendlyByteBuf, List<Component>> CALENDAR_MESSAGES =
                ComponentSerialization.STREAM_CODEC.apply(ByteBufCodecs.list(16));
        public static final StreamCodec<RegistryFriendlyByteBuf, Response> STREAM_CODEC = StreamCodec.of(
                (buf, value) -> {
                    ByteBufCodecs.VAR_INT.encode(buf, value.token());
                    buf.writeBoolean(value.allowed());
                    ByteBufCodecs.VAR_INT.encode(buf, value.pages());
                    ByteBufCodecs.VAR_INT.encode(buf, value.libraryFlags());
                    NEIGHBORS.encode(buf, value.neighbors());
                    DETAILS.encode(buf, value.details());
                    ByteBufCodecs.STRING_UTF8.encode(buf, value.progress() == null ? "" : value.progress());
                    CALENDAR.encode(buf, value.calendar());
                    CALENDAR_MESSAGES.encode(buf, value.calendarMessages());
                },
                buf -> new Response(
                        ByteBufCodecs.VAR_INT.decode(buf),
                        buf.readBoolean(),
                        ByteBufCodecs.VAR_INT.decode(buf),
                        ByteBufCodecs.VAR_INT.decode(buf),
                        NEIGHBORS.decode(buf),
                        DETAILS.decode(buf),
                        ByteBufCodecs.STRING_UTF8.decode(buf),
                        CALENDAR.decode(buf),
                        CALENDAR_MESSAGES.decode(buf)));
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
        public List<Component> calendarNotices() { return calendarMessages; }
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
            // The existing alternate-view bit selects the calendar for a list, milestones for one town.
            // Keep the request codec unchanged and apply exactly the same access checks to both detail views.
            var id = request.foreignId().orElseThrow();
            var page = request.calendar() ? ForeignDiplomacy.milestones(world, town, request.extended(), id, request.page())
                    : ForeignDiplomacy.detail(world, town, request.extended(), id, request.page());
            if (page == null || page.totalPages() == 0) return new Response(request.token(), false, 1, 0, List.of(), List.of());
            return new Response(request.token(), true, Math.max(1, page.totalPages()), libraryFlags, List.of(), List.copyOf(page.lines()), progress);
        }
        if (request.calendar()) {
            var page = ForeignDiplomacy.calendarPage(world, town, request.page());
            var rows = page.entries().stream()
                    .map(row -> new CalendarRow(row.id(), row.name(), row.line())).toList();
            return new Response(request.token(), true, Math.max(1, page.totalPages()), libraryFlags,
                    List.of(), List.of(), progress, rows, page.messages());
        }
        var neighbors = ForeignDiplomacy.neighbors(world, town, request.extended());
        int from = Math.min(neighbors.size(), request.page() * ROWS);
        var pageNeighbors = neighbors.subList(from, Math.min(neighbors.size(), from + ROWS));
        var rows = pageNeighbors.stream()
                .map(row -> new NeighborRow(row.id(), row.name(), row.blocks())).toList();
        var labels = new java.util.ArrayList<Component>(2 * rows.size());
        var overviews = ForeignDiplomacy.overviews(world, town, request.extended(), pageNeighbors);
        for (var overview : overviews) {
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
