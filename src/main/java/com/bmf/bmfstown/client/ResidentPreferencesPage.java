package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiScroll;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.PreferenceView;
import com.bmf.bmfstown.entity.domain.ResidentSnapshot;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.entity.profile.PersonalitySummary;
import com.bmf.bmfstown.menu.ResidentMenu;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import static com.bmf.bmfstown.client.ui.UiTheme.CHARCOAL;
import static com.bmf.bmfstown.client.ui.UiTheme.INVENTORY;

/** Preference phrases and personality axes, measured and scrolled as a single document. */
final class ResidentPreferencesPage extends ResidentPage {
    ResidentPreferencesPage(ResidentScreen host) { super(host); }

    private static final int LINE = 12;

    private static final int HOBBY_VISIBLE_ROWS = 16;
    private static final int HOBBY_GUI_HEIGHT = ResidentMenu.PANEL_Y + HOBBY_VISIBLE_ROWS * ROW_H + 6;

    private int hobbyScroll = 0;

    /** 性格轴坐标条一行的高度（px）。 */
    private static final int AXIS_ROW_H = 12;

    /** 中文默认沿用原列宽，长译名让标尺整列后移，至少留 64 像素给读数。 */
    private static final int AXIS_NAME_W = 52;
    private static final int AXIS_GAP = 5;
    private static final int AXIS_MIN_TRACK = 64;

    private int axisLabelWidth(int contentRight) {
        int width = AXIS_NAME_W;
        for (PersonalityAxis axis : PersonalityAxis.activeAxes()) {
            width = Math.max(width, font.width(I18n.get(axis.displayName())) + AXIS_GAP);
        }
        return Math.min(width, contentRight - 2 - TEXT_PAD - AXIS_MIN_TRACK);
    }

    @Override int preferredHeight() { return HOBBY_GUI_HEIGHT; }

    @Override
    void labels(GuiGraphics gfx, int mouseX, int mouseY) {
        Resident resident = this.menu.getResident();
        if (resident == null) {
            return;
        }
        ResidentSnapshot p = resident.getArchive();
        List<HobbyLine> lines = preferenceLines(p);

        // 名字行固定在滚动区上方，不随内容滚。
        // 坐标口径（v0.14.1 修复"喜好页全空"）：renderLabels 的画笔已平移到
        // 面板原点——绘制一律用面板相对坐标；剪刀（GL 裁剪不吃画笔平移）
        // 与鼠标命中判定才用绝对坐标。之前混用绝对坐标，名字画歪、内容
        // 整体偏出裁剪区全被裁掉，面板看起来空空如也。
        host.drawFittedInfoText(gfx, resident.getName().getString(), TEXT_PAD, ResidentMenu.PANEL_Y + 2, imageWidth - 20, INVENTORY.title());

        int relTop = hobbyListTop();
        int relBottom = hobbyListBottom();
        int visibleH = relBottom - relTop;
        int contentH = hobbyContentHeight(lines.size());
        int max = Math.max(0, contentH - visibleH);
        this.hobbyScroll = Mth.clamp(this.hobbyScroll, 0, max);
        int scroll = this.hobbyScroll;

        int contentLeft = TEXT_PAD;
        int contentRight = hobbyContentRight(max > 0);

        gfx.enableScissor(host.leftPos() + Math.round(4 * host.panelScale()),
                host.topPos() + Math.round(relTop * host.panelScale()),
                host.leftPos() + Math.round(contentRight * host.panelScale()),
                host.topPos() + Math.round(relBottom * host.panelScale()));
        int y = relTop - scroll;

        int boxH = 8 + lines.size() * LINE;
        CHARCOAL.well(gfx, 5, y, contentRight - 5, boxH);
        int ty = y + 4;
        for (HobbyLine line : lines) {
            if (ty + LINE >= relTop && ty < relBottom) {
                gfx.drawString(this.font, line.text(), contentLeft, ty, line.color(), false);
            }
            ty += LINE;
        }
        y += boxH + 4;

        // ---- 2. 性格轴坐标条 ----
        gfx.drawString(this.font, I18n.get("gui.bmfstown.resident.stat.personality"),
                contentLeft, y, INVENTORY.title(), false);
        y += LINE;
        int[] axes = p.axes();
        PersonalityAxis hovered = null;
        int hoveredValue = 0;
        int labelWidth = axisLabelWidth(contentRight);
        for (PersonalityAxis axis : PersonalityAxis.activeAxes()) {
            int hit = drawAxisRow(gfx, axis, axes, y, labelWidth, contentRight, mouseX, mouseY);
            if (hit >= 0) {
                hovered = axis;
                hoveredValue = hit;
            }
            y += AXIS_ROW_H;
        }
        gfx.disableScissor();
        if (max > 0) CHARCOAL.scroll(gfx, scrollbarX() - host.leftPos(), SCROLLBAR_WIDTH,
                UiScroll.of(relTop, visibleH, visibleH, contentH, scroll));

        // 悬停提示放剪刀区外画：tooltip 会被 enableScissor 裁掉（血泪规律）。
        // 用 renderScreenTooltip：屏幕绝对坐标 + 正确的右缘保护。
        if (hovered != null) {
            host.renderScreenTooltip(gfx, List.of(
                    Component.translatable(hovered.displayName()).append(" " + hoveredValue),
                    Component.translatable(hovered.poleKey(false)).withStyle(ChatFormatting.GRAY)
                            .append(" ⇄ ").append(Component.translatable(hovered.poleKey(true))
                                    .withStyle(ChatFormatting.GRAY)),
                    Component.translatable(hovered.descKey()).withStyle(ChatFormatting.GRAY)),
                    mouseX, mouseY);
        }
    }

