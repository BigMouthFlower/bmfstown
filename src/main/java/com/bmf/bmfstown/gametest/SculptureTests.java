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
        var ceiling=p.above();l.setBlockAndUpdate(ceiling,Blocks.QUARTZ_BLOCK.defaultBlockState());
        var ctx=new net.minecraft.world.item.context.DirectionalPlaceContext(l,p,net.minecraft.core.Direction.SOUTH,carved,net.minecraft.core.Direction.UP);
        if(SculptureBlocks.ITEM.get().place(ctx).consumesAction()||!l.getBlockState(ceiling).is(Blocks.QUARTZ_BLOCK)||carved.isEmpty()||!l.getBlockState(p).isAir())
            h.fail("Blocked upper space changed a building, consumed the item, or left a base");
        l.removeBlock(ceiling,false);
        var side=p.east();l.setBlockAndUpdate(side,Blocks.BRICKS.defaultBlockState());

        if(!SculptureBlocks.ITEM.get().place(ctx).consumesAction())h.fail("Full-size placement failed");
        var root=l.getBlockState(p);
        if(root.getValue(SculptureForm.FORM)!=SculptureForm.FIGURE||root.getValue(HorizontalDirectionalBlock.FACING)!=net.minecraft.core.Direction.NORTH)
            h.fail("Wrong orientation or plinth size");
        if(!l.getBlockState(side).is(Blocks.BRICKS))h.fail("Adjacent building overwritten");
        for(int i=4;i<=4;i+=4) {
            var v=l.getBlockState(p.offset(SculptureForm.dx(i),SculptureForm.dy(i),SculptureForm.dz(i)));
            if(!v.is(SculptureBlocks.PART.get())||v.getValue(SculpturePart.CELL)!=i)h.fail("Missing reserved cell "+i);
        }
        var head=l.getBlockState(ceiling);
        double top=head.getShape(l,ceiling).max(net.minecraft.core.Direction.Axis.Y)+1;
        if(top<1.85||head.getCollisionShape(l,ceiling).isEmpty())h.fail("Figure does not reach player height above plinth");
        var who=h.makeMockPlayer(net.minecraft.world.level.GameType.SURVIVAL);
        var area=new net.minecraft.world.phys.AABB(p).inflate(3);
        var kind=net.minecraft.world.entity.item.ItemEntity.class;
        long before=l.getEntitiesOfClass(kind,area,e->ItemStack.isSameItemSameComponents(e.getItem(),source)).size();
        if(!head.onDestroyedByPlayer(l,ceiling,who,true,l.getFluidState(ceiling)))h.fail("Could not mine the figure's top");
        if(l.getEntitiesOfClass(kind,area,e->ItemStack.isSameItemSameComponents(e.getItem(),source)).size()!=before+1)h.fail("Breaking top did not recover exactly one original carving");
        for(int i=0;i<=4;i+=4)if(!l.getBlockState(p.offset(SculptureForm.dx(i),SculptureForm.dy(i),SculptureForm.dz(i))).isAir())h.fail("Orphan after mining");
        h.succeed();
    }
    @GameTest(template="salvagetests.empty3x3x3")
    public static void previousWideCarvingReturnsOnceAsColumn(GameTestHelper h){
        var l=h.getLevel();var p=h.absolutePos(new BlockPos(0,1,0));var block=SculptureBlocks.BLOCK.get();
        var old=block.defaultBlockState().setValue(SculptureForm.FORM,SculptureForm.RESIDENT);
        var stone=SculptureCraft.result(SculptureCraft.example(new ItemStack(Items.GRANITE),"bmfstown:resident"));
        var maker=java.util.UUID.randomUUID();SculptureCraft.signCompletion(stone,maker);
        l.setBlockAndUpdate(p,old);block.setPlacedBy(l,p,old,null,stone);
        var upper=p.offset(1,2,1);var part=l.getBlockState(upper);
        h.assertTrue(part.is(SculptureBlocks.PART.get())&&part.getValue(SculpturePart.CELL)==11,"wide save still has its original parts");
        h.assertTrue(part.onDestroyedByPlayer(l,upper,h.makeMockPlayer(net.minecraft.world.level.GameType.SURVIVAL),true,l.getFluidState(upper)),"old upper corner harvest");
        var drops=l.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,new net.minecraft.world.phys.AABB(p).inflate(3),e->ItemStack.matches(e.getItem(),stone));
        h.assertTrue(drops.size()==1,"old volume produces one signed original");
        for(int i=0;i<12;i++)h.assertTrue(l.getBlockState(p.offset(SculptureForm.dx(i),SculptureForm.dy(i),SculptureForm.dz(i))).isAir(),"old volume released");
        var ctx=new net.minecraft.world.item.context.DirectionalPlaceContext(l,p,net.minecraft.core.Direction.SOUTH,drops.get(0).getItem().copy(),net.minecraft.core.Direction.UP);
        drops.get(0).discard();
        h.assertTrue(block.getStateForPlacement(ctx).getValue(SculptureForm.FORM)==SculptureForm.FIGURE,"re-placed historic item adopts the new footprint");
        h.succeed();
    }
    @GameTest(template="fireworkstests.room13x6x11")
    public static void visibleGearIsFrozenAppearanceOnly(GameTestHelper h){
        var who=h.spawn(com.bmf.bmfstown.ModEntities.RESIDENT.get(),new BlockPos(3,1,3));who.setNoAi(true);
        var chest=new ItemStack(Items.DIAMOND_CHESTPLATE);chest.setDamageValue(80);var expected=chest.copy();
        who.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST,chest);
        who.setLeftHanded(true);
        who.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD,new ItemStack(Items.IRON_HELMET));
        who.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND,new ItemStack(Items.IRON_SWORD));
        who.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND,new ItemStack(Items.SHIELD));
        com.bmf.bmfstown.entity.ArmorVisibility.set(who,1);
        var sample=SculptureCraft.example(new ItemStack(Items.ANDESITE),"bmfstown:resident");
        CustomData.update(DataComponents.CUSTOM_DATA,sample,t->SculptureCraft.captureEquipment(t.getCompound("SculptureSketch"),who));
        h.assertTrue(ItemStack.matches(expected,who.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST)),"sketch must not damage or copy equipment");
        who.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST,ItemStack.EMPTY);
        var output=SculptureCraft.result(sample);
        var gear=output.get(DataComponents.CUSTOM_DATA).copyTag().getCompound("Sculpture").getCompound("CarvedGear");
        h.assertTrue(gear.getString("chest").equals("minecraft:diamond_chestplate")&&!gear.contains("head")
            &&gear.getString("offhand").equals("minecraft:shield")&&gear.getString("mainhand").equals("minecraft:iron_sword"),"hidden slot, changed wearer and both visible hands");
        for(String k:gear.getAllKeys())h.assertTrue(gear.contains(k,net.minecraft.nbt.Tag.TAG_STRING),"never store recoverable equipment");
        var at=h.absolutePos(new BlockPos(1,1,1));var b=SculptureBlocks.BLOCK.get();var state=b.defaultBlockState().setValue(SculptureForm.FORM,SculptureForm.FIGURE);
        h.getLevel().setBlockAndUpdate(at,state);b.setPlacedBy(h.getLevel(),at,state,null,output);
        var be=(SculptureBlockEntity)h.getLevel().getBlockEntity(at);var reloaded=new SculptureBlockEntity(at,state);
        reloaded.loadWithComponents(be.saveWithoutMetadata(h.getLevel().registryAccess()),h.getLevel().registryAccess());
        h.assertTrue(be.motif().equals(reloaded.motif())&&reloaded.gear("offhand").equals("minecraft:shield")&&reloaded.leftHanded(),"frozen appearance lost on reload");
        h.succeed();
    }
    private SculptureTests(){}
}
