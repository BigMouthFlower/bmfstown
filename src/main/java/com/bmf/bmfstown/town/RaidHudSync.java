package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.network.RaidHudPackets;
import com.bmf.bmfstown.network.RaidHudPackets.View;
import com.bmf.bmfstown.network.RaidHudPackets.State;
import com.bmf.bmfstown.town.HostileEncountersData.Ticket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameRules;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import java.util.*;

/** Scene read-model. No forced loads, save mutations, expiry of gameplay, or network authority. */
@EventBusSubscriber(modid=BmfTown.MOD_ID)
public final class RaidHudSync {
    private record Sent(View view, long at) {}
    private record Entry(Town town,View view) {}
    private static final class Cache {
        final Map<ServerPlayer,Map<UUID,Sent>> viewers=new WeakHashMap<>();
        long lastDay=Long.MIN_VALUE;
    }
    private static final Map<MinecraftServer,Cache> caches=new WeakHashMap<>();
    private static Cache cache(MinecraftServer s) {return caches.computeIfAbsent(s,k->new Cache());}
    /** Membership edits invalidate the subscription projection on the next server tick. */
    public static void membersChanged(MinecraftServer server) {
        var c=caches.get(server);
        if(c!=null)c.lastDay=Long.MIN_VALUE;
    }
    static boolean mayView(Town town, UUID player) {
        // Open workshop access does not make an outsider a recipient of town-wide alerts.
        return town.members().containsKey(player);
    }
    public static boolean mayReceive(Town town, ServerPlayer player) {
        if(mayView(town,player.getUUID())) return true;
        return player.isAlive() && !player.isSpectator() && !player.isFakePlayer()
                && player.serverLevel().dimension().location().toString().equals(town.dimension())
                && town.containsEntity(player.blockPosition());
    }
    static void ended(ServerLevel level,Town town,Ticket t,String result) {
        if(town==null) return;
        var data=HostileEncountersData.get(level);
        var outcome=new HostileEncountersData.Outcome(town.id(),town.name(),foreign(level,t),result,level.getGameTime()+160);
        if(data.outcomes.putIfAbsent(t.id,outcome)==null)data.setDirty();
    }
    private static String foreign(ServerLevel l,Ticket t) {
        var f=ForeignVisitsData.get(l).factions.get(t.route.faction()); return f==null?"":f.name();
    }
    private static View project(ServerLevel l,Town town,Ticket t) {
        State state; long n,total; boolean running;
        int enemies=0;
        if(t.phase==HostileEncountersData.Phase.WITHDRAW) return null;
        if(t.phase==HostileEncountersData.Phase.BATTLE) {
            boolean present=l.players().stream().anyMatch(p->p.isAlive()&&!p.isFakePlayer()&&!p.isSpectator()&&town.containsEntity(p.blockPosition()));
            running=present && HostileEncounters.engaged(l,town,t);
            state=running?State.BATTLE:(present?State.PAUSED_FIELD:State.PAUSED_EMPTY);
            enemies=(int)t.actors.values().stream().filter(a->a.role()!=HostileEncountersData.Role.ENVOY).count()+t.pendingSeats.cardinality();
            n=Math.max(0,t.remaining); total=RaidForces.battleTicks(t.initial);
        } else {
            n=HostileEncounters.termsRemaining(l,t); boolean demand=t.phase==HostileEncountersData.Phase.DEMAND;
            total=demand?72000:t.warningDuration;
            state=demand?State.DEMAND:State.WARNING;
            if(!demand && n==0) {
                boolean present=l.players().stream().anyMatch(p->p.isAlive()&&!p.isFakePlayer()&&!p.isSpectator()&&town.containsEntity(p.blockPosition()));
                state=!present?State.AWAIT_RETURN:t.waitingForExterior?State.EXTERIOR:State.ASSEMBLING;
            }
            running=n>0 && l.getServer().overworld().getGameRules().getBoolean(GameRules.RULE_DAYLIGHT);
        }
        RaidHudPackets.Envoy envoy=null;
        var goods=new ArrayList<RaidHudPackets.Cost>();
        if(state==State.DEMAND) {
            t.goods.forEach((id,count)->goods.add(new RaidHudPackets.Cost(id,count)));
            for(var e:t.actors.entrySet()) if(e.getValue().role()==HostileEncountersData.Role.ENVOY) {
                if(l.getEntity(e.getKey()) instanceof net.minecraft.world.entity.LivingEntity live && live.isAlive())
                    envoy=new RaidHudPackets.Envoy(e.getKey(),live.getName().getString(),town.dimension(),live.blockPosition());
                break;
            }
        }
        String detail=state==State.WARNING?t.warningReason:
                t.undeployed>0 && state==State.BATTLE?"reserve_turned_back":"";
        return new View(t.id,state,town.name(),foreign(l,t),n,total,enemies,running,detail,List.copyOf(goods),envoy);
    }
    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        sync(event.getServer(),event.getServer().getPlayerList().getPlayers());
    }
    static void sync(MinecraftServer s,List<ServerPlayer> receivers) {
        var ow=s.overworld(); var c=cache(s); long now=ow.getGameTime(),day=ow.getDayTime();
        boolean jump=c.lastDay==Long.MIN_VALUE || day<c.lastDay || day-c.lastDay>1;
        c.lastDay=day;
        if(!jump && now%5!=0) return;
        var data=HostileEncountersData.get(ow);
        if(data.outcomes.values().removeIf(e->now>=e.until()))data.setDirty();
        if(c.viewers.isEmpty() && data.outcomes.isEmpty() && HostileEncountersData.get(ow).tickets.isEmpty())return;
        var entries=new ArrayList<Entry>();
        if(ForeignWorld.hostilityEnabled()){
            data.outcomes.forEach((id,o)->{
                var town=TownSaveData.get(ow).findTown(o.town());
                if(town!=null){
                    var state=switch(o.result()){case "won"->State.WON;case "failed"->State.FAILED;case "paid"->State.PAID;default->State.WITHDREW;};
                    entries.add(new Entry(town,new View(id,state,o.townName(),o.faction(),0,0,0,false)));
                }
            });
            for(var t:HostileEncountersData.get(ow).tickets.values()){
                var town=TownSaveData.get(ow).findTown(t.route.town()); if(town==null||data.outcomes.containsKey(t.id))continue;
                for(var l:s.getAllLevels())if(l.dimension().location().toString().equals(town.dimension())){
                    var v=project(l,town,t);if(v!=null)entries.add(new Entry(town,v));break;
                }
            }
        }
        var states=com.bmf.bmfstown.notice.NoticeSources.raidStates(s);
        var seen=new HashSet<UUID>();
        for(var e:entries){
            var v=e.view; seen.add(v.encounter());
            var prev=states.get(v.encounter());
            if(prev==v.state())continue;
            states.put(v.encounter(),v.state());
            boolean important=switch(v.state()){
                case WARNING,DEMAND,BATTLE,WON,FAILED,PAID,WITHDREW->true;
                default->false;
            };
            if(!important)continue;
            // 首次观测到的既有战事不补发旧预警，避免读档重进刷出整批历史。
            if(prev==null && v.state()!=State.WARNING && v.state()!=State.DEMAND)continue;
            ServerLevel home=null;
            for(var l:s.getAllLevels())if(l.dimension().location().toString().equals(e.town.dimension())){home=l;break;}
            if(home==null)home=s.overworld();
            com.bmf.bmfstown.notice.NoticeSources.warStateChanged(home,e.town,v);
        }
        states.keySet().retainAll(seen);
        for(var p:receivers){
            var sent=c.viewers.get(p); var keep=new HashSet<UUID>();
            for(var e:entries)if(mayReceive(e.town,p)){
                if(sent==null)sent=new HashMap<>();
                var v=e.view; var prev=sent.get(v.encounter()); keep.add(v.encounter());
                if(prev==null||now-prev.at>=80||!prev.view.withTime(prev.view.after(now-prev.at)).equals(v)){
                    if(RaidHudPackets.send(p,v)){sent.put(v.encounter(),new Sent(v,now));c.viewers.put(p,sent);}
                }
            }
            if(sent!=null){
                for(var id:List.copyOf(sent.keySet()))if(!keep.contains(id) && RaidHudPackets.send(p,RaidHudPackets.clear(id)))sent.remove(id);
                if(sent.isEmpty())c.viewers.remove(p);
            }
        }
    }
}