    private int drawAxisRow(GuiGraphics gfx, PersonalityAxis axis, int[] axes,
                            int rowTop, int labelWidth, int contentRight, int mouseX, int mouseY) {
        int v = axes == null || axes.length != PersonalityAxis.COUNT
                ? PersonalityAxis.NEUTRAL
                : Mth.clamp(axes[axis.ordinal()], 0, 100);
        // 绘制用相对坐标（画笔在面板原点）；鼠标命中判定用绝对坐标
        host.drawFittedInfoText(gfx, I18n.get(axis.displayName()),
                TEXT_PAD, rowTop + 2, labelWidth - AXIS_GAP, INVENTORY.ink());

        int x0 = TEXT_PAD + labelWidth;
        int x1 = contentRight - 2;
        int trackW = x1 - x0;
        int trackY = rowTop + 4;
        // 深槽、40–60 中性带和中心刻度始终位于同一把标尺上。
        CHARCOAL.well(gfx, x0 - 1, trackY - 1, trackW + 2, 6);
        int nL = x0 + trackW * 2 / 5;
        int nR = x0 + trackW * 3 / 5;
        gfx.fill(nL, trackY, nR, trackY + 4, CHARCOAL.edge());
        gfx.fill(x0 + trackW / 2, trackY, x0 + trackW / 2 + 1, trackY + 4, CHARCOAL.muted());
        int px = x0 + (int) Math.round(v / 100.0D * (trackW - 2));
        gfx.fill(px - 1, rowTop + 1, px + 3, rowTop + 11, INVENTORY.ink());
        gfx.fill(px, rowTop + 2, px + 2, rowTop + 10, CHARCOAL.knowledge());

        // 悬停判定：数值 + 两极方向 + 轴侧写由调用方渲染（档位标签依旧不显示）
        boolean hovered = mouseX >= host.leftPos() + TEXT_PAD && mouseX < host.leftPos() + x1
                && mouseY >= host.topPos() + rowTop && mouseY < host.topPos() + rowTop + AXIS_ROW_H;
        return hovered && mouseY >= host.topPos() + hobbyListTop() && mouseY < host.topPos() + hobbyListBottom()
                ? v : -1;
    }

    /** 喜好页滚动区顶（相对面板；名字行固定在其上方，不滚）。 */
    private int hobbyListTop() {
        return ResidentMenu.PANEL_Y + LINE + 2;
    }

