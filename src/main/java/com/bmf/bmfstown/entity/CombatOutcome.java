package com.bmf.bmfstown.entity;

import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import org.jetbrains.annotations.Nullable;

/**
 * Server-domain record of one resolved attack against a resident. It carries
 * context and guard outcomes independently from presentation packets; future
 * injury, logging or remains systems can consume it without reading cues.
 */
public record CombatOutcome(UUID attacker, UUID target,
                            CombatHit.Action action, CombatHit.Weapon weapon, CombatHit.Type type,
                            CombatHit.Guard guard, float healthLost, float effectiveStrength, float armorReduced,
                            float blockedDamage, boolean shieldBroken, boolean shieldDisabled,
                            boolean lethal, CombatHit.Special special, @Nullable CombatHit hit) {
    /**
     * healthLost is the real health removed (clamped by remaining health).
     * effectiveStrength is the blow power left after defense and before that clamp;
     * it is tracked separately so lethal overkill is not misread as a light attack.
     */
    private static final CopyOnWriteArrayList<Consumer<CombatOutcome>> OBSERVERS = new CopyOnWriteArrayList<>();

    /** Reserved integration point for later injury, logging or remains systems; no production subscriber yet. */
    public static AutoCloseable observe(Consumer<CombatOutcome> observer) {
        if (observer == null) throw new IllegalArgumentException("observer");
        OBSERVERS.add(observer);
        return () -> OBSERVERS.remove(observer);
    }

    static void publish(CombatOutcome outcome) {
        for (Consumer<CombatOutcome> observer : OBSERVERS) observer.accept(outcome);
    }

    /**
     * Guard classification uses the actual shield result at the block stage, not later
     * health loss: remaining post-block damage can still be absorbed, resisted or reduced.
     */
    public static CombatHit.Guard guardAfterBlock(boolean blocked, float remainingAfterBlock) {
        if (!blocked) return CombatHit.Guard.NONE;
        return Float.isFinite(remainingAfterBlock) && remainingAfterBlock > 0F
                ? CombatHit.Guard.PARTIAL : CombatHit.Guard.FULL;
    }
}
