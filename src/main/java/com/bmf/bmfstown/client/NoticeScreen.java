package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.client.notice.ClientNotices;
import com.bmf.bmfstown.client.ui.TownIcons;
import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.client.ui.UiSounds;
import com.bmf.bmfstown.notice.NoticeCategory;
import com.bmf.bmfstown.notice.NoticeNode;
import com.bmf.bmfstown.notice.NoticeRecord;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 八格分信架通知屏（432×320 设计坐标）。所有数据来自只读同步快照；
 * 已读、全部已读和链接操作都交给服务端重验后下发。
 */
public final class NoticeScreen extends Screen implements UiNavigation.LocalCloseControl {
    private static final int W = 432, H = 320;
    private static final int LIST_X0 = 34, LIST_X1 = 398, LIST_Y0 = 95, LIST_Y1 = 275;
    private static final int VIEW_H = LIST_Y1 - LIST_Y0;
    private static final int TEXT_X = 58, TIME_RIGHT = 390;
    private static final int ROW_H = 15, LINE_H = 10;

    private static final ResourceLocation RACK = tex("rack.png");
    private static final ResourceLocation SLOT = tex("slot.png");
    private static final ResourceLocation HOVER = tex("hover.png");
    private static final ResourceLocation SELECTED = tex("selected.png");
    private static final ResourceLocation SEAL = tex("seal.png");
    private static final ResourceLocation BTN = tex("button.png");
    private static final ResourceLocation BTN_HOVER = tex("button_hover.png");
    private static final ResourceLocation BTN_ACTIVE = tex("button_active.png");
    private static final ResourceLocation NEW_BTN = tex("new.png");

    private static final int BODY = 0xFF4C3023;
    private static final int SUB = 0xFF805537;
    private static final int LINK = 0xFF4C3023;
    private static final int LINK_HOVER = 0xFF8A6A1F;
    private static final int GOLD = 0xFFB88A53;
    private static final int BAND = 0xFFEFDBAD;
    private static final int UNREAD = 0xFFB63920;

    // 跨屏返回恢复：筛选、首个可见记录 ID 与像素偏移。
    private static NoticeCategory restoreFilter;
    private static long restoreTopId;
    private static int restoreOffset;
    private static boolean restoreValid;

    private final Screen returnTo;
    private NoticeCategory filter;
    private boolean initialized;
    private boolean restorePending;

    private int scroll;
    private long anchorId;
    private int anchorOffset;
    private final Set<Long> pendingNew = new LinkedHashSet<>();
    private final Set<Long> knownIds = new LinkedHashSet<>();
    private long seenVersion = -1;

    private final List<RowLayout> rows = new ArrayList<>();
    private int contentHeight;
    private int clockW;
    private int textW;

    private boolean dragging;
    private int dragOffset;

    @Nullable
    private Component tooltipText;
    private int tooltipX, tooltipY;

    public NoticeScreen(@Nullable Screen returnTo) {
        super(Component.translatable("gui.bmfstown.notice.title"));
        this.returnTo = returnTo;
        if (restoreValid) {
            this.filter = restoreFilter;
            this.restorePending = true;
        }
    }

