package com.bmf.bmfstown.client;

import com.bmf.bmfstown.ModDataComponents;
import com.bmf.bmfstown.ModItems;
import com.bmf.bmfstown.book.BookBinding;
import com.bmf.bmfstown.book.BookContent;
import com.bmf.bmfstown.book.BookCredits;
import com.bmf.bmfstown.book.BookDraft;
import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.network.BindingNetwork;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.lwjgl.glfw.GLFW;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static com.bmf.bmfstown.client.ui.UiTheme.INVENTORY;

/**
 * One client view for the scholar's personal binding commissions and the
 * bookkeeper's town library binding plan. All authority and material handling
 * stay on the server; the screen only renders the returned view and sends the
 * exact confirmed request.
 */
public final class BindingScreen extends Screen {

    private static final int TEXT = INVENTORY.ink();
    private static final int MUTED = INVENTORY.muted();
    private static final int TITLE = INVENTORY.title();
    private static final int POSITIVE = INVENTORY.positive();
    private static final int NEGATIVE = INVENTORY.negative();

    private static final int TAB_BOOKS = 0;
    private static final int TAB_ORDERS = 1;
    private static final int TAB_RULES = 2;

    private static final int TOWN_WRITE = 0;
    private static final int TOWN_COPY = 1;
    private static final int TOWN_BIND = 2;
    private static final int FIELD_COUNT = 0;
    private static final int FIELD_MIN = 1;

    private static final int ROW_BOOK_H = 24;
    private static final int ROW_ORDER_H = 24;
    private static final int BTN_H = 18;
    private static final int PAGE_BTN_W = 18;

    private static WeakReference<Screen> openingParent = new WeakReference<>(null);
    private static int openingHandle = Integer.MIN_VALUE;
    private static boolean openingPersonal;
    private static boolean openingCopy;
    private static boolean openingPending;

    private final int handle;
    private final boolean personal;
    private final boolean copyOnly;
    private final boolean rulesMode;
    private final Screen parent;
    private final HolderLookup.Provider registries;
    private CompoundTag data = new CompoundTag();
    private List<BindingViewModel.BookRow> books = List.of();
    private List<BindingViewModel.BookRow> shelfBooks = List.of();
    private List<BindingViewModel.OrderRow> orders = List.of();
    private String currentCopy = "";

    private int left;
    private int top;
    private int panelWidth;
    private int panelHeight;

    private int tab;
    private int townTab = TOWN_WRITE;
    private int copyPage;
    private String copyBookStem = "";
    private int activeField = -1;
    private String countText = "1";
    private String minText = "1";
    private boolean bookDetail;
    private int selectedBook;
    private String selectedBookStem = "";
    private int bookPage;
    private int orderPage;
    private int chosenInlay = BindingViewModel.UNSELECTED;
    private int ruleTheme = BookBinding.Theme.ORDINARY.ordinal();
    private int ruleInlay = BindingViewModel.UNSELECTED;
    private String feedback = "";
    private boolean feedbackError;
    private String pendingAction = "";
    private boolean waiting;
    private PendingConfirm confirm;

    private record PendingConfirm(String kind, String key, String title, int theme, int inlay, Component message) {}
    private record FieldSlot(int labelX, int labelW, int boxX, int boxY, int boxW, int boxH) {}

    private BindingScreen(int handle, boolean personal, Screen parent, CompoundTag data,
                          HolderLookup.Provider registries) {
        this(handle, personal, parent, data, registries, false);
    }

    private BindingScreen(int handle, boolean personal, Screen parent, CompoundTag data,
                          HolderLookup.Provider registries, boolean copyOnly) {
        super(Component.translatable("gui.bmfstown.binding.title."
                + (copyOnly ? "copy" : personal ? "personal" : "town")));
        this.handle = handle;
        this.personal = personal;
        this.copyOnly = copyOnly;
        this.parent = parent;
        this.rulesMode = parent instanceof TownProductionScreen plan && plan.bindingRules();
        this.registries = registries;
        this.applySnapshot(data);
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("gui.bmfstown.binding." + key, args);
    }

    private static String text(String key, Object... args) {
        return Component.translatable("gui.bmfstown.binding." + key, args).getString();
    }

    /** Remember the real parent before the first Action=open request. */
    public static void open(int handle, boolean personal) {
        Minecraft game = Minecraft.getInstance();
        if (game.player == null || game.screen == null) return;
        if (!game.player.containerMenu.getCarried().isEmpty()) return;
        if (personal) {
            if (!(game.screen instanceof ResidentScreen resident)
                    || game.player.containerMenu != resident.getMenu()) return;
        } else if (!(game.screen instanceof TownProductionScreen)) {
            return;
        }
        openingParent = new WeakReference<>(game.screen);
        openingHandle = handle;
        openingPersonal = personal;
        openingCopy = false;
        openingPending = true;
        BindingNetwork.send(handle, personal, BindingViewModel.request("open", "", 0, 0));
    }

    /** Open the personal scholar's continuous copying picker on the work page. */
    public static void openCopy(int handle) {
        Minecraft game = Minecraft.getInstance();
        if (game.player == null || game.screen == null) return;
        if (!game.player.containerMenu.getCarried().isEmpty()) return;
        if (!(game.screen instanceof ResidentScreen resident)
                || game.player.containerMenu != resident.getMenu()) return;
        openingParent = new WeakReference<>(game.screen);
        openingHandle = handle;
        openingPersonal = true;
        openingCopy = true;
        openingPending = true;
        BindingNetwork.send(handle, true, BindingViewModel.request("open", "", 0, 0));
    }

    public static void receive(int handle, boolean personal, CompoundTag data) {
        Minecraft game = Minecraft.getInstance();
        if (game.player == null || data == null) return;
        Screen current = game.screen;
        if (current instanceof BindingScreen screen
                && screen.handle == handle && screen.personal == personal) {
            screen.accept(data);
            return;
        }
        if (!openingPending || openingHandle != handle || openingPersonal != personal
                || openingParent.get() != current) {
            return;
        }
        boolean copy = openingCopy;
        openingPending = false;
        openingCopy = false;
        openingParent.clear();
        openingHandle = Integer.MIN_VALUE;
        String result = data.getString("Result");
        if (!data.contains("Books", Tag.TAG_LIST) && !data.contains("ShelfBooks", Tag.TAG_LIST)
                && !"ok".equals(result) && !"changed".equals(result)) {
            game.player.displayClientMessage(Component.translatable(BindingViewModel.resultKey(result)), true);
            return;
        }
        if (!game.player.containerMenu.getCarried().isEmpty()) return;
        HolderLookup.Provider regs = game.level == null ? null : game.level.registryAccess();
        game.setScreen(new BindingScreen(handle, personal, current, data, regs, copy));
    }

    private void applySnapshot(CompoundTag view) {
        this.data = view == null ? new CompoundTag() : view;
        if (this.data.contains("Books", Tag.TAG_LIST)) {
            this.books = BindingViewModel.readBooks(this.data, registries);
        }
        this.shelfBooks = this.data.contains("ShelfBooks", Tag.TAG_LIST)
                ? BindingViewModel.readBookList(this.data, "ShelfBooks", registries) : List.of();
        this.currentCopy = this.data.contains("CurrentCopy", Tag.TAG_STRING)
                ? this.data.getString("CurrentCopy") : "";
        if (this.data.contains("Orders", Tag.TAG_LIST)) {
            this.orders = BindingViewModel.readOrders(this.data, personal);
        }
    }

    private void accept(CompoundTag view) {
        String previousStem = bookDetail && selectedBook >= 0 && selectedBook < books.size()
                ? books.get(selectedBook).keyStem() : selectedBookStem;
        applySnapshot(view);
        if (bookDetail) {
            int found = -1;
            if (!previousStem.isEmpty()) {
                for (int i = 0; i < books.size(); i++) {
                    if (books.get(i).keyStem().equals(previousStem)) {
                        found = i;
                        break;
                    }
                }
            }
            if (found < 0) {
                bookDetail = false;
                chosenInlay = BindingViewModel.UNSELECTED;
                selectedBookStem = "";
            } else {
                selectedBook = found;
                selectedBookStem = books.get(found).keyStem();
            }
        }
        String result = data.getString("Result");
        String action = pendingAction;
        pendingAction = "";
        waiting = false;
        clampPages();
        if (action.isEmpty() || result.isEmpty()) return;
        if ("ok".equals(result)) {
            feedbackError = false;
            feedback = text("success." + action);
            if (!personal && parent instanceof TownProductionScreen plan && !"open".equals(action)) {
                minecraft.setScreen(plan);
                plan.bindingSaved(view.getString("SavedBinding"));
                return;
            }
            if (personal && copyOnly && ("copy".equals(action) || "stopCopy".equals(action))) {
                if (parent != null) minecraft.setScreen(parent);
                else onClose();
                return;
            }
        } else {
            feedbackError = true;
            feedback = Component.translatable(BindingViewModel.resultKey(result)).getString();
        }
    }

    private void send(String action, String key, int theme, int inlay) {
        pendingAction = action;
        waiting = true;
        BindingNetwork.send(handle, personal, BindingViewModel.request(action, key, theme, inlay));
    }

    private void sendScholar(String action, String key, int count, int minimum) {
        pendingAction = action;
        waiting = true;
        BindingNetwork.send(handle, personal, BindingViewModel.copyRequest(action, key, count, minimum));
    }

    private void sendRule(int theme, int inlay) {
        pendingAction = "rule";
        waiting = true;
        BindingNetwork.send(handle, personal, BindingViewModel.ruleRequest(theme, inlay, true));
    }

