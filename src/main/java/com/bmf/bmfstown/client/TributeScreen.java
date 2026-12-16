package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiScroll;
import com.bmf.bmfstown.client.ui.UiTheme;
import com.bmf.bmfstown.network.ModNetworking;
import com.bmf.bmfstown.network.TributePackets;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** 平视原版容器风格。截止计时只作提示，付款、拒绝及回执永远由服务端裁定。 */
public final class TributeScreen extends Screen {
    private static final UiTheme FRAME = UiTheme.INVENTORY;
    private static final UiTheme LIST = UiTheme.CHARCOAL;
    private static final int MIN_WIDTH = 300, MIN_HEIGHT = 195;
    private static final long TICKS_PER_DAY = 24_000;
    private record Row(TributePackets.Line line, List<FormattedCharSequence> name, int height) {}
    private TributePackets.Page page;
    private List<Row> rows = List.of();
    private long clientDeadline;
    private int panelX, panelY, panelWidth, panelHeight;
    private int listTop, listHeight, totalHeight, scroll, thumbGrab;
    private float scale = 1;
    private boolean confirming, pending, dragging;
    private boolean lastExpired;
    private Component response;

    private TributeScreen(TributePackets.Page page, long now) {
        super(t("title"));
        this.page = page;
        clientDeadline = now + page.remainingTicks();
    }

    private static Component t(String key, Object... args) {
        return Component.translatable("gui.bmfstown.tribute." + key, args);
    }

