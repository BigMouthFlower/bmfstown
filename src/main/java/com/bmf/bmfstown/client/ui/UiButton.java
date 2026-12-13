package com.bmf.bmfstown.client.ui;

import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;

/** Vanilla Button input, sound, narration and tooltip; the host picks its paint. */
public final class UiButton extends Button {
    private final UiTheme theme;

    private UiButton(Builder builder, UiTheme theme) {
        super(builder);
        this.theme = theme;
    }

    public static Function<Builder, Button> painter(UiTheme theme) {
        return builder -> new UiButton(builder, theme);
    }

    @Override protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        int x = getX(), y = getY(), w = getWidth(), h = getHeight();
        boolean focused = active && isHoveredOrFocused();
        theme.row(g, x, y, w, h, focused, false);
        g.renderOutline(x, y, w, h, focused ? theme.accent() : theme.edge());
        if (h >= 8) renderString(g, Minecraft.getInstance().font, active ? theme.ink() : theme.muted());
    }
}