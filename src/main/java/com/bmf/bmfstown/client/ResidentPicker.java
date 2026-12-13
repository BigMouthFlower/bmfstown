package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiNavigation;
import static com.bmf.bmfstown.client.ui.UiTheme.INVENTORY;
import com.bmf.bmfstown.network.ModNetworking;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;

import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

/** The two resident-to-resident selectors share sorting, focus, scrolling and back navigation. */
abstract class ResidentPicker extends Screen implements ResidentReturn.Source {
    private static final int WIDTH = 234, HEIGHT = 211, ROW = 16, VISIBLE = 7, COL = 107;
    private final ResidentReturn previous;
    final int observer;
    private final int mode;
    private final Predicate<TownHandbookClient.MemberView> eligible;
    private final String hint;
    private int sortBy, first, x, y;
    private int selectedId = -1;
    private boolean descending, requested;
    private Button back;

    ResidentPicker(String label, int observer, int mode, ResidentReturn previous,
                   Predicate<TownHandbookClient.MemberView> eligible) {
        super(Component.translatable(label + ".title"));
        this.hint = label + ".hint";
        this.previous = previous;
        this.observer = observer;
        this.mode = mode;
        this.eligible = eligible;
    }

    @Override
    public ResidentReturn residentReturn() {
        return previous;
    }

    @Override
    protected void init() {
        x = (width - WIDTH) / 2;
        y = (height - HEIGHT) / 2;
        back = addRenderableWidget(Button.builder(CommonComponents.GUI_BACK, b -> onClose())
                .bounds(width / 2 - 48, y + HEIGHT - 28, 96, 20).build());
        if (!requested) {
            requested = true;
            ModNetworking.sendToServer(new ModNetworking.HandbookRequestPayload());
        }
    }

    private List<TownHandbookClient.MemberView> members() {
        for (var town : TownHandbookClient.towns()) {
            if (town.members().stream().noneMatch(m -> m.entityId() == observer)) continue;
            Comparator<TownHandbookClient.MemberView> order = Comparator.comparing(
                    m -> sortBy == 0 ? m.name() : profession(m), String.CASE_INSENSITIVE_ORDER);
            return town.members().stream().filter(m -> m.entityId() != observer).filter(eligible)
                    .sorted(descending ? order.reversed() : order).toList();
        }
        return List.of();
    }

    private static String profession(TownHandbookClient.MemberView m) {
        return I18n.get("profession.bmfstown." + m.professionId());
    }

    private int headerY() { return y + 23; }
    private int rowTop() { return headerY() + ROW + 1; }
    private int column(double mx) {
        if (mx < x + 9 || mx >= x + 9 + 2 * COL) return -1;
        return (int)(mx - x - 9) / COL;
    }

    private int item(double mx, double my) {
        if (column(mx) < 0 || my < rowTop() || my >= rowTop() + VISIBLE * ROW) return -1;
        return first + (int)(my - rowTop()) / ROW;
    }

