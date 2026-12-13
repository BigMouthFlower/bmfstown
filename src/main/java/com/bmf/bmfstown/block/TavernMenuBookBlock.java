package com.bmf.bmfstown.block;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;

/** 平放的酒吧菜单书，书页朝向放置者。 */
public final class TavernMenuBookBlock extends TavernMenuBlock {

    public static final MapCodec<TavernMenuBookBlock> CODEC = simpleCodec(TavernMenuBookBlock::new);
    private static final VoxelShape NORTH_SOUTH = box(1, 0, 3, 15, 2, 13);
    private static final VoxelShape EAST_WEST = box(3, 0, 1, 13, 2, 15);

    public TavernMenuBookBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected MapCodec<TavernMenuBookBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        if (context.getClickedFace() != Direction.UP) {
            return null;
        }
        BlockState book = defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
        return book.canSurvive(context.getLevel(), context.getClickedPos()) ? book : null;
    }

    @Override
    protected Direction supportSide(BlockState state) {
        return Direction.DOWN;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return state.getValue(FACING).getAxis() == Direction.Axis.X ? EAST_WEST : NORTH_SOUTH;
    }
}