    /** 喜好页滚动区底（相对面板）。 */
    private int hobbyListBottom() {
        return ResidentMenu.PANEL_Y + HOBBY_VISIBLE_ROWS * ROW_H + 2;
    }

    /** 喜好内容右缘（相对面板；滚动条贴在其右侧的缝里）。 */
    private int hobbyContentRight(boolean scrolling) {
        return imageWidth - (scrolling ? 12 : 5);
    }

    /** 喜好页内容总高（px）：段落框 + 间隔 + "性格"标题行 + 可见性格轴。 */
    private int hobbyContentHeight(int lines) {
        return 2 + 8 + lines * LINE + 4 + LINE + PersonalityAxis.activeAxes().size() * AXIS_ROW_H + 2;
    }

    private record HobbyLine(FormattedCharSequence text, int color) {}
    private List<PreferenceView> lastPreferenceViews;
    private int[] lastPreferenceAxes;
    private boolean lastPreferencesSynced;
    private net.minecraft.locale.Language lastPreferenceLanguage;
    private int lastPreferenceWidth = -1;
    private List<HobbyLine> cachedPreferenceLines = List.of();

    private List<HobbyLine> preferenceLines(ResidentSnapshot snapshot) {
        List<PreferenceView> rows = snapshot.preferenceViews();
        boolean synced = snapshot.hasPreferenceViews();
        int[] axes = synced ? snapshot.axes() : null;
        int width = hobbyContentRight(false) - TEXT_PAD - 5;
        var language = net.minecraft.locale.Language.getInstance();
        if (lastPreferencesSynced == synced && language == lastPreferenceLanguage
                && width == lastPreferenceWidth && rows.equals(lastPreferenceViews)
                && java.util.Arrays.equals(axes, lastPreferenceAxes)) return cachedPreferenceLines;
        // 先按完整宽度换行；内容溢出才为滚动条让位。两次测量均只在缓存失效时进行。
        List<String> summary = PersonalitySummary.keys(axes);
        List<HobbyLine> lines = wrapPreferences(rows, synced, width, summary);
        if (hobbyContentHeight(lines.size()) > hobbyListBottom() - hobbyListTop()) {
            lines = wrapPreferences(rows, synced, hobbyContentRight(true) - TEXT_PAD - 5, summary);
        }
        lastPreferenceLanguage = language;
        lastPreferencesSynced = synced;
        lastPreferenceWidth = width;
        lastPreferenceViews = rows;
        lastPreferenceAxes = axes;
        cachedPreferenceLines = List.copyOf(lines);
        return cachedPreferenceLines;
    }

    private List<HobbyLine> wrapPreferences(List<PreferenceView> rows, boolean synced, int width, List<String> summary) {
        List<HobbyLine> lines = new ArrayList<>();
        for (String phrase : summary) {
            addHobbyLine(lines, Component.translatable(phrase), width, CHARCOAL.ink());
        }
        String key = "gui.bmfstown.resident.preference.";
        if (rows.isEmpty()) {
            addHobbyLine(lines, Component.translatable(key + (synced ? "empty" : "syncing")), width, CHARCOAL.muted());
        } else {
            for (var phrase : PreferenceSentences.describe(rows)) {
                int color = phrase.masked() ? 0xE1ADF4 : phrase.liked() ? CHARCOAL.positive() : CHARCOAL.negative();
                addHobbyLine(lines, phrase.text(), width, color);
            }
        }
        return lines;
    }

    private void addHobbyLine(List<HobbyLine> lines, Component text, int width, int color) {
        for (var part : this.font.split(text, width)) lines.add(new HobbyLine(part, color));
    }

    @Override
    boolean scroll(double mouseX, double mouseY, double scrollY) {
        // 喜好页整页滚（喜好段落 + 性格轴）
        Resident r = this.menu.getResident();
        int visible = hobbyListBottom() - hobbyListTop();
        int max = r == null ? 0
                : Math.max(0, hobbyContentHeight(preferenceLines(r.getArchive()).size()) - visible);
        this.hobbyScroll = Mth.clamp(this.hobbyScroll - (int) Math.signum(scrollY), 0, max);
        return true;
    }

}
