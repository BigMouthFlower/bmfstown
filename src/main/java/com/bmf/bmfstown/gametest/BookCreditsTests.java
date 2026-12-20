package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModDataComponents;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.ModItems;
import com.bmf.bmfstown.book.BookContent;
import com.bmf.bmfstown.book.BookCredits;
import com.bmf.bmfstown.book.BookDraft;
import com.bmf.bmfstown.book.BookLexicon;
import com.bmf.bmfstown.book.FinishedBookItem;
import com.bmf.bmfstown.book.SecondAuthors;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.ScholarGoal;
import com.bmf.bmfstown.entity.WorkMode;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.TraitType;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.TownZone;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class BookCreditsTests {
    private static Resident member(GameTestHelper h, UUID town, String name, int x) {
        Resident r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(x, 1, 4));
        r.getIdentity().setTownId(town);
        r.getTraitState().setTraitForCommand(TraitType.GHOSTWRITER);
        r.setCustomName(Component.literal(name));
        return r;
    }

    private static ItemStack roundTrip(GameTestHelper h, ItemStack original) {
        var registry = h.getLevel().registryAccess();
        ItemStack restored = ItemStack.parse(registry, original.save(registry)).orElseThrow();
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), registry);
        try {
            ItemStack.STREAM_CODEC.encode(buf, restored);
            ItemStack client = ItemStack.STREAM_CODEC.decode(buf);
            h.assertTrue(ItemStack.matches(client, original) && buf.readableBytes() == 0,
                    "书名、历史署名、身份及抄写者须完整跨越存档和网络");
            return client;
        } finally {
            buf.release();
        }
    }

    @GameTest(template = "librarypracticetests.room9x4x9")
    public static void originalUsesTownAuthorsIncludingUnloaded(GameTestHelper h) {
        var level = h.getLevel();
        var town = AlchemyScaffold.prepareTown(h, new BlockPos(1, 0, 1), new BlockPos(7, 0, 7), 0).town();
        town.addZone(TownWandMode.WORK, new TownZone(UUID.randomUUID(), "图书馆", town.min(), town.max()));
        h.setBlock(new BlockPos(3, 1, 3), Blocks.LECTERN);
        BlockPos shelfPos = new BlockPos(4, 1, 5);
        h.setBlock(shelfPos, Blocks.CHISELED_BOOKSHELF);
        var shelf = (ChiseledBookShelfBlockEntity) level.getBlockEntity(h.absolutePos(shelfPos));
        var writer = member(h, town.id(), "首作者", 3);
        var other = member(h, town.id(), "早先的名字", 5);
        other.setCustomName(Component.literal("同名"));
        var distant = member(h, town.id(), "同名", 6);
        var nonmember = member(h, UUID.randomUUID(), "别镇", 2);
        member(h, town.id(), "已移除", 7).discard();
        distant.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
        h.assertTrue(level.getEntity(distant.getUUID()) == null, "卸载的实体不应留在加载集");
        var data = SecondAuthors.get(level);
        var saved = SecondAuthors.load(data.save(new CompoundTag(), level.registryAccess()), level.registryAccess());
        var eligible = List.of(other.getUUID(), distant.getUUID()).stream().sorted().toList();
        h.assertTrue(new ArrayList<>(saved.contributors(level, writer).keySet()).equals(eligible),
                "索引重载后只含两个同名同镇人，不含本人、移除者和别镇人");

        writer.getIdentity().setProfession(ProfessionType.SCHOLAR);
        // Isolate the writing/lectern assertions from elective breaks.
        writer.getStatus().setAxis(com.bmf.bmfstown.entity.profile.PersonalityAxis.FOCUS, 50);
        writer.setWorkMode(WorkMode.WRITE, null, null);
        writer.getInventory().setItem(0, new ItemStack(Items.BOOK));
        writer.getInventory().setItem(1, new ItemStack(Items.INK_SAC));
        var goal = new ScholarGoal(writer);
        goal.start();
        for (int i = 0; i < 80 && writer.getWritingBook().isEmpty(); i++) goal.tick();
        var key = ModDataComponents.BOOK_CONTENT.get();
        ItemStack wip = writer.getWritingBook();
        h.assertTrue(wip.get(key) != null && wip.get(key).authors().equals(List.of("首作者")),
                "书稿尚未出版不能提前挂名");
        // 只固定书种并快进至末段。出版和书架存入由生产路径处理。
        wip.set(key, BookContent.startWriting(town.id(), "首作者", new BookDraft.Idle(301L), 2).withAnnotated());
        for (int i = 0; i < 80 && !writer.getWritingBook().isEmpty(); i++) goal.tick();
        ItemStack original = roundTrip(h, shelf.removeItem(0, 1));
        var authorKey = ModDataComponents.BOOK_CREDITS.get();
        var expected = new ArrayList<UUID>();
        expected.add(writer.getUUID());
        expected.addAll(eligible);
        h.assertTrue(original.get(key).authors().equals(List.of("首作者", "同名", "同名"))
                && original.get(authorKey).authorIds().equals(expected), "按身份去重，不能合并同名者");
        other.setCustomName(Component.literal("改名后"));
        nonmember.getIdentity().setTownId(town.id());
        nonmember.setCustomName(Component.literal("后来者"));
        writer.setCustomName(Component.literal("抄写时的名字"));
        writer.setWorkMode(WorkMode.COPY, null, null);
        shelf.setItem(0, original.copy());
        h.assertTrue(com.bmf.bmfstown.book.ScholarPlans.select(writer, original), "选取馆藏底本");
        writer.getInventory().setItem(1, new ItemStack(Items.BOOK));
        writer.getInventory().setItem(2, new ItemStack(Items.INK_SAC));
        goal.stop();
        goal.start();
        for (int i = 0; i < 80 && writer.getCopyingBook().isEmpty(); i++) goal.tick();
        ItemStack copyWip = writer.getCopyingBook();
        h.assertTrue(copyWip.get(key) != null && copyWip.get(key).annotated(), "抄写应继承底本批注");
        copyWip.set(key, copyWip.get(key).withProgressAdded(copyWip.get(key).target() - 1));
        for (int i = 0; i < 80 && !writer.getCopyingBook().isEmpty(); i++) goal.tick();
        goal.stop();
        ItemStack copy = roundTrip(h, shelf.removeItem(0, 1));
        h.assertTrue(Boolean.TRUE.equals(copy.get(ModDataComponents.BOOK_COPIED.get()))
                && copy.get(key).authors().equals(original.get(key).authors())
                && copy.get(authorKey).authorIds().equals(expected)
                && copy.get(authorKey).scribe().equals("抄写时的名字"), "改名不改旧书，抄本不重复发动特性或漏抄写者");
        ItemStack second = new ItemStack(ModItems.WRITING_BOOK.get());
        second.set(key, BookCredits.beginCopy(second, copy, other, 1, false).withProgressAdded(1));
        ItemStack last = roundTrip(h, BookCredits.finish(second, level, other));
        h.assertTrue(last.get(authorKey).scribeId().equals(other.getUUID())
                && last.get(key).authors().equals(original.get(key).authors())
                && last.get(key).annotated(), "再抄写只换抄写者，批注与底本署名沿袭");
        h.succeed();
    }

    @GameTest(template = "librarypracticetests.room9x4x9")
    public static void realContinuationAndOldCopy(GameTestHelper h) {
        UUID town = UUID.randomUUID();
        var first = member(h, town, "首作者", 2);
        var second = member(h, town, "续作者", 3);
        var key = ModDataComponents.BOOK_CONTENT.get();
        var wip = new ItemStack(ModItems.WRITING_BOOK.get());
        wip.set(key, BookContent.startWriting(town, "首作者", new BookDraft.Idle(4L), 1));
        BookCredits.beginOriginal(wip, first);
        BookCredits.contributed(wip, second);
        second.setCustomName(Component.literal("续作者改名"));
        BookCredits.contributed(wip, second);
        h.assertTrue(BookCredits.finish(wip, h.getLevel(), second).isEmpty(), "未写完不能出版");
        wip.set(key, wip.get(key).withProgressAdded(1));
        var published = roundTrip(h, BookCredits.finish(wip, h.getLevel(), second));
        h.assertTrue(published.get(key).authors().equals(List.of("首作者", "续作者")),
                "续写者改名后不能重署，原作者同样有特性也不能重复签名");

        var old = new ItemStack(ModItems.FINISHED_BOOK.get());
        var oldNames = List.of("原作者", "续写者", "抄工");
        old.set(key, new BookContent(town, oldNames, new BookDraft.Idle(42), 100, 100, true, true));
        var row = BookCredits.read(old, old.get(key));
        h.assertTrue(row.names().equals(oldNames.subList(0, 2)) && row.credits().scribe().equals("抄工")
                && old.get(key).authors().equals(oldNames), "旧闲书抄本恢复末位抄工但不改原物品");
        old.set(key, new BookContent(town, oldNames, new BookDraft.Perk("test_warrior", "warrior", 2, 2),
                100, 100, true, false));
        h.assertTrue(BookCredits.read(old, old.get(key)).names().equals(oldNames), "不能把普通实践完成当作抄本证据");
        old.set(ModDataComponents.BOOK_COPIED.get(), true);
        h.assertTrue(BookCredits.read(old, old.get(key)).names().equals(oldNames.subList(0, 2)),
                "旧技能书抄本按明确标识拆分抄写者");
        h.succeed();
    }

    @GameTest(template = "smoketests.empty3x3x3")
    public static void sixSynopsesAndLongByline(GameTestHelper h) {
        boolean[] seen = new boolean[6];
        for (long seed = 0; seed < 128; seed++) {
            int style = BookLexicon.deconstruct(seed).template();
            seen[style] = true;
            var title = (TranslatableContents) BookLexicon.title(seed).getContents();
            var intro = (TranslatableContents) BookLexicon.synopsis(seed).getContents();
            h.assertTrue(intro.getKey().equals("book.bmfstown.synopsis." + (char) ('a' + style))
                    && Arrays.equals(title.getArgs(), intro.getArgs()), "必须复用同一标题词位");
        }
        for (boolean covered : seen) h.assertTrue(covered, "六种句式须全部验证");
        var names = IntStream.range(0, 80).mapToObj(i -> "长署名" + i).toList();
        var stack = new ItemStack(ModItems.FINISHED_BOOK.get());
        stack.set(ModDataComponents.BOOK_CONTENT.get(), new BookContent(UUID.randomUUID(), names,
                new BookDraft.Idle(42), 200, 200, false, true));
        var book = roundTrip(h, stack);
        var tooltip = new ArrayList<Component>();
        book.getItem().appendHoverText(book, Item.TooltipContext.EMPTY, tooltip, TooltipFlag.NORMAL);
        var pages = FinishedBookItem.readPages(book);
        h.assertTrue(pages.size() == 1 && pages.getFirst().getString().contains(book.getHoverName().getString())
                && tooltip.size() == 2 && tooltip.stream().allMatch(c -> pages.getFirst().getString().contains(c.getString())),
                "题名、批注及署名统一，不另造两页闲书正文");
        var line = (TranslatableContents) tooltip.getLast().getContents();
        h.assertTrue(((Component) line.getArgs()[0]).getString().contains("长署名79"), "长名单不能截断");
        h.succeed();
    }
}
