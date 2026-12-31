package com.bmf.bmfstown.mixin;

import com.bmf.bmfstown.client.EerieClientClock;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** Apply outstanding vanilla position correction without running AI, combat or predicted physics. */
@Mixin(LivingEntity.class)
abstract class EerieRemoteLerpMixin extends Entity implements EerieClientClock.RemoteLerp {
    @Shadow protected int lerpSteps;
    @Shadow protected double lerpX, lerpY, lerpZ, lerpYRot, lerpXRot;

    protected EerieRemoteLerpMixin(EntityType<?> type, Level level) { super(type, level); }

    @Override public void bmfstown$advanceNetworkPosition() {
        if (lerpSteps > 0) {
            lerpPositionAndRotationStep(lerpSteps, lerpX, lerpY, lerpZ, lerpYRot, lerpXRot);
            --lerpSteps;
        }
    }
}