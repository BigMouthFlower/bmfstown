package com.bmf.bmfstown.client;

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
    private final TownHandbookClient.TownView town;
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

    public DiplomacyScreen(TownHandbookClient.TownView town) {
        super(tr("title"));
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
        screen.response = result;
        screen.offset = 0;
        screen.rebuildWidgets();
    }

    private void begin() {
        response = null;
        offset = 0;
        detailRows = List.of();
        token = ++sequence;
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
    }

    @Override
    protected void init() {
        int panelWidth = Math.min(460, width - 12);
        left = (width - panelWidth) / 2;
        right = left + panelWidth;
        top = foreignId == null ? 76 : 54;
        bottom = height - 30;
        int w = panelWidth / 3 - 4;
        addRenderableWidget(Button.builder(tr("back"), ignored -> onClose()).bounds(left, 28, w, 20).build());
        addRenderableWidget(Button.builder(tr("choose_town"), ignored ->
                minecraft.setScreen(new HandbookTownSelection(town.id(), selected -> {
                    if (selected == null || selected.id().equals(town.id())) {
                        minecraft.setScreen(this);
                    } else {
                        TownHandbookClient.rememberTown(selected.id());
                        minecraft.setScreen(new DiplomacyScreen(selected));
                    }
                }))).bounds(left + w + 4, 28, w, 20).build());
        var action = foreignId == null ? tr(extended ? "nearby" : "extended") : tr("neighbors");
        addRenderableWidget(Button.builder(action, ignored -> {
            if (foreignId == null) extended = !extended;
            else { foreignId = null; foreignName = null; }
            page = 0;
            navigate();
        }).bounds(left + 2 * (w + 4), 28, w, 20).build());

        if (response != null && response.allowed() && foreignId == null) {
            boolean open = response.libraryOpen();
            var library = addRenderableWidget(Button.builder(tr(open ? "library_open" : "library_closed"), ignored -> {
                libraryAction = open ? 0 : 1;
                navigate();
            }).bounds(width / 2 - 84, 51, 168, 20).build());
            library.active = response.mayConfigureLibrary();
        }
        if (response != null && response.allowed() && foreignId != null) {
            List<FormattedCharSequence> all = new ArrayList<>();
            for (Component line : response.details()) all.addAll(font.split(line, Math.max(1, panelWidth - 14)));
            detailRows = List.copyOf(all);
        }
        offset = Mth.clamp(offset, 0, maxOffset());
        var prev = addRenderableWidget(Button.builder(Component.literal("<"), ignored -> {
            page--; navigate();
        }).bounds(left, height - 24, 30, 20).build());
        prev.active = response != null && response.allowed() && page > 0;
        var next = addRenderableWidget(Button.builder(Component.literal(">"), ignored -> {
            page++; navigate();
        }).bounds(right - 30, height - 24, 30, 20).build());
        next.active = response != null && response.allowed() && page + 1 < response.pages();
        if (canRetry()) addRenderableWidget(Button.builder(tr("retry"), ignored -> navigate())
                .bounds(width / 2 - 45, height - 24, 90, 20).build());
    }

    private boolean canRetry() {
        return waiting >= 100 || response != null && response.allowed() && foreignId == null && rowCount() == 0;
    }

    private int step() { return foreignId == null ? 19 : 12; }
    private int rowsVisible() { return Math.max(1, (bottom - top - 4) / step()); }
    private int rowCount() { return response == null ? 0 : foreignId != null ? detailRows.size() : response.neighbors().size(); }
    private int maxOffset() { return Math.max(0, rowCount() - rowsVisible()); }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        g.fillGradient(0, 0, width, height, 0xF01B1612, 0xEF282019);
        Component heading = tr("heading", town.name(), foreignName == null ? tr("title") : displayForeign(foreignName));
        g.drawCenteredString(font, font.plainSubstrByWidth(heading.getString(), right - left), width / 2, 12, 0xF2DBA9);
        g.fill(left, top, right, bottom, 0xFF31291F);
        g.enableScissor(left + 1, top + 1, right - 1, bottom - 1);
        if (rowCount() == 0) {
            var text = tr(response == null ? (waiting >= 100 ? "timeout" : "loading")
                    : response.allowed() ? "empty" : "denied");
            g.drawWordWrap(font, text, left + 6, top + 5, Math.max(1, right - left - 12), 0xF0E3CE);
        } else {
            for (int i = 0; i < rowsVisible() && i + offset < rowCount(); i++) {
                int y = top + 3 + i * step();
                int idx = offset + i;
                if (foreignId != null) {
                    g.drawString(font, detailRows.get(idx), left + 6, y + 1, 0xF0E3CE, false);
                } else {
                    var row = response.neighbors().get(idx);
                    boolean over = mouseX >= left + 3 && mouseX < right - 3 && mouseY >= y && mouseY < y + step();
                    if (over) g.fill(left + 3, y, right - 3, y + step() - 1, 0xFF55452F);
                    var distance = tr("blocks", row.blocks());
                    int dx = right - 7 - font.width(distance);
                    g.drawString(font, font.plainSubstrByWidth(displayForeign(row.name()).getString(), Math.max(1, dx - left - 12)),
                            left + 6, y + 5, 0xF2DBA9, false);
                    g.drawString(font, distance, dx, y + 5, 0xD7CFBF, false);
                }
            }
        }
        g.disableScissor();
        if (response != null && !canRetry()) {
            g.drawCenteredString(font, (page + 1) + " / " + response.pages(), width / 2, height - 18, 0xD7CFBF);
        }
        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (super.mouseClicked(x, y, button)) return true;
        if (button != 0 || foreignId != null || response == null || x < left + 3 || x >= right - 3
                || y < top + 3 || y >= bottom) return false;
        int row = (int) (y - top - 3) / step();
        if (row >= rowsVisible() || row + offset >= response.neighbors().size()) return false;
        var entry = response.neighbors().get(row + offset);
        foreignId = entry.id();
        foreignName = entry.name();
        page = 0;
        navigate();
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (dy != 0 && maxOffset() > 0) {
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
        TownHandbookClient.rememberTown(town.id());
        minecraft.setScreen(new TownHandbookScreen());
    }
}
