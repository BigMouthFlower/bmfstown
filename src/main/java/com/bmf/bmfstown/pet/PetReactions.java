package com.bmf.bmfstown.pet;

import com.bmf.bmfstown.entity.domain.ClampPolicy;
import com.bmf.bmfstown.entity.domain.EventSpec;
import com.bmf.bmfstown.entity.domain.EventSpecs;
import com.bmf.bmfstown.entity.domain.EventType;

/** 归属变化铭记在履历，不借用挨饿、缺觉的行为惩罚。互动收益共享同一日账。 */
public final class PetReactions {
    private PetReactions() {}

    public static void declare(EventSpecs.Registry registry) {
        registry.register(new EventSpec(EventType.PET_ADOPTED).thought("pet_adopted").positive());
        registry.register(new EventSpec(EventType.PET_LOST).thought("pet_lost").negative());
        registry.register(new EventSpec(EventType.ANIMAL_INTERACTION)
                .exactMood(2).moodOverride().daily(1).clamp(ClampPolicy.NONE)
                .thought("animal_interaction").positive()
                .directBubble("dialog.bmfstown.pet.greet"));
    }
}
