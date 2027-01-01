package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiSounds;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.menu.ResidentMenu;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import static com.bmf.bmfstown.client.ResidentJournalPaper.*;
import net.minecraft.world.level.Level;
import static com.bmf.bmfstown.client.ui.UiTheme.INVENTORY;
import static com.bmf.bmfstown.client.ui.UiTheme.CHARCOAL;
import com.bmf.bmfstown.client.ui.UiScroll;

/** Town and housing assignment. The row index sent to the server follows the same filtered list. */
final class ResidentTownPage extends ResidentPage {
    ResidentTownPage(ResidentScreen host) { super(host); }

    private static final int MAX_VISIBLE = 7;

    private int section = 0;

    /** 城镇分节。 */
    private static final int SECTION_TOWN = 0;
    /** 住宅分节。 */
    private static final int SECTION_HOUSING = 1;
    /** 分节总数。 */
    private static final int SECTION_COUNT = 2;

    /** 列表滚动偏移（跳过的行数，≥0）。 */
    private int townScroll = 0;

    private static final int SECTION_TAB_H = 16;
    private static final int TOWN_ROW_H=19;
    private static final int TOWN_LIST_BOTTOM = TOP + 20 + SECTION_TAB_H + 6 + MAX_VISIBLE * TOWN_ROW_H;
    private static final int TOWN_GUI_HEIGHT = TOWN_LIST_BOTTOM + 19;

    @Override int preferredHeight() { return 264; }

    @Override
    void background(GuiGraphics gfx, int mouseX, int mouseY) {
        int x = host.leftPos();
        int y = host.topPos();

        if (foreignOrigin() != null) return;
        drawSectionTabs(gfx, mouseX, mouseY);
        List<ListRow> rows = currentRows();
        this.townScroll = Mth.clamp(this.townScroll, 0, Math.max(0, rows.size() - MAX_VISIBLE));
        UUID current = currentSectionTargetId();
        for (int visible = 0; visible < MAX_VISIBLE; visible++) {
            int index = this.townScroll + visible;
            if (index >= rows.size()) {
                break;
            }
            int rowY = y + rowsTop() + 1 + visible * TOWN_ROW_H;
            boolean hovered = mouseX >= x + LEFT && mouseX < scrollbarX() - 2
                    && mouseY >= rowY && mouseY < rowY + TOWN_ROW_H;
            ListRow row = rows.get(index);
            strip(gfx, x + LEFT, rowY, WIDTH, TOWN_ROW_H - 1, hovered && !row.full(), row.isCurrent(current));
        }
        if (rows.size() > MAX_VISIBLE) rail(gfx, scrollbarX(), y + rowsTop(), y + listBottom(), townBar(rows.size()));
    }

    private int scrollGrab = -1;

    private UiScroll townBar(int rows) {
        return UiScroll.of(host.topPos() + rowsTop() + 1, MAX_VISIBLE * TOWN_ROW_H,
                MAX_VISIBLE, rows, townScroll);
    }

    @Override void release() { scrollGrab = -1; }

    @Override boolean drag(double mouseY) {
        if (scrollGrab < 0) return false;
        townScroll = townBar(currentRows().size()).drag(mouseY, scrollGrab);
        return true;
    }

    private int listTop() {
        return TOP + 20;
    }

    /** 行区起始 y（GUI 相对）：列表顶 + 分节标签条。 */
    private int rowsTop() {
        return listTop() + SECTION_TAB_H + 6;
    }

    /** 归属页菜单的底（GUI 相对坐标）。6 行用完镇民背包区的高度。 */
    private int listBottom() {
        return TOWN_LIST_BOTTOM;
    }

