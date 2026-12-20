package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.domain.Events;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.leisure.FamiliarFaces;
import com.bmf.bmfstown.social.DialogEngine;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

/** Evidence of ordinary combat assistance. It does not affect combat or produce a "saved a life" memory. */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class CombatRescue {
    private static final int CHECK_INTERVAL = 10;
    private static final int QUIET_TICKS = 60;
    private static final int HIT_DANGER_TICKS = 100;
    private static final int FORGET_TICKS = 600;
    public static final String THANKS = "dialog.bmfstown.combat_rescue.thanks";

    // Only recent combatants, not saved in the world. Unloading is not a defeat or credit.
    private static final Map<ServerLevel, Map<UUID, Map<UUID, Threat>>> LEVELS = new WeakHashMap<>();
    private static final Map<Resident, Map<UUID, Long>> HARMERS = new WeakHashMap<>();
    private static final class Threat {
        UUID provoker;
        long latest, lastHit = Long.MIN_VALUE, safeSince = -1;
        boolean wasTargeted, deathObserved;
        final Set<UUID> helpers = new HashSet<>();
    }

    private CombatRescue() {}

    private static boolean danger(Mob enemy, Resident resident) {
        return enemy.isAlive() && resident.isAlive() && !resident.isSpectator() && !enemy.isAlliedTo(resident)
                && (!(enemy instanceof Resident other) || !Resident.isSameTown(resident, other));
    }

    private static boolean helper(Resident resident, Entity actor, Threat t) {
        if (actor == null || actor == resident || !actor.isAlive() || actor.isSpectator()
                || actor.getUUID().equals(t.provoker)) return false;
        // The last attacker can change when an unrelated mob hits the victim.
        if (HARMERS.getOrDefault(resident, Map.of()).getOrDefault(actor.getUUID(), Long.MIN_VALUE)
                >= resident.level().getGameTime() - FORGET_TICKS) return false;
        // Do not credit the person who attacked the supposed beneficiary in this encounter.
        if (resident.getLastHurtByMob() == actor
                && resident.tickCount - resident.getLastHurtByMobTimestamp() <= HIT_DANGER_TICKS) return false;
        return actor instanceof ServerPlayer || actor instanceof Resident warrior
                && warrior.getIdentity().profession() == ProfessionType.WARRIOR
                && Resident.isSameTown(resident, warrior);
    }

    private static Threat record(ServerLevel level, Mob enemy, Resident resident) {
        Map<UUID, Threat> column = LEVELS.computeIfAbsent(level, l -> new HashMap<>())
                .computeIfAbsent(enemy.getUUID(), id -> new HashMap<>());
        return column.computeIfAbsent(resident.getUUID(), id -> {
            Threat t = new Threat();
            var source = enemy.getLastHurtByMob();
            if (source != null && enemy.tickCount - enemy.getLastHurtByMobTimestamp() <= HIT_DANGER_TICKS)
                t.provoker = source.getUUID();
            t.latest = level.getGameTime();
            return t;
        });
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void targeting(LivingChangeTargetEvent event) {
        if (!(event.getEntity() instanceof Mob enemy) || !(enemy.level() instanceof ServerLevel level)) return;
        var next = event.getNewAboutToBeSetTarget();
        if (next instanceof Resident victim && danger(enemy, victim)) record(level, enemy, victim);
    }

    /** Only called after a real taunt has moved the attack off the beneficiary. */
    static void redirected(ServerLevel level, Mob enemy, Resident victim, LivingEntity actor) {
        if (!danger(enemy, victim) || enemy.getTarget() != actor) return;
        var t = record(level, enemy, victim);
        if (!helper(victim, actor, t)) return;
        t.wasTargeted = true;
        t.helpers.add(actor.getUUID());
        t.latest = level.getGameTime();
        t.safeSince = -1;
    }

    @SubscribeEvent
    public static void hit(LivingDamageEvent.Post event) {
        if (!(event.getEntity().level() instanceof ServerLevel level)
                || (event.getNewDamage() <= 0 && event.getReduction(
                    net.neoforged.neoforge.common.damagesource.DamageContainer.Reduction.ABSORPTION) <= 0)) return;
        var actor = event.getSource().getEntity();
        if (event.getEntity() instanceof Resident injured && (actor instanceof ServerPlayer || actor instanceof Resident)) {
            long time = level.getGameTime();
            var harm = HARMERS.computeIfAbsent(injured, r -> new HashMap<>());
            harm.values().removeIf(t -> t < time - FORGET_TICKS);
            harm.put(actor.getUUID(), time);
        }
        if (event.getEntity() instanceof Resident victim && actor instanceof Mob enemy && danger(enemy, victim)) {
            var t = record(level, enemy, victim);
            t.latest = t.lastHit = level.getGameTime();
            t.safeSince = -1;
        }
        if (!(event.getEntity() instanceof Mob enemy) || actor == enemy) return;
        var column = LEVELS.getOrDefault(level, Map.of()).get(enemy.getUUID());
        if (column == null) return;
        long now = level.getGameTime();
        column.forEach((victimId, threat) -> {
            if (level.getEntity(victimId) instanceof Resident victim
                    && (enemy.getTarget() == victim || threat.lastHit >= now - HIT_DANGER_TICKS)
                    && helper(victim, actor, threat)) {
                threat.helpers.add(actor.getUUID());
                threat.latest = now;
            }
        });
    }

    /** Called only once the shield formation actually redirects a hostile arrow onto its protector. */
    public static void intercepted(ServerLevel level, Resident victim, Resident protector, Entity attacker) {
        if (!(attacker instanceof Mob enemy) || !danger(enemy, victim)) return;
        var t = record(level, enemy, victim);
        if (!helper(victim, protector, t)) return;
        t.helpers.add(protector.getUUID());
        t.latest = t.lastHit = level.getGameTime();
        t.safeSince = -1;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void threatDied(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof Mob enemy) || !(enemy.level() instanceof ServerLevel level)) return;
        var col = LEVELS.getOrDefault(level, Map.of()).get(enemy.getUUID());
        if (col != null) col.values().forEach(t -> t.deathObserved = true);
    }

    @SubscribeEvent
    public static void settle(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        long now = level.getGameTime();
        if (now % CHECK_INTERVAL != 0) return;
        var active = LEVELS.get(level);
        if (active == null) return;
        Set<UUID> stillInDanger = new HashSet<>();
        Set<UUID> abandoned = new HashSet<>();
        Map<UUID, Set<UUID>> ready = new HashMap<>();
        active.forEach((enemyId, column) -> {
            Entity found = level.getEntity(enemyId);
            for (var row : column.entrySet()) {
                UUID id = row.getKey();
                var t = row.getValue();
                if (!(level.getEntity(id) instanceof Resident victim) || !victim.isAlive()) {
                    t.latest = Long.MIN_VALUE;
                    continue;
                }
                if (found instanceof Mob enemy && enemy.getTarget() == victim && danger(enemy, victim)) {
                    t.wasTargeted = true;
                    t.latest = now;
                    t.safeSince = -1;
                    stillInDanger.add(id);
                    continue;
                }
                if (found != null && found.isAlive()) t.deathObserved = false;
                if (found == null && t.safeSince < 0 && !t.deathObserved) {
                    // A missing entity without a death receipt is not a successful rescue.
                    if (t.wasTargeted || t.lastHit != Long.MIN_VALUE) {
                        if (t.latest < now - FORGET_TICKS) abandoned.add(id);
                        else stillInDanger.add(id);
                    }
                    continue;
                }
                if (found != null && found.isAlive() && t.lastHit >= now - HIT_DANGER_TICKS) {
                    stillInDanger.add(id);
                    continue;
                }
                if (t.safeSince < 0) t.safeSince = now;  // defeated or has really disengaged
                if (now - t.safeSince < QUIET_TICKS) {
                    if (t.wasTargeted || t.lastHit != Long.MIN_VALUE || !t.helpers.isEmpty()) stillInDanger.add(id);
                } else if (!t.helpers.isEmpty()) {
                    ready.computeIfAbsent(id, k -> new HashSet<>()).addAll(t.helpers);
                }
            }
        });
        for (UUID lost : abandoned) active.values().forEach(column -> column.remove(lost));
        ready.forEach((id, helpers) -> {
            if (abandoned.contains(id) || stillInDanger.contains(id) || !(level.getEntity(id) instanceof Resident victim)) return;
            // Multiple threatening enemies can be resolved together; one acknowledgement per beneficiary.
            boolean thanked = false;
            for (UUID helperId : helpers.stream().sorted().toList()) {
                if (!(level.getEntity(helperId) instanceof LivingEntity actor) || !actor.isAlive()
                        || HARMERS.getOrDefault(victim, Map.of()).getOrDefault(helperId, Long.MIN_VALUE)
                            >= now - FORGET_TICKS) continue;
                thank(level, victim, actor, !thanked);
                thanked = true;
            }
            active.values().forEach(column -> { var t = column.get(id); if (t != null) t.helpers.clear(); });
        });
        active.values().forEach(column -> column.values().removeIf(t ->
                t.latest == Long.MIN_VALUE || t.safeSince < 0 && t.latest < now - FORGET_TICKS
                        || t.safeSince >= 0 && now - t.safeSince >= QUIET_TICKS && t.helpers.isEmpty()));
        active.values().removeIf(Map::isEmpty);
        if (active.isEmpty()) LEVELS.remove(level);
    }

    @Occurrence(value = "combat.ordinary_rescue", topic = "combat")
    private static void thank(ServerLevel level, Resident victim, LivingEntity actor, boolean present) {
        if (actor instanceof Resident friend) FamiliarFaces.afterSharedAction(level, victim, friend);
        if (!present || !Events.happen(victim, level, EventType.COMBAT_RESCUE_THANKS)) return;
        if (!Language.getInstance().getOrDefault(THANKS, "").isBlank())
            DialogEngine.sayOrdinary(victim, Component.translatable(THANKS, actor.getDisplayName()));
    }
}
