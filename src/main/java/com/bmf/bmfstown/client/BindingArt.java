package com.bmf.bmfstown.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

/** A full-size binding registered to the vanilla book and a separately pixelled shelf nameplate. */
final class BindingArt {
    private static final ResourceLocation SHEET =
            ResourceLocation.fromNamespaceAndPath("bmfstown", "textures/gui/book_bindings.png");
    private static final int WIDTH = 768, HEIGHT = 256, THEME_WIDTH = 192;

    private static int column(int code) {
        return code >= 8 && code < 40 ? (code / 8 - 1) * THEME_WIDTH : -1;
    }

    private static void sprite(GuiGraphics g, int x, int y, int u, int v, int w, int h) {
        g.blit(SHEET, x, y, (float) u, (float) v, w, h, WIDTH, HEIGHT);
    }

    private static void strip(GuiGraphics g, int x, int y, int w, int h,
                              int u, int v, int sourceWidth, int sourceHeight) {
        if (w > 0 && h > 0)
            g.blit(SHEET, x, y, w, h, (float) u, (float) v, sourceWidth, sourceHeight, WIDTH, HEIGHT);
    }

    private static void jewel(GuiGraphics g, int cx, int cy, int material) {
        sprite(g, cx - 4, cy - 3, 10 * material, 222, 9, 7);
    }

    static void page(GuiGraphics g, int x, int code) {
        int u = column(code);
        if (u < 0) return;
        // BookViewScreen draws its 192x192 page at y=2. Text, links and widgets remain vanilla.
        sprite(g, x, 2, u, 0, THEME_WIDTH, 192);
        jewel(g, x + 91, 8, code % 8);
        jewel(g, x + 91, 176, code % 8);
    }

    static void label(GuiGraphics g, int x, int y, int textWidth, int textHeight, int code) {
        int u = column(code);
        if (u < 0) return;
        int w = textWidth + 43, h = Math.max(20, textHeight + 8);
        int left = x - 22, top = y - (h - textHeight) / 2;
        // Only stretch undecorated portions. Tiny emblems remain 1:1 at every title length.
        for (int band = 0; band < 3; band++) {
            int py = band == 0 ? 0 : band == 1 ? 5 : h - 5;
            int sy = band == 0 ? 0 : band == 1 ? 10 : 15;
            int dh = band == 1 ? h - 10 : 5, sh = band == 1 ? 1 : 5;
            strip(g, left, top + py, 5, dh, u, 195 + sy, 5, sh);
            strip(g, left + 5, top + py, w - 10, dh, u + 23, 195 + sy, 1, sh);
            strip(g, left + w - 5, top + py, 5, dh, u + 43, 195 + sy, 5, sh);
        }
        int center = top + (h - 20) / 2;
        sprite(g, left + 3, center + 2, u + 3, 197, 15, 15);
        sprite(g, left + w - 14, center + 3, u + 34, 198, 12, 14);
        jewel(g, left + w - 8, center + 10, code % 8);
    }

    private BindingArt() {}
}
