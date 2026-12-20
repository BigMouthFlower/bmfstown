package com.bmf.bmfstown.workmanship;

import com.bmf.bmfstown.entity.domain.EventSpec;
import com.bmf.bmfstown.entity.domain.EventSpecs;
import com.bmf.bmfstown.entity.domain.EventType;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import java.util.Set;

/** A small nonverbal acknowledgement; no change to relations, mood, or author-written speech. */
public final class WorkReactions {
    private WorkReactions() {}
    public static void declare(EventSpecs.Registry r) {
        var allowance = new EventSpec.DailyBucket(1, Set.of(EventType.WORK_RECOGNIZED, EventType.WORK_NOTICED));
        r.register(new EventSpec(EventType.WORK_RECOGNIZED).daily(allowance).presentation(maker -> {
            if (maker.level() instanceof ServerLevel level)
                level.sendParticles(ParticleTypes.HAPPY_VILLAGER, maker.getX(), maker.getEyeY() + .18,
                        maker.getZ(), 3, .16, .06, .16, .01);
        }));
        r.register(new EventSpec(EventType.WORK_NOTICED).daily(allowance).presentation(worker -> {
            if (worker.level() instanceof ServerLevel level)
                level.sendParticles(ParticleTypes.NOTE, worker.getX(), worker.getEyeY() + .18,
                        worker.getZ(), 1, 0, 0, 0, 0);
        }));
    }
}
