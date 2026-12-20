package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModDataComponents;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.ModItems;
import com.bmf.bmfstown.alchemy.NauseaSecretLedger;
import com.bmf.bmfstown.book.BookDraft;
import com.bmf.bmfstown.book.SpecialBookRegistry;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.ScholarGoal;
import com.bmf.bmfstown.entity.WorkMode;
import com.bmf.bmfstown.entity.domain.KnowledgeState;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.leisure.LibraryReadActivity;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.TownZone;
import com.bmf.bmfstown.unlock.UnlockState;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

/** 秘传书的奖池键、物品内容键和跨镇研读。 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SecretBookTests {

    @GameTest(template = "smoketests.empty3x3x3")
    public static void secretKeysShareOneDefinitionAndLearning(GameTestHelper helper) {
        int count = 0;
        for (var book : SpecialBookRegistry.all().values()) {
            if (!(book.draft() instanceof BookDraft.Unlock draft)) continue;
            count++;
            String key = draft.bookId();
            helper.assertTrue(SpecialBookRegistry.byId(key) == book &&
                    !SpecialBookRegistry.all().containsKey(key), "成书键必须可查且不另占奖池：" + key);
            var knowledge = new KnowledgeState();
            helper.assertTrue(!knowledge.progressSkillBook(key, book.learnTicks() - 1), "未读完不可学成");
            knowledge.loadFrom(knowledge.save());
            helper.assertTrue(knowledge.progressSkillBook(book.id(), 1)
                    && knowledge.onSkillBookFinished(key, 0)
                    && !knowledge.onSkillBookFinished(book.id(), 0), "同书经两种键只结算一次");
            var old = new CompoundTag();
            var learned = new ListTag();
            learned.add(StringTag.valueOf(book.id()));
            old.put("Learned", learned);
            old.putString("Equipped", book.id());
            knowledge.loadFrom(old);
            helper.assertTrue(knowledge.isLearned(key) && !knowledge.progressSkillBook(key, 1)
                    && knowledge.equippedBookId().equals(book.id())
                    && knowledge.learnedBooks().equals(java.util.Set.of(book.id())), "旧档奖池键不可重学或改写");
        }
        helper.assertTrue(count >= 11 && SpecialBookRegistry.byId("unlock.alchemy.unregistered") == null,
                "既有秘传书目应完整，不能放行任意解锁键");
        helper.succeed();
    }

    /**
     * 构造条件：仅锁定甲镇的秘传掷骰，并将实际抽到的书稿快进到末段。
     * 从书墨入箱到成书上架、跨镇搬书、完整研读走生产路径；不注入成书、不调用强制学习。
     */
    @GameTest(template = "librarypracticetests.room9x4x9", batch = "nausea_secret", timeoutTicks = 400)
    public static void publishAndReadAcrossTowns(GameTestHelper helper) {
        var level = helper.getLevel();
        var from = AlchemyScaffold.prepareTown(helper, new BlockPos(1, 0, 1), new BlockPos(4, 0, 6), 0);
        var to = AlchemyScaffold.prepareTown(helper, new BlockPos(5, 0, 1), new BlockPos(8, 0, 6), 0);
        for (var town : java.util.List.of(from.town(), to.town())) {
            town.addZone(TownWandMode.WORK, new TownZone(UUID.randomUUID(), "图书馆", town.min(), town.max()));
        }
        var origin = from.town().id();
        var destination = to.town().id();
        var oldShelf = shelf(helper, 4);
        var newShelf = shelf(helper, 6);
        helper.setBlock(new BlockPos(3, 1, 3), Blocks.LECTERN);
        from.chest(helper).setItem(0, new ItemStack(Items.BOOK));
        from.chest(helper).setItem(1, new ItemStack(Items.INK_SAC));
        var writer = helper.spawn(ModEntities.RESIDENT.get(), new BlockPos(3, 1, 4));
        writer.getIdentity().setTownId(origin);
        writer.getIdentity().setProfession(ProfessionType.SCHOLAR);
        // Isolate the writing/lectern assertions from elective breaks.
        writer.getStatus().setAxis(com.bmf.bmfstown.entity.profile.PersonalityAxis.FOCUS, 50);
        writer.setWorkMode(WorkMode.WRITE, null, null);
        writer.syncClient();
        var local = NauseaSecretLedger.get(level).testOnlyUseLocalRolls(origin, 100, 0, 1);
        var goal = new ScholarGoal(writer);
        goal.start();
        for (int i = 0; i < 80 && writer.getWritingBook().isEmpty(); i++) goal.tick();
        var component = ModDataComponents.BOOK_CONTENT.get();
        var manuscript = writer.getWritingBook().get(component);
        String key = NauseaSecretLedger.NAUSEA_UNLOCK;
        helper.assertTrue(local.issuedCount() == 1 && manuscript != null && key.equals(manuscript.draft().bookId()),
                "必须由书墨实际抽出秘传书稿");
        writer.getWritingBook().set(component, manuscript.withProgressAdded(manuscript.target() - 10));
        for (int i = 0; i < 100 && !writer.getWritingBook().isEmpty(); i++) goal.tick();
        var finished = oldShelf.removeItem(0, 1);
        var unlocks = UnlockState.get(level);
        helper.assertTrue(finished.is(ModItems.FINISHED_BOOK.get()) && finished.get(component).isFinished()
                && unlocks.isUnlocked(origin, key) && !unlocks.isUnlocked(destination, key), "甲镇成书只解锁甲镇");

        newShelf.setItem(0, finished);
        var reader = helper.spawn(ModEntities.RESIDENT.get(), new BlockPos(6, 1, 4));
        reader.getIdentity().setTownId(destination);
        reader.syncClient();
        var knowledge = reader.getKnowledge();
        int cost = Config.LEISURE_LITERACY_COST.get();
        for (int i = 0; i < cost; i++) knowledge.onIdleBookFinished(i);
        for (int i = 0; i < 2100 && !knowledge.isLearned(key);) {
            var activity = new LibraryReadActivity();
            helper.assertTrue(activity.start(reader, level), "乙镇应能从书架取到秘传书");
            while (i++ < 2100 && activity.tick(reader, level)) {
                helper.assertTrue(!unlocks.isUnlocked(destination, key), "研读未完不可提前解锁");
            }
        }
        knowledge.loadFrom(knowledge.save());
        helper.assertTrue(knowledge.isLearned(key) && knowledge.literacy() == 0
                && knowledge.totalBooksRead() == cost + 1 && unlocks.isUnlocked(destination, key)
                && !new LibraryReadActivity().canStart(reader, level)
                && newShelf.getItem(0).is(ModItems.FINISHED_BOOK.get()), "乙镇读成后扣学识一次、独立解锁、原书归架");
        helper.succeed();
    }

    private static ChiseledBookShelfBlockEntity shelf(GameTestHelper helper, int x) {
        BlockPos pos = new BlockPos(x, 1, 5);
        helper.setBlock(pos, Blocks.CHISELED_BOOKSHELF);
        return (ChiseledBookShelfBlockEntity) helper.getLevel().getBlockEntity(helper.absolutePos(pos));
    }
}
