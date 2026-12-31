package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.JournalArt;
import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.client.ui.UiTheme;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/** Temporary town picker shared by the handbook and diplomacy. Cancel returns to the caller. */
final class HandbookTownSelection extends Screen implements UiNavigation.LocalCloseControl {
    private final UUID current;
    private final Consumer<TownHandbookClient.TownView> callback;
    private List<TownHandbookClient.TownView> snapshot = List.of();
    private int start = -1;
    private int x, y, w, h, rows;

    HandbookTownSelection(UUID current, Consumer<TownHandbookClient.TownView> callback) {
        super(DiplomacyScreen.tr("choose_town"));
        this.current = current;
        this.callback = callback;
    }

    @Override protected void init() {
        snapshot = TownHandbookClient.towns();
        rows = Math.min(9, Math.max(1, Math.min(snapshot.size(), (height - 76) / 22)));
        w = Math.min(260, width - 20);
        h = rows * 22 + 62;
        x = (width - w) / 2;
        y = (height - h) / 2;
        if (start < 0) {
            start = 0;
            for (int i = 0; i < snapshot.size(); i++) {
                if (snapshot.get(i).id().equals(current)) start = i;
            }
        }
        start = Math.min(start / rows * rows, Math.max(0, snapshot.size() - 1) / rows * rows);
        for (int i = 0; i < rows && start + i < snapshot.size(); i++) {
            var town = snapshot.get(start + i);
            String label = (town.id().equals(current) ? "✓ " : "") + town.name() + " · " + TownHandbookScreen.dimensionName(town.dimension());
            String shown = font.width(label) <= w - 30 ? label
                    : font.plainSubstrByWidth(label, w - 30 - font.width("…")) + "…";
            var pick = addRenderableWidget(Button.builder(Component.literal(shown), ignored -> {
                var now = TownHandbookClient.towns().stream().filter(t -> t.id().equals(town.id())).findFirst();
                if (now.isPresent()) callback.accept(now.get());
                else rebuildWidgets();
            }).bounds(x + 10, y + 26 + i * 22, w - 20, 20).build(JournalArt.painter(town.id().equals(current) ? "blue" : "plain")));
            if (!shown.equals(label)) pick.setTooltip(Tooltip.create(Component.literal(label)));
        }
        int bottom = y + h - 29;
        addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL, ignored -> onClose())
                .bounds(x + 10, bottom, 70, 20).build(JournalArt.painter("plain")));
        if (snapshot.size() > rows) {
            addRenderableWidget(Button.builder(Component.literal("<"), ignored -> page(-1))
                    .bounds(x + w - 74, bottom, 30, 20).build(JournalArt.painter("plain"))).active = start > 0;
            addRenderableWidget(Button.builder(Component.literal(">"), ignored -> page(1))
                    .bounds(x + w - 40, bottom, 30, 20).build(JournalArt.painter("plain"))).active = start + rows < snapshot.size();
        }
    }

    private void page(int direction) {
        int next = start + rows * direction;
        if (next >= 0 && next < snapshot.size()) {
            start = next;
            rebuildWidgets();
        }
    }

    @Override public void tick() {
        if (snapshot != TownHandbookClient.towns()) rebuildWidgets();
    }

    @Override public boolean mouseClicked(double mx, double my, int button) {
        if (!UiNavigation.inventoryMouse(minecraft, button)) return super.mouseClicked(mx, my, button);
        onClose();
        return true;
    }

    @Override public boolean mouseScrolled(double mx, double my, double dx, double dy) {
        if (dy == 0) return false;
        page(dy > 0 ? -1 : 1);
        return true;
    }

    @Override public boolean keyPressed(int key, int scan, int modifiers) {
        if (UiNavigation.inventoryKey(minecraft, key, scan)) {
            onClose();
            return true;
        }
        if (key == GLFW.GLFW_KEY_LEFT || key == GLFW.GLFW_KEY_RIGHT) {
            page(key == GLFW.GLFW_KEY_LEFT ? -1 : 1);
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override public void renderBackground(GuiGraphics g, int mx, int my, float delta) {
        g.fill(0, 0, width, height, 0x970d0a08);
        UiTheme.PAPER.frame(g, x, y, w, h);
        g.drawString(font, title, x + 12, y + 11, UiTheme.PAPER.title(), false);
        int count = Math.max(1, (snapshot.size() + rows - 1) / rows);
        String position = (start / rows + 1) + " / " + count;
        if (count > 1) g.drawString(font, position, x + w - 12 - font.width(position), y + 11, UiTheme.PAPER.muted(), false);
        UiTheme.PAPER.rule(g, x + 10, y + 22, w - 20);
        if (snapshot.isEmpty()) g.drawString(font, Component.translatable("gui.bmfstown.handbook.zones_empty"),
                x + 12, y + 30, UiTheme.PAPER.muted(), false);
    }

    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { callback.accept(null); }
}
