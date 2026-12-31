package com.bmf.bmfstown.client;

import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.client.ui.UiTheme;
import com.bmf.bmfstown.client.ui.UiScroll;
import static com.bmf.bmfstown.client.ResidentJournalPaper.*;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.menu.ResidentMenu;
import com.bmf.bmfstown.network.ModNetworking;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.util.Mth;
import static com.bmf.bmfstown.client.ui.UiTheme.CHARCOAL;
import static com.bmf.bmfstown.client.ui.UiTheme.INVENTORY;

/** Biography, personal stories and paginated event history. Preserve the underlying reading position. */
final class ResidentLedgerPage extends ResidentPage {
    ResidentLedgerPage(ResidentScreen host) { super(host); }

    private static final int STATS_VISIBLE = ResidentMenu.STATS_VISIBLE_ROWS;

    private static final int STATS_GUI_HEIGHT = ResidentMenu.STATS_GUI_HEIGHT;

    private boolean statsExperienceMode = false;
    private StoryPanel story;
    private int[] storyButton;
    StoryPanel storyPanel() { return story; }

    /** 当前经历页码（0 起；服务端回包会夹紧到有效范围）。 */
    private int statsExperiencePage = 0;

    /** "经历"/"返回"按钮热区（渲染时更新；null = 本帧无）。 */
    private int[] statsModeBtnRel;

    /** 经历翻页按钮热区。 */
    private int[] statsPrevBtnRel;
    private int[] statsNextBtnRel;

    @Override int preferredHeight() { return 264; }

    @Override
    void enter() {
        if (menu.getResident() == null) return;
        int id = menu.getResident().getId();
        ModNetworking.sendToServer(statsExperienceMode
                ? new ModNetworking.LedgerRequestPayload(id, statsExperiencePage)
                : new ModNetworking.LedgerRequestPayload(id));
    }

    @Override public void resize() {
        storyButton = statsModeBtnRel = statsPrevBtnRel = statsNextBtnRel = null;
        release();
    }

    @Override void leave() {
        story = null;
        resize();
    }

    @Override boolean back() {
        if (story != null) {
            story = null;
            return true;
        }
        if (!statsExperienceMode) return false;
        statsExperienceMode = false;
        enter();
        return true;
    }

