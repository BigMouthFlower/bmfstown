package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.network.LocatorPackets.*;
import com.bmf.bmfstown.network.LocatorPackets;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import java.util.*;

/** Loaded actors only. Visit tickets own guest identity, vanilla tracking owns wild encounters. */
@EventBusSubscriber(modid=BmfTown.MOD_ID)
public final class LocatorDirectory {
    private LocatorDirectory(){}
    private static final Map<ServerPlayer,Set<UUID>> wild=new WeakHashMap<>();
    @SubscribeEvent public static void started(PlayerEvent.StartTracking e){
        if(e.getEntity() instanceof ServerPlayer p && e.getTarget() instanceof Resident r && r.getIdentity().isWanderer())
            wild.computeIfAbsent(p,k->new HashSet<>()).add(r.getUUID());
    }
    @SubscribeEvent public static void stopped(PlayerEvent.StopTracking e){
        if(e.getEntity() instanceof ServerPlayer p){var set=wild.get(p);if(set!=null)set.remove(e.getTarget().getUUID());}
    }
    private static void put(Map<UUID,Entry> out,ServerPlayer p,ServerLevel l,Entity e,Role kind,String origin){
        if(e==null||!e.isAlive()||e.isRemoved()||e.isInvisibleTo(p))return;
        out.put(e.getUUID(),new Entry(e.getUUID(),e.getId(),e.getName().getString(),origin,kind,l.dimension().location().toString(),e.blockPosition()));
    }
    public static Page page(ServerPlayer p,Request query){
        var own=p.serverLevel(); var towns=TownSaveData.get(own);
        var out=new LinkedHashMap<UUID,Entry>();var visits=ForeignVisitsData.get(own);
        for(var l:own.getServer().getAllLevels()){
            String dim=l.dimension().location().toString();
            if(ForeignWorld.hostilityEnabled())for(var t:HostileEncountersData.get(l).tickets.values()){
                Town town=towns.findTown(t.route.town());
                if(t.phase!=HostileEncountersData.Phase.DEMAND||town==null||!town.dimension().equals(dim)||!RaidHudSync.mayReceive(town,p))continue;
                var origin=visits.factions.get(t.route.faction());
                t.actors.forEach((id,a)->{if(a.role()==HostileEncountersData.Role.ENVOY)put(out,p,l,l.getEntity(id),Role.ENVOY,origin==null?"":origin.name());});
            }
            for(var v:visits.visits.values()){
                var town=towns.findTown(v.route().townId());
                if(town==null||!town.dimension().equals(dim)||!RaidHudSync.mayReceive(town,p))continue;
                var origin=visits.factions.get(v.route().factionId());
                for(UUID id:v.remaining().keySet())if(l.getEntity(id) instanceof Resident guest && ForeignVisits.host(guest)!=null)
                    put(out,p,l,guest,origin==null?Role.WANDERER:Role.VISITOR,origin==null?"":origin.name());
            }
        }
        for(UUID id:wild.getOrDefault(p,Set.of()))if(own.getEntity(id) instanceof Resident r && r.getIdentity().isWanderer()){
            var town=towns.findContaining(own.dimension().location().toString(),r.blockPosition(),r.blockPosition());
            if(town==null||RaidHudSync.mayReceive(town,p))put(out,p,own,r,Role.WANDERER,"");
        }
        if(query.page()<0)return new Page(-1,0,List.of(),Optional.ofNullable(out.get(query.selected())),query.selected());
        var list=new ArrayList<>(out.values());list.sort(Comparator.comparing(Entry::role).thenComparing(Entry::name).thenComparing(Entry::id));
        int pages=Math.max(1,(list.size()+LocatorPackets.PAGE-1)/LocatorPackets.PAGE),index=Math.clamp(query.page(),0,pages-1);
        return new Page(index,pages,List.copyOf(list.subList(index*LocatorPackets.PAGE,Math.min(list.size(),(index+1)*LocatorPackets.PAGE))),Optional.ofNullable(out.get(query.selected())),query.selected());
    }
}
