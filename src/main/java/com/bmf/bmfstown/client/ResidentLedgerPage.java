package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiSounds;
import com.bmf.bmfstown.menu.ResidentJournalGeometry;
import com.bmf.bmfstown.client.ui.UiScroll;
import static com.bmf.bmfstown.client.ResidentJournalPaper.*;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.network.ModNetworking;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.util.Mth;

/** Biography, personal stories and paginated event history. Preserve the underlying reading position. */
final class ResidentLedgerPage extends ResidentPage {
    ResidentLedgerPage(ResidentScreen host) { super(host); }

    private static final int ROW_HEIGHT = ResidentJournalGeometry.LEDGER_ROW_HEIGHT;
    private StoryPanel story;
    private int[] storyButton;
    StoryPanel storyPanel() { return story; }

    @Override int preferredHeight() { return 264; }

    @Override
    void enter() {
        if (menu.getResident() == null) return;
        // An early tab click can share the in-flight request made when the book opened.
        if (host.currentLedger(menu.getResident()) != null || host.showLoading())
            ModNetworking.sendToServer(new ModNetworking.LedgerRequestPayload(menu.getResident().getId()));
    }

    @Override public void resize() {
        storyButton = null;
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
        return false;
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
        String heading=I18n.get("gui.bmfstown.resident.tab.stats");
        gfx.drawString(font,heading,left,rowY,INK,false);
        rule(gfx,left+font.width(heading)+4,rowY+4,Math.max(0,right-left-font.width(heading)-4));
        storyButton = null;
        if (StoryPanel.supported()) {
            String title = I18n.get("story.bmfstown.open");
            int w = Math.max(84,font.width(title)+12);
            storyButton = new int[]{right-w,BOTTOM-16,w,16};
            com.bmf.bmfstown.client.ui.JournalArt.button(gfx,right-w,BOTTOM-16,w,16,
                    host.buttonContains(storyButton,mouseX,mouseY),true,"main");
            gfx.drawString(font,title,right-(w+font.width(title))/2,BOTTOM-12,0xfffdf3d4,false);
        }
        rowY += ROW_HEIGHT;

        ModNetworking.LedgerDataPayload ledger = host.currentLedger(resident);
        if (ledger == null) {
            statMax = 0;
            if (host.showLoading()) gfx.drawString(this.font, I18n.get("gui.bmfstown.resident.stats.syncing"),
                    left, rowY, MUTED, false);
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

        // One divider between biography and counters, away from both text baselines.
        if (rowY > TOP + ROW_HEIGHT) {
            rule(gfx, left, rowY + 2, right - left);
            rowY += ResidentJournalGeometry.LEDGER_GROUP_GAP;
        }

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


        int capacity = ResidentJournalGeometry.ledgerCapacity(rowY, statsBottom());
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
            if ((shown & 1) == 0) gfx.fill(left-2, rowY, right+1, rowY+ROW_HEIGHT, 0x0d79552f);
            rowY = drawLedgerRow(gfx, left, right, rowY, label, Integer.toString(e.getValue()));
            shown++;
        }
        if (statMax>0) rail(gfx,scrollbarX()-host.leftPos(),statsRailTop,statsBottom(),
                UiScroll.of(statsRailTop, statsBottom()-statsRailTop, statsCapacity,entries.size(),statScroll));
    }

    private int statsBottom() {
        return storyButton == null ? BOTTOM : BOTTOM - ResidentJournalGeometry.LEDGER_FOOTER;
    }

    private int drawLedgerRow(GuiGraphics gfx, int left, int right, int rowY, String label, String value) {
        int split = Math.max(left + 44, right - font.width(value));
        int textY = rowY + (ROW_HEIGHT - font.lineHeight) / 2;
        host.drawFittedInfoText(gfx, label, left, textY, split - left - 4, MUTED);
        host.drawFittedInfoText(gfx, value, split, textY, right - split, INK);
        return rowY + ROW_HEIGHT;
    }

    private int statScroll, statMax, statsRailTop, statsCapacity, statsGrab=-1;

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
            UiSounds.click();
            story = new StoryPanel(r.getId(), false);
            return true;
        }
        if (statMax>0 && mouseX>=scrollbarX() && mouseX<scrollbarX()+SCROLLBAR_WIDTH) {
            UiScroll b=statsBar();
            if (b.contains(mouseY)) {
                statsGrab=mouseY>=b.y() && mouseY<b.y()+b.thumb()?b.grab(mouseY):b.thumb()/2;
                return drag(mouseY);
            }
        }
        return false;
    }

    private UiScroll statsBar() { return UiScroll.of(host.topPos()+statsRailTop,
            statsBottom()-statsRailTop,statsCapacity,statsCapacity+statMax,statScroll); }
    @Override boolean drag(double y) {
        if (story!=null) return story.drag(y-host.topPos());
        if (statsGrab<0) return false;
        statScroll=statsBar().drag(y,statsGrab); return true;
    }
    @Override void release(){statsGrab=-1;if(story!=null)story.release();}
    @Override
    boolean scroll(double mouseX, double mouseY, double scrollY) {
        if (story != null) {
            story.scroll(scrollY);
            return true;
        }
        statScroll = Mth.clamp(statScroll - (int)Math.signum(scrollY),0,statMax);
        return statMax > 0;
    }

}
