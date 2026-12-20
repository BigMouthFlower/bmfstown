package com.bmf.bmfstown.network;
import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.*;
import com.bmf.bmfstown.menu.ResidentMenu;
import io.netty.buffer.ByteBuf;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.*;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

@EventBusSubscriber(modid=BmfTown.MOD_ID)
public final class ArmorVisibilityPackets {
    private ArmorVisibilityPackets() {}
    public record SetSlot(int menu,int bit,boolean hidden) implements CustomPacketPayload {
        static final Type<SetSlot> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID,"armor_visibility_set"));
        static final StreamCodec<ByteBuf,SetSlot> CODEC=StreamCodec.composite(ByteBufCodecs.VAR_INT,SetSlot::menu,ByteBufCodecs.VAR_INT,SetSlot::bit,ByteBufCodecs.BOOL,SetSlot::hidden,SetSlot::new);
        public Type<SetSlot> type(){return TYPE;}
    }
    public record Sync(UUID target,int mask) implements CustomPacketPayload {
        static final Type<Sync> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID,"armor_visibility_sync"));
        static final StreamCodec<ByteBuf,Sync> CODEC=StreamCodec.composite(UUIDUtil.STREAM_CODEC,Sync::target,ByteBufCodecs.VAR_INT,Sync::mask,Sync::new);
        public Type<Sync> type(){return TYPE;}
    }
    @SubscribeEvent public static void register(RegisterPayloadHandlersEvent e){
        var r=e.registrar("4");
        r.playToServer(SetSlot.TYPE,SetSlot.CODEC,(v,c)->c.enqueueWork(()->{
            if (!(c.player() instanceof ServerPlayer p) || v.bit()!=1 && v.bit()!=2 && v.bit()!=4 && v.bit()!=8) return;
            LivingEntity target;
            if (v.menu()==-1 && p.containerMenu==p.inventoryMenu) target=p;
            else if (p.containerMenu instanceof ResidentMenu m && m.containerId==v.menu() && m.canSetArmorAppearance(p)) target=m.getResident();
            else return;
            int before=ArmorVisibility.mask(target), after=v.hidden()?before|v.bit():before&~v.bit();
            if (before!=after) { ArmorVisibility.set(target,after); PacketDistributor.sendToPlayersTrackingEntityAndSelf(target,new Sync(target.getUUID(),after)); }
        }));
        r.playToClient(Sync.TYPE,Sync.CODEC,(v,c)->c.enqueueWork(()->com.bmf.bmfstown.client.ArmorVisibilityClient.accept(v.target(),v.mask())));
    }
    private static void send(ServerPlayer p, LivingEntity e) {
        if (p.connection == null || p.connection.getConnection() == null || !p.connection.getConnection().isConnected()
                || !net.neoforged.neoforge.network.registration.NetworkRegistry.hasChannel(p.connection, Sync.TYPE.id())) return;
        PacketDistributor.sendToPlayer(p,new Sync(e.getUUID(),ArmorVisibility.mask(e)));
    }
    @SubscribeEvent public static void track(PlayerEvent.StartTracking e) {
        if(e.getEntity() instanceof ServerPlayer p && e.getTarget() instanceof LivingEntity t && ArmorVisibility.supported(t)) send(p,t);
    }
    @SubscribeEvent public static void clonePlayer(PlayerEvent.Clone e){ArmorVisibility.set(e.getEntity(),ArmorVisibility.mask(e.getOriginal()));}
    @SubscribeEvent public static void login(PlayerEvent.PlayerLoggedInEvent e){if(e.getEntity() instanceof ServerPlayer p)send(p,p);}
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e){if(e.getEntity() instanceof ServerPlayer p)send(p,p);}
    @SubscribeEvent public static void respawn(PlayerEvent.PlayerRespawnEvent e){if(e.getEntity() instanceof ServerPlayer p)send(p,p);}
}
