package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.book.BookshelfPreview;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.Map;
import java.util.WeakHashMap;

/** The server answers one aim-qualified name to the requesting player only. */
public final class BookshelfPreviewPackets {
    // Accessed only on the logical server thread; disconnected players are not retained.
    private static final Map<ServerPlayer, Integer> LAST_QUERY = new WeakHashMap<>();

    private BookshelfPreviewPackets() {}

    public record Query(int id, ResourceLocation dimension, BlockPos pos, int slot)
            implements CustomPacketPayload {
        public static final Type<Query> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "bookshelf_query"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Query> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Query::id, ResourceLocation.STREAM_CODEC, Query::dimension,
                BlockPos.STREAM_CODEC, Query::pos, ByteBufCodecs.VAR_INT, Query::slot, Query::new);

        @Override public Type<Query> type() { return TYPE; }
    }

    public record Name(int id, Component text) implements CustomPacketPayload {
        public static final Type<Name> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "bookshelf_name"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Name> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Name::id, ComponentSerialization.STREAM_CODEC, Name::text, Name::new);

        @Override public Type<Name> type() { return TYPE; }
    }

    public static void register(PayloadRegistrar registrar) {
        var optional = registrar.optional();
        optional.playToServer(Query.TYPE, Query.STREAM_CODEC, (query, context) -> {
            if (context.player() instanceof ServerPlayer player) answer(player, query);
        });
        optional.playToClient(Name.TYPE, Name.STREAM_CODEC, (name, context) ->
                com.bmf.bmfstown.client.BookshelfPreviewHud.receive(name));
    }

    private static void answer(ServerPlayer player, Query query) {
        int now = player.serverLevel().getServer().getTickCount();
        Integer last = LAST_QUERY.get(player);
        if (last != null && now - last < 4) return;
        LAST_QUERY.put(player, now);

        var level = player.serverLevel();
        if (player.getCamera() != player || !level.dimension().location().equals(query.dimension())
                || !NetworkRegistry.hasChannel(player.connection, Name.TYPE.id())) return;
        BookshelfPreview.lookup(player, level, query.pos(), query.slot()).ifPresent(text ->
                PacketDistributor.sendToPlayer(player, new Name(query.id(), text)));
    }
}
