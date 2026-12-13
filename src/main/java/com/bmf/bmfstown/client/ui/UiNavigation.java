package com.bmf.bmfstown.client.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/** No global screen stack: each opener passes its actual preceding screen where safe. */
public final class UiNavigation {
    private UiNavigation() {}

    public static boolean inventoryKey(Minecraft game, int keyCode, int scanCode) {
        return game != null && game.options.keyInventory.matches(keyCode, scanCode);
    }

    public static void back(Minecraft game, Screen parent) {
        if (game != null) game.setScreen(parent);
    }

    /** Preserve ordinary click actions even if a primary or secondary button is also bound. */
    public static boolean inventoryMouse(Minecraft game, int button) {
        return game != null && button >= 2 && game.options.keyInventory.matchesMouse(button);
    }
}