package com.bmf.bmfstown.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.List;

/** Ordinary game controls, equal treatment of both choices, no dramatization or timing hint. */
public final class FogContentScreen extends Screen {
    private final Screen parent;
    private final boolean noticeOnly;
    private List<FormattedCharSequence> warning = List.of(), instruction = List.of();
    private int panelWidth, top, buttonY, observedRevision;

    public FogContentScreen(Screen parent, boolean noticeOnly) {
        super(FogContentClient.tr("title"));
        this.parent = parent;
        this.noticeOnly = noticeOnly;
    }

    @Override
    protected void init() {
        observedRevision = FogContentClient.revision();
        boolean editable = !noticeOnly && FogContentClient.editable();
        boolean choice = !noticeOnly && FogContentClient.known();
        panelWidth = Math.max(10, Math.min(320, width - 20));
        warning = font.split(FogContentClient.tr("warning"), panelWidth);
        Component detail = choice ? (FogContentClient.pending() ? FogContentClient.tr("pending")
                : FogContentClient.tr("instruction")) : FogContentClient.remoteStatus();
        instruction = font.split(detail, panelWidth);
        int remoteHintLines = noticeOnly ? font.split(FogContentClient.tr("remote_hint"), panelWidth).size() : 0;
        int neededWidth = Math.max(font.width(FogContentClient.tr("enable")),
                font.width(FogContentClient.tr("disable"))) + 14;
        int buttonWidth = (panelWidth - 8) / 2;
        boolean stacked = buttonWidth < neededWidth;
        int buttonHeight = choice && stacked ? 48 : 20;
        int contentHeight = 22 + warning.size() * 10 + 9 + instruction.size() * 10
                + (remoteHintLines > 0 ? 6 + remoteHintLines * 10 : 0) + 12 + buttonHeight;
        top = Math.max(4, (height - contentHeight) / 2);
        buttonY = top + contentHeight - buttonHeight;
        int left = (width - panelWidth) / 2;
        if (choice) {
            Button off = Button.builder(FogContentClient.tr("disable"), b -> choose(false))
                    .bounds(stacked ? left : width / 2 - 4 - buttonWidth, buttonY,
                            stacked ? panelWidth : buttonWidth, 20).build();
            Button on = Button.builder(FogContentClient.tr("enable"), b -> choose(true))
                    .bounds(stacked ? left : width / 2 + 4, buttonY + (stacked ? 28 : 0),
                            stacked ? panelWidth : buttonWidth, 20).build();
            off.active = on.active = editable;
            addRenderableWidget(off);
            addRenderableWidget(on);
        } else {
            int w = Math.min(panelWidth, 200);
            addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> onClose())
                    .bounds((width - w) / 2, buttonY, w, 20).build());
        }
    }

    private void choose(boolean enable) {
        FogContentClient.choose(enable);
        rebuildWidgets();
    }

    @Override
    public void tick() {
        if (observedRevision == FogContentClient.revision()) return;
        if (!FogContentClient.known()) {
            onClose();
            return;
        }
        if (!noticeOnly && !FogContentClient.pending() && FogContentClient.selected()) {
            onClose();
            return;
        }
        rebuildWidgets();
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(font, title, width / 2, top, 0xFFFFFF);
        int left = (width - panelWidth) / 2;
        int y = top + 22;
        for (var line : warning) {
            graphics.drawString(font, line, left, y, 0xFFFFFF);
            y += 10;
        }
        y += 9;
        for (var line : instruction) {
            graphics.drawString(font, line, left, y, 0xFFFFFF);
            y += 10;
        }
        if (noticeOnly) {
            y += 6;
            for (var line : font.split(FogContentClient.tr("remote_hint"), panelWidth)) {
                graphics.drawString(font, line, left, y, 0xBBBBBB);
                y += 10;
            }
        }
    }

    @Override
    public void onClose() { if (minecraft != null) minecraft.setScreen(parent); }
    // The integrated server must be able to process the setting while this screen is up.
    @Override
    public boolean isPauseScreen() { return false; }
}
