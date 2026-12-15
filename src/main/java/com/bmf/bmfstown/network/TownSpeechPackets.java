package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.social.TownSpeechHistory;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/** 记录页不经过现场接收器，不生成任何字幕、气泡或本地收听记录。 */
public final class TownSpeechPackets {
    private TownSpeechPackets() {}
    public static final UUID AUTO = new UUID(0, 0);
    private static final Map<ServerPlayer, Integer> lastQuery = new WeakHashMap<>();

    public record Request(UUID town, long before, int token) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "town_speech_request"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of(
                (buf, request) -> {
                    buf.writeUUID(request.town());
                    buf.writeVarLong(request.before());
                    buf.writeVarInt(request.token());
                }, buf -> new Request(buf.readUUID(), buf.readVarLong(), buf.readVarInt()));
        @Override public Type<Request> type() { return TYPE; }
    }

    /** nextTown 只包含下一座有权读取的城镇。older 为 0 表示已到达本镇保留范围的开头。 */
    public record Response(int token, UUID town, String name, UUID nextTown, long older,
                           List<SpeechPackets.Line> lines) implements CustomPacketPayload {
        public static final Type<Response> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "town_speech_page"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Response> CODEC = StreamCodec.of(
                (buf, response) -> {
                    buf.writeVarInt(response.token());
                    buf.writeUUID(response.town());
                    buf.writeUtf(response.name());
                    buf.writeUUID(response.nextTown());
                    buf.writeVarLong(response.older());
                    buf.writeVarInt(response.lines().size());
                    for (var line : response.lines()) SpeechPackets.Line.STREAM_CODEC.encode(buf, line);
                }, buf -> {
                    int token = buf.readVarInt();
                    UUID town = buf.readUUID();
                    String name = buf.readUtf();
                    UUID next = buf.readUUID();
                    long older = buf.readVarLong();
                    int count = buf.readVarInt();
                    if (count < 0 || count > TownSpeechHistory.PAGE_SIZE)
                        throw new DecoderException("Invalid town speech page size " + count);
                    var lines = new ArrayList<SpeechPackets.Line>(count);
                    for (int i = 0; i < count; i++) lines.add(SpeechPackets.Line.STREAM_CODEC.decode(buf));
                    return new Response(token, town, name, next, older, List.copyOf(lines));
                });
        @Override public Type<Response> type() { return TYPE; }
    }

    private static boolean inside(ServerPlayer player, Town town) {
        return player.serverLevel().dimension().location().toString().equals(town.dimension())
                && town.contains(player.blockPosition());
    }

    /** 有白名单时沿用城镇纪事；无白名单的旧镇不允许陌生人远程枚举。 */
    public static boolean canRead(ServerPlayer player, Town town) {
        return ChroniclePackets.canRead(player, town)
                && (town.protectionEnabled() || player.getUUID().equals(town.ownerId()) || inside(player, town));
    }

    private static Response denied(int token) {
        return new Response(token, AUTO, "", AUTO, 0, List.of());
    }

    /** 每一页重查，由服务器选择首镇；指定无权城镇时绝不回退到别镇。 */
    public static Response pageFor(ServerPlayer player, Request request) {
        if (request.before() <= 0) return denied(request.token());
        var level = player.serverLevel();
        var towns = TownSaveData.get(level).allTowns().stream().filter(t -> canRead(player, t)).toList();
        if (towns.isEmpty()) return denied(request.token());
        boolean auto = AUTO.equals(request.town());
        Town town = towns.stream().filter(t -> auto ? inside(player, t) : t.id().equals(request.town()))
                .findFirst().orElse(auto ? towns.getFirst() : null);
        if (town == null) return denied(request.token());
        UUID next = towns.size() == 1 ? AUTO : towns.get((towns.indexOf(town) + 1) % towns.size()).id();
        var page = TownSpeechHistory.get(level, town.id()).before(request.before());
        var lines = new ArrayList<SpeechPackets.Line>();
        for (var entry : page.entries()) {
            try {
                var name = Component.Serializer.fromJson(entry.nameJson(), level.registryAccess());
                var body = Component.Serializer.fromJson(entry.textJson(), level.registryAccess());
                if (name != null && body != null) {
                    lines.add(new SpeechPackets.Line(entry.speaker(), -1, name, body,
                            entry.gameTime(), entry.dayTime(), entry.conversation(), entry.conversation() > 0));
                }
            } catch (RuntimeException malformed) {
                BmfTown.LOGGER.warn("Cannot read town speech {}:{}", town.id(), entry.sequence());
            }
        }
        return new Response(request.token(), town.id(), town.name(), next,
                page.hasMore() ? page.entries().getFirst().sequence() : 0, List.copyOf(lines));
    }

    static void register(PayloadRegistrar registrar) {
        var optional = registrar.optional();
        optional.playToServer(Request.TYPE, Request.CODEC, (request, ctx) -> ctx.enqueueWork(() -> {
            if (!(ctx.player() instanceof ServerPlayer player)
                    || !NetworkRegistry.hasChannel(player.connection, Response.TYPE.id())) return;
            int now = player.getServer().getTickCount();
            Integer previous = lastQuery.put(player, now);
            if (previous != null && previous == now) {
                player.connection.send(denied(request.token()));
                return;
            }
            player.connection.send(pageFor(player, request));
        }));
        optional.playToClient(Response.TYPE, Response.CODEC, (response, ctx) -> ctx.enqueueWork(() ->
                com.bmf.bmfstown.client.speech.SpeechHistoryScreen.receive(response)));
    }
}
