package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.ModDataComponents;
import com.bmf.bmfstown.ModItems;
import com.bmf.bmfstown.book.BookContent;
import com.bmf.bmfstown.book.BookDraft;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.gametest.SpeechTests.Ear;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownZone;
import com.bmf.bmfstown.town.TownSaveData;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.SeatEntity;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.domain.EventSpecs;
import com.bmf.bmfstown.entity.domain.Events;
import com.bmf.bmfstown.entity.domain.ResidentLedger;
import com.bmf.bmfstown.entity.domain.Status;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.entity.profile.SkillType;
import com.bmf.bmfstown.social.DialogEngine;
import com.bmf.bmfstown.town.TownWandMode;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.HashSet;
import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SocialActivityTests {
    private static final String TEMPLATE = "smoketests.empty3x3x3";

    private static Resident resident(GameTestHelper helper, int x) {
        Resident resident = helper.spawn(ModEntities.RESIDENT.get(), new BlockPos(x, 1, 1));
        resident.setNoAi(true);
        resident.getStatus().setAxis(PersonalityAxis.HOPE, 50);
        resident.getStatus().setMood(50);
        return resident;
    }

    @GameTest(template = TEMPLATE)
    public static void plazaNaturalArrivalRequiresSameZoneFloorAndClearReach(GameTestHelper helper) {
        helper.setBlock(new BlockPos(2, 0, 1), Blocks.STONE);
        var level = helper.getLevel();
        var resident = resident(helper, 0);
        var spot = helper.absolutePos(new BlockPos(2, 1, 1));
        var zone = new com.bmf.bmfstown.town.TownZone(java.util.UUID.randomUUID(), "Plaza",
                spot.offset(-2, 0, -1), spot.offset(0, 0, 1));
        var start = spot.getBottomCenter().add(-1.4, 0, 0);
        resident.moveTo(start);
        helper.assertTrue(PlazaGatherActivity.arrivedAtGathering(resident, level, zone, spot),
                "同层无障碍且在广场内，不能因门槛 0.85 卡在近点");
        helper.setBlock(new BlockPos(1, 1, 1), Blocks.OAK_FENCE);
        helper.assertTrue(!PlazaGatherActivity.arrivedAtGathering(resident, level, zone, spot),
                "隔着围栏不能宣布到场");
        helper.setBlock(new BlockPos(1, 1, 1), Blocks.AIR);
        resident.moveTo(start.add(0, .7, 0));
        helper.assertTrue(!PlazaGatherActivity.arrivedAtGathering(resident, level, zone, spot),
                "跨层不能冒充到场");
        resident.moveTo(start);
        var point = new com.bmf.bmfstown.town.TownZone(java.util.UUID.randomUUID(), "Small", spot, spot);
        helper.assertTrue(!PlazaGatherActivity.arrivedAtGathering(resident, level, point, spot),
                "活动区之外不能冒充到场");
        helper.succeed();
    }


    @GameTest(template = TEMPLATE, timeoutTicks = 260)
    public static void refusedBubbleIsNotAnExchange(GameTestHelper helper) {
        var a = resident(helper, 1);
        var b = resident(helper, 2);
        var town = java.util.UUID.randomUUID();
        for (Resident r : List.of(a, b)) {
            r.getIdentity().setTownId(town);
            r.getMemoryState().addImpression("starving", 1, 35, "");
        }
        var level = helper.getLevel();
        var activity = new PlazaGatherActivity();
        long now = level.getGameTime();
        for (Resident r : List.of(a, b)) {
            helper.assertTrue(DialogEngine.sayDirect(r, Component.literal("busy")), "先占用两位镇民的发言时间");
        }
        helper.assertTrue(!activity.talk(level, List.of(a, b), () -> 0), "双方嘴忙时不能假定有人开口");
        for (Resident r : List.of(a, b)) {
            helper.assertTrue(DialogEngine.isMouthFree(r, now + 200), "被拒发言不能延长嘴忙锁");
        }
        var friendships = com.bmf.bmfstown.chronicle.Friendships.get(level);
        helper.assertTrue(!friendships.hasMet(a.getUUID(), b.getUUID()), "未发言不能结算关系");
        helper.runAfterDelay(200, () -> {
            helper.assertTrue(activity.talk(level, List.of(a, b), () -> 0), "锁释放后应重新开场");
            helper.assertTrue(!friendships.hasMet(a.getUUID(), b.getUUID()), "被拒发言不能让下一句算成回复");
            helper.succeed();
        });
    }


    @GameTest(template = TEMPLATE, timeoutTicks = 4000)
    public static void actualReplyAllowsNextSpeakerToInitiate(GameTestHelper helper) {
        var first = resident(helper, 1);
        var second = resident(helper, 2);
        var town = java.util.UUID.randomUUID();
        for (Resident r : List.of(first, second)) {
            r.getIdentity().setTownId(town);
            r.getMemoryState().addImpression("starving", 1, 35, "");
        }
        var level = helper.getLevel();
        var activity = new PlazaGatherActivity();
        var both = List.of(first, second);
        long fixtureDay = level.getDayTime();
        // 并行测试会短暂调整共享世界时间。只在各次同步对答里固定此夹具的日，不影响其他测试。
        java.util.function.BooleanSupplier speak = () -> {
            long previous = level.getDayTime();
            try {
                level.setDayTime(fixtureDay);
                return activity.talk(level, both, () -> 0);
            } finally {
                level.setDayTime(previous);
            }
        };
        int step = Config.PLAZA_TALK_INTERVAL.get();
        var ledger = com.bmf.bmfstown.chronicle.Friendships.get(level);
        helper.assertTrue(speak.getAsBoolean() && !ledger.hasMet(first.getUUID(), second.getUUID()),
                "只有开口不能建立关系");
        helper.runAfterDelay(step, () -> helper.assertTrue(speak.getAsBoolean(), "第一轮接话"));
        // 反向开场同样算这名镇民近期谈过的具体话题，窗口从本人最后一次发言起算。
        int reverseAt = step + 2401;
        helper.runAfterDelay(reverseAt, () -> helper.assertTrue(speak.getAsBoolean(), "话题窗口结束后，上次回应的人应能主动"));
        helper.runAfterDelay(reverseAt + step, () -> {

            // 回应必须实际出声，否则另一方向证据不可出现。
            helper.assertTrue(speak.getAsBoolean(), "反向接话");
            var snapshot = ledger.bond(first.getUUID(), second.getUUID());
            helper.assertTrue(snapshot != null && snapshot.bothInitiated() && snapshot.days() == 1,
                    "同天真实开口的反向证据有效，但不能再加一天");
            helper.succeed();
        });
    }


    @GameTest(template = TEMPLATE)
    public static void leisureDrawSharesChanceAmongAvailableChoices(GameTestHelper helper) {
        List<Integer> choices = List.of(0, 1, 2, 3, 4, 5);
        RandomSource random = RandomSource.create(42L);
        int draws = 6000;
        for (int available : List.of(5, 2, 6, 0)) {
            int[] selected = new int[choices.size()];
            for (int draw = 0; draw < draws; draw++) {
                boolean started = LeisureGoal.tryInRandomOrder(choices, random, choice -> {
                    if (choice < choices.size() - available) {
                        return false;
                    }
                    selected[choice]++;
                    return true;
                });
                helper.assertTrue(started == (available > 0), "抽取结果应当反映是否存在可用项");
            }
            for (int choice : choices) {
                if (choice < choices.size() - available) {
                    helper.assertTrue(selected[choice] == 0, "不可用项不能中签");
                } else {
                    int expected = draws / available;
                    helper.assertTrue(Math.abs(selected[choice] - expected) < expected / 10,
                            "可用项应该均分机会，期望 " + expected + " 次，实际 " + selected[choice] + " 次");
                }
            }
        }
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void plazaZoneAppendOnly(GameTestHelper helper) {
        TownWandMode[] expected = {TownWandMode.TOWN, TownWandMode.DINING, TownWandMode.HOUSING,
                TownWandMode.WORK, TownWandMode.TAVERN, TownWandMode.PLAZA, TownWandMode.GRAVEYARD};
        for (int index = 0; index < expected.length; index++) {
            helper.assertTrue(TownWandMode.byIndex(index) == expected[index], "已存档区类型序号改变：" + index);
        }
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void plazaUsesOrdinaryLeisureWindow(GameTestHelper helper) {
        var level = helper.getLevel();
        Resident resident = resident(helper, 1);
        resident.getStatus().setMood(10);
        resident.setNoAi(false);
        BlockPos at = resident.blockPosition();
        var townId = java.util.UUID.randomUUID();
        var town = new com.bmf.bmfstown.town.Town(townId, "Test", "GameTest",
                level.dimension().location().toString(), at.below(), at.above());
        town.addZone(TownWandMode.PLAZA, new com.bmf.bmfstown.town.TownZone(java.util.UUID.randomUUID(), "Plaza", at, at));
        var towns = com.bmf.bmfstown.town.TownSaveData.get(level);
        towns.add(town);
        resident.getIdentity().setTownId(townId);
        long time = level.getDayTime();
        try {
            level.setDayTime(time - Math.floorMod(time, 24000L) + 6000);
            helper.assertTrue(resident.getLeisureGoal().requestSocialTest(LeisureGoal.SocialTest.PLAZA, level)
                    == LeisureGoal.TestResult.QUEUED, "晴天正午休闲时，低心情也应能去广场");
            level.setDayTime(time - Math.floorMod(time, 24000L) + 18000);
            helper.assertTrue(resident.getLeisureGoal().requestSocialTest(LeisureGoal.SocialTest.PLAZA, level)
                    == LeisureGoal.TestResult.UNAVAILABLE, "睡眠时间沿用普通休闲门槛");
        } finally {
            level.setDayTime(time);
            towns.remove(townId.toString(), null);
        }
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void plazaNeedsClearWeather(GameTestHelper helper) {
        helper.assertTrue(!PlazaGatherActivity.mayVisit(0, 1, false), "非晴天应不去广场");
        helper.assertTrue(PlazaGatherActivity.mayVisit(0, 1, true), "晴天应通过天气门");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void plazaOncePerDay(GameTestHelper helper) {
        var status = resident(helper, 1).getStatus();
        status.markPlazaVisit(6);
        Status loaded = Status.load(status.save(), new CompoundTag(), false);
        helper.assertTrue(!PlazaGatherActivity.mayVisit(loaded.lastPlazaDay(), 6, true), "同一天重复去广场");
        helper.assertTrue(PlazaGatherActivity.mayVisit(loaded.lastPlazaDay(), 7, true), "新一天应放行");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void plazaNeedsTwoPeople(GameTestHelper helper) {
        helper.assertTrue(!PlazaGatherActivity.maySpeak(1), "一个人在广场不能开启对话");
        helper.assertTrue(PlazaGatherActivity.maySpeak(2), "两人满足对话人数");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void plazaNoHorrorTopics(GameTestHelper helper) {
        helper.assertTrue(EventSpecs.plazaTopic("horror_rocks_order") == null, "恐怖主题进了广场");
        helper.assertTrue(EventSpecs.plazaTopic("gear_envy") == null, "装备主题进了广场");
        helper.assertTrue(EventSpecs.plazaTopic("unknown") == null, "未识别主题进了广场");
        helper.assertTrue(EventSpecs.plazaTopic("eat_favored") == EventType.ATE_FAVORED, "饮食谈资丢了");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void plazaAbortIdempotent(GameTestHelper helper) {
        var activity = new PlazaGatherActivity();
        Resident resident = resident(helper, 1);
        BlockPos target = helper.absolutePos(new BlockPos(2, 1, 1));
        resident.getNavigation().moveTo(new Path(List.of(new Node(target.getX(), target.getY(), target.getZ())),
                target, true), Speeds.normal());
        helper.assertTrue(!resident.getNavigation().isDone(), "测试未建立待取消的路径");
        activity.abort(resident, helper.getLevel());
        activity.abort(resident, helper.getLevel());
        helper.assertTrue(resident.getNavigation().isDone(), "重复收尾后导航还在运行");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void groundSeatExpiresWhenFloorRemoved(GameTestHelper helper) {
        Resident resident = resident(helper, 1);
        BlockPos floor = new BlockPos(1, 0, 1);
        helper.setBlock(floor, Blocks.STONE);
        SeatEntity seat = SeatEntity.sitOnGround(resident, helper.absolutePos(floor.above()));
        helper.assertTrue(seat != null, "未能创建地面座位");
        seat.ping();
        seat.tick();
        helper.assertTrue(resident.getVehicle() == seat, "地面座位被当作坏楼梯清掉");
        helper.setBlock(floor, Blocks.AIR);
        seat.tick();
        helper.assertTrue(!resident.isPassenger() && !seat.isAlive(), "拆地面后没有弹出并回收座位");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void campfireVisitBelongsToOneFireAndDay(GameTestHelper helper) {
        Resident resident = resident(helper, 1);
        Status status = resident.getStatus();
        helper.assertTrue(EventSpecs.of(EventType.CAMPFIRE_REST).hasBehavior(), "围火坐姿未登记为事件行为");
        helper.assertTrue(!Events.happen(resident, helper.getLevel(), EventType.CAMPFIRE_REST)
                && status.mood() == 50 && status.thoughts().isEmpty(), "未落座就写入围火心情或想法");
        BlockPos fire = new BlockPos(10, 2, 10);
        status.markCampfire(3, fire);
        Status loaded = Status.load(status.save(), new CompoundTag(), false);
        helper.assertTrue(loaded.visitedCampfire(3, fire), "读档丢掉了营火来访记录");
        helper.assertTrue(!loaded.visitedCampfire(3, fire.east()), "错误地挡下了另一堆营火");
        helper.assertTrue(!loaded.visitedCampfire(4, fire), "隔日仍不能坐在同一堆营火旁");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void socialCommandRunsCampfireThroughGoal(GameTestHelper helper) {
        var level = helper.getLevel();
        Resident resident = resident(helper, 1);
        // 围火行为 +3 与偏好「爱围火」附加 +3 是两条路径。本夹具排除后者。
        var selected = new CompoundTag();
        var state = new CompoundTag();
        var rows = new net.minecraft.nbt.ListTag();
        var choice = new CompoundTag();
        choice.putString("Id", com.bmf.bmfstown.preference.SocialPreferences.admire(PersonalityAxis.HOPE, true));
        choice.putBoolean("Likes", true);
        rows.add(choice);
        state.putInt("Version", 1);
        state.put("Base", rows);
        selected.put("PreferenceState", state);
        resident.getPrefs().preferenceState().load(selected, false);
        resident.getTraitState().setTraitForCommand(null);
        resident.getStatus().setMood(10);
        resident.setNoAi(false);
        for (int x = 0; x < 3; x++) {
            for (int z = 0; z < 3; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            }
        }
        BlockPos fire = new BlockPos(2, 1, 1);
        var goal = resident.getLeisureGoal();
        long time = level.getDayTime();
        try {
            level.setDayTime(time - Math.floorMod(time, 24000L) + 6000);
            var source = level.getServer().createCommandSourceStack().withLevel(level).withPosition(resident.position())
                    .withSuppressedOutput();
            var commands = level.getServer().getCommands();
            helper.assertTrue(goal.requestSocialTest(LeisureGoal.SocialTest.CAMPFIRE, level)
                    == LeisureGoal.TestResult.CONDITIONS, "没点火仍接受测试");
            helper.setBlock(fire, Blocks.CAMPFIRE);
            BlockPos seat = CampfireRestActivity.findSeat(resident, level, helper.absolutePos(fire));
            helper.assertTrue(seat != null, "验收区没有可用座位");
            resident.moveTo(seat.getBottomCenter());
            source = source.withPosition(resident.position());
            String command = "bmfstown socialtest campfire";
            var denied = commands.getDispatcher().parse(command, source.withPermission(0)).getContext();
            helper.assertTrue(denied.getNodes().size() == 1
                            && "bmfstown".equals(denied.getNodes().getFirst().getNode().getName())
                            && denied.getCommand() == null,
                    "普通玩家只能解析到公共根命令，不能进入 socialtest");
            helper.assertTrue(goal.requestSocialTest(LeisureGoal.SocialTest.SPAR, level)
                    == LeisureGoal.TestResult.CONDITIONS, "未在广场聚集却开始比武");
            commands.performPrefixedCommand(source.withPermission(2), command);
            helper.assertTrue(goal.requestSocialTest(LeisureGoal.SocialTest.CAMPFIRE, level)
                    == LeisureGoal.TestResult.BUSY, "管理员命令没有登记测试请求");
            helper.assertTrue(goal.canUse(), "请求没有进入原有休闲 Goal");
            goal.start();
            helper.setBlock(helper.relativePos(seat.west().below()), Blocks.DIRT_PATH);
            resident.moveTo(seat.getBottomCenter().add(-0.55D, -1D / 16D, 0D));
            helper.assertTrue(resident.blockPosition().getY() == seat.getY() - 1,
                    "应从旁边低一截的土径验收自然落座");
            goal.tick();
            helper.assertTrue(resident.getVehicle() instanceof SeatEntity, "没有执行原有营火落座行为");
            helper.assertTrue(resident.getStatus().mood() == 13, "没有走事件声明的围火心情结算");
            helper.assertTrue(resident.getStatus().thoughts().stream().anyMatch(thought ->
                    thought.key().equals(Events.THOUGHT_KEY_PREFIX + "campfire_rest")), "落座没有留下围火想法");
            var seatEntity = resident.getVehicle();
            goal.interruptCampfire();
            helper.assertTrue(!resident.isPassenger() && seatEntity.isRemoved() && !goal.hasCurrent(),
                    "中断围火后应当起身并回收座位");
            goal.interruptCampfire();
            helper.assertTrue(resident.getStatus().mood() == 13, "中断围火不应重复结算或撤销已获得的心情");
        } finally {
            level.setDayTime(time);
        }
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void campfireRetriesWhenItsFirstSeatTimesOut(GameTestHelper helper) {
        var level = helper.getLevel();
        Resident resident = resident(helper, 1);
        resident.setNoAi(false);
        for (int x = 0; x < 3; x++) {
            for (int z = 0; z < 3; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.GRASS_BLOCK);
            }
        }
        helper.setBlock(new BlockPos(0, 0, 0), Blocks.DIRT_PATH);
        BlockPos fire = new BlockPos(2, 1, 1);
        helper.setBlock(fire, Blocks.CAMPFIRE);
        var goal = resident.getLeisureGoal();
        long time = level.getDayTime();
        try {
            level.setDayTime(time - Math.floorMod(time, 24000L) + 6000);
            BlockPos first = CampfireRestActivity.findSeat(resident, level, helper.absolutePos(fire));
            helper.assertTrue(first != null, "混合地面应能选出草方块座位");
            helper.assertTrue(goal.requestSocialTest(LeisureGoal.SocialTest.CAMPFIRE, level)
                    == LeisureGoal.TestResult.QUEUED && goal.canUse(), "围火应在首个座位上开始");
            goal.start();

            resident.moveTo(helper.absolutePos(new BlockPos(0, 1, 0)).getBottomCenter().add(0, -1D / 16D, 0));
            helper.assertTrue(resident.distanceToSqr(first.getBottomCenter()) > 1.21,
                    "验收时应让首选座位一直无法到位");
            for (int tick = 0; tick <= 300; tick++) {
                goal.tick();
            }
            helper.assertTrue(goal.hasCurrent(), "首选座位超时后应继续围火活动");

            BlockPos next = CampfireRestActivity.findSeat(resident, level, helper.absolutePos(fire), java.util.Set.of(first));
            helper.assertTrue(next != null && !next.equals(first), "应当还有另一处草地座位");
            resident.moveTo(next.getBottomCenter());
            goal.tick();
            helper.assertTrue(resident.getVehicle() instanceof SeatEntity seat && seat.blockPosition().equals(next),
                    "起初选的座位超时后应换到另一处并落座");
            goal.stop();
        } finally {
            level.setDayTime(time);
        }
        helper.succeed();
    }

    @GameTest(template = "fireworkstests.room13x6x11")
    public static void campfireSearchesTheTownAndIgnoresUnlitFires(GameTestHelper helper) {
        var level = helper.getLevel();
        for (int x = 1; x <= 11; x++) {
            for (int z = 1; z <= 7; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
                for (int y = 1; y <= 3; y++) {
                    helper.setBlock(new BlockPos(x, y, z), Blocks.AIR);
                }
            }
        }
        BlockPos far = new BlockPos(11, 1, 4);
        var unlit = Blocks.CAMPFIRE.defaultBlockState()
                .setValue(net.minecraft.world.level.block.CampfireBlock.LIT, false);
        helper.setBlock(new BlockPos(4, 1, 4), unlit);
        helper.setBlock(new BlockPos(2, 1, 6), Blocks.CAMPFIRE);
        helper.setBlock(far, unlit);
        Resident resident = helper.spawn(ModEntities.RESIDENT.get(), new BlockPos(1, 1, 4));
        resident.setOnGround(true);
        resident.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.FOLLOW_RANGE).setBaseValue(6);
        var id = java.util.UUID.randomUUID();
        var town = new com.bmf.bmfstown.town.Town(id, "Test", "GameTest",
                level.dimension().location().toString(), helper.absolutePos(new BlockPos(1, 0, 1)),
                helper.absolutePos(new BlockPos(6, 3, 5)));
        town.addTownBlock(new com.bmf.bmfstown.town.TownZone(java.util.UUID.randomUUID(), "Annex",
                helper.absolutePos(new BlockPos(7, 0, 1)), helper.absolutePos(new BlockPos(11, 3, 5))));
        var towns = com.bmf.bmfstown.town.TownSaveData.get(level);
        towns.add(town);
        resident.getIdentity().setTownId(id);
        var goal = resident.getLeisureGoal();
        long time = level.getDayTime();
        try {
            level.setDayTime(time - Math.floorMod(time, 24000L) + 6000);
            helper.assertTrue(goal.requestSocialTest(LeisureGoal.SocialTest.CAMPFIRE, level)
                    == LeisureGoal.TestResult.CONDITIONS, "熄灭的镇内营火与点燃的镇外营火都不能选");
            helper.setBlock(far, Blocks.SOUL_CAMPFIRE);
            helper.assertTrue(goal.requestSocialTest(LeisureGoal.SocialTest.CAMPFIRE, level)
                    == LeisureGoal.TestResult.QUEUED && goal.canUse(), "追加区块内超过八格的点燃营火应该可选");
            goal.start();
            goal.tick();
            BlockPos target = resident.getNavigation().getTargetPos();
            BlockPos absoluteFire = helper.absolutePos(far);
            helper.assertTrue(target != null && target.distSqr(absoluteFire) <= 9
                    && resident.blockPosition().distSqr(absoluteFire) > 64
                    && resident.blockPosition().distSqr(target) > 36,
                    "应对远处营火座位发起真实寻路，导航目标 " + target);
            resident.moveTo(target.getBottomCenter());
            goal.tick();
            long day = com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(level);
            helper.assertTrue(resident.getStatus().visitedCampfire(day, absoluteFire), "应当在远处灵魂营火落座");
            goal.stop();
        } finally {
            level.setDayTime(time);
            towns.remove(id.toString(), null);
        }
        helper.succeed();
    }

    private static String translationKey(Component line) {
        return ((TranslatableContents) line.getContents()).getKey();
    }

    @GameTest(template = TEMPLATE)
    public static void teachingLinePoolsAreCompleteAndBilingual(GameTestHelper h) {
        var random = RandomSource.create(707);
        var selected = new HashSet<String>();
        for (SkillType skill : SkillType.values()) {
            var variants = new HashSet<String>();
            for (int i = 0; i < 120; i++) {
                var component = TeachingLines.opening(skill, random);
                String key = translationKey(component);
                if (skill == SkillType.COMBAT || skill == SkillType.VIGILANCE) {
                    h.assertTrue(key.startsWith(TeachingLines.OPENING + ".warrior."), "战士不另分技能话题");
                } else {
                    h.assertTrue(key.startsWith(TeachingLines.OPENING + "." + skill.getSerializedName() + "."),
                            "所授技能与话题不符：" + skill + " / " + key);
                }
                h.assertTrue(((TranslatableContents) component.getContents()).getArgs().length == 0,
                        "教学正文不应再套用技能名模板：" + key);
                variants.add(key);
            }
            h.assertTrue(variants.size() == TeachingLines.variants(skill), "教学变体不可达：" + skill);
            if (skill == SkillType.COMBAT || skill == SkillType.VIGILANCE) {
                h.assertTrue(variants.equals(java.util.Set.of(TeachingLines.OPENING + ".warrior.1",
                        TeachingLines.OPENING + ".warrior.2", TeachingLines.OPENING + ".warrior.3")),
                        "格斗和警戒各自应能抽到同样三句：" + skill);
            }
            selected.addAll(variants);
        }
        var replies = new HashSet<String>();
        for (int i = 0; i < 100; i++) replies.add(translationKey(TeachingLines.reply(random)));
        h.assertTrue(replies.equals(java.util.Set.of(TeachingLines.REPLY + ".1",
                TeachingLines.REPLY + ".2", TeachingLines.REPLY + ".3")), "学生只选三句回应");
        selected.addAll(replies);
        for (String locale : List.of("zh_cn", "en_us")) {
            try (var in = SocialActivityTests.class.getResourceAsStream("/assets/bmfstown/lang/" + locale + ".json")) {
                h.assertTrue(in != null, "缺少语言资源：" + locale);
                var lang = com.google.gson.JsonParser.parseString(
                        new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
                h.assertTrue(lang.get(TeachingLines.OPENING).getAsString().equals("%s")
                        && lang.get(TeachingLines.REPLY).getAsString().equals("%s"), "双语模板不能另加旧台词");
                for (String key : selected) {
                    h.assertTrue(lang.has(key) && !lang.get(key).getAsString().isBlank(), locale + " 缺句：" + key);
                    h.assertTrue(!lang.get(key).getAsString().contains("%s"), locale + " 正文残留占位符：" + key);
                }
                h.assertTrue(lang.keySet().stream().filter(k -> k.startsWith(TeachingLines.OPENING + ".")
                                || k.startsWith(TeachingLines.REPLY + ".")).allMatch(selected::contains),
                        locale + " 仍有未接入的教学变体");
                if (locale.equals("zh_cn")) {
                    h.assertTrue(List.of("切磋双方无论胜负，都能积累经验。", "有些本领可以从书中学到。",
                            "即使换了职业，过去积累的格斗经验也会保留下来。").equals(selected.stream()
                            .filter(k -> k.startsWith(TeachingLines.OPENING + ".warrior."))
                            .sorted().map(k -> lang.get(k).getAsString()).toList()), "战士教学须逐句一致");
                    h.assertTrue(List.of("原来如此。", "难怪……", "让我想想……").equals(replies.stream()
                            .sorted().map(k -> lang.get(k).getAsString()).toList()), "学生回应须逐句一致");
                }
            } catch (java.io.IOException e) {
                throw new AssertionError(e);
            }
        }
        h.succeed();
    }

    /** 快进活动 tick，不伪造阅读、技能选择、结算、台词或接收者。 */
    @GameTest(template = "fireworkstests.room13x6x11")
    public static void teachingAfterJobChangeUsesActualSkillForBothListeners(GameTestHelper h) {
        var level = h.getLevel();
        var time = level.getDayTime();
        var id = UUID.randomUUID();
        var town = new Town(id, "Library", "GameTest", level.dimension().location().toString(),
                h.absolutePos(new BlockPos(1, 1, 1)), h.absolutePos(new BlockPos(7, 4, 7)));
        town.addZone(TownWandMode.WORK, new TownZone(UUID.randomUUID(), "Library", town.min(), town.max()));
        var towns = TownSaveData.get(level);
        towns.add(town);
        var teacher = resident(h, 1);
        var student = resident(h, 2);
        var reading = student.getLeisureGoal();
        try {
            level.setDayTime(time - Math.floorMod(time, 24000L) + 6000);
            // The room fixture has no guaranteed floor. Give the reader a real, free stand
            // at the shelf face and the teacher a separate adjacent tile.
            for (int x = 3; x <= 5; x++) {
                h.setBlock(new BlockPos(x, 0, 4), Blocks.STONE);
                h.setBlock(new BlockPos(x, 1, 4), Blocks.AIR);
                h.setBlock(new BlockPos(x, 2, 4), Blocks.AIR);
            }
            teacher.moveTo(h.absolutePos(new BlockPos(3, 1, 4)).getBottomCenter());
            student.moveTo(h.absolutePos(new BlockPos(4, 1, 4)).getBottomCenter());
            student.setOnGround(true);
            student.setNoAi(false);
            teacher.getIdentity().setTownId(id);
            student.getIdentity().setTownId(id);
            teacher.getIdentity().setProfession(ProfessionType.STONEMASON);
            teacher.getGrowth().setSkillXp(SkillType.MASONRY, 500);
            teacher.getIdentity().setProfession(ProfessionType.WORKER);
            var shelfPos = new BlockPos(5, 1, 4);
            h.setBlock(shelfPos, Blocks.CHISELED_BOOKSHELF.defaultBlockState().setValue(
                    net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING,
                    net.minecraft.core.Direction.WEST));
            var shelf = (ChiseledBookShelfBlockEntity) level.getBlockEntity(h.absolutePos(shelfPos));
            var book = new ItemStack(ModItems.FINISHED_BOOK.get());
            book.set(ModDataComponents.BOOK_CONTENT.get(),
                    BookContent.startWriting(id, "Test", new BookDraft.Idle(2301L), 1).withProgressAdded(1));
            shelf.setItem(0, book);
            h.assertTrue(!new TeachKnowledgeActivity().canStart(teacher, level), "在书架旁还没有读书，不能讲课");
            h.assertTrue(reading.requestSocialTest(LeisureGoal.SocialTest.READ, level)
                    == LeisureGoal.TestResult.QUEUED && reading.canUse(), "阅读未启动");
            reading.tick();
            h.assertTrue(reading.isReadingNow(), "学生未取到闲书");
            var seat = student.position();
            student.moveTo(seat.add(0, 0, 1));
            h.assertTrue(!new TeachKnowledgeActivity().canStart(teacher, level), "离开阅读位不能开始授课");
            student.moveTo(seat);
            var original = student.getMainHandItem();
            student.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, original.copy());
            h.assertTrue(!new TeachKnowledgeActivity().canStart(teacher, level), "同名副本不能冒充借出的原书");
            student.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, original);
            var lesson = new TeachKnowledgeActivity();
            h.assertTrue(lesson.canStart(teacher, level) && lesson.start(teacher, level), "转职者应能教旧技能");
            try (var a = new Ear(level, teacher.position()); var b = new Ear(level, student.position())) {
                for (int n = 0; n < 199; n++) {
                    h.assertTrue(lesson.tick(teacher, level), "未到 200 刻就停课");
                }
                var openings = a.linesFrom(teacher);
                h.assertTrue(openings.size() == 1 && openings.getFirst().contains("dialog.bmfstown.teach.give.masonry.")
                        && openings.equals(b.linesFrom(teacher)), "两位听众应收到同一条石工课，不是合成课");
                h.assertTrue(a.linesFrom(student).isEmpty() && student.getGrowth().skillXp(SkillType.MASONRY) == 0,
                        "不得提前回应或加经验");
                h.assertTrue(!lesson.tick(teacher, level) && reading.isReadingNow(), "完成授课不打断阅读");
                var answers = a.linesFrom(student);
                h.assertTrue(answers.size() == 1 && answers.getFirst().contains("dialog.bmfstown.teach.learn.")
                        && answers.equals(b.linesFrom(student)), "两位听众应收到同一句回应");
                h.assertTrue(teacher.getGrowth().skillXp(SkillType.MASONRY) == 500 + Config.TEACH_XP_GIVE.get()
                        && student.getGrowth().skillXp(SkillType.MASONRY) == Config.TEACH_XP_LEARN.get()
                        && teacher.getGrowth().skillXp(SkillType.CRAFTING) == 0
                        && student.getGrowth().skillXp(SkillType.CRAFTING) == 0, "转职后师生经验仍应结算给石工");
                h.assertTrue(!lesson.tick(teacher, level) && a.linesFrom(teacher).size() == 1
                        && a.linesFrom(student).size() == 1
                        && student.getGrowth().skillXp(SkillType.MASONRY) == Config.TEACH_XP_LEARN.get(),
                        "授课超时回调不得重复发言、重复奖励");
            }
        } finally {
            reading.stop();
            level.setDayTime(time);
            towns.remove(id.toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void teachingRewardsDoNotTakeStudentsBook(GameTestHelper helper) {
        Resident teacher = resident(helper, 1);
        Resident student = resident(helper, 2);
        student.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BOOK));
        helper.assertTrue(!TeachKnowledgeActivity.canTeach(2, 0)
                && !TeachKnowledgeActivity.canTeach(4, 3)
                && TeachKnowledgeActivity.canTeach(3, 1), "教学段位门槛错误");
        helper.assertTrue(Events.presentOpening(teacher, EventType.TAUGHT_SKILL,
                        TeachingLines.opening(SkillType.CRAFTING, teacher.getRandom())),
                "教师事件未播放登记的开场气泡");
        helper.assertTrue(teacher.getGrowth().skillXp(SkillType.CRAFTING) == 0
                        && teacher.getStatus().mood() == 50 && teacher.getStatus().lastTeachDay() != 3,
                "教学开场提前发放了完成结算");
        TeachKnowledgeActivity.completeLesson(teacher, student, helper.getLevel(), SkillType.CRAFTING, 3);
        helper.assertTrue(student.getMainHandItem().is(Items.BOOK), "教学收走了学生手中的书");
        helper.assertTrue(teacher.getGrowth().skillXp(SkillType.CRAFTING) == Config.TEACH_XP_GIVE.get(),
                "教师经验不对");
        helper.assertTrue(student.getGrowth().skillXp(SkillType.CRAFTING) == Config.TEACH_XP_LEARN.get(),
                "学生经验不对");
        helper.assertTrue(teacher.getStatus().lastTeachDay() == 3 && student.getStatus().lastTaughtDay() == 3,
                "教学结算漏记日限");
        helper.succeed();
    }

    /** 随机抽到切磋爱好时还有一笔独立喜好反馈；不能把它误计为胜负心情。 */
    private static void sparPreference(Resident resident, boolean liked) {
        var state = new CompoundTag();
        state.putInt("Version", 1);
        var base = new net.minecraft.nbt.ListTag();
        if (liked) {
            var entry = new CompoundTag();
            entry.putString("Id", "bmfstown:hobby/bmfstown/sparring");
            entry.putBoolean("Likes", true);
            base.add(entry);
        }
        state.put("Base", base);
        var owner = new CompoundTag();
        owner.put("PreferenceState", state);
        resident.getPrefs().preferenceState().load(owner, false);
    }

    @GameTest(template = TEMPLATE)
    public static void sparringHobbyHasSeparateThought(GameTestHelper helper) {
        Resident first = resident(helper, 1);
        Resident second = resident(helper, 2);
        sparPreference(first, true);
        sparPreference(second, true);
        first.getStatus().setAxis(PersonalityAxis.WARLIKE, 70);
        second.getStatus().setAxis(PersonalityAxis.WARLIKE, 50);
        second.getStatus().setAxis(PersonalityAxis.COURAGE, 25);
        Sparring.perform(first, second, helper.getLevel(), 4, true);
        helper.assertTrue(first.getStatus().mood() == 59 && second.getStatus().mood() == 52,
                "喜好只额外结算一次，不替代胜负反馈");
        for (Resident r : List.of(first, second)) {
            helper.assertTrue(r.getStatus().thoughts().stream().filter(t ->
                    t.key().equals(Events.THOUGHT_KEY_PREFIX + "preference_liked")
                            && t.arg() != null && t.arg().contains("preference.bmfstown.hobby.sparring")).count() == 1,
                    "切磋爱好需留下独立、明确的想法");
        }
        BmfTown.LOGGER.info("[ThoughtQA] spar with hobby: {} / {}", first.getStatus().mood(), second.getStatus().mood());
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void sparringRecordsResultWithoutDamage(GameTestHelper helper) {
        Resident first = resident(helper, 1);
        Resident second = resident(helper, 2);
        sparPreference(first, false);
        sparPreference(second, false);
        first.getStatus().setAxis(PersonalityAxis.WARLIKE, 70);
        second.getStatus().setAxis(PersonalityAxis.WARLIKE, 50);
        second.getStatus().setAxis(PersonalityAxis.COURAGE, 25);
        float health = second.getHealth();
        helper.assertTrue(Sparring.eligible(first, 4) && Sparring.eligible(second, 4), "健康镇民不该被挡下");
        Sparring.perform(first, second, helper.getLevel(), 4, true);
        helper.assertTrue(first.getStatus().thoughts().stream().anyMatch(thought ->
                thought.key().equals(Events.THOUGHT_KEY_PREFIX + "spar_won")
                        && second.getUUID().equals(thought.person()) && second.getName().getString().equals(thought.arg())), "胜者没有留下带对手名的想法");
        helper.assertTrue(second.getStatus().thoughts().stream().anyMatch(thought ->
                thought.key().equals(Events.THOUGHT_KEY_PREFIX + "spar_lost")
                        && first.getUUID().equals(thought.person()) && first.getName().getString().equals(thought.arg())), "败者没有留下带对手名的想法");
        helper.assertTrue(second.getHealth() == health && second.getLastHurtByMob() == null, "比武触发真实伤害");
        int killXp = Config.WARRIOR_XP_PER_KILL.get();
        helper.assertTrue(first.getGrowth().skillXp(SkillType.COMBAT) == killXp
                && second.getGrowth().skillXp(SkillType.COMBAT) == killXp, "胜败双方各应获得一次击杀的格斗经验");
        helper.assertTrue(first.getLedger().get(ResidentLedger.Keys.MOBS_KILLED) == 0
                && second.getLedger().get(ResidentLedger.Keys.MOBS_KILLED) == 0, "比武不能增加真实击杀次数");
        helper.assertTrue(first.getStatus().mood() == 56 && second.getStatus().mood() == 49, "性格心情结算错误");
        BmfTown.LOGGER.info("[ThoughtQA] spar without hobby: {} / {}", first.getStatus().mood(), second.getStatus().mood());
        helper.assertTrue(!Sparring.eligible(first, 4) && !Sparring.eligible(second, 4), "同日重复比武");
        helper.assertTrue(second.getMemoryState().impressions().stream().anyMatch(impression ->
                impression.type().equals("sparred") && impression.itemId().equals(first.getUUID().toString())),
                "比武没有记录对手");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void sparringTemperamentBiasesOnlyOneRealPairPerScene(GameTestHelper h) {
        int count = 32000;
        double previous = 0;
        for (int axis : new int[] {0, 25, 50, 75, 100}) {
            var random = RandomSource.create(20261215L);
            int successes = 0;
            for (int i = 0; i < count; i++) {
                var pair = Sparring.choosePair(List.of(0, 1), ignored -> axis, 8, random);
                if (pair == null) continue;
                h.assertTrue(!pair.challenger().equals(pair.opponent()), "No self challenge");
                successes++;
            }
            double rate = successes / (double) count;
            h.assertTrue(rate > previous && Math.abs(rate - Sparring.opportunity(axis, axis, 8)) < .012,
                    "Temperament varies a positive probability, not a mandatory challenge: " + axis + " (" + rate + ")");
            previous = rate;
        }
        h.assertTrue(Sparring.opportunity(50, 50, 8) == .125
                && Sparring.opportunity(0, 100, 8) < .125
                && Sparring.opportunity(100, 100, 1) == 1, "Neutral cadence and edge values");
        h.assertTrue(Sparring.choosePair(List.of(70), Integer::intValue, 1, RandomSource.create(0)) == null,
                "Without an opponent there is no challenge");

        var mixed = RandomSource.create(20261216L);
        int gentle = 0, keen = 0;
        for (int i = 0; i < count; i++) {
            var pair = Sparring.choosePair(List.of(0, 100), Integer::intValue, 8, mixed);
            if (pair == null) continue;
            if (pair.challenger() == 0) gentle++;
            else keen++;
        }
        h.assertTrue(gentle > 0 && keen >= gentle * 2.5 && keen <= gentle * 3.5,
                "Both can initiate; the assertive candidate has three times the neutral order weight when compared to 0");
        var beat = new Sparring.SceneBeat();
        UUID town = UUID.randomUUID(), nextTown = UUID.randomUUID();
        UUID plaza = UUID.randomUUID(), nextPlaza = UUID.randomUUID();
        h.assertTrue(beat.claim(200, town, plaza) && !beat.claim(200, town, plaza)
                && beat.claim(200, town, nextPlaza) && beat.claim(200, nextTown, plaza)
                && beat.claim(400, town, plaza), "At most one attempt per town/plaza/tick, even after host changes");
        h.succeed();
    }

    @GameTest(template = "fireworkstests.room13x6x11", batch = "sparTimeline", timeoutTicks = 300)
    public static void sparCommandSendsBothAndWaitsForArrival(GameTestHelper helper) {
        var level = helper.getLevel();
        for (int x = 1; x <= 11; x++) {
            for (int z = 3; z <= 5; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
                for (int y = 1; y <= 3; y++) {
                    helper.setBlock(new BlockPos(x, y, z), Blocks.AIR);
                }
            }
        }
        Resident first = helper.spawn(ModEntities.RESIDENT.get(), new BlockPos(1, 1, 4));
        Resident second = helper.spawn(ModEntities.RESIDENT.get(), new BlockPos(11, 1, 4));
        first.getStatus().setMood(10);
        second.getStatus().setMood(10);
        // Deterministic command bypasses the lottery, not the actual readiness checks.
        first.getStatus().setAxis(PersonalityAxis.WARLIKE, 0);
        second.getStatus().setAxis(PersonalityAxis.WARLIKE, 0);
        first.setOnGround(true);
        second.setOnGround(true);
        BlockPos floor = new BlockPos(6, 0, 4);
        BlockPos spot = helper.absolutePos(floor.above());
        var townId = java.util.UUID.randomUUID();
        var town = new com.bmf.bmfstown.town.Town(townId, "Spar test", "GameTest",
                level.dimension().location().toString(), helper.absolutePos(new BlockPos(1, 0, 3)),
                helper.absolutePos(new BlockPos(11, 3, 5)));
        var plaza = new com.bmf.bmfstown.town.TownZone(java.util.UUID.randomUUID(), "Plaza",
                spot.offset(-1, 0, -1), spot.offset(1, 0, 1));
        town.addZone(TownWandMode.PLAZA, plaza);
        var towns = com.bmf.bmfstown.town.TownSaveData.get(level);
        towns.add(town);
        first.getIdentity().setTownId(townId);
        second.getIdentity().setTownId(townId);
        long time = level.getDayTime();
        boolean scheduled = false;
        try {
            level.setDayTime(time - Math.floorMod(time, 24000L) + 10_100);
            var source = level.getServer().createCommandSourceStack().withLevel(level)
                    .withPosition(first.position()).withPermission(2).withSuppressedOutput();
            helper.assertTrue(first.distanceToSqr(second) > 25, "第二名镇民应在指令旧五格范围外");
            for (int x = -1; x <= 1; x++) {
                for (int z = -1; z <= 1; z++) {
                    helper.setBlock(floor.offset(x, 1, z), Blocks.STONE);
                }
            }
            helper.assertTrue(!LeisureGoal.requestSparTest(first, second, level), "没有落脚点的广场不得预约");
            for (int x = -1; x <= 1; x++) {
                for (int z = -1; z <= 1; z++) {
                    helper.setBlock(floor.offset(x, 1, z), Blocks.AIR);
                }
            }
            var firstGoal = first.getLeisureGoal();
            var secondGoal = second.getLeisureGoal();
            var stroll = second.goalSelector.getAvailableGoals().stream()
                    .filter(goal -> goal.getGoal() instanceof net.minecraft.world.entity.ai.goal.RandomStrollGoal)
                    .findFirst().orElseThrow();
            second.goalSelector.removeAllGoals(goal -> goal != stroll.getGoal() && goal != secondGoal);
            ((net.minecraft.world.entity.ai.goal.RandomStrollGoal) stroll.getGoal()).trigger();
            second.goalSelector.tick();
            helper.assertTrue(stroll.isRunning() && !second.getNavigation().isDone(), "测试前应有正在运行的普通闲逛");
            Path oldStroll = second.getNavigation().getPath();
            level.getServer().getCommands().performPrefixedCommand(source, "bmfstown socialtest spar");
            helper.assertTrue(firstGoal.canUse(), "指令应为第一人安排前往广场");
            firstGoal.start();
            second.goalSelector.tick();
            helper.assertTrue(!stroll.isRunning() && secondGoal.hasCurrent(), "比武赴约应接管同优先级的普通闲逛");
            helper.assertTrue(firstGoal.isSparring() && secondGoal.isSparring(), "应预订同一场比武");
            firstGoal.tick();
            secondGoal.tick();
            // 两人保持独立站位，导航目标由当时的租约和地形决定，不锁旧中心。
            var firstSpot = ((PlazaGatherActivity) firstGoal.currentVisit()).gatheringSpot();
            var secondSpot = ((PlazaGatherActivity) secondGoal.currentVisit()).gatheringSpot();
            var firstPath = first.getNavigation().getPath();
            Path approach = second.getNavigation().getPath();
            helper.assertTrue(firstSpot != null && secondSpot != null && !firstSpot.equals(secondSpot)
                    && plaza.contains(firstSpot) && plaza.contains(secondSpot)
                    && firstPath != null && !firstPath.isDone()
                    && approach != null && approach != oldStroll && !approach.isDone(),
                    "两人实际改走赴约路线，终点在同一广场内但不共格");
            first.moveTo(firstSpot.getBottomCenter());
            for (int i = 0; i < 45; i++) {
                firstGoal.tick();
            }
            helper.assertTrue(firstGoal.gatheringIn(plaza) && first.getGrowth().skillXp(SkillType.COMBAT) == 0
                    && firstGoal.isSparring(), "先到的人应该等候，不能结算或取消");
            second.moveTo(secondSpot.getBottomCenter());
            secondGoal.tick();
            helper.assertTrue(secondGoal.gatheringIn(plaza), "第二人到齐后才可以开打");
            if (first.distanceToSqr(second) > 4) {
                // 如果分配在斜对角，走近一格再演示完整切磋节拍，不靠重叠触发。
                var oneStepCloser = second.position().lerp(first.position(), .35);
                second.moveTo(oneStepCloser);
            }
            // 不让选择器与夹具重复推进；按真实服务器时间逐刻驱动同一对已预约的活动。
            first.setNoAi(true);
            second.setNoAi(true);
            first.getNavigation().stop();
            second.getNavigation().stop();
            int killXp = Config.WARRIOR_XP_PER_KILL.get();
            int preparation = Config.SPARRING_PREP_ENABLED.get() ? Config.SPARRING_PREP_SECONDS.get() * 20 : 0;
            int result = preparation + 20;
            long day = com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(level);
            for (int i = 0; i < 180; ++i) {
                firstGoal.tick();
                secondGoal.tick();
            }
            helper.assertTrue(first.getStatus().lastSparDay() != day && second.getStatus().lastSparDay() != day
                    && first.getGrowth().skillXp(SkillType.COMBAT) == 0 && second.getGrowth().skillXp(SkillType.COMBAT) == 0,
                    "同刻重复调用不得加快倒计时或提前给经验");
            for (int i = 1; i <= result + 40; i++) {
                final int age = i;
                helper.runAfterDelay(age, () -> {
                    boolean clean = true;
                    try {
                        firstGoal.tick();
                        secondGoal.tick();
                        if (age < result) {
                            helper.assertTrue(firstGoal.isSparring() && secondGoal.isSparring()
                                    && first.getGrowth().skillXp(SkillType.COMBAT) == 0
                                    && second.getGrowth().skillXp(SkillType.COMBAT) == 0
                                    && first.getStatus().lastSparDay() != day && second.getStatus().lastSparDay() != day,
                                    "准备及交手中不能提前结算：" + age);
                        } else {
                            helper.assertTrue(first.getGrowth().skillXp(SkillType.COMBAT) == killXp
                                    && second.getGrowth().skillXp(SkillType.COMBAT) == killXp
                                    && first.getStatus().lastSparDay() == day && second.getStatus().lastSparDay() == day,
                                    "到齐交手后双方各领取一次经验，收尾不重复：" + age);
                        }
                        if (age == result + 39) helper.assertTrue(firstGoal.isSparring() && secondGoal.isSparring(),
                                "胜负反应应留足两秒");
                        if (age == result + 40) {
                            helper.assertTrue(!firstGoal.hasCurrent() && !secondGoal.hasCurrent(),
                                    "比武收尾后双方释放活动和移动控制");
                            helper.succeed();
                        }
                        clean = age == result + 40;
                    } finally {
                        if (clean) {
                            firstGoal.stop();
                            secondGoal.stop();
                            level.setDayTime(time);
                            towns.remove(townId.toString(), null);
                        }
                    }
                });
            }
            scheduled = true;
        } finally {
            if (!scheduled) {
                level.setDayTime(time);
                towns.remove(townId.toString(), null);
            }
        }
    }

    @GameTest(template = TEMPLATE)
    public static void songCalendarAndPhraseBoundaries(GameTestHelper helper) {
        var rules = LeisureReactions.TAVERN_SONG_RULES;
        helper.assertTrue(EventSpecs.of(EventType.TAVERN_SONG).hasBehavior(), "独唱或合唱没有登记行为");
        helper.assertTrue(rules.canStartOnDay(Long.MIN_VALUE, 10) && !rules.canStartOnDay(10, 10)
                && !rules.canStartOnDay(10, 11) && rules.canStartOnDay(10, 12), "同一城镇应至少空出一个游戏日");
        helper.assertTrue(!rules.recruitmentBeat(245) && !rules.recruitmentBeat(305) && rules.recruitmentBeat(306)
                && rules.recruitmentBeat(550) && !rules.recruitmentBeat(611)
                && rules.hasRoom(2) && !rules.hasRoom(3), "独唱后才开放跟唱，含主唱最多四人");
        Resident resident = resident(helper, 1);
        resident.getStatus().setMood(100);
        helper.assertTrue(!Events.happen(resident, helper.getLevel(), EventType.TAVERN_SONG),
                "没有消费活动的居民启动了酒馆歌声");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void singingHoldsGuestsAcrossBudgetAndReleasesChorus(GameTestHelper helper) {
        var level = helper.getLevel();
        Resident lead = resident(helper, 1);
        Resident neighbor = resident(helper, 2);
        Resident patron = helper.spawn(ModEntities.RESIDENT.get(), new BlockPos(2, 1, 2));
        patron.setNoAi(true);
        lead.getStatus().setMood(0);
        neighbor.getStatus().setMood(0);
        BlockPos min = helper.absolutePos(new BlockPos(0, 0, 0));
        BlockPos max = helper.absolutePos(new BlockPos(2, 2, 2));
        var townId = java.util.UUID.randomUUID();
        var town = new com.bmf.bmfstown.town.Town(townId, "Song test", "GameTest",
                level.dimension().location().toString(), min, max);
        var tavern = new com.bmf.bmfstown.town.TownZone(java.util.UUID.randomUUID(), "Tavern", min, max.atY(min.getY()));
        var towns = com.bmf.bmfstown.town.TownSaveData.get(level);
        town.addZone(TownWandMode.TAVERN, tavern);
        towns.add(town);
        lead.getIdentity().setTownId(townId);
        patron.getIdentity().setTownId(townId);
        neighbor.getIdentity().markForeignVisit(java.util.UUID.randomUUID(), townId);
        try {
            var rules = LeisureReactions.TAVERN_SONG_RULES;
            var visit = new TavernVisitActivity();
            BlockPos musicBox = new BlockPos(0, 0, 0);
            helper.setBlock(musicBox, Blocks.JUKEBOX);
            BlockPos musicBoxPos = helper.absolutePos(musicBox);
            var box = (net.minecraft.world.level.block.entity.JukeboxBlockEntity) level.getBlockEntity(musicBoxPos);
            box.setTheItem(new ItemStack(Items.MUSIC_DISC_CAT));
            helper.assertTrue(com.bmf.bmfstown.entity.TavernDj.isPlayingIn(level, tavern),
                    "应检测到同一酒馆里的原版唱片正在播放");
            helper.assertTrue(TavernSong.create(lead, level, tavern, rules, 100, false) == null
                    && TavernSong.create(lead, level, tavern, rules, 100, true) == null,
                    "唱片播放期间，自然和指令起唱都必须让路");
            helper.assertTrue(town.lastTavernSongDay() == Long.MIN_VALUE, "被唱片挡下不能占用开唱日");
            box.getSongPlayer().stop(level, box.getBlockState());
            helper.assertTrue(!box.getTheItem().isEmpty() && !com.bmf.bmfstown.entity.TavernDj.isPlayingIn(level, tavern),
                    "停播的唱片留在机内时应恢复开唱资格");
            helper.setBlock(new BlockPos(2, 0, 2), Blocks.STONE);
            helper.assertTrue(visit.start(patron, level), "本镇客人需要有一个正常酒馆活动");
            visit.tick(patron, level);
            helper.assertTrue(visit.visitStartedForTest(), "已进酒馆应开始扣到访预算");
            var song = TavernSong.create(lead, level, tavern, rules, 100, false);
            helper.assertTrue(song != null, "没心情也应正常起唱");
            long today = com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(level);
            helper.assertTrue(com.bmf.bmfstown.town.Town.load(town.save()).lastTavernSongDay() == today,
                    "开唱日必须写入城镇存档");
            helper.assertTrue(TavernSong.create(lead, level, tavern, rules, 100, false) == null,
                    "自然开唱不能绕过本镇限日");
            song.recruit(level);
            song.recruit(level);
            helper.assertTrue(neighbor.getLeisureGoal().isPerformingTavernSong() && neighbor.jobSuspended(),
                    "没镇籍和没心情的外镇访客也应能跟唱");
            helper.assertTrue(patron.getLeisureGoal().isPerformingTavernSong(), "酒馆客人应成功跟唱");
            for (int i = visit.visitTicksLeftForTest(); i >= 0; i--) {
                helper.assertTrue(visit.tick(patron, level), "跟唱中即使预算耗尽也要继续");
            }
            helper.assertTrue(visit.visitTicksLeftForTest() == 0, "只挂起离店，原预算需要正常耗尽");
            song.stop();
            helper.assertTrue(!neighbor.getLeisureGoal().isPerformingTavernSong() && !neighbor.jobSuspended(),
                    "结束后要解除歌曲造成的作息挂起");
            helper.assertTrue(!visit.tick(patron, level), "唱完应退出已用完预算的正常访问");
            helper.assertTrue(TavernSong.create(lead, level, tavern, rules, 0, true) != null,
                    "测试命令应跳过概率和自然限日");
        } finally {
            towns.remove(townId.toString(), null);
        }
        helper.succeed();
    }
}
