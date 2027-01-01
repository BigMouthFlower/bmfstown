package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiSounds;
import com.bmf.bmfstown.client.ui.UiScroll;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.menu.ResidentMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import static com.bmf.bmfstown.client.ui.UiTheme.CHARCOAL;
import static com.bmf.bmfstown.client.ui.UiTheme.INVENTORY;
import static com.bmf.bmfstown.client.ResidentJournalPaper.*;

/** Equipped knowledge, reading progress and learned volumes. */
final class ResidentKnowledgePage extends ResidentPage {
    ResidentKnowledgePage(ResidentScreen host) { super(host); }

    private static final int KNOWLEDGE_GUI_HEIGHT = ResidentMenu.PANEL_Y + 12 * ROW_H + 8;
    private static final int LIST_GAP = 7;
    private int knowledgeScroll;

    @Override int preferredHeight() { return 264; }

    @Override
    void background(GuiGraphics gfx, int mouseX, int mouseY) {
        if (menu.getResident() == null) return;
        rule(gfx, host.leftPos() + LEFT, host.topPos()+knowledgeListTop()-3, WIDTH);
    }

    private int knowledgeListTop() {
        int lines = font.split(Component.translatable("gui.bmfstown.resident.knowledge.hint"),
                WIDTH).size();
        return 116 + lines * 11 + LIST_GAP;
    }

    /** 与绘制共用整行数和右边缘，滚动条及其旁边的留白不作切书热区。 */
    private int knowledgeVisible(int top) {
        return Math.max(1, (BOTTOM - top) / ROW_H);
    }

    private int rowRight(int count, int visible) {
        return count > visible ? scrollbarX() - host.leftPos() - 1 : RIGHT;
    }

    private int knowledgeRowAt(double mx, double my, int top, int visible, int count) {
        int row = Mth.floor(my - host.topPos() - top);
        if (mx < host.leftPos() + LEFT || mx >= host.leftPos() + rowRight(count, visible)
                || row < 0 || row >= visible * ROW_H) return -1;
        int index = Mth.clamp(knowledgeScroll, 0, Math.max(0, count - visible)) + row / ROW_H;
        return index < count ? index : -1;
    }

    @Override
    void labels(GuiGraphics gfx, int mx, int my) {
        if(menu.getResident()==null)return;
        var snapshot = menu.getResident().getArchive();
        host.drawFittedInfoText(gfx,I18n.get("gui.bmfstown.resident.tab.knowledge"),LEFT,TOP,WIDTH,INK);
        rule(gfx,LEFT,TOP+12,WIDTH);
        gfx.blit(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("bmfstown","textures/gui/ui_art/journal-knowledge-notes.png"),0,0,0,0,480,264,480,264);
        int y = 65, available = WIDTH;
        String equipped = snapshot.equippedBookId();
        String name = equipped.isEmpty() ? I18n.get("gui.bmfstown.resident.knowledge.none") : specialBookName(equipped);
        gfx.renderItem(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.BOOK),LEFT+4,y-3);
        host.drawFittedInfoText(gfx, I18n.get("gui.bmfstown.resident.knowledge.equipped", name),
                LEFT+26, y, available-32, equipped.isEmpty() ? MUTED : INK);
        host.drawFittedInfoText(gfx, I18n.get("gui.bmfstown.resident.knowledge.stats",
                snapshot.literacy(), snapshot.totalBooksRead()), LEFT+5, y+22, available-10, MUTED);
        y = 116;
        for (var line : font.split(Component.translatable("gui.bmfstown.resident.knowledge.hint"), available)) {
            gfx.drawString(font, line, LEFT, y, MUTED, false);
            y += 11;
        }
        var learned = snapshot.learnedBooks();
        int list = y + LIST_GAP, visible = knowledgeVisible(list);
        if (learned.isEmpty()) {
            list += 3;
            for (var line : font.split(Component.translatable("gui.bmfstown.resident.knowledge.empty"), available)) {
                gfx.drawString(font, line, LEFT, list, MUTED, false);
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
            strip(gfx, LEFT, top, right - LEFT, ROW_H, hover == i, active);
            String label = specialBookName(id)
                    + (active ? I18n.get("gui.bmfstown.resident.knowledge.equippedMark") : "");
            host.drawFittedInfoText(gfx, label, LEFT+5, top + 2, right - LEFT - 7,
                    active ? BLUE : INK);
        }
        if (max > 0) {
            rail(gfx, scrollbarX() - host.leftPos(),list,BOTTOM,
                    UiScroll.of(list, BOTTOM-list, visible, learned.size(), knowledgeScroll));
        }
    }

    private int grab=-1;
    @Override boolean drag(double y) {
        var r=menu.getResident();
        if(grab<0||r==null)return false;
        int top=knowledgeListTop();
        knowledgeScroll=UiScroll.of(host.topPos()+top,BOTTOM-top,knowledgeVisible(top),
                r.getArchive().learnedBooks().size(),knowledgeScroll).drag(y,grab);
        return true;
    }
    @Override void release() { grab=-1; }

    @Override void tooltip(GuiGraphics g,int mx,int my) {
        var r=menu.getResident(); if(r==null)return;
        var a=r.getArchive(); int top=knowledgeListTop(), visible=knowledgeVisible(top);
        int row=knowledgeRowAt(host.panelX(mx),host.panelY(my),top,visible,a.learnedBooks().size());
        if(row<0)return;
        String id=a.learnedBooks().get(row), title=specialBookName(id);
        String detail="book.bmfstown.special."+id+".desc";
        var message=Component.literal(title);
        if(I18n.exists(detail)) message.append("\n").append(Component.translatable(detail));
        if(I18n.exists(detail)||font.width(title)>WIDTH-7)
            g.renderTooltip(font,font.split(message,Math.min(230,Math.max(60,host.width-24))),mx,my);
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
        int visible=knowledgeVisible(top), count=resident.getArchive().learnedBooks().size();
        if(count>visible && mouseX>=scrollbarX() && mouseX<scrollbarX()+SCROLLBAR_WIDTH){
            var b=UiScroll.of(host.topPos()+top,BOTTOM-top,visible,count,knowledgeScroll);
            if(b.contains(mouseY)) {
                grab=mouseY>=b.y()&&mouseY<b.y()+b.thumb()?b.grab(mouseY):b.thumb()/2;
                return drag(mouseY);
            }
        }
        int row = knowledgeRowAt(mouseX, mouseY, top, visible, count);
        if (row >= 0) {
            UiSounds.click();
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
