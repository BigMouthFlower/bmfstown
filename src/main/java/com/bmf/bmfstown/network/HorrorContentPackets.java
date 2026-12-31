package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.client.FogContentClient;
import com.bmf.bmfstown.eerie.HorrorContent;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/** The world owns this one policy; every request is rechecked on the server. */
@EventBusSubscriber(modid=BmfTown.MOD_ID)
public final class HorrorContentPackets {
    private HorrorContentPackets() {}
    private static <T extends CustomPacketPayload> CustomPacketPayload.Type<T> type(String path) {
        return new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID,path));
    }
    public record Choice(boolean enabled) implements CustomPacketPayload {
        static final Type<Choice> TYPE=HorrorContentPackets.type("horror_content_choice");
        static final StreamCodec<ByteBuf,Choice> CODEC=StreamCodec.composite(
                ByteBufCodecs.BOOL,Choice::enabled,Choice::new);
        @Override public Type<Choice> type(){return TYPE;}
    }
    public record State(boolean selected,boolean enabled,boolean canChange,boolean localWorld) implements CustomPacketPayload {
        static final Type<State> TYPE=HorrorContentPackets.type("horror_content_state");
        static final StreamCodec<ByteBuf,State> CODEC=StreamCodec.composite(
                ByteBufCodecs.BOOL,State::selected,ByteBufCodecs.BOOL,State::enabled,
                ByteBufCodecs.BOOL,State::canChange,ByteBufCodecs.BOOL,State::localWorld,State::new);
        @Override public Type<State> type(){return TYPE;}
    }
    public static void choose(boolean on){PacketDistributor.sendToServer(new Choice(on));}
    public static boolean canChange(ServerPlayer p) {
        MinecraftServer s=p.server;
        return s.isDedicatedServer()?p.hasPermissions(2):s.isSingleplayerOwner(p.getGameProfile());
    }
    public static State state(ServerPlayer p) {
        MinecraftServer s=p.server;
        return new State(HorrorContent.selected(s),HorrorContent.enabled(s),canChange(p),
                !s.isDedicatedServer() && s.isSingleplayerOwner(p.getGameProfile()));
    }
    private static void send(ServerPlayer p){PacketDistributor.sendToPlayer(p,state(p));}
    public static boolean apply(ServerPlayer p,boolean on) {
        if(!canChange(p)){send(p);return false;}
        boolean changed=HorrorContent.set(p.server,on);
        if(changed){for(ServerPlayer other:p.server.getPlayerList().getPlayers())send(other);}
        else send(p);
        return changed;
    }
    static void register(PayloadRegistrar r) {
        r.playToServer(Choice.TYPE,Choice.CODEC,(msg,ctx)->ctx.enqueueWork(()->{
            if(ctx.player() instanceof ServerPlayer p)apply(p,msg.enabled());
        }));
        r.playToClient(State.TYPE,State.CODEC,(msg,ctx)->ctx.enqueueWork(()->
                FogContentClient.receive(ctx.connection(),msg.selected(),msg.enabled(),msg.canChange(),msg.localWorld())));
    }
    @SubscribeEvent public static void login(PlayerEvent.PlayerLoggedInEvent e){
        if(e.getEntity() instanceof ServerPlayer p)send(p);
    }
    @SubscribeEvent public static void respawn(PlayerEvent.PlayerRespawnEvent e){
        if(e.getEntity() instanceof ServerPlayer p)send(p);
    }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e){
        if(e.getEntity() instanceof ServerPlayer p)send(p);
    }
}