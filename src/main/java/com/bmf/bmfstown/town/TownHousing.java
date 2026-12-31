package com.bmf.bmfstown.town;

import com.bmf.bmfstown.entity.Resident;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import java.util.*;

/** Server-side household operations. The roster outlives entities; a missing observation is
 * distinct from known empty. The assigned house, not a particular bed, is authoritative. */
public final class TownHousing {
    private TownHousing() {}
    public record View(long revision,List<Person> residents,List<Home> homes) {}
    public record Person(UUID id,String name,String profession,String skin,UUID home,boolean known,long arrivalDay) {}
    public record Home(UUID id,String name,int beds,int occupants,boolean verified,boolean loaded) {}
    public record Result(String code,int changed,int available) {}
    private static final class Views {long next; final Map<UUID,View> byTown=new HashMap<>();}
    private static final Map<ServerLevel,Views> VIEWS = new WeakHashMap<>();

    static final class BedFacts {
        final UUID town; final BlockPos min,max;
        final Map<Long,long[]> heads=new HashMap<>();
        BedFacts(UUID town,BlockPos min,BlockPos max){this.town=town;this.min=min;this.max=max;}
        CompoundTag save(UUID zone) {
            var n=new CompoundTag();n.putUUID("Town",town);n.putUUID("Zone",zone);
            n.putLong("Min",min.asLong());n.putLong("Max",max.asLong());
            var parts=new ListTag();
            heads.forEach((c,b)->{var row=new CompoundTag();row.putLong("Chunk",c);row.putLongArray("Heads",b);parts.add(row);});
            n.put("Parts",parts);return n;
        }
        static BedFacts load(CompoundTag n) {
            var f=new BedFacts(n.getUUID("Town"),BlockPos.of(n.getLong("Min")),BlockPos.of(n.getLong("Max")));
            for(var t:n.getList("Parts",Tag.TAG_COMPOUND)) {var row=(CompoundTag)t;f.heads.put(row.getLong("Chunk"),row.getLongArray("Heads"));}
            return f;
        }
    }
    /** The same physical head registered twice must not sell two vacancies. Existing zone
     * ordering supplies a stable owner; new overlapping zones cannot take an existing bed. */
    static boolean ownsBed(List<TownZone> zones,TownZone zone,BlockPos pos) {
        for(var other:zones) {
            if(other.id().equals(zone.id()))return true;
            if(other.contains(pos))return false;
        }
        return true;
    }
    static Town owningTown(ServerLevel level,TownZone zone) {
        var data=TownSaveData.get(level);var dim=level.dimension().location().toString();
        var hit=data.findContaining(dim,zone.min(),zone.max());
        if(hit!=null && hit.zones(TownWandMode.HOUSING).stream().anyMatch(z->z.id().equals(zone.id())))return hit;
        return data.allTowns().stream().filter(t->t.dimension().equals(dim) && t.zones(TownWandMode.HOUSING)
                .stream().anyMatch(z->z.id().equals(zone.id()))).findFirst().orElse(null);
    }
    static List<TownZone> zonesContaining(ServerLevel level,TownZone zone) {
        var town=owningTown(level,zone);
        return town==null?List.of(zone):town.zones(TownWandMode.HOUSING);
    }
    private static Home home(ServerLevel level,Town town,List<TownZone> zones,TownZone z,int occupants) {
        var d=TownResidentDirectory.get(level);
        var f=d.bedFacts.get(z.id());
        if(f==null||!f.min.equals(z.min())||!f.max.equals(z.max())||!town.id().equals(f.town)){
            f=new BedFacts(town.id(),z.min(),z.max());d.bedFacts.put(z.id(),f);d.setDirty();
        }
        int total=0;boolean verified=true,loaded=true;
        for(int x=z.min().getX()>>4;x<=z.max().getX()>>4;x++)for(int k=z.min().getZ()>>4;k<=z.max().getZ()>>4;k++){
            long key=ChunkPos.asLong(x,k);
            var chunk=level.getChunkSource().getChunkNow(x,k);
            if(chunk!=null) {
                long[] fresh=HousingZones.inChunk(level,z,chunk).stream().mapToLong(BlockPos::asLong).toArray();
                if(!Arrays.equals(f.heads.get(key),fresh)){f.heads.put(key,fresh);d.setDirty();}
            } else loaded=false;
            long[] part=f.heads.get(key);
            if(part==null){verified=false;continue;}
            for(long b:part)if(ownsBed(zones,z,BlockPos.of(b)))total++;
        }
        return new Home(z.id(),z.name(),verified?total:-1,occupants,verified,loaded);
    }
    /** Persist the final observed bed layout, including edits made since the last menu open.
     * Only previously observed sections are eligible; no neighboring chunks are requested. */
    static void onChunkLeaving(ServerLevel level,net.minecraft.world.level.chunk.LevelChunk chunk) {
        if (!level.getServer().isSameThread()) return;
        var directory=TownResidentDirectory.get(level);var cp=chunk.getPos();long key=cp.toLong();
        for(var entry:directory.bedFacts.entrySet()){
            var f=entry.getValue();
            if(!f.heads.containsKey(key))continue;
            var town=TownSaveData.get(level).findTown(f.town);
            if(town==null||!town.dimension().equals(level.dimension().location().toString()))continue;
            var zone=town.zones(TownWandMode.HOUSING).stream().filter(z->z.id().equals(entry.getKey())).findFirst().orElse(null);
            if(zone==null||!f.min.equals(zone.min())||!f.max.equals(zone.max()))continue;
            var heads=HousingZones.inChunk(level,zone,chunk).stream().mapToLong(BlockPos::asLong).toArray();
            if(!Arrays.equals(heads,f.heads.get(key))){f.heads.put(key,heads);directory.setDirty();}
        }
    }
    public static View view(ServerLevel level,Town town) {
        var d=TownResidentDirectory.get(level);var people=new ArrayList<Person>();
        var zones=town.zones(TownWandMode.HOUSING);
        var ids=new HashSet<UUID>();for(var z:zones)ids.add(z.id());
        if(d.bedFacts.entrySet().removeIf(e->e.getValue().town.equals(town.id())&&!ids.contains(e.getKey())))d.setDirty();
        var counts=new HashMap<UUID,Integer>();
        for(var m:d.residents(town.id())){
            if(level.getEntity(m.id()) instanceof Resident r && r.isAlive() && town.id().equals(r.getIdentity().townId()))
                d.observeHousing(r,town);
            var h=d.housing(m.id());
            if(h!=null && h.zone()!=null && !ids.contains(h.zone())){
                h=new TownResidentDirectory.Housing(null,0,h.skin(),h.arrival());d.putHousing(m.id(),h);
            }
            var latest=d.resident(town.id(),m.id());
            people.add(new Person(m.id(),latest.name(),m.profession().getSerializedName(),h==null||h.skin().isBlank()?d.priorSkin(m.id()):h.skin(),
                    h==null?null:h.zone(),h!=null,h==null?Long.MIN_VALUE:h.arrival()));
            if(h!=null && h.zone()!=null)counts.merge(h.zone(),1,Integer::sum);
        }
        var homes=new ArrayList<Home>();
        for(var z:zones)homes.add(home(level,town,zones,z,counts.getOrDefault(z.id(),0)));
        var state=VIEWS.computeIfAbsent(level,k->new Views());var old=state.byTown.get(town.id());
        if(old!=null && old.residents.equals(people)&&old.homes.equals(homes))return old;
        var fresh=new View(++state.next,List.copyOf(people),List.copyOf(homes));state.byTown.put(town.id(),fresh);return fresh;
    }
    static void forgetView(ServerLevel level,UUID town) {
        var state=VIEWS.get(level);if(state!=null)state.byTown.remove(town);
    }
    static int reportedBeds(ServerLevel level,Town town,TownZone z) {
        if(!level.dimension().location().toString().equals(town.dimension())){
            for(var actual:level.getServer().getAllLevels())
                if(actual.dimension().location().toString().equals(town.dimension()))return reportedBeds(actual,town,z);
            return -1; // unavailable dimension: do not contaminate its cache with another world's geometry
        }
        return home(level,town,town.zones(TownWandMode.HOUSING),z,0).beds();
    }
    private static Result fail(String code){return new Result(code,0,0);}
    public static Result change(ServerLevel level,Town town,UUID actor,long revision,List<UUID> people,UUID target,UUID swap){
        if(actor==null || !town.canManage(level,actor) || TownSaveData.get(level).findTown(town.id())!=town
                || !town.dimension().equals(level.dimension().location().toString()))return fail("denied");
        var v=view(level,town); if(revision!=v.revision)return fail("stale");
        return apply(level,town,v,people,target,swap);
    }
    private static Result apply(ServerLevel level,Town town,View v,List<UUID> people,UUID target,UUID swap){
        if(people==null||people.isEmpty()||new HashSet<>(people).size()!=people.size())return fail("invalid");
        var d=TownResidentDirectory.get(level);var zones=new HashMap<UUID,Home>();
        for(var z:v.homes)zones.put(z.id,z);
        if(target!=null&&!zones.containsKey(target))return fail("invalid");
        Map<UUID,UUID> pending=new LinkedHashMap<>(); // null = release
        for(var id:people) {
            if(id==null||d.resident(town.id(),id)==null)return fail("invalid");
            if(d.housing(id)==null)return fail("unknown");
            if(!Objects.equals(d.housing(id).zone(),target))pending.put(id,target);
        }
        if(swap!=null){
            if(people.size()!=1||swap.equals(people.get(0))||target==null||d.resident(town.id(),swap)==null)return fail("invalid");
            var other=d.housing(swap);var from=d.housing(people.get(0)).zone();
            if(other==null||!target.equals(other.zone())||from==null||from.equals(target))return fail("invalid");
            pending.put(swap,from);
        }
        var delta=new HashMap<UUID,Integer>();
        for(var e:pending.entrySet()){
            UUID old=d.housing(e.getKey()).zone();
            if(old!=null)delta.merge(old,-1,Integer::sum);
            if(e.getValue()!=null)delta.merge(e.getValue(),1,Integer::sum);
        }
        for(var e:delta.entrySet())if(e.getValue()>0){
            var h=zones.get(e.getKey());if(h==null)return fail("invalid");
            if(!h.verified)return fail("unknown");
            int free=Math.max(0,h.beds-h.occupants);
            // Every unreconciled legacy member may already live here. Do not commit those
            // places, but an unrelated missing record must not lock the entire town.
            int unknown=(int)v.residents.stream().filter(p->!p.known).count();
            int certain=Math.max(0,free-unknown);
            if(e.getValue()>free)return new Result("full",0,certain);
            if(e.getValue()>certain)return new Result("unknown",0,certain);
        }
        if(swap!=null && pending.values().stream().anyMatch(id->zones.get(id)==null || !zones.get(id).verified
                || zones.get(id).beds<zones.get(id).occupants))return fail("unknown");
        long time=System.currentTimeMillis();
        for(var e:pending.entrySet()){
            var old=d.housing(e.getKey()); long at=e.getValue()==null?0:time;
            d.putHousing(e.getKey(),new TownResidentDirectory.Housing(e.getValue(),at,old.skin(),old.arrival()));
            if(level.getEntity(e.getKey()) instanceof Resident r && town.id().equals(r.getIdentity().townId())){
                r.getIdentity().setHousing(e.getValue(),at);r.syncClient();
            }
        }
        if(!pending.isEmpty())forgetView(level,town.id());
        return new Result("ok",pending.size(),0);
    }
}
