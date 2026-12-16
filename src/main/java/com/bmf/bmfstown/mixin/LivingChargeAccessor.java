package com.bmf.bmfstown.mixin;

import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** A knight dog's paired bite must leave the victim's existing differential-hit guard intact. */
@Mixin(LivingEntity.class)
public interface LivingChargeAccessor {
    @Accessor("lastHurt") float bmfstown$guardDamage();
    @Accessor("lastHurt") void bmfstown$guardDamage(float damage);
}
