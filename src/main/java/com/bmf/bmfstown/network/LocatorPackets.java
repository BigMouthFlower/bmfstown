package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.town.LocatorDirectory;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import java.util.*;

public final class LocatorPackets {
    private LocatorPackets() {}
    public static final UUID NONE=new UUID(0,0);
    public static final int PAGE=12;
    public record Request(int page,UUID selected) implements CustomPacketPayload {
        public static final Type<Request> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID,"locator_query"));
        static final StreamCodec<RegistryFriendlyByteBuf,Request> CODEC=StreamCodec.of(
            (b,p)->{b.writeVarInt(p.page);b.writeUUID(p.selected);}, b->new Request(b.readVarInt(),b.readUUID()));
        public Type<Request> type(){return TYPE;}
    }
    public enum Role {ENVOY,VISITOR,WANDERER}
    public record Entry(UUID id,int entity,String name,String origin,Role role,String dimension,BlockPos position){
        public void write(RegistryFriendlyByteBuf b){
            b.writeUUID(id); b.writeVarInt(entity); b.writeUtf(name); b.writeUtf(origin);
            b.writeEnum(role); b.writeUtf(dimension); b.writeBlockPos(position);
        }
        static Entry read(RegistryFriendlyByteBuf b){return new Entry(b.readUUID(),b.readVarInt(),b.readUtf(),b.readUtf(),b.readEnum(Role.class),b.readUtf(),b.readBlockPos());}
    }
    public record Page(int index,int pages,List<Entry> rows,Optional<Entry> selected, UUID requested) implements CustomPacketPayload {
        static final Type<Page> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID,"locator_page"));
        static final StreamCodec<RegistryFriendlyByteBuf,Page> CODEC=StreamCodec.of((b,p)->{
            b.writeVarInt(p.index);b.writeVarInt(p.pages);b.writeVarInt(p.rows.size());p.rows.forEach(e->e.write(b));
            b.writeBoolean(p.selected.isPresent());p.selected.ifPresent(e->e.write(b));b.writeUUID(p.requested);
        }, b->{int index=b.readVarInt(),pages=b.readVarInt(),count=b.readVarInt();
            if(count<0||count>PAGE)throw new io.netty.handler.codec.DecoderException("invalid locator page");
            var rows=new ArrayList<Entry>();for(int i=0;i<count;i++)rows.add(Entry.read(b));
            return new Page(index,pages,List.copyOf(rows),b.readBoolean()?Optional.of(Entry.read(b)):Optional.empty(),b.readUUID());});
        public Type<Page> type(){return TYPE;}
    }
    private static final Map<ServerPlayer,Integer> last=new WeakHashMap<>();
    public static void register(PayloadRegistrar registrar){
        var r=registrar.optional();
        r.playToServer(Request.TYPE,Request.CODEC,(q,c)->c.enqueueWork(()->{
            if(!(c.player() instanceof ServerPlayer p) || !net.neoforged.neoforge.network.registration.NetworkRegistry.hasChannel(p.connection,Page.TYPE.id()))return;
            int tick=p.getServer().getTickCount(); Integer prev=last.get(p);
            if(prev!=null&&tick-prev<4)return;
            last.put(p,tick);var page=LocatorDirectory.page(p,q);p.connection.send(page);NameBadgePackets.directory(p,page);
        }));
        r.playToClient(Page.TYPE,Page.CODEC,(p,c)->c.enqueueWork(()->com.bmf.bmfstown.client.speech.ClientLocator.receive(p)));
    }
}
