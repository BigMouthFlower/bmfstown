package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.profile.EverydayTemperament.Sightseeing;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class BuildingPerceptionTests {
    private static final String ROOM = "buildingtests.void13x14x11";
    private static final long NOW = 4000;

    @GameTest(template = ROOM, skyAccess = true)
    public static void attentionNeedsTheExactRecentLiveEdit(GameTestHelper helper) {
        var level = helper.getLevel();
        Town town = town(helper);
        BuildingPerception data = new BuildingPerception();
        long now = level.getServer().overworld().getGameTime();
        var feature = new BlockPos(5, 1, 5);
        var other = new BlockPos(6, 1, 5);
        edit(helper, data, town, feature, Blocks.STONE, now, 1);
        edit(helper, data, town, other, Blocks.STONE, now, 2);
        var p = data.known(town).places.values().iterator().next();
        var target = helper.absolutePos(feature);
        var stand = helper.absolutePos(new BlockPos(5, 1, 2));
        var actual = new BuildingPerception.Observation(p.id, stand, target);
        helper.assertTrue(data.isRecentVisibleEdit(level, town.id(), actual), "selected live change should be eligible");
        helper.assertTrue(!data.isRecentVisibleEdit(level, UUID.randomUUID(), actual), "wrong town is not evidence");
        var wrong = new BuildingPerception.Observation(p.id, stand, helper.absolutePos(new BlockPos(5, 2, 5)));
        helper.assertTrue(!data.isRecentVisibleEdit(level, town.id(), wrong), "nearby change cannot substitute for feature");
        helper.setBlock(5, 1, 5, Blocks.AIR);
        helper.assertTrue(!data.isRecentVisibleEdit(level, town.id(), actual), "removed feature cancels the icon");
        helper.succeed();
    }


    @GameTest(template = ROOM, skyAccess = true)
    public static void checksDistinctChangesAndBothWindows(GameTestHelper helper) {
        Map<BlockPos, BuildingPerception.Edit> edits = new HashMap<>();
        for (int i = 0; i < 8; i++) {
            edits.put(new BlockPos(i, 0, 0), new BuildingPerception.Edit(
                    Blocks.AIR, Blocks.STONE, true, NOW - 280L * i, i));
        }
        helper.assertTrue(!BuildingPerception.qualifies(edits, NOW, 600, 6, 2, 2), "慢搭不应过短窗");
        helper.assertTrue(BuildingPerception.qualifies(edits, NOW, 2400, 8, 4, 4), "慢搭应过长窗");
        edits.replaceAll((p, edit) -> new BuildingPerception.Edit(Blocks.AIR, Blocks.STONE, true, NOW, 1));
        helper.assertTrue(!BuildingPerception.qualifies(edits, NOW, 600, 6, 2, 2), "单次多方块操作不能触发");
        edits.put(BlockPos.ZERO, new BuildingPerception.Edit(Blocks.AIR, Blocks.STONE, true, NOW, 2));
        helper.assertTrue(BuildingPerception.qualifies(edits, NOW, 600, 6, 2, 2), "连贯的多次净改动应触发");
        edits.remove(new BlockPos(3, 0, 0));
        edits.remove(new BlockPos(4, 0, 0));
        helper.assertTrue(!BuildingPerception.qualifies(edits, NOW, 600, 6, 2, 2), "不能拼接断开的改动");
        helper.succeed();
    }

    @GameTest(template = ROOM, skyAccess = true)
    public static void constructionCoolsAndKeepsIdentity(GameTestHelper helper) {
        Town town = town(helper);
        BuildingPerception data = new BuildingPerception();
        floor(helper);
        for (int x = 3; x < 9; x++) {
            edit(helper, data, town, new BlockPos(x, 1, 5), Blocks.STONE, NOW, x);
        }
        var known = data.known(town);
        helper.assertTrue(known.places.size() == 1, "同一段无顶施工应归在一处");
        var place = known.places.values().iterator().next();
        helper.assertTrue(place.heat(NOW) == 1, "达到门槛应升温");
        advance(helper, data, town, NOW, 30);
        helper.assertTrue(!place.visits.isEmpty(), "无顶也应能取得观察站位");
        var visit = place.visits.getFirst();
        helper.assertTrue(BuildingPerception.canSee(helper.getLevel(),
                Vec3.atBottomCenterOf(visit.stand()).add(0, 1.5, 0), visit.feature()), "站位应能看见施工面");

        long cooled = NOW + 2401;
        advance(helper, data, town, cooled, 12);
        helper.assertTrue(place.heat(cooled) == 0 && !place.visits.isEmpty(), "降温只退热度");
        var restored = BuildingPerception.load(data.save(new CompoundTag(), helper.getLevel().registryAccess()),
                helper.getLevel().registryAccess());
        helper.assertTrue(restored.known(town).places.containsKey(place.id), "重载后保留地点 ID");
        edit(helper, restored, town, new BlockPos(9, 1, 5), Blocks.STONE, cooled, 10);
        helper.assertTrue(restored.known(town).places.size() == 1, "续建应接回原地点");
        helper.succeed();
    }

    @GameTest(template = ROOM, skyAccess = true)
    public static void oldDoorAndSeatAreDiscoveredWithoutConstruction(GameTestHelper helper) {
        Town town = town(helper);
        BuildingPerception data = new BuildingPerception();
        floor(helper);
        var door = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.NORTH);
        helper.setBlock(5, 1, 5, door);
        helper.setBlock(5, 2, 5, door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
        helper.setBlock(5, 4, 4, Blocks.STONE);
        helper.setBlock(6, 1, 5, Blocks.OAK_STAIRS);
        data.refreshBounds(town);
        advance(helper, data, town, NOW, 240);
        var known = data.known(town);
        var place = known.places.values().stream().filter(p -> p.anchors.stream()
                .anyMatch(a -> a.kind() == BuildingPerception.Kind.DOOR)).findFirst().orElseThrow();
        helper.assertTrue(place.heat(NOW) == 0 && !place.visits.isEmpty(), "旧门厅直接进入普通候选");
        BlockPos seat = helper.absolutePos(new BlockPos(6, 1, 5));
        helper.assertTrue(place.seats.contains(seat), "有门旧地点应共用座位记录");
        edit(helper, data, town, new BlockPos(6, 1, 5), Blocks.AIR, NOW + 300, 1);
        advance(helper, data, town, NOW + 300, 20);
        helper.assertTrue(place.seats.isEmpty() && !place.visits.isEmpty(), "拆座应只移除座位，保留可观察门厅");
        helper.succeed();
    }

    @GameTest(template = ROOM, skyAccess = true)
    public static void serverCaptureHonorsCancellationAndUndo(GameTestHelper helper) {
        var level = helper.getLevel();
        Town town = town(helper);
        var registry = TownSaveData.get(level);
        registry.add(town);
        var player = new ServerPlayer(level.getServer(), level,
                new GameProfile(UUID.randomUUID(), "BuildingTest"), ClientInformation.createDefault());
        var data = BuildingPerception.get(level);
        try {
            BlockPos pos = helper.absolutePos(new BlockPos(5, 3, 5));
            BlockSnapshot original = BlockSnapshot.create(level.dimension(), level, pos);
            level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
            var canceled = new BlockEvent.EntityPlaceEvent(original, Blocks.STONE.defaultBlockState(), player);
            canceled.setCanceled(true);
            NeoForge.EVENT_BUS.post(canceled);
            data.tick(level.getServer());
            helper.assertTrue(data.known(town) == null || data.known(town).places.isEmpty(), "取消放置不可记录");
            level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
            original = BlockSnapshot.create(level.dimension(), level, pos);
            level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
            NeoForge.EVENT_BUS.post(new BlockEvent.EntityPlaceEvent(original, Blocks.STONE.defaultBlockState(), player));
            data.tick(level.getServer());
            helper.assertTrue(data.known(town).places.size() == 1, "正常服务端放置应留下一个临时候选");
            NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(level, pos, level.getBlockState(pos), player));
            level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
            data.tick(level.getServer());
            helper.assertTrue(data.known(town).places.values().stream().allMatch(place -> place.edits.isEmpty()),
                    "还原到原方块后净改动归零");
            helper.succeed();
        } finally {
            registry.remove(town.id().toString(), null);
            player.discard();
        }
    }

    @GameTest(template = ROOM, skyAccess = true)
    public static void demolitionWithdrawsTargetsBeforeRetiringPlace(GameTestHelper helper) {
        Town town = town(helper);
        BuildingPerception data = new BuildingPerception();
        floor(helper);
        for (int x = 3; x < 9; x++) {
            edit(helper, data, town, new BlockPos(x, 1, 5), Blocks.STONE, NOW, x);
        }
        advance(helper, data, town, NOW, 40);
        var known = data.known(town);
        var place = known.places.values().iterator().next();
        helper.assertTrue(!place.visits.isEmpty(), "拆除前应有观察候选");
        long breakTime = NOW + 50;
        for (int x = 3; x < 9; x++) {
            edit(helper, data, town, new BlockPos(x, 1, 5), Blocks.AIR, breakTime, 10 + x);
        }
        advance(helper, data, town, breakTime, 4);
        helper.assertTrue(known.places.containsKey(place.id) && place.visits.isEmpty(), "短暂拆除先撤站位并保留 ID");
        advance(helper, data, town, breakTime + 1200, 4);
        helper.assertTrue(!known.places.containsKey(place.id), "延时复核后移除已拆除地点");
        helper.succeed();
    }

    @GameTest(template = ROOM, skyAccess = true)
    public static void twoResidentsCanChooseSamePlace(GameTestHelper helper) {
        Town town = town(helper);
        BuildingPerception data = new BuildingPerception();
        floor(helper);
        for (int x = 3; x < 9; x++) {
            edit(helper, data, town, new BlockPos(x, 1, 5), Blocks.STONE, NOW, x);
        }
        advance(helper, data, town, NOW, 40);
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        var a = choose(helper, data, town, first, 1);
        var b = choose(helper, data, town, second, 2);
        helper.assertTrue(a != null && b != null && a.place().equals(b.place()), "另一名镇民仍可抽到同一处");
        helper.assertTrue(!a.stand().equals(b.stand()), "有多个站位时优先分开站");
        data.finish(town.id(), first, a);
        helper.assertTrue(data.known(town).places.get(a.place()).strolling.size() == 1, "结束时只撤自己的到访记录");
        helper.succeed();
    }

    @GameTest(template = ROOM, skyAccess = true)
    public static void residentBiasNeedsAnActualDestination(GameTestHelper helper) {
        Town town = town(helper);
        BuildingPerception data = new BuildingPerception();
        floor(helper);
        UUID id = UUID.randomUUID();
        var level = helper.getLevel();
        var here = helper.absolutePos(new BlockPos(5, 1, 1));
        var curious = new Sightseeing(80, 50, null);
        var settled = new Sightseeing(20, 50, null);
        var rng = RandomSource.create(41L);
        for (int i = 0; i < 64; i++) {
            helper.assertTrue(data.choose(level, town, here, id, null, rng, curious) == null,
                    "个性不能创造不存在的建筑");
        }
        for (int x = 3; x < 9; x++) edit(helper, data, town, new BlockPos(x, 1, 5), Blocks.STONE, NOW, x);
        advance(helper, data, town, NOW, 40);
        var place = data.known(town).places.values().iterator().next();
        place.lastActive = -1;
        int[] accepted = new int[3];
        var cases = new Sightseeing[] { curious, Sightseeing.NEUTRAL, settled };
        for (int j = 0; j < cases.length; j++) {
            var paired = RandomSource.create(12345L);
            for (int i = 0; i < 2048; i++) {
                var chosen = data.choose(level, town, here, id, null, paired, cases[j]);
                if (chosen == null) continue;
                accepted[j]++;
                data.finish(town.id(), id, chosen);
            }
        }
        helper.assertTrue(0 < accepted[0] && accepted[0] < accepted[1] && accepted[1] < accepted[2]
                && accepted[2] < 2048, "同一座冷却建筑、相同随机流：" + java.util.Arrays.toString(accepted));
        helper.succeed();
    }

    private static BuildingPerception.Observation choose(GameTestHelper helper, BuildingPerception data,
                                                         Town town, UUID resident, long seed) {
        var random = RandomSource.create(seed);
        for (int i = 0; i < 100; i++) {
            // A known candidate remains eligible from outside the former 24-block radius.
            var target = data.choose(helper.getLevel(), town, town.min().offset(-64, 0, 0), resident, null, random);
            if (target != null) {
                return target;
            }
        }
        return null;
    }

    private static Town town(GameTestHelper helper) {
        return new Town(UUID.randomUUID(), "test", "test", BuildingPerception.dimension(helper.getLevel()),
                helper.absolutePos(BlockPos.ZERO), helper.absolutePos(new BlockPos(12, 12, 10)));
    }

    private static void floor(GameTestHelper helper) {
        for (int x = 0; x < 13; x++) {
            for (int z = 0; z < 11; z++) {
                helper.setBlock(x, 0, z, Blocks.STONE);
            }
        }
    }

    private static void edit(GameTestHelper helper, BuildingPerception data, Town town, BlockPos relative,
                             net.minecraft.world.level.block.Block block, long time, long operation) {
        var level = helper.getLevel();
        BlockPos pos = helper.absolutePos(relative);
        var before = level.getBlockState(pos);
        helper.setBlock(relative, block);
        data.apply(level, town, pos, before, level.getBlockState(pos), time, operation);
    }

    private static void advance(GameTestHelper helper, BuildingPerception data, Town town, long now, int ticks) {
        for (int i = 0; i < ticks; i++) {
            data.tickTown(helper.getLevel(), town, data.known(town), now + i);
        }
    }
}
