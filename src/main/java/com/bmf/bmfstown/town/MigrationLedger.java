package com.bmf.bmfstown.town;

import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.entity.Resident;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import java.util.*;

/** A ticket is custody of an admitted, physical traveller. Missing chunks never imply death or arrival. */
final class MigrationLedger {
    enum Source { RESIDENT, RESIDENT_SUPPLY_PRESSURE, NOTABLE, EXILE, PENDING_REGION, NO_REGION, NO_CONTACT, NO_SOURCE }
    static final String LEASE = "bmfstown:migrant_lease";
    record Ticket(UUID person, UUID target, UUID from, UUID origin, String sourceName, Source kind, long day,
                  boolean rememberedCommon, UUID lease) {
        Ticket(UUID person, UUID target, UUID from, UUID origin, String sourceName, Source kind, long day) {
            this(person,target,from,origin,sourceName,kind,day,kind == Source.RESIDENT || kind == Source.RESIDENT_SUPPLY_PRESSURE,null);
        }
        Ticket(UUID person, UUID target, UUID from, UUID origin, String sourceName, Source kind, long day, boolean common) {
            this(person,target,from,origin,sourceName,kind,day,common,UUID.randomUUID());
        }
        void stamp(Resident r) { if(lease!=null) r.getPersistentData().putUUID(LEASE,lease); }
        boolean matches(Resident r) {
            var tag=r.getPersistentData();
            return person.equals(r.getUUID()) && (lease==null ? !tag.hasUUID(LEASE) : tag.hasUUID(LEASE) && lease.equals(tag.getUUID(LEASE)));
        }
        boolean debited() { return kind == Source.RESIDENT || kind == Source.RESIDENT_SUPPLY_PRESSURE || kind == Source.NOTABLE; }
        boolean notable() { return kind == Source.NOTABLE || kind == Source.EXILE; }
        Ticket to(UUID town) { return new Ticket(person,town,from,origin,sourceName,kind,day,rememberedCommon,lease); }
    }
    final Map<UUID,Ticket> active = new LinkedHashMap<>();
    final EnumMap<Source,Long> dispatched = new EnumMap<>(Source.class);
    // "returned" is the legacy total of live exits, not necessarily returns to the former town.
    long joined, died, returned, restoredHome, backToExile, departedUnknown, openingGuests;
    long openingWithSource, openingJoined, openingDied, openingReturned;
    // A wanderer before town founding may have a real source but no player town destination.
    // Only a newly observed source debit/archived exile can create this receipt.
    void beginOpening(Ticket t){
        if(t.target()!=null || t.from()==null || t.lease()==null)throw new IllegalArgumentException("not a sourced opening wanderer");
        if(active.putIfAbsent(t.person(),t)!=null)throw new IllegalStateException("duplicate wanderer "+t.person());
        openingWithSource++;
    }
    static Ticket manualTicket(ServerLevel level,Resident r){
        if(Migrants.marked(r) || !r.getPersistentData().hasUUID(LEASE))return null;
        var t=ForeignVisitsData.get(level).world.migrants.active.get(r.getUUID());
        return t!=null && t.target()==null && t.from()!=null && t.matches(r)?t:null;
    }
    /** The ordinary wanderer adoption/death entry records the actual fact; no fake automatic admission. */
    static boolean finishOpening(ServerLevel level,Resident r,boolean died){
        var t=manualTicket(level,r);if(t==null)return false;
        var d=ForeignVisitsData.get(level);var l=d.world.migrants;
        if(!l.active.remove(r.getUUID(),t))return false;
        clearStamp(r);if(died)l.openingDied++;else l.openingJoined++;
        d.setDirty();return true;
    }
    void begin(Ticket t) {
        if (active.putIfAbsent(t.person,t)!=null) throw new IllegalStateException("duplicate migrant "+t.person);
        dispatched.merge(t.kind,1L,Long::sum);
    }
    /** The entity is released only after the shared data accepts the same live journey once. */
    static boolean virtualize(ServerLevel level, Resident resident) {
        if (resident.level()!=level || level.getEntity(resident.getUUID())!=resident || !resident.isAlive() || resident.isRemoved()
                || !resident.getIdentity().isWanderer() || resident.getIdentity().isForeignVisitor()
                || resident.getIdentity().townId()!=null) return false;
        var data=ForeignVisitsData.get(level);
        var t=Migrants.marked(resident)?Migrants.ticket(level,resident):manualTicket(level,resident);
        if(t==null || !t.matches(resident))return false;
        var archive=ForeignVisits.archive(resident);
        var identity=archive.getCompound("Domains").getCompound("Identity");
        identity.remove("Wanderer"); identity.remove("WandererSince");
        var flags=archive.getCompound("NeoForgeData");
        flags.remove(Migrants.ACTIVE); flags.remove(LEASE); flags.remove("bmfstown:migrant_reception");
        if(!release(data,t,resident.getName().getString(),archive,TownCalendar.absoluteDay(level)))return false;
        var archived=data.world.people.get(t.person());
        if(archived!=null && archived.seekingRefuge && !data.world.places.containsKey(t.from())){
            archived.refugeDimension=level.dimension().location().toString();
            archived.refugeX=resident.getBlockX();archived.refugeZ=resident.getBlockZ();
        }
        resident.getPersistentData().remove(Migrants.ACTIVE);
        resident.getPersistentData().remove(LEASE);
        resident.discard();
        return true;
    }

