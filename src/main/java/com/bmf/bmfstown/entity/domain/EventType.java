package com.bmf.bmfstown.entity.domain;

/**
 * 心情事件类型（v0.16 事件系统·声明表，决策 #116）。
 *
 * <p>由 {@link Status} 内部枚举提为顶层类，供 {@link EventSpec}/{@link EventSpecs}
 * 声明表引用。成员名即存档键（{@code EventCounters} 与 {@link #name()} 双向绑定），
 * 保留仍在使用的成员原名；退役事件的旧次数自动忽略，历史想法以独立文案键保存。
 *
 * <p>{@code READING}/{@code TAVERN}/{@code LEARNED} 三个新成员由裸字符串升格
 * （原 "reading"/"tavern"/"learned"）。
 *
 * <p>旧路径写死的 {@code tone} 已于第二批删除：色调改由 {@link EventSpecs} 声明表
 * （swing 型随意图方向摆动，其余用声明定性）+ {@link Events#happen} 动态结算得出。
 */
public enum EventType implements SpeakTrigger {
    /** 吃到了爱吃的食物（即时，挂在 settleBite）。气泡与印象记忆均在本声明表执行。 */
    ATE_FAVORED,
    /** 挨饿：找不到也拿不到食物（即时，幅度按连续天数递增）。 */
    STARVING,
    /** 每日结算：今天干的是喜欢的工作。 */
    JOB_LIKED,
    /** 每日结算：住宅里有喜欢的建筑材质。 */
    BLOCK_LIKED,
    /** 感知：喜欢的动物在身边出没（每天 1 次）。 */
    ANIMAL_LIKED,
    /** 每日结算：住宅里有喜欢的颜色方块。 */
    COLOR_LIKED,
    /** 感知：附近唱片机在放（每天 1 次）。 */
    MUSIC_LIKED,
    /** 感知：遇到讨厌的天气（半天 1 次且天气变了）。 */
    WEATHER_DISLIKED,
    /** 感知：天气变化的中性记录（没有讨厌天气的人也记）。 */
    WEATHER_NEUTRAL,
    /** 感知：讨厌的生物在附近出没（5 分钟 1 次，无日上限）。 */
    MOB_DISLIKED,
    /** 已退役的额外近战击杀心情，保留历史 ID。 */
    KILL,
    /** 已退役；保留旧存档与事件目录的稳定 ID。 */
    KILL_NONE,
    /** 勇气：周围有敌对生物。 */
    TIMID_SCARED,
    /** 勇气：一整天平安无事（仅轴值<50 生效）。 */
    TIMID_SAFE,
    /** 社交：身边有 2 个以上同伴（对冲型，色调随轴值）。 */
    SOCIAL_CROWD,
    /** 社交：身边一个同伴都没有（对冲型，色调随轴值）。 */
    SOCIAL_LONELY,
    /** 附近有生物死亡（仅残暴正面，与爆炸共享日额）。 */
    DEATH_NEARBY,
    /** 附近发生爆炸（烟花除外，仅残暴正面，与死亡共享日额）。 */
    EXPLOSION_NEARBY,
    /** 附近新生成幼体（仅仁慈正面）。 */
    BIRTH_NEARBY,
    /** 已退役的攀比装备心情，保留历史 ID。 */
    GEAR_ENVY,
    /** 没睡好：昨晚整夜没躺过床，每多一夜多扣一次。 */
    NO_SLEEP,

    // —— 第一批升格的裸字符串（决策 #116）——
    /** 读闲书（原 "reading"）：心情由批注倍率折算，差额走 moodOverride。 */
    READING,
    /** 酒馆喝一杯（原 "tavern"）：心情 + 少量饥饿回复。 */
    TAVERN,
    /** 学会一门特殊书（原 "learned"）：不影响心情 → 知识专属色。 */
    LEARNED,

    /**
     * 评价玩家：看见玩家身上的好装备 → 说一句（攀比者嘲讽，其余人称赞）。
     *
     * <p>声明只含气泡 + 个人每日 1 次 + 城镇冷却，不产生心情/想法；
     * 攀比与普通评价只区别台词；{@link #GEAR_ENVY} 仅作为历史冷槽。
     * 选句在 {@code DialogRegistry}。
     */
    GEAR_SEEN,

    /**
     * 战士看见玩家：说"我以前也是个冒险家，直到膝盖中箭"（老滚 5 彩蛋）。
     *
     * <p>不要求玩家中箭，也不需要任何物品——就是战士的常驻感慨。
     * 限流走个人每日 1 次 + 城镇冷却，同样只开口不改心情。
     */
    KNEE_ARROW,

    /**
     * 玩家睡醒时，身边有比他早起的人 → "你终于醒了"（老滚 5 开场）。
     *
     * <p>玩家睡床后时间被推到当天边界，比玩家早起的人此刻已经在外活动；
     * 全镇一天一次（声明表 {@code townCooldown = 24000}），无意向心情/想法。
     */
    WOKE_UP,
    CAMPFIRE_REST,
    TAUGHT_SKILL,
    RECEIVED_TEACHING,
    SPAR_WON,
    SPAR_LOST,
    TAVERN_SONG,
    FOREIGN_VISIT_ARRIVED,
    FOREIGN_VISIT_DEPARTED,
    MASON_MATERIAL_DISCOVERY,
    MASON_DECORATION_SWING,
    PREFERENCE_LIKED,
    PREFERENCE_DISLIKED,
    BIOME_LIKED,

    // —— 成长：段位跨越与满级，由 Resident.addSkillXp 触发 ——
    /** 技能实际跨过一个段位：固定 +3 心情 + 想法（文案带技能中文名）。 */
    SKILL_TIER_UP,
    /** 某技能首次练到最高段位：+3 心情 + 想法，另由 Milestones 记城镇与个人编年。 */
    SKILL_MAXED,
    /** Shared relationship actually advanced, or an established pair met after an absence. */
    SOCIAL_PROGRESS,
    /** A resident actually learned of the loss. */
    FRIEND_LOSS,
    PET_ADOPTED,
    PET_LOST,
    ANIMAL_INTERACTION,
    /** A resident asked the original speaker about a story on another day and got an answer. */
    LIFE_FOLLOW_UP,
    /** A witnessed negative reaction led to completed in-person company. */
    COMFORTED,
    DYLAR_RECOVERED,
    SMITH_REPAIR_RECEIVED,
    SMITH_REPAIR_COMPLETED,
    SMITH_HANDOFF,
    SMITH_HANDOFF_GROUND,
    WORK_RECOGNIZED,
    WORK_NOTICED,
    BUILDING_SPAWN_RISK, BUILDING_LIGHTNING_RISK,
    COMBAT_RESCUE_THANKS,
    COMBAT_RESCUE_HELPED,
    WORK_REFINED_RECOGNIZED,
    QUIXOTE_ADVENTURE,
    CASE_CAUTION;


    @Override
    public String id() {
        return name();
    }
}
