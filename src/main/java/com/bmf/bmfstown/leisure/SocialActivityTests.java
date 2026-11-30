package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.SeatEntity;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.domain.EventSpecs;
import com.bmf.bmfstown.entity.domain.Events;
import com.bmf.bmfstown.entity.domain.Status;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.entity.profile.SkillType;
import com.bmf.bmfstown.town.TownWandMode;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;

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
    public static void plazaZoneAppendOnly(GameTestHelper helper) {
        TownWandMode[] expected = {TownWandMode.TOWN, TownWandMode.DINING, TownWandMode.HOUSING,
                TownWandMode.WORK, TownWandMode.TAVERN, TownWandMode.PLAZA, TownWandMode.GRAVEYARD};
        for (int index = 0; index < expected.length; index++) {
            helper.assertTrue(TownWandMode.byIndex(index) == expected[index], "已存档区类型序号改变：" + index);
        }
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void plazaWindowExcludesNight(GameTestHelper helper) {
        helper.assertTrue(!PlazaGatherActivity.withinWindow(9999, 10000, 11800), "过早聚集");
        helper.assertTrue(PlazaGatherActivity.withinWindow(10000, 10000, 11800), "边界应允许进广场");
        helper.assertTrue(!PlazaGatherActivity.withinWindow(11800, 10000, 11800), "散场边界仍可聚集");
        helper.assertTrue(!PlazaGatherActivity.withinWindow(24000 + 11900, 10000, 11800), "次日入夜前仍聚集");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void plazaNeedsClearWeather(GameTestHelper helper) {
        helper.assertTrue(!PlazaGatherActivity.mayVisit(70, 40, 0, 1, false), "非晴天应不去广场");
        helper.assertTrue(PlazaGatherActivity.mayVisit(70, 40, 0, 1, true), "晴天应通过天气门");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void plazaLowMoodSkips(GameTestHelper helper) {
        helper.assertTrue(!PlazaGatherActivity.mayVisit(39, 40, 0, 1, true), "低心情进入广场");
        helper.assertTrue(PlazaGatherActivity.mayVisit(40, 40, 0, 1, true), "恰好 40 应放行");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void plazaOncePerDay(GameTestHelper helper) {
        var status = resident(helper, 1).getStatus();
        status.markPlazaVisit(6);
        Status loaded = Status.load(status.save(), new CompoundTag(), false);
        helper.assertTrue(!PlazaGatherActivity.mayVisit(50, 40, loaded.lastPlazaDay(), 6, true), "同一天重复去广场");
        helper.assertTrue(PlazaGatherActivity.mayVisit(50, 40, loaded.lastPlazaDay(), 7, true), "新一天应放行");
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
                && status.mood() == 50, "未落座就发放围火心情");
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
            BlockPos seat = CampfireRestActivity.findSeat(level, helper.absolutePos(fire));
            helper.assertTrue(seat != null, "验收区没有可用座位");
            resident.moveTo(seat.getBottomCenter());
            source = source.withPosition(resident.position());
            String command = "bmfstown socialtest campfire";
            helper.assertTrue(commands.getDispatcher().parse(command, source.withPermission(0))
                    .getContext().getNodes().isEmpty(), "普通玩家可以执行管理员测试命令");
            helper.assertTrue(goal.requestSocialTest(LeisureGoal.SocialTest.SPAR, level)
                    == LeisureGoal.TestResult.CONDITIONS, "未在广场聚集却开始比武");
            commands.performPrefixedCommand(source.withPermission(2), command);
            helper.assertTrue(goal.requestSocialTest(LeisureGoal.SocialTest.CAMPFIRE, level)
                    == LeisureGoal.TestResult.BUSY, "管理员命令没有登记测试请求");
            helper.assertTrue(goal.canUse(), "请求没有进入原有休闲 Goal");
            goal.start();
            goal.tick();
            helper.assertTrue(resident.getVehicle() instanceof SeatEntity, "没有执行原有营火落座行为");
            helper.assertTrue(resident.getStatus().mood() == 53, "没有走事件声明的围火心情结算");
            goal.stop();
        } finally {
            level.setDayTime(time);
        }
        helper.succeed();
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
                        Component.translatable(SkillType.CRAFTING.displayName())),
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

    @GameTest(template = TEMPLATE)
    public static void sparringRecordsResultWithoutDamage(GameTestHelper helper) {
        Resident first = resident(helper, 1);
        Resident second = resident(helper, 2);
        first.getStatus().setAxis(PersonalityAxis.WARLIKE, 70);
        second.getStatus().setAxis(PersonalityAxis.WARLIKE, 50);
        second.getStatus().setAxis(PersonalityAxis.COURAGE, 25);
        float health = second.getHealth();
        helper.assertTrue(Sparring.eligible(first, 4) && Sparring.eligible(second, 4), "健康镇民不该被挡下");
        Sparring.perform(first, second, helper.getLevel(), 4, true);
        helper.assertTrue(second.getHealth() == health && second.getLastHurtByMob() == null, "比武触发真实伤害");
        helper.assertTrue(first.getGrowth().skillXp(SkillType.COMBAT) == 8
                && second.getGrowth().skillXp(SkillType.COMBAT) == 4, "胜负经验错误");
        helper.assertTrue(first.getStatus().mood() == 56 && second.getStatus().mood() == 49, "性格心情结算错误");
        helper.assertTrue(!Sparring.eligible(first, 4) && !Sparring.eligible(second, 4), "同日重复比武");
        helper.assertTrue(second.getMemoryState().impressions().stream().anyMatch(impression ->
                impression.type().equals("sparred") && impression.itemId().equals(first.getUUID().toString())),
                "比武没有记录对手");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void songCalendarAndPhraseBoundaries(GameTestHelper helper) {
        var rules = EventSpecs.TAVERN_SONG_RULES;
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
            var rules = EventSpecs.TAVERN_SONG_RULES;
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