    static void clearStamp(Resident r){r.getPersistentData().remove(LEASE);}
    /** Called on a loaded entity after admission events, never while adding it to the world. */
    static boolean provenStale(ServerLevel level,Resident r){
        if((!Migrants.marked(r) && !r.getPersistentData().hasUUID(LEASE)) || !r.getIdentity().isWanderer() || r.getIdentity().townId()!=null
                || !r.isAlive() || r.isRemoved())return false;
        var w=ForeignVisitsData.get(level).world; var id=r.getUUID(); var t=w.migrants.active.get(id);
        if(t!=null)return !t.matches(r);
        if(r.getPersistentData().hasUUID(LEASE) || w.people.containsKey(id)
                || w.history.hasFact(id,"death") || w.history.hasFact(id,"migrant_died")
                || w.history.hasFact(id,"settled"))return true;
        var dir=TownResidentDirectory.get(level);
        return TownSaveData.get(level).allTowns().stream().anyMatch(x->dir.resident(x.id(),id)!=null);
    }

    static boolean release(ForeignVisitsData d,Ticket t,String name,CompoundTag archive,long day){
        var w=d.world; var ledger=w.migrants;
        if(t==null || !t.equals(ledger.active.get(t.person())) || w.people.containsKey(t.person())
                || w.history.hasFact(t.person(),"death") || w.history.hasFact(t.person(),"migrant_died")
                || w.history.hasFact(t.person(),"settled"))return false;
        var home=t.from()==null?null:w.places.get(t.from());
        boolean goesHome=t.debited() && home!=null && !home.fallen && d.factions.containsKey(home.id);
        if(goesHome && home.population==Integer.MAX_VALUE)return false;
        if(!ledger.active.remove(t.person(),t))return false;
        if(t.from()!=null){
            // Being seen outside a player town does not make an ordinary resident a foreign notable.
            var p=new ForeignWorld.Person(t.person(),t.origin(),name,archive.copy(),goesHome?home.id:null);
            p.rememberedCommon=t.rememberedCommon(); p.seekingRefuge=!goesHome;
            if(goesHome) {
                home.population++;
                p.lastMonth=ForeignWorld.monthOf(home,day);
                var economy=w.chronicle.liveEconomy().towns.get(home.id);
                if(economy!=null)economy.population=home.population;
            }
            w.people.put(p.id,p);
            if(goesHome)w.note(d,"migrant_home",day,t.from(),null,p.id,null,0);
            else if(w.history.livingExiles().stream().noneMatch(f->p.id.equals(f.person())))
                w.note(d,home!=null && home.fallen?"exile":"migrant_seeking_home",day,t.from(),null,p.id,null,0);
        }
        if(t.target()==null)ledger.openingReturned++;else ledger.returned++;
        if(goesHome)ledger.restoredHome++;else if(t.from()!=null)ledger.backToExile++;else ledger.departedUnknown++;
        d.invalidatePersonIndex(); d.setDirty();
        return true;
    }

