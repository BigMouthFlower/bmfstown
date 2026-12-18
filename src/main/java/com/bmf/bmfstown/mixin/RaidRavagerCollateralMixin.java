package com.bmf.bmfstown.mixin;

import com.bmf.bmfstown.town.HostileEncounters;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Ravager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(Ravager.class)
abstract class RaidRavagerCollateralMixin {
    @Inject(method="strongKnockback", at=@At("HEAD"), cancellable=true)
    private void bmfstown$scopedPush(Entity target, CallbackInfo ci) {
        if (target instanceof LivingEntity living && !HostileEncounters.permitsCollateral((Ravager)(Object)this, living, false))
            ci.cancel();
    }
}
