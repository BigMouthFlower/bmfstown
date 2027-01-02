package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.network.CombatCue;
import com.bmf.bmfstown.network.CombatCue.Kind;
import com.bmf.bmfstown.network.CombatDismemberCue;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.damagesource.DamageContainer;
import net.neoforged.neoforge.network.PacketDistributor;

/** Presentation derived from authoritative outcomes. No damage, sound, durable state or gameplay RNG. */
public final class CombatSignals {
    private CombatSignals() {}
    record Strike(Kind kind, int variant) {}
    /** Cosmetic deck: no level/entity RNG, no clock or entity ID as a selector. */
    static final class SwordDeck {
        private static final Kind[] MOVES = {Kind.SWORD_DIAGONAL, Kind.SWORD_HORIZONTAL,
                Kind.SWORD_QUICK, Kind.THRUST, Kind.SWORD_HEAVY};
        private static final int[] WEIGHTS = {30,25,20,15,10};
        private final java.util.SplittableRandom rng = new java.util.SplittableRandom();
        private Strike queued;
        private Kind last;
        private int weight(int i) { return WEIGHTS[i] * (MOVES[i] == last ? 1 : 4); }
        Strike peek() {
            if (queued != null) return queued;
            int total=0;
            for (int i=0;i<MOVES.length;i++) total+=weight(i);
            int draw=rng.nextInt(total);
            for (int i=0;i<MOVES.length;i++) {
                draw-=weight(i);
                if (draw<0) return queued=new Strike(MOVES[i],rng.nextInt(Integer.MAX_VALUE));
            }
            throw new AssertionError();
        }
        void commit(Strike s) {
            if (s == queued) { last=s.kind(); queued=null; }
        }
    }

    // Allocated only on the logical server thread; a new connection resets the receiver.
    private static long sequence;
    private static void send(Resident r, Kind k, Vec3 direction, float force) {
        send(r,k,direction,force,0);
    }
    private static void send(Resident r, Kind k, Vec3 direction, float force, int variant) {
        send(r,k,direction,force,variant,0F,null);
    }
    private static void send(Resident r, Kind k, Vec3 direction, float force, int variant, float healthLost, CombatHit hit) {
        if (!(r.level() instanceof ServerLevel)) return;
        Vec3 dir = direction.normalize();
        if (dir.lengthSqr() < 0.0001D) dir = r.getLookAngle();
        PacketDistributor.sendToPlayersTrackingEntity(r, new CombatCue(r.getId(), r.getUUID(), ++sequence, k,
            (float)dir.x, (float)dir.y, (float)dir.z, Mth.clamp(force, 0F, 1F),variant,healthLost,hit));
    }

    // Session-only state per resident; no target reservation, gameplay timer, or queued attack.
    record Plan(int targetId, ItemStack main, ItemStack off, Strike strike) {
        boolean matches(Resident r, Entity target) {
            return target.getId() == targetId && main == r.getMainHandItem() && off == r.getOffhandItem();
        }
    }

    private static Strike choice(Resident r) {
        ItemStack item=r.getMainHandItem();
        if (item.is(ItemTags.SWORDS)) {
            if (r.swordDeck==null) r.swordDeck=new SwordDeck();
            return r.swordDeck.peek();
        }
        return item.is(ItemTags.AXES) ? new Strike(Kind.AXE,0) : item.is(Items.MACE) ? new Strike(Kind.MACE,0) : null;
    }

    static void cancel(Resident r) {
        if (r.meleeVisualPlan == null) return;
        r.meleeVisualPlan = null;
        signalPlan(r, Kind.CANCEL, 0, 0);
    }

    private static void signalPlan(Resident r, Kind event, int variant, int remainingTicks) {
        if (r.level() instanceof ServerLevel)
            PacketDistributor.sendToPlayersTrackingEntity(r, new CombatCue(r.getId(), r.getUUID(), ++sequence,
                    event, variant, remainingTicks, 0, 0, event==Kind.PREPARE?r.meleeVisualPlan.strike().variant():0));
    }