    void write(CompoundTag root) {
        if (active.isEmpty() && dispatched.isEmpty() && openingGuests==0 && openingWithSource==0) return;
        var data=new CompoundTag();
        var rows=new ListTag();
        for(var t:active.values()) {
            var r=new CompoundTag(); r.putUUID("Person",t.person);if(t.target!=null)r.putUUID("Target",t.target);else r.putBoolean("Opening",true);
            if(t.from!=null)r.putUUID("From",t.from);if(t.origin!=null)r.putUUID("Origin",t.origin);
            r.putBoolean("Common",t.rememberedCommon);if(t.lease!=null)r.putUUID("Lease",t.lease);
            r.putString("Name",t.sourceName);r.putString("Kind",t.kind.name());r.putLong("Day",t.day);rows.add(r);
        }
        data.put("InTransit",rows);
        for(var k:Source.values())data.putLong(k.name(),dispatched.getOrDefault(k,0L));
        data.putLong("OpeningGuests",openingGuests);data.putLong("Joined",joined);data.putLong("Died",died);data.putLong("Returned",returned);
        data.putLong("RestoredHome",restoredHome); data.putLong("BackToExile",backToExile); data.putLong("DepartedUnknown",departedUnknown);
        data.putLong("OpeningWithSource",openingWithSource);data.putLong("OpeningJoined",openingJoined);
        data.putLong("OpeningDied",openingDied);data.putLong("OpeningReturned",openingReturned);
        root.put("SettlementMigration",data);
    }
    void read(CompoundTag root) {
        var data=root.getCompound("SettlementMigration");active.clear();dispatched.clear();
        for(Tag raw:data.getList("InTransit",Tag.TAG_COMPOUND)) {
            var r=(CompoundTag)raw;
            boolean manual=r.getBoolean("Opening") && r.hasUUID("From") && r.hasUUID("Lease");
            if(!r.hasUUID("Person") || !r.hasUUID("Target") && !manual)continue;
            Source k;try{k=Source.valueOf(r.getString("Kind"));}catch(IllegalArgumentException ignored){continue;}
            var t=new Ticket(r.getUUID("Person"),r.hasUUID("Target")?r.getUUID("Target"):null,r.hasUUID("From")?r.getUUID("From"):null,
                    r.hasUUID("Origin")?r.getUUID("Origin"):null,r.getString("Name"),k,r.getLong("Day"),
                    r.contains("Common")?r.getBoolean("Common"):k==Source.RESIDENT || k==Source.RESIDENT_SUPPLY_PRESSURE,
                    r.hasUUID("Lease")?r.getUUID("Lease"):null);
            active.putIfAbsent(t.person,t);
        }
        for(var k:Source.values())if(data.contains(k.name()))dispatched.put(k,data.getLong(k.name()));
        openingGuests=data.getLong("OpeningGuests");joined=data.getLong("Joined");died=data.getLong("Died");returned=data.getLong("Returned");
        openingWithSource=data.getLong("OpeningWithSource");openingJoined=data.getLong("OpeningJoined");
        openingDied=data.getLong("OpeningDied");openingReturned=data.getLong("OpeningReturned");
        restoredHome=data.getLong("RestoredHome");backToExile=data.getLong("BackToExile");departedUnknown=data.getLong("DepartedUnknown");
    }
}
