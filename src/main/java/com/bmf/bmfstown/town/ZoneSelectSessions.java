package com.bmf.bmfstown.town;

import net.minecraft.core.BlockPos;

import javax.annotation.Nullable;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 空手选区会话（v0.9.1 不连续选区）：手册"增加选区"按钮开启，
 * 之后玩家**空手**右键两个角完成追加区块创建，Shift+右键取消。
 *
 * <h2>为什么是服务端会话而不是物品数据组件</h2>
 * 魔杖的选点存物品数据组件（跟随物品、自动同步做预览）；
 * 这里选点不在任何物品上，只能挂在服务端玩家会话表里。
 * 代价是没有客户端预览（v0.9.1 接受：聊天提示报点与尺寸）。
 *
 * <h2>生命周期</h2>
 * 开启：手册按钮（{@code TownManager.toggleAppendBlock}）；
 * 结束：确认创建 / Shift+右键取消 / 玩家登出 / 目标城镇被删（惰性清理）。
 * 会话常驻到显式结束——中途关游戏重进仍在（选点本身不保存，重进后从头选）。
 */
public final class ZoneSelectSessions {

    /**
     * 一条进行中的选区会话：目标城镇 + 已选的点 + 可选的重设目标。
     *
     * <h2>{@code editTarget} 是什么（v0.17.9 补）</h2>
     * {@code null} = 老用途：「增加选区」建一个新的追加区块；
     * 非 null = <b>把已有目标的范围整体换成新选的两个角</b>。
     * 两种用途共用同一套选点/预览/取消链路，只有「确认」那一步分叉。
     *
     * <p>值格式与手册 targetId 一致（{@code Z:uuid} 功能区 / {@code B:uuid} 区块），
     * 这样服务端确认时能直接复用那套前缀解析，不用再造一个类型。
     */
    public record Session(UUID townId, BlockPos first, BlockPos second, long createdAt,
                          @Nullable String editTarget) {

        /** 老构造：不指定重设目标（= 新建追加区块）。 */
        public Session(UUID townId, BlockPos first, BlockPos second, long createdAt) {
            this(townId, first, second, createdAt, null);
        }
    }

    private static final Map<UUID, Session> SESSIONS = new ConcurrentHashMap<>();

    /** 会话有效期（毫秒）：超时自动失效，防止忘取消导致右键一直被拦截。 */
    private static final long EXPIRE_MS = 60_000L;

    /** 会话是否存在且未过期（过期顺手清除）。 */
    private static boolean live(Session s) {
        if (s == null) {
            return false;
        }
        if (System.currentTimeMillis() - s.createdAt() > EXPIRE_MS) {
            SESSIONS.values().removeIf(x ->
                    System.currentTimeMillis() - x.createdAt() > EXPIRE_MS);
            return false;
        }
        return true;
    }

    private ZoneSelectSessions() {
    }

    /** 开启（或重置）玩家的选区会话。 */
    public static void start(UUID playerId, UUID townId) {
        start(playerId, townId, null);
    }

    /**
     * 开启会话，并指定「这次选定的范围要写到哪个已有目标上」。
     *
     * @param editTarget {@code null} = 建新的追加区块；
     *                   {@code "Z:uuid"} / {@code "B:uuid"} = 改写那个目标的范围
     */
    public static void start(UUID playerId, UUID townId, @Nullable String editTarget) {
        SESSIONS.put(playerId, new Session(townId, null, null,
                System.currentTimeMillis(), editTarget));
    }

    /** 本次会话要重设范围的目标；{@code null} = 老用途（新建追加区块）。 */
    @Nullable
    public static String editTarget(UUID playerId) {
        Session s = SESSIONS.get(playerId);
        return live(s) ? s.editTarget() : null;
    }

    /** 取消会话。返回 true = 之前确实有会话。 */
    public static boolean cancel(UUID playerId) {
        return SESSIONS.remove(playerId) != null;
    }

    /** 玩家是否有进行中的会话（60 秒未操作自动失效）。 */
    public static boolean active(UUID playerId) {
        return live(SESSIONS.get(playerId));
    }

    /** 会话的目标城镇；无会话（或已过期）返回 null。 */
    @Nullable
    public static UUID townId(UUID playerId) {
        Session s = SESSIONS.get(playerId);
        return live(s) ? s.townId() : null;
    }

