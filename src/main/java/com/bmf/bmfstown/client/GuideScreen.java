package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.client.ui.UiTheme;
import com.bmf.bmfstown.client.ui.JournalArt;
import com.bmf.bmfstown.client.ui.UiScroll;
import com.bmf.bmfstown.town.GuideCatalog;
import com.bmf.bmfstown.town.GuideCollection;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

/** 新手指南：沿用城镇手册的书页样式，左侧分类、右侧条目或详情。 */
public class GuideScreen extends Screen implements ResidentReturn.Source, UiNavigation.LocalCloseControl, UiNavigation.ExitChain {
    private static final int INK = UiTheme.PAPER.ink();
    private static final int FAINT = UiTheme.PAPER.muted();
    private static final int SEPIA = 0xff744025;
    private static final int RED = 0xff922f1d;
    private static final int OCHRE = 0xff8a4b16;
    private static final int ROW = 12;
    private static final int CAT_ROW = 14;
    private static final int DETAIL_LINE = 11;
    private static final int LABEL_INSET = 3;
    private static final int LABEL_PAD = 3;
    private static final int UNREAD_GAP = 3;

    private enum Mark { LINK, ENTRY, SELECTED, BACK }

    private final Screen parent;
    private final ResidentReturn previous;
    private boolean directOpen;
    private boolean returnRequested;
    private HandbookPaper paper;
    private int left, right, col, top, body, foot;
    private final List<Consumer<GuiGraphics>> ink = new ArrayList<>();
    private final List<Note> notes = new ArrayList<>();
    private String selectedCategory = "basics";
    private String openEntry;
    private boolean collectionMode;
    private GuideCollection.Group selectedGroup;
    private String openCollectionEntry;
    private int collectionOffset;
    private int categoryOffset, entryOffset, groupOffset;
    private UiScroll leftBar, rightBar;
    private int draggingColumn, grab;

    private void track(boolean first, int y, int row, int count, int visible, int offset) {
        if (count <= visible) return;
        var bar = UiScroll.of(y, visible * row - 1, visible, count, offset);
        if (first) leftBar = bar; else rightBar = bar;
        int x = (first ? left : right) + col - 4;
        ink.add(g -> JournalArt.scroll(g, x, bar));
    }

    private int offset(boolean first) {
        if (openEntry != null || openCollectionEntry != null) return detailScroll;
        if (collectionMode) return first ? groupOffset : collectionOffset;
        return first ? categoryOffset : entryOffset;
    }

    private boolean moveColumn(boolean first, int target) {
        UiScroll bar = first ? leftBar : rightBar;
        if (bar == null) return false;
        int n = Mth.clamp(target, 0, bar.maximum());
        if (n == offset(first)) return true;
        if (openEntry != null || openCollectionEntry != null) detailScroll = n;
        else if (collectionMode) {
            if (first) groupOffset = n; else collectionOffset = n;
        } else if (first) categoryOffset = n;
        else entryOffset = n;
        rebuildWidgets();
        return true;
    }
    private List<String> detailLines = List.of();
    private List<Integer> detailLineColors = List.of();
    private int detailScroll;
    private String markedFor;

    private record Note(int x, int y, int width, String text) {}

    public GuideScreen() {
        this(null, null, null);
    }

    public GuideScreen(String entryId, Screen parent) {
        this(entryId, parent, null);
    }

    public GuideScreen(String entryId, Screen parent, ResidentReturn previous) {
        super(Component.translatable("gui.bmfstown.guide.title"));
        this.parent = parent;
        this.previous = previous;
        GuideCollection.Entry collected = GuideCollection.entry(entryId);
        if (collected != null && GuideCatalog.entry(entryId) == null) {
            collectionMode = true;
            selectedGroup = collected.group();
            openCollectionEntry = entryId;
        } else {
            this.openEntry = entryId;
        }
        this.directOpen = entryId != null;
    }

    @Override
    public ResidentReturn residentReturn() {
        return previous;
    }

    private static String tr(String key, Object... args) {
        return I18n.get(key, args);
    }

