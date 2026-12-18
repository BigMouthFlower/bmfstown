package com.bmf.bmfstown.mixin;

import net.minecraft.world.effect.MobEffectInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;
import javax.annotation.Nullable;

/** Advance just vanilla's duration (including hidden doses); never apply damage a second time. */
@Mixin(MobEffectInstance.class)
public interface PoisonClockAccess {
    @Invoker("tickDownDuration") int bmfstown$agePoison();
    @Accessor("hiddenEffect") @Nullable MobEffectInstance bmfstown$nextPoison();
}