    /**
     * 玩家正在「重设已有目标的范围」吗（{@code editTarget != null}）？
     *
     * <h2>这个判定单独存在的原因（2026-11-29 实测事故）</h2>
     * 「改范围」开着的时候，任何"新建功能区"都必须被硬挡。
     * 否则玩家以为在改旧的，实际多出一条新的，两条叠在一起——
     * 用户原话："修改酒馆变成了新建酒馆，最后变成俩酒馆叠在一块"。
     *
     * <p>客户端让路只是第一道；服务端这里必须再挡一次。
     * 网络包可能延迟到达、也可能从别的入口进来（魔杖 {@code useOn} 兜底路径），
     * <b>只靠客户端自觉就等于没挡</b>。
     */
    public static boolean resizing(UUID playerId) {
        Session s = SESSIONS.get(playerId);
        return live(s) && s.editTarget() != null;
    }

    /** 本次重设的目标 id（{@code "Z:uuid"}/{@code "B:uuid"}）；没有则 null。 */
    @Nullable
    public static String editTargetId(UUID playerId) {
        Session s = SESSIONS.get(playerId);
        return live(s) ? s.editTarget() : null;
    }

    /**
     * 记一个点：first 空 → 记 first；否则记 second。返回当前会话。
     *
     * <p>⚠ <b>每次选点都续期</b>（v0.17.6 修）。原实现把 {@code createdAt}
     * 从开始时间一路带下来，于是"60 秒有效期"实际是<b>从开启会话算起 60 秒</b>：
     * 玩家走到远处选第 2 个角、或者慢慢比对位置，会话就在选到一半时静默失效，
     * 右键突然开始正常开手册。有效期本意是"防止忘取消导致右键一直被拦"，
     * 那是<b>无操作</b>超时，所以续期才是对的。
     */
    public static Session pick(UUID playerId, BlockPos pos) {
        Session s = SESSIONS.get(playerId);
        if (!live(s)) {
            return null;
        }
        long now = System.currentTimeMillis();
        Session next = s.first() == null
                ? new Session(s.townId(), pos.immutable(), null, now, s.editTarget())
                : new Session(s.townId(), s.first(), pos.immutable(), now, s.editTarget());
        SESSIONS.put(playerId, next);
        return next;
    }

    /** 取出并结束会话（确认创建时用）。 */
    @Nullable
    public static Session take(UUID playerId) {
        return SESSIONS.remove(playerId);
    }

    /** 会话是否已经选满两个点。 */
    public static boolean complete(UUID playerId) {
        Session s = SESSIONS.get(playerId);
        return live(s) && s.first() != null && s.second() != null;
    }

    /** 会话已存活多久（毫秒）；无会话返回 {@link Long#MAX_VALUE}（当"早就过期"用）。 */
    public static long ageMs(UUID playerId) {
        Session s = SESSIONS.get(playerId);
        if (!live(s)) {
            return Long.MAX_VALUE;
        }
        return System.currentTimeMillis() - s.createdAt();
    }

    /**
     * 第 1 个点（客户端预览要用）；还没选或会话不存在返回 null。
     *
     * <p>只暴露第 1 点：第 2 点由客户端用自己的准心实时算，
     * 服务端回传反而会慢一帧、还会和准心打架。
     */
    @Nullable
    public static BlockPos firstPoint(UUID playerId) {
        Session s = SESSIONS.get(playerId);
        return live(s) ? s.first() : null;
    }

    /**
     * <b>仅供 GameTest</b>：把会话的计时起点<b>再往前拨</b>
     * {@code ageMillis} 毫秒（累加，不是重置），
     * 用来在不 sleep 的前提下验证"选点是否续期"。
     *
     * <p>⚠ 必须是累加。第一版写成"设成 now - age"，
     * 结果两次调用都拨到同一个位置，把"续期 / 没续期"的差异抹平了，
     * 用例在 bug 存在时照样绿——**反向验证才抓出来**。
     *
     * <p>真靠等 60 秒的用例既慢又脆，拨时间戳是等价的确定性做法。
     * 与项目里 {@code testOnlyResetTavernGate} 同一类用法。
     * 生产代码路径<b>永不调用</b>。
     */
    public static void testOnlyAgeSession(UUID playerId, long ageMillis) {
        Session s = SESSIONS.get(playerId);
        if (s == null) {
            return;
        }
        SESSIONS.put(playerId, new Session(s.townId(), s.first(), s.second(),
                s.createdAt() - ageMillis, s.editTarget()));
    }
}
