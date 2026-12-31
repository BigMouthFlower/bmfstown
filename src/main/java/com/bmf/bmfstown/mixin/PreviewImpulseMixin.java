package com.bmf.bmfstown.mixin;

import com.bmf.bmfstown.eerie.PreviewBiology;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Contact may otherwise bank a fresh impulse every world tick while physics is stopped. */
@Mixin(Entity.class)
abstract class PreviewImpulseMixin {
    // Vanilla's two-sided push calls this method independently for each recipient.
    // Cancel only the frozen side's new impulse; preserve other entities and previous velocity.
    @Inject(method = "push(DDD)V", at = @At("HEAD"), cancellable = true)
    private void bmfstown$heldImpulse(double x, double y, double z, CallbackInfo ci) {
        if (PreviewBiology.fullyHeld((Entity)(Object)this)) ci.cancel();
    }
}