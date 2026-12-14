package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.entity.Resident;

/** Geometry only: eligibility, consent, context and event-specific distances stay with each activity. */
final class EncounterGeometry {
    private EncounterGeometry() {}

    static boolean within(Resident a, Resident b, double reach, double vertical) {
        return a != b && a.level() == b.level()
                && a.distanceToSqr(b) <= reach * reach && Math.abs(a.getY() - b.getY()) <= vertical;
    }

    static boolean mutualSight(Resident a, Resident b) {
        return a != b && a.level() == b.level() && a.hasLineOfSight(b) && b.hasLineOfSight(a);
    }
}
