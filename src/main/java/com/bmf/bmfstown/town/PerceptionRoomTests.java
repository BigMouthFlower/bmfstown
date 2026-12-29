package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import java.util.*;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PerceptionRoomTests {
    private static final String TEMPLATE="buildingtests.void13x14x11";
    private static Town town(GameTestHelper h) {
        return new Town(UUID.randomUUID(),"survey","survey",BuildingPerception.dimension(h.getLevel()),
                h.absolutePos(BlockPos.ZERO),h.absolutePos(new BlockPos(12,12,10)));
    }
    private static void shell(GameTestHelper h,int left,int right,int z0,int z1,boolean roof) {
        for (int x=left;x<=right;x++) for(int z=z0;z<=z1;z++) {
            h.setBlock(x,1,z,Blocks.STONE);
            if(roof) h.setBlock(x,5,z,Blocks.STONE);
            for (int y=2;y<5;y++) {
                boolean edge=x==left || x==right || z==z0 || z==z1;
                boolean opening=z==z0 && x==(left+right)/2 && y<4;
                h.setBlock(x,y,z,edge && !opening ? Blocks.STONE : Blocks.AIR);
            }
        }
    }
    private static void settle(GameTestHelper h,BuildingPerception d,Town t) {
        d.refreshBounds(t);
        var state=d.known(t);
        for(int i=0;i<400;i++) d.tickTown(h.getLevel(),t,state,1L+i);
    }
    @GameTest(template=TEMPLATE)
    public static void noDoorNoEditsTwoStoneShapesStayIndependent(GameTestHelper h) {
        Town t=town(h);
        shell(h,1,5,2,7,true); shell(h,6,10,2,7,true);
        var d=new BuildingPerception(); settle(h,d,t);
        var cells=d.surfaceCells(t.id());
        var a=h.absolutePos(new BlockPos(3,1,5)); var b=h.absolutePos(new BlockPos(8,1,5));
        var sa=cells.stream().filter(c->c.floor().equals(a)).findFirst();
        var sb=cells.stream().filter(c->c.floor().equals(b)).findFirst();
        h.assertTrue(sa.isPresent() && sb.isPresent(),"both unregistered doorless stone rooms should be recognized");
        h.assertTrue(!sa.orElseThrow().place().equals(sb.orElseThrow().place()),"separate interiors across adjoining walls");
        h.assertTrue(sa.orElseThrow().roof().equals(a.above(4)),"floor and first roof surface, not feet");
        h.assertTrue(cells.stream().noneMatch(c->c.floor().equals(a.west(2))),"wall is not interior floor");
        var space=BuildingPerception.SpaceAnalysis.analyze(cells);
        h.assertTrue(d.publishSpaceAnalysis(t.id(),cells,space) && d.currentSpaceAnalysis(t.id())==space,
                "the immutable matching snapshot publishes");
        h.assertTrue(space.nearby(a,0).stream().anyMatch(c->c.floor().equals(a)) &&
                space.nearby(a.offset(160,0,0),0).isEmpty(),"lookup checks local chunk buckets without scanning far chunks");
        // This standalone store isn't in the world's town registry; invalidate its real sampled chunk directly.
        d.known(t).rooms.invalidate(ChunkPos.asLong(a),false);
        h.assertTrue(d.surfaceCells(t.id()).stream().noneMatch(c->c.floor().equals(a)),"unload invalidates published geometry");
        h.assertTrue(d.currentSpaceAnalysis(t.id())==null && !d.publishSpaceAnalysis(t.id(),cells,space),
                "late background result must not republish a removed chunk");
        h.succeed();
    }
    @GameTest(template=TEMPLATE)
    public static void surveyedInteriorWitnessRejectsMagmaRoofLossAndBlockedClearance(GameTestHelper h) {
        Town t=town(h); shell(h,2,8,2,8,true);
        var d=new BuildingPerception(); settle(h,d,t);
        var p=h.absolutePos(new BlockPos(5,1,5));
        var cell=d.surfaceCells(t.id()).stream().filter(c->c.floor().equals(p)).findFirst().orElseThrow();
        var valid=BuildingPerception.interiorWitness(h.getLevel(),t,cell);
        h.assertTrue(valid!=null && valid.stand().equals(p.above()) && valid.feature().equals(p.above(4)),
                "must reuse strictly surveyed floor, live safe standing and visible ceiling");
        h.setBlock(5,1,5,Blocks.MAGMA_BLOCK);
        h.assertTrue(BuildingPerception.interiorWitness(h.getLevel(),t,cell)==null,"refuse hazardous support");
        h.setBlock(5,1,5,Blocks.STONE); h.setBlock(5,2,5,Blocks.STONE);
        h.assertTrue(BuildingPerception.interiorWitness(h.getLevel(),t,cell)==null,"refuse obstructed standing");
        h.setBlock(5,2,5,Blocks.AIR); h.setBlock(5,5,5,Blocks.AIR);
        h.assertTrue(BuildingPerception.interiorWitness(h.getLevel(),t,cell)==null,"refuse missing ceiling even if old sample remains");
        h.succeed();
    }

    @GameTest(template=TEMPLATE)
    public static void roofRemovalReclassifiesAndLeafCoverIsNotArchitecture(GameTestHelper h) {
        Town t=town(h); shell(h,2,8,2,8,true);
        var d=new BuildingPerception(); settle(h,d,t);
        var p=h.absolutePos(new BlockPos(5,1,5));
        h.assertTrue(d.surfaceCells(t.id()).stream().anyMatch(c->c.floor().equals(p)),"positive control");
        for(int x=2;x<=8;x++) for(int z=2;z<=8;z++) {
            h.setBlock(x,5,z,Blocks.OAK_LEAVES);
            var q=h.absolutePos(new BlockPos(x,5,z));
            d.apply(h.getLevel(),t,q,Blocks.STONE.defaultBlockState(),Blocks.OAK_LEAVES.defaultBlockState(),410,1);
        }
        h.assertTrue(d.surfaceCells(t.id()).stream().noneMatch(c->c.floor().equals(p)),"a changed roof must immediately lose old evidence");
        settle(h,d,t);
        h.assertTrue(d.surfaceCells(t.id()).stream().noneMatch(c->c.floor().equals(p)),"a leafy canopy is not an enclosing ceiling");
        for(int x=2;x<=8;x++) for(int z=2;z<=8;z++) h.setBlock(x,5,z,Blocks.AIR);
        var fresh=new BuildingPerception(); settle(h,fresh,t);
        h.assertTrue(fresh.surfaceCells(t.id()).stream().noneMatch(c->c.floor().equals(p)),"open field/walls have no covered room");
        h.succeed();
    }

    /** Use the real data pack template, blocks, collision states and the live survey; remove *every* door
     * before constructing the store. No registration, edit callback or artificial construction heat. */
    private static void vanillaWithoutDoors(GameTestHelper h,String path) {
        var level=h.getLevel(); var base=h.absolutePos(new BlockPos(1,1,1));
        var template=level.getStructureManager().get(net.minecraft.resources.ResourceLocation.withDefaultNamespace(path)).orElseThrow();
        var dims=template.getSize();
        h.assertTrue(dims.getX()<=12 && dims.getY()<=12 && dims.getZ()<=10,"template must fit isolated fixture");
        h.assertTrue(template.placeInWorld(level,base,base,new net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings()
                        .setIgnoreEntities(true),net.minecraft.util.RandomSource.create(19373L),2),"vanilla template placement");
        for(var q:BlockPos.betweenClosed(base,base.offset(dims.getX()-1,dims.getY()-1,dims.getZ()-1))) {
            if(level.getBlockState(q).getBlock() instanceof net.minecraft.world.level.block.DoorBlock)
                level.setBlock(q,Blocks.AIR.defaultBlockState(),2);
        }
        Town t=town(h); var d=new BuildingPerception(); settle(h,d,t);
        h.assertTrue(d.surfaceCells(t.id()).stream().anyMatch(c->c.floor().getX()>=base.getX()
                        && c.floor().getX()<base.getX()+dims.getX() && c.floor().getZ()>=base.getZ()
                        && c.floor().getZ()<base.getZ()+dims.getZ() && c.floor().getY()>=base.getY()),
                "no confirmed interior in door-removed "+path);
        h.succeed();
    }
    @GameTest(template=TEMPLATE) public static void unfurnishedDoorNotRequiredInPlains(GameTestHelper h) {
        vanillaWithoutDoors(h,"village/plains/houses/plains_small_house_1");
    }
    @GameTest(template=TEMPLATE) public static void realDesertMediumHouseWithoutDoors(GameTestHelper h) {
        vanillaWithoutDoors(h,"village/desert/houses/desert_medium_house_1");
    }
    @GameTest(template=TEMPLATE) public static void realSnowySmallHouseWithoutDoors(GameTestHelper h) {
        vanillaWithoutDoors(h,"village/snowy/houses/snowy_small_house_1");
    }

    @GameTest(template=TEMPLATE)
    public static void bothOddAndEvenTownSlotsResurveyUnannouncedChanges(GameTestHelper h) {
        shell(h,2,8,2,8,true);
        var t1=town(h); var t2=town(h);
        var d=new BuildingPerception(); d.refreshBounds(t1); d.refreshBounds(t2);
        var target=h.absolutePos(new BlockPos(5,1,5));
        for (int time=1;time<=600;time++) {
            var t=(time%2==1?t1:t2); d.tickTown(h.getLevel(),t,d.known(t),time);
        }
        for (Town t:List.of(t1,t2)) h.assertTrue(d.surfaceCells(t.id()).stream().anyMatch(c->c.floor().equals(target)),"both towns measured the roof initially");
        h.setBlock(5,5,5,Blocks.AIR); // command-like edit; no player change forwarded to either store
        for (int time=601;time<=3000;time++) {
            var t=(time%2==1?t1:t2); d.tickTown(h.getLevel(),t,d.known(t),time);
        }
        for (Town t:List.of(t1,t2)) {
            h.assertTrue(d.surfaceCells(t.id()).stream().noneMatch(c->c.floor().equals(target)),"neither odd nor even slot may starve on passive refresh");
            var r=d.known(t).rooms;
            for (int i=0;i<128 && r.busy();i++) r.tick(h.getLevel(),t);
            r.periodic(10001); h.assertTrue(!r.due(10200) && r.due(10201),"a clean town waits 200 ticks between refreshes");
        }
        h.succeed();
    }

}
