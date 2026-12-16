package com.bmf.bmfstown.client;

import static com.bmf.bmfstown.client.ui.UiTheme.INVENTORY;
import com.bmf.bmfstown.entity.Resident;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.util.Mth;

/** A non-interactive extension; deliberately outside the fixed slot grid. */
final class ResidentPortrait {
    static final int WIDTH = 86;
    private static final int TOP = 16;
    private static final int HEIGHT = 158;

    private ResidentPortrait() {}

    /** Both list views use the catalog texture and its hat layer, never a live entity render. */
    static void drawFace(GuiGraphics g, String skinId, int x, int y, int size) {
        var texture = ClientSkinCatalog.locationOf(skinId);
        PlayerFaceRenderer.draw(g, texture != null ? texture : ResidentRenderer.FALLBACK_TEXTURE, x, y, size);
    }

    // InventoryScreen renders the live entity on the render thread. Guard this call only.
    private static int portraitDepth;
    static boolean rendering() { return portraitDepth > 0; }

    static boolean contains(int panelX, int panelY, double mx, double my) {
        return mx >= panelX - WIDTH && mx < panelX
                && my >= panelY + TOP && my < panelY + TOP + HEIGHT;
    }

    static boolean nameContains(int panelX, int panelY, double mx, double my) {
        int nameY = panelY + TOP + 124;
        return mx >= panelX - WIDTH + 7 && mx < panelX - 7 && my >= nameY && my < nameY + 9;
    }

    static void draw(GuiGraphics g, Resident resident, Font font, int panelX, int panelY, int mx, int my) {
        int x = panelX - WIDTH;
        int y = panelY + TOP;
        int center = x + WIDTH / 2;
        INVENTORY.frame(g, x, y, WIDTH + 1, HEIGHT);
        INVENTORY.well(g, x + 7, y + 7, WIDTH - 14, 112);
        g.fill(x + 8, y + 8, x + WIDTH - 8, y + 118, 0xff25252a);
        g.fill(x + 14, y + 107, x + WIDTH - 14, y + 111, 0xff19191e);
        g.fill(x + 22, y + 105, x + WIDTH - 22, y + 113, 0xff19191e);
        // Use the live renderer (skin model, armor and held items). Keep extreme angles
        // small so the face is still visible when sorting items at the far edge.
        portraitDepth++;
        try {
            InventoryScreen.renderEntityInInventoryFollowsMouse(g, x + 8, y + 8,
                    x + WIDTH - 8, y + 118, 46, 0.02f,
                    center + Mth.clamp((mx - center) * .32f, -34, 34),
                    y + 63 + Mth.clamp((my - y - 63) * .22f, -20, 20), resident);
        } finally {
            portraitDepth--;
        }
        centered(g, font, resident.getName().getString(), center, y + 124, INVENTORY.title());
        INVENTORY.rule(g, x + 13, y + 135, WIDTH - 26);
        centered(g, font, I18n.get(resident.getArchive().profession().displayName()),
                center, y + 139, INVENTORY.muted());
    }

    private static void centered(GuiGraphics g, Font font, String label, int center, int y, int color) {
        int available = WIDTH - 14;
        if (font.width(label) > available) {
            label = font.plainSubstrByWidth(label, available - font.width("…")) + "…";
        }
        g.drawString(font, label, center - font.width(label) / 2, y, color, false);
    }
}
