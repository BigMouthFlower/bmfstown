package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.chronicle.Chronicle;
import com.bmf.bmfstown.eerie.ExileEffect;
import com.bmf.bmfstown.eerie.HorrorLines;
import com.bmf.bmfstown.eerie.TownBulletinData;
import com.bmf.bmfstown.eerie.WanderEvents;
import com.bmf.bmfstown.eerie.VerificationEffects;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 应验效果「流放地」的 GameTest（决策 #129）。
 *
 * <h2>能测什么、不能测什么</h2>
 * 房间直接在真实服务端方块上验证。无槽时用 FakePlayer 统计传送及提示调用，
 * 不把它等同于真实客户端传送验收。
 * <ol>
 *   <li>外壳封闭：内空四周与上下都必须是命令方块（玩家出不去）；</li>
 *   <li>内空干净：内层全是空气（否则玩家会被卡在方块里）；</li>
 *   <li>拆得干净：只回收本次外壳，不损伤已有建筑或后来改动。</li>
 * </ol>
 * 这三条任意一条破了，玩家就会掉进虚空、卡住、或在世界上留下垃圾。
 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public class ExileEffectTests {

    /**
     * 房间形状：外壳封闭 + 内空三格全是空气。
     *
     * <p>反向验证过：把 {@code shell} 判定改成永远 false（不建外壳）→ 本用例
     * 报"侧面没封住，玩家走出去掉虚空"。
     */
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 100)
    public static void roomIsSealedAndHollow(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos base = helper.absolutePos(new BlockPos(1, 12, 1));
        int half = ExileEffect.shellHalfForTest();
        int innerTop = ExileEffect.innerHeightForTest();

        ExileEffect.buildRoomForTest(level, base);
        try {
            // 1. 内空：脚下一格到头顶一格全是空气
            for (int dy = 1; dy <= innerTop; dy++) {
                for (int dx = -half + 1; dx <= half - 1; dx++) {
                    for (int dz = -half + 1; dz <= half - 1; dz++) {
                        BlockState s = level.getBlockState(base.offset(dx, dy, dz));
                        if (!s.isAir()) {
                            helper.fail("内空不该有方块：" + base.offset(dx, dy, dz) + " = " + s);
                        }
                    }
                }
            }
            // 2. 四面外墙：每一层都必须封住（漏一格就是掉虚空）
            for (int dy = 1; dy <= innerTop; dy++) {
                for (int dx = -half; dx <= half; dx++) {
                    for (int dz = -half; dz <= half; dz++) {
                        boolean wall = Math.abs(dx) == half || Math.abs(dz) == half;
                        if (!wall) {
                            continue;
                        }
                        BlockState s = level.getBlockState(base.offset(dx, dy, dz));
                        if (!ExileEffect.isShellBlockForTest(s)) {
                            helper.fail("侧面没封住，玩家走出去掉虚空：" + base.offset(dx, dy, dz) + " = " + s);
                        }
                    }
                }
            }
            // 3. 地板与天花板
            for (int dx = -half; dx <= half; dx++) {
                for (int dz = -half; dz <= half; dz++) {
                    BlockState floor = level.getBlockState(base.offset(dx, 0, dz));
                    if (!ExileEffect.isShellBlockForTest(floor)) {
                        helper.fail("地板漏了，玩家会掉下去：" + base.offset(dx, 0, dz) + " = " + floor);
                    }
                    BlockState ceil = level.getBlockState(base.offset(dx, innerTop + 1, dz));
                    if (!ExileEffect.isShellBlockForTest(ceil)) {
                        helper.fail("天花板漏了：" + base.offset(dx, innerTop + 1, dz) + " = " + ceil);
                    }
                }
            }
        } finally {
            ExileEffect.clearRoomForTest(level, base);
        }
        helper.succeed();
    }

    /**
     * 拆得干净：{@code clearRoom} 之后整块区域全是空气，不留漂浮方块。
     *
     * <p>这条守的是"应验结束后世界回到原样"——留一块漂浮在 y=250 的命令
     * 方块房，玩家飞上去就会看见，属于明显的世界观污染。
     */
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 100)
    public static void roomClearsCompletely(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos base = helper.absolutePos(new BlockPos(1, 12, 1));
        int half = ExileEffect.shellHalfForTest();
        int innerTop = ExileEffect.innerHeightForTest();

        ExileEffect.buildRoomForTest(level, base);
        ExileEffect.clearRoomForTest(level, base);

        for (int dy = 0; dy <= innerTop + 1; dy++) {
            for (int dx = -half; dx <= half; dx++) {
                for (int dz = -half; dz <= half; dz++) {
                    BlockState s = level.getBlockState(base.offset(dx, dy, dz));
                    if (!s.isAir() && !s.is(Blocks.AIR)) {
                        helper.fail("拆完还留了方块：" + base.offset(dx, dy, dz) + " = " + s);
                    }
                }
            }
        }
        helper.succeed();
    }

    private static void putBooks(ServerLevel level, BlockPos pos) {
        level.setBlock(pos, Blocks.BARREL.defaultBlockState(), 2);
        ((BarrelBlockEntity) level.getBlockEntity(pos)).setItem(0, new ItemStack(Items.BOOK, 3));
    }

    private static boolean hasBooks(ServerLevel level, BlockPos pos) {
        return level.getBlockEntity(pos) instanceof BarrelBlockEntity barrel
                && barrel.getItem(0).is(Items.BOOK) && barrel.getItem(0).getCount() == 3;
    }

    @GameTest(template = "smoketests.empty3x3x3")
    public static void occupiedExileRoomNeverWritesASingleBlock(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos base = helper.absolutePos(new BlockPos(1, 12, 1));
        BlockPos wall = base.offset(2, 2, 0);
        BlockPos inside = base.above();
        helper.assertTrue(level.isEmptyBlock(wall) && level.isEmptyBlock(inside), "隔离场地应为空");
        putBooks(level, wall);
        try {
            ExileEffect.buildRoomForTest(level, base);
            helper.assertTrue(hasBooks(level, wall) && level.isEmptyBlock(base), "外壳位置有容器时整间跳过");
            level.setBlock(wall, Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(inside, Blocks.EMERALD_BLOCK.defaultBlockState(), 2);
            ExileEffect.buildRoomForTest(level, base);
            helper.assertTrue(level.getBlockState(inside).is(Blocks.EMERALD_BLOCK)
                    && level.isEmptyBlock(base), "仅内层有建筑也不得写外壳");
        } finally {
            ExileEffect.clearRoomForTest(level, base);
            level.setBlock(wall, Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(inside, Blocks.AIR.defaultBlockState(), 2);
        }
        helper.succeed();
    }

    @GameTest(template = "smoketests.empty3x3x3")
    public static void removeOnlyThisSessionsUnmodifiedShell(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos base = helper.absolutePos(new BlockPos(1, 12, 1));
        BlockPos wall = base.offset(2, 2, 0);
        BlockPos twin = base.offset(-2, 2, 0);
        BlockPos inside = base.above();
        ExileEffect.buildRoomForTest(level, base);
        BlockState old = level.getBlockState(twin);
        helper.assertTrue(ExileEffect.isShellBlockForTest(old), "空槽应当建成");
        try {
            putBooks(level, wall);
            level.setBlock(inside, Blocks.EMERALD_BLOCK.defaultBlockState(), 2);
            level.setBlock(twin, Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(twin, old, 2);
            ExileEffect.clearRoomForTest(level, base);
            helper.assertTrue(level.isEmptyBlock(base), "自己的地板应回收");
            helper.assertTrue(hasBooks(level, wall), "不能清掉后来放的容器");
            helper.assertTrue(level.getBlockState(inside).is(Blocks.EMERALD_BLOCK), "内层不清空");
            helper.assertTrue(level.getBlockState(twin).equals(old), "外观相同的替换方块也不属于旧房间");
        } finally {
            ExileEffect.clearRoomForTest(level, base);
            level.setBlock(wall, Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(inside, Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(twin, Blocks.AIR.defaultBlockState(), 2);
        }
        helper.succeed();
    }

    /** 隔离服八个候选地均不可用：只消费派发，不发送成功提示，不传送。 */
    @GameTest(template = "smoketests.empty3x3x3", batch = "horror_enabled_story", timeoutTicks = 200)
    public static void fullExileSlotsStillRecordTheDispatchedLegend(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        helper.assertTrue(level.players().stream().allMatch(p -> p.isFakePlayer()), "仅在隔离服测试流放");
        BlockPos at = helper.absolutePos(new BlockPos(1, 1, 1));
        Town town = new Town(UUID.randomUUID(), "隔离镇", "owner",
                level.dimension().location().toString(), at, at);
        TownSaveData.get(level).add(town);
        var finder = helper.spawn(ModEntities.RESIDENT.get(), new BlockPos(1, 1, 1));
        finder.setNoAi(true);
        finder.getIdentity().setTownId(town.id());
        var target = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "exile_probe")) {
            int calls;
            int entries;

            @Override
            public void teleportTo(ServerLevel world, double x, double y, double z, float yaw, float pitch) {
                this.calls++;
            }

            @Override
            public void displayClientMessage(Component text, boolean actionBar) {
                if (text.toString().contains("msg.bmfstown.exile.enter")) {
                    this.entries++;
                }
            }
        };
        target.setPos(finder.position());
        level.addNewPlayer(target);
        String id = "blocked_exile";
        var old = HorrorLines.swapForTest(List.of(new HorrorLines.HorrorLine(id, 1, ExileEffect.ID)));
        List<BlockPos> placed = new ArrayList<>();
        try {
            helper.assertTrue(level.players().contains(target), "必须确有候选玩家");
            for (int i = 0; i < 8; i++) {
                BlockPos pos = new BlockPos(i * 32, 250, (i % 2) * 32);
                if (level.getBlockState(pos).is(Blocks.AIR) && level.getBlockEntity(pos) == null
                        && level.setBlock(pos, Blocks.EMERALD_BLOCK.defaultBlockState(), 2)) {
                    placed.add(pos);
                }
                helper.assertTrue(!level.isEmptyBlock(pos), "八个槽位须全部受阻");
            }
            helper.assertTrue(WanderEvents.debugStep(finder, level, id) != null, "应能完成故事");
            helper.assertTrue(WanderEvents.debugVerifyNow(finder, level, id).size() == 1, "到期应验一次");
            helper.assertTrue(WanderEvents.debugVerifyNow(finder, level, id).isEmpty(), "不得重放应验");
            long notices = TownBulletinData.get(level).latest(town.id(), 10).stream()
                    .filter(entry -> TownBulletinData.KIND_VERIFY.equals(entry.kind())).count();
            var entries = Chronicle.page(level, town.id(), "奇闻", null, Long.MAX_VALUE, 10);
            helper.assertTrue(notices == 1 && entries.size() == 2 && entries.getFirst().first() == null,
                    "失败的世界效果不回滚公告和匿名纪事");
            helper.assertTrue(target.calls == 0 && target.entries == 0 && ExileEffect.activeSessionsForTest() == 0,
                    "全满不传送、不报成功也不留会话");
            helper.assertTrue(placed.stream().allMatch(pos -> level.getBlockState(pos).is(Blocks.EMERALD_BLOCK)),
                    "已占槽位原样保留");
        } finally {
            for (BlockPos pos : placed) {
                if (level.getBlockState(pos).is(Blocks.EMERALD_BLOCK)) {
                    level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
                }
            }
            HorrorLines.restoreAfterTest(old);
            level.removePlayerImmediately(target, Entity.RemovalReason.DISCARDED);
            TownSaveData.get(level).remove(town.id().toString(), null);
        }
        helper.succeed();
    }

    /**
     * 使用原版内存连接进入服务器真实在线名单。短暂离线/上线是总线上的合成通知；
     * 到期必须由 NeoForge 自行投递 ServerTickEvent，测试不调用也不手发 tick。
     */
    @net.minecraft.gametest.framework.BeforeBatch(batch = "exile_session")
    public static void enableExile(ServerLevel level) {
        com.bmf.bmfstown.eerie.HorrorContent.set(level.getServer(), true);
    }

    @net.minecraft.gametest.framework.AfterBatch(batch = "exile_session")
    public static void disableExile(ServerLevel level) {
        com.bmf.bmfstown.eerie.HorrorContent.set(level.getServer(), false);
    }

    @GameTest(template = "smoketests.empty3x3x3", batch = "exile_session", timeoutTicks = 1260)
    public static void exileReturnsOnRegisteredServerTicks(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        helper.assertTrue(level.players().isEmpty(), "只在独立批次的隔离服模拟登录");
        // 原版 mock 未协商 NeoForge payload；登录时 AlchemySync 等真实监听器也必须照常工作。
        var cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), "BmfExileTest"), false);
        var player = new ServerPlayer(level.getServer(), level, cookie.gameProfile(), cookie.clientInformation());
        var connection = new Connection(PacketFlow.SERVERBOUND);
        var channel = new EmbeddedChannel(connection);
        NetworkRegistry.configureMockConnection(connection);
        var players = level.getServer().getPlayerList();
        players.placeNewPlayer(connection, player, cookie);
        helper.assertTrue(players.getPlayer(player.getUUID()) == player, "需进入真实在线名单");
        var start = helper.absolutePos(new BlockPos(1, 1, 1)).getBottomCenter();
        player.setNoGravity(true);
        player.setInvulnerable(true);
        player.teleportTo(level, start.x, start.y, start.z, 0, 0);
        UUID town = UUID.randomUUID();
        VerificationEffects.run(ExileEffect.ID, level, town, null);
        BlockPos inside = player.blockPosition();
        helper.assertTrue(inside.getY() == 251 && ExileEffect.activeSessionsForTest() == 1,
                "进入原有高空槽位");
        helper.runAfterDelay(10, () -> {
            VerificationEffects.run(ExileEffect.ID, level, town, null);
            helper.assertTrue(player.blockPosition().equals(inside) && ExileEffect.activeSessionsForTest() == 1,
                    "第二次派发不能套娃开房");
            NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(player));
            helper.assertTrue(player.position().distanceToSqr(start) < 1.0E-6
                    && ExileEffect.activeSessionsForTest() == 1, "退出先送回，但保留原截止时间");
            NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedInEvent(player));
            helper.assertTrue(player.blockPosition().equals(inside), "短断线应恢复同一房间");
        });
        helper.runAfterDelay(ExileEffect.STAY_TICKS - 1, () ->
                helper.assertTrue(ExileEffect.activeSessionsForTest() == 1, "未到期不能提早释放"));
        helper.runAfterDelay(ExileEffect.STAY_TICKS + 2, () -> {
            try {
                helper.assertTrue(ExileEffect.activeSessionsForTest() == 0
                        && player.position().distanceToSqr(start) < 1.0E-6
                        && level.isEmptyBlock(inside.below()), "到期必须由服务端事件送回并拆房");
                NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedInEvent(player));
                helper.assertTrue(player.position().distanceToSqr(start) < 1.0E-6, "过期后登录不得再次流放");
                // 再次合法触发。断线期间房间被占，重登时不能把人塞进方块里。
                VerificationEffects.run(ExileEffect.ID, level, town, null);
                BlockPos second = player.blockPosition();
                helper.assertTrue(second.getY() == 251, "已释放的槽位必须能再次预订");
                NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(player));
                level.setBlock(second, Blocks.EMERALD_BLOCK.defaultBlockState(), 2);
                try {
                    NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedInEvent(player));
                    helper.assertTrue(player.position().distanceToSqr(start) < 1.0E-6
                            && ExileEffect.activeSessionsForTest() == 0
                            && level.getBlockState(second).is(Blocks.EMERALD_BLOCK), "坏房不恢复，不抹玩家改动");
                } finally {
                    level.setBlock(second, Blocks.AIR.defaultBlockState(), 2);
                }
                VerificationEffects.run(ExileEffect.ID, level, town, null);
                BlockPos third = player.blockPosition();
                helper.assertTrue(third.getY() == 251, "Enabled entry required for shutdown test");
                com.bmf.bmfstown.eerie.HorrorContent.set(level.getServer(), false);
                helper.assertTrue(player.position().distanceToSqr(start) < 1.0E-6
                        && ExileEffect.activeSessionsForTest() == 0 && level.isEmptyBlock(third.below()),
                        "Disable must return before freeing the temporary room");
                VerificationEffects.run(ExileEffect.ID, level, town, null);
                helper.assertTrue(player.position().distanceToSqr(start) < 1.0E-6
                        && ExileEffect.activeSessionsForTest() == 0, "Disabled verification must not re-enter");
            } finally {
                players.remove(player);
                channel.finishAndReleaseAll();
            }
            helper.succeed();
        });
    }

    /** 流放地已登记进效果注册表，且故事线声明的 id 能对上（防字符串写错）。 */
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 100)
    public static void exileIsRegistered(GameTestHelper helper) {
        if (!VerificationEffects.isRegistered(ExileEffect.ID)) {
            helper.fail("流放地没登记进 VerificationEffects（故事线写 exile 会只 warn 不生效）");
        }
        if (!"exile".equals(ExileEffect.ID)) {
            helper.fail("ExileEffect.ID 与故事线登记表里的字符串不一致：" + ExileEffect.ID);
        }
        helper.succeed();
    }

    /** 无玩家时执行不该抛异常（应验静默退化成"只有公告"）。 */
    @GameTest(template = "smoketests.empty3x3x3", batch = "horror_enabled_story", timeoutTicks = 100)
    public static void exileWithoutPlayerIsSilent(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ExileEffect.resetForTest();
        try {
            // 无头环境本来就没有玩家；这里只要不抛异常即为通过
            VerificationEffects.run(ExileEffect.ID, level,
                    java.util.UUID.randomUUID(), null);
            if (ExileEffect.activeSessionsForTest() != 0) {
                helper.fail("没有玩家时不该建立流放会话，实际 " + ExileEffect.activeSessionsForTest());
            }
        } finally {
            ExileEffect.resetForTest();
        }
        helper.succeed();
    }
}