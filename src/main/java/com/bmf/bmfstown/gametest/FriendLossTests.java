package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.chronicle.FriendLosses;
import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.entity.Resident;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.MobSpawnType;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

/**
 * 好友悼念的送达契约：去重、持久、延后领取、跨镇不发。
 *
 * <p>用「死者已加载、好友未加载」的最小场景：好友对象只用于建交，
 * 不加入世界，因此死亡发生时必然走排队分支，后续再模拟入图领取。
 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class FriendLossTests {

    private record Scene(UUID town, Resident dead, Resident friend) {
    }

    /** 镇 + 已加载的死者 + 未加载的好友；三天双向交流后结友。 */
    private static Scene scene(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        UUID town = AlchemyScaffold.prepareTown(helper, new BlockPos(1, 0, 1),
                new BlockPos(11, 0, 9), 0).town().id();
        Resident dead = helper.spawn(ModEntities.RESIDENT.get(), new BlockPos(3, 1, 4));
        Resident friend = ModEntities.RESIDENT.get().create(level);
        if (friend == null) {
            helper.fail("镇民实体创建失败");
            return null;
        }
        dead.getIdentity().setTownId(town);
        friend.getIdentity().setTownId(town);

        Friendships friendships = Friendships.get(level);
        friendships.record(level, dead, friend, 100L);
        friendships.record(level, friend, dead, 101L);
        friendships.record(level, dead, friend, 102L);
        if (!friendships.areFriends(dead.getUUID(), friend.getUUID())) {
            helper.fail("前置失败：三天双向交流后应结为好友");
        }
        return new Scene(town, dead, friend);
    }

    /** 同一好友同一死者重复上报，只应排一条。 */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void dedupesQueuedLoss(GameTestHelper helper) {
        Scene s = scene(helper);
        ServerLevel level = helper.getLevel();
        String name = s.dead().getName().getString();
        FriendLosses.onDeath(level, s.town(), s.dead().getUUID(), name);
        FriendLosses.onDeath(level, s.town(), s.dead().getUUID(), name);

        int queued = FriendLosses.testOnlyPendingCount(level, s.friend().getUUID());
        helper.assertTrue(queued == 1, "同一死者重复上报应只排队 1 条，实际 " + queued);
        helper.succeed();
    }

    /** 排队必须随主世界 SavedData 落档，读档后仍能命中。 */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void pendingSurvivesReload(GameTestHelper helper) {
        Scene s = scene(helper);
        ServerLevel level = helper.getLevel();
        UUID friendId = s.friend().getUUID();
        UUID deadId = s.dead().getUUID();
        FriendLosses.onDeath(level, s.town(), deadId, s.dead().getName().getString());

        helper.assertTrue(FriendLosses.testOnlyPendingCount(level, friendId) == 1,
                "死亡后应排入 1 条待送达");
        helper.assertTrue(FriendLosses.testOnlyHasPendingAfterReload(level, friendId, deadId),
                "存读往返后待送达应仍在，不能因为没落档而丢");
        helper.succeed();
    }

    /** 未加载的好友入图回到同镇时领取；领取后不重复送达。 */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void deliversWhenFriendJoins(GameTestHelper helper) {
        Scene s = scene(helper);
        ServerLevel level = helper.getLevel();
        UUID friendId = s.friend().getUUID();
        FriendLosses.onDeath(level, s.town(), s.dead().getUUID(), s.dead().getName().getString());
        helper.assertTrue(FriendLosses.testOnlyPendingCount(level, friendId) == 1,
                "入图前应有一条待送达");

        BlockPos pos = helper.absolutePos(new BlockPos(5, 1, 4));
        s.friend().moveTo(pos.getBottomCenter());
        s.friend().finalizeSpawn(level, level.getCurrentDifficultyAt(pos), MobSpawnType.MOB_SUMMONED, null);
        helper.assertTrue(level.addFreshEntity(s.friend()), "好友真实入图失败"); // EntityJoinLevelEvent 同步领取

        helper.assertTrue(FriendLosses.testOnlyPendingCount(level, friendId) == 0,
                "回到同镇入图后应领取并清空待送达");
        helper.assertTrue(FriendLosses.claim(level, s.friend()) == 0,
                "已领取的悼念不应重复送达");
        helper.succeed();
    }

    /** 好友已搬去别的镇：不送达，也不留下死账。 */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void crossTownDropsPending(GameTestHelper helper) {
        Scene s = scene(helper);
        ServerLevel level = helper.getLevel();
        UUID friendId = s.friend().getUUID();
        FriendLosses.onDeath(level, s.town(), s.dead().getUUID(), s.dead().getName().getString());

        s.friend().getIdentity().setTownId(UUID.randomUUID());
        int delivered = FriendLosses.claim(level, s.friend());

        helper.assertTrue(delivered == 0, "跨镇好友不应收到悼念，实际送达 " + delivered);
        helper.assertTrue(FriendLosses.testOnlyPendingCount(level, friendId) == 0,
                "跨镇记录应丢弃，不能留成永远领不到的死账");
        helper.succeed();
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void delayedLossKeepsOccurrenceAndKnowledgeDays(GameTestHelper helper) {
        Scene s = scene(helper);
        ServerLevel level = helper.getLevel();
        long before = level.getDayTime();
        String key = "loss:" + s.dead().getUUID();
        try {
            FriendLosses.onDeath(level, s.town(), s.dead().getUUID(), "甲");
            helper.assertTrue(!s.friend().getMemoryState().hasExperience(key), "好友未获知前不能写入悼念");
            level.setDayTime(before + 48000L);
            helper.assertTrue(FriendLosses.claim(level, s.friend()) == 1, "两天后只送达一条");
            var reloaded = new com.bmf.bmfstown.entity.domain.MemoryState();
            reloaded.loadFrom(s.friend().getMemoryState().save());
            var loss = reloaded.experiences().stream().filter(e -> e.key().equals(key)).findFirst().orElseThrow();
            helper.assertTrue(loss.day() == before / 24000L + 2, "铭记日期应是知情日");
            helper.assertTrue(loss.occurredDay() == before / 24000L, "存读后保留原死亡日");
            helper.assertTrue(!reloaded.remember(key, loss.day() + 1, "重复"), "同人悼念不重复");
        } finally {
            level.setDayTime(before);
        }
        helper.succeed();
    }

    private FriendLossTests() {
    }
}
