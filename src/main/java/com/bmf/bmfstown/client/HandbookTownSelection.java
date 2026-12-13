package com.bmf.bmfstown.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.UUID;
import java.util.function.Consumer;

final class HandbookTownSelection extends Screen {
    private final UUID current;
    private final Consumer<TownHandbookClient.TownView> callback;
    private int start;

    HandbookTownSelection(UUID current, Consumer<TownHandbookClient.TownView> callback) {
        super(DiplomacyScreen.tr("choose_town"));
        this.current = current;
        this.callback = callback;
    }

    @Override protected void init() {
        var towns = TownHandbookClient.towns();
        int rows = Math.max(1, (height - 66) / 22);
        int w = Math.min(240, width - 12), x = (width - w) / 2;
        start = Math.max(0, Math.min(start, Math.max(0, towns.size() - 1)));
        for (int i = 0; i < rows && i + start < towns.size(); i++) {
            var town = towns.get(i + start);
            var label = (town.id().equals(current) ? "✓ " : "") + town.name() + " · " + town.dimension();
            addRenderableWidget(Button.builder(Component.literal(font.plainSubstrByWidth(label, w - 10)),
                    ignored -> callback.accept(town)).bounds(x, 28 + i * 22, w, 20).build());
        }
        int part = (w - 8) / 3;
        addRenderableWidget(Button.builder(Component.literal("<"), ignored -> {
            start = Math.max(0, start - rows); rebuildWidgets();
        }).bounds(x, height - 25, part, 20).build()).active = start > 0;
        addRenderableWidget(Button.builder(DiplomacyScreen.tr("back"), ignored -> onClose())
                .bounds(x + part + 4, height - 25, part, 20).build());
        addRenderableWidget(Button.builder(Component.literal(">"), ignored -> {
            start += rows; rebuildWidgets();
        }).bounds(x + 2 * (part + 4), height - 25, part, 20).build()).active = start + rows < towns.size();
    }

    @Override public void render(GuiGraphics g, int mx, int my, float delta) {
        g.fillGradient(0, 0, width, height, 0xF01B1612, 0xEF282019);
        g.drawCenteredString(font, getTitle(), width / 2, 9, 0xF2DBA9);
        super.render(g, mx, my, delta);
    }

    @Override public void renderBackground(GuiGraphics graphics, int x, int y, float partialTick) {
        // The screen draws its own background before its rows. Default blur would blur the rows.
    }

    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { callback.accept(null); }
}
