package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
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
        r.getTraitState().setTraitForCommand(null);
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
            h.assertTrue(LifeStories.choose(level, a, b, PLAZA) == null, "说出开头已占用当日额度");
            level.setDayTime(6000);
            h.assertTrue(LifeStories.choose(level, a, b, PLAZA) == null, "时钟回拨");
            level.setDayTime(150000);
            h.assertTrue(LifeStories.choose(level, a, b, PLAZA) == null, "过期");
        } finally {
            level.setDayTime(time);
        }
        h.succeed();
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
        h.assertTrue(chat.talkAt(level, List.of(a, b), place), "仅有相同印象时正常开场");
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
                h.assertTrue(chat.talkAt(level, group, place) && chat.talkAt(level, group, place), "晴天确有问答");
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
            level.setDayTime(6000);
            if (mode == 3) {
                // 只在初始条件预置前一日同场听闻。再遇时必须真正说出两句才写面板。
                LifeStories.witnessed(level, a, LifeStories.Kind.BOOK);
                var yesterday = LifeStories.choose(level, a, b, PLAZA);
                yesterday.opened(level, a);
                h.assertTrue(yesterday.answered(level, a, b), "前日听闻");
                level.setDayTime(30000);
            }
            h.setBlock(new BlockPos(5, 1, 4), Blocks.CAMPFIRE);
            for (Resident r : List.of(a, b)) {
                var goal = r.getLeisureGoal();
                h.assertTrue(goal.requestSocialTest(LeisureGoal.SocialTest.CAMPFIRE, level) == LeisureGoal.TestResult.QUEUED
                        && goal.canUse(), "围火预检");
                var visit = (CampfireRestActivity) goal.currentVisit();
                r.moveTo(visit.seatSpot().getBottomCenter());
                h.assertTrue(visit.takeSeat(r, level, 600, 1200), "真座位");
            }
            Resident host = a.getUUID().compareTo(b.getUUID()) < 0 ? a : b;
            var fire = (CampfireRestActivity) host.getLeisureGoal().currentVisit();
            if (mode != 3) ReadingCompletion.finishIdleBook(a, level, 187L, 3);
            boolean spoke = false;
            for (int i = 0; i < 96 && !spoke; i++) spoke = fire.converse(host, level);
            h.assertTrue(spoke && a.getPersistentData().getCompound(DATA).getCompound("BOOK").getBoolean("Told"),
                    "第一拍由实际阅读完成者发起");
            if (mode == 0) LifeStories.witnessed(level, b, LifeStories.Kind.BOOK);
            if (mode == 1) b.stopRiding();
            if (mode == 2) h.assertTrue(DialogEngine.sayDirect(b, Component.literal("…")), "占用发言");
            int mood = b.getStatus().mood();
            h.assertTrue(fire.converse(host, level) == (mode == 0 || mode == 3), "真实第二拍才能记听说");
            long total = b.getStatus().thoughts().stream()
                    .filter(t -> t.key().equals("mood.bmfstown.thought.life_follow_up_book")
                            && a.getUUID().equals(t.person())).count();
            h.assertTrue(total == (mode == 3 ? 1L : 0L) && b.getStatus().mood() == mood,
                    "只在回访得到回答后记录一次中性想法，指向原讲述者");
            h.assertTrue(b.getPersistentData().getCompound(DATA).contains("HeardFrom") == (mode == 0),
                    "离座与嘴忙均无听闻；中途获得同类经历仍为追问");
            h.assertTrue(!Friendships.get(level).hasMet(a.getUUID(), b.getUUID()), "不补初识、友谊和共同活动");
        } finally {
            a.getLeisureGoal().stop();
            b.getLeisureGoal().stop();
            TownSaveData.get(level).remove(town.id().toString(), null);
            level.setDayTime(time);
        }
        h.succeed();
    }
}
