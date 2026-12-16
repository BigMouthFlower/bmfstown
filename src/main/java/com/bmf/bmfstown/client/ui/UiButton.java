package com.bmf.bmfstown.client.ui;

import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.Util;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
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
        if (h >= 8) caption(g, Minecraft.getInstance().font, this, active ? theme.ink() : theme.muted());
    }

    /** Match vanilla's centering and long-label scroll, but without a dark shadow on pale tabs and paper. */
    public static void caption(GuiGraphics g, Font font, Button button, int color) {
        int x = button.getX(), y = button.getY(), w = button.getWidth(), h = button.getHeight();
        Component text = button.getMessage();
        int width = font.width(text);
        int baseline = y + (h - font.lineHeight) / 2 + 1;
        int excess = width - (w - 4);
        if (excess <= 0) {
            g.drawString(font, text, x + w / 2 - width / 2, baseline, color, false);
            return;
        }
        double phase = 2 * Math.PI * (Util.getMillis() / 1000.0) / Math.max(3.0, excess * 0.5);
        int offset = (int) (excess * (0.5 + 0.5 * Math.sin(Math.PI * 0.5 * Math.cos(phase))));
        g.enableScissor(x + 2, y, x + w - 2, y + h);
        try {
            g.drawString(font, text, x + 2 - offset, baseline, color, false);
        } finally {
            g.disableScissor();
        }
    }
}