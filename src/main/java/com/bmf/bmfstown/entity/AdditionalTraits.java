package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.entity.profile.TraitType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.Sheep;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;

/** Derived trait effects do not mutate the underlying personality or equipment. */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class AdditionalTraits {
    private AdditionalTraits() {}
    private static final ResourceLocation CASE_ARMOR = ResourceLocation.fromNamespaceAndPath("bmfstown", "man_in_case_armor");

    // Candidate values, not new permanent design constraints.
    public static final int FIRST_TRANSFORMATION_CHANCE = 1000;
    public static final int COURAGE_DELTA = 50;
    public static int effectiveAxis(Resident resident, PersonalityAxis axis, int base) {
        var trait = resident.getTraitState().trait();
        int delta = trait == TraitType.MAN_IN_CASE && axis == PersonalityAxis.SOCIAL ? -50
                : trait == TraitType.QUIXOTE && axis == PersonalityAxis.COURAGE ? COURAGE_DELTA : 0;
        return PersonalityAxis.clampAxis(base + delta);
    }
    private static boolean storm(Resident r) {
        return r.getTraitState().hasTrait(TraitType.FRANKENSTEIN) && r.level().isThundering();
    }
    private static void modifier(net.minecraft.world.entity.ai.attributes.AttributeInstance attr,
                                 ResourceLocation id, boolean active, double value, AttributeModifier.Operation op) {
        if (attr == null) return;
        if (active) {
            if (attr.getModifier(id) == null) attr.addTransientModifier(new AttributeModifier(id, value, op));
        } else attr.removeModifier(id);
    }
    public static void tick(Resident r, ServerLevel level) {
        modifier(r.getAttribute(Attributes.ARMOR), CASE_ARMOR,
                r.getTraitState().hasTrait(TraitType.MAN_IN_CASE), 2, AttributeModifier.Operation.ADD_VALUE);

        if (r.getTraitState().hasTrait(TraitType.MAN_IN_CASE) && r.tickCount % 120 == 0
                && r.isUnderThreat() && !r.isSleeping() && r.isAlive()) caution(r, level);
        if (r.getTraitState().hasTrait(TraitType.QUIXOTE) && r.tickCount % 1200 == 0
                && r.getRandom().nextInt(8) == 0 && r.isFreeStrolling() && !r.isLifeGestureUnsafe()) {
            // Observe a harmless animal and rehearse a single swing. Never set attack targets or deal damage.
            level.getEntitiesOfClass(Sheep.class, r.getBoundingBox().inflate(8),
                    s -> s.isAlive() && r.hasLineOfSight(s)).stream()
                    .min(java.util.Comparator.comparingDouble(r::distanceToSqr))
                    .ifPresent(s -> {
                        rehearse(r, level, s);
                    });
        }
    }

    @com.bmf.bmfstown.event.Occurrence(value="trait.case.caution", topic="life.trait")
    private static void caution(Resident r,ServerLevel level) {
        com.bmf.bmfstown.entity.domain.Events.happen(r,level,
                com.bmf.bmfstown.entity.domain.EventType.CASE_CAUTION);
    }

    @com.bmf.bmfstown.event.Occurrence(value="trait.quixote.rehearse", topic="life.trait")
    private static void rehearse(Resident r, ServerLevel level, Sheep s) {
        r.getLookControl().setLookAt(s, 40, 30);
        r.swing(InteractionHand.MAIN_HAND, true);
        com.bmf.bmfstown.entity.domain.Events.happen(r, level,
                com.bmf.bmfstown.entity.domain.EventType.QUIXOTE_ADVENTURE);
    }

    @SubscribeEvent
    public static void resistStorm(LivingIncomingDamageEvent event) {
        if (event.getEntity().level().isClientSide()) return;
        // A bow does not use the wielder's melee attack attribute. Attribute both
        // projectiles and melee to their actual owner, once, at the same damage stage.
        if (event.getSource().getEntity() instanceof Resident attacker && attacker != event.getEntity() && storm(attacker))
            event.setAmount(event.getAmount() * 2f);
        if (event.getEntity() instanceof Resident r && storm(r)
                && !event.getSource().is(net.minecraft.tags.DamageTypeTags.BYPASSES_INVULNERABILITY))
            event.setAmount(event.getAmount() * 0.4f);
    }
    /** At the last vanilla point before the dead flag; other cancelled deaths never reach this. */
    public static boolean reviveBeforeClaim(Resident r) {
        if (!(r.level() instanceof ServerLevel level) || r.isRemoved()) return false;
        boolean already = r.getTraitState().hasTrait(TraitType.FRANKENSTEIN);
        if (already ? !level.isThundering() : r.getRandom().nextInt(FIRST_TRANSFORMATION_CHANCE) != 0)
            return false;
        if (!already) r.getTraitState().becomeFrankenstein(r);
        r.setHealth(r.getMaxHealth());
        // Render a real vanilla bolt to clients, without environmental strike effects.
        // Using visualOnly alone still powers rods and cleans copper on the server.
        LightningBolt bolt = new LightningBolt(EntityType.LIGHTNING_BOLT, level) {
            @Override public void tick() { if (tickCount >= 12) discard(); }
        };
        bolt.setVisualOnly(true);
        bolt.moveTo(r.position());
        level.addFreshEntity(bolt);
        r.syncClient();
        return true;
    }
}
