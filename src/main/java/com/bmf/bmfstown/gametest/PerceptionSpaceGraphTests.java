package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.town.BuildingPerception.SurfaceCell;
import com.bmf.bmfstown.town.PerceptionSpaceGraph;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import java.util.*;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PerceptionSpaceGraphTests {
    private static final String VOID="buildingtests.void13x14x11";
    static void rect(List<SurfaceCell> a,int x1,int x2,int z1,int z2,int y,int head){
        for(int x=x1;x<=x2;x++)for(int z=z1;z<=z2;z++){
            var p=new BlockPos(x,y,z);a.add(new SurfaceCell(new UUID(0,1),p,p.above(head)));
        }
    }
    @GameTest(template=VOID)
    public static void bendsRetainWalkableConnectorsButGapsDoNot(GameTestHelper h){
        List<SurfaceCell>a=new ArrayList<>();
        rect(a,0,4,0,4,0,4);rect(a,14,18,6,10,0,4);
        rect(a,5,9,2,2,0,4);rect(a,9,9,3,8,0,4);rect(a,10,13,8,8,0,4);
        var s=PerceptionSpaceGraph.analyze(a);
        h.assertTrue(s.rooms().size()==3 && s.links().size()==2,"two turns join two broad rooms via a separate connector");
        h.assertTrue(s.roomAt(new BlockPos(9,0,6)).kind()==PerceptionSpaceGraph.Kind.CONNECTOR,"bend belongs to the connector");
        Collections.reverse(a);h.assertTrue(s.equals(PerceptionSpaceGraph.analyze(a)),"input iteration cannot change graph identities or evidence");
        a.removeIf(c->c.floor().equals(new BlockPos(9,0,5)));
        var broken=PerceptionSpaceGraph.analyze(a);
        h.assertTrue(broken.rooms().size()==2 && broken.links().isEmpty(),"one block gap cannot be papered over");
        h.succeed();
    }
    @GameTest(template=VOID)
    public static void narrowBuildingAndStackAreNotLostOrFalselyConnected(GameTestHelper h){
        var a=new ArrayList<SurfaceCell>();
        rect(a,0,1,0,8,0,4);rect(a,0,1,0,8,5,4);
        var s=PerceptionSpaceGraph.analyze(a);
        h.assertTrue(s.rooms().size()==2 && s.rooms().stream().allMatch(r->r.kind()==PerceptionSpaceGraph.Kind.NARROW_SPACE),"two-block-wide buildings survive the opening");
        h.assertTrue(s.links().isEmpty() && s.stacks().size()==1 && s.stacks().getFirst().overlappingColumns()==18,"overlap is not a staircase");
        rect(a,2,2,8,8,1,4);
        var stepped=PerceptionSpaceGraph.analyze(a);h.assertTrue(stepped.links().stream().anyMatch(e->e.kind()==PerceptionSpaceGraph.Contact.STEP),"one-block rise with common headroom");
        a.removeIf(c->c.floor().equals(new BlockPos(1,0,8)));rect(a,1,1,8,8,0,3);
        h.assertTrue(PerceptionSpaceGraph.analyze(a).links().isEmpty(),"low lintel over a step fails the common headroom check");h.succeed();
    }
    @GameTest(template=VOID)
    public static void widerBentConnectorDoesNotReplaceBuildingIdentity(GameTestHelper h) {
        var a=new ArrayList<SurfaceCell>();
        rect(a,0,7,0,7,0,5); rect(a,20,27,8,15,0,5);
        rect(a,8,11,1,3,0,5); rect(a,12,14,1,11,0,5); rect(a,15,19,9,11,0,5);
        var graph=PerceptionSpaceGraph.analyze(a);
        h.assertTrue(graph.rooms().size()==3 && graph.links().size()==2,"two thick cores retain the three-wide bent connector");
        h.assertTrue(graph.roomAt(new BlockPos(13,0,6)).kind()==PerceptionSpaceGraph.Kind.CONNECTOR,"turn retains a connection surface");
        h.assertTrue(graph.owners().size()==a.size(),"no sampled floor disappears when the connector becomes a separate region");
        h.succeed();
    }

}
