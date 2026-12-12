package com.bmf.bmfstown.entity.domain;

import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;

/** 生理、周围环境和性格触发的个人反应。Status 负责感知、跨日结算与动态参数。 */
public final class StatusReactions {
    private StatusReactions() {}

    public static void declare(EventSpecs.Registry registry) {
        registry.register(new EventSpec(EventType.STARVING)
                .mood(Config.MOOD_STARVING::get).moodOverride()
                // 声明兜底键 starving_1；实际按连续天数由调用方覆盖 starving_1/2/3
                .thought("starving_1").negative()
                .interval(Config.MOOD_STARVING_INTERVAL::get)
                .clamp(ClampPolicy.NONE)
                .memory(MemoryKind.FIRM, "starving")
                .bubble("starving").plazaTopic());

        registry.register(new EventSpec(EventType.NO_SLEEP)
                .mood(Config.MOOD_NO_SLEEP::get).moodOverride()
                .thought("no_sleep").negative()
                // 频率契约显式化：真实节流由 settleSleep 的夜账本保证（每天结算一次），
                // 但声明层仍写上 daily(1)——读声明即知上限，不靠调用点结构暗含；
                // 将来若加午睡等其他调用点，这里会真正挡住重复扣心情。
                .daily(1)
                .clamp(ClampPolicy.NONE)
                .memory(MemoryKind.FIRM, "sleepless")
                .bubble("sleepless").plazaTopic());

        registry.register(new EventSpec(EventType.WEATHER_NEUTRAL)
                .thought("weather_neutral").neutral()
                // v0.16.8：天气台词搬回本表；变体（晴/雨/雷）由调用方运行时传入
                .bubble("weather")
                .memory(MemoryKind.IMPRESSION, "weather_neutral").plazaTopic());

        // ---- 轴事件（数值由调用方按轴公式算好，base 经 moodOverride 传入）----

        registry.register(new EventSpec(EventType.KILL)
                .mood(Config.MOOD_TRAIT_VALUE::get).moodOverride()
                .thought("kill").positive()
                .daily(Config.MOOD_TRAIT_KILL_DAILY_LIMIT::get));

        registry.register(new EventSpec(EventType.KILL_NONE)
                .mood(Config.MOOD_TRAIT_VALUE::get).moodOverride()
                .thought("kill_none").negative());

        registry.register(new EventSpec(EventType.TIMID_SCARED)
                .mood(Config.MOOD_TRAIT_VALUE::get).moodOverride()
                .thought("timid_scared").negative()
                .interval(Config.MOOD_TRAIT_TIMID_INTERVAL::get));

        registry.register(new EventSpec(EventType.TIMID_SAFE)
                .mood(Config.MOOD_TRAIT_VALUE::get).moodOverride()
                .thought("timid_safe").positive());

        // 关系事实和去重由 Friendships / FriendLosses 负责；这里只定义个人反应。
        registry.register(new EventSpec(EventType.SOCIAL_PROGRESS)
                .thought("social_progress").positive());
        registry.register(new EventSpec(EventType.FRIEND_LOSS)
                .mood(-3).moodOverride().thought("friend_loss").negative().clamp(ClampPolicy.NONE));

        // 社交（2026-11-24 用户拍板：按性格分派事件，不做双向对冲）。
        // 「身边有人」只对爱扎堆的人（社交 >60）构成事件，「身边没人」只对爱清静的人
        // （社交 <40）构成事件；中间的人两种都不触发。所以两条都是单向正面，
        // 不需要 swing 分正负文案——说这句话的人必然是这个性格的人。
        registry.register(new EventSpec(EventType.SOCIAL_CROWD)
                .mood(Config.MOOD_TRAIT_VALUE::get).moodOverride()
                .thought("social_crowd").positive());

        registry.register(new EventSpec(EventType.SOCIAL_LONELY)
                .mood(Config.MOOD_TRAIT_VALUE::get).moodOverride()
                .thought("social_lonely").positive());

        registry.register(new EventSpec(EventType.DEATH_NEARBY)
                .mood(Config.MOOD_TRAIT_VALUE::get).moodOverride()
                .thought("death_nearby").swing(PersonalityAxis.CRUELTY)
                .daily(Config.AXIS_DEATH_DAILY_LIMIT::get));

        registry.register(new EventSpec(EventType.EXPLOSION_NEARBY)
                .mood(Config.MOOD_TRAIT_VALUE::get).moodOverride()
                .thought("explosion_nearby").swing(PersonalityAxis.CRUELTY)
                .daily(Config.AXIS_EXPLOSION_DAILY_LIMIT::get));

        registry.register(new EventSpec(EventType.BIRTH_NEARBY)
                .mood(Config.MOOD_TRAIT_VALUE::get).moodOverride()
                .thought("birth_nearby").swing(PersonalityAxis.CRUELTY)
                .daily(Config.AXIS_BIRTH_DAILY_LIMIT::get));

        registry.register(new EventSpec(EventType.GEAR_ENVY)
                .mood(Config.MOOD_TRAIT_VALUE::get).moodOverride()
                .thought("gear_envy").negative()
                .daily(Config.AXIS_GEAR_MOOD_DAILY_LIMIT::get));
    }
}