    @Override
    protected void init() {
        if (!GuideClient.synced()) GuideClient.requestSync();
        paper = HandbookPaper.fit(width, height);
        left = paper.left();
        right = paper.right();
        col = paper.column();
        top = paper.top();
        body = paper.body();
        foot = paper.foot();
        leftBar = rightBar = null;
        ink.clear();
        notes.clear();
        detailLines = List.of();
        detailLineColors = List.of();

        GuideCatalog.Entry entry = openEntry == null ? null : GuideCatalog.entry(openEntry);
        if (openEntry != null && (entry == null || !GuideClient.visible(entry))) {
            openEntry = null;
            directOpen = false;
            detailScroll = 0;
        }
        if (openCollectionEntry != null && GuideClient.synced()) {
            GuideCollection.Entry collected = GuideCollection.entry(openCollectionEntry);
            if (collected == null || !GuideClient.collectionVisible(collected)) {
                openCollectionEntry = null;
                directOpen = false;
                selectedGroup = null;
                detailScroll = 0;
                detailLines = List.of();
                detailLineColors = List.of();
            }
        }

        closeControl();
        if (!GuideClient.synced()) {
            text(left, top + 4, col, tr("gui.bmfstown.guide.title"), INK);
            text(left, body, col, tr("gui.bmfstown.guide.loading"), FAINT);
            return;
        }
        if (collectionMode && selectedGroup == null) selectedGroup = firstUnlockedGroup();
        if (collectionMode) collection();
        else if (openEntry == null) catalog();
        else detail(entry);
    }

    private void closeControl() {
        boolean returns = parent != null || previous != null || collectionMode || (openEntry != null && !directOpen);
        String label = I18n.get(returns ? "gui.back" : "mason.bmfstown.decoration.close");
        button(paper.curlX(false) + HandbookPaper.CURL_WIDTH + 3, paper.foot() + 8,
                Math.min(col - 17, Math.max(44, font.width(label) + 12)), 14,
                label, Mark.BACK, this::onClose);
    }

    private void closeScreen() {
        if (previous != null) {
            requestReturn();
            return;
        }
        GuideClient.screenClosed();
        if (parent != null) UiNavigation.back(minecraft, parent);
        else UiNavigation.back(minecraft, null);
    }

    /** 整链退出或会话失效：作废在途票据，迟到应答不能重开。逐层返回不走这里。 */
    @Override public void exitAll() { exitToGame(); }

    private void exitToGame() {
        GuideClient.screenClosed();
        if (previous != null) ResidentReturn.abandon(this);
        if (parent != null) UiNavigation.closeAll(parent); else UiNavigation.back(minecraft, null);
    }

    /** 详情返回：按原页签权限请求服务端重开镇民容器；等待期间不接受重复申请。 */
    private void requestReturn() {
        if (previous == null) {
            closeScreen();
            return;
        }
        if (returnRequested) return;
        returnRequested = true;
        previous.reopen(this);
    }

