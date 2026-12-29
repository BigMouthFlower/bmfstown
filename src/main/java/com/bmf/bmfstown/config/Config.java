package com.bmf.bmfstown.config;

import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * 模组配置（config/bmfstown-common.toml）。
 *
 * <h2>放什么、不放什么</h2>
 * <ul>
 *   <li><b>放</b>：玩法数值——镇民基础属性、饥饿/回血节奏、成长曲线、
 *       AI 行为参数。服主和玩家可能想调的东西。</li>
 *   <li><b>不放</b>：UI 布局坐标、渲染 alpha、网络协议常量、存档格式
 *       耦合值（背包 27 格、饥饿上限 20）。改这些只会改坏东西。</li>
 * </ul>
 *
 * <h2>取值时机</h2>
 * 常量字段（如 {@code Config.MAX_HEALTH.get()}）必须在配置加载后调用——
 * 实体属性注册、实体 tick 都发生在配置加载之后，可以放心用；
 * 不要在 mod 构造函数里读。
 *
 * <h2>默认值即"历史值"</h2>
 * 所有默认值都取自改配置化之前的硬编码值，行为无缝迁移。
 */
public final class Config {

    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

    public static final ModConfigSpec.IntValue FOREIGN_PERSONAL_DAYS = BUILDER
            .comment("Duration of independent visits, in game days").defineInRange("foreign.personalStayDays", 8, 1, Integer.MAX_VALUE);
    public static final ModConfigSpec.IntValue FOREIGN_CARAVAN_DAYS = BUILDER
            .comment("Duration of caravan visits, in game days").defineInRange("foreign.caravanStayDays", 3, 1, Integer.MAX_VALUE);
    public static final ModConfigSpec.BooleanValue FOREIGN_ALLOWED_HOSTILE = BUILDER
            .comment("允许敌对外镇派遣使者和来袭", "Allow hostile foreign envoys and raids")
            .define("foreign.allowedHostile", true);

    // ==========================================================
    //  镇民基础属性
    // ==========================================================

    /** 最大生命（半心 = 1 点）。 */
    public static final ModConfigSpec.DoubleValue MAX_HEALTH = BUILDER
            .comment("镇民的最大生命值", "Resident max health")
            .defineInRange("residentAttributes.maxHealth", 20.0D, 1.0D, 1024.0D);

    /** 基础移动速度（原版村民约 0.5）。 */
    public static final ModConfigSpec.DoubleValue MOVEMENT_SPEED = BUILDER
            .comment("镇民基础移动速度", "Resident base movement speed")
            .defineInRange("residentAttributes.movementSpeed", 0.5D, 0.05D, 4.0D);

    /** 感知范围（玩家交互、目标索敌距离）。 */
    public static final ModConfigSpec.DoubleValue FOLLOW_RANGE = BUILDER
            .comment("镇民感知范围（方块）", "Resident follow range in blocks")
            .defineInRange("residentAttributes.followRange", 32.0D, 4.0D, 256.0D);

    /** Common land gait baseline. */
    public static final ModConfigSpec.DoubleValue STROLL_SPEED = BUILDER
            .comment("镇民陆地步行基准（默认 0.6）；疾跑在同一基准上应用原版加成。","Resident land walking baseline (default 0.6); sprinting uses the vanilla modifier.")
            .defineInRange("residentAttributes.strollSpeed", 0.6D, 0.05D, 4.0D);

    // ==========================================================
    //  饥饿与进食
    // ==========================================================

    /** 单位有效工时的食物消耗度；原版动作分别结算。 */
    public static final ModConfigSpec.DoubleValue WORK_EXHAUSTION = BUILDER
            .comment("Exhaustion per tick of actual occupation work; does not apply to waiting or movement.")
            .defineInRange("hunger.workExhaustion", 0.0025D, 0D, 4D);

    /** Legacy config key retained; idle time no longer consumes nutrition. */
    @Deprecated
    public static final ModConfigSpec.IntValue HUNGER_TICKS_PER_POINT = BUILDER
            .comment("旧版本固定饥饿间隔：为兼容旧配置保留，已不生效。",
                    "Legacy passive hunger interval, retained for old configurations; no effect.")
            .defineInRange("hunger.ticksPerPoint", 1200, 20, 24000);

    /** 两口进食之间的最小间隔（tick）。 */
    public static final ModConfigSpec.IntValue EAT_COOLDOWN = BUILDER
            .comment("两次进食之间的最小间隔（tick）",
                    "Minimum interval between bites (ticks)")
            .defineInRange("hunger.eatCooldownTicks", 20, 0, 600);

    /** 饥饿 ≥ 此值才开始自然回血。 */
    public static final ModConfigSpec.IntValue REGEN_HUNGER_THRESHOLD = BUILDER
            .comment("饥饿值达到多少才开始自然回血",
                    "Hunger level required for natural regeneration")
            .defineInRange("hunger.regenThreshold", 18, 0, 20);

    /** 自然回血的间隔（tick）。 */
    public static final ModConfigSpec.IntValue REGEN_INTERVAL = BUILDER
            .comment("自然回血的间隔（tick）", "Natural regeneration interval (ticks)")
            .defineInRange("hunger.regenIntervalTicks", 80, 10, 24000);

    /** 每次自然回血量（点）。 */
    public static final ModConfigSpec.DoubleValue REGEN_AMOUNT = BUILDER
            .comment("每次自然回血量", "Health restored per regeneration tick")
            .defineInRange("hunger.regenAmount", 1.0D, 0.5D, 20.0D);

    public static final ModConfigSpec.IntValue HUNGER_STARVE_GRACE_TICKS = BUILDER
            .comment("挨饿宽限期（tick）：饱食度归零持续超过此时长才算挨饿（开始心情/记忆判定）。", "默认 1200 = 60 秒 = 一轮觅食的最坏超时上限——给正在觅食/进食/等 CD 的人留足解决时间；", "真正解决不了的人（被困/挑食/跟随战士/没有就餐区）60 秒后开始被判挨饿。",
                    "Grace period (ticks) after hunger reaches 0 before starvation is judged. Default 1200 = 60s = worst-case foraging round, giving hungry-but-solving residents time to eat.")
            .defineInRange("hunger.starveGraceTicks", 1200, 20, 24000);

    // ==========================================================
    //  成长与社交
    // ==========================================================

    /**
     * 旧版"等级"曲线的基数（{@code ResidentProfile.level()} 用）。
     *
     * <p><b>注意：这条不控制当前显示的技能段位。</b> 现在的段位是
     * {@code SkillTiers.XP_THRESHOLDS} 按累计经验<b>推导</b>出来的，
     * 阈值刻意不做成配置项——它是存档语义，改了会让老存档段位跳变
     * （详见 {@code SkillTiers} 类注释）。转职时旧等级会被清零，
     * 这个基数实际上只在旧档案迁移路径上还有意义。
     *
     * <p>想调节成长节奏，调产出侧（如 {@code warrior.xpPerKill}），不要动这里。
     */
    public static final ModConfigSpec.IntValue XP_PER_LEVEL_BASE = BUILDER
            .comment("旧版等级曲线的基数（不影响技能段位，段位阈值固定在代码里）",
                    "Base XP per level of the legacy level curve (does NOT affect skill tiers)")
            .defineInRange("growth.xpPerLevelBase", 100, 1, 100000);

    /** 出生时的心情（v0.8.1 由 100 改 50：出生只是"还行"，让玩家有经营空间）。 */
    public static final ModConfigSpec.IntValue INITIAL_MOOD = BUILDER
            .comment("镇民出生时的心情", "Initial mood of a new resident")
            .defineInRange("growth.initialMood", 50, 0, 100);

    // ==========================================================
    //  心情系统（v0.7）
    // ==========================================================

    /**
     * 每日结算的变动上限；<b>0 = 不限幅</b>（v0.8.1 默认关闭）。
     * 设为 5 即恢复"一天内所有慢变量加起来最多 ±5"的旧行为。
     */
    public static final ModConfigSpec.IntValue MOOD_DAILY_CLAMP = BUILDER
            .comment("每日结算时心情最多变动多少（正负皆计）；0 = 不限幅",
                    "Max mood change per day from daily settlement; 0 = uncapped")
            .defineInRange("mood.dailyClamp", 0, 0, 100);

    /**
     * 心态乘区（HOPE）总开关（决策 #116 第二批）：默认开 = 所有带心情的事件都按心态轴
     * 放大/缩小（乐观好事最多 +50%、悲观坏事最多放大 50%）；关 = 事件按声明基准直加。
     */
    public static final ModConfigSpec.BooleanValue MOOD_HOPE_APPLY = BUILDER
            .comment("心态轴（HOPE）是否对所有心情事件生效；关=按声明基准直加，不再乘心态系数",
                    "Whether the HOPE axis applies to all mood events; off = use raw declared values")
            .define("mood.hopeApply", true);

    /** 吃到爱吃的食物的心情增量。 */
    public static final ModConfigSpec.IntValue MOOD_EAT_FAVORED = BUILDER
            .comment("吃到爱吃的食物的心情增量", "Mood gain from eating a favored food")
            .defineInRange("mood.eatFavored", 3, 0, 100);

    /** 「吃到爱吃的」每天最多有效几次（之后吃了不记心情也不记想法）。 */
    public static final ModConfigSpec.IntValue MOOD_EAT_FAVORED_DAILY_LIMIT = BUILDER
            .comment("每天最多记几次「吃到爱吃的」（限流，防刷屏）",
                    "Daily cap for favored-food mood events")
            .defineInRange("mood.eatFavoredDailyLimit", 2, 1, 100);

    /** 挨饿（找不到食物）的心情减量基准。 */
    public static final ModConfigSpec.IntValue MOOD_STARVING = BUILDER
            .comment("挨饿的心情减量基准（按挨饿天数递增：1天=基准，2天=基准+2，3天起=基准+5）",
                    "Base mood loss from starving (scales with consecutive hungry days)")
            .defineInRange("mood.starving", 3, 0, 100);

