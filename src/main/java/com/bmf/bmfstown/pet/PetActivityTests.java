package com.bmf.bmfstown.pet;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.domain.Status;
import com.bmf.bmfstown.preference.PreferenceSenses;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Cat;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PetActivityTests {
    private static Cat cat(GameTestHelper h) {
        var cat = h.spawn(EntityType.CAT, new BlockPos(5, 1, 4));
        cat.setNoAi(true);
        cat.setNoGravity(true);
        return cat;
    }

    @GameTest(batch = "companion_eligibility", template = CompanionTests.ROOM, timeoutTicks = 100)
    public static void noDriveByRewardsOrNeutralStrangers(GameTestHelper h) {
        var r = CompanionTests.resident(h, 3, "cat", true);
        var other = CompanionTests.resident(h, 6, null, false);
        var cat = cat(h);
        var l = h.getLevel();
        int before = r.getStatus().thoughts().size();
        PreferenceSenses.nearby(r, l);
        r.notePreference("bmfstown:animal/minecraft/cat");
        h.assertTrue(r.getStatus().mood() == 50 && r.getStatus().thoughts().size() == before
                && r.pendingPreferences("nature").contains("bmfstown:animal/minecraft/cat"),
                "sighting rewarded or spent a positive animal preference");
        h.assertTrue(PetActivity.interest(other, l, cat) == PetActivity.Interest.NONE
                && PetActivity.interest(r, l, cat) == PetActivity.Interest.FAVORITE, "neutral/favorite stranger");
        cat.getPersistentData().putUUID("BmfCaravanVisit", UUID.randomUUID());
        h.assertTrue(PetActivity.interest(r, l, cat) == PetActivity.Interest.NONE, "unpaid stock");
        cat.getPersistentData().remove("BmfCaravanVisit");
        var task = new PetActivity();
        h.assertTrue(task.canStart(r, l) && task.start(r, l), "should approach a favorite");
        r.setYHeadRot(-90);
        for (int i = 0; i < 50; i++) task.tick(r, l);
        task.abort(r, l);
        h.assertTrue(r.getStatus().mood() == 50 && r.getStatus().hasDailyRoom(EventType.ANIMAL_INTERACTION),
                "same-tick repeated calls or abort consumed reward");
        h.assertTrue(Companions.adopt(other, cat) && PetActivity.interest(r, l, cat) == PetActivity.Interest.FAVORITE,
                "other resident's favorite");
        h.succeed();
    }

    @GameTest(batch = "companion_obstruction", template = CompanionTests.ROOM, timeoutTicks = 100)
    public static void blockedOrVanishedTargetCannotPay(GameTestHelper h) {
        var r = CompanionTests.resident(h, 3, "cat", true);
        var cat = cat(h);
        var l = h.getLevel();
        var task = new PetActivity();
        h.assertTrue(task.canStart(r, l) && task.start(r, l), "start");
        h.setBlock(new BlockPos(4, 1, 4), Blocks.STONE);
        h.setBlock(new BlockPos(4, 2, 4), Blocks.STONE);
        task.tick(r, l);
        cat.discard();
        h.assertTrue(!task.tick(r, l) && r.getStatus().mood() == 50
                && r.getStatus().hasDailyRoom(EventType.ANIMAL_INTERACTION), "unloaded animal paid");
        h.succeed();
    }

    @GameTest(batch = "companion_liked", template = CompanionTests.ROOM, timeoutTicks = 120)
    public static void favoriteCompanion(GameTestHelper h) { observe(h, true, true, 3, "pet_favorite"); }

    @GameTest(batch = "companion_neutral", template = CompanionTests.ROOM, timeoutTicks = 120)
    public static void neutralCompanion(GameTestHelper h) { observe(h, true, false, 2, "pet_together"); }

    @GameTest(batch = "companion_unowned", template = CompanionTests.ROOM, timeoutTicks = 120)
    public static void unownedFavorite(GameTestHelper h) { observe(h, false, true, 2, "animal_interaction"); }

    @GameTest(batch = "companion_other", template = CompanionTests.ROOM, timeoutTicks = 120)
    public static void anotherResidentsFavorite(GameTestHelper h) {
        observe(h, false, true, 2, "animal_interaction", CompanionTests.resident(h, 8, null, false));
    }

    private static void observe(GameTestHelper h, boolean own, boolean liked, int expected, String thought, Resident... other) {
        var l = h.getLevel();
        var r = CompanionTests.resident(h, 3, liked ? "cat" : null, true);
        r.setNoGravity(true);
        var cat = cat(h);
        if (own || other.length != 0) h.assertTrue(Companions.adopt(own ? r : other[0], cat), "adopt");
        int records = r.experiences().size();
        int before = r.getStatus().mood();
        var task = new PetActivity();
        h.assertTrue(task.canStart(r, l) && task.start(r, l), "start");
        h.onEachTick(() -> {
            r.setYHeadRot(-90);
            if (!task.tick(r, l)) {
                h.assertTrue(r.getStatus().mood() == before + expected && r.experiences().size() == records
                        && r.getStatus().thoughts().stream().anyMatch(t -> t.key().endsWith("." + thought)
                            && t.arg() != null && t.arg().contains("entity.minecraft.cat")),
                        "wrong mood or missing concrete thought " + thought + " mood=" + r.getStatus().mood());
                var restored = Status.load(r.getStatus().save(), null, false);
                h.assertTrue(!restored.hasDailyRoom(EventType.ANIMAL_INTERACTION)
                        && !new PetActivity().canStart(r, l), "daily allowance not persistent");
                long now = l.getDayTime();
                try {
                    l.setDayTime(now + 24000);
                    restored.tickDaily(r, l);
                    h.assertTrue(restored.hasDailyRoom(EventType.ANIMAL_INTERACTION), "new day still blocked");
                } finally {
                    l.setDayTime(now);
                }
                h.succeed();
            }
        });
    }
}
