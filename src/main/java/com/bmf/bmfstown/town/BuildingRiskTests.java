package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.properties.*;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import java.util.*;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class BuildingRiskTests {
    private static final String ROOM="buildingtests.void13x14x11";
    @GameTest(template=ROOM,skyAccess=true)
    public static void riskGroundUsesActualSpawnRules(GameTestHelper h){
        var l=h.getLevel();var local=new BlockPos(4,2,3);var floor=h.absolutePos(local);
        h.setBlock(local.above(),Blocks.AIR);h.setBlock(local.above(2),Blocks.AIR);
        var slab=Blocks.STONE_SLAB.defaultBlockState();
        h.setBlock(local,slab.setValue(SlabBlock.TYPE,SlabType.BOTTOM));
        h.assertFalse(BuildingRiskRules.fits(l,EntityType.ZOMBIE,floor.above()),"bottom slab");
        h.setBlock(local,slab.setValue(SlabBlock.TYPE,SlabType.TOP));
        h.assertTrue(BuildingRiskRules.fits(l,EntityType.ZOMBIE,floor.above()),"top slab");
        var stairs=Blocks.STONE_STAIRS.defaultBlockState();
        h.setBlock(local,stairs.setValue(StairBlock.HALF,Half.BOTTOM));
        h.assertFalse(BuildingRiskRules.fits(l,EntityType.ZOMBIE,floor.above()),"upright stairs");
        h.setBlock(local,stairs.setValue(StairBlock.HALF,Half.TOP));
        h.assertTrue(BuildingRiskRules.fits(l,EntityType.ZOMBIE,floor.above()),"upside-down stairs");
        for(var b:List.of(Blocks.GLASS,Blocks.OAK_LEAVES,Blocks.WATER)){
            h.setBlock(local,b);h.assertFalse(BuildingRiskRules.fits(l,EntityType.ZOMBIE,floor.above()),"floor "+b);
        }
        h.setBlock(local,Blocks.STONE);h.setBlock(local.above(),Blocks.WHITE_CARPET);
        h.assertFalse(BuildingRiskRules.fits(l,EntityType.ZOMBIE,floor.above()),"carpet in feet");
        h.setBlock(local.above(),Blocks.AIR);h.setBlock(local.above(2),Blocks.STONE);
        h.assertFalse(BuildingRiskRules.fits(l,EntityType.ZOMBIE,floor.above()),"no headroom");
        h.succeed();
    }
    @GameTest(template=ROOM,skyAccess=true)
    public static void riskRodSphereHeightAndUnknown(GameTestHelper h){
        var target=new BlockPos(0,84,0);var near=target.offset(128,0,0);var far=target.offset(129,0,0);
        h.assertTrue(BuildingRiskRules.protection(target,List.of(near),p->true,p->true)==8,"128 covered");
        h.assertTrue(BuildingRiskRules.protection(target,List.of(far),p->true,p->true)==10,"129 not covered");
        h.assertTrue(BuildingRiskRules.protection(target,List.of(near.above()),p->true,p->true)==10,"vertical distance counts");
        h.assertTrue(BuildingRiskRules.protection(target,List.of(near),p->true,p->false)==10,"buried rod");
        h.assertTrue(BuildingRiskRules.protection(target,List.of(near),p->false,p->false)==0,"cannot assert uncovered when possibly valid rod unloaded");
        h.succeed();
    }
    @GameTest(template=ROOM,skyAccess=true)
    public static void riskBuriedRoofAndLiveRod(GameTestHelper h){
        var l=h.getLevel();var local=new BlockPos(4,4,4);var roof=h.absolutePos(local);
        h.setBlock(local,Blocks.STONE);h.setBlock(local.above(2),Blocks.STONE);
        var rods=new BuildingRiskRules.RodCache();
        h.assertTrue(BuildingRiskRules.lightning(l,roof,rods,false)==8,"underground or under another roof");
        var rodPos=local.offset(2,2,0);h.setBlock(rodPos,Blocks.LIGHTNING_ROD);
        h.assertTrue(BuildingRiskRules.validRod(l,h.absolutePos(rodPos)),"surface rod valid");
        h.setBlock(rodPos.above(),Blocks.GLASS);
        h.assertFalse(BuildingRiskRules.validRod(l,h.absolutePos(rodPos)),"even glass over rod breaks WORLD_SURFACE condition");
        h.succeed();
    }
    @GameTest(template=ROOM,skyAccess=true,timeoutTicks=160)
    public static void riskLiveDarkFloorThenPlayerLighting(GameTestHelper h){
        var center=new BlockPos(5,3,5);var level=h.getLevel();
        for(int x=2;x<=8;x++)for(int z=2;z<=8;z++)for(int y=2;y<=6;y++)
            h.setBlock(new BlockPos(x,y,z),x==2||x==8||z==2||z==8||y==2||y==6?Blocks.STONE:Blocks.AIR);
        var feet=h.absolutePos(center);
        // Prove the registered witness and the effect of lighting separately from worldspawn/biome selection.
        h.runAfterDelay(35,()->{
            h.assertTrue(level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK,feet)==0,"room actually dark");
            h.assertTrue(BuildingRiskRules.witness(level,EntityType.ZOMBIE,feet),"dark ordinary floor allows zombie");
            h.setBlock(center.east(),Blocks.TORCH);
        });
        h.runAfterDelay(75,()->{
            h.assertTrue(level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK,feet)>0,"torch reached sample");
            h.assertFalse(BuildingRiskRules.witness(level,EntityType.ZOMBIE,feet),"already lit floor no longer qualifies");
            h.succeed();
        });
    }
    @GameTest(template=ROOM)
    public static void riskPermanentSpawnExclusions(GameTestHelper h){
        BlockPos origin=new BlockPos(5,70,8),feet=origin.offset(25,0,0);
        var normal=net.minecraft.world.Difficulty.NORMAL;var peaceful=net.minecraft.world.Difficulty.PEACEFUL;
        h.assertFalse(BuildingRiskRules.enabledAt(peaceful,true,true,origin,feet),"peaceful");
        h.assertFalse(BuildingRiskRules.enabledAt(normal,false,true,origin,feet),"doMobSpawning off");
        h.assertFalse(BuildingRiskRules.enabledAt(normal,true,false,origin,feet),"server spawn monsters off");
        h.assertFalse(BuildingRiskRules.enabledAt(normal,true,true,origin,origin.offset(23,0,0)),"shared spawn protection");
        h.assertTrue(BuildingRiskRules.enabledAt(normal,true,true,origin,feet),"beyond world spawn protection");
        h.succeed();
    }
    @GameTest(template=ROOM,skyAccess=true,timeoutTicks=360)
    public static void riskSparseRoofFinishesPoiWorkAndFindsNearRod(GameTestHelper h){
        var l=h.getLevel();var local=new BlockPos(4,4,4);var roof=h.absolutePos(local);
        h.setBlock(local,Blocks.STONE);h.setBlock(local.above(3),Blocks.LIGHTNING_ROD);
        var target=roof.above();
        var near=new BuildingRiskRules.RodCache();var sparse=new BuildingRiskRules.RodCache();
        var worldRead=new java.util.concurrent.atomic.AtomicInteger();
        var probeReads=new java.util.concurrent.atomic.AtomicInteger();
        // Real registered POI in the target column. Do not depend on other parallel fixtures to supply an empty area.
        h.runAfterDelay(3,()->{
            h.assertTrue(near.assess(l,target,false)==0,"initially unknown");
            h.assertTrue(near.advance(l),"advances a request without a new roof sample");
            worldRead.incrementAndGet();
            h.assertTrue(near.assess(l,target,false)==8,"near live and exposed POI covers before far columns");
            h.assertTrue(sparse.assess(0,target,p->true,p->false)==0,"sparse no-rod request registered once");
        });
        for(int i=4;i<=302;i++){
            final int time=i;
            h.runAfterDelay(i,()->sparse.advance(time,c->{probeReads.incrementAndGet();return List.of();}));
        }
        h.runAfterDelay(308,()->{
            h.assertTrue(worldRead.get()==1,"near rod used one tick-service call");
            h.assertTrue(probeReads.get()==289,"one initial request completes the shared target-chunk halo exactly once");
            h.assertTrue(sparse.assess(308,target,p->true,p->false)==10,"uncovered after all relevant columns, without repeated selection");
            h.succeed();
        });
    }

    @GameTest(template=ROOM)
    public static void riskSharedNoticeLimit(GameTestHelper h){
        var a=UUID.randomUUID();var b=UUID.randomUUID();var day=new TownBuildingHazards.Day(4);
        h.assertTrue(day.record(4,a,1),"first");
        h.assertFalse(day.record(4,a,1),"second resident same place/kind");
        h.assertTrue(day.record(4,a,2),"another kind can be reported");
        h.assertFalse(day.record(4,b,1),"whole town limit two");
        h.assertTrue(day.record(5,b,1),"new day");
        h.assertFalse(day.record(4,b,2),"clock rollback cannot duplicate");
        h.succeed();
    }
}