    private static ResourceLocation tex(String name) {
        return ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "textures/gui/notice/" + name);
    }

    public static void resetRestore() {
        restoreFilter = null;
        restoreTopId = 0;
        restoreOffset = 0;
        restoreValid = false;
    }

    @Nullable
    public Screen returnTo() {
        return returnTo;
    }

    public void saveRestore() {
        restoreFilter = filter;
        restoreTopId = 0;
        restoreOffset = 0;
        if (scroll > 0) {
            RowLayout top = topVisible();
            if (top != null) {
                restoreTopId = top.rec.id;
                restoreOffset = top.yTop - scroll;
            }
        }
        restoreValid = true;
    }

    private RowLayout topVisible() {
        for (RowLayout r : rows) {
            if (r.yTop + r.h > scroll) return r;
        }
        return null;
    }

    private int originX() { return (width - W) / 2; }
    private int originY() { return (height - H) / 2; }

    @Override
    protected void init() {
        if (!initialized) {
            initialized = true;
            if (!restorePending) {
                filter = null;
                scroll = 0;
            }
            ClientNotices.requestFull();
        }
        knownIds.clear();
        for (NoticeRecord r : ClientNotices.sorted(null)) knownIds.add(r.id);
        seenVersion = ClientNotices.version();
        rebuildLayout();
        if (restorePending) {
            restorePending = false;
            applyRestore();
        }
        clampScroll();
    }

    private void applyRestore() {
        pendingNew.clear();
        if (restoreTopId <= 0) {
            scroll = 0;
            return;
        }
        RowLayout hit = null;
        RowLayout neighbor = null;
        for (RowLayout r : rows) {
            if (r.rec.id == restoreTopId) { hit = r; break; }
            if (neighbor == null && r.rec.id < restoreTopId) neighbor = r;
        }
        if (hit != null) scroll = Math.max(0, hit.yTop - restoreOffset);
        else if (neighbor != null) scroll = Math.max(0, neighbor.yTop);
        else scroll = Math.max(0, contentHeight - VIEW_H);
        clampScroll();
    }

    private void clampScroll() {
        int max = Math.max(0, contentHeight - VIEW_H);
        if (scroll > max) scroll = max;
        if (scroll < 0) scroll = 0;
        if (scroll == 0) pendingNew.clear();
        else updateAnchor();
    }

    private void setScroll(int value) {
        int max = Math.max(0, contentHeight - VIEW_H);
        scroll = Mth.clamp(value, 0, max);
        if (scroll == 0) pendingNew.clear();
        updateAnchor();
    }

    private void updateAnchor() {
        if (scroll <= 0) {
            anchorId = 0;
            anchorOffset = 0;
            return;
        }
        RowLayout top = topVisible();
        if (top != null) {
            anchorId = top.rec.id;
            anchorOffset = top.yTop - scroll;
        }
    }

    private void syncData() {
        long v = ClientNotices.version();
        if (v == seenVersion) return;
        boolean hadLayout = seenVersion != -1;
        long oldAnchor = anchorId;
        int oldOffset = anchorOffset;
        if (hadLayout && scroll > 0) updateAnchor();
        oldAnchor = anchorId;
        oldOffset = anchorOffset;

        Set<Long> all = new LinkedHashSet<>();
        for (NoticeRecord r : ClientNotices.sorted(null)) {
            all.add(r.id);
            if (hadLayout && !knownIds.contains(r.id) && (filter == null || r.category == filter)) {
                if (scroll > 0) pendingNew.add(r.id);
            }
        }
        knownIds.clear();
        knownIds.addAll(all);
        seenVersion = v;
        rebuildLayout();
        if (hadLayout && scroll > 0 && oldAnchor > 0) {
            RowLayout hit = null;
            RowLayout neighbor = null;
            for (RowLayout r : rows) {
                if (r.rec.id == oldAnchor) { hit = r; break; }
                if (neighbor == null && r.rec.id < oldAnchor) neighbor = r;
            }
            if (hit != null) scroll = Math.max(0, hit.yTop - oldOffset);
            else if (neighbor != null) scroll = Math.max(0, neighbor.yTop);
        }
        pendingNew.retainAll(all);
        clampScroll();
    }

    // ---------------- 排版 ----------------

    private record Seg(String text, int linkIdx, String hoverKey, boolean stale, String tooltip) {}

    private record Placed(String text, int x, int w, int linkIdx, String tooltip) {}

    private static final class RowLayout {
        final NoticeRecord rec;
        final int yTop;
        final int h;
        final String timeLabel;
        final List<List<Placed>> lines;

        RowLayout(NoticeRecord rec, int yTop, int h, String timeLabel, List<List<Placed>> lines) {
            this.rec = rec;
            this.yTop = yTop;
            this.h = h;
            this.timeLabel = timeLabel;
            this.lines = lines;
        }
    }

    private static String clockLabel(int clockMinutes) {
        int total = Math.floorMod(clockMinutes, 24 * 60);
        int hour = (6 + total / 60) % 24;
        int minute = total % 60;
        return String.format("%02d:%02d", hour, minute);
    }

    private void rebuildLayout() {
        rows.clear();
        List<NoticeRecord> list = ClientNotices.sorted(filter);
        clockW = font.width("00:00");
        for (NoticeRecord r : list) {
            clockW = Math.max(clockW, font.width(clockLabel(r.clockMinutes)));
        }
        textW = Math.max(48, TIME_RIGHT - clockW - TEXT_X);
        int y = 0;
        for (NoticeRecord r : list) {
            boolean stale = r.stale();
            List<Seg> segs = flatten(r.text, stale);
            List<List<Placed>> lines = wrap(segs, textW);
            int h = ROW_H + Math.max(0, lines.size() - 1) * LINE_H;
            rows.add(new RowLayout(r, y, h, clockLabel(r.clockMinutes), lines));
            y += h;
        }
        contentHeight = y;
        if (scroll > 0) {
            // 不改变阅读位置，只让夹取生效
            int max = Math.max(0, contentHeight - VIEW_H);
            if (scroll > max) scroll = max;
        }
        if (scroll == 0) pendingNew.clear();
    }

    private List<Seg> flatten(NoticeNode root, boolean stale) {
        List<Seg> out = new ArrayList<>();
        collect(root, out, new int[]{0}, stale);
        return out;
    }

    private void collect(NoticeNode node, List<Seg> out, int[] counter, boolean stale) {
        if (node == null) return;
        switch (node.kind()) {
            case TEXT -> {
                if (!node.text().isEmpty()) out.add(new Seg(node.text(), -1, "", false, ""));
            }
            case LINK -> {
                int idx = counter[0]++;
                String label = ClientNotices.linkLabel(node);
                String tip = ClientNotices.linkTooltip(node, stale);
                out.add(new Seg(label, idx, node.hoverKey(), stale, tip));
            }
            case SEQ -> {
                for (NoticeNode child : node.children()) collect(child, out, counter, stale);
            }
            case TRANS -> {
                List<NoticeNode> args = node.children();
                String[] tokens = new String[args.size()];
                Object[] fmtArgs = new Object[args.size()];
                for (int i = 0; i < args.size(); i++) {
                    tokens[i] = "\u0001" + i + "\u0002";
                    fmtArgs[i] = tokens[i];
                }
                String fmt;
                try {
                    fmt = I18n.get(node.key(), fmtArgs);
                } catch (RuntimeException e) {
                    fmt = node.key();
                    out.add(new Seg(fmt, -1, "", false, ""));
                    for (NoticeNode child : args) collect(child, out, counter, stale);
                    return;
                }
                int pos = 0;
                while (pos < fmt.length()) {
                    int bestIdx = -1;
                    int bestPos = Integer.MAX_VALUE;
                    for (int i = 0; i < tokens.length; i++) {
                        int at = fmt.indexOf(tokens[i], pos);
                        if (at >= pos && at < bestPos) {
                            bestPos = at;
                            bestIdx = i;
                        }
                    }
                    if (bestIdx < 0) {
                        out.add(new Seg(fmt.substring(pos), -1, "", false, ""));
                        break;
                    }
                    if (bestPos > pos) out.add(new Seg(fmt.substring(pos, bestPos), -1, "", false, ""));
                    collect(args.get(bestIdx), out, counter, stale);
                    pos = bestPos + tokens[bestIdx].length();
                }
            }
        }
    }

    private record Atom(int cp, String text, int w, int linkIdx, String tooltip) {}

    /** 英文单词内不在中间断行：允许在空格处回退；中文及过长单词仍逐字换行。 */
    private static boolean joinsWord(int cp) {
        return cp < 128 && (Character.isLetterOrDigit(cp) || cp == '\'' || cp == '-');
    }

    private List<List<Placed>> wrap(List<Seg> segs, int maxW) {
        List<Atom> atoms = new ArrayList<>();
        for (Seg seg : segs) {
            for (int cp : seg.text.codePoints().toArray()) {
                String ch = new String(Character.toChars(cp));
                atoms.add(new Atom(cp, ch, font.width(ch), seg.linkIdx, seg.tooltip));
            }
        }
        List<List<Atom>> rawLines = new ArrayList<>();
        List<Atom> line = new ArrayList<>();
        int x = 0;
        for (Atom a : atoms) {
            if (a.cp == '\n') {
                rawLines.add(line);
                line = new ArrayList<>();
                x = 0;
                continue;
            }
            if (x + a.w > maxW && x > 0 && !isClosingPunct(a.cp)) {
                if (joinsWord(a.cp)) {
                    int sp = -1;
                    for (int k = line.size() - 1; k >= 0; k--) {
                        if (line.get(k).cp == ' ') { sp = k; break; }
                    }
                    if (sp > 0) {
                        List<Atom> carry = new ArrayList<>(line.subList(sp + 1, line.size()));
                        int keptEnd = sp;
                        while (keptEnd > 0 && line.get(keptEnd - 1).cp == ' ') keptEnd--;
                        rawLines.add(new ArrayList<>(line.subList(0, keptEnd)));
                        line = new ArrayList<>();
                        x = 0;
                        for (Atom c : carry) {
                            line.add(c);
                            x += c.w;
                        }
                    }
                }
                if (x + a.w > maxW && x > 0) {
                    rawLines.add(line);
                    line = new ArrayList<>();
                    x = 0;
                    if (a.cp == ' ') continue;
                }
            }
            line.add(a);
            x += a.w;
        }
        if (!line.isEmpty() || rawLines.isEmpty()) rawLines.add(line);
        List<List<Placed>> out = new ArrayList<>(rawLines.size());
        for (List<Atom> raw : rawLines) {
            List<Placed> placed = new ArrayList<>();
            int px = 0;
            for (Atom a : raw) {
                if (!placed.isEmpty()) {
                    Placed last = placed.get(placed.size() - 1);
                    if (last.linkIdx == a.linkIdx && last.tooltip.equals(a.tooltip) && last.x + last.w == px) {
                        placed.set(placed.size() - 1,
                                new Placed(last.text + a.text, last.x, last.w + a.w, last.linkIdx, last.tooltip));
                        px += a.w;
                        continue;
                    }
                }
                placed.add(new Placed(a.text, px, a.w, a.linkIdx, a.tooltip));
                px += a.w;
            }
            out.add(placed);
        }
        return out;
    }

    private static boolean isClosingPunct(int cp) {
        return "，。、；：！？）》」』】…,.;:!?)".indexOf(cp) >= 0;
    }

    // ---------------- 绘制 ----------------

    @Override
    public void render(GuiGraphics g, int mx, int my, float delta) {
        syncData();
        g.fill(0, 0, width, height, 0xA0100B08);
        int ox = originX(), oy = originY();
        tooltipText = null;
        g.blit(RACK, ox, oy, 0, 0, W, H, W, H);

        // 八格分类
        NoticeCategory[] cats = NoticeCategory.values();
        for (int i = 0; i < cats.length; i++) {
            NoticeCategory c = cats[i];
            int X = 16 + 50 * i;
            boolean sel = filter == c;
            boolean hot = in(mx, my, ox + X, oy + 1, 50, 58);
            g.blit(sel ? SELECTED : hot ? HOVER : SLOT, ox + X, oy + 1, 0, 0, 50, 58, 50, 58);
            TownIcons.draw(g, TownIcons.notice(c.key()), ox + X + 17, oy + 39);
            if (ClientNotices.unreadIn(c) > 0) {
                g.blit(SEAL, ox + X + 29, oy + 27, 0, 0, 12, 13, 12, 13);
            }
            if (hot) {
                tooltipText = Component.translatable(c.titleKey())
                        .append(" · ")
                        .append(Component.translatable("notice.bmfstown.tab.unread", ClientNotices.unreadIn(c)));
                tooltipX = mx;
                tooltipY = my;
            }
        }

        // 顶栏按钮
        drawButton(g, "all", ox + 34, oy + 76, mx, my, filter == null, false);
        drawButton(g, "mark_all", ox + 334, oy + 76, mx, my, false, false);

        int pending = pendingNew.size();
        int newRight = pending > 0 ? 261 : 334;
        if (filter != null) {
            String label = I18n.get(filter.titleKey());
            int maxW = newRight - 4 - 106;
            String shown = label;
            if (font.width(shown) > maxW) {
                shown = font.plainSubstrByWidth(label, Math.max(0, maxW - font.width("…"))) + "…";
                tooltipText = Component.literal(label);
                tooltipX = mx;
                tooltipY = my;
            }
            g.drawString(font, shown, ox + 106, oy + 80, BODY, false);
        }
        if (pending > 0) {
            boolean hot = in(mx, my, ox + 171, oy + 76, 90, 16);
            g.blit(NEW_BTN, ox + 171, oy + 76, 0, 0, 90, 16, 90, 16);
            String label = Component.translatable("notice.bmfstown.new_count", pending).getString();
            String fit = font.width(label) <= 86 ? label : font.plainSubstrByWidth(label, 78) + "…";
            g.drawString(font, fit, ox + 171 + (90 - font.width(fit)) / 2, oy + 80, 0xFFFFFFFF, false);
        }

        // 上下横线
        g.fill(ox + 34, oy + 94, ox + 398, oy + 95, GOLD);
        g.fill(ox + 34, oy + 275, ox + 398, oy + 276, GOLD);

        // 列表
        g.enableScissor(ox + LIST_X0, oy + LIST_Y0, ox + LIST_X1, oy + LIST_Y1);
        for (int i = 0; i < rows.size(); i++) {
            RowLayout r = rows.get(i);
            int ry = oy + LIST_Y0 + r.yTop - scroll;
            if (ry + r.h <= oy + LIST_Y0 || ry >= oy + LIST_Y1) continue;
            if ((i & 1) == 0) g.fill(ox + LIST_X0, ry, ox + LIST_X1, ry + r.h, BAND);
            if (!r.rec.read()) g.fill(ox + 52, ry + 6, ox + 55, ry + 9, UNREAD);
            var icon = TownIcons.notice(r.rec.category.key());
            if (icon != null) g.blit(icon, ox + 36, ry, 14, 14, 0, 0, 16, 16, 16, 16);
            int baseColor = r.rec.read() ? SUB : BODY;
            for (int li = 0; li < r.lines.size(); li++) {
                int lineY = ry + 4 + li * LINE_H;
                for (Placed seg : r.lines.get(li)) {
                    int sx = ox + TEXT_X + seg.x;
                    boolean linkHot = seg.linkIdx >= 0 && in(mx, my, sx, lineY, seg.w, 10);
                    int color = seg.linkIdx >= 0
                            ? (linkHot && !r.rec.stale() ? LINK_HOVER : LINK)
                            : baseColor;
                    g.drawString(font, seg.text, sx, lineY, color, false);
                    if (linkHot) {
                        if (!r.rec.stale()) {
                            g.fill(sx, lineY + 9, sx + seg.w, lineY + 10, LINK_HOVER);
                            tooltipText = Component.literal(seg.tooltip);
                        } else {
                            tooltipText = Component.translatable("notice.bmfstown.hover.stale");
                        }
                        tooltipX = mx;
                        tooltipY = my;
                    }
                }
            }
            g.drawString(font, r.timeLabel, ox + TIME_RIGHT - font.width(r.timeLabel), ry + 4, SUB, false);
            if (tooltipText == null && in(mx, my, ox + LIST_X0, ry, LIST_X1 - LIST_X0 - 4, r.h)) {
                tooltipText = Component.translatable("notice.bmfstown.row.tooltip",
                        ClientNotices.component(r.rec.date), r.timeLabel);
                tooltipX = mx;
                tooltipY = my;
            }
        }
        g.disableScissor();

        // 滚动条
        int maxScroll = Math.max(0, contentHeight - VIEW_H);
        if (maxScroll > 0) {
            int barX = ox + LIST_X1 - 4;
            int barY = oy + LIST_Y0;
            int thumbH = Math.max(12, (int) Math.round((double) VIEW_H * VIEW_H / contentHeight));
            int thumbY = barY + (int) Math.round((double) (VIEW_H - thumbH) * scroll / maxScroll);
            g.fill(barX, barY, barX + 4, barY + VIEW_H, 0x33B88A53);
            g.fill(barX, thumbY, barX + 4, thumbY + thumbH, 0xCCB88A53);
        }

        // 页脚
        g.drawString(font, I18n.get("notice.bmfstown.footer.hint"), ox + 34, oy + 279, SUB, false);
        String backLabel = I18n.get("gui.back");
        int bw = font.width(backLabel);
        boolean backHot = in(mx, my, ox + 398 - bw - 4, oy + 277, bw + 8, 12);
        g.drawString(font, backLabel, ox + 398 - bw, oy + 279, backHot ? LINK_HOVER : SUB, false);
        if (backHot) g.fill(ox + 398 - bw, oy + 287, ox + 398, oy + 288, LINK_HOVER);

        if (tooltipText != null) g.renderTooltip(font, tooltipText, tooltipX, tooltipY);
    }

    private void drawButton(GuiGraphics g, String key, int x, int y, int mx, int my, boolean active, boolean dummy) {
        boolean hot = in(mx, my, x, y, 64, 16);
        g.blit(active ? BTN_ACTIVE : hot ? BTN_HOVER : BTN, x, y, 0, 0, 64, 16, 64, 16);
        String label = I18n.get("notice.bmfstown.button." + key);
        String fit = font.width(label) <= 58 ? label : font.plainSubstrByWidth(label, 48) + "…";
        g.drawString(font, fit, x + (64 - font.width(fit)) / 2, y + 4, active ? 0xFFFFF3D6 : BODY, false);
        if (font.width(label) > 58 && hot) {
            tooltipText = Component.literal(label);
            tooltipX = mx;
            tooltipY = my;
        }
    }

    private static boolean in(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float delta) {
    }

    // ---------------- 交互 ----------------

    private void selectCategory(@Nullable NoticeCategory category) {
        if (filter == category) return;
        filter = category;
        scroll = 0;
        anchorId = 0;
        anchorOffset = 0;
        pendingNew.clear();
        rebuildLayout();
        clampScroll();
        saveRestore();
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        syncData();
        if (button != 0) {
            if (UiNavigation.inventoryMouse(minecraft, button)) {
                onClose();
                return true;
            }
            return super.mouseClicked(mx, my, button);
        }
        int ox = originX(), oy = originY();
        int gx = (int) Math.floor(mx - ox);
        int gy = (int) Math.floor(my - oy);
        if (gx < 0 || gy < 0 || gx >= W || gy >= H) return false;

        NoticeCategory[] cats = NoticeCategory.values();
        for (int i = 0; i < cats.length; i++) {
            int X = 16 + 50 * i;
            if (gx >= X && gx < X + 50 && gy >= 1 && gy < 59) {
                selectCategory(filter == cats[i] ? null : cats[i]);
                UiSounds.click();
                return true;
            }
        }
        if (gy >= 76 && gy < 92) {
            if (gx >= 34 && gx < 98) {
                if (filter != null) {
                    selectCategory(null);
                    UiSounds.click();
                }
                return true;
            }
            if (gx >= 334 && gx < 398) {
                ClientNotices.markAllRead();
                UiSounds.click();
                return true;
            }
            if (pendingNew.size() > 0 && gx >= 171 && gx < 261) {
                setScroll(0);
                UiSounds.click();
                return true;
            }
        }
        // 滚动条优先
        int maxScroll = Math.max(0, contentHeight - VIEW_H);
        if (maxScroll > 0 && gx >= LIST_X1 - 4 && gx < LIST_X1 && gy >= LIST_Y0 && gy < LIST_Y1) {
            int thumbH = Math.max(12, (int) Math.round((double) VIEW_H * VIEW_H / contentHeight));
            int thumbY = LIST_Y0 + (int) Math.round((double) (VIEW_H - thumbH) * scroll / maxScroll);
            dragging = true;
            dragOffset = gy >= thumbY && gy < thumbY + thumbH ? gy - thumbY : thumbH / 2;
            dragTo(my - oy);
            return true;
        }
        // 列表行与链接
        if (gx >= LIST_X0 && gx < LIST_X1 - 4 && gy >= LIST_Y0 && gy < LIST_Y1) {
            for (RowLayout r : rows) {
                int stateY = r.yTop - scroll;
                int ry = LIST_Y0 + stateY;
                if (gy < ry || gy >= ry + r.h) continue;
                for (int li = 0; li < r.lines.size(); li++) {
                    int lineY = ry + 4 + li * LINE_H;
                    if (gy < lineY || gy >= lineY + 10) continue;
                    for (Placed seg : r.lines.get(li)) {
                        if (seg.linkIdx < 0) continue;
                        int sx = ox + TEXT_X + seg.x;
                        if (mx >= sx && mx < sx + seg.w) {
                            if (r.rec.stale()) {
                                minecraft.gui.setOverlayMessage(
                                        Component.translatable("notice.bmfstown.action.stale"), false);
                            } else {
                                ClientNotices.activate(r.rec.id, seg.linkIdx);
                                UiSounds.click();
                            }
                            return true;
                        }
                    }
                }
                ClientNotices.markRead(r.rec);
                UiSounds.click();
                return true;
            }
        }
        // 页脚返回
        String backLabel = I18n.get("gui.back");
        int bw = font.width(backLabel);
        if (gx >= 398 - bw - 4 && gx < 398 && gy >= 277 && gy < 289) {
            onClose();
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (dragging) {
            dragTo(my - originY());
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (dragging) {
            dragging = false;
            return true;
        }
        return super.mouseReleased(mx, my, button);
    }

    private void dragTo(double localY) {
        int maxScroll = Math.max(0, contentHeight - VIEW_H);
        if (maxScroll <= 0) return;
        int thumbH = Math.max(12, (int) Math.round((double) VIEW_H * VIEW_H / contentHeight));
        double track = Math.max(1, VIEW_H - thumbH);
        double thumbY = Mth.clamp(localY - LIST_Y0 - dragOffset, 0, track);
        setScroll((int) Math.round(thumbY * maxScroll / track));
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double dx, double dy) {
        int ox = originX(), oy = originY();
        if (mx >= ox + LIST_X0 && mx < ox + LIST_X1 && my >= oy + LIST_Y0 && my < oy + LIST_Y1) {
            setScroll(scroll - (int) Math.round(dy * 30));
            return true;
        }
        return super.mouseScrolled(mx, my, dx, dy);
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            onClose();
            return true;
        }
        if (key == GLFW.GLFW_KEY_UP) { setScroll(scroll - ROW_H); return true; }
        if (key == GLFW.GLFW_KEY_DOWN) { setScroll(scroll + ROW_H); return true; }
        if (key == GLFW.GLFW_KEY_PAGE_UP) { setScroll(scroll - VIEW_H); return true; }
        if (key == GLFW.GLFW_KEY_PAGE_DOWN) { setScroll(scroll + VIEW_H); return true; }
        if (key == GLFW.GLFW_KEY_HOME) { setScroll(0); return true; }
        if (key == GLFW.GLFW_KEY_END) { setScroll(Math.max(0, contentHeight - VIEW_H)); return true; }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public void onClose() {
        saveRestore();
        UiNavigation.back(minecraft, returnTo);
    }

    @Override
    public void removed() {
        saveRestore();
        dragging = false;
        super.removed();
    }

    @Override
    public void tick() {
        syncData();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
