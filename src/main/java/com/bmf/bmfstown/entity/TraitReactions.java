package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.entity.domain.ClampPolicy;
import com.bmf.bmfstown.entity.domain.EventSpec;
import com.bmf.bmfstown.entity.domain.EventSpecs;
import com.bmf.bmfstown.entity.domain.EventType;

/** 仅声明真实恢复时的效果；日期和去重归 DylarMemory。 */
public final class TraitReactions {
    private TraitReactions() {}

    public static void declare(EventSpecs.Registry registry) {
        registry.register(new EventSpec(EventType.QUIXOTE_ADVENTURE).thought("quixote_adventure").neutral().daily(1)
                .presentation(LifeEmote.THINK::show).ordinaryWhenWritten("dialog.bmfstown.trait.quixote"));
        registry.register(new EventSpec(EventType.CASE_CAUTION).daily(1)
                .presentation(LifeEmote.PUZZLED::show).ordinaryWhenWritten("dialog.bmfstown.trait.man_in_case"));
        registry.register(new EventSpec(EventType.DYLAR_RECOVERED).exactMood(10).positive()
                .clamp(ClampPolicy.NONE));
    }
}
