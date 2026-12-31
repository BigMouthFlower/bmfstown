package com.bmf.bmfstown.client.ui;

import com.bmf.bmfstown.BmfTown;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

import java.util.HashMap;
import java.util.Map;

/** Native GUI pixels. Decorative silhouettes have no input bounds of their own. */
public final class Art08 {
    private Art08() {}
    private static final Map<String,ResourceLocation> TEXTURES = new HashMap<>();

    public static void draw(GuiGraphics g, String path, int x, int y, int w, int h) {
        slice(g, path, x, y, 0, 0, w, h, w, h);
    }

    public static void slice(GuiGraphics g, String path, int x, int y, int u, int v,
                             int w, int h, int texW, int texH) {
        if (w <= 0 || h <= 0) return;
        var texture = TEXTURES.computeIfAbsent(path, key -> ResourceLocation.fromNamespaceAndPath(
                BmfTown.MOD_ID, "textures/gui/art08/" + key + ".png"));
        g.blit(texture, x, y, u, v, w, h, texW, texH);
    }
}
