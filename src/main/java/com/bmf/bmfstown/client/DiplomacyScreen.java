package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.client.ui.UiTheme;
import com.bmf.bmfstown.client.ui.UiButton;
import com.bmf.bmfstown.network.DiplomacyPackets;
import com.bmf.bmfstown.network.ModNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 独立滑动视图：书页大小不限制外交史条数。 */
public final class DiplomacyScreen extends Screen {
    private static final UiTheme THEME = UiTheme.PAPER;
    private final TownHandbookClient.TownView town;
    private final TownHandbookScreen parent;
    private int listPage, listOffset;
    private UUID selected;
    private boolean restoring;
    private int panelTop, panelBottom;
    private static int sequence;
    private boolean extended;
    private UUID foreignId;
    private String foreignName;
    private int page;
    private int token;
    private int sendDelay = -1;
    private int waiting;
    private int emptyRetries;
    private int libraryAction = -1;
    private DiplomacyPackets.Response response;
    private int offset;
    private int left, right, top, bottom;
    private List<FormattedCharSequence> detailRows = List.of();
    private String progress = "";
    private String measuredProgress = "";
    private int measuredWidth = -1;
    private List<FormattedCharSequence> progressRows = List.of();
    private int progressDelay;

    public DiplomacyScreen(TownHandbookClient.TownView town) {
        this(town, null);
    }

    public DiplomacyScreen(TownHandbookClient.TownView town, TownHandbookScreen parent) {
        super(tr("title"));
        this.parent = parent;
        this.town = town;
        begin();
    }

    private static Component displayForeign(String name) {
        if (name.chars().allMatch(Character::isDigit) && !name.isEmpty()) {
            return Component.translatable("town.bmfstown.foreign.faction", name);
        }
        return Component.literal(name);
    }

    static Component tr(String path, Object... args) {
        return Component.translatable("gui.bmfstown.diplomacy." + path, args);
    }

    public static void accept(DiplomacyPackets.Response result) {
        if (!(Minecraft.getInstance().screen instanceof DiplomacyScreen screen) || screen.token != result.token()) return;
        if (screen.response != null) return;
        if (result.allowed() && screen.page >= result.pages() && result.pages() > 0) {
            screen.page = result.pages() - 1;
            screen.navigate();
            return;
        }
        screen.response = result;
        screen.progress = result.progress() == null ? "" : result.progress();
        screen.offset = screen.restoring ? screen.listOffset : 0;
        screen.restoring = false;
        screen.rebuildWidgets();
    }

    /** 推演进行中由服务端按同一界面代次刷新进度；无需重建整页或打断滚动。 */
    public static void acceptProgress(DiplomacyPackets.ProgressResponse result) {
        if (!(Minecraft.getInstance().screen instanceof DiplomacyScreen screen) || screen.token != result.token()) return;
        if (!result.allowed()) return;
        String next = result.progress() == null ? "" : result.progress();
        if (screen.progress.equals(next)) return;
        screen.progress = next;
        screen.measureProgress();
        if (next.isEmpty()) screen.begin();
    }

    private void begin() {
        response = null;
        offset = 0;
        detailRows = List.of();
        token = ++sequence;
        progressDelay = 20;
        sendDelay = 3;
        waiting = 0;
    }

    private void navigate() {
        emptyRetries = 0;
        begin();
        rebuildWidgets();
    }

