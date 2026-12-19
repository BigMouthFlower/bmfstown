package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import java.util.UUID;

/** A small permission-filtered projection, never a client command or combat authority. */
public final class RaidHudPackets {
    private RaidHudPackets() {}
    public enum State { CLEAR, DEMAND, WARNING, ASSEMBLING, EXTERIOR, AWAIT_RETURN, BATTLE, PAUSED_EMPTY, PAUSED_FIELD, WON, WITHDREW, FAILED, PAID }
    public record Cost(String item, int count) {}
    public record Envoy(UUID id,String name,String dimension,net.minecraft.core.BlockPos pos) {}
    public record View(UUID encounter, State state, String town, String faction, long remaining, long total,
                       int enemies, boolean advancing, String detail, java.util.List<Cost> goods, Envoy envoy) implements CustomPacketPayload {
        public View(UUID encounter, State state, String town, String faction, long remaining, long total, int enemies, boolean advancing) {
            this(encounter,state,town,faction,remaining,total,enemies,advancing,"",java.util.List.of(),null);
        }
        public static final Type<View> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID,"raid_hud_v2"));
        public static final StreamCodec<FriendlyByteBuf,View> CODEC = StreamCodec.of((b,v)->{
            b.writeUUID(v.encounter); b.writeEnum(v.state); b.writeUtf(v.town); b.writeUtf(v.faction);
            b.writeVarLong(v.remaining); b.writeVarLong(v.total); b.writeVarInt(v.enemies); b.writeBoolean(v.advancing);
            b.writeUtf(v.detail,32);
            b.writeCollection(v.goods,(buf,c)->{buf.writeUtf(c.item,256);buf.writeVarInt(c.count);});
            b.writeNullable(v.envoy,(buf,a)->{buf.writeUUID(a.id);buf.writeUtf(a.name);buf.writeUtf(a.dimension);buf.writeBlockPos(a.pos);});
        }, b -> new View(b.readUUID(),b.readEnum(State.class),b.readUtf(),b.readUtf(),
                b.readVarLong(),b.readVarLong(),b.readVarInt(),b.readBoolean(),b.readUtf(32),b.readList(buf->new Cost(buf.readUtf(256),buf.readVarInt())),
                b.readNullable(buf->new Envoy(buf.readUUID(),buf.readUtf(),buf.readUtf(),buf.readBlockPos()))));
        @Override public Type<View> type() { return TYPE; }
        public View withTime(long t) { return new View(encounter,state,town,faction,t,total,enemies,advancing,detail,goods,envoy); }
        public long after(long ticks) { return Math.max(0,remaining-(advancing? Math.max(0,ticks):0)); }
    }
    public static View clear(UUID id) { return new View(id,State.CLEAR,"","",0,0,0,false); }
    public static boolean send(ServerPlayer p, View v) {
        if(p.connection==null || p.connection.getConnection()==null
                || !p.connection.getConnection().isConnected()
                || !NetworkRegistry.hasChannel(p.connection,View.TYPE.id())) return false;
        PacketDistributor.sendToPlayer(p,v); return true;
    }
    static void register(PayloadRegistrar registrar) {
        registrar.optional().playToClient(View.TYPE,View.CODEC,(v,c)->c.enqueueWork(()->com.bmf.bmfstown.client.RaidHud.receive(v)));
    }
}
