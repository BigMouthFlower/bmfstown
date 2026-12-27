package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

/** Controlled, loaded local footpaths. None of the walking tests places the traveller at its destination. */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MigrantReceptionTests {
    @GameTest(template="fireworkstests.room13x6x11",timeoutTicks=600)
    public static void reachesNamedPlazaAfterCrossingTownBorder(GameTestHelper h){walk(h,TownWandMode.PLAZA,false,false);}
    @GameTest(template="fireworkstests.room13x6x11",timeoutTicks=600)
    public static void reachesRealTavern(GameTestHelper h){walk(h,TownWandMode.TAVERN,false,false);}
    @GameTest(template="fireworkstests.room13x6x11",timeoutTicks=600)
    public static void scholarPrefersLibraryToCloserPlaza(GameTestHelper h){walk(h,TownWandMode.WORK,true,false);}
    @GameTest(template="fireworkstests.room13x6x11",timeoutTicks=600)
    public static void withdrawnTavernCannotReceiveArrival(GameTestHelper h){walk(h,TownWandMode.TAVERN,false,true);}

    @GameTest(template="fireworkstests.room13x6x11")
    public static void failureClockPausesWithoutForgettingAndLoopsDoNotResetIt(GameTestHelper h){
        long cap=Wanderers.EXPIRE_DAYS*24000L;
        long before=cap-20;
        h.assertTrue(MigrantArrivalGoal.observedTicks(before,500,0,25000,80000)==before,"unloaded time charged or earlier failures forgotten");
        h.assertTrue(MigrantArrivalGoal.observedTicks(before,Long.MIN_VALUE,0,500,90000)==before,"reload discarded or aged previous evidence");
        h.assertTrue(MigrantArrivalGoal.observedTicks(before,500,500,501,450)==before,"clock rollback charged");
        h.assertTrue(MigrantArrivalGoal.observedTicks(before,500,500,501,24000)==cap,"observed night jump not counted");
        var tag=new net.minecraft.nbt.CompoundTag();BlockPos anchor=new BlockPos(10,4,0),a=new BlockPos(0,4,0),b=a.east();
        h.assertTrue(!MigrantArrivalGoal.progress(tag,"Plaza",anchor,a)&&MigrantArrivalGoal.progress(tag,"Plaza",anchor,b),"first forward leg not recognized");
        tag.putLong("Observed",before);
        h.assertTrue(!MigrantArrivalGoal.progress(tag,"Plaza",a,a)&&!MigrantArrivalGoal.progress(tag,"Plaza",a,b)
               &&tag.getLong("Observed")==before,"short loop or swapped standing probe erased failures");
        var restored=tag.copy();
        h.assertTrue(!MigrantArrivalGoal.progress(restored,"Plaza",a,b)&&MigrantArrivalGoal.progress(restored,"Plaza",a,b.east())
               &&restored.getLong("Observed")==0,"real post-reload forward progress did not restore journey");
        h.succeed();
    }

    @GameTest(template="fireworkstests.room13x6x11",timeoutTicks=600)
    public static void disbandedDestinationWalksOutBeforeRelease(GameTestHelper h){depart(h,false);}
    @GameTest(template="fireworkstests.room13x6x11",timeoutTicks=600)
    public static void permanentlyTrappedTravellerStillLeavesOnlyOnce(GameTestHelper h){depart(h,true);}

    /** Fast-forward only the already-observed failure budget; navigation and final release run normally. */
    private static void depart(GameTestHelper h,boolean trapped){
        var level=h.getLevel();var start=h.absolutePos(new BlockPos(6,1,5));
        for(int x=-5;x<=5;x++)for(int z=-4;z<=4;z++){
            var p=start.offset(x,0,z);level.setBlock(p.below(),Blocks.STONE.defaultBlockState(),3);
            for(int y=0;y<3;y++){
                boolean wall=trapped && Math.abs(x)+Math.abs(z)==1;
                level.setBlock(p.above(y),(wall?Blocks.STONE:Blocks.AIR).defaultBlockState(),3);
            }
        }
        var town=new Town(UUID.randomUUID(),"OldHost","o",level.dimension().location().toString(),start.east(4).below(),start.offset(5,2,2));
        TownSaveData.get(level).add(town);
        var r=Migrants.spawn(level,town,start,new Migrants.Choice(null,null,MigrationLedger.Source.NO_REGION));
        h.assertTrue(r!=null,"outside traveller missing");
        var archive=ForeignVisitsData.get(level).world;var ticket=archive.migrants.active.get(r.getUUID());
        TownMembership.disband(level,town.id());
        var status=MigrantReception.state(r);status.putBoolean("Unresolved",true);status.putLong("Observed",Wanderers.EXPIRE_DAYS*24000L);
        for(int tick:new int[]{1,3,7,20,50,90}){
            h.runAtTickTime(tick,()->{
                var s=MigrantReception.state(r);
                com.mojang.logging.LogUtils.getLogger().info("[MigrantExitReceipt] trapped={} tick={} ground={} pos={} exit={} misses={} removed={}",
                        trapped,tick,r.onGround(),r.blockPosition(),s.contains("Exit")?BlockPos.of(s.getLong("Exit")):null,
                        s.getInt("ExitMisses"),r.isRemoved());
            });
        }
        h.startSequence().thenWaitUntil(()->h.assertTrue(r.isRemoved(),"expired failed trip has not completed the local exit"))
                .thenExecute(()->{
                    h.assertTrue(trapped || r.distanceToSqr(start.getBottomCenter())>=4,"exited without attempting physical walk on clear ground");
                    h.assertTrue(r.getIdentity().townId()==null && !archive.migrants.active.containsKey(r.getUUID())
                            &&!archive.people.containsKey(r.getUUID()),"false settlement or fabricated origin");
                    h.assertTrue(!MigrationLedger.virtualize(level,r) && ticket!=null,"duplicate release after exit");
                }).thenSucceed();
    }

    private static void walk(GameTestHelper h,TownWandMode kind,boolean scholar,boolean remove){
        var level=h.getLevel();var spawn=h.absolutePos(new BlockPos(2,1,4));var air=Blocks.AIR.defaultBlockState();
        for(int x=0;x<10;x++)for(int z=-1;z<=2;z++){var q=spawn.offset(x,0,z);
            level.setBlock(q.below(),Blocks.STONE.defaultBlockState(),3);level.setBlock(q,air,3);level.setBlock(q.above(),air,3);}
        var entry=spawn.east(2);
        var town=new Town(UUID.randomUUID(),"River","o",level.dimension().location().toString(),entry.offset(0,-1,-1),spawn.offset(9,3,2));
        var venue=new TownZone(UUID.randomUUID(),"Willow Hall",spawn.east(8).below(),spawn.offset(9,-1,1));
        var plaza=new TownZone(UUID.randomUUID(),"Other Plaza",spawn.offset(3,-1,1),spawn.offset(3,2,2));
        TownSaveData.get(level).add(town);town.zonesForWrite(kind).add(venue);
        if(scholar)town.zonesForWrite(TownWandMode.PLAZA).add(plaza);
        var r=Migrants.spawn(level,town,spawn,new Migrants.Choice(null,null,MigrationLedger.Source.NO_REGION));
        h.assertTrue(r!=null && r.getIdentity().townId()==null,"did not start outside");
        if(scholar)r.getIdentity().setProfession(ProfessionType.SCHOLAR);
        var seq=h.startSequence().thenWaitUntil(()->h.assertTrue(MigrantReception.state(r).hasUUID("Zone")&&
                MigrantReception.state(r).getUUID("Zone").equals(venue.id())&&r.getIdentity().townId()==null,"no route to the real public venue"));
        if(remove)seq.thenExecute(()->{town.zonesForWrite(kind).clear();town.zonesForWrite(TownWandMode.PLAZA).add(plaza);});
        var actual=remove?plaza:venue;
        seq.thenWaitUntil(()->h.assertTrue(town.id().equals(r.getIdentity().townId()),"never reached a venue"))
                .thenExecute(()->{
                    h.assertTrue(MigrantReception.inZone(actual,r.blockPosition()),"admitted at boundary, withdrawn venue or wrong floor");
                    h.assertTrue(actual.name().equals(MigrantReception.placeName(town,actual).getString()),"custom venue name lost");
                    h.assertTrue(!ForeignVisitsData.get(level).world.migrants.active.containsKey(r.getUUID()),"double physical custody");
                    r.discard();TownMembership.disband(level,town.id());
                }).thenSucceed();
    }
    @GameTest(template="fireworkstests.room13x6x11")
    public static void housingAndHazardNeverBecomeTownFallback(GameTestHelper h){
        var l=h.getLevel();var pos=h.absolutePos(new BlockPos(3,1,3));
        var t=new Town(UUID.randomUUID(),"Target","o",l.dimension().location().toString(),pos.below(),pos.above(2));
        var r=ForeignVisits.newResident(l,pos,null);r.moveTo(pos.getBottomCenter());
        l.setBlock(pos.below(),Blocks.STONE.defaultBlockState(),3);l.setBlock(pos,Blocks.AIR.defaultBlockState(),3);l.setBlock(pos.above(),Blocks.AIR.defaultBlockState(),3);
        h.assertTrue(MigrantReception.arrived(l,r,t),"no-public-zone safe fallback lost");
        var house=new TownZone(UUID.randomUUID(),"Private",pos.below(),pos.above());
        t.zonesForWrite(TownWandMode.HOUSING).add(house);h.assertTrue(!MigrantReception.arrived(l,r,t),"private home offered as fallback");
        t.zonesForWrite(TownWandMode.HOUSING).clear();l.setBlock(pos.below(),Blocks.MAGMA_BLOCK.defaultBlockState(),3);
        h.assertTrue(!MigrantReception.arrived(l,r,t),"dangerous floor accepted");
        l.setBlock(pos.below(),Blocks.STONE.defaultBlockState(),3);
        var upper=new TownZone(UUID.randomUUID(),"Upstairs",pos.above(2),pos.above(3));t.zonesForWrite(TownWandMode.WORK).add(upper);
        MigrantReception.select(r,t,new MigrantReception.Route(upper,pos.above(2),null));
        h.assertTrue(!MigrantReception.arrived(l,r,t)&&MigrantReception.arrivedZone(l,r,t)==null,"wrong floor counted as reception");
        h.succeed();
    }
}