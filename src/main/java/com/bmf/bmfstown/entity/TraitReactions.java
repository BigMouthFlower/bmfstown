package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.entity.domain.ClampPolicy;
import com.bmf.bmfstown.entity.domain.EventSpec;
import com.bmf.bmfstown.entity.domain.EventSpecs;
import com.bmf.bmfstown.entity.domain.EventType;

/** 仅声明真实恢复时的效果；日期和去重归 DylarMemory。 */
public final class TraitReactions {
    private TraitReactions() {}

    public static void declare(EventSpecs.Registry registry) {
        registry.register(new EventSpec(EventType.DYLAR_RECOVERED).exactMood(10).positive()
                .clamp(ClampPolicy.NONE));
    }
}
