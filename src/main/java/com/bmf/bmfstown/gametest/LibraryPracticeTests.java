package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModDataComponents;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.ModItems;
import com.bmf.bmfstown.book.BookContent;
import com.bmf.bmfstown.book.BookDraft;
import com.bmf.bmfstown.book.SpecialBookRegistry;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.chronicle.Chronicle;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.PracticeObserver;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.ScholarGoal;
import com.bmf.bmfstown.entity.WorkMode;
import com.bmf.bmfstown.entity.domain.ResidentLedger;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.SkillTiers;
import com.bmf.bmfstown.entity.profile.SkillType;
import com.bmf.bmfstown.leisure.LibraryReadActivity;
import com.bmf.bmfstown.leisure.ReadingCompletion;
import com.bmf.bmfstown.town.TownZone;
import com.bmf.bmfstown.town.TownWandMode;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;

import java.util.UUID;

/**
 * 学者侧两块收尾的用例（2026-11-07 用户委托）：
 * 还书清扫网（sweepOrphanBook 双分支）+ 跟随见习观察计数（PracticeObserver 双分支）。
 */
@GameTestHolder(BmfTown.MOD_ID)
public class LibraryPracticeTests {

    private static final BlockPos SHELF_REL = new BlockPos(5, 1, 5);
    private static final BlockPos LECTERN_REL = new BlockPos(3, 1, 3);

    /** 场景：镇 + 工作区（含雕纹书架）+ 一个镇民。 */
    private record Scene(Resident resident, ChiseledBookShelfBlockEntity shelf) {
    }

    private static Scene scene(GameTestHelper helper, boolean withShelf) {
        var s = com.bmf.bmfstown.gametest.AlchemyScaffold.prepareTown(
                helper, new BlockPos(1, 0, 1), new BlockPos(7, 0, 7), 0);
        ChiseledBookShelfBlockEntity shelf = null;
        if (withShelf) {
            helper.setBlock(SHELF_REL, Blocks.CHISELED_BOOKSHELF);
            s.town().zonesForWrite(TownWandMode.WORK).add(new TownZone(UUID.randomUUID(), "图书馆",
                    helper.absolutePos(new BlockPos(3, 0, 3)),
                    helper.absolutePos(new BlockPos(7, 3, 7))));
            helper.setBlock(LECTERN_REL, Blocks.LECTERN);
            shelf = (ChiseledBookShelfBlockEntity) helper.getLevel()
                    .getBlockEntity(helper.absolutePos(SHELF_REL));
        }
        Resident r = helper.spawn(com.bmf.bmfstown.ModEntities.RESIDENT.get(), new BlockPos(3, 1, 4));
        r.getIdentity().setTownId(s.town().id());
        r.syncClient();
        return new Scene(r, shelf);
    }

