package com.bmf.bmfstown.client.ui;

import com.bmf.bmfstown.BmfTown;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

import java.util.HashMap;
import java.util.Map;

/** Third-edition livelihood boards and their independent state layers. All pixels are native GUI size. */
public final class LivelihoodArt {
    private LivelihoodArt() {}

    private static final Map<String, ResourceLocation> TEXTURES = new HashMap<>();

    private static ResourceLocation texture(String name) {
        return TEXTURES.computeIfAbsent(
                name,
                key ->
                        ResourceLocation.fromNamespaceAndPath(
                                BmfTown.MOD_ID, "textures/gui/livelihood/" + key + ".png"));
    }

    public static void draw(GuiGraphics g, String name, int x, int y, int w, int h) {
        if (w <= 0 || h <= 0) return;
        g.blit(texture(name), x, y, 0, 0, w, h, w, h);
    }
}
