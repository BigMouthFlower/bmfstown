package com.bmf.bmfstown.mixin;

import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(MouseHandler.class)
public interface MousePositionAccessor {
    @Accessor("xpos") void bmfstown$cursorX(double value);
    @Accessor("ypos") void bmfstown$cursorY(double value);
}
