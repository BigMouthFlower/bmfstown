package com.bmf.bmfstown.town;

import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.entity.Resident;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import java.util.*;

/** Changes a real population/roster into an entity only after server admission succeeds. */
final class Migrants {
    static final String ACTIVE="bmfstown:settlement_migrant";
    private static final String DISPLACED="bmfstown:immigrant_displaced";
    record Choice(ForeignWorld.Place source, ForeignWorld.Person person, MigrationLedger.Source kind) {}
    static boolean marked(Resident r){return r.getPersistentData().getBoolean(ACTIVE);}
    static MigrationLedger.Ticket ticket(ServerLevel level, Resident r){
        if (!marked(r)) return null;
        var t = ForeignVisitsData.get(level).world.migrants.active.get(r.getUUID());
        return t != null && t.matches(r) ? t : null;
    }
    static void tellTown(ServerLevel level,Town host,Component message){
        for(var pl:level.getServer().getPlayerList().getPlayers()) {
            if(host.members().containsKey(pl.getUUID()) || (host.members().isEmpty() && !pl.isSpectator() && host.dimension().equals(pl.level().dimension().location().toString()) && host.containsEntity(pl.blockPosition())))
                pl.sendSystemMessage(message);
        }
    }
    static int ordinary(ForeignVisitsData d,UUID id) {
        return ordinary(d,id,d.world.residents(id).size());
    }
    static int ordinary(ForeignVisitsData d,UUID id,int named){
        return (int)Math.max(0L,ForeignWorld.availableNativePopulation(d,id,named)-committedOnVisitsOrBattle(d,id));
    }
    private static long committedOnVisitsOrBattle(ForeignVisitsData d,UUID id){
        long visiting=d.visits.values().stream().filter(v->id.equals(v.route().factionId()))
                .flatMap(v->v.remaining().values().stream()).filter(Boolean.FALSE::equals).count();
        int inRaid=d.chronicleLevel==null?0:raidNatives(HostileEncountersData.get(d.chronicleLevel),id);
        return visiting+inRaid;
    }
    private static boolean canDebitArchived(ForeignVisitsData d, ForeignWorld.Place p, int roster){
        // Guest/army seats have already materialized, even if an old save has more archived
        // identities than unreserved inhabitants. Removing one known person must still leave
        // real population for every other archive, the local leader/caretaker and all away seats.
        long returning=d.world.returning.values().stream().filter(x->p.id.equals(x.contract().faction())
                && x.contract().person()==null).count();
        long afterRoster=Math.max(1L,roster-1L+(ForeignWorld.absent(d,p.id)?0:1));
        return p.population-1L>=afterRoster+returning+committedOnVisitsOrBattle(d,p.id);
    }
    // Returning anonymous envoys are already counted by ForeignWorld.availableNativePopulation.
    // Count only the distinct, still battlefield-owned people and pending native (not hired) seats.
    static int raidNatives(HostileEncountersData raids,UUID id){
        int reserved=0;
        for(var t:raids.tickets.values()){
            if(!id.equals(t.route.faction()))continue;
            for(var a:t.actors.values()){
                if(a.role()==HostileEncountersData.Role.NATIVE || a.role()==HostileEncountersData.Role.ENVOY
                        && t.expedition!=null && t.expedition.person()==null)reserved++;
            }
            if(t.nativeSeats>0)reserved+=t.pendingSeats.get(t.leaderSeats,t.leaderSeats+t.nativeSeats).cardinality();
        }
        return reserved;
    }
    static boolean mayReleaseNotable(ForeignVisitsData d,ForeignWorld.Place p,int namedAtHome){
        var f=d.factions.get(p.id);
        return namedAtHome>1 || f!=null && !ForeignWorld.absent(d,p.id) && !ForeignLife.away(d,p,f.personId());
    }
    static boolean foodPressure(ForeignVisitsData d,ForeignWorld.Place p){
        var row=d.world.chronicle.liveEconomy().towns.get(p.id);
        return row!=null && row.active && row.capacityK>0 && p.population>row.capacityK
                && row.shortage.getOrDefault(ForeignEconomy.Good.FOOD,0)>0;
    }
    static boolean mayApproach(ForeignVisitsData d,Town town,ForeignWorld.Place source){
        return !"hostile".equals(ForeignWorld.dispositionKey(ForeignWorld.relation(d,source.id,town.id())));
    }
    static boolean accessible(ForeignVisitsData d,Town host,ForeignWorld.Place place){
        return place!=null && d.factions.containsKey(place.id) && place.geo.visible(host,ForeignWorld.known(d,host,place.id));
    }
    static Choice choose(ServerLevel level,Town host){
        return choose(ForeignVisitsData.get(level),host,TownCalendar.absoluteDay(level),
                level.getRandom(),id->physical(level,id));
    }
    static boolean physical(ServerLevel level, UUID id) {
        for (var dimension : level.getServer().getAllLevels())
            if (dimension.getEntity(id) != null) return true;
        return false;
    }

