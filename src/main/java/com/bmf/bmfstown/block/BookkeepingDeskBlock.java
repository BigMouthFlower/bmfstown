package com.bmf.bmfstown.block;

import com.bmf.bmfstown.network.BookkeepingDesk;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/** In-territory service point. No extra inventory or persistent binding. */
public final class BookkeepingDeskBlock extends Block {
    public static final MapCodec<BookkeepingDeskBlock> CODEC = simpleCodec(BookkeepingDeskBlock::new);

    public BookkeepingDeskBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<BookkeepingDeskBlock> codec() {
        return CODEC;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
            Player player, BlockHitResult hit) {
        if (player instanceof ServerPlayer serverPlayer) {
            BookkeepingDesk.use(serverPlayer, pos);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
        if (level instanceof ServerLevel server && !next.is(this)) {
            BookkeepingDesk.invalidate(server, pos);
        }
        super.onRemove(state, level, pos, next, moving);
    }
}