    static void prepare(Resident r, LivingEntity target, int remaining) {
        if (!(r.level() instanceof ServerLevel)) return;
        Plan p = r.meleeVisualPlan;
        if (p != null && p.matches(r,target)) return;
        cancel(r);
        Strike pick = choice(r);
        Kind k = pick==null?null:pick.kind();
        if (k == null) return;
        // The predicted ready tick is stable while the vanilla clock counts down.
        // Start only when the chosen swing needs its windup; retain recovery from the previous one.
        int lead = switch (k) {
            case SWORD_QUICK -> 4;
            case THRUST -> 5;
            case SWORD_DIAGONAL -> 6;
            case SWORD_HORIZONTAL -> 7;
            case SWORD_HEAVY, AXE -> 9;
            case MACE -> 10;
            default -> 0;
        };
        if (remaining > lead) return;
        r.meleeVisualPlan = new Plan(target.getId(),r.getMainHandItem(),r.getOffhandItem(),pick);
        signalPlan(r,Kind.PREPARE,k.ordinal(),remaining);
    }

    static Strike beginStrike(Resident r, Entity target) {
        Plan p = r.meleeVisualPlan;
        if (p != null && p.matches(r,target)) {
            r.meleeVisualPlan = null;
            if (r.swordDeck!=null) r.swordDeck.commit(p.strike());
            return p.strike();
        }
        cancel(r);
        Strike pick=choice(r);
        if (pick!=null && r.swordDeck!=null) r.swordDeck.commit(pick);
        return pick;
    }

    /** The active melee attempt saw blockedByShield for this exact defender. */
    static void rebound(Resident r, Entity defender) {
        send(r, Kind.REBOUND, r.getBoundingBox().getCenter().subtract(defender.getBoundingBox().getCenter()), 1F);
    }

    static void attack(Resident r, Entity target, Strike pick, boolean contact) {
        Kind k = pick==null?null:pick.kind();
        if (k != null) send(r, k, target.getBoundingBox().getCenter().subtract(r.getBoundingBox().getCenter()),
                !contact ? 0F : k == Kind.MACE || k == Kind.AXE || k == Kind.SWORD_HEAVY ? .95F : .65F,pick.variant());
    }

    /** Called once per actual vanilla bow/crossbow volley that added at least one projectile. */
    public static void released(Resident r, ItemStack weapon) {
        if (weapon.getItem() instanceof net.minecraft.world.item.CrossbowItem)
            send(r, Kind.CROSSBOW, r.getLookAngle(), .7F);
        else if (weapon.getItem() instanceof net.minecraft.world.item.BowItem)
            send(r, Kind.BOW, r.getLookAngle(), .6F);
    }

    static CombatHit.Action action(Strike pick) {
        if (pick == null) return null;
        return switch (pick.kind()) {
            case SWORD_HORIZONTAL -> CombatHit.Action.HORIZONTAL;
            case SWORD_HEAVY, AXE, MACE -> CombatHit.Action.OVERHEAD;
            case THRUST -> CombatHit.Action.THRUST;
            case SWORD_QUICK -> CombatHit.Action.QUICK;
            default -> CombatHit.Action.NORMAL;
        };
    }

    private static Vec3 direction(Resident r, DamageSource source) {
        if (source.getDirectEntity() instanceof Projectile p && p.getDeltaMovement().lengthSqr() > 1.0E-8)
            return p.getDeltaMovement().normalize();
        Entity direct = source.getDirectEntity();
        if (direct != null)
            return r.getBoundingBox().getCenter().subtract(direct.getBoundingBox().getCenter()).normalize();
        return r.getLookAngle().reverse();
    }
    static void block(Resident r, DamageContainer d) {
        Vec3 impulse = direction(r, d.getSource());
        // Side from the defender's own frame. Source on its right contacts the right edge.
        Vec3 right = new Vec3(-r.getLookAngle().z, 0, r.getLookAngle().x);
        Kind kind = impulse.y > .32D ? Kind.BLOCK_LOW
                : impulse.reverse().dot(right) > .02D ? Kind.BLOCK_RIGHT : Kind.BLOCK_LEFT;
        send(r, kind, impulse, Math.min(1F,.38F + d.getBlockedDamage() / 14F));
    }

    static void afterDamage(Resident r, DamageContainer d, CombatOutcome outcome) {
        CombatHit hit = outcome.hit();
        float protection = outcome.armorReduced();
        float healthLost = outcome.healthLost();
        Kind k;
        if (protection > 0F) k = Kind.ARMOR;
        else if (healthLost > 0F && hit != null) {
            boolean mace = outcome.weapon() == CombatHit.Weapon.MACE;
            k = mace || healthLost >= 7F ? Kind.HEAVY_HIT : Kind.HIT;
        } else return;
        send(r, k, direction(r, d.getSource()), Mth.clamp(.35F + Math.max(healthLost, protection) / 14F, .35F, 1F),
                0, hit == null ? 0F : healthLost, hit);
    }