    public static void show(TributePackets.Page page) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        if (mc.screen instanceof TributeScreen screen && screen.matches(page.ticket())) {
            if (!screen.pending) {
                screen.page = page;
                screen.clientDeadline = mc.level.getDayTime() + page.remainingTicks();
                screen.response = null;
                screen.rebuildWidgets();
            }
        } else if (mc.screen == null) {
            mc.setScreen(new TributeScreen(page, mc.level.getDayTime()));
        }
    }

    private boolean matches(UUID ticket) { return page.ticket().equals(ticket); }

    public static void result(TributePackets.Result result) {
        var mc = Minecraft.getInstance();
        if (!(mc.screen instanceof TributeScreen screen) || !screen.matches(result.ticket()) || !screen.pending) return;
        screen.pending = false;
        if (result.status() == 0 || result.status() == 1) {
            if (mc.player != null) mc.player.displayClientMessage(t(result.status() == 1 ? "invalid"
                    : result.refused() ? "refused" : "paid"), true);
            mc.setScreen(null);
        } else {
            screen.confirming = false;
            screen.response = t(result.status() == 2 ? "unloaded" : "insufficient");
            screen.rebuildWidgets();
        }
    }

    private long remaining() {
        return minecraft == null || minecraft.level == null ? 0
                : Math.max(0, clientDeadline - minecraft.level.getDayTime());
    }

    private void send(boolean refuse) {
        if (pending || remaining() <= 0) return;
        pending = true;
        response = null;
        rebuildWidgets();
        ModNetworking.sendToServer(new TributePackets.Action(page.ticket(), refuse));
    }

    @Override protected void init() {
        scale = Math.min(1F, Math.min(Math.max(1, width) / (float) MIN_WIDTH, Math.max(1, height) / (float) MIN_HEIGHT));
        int viewWidth = Math.round(width / scale), viewHeight = Math.round(height / scale);
        panelWidth = Math.min(370, viewWidth - 22);
        panelHeight = Math.min(302, viewHeight - 14);
        panelX = (viewWidth - panelWidth) / 2;
        panelY = (viewHeight - panelHeight) / 2;
        listTop = panelY + 56;
        listHeight = panelHeight - 110;
        int names = panelWidth - 132;
        var rs = new ArrayList<Row>(page.lines().size());
        totalHeight = 0;
        for (var line : page.lines()) {
            var name = font.split(line.type().getHoverName(), names);
            int pixels = Math.max(23, name.size() * font.lineHeight + 9);
            totalHeight += pixels;
            rs.add(new Row(line, name, pixels));
        }
        rows = List.copyOf(rs);
        scroll = Math.clamp(scroll, 0, scrollBar().maximum());
        lastExpired = remaining() <= 0;

        int actionsY = panelY + panelHeight - 25;
        int buttonWidth = (panelWidth - 27) / 3;
        int left = panelX + 9, middle = left + buttonWidth + 4;
        int right = panelX + panelWidth - 9 - buttonWidth;
        if (confirming) {
            // 二次确认与原来点击的「拒绝」位置不重合，双击不能直接拒绝。
            button(left, actionsY, buttonWidth, t("confirm_refuse"), t("confirm_help"),
                    !pending && !lastExpired, () -> send(true));
            button(right, actionsY, buttonWidth, t("return"), null, !pending, () -> {
                confirming = false;
                rebuildWidgets();
            });
        } else {
            button(left, actionsY, buttonWidth, t("pay"), t("pay_help"),
                    !pending && !lastExpired && !rows.isEmpty(), () -> send(false));
            button(middle, actionsY, buttonWidth, t("leave"), t("leave_help"), true, this::onClose);
            button(right, actionsY, buttonWidth, t("refuse"), t("confirm_help"),
                    !pending && !lastExpired, () -> {
                        confirming = true;
                        rebuildWidgets();
                    });
        }
    }

    private void button(int x, int y, int w, Component title, Component help, boolean active, Runnable click) {
        var builder = Button.builder(title, b -> click.run()).bounds(x, y, w, 18);
        if (help != null) builder.tooltip(Tooltip.create(help));
        Button b = builder.build();
        b.active = active;
        addRenderableWidget(b);
    }

    private UiScroll scrollBar() { return UiScroll.of(listTop, listHeight, listHeight, totalHeight, scroll); }

    @Override public void tick() {
        boolean expired = remaining() <= 0;
        if (expired != lastExpired) rebuildWidgets();
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override public void onClose() {
        if (confirming && !pending) {
            confirming = false;
            rebuildWidgets();
        } else super.onClose();
    }

    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        double localX = x / scale, localY = y / scale;
        if (!confirming && dy != 0 && localX >= panelX + 9 && localX < panelX + panelWidth - 9
                && scrollBar().contains(localY)) {
            scroll = Math.clamp(scroll - 23 * (int) Math.signum(dy), 0, scrollBar().maximum());
            return true;
        }
        return super.mouseScrolled(localX, localY, dx, dy);
    }

    @Override public boolean mouseClicked(double x, double y, int button) {
        double lx = x / scale, ly = y / scale;
        var bar = scrollBar();
        if (!confirming && button == 0 && lx >= panelX + panelWidth - 17 && lx < panelX + panelWidth - 8
                && bar.contains(ly)) {
            dragging = true;
            thumbGrab = ly >= bar.y() && ly < bar.y() + bar.thumb() ? bar.grab(ly) : bar.thumb() / 2;
            scroll = bar.drag(ly, thumbGrab);
            return true;
        }
        return super.mouseClicked(lx, ly, button);
    }

    @Override public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (button == 0 && dragging) {
            scroll = scrollBar().drag(y / scale, thumbGrab);
            return true;
        }
        return super.mouseDragged(x / scale, y / scale, button, dx / scale, dy / scale);
    }

    @Override public boolean mouseReleased(double x, double y, int button) {
        dragging = false;
        return super.mouseReleased(x / scale, y / scale, button);
    }

    @Override public boolean keyPressed(int key, int scan, int modifiers) {
        if (!confirming && (key == GLFW.GLFW_KEY_PAGE_DOWN || key == GLFW.GLFW_KEY_PAGE_UP)) {
            scroll = Math.clamp(scroll + (key == GLFW.GLFW_KEY_PAGE_DOWN ? listHeight : -listHeight),
                    0, scrollBar().maximum());
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    private Component duration() {
        long ticks = remaining(), days = ticks / TICKS_PER_DAY, seconds = (ticks % TICKS_PER_DAY + 19) / 20;
        return ticks <= 0 ? t("expired") : t("deadline", days, seconds / 60, seconds % 60);
    }

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float partial) {
        super.renderBackground(graphics, mouseX, mouseY, partial);
        var pose = graphics.pose();
        pose.pushPose();
        try {
            pose.scale(scale, scale, 1F);
            FRAME.frame(graphics, panelX, panelY, panelWidth, panelHeight);
            int cx = panelX + panelWidth / 2;
            graphics.drawString(font, title, cx - font.width(title) / 2, panelY + 9, FRAME.title(), false);
            String expiry = duration().getString();
            graphics.drawString(font, expiry, cx - font.width(expiry) / 2, panelY + 25,
                    lastExpired ? FRAME.negative() : FRAME.ink(), false);
            FRAME.rule(graphics, panelX + 9, panelY + 37, panelWidth - 18);
            if (confirming) {
                drawMessage(graphics, t("confirm_help"), panelY + 55, FRAME.negative());
                drawMessage(graphics, t("confirm_detail"), panelY + 93, FRAME.ink());
            } else {
                int countRight = panelX + panelWidth - 21;
                String heading = t("held_needed").getString();
                graphics.drawString(font, heading, countRight - font.width(heading), panelY + 44, FRAME.ink(), false);
                graphics.drawString(font, t("items"), panelX + 11, panelY + 44, FRAME.ink(), false);
                renderItems(graphics, countRight);
            }
            if (pending) drawMessage(graphics, t("waiting"), panelY + panelHeight - 47, FRAME.muted());
            else if (!confirming && !lastExpired) {
                if (response != null) drawMessage(graphics, response, panelY + panelHeight - 47, FRAME.negative());
                else drawMessage(graphics, t("source"), panelY + panelHeight - 47, FRAME.ink());
            }
            // Screen.render invokes renderBackground before widgets. We've already drawn
            // the scaled panel; another vanilla blur at this point would erase its text.
            for (var widget : renderables) {
                widget.render(graphics, (int) (mouseX / scale), (int) (mouseY / scale), partial);
            }
        } finally {
            pose.popPose();
        }
    }

    private void drawMessage(GuiGraphics g, Component message, int top, int color) {
        int cx = panelX + panelWidth / 2;
        for (var line : font.split(message, panelWidth - 26)) {
            g.drawString(font, line, cx - font.width(line) / 2, top, color, false);
            top += font.lineHeight;
        }
    }

    private void renderItems(GuiGraphics g, int countRight) {
        int contentLeft = panelX + 9, avail = panelWidth - 18;
        LIST.well(g, contentLeft, listTop, avail, listHeight);
        g.enableScissor(contentLeft + 2, listTop + 2, countRight + 2, listTop + listHeight - 2);
        try {
            int y = listTop + 2 - scroll;
            if (rows.isEmpty()) drawMessage(g, t("empty"), y + 4, LIST.muted());
            for (var row : rows) {
                if (y >= listTop + listHeight) break;
                if (y + row.height > listTop) {
                    LIST.rule(g, contentLeft + 3, y + row.height - 1, avail - 15);
                    if (y + 3 >= listTop && y + 19 < listTop + listHeight) {
                        g.renderItem(row.line.type(), contentLeft + 5, y + 3);
                    }
                    int lineY = y + 5;
                    for (var part : row.name) {
                        g.drawString(font, part, contentLeft + 27, lineY, LIST.ink(), false);
                        lineY += font.lineHeight;
                    }
                    var counts = t("ratio", row.line.held(), row.line.needed());
                    g.drawString(font, counts, countRight - font.width(counts), y + 5,
                            row.line.held() >= row.line.needed() ? LIST.positive() : LIST.negative(), false);
                }
                y += row.height;
            }
        } finally {
            g.disableScissor();
        }
        LIST.scroll(g, panelX + panelWidth - 15, 6, scrollBar());
    }
}