    /** 挨饿事件每次有效间隔（半天 = 12000 dayTime）。 */
    public static final ModConfigSpec.IntValue MOOD_STARVING_INTERVAL = BUILDER
            .comment("挨饿心情事件的触发间隔（dayTime，12000 = 半天）",
                    "Interval between starving mood events (dayTime ticks; 12000 = half day)")
            .defineInRange("mood.starvingInterval", 12000, 100, 24000);

    /** 当前工作 = 喜欢的职业时，每日结算的心情增量。 */
    public static final ModConfigSpec.IntValue MOOD_JOB_LIKED = BUILDER
            .comment("每天结算时，正在做喜欢的工作的心情增量",
                    "Daily mood gain when working the liked profession")
            .defineInRange("mood.jobLiked", 3, 0, 100);

    // ---- v0.8 偏好扩展（建筑方块/动物/颜色/音乐/天气/生物） ----

    /** 住宅里有喜欢的建筑材质时的心情增量（每天 1 次）。 */
    public static final ModConfigSpec.IntValue MOOD_BLOCK_LIKED = BUILDER
            .comment("住宅里有喜欢的建筑材质时的心情增量（每天 1 次）",
                    "Daily mood gain when liked building material is present in the home")
            .defineInRange("mood.blockLiked", 3, 0, 100);

    /** 身边出现喜欢的动物时的心情增量（每天 1 次）。 */
    public static final ModConfigSpec.IntValue MOOD_ANIMAL_LIKED = BUILDER
            .comment("身边出现喜欢的动物时的心情增量（每天 1 次）",
                    "Daily mood gain when a liked animal is nearby")
            .defineInRange("mood.animalLiked", 3, 0, 100);

    /** 住宅里有喜欢的颜色方块时的心情增量（每天 1 次）。 */
    public static final ModConfigSpec.IntValue MOOD_COLOR_LIKED = BUILDER
            .comment("住宅里有喜欢的颜色方块时的心情增量（每天 1 次）",
                    "Daily mood gain when liked color blocks are present in the home")
            .defineInRange("mood.colorLiked", 3, 0, 100);

    /** 附近唱片机在放时的心情增量（每天 1 次）。 */
    public static final ModConfigSpec.IntValue MOOD_MUSIC_LIKED = BUILDER
            .comment("附近有唱片机在放时的心情增量（每天 1 次）",
                    "Daily mood gain when a jukebox is playing nearby")
            .defineInRange("mood.musicLiked", 3, 0, 100);

    /** 遇到讨厌的天气时的心情减量。 */
    public static final ModConfigSpec.IntValue MOOD_WEATHER_DISLIKED = BUILDER
            .comment("遇到讨厌的天气时的心情减量",
                    "Daily mood loss when exposed to disliked weather")
            .defineInRange("mood.weatherDisliked", 3, 0, 100);

    /** 天气事件的触发间隔（半天 = 12000 dayTime；天气与上次不同才触发）。 */
    public static final ModConfigSpec.IntValue MOOD_WEATHER_INTERVAL = BUILDER
            .comment("天气心情事件的触发间隔（dayTime，12000 = 半天）",
                    "Interval between weather mood events (dayTime ticks; 12000 = half day)")
            .defineInRange("mood.weatherInterval", 12000, 100, 24000);

    /** 讨厌的生物在附近时的心情减量。 */
    public static final ModConfigSpec.IntValue MOOD_MOB_DISLIKED = BUILDER
            .comment("讨厌的生物在附近出没时的心情减量",
                    "Mood loss when a disliked mob is nearby")
            .defineInRange("mood.mobDisliked", 3, 0, 100);

    /** 讨厌生物事件的触发间隔（5 分钟 = 6000 dayTime；无日上限，用户定稿）。 */
    public static final ModConfigSpec.IntValue MOOD_MOB_DISLIKED_INTERVAL = BUILDER
            .comment("讨厌生物心情事件的触发间隔（dayTime，6000 = 5 分钟；无日上限）",
                    "Interval between disliked-mob mood events (dayTime ticks; 6000 = 5 min; no daily cap)")
            .defineInRange("mood.mobDislikedInterval", 6000, 200, 24000);

    // ---- v0.8 性格标签 ----

    /** 性格与特性类事件的基础数值（心态乘区之前的基准，统一 ±3）。 */
    public static final ModConfigSpec.IntValue MOOD_TRAIT_VALUE = BUILDER
            .comment("性格与特性类事件的基础心情数值（统一 ±3；心态乘区在其后应用，可越过此值）",
                    "Base mood value for personality and trait events (unified ±3; the HOPE multiplier applies after and may exceed it)")
            .defineInRange("mood.traitValue", 3, 0, 100);

    /** 旧版近战心情日额，保留配置文件兼容；已无近战专属心情事件。 */
    public static final ModConfigSpec.IntValue MOOD_TRAIT_KILL_DAILY_LIMIT = BUILDER
            .comment("已退役，保留旧配置；残暴不再另计近战击杀心情",
                    "Legacy and unused: melee kills no longer grant separate cruel-trait mood.")
            .defineInRange("mood.traitKillDailyLimit", 2, 1, 100);

    /** 勇气轴：敌对生物在附近的负面想法触发间隔（dayTime）。 */
    public static final ModConfigSpec.IntValue MOOD_TRAIT_TIMID_INTERVAL = BUILDER
            .comment("勇气轴遇敌负面想法的触发间隔（dayTime，12000 = 半天）",
                    "Interval between hostile-seen negative thoughts for the courage axis (dayTime ticks)")
            .defineInRange("mood.traitTimidInterval", 12000, 100, 24000);

    // ---- v0.14 性格轴（决策 #44）----

    /** 旧版独立死亡额度，仅保留配置文件兼容。 */
    public static final ModConfigSpec.IntValue AXIS_DEATH_DAILY_LIMIT = BUILDER
            .comment("已退役：残暴的附近死亡和爆炸反应共用每天两次额度",
                    "Legacy and unused: cruelty shares two reactions daily across death and explosions.")
            .defineInRange("personality.deathDailyLimit", 5, 1, 100);

    /** 旧版独立爆炸额度，仅保留配置文件兼容。 */
    public static final ModConfigSpec.IntValue AXIS_EXPLOSION_DAILY_LIMIT = BUILDER
            .comment("已退役：残暴的附近死亡和爆炸反应共用每天两次额度（不含烟花）",
                    "Legacy and unused: cruelty shares two reactions daily across death and explosions (fireworks excluded).")
            .defineInRange("personality.explosionDailyLimit", 1, 1, 100);

    /** 旧版出生额度，仅保留配置文件兼容。 */
    public static final ModConfigSpec.IntValue AXIS_BIRTH_DAILY_LIMIT = BUILDER
            .comment("已退役：只有仁慈的附近幼体出生反应生效，每天两次",
                    "Legacy and unused: only mercy reacts to nearby births, twice daily.")
            .defineInRange("personality.birthDailyLimit", 2, 1, 100);

    /** 勇气轴：好战端战士锁敌半径的正向修正上限（格）。 */
    public static final ModConfigSpec.DoubleValue AXIS_AGGRO_BONUS = BUILDER
            .comment("勇气轴：锁敌半径正向修正上限（格，轴值 50→100 线性到满）",
                    "Courage axis: max positive aggro-radius correction in blocks (linear from value 50 to 100)")
            .defineInRange("personality.aggroBonusBlocks", 10.0D, 0.0D, 64.0D);

    /** 勇气轴：胆小端战士锁敌半径的负向修正上限（格）。 */
    public static final ModConfigSpec.DoubleValue AXIS_AGGRO_PENALTY = BUILDER
            .comment("勇气轴：锁敌半径负向修正上限（格，轴值 50→0 线性到满；实施时钳下限≥2 防跌破）",
                    "Courage axis: max negative aggro-radius correction in blocks (linear from value 50 to 0; clamped to min 2 at runtime)")
            .defineInRange("personality.aggroPenaltyBlocks", 5.0D, 0.0D, 32.0D);

    /** 勇气轴：逃跑触发距离上限（格，轴值 0 时最远）。 */
    public static final ModConfigSpec.DoubleValue AXIS_FLEE_MAX_DIST = BUILDER
            .comment("勇气轴：逃跑触发距离上限（格，轴值 0 时最远；轴值≥35 不逃跑）",
                    "Courage axis: max flee trigger distance in blocks (furthest at axis value 0; no fleeing at value >= 35)")
            .defineInRange("personality.fleeMaxDist", 8.0D, 0.0D, 32.0D);

    /** 勇气轴：胆小端攻击伤害的折损上限（百分比，轴值 0 时最多打七折）。 */
    public static final ModConfigSpec.IntValue AXIS_ATTACK_PENALTY_PERCENT = BUILDER
            .comment("勇气轴：胆小端攻击伤害折损上限（百分比，轴值 0 时最多 −30；中位以上不增伤）",
                    "Courage axis: max attack-damage penalty percent for the timid end (at value 0; no bonus above 50)")
            .defineInRange("personality.attackPenaltyPercent", 30, 0, 100);

    /** 坚韧轴：心情打折线/罢工线的极端位移幅度（心情点）。 */
    public static final ModConfigSpec.IntValue AXIS_GRIT_SHIFT = BUILDER
            .comment("坚韧轴：打折线/罢工线的极端位移幅度（心情点，坚韧高线下移更能扛，脆弱上移更容易崩）",
                    "Grit axis: extreme shift of the slow/strike mood thresholds in mood points")
            .defineInRange("personality.gritShift", 10, 0, 50);

    /** 专注轴：工作效率公式的修正段（百分比，±5 = 0.95~1.05）。 */
    public static final ModConfigSpec.IntValue AXIS_FOCUS_PERCENT = BUILDER
            .comment("专注轴：工作效率公式的修正段（百分比，±5 = ×0.95~×1.05，进逐段连乘并展示）",
                    "Focus axis: work-efficiency formula segment in percent (±5 => x0.95~x1.05)")
            .defineInRange("personality.focusPercent", 5, 0, 50);

