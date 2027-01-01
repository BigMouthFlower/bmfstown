package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.client.ui.UiTheme;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

/** Open ledger. The leather, stitched binding and outer corners stay at resource pixel scale. */
public record HandbookPaper(int x, int y, int width, int height) {
    private static final ResourceLocation LEDGER = texture("town_ledger");
    private static final ResourceLocation CURL = texture("town_page_curl");
    private static final ResourceLocation CAMERA = texture("town_camera");
    private static final int[] SOURCE_X = {0, 32, 117, 139, 224, 256};
    private static final int[] SOURCE_Y = {0, 25, 148, 180};
    static final int CURL_WIDTH = 22, CURL_HEIGHT = 19;

    private static ResourceLocation texture(String name) {
        return ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "textures/gui/" + name + ".png");
    }

    public static HandbookPaper fit(int screenWidth, int screenHeight) {
        int w = Math.min(416, screenWidth - 8) & ~1;
        int h = Math.min(254, screenHeight - 16);
        return new HandbookPaper((screenWidth - w) / 2, (screenHeight - h) / 2, w, h);
    }

    public int left() { return x + 20; }
    public int right() { return x + width / 2 + 13; }
    public int column() { return width / 2 - 33; }
    public int top() { return y + 17; }
    public int body() { return top() + 21; }
    public int foot() { return y + height - 37; }

    // The ink and pointer rectangle both use these origins. A closed edge has no button.
    int curlX(boolean next) { return x + (next ? width - 9 - CURL_WIDTH : 9); }
    int curlY() { return y + height - 12 - CURL_HEIGHT; }

    public void draw(GuiGraphics g) {
        g.fill(x + 6, y + 7, x + width - 3, y + height + 3, 0x630e0905);
        g.fill(x + width - 3, y + 9, x + width + 2, y + height - 2, 0x550e0905);
        int[] dx = {0, 32, width / 2 - 11, width / 2 + 11, width - 32, width};
        int[] dy = {0, 25, height - 32, height};
        for (int i = 0; i < dx.length - 1; i++) {
            for (int j = 0; j < dy.length - 1; j++) {
                g.blit(LEDGER, x + dx[i], y + dy[j], dx[i+1] - dx[i], dy[j+1] - dy[j],
                        SOURCE_X[i], SOURCE_Y[j], SOURCE_X[i+1] - SOURCE_X[i],
                        SOURCE_Y[j+1] - SOURCE_Y[j], 256, 180);
            }
        }
        for (int start : new int[]{left(), right()}) {
            UiTheme.PAPER.rule(g, start, body() - 4, column());
            UiTheme.PAPER.rule(g, start, foot() - 4, column());
        }
    }

    /** Two mirrored leaves, normal on the first row and lifted on the second. */
    static void curl(GuiGraphics g, int x, int y, boolean next, boolean lit) {
        g.blit(CURL, x, y, CURL_WIDTH, CURL_HEIGHT, next ? CURL_WIDTH : 0, lit ? CURL_HEIGHT : 0,
                CURL_WIDTH, CURL_HEIGHT, 2 * CURL_WIDTH, 2 * CURL_HEIGHT);
    }

    /** The camera stamp always sits within the picture's clickable field. */
    static void camera(GuiGraphics g, int x, int y, int w, int h, boolean lit) {
        if (lit) g.renderOutline(x, y, w, h, 0xffa34e25);
        int iconX = x + w - 18, iconY = y + 3;
        g.fill(iconX - 1, iconY - 1, iconX + 16, iconY + 13, lit ? 0xffffedbb : 0xe0fff5de);
        g.blit(CAMERA, iconX, iconY, 15, 12, lit ? 15 : 0, 0, 15, 12, 30, 12);
    }

    /** The forked red ribbon is reserved for the saved home town. */
    static void ribbon(GuiGraphics g, int x, int y, boolean pinned) {
        int fill = pinned ? 0xffa03925 : 0xff9a805d;
        g.fill(x, y, x + 7, y + 9, fill);
        g.fill(x + 1, y, x + 2, y + 8, pinned ? 0xffdc7552 : 0xffc6ae84);
        for (int i = 0; i < 3; i++) {
            g.fill(x, y + 9 + i, x + 3 - i, y + 10 + i, fill);
            g.fill(x + 4 + i, y + 9 + i, x + 7, y + 10 + i, fill);
        }
    }
}
