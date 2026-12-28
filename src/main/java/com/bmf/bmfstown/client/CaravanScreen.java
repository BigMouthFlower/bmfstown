package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiButton;
import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.client.ui.UiScroll;
import com.bmf.bmfstown.client.ui.UiTheme;
import com.bmf.bmfstown.network.CaravanPackets;
import com.bmf.bmfstown.network.CaravanPackets.Action;
import com.bmf.bmfstown.network.CaravanPackets.OfferView;
import com.bmf.bmfstown.network.CaravanPackets.Page;
import com.bmf.bmfstown.network.CaravanPackets.PaymentView;
import com.bmf.bmfstown.network.ModNetworking;
import com.bmf.bmfstown.trade.CaravanTrade;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;

/** 不打开来客的容器。货单、可用数量、实付数量、二次确认和交付结果均取自同一张服务端票据。 */
public final class CaravanScreen extends Screen {
    private static final UiTheme THEME = UiTheme.INVENTORY;
    private static final UiTheme LIST = UiTheme.CHARCOAL;
    private static final int ACTION_WIDTH = 70;
    private static final int ROW = 20;
    private Page page;
    private boolean waiting, rob, services;
    private Component receipt;
    private int x, y, w, h, rows, split;
    private int firstOffer, firstPayment;
    // Selection is frozen during confirmation, so only the preview (not request indices) can be filtered.
    private List<PaymentView> payments = List.of();
    private UiScroll dragging;
    private boolean draggingGoods;
    private int grab;
    private List<Offer> offers = List.of();
    private record Offer(int top, int bit, ItemStack price, ItemStack product, Component quote, String action, Action request) {}
    private float scale = 1;

    private CaravanScreen(Page page) {
        super(t("title", page.visitor()));
        this.page = page;
        services = page.offers().isEmpty();
    }

    private static Component t(String key, Object... args) {
        return Component.translatable("caravan.bmfstown." + key, args);
    }

