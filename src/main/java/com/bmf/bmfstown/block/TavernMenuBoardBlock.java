package com.bmf.bmfstown.block;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;

/** 挂墙菜单板。保留旧 ID；无状态的旧方块仍为独立整块，拆下后按新规则挂墙。 */
public final class TavernMenuBoardBlock extends TavernMenuBlock {

    public static final MapCodec<TavernMenuBoardBlock> CODEC = simpleCodec(TavernMenuBoardBlock::new);
    public static final BooleanProperty LEGACY = BooleanProperty.create("legacy");
    private static final VoxelShape NORTH = box(1, 1, 14, 15, 15, 16);
    private static final VoxelShape SOUTH = box(1, 1, 0, 15, 15, 2);
    private static final VoxelShape WEST = box(14, 1, 1, 16, 15, 15);
    private static final VoxelShape EAST = box(0, 1, 1, 2, 15, 15);

    public TavernMenuBoardBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH).setValue(LEGACY, true));
    }

    @Override
    protected MapCodec<TavernMenuBoardBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, LEGACY);
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction front = context.getClickedFace();
        if (!front.getAxis().isHorizontal()) {
            return null;
        }
        BlockState wall = defaultBlockState().setValue(LEGACY, false).setValue(FACING, front);
        return wall.canSurvive(context.getLevel(), context.getClickedPos()) ? wall : null;
    }

    @Nullable
    @Override
    protected Direction supportSide(BlockState state) {
        return state.getValue(LEGACY) ? null : state.getValue(FACING).getOpposite();
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (state.getValue(LEGACY)) {
            return net.minecraft.world.phys.shapes.Shapes.block();
        }
        return switch (state.getValue(FACING)) {
            case NORTH -> NORTH;
            case SOUTH -> SOUTH;
            case WEST -> WEST;
            case EAST -> EAST;
            default -> throw new IllegalStateException("Non-horizontal menu board");
        };
    }
}
