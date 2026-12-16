package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.EventSpec;
import com.bmf.bmfstown.entity.domain.EventSpecs;
import com.bmf.bmfstown.entity.domain.Events;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.domain.Status;
import com.bmf.bmfstown.entity.domain.ThoughtText;
import com.bmf.bmfstown.preference.food.FoodPreferenceIndex;
import com.bmf.bmfstown.network.ModNetworking.MoodThought;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.entity.profile.TraitType;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * 事件系统·声明表契约测试（决策 #116，第二批全量）。
 *
 * <p>测"声明 vs 实际"，不测数值合理性：全部声明完整性 + lang key 存在（坑49 防线）、
 * 日限/间隔限流、样板事件真正走 {@link Events} 入口、"颜色=意图方向"（封顶不改定性、
 * 知识金色）、swing 文案分 _pos/_neg、HOPE 乘区覆盖到固定事件。
 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public class EventSpecTests {

    // ==========================================================
    //  公共小工具
    // ==========================================================

    private static final class Checks {
        private final StringBuilder fails = new StringBuilder();

        void eq(Object expect, Object actual, String what) {
            if (!expect.equals(actual)) {
                this.fails.append(what).append(": 期望 ").append(expect)
                        .append(" 实际 ").append(actual).append("; ");
            }
        }

        void isTrue(boolean cond, String what) {
            if (!cond) {
                this.fails.append(what).append("; ");
            }
        }

        void throwIfAny(GameTestHelper helper, String label) {
            if (this.fails.length() > 0) {
                helper.fail("[" + label + "] " + this.fails);
            } else {
                helper.succeed();
            }
        }
    }

    /** 生成一个关 AI 的镇民（纯测试桩：不乱走、不触发日常结算）。 */
    private static Resident spawnResident(GameTestHelper helper, BlockPos rel) {
        Resident r = helper.spawn(ModEntities.RESIDENT.get(), rel);
        r.setNoAi(true);
        r.getStatus().setMood(50); // 基准：初始 mood 50（Config.INITIAL_MOOD 默认），显式定死
        // 心态轴固定中性 50：HOPE 乘区 = ×1.0，心情增量即声明基准值（HOPE 全覆盖后仍可精确断言）
        r.getStatus().setAxis(PersonalityAxis.HOPE, 50);
        return r;
    }

    /** 从 classpath 读语言文件（服务端 ResourceManager 只挂 data 包，读不到 assets/lang）。 */
    private static JsonObject lang(String code) {
        try (InputStream in = EventSpecTests.class.getClassLoader()
                .getResourceAsStream("assets/bmfstown/lang/" + code + ".json")) {
            if (in == null) {
                return null;
            }
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8))
                    .getAsJsonObject();
        } catch (IOException e) {
            return null;
        }
    }

    // ==========================================================
    //  一、声明完整性 + lang key 存在（坑49 防线）
    // ==========================================================

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void declaredSpecsAndLang(GameTestHelper helper) {
        Checks c = new Checks();
        JsonObject zh = lang("zh_cn");
        JsonObject en = lang("en_us");
        c.isTrue(zh != null && en != null, "lang 双文件 classpath 可读");

        for (EventType t : EventSpecs.declaredTypes()) {
            EventSpec spec = EventSpecs.of(t);
            c.eq(t, spec.type(), "spec.type 回指");
            // 城镇冷却挡的是整条 happen 路径（含心情/想法/记忆），不只是气泡。
            // 所以它只允许出现在"纯表达"事件上：一旦挂了结算，别人说过话就会
            // 把这次的结算整条吞掉（心情不涨、想法不记），玩家会觉得时灵时不灵。
            if (spec.townCooldownTicks() > 0) {
                c.isTrue(!spec.hasMood() && !spec.hasThought() && spec.memoryKind() == null && !spec.hasBehavior(),
                        t + " 声明了城镇冷却但不是纯表达事件（心情/想法/记忆会被镇冷却吞掉）");
            }
            // 没有想法的事件可以由气泡、心情结算或显式行为给出反馈。
            if (!spec.hasThought()) {
                c.isTrue(spec.hasBubble() || spec.hasMood() || spec.hasBehavior()
                        || spec.openingBubbleKey() != null || spec.directBubbleKey() != null
                        || spec.hasPresentation(), t + " 无想法的事件没有可见出口");
                if (t == EventType.GEAR_SEEN) {
                    // 两把限流闸门都必须落在声明表里、且真的接到配置（#118 样板）：
                    // 只断言 >0 的话，配置改了而声明没跟上（或写死常量）测不出来。
                    c.eq(com.bmf.bmfstown.config.Config.AXIS_GEAR_TOWN_COOLDOWN.get(),
                            spec.townCooldownTicks(), "GEAR_SEEN 城镇冷却必须取配置值");
                    c.eq(com.bmf.bmfstown.config.Config.AXIS_GEAR_PERSONAL_DAILY.get(),
                            spec.dailyLimit(), "GEAR_SEEN 个人每日上限必须取配置值");
                }
                continue;
            }
            c.isTrue(spec.thoughtKey() != null && !spec.thoughtKey().isBlank(), t + " 想法 key 空");

            if (zh != null && en != null) {
                String key = Events.THOUGHT_KEY_PREFIX + spec.thoughtKey();
                c.isTrue(zh.has(key), t + " 的 key zh 缺失: " + key);
                c.isTrue(en.has(key), t + " 的 key en 缺失: " + key);
                if (spec.isSwing()) {
                    c.isTrue(zh.has(key + "_pos") && zh.has(key + "_neg"), t + " swing _pos/_neg zh 缺失");
                    c.isTrue(en.has(key + "_pos") && en.has(key + "_neg"), t + " swing _pos/_neg en 缺失");
                }
            }
        }
        String legacyNoKillThought = Events.THOUGHT_KEY_PREFIX + "kill_none";
        c.isTrue(zh != null && zh.has(legacyNoKillThought)
                && en != null && en.has(legacyNoKillThought), "旧久无击杀想法仍可双语查阅");
        // 全量登记（第二批）：每个 EventType 成员都必须有声明，防漏接
        for (EventType type : EventSpecs.declaredTypes()) {
            EventSpec spec = EventSpecs.of(type);
            for (String key : new String[]{spec.openingBubbleKey(), spec.directBubbleKey()}) {
                if (key != null) {
                    c.isTrue(zh != null && zh.has(key) && en != null && en.has(key), type + " 主动气泡缺双语：" + key);
                }
            }
        }
        c.eq(EventType.values().length, EventSpecs.declaredTypes().size(), "EventType 全量有声明");
        c.throwIfAny(helper, "declaredSpecsAndLang");
    }

    /**
     * 气泡声明与台词表对齐（v0.16.8）：声明了 {@code .bubble(topic)} 的事件
     * 必须能在台词表里查到至少一条台词，否则"声明了却不说话"会静默无感。
     *
     * <p>同时校验两套枚举（{@code EventType} / {@code TownEventType}）的引用隔离：
     * 同名成员不会互相命中。
     */
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void bubbleDeclarationsHaveLines(GameTestHelper helper) {
        Checks c = new Checks();
        for (EventType t : EventSpecs.declaredTypes()) {
            EventSpec spec = EventSpecs.of(t);
            if (!spec.hasBubble()) {
                continue;
            }
            c.isTrue(com.bmf.bmfstown.social.DialogRegistry.hasLineFor(t),
                    t + " 声明了 bubble 但台词表无对应行（topic=" + spec.bubbleTopic() + "）");
            c.isTrue(com.bmf.bmfstown.social.DialogEngine.hasRule(t),
                    t + " 声明了 bubble 但 RULES 无说话策略（永远不开口）");
        }
        // 迁移过来的三条必须有台词行
        c.isTrue(com.bmf.bmfstown.social.DialogRegistry.hasLineFor(EventType.ATE_FAVORED),
                "ATE_FAVORED 台词行存在");
        c.isTrue(com.bmf.bmfstown.social.DialogRegistry.hasLineFor(EventType.WEATHER_NEUTRAL),
                "WEATHER_NEUTRAL 台词行存在");
        c.isTrue(com.bmf.bmfstown.social.DialogRegistry.hasLineFor(EventType.STARVING),
                "STARVING 台词行存在");
        c.isTrue(com.bmf.bmfstown.social.DialogRegistry.hasLineFor(EventType.NO_SLEEP),
                "NO_SLEEP 台词行存在");
        // 引用隔离：EventType 的成员不应命中 TownEventType 的行，反之亦然
        c.isTrue(com.bmf.bmfstown.social.DialogRegistry.hasLineFor(
                        com.bmf.bmfstown.social.TownEventType.JOB_HINT),
                "JOB_HINT 台词行存在");
        c.throwIfAny(helper, "bubbleDeclarationsHaveLines");
    }

    /**
     * 纯表达触发键与台词表/策略表对齐（2026-11-22 装备评判归位）：每个
     * {@code TownEventType} 都必须在 {@code RULES} 有说话策略、在 {@code LINES}
     * 有台词行；台词表里的每个 lang key 必须在 zh/en 双文件存在。
     *
     * <p>防两类静默：注册了却永远不开口（漏 RULES）；改了 key 丢文案（坑49 同类）。
     */
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void pureExpressionTriggersRegistered(GameTestHelper helper) {
        Checks c = new Checks();
        for (com.bmf.bmfstown.social.TownEventType t
                : com.bmf.bmfstown.social.TownEventType.values()) {
            c.isTrue(com.bmf.bmfstown.social.DialogEngine.hasRule(t), t + " 未配说话策略（RULES）");
            c.isTrue(com.bmf.bmfstown.social.DialogRegistry.hasLineFor(t), t + " 无台词行（LINES）");
        }
        JsonObject zh = lang("zh_cn");
        JsonObject en = lang("en_us");
        for (String key : com.bmf.bmfstown.social.DialogRegistry.allKeys()) {
            c.isTrue(zh != null && zh.has(key), "台词 key zh 缺失: " + key);
            c.isTrue(en != null && en.has(key), "台词 key en 缺失: " + key);
        }
        c.throwIfAny(helper, "pureExpressionTriggersRegistered");
    }

    /**
     * 分层限流契约（决策 #120，architecture.md「事件层与表达层分工」）：
     * <b>同一个频率约束只许放一处，优先事件层。</b>
     *
     * <p>查两类错，都是"平时看不出、玩家睡一觉就暴露"的：
     * <ol>
     *   <li><b>重复限流</b>：事件层已有 {@code interval}，表达层还填组冷却。
     *       两层填同一个数 → 事件频率与说话频率脱钩；两层填不同数 → 事件层放行、
     *       表达层拦下，变成"心情扣了、话没说"。更糟的是两层时钟不同
     *       （事件层 dayTime 会随入睡跳变，表达层 gameTime 不跳）。</li>
     *   <li><b>纯气泡事件无任何限流</b>：只有 {@code .bubble()} 一个出口的事件，
     *       它的"发生"和"表现"是同一件事——不设限流就会变成每次感知都开口，
     *       或者被表达层的偶发拦截整条吞掉（玩家眼里等于没发生）。</li>
     * </ol>
     *
     * <p>不测数值合理性（多长算合适是设计参数），只测"约束有没有写在正确的那一层"。
     */
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void rateLimitLayering(GameTestHelper helper) {
        Checks c = new Checks();
        for (EventType t : EventSpecs.declaredTypes()) {
            EventSpec spec = EventSpecs.of(t);
            if (!spec.hasBubble()) {
                continue; // 不开口的事件不涉及表达层，只查事件层（声明由其他用例覆盖）
            }
            long rlCooldown = com.bmf.bmfstown.social.DialogEngine.cooldownTicksOf(t);
            c.isTrue(rlCooldown >= 0, t + " 有气泡但 RULES 无策略");

            // ① 重复限流：事件层 interval + 表达层组冷却 = 同一约束写两遍（坑54）
            if (spec.intervalTicks() > 0) {
                c.eq(0L, rlCooldown,
                        t + " 事件层已有 interval 却在 RULES 又填组冷却（同一约束写两遍，"
                                + "两层时钟不同会导致'心情扣了话没说'）");
            }

            // ② 纯气泡事件（无心情/无想法/无记忆）必须至少有一层限流。
            //    这类事件的可见频率 ≈ 事件频率 × 说话成功率，不设限就会刷屏。
            boolean pureExpression = !spec.hasMood() && !spec.hasThought()
                    && spec.memoryKind() == null;
            if (pureExpression) {
                boolean limited = spec.intervalTicks() > 0 || spec.dailyLimit() > 0
                        || spec.townCooldownTicks() > 0 || rlCooldown > 0;
                c.isTrue(limited, t + " 是纯气泡事件却没有任何限流（会每次感知都开口）");
            }
        }
        c.throwIfAny(helper, "rateLimitLayering");
    }

    // ==========================================================
    //  二、样本事件真走 Events + 颜色动态计算
    // ==========================================================

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void animalLikedOncePerDay(GameTestHelper helper) {
        Checks c = new Checks();
        ServerLevel level = helper.getLevel();
        Resident r = spawnResident(helper, new BlockPos(2, 1, 2));
        Status s = r.getStatus();
        int m0 = s.mood();

        // 直接走统一入口（senseAnimal 仅包了实体扫描，这里验证 happen 的日限）
        Events.happen(r, level, EventType.ANIMAL_LIKED);
        int after1 = s.mood();
        c.eq(m0 + 3, after1, "第一次 +3（mood.animalLiked 默认 3）");
        c.eq(1, s.thoughts().size(), "第一次记 1 条想法");

        Events.happen(r, level, EventType.ANIMAL_LIKED);
        c.eq(after1, s.mood(), "同日第二次无效果（日限）");
        c.eq(1, s.thoughts().size(), "同日第二次不记想法");

        c.throwIfAny(helper, "animalLikedOncePerDay");
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void readingAndTavernRoute(GameTestHelper helper) {
        Checks c = new Checks();
        ServerLevel level = helper.getLevel();
        Resident r = spawnResident(helper, new BlockPos(2, 1, 2));
        Status s = r.getStatus();

        // 读书：moodOverride 传 6（≠ 默认 5），证明调用方覆盖生效；clamp NONE 直加
        s.setMood(50);
        Events.happen(r, level, EventType.READING, 6.0, "idle:123");
        c.eq(56, s.mood(), "读书 +6（override）");
        var read = s.thoughts().getLast();
        c.eq("mood.bmfstown.thought.reading", read.key(), "读书想法 key");
        c.eq("idle:123", read.arg(), "读书想法 arg");
        c.eq(Status.TONE_POSITIVE, read.tone(), "读书想法绿（实算 +6 > 0）");

        // 酒馆：mood +3、饥饿 +2，走 happen
        s.setMood(50);
        s.setHunger(10);
        s.drankAtTavern(r, level, 3, 2);
        c.eq(53, s.mood(), "喝酒 +3");
        c.eq(12, s.hunger(), "喝酒饥饿 +2");
        var tavern = s.thoughts().getLast();
        c.eq("mood.bmfstown.thought.tavern", tavern.key(), "喝酒想法 key");
        c.eq(Status.TONE_POSITIVE, tavern.tone(), "喝酒想法绿");

        c.throwIfAny(helper, "readingAndTavernRoute");
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void learnedKnowledgeTone(GameTestHelper helper) {
        Checks c = new Checks();
        ServerLevel level = helper.getLevel();
        Resident r = spawnResident(helper, new BlockPos(2, 1, 2));
        Status s = r.getStatus();

        s.setMood(42);
        Events.happen(r, level, EventType.LEARNED, null, "book:some_book");
        c.eq(42, s.mood(), "学书不改心情");
        var learned = s.thoughts().getLast();
        c.eq("mood.bmfstown.thought.learned", learned.key(), "学书想法 key");
        c.eq("book:some_book", learned.arg(), "学书想法 arg");
        c.eq(Status.TONE_KNOWLEDGE, learned.tone(), "学书想法金色（知识专属色）");

        c.throwIfAny(helper, "learnedKnowledgeTone");
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void cappedMoodKeepsPositiveTone(GameTestHelper helper) {
        Checks c = new Checks();
        ServerLevel level = helper.getLevel();
        Resident r = spawnResident(helper, new BlockPos(2, 1, 2));
        Status s = r.getStatus();

        // 心情已满：实际 +0，但"读书"对这位居民仍定性为正面 → 想法仍绿
        // （颜色看意图方向，不看落账；封顶不该把开心事变灰）
        s.setMood(Status.MAX_MOOD);
        Events.happen(r, level, EventType.READING, 5.0, "idle:999");
        c.eq(Status.MAX_MOOD, s.mood(), "心情封顶不变");
        var thought = s.thoughts().getLast();
        c.eq(Status.TONE_POSITIVE, thought.tone(), "封顶不改定性：读书仍是绿");

        c.throwIfAny(helper, "cappedMoodKeepsPositiveTone");
    }

    // ==========================================================
    //  三、第二批执行器契约：swing 文案 / HOPE 乘区 / interval 闸
    // ==========================================================

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void swingThoughtSplitByTrait(GameTestHelper helper) {
        Checks c = new Checks();
        ServerLevel level = helper.getLevel();

        // 残暴特性：真实反应基准为正 → 想法绿 + _pos 文案
        Resident cruel = spawnResident(helper, new BlockPos(2, 1, 2));
        cruel.getTraitState().setTraitForCommand(TraitType.CRUEL);
        cruel.getStatus().noteDeathNearby(cruel, level, null);
        var pos = cruel.getStatus().thoughts().getLast();
        c.eq(Status.TONE_POSITIVE, pos.tone(), "嗜血者死亡想法=绿");
        c.eq("mood.bmfstown.thought.death_nearby_pos", pos.key(), "嗜血者用 _pos 文案");

        cruel.getStatus().noteExplosionNearby(cruel, level);
        cruel.getStatus().noteDeathNearby(cruel, level, null);
        c.eq(2, cruel.getStatus().thoughts().size(), "两种真实反应共享合计两条");
        c.eq("mood.bmfstown.thought.explosion_nearby_pos", cruel.getStatus().thoughts().getLast().key(),
                "共享限次不合并明确的两种文案");
        Resident kind = spawnResident(helper, new BlockPos(6, 1, 2));
        kind.getTraitState().setTraitForCommand(TraitType.MERCIFUL);
        kind.getStatus().noteDeathNearby(kind, level, null);
        kind.getStatus().noteExplosionNearby(kind, level);
        c.isTrue(kind.getStatus().thoughts().isEmpty(), "仁慈者死亡和爆炸皆无反应");
        for (int i = 0; i < 3; i++) kind.getStatus().noteBirthNearby(kind, level, null);
        c.eq(2, kind.getStatus().thoughts().size(), "仁慈幼体出生反馈上限两条");
        c.eq("mood.bmfstown.thought.birth_nearby_pos", kind.getStatus().thoughts().getLast().key(),
                "仁慈只有正面出生体会");

        c.throwIfAny(helper, "swingThoughtSplitByTrait");
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void hopeScalesFixedEvents(GameTestHelper helper) {
        Checks c = new Checks();
        ServerLevel level = helper.getLevel();

        // 乐观（HOPE=100）：新版喜好心情固定 +3，不由 HOPE 放大
        Resident optimist = spawnResident(helper, new BlockPos(2, 1, 2));
        optimist.getStatus().setAxis(PersonalityAxis.HOPE, 100);
        int m0 = optimist.getStatus().mood();
        Events.happen(optimist, level, EventType.ATE_FAVORED);
        c.eq(m0 + 3, optimist.getStatus().mood(), "乐观者吃爱吃仍为 +3");

        // 悲观（HOPE=0）：遇怪 base -3 → ×1.5 → -5
        Resident pessimist = spawnResident(helper, new BlockPos(6, 1, 2));
        pessimist.getStatus().setAxis(PersonalityAxis.HOPE, 0);
        int m1 = pessimist.getStatus().mood();
        Events.happen(pessimist, level, EventType.MOB_DISLIKED);
        c.eq(m1 - 5, pessimist.getStatus().mood(), "悲观者遇怪 -5（×1.5）");

        c.throwIfAny(helper, "hopeScalesFixedEvents");
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void intervalGatesSecondHit(GameTestHelper helper) {
        Checks c = new Checks();
        ServerLevel level = helper.getLevel();
        Resident r = spawnResident(helper, new BlockPos(2, 1, 2));
        Status s = r.getStatus();
        s.setMood(50);

        Events.happen(r, level, EventType.MOB_DISLIKED);
        c.eq(47, s.mood(), "遇怪第一次 -3");

        Events.happen(r, level, EventType.MOB_DISLIKED);
        c.eq(47, s.mood(), "间隔未过第二次无效果（interval 闸）");

        c.throwIfAny(helper, "intervalGatesSecondHit");
    }

    /** 只断言彩蛋的结算契约；嘴忙、相位等表现过滤不等于触发失败。 */
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void ambientFeedbackIsTownScopedAndFrozen(GameTestHelper helper) {
        Checks c = new Checks();
        ServerLevel level = helper.getLevel();
        Resident a = spawnResident(helper, new BlockPos(2, 1, 2));
        Resident b = spawnResident(helper, new BlockPos(4, 1, 2));
        UUID town = UUID.randomUUID();
        a.getIdentity().setTownId(town);
        b.getIdentity().setTownId(town);
        int mood = a.getStatus().mood();
        int thoughts = a.getStatus().thoughts().size();

        c.isTrue(Events.happen(a, level, EventType.KNEE_ARROW), "第一人可触发膝盖彩蛋");
        if (EventSpecs.of(EventType.KNEE_ARROW).townCooldownTicks() > 0) {
            c.isTrue(!Events.happen(b, level, EventType.KNEE_ARROW), "同镇共享该彩蛋冷却");
        }
        c.isTrue(Events.happen(a, level, EventType.WOKE_UP), "另一类彩蛋不共用冷却");
        c.isTrue(!Events.happen(b, level, EventType.WOKE_UP), "睡醒彩蛋同镇限流");
        b.getIdentity().setTownId(UUID.randomUUID());
        c.isTrue(Events.happen(b, level, EventType.WOKE_UP), "跨镇独立冷却");
        c.eq(mood, a.getStatus().mood(), "纯表达不改心情");
        c.eq(thoughts, a.getStatus().thoughts().size(), "纯表达不写想法");
        try {
            EventSpecs.of(EventType.WOKE_UP).bubble("wake");
            c.isTrue(false, "运行中不得改写反应声明");
        } catch (IllegalStateException expected) {
            // 已冻结。
        }
        c.throwIfAny(helper, "ambientFeedbackIsTownScopedAndFrozen");
    }
    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void thoughtSnapshotDoesNotWriteBack(GameTestHelper helper) {
        Checks c = new Checks();
        Resident reader = spawnResident(helper, new BlockPos(2, 1, 2));
        Status status = reader.getStatus();
        Events.happen(reader, helper.getLevel(), EventType.READING, 6.0, "idle:73");
        var snapshot = status.thoughts();
        var thought = snapshot.getLast();
        snapshot.clear();
        c.eq(1, status.thoughts().size(), "清空快照不应清空想法日志");
        status.loadFrom(status.save());
        c.isTrue(status.thoughts().contains(thought), "想法及其参数读档后仍完整");
        c.throwIfAny(helper, "thoughtSnapshotDoesNotWriteBack");
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void rejectUndeclaredMoodBeforeCooldown(GameTestHelper helper) {
        Checks c = new Checks();
        Resident r = spawnResident(helper, new BlockPos(2, 1, 2));
        ServerLevel level = helper.getLevel();
        try {
            Events.happen(r, level, EventType.WOKE_UP, 12.0);
            c.isTrue(false, "不能给纯表达事件注入未声明的心情");
        } catch (IllegalArgumentException expected) {
            c.isTrue(expected.getMessage().contains("WOKE_UP"), "错误信息需指出事件");
        }
        c.eq(50, r.getStatus().mood(), "拒绝后心情不应改变");
        c.isTrue(Events.happen(r, level, EventType.WOKE_UP), "拒绝不应提前消费冷却");
        c.throwIfAny(helper, "rejectUndeclaredMoodBeforeCooldown");
    }

    /** 只检查带叙述的想法模板。姓名、技能、书名等运行时参数可合法含有“我”，不在此改写。 */
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void thoughtsUseThirdPerson(GameTestHelper h) {
        Checks c = new Checks();
        var zh = lang("zh_cn");
        var en = lang("en_us");
        if (zh == null || en == null) {
            h.fail("想法：缺少中英文语言资源");
            return;
        }
        var keys = new java.util.TreeSet<>(zh.keySet());
        keys.addAll(en.keySet());
        var subject = java.util.regex.Pattern.compile("(?i)\\b(he|him|his)\\b");
        var first = java.util.regex.Pattern.compile("(?i)\\b(i|me|my|mine|myself|we|us|our|ours|ourselves)\\b");
        var arg = java.util.regex.Pattern.compile("%(?:\\d+\\$)?s");
        for (String key : keys) {
            if (!key.startsWith(Events.THOUGHT_KEY_PREFIX) && !key.startsWith("mood.bmfstown.detail.")
                    && !key.startsWith("mood.bmfstown.unknown.")) continue;
            if (!zh.has(key) || !en.has(key)) {
                c.isTrue(false, "想法翻译缺失：" + key);
                continue;
            }
            String cn = zh.get(key).getAsString(), us = en.get(key).getAsString();
            c.eq(arg.matcher(cn).results().map(m -> m.group()).sorted().toList(),
                    arg.matcher(us).results().map(m -> m.group()).sorted().toList(), "参数不匹配：" + key);
            if (key.equals("mood.bmfstown.unknown.book")) continue; // 无书名时插入的名词，不是句子
            c.isTrue(cn.contains("他") && !cn.contains("我"), "中文想法需第三人称：" + key);
            c.isTrue(subject.matcher(us).find() && !first.matcher(us).find(), "英文想法需第三人称：" + key);
        }
        c.throwIfAny(h, "thoughtsUseThirdPerson");
    }

    /** 检查实际下发的对象译名，而不依赖服务端 JVM 使用哪种语言。 */
    private static void concrete(Checks c, Status.Thought t, String detail, String object) {
        var buf = io.netty.buffer.Unpooled.buffer();
        try {
            var packet = new MoodThought(t.day(), t.tone(), t.key(), t.marker(), t.arg());
            MoodThought.STREAM_CODEC.encode(buf, packet);
            var decoded = MoodThought.STREAM_CODEC.decode(buf);
            c.eq(packet, decoded, "想法网络往返");
            var content = ThoughtText.line(decoded.key(), decoded.arg()).getContents();
            c.isTrue(content instanceof TranslatableContents line
                    && line.getKey().equals("mood.bmfstown.detail." + detail)
                    && line.getArgs().length == 1 && line.getArgs()[0] instanceof Component name
                    && name.getContents() instanceof TranslatableContents label
                    && label.getKey().equals(object), detail + " 未带入实际对象：" + content);
        } finally {
            buf.release();
        }
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void thoughtSubjectsFollowActualPreferences(GameTestHelper h) {
        Checks c = new Checks();
        Resident r = spawnResident(h, new BlockPos(2, 1, 2));
        var l = h.getLevel();
        r.setCustomName(Component.literal("拥抱热风"));
        var status = r.getStatus();
        status.ensureGenerated(r, l);
        String orange = "bmfstown:color/minecraft/orange";
        String cod = "bmfstown:food/item/minecraft/cooked_cod";
        String clear = "bmfstown:weather/bmfstown/clear";
        var base = new net.minecraft.nbt.ListTag();
        for (String id : java.util.List.of(orange, cod, clear)) {
            var e = new net.minecraft.nbt.CompoundTag();
            e.putString("Id", id);
            e.putBoolean("Likes", !id.equals(clear));
            base.add(e);
        }
        var owner = new net.minecraft.nbt.CompoundTag();
        var state = new net.minecraft.nbt.CompoundTag();
        state.putInt("Version", 1);
        state.put("Base", base);
        owner.put("PreferenceState", state);
        r.getPrefs().preferenceState().load(owner, false);
        r.refreshPreferences(l);
        r.notePreference(orange);
        var a = status.thoughts().getLast();
        concrete(c, a, "color_liked", "preference.bmfstown.color.orange");
        c.eq(Status.TONE_POSITIVE, a.tone(), "喜欢橙色仍为正色");
        var fish = net.minecraft.world.item.Items.COOKED_COD.getDefaultInstance();
        var ids = FoodPreferenceIndex.get(l).consumed(fish);
        c.isTrue(ids.contains(cod), "真实食品索引缺熟鳕鱼");
        r.notePreferenceFood(ids, fish);
        var b = status.thoughts().getLast();
        concrete(c, b, "food", "item.minecraft.cooked_cod");
        c.eq(Status.TONE_POSITIVE, b.tone(), "喜欢熟鳕鱼仍为正色");
        r.notePreference(clear);
        var d = status.thoughts().getLast();
        concrete(c, d, "weather_disliked", "preference.bmfstown.weather.clear");
        c.eq(Status.TONE_NEGATIVE, d.tone(), "讨厌晴天仍为负色");
        r.notePreference(orange);
        r.notePreferenceFood(ids, fish);
        r.notePreference(clear);
        c.eq(53, status.mood(), "三类独立且当天不重复结算");
        c.eq(3, status.thoughts().size(), "重复命中不增加想法");
        status.loadFrom(status.save());
        c.eq(java.util.List.of(a, b, d), java.util.List.copyOf(status.thoughts()), "存读不丢对象、不重放");
        BmfTown.LOGGER.info("[ThoughtQA] color={} meal={} weather={} mood={}",
                a.arg(), b.arg(), d.arg(), status.mood());
        c.throwIfAny(h, "thoughtSubjectsFollowActualPreferences");
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 200)
    public static void thoughtSnapshotsResolveByIdentity(GameTestHelper h) {
        Checks c = new Checks();
        Resident r = spawnResident(h, new BlockPos(2, 1, 2));
        var other = spawnResident(h, new BlockPos(4, 1, 2));
        other.setCustomName(Component.literal("idle:42"));
        UUID id = other.getUUID();
        var l = h.getLevel();
        Events.happenWith(r, l, EventType.SOCIAL_PROGRESS, null,
                Events.Args.person("social_first", id, "idle:42"));
        Events.happenWith(r, l, EventType.RECEIVED_TEACHING, null,
                new Events.Args(null, "teaching:combat:idle:42", null, null, null,
                        com.bmf.bmfstown.entity.profile.SkillType.COMBAT,
                        java.util.List.of(Component.translatable("dialog.bmfstown.teach.learn.1")), id));
        var status = r.getStatus();
        status.loadFrom(status.save());
        var first = status.thoughts().getFirst();
        var lesson = status.thoughts().getLast();
        c.eq(id, first.person(), "伙伴身份持久化");
        other.setCustomName(Component.literal("新名"));
        other.setCustomName(Component.literal("book:再改名"));
        var names = com.bmf.bmfstown.chronicle.HistoryNames.get(l);
        String rendered = ThoughtText.presentArg(first, names::person);
        c.eq("book:再改名", rendered, "最新姓名");
        c.eq("teaching:combat:book:再改名", ThoughtText.presentArg(lesson, names::person), "技能不随姓名改变");
        c.eq("idle:42", first.arg(), "历史姓名快照不变");
        var content = ThoughtText.line(first.key(), rendered).getContents();
        c.isTrue(content instanceof TranslatableContents line && rendered.equals(line.getArgs()[0]),
                "姓名不能被误译为书名");
        var legacy = new Status.Thought(0, 1, first.key(), 0, "idle:42");
        c.eq("idle:42", ThoughtText.presentArg(legacy, names::person), "缺身份的旧档不猜人");
        var old = ThoughtText.line("mood.bmfstown.thought.reading", "idle:bad").getContents();
        c.isTrue(old instanceof TranslatableContents x && x.getKey().equals("mood.bmfstown.unknown.reading"),
                "畸形书名安全回退");
        for (String type : java.util.List.of("taught", "received_teaching", "reading", "learned",
                "skill_maxed", "skill_tier_up", "spar_lost", "spar_won", "social_first",
                "social_close", "social_friend", "social_progress", "social_reunion", "friend_loss")) {
            var empty = ThoughtText.line(Events.THOUGHT_KEY_PREFIX + type, null).getContents();
            c.isTrue(empty instanceof TranslatableContents x && x.getKey().equals("mood.bmfstown.unknown." + type),
                    "旧档缺参回退：" + type);
        }
        c.throwIfAny(h, "thoughtSnapshotsResolveByIdentity");
    }
}
