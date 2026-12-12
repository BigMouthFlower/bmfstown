package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.Resident;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** 已选定落脚点；只拦当前调用在该点生成的过客，不影响其他批次或掷点。 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class WandererArrivalTests {
    @GameTest(template = "fireworkstests.room13x6x11")
    public static void onlyAdmittedWanderersAreAnnounced(GameTestHelper helper) {
        checkArrival(helper, 1, 0);
        checkArrival(helper, 1, 1);
        checkArrival(helper, 3, 1);
        helper.succeed();
    }

    private static void checkArrival(GameTestHelper helper, int attempts, int refused) {
        ServerLevel level = helper.getLevel();
        BlockPos spot = helper.absolutePos(new BlockPos(3, 1, 4));
        List<Resident> tried = new ArrayList<>();
        Consumer<EntityJoinLevelEvent> observer = event -> {
            if (event.getLevel() == level && event.getEntity() instanceof Resident guest
                    && guest.getIdentity().isWanderer() && spot.equals(guest.blockPosition())) {
                tried.add(guest);
                if (tried.size() <= refused) {
                    event.setCanceled(true);
                }
            }
        };
        NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, observer);
        try {
            int arrived = Wanderers.arrive(level, spot, attempts);
            helper.assertTrue(tried.size() == attempts, "取消入图不改变原定尝试次数");
            helper.assertTrue(arrived == attempts - refused, "过客人数只算实际入图者");
            for (int i = 0; i < attempts; i++) {
                Resident guest = tried.get(i);
                helper.assertTrue((level.getEntity(guest.getUUID()) == guest) == (i >= refused),
                        "过客落地结果应与入图许可一致");
            }
        } finally {
            NeoForge.EVENT_BUS.unregister(observer);
            tried.stream().filter(r -> level.getEntity(r.getUUID()) == r).forEach(Resident::discard);
        }
    }

    private WandererArrivalTests() {
    }
}
