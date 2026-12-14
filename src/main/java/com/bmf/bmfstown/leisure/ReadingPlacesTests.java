package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModDataComponents;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.ModItems;
import com.bmf.bmfstown.book.BookContent;
import com.bmf.bmfstown.book.BookDraft;
import com.bmf.bmfstown.book.SpecialBookRegistry;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.LifeGestures;
import com.bmf.bmfstown.entity.Resident;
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
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/** 只快进闲书段内计时和世界日期；取书、扣学识、还书、地点证据和动作都走正式入口。 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ReadingPlacesTests {
    private static final String ROOM = "fireworkstests.room13x6x11";
    private static final BlockPos SHELF = new BlockPos(4, 1, 4);

    private record Case(GameTestHelper h, ServerLevel level, Town town, Resident reader, BlockPos shelf) {
        Container rack() {
            return (Container) level.getBlockEntity(shelf);
        }

        void stock(int slot, BookDraft draft) {
            var stack = new ItemStack(ModItems.FINISHED_BOOK.get());
            stack.set(ModDataComponents.BOOK_CONTENT.get(), BookContent.startWriting(town.id(),
                    "Test", draft, 1).withProgressAdded(1));
            rack().setItem(slot, stack);
        }

        BlockPos prior() {
            return ReadingPlaces.priorShelf(reader, level, ReadingPlaces.source(reader, level, shelf), false);
        }

        LibraryReadActivity borrow() {
            var activity = new LibraryReadActivity(true);
            h.assertTrue(activity.start(reader, level) && activity.tick(reader, level) && activity.isReading(),
                    "初次取书：不应回望，必须拿到书");
            return activity;
        }

        void finish(LibraryReadActivity activity) {
            try {
                var countdown = LibraryReadActivity.class.getDeclaredField("readTicksLeft");
                countdown.setAccessible(true);
                countdown.setInt(activity, 1);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
            h.assertTrue(!activity.tick(reader, level) && !activity.tick(reader, level), "完成后重入必须无效");
        }

        void tomorrow() {
            level.setDayTime(level.getDayTime() + 24000L);
        }
    }

    private static void fixture(GameTestHelper h, Consumer<Case> run) {
        var level = h.getLevel();
        long time = level.getDayTime();
        var town = new Town(UUID.randomUUID(), "Reading", "GameTest", level.dimension().location().toString(),
                h.absolutePos(new BlockPos(1, 0, 1)), h.absolutePos(new BlockPos(11, 3, 8)));
        town.addZone(TownWandMode.WORK, new TownZone(UUID.randomUUID(), "A",
                h.absolutePos(new BlockPos(1, 1, 2)), h.absolutePos(new BlockPos(6, 2, 6))));
        TownSaveData.get(level).add(town);
        try {
            level.setDayTime(8 * 24000L + 6000);
            for (int x = 1; x <= 11; ++x) for (int z = 1; z <= 8; ++z) {
                h.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
                for (int y = 1; y <= 3; ++y) h.setBlock(new BlockPos(x, y, z), Blocks.AIR);
            }
            h.setBlock(SHELF, Blocks.CHISELED_BOOKSHELF);
            Resident reader = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(3, 1, 4));
            reader.setNoAi(false);
            reader.setOnGround(true);
            reader.getIdentity().setTownId(town.id());
            reader.getStatus().setMood(50);
            var c = new Case(h, level, town, reader, h.absolutePos(SHELF));
            c.stock(0, new BookDraft.Idle(713L));
            run.accept(c);
        } finally {
            TownSaveData.get(level).remove(town.id().toString(), null);
            level.setDayTime(time);
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void readerCannotBorrowFromOutsideWall(GameTestHelper h) {
        fixture(h, c -> {
            var localShelf = new BlockPos(4, 1, 6);
            h.setBlock(localShelf, Blocks.CHISELED_BOOKSHELF.defaultBlockState().setValue(
                    net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING,
                    net.minecraft.core.Direction.SOUTH));
            var inside = c.level.getBlockEntity(h.absolutePos(localShelf));
            var book = c.rack().removeItem(0, 1);
            ((Container) inside).setItem(0, book);
            for (int x = 3; x <= 5; x++) {
                h.setBlock(new BlockPos(x, 1, 7), Blocks.GLASS);
                h.setBlock(new BlockPos(x, 2, 7), Blocks.GLASS);
            }
            c.reader.moveTo(h.absolutePos(new BlockPos(4, 1, 8)).getBottomCenter());
            var visit = new LibraryReadActivity(true);
            h.assertTrue(visit.start(c.reader, c.level)
                    && LeisurePositions.sharedRoom(c.level, c.reader, h.absolutePos(localShelf),
                            visit.readingStand()) != null, "取书站位属于同一个功能区");
            h.assertTrue(visit.tick(c.reader, c.level) && !visit.isReading()
                    && ((Container) inside).getItem(0).getCount() == 1
                    && c.reader.getMainHandItem().isEmpty(), "隔玻璃很近仍不得拿书");
            c.reader.moveTo(visit.readingStand().getBottomCenter());
            h.assertTrue(visit.tick(c.reader, c.level) && visit.isReading()
                    && c.reader.getMainHandItem().getCount() == 1, "走到馆内的合法站位才会借出");
            visit.abort(c.reader, c.level);
        });
    }

    @GameTest(template = ROOM)
    public static void originalShelfOnlyAfterReadAndLaterDay(GameTestHelper h) {
        fixture(h, c -> {
            var reader = c.reader;
            int count = reader.getKnowledge().totalBooksRead();
            c.finish(c.borrow());
            h.assertTrue(reader.getKnowledge().totalBooksRead() == count + 1
                    && reader.getKnowledge().hasReadSeed(713) && !c.rack().getItem(0).isEmpty()
                    && c.prior() == null, "读完只结算一次，归还当日不回望");
            c.tomorrow();
            h.assertTrue(c.shelf.equals(c.prior()), "后日仍能证明原架");
            c.stock(1, new BookDraft.Idle(714L));
            var again = new LibraryReadActivity(true);
            h.assertTrue(again.start(reader, c.level) && again.tick(reader, c.level)
                    && reader.lifeGestureAim() >>> 24 == LifeGestures.RECALL
                    && reader.getMainHandItem().isEmpty() && !c.rack().getItem(1).isEmpty(), "安全回望必须在取书前");
            var external = c.rack().getItem(1).copy();
            reader.setItemInHand(InteractionHand.MAIN_HAND, external);
            h.assertTrue(!again.tick(reader, c.level) && reader.lifeGestureAim() == 0
                    && reader.getMainHandItem() == external && reader.getKnowledge().totalBooksRead() == count + 1,
                    "中断只撤回动作，不回收外部持书，不重发收益");
            reader.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            again.abort(reader, c.level);
            c.borrow().abort(reader, c.level);
            h.setBlock(SHELF, Blocks.AIR);
            h.setBlock(SHELF, Blocks.CHISELED_BOOKSHELF);
            h.assertTrue(c.prior() == null, "同址重建不得认作旧书架");
        });
    }

    @GameTest(template = ROOM)
    public static void readingInterruptedOrAmbiguous(GameTestHelper h) {
        fixture(h, c -> {
            c.borrow().abort(c.reader, c.level);
            c.tomorrow();
            h.assertTrue(c.prior() == null && !c.reader.getKnowledge().hasReadSeed(713), "取消或归还不是完成");
            var real = c.borrow();
            c.town.addZone(TownWandMode.WORK, new TownZone(UUID.randomUUID(), "Overlap", c.shelf, c.shelf));
            c.finish(real);
            c.tomorrow();
            h.assertTrue(c.reader.getKnowledge().hasReadSeed(713) && c.prior() == null,
                    "跨区归属不清不投影，但读完仍生效");
        });
    }

    @GameTest(template = ROOM)
    public static void displacedReaderPausesWithoutDuplicatingBook(GameTestHelper h) {
        fixture(h, c -> {
            var activity = c.borrow();
            var reader = c.reader;
            int read = reader.getKnowledge().totalBooksRead();
            var book = reader.getMainHandItem();
            var stand = activity.readingStand();
            reader.moveTo(stand.getBottomCenter().add(-2, 0, 0));
            h.assertTrue(activity.tick(reader, c.level) && reader.getMainHandItem() == book
                    && c.rack().isEmpty() && reader.getKnowledge().totalBooksRead() == read,
                    "离开实际位置时暂停，不结算、不把书变回架上");
            reader.moveTo(stand.getBottomCenter());
            c.finish(activity);
            h.assertTrue(reader.getKnowledge().totalBooksRead() == read + 1
                    && reader.getMainHandItem().isEmpty() && c.rack().getItem(0).getCount() == 1,
                    "复位后只完成和归还一次");
        });
    }

    @GameTest(template = ROOM)
    public static void replacedMainHandIsNotRead(GameTestHelper h) {
        fixture(h, c -> {
            var activity = c.borrow();
            var other = new ItemStack(Items.APPLE);
            c.reader.setItemInHand(InteractionHand.MAIN_HAND, other);
            c.finish(activity);
            c.tomorrow();
            h.assertTrue(c.prior() == null && c.reader.getMainHandItem() == other
                    && c.rack().isEmpty() && !c.reader.getKnowledge().hasReadSeed(713), "不能结算、复制或错还书");
        });
    }

    @GameTest(template = ROOM)
    public static void skillProgressIsNotCompletion(GameTestHelper h) {
        fixture(h, c -> {
            var knowledge = c.reader.getKnowledge();
            int cost = Config.LEISURE_LITERACY_COST.get();
            for (int i = 0; i < cost; ++i) knowledge.onIdleBookFinished(1000L + i);
            var book = SpecialBookRegistry.byId(SpecialBookRegistry.SHIELD_FORMATION_ID);
            c.stock(1, book.draft());
            var read = c.borrow();
            h.assertTrue(c.rack().getItem(1).isEmpty() && read.tick(c.reader, c.level), "优先取技能书，累计进度");
            read.abort(c.reader, c.level);
            c.tomorrow();
            h.assertTrue(c.prior() == null && knowledge.progressOf(book.id()) == 1L, "进度不是完成");
            knowledge.progressSkillBook(book.id(), book.learnTicks() - 2);
            var last = c.borrow();
            h.assertTrue(!last.tick(c.reader, c.level) && knowledge.isLearned(book.id()), "本段学成");
            c.tomorrow();
            h.assertTrue(c.shelf.equals(c.prior()), "学成后才有依据");
        });
    }

    @GameTest(template = ROOM)
    public static void readingEvidenceAfterReload(GameTestHelper h) {
        fixture(h, c -> {
            var old = c.reader.saveWithoutId(new net.minecraft.nbt.CompoundTag());
            c.finish(c.borrow());
            var saved = c.reader.saveWithoutId(new net.minecraft.nbt.CompoundTag());
            c.tomorrow();
            var loaded = ModEntities.RESIDENT.get().create(c.level);
            loaded.load(old);
            var site = ReadingPlaces.source(loaded, c.level, c.shelf);
            h.assertTrue(site != null && ReadingPlaces.priorShelf(loaded, c.level, site, false) == null,
                    "未记录过阅读的旧档不补记");
            loaded.load(saved);
            site = ReadingPlaces.source(loaded, c.level, c.shelf);
            h.assertTrue(c.shelf.equals(ReadingPlaces.priorShelf(loaded, c.level, site, false)),
                    "重读实体 NBT 后仍可认出原架");
            loaded.setUUID(UUID.randomUUID());
            site = ReadingPlaces.source(loaded, c.level, c.shelf);
            h.assertTrue(ReadingPlaces.priorShelf(loaded, c.level, site, false) == null,
                    "不同身份不能借用旧证据");
        });
    }

    @GameTest(template = ROOM)
    public static void distinctPlacesDoNotCountRacks(GameTestHelper h) {
        fixture(h, c -> {
            c.finish(c.borrow());
            c.tomorrow();
            var second = new BlockPos(8, 1, 4);
            var extra = new BlockPos(6, 1, 6);
            h.setBlock(second, Blocks.CHISELED_BOOKSHELF);
            h.setBlock(extra, Blocks.CHISELED_BOOKSHELF);
            c.town.addZone(TownWandMode.WORK, new TownZone(UUID.randomUUID(), "B",
                    h.absolutePos(new BlockPos(7, 1, 2)), h.absolutePos(new BlockPos(11, 2, 6))));
            c.stock(1, new BookDraft.Idle(827L));
            for (var otherShelf : List.of(second, extra)) {
                var rack = (Container) c.level.getBlockEntity(h.absolutePos(otherShelf));
                rack.setItem(0, c.rack().getItem(1).copy());
            }
            var midpoint = h.absolutePos(new BlockPos(6, 1, 4));
            c.reader.setPos(midpoint.getX() + .5, midpoint.getY(), midpoint.getZ() + .5);
            var old = new ReadingPlaces.Candidate(c.shelf, 0);
            var more = new ReadingPlaces.Candidate(h.absolutePos(extra), 0);
            var other = new ReadingPlaces.Candidate(h.absolutePos(second), 0);
            var random = c.reader.getRandom();
            random.setSeed(417L);
            var expected = net.minecraft.util.RandomSource.create(417L);
            int hits = 0;
            for (int i = 0; i < 128; ++i) {
                var chosen = ReadingPlaces.choose(c.reader, c.level, List.of(old, more, other));
                boolean familiar = expected.nextInt(21) < 11;
                if (familiar) ++hits;
                h.assertTrue(chosen.equals(familiar ? old.pos() : other.pos()), "同区多架不增加票数");
            }
            h.assertTrue(hits > 0 && hits < 128, "两地均可选");
            // 再从正式选择入口发起，三个书架的相对距离都为 2；读取目标，不假称已自然抵达。
            int original = 0;
            for (int i = 0; i < 48; ++i) {
                var activity = new LibraryReadActivity(true);
                h.assertTrue(activity.start(c.reader, c.level), "等距可读");
                try {
                    var source = LibraryReadActivity.class.getDeclaredField("sourceShelf");
                    source.setAccessible(true);
                    BlockPos actual = (BlockPos) source.get(activity);
                    h.assertTrue(midpoint.distSqr(actual) == 4, "严格等距");
                    if (actual.equals(old.pos()) || actual.equals(more.pos())) ++original;
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                }
                activity.abort(c.reader, c.level);
            }
            h.assertTrue(original > 0 && original < 48, "自然入口在等距时确实使用选择器");
            c.level.setDayTime(c.level.getDayTime() + 14 * 24000L);
            h.assertTrue(c.prior() == null, "过期不再用于选择");
        });
    }
}