    public static void show(Page response) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        if (response.replyTo() == null) {
            if (mc.screen == null) mc.setScreen(new CaravanScreen(response));
            return;
        }
        if (!(mc.screen instanceof CaravanScreen screen) || !screen.page.ticket().equals(response.replyTo())) return;
        if (response.stock() == -2) {
            mc.setScreen(null);
            mc.player.displayClientMessage(Component.translatable(response.message()), true);
            return;
        }
        if (screen.page.offer() != response.offer() || response.confirming() != screen.page.confirming()) {
            screen.firstPayment = 0;
            screen.firstOffer = Math.clamp(screen.firstOffer,
                    response.offer() - screen.rows + 1, Math.max(0, response.offer()));
        }
        // Use the just-confirmed batch, not a replacement selection in the refreshed manifest.
        screen.receipt = response.message().equals("caravan.bmfstown.robbed") && screen.current() != null
                ? t("rob_receipt", screen.product(screen.current()))
                : response.message().isBlank() ? null : Component.translatable(response.message());
        screen.page = response;
        screen.waiting = false;
        screen.rob = false;
        screen.dragging = null;
        if (response.stock() < 0) screen.services = true;
        screen.rebuildWidgets();
    }

    private void send(Action action) {
        send(action, -1, 0);
    }

    private void send(Action action, int index, int quantity) {
        if (waiting) return;
        waiting = true;
        rebuildWidgets();
        ModNetworking.sendToServer(new CaravanPackets.Request(page.ticket(), action.ordinal(), index, quantity));
    }

    private Button button(int left, int top, int size, Component caption, boolean enabled, Runnable action) {
        var button = Button.builder(caption, b -> action.run()).bounds(x + left, y + top, size, 18).build();
        button.active = enabled && (!waiting || caption.equals(t("leave")));
        return addRenderableWidget(button);
    }

    private boolean has(int bit) {
        return page.stock() >= 0 && (page.stock() & bit) != 0;
    }

    private OfferView current() {
        return page.offer() >= 0 && page.offer() < page.offers().size() ? page.offers().get(page.offer()) : null;
    }

    private boolean available() {
        return has(CaravanTrade.SWAP) && current() != null && current().remaining() > 0;
    }

    private Component robberyIssue() {
        if (!page.robberyDenied().isEmpty()) return Component.translatable(page.robberyDenied());
        return available() ? null : t("gone");
    }

    private boolean barter() {
        return page.stock() >= 0 && !services && !rob;
    }

    @Override protected void init() {
        // 原版最小逻辑视图为 320×240；若外部窗口进一步缩小，控件与命中一同缩放。
        scale = Math.min(1.0F, Math.min(Math.max(1, width) / 320.0F, Math.max(1, height) / 240.0F));
        int viewWidth = Math.round(width / scale), viewHeight = Math.round(height / scale);
        w = Math.min(402, viewWidth - 24);
        rows = Math.clamp(5 + (viewHeight - 240) / ROW, 5, 8);
        h = 222 + (rows - 5) * ROW;
        split = w * 36 / 100;
        x = (viewWidth - w) / 2;
        y = (viewHeight - h) / 2;
        int half = (w - 4) / 2;
        if (rob) {
            button(0, h / 2 + 12, half, t("cancel"), true, this::onClose);
            button(half + 4, h / 2 + 12, half, t("confirm"), robberyIssue() == null, () -> send(Action.ROB));
            return;
        }
        if (page.stock() >= 0 && !page.confirming()) {
            tab(0, half, t("barter.title"), false);
            tab(half + 4, half, t("barter.services"), true);
        }
        if (barter()) {
            barterButtons();
            return;
        }
        if (page.stock() >= 0) serviceButtons();
        button(0, h - 64, page.settle() ? half : w, t("settle"), page.settle(), () -> send(Action.SETTLE))
                .setTooltip(Tooltip.create(t(page.settle() ? "application" : "no_application")));
        if(page.settle())button(half + 4,h - 64,half,t("decline_settlement"),true,() -> send(Action.DECLINE_SETTLEMENT));
        button(0, h - 20, half, t("leave"), true, this::onClose);
        button(half + 4, h - 20, half, t("refresh"), true, () -> send(Action.REFRESH));
    }

    private void tab(int left, int size, Component caption, boolean other) {
        var button = Button.builder(caption, b -> {
            services = other;
            receipt = null; // A gift or purchase receipt does not describe the other tab's selection.
            rebuildWidgets();
        }).bounds(x + left, y + 16, size, 18).build(builder -> new Button(builder) {
            @Override protected void renderWidget(GuiGraphics g, int mx, int my, float partial) {
                boolean selected = other == services;
                THEME.tab(g, getX(), getY(), getWidth(), getHeight(), isHoveredOrFocused(), selected);
                UiButton.caption(g, font, this, selected ? THEME.title() : THEME.muted());
            }
        });
        button.active = other != services && !waiting;
        addRenderableWidget(button);
    }

    private void barterButtons() {
        payments = page.confirming() ? page.payments().stream().filter(p -> p.selected() > 0).toList() : page.payments();
        firstOffer = Math.clamp(firstOffer, 0, Math.max(0, page.offers().size() - rows));
        firstPayment = Math.clamp(firstPayment, 0, Math.max(0, payments.size() - rows));
        if (page.confirming()) {
            // Neither confirmation button overlaps the original exchange button; a double click cannot accept.
            int half = (w - 4) / 2;
            button(0, h - 42, half, t("cancel"), true, () -> send(Action.CANCEL));
            button(half + 4, h - 42, half, t("barter.accept"), available(), () -> send(Action.CONFIRM));
            return;
        }
        for (int i = firstOffer; i < Math.min(firstOffer + rows, page.offers().size()); i++) {
            int index = i;
            OfferView offer = page.offers().get(i);
            var choice = Button.builder(product(offer), b -> send(Action.CHOOSE, index, 0))
                    .bounds(x + 1, y + 50 + (i - firstOffer) * ROW, split - 9, ROW)
                    .build(builder -> new Button(builder) {
                        @Override protected void renderWidget(GuiGraphics g, int mx, int my, float partial) {
                            drawChoice(g, index, getY(), isHoveredOrFocused());
                        }
                    });
            choice.active = !waiting && i != page.offer() && offer.remaining() > 0;
            addRenderableWidget(choice);
        }
        for (int i = firstPayment; i < Math.min(firstPayment + rows, payments.size()); i++) {
            int index = i, row = 51 + (i - firstPayment) * ROW;
            var p = payments.get(i);
            button(w - 46, row, 18, Component.literal("-"), p.selected() > 0,
                    () -> send(Action.REMOVE, index, hasShiftDown() ? 0 : 1));
            button(w - 27, row, 18, Component.literal("+"),
                    available() && page.readiness() < 100 && p.selected() < p.available(),
                    () -> send(Action.ADD, index, hasShiftDown() ? 0 : 1));
        }
        int q = (w - 9) / 4;
        button(0, h - 20, q, t("leave"), true, this::onClose);
        button(q + 3, h - 20, q, t("refresh"), true, () -> send(Action.REFRESH));
        Component issue = robberyIssue();
        var seize = button(2 * (q + 3), h - 20, q, t("rob"), issue == null, () -> { rob = true; rebuildWidgets(); });
        seize.setTooltip(Tooltip.create(issue == null ? t("penalty") : issue.copy().append("\n").append(t("recheck"))));
        var swap = button(3 * (q + 3), h - 20, w - 3 * (q + 3), t("swap_button"),
                available() && page.readiness() == 100, () -> send(Action.EXCHANGE));
        if (!swap.active) swap.setTooltip(Tooltip.create(t(!available() ? "gone" : "barter.hint")));
    }

    private void serviceButtons() {
        int offset = (h - 222) / 2;
        offers = List.of(
                new Offer(offset + 37, CaravanTrade.REQUEST, new ItemStack(Items.BREAD, 3),
                        new ItemStack(Items.HONEYCOMB, 2), t("help"), "help_button", Action.HELP),
                new Offer(offset + 57, CaravanTrade.GIFT, ItemStack.EMPTY,
                        new ItemStack(Items.FEATHER, 2), t("present"), "gift_button", Action.PRESENT));
        for (Offer offer : offers) {
            boolean live = has(offer.bit());
            var button = Button.builder(live ? t(offer.action()) : t("claimed"), b -> send(offer.request()))
                    .bounds(x + w - ACTION_WIDTH, y + offer.top(), ACTION_WIDTH, 18)
                    .tooltip(Tooltip.create(live ? offer.quote() : t("gone"))).build();
            button.active = live && !waiting;
            addRenderableWidget(button);
        }
        if (has(CaravanTrade.PET)) {
            button(0, offset + 80, 22, Component.literal("<"), true, () -> send(Action.BEFORE));
            button(w - 22, offset + 80, 22, Component.literal(">"), true, () -> send(Action.NEXT));
            button(0, offset + 136, w, t(page.friend() ? "friend" : page.local() ? "assign" : "buy",
                    page.animal().getString().isBlank() ? t("animal") : page.animal()),
                    page.denied().isEmpty(), () -> send(Action.ANIMAL));
        }
    }

    @Override public void renderBackground(GuiGraphics g, int mx, int my, float partial) {
        THEME.frame(g, x - 8, y - 7, w + 16, h + 14);
        if (barter()) {
            LIST.well(g, x, y + 49, split, rows * ROW + 2);
            LIST.well(g, x + split + 4, y + 49, w - split - 4, rows * ROW + 2);
        }
    }

    private void label(GuiGraphics g, Component text, int row, int max, int color) {
        String caption = clipped(text, max);
        g.drawString(font, caption, x + (w - font.width(caption)) / 2, y + row, color, false);
    }

    private String clipped(Component text, int max) {
        String caption = text.getString();
        return font.width(caption) <= max ? caption : font.plainSubstrByWidth(caption, max - font.width("…")) + "…";
    }

    private void lines(GuiGraphics g, Component text, int top, int color, int mx, int my) {
        var wrapped = font.split(text, w);
        for (int i = 0; i < Math.min(2, wrapped.size()); i++) {
            var part = wrapped.get(i);
            g.drawString(font, part, x + (w - font.width(part)) / 2, y + top + i * 11, color, false);
        }
        if (wrapped.size() > 2 && mx >= x && mx < x + w && my >= y + top && my < y + top + 22)
            textTooltip(g, List.of(text), mx, my);
    }

    private void textTooltip(GuiGraphics g, List<Component> text, int mx, int my) {
        int wrap = Math.min(220, Math.max(36, width - 24));
        var lines = new java.util.ArrayList<net.minecraft.util.FormattedCharSequence>();
        for (Component part : text) lines.addAll(font.split(part, wrap));
        g.renderTooltip(font, lines, mx, my);
    }

    private UiScroll bar(boolean goods) {
        return UiScroll.of(y + 50, rows * ROW, rows, goods ? page.offers().size() : payments.size(),
                goods ? firstOffer : firstPayment);
    }

    private void scroll(boolean goods, int offset) {
        int target = Math.clamp(offset, 0, bar(goods).maximum());
        if (target == (goods ? firstOffer : firstPayment)) return;
        if (goods) firstOffer = target;
        else firstPayment = target;
        rebuildWidgets();
    }

    @Override public boolean mouseScrolled(double mx, double my, double dx, double dy) {
        int left = (int) (mx / scale) - x;
        if (!barter() || left < 0 || left >= w || dy == 0) return false;
        boolean goods = left < split;
        if (!bar(goods).contains(my / scale)) return false;
        scroll(goods, (goods ? firstOffer : firstPayment) - (int) Math.signum(dy));
        return true;
    }

    @Override public boolean keyPressed(int key, int scan, int modifiers) {
        if (UiNavigation.inventoryKey(minecraft, key, scan)) {
            onClose();
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override public void onClose() {
        if (rob && !waiting) {
            rob = false;
            rebuildWidgets();
        } else if (page.confirming() && !waiting) {
            send(Action.CANCEL);
        } else super.onClose();
    }

    @Override public boolean mouseClicked(double mx, double my, int button) {
        if (UiNavigation.inventoryMouse(minecraft, button)) { onClose(); return true; }
        int left = (int)(mx / scale) - x;
        int top = (int)(my / scale);
        if (button == 0 && barter()) {
            draggingGoods = left < split;
            int edge = draggingGoods ? split : w;
            var track = bar(draggingGoods);
            if (left >= edge - 7 && left < edge && track.contains(top)) {
                dragging = track;
                grab = top >= track.y() && top < track.y() + track.thumb() ? track.grab(top) : track.thumb() / 2;
                scroll(draggingGoods, track.drag(top, grab));
                return true;
            }
        }
        return super.mouseClicked(x + left, top, button);
    }

    @Override public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (button == 0 && dragging != null) {
            scroll(draggingGoods, dragging.drag(my / scale, grab));
            return true;
        }
        return super.mouseDragged(mx / scale, my / scale, button, dx / scale, dy / scale);
    }

    @Override public boolean mouseReleased(double mx, double my, int button) {
        dragging = null;
        return super.mouseReleased(mx / scale, my / scale, button);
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
        Component visitor = t("title", page.visitor());
        Component hint = t("hint");
        int hintWidth = Math.min(font.width(hint), w * 2 / 3);
        int titleWidth = w - hintWidth - 8;
        g.drawString(font, clipped(visitor, titleWidth), x, y + 2, THEME.title(), false);
        g.drawString(font, clipped(hint, hintWidth), x + w - hintWidth, y + 2, THEME.muted(), false);
        THEME.rule(g, x, y + 13, w);
        if (rob) {
            if (current() != null) lines(g, t("warning", product(current())), h / 2 - 42, THEME.negative(), mx, my);
            lines(g, t("penalty"), h / 2 - 16, THEME.ink(), mx, my);
            if (waiting) label(g, t("wait"), h / 2 + 36, w, THEME.muted());
            return;
        }
        if (barter()) drawBarter(g, mx, my);
        else drawServices(g, mx, my);
        if (my >= y && my < y + 14 && mx >= x && mx < x + w) {
            if (mx < x + titleWidth && font.width(visitor) > titleWidth) textTooltip(g, List.of(visitor), mx, my);
            if (mx >= x + w - hintWidth && font.width(hint) > hintWidth) textTooltip(g, List.of(hint), mx, my);
        }
    }

    private Component product(OfferView offer) {
        return t("barter.product", offer.goods().getHoverName(), offer.goods().getCount());
    }

    private Component category(OfferView offer) {
        return t(switch (offer.category()) {
            case 0 -> "barter.food";
            case 1 -> "barter.minerals";
            case 2 -> "barter.building";
            default -> "barter.items";
        });
    }

    private void drawChoice(GuiGraphics g, int index, int top, boolean hover) {
        OfferView offer = page.offers().get(index);
        boolean active = index == page.offer();
        boolean live = offer.remaining() > 0;
        LIST.row(g, x + 1, top, split - 9, ROW, live && hover, active);
        slot(g, x + 5, top + 1, offer.goods());
        g.drawString(font, clipped(product(offer), split - 36), x + 25, top + 1, live ? LIST.ink() : LIST.disabled(), false);
        var detail = live ? t("barter.batch", category(offer), offer.remaining()) : t("barter.sold");
        g.drawString(font, clipped(detail, split - 36), x + 25, top + 11, active ? LIST.accent() : LIST.muted(), false);
    }

    private void number(GuiGraphics g, int center, int top, String value, int color) {
        g.drawString(font, value, x + center - font.width(value) / 2, y + top, color, false);
    }

    private void drawBarter(GuiGraphics g, int mx, int my) {
        if (page.confirming() && current() != null)
            label(g, t("barter.receive", product(current())), 20, w, THEME.title());
        g.drawString(font, t("barter.manifest"), x + 2, y + 38, THEME.title(), false);
        var demand = current() == null ? t("barter.items") : t("barter.demand", category(current()));
        if (current() != null && font.width(demand) > w - split - 138) demand = category(current());
        g.drawString(font, clipped(demand, w - split - 138), x + split + 6, y + 38, THEME.title(), false);
        number(g, w - 118, 38, t("barter.pack").getString(), THEME.muted());
        number(g, w - 90, 38, t("barter.picked").getString(), THEME.muted());
        number(g, w - 62, 38, t("barter.pay").getString(), THEME.positive());
        if (page.confirming()) number(g, w - 27, 38, t("barter.keep").getString(), THEME.notice());
        int hoverRow = Math.floorDiv(my - y - 50, ROW);
        List<Component> tooltip = List.of();
        for (int i = 0; i < rows; i++) {
            int top = 50 + i * ROW;
            if (i + firstOffer < page.offers().size()) {
                OfferView offer = page.offers().get(i + firstOffer);
                if (page.confirming()) drawChoice(g, i + firstOffer, y + top, false);
                if (hoverRow == i && mx > x && mx < x + split - 8)
                    tooltip = List.of(product(offer), t("barter.demand", category(offer)), t("barter.left", offer.remaining()));
            }
            if (i + firstPayment >= payments.size()) continue;
            PaymentView p = payments.get(i + firstPayment);
            boolean hover = hoverRow == i && mx >= x + split + 5 && mx < x + w - 8;
            LIST.row(g, x + split + 5, y + top, w - split - 53, ROW, hover, p.selected() > 0);
            slot(g, x + split + 9, y + top + 1, p.item());
            if (p.available() <= 0) {
                g.pose().pushPose();
                g.pose().translate(0, 0, 210);
                g.fill(x + split + 10, y + top + 2, x + split + 26, y + top + 18, (LIST.surface() & 0xffffff) | 0x81000000);
                g.pose().popPose();
            }
            int room = w - split - 163;
            if (room >= 25)
                g.drawString(font, clipped(p.item().getHoverName(), room), x + split + 30, y + top + 6,
                        p.available() > 0 ? LIST.ink() : LIST.disabled(), false);
            number(g, w - 118, top + 6, String.valueOf(p.available()), p.available() > 0 ? LIST.ink() : LIST.disabled());
            number(g, w - 90, top + 6, String.valueOf(p.selected()), p.selected() > 0 ? LIST.accent() : LIST.disabled());
            number(g, w - 62, top + 6, String.valueOf(p.due()), p.due() > 0 ? LIST.positive() : LIST.disabled());
            if (page.confirming())
                number(g, w - 27, top + 6, String.valueOf(p.selected() - p.due()), LIST.notice());
            if (hover && mx < x + w - 47)
                tooltip = List.of(p.item().getHoverName(), t("barter.solo", p.solo()), t("barter.needed", p.needed()),
                        t("barter.split", p.selected(), p.due(), p.selected() - p.due()));
        }
        if (page.offers().isEmpty()) g.drawString(font, t("barter.sold"), x + 6, y + 55, LIST.muted(), false);
        if (payments.isEmpty()) g.drawString(font, t("barter.none"), x + split + 10, y + 55, LIST.muted(), false);
        LIST.scroll(g, x + split - 7, 6, bar(true));
        LIST.scroll(g, x + w - 7, 6, bar(false));

        if (page.confirming()) {
            lines(g, t("overflow"), h - 68, THEME.negative(), mx, my);
            if (waiting) label(g, t("wait"), h - 17, w, THEME.muted());
        } else {
            var progress = t("barter.progress", page.readiness());
            int length = w - 8 - font.width(progress);
            THEME.well(g, x, y + h - 65, length, 10);
            int filled = (length - 2) * page.readiness() / 100;
            g.fill(x + 1, y + h - 64, x + 1 + filled, y + h - 56,
                    page.overflow() ? THEME.negative() : THEME.positive());
            g.drawString(font, progress, x + length + 8, y + h - 64, THEME.ink(), false);
            boolean warn = page.overflow();
            Component note = waiting ? t("wait") : receipt != null ? receipt :
                    !available() ? t("gone") : warn ? t("barter.excess") : page.readiness() == 100 ? t("ready") : t("barter.hint");
            lines(g, note, h - 47, warn ? THEME.negative() : THEME.ink(), mx, my);
        }
        if (!tooltip.isEmpty()) textTooltip(g, tooltip, mx, my);
    }

    private void drawServices(GuiGraphics g, int mx, int my) {
        int offset = (h - 222) / 2;
        Component tooltip = null;
        if (page.stock() < 0) {
            label(g, t("visitor"), 62, w, THEME.ink());
            label(g, t(page.settle() ? "application" : "no_application"), 80, w, THEME.muted());
        } else {
            for (var offer : offers) drawOffer(g, offer, mx, my);
            THEME.rule(g, x, y + offset + 77, w);
            if (!has(CaravanTrade.PET)) {
                label(g, t("empty"), offset + 109, w, THEME.muted());
            } else {
                Component recipient = page.local() ? page.target().isBlank() ? t("unavailable") :
                        Component.literal(page.target()) : t("self");
                var recipientName = t("target", recipient);
                label(g, recipientName, offset + 85, w - 50, THEME.ink());
                if (font.width(recipientName) > w - 50 && mx >= x + 22 && mx < x + w - 22 && my >= y + offset + 80 && my < y + offset + 98) {
                    tooltip = recipientName;
                }
                // Never suppress the cost or the eligibility rule when the delivery button is disabled.
                boolean stale = page.denied().equals("caravan.bmfstown.left")
                        || page.denied().equals("caravan.bmfstown.away") || page.denied().equals("caravan.bmfstown.missing")
                        || page.denied().equals("caravan.bmfstown.occupied") || page.denied().equals("caravan.bmfstown.player_only");
                label(g, t(page.friend() ? "free" : !page.local() ? "leash" : stale ? "standard" : "price"), offset + 101, w, THEME.title());
                label(g, t(page.local() ? "resident_range" : "ranges"), offset + 112, w, THEME.muted());
                Component issue = page.denied().isEmpty() ? paymentIssue() : Component.translatable(page.denied());
                if (page.denied().equals("pet.bmfstown.full")) issue = t(page.likes() ? "full_liked" : "full_other");
                var note = issue != null ? issue : t(page.local() ? page.likes() ? "liked" : "neutral" : "take");
                label(g, note, offset + 124, w, issue == null ? 0xff27582b : 0xff892c1c);
                if (font.width(note) > w && my >= y + offset + 122 && my < y + offset + 136) tooltip = note;
            }
        }
        Component note = waiting ? t("wait") : receipt != null ? receipt : Component.empty();
        lines(g, note, h - 43, THEME.muted(), mx, my);
        if (tooltip != null) textTooltip(g, List.of(tooltip), mx, my);
    }

    /** Fixed 16px vanilla items and count decorations; unavailable rows show no stock. */
    private void drawOffer(GuiGraphics g, Offer offer, int mx, int my) {
        int top = y + offer.top();
        boolean live = has(offer.bit());
        boolean hover = my >= top && my < top + 18 && mx >= x && mx < x + w - ACTION_WIDTH;
        int room = w - ACTION_WIDTH - 65;
        THEME.row(g, x, top, w - ACTION_WIDTH - 3, 18, hover, false);
        if (!offer.price().isEmpty()) {
            slot(g, x, top, live ? offer.price() : ItemStack.EMPTY);
            int color = live ? THEME.muted() : 0xff5c5c5c;
            g.fill(x + 21, top + 8, x + 33, top + 10, color);
            for (int k = 0; k < 4; k++) g.fill(x + 29 + k, top + 5 + k, x + 30 + k, top + 13 - k, color);
        }
        slot(g, x + 36, top, live ? offer.product() : ItemStack.EMPTY);
        Component label = live ? offer.quote() : t("gone");
        // Long localized quotes wrap if possible. The native hover always exposes the full terms.
        var lines = font.split(label, room);
        int rowY = top + (lines.size() == 1 ? 5 : 0);
        for (int i = 0; i < Math.min(2, lines.size()); i++) {
            g.drawString(font, lines.get(i), x + 58, rowY + i * 9, live ? THEME.ink() : THEME.muted(), false);
        }
        if (hover && live) {
            if (mx < x + 18 && !offer.price().isEmpty()) g.renderTooltip(font, offer.price(), mx, my);
            else if (mx >= x + 36 && mx < x + 54 && !offer.product().isEmpty()) g.renderTooltip(font, offer.product(), mx, my);
            else if (shortOf(offer.price())) textTooltip(g, List.of(t("payment")), mx, my);
            else if (lines.size() > 1) textTooltip(g, List.of(label), mx, my);
        }
    }

    private boolean shortOf(ItemStack price) {
        if (price.isEmpty() || minecraft.player == null) return false;
        int needed = price.getCount();
        for (var stack : minecraft.player.getInventory().items) {
            if (ItemStack.isSameItemSameComponents(stack, price)) needed -= stack.getCount();
        }
        return needed > 0;
    }

    private void slot(GuiGraphics g, int left, int top, ItemStack stack) {
        THEME.well(g, left, top, 18, 18);
        if (stack.isEmpty()) return;
        g.renderItem(stack, left + 1, top + 1);
        g.renderItemDecorations(font, stack, left + 1, top + 1);
    }

    /** Informational only. The server still checks the session, goods, exact recipient and payment on click. */
    private Component paymentIssue() {
        if (page.friend() || minecraft.player == null) return null;
        int carrots = 0, leads = 0;
        var carrot = Items.CARROT.getDefaultInstance();
        var lead = Items.LEAD.getDefaultInstance();
        for (ItemStack stack : minecraft.player.getInventory().items) {
            if (ItemStack.isSameItemSameComponents(stack, carrot)) carrots += stack.getCount();
            if (ItemStack.isSameItemSameComponents(stack, lead)) leads += stack.getCount();
        }
        if (carrots < 4) return t("carrots", 4 - carrots);
        if (!page.local() && leads < 1) return t("lead");
        return null;
    }

    @Override public boolean isPauseScreen() { return false; }
}
