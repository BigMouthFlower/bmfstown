package com.bmf.bmfstown.entity;

import java.util.Random;
import org.jetbrains.annotations.Nullable;

/**
 * Server-authoritative lethal-dismemberment decision.
 *
 * Only a direct cutting hit by a sword or axe that has already passed the real death
 * gate is considered. The roll happens once per accepted death on the server and
 * sends its result (part, kind, direction, strength, seed) to clients; clients never
 * roll probability again. The dedicated random stream never consumes level, combat,
 * loot or perk random sequences.
 */
public final class Dismemberment {
    private Dismemberment() {}

    /**
     * @param healthLost real health removed (possibly clamped by remaining health)
     * @param effectiveStrength post-defense blow power before the health clamp
     * @param impulse display-only launch energy derived from effectiveStrength
     * @param seed server-chosen seed for deterministic cosmetic trajectories
     */
    public record Result(java.util.UUID attacker, java.util.UUID target,
                         CombatHit.Part part, CombatHit.Special special,
                         CombatHit.Action action, CombatHit.Weapon weapon, CombatHit.Type type,
                         float healthLost, float effectiveStrength, float impulse, long seed) {}

    /** Base chance once the matching part and a real lethal cutting hit already hold. */
    public static final float SWORD_HEAD = 0.40F, SWORD_ARM = 0.40F, SWORD_LEG = 0.35F, SWORD_WAIST = 0.10F;
    public static final float AXE_HEAD = 0.65F, AXE_ARM = 0.65F, AXE_LEG = 0.55F, AXE_WAIST = 0.25F;
    /** Effective armor covering the struck part reduces the chance. */
    public static final float PROTECTED_ARMOR_FACTOR = 0.60F;
    /** Reference blow strength 6 is the neutral point; light hits fall, heavy hits rise. */
    public static final float REFERENCE_STRENGTH = 6.0F;
    public static final float MIN_STRENGTH_FACTOR = 0.40F;
    public static final float STRENGTH_STEP = 0.10F;
    public static final float MAX_STRENGTH_FACTOR = 1.65F;
    /** Keep a tiny chance of an ordinary lethal death even on the strongest hits. */
    public static final float MAX_CHANCE = 0.95F;
    /** Upper bound for display launch energy; never used as gameplay damage. */
    public static final float MAX_IMPULSE = 32.0F;

    // Dedicated stream independent of world, combat, loot and perk random sequences.
    private static final ThreadLocal<Random> ROLL = ThreadLocal.withInitial(Random::new);

    /** True for a real lethal sword/axe cut whose struck part can produce a separation. */
    public static boolean eligible(@Nullable CombatOutcome outcome) {
        if (outcome == null || outcome.hit() == null) return false;
        if (!outcome.lethal() || outcome.special() != CombatHit.Special.NONE) return false;
        if (outcome.guard() == CombatHit.Guard.FULL) return false;
        CombatHit.Weapon weapon = outcome.weapon();
        if (weapon != CombatHit.Weapon.SWORD && weapon != CombatHit.Weapon.AXE) return false;
        if (!weapon.cutCapable() || outcome.type() != CombatHit.Type.CUT) return false;
        if (outcome.action() == null || outcome.action() == CombatHit.Action.THRUST) return false;
        if (!(outcome.healthLost() > 0F) || !Float.isFinite(outcome.healthLost())) return false;
        if (!Float.isFinite(outcome.effectiveStrength()) || outcome.effectiveStrength() <= 0F) return false;
        CombatHit hit = outcome.hit();
        if (hit.weapon() != weapon || hit.type() != outcome.type() || hit.action() != outcome.action()) return false;
        if (hit.part() == CombatHit.Part.TORSO) return Bisection.eligible(outcome);
        return specialFor(hit.part()) != CombatHit.Special.NONE;
    }

    public static float baseChance(CombatHit.Weapon weapon, CombatHit.Part part) {
        boolean axe = weapon == CombatHit.Weapon.AXE;
        boolean sword = weapon == CombatHit.Weapon.SWORD;
        if (!axe && !sword) return 0F;
        return switch (part) {
            case HEAD -> axe ? AXE_HEAD : SWORD_HEAD;
            case TORSO -> axe ? AXE_WAIST : SWORD_WAIST;
            case LEFT_ARM, RIGHT_ARM -> axe ? AXE_ARM : SWORD_ARM;
            case LEFT_LEG, RIGHT_LEG -> axe ? AXE_LEG : SWORD_LEG;
        };
    }

    /** Smoothly bounded strength multiplier; uses post-defense strength, never clamped health loss. */
    public static float strengthFactor(float effectiveStrength) {
        if (!Float.isFinite(effectiveStrength) || effectiveStrength <= 0F) return MIN_STRENGTH_FACTOR;
        return Math.clamp(MIN_STRENGTH_FACTOR + STRENGTH_STEP * effectiveStrength,
                MIN_STRENGTH_FACTOR, MAX_STRENGTH_FACTOR);
    }

    /** Final server chance in [0, MAX_CHANCE]; zero when the outcome cannot separate. */
    public static float probability(@Nullable CombatOutcome outcome) {
        if (!eligible(outcome)) return 0F;
        CombatHit hit = outcome.hit();
        float chance = baseChance(outcome.weapon(), hit.part());
        if (!(chance > 0F)) return 0F;
        chance *= strengthFactor(outcome.effectiveStrength());
        if (hit.protectedPart()) chance *= PROTECTED_ARMOR_FACTOR;
        if (hit.part() == CombatHit.Part.TORSO) chance *= Bisection.tendency(outcome.action());
        return Math.clamp(chance, 0F, MAX_CHANCE);
    }

    public static CombatHit.Special specialFor(CombatHit.Part part) {
        if (part == null) return CombatHit.Special.NONE;
        return switch (part) {
            case HEAD -> CombatHit.Special.HEAD_SEPARATION;
            case TORSO -> CombatHit.Special.WAIST_SEPARATION;
            case LEFT_ARM -> CombatHit.Special.LEFT_ARM_SEPARATION;
            case RIGHT_ARM -> CombatHit.Special.RIGHT_ARM_SEPARATION;
            case LEFT_LEG -> CombatHit.Special.LEFT_LEG_SEPARATION;
            case RIGHT_LEG -> CombatHit.Special.RIGHT_LEG_SEPARATION;
        };
    }

    /** Single server roll for an already-confirmed lethal death; null falls back to normal death. */
    @Nullable
    public static Result roll(@Nullable CombatOutcome outcome) {
        if (!eligible(outcome)) return null;
        float roll = ROLL.get().nextFloat();
        long seed = ROLL.get().nextLong();
        return resolve(outcome, roll, seed);
    }

    /** Pure decision for a given roll/seed, used by the production roll and deterministic tests. */
    @Nullable
    public static Result resolve(@Nullable CombatOutcome outcome, float roll, long seed) {
        float chance = probability(outcome);
        if (!(chance > 0F) || !Float.isFinite(roll) || roll < 0F || roll >= 1F || !(roll < chance)) return null;
        CombatHit hit = outcome.hit();
        CombatHit.Special special = specialFor(hit.part());
        if (special == CombatHit.Special.NONE) return null;
        float impulse = Math.clamp(outcome.effectiveStrength(), 0F, MAX_IMPULSE);
        return new Result(outcome.attacker(), outcome.target(), hit.part(), special,
                outcome.action(), outcome.weapon(), outcome.type(),
                outcome.healthLost(), outcome.effectiveStrength(), impulse, seed);
    }
}
