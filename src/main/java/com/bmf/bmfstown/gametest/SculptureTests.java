package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.sculpture.*;
import com.bmf.bmfstown.material.MasonMaterials;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.*;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SculptureTests {
    @GameTest(template="salvagetests.empty3x3x3")
    public static void familyCoverageAndInvalidInputs(GameTestHelper h) {
        for(Item item: BuiltInRegistries.ITEM){
            ItemStack s=new ItemStack(item);
            if(MasonMaterials.familyOf(s)!=null&&!SculptureCraft.supports(s))
                throw new GameTestAssertException("Missing mason stone: "+item);
        }
        ItemStack stone=new ItemStack(Items.CALCITE,3);
        ItemStack sketch=SculptureCraft.example(stone,"minecraft:cow");
        if(stone.getCount()!=3 || sketch.getCount()!=1 || !SculptureCraft.marked(sketch) ||
                !SculptureCraft.result(sketch).is(SculptureBlocks.ITEM.get()) ||
                !SculptureCraft.result(stone).isEmpty() ||
                !SculptureCraft.example(stone,"minecraft:player").isEmpty() ||
                SculptureCraft.supports(new ItemStack(Items.CHEST)))throw new GameTestAssertException("Sketch eligibility");
        CustomData.update(DataComponents.CUSTOM_DATA,sketch,t->t.getCompound("SculptureSketch").putString("Material","minecraft:diamond_block"));
        if(!SculptureCraft.result(sketch).isEmpty())throw new GameTestAssertException("Inconsistent material was accepted");
        h.succeed();
    }
    @GameTest(template="salvagetests.empty3x3x3")
    public static void placedCarvingRetainsMotif(GameTestHelper h){
        var l=h.getLevel();var p=h.absolutePos(new BlockPos(1,1,1));var b=SculptureBlocks.BLOCK.get();
        var state=b.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING,net.minecraft.core.Direction.WEST);
        ItemStack carved=SculptureCraft.result(SculptureCraft.example(new ItemStack(Items.BASALT),"minecraft:chicken"));
        l.setBlockAndUpdate(p,state);b.setPlacedBy(l,p,state,null,carved);
        SculptureBlockEntity be=(SculptureBlockEntity)l.getBlockEntity(p);
        if(be==null||!be.subject().equals("minecraft:chicken")||!be.material().is(Blocks.BASALT)||!be.relief())
            throw new GameTestAssertException("Placement lost sculpture state");
        var clone=new SculptureBlockEntity(p,state);
        clone.loadWithComponents(be.saveWithoutMetadata(l.registryAccess()),l.registryAccess());
        if(!clone.motif().equals(be.motif())||clone.getBlockState().getValue(HorizontalDirectionalBlock.FACING)!=net.minecraft.core.Direction.WEST)
            throw new GameTestAssertException("Reload lost sculpture data");
        h.succeed();
    }
    @GameTest(template="salvagetests.empty3x3x3")
    public static void lifeSizeFootprintAndSingleRecovery(GameTestHelper h) {
        var l=h.getLevel();var p=h.absolutePos(new BlockPos(0,1,0));
        var carved=SculptureCraft.result(SculptureCraft.example(new ItemStack(Items.DEEPSLATE),"bmfstown:resident"));
        var maker=java.util.UUID.randomUUID();
        if(carved.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag().getCompound("Sculpture").hasUUID("Author"))h.fail("A preview inferred a maker");
        SculptureCraft.signCompletion(carved,maker);
        SculptureCraft.signCompletion(carved,java.util.UUID.randomUUID());
        if(!maker.equals(carved.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag().getCompound("Sculpture").getUUID("Author")))h.fail("Maker was replaced");
        var source=carved.copy();
        for(int y=0;y<3;y++)for(int x=0;x<2;x++)for(int z=0;z<2;z++)l.removeBlock(p.offset(x,y,z),false);
        var ceiling=p.offset(1,2,1);l.setBlockAndUpdate(ceiling,Blocks.QUARTZ_BLOCK.defaultBlockState());
        var ctx=new net.minecraft.world.item.context.DirectionalPlaceContext(l,p,net.minecraft.core.Direction.SOUTH,carved,net.minecraft.core.Direction.UP);
        if(SculptureBlocks.ITEM.get().place(ctx).consumesAction()||!l.getBlockState(ceiling).is(Blocks.QUARTZ_BLOCK)||carved.isEmpty()||!l.getBlockState(p).isAir())
            h.fail("Blocked upper space changed a building, consumed the item, or left a base");
        l.removeBlock(ceiling,false);
        var side=p.east();l.setBlockAndUpdate(side,Blocks.BRICKS.defaultBlockState());
        if(SculptureBlocks.ITEM.get().place(ctx).consumesAction()||!l.getBlockState(side).is(Blocks.BRICKS))h.fail("Side obstruction overwritten");
        l.removeBlock(side,false);
        if(!SculptureBlocks.ITEM.get().place(ctx).consumesAction())h.fail("Full-size placement failed");
        var root=l.getBlockState(p);
        if(root.getValue(SculptureForm.FORM)!=SculptureForm.RESIDENT||root.getValue(HorizontalDirectionalBlock.FACING)!=net.minecraft.core.Direction.NORTH)
            h.fail("Wrong orientation or plinth size");
        for(int i=1;i<12;i++) {
            var v=l.getBlockState(p.offset(SculptureForm.dx(i),SculptureForm.dy(i),SculptureForm.dz(i)));
            if(!v.is(SculptureBlocks.PART.get())||v.getValue(SculpturePart.CELL)!=i)h.fail("Missing reserved cell "+i);
        }
        var head=l.getBlockState(ceiling);
        double top=head.getShape(l,ceiling).max(net.minecraft.core.Direction.Axis.Y)+2;
        if(top-6/16.0<1.8||head.getCollisionShape(l,ceiling).isEmpty())h.fail("Figure does not reach player height above plinth");
        var who=h.makeMockPlayer(net.minecraft.world.level.GameType.SURVIVAL);
        var area=new net.minecraft.world.phys.AABB(p).inflate(3);
        var kind=net.minecraft.world.entity.item.ItemEntity.class;
        long before=l.getEntitiesOfClass(kind,area,e->ItemStack.isSameItemSameComponents(e.getItem(),source)).size();
        if(!head.onDestroyedByPlayer(l,ceiling,who,true,l.getFluidState(ceiling)))h.fail("Could not mine the figure's top");
        if(l.getEntitiesOfClass(kind,area,e->ItemStack.isSameItemSameComponents(e.getItem(),source)).size()!=before+1)h.fail("Breaking top did not recover exactly one original carving");
        for(int i=0;i<12;i++)if(!l.getBlockState(p.offset(SculptureForm.dx(i),SculptureForm.dy(i),SculptureForm.dz(i))).isAir())h.fail("Orphan after mining");
        h.succeed();
    }
    private SculptureTests(){}
}
