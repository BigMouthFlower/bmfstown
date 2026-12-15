package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.domain.Events;
import com.bmf.bmfstown.entity.domain.ThoughtText;
import com.bmf.bmfstown.entity.profile.TraitType;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class QuietLifeTests {
    private static final String ROOM = "buildingtests.void13x14x11";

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
    public static void comfortRequiresVisibleDistressAndCannotBeRepeated(GameTestHelper h) {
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
            h.assertTrue(EmpathyVisit.witnessed(a, b, level), "Visible negative emote");
            a.setYRot(90);
            a.setYHeadRot(90);
            h.assertTrue(!EmpathyVisit.witnessed(a, b, level), "Behind the witness");
            a.setYRot(-90);
            a.setYHeadRot(-90);
            for (int y = 1; y < 4; ++y) h.setBlock(5, y, 4, Blocks.STONE);
            h.assertTrue(!EmpathyVisit.witnessed(a, b, level), "No evidence through a wall");
            for (int y = 1; y < 4; ++y) h.setBlock(5, y, 4, Blocks.AIR);
            a.getTraitState().setTraitForCommand(TraitType.STORY_LISTENER);
            h.assertTrue(!EmpathyVisit.witnessed(a, b, level), "Only empathy qualifies");
            a.getTraitState().setTraitForCommand(TraitType.EMPATHY);
            h.assertTrue(!EmpathyVisit.offer(a, b, level, 0, .99), "Refusal");
            h.assertTrue(!b.getLeisureGoal().freeForCompany(level) && !EmpathyVisit.offer(a, b, level, 0, 0),
                    "Refusal is not a reroll opportunity");
            h.assertTrue(b.getStatus().mood() == 10 && b.getStatus().hasDailyRoom(EventType.COMFORTED)
                    && !b.getLeisureGoal().hasQueuedLeisure(), "Refusal grants and schedules nothing");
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
            b.setLifeEmote((level.getGameTime() << 8) | 4);
            var ag = a.getLeisureGoal();
            var bg = b.getLeisureGoal();
            h.assertTrue(EmpathyVisit.offer(a, b, level, 0, 0) && ag.canUse() && bg.canUse()
                    && ag.currentVisit() instanceof EmpathyVisit && ag.currentVisit() == bg.currentVisit(),
                    "Only the selected pair can actually start");
            ag.tick();
            bg.tick();
            level.setDayTime(30000);
            ag.tick();
            bg.tick();
            h.assertTrue(ag.currentVisit() == null && bg.currentVisit() == null
                    && b.getStatus().hasDailyRoom(EventType.COMFORTED)
                    && b.getStatus().thoughts().stream().noneMatch(t -> t.key().endsWith(".comforted")),
                    "Changing day cancels the visit without consuming the allowance");
        } finally {
            level.setDayTime(old);
            towns.remove(id.toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void comfortReactionIsTemporaryAndSurvivesReload(GameTestHelper h) {
        var level = h.getLevel();
        var b = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(3, 1, 5));
        b.setNoAi(true);
        var s = b.getStatus();
        s.ensureGenerated(b, level);
        s.setMood(23);
        var helper = UUID.randomUUID();
        var arg = Events.Args.person("comforted", helper, "A");
        h.assertTrue(Events.happenWith(b, level, EventType.COMFORTED, null, arg)
                && s.mood() == 24, "Only one temporary point");
        var thought = s.thoughts().getLast();
        h.assertTrue(thought.key().endsWith(".comforted") && helper.equals(thought.person())
                && "B".equals(ThoughtText.presentArg(thought, (id, snapshot) -> "B")), "Named thought");
        var saved = s.save();
        h.assertTrue(saved.getInt("Mood") == 23, "Temporary relief never becomes base mood");
        s.loadFrom(saved);
        s.tickSenses(b, level);
        h.assertTrue(s.mood() == 24 && !Events.happenWith(b, level, EventType.COMFORTED, null, arg),
                "No stacking or duplicate thought after load");
        saved.putLong("ComfortUntil", level.getGameTime());
        s.loadFrom(saved);
        s.tickSenses(b, level);
        h.assertTrue(s.mood() == 23 && s.thoughts().getLast().equals(thought), "Expires without deleting history");
        h.succeed();
    }
}
