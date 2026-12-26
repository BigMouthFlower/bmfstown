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
    private static final int H = 196;
    private static final int PAD = 14;
    private static final int[] PRESETS = {50, 100, 200, 250};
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

    @Override
    protected void init() {
        int left = (width - W) / 2;
        int top = (height - H) / 2;
        int inner = W - PAD * 2;

        int presetWidth = (inner - 12) / 4;
        for (int i = 0; i < PRESETS.length; i++) {
            int years = PRESETS[i];
            addRenderableWidget(Button.builder(Component.translatable("gui.bmfstown.prehistory.years_value", years),
                    ignored -> choose(years))
                    .bounds(left + PAD + i * (presetWidth + 4), top + 66, presetWidth, 20)
                    .build(UiButton.painter(THEME)));
        }

        String draft = yearsBox == null ? "50" : yearsBox.getValue();
        yearsBox = new EditBox(font, left + PAD, top + 93, 168, 18, tr("years_label"));
        yearsBox.setMaxLength(9);
        yearsBox.setFilter(value -> value.matches("[0-9]*"));
        yearsBox.setValue(draft);
        yearsBox.setHint(tr("custom_hint"));
        yearsBox.setResponder(value -> {
            if (!error.isEmpty()) error = "";
        });
        addRenderableWidget(yearsBox);
        setInitialFocus(yearsBox);

        addRenderableWidget(Button.builder(Component.literal("1000"), ignored -> choose(1000))
                .bounds(left + PAD + 176, top + 93, 64, 18).build(UiButton.painter(THEME)));
        addRenderableWidget(Button.builder(Component.literal("10000"), ignored -> choose(10000))
                .bounds(left + PAD + 244, top + 93, 68, 18).build(UiButton.painter(THEME)));

        int cx = width / 2;
        int buttonY = top + H - 30;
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
        int left = (width - W) / 2;
        int top = (height - H) / 2;
        int cx = width / 2;
        THEME.frame(g, left, top, W, H);
        g.drawString(font, title, cx - font.width(title) / 2, top + 10, THEME.title(), false);
        THEME.rule(g, left + PAD, top + 22, W - PAD * 2);
        int y = top + 29;
        for (var line : font.split(tr("hint"), W - PAD * 2)) {
            g.drawString(font, line, left + PAD, y, THEME.muted(), false);
            y += 9;
        }
        g.drawString(font, tr("years_label"), left + PAD, top + 55, THEME.ink(), false);
        if (!error.isEmpty()) {
            g.drawString(font, error, left + PAD, top + 116, THEME.negative(), false);
        }
        THEME.rule(g, left + PAD, top + H - 38, W - PAD * 2);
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
