package com.bmf.bmfstown.mixin;

import com.bmf.bmfstown.client.ui.ArtFit;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.neoforged.neoforge.client.ClientHooks;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(value = ClientHooks.class, remap = false)
abstract class ArtFitRenderMixin {
    @WrapMethod(method = "drawScreenInternal")
    private static void bmfstown$draw(Screen screen, GuiGraphics g, int x, int y, float time, Operation<Void> draw) {
        double scale = ArtFit.scale(screen);
        if (scale == 1) {
            draw.call(screen, g, x, y, time);
            return;
        }
        var previous = ArtFit.enter(new ArtFit.Frame(screen, g, scale));
        g.pose().pushPose();
        try {
            g.pose().scale((float)scale, (float)scale, 1);
            // Use the same unrounded cursor as the input events on the active screen.
            var mc = net.minecraft.client.Minecraft.getInstance();
            var window = mc.getWindow();
            if (mc.screen == screen && x >= 0 && y >= 0 && x < window.getGuiScaledWidth()
                    && y < window.getGuiScaledHeight() && window.getScreenWidth() > 0 && window.getScreenHeight() > 0) {
                double mx = mc.mouseHandler.xpos() * window.getGuiScaledWidth() / window.getScreenWidth();
                double my = mc.mouseHandler.ypos() * window.getGuiScaledHeight() / window.getScreenHeight();
                x = (int)Math.floor(ArtFit.x(screen, mx));
                y = (int)Math.floor(ArtFit.y(screen, my));
            }
            draw.call(screen, g, x, y, time);
        } finally {
            g.pose().popPose();
            ArtFit.enter(previous);
        }
    }
}
