package com.bmf.bmfstown.mixin;

import com.bmf.bmfstown.client.ui.ArtFit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Screen.class)
abstract class ArtFitScreenMixin implements ArtFit.View {
    @Shadow public int width;
    @Shadow public int height;
    @Unique private double bmfstown$factor = 1;
    @Override public double bmfstown$scale() { return bmfstown$factor; }

    @Inject(method = {"init(Lnet/minecraft/client/Minecraft;II)V", "resize"},
            at = @At(value = "FIELD", target = "Lnet/minecraft/client/gui/screens/Screen;height:I",
                    opcode = 181, shift = At.Shift.AFTER), require = 2)
    private void bmfstown$layout(Minecraft mc, int w, int h, CallbackInfo ci) {
        bmfstown$factor = ArtFit.fit((Screen)(Object)this, w, h);
        if (bmfstown$factor < 1) {
            width = ArtFit.extent(w, bmfstown$factor);
            height = ArtFit.extent(h, bmfstown$factor);
        }
    }
}