    /** 晨夜轴：作息窗口的偏移上限（tick，两端对称）。 */
    public static final ModConfigSpec.IntValue AXIS_CHRONO_OFFSET = BUILDER
            .comment("晨夜轴：作息窗口偏移上限（tick，早鸟提前/夜猫子推迟，默认 ±1000）",
                    "Chrono axis: max schedule-window offset in ticks (early birds earlier, night owls later; default ±1000)")
            .defineInRange("personality.chronoOffsetTicks", 1000, 0, 6000);

    /** 专注轴：摸鱼概率上限（百分比，轴值 0 时每工作段最多四成概率开小差）。 */
    public static final ModConfigSpec.IntValue AXIS_GOOF_PERCENT = BUILDER
            .comment("专注轴：摸鱼概率上限（百分比，轴值 0 时最多；轴值≥40 不摸鱼；窗口=正常闲暇×1/3）",
                    "Focus axis: max goof-off chance percent per work segment (at axis value 0; disabled at value >= 40)")
            .defineInRange("personality.goofPercent", 40, 0, 100);

    /** 专注轴：摸鱼窗口下限（tick，短于正常闲暇）。 */
    public static final ModConfigSpec.IntValue AXIS_GOOF_SESSION_MIN = BUILDER
            .comment("专注轴：摸鱼窗口下限（tick，必须短于正常闲暇段）",
                    "Focus axis: minimum goof-off window in ticks (must be shorter than normal leisure)")
            .defineInRange("personality.goofSessionMin", 400, 100, 24000);

    /** 专注轴：摸鱼窗口上限（tick）。 */
    public static final ModConfigSpec.IntValue AXIS_GOOF_SESSION_MAX = BUILDER
            .comment("专注轴：摸鱼窗口上限（tick）",
                    "Focus axis: maximum goof-off window in ticks")
            .defineInRange("personality.goofSessionMax", 800, 100, 24000);

    /** 评判玩家装备的扫描距离（格）。 */
    public static final ModConfigSpec.DoubleValue AXIS_GEAR_RANGE = BUILDER
            .comment("评判玩家随身装备的扫描距离（格，需视线可达）",
                    "scan range in blocks for judging player equipment (line of sight required)")
            .defineInRange("personality.gearJudgeRange", 5.0D, 1.0D, 32.0D);

    /** 装备评判台词的全镇级冷却（dayTime）。 */
    public static final ModConfigSpec.IntValue AXIS_GEAR_TOWN_COOLDOWN = BUILDER
            .comment("装备评判台词的全镇级冷却（dayTime，6000 = 5 分钟）",
                    "town-wide cooldown for gear-judgement dialogue (dayTime ticks; 6000 = 5 min)")
            .defineInRange("personality.gearTownCooldown", 6000, 200, 24000);

    /**
     * 装备评判的每人每日上限（0 = 不限）。
     *
     * <p>与 {@link #AXIS_GEAR_TOWN_COOLDOWN} 是两把不同的闸门：这个是"每个人每天几次"，
     * 那个是"整个镇多久才能再发生一次"。
     */
    public static final ModConfigSpec.IntValue AXIS_GEAR_PERSONAL_DAILY = BUILDER
            .comment("每个居民每天最多评价玩家几次（0 = 不限）",
                    "max gear-judgement events per resident per day (0 = unlimited)")
            .defineInRange("personality.gearPersonalDaily", 1, 0, 100);

    /** 旧版装备心情惩罚额度，仅保留配置文件兼容。 */
    public static final ModConfigSpec.IntValue AXIS_GEAR_MOOD_DAILY_LIMIT = BUILDER
            .comment("已退役：攀比只影响装备评价台词，不再减少心情",
                    "Legacy and unused: the comparative trait changes equipment dialogue, not mood.")
            .defineInRange("personality.gearMoodDailyLimit", 1, 1, 100);

    /** 昨晚没睡的每日心情减量；连续没睡逐夜叠加、不封顶；0 = 关闭（v0.8.1）。 */
    public static final ModConfigSpec.IntValue MOOD_NO_SLEEP = BUILDER
            .comment("昨晚没睡的每日心情减量（连续没睡逐夜叠加不封顶；本镇战士豁免）；0 = 关闭",
                    "Daily mood loss for not sleeping (stacks per missed night, uncapped; local warriors exempt); 0 = disabled")
            .defineInRange("mood.noSleep", 3, 0, 100);

    public static final ModConfigSpec.IntValue MOOD_MEMORY_PENALTY = BUILDER
            .comment("已有同类永久记忆时，挨饿/缺觉心情事件的额外扣减（叠加在原减量上）",
                    "Extra mood loss for starving/sleep events when the matching firm memory exists")
            .defineInRange("mood.memoryPenalty", 10, 0, 100);

    /** 心情低于此值时干活效率打折。 */
    public static final ModConfigSpec.IntValue MOOD_SLOW_THRESHOLD = BUILDER
            .comment("心情低于此值时干活效率打折（0 = 关闭）",
                    "Work efficiency reduced when mood below this (0 = disabled)")
            .defineInRange("mood.slowThreshold", 40, 0, 100);

    /** 心情打折档的效率乘数（百分比）。 */
    public static final ModConfigSpec.IntValue MOOD_SLOW_MULTIPLIER_PERCENT = BUILDER
            .comment("心情打折档的效率乘数（百分比，70 = 70%）",
                    "Work efficiency multiplier (percent) in the slowed mood band")
            .defineInRange("mood.slowMultiplierPercent", 70, 1, 100);

    /** 心情低于此值时罢工（不干活，战斗不受影响）。 */
    public static final ModConfigSpec.IntValue MOOD_STRIKE_THRESHOLD = BUILDER
            .comment("心情低于此值时罢工（0 = 关闭；战士的战斗行为不受影响）",
                    "Strike (stop working) when mood below this (0 = disabled; combat unaffected)")
            .defineInRange("mood.strikeThreshold", 20, 0, 100);

    // ==========================================================
    //  镇民 AI
    // ==========================================================

    /** 领地逃逸检查频率（tick）。 */
    public static final ModConfigSpec.IntValue TOWN_CHECK_INTERVAL = BUILDER
            .comment("领地逃逸检查的频率（tick）", "Territory escape check interval (ticks)")
            .defineInRange("ai.townCheckIntervalTicks", 20, 1, 200);

    /** Legacy configuration; not a resident land gait. */
    public static final ModConfigSpec.DoubleValue RETURN_HOME_SPEED = BUILDER
            .comment("旧配置：保留非镇民单位的急行速度。镇民回镇和追击使用实际疾跑。","Legacy pace for non-resident mobs; residents use actual sprinting.")
            .defineInRange("ai.returnHomeSpeed", 1.15D, 0.05D, 4.0D);

    /** 觅食一次从箱子里拿几个食物。 */
    public static final ModConfigSpec.IntValue FORAGE_TAKE_COUNT = BUILDER
            .comment("觅食一次从箱子里拿几个食物", "How many food items a resident takes per foraging trip")
            .defineInRange("ai.forageTakeCount", 3, 1, 64);

    /** 找不到箱子/箱子空了后的重试间隔（tick）。 */
    public static final ModConfigSpec.IntValue FORAGE_RETRY_TICKS = BUILDER
            .comment("找不到可用的就餐箱后多久重试（tick）",
                    "Retry delay after failing to find a usable dining chest (ticks)")
            .defineInRange("ai.forageRetryTicks", 600, 20, 24000);

    // ==========================================================
    //  睡觉（住宅区）
    // ==========================================================

    /** 一天的哪个 tick 开始回家睡觉（12000 = 日落）。 */
    public static final ModConfigSpec.IntValue SLEEP_START_TIME = BUILDER
            .comment("开始回家睡觉的时刻（0~24000，12000 是日落）",
                    "Day time when residents start going home to sleep (12000 = sunset)")
            .defineInRange("sleep.startTime", 12000, 0, 23999);

    /**
     * 一天的哪个 tick 起床。
     *
     * <p>默认 24000（= 0 点）：玩家睡床后时间被推到当天边界，镇民与玩家同时醒，
     * 这样晨夜轴的"晚起"才看得见（夜猫子被推到次日 1000，玩家醒着能撞上）。
     * 设成 23000 则是日出前 1000t，但玩家通常还在睡，差异观察不到。
     */
    public static final ModConfigSpec.IntValue SLEEP_END_TIME = BUILDER
            .comment("起床的时刻（0~24000；24000 与玩家睡醒对齐，23000 是日出前）",
                    "Day time when residents wake up (24000 aligns with the player waking up; 23000 = just before sunrise)")
            .defineInRange("sleep.endTime", 24000, 1, 24000);

    /** 回家睡觉的走路速度。 */
    public static final ModConfigSpec.DoubleValue SLEEP_WALK_SPEED = BUILDER
            .comment("回家睡觉的走路速度", "Speed when walking home to sleep")
            .defineInRange("sleep.walkSpeed", 0.6D, 0.05D, 4.0D);

    /** 床扫描结果缓存时长（tick）。住宅内床的变化最多延迟这么久才被察觉。 */
    public static final ModConfigSpec.IntValue SLEEP_BED_CACHE_TICKS = BUILDER
            .comment("住宅内床位扫描结果的缓存时间（tick）",
                    "How long the bed list of a housing zone is cached (ticks)")
            .defineInRange("sleep.bedCacheTicks", 100, 1, 1200);

    /** 从出发到躺下允许的总时长（tick），超时就放弃本轮。 */
    public static final ModConfigSpec.IntValue SLEEP_TRAVEL_TIMEOUT_TICKS = BUILDER
            .comment("回家睡觉的总超时（tick），超时放弃本轮",
                    "Total timeout for walking home to sleep (ticks)")
            .defineInRange("sleep.travelTimeoutTicks", 1200, 20, 24000);