    private void catalog() {
        String collectionLabel = tr("gui.bmfstown.guide.collection");
        int collectionWidth = font.width(collectionLabel) + LABEL_INSET + LABEL_PAD
                + UNREAD_GAP + font.width("!");
        InkButton collectionButton = button(left + col - collectionWidth, top, collectionWidth, 16,
                collectionLabel, Mark.ENTRY, this::openCollection);
        collectionButton.setUnread(GuideClient.anyCollectionUnread());
        text(left, top + 4, col - collectionWidth - 4, tr("gui.bmfstown.guide.title"), INK);
        text(left, body, col, tr("gui.bmfstown.guide.categories"), SEPIA);
        int y = body + 15;
        int categoryRows = catalogRows(y, CAT_ROW);
        int categoryOffsets = positions(GuideCatalog.CATEGORIES.size(), categoryRows);
        categoryOffset = Mth.clamp(categoryOffset, 0, categoryOffsets - 1);
        for (GuideCatalog.Category category : slice(GuideCatalog.CATEGORIES, categoryOffset, categoryRows)) {
            boolean selected = category.id().equals(selectedCategory);
            InkButton row = button(left, y, col - 5, CAT_ROW, tr(category.titleKey()),
                    selected ? Mark.SELECTED : Mark.ENTRY, () -> {
                        selectedCategory = category.id();
                        entryOffset = 0;
                        rebuildWidgets();
                    });
            row.setUnread(GuideClient.categoryUnread(category.id()));
            y += CAT_ROW + 1;
        }

        track(true, body + 15, CAT_ROW + 1, GuideCatalog.CATEGORIES.size(), categoryRows, categoryOffset);
        GuideCatalog.Category current = GuideCatalog.category(selectedCategory);
        if (current == null) {
            current = GuideCatalog.CATEGORIES.get(0);
            selectedCategory = current.id();
        }
        text(right, body, col, tr(current.titleKey()), SEPIA);
        int lineY = body + 14;
        for (String line : wrap(tr(current.bodyKey()), col - 6)) {
            if (lineY > body + 28) break;
            int at = lineY;
            ink.add(g -> g.drawString(font, line, right, at, FAINT, false));
            lineY += 10;
        }
        int listY = body + 35;
        List<GuideCatalog.Entry> visible = GuideCatalog.entriesOf(current.id()).stream().filter(GuideClient::visible).toList();
        int rows = catalogRows(listY, ROW), entryOffsets = positions(visible.size(), rows);
        entryOffset = Mth.clamp(entryOffset, 0, entryOffsets - 1);
        for (GuideCatalog.Entry entry : slice(visible, entryOffset, rows)) {
            InkButton row = button(right, listY, col - 5, ROW, tr(entry.titleKey()), Mark.ENTRY, () -> {
                openEntry = entry.id();
                detailScroll = 0;
                rebuildWidgets();
            });
            row.setUnread(GuideClient.unread(entry));
            listY += ROW + 1;
        }
        track(false, body + 35, ROW + 1, visible.size(), rows, entryOffset);
    }

    private int catalogRows(int start, int rowHeight) {
        return Math.max(1, (foot - 3 - start) / (rowHeight + 1));
    }

    private static int positions(int count, int rows) {
        return Math.max(1, count - rows + 1);
    }

    private static <T> List<T> slice(List<T> items, int offset, int rows) {
        int from = Math.min(items.size(), offset);
        return items.subList(from, Math.min(items.size(), from + rows));
    }

    private void openCollection() {
        collectionMode = true;
        openEntry = null;
        openCollectionEntry = null;
        collectionOffset = 0;
        detailScroll = 0;
        selectedGroup = firstUnlockedGroup();
        rebuildWidgets();
    }

    private GuideCollection.Group firstUnlockedGroup() {
        for (GuideCollection.Group group : GuideCollection.GROUPS) {
            if (GuideClient.collectionGroupUnlocked(group)) return group;
        }
        return null;
    }

    private void collection() {
        GuideCollection.Entry detail = openCollectionEntry == null ? null : GuideCollection.entry(openCollectionEntry);
        String heading = detail != null ? tr(detail.titleKey()) : tr("gui.bmfstown.guide.collection.title");
        text(left, top + 4, col, heading, SEPIA);
        if (detail != null) collectionDetail(detail);
        else collectionGroups();
    }

    private String groupRowLabel(GuideCollection.Group group) {
        String title = tr(group.titleKey());
        if (!GuideClient.collectionGroupUnlocked(group)) {
            return title + " · " + tr("gui.bmfstown.guide.collection.locked_short");
        }
        return title + "  " + tr("gui.bmfstown.guide.collection.count",
                GuideClient.collectionFound(group), GuideCollection.total(group));
    }

    private int collectionVisibleRows() {
        return Math.max(1, (foot - 2 - (body + 25)) / (ROW + 1));
    }

