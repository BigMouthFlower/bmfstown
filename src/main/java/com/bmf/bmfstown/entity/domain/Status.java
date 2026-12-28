package com.bmf.bmfstown.entity.domain;

import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.WorkMode;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.entity.profile.PersonalityFormulas;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.SkillTiers;
import com.bmf.bmfstown.entity.profile.TraitType;
import com.bmf.bmfstown.entity.profile.WeatherPref;
import com.bmf.bmfstown.town.TownZone;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.JukeboxBlock;
import net.minecraft.world.phys.AABB;

import java.util.ArrayDeque;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 状态域：当下的生理/心理数值 + 心情结算引擎。
 *
 * <h2>六域重构（v0.8.2）</h2>
 * 原 MoodState 类名骗人——它装了心情引擎 + 偏好 + 特性 + 工人绑定四摊东西。
 * 重构后本类只保留真正的"状态"：hunger/mood 两个数值、心情事件结算、想法日志、
 * 结算/限流游标。偏好去了 {@link Prefs}，特性去了 {@link TraitState}，
 * 工人绑定去了 {@link JobState}。
 *
 * <h2>心情引擎职责边界</h2>
 * <ul>
 *   <li><b>本类管</b>：心情值的增减、事件限流、每日结算、想法日志、挨饿递增；</li>
 *   <li><b>本类不管</b>：心情的<b>输出</b>（效率乘数、罢工判断由 Resident 读
 *       {@link #mood} 自行决定）、想法的<b>显示</b>（客户端面板经网络包拿数据）。</li>
 * </ul>
 *
 * <h2>时间语义（v0.7 定稿，全部基于 dayTime）</h2>
 * "一天" = 主世界 {@code dayTime / 24000}；每个 NPC 有出生随机、落 NBT 的
 * {@link #settleOffset} 把结算零点摊开在全天，避免翻天瞬间扎堆卡顿。
 *
 * <h2>限流语义</h2>
 * <ul>
 *   <li>按天计数：吃喜（2 次）、动物/音乐（1 次）、残暴特性的实际近战击杀（上限可配）——每日结算清零；</li>
 *   <li>按 dayTime 间隔：挨饿（半天）、天气（半天且天气变了才触发）、
 *       生物厌恶（5 分钟，无日上限）、勇气遇敌（半天）；</li>
 *   <li>每日结算链：职业喜欢、好战无杀、勇气平安、社交扎堆/独处、
 *       住宅材质/颜色扫描——一天一次，各走 ±3 基准。</li>
 * </ul>
 *
 * <h2>性格轴（v0.14 多轴改版，决策 #44）</h2>
 * 旧 9 条离散词条替换为 10 条 0~100 连续轴（{@link PersonalityAxis}），
 * 公式统一在 {@link PersonalityFormulas}：轴值先算事件基准，再过心态乘区
 * （好事×(1+c)/坏事×(1−c)，可越过 ±3）。轴值落 NBT "Axes"。
 */
public final class Status {

    /** 饥饿上限，与玩家一致（20 点 = 10 个鸡腿）。 */
    public static final int MAX_HUNGER = 20;
    /** 心情上限。 */
    public static final int MAX_MOOD = 100;

    /** 想法日志容量：最多保留最近 30 条，新的把最老的挤掉（用户定稿）。 */
    private static final int MAX_THOUGHTS = 30;

    /** 感知扫描节拍（tick）：动物/唱片机/怪物/天气 5 秒一轮。 */
    private static final int SENSE_INTERVAL = 100;

    /** 动物触发距离（格）。 */
    private static final double ANIMAL_RANGE = 8.0D;

    /** 唱片机扫描距离（格）。 */
    private static final int JUKEBOX_RANGE = 8;

    /**
     * 生活化气泡的统一检测距离（格）：战士感慨、睡醒问候等"看见玩家/看见邻居"的场景。
     * 与嫉妒轴装备评价同口径（5 格），用户 2026-11-22 定：不再按事件区分距离。
     */
    private static final double GREET_RANGE = 5.0D;

    /** 敌对生物扫描距离（格）：生物厌恶与胆小共用。 */
    private static final double HOSTILE_RANGE = 16.0D;

    /** 爱热闹：身边镇民密度统计半径（格）。 */
    private static final double CROWD_RANGE = 16.0D;

    /**
     * 想法色调（客户端三色渲染用）：中性灰 / 正面绿 / 负面红。
     *
     * <p>必须声明在 {@link EventType} <b>之前</b>——枚举常量的构造参数引用它们是
     * "前向引用"，放在枚举体内会直接编译失败（v0.8 踩过的坑）。
     */
    public static final int TONE_NEUTRAL = 0;
    /** 色调：正面（绿系）。 */
    public static final int TONE_POSITIVE = 1;
    /** 色调：负面（红系）。 */
    public static final int TONE_NEGATIVE = 2;
    /** 色调：坏记忆（淡紫）——记忆专用色，与普通好坏分开（用户 2026-10-31 定稿）。 */
    public static final int TONE_MEMORY_BAD = 3;
    /** 色调：好记忆（淡青）——预留给将来的正面铭记（如纪念日）。 */
    public static final int TONE_MEMORY_GOOD = 4;
    /** 色调：知识（亮金）——学成一门书等"不影响心情但影响知识"的事件（#116 追记）。 */
    public static final int TONE_KNOWLEDGE = 5;

    /** 事件类型已提为顶层类 {@link EventType}（决策 #116），20 个旧事件仍沿用其写死 tone。 */

    /**
     * 一条想法日志。只存翻译 key、发生日、色调、标记与可选参数——不存数值
     * （客户端用 I18n 现译，语言可切换；arg 为书名等动态参数，可空）。
     */
    public record Thought(int day, int tone, String key, int marker, String arg, UUID person) {

        public Thought(int day, int tone, String key, int marker, String arg) {
            this(day, tone, key, marker, arg, null);
        }

        static final int MARK_NONE = 0;
        static final int MARK_PLUS = 1;
        static final int MARK_MINUS = 2;

        public Thought(int day, int tone, String key, int marker) {
            this(day, tone, key, marker, null); // 无参数想法的兼容构造
        }
    }

    /** 心情档位。 */
    public enum MoodTier {
        GREAT("great", "心情很好", "✨"),
        GOOD("good", "心情不错", "😊"),
        NORMAL("normal", "一般", ""),
        ANNOYED("annoyed", "有点烦", "💢"),
        ANGRY("angry", "很不高兴", "😠");

        private final String name;
        private final String zhName;
        private final String bubble;

        MoodTier(String name, String zhName, String bubble) {
            this.name = name;
            this.zhName = zhName;
            this.bubble = bubble;
        }

        public String zhName() {
            return this.zhName;
        }

        /** 语言文件 key。 */
        public String displayName() {
            return "mood.bmfstown." + this.name;
        }

        /** 头顶气泡用的字符，空字符串表示不显示。 */
        public String bubble() {
            return this.bubble;
        }
    }

    /** 凭数值判心情档（客户端面板显示要用：阈值只在这里写一份）。 */
    public static MoodTier moodTierOf(int mood) {
        if (mood >= 80) {
            return MoodTier.GREAT;
        }
        if (mood >= 60) {
            return MoodTier.GOOD;
        }
        if (mood >= 40) {
            return MoodTier.NORMAL;
        }
        if (mood >= 20) {
            return MoodTier.ANNOYED;
        }
        return MoodTier.ANGRY;
    }

    // ---- 当下数值 ----

    private final net.minecraft.world.food.FoodData nutrition = new net.minecraft.world.food.FoodData();
    private int regenerationTimer;
    private long lastWorkTick = Long.MIN_VALUE;
    private net.minecraft.core.BlockPos lastNavJumpTarget;
    private double lastNavJumpX,lastNavJumpY,lastNavJumpZ;

    /** Repeated path retries from the same take-off point are one obstacle attempt, not a new journey. */
    public boolean chargeJump(net.minecraft.core.BlockPos routeTarget,double x,double y,double z) {
        if(routeTarget==null) {lastNavJumpTarget=null;return true;}
        double dx=x-lastNavJumpX,dz=z-lastNavJumpZ;
        if(routeTarget.equals(lastNavJumpTarget) && Math.abs(y-lastNavJumpY)<.0625 && dx*dx+dz*dz<.0625)
            return false;
        lastNavJumpTarget=routeTarget.immutable();lastNavJumpX=x;lastNavJumpY=y;lastNavJumpZ=z;return true;
    }
    public net.minecraft.world.food.FoodData nutrition() { return nutrition; }
    public int advanceRegenTimer() { return ++regenerationTimer; }
    public void resetRegenTimer() { regenerationTimer=0; }
    public int claimWorkTicks(long now,int elapsed) {
        if(elapsed<=0 || lastWorkTick==now) return 0;
        long count=lastWorkTick==Long.MIN_VALUE?elapsed
                :now<lastWorkTick?1:Math.min((long)elapsed,now-lastWorkTick);
        lastWorkTick=now;
        return (int)count;
    }
    private int mood = Config.INITIAL_MOOD.get();
    // 短时可察觉证据，只有接受事件且实际结算负心情才写入。重开世界不感知旧事。
    private long lastMoodLoss = Long.MIN_VALUE;
    private static final int NOTICE_MOOD_LOSS_TICKS = 300;

    /**
     * 性格轴值（v0.14 多轴改版）：每条轴一个 0~100 的值，null = 尚未抽取
     * （出生懒生成 / 旧档迁移按用户拍板随机重抽）。持久化在 "Axes" int 数组。
     */
    private int[] axes = null;

    // ---- 心情结算游标 ----

    /** 各事件今天的已触发次数（限流计数器）。随每日结算清零。 */
    private final Map<EventType, Integer> eventCountToday = new EnumMap<>(EventType.class);

    /** 各事件上次触发的 dayTime（interval 限流游标，随事件触发覆写）。 */
    private final Map<EventType, Long> lastIntervalAt = new EnumMap<>(EventType.class);

    /** 今天已经累计的心情变动（每日 clamp 配额）。 */
    private int dailyDelta = 0;

    /** 上次结算发生在（私人零点制的）第几天；-1 = 从未结算。 */
    private int lastSettledDay = -1;

    /** 结算相位偏移：出生随机、落 NBT，与 lastSettledDay 成对存取。 */
    private int settleOffset = RandomSource.create().nextInt(24000);

    /** 上次成功进食是第几天——挨饿递增的基准。 */
    private int lastFedDay = -1;

    // 区块是否真的在跑以本人的服务端 AI 心跳为准，不按玩家数量或整镇做推断。
    private long lastSimulationTick = Long.MIN_VALUE;
    private long lastSimulationTime = Long.MIN_VALUE;
    private int pausedFoodDays;

    /** 上次在酒馆喝到饮品是第几游戏日——每日一杯闸门（决策 #64）。 */
    private long lastTavernDay = -1;
    private long lastPlazaDay = Long.MIN_VALUE;
    private long lastTeachDay = Long.MIN_VALUE;
    private long lastTaughtDay = Long.MIN_VALUE;
    private long lastSparDay = Long.MIN_VALUE;
    private long lastCampfireDay = Long.MIN_VALUE;
    private final java.util.Set<Long> visitedCampfires = new java.util.HashSet<>();

    /** 昨晚结算是否罚了缺觉分（供 tickDaily 的记忆进度衰减判定，每日重置）。 */
    private boolean sleptBadToday = false;

    /** 想法日志，队尾最新。 */
    private final ArrayDeque<Thought> thoughts = new ArrayDeque<>();

    // ---- 性格附加状态 ----

    /** 胆小：上次被怪物吓到是第几天。 */
    private int lastTimidScareDay = -1;

    /** 感知节拍累加器（不落档）。 */
    private int senseTimer = 0;

    /** 上次天气事件触发的 dayTime。 */
    private long lastWeatherAt = Long.MIN_VALUE;

    /** 上次天气事件记录的天气（变了才允许再触发）。 */
    private WeatherPref lastWeather = null;

    /** 睡眠结算：最后一次睡觉所处的夜序号。 */
    private int lastSleptNightK = Integer.MIN_VALUE;

    /** 睡眠结算：已惩罚到的夜序号（含）。 */
    private int lastChargedNightK = Integer.MIN_VALUE;

    // ==========================================================
    //  读
    // ==========================================================

    public int hunger() {
        return nutrition.getFoodLevel();
    }

    int baseMood() {
        return this.mood;
    }

    public int mood() {
        return this.mood;
    }

    void noteMoodLoss(long tick) {
        this.lastMoodLoss = tick;
    }

    public boolean hasRecentMoodLoss(long tick) {
        return lastMoodLoss != Long.MIN_VALUE && tick >= lastMoodLoss
                && tick - lastMoodLoss < NOTICE_MOOD_LOSS_TICKS;
    }

    /** 想法日志快照（旧的在前，新的在后）。客户端面板用。 */
    public ArrayDeque<Thought> thoughts() {
        return this.thoughts.clone();
    }

    /** 缺口：距离吃饱还差多少点。 */
    public int hungerMissing() {
        return MAX_HUNGER - hunger();
    }

    /** 能不能吃下某个营养值的食物而不浪费（核心规则：只吃吃了不溢出的）。 */
    public boolean canEatWithoutWaste(int nutrition) {
        return hunger() + nutrition <= MAX_HUNGER;
    }

    /** 心情分档。 */
    public MoodTier moodTier() {
        return moodTierOf(mood());
    }

    // ==========================================================
    //  性格轴（v0.14 多轴改版）
    // ==========================================================

    /**
     * 读一条轴的值。首次调用时懒生成（出生/旧档迁移 = 随机重抽，用户拍板）。
     * 调用方必须传服务端 level；事件入口都满足。
     */
    public int axis(Resident resident, ServerLevel level, PersonalityAxis axis) {
        if (!axis.isActive()) return PersonalityAxis.NEUTRAL;
        ensureAxes(resident);
        return com.bmf.bmfstown.entity.AdditionalTraits.effectiveAxis(resident,axis,this.axes[axis.ordinal()]);
    }

    /** 全轴快照（ResidentSnapshot 打包用；未生成返回 null）。 */
    public void clearRetiredAxes() {
        if (this.axes == null) return;
        this.axes[PersonalityAxis.CRUELTY.ordinal()] = PersonalityAxis.NEUTRAL;
        this.axes[PersonalityAxis.ENVY.ordinal()] = PersonalityAxis.NEUTRAL;
    }

    public int[] effectiveAxesView(Resident resident) {
        int[] view=axesView();
        if(view!=null) for(PersonalityAxis a:PersonalityAxis.values())
            if(a.isActive()) view[a.ordinal()]=com.bmf.bmfstown.entity.AdditionalTraits.effectiveAxis(resident,a,view[a.ordinal()]);
        return view;
    }

    public int[] axesView() {
        return this.axes == null ? null : this.axes.clone();
    }

    /** 调试/测试用：直接设轴值（钳制 0~100）；未生成时先随机补全。 */
    public void setAxis(PersonalityAxis axis, int value) {
        ensureAxesRaw();
        this.axes[axis.ordinal()] = PersonalityAxis.clampAxis(value);
    }

    private void ensureAxes(Resident resident) {
        if (this.axes == null) {
            this.axes = PersonalityAxis.rollAll(resident.getRandom());
        }
    }

    /** 无 RandomSource 场景（测试注入）的兜底生成。 */
    private void ensureAxesRaw() {
        if (this.axes == null) {
            this.axes = PersonalityAxis.rollAll(RandomSource.create());
        }
    }

    // ==========================================================
    //  写（调用方负责随后 resident.syncClient()；引擎内部已带）
    // ==========================================================

    public void setHunger(int value) {
        nutrition.setFoodLevel(Math.clamp(value, 0, MAX_HUNGER));
        nutrition.setSaturation(Math.clamp(nutrition.getSaturationLevel(), 0F, (float)hunger()));
    }

    public void setMood(int value) {
        this.mood = Math.max(0, Math.min(MAX_MOOD, value));
    }

    /**
     * 当前职业主技能的等级（1 起）——由技能经验实时推导，不单独存。
     * 旧 ResidentProfile.level() 的替代品。
     */
    public int level(Resident resident) {
        var skill = resident.getIdentity().profession().mainSkill();
        if (skill == null) {
            return 0;
        }
        return SkillTiers.levelOf(resident.getGrowth().activeXp(skill));
    }

    /** 称号。用于 UI 显示，不暴露数字。 */
    public String title(Resident resident) {
        int lv = level(resident);
        if (lv <= 0) {
            return "无";
        }
        if (lv <= 2) {
            return "新手";
        }
        if (lv <= 5) {
            return "熟练";
        }
        if (lv <= 8) {
            return "老手";
        }
        return "大师";
    }

    /** 称号的语言文件 key。UI 用这个取译文。 */
    public String titleKey(Resident resident) {
        int lv = level(resident);
        String suffix = lv <= 0 ? "none"
                : lv <= 2 ? "novice"
                : lv <= 5 ? "skilled"
                : lv <= 8 ? "veteran"
                : "master";
        return "title.bmfstown." + suffix;
    }

    // ==========================================================
    //  即时事件入口（Resident 的写入口调用）
    // ==========================================================

    /**
     * 成功进食了（不管是不是爱吃的）：刷新挨饿递增基准日。
     * 旧"贪吃"词条的进食加分已随多轴改版降级到喜好层（决策 #44，二期承接）。
     */
    @Occurrence(value="nutrition.fed", topic="nutrition.meal")
    public void noteFed(Resident resident, ServerLevel level) {
        ensureGenerated(resident, level);
        this.lastFedDay = currentDay(level);
        this.pausedFoodDays = 0;
    }

    /**
     * 挨饿：找不到可用的食物来源。间隔限流、记忆累计、气泡、紫色宣布
     * 全走声明表 {@link Events}；这里只算"挨饿天数递增 + 铭记罚分"的意图基准
     * 与三档文案 key（负值 = 受苦）。
     */
    @Occurrence("nutrition.starving")
    public void starving(Resident resident, ServerLevel level) {
        int today = currentDay(level);
        int daysHungry = this.lastFedDay < 0 ? 1 : Math.max(1, today - this.lastFedDay - this.pausedFoodDays);
        int base = Config.MOOD_STARVING.get();
        int delta;
        String key;
        if (daysHungry >= 3) {
            delta = base + 5;
            key = "starving_3";
        } else if (daysHungry == 2) {
            delta = base + 2;
            key = "starving_2";
        } else {
            delta = base;
            key = "starving_1";
        }
        // 铭记修正：身上有"挨饿"的永久记忆，旧病复发额外更痛（用户定稿 +10）
        if (resident.getMemoryState().hasFirmMemory(MemoryState.TYPE_STARVING)) {
            delta += Config.MOOD_MEMORY_PENALTY.get();
        }
        Events.happen(resident, level, EventType.STARVING, (double) (-delta), key, null);
    }

    /**
     * 对冲型事件的"值得发生"判定（用户 2026-11-24 定）：<b>心情实得为 0 就整条事件不发生</b>。
     *
     * <p>只判 {@code base == 0} 不够：例如勇气临界值附近的幅度经四舍五入仍是 0，
     * 不应写成空想法。这里按<b>含心态乘区的最终整数</b>判定，与 {@link Events} 同一算式。
     */
    private boolean moodMatters(Resident resident, ServerLevel level, double base) {
        if (base == 0) {
            return false;
        }
        int hope = Config.MOOD_HOPE_APPLY.get()
                ? this.axis(resident, level, PersonalityAxis.HOPE)
                : PersonalityAxis.NEUTRAL;
        return PersonalityFormulas.resolve(hope, base) != 0;
    }

    /** 已确认死亡；自己造成的死亡也可感知，死者本人除外。 */
    @Occurrence(value="perception.death", topic="life.death")
    public void noteDeathNearby(Resident resident, ServerLevel level, net.minecraft.world.entity.Entity subject) {
        if (resident.getTraitState().hasTrait(TraitType.CRUEL)
                && moodMatters(resident, level, Config.MOOD_TRAIT_VALUE.get())) {
            Events.happenWith(resident, level, EventType.DEATH_NEARBY, null, ThoughtText.entity(subject));
        }
    }

    /** 实际爆炸（烟花伤害不走爆炸结算回调），与死亡共享残暴额度。 */
    @Occurrence("perception.explosion")
    public void noteExplosionNearby(Resident resident, ServerLevel level) {
        if (resident.getTraitState().hasTrait(TraitType.CRUEL)
                && moodMatters(resident, level, Config.MOOD_TRAIT_VALUE.get())) {
            Events.happenWith(resident, level, EventType.EXPLOSION_NEARBY, null, Events.Args.NONE);
        }
    }

    @Occurrence("perception.birth")
    public void noteBirthNearby(Resident resident, ServerLevel level, net.minecraft.world.entity.Entity subject) {
        if (resident.getTraitState().hasTrait(TraitType.MERCIFUL)
                && moodMatters(resident, level, Config.MOOD_TRAIT_VALUE.get())) {
            Events.happenWith(resident, level, EventType.BIRTH_NEARBY, null, ThoughtText.entity(subject));
        }
    }

    // ==========================================================
    //  每日结算（Resident.customServerAiStep 每 tick 调，内部自挡）
    // ==========================================================

    /**
     * 回到模拟距离只对齐跨过的日界，不为缺席时间伪造吃饭、睡眠或任何结算。
     * 绝对生日与寿命不动；下次实际的个人日界才再判断寿终。连续模拟时跳夜
     * 仍按原逻辑执行。返回漏掉的日照刻，用于保留暂停前已经走过的挨饿宽限。
     */
    public long beginSimulationStep(Resident resident, ServerLevel level) {
        long tick = level.getGameTime();
        long previousTick = lastSimulationTick;
        long previousTime = lastSimulationTime;
        long now = level.getDayTime();
        lastSimulationTick = tick;
        lastSimulationTime = now;
        boolean legacy = previousTick == Long.MIN_VALUE;
        if (!legacy && tick >= previousTick && tick - previousTick <= 1L) return 0L;

        int today = (int) ((now + settleOffset) / 24000L);
        // 旧档没有心跳，只有已结算且跨过个人日界时才保守消除积压。
        if (legacy && (lastSettledDay < 0 || today <= lastSettledDay)) return 0L;
        if (lastSettledDay >= 0 && today != lastSettledDay) {
            lastSettledDay = today;
            eventCountToday.clear();
            dailyDelta = 0;
            sleptBadToday = false;
        }
        long skippedDays = legacy ? 0L : now / 24000L - previousTime / 24000L;
        if (legacy || skippedDays > 0L) {
            // 只移动结算游标，不能伪造 lastSleptNightK 或 lastFedDay。
            lastChargedNightK = com.bmf.bmfstown.entity.WarriorDuty.local(resident)
                    ? com.bmf.bmfstown.entity.WarriorDuty.period(now, resident.sleepWindow()[1])
                    : (int) Math.floorDiv(now, 24000L) - 1;
            if (lastFedDay >= 0) {
                int elapsed = Math.max(0, currentDay(level) - lastFedDay);
                pausedFoodDays = legacy ? elapsed
                        : (int) Math.min(elapsed, pausedFoodDays + skippedDays);
            }
        }
        return legacy || now <= previousTime ? 0L : now - previousTime - 1L;
    }

    /**
     * 每 tick 的换天检查 + 一天一次的结算。
     * 每 tick 开销只有一次除法加一次比较。
     */
    public void tickDaily(Resident resident, ServerLevel level) {
        int today = (int) ((level.getDayTime() + this.settleOffset) / 24000L);
        if (today == this.lastSettledDay) {
            return;
        }
        this.lastSettledDay = today;
        this.eventCountToday.clear();
        this.dailyDelta = 0; // 每日限幅配额的零点（漏了它配额只减不增，心情会冻死）
        ensureGenerated(resident, level);

        settleProfession(resident, level);
        settleCourageSafe(resident, level);
        settleSocial(resident, level);
        settleHomeMaterials(resident, level);
        if (!resident.getIdentity().isForeignVisitor()) {
            settleSleep(resident, level);
        }
        settleMemory(resident, level);
        resident.getMemoryState().dailyDecay(); // 印象每日衰减：归零即遗忘（v0.9.2 接上钩子）
        resident.getMemoryState().expireStoryTopics(com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(level), level.getGameTime());
        settleOldAge(resident, level);          // 寿终：放在最后，别打断上面任何结算
    }

    /**
     * 寿终：年龄到了寿命那天走。<b>整个 mod 唯一的自然死因。</b>
     *
     * <h2>为什么走 hurt 而不是 setHealth(0) 或 discard()</h2>
     * 走 {@code hurt} 才能通过原版死亡确认入口——{@code WarriorCombatHandler}
     * 的击杀入账、{@code PersonalityEventHandler.onLivingDeath} 的死者名册
     * 全都挂在那上面。直接 {@code discard()} 会让"他死了但名册里没有他"，
     * 那块碑就永远立不起来。
     *
     * <p>用 {@code genericKill} 作为伤害源是为了让死因可判（{@code msgId}），
     * 与 {@code /kill} 同源——已知误差：玩家用 {@code /kill} 杀的居民会被记成老死。
     * 这个误差可以接受（后台命令不是玩法路径），而且比"另造一个伤害类型"便宜得多。
     *
     * <h2>为什么在这里而不是实体 tick</h2>
     * 每日结算天然一天只跑一次，寿命判定本来就是"天"粒度的；
     * 挂在实体 tick 里等于每 tick 判一次同样的东西。
     */
    @Occurrence(value="life.oldAge", topic="life.death")
    private void settleOldAge(Resident resident, ServerLevel level) {
        var identity = resident.getIdentity();
        // 外镇访客与本地镇民使用同一年龄寿命档案：来访者在场由实体日结算，
        // 经 ForeignVisits.onGuestDeath 一次回写档案、人口与接替；在家归档人物由 ForeignLife.advance 结算。
        long deathDay = identity.deathDay();
        if (deathDay == com.bmf.bmfstown.entity.domain.AgingRolls.UNKNOWN_DAY) {
            return; // 老档还没生成（ensureGenerated 在上面已经补过，正常不会走到）
        }
        long today = com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(level);
        if (today < deathDay || resident.isDeadOrDying()) {
            return;
        }
        resident.hurt(level.damageSources().genericKill(), Float.MAX_VALUE);
    }

    /** 当前职业符合有效偏好时入账。 */
    private void settleProfession(Resident resident, ServerLevel level) {
        ProfessionType current = resident.getIdentity().profession();
        if (current == null || current == ProfessionType.NONE) {
            return;
        }
        resident.notePreference(com.bmf.bmfstown.preference.PreferenceContent.professionMatch(current));
    }

    /** 勇气轴——一整天没被怪物吓过 → 正面（仅轴值<35 生效：能被吓到的人，悬着的心才会放下）。 */
    @Occurrence(value="perception.safeDay", topic="perception.danger")
    private void settleCourageSafe(Resident resident, ServerLevel level) {
        double base = PersonalityFormulas.safeBase(
                this.axis(resident, level, PersonalityAxis.COURAGE), Config.MOOD_TRAIT_VALUE.get());
        if (!moodMatters(resident, level, base)) {
            return; // 34 的 +0.086 舍成 0：不记一条"松了一大口气"
        }
        int since = this.lastTimidScareDay < 0
                ? Integer.MAX_VALUE : currentDay(level) - this.lastTimidScareDay;
        if (since >= 1) {
            Events.happen(resident, level, EventType.TIMID_SAFE, base);
        }
    }

    /**
     * 社交轴——<b>按性格分派事件</b>（用户 2026-11-24 拍板）。
     *
     * <p>不是"同一个场景两极对冲"，而是各人只遇到自己在意的那种场景：
     * 爱扎堆的人（v&gt;60）在人多时才知道高兴；爱清静的人（v&lt;40）在独处时才知道自在。
     * 中间 40–60 的人两种都不触发。<b>两个方向都只给正面反馈</b>——
     * 旧版让爱清静的人在人多时扣心情，等于性格决定的长期惩罚，玩家无法干预。
     */
    @Occurrence("social.company")
    private void settleSocial(Resident resident, ServerLevel level) {
        int social = this.axis(resident, level, PersonalityAxis.SOCIAL);
        AABB box = resident.getBoundingBox().inflate(CROWD_RANGE);
        int others = 0;
        for (Resident r : level.getEntitiesOfClass(Resident.class, box)) {
            if (r != resident && r.isAlive()) {
                others++;
            }
        }
        if (others >= 2) {
            double base = PersonalityFormulas.crowdJoyBase(social, Config.MOOD_TRAIT_VALUE.get());
            if (moodMatters(resident, level, base)) {
                Events.happen(resident, level, EventType.SOCIAL_CROWD, base);
            }
        } else if (others == 0) {
            double base = PersonalityFormulas.lonelyJoyBase(social, Config.MOOD_TRAIT_VALUE.get());
            if (moodMatters(resident, level, base)) {
                Events.happen(resident, level, EventType.SOCIAL_LONELY, base);
            }
        }
    }

    /**
     * 结算 7：住宅区里的材质与颜色。扫描交给 HomeMaterialScanManager 摊派执行。
     */
    private void settleHomeMaterials(Resident resident, ServerLevel level) {
        TownZone zone = resident.housingZone();
        if (zone == null) {
            return;
        }
        com.bmf.bmfstown.entity.HomeMaterialScanManager.request(level, zone, resident, this);
    }

    /** 旧二元住宅偏好兼容入口；现行扫描按实际喜好 ID 结算，不应在其后再调用本方法。 */
    @Occurrence("legacy.home")
    public void applyHomeMaterialResult(Resident resident, ServerLevel level,
                                        boolean blockHit, boolean colorHit) {
        if (blockHit) {
            Events.happen(resident, level, EventType.BLOCK_LIKED);
        }
        if (colorHit) {
            Events.happen(resident, level, EventType.COLOR_LIKED);
        }
    }

    // ==========================================================
    //  睡眠结算
    // ==========================================================

    /** Changing back to ordinary nights must not charge for closed duty windows. */
    public void leaveWarriorDuty(long now) {
        lastChargedNightK = (int) Math.floorDiv(now, 24000L) - 1;
    }

    /** 夜序号：dayTime t 所属夜晚的编号。 */
    private static int nightIndex(long dayTime) {
        return (int) Math.floorDiv(dayTime - 12000L, 24000L);
    }

    /** 躺下睡觉的瞬间登记（Resident.lieDown 调用，不落当天心情账）。 */
    @Occurrence(value="sleep.rested", topic="sleep.night")
    public void noteSlept(Resident resident, ServerLevel level) {
        this.lastSleptNightK = com.bmf.bmfstown.entity.WarriorDuty.local(resident)
                ? com.bmf.bmfstown.entity.WarriorDuty.period(level.getDayTime(),resident.sleepWindow()[0]) : nightIndex(level.getDayTime());
    }

    /**
     * 结算 8：昨晚睡了吗。每个完整结束的夜检查一次，漏夜逐个叠加惩罚；
     * 本镇战士（巡逻 NONE / 站岗 / 跟随）一律免缺觉，但游标仍按班次睡眠窗口推进。
     */
    @Occurrence(value="sleep.nightBalance", topic="sleep.night")
    private void settleSleep(Resident resident, ServerLevel level) {
        int noSleep = Config.MOOD_NO_SLEEP.get();
        if (noSleep <= 0) {
            return;
        }
        long now = level.getDayTime();
        int kNow = nightIndex(now);
        boolean daytime = Math.floorMod(now, 24000L) < 12000L;
        int kLastComplete = daytime ? kNow : kNow - 1;
        boolean warrior = com.bmf.bmfstown.entity.WarriorDuty.local(resident);
        if (warrior) {
            int[] window = resident.sleepWindow();
            kNow = com.bmf.bmfstown.entity.WarriorDuty.period(now,window[0]);
            kLastComplete = com.bmf.bmfstown.entity.WarriorDuty.period(now,window[1]);
        }

        // 回拨保护（v0.9.3）：/time set 往回拨后夜序号游标会停在"未来"，
        // missed 恒为负 → 缺觉结算永久卡死（实测同挨饿）。重置到当前：
        // 视为"到昨晚为止都已结算"，不补发巨量扣分。
        if (this.lastChargedNightK != Integer.MIN_VALUE && this.lastChargedNightK > kLastComplete) {
            this.lastChargedNightK = kLastComplete;
        }
        if (this.lastSleptNightK != Integer.MIN_VALUE && this.lastSleptNightK > kNow) {
            this.lastSleptNightK = kNow;
        }
        if (this.lastSleptNightK == Integer.MIN_VALUE) {
            this.lastSleptNightK = kNow;
        }
        if (this.lastChargedNightK == Integer.MIN_VALUE) {
            this.lastChargedNightK = kLastComplete;
            return;
        }

        if (warrior || resident.getJobState().workMode() != WorkMode.NONE) {
            this.lastChargedNightK = kLastComplete;
            return;
        }

        int floor = Math.max(this.lastChargedNightK, this.lastSleptNightK);
        int missed = kLastComplete - floor;
        if (missed <= 0) {
            this.lastChargedNightK = Math.max(this.lastChargedNightK, kLastComplete);
            return;
        }
        this.lastChargedNightK = kLastComplete;
        // 铭记修正：身上有"缺觉"的永久记忆，又没睡好额外更痛（用户定稿 +10）
        int memoryPenalty = resident.getMemoryState()
                .hasFirmMemory(com.bmf.bmfstown.entity.domain.MemoryState.TYPE_SLEEPLESS)
                ? Config.MOOD_MEMORY_PENALTY.get() : 0;
        // 缺觉心情/想法/记忆累计/气泡全走声明表（绕过每日 clamp，见 NO_SLEEP 声明）
        Events.happen(resident, level, EventType.NO_SLEEP,
                (double) (-missed * noSleep - memoryPenalty));
        this.sleptBadToday = true; // 供 tickDaily 的记忆进度衰减判定用
    }

    /**
     * 铭记进度的每日结算（tickDaily 末尾）：挨饿/缺觉的累计都在各自
     * 事件点发生（挨饿=饱食度归零且不解决；缺觉=晨间罚分），这里只管
     * "收手了的日子"进度 -5 淡忘（归零清空；已固化的不受影响）。
     */
    private void settleMemory(Resident resident, ServerLevel level) {
        com.bmf.bmfstown.entity.domain.MemoryState memory = resident.getMemoryState();
        // 挨饿：过去一天内有过挨饿事件（事件点已累计过）就不衰减
        long lastStarvingAt = this.lastIntervalAt.getOrDefault(EventType.STARVING, Long.MIN_VALUE);
        if (lastStarvingAt == Long.MIN_VALUE
                || level.getDayTime() - lastStarvingAt >= 24000L) {
            memory.decayProgress(com.bmf.bmfstown.entity.domain.MemoryState.TYPE_STARVING,
                    Config.MEMORY_DECAY.get());
        }
        // 缺觉：昨晚结算没罚分（事件点没累计过）→ 衰减
        if (!this.sleptBadToday) {
            memory.decayProgress(com.bmf.bmfstown.entity.domain.MemoryState.TYPE_SLEEPLESS,
                    Config.MEMORY_DECAY.get());
        }
        this.sleptBadToday = false;
    }

    // ==========================================================
    //  感知扫描（每 100 tick 一轮的周边世界检查）
    // ==========================================================

    /** 每 tick 的感知节拍：内部数到 SENSE_INTERVAL 才真正扫一次。 */
    /** 个人相位偏移（出生随机、落 NBT）：全镇负载均衡共用的"个人节拍"——
     * 每日结算用它错峰，台词触发/将来的轮询系统同样读它，保证同一个
     * NPC 在所有系统里的错峰节拍一致。 */
    public int phaseOffset() {
        return this.settleOffset;
    }

    public void tickSenses(Resident resident, ServerLevel level) {
        if (++this.senseTimer < SENSE_INTERVAL) {
            return;
        }
        this.senseTimer = 0;
        ensureGenerated(resident, level);

        com.bmf.bmfstown.preference.PreferenceSenses.nearby(resident, level);
        senseHostiles(resident, level);
        senseWeather(resident, level);
        // 装备评价：有视线才感知，只产生对应台词。
        senseGear(resident, level);
        // 老滚 5 彩蛋：战士看见玩家 → "我以前也是个冒险家"
        senseKneeArrow(resident, level);
        // 职业线索（v0.10）：看见玩家携带特定物品 → 线索台词 → 解锁职业
        com.bmf.bmfstown.unlock.JobHints.sense(resident, level);
    }

    /**
     * 16 格内的敌对生物：生物厌恶（5 分钟一次）+ 胆小受惊（半天一次）。
     * 类过滤器用 Mob + Enemy 接口（Monster 会漏史莱姆/岩浆怪）。
     */
    @Occurrence(value="perception.hostiles", topic="perception.danger")
    private void senseHostiles(Resident resident, ServerLevel level) {
        AABB box = resident.getBoundingBox().inflate(HOSTILE_RANGE);
        List<Mob> hostiles = level.getEntitiesOfClass(Mob.class, box);
        Mob firstHostile = null;
        var pending = resident.pendingPreferences("nature");
        for (Mob m : hostiles) {
            if (!(m instanceof Enemy)) {
                continue;
            }
            if (!m.isAlive()) {
                continue;
            }
            if (firstHostile == null) firstHostile = m;
            if (!pending.isEmpty()) {
                var id = com.bmf.bmfstown.preference.PreferenceContent.id("hostile",
                        BuiltInRegistries.ENTITY_TYPE.getKey(m.getType()));
                if (pending.contains(id)) resident.notePreference(id);
            }
        }
        if (firstHostile == null) {
            return;
        }

        // 勇气轴·遇敌（用户定稿）：仅胆小（<35）才怕怪——基准 = −base·(35−v)/35，
        // v=0 封顶恐慌、v≥35 无感（中位以上也怕会吓到太多人）。间隔走声明表。
        double scareBase = PersonalityFormulas.scareBase(
                this.axis(resident, level, PersonalityAxis.COURAGE), Config.MOOD_TRAIT_VALUE.get());
        if (scareBase != 0) {
            if (Events.happen(resident, level, EventType.TIMID_SCARED, scareBase,
                    ThoughtText.label(firstHostile.getType().getDescription()))) {
                this.lastTimidScareDay = currentDay(level);
            }
        }
    }

    /** 天气变化：半天内最多一次，且天气变了才触发。 */
    @Occurrence("perception.weather")
    private void senseWeather(Resident resident, ServerLevel level) {
        WeatherPref current = WeatherPref.experiencedAt(level, resident.blockPosition());
        if (current == null) return;
        resident.notePreference(com.bmf.bmfstown.preference.PreferenceContent.own("weather",
                current.name().toLowerCase(java.util.Locale.ROOT)));
        long now = level.getDayTime();
        if (!elapsed(now, this.lastWeatherAt, Config.MOOD_WEATHER_INTERVAL.get())
                || current == this.lastWeather) {
            return;
        }
        this.lastWeatherAt = now;
        this.lastWeather = current;
        // v0.16.8：天气气泡随 WEATHER_NEUTRAL 声明执行，变体（晴/雨/雷）作为运行时参数传入
        if (!resident.dislikesPreference(com.bmf.bmfstown.preference.PreferenceContent.own("weather",
                current.name().toLowerCase(java.util.Locale.ROOT)))) {
            Events.happenWith(resident, level, EventType.WEATHER_NEUTRAL, null,
                    new Events.Args(null, ThoughtText.weather(current), current.name(), null, null));
        }
    }

    /**
     * 感知：视野内玩家身上的好装备（钻石/下界合金材质或任一附魔）。
     *
     * <p>和其它 senseXxx 一样，本类只做"什么时候触发"的判断与输入采集；
     * 触发之后改什么，全看声明表（{@code EventSpecs}）——心情走
     * 装备只产生 {@code GEAR_SEEN} 台词：普通称赞与攀比嘲讽互斥。
     * （{@code .bubble} + {@code .daily} + {@code .townCooldown}）。
     */
    @Occurrence(value="perception.gear", topic="perception.gear")
    private void senseGear(Resident resident, ServerLevel level) {
        double range = Config.AXIS_GEAR_RANGE.get();
        ItemStack hit = ItemStack.EMPTY;
        for (ServerPlayer player : level.getEntitiesOfClass(ServerPlayer.class,
                resident.getBoundingBox().inflate(range))) {
            if (!player.isAlive() || !resident.hasLineOfSight(player)) {
                continue;
            }
            ItemStack found = firstGoodGear(player);
            if (found != null) {
                hit = found;
                break;
            }
        }
        if (hit.isEmpty()) {
            return;
        }
        // 台词：走声明表，过闸后才轮到 DialogRegistry 选句、RULES 查投递策略
        Events.happenWith(resident, level, EventType.GEAR_SEEN, null,
                Events.Args.ofBubble(null, hit.getHoverName()));
    }

    /** 6 个槽位里第一件"好装备"；没有 = null。 */
    private static ItemStack firstGoodGear(ServerPlayer player) {
        for (EquipmentSlot slot : new EquipmentSlot[]{
                EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND,
                EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            ItemStack stack = player.getItemBySlot(slot);
            if (stack.isEmpty()) {
                continue;
            }
            String path = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
            if (path.contains("diamond") || path.contains("netherite")) {
                return stack;
            }
            if (stack.isEnchanted()) {
                return stack;
            }
        }
        return null;
    }

    /**
     * 老滚 5 彩蛋：战士看见 5 格内的玩家，就说"我以前也是个冒险家，直到膝盖中箭"。
     *
     * <p>不要求玩家中箭、也不看玩家装备——就是战士的常驻感慨。频次全在声明表
     * （{@code KNEE_ARROW}：个人每日 1 次 + 城镇冷却），本方法只做触发判断。
     * 台词本身带 {@code Resident::isWarrior} 条件，非战士即使误入也不会说。
     */
    @Occurrence("ambient.knee")
    private void senseKneeArrow(Resident resident, ServerLevel level) {
        if (!resident.isWarrior()) {
            return;
        }
        for (ServerPlayer player : level.getEntitiesOfClass(ServerPlayer.class,
                resident.getBoundingBox().inflate(GREET_RANGE))) {
            if (!player.isAlive() || !resident.hasLineOfSight(player)) {
                continue;
            }
            Events.happen(resident, level, EventType.KNEE_ARROW);
            return;
        }
    }

    // ==========================================================
    //  偏好懒生成（转发到 Prefs，顺带初始化自己的结算游标）
    // ==========================================================

    /**
     * 第一次用到时抽取偏好并标记已生成。
     * 为什么懒生成：偏好全存 Prefs 域 NBT，出生时生成与首次 tick 生成
     * 对玩家不可见，懒生成还能顺带兼容老存档（读档第一次 tick 补抽）。
     */
    public void ensureGenerated(Resident resident, ServerLevel level) {
        ensureAxes(resident); // 轴先行：抽"喜欢的职业"要按勇气轴过滤（胆小不喜战士）
        // 年龄与寿命（2026-11-28）：必须放在下面那个 early return <b>之前</b>。
        // prefs 一旦生成过就走 return，挂在 return 后面等于对老居民永不生效。
        // 幂等由 Identity.ensureAging 自己判（hasAging()），这里每天过一遍无害。
        //
        // 只在服务端抽：客户端也会调 ensureGenerated（面板渲染前），
        // 但客户端 RandomSource 与服务端不同源、两边各抽一次就分叉。
        // 客户端的 Identity 不落档（每帧重建），所以不会写坏档，但会显示错年龄。
        if (resident.getIdentity() != null) {
            // 返回 true = 这次才补上 ⇒ 必须推一次快照。
            // 不推的话客户端拿到的 ageYears 还是 -1，面板"年龄"那一行不画
            // （2026-11-28 用户实测："npc 的 UI 里面也是年龄什么的要啥啥没有"）。
            // 这里一天只可能命中一次（hasAging 幂等），代价可忽略。
            if (resident.getIdentity().ensureAging(
                    com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(level),
                    resident.getRandom())) {
                resident.syncClient();
            }
        }
        resident.refreshPreferences(level);
        if (resident.getPrefs().generated()) {
            reconcileLikedProfession(resident);
            return;
        }
        resident.getPrefs().markUnifiedGenerated();
        // 性格事件游标以"偏好生成那天"为初始值
        int today = currentDay(level);
        this.lastTimidScareDay = today;
    }

    /**
     * 胆小判定（用户定稿）：勇气轴低于还手/逃跑分界线（35）。
     */
    private boolean isCowardly(Resident resident) {
        return resident.axisValue(PersonalityAxis.COURAGE)
                < (int) PersonalityFormulas.COURAGE_SPLIT_LINE;
    }

    /**
     * 喜好职业对账（用户定稿 2026-11-08：胆小不喜战士）：
     * 旧档（旧规则抽的）/ GATTACA 继承来的"胆小却喜好战士"在此修正。
     * 抽取路径已被 cowardly 参数拦住，这里只兜存量矛盾；幂等——
     * 重摇后不再是战士，下次进来直接跳过。
     */
    private void reconcileLikedProfession(Resident resident) {
        if (isCowardly(resident)
                && resident.getPrefs().likedProfession() == ProfessionType.WARRIOR) {
            resident.getPrefs().rerollLikedProfession(resident.getRandom(), true);
        }
    }

    /**
     * 重摇偏好与性格轴（调试命令 /bmfstown reroll 用）。
     * lastTimidScareDay 重置到今天，语义是"今天刚出生"。
     */
    public void reroll(Resident resident, ServerLevel level) {
        this.axes = null;
        ensureAxes(resident); // 轴先行：重摇偏好要按新勇气轴过滤
        resident.getPrefs().markUnifiedGenerated();
        resident.getPrefs().preferenceState().resetChoices();
        resident.refreshPreferences(level);
        // 游标重置到今天，语义是"今天刚出生"
        int today = currentDay(level);
        this.lastTimidScareDay = today;
    }

    // ==========================================================
    //  心情施加（事件统一走 applyEventMood；applyRaw 是其底层直写）
    // ==========================================================

    /** 不带 clamp 的直接施加（applyEventMood 的底层）。 */
    private void applyRaw(Resident resident, int delta) {
        int oldMood = this.mood;
        int newMood = Math.max(0, Math.min(MAX_MOOD, oldMood + delta));
        if (newMood == oldMood) {
            return;
        }
        this.mood = newMood;
        resident.syncClient();
    }

    /**
     * 事件系统的统一心情施加（决策 #116）：{@code cap} 由声明解析而来，
     * {@code cap <= 0} = 不限幅、直加且不记账；否则走每日配额。返回<b>实际落账增量</b>
     * （供契约测试断言 clamp 截断；想法色调看意图方向，不看此返回值）。
     */
    int applyEventMood(Resident resident, int delta, int cap) {
        if (delta == 0) {
            return 0;
        }
        if (cap <= 0) {
            int before = this.mood;
            applyRaw(resident, delta);
            return this.mood - before;
        }
        int room = delta >= 0 ? cap - this.dailyDelta : -cap - this.dailyDelta;
        int actual = delta >= 0 ? Math.min(delta, Math.max(0, room))
                : Math.max(delta, Math.min(0, room));
        if (actual == 0) {
            return 0;
        }
        this.dailyDelta += actual;
        applyRaw(resident, actual);
        return actual;
    }

    /** 只预检当前日额度，最终扣次仍由 Events 在成功时处理。 */
    public boolean hasDailyRoom(EventType type) {
        return allowsDaily(type, EventSpecs.of(type).dailyLimit());
    }

    /** 每日触发上限：0 表示不限。 */
    boolean allowsDaily(EventType type, int limit) {
        if (limit <= 0) return true;
        var bucket = EventSpecs.of(type).dailyBucket();
        if (bucket == null) return this.eventCountToday.getOrDefault(type, 0) < limit;
        long used = 0;
        for (var member : bucket.members()) used += this.eventCountToday.getOrDefault(member, 0);
        return used < limit;
    }

    /**
     * dayTime 间隔限流：距该事件上次触发是否已过 {@code intervalTicks}；
     * {@code <= 0} = 不限恒放行。行为成功后才覆写游标。
     */
    boolean allowsInterval(EventType type, int intervalTicks, long dayTime) {
        return intervalTicks <= 0
                || elapsed(dayTime, this.lastIntervalAt.getOrDefault(type, Long.MIN_VALUE), intervalTicks);
    }

    void markEventTriggered(EventType type, int dailyLimit, int intervalTicks, long dayTime) {
        if (dailyLimit > 0) {
            this.eventCountToday.merge(type, 1, Integer::sum);
        }
        if (intervalTicks > 0) {
            this.lastIntervalAt.put(type, dayTime);
        }
    }

    /** 距 last 是否已过 interval（dayTime 口径；必须走这个 helper 防 long 溢出误判）。 */
    private static boolean elapsed(long now, long last, long interval) {
        // 回拨保护（v0.9.3）：/time set 把 dayTime 往回拨后，游标（last）会停在
        // "未来"，now - last 恒为负 → 节流永久卡死（实测：跳天不再触发挨饿/缺觉）。
        // 视为"节流重置"：放行一次，调用方会把游标覆写回当前时间。
        if (last == Long.MIN_VALUE || now < last) {
            return true;
        }
        return now - last >= interval;
    }

    /** 心态滤镜标记：乐观端 "+"（正面想法）/ 悲观端 "−"（负面想法）。 */
    int hopeMarker(Resident resident, ServerLevel level, int tone) {
        int hope = this.axis(resident, level, PersonalityAxis.HOPE);
        if (tone == TONE_POSITIVE && hope >= 61) {
            return Thought.MARK_PLUS;
        }
        if (tone == TONE_NEGATIVE && hope <= 39) {
            return Thought.MARK_MINUS;
        }
        return Thought.MARK_NONE;
    }

    /** 上次在酒馆喝到饮品是第几游戏日（每日一杯闸门读数）。 */
    public long lastTavernDay() {
        return this.lastTavernDay;
    }

    /** 标记"今天喝过了"（喝下那一口时落账）。 */
    public void setLastTavernDay(long day) {
        this.lastTavernDay = day;
    }

    public long lastPlazaDay() { return this.lastPlazaDay; }
    public void markPlazaVisit(long day) { this.lastPlazaDay = day; }
    public long lastTeachDay() { return this.lastTeachDay; }
    public void markTeach(long day) { this.lastTeachDay = day; }
    public long lastTaughtDay() { return this.lastTaughtDay; }
    public void markTaught(long day) { this.lastTaughtDay = day; }
    public long lastSparDay() { return this.lastSparDay; }
    public void markSpar(long day) { this.lastSparDay = day; }

    public boolean visitedCampfire(long day, BlockPos pos) {
        return this.lastCampfireDay == day && this.visitedCampfires.contains(pos.asLong());
    }

    public void markCampfire(long day, BlockPos pos) {
        if (this.lastCampfireDay != day) {
            this.lastCampfireDay = day;
            this.visitedCampfires.clear();
        }
        this.visitedCampfires.add(pos.asLong());
    }

    /**
     * 酒馆喝一杯（v0.16 决策 #64）：心情 +gain（默认 3，低于读书的 +5——
     * 读书攒学识有价值，喝酒是纯消遣）+ 少量饥饿回复 + 想法留痕。
     * 药水效果（反胃）由活动侧另加——这里只管状态与心情。
     */
    public void drankAtTavern(Resident resident, ServerLevel level, int moodGain, int foodGain) {
        drankAtTavern(resident, level, moodGain, foodGain, ItemStack.EMPTY);
    }

    @Occurrence(value="tavern.refreshment", topic="tavern.drink")
    public void drankAtTavern(Resident resident, ServerLevel level, int moodGain, int foodGain, ItemStack drink) {
        if (foodGain > 0) {
            setHunger(hunger()+foodGain);
        }
        Events.happen(resident, level, EventType.TAVERN, (double) moodGain, ThoughtText.item(drink));
    }

    /** 带参数的想法（如读书的种子）：客户端渲染时按协议现场生成书名填 %s。 */
    void addThought(ServerLevel level, int tone, String key, int marker, String arg, UUID person) {
        this.thoughts.addLast(new Thought(currentDay(level), tone, key, marker, arg, person));
        while (this.thoughts.size() > MAX_THOUGHTS) {
            this.thoughts.pollFirst();
        }
    }

    private static int currentDay(ServerLevel level) {
        return (int) (level.getDayTime() / 24000L);
    }

    // ==========================================================
    //  序列化（挂在 Resident 的 Domains 子标签下）
    // ==========================================================

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("Hunger", hunger());
        tag.putFloat("Saturation",nutrition.getSaturationLevel());
        tag.putFloat("Exhaustion",nutrition.getExhaustionLevel());
        tag.putInt("NutritionTimer",regenerationTimer);
        if(lastWorkTick!=Long.MIN_VALUE) tag.putLong("LastNutritionWork",lastWorkTick);
        tag.putInt("Mood", this.mood);
        tag.putInt("LastSettledDay", this.lastSettledDay);
        tag.putInt("SettleOffset", this.settleOffset);
        tag.putInt("LastFedDay", this.lastFedDay);
        if (lastSimulationTick != Long.MIN_VALUE) {
            tag.putLong("LastSimulationTick", lastSimulationTick);
            tag.putLong("LastSimulationTime", lastSimulationTime);
        }
        if (pausedFoodDays > 0) tag.putInt("PausedFoodDays", pausedFoodDays);
        tag.putInt("DailyDelta", this.dailyDelta);
        // 限流计数也要落档：不落的话读档即重置，"存读档刷心情"就成立了
        CompoundTag counterTag = new CompoundTag();
        for (Map.Entry<EventType, Integer> e : this.eventCountToday.entrySet()) {
            counterTag.putInt(e.getKey().name(), e.getValue());
        }
        if (!counterTag.isEmpty()) {
            tag.put("EventCounters", counterTag);
        }
        // interval 限流游标也落档（统一表；不落则读档即重置，"存读档刷限流"就成立）
        CompoundTag intervalTag = new CompoundTag();
        for (Map.Entry<EventType, Long> e : this.lastIntervalAt.entrySet()) {
            intervalTag.putLong(e.getKey().name(), e.getValue());
        }
        if (!intervalTag.isEmpty()) {
            tag.put("EventIntervals", intervalTag);
        }
        if (!this.thoughts.isEmpty()) {
            ListTag list = new ListTag();
            for (Thought t : this.thoughts) {
                CompoundTag tTag = new CompoundTag();
                tTag.putInt("Day", t.day());
                tTag.putInt("Tone", t.tone());
                tTag.putInt("Marker", t.marker());
                tTag.putString("Key", t.key());
                if (t.arg() != null) {
                    tTag.putString("Arg", t.arg());
                }
                if (t.person() != null) tTag.putUUID("Person", t.person());
                list.add(tTag);
            }
            tag.put("Thoughts", list);
        }
        tag.putLong("LastTavernDay", this.lastTavernDay);
        tag.putLong("LastPlazaDay", this.lastPlazaDay);
        tag.putLong("LastTeachDay", this.lastTeachDay);
        tag.putLong("LastTaughtDay", this.lastTaughtDay);
        tag.putLong("LastSparDay", this.lastSparDay);
        tag.putLong("LastCampfireDay", this.lastCampfireDay);
        tag.putLongArray("VisitedCampfires", this.visitedCampfires.stream().mapToLong(Long::longValue).toArray());
        tag.putInt("LastTimidScareDay", this.lastTimidScareDay);
        tag.putLong("LastWeatherAt", this.lastWeatherAt);
        if (this.lastWeather != null) {
            tag.putString("LastWeather", this.lastWeather.name());
        }
        tag.putInt("LastSleptNightK", this.lastSleptNightK);
        tag.putInt("SleepChargedNightK", this.lastChargedNightK);
        // 性格轴（v0.14）：不落档的话读档即重抽，"存读档洗性格"就成立了
        if (this.axes != null) {
            tag.putIntArray("Axes", this.axes.clone());
        }
        return tag;
    }

    /**
     * 从 NBT 读回。
     *
     * @param legacy true = 从旧版两个子标签读：游标/想法在 MoodState 子标签，
     *               hunger/mood 在 ResidentProfile 子标签（由 Resident 层拼好传入）
     */
    public static Status load(CompoundTag tag, CompoundTag legacyProfileTag, boolean legacy) {
        Status s = new Status();
        // Hunger/Mood：先读新格式键（六域 v0.9 起写入），读不到再回退 v0.8 老标签，
        // 最后兜底默认——⚠ v0.9.3 修复：此前只读 legacy 标签，新格式档永远
        // 读不到，导致每次重进世界饥饿回满/心情回初始（实测踩坑）
        s.setHunger(tag.contains("Hunger") ? tag.getInt("Hunger")
                : (legacyProfileTag != null && legacyProfileTag.contains("Hunger")
                        ? legacyProfileTag.getInt("Hunger") : MAX_HUNGER));
        float sat=tag.contains("Saturation")?tag.getFloat("Saturation"):5F;
        float ex=tag.getFloat("Exhaustion");
        s.nutrition.setSaturation(Float.isFinite(sat)?Math.clamp(sat,0F,(float)s.hunger()):0F);
        s.nutrition.setExhaustion(Float.isFinite(ex)?Math.clamp(ex,0F,40F):0F);
        s.regenerationTimer=Math.clamp(tag.getInt("NutritionTimer"),0,24000);
        if(tag.contains("LastNutritionWork",net.minecraft.nbt.Tag.TAG_LONG)) s.lastWorkTick=tag.getLong("LastNutritionWork");
        s.mood = tag.contains("Mood") ? tag.getInt("Mood")
                : (legacyProfileTag != null && legacyProfileTag.contains("Mood")
                        ? legacyProfileTag.getInt("Mood") : Config.INITIAL_MOOD.get());

        s.lastSettledDay = tag.contains("LastSettledDay") ? tag.getInt("LastSettledDay") : -1;
        // offset 与 lastSettledDay 成对读回——绝不能在读档时重随机（会重复结算 + 刷限流）
        s.settleOffset = tag.contains("SettleOffset")
                ? tag.getInt("SettleOffset") : RandomSource.create().nextInt(24000);
        s.lastFedDay = tag.contains("LastFedDay") ? tag.getInt("LastFedDay") : -1;
        if (tag.contains("LastSimulationTick", Tag.TAG_LONG) && tag.contains("LastSimulationTime", Tag.TAG_LONG)) {
            s.lastSimulationTick = tag.getLong("LastSimulationTick");
            s.lastSimulationTime = tag.getLong("LastSimulationTime");
        }
        s.pausedFoodDays = Math.max(0, tag.getInt("PausedFoodDays"));
        // 每日一杯闸门也要落档：不落的话读档即重置，"存读档多喝一杯"就成立了
        s.lastTavernDay = tag.contains("LastTavernDay") ? tag.getLong("LastTavernDay") : -1;
        s.lastPlazaDay = tag.contains("LastPlazaDay") ? tag.getLong("LastPlazaDay") : Long.MIN_VALUE;
        s.lastTeachDay = tag.contains("LastTeachDay") ? tag.getLong("LastTeachDay") : Long.MIN_VALUE;
        s.lastTaughtDay = tag.contains("LastTaughtDay") ? tag.getLong("LastTaughtDay") : Long.MIN_VALUE;
        s.lastSparDay = tag.contains("LastSparDay") ? tag.getLong("LastSparDay") : Long.MIN_VALUE;
        s.lastCampfireDay = tag.contains("LastCampfireDay") ? tag.getLong("LastCampfireDay") : Long.MIN_VALUE;
        for (long visited : tag.getLongArray("VisitedCampfires")) {
            s.visitedCampfires.add(visited);
        }
        s.dailyDelta = tag.contains("DailyDelta") ? tag.getInt("DailyDelta") : 0;
        s.eventCountToday.clear();
        if (tag.contains("EventCounters")) {
            CompoundTag counterTag = tag.getCompound("EventCounters");
            for (EventType type : EventType.values()) {
                if (counterTag.contains(type.name())) {
                    s.eventCountToday.put(type, Math.max(0, counterTag.getInt(type.name())));
                }
            }
        }
        s.lastIntervalAt.clear();
        if (tag.contains("EventIntervals")) {
            CompoundTag intervalTag = tag.getCompound("EventIntervals");
            for (EventType type : EventType.values()) {
                if (intervalTag.contains(type.name())) {
                    s.lastIntervalAt.put(type, intervalTag.getLong(type.name()));
                }
            }
        } else {
            // 老档迁移：v0.16.6 前挨饿/生物/遇敌游标是三个独立键
            if (tag.contains("LastStarvingAt")) {
                s.lastIntervalAt.put(EventType.STARVING, tag.getLong("LastStarvingAt"));
            }
            if (tag.contains("LastMobAt")) {
                s.lastIntervalAt.put(EventType.MOB_DISLIKED, tag.getLong("LastMobAt"));
            }
            if (tag.contains("LastTimidAt")) {
                s.lastIntervalAt.put(EventType.TIMID_SCARED, tag.getLong("LastTimidAt"));
            }
        }
        s.thoughts.clear();
        if (tag.contains("Thoughts")) {
            ListTag list = tag.getList("Thoughts", Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size(); i++) {
                CompoundTag tTag = list.getCompound(i);
                int tone = tTag.contains("Tone")
                        ? tTag.getInt("Tone")
                        : (tTag.getBoolean("Pos") ? TONE_POSITIVE : TONE_NEGATIVE);
                String arg = tTag.contains("Arg") ? tTag.getString("Arg") : null;
                s.thoughts.addLast(new Thought(tTag.getInt("Day"), tone,
                        tTag.getString("Key"), tTag.contains("Marker") ? tTag.getInt("Marker") : 0, arg,
                        tTag.hasUUID("Person") ? tTag.getUUID("Person") : null));
            }
            while (s.thoughts.size() > MAX_THOUGHTS) {
                s.thoughts.pollFirst();
            }
        }
        s.lastTimidScareDay = tag.contains("LastTimidScareDay") ? tag.getInt("LastTimidScareDay") : -1;
        s.lastWeatherAt = tag.contains("LastWeatherAt") ? tag.getLong("LastWeatherAt") : Long.MIN_VALUE;
        s.lastWeather = getEnum(tag, "LastWeather", WeatherPref.class, null);
        s.lastSleptNightK = tag.contains("LastSleptNightK") ? tag.getInt("LastSleptNightK") : Integer.MIN_VALUE;
        s.lastChargedNightK = tag.contains("SleepChargedNightK") ? tag.getInt("SleepChargedNightK") : Integer.MIN_VALUE;
        // 性格轴（v0.14）：新档读回；旧档无此键 → 保持 null，首个事件入口懒生成
        // 时随机重抽（用户拍板：迁移不做语义映射，随机重抽）
        s.axes = tag.contains("Axes") ? PersonalityAxis.fromStored(tag.getIntArray("Axes")) : null;
        return s;
    }

    /** 实例级读回（六域常规读档 / GATTACA 快照复原用）。 */
    public void loadFrom(CompoundTag tag) {
        loadFrom(load(tag, null, false));
    }

    /** 从另一个 Status 实例复制全部字段（老档迁移用）。 */
    public void loadFrom(Status other) {
        nutrition.setFoodLevel(other.hunger());
        nutrition.setSaturation(other.nutrition.getSaturationLevel());
        nutrition.setExhaustion(other.nutrition.getExhaustionLevel());
        regenerationTimer=other.regenerationTimer;
        lastWorkTick=other.lastWorkTick;
        this.mood = other.mood;
        this.lastMoodLoss = Long.MIN_VALUE;
        this.lastSettledDay = other.lastSettledDay;
        this.settleOffset = other.settleOffset;
        this.lastFedDay = other.lastFedDay;
        this.lastSimulationTick = other.lastSimulationTick;
        this.lastSimulationTime = other.lastSimulationTime;
        this.pausedFoodDays = other.pausedFoodDays;
        this.lastTavernDay = other.lastTavernDay;
        this.lastPlazaDay = other.lastPlazaDay;
        this.lastTeachDay = other.lastTeachDay;
        this.lastTaughtDay = other.lastTaughtDay;
        this.lastSparDay = other.lastSparDay;
        this.lastCampfireDay = other.lastCampfireDay;
        this.visitedCampfires.clear();
        this.visitedCampfires.addAll(other.visitedCampfires);
        this.dailyDelta = other.dailyDelta;
        this.eventCountToday.clear();
        this.eventCountToday.putAll(other.eventCountToday);
        this.lastIntervalAt.clear();
        this.lastIntervalAt.putAll(other.lastIntervalAt);
        this.thoughts.clear();
        this.thoughts.addAll(other.thoughts);
        this.lastTimidScareDay = other.lastTimidScareDay;
        this.lastWeatherAt = other.lastWeatherAt;
        this.lastWeather = other.lastWeather;
        this.lastSleptNightK = other.lastSleptNightK;
        this.lastChargedNightK = other.lastChargedNightK;
        this.axes = other.axes == null ? null : other.axes.clone();
    }

    private static <E extends Enum<E>> E getEnum(CompoundTag tag, String key,
            Class<E> type, E fallback) {
        if (!tag.contains(key)) {
            return fallback;
        }
        try {
            return Enum.valueOf(type, tag.getString(key));
        } catch (IllegalArgumentException ignored) {
            return fallback;
        }
    }
}
