package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.town.*;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.*;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import java.util.*;

public final class TownMemberPackets {
    private TownMemberPackets(){}
    public record Action(String town,String op,String arg) implements CustomPacketPayload {
        static final Type<Action> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID,"members_action"));
        static final StreamCodec<ByteBuf,Action> CODEC=StreamCodec.composite(ByteBufCodecs.stringUtf8(36),Action::town, ByteBufCodecs.stringUtf8(16),Action::op,ByteBufCodecs.stringUtf8(200),Action::arg,Action::new);
        public Type<Action> type(){return TYPE;}
    }
    public record View(String town,String op,String json) implements CustomPacketPayload {
        static final Type<View> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID,"members_view"));
        static final StreamCodec<ByteBuf,View> CODEC=StreamCodec.composite(ByteBufCodecs.stringUtf8(36),View::town,ByteBufCodecs.stringUtf8(16),View::op,ByteBufCodecs.STRING_UTF8,View::json,View::new);
        public Type<View> type(){return TYPE;}
    }
    public static void register(PayloadRegistrar r){
        r.playToServer(Action.TYPE,Action.CODEC,(a,c)->c.enqueueWork(()->{if(c.player() instanceof ServerPlayer p) handle(p,a);}));
        r.playToClient(View.TYPE,View.CODEC,(v,c)->c.enqueueWork(()->com.bmf.bmfstown.client.TownMemberScreen.receive(v)));
    }
    private record Ticket(UUID nonce,UUID town,UUID sender,UUID recipient,long expires){}
    private record Confirmation(Ticket ticket,Set<UUID> members){}
    private static final class State {
        final Map<UUID,Long> nextInvite=new HashMap<>();
        final Map<UUID,Confirmation> challenges=new HashMap<>();
        final Map<UUID,Ticket> invites=new HashMap<>();
        void expire(long now){invites.values().removeIf(t->t.expires<=now);challenges.values().removeIf(c->c.ticket.expires<=now);nextInvite.values().removeIf(end->end<=now);}
    }
    private static final Map<MinecraftServer,State> states=new WeakHashMap<>();
    private static State state(ServerPlayer p){State s=states.computeIfAbsent(p.getServer(),k->new State());s.expire(now(p));return s;}
    private static long now(ServerPlayer p){return p.getServer().overworld().getGameTime();}
    static UUID id(String raw){try{return UUID.fromString(raw);}catch(IllegalArgumentException e){return null;}}
    private static void show(ServerPlayer p,Town t,String op,com.google.gson.JsonObject data){
        PacketDistributor.sendToPlayer(p,new View(t.id().toString(),op,data.toString()));
    }
    private static void msg(ServerPlayer p,String key){p.sendSystemMessage(Component.translatable("member.bmfstown."+key));}
    private static com.google.gson.JsonObject info(Town t){var j=new com.google.gson.JsonObject();j.addProperty("name",t.name());return j;}
    public static void cancelDebugInvites(ServerPlayer p, Town t) {
        if (!t.members().containsKey(p.getUUID())) {
            state(p).invites.values().removeIf(x -> x.town.equals(t.id()) && x.sender.equals(p.getUUID()));
        }
    }
    private static boolean validSender(ServerPlayer recipient, Town town, UUID sender) {
        if (town.members().containsKey(sender)) return true;
        return town.debugManagement(recipient.getServer().getPlayerList().getPlayer(sender));
    }
    public static boolean invite(ServerPlayer p,Town t,UUID recipient){
        if(!t.canManageRoster(p)||recipient==null||recipient.equals(p.getUUID())||t.members().containsKey(recipient))return false;
        ServerPlayer other=p.getServer().getPlayerList().getPlayer(recipient);if(other==null){msg(p,"offline");return false;}
        State s=state(p);
        if(s.invites.values().stream().anyMatch(x->x.town.equals(t.id())&&x.recipient.equals(recipient))){msg(p,"pending");return false;}
        if(s.invites.values().stream().filter(x->x.sender.equals(p.getUUID())).count()>=32){msg(p,"pending");return false;}
        Ticket x=new Ticket(UUID.randomUUID(),t.id(),p.getUUID(),recipient,now(p)+2400);
        if(s.nextInvite.getOrDefault(recipient,0L)>now(p)){msg(p,"pending");return false;}
        s.nextInvite.put(recipient,now(p)+200);s.invites.put(x.nonce,x);var j=info(t);j.addProperty("nonce",x.nonce.toString());j.addProperty("sender",p.getGameProfile().getName());
        show(other,t,"invited",j);msg(p,"sent");return true;
    }
    public static boolean challenge(ServerPlayer p,Town t){
        if(!t.members().containsKey(p.getUUID())){msg(p,"denied");return false;}
        Ticket x=new Ticket(UUID.randomUUID(),t.id(),p.getUUID(),p.getUUID(),now(p)+1200);
        state(p).challenges.put(p.getUUID(),new Confirmation(x,Set.copyOf(t.members().keySet())));var j=info(t);j.addProperty("nonce",x.nonce.toString());show(p,t,"confirm",j);return true;
    }
    public static boolean remove(ServerPlayer p,Town t,UUID target){
        if(!t.canManageRoster(p)||target==null||!t.members().containsKey(target)){msg(p,"denied");return false;}
        State s=state(p);
        if(t.members().size()<=1){msg(p,"last");return false;}
        if(TownSaveData.get(p.serverLevel()).removeMember(t,target)==null){msg(p,"expired");return false;}
        s.invites.values().removeIf(x->x.town.equals(t.id())&&x.sender.equals(target));
        s.challenges.remove(target);msg(p,"removed");var q=p.getServer().getPlayerList().getPlayer(target);
        if(q!=null){ModNetworking.sendHandbookSync(q,false);show(q,t,"closed",info(t));}
        RaidHudSync.membersChanged(p.getServer());return true;
    }
    private static void handle(ServerPlayer p,Action a){
        var data=TownSaveData.get(p.serverLevel());var t=data.findTown(a.town);if(t==null){msg(p,"expired");return;}
        State s=state(p);UUID self=p.getUUID();
        if(a.op.equals("accept")||a.op.equals("reject")){
            var x=s.invites.get(id(a.arg));if(x==null||!x.recipient.equals(self)||!x.town.equals(t.id())){msg(p,"expired");return;}
            s.invites.remove(x.nonce);
            if(a.op.equals("reject")){msg(p,"declined");return;}
            if(!validSender(p,t,x.sender)||t.members().containsKey(self)){msg(p,"expired");return;}
            data.addMember(t,self,p.getGameProfile().getName());RaidHudSync.membersChanged(p.getServer());msg(p,"joined");ModNetworking.sendHandbookSync(p,false);return;
        }
        boolean formal=t.members().containsKey(self);
        if(!formal && (!t.debugManagement(p) || !Set.of("list","invite","remove").contains(a.op))){
            msg(p,"denied");return;
        }
        switch(a.op){
            case "invite" -> invite(p,t,id(a.arg));
            case "remove","leave" -> {
                UUID target=a.op.equals("leave")?self:id(a.arg);
                if(!remove(p,t,target))return;
                if(target.equals(self))return;
            }
            case "challenge" -> {challenge(p,t);return;}
            case "cancel" -> {var c=s.challenges.get(self);if(c!=null&&c.ticket.nonce.equals(id(a.arg)))s.challenges.remove(self);return;}
            case "confirm" -> {
                var c=s.challenges.remove(self);var x=c==null?null:c.ticket;int split=a.arg.indexOf('|');
                if(x==null||!c.members.equals(t.members().keySet())||split<0||!x.town.equals(t.id())||!x.nonce.equals(id(a.arg.substring(0,split)))||!t.name().equals(a.arg.substring(split+1))){msg(p,"expired");return;}
                if(TownMembership.disband(p.serverLevel(),t.id())){msg(p,"dissolved");for(UUID uid:c.members){var q=p.getServer().getPlayerList().getPlayer(uid);if(q!=null){show(q,t,"closed",info(t));ModNetworking.sendHandbookSync(q,false);}}RaidHudSync.membersChanged(p.getServer());}return;
            }
            case "list" -> {}
            default -> {return;}
        }
        var j=info(t);var rows=new com.google.gson.JsonArray();
        // Page on the server to keep responses bounded even on long-running public servers.
        int page=0;String query="";if(a.op.equals("list")){int cut=a.arg.indexOf('|');if(cut>=0){try{page=Integer.parseInt(a.arg.substring(0,cut));}catch(NumberFormatException ignored){}query=a.arg.substring(cut+1).toLowerCase(Locale.ROOT);}}
        record Row(UUID id,String name,boolean member,boolean online){}
        var list=new ArrayList<Row>();var players=p.getServer().getPlayerList();
        for(var e:t.members().entrySet()){var online=players.getPlayer(e.getKey());list.add(new Row(e.getKey(),online!=null?online.getGameProfile().getName():e.getValue(),true,online!=null));}
        for(var q:players.getPlayers())if(!self.equals(q.getUUID())&&!t.members().containsKey(q.getUUID()))list.add(new Row(q.getUUID(),q.getGameProfile().getName(),false,true));
        j.addProperty("formal",formal);
        String filter=query;list.removeIf(row->!row.name.toLowerCase(Locale.ROOT).contains(filter)&&!row.id.toString().equalsIgnoreCase(filter));
        list.sort(Comparator.comparing(Row::member).reversed().thenComparing(Row::name,String.CASE_INSENSITIVE_ORDER).thenComparing(Row::id));
        int pages=Math.max(1,(list.size()+3)/4);page=Math.clamp(page,0,pages-1);
        for(var row:list.subList(page*4,Math.min(page*4+4,list.size()))){var o=new com.google.gson.JsonObject();o.addProperty("id",row.id.toString());o.addProperty("name",row.name);o.addProperty("member",row.member);o.addProperty("online",row.online);rows.add(o);}
        j.add("rows",rows);j.addProperty("page",page);j.addProperty("pages",pages);j.addProperty("count",t.members().size());show(p,t,"list",j);
    }
}
