package com.bmf.bmfstown.mixin;

import com.bmf.bmfstown.entity.Resident;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Suppress only the two defender impulses of an intact, grounded melee block. */
@Mixin(LivingEntity.class)
abstract class ResidentShieldImpulseMixin {
    @WrapOperation(method = "hurt", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;knockback(DDD)V"), require = 1, allow = 1)
    private void bmf$bracedHurt(LivingEntity defender, double strength, double dx, double dz,
            Operation<Void> original, DamageSource source, float originalDamage) {
        if (!(defender instanceof Resident r) || !r.bracedAgainstHurtImpulse(source))
            original.call(defender, strength, dx, dz);
    }

    @WrapOperation(method = "blockedByShield", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;knockback(DDD)V"), require = 1, allow = 1)
    private void bmf$bracedContact(LivingEntity defender, double strength, double dx, double dz,
            Operation<Void> original) {
        if (!(defender instanceof Resident r) || !r.deferBracedShieldContact((LivingEntity)(Object)this,
                () -> original.call(defender, strength, dx, dz)))
            original.call(defender, strength, dx, dz);
    }
}