    /** 睡觉失败后的重试间隔（tick）。 */
    public static final ModConfigSpec.IntValue SLEEP_RETRY_TICKS = BUILDER
            .comment("睡觉失败后多久重试（tick）", "Retry delay after failing to sleep (ticks)")
            .defineInRange("sleep.retryTicks", 600, 20, 24000);

    /** "该不该睡了"的检查频率（tick）。 */
    public static final ModConfigSpec.IntValue SLEEP_CHECK_INTERVAL = BUILDER
            .comment("检查是否该睡觉的频率（tick）", "Sleep check interval (ticks)")
            .defineInRange("sleep.checkIntervalTicks", 100, 1, 1200);

    // ==========================================================
    //  战士工作（跟随 / 站岗）
    // ==========================================================

    /** 站岗时的活动半径（格）。战士只能在岗哨位置周围这么大范围里移动/索敌。 */
    public static final ModConfigSpec.IntValue WARRIOR_GUARD_RADIUS = BUILDER
            .comment("站岗活动半径（格）", "Guard post patrol radius (blocks)")
            .defineInRange("warrior.guardRadius", 10, 2, 64);

    /** Legacy configuration; not a resident land gait. */
    public static final ModConfigSpec.DoubleValue WARRIOR_FOLLOW_SPEED = BUILDER
            .comment("旧配置：保留非镇民单位的跟随速度。镇民追赶时使用实际疾跑。","Legacy follow pace for non-resident mobs; residents use actual sprinting.")
            .defineInRange("warrior.followSpeed", 1.3D, 0.05D, 4.0D);

    // 站岗巡逻移速已归入正常档（2026-11-27 用户拍板"站岗 0.6 也够了"），
    // warrior.guardSpeed 这个键<b>已删除</b>：调用点全改读 Speeds.normal()。
    // 不能"留键保兼容"——老玩家 toml 里写死 1.0，改默认值对他无效，
    // 结果就是"看得见、调了没反应"，比删键更糟（一个约束只放一处，坑54）。
    // 删键后旧 toml 里的孤儿条目 NeoForge 会忽略，不报错。

    public static final ModConfigSpec.IntValue WARRIOR_FOLLOW_START = BUILDER
            .comment("静候中的护卫超过此距离才开始跟随（格）", "Start escorting beyond this distance")
            .defineInRange("warrior.followStartDistance", 8, 2, 127);

    public static final ModConfigSpec.IntValue WARRIOR_FOLLOW_STOP = BUILDER
            .comment("行进中的护卫进入此距离后停留（格）", "Stop escorting within this distance")
            .defineInRange("warrior.followStopDistance", 4, 1, 126);

    /** 兼容原有配置键；保留存量 toml 的显式数值。 */
    public static final ModConfigSpec.IntValue WARRIOR_TELEPORT_DIST = BUILDER
            .comment("离跟随目标超过这个距离（格）时传送归队",
                    "Teleport back to the followed player beyond this distance (blocks)")
            .defineInRange("warrior.teleportDistance", 32, 4, 128);

    /** 战士的基础攻击力（属性注册早于配置加载，读取走 {@link #attackDamageOrDefault()}）。 */
    public static final ModConfigSpec.DoubleValue WARRIOR_ATTACK_DAMAGE = BUILDER
            .comment("战士的攻击力", "Warrior attack damage")
            .defineInRange("warrior.attackDamage", 3.0D, 0.5D, 40.0D);

    /** 是否把苦力怕纳入索敌。默认否——近战打苦力怕会触发自爆，得不偿失。 */
    public static final ModConfigSpec.BooleanValue WARRIOR_ATTACK_CREEPERS = BUILDER
            .comment("战士是否攻击苦力怕（近战打它容易触发自爆）",
                    "Whether warriors target creepers (meleeing them usually triggers the explosion)")
            .define("warrior.attackCreepers", false);

    /**
     * 居民之间是否互不推挤（默认开）。
     *
     * <p>2026-11-19 实测："每次取水/投桶必卡"的物理机制——居民在 1 格宽
     * 的围挡走廊（桶排与含水树叶之间）两头对撞，原版实体互推让双方原地
     * 顶死，跳不出去只能等楔死传送兜底。互不推挤后走廊单通；玩家与怪物
     * 照常推。副作用：拥挤时居民会重叠站位。关掉即恢复原版推挤行为。
     */
    public static final ModConfigSpec.BooleanValue RESIDENT_NO_PUSH = BUILDER
            .comment("居民之间互不推挤（修复 1 格宽走廊对撞互楔死；关掉恢复原版推挤）",
                    "Residents do not push each other (fixes pair-deadlock wedging in 1-block corridors)")
            .define("resident.noPush", true);

    /** 击杀敌人一次涨多少格斗经验。 */
    public static final ModConfigSpec.IntValue WARRIOR_XP_PER_KILL = BUILDER
            .comment("击杀敌人获得的格斗经验（v0.14 起全民入账，不只战士）",
                    "Combat xp per kill (all residents since v0.14, not just warriors)")
            .defineInRange("warrior.xpPerKill", 30, 0, 1000);

    /**
     * 战士出手距离（格，从自己碰撞箱边缘算起）。
     *
     * <p>原版 {@code Mob} 的默认出手距离是 {@code bbWidth * 2}，
     * 村民体型（宽 0.6）只有约 1.2 格——僵尸的移动速度、攻击冷却都不输他，
     * 结果就是双方贴脸互换伤害，战士打不出"先手击退"。
     *
     * <p>剑和斧在原版里<b>攻击距离完全相同</b>（它们只差伤害/攻速/横扫，
     * 距离由实体决定，不由武器决定），所以要拉开距离只能从实体这边调。
     */
    public static final ModConfigSpec.DoubleValue WARRIOR_ATTACK_REACH = BUILDER
            .comment("战士出手距离（格，从自身碰撞箱边缘算起）",
                    "Warrior attack reach in blocks, measured from its own hitbox edge")
            .defineInRange("warrior.attackReach", 2.5D, 1.0D, 6.0D);

    /** 《盾阵战术》的保护/拦截半径（格）：默认保护 5 格内友方。 */
    public static final ModConfigSpec.DoubleValue WARRIOR_SHIELD_FORMATION_RADIUS = BUILDER
            .comment("盾阵战术：保护友方并拦截敌对箭矢的作用半径（格）",
                    "Shield Formation: ally protection and hostile-arrow interception radius in blocks")
            .defineInRange("warrior.shieldFormationRadius", 5.0D, 1.0D, 32.0D);

    // 经验口径（定稿）：经验只来自工作成功的过程（如击杀 +30 格斗），
    // 不做"在岗时间挂机涨经验"——该设定已移除。

    // ==========================================================
    //  perk（工作页成长分支）
    // ==========================================================

    /** 主动 perk（坚盾/追猎/嘲讽）共用冷却（秒）。 */
    public static final ModConfigSpec.IntValue PERK_ACTIVE_COOLDOWN_SECONDS = BUILDER
            .comment("主动 perk（坚盾/追猎/嘲讽）的施放冷却（秒）",
                    "Shared cooldown of active perks in seconds")
            .defineInRange("perk.activeCooldownSeconds", 30, 1, 600);

    /** 坚盾友军半径（格）。 */
    public static final ModConfigSpec.DoubleValue PERK_BULWARK_RADIUS = BUILDER
            .comment("坚盾：友军抗性提升的作用半径（格）",
                    "Bulwark: ally resistance radius in blocks")
            .defineInRange("perk.bulwarkRadius", 5.0D, 1.0D, 64.0D);

    /** 坚盾持续时间（秒）。 */
    public static final ModConfigSpec.IntValue PERK_BULWARK_DURATION_SECONDS = BUILDER
            .comment("坚盾：抗性提升的持续时间（秒）",
                    "Bulwark: resistance duration in seconds")
            .defineInRange("perk.bulwarkDurationSeconds", 15, 1, 600);

    /** 追猎标记半径（格）。 */
    public static final ModConfigSpec.DoubleValue PERK_HUNT_RADIUS = BUILDER
            .comment("追猎：敌人发光标记的作用半径（格）",
                    "Hunt: enemy glowing radius in blocks")
            .defineInRange("perk.huntRadius", 20.0D, 1.0D, 128.0D);

    /** 追猎标记持续时间（秒）。 */
    public static final ModConfigSpec.IntValue PERK_HUNT_DURATION_SECONDS = BUILDER
            .comment("追猎：发光标记的持续时间（秒）",
                    "Hunt: glowing duration in seconds")
            .defineInRange("perk.huntDurationSeconds", 20, 1, 600);

    /** 嘲讽作用半径（格）。 */
    public static final ModConfigSpec.DoubleValue PERK_TAUNT_RADIUS = BUILDER
            .comment("嘲讽：强制索敌的作用半径（格）",
                    "Taunt: forced-targeting radius in blocks")
            .defineInRange("perk.tauntRadius", 10.0D, 1.0D, 64.0D);

    /** 嘲讽持续时间（秒）。 */
    public static final ModConfigSpec.IntValue PERK_TAUNT_DURATION_SECONDS = BUILDER
            .comment("嘲讽：强制敌军攻击自己的持续时间（秒）",
                    "Taunt: forced-targeting duration in seconds")
            .defineInRange("perk.tauntDurationSeconds", 10, 1, 600);

    /** 再生：自然回血量倍率（选了精通节点"再生"分支时）。 */
    public static final ModConfigSpec.DoubleValue PERK_REGEN_MULTIPLIER = BUILDER
            .comment("再生：自然回血量的倍率",
                    "Regeneration: multiplier applied to natural healing amount")
            .defineInRange("perk.regenMultiplier", 1.5D, 1.0D, 10.0D);

