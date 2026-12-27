package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.Resident;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import java.util.List;
import java.util.UUID;

/** Independent counterexamples for the custody hand-off; detached fixtures never populate a player save. */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MigrantVirtualizationTests {
    private static final String ROOM="smoketests.empty3x3x3";
    private static ForeignWorld.Place place(ForeignVisitsData d,int x,int pop){
        UUID id=UUID.randomUUID();
        var g=new ForeignGeography("minecraft:overworld",x,0,List.of("minecraft:plains"),List.of("minecraft:oak_log"));
        var p=new ForeignWorld.Place(id,g,0,0,pop,1);
        d.world.places.put(id,p);
        d.factions.put(id,new ForeignVisitsData.Faction(id,"Town",UUID.randomUUID(),new CompoundTag(),false));
        return p;
    }
    private static CompoundTag archive(){
        var a=new CompoundTag();var domains=new CompoundTag();var ident=new CompoundTag();var growth=new CompoundTag();
        ident.putString("Profession","scholar");ident.putLong("BirthDay",-100);ident.putLong("LifespanDays",10000);
        growth.putInt("ExperienceEvidence",37);domains.put("Identity",ident);domains.put("Growth",growth);a.put("Domains",domains);
        return a;
    }
    private static ForeignVisitsData reload(ForeignVisitsData d,ServerLevel l){
        return ForeignVisitsData.load(d.save(new CompoundTag(),l.registryAccess()),l.registryAccess());
    }
    @GameTest(template=ROOM,batch="migrantCustody")
    public static void ordinaryReturnPreservesUnknownBirthplaceAndDoesNotPromoteOrDuplicate(GameTestHelper h){
        var d=new ForeignVisitsData();var from=place(d,0,9);var l=d.world.migrants;
        UUID who=UUID.randomUUID();var t=new MigrationLedger.Ticket(who,UUID.randomUUID(),from.id,null,"Town",MigrationLedger.Source.RESIDENT,1,true);
        var a=archive(); l.begin(t);
        h.assertTrue(MigrationLedger.release(d,t,"Birch",a,4),"first return refused");
        h.assertTrue(!MigrationLedger.release(d,t,"Birch",a,4),"same ticket reapplied");
        var restored=reload(d,h.getLevel());var p=restored.world.people.get(who);var counts=restored.world.migrants;
        h.assertTrue(p!=null && p.id.equals(who) && p.origin==null && p.home.equals(from.id) && p.archive.equals(a),"archive/identity/unknown birthplace did not round-trip");
        h.assertTrue(restored.world.places.get(from.id).population==10 && counts.active.isEmpty() && counts.returned==1 && counts.restoredHome==1,"population/receipt after restart");
        h.assertTrue(restored.world.residents(from.id).isEmpty() && restored.world.residentCommons(from.id).size()==1 && ForeignWorld.availableNativePopulation(restored,from.id)==8,"ordinary return took a notable or anonymous slot twice");
        h.assertTrue(!MigrationLedger.release(restored,t,"Birch",a,8),"repeat after restart");
        h.succeed();
    }
    @GameTest(template=ROOM,batch="migrantCustody")
    public static void exileWithDestroyedHomeCanSettleVirtuallyWithoutDoubleDebiting(GameTestHelper h){
        var d=new ForeignVisitsData();var from=place(d,0,0);from.fallen=true;var l=d.world.migrants;
        UUID id=UUID.randomUUID();var t=new MigrationLedger.Ticket(id,UUID.randomUUID(),from.id,from.id,"Town",MigrationLedger.Source.NOTABLE,1,false);
        l.begin(t);var a=archive();
        h.assertTrue(MigrationLedger.release(d,t,"Birch",a,3) && from.population==0 && l.backToExile==1,"destroyed town credited or person lost");
        var restored=reload(d,h.getLevel());var w=restored.world;var p=w.people.get(id);
        h.assertTrue(p!=null && p.home==null && p.seekingRefuge && w.findRefuge(restored,4).isEmpty() && w.history.livingExiles().size()==1,"no available host must leave a real pending identity");
        var dest=place(restored,25,8);
        h.assertTrue(w.findRefuge(restored,8).contains(id) && dest.population==9 && w.places.get(from.id).population==0 && dest.id.equals(p.home) && !p.seekingRefuge && p.archive.equals(a),"refuge did not transfer original UUID and archive");
        h.assertTrue(w.findRefuge(restored,9).isEmpty() && w.history.livingExiles().isEmpty() && dest.population==9 && w.migrants.active.isEmpty(),"second virtual move");
        h.succeed();
    }
    @GameTest(template=ROOM,batch="migrantCustody")
    public static void deadAndReplayedTicketsCannotReturnOrReplaceLaterJourney(GameTestHelper h){
        var d=new ForeignVisitsData();var from=place(d,0,12);var l=d.world.migrants;
        UUID id=UUID.randomUUID(),host=UUID.randomUUID();
        var t=new MigrationLedger.Ticket(id,host,from.id,from.id,"Town",MigrationLedger.Source.NOTABLE,1,false);
        var newer=new MigrationLedger.Ticket(id,host,from.id,from.id,"Town",MigrationLedger.Source.NOTABLE,1,false);
        l.begin(newer);
        h.assertTrue(!MigrationLedger.release(d,t,"Old",archive(),4) && l.active.get(id).equals(newer),"stale lease ended newer journey");
        d.world.note(d,"migrant_died",2,from.id,host,id,null,0);
        h.assertTrue(!MigrationLedger.release(d,newer,"Dead",archive(),4) && !d.world.people.containsKey(id) && from.population==12,"old death evidence resurrected the migrant");
        var none=new MigrationLedger.Ticket(UUID.randomUUID(),host,null,null,"",MigrationLedger.Source.NO_REGION,1,false);l.begin(none);
        h.assertTrue(MigrationLedger.release(d,none,"Wanderer",archive(),4) && l.departedUnknown==1 && from.population==12 && !d.world.people.containsKey(none.person()),"unsourced traveller invented a home");
        h.succeed();
    }
    @GameTest(template=ROOM,batch="migrantCustody")
    public static void physicalVirtualizationRejectsGhostAndCleansArchiveForRedispatch(GameTestHelper h){
        var level=h.getLevel();var d=ForeignVisitsData.get(level);var from=place(d,0,15);var id=UUID.randomUUID();
        var t=new MigrationLedger.Ticket(id,UUID.randomUUID(),from.id,from.id,"Town",MigrationLedger.Source.NOTABLE,1,false);
        Resident r=ForeignVisits.newResident(level,h.absolutePos(new BlockPos(1,1,1)),null);
        r.setUUID(id);r.getIdentity().markWanderer(1);
        r.getPersistentData().putBoolean(Migrants.ACTIVE,true);r.getPersistentData().put("bmfstown:migrant_reception",new CompoundTag());t.stamp(r);
        var l=d.world.migrants;long returned=l.returned,restored=l.restoredHome;
        try {
            l.begin(t);
            h.assertTrue(!MigrationLedger.virtualize(level,r),"unregistered copy acquired custody");
            h.assertTrue(level.addFreshEntity(r) && MigrationLedger.virtualize(level,r) && r.isRemoved(),"physical entity not relinquished");
            var p=d.world.people.get(id);var flags=p.archive.getCompound("NeoForgeData");
            h.assertTrue(!flags.contains(Migrants.ACTIVE) && !flags.contains(MigrationLedger.LEASE) && !flags.contains("bmfstown:migrant_reception")
                    && !p.archive.getCompound("Domains").getCompound("Identity").getBoolean("Wanderer"),"travel state leaked into reusable archive");
            h.assertTrue(l.returned==returned+1 && l.restoredHome==restored+1 && from.population==16 && !MigrationLedger.virtualize(level,r),"release repeated or population wrong");
            var next=ForeignVisits.newResident(level,h.absolutePos(new BlockPos(1,1,1)),p.archive);
            next.setUUID(p.id);
            h.assertTrue(next.getUUID().equals(id) && !Migrants.marked(next) && !next.getIdentity().isWanderer(),"materialized a different or stale person");
        } finally {
            if(!r.isRemoved())r.discard(); l.active.remove(id);d.world.people.remove(id);d.world.places.remove(from.id);d.factions.remove(from.id);
        }
        h.succeed();
    }
    @GameTest(template=ROOM,batch="migrantCustody")
    public static void openingTravellerOnlyCreditsProvenDebitOnceAndCannotAutoJoin(GameTestHelper h){
        var level=h.getLevel();var d=ForeignVisitsData.get(level);var from=place(d,0,14); // population after a real departure
        var r=ForeignVisits.newResident(level,h.absolutePos(new BlockPos(1,1,1)),null);
        UUID who=r.getUUID();var l=d.world.migrants;
        long returned=l.openingReturned,auto=l.returned,admitted=l.openingWithSource;
        try{
            r.getIdentity().markWanderer(0);r.getIdentity().departedFrom(from.id,"Town",0);
            h.assertTrue(level.addFreshEntity(r),"wanderer missing from world");
            h.assertTrue(!MigrationLedger.virtualize(level,r) && from.population==14,"legacy information without debit receipt minted population");
            var t=new MigrationLedger.Ticket(who,null,from.id,null,"Town",MigrationLedger.Source.RESIDENT,0,true);
            t.stamp(r);l.beginOpening(t);
            var root=new CompoundTag();l.write(root);var detached=new MigrationLedger();detached.read(root);
            h.assertTrue(detached.active.get(who).equals(t) && Migrants.ticket(level,r)==null && MigrationLedger.manualTicket(level,r).equals(t),"manual ticket lost on reload or gained an automatic target");
            h.assertTrue(MigrationLedger.virtualize(level,r) && r.isRemoved() && from.population==15 && l.openingReturned==returned+1 && l.returned==auto && l.openingWithSource==admitted+1,"original source or accounting wrong");
            h.assertTrue(!MigrationLedger.virtualize(level,r) && !MigrationLedger.finishOpening(level,r,true) && d.world.residentCommons(from.id).stream().anyMatch(a->who.equals(a.id)),"manual exit duplicated or lost identity");
        } finally{
            if(!r.isRemoved())r.discard();l.active.remove(who);d.world.people.remove(who);d.world.places.remove(from.id);d.factions.remove(from.id);
        }
        h.succeed();
    }
    @GameTest(template=ROOM,batch="migrantCustody")
    public static void missingSourceIsNotEvidenceOfWarAndDoesNotPreventLegitimateRefuge(GameTestHelper h){
        var d=new ForeignVisitsData();var w=d.world;var host=UUID.randomUUID();var source=UUID.randomUUID();var who=UUID.randomUUID();
        var t=new MigrationLedger.Ticket(who,null,source,null,"Old home",MigrationLedger.Source.RESIDENT,0,true);
        w.migrants.beginOpening(t);var a=archive();
        h.assertTrue(MigrationLedger.release(d,t,"Birch",a,4),"missing home lost person");
        ForeignIntelligence.remember(d,host,who,ForeignIntelligence.ARRIVAL,0);
        var p=w.people.get(who);p.refugeDimension="minecraft:overworld";p.refugeX=20;
        var rd=reload(d,h.getLevel());var found=ForeignIntelligence.view(rd,host,who);
        h.assertTrue(found!=null && found.alive() && "unknown".equals(found.status()) && found.origin()==null && rd.world.migrants.openingReturned==1,"town vanishing incorrectly reported war, fabricated birthplace or lost traveller");
        var destination=place(rd,30,11);
        h.assertTrue(rd.world.findRefuge(rd,8).contains(who) && destination.population==12 && destination.id.equals(rd.world.people.get(who).home),"without a source profile a real local refuge was never available");
        h.assertTrue(rd.world.findRefuge(rd,9).isEmpty() && destination.population==12 && !rd.world.places.containsKey(source),"duplicate refuge or invented origin");
        h.succeed();
    }
}