    @Override
    public void tick() {
        if (sendDelay >= 0 && sendDelay-- == 0) {
            var connection = minecraft.getConnection();
            if (connection == null || !net.neoforged.neoforge.network.registration.NetworkRegistry.hasChannel(
                    connection, DiplomacyPackets.Request.TYPE.id())) {
                response = new DiplomacyPackets.Response(token, false, 1, 0, List.of(), List.of());
                libraryAction = -1;
                rebuildWidgets();
                return;
            }
            ModNetworking.sendToServer(new DiplomacyPackets.Request(town.id(), Optional.ofNullable(foreignId), extended, page, token, libraryAction));
            libraryAction = -1;
        } else if (foreignId == null && response != null && response.allowed()
                && response.neighbors().isEmpty() && emptyRetries < 2 && ++waiting >= 60) {
            emptyRetries++;
            begin();
            rebuildWidgets();
        } else if (response == null && sendDelay < 0 && ++waiting == 100) {
            rebuildWidgets();
        }
        if (sendDelay < 0 && response != null && response.allowed()) {
            if (--progressDelay <= 0) {
                progressDelay = 20;
                var connection = minecraft.getConnection();
                if (connection != null && net.neoforged.neoforge.network.registration.NetworkRegistry.hasChannel(
                        connection, DiplomacyPackets.ProgressRequest.TYPE.id())) {
                    ModNetworking.sendToServer(new DiplomacyPackets.ProgressRequest(town.id(), token));
                }
            }
        }
    }

    @Override
    protected void init() {
        int panelWidth = Math.min(472, width - 28);
        left = (width - panelWidth) / 2;
        right = left + panelWidth;
        panelTop = Math.max(6, (height - 340) / 2);
        panelBottom = height - panelTop;
        bottom = panelBottom - 32;
        measureProgress();
        int w = (panelWidth - 8) / 3;
        int controls = panelTop + 25;
        if (foreignId == null) {
            var picker = addRenderableWidget(Button.builder(tr("choose_town"), ignored ->
                    minecraft.setScreen(new HandbookTownSelection(town.id(), chosen -> {
                        if (chosen == null || chosen.id().equals(town.id())) {
                            minecraft.setScreen(this);
                        } else {
                            TownHandbookClient.rememberTown(chosen.id());
                            minecraft.setScreen(new DiplomacyScreen(chosen, parent));
                        }
                    }))).bounds(left, controls, w, 19).build(UiButton.painter(THEME)));
            picker.active = response != null || waiting >= 100;
            addRenderableWidget(Button.builder(tr(extended ? "extended" : "nearby"), ignored -> {
                extended = !extended;
                page = 0;
                selected = null;
                navigate();
            }).bounds(left + w + 4, controls, w, 19).build(UiButton.painter(THEME))).active = libraryAction == -1;
            if (response != null && response.allowed()) {
                boolean open = response.libraryOpen();
                var library = addRenderableWidget(Button.builder(tr(open ? "library_open" : "library_closed"), ignored -> {
                    libraryAction = open ? 0 : 1;
                    listOffset = offset;
                    restoring = true;
                    navigate();
                }).bounds(right - w, controls, w, 19).build(UiButton.painter(THEME)));
                library.active = response.mayConfigureLibrary();
            }
        } else if (response != null && response.allowed()) {
            List<FormattedCharSequence> all = new ArrayList<>();
            for (Component line : response.details()) all.addAll(font.split(line, Math.max(1, panelWidth - 20)));
            detailRows = List.copyOf(all);
        }
        offset = Mth.clamp(offset, 0, maxOffset());
        int foot = panelBottom - 25;
        addRenderableWidget(Button.builder(tr(foreignId == null ? "back" : "neighbors"), ignored -> onClose())
                .bounds(left, foot, w, 18).build(UiButton.painter(THEME)));
        int arrow = Math.min(25, (panelWidth - w - 92) / 2);
        var prev = addRenderableWidget(Button.builder(Component.literal("<"), ignored -> {
            page--; navigate();
        }).bounds(left + w + 8, foot, arrow, 18).build(UiButton.painter(THEME)));
        prev.active = response != null && response.allowed() && page > 0;
        var next = addRenderableWidget(Button.builder(Component.literal(">"), ignored -> {
            page++; navigate();
        }).bounds(right - arrow, foot, arrow, 18).build(UiButton.painter(THEME)));
        next.active = response != null && response.allowed() && page + 1 < response.pages();
        if (canRetry()) addRenderableWidget(Button.builder(tr("retry"), ignored -> navigate())
                .bounds((left + w + 8 + right) / 2 - 40, foot, 80, 18).build(UiButton.painter(THEME)));
    }

