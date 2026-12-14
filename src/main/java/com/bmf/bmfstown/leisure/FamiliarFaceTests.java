package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.chronicle.Friendships.Pair;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.UUID;

/** 业务同包：直接检验暂态片段、无序日额及真实服务端动作的成功边界。 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class FamiliarFaceTests {
    private static final String SMALL = "smoketests.empty3x3x3";

    @GameTest(template = SMALL)
    public static void onlyConsecutiveHeartbeatsCount(GameTestHelper h) {
        var streak = new SeatPresence.Streak();
        UUID home = UUID.randomUUID(), a = UUID.randomUUID(), b = UUID.randomUUID();
        for (long t = 1; t <= 99; t++) {
            h.assertTrue(!streak.count(t, 1, home, a, b), "未满 100 刻");
            h.assertTrue(!streak.count(t, 1, home, a, b), "同刻重入不能多算");
        }
        h.assertTrue(!streak.count(101, 1, home, a, b), "漏刻不补");
        for (long t = 102; t < 200; t++) streak.count(t, 1, home, a, b);
        b = UUID.randomUUID();
        h.assertTrue(!streak.count(200, 1, home, a, b), "换座失效");
        for (long t = 201; t < 299; t++) streak.count(t, 1, home, a, b);
        h.assertTrue(!streak.count(299, 2, home, a, b), "跨日重新计");
        for (long t = 300; t < 398; t++) streak.count(t, 2, home, a, b);
        h.assertTrue(streak.count(398, 2, home, a, b), "同日第 100 刻通过");
        h.assertTrue(!streak.count(399, 2, home, a, b), "持续共处不重复完成");
        h.succeed();
    }

    @GameTest(template = SMALL)
    public static void migrationReloadExpiryAndCapacity(GameTestHelper h) {
        var provider = h.getLevel().registryAccess();
        var faces = FamiliarFaces.load(new CompoundTag(), provider);
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), source = UUID.randomUUID(), next = UUID.randomUUID();
        Pair pair = Pair.of(a, b);
        h.assertTrue(faces.remember(pair, source, 2), "旧档空表可记");
        h.assertTrue(!faces.mayGreet(pair, source, 2), "当天不能招呼");
        h.assertTrue(!faces.remember(Pair.of(b, a), next, 2), "同日迁镇和反向不能重结");
        faces = FamiliarFaces.load(faces.save(new CompoundTag(), provider), provider);
        faces.advance(3);
        h.assertTrue(!faces.mayGreet(pair, next, 3) && faces.mayGreet(pair, source, 3), "重载后按来源镇辨认");
        faces.greeted(pair, source, 3);
        faces = FamiliarFaces.load(faces.save(new CompoundTag(), provider), provider);
        h.assertTrue(!faces.mayGreet(Pair.of(b, a), source, 3), "重载不能重复点头");
        h.assertTrue(faces.remember(pair, next, 3) && !faces.mayGreet(pair, next, 3), "新镇重新共处");
        faces.advance(4);
        h.assertTrue(faces.mayGreet(pair, next, 4) && !faces.mayGreet(pair, source, 4), "后日在新镇可辨认");
        for (int i = 1; i < 48; i++) h.assertTrue(faces.remember(Pair.of(a, UUID.randomUUID()), next, 4), "容量内");
        h.assertTrue(!faces.remember(Pair.of(a, UUID.randomUUID()), next, 4), "满额不挤掉有效记录");
        faces.advance(19);
        faces = FamiliarFaces.load(faces.save(new CompoundTag(), provider), provider);
        h.assertTrue(!faces.knowsSomeone(a) && !faces.remember(pair, source, 2), "清空、重载、回拨不重结");
        h.assertTrue(faces.remember(pair, next, 19), "新纪日可重新辨认");
        h.succeed();
    }

    @GameTest(template = SMALL)
    public static void bothSidesReserved(GameTestHelper h) {
        var busy = new RoadGreeting.Occupancy();
        Resident a = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(0, 1, 1));
        Resident b = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(1, 1, 1));
        Resident c = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(2, 1, 1));
        h.assertTrue(!busy.claim(a, b, 0) && busy.claim(a, b, 1), "只承认有效令牌");
        h.assertTrue(!busy.claim(a, c, 2) && !busy.claim(c, b, 3) && !busy.claim(b, a, 4), "双端互斥");
        busy.release(c);
        h.assertTrue(busy.busy(a) && busy.busy(b) && !busy.busy(c), "无关者不能解锁");
        busy.release(b);
        h.assertTrue(!busy.busy(a) && !busy.busy(b), "接收者中断释放双方");
        h.succeed();
    }

    /** 真实座位+游戏刻。固定活动及漫步目的地，非自然机会统计；不发起对话、不直接造熟识。 */
    @GameTest(template = "fireworkstests.room13x6x11", batch = "familiarFire", timeoutTicks = 240)
    public static void relightThenQuietRecognition(GameTestHelper h) {
        var level = h.getLevel();
        long oldTime = level.getDayTime();
        long observedDay = FamiliarFaces.get(level).save(new CompoundTag(), level.registryAccess()).getLong("Day");
        long morning = Math.max(observedDay, Math.floorDiv(oldTime, 24000L)) * 24000L + 5000L;
        level.setDayTime(morning);
        for (int x = 1; x <= 11; x++) for (int z = 1; z <= 8; z++) {
            h.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            for (int y = 1; y <= 3; y++) h.setBlock(new BlockPos(x, y, z), Blocks.AIR);
        }
        BlockPos fire = h.absolutePos(new BlockPos(6, 1, 5));
        level.setBlockAndUpdate(fire, Blocks.CAMPFIRE.defaultBlockState());
        Town town = new Town(UUID.randomUUID(), "Fire", "GameTest", level.dimension().location().toString(),
                h.absolutePos(new BlockPos(1, 0, 1)), h.absolutePos(new BlockPos(11, 3, 8)));
        TownSaveData.get(level).add(town);
        Resident a = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(4, 1, 5));
        Resident b = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(8, 1, 5));
        for (Resident resident : List.of(a, b)) {
            resident.setNoAi(true);
            resident.setOnGround(true);
            resident.getIdentity().setTownId(town.id());
            resident.getTraitState().setTraitForCommand(null);
        }
        var left = seat(h, a, fire, null);
        var right = seat(h, b, fire, left.seatSpot());
        // GameTestTicker 在整个维度 Post 之后，不能在它的回调里补上一刻的心跳。
        // 与真实活动一样，本刻刷新座位后再由默认优先级的 SeatPresence 收尾。
        int[] ticks = {0};
        boolean[] valid = {true};
        java.util.function.Consumer<LevelTickEvent.Post> step = event -> {
            if (event.getLevel() != level || ticks[0] >= 165) return;
            int tick = ++ticks[0];
            if (tick == 55) {
                var lit = level.getBlockState(fire);
                level.setBlockAndUpdate(fire, lit.setValue(CampfireBlock.LIT, false));
                level.setBlockAndUpdate(fire, lit);
            }
            valid[0] &= left.tick(a, level) && right.tick(b, level);
            if (tick == 121) valid[0] &= !FamiliarFaces.get(level).knowsSomeone(a.getUUID());
        };
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, LevelTickEvent.Post.class, step);
        h.runAfterDelay(167, () -> {
            NeoForge.EVENT_BUS.unregister(step);
            try {
                h.assertTrue(valid[0] && ticks[0] == 165, "持续安全落座且同刻重燃不续用前 54 刻");
                h.assertTrue(FamiliarFaces.get(level).knowsSomeone(a.getUUID()), "重新坐满 100 刻");
                left.abort(a, level);
                right.abort(b, level);
                stroll(h, a, 4, 9);
                stroll(h, b, 7, 2);
                var path = a.getNavigation().getPath();
                h.assertTrue(!RoadGreeting.tryNod(level, a, b), "认识当日不点头");
                level.setDayTime(morning + 24000L);
                b.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STICK));
                h.assertTrue(!RoadGreeting.tryNod(level, a, b), "持料优先");
                b.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                h.assertTrue(RoadGreeting.tryNod(level, a, b), "未成功问答的两人后日路遇");
                h.assertTrue(a.lifeGestureAim() != 0 && b.lifeGestureAim() == 0
                        && RoadGreeting.occupied(b) && a.getNavigation().getPath() == path, "只发起者点头，路径不变");
                h.assertTrue(!Friendships.get(level).hasMet(a.getUUID(), b.getUUID()), "熟悉不冒充相识");
                b.discard();
                h.assertTrue(a.lifeGestureAim() == 0 && !RoadGreeting.occupied(a), "接收者卸载立即取消");
            } finally {
                a.discard();
                if (!b.isRemoved()) b.discard();
                TownSaveData.get(level).remove(town.id().toString(), null);
                level.setDayTime(oldTime);
            }
            h.succeed();
        });
    }

    private static CampfireRestActivity seat(GameTestHelper h, Resident r, BlockPos fire, BlockPos exclude) {
        var visit = CampfireRestActivity.at(r, h.getLevel(), fire, exclude);
        h.assertTrue(visit != null, "找到可达空座");
        r.moveTo(visit.seatSpot().getBottomCenter());
        h.assertTrue(visit.takeSeat(r, h.getLevel(), 220, 220), "真实落座");
        return visit;
    }

    private static void stroll(GameTestHelper h, Resident r, int x, int targetX) {
        r.setNoAi(false);
        r.moveTo(h.absolutePos(new BlockPos(x, 1, 2)).getBottomCenter());
        r.setOnGround(true);
        try {
            var field = Resident.class.getDeclaredField("strollGoal");
            field.setAccessible(true);
            Object goal = field.get(r);
            var walking = goal.getClass().getDeclaredField("strolling");
            walking.setAccessible(true);
            walking.setBoolean(goal, true);
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError(ex);
        }
        var dest = h.absolutePos(new BlockPos(targetX, 1, 2)).getBottomCenter();
        h.assertTrue(r.getNavigation().moveTo(dest.x, dest.y, dest.z, Speeds.normal()) && r.isFreeStrolling(),
                "受控闲逛有真实路径");
    }
}
