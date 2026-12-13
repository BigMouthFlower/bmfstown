package com.bmf.bmfstown.client.ui;

import net.minecraft.client.gui.GuiGraphics;

/** Compatibility facade for panels outside the theme migration. New screens choose a UiTheme. */
public final class UiStyle {
    private static final UiTheme THEME = UiTheme.LEGACY_PANEL;
    public static final int INK = THEME.ink();
    public static final int INK_MUTED = THEME.muted();
    public static final int PAPER = THEME.surface();
    public static final int TITLE = THEME.title();

    private UiStyle() {}

    public static void frame(GuiGraphics g, int x, int y, int w, int h) { THEME.frame(g, x, y, w, h); }
    public static void well(GuiGraphics g, int x, int y, int w, int h) { THEME.well(g, x, y, w, h); }
    public static void rule(GuiGraphics g, int x, int y, int w) { THEME.rule(g, x, y, w); }
    public static void row(GuiGraphics g, int x, int y, int w, int h, boolean hover, boolean selected) {
        THEME.row(g, x, y, w, h, hover, selected);
    }
}