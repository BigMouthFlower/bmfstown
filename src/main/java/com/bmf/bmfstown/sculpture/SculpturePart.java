package com.bmf.bmfstown.sculpture;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.*;
import net.minecraft.world.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.*;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.*;
import net.minecraft.world.phys.shapes.*;
import java.util.function.BiConsumer;

/** Thin, persisted hit targets. All material, motif and drops belong to the single base. */
public final class SculpturePart extends HorizontalDirectionalBlock {
    public static final IntegerProperty CELL=IntegerProperty.create("cell",1,11);
    private static final MapCodec<SculpturePart> CODEC=simpleCodec(SculpturePart::new);
    public SculpturePart(Properties properties){super(properties);registerDefaultState(stateDefinition.any().setValue(FACING,Direction.NORTH)
        .setValue(CELL,1).setValue(SculptureForm.FORM,SculptureForm.RESIDENT));}
    @Override protected MapCodec<SculpturePart> codec(){return CODEC;}
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState>b){b.add(CELL,FACING,SculptureForm.FORM);}
    @Override protected RenderShape getRenderShape(BlockState s){return RenderShape.INVISIBLE;}
    @Override protected VoxelShape getShape(BlockState s,BlockGetter l,BlockPos p,CollisionContext c){
        var f=s.getValue(SculptureForm.FORM);int i=s.getValue(CELL);return i<f.height*4?f.shape(s.getValue(FACING),i):Shapes.empty();
    }
    static BlockPos base(BlockPos p,BlockState s){int i=s.getValue(CELL);return p.offset(-SculptureForm.dx(i),-SculptureForm.dy(i),-SculptureForm.dz(i));}
    private static boolean owns(BlockState part,BlockState anchor){return anchor.is(SculptureBlocks.BLOCK.get())
        &&part.getValue(SculptureForm.FORM)==anchor.getValue(SculptureForm.FORM)&&part.getValue(FACING)==anchor.getValue(FACING);}
    @Override public boolean onDestroyedByPlayer(BlockState state,Level l,BlockPos pos,Player who,boolean harvest,net.minecraft.world.level.material.FluidState fluid){
        var a=base(pos,state);
        if(!l.hasChunkAt(a)||!l.mayInteract(who,a))return false;
        var anchor=l.getBlockState(a);var be=owns(state,anchor)?l.getBlockEntity(a):null;
        boolean removed=super.onDestroyedByPlayer(state,l,pos,who,harvest,fluid);
        if(removed && !l.isClientSide && harvest && be instanceof SculptureBlockEntity)
            Block.dropResources(anchor,l,a,be,who,who.getMainHandItem());
        return removed;
    }
    @Override public ItemStack getCloneItemStack(BlockState state,HitResult target,LevelReader l,BlockPos pos,Player who){
        var a=base(pos,state);return l.hasChunkAt(a)&&owns(state,l.getBlockState(a))&&l.getBlockEntity(a) instanceof SculptureBlockEntity be
            ?SculptureCraft.finished(be.motif()):ItemStack.EMPTY;
    }
    @Override protected void onRemove(BlockState s, Level l, BlockPos p, BlockState next, boolean moved){
        var a=base(p,s);
        if(!l.isClientSide&&!s.is(next.getBlock())&&owns(s,l.getBlockState(a)))l.removeBlock(a,false);
        super.onRemove(s,l,p,next,moved);
    }
    @Override protected java.util.List<ItemStack> getDrops(BlockState s,net.minecraft.world.level.storage.loot.LootParams.Builder context){
        // Level.destroyBlock(...,true) queries loot before removal; playerDestroy queries it after removal.
        // A harvested figure already returned its personalised item and removed the base in the player path.
        var hit=context.getOptionalParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.ORIGIN);
        if(hit==null)return java.util.List.of();
        var l=context.getLevel();var p=BlockPos.containing(hit);var a=base(p,s);
        return l.getBlockState(p)==s && owns(s,l.getBlockState(a)) && l.getBlockEntity(a) instanceof SculptureBlockEntity be
            ?java.util.List.of(SculptureCraft.finished(be.motif())):java.util.List.of();
    }
    @Override protected void onExplosionHit(BlockState s,Level l,BlockPos p,Explosion ex,BiConsumer<ItemStack,BlockPos> drop){
        var a=base(p,s);var anchor=l.getBlockState(a);
        if(owns(s,anchor))anchor.onExplosionHit(l,a,ex,drop); else super.onExplosionHit(s,l,p,ex,drop);
    }
    @Override protected InteractionResult useWithoutItem(BlockState s,Level l,BlockPos p,Player who,BlockHitResult hit){
        var a=base(p,s);return l.hasChunkAt(a)&&owns(s,l.getBlockState(a))?SculptureBlock.toggle(l,a,who):InteractionResult.PASS;
    }
}
