package com.bmf.bmfstown.entity;

import java.util.UUID;
import org.jetbrains.annotations.Nullable;

/**
 * Authoritative result for a lethal cut that severs the torso at the waist.
 * It is a special torso hit result, not a seventh ordinary body part.
 */
public record Bisection(UUID attacker, UUID target, CombatHit.Action action, CombatHit.Weapon weapon,
                        float strength, boolean lethal, long seed) {
    /**
     * Minimum post-defense blow strength. Uses effectiveStrength instead of real health loss:
     * a finishing blow against a nearly dead target can remove only 1 health yet still be heavy.
     */
    public static final float MIN_STRENGTH = 6.0F;

    /** Qualification for the unified lethal-dismemberment roll. */
    public static boolean eligible(CombatOutcome outcome) {
        if (outcome == null || outcome.hit() == null) return false;
        CombatHit hit = outcome.hit();
        float power = effectivePower(outcome);
        return outcome.special() == CombatHit.Special.NONE
                && hit.part() == CombatHit.Part.TORSO
                && outcome.type() == CombatHit.Type.CUT
                && outcome.weapon() != null && outcome.weapon().cutCapable()
                && outcome.lethal()
                && Float.isFinite(power) && power >= MIN_STRENGTH
                && tendency(outcome.action()) > 0F;
    }

    /** Post-defense attack strength; falls back to health loss only for hand-built legacy outcomes. */
    static float effectivePower(CombatOutcome outcome) {
        float effective = outcome.effectiveStrength();
        if (Float.isFinite(effective) && effective > 0F) return effective;
        return outcome.healthLost();
    }

    /** Relative future preference; horizontal cuts and heavy cuts are more inclined than a plain swing. */
    public static float tendency(CombatHit.Action action) {
        if (action == null) return 0F;
        return switch (action) {
            case HORIZONTAL -> 1.0F;
            case OVERHEAD -> 0.85F;
            case QUICK -> 0.65F;
            case NORMAL -> 0.5F;
            case THRUST -> 0F;
        };
    }

    /** Builds a result only when the business qualification holds, otherwise null. */
    @Nullable
    public static Bisection qualify(CombatOutcome outcome, long seed) {
        if (!eligible(outcome)) return null;
        return new Bisection(outcome.attacker(), outcome.target(), outcome.action(), outcome.weapon(),
                effectivePower(outcome), true, seed);
    }
}
