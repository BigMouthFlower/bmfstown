package com.bmf.bmfstown.client.ui;

import com.bmf.bmfstown.mixin.MousePositionAccessor;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;

/** Preserves GUI pointer position across a synchronous, accepted menu-to-screen handoff. */
public final class CursorHandoff {
    private CursorHandoff() {}

    public static void run(Runnable transition) {
        Minecraft game = Minecraft.getInstance();
        var from = game.screen;
        var mouse = game.mouseHandler;
        if (from == null || game.player == null || mouse.isMouseGrabbed() || !game.isWindowActive()) {
            transition.run();
            return;
        }
        var player = game.player;
        var level = game.level;
        var window = game.getWindow();
        long handle = window.getWindow();
        int width = window.getScreenWidth();
        int height = window.getScreenHeight();
        // MouseHandler positions are client-window pixels, not scaled GUI coordinates.
        double x = mouse.xpos();
        double y = mouse.ypos();
        transition.run(); // Must still notify the server and release the previous menu normally.
        if (game.screen == null || game.screen == from || game.player != player || game.level != level
                || mouse.isMouseGrabbed() || !game.isWindowActive() || game.getWindow().getWindow() != handle
                || window.getScreenWidth() != width || window.getScreenHeight() != height
                || !Double.isFinite(x) || !Double.isFinite(y) || (x == mouse.xpos() && y == mouse.ypos())) return;
        position(game, x, y);
    }

    /** The native pointer and the first hit-test must agree before the next native move callback. */
    public static void position(Minecraft game, double x, double y) {
        GLFW.glfwSetCursorPos(game.getWindow().getWindow(), x, y);
        var state = (MousePositionAccessor) game.mouseHandler;
        state.bmfstown$cursorX(x);
        state.bmfstown$cursorY(y);
    }
}
