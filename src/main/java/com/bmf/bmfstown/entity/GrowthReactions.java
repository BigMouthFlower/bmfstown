package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.entity.domain.ClampPolicy;
import com.bmf.bmfstown.entity.domain.EventSpec;
import com.bmf.bmfstown.entity.domain.EventSpecs;
import com.bmf.bmfstown.entity.domain.EventType;

/** 跨段的个人反应。传奇记录不依赖反馈是否获准。 */
public final class GrowthReactions {
    private GrowthReactions() {}

    public static void declare(EventSpecs.Registry registry) {
        // ---- 成长（v0.18）：段位跨越 / 满级 ----
        // 心情固定 +3（exactMood，不经 HOPE），想法带技能中文名（thoughtArg 运行时传）；
        // 这里只管个人反应。成长完成与首次传奇落档由 entity.SkillPromotion 同步编排。
        registry.register(new EventSpec(EventType.SKILL_TIER_UP)
                .exactMood(3).thought("skill_tier_up").positive().clamp(ClampPolicy.NONE));
        registry.register(new EventSpec(EventType.SKILL_MAXED)
                .exactMood(3).thought("skill_maxed").positive().clamp(ClampPolicy.NONE));
    }
}
