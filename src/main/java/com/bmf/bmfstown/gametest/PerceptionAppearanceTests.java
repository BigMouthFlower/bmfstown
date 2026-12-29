package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.town.BuildingPerception;
import com.bmf.bmfstown.town.PerceptionAppearance;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.*;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PerceptionAppearanceTests {
    private static final String TEMPLATE="buildingtests.void13x14x11";
    private static BuildingPerception.SurfaceCell cell(int x,int y,int z,int top){
        return new BuildingPerception.SurfaceCell(null,new BlockPos(x,y,z),new BlockPos(x,top,z));
    }
    @GameTest(template=TEMPLATE)
    public static void courtyardAndUpperFloorRemainDistinct(GameTestHelper h){
        List<BuildingPerception.SurfaceCell> c=new ArrayList<>();
        for(int x=-2;x<=0;x++) for(int z=40;z<43;z++) if(x!=-1 || z!=41) c.add(cell(x,5,z,9));
        c.add(cell(-2,10,41,14)); c.add(c.getFirst());
        var s=PerceptionAppearance.analyze(c);
        h.assertTrue(s.footprint()==8 && s.layers()==2 && s.perimeter()==16 && s.height()==10 && s.roofRelief()==5,"Ring hole or upper level lost");
        h.assertTrue(s.mirrorX()==1 && s.mirrorZ()==1,"Symmetric footprint should remain symmetric despite roof asymmetry");
        var north=s.profiles().get(PerceptionAppearance.Facing.NORTH).getFirst();
        var south=s.profiles().get(PerceptionAppearance.Facing.SOUTH).getFirst();
        h.assertTrue(north.coordinate()==-2 && north.frontDepth()==40 && south.frontDepth()==42 && north.frontRoofY()==9 && north.topY()==14,"Occluded height must not replace nearest edge height");
        var before=PerceptionAppearance.analyze(List.of(cell(0,0,0,4),cell(1,0,0,4),cell(1,0,1,4)));
        var after=PerceptionAppearance.analyze(List.of(cell(20,5,20,9),cell(20,5,21,9),cell(19,5,21,9)));
        h.assertTrue(before.mirrorX()<1 && before.mirrorX()==after.mirrorZ() && before.perimeter()==after.perimeter(),"Asymmetric mirrored IoU or quarter-turn invariance failed");
        h.succeed();
    }
    @GameTest(template=TEMPLATE)
    public static void sparseProjectionsDoNotBridgeUnknownTerrain(GameTestHelper h){
        var near=cell(-900000,2,0,5); var far=cell(900000,2,0,5);
        var s=PerceptionAppearance.analyze(Arrays.asList(near,far,null,new BuildingPerception.SurfaceCell(null,near.floor(),far.roof())));
        var bins=s.profiles().get(PerceptionAppearance.Facing.NORTH);
        h.assertTrue(s.footprint()==2 && s.perimeter()==8 && bins.size()==2 && bins.getLast().coordinate()-bins.getFirst().coordinate()==1800000,"Unknown gap filled or malformed survey accepted");
        h.succeed();
    }
    @GameTest(template=TEMPLATE)
    public static void samplesRetainCoverageAndOnlyCompareCommonBlocks(GameTestHelper h){
        var a=cell(2,2,2,5); var b=cell(2,5,2,8); var c=List.of(a,a,b);
        var old=new PerceptionAppearance.Material("minecraft:stone",-1);
        var next=new PerceptionAppearance.Material("minecraft:obsidian",0);
        var palette=PerceptionAppearance.palette(c,Map.of(a.roof(),next,b.roof(),old,BlockPos.ZERO,next));
        h.assertTrue(palette.possible()==3 && palette.known()==2 && palette.colors().equals(Map.of(0,1)) && palette.materials().size()==2,"Coverage, unknown colour or duplicate floor/ceiling double counted");
        h.assertTrue(PerceptionAppearance.palette(c,null).known()==0,"Absent samples must remain unobserved");
        var d=PerceptionAppearance.compare(Map.of(a.floor(),old,a.roof(),old),Map.of(a.floor(),next,b.roof(),next));
        h.assertTrue(d.comparable()==1 && d.different()==1 && d.lostObservation()==1 && d.newObservation()==1,"Loading changes confused with material changes");
        h.succeed();
    }

    @GameTest(template=TEMPLATE)
    public static void elevationChangesDoNotInventConstruction(GameTestHelper h){
        // Coordinate and floor Y both matter; changing floor level isn't a ceiling adjustment.
        var a=List.of(cell(0,2,0,160),cell(1,2,0,160),cell(2,2,0,160),cell(3,2,0,160),
                cell(4,2,0,160),cell(5,2,0,160),cell(5,2,0,158),cell(5,2,0,160));
        var b=List.of(cell(0,2,0,160),cell(1,2,0,162),cell(2,2,0,159),cell(3,3,0,160),
                cell(5,2,0,158),cell(7,1,0,10),cell(7,1,0,12));
        var d=PerceptionAppearance.compareGeometry(a,b);
        h.assertTrue(d.comparable()==3 && d.unchanged()==1 && d.raised()==1 && d.lowered()==1,
                "Three co-observed floors: constant high ceiling, raised and lowered");
        h.assertTrue(d.newlyObserved()==1 && d.noLongerObserved()==2 && d.ambiguous()==2,
                "Different floor, missing samples, and conflicting measurements must remain distinct");
        var reverse=PerceptionAppearance.compareGeometry(b,a);
        h.assertTrue(reverse.newlyObserved()==d.noLongerObserved() && reverse.noLongerObserved()==d.newlyObserved()
                && reverse.raised()==d.lowered() && reverse.lowered()==d.raised(),"Reverse observation comparison");
        h.succeed();
    }

    @GameTest(template=TEMPLATE)
    public static void directionalReliefOnlyUsesSameFloorNeighbours(GameTestHelper h){
        var c=List.of(cell(-1,0,0,4),cell(0,0,0,7),cell(1,0,0,6),cell(-1,0,1,4),
                cell(0,0,1,6),cell(0,0,1,5),cell(0,3,0,9),cell(1,3,0,9),cell(1,3,0,9));
        var slope=PerceptionAppearance.relief(c); var east=slope.east(); var south=slope.south();
        h.assertTrue(east.pairs()==3 && east.rise()==1 && east.fall()==1 && east.flat()==1 && east.maxStep()==3
                && east.sumAbs()==4,"Plus-X only, no double counting, no cross-storey pairing");
        h.assertTrue(south.pairs()==1 && south.flat()==1 && south.maxStep()==0 && slope.ambiguous()==1,
                "Conflicting top for one column must not count; westmost flat pair remains");
        h.succeed();
    }

}
