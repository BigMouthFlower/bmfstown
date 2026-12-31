package com.bmf.bmfstown.client.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/** No global screen stack: each opener passes its actual preceding screen where safe. */
public final class UiNavigation {
    private UiNavigation() {}

    /** Screen-owned navigation: omit both the shared full-exit glyph and its hit target. */
    public interface LocalCloseControl {}

    /** Paper screens opt into edit-before-back behavior; existing screens keep their input semantics. */
    public interface PaperNavigation extends LocalCloseControl {}

    public interface ExitChain {
        /** Close the whole navigation chain, asking before discarding an editable draft. */
        void exitAll();
    }

    public static void closeAll(Screen screen) {
        if (screen instanceof ExitChain chain) { chain.exitAll(); return; }
        Minecraft game = Minecraft.getInstance();
        if (game.player != null && game.player.containerMenu != game.player.inventoryMenu) {
            game.player.closeContainer();
        }
        if (game.screen != null) game.setScreen(null);
    }


    public static boolean inventoryKey(Minecraft game, int keyCode, int scanCode) {
        return game != null && !typing(game.screen) && game.options.keyInventory.matches(keyCode, scanCode);
    }

    public static boolean typing(Screen screen) {
        return focusedEditor(screen) != null;
    }

    static net.minecraft.client.gui.components.EditBox focusedEditor(Screen screen) {
        if (screen == null) return null;
        net.minecraft.client.gui.components.events.GuiEventListener focus = screen.getFocused();
        while (focus != null) {
            if (focus instanceof net.minecraft.client.gui.components.EditBox edit) return edit.visible && edit.isFocused() ? edit : null;
            if (!(focus instanceof net.minecraft.client.gui.components.events.ContainerEventHandler group)) break;
            var next = group.getFocused();
            if (next == focus) break;
            focus = next;
        }
        return null;
    }

    /** A mod-owned confirmation. Navigation cancels it, never confirms. */
    public static class Confirmation extends net.minecraft.client.gui.screens.ConfirmScreen {
        private final it.unimi.dsi.fastutil.booleans.BooleanConsumer result;
        public Confirmation(it.unimi.dsi.fastutil.booleans.BooleanConsumer callback,
                            net.minecraft.network.chat.Component title, net.minecraft.network.chat.Component message) {
            super(callback, title, message);
            result = callback;
        }
        @Override public void onClose() { result.accept(false); }
    }

    public static void back(Minecraft game, Screen parent) {
        if (game != null) game.setScreen(parent);
    }

    /** Preserve ordinary click actions even if a primary or secondary button is also bound. */
    public static boolean inventoryMouse(Minecraft game, int button) {
        return game != null && button >= 2 && game.options.keyInventory.matchesMouse(button);
    }
}