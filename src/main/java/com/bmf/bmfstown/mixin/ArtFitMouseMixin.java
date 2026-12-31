package com.bmf.bmfstown.mixin;

import com.bmf.bmfstown.client.ui.ArtFit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Translate just the dispatched GUI coordinates, never the OS pointer or camera motion. */
@Mixin(MouseHandler.class)
abstract class ArtFitMouseMixin {
    @Shadow @Final private Minecraft minecraft;

    @ModifyVariable(method = "onPress", at = @At("STORE"), index = 9, require = 1, allow = 1)
    private double bmfstown$pressX(double logical) {
        return ArtFit.x(minecraft.screen, logical);
    }

    @ModifyVariable(method = "onPress", at = @At("STORE"), index = 11, require = 1, allow = 1)
    private double bmfstown$pressY(double logical) {
        return ArtFit.y(minecraft.screen, logical);
    }

    @ModifyVariable(method = "onScroll", at = @At("STORE"), index = 14, require = 1, allow = 1)
    private double bmfstown$wheelX(double logical) {
        return ArtFit.x(minecraft.screen, logical);
    }

    @ModifyVariable(method = "onScroll", at = @At("STORE"), index = 16, require = 1, allow = 1)
    private double bmfstown$wheelY(double logical) {
        return ArtFit.y(minecraft.screen, logical);
    }

    @ModifyVariable(method = "handleAccumulatedMovement", at = @At("STORE"), index = 6, require = 1, allow = 1)
    private double bmfstown$moveX(double logical) {
        return ArtFit.x(minecraft.screen, logical);
    }

    @ModifyVariable(method = "handleAccumulatedMovement", at = @At("STORE"), index = 8, require = 1, allow = 1)
    private double bmfstown$moveY(double logical) {
        return ArtFit.y(minecraft.screen, logical);
    }

    @ModifyVariable(method = "handleAccumulatedMovement", at = @At("STORE"), index = 10, require = 1, allow = 1)
    private double bmfstown$dragX(double logical) {
        return ArtFit.delta(minecraft.screen, logical);
    }

    @ModifyVariable(method = "handleAccumulatedMovement", at = @At("STORE"), index = 12, require = 1, allow = 1)
    private double bmfstown$dragY(double logical) {
        return ArtFit.delta(minecraft.screen, logical);
    }
}