    private void collectionGroups() {
        text(left, body, col, tr("gui.bmfstown.guide.collection.groups"), SEPIA);
        int y = body + 15;
        int groupRows = catalogRows(y, CAT_ROW);
        groupOffset = Mth.clamp(groupOffset, 0, positions(GuideCollection.GROUPS.size(), groupRows)-1);
        track(true, y, CAT_ROW + 1, GuideCollection.GROUPS.size(), groupRows, groupOffset);
        for (GuideCollection.Group group : slice(GuideCollection.GROUPS, groupOffset, groupRows)) {
            boolean selected = group == selectedGroup;
            InkButton row = button(left, y, col - 5, CAT_ROW, groupRowLabel(group),
                    selected ? Mark.SELECTED : Mark.ENTRY, () -> {
                        selectedGroup = group;
                        openCollectionEntry = null;
                        collectionOffset = 0;
                        detailScroll = 0;
                        rebuildWidgets();
                    });
            row.setUnread(GuideClient.collectionGroupUnread(group));
            y += CAT_ROW + 1;
        }
        if (selectedGroup != null && GuideClient.collectionGroupUnlocked(selectedGroup)) {
            int descY = y + 4;
            for (String line : wrap(tr(selectedGroup.bodyKey()), col - 6)) {
                if (descY > foot - 8) break;
                int at = descY;
                ink.add(g -> g.drawString(font, line, left, at, FAINT, false));
                descY += 10;
            }
        }

        if (selectedGroup == null) {
            text(right, body, col, tr("gui.bmfstown.guide.collection.title"), SEPIA);
            int lineY = body + 14;
            for (String line : wrap(tr("gui.bmfstown.guide.collection.intro"), col - 6)) {
                if (lineY > foot - 8) break;
                int at = lineY;
                ink.add(g -> g.drawString(font, line, right, at, FAINT, false));
                lineY += 10;
            }
            return;
        }

        GuideCollection.Group group = selectedGroup;
        text(right, body, col, tr(group.titleKey()), SEPIA);
        if (!GuideClient.collectionGroupUnlocked(group)) {
            int lineY = body + 16;
            for (String line : wrap(tr("gui.bmfstown.guide.collection.locked")
                    + "\n" + tr("gui.bmfstown.guide.collection.locked_hint"), col - 6)) {
                if (lineY > foot - 8) break;
                int at = lineY;
                ink.add(g -> g.drawString(font, line, right, at, FAINT, false));
                lineY += 10;
            }
            return;
        }

        List<GuideCollection.Entry> entries = GuideCollection.entriesOf(group);
        int total = entries.size();
        int rows = collectionVisibleRows();
        int pages = positions(total, rows);
        collectionOffset = Mth.clamp(collectionOffset, 0, pages - 1);
        String progress = tr("gui.bmfstown.guide.collection.count",
                GuideClient.collectionFound(group), total);

        text(right, body + 12, col, progress, FAINT);
        int listTop = body + 25;
        int from = collectionOffset;
        int to = Math.min(total, from + rows);
        for (int i = from; i < to; i++) {
            GuideCollection.Entry entry = entries.get(i);
            int rowY = listTop + (i - from) * (ROW + 1);
            if (GuideClient.collectionVisible(entry)) {
                InkButton row = button(right, rowY, col - 5, ROW, tr(entry.titleKey()), Mark.ENTRY, () -> {
                    openCollectionEntry = entry.id();
                    detailScroll = 0;
                    rebuildWidgets();
                });
                row.setUnread(GuideClient.collectionUnread(entry));
            } else {
                String unknown = tr("gui.bmfstown.guide.collection.unknown");
                ink.add(g -> g.drawString(font, unknown, right + LABEL_INSET,
                        rowY + (ROW - 8) / 2, FAINT, false));
            }
        }
        track(false, listTop, ROW + 1, total, rows, collectionOffset);
    }

