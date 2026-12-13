package com.bmf.bmfstown.mixin;

import com.bmf.bmfstown.client.speech.ChatHudBounds;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Observe actual vanilla chat drawing without changing its appearance or messages. */
@Mixin(ChatComponent.class)
public abstract class ChatHudMixin {
    @WrapOperation(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiGraphics;fill(IIIII)V"))
    private void bmfstown$captureBackground(GuiGraphics graphics, int x1, int y1, int x2, int y2,
                                            int argb, Operation<Void> original) {
        ChatHudBounds.capture(graphics, x1, y1, x2, y2, argb);
        original.call(graphics, x1, y1, x2, y2, argb);
    }

    @WrapOperation(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiGraphics;drawString(Lnet/minecraft/client/gui/Font;Lnet/minecraft/util/FormattedCharSequence;III)I"))
    private int bmfstown$captureLine(GuiGraphics graphics, Font font, FormattedCharSequence line,
                                    int x, int y, int argb, Operation<Integer> original) {
        ChatHudBounds.capture(graphics, x, y, x + font.width(line) + 1, y + font.lineHeight + 1, argb);
        return original.call(graphics, font, line, x, y, argb);
    }

    @WrapOperation(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiGraphics;drawString(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;III)I"))
    private int bmfstown$captureQueue(GuiGraphics graphics, Font font, Component text,
                                     int x, int y, int argb, Operation<Integer> original) {
        ChatHudBounds.capture(graphics, x, y, x + font.width(text) + 1, y + font.lineHeight + 1, argb);
        return original.call(graphics, font, text, x, y, argb);
    }
}