    /** 两人从同一架取同一本书：进度预置到倒数两刻，其余走活动的取书、研读、结算与还书。 */
    @GameTest(template = "room9x4x9", timeoutTicks = 400)
    public static void learnedBookIsPersonal(GameTestHelper helper) {
        Scene sc = scene(helper, true);
        var level = helper.getLevel();
        UUID town = sc.resident().getIdentity().townId();
        var other = helper.spawn(ModEntities.RESIDENT.get(), new BlockPos(4, 1, 5));
        other.getIdentity().setTownId(town);
        var readers = java.util.List.of(sc.resident(), other);
        var titles = java.util.List.of("御矢术", "剑盾术", "盾阵战术");
        int count = 0;
        for (String id : java.util.List.of(SpecialBookRegistry.SHIELD_MISSILE_GUARD_ID,
                SpecialBookRegistry.SHIELD_SWORD_AND_SHIELD_ID, SpecialBookRegistry.SHIELD_FORMATION_ID)) {
            var book = SpecialBookRegistry.byId(id);
            var stack = new ItemStack(ModItems.FINISHED_BOOK.get());
            stack.set(ModDataComponents.BOOK_CONTENT.get(), new BookContent(town, java.util.List.of("作者"),
                    book.draft(), 1000L, 1000L, true, false));
            sc.shelf().setItem(0, stack);
            for (Resident reader : readers) {
                reader.getIdentity().setProfession(ProfessionType.WARRIOR);
                reader.syncClient();
                var knowledge = reader.getKnowledge();
                for (int i = 0; i < Config.LEISURE_LITERACY_COST.get(); i++) {
                    knowledge.onIdleBookFinished(knowledge.totalBooksRead());
                }
                knowledge.progressSkillBook(id, book.learnTicks() - 2);
                var reading = new LibraryReadActivity();
                helper.assertTrue(reading.start(reader, level) && reading.tick(reader, level)
                        && !reader.getMainHandItem().isEmpty(), "应从书架取到技能书");
                helper.assertTrue(reading.tick(reader, level) && !knowledge.isLearned(id)
                        && reader.experiences().size() == count, "尚未学成不记经历");
                helper.assertTrue(!reading.tick(reader, level) && knowledge.isLearned(id)
                        && reader.experiences().size() == count + 1, "每人每本学成后各记一条");
                var experience = reader.experiences().getLast();
                var evidence = experience.evidence();
                helper.assertTrue(evidence != null && reader.getUUID().equals(evidence.actor())
                        && reader.getName().getString().equals(evidence.name()) && town.equals(evidence.town())
                        && level.dimension().location().toString().equals(evidence.dimension())
                        && reader.blockPosition().asLong() == evidence.position(), "只在学成时留本人及地点快照");
                helper.assertTrue(experience.text().equals("学会了《" + titles.get(count) + "》。")
                        && experience.day() == TownCalendar.absoluteDay(level), "学成书名和日期");
                var memory = reader.getMemoryState();
                helper.assertTrue(memory.save().getList("Firm", net.minecraft.nbt.Tag.TAG_COMPOUND).isEmpty(),
                        "学成不登记永久铭记");
                memory.loadFrom(memory.save());
                knowledge.loadFrom(knowledge.save());
                reader.syncClient();
                int beforeReplay = reader.getStatus().thoughts().size();
                helper.assertTrue(!ReadingCompletion.advanceSkillBook(reader, level, id, book.learnTicks())
                        && reader.getStatus().thoughts().size() == beforeReplay,
                        "重读已掌握技能不可重复完成或重复产生想法");
                helper.assertTrue(!new LibraryReadActivity().canStart(reader, level)
                        && !knowledge.onSkillBookFinished(id, 0) && reader.experiences().size() == count + 1
                        && reader.experiences().getLast().equals(experience), "读档、同步、重复结算不重记");
            }
            count++;
            helper.assertTrue(Chronicle.entries(level, town).size() == count
                    && Chronicle.has(level, town, "book:" + id), "镇上仅新增一次首见，不登记个人学成");
            sc.shelf().removeItem(0, 1);
        }
        helper.succeed();
    }

    /** 一本带 BOOK_CONTENT 的成书。 */
    private static ItemStack contentBook(UUID townId) {
        ItemStack book = new ItemStack(Items.WRITTEN_BOOK);
        book.set(ModDataComponents.BOOK_CONTENT.get(), BookContent.startWriting(
                townId, "作者", new BookDraft.Perk("alchemist.adept", "alchemist", 0, 3), 1000L));
        return book;
    }

    /** 还书清扫网：不在阅读状态的镇民，待还标记的书被送回登记书架。 */
    @GameTest(template = "room9x4x9", timeoutTicks = 400)
    public static void sweepReturnsOrphanBook(GameTestHelper helper) {
        Scene sc = scene(helper, true);
        ItemStack book = contentBook(sc.resident().getIdentity().townId());
        com.bmf.bmfstown.book.LibraryReturns.markPendingReturn(book);
        sc.resident().setItemInHand(InteractionHand.MAIN_HAND, book);
        LibraryReadActivity.sweepOrphanBook(sc.resident(), helper.getLevel(), false);
        if (!sc.resident().getMainHandItem().isEmpty()) {
            helper.fail("清扫后手没清空");
            return;
        }
        boolean shelved = false;
        for (int i = 0; i < sc.shelf().getContainerSize(); i++) {
            if (!sc.shelf().getItem(i).isEmpty()) {
                shelved = true;
            }
        }
        if (!shelved) {
            helper.fail("书没进书架");
            return;
        }
        helper.succeed();
    }

