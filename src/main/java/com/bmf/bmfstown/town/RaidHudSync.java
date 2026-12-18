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
    private record Ending(UUID town, View view,long until) {}
    private record Entry(Town town,View view) {}
    private static final class Cache {
        final Map<ServerPlayer,Map<UUID,Sent>> viewers=new WeakHashMap<>();
        final Map<UUID,Ending> endings=new HashMap<>();
        long lastDay=Long.MIN_VALUE;
    }
    private static final Map<MinecraftServer,Cache> caches=new WeakHashMap<>();
    private static Cache cache(MinecraftServer s) {return caches.computeIfAbsent(s,k->new Cache());}
    static boolean mayView(Town town, UUID player) {
        // Open workshop access does not make an outsider a recipient of town-wide alerts.
        return player.equals(town.ownerId()) || town.members().containsKey(player);
    }
    static void ended(ServerLevel level,Town town,Ticket t,String result) {
        if(town==null) return;
        var state=switch(result){case "won" -> State.WON;case "failed"->State.FAILED;default->State.WITHDREW;};
        var v=new View(t.id,state,town.name(),foreign(level,t),0,0,0,false);
        cache(level.getServer()).endings.putIfAbsent(t.id,new Ending(town.id(),v,level.getGameTime()+120));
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
        return new View(t.id,state,town.name(),foreign(l,t),n,total,enemies,running);
    }
    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        var s=event.getServer(); var ow=s.overworld(); var c=cache(s); long now=ow.getGameTime(),day=ow.getDayTime();
        boolean jump=c.lastDay==Long.MIN_VALUE || day<c.lastDay || day-c.lastDay>1;
        c.lastDay=day;
        if(!jump && now%5!=0) return;
        c.endings.values().removeIf(e->now>=e.until);
        if(c.viewers.isEmpty() && c.endings.isEmpty() && HostileEncountersData.get(ow).tickets.isEmpty())return;
        var entries=new ArrayList<Entry>();
        if(ForeignWorld.hostilityEnabled()){
            for(var e:c.endings.values()) {
                var town=TownSaveData.get(ow).findTown(e.town); if(town!=null)entries.add(new Entry(town,e.view));
            }
            for(var t:HostileEncountersData.get(ow).tickets.values()){
                var town=TownSaveData.get(ow).findTown(t.route.town()); if(town==null||c.endings.containsKey(t.id))continue;
                for(var l:s.getAllLevels())if(l.dimension().location().toString().equals(town.dimension())){
                    var v=project(l,town,t);if(v!=null)entries.add(new Entry(town,v));break;
                }
            }
        }
        for(var p:s.getPlayerList().getPlayers()){
            var sent=c.viewers.get(p); var keep=new HashSet<UUID>();
            for(var e:entries)if(mayView(e.town,p.getUUID())){
                if(sent==null)sent=new HashMap<>();
                var v=e.view; var prev=sent.get(v.encounter()); keep.add(v.encounter());
                if(prev==null||now-prev.at>=80||!prev.view.withTime(prev.view.after(now-prev.at)).equals(v)){
                    if(RaidHudPackets.send(p,v)){sent.put(v.encounter(),new Sent(v,now));c.viewers.put(p,sent);}
                }
            }
            if(sent!=null){
                for(var id:List.copyOf(sent.keySet()))if(!keep.contains(id)){RaidHudPackets.send(p,RaidHudPackets.clear(id));sent.remove(id);}
                if(sent.isEmpty())c.viewers.remove(p);
            }
        }
    }
}
