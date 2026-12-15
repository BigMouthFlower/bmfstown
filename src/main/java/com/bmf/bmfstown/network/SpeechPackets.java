package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.social.TownSpeechHistory;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.UUID;

/** 现场发言与按需历史分属两个通道。现场收听不依赖实体追踪或客户端偏好。 */
public final class SpeechPackets {
    private SpeechPackets() {}

    public static final int RADIUS = 16;

    /** 保留组件及动态参数，翻译交给每个收听者。实体数字 ID 只能和 UUID 一起用于定位。 */
    public record Line(UUID speakerUuid, int entityId, Component speakerName, Component body,
                       long gameTime, long dayTime, long conversationId, boolean paired) implements CustomPacketPayload {
        public static final Type<Line> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "resident_speech"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Line> STREAM_CODEC = StreamCodec.of(
                (buf, line) -> {
                    buf.writeUUID(line.speakerUuid());
                    buf.writeVarInt(line.entityId());
                    ComponentSerialization.STREAM_CODEC.encode(buf, line.speakerName());
                    ComponentSerialization.STREAM_CODEC.encode(buf, line.body());
                    buf.writeVarLong(line.gameTime());
                    buf.writeVarLong(line.dayTime());
                    buf.writeVarLong(line.conversationId());
                    buf.writeBoolean(line.paired());
                },
                buf -> new Line(buf.readUUID(), buf.readVarInt(),
                        ComponentSerialization.STREAM_CODEC.decode(buf),
                        ComponentSerialization.STREAM_CODEC.decode(buf),
                        buf.readVarLong(), buf.readVarLong(), buf.readVarLong(), buf.readBoolean()));

        @Override public Type<Line> type() { return TYPE; }
    }

    public static void register(PayloadRegistrar registrar) {
        TownSpeechPackets.register(registrar);
        registrar.optional().playToClient(Line.TYPE, Line.STREAM_CODEC, (packet, context) ->
                context.enqueueWork(() -> com.bmf.bmfstown.client.speech.ClientSpeech.receive(packet)));
    }

    /** 发言已由 DialogEngine 判定成功。每次只遍历此维度玩家，不查视线、朝向、城镇或显示模式。 */
    public static void deliver(ServerLevel level, Resident speaker, Component text, long conversationId) {
        var name = speaker.getName().copy();
        TownSpeechHistory.record(level, speaker, name, text, conversationId);
        broadcast(level, speaker, name, text, conversationId);
    }

    /** 管理员指定的测试台词保留原现场投递，不写入正式历史。 */
    public static void deliverTest(ServerLevel level, Resident speaker, Component text, long conversationId) {
        broadcast(level, speaker, speaker.getName().copy(), text, conversationId);
    }

    private static void broadcast(ServerLevel level, Resident speaker, Component name, Component text, long conversationId) {
        Line line = null;
        for (var player : level.players()) {
            if (player.level() != level || player.distanceToSqr(speaker) > RADIUS * RADIUS) continue;
            var connection = player.connection;
            if (connection == null || !connection.getConnection().isConnected()
                    || !NetworkRegistry.hasChannel(connection, Line.TYPE.id())) continue;
            if (line == null) {
                line = new Line(speaker.getUUID(), speaker.getId(), name, text.copy(),
                        level.getGameTime(), level.getDayTime(), conversationId, conversationId > 0);
            }
            PacketDistributor.sendToPlayer(player, line);
        }
    }
}
