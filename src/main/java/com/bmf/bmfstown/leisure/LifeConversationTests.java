package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.entity.profile.TraitType;
import com.bmf.bmfstown.preference.SocialPreferences;
import com.bmf.bmfstown.social.DialogEngine;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class LifeConversationTests {
    private static final String ROOM = "fireworkstests.room13x6x11";
    private static final String DATA = "bmfstown:life_topics_v1";
    private static final Friendships.Venue PLAZA = Friendships.Venue.PLAZA;

    private static Resident local(GameTestHelper h, UUID town, int index) {
        Resident r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(4 + index * 2, 1, 4));
        r.getIdentity().setTownId(town);
        // 此夹具只测试沟通协议；随机抽到有实际失忆周期的 Dylar 属于另一个验证维度。
        r.getTraitState().setTraitForCommand(com.bmf.bmfstown.entity.profile.TraitType.WANDERLUST);
        r.getStatus().setMood(50);
        r.getStatus().setAxis(PersonalityAxis.CURIOUS, 80);
        r.setOnGround(true);
        var root = new CompoundTag();
        var preferences = new CompoundTag();
        var ids = new ListTag();
        var tag = new CompoundTag();
        tag.putString("Id", SocialPreferences.admire(PersonalityAxis.values()[index], true));
        tag.putBoolean("Likes", true);
        ids.add(tag);
        preferences.put("Base", ids);
        preferences.putInt("Version", 1);
        root.put("PreferenceState", preferences);
        r.getPrefs().preferenceState().load(root, false);
        return r;
    }

    @GameTest(template = ROOM)
    public static void hearingDoesNotBecomeAnExperience(GameTestHelper h) {
        var level = h.getLevel();
        long time = level.getDayTime();
        try {
            level.setDayTime(6000);
            UUID town = UUID.randomUUID();
            Resident a = local(h, town, 0), b = local(h, town, 1), c = local(h, town, 2);
            h.assertTrue(LifeStories.choose(level, a, b, PLAZA) == null, "旧档无数据也不补经历");
            LifeStories.observedBuilding(level, a, ResourceLocation.parse("minecraft:oak_planks"));
            var telling = LifeStories.choose(level, a, b, PLAZA);
            h.assertTrue(telling != null && telling.kind() == LifeStories.Kind.BUILD
                    && telling.line(false) != null && telling.line(true) != null, "真实方块名可作谈资");
            telling.opened(level, a);
            h.assertTrue(telling.answered(level, a, b) && !telling.answered(level, a, b), "回应只结算一次");
            var receipt = b.getPersistentData().getCompound(DATA).getCompound("HeardFrom");
            h.assertTrue(receipt.getUUID("Source").equals(a.getUUID())
                    && receipt.getUUID("Id").equals(telling.token())
                    && "minecraft:oak_planks".equals(receipt.getString("Detail"))
                    && !receipt.contains("Pos") && !b.getPersistentData().getCompound(DATA).contains("BUILD"),
                    "明确指回原人原事，绝不写入自己的观察");
            h.assertTrue(LifeStories.choose(level, b, a, PLAZA) == null, "当日不急着再问");
            level.setDayTime(30000);
            h.assertTrue(LifeStories.choose(level, b, c, PLAZA) == null, "不能再转述给第三人");
            var follow = LifeStories.choose(level, b, a, PLAZA);
            h.assertTrue(follow != null && follow.revisit() && follow.token().equals(telling.token()), "隔日再遇原人");
            follow.opened(level, b);
            h.assertTrue(follow.answered(level, b, a) && !follow.answered(level, b, a), "问完不循环");
            level.setDayTime(54000);
            h.assertTrue(LifeStories.choose(level, b, a, PLAZA) == null
                    && LifeStories.choose(level, a, b, PLAZA) == null, "不重播");
        } finally {
            level.setDayTime(time);
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void factsDoNotSubstituteOrCrossTowns(GameTestHelper h) {
        var level = h.getLevel();
        long time = level.getDayTime();
        try {
            level.setDayTime(30000);
            UUID town = UUID.randomUUID();
            Resident a = local(h, town, 0), b = local(h, town, 1);
            LifeStories.witnessed(level, a, LifeStories.Kind.BOOK);
            h.assertTrue(LifeStories.choose(level, a, a, PLAZA) == null, "不能问自己");
            var old = LifeStories.choose(level, a, b, PLAZA);
            old.opened(level, a);
            b.getIdentity().setTownId(UUID.randomUUID());
            h.assertTrue(!old.stillValid(level, a, b), "换镇打断");
            b.getIdentity().setTownId(town);
            b.hurtTime = 1;
            h.assertTrue(!old.stillValid(level, a, b), "受伤打断");
            b.hurtTime = 0;
            LifeStories.witnessed(level, a, LifeStories.Kind.BOOK);
            h.assertTrue(!old.answered(level, a, b), "同类经历替换，旧交换不能继续");
            var replacement = LifeStories.choose(level, a, b, PLAZA);
            h.assertTrue(replacement != null && !replacement.token().equals(old.token()),
                    "同一天真正发生的新经历可以选择，旧开场不能消耗新事实");
            level.setDayTime(6000);
            h.assertTrue(LifeStories.choose(level, a, b, PLAZA) == null, "时钟回拨");
            level.setDayTime(150000);
            h.assertTrue(LifeStories.choose(level, a, b, PLAZA) == null, "过期");
        } finally {
            level.setDayTime(time);
        }
        h.succeed();
    }

    private static CompoundTag topics(Resident resident) {
        return resident.getPersistentData().getCompound(DATA);
    }

    private static CompoundTag oldTopic(GameTestHelper h, Resident owner, LifeStories.Kind kind,
                                        UUID token, long day, String detail) {
        var row = new CompoundTag();
        row.putUUID("Owner", owner.getUUID());
        row.putUUID("Town", owner.getIdentity().townId());
        row.putString("Dimension", h.getLevel().dimension().location().toString());
        row.putUUID("Id", token);
        row.putLong("Day", day);
        row.putLong("Tick", h.getLevel().getGameTime());
        row.putString("Subject", kind.name());
        row.putString("Detail", detail);
        return row;
    }

    private static void readLegacyTopics(Resident resident, CompoundTag shortTerm) {
        var save = resident.saveWithoutId(new CompoundTag());
        var persistent = save.getCompound("NeoForgeData");
        persistent.put(DATA, shortTerm);
        save.put("NeoForgeData", persistent);
        resident.load(save);
        // 第二次和第三次都用新版写出的真实存档，不重新注入旧字段。
        resident.load(resident.saveWithoutId(new CompoundTag()));
        resident.load(resident.saveWithoutId(new CompoundTag()));
    }

    @GameTest(template = ROOM)
    public static void legacyShortTermMemoryExpiresWithoutLossOfPermanentArchive(GameTestHelper h) {
        var level = h.getLevel();
        long oldTime = level.getDayTime();
        UUID town = UUID.randomUUID();
        var a = local(h, town, 0);
        var b = local(h, town, 1);
        var c = local(h, town, 2);
        try {
            long start = 11L, listened = start + 3L, follow = start + 4L;
            level.setDayTime(listened * 24000L + 6000);
            UUID book = new UUID(1L, 1L), build = new UUID(2L, 2L);
            var oldNarrator = new CompoundTag();
            var oldListener = new CompoundTag();
            var oldOtherListener = new CompoundTag();
            oldNarrator.putLong("Spoke", listened);
            oldListener.putLong("Spoke", follow); // 旧每日锁不影响后续有凭据的追问。
            var bookOrigin = oldTopic(h, a, LifeStories.Kind.BOOK, book, start, "");
            bookOrigin.putBoolean("Told", true);
            bookOrigin.putBoolean("Asked", true);
            bookOrigin.putUUID("To", b.getUUID());
            oldNarrator.put("BOOK", bookOrigin);
            var buildOrigin = oldTopic(h, a, LifeStories.Kind.BUILD, build, start, "minecraft:oak_planks");
            buildOrigin.putBoolean("Told", true);
            buildOrigin.putBoolean("Asked", true);
            buildOrigin.putUUID("To", c.getUUID());
            oldNarrator.put("BUILD", buildOrigin);
            var heardBook = oldTopic(h, b, LifeStories.Kind.BOOK, book, listened, "");
            heardBook.putUUID("Source", a.getUUID());
            oldListener.put("HeardFrom", heardBook);
            var heardBuild = oldTopic(h, c, LifeStories.Kind.BUILD, build, listened, "minecraft:oak_planks");
            heardBuild.putUUID("Source", a.getUUID());
            oldOtherListener.put("HeardFrom", heardBuild);

            var archive = c.getMemoryState();
            archive.addImpression("starving", (int) listened, 5, "");
            h.assertTrue(archive.addProgress("starving", (int) start, 5, 5)
                    && archive.remember("test:past_work", start, "在旧世界完成了一项工作", start - 1L),
                    "迁移前有永久铭记及独立人生经历");
            var expected = archive.experiences();
            readLegacyTopics(a, oldNarrator);
            readLegacyTopics(b, oldListener);
            readLegacyTopics(c, oldOtherListener);
            h.assertTrue(c.getMemoryState().impressions().size() == 1
                    && c.getMemoryState().hasFirmMemory("starving") && c.experiences().equals(expected),
                    "短期印象、永久铭记和旧经历同时保留，旧听闻不新增经历");
            h.assertTrue(LifeStories.choose(level, b, a, PLAZA) == null, "当日不提前追问");
            level.setDayTime(follow * 24000L + 6000);
            h.assertTrue(LifeStories.choose(level, b, c, PLAZA) == null, "重载仍不能向第三人传播");
            var callback = LifeStories.choose(level, b, a, PLAZA);
            h.assertTrue(callback != null && callback.revisit() && callback.token().equals(book), "旧回执仍能认原人原书");
            callback.opened(level, b);
            h.assertTrue(callback.answered(level, b, a) && !callback.answered(level, b, a), "旧回执真实回答后只结算一次");
            h.assertTrue(LifeStories.choose(level, b, a, PLAZA) == null
                    && LifeStories.choose(level, c, a, PLAZA) != null, "消费一个回执不牵连其他人的真实回执");
            h.assertTrue(topics(a).getCompound("BOOK").getLong("Day") == start,
                    "追问不刷新亲历原始日期");
            // 固定前一天的真实日结水位，下一次 tickDaily 必然真正跨日。
            a.getStatus().tickDaily(a, level);
            long cutoff = start + 5L;
            level.setDayTime(cutoff * 24000L + 6000);
            h.assertTrue(LifeStories.choose(level, c, a, PLAZA) == null, "听闻仍未满五天，原事已到期也必须阻止追问");
            var persisted = topics(a);
            var afterTick = oldTopic(h, a, LifeStories.Kind.FIRE, new UUID(3L, 3L), cutoff, "");
            var beforeTick = oldTopic(h, a, LifeStories.Kind.DRINK, new UUID(4L, 4L), cutoff, "");
            afterTick.putLong("Tick", level.getGameTime() - 120000L);
            beforeTick.putLong("Tick", level.getGameTime() - 119999L);
            persisted.put("FIRE", afterTick);
            persisted.put("DRINK", beforeTick);
            persisted.putString("LegacyOpaque", "保留与已过期经历无关的字段");
            var at = new com.bmf.bmfstown.entity.domain.RecentStoryMemory.Context(a.getUUID(), town,
                    level.dimension().location().toString(), cutoff, level.getGameTime());
            var recent = a.getMemoryState().recentStories();
            h.assertTrue(recent.latest(at, "FIRE") == null && recent.latest(at, "DRINK") != null
                    && persisted.contains("FIRE") && persisted.contains("BOOK"), "查不到已到期条目，但查询不偷偷改档");
            a.getStatus().tickDaily(a, level);
            h.assertTrue(!persisted.contains("FIRE") && !persisted.contains("BOOK") && !persisted.contains("BUILD")
                    && persisted.contains("DRINK") && persisted.contains("LegacyOpaque"),
                    "正式日结物理删到期行；119999刻仍留，120000刻删除，无关旧字段不受影响");
            c.getStatus().tickDaily(c, level);
            h.assertTrue(topics(c).contains("HeardFrom"), "原事过期不提前删除尚未到期的个人回执");
            level.setDayTime((listened + 5L) * 24000L + 6000);
            c.getStatus().tickDaily(c, level);
            c.load(c.saveWithoutId(new CompoundTag()));
            h.assertTrue(!topics(c).contains("HeardFrom")
                    && c.getMemoryState().impressions().stream().noneMatch(i -> i.type().equals("starving"))
                    && c.getMemoryState().firmMemoryDay("starving") == start && c.experiences().equals(expected)
                    && !c.getMemoryState().remember("test:past_work", follow, "重复经历"),
                    "回执到期后也物理清理，不碰永久记忆，跨日重载仍按稳定键去重");
        } finally {
            level.setDayTime(oldTime);
        }
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "multiStoryJournal", timeoutTicks = 850)
    public static void distinctSameDayStoriesReachDifferentPartnersAndSettle(GameTestHelper h) {
        var level = h.getLevel();
        long time = level.getDayTime();
        for (int x = 1; x <= 11; x++) for (int z = 1; z <= 8; z++) {
            h.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            for (int y = 1; y <= 3; y++) h.setBlock(new BlockPos(x, y, z), Blocks.AIR);
        }
        var town = new Town(UUID.randomUUID(), "Memory Plaza", "GameTest",
                level.dimension().location().toString(), h.absolutePos(new BlockPos(1, 0, 1)),
                h.absolutePos(new BlockPos(11, 3, 8)));
        // 全部合法站位彼此在六格内，检验谈资/结算而非随机场所几何。
        var zone = new com.bmf.bmfstown.town.TownZone(UUID.randomUUID(), "Plaza",
                h.absolutePos(new BlockPos(4, 1, 3)), h.absolutePos(new BlockPos(8, 1, 5)));
        town.addZone(com.bmf.bmfstown.town.TownWandMode.PLAZA, zone);
        TownSaveData.get(level).add(town);
        var a = local(h, town.id(), 0);
        var b = local(h, town.id(), 1);
        var c = local(h, town.id(), 2);
        var group = List.of(a, b, c);
        Runnable cleanup = () -> {
            for (Resident r : group) {
                r.getLeisureGoal().stop();
                r.discard();
            }
            TownSaveData.get(level).remove(town.id().toString(), null);
            level.setDayTime(time);
        };
        java.util.function.BiConsumer<Integer, Runnable> at = (delay, action) -> h.runAfterDelay(delay, () -> {
            try { action.run(); }
            catch (RuntimeException | AssertionError failure) {
                cleanup.run();
                throw failure;
            }
        });
        boolean scheduled = false;
        try {
            level.setDayTime(morningAtOrAfterFamiliarityWatermark(level));
            for (Resident r : group) {
                r.goalSelector.removeAllGoals(goal -> true);
                r.getIdentity().setProfession(com.bmf.bmfstown.entity.profile.ProfessionType.NONE);
                var goal = r.getLeisureGoal();
                h.assertTrue(goal.requestSocialTest(LeisureGoal.SocialTest.PLAZA, level) == LeisureGoal.TestResult.QUEUED
                        && goal.canUse(), "准备真实广场活动");
                var visit = (PlazaGatherActivity) goal.currentVisit();
                r.moveTo(visit.gatheringSpot().getBottomCenter());
                goal.tick();
                h.assertTrue(goal.gatheringIn(zone), "实际到达广场");
            }
            var scene = new LeisureConversation(PLAZA);
            long day = com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(level);
            var books = List.of(a, b);
            var jobs = List.of(a, c);
            var builds = List.of(c, b);
            ReadingCompletion.finishIdleBook(a, level, 187L, 3);
            topics(a).getCompound("BOOK").putUUID("Id", new UUID(1L, 1L));
            h.assertTrue(scene.talkAt(level, books, zone.id(), () -> 0)
                    && topics(a).getCompound("BOOK").getBoolean("Told"), "甲向乙开始讲真正读完的书");
            at.accept(60, () -> {
                h.assertTrue(scene.talkAt(level, books, zone.id(), () -> 0) && scene.awaitingReply(),
                        "乙的问题须有真实回答");
                // 同处广场本身可能合法累计熟悉日；这里单验会话尚未增加友情或写入听闻。
                h.assertTrue(Friendships.get(level).bond(a.getUUID(), b.getUUID()) == null
                        && !topics(b).contains("HeardFrom"), "必要第三句未说出，不能先增加友情或听闻");
            });
            at.accept(120, () -> {
                h.assertTrue(scene.talkAt(level, books, zone.id(), () -> 0) && !scene.awaitingReply(), "书籍交流完成");
                assertDailyConversation(h, a, b, town.id(), 1, 1);
                h.assertTrue(topics(b).getCompound("HeardFrom").getUUID("Source").equals(a.getUUID())
                        && !topics(b).contains("BOOK") && !topics(c).contains("HeardFrom"), "只让直接听者得知，未赋亲历");
            });
            at.accept(340, () -> {
                a.getIdentity().setProfession(com.bmf.bmfstown.entity.profile.ProfessionType.WORKER);
                LifeStories.worked(level, a);
                a.getIdentity().setProfession(com.bmf.bmfstown.entity.profile.ProfessionType.NONE);
                h.assertTrue(scene.talkAt(level, jobs, zone.id(), () -> 0)
                        && topics(a).getCompound("WORK").getBoolean("Told"), "同日甲可向另一个人分享真实工作");
            });
            at.accept(400, () -> h.assertTrue(scene.talkAt(level, jobs, zone.id(), () -> 0)
                    && scene.awaitingReply(), "工作经历的必要追问"));
            at.accept(460, () -> {
                h.assertTrue(scene.talkAt(level, jobs, zone.id(), () -> 0) && !scene.awaitingReply(), "工作交流完成");
                assertDailyConversation(h, a, c, town.id(), 1, 1);
                h.assertTrue(topics(c).getCompound("HeardFrom").getUUID("Source").equals(a.getUUID())
                        && !topics(c).contains("WORK"), "丙只有甲的工作听闻，不可转述");
            });
            at.accept(670, () -> {
                LifeStories.observedBuilding(level, c, ResourceLocation.parse("minecraft:granite"));
                h.assertTrue(scene.talkAt(level, builds, zone.id(), () -> 0)
                        && topics(c).getCompound("BUILD").getBoolean("Told"), "乙同日还能听到丙的另一真实故事");
            });
            at.accept(730, () -> h.assertTrue(scene.talkAt(level, builds, zone.id(), () -> 0)
                    && scene.awaitingReply(), "建筑见闻的必要追问"));
            at.accept(790, () -> {
                h.assertTrue(scene.talkAt(level, builds, zone.id(), () -> 0) && !scene.awaitingReply(), "建筑交流完成");
                assertDailyConversation(h, b, c, town.id(), 1, 1);
                h.assertTrue(day == com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(level)
                        && topics(b).getCompound("HeardFrom").getUUID("Source").equals(c.getUUID())
                        && !topics(b).contains("BUILD") && LifeStories.choose(level, a, b, PLAZA) == null,
                        "单槽替换为真实的最近听闻，原人同一事实仍不能重讲");
                cleanup.run();
                h.succeed();
            });
            scheduled = true;
        } finally {
            if (!scheduled) cleanup.run();
        }
    }

    @GameTest(template = ROOM)
    public static void seatedListenerOnlyAsks(GameTestHelper h) { campfire(h, 0); }

    @GameTest(template = ROOM)
    public static void interruptedListenerDoesNotClaim(GameTestHelper h) { campfire(h, 1); }

    @GameTest(template = ROOM)
    public static void busyListenerDoesNotClaim(GameTestHelper h) { campfire(h, 2); }

    @GameTest(template = ROOM)
    public static void nextDayAnswerLeavesOneNamedThought(GameTestHelper h) { campfire(h, 3); }

    @GameTest(template = ROOM)
    public static void plazaRejectsFurnitureAsFloor(GameTestHelper h) {
        var level = h.getLevel();
        var resident = local(h, UUID.randomUUID(), 0);
        var bad = h.absolutePos(new BlockPos(7, 2, 4));
        var good = bad.east();
        level.setBlockAndUpdate(bad.below(2), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(good.below(2), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(good.below(), Blocks.STONE.defaultBlockState());
        for (var block : List.of(Blocks.LANTERN, Blocks.OAK_FENCE, Blocks.OAK_SLAB)) {
            level.setBlockAndUpdate(bad.below(), block.defaultBlockState());
            h.assertTrue(level.getBlockState(bad.below()).is(block)
                    && !LeisurePositions.publicAvailable(level, resident, bad)
                    && !LeisurePositions.holdPublic(level, resident, bad), "No floating plaza slot above " + block);
        }
        try {
            for (var floor : List.of(Blocks.STONE, Blocks.DIRT_PATH, Blocks.FARMLAND)) {
                level.setBlockAndUpdate(good.below(), floor.defaultBlockState());
                h.assertTrue(LeisurePositions.publicAvailable(level, resident, good)
                        && LeisurePositions.holdPublic(level, resident, good), "Adjacent walkable floor: " + floor);
            }
            level.setBlockAndUpdate(good.below(), Blocks.OAK_SLAB.defaultBlockState());
            h.assertTrue(!LeisurePositions.holdPublic(level, resident, good), "A removed floor cannot renew its lease");
        } finally {
            LeisurePositions.release(level, resident, good);
        }
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "lifeSpectator", timeoutTicks = 270)
    public static void boutNeedsPresentWitness(GameTestHelper h) {
        sparScene(h, 0);
    }

    @GameTest(template = ROOM, batch = "lifeSparBlocked", timeoutTicks = 270)
    public static void interruptedSparringCannotPay(GameTestHelper h) {
        sparScene(h, 1);
    }

    @GameTest(template = ROOM, batch = "lifeSparGone", timeoutTicks = 270)
    public static void lostWitnessCannotRemember(GameTestHelper h) {
        sparScene(h, 2);
    }

    @GameTest(template = ROOM, batch = "lifeSparFloor", timeoutTicks = 270)
    public static void missingSupportStopsTheSignal(GameTestHelper h) {
        sparScene(h, 3);
    }

    @GameTest(template = ROOM, batch = "lifeSparBlind", timeoutTicks = 270)
    public static void obstructedSpectatorMissesResult(GameTestHelper h) {
        sparScene(h, 4);
    }

    @GameTest(template = ROOM, batch = "lifeSparTurn", timeoutTicks = 270)
    public static void lookingAwayAtSettlementMissesResult(GameTestHelper h) {
        sparScene(h, 5);
    }

    @GameTest(template = ROOM, batch = "lifeSparUsing", timeoutTicks = 270)
    public static void activeItemUsePreemptsSpectating(GameTestHelper h) {
        sparScene(h, 6);
    }

    private static void sparScene(GameTestHelper h, int mode) {
        var level = h.getLevel();
        long time = level.getDayTime();
        float rain = level.getRainLevel(1);
        var spot = h.absolutePos(new BlockPos(5, 1, 4));
        var min = spot.offset(-4, 0, -3);
        var max = spot.offset(4, 0, 5);
        for (BlockPos pos : BlockPos.betweenClosed(min.below(), max.below())) {
            level.setBlockAndUpdate(pos.immutable(), Blocks.STONE.defaultBlockState());
        }
        var town = new Town(UUID.randomUUID(), "Square", "GameTest", level.dimension().location().toString(),
                min.below(), max.above(2));
        var plaza = new com.bmf.bmfstown.town.TownZone(UUID.randomUUID(), "Square", min, max);
        town.addZone(com.bmf.bmfstown.town.TownWandMode.PLAZA, plaza);
        TownSaveData.get(level).add(town);
        Resident a = local(h, town.id(), 0), b = local(h, town.id(), 1);
        Resident watcher = local(h, town.id(), 2), passer = local(h, town.id(), 3);
        Runnable cleanup = () -> {
            for (Resident participant : List.of(a, b, watcher)) participant.getLeisureGoal().stop();
            TownSaveData.get(level).remove(town.id().toString(), null);
            level.setDayTime(time);
            level.setRainLevel(rain);
        };
        boolean scheduled = false;
        try {
            level.setDayTime(6000);
            level.setRainLevel(0);
            passer.moveTo(spot.north(2).getBottomCenter());
            passer.setNoAi(true);
            for (Resident participant : List.of(a, b, watcher)) {
                participant.setNoAi(false);
                participant.goalSelector.removeAllGoals(goal -> true);
                var goal = participant.getLeisureGoal();
                h.assertTrue(goal.requestSocialTest(LeisureGoal.SocialTest.PLAZA, level) == LeisureGoal.TestResult.QUEUED
                        && goal.canUse(), "在同一广场各自取得独立站位");
                goal.start();
                var stand = ((PlazaGatherActivity) goal.currentVisit()).gatheringSpot();
                participant.moveTo(stand.getBottomCenter());
                goal.tick();
                h.assertTrue(goal.gatheringIn(plaza), "已参加聚会");
                LeisurePositions.release(level, participant, stand);
            }
            a.moveTo(spot.getBottomCenter());
            b.moveTo(spot.getBottomCenter());
            h.assertTrue(!Sparring.inPosition(a, b), "重叠不能开始预告");
            b.moveTo(spot.east(2).getBottomCenter());
            watcher.moveTo(spot.south(3).getBottomCenter());
            watcher.getStatus().setAxis(PersonalityAxis.SOCIAL, 100);
            watcher.getStatus().setAxis(PersonalityAxis.CURIOUS, 100);
            watcher.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, a.getEyePosition());
            long day = com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(level);
            var bout = new Sparring(a.getUUID(), b.getUUID());
            a.getLeisureGoal().joinSparring(bout);
            b.getLeisureGoal().joinSparring(bout);
            int prep = com.bmf.bmfstown.config.Config.SPARRING_PREP_ENABLED.get()
                    ? com.bmf.bmfstown.config.Config.SPARRING_PREP_SECONDS.get() * 20 : 0;
            int end = prep + 20;
            watcher.setYHeadRot(190F);
            watcher.setXRot(0F);
            var hand = net.minecraft.world.InteractionHand.MAIN_HAND;
            var apple = net.minecraft.world.item.Items.APPLE.getDefaultInstance();
            watcher.setItemInHand(hand, apple);
            h.assertTrue(!watcher.isPublicWatchUnsafe(), "手里有苹果并不等于正在进食");
            h.assertTrue(bout.tick(a, level, plaza, day), "双方就位");
            h.assertTrue(watcher.getMainHandItem() == apple, "围观不能丢弃或换掉手中物品");
            for (int i = 1; i <= end; i++) {
                int age = i;
                h.runAfterDelay(age, () -> {
                    boolean clean = true;
                    try {
                        if (age == Math.max(1, prep)) {
                            if (mode == 1) level.setBlockAndUpdate(spot.east().above(), Blocks.STONE.defaultBlockState());
                            if (mode == 2) watcher.getLeisureGoal().stop();
                            if (mode == 3) level.setBlockAndUpdate(spot.below(), Blocks.AIR.defaultBlockState());
                        }
                        if (age == end) {
                            if (mode == 4) level.setBlockAndUpdate(spot.south(2).above(), Blocks.STONE.defaultBlockState());
                            if (mode == 5) watcher.setYHeadRot(0F);
                            if (mode == 6) {
                                watcher.setItemInHand(hand, apple);
                                watcher.startUsingItem(hand);
                                h.assertTrue(watcher.isUsingItem() && watcher.isPublicWatchUnsafe(),
                                        "持有与正在使用必须区分");
                            }
                        }
                        bout.tick(a, level, plaza, day);
                        bout.tick(b, level, plaza, day);
                        watcher.getLeisureGoal().tick();
                        boolean interrupted = mode == 1 || mode == 3;
                        if (age < end || interrupted) {
                            h.assertTrue(!bout.isSettled() && a.getStatus().lastSparDay() != day
                                    && b.getStatus().lastSparDay() != day && !a.getPersistentData().getCompound(DATA).contains("SPAR")
                                    && !b.getPersistentData().getCompound(DATA).contains("SPAR")
                                    && !watcher.getPersistentData().getCompound(DATA).contains("WATCH"),
                                    "未分胜负不发放收益或谈资：" + age);
                        }
                        if (age == end) {
                            if (interrupted) {
                                h.assertTrue(bout.isDone(), "视线或地面中断须释放");
                            } else {
                                h.assertTrue(bout.isSettled() && watcher.getPersistentData().getCompound(DATA).contains("WATCH")
                                        == (mode == 0), "只有真实在场的观察者可谈起：" + mode);
                                h.assertTrue(a.getPersistentData().getCompound(DATA).contains("SPAR")
                                        && b.getPersistentData().getCompound(DATA).contains("SPAR")
                                        && !watcher.getPersistentData().getCompound(DATA).contains("SPAR"), "参赛与围观经历分开");
                                for (Resident nonWitness : List.of(a, b, passer)) {
                                    h.assertTrue(!nonWitness.getPersistentData().getCompound(DATA).contains("WATCH"),
                                            "当事人和仅路过的人不能冒充目击者");
                                }
                            }
                            h.succeed();
                        }
                        clean = age == end;
                    } finally {
                        if (clean) cleanup.run();
                    }
                });
            }
            scheduled = true;
        } finally {
            if (!scheduled) cleanup.run();
        }
    }

    @GameTest(template = ROOM)
    public static void mealsAreNotATownWideChorus(GameTestHelper h) {
        var level = h.getLevel();
        var town = UUID.randomUUID();
        Resident a = local(h, town, 0), b = local(h, town, 1), c = local(h, town, 2);
        for (var r : List.of(a, b, c)) LifeStories.ate(level, r, net.minecraft.world.item.Items.APPLE.getDefaultInstance());
        var first = LifeStories.choose(level, a, b, PLAZA);
        h.assertTrue(first != null && LifeStories.choose(level, c, b, PLAZA) != null, "只选题不占用");
        first.opened(level, a);
        h.assertTrue(LifeStories.choose(level, c, b, PLAZA) == null, "同镇同食物不可并发复述");
        LifeStories.ate(level, c, net.minecraft.world.item.Items.BREAD.getDefaultInstance());
        h.assertTrue(LifeStories.choose(level, c, b, PLAZA) == null, "换食物也不能立刻复述");
        var other = UUID.randomUUID();
        b.getIdentity().setTownId(other);
        c.getIdentity().setTownId(other);
        LifeStories.ate(level, b, net.minecraft.world.item.Items.APPLE.getDefaultInstance());
        LifeStories.ate(level, c, net.minecraft.world.item.Items.APPLE.getDefaultInstance());
        h.assertTrue(LifeStories.choose(level, c, b, PLAZA) != null, "另一镇不受影响");
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void personalExperiencesRequireRealSubjects(GameTestHelper h) {
        var level = h.getLevel();
        UUID town = UUID.randomUUID();
        Resident a = local(h, town, 0), b = local(h, town, 1);
        a.getIdentity().setProfession(com.bmf.bmfstown.entity.profile.ProfessionType.NONE);
        LifeStories.ate(level, a, net.minecraft.world.item.ItemStack.EMPTY);
        LifeStories.worked(level, a);
        h.assertTrue(LifeStories.choose(level, a, b, PLAZA) == null, "无实物、无职业不能留下谈资");
        LifeStories.ate(level, a, net.minecraft.world.item.Items.BREAD.getDefaultInstance());
        LifeStories.ate(level, b, net.minecraft.world.item.Items.BREAD.getDefaultInstance());
        h.assertTrue(LifeStories.choose(level, a, b, PLAZA, LifeStories.Kind.MEAL) == null,
                "同场刚谈过同类经历时不紧接着再讲，也不消耗它");
        var meal = LifeStories.choose(level, a, b, PLAZA);
        h.assertTrue(meal != null && meal.kind() == LifeStories.Kind.MEAL
                && "minecraft:bread".equals(meal.detail()), "只保留本人实际食物种类");
        a.getIdentity().setProfession(com.bmf.bmfstown.entity.profile.ProfessionType.WORKER);
        LifeStories.worked(level, a);
        a.getIdentity().setProfession(com.bmf.bmfstown.entity.profile.ProfessionType.NONE);
        var work = LifeStories.choose(level, a, b, PLAZA);
        h.assertTrue(work != null && work.kind() == LifeStories.Kind.WORK && "worker".equals(work.detail()),
                "工作快照不随改职漂移，同刻不被吃饭占掉");
        work.opened(level, a);
        h.assertTrue(work.answered(level, a, b) && !work.answered(level, a, b), "原事原人只答一次");
        h.assertTrue(!b.getPersistentData().getCompound(DATA).contains("WORK")
                && !Friendships.get(level).hasMet(a.getUUID(), b.getUUID()), "听者无工作经历、不多领友谊");
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void extraReplyBeatCannotOpenAnotherExchange(GameTestHelper h) {
        var level = h.getLevel();
        var chat = new LeisureConversation(PLAZA);
        UUID town = UUID.randomUUID(), place = UUID.randomUUID();
        Resident a = local(h, town, 0), b = local(h, town, 1);
        for (var r : List.of(a, b)) r.getMemoryState().addImpression("starving", 1, 35, "");
        int step = com.bmf.bmfstown.config.Config.PLAZA_TALK_INTERVAL.get();
        long now = level.getGameTime();
        int delay = Math.min(step, 60);
        h.assertTrue(chat.talkAt(level, List.of(a, b), place, () -> 0), "仅有相同印象时正常开场");
        h.assertTrue(chat.due(now + delay), "有待答时保留回应拍");
        chat.interrupt();
        h.assertTrue(!chat.awaitingReply() && chat.due(now + delay) == ((now + delay) % step == 0),
                "中断后只有常规交谈拍，不能发起额外交谈");
        h.assertTrue(!Friendships.get(level).hasMet(a.getUUID(), b.getUUID()), "中断不开关系记录");
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "lifeWeather")
    public static void sunshineIsNotAnEcho(GameTestHelper h) {
        var level = h.getLevel();
        float rain = level.getRainLevel(1), thunder = level.getThunderLevel(1);
        UUID town = UUID.randomUUID();
        var a = local(h, town, 0);
        var b = local(h, town, 1);
        try {
            level.setRainLevel(0);
            level.setThunderLevel(0);
            for (var r : List.of(a, b)) {
                r.moveTo(r.getX(), 150, r.getZ());
                r.getMemoryState().addImpression("weather_neutral", 1, 35, "");
            }
            var chat = new LeisureConversation(PLAZA);
            var place = UUID.randomUUID();
            var group = List.of(a, b);
            try (var ear = new com.bmf.bmfstown.gametest.SpeechTests.Ear(level, a.position())) {
                h.assertTrue(chat.talkAt(level, group, place, () -> 0) && chat.talkAt(level, group, place, () -> 0), "晴天确有问答");
                var lines = ear.lines();
                h.assertTrue(lines.size() == 2 && lines.getFirst().conversationId() == lines.getLast().conversationId()
                        && !lines.getFirst().body().equals(lines.getLast().body()), "接话不是逐字重播开场");
                h.assertTrue(a.getPersistentData().contains("bmfstown:weather_chat")
                        && b.getPersistentData().contains("bmfstown:weather_chat"), "换主持人不抹掉当天寒暄");
            }
        } finally {
            level.setRainLevel(rain);
            level.setThunderLevel(thunder);
            a.discard();
            b.discard();
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void bookCommentLimitsOnlySuccessfulLines(GameTestHelper h) {
        Resident r = local(h, UUID.randomUUID(), 0);
        h.assertTrue(LibraryReadActivity.mayComment(r, 0, "idle:3"), "旧档没有禁言");
        r.getPersistentData().putLong("bmfstown:reading_comment", 10);
        r.getPersistentData().putString("bmfstown:last_book", "idle:3");
        h.assertTrue(!LibraryReadActivity.mayComment(r, 1209, "idle:4")
                && LibraryReadActivity.mayComment(r, 1210, "idle:4"), "不同书间隔一分钟");
        h.assertTrue(!LibraryReadActivity.mayComment(r, 24009, "idle:3")
                && LibraryReadActivity.mayComment(r, 24010, "idle:3"), "连续读同一本书至少间隔两万四千刻");
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void seatedClosingTurnIsRealAndSingle(GameTestHelper h) { campfire(h, 4); }

    @GameTest(template = ROOM)
    public static void noClosingAfterInterruptedQuestion(GameTestHelper h) { campfire(h, 5); }

    @GameTest(template = ROOM)
    public static void curiousListenerCanChooseARealQuestion(GameTestHelper h) { campfire(h, 6); }

    @GameTest(template = ROOM)
    public static void ordinaryListenerMayChooseSilenceOnTheSameDraw(GameTestHelper h) { campfire(h, 7); }

    // Require two complete independent fixtures, not retries until a particular topic happens to win.
    @GameTest(template = ROOM, attempts = 2, requiredSuccesses = 2)
    public static void truePersonalInterestCanCompeteWithTrueExperience(GameTestHelper h) { campfire(h, 8); }

    @GameTest(template = ROOM)
    public static void briefActualVisitSelectsAnswerableExchange(GameTestHelper h) { campfire(h, 9); }

    @GameTest(template = ROOM)
    public static void visitEndingAtReplyBoundaryDoesNotOpen(GameTestHelper h) { campfire(h, 10); }

    @GameTest(template = ROOM)
    public static void neutralPreferenceListenerCanStaySilentWithoutRelationshipCredit(GameTestHelper h) {
        campfire(h, 11);
    }

    @GameTest(template = ROOM)
    public static void oncePerSceneAndTwoPeopleCanRemainQuiet(GameTestHelper h) {
        var level = h.getLevel();
        var town = UUID.randomUUID();
        var a = local(h, town, 0);
        var b = local(h, town, 1);
        var c = local(h, town, 2);
        for (var r : List.of(a, b, c)) {
            r.getMemoryState().addImpression("starving", 1, 35, "");
            r.getStatus().setAxis(PersonalityAxis.EXPRESSION, 0);
        }
        var chat = new LeisureConversation(PLAZA);
        var site = UUID.randomUUID();
        var draws = new java.util.concurrent.atomic.AtomicInteger();
        try (var ear = new com.bmf.bmfstown.gametest.SpeechTests.Ear(level, a.position())) {
            h.assertTrue(!chat.talkAt(level, List.of(a, b, c), site, () -> {
                draws.incrementAndGet();
                return .99;
            }) && draws.get() == 1 && ear.lines().isEmpty(), "三人场所只抽一次，失败不换人补抽");
            h.assertTrue(chat.talkAt(level, List.of(a, b), site, () -> 0), "让两人真实开口");
            h.assertTrue(!chat.talkAt(level, List.of(a, b), site, () -> .99)
                    && ear.lines().size() == 1 && !chat.awaitingReply()
                    && !Friendships.get(level).hasMet(a.getUUID(), b.getUUID()),
                    "只有两人也要判接话；无声回应不伪造台词、初识或关系进度");
            h.assertTrue(a.lifeEmote() != 0 || b.lifeEmote() != 0, "好奇听者无声疑惑确实写入同步表态");
        }
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 260)
    public static void listenerClearingMouthLockByNextTurnCanParticipate(GameTestHelper h) {
        var level = h.getLevel();
        var town = UUID.randomUUID();
        var a = local(h, town, 0);
        var b = local(h, town, 1);
        for (var r : List.of(a, b)) {
            r.setNoAi(true);
            r.getMemoryState().addImpression("starving", 1, 35, "");
        }
        var chat = new LeisureConversation(PLAZA);
        var site = UUID.randomUUID();
        long now = level.getGameTime();
        h.assertTrue(DialogEngine.sayDirect(b, Component.literal("…")), "事先的正常发言成功");
        h.runAfterDelay(150, () -> h.assertTrue(!DialogEngine.isMouthFree(b, now + 150)
                && chat.talkAt(level, List.of(a, b), site, () -> 0) && chat.awaitingReply(),
                "听者现在嘴忙，但三秒后可以接话，不应错过真实机会"));
        h.runAfterDelay(211, () -> {
            h.assertTrue(chat.talkAt(level, List.of(a, b), site, () -> 0)
                            && Friendships.get(level).hasMet(a.getUUID(), b.getUUID()),
                    "到期的嘴忙不挡住实际口头回应与正常结算");
            h.succeed();
        });
    }

    @GameTest(template = ROOM)
    public static void sixBlocksSightAndElevationAreIndependent(GameTestHelper h) {
        var town = UUID.randomUUID();
        var a = local(h, town, 0);
        var b = local(h, town, 1);
        b.moveTo(a.getX() + 6, a.getY(), a.getZ());
        h.assertTrue(LeisureConversation.eligiblePartner(a, b), "六格含边界");
        b.moveTo(a.getX() + 6.001, a.getY(), a.getZ());
        h.assertTrue(!LeisureConversation.eligiblePartner(a, b), "超过六格不接话");
        b.moveTo(a.getX() + 2, a.getY() + 1.26, a.getZ());
        h.assertTrue(!LeisureConversation.eligiblePartner(a, b), "过大楼层差即使看见也不接话");
        b.moveTo(a.getX() + 2, a.getY(), a.getZ());
        for (int y = 1; y <= 3; y++) h.setBlock(new BlockPos(5, y, 4), Blocks.STONE);
        h.assertTrue(!LeisureConversation.eligiblePartner(a, b), "墙面遮挡不能接话");
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void closingAuthorityCannotBeReplayed(GameTestHelper h) {
        var town = UUID.randomUUID();
        var a = local(h, town, 0);
        var b = local(h, town, 1);
        var c = local(h, town, 2);
        var first = Component.translatable("dialog.bmfstown.life.drink.share");
        var question = Component.translatable("dialog.bmfstown.life.drink.ask");
        var answer = Component.translatable("dialog.bmfstown.life.drink.answer");
        long id = DialogEngine.newConversationId();
        h.assertTrue(DialogEngine.sayDirect(a, first, id) && !DialogEngine.freshLine(a, first)
                && DialogEngine.freshLine(b, first), "原话只登记给实际发言者");
        var closing = DialogEngine.ask(a, b, id, question, answer);
        h.assertTrue(closing != null && !DialogEngine.sayDirect(a, answer, id)
                && !closing.finish(a, c, id) && !closing.finish(a, b, id + 1)
                && closing.finish(a, b, id) && !closing.finish(a, b, id),
                "只有本段、本对、预定答案可绕过一次自身嘴忙");
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "unifiedConversationClock", timeoutTicks = 630)
    public static void pairCooldownUsesLastTurnAndBlocksDifferentTopic(GameTestHelper h) {
        var level = h.getLevel();
        for (int x = 1; x <= 11; x++) for (int z = 1; z <= 8; z++) {
            h.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            for (int y = 1; y <= 3; y++) h.setBlock(new BlockPos(x, y, z), Blocks.AIR);
        }
        var town = new Town(UUID.randomUUID(), "Clock", "GameTest", level.dimension().location().toString(),
                h.absolutePos(new BlockPos(1, 0, 1)), h.absolutePos(new BlockPos(11, 3, 8)));
        TownSaveData.get(level).add(town);
        Resident a = local(h, town.id(), 0), b = local(h, town.id(), 1);
        long dayTime = level.getDayTime(), gameTime = level.getGameTime();
        Runnable cleanup = () -> {
            a.getLeisureGoal().stop();
            b.getLeisureGoal().stop();
            a.discard();
            b.discard();
            TownSaveData.get(level).remove(town.id().toString(), null);
            level.setDayTime(dayTime);
        };
        boolean scheduled = false;
        try {
            level.setDayTime(morningAtOrAfterFamiliarityWatermark(level));
            h.setBlock(new BlockPos(5, 1, 4), Blocks.CAMPFIRE);
            for (Resident r : List.of(a, b)) {
                r.goalSelector.removeAllGoals(goal -> true);
                var goal = r.getLeisureGoal();
                h.assertTrue(goal.requestSocialTest(LeisureGoal.SocialTest.CAMPFIRE, level) == LeisureGoal.TestResult.QUEUED
                        && goal.canUse(), "同一处真实营火");
                var visit = (CampfireRestActivity) goal.currentVisit();
                r.moveTo(visit.seatSpot().getBottomCenter());
                h.assertTrue(visit.takeSeat(r, level, 1000, 1200), "实际落座");
                r.getMemoryState().addImpression("starving", 1, 35, "");
            }
            var oldScene = new LeisureConversation(Friendships.Venue.CAMPFIRE);
            var newScene = new LeisureConversation(PLAZA);
            var group = List.of(a, b);
            var oldPlace = UUID.randomUUID();
            var newPlace = UUID.randomUUID();
            long day = com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(level);
            var pair = Friendships.Pair.of(a.getUUID(), b.getUUID());
            h.assertTrue(FamiliarFaces.get(level).remember(pair, town.id(), day), "先有效共处");
            h.assertTrue(oldScene.talkAt(level, group, oldPlace, () -> 0), "普通话题真实开场");
            h.runAfterDelay(60, () -> {
                h.assertTrue(oldScene.talkAt(level, group, oldPlace, () -> 0), "最后一句实际发声");
                assertDailyConversation(h, a, b, town.id(), 1, 1);
                ReadingCompletion.finishIdleBook(b, level, 187L, 3);
                b.getPersistentData().getCompound(DATA).getCompound("BOOK").putUUID("Id", new UUID(1L, 1L));
            });
            h.runAfterDelay(459, () -> {
                h.assertTrue(level.getGameTime() - gameTime == 459, "精确位于完成后的第399刻");
                h.assertTrue(!newScene.talkAt(level, List.of(b, a), newPlace, () -> 0)
                        && !newScene.awaitingReply(), "改经历、换主持/场所、反转对象仍不能绕开同对冷却");
                h.assertTrue(!b.getPersistentData().getCompound(DATA).getCompound("BOOK").getBoolean("Told"),
                        "冷却拦截不得先写已经讲过");
            });
            h.runAfterDelay(460, () -> {
                try {
                    h.assertTrue(level.getGameTime() - gameTime == 460, "精确位于完成后的第400刻");
                    h.assertTrue(newScene.talkAt(level, List.of(b, a), newPlace, () -> 0)
                            && b.getPersistentData().getCompound(DATA).getCompound("BOOK").getBoolean("Told"),
                            "第400刻实际进入另一话题/场所，不能继续锁40秒");
                    h.assertTrue(newScene.talkAt(level, group, newPlace, () -> 0)
                            && newScene.awaitingReply(), "第二句提出问题");
                    h.assertTrue(a.getPersistentData().getCompound(DATA).getCompound("HeardFrom").isEmpty(),
                            "还没回答，不留下听闻");
                    h.assertTrue(newScene.talkAt(level, group, newPlace, () -> 0), "预定第三句不受开场冷却");
                    h.assertTrue(!newScene.awaitingReply() && !a.getPersistentData().getCompound(DATA)
                            .getCompound("HeardFrom").isEmpty(), "完整交谈保留真实听闻");
                    h.assertTrue(!FamiliarFaces.get(level).remember(pair, town.id(), day), "交谈后也不能重复记共处");
                    assertDailyConversation(h, a, b, town.id(), 1, 1);
                    h.succeed();
                } finally {
                    cleanup.run();
                }
            });
            scheduled = true;
        } finally {
            if (!scheduled) cleanup.run();
        }
    }

    private static long morningAtOrAfterFamiliarityWatermark(net.minecraft.server.level.ServerLevel level) {
        long watermark = FamiliarFaces.get(level).save(new CompoundTag(), level.registryAccess()).getLong("Day");
        return Math.max(watermark, com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(level)) * 24000L + 6000L;
    }

    private static void assertDailyConversation(GameTestHelper h, Resident a, Resident b, UUID town,
                                                int days, int familiarity) {
        var level = h.getLevel();
        var pair = Friendships.Pair.of(a.getUUID(), b.getUUID());
        var bond = Friendships.get(level).bond(a.getUUID(), b.getUUID());
        h.assertTrue(days == 0 ? bond == null : bond != null && bond.days() == days && bond.depth() == days,
                "仅完整口头会话结算，每天首次一分，预期日数=" + days + "，实际=" + bond);
        h.assertTrue(FamiliarFaces.get(level).recentDays(pair, town,
                        com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(level)) == familiarity,
                "有效熟悉日与友情分分别核对，预期熟悉日=" + familiarity);
    }

    private static void campfire(GameTestHelper h, int mode) {
        var level = h.getLevel();
        long time = level.getDayTime();
        for (int x = 1; x <= 11; x++) for (int z = 1; z <= 8; z++) {
            h.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            for (int y = 1; y <= 3; y++) h.setBlock(new BlockPos(x, y, z), Blocks.AIR);
        }
        var town = new Town(UUID.randomUUID(), "Fire", "GameTest", level.dimension().location().toString(),
                h.absolutePos(new BlockPos(1, 0, 1)), h.absolutePos(new BlockPos(11, 3, 8)));
        TownSaveData.get(level).add(town);
        Resident a = local(h, town.id(), 0), b = local(h, town.id(), 1);
        try {
            long morning = morningAtOrAfterFamiliarityWatermark(level);
            level.setDayTime(morning);
            if (mode == 3) {
                // 只在初始条件预置前一日同场听闻。再遇时必须真正说出两句才写面板。
                LifeStories.witnessed(level, a, LifeStories.Kind.BOOK);
                var yesterday = LifeStories.choose(level, a, b, PLAZA);
                yesterday.opened(level, a);
                h.assertTrue(yesterday.answered(level, a, b), "前日听闻");
                level.setDayTime(morning + 24000L);
            }
            h.setBlock(new BlockPos(5, 1, 4), Blocks.CAMPFIRE);
            for (Resident r : List.of(a, b)) {
                var goal = r.getLeisureGoal();
                h.assertTrue(goal.requestSocialTest(LeisureGoal.SocialTest.CAMPFIRE, level) == LeisureGoal.TestResult.QUEUED
                        && goal.canUse(), "围火预检");
                var visit = (CampfireRestActivity) goal.currentVisit();
                r.moveTo(visit.seatSpot().getBottomCenter());
                int delay = Math.min(60, com.bmf.bmfstown.config.Config.PLAZA_TALK_INTERVAL.get());
                int min = mode == 10 ? delay : mode == 9 ? delay + delay / 2 : 600;
                int max = mode == 9 || mode == 10 ? min : 1200;
                h.assertTrue(visit.takeSeat(r, level, min, max), "真座位");
            }
            Resident host = a.getUUID().compareTo(b.getUUID()) < 0 ? a : b;
            var fire = (CampfireRestActivity) host.getLeisureGoal().currentVisit();
            if (mode != 3 && mode != 11) ReadingCompletion.finishIdleBook(a, level, 187L, 3);
            if (mode == 0) {
                a.getPersistentData().getCompound(DATA).getCompound("BOOK").putUUID("Id", new UUID(0L, 1L));
            }
            if (mode >= 4 && mode != 11) {
                // 固定事实标识，只选择已有译文中确有第三句自然回答的书籍变体。
                a.getPersistentData().getCompound(DATA).getCompound("BOOK").putUUID("Id", new UUID(1L, 1L));
            }
            if (mode >= 8) {
                var root = new CompoundTag();
                var preferences = new CompoundTag();
                var items = new ListTag();
                var bread = new CompoundTag();
                bread.putString("Id",
                        com.bmf.bmfstown.preference.food.FoodPreferenceIndex.PREFIX + "item/minecraft/bread");
                bread.putBoolean("Likes", true);
                items.add(bread);
                // A real resident always has an admiration. Keep the two poles distinct so that
                // migration cannot randomly create a third (shared social preference) topic.
                var admiration = new CompoundTag();
                admiration.putString("Id", SocialPreferences.admire(PersonalityAxis.HOPE, true));
                admiration.putBoolean("Likes", true);
                items.add(admiration);
                preferences.put("Base", items);
                preferences.putInt("Version", 1);
                root.put("PreferenceState", preferences);
                a.getPrefs().preferenceState().load(root, false);
                if (mode == 11) {
                    b.getStatus().setAxis(PersonalityAxis.CURIOUS, 0);
                } else {
                    // 这组在测弱话题仍可由真实的不同意见承接，不再靠无证据的教学应声。
                    var opposing = root.copy();
                    opposing.getCompound("PreferenceState").getList("Base", net.minecraft.nbt.Tag.TAG_COMPOUND)
                            .getCompound(0).putBoolean("Likes", false);
                    opposing.getCompound("PreferenceState").getList("Base", net.minecraft.nbt.Tag.TAG_COMPOUND)
                            .getCompound(1).putString("Id", SocialPreferences.admire(PersonalityAxis.WARLIKE, true));
                    b.getPrefs().preferenceState().load(opposing, false);
                }
                a.getStatus().setAxis(PersonalityAxis.EXPRESSION, 50);
                // 先权衡真实故事与真实嗜好；90t 短停留则只够二句，首值接近 0 也不能抢选三句故事。
                if (mode == 8) {
                    var rival = LifeStories.choose(level, a, b, Friendships.Venue.CAMPFIRE);
                    h.assertTrue(rival != null && rival.kind() == LifeStories.Kind.BOOK,
                            "A genuine book experience must compete with the interest");
                }
                a.getRandom().setSeed(mode == 8 ? 0L : 4096L);
                try (var ear = new com.bmf.bmfstown.gametest.SpeechTests.Ear(level, a.position())) {
                    if (mode == 10) {
                        var draws = new java.util.concurrent.atomic.AtomicInteger();
                        h.assertTrue(!fire.converse(host, level, () -> { draws.incrementAndGet(); return 0; })
                                        && ear.lines().isEmpty() && draws.get() == 0
                                        && !a.getPersistentData().getCompound(DATA).getCompound("BOOK").getBoolean("Told"),
                                "恰在回应刻结束的实际访次不用赌宿主顺序，不开口、不改事实、不消耗意愿抽值");
                        h.succeed();
                        return;
                    }
                    if (mode == 11) {
                        h.assertTrue(fire.converse(host, level, () -> 0)
                                        && ear.linesFrom(a).stream().anyMatch(s -> s.contains("dialog.bmfstown.plaza.like")),
                                "说话人可以自然提起爱好，不要求听者先准备有声回应");
                        h.assertTrue(!fire.converse(host, level, () -> .99) && ear.linesFrom(b).isEmpty()
                                        && !Friendships.get(level).hasMet(a.getUUID(), b.getUUID())
                                        && !b.getPersistentData().getCompound(DATA).contains("HeardFrom"),
                                "没有兴趣的听者可以选择沉默，不能凭空生成答复或友情");
                        h.succeed();
                        return;
                    }
                    boolean opened = fire.converse(host, level, () -> 0);
                    boolean told = a.getPersistentData().getCompound(DATA).getCompound("BOOK").getBoolean("Told");
                    h.assertTrue(opened && ear.linesFrom(a).stream().anyMatch(s -> s.contains("dialog.bmfstown.plaza.like")
                                    && s.contains("pref.bmfstown.food.item.minecraft.bread"))
                                    && !told,
                            "可回答的个人兴趣没有被一段真实故事彻底挤出；未讲出的故事不记已讲"
                                    + " / opened=" + opened + ", A=" + ear.linesFrom(a)
                                    + ", B=" + ear.linesFrom(b) + ", storyTold=" + told);
                    h.assertTrue(fire.converse(host, level, () -> 0), "听者实际表达不同意见");
                    var bond = Friendships.get(level);
                    h.assertTrue(ear.linesFrom(b).size() == 1
                                    && ear.linesFrom(b).getFirst().contains("dialog.bmfstown.plaza.differ")
                                    && bond.bond(a.getUUID(), b.getUUID()).depth() == 1
                                    && (bond.evidence(a.getUUID(), b.getUUID()) & 1) == 0
                                    && !b.getPersistentData().getCompound(DATA).contains("HeardFrom"),
                            "不同意见照常结算一分；不冒充共同喜好或故事听闻，不借用教学应声");
                }
                h.succeed();
                return;
            }
            if (mode >= 4) {
                h.assertTrue(!fire.converse(host, level, () -> .99)
                                && !a.getPersistentData().getCompound(DATA).getCompound("BOOK").getBoolean("Told"),
                        "预览真实候选或自愿不开口均不会提前写已讲过");
            }
            if (mode >= 6) {
                b.getStatus().setAxis(PersonalityAxis.SOCIAL, 50);
                b.getStatus().setAxis(PersonalityAxis.EXPRESSION, 50);
                b.getStatus().setAxis(PersonalityAxis.CURIOUS, mode == 6 ? 100 : 50);
                a.getStatus().setAxis(PersonalityAxis.WARLIKE, 50);
            }
            boolean spoke = false;
            for (int i = 0; i < 96 && !spoke; i++) spoke = fire.converse(host, level, () -> 0);
            h.assertTrue(spoke && a.getPersistentData().getCompound(DATA).getCompound("BOOK").getBoolean("Told"),
                    "第一拍由实际阅读完成者发起");
            if (mode >= 4) {
                try (var ear = new com.bmf.bmfstown.gametest.SpeechTests.Ear(level, a.position())) {
                    boolean asked = fire.converse(host, level, () -> mode >= 6 ? .91 : 0);
                    h.assertTrue(asked == (mode != 7)
                            && !b.getPersistentData().getCompound(DATA).contains("HeardFrom"),
                            "好奇者在相同抽值应真正追问，普通听者仍可不问；第二句不提前记听闻");
                    assertDailyConversation(h, a, b, town.id(), 0, 0);
                    if (mode == 5) b.stopRiding();
                    boolean completes = mode == 4 || mode == 6;
                    if (asked) h.assertTrue(fire.converse(host, level, () -> 0) == completes
                            && b.getPersistentData().getCompound(DATA).contains("HeardFrom") == completes,
                            "第三句前离座不补说也不记回执");
                    var lines = ear.lines();
                    h.assertTrue(lines.size() == (completes ? 2 : asked ? 1 : 0)
                            && (!asked || lines.getFirst().speakerUuid().equals(b.getUUID()))
                            && (!completes || lines.getLast().speakerUuid().equals(a.getUUID())
                            && lines.getFirst().conversationId() == lines.getLast().conversationId()),
                            "同一真实会话乙问甲答，中断或选择沉默均没有第三句");
                    assertDailyConversation(h, a, b, town.id(), completes ? 1 : 0, completes ? 1 : 0);
                    if (completes) {
                        // Changing host/session cannot immediately reopen the same unordered pair.
                        for (Resident r : List.of(a, b)) r.getMemoryState().addImpression("starving", 1, 35, "");
                        var changedScene = new LeisureConversation(PLAZA);
                        changedScene.talkAt(level, List.of(b, a), UUID.randomUUID(), () -> 0);
                        h.assertTrue(!changedScene.awaitingReply(), "完成经历后不能换成普通话题绕开同伴保护");
                        assertDailyConversation(h, a, b, town.id(), 1, 1);
                    }
                }
                h.succeed();
                return;
            }
            if (mode == 0) LifeStories.witnessed(level, b, LifeStories.Kind.BOOK);
            if (mode == 1) b.stopRiding();
            if (mode == 2) h.assertTrue(DialogEngine.sayDirect(b, Component.literal("…")), "占用发言");
            int mood = b.getStatus().mood();
            h.assertTrue(fire.converse(host, level, () -> 0) == (mode == 0 || mode == 3), "真实第二拍才能记听说");
            if (mode == 0 && !b.getPersistentData().getCompound(DATA).contains("HeardFrom")) {
                h.assertTrue(fire.converse(host, level, () -> 0), "实质追问由原讲述人回答后才记听说");
            }
            long total = b.getStatus().thoughts().stream()
                    .filter(t -> t.key().equals("mood.bmfstown.thought.life_follow_up_book")
                            && a.getUUID().equals(t.person())).count();
            h.assertTrue(total == (mode == 3 ? 1L : 0L) && b.getStatus().mood() == mood,
                    "只在回访得到回答后记录一次中性想法，指向原讲述者");
            h.assertTrue(b.getPersistentData().getCompound(DATA).contains("HeardFrom") == (mode == 0),
                    "离座与嘴忙均无听闻；中途获得同类经历仍为追问");
            int completed = (mode == 0 || mode == 3) ? 1 : 0;
            assertDailyConversation(h, a, b, town.id(), completed, completed);
            var bond = Friendships.get(level).bond(a.getUUID(), b.getUUID());
            h.assertTrue(bond == null || bond.jointDays() == 0, "只聊天，不虚造切磋、教学或其他共同活动日");
        } finally {
            a.getLeisureGoal().stop();
            b.getLeisureGoal().stop();
            TownSaveData.get(level).remove(town.id().toString(), null);
            level.setDayTime(time);
        }
        h.succeed();
    }
}
