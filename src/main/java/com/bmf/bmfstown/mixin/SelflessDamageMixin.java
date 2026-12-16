package com.bmf.bmfstown.mixin;

import com.bmf.bmfstown.entity.SelflessGuard;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.common.damagesource.DamageContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Stack;

/** NeoForge 21.1.262: 普通伤害与无敌刻内超额伤害都有且只有一个 armor 前分支。 */
@Mixin(LivingEntity.class)
abstract class SelflessDamageMixin {
    @Shadow protected Stack<DamageContainer> damageContainers;

    @WrapMethod(method = "hurt")
    private boolean bmfstown$directTransferReceipt(DamageSource source, float amount, Operation<Boolean> original) {
        SelflessGuard.enteringHurt();
        try {
            return original.call(source, amount);
        } finally {
            SelflessGuard.leavingHurt();
        }
    }

    @WrapOperation(method = "hurt", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;actuallyHurt(Lnet/minecraft/world/damagesource/DamageSource;F)V"),
            require = 2, allow = 2)
    private void bmfstown$beforeArmor(LivingEntity target, DamageSource source, float amount, Operation<Void> original) {
        if (damageContainers.isEmpty() || !SelflessGuard.intercept(target, damageContainers.peek())) {
            original.call(target, source, amount);
        }
    }
}
