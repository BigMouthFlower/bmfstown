package com.bmf.bmfstown.mixin;

import net.minecraft.client.gui.Gui;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Observe transient vanilla HUD text without affecting its timing. */
@Mixin(Gui.class)
public interface GuiHudAccessor {
    @Accessor("overlayMessageString")
    Component bmfstown$overlayMessage();

    @Accessor("overlayMessageTime")
    int bmfstown$overlayMessageTicks();

    @Accessor("toolHighlightTimer")
    int bmfstown$highlightTicks();
}