    private void collectionDetail(GuideCollection.Entry entry) {
        if (GuideClient.collectionUnread(entry)) {
            if (!entry.id().equals(markedFor)) {
                markedFor = entry.id();
                GuideClient.markRead(entry.id());
            }
        }
        List<String> lines = new ArrayList<>();
        List<Integer> colors = new ArrayList<>();
        addDetailHeading(lines, colors, tr("gui.bmfstown.guide.collection.effect"));
        for (String line : wrap(tr(entry.bodyKey()), col - 6)) {
            lines.add(line);
            colors.add(FAINT);
        }
        lines.add("");
        colors.add(FAINT);
        addDetailHeading(lines, colors, tr("gui.bmfstown.guide.collection.usage"));
        for (String line : wrap(tr(entry.usageKey()), col - 6)) {
            lines.add(line);
            colors.add(FAINT);
        }
        detailLines = List.copyOf(lines);
        detailLineColors = List.copyOf(colors);
        drawDetailLines();

        GuideCatalog.Entry guide = entry.reusesGuide() ? GuideCatalog.entry(entry.guideEntryId()) : null;
        if (guide != null) {
            if (guide.hasImage()) drawGuideIllustration(guide);
            relatedPageHint(guide);
        } else {
            text(right, body + 4, col, tr(entry.group().titleKey()), SEPIA);
            int y = body + 18;
            for (String line : wrap(tr(entry.group().bodyKey()), col - 6)) {
                if (y > foot - 24) break;
                int at = y;
                ink.add(g -> g.drawString(font, line, right, at, FAINT, false));
                y += 10;
            }
        }
    }

    private void drawGuideIllustration(GuideCatalog.Entry entry) {
        int[] size = GuideImages.size(entry.image());
        if (size == null || size[0] <= 0 || size[1] <= 0) return;
        int maxW = col - 4;
        int maxH = Math.max(40, foot - body - 22);
        double scale = Math.min((double) maxW / size[0], (double) maxH / size[1]);
        int iw = Math.max(1, (int) Math.round(size[0] * scale));
        int ih = Math.max(1, (int) Math.round(size[1] * scale));
        int x = right + (col - iw) / 2;
        int y = body + 2;
        ResourceLocation tex = ResourceLocation.fromNamespaceAndPath(
                com.bmf.bmfstown.BmfTown.MOD_ID, entry.image());
        ink.add(g -> {
            g.renderOutline(x - 1, y - 1, iw + 2, ih + 2, 0xff9c8159);
            g.blit(tex, x, y, iw, ih, 0f, 0f, size[0], size[1], size[0], size[1]);
        });
    }

    private void relatedPageHint(GuideCatalog.Entry entry) {
        if (entry.residentPage().isEmpty()) return;
        String page = residentPageName(entry.residentPage());
        String hint = tr("gui.bmfstown.guide.related_page", page);
        int y = foot - 12;
        ink.add(g -> g.drawString(font, fit(hint, col), right, y, FAINT, false));
    }

    private static void addDetailHeading(List<String> lines, List<Integer> colors, String heading) {
        lines.add(heading);
        colors.add(SEPIA);
    }

    private void detail(GuideCatalog.Entry entry) {
        text(left, top + 4, col, tr(entry.titleKey()), SEPIA);

        if (GuideClient.unread(entry)) {
            if (!entry.id().equals(markedFor)) {
                markedFor = entry.id();
                GuideClient.markRead(entry.id());
            }
        }

        detailLines = wrap(tr(entry.bodyKey()), col - 6);
        detailLineColors = Collections.nCopies(detailLines.size(), FAINT);
        drawDetailLines();

        if (entry.hasImage()) {
            drawGuideIllustration(entry);
        } else {
            GuideCatalog.Category category = GuideCatalog.category(entry.categoryId());
            text(right, body + 4, col, tr(category == null ? "gui.bmfstown.guide.title" : category.titleKey()), SEPIA);
            int y = body + 20;
            for (String line : wrap(tr(category == null ? "gui.bmfstown.guide.categories" : category.bodyKey()), col - 6)) {
                if (y > foot - 30) break;
                int at = y;
                ink.add(g -> g.drawString(font, line, right, at, FAINT, false));
                y += 10;
            }
        }
        relatedPageHint(entry);
    }

    /** 当前详情（普通指南或收藏条目）的左页正文和滚动条。 */
    private void drawDetailLines() {
        if (detailLines.isEmpty()) return;
        int lineTop = body;
        int maxLines = detailVisibleLines();
        int maxScroll = Math.max(0, detailLines.size() - maxLines);
        detailScroll = Mth.clamp(detailScroll, 0, maxScroll);
        for (int i = 0; i < maxLines && i + detailScroll < detailLines.size(); i++) {
            String line = detailLines.get(i + detailScroll);
            int at = lineTop + i * DETAIL_LINE;
            int colorIndex = i + detailScroll;
            int color = colorIndex < detailLineColors.size() ? detailLineColors.get(colorIndex) : FAINT;
            ink.add(g -> g.drawString(font, line, left, at, color, false));
        }
        track(true, lineTop, DETAIL_LINE, detailLines.size(), maxLines, detailScroll);
    }

