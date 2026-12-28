package com.bmf.bmfstown.entity;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.OpenDoorGoal;

/** Keep the normal wood-door interaction. A check is eligible only after the
 * resident actually opened this door, not when passing a door opened by others. */
final class TraitDoorGoal extends OpenDoorGoal {
    private final Resident resident;
    private boolean openedHere;
    TraitDoorGoal(Resident r) { super(r, true); resident=r; }
    @Override public void start() {
        boolean closed = hasDoor && !isOpen();
        super.start();
        openedHere = closed && isOpen();
    }
    @Override public void stop() {
        if (openedHere && resident.level() instanceof ServerLevel level && CompulsiveChecks.applies(resident)) {
            CompulsiveChecks.afterDoorPass(resident, level, doorPos);
        } else super.stop();
        openedHere = false;
    }
}