    /**
     * 画顶部两个分节标签（城镇 / 住宅）。
     *
     * <p>横向摊开、等宽：选中的那个底色更亮、字更白，与下面对应的列表
     * 视觉上连成一体（和容器页签同一套语言）。
     */
    private void drawSectionTabs(GuiGraphics gfx, int mouseX, int mouseY) {
        int x = host.leftPos();
        int y = host.topPos();
        int inner = WIDTH;          // 左右各留 5px
        int halfW = inner / 2;
        String[] labels = {
                I18n.get("gui.bmfstown.resident.section.town"),
                I18n.get("gui.bmfstown.resident.section.housing")
        };
        for (int i = 0; i < SECTION_COUNT; i++) {
            int tx = x + LEFT + i * halfW;
            int ty = y + listTop();
            boolean sel = this.section == i;
            boolean hovered = !sel && mouseX >= tx && mouseX < tx + halfW
                    && mouseY >= ty && mouseY < ty + SECTION_TAB_H;
            tab(gfx, tx, ty, halfW - 2, SECTION_TAB_H, hovered, sel);
            String text = labels[i];
            int textX = tx + (halfW - this.font.width(text)) / 2;
            gfx.drawString(this.font, text, textX, ty + 3,
                    sel ? INK : MUTED, false);
        }
    }

    /** 分节标签命中判定。返回 true = 点中了某个分节（已切换）。 */
    private boolean clickSectionTab(double mouseX, double mouseY) {
        int y = host.topPos() + listTop();
        if (mouseY < y || mouseY >= y + SECTION_TAB_H) {
            return false;
        }
        int inner = WIDTH;
        int halfW = inner / 2;
        int rel = Mth.floor(mouseX - (host.leftPos() + LEFT));
        if (rel < 0 || rel >= halfW * SECTION_COUNT) {
            return false;
        }
        int clicked = rel / halfW;
        if (clicked != this.section) {
            UiSounds.click();
            this.section = clicked;
            this.townScroll = 0; // 换分节后列表内容不同，滚动位置必须归零
        }
        return true;
    }