    /** 清扫网跳过：正在阅读的镇民，书本来就该在手里。 */
    @GameTest(template = "room9x4x9", timeoutTicks = 400)
    public static void sweepSkipsReadingResident(GameTestHelper helper) {
        Scene sc = scene(helper, true);
        sc.resident().setItemInHand(InteractionHand.MAIN_HAND,
                contentBook(sc.resident().getIdentity().townId()));
        LibraryReadActivity.sweepOrphanBook(sc.resident(), helper.getLevel(), true);
        if (sc.resident().getMainHandItem().isEmpty()) {
            helper.fail("阅读中的书被清走了");
            return;
        }
        helper.succeed();
    }

    /** 跟随见习：对口职业者每完成一次行为，卡点书计数 +1，满额解除卡点与跟随。 */
    @GameTest(template = "room9x4x9", timeoutTicks = 400)
    public static void practiceObservationClearsCheckpoint(GameTestHelper helper) {
        Scene sc = scene(helper, false);
        var worker = helper.spawn(com.bmf.bmfstown.ModEntities.RESIDENT.get(), new BlockPos(4, 1, 4));
        worker.getIdentity().setProfession(ProfessionType.ALCHEMIST);
        var scholar = sc.resident();
        scholar.getIdentity().setProfession(ProfessionType.SCHOLAR);
        scholar.syncClient(); // getProfession() 读同步快照——改完 identity 必须刷新
        scholar.setFollowResidentId(worker.getUUID());
        // 逐过滤器预断言：observe 的每个 continue 条件在测试环境都成立
        if (scholar.getProfession() != ProfessionType.SCHOLAR) {
            helper.fail("scholar 职业未生效");
            return;
        }
        if (!worker.getUUID().equals(scholar.getFollowResidentId())) {
            helper.fail("跟随目标未生效");
            return;
        }
        // 卡点书：进度 500/1000（≥50% = 卡住），实践目标 3 次未满
        ItemStack book = new ItemStack(Items.WRITTEN_BOOK);
        book.set(ModDataComponents.BOOK_CONTENT.get(), new BookContent(
                sc.resident().getIdentity().townId(), java.util.List.of("作者"),
                new BookDraft.Perk("alchemist.adept", "alchemist", 0, 3),
                500L, 1000L, false, false));
        scholar.setWritingBook(book);
        var wipCheck = scholar.getWritingBook().get(ModDataComponents.BOOK_CONTENT.get());
        if (wipCheck == null || !wipCheck.isStuck()) {
            helper.fail("卡点状态未生效: " + (wipCheck == null ? "无内容" : wipCheck.isStuck()));
            return;
        }

        for (int i = 1; i <= 3; i++) {
            PracticeObserver.observe(helper.getLevel(), worker, ProfessionType.ALCHEMIST);
            var current = scholar.getWritingBook().get(ModDataComponents.BOOK_CONTENT.get());
            helper.assertTrue(((BookDraft.Perk) current.draft()).practiceCount() == i,
                    "每次职业行为只增加一次计数");
            helper.assertTrue((scholar.getFollowResidentId() == null) == (i == 3),
                    "达到目标当次结束跟随");
        }
        var after = scholar.getWritingBook().get(ModDataComponents.BOOK_CONTENT.get());
        if (!(after.draft() instanceof BookDraft.Perk perk)) {
            helper.fail("书稿类型丢失");
            return;
        }
        if (perk.practiceCount() != 3) {
            helper.fail("实践计数应为 3: " + perk.practiceCount());
            return;
        }
        if (!after.checkpointPassed()) {
            helper.fail("3 次观察后卡点未解除");
            return;
        }
        if (scholar.getFollowResidentId() != null) {
            helper.fail("满额后未解除跟随");
            return;
        }
        helper.succeed();
    }

    @GameTest(template = "room9x4x9", timeoutTicks = 400)
    public static void scholarUsesRetainedCombatExperienceAndShelvesBook(GameTestHelper helper) {
        Scene sc = scene(helper, true);
        Resident scholar = prepareTestManuscript(sc.resident());
        int threshold = SkillTiers.floorXp(SkillTiers.MAX_TIER);
        scholar.getGrowth().setSkillXp(SkillType.COMBAT, threshold - 1);
        ScholarGoal goal = new ScholarGoal(scholar);
        goal.start();
        for (int i = 0; i < 25; i++) {
            goal.tick();
        }
        helper.assertTrue(scholar.getWritingBook().get(ModDataComponents.BOOK_CONTENT.get()).progress() == 12,
                "资历差一点仍停在 50%");

        scholar.getGrowth().setSkillXp(SkillType.COMBAT, threshold);
        advanceToPublication(goal, scholar);
        ItemStack result = sc.shelf().getItem(0);
        assertFinishedTestBook(helper, result);
        helper.assertTrue(scholar.getLedger().get(ResidentLedger.Keys.BOOKS_WRITTEN) == 1,
                "成书入架只结算一本");
        helper.succeed();
    }

