package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.*;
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
public final class TributeScreen extends Screen implements com.bmf.bmfstown.client.ui.UiNavigation.LocalCloseControl {
    private static final UiTheme FRAME = UiTheme.PAPER;
    private static final UiTheme LIST = UiTheme.PAPER;
    private int artX, artY;
    private static final long TICKS_PER_DAY = 24_000;
    private record Row(TributePackets.Line line, List<FormattedCharSequence> name, int height) {}
    private TributePackets.Page page;
    private List<Row> rows = List.of();
    private long clientDeadline;
    private int panelX, panelY, panelWidth, panelHeight;
    private int listTop, listHeight, totalHeight, scroll, thumbGrab;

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
        artX = (width - 472) / 2; artY = (height - 282) / 2;
        panelWidth = 244; panelHeight = 211;
        panelX = artX + 175; panelY = artY + 45;
        listTop = panelY + 57; listHeight = 85;
        int names = panelWidth - 105;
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
            button(right, actionsY, buttonWidth, t("confirm_refuse"), t("confirm_help"),
                    !pending && !lastExpired, () -> send(true));
            button(left, actionsY, buttonWidth, t("return"), null, !pending, () -> {
                confirming = false;
                rebuildWidgets();
            });
        } else {
            button(right, actionsY, buttonWidth, t("pay"), t("pay_help"),
                    !pending && !lastExpired && !rows.isEmpty(), () -> send(false));
            button(left, actionsY, buttonWidth, t("leave"), t("leave_help"), true, this::onClose);
            button(middle, actionsY, buttonWidth, t("refuse"), t("confirm_help"),
                    !pending && !lastExpired, () -> {
                        confirming = true;
                        rebuildWidgets();
                    });
        }
    }

    private void button(int x, int y, int w, Component title, Component help, boolean active, Runnable click) {
        var builder = Button.builder(title, b -> click.run()).bounds(x, y, w, 18);
        if (help != null) builder.tooltip(Tooltip.create(help));
                String kind=title.equals(t("pay"))?"main":title.equals(t("refuse"))||title.equals(t("confirm_refuse"))?"danger":"plain";
        Button b = builder.build(JournalArt.painter(kind));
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
        double localX = x, localY = y;
        if (!confirming && dy != 0 && localX >= panelX + 9 && localX < panelX + panelWidth - 9
                && scrollBar().contains(localY)) {
            scroll = Math.clamp(scroll - 23 * (int) Math.signum(dy), 0, scrollBar().maximum());
            return true;
        }
        return super.mouseScrolled(localX, localY, dx, dy);
    }

    @Override public boolean mouseClicked(double x, double y, int button) {
        double lx = x, ly = y;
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
            scroll = scrollBar().drag(y, thumbGrab);
            return true;
        }
        return super.mouseDragged(x, y, button, dx, dy);
    }

    @Override public boolean mouseReleased(double x, double y, int button) {
        dragging = false;
        return super.mouseReleased(x, y, button);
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
        Art08.draw(graphics,"layers/folder-open-body",artX,artY,472,282);
        Art08.draw(graphics,"sprites/bail8",artX+266,artY,72,50);
        var envoy=t("envoy");
        graphics.renderItem(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.RED_BANNER),artX+74,artY+55);
        graphics.drawString(font,envoy,artX+81-font.width(envoy)/2,artY+86,FRAME.negative(),false);
        int yy=artY+212;
        for(var part:font.split(t("leave_note"),114)){
            graphics.drawString(font,part,artX+80-font.width(part)/2,yy,0xfff7e2bc,false);yy+=font.lineHeight;
        }
        var heading=confirming?t("confirm_refuse"):title;
        graphics.drawString(font,heading,panelX+9,panelY+11,FRAME.negative(),false);
        FRAME.rule(graphics,panelX+10+font.width(heading),panelY+16,Math.max(0,panelWidth-20-font.width(heading)));
        if(confirming){
            drawMessage(graphics,t("confirm_help"),panelY+43,FRAME.negative());
            drawMessage(graphics,t("confirm_detail"),panelY+90,FRAME.ink());
        }else{
            int countRight=panelX+panelWidth-21;
            var held=t("held_needed");
            graphics.drawString(font,held,countRight-font.width(held),panelY+42,FRAME.ink(),false);
            graphics.drawString(font,t("items"),panelX+11,panelY+42,FRAME.ink(),false);
            renderItems(graphics,countRight);
        }
        var expiry=duration();
        int yyTime=panelY+145;
        for(var part:font.split(expiry,panelWidth-20)){
            graphics.drawString(font,part,panelX+10,yyTime,lastExpired?FRAME.negative():FRAME.ink(),false);yyTime+=font.lineHeight;
        }
        if(pending)drawMessage(graphics,t("waiting"),yyTime+2,FRAME.muted());
        else if(!confirming&&!lastExpired)drawMessage(graphics,response==null?t("source"):response,yyTime+2,response==null?FRAME.muted():FRAME.negative());
        for (var widget:renderables)widget.render(graphics,mouseX,mouseY,partial);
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
        if(scrollBar().maximum()>0)LIST.scroll(g, panelX + panelWidth - 15, 6, scrollBar());
    }
}
