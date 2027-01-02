package com.bmf.bmfstown.mixin;

import com.bmf.bmfstown.entity.CombatSignals;
import com.bmf.bmfstown.entity.Resident;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ProjectileWeaponItem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Observe the result of spawning the projectile. An empty, cancelled or entirely rejected volley emits nothing. */
@Mixin(ProjectileWeaponItem.class)
abstract class CombatReleaseMixin {
    @ModifyExpressionValue(method = "shoot", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;addFreshEntity(Lnet/minecraft/world/entity/Entity;)Z"))
    private boolean bmfstown$release(boolean added, ServerLevel level, LivingEntity shooter,
            InteractionHand hand, ItemStack weapon, @Share("bmfstown$volley") LocalBooleanRef shown) {
        if (added && shooter instanceof Resident resident && !shown.get()) {
            shown.set(true);
            CombatSignals.released(resident, weapon);
        }
        return added;
    }
}