    @Override
    void labels(GuiGraphics gfx, int mouseX, int mouseY) {
        Resident resident = this.menu.getResident();
        if (resident == null) {
            return;
        }
        int rowY = TOP;
        int left = LEFT;
        int right = RIGHT;

        if (story != null) {
            story.draw(gfx, font, left, rowY, right - left, BOTTOM - rowY,
                    mouseX - host.leftPos(), mouseY - host.topPos(), () -> story = null);
            return;
        }
        // ---- 标题右端的"经历"/"返回"文字按钮 ----
        // 右对齐到面板内缘，名字先按可用宽度裁切——两人互不覆盖。
        String modeLabel = this.statsExperienceMode
                ? I18n.get("gui.bmfstown.resident.stats.back") : I18n.get("gui.bmfstown.resident.stats.history");
        int modeW = this.font.width(modeLabel) + 8;
        int modeH = 12;
        int modeX = right - modeW;
        int modeY = rowY - 1;
        this.statsModeBtnRel = new int[]{modeX, modeY, modeW, modeH};
        boolean modeHover = mouseX >= host.leftPos() + modeX
                && mouseX < host.leftPos() + modeX + modeW
                && mouseY >= host.topPos() + modeY
                && mouseY < host.topPos() + modeY + modeH;
        drawStatsMiniButton(gfx, modeX, modeY, modeW, modeH, modeLabel, modeHover, true);

        storyButton = null;
        if (StoryPanel.supported()) {
            String title = I18n.get("story.bmfstown.open");
            int w = font.width(title) + 8;
            modeX -= w + 3;
            storyButton = new int[]{modeX, modeY, w, modeH};
            drawStatsMiniButton(gfx, modeX, modeY, w, modeH, title,
                    host.buttonContains(storyButton, mouseX, mouseY), true);
        }
        // ---- 第 0 行：名字（这一页不画标题，名字就是标题） ----
        String fullName = resident.getName().getString();
        int nameSpace = Math.max(8, modeX - 4 - left);
        String name = font.width(fullName) <= nameSpace ? fullName
                : font.plainSubstrByWidth(fullName, Math.max(0, nameSpace - font.width("…"))) + "…";
        statsNameWidth = name.equals(fullName) ? 0 : nameSpace;
        gfx.drawString(this.font, name, left, rowY, INK, false);
        // 用 ResidentMenu.STATS_ROW_H 而不是本类通用的 ROW_H：纵向的账
        // （STATS_GUI_HEIGHT）是按 STATS_ROW_H 算的，绘制必须同源，
        // 否则哪天有人调了 ROW_H，文字会溢出面板而高度断言照样绿。
        rowY += ResidentMenu.STATS_ROW_H;

        ModNetworking.LedgerDataPayload ledger = ClientLedgerState.of(resident.getId());
        if (ledger == null) {
            gfx.drawString(this.font, I18n.get("gui.bmfstown.resident.stats.syncing"),
                    left, rowY, MUTED, false);
            return;
        }

        // ---- "经历"视图：同屏切换成按时间先后的个人经历 ----
        // 不另开 Screen，菜单/槽位/关闭回跳全部沿用履历页。
        if (this.statsExperienceMode) {
            renderStatsExperienceText(gfx, ledger, rowY, left, right, mouseX, mouseY);
            return;
        }

        // ---- 时间三项：年龄 / 生日 / 在镇多久 ----
        // ⚠ 2026-11-28 用户第二次打回："履历显示的应该是他的年龄和出生日期，
        //   而非活了多久，活了多久具体到天无人在意，年龄就能看到大致了。"
        //   所以这里**不再有"活了 X 天"**——年龄已经答了那个问题，同一屏再用
        //   另一种单位报一遍只是噪音。换上来的是生日，它给出年龄给不出的
        //   那半条信息：**哪一天长一岁**（年内偏移是独立抽的，见 AgingRolls）。
        //
        // 三项都可能缺失（老档没生成 aging / 过客没 arrivalDay / 没有生日投影），
        // 缺失时**整行不画**——画出来就是"活了 -1 天"，比不显示糟得多。
        if (ledger.ageYears() >= 0) {
            rowY = drawLedgerRow(gfx, left, right, rowY,
                    I18n.get("gui.bmfstown.resident.stats.age"),
                    I18n.get("gui.bmfstown.resident.stat.age_value", ledger.ageYears()));
        }
        if (ledger.hasBirthday()) {
            rowY = drawLedgerRow(gfx, left, right, rowY,
                    I18n.get("gui.bmfstown.resident.stats.birthday"),
                    birthdayText(ledger.birthYear(), ledger.birthMonth(), ledger.birthDay()));
        }
        if (ledger.daysInTown() >= 0) {
            rowY = drawLedgerRow(gfx, left, right, rowY,
                    I18n.get("gui.bmfstown.resident.stats.town_days"),
                    humanSpan(ledger.daysInTown()));
        }

        // ---- 时间信息留在灰色外壳，深色统计区上缘兼作分隔线。 ----
        // 三段位移必须与 ResidentMenu.STATS_DIVIDER_H 的构成一致（上留+线+下留），
        // 否则高度算式与绘制不同源，调了任一侧都会悄悄错位。
        rowY += ResidentMenu.STATS_DIVIDER_TOP;
        rule(gfx, left, rowY, right-left);
        rowY += 1 + ResidentMenu.STATS_DIVIDER_BOTTOM;

        // ---- 统计项：按次数降序，零项不画 ----
        // ⚠ 天数类**必须在这里再滤一遍**：服务端已经不发它们了，但
        // ① 老版本服务端/存了旧 stats 的档仍可能带着；
        // ② 它们没有 lang 键，缺键兜底"标签置空"会留下一行只有数字的裸数（"2829"），
        //    正是用户截图里那个来路不明的数。
        // 判据共用 {@code GraveText.isDateDerived}，不在这里另写一份。
        java.util.List<java.util.Map.Entry<String, Integer>> entries =
                new java.util.ArrayList<>(ledger.stats().entrySet());
        entries.removeIf(e -> e.getValue() == null || e.getValue() <= 0
                || com.bmf.bmfstown.town.GraveText.isDateDerived(e.getKey()));
        statMax=0;
        if (entries.isEmpty()) {
            gfx.drawString(this.font,
                    I18n.get("gui.bmfstown.resident.stats.none"), left, rowY, MUTED, false);
            return;
        }
        entries.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));


        int capacity = Math.max(1,(BOTTOM - rowY) / ResidentMenu.STATS_ROW_H);
        this.statsRailTop=rowY; this.statsCapacity=capacity;
        statMax = Math.max(0, entries.size()-capacity);
        statScroll = Mth.clamp(statScroll,0,statMax);
        int shown = 0;
        for (java.util.Map.Entry<String, Integer> e : entries.subList(statScroll,entries.size())) {
            if (shown >= capacity) {
                break;
            }
            String label = I18n.get("gui.bmfstown.resident.stats.k." + e.getKey());
            // 语言键缺失时 I18n 会回显 key 本身——那比不显示更糟（一屏 stats.k.xxx）。
            // 这里兜底成空串，宁可只剩数字，也不让玩家看见内部 key。
            if (label.startsWith("gui.bmfstown.")) {
                label = "";
            }
            rowY = drawLedgerRow(gfx, left, right, rowY, label, e.getValue());
            shown++;
        }
        if (statMax>0) rail(gfx,scrollbarX()-host.leftPos(),statsRailTop,BOTTOM,
                UiScroll.of(statsRailTop, BOTTOM-statsRailTop, statsCapacity,entries.size(),statScroll));
    }

    /** 画一行"标签 …… 数值"，返回下一行的 y。 */
    private int drawLedgerRow(GuiGraphics gfx, int left, int right, int rowY,
            String label, int value) {
        return drawLedgerRow(gfx, left, right, rowY, label, String.valueOf(value), INVENTORY);
    }

    /** 数值可以是格式化过的文本（"29 年 47 天"），不一定是裸整数。 */
    private int drawLedgerRow(GuiGraphics gfx, int left, int right, int rowY,
            String label, String value) {
        return drawLedgerRow(gfx, left, right, rowY, label, value, INVENTORY);
    }

    private int drawLedgerRow(GuiGraphics gfx, int left, int right, int rowY,
            String label, String value, UiTheme theme) {
        int split = Math.max(left + 44, right - font.width(value));
        host.drawFittedInfoText(gfx, label, left, rowY, split - left - 4, MUTED);
        host.drawFittedInfoText(gfx, value, split, rowY, right - split, INK);
        // 与 STATS_GUI_HEIGHT 的算式同源（ResidentMenu.STATS_ROW_H）
        rule(gfx,left,rowY+11,right-left);
        return rowY + ResidentMenu.STATS_ROW_H;
    }

    /**
     * 履历页的"经历"视图：按日期先后的个人经历。
     *
     * <p>数据只含服务端发来的当前页（至多
     * {@link ModNetworking.LedgerRequestPayload#EXPERIENCE_PAGE_SIZE} 条），
     * 日期已由服务端换算，长文本与故事页一样可滚动阅读。
     */
    private void renderStatsExperienceText(GuiGraphics gfx,
            ModNetworking.LedgerDataPayload ledger, int rowY,
            int left, int right, int mouseX, int mouseY) {
        // 翻页期间不能用旧页内容冒充新页，也不让旧按钮继续叠发请求。
        this.statsPrevBtnRel = null;
        this.statsNextBtnRel = null;
        int bottom = BOTTOM - 18;
        rule(gfx, left, rowY+1, right-left);
        rowY += 5;
        if (ledger.experiencePage() != this.statsExperiencePage) {
            gfx.drawString(this.font, I18n.get("gui.bmfstown.resident.stats.syncing"),
                    left, rowY, MUTED, false);
            return;
        }
        if (ledger.experienceTotal() <= 0) {
            gfx.drawString(this.font, I18n.get("gui.bmfstown.resident.stats.none"),
                    left, rowY, MUTED, false);
            return;
        }

        if (laidOutLedger != ledger || !experienceLines.matches(font, right - left)) {
            laidOutLedger = ledger;
            experienceScroll = 0;
            experienceLines = new StoryPanel.Reading(font, right - left, UiTheme.PAPER);
            for (var row : ledger.experiences()) {
                var date = new TownCalendar.CalendarDate(row.year(), row.month(), row.day(), row.day() - 1);
                String label = "gui.bmfstown.resident.stats." + (row.milestone() ? "milestone" : "event");
                experienceLines.dates(date, row.deathDate(), label);
                experienceLines.body(row.text(), INK);
            }
        }
        maxExperienceScroll = experienceLines.draw(gfx, left, rowY, bottom - 3, experienceScroll);
        experienceScroll = Mth.clamp(experienceScroll, 0, maxExperienceScroll);
        drawStatsExperienceNav(gfx, mouseX, mouseY, ledger.experienceTotal());
    }

    private ModNetworking.LedgerDataPayload laidOutLedger;
    private StoryPanel.Reading experienceLines;
    private int experienceScroll, maxExperienceScroll, statsNameWidth, statScroll, statMax;
    private int statsRailTop, statsCapacity, statsGrab=-1;

    /** 当前经历总条数对应的页数（至少 1 页，避免除零/负页码）。 */
    private static int statsExperiencePages(int total) {
        int pageSize = ModNetworking.LedgerRequestPayload.EXPERIENCE_PAGE_SIZE;
        return Math.max(1, (total + pageSize - 1) / pageSize);
    }

    /** 上一页 / 下一页 + 页码。 */
    private void drawStatsExperienceNav(GuiGraphics gfx, int mouseX, int mouseY, int total) {
        if (total <= 0) {
            this.statsPrevBtnRel = null;
            this.statsNextBtnRel = null;
            return;
        }
        int pages = statsExperiencePages(total);
        this.statsExperiencePage = Mth.clamp(this.statsExperiencePage, 0, pages - 1);
        int page = this.statsExperiencePage;

        int buttonH = 12;
        int buttonY = BOTTOM - 14;
        String prevLabel = I18n.get("gui.bmfstown.resident.stats.prev");
        String nextLabel = I18n.get("gui.bmfstown.resident.stats.next");
        int prevW = this.font.width(prevLabel) + 8;
        int nextW = this.font.width(nextLabel) + 8;
        int prevX = LEFT;
        int nextX = RIGHT - nextW;
        this.statsPrevBtnRel = new int[]{prevX, buttonY, prevW, buttonH};
        this.statsNextBtnRel = new int[]{nextX, buttonY, nextW, buttonH};

        boolean prevOn = page > 0;
        boolean nextOn = page < pages - 1;
        boolean prevHover = prevOn && mouseX >= host.leftPos() + prevX
                && mouseX < host.leftPos() + prevX + prevW
                && mouseY >= host.topPos() + buttonY
                && mouseY < host.topPos() + buttonY + buttonH;
        boolean nextHover = nextOn && mouseX >= host.leftPos() + nextX
                && mouseX < host.leftPos() + nextX + nextW
                && mouseY >= host.topPos() + buttonY
                && mouseY < host.topPos() + buttonY + buttonH;
        drawStatsMiniButton(gfx, prevX, buttonY, prevW, buttonH,
                prevLabel, prevHover, prevOn);
        drawStatsMiniButton(gfx, nextX, buttonY, nextW, buttonH,
                nextLabel, nextHover, nextOn);

        String indicator = (page + 1) + " / " + pages;
        int ix = LEFT + (WIDTH - this.font.width(indicator)) / 2;
        gfx.drawString(this.font, indicator, ix, buttonY + 2, MUTED, false);
    }

    /** 面板内的小文字按钮（与原版风格一致的三层棱边）。 */
    private void drawStatsMiniButton(GuiGraphics gfx, int x, int y, int w, int h,
            String label, boolean hovered, boolean enabled) {
        com.bmf.bmfstown.client.ui.JournalArt.button(gfx,x,y,w,h,hovered,enabled,"plain");
        gfx.drawString(this.font, label, x + 4, y + 2,
                enabled ? (hovered ? INK : 0xfff7e9d5) : MUTED, false);
    }

    private static String birthdayText(int year, int month, int day) {
        return com.bmf.bmfstown.calendar.TownCalendar
                .formatDate(new com.bmf.bmfstown.calendar.TownCalendar.CalendarDate(
                        year, month, day, 0))
                .getString();
    }

    @Override
    boolean click(double mouseX, double mouseY) {
        Resident r = this.menu.getResident();
        if (story != null) {
            story.click(mouseX - host.leftPos(), mouseY - host.topPos());
            return true;
        }
        if (r != null && host.buttonContains(storyButton, mouseX, mouseY) && StoryPanel.supported()) {
            story = new StoryPanel(r.getId(), false);
            return true;
        }
        if (r != null && host.buttonContains(this.statsModeBtnRel, mouseX, mouseY)) {
            this.statsExperienceMode = !this.statsExperienceMode;
            this.statsExperiencePage = 0;
            // 去看经历 = 带页码的请求；返回 = 旧式统计请求（兼容既有链路）。
            ModNetworking.sendToServer(this.statsExperienceMode
                    ? new ModNetworking.LedgerRequestPayload(r.getId(), 0)
                    : new ModNetworking.LedgerRequestPayload(r.getId()));
            return true;
        }
        if (r != null && this.statsExperienceMode) {
            ModNetworking.LedgerDataPayload ledger = ClientLedgerState.of(r.getId());
            int pages = ledger == null ? 0
                    : statsExperiencePages(ledger.experienceTotal());
            if (host.buttonContains(this.statsPrevBtnRel, mouseX, mouseY)
                    && this.statsExperiencePage > 0) {
                this.statsExperiencePage--;
                ModNetworking.sendToServer(new ModNetworking.LedgerRequestPayload(
                        r.getId(), this.statsExperiencePage));
                return true;
            }
            if (host.buttonContains(this.statsNextBtnRel, mouseX, mouseY)
                    && this.statsExperiencePage < pages - 1) {
                this.statsExperiencePage++;
                ModNetworking.sendToServer(new ModNetworking.LedgerRequestPayload(
                        r.getId(), this.statsExperiencePage));
                return true;
            }
        }

        if (!statsExperienceMode && statMax>0 && mouseX>=scrollbarX() && mouseX<scrollbarX()+SCROLLBAR_WIDTH) {
            UiScroll b=statsBar();
            if (b.contains(mouseY)) {
                statsGrab=mouseY>=b.y() && mouseY<b.y()+b.thumb()?b.grab(mouseY):b.thumb()/2;
                return drag(mouseY);
            }
        }
        return false;
    }

    private UiScroll statsBar() { return UiScroll.of(host.topPos()+statsRailTop,
            BOTTOM-statsRailTop,statsCapacity,statsCapacity+statMax,statScroll); }
    @Override boolean drag(double y) {
        if (statsGrab<0) return false;
        statScroll=statsBar().drag(y,statsGrab); return true;
    }
    @Override void release(){statsGrab=-1;}
    @Override
    boolean scroll(double mouseX, double mouseY, double scrollY) {
        if (story != null) {
            story.scroll(scrollY);
            return true;
        }
        if (statsExperienceMode) {
            experienceScroll = Mth.clamp(experienceScroll - (int) Math.signum(scrollY), 0, maxExperienceScroll);
            return true;
        }

        statScroll = Mth.clamp(statScroll - (int)Math.signum(scrollY),0,statMax);
        return statMax > 0;
    }

    @Override
    void tooltip(GuiGraphics gfx, int mouseX, int mouseY) {
        if (story == null && statsNameWidth > 0 && menu.getResident() != null) {
            int top = host.topPos() + TOP;
            if (host.panelY(mouseY) >= top && host.panelY(mouseY) < top + ResidentMenu.STATS_ROW_H
                    && host.panelX(mouseX) >= host.leftPos() + LEFT && host.panelX(mouseX) < host.leftPos() + LEFT + statsNameWidth) {
                gfx.renderTooltip(font, font.split(menu.getResident().getName(), Math.min(220, host.width - 40)),
                        mouseX, mouseY);
                return;
            }
        }
    }

}
