package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.Art08;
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
public final class CaravanScreen extends Screen implements UiNavigation.LocalCloseControl {
    private static final UiTheme THEME = UiTheme.PAPER;
    private static final UiTheme LIST = UiTheme.PAPER;
    private static final int ROW = 21;
    private Page page;
    private boolean waiting, rob, services;
    private Component receipt;
    private int x, y, w, h, rows, payRows, split, capCut, rowTop, serviceTop;
    private int firstOffer, firstPayment;
    // Selection is frozen during confirmation, so only the preview (not request indices) can be filtered.
    private List<PaymentView> payments = List.of();
    private UiScroll dragging;
    private boolean draggingGoods;
    private int grab;
    private List<Offer> offers = List.of();
    private record Offer(int top, int bit, ItemStack price, ItemStack product, Component quote, String action, Action request) {}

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
        var button = Button.builder(caption, b -> action.run()).bounds(x + left, y + top, size, 18).build(com.bmf.bmfstown.client.ui.JournalArt.painter("plain"));
        if (font.width(caption) > size - 4) button.setTooltip(Tooltip.create(caption));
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
        int canvas = Math.min(444, width);
        h = Math.min(292, height);
        w = canvas - 44;
        x = (width - canvas) / 2 + 22;
        y = (height - h) / 2;
        // Fold unused paper, rather than shrinking text or rescaling the brass hardware.
        capCut = Math.clamp(240 - h, 0, 54);
        rowTop = 127 - capCut;
        split = 166 - (444 - canvas) * 2 / 5;
        rows = Math.max(1, (h - 54 - rowTop) / ROW);
        payRows = Math.max(1, (h - 77 - rowTop) / ROW);
        serviceTop = Math.min(111 - capCut, h - 152);
        int half = (w - 4) / 2;
        if (rob) {
            button(0, h - 50, half, t("cancel"), true, this::onClose);
            button(half + 4, h - 50, half, t("confirm"), robberyIssue() == null, () -> send(Action.ROB));
            return;
        }
        if (page.confirming() && barter()) {
            barterButtons();
            return;
        }
        int navW = Math.min(58, (w - 10) / 4);
        button(0, h - 50, navW, t("leave"), true, this::onClose);
        button(navW + 3, h - 50, navW, t("refresh"), true, () -> send(Action.REFRESH));
        if (page.stock() >= 0) {
            int switchW = Math.min(138, w / 2);
            button(w - switchW, h - 50, switchW, t(services ? "barter.title" : "barter.services"), true, () -> {
                services = !services;
                receipt = null;
                rebuildWidgets();
            });
        }
        if (barter()) barterButtons(); else serviceButtons();
    }

    private void barterButtons() {
        payments = page.confirming() ? page.payments().stream().filter(p -> p.selected() > 0).toList() : page.payments();
        firstOffer = Math.clamp(firstOffer, 0, Math.max(0, page.offers().size() - rows));
        firstPayment = Math.clamp(firstPayment, 0, Math.max(0, payments.size() - payRows));
        if (page.confirming()) {
            // Neither confirmation button overlaps the original exchange button; a double click cannot accept.
            int half = (w - 4) / 2;
            button(0, h - 50, half, t("cancel"), true, () -> send(Action.CANCEL));
            button(half + 4, h - 50, half, t("barter.accept"), available(), () -> send(Action.CONFIRM));
            return;
        }
        for (int i = firstOffer; i < Math.min(firstOffer + rows, page.offers().size()); i++) {
            int index = i;
            OfferView offer = page.offers().get(i);
            var choice = Button.builder(product(offer), b -> send(Action.CHOOSE, index, 0))
                    .bounds(x + 1, y + rowTop + (i - firstOffer) * ROW, split - 9, ROW)
                    .build(builder -> new Button(builder) {
                        @Override protected void renderWidget(GuiGraphics g, int mx, int my, float partial) {
                            drawChoice(g, index, getY(), isHoveredOrFocused());
                        }
                    });
            choice.active = !waiting && i != page.offer() && offer.remaining() > 0;
            addRenderableWidget(choice);
        }
        for (int i = firstPayment; i < Math.min(firstPayment + payRows, payments.size()); i++) {
            int index = i, row = rowTop + 1 + (i - firstPayment) * ROW;
            var p = payments.get(i);
            button(w - 46, row, 18, Component.literal("-"), p.selected() > 0,
                    () -> send(Action.REMOVE, index, hasShiftDown() ? 0 : 1));
            button(w - 27, row, 18, Component.literal("+"),
                    available() && page.readiness() < 100 && p.selected() < p.available(),
                    () -> send(Action.ADD, index, hasShiftDown() ? 0 : 1));
        }
        int q = Math.min(67, (w - split - 12) / 2);
        Component issue = robberyIssue();
        var seize = button(w - 2 * q - 5, h - 77, q, t("rob"), issue == null, () -> { rob = true; rebuildWidgets(); });
        seize.setTooltip(Tooltip.create(issue == null ? t("penalty") : issue.copy().append("\n").append(t("recheck"))));
        var swap = button(w - q - 2, h - 77, q, t("swap_button"),
                available() && page.readiness() == 100, () -> send(Action.EXCHANGE));
        swap.setTooltip(Tooltip.create(t(!available() ? "gone" : page.overflow() ? "barter.excess" : swap.active ? "ready" : "barter.hint")));
    }

    private void serviceButtons() {
        int leftW = (w - 6) / 2, right = leftW + 6;
        int top = serviceTop;
        offers = page.stock() < 0 ? List.of() : List.of(
                new Offer(top, CaravanTrade.REQUEST, new ItemStack(Items.BREAD, 3),
                        new ItemStack(Items.HONEYCOMB, 2), t("help"), "help_button", Action.HELP),
                new Offer(top + 25, CaravanTrade.GIFT, ItemStack.EMPTY,
                        new ItemStack(Items.FEATHER, 2), t("present"), "gift_button", Action.PRESENT));
        for (Offer offer : offers) {
            boolean live = has(offer.bit());
            button(50, offer.top() + 2, leftW - 55, live ? t(offer.action()) : t("claimed"), live, () -> send(offer.request()))
                    .setTooltip(Tooltip.create(live ? offer.quote() : t("gone")));
        }
        int settleW = page.settle() ? (leftW - 4) / 2 : leftW - 2;
        button(1, top + 61, settleW, t("settle"), page.settle(), () -> send(Action.SETTLE))
                .setTooltip(Tooltip.create(t(page.settle() ? "application" : "no_application")));
        if (page.settle()) button(3 + settleW, top + 61, leftW - settleW - 4,
                t("decline_settlement"), true, () -> send(Action.DECLINE_SETTLEMENT));
        if (has(CaravanTrade.PET)) {
            button(right, top, 18, Component.literal("<"), true, () -> send(Action.BEFORE));
            button(w - 19, top, 18, Component.literal(">"), true, () -> send(Action.NEXT));
            button(right, top + 61, w - right - 1, t(page.friend() ? "friend" : page.local() ? "assign" : "buy",
                    page.animal().getString().isBlank() ? t("animal") : page.animal()),
                    page.denied().isEmpty(), () -> send(Action.ANIMAL));
        }
    }

    @Override public void renderBackground(GuiGraphics g, int mx, int my, float partial) {
        super.renderBackground(g, mx, my, partial);
        String plate = "plates/caravan";
        int fullW = w + 44, left = x - 22;
        if (fullW == 444 && h == 292) Art08.draw(g, plate, left, y, 444, 292);
        else {
            // Keep both name cards intact on the lid; below the hinge shorten only the blank
            // register columns. Remove blank vertical paper, never scale corners or fasteners.
            int drop = 444 - fullW, dl = drop * 2 / 5;
            int crop = 292 - h - capCut;
            int[] yy = {0, 36, 36 + capCut, 100, 100, 146, 146 + crop, 292};
            int destY = y;
            for (int i = 0; i < yy.length; i += 2) {
                boolean lid = i < 4;
                int l = lid ? drop / 2 : dl;
                int r = drop - l;
                int a = lid ? 145 : 45, b = lid ? 298 - r : 390 - r;
                int[] xx = {0, a, a + l, b, b + r, 444};
                int dx = left;
                for (int j = 0; j < xx.length; j += 2) {
                    int sw = xx[j + 1] - xx[j], sh = yy[i + 1] - yy[i];
                    if (sw > 0 && sh > 0) Art08.slice(g, plate, dx, destY, xx[j], yy[i], sw, sh, 444, 292);
                    dx += sw;
                }
                destY += yy[i + 1] - yy[i];
            }
        }
        if (!barter()) {
            // Continuous sheet for service offers and notices; no painted-over decorative widgets.
            int top = rob ? Math.max(49, rowTop - 17) : serviceTop - 3;
            g.fill(x, y + top, x + w, y + h - 55, 0xfff7efdf);
        }
    }

    private void label(GuiGraphics g, Component text, int row, int max, int color) {
        String caption = clipped(text, max);
        g.drawString(font, caption, x + (w - font.width(caption)) / 2, y + row, color, false);
    }

    private String clipped(Component text, int max) {
        String caption = text.getString();
        if (max <= font.width("…")) return "";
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
        return UiScroll.of(y + rowTop, (goods ? rows : payRows) * ROW, goods ? rows : payRows, goods ? page.offers().size() : payments.size(),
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
        int left = (int) mx - x;
        if (!barter() || left < 0 || left >= w || dy == 0) return false;
        boolean goods = left < split;
        if (!bar(goods).contains(my)) return false;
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
        int left = (int) mx - x;
        int top = (int) my;
        if (button == 0 && barter()) {
            draggingGoods = left < split;
            int edge = draggingGoods ? split : w;
            var track = bar(draggingGoods);
            if (track.maximum() > 0 && left >= edge - 7 && left < edge && track.contains(top)) {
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
            scroll(draggingGoods, dragging.drag(my, grab));
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override public boolean mouseReleased(double mx, double my, int button) {
        dragging = null;
        return super.mouseReleased(mx, my, button);
    }

    @Override public void render(GuiGraphics g, int mx, int my, float partial) {
        super.render(g, mx, my, partial);
        Component title = t("title", page.visitor());
        Component demand = current() == null ? t("barter.items") : t("barter.demand", category(current()));
        Component state = barter() ? t("barter.progress", page.readiness()) : t("hint");
        boolean shortLid = capCut > 14;
        int cardY = shortLid ? 95 - capCut - 20 : 53 - capCut;
        if (!barter() && serviceTop < cardY + 19) cardY = serviceTop - 15;
        if (shortLid) {
            // Once the lid folds past the original cards, keep two legible paper slips.
            for (int side = 0; side < 2; side++) {
                int left = side == 0 ? 31 : w - 119;
                g.fill(x + left - 1, y + cardY - 2, x + left + 90, y + cardY + 11, 0xff988263);
                g.fill(x + left, y + cardY - 2, x + left + 89, y + cardY + 10, 0xfff5ecd7);
            }
        }
        // In the compact lid the pans overhang the inner blank ends of the paper.
        // Keep the small captions outside the beam and the name and percentage below it.
        boolean closePans = barter() && h >= 240 && w >= 306 && w < 387;
        int beamLeft = (w - 144) / 2;
        if (barter() && !shortLid && (closePans || w >= 387)) {
            int balance = page.overflow() ? 2 : page.readiness() >= 100 ? 1 : 0;
            int bx = x + beamLeft, by = y + (closePans ? 4 : 23) - capCut;
            Art08.draw(g, "sprites/balance-" + balance, bx, by, 144, 78);
            if (current() != null) g.renderItem(current().goods(), bx + 15, by + (balance == 0 ? 44 : balance == 1 ? 37 : 29));
            var first = page.payments().stream().filter(v -> v.selected() > 0).findFirst();
            if (first.isPresent()) g.renderItem(first.get().item(), bx + 111, by + (balance == 0 ? 29 : balance == 1 ? 37 : 44));
        }
        Component section = t(barter() ? "barter.title" : "barter.services");
        Component rawName = Component.literal(page.visitor());
        Component briefDemand = current() == null ? demand : category(current());
        int lx = shortLid ? 32 : 43, rx = shortLid ? w - 118 : w - 107;
        int leftCap = (closePans ? beamLeft - 2 : 118) - lx;
        if (closePans) rx = Math.max(rx, beamLeft + 144 + 2);
        int rightCap = w - 31 - rx;
        if (closePans) {
            card(g, section, lx, cardY, leftCap, mx, my);
            paper(g, title, rawName, 32, 74 - capCut, 86, mx, my);
        } else {
            paper(g, title, rawName, lx, cardY, leftCap, mx, my);
            if (!shortLid) card(g, section, 32, 74 - capCut, 86, mx, my);
        }
        if (barter()) paper(g, demand, briefDemand, rx, cardY, rightCap, mx, my);
        else card(g, section, rx, cardY, rightCap, mx, my);
        if (!shortLid) {
            if (barter()) paper(g, state, t("barter.ready_short", page.readiness()), w - 118, 74 - capCut, 87, mx, my);
            else card(g, state, w - 118, 74 - capCut, 87, mx, my);
        }
        if (rob) {
            if (current() != null) lines(g, t("warning", product(current())), h - 124, THEME.negative(), mx, my);
            lines(g, t("penalty"), h - 101, THEME.ink(), mx, my);
            if (waiting) label(g, t("wait"), h - 70, w, THEME.muted());
        } else if (barter()) drawBarter(g, mx, my);
        else drawServices(g, mx, my);
    }

    private void paper(GuiGraphics g, Component full, Component brief, int left, int top, int max, int mx, int my) {
        Component visible = font.width(full) <= max ? full : brief;
        card(g, visible, left, top, max, mx, my);
        if (!visible.equals(full) && mx >= x + left && mx < x + left + max && my >= y + top && my < y + top + 11)
            textTooltip(g, List.of(full), mx, my);
    }

    private void card(GuiGraphics g, Component text, int left, int top, int max, int mx, int my) {
        String value = clipped(text, max);
        g.drawString(font, value, x + left + (max - font.width(value)) / 2, y + top, THEME.title(), false);
        if (font.width(text) > max && mx >= x + left && mx < x + left + max && my >= y + top && my < y + top + 11)
            textTooltip(g, List.of(text), mx, my);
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
        int right = x + split - 10;
        if (active || hover) LIST.row(g, x + 1, top, split - 9, ROW, live && hover, active);
        else g.fill(x + 2, top + ROW - 1, right, top + ROW, 0xffe6dcc4);
        slot(g, x + 4, top + 1, offer.goods());
        String count = live ? Integer.toString(offer.remaining()) : t("barter.sold").getString();
        int nameRoom = split - 38 - font.width(count);
        g.drawString(font, clipped(product(offer), nameRoom), x + 25, top + 7, live ? LIST.ink() : LIST.disabled(), false);
        g.drawString(font, count, right - font.width(count) - 2, top + 7, live ? LIST.muted() : LIST.negative(), false);
    }

    private void number(GuiGraphics g, int center, int top, String value, int color) {
        g.drawString(font, value, x + center - font.width(value) / 2, y + top, color, false);
    }

    private void drawBarter(GuiGraphics g, int mx, int my) {
        int legend = rowTop - 13;
        g.drawString(font, clipped(t("barter.manifest"), split - 4), x + 3, y + legend, THEME.title(), false);
        number(g, w - 118, legend, t("barter.pack").getString(), THEME.muted());
        number(g, w - 90, legend, t("barter.picked").getString(), THEME.muted());
        number(g, w - 62, legend, t("barter.pay").getString(), THEME.positive());
        if (page.confirming()) number(g, w - 27, legend, t("barter.keep").getString(), THEME.notice());
        int hoverRow = Math.floorDiv(my - y - rowTop, ROW);
        List<Component> tooltip = List.of();
        for (int i = 0; i < rows; i++) {
            int top = rowTop + i * ROW;
            if (i + firstOffer < page.offers().size()) {
                OfferView offer = page.offers().get(i + firstOffer);
                if (page.confirming()) drawChoice(g, i + firstOffer, y + top, false);
                if (hoverRow == i && mx > x && mx < x + split - 8)
                    tooltip = List.of(product(offer), t("barter.demand", category(offer)), t("barter.left", offer.remaining()));
            }
            if (i >= payRows || i + firstPayment >= payments.size()) continue;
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
            boolean stacked = room < 25;
            int digits = top + (stacked ? 11 : 6);
            g.drawString(font, clipped(p.item().getHoverName(), stacked ? w - split - 78 : room),
                        x + split + 30, y + top + (stacked ? 1 : 6),
                        p.available() > 0 ? LIST.ink() : LIST.disabled(), false);
            number(g, w - 118, digits, String.valueOf(p.available()), p.available() > 0 ? LIST.ink() : LIST.disabled());
            number(g, w - 90, digits, String.valueOf(p.selected()), p.selected() > 0 ? LIST.accent() : LIST.disabled());
            number(g, w - 62, digits, String.valueOf(p.due()), p.due() > 0 ? LIST.positive() : LIST.disabled());
            if (page.confirming())
                number(g, w - 27, digits, String.valueOf(p.selected() - p.due()), LIST.notice());
            if (hover && mx < x + w - 47)
                tooltip = List.of(p.item().getHoverName(), t("barter.solo", p.solo()), t("barter.needed", p.needed()),
                        t("barter.split", p.selected(), p.due(), p.selected() - p.due()));
        }
        if (page.offers().isEmpty()) g.drawString(font, t("barter.sold"), x + 6, y + rowTop + 5, LIST.muted(), false);
        if (payments.isEmpty()) g.drawString(font, t("barter.none"), x + split + 10, y + rowTop + 5, LIST.muted(), false);
        if (bar(true).maximum() > 0) LIST.scroll(g, x + split - 7, 6, bar(true));
        if (bar(false).maximum() > 0) LIST.scroll(g, x + w - 7, 6, bar(false));

        if (page.confirming()) {
            // Confirmation occupies a different band from the exchange and robbery actions.
            Component warning = t("overflow");
            int panelWidth = w - split - 16;
            var warningLines = font.split(warning, panelWidth);
            int count = Math.min(3, warningLines.size());
            int top = y + h - 66 - count * font.lineHeight / 2;
            for (int i = 0; i < count; i++)
                g.drawString(font, warningLines.get(i), x + split + 10,
                        top + i * font.lineHeight, THEME.negative(), false);
            if (mx >= x + split + 5 && mx < x + w && my >= y + h - 80 && my < y + h - 52)
                tooltip = List.of(warning, current() == null ? t("gone") : t("barter.receive", product(current())));
        } else {
            Component note = waiting ? t("wait") : receipt != null ? receipt :
                    !available() ? t("gone") : page.overflow() ? t("barter.excess")
                    : page.readiness() == 100 ? t("ready") : t("barter.hint");
            int buttonsW = 2 * Math.min(67, (w - split - 12) / 2) + 7;
            int room = Math.max(0, w - split - buttonsW - 16);
            if (room > 14) {
                String pct = page.readiness() + "%";
                if (font.width(pct) <= room) g.drawString(font, pct, x + split + 12, y + h - 75, THEME.ink(), false);
                g.fill(x + split + 12, y + h - 63, x + split + 12 + room, y + h - 59, 0xffd9caa9);
                g.fill(x + split + 12, y + h - 63, x + split + 12 + room * page.readiness() / 100, y + h - 59,
                        page.overflow() ? THEME.negative() : THEME.positive());
            }
            // Important outcomes remain readable even when the compact lid has no second line.
            if (waiting || receipt != null || capCut > 14) {
                int tx = x + 5, ty = y + h - 29;
                int length = Math.min(w - 10, font.width(note) + 8);
                g.fill(tx - 1, ty - 1, tx + length, ty + 10, 0xfff2e4c9);
                g.drawString(font, clipped(note, length - 3), tx + 2, ty, THEME.ink(), false);
                if (mx >= tx && mx < tx + length && my >= ty - 1 && my < ty + 10) tooltip = List.of(note, t("barter.progress", page.readiness()));
            }
            if (mx > x + split && mx < x + w - buttonsW && my >= y + h - 77 && my < y + h - 56)
                tooltip = List.of(t("barter.progress", page.readiness()), note, t("hint"));
        }
        if (!tooltip.isEmpty()) textTooltip(g, tooltip, mx, my);
    }

    private void drawServices(GuiGraphics g, int mx, int my) {
        int leftW = (w - 6) / 2, right = leftW + 6, top = serviceTop;
        if (page.stock() < 0) {
            card(g, t("visitor"), 1, top + 8, w - 2, mx, my);
            card(g, t(page.settle() ? "application" : "no_application"), 1, top + 24, w - 2, mx, my);
        } else {
            for (Offer offer : offers) {
                boolean live = has(offer.bit());
                if (!offer.price().isEmpty()) slot(g, x + 1, y + offer.top() + 1, live ? offer.price() : ItemStack.EMPTY);
                slot(g, x + 25, y + offer.top() + 1, live ? offer.product() : ItemStack.EMPTY);
                if (mx > x && mx < x + 47 && my >= y + offer.top() && my < y + offer.top() + 20)
                    textTooltip(g, !live ? List.of(t("gone")) : shortOf(offer.price()) ? List.of(offer.quote(), t("payment")) : List.of(offer.quote()), mx, my);
            }
            card(g, t(page.settle() ? "application" : "no_application"), 2, top + 49, leftW - 5, mx, my);
            if (!has(CaravanTrade.PET)) {
                card(g, t("empty"), right, top + 18, w - right - 2, mx, my);
            } else {
                Component recipient = page.local() ? page.target().isBlank() ? t("unavailable") :
                        Component.literal(page.target()) : t("self");
                card(g, t("target", recipient), right + 20, top + 5, w - right - 41, mx, my);
                boolean stale = page.denied().equals("caravan.bmfstown.left")
                        || page.denied().equals("caravan.bmfstown.away") || page.denied().equals("caravan.bmfstown.missing")
                        || page.denied().equals("caravan.bmfstown.occupied") || page.denied().equals("caravan.bmfstown.player_only");
                card(g, t(page.friend() ? "free" : !page.local() ? "leash" : stale ? "standard" : "price"),
                        right, top + 22, w - right - 1, mx, my);
                card(g, t(page.local() ? "resident_range" : "ranges"), right, top + 35, w - right - 1, mx, my);
                Component issue = page.denied().isEmpty() ? paymentIssue() : Component.translatable(page.denied());
                if (page.denied().equals("pet.bmfstown.full")) issue = t(page.likes() ? "full_liked" : "full_other");
                card(g, issue != null ? issue : t(page.local() ? page.likes() ? "liked" : "neutral" : "take"),
                        right, top + 49, w - right - 1, mx, my);
            }
        }
        Component note = waiting ? t("wait") : receipt != null ? receipt : Component.empty();
        card(g, note, 1, h - 65, w - 2, mx, my);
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
