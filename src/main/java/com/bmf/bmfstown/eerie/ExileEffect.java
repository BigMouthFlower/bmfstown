package com.bmf.bmfstown.eerie;

import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.BmfTown;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.CommandBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import javax.annotation.Nullable;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * 应验效果「流放地」（决策 #55 用户当年构想 → #129 落地）。
 *
 * <h2>场景（用户 2026-11-10 原话的转述）</h2>
 * 恐怖线解锁后应验时，把<b>玩家</b>（以及可选一名镇民）传送到一个
 * <b>虚空中的封闭房间</b>：四面全是命令方块样式的东西，各自乱闪、嗡鸣，
 * 待一小会儿（{@value #STAY_TICKS} tick）后被送回原处。房间挖不动也带不走。
 *
 * <h2>与故事线解耦（#129 声明式）</h2>
 * 本类只实现"一种效果"，通过 {@code effectId = "exile"} 被任意故事线引用。
 * 第二条恐怖故事想要同样的流放地，登记表写同一个 id 即可，**不新增代码**。
 *
 * <h2>不动背包（用户 2026-11-25 拍板）</h2>
 * 进房间不动背包、不做快照、不还原。因此本效果<b>绝不生成任何可拾取物品</b>
 * （房间方块全是不可破坏的命令方块，没有箱子）——"不动背包"的安全前提就是
 * "里面没有任何能改变背包的东西"，这条不能破。
 *
 * <h2>房间放在哪个世界</h2>
 * <b>永远主世界</b>，与镇所在维度无关。两个原因：
 * <ul>
 *   <li>下界建筑高度上限只有 128，{@code y=250} 在那里放不进去（setBlock
 *       静默失败 = 玩家被传送进空气、直接坠虚空）；</li>
 *   <li>"流放地"本来就该是"别处"，跨维度反而更有味道（从下界被抓走）。</li>
 * </ul>
 * 与之配套：计时也用<b>主世界</b>的 gameTime，否则跨维度时两个世界的计时
 * 不一致，会话会提前结束或永远不结束。
 *
 * <h2>会话管理</h2>
 * 活跃会话存内存 {@link #SESSIONS}，只有当前进程内的会话有到期送回保证。
 * 槽位是候选坐标，不是预留领地；必须整间为空，拆除时还要校验本次外壳的所有权。
 * 旧世界内无归属凭证的命令方块一律保留，不能仅凭位置推断归属。
 */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class ExileEffect implements VerificationEffects.Effect {

    /** 效果 id（故事线登记表里写这个字符串）。 */
    public static final String ID = "exile";

    /** 在房间里待多久（tick）：1200 = 1 分钟（用户口径"待 1~2 分钟"）。 */
    public static final int STAY_TICKS = 1200;

    /** 房间内部尺寸（3x3x3 可站空间，够一个人转圈）。 */
    private static final int INNER = 3;

    /** 房间内净高（3 格，玩家 1.8 高）。 */
    private static final int INNER_HEIGHT = 3;

    /** 房间槽位间距（格）：相邻房间隔 32 格，互不影响。 */
    private static final int SLOT_SPACING = 32;

    /** 主世界候选高度；可能存在地形、建筑或其他模组的设施。 */
    private static final int BASE_Y = 250;

    /** 槽位数（同时最多几场流放；够用且不会把世界撑爆）。 */
    private static final int SLOTS = 8;

    /** 房间方块：命令方块样式（用户彩蛋口径：暗橙/发紫/泛绿）。 */
    private static final BlockState[] SHELL_BLOCKS = {
            Blocks.COMMAND_BLOCK.defaultBlockState(),
            Blocks.CHAIN_COMMAND_BLOCK.defaultBlockState(),
            Blocks.REPEATING_COMMAND_BLOCK.defaultBlockState(),
    };

    /** 会话只保存原维度键，不把上一个集成服的 ServerLevel 留给下一个世界。 */
    private static final class Session {
        final UUID player;
        final ResourceKey<Level> origin;
        final Vec3 position;
        final float yaw;
        final float pitch;
        final int slot;
        final UUID room = UUID.randomUUID(); // 不消耗游戏随机序列
        final long due;
        boolean offlineAtHome;

        Session(ServerPlayer player, int slot, long due) {
            this.player = player.getUUID();
            this.origin = player.level().dimension();
            this.position = player.position();
            this.yaw = player.getYRot();
            this.pitch = player.getXRot();
            this.slot = slot;
            this.due = due;
        }
    }

    /** 只写在本次新建的临时外壳上；换成同一种方块也不能被旧会话清走。 */
    private static final String ROOM_OWNER = BmfTown.MOD_ID + ":exile_room";

    /** 仅服务端主线程。每服独立，用同一个槽表表示预约和活动会话。 */
    private static final Map<MinecraftServer, Session[]> SESSIONS = new WeakHashMap<>();

    @Nullable
    private static Session active(Session[] slots, UUID id) {
        if (slots != null) {
            for (Session session : slots) {
                if (session != null && session.player.equals(id)) {
                    return session;
                }
            }
        }
        return null;
    }

    // ==========================================================
    //  效果入口
    // ==========================================================

    /**
     * 执行流放：找到该镇的在线玩家，造房间、送进去、记到期时间。
     *
     * <p>找不到玩家（单人离线/没人在镇上）→ 静默返回：应验失败不是错误，
     * 公告已经发了，故事仍然成立。
     */
    @Override
    @Occurrence(value = "horror.exile.enter", topic = "horror")
    public void apply(ServerLevel level, UUID townId, @Nullable com.bmf.bmfstown.entity.Resident resident) {
        if (!HorrorContent.enabled(level)) return;
        ServerPlayer target = pickPlayer(level, townId, resident);
        if (target == null) {
            return; // 没人在场：只有公告
        }
        MinecraftServer server = level.getServer();
        ServerLevel exileLevel = server.overworld();
        if (exileLevel == null) {
            return;
        }
        Session[] slots = SESSIONS.computeIfAbsent(server, key -> new Session[SLOTS]);
        if (active(slots, target.getUUID()) != null) {
            return; // 派发已成立；不能拿上一间临时房的坐标当作新回程点，也不能续时。
        }
        Session session = openRoom(exileLevel, slots, target);
        if (session == null) {
            BmfTown.LOGGER.warn("[BmfTown][恐怖线] 流放地无安全槽位，本次跳过（玩家：{}）", target.getName().getString());
            return;
        }
        boolean sent = false;
        try {
            sent = enter(exileLevel, session, target);
            if (sent) {
                target.displayClientMessage(Component.translatable("msg.bmfstown.exile.enter"), true);
                exileLevel.playSound(null, target.blockPosition(), SoundEvents.END_PORTAL_SPAWN,
                        SoundSource.PLAYERS, 0.6F, 0.7F);
            }
        } finally {
            if (!sent) {
                closeRoom(exileLevel, slots, session);
            }
        }
    }

    private static boolean enter(ServerLevel level, Session session, ServerPlayer target) {
        BlockPos inside = slotBase(level, session.slot).above();
        target.teleportTo(level, inside.getX() + 0.5D, inside.getY(), inside.getZ() + 0.5D,
                target.getYRot(), target.getXRot());
        return target.level() == level && inside.equals(target.blockPosition());
    }

    /**
     * 选被放逐的玩家：优先镇上的人（按距离触发者最近），没有就用触发者附近
     * 的任意玩家。单人游戏里就是"你"。
     */
    @Nullable
    private static ServerPlayer pickPlayer(ServerLevel level, UUID townId,
                                          @Nullable com.bmf.bmfstown.entity.Resident resident) {
        var players = level.players();
        if (players.isEmpty()) {
            return null;
        }
        if (resident != null) {
            // 直接看谁在触发者附近（比"镇上归属"更贴近"当时在场的人"）
            ServerPlayer near = null;
            double best = Double.MAX_VALUE;
            for (ServerPlayer p : players) {
                double d = p.distanceToSqr(resident);
                if (d < best) {
                    best = d;
                    near = p;
                }
            }
            if (near != null) {
                return near;
            }
        }
        return players.get(level.getRandom().nextInt(players.size()));
    }

    // ==========================================================
    //  房间搭建
    // ==========================================================

    /** 槽位 → 房间基座坐标（主世界高处虚空，互不重叠）。 */
    private static BlockPos slotBase(ServerLevel level, int slot) {
        // 沿 x 轴排开；y 固定高处；z 用槽位奇偶错开，避免视觉上排成一条线
        int x = slot * SLOT_SPACING;
        int z = (slot % 2 == 0) ? 0 : SLOT_SPACING;
        return new BlockPos(x, BASE_Y, z);
    }

    /** 依次尝试原有槽位；预约与建成是两件事，失败不占槽。 */
    @Nullable
    private static Session openRoom(ServerLevel level, Session[] slots, ServerPlayer target) {
        for (int slot = 0; slot < slots.length; slot++) {
            if (slots[slot] != null) {
                continue;
            }
            Session session = new Session(target, slot, level.getGameTime() + STAY_TICKS);
            slots[slot] = session; // 写方块的同步回调也不能重复认领。
            boolean built = false;
            try {
                built = buildRoom(level, slotBase(level, slot), session.room);
                if (built) {
                    return session;
                }
            } finally {
                if (!built) {
                    slots[slot] = null;
                }
            }
        }
        return null;
    }

    private static boolean empty(ServerLevel level, BlockPos pos) {
        return !level.isOutsideBuildHeight(pos) && level.getWorldBorder().isWithinBounds(pos)
                && level.getBlockState(pos).is(Blocks.AIR) && level.getBlockEntity(pos) == null;
    }

    private static boolean shell(BlockPos base, BlockPos pos) {
        int half = INNER / 2 + 1;
        int dy = pos.getY() - base.getY();
        return Math.abs(pos.getX() - base.getX()) == half || Math.abs(pos.getZ() - base.getZ()) == half
                || dy == 0 || dy == INNER_HEIGHT + 1;
    }

    private static Iterable<BlockPos> volume(BlockPos base) {
        int half = INNER / 2 + 1;
        return BlockPos.betweenClosed(base.offset(-half, 0, -half), base.offset(half, INNER_HEIGHT + 1, half));
    }

    private static BlockState appearance(BlockPos pos) {
        return SHELL_BLOCKS[Math.floorMod(pos.hashCode(), SHELL_BLOCKS.length)];
    }

    private static boolean owns(ServerLevel level, BlockPos pos, UUID roomId) {
        if (!level.getBlockState(pos).equals(appearance(pos))
                || !(level.getBlockEntity(pos) instanceof CommandBlockEntity block)
                || !block.getCommandBlock().getCommand().isEmpty()) {
            return false;
        }
        var data = block.getPersistentData();
        return data.hasUUID(ROOM_OWNER) && roomId.equals(data.getUUID(ROOM_OWNER));
    }

    /** 完整预检 → 只写外壳 → 再验封闭与内空。部分失败时只回收有本次凭证的方块。 */
    private static boolean buildRoom(ServerLevel level, BlockPos base, UUID roomId) {
        for (BlockPos pos : volume(base)) {
            if (!empty(level, pos)) {
                return false;
            }
        }
        boolean complete = false;
        try {
            for (BlockPos cursor : volume(base)) {
                if (!shell(base, cursor)) {
                    continue;
                }
                // betweenClosed 会复用坐标；世界回调不能收到下一次迭代就会变动的地址。
                BlockPos pos = cursor.immutable();
                if (!empty(level, pos) || !level.setBlock(pos, appearance(pos), 2)
                        || !(level.getBlockEntity(pos) instanceof CommandBlockEntity block)) {
                    return false;
                }
                block.getPersistentData().putUUID(ROOM_OWNER, roomId);
                block.setChanged();
            }
            complete = intact(level, base, roomId);
            return complete;
        } finally {
            if (!complete) {
                clearRoom(level, base, roomId);
            }
        }
    }

    private static boolean intact(ServerLevel level, BlockPos base, UUID roomId) {
        for (BlockPos pos : volume(base)) {
            if (!(shell(base, pos) ? owns(level, pos, roomId) : empty(level, pos))) {
                return false;
            }
        }
        return true;
    }

    /** 主世界时钟到期；先确认人已离开房间，再拆除其脚下的方块。 */
    @SubscribeEvent
    @Occurrence(value = "horror.exile.return", topic = "horror", resumes = "horror.exile.enter")
    public static void onServerTick(ServerTickEvent.Post event) {
        finishSessions(event.getServer(), !HorrorContent.enabled(event.getServer()));
    }

    /** 玩家数据保存前临时返回。短暂断线不抹掉本服会话或刷新到期时间。 */
    @SubscribeEvent
    @Occurrence(value = "horror.exile.logout", topic = "horror", resumes = "horror.exile.enter")
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            MinecraftServer server = player.serverLevel().getServer();
            Session session = active(SESSIONS.get(server), player.getUUID());
            if (session != null) {
                session.offlineAtHome = returnHome(server, session, player);
            }
        }
    }

    /** 同服重登只恢复仍然安全的原房间，绝不重新抽人、重新计时或重发公告。 */
    @SubscribeEvent
    @Occurrence(value = "horror.exile.resume", topic = "horror", resumes = "horror.exile.logout")
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        MinecraftServer server = player.serverLevel().getServer();
        Session[] slots = SESSIONS.get(server);
        Session session = active(slots, player.getUUID());
        if (session == null) {
            return;
        }
        ServerLevel level = server.overworld();
        if (HorrorContent.enabled(server) && level.getGameTime() < session.due && intact(level, slotBase(level, session.slot), session.room)
                && enter(level, session, player)) {
            session.offlineAtHome = false;
        } else if (returnHome(server, session, player)) {
            closeRoom(level, slots, session);
        }
    }

    /** 正常关服在保存前结束本服会话；非正常退出没有额外的永久恢复记录。 */
    @SubscribeEvent
    @Occurrence(value = "horror.exile.shutdown", topic = "horror", resumes = "horror.exile.enter")
    public static void onServerStopping(ServerStoppingEvent event) {
        finishSessions(event.getServer(), true);
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        SESSIONS.remove(event.getServer());
    }

    static void stopForHorrorDisabled(MinecraftServer server) {
        finishSessions(server, true);
        ExilePreview.stopForHorrorDisabled(server);
    }

    private static void finishSessions(MinecraftServer server, boolean stopping) {
        Session[] slots = SESSIONS.get(server);
        if (slots == null || server.overworld() == null) {
            return;
        }
        ServerLevel level = server.overworld();
        for (Session session : slots) {
            if (session == null || !stopping && level.getGameTime() < session.due) {
                continue;
            }
            ServerPlayer player = server.getPlayerList().getPlayer(session.player);
            if (player != null) {
                if (!returnHome(server, session, player)) {
                    continue; // 其他模组拦截跨维度返回时，不能把玩家脚下的房间拆掉。
                }
                if (!stopping) {
                    player.displayClientMessage(Component.translatable("msg.bmfstown.exile.leave"), true);
                }
            } else if (!session.offlineAtHome) {
                continue; // 无法证明退出时已回到原位，不冒险清空其登录位置。
            }
            closeRoom(level, slots, session);
        }
    }

    private static boolean returnHome(MinecraftServer server, Session session, ServerPlayer player) {
        ServerLevel back = server.getLevel(session.origin);
        if (back == null) {
            return false;
        }
        Vec3 pos = session.position;
        player.teleportTo(back, pos.x, pos.y, pos.z, session.yaw, session.pitch);
        return player.level() == back && player.position().distanceToSqr(pos) < 1.0E-6;
    }

    private static void closeRoom(ServerLevel level, Session[] slots, Session session) {
        try {
            clearRoom(level, slotBase(level, session.slot), session.room);
        } finally {
            if (slots[session.slot] == session) {
                slots[session.slot] = null;
            }
        }
    }

    /** 绝不清空内层，也不拿模板外观当作所有权；已被替换或编辑的外壳原样留存。 */
    private static void clearRoom(ServerLevel level, BlockPos base, UUID roomId) {
        for (BlockPos pos : volume(base)) {
            if (shell(base, pos) && owns(level, pos, roomId)) {
                level.setBlock(pos.immutable(), Blocks.AIR.defaultBlockState(), 2);
            }
        }
    }

    /** @hidden 测试：清空会话与槽位（GameTest 之间隔离）。 */
    public static synchronized void resetForTest() {
        SESSIONS.clear();
    }

    /** @hidden 测试：当前活跃会话数。 */
    public static synchronized int activeSessionsForTest() {
        int count = 0;
        for (Session[] slots : SESSIONS.values()) {
            for (Session session : slots) {
                if (session != null) {
                    count++;
                }
            }
        }
        return count;
    }

    // ==========================================================
    //  测试接缝（GameTest 验证房间形状，无头环境没有玩家，测不了传送）
    // ==========================================================

    /**
     * @hidden 测试：在指定位置造一间房（与生产用同一套 {@link #buildRoom}）
     */
    public static void buildRoomForTest(ServerLevel level, BlockPos base) {
        buildRoom(level, base, new UUID(0L, base.asLong()));
    }

    /** @hidden 测试：拆掉指定位置的房间（与生产用同一套 {@link #clearRoom}） */
    public static void clearRoomForTest(ServerLevel level, BlockPos base) {
        clearRoom(level, base, new UUID(0L, base.asLong()));
    }

    /** @hidden 测试：房间外壳半宽（内空半径 + 1） */
    public static int shellHalfForTest() {
        return INNER / 2 + 1;
    }

    /** @hidden 测试：房间内净高 */
    public static int innerHeightForTest() {
        return INNER_HEIGHT;
    }

    /** @hidden 测试：某坐标是否属于命令方块外壳（彩蛋三色之一） */
    public static boolean isShellBlockForTest(BlockState state) {
        for (BlockState s : SHELL_BLOCKS) {
            if (s.equals(state)) {
                return true;
            }
        }
        return false;
    }
}