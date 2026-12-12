package com.bmf.bmfstown.town;

import com.bmf.bmfstown.entity.domain.EventSpec;
import com.bmf.bmfstown.entity.domain.EventSpecs;
import com.bmf.bmfstown.entity.domain.EventType;

/** 外镇来访的到访与离开公告。队伍和历史由 ForeignVisits 负责，公告不代表又发生了一次访问。 */
public final class VisitReactions {
    private VisitReactions() {}

    public static void declare(EventSpecs.Registry registry) {
        registry.register(new EventSpec(EventType.FOREIGN_VISIT_ARRIVED)
                .presentation(resident -> ForeignVisits.announce(
                        resident, "msg.bmfstown.foreign.arrived")));
        registry.register(new EventSpec(EventType.FOREIGN_VISIT_DEPARTED)
                .presentation(resident -> ForeignVisits.announce(
                        resident, "msg.bmfstown.foreign.departed")));
    }
}
