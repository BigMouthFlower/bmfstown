package com.bmf.bmfstown.client.ui;

import com.bmf.bmfstown.BmfTown;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.resources.ResourceLocation;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

/** Original paper UI artwork. All source pixels retain their native GUI size; extended centres tile. */
public final class JournalArt {
    private JournalArt() {}
    private static final Map<String, ResourceLocation> TEXTURES = new HashMap<>();
    private static ResourceLocation texture(String name) {
        return TEXTURES.computeIfAbsent(name, n -> ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID,
                "textures/gui/ui_art/" + n + ".png"));
    }

    /** A full native-size sprite, never scaled. */
    public static void sprite(GuiGraphics g, String name, int x, int y, int w, int h) {
        if (w <= 0 || h <= 0) return;
        g.blit(texture(name), x, y, 0, 0, w, h, w, h);
    }

    private record Part(int position, int source, int size, int repeat) {}
    private static Part[] axis(int size, int source, int before, int after) {
        int l = Math.min(before, size / 2), r = Math.min(after, size - l);
        return new Part[]{new Part(0, 0, l, l),
                new Part(l, before, size - l - r, Math.max(1, source - before - after)),
                new Part(size - r, source - r, r, r)};
    }

    private static void patch(GuiGraphics g, String name, int x, int y, int w, int h,
                              int sw, int sh, int l, int t, int r, int b) {
        if (w <= 0 || h <= 0) return;
        ResourceLocation tex = texture(name);
        for (Part py : axis(h, sh, t, b)) for (Part px : axis(w, sw, l, r)) {
            if (py.size() == 0 || px.size() == 0) continue;
            for (int dy = 0; dy < py.size(); dy += py.repeat()) {
                int hh = Math.min(py.repeat(), py.size() - dy);
                for (int dx = 0; dx < px.size(); dx += px.repeat()) {
                    int ww = Math.min(px.repeat(), px.size() - dx);
                    g.blit(tex, x + px.position() + dx, y + py.position() + dy,
                            px.source(), py.source(), ww, hh, sw, sh);
                }
            }
        }
    }

    public static void field(GuiGraphics g, int x, int y, int w, int h) {
        patch(g, "field", x, y, w, h, 18, 16, 3, 3, 3, 3);
    }

    public static void button(GuiGraphics g, int x, int y, int w, int h,
                              boolean hover, boolean enabled, String kind) {
        boolean pressed = hover && enabled && Minecraft.getInstance().mouseHandler.isLeftPressed();
        String key = !enabled ? "off" : pressed ? "pressed" : hover ? "hover" : switch (kind) {
            case "main", "blue", "danger" -> kind;
            default -> "plain";
        };
        patch(g, "button_" + key, x, y, w, h, 28, 18, 7, 5, 7, 5);
    }

    public static void scroll(GuiGraphics g, int x, UiScroll bar) {
        if (bar.height() <= 0 || bar.maximum() <= 0) return;
        patch(g, "rail", x, bar.top(), 4, bar.height(), 4, 8, 1, 1, 1, 1);
        if (bar.maximum() > 0 && bar.thumb() > 0) {
            patch(g, "thumb", x, bar.y(), 4, bar.thumb(), 4, 23, 0, 3, 0, 3);
        }
    }

    public static Function<Button.Builder, Button> painter(String kind) {
        return builder -> new ArtButton(builder, kind);
    }
    private static final class ArtButton extends Button {
        private final String kind;
        private ArtButton(Builder builder, String kind) { super(builder); this.kind = kind; }
        @Override protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float delta) {
            boolean over = active && isHoveredOrFocused();
            JournalArt.button(g, getX(), getY(), getWidth(), getHeight(), over, active, kind);
            if (getHeight() >= 8) UiButton.caption(g, Minecraft.getInstance().font, this,
                    !active ? 0xff6e6351 : over ? 0xffffffff : 0xfffff5d9);
        }
    }
}