    private void measureProgress() {
        if (!progress.equals(measuredProgress) || measuredWidth != right - left) {
            List<FormattedCharSequence> all = new ArrayList<>();
            if (!progress.isEmpty()) {
                String[] parts = progress.split("[|]", -1);
                if (parts.length == 8) {
                    var text = Component.translatable("gui.bmfstown.prehistory.progress", (Object[])java.util.Arrays.copyOf(parts, 7));
                    switch (parts[7]) {
                        case "-2" -> text.append(Component.translatable("gui.bmfstown.prehistory.retry"));
                        case "-1" -> text.append(Component.translatable("gui.bmfstown.prehistory.people"));
                        case "0" -> {}
                        default -> text.append(Component.translatable("gui.bmfstown.prehistory.eta", parts[7]));
                    }
                    all.addAll(font.split(text, Math.max(1, right - left - 12)));
                }
            }
            progressRows = List.copyOf(all);
            measuredProgress = progress;
            measuredWidth = right - left;
        }
        int band = foreignId == null ? progressRows.size() * 9 + (progressRows.isEmpty() ? 0 : 4) : 0;
        top = panelTop + (foreignId == null ? 65 + band : 31);
        offset = Mth.clamp(offset, 0, maxOffset());
    }

    private boolean canRetry() {
        return response == null && waiting >= 100 || response != null && response.allowed() && foreignId == null && rowCount() == 0;
    }

