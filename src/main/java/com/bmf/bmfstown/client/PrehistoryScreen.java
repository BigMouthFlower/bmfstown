package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiButton;
import com.bmf.bmfstown.client.ui.UiTheme;
import com.bmf.bmfstown.network.ModNetworking;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** 首次建镇前选择世界共用的前史年数；确认后由服务端锁定，最低 50 年。 */
public final class PrehistoryScreen extends Screen {
    private static final UiTheme THEME = UiTheme.PAPER;
    private static final int W = 340;
    private static final int H = 166;
    private static final int PAD = 14;
    private static final int[] PRESETS = {50, 100, 150, 200, 250};
    private static final int MIN_YEARS = 50;
    private EditBox yearsBox;
    private String error = "";

    public static void open() {
        var game = net.minecraft.client.Minecraft.getInstance();
        if (game.screen == null) game.setScreen(new PrehistoryScreen());
    }

    public PrehistoryScreen() {
        super(Component.translatable("gui.bmfstown.prehistory.title"));
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("gui.bmfstown.prehistory." + key, args);
    }

    private int panelWidth() {
        return Math.min(W, width - 8);
    }

    private int hintExtraHeight() {
        return Math.max(0, font.split(tr("hint"), panelWidth() - PAD * 2).size() - 2) * 9;
    }

    @Override
    protected void init() {
        int panelWidth = panelWidth();
        int extra = hintExtraHeight();
        int left = (width - panelWidth) / 2;
        int top = (height - H - extra) / 2;
        int inner = panelWidth - PAD * 2;

        int gap = 4;
        int presetWidth = (inner - gap * (PRESETS.length - 1)) / PRESETS.length;
        int presetLeft = left + (panelWidth - presetWidth * PRESETS.length - gap * (PRESETS.length - 1)) / 2;
        for (int i = 0; i < PRESETS.length; i++) {
            int years = PRESETS[i];
            addRenderableWidget(Button.builder(Component.translatable("gui.bmfstown.prehistory.years_value", years),
                    ignored -> choose(years))
                    .bounds(presetLeft + i * (presetWidth + gap), top + 66 + extra, presetWidth, 20)
                    .build(UiButton.painter(THEME)));
        }

        String draft = yearsBox == null ? "50" : yearsBox.getValue();
        int fieldLeft = left + PAD + font.width(tr("custom_label")) + 6;
        int fieldRight = left + panelWidth - PAD - font.width(tr("year_unit")) - 6;
        yearsBox = new EditBox(font, fieldLeft, top + 93 + extra, fieldRight - fieldLeft, 18, tr("custom_hint"));
        yearsBox.setMaxLength(9);
        yearsBox.setFilter(value -> value.matches("[0-9]*"));
        yearsBox.setValue(draft);
        yearsBox.setHint(tr("custom_hint"));
        yearsBox.setResponder(value -> {
            if (!error.isEmpty()) error = "";
        });
        addRenderableWidget(yearsBox);
        setInitialFocus(yearsBox);

        int cx = width / 2;
        int buttonY = top + H + extra - 30;
        addRenderableWidget(Button.builder(tr("confirm"), ignored -> confirm())
                .bounds(cx - 104, buttonY, 100, 20).build(UiButton.painter(THEME)));
        addRenderableWidget(Button.builder(tr("cancel"), ignored -> onClose())
                .bounds(cx + 4, buttonY, 100, 20).build(UiButton.painter(THEME)));
    }

    private void choose(int years) {
        if (yearsBox != null) yearsBox.setValue(Integer.toString(years));
        error = "";
    }

    private void confirm() {
        String raw = yearsBox == null ? "" : yearsBox.getValue().strip();
        long years;
        try {
            years = Long.parseLong(raw);
        } catch (NumberFormatException invalid) {
            error = tr("error_number").getString();
            return;
        }
        if (years < MIN_YEARS) {
            error = tr("error_min", MIN_YEARS).getString();
            return;
        }
        if (years > Integer.MAX_VALUE) {
            error = tr("error_max").getString();
            return;
        }
        ModNetworking.sendToServer(new ModNetworking.WandFoundPayload((int) years));
        onClose();
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(g, mouseX, mouseY, partialTick);
        int panelWidth = panelWidth();
        int extra = hintExtraHeight();
        int left = (width - panelWidth) / 2;
        int top = (height - H - extra) / 2;
        int cx = width / 2;
        THEME.frame(g, left, top, panelWidth, H + extra);
        g.drawString(font, title, cx - font.width(title) / 2, top + 10, THEME.title(), false);
        THEME.rule(g, left + PAD, top + 22, panelWidth - PAD * 2);
        int y = top + 29;
        for (var line : font.split(tr("hint"), panelWidth - PAD * 2)) {
            g.drawString(font, line, left + PAD, y, THEME.muted(), false);
            y += 9;
        }
        g.drawString(font, tr("years_label"), left + PAD, top + 55 + extra, THEME.ink(), false);
        g.drawString(font, tr("custom_label"), left + PAD, top + 98 + extra, THEME.ink(), false);
        g.drawString(font, tr("year_unit"), left + panelWidth - PAD - font.width(tr("year_unit")), top + 98 + extra, THEME.ink(), false);
        if (!error.isEmpty()) {
            g.drawString(font, error, left + PAD, top + 116 + extra, THEME.negative(), false);
        }
        THEME.rule(g, left + PAD, top + H + extra - 38, panelWidth - PAD * 2);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
            confirm();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void onClose() {
        if (minecraft != null) minecraft.setScreen(null);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
