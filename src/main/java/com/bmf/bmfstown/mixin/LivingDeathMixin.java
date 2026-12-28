package com.bmf.bmfstown.mixin;

import com.bmf.bmfstown.entity.DeathCompletion;
import com.bmf.bmfstown.entity.DeathReceipt;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 已过 NeoForge 取消和原版移除/重复检查，仍在原版掉落之前。 */
@Mixin(LivingEntity.class)
public abstract class LivingDeathMixin implements DeathReceipt {
    @Unique private boolean bmfstown$deathClaimed;

    @Unique private java.util.UUID bmfstown$deathToken;

    @Override
    public final java.util.UUID bmfstown$deathToken() { return this.bmfstown$deathToken; }

    @Override
    public final boolean bmfstown$claimDeath() {
        if (bmfstown$deathClaimed) return false;
        bmfstown$deathClaimed = true;
        if ((Object) this instanceof com.bmf.bmfstown.entity.Resident) {
            bmfstown$deathToken = java.util.UUID.randomUUID();
        }
        return true;
    }

    @Inject(method = "die", at = @At(value = "FIELD",
            target = "Lnet/minecraft/world/entity/LivingEntity;dead:Z",
            opcode = Opcodes.PUTFIELD, shift = At.Shift.BEFORE), cancellable = true, require = 1, allow = 1)
    private void bmfstown$beforeDeathClaim(DamageSource source, CallbackInfo ci) {
        if ((Object)this instanceof com.bmf.bmfstown.entity.Resident resident
                && com.bmf.bmfstown.entity.AdditionalTraits.reviveBeforeClaim(resident)) ci.cancel();
    }

    @Inject(method = "die", at = @At(value = "FIELD",
            target = "Lnet/minecraft/world/entity/LivingEntity;dead:Z",
            opcode = Opcodes.PUTFIELD, shift = At.Shift.AFTER), require = 1, allow = 1)
    private void bmfstown$onDeathAccepted(DamageSource source, CallbackInfo ci) {
        DeathCompletion.accepted((LivingEntity) (Object) this, source);
    }

    @Inject(method = "setHealth", at = @At("TAIL"), require = 1, allow = 1)
    private void bmfstown$rearmOnRevival(float health, CallbackInfo ci) {
        if (bmfstown$deathClaimed && ((LivingEntity) (Object) this).getHealth() > 0) {
            bmfstown$deathClaimed = false;
        }
    }
}
