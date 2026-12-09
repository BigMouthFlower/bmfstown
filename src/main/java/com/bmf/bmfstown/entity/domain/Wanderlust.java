package com.bmf.bmfstown.entity.domain;

import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.TraitType;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import net.minecraft.server.level.ServerLevel;

/** A read-only effect from the resident’s own town, never a saved or accumulated modifier. */
public enum Wanderlust {
    NEUTRAL(0, 1.0), INSIDE(-3, 0.8), OUTSIDE(3, 1.2);

    private final int moodOffset;
    private final double combatMultiplier;

    Wanderlust(int moodOffset, double combatMultiplier) {
        this.moodOffset = moodOffset;
        this.combatMultiplier = combatMultiplier;
    }

    public static Wanderlust of(Resident r) {
        if (r.getTraitState().trait() != TraitType.WANDERLUST || !(r.level() instanceof ServerLevel level))
            return NEUTRAL;
        var id = r.getIdentity().townId();
        if (id == null) return NEUTRAL; // A visitor's host is not their home town.
        Town own = TownSaveData.get(level).findTown(id);
        if (own == null) return NEUTRAL;
        return own.dimension().equals(level.dimension().location().toString()) && own.contains(r.blockPosition())
                ? INSIDE : OUTSIDE;
    }

    public double combatMultiplier() { return combatMultiplier; }

    public int effectiveMood(int baseMood) {
        return Math.clamp(baseMood + moodOffset, 0, Status.MAX_MOOD);
    }
}
