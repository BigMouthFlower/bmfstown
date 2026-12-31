package com.bmf.bmfstown.client;

import net.minecraft.util.Mth;
import com.bmf.bmfstown.menu.ResidentJournalGeometry;

/** A book pixel is a GUI pixel. Small windows scroll the paper under anchored controls. */
final class JournalLayout {
    static final int WIDTH = ResidentJournalGeometry.WIDTH, HEIGHT = ResidentJournalGeometry.HEIGHT;
    static final int TABS_X = ResidentJournalGeometry.TAB_X, TABS_Y = ResidentJournalGeometry.TAB_Y,
            TAB_STEP = ResidentJournalGeometry.TAB_STEP;
    static final int TAB_W = ResidentJournalGeometry.TAB_W, TAB_H = ResidentJournalGeometry.TAB_H;
    int x, y, w, h, scrollX, scrollY;
    int left, top;
    private int regionWidth, regionHeight;

    void arrange(int screenWidth, int screenHeight) {
        boolean compact = screenWidth < WIDTH || screenHeight < HEIGHT;
        int foot = compact ? 32 : 0;
        regionWidth = Math.min(WIDTH, Math.max(1, screenWidth));
        regionHeight = Math.min(HEIGHT, Math.max(1, screenHeight - foot));
        x = (screenWidth - regionWidth) / 2;
        y = (screenHeight - regionHeight - foot)/2;
        w = regionWidth; h = regionHeight;
        update();
    }
    void shift(int dx, int dy) {
        scrollX += dx; scrollY += dy; update();
    }
    private void update() {
        scrollX = Mth.clamp(scrollX, 0, WIDTH - regionWidth);
        scrollY = Mth.clamp(scrollY, 0, HEIGHT - regionHeight);
        left = x - scrollX; top = y - scrollY;
    }
    boolean compact() { return w < WIDTH || h < HEIGHT; }
    boolean paper(double mx, double my) { return mx >= x && mx < x+w && my >= y && my < y+h; }
    int bottom() { return y+h; }
}
