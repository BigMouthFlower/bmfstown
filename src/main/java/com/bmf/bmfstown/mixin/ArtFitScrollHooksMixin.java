package com.bmf.bmfstown.mixin;

import com.bmf.bmfstown.client.ui.ArtFit;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.gui.screens.Screen;
import net.neoforged.neoforge.client.ClientHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** NeoForge scroll events calculate their own cursor instead of receiving MouseHandler's locals. */
@Mixin(value = ClientHooks.class, remap = false)
abstract class ArtFitScrollHooksMixin {
    @ModifyVariable(method = {"onScreenMouseScrollPre", "onScreenMouseScrollPost"}, at = @At("STORE"), index = 7,
            require = 2, allow = 2)
    private static double bmfstown$scrollEventX(double logical, MouseHandler mouse, Screen screen) {
        return ArtFit.x(screen, logical);
    }

    @ModifyVariable(method = {"onScreenMouseScrollPre", "onScreenMouseScrollPost"}, at = @At("STORE"), index = 9,
            require = 2, allow = 2)
    private static double bmfstown$scrollEventY(double logical, MouseHandler mouse, Screen screen) {
        return ArtFit.y(screen, logical);
    }
}