    private int detailVisibleLines() {
        return Math.max(1, (foot - 4 - body) / DETAIL_LINE);
    }

    private static String residentPageName(String page) {
        return switch (page) {
            case "info" -> I18n.get("gui.bmfstown.resident.tab.info");
            case "town" -> I18n.get("gui.bmfstown.resident.tab.town");
            case "work" -> I18n.get("gui.bmfstown.resident.tab.work");
            case "stats" -> I18n.get("gui.bmfstown.resident.tab.stats");
            case "hobby" -> I18n.get("gui.bmfstown.resident.tab.hobby");
            case "thoughts" -> I18n.get("gui.bmfstown.resident.tab.thoughts");
            case "knowledge" -> I18n.get("gui.bmfstown.resident.tab.knowledge");
            default -> page;
        };
    }

    private List<String> wrap(String value, int width) {
        List<String> out = new ArrayList<>();
        if (value == null) return out;
        for (String paragraph : value.split("\n")) {
            if (paragraph.isEmpty()) {
                out.add("");
                continue;
            }
            for (FormattedText line : font.getSplitter().splitLines(paragraph, width, Style.EMPTY)) {
                out.add(line.getString());
            }
        }
        return out;
    }

    private String fit(String value, int max) {
        if (font.width(value) <= max) return value;
        if (max < font.width("…")) return "";
        return font.plainSubstrByWidth(value, max - font.width("…")) + "…";
    }

    private void text(int x, int y, int width, String value, int color) {
        String clipped = fit(value, width);
        if (!clipped.equals(value)) notes.add(new Note(x, y, width, value));
        ink.add(g -> g.drawString(font, clipped, x, y, color, false));
    }

    private InkButton button(int x, int y, int w, int h, String label, Mark mark, Runnable action) {
        return addRenderableWidget(new InkButton(x, y, w, h, label, mark, action));
    }

    private final class InkButton extends Button {
        final Mark mark;
        boolean unread;

        InkButton(int x, int y, int w, int h, String label, Mark mark, Runnable action) {
            super(x, y, w, h, Component.literal(label), ignored -> action.run(), DEFAULT_NARRATION);
            this.mark = mark;
            syncTooltip();
        }

        void setUnread(boolean value) {
            unread = value;
            syncTooltip();
        }

        int labelRoom() {
            int reserve = LABEL_INSET + LABEL_PAD + (unread ? UNREAD_GAP + font.width("!") : 0);
            return Math.max(0, getWidth() - reserve);
        }

        boolean labelTruncated() {
            return font.width(getMessage().getString()) > labelRoom();
        }

        void syncTooltip() {
            if (labelTruncated()) setTooltip(Tooltip.create(getMessage()));
            else setTooltip(null);
        }