    /** 强壮：效率加成（百分点，选了精通节点"强壮"分支时）。 */
    public static final ModConfigSpec.IntValue PERK_STRONG_BONUS_PERCENT = BUILDER
            .comment("强壮：职业效率的固定加成（百分点，10 = 效率 +10%）",
                    "Strong: flat efficiency bonus in percentage points")
            .defineInRange("perk.strongBonusPercent", 10, 0, 100);

    /** 斩杀：可秒杀的目标生命阈值。 */
    public static final ModConfigSpec.DoubleValue PERK_EXECUTE_HEALTH_THRESHOLD = BUILDER
            .comment("斩杀：可触发秒杀的目标生命值上限",
                    "Execute: max target health eligible for instant kill")
            .defineInRange("perk.executeHealthThreshold", 50.0D, 1.0D, 1024.0D);

    /** 斩杀：触发概率（百分点）。 */
    public static final ModConfigSpec.IntValue PERK_EXECUTE_CHANCE_PERCENT = BUILDER
            .comment("斩杀：秒杀触发概率（百分点）",
                    "Execute: instant-kill chance in percentage points")
            .defineInRange("perk.executeChancePercent", 25, 0, 100);

    // ==========================================================
    //  工人（工坊合成，v0.8.1）
    // ==========================================================

    /** 每件合成的基础耗时（tick；再除以职业效率、乘工人效率 perk 的缩减）。 */
    public static final ModConfigSpec.IntValue CRAFT_TICKS_PER_ITEM = BUILDER
            .comment("工人每合成一件的基础耗时（tick，受熟练度/心情效率缩放）",
                    "Base ticks for the worker to craft one item (scaled by proficiency/mood efficiency)")
            .defineInRange("craft.ticksPerItem", 100, 10, 24000);

    /** 每件合成涨多少合成经验（用户定稿削弱：一批 3 件 = 15 点）。 */
    public static final ModConfigSpec.IntValue CRAFT_XP_PER_ITEM = BUILDER
            .comment("工人每合成一件获得的合成经验（一批 3 件 = 3 倍）",
                    "Crafting xp per item for the worker")
            .defineInRange("craft.xpPerCraft", 5, 0, 1000);

    // ==========================================================
    //  石匠（建材回收，v0.17 石匠线）
    // ==========================================================

    /**
     * 石匠拆一批建材的基础耗时（tick）。
     *
     * <p>比工人合成（默认 100）长——拆解是粗活，也要让"石匠上班时间"
     * 成为真正的成本（用户设计原话："在上班时间消耗时间去分解"）。
     *
     * <p>效率缩放与工人<b>逐项同源</b>（{@code WorkerGoal.craftTicks}）：
     * 熟练度段位 × 心情（坚韧轴位移阈值）× 专注段 × 特殊书 {@code CRAFT_SPEED}。
     * 因此 Lv1 生疏实际要 140/0.6 ≈ 233 tick，Lv10 传奇只要 140/1.5 ≈ 93 tick
     * ——用户 2026-11-25 问"效率受不受等级影响"，答案就在这里。
     */
    public static final ModConfigSpec.IntValue SALVAGE_TICKS_PER_BATCH = BUILDER
            .comment("石匠拆一批（凑整批）建材的基础耗时（tick，受熟练度/心情效率缩放）",
                    "Base ticks for the stonemason to salvage one batch of building materials")
            .defineInRange("salvage.ticksPerBatch", 140, 10, 24000);

    /**
     * 石匠每产出 1 份通货涨多少石工经验。
     *
     * <p>按"份"结算而不是按"件"：拆 64 个台阶（=32 份料）与拆 32 个楼梯
     * （=32 份料）工作量相当，经验也该相当——用件数结算会让台阶流不合理地肥。
     */
    public static final ModConfigSpec.IntValue SALVAGE_XP_PER_UNIT = BUILDER
            .comment("石匠每产出 1 份通货（石材/木材/碎沙）获得的石工经验",
                    "Masonry xp the stonemason gains per unit of salvaged material")
            .defineInRange("salvage.xpPerUnit", 1, 0, 100);

    /**
     * 镇内切石机是否自动从镇库存补料（v0.17 石匠线，2026-11-25 用户拍板开）。
     *
     * <p>关掉就退回纯原版行为：玩家必须自己把通货从箱子掏出来带在身上切。
     * 留这个开关是因为它动的是<b>原版菜单</b>（mixin），万一某个整合包里
     * 与别的切石机 mod 撞了，玩家/服主能一键关掉而不必卸 mod。
     */
    public static final ModConfigSpec.BooleanValue SALVAGE_STONECUTTER_AUTOFEED = BUILDER
            .comment("镇内切石机是否自动从镇登记容器的库存里补料（关闭=纯原版行为，需自己带货）",
                    "Whether stonecutters inside a town auto-draw material from the town's registered containers")
            .define("salvage.stonecutterAutoFeed", true);

    /** 炼金每一步涨多少经验（决策 #33 及其修订 2026-11-07：按生产链长结算——
     *  地狱疣/中间底药/主料/红石荧石/火药/龙息各算一步，收瓶入库时
     *  按 步数×每步经验 一次结清；步是整批劳动，不乘瓶数）。
     *  默认 10：一炉一步 10（2 步药水=20/批，5 步滞留强化=50/批）。 */
    public static final ModConfigSpec.IntValue CRAFT_XP_PER_BREW_STEP = BUILDER
            .comment("炼金术士每一步酿造获得的经验（按链长整批结算一次，不乘瓶数：地狱疣/中间底药/主料/修饰各一步）",
                    "Alchemist xp per brewing step (charged once per batch by chain length, not per bottle)")
            .defineInRange("craft.xpPerBrewStep", 10, 0, 1000);

    /** 开源 perk（传奇分支解锁）：每件产出 +1 的概率（百分比）。 */
    public static final ModConfigSpec.IntValue CRAFT_OPEN_SOURCE_PERCENT = BUILDER
            .comment("工人'开源'perk（Lv6 解锁）：每件产出 +1 的概率（百分比）",
                    "Worker 'Open Source' perk (unlocked at Lv6): chance for +1 output per craft (percent)")
            .defineInRange("craft.openSourcePercent", 10, 0, 100);

    /** 节流 perk（传奇分支解锁）：整次合成不消耗原料的概率（百分比）。 */
    public static final ModConfigSpec.IntValue CRAFT_THRIFT_PERCENT = BUILDER
            .comment("工人'节流'perk（传奇分支解锁）：整次合成不消耗原料的概率（百分比）",
                    "Worker 'Thrift' perk (legend branch): chance for a craft to consume no materials (percent)")
            .defineInRange("craft.thriftPercent", 10, 0, 100);

    /** 工人开工时刻（dayTime 0~24000；起床 23000 后留一段空闲，默认次日凌晨 2000）。 */
    public static final ModConfigSpec.IntValue CRAFT_WORK_START = BUILDER
            .comment("工人开工时刻（dayTime 0~24000；起床后要留一段空闲）",
                    "Day time when the worker starts working")
            .defineInRange("craft.workStartTick", 2000, 0, 23999);

    /** 工人收工时刻（默认 10000，日落前留一段空闲）。 */
    public static final ModConfigSpec.IntValue CRAFT_WORK_END = BUILDER
            .comment("工人收工时刻（dayTime 0~24000；睡觉前要留一段空闲）",
                    "Day time when the worker stops working")
            .defineInRange("craft.workEndTick", 10000, 1, 24000);

    // ==========================================================
    //  烟火工匠（v0.13，firework.*）
    // ==========================================================

    /** 烟火工匠每件（每次组装=一套）基础耗时（tick；与工人同构除以效率）。 */
    public static final ModConfigSpec.IntValue FIREWORK_TICKS_PER_ITEM = BUILDER
            .comment("烟火工匠每造一颗星/每组装一套烟花的基础耗时（tick，受熟练度/心情效率缩放）",
                    "Base ticks for the fireworksman per star or per rocket batch (scaled by efficiency)")
            .defineInRange("firework.ticksPerItem", 100, 10, 24000);

    /** 烟火经验：每件成品 +30（决策 #40 用户定稿，注册键 firework.xpPerItem）。 */
    public static final ModConfigSpec.IntValue FIREWORK_XP_PER_ITEM = BUILDER
            .comment("烟火工匠每件成品（每次组装 3 支为一件）获得的烟火制作经验",
                    "Firework crafting xp per finished item (one batch of 3 rockets)")
            .defineInRange("firework.xpPerItem", 30, 0, 1000);

    /** 烟火'惜色'perk：造星掷一次，命中该星染料（主色+渐变）全免消耗（百分比）。 */
    public static final ModConfigSpec.IntValue FIREWORK_DYE_THRIFT_PERCENT = BUILDER
            .comment("烟火工匠'惜色'perk：造星时整星染料免消耗的概率（百分比）",
                    "Fireworksman 'Dye Thrift' perk: chance per star for free dyes (percent)")
            .defineInRange("firework.dyeThriftPercent", 10, 0, 100);

    /** 烟火'惜辉'perk：造星掷一次，命中该星钻石+荧石全免消耗（百分比）。 */
    public static final ModConfigSpec.IntValue FIREWORK_MOD_THRIFT_PERCENT = BUILDER
            .comment("烟火工匠'惜辉'perk：造星时钻石与荧石免消耗的概率（百分比）",
                    "Fireworksman 'Spark Thrift' perk: chance per star for free diamond & glowstone (percent)")
            .defineInRange("firework.modThriftPercent", 20, 0, 100);

    /** '回响'perk：二段爆炸的延迟（tick）。 */
    public static final ModConfigSpec.IntValue FIREWORK_ECHO_DELAY = BUILDER
            .comment("'回响'perk：首爆后延迟多少 tick 再爆一次（伤害=第一次的一半）",
                    "'Echo' perk: delay in ticks before the second explosion (half damage)")
            .defineInRange("firework.echoDelayTicks", 10, 1, 200);

    // ---- v0.9.1 特性权重 ----

