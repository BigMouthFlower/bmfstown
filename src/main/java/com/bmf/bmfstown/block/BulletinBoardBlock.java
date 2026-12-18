package com.bmf.bmfstown.block;

import com.bmf.bmfstown.network.ChroniclePackets;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.town.WandererState;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.neoforge.network.PacketDistributor;

import javax.annotation.Nullable;

/** 镇公告栏。没有独立档案或选镇状态；始终以方块所在领地为准。 */
public class BulletinBoardBlock extends HorizontalDirectionalBlock {
    public static final MapCodec<BulletinBoardBlock> CODEC = simpleCodec(BulletinBoardBlock::new);

    public BulletinBoardBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected MapCodec<BulletinBoardBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return rotate(state, mirror.getRotation(state.getValue(FACING)));
    }

    @Nullable
    public static Town resolveTown(ServerLevel level, BlockPos pos) {
        return TownSaveData.get(level).findOverlapping(level.dimension().location().toString(), pos, pos);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
            Player player, BlockHitResult hit) {
        if (level instanceof ServerLevel server && player instanceof ServerPlayer reader) {
            Town town = resolveTown(server, pos);
            if (town == null) {
                reader.displayClientMessage(Component.translatable("bulletin.bmfstown.no_town"), true);
            } else if (!ChroniclePackets.canRead(reader, town)) {
                reader.displayClientMessage(Component.translatable("gui.bmfstown.chronicle.denied"), true);
            } else if (reader.isShiftKeyDown()) {
                var switches = WandererState.get(server);
                boolean enabled = !switches.isEnabled(town.id());
                switches.setEnabled(town.id(), enabled);
                reader.displayClientMessage(Component.translatable(enabled
                        ? "msg.bmfstown.wanderers.toggle_on" : "msg.bmfstown.wanderers.toggle_off"), false);
            } else {
                PacketDistributor.sendToPlayer(reader, new ChroniclePackets.OpenBoard(pos, town.id(), town.name()));
                server.playSound(null, pos, SoundEvents.BOOK_PAGE_TURN, SoundSource.BLOCKS, 0.8F, 1.0F);
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
