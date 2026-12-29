package com.bmf.bmfstown.town;

import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.*;
import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.social.DialogEngine;
import net.minecraft.core.*;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.*;

/** Town-shared samples. World access stays in the server tick. Only delivered daily notices are persisted. */
public final class TownBuildingHazards extends SavedData {
    private static final int PER_TOWN_DAY=2, SAMPLE_LIFE=2400;
    private record Subject(UUID place,int kind) {}
    static final class Day {
        long day;
        final Set<Subject> sent=new HashSet<>();
        Day(long day){this.day=day;}
        boolean available(long current,UUID place,int kind){
            return current>day || (current==day && sent.size()<PER_TOWN_DAY && !sent.contains(new Subject(place,kind)));
        }
        boolean record(long current,UUID place,int kind){
            if(!available(current,place,kind))return false;
            if(current>day){day=current;sent.clear();}
            return sent.add(new Subject(place,kind));
        }
    }
    private record Key(UUID town,UUID place,BlockPos floor){}
    private record Sample(long time,BlockPos roof,int mask,long groundEpoch,long skyEpoch){}
    private record Source(UUID town,UUID place,int kind){}
    private static class Cache {
        final LinkedHashMap<Key,Sample> samples=new LinkedHashMap<>();
        final Map<Source,Key> risks=new HashMap<>();
        final BuildingRiskRules.RodCache rods=new BuildingRiskRules.RodCache();
        final Map<Long,Long> groundEpochs=new HashMap<>();
        long epoch;
        final Map<UUID,Integer> cursors=new HashMap<>();
        void forget(Key key){
            risks.remove(new Source(key.town(),key.place(),1),key);
            risks.remove(new Source(key.town(),key.place(),2),key);
        }
    }
    private final Map<UUID,Day> notices=new HashMap<>();
    private final Cache cache=new Cache();
    private int turn;
    private static TownBuildingHazards data(ServerLevel level){
        return level.getDataStorage().computeIfAbsent(new Factory<>(TownBuildingHazards::new,TownBuildingHazards::load),"bmfstown_building_hazards");
    }
    private static TownBuildingHazards load(CompoundTag root,HolderLookup.Provider registries){
        var d=new TownBuildingHazards();
        for(var each:root.getList("Towns",Tag.TAG_COMPOUND)){
            var t=(CompoundTag)each;if(!t.hasUUID("Town"))continue;
            Day day=new Day(t.getLong("Day"));
            for(var it:t.getList("Sent",Tag.TAG_COMPOUND)){
                var s=(CompoundTag)it;int k=s.getInt("Kind");
                if((k==1||k==2)&&s.hasUUID("Place"))day.record(day.day,s.getUUID("Place"),k);
            }
            d.notices.put(t.getUUID("Town"),day);
        }
        return d;
    }
    @Override public CompoundTag save(CompoundTag root,HolderLookup.Provider registries){
        ListTag list=new ListTag();
        notices.forEach((id,day)->{CompoundTag t=new CompoundTag();t.putUUID("Town",id);t.putLong("Day",day.day);
            ListTag entries=new ListTag();for(var item:day.sent){var s=new CompoundTag();s.putUUID("Place",item.place());s.putInt("Kind",item.kind());entries.add(s);}
            t.put("Sent",entries);list.add(t);});root.put("Towns",list);return root;
    }
    /** Flags: 1 possible natural ground monster; 2 uncovered strike surface; 4/8 evaluated, zero unknown. */
    public static int mask(ServerLevel level,UUID town,UUID place,BlockPos floor){
        var c=data(level).cache;
        var s=c.samples.get(new Key(town,place,floor));
        if(s==null || level.getGameTime()<s.time() || level.getGameTime()-s.time()>SAMPLE_LIFE)return 0;
        long ground=c.groundEpochs.getOrDefault(new ChunkPos(floor).toLong(),0L);
        return (s.groundEpoch()==ground?(s.mask()&5):0) | (s.skyEpoch()==c.epoch?(s.mask()&10):0);
    }
    static void unloaded(ServerLevel level,ChunkPos chunk) {
        var c=data(level).cache;
        c.samples.entrySet().removeIf(e->{if(new ChunkPos(e.getKey().floor()).equals(chunk)){c.forget(e.getKey());return true;}return false;});
        c.rods.invalidate(chunk);c.groundEpochs.remove(chunk.toLong());c.epoch++;
    }
    static void changed(ServerLevel level,BlockPos pos,boolean rod){
        var c=data(level).cache;
        if(c.samples.isEmpty() && c.rods.entries.isEmpty())return;
        long epoch=++c.epoch;var ch=new ChunkPos(pos);
        if(rod)c.rods.invalidate(ch);
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)if(level.getChunkSource().getChunkNow(ch.x+dx,ch.z+dz)!=null)
            c.groundEpochs.put(ChunkPos.asLong(ch.x+dx,ch.z+dz),epoch);
    }
    static void tick(MinecraftServer server){
        long now=server.overworld().getGameTime();
        if((now&1)!=0)return;
        var towns=TownSaveData.get(server.overworld()).allTowns();
        if(towns.isEmpty())return;
        var levels=new ArrayList<ServerLevel>();
        server.getAllLevels().forEach(levels::add);
        // Rotate dimensions separately from the surface walk: at most one cold POI-column read per two ticks.
        for(int i=0;i<levels.size();i++){
            var level=levels.get(Math.floorMod((now>>1)+i,levels.size()));
            if(data(level).cache.rods.advance(level))break;
        }
        var control=data(server.overworld());
        Town t=towns.get(Math.floorMod(control.turn++,towns.size()));
        for(ServerLevel level:server.getAllLevels())if(BuildingPerception.dimension(level).equals(t.dimension())){
            var d=data(level);var c=d.cache;
            while(!c.samples.isEmpty() && now-c.samples.firstEntry().getValue().time()>SAMPLE_LIFE){
                c.forget(c.samples.pollFirstEntry().getKey());
            }

            var perception=BuildingPerception.get(level);
            var cells=perception.surfaceCells(t.id());
            var construction=perception.constructionCells(t.id());
            int count=cells.size()+construction.size();if(count==0) return;
            int cursor=Math.floorMod(c.cursors.getOrDefault(t.id(),0),count);
            c.cursors.put(t.id(),cursor+1);
            var cell=cursor<cells.size()?cells.get(cursor):construction.get(cursor-cells.size());
            if(!BuildingRiskRules.loaded(level,cell.floor()) || !BuildingRiskRules.loaded(level,cell.roof()))return;
            Key key=new Key(t.id(),cell.place(),cell.floor());
            var old=c.samples.get(key);
            long ge=c.groundEpochs.getOrDefault(new ChunkPos(cell.floor()).toLong(),0L);
            if(old!=null && now>=old.time() && now-old.time()<40 && old.roof().equals(cell.roof())
                    && old.groundEpoch()==ge && old.skyEpoch()==c.epoch && (old.mask()&8)!=0)return;
            int result=BuildingRiskRules.spawn(level,cell.floor())|BuildingRiskRules.lightning(level,cell.roof(),c.rods,false);
            c.samples.remove(key);c.samples.put(key,new Sample(now,cell.roof(),result,ge,c.epoch));
            for(int k:new int[]{1,2}){
                Source source=new Source(t.id(),cell.place(),k);
                if((result&k)!=0)c.risks.put(source,key);else c.risks.remove(source,key);
            }
            break;
        }
    }
    public static void declare(EventSpecs.Registry registry){
        var bucket=new EventSpec.DailyBucket(1,Set.of(EventType.BUILDING_SPAWN_RISK,EventType.BUILDING_LIGHTNING_RISK));
        registry.register(new EventSpec(EventType.BUILDING_SPAWN_RISK).daily(bucket)
                .ordinaryWhenWritten("dialog.bmfstown.building_hazard.spawn")
                .presentation(r->signal(r,true)));
        registry.register(new EventSpec(EventType.BUILDING_LIGHTNING_RISK).daily(bucket)
                .ordinaryWhenWritten("dialog.bmfstown.building_hazard.lightning")
                .presentation(r->signal(r,false)));
    }

    private static void signal(Resident r,boolean spawn){
        if(r.level() instanceof ServerLevel l)l.sendParticles(spawn?ParticleTypes.SMOKE:ParticleTypes.ELECTRIC_SPARK,
                r.getX(),r.getEyeY()+.25,r.getZ(),3,.1,.04,.1,.01);
    }
    /** Only an actual on-site observer may react. A fresh ground/roof/rod check precedes settlement. */
    @Occurrence("life.building.hazard")
    static void observed(ServerLevel level,Resident r,BuildingPerception.Observation obs){
        UUID town=r.getIdentity().townId();if(town==null || r.isLifeGestureUnsafe() || !DialogEngine.isMouthFree(r,level.getGameTime()))return;
        var d=data(level);var c=d.cache;
        long today=Math.floorDiv(level.getDayTime(),24000L);
        var ledger=d.notices.get(town);
        for(int kind:new int[]{1,2}){
            Key k=c.risks.get(new Source(town,obs.place(),kind));
            if(k==null || ledger!=null && !ledger.available(today,k.place(),kind) || (mask(level,town,k.place(),k.floor())&kind)==0) continue;
            Sample s=c.samples.get(k);
            var bp=BuildingPerception.get(level);
            var exact=new BuildingPerception.SurfaceCell(k.place(),k.floor(),s.roof());
            if(!bp.surfaceCells(town).contains(exact) && !bp.constructionCells(town).contains(exact))continue;
            BlockPos feature=kind==1?k.floor():s.roof();
            if(!BuildingRiskRules.loaded(level,feature)||!BuildingPerception.canSee(level,r.getEyePosition(),feature))continue;
            int fresh=kind==1?BuildingRiskRules.spawn(level,feature):BuildingRiskRules.lightning(level,feature,c.rods,true);
            if((fresh&kind)==0){c.risks.remove(new Source(town,obs.place(),kind),k);continue;}
            // Natural stroll selection already samples residents. Not every eligible observation becomes a warning.
            long sample=r.getUUID().getLeastSignificantBits() ^ Long.rotateLeft(obs.place().getMostSignificantBits(),21)
                    ^ Long.rotateLeft(town.getLeastSignificantBits(),11) ^ today ^ kind;
            if(Math.floorMod(net.minecraft.util.Mth.murmurHash3Mixer((int)(sample^(sample>>>32))),3)!=0)continue;
            if(!Events.happen(r,level,kind==1?EventType.BUILDING_SPAWN_RISK:EventType.BUILDING_LIGHTNING_RISK))continue;
            d.notices.computeIfAbsent(town,x->new Day(today)).record(today,k.place(),kind);d.setDirty();return;
        }
    }
}