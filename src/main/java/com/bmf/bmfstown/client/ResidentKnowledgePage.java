package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiScroll;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.menu.ResidentMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import static com.bmf.bmfstown.client.ui.UiTheme.CHARCOAL;
import static com.bmf.bmfstown.client.ui.UiTheme.INVENTORY;

/** Equipped knowledge, reading progress and learned volumes. */
final class ResidentKnowledgePage extends ResidentPage {
    ResidentKnowledgePage(ResidentScreen host) { super(host); }

    private static final int KNOWLEDGE_GUI_HEIGHT = ResidentMenu.PANEL_Y + 12 * ROW_H + 8;
    private static final int LIST_GAP = 7;
    private int knowledgeScroll;

    @Override int preferredHeight() { return KNOWLEDGE_GUI_HEIGHT; }

    @Override
    void background(GuiGraphics gfx, int mouseX, int mouseY) {
        if (menu.getResident() == null) return;
        int top = knowledgeListTop() - 2;
        CHARCOAL.well(gfx, host.leftPos() + 4, host.topPos() + top,
                imageWidth - 8, host.imageHeight() - top - 4);
    }

    private int knowledgeListTop() {
        int lines = font.split(Component.translatable("gui.bmfstown.resident.knowledge.hint"),
                imageWidth - 2 * TEXT_PAD).size();
        return ResidentMenu.PANEL_Y + 4 + 2 * ROW_H + lines * 11 + LIST_GAP;
    }

    /** 与绘制共用整行数和右边缘，滚动条及其旁边的留白不作切书热区。 */
    private int knowledgeVisible(int top) {
        return Math.max(1, (host.imageHeight() - top - 6) / ROW_H);
    }

    private int rowRight(int count, int visible) {
        return count > visible ? scrollbarX() - host.leftPos() - 1 : imageWidth - 6;
    }

    private int knowledgeRowAt(double mx, double my, int top, int visible, int count) {
        int row = Mth.floor(my - host.topPos() - top);
        if (mx < host.leftPos() + 6 || mx >= host.leftPos() + rowRight(count, visible)
                || row < 0 || row >= visible * ROW_H) return -1;
        int index = Mth.clamp(knowledgeScroll, 0, Math.max(0, count - visible)) + row / ROW_H;
        return index < count ? index : -1;
    }

    @Override
    void labels(GuiGraphics gfx, int mx, int my) {
        var snapshot = menu.getResident().getArchive();
        int y = ResidentMenu.PANEL_Y + 4, available = imageWidth - 2 * TEXT_PAD;
        String equipped = snapshot.equippedBookId();
        String name = equipped.isEmpty() ? I18n.get("gui.bmfstown.resident.knowledge.none") : specialBookName(equipped);
        host.drawFittedInfoText(gfx, I18n.get("gui.bmfstown.resident.knowledge.equipped", name),
                TEXT_PAD, y, available, equipped.isEmpty() ? INVENTORY.muted() : INVENTORY.title());
        host.drawFittedInfoText(gfx, I18n.get("gui.bmfstown.resident.knowledge.stats",
                snapshot.literacy(), snapshot.totalBooksRead()), TEXT_PAD, y + ROW_H, available, INVENTORY.muted());
        y += 2 * ROW_H;
        for (var line : font.split(Component.translatable("gui.bmfstown.resident.knowledge.hint"), available)) {
            gfx.drawString(font, line, TEXT_PAD, y, INVENTORY.muted(), false);
            y += 11;
        }
        var learned = snapshot.learnedBooks();
        int list = y + LIST_GAP, visible = knowledgeVisible(list);
        if (learned.isEmpty()) {
            list += 3;
            for (var line : font.split(Component.translatable("gui.bmfstown.resident.knowledge.empty"), available)) {
                gfx.drawString(font, line, TEXT_PAD, list, CHARCOAL.muted(), false);
                list += 11;
            }
            return;
        }
        int max = Math.max(0, learned.size() - visible);
        knowledgeScroll = Mth.clamp(knowledgeScroll, 0, max);
        int hover = knowledgeRowAt(mx, my, list, visible, learned.size());
        int right = rowRight(learned.size(), visible);
        for (int i = knowledgeScroll; i < Math.min(learned.size(), knowledgeScroll + visible); i++) {
            int top = list + (i - knowledgeScroll) * ROW_H;
            String id = learned.get(i);
            boolean active = id.equals(equipped);
            CHARCOAL.row(gfx, 6, top, right - 6, ROW_H, hover == i, active);
            String label = specialBookName(id)
                    + (active ? I18n.get("gui.bmfstown.resident.knowledge.equippedMark") : "");
            host.drawFittedInfoText(gfx, label, TEXT_PAD, top + 2, right - TEXT_PAD - 2,
                    active ? CHARCOAL.knowledge() : CHARCOAL.ink());
        }
        if (max > 0) {
            CHARCOAL.scroll(gfx, scrollbarX() - host.leftPos(), SCROLLBAR_WIDTH,
                    UiScroll.of(list, host.imageHeight() - list - 6, visible, learned.size(), knowledgeScroll));
        }
    }

    private static String specialBookName(String id) {
        String key = "book.bmfstown.special." + id + ".name";
        String text = I18n.get(key);
        return text.equals(key) ? id : text;
    }

    @Override
    boolean click(double mouseX, double mouseY) {
        Resident resident = menu.getResident();
        if (resident == null) return false;
        int top = knowledgeListTop();
        int row = knowledgeRowAt(mouseX, mouseY, top, knowledgeVisible(top), resident.getArchive().learnedBooks().size());
        if (row >= 0) {
            host.clickMenu(ResidentMenu.BTN_KNOWLEDGE_BASE + row);
            return true;
        }

        return false;
    }

    @Override
    boolean scroll(double mouseX, double mouseY, double scrollY) {
        if (menu.getResident() == null) return false;

        int size = menu.getResident().getArchive().learnedBooks().size();
        knowledgeScroll = Mth.clamp(knowledgeScroll - (int) Math.signum(scrollY), 0,
                Math.max(0, size - knowledgeVisible(knowledgeListTop())));
        return true;
    }

}
