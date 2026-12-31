package com.bmf.bmfstown.client;

import com.bmf.bmfstown.entity.Resident;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.world.entity.Pose;

/** A live portrait in the journal's taped mount, not a second inventory screen. */
final class ResidentPortrait {
    private ResidentPortrait() {}
    static final int WIDTH = 86;
    private static int portraitDepth;
    static boolean rendering() { return portraitDepth > 0; }

    static void drawFace(GuiGraphics g, String skinId, int x, int y, int size) {
        var texture = ClientSkinCatalog.locationOf(skinId);
        PlayerFaceRenderer.draw(g, texture != null ? texture : ResidentRenderer.FALLBACK_TEXTURE, x, y, size);
    }

    static boolean contains(int left, int top, double mx, double my) {
        return mx >= left + 36 && mx < left + 134 && my >= top + 31 && my < top + 117;
    }

    private static com.bmf.bmfstown.menu.ResidentJournalGeometry.Rect caption(boolean profile) {
        return profile ? com.bmf.bmfstown.menu.ResidentJournalGeometry.PROFILE_NAME : FULL_NAME;
    }
    private static final com.bmf.bmfstown.menu.ResidentJournalGeometry.Rect FULL_NAME =
            new com.bmf.bmfstown.menu.ResidentJournalGeometry.Rect(42,101,83,13);
    static boolean nameContains(int left, int top, double mx, double my, boolean profile) {
        var r=caption(profile);
        return mx>=left+r.x() && mx<left+r.x()+r.width() && my>=top+r.y() && my<top+r.y()+r.height();
    }

    static void draw(GuiGraphics g, Resident resident, Font font, int left, int top, boolean profile) {
        if (resident == null || resident.isRemoved()) return;
        int cx = left + 83, cy = top + 64;
        // Use the standing contact height even when the live entity is crawling/swimming/asleep.
        // A fixed camera keeps the real equipment and skin readable when the player changes tabs.
        float scale = resident.getScale();
        float centerCorrection = (resident.getDimensions(Pose.STANDING).height() - resident.getBbHeight())
                / (2F * Math.max(.01F,scale));
        portraitDepth++;
        try {
            InventoryScreen.renderEntityInInventoryFollowsMouse(g, left + 38, top + 30,
                    left + 128, top + 97, 32, centerCorrection + .02f,
                    cx - 6, cy, resident);
        } finally {
            portraitDepth--;
        }
        String name = resident.getName().getString();
        var label=caption(profile);
        if (font.width(name)>label.width()) name=font.plainSubstrByWidth(name,label.width()-font.width("…"))+"…";
        g.drawString(font,name,left+label.x()+(label.width()-font.width(name))/2,top+103, 0xff35485b, false);
    }
}
