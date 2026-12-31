package com.bmf.bmfstown.client.ui;

import net.minecraft.client.gui.GuiGraphics;

/** Blank register artwork with native-size binding, rings and section tab.
 * Content and real game widgets are placed by each business screen. */
public final class RegisterArt {
    private RegisterArt() {}

    /** Vanilla hints use a shadow intended for a dark input. Keep the real editor and its caret. */
    public static void hint(GuiGraphics g, net.minecraft.client.gui.Font font,
                            net.minecraft.client.gui.components.EditBox box, net.minecraft.network.chat.Component text) {
        if (!box.isFocused() && box.getValue().isEmpty())
            g.drawString(font, font.plainSubstrByWidth(text.getString(),box.getWidth()),
                    box.getX(),box.getY(),0xff746751,false);
    }

    private static final int CANVAS_W = 480, CANVAS_H = 280;
    private static final int W = 448, H = 260;

    /** Business data has its own insets; it never determines the bounds of the register. */
    public static int bodyWidth() { return W; }
    public static int bodyHeight() { return H; }
    public static int bodyX(int screenWidth) { return (screenWidth - CANVAS_W) / 2 + 12; }
    public static int bodyY(int screenHeight) { return (screenHeight - CANVAS_H) / 2 + 16; }

    /** Draw the same complete object behind every page. All coordinates are in design pixels. */
    public static void frame(GuiGraphics g, String section, int screenWidth, int screenHeight) {
        int x = bodyX(screenWidth), y = bodyY(screenHeight);
        Art08.draw(g, "layers/register-body", x, y, W, H);
        Art08.draw(g, "sprites/loop8", x - 10, y + 26, 34, 18);
        Art08.draw(g, "sprites/loop8", x - 10, y + 117, 34, 18);
        Art08.draw(g, "sprites/loop8", x - 10, y + 206, 34, 18);
        Art08.draw(g, "sprites/pencil8", x + 283, y - 16, 142, 27);
        int tab = switch (section) {
            case "chest" -> 0;
            case "hammer" -> 1;
            case "helm" -> 2;
            case "banner" -> 3;
            case "home" -> 4;
            default -> -1;
        };
        if (tab >= 0)
            Art08.draw(g, "sprites/tab8-" + section, x + 431, y + 38 + 35 * tab, 34, 30);
    }
}
