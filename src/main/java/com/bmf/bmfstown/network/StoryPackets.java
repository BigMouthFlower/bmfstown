package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.block.ModBlocks;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.chronicle.PersonalStories;
import com.bmf.bmfstown.chronicle.HistoryNames;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.menu.ResidentMenu;
import com.bmf.bmfstown.town.GraveyardData;
import com.bmf.bmfstown.town.TownSaveData;
import io.netty.buffer.ByteBuf;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/** 独立可选通道，旧的经历和墓碑包不变。所有页在服务端重新检查当前可见性。 */
public final class StoryPackets {
    private StoryPackets() {}
    private record Viewed(ResourceLocation dimension, BlockPos pos, UUID death) {}
    private static final Map<ServerPlayer, Viewed> viewing = new WeakHashMap<>();

    static void opened(ServerPlayer player, BlockPos pos, UUID death) {
        viewing.put(player, new Viewed(player.serverLevel().dimension().location(), pos.immutable(), death));
    }

    public record Request(int entity, boolean grave, int topic, int person, int page, int token)
            implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "story_request_v2"));
        public static final StreamCodec<ByteBuf, Request> CODEC = StreamCodec.of(
                (b, q) -> {
                    b.writeInt(q.entity()).writeBoolean(q.grave()).writeInt(q.topic())
                            .writeInt(q.person()).writeInt(q.page()).writeInt(q.token());
                }, b -> new Request(b.readInt(), b.readBoolean(), b.readInt(), b.readInt(), b.readInt(), b.readInt()));
        @Override public Type<Request> type() { return TYPE; }
    }

    public record Response(int token, boolean allowed, PersonalStories.Page data) implements CustomPacketPayload {
        public static final Type<Response> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "story_page_v2"));
        public static final StreamCodec<ByteBuf, Response> CODEC = StreamCodec.of(
                (b, response) -> {
                    var data = response.data();
                    b.writeInt(response.token()).writeBoolean(response.allowed());
                    b.writeInt(data.page()).writeInt(data.pages()).writeInt(data.person()).writeInt(data.people());
                    ByteBufCodecs.STRING_UTF8.encode(b, data.name());
                    ByteBufCodecs.STRING_UTF8.encode(b, data.relation());
                    b.writeInt(data.paragraphs().size());
                    for (var row : data.paragraphs()) {
                        ComponentSerialization.TRUSTED_CONTEXT_FREE_STREAM_CODEC.encode(b, row.body());
                        b.writeBoolean(row.overview());
                        b.writeLong(row.epoch()).writeLong(row.day()).writeBoolean(row.continued());
                        b.writeBoolean(row.deathDay() != null);
                        if (row.deathDay() != null) b.writeLong(row.deathDay());
                    }
                }, b -> {
                    int token = b.readInt();
                    boolean allowed = b.readBoolean();
                    int page = b.readInt(), pages = b.readInt(), person = b.readInt(), people = b.readInt();
                    String name = ByteBufCodecs.STRING_UTF8.decode(b);
                    String relation = ByteBufCodecs.STRING_UTF8.decode(b);
                    int count = b.readInt();
                    if (page < 0 || pages <= page || person < 0 || people < 0 || person >= Math.max(1, people)
                            || count < 0 || count > PersonalStories.PAGE_SIZE)
                        throw new DecoderException("Invalid personal story page");
                    var text = new ArrayList<PersonalStories.Paragraph>(count);
                    for (int i = 0; i < count; i++) {
                        var body = ComponentSerialization.TRUSTED_CONTEXT_FREE_STREAM_CODEC.decode(b);
                        boolean overview = b.readBoolean();
                        long epoch = b.readLong(), day = b.readLong();
                        boolean continued = b.readBoolean();
                        Long deathDay = b.readBoolean() ? b.readLong() : null;
                        text.add(new PersonalStories.Paragraph(body, epoch, day, deathDay, continued, overview));
                    }
                    return new Response(token, allowed, new PersonalStories.Page(page, pages, person, people,
                            name, relation, text));
                });
        @Override public Type<Response> type() { return TYPE; }
    }

    private static Response denied(Request q) {
        return new Response(q.token(), false, new PersonalStories.Page(0, 1, 0, 0, "", "", List.of()));
    }

    static boolean nearStone(ServerPlayer player, ServerLevel level, BlockPos pos) {
        return level == player.serverLevel() && player.isAlive() && level.hasChunkAt(pos)
                && player.distanceToSqr(pos.getX() + .5, pos.getY() + .5, pos.getZ() + .5) <= 64
                && level.getBlockState(pos).is(ModBlocks.GRAVE_STONE.get());
    }

    static Response pageFor(ServerPlayer player, Request q) {
        if (q.page() < 0 || q.person() < 0 || q.topic() < 0 || q.topic() >= PersonalStories.Topic.values().length)
            return denied(q);
        var topic = PersonalStories.Topic.values()[q.topic()];
        ServerLevel level = player.serverLevel();
        if (!q.grave()) {
            if (!(level.getEntity(q.entity()) instanceof Resident r) || !r.isAlive()
                    || !(player.containerMenu instanceof ResidentMenu menu) || !menu.canReadLedger(player, r))
                return denied(q);
            return new Response(q.token(), true, PersonalStories.page(r.getUUID(), r.experiences(),
                    TownCalendar.get(level).epochDay(level), topic, q.person(), q.page(),
                    com.bmf.bmfstown.chronicle.Friendships.get(level), HistoryNames.get(level)));
        }
        // 只允许查看服务端上一次实际打开的碑，客户端不能直接指定任意死者、位置或镇。
        var session = viewing.get(player);
        if (session == null || !session.dimension().equals(level.dimension().location())
                || !nearStone(player, level, session.pos())) return denied(q);
        var yard = GraveyardData.get(level);
        var grave = yard.graveAt(session.pos());
        if (grave == null || !grave.id().equals(session.death())) return denied(q);
        if (grave.townId() == null) {
            // 无归属的旧碑仍可看既有公开碑文，不向所有路人公开详细个人经历。
            if (!player.hasPermissions(2)) return denied(q);
        } else {
            var town = TownSaveData.get(level).findTown(grave.townId());
            if (town == null || !town.dimension().equals(session.dimension().toString())
                    || !(player.getUUID().equals(town.ownerId()) || town.isMember(player.getUUID())))
                return denied(q);
        }
        return new Response(q.token(), true, PersonalStories.page(yard.person(grave.id()), yard.story(grave.id()),
                TownCalendar.get(level).epochDay(level), topic, q.person(), q.page(), null, HistoryNames.get(level)));
    }

    static void register(PayloadRegistrar registrar) {
        var optional = registrar.optional();
        optional.playToServer(Request.TYPE, Request.CODEC, (q, ctx) -> ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer player
                    && NetworkRegistry.hasChannel(player.connection, Response.TYPE.id()))
                player.connection.send(pageFor(player, q));
        }));
        optional.playToClient(Response.TYPE, Response.CODEC, (r, ctx) -> ctx.enqueueWork(() ->
                com.bmf.bmfstown.client.StoryPanel.receive(r)));
    }
}