        @Override
        public void renderWidget(GuiGraphics g, int mx, int my, float delta) {
            int x = getX(), y = getY(), w = getWidth(), h = getHeight();
            boolean hot = isHoveredOrFocused();
            if (mark == Mark.BACK) JournalArt.button(g, x, y, w, h, hot, active, "plain");
            else if (mark == Mark.SELECTED || (hot && mark != Mark.LINK)) {
                UiTheme.PAPER.row(g, x, y, w, h, hot, mark == Mark.SELECTED);
            }
            int color = switch (mark) {
                case BACK -> hot ? 0xffffffff : 0xfffff5d9;
                case ENTRY, SELECTED -> INK;
                default -> hot ? RED : SEPIA;
            };
            int baseline = y + (h - 8) / 2;
            String label = fit(getMessage().getString(), labelRoom());
            g.drawString(font, label, x + (mark == Mark.BACK ? (w - font.width(label)) / 2 : LABEL_INSET), baseline, color, false);
            if (unread) {
                g.drawString(font, "!", x + w - LABEL_PAD - font.width("!"), baseline, OCHRE, false);
            }
            if (isFocused() && !isHovered()) g.renderOutline(x, y, w, h, SEPIA);
        }
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float delta) {
        g.fillGradient(0, 0, width, height, 0x80110c09, 0x9f130d09);
        paper.draw(g);
        ink.forEach(draw -> draw.accept(g));
        super.render(g, mx, my, delta);
        for (Note note : notes) {
            if (mx >= note.x && mx < note.x + note.width && my >= note.y && my < note.y + 10) {
                g.renderTooltip(font, Component.literal(note.text), mx, my);
                break;
            }
        }
    }

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float delta) {}

    @Override
    public boolean mouseScrolled(double mx, double my, double dx, double dy) {
        if (dy != 0 && my >= body && my < foot) {
            boolean first = mx >= left && mx < left + col;
            if (first || (mx >= right && mx < right + col))
                return moveColumn(first, offset(first) - (int)Math.signum(dy));
        }
        return super.mouseScrolled(mx, my, dx, dy);
    }

    @Override public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (button == 0 && draggingColumn != 0) {
            UiScroll bar = draggingColumn == 1 ? leftBar : rightBar;
            if (bar != null) return moveColumn(draggingColumn == 1, bar.drag(my, grab));
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override public boolean mouseReleased(double mx, double my, int button) {
        if (button == 0 && draggingColumn != 0) {
            // The last mouse move may be coalesced with release on a busy frame.
            boolean first = draggingColumn == 1;
            draggingColumn = 0;
            UiScroll bar = first ? leftBar : rightBar;
            if (bar != null) moveColumn(first, bar.drag(my, grab));
            return true;
        }
        return super.mouseReleased(mx, my, button);
    }

    @Override public boolean mouseClicked(double mx, double my, int button) {
        if (UiNavigation.inventoryMouse(minecraft, button)) {
            onClose();
            return true;
        }
        draggingColumn = 0;
        if (button == 0) for (int i = 1; i <= 2; i++) {
            int edge = (i == 1 ? left : right) + col;
            UiScroll bar = i == 1 ? leftBar : rightBar;
            if (bar == null || !bar.contains(my) || mx < edge-5 || mx >= edge+1) continue;
            draggingColumn = i;
            grab = my >= bar.y() && my < bar.y()+bar.thumb() ? bar.grab(my) : bar.thumb()/2;
            if (my < bar.y() || my >= bar.y()+bar.thumb()) moveColumn(i == 1,bar.drag(my,grab));
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            onClose();
            return true;
        }
        if (UiNavigation.inventoryKey(minecraft, key, scan)) {
            onClose();
            return true;
        }
        if (key == GLFW.GLFW_KEY_PAGE_UP || key == GLFW.GLFW_KEY_PAGE_DOWN) {
            boolean first = rightBar == null || (hasShiftDown() && leftBar != null);
            int step = key == GLFW.GLFW_KEY_PAGE_DOWN ? 1 : -1;
            if (moveColumn(first, offset(first) + step)) return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public void tick() {
        super.tick();
        if (minecraft != null && minecraft.screen == this && previous != null
                && returnRequested && !ResidentReturn.awaiting(this)) {
            exitToGame();
        }
    }

    @Override
    public void onClose() {
        if (previous != null && directOpen) {
            requestReturn();
            return;
        }
        if (directOpen && openCollectionEntry != null) {
            closeScreen();
            return;
        }
        if (openCollectionEntry != null) {
            openCollectionEntry = null;
            detailScroll = 0;
            detailLines = List.of();
            detailLineColors = List.of();
            rebuildWidgets();
            return;
        }
        if (collectionMode) {
            collectionMode = false;
            selectedGroup = null;
            collectionOffset = 0;
            detailScroll = 0;
            rebuildWidgets();
            return;
        }
        if (openEntry != null && !directOpen) {
            openEntry = null;
            detailScroll = 0;
            rebuildWidgets();
        } else {
            closeScreen();
        }
    }

    void refreshState() {
        if (minecraft != null && minecraft.screen == this) rebuildWidgets();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