    @Override
    void labels(GuiGraphics gfx, int mouseX, int mouseY) {
        String origin = foreignOrigin();
        host.drawFittedInfoText(gfx, I18n.get("gui.bmfstown.resident.tab.town"), LEFT, TOP, WIDTH, INK);
        rule(gfx, LEFT, TOP + 12, WIDTH);
        if (origin != null) {
            gfx.drawString(this.font, Component.translatable("gui.bmfstown.resident.foreign.origin"),
                    LEFT, listTop() + 9, MUTED, false);
            gfx.drawWordWrap(this.font, foreignOriginText(origin), LEFT, listTop() + 24,
                    WIDTH, INK);
            return;
        }
        List<ListRow> rows = currentRows();
        UUID current = currentSectionTargetId();

        for (int visible = 0; visible < MAX_VISIBLE; visible++) {
            int index = this.townScroll + visible;
            if (index >= rows.size()) {
                break;
            }
            ListRow row = rows.get(index);
            // 注意：renderLabels 的画笔已被平移到 GUI 原点，
            // 这里用 GUI 相对坐标——再叠加 host.topPos() 就会双重偏移，
            // 文字和行背景错位（第一次实现就栽在这）。
            int rowY = rowsTop() + 6 + visible * TOWN_ROW_H;
            boolean selected = row.isCurrent(current);
            int color = row.full() ? MUTED : INK;
            if(this.section==SECTION_HOUSING && row.id()!=null)
                gfx.renderItem(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.RED_BED),LEFT+2,rowY-5);
            else if(this.section==SECTION_TOWN && row.id()!=null)
                gfx.renderItem(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COMPASS),LEFT+2,rowY-5);
            else
                com.bmf.bmfstown.client.ui.UiTheme.checkBox(gfx, LEFT+4,rowY-1,selected);
            String suffix = row.full() ? I18n.get("gui.bmfstown.resident.housing.full") : "";
            host.drawFittedInfoText(gfx, row.label() + suffix, LEFT + 23, rowY, WIDTH - 27, color);
        }

        // 底部提示行：菜单下方（浅灰底上用深灰字）
        String hint;
        if (this.section == SECTION_HOUSING && currentTownId() == null) {
            // 住宅分节但还没绑城镇：说明为什么列表是空的
            hint = I18n.get("gui.bmfstown.resident.housing.need_town");
        } else if (rows.size() > MAX_VISIBLE) {
            hint = I18n.get("gui.bmfstown.resident.town.hint_scroll");
        } else {
            hint = I18n.get("gui.bmfstown.resident.town.hint_click");
        }
        host.drawFittedInfoText(gfx, hint, LEFT, listBottom() + 7, WIDTH, MUTED);
    }

    private record ListRow(String label, UUID id, int button, boolean full) {

        boolean isCurrent(UUID currentId) {
            // "不分配"行的 id 是 null：只在镇民本来就未绑定时算"当前"
            if (this.id == null) {
                return currentId == null;
            }
            return this.id.equals(currentId);
        }
    }

    /** 当前归属的城镇（镇民档案里的 townId；镇民不在时 null）。 */
    private UUID currentTownId() {
        Resident r = this.menu.getResident();
        return r == null ? null : r.getArchive().townId();
    }

    private String foreignOrigin() {
        Resident resident = this.menu.getResident();
        return resident == null ? null : resident.getArchive().foreignOrigin();
    }

    private UUID currentHousingId() {
        Resident r = this.menu.getResident();
        return r == null ? null : r.getArchive().housingZoneId();
    }

    /**
     * 组装城镇分节的列表：不分配 + 本维度城镇。
     *
     * <p>维度取镇民所在维度（镇民不在时退回玩家维度）——跨维度的城镇
     * 锁不住镇民，列表里出现只会误导。
     */
    private List<ListRow> townRows() {
        java.util.List<ListRow> rows = new java.util.ArrayList<>();
        rows.add(new ListRow(I18n.get("gui.bmfstown.resident.town.unassigned"),
                null, ResidentMenu.BTN_UNASSIGN, false));
        List<TownHandbookClient.TownView> towns = TownHandbookClient.townsInDimension(residentDimension());
        for (int i = 0; i < towns.size(); i++) {
            TownHandbookClient.TownView t = towns.get(i);
            rows.add(new ListRow(
                    I18n.get("gui.bmfstown.resident.town.row", t.name(), t.owner()),
                    t.id(), ResidentMenu.BTN_ASSIGN_BASE + i, false));
        }
        return rows;
    }

    /**
     * 组装住宅分节的列表：不分配 + 当前城镇的所有住宅区。
     *
     * <p>只列"当前归属城镇"的住宅——住宅区隶属于城镇，跨城镇分配没有意义。
     * 没绑城镇时列表里只有"不分配"一行，并给一句提示（见
     * {@link #renderTownPageText}）。
     *
     * <p>满员的住宅项 {@code full = true}：文字置灰、点击无效，
     * 避免"点了才知道满了"的挫败感。
     */
    private List<ListRow> housingRows() {
        java.util.List<ListRow> rows = new java.util.ArrayList<>();
        rows.add(new ListRow(I18n.get("gui.bmfstown.resident.housing.unassigned"),
                null, ResidentMenu.BTN_HOUSING_UNASSIGN, false));

        UUID townId = currentTownId();
        if (townId == null) {
            return rows; // 没绑城镇：只有"不分配"
        }
        List<TownHandbookClient.ZoneView> zones = new java.util.ArrayList<>();
        for (TownHandbookClient.TownView t : TownHandbookClient.townsInDimension(residentDimension())) {
            if (!t.id().equals(townId)) {
                continue;
            }
            for (TownHandbookClient.ZoneView z : t.zones()) {
                if (z.kind() == com.bmf.bmfstown.town.TownWandMode.HOUSING.ordinal()) {
                    zones.add(z);
                }
            }
            break;
        }
        // 手册同步的 Z 行带"床数|入住数"（TownSaveData.toBlob 服务端实算），
        // 这里直接显示占用、满员置灰；服务端分配时仍会再校验一次（双保险）。
        for (int i = 0; i < zones.size(); i++) {
            TownHandbookClient.ZoneView z = zones.get(i);
            boolean full = z.beds() < 0 || z.occupants() >= z.beds();
            String label = z.beds()<0?I18n.get("housing.bmfstown.personal.unknown",z.name(),z.occupants()):
                    I18n.get("gui.bmfstown.resident.housing.row",z.name(),z.occupants(),z.beds());
            String location=ZoneAtlas.summary(z.id());if(!location.isEmpty())label+=" · "+location;
            rows.add(new ListRow(label, z.id(), ResidentMenu.BTN_HOUSING_BASE + i, full));
        }
        return rows;
    }

    /** 当前分节对应的行列表。 */
    private List<ListRow> currentRows() {
        return this.section == SECTION_HOUSING ? housingRows() : townRows();
    }

    /** 当前分节的"已选中"目标 id。 */
    private UUID currentSectionTargetId() {
        return this.section == SECTION_HOUSING ? currentHousingId() : currentTownId();
    }

    /** 镇民所在维度；镇民不在（客户端没同步到实体）时退回玩家维度。 */
    private String residentDimension() {
        Resident r = this.menu.getResident();
        Level level = r != null ? r.level()
                : minecraft != null ? minecraft.level : null;
        return level == null ? "" : level.dimension().location().toString();
    }

    @Override
    boolean click(double mouseX, double mouseY) {
        // ---- 分节标签点击（城镇 / 住宅）----
        boolean local = foreignOrigin() == null;
        if (local && clickSectionTab(mouseX, mouseY)) {
            return true;
        }
        // ---- 列表行点击 ----
        int rowTop = host.topPos() + rowsTop() + 1;
        int rowBottom = host.topPos() + listBottom() + 1;
        if (local && mouseX >= scrollbarX() && mouseX < scrollbarX() + SCROLLBAR_WIDTH) {
            UiScroll bar = townBar(currentRows().size());
            if (bar.contains(mouseY)) {
                scrollGrab = mouseY >= bar.y() && mouseY < bar.y() + bar.thumb()
                        ? bar.grab(mouseY) : bar.thumb() / 2;
                townScroll = bar.drag(mouseY, scrollGrab);
                return true;
            }
            if (mouseY >= rowTop && mouseY < rowBottom) return true;
        }
        boolean inList = mouseX >= host.leftPos() + LEFT && mouseX < scrollbarX() - 2
                && mouseY >= rowTop && mouseY < rowBottom;
        if (local && inList) {
            int visible = (int) ((mouseY - rowTop) / TOWN_ROW_H);
            int index = this.townScroll + visible;
            List<ListRow> rows = currentRows();
            if (index < rows.size() && (int) (mouseY - rowTop) % TOWN_ROW_H < TOWN_ROW_H - 1) {
                ListRow row = rows.get(index);
                if (!row.full()) { // 满员的住宅项直接吞掉点击
                    UiSounds.click();
                    host.clickMenu(row.button());
                }
            }
            return true; // 点在菜单里（哪怕没点中行）都吞掉
        }

        // ---- 上板其余区域也是死区 ----
        // 归属页的装备/背包格子被列表替换了，但 Slot 还躺在容器里——
        // 不吞掉点击的话，玩家会"对着看不见的格子拿放物品"
        //（截图里那块悬空的面包就是这么来的：点了隐藏格子把面包拿在了光标上）。
        return false;
    }

    @Override void tooltip(GuiGraphics gfx, int mouseX, int mouseY) {
        if (foreignOrigin() != null) return;
        int x = Mth.floor(host.panelX(mouseX)) - host.leftPos(), y = Mth.floor(host.panelY(mouseY)) - host.topPos() - rowsTop() - 1;
        if (x < LEFT || x >= RIGHT || y < 0 || y >= MAX_VISIBLE * TOWN_ROW_H) return;
        var rows = currentRows();
        int n = townScroll + y / TOWN_ROW_H;
        if (n >= rows.size()) return;
        var r = rows.get(n);
        String text = r.label() + (r.full() ? I18n.get("gui.bmfstown.resident.housing.full") : "");
        if (font.width(text) > WIDTH - 27) gfx.renderTooltip(font, font.split(Component.literal(text),
                Math.max(40, Math.min(host.width - 24, 240))), mouseX, mouseY);
    }

    @Override
    boolean scroll(double mouseX, double mouseY, double scrollY) {
        if (foreignOrigin() == null) {
            int max = Math.max(0, currentRows().size() - MAX_VISIBLE);
            this.townScroll = Mth.clamp(this.townScroll - (int) Math.signum(scrollY), 0, max);
        }
        return true;
    }

}
