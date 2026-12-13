package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.chronicle.FriendLosses;
import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.entity.Resident;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.MobSpawnType;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;
import java.util.function.Consumer;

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

    /** 镇 + 已加载的死者 + 未加载的好友；四天双向同好交流后结友。 */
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
        friendships.record(level, friend, dead, 99L, true);
        friendships.record(level, dead, friend, 100L, true);
        friendships.record(level, friend, dead, 101L, true);
        friendships.record(level, dead, friend, 102L, true);
        if (!friendships.areFriends(dead.getUUID(), friend.getUUID())) {
            helper.fail("前置失败：四天双向同好交流后应结为好友");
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
        String key = "loss:" + s.dead().getUUID();
        Consumer<EntityJoinLevelEvent> cancel = e -> {
            if (e.getEntity() == s.friend()) e.setCanceled(true);
        };
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, EntityJoinLevelEvent.class, cancel);
        try {
            helper.assertTrue(!level.addFreshEntity(s.friend()), "受控取消第一次入图");
        } finally {
            NeoForge.EVENT_BUS.unregister(cancel);
        }
        helper.assertTrue(FriendLosses.testOnlyPendingCount(level, friendId) == 1
                && !s.friend().getMemoryState().hasExperience(key), "入图被取消不应提前领取");
        s.friend().setNoAi(true);
        helper.assertTrue(level.addFreshEntity(s.friend()), "好友真实入图失败");
        helper.assertTrue(FriendLosses.testOnlyPendingCount(level, friendId) == 1,
                "尚未运行实体 tick，不提前领取");
        helper.runAfterDelay(4, () -> {
            helper.assertTrue(FriendLosses.testOnlyPendingCount(level, friendId) == 0
                    && s.friend().getMemoryState().hasExperience(key), "首个有效 tick 后领取并清空待送达");
            helper.assertTrue(FriendLosses.claim(level, s.friend()) == 0, "已领取的悼念不应重复送达");
            helper.succeed();
        });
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

    /** 用补送前关系继续发展的反事实夹具，验证死亡快照不会按事后关系重新估算。 */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void griefUsesDeathSnapshotAndClaimsOnce(GameTestHelper h) {
        Scene s = scene(h);
        var l = h.getLevel();
        Resident a = s.dead(), b = s.friend();
        var bonds = Friendships.get(l);
        b.getStatus().setAxis(com.bmf.bmfstown.entity.profile.PersonalityAxis.HOPE, 50);
        b.getStatus().setMood(50);
        FriendLosses.onDeath(l,s.town(),a.getUUID(),"原名");
        for(int i=103;i<=116;i++) bonds.record(l,a,b,i);
        h.assertTrue(bonds.bond(a.getUUID(),b.getUUID()).stage()==Friendships.Stage.CLOSE,
                "前置：排队时普通朋友，补领时关系已变");
        FriendLosses.onDeath(l,s.town(),a.getUUID(),"不可覆盖");
        h.assertTrue(b.getStatus().mood()==50, "未送达无影响");
        h.assertTrue(FriendLosses.claim(l,b)==1 && b.getStatus().mood()==47,
                "按死亡时普通朋友影响，不用现值");
        var thought = b.getStatus().thoughts().getLast();
        h.assertTrue("原名".equals(thought.arg()) && thought.key().endsWith("friend_loss"),
                "想法使用事实当时姓名");
        h.assertTrue(FriendLosses.claim(l,b)==0 && b.getStatus().mood()==47,"不重复领取");
        h.succeed();
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void twoAcceptedDeathsSameIdentityRemainSeparate(GameTestHelper h) {
        Scene s = scene(h);
        var l = h.getLevel();
        Resident a = s.dead(), b = s.friend();
        for(int i=103;i<=116;i++) Friendships.get(l).record(l,a,b,i);
        b.getStatus().setAxis(com.bmf.bmfstown.entity.profile.PersonalityAxis.HOPE, 50);
        b.getStatus().setMood(50);
        a.setHealth(0F);
        a.die(l.damageSources().generic());
        UUID first = com.bmf.bmfstown.town.GraveyardData.get(l).latestDeath(a.getUUID());
        h.assertTrue(a.getUUID().equals(first), "首次死亡沿用旧身份键");
        // 复生夹具：换一具同 UUID 的实体，走真实 die；不宣称游戏提供复生操作。
        Resident back = ModEntities.RESIDENT.get().create(l);
        back.setUUID(a.getUUID());
        back.getIdentity().setTownId(s.town());
        back.moveTo(h.absolutePos(new BlockPos(3, 1, 4)).getBottomCenter());
        back.setHealth(0F);
        back.die(l.damageSources().generic());
        UUID second = com.bmf.bmfstown.town.GraveyardData.get(l).latestDeath(a.getUUID());
        h.assertTrue(second != null && !second.equals(first), "再次确认的死亡具有独立事实键");
        back.die(l.damageSources().generic());
        h.assertTrue(FriendLosses.testOnlyPendingCount(l, b.getUUID())==2,
                "两次死亡分开，同次重入只记一次");
        h.assertTrue(FriendLosses.claim(l,b)==2 && b.getStatus().mood()==44,
                "亲密朋友影响更强，但同日获知两次只扣一次");
        String key = "loss:" + a.getUUID();
        h.assertTrue(b.getMemoryState().hasExperience(key)
                && b.getMemoryState().hasExperience(key+":"+second), "同日心情限额不吞掉事实");
        h.succeed();
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void rejoinClaimsPendingOnlyAtMatchingTown(GameTestHelper h) {
        Scene s = scene(h);
        var level = h.getLevel();
        var friend = s.friend();
        var town = com.bmf.bmfstown.town.TownSaveData.get(level).findTown(s.town());
        var player = h.makeMockPlayer(net.minecraft.world.level.GameType.SURVIVAL);
        FriendLosses.onDeath(level, s.town(), s.dead().getUUID(), "甲");
        friend.getIdentity().clearOwnership();
        friend.moveTo(h.absolutePos(new BlockPos(5, 1, 4)).getBottomCenter());
        h.assertTrue(level.addFreshEntity(friend), "无镇籍好友入图");
        String key = "loss:" + s.dead().getUUID();
        h.assertTrue(!friend.getMemoryState().hasExperience(key)
                && FriendLosses.testOnlyPendingCount(level, friend.getUUID()) == 1, "未入镇先保留积压");
        h.assertTrue(com.bmf.bmfstown.town.TownMembership.join(level, friend, town, player)
                && friend.getMemoryState().hasExperience(key)
                && FriendLosses.testOnlyPendingCount(level, friend.getUUID()) == 0,
                "正式重入原镇才补送，无需再次卸载加载");
        h.assertTrue(!com.bmf.bmfstown.town.TownMembership.join(level, friend, town, player)
                && FriendLosses.claim(level, friend) == 0, "重复入镇不重发");
        h.succeed();
    }

    /** 不运行 Status.tickDaily 直接跨日，验证昨日额度不阻挡今日补送；随后错峰清零也不能重扣。 */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void lossReactionDaySurvivesResetAndReload(GameTestHelper h) {
        Scene s = scene(h);
        var level = h.getLevel();
        long before = level.getDayTime();
        var friend = s.friend();
        UUID id = friend.getUUID();
        var status = friend.getStatus();
        status.setAxis(com.bmf.bmfstown.entity.profile.PersonalityAxis.HOPE, 50);
        status.setMood(50);
        try {
            long day = TownCalendar.absoluteDay(level);
            FriendLosses.onDeath(level, s.town(), s.dead().getUUID(), "甲");
            h.assertTrue(FriendLosses.claim(level, friend) == 1 && status.mood() == 47,
                    "首次获知扣一次");
            h.assertTrue(!FriendLosses.testOnlyCanReactAfterReload(level, id, day)
                    && FriendLosses.testOnlyCanReactAfterReload(level, id, day + 1),
                    "队列已空，反应日仍应落档且不影响次日");
            level.setDayTime(before + 24000L);
            FriendLosses.onDeath(level, s.town(), s.dead().getUUID(), "重复上报");
            h.assertTrue(FriendLosses.claim(level, friend) == 1 && status.mood() == 47,
                    "次日重复事实不扣、不抢占新名额");
            for (int i = 0; i < 2; i++) {
                Resident other = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(6 + i, 1, 6));
                other.getIdentity().setTownId(s.town());
                var bonds = Friendships.get(level);
                bonds.record(level, friend, other, 99, true);
                bonds.record(level, other, friend, 100, true);
                bonds.record(level, friend, other, 101, true);
                bonds.record(level, other, friend, 102, true);
                int prior = status.mood();
                FriendLosses.onDeath(level, s.town(), other.getUUID(), "乙" + i);
                h.assertTrue(FriendLosses.claim(level, friend) == 1
                        && friend.getMemoryState().hasExperience("loss:" + other.getUUID())
                        && status.mood() == prior - (i == 0 ? 3 : 0),
                        "新一天首条真消息生效，同日第二条即使日结后也只铭记");
                if (i == 0) status.tickDaily(friend, level);
            }
            h.assertTrue(!FriendLosses.testOnlyCanReactAfterReload(level, id, day + 1)
                    && !FriendLosses.testOnlyCanReactAfterReload(level, id, day),
                    "重载后不可重复消费当天情绪额度");
        } finally {
            level.setDayTime(before);
        }
        h.succeed();
    }

    private FriendLossTests() {
    }
}
