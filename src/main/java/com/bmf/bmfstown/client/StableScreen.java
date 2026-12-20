package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiTheme;
import com.bmf.bmfstown.network.StablePackets;
import com.bmf.bmfstown.network.StablePackets.Action;
import com.bmf.bmfstown.network.StablePackets.RiderStatus;
import com.bmf.bmfstown.network.StablePackets.Status;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

public final class StableScreen extends Screen {
    private final StablePackets.Page page;
    private int horse, x, y, w;
    private static final UiTheme SHELL = UiTheme.INVENTORY, WELL = UiTheme.CHARCOAL;

    private StableScreen(StablePackets.Page page) {
        super(Component.translatable("block.bmfstown.tack_rack"));
        this.page = page;
        horse = page.selected();
    }

    public static void receive(StablePackets.Page page) {
        var mc = Minecraft.getInstance();
        if (mc.level == null) return;
        if (!page.previous().equals(new java.util.UUID(0, 0))) {
            if (!(mc.screen instanceof StableScreen previous) || !previous.page.ticket().equals(page.previous())) return;
            if (page.message().equals("unavailable")) {
                mc.setScreen(null);
                if (mc.player != null) mc.player.displayClientMessage(text("unavailable"), true);
                return;
            }
        }
        mc.setScreen(new StableScreen(page));
    }

    @Override public void onClose() {
        if (page.offset() >= 0) act(Action.BACK); else super.onClose();
    }
    @Override public boolean isPauseScreen() { return false; }
    private static Component text(String name, Object... values) {
        return Component.translatable("stable.bmfstown." + name, values);
    }
    private Button button(Component title, int left, int top, int width, boolean enabled, Runnable press) {
        Button button = addRenderableWidget(Button.builder(title, b -> press.run())
                .bounds(x + left, y + top, width, 18).build());
        button.active = enabled;
        return button;
    }
    private void act(Action action) {
        PacketDistributor.sendToServer(new StablePackets.Request(page.ticket(), action, horse, -1));
    }

    @Override protected void init() {
        w = Math.min(318, width - 8);
        x = (width - w) / 2; y = (height - 203) / 2;
        if (page.offset() >= 0) {
            button(Component.literal("<"), 8, 177, 24, page.offset() > 0, () -> act(Action.PREVIOUS));
            button(Component.literal(">"), w - 32, 177, 24,
                    page.offset() + page.riders().size() < page.total(), () -> act(Action.NEXT));
            button(Component.translatable("gui.back"), 35, 177, w - 70, true, () -> act(Action.BACK));
            for (int i = 0; i < page.riders().size(); i++) riderButton(i);
            return;
        }
        for (int step : new int[]{-1, 1}) {
            button(Component.literal(step == -1 ? "<" : ">"), step == -1 ? 8 : w - 26, 23, 18,
                    page.horses().size() > 1, () -> {
                        horse = Math.floorMod(horse + step, page.horses().size());
                        rebuildWidgets();
                    });
        }
        var state = page.horses().isEmpty() ? null : page.horses().get(horse).status();
        int col = (w - 20) / 3;
        boolean registered = state == Status.STABLED || state == Status.ASSIGNED;
        boolean growing = state == Status.FOAL || state == Status.REGISTERED_UNTAMED;
        Component requirement = state == null ? text("lead") : state == Status.READY ? text("register_help")
                : text("state." + state.ordinal());
        button(text("register"), 8, 111, col, state == Status.READY, () -> act(Action.REGISTER))
                .setTooltip(Tooltip.create(registered || growing ? text("already_registered") : requirement));
        button(text("assign"), 10 + col, 111, col, registered, () -> act(Action.PICK))
                .setTooltip(Tooltip.create(registered ? text(page.total() == 0 ? "no_rider" : "assign_help")
                        : growing || state == Status.AWAY ? requirement : text("register_first")));
        button(text("release"), 12 + 2 * col, 111, col, state == Status.ASSIGNED, () -> act(Action.RELEASE))
                .setTooltip(Tooltip.create(state == Status.ASSIGNED ? text("release_help")
                        : state == Status.AWAY ? requirement : text("unbound")));
        button(page.cost() < 0 ? text("withdraw") : page.cost() == 0 ? text("no_seller") : text("order", page.cost()), 8, 133, w - 16,
                page.cost() != 0, () -> act(Action.ORDER))
                .setTooltip(Tooltip.create(text(page.cost() < 0 ? "withdraw_help" : page.cost() == 0 ? "seller_help" : "order_help")));
        button(text("refresh"), 8, 177, (w - 18) / 2, true, () -> act(Action.REFRESH));
        button(Component.translatable("gui.done"), 10 + (w - 18) / 2, 177, (w - 18) / 2, true, this::onClose);
    }