    @Override
    protected void init() {
        super.init();
        panelWidth = BindingViewModel.panelWidth(width);
        panelHeight = BindingViewModel.panelHeight(height);
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;
        clampPages();
    }

    private int contentTop() {
        return top + 43;
    }

    private int footerY() {
        return top + panelHeight - 24;
    }

    private int contentBottom() {
        return footerY() - 4;
    }

    private int innerX() {
        return left + 6;
    }

    private int innerW() {
        return panelWidth - 12;
    }

    private int tabCount() {
        if (copyOnly) return 0;
        return personal ? 2 : 3;
    }

    private boolean isTown() {
        return !personal;
    }

    private boolean isTownWrite() {
        return isTown() && townTab == TOWN_WRITE;
    }

    private boolean isTownCopy() {
        return isTown() && townTab == TOWN_COPY;
    }

    private boolean isTownBind() {
        return isTown() && townTab == TOWN_BIND;
    }

    private boolean isCopyList() {
        return copyOnly || isTownCopy();
    }

    private boolean isBindingBooksTab() {
        if (copyOnly) return false;
        if (personal) return tab == TAB_BOOKS;
        return isTownBind() && !rulesMode;
    }

    private boolean isBindingDetail() {
        return isBindingBooksTab() && bookDetail;
    }

    private List<BindingViewModel.BookRow> copyRows() {
        return copyOnly ? shelfBooks : books;
    }

    private BindingViewModel.BookRow copySelected() {
        if (copyBookStem.isEmpty()) return null;
        for (BindingViewModel.BookRow row : copyRows()) {
            if (row.keyStem().equals(copyBookStem)) return row;
        }
        return null;
    }

