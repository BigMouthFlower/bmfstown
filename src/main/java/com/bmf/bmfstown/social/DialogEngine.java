package com.bmf.bmfstown.social;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.network.SpeechPackets;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.domain.SpeakTrigger;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Display;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.LinkedHashMap;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.entity.profile.PersonalityFormulas;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.IntSupplier;

/**
 * 台词引擎（v0.9.1 表达层）：决定"谁、在什么时候、说哪句"。
 *
 * <p>先按服务器游戏刻判定并记账，后由 SpeechPackets 按发言瞬间的位置单次分发。
 * 客户端决定如何展示；无听众也算开口。旧世界的孤立展示实体只在加载时清理。
 *
 * <p><b>两个入口（v0.16.8）</b>：
 * <ul>
 *   <li>{@link #speak} —— 心情事件的气泡（由 {@code Events.happen} 按声明表的
 *       {@code .bubble(topic)} 直调）。这里是唯一的"选句 + 策略"实现；</li>
 *   <li>{@link #handle} —— 纯表达世界事件（职业线索），仍走
 *       {@link TownEventBus}，内部同样委托 {@link #speak}。</li>
 * </ul>
 *
 * <p><b>策略集中在 {@link #RULES}</b>（相位筛选 / 错峰 / 冷却），不在结算层。
 * 嘴忙锁只影响表现不影响结算——心情照加、想法照记，只是话没说出口。
 *
 * <p>冷却记账：镇民 × 冷却组，不分听众。
 * 运行态不落档。
 */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class DialogEngine {

    private DialogEngine() {
    }

    /** 只用于识别历史存档中的残留台词，绝不回收其他文字实体。 */
    public static final String DISPLAY_TAG = "bmfstown_dialog";
    /** 保持原服务器嘴忙锁长度；不再等同于客户端展示时长。 */
    private static final int BUSY_TICKS = 200;
    private static final String GROUP_BUSY = "busy";

    private record ScheduledSay(Resident resident, ServerLevel origin, DialogRegistry.DialogLine line,
                                Component[] args, long cooldownTicks, long dueTick) {
    }

    /**
     * 单条触发键的说话策略（v0.16.8 从 switch 分支收成表）。
     *
     * <p>全部走 IntSupplier 延迟读 Config，保持游戏内可调不断电。
     *
     * <h2>本表只放"表达层"参数（决策 #120）</h2>
     * 事件层管"该不该发生"（{@code EventSpecs} 的 {@code interval} / {@code daily} /
     * {@code townCooldown}，读 dayTime，挡下=整条事件不发生）；
     * 本表只放"该不该说出口"（读 gameTime，挡下=只有话没说，心情/想法/记忆已写完）。
     * <b>同一个频率约束只许放一处</b>：事件层已有 {@code interval} 时，这里必须填 0，
     * 否则两层时钟不同会产出"心情扣了、话没说"（坑54）。契约测试
     * {@code EventSpecTests.rateLimitLayering} 自动守这条。
     *
     * @param oneInN       相位筛选：settleOffset % N == 0 的镇民才开口（1 = 不限）
     * @param staggerTicks 错峰窗口（tick）；0 = 立刻说
     * @param cooldownTicks 该组说完后的禁言时长（tick）；0 = 不打冷却（按镇民记账）
     */
    private record SayRule(IntSupplier oneInN, IntSupplier staggerTicks, IntSupplier cooldownTicks) {
    }

    private static final ArrayDeque<ScheduledSay> SCHEDULED = new ArrayDeque<>();
    private static long lastConversationId = freshSession();
    private static final int REPEAT_TICKS = 2400;
    // 仅保留近两分钟实际说过的组件；不按服务器语言展平，同键不同参数仍可区分。
    private static final Map<UUID, LinkedHashMap<Component, Long>> LINES = new HashMap<>();
    private static final Map<UUID, Long> LAST_EXCHANGE = new HashMap<>();

    private static boolean diagnostic;

    public static boolean isDiagnostic() {
        return diagnostic;
    }

    /** 仅服务端主线程同步调用。场景测试中的明确指定发言不进城镇历史。 */
    public static boolean diagnostic(java.util.function.BooleanSupplier action) {
        boolean saved = diagnostic;
        diagnostic = true;
        try {
            return action.getAsBoolean();
        } finally {
            diagnostic = saved;
        }
    }

    private static long freshSession() {
        return UUID.randomUUID().getLeastSignificantBits() & 0x3fff_ffff_ffff_ffffL;
    }
    /** 冷却记账：镇民 UUID → (冷却组 → 禁言到 gameTime)。 */
    private static final Map<UUID, Map<String, Long>> COOLDOWNS = new HashMap<>();

    /** 触发键 → 说话策略。未登记的触发键一律不开口（防新事件忘配策略静默乱说）。 */
    private static final Map<SpeakTrigger, SayRule> RULES = new HashMap<>();

    static {
        // 纯表达世界事件（职业线索）仍走总线；心情事件已由 Events 直调 speak
        TownEventBus.register(DialogEngine::handle);

        RULES.put(TownEventType.JOB_HINT,
                new SayRule(() -> 1, () -> 0, () -> 0));
        RULES.put(TownEventType.REDSTONE_AMBIENT,
                new SayRule(() -> 1, () -> 0, () -> 0));
        RULES.put(EventType.ATE_FAVORED,
                new SayRule(() -> 1, () -> 0, () -> Config.DIALOG_EAT_COOLDOWN.get() * 20));
        // 挨饿：频率全权交给事件层（EventSpecs 的 interval，落档口径），这里放行。
        // 曾经两边都填 12000 —— 同一约束写两遍，且两层时钟不同（dayTime 会随入睡跳变，
        // gameTime 不会），会出现"心情扣了、话没说"的半截状态。一个约束只放一处。
        RULES.put(EventType.STARVING,
                new SayRule(() -> 1, () -> 0, () -> 0));
        // 没睡好：频率同样全权交给事件层（EventSpecs 的 daily(1)，落档口径 + 调用点
        // settleSleep 每天结算一次双重保证）。这里放行，表现层只剩嘴忙锁。
        RULES.put(EventType.NO_SLEEP,
                new SayRule(() -> 1, () -> 0, () -> 0));
        RULES.put(EventType.WEATHER_NEUTRAL,
                new SayRule(() -> Math.max(1, Config.DIALOG_WEATHER_ONE_IN_N.get()),
                        Config.DIALOG_STAGGER_TICKS::get,
                        () -> Config.DIALOG_WEATHER_COOLDOWN.get() * 20));
        // 装备评判（2026-11-22 归位）：选句按嫉妒轴分池（condition）；
        // 频次（个人每日 + 城镇冷却）在 EventSpecs 的事件声明里，这里不再限。
        RULES.put(EventType.GEAR_SEEN,
                new SayRule(() -> 1, () -> 0, () -> 0));
        // 老滚 5 彩蛋：频次全在事件声明里（个人每日 + 城镇冷却），这里不限
        RULES.put(EventType.KNEE_ARROW,
                new SayRule(() -> 1, () -> 0, () -> 0));
        RULES.put(EventType.WOKE_UP,
                new SayRule(() -> 1, () -> 0, () -> 0));
    }

    // ==========================================================
    //  公开入口（命令/测试用）
    // ==========================================================

    /** 命令原文；不按服务端语言展开可翻译的业务台词。 */
    public static void sayRaw(Resident resident, String text) {
        if (resident.level() instanceof ServerLevel level && text != null && !text.isEmpty()
                && resident.isAlive()) {
            SpeechPackets.deliverTest(level, resident, Component.literal(text), 0);
        }
    }

    /** 沿用原有强制发言语义：命令、读书和写作卡点由各自入口控制触发，不额外受嘴忙拦截。 */
    public static void sayRaw(Resident resident, Component text) {
        if (resident.level() instanceof ServerLevel level && text != null) {
            utter(level, resident, text, 0);
        }
    }

    /** 单个服务端会话内唯一，0 专供未配对的单句。只在服务端主线程调用。 */
    public static long newConversationId() {
        return ++lastConversationId;
    }

    public static boolean sayDirect(Resident resident, Component text) {
        return sayDirect(resident, text, 0);
    }

    /** 返回是否实际开口；客户端显示、连接数、后续是否接话均不决定本次发言是否成功。 */
    public static boolean sayDirect(Resident resident, Component text, long conversationId) {
        if (!(resident.level() instanceof ServerLevel level) || text == null
                || !cooldownOk(resident, GROUP_BUSY, level.getGameTime())) return false;
        return utter(level, resident, text, conversationId);
    }

    /** 真实成功的普通独白仅抽一次表达意愿；业务层不再为同一件事补抽。 */
    public static boolean sayOrdinary(Resident resident, Component text) {
        return resident.level() instanceof ServerLevel level && text != null && resident.isAlive()
                && isMouthFree(resident, level.getGameTime()) && freshLine(resident, text)
                && willing(resident, level) && utter(level, resident, text, 0);
    }

    private static boolean willing(Resident resident, ServerLevel level) {
        double weight = PersonalityFormulas.speakingWeight(resident.axisValue(PersonalityAxis.EXPRESSION));
        return level.random.nextDouble() < .70 * weight;
    }

    public static boolean freshLine(Resident resident, Component text) {
        var recent = LINES.get(resident.getUUID());
        if (recent == null || text == null) return true;
        Long last = recent.get(text);
        long now = resident.level().getGameTime();
        return last == null || now < last || now - last >= REPEAT_TICKS;
    }

    /** 一次性收尾权只在同一段已发生的交谈里生效。重入、插话、过期均不再绕过嘴忙。 */
    public static final class ClosingTurn {
        private final long id;
        private final Resident first;
        private final Resident second;
        private final Component line;
        private final long deadline;
        private boolean used;

        private ClosingTurn(long id, Resident first, Resident second, Component line, long now) {
            this.id = id;
            this.first = first;
            this.second = second;
            this.line = line;
            deadline = now + 80;
        }

        public boolean finish(Resident speaker, Resident listener, long conversation) {
            if (used || conversation != id || first != speaker || second != listener
                    || !(speaker.level() instanceof ServerLevel level) || listener.level() != level
                    || !listener.isAlive() || level.getGameTime() > deadline
                    || LAST_EXCHANGE.getOrDefault(speaker.getUUID(), 0L) != id
                    || LAST_EXCHANGE.getOrDefault(listener.getUUID(), 0L) != id) return false;
            used = true;
            return utter(level, speaker, line, id);
        }
    }

    public static ClosingTurn ask(Resident first, Resident second, long id, Component question, Component answer) {
        if (first == second || id <= 0 || first.level() != second.level() || !first.isAlive()
                || answer == null || answer.equals(Component.empty())
                || LAST_EXCHANGE.getOrDefault(first.getUUID(), 0L) != id
                || !sayDirect(second, question, id)) return null;
        return new ClosingTurn(id, first, second, answer, first.level().getGameTime());
    }

    /**
     * 心情事件的气泡入口（v0.16.8）：按 触发键 + 变体 选台词，走 {@link #RULES} 策略。
     *
     * <p>调用方（{@code Events.happen}）只表达"该说话"，其余全部在这里决定。
     *
     * @param subject 说话人
     * @param trigger 事件键（{@code EventType}）
     * @param variant 变体（天气 = {@code WeatherPref.name()}，如 {@code "CLEAR"}）；null = 不限
     * @param args    模板参数（物品名等），可空
     */
    public static void speak(Resident subject, SpeakTrigger trigger, String variant, Component... args) {
        if (!(subject.level() instanceof ServerLevel level) || !subject.isAlive()) {
            return;
        }
        SayRule rule = RULES.get(trigger);
        if (rule == null) {
            BmfTown.LOGGER.warn("[BmfTown][台词] 触发键未配策略，已静默：{}", trigger.id());
            return;
        }
        List<DialogRegistry.DialogLine> lines = DialogRegistry.matching(trigger, variant, subject);
        if (lines.isEmpty()) {
            return; // 这个变体没有台词（如雨天/雷暴）——正常静默
        }
        long now = level.getGameTime();

        // 1. 相位筛选：稳定身份（settleOffset），让同一批镇民长期"爱聊这类事"
        int oneIn = Math.max(1, rule.oneInN().getAsInt());
        if (oneIn > 1 && subject.getStatus().phaseOffset() % oneIn != 0) {
            return;
        }
        // 2. 嘴忙锁：固定服务器间隔内不开口（只影响表现，不影响已完成的结算）
        if (!cooldownOk(subject, GROUP_BUSY, now)) {
            return;
        }

        DialogRegistry.DialogLine line = DialogRegistry.pick(lines, level.getRandom());
        // 3. 组冷却（"eat"/"weather"/"starving"…同组共享）
        if (!cooldownOk(subject, line.group(), now)) {
            return;
        }

        Component[] clean = args == null ? new Component[0]
                : Arrays.stream(args).filter(Objects::nonNull).toArray(Component[]::new);
        boolean ordinary = trigger == EventType.ATE_FAVORED || trigger == EventType.STARVING
                || trigger == EventType.NO_SLEEP || trigger == EventType.WEATHER_NEUTRAL;
        // 职业提示按触发人、线索另有记账，不用普通独白的抽签吞掉已经获得的机会。
        if (ordinary && (!freshLine(subject, render(line, clean)) || !willing(subject, level))) return;
        long cooldown = rule.cooldownTicks().getAsInt();

        // 4. 错峰：全城同时感知到的事情（天气）按个人相位延迟开口
        long stagger = rule.staggerTicks().getAsInt();
        if (stagger > 0) {
            long delay = subject.getStatus().phaseOffset() % stagger;
            SCHEDULED.add(new ScheduledSay(subject, level, line, clean, cooldown, now + delay));
            return;
        }
        if (!say(level, subject, line, clean)) return;
        if (cooldown > 0) {
            markCooldown(subject, line.group(), now, cooldown);
        }
    }

    // ==========================================================
    //  纯表达世界事件入口（职业线索）
    // ==========================================================

    private static void handle(TownEvent event) {
        switch (event.type) {
            case JOB_HINT -> speak(event.subject, event.type, null,
                    event.items.stream()
                            .map(s -> s.getHoverName())
                            .toArray(Component[]::new));
            case REDSTONE_AMBIENT -> speak(event.subject, event.type, null,
                    event.item.getHoverName());
        }
    }

    // ==========================================================
    //  每 tick：处理本轮队列快照。执行中追加的新发言归下一轮，不在遍历中改迭代器。
    // ==========================================================

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        for (int remaining = SCHEDULED.size(); remaining > 0; remaining--) {
            ScheduledSay say = SCHEDULED.removeFirst();
            Resident resident = say.resident();
            ServerLevel level = say.origin();
            if (!resident.isAlive() || resident.level() != level || level.getServer() != event.getServer()) continue;
            long now = level.getGameTime();
            if (now < say.dueTick()) {
                SCHEDULED.addLast(say);
                continue;
            }
            if (cooldownOk(resident, GROUP_BUSY, now) && cooldownOk(resident, say.line().group(), now)) {
                if (!freshLine(resident, render(say.line(), say.args()))
                        || !say(level, resident, say.line(), say.args())) continue;
                if (say.cooldownTicks() > 0) markCooldown(resident, say.line().group(), now, say.cooldownTicks());
            }
        }
        if (event.getServer().getTickCount() % 400 == 0) {
            long now = event.getServer().overworld().getGameTime();
            LINES.values().removeIf(lines -> {
                lines.values().removeIf(last -> now < last || now - last >= REPEAT_TICKS);
                return lines.isEmpty();
            });
            LAST_EXCHANGE.keySet().retainAll(LINES.keySet());
            COOLDOWNS.values().removeIf(groups -> {
                groups.values().removeIf(until -> until <= now);
                return groups.isEmpty();
            });
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        SCHEDULED.clear();
        COOLDOWNS.clear();
        LINES.clear();
        LAST_EXCHANGE.clear();
        lastConversationId = freshSession();
    }

    @SubscribeEvent
    public static void onLegacyDisplayLoad(EntityJoinLevelEvent event) {
        if (event.loadedFromDisk() && event.getLevel() instanceof ServerLevel
                && event.getEntity() instanceof Display.TextDisplay display
                && display.getTags().contains(DISPLAY_TAG)) {
            event.setCanceled(true);
        }
    }

    private static Component render(DialogRegistry.DialogLine line, Component... args) {
        return line.withItem() && args.length > 0
                ? Component.translatable(line.key(), (Object[]) args) : Component.translatable(line.key());
    }

    private static boolean say(ServerLevel level, Resident resident, DialogRegistry.DialogLine line, Component... args) {
        return utter(level, resident, render(line, args), 0);
    }

    private static boolean utter(ServerLevel level, Resident resident, Component text, long conversationId) {
        if (!resident.isAlive() || resident.level() != level || text.equals(Component.empty())) return false;
        markCooldown(resident, GROUP_BUSY, level.getGameTime(), BUSY_TICKS);
        var recent = LINES.computeIfAbsent(resident.getUUID(), ignored -> new LinkedHashMap<>());
        recent.remove(text);
        if (recent.size() >= 32) recent.pollFirstEntry();
        recent.put(text.copy(), level.getGameTime());
        if (conversationId > 0) LAST_EXCHANGE.put(resident.getUUID(), conversationId);
        else LAST_EXCHANGE.remove(resident.getUUID());
        if (diagnostic) SpeechPackets.deliverTest(level, resident, text, conversationId);
        else SpeechPackets.deliver(level, resident, text, conversationId);
        return true;
    }

    /**
     * 该镇民当前嘴是否空闲（10 秒嘴忙锁）。职业线索在 dispatch 前查这个：
     * 嘴忙则本轮整轮放弃（不说话也不解锁）——保证"说话+解锁"同时发生，
     * 而不是台词被吞、公告却先飞出去。感知轮 5 秒一次，最多等一嘴的功夫。
     */
    public static boolean isMouthFree(Resident resident, long now) {
        return cooldownOk(resident, GROUP_BUSY, now);
    }

    private static boolean cooldownOk(Resident resident, String group, long now) {
        Map<String, Long> groups = COOLDOWNS.get(resident.getUUID());
        Long until = groups == null ? null : groups.get(group);
        return until == null || now >= until;
    }

    private static void markCooldown(Resident resident, String group, long now, long ticks) {
        COOLDOWNS.computeIfAbsent(resident.getUUID(), k -> new HashMap<>())
                .put(group, now + ticks);
    }

    /** 该触发键是否配了说话策略（契约测试用：防"声明了却永远不开口"）。 */
    public static boolean hasRule(SpeakTrigger trigger) {
        return RULES.containsKey(trigger);
    }

    /**
     * 该触发键在表达层配置的组冷却 tick（契约测试用，-1 = 未配策略）。
     *
     * <p>存在的唯一目的是让契约测试能查"同一约束写两遍"（坑54）：事件层已有
     * {@code interval} 时，表达层再填冷却就是重复，且两层时钟不同会产出
     * "心情扣了、话没说"的半截状态。规矩见 architecture.md「事件层与表达层分工」。
     */
    public static long cooldownTicksOf(SpeakTrigger trigger) {
        SayRule rule = RULES.get(trigger);
        return rule == null ? -1L : Math.max(0, rule.cooldownTicks().getAsInt());
    }
}