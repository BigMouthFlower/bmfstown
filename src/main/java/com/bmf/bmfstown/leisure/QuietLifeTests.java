package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.domain.Events;
import com.bmf.bmfstown.entity.domain.ThoughtText;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.TraitType;
import com.bmf.bmfstown.gametest.SpeechTests;
import com.bmf.bmfstown.social.DialogEngine;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class QuietLifeTests {
    private static final String ROOM = "buildingtests.void13x14x11";
    private static final EmpathyVisit.Lines TEST_COMFORT = new EmpathyVisit.Lines(
            net.minecraft.network.chat.Component.literal("fixture: first"),
            net.minecraft.network.chat.Component.literal("fixture: reply"),
            net.minecraft.network.chat.Component.literal("fixture: last"));

    @GameTest(template = ROOM)
    public static void preferenceChangesLeisureOrderNotEligibility(GameTestHelper h) {
        int[] quiet = new int[3];
        for (int i = 0; i < 3; ++i) {
            var random = RandomSource.create(1965);
            for (int n = 0; n < 4000; ++n) {
                int index = i;
                LeisureGoal.choose(i * 50, random, c -> {
                    if (c.setting() == LeisureGoal.Setting.QUIET) ++quiet[index];
                    return true;
                });
            }
        }
        var tried = new java.util.HashSet<LeisureGoal.Choice>();
        LeisureGoal.choose(0, RandomSource.create(42), c -> {
            h.assertTrue(tried.add(c), "No activity probed twice");
            return false;
        });
        h.assertTrue(tried.size() == 7, "All activities retain a chance");
        h.assertTrue(quiet[0] > quiet[1] && quiet[1] > quiet[2] && quiet[0] < 4000 && quiet[2] > 0,
                "Social axis should bias but never force solitude");
        h.succeed();
    }

    @GameTest(template = ROOM, skyAccess = true)
    public static void realVisibleSceneryOnly(GameTestHelper h) {
        var level = h.getLevel();
        var self = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(3, 1, 5));
        self.setNoAi(true);
        var p = h.absolutePos(new BlockPos(6, 1, 5));
        h.setBlock(6, 0, 5, Blocks.GRASS_BLOCK);
        h.setBlock(6, 1, 5, Blocks.POPPY);
        h.assertTrue(QuietObservation.feature(level, p) == QuietObservation.Kind.FLOWER
                && QuietObservation.visible(self, level, Vec3.atCenterOf(p)), "Visible flower");
        for (int i = 1; i <= 4; i++) h.setBlock(5, i, 5, Blocks.STONE);
        h.assertTrue(!QuietObservation.visible(self, level, Vec3.atCenterOf(p)), "Cannot watch through a wall");
        h.setBlock(6, 1, 5, Blocks.WITHER_ROSE);
        h.assertTrue(QuietObservation.feature(level, p) == null, "Do not choose a harmful flower");
        h.setBlock(6, 1, 5, Blocks.WATER);
        h.assertTrue(QuietObservation.feature(level, p) == QuietObservation.Kind.WATER, "Water surface");
        h.setBlock(6, 2, 5, Blocks.STONE);
        h.assertTrue(QuietObservation.feature(level, p) == null, "Covered water");
        h.setBlock(3, 4, 5, Blocks.STONE);
        long previous = level.getDayTime();
        try {
            level.setDayTime(500);
            h.assertTrue(!QuietObservation.sunVisible(self, level), "No sunrise through the ceiling");
            h.assertTrue(QuietObservation.sunTarget(level, p).equals(p.east(12).above(2)),
                    "Sunrise viewing ray heads east and slightly upward");
            level.setDayTime(11800);
            h.assertTrue(QuietObservation.sunTarget(level, p).equals(p.west(12).above(2)),
                    "Sunset viewing ray heads west and slightly upward");
        } finally {
            level.setDayTime(previous);
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void comfortRequiresRealRecentLossAndSight(GameTestHelper h) {
        var level = h.getLevel();
        long previous = level.getDayTime();
        var towns = TownSaveData.get(level);
        var id = UUID.randomUUID();
        var town = new Town(id, "Companionship", "GameTest", level.dimension().location().toString(),
                h.absolutePos(BlockPos.ZERO), h.absolutePos(new BlockPos(12, 12, 10)));
        towns.add(town);
        try {
            level.setDayTime(6000);
            for (int x = 1; x <= 10; ++x) h.setBlock(x, 0, 4, Blocks.STONE);
            var a = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(3, 1, 4));
            var b = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(6, 1, 4));
            a.getIdentity().setTownId(id);
            b.getIdentity().setTownId(id);
            a.setYRot(-90);
            a.setYHeadRot(-90);
            a.setXRot(0);
            a.getTraitState().setTraitForCommand(TraitType.EMPATHY);
            b.getStatus().setMood(10);
            h.assertTrue(!EmpathyVisit.witnessed(a, b, level), "Low mood alone is not visible evidence");
            b.setLifeEmote((level.getGameTime() << 8) | 4);
            b.getStatus().setMood(0);
            Events.happen(b, level, EventType.STARVING, -3);
            h.assertTrue(!EmpathyVisit.witnessed(a, b, level), "表态、低心情与在零分截断的负事件均不是实际掉分");
            b.getStatus().setMood(45);
            Events.happen(b, level, EventType.NO_SLEEP, -3);
            h.assertTrue(EmpathyVisit.witnessed(a, b, level), "实际掉心情且现场能观察");
            a.setYRot(90);
            a.setYHeadRot(90);
            h.assertTrue(!EmpathyVisit.witnessed(a, b, level), "Behind the witness");
            a.setYRot(-90);
            a.setYHeadRot(-90);
            for (int y = 1; y < 4; ++y) h.setBlock(5, y, 4, Blocks.STONE);
            h.assertTrue(!EmpathyVisit.witnessed(a, b, level), "No evidence through a wall");
            for (int y = 1; y < 4; ++y) h.setBlock(5, y, 4, Blocks.AIR);
            a.getTraitState().setTraitForCommand(TraitType.WANDERLUST);
            h.assertTrue(!EmpathyVisit.witnessed(a, b, level), "Only empathy qualifies");
            a.getTraitState().setTraitForCommand(TraitType.EMPATHY);
            int mood = b.getStatus().mood();
            h.assertTrue(!EmpathyVisit.offer(a, b, level, 0, 0, null)
                    && a.getTraitState().mayComfort(0) && b.getStatus().mood() == mood
                    && !b.getLeisureGoal().hasQueuedLeisure(), "未定正文不占位、不消费、不产生静默效果");
        } finally {
            level.setDayTime(previous);
            towns.remove(id.toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void shorelineSeatSharesClaimAndReleasesAfterWaterRemoval(GameTestHelper h) {
        var level = h.getLevel();
        var towns = TownSaveData.get(level);
        var id = UUID.randomUUID();
        towns.add(new Town(id, "Shoreline", "GameTest", level.dimension().location().toString(),
                h.absolutePos(BlockPos.ZERO), h.absolutePos(new BlockPos(12, 12, 10))));
        var feet = h.absolutePos(new BlockPos(4, 1, 5));
        h.setBlock(4, 0, 5, Blocks.STONE);
        h.setBlock(5, 0, 5, Blocks.STONE);
        h.setBlock(6, 0, 5, Blocks.WATER);
        h.setBlock(4, 10, 5, Blocks.STONE); // not sky-facing or a shallow roof; water is the only candidate
        var r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(4, 1, 5));
        var other = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(9, 1, 5));
        r.getIdentity().setTownId(id);
        r.moveTo(feet.getBottomCenter());
        r.setOnGround(true);
        var rest = new QuietObservation();
        try {
            h.assertTrue(LeisurePositions.holdPublic(level, other, feet.east()), "Distinct spot can be held");
            h.assertTrue(com.bmf.bmfstown.entity.StandingClaims.holdLeisure(level, other, feet)
                    && !rest.canStart(r, level), "Do not steal another leisure spot");
            LeisurePositions.release(level, other, feet);
            h.assertTrue(rest.canStart(r, level) && rest.start(r, level) && rest.tick(r, level)
                    && r.getVehicle() instanceof com.bmf.bmfstown.entity.SeatEntity,
                    "Sit by actual water on a free public floor");
            h.assertTrue(!com.bmf.bmfstown.entity.StandingClaims.available(level, other, feet),
                    "A second actor cannot claim the occupied shoreline spot");
            h.setBlock(6, 0, 5, Blocks.STONE);
            for (int i = 0; i < 6 && r.isPassenger(); ++i) rest.tick(r, level);
            h.assertTrue(!r.isPassenger() && com.bmf.bmfstown.entity.StandingClaims.available(level, other, feet),
                    "No orphan seat or lease after water disappears");
        } finally {
            rest.abort(r, level);
            LeisurePositions.release(level, other, feet);
            LeisurePositions.release(level, other, feet.east());
            towns.remove(id.toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void interruptionCannotGrantComfort(GameTestHelper h) {
        var level = h.getLevel();
        long old = level.getDayTime();
        var towns = TownSaveData.get(level);
        UUID id = UUID.randomUUID();
        towns.add(new Town(id, "Visit", "GameTest", level.dimension().location().toString(),
                h.absolutePos(BlockPos.ZERO), h.absolutePos(new BlockPos(12, 12, 10))));
        try {
            level.setDayTime(6000);
            for (int x = 1; x <= 10; ++x) h.setBlock(x, 0, 4, Blocks.STONE);
            var a = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(3, 1, 4));
            var b = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(5, 1, 4));
            a.getIdentity().setTownId(id);
            b.getIdentity().setTownId(id);
            a.setYRot(-90);
            a.setYHeadRot(-90);
            a.setXRot(0);
            a.getTraitState().setTraitForCommand(TraitType.EMPATHY);
            Events.happen(b, level, EventType.STARVING, -3);
            var ag = a.getLeisureGoal();
            var bg = b.getLeisureGoal();
            h.assertTrue(EmpathyVisit.offer(a, b, level, 0, 0, TEST_COMFORT) && ag.canUse() && bg.canUse()
                    && ag.currentVisit() instanceof EmpathyVisit && ag.currentVisit() == bg.currentVisit(),
                    "Only the selected pair can actually start");
            bg.tick();
            com.bmf.bmfstown.social.DialogEngine.diagnostic(() -> { ag.tick(); return true; });
            level.setDayTime(30000);
            ag.tick();
            bg.tick();
            h.assertTrue(ag.currentVisit() == null && bg.currentVisit() == null
                    && a.getTraitState().mayComfort(0)
                    && b.getStatus().thoughts().stream().noneMatch(t -> t.key().endsWith(".comforted")),
                    "Changing day cancels the visit without consuming the allowance");
        } finally {
            level.setDayTime(old);
            towns.remove(id.toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "empathyProtocol", timeoutTicks = 120)
    public static void comfortNeedsRealThreeTurnsAndUsesHelperAllowance(GameTestHelper h) {
        var level = h.getLevel();
        var towns = TownSaveData.get(level);
        UUID id = UUID.randomUUID();
        towns.add(new Town(id, "Visit", "GameTest", level.dimension().location().toString(),
                h.absolutePos(BlockPos.ZERO), h.absolutePos(new BlockPos(12, 12, 10))));
        for (int x = 1; x <= 11; ++x) h.setBlock(x, 0, 4, Blocks.STONE);
        var a = comfortActor(h, id, 3, true);
        var b = comfortActor(h, id, 5, false);
        var c = comfortActor(h, id, 8, true);
        var d = comfortActor(h, id, 10, false);
        var residents = List.of(a, b, c, d);
        var ear = new SpeechTests.Ear(level, b.position());
        Runnable cleanup = () -> {
            ear.close();
            for (var r : residents) {
                r.getLeisureGoal().stop();
                r.discard();
            }
            towns.remove(id.toString(), null);
        };
        boolean scheduled = false;
        try {
            duringFixtureDay(level, () -> {
                turnTowardPartner(a, b);
                turnTowardPartner(c, d);
                // 注入真实、不附带台词的情绪事件，而非可能抢占乙/丁的嘴忙锁的饥饿台词。
                h.assertTrue(Events.happen(b, level, EventType.TIMID_SCARED, -3)
                                && Events.happen(d, level, EventType.TIMID_SCARED, -3)
                                && DialogEngine.isMouthFree(b, level.getGameTime())
                                && DialogEngine.isMouthFree(d, level.getGameTime()),
                        "Both recipients have real mood-loss evidence without pre-existing lines");
                h.assertTrue(EmpathyVisit.offer(a, b, level, 0, 0, TEST_COMFORT)
                        && EmpathyVisit.offer(c, d, level, 0, .99, TEST_COMFORT)
                        && a.getLeisureGoal().canUse() && b.getLeisureGoal().canUse()
                        && c.getLeisureGoal().canUse() && d.getLeisureGoal().canUse(),
                        "Both pairs start real visits; only one will answer");
            });
            int before = b.getStatus().mood();
            int refused = d.getStatus().mood();
            for (int tick = 1; tick <= 82; tick++) {
                final int index = tick;
                h.runAfterDelay(tick, () -> {
                    try {
                        duringFixtureDay(level, () -> DialogEngine.diagnostic(() -> {
                            turnTowardPartner(a, b);
                            turnTowardPartner(b, a);
                            turnTowardPartner(c, d);
                            turnTowardPartner(d, c);
                            b.getLeisureGoal().tick();
                            d.getLeisureGoal().tick();
                            a.getLeisureGoal().tick();
                            c.getLeisureGoal().tick();
                            return true;
                        }));
                        var accepted = ear.lines().stream().filter(x -> x.speakerUuid().equals(a.getUUID())
                                || x.speakerUuid().equals(b.getUUID())).toList();
                        if (index < 81) {
                            h.assertTrue(b.getStatus().mood() == before && a.getTraitState().mayComfort(0),
                                    "No mood or allowance settlement before the third turn, tick " + index);
                        }
                        if (index == 1 || index == 41) {
                            h.assertTrue(accepted.size() == (index == 1 ? 1 : 2)
                                            && accepted.getLast().speakerUuid().equals((index == 1 ? a : b).getUUID()),
                                    "Actual inquiry and response packets occur on tick " + index
                                            + "; received=" + accepted.stream().map(x -> x.body().getString()).toList()
                                            + "; visits=" + (a.getLeisureGoal().currentVisit() != null)
                                            + "/" + (b.getLeisureGoal().currentVisit() != null));
                        }
                        if (index == 82) {
                            h.assertTrue(accepted.size() == 3 && accepted.stream()
                                            .allMatch(x -> x.conversationId() == accepted.getFirst().conversationId())
                                            && accepted.get(0).speakerUuid().equals(a.getUUID())
                                            && accepted.get(1).speakerUuid().equals(b.getUUID())
                                            && accepted.get(2).speakerUuid().equals(a.getUUID()),
                                    "甲问乙真实答、甲最后开导；是同一会话的三句");
                            h.assertTrue(b.getStatus().mood() == before + Config.MOOD_TRAIT_VALUE.get()
                                    && b.getStatus().thoughts().getLast().person().equals(a.getUUID())
                                    && b.getStatus().hasDailyRoom(EventType.COMFORTED),
                                    "正向心情一次，受助者不设每日限额");
                            var helper = a.getTraitState();
                            helper.loadFrom(helper.save());
                            h.assertTrue(!helper.mayComfort(0) && !helper.mayComfort(-1) && helper.mayComfort(1),
                                    "成功只限帮助者，跨日恢复，重载和回拨都不再发放同一天");
                            h.assertTrue(ear.linesFrom(c).size() == 1 && ear.linesFrom(d).isEmpty()
                                            && d.getStatus().mood() == refused && c.getTraitState().mayComfort(0),
                                    "被问者实际没搭话，开导者不补第三句或正向效果");
                            cleanup.run();
                            h.succeed();
                        }
                    } catch (RuntimeException | AssertionError failure) {
                        cleanup.run();
                        throw failure;
                    }
                });
            }
            scheduled = true;
        } finally {
            if (!scheduled) cleanup.run();
        }
    }

    private static Resident comfortActor(GameTestHelper h, UUID town, int x, boolean helper) {
        var r = new ComfortActor(h.getLevel());
        r.moveTo(h.absolutePos(new BlockPos(x, 1, 4)).getBottomCenter());
        r.setNoGravity(true);
        r.setOnGround(true);
        r.getRandom().setSeed(x);
        r.getIdentity().setTownId(town);
        r.getIdentity().setProfession(ProfessionType.NONE);
        r.getTraitState().setTraitForCommand(helper ? TraitType.EMPATHY : TraitType.WANDERLUST);
        r.getStatus().ensureGenerated(r, h.getLevel());
        for (var axis : PersonalityAxis.values()) r.getStatus().setAxis(axis, 50);
        r.getStatus().setMood(60);
        h.assertTrue(h.getLevel().addFreshEntity(r), "Real fixture actor was added to the level");
        return r;
    }

    // 实体保持可行动，真实的安全、视线、说话与事件条件仍由生产代码判断。
    // 不让场景外的日结、饥饿、感知和调度改变本协议用例的基准心情与位置。
    private static final class ComfortActor extends Resident {
        private ComfortActor(ServerLevel level) {
            super(ModEntities.RESIDENT.get(), level);
            goalSelector.removeAllGoals(goal -> true);
        }

        @Override protected void customServerAiStep() {}
    }

    // 固定本次访问时段；立刻恢复共享白天计时，不修改 gameTime，轮次仍跨真实服务端刻推进。
    private static void duringFixtureDay(ServerLevel level, Runnable action) {
        long previous = level.getDayTime();
        try {
            level.setDayTime(6000);
            action.run();
        } finally {
            level.setDayTime(previous);
        }
    }

    private static void turnTowardPartner(Resident resident, Resident partner) {
        var direction = partner.position().subtract(resident.position());
        float y = (float) Math.toDegrees(Math.atan2(-direction.x, direction.z));
        setFacing(resident, y);
    }

    private static void setFacing(Resident resident, float y) {
        resident.setYRot(y);
        resident.setYHeadRot(y);
        resident.setXRot(0);
    }

    @GameTest(template = ROOM)
    public static void comfortReactionPersistsAndHasNoRecipientDailyCap(GameTestHelper h) {
        var level = h.getLevel();
        var b = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(3, 1, 5));
        b.setNoAi(true);
        var s = b.getStatus();
        s.ensureGenerated(b, level);
        s.setMood(23);
        s.setAxis(com.bmf.bmfstown.entity.profile.PersonalityAxis.HOPE, 50);
        int gain = com.bmf.bmfstown.config.Config.MOOD_TRAIT_VALUE.get();
        var helper = UUID.randomUUID();
        var arg = Events.Args.person("comforted", helper, "A");
        h.assertTrue(Events.happenWith(b, level, EventType.COMFORTED, null, arg)
                && s.mood() == 23 + gain, "普通正向心情已真实入账");
        var thought = s.thoughts().getLast();
        h.assertTrue(thought.key().endsWith(".comforted") && helper.equals(thought.person())
                && "B".equals(ThoughtText.presentArg(thought, (id, snapshot) -> "B")), "Named thought");
        var saved = s.save();
        h.assertTrue(saved.getInt("Mood") == 23 + gain, "正向心情与其他事件使用同一存档");
        saved.putLong("ComfortUntil", level.getGameTime() + 1200);
        s.loadFrom(saved);
        s.tickSenses(b, level);
        h.assertTrue(s.mood() == 23 + gain && s.thoughts().getLast().equals(thought),
                "旧临时状态不起效，已写历史保留");
        var other = Events.Args.person("comforted", UUID.randomUUID(), "C");
        h.assertTrue(Events.happenWith(b, level, EventType.COMFORTED, null, other)
                && s.mood() == 23 + 2 * gain, "不同帮助者的成功不被共同日额阻断");
        h.succeed();
    }
}