    static Choice choose(ForeignVisitsData d,Town host,long day,net.minecraft.util.RandomSource rng,
                         java.util.function.Predicate<UUID> alreadyPhysical){
        var w=d.world;
        // Only a recorded exile counts as displacement. An old place of origin alone is not an exile.
        ForeignWorld.Person pick=null; ForeignWorld.Place departed=null;int seen=0;
        for(var fact:w.history.livingExiles()){
            var p=w.people.get(fact.person());var from=w.places.get(fact.from());
            if(p==null || p.home!=null || !accessible(d,host,from) || w.migrants.active.containsKey(p.id)
                    || alreadyPhysical.test(p.id) || ForeignLife.endDay(d,p.archive,p.id,day)<=day)continue;
            if(rng.nextInt(++seen)==0){pick=p;departed=from;}
        }
        if(pick!=null)return new Choice(departed,pick,MigrationLedger.Source.EXILE);
        Choice candidate=null;int n=0;boolean nearby=false;
        var home=new HashMap<UUID,List<ForeignWorld.Person>>();
        for(var p:w.people.values()) if(p.home!=null)home.computeIfAbsent(p.home,k->new ArrayList<>()).add(p);
        for(var from:w.places.values()){
            if(from.fallen || !accessible(d,host,from) || !mayApproach(d,host,from)) continue;
            nearby=true;if(from.population<=1)continue; // Never take the town's last resident.
            var residents=home.getOrDefault(from.id,List.of());
            int notables=(int)residents.stream().filter(p->!p.rememberedCommon).count();
            var freePeople=residents.stream().filter(p->!p.id.equals(d.factions.get(from.id).personId()) && !ForeignLife.away(d,from,p.id)
                    && !w.migrants.active.containsKey(p.id) && !alreadyPhysical.test(p.id)
                    && ForeignLife.endDay(d,p.archive,p.id,day)>day)
                    .sorted(Comparator.comparing(p->p.id)).toList();
            boolean releaseNotable=mayReleaseNotable(d,from,(int)freePeople.stream().filter(p->!p.rememberedCommon).count());
            var persons=!freePeople.isEmpty() && canDebitArchived(d,from,residents.size())
                    ?freePeople.stream().filter(p->p.rememberedCommon || releaseNotable).toList()
                    :List.<ForeignWorld.Person>of();
            int commons=ordinary(d,from.id,notables), size=commons+persons.size();
            if(size<1 || rng.nextInt(++n)!=0)continue;
            int ix=rng.nextInt(size);
            var person=ix<persons.size()?persons.get(ix):null;
            var kind=person!=null && !person.rememberedCommon ? MigrationLedger.Source.NOTABLE :
                    foodPressure(d,from)?MigrationLedger.Source.RESIDENT_SUPPLY_PRESSURE:MigrationLedger.Source.RESIDENT;
            candidate=new Choice(from,person,kind);
        }
        return candidate!=null?candidate:new Choice(null,null,w.chronicle.pendingFor(host)?MigrationLedger.Source.PENDING_REGION:w.places.isEmpty()?MigrationLedger.Source.NO_REGION:nearby?MigrationLedger.Source.NO_SOURCE:MigrationLedger.Source.NO_CONTACT);
    }
    private static boolean liveHost(ServerLevel level,Town town){
        return town!=null && town.dimension().equals(level.dimension().location().toString())
                && TownSaveData.get(level).findTown(town.id())==town;
    }
    static boolean enabled(ServerLevel level,Town town){
        return liveHost(level,town) && WandererState.get(level).accepts(town.id(), Wanderers.populationOf(level,town));
    }
    /** The policy decision is for the entire scheduled batch, not for each free bed or last open seat. */
    record DispatchBatch(List<Town> towns) {}
    static DispatchBatch batch(ServerLevel home){
        var hosts=new ArrayList<Town>();
        for(var town:TownSaveData.get(home).allTowns()){
            var level=ForeignWorld.dimension(home,town.dimension());
            if(level!=null && enabled(level,town)) hosts.add(town);
        }
        return new DispatchBatch(List.copyOf(hosts));
    }
    static boolean free(ServerLevel level,BlockPos p){
        return level.hasChunkAt(p) && level.hasChunkAt(p.above()) && GuestStay.safeFloor(level,p.below())
                && level.getFluidState(p).isEmpty() && level.getBlockState(p.below()).isFaceSturdy(level,p.below(),net.minecraft.core.Direction.UP)
                && level.noCollision(new AABB(p.getX()+.2,p.getY(),p.getZ()+.2,p.getX()+.8,p.getY()+1.95,p.getZ()+.8));
    }
    static BlockPos ground(ServerLevel level,int x,int z){
        var column=new BlockPos(x,0,z);if(!level.hasChunkAt(column))return null;
        var p=level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,column);
        return free(level,p)?p:null;
    }
    static List<BlockPos[]> areas(Town town){
        var ret=new ArrayList<BlockPos[]>();ret.add(new BlockPos[]{town.min(),town.max()});
        for(var zone:town.townBlocks())ret.add(new BlockPos[]{zone.min(),zone.max()});return ret;
    }
    static BlockPos edge(ServerLevel level,Town town){
        var areas=areas(town);var rng=level.random;
        for(int i=0;i<24;i++){
            var b=areas.get(rng.nextInt(areas.size()));int offset=2+rng.nextInt(7),side=rng.nextInt(4);
            int x=side==0?b[0].getX()-offset:side==1?b[1].getX()+offset:rng.nextIntBetweenInclusive(b[0].getX(),b[1].getX());
            int z=side==2?b[0].getZ()-offset:side==3?b[1].getZ()+offset:rng.nextIntBetweenInclusive(b[0].getZ(),b[1].getZ());
            var pos=ground(level,x,z);
            if(pos!=null && TownSaveData.get(level).allTowns().stream().noneMatch(t->t.dimension().equals(town.dimension()) && t.containsEntity(pos)))return pos;
        }
        return null;
    }
    static void dispatch(ServerLevel home){
        var admission=batch(home);
        var towns=admission.towns();
        if(towns.isEmpty())return;
        int count=home.random.nextIntBetweenInclusive(Wanderers.GROUP_MIN,Wanderers.GROUP_MAX);
        var groups=new LinkedHashMap<Town,List<Resident>>();
        for(int i=0;i<count;i++){
            int first=home.random.nextInt(towns.size()); boolean made=false;
            for(int k=0;k<towns.size();k++){
                var host=towns.get((k+first)%towns.size());var level=ForeignWorld.dimension(home,host.dimension());
                if(level==null || !liveHost(level,host))continue;
                var pos=edge(level,host);
                var added=pos==null?null:spawn(level,host,pos,choose(level,host),admission);
                if(added!=null){groups.computeIfAbsent(host,k2->new ArrayList<>()).add(added);made=true;break;}
            }
            if(!made)break;
        }
        groups.forEach((town,party)->announceApproach((ServerLevel)party.getFirst().level(),town,party));
    }
    private static Component words(String part,Object... values){
        return Component.translatable("msg.bmfstown.migrant.news."+part,values);
    }
    private static Component name(Resident r){
        var job=r.getProfession();
        return job==com.bmf.bmfstown.entity.profile.ProfessionType.NONE ? r.getName().copy()
                :words("profession",Component.translatable(job.displayName()),r.getName().copy());
    }
    static Component list(List<Component> items){
        if(items.isEmpty())return Component.empty();
        var text=items.getFirst();
        for(int i=1;i<items.size();i++)text=words("list",text,items.get(i));
        return text;
    }
    private record From(UUID id,String name,boolean exile) {
        static From of(MigrationLedger.Ticket ticket, Resident r){
            // Old EXILE tickets predate the separate "seeking a home" case and were
            // issued exclusively against recorded exile facts.
            boolean exile=ticket.kind()==MigrationLedger.Source.EXILE && (!r.getPersistentData().contains(DISPLACED)
                    || r.getPersistentData().getBoolean(DISPLACED));
            return new From(ticket.from(),ticket.sourceName(),exile);
        }
        Component describe(List<Component> names){
            var who=list(names);
            if(id==null || name.isBlank())return who;
            return words(exile?"exile_from":"from",who,name);
        }
    }
    static void announceApproach(ServerLevel level,Town town,List<Resident> people){
        var data=ForeignVisitsData.get(level);
        var originGroups=new LinkedHashMap<From,List<Component>>();
        for(var resident:people){
            var t=ticket(level,resident);
            if(t==null || !town.id().equals(t.target()) || !resident.isAlive())continue;
            var who=name(resident);
            if(ForeignWorld.knownPerson(data,town,resident.getUUID()))who=words("known",who);
            originGroups.computeIfAbsent(From.of(t,resident),k->new ArrayList<>()).add(who);
        }
        if(!originGroups.isEmpty())tellTown(level,town,words("approach",town.name(),
                list(originGroups.entrySet().stream().map(e->e.getKey().describe(e.getValue())).toList())));
    }
    /** Only same-tick receipts with the same actual source and endpoint are grouped together. */
    record ArrivalNotice(From from,Component person,UUID site,Component place){}
    private record ArrivalGroup(From from,UUID site,Component place){}
    static void flushArrivals(ServerLevel home){
        var notices=WandererState.get(home).arrivals;
        if(notices.isEmpty())return;
        var rows=new LinkedHashMap<>(notices);notices.clear();
        var towns=TownSaveData.get(home);
        rows.forEach((id,news)->{
            var host=towns.findTown(id);
            if(host==null)return;
            var groups=new LinkedHashMap<ArrivalGroup,List<Component>>();
            for(var n:news){
                var key=new ArrivalGroup(n.from,n.site,n.place);
                groups.computeIfAbsent(key,k->new ArrayList<>()).add(n.person);
            }
            var entries=new ArrayList<Component>();
            groups.forEach((g,persons)->{
                var who=g.from.describe(persons);
                entries.add(g.place==null?who:words("at",who,g.place));
            });
            tellTown(home,host,words("joined",host.name(),list(entries)));
        });
    }
    static boolean available(ForeignVisitsData d,Town host,Choice c){
        if(c.source==null)return c.person==null;
        var p=c.source;if(d.world.places.get(p.id)!=p || !d.factions.containsKey(p.id))return false;
        if(c.person!=null && (d.world.people.get(c.person.id)!=c.person || d.world.migrants.active.containsKey(c.person.id)))return false;
        if(c.kind==MigrationLedger.Source.EXILE)return c.person!=null && c.person.home==null;
        if(p.fallen || p.population<=1 || !mayApproach(d,host,p) || c.person!=null && c.person.id.equals(d.factions.get(p.id).personId()))return false;
        if(c.person!=null && !canDebitArchived(d,p,d.world.residents(p.id).size()+d.world.residentCommons(p.id).size()))return false;
        if(c.person!=null && !c.person.rememberedCommon){
            long atHome=d.world.residents(p.id).stream().filter(x->!ForeignLife.away(d,p,x.id)).count();
            if(!mayReleaseNotable(d,p,(int)atHome))return false;
        }
        if(c.kind==MigrationLedger.Source.RESIDENT_SUPPLY_PRESSURE && !foodPressure(d,p))return false;
        return c.person==null?ordinary(d,p.id)>0:p.id.equals(c.person.home) && !ForeignLife.away(d,p,c.person.id);
    }
    static Resident spawn(ServerLevel level,Town host,BlockPos pos,Choice c){
        return spawn(level,host,pos,c,batch(level));
    }
    static Resident spawn(ServerLevel level,Town host,BlockPos pos,Choice c,DispatchBatch admission){
        var d=ForeignVisitsData.get(level);var w=d.world;
        if(!admission.towns().contains(host) || !liveHost(level,host) || !free(level,pos) || host.containsEntity(pos) || !available(d,host,c))return null;
        var person=c.person; var from=c.source;
        var r=ForeignVisits.newResident(level,pos,person==null?null:person.archive);
        if(r==null)return null;
        if(person!=null)r.setUUID(person.id);
        if(w.migrants.active.containsKey(r.getUUID()) || physical(level,r.getUUID()))return null;
        r.getIdentity().markWanderer(level.getDayTime());
        r.getPersistentData().putBoolean(ACTIVE,true);
        r.getPersistentData().remove(DISPLACED);
        if(c.kind==MigrationLedger.Source.EXILE)r.getPersistentData().putBoolean(DISPLACED,
                w.history.livingExiles().stream().anyMatch(f->r.getUUID().equals(f.person()) && "exile".equals(f.kind())));
        long today=TownCalendar.absoluteDay(level);
        String name=from==null?"":d.factions.get(from.id).name();
        r.getIdentity().ensureAging(today,r.getRandom());
        // Last residence is evidence of travel, not a claim that the traveller was born there.
        if(from!=null)r.getIdentity().departedFrom(from.id,name,today);
        if(person!=null && person.origin!=null)r.getIdentity().recordOrigin(person.origin,w.name(d,person.origin,""));
        r.syncClient();
        if(!level.addFreshEntity(r))return null;
        if(!r.isAlive() || !liveHost(level,host) || !available(d,host,c)){if(!r.isRemoved())r.discard();return null;}
        var ticket=new MigrationLedger.Ticket(r.getUUID(),host.id(),from==null?null:from.id,
                person!=null?person.origin:null,name,c.kind,today,
                c.kind==MigrationLedger.Source.RESIDENT || c.kind==MigrationLedger.Source.RESIDENT_SUPPLY_PRESSURE
                        || person!=null && person.rememberedCommon);
        ticket.stamp(r);
        w.migrants.begin(ticket);
        if(from!=null){
            w.intelligence.migrationArchive(r.getUUID(),r.getName().getString(),ticket.origin());
            if(person!=null){w.people.remove(person.id);d.invalidatePersonIndex();}
            if(ticket.debited()){
                from.population--;
                if(person==null)Wanderers.applyVeteran(r,from,w,today,today);
                var econ=w.chronicle.liveEconomy().towns.get(from.id);if(econ!=null)econ.population=from.population;
            }
            w.note(d,c.kind==MigrationLedger.Source.RESIDENT_SUPPLY_PRESSURE?"migrant_short_supply":"migrant_departed",today,from.id,host.id(),r.getUUID(),null,0);
        }
        d.setDirty();r.syncClient();return r;
    }
    static Town target(ServerLevel level,Resident r,MigrationLedger.Ticket t){
        var current=TownSaveData.get(level).findTown(t.target());
        return liveHost(level,current) ? current : null;
    }
    static void joined(ServerLevel level,Resident r,Town town,MigrationLedger.Ticket ticket){
        var d=ForeignVisitsData.get(level);
        if(!ticket.matches(r) || !d.world.migrants.active.remove(r.getUUID(),ticket))return;
        var zone=MigrantReception.arrivedZone(level,r,town);
        var place=zone==null?null:MigrantReception.placeName(town,zone);
        d.world.migrants.joined++;
        if(ticket.from()!=null)ForeignIntelligence.remember(d,town,r.getUUID(),ForeignIntelligence.SETTLED,TownCalendar.absoluteDay(level));
        WandererState.get(level).arrivals.computeIfAbsent(town.id(),k->new ArrayList<>()).add(
                new ArrivalNotice(From.of(ticket,r),name(r),zone==null?null:zone.id(),place));
        r.getPersistentData().remove(DISPLACED);
        r.getPersistentData().remove(MigrantReception.KEY);
        r.getPersistentData().remove(ACTIVE);
        MigrationLedger.clearStamp(r);
        d.setDirty();
    }
    static boolean died(ServerLevel level,Resident r){
        var ticket=ticket(level,r);if(ticket==null)return false;
        var d=ForeignVisitsData.get(level);if(!d.world.migrants.active.remove(r.getUUID(),ticket))return false;
        d.world.migrants.died++;MigrationLedger.clearStamp(r);
        r.getPersistentData().remove(ACTIVE);
        long day=TownCalendar.absoluteDay(level);ForeignIntelligence.formerDied(d,r.getUUID(),day);
        if(ticket.from()!=null)d.world.note(d,"migrant_died",day,ticket.from(),ticket.target(),r.getUUID(),null,0);
        var host=TownSaveData.get(level).findTown(ticket.target());if(host!=null && host.containsEntity(r.blockPosition()))tellTown(level,host,
                Component.translatable("msg.bmfstown.migrant.died",r.getName(),host.name()));
        d.setDirty();return true;
    }
}
