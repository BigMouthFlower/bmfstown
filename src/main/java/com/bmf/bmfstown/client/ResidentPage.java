package com.bmf.bmfstown.client;

import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.SkillTiers;
import com.bmf.bmfstown.menu.ResidentMenu;
import net.minecraft.client.Minecraft;
import com.bmf.bmfstown.client.ui.UiScroll;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/** Resident tabs use the same live container. Panel coordinates are logical pixels:
 * background and input are absolute, labels are drawn relative to the panel origin. */
abstract class ResidentPage {
    final ResidentScreen host;
    final ResidentMenu menu;
    final Minecraft minecraft;
    final Font font;
    static final int imageWidth = ResidentMenu.GUI_WIDTH;
    static final int ROW_H = ResidentMenu.STATS_ROW_H;
    static final int TEXT_PAD = 10;
    static final int SCROLLBAR_WIDTH = 4;

    ResidentPage(ResidentScreen host) {
        this.host = host;
        this.menu = host.getMenu();
        this.minecraft = Minecraft.getInstance();
        this.font = minecraft.font;
    }

    abstract int preferredHeight();
    void background(GuiGraphics gfx, int mouseX, int mouseY) {}
    abstract void labels(GuiGraphics gfx, int mouseX, int mouseY);
    boolean click(double mouseX, double mouseY) { return false; }
    boolean scroll(double mouseX, double mouseY, double amount) { return false; }
    boolean drag(double mouseY) { return false; }
    void release() {}
    void tooltip(GuiGraphics gfx, int mouseX, int mouseY) {}
    void enter() {}
    void leave() { release(); }
    void resize() { release(); }
    boolean modal() { return false; }
    boolean back() { return false; }

    final void drawScroll(GuiGraphics gfx, UiScroll bar) {
        com.bmf.bmfstown.client.ui.UiTheme.CHARCOAL.scroll(gfx, scrollbarX(), SCROLLBAR_WIDTH, bar);
    }

    final int scrollbarX() {
        return host.leftPos() + imageWidth - 5 - SCROLLBAR_WIDTH;
    }

    static String humanSpan(int days) {
        int yearDays = com.bmf.bmfstown.calendar.TownCalendar.DAYS_PER_YEAR;
        if (days < yearDays) {
            return I18n.get("gui.bmfstown.resident.span.days", days);
        }
        int years = days / yearDays;
        int rest = days % yearDays;
        return rest == 0
                ? I18n.get("gui.bmfstown.resident.span.years", years)
                : I18n.get("gui.bmfstown.resident.span.years_days", years, rest);
    }

    static Component foreignOriginText(String origin) {
        if ("bmfstown:wanderer".equals(origin)) return Component.translatable("town.bmfstown.foreign.wanderer");
        return origin.isEmpty() ? Component.translatable("gui.bmfstown.resident.foreign.unknown")
                : Component.translatable("town.bmfstown.foreign.faction", origin);
    }

    // Saturated but dark enough to read on inventory gray; the last tier keeps its hue cycle.
    private static final int[] TIER_COLORS = {
            0x353535, 0x384526, 0x176122, 0x0c506c, 0x303d96,
            0x612687, 0x864500, 0x972322, 0x8c1d58
    };

    final int tierColor(int tier) {
        if (tier >= SkillTiers.MAX_TIER) {
            float hue = (System.currentTimeMillis() % 2000L) / 2000.0F;
            return Mth.hsvToRgb(hue, 0.85F, 0.44F);
        }
        return TIER_COLORS[Math.clamp(tier, 0, TIER_COLORS.length - 1)];
    }
}
