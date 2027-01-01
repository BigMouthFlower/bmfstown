package com.bmf.bmfstown.client.speech;

import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.client.FogContentClient;
import com.bmf.bmfstown.client.FogContentScreen;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import java.util.Locale;

/** Native controls retain keyboard navigation, narration, reverse cycling and mouse-wheel support. */
public final class SpeechSettingsScreen extends Screen implements com.bmf.bmfstown.client.ui.UiNavigation.LocalCloseControl {
    private final Screen parent;
    private CycleButton<SpeechSettings.Mode> mode;
    private CycleButton<Integer> subtitleSeconds, bubbleSeconds, limit;
    private CycleButton<Double> opacity;
    private CycleButton<Boolean> name, arrow, heightHint, recent;
    private Button horror;
    private int top;
    private boolean saveFailed;

    public SpeechSettingsScreen(Screen parent) {
        super(tr("title"));
        this.parent = parent;
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("gui.bmfstown.speech_settings." + key, args);
    }

    @Override
    protected void init() {
        var s = SpeechSettings.get();
        int half = Math.min(170, (width - 20) / 2);
        int left = width / 2 - half - 2;
        int right = width / 2 + 2;
        int step = Math.clamp((height - 56) / 7, 20, 24);
        top = Math.max(26, Math.min((height - step * 7 + 20) / 2, height - 6 * step - 30));
        mode = addRenderableWidget(CycleButton.<SpeechSettings.Mode>builder(value ->
                        tr("mode." + value.name().toLowerCase(Locale.ROOT)))
                .withValues(SpeechSettings.Mode.values()).withInitialValue(s.mode())
                .withTooltip(value -> Tooltip.create(tr("mode_hint")))
                .create(left, top, half * 2 + 4, 20, tr("mode"), (button, value) -> save()));
        subtitleSeconds = duration(left, top + step, half, "subtitle_time", s.subtitleSeconds());
        bubbleSeconds = duration(right, top + step, half, "bubble_time", s.bubbleSeconds());
        limit = addRenderableWidget(CycleButton.<Integer>builder(value -> Component.literal(value.toString()))
                .withValues(SpeechSettings.LIMITS).withInitialValue(s.subtitleLimit())
                .create(left, top + 2 * step, half, 20, tr("limit"), (button, value) -> save()));
        opacity = addRenderableWidget(CycleButton.<Double>builder(value -> Component.literal(Math.round(value * 100) + "%"))
                .withValues(SpeechSettings.OPACITIES).withInitialValue(s.backgroundOpacity())
                .create(right, top + 2 * step, half, 20, tr("opacity"), (button, value) -> save()));
        name = toggle(left, top + 3 * step, half, "name", s.showName());
        arrow = toggle(right, top + 3 * step, half, "arrow", s.showArrow());
        heightHint = toggle(left, top + 4 * step, half, "height", s.showHeight());
        recent = toggle(right, top + 4 * step, half, "recent", s.recentEnabled());
        addRenderableWidget(Button.builder(tr("history"), button -> minecraft.setScreen(parent instanceof SpeechHistoryScreen ? parent : new SpeechHistoryScreen(this)))
                .bounds(left, top + 5 * step + 6, half, 20).build());
        addRenderableWidget(Button.builder(tr("defaults"), button -> {
            saveFailed = !SpeechSettings.apply(SpeechSettings.DEFAULTS);
            rebuildWidgets();
        }).bounds(right, top + 5 * step + 6, half, 20).build());
        horror = addRenderableWidget(Button.builder(FogContentClient.optionLabel(), button -> {
            if (!FogContentClient.selected()) minecraft.setScreen(new FogContentScreen(this, false));
            else FogContentClient.choose(!FogContentClient.enabled());
            refreshHorror();
        }).bounds(left, top + 6 * step + 10, half, 20).build());
        refreshHorror();
        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, button -> onClose())
                .bounds(right, top + 6 * step + 10, half, 20).build());
    }

    private void refreshHorror() {
        if (horror == null) return;
        horror.setMessage(FogContentClient.optionLabel());
        horror.setTooltip(Tooltip.create(FogContentClient.optionHint()));
        horror.active = FogContentClient.editable();
    }

    @Override
    public void tick() {
        super.tick();
        refreshHorror();
    }

    private CycleButton<Boolean> toggle(int x, int y, int width, String key, boolean current) {
        return addRenderableWidget(CycleButton.onOffBuilder(current)
                .create(x, y, width, 20, tr(key), (button, value) -> save()));
    }

    private CycleButton<Integer> duration(int x, int y, int width, String key, int current) {
        return addRenderableWidget(CycleButton.<Integer>builder(value -> value == 0 ? tr("auto") : tr("seconds", value))
                .withValues(SpeechSettings.TIMES).withInitialValue(current)
                .withTooltip(value -> Tooltip.create(tr("time_hint")))
                .create(x, y, width, 20, tr(key), (button, value) -> save()));
    }

    private void save() {
        saveFailed = !SpeechSettings.apply(new SpeechSettings(mode.getValue(), subtitleSeconds.getValue(),
                bubbleSeconds.getValue(), limit.getValue(), opacity.getValue(), name.getValue(), arrow.getValue(),
                heightHint.getValue(), recent.getValue()));
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        if (!saveFailed || top >= 30) graphics.drawCenteredString(font, title, width / 2, Math.max(2, top - 26), 0xFFFFFF);
        if (saveFailed || top >= 30) {
            graphics.drawCenteredString(font, saveFailed ? tr("save_failed") : tr("local"),
                    width / 2, top - 13, saveFailed ? 0xFF8080 : 0xBBBBBB);
        }
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        // The mod config is also available from the title screen, without a world.
        if (minecraft.player != null && UiNavigation.inventoryKey(minecraft, key, scan)) {
            onClose();
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public void onClose() {
        UiNavigation.back(minecraft, parent);
    }
}
