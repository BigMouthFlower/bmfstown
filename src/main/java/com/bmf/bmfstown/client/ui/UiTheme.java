package com.bmf.bmfstown.client.ui;

import net.minecraft.client.gui.GuiGraphics;

/** Paint only: screens and shared controls own geometry, interaction, and focus. */
public enum UiTheme {
    INVENTORY(0xff101010, 0xffc6c6c6, 0xfffefefe, 0xff555555, 0xff8b8b8b,
            0xff252525, 0xff4b4b4b, 0xff1e1e1e, 0xff9a9a9a,
            0xffbebebe, 0xffdadada, 0xffababab, 0xff5c5c5c),
    /** Recessed reading surface, paired with (not a replacement for) INVENTORY chrome. */
    CHARCOAL(0xff19191b, 0xff2b2b2f, 0xff8e8e90, 0xff171719, 0xff2b2b2f,
            0xffededee, 0xffbcbcc0, 0xfffafafa, 0xff595960,
            0xff323236, 0xff414147, 0xff494a43, 0xffdcc88e),
    LEGACY_PANEL(0xff26231f, 0xffeee4ce, 0xfff7efe2, 0xff777167, 0xffa9a298,
            0xff30281f, 0xff594d3d, 0xff34291e, 0xffb5a58a,
            0xffe7ddc8, 0xfff9efd7, 0xffdcc392, 0xff8b5b35),
    PAPER(0xff312017, 0xffeee4ce, 0xfff7edce, 0xff876542, 0xffcbb899,
            0xff30281f, 0xff594d3d, 0xff34291e, 0xffb5a58a,
            0xffe7ddc8, 0xfff9efd7, 0xffdcc392, 0xff8b5b35);

    private final int outline, surface, light, shade, recess, ink, muted, title, rule, row, hover, selected, accent;

    UiTheme(int outline, int surface, int light, int shade, int recess, int ink, int muted,
            int title, int rule, int row, int hover, int selected, int accent) {
        this.outline = outline;
        this.surface = surface;
        this.light = light;
        this.shade = shade;
        this.recess = recess;
        this.ink = ink;
        this.muted = muted;
        this.title = title;
        this.rule = rule;
        this.row = row;
        this.hover = hover;
        this.selected = selected;
        this.accent = accent;
    }

    public int ink() { return ink; }
    public int muted() { return muted; }
    public int title() { return title; }
    public int accent() { return accent; }
    public int surface() { return surface; }
    public int edge() { return rule; }

    public int positive() { return this == CHARCOAL ? 0xffb6daa2 : 0xff275222; }
    public int negative() { return this == CHARCOAL ? 0xfff4adaa : 0xff8e2523; }
    public int disabled() { return this == CHARCOAL ? 0xffa4a4aa : 0xff505055; }
    public int memory() { return this == CHARCOAL ? 0xffd1bde4 : 0xff624973; }
    public int notice() { return this == CHARCOAL ? 0xffb8d1e8 : 0xff355675; }
    public int knowledge() { return this == CHARCOAL ? 0xffe9ca91 : 0xff6f4619; }

    /** A raised click target; do not paint a reading surface as a button. */
    public void button(GuiGraphics g, int x, int y, int w, int h, boolean over, boolean enabled) {
        if (w < 4 || h < 4) return;
        int r = x + w, b = y + h;
        g.fill(x, y, r, b, outline);
        g.fill(x + 1, y + 1, r - 1, b - 1, enabled ? (over ? hover : surface) : row);
        if (enabled) {
            g.fill(x + 1, y + 1, r - 1, y + 2, light);
            g.fill(x + 1, y + 2, x + 2, b - 1, light);
            g.fill(x + 2, b - 2, r - 1, b - 1, shade);
            g.fill(r - 2, y + 2, r - 1, b - 2, shade);
        }
    }

