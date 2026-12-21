package com.bmf.bmfstown.sculpture;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.*;
import net.minecraft.world.*;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.*;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.*;
import net.minecraft.world.phys.shapes.*;
import java.util.List;
import javax.annotation.Nullable;

public final class SculptureBlock extends HorizontalDirectionalBlock implements EntityBlock {
    private static final MapCodec<SculptureBlock> CODEC=simpleCodec(SculptureBlock::new);
    public SculptureBlock(Properties p){super(p);registerDefaultState(stateDefinition.any().setValue(FACING,Direction.NORTH).setValue(SculptureForm.FORM,SculptureForm.LEGACY));}
    @Override protected MapCodec<SculptureBlock> codec(){return CODEC;}
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> b){b.add(FACING,SculptureForm.FORM);}
    @Override public BlockState getStateForPlacement(BlockPlaceContext c){
        var l=c.getLevel();var p=c.getClickedPos();var who=c.getPlayer();var face=c.getHorizontalDirection().getOpposite();
        var form=SculptureForm.of(SculptureCraft.motif(c.getItemInHand(),"Sculpture").getString("Subject"));
        for(int i=0;i<form.height*4;i++) {
            if(!form.occupies(i))continue;
            var at=offset(p,i);
            if(l.isOutsideBuildHeight(at)||!l.getWorldBorder().isWithinBounds(at)||!l.hasChunkAt(at)
                ||(i!=0&&!l.getBlockState(at).isAir())||(who!=null&&(!l.mayInteract(who,at)||!who.mayUseItemAt(at,c.getClickedFace(),c.getItemInHand()))))return null;
            var shape=form.shape(face,i);
            if(!shape.isEmpty()&&!l.isUnobstructed(null,shape.move(at.getX(),at.getY(),at.getZ())))return null;
        }
        return defaultBlockState().setValue(FACING,face).setValue(SculptureForm.FORM,form);
    }
    static BlockPos offset(BlockPos p,int i){return p.offset(SculptureForm.dx(i),SculptureForm.dy(i),SculptureForm.dz(i));}
    @Override protected RenderShape getRenderShape(BlockState s){return RenderShape.INVISIBLE;}
    @Override protected VoxelShape getShape(BlockState s,BlockGetter w,BlockPos p,CollisionContext c){return s.getValue(SculptureForm.FORM).shape(s.getValue(FACING),0);}
    @Override public BlockEntity newBlockEntity(BlockPos p,BlockState s){return new SculptureBlockEntity(p,s);}
    @Override public void setPlacedBy(Level l,BlockPos p,BlockState s,@Nullable LivingEntity who,ItemStack item){
        super.setPlacedBy(l,p,s,who,item);
        if(l.isClientSide)return;
        if(l.getBlockEntity(p) instanceof SculptureBlockEntity be)be.setMotif(SculptureCraft.motif(item,"Sculpture"));
        var form=s.getValue(SculptureForm.FORM);if(form==SculptureForm.LEGACY)return;
        for(int i=1;i<form.height*4;i++){
            if(!form.occupies(i))continue;
            var at=offset(p,i);
            l.setBlock(at,SculptureBlocks.PART.get().defaultBlockState().setValue(SculpturePart.CELL,i)
                .setValue(SculptureForm.FORM,form).setValue(FACING,s.getValue(FACING)),Block.UPDATE_ALL);
        }
    }
    @Override protected void onRemove(BlockState s, Level l, BlockPos p, BlockState next, boolean moved) {
        if(!l.isClientSide&&!s.is(next.getBlock())&&s.getValue(SculptureForm.FORM)!=SculptureForm.LEGACY){
            var form=s.getValue(SculptureForm.FORM);
            for(int i=1;i<form.height*4;i++){
                if(!form.occupies(i))continue;
            var at=offset(p,i);
                var part=l.getBlockState(at);
                if(part.is(SculptureBlocks.PART.get())&&part.getValue(SculpturePart.CELL)==i)l.removeBlock(at,false);
            }
        }
        super.onRemove(s,l,p,next,moved);
    }
    @Override public ItemStack getCloneItemStack(BlockState state,HitResult target,LevelReader l,BlockPos pos,Player who){
        return l.getBlockEntity(pos) instanceof SculptureBlockEntity be?SculptureCraft.finished(be.motif()):new ItemStack(SculptureBlocks.ITEM.get());
    }
    @Override protected List<ItemStack> getDrops(BlockState state,LootParams.Builder ctx){
        if(ctx.getOptionalParameter(LootContextParams.BLOCK_ENTITY) instanceof SculptureBlockEntity be)return List.of(SculptureCraft.finished(be.motif()));
        return super.getDrops(state,ctx);}
    static InteractionResult toggle(Level l,BlockPos p,Player who){
        if(!who.isShiftKeyDown()||!who.getMainHandItem().isEmpty()||!who.mayBuild())return InteractionResult.PASS;
        if(!l.isClientSide && l.getBlockEntity(p) instanceof SculptureBlockEntity be)be.toggle();
        return InteractionResult.sidedSuccess(l.isClientSide);}
    @Override protected InteractionResult useWithoutItem(BlockState s,Level l,BlockPos p,Player who,BlockHitResult hit){return toggle(l,p,who);}
}
