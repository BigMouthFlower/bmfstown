package com.bmf.bmfstown.workmanship;

import com.bmf.bmfstown.entity.domain.EventSpec;
import com.bmf.bmfstown.entity.domain.EventSpecs;
import com.bmf.bmfstown.entity.domain.EventType;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import java.util.Set;

/** Verified work and generic professional interest are distinct experiences. */
public final class WorkReactions {
    private WorkReactions() {}
    private static void proud(com.bmf.bmfstown.entity.Resident maker) {
        if (maker.level() instanceof ServerLevel level)
            level.sendParticles(ParticleTypes.HAPPY_VILLAGER, maker.getX(), maker.getEyeY() + .18,
                    maker.getZ(), 3, .16, .06, .16, .01);
    }
    public static void declare(EventSpecs.Registry r) {
        var allowance = new EventSpec.DailyBucket(1, Set.of(EventType.WORK_RECOGNIZED, EventType.WORK_REFINED_RECOGNIZED));
        r.register(new EventSpec(EventType.WORK_RECOGNIZED).daily(allowance).mood(3).positive().thought("work_recognized")
                .ordinaryWhenWritten("dialog.bmfstown.work_recognized.maker").presentation(WorkReactions::proud));
        r.register(new EventSpec(EventType.WORK_REFINED_RECOGNIZED).daily(allowance).mood(3).positive().thought("work_recognized")
                .ordinaryWhenWritten("dialog.bmfstown.work_recognized.processor").presentation(WorkReactions::proud));
        r.register(new EventSpec(EventType.WORK_NOTICED).daily(1).presentation(worker -> {
            if (worker.level() instanceof ServerLevel level)
                level.sendParticles(ParticleTypes.NOTE, worker.getX(), worker.getEyeY() + .18,
                        worker.getZ(), 1, 0, 0, 0, 0);
        }));
    }
}
