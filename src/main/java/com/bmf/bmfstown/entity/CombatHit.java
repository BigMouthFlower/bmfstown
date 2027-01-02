package com.bmf.bmfstown.entity;

import java.util.UUID;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.ThrownTrident;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Authoritative result of one resolved direct physical hit. Trauma is a local
 * score fed to later injury systems; it is never debited from vanilla health.
 */
public record CombatHit(Part part, Type type, Weapon weapon, Action action,
                        boolean armorWorn, boolean armorApplied, boolean protectedPart, float trauma) {
    public enum Part {
        HEAD, TORSO, LEFT_ARM, RIGHT_ARM, LEFT_LEG, RIGHT_LEG;

        /** Only worn equipment in this slot can locally protect the part; boots are not used. */
        public EquipmentSlot armorSlot() {
            return switch (this) {
                case HEAD -> EquipmentSlot.HEAD;
                case TORSO, LEFT_ARM, RIGHT_ARM -> EquipmentSlot.CHEST;
                case LEFT_LEG, RIGHT_LEG -> EquipmentSlot.LEGS;
            };
        }
    }

    /** Cutting, piercing and blunt differ only in how local armor affects transferred trauma. */
    public enum Type {
        CUT(0.55F), PIERCE(0.75F), BLUNT(0.90F);

        private final float protectedTransfer;

        Type(float protectedTransfer) {
            this.protectedTransfer = protectedTransfer;
        }

        public float transfer(boolean protectedPart) {
            return protectedPart ? protectedTransfer : 1.0F;
        }
    }

    /** Weapon identity is independent from damage type so future cut capability can differ. */
    public enum Weapon {
        SWORD(Action.NORMAL, Type.CUT, true),
        AXE(Action.OVERHEAD, Type.CUT, true),
        MACE(Action.OVERHEAD, Type.BLUNT, false),
        TRIDENT(Action.THRUST, Type.PIERCE, false),
        RANGED(Action.NORMAL, Type.PIERCE, false),
        FIST(Action.NORMAL, Type.BLUNT, false),
        OTHER(Action.NORMAL, Type.BLUNT, false);

        private final Action fallbackAction;
        private final Type defaultType;
        private final boolean cutCapable;

        Weapon(Action fallbackAction, Type defaultType, boolean cutCapable) {
            this.fallbackAction = fallbackAction;
            this.defaultType = defaultType;
            this.cutCapable = cutCapable;
        }

        public Action fallbackAction() {
            return fallbackAction;
        }

        public Type defaultType() {
            return defaultType;
        }

        public boolean cutCapable() {
            return cutCapable;
        }
    }

    /** Attack categories select torso/arm/leg weights; diagonal uses NORMAL. */
    public enum Action {
        NORMAL(Profile.NORMAL), HORIZONTAL(Profile.SWEEP), OVERHEAD(Profile.OVERHEAD),
        THRUST(Profile.THRUST), QUICK(Profile.QUICK);

        private final Profile profile;

        Action(Profile profile) {
            this.profile = profile;
        }

        public Profile profile() {
            return profile;
        }
    }

    /** Hit-location weights in head, torso, left arm, right arm, left leg, right leg order. */
    public enum Profile {
        NORMAL(10, 40, 15, 10), SWEEP(6, 36, 23, 6), OVERHEAD(22, 34, 17, 5),
        THRUST(8, 62, 9, 6), QUICK(6, 38, 18, 10);

        private final int head, torso, arm, leg;

        Profile(int head, int torso, int arm, int leg) {
            if (head + torso + 2 * (arm + leg) != 100) throw new IllegalArgumentException("Profile must sum to 100");
            this.head = head;
            this.torso = torso;
            this.arm = arm;
            this.leg = leg;
        }

        public Part select(int roll) {
            if (roll < 0 || roll >= 100) throw new IllegalArgumentException("Roll must be in [0,100)");
            if (roll < head) return Part.HEAD;
            if (roll < head + torso) return Part.TORSO;
            boolean left = (roll & 1) == 0;
            if (roll < head + torso + 2 * arm) return left ? Part.LEFT_ARM : Part.RIGHT_ARM;
            return left ? Part.LEFT_LEG : Part.RIGHT_LEG;
        }

        public int weight(Part part) {
            return switch (part) {
                case HEAD -> head;
                case TORSO -> torso;
                case LEFT_ARM, RIGHT_ARM -> arm;
                case LEFT_LEG, RIGHT_LEG -> leg;
            };
        }
    }

    public enum Guard { NONE, PARTIAL, FULL }

    /** Lethal-separation outcomes; append-only because the enum can be serialized by ordinal. */
    public enum Special { NONE, WAIST_SEPARATION, HEAD_SEPARATION, LEFT_ARM_SEPARATION,
        RIGHT_ARM_SEPARATION, LEFT_LEG_SEPARATION, RIGHT_LEG_SEPARATION }

    /** Identity, attack and damage type resolved before any body part is selected. */
    public record Attack(UUID attacker, UUID target, Weapon weapon, Action action, Type type) {
    }

    /**
     * Pre-damage snapshot. Part and worn equipment are captured before vanilla damages armor
     * or applies reductions, so a piece that breaks during this hit still protected it.
     */
    public record Contact(Attack attack, Part part, boolean armorWorn, boolean armorBypass) {
        /** @param armorReduced vanilla armor reduction actually applied to this hit. */
        public CombatHit resolve(float healthLost, float armorReduced) {
            if (!(healthLost > 0F) || !Float.isFinite(healthLost)) return null;
            boolean applied = Float.isFinite(armorReduced) && armorReduced > 0F;
            boolean covered = armorWorn && !armorBypass && applied;
            float trauma = healthLost * attack.type().transfer(covered);
            return new CombatHit(part, attack.type(), attack.weapon(), attack.action(),
                    armorWorn, applied, covered, Float.isFinite(trauma) && trauma > 0F ? trauma : 0F);
        }
    }

    // Dedicated stream: never consumes level, combat, loot or perk random sequences.
    private static final ThreadLocal<java.util.Random> ROLL = ThreadLocal.withInitial(() -> new java.util.Random());

    /** Classify a direct physical hit; null for fire, hunger, poison, drowning and other non-physical damage. */
    public static Attack attack(Resident target, DamageSource source) {
        if (source == null || nonPhysical(source)) return null;
        UUID attacker = source.getEntity() == null ? null : source.getEntity().getUUID();
        var direct = source.getDirectEntity();
        if (direct instanceof AbstractArrow arrow) {
            Weapon weapon = arrow instanceof ThrownTrident ? Weapon.TRIDENT : Weapon.RANGED;
            return new Attack(attacker, target.getUUID(), weapon, weapon.fallbackAction(), Type.PIERCE);
        }
        if (direct instanceof Projectile && source.is(DamageTypeTags.IS_PROJECTILE)) {
            // Non-arrow physical projectiles (for example modded bullets) are not automatically piercing.
            return new Attack(attacker, target.getUUID(), Weapon.OTHER, Action.NORMAL, Type.BLUNT);
        }
        if (direct instanceof LivingEntity living && direct == source.getEntity()) {
            ItemStack held = living.getMainHandItem();
            Weapon weapon = weaponOf(held);
            CombatHit.Action recorded = direct instanceof Resident resident ? resident.activeStroke(target) : null;
            Action action = recorded != null ? recorded : weapon.fallbackAction();
            Type type = weapon.defaultType();
            if (weapon == Weapon.SWORD && action == Action.THRUST) type = Type.PIERCE;
            return new Attack(attacker, target.getUUID(), weapon, action, type);
        }
        return null;
    }

    /** Snapshot for an actual damaging hit (call only after attack() returned non-null). */
    public static Contact contact(Attack attack, Resident target, DamageSource source) {
        Part part = attack.action().profile().select(ROLL.get().nextInt(100));
        EquipmentSlot slot = part.armorSlot();
        boolean worn = coversSlot(target.getItemBySlot(slot), slot);
        boolean bypass = source != null && source.is(DamageTypeTags.BYPASSES_ARMOR);
        return new Contact(attack, part, worn, bypass);
    }

    /** Convenience for tests and direct callers; returns null for non-physical sources. */
    public static Contact contact(Resident target, DamageSource source) {
        Attack attack = attack(target, source);
        return attack == null ? null : contact(attack, target, source);
    }

    public static Weapon weaponOf(ItemStack held) {
        if (held == null || held.isEmpty()) return Weapon.FIST;
        if (held.is(ItemTags.SWORDS)) return Weapon.SWORD;
        if (held.is(ItemTags.AXES)) return Weapon.AXE;
        if (held.is(Items.MACE)) return Weapon.MACE;
        if (held.is(Items.TRIDENT)) return Weapon.TRIDENT;
        return Weapon.OTHER;
    }

    /** Equipment counts only if the item actually supplies armor in the part's slot. */
    public static boolean coversSlot(ItemStack stack, EquipmentSlot slot) {
        if (stack == null || stack.isEmpty() || slot == null) return false;
        for (var entry : stack.getAttributeModifiers().modifiers()) {
            if (entry.attribute().is(Attributes.ARMOR) && entry.slot().test(slot)) return true;
        }
        return false;
    }

    static boolean nonPhysical(DamageSource source) {
        return source.is(DamageTypeTags.IS_FIRE) || source.is(DamageTypeTags.IS_EXPLOSION)
                || source.is(DamageTypeTags.IS_FALL) || source.is(DamageTypeTags.IS_FREEZING)
                || source.is(DamageTypeTags.IS_LIGHTNING) || source.is(DamageTypeTags.IS_DROWNING)
                || source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)
                || source.is(DamageTypes.MAGIC) || source.is(DamageTypes.INDIRECT_MAGIC)
                || source.is(DamageTypes.THORNS) || source.is(DamageTypes.STARVE)
                || source.is(DamageTypes.WITHER) || source.is(DamageTypes.WITHER_SKULL)
                || source.is(DamageTypes.CACTUS) || source.is(DamageTypes.DRY_OUT)
                || source.is(DamageTypes.SWEET_BERRY_BUSH) || source.is(DamageTypes.FREEZE)
                || source.is(DamageTypes.HOT_FLOOR) || source.is(DamageTypes.SONIC_BOOM)
                || source.is(DamageTypes.SPIT) || source.is(DamageTypes.CRAMMING)
                || source.is(DamageTypes.FLY_INTO_WALL) || source.is(DamageTypes.FALLING_ANVIL)
                || source.is(DamageTypes.FALLING_BLOCK) || source.is(DamageTypes.FALLING_STALACTITE)
                || source.is(DamageTypes.STALAGMITE) || source.is(DamageTypes.FELL_OUT_OF_WORLD)
                || source.is(DamageTypes.GENERIC_KILL);
    }
}
