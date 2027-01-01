package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.town.HostileEncounters;
import com.bmf.bmfstown.town.NameIdentity;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import java.util.*;

@EventBusSubscriber(modid=BmfTown.MOD_ID)
public final class NameBadgePackets {
    private NameBadgePackets(){}
    public record Badges(boolean directory,Map<UUID,NameIdentity> roles) implements CustomPacketPayload {
        static final Type<Badges> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID,"visible_name_badges"));
        static final StreamCodec<RegistryFriendlyByteBuf,Badges> CODEC=StreamCodec.of((b,p)->{
            b.writeBoolean(p.directory); b.writeVarInt(p.roles.size());
            p.roles.forEach((id,role)->{b.writeUUID(id);b.writeEnum(role);});
        },b->{boolean dir=b.readBoolean();int count=b.readVarInt();
            if(count<0||count>128)throw new io.netty.handler.codec.DecoderException("invalid badge count");
            Map<UUID,NameIdentity> rows=new HashMap<>();
            while(count-->0)rows.put(b.readUUID(),b.readEnum(NameIdentity.class));
            return new Badges(dir,Map.copyOf(rows));});
        public Type<Badges> type(){return TYPE;}
    }
    public static void register(PayloadRegistrar r){
        r.optional().playToClient(Badges.TYPE,Badges.CODEC,(p,c)->c.enqueueWork(()->com.bmf.bmfstown.client.speech.NameBadges.receive(p)));
    }
    private static final class Watch {
        final Map<UUID,Integer> tracked=new HashMap<>();
        final Map<UUID,NameIdentity> sent=new HashMap<>();
    }
    private static final Map<ServerPlayer,Watch> watching=new WeakHashMap<>();
    private static boolean connected(ServerPlayer p) {
        // A listener can exist before a channel opens or after its removal.
        var listener = p.connection;
        return listener != null && listener.getConnection().isConnected()
                && NetworkRegistry.hasChannel(listener, Badges.TYPE.id());
    }
    @SubscribeEvent public static void start(PlayerEvent.StartTracking e){
        if(e.getEntity() instanceof ServerPlayer p && e.getTarget() instanceof LivingEntity a &&
            (a instanceof Resident || HostileEncounters.managedActor(a)) && connected(p)){
            var w=watching.computeIfAbsent(p,k->new Watch());w.tracked.put(a.getUUID(),a.getId());w.sent.remove(a.getUUID());
        }
    }
    @SubscribeEvent public static void stop(PlayerEvent.StopTracking e){
        if(e.getEntity() instanceof ServerPlayer p && watching.containsKey(p)){
            var w=watching.get(p);UUID id=e.getTarget().getUUID();w.tracked.remove(id);w.sent.remove(id);
        }
    }
    @SubscribeEvent public static void leave(PlayerEvent.PlayerLoggedOutEvent e){watching.remove(e.getEntity());}
    @SubscribeEvent public static void tick(PlayerTickEvent.Post e){
        if(!(e.getEntity() instanceof ServerPlayer p)||p.tickCount%10!=0)return;
        var w=watching.get(p);if(w==null||w.tracked.isEmpty()||!connected(p))return;
        var delta=new HashMap<UUID,NameIdentity>();
        w.tracked.forEach((id,netId)->{
            var a=p.serverLevel().getEntity(netId);
            var role=a instanceof LivingEntity l&&id.equals(a.getUUID())?NameIdentity.of(p,l):NameIdentity.UNKNOWN;
            if(w.sent.put(id,role)!=role){delta.put(id,role);if(delta.size()==128){p.connection.send(new Badges(false,Map.copyOf(delta)));delta.clear();}}
        });
        if(!delta.isEmpty())p.connection.send(new Badges(false,Map.copyOf(delta)));
    }
    static void directory(ServerPlayer p,LocatorPackets.Page page){
        if(!connected(p)||page.index()<0)return;
        var roles=new HashMap<UUID,NameIdentity>();
        // Only the already-authorized directory result. No expansion of J or V tracking scope.
        for(var r:page.rows())for(var level:p.serverLevel().getServer().getAllLevels()){
            if(!level.dimension().location().toString().equals(r.dimension()))continue;
            if(level.getEntity(r.id()) instanceof LivingEntity actor)roles.put(r.id(),NameIdentity.of(p,actor));
            break;
        }
        p.connection.send(new Badges(true,Map.copyOf(roles)));
    }
}