    /**
     * 特性抽取的权重覆盖表（条目格式 {@code "特性id:权重"}，如 {@code "gattaca:3"}）。
     *
     * <p><b>未列出的特性默认权重 1</b>——所以默认（空表）= 18 项有效特性等概率；
     * 将来词条扩到 50 条时，只想调谁就写谁，不用把全表搬进配置。
     * 权重 0 = 该特性禁用（永不抽出）；全部为 0 时兜底回等概率。
     */
    public static final ModConfigSpec.ConfigValue<java.util.List<? extends String>> TRAITS_WEIGHT_OVERRIDES =
            BUILDER.comment("特性抽取权重覆盖表，条目格式 \"特性id:权重\"（如 \"gattaca:3\"）",
                    "未列出的特性默认权重 1（默认空表 = 全部等概率）；权重 0 = 该特性禁用",
                    "Trait pick weight overrides, entries like \"gattaca:3\"",
                    "Unlisted traits default to weight 1 (empty list = uniform); weight 0 disables a trait")
            .defineList("traits.weightOverrides", java.util.List.of(),
                    o -> o instanceof String str && str.contains(":"));

    // ---- 台词（v0.9.1 表达层）----

    public static final ModConfigSpec.IntValue TOWN_SPEECH_LIMIT = BUILDER
            .comment("各城镇保留的最近发言条数；调低会淘汰较早记录，不影响现场听取范围",
                    "Recent lines retained per town; lowering this removes older entries, not live speech")
            .defineInRange("dialog.townHistoryLimit", 300, 30, 1000);

    public static final ModConfigSpec.IntValue DIALOG_EAT_COOLDOWN = BUILDER
            .comment("吃到爱吃的台词的冷却（秒）；一顿饭只说一次", "Cooldown of the 'tasty food' line (seconds)")
            .defineInRange("dialog.eatCooldownSeconds", 90, 5, 3600);

    public static final ModConfigSpec.IntValue DIALOG_WEATHER_COOLDOWN = BUILDER
            .comment("天气台词的冷却（秒）", "Cooldown of weather lines (seconds)")
            .defineInRange("dialog.weatherCooldownSeconds", 300, 30, 7200);

    public static final ModConfigSpec.IntValue DIALOG_STAGGER_TICKS = BUILDER
            .comment("天气变化后全镇台词的错峰窗口（tick）；每个镇民按个人相位延迟 0~该值 再说",
                    "Stagger window in ticks after a weather change")
            .defineInRange("dialog.staggerTicks", 600, 0, 24000);

    public static final ModConfigSpec.IntValue DIALOG_WEATHER_ONE_IN_N = BUILDER
            .comment("天气变化时只有 1/N 的镇民开口（按个人相位筛选），避免全员齐喊",
                    "Only 1 in N villagers speak on a weather change")
            .defineInRange("dialog.weatherOneInN", 3, 1, 20);

    // 已删：dialog.sufferCooldownSeconds（原受苦台词冷却，600 秒）。它给 STARVING/NO_SLEEP
    // 填的是 12000 tick，而这两条事件的真实周期分别是"饱食度轮询节流"和"每天一次结算"，
    // 表现层这道冷却要么与事件层重复、要么永远不生效（两层时钟还不同：dayTime 随入睡跳变，
    // gameTime 不跳）。频率一律回事件层：STARVING 用 interval，NO_SLEEP 用 daily(1)。

    // ---- 学者（v0.11 写书）----

    public static final ModConfigSpec.LongValue SCHOLAR_WRITE_TICKS = BUILDER
            .comment("写一本书的在岗基准时长（gameTime tick；90 现实分钟=108000）。 perk/解锁书 ×1.5，闲书 ×0.4。进度按实际写作 tick 累计，效率作乘数，/time 系命令完全影响不了",
                    "Base on-duty ticks to write one book (90 real minutes). Perk/unlock x1.5, idle x0.4. Progress accumulates only while actually writing")
            .defineInRange("scholar.writeTicks", 108000L, 1200L, 24000000L);

    public static final ModConfigSpec.LongValue SCHOLAR_COPY_TICKS = BUILDER
            .comment("抄一本书的在岗基准时长（gameTime tick；60 现实分钟=72000）",
                    "Base on-duty ticks to copy one book (60 real minutes)")
            .defineInRange("scholar.copyTicks", 72000L, 1200L, 24000000L);

    /** 成书经验（决策 #40：原硬编码 30 提配置，用户定稿削弱→加强——写书很慢，量该上来）。 */
    public static final ModConfigSpec.IntValue SCHOLAR_XP_PER_IDLE_BOOK = BUILDER
            .comment("学者写成一本闲书获得的主技能经验",
                    "Scholar main-skill xp for finishing an idle book")
            .defineInRange("scholar.xpPerIdleBook", 100, 0, 10000);

    public static final ModConfigSpec.IntValue SCHOLAR_XP_PER_SPECIAL_BOOK = BUILDER
            .comment("学者写成一本特殊书（perk 技能书/隐藏解锁书）获得的主技能经验；辩证法 perk 的对应职业双涨同用此值",
                    "Scholar main-skill xp for finishing a special book (perk/unlock); dialectics secondary gain uses the same value")
            .defineInRange("scholar.xpPerSpecialBook", 200, 0, 10000);

    public static final ModConfigSpec.IntValue SCHOLAR_PERK_BOOK_CHANCE = BUILDER
            .comment("写书命中特殊书（perk 池）的概率（%）；未命中写闲书。特殊书不放回：抽中即从该镇池子移除",
                    "Chance (%) that a written book is a special perk book (drawn without replacement)")
            .defineInRange("scholar.perkBookChance", 30, 0, 100);

    public static final ModConfigSpec.IntValue SCHOLAR_WORK_START = BUILDER
            .comment("学者开始写书的时刻（dayTime，0~24000）",
                    "Time the scholar starts writing (dayTime)")
            .defineInRange("scholar.workStart", 2000, 0, 23999);

    public static final ModConfigSpec.IntValue SCHOLAR_WORK_END = BUILDER
            .comment("学者停止写书的时刻（dayTime，0~24000）",
                    "Time the scholar stops writing (dayTime)")
            .defineInRange("scholar.workEnd", 10000, 1, 24000);

    public static final ModConfigSpec.IntValue SCHOLAR_DIVISION_BONUS = BUILDER
            .comment("分工 perk：写书效率加成（%）。代价：非学者职业经验永久锁涨（不限当前职业）",
                    "Division perk: writing speed bonus (%). Cost: all non-scholar skill xp locked permanently")
            .defineInRange("scholar.divisionBonusPercent", 20, 0, 200);

    // ---- 休闲（v0.10.3 闲暇活动：闲逛/图书馆看闲书，动态活动池）----

    public static final ModConfigSpec.IntValue LEISURE_SESSION_MIN = BUILDER
            .comment("单次休闲的最短时长（gameTime tick，默认 1200 = 游戏 1.2 小时）",
                    "Minimum leisure session length (gameTime ticks)")
            .defineInRange("leisure.sessionMinTicks", 1200, 100, 24000);

    public static final ModConfigSpec.IntValue LEISURE_SESSION_MAX = BUILDER
            .comment("单次休闲的最长时长（gameTime tick，默认 2400 = 游戏 2.4 小时）",
                    "Maximum leisure session length (gameTime ticks)")
            .defineInRange("leisure.sessionMaxTicks", 2400, 100, 24000);

    public static final ModConfigSpec.IntValue LEISURE_BREAK_MIN = BUILDER
            .comment("两段休闲之间的最短间隔（gameTime tick）",
                    "Minimum break between leisure sessions (gameTime ticks)")
            .defineInRange("leisure.breakMinTicks", 200, 0, 24000);

    public static final ModConfigSpec.IntValue LEISURE_BREAK_MAX = BUILDER
            .comment("两段休闲之间的最长间隔（gameTime tick）",
                    "Maximum break between leisure sessions (gameTime ticks)")
            .defineInRange("leisure.breakMaxTicks", 600, 0, 24000);

    /**
     * 闲逛段时长（与 {@code leisure.break*} 分开，2026-11-25 用户拍板
     * "闲逛的时间有点短"）。旧实现把闲逛长度和段间冷却共用 break 配置，
     * 导致闲逛只有 10~30 秒，比图书馆/酒馆都短一截。
     */
    public static final ModConfigSpec.IntValue LEISURE_WANDER_MIN = BUILDER
            .comment("闲逛一段的最短时长（gameTime tick，默认 1200 = 游戏 1.2 小时）",
                    "Minimum wander segment length (gameTime ticks)")
            .defineInRange("leisure.wanderMinTicks", 1200, 100, 24000);

    public static final ModConfigSpec.IntValue LEISURE_WANDER_MAX = BUILDER
            .comment("闲逛一段的最长时长（gameTime tick，默认 2400 = 游戏 2.4 小时）",
                    "Maximum wander segment length (gameTime ticks)")
            .defineInRange("leisure.wanderMaxTicks", 2400, 100, 24000);

    // 保留旧配置键。0 禁用，正值启用；各可用活动等概率。
    public static final ModConfigSpec.IntValue LEISURE_LIBRARY_CHANCE = BUILDER
            .comment("休闲时去图书馆：0 禁用，正值启用，参加等概率抽取",
                    "Library leisure: 0 disables, positive values enable one equal share")
            .defineInRange("leisure.libraryWeight", 50, 0, 100);

    public static final ModConfigSpec.IntValue LEISURE_WANDER_CHANCE = BUILDER
            .comment("休闲时开始普通闲逛段：0 禁用，正值启用，参加等概率抽取",
                    "Wandering segment: 0 disables, positive values enable one equal share")
            .defineInRange("leisure.wanderWeight", 30, 0, 100);

    public static final ModConfigSpec.BooleanValue LEISURE_CAMPFIRE_ENABLED = BUILDER
            .comment("允许围火参加闲暇等概率抽取", "Enable campfire rest in the equal leisure draw")
            .define("leisure.campfireEnabled", true);

