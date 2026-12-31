package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.Art08;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;

/** The two stones share the same carved face and the same native-pixel joints. */
final class GraveSurface {
    static final int STONE = 0xff40392e, INSET = 0xffede5d1, INK = 0xff42352b;
    private final int srcW;
    final int w, h, x, y, paperTrim, stoneTrim, crestTrim, fieldTrim, baseTrim;
    GraveSurface(int sw, int sh, boolean ledger) {
        srcW = ledger ? 436 : 288;
        w = Math.min(srcW, Math.max(1, sw - 4));
        h = Math.min(290, Math.max(1, sh - 4));
        x = (sw - w) / 2;
        y = (sh - h) / 2;
        int dx = srcW - w, dy = 290 - h;
        paperTrim = ledger ? dx / 2 : 0;
        stoneTrim = dx - paperTrim;
        crestTrim = Math.min(48, dy / 2);
        baseTrim = Math.min(30, dy / 4);
        fieldTrim = dy - crestTrim - baseTrim;
    }

    void draw(GuiGraphics g, boolean ledger) {
        String path = ledger ? "plates/carve" : "plates/grave";
        if (srcW == w && h == 290) {
            Art08.draw(g, path, x, y, w, h);
            return;
        }
        // Remove bands between fixed corners rather than scaling the original artwork.
        int[] xs = ledger
                ? new int[]{0, 60, 60 + paperTrim, 238, 238 + stoneTrim, srcW}
                : new int[]{0, 94, 94 + stoneTrim, srcW};
        int[] ys = {0, 30, 30 + crestTrim, 132, 132 + fieldTrim, 225, 225 + baseTrim, 290};
        int dy = y;
        for (int j = 0; j < ys.length; j += 2) {
            int hh = ys[j+1] - ys[j], dx = x;
            for (int i = 0; i < xs.length; i += 2) {
                int ww = xs[i+1] - xs[i];
                if (ww > 0 && hh > 0) Art08.slice(g, path, dx, dy, xs[i], ys[j], ww, hh, srcW, 290);
                dx += Math.max(0, ww);
            }
            dy += Math.max(0, hh);
        }
    }

    static boolean over(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    static String fit(Font f, String s, int w) {
        if (f.width(s) <= w) return s;
        String ellipsis = "…";
        return f.plainSubstrByWidth(s, Math.max(0, w - f.width(ellipsis))) + ellipsis;
    }

    static void carved(GuiGraphics g, Font f, FormattedCharSequence text, int center, int y) {
        int x = center - f.width(text) / 2;
        g.drawString(f, text, x, y + 1, INSET, false);
        g.drawString(f, text, x, y, STONE, false);
    }

    static void meter(GuiGraphics g, int x, int y, int length, int scroll, int max, int visible) {
        if (max <= 0 || length < 4) return;
        int size = Math.min(length, Math.max(5, length * visible / (max + visible)));
        int at = y + (length - size) * Mth.clamp(scroll, 0, max) / max;
        g.fill(x,y,x+2,y+length,0xffb5a98f);
        g.fill(x,at,x+2,at+size,0xff736451);
    }
}