    private int step() { return foreignId == null ? 20 : 13; }
    private int rowsVisible() { return Math.max(1, (bottom - top - 6) / step()); }
    private int rowCount() { return response == null ? 0 : foreignId != null ? detailRows.size() : response.neighbors().size(); }
    private int maxOffset() { return Math.max(0, rowCount() - rowsVisible()); }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(g, mouseX, mouseY, partialTick);
        THEME.frame(g, left - 8, panelTop, right - left + 16, panelBottom - panelTop);
        var heading = tr("heading", town.name(), foreignName == null ? tr("title") : displayForeign(foreignName));
        String name = fit(heading, right - left);
        g.drawString(font, name, (width - font.width(name)) / 2, panelTop + 10, THEME.title(), false);
        if (foreignId == null && !progressRows.isEmpty()) {
            int py = panelTop + 46;
            for (var line : progressRows) {
                g.drawString(font, line, left + 6, py, THEME.ink(), false);
                py += 9;
            }
        }
        if (foreignId == null) {
            g.drawString(font, tr("neighbors"), left + 6, top - 14, THEME.muted(), false);
            drawRight(g, tr("distance"), right - 9, top - 14);
            drawRight(g, tr("standing"), right - 90, top - 14);
        } else THEME.rule(g, left, top - 6, right - left);
        THEME.well(g, left, top, right - left, bottom - top);
        g.fill(left + 1, top + 1, right - 1, bottom - 1, THEME.surface());
        g.enableScissor(left + 1, top + 1, right - 1, bottom - 1);
        Component tooltip = null;
        if (rowCount() == 0) {
            var text = tr(response == null ? (waiting >= 100 ? "timeout" : "loading")
                    : response.allowed() ? "empty" : "denied");
            int cursor = top + 6;
            for (var line : font.split(text, right - left - 12)) {
                g.drawString(font, line, left + 6, cursor, THEME.muted(), false);
                cursor += 12;
            }
        } else {
            for (int i = 0; i < rowsVisible() && i + offset < rowCount(); i++) {
                int y = top + 3 + i * step();
                int idx = offset + i;
                if (foreignId != null) {
                    g.drawString(font, detailRows.get(idx), left + 6, y + 1, THEME.ink(), false);
                } else {
                    var row = response.neighbors().get(idx);
                    boolean over = hit(mouseX, mouseY) == idx;
                    THEME.row(g, left + 3, y, right - left - 10, step() - 1, over, row.id().equals(selected));
                    int end = right - 90;
                    drawRight(g, tr("blocks", row.blocks()), right - 9, y + 5);
                    drawRight(g, response.standing(idx), end, y + 5);
                    int room = end - 88;
                    var geo = response.geography(idx);
                    if (room - left - font.width(geo) >= 102) {
                        drawRight(g, geo, room, y + 5);
                        room -= font.width(geo) + 9;
                    }
                    var full = displayForeign(row.name());
                    String label = fit(full, room - left - 8);
                    g.drawString(font, label, left + 7, y + 5, THEME.ink(), false);
                    if (over && !label.equals(full.getString())) tooltip = full;
                }
            }
        }
        g.disableScissor();
        if (maxOffset() > 0) {
            int track = bottom - top - 6;
            int thumb = Math.max(8, track * rowsVisible() / rowCount());
            int y = top + 3 + (track - thumb) * offset / maxOffset();
            g.fill(right - 5, top + 3, right - 2, bottom - 3, 0xffc5b79e);
            g.fill(right - 5, y, right - 2, y + thumb, THEME.muted());
        }
        if (response != null && !canRetry() && response.allowed()) {
            String counter = (page + 1) + " / " + response.pages();
            int center = (left + (right - left - 8) / 3 + 8 + right) / 2;
            g.drawString(font, counter, center - font.width(counter) / 2, panelBottom - 20, THEME.ink(), false);
        }
        super.render(g, mouseX, mouseY, partialTick);
        if (tooltip != null) g.renderTooltip(font, tooltip, mouseX, mouseY);
        else if (mouseY >= panelTop + 7 && mouseY < panelTop + 21 && !name.equals(heading.getString())) {
            g.renderTooltip(font, heading, mouseX, mouseY);
        }
    }

    private void drawRight(GuiGraphics g, Component text, int end, int y) {
        g.drawString(font, text, end - font.width(text), y, THEME.muted(), false);
    }

    private String fit(Component component, int width) {
        String name = component.getString();
        return font.width(name) <= width ? name : font.plainSubstrByWidth(name, Math.max(0, width - font.width("…"))) + "…";
    }

    private int hit(double x, double y) {
        if (foreignId != null || response == null || x < left + 3 || x >= right - 7
                || y < top + 3 || y >= bottom - 3) return -1;
        int row = (int) (y - top - 3) / step();
        if (row >= rowsVisible() || row + offset >= response.neighbors().size()) return -1;
        return row + offset;
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (UiNavigation.inventoryMouse(minecraft, button)) { onClose(); return true; }
        if (super.mouseClicked(x, y, button)) return true;
        int index = hit(x, y);
        if (button != 0 || index < 0) return false;
        var entry = response.neighbors().get(index);
        listOffset = offset;
        listPage = page;
        selected = entry.id();
        foreignId = entry.id();
        foreignName = entry.name();
        page = 0;
        navigate();
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (x >= left && x < right && y >= top && y < bottom && dy != 0 && maxOffset() > 0) {
            offset = Mth.clamp(offset - (int) Math.signum(dy) * (foreignId == null ? 1 : 3), 0, maxOffset());
            return true;
        }
        return super.mouseScrolled(x, y, dx, dy);
    }

    @Override public void renderBackground(GuiGraphics graphics, int x, int y, float partialTick) {
        // The screen draws its own background before its rows. Default blur would blur the rows.
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override public void onClose() {
        if (foreignId != null) {
            foreignId = null;
            foreignName = null;
            page = listPage;
            restoring = true;
            navigate(); // refresh permissions, but keep the previous local range, page and selected UUID
            return;
        }
        TownHandbookClient.rememberTown(town.id());
        UiNavigation.back(minecraft, parent == null ? new TownHandbookScreen() : parent);
    }

    @Override public boolean keyPressed(int key, int scan, int modifiers) {
        if (UiNavigation.inventoryKey(minecraft, key, scan)) {
            onClose();
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }
}