    private void text(GuiGraphics g, String label, int left, int top, int color) {
        String t = font.width(label) > COL - 9 ? font.plainSubstrByWidth(label, COL - 9 - font.width("…")) + "…" : label;
        g.drawString(font, t, left + 4, top + 4, color, false);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float dt) {
        renderBackground(g, mx, my, dt);
        INVENTORY.frame(g, x, y, WIDTH, HEIGHT);
        g.drawString(font, title, width / 2 - font.width(title) / 2, y + 9, INVENTORY.title(), false);
        INVENTORY.well(g, x + 8, headerY() - 1, 2 * COL + 4, ROW * (VISIBLE + 1) + 3);
        for (int i = 0; i < 2; i++) {
            int left = x + 9 + COL * i;
            INVENTORY.row(g, left, headerY(), COL, ROW, column(mx) == i && my >= headerY()
                    && my < headerY() + ROW, sortBy == i);
            String label = I18n.get(i == 0 ? "gui.bmfstown.handbook.member_name"
                    : "gui.bmfstown.handbook.member_prof");
            if (i == sortBy) label += descending ? " ▼" : " ▲";
            text(g, label, left, headerY(), INVENTORY.title());
        }
        List<TownHandbookClient.MemberView> entries = members();
        int max = Math.max(0, entries.size() - VISIBLE);
        first = Mth.clamp(first, 0, max);
        int hover = item(mx, my);
        Component tooltip = null;
        g.fill(x + 9, rowTop(), x + 9 + COL * 2, rowTop() + VISIBLE * ROW, INVENTORY.surface());
        for (int i = first; i < Math.min(first + VISIBLE, entries.size()); i++) {
            var m = entries.get(i);
            int top = rowTop() + (i - first) * ROW;
            INVENTORY.row(g, x + 9, top, COL * 2, ROW, i == hover, selectedId == m.entityId());
            text(g, m.name(), x + 9, top, INVENTORY.ink());
            text(g, profession(m), x + 9 + COL, top, INVENTORY.muted());
            if (i == hover && (font.width(m.name()) > COL - 9 || font.width(profession(m)) > COL - 9)) {
                tooltip = Component.literal(m.name() + " · " + profession(m));
            }
        }
        if (max > 0) {
            int h = Math.max(6, ROW * VISIBLE * VISIBLE / entries.size());
            int yy = rowTop() + (ROW * VISIBLE - h) * first / max;
            g.fill(x + WIDTH - 11, yy, x + WIDTH - 9, yy + h, INVENTORY.muted());
        }
        if (entries.isEmpty()) {
            Component empty = Component.translatable(mode == 4 ? "gui.bmfstown.practice.empty"
                    : "gui.bmfstown.resident.stats.none");
            g.drawWordWrap(font, empty, x + 17, rowTop() + 40, WIDTH - 34, INVENTORY.muted());
        }
        var lines = font.split(Component.translatable(hint), WIDTH - 18);
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            g.drawString(font, line, width / 2 - font.width(line) / 2, y + 157 + i * 11, INVENTORY.muted(), false);
        }
        back.render(g, mx, my, dt);
        if (tooltip != null) g.renderTooltip(font, font.split(tooltip, WIDTH - 20), mx, my);
    }

    private void inspect(int id) {
        selectedId = id;
        ResidentReturn.inspect(this, id, mode);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (UiNavigation.inventoryMouse(minecraft, button)) {
            minecraft.setScreen(null);
            return true;
        }
        if (button == 0) {
            int col = column(mx);
            if (col >= 0 && my >= headerY() && my < headerY() + ROW) {
                descending = sortBy != col || !descending;
                sortBy = col;
                first = 0;
                selectedId = -1;
                return true;
            }
            int row = item(mx, my);
            var list = members();
            if (row >= 0 && row < list.size()) {
                inspect(list.get(row).entityId());
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double dx, double dy) {
        if (item(mx, my) < 0) return super.mouseScrolled(mx, my, dx, dy);
        first = Mth.clamp(first - (int)Math.signum(dy), 0, Math.max(0, members().size() - VISIBLE));
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            onClose();
            return true;
        }
        if (UiNavigation.inventoryKey(minecraft, key, scan)) {
            minecraft.setScreen(null);
            return true;
        }
        if (key == GLFW.GLFW_KEY_UP || key == GLFW.GLFW_KEY_DOWN
                || (key == GLFW.GLFW_KEY_ENTER && getFocused() == null)) {
            var list = members();
            if (list.isEmpty()) return true;
            int idx = -1;
            for (int i = 0; i < list.size(); i++) if (list.get(i).entityId() == selectedId) idx = i;
            if (key == GLFW.GLFW_KEY_ENTER) {
                if (idx >= 0) inspect(selectedId);
            } else {
                setFocused(null);
                int next = idx < 0 ? first : idx + (key == GLFW.GLFW_KEY_DOWN ? 1 : -1);
                next = Mth.clamp(next, 0, list.size() - 1);
                selectedId = list.get(next).entityId();
                first = Mth.clamp(first, Math.max(0, next - VISIBLE + 1), next);
            }
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public void onClose() {
        if (previous != null) previous.reopen(this);
        else minecraft.setScreen(null);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
