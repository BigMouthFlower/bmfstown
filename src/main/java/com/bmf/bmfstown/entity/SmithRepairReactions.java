package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.entity.domain.ClampPolicy;
import com.bmf.bmfstown.entity.domain.EventSpec;
import com.bmf.bmfstown.entity.domain.EventSpecs;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.domain.MemoryKind;

/** Smith and customer's reactions share the world-day cap, independently per resident. */
public final class SmithRepairReactions {
    private SmithRepairReactions() {}

    public static void declare(EventSpecs.Registry registry) {
        registry.register(new EventSpec(EventType.SMITH_HANDOFF)
                .directBubble("dialog.bmfstown.smith.delivery"));
        registry.register(new EventSpec(EventType.SMITH_HANDOFF_GROUND)
                .directBubble("dialog.bmfstown.smith.delivery_ground"));
        registry.register(new EventSpec(EventType.SMITH_REPAIR_RECEIVED).exactMood(3)
                .thought("smith_repair_received").positive().daily(1).clamp(ClampPolicy.NONE)
                .memory(MemoryKind.IMPRESSION, "smith_repair_received"));
        registry.register(new EventSpec(EventType.SMITH_REPAIR_COMPLETED)
                .thought("smith_repair_completed").neutral().daily(1)
                .memory(MemoryKind.IMPRESSION, "smith_repair_completed"));
    }
}
