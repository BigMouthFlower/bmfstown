package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiScroll;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.menu.ResidentMenu;
import com.bmf.bmfstown.network.ModNetworking;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import static com.bmf.bmfstown.client.ui.UiTheme.CHARCOAL;

/** Latest thoughts, newest first; tooltip renders in screen coordinates. */
final class ResidentThoughtsPage extends ResidentPage {
    ResidentThoughtsPage(ResidentScreen host) { super(host); }

    private static final int THOUGHTS_VISIBLE = 10;

    private static final int THOUGHTS_GUI_HEIGHT = ResidentMenu.PANEL_Y + THOUGHTS_VISIBLE * ROW_H + 11;

    private int thoughtScroll = 0;

    @Override int preferredHeight() { return THOUGHTS_GUI_HEIGHT; }

    private int thoughtListTop() {
        return ResidentMenu.PANEL_Y + 4;
    }

    /** 想法列表区底部（相对面板）。 */
    private int thoughtListBottom() {
        return thoughtListTop() + THOUGHTS_VISIBLE * ROW_H;
    }

    private int thoughtMaxScroll() {
        Resident r = this.menu.getResident();
        int size = r == null ? 0 : ClientMoodState.thoughtsOf(r.getUUID()).size();
        return Math.max(0, size - THOUGHTS_VISIBLE);
    }

    private int grab = -1;
    private UiScroll bar() {
        return UiScroll.of(host.topPos() + thoughtListTop() + 1, thoughtListBottom() - thoughtListTop() - 2,
                THOUGHTS_VISIBLE, THOUGHTS_VISIBLE + thoughtMaxScroll(), thoughtScroll);
    }

    private boolean grabScroll(double mouseX, double mouseY) {
        if (mouseX < scrollbarX() || mouseX >= scrollbarX() + SCROLLBAR_WIDTH) return false;
        UiScroll bar = bar();
        if (!bar.contains(mouseY)) return false;
        grab = bar.grab(mouseY);
        return drag(mouseY);
    }

    @Override void release() { grab = -1; }

    @Override boolean drag(double mouseY) {
        if (grab < 0) return false;
        thoughtScroll = bar().drag(mouseY, grab);
        return true;
    }

    @Override boolean click(double mouseX, double mouseY) {
        return grabScroll(mouseX, mouseY);
    }
    @Override
    void background(GuiGraphics gfx, int mouseX, int mouseY) {
        thoughtScroll = Mth.clamp(thoughtScroll, 0, thoughtMaxScroll());
        if (menu.getResident() == null) return;
        CHARCOAL.well(gfx, host.leftPos() + 4, host.topPos() + thoughtListTop() - 2,
                imageWidth - 8, thoughtListBottom() - thoughtListTop() + 4);
        drawScroll(gfx, bar());
    }

    @Override
    void labels(GuiGraphics gfx, int mouseX, int mouseY) {
        Resident resident = this.menu.getResident();
        if (resident == null) {
            return;
        }
        List<ModNetworking.MoodThought> thoughts =
                ClientMoodState.thoughtsOf(resident.getUUID());
        // 底层数组按"老→新"存；显示时倒过来：新想法在最上。
        // thoughtScroll=0 显示最末尾（最新）的 10 条，向下滚 start 前移看更早的。
        // 滚动方向与滚动条滑块一致：scroll 越大看得越早，滑块也越往下。
        int max = Math.max(0, thoughts.size() - THOUGHTS_VISIBLE);
        int start = Mth.clamp(thoughts.size() - THOUGHTS_VISIBLE - Mth.clamp(this.thoughtScroll, 0, max),
                0, Math.max(0, thoughts.size() - THOUGHTS_VISIBLE));
        int end = Math.min(thoughts.size(), start + THOUGHTS_VISIBLE);
        int rowY = thoughtListTop();
        String hovered = null;
        int maxWidth = scrollbarX() - host.leftPos() - TEXT_PAD - 2;
        for (int i = end - 1; i >= start; i--) {
            ModNetworking.MoodThought t = thoughts.get(i);
            // 海象：显示同步瞬间随机生成的"咕咕咕"展示版（完全随机无法反推原文；
            // 真实信息在服务端）。非海象照常翻译。
            String line = ClientMoodState.thoughtLine(resident.getUUID(), i);
            // 性格滤镜标记（乐观"+" / 悲观"−"）已按用户 2026-10-25 决定不再显示；
            // Thought.marker 字段保留（同步协议与存档兼容），将来要恢复只改这里。
            // 记忆、见闻及知识各有自己的颜色；中性想法不用好坏色。
            int color = switch (t.tone()) {
                case 1 -> CHARCOAL.positive();
                case 2 -> CHARCOAL.negative();
                case 3 -> CHARCOAL.memory();
                case 4 -> CHARCOAL.notice();
                case 5 -> CHARCOAL.knowledge();
                default -> CHARCOAL.ink();
            };
            boolean over = mouseX >= host.leftPos() + 6 && mouseX < scrollbarX()
                    && mouseY >= host.topPos() + rowY && mouseY < host.topPos() + rowY + ROW_H;
            if (over) CHARCOAL.row(gfx, 6, rowY, scrollbarX() - host.leftPos() - 6, ROW_H, true, false);
            if (this.font.width(line) > maxWidth) {
                if (over) hovered = line;
                line = this.font.plainSubstrByWidth(line, maxWidth - this.font.width("…")) + "…";
            }
            gfx.drawString(this.font, line, TEXT_PAD, rowY + 2, color, false);
            rowY += ROW_H;
        }
        if (hovered != null) {
            gfx.pose().pushPose();
            host.restoreScreenPose(gfx);
            gfx.renderTooltip(this.font, this.font.split(Component.literal(hovered), Math.min(220, host.width - 40)),
                    host.leftPos() + Math.round((mouseX - host.leftPos()) * host.panelScale()),
                    host.topPos() + Math.round((mouseY - host.topPos()) * host.panelScale()));
            gfx.pose().popPose();
        }
    }

    @Override
    boolean scroll(double mouseX, double mouseY, double scrollY) {
        // 想法日志滚轮：新想法在上，向下滚 = 看更早的（滑块同步往下走）
        int max = thoughtMaxScroll();
        this.thoughtScroll = Mth.clamp(this.thoughtScroll - (int) Math.signum(scrollY), 0, max);
        return true;
    }

}
