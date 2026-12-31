package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModDataComponents;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.ModItems;
import com.bmf.bmfstown.book.BookBinding;
import com.bmf.bmfstown.book.BookContent;
import com.bmf.bmfstown.book.BookDraft;
import com.bmf.bmfstown.book.LibraryReturns;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.eerie.WanderEvents;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.ScholarGoal;
import com.bmf.bmfstown.entity.WorkMode;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.leisure.LibraryReadActivity;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

/** 图书馆待还标记、统一归还、旧档追还、学者底本与玩家可选归还的独立用例。 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class LibraryReturnsTests {

    private static final String ROOM = "librarypracticetests.room9x4x9";
    private static final BlockPos SHELF = new BlockPos(5, 1, 5);
    private static final BlockPos LECTERN = new BlockPos(3, 1, 3);

    private record Scene(ServerLevel level, Town town, Resident resident, BlockPos shelfPos) {
        ChiseledBookShelfBlockEntity shelf() {
            return (ChiseledBookShelfBlockEntity) level.getBlockEntity(shelfPos);
        }
    }

    private static Scene scene(GameTestHelper h, boolean withShelf) {
        var level = h.getLevel();
        var town = AlchemyScaffold.prepareTown(h, new BlockPos(1, 0, 1), new BlockPos(7, 0, 7), 0).town();
        town.addZone(TownWandMode.WORK, new TownZone(UUID.randomUUID(), "Library", town.min(), town.max()));
        if (withShelf) {
            h.setBlock(SHELF, Blocks.CHISELED_BOOKSHELF);
        }
        Resident resident = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(3, 1, 4));
        resident.getIdentity().setTownId(town.id());
        resident.syncClient();
        return new Scene(level, town, resident, h.absolutePos(SHELF));
    }

    private static ItemStack finishedBook(UUID townId, BookDraft draft) {
        ItemStack stack = new ItemStack(ModItems.FINISHED_BOOK.get());
        stack.set(ModDataComponents.BOOK_CONTENT.get(),
                BookContent.startWriting(townId, "Author", draft, 1L).withProgressAdded(1L));
        return stack;
    }

    private static ItemStack ordinaryBook(UUID townId, long seed) {
        return finishedBook(townId, new BookDraft.Idle(seed));
    }

    private static void fillShelf(ChiseledBookShelfBlockEntity shelf, UUID townId) {
        for (int i = 0; i < shelf.getContainerSize(); i++) {
            if (shelf.getItem(i).isEmpty()) {
                shelf.setItem(i, ordinaryBook(townId, 9000L + i));
            }
        }
    }

    private static void fillBag(Resident resident) {
        var inv = resident.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            inv.setItem(i, new ItemStack(Items.COBBLESTONE, 64));
        }
    }

    private static BookContent content(ItemStack stack) {
        return stack == null || stack.isEmpty() ? null : stack.get(ModDataComponents.BOOK_CONTENT.get());
    }

    private static int findContentInInventory(Container inv, BookContent expected) {
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (expected != null && expected.equals(content(inv.getItem(i)))) {
                return i;
            }
        }
        return -1;
    }

    private static int findAnyBookInInventory(Container inv) {
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (content(inv.getItem(i)) != null) {
                return i;
            }
        }
        return -1;
    }

    private static ItemStack findContentInShelf(ChiseledBookShelfBlockEntity shelf, BookContent expected) {
        for (int i = 0; i < shelf.getContainerSize(); i++) {
            ItemStack stack = shelf.getItem(i);
            if (expected != null && expected.equals(content(stack))) {
                return stack;
            }
        }
        return null;
    }

    private static int countContentInShelf(ChiseledBookShelfBlockEntity shelf, BookContent expected) {
        int count = 0;
        for (int i = 0; i < shelf.getContainerSize(); i++) {
            if (expected != null && expected.equals(content(shelf.getItem(i)))) {
                count++;
            }
        }
        return count;
    }

    private static void setReadTicks(LibraryReadActivity activity, int ticks) {
        try {
            var field = LibraryReadActivity.class.getDeclaredField("readTicksLeft");
            field.setAccessible(true);
            field.setInt(activity, ticks);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @GameTest(template = ROOM, timeoutTicks = 400)
    public static void normalReadAndInterruptReturnUnmarkedAndKeepComponents(GameTestHelper h) {
        Scene sc = scene(h, true);
        ChiseledBookShelfBlockEntity shelf = sc.shelf();
        ItemStack original = ordinaryBook(sc.town().id(), 713L);
        BookBinding.set(original, BookBinding.Inlay.GOLD);
        BookContent expected = content(original);
        shelf.setItem(0, original);

        var reading = new LibraryReadActivity();
        h.assertTrue(reading.start(sc.resident(), sc.level()) && reading.tick(sc.resident(), sc.level())
                && reading.isReading() && !sc.resident().getMainHandItem().isEmpty(), "应从书架取到闲书");
        h.assertTrue(LibraryReturns.isPendingReturn(sc.resident().getMainHandItem()),
                "借出的书在离架后必须带待还标记");
        setReadTicks(reading, 1);
        h.assertTrue(!reading.tick(sc.resident(), sc.level()), "正常读完收尾必须结束活动");
        h.assertTrue(sc.resident().getMainHandItem().isEmpty(), "归架后主手清空");
        ItemStack stored = findContentInShelf(shelf, expected);
        h.assertTrue(stored != null && !LibraryReturns.isPendingReturn(stored)
                        && BookBinding.inlay(stored) == BookBinding.Inlay.GOLD,
                "归架副本应去掉待还标记并保留装帧/同名同书组件");

        // A resident will not choose an idle book they have just finished.
        ItemStack next = ordinaryBook(sc.town().id(), 714L);
        expected = content(next);
        shelf.setItem(1, next);
        var interrupted = new LibraryReadActivity();
        h.assertTrue(interrupted.start(sc.resident(), sc.level()) && interrupted.tick(sc.resident(), sc.level())
                && interrupted.isReading(), "再次取书");
        h.assertTrue(LibraryReturns.isPendingReturn(sc.resident().getMainHandItem()), "取书即标记待还");
        interrupted.abort(sc.resident(), sc.level());
        h.assertTrue(sc.resident().getMainHandItem().isEmpty(), "中断当场还书并清主手");
        ItemStack returned = findContentInShelf(shelf, expected);
        h.assertTrue(returned != null && !LibraryReturns.isPendingReturn(returned),
                "中断归架后书架副本不带待还标记");
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 400)
    public static void interruptFailureCarriesPendingAndRetriesWhenSpaceOpens(GameTestHelper h) {
        Scene sc = scene(h, true);
        ChiseledBookShelfBlockEntity shelf = sc.shelf();
        ItemStack borrowed = ordinaryBook(sc.town().id(), 801L);
        BookContent expected = content(borrowed);
        shelf.setItem(0, borrowed);
        var reading = new LibraryReadActivity();
        h.assertTrue(reading.start(sc.resident(), sc.level()) && reading.tick(sc.resident(), sc.level())
                && reading.isReading(), "取书");
        fillShelf(shelf, sc.town().id());
        reading.abort(sc.resident(), sc.level());

        h.assertTrue(sc.resident().getMainHandItem().isEmpty(), "架满时中断应把书移入背包");
        int bagSlot = findContentInInventory(sc.resident().getInventory(), expected);
        h.assertTrue(bagSlot >= 0 && LibraryReturns.isPendingReturn(
                sc.resident().getInventory().getItem(bagSlot)), "背包里的书保留待还标记");
        h.assertTrue(countContentInShelf(shelf, expected) == 0, "架满时书没有被吞进架");

        shelf.removeItem(0, 1);
        LibraryReturns.sweepOrphanBook(sc.resident(), sc.level(), false);
        h.assertTrue(findContentInInventory(sc.resident().getInventory(), expected) == -1,
                "书架出现空位后应从背包补还");
        ItemStack stored = findContentInShelf(shelf, expected);
        h.assertTrue(stored != null && !LibraryReturns.isPendingReturn(stored),
                "补还入架的副本不带待还标记");
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 400)
    public static void fullBagAndFullShelfNeverLosePendingBook(GameTestHelper h) {
        Scene sc = scene(h, true);
        ChiseledBookShelfBlockEntity shelf = sc.shelf();
        fillShelf(shelf, sc.town().id());
        fillBag(sc.resident());
        ItemStack pending = ordinaryBook(sc.town().id(), 901L);
        BookContent expected = content(pending);
        LibraryReturns.markPendingReturn(pending);
        sc.resident().setItemInHand(InteractionHand.MAIN_HAND, pending);

        LibraryReturns.sweepOrphanBook(sc.resident(), sc.level(), false);
        ItemStack hand = sc.resident().getMainHandItem();
        h.assertTrue(!hand.isEmpty() && expected.equals(content(hand))
                        && LibraryReturns.isPendingReturn(hand),
                "背包与书架都满时，待还书留在主手且标记不丢");
        h.assertTrue(countContentInShelf(shelf, expected) == 0, "满架不得强行塞入");

        shelf.removeItem(0, 1);
        LibraryReturns.sweepOrphanBook(sc.resident(), sc.level(), false);
        h.assertTrue(sc.resident().getMainHandItem().isEmpty(), "出现书架空位后主手书补还");
        ItemStack stored = findContentInShelf(shelf, expected);
        h.assertTrue(stored != null && !LibraryReturns.isPendingReturn(stored),
                "补还后书在书架且已去标记");
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 400)
    public static void interruptWithFullBagAndFullShelfKeepsBookInHand(GameTestHelper h) {
        Scene sc = scene(h, true);
        ChiseledBookShelfBlockEntity shelf = sc.shelf();
        ItemStack borrowed = ordinaryBook(sc.town().id(), 902L);
        BookContent expected = content(borrowed);
        shelf.setItem(0, borrowed);
        var reading = new LibraryReadActivity();
        h.assertTrue(reading.start(sc.resident(), sc.level()) && reading.tick(sc.resident(), sc.level())
                && reading.isReading(), "取书");
        fillShelf(shelf, sc.town().id());
        fillBag(sc.resident());
        reading.abort(sc.resident(), sc.level());
        ItemStack hand = sc.resident().getMainHandItem();
        h.assertTrue(!hand.isEmpty() && expected.equals(content(hand))
                        && LibraryReturns.isPendingReturn(hand),
                "读完或中断时架满包满，书带标记留主手不丢");
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 400)
    public static void migrateOnlyOldReaderHand(GameTestHelper h) {
        Scene sc = scene(h, true);
        Resident r = sc.resident();
        r.setItemInHand(InteractionHand.MAIN_HAND, ordinaryBook(sc.town().id(), 901L));
        r.getInventory().setItem(0, ordinaryBook(sc.town().id(), 902L));
        var saved = r.saveWithoutId(new net.minecraft.nbt.CompoundTag());
        r.load(saved.copy());
        h.assertFalse(LibraryReturns.isPendingReturn(r.getMainHandItem()), "current private book stays private");
        saved.remove("LibraryLoansTracked");
        r.load(saved);
        h.assertTrue(LibraryReturns.isPendingReturn(r.getMainHandItem()), "old reader hand migrated");
        h.assertFalse(LibraryReturns.isPendingReturn(r.getInventory().getItem(0)), "old inventory not guessed");
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 400)
    public static void legacyHorrorOnlyAutoReturnsSameTownEvidence(GameTestHelper h) {
        Scene sc = scene(h, true);
        ChiseledBookShelfBlockEntity shelf = sc.shelf();
        UUID town = sc.town().id();
        ItemStack sameTownHorror = finishedBook(town, new BookDraft.Unlock("horror_probe#1"));
        BookContent horrorContent = content(sameTownHorror);
        ItemStack ordinary = ordinaryBook(town, 42L);
        BookContent ordinaryContent = content(ordinary);
        ItemStack otherTownHorror = finishedBook(UUID.randomUUID(), new BookDraft.Unlock("horror_other#1"));
        BookContent otherContent = content(otherTownHorror);
        ItemStack copiedHorror = finishedBook(town, new BookDraft.Unlock("horror_probe#3"));
        copiedHorror.set(ModDataComponents.BOOK_COPIED.get(), true);
        BookContent copiedContent = content(copiedHorror);
        var bag = sc.resident().getInventory();
        bag.setItem(0, sameTownHorror);
        bag.setItem(1, ordinary);
        bag.setItem(2, otherTownHorror);
        bag.setItem(3, copiedHorror);
        ItemStack handOrdinary = ordinaryBook(town, 43L);
        BookContent handContent = content(handOrdinary);
        sc.resident().setItemInHand(InteractionHand.MAIN_HAND, handOrdinary);

        LibraryReturns.sweepOrphanBook(sc.resident(), sc.level(), false);
        ItemStack stored = findContentInShelf(shelf, horrorContent);
        h.assertTrue(stored != null && !LibraryReturns.isPendingReturn(stored),
                "旧档同镇恐怖手记仅有可靠证据时自动追还并入架");
        h.assertTrue(findContentInShelf(shelf, ordinaryContent) == null
                        && findContentInShelf(shelf, otherContent) == null
                        && findContentInShelf(shelf, copiedContent) == null
                        && findContentInShelf(shelf, handContent) == null,
                "来源不明普通书、异镇/抄本恐怖手记和主手普通书不得自动收走");
        h.assertTrue(ordinaryContent.equals(content(bag.getItem(1)))
                        && !LibraryReturns.isPendingReturn(bag.getItem(1)),
                "来源不明普通书原样留背包且不被标待还");
        h.assertTrue(otherContent.equals(content(bag.getItem(2)))
                        && !LibraryReturns.isPendingReturn(bag.getItem(2)),
                "异镇恐怖手记原样留背包");
        h.assertTrue(copiedContent.equals(content(bag.getItem(3)))
                        && !LibraryReturns.isPendingReturn(bag.getItem(3)),
                "带抄写标记的同镇恐怖手记按玩家委托/学者抄本保留，不自动收走");
        h.assertTrue(handContent.equals(content(sc.resident().getMainHandItem()))
                        && !LibraryReturns.isPendingReturn(sc.resident().getMainHandItem()),
                "主手来源不明普通书不被清扫网误收");

        // 旧档主手同镇恐怖手记也可追还
        ItemStack handHorror = finishedBook(town, new BookDraft.Unlock("horror_probe#2"));
        BookContent handHorrorContent = content(handHorror);
        sc.resident().setItemInHand(InteractionHand.MAIN_HAND, handHorror);
        LibraryReturns.sweepOrphanBook(sc.resident(), sc.level(), false);
        h.assertTrue(sc.resident().getMainHandItem().isEmpty()
                        && findContentInShelf(shelf, handHorrorContent) != null,
                "旧档主手同镇恐怖手记自动追还");
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 400)
    public static void playerExplicitReturnIsOptionalAndNeverEatsItems(GameTestHelper h) {
        Scene sc = scene(h, true);
        ChiseledBookShelfBlockEntity shelf = sc.shelf();
        UUID town = sc.town().id();
        ItemStack first = ordinaryBook(town, 555L);
        BookContent firstContent = content(first);
        h.assertTrue(LibraryReturns.offerPlayerReturn(sc.level(), sc.resident(), first)
                == LibraryReturns.PlayerReturnResult.RETURNED, "玩家明确交还且有架位时直接入架");
        h.assertTrue(first.isEmpty(), "成功归还消耗玩家手中这一本");
        ItemStack stored = findContentInShelf(shelf, firstContent);
        h.assertTrue(stored != null && !LibraryReturns.isPendingReturn(stored), "玩家归还的书入架后去标记");

        h.setBlock(SHELF, Blocks.AIR);
        ItemStack second = ordinaryBook(town, 556L);
        BookContent secondContent = content(second);
        h.assertTrue(LibraryReturns.offerPlayerReturn(sc.level(), sc.resident(), second)
                == LibraryReturns.PlayerReturnResult.PENDING, "无架位时交给镇民携带待还");
        h.assertTrue(second.isEmpty(), "交给镇民后玩家手上不再保留");
        h.assertTrue(LibraryReturns.isPendingReturn(
                sc.resident().getInventory().getItem(findContentInInventory(sc.resident().getInventory(), secondContent))),
                "镇民背包中的书带待还标记");
        h.setBlock(SHELF, Blocks.CHISELED_BOOKSHELF);
        LibraryReturns.sweepOrphanBook(sc.resident(), sc.level(), false);
        h.assertTrue(findContentInInventory(sc.resident().getInventory(), secondContent) == -1
                        && findContentInShelf(sc.shelf(), secondContent) != null,
                "恢复书架后镇民补还玩家交还的书");

        h.setBlock(SHELF, Blocks.AIR);
        fillBag(sc.resident());
        ItemStack third = ordinaryBook(town, 557L);
        h.assertTrue(LibraryReturns.offerPlayerReturn(sc.level(), sc.resident(), third)
                == LibraryReturns.PlayerReturnResult.FULL, "架满且镇民背包满时不吞书");
        h.assertTrue(!third.isEmpty() && third.getCount() == 1 && LibraryReturns.isPendingReturn(third),
                "全满时书保留在玩家手中并带待还标记");
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 400)
    public static void nonBookshelfTaggedItemFailsConfirmationWithoutLoss(GameTestHelper h) {
        Scene sc = scene(h, true);
        ItemStack paper = new ItemStack(Items.PAPER);
        paper.set(ModDataComponents.BOOK_CONTENT.get(),
                BookContent.startWriting(sc.town().id(), "Author", new BookDraft.Idle(558L), 1L)
                        .withProgressAdded(1L));
        LibraryReturns.markPendingReturn(paper);
        h.assertTrue(!LibraryReturns.tryShelve(sc.level(), sc.resident(), paper),
                "原版 setItem 白名单外的物品不能确认入架");
        h.assertTrue(!paper.isEmpty() && paper.getCount() == 1 && LibraryReturns.isPendingReturn(paper),
                "入架未确认时原物品保持带标记且不丢失");
        h.assertTrue(findAnyBookInInventory(sc.resident().getInventory()) == -1
                        && findAnyBookInInventory(sc.shelf()) == -1,
                "未确认入架不产生背包或书架重复副本");

        sc.resident().getIdentity().setTownId(null);
        sc.resident().syncClient();
        ItemStack noTown = ordinaryBook(sc.town().id(), 559L);
        h.assertTrue(LibraryReturns.offerPlayerReturn(sc.level(), sc.resident(), noTown)
                == LibraryReturns.PlayerReturnResult.NO_TOWN, "无镇可归时明确拒绝");
        h.assertTrue(!LibraryReturns.isPendingReturn(noTown), "无镇拒绝时不误标待还");
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 400)
    public static void nearestLoadedWorkShelfInSameTownOnly(GameTestHelper h) {
        var level = h.getLevel();
        var town = AlchemyScaffold.prepareTown(h, new BlockPos(1, 0, 1), new BlockPos(7, 0, 7), 0).town();
        BlockPos near = new BlockPos(6, 1, 5);
        BlockPos far = new BlockPos(2, 1, 4);
        BlockPos outside = new BlockPos(4, 1, 4);
        town.addZone(TownWandMode.WORK, new TownZone(UUID.randomUUID(), "Near",
                h.absolutePos(new BlockPos(6, 0, 5)), h.absolutePos(new BlockPos(6, 2, 5))));
        town.addZone(TownWandMode.WORK, new TownZone(UUID.randomUUID(), "Far",
                h.absolutePos(new BlockPos(2, 0, 4)), h.absolutePos(new BlockPos(2, 2, 4))));
        h.setBlock(near, Blocks.CHISELED_BOOKSHELF);
        h.setBlock(far, Blocks.CHISELED_BOOKSHELF);
        h.setBlock(outside, Blocks.CHISELED_BOOKSHELF);
        // 另一镇的 WORK 架离居民更近，也不能被本镇归还选中。
        var other = new Town(UUID.randomUUID(), "Other", "Fixture",
                level.dimension().location().toString(),
                h.absolutePos(new BlockPos(1, 0, 1)), h.absolutePos(new BlockPos(7, 3, 7)));
        TownSaveData.get(level).add(other);
        other.addZone(TownWandMode.WORK, new TownZone(UUID.randomUUID(), "OtherWork",
                h.absolutePos(new BlockPos(4, 0, 4)), h.absolutePos(new BlockPos(4, 2, 4))));
        Resident resident = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(4, 1, 5));
        resident.getIdentity().setTownId(town.id());
        resident.syncClient();

        ItemStack book = ordinaryBook(town.id(), 610L);
        BookContent expected = content(book);
        LibraryReturns.markPendingReturn(book);
        h.assertTrue(LibraryReturns.tryShelve(level, resident, book), "应按同镇 WORK 最近空位入架");
        ChiseledBookShelfBlockEntity nearShelf = (ChiseledBookShelfBlockEntity) level.getBlockEntity(h.absolutePos(near));
        ChiseledBookShelfBlockEntity farShelf = (ChiseledBookShelfBlockEntity) level.getBlockEntity(h.absolutePos(far));
        ChiseledBookShelfBlockEntity outsideShelf = (ChiseledBookShelfBlockEntity) level.getBlockEntity(h.absolutePos(outside));
        h.assertTrue(countContentInShelf(nearShelf, expected) == 1
                        && countContentInShelf(farShelf, expected) == 0
                        && countContentInShelf(outsideShelf, expected) == 0,
                "只选本镇 WORK 内最近已加载雕纹书架，不选更近的异镇/区外架");
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 400)
    public static void scholarCopySourceSkipsReservedLibraryBooks(GameTestHelper h) {
        var level = h.getLevel();
        long prior = level.getDayTime();
        int odds = Config.AXIS_GOOF_PERCENT.get();
        try {
            Config.AXIS_GOOF_PERCENT.set(0);
            Scene sc = scene(h, true);
            h.setBlock(LECTERN, Blocks.LECTERN);
            Resident scholar = sc.resident();
            // The scene builder resets the level to 2500. Set the test's workday/window
            // afterwards, and keep an explicit late chronotype that would catch a reset.
            scholar.getStatus().setAxis(com.bmf.bmfstown.entity.profile.PersonalityAxis.CHRONO, 0);
            var calendar = TownCalendar.get(level);
            long workday = Math.floorDiv(level.getDayTime(), 24000L)
                    + Math.floorMod(2 - calendar.weekday(level), 7);
            int[] window = scholar.scholarWorkWindow();
            int local = Math.floorMod(window[0] + Math.floorMod(window[1] - window[0], 24000) / 2, 24000);
            level.setDayTime(workday * 24000L + local);
            h.assertTrue(calendar.weekday(level) == 2
                    && (window[0] <= window[1] ? local >= window[0] && local < window[1]
                        : local >= window[0] || local < window[1]), "夹具：测试发生于学者自己的工作时间");
            scholar.getIdentity().setProfession(ProfessionType.SCHOLAR);
            scholar.setWorkMode(WorkMode.COPY, null, null);
            scholar.syncClient();
            var bag = scholar.getInventory();
            bag.setItem(0, new ItemStack(Items.BOOK, 2));
            bag.setItem(1, new ItemStack(Items.INK_SAC, 2));
            UUID town = sc.town().id();
            ItemStack pending = ordinaryBook(town, 701L);
            LibraryReturns.markPendingReturn(pending);
            bag.setItem(2, pending);
            bag.setItem(3, finishedBook(town, new BookDraft.Unlock("horror_probe#1")));

            var firstGoal = new ScholarGoal(scholar);
            h.assertFalse(firstGoal.canUse(), "待还与旧档追还的图书馆书不能充当抄书底本");
            ItemStack ordinary = ordinaryBook(town, 702L);
            BookContent sourceContent = content(ordinary);
            bag.setItem(4, ordinaryBook(town, 703L));
            h.assertFalse(new ScholarGoal(scholar).canUse(), "不能擅自选背包中的书");
            sc.shelf().setItem(0, ordinary.copy());
            h.assertTrue(com.bmf.bmfstown.book.ScholarPlans.select(scholar, ordinary), "选择书架上的底本");
            var goal = new ScholarGoal(scholar);
            h.assertTrue(goal.canUse(), "已选馆藏可用于抄写");
            goal.start();
            for (int i = 0; i < 60 && scholar.getCopyingBook().isEmpty(); i++) {
                goal.tick();
            }
            BookContent copy = scholar.getCopyingBook().get(ModDataComponents.BOOK_CONTENT.get());
            h.assertTrue(copy != null && copy.draft().equals(sourceContent.draft()),
                    "抄写应使用普通成书而非待还/图书馆书");
            h.assertTrue(LibraryReturns.isPendingReturn(bag.getItem(2)), "待还底本不会被抄写消费或改标记");
            h.assertTrue(sc.shelf().getItem(0).isEmpty(), "在抄底本不能被另一位读者借走");
            scholar.setWorkMode(WorkMode.WRITE, null, null);
            h.assertTrue(ItemStack.matches(sc.shelf().getItem(0), ordinary), "关闭抄写立即归还底本");
            h.assertTrue(!scholar.getCopyingBook().isEmpty(), "切换写作保留未完抄稿");
            goal.stop();
        } finally {
            Config.AXIS_GOOF_PERCENT.set(odds);
            level.setDayTime(prior);
        }
        h.succeed();
    }

    @GameTest(batch = "horror_enabled_story", template = ROOM, timeoutTicks = 400)
    public static void horrorNoteFailureCarriesPendingThenReturnsWhenShelfOpens(GameTestHelper h) {
        long prior = h.getLevel().getDayTime();
        try {
            Scene sc = scene(h, false);
            WanderEvents.forceHorrorEvent(sc.resident(), sc.level());
            int slot = findAnyBookInInventory(sc.resident().getInventory());
            h.assertTrue(slot >= 0, "无架时可归档失败的手记应进背包");
            ItemStack carried = sc.resident().getInventory().getItem(slot);
            h.assertTrue(LibraryReturns.isPendingReturn(carried), "恐怖手记生成失败时必须携带待还标记");
            BookContent expected = content(carried);
            h.assertTrue(expected != null && expected.draft() instanceof BookDraft.Unlock unlock
                    && unlock.unlockId().startsWith("horror_"), "携带的是恐怖分卷手记");

            h.setBlock(SHELF, Blocks.CHISELED_BOOKSHELF);
            LibraryReturns.sweepOrphanBook(sc.resident(), sc.level(), false);
            h.assertTrue(findContentInInventory(sc.resident().getInventory(), expected) == -1,
                    "有空架位后待还手记从背包补还");
            ItemStack stored = findContentInShelf(sc.shelf(), expected);
            h.assertTrue(stored != null && !LibraryReturns.isPendingReturn(stored),
                    "恐怖手记入架后不带待还标记");
        } finally {
            h.getLevel().setDayTime(prior);
        }
        h.succeed();
    }

    @GameTest(batch = "horror_enabled_story", template = ROOM, timeoutTicks = 400)
    public static void horrorNoteFullBagCarriesMarkedCopyWithoutLoss(GameTestHelper h) {
        long prior = h.getLevel().getDayTime();
        try {
            Scene sc = scene(h, false);
            fillBag(sc.resident());
            WanderEvents.forceHorrorEvent(sc.resident(), sc.level());
            ItemStack hand = sc.resident().getMainHandItem();
            var dropped = sc.level().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                    sc.resident().getBoundingBox().inflate(4.0D),
                    item -> item.getItem().is(ModItems.FINISHED_BOOK.get())
                            && content(item.getItem()) != null);
            h.assertTrue((!hand.isEmpty() && hand.is(ModItems.FINISHED_BOOK.get())
                            && content(hand) != null && LibraryReturns.isPendingReturn(hand))
                            || (hand.isEmpty() && dropped.size() == 1
                            && LibraryReturns.isPendingReturn(dropped.getFirst().getItem())),
                    "背包也满时恐怖手记仍保留待还标记并留在主手或脚边，不丢失");
            h.assertTrue(dropped.size() <= 1, "同一本手记不得复制出多份");
        } finally {
            h.getLevel().setDayTime(prior);
        }
        h.succeed();
    }
}
