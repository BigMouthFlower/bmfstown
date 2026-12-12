package com.bmf.bmfstown.preference;

import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.domain.ClampPolicy;
import com.bmf.bmfstown.entity.domain.EventSpec;
import com.bmf.bmfstown.entity.domain.EventSpecs;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.domain.MemoryKind;

/** 喜好反应。饮食共享一份日账，其余按有效喜好 ID 去重；限额由 ResidentPreferences 在成功现场处理。 */
public final class PreferenceReactions {
    private PreferenceReactions() {}

    public static void declare(EventSpecs.Registry registry) {
        registry.register(new EventSpec(EventType.ATE_FAVORED)
                .exactMood(3)
                .thought("ate_favored").positive()
                .clamp(ClampPolicy.NONE)
                // v0.16.8：气泡与印象记忆从广播层搬回本表（原来分居 DialogEngine / MemoryState）
                .bubble("eat_favored")
                .memory(MemoryKind.IMPRESSION, "eat_favored").plazaTopic());

        // 每个喜好的每日结算权在 PreferenceState；这里只处理心情与想法。
        registry.register(new EventSpec(EventType.PREFERENCE_LIKED)
                .exactMood(3).clamp(ClampPolicy.NONE).thought("preference_liked").positive());
        registry.register(new EventSpec(EventType.PREFERENCE_DISLIKED)
                .exactMood(-3).clamp(ClampPolicy.NONE).thought("preference_disliked").negative());
        registry.register(new EventSpec(EventType.BIOME_LIKED)
                .exactMood(1).clamp(ClampPolicy.NONE).thought("preference_liked").positive());

        // 保留旧偏好键，供旧数据及兼容路径使用；不为它们恢复已替换的正式触发器。
        registry.register(new EventSpec(EventType.JOB_LIKED)
                .mood(Config.MOOD_JOB_LIKED::get)
                .thought("job_liked").positive());

        registry.register(new EventSpec(EventType.BLOCK_LIKED)
                .mood(Config.MOOD_BLOCK_LIKED::get)
                .thought("block_liked").positive());

        registry.register(new EventSpec(EventType.ANIMAL_LIKED)
                .mood(Config.MOOD_ANIMAL_LIKED::get)
                .thought("animal_liked").positive()
                .daily(1));

        registry.register(new EventSpec(EventType.COLOR_LIKED)
                .mood(Config.MOOD_COLOR_LIKED::get)
                .thought("color_liked").positive());

        registry.register(new EventSpec(EventType.MUSIC_LIKED)
                .mood(Config.MOOD_MUSIC_LIKED::get)
                .thought("music_liked").positive()
                .daily(1));

        registry.register(new EventSpec(EventType.WEATHER_DISLIKED)
                // 负面事件：Config 存的是幅度（正数），声明取负
                .mood(() -> -Config.MOOD_WEATHER_DISLIKED.get())
                .thought("weather_disliked").negative());

        registry.register(new EventSpec(EventType.MOB_DISLIKED)
                // 负面事件：Config 存的是幅度（正数），声明取负
                .mood(() -> -Config.MOOD_MOB_DISLIKED.get())
                .thought("mob_disliked").negative()
                .interval(Config.MOOD_MOB_DISLIKED_INTERVAL::get));
    }
}
