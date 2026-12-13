package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.client.ui.UiTheme;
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
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.client.gui.components.Tooltip;
import java.util.List;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** 不打开来客的容器。报价、对象、关系与申请状态完全来自服务端。 */
public final class CaravanScreen extends Screen {
    private static final UiTheme THEME = UiTheme.INVENTORY;
    private Page page;
    private boolean waiting, confirm;
    private int x, y, w;
    private List<Offer> offers = List.of();
    private static final int ACTION_WIDTH = 70;
    private record Offer(int top, int bit, ItemStack price, ItemStack product, Component quote, String action, Action request) {}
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
            if (mc.screen == null) mc.setScreen(new CaravanScreen(response));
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
        rebuildWidgets();
        ModNetworking.sendToServer(new CaravanPackets.Request(page.ticket(), action.ordinal()));
    }

    private void button(int left, int top, int size, Component caption, boolean enabled, Runnable action) {
        var button = Button.builder(caption, b -> action.run()).bounds(x + left, y + top, size, 18).build();
        button.active = enabled && (!waiting || caption.equals(t("leave")));
        addRenderableWidget(button);
    }

    // Reconstruct only an exact vanilla log whose registered description matches the quote.
    // Other issuers and missing translations retain their real quoted text, never a sample item.
    private ItemStack logStack() {
        if (page.goods().getContents() instanceof TranslatableContents text) {
            String key = text.getKey();
            if (key.startsWith("block.minecraft.") && key.endsWith("_log")) {
                var id = ResourceLocation.tryBuild("minecraft", key.substring("block.minecraft.".length()));
                if (id != null && BuiltInRegistries.ITEM.containsKey(id)) {
                    var item = BuiltInRegistries.ITEM.get(id);
                    if (item.getDescriptionId().equals(key)) return new ItemStack(item, 4);
                }
            }
        }
        return ItemStack.EMPTY;
    }

    private void offers() {
        offers = List.of(
                new Offer(17, CaravanTrade.SWAP, new ItemStack(Items.COPPER_INGOT, 2),
                        logStack(), t("exchange", page.goods()), "swap_button", Action.EXCHANGE),
                new Offer(37, CaravanTrade.REQUEST, new ItemStack(Items.BREAD, 3),
                        new ItemStack(Items.HONEYCOMB, 2), t("help"), "help_button", Action.HELP),
                new Offer(57, CaravanTrade.GIFT, ItemStack.EMPTY,
                        new ItemStack(Items.FEATHER, 2), t("present"), "gift_button", Action.PRESENT));
        for (Offer offer : offers) {
            boolean live = has(offer.bit());
            var button = Button.builder(live ? t(offer.action()) : t("claimed"), b -> send(offer.request()))
                    .bounds(x + w - ACTION_WIDTH, y + offer.top(), ACTION_WIDTH, 18)
                    .tooltip(Tooltip.create(live ? offer.quote() : t("gone"))).build();
            button.active = live && !waiting;
            addRenderableWidget(button);
        }
    }

    private boolean has(int bit) { return page.stock() >= 0 && (page.stock() & bit) != 0; }

    @Override protected void init() {
        // 原版最小逻辑视图为 320×240；若外部窗口进一步缩小，控件与命中一同缩放。
        scale = Math.min(1.0F, Math.min(Math.max(1, width) / 320.0F, Math.max(1, height) / 240.0F));
        int viewWidth = Math.round(width / scale);
        w = Math.min(348, viewWidth - 28);
        x = (viewWidth - w) / 2;
        y = (Math.round(height / scale) - 222) / 2;
        int half = (w - 4) / 2;
        if (confirm) {
            button(0, 120, half, t("cancel"), true, () -> { confirm = false; rebuildWidgets(); });
            button(half + 4, 120, half, t("confirm"), true, () -> send(Action.ROB));
            return;
        }
        if (page.stock() >= 0) {
            offers();
            if (has(CaravanTrade.PET)) {
                button(0, 80, 22, Component.literal("<"), true, () -> send(Action.BEFORE));
                button(w - 22, 80, 22, Component.literal(">"), true, () -> send(Action.NEXT));
                button(0, 136, w, t(page.friend() ? "friend" : page.local() ? "assign" : "buy",
                        page.animal().getString().isBlank() ? t("animal") : page.animal()),
                        page.denied().isEmpty(), () -> send(Action.ANIMAL));
            }
            button(0, 158, half, t("rob"), has(CaravanTrade.SWAP), () -> { confirm = true; rebuildWidgets(); });
        }
        button(half + 4, 158, half, t("settle"), page.settle(), () -> send(Action.SETTLE));
        button(0, 202, half, t("leave"), true, this::onClose);
        button(half + 4, 202, half, t("refresh"), true, () -> send(Action.REFRESH));
    }

    @Override public void renderBackground(GuiGraphics g, int mx, int my, float partial) {
        THEME.frame(g, x - 8, y - 7, w + 16, 236);
    }

    private void label(GuiGraphics g, Component text, int row, int max, int color) {
        String caption = text.getString();
        if (font.width(caption) > max) caption = font.plainSubstrByWidth(caption, max - font.width("…")) + "…";
        g.drawString(font, caption, x + (w - font.width(caption)) / 2, y + row, color, false);
    }

    @Override public boolean keyPressed(int key, int scan, int modifiers) {
        if (UiNavigation.inventoryKey(minecraft, key, scan)) {
            UiNavigation.back(minecraft, null);
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override public void onClose() {
        if (confirm && !waiting) {
            confirm = false;
            rebuildWidgets();
        } else super.onClose();
    }

    @Override public boolean mouseClicked(double mx, double my, int button) {
        if (UiNavigation.inventoryMouse(minecraft, button)) { UiNavigation.back(minecraft, null); return true; }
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
        label(g, t("title", page.visitor()), 2, w, THEME.title());
        THEME.rule(g, x, y + 13, w);
        if (confirm) {
            label(g, t("warning", page.goods()), 75, w, 0xff8c2e1a);
            label(g, t("penalty"), 91, w, THEME.ink());
            return;
        }
        Component tooltip = null;
        if (page.stock() < 0) {
            label(g, t("visitor"), 62, w, THEME.ink());
            label(g, t(page.settle() ? "application" : "no_application"), 80, w, THEME.muted());
        } else {
            for (var offer : offers) drawOffer(g, offer, mx, my);
            THEME.rule(g, x, y + 77, w);
            if (!has(CaravanTrade.PET)) {
                label(g, t("empty"), 109, w, THEME.muted());
            } else {
                Component recipient = page.local() ? page.target().isBlank() ? t("unavailable") :
                        Component.literal(page.target()) : t("self");
                var recipientName = t("target", recipient);
                label(g, recipientName, 85, w - 50, THEME.ink());
                if (font.width(recipientName) > w - 50 && mx >= x + 22 && mx < x + w - 22 && my >= y + 80 && my < y + 98) {
                    tooltip = recipientName;
                }
                // Never suppress the cost or the eligibility rule when the delivery button is disabled.
                boolean stale = page.denied().equals("caravan.bmfstown.left")
                        || page.denied().equals("caravan.bmfstown.away") || page.denied().equals("caravan.bmfstown.missing")
                        || page.denied().equals("caravan.bmfstown.occupied") || page.denied().equals("caravan.bmfstown.player_only");
                label(g, t(page.friend() ? "free" : !page.local() ? "leash" : stale ? "standard" : "price"), 101, w, THEME.title());
                label(g, t(page.local() ? "resident_range" : "ranges"), 112, w, THEME.muted());
                Component issue = page.denied().isEmpty() ? paymentIssue() : Component.translatable(page.denied());
                if (page.denied().equals("pet.bmfstown.full")) issue = t(page.likes() ? "full_liked" : "full_other");
                var note = issue != null ? issue : t(page.local() ? page.likes() ? "liked" : "neutral" : "take");
                label(g, note, 124, w, issue == null ? 0xff27582b : 0xff892c1c);
                if (font.width(note) > w && my >= y + 122 && my < y + 136) tooltip = note;
            }
        }
        Component note = waiting ? t("wait") : page.message().isBlank() ? t("hint")
                : Component.translatable(page.message());
        int line = 179;
        for (var part : font.split(note, w)) {
            g.drawString(font, part, x + (w - font.width(part)) / 2, y + line, THEME.muted(), false);
            if ((line += 11) > 190) break;
        }
        if (my >= y && my < y + 14 && font.width(t("title", page.visitor())) > w) tooltip = t("title", page.visitor());
        if (tooltip != null) g.renderTooltip(font, tooltip, mx, my);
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
            else if (shortOf(offer.price())) g.renderTooltip(font, t("payment"), mx, my);
            else if (lines.size() > 1) g.renderTooltip(font, label, mx, my);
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