    private void riderButton(int index) {
        var rider = page.riders().get(index);
        boolean free = rider.status() == RiderStatus.FREE;
        boolean current = rider.status() == RiderStatus.CURRENT;
        var state = text("warrior." + rider.status().name().toLowerCase(java.util.Locale.ROOT), rider.mount());
        var label = Component.literal(rider.name() + "  ").append(state);
        var row = Button.builder(label, b -> PacketDistributor.sendToServer(
                        new StablePackets.Request(page.ticket(), Action.ASSIGN, horse, index)))
                .bounds(x + 11, y + 34 + 23 * index, w - 22, 22)
                .build(builder -> new Button(builder) {
                    @Override public void renderWidget(GuiGraphics g, int mx, int my, float partial) {
                        int left = getX(), top = getY();
                        WELL.row(g, left, top, getWidth(), getHeight(), active && isHoveredOrFocused(), current);
                        ResidentPortrait.drawFace(g, rider.skin(), left + 4, top + 3, 16);
                        int room = getWidth() - 33;
                        String description = font.plainSubstrByWidth(state.getString(), room * 2 / 3);
                        int right = left + getWidth() - 5 - font.width(description);
                        String name = font.plainSubstrByWidth(rider.name(), right - left - 29);
                        g.drawString(font, name, left + 24, top + 7, free || current ? WELL.ink() : WELL.muted(), false);
                        g.drawString(font, description, right, top + 7,
                                current ? WELL.accent() : free ? WELL.positive() : WELL.muted(), false);
                    }
                });
        row.active = free;
        row.setTooltip(Tooltip.create(label));
        addRenderableWidget(row);
    }

    private void line(GuiGraphics g, Component content, int top, int color, int limit) {
        String shown = font.plainSubstrByWidth(content.getString(), limit);
        g.drawString(font, shown, x + (w - font.width(shown)) / 2, y + top, color, false);
    }

    private Component horseTitle() {
        String name = page.horses().get(horse).name();
        var display = name.isEmpty() ? Component.translatable("entity.minecraft.horse") : Component.literal(name);
        return Component.literal("#" + (horse + 1) + "/" + page.horses().size() + "  ").append(display);
    }

    @Override public void render(GuiGraphics g, int mx, int my, float partial) {
        renderBackground(g, mx, my, partial);
        SHELL.frame(g, x, y, w, 203);
        if (page.offset() >= 0) {
            line(g, text("choose", horseTitle()), 7, SHELL.title(), w - 20);
            int pages = Math.max(1, (page.total() + StablePackets.PAGE_SIZE - 1) / StablePackets.PAGE_SIZE);
            line(g, text("roster", page.total(), page.offset() / StablePackets.PAGE_SIZE + 1, pages),
                    19, SHELL.muted(), w - 20);
            WELL.well(g, x + 8, y + 31, w - 16, 143);
            if (page.riders().isEmpty()) line(g, text("no_rider"), 97, WELL.muted(), w - 22);
        } else {
            WELL.well(g, x + 8, y + 43, w - 16, 43);
            line(g, title.copy().append("  ·  ").append(page.zone()), 9, SHELL.title(), w - 18);
            if (page.horses().isEmpty()) {
                line(g, text("empty"), 28, SHELL.muted(), w - 56);
                line(g, text("lead"), 60, WELL.ink(), w - 24);
            } else {
                var h = page.horses().get(horse);
                line(g, horseTitle(), 28, SHELL.ink(), w - 56);
                line(g, text("stats", h.health(), h.speed() / 1000.0, h.jump() / 1000.0), 49, WELL.ink(), w - 25);
                line(g, text("state." + h.status().ordinal()), 61, WELL.accent(), w - 25);
                line(g, h.rider().isEmpty() ? text("unbound") : text("rider", h.rider()), 73, WELL.muted(), w - 25);
            }
            line(g, page.total() == 0 ? text("no_rider") : text("candidate", page.total()), 94, SHELL.ink(), w - 20);
            var info = text(page.message().isEmpty() || horse != page.selected() ? "instructions" : page.message());
            int line = 0;
            for (var part : font.split(info, w - 16)) {
                if (line == 2) break;
                g.drawString(font, part, x + (w - font.width(part)) / 2, y + 154 + 10 * line++, SHELL.muted(), false);
            }
        }
        for (var widget : renderables) widget.render(g, mx, my, partial);
    }
}
