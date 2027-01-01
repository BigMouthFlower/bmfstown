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
import static com.bmf.bmfstown.client.ResidentJournalPaper.*;

/** Preference phrases and personality axes, measured and scrolled as a single document. */
final class ResidentPreferencesPage extends ResidentPage {
    ResidentPreferencesPage(ResidentScreen host) { super(host); }

    private static final int LINE = 12;

    private static final int HOBBY_VISIBLE_ROWS = 16;
    private static final int HOBBY_GUI_HEIGHT = ResidentMenu.PANEL_Y + HOBBY_VISIBLE_ROWS * ROW_H + 6;

    private int hobbyScroll = 0;
    private PersonalityAxis hoverAxis;
    private int hoverValue;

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
        return Math.min(width, contentRight - 2 - LEFT - AXIS_MIN_TRACK);
    }

    @Override int preferredHeight() { return 264; }

    @Override
    void labels(GuiGraphics gfx, int mouseX, int mouseY) {
        hoverAxis=null;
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
        host.drawFittedInfoText(gfx, I18n.get("gui.bmfstown.resident.tab.hobby"), LEFT, TOP, WIDTH, INK);

        rule(gfx, LEFT, TOP+12, WIDTH);
        int relTop = hobbyListTop();
        int relBottom = hobbyListBottom();
        int visibleH = relBottom - relTop;
        int contentH = hobbyContentHeight(lines.size());
        int max = Math.max(0, contentH - visibleH);
        this.hobbyScroll = Mth.clamp(this.hobbyScroll, 0, max);
        int scroll = this.hobbyScroll;

        int contentLeft = LEFT;
        int contentRight = hobbyContentRight(max > 0);

        int y = relTop - scroll;

        int boxH = Math.max(66, 8 + lines.size() * LINE);
        boolean art = lines.size() <= 4 && scroll==0;
        if(art) gfx.blit(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("bmfstown","textures/gui/ui_art/journal-preferences-notes.png"),0,0,0,0,480,264,480,264);
        else {
            int upper=Math.max(relTop,y+2), lower=Math.min(relBottom,y+boxH);
            if(lower>upper) {
                gfx.fill(LEFT,upper,RIGHT-3,lower,0x25ab8252);
                gfx.fill(LEFT,upper,LEFT+1,lower,0xffa6865d);
            }
        }

        int ty = y + 7;
        for (HobbyLine line : lines) {
            if (ty >= relTop && ty+font.lineHeight <= relBottom) {
                gfx.drawString(this.font, line.text(), contentLeft+5, ty, line.color(), false);
            }
            ty += LINE;
        }
        y += boxH + 4;

        // ---- 2. 性格轴坐标条 ----
        if (y >= relTop && y + font.lineHeight <= relBottom) gfx.drawString(this.font, I18n.get("gui.bmfstown.resident.stat.personality"),
                contentLeft, y, INK, false);
        y += LINE;
        int[] axes = p.axes();
        PersonalityAxis hovered = null;
        int hoveredValue = 0;
        int labelWidth = axisLabelWidth(contentRight);
        for (PersonalityAxis axis : PersonalityAxis.activeAxes()) {
            int hit = y >= relTop && y + AXIS_ROW_H <= relBottom ? drawAxisRow(gfx, axis, axes, y, labelWidth, contentRight, mouseX, mouseY) : -1;
            if (hit >= 0) {
                hovered = axis;
                hoveredValue = hit;
            }
            y += AXIS_ROW_H;
        }

        if (max > 0) rail(gfx, scrollbarX() - host.leftPos(),relTop,relBottom,
                UiScroll.of(relTop, visibleH, visibleH, contentH, scroll));

        // 悬停提示放剪刀区外画：tooltip 会被 enableScissor 裁掉（血泪规律）。
        // 用 renderScreenTooltip：屏幕绝对坐标 + 正确的右缘保护。
        hoverAxis=hovered; hoverValue=hoveredValue;
    }

    @Override void tooltip(GuiGraphics gfx,int mouseX,int mouseY) {
        if (hoverAxis==null) return;
        gfx.renderComponentTooltip(font,List.of(
                Component.translatable(hoverAxis.displayName()).append(" " + hoverValue),
                Component.translatable(hoverAxis.poleKey(false)).withStyle(ChatFormatting.GRAY)
                        .append(" ⇄ ").append(Component.translatable(hoverAxis.poleKey(true)).withStyle(ChatFormatting.GRAY)),
                Component.translatable(hoverAxis.descKey()).withStyle(ChatFormatting.GRAY)),mouseX,mouseY);
    }

    private int drawAxisRow(GuiGraphics gfx, PersonalityAxis axis, int[] axes,
                            int rowTop, int labelWidth, int contentRight, int mouseX, int mouseY) {
        int v = axes == null || axes.length != PersonalityAxis.COUNT
                ? PersonalityAxis.NEUTRAL
                : Mth.clamp(axes[axis.ordinal()], 0, 100);
        // 绘制用相对坐标（画笔在面板原点）；鼠标命中判定用绝对坐标
        int poleW = 56;
        int x0 = LEFT + poleW, x1 = contentRight - poleW;
        host.drawFittedInfoText(gfx, I18n.get(axis.poleKey(false)), LEFT,rowTop+2,poleW-3,INK);
        host.drawFittedInfoText(gfx, I18n.get(axis.poleKey(true)), x1+4,rowTop+2,poleW-4,INK);
        int trackW = x1 - x0;
        int trackY = rowTop + 4;
        // 深槽、40–60 中性带和中心刻度始终位于同一把标尺上。
        gfx.fill(x0-1,trackY-1,x1+1,trackY+5,0xffb5a17b);
        int nL = x0 + trackW * 2 / 5;
        int nR = x0 + trackW * 3 / 5;
        gfx.fill(nL, trackY, nR, trackY + 4, 0xffd3c6a3);
        gfx.fill(x0 + trackW / 2, trackY, x0 + trackW / 2 + 1, trackY + 4, 0xff705d48);
        int px = x0 + (int) Math.round(v / 100.0D * (trackW - 2));
        gfx.fill(px - 1, rowTop + 1, px + 3, rowTop + 11, 0xff4e4e38);
        gfx.fill(px, rowTop + 2, px + 2, rowTop + 10, 0xff6c805d);

        // 悬停判定：数值 + 两极方向 + 轴侧写由调用方渲染（档位标签依旧不显示）
        boolean hovered = mouseX >= host.leftPos() + LEFT && mouseX < host.leftPos() + contentRight
                && mouseY >= host.topPos() + rowTop && mouseY < host.topPos() + rowTop + AXIS_ROW_H;
        return hovered && mouseY >= host.topPos() + hobbyListTop() && mouseY < host.topPos() + hobbyListBottom()
                ? v : -1;
    }

    /** 喜好页滚动区顶（相对面板；名字行固定在其上方，不滚）。 */
    private int hobbyListTop() {
        return TOP + 24;
    }

    /** 喜好页滚动区底（相对面板）。 */
    private int hobbyListBottom() {
        return BOTTOM;
    }

    /** 喜好内容右缘（相对面板；滚动条贴在其右侧的缝里）。 */
    private int hobbyContentRight(boolean scrolling) {
        return RIGHT - (scrolling ? 2 : 0);
    }

    /** 喜好页内容总高（px）：段落框 + 间隔 + "性格"标题行 + 可见性格轴。 */
    private int hobbyContentHeight(int lines) {
        return 2 + Math.max(66,8+lines*LINE) + 4+LINE+PersonalityAxis.activeAxes().size()*AXIS_ROW_H+2;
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
        if (!synced && rows.isEmpty() && !host.showLoading()) return List.of();
        int[] axes = synced ? snapshot.axes() : null;
        int width = hobbyContentRight(false) - LEFT - 10;
        var language = net.minecraft.locale.Language.getInstance();
        if (lastPreferencesSynced == synced && language == lastPreferenceLanguage
                && width == lastPreferenceWidth && rows.equals(lastPreferenceViews)
                && java.util.Arrays.equals(axes, lastPreferenceAxes)) return cachedPreferenceLines;
        // 先按完整宽度换行；内容溢出才为滚动条让位。两次测量均只在缓存失效时进行。
        List<String> summary = PersonalitySummary.keys(axes);
        List<HobbyLine> lines = wrapPreferences(rows, synced, width, summary);
        if (hobbyContentHeight(lines.size()) > hobbyListBottom() - hobbyListTop()) {
            lines = wrapPreferences(rows, synced, hobbyContentRight(true) - LEFT - 10, summary);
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
            addHobbyLine(lines, Component.translatable(phrase), width, INK);
        }
        String key = "gui.bmfstown.resident.preference.";
        if (rows.isEmpty()) {
            addHobbyLine(lines, Component.translatable(key + (synced ? "empty" : "syncing")), width, MUTED);
        } else {
            for (var phrase : PreferenceSentences.describe(rows)) {
                int color = phrase.liked() ? GREEN : RED;
                addHobbyLine(lines, phrase.text(), width, color);
            }
        }
        return lines;
    }

    private void addHobbyLine(List<HobbyLine> lines, Component text, int width, int color) {
        for (var part : this.font.split(text, width)) lines.add(new HobbyLine(part, color));
    }

    private int grab=-1;
    private UiScroll prefBar(){
        int top=hobbyListTop(), visible=hobbyListBottom()-top;
        var resident=menu.getResident();
        int total=resident==null?0:hobbyContentHeight(preferenceLines(resident.getArchive()).size());
        return UiScroll.of(host.topPos()+top,visible,visible,total,hobbyScroll);
    }
    @Override boolean click(double x,double y) {
        if (x<scrollbarX()||x>=scrollbarX()+SCROLLBAR_WIDTH||!prefBar().contains(y)) return false;
        var b=prefBar();
        grab=y>=b.y()&&y<b.y()+b.thumb()?b.grab(y):b.thumb()/2;
        return drag(y);
    }
    @Override boolean drag(double y){ if(grab<0)return false; hobbyScroll=prefBar().drag(y,grab);return true; }
    @Override void release(){grab=-1;}

    @Override
    boolean scroll(double mouseX, double mouseY, double scrollY) {
        // 喜好页整页滚（喜好段落 + 性格轴）
        Resident r = this.menu.getResident();
        int visible = hobbyListBottom() - hobbyListTop();
        int max = r == null ? 0
                : Math.max(0, hobbyContentHeight(preferenceLines(r.getArchive()).size()) - visible);
        this.hobbyScroll = Mth.clamp(this.hobbyScroll - (int) Math.signum(scrollY) * LINE, 0, max);
        return true;
    }

}