    public static final ModConfigSpec.IntValue INGAME_ACQUAINTANCE_INVITE_RANGE = BUILDER
            .comment("闲暇邀约：发起时寻找熟人的范围（格），不改变面对面邀请及同行距离",
                    "Search radius in blocks for acquaintance invitations; does not change face-to-face distance")
            .defineInRange("leisure.acquaintanceInviteRange", 12, 4, 16);
    public static final ModConfigSpec.IntValue INGAME_FRIEND_INVITE_RANGE = BUILDER
            .comment("闲暇邀约：发起时寻找朋友的范围（格），不改变面对面邀请及同行距离",
                    "Search radius in blocks for friend invitations; does not change face-to-face distance")
            .defineInRange("leisure.friendInviteRange", 24, 16, 32);

    public static final ModConfigSpec.IntValue STABLE_HORSE_IRON = BUILDER
            .comment("友好商队每匹马所需铁锭，实际送达马厩后扣除", "Iron ingots per horse, collected on delivery")
            .defineInRange("stable.horseIron", 24, 1, 64);

    public static final ModConfigSpec.BooleanValue SPARRING_PREP_ENABLED = BUILDER
            .comment("广场切磋前预告；关闭仅跳过准备阶段，不停用切磋",
                    "Announce plaza sparring; disabling skips the preparation, not the bout")
            .define("plaza.sparPrepEnabled", true);
    public static final ModConfigSpec.IntValue SPARRING_PREP_SECONDS = BUILDER
            .comment("切磋预告时长（秒，每秒20游戏刻）", "Sparring preparation duration in seconds (20 ticks each)")
            .defineInRange("plaza.sparPrepSeconds", 7, 5, 8);
    public static final ModConfigSpec.BooleanValue SPARRING_CUES_ENABLED = BUILDER
            .comment("切磋预告期间，向身处本镇的玩家播放倒计时和开场音；不改变切磋和围观",
                    "Play countdown and start notes to players inside this town; does not change the bout or spectators")
            .define("plaza.sparCuesEnabled", true);
    public static final ModConfigSpec.IntValue SPARRING_AUDIENCE_RANGE = BUILDER
            .comment("切磋预告时寻找围观镇民的范围（格），不影响玩家听到提示音的范围",
                    "Radius in blocks to find resident spectators; independent of the player sound audience")
            .defineInRange("plaza.sparAudienceRange", 12, 4, 24);
    public static final ModConfigSpec.IntValue SPARRING_AUDIENCE_LIMIT = BUILDER
            .comment("每场切磋招呼围观镇民的人数上限；0 不招呼",
                    "Maximum resident spectators to invite per bout; 0 disables invitations")
            .defineInRange("plaza.sparAudienceLimit", 4, 0, 8);
    public static final ModConfigSpec.IntValue PLAZA_WEIGHT = BUILDER
            .comment("休闲时去广场：0 禁用，正值启用，参加等概率抽取",
                    "Plaza leisure: 0 disables, positive values enable one equal share")
            .defineInRange("plaza.weight", 25, 0, 100);
    public static final ModConfigSpec.IntValue PLAZA_TALK_INTERVAL = BUILDER.defineInRange("plaza.talkInterval", 200, 40, 1200);
    public static final ModConfigSpec.IntValue PLAZA_SPAR_ONE_IN = BUILDER
            .comment("广场切磋的基础概率分母（双方攻击性为50时，实际尝试概率为1/N）",
                    "Base bout probability denominator at aggression 50 for both residents; actual chance is adjusted by both")
            .defineInRange("plaza.sparOneIn", 8, 1, 100);
    public static final ModConfigSpec.IntValue TEACH_XP_GIVE = BUILDER.defineInRange("skill.teachXpGive", 3, 0, 100);
    public static final ModConfigSpec.IntValue TEACH_XP_LEARN = BUILDER.defineInRange("skill.teachXpLearn", 10, 0, 100);
    public static final ModConfigSpec.IntValue TAVERN_SING_CHANCE = BUILDER.defineInRange("tavern.singChancePercent", 10, 0, 100);
    public static final ModConfigSpec.BooleanValue TAVERN_SONG_RESOURCE_PACK =
            BUILDER.comment("酒馆演唱默认播放内置录音，资源包可替换。关闭后使用音符盒和村民哼唱。",
                    "Play built-in tavern recordings, overridable by resource packs. Disable for note blocks and villager humming.")
                    .define("tavern.useSongResourcePack", true);

    public static final ModConfigSpec.IntValue LEISURE_IDLE_BOOK_READ = BUILDER
            .comment("读完一本闲书所需的连续阅读时长（gameTime tick，一次休闲段内完成）",
                    "Reading time to finish one idle book (gameTime ticks, finishes within one session)")
            .defineInRange("leisure.idleBookReadTicks", 600, 100, 24000);

    public static final ModConfigSpec.IntValue LEISURE_LITERACY_COST = BUILDER
            .comment("学一门特殊书（技能书）需要消耗的学识点（学识来自读完闲书）",
                    "Literacy points consumed to learn one special book (earned by reading idle books)")
            .defineInRange("leisure.literacyCost", 5, 1, 100);

    public static final ModConfigSpec.IntValue LEISURE_MOOD_BONUS = BUILDER
            .comment("读完一本闲书的心情加成（批注本 ×1.5）",
                    "Mood gain from finishing an idle book (annotated copies give 1.5x)")
            .defineInRange("leisure.readMoodBonus", 5, 1, 100);

    public static final ModConfigSpec.IntValue SCHOLAR_OVERFIT_BONUS = BUILDER
            .comment("过拟合 perk：每掌握一门知识的写书效率加成（%，加算叠乘）。代价：抽特殊书 50% 走全量池可能出重复书",
                    "Overfit perk: writing speed bonus per learned book (%). Cost: 50% draws come from the full pool (duplicates possible)")
            .defineInRange("scholar.overfitBonusPercent", 10, 0, 100);

    // ---- 酒馆（决策 #63/#64/#65：划区+酒保+消费+反胃秘传）----
    public static final ModConfigSpec.IntValue TAVERN_VISIT_CHANCE = BUILDER
            .comment("休闲时去酒馆：0 禁用，正值启用，参加等概率抽取",
                    "Tavern leisure: 0 disables, positive values enable one equal share")
            .defineInRange("tavern.visitChancePercent", 20, 0, 100);

    public static final ModConfigSpec.IntValue TAVERN_ORDER_WAIT = BUILDER
            .comment("客人在酒吧等上酒的最长时间（刻）；超时改自取酒窖",
                    "Max ticks a patron waits for table service; afterwards they fetch from the cellar themselves")
            .defineInRange("tavern.orderWaitTicks", 600, 100, 12000);

    /** 酒保每收割一批成品（决策 #112 及修订 2026-11-21 用户拍板：酿造
     *  <b>完成</b>才给——挂点=排空酿好的桶/收出料槽物品，一次收割=一批
     *  =一次经验；二阶酒两批=2 倍；肉干/泡菜一批=1 倍；不乘瓶数不乘份数。
     *  投料落桶不发（防投完就凿桶白嫖，也贴合"做完才算"）。 */
    public static final ModConfigSpec.IntValue TAVERN_XP_PER_HARVEST = BUILDER
            .comment("酒保每收割一批成品（排空酿好的桶/收出料槽物品一次）获得的烹调经验；二阶酒两批=2倍，不乘瓶数",
                    "Tavernkeeper cooking xp per finished batch harvested (per draw/collect act; two-stage drinks = 2, not multiplied by bottle count)")
            .defineInRange("tavern.xpPerHarvest", 50, 0, 1000);

    /** 酒保每次把酒送到客人主手（上酒）涨的烹调经验（用户拍板 +10）。 */
    public static final ModConfigSpec.IntValue TAVERN_XP_PER_SERVE = BUILDER
            .comment("酒保每次成功给客人上酒获得的烹调经验",
                    "Tavernkeeper cooking xp per successful drink delivered to a patron")
            .defineInRange("tavern.xpPerServe", 10, 0, 1000);

    // #67：落座延迟（sitMin/sitMaxTicks）已删——用户拍板"坐下立即点单，到手即喝"。

    public static final ModConfigSpec.IntValue TAVERN_LINGER_MIN = BUILDER
            .comment("喝完后在酒馆逗留的最短时长（刻）；逗留是一个有长度的活动段，到点结束回家/游走，之后仍可能再被掷去做别的事（不会站一整天）",
                    "Min ticks a patron lingers in the tavern after drinking; the linger is one bounded activity segment, after which normal life resumes")
            .defineInRange("tavern.lingerMinTicks", 600, 0, 24000);

    public static final ModConfigSpec.IntValue TAVERN_LINGER_MAX = BUILDER
            .comment("【已被 TAVERN_VISIT_* 取代，仅在 visit 预算为 0 时兜底】喝完后逗留的最长时长（刻）",
                    "[Superseded by TAVERN_VISIT_*; fallback only] Max ticks lingers after drinking")
            .defineInRange("tavern.lingerMaxTicks", 1200, 0, 24000);

    /**
     * 进馆总预算（2026-11-25 用户拍板：<b>踏进酒馆区才开始计时</b>）。
     *
     * <p>这个预算<b>包含点单、等酒、喝酒、逗留全过程</b>——到点整段收尾。
     * 走过去的路上不计时。与图书馆同口径（到了才开始算）。
     *
     * <p>旧口径是"喝完再额外逗留 600~1200t"，导致总时长随走位/等酒浮动
     * （实测 40~90 秒不等），玩家看到的是不确定的节奏。
     *
     * <p>默认 1200~2400t 与图书馆 {@code leisure.session*} 对齐；
     * 想恢复旧口径就把这两项设为 0（届时回落到 {@code tavern.linger*}）。
     */
    public static final ModConfigSpec.IntValue TAVERN_VISIT_MIN = BUILDER
            .comment("一次进酒馆的最短总时长（刻，从踏进酒馆区起算，含喝酒）；0=停用并回落 linger 配置",
                    "Min total tavern visit length in ticks, counted from entering the tavern zone (drinking included); 0 disables and falls back to linger config")
            .defineInRange("tavern.visitMinTicks", 1200, 0, 24000);

