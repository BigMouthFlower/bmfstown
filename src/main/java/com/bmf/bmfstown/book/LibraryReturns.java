package com.bmf.bmfstown.book;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModDataComponents;
import com.bmf.bmfstown.ModItems;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * 图书馆图书的统一归还路径：取书/手记生成时先打待还标记，归还时按
 * {@code identity.townId()} 在所属城镇已加载的 WORK 选区里找最近的雕纹书架空位，
 * 用 {@code setItem} 写入并回读确认。失败时书保持待还标记，带回身上；有空位再补还。
 *
 * <p>只有本类标记过的书，或旧存档里有可靠同镇证据的恐怖手记，才会被自动归还。
 * 私人物品、学者书稿（写作中的书）和玩家委托或来源不明的普通成书不会被自动收走；
 * 玩家可潜行右键镇民，明确把手中的成书交作待归还图书。
 */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class LibraryReturns {

    /** 自家 CustomData 键；用现有原版组件，不改其它职业/旧存档的组件布局。 */
    private static final String PENDING_KEY = "bmfstown:library_return";

    private LibraryReturns() {
    }

    /** 找架结果：书架坐标与首个空槽。 */
    public record ShelfSlot(BlockPos pos, int slot) {
    }

    /** 玩家明确交还的结果。 */
    public enum PlayerReturnResult {
        RETURNED, PENDING, FULL, NO_TOWN
    }

    // ==========================================================
    //  待还标记
    // ==========================================================

    /** 可被图书馆保管/归还的成书或旧书；排除学者写作中的书稿。 */
    public static boolean isEligibleBook(ItemStack stack) {
        if (stack.isEmpty() || stack.is(ModItems.WRITING_BOOK.get())) {
            return false;
        }
        return stack.get(ModDataComponents.BOOK_CONTENT.get()) != null;
    }

    public static boolean isPendingReturn(ItemStack stack) {
        if (stack.isEmpty() || !stack.has(DataComponents.CUSTOM_DATA)) {
            return false;
        }
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        return data != null && data.copyTag().getBoolean(PENDING_KEY);
    }

    /** 入架前先标记；只保留原有 CustomData 的其它键（如装帧）。 */
    public static void markPendingReturn(ItemStack stack) {
        if (!isEligibleBook(stack)) {
            return;
        }
        CompoundTag tag = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        if (tag.getBoolean(PENDING_KEY)) {
            return;
        }
        tag.putBoolean(PENDING_KEY, true);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
    }

    /** 成功入架/确认不再待还时移除标记，不改动其它组件。 */
    public static void clearPendingReturn(ItemStack stack) {
        if (stack.isEmpty() || !stack.has(DataComponents.CUSTOM_DATA)) {
            return;
        }
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return;
        }
        CompoundTag tag = data.copyTag();
        if (!tag.contains(PENDING_KEY)) {
            return;
        }
        tag.remove(PENDING_KEY);
        if (tag.isEmpty()) {
            stack.remove(DataComponents.CUSTOM_DATA);
        } else {
            stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        }
    }

    // ==========================================================
    //  旧档证据与排除
    // ==========================================================

    /**
     * 旧存档没有标记时，只有“本模组成书 + 已完成 + 恐怖分卷 + 内容城镇等于本人城镇”
     * 才视为可靠的同镇图书馆手记证据。其他旧成书绝不猜来源。
     */
    public static boolean isLegacySameTownHorror(ItemStack stack, Resident resident) {
        if (resident == null || stack.isEmpty() || !stack.is(ModItems.FINISHED_BOOK.get())) {
            return false;
        }
        UUID townId = resident.getIdentity().townId();
        if (townId == null) {
            return false;
        }
        BookContent content = stack.get(ModDataComponents.BOOK_CONTENT.get());
        if (content == null || !content.isFinished() || !townId.equals(content.townId())) {
            return false;
        }
        if (!(content.draft() instanceof BookDraft.Unlock unlock)
                || !FinishedBookItem.isHorrorVolume(unlock.unlockId())) {
            return false;
        }
        // 旧手记原件没有抄写标记；抄本可能是学者出版或玩家委托，不自动猜来源。
        if (Boolean.TRUE.equals(stack.get(ModDataComponents.BOOK_COPIED.get()))) {
            return false;
        }
        return BookCredits.read(stack, content).credits().scribe().isEmpty();
    }

    /** 学者选底本时跳过待还/旧档追还的图书馆书，避免把公书当私人底本或截胡归还。 */
    public static boolean isReservedForLibrary(ItemStack stack, Resident resident) {
        return isEligibleBook(stack)
                && (isPendingReturn(stack) || isLegacySameTownHorror(stack, resident));
    }

    private static boolean isAutoReturnCandidate(ItemStack stack, Resident resident) {
        return isEligibleBook(stack)
                && (isPendingReturn(stack) || isLegacySameTownHorror(stack, resident));
    }

    // ==========================================================
    //  同镇 WORK 最近空位与确认入架
    // ==========================================================

    static List<BlockPos> loadedWorkShelves(ServerLevel level, UUID townId) {
        Town town = TownSaveData.get(level).findTown(townId.toString());
        if (town == null || !town.dimension().equals(level.dimension().location().toString())) {
            return List.of();
        }
        // Shelves are block entities; do not probe each air block in large/tall rooms or load a chunk.
        var shelves = new java.util.LinkedHashSet<BlockPos>();
        for (TownZone z : town.zones(TownWandMode.WORK)) {
            for (int x=z.min().getX() >> 4; x <= (z.max().getX() >> 4); x++)
                for (int cz=z.min().getZ() >> 4; cz <= (z.max().getZ() >> 4); cz++) {
                    var chunk=level.getChunkSource().getChunkNow(x,cz);
                    if(chunk!=null)for(var entry:chunk.getBlockEntities().entrySet())
                        if(z.contains(entry.getKey()) && entry.getValue() instanceof ChiseledBookShelfBlockEntity)
                            shelves.add(entry.getKey().immutable());
                }
        }
        return shelves.stream().sorted(java.util.Comparator.comparingLong(BlockPos::asLong)).toList();
    }

    private static int firstEmptySlot(ChiseledBookShelfBlockEntity shelf) {
        for (int slot = 0; slot < shelf.getContainerSize(); slot++) {
            if (shelf.getItem(slot).isEmpty()) {
                return slot;
            }
        }
        return -1;
    }

    @Nullable
    public static ShelfSlot findNearestShelfWithSpace(ServerLevel level, Resident resident) {
        UUID townId = resident.getIdentity().townId();
        if (townId == null) {
            return null;
        }
        return findNearestShelfWithSpace(level, townId, resident.blockPosition());
    }

    /**
     * 按给定同镇 id 在已加载 WORK 雕纹书架中找最近空位。未加载区块不主动加载，
     * 也不扫其它城镇。只有确有归还候选时才应调用，避免全员每 tick 扫架。
     */
    @Nullable
    public static ShelfSlot findNearestShelfWithSpace(ServerLevel level, UUID townId, BlockPos from) {
        if (townId == null || from == null) {
            return null;
        }
        ShelfSlot best = null;
        double bestDist = Double.MAX_VALUE;
        for (BlockPos pos : loadedWorkShelves(level, townId)) {
            if (!(level.getBlockEntity(pos) instanceof ChiseledBookShelfBlockEntity shelf)) {
                continue;
            }
            int slot = firstEmptySlot(shelf);
            if (slot < 0) {
                continue;
            }
            double d = from.distSqr(pos);
            if (d < bestDist) {
                bestDist = d;
                best = new ShelfSlot(pos, slot);
            }
        }
        return best;
    }

    /**
     * 把一本已标记待还的书放回最近的同镇 WORK 书架空位。
     * 写入前去掉标记副本、保留其它组件；写入后回读确认，只有确认成功才消耗原堆。
     * 失败时原堆原样保留（仍带标记），绝不丢失或重复。
     */
    public static boolean tryShelve(ServerLevel level, Resident resident, ItemStack stack) {
        return resident != null && tryShelve(level, resident.getIdentity().townId(), resident.blockPosition(), stack);
    }

    /** Visitors return a real loan to the host library, never to a guessed home town. */
    public static boolean tryShelve(ServerLevel level, UUID townId, BlockPos from, ItemStack stack) {
        if (level == null || townId == null || from == null || !isEligibleBook(stack)
                || !isPendingReturn(stack) || !stack.is(ItemTags.BOOKSHELF_BOOKS)) return false;
        List<BlockPos> shelves = new ArrayList<>(loadedWorkShelves(level, townId));
        shelves.sort(Comparator.comparingDouble(pos -> from.distSqr(pos)));
        for (BlockPos pos : shelves) {
            if (!level.hasChunkAt(pos)
                    || !(level.getBlockEntity(pos) instanceof ChiseledBookShelfBlockEntity shelf)) {
                continue;
            }
            for (int slot = 0; slot < shelf.getContainerSize(); slot++) {
                if (!shelf.getItem(slot).isEmpty()) {
                    continue;
                }
                ItemStack placed = stack.copyWithCount(1);
                clearPendingReturn(placed);
                shelf.setItem(slot, placed);
                ItemStack stored = shelf.getItem(slot);
                if (!stored.isEmpty() && ItemStack.matches(stored, placed)) {
                    shelf.setChanged();
                    stack.shrink(1);
                    return true;
                }
                if (!stored.isEmpty()) {
                    // 该槽位入架前为空；异常写入未通过确认时只撤回本次尝试，原堆不动。
                    shelf.removeItem(slot, stored.getCount());
                }
            }
        }
        return false;
    }

    // ==========================================================
    //  统一携带/兜底
    // ==========================================================

    /** 新生成的待还书/手记：先进背包；背包满且主手空则主手携带等待补还；再满掉脚边，绝不丢。 */
    public static void stowOrDrop(Resident resident, ItemStack stack) {
        if (stack.isEmpty()) {
            return;
        }
        ItemStack over = resident.getInventory().addItem(stack);
        if (over.isEmpty()) {
            return;
        }
        if (resident.getMainHandItem().isEmpty()) {
            resident.setItemInHand(InteractionHand.MAIN_HAND, over);
            return;
        }
        resident.spawnAtLocation(over);
    }

    /**
     * 把主手上未入架的书移入背包并清主手；背包满则保留在主手等待下次补还。
     *
     * @return 主手是否已经清空
     */
    public static boolean moveHandBookToBag(Resident resident, ItemStack handBook) {
        if (handBook.isEmpty()) {
            resident.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            return true;
        }
        ItemStack copy = handBook.copy();
        ItemStack over = resident.getInventory().addItem(copy);
        int moved = handBook.getCount() - over.getCount();
        if (moved > 0) {
            handBook.shrink(moved);
            if (handBook.isEmpty()) {
                resident.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            }
        }
        return handBook.isEmpty();
    }

    // ==========================================================
    //  孤书清扫（仅候选者扫架）
    // ==========================================================

    /**
     * 周期清扫入口。先只检查身上是否有待还/旧档同镇恐怖手记候选，没有就不碰书架。
     * 正在阅读时只跳过主手，背包里的待还/旧手记仍可补还。
     */
    public static void sweepOrphanBook(Resident resident, ServerLevel level, boolean readingNow) {
        if (resident == null || level == null) {
            return;
        }
        boolean bagCandidate = false;
        var inv = resident.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (isAutoReturnCandidate(inv.getItem(i), resident)) {
                bagCandidate = true;
                break;
            }
        }
        if (bagCandidate) {
            sweepInventory(resident, level);
        }
        if (!readingNow) {
            ItemStack hand = resident.getMainHandItem();
            if (isAutoReturnCandidate(hand, resident)) {
                sweepHand(resident, level, hand);
            }
        }
    }

    private static void sweepInventory(Resident resident, ServerLevel level) {
        var inv = resident.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (!isAutoReturnCandidate(stack, resident)) {
                continue;
            }
            if (!isPendingReturn(stack)) {
                markPendingReturn(stack);
            }
            if (tryShelve(level, resident, stack)) {
                if (stack.isEmpty()) {
                    inv.setItem(i, ItemStack.EMPTY);
                }
                BmfTown.LOGGER.info("[BmfTown][图书馆] {} 的待还书已补回书架",
                        resident.getName().getString());
            }
        }
    }

    private static void sweepHand(Resident resident, ServerLevel level, ItemStack hand) {
        if (!isPendingReturn(hand)) {
            markPendingReturn(hand);
        }
        if (tryShelve(level, resident, hand)) {
            if (hand.isEmpty()) {
                resident.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            }
            BmfTown.LOGGER.info("[BmfTown][图书馆] {} 手中的待还书已补回书架",
                    resident.getName().getString());
            return;
        }
        if (moveHandBookToBag(resident, hand)) {
            BmfTown.LOGGER.info("[BmfTown][图书馆] {} 的书架暂满，待还书移入背包等待补还",
                    resident.getName().getString());
        }
    }

    // ==========================================================
    //  玩家明确可选归还途径
    // ==========================================================

    /**
     * 玩家明确把一本成书交给镇民送回图书馆。先尝试按镇民同镇 WORK 书架直接入架；
     * 无空位则交给镇民背包等待补还。两者都满时书带待还标记留在玩家手里，不吞。
     */
    public static PlayerReturnResult offerPlayerReturn(ServerLevel level, Resident resident, ItemStack stack) {
        if (resident == null || !isEligibleBook(stack)) {
            return PlayerReturnResult.FULL;
        }
        if (resident.getIdentity().townId() == null) {
            return PlayerReturnResult.NO_TOWN;
        }
        markPendingReturn(stack);
        if (tryShelve(level, resident, stack)) {
            return PlayerReturnResult.RETURNED;
        }
        ItemStack one = stack.copyWithCount(1);
        ItemStack over = resident.getInventory().addItem(one);
        if (over.isEmpty()) {
            stack.shrink(1);
            return PlayerReturnResult.PENDING;
        }
        return PlayerReturnResult.FULL;
    }

    @SubscribeEvent
    public static void onEntityInteract(PlayerInteractEvent.EntityInteract event) {
        if (handlePlayerReturn(event.getEntity(), event.getHand(), event.getTarget())) {
            event.setCancellationResult(InteractionResult.sidedSuccess(event.getLevel().isClientSide));
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onEntityInteractSpecific(PlayerInteractEvent.EntityInteractSpecific event) {
        if (handlePlayerReturn(event.getEntity(), event.getHand(), event.getTarget())) {
            event.setCancellationResult(InteractionResult.sidedSuccess(event.getLevel().isClientSide));
            event.setCanceled(true);
        }
    }

    private static boolean handlePlayerReturn(Player player, InteractionHand hand, Entity target) {
        if (hand != InteractionHand.MAIN_HAND || !(target instanceof Resident resident)
                || !resident.isAlive() || player == null || !player.isShiftKeyDown()
                || player.isSpectator()) {
            return false;
        }
        ItemStack stack = player.getItemInHand(hand);
        if (!isEligibleBook(stack)) {
            return false;
        }
        if (player.level().isClientSide) {
            return true;
        }
        if (!(player.level() instanceof ServerLevel level)) {
            return false;
        }
        var townId = resident.getIdentity().townId();
        if (townId != null) {
            var town = TownSaveData.get(level).findTown(townId);
            if (town == null || !town.isMember(player.getUUID()) || resident.getIdentity().isForeignVisitor()
                    || !player.canInteractWithEntity(resident, 0)) return true;
        }
        Component title = stack.getHoverName();
        PlayerReturnResult result = offerPlayerReturn(level, resident, stack);
        if (result == PlayerReturnResult.NO_TOWN) {
            if (player instanceof ServerPlayer serverPlayer) {
                serverPlayer.displayClientMessage(Component.translatable(
                        "msg.bmfstown.library.return_no_town"), true);
            }
            return true;
        }
        if (result == PlayerReturnResult.RETURNED) {
            if (stack.isEmpty()) {
                player.setItemInHand(hand, ItemStack.EMPTY);
            }
            if (player instanceof ServerPlayer serverPlayer) {
                serverPlayer.displayClientMessage(Component.translatable(
                        "msg.bmfstown.library.returned", title), true);
            }
            return true;
        }
        if (result == PlayerReturnResult.PENDING) {
            if (stack.isEmpty()) {
                player.setItemInHand(hand, ItemStack.EMPTY);
            }
            if (player instanceof ServerPlayer serverPlayer) {
                serverPlayer.displayClientMessage(Component.translatable(
                        "msg.bmfstown.library.pending_return", title, resident.getName()), true);
            }
            return true;
        }
        if (player instanceof ServerPlayer serverPlayer) {
            serverPlayer.displayClientMessage(Component.translatable(
                    "msg.bmfstown.library.return_full"), true);
        }
        return true;
    }

    @SubscribeEvent
    public static void tooltip(ItemTooltipEvent event) {
        ItemStack stack = event.getItemStack();
        if (!isEligibleBook(stack)) {
            return;
        }
        if (isPendingReturn(stack)) {
            event.getToolTip().add(Component.translatable("tooltip.bmfstown.library.pending")
                    .withStyle(net.minecraft.ChatFormatting.GRAY));
        } else if (stack.is(ModItems.FINISHED_BOOK.get())) {
            event.getToolTip().add(Component.translatable("tooltip.bmfstown.library.return_hint")
                    .withStyle(net.minecraft.ChatFormatting.GRAY));
        }
    }
}
