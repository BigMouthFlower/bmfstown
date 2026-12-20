package com.bmf.bmfstown.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.BookViewScreen;

/** Paint in the paper margins before vanilla renders page text, links, tooltips and controls. */
final class DecoratedBookScreen extends BookViewScreen {
    private final int binding;
    DecoratedBookScreen(BookAccess pages, int binding) {
        super(pages);
        this.binding = binding;
    }
    @Override public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(g, mouseX, mouseY, partialTick);
        BindingArt.page(g, (width-192)/2, binding);
    }
}