    public static final ModConfigSpec.IntValue TAVERN_VISIT_MAX = BUILDER
            .comment("一次进酒馆的最长总时长（刻，从踏进酒馆区起算，含喝酒）；0=停用并回落 linger 配置",
                    "Max total tavern visit length in ticks, counted from entering the tavern zone (drinking included); 0 disables and falls back to linger config")
            .defineInRange("tavern.visitMaxTicks", 2400, 0, 24000);

    public static final ModConfigSpec.IntValue TAVERN_MOOD_BONUS = BUILDER
            .comment("喝一杯的心情加成（点）",
                    "Mood bonus per drink")
            .defineInRange("tavern.moodBonus", 3, 0, 100);

    // 酒保点歌：同镇的唱片停播并走完空档后，工作时段才重新掷骰。
    public static final ModConfigSpec.IntValue TAVERN_DJ_CHANCE = BUILDER
            .comment("酒保点歌概率（%）：营业时段每 5 秒掷骰一次，前置全满足才可能放歌；0=关闭",
                    "Chance (%) per 5s scan that the bartender queues a record (netmusic); 0 disables")
            .defineInRange("tavern.djChancePercent", 10, 0, 100);

    public static final ModConfigSpec.IntValue TAVERN_DJ_REST_TICKS = BUILDER
            .comment("唱片停播后，同镇酒保重新自动放盘前的等待（刻）；0=无空档",
                    "Ticks after a tavern record stops before the town's bartenders may queue another; 0 disables")
            .defineInRange("tavern.djRestTicks", 1200, 0, 24000);

    public static final ModConfigSpec.IntValue TAVERN_DRINK_FOOD = BUILDER
            .comment("喝一杯回复的饥饿值（点）",
                    "Hunger points restored per drink")
            .defineInRange("tavern.drinkFoodPoints", 2, 0, 20);

    public static final ModConfigSpec.IntValue TAVERN_STOCK_TARGET = BUILDER
            .comment("酒窖每种饮品的目标存量；酒保低于目标才补货/播报，反胃药水与酒类成品只能玩家（或农业）手动补",
                    "Target stock per drink type in the cellar; the keeper brews only below target, nausea potions and bottled drinks are player-supplied")
            .defineInRange("tavern.stockTargetPerDrink", 3, 1, 64);

    public static final ModConfigSpec.IntValue NAUSEA_WRITE_CHANCE = BUILDER
            .comment("反胃秘传·写书通道：每镇每游戏日一掷的概率（%），命中则学者本次开写定死为反胃秘传书",
                    "Nausea secret via writing: roll per town per game day (%); on hit the scholar's next book is forced to the nausea secret")
            .defineInRange("tavern.nauseaWriteChancePercent", 2, 0, 100);

    public static final ModConfigSpec.IntValue NAUSEA_ASK_CHANCE = BUILDER
            .comment("反胃秘传·酒保通道：每镇每游戏日一掷的概率（%），命中则酒保把反胃秘传成书放进酒窖",
                    "Nausea secret via tavern: roll per town per game day (%); on hit the keeper places a finished nausea secret book in the cellar")
            .defineInRange("tavern.nauseaAskChancePercent", 5, 0, 100);

    public static final ModConfigSpec.IntValue NAUSEA_BOOK_CAP = BUILDER
            .comment("反胃秘传全服合计上限（本），超限后两条通道都静默失效",
                    "Server-wide cap for nausea secret books; both channels silently stop beyond it")
            .defineInRange("tavern.nauseaBookCap", 2, 0, 64);

    // ---- 簿记员（在职成长；决策 #40：+1/5 秒提配置，数值不变）----

    public static final ModConfigSpec.IntValue BOOKKEEPER_XP_PER_GAIN = BUILDER
            .comment("簿记员每次在职成长获得的簿记经验（每 5 秒结算一次）",
                    "Bookkeeping xp per on-duty gain (settled every 5 seconds)")
            .defineInRange("bookkeeper.xpPerGain", 1, 0, 100);

    // ---- 记忆（v0.9.3 铭记）----

    public static final ModConfigSpec.IntValue MEMORY_THRESHOLD = BUILDER
            .comment("铭记阈值：进度积满即固化为永久记忆（想法日志宣布，不说话）",
                    "Threshold: progress reaching it firms a permanent memory (announced in thought log only)")
            .defineInRange("memory.threshold", 100, 10, 10000);

    public static final ModConfigSpec.IntValue MEMORY_GAIN = BUILDER
            .comment("每次受苦事件（挨饿一次/一夜没睡）的进度增量",
                    "Progress gain per suffering event (one starving tick / one missed night)")
            .defineInRange("memory.gain", 15, 1, 1000);

    public static final ModConfigSpec.IntValue MEMORY_DECAY = BUILDER
            .comment("不再受苦时铭记进度的每日衰减量（归零清空；已固化的不受影响）",
                    "Daily decay of unfirmed memory progress when the suffering stops; firm memories unaffected")
            .defineInRange("memory.decay", 5, 0, 1000);

    // ==========================================================
    //  年龄与寿命（v0.18 涌现层，决策 #139/#140）
    // ==========================================================

    /**
     * 寿命均值（<b>公元纪年</b>，本 mod 历法的年，不是现实年）。
     *
     * <p>用户 2026-11-28 拍板："按照我 mod 的历法去算年份，一个 npc 平均寿命 70 岁"。
     * 一个公元纪年 = 96 游戏日，所以 70 年 ≈ 6720 天。**别写死 6720**，
     * 历法一改（`TownCalendar.DAYS_PER_YEAR`）要跟着走。
     */
    public static final ModConfigSpec.DoubleValue LIFESPAN_MEAN_YEARS = BUILDER
            .comment("寿命均值（公元纪年，本 mod 历法的年）。默认 70 —— 96 游戏日一年，不是现实年",
                    "Mean lifespan in mod-calendar years. 70 by default")
            .defineInRange("aging.lifespanMeanYears", 70.0D, 20.0D, 200.0D);

    /**
     * 寿命标准差。**不设上限截断**——用户明确否掉了 ±2.5σ 截断：
     * "正态分布有小概率事件发生，让他们发生呗。"
     *
     * <p>sd=8 时约 3% 在 50 岁前走、3% 活过 90，这是特性不是缺陷。
     * 填 0 会让所有人 70 岁整走（不推荐，失去叙事）。
     */
    public static final ModConfigSpec.DoubleValue LIFESPAN_SD_YEARS = BUILDER
            .comment("寿命标准差（公元纪年）。0 = 人人 70 岁整；默认 8（约 3% 早逝、3% 长寿，不做截断）",
                    "Lifespan standard deviation. 0 = everyone dies at exactly the mean; 8 by default")
            .defineInRange("aging.lifespanSdYears", 8.0D, 0.0D, 30.0D);

    /** 出现年龄的硬上限（岁）。集中青年，右偏。 */
    public static final ModConfigSpec.IntValue AGE_CAP_YEARS = BUILDER
            .comment("出现时年龄的硬上限（岁）。默认 55",
                    "Hard cap on age at appearance, in years. 55 by default")
            .defineInRange("aging.ageCapYears", 55, 18, 120);

    /**
     * 出现时<b>至少还能活几年</b>。
     *
     * <p>防"刚进镇就死"——若抽到 18 岁而寿命只有 20 年，年龄会被压低。
     * 默认 5 年 = 480 游戏日。
     */
    public static final ModConfigSpec.IntValue MIN_REMAINING_YEARS = BUILDER
            .comment("出现时至少还能活几年（防刚进镇就到寿）。默认 5",
                    "Minimum remaining lifespan at appearance, in years. 5 by default")
            .defineInRange("aging.minRemainingYears", 5, 0, 50);

    public static final ModConfigSpec SPEC = BUILDER.build();

    // ==========================================================
    //  带兜底的读取（给"可能早于配置加载"的时机用）
    // ==========================================================

    /**
     * 实体属性注册（EntityAttributeCreationEvent）发生在 common 配置
     * 加载<b>之前</b>——直接 {@code get()} 会抛
     * "Cannot get config value before config is loaded"。
     * 属性表在 mod 加载期就要定稿，改配置后需要重启才生效（可接受）。
     * 其余时机（实体 tick 等）配置必然已加载，直接用字段即可。
     */
    private static boolean loaded() {
        return SPEC.isLoaded();
    }

    /** 最大生命；配置未加载时回落到默认值。 */
    public static double maxHealthOrDefault() {
        return loaded() ? MAX_HEALTH.get() : 20.0D;
    }

    /** 基础移速；配置未加载时回落到默认值。 */
    public static double movementSpeedOrDefault() {
        return loaded() ? MOVEMENT_SPEED.get() : 0.5D;
    }

    /** 感知范围；配置未加载时回落到默认值。 */
    public static double followRangeOrDefault() {
        return loaded() ? FOLLOW_RANGE.get() : 32.0D;
    }

    /** 战士攻击力；配置未加载时回落到默认值。 */
    public static double attackDamageOrDefault() {
        return loaded() ? WARRIOR_ATTACK_DAMAGE.get() : 3.0D;
    }

    /**
     * 战士出手距离（格）；配置未加载时回落到默认值。
     *
     * <p>实体 tick 里读属性比较频繁，这个方法包了一层 {@code loaded()}，
     * 避免"改配置热重载时属性还没跟上"导致 {@code get()} 抛异常。
     */
    public static double attackReachOrDefault() {
        return loaded() ? WARRIOR_ATTACK_REACH.get() : 2.5D;
    }

    private Config() {
    }
}
