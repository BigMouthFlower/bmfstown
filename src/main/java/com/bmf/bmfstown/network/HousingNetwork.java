package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.town.TownHousing;
import io.netty.buffer.ByteBuf;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import java.util.*;

/** Only a validated clerk/desk handle can open the housing register. Each edit is bound
 * to the exact ordered snapshot the player saw; the server never trusts client counts. */
public final class HousingNetwork {
    private HousingNetwork() {}
    public record Request(int handle, UUID token, String action, CompoundTag data) implements CustomPacketPayload {
        static final Type<Request> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID,"housing_request"));
        static final StreamCodec<ByteBuf,Request> CODEC=StreamCodec.composite(ByteBufCodecs.VAR_INT,Request::handle,
                net.minecraft.core.UUIDUtil.STREAM_CODEC,Request::token,ByteBufCodecs.stringUtf8(10),Request::action,
                ByteBufCodecs.COMPOUND_TAG,Request::data,Request::new);
        @Override public Type<Request> type(){return TYPE;}
    }
    public record Page(int handle, UUID token, CompoundTag data) implements CustomPacketPayload {
        static final Type<Page> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID,"housing_page"));
        static final StreamCodec<ByteBuf,Page> CODEC=StreamCodec.composite(ByteBufCodecs.VAR_INT,Page::handle,
                net.minecraft.core.UUIDUtil.STREAM_CODEC,Page::token,ByteBufCodecs.COMPOUND_TAG,Page::data,Page::new);
        @Override public Type<Page> type(){return TYPE;}
    }
    static void register(PayloadRegistrar r){
        r.playToServer(Request.TYPE,Request.CODEC,(p,c)->c.enqueueWork(()->{if(c.player() instanceof ServerPlayer sp) process(sp,p);}));
        r.playToClient(Page.TYPE,Page.CODEC,(p,c)->c.enqueueWork(()->com.bmf.bmfstown.client.HousingDeskScreen.receive(p)));
    }
    private record Session(int handle,UUID token,UUID town,long revision,List<UUID> order){}
    private static final Map<ServerPlayer,Session> sessions=new WeakHashMap<>();
    private static void closed(ServerPlayer player,int handle,UUID token){
        if(player.connection!=null){
            var reason=new CompoundTag();reason.putBoolean("Closed",true);
            player.connection.send(new Page(handle,token,reason));
        }
    }
    private static boolean authorized(ServerPlayer player, Session session){
        if(player==null || player.isRemoved() || player.containerMenu!=player.inventoryMenu
                || !player.containerMenu.getCarried().isEmpty())return false;
        var access=BookkeepingDesk.resolve(player,session.handle);
        return access!=null && session.town.equals(access.town().id());
    }
    static void expireInvalid(net.minecraft.server.level.ServerLevel level){
        if(sessions.isEmpty())return;
        sessions.entrySet().removeIf(entry->{
            var player=entry.getKey();var session=entry.getValue();
            if(player==null)return true;
            if(player.serverLevel()!=level || authorized(player,session))return false;
            closed(player,session.handle,session.token);return true;
        });
    }
    static String process(ServerPlayer player,Request req){
        Session old=sessions.get(player);
        boolean same=old!=null && old.handle==req.handle && old.token.equals(req.token);
        if(req.action.equals("close")){
            if(same)sessions.remove(player);
            return same?"ok":"denied";
        }
        var access=req.handle>=0?null:BookkeepingDesk.resolve(player,req.handle);
        if(access==null || player.containerMenu!=player.inventoryMenu || !player.containerMenu.getCarried().isEmpty()
                || (!req.action.equals("open") && (!same || !old.town.equals(access.town().id())))){
            if(same)sessions.remove(player);
            closed(player,req.handle,req.token);
            return "denied";
        }
        var level=player.serverLevel();var town=access.town();
        String code="";int changed=0,available=0;
        if(!req.action.equals("read") && !req.action.equals("open")){
            if(!Set.of("assign","release","swap").contains(req.action))return "invalid";
            var n=req.data; BitSet bits=BitSet.valueOf(n.getLongArray("Selection"));
            if(!n.contains("Revision",net.minecraft.nbt.Tag.TAG_LONG) || n.getLong("Revision")!=old.revision){
                code="stale";
            }else if(bits.isEmpty() || bits.length()>old.order.size()){
                code="invalid";
            }else{
                var ids=bits.stream().mapToObj(old.order::get).toList();
                UUID target=n.hasUUID("Target")?n.getUUID("Target"):null;
                UUID swap=n.hasUUID("Swap")?n.getUUID("Swap"):null;
                if ((req.action.equals("assign") && (target==null || swap!=null))
                        || (req.action.equals("release") && (target!=null || swap!=null))
                        || (req.action.equals("swap") && (ids.size()!=1 || target==null || swap==null || ids.get(0).equals(swap)))) {
                    code="invalid";
                }else{
                    var result=TownHousing.change(level,town,player.getUUID(),old.revision,ids,target,swap);
                    code=result.code();changed=result.changed();available=result.available();
                }
            }
        }
        var view=TownHousing.view(level,town);
        publish(player,req.handle,req.token,town,view,code,changed,available);
        if(changed>0) notifyReaders(level,town,view,player);
        return code.isEmpty()?"ok":code;
    }
    /** A change made on the individual resident's page must reach other open registers too.
     * With no authorized subscribers this never computes the town's full housing view. */
    public static void personalChanged(net.minecraft.server.level.ServerLevel level,com.bmf.bmfstown.town.Town town){
        notifyReaders(level,town,null,null);
    }
    private static void notifyReaders(net.minecraft.server.level.ServerLevel level,com.bmf.bmfstown.town.Town town,
                                      TownHousing.View view,ServerPlayer alreadySent){
        for(var entry:new ArrayList<>(sessions.entrySet())){
            var other=entry.getKey();var session=entry.getValue();
            if(other==alreadySent || other==null || other.serverLevel()!=level || !session.town.equals(town.id()))continue;
            if(!authorized(other,session)){
                sessions.remove(other);closed(other,session.handle,session.token);continue;
            }
            if(view==null)view=TownHousing.view(level,town);
            publish(other,session.handle,session.token,town,view,"updated",0,0);
        }
    }
    private static void publish(ServerPlayer player,int handle,UUID token,com.bmf.bmfstown.town.Town town,TownHousing.View v,String code,int changed,int available){
        sessions.put(player,new Session(handle,token,town.id(),v.revision(),v.residents().stream().map(TownHousing.Person::id).toList()));
        if(player.connection==null)return;
        var areas=new HashMap<UUID,com.bmf.bmfstown.town.TownZone>();
        for(var z:town.zones(com.bmf.bmfstown.town.TownWandMode.HOUSING))areas.put(z.id(),z);
        var blocks=new HashMap<UUID,String>();for(var b:town.townBlocks())blocks.put(b.id(),b.name());
        // Pagination only limits bytes per packet, not how many residents can live in town.
        int count=Math.max(v.residents().size(),v.homes().size()),batch=32;
        for(int start=0;start<Math.max(1,count);start+=batch){
            var n=new CompoundTag();n.putString("Dimension",town.dimension());n.putLong("Revision",v.revision());n.putBoolean("First",start==0);n.putBoolean("Last",start+batch>=count);
            n.putString("Code",code);n.putInt("Changed",changed);n.putInt("Available",available);
            ListTag people=new ListTag(),homes=new ListTag();
            for(int i=start;i<Math.min(start+batch,v.residents().size());i++){
                var p=v.residents().get(i);var row=new CompoundTag();row.putUUID("Id",p.id());row.putString("Name",p.name());
                row.putString("Profession",p.profession());row.putString("Skin",p.skin());if(p.home()!=null)row.putUUID("Home",p.home());
                row.putBoolean("Known",p.known());row.putLong("Arrival",p.arrivalDay());people.add(row);
            }
            for(int i=start;i<Math.min(start+batch,v.homes().size());i++){
                var h=v.homes().get(i);var row=new CompoundTag();row.putUUID("Id",h.id());row.putString("Name",h.name());
                row.putInt("Beds",h.beds());row.putInt("Occupants",h.occupants());row.putBoolean("Verified",h.verified());
                row.putBoolean("Loaded",h.loaded());
                var z=areas.get(h.id());if(z!=null){
                    row.putLong("Min",z.min().asLong());row.putLong("Max",z.max().asLong());
                    row.putString("Block",z.parentBlock()==null?"":blocks.getOrDefault(z.parentBlock(),"?"));}
                homes.add(row);
            }
            n.put("People",people);n.put("Homes",homes);player.connection.send(new Page(handle,token,n));
        }
    }
}