    @GameTest(template = "room9x4x9", timeoutTicks = 400)
    public static void warriorMentorThirtyKillsResumeScholarAndDeliverWithFullBag(GameTestHelper helper) {
        Scene sc = scene(helper, true);
        Resident scholar = prepareTestManuscript(sc.resident());
        var warrior = helper.spawn(ModEntities.RESIDENT.get(), new BlockPos(4, 1, 4));
        warrior.getIdentity().setProfession(ProfessionType.WARRIOR);
        warrior.syncClient();
        helper.assertTrue(!PracticeObserver.assignMentor(scholar, warrior), "异镇导师不可指定");
        warrior.getIdentity().setTownId(scholar.getIdentity().townId());
        helper.assertTrue(PracticeObserver.assignMentor(scholar, warrior), "可指定对口的同镇导师");

        for (int attempt = 1; attempt <= 30; attempt++) {
            var zombie = helper.spawn(EntityType.ZOMBIE, new BlockPos(3, 1, 5));
            zombie.hurt(helper.getLevel().damageSources().mobAttack(warrior), 100.0F);
            zombie.discard();
            BookContent manuscript = scholar.getWritingBook().get(ModDataComponents.BOOK_CONTENT.get());
            helper.assertTrue(((BookDraft.Perk) manuscript.draft()).practiceCount() == attempt,
                    "击杀一次应增加一次见习，当前第 " + attempt + " 次");
            helper.assertTrue(manuscript.checkpointPassed() == (attempt == 30)
                            && (scholar.getFollowResidentId() == null) == (attempt == 30),
                    "第 30 次击杀必须同步解除卡点和跟随");
        }

        helper.setBlock(SHELF_REL, Blocks.AIR);
        for (int slot = 0; slot < scholar.getInventory().getContainerSize(); slot++) {
            scholar.getInventory().setItem(slot, new ItemStack(Items.COBBLESTONE, 64));
        }
        ScholarGoal goal = new ScholarGoal(scholar);
        goal.start();
        advanceToPublication(goal, scholar);
        var delivered = helper.getLevel().getEntitiesOfClass(ItemEntity.class, scholar.getBoundingBox().inflate(2),
                item -> item.getItem().is(ModItems.FINISHED_BOOK.get()));
        helper.assertTrue(delivered.isEmpty() && com.bmf.bmfstown.book.LibraryReturns.isPendingReturn(scholar.getMainHandItem()),
                "无书架且背包满时，空闲主手保管待还成书");
        assertFinishedTestBook(helper, scholar.getMainHandItem());
        helper.setBlock(SHELF_REL, Blocks.CHISELED_BOOKSHELF);
        com.bmf.bmfstown.book.LibraryReturns.sweepOrphanBook(scholar, helper.getLevel(), false);
        helper.assertTrue(scholar.getMainHandItem().isEmpty(), "恢复书架后补归档");
        var shelf = (net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity)
                helper.getLevel().getBlockEntity(helper.absolutePos(SHELF_REL));
        assertFinishedTestBook(helper, shelf.getItem(0));
        helper.assertTrue(scholar.getLedger().get(ResidentLedger.Keys.BOOKS_WRITTEN) == 1,
                "兜底交付同样只结算一本");
        helper.succeed();
    }

    /** 夹具只准备专业手稿，不向正式出版池添加书。 */
    @GameTest(template = "room9x4x9", timeoutTicks = 400)
    public static void dialecticsUsesSpecialtyInsteadOfCrafting(GameTestHelper helper) {
        Scene sc = scene(helper, true);
        Resident scholar = prepareTestManuscript(sc.resident());
        var growth = scholar.getGrowth();
        var draft = new BookDraft.Perk("alchemist.adept", "alchemist", 0, 3);
        scholar.getWritingBook().set(ModDataComponents.BOOK_CONTENT.get(), BookContent.startWriting(
                scholar.getIdentity().townId(), scholar.getName().getString(), draft, 24).withProgressAdded(12));
        int legend = SkillTiers.floorXp(SkillTiers.MAX_TIER);
        growth.setSkillXp(SkillType.CRAFTING, legend);
        growth.setPerkChoice(ProfessionType.SCHOLAR, com.bmf.bmfstown.entity.profile.Perks.NODE_S_ADEPT, "dialectics");
        var goal = new ScholarGoal(scholar);
        goal.start();
        for (int i = 0; i < 25; i++) goal.tick();
        helper.assertTrue(scholar.getWritingBook().get(ModDataComponents.BOOK_CONTENT.get()).progress() == 12
                && growth.skillXp(SkillType.SCHOLARSHIP) == 0, "合成传奇不能顶替炼金资历或提前结算");
        growth.setSkillXp(SkillType.ALCHEMY, legend);
        advanceToPublication(goal, scholar);
        int reward = Math.max(1, Config.SCHOLAR_XP_PER_SPECIAL_BOOK.get());
        helper.assertTrue(sc.shelf().getItem(0).is(ModItems.FINISHED_BOOK.get())
                && growth.skillXp(SkillType.ALCHEMY) == legend + reward
                && growth.skillXp(SkillType.SCHOLARSHIP) == reward
                && growth.skillXp(SkillType.CRAFTING) == legend, "辩证法按书稿专业和研学各结算一次");
        helper.succeed();
    }

    private static Resident prepareTestManuscript(Resident scholar) {
        scholar.getIdentity().setProfession(ProfessionType.SCHOLAR);
        scholar.setWorkMode(WorkMode.WRITE, null, null);
        scholar.syncClient();
        ItemStack manuscript = new ItemStack(ModItems.WRITING_BOOK.get());
        manuscript.set(ModDataComponents.BOOK_CONTENT.get(), BookContent.startWriting(
                scholar.getIdentity().townId(), scholar.getName().getString(),
                new BookDraft.Perk("test_warrior", "warrior", 0, 30), 24).withProgressAdded(12));
        scholar.setWritingBook(manuscript);
        return scholar;
    }

    private static void advanceToPublication(ScholarGoal goal, Resident scholar) {
        for (int i = 0; i < 120 && !scholar.getWritingBook().isEmpty(); i++) {
            goal.tick();
        }
    }

    private static void assertFinishedTestBook(GameTestHelper helper, ItemStack stack) {
        BookContent content = stack.get(ModDataComponents.BOOK_CONTENT.get());
        helper.assertTrue(stack.is(ModItems.FINISHED_BOOK.get()) && stack.getCount() == 1
                        && content != null
                        && content.isFinished() && content.draft() instanceof BookDraft.Perk perk
                        && perk.perkId().equals("test_warrior"),
                "应交付完整的一本试炼之卷");
    }

    /** 领域不对口：炼金工人的行为不会给"战士书"计数。 */
    @GameTest(template = "room9x4x9", timeoutTicks = 400)
    public static void practiceWrongProfessionIgnores(GameTestHelper helper) {
        Scene sc = scene(helper, false);
        var worker = helper.spawn(com.bmf.bmfstown.ModEntities.RESIDENT.get(), new BlockPos(4, 1, 4));
        worker.getIdentity().setProfession(ProfessionType.ALCHEMIST);
        var scholar = sc.resident();
        scholar.getIdentity().setProfession(ProfessionType.SCHOLAR);
        scholar.syncClient(); // getProfession() 读同步快照——改完 identity 必须刷新
        scholar.setFollowResidentId(worker.getUUID());
        ItemStack book = new ItemStack(Items.WRITTEN_BOOK);
        book.set(ModDataComponents.BOOK_CONTENT.get(), new BookContent(
                sc.resident().getIdentity().townId(), java.util.List.of("作者"),
                new BookDraft.Perk("warrior.adept", "warrior", 0, 3),
                500L, 1000L, false, false));
        scholar.setWritingBook(book);

        PracticeObserver.observe(helper.getLevel(), worker, ProfessionType.ALCHEMIST);

        var after = scholar.getWritingBook().get(ModDataComponents.BOOK_CONTENT.get());
        if (!(after.draft() instanceof BookDraft.Perk perk) || perk.practiceCount() != 0) {
            helper.fail("不对口职业被错误计数");
            return;
        }
        if (after.checkpointPassed() || scholar.getFollowResidentId() == null) {
            helper.fail("不对口观察不该有副作用");
            return;
        }
        helper.succeed();
    }
}
