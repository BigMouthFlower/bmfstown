package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.domain.Events;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.leisure.FamiliarFaces;
import com.bmf.bmfstown.entity.domain.ThoughtText;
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
        boolean settled;
        final Map<UUID, Contribution> helpers = new HashMap<>();
        void add(UUID helper, boolean redirected, double damage, long tick) {
            var score=helpers.computeIfAbsent(helper,k -> new Contribution());
            if (redirected) score.protectedVictim=true;
            score.damage+=damage;
            score.first=Math.min(score.first,tick);
        }
    }
    private static final class Contribution {
        boolean protectedVictim;
        double damage;
        long first=Long.MAX_VALUE;
        void merge(Contribution other) {
            protectedVictim |= other.protectedVictim;
            damage+=other.damage; first=Math.min(first,other.first);
        }
    }
    private record Pair(UUID victim,UUID helper) {}
    private static final java.util.Comparator<Map.Entry<Pair,Contribution>> STRONGEST =
            java.util.Comparator.<Map.Entry<Pair,Contribution>,Boolean>comparing(e->e.getValue().protectedVictim).reversed()
            .thenComparing(java.util.Comparator.<Map.Entry<Pair,Contribution>>comparingDouble(e->e.getValue().damage).reversed())
            .thenComparingLong(e->e.getValue().first).thenComparing(e->e.getKey().victim).thenComparing(e->e.getKey().helper);
    private static UUID root(Map<UUID,UUID> parents, UUID id) {
        UUID current=id;
        while (!parents.getOrDefault(current,current).equals(current)) current=parents.get(current);
        while (!id.equals(current)) { UUID next=parents.put(id,current); id=next; }
        return current;
    }
    private static void connect(Map<UUID,UUID> parents,UUID a,UUID b) {
        UUID x=root(parents,a), y=root(parents,b); if(!x.equals(y)) parents.put(y,x);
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
        t.add(actor.getUUID(),true,0,level.getGameTime());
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
            com.bmf.bmfstown.notice.NoticeSources.residentHurt(level, victim, enemy);
        }
        if (!(event.getEntity() instanceof Mob enemy) || actor == enemy) return;
        var column = LEVELS.getOrDefault(level, Map.of()).get(enemy.getUUID());
        if (column == null) return;
        long now = level.getGameTime();
        column.forEach((victimId, threat) -> {
            if (level.getEntity(victimId) instanceof Resident victim
                    && (enemy.getTarget() == victim || threat.lastHit >= now - HIT_DANGER_TICKS)
                    && helper(victim, actor, threat)) {
                threat.add(actor.getUUID(),false,event.getNewDamage() + event.getReduction(net.neoforged.neoforge.common.damagesource.DamageContainer.Reduction.ABSORPTION),now);
                threat.latest = now;
            }
        });
    }

    /** Called only once the shield formation actually redirects a hostile arrow onto its protector. */
    public static void intercepted(ServerLevel level, Resident victim, Resident protector, Entity attacker) {
        if (!(attacker instanceof Mob enemy) || !danger(enemy, victim)) return;
        var t = record(level, enemy, victim);
        if (!helper(victim, protector, t)) return;
        t.add(protector.getUUID(),true,0,level.getGameTime());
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
        // Group only enemies, victims and helpers that actually share an encounter.
        Map<UUID,UUID> parents=new HashMap<>();
        active.forEach((enemy,column) -> column.forEach((victim,t) -> {
            connect(parents,enemy,victim);
            for (UUID helper:t.helpers.keySet()) connect(parents,enemy,helper);
        }));
        Map<UUID,Map<Pair,Contribution>> ready=new HashMap<>();
        Set<UUID> settled=new HashSet<>();
        active.forEach((enemyId, column) -> {
            Entity found = level.getEntity(enemyId);
            for (var row : column.entrySet()) {
                UUID id = row.getKey();
                var t = row.getValue();
                if (t.settled) settled.add(root(parents,id));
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
                if (found == null && !t.deathObserved) {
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
                if (t.settled && found instanceof Mob m && m.getTarget()!=null && m.getTarget().isAlive()) t.latest=now;
                if (t.safeSince < 0) t.safeSince = now;  // defeated or has really disengaged
                if (now - t.safeSince < QUIET_TICKS) {
                    if (t.wasTargeted || t.lastHit != Long.MIN_VALUE || !t.helpers.isEmpty()) stillInDanger.add(id);
                } else if (!t.helpers.isEmpty()) {
                    var candidates=ready.computeIfAbsent(root(parents,id), k->new HashMap<>());
                    t.helpers.forEach((helper,score)->candidates.computeIfAbsent(new Pair(id,helper),k->new Contribution()).merge(score));
                }
            }
        });
        Set<UUID> unsafe=new HashSet<>();
        for (UUID id:stillInDanger) unsafe.add(root(parents,id));
        for (UUID id:abandoned) unsafe.add(root(parents,id));
        for (UUID id:abandoned) active.values().forEach(column -> column.remove(id));
        for (var fight:ready.entrySet()) {
            UUID group=fight.getKey();
            if (unsafe.contains(group) || settled.contains(group)) continue;
            for (var candidate:fight.getValue().entrySet().stream().sorted(STRONGEST).toList()) {
                Pair pair=candidate.getKey();
                if (!(level.getEntity(pair.victim) instanceof Resident victim) || !victim.isAlive()
                        || !(level.getEntity(pair.helper) instanceof LivingEntity actor) || !actor.isAlive()
                        || actor.isSpectator() || HARMERS.getOrDefault(victim,Map.of())
                          .getOrDefault(pair.helper,Long.MIN_VALUE)>=now-FORGET_TICKS) continue;
                thank(level,victim,actor);
                settled.add(group);
                break;
            }
        }
        active.forEach((enemy,column)->column.forEach((victim,t)->{
            if (settled.contains(root(parents,victim))) t.settled=true;
        }));
        active.values().forEach(column -> column.values().removeIf(t ->
                t.latest == Long.MIN_VALUE || t.latest < now-FORGET_TICKS
                        || !t.settled && t.safeSince >= 0 && now - t.safeSince >= QUIET_TICKS && t.helpers.isEmpty()));
        // A dead opponent cannot return to the fight. The other live rows already carry the receipt;
        // leaving dead rows would spuriously bridge a later independent fight through the same helper.
        active.forEach((enemy,column)->column.values().removeIf(t->t.settled && t.deathObserved));
        active.values().removeIf(Map::isEmpty);
        if (active.isEmpty()) LEVELS.remove(level);
    }

    @Occurrence(value = "combat.ordinary_rescue", topic = "combat")
    private static void thank(ServerLevel level, Resident victim, LivingEntity actor) {
        if (!Events.hasRoom(victim,level,EventType.COMBAT_RESCUE_THANKS)
                || actor instanceof Resident r && !Events.hasRoom(r,level,EventType.COMBAT_RESCUE_HELPED)) return;
        if (actor instanceof Resident friend) {
            FamiliarFaces.afterSharedAction(level, victim, friend);
            var helped = victim.getName().copy().setStyle(net.minecraft.network.chat.Style.EMPTY);
            Events.happenWith(friend, level, EventType.COMBAT_RESCUE_HELPED, null,
                    new Events.Args(null, ThoughtText.label(helped), null, null, null, null, java.util.List.of(helped)));
        }
        Component name = actor.getName().copy().setStyle(net.minecraft.network.chat.Style.EMPTY);
        Component description = actor instanceof ServerPlayer ? Component.translatable("entity.bmfstown.rescue.player_name",name) : name;
        Events.happenWith(victim, level, EventType.COMBAT_RESCUE_THANKS, null,
                new Events.Args(null, ThoughtText.label(description), null, null, null, null, java.util.List.of(name)));
    }
}
