package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.entity.domain.EventSpec;
import com.bmf.bmfstown.entity.domain.EventSpecs;
import com.bmf.bmfstown.entity.domain.EventType;
import net.minecraft.sounds.SoundEvents;

public final class RescueReactions {
    private RescueReactions() {}

    public static void declare(EventSpecs.Registry registry) {
        registry.register(new EventSpec(EventType.COMBAT_RESCUE_THANKS)
                .presentation(victim -> victim.playSound(SoundEvents.VILLAGER_YES, 0.65F, 1.0F)));
    }
}
