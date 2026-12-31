package com.bmf.bmfstown.mixin;

import com.bmf.bmfstown.client.ui.ArtFit;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(GuiGraphics.class)
abstract class ArtFitGraphicsMixin {
    @ModifyReturnValue(method = "guiWidth", at = @At("RETURN"))
    private int bmfstown$width(int original) {
        var f = ArtFit.current((GuiGraphics)(Object)this);
        return f == null ? original : f.screen().width;
    }
    @ModifyReturnValue(method = "guiHeight", at = @At("RETURN"))
    private int bmfstown$height(int original) {
        var f = ArtFit.current((GuiGraphics)(Object)this);
        return f == null ? original : f.screen().height;
    }
    // Scissor rectangles stay in design space until the final framebuffer conversion.
    @ModifyVariable(method = "applyScissor", at = @At("STORE"), ordinal = 0)
    private double bmfstown$clip(double original) {
        var f = ArtFit.current((GuiGraphics)(Object)this);
        return f == null ? original : original * f.scale();
    }
}