    /** Joined gray inventory tabs: no change in text baseline or hit area on selection. */
    public void tab(GuiGraphics g, int x, int y, int w, int h, boolean over, boolean active) {
        if (w < 4 || h < 4) return;
        int r = x + w, b = y + h;
        if (!active) {
            g.fill(x, y, r, b - 1, shade);
            g.fill(x + 1, y + 1, r - 1, b - 2, over ? hover : row);
            g.fill(x + 1, y + 1, r - 1, y + 2, over ? light : rule);
            return;
        }
        g.fill(x, y, r, b, surface);
        g.fill(x, y, r, y + 1, outline);
        g.fill(x, y + 1, x + 1, b - 1, shade);
        g.fill(r - 1, y + 1, r, b - 1, shade);
        g.fill(x + 1, y + 1, r - 1, y + 2, light);
    }

    /** Uses the same thumb geometry as pointer capture. Empty tracks remain visible. */
    public static void checkBox(GuiGraphics g, int x, int y, boolean checked) {
        INVENTORY.well(g, x, y, 10, 10);
        if (!checked) return;
        for (int i = 0; i < 3; i++) g.fill(x+1+i, y+4+i, x+3+i, y+6+i, 0xff377136);
        for (int i = 0; i < 5; i++) g.fill(x+3+i, y+6-i, x+5+i, y+8-i, 0xff377136);
    }

    public void scroll(GuiGraphics g, int x, int w, UiScroll bar) {
        if (w < 3 || bar.height() <= 0) return;
        int r = x + w, bottom = bar.top() + bar.height();
        g.fill(x, bar.top(), r, bottom, outline);
        g.fill(x + 1, bar.top(), r, bottom, this == CHARCOAL ? 0xff242427 : recess);
        if (bar.maximum() > 0) {
            g.fill(x, bar.y(), r, bar.y() + bar.thumb(), rule);
            g.fill(x, bar.y(), r - 1, bar.y() + bar.thumb() - 1, this == CHARCOAL ? 0xffa8a8ad : row);
            g.fill(x, bar.y(), r - 1, bar.y() + 1, this == CHARCOAL ? 0xffd1d1d6 : light);
        }
    }

    /** All positions and extents are logical GUI pixels. */
    public void frame(GuiGraphics g, int x, int y, int w, int h) {
        if (w < 9 || h < 9) return;
        int r = x + w, b = y + h;
        g.fill(x + 1, y, r - 1, b, outline);
        g.fill(x, y + 1, r, b - 1, outline);
        g.fill(x + 2, y + 2, r - 2, b - 2, this == LEGACY_PANEL ? 0xffc6beb0 : surface);
        g.fill(x + 2, y + 1, r - 2, y + 3, light);
        g.fill(x + 1, y + 2, x + 3, b - 3, light);
        g.fill(x + 2, b - 3, r - 1, b - 1, shade);
        g.fill(r - 3, y + 3, r - 1, b - 2, shade);
        if (this == LEGACY_PANEL) g.fill(x + 4, y + 4, r - 4, b - 4, surface);
        if (this == PAPER) {
            g.fill(x + 4, b - 4, r - 4, b - 3, rule);
            g.fill(x + 8, b - 5, r - 5, b - 4, light);
        }
    }

    public void well(GuiGraphics g, int x, int y, int w, int h) {
        if (w < 3 || h < 3) return;
        g.fill(x, y, x + w, y + h, shade);
        g.fill(x + 1, y + 1, x + w, y + h, light);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, recess);
    }

    public void rule(GuiGraphics g, int x, int y, int w) {
        if (w > 0) g.fill(x, y, x + w, y + 1, rule);
    }

    public void row(GuiGraphics g, int x, int y, int w, int h, boolean over, boolean active) {
        if (w < 4 || h < 3) return;
        g.fill(x, y, x + w, y + h, active ? selected : over ? hover : row);
        if (active) g.fill(x, y + 1, x + 2, y + h - 1, accent);
        if (over) g.fill(x + (active ? 2 : 0), y + h - 1, x + w, y + h, accent);
    }
}