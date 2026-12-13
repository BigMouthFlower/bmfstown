package com.bmf.bmfstown.client;

import com.bmf.bmfstown.network.CaravanPackets;
import com.bmf.bmfstown.network.CaravanPackets.Action;
import com.bmf.bmfstown.network.CaravanPackets.Page;
import com.bmf.bmfstown.network.ModNetworking;
import com.bmf.bmfstown.trade.CaravanTrade;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** 不打开来客的容器。报价、对象、关系与申请状态完全来自服务端。 */
public final class CaravanScreen extends Screen {
    private Page page;
    private boolean waiting, confirm;
    private int x, y, w;
    private float scale = 1;

    private CaravanScreen(Page page) {
        super(t("title", page.visitor()));
        this.page = page;
    }

    private static Component t(String key, Object... args) {
        return Component.translatable("caravan.bmfstown." + key, args);
    }

    public static void show(Page response) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        if (response.replyTo() == null) {
            if (mc.screen == null || mc.screen instanceof CaravanScreen) mc.setScreen(new CaravanScreen(response));
            return;
        }
        if (!(mc.screen instanceof CaravanScreen screen) || !screen.page.ticket().equals(response.replyTo())) return;
        if (response.stock() == -2) {
            screen.onClose();
            mc.player.displayClientMessage(Component.translatable(response.message()), true);
            return;
        }
        screen.page = response;
        screen.waiting = false;
        screen.confirm = false;
        screen.rebuildWidgets();
    }

    private void send(Action action) {
        if (waiting) return;
        waiting = true;
        ModNetworking.sendToServer(new CaravanPackets.Request(page.ticket(), action.ordinal()));
    }

    private void button(int left, int top, int size, Component caption, boolean enabled, Runnable action) {
        var button = Button.builder(caption, b -> action.run()).bounds(x + left, y + top, size, 18).build();
        button.active = enabled;
        addRenderableWidget(button);
    }

    private boolean has(int bit) { return page.stock() >= 0 && (page.stock() & bit) != 0; }

    @Override protected void init() {
        // 原版最小逻辑视图为 320×240；若外部窗口进一步缩小，控件与命中一同缩放。
        scale = Math.min(1.0F, Math.min(Math.max(1, width) / 320.0F, Math.max(1, height) / 240.0F));
        int viewWidth = Math.round(width / scale);
        w = Math.min(330, viewWidth - 18);
        x = (viewWidth - w) / 2;
        y = (Math.round(height / scale) - 224) / 2;
        int half = (w - 4) / 2;
        if (confirm) {
            button(0, 112, half, t("confirm"), true, () -> send(Action.ROB));
            button(half + 4, 112, half, t("cancel"), true, () -> { confirm = false; rebuildWidgets(); });
            return;
        }
        if (page.stock() >= 0) {
            button(0, 18, w, t("exchange", page.goods()), has(CaravanTrade.SWAP), () -> send(Action.EXCHANGE));
            button(0, 38, w, t("help"), has(CaravanTrade.REQUEST), () -> send(Action.HELP));
            button(0, 58, w, t("present"), has(CaravanTrade.GIFT), () -> send(Action.PRESENT));
            if (has(CaravanTrade.PET)) {
                button(0, 81, 23, Component.literal("<"), true, () -> send(Action.BEFORE));
                button(w - 23, 81, 23, Component.literal(">"), true, () -> send(Action.NEXT));
                button(0, 130, w, t(page.friend() ? "friend" : page.local() ? "assign" : "buy", page.animal()),
                        page.denied().isEmpty(), () -> send(Action.ANIMAL));
            }
            button(0, 152, half, t("rob"), has(CaravanTrade.SWAP), () -> { confirm = true; rebuildWidgets(); });
        }
        button(half + 4, 152, half, t("settle"), page.settle(), () -> send(Action.SETTLE));
        button(0, 204, half, t("refresh"), true, () -> send(Action.REFRESH));
        button(half + 4, 204, half, t("leave"), true, this::onClose);
    }

    @Override public void renderBackground(GuiGraphics g, int mx, int my, float partial) {
        g.fill(x - 6, y - 5, x + w + 6, y + 228, 0xff222632);
        g.renderOutline(x - 6, y - 5, w + 12, 233, 0xffb9a575);
    }

    private void label(GuiGraphics g, Component text, int row, int max, int color) {
        String caption = text.getString();
        if (font.width(caption) > max) caption = font.plainSubstrByWidth(caption, max - 10) + "...";
        g.drawCenteredString(font, caption, x + w / 2, y + row, color);
    }

    @Override public boolean mouseClicked(double mx, double my, int button) {
        return super.mouseClicked(Math.floor(mx) / scale, Math.floor(my) / scale, button);
    }

    @Override public boolean mouseReleased(double mx, double my, int button) {
        return super.mouseReleased(Math.floor(mx) / scale, Math.floor(my) / scale, button);
    }

    @Override public void render(GuiGraphics g, int mx, int my, float partial) {
        super.renderBackground(g, mx, my, partial);
        g.pose().pushPose();
        try {
            g.pose().scale(scale, scale, 1);
            drawPanel(g, (int)Math.floor(mx / scale), (int)Math.floor(my / scale), partial);
        } finally {
            g.pose().popPose();
        }
    }

    private void drawPanel(GuiGraphics g, int mx, int my, float partial) {
        super.render(g, mx, my, partial);
        label(g, t("title", page.visitor()), 3, w, 0xffebce91);
        if (confirm) {
            label(g, t("warning", page.goods()), 72, w, 0xffffbbaa);
            label(g, t("penalty"), 87, w, 0xffffbbaa);
            return;
        }
        if (page.stock() < 0) {
            label(g, t("visitor"), 62, w, 0xffe2e0d5);
            label(g, t(page.settle() ? "application" : "no_application"), 80, w, 0xffe2e0d5);
        } else if (!has(CaravanTrade.PET)) {
            label(g, t("empty"), 102, w, 0xffd1d1d1);
        } else {
            Component recipient = page.local() ? Component.literal(page.target()) : t("self");
            label(g, t("target", recipient), 86, w - 50, 0xfff5e8cd);
            if (!page.denied().isEmpty()) {
                boolean full = page.denied().equals("pet.bmfstown.full");
                if (full) label(g, t(page.likes() ? "full_liked" : "full_other"), 105, w, 0xffe2e0d5);
                int line = full ? 116 : 105;
                for (var part : font.split(Component.translatable(page.denied()), w)) {
                    g.drawCenteredString(font, part, x + w / 2, y + line, 0xffffb49f);
                    if ((line += 11) > 116) break;
                }
            } else {
                label(g, t(page.local() ? page.likes() ? "liked" : "neutral" : "take"), 105, w, 0xffb2e0c2);
                label(g, t(page.friend() ? "free" : page.local() ? "price" : "leash"), 117, w, 0xffe2e0d5);
            }
        }
        Component note = waiting ? t("wait") : page.message().isBlank() ? t("hint")
                : Component.translatable(page.message());
        int line = 176;
        for (var part : font.split(note, w)) {
            g.drawCenteredString(font, part, x + w / 2, y + line, 0xffebce91);
            if ((line += 11) > 187) break;
        }
    }

    @Override public boolean isPauseScreen() { return false; }
}