    private int selectedCopyIndex() {
        if (copyBookStem.isEmpty()) return -1;
        List<BindingViewModel.BookRow> rows = copyRows();
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).keyStem().equals(copyBookStem)) return i;
        }
        return -1;
    }

    private int rowsTop() {
        return contentTop() + 17;
    }

    private int visibleBookRows() {
        return Math.max(1, (contentBottom() - rowsTop()) / ROW_BOOK_H);
    }

    private int visibleOrderRows() {
        return Math.max(1, (contentBottom() - rowsTop()) / ROW_ORDER_H);
    }

    private int copyActionTop() {
        return contentBottom() - 20;
    }

    private int copyHeaderY() {
        if (copyOnly) return contentTop() + 18;
        return contentTop() + 13 + fieldsBlockHeight() + 4;
    }

    private int copyRowsTop() {
        return copyHeaderY() + 17;
    }

    private int visibleCopyRows() {
        return Math.max(1, (copyActionTop() - 2 - copyRowsTop()) / ROW_BOOK_H);
    }

    private int fieldsBlockHeight() {
        return rulesMode && innerW() < 180 ? 32 : 14;
    }

    private FieldSlot fieldSlot(int field) {
        if (!(isTownWrite() || isTownCopy())) return null;
        if (field == FIELD_MIN && !rulesMode) return null;
        int boxW = 48;
        int boxH = 14;
        int y = contentTop() + 13;
        if (!rulesMode) {
            int bx = innerX() + innerW() - boxW;
            return new FieldSlot(innerX(), Math.max(8, bx - 4 - innerX()), bx, y, boxW, boxH);
        }
        if (innerW() >= 180) {
            int gap = 4;
            int colW = (innerW() - gap) / 2;
            int col = field == FIELD_COUNT ? 0 : 1;
            int cx = innerX() + col * (colW + gap);
            int bx = cx + colW - boxW;
            return new FieldSlot(cx, Math.max(8, bx - 3 - cx), bx, y, boxW, boxH);
        }
        int row = field == FIELD_COUNT ? 0 : 1;
        int bx = innerX() + innerW() - boxW;
        return new FieldSlot(innerX(), Math.max(8, bx - 4 - innerX()), bx, y + row * 18, boxW, boxH);
    }

    private String fieldValue(int field) {
        return field == FIELD_COUNT ? countText : minText;
    }

    private void setFieldValue(int field, String value) {
        if (field == FIELD_COUNT) countText = value;
        else minText = value;
    }

    private int fieldAt(double mouseX, double mouseY) {
        for (int field : new int[]{FIELD_COUNT, FIELD_MIN}) {
            FieldSlot slot = fieldSlot(field);
            if (slot != null && inBox(mouseX, mouseY, slot.boxX(), slot.boxY(), slot.boxW(), slot.boxH())) {
                return field;
            }
        }
        return -1;
    }

    private void drawFields(GuiGraphics gfx, int mouseX, int mouseY) {
        drawField(gfx, FIELD_COUNT, rulesMode ? "field.target" : "field.count", mouseX, mouseY);
        if (rulesMode) drawField(gfx, FIELD_MIN, "field.minimum", mouseX, mouseY);
    }

    private void drawField(GuiGraphics gfx, int field, String key, int mouseX, int mouseY) {
        FieldSlot slot = fieldSlot(field);
        if (slot == null) return;
        drawFitted(gfx, text(key), slot.labelX(), slot.labelW(), slot.boxY() + 3, TEXT, false);
        boolean active = activeField == field;
        boolean hover = inBox(mouseX, mouseY, slot.boxX(), slot.boxY(), slot.boxW(), slot.boxH());
        INVENTORY.well(gfx, slot.boxX(), slot.boxY(), slot.boxW(), slot.boxH());
        if (active || hover) {
            gfx.renderOutline(slot.boxX(), slot.boxY(), slot.boxW(), slot.boxH(), active ? TEXT : MUTED);
        }
        String shown = fieldValue(field);
        if (active) shown = shown + "_";
        drawFitted(gfx, shown, slot.boxX() + 2, slot.boxW() - 4, slot.boxY() + 3, TEXT, true);
    }

    private void selectField(int field) {
        if (!(isTownWrite() || isTownCopy())) return;
        activeField = field;
    }

    private void appendDigit(char ch) {
        if (activeField < 0 || !(isTownWrite() || isTownCopy()) || !Character.isDigit(ch)) return;
        String current = fieldValue(activeField);
        String next = current.equals("0") ? String.valueOf(ch) : current + ch;
        if (next.length() > 3) return;
        setFieldValue(activeField, next);
        feedback = "";
    }

    private static int parseField(String value) {
        try {
            return value == null || value.isEmpty() ? 0 : Integer.parseInt(value);
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private void submitTownScholar(boolean copy) {
        if (waiting) return;
        int count = parseField(countText);
        int minimum = rulesMode ? parseField(minText) : 0;
        if (!BindingViewModel.validCount(count)
                || (rulesMode && (!BindingViewModel.validCount(minimum) || minimum > count))) {
            feedbackError = true;
            feedback = text(rulesMode ? "error.rule" : "error.count");
            return;
        }
        String key = "";
        if (copy) {
            BindingViewModel.BookRow book = copySelected();
            if (book == null) {
                feedbackError = true;
                feedback = text("error.book");
                return;
            }
            key = book.key();
        }
        feedback = "";
        sendScholar(copy ? "copy" : "write", key, count, minimum);
    }

    private void submitPersonalCopy() {
        if (waiting) return;
        BindingViewModel.BookRow book = copySelected();
        if (book == null) {
            feedbackError = true;
            feedback = text("error.book");
            return;
        }
        feedback = "";
        sendScholar("copy", book.key(), 0, 0);
    }

    private void stopPersonalCopy() {
        if (waiting) return;
        feedback = "";
        sendScholar("stopCopy", "", 0, 0);
    }

    private void clampPages() {
        int bookVisible = visibleBookRows();
        int bookPages = BindingViewModel.pageCount(books.size(), bookVisible);
        bookPage = BindingViewModel.clampPage(bookPage, bookPages);
        int orderVisible = visibleOrderRows();
        int orderPages = BindingViewModel.pageCount(orders.size(), orderVisible);
        orderPage = BindingViewModel.clampPage(orderPage, orderPages);
        int copyVisible = visibleCopyRows();
        int copyPages = BindingViewModel.pageCount(copyRows().size(), copyVisible);
        copyPage = BindingViewModel.clampPage(copyPage, copyPages);
        if (books.isEmpty()) {
            bookDetail = false;
            selectedBook = 0;
            chosenInlay = BindingViewModel.UNSELECTED;
            selectedBookStem = "";
        } else if (bookDetail) {
            selectedBook = Math.clamp(selectedBook, 0, books.size() - 1);
            selectedBookStem = books.get(selectedBook).keyStem();
        }
    }

    private BindingViewModel.BookRow selectedBook() {
        return selectedBook >= 0 && selectedBook < books.size() ? books.get(selectedBook) : null;
    }

    private BindingViewModel.OrderRow orderAt(int index) {
        return index >= 0 && index < orders.size() ? orders.get(index) : null;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void renderBackground(GuiGraphics gfx, int mx, int my, float partialTick) {
        super.renderBackground(gfx, mx, my, partialTick);
        INVENTORY.frame(gfx, left, top, panelWidth, panelHeight);
        INVENTORY.rule(gfx, left + 10, top + 20, panelWidth - 20);
    }

    @Override
    public void render(GuiGraphics gfx, int mouseX, int mouseY, float partialTick) {
        super.render(gfx, mouseX, mouseY, partialTick);
        drawHeader(gfx, mouseX, mouseY);
        drawTabs(gfx, mouseX, mouseY);
        if (copyOnly) {
            drawPersonalCopy(gfx, mouseX, mouseY);
        } else if (personal) {
            if (tab == TAB_BOOKS) {
                if (bookDetail) drawBookDetail(gfx, mouseX, mouseY);
                else drawBookList(gfx, mouseX, mouseY);
            } else if (tab == TAB_ORDERS) {
                drawOrders(gfx, mouseX, mouseY);
            } else {
                drawRules(gfx, mouseX, mouseY);
            }
        } else if (townTab == TOWN_WRITE) {
            drawTownWrite(gfx, mouseX, mouseY);
        } else if (townTab == TOWN_COPY) {
            drawTownCopy(gfx, mouseX, mouseY);
        } else if (rulesMode) {
            drawRules(gfx, mouseX, mouseY);
        } else if (bookDetail) {
            drawBookDetail(gfx, mouseX, mouseY);
        } else {
            drawBookList(gfx, mouseX, mouseY);
        }
        drawFooter(gfx, mouseX, mouseY);
        if (confirm != null) {
            gfx.pose().pushPose();
            gfx.pose().translate(0, 0, 300);
            drawConfirm(gfx, mouseX, mouseY);
            gfx.pose().popPose();
        }
        renderTooltips(gfx, mouseX, mouseY);
    }

    // ------------------------------------------------------------------
    // Shared drawing
    // ------------------------------------------------------------------

    private void drawHeader(GuiGraphics gfx, int mouseX, int mouseY) {
        int refreshW = 44;
        int refreshX = left + panelWidth - 6 - refreshW;
        int refreshY = top + 5;
        int titleAvail = Math.max(20, refreshX - 4 - (left + 6));
        String titleText = personal ? text(copyOnly ? "title.copy" : "title.personal")
                : Component.translatable("gui.bmfstown.production.kind.scholar").getString();
        drawFitted(gfx, titleText, left + 6, titleAvail, top + 8, TITLE, false);
        boolean hover = inBox(mouseX, mouseY, refreshX, refreshY, refreshW, 14);
        boolean enabled = !waiting;
        drawButton(gfx, refreshX, refreshY, refreshW, 14, hover, false, enabled);
        drawFitted(gfx, text("refresh"), refreshX + 2, refreshW - 4, refreshY + 3,
                enabled ? TEXT : INVENTORY.disabled(), true);
    }

    private int tabX(int index) {
        int gap = 2;
        int total = innerW();
        int count = Math.max(1, tabCount());
        int w = (total - gap * (count - 1)) / count;
        return innerX() + index * (w + gap);
    }

    private int tabW() {
        int gap = 2;
        int count = Math.max(1, tabCount());
        return (innerW() - gap * (count - 1)) / count;
    }

    private void drawTabs(GuiGraphics gfx, int mouseX, int mouseY) {
        if (copyOnly) return;
        int y = top + 23;
        for (int i = 0; i < tabCount(); i++) {
            int x = tabX(i);
            int w = tabW();
            boolean hover = inBox(mouseX, mouseY, x, y, w, 16);
            boolean active = personal ? tab == i : townTab == i;
            drawButton(gfx, x, y, w, 16, hover, active, true);
            String key;
            if (!personal) {
                key = i == TOWN_WRITE ? "tab.write" : i == TOWN_COPY ? "tab.copy" : "tab.bind";
            } else {
                key = i == TAB_BOOKS ? "tab.books" : "tab.orders";
            }
            drawFitted(gfx, text(key), x + 2, w - 4, y + 3,
                    active ? ResidentWorkPage.optionInk(true) : TEXT, true);
        }
    }

    private void drawFooter(GuiGraphics gfx, int mouseX, int mouseY) {
        int fy = footerY();
        boolean backHover = inBox(mouseX, mouseY, left + 8, fy, 62, BTN_H);
        drawButton(gfx, left + 8, fy, 62, BTN_H, backHover, false, true);
        drawFitted(gfx, text("back"), left + 10, 58, fy + 5, TEXT, true);
        int messageX = left + 76;
        if (isBindingDetail()) {
            int listX = left + 74;
            boolean listHover = inBox(mouseX, mouseY, listX, fy, 62, BTN_H);
            drawButton(gfx, listX, fy, 62, BTN_H, listHover, false, true);
            drawFitted(gfx, text("list_back"), listX + 2, 58, fy + 5, TEXT, true);
            messageX = left + 140;
        }
        int messageW = Math.max(1, left + panelWidth - 6 - messageX);
        if (!feedback.isEmpty()) {
            drawFitted(gfx, feedback, messageX, messageW, fy + 5, feedbackError ? NEGATIVE : POSITIVE, true);
        }
    }

    private void drawButton(GuiGraphics gfx, int x, int y, int w, int h,
                            boolean hover, boolean active, boolean enabled) {
        if (w < 2 || h < 2) return;
        if (enabled) {
            ResidentWorkPage.drawOption(gfx, x, y, w, h, hover, active);
        } else {
            INVENTORY.button(gfx, x, y, w, h, false, false);
        }
    }

    private void drawFitted(GuiGraphics gfx, String raw, int x, int width, int y,
                            int color, boolean centered) {
        if (raw == null || raw.isEmpty() || width <= 0) return;
        int available = Math.max(1, width);
        int measured = font.width(raw);
        if (measured <= available) {
            gfx.drawString(font, raw, centered ? x + (available - measured) / 2 : x, y, color, false);
            return;
        }
        float scale = (float) available / Math.max(1, measured);
        gfx.pose().pushPose();
        gfx.pose().translate(x, y + font.lineHeight * (1 - scale) / 2, 0);
        gfx.pose().scale(scale, scale, 1);
        gfx.drawString(font, raw, 0, 0, color, false);
        gfx.pose().popPose();
    }

    private static boolean inBox(double mouseX, double mouseY, int x, int y, int w, int h) {
        return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
    }

    private void drawPageHeader(GuiGraphics gfx, int mouseX, int mouseY, int count, int page, int pages) {
        int y = contentTop();
        int prevX = left + panelWidth - 6 - PAGE_BTN_W * 2 - 3;
        int nextX = prevX + PAGE_BTN_W + 3;
        String label = count == 0 ? "" : text(tab == TAB_BOOKS ? "books.page" : "orders.page",
                count, page + 1, pages);
        drawFitted(gfx, label, innerX(), Math.max(1, prevX - 3 - innerX()), y + 2, MUTED, false);
        boolean prevEnabled = page > 0;
        boolean nextEnabled = page + 1 < pages;
        boolean prevHover = prevEnabled && inBox(mouseX, mouseY, prevX, y, PAGE_BTN_W, 14);
        boolean nextHover = nextEnabled && inBox(mouseX, mouseY, nextX, y, PAGE_BTN_W, 14);
        drawButton(gfx, prevX, y, PAGE_BTN_W, 14, prevHover, false, prevEnabled);
        drawButton(gfx, nextX, y, PAGE_BTN_W, 14, nextHover, false, nextEnabled);
        drawFitted(gfx, text("previous"), prevX + 1, PAGE_BTN_W - 2, y + 3,
                prevEnabled ? TEXT : INVENTORY.disabled(), true);
        drawFitted(gfx, text("next"), nextX + 1, PAGE_BTN_W - 2, y + 3,
                nextEnabled ? TEXT : INVENTORY.disabled(), true);
    }

    private void drawPreview(GuiGraphics gfx, int x, int y, int w, int h,
                             ItemStack template, int inlay, String previewText) {
        INVENTORY.well(gfx, x, y, w, h);
        if (template == null || template.isEmpty()) {
            drawFitted(gfx, text("preview.empty"), x + 4, w - 8, y + (h - 9) / 2, MUTED, true);
            return;
        }
        int appearance = BindingViewModel.previewAppearance(template, inlay);
        int maxTextW = Math.max(8, w - 56);
        int textW = Math.max(8, Math.min(font.width(previewText), maxTextW));
        int textX = x + (w - textW) / 2;
        int textY = y + (h - 9) / 2;
        if (appearance > 0) {
            BindingArt.label(gfx, textX, textY, textW, 9, appearance);
        }
        drawFitted(gfx, previewText, textX, textW, textY, appearance > 0 ? 0xFFFFF3CF : TEXT, true);
    }

    private int[] materialOptions() {
        return BindingViewModel.materialOptions(personal);
    }

    // ------------------------------------------------------------------
    // Scholar copying / writing panels
    // ------------------------------------------------------------------

    private void drawActionButton(GuiGraphics gfx, int mouseX, int mouseY, String label, boolean enabled) {
        int actionTop = copyActionTop();
        boolean hover = enabled && inBox(mouseX, mouseY, innerX(), actionTop, innerW(), 20);
        drawButton(gfx, innerX(), actionTop, innerW(), 20, hover, true, enabled);
        drawFitted(gfx, label, innerX() + 3, innerW() - 6, actionTop + 6,
                enabled ? ResidentWorkPage.optionInk(true) : INVENTORY.disabled(), true);
    }

    private void drawCopyHeader(GuiGraphics gfx, int mouseX, int mouseY, int count, int page, int pages, int y) {
        int prevX = left + panelWidth - 6 - PAGE_BTN_W * 2 - 3;
        int nextX = prevX + PAGE_BTN_W + 3;
        String label = count == 0 ? "" : text("books.page", count, page + 1, pages);
        drawFitted(gfx, label, innerX(), Math.max(1, prevX - 3 - innerX()), y + 2, MUTED, false);
        boolean prevEnabled = page > 0;
        boolean nextEnabled = page + 1 < pages;
        boolean prevHover = prevEnabled && inBox(mouseX, mouseY, prevX, y, PAGE_BTN_W, 14);
        boolean nextHover = nextEnabled && inBox(mouseX, mouseY, nextX, y, PAGE_BTN_W, 14);
        drawButton(gfx, prevX, y, PAGE_BTN_W, 14, prevHover, false, prevEnabled);
        drawButton(gfx, nextX, y, PAGE_BTN_W, 14, nextHover, false, nextEnabled);
        drawFitted(gfx, text("previous"), prevX + 1, PAGE_BTN_W - 2, y + 3,
                prevEnabled ? TEXT : INVENTORY.disabled(), true);
        drawFitted(gfx, text("next"), nextX + 1, PAGE_BTN_W - 2, y + 3,
                nextEnabled ? TEXT : INVENTORY.disabled(), true);
    }

    private void drawCopyRows(GuiGraphics gfx, int mouseX, int mouseY, int visible) {
        List<BindingViewModel.BookRow> rows = copyRows();
        int start = BindingViewModel.pageStart(copyPage, visible);
        int y = copyRowsTop();
        for (int slot = 0; slot < visible; slot++) {
            int index = start + slot;
            if (index >= rows.size()) break;
            BindingViewModel.BookRow row = rows.get(index);
            int rowY = y + slot * ROW_BOOK_H;
            boolean hover = inBox(mouseX, mouseY, innerX(), rowY, innerW(), ROW_BOOK_H - 1);
            boolean selected = row.keyStem().equals(copyBookStem);
            INVENTORY.row(gfx, innerX(), rowY, innerW(), ROW_BOOK_H - 1, hover, selected);
            gfx.renderItem(row.stack(), innerX() + 4, rowY + 4);
            drawFitted(gfx, row.title(), innerX() + 24, innerW() - 28, rowY + 3, TITLE, false);
            String meta = text("book.meta.copy", row.authorOrUnknown(), row.placeOrDash());
            drawFitted(gfx, meta, innerX() + 24, innerW() - 28, rowY + 13, MUTED, false);
        }
    }

    private void drawPersonalCopy(GuiGraphics gfx, int mouseX, int mouseY) {
        int y = contentTop();
        boolean hasCurrent = !currentCopy.isEmpty();
        if (hasCurrent) {
            int stopW = 54;
            int stopX = innerX() + innerW() - stopW;
            drawFitted(gfx, text("copy.current", currentCopy), innerX(),
                    Math.max(1, innerW() - stopW - 4), y + 3, TEXT, false);
            boolean enabled = !waiting;
            boolean hover = enabled && inBox(mouseX, mouseY, stopX, y, stopW, 16);
            drawButton(gfx, stopX, y, stopW, 16, hover, false, enabled);
            drawFitted(gfx, text("copy.stop"), stopX + 2, stopW - 4, y + 4,
                    enabled ? TEXT : INVENTORY.disabled(), true);
        } else {
            drawFitted(gfx, text("copy.none"), innerX(), innerW(), y + 3, MUTED, true);
        }
        int headerY = copyHeaderY();
        int visible = visibleCopyRows();
        int pages = BindingViewModel.pageCount(shelfBooks.size(), visible);
        copyPage = BindingViewModel.clampPage(copyPage, pages);
        drawCopyHeader(gfx, mouseX, mouseY, shelfBooks.size(), copyPage, pages, headerY);
        if (shelfBooks.isEmpty()) {
            drawFitted(gfx, text("books.empty.copy"), innerX(), innerW(),
                    copyRowsTop() + 10, MUTED, true);
        } else {
            drawCopyRows(gfx, mouseX, mouseY, visible);
        }
        boolean enabled = !waiting && copySelected() != null;
        drawActionButton(gfx, mouseX, mouseY,
                text(hasCurrent ? "action.copy.change" : "action.copy.start"), enabled);
    }

    private void drawTownWrite(GuiGraphics gfx, int mouseX, int mouseY) {
        drawFitted(gfx, text(rulesMode ? "write.hint.rule" : "write.hint.order"),
                innerX(), innerW(), contentTop(), MUTED, false);
        drawFields(gfx, mouseX, mouseY);
        boolean enabled = !waiting;
        drawActionButton(gfx, mouseX, mouseY,
                text(rulesMode ? "action.write.rule" : "action.write.order"), enabled);
    }

    private void drawTownCopy(GuiGraphics gfx, int mouseX, int mouseY) {
        drawFitted(gfx, text(rulesMode ? "copy.hint.rule" : "copy.hint.order"),
                innerX(), innerW(), contentTop(), MUTED, false);
        drawFields(gfx, mouseX, mouseY);
        int headerY = copyHeaderY();
        int visible = visibleCopyRows();
        int pages = BindingViewModel.pageCount(books.size(), visible);
        copyPage = BindingViewModel.clampPage(copyPage, pages);
        drawCopyHeader(gfx, mouseX, mouseY, books.size(), copyPage, pages, headerY);
        if (books.isEmpty()) {
            drawFitted(gfx, text("books.empty.town"), innerX(), innerW(),
                    copyRowsTop() + 10, MUTED, true);
        } else {
            drawCopyRows(gfx, mouseX, mouseY, visible);
        }
        boolean enabled = !waiting && copySelected() != null;
        drawActionButton(gfx, mouseX, mouseY,
                text(rulesMode ? "action.copy.rule" : "action.copy.order"), enabled);
    }

    private void drawMaterialRow(GuiGraphics gfx, int x, int y, int w, int cellH,
                                 int selected, int mouseX, int mouseY) {
        int[] options = materialOptions();
        int gap = 2;
        int n = options.length;
        int cellW = (w - gap * (n - 1)) / n;
        if (cellW < 12) cellW = 12;
        boolean hovered = false;
        for (int i = 0; i < n; i++) {
            int value = options[i];
            int cx = x + i * (cellW + gap);
            boolean hover = inBox(mouseX, mouseY, cx, y, cellW, cellH);
            if (hover) hovered = true;
            drawButton(gfx, cx, y, cellW, cellH, hover, selected == value, !waiting);
            ItemStack icon = BindingViewModel.materialIcon(value);
            int iconX = cx + (cellW - 16) / 2;
            int iconY = y + (cellH - 16) / 2;
            gfx.renderItem(icon, iconX, iconY);
        }
        if (hovered) {
            int hoverIndex = -1;
            int rel = (int) Math.floor(mouseX - x);
            if (rel >= 0) {
                int step = cellW + gap;
                int index = rel / Math.max(1, step);
                if (index >= 0 && index < n) {
                    int cellStart = x + index * step;
                    if (mouseX < cellStart + cellW && mouseY >= y && mouseY < y + cellH) {
                        hoverIndex = index;
                    }
                }
            }
            if (hoverIndex >= 0) {
                gfx.renderTooltip(font, Component.translatable(BindingViewModel.materialKey(options[hoverIndex])),
                        mouseX, mouseY);
            }
        }
    }

    private void drawMaterialSummary(GuiGraphics gfx, int y, int selected) {
        String line;
        int color = TEXT;
        if (selected == BindingViewModel.UNSELECTED) {
            line = text("material.unselected");
            color = MUTED;
        } else if (selected == BindingViewModel.REMOVE) {
            line = text("material.summary.remove");
        } else {
            line = text("material.summary", BindingViewModel.materialName(selected));
        }
        drawFitted(gfx, line, innerX(), innerW(), y, color, true);
    }

    // ------------------------------------------------------------------
    // Books tab
    // ------------------------------------------------------------------

    private void drawBookList(GuiGraphics gfx, int mouseX, int mouseY) {
        int visible = visibleBookRows();
        int pages = BindingViewModel.pageCount(books.size(), visible);
        bookPage = BindingViewModel.clampPage(bookPage, pages);
        drawPageHeader(gfx, mouseX, mouseY, books.size(), bookPage, pages);
        if (books.isEmpty()) {
            drawFitted(gfx, text(personal ? "books.empty.personal" : "books.empty.town"),
                    innerX(), innerW(), contentTop() + 42, MUTED, true);
            return;
        }
        int start = BindingViewModel.pageStart(bookPage, visible);
        int y = rowsTop();
        for (int slot = 0; slot < visible; slot++) {
            int index = start + slot;
            if (index >= books.size()) break;
            BindingViewModel.BookRow row = books.get(index);
            int rowY = y + slot * ROW_BOOK_H;
            boolean hover = inBox(mouseX, mouseY, innerX(), rowY, innerW(), ROW_BOOK_H - 1);
            INVENTORY.row(gfx, innerX(), rowY, innerW(), ROW_BOOK_H - 1, hover, false);
            gfx.renderItem(row.stack(), innerX() + 4, rowY + 4);
            drawFitted(gfx, row.title(), innerX() + 24, innerW() - 28, rowY + 3, TITLE, false);
            String meta = text("book.meta", row.authorOrUnknown(), row.placeOrDash(), row.decoration());
            drawFitted(gfx, meta, innerX() + 24, innerW() - 28, rowY + 13, MUTED, false);
        }
    }

    private void drawBookDetail(GuiGraphics gfx, int mouseX, int mouseY) {
        BindingViewModel.BookRow book = selectedBook();
        if (book == null) {
            bookDetail = false;
            return;
        }
        int y = contentTop();
        boolean tight = contentBottom() - contentTop() < 150;
        int lineGap = tight ? 9 : 10;
        drawFitted(gfx, book.title(), innerX(), innerW(), y, TITLE, false);
        drawFitted(gfx, text("book.author", book.authorOrUnknown()),
                innerX(), innerW(), y + lineGap, TEXT, false);
        drawFitted(gfx, text("book.place", book.placeOrDash()),
                innerX(), innerW(), y + lineGap * 2, MUTED, false);
        drawFitted(gfx, text("book.deco", book.decoration()),
                innerX(), innerW(), y + lineGap * 3, MUTED, false);

        int previewTop = y + lineGap * 4 + 2;
        int previewH = tight ? 20 : 28;
        drawPreview(gfx, innerX(), previewTop, innerW(), previewH,
                book.stack(), chosenInlay, book.title());

        int materialTop = previewTop + previewH + 4;
        drawMaterialRow(gfx, innerX(), materialTop, innerW(), 18, chosenInlay, mouseX, mouseY);
        drawMaterialSummary(gfx, materialTop + 21, chosenInlay);

        int actionTop = contentBottom() - 20;
        boolean enabled = chosenInlay != BindingViewModel.UNSELECTED && !waiting;
        boolean hover = enabled && inBox(mouseX, mouseY, innerX(), actionTop, innerW(), 20);
        drawButton(gfx, innerX(), actionTop, innerW(), 20, hover, true, enabled);
        drawFitted(gfx, text(personal ? "action.order.personal" : "action.order.town"),
                innerX() + 3, innerW() - 6, actionTop + 6,
                enabled ? ResidentWorkPage.optionInk(true) : INVENTORY.disabled(), true);
    }

    // ------------------------------------------------------------------
    // Orders tab
    // ------------------------------------------------------------------

    private record RowButtons(int cancelX, int claimX, int btnW, int btnY, int btnH) {}

    private RowButtons orderButtons(int rowX, int rowY, int rowW) {
        int btnW = 40;
        int btnH = 16;
        int btnY = rowY + 3;
        int right = rowX + rowW - 4;
        int claimX = right - btnW;
        int cancelX = personal ? claimX - 3 - btnW : claimX;
        return new RowButtons(cancelX, claimX, btnW, btnY, btnH);
    }

    private void drawOrders(GuiGraphics gfx, int mouseX, int mouseY) {
        int visible = visibleOrderRows();
        int pages = BindingViewModel.pageCount(orders.size(), visible);
        orderPage = BindingViewModel.clampPage(orderPage, pages);
        drawPageHeader(gfx, mouseX, mouseY, orders.size(), orderPage, pages);
        if (orders.isEmpty()) {
            drawFitted(gfx, text("orders.empty"), innerX(), innerW(), contentTop() + 42, MUTED, true);
            return;
        }
        int start = BindingViewModel.pageStart(orderPage, visible);
        int y = rowsTop();
        for (int slot = 0; slot < visible; slot++) {
            int index = start + slot;
            if (index >= orders.size()) break;
            BindingViewModel.OrderRow row = orders.get(index);
            int rowY = y + slot * ROW_ORDER_H;
            boolean hover = inBox(mouseX, mouseY, innerX(), rowY, innerW(), ROW_ORDER_H - 1);
            INVENTORY.row(gfx, innerX(), rowY, innerW(), ROW_ORDER_H - 1, hover, false);
            RowButtons r = orderButtons(innerX(), rowY, innerW());
            int labelX = innerX() + 5;
            int labelW = Math.max(1, r.cancelX() - 4 - labelX);
            drawFitted(gfx, row.label(), labelX, labelW, rowY + 7, TEXT, false);
            boolean cancelEnabled = !waiting && row.canCancel();
            boolean cancelHover = cancelEnabled && inBox(mouseX, mouseY,
                    r.cancelX(), r.btnY(), r.btnW(), r.btnH());
            drawButton(gfx, r.cancelX(), r.btnY(), r.btnW(), r.btnH(), cancelHover, false, cancelEnabled);
            drawFitted(gfx, text("orders.cancel"), r.cancelX() + 2, r.btnW() - 4, r.btnY() + 4,
                    cancelEnabled ? TEXT : INVENTORY.disabled(), true);
            if (personal) {
                boolean claimEnabled = !waiting && row.canClaim();
                boolean claimHover = claimEnabled && inBox(mouseX, mouseY,
                        r.claimX(), r.btnY(), r.btnW(), r.btnH());
                drawButton(gfx, r.claimX(), r.btnY(), r.btnW(), r.btnH(), claimHover, false, claimEnabled);
                drawFitted(gfx, text("orders.claim"), r.claimX() + 2, r.btnW() - 4, r.btnY() + 4,
                        claimEnabled ? TEXT : INVENTORY.disabled(), true);
            }
        }
    }

    // ------------------------------------------------------------------
    // Long-term rules tab (bookkeeper only)
    // ------------------------------------------------------------------

    private static final int[] RULE_THEMES = {
            BookBinding.Theme.ORDINARY.ordinal(), BookBinding.Theme.ALCHEMY.ordinal(),
            BookBinding.Theme.KNOWLEDGE.ordinal(), BookBinding.Theme.HORROR.ordinal()
    };

    private void drawRules(GuiGraphics gfx, int mouseX, int mouseY) {
        int y = contentTop();
        drawFitted(gfx, text("rules.hint"), innerX(), innerW(), y, MUTED, false);
        int catY = y + 13;
        int gap = 2;
        int catW = (innerW() - gap * 3) / 4;
        int catH = 18;
        for (int i = 0; i < RULE_THEMES.length; i++) {
            int theme = RULE_THEMES[i];
            int cx = innerX() + i * (catW + gap);
            boolean hover = inBox(mouseX, mouseY, cx, catY, catW, catH);
            boolean active = ruleTheme == theme;
            drawButton(gfx, cx, catY, catW, catH, hover, active, !waiting);
            drawFitted(gfx, BindingViewModel.themeShortName(theme), cx + 2, catW - 4, catY + 5,
                    active ? ResidentWorkPage.optionInk(true) : TEXT, true);
        }
        int actionTop = contentBottom() - 20;
        int previewTop = catY + catH + 4;
        int previewMax = actionTop - previewTop - 12 - 18 - 3 - 10 - 8;
        int previewH = Math.clamp(previewMax, 20, 32);
        String previewLabel = BindingViewModel.themeName(ruleTheme) + " · "
                + (ruleInlay == BindingViewModel.UNSELECTED ? "?" : BindingViewModel.materialName(ruleInlay));
        drawPreview(gfx, innerX(), previewTop, innerW(), previewH,
                sampleBook(ruleTheme), ruleInlay, previewLabel);

        int materialTop = previewTop + previewH + 4;
        drawMaterialRow(gfx, innerX(), materialTop, innerW(), 18, ruleInlay, mouseX, mouseY);
        drawMaterialSummary(gfx, materialTop + 21, ruleInlay);

        boolean enabled = ruleInlay != BindingViewModel.UNSELECTED && !waiting;
        boolean hover = enabled && inBox(mouseX, mouseY, innerX(), actionTop, innerW(), 20);
        drawButton(gfx, innerX(), actionTop, innerW(), 20, hover, true, enabled);
        drawFitted(gfx, text("action.rule"), innerX() + 3, innerW() - 6, actionTop + 6,
                enabled ? ResidentWorkPage.optionInk(true) : INVENTORY.disabled(), true);
    }

    private static ItemStack sampleBook(int themeOrdinal) {
        BookDraft draft = switch (themeOrdinal) {
            case 2 -> new BookDraft.Unlock("unlock.alchemy.haste");
            case 3 -> new BookDraft.Perk("warrior_missile_guard", "warrior", 0, 30);
            case 4 -> new BookDraft.Unlock("horror_glow_lichen#1");
            default -> new BookDraft.Idle(1L);
        };
        ItemStack stack = new ItemStack(ModItems.FINISHED_BOOK.get());
        stack.set(ModDataComponents.BOOK_CONTENT.get(),
                new BookContent(new UUID(0L, 0L), List.of("Preview"), draft, 1L, 1L, true, false));
        return stack;
    }

    // ------------------------------------------------------------------
    // Confirmation overlay
    // ------------------------------------------------------------------

    private void drawConfirm(GuiGraphics gfx, int mouseX, int mouseY) {
        int[] layout = confirmLayout();
        int mx = layout[0], my = layout[1], mw = layout[2], mh = layout[3], footer = layout[4];
        gfx.fill(0, 0, width, height, 0x88000000);
        INVENTORY.frame(gfx, mx, my, mw, mh);
        drawFitted(gfx, text("confirm.title." + confirm.kind()),
                mx + 8, mw - 16, my + 7, TITLE, true);
        INVENTORY.rule(gfx, mx + 10, my + 18, mw - 20);
        int lineY = my + 23;
        for (FormattedCharSequence line : font.split(confirm.message(), Math.max(20, mw - 20))) {
            if (lineY + 9 > footer - 4) break;
            gfx.drawString(font, line, mx + 10, lineY, TEXT, false);
            lineY += 10;
        }
        int inner = mw - 20;
        int half = (inner - 6) / 2;
        int noW = half;
        int yesW = inner - 6 - half;
        int noX = mx + 10;
        int yesX = noX + noW + 6;
        boolean noHover = inBox(mouseX, mouseY, noX, footer, noW, BTN_H);
        boolean yesHover = inBox(mouseX, mouseY, yesX, footer, yesW, BTN_H);
        drawButton(gfx, noX, footer, noW, BTN_H, noHover, false, true);
        drawButton(gfx, yesX, footer, yesW, BTN_H, yesHover, true, true);
        drawFitted(gfx, text("confirm.no"), noX + 2, noW - 4, footer + 5, TEXT, true);
        drawFitted(gfx, text("confirm.yes"), yesX + 2, yesW - 4, footer + 5,
                ResidentWorkPage.optionInk(true), true);
    }

    private int[] confirmLayout() {
        int mw = Math.min(300, Math.max(120, width - 12));
        int lines = confirm == null ? 1
                : font.split(confirm.message(), Math.max(20, mw - 20)).size();
        int mh = Math.min(height - 8, Math.max(76, 54 + lines * 10));
        int mx = (width - mw) / 2;
        int my = (height - mh) / 2;
        return new int[]{mx, my, mw, mh, my + mh - 25};
    }

    private void openOrderConfirm(BindingViewModel.BookRow book) {
        if (chosenInlay == BindingViewModel.UNSELECTED) return;
        String title = book.title();
        Component message;
        if (chosenInlay == BindingViewModel.REMOVE) {
            message = tr("confirm.remove", title);
        } else if (chosenInlay == BindingViewModel.RANDOM) {
            message = tr("confirm.random", title);
        } else {
            message = tr("confirm.order", title, BindingViewModel.materialName(chosenInlay));
        }
        confirm = new PendingConfirm("order", book.key(), title,
                BookBinding.theme(book.stack()).ordinal(), chosenInlay, message);
        feedback = "";
    }

    private void openRuleConfirm() {
        if (ruleInlay == BindingViewModel.UNSELECTED) return;
        Component message;
        if (ruleInlay == BindingViewModel.REMOVE) {
            message = tr("confirm.rule_remove", BindingViewModel.themeName(ruleTheme));
        } else {
            message = tr("confirm.rule", BindingViewModel.themeName(ruleTheme),
                    BindingViewModel.materialName(ruleInlay));
        }
        confirm = new PendingConfirm("rule", "", BindingViewModel.themeName(ruleTheme),
                ruleTheme, ruleInlay, message);
        feedback = "";
    }

    private void openCancelConfirm(BindingViewModel.OrderRow row) {
        confirm = new PendingConfirm("cancel", row.key(), row.label(), 0, 0,
                tr("confirm.cancel", row.label()));
        feedback = "";
    }

    // ------------------------------------------------------------------
    // Tooltips
    // ------------------------------------------------------------------

    private void renderTooltips(GuiGraphics gfx, int mouseX, int mouseY) {
        if (confirm != null) return;
        if (isCopyList()) {
            int visible = visibleCopyRows();
            int start = BindingViewModel.pageStart(copyPage, visible);
            List<BindingViewModel.BookRow> rows = copyRows();
            int rowsTop = copyRowsTop();
            for (int slot = 0; slot < visible; slot++) {
                int index = start + slot;
                if (index >= rows.size()) break;
                int rowY = rowsTop + slot * ROW_BOOK_H;
                if (!inBox(mouseX, mouseY, innerX(), rowY, innerW(), ROW_BOOK_H - 1)) continue;
                BindingViewModel.BookRow row = rows.get(index);
                String full = text("tooltip.copy", row.title(), row.authorOrUnknown(), row.placeOrDash());
                tooltip(gfx, full, mouseX, mouseY);
                return;
            }
            return;
        }
        if (isBindingBooksTab() && !bookDetail) {
            int visible = visibleBookRows();
            int start = BindingViewModel.pageStart(bookPage, visible);
            for (int slot = 0; slot < visible; slot++) {
                int index = start + slot;
                if (index >= books.size()) break;
                int rowY = rowsTop() + slot * ROW_BOOK_H;
                if (!inBox(mouseX, mouseY, innerX(), rowY, innerW(), ROW_BOOK_H - 1)) continue;
                BindingViewModel.BookRow row = books.get(index);
                String full = text("tooltip.book", row.title(), row.authorOrUnknown(),
                        row.placeOrDash(), row.decoration());
                tooltip(gfx, full, mouseX, mouseY);
                return;
            }
        } else if (personal && !copyOnly && tab == TAB_ORDERS) {
            int visible = visibleOrderRows();
            int start = BindingViewModel.pageStart(orderPage, visible);
            for (int slot = 0; slot < visible; slot++) {
                int index = start + slot;
                if (index >= orders.size()) break;
                int rowY = rowsTop() + slot * ROW_ORDER_H;
                BindingViewModel.OrderRow row = orders.get(index);
                RowButtons r = orderButtons(innerX(), rowY, innerW());
                if (!inBox(mouseX, mouseY, innerX() + 5, rowY,
                        Math.max(1, r.cancelX() - 8 - innerX()), ROW_ORDER_H - 1)) continue;
                tooltip(gfx, row.label(), mouseX, mouseY);
                return;
            }
        }
    }

    private void tooltip(GuiGraphics gfx, String full, int mouseX, int mouseY) {
        if (full == null || full.isEmpty()) return;
        int wrap = Math.max(60, Math.min(220, width - 30));
        gfx.renderTooltip(font, font.split(Component.literal(full), wrap), mouseX, mouseY);
    }

    // ------------------------------------------------------------------
    // Clicking / scrolling / keys
    // ------------------------------------------------------------------

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (UiNavigation.inventoryMouse(minecraft, button)) {
            if (confirm == null) onClose();
            return true;
        }
        if (button != 0) return true;
        if (confirm != null) {
            clickConfirm(mouseX, mouseY);
            return true;
        }
        if (isTownWrite() || isTownCopy()) {
            int field = fieldAt(mouseX, mouseY);
            if (field >= 0) {
                activeField = field;
                feedback = "";
                return true;
            }
        }
        activeField = -1;
        if (clickHeader(mouseX, mouseY)) return true;
        if (clickTabs(mouseX, mouseY)) return true;
        if (clickFooter(mouseX, mouseY)) return true;
        if (copyOnly) {
            clickPersonalCopy(mouseX, mouseY);
            return true;
        }
        if (personal) {
            if (tab == TAB_BOOKS) {
                if (bookDetail) clickBookDetail(mouseX, mouseY);
                else clickBookList(mouseX, mouseY);
            } else if (tab == TAB_ORDERS) {
                clickOrders(mouseX, mouseY);
            } else {
                clickRules(mouseX, mouseY);
            }
            return true;
        }
        if (townTab == TOWN_WRITE) {
            if (!waiting && inBox(mouseX, mouseY, innerX(), copyActionTop(), innerW(), 20)) {
                submitTownScholar(false);
            }
        } else if (townTab == TOWN_COPY) {
            clickTownCopy(mouseX, mouseY);
        } else if (rulesMode) {
            clickRules(mouseX, mouseY);
        } else {
            if (bookDetail) clickBookDetail(mouseX, mouseY);
            else clickBookList(mouseX, mouseY);
        }
        return true;
    }

    private boolean clickHeader(double mouseX, double mouseY) {
        int refreshW = 44;
        int refreshX = left + panelWidth - 6 - refreshW;
        int refreshY = top + 5;
        if (inBox(mouseX, mouseY, refreshX, refreshY, refreshW, 14)) {
            if (!waiting) {
                feedback = "";
                pendingAction = "open";
                waiting = true;
                BindingNetwork.send(handle, personal, BindingViewModel.request("open", "", 0, 0));
            }
            return true;
        }
        return false;
    }

    private boolean clickTabs(double mouseX, double mouseY) {
        if (copyOnly) return false;
        int y = top + 23;
        for (int i = 0; i < tabCount(); i++) {
            if (inBox(mouseX, mouseY, tabX(i), y, tabW(), 16)) {
                if (personal) {
                    if (tab != i) {
                        tab = i;
                        feedback = "";
                    }
                } else if (townTab != i) {
                    townTab = i;
                    feedback = "";
                    bookDetail = false;
                    chosenInlay = BindingViewModel.UNSELECTED;
                    selectedBookStem = "";
                }
                return true;
            }
        }
        return false;
    }

    private boolean clickFooter(double mouseX, double mouseY) {
        int fy = footerY();
        if (inBox(mouseX, mouseY, left + 8, fy, 62, BTN_H)) {
            onClose();
            return true;
        }
        if (isBindingDetail()
                && inBox(mouseX, mouseY, left + 74, fy, 62, BTN_H)) {
            bookDetail = false;
            chosenInlay = BindingViewModel.UNSELECTED;
            selectedBookStem = "";
            feedback = "";
            return true;
        }
        return false;
    }

    private void clickCopyHeader(double mouseX, double mouseY) {
        int headerY = copyHeaderY();
        int nextX = left + panelWidth - 6 - PAGE_BTN_W;
        int prevX = nextX - PAGE_BTN_W - 3;
        int pages = BindingViewModel.pageCount(copyRows().size(), visibleCopyRows());
        if (inBox(mouseX, mouseY, prevX, headerY, PAGE_BTN_W, 14)) {
            if (copyPage > 0) copyPage--;
            return;
        }
        if (inBox(mouseX, mouseY, nextX, headerY, PAGE_BTN_W, 14)) {
            if (copyPage + 1 < pages) copyPage++;
        }
    }

    private boolean clickCopyRow(double mouseX, double mouseY) {
        int visible = visibleCopyRows();
        int start = BindingViewModel.pageStart(copyPage, visible);
        List<BindingViewModel.BookRow> rows = copyRows();
        int y = copyRowsTop();
        for (int slot = 0; slot < visible; slot++) {
            int index = start + slot;
            if (index >= rows.size()) break;
            int rowY = y + slot * ROW_BOOK_H;
            if (inBox(mouseX, mouseY, innerX(), rowY, innerW(), ROW_BOOK_H - 1)) {
                copyBookStem = rows.get(index).keyStem();
                feedback = "";
                return true;
            }
        }
        return false;
    }

    private void clickPersonalCopy(double mouseX, double mouseY) {
        int y = contentTop();
        if (!currentCopy.isEmpty()) {
            int stopW = 54;
            int stopX = innerX() + innerW() - stopW;
            if (inBox(mouseX, mouseY, stopX, y, stopW, 16)) {
                if (!waiting) stopPersonalCopy();
                return;
            }
        }
        clickCopyHeader(mouseX, mouseY);
        if (inBox(mouseX, mouseY, innerX(), copyActionTop(), innerW(), 20)) {
            if (!waiting && copySelected() != null) submitPersonalCopy();
            return;
        }
        clickCopyRow(mouseX, mouseY);
    }

    private void clickTownCopy(double mouseX, double mouseY) {
        clickCopyHeader(mouseX, mouseY);
        if (inBox(mouseX, mouseY, innerX(), copyActionTop(), innerW(), 20)) {
            if (!waiting && copySelected() != null) submitTownScholar(true);
            return;
        }
        clickCopyRow(mouseX, mouseY);
    }

    private void clickBookList(double mouseX, double mouseY) {
        int visible = visibleBookRows();
        int pages = BindingViewModel.pageCount(books.size(), visible);
        int headerY = contentTop();
        int nextX = left + panelWidth - 6 - PAGE_BTN_W;
        int prevX = nextX - PAGE_BTN_W - 3;
        if (inBox(mouseX, mouseY, prevX, headerY, PAGE_BTN_W, 14)) {
            if (bookPage > 0) bookPage--;
            return;
        }
        if (inBox(mouseX, mouseY, nextX, headerY, PAGE_BTN_W, 14)) {
            if (bookPage + 1 < pages) bookPage++;
            return;
        }
        int start = BindingViewModel.pageStart(bookPage, visible);
        for (int slot = 0; slot < visible; slot++) {
            int index = start + slot;
            if (index >= books.size()) break;
            int rowY = rowsTop() + slot * ROW_BOOK_H;
            if (inBox(mouseX, mouseY, innerX(), rowY, innerW(), ROW_BOOK_H - 1)) {
                selectedBook = index;
                selectedBookStem = books.get(index).keyStem();
                chosenInlay = BindingViewModel.UNSELECTED;
                bookDetail = true;
                feedback = "";
                return;
            }
        }
    }

    private void clickBookDetail(double mouseX, double mouseY) {
        BindingViewModel.BookRow book = selectedBook();
        if (book == null) return;
        boolean tight = contentBottom() - contentTop() < 150;
        int lineGap = tight ? 9 : 10;
        int previewTop = contentTop() + lineGap * 4 + 2;
        int previewH = tight ? 20 : 28;
        int materialTop = previewTop + previewH + 4;
        int[] options = materialOptions();
        int gap = 2;
        int cellW = (innerW() - gap * (options.length - 1)) / options.length;
        if (cellW < 12) cellW = 12;
        for (int i = 0; i < options.length; i++) {
            int cx = innerX() + i * (cellW + gap);
            if (inBox(mouseX, mouseY, cx, materialTop, cellW, 18)) {
                if (!waiting) {
                    chosenInlay = options[i];
                    feedback = "";
                }
                return;
            }
        }
        int actionTop = contentBottom() - 20;
        if (inBox(mouseX, mouseY, innerX(), actionTop, innerW(), 20)) {
            if (chosenInlay != BindingViewModel.UNSELECTED && !waiting) {
                openOrderConfirm(book);
            }
        }
    }

    private void clickOrders(double mouseX, double mouseY) {
        int visible = visibleOrderRows();
        int pages = BindingViewModel.pageCount(orders.size(), visible);
        int headerY = contentTop();
        int nextX = left + panelWidth - 6 - PAGE_BTN_W;
        int prevX = nextX - PAGE_BTN_W - 3;
        if (inBox(mouseX, mouseY, prevX, headerY, PAGE_BTN_W, 14)) {
            if (orderPage > 0) orderPage--;
            return;
        }
        if (inBox(mouseX, mouseY, nextX, headerY, PAGE_BTN_W, 14)) {
            if (orderPage + 1 < pages) orderPage++;
            return;
        }
        int start = BindingViewModel.pageStart(orderPage, visible);
        for (int slot = 0; slot < visible; slot++) {
            int index = start + slot;
            if (index >= orders.size()) break;
            BindingViewModel.OrderRow row = orders.get(index);
            int rowY = rowsTop() + slot * ROW_ORDER_H;
            RowButtons r = orderButtons(innerX(), rowY, innerW());
            if (inBox(mouseX, mouseY, r.cancelX(), r.btnY(), r.btnW(), r.btnH())) {
                if (!waiting && row.canCancel()) openCancelConfirm(row);
                return;
            }
            if (personal && inBox(mouseX, mouseY, r.claimX(), r.btnY(), r.btnW(), r.btnH())) {
                if (!waiting && row.canClaim()) {
                    feedback = "";
                    send("claim", row.key(), 0, 0);
                }
                return;
            }
        }
    }

    private void clickRules(double mouseX, double mouseY) {
        int y = contentTop();
        int catY = y + 13;
        int gap = 2;
        int catW = (innerW() - gap * 3) / 4;
        for (int i = 0; i < RULE_THEMES.length; i++) {
            int cx = innerX() + i * (catW + gap);
            if (inBox(mouseX, mouseY, cx, catY, catW, 18)) {
                if (!waiting && ruleTheme != RULE_THEMES[i]) {
                    ruleTheme = RULE_THEMES[i];
                    feedback = "";
                }
                return;
            }
        }
        int actionTop = contentBottom() - 20;
        int previewTop = catY + 18 + 4;
        int previewMax = actionTop - previewTop - 12 - 18 - 3 - 10 - 8;
        int previewH = Math.clamp(previewMax, 20, 32);
        int materialTop = previewTop + previewH + 4;
        int[] options = materialOptions();
        int cellW = (innerW() - gap * (options.length - 1)) / options.length;
        if (cellW < 12) cellW = 12;
        for (int i = 0; i < options.length; i++) {
            int cx = innerX() + i * (cellW + gap);
            if (inBox(mouseX, mouseY, cx, materialTop, cellW, 18)) {
                if (!waiting) {
                    ruleInlay = options[i];
                    feedback = "";
                }
                return;
            }
        }
        if (inBox(mouseX, mouseY, innerX(), actionTop, innerW(), 20)) {
            if (ruleInlay != BindingViewModel.UNSELECTED && !waiting) openRuleConfirm();
        }
    }

    private void clickConfirm(double mouseX, double mouseY) {
        int[] layout = confirmLayout();
        int mx = layout[0], mw = layout[2], footer = layout[4];
        int inner = mw - 20;
        int half = (inner - 6) / 2;
        int noW = half;
        int yesW = inner - 6 - half;
        int noX = mx + 10;
        int yesX = noX + noW + 6;
        if (inBox(mouseX, mouseY, noX, footer, noW, BTN_H)) {
            confirm = null;
            return;
        }
        if (!inBox(mouseX, mouseY, yesX, footer, yesW, BTN_H)) return;
        PendingConfirm pending = confirm;
        confirm = null;
        if (pending == null) return;
        switch (pending.kind()) {
            case "order" -> send("order", pending.key(), pending.theme(), pending.inlay());
            case "rule" -> sendRule(pending.theme(), pending.inlay());
            case "cancel" -> send("cancel", pending.key(), 0, 0);
            default -> { }
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (scrollY == 0) return true;
        int direction = scrollY > 0 ? -1 : 1;
        if (isCopyList()) {
            int pages = BindingViewModel.pageCount(copyRows().size(), visibleCopyRows());
            copyPage = BindingViewModel.clampPage(copyPage + direction, pages);
        } else if (isBindingBooksTab() && !bookDetail) {
            int pages = BindingViewModel.pageCount(books.size(), visibleBookRows());
            bookPage = BindingViewModel.clampPage(bookPage + direction, pages);
        } else if (personal && !copyOnly && tab == TAB_ORDERS) {
            int pages = BindingViewModel.pageCount(orders.size(), visibleOrderRows());
            orderPage = BindingViewModel.clampPage(orderPage + direction, pages);
        }
        return true;
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if (activeField >= 0 && (isTownWrite() || isTownCopy())) {
            if (Character.isDigit(codePoint)) {
                appendDigit(codePoint);
                return true;
            }
            return false;
        }
        return super.charTyped(codePoint, modifiers);
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (activeField >= 0 && (isTownWrite() || isTownCopy())) {
            if (key == GLFW.GLFW_KEY_BACKSPACE) {
                String current = fieldValue(activeField);
                if (!current.isEmpty()) {
                    setFieldValue(activeField, current.substring(0, current.length() - 1));
                }
                feedback = "";
                return true;
            }
            if (key == GLFW.GLFW_KEY_ESCAPE || key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
                activeField = -1;
                return true;
            }
        }
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            if (confirm != null) {
                confirm = null;
            } else if (isBindingDetail()) {
                bookDetail = false;
                chosenInlay = BindingViewModel.UNSELECTED;
                selectedBookStem = "";
                feedback = "";
            } else {
                onClose();
            }
            return true;
        }
        if (UiNavigation.inventoryKey(minecraft, key, scanCode)) {
            if (confirm == null) onClose();
            return true;
        }
        return super.keyPressed(key, scanCode, modifiers);
    }

    @Override
    public void onClose() {
        // The parent screen owns the still-open container/menu. Never close it here:
        // personal binding requests keep validating against that live ResidentMenu.
        if (parent != null) {
            minecraft.setScreen(parent);
        } else {
            super.onClose();
        }
    }
}

/**
 * Pure view-model and request helpers kept free of client-only superclasses so
 * the corresponding GameTest can exercise the same parsing and layout rules.
 */
final class BindingViewModel {
    static final int RANDOM = -1;
    static final int REMOVE = 0;
    static final int UNSELECTED = -2;
    private static final int[] PERSONAL_MATERIALS = {0, 1, 2, 3, 4, 5, 6, 7};
    private static final int[] TOWN_MATERIALS = {-1, 0, 1, 2, 3, 4, 5, 6, 7};

    record BookRow(String key, ItemStack stack, String place) {
        String keyStem() {
            return BindingViewModel.keyStem(key);
        }

        String title() {
            return BindingViewModel.title(stack);
        }

        String author() {
            return BindingViewModel.author(stack);
        }

        String authorOrUnknown() {
            String value = author();
            return value.isEmpty()
                    ? Component.translatable("gui.bmfstown.binding.book.author.unknown").getString() : value;
        }

        String placeOrDash() {
            return place == null || place.isEmpty()
                    ? Component.translatable("gui.bmfstown.binding.place.dash").getString() : place;
        }

        String decoration() {
            return BindingViewModel.decoration(stack);
        }
    }

    record OrderRow(String key, String label, boolean canCancel, boolean canClaim, boolean rule) {}

    private BindingViewModel() {}

    static List<BookRow> readBooks(CompoundTag data, HolderLookup.Provider registries) {
        return readBookList(data, "Books", registries);
    }

    static List<BookRow> readBookList(CompoundTag data, String field, HolderLookup.Provider registries) {
        if (data == null || registries == null) return List.of();
        ListTag list = data.getList(field, Tag.TAG_COMPOUND);
        List<BookRow> result = new ArrayList<>();
        for (Tag raw : list) {
            if (!(raw instanceof CompoundTag row)) continue;
            String key = row.getString("Key");
            if (key.isEmpty() || !row.contains("Stack", Tag.TAG_COMPOUND)) continue;
            ItemStack stack = ItemStack.parseOptional(registries, row.getCompound("Stack"));
            if (stack.isEmpty()) continue;
            result.add(new BookRow(key, stack, row.getString("Place")));
        }
        return List.copyOf(result);
    }

    static List<OrderRow> readOrders(CompoundTag data, boolean personal) {
        if (data == null) return List.of();
        ListTag list = data.getList("Orders", Tag.TAG_COMPOUND);
        List<OrderRow> result = new ArrayList<>();
        for (Tag raw : list) {
            if (!(raw instanceof CompoundTag row)) continue;
            String key = row.getString("Key");
            if (key.isEmpty()) continue;
            String label = row.getString("Label");
            boolean canCancel = row.contains("CanCancel", Tag.TAG_BYTE) ? row.getBoolean("CanCancel")
                    : row.contains("Cancel", Tag.TAG_BYTE) ? row.getBoolean("Cancel") : true;
            boolean canClaim = row.contains("CanClaim", Tag.TAG_BYTE) ? row.getBoolean("CanClaim")
                    : row.contains("Claimable", Tag.TAG_BYTE) ? row.getBoolean("Claimable") : personal;
            boolean rule = "rule".equals(row.getString("Type"));
            result.add(new OrderRow(key, label, canCancel, canClaim, rule));
        }
        return List.copyOf(result);
    }

    static String keyStem(String key) {
        if (key == null) return "";
        int cut = key.lastIndexOf(':');
        return cut < 0 ? key : key.substring(0, cut);
    }

    static CompoundTag request(String action, String key, int theme, int inlay) {
        CompoundTag tag = new CompoundTag();
        tag.putString("Action", action == null ? "" : action);
        tag.putString("Key", key == null ? "" : key);
        tag.putInt("Theme", theme);
        tag.putInt("Inlay", inlay);
        return tag;
    }

    static CompoundTag ruleRequest(int theme, int inlay, boolean replace) {
        CompoundTag tag = request("rule", "", theme, inlay);
        if (replace) tag.putBoolean("Replace", true);
        return tag;
    }

    static CompoundTag copyRequest(String action, String key, int count, int minimum) {
        CompoundTag tag = request(action, key, 0, 0);
        tag.putInt("Count", count);
        tag.putInt("Minimum", minimum);
        return tag;
    }

    static final int MIN_BOUND = 1;
    static final int MAX_BOUND = 999;

    static boolean validCount(int value) {
        return value >= MIN_BOUND && value <= MAX_BOUND;
    }

    static int[] materialOptions(boolean personal) {
        return (personal ? PERSONAL_MATERIALS : TOWN_MATERIALS).clone();
    }

    static boolean validMaterial(boolean personal, int inlay) {
        if (inlay < (personal ? 0 : -1) || inlay >= BookBinding.Inlay.values().length) return false;
        return true;
    }

    static int previewInlay(int selected, int existing) {
        if (selected >= 0 && selected < BookBinding.Inlay.values().length) return selected;
        if (selected == RANDOM) return BookBinding.Inlay.EMERALD.ordinal();
        if (existing >= 0 && existing < BookBinding.Inlay.values().length) return existing;
        return 0;
    }

    static int previewAppearance(ItemStack stack, int selectedInlay) {
        if (stack == null || stack.isEmpty()) return 0;
        BookBinding.Inlay[] all = BookBinding.Inlay.values();
        int existing = BookBinding.inlay(stack).ordinal();
        int index = previewInlay(selectedInlay, existing);
        ItemStack copy = stack.copy();
        BookBinding.set(copy, all[Math.clamp(index, 0, all.length - 1)]);
        return BookBinding.appearance(copy);
    }

    static ItemStack materialIcon(int inlay) {
        if (inlay == RANDOM) return new ItemStack(Items.ENCHANTED_BOOK);
        if (inlay == REMOVE) return new ItemStack(Items.SHEARS);
        BookBinding.Inlay[] all = BookBinding.Inlay.values();
        if (inlay <= 0 || inlay >= all.length) return new ItemStack(Items.BARRIER);
        return new ItemStack(BookBinding.material(all[inlay]));
    }

    static String title(ItemStack stack) {
        return stack == null || stack.isEmpty() ? "" : stack.getHoverName().getString();
    }

    static String author(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return "";
        BookContent content = stack.get(ModDataComponents.BOOK_CONTENT.get());
        if (content == null) return "";
        List<String> names = BookCredits.read(stack, content).names();
        String separator = Component.translatable("gui.bmfstown.binding.book.author.separator").getString();
        return String.join(separator, names);
    }

    static String themeKey(int ordinal) {
        BookBinding.Theme[] values = BookBinding.Theme.values();
        String name = ordinal >= 0 && ordinal < values.length
                ? values[ordinal].name().toLowerCase(Locale.ROOT) : "none";
        return "gui.bmfstown.binding.theme." + name;
    }

    static String inlayKey(int ordinal) {
        BookBinding.Inlay[] values = BookBinding.Inlay.values();
        String name = ordinal >= 0 && ordinal < values.length
                ? values[ordinal].name().toLowerCase(Locale.ROOT) : "none";
        return "gui.bmfstown.binding.inlay." + name;
    }

    static String materialKey(int inlay) {
        if (inlay == RANDOM) return "gui.bmfstown.binding.inlay.random";
        if (inlay == REMOVE) return "gui.bmfstown.binding.action.remove";
        return inlayKey(inlay);
    }

    static String themeName(int ordinal) {
        return Component.translatable(themeKey(ordinal)).getString();
    }

    static String themeShortName(int ordinal) {
        BookBinding.Theme[] values = BookBinding.Theme.values();
        if (ordinal <= 0 || ordinal >= values.length) {
            return Component.translatable("gui.bmfstown.binding.theme.none").getString();
        }
        return Component.translatable("gui.bmfstown.binding.theme.short."
                + values[ordinal].name().toLowerCase(Locale.ROOT)).getString();
    }

    static String materialName(int inlay) {
        return Component.translatable(materialKey(inlay)).getString();
    }

    static String decoration(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return "";
        return themeName(BookBinding.theme(stack).ordinal()) + " · "
                + Component.translatable(inlayKey(BookBinding.inlay(stack).ordinal())).getString();
    }

    static String resultKey(String result) {
        return switch (result == null ? "" : result) {
            case "ok" -> "gui.bmfstown.binding.result.ok";
            case "changed" -> "gui.bmfstown.binding.result.changed";
            case "material" -> "gui.bmfstown.binding.result.material";
            case "book" -> "gui.bmfstown.binding.result.book";
            case "permission" -> "gui.bmfstown.binding.result.permission";
            case "full" -> "gui.bmfstown.binding.result.full";
            case "busy" -> "gui.bmfstown.binding.result.busy";
            case "missing" -> "gui.bmfstown.binding.result.missing";
            default -> "gui.bmfstown.binding.result.unknown";
        };
    }

    static int pageCount(int total, int visible) {
        if (total <= 0) return 1;
        return Math.max(1, (total + Math.max(1, visible) - 1) / Math.max(1, visible));
    }

    static int clampPage(int page, int pages) {
        return Math.clamp(page, 0, Math.max(0, pages - 1));
    }

    static int pageStart(int page, int visible) {
        return Math.max(0, page) * Math.max(1, visible);
    }

    static int panelWidth(int screenWidth) {
        return Math.max(120, Math.min(348, screenWidth - 8));
    }

    static int panelHeight(int screenHeight) {
        return Math.max(120, Math.min(268, screenHeight - 8));
    }
}
