package com.bmf.bmfstown.block;

import com.bmf.bmfstown.network.ModNetworking;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.InteractionResult;
import net.minecraft.core.registries.BuiltInRegistries;

import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 酒馆菜单的两种载体。酒品清单归城镇所有，不绑定酒保，也不随物品移动：
 * 酒馆区内成员可编辑，非成员只读；区外只打印清单。拆掉所有载体仍保留配置。
 */
public abstract class TavernMenuBlock extends HorizontalDirectionalBlock {

    protected TavernMenuBlock(Properties properties) {
        super(properties);
    }

    /** 从菜单指向支撑方块。旧版独立方块没有支撑要求。 */
    @Nullable
    protected abstract Direction supportSide(BlockState state);

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        Direction side = supportSide(state);
        if (side == null) {
            return true;
        }
        BlockPos support = pos.relative(side);
        return level.getBlockState(support).isFaceSturdy(level, support, side.getOpposite());
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction from, BlockState neighbor,
            LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        if (from == supportSide(state) && !state.canSurvive(level, pos)) {
            return Blocks.AIR.defaultBlockState(); // 由原版邻居更新统一结算掉落
        }
        return super.updateShape(state, from, neighbor, level, pos, neighborPos);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
            Player player, BlockHitResult hit) {
        if (level instanceof ServerLevel serverLevel) {
            Town town = resolveTown(serverLevel, pos);
            if (town == null) {
                player.displayClientMessage(
                        Component.translatable("msg.bmfstown.menu_board.no_town"), false);
            } else if (inTavernZone(town, pos)) {
                boolean member = player instanceof ServerPlayer sp && town.isMember(sp.getUUID());
                // 区内：发快照开 UI（成员=可编辑；非成员=只读）
                ModNetworking.sendTavernMenuSnapshot((ServerPlayer) player, town, pos, member, true);
            } else {
                // 区外：只读打印
                printMenu(player, town);
            }
            serverLevel.playSound(null, pos, SoundEvents.BOOK_PAGE_TURN,
                    SoundSource.BLOCKS, 0.8F, 1.0F);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    /** 菜单所在镇：以方块位置反查领地（公告栏同款登记制口径）。 */
    @Nullable
    public static Town resolveTown(ServerLevel level, BlockPos pos) {
        // 编辑请求到达前，玩家可能已拆除菜单或卸载区块。拒绝旧入口，不为网络包加载区块。
        if (!level.hasChunkAt(pos) || !(level.getBlockState(pos).getBlock() instanceof TavernMenuBlock)) {
            return null;
        }
        return TownSaveData.get(level).findOverlapping(
                level.dimension().location().toString(), pos, pos);
    }

    /** 菜单是否在本镇任一酒馆区内（区内才给编辑 UI，区外只读——设计稿 §1）。 */
    public static boolean inTavernZone(Town town, BlockPos pos) {
        for (TownZone zone : town.zones(TownWandMode.TAVERN)) {
            if (zone.contains(pos)) {
                return true;
            }
        }
        return false;
    }

    /** 区外只读展示：菜单逐行打进聊天栏（库存不给——区外没有酒窖上下文）。 */
    private static void printMenu(Player player, Town town) {
        player.displayClientMessage(Component.translatable(
                "msg.bmfstown.menu_board.header", town.name()), false);
        Map<Item, Integer> menu = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> e : town.tavernMenu().entrySet()) {
            ResourceLocation rl = ResourceLocation.tryParse(e.getKey());
            Item it = rl == null ? Items.AIR : BuiltInRegistries.ITEM.get(rl);
            if (it != Items.AIR) {
                menu.put(it, e.getValue());
            }
        }
        if (menu.isEmpty()) {
            player.displayClientMessage(
                    Component.translatable("msg.bmfstown.menu_board.empty"), false);
            return;
        }
        for (Map.Entry<Item, Integer> e : menu.entrySet()) {
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.menu_board.entry",
                    new net.minecraft.world.item.ItemStack(e.getKey()).getHoverName(),
                    e.getValue()), false);
        }
        player.displayClientMessage(
                Component.translatable("msg.bmfstown.menu_board.outside_hint"), false);
    }
}