    static void shieldBroken(Resident r, DamageContainer d) {
        send(r, Kind.BREAK, d == null ? r.getLookAngle().reverse() : direction(r,d.getSource()), .9F);
    }
    static void disabled(Resident r, LivingEntity attacker) {
        send(r, Kind.DISABLE, r.position().subtract(attacker.position()), .8F);
    }

    /**
     * Explicit visual call interface for an already-authoritative lethal-bisection result.
     * Kept for the P2 fixture path; real lethal deaths use {@link #dismemberment}.
     */
    public static void waistSeparation(Resident target, LivingEntity attacker, Bisection result) {
        if (target == null || result == null || !(target.level() instanceof ServerLevel)) return;
        Vec3 direction = attacker != null
                ? target.getBoundingBox().getCenter().subtract(attacker.getBoundingBox().getCenter())
                : target.getLookAngle().reverse();
        if (direction.lengthSqr() < 1e-6) direction = target.getLookAngle().reverse();
        direction = direction.normalize();
        float strength = Mth.clamp(result.strength() / 18F, .22F, 1F);
        CombatHit hit = new CombatHit(CombatHit.Part.TORSO, result.action() == CombatHit.Action.THRUST
                ? CombatHit.Type.PIERCE : CombatHit.Type.CUT, result.weapon(), result.action(),
                false, false, false, 0F);
        int attackerId = attacker == null ? 0 : attacker.getId();
        PacketDistributor.sendToPlayersTrackingEntity(target, new CombatCue(target.getId(), target.getUUID(),
                ++sequence, Kind.BISECTION, (float) direction.x, (float) direction.y, (float) direction.z,
                strength, 0, Math.max(0F, result.strength()), hit, attackerId));
    }

    /**
     * Sends one self-contained lethal-dismemberment cue to tracking clients. Reads only:
     * it never adds damage, kills, drops items or changes equipment. Equipment and pose
     * are captured here because death drops clear the real slots in the same tick.
     */
    public static void dismemberment(Resident target, DamageSource source, Dismemberment.Result result) {
        if (target == null || result == null || !(target.level() instanceof ServerLevel)) return;
        Vec3 direction = source == null ? null : direction(target, source);
        if (!finite(direction) || direction.lengthSqr() < 1e-6) direction = target.getLookAngle().reverse();
        if (!finite(direction) || direction.lengthSqr() < 1e-6) direction = new Vec3(0, 0, 1);
        direction = direction.normalize();
        LivingEntity attacker = null;
        if (source != null) {
            if (source.getEntity() instanceof LivingEntity living) attacker = living;
            else if (source.getDirectEntity() instanceof LivingEntity living) attacker = living;
        }
        Vec3 look = attacker != null ? attacker.getLookAngle() : direction;
        if (!finite(look) || look.lengthSqr() < 1e-6) look = direction;
        look = look.normalize();
        ItemStack head = capture(target, EquipmentSlot.HEAD);
        ItemStack chest = capture(target, EquipmentSlot.CHEST);
        ItemStack legs = capture(target, EquipmentSlot.LEGS);
        ItemStack feet = capture(target, EquipmentSlot.FEET);
        ItemStack main = capture(target, EquipmentSlot.MAINHAND);
        ItemStack off = capture(target, EquipmentSlot.OFFHAND);
        String skin = target.getSkinId() == null ? "" : target.getSkinId();
        boolean leftHanded = target.getMainArm() == HumanoidArm.LEFT;
        PacketDistributor.sendToPlayersTrackingEntity(target, new CombatDismemberCue(
                target.getId(), target.getUUID(), ++sequence,
                result.special(), result.part(), result.action(), result.weapon(), result.type(),
                result.healthLost(), result.effectiveStrength(), result.impulse(), result.seed(),
                (float) direction.x, (float) direction.y, (float) direction.z,
                (float) look.x, (float) look.y, (float) look.z,
                (float) target.getX(), (float) target.getY(), (float) target.getZ(),
                target.yBodyRot, skin, leftHanded,
                head, chest, legs, feet, main, off,
                attacker == null ? 0 : attacker.getId()));
    }

    private static ItemStack capture(LivingEntity entity, EquipmentSlot slot) {
        ItemStack stack = entity.getItemBySlot(slot);
        return stack.isEmpty() ? ItemStack.EMPTY : stack.copyWithCount(1);
    }

    private static boolean finite(Vec3 v) {
        return v != null && Double.isFinite(v.x) && Double.isFinite(v.y) && Double.isFinite(v.z);
    }
}
