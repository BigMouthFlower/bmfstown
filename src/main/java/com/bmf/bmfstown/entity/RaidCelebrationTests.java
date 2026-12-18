package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.calendar.TownCalendar;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RaidCelebrationTests {
    @GameTest(template="fireworkstests.room13x6x11")
    public static void woundsAndPersonallyLearnedLossSuppressVictoryGesture(GameTestHelper h) {
        var r = java.util.Objects.requireNonNull(ModEntities.RESIDENT.get().create(h.getLevel()));
        long day = TownCalendar.absoluteDay(h.getLevel());
        h.assertTrue(RaidCelebration.canRespond(r,day),"Healthy unengaged resident can respond");
        r.setHealth(r.getMaxHealth()/2);
        h.assertTrue(!RaidCelebration.canRespond(r,day),"Seriously wounded is not forced to cheer");
        r.setHealth(r.getMaxHealth());
        r.getMemoryState().remember("loss:example",day,"friend",day-10);
        h.assertTrue(!RaidCelebration.canRespond(r,day),"Recently learned loss, even if death was long ago");
        h.assertTrue(!RaidCelebration.canRespond(r,day+1),"Immediate bereavement survives midnight");
        h.assertTrue(RaidCelebration.canRespond(r,day+2),"Archived old loss is not a permanent veto");
        h.succeed();
    }
}
