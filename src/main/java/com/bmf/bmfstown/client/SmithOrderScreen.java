package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiButton;
import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.client.ui.UiScroll;
import com.bmf.bmfstown.client.ui.UiTheme;
import com.bmf.bmfstown.network.SmithOrderNetwork;
import com.bmf.bmfstown.smith.SmithGear;
import com.bmf.bmfstown.smithing.SmithOrderGear;
import com.bmf.bmfstown.smithing.SmithOrders;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.StringJoiner;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.network.PacketDistributor;

/** A personal commission ledger. Every quote and withdrawal is decided on the server. */
public final class SmithOrderScreen extends Screen implements UiNavigation.LocalCloseControl, ResidentReturn.Source {
    private static final UiTheme THEME = UiTheme.PAPER;

    private static final int TAB_CHOOSE = 0;
    private static final int TAB_COLLECT = 1;
    private static final int TAB_Y = 22;
    private static final int TAB_H = 18;
    private static final int CONTENT_TOP = 44;

    private static final int GRID_X = 8;
    private static final int GRID_TOP = 44;
    private static final int GRID_COLS = 5;
    private static final int GRID_ROWS = 6;
    private static final int CELL_W = 28;
    private static final int CELL_H = 23;
    private static final int GRID_SCROLL_X = 149;

    private static final int RIGHT_X = 156;
    private static final int SERVICE_HEAD_Y = 45;
    private static final int SERVICE_TOP = 58;
    private static final int SERVICE_ROW_H = 22;
    private static final int NAME_OFFSET = 42;

    private static final int PANEL_MAX_W = 312;
    private static final int PANEL_MAX_H = 230;

    private static java.lang.ref.WeakReference<Screen> opener = new java.lang.ref.WeakReference<>(null);

    private CompoundTag view;
    private final ResidentReturn parent;
    private TownProductionScreen productionParent;
    private int x;
    private int y;
    private int w;
    private int h;

    private int tab;
    private int page;
    private int timer;
    private int opIndex;
    private final LinkedHashSet<Integer> selected = new LinkedHashSet<>();
    private boolean batchRepair;

    private String label = "";
    private String feedback = "";
    private CompoundTag quote;
    private boolean waiting;
    private UUID cancel = null;
    private EditBox nameEdit;

    private int gridOffset;
    private int serviceOffset;
    private int dragKind;
    private int dragGrab;

    private ItemStack tipStack = ItemStack.EMPTY;
    private List<FormattedCharSequence> tipLines;
    private Component tipText;

    private SmithOrderScreen(CompoundTag view, ResidentReturn parent) {
        super(t("title"));
        this.view = view;
        this.parent = parent;
        if (!view.hasUUID("Smith")) {
            tab = TAB_COLLECT;
        }
    }

    private static Component t(String key, Object... args) {
        return Component.translatable("gui.bmfstown.smith_order." + key, args);
    }

    public static void openResident(int id) {
        opener = new java.lang.ref.WeakReference<>(Minecraft.getInstance().screen);
        var message = new CompoundTag();
        message.putString("Action", "openResident");
        message.putInt("Entity", id);
        PacketDistributor.sendToServer(new SmithOrderNetwork.Request(message));
    }

    public static void receive(CompoundTag view) {
        var game = Minecraft.getInstance();
        if (view.getBoolean("Open")) {
            if (view.contains("MenuEntity")) {
                if (!(game.screen instanceof ResidentScreen resident)
                        || resident != opener.get()
                        || game.player == null
                        || resident.getMenu() != game.player.containerMenu
                        || resident.getMenu().getResident() == null
                        || resident.getMenu().getResident().getId() != view.getInt("MenuEntity")
                        || !resident.getMenu().getCarried().isEmpty()) {
                    return;
                }
                var back = resident.returnPoint();
                opener.clear();
                com.bmf.bmfstown.client.ui.CursorHandoff.run(() -> {
                    game.player.closeContainer();
                    game.setScreen(new SmithOrderScreen(view, back));
                });
                return;
            } else if (view.hasUUID("PlanningRequest")) {
                if (!(game.screen instanceof TownProductionScreen planning)
                        || !planning.takeSmithOpening(view.getUUID("PlanningRequest"))) return;
                var screen=new SmithOrderScreen(view,null);
                screen.productionParent=planning;
                game.setScreen(screen);
                return;
            } else if (game.screen != null && !(game.screen instanceof ChatScreen)) {
                return;
            }
            game.setScreen(new SmithOrderScreen(view, null));
            return;
        }
        if (!(game.screen instanceof SmithOrderScreen screen)
                || !screen.view.getUUID("Session").equals(view.getUUID("Session"))) {
            return;
        }
        screen.view = view;
        if (view.contains("Feedback")) {
            screen.waiting = false;
            screen.feedback = view.getString("Feedback");
            if (view.hasUUID("Quote")) {
                screen.quote = view;
            } else {
                screen.quote = null;
                if ("submitted".equals(screen.feedback)) {
                    screen.tab = TAB_COLLECT;
                    screen.page = 0;
                    screen.cancel = null;
                    screen.selected.clear();
                    screen.batchRepair = false;
                    screen.gridOffset = 0;
                    screen.serviceOffset = 0;
                } else {
                    screen.batchRepair = false;
                }
            }
            screen.redraw();
        } else if (screen.cancel == null && screen.quote == null && !screen.waiting
                && (screen.nameEdit == null || !screen.nameEdit.isFocused())) {
            screen.redraw();
        }
    }

    private void redraw() {
        clearWidgets();
        clearFocus();
        init();
    }

    private String op() {
        return SmithOrders.ACTIONS.get(opIndex);
    }

    private String currentName() {
        return nameEdit == null ? label : nameEdit.getValue();
    }

    private ItemStack stackAt(int slot) {
        if (minecraft == null || minecraft.player == null || slot < 0) {
            return ItemStack.EMPTY;
        }
        var inventory = minecraft.player.getInventory();
        return slot < inventory.getContainerSize() ? inventory.getItem(slot) : ItemStack.EMPTY;
    }

    private List<Integer> gridSlots() {
        var result = new ArrayList<Integer>();
        if (minecraft == null || minecraft.player == null) {
            return result;
        }
        var inventory = minecraft.player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            var stack = inventory.getItem(i);
            if (stack.isEmpty() || !stack.isDamageableItem()) {
                continue;
            }
            result.add(i);
        }
        return result;
    }

    private boolean hasDamagedEquipment() {
        if (minecraft == null || minecraft.player == null) {
            return false;
        }
        var inventory = minecraft.player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            var stack = inventory.getItem(i);
            if (!stack.isEmpty() && stack.isDamageableItem() && stack.isDamaged()
                    && stack.getCount() == 1) {
                return true;
            }
        }
        return false;
    }

    private List<String> allowedOps() {
        var allowed = new HashSet<String>();
        for (Tag raw : view.getList("Allowed", Tag.TAG_STRING)) {
            allowed.add(raw.getAsString());
        }
        var ordered = new ArrayList<String>();
        for (String action : SmithOrders.ACTIONS) {
            if (allowed.contains(action)) {
                ordered.add(action);
            }
        }
        return ordered;
    }

    private List<String> availableServices() {
        var result = new ArrayList<String>();
        if (selected.isEmpty()) {
            return result;
        }
        var stacks = new ArrayList<ItemStack>();
        for (int slot : selected) {
            var stack = stackAt(slot);
            if (stack.isEmpty()) {
                return result;
            }
            stacks.add(stack);
        }
        Set<String> allowed = new HashSet<>(allowedOps());
        for (String action : SmithOrders.ACTIONS) {
            if (!allowed.contains(action)) {
                continue;
            }
            if (action.equals("rename") && selected.size() != 1) {
                continue;
            }
            boolean allSupported = true;
            for (var stack : stacks) {
                boolean supported = switch (action) {
                    case "rename" -> stack.getCount() == 1;
                    case "repair" -> stack.isDamaged();
                    case "repair_wing" -> com.bmf.bmfstown.smith.SmithGear.part(stack, "wing", minecraft.player.registryAccess()).isDamaged();
                    default -> SmithOrderGear.supports(stack, action);
                };
                if (!supported) {
                    allSupported = false;
                    break;
                }
            }
            if (allSupported) {
                result.add(action);
            }
        }
        return result;
    }

    private boolean canRepairAll() {
        if (!view.hasUUID("Smith") || !allowedOps().contains("repair")) {
            return false;
        }
        return hasDamagedEquipment();
    }

    private int rightWidth() {
        return w - RIGHT_X - 8;
    }

    private int tabWidth() {
        return (w - 16) / 2;
    }

    private boolean showCycle() {
        return view.getBoolean("Cycle") && quote == null && cancel == null && !waiting;
    }

    private int cycleWidth() {
        return Math.min(170, w - 118);
    }

    private int cycleX() {
        return w - 30 - cycleWidth();
    }

    private boolean showNameField() {
        return selected.size() == 1 && availableServices().contains("rename");
    }

    private int serviceVisible() {
        int bottom = showNameField() ? h - 48 : h - 26;
        return Math.max(1, (bottom - SERVICE_TOP) / SERVICE_ROW_H);
    }

    private UiScroll serviceBar(int total) {
        int visible = serviceVisible();
        return UiScroll.of(y + SERVICE_TOP, visible * SERVICE_ROW_H, visible, total, serviceOffset);
    }

    private UiScroll gridBar(int totalRows) {
        return UiScroll.of(y + GRID_TOP, GRID_ROWS * CELL_H, GRID_ROWS, totalRows, gridOffset);
    }

    private int[] selectedSlots() {
        return selected.stream().mapToInt(Integer::intValue).toArray();
    }

    private void send(String action, UUID order) {
        var message = new CompoundTag();
        message.putUUID("Session", view.getUUID("Session"));
        message.putString("Action", action);
        message.putString("Op", op());
        message.putString("Name", currentName());
        message.putInt("Slot", -2);
        if (order != null) {
            message.putUUID("Order", order);
        }
        if (quote != null && quote.hasUUID("Quote")) {
            message.putUUID("Quote", quote.getUUID("Quote"));
        }
        if (action.equals("preview") || action.equals("submit")) {
            if (batchRepair) {
                message.putInt("Slot", -1);
            } else {
                int[] slots = selectedSlots();
                if (slots.length == 1) {
                    message.putInt("Slot", slots[0]);
                } else if (slots.length > 1) {
                    message.putInt("Slot", slots[0]);
                    message.putIntArray("Slots", slots);
                }
            }
        } else if (!selected.isEmpty()) {
            message.putInt("Slot", selected.iterator().next());
        }
        PacketDistributor.sendToServer(new SmithOrderNetwork.Request(message));
    }

    private Button button(int relX, int relY, int width, int height, Component text, Runnable click) {
        Button button = Button.builder(text, pressed -> click.run())
                .bounds(x + relX, y + relY, width, height)
                .build(UiButton.painter(THEME));
        addRenderableWidget(button);
        return button;
    }

    @Override
    protected void init() {
        if (nameEdit != null) {
            label = nameEdit.getValue();
            nameEdit = null;
        }
        clearWidgets();
        clearFocus();
        w = Math.min(PANEL_MAX_W, width - 8);
        h = Math.min(PANEL_MAX_H, height - 8);
        x = (width - w) / 2;
        y = (height - h) / 2;

        if (showCycle()) {
            String smithName=view.getString("SmithName");
            if (smithName.isEmpty()) smithName=t("choose_smith").getString();
            var picker=button(cycleX(), 2, cycleWidth(), 16,
                    Component.literal("‹ " + font.plainSubstrByWidth(smithName, Math.max(1,cycleWidth()-24)) + " ›"),
                    this::cycleSmith);
            if (view.getBoolean("Planning")) picker.setTooltip(net.minecraft.client.gui.components.Tooltip.create(
                    t("switch_smith",smithName)));
        }
        button(w - 22, 2, 18, 16, Component.literal("×"),
                () -> UiNavigation.closeAll(this));

        if (waiting) {
            return;
        }
        int half = (w - 24) / 2;
        if (quote != null) {
            button(8, h - 44, half, 18, t("back"), () -> {
                quote = null;
                waiting = false;
                batchRepair = false;
                feedback = "";
                redraw();
            });
            button(8 + half + 8, h - 44, half, 18, t("submit"), this::submitQuote);
            return;
        }
        if (cancel != null) {
            button(8, h - 44, half, 18, t("back"), () -> {
                cancel = null;
                feedback = "";
                redraw();
            });
            button(8 + half + 8, h - 44, half, 18, t("confirm"), this::confirmCancel);
            return;
        }
        if (tab == TAB_CHOOSE) {
            Button repairAll = button(8, h - 44, 140, 18, t("allRepair"), this::repairAll);
            repairAll.active = canRepairAll();
            if (showNameField()) {
                nameEdit = addRenderableWidget(new EditBox(font, x + RIGHT_X, y + h - NAME_OFFSET,
                        rightWidth(), 16, t("name")));
                nameEdit.setMaxLength(50);
                nameEdit.setValue(label);
                nameEdit.setHint(t("name"));
            }
            return;
        }
        var rows = view.getList("Orders", Tag.TAG_COMPOUND);
        int pages = Math.max(1, (rows.size() + 3) / 4);
        page = Math.clamp(page, 0, pages - 1);
        for (int i = 0; i < 4 && page * 4 + i < rows.size(); i++) {
            var row = rows.getCompound(page * 4 + i);
            int rowY = 45 + i * 29;
            boolean done = row.getBoolean("Done");
            button(w - 72, rowY, 64, 18, t(done ? "claim" : "cancel"), () -> {
                if (done) {
                    send("claim", row.getUUID("Id"));
                } else {
                    cancel = row.getUUID("Id");
                    redraw();
                }
            });
        }
        button(8, h - 44, 22, 18, Component.literal("‹"), () -> {
            page--;
            redraw();
        }).active = page > 0;
        button(78, h - 44, 22, 18, Component.literal("›"), () -> {
            page++;
            redraw();
        }).active = page + 1 < pages;
        button(w - 106, h - 44, 98, 18, t("claimAll"), () -> send("claimAll", null));
    }

    private void cycleSmith() {
        feedback = "";
        quote = null;
        cancel = null;
        waiting = false;
        batchRepair = false;
        send("cycleSmith", null);
    }

    private void repairAll() {
        int index = SmithOrders.ACTIONS.indexOf("repair");
        if (index < 0) {
            return;
        }
        opIndex = index;
        batchRepair = true;
        label = currentName();
        quote = null;
        waiting = true;
        feedback = "";
        send("preview", null);
        redraw();
    }

    private void submitQuote() {
        if (quote == null || waiting) {
            return;
        }
        label = currentName();
        waiting = true;
        feedback = "";
        send("submit", null);
        quote = null;
        redraw();
    }

    private void confirmCancel() {
        if (cancel == null) {
            return;
        }
        UUID id = cancel;
        cancel = null;
        feedback = "";
        send("cancel", id);
        redraw();
    }

    private void chooseService(String action) {
        if (!availableServices().contains(action)) {
            return;
        }
        if (action.equals("rename") && selected.size() != 1) {
            return;
        }
        int index = SmithOrders.ACTIONS.indexOf(action);
        if (index < 0) {
            return;
        }
        opIndex = index;
        batchRepair = false;
        label = currentName();
        quote = null;
        waiting = true;
        feedback = "";
        send("preview", null);
        redraw();
    }

    private void switchTab(int next) {
        tab = next;
        page = 0;
        feedback = "";
        dragKind = 0;
        if (next == TAB_CHOOSE) send("hold", null);
        if (next == TAB_COLLECT) {
            timer = 0;
            send("refresh", null);
        }
        redraw();
    }

    private void toggleSlot(int slot) {
        if (!selected.remove(slot)) {
            selected.add(slot);
        }
        feedback = "";
        quote = null;
        waiting = false;
        batchRepair = false;
        redraw();
    }

    @Override
    public void tick() {
        if (getFocused() != null && !children().contains(getFocused())) {
            clearFocus();
        }
        if (tab == TAB_CHOOSE && ++timer >= 30) {
            timer = 0;
            send("hold", null);
        }
        if (tab == TAB_COLLECT && cancel == null && quote == null && !waiting
                && ++timer >= 40) {
            timer = 0;
            send("refresh", null);
        }
    }

    @Override
    public void onClose() {
        if (cancel != null || quote != null || waiting) {
            cancel = null;
            quote = null;
            waiting = false;
            batchRepair = false;
            feedback = "";
            redraw();
            return;
        }
        if (parent != null) {
            parent.reopen(this);
        } else if (productionParent != null && minecraft != null) {
            minecraft.setScreen(productionParent);
        } else {
            super.onClose();
        }
    }

    @Override
    public void removed() {
        if (view != null && view.hasUUID("Session")
                && minecraft != null && minecraft.getConnection() != null) {
            send("close", null);
        }
        super.removed();
    }

    @Override
    public ResidentReturn residentReturn() {
        return parent;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private static boolean inRect(double mx, double my, int rx, int ry, int rw, int rh) {
        return mx >= rx && mx < rx + rw && my >= ry && my < ry + rh;
    }

    private static ItemStack serviceIcon(String action) {
        return switch (action) {
            case "repair" -> new ItemStack(Items.ANVIL);
            case "rename" -> new ItemStack(Items.NAME_TAG);
            case "temper" -> new ItemStack(Items.BLAZE_POWDER);
            case "quench" -> new ItemStack(Items.WATER_BUCKET);
            case "gild", "remove_gild" -> new ItemStack(Items.GOLD_INGOT);
            case "leather", "remove_leather" -> new ItemStack(Items.LEATHER);
            case "chain", "remove_chain" -> new ItemStack(Items.CHAINMAIL_CHESTPLATE);
            case "wing", "remove_wing", "repair_wing" -> new ItemStack(Items.ELYTRA);
            case "mask", "remove_mask" -> new ItemStack(Items.CARVED_PUMPKIN);
            case "lamp", "remove_lamp" -> new ItemStack(Items.LANTERN);
            case "turtle", "remove_turtle" -> new ItemStack(Items.TURTLE_HELMET);
            default -> new ItemStack(Items.IRON_INGOT);
        };
    }

    private ItemStack previewStack() {
        if (quote == null || !quote.contains("Preview") || minecraft == null || minecraft.level == null) {
            return ItemStack.EMPTY;
        }
        return ItemStack.parseOptional(minecraft.level.registryAccess(), quote.getCompound("Preview"));
    }

    private List<ItemStack> quoteInputStacks() {
        var result = new ArrayList<ItemStack>();
        if (batchRepair) {
            if (minecraft == null || minecraft.player == null) {
                return result;
            }
            var inventory = minecraft.player.getInventory();
            for (int i = 0; i < inventory.getContainerSize(); i++) {
                var stack = inventory.getItem(i);
                if (!stack.isEmpty() && stack.isDamageableItem() && stack.isDamaged()
                        && stack.getCount() == 1) {
                    result.add(stack);
                }
            }
            return result;
        }
        for (int slot : selected) {
            var stack = stackAt(slot);
            if (!stack.isEmpty()) {
                result.add(stack);
            }
        }
        return result;
    }

    private void txt(GuiGraphics g, Component text, int relX, int relY, int maxWidth) {
        txt(g, text, relX, relY, maxWidth, THEME.ink());
    }

    private void txt(GuiGraphics g, Component text, int relX, int relY, int maxWidth, int color) {
        String shown = font.plainSubstrByWidth(text.getString(), Math.max(1, maxWidth));
        g.drawString(font, shown, x + relX, y + relY, color, false);
    }

    private void drawMessageWell(GuiGraphics g, Component text, int wellX, int wellY, int wellW, int wellH) {
        THEME.well(g, wellX, wellY, wellW, wellH);
        int lineY = wellY + 6;
        for (var line : font.split(text, Math.max(1, wellW - 8))) {
            if (lineY + 9 > wellY + wellH - 2) {
                break;
            }
            g.drawString(font, line, wellX + 4, lineY, THEME.ink(), false);
            lineY += 10;
        }
    }

    private void renderHeader(GuiGraphics g) {
        int maxWidth = showCycle() ? cycleX() - 12 : w - 40;
        String shown = font.plainSubstrByWidth(title.getString(), Math.max(20, maxWidth));
        g.drawString(font, shown, x + 8, y + 7, THEME.title(), false);
    }

    private void renderTabs(GuiGraphics g, int mx, int my) {
        int tabW = tabWidth();
        for (int i = 0; i < 2; i++) {
            int tx = x + 8 + i * tabW;
            boolean active = tab == i;
            boolean over = inRect(mx, my, tx, y + TAB_Y, tabW, TAB_H);
            THEME.tab(g, tx, y + TAB_Y, tabW, TAB_H, over && !active, active);
            Component label = t(i == 0 ? "choose" : "collect_page");
            String shown = font.plainSubstrByWidth(label.getString(), Math.max(1, tabW - 8));
            int textY = y + TAB_Y + (TAB_H - font.lineHeight) / 2 + 1;
            int color = active ? THEME.accent() : over ? THEME.ink() : THEME.muted();
            g.drawString(font, shown, tx + (tabW - font.width(shown)) / 2, textY, color, false);
            if (active) {
                g.fill(tx + 3, y + TAB_Y + TAB_H - 3,
                        tx + tabW - 3, y + TAB_Y + TAB_H - 1, THEME.accent());
            }
        }
    }

    private void renderWaiting(GuiGraphics g) {
        Component text = t("waiting");
        String shown = font.plainSubstrByWidth(text.getString(), w - 24);
        g.drawString(font, shown, x + (w - font.width(shown)) / 2, y + CONTENT_TOP + 58,
                THEME.muted(), false);
    }

    private void renderCancel(GuiGraphics g) {
        int lineY = y + 74;
        for (var line : font.split(t("cancelHint"), Math.max(1, w - 16))) {
            if (lineY + 9 > y + h - 48) {
                break;
            }
            g.drawString(font, line, x + 8, lineY, THEME.ink(), false);
            lineY += 10;
        }
    }

    private void renderChoose(GuiGraphics g, int mx, int my) {
        renderGrid(g, mx, my);
        renderServices(g, mx, my);
    }

    private void renderGrid(GuiGraphics g, int mx, int my) {
        var slots = gridSlots();
        int totalRows = (slots.size() + GRID_COLS - 1) / GRID_COLS;
        int maxOffset = Math.max(0, totalRows - GRID_ROWS);
        gridOffset = Math.clamp(gridOffset, 0, maxOffset);

        int firstIndex = gridOffset * GRID_COLS;
        for (int cell = 0; cell < GRID_ROWS * GRID_COLS; cell++) {
            int index = firstIndex + cell;
            if (index >= slots.size()) {
                break;
            }
            int slot = slots.get(index);
            int col = cell % GRID_COLS;
            int row = cell / GRID_COLS;
            int cx = x + GRID_X + col * CELL_W;
            int cy = y + GRID_TOP + row * CELL_H;
            var stack = stackAt(slot);
            if (stack.isEmpty()) {
                continue;
            }
            boolean chosen = selected.contains(slot);
            boolean over = inRect(mx, my, cx, cy, CELL_W, CELL_H - 1);
            THEME.row(g, cx, cy, CELL_W - 1, CELL_H - 1, over, chosen);
            UiTheme.checkBox(g, cx + 1, cy + 6, chosen);
            int iconX = cx + 11;
            int iconY = cy + 3;
            g.renderItem(stack, iconX, iconY);
            g.renderItemDecorations(font, stack, iconX, iconY);
            if (over) {
                tipStack = stack;
            }
        }
        if (totalRows > GRID_ROWS) {
            THEME.scroll(g, x + GRID_SCROLL_X, 3, gridBar(totalRows));
        }
    }

    private void renderServices(GuiGraphics g, int mx, int my) {
        int rx = x + RIGHT_X;
        int rw = rightWidth();
        g.drawString(font, t("services"), rx, y + SERVICE_HEAD_Y, THEME.muted(), false);
        if (selected.size() > 1) {
            Component batch = t("batch", selected.size());
            String batchText = batch.getString();
            int headingWidth = font.width(t("services"));
            if (headingWidth + font.width(batchText) + 8 <= rw) {
                g.drawString(font, batchText, rx + rw - font.width(batchText),
                        y + SERVICE_HEAD_Y, THEME.accent(), false);
            }
        }

        var services = availableServices();
        if (selected.isEmpty()) {
            drawMessageWell(g, t("select_help"), rx, y + SERVICE_TOP, rw, 52);
            return;
        }
        if (services.isEmpty()) {
            drawMessageWell(g, t("no_service"), rx, y + SERVICE_TOP, rw, 52);
            return;
        }
        int visible = serviceVisible();
        serviceOffset = Math.clamp(serviceOffset, 0, Math.max(0, services.size() - visible));
        int rowW = rw - 5;
        for (int i = 0; i < visible && serviceOffset + i < services.size(); i++) {
            String action = services.get(serviceOffset + i);
            int rowY = y + SERVICE_TOP + i * SERVICE_ROW_H;
            boolean over = inRect(mx, my, rx, rowY, rowW, SERVICE_ROW_H - 1);
            THEME.row(g, rx, rowY, rowW, SERVICE_ROW_H - 1, over, false);
            g.renderItem(serviceIcon(action), rx + 3, rowY + 2);
            Component serviceName = t("op." + action);
            String shown = font.plainSubstrByWidth(serviceName.getString(), Math.max(1, rowW - 25));
            g.drawString(font, shown, rx + 23, rowY + 6, THEME.ink(), false);
        }
        if (services.size() > visible) {
            THEME.scroll(g, rx + rw - 4, 4, serviceBar(services.size()));
        }
    }

    private String localName(CompoundTag row, String jsonKey, String fallback) {
        if (!row.contains(jsonKey, Tag.TAG_STRING) || minecraft.level == null) return fallback;
        Component name = Component.Serializer.fromJson(row.getString(jsonKey), minecraft.level.registryAccess());
        return name == null ? fallback : name.getString();
    }

    private void renderQuote(GuiGraphics g, int mx, int my) {
        int boxY = y + 46;
        int boxH = 30;
        int inX = x + 8;
        int inW = 112;
        int outX = x + 140;
        int outW = w - 148;

        THEME.well(g, inX, boxY, inW, boxH);
        THEME.well(g, outX, boxY, outW, boxH);

        var inputs = quoteInputStacks();
        int iconY = boxY + (boxH - 16) / 2;
        int maxIcons = 5;
        boolean more = inputs.size() > maxIcons;
        int shownIcons = more ? maxIcons - 1 : inputs.size();
        for (int i = 0; i < shownIcons; i++) {
            var stack = inputs.get(i);
            int iconX = inX + 4 + i * 18;
            g.renderItem(stack, iconX, iconY);
            g.renderItemDecorations(font, stack, iconX, iconY);
            if (inRect(mx, my, iconX, iconY, 16, 16)) {
                tipStack = stack;
            }
        }
        if (more) {
            String extra = "+" + (inputs.size() - shownIcons);
            g.drawString(font, extra, inX + 4 + shownIcons * 18, iconY + 4,
                    THEME.muted(), false);
        }

        String arrow = "→";
        int arrowX = inX + inW + (outX - (inX + inW) - font.width(arrow)) / 2;
        g.drawString(font, arrow, arrowX, boxY + (boxH - 8) / 2, THEME.muted(), false);

        g.drawString(font, t("result"), outX + 4, boxY + 3, THEME.muted(), false);
        var preview = previewStack();
        ItemStack outputIcon = preview.isEmpty() ? serviceIcon(op()) : preview;
        int outIconY = boxY + 14;
        g.renderItem(outputIcon, outX + 4, outIconY);
        g.renderItemDecorations(font, outputIcon, outX + 4, outIconY);
        if (inRect(mx, my, outX + 4, outIconY, 16, 16)) {
            tipStack = outputIcon;
        }
        String outputText = t("op." + op()).getString();
        g.drawString(font, font.plainSubstrByWidth(outputText, Math.max(1, outW - 28)),
                outX + 24, outIconY + 4, THEME.ink(), false);

        int cursorY = y + 82;
        int count = quote.getInt("Count");
        if (count > 1) {
            g.drawString(font, t("batch", count).getString(), x + 8, cursorY,
                    THEME.accent(), false);
            cursorY += 11;
        }
        int seconds = (quote.getInt("Ticks") + 19) / 20;
        txt(g, t("estimate", count, seconds), 8, cursorY - y, w - 16);
        cursorY += 12;

        var materials = quote.getList("Materials", Tag.TAG_STRING);
        var joiner = new StringJoiner(", ");
        var rows = quote.getList("MaterialRows", Tag.TAG_COMPOUND);
        if (rows.isEmpty()) {
            for (Tag material : materials) joiner.add(material.getAsString());
        } else {
            for (int i = 0; i < rows.size(); i++) {
                var row = rows.getCompound(i);
                joiner.add(localName(row, "NameJson", "?") + " ×" + row.getInt("Required") + " / " + row.getInt("Have"));
            }
        }
        Component cost = t("cost", joiner.length() == 0 ? "0" : joiner.toString());
        int buttonTop = y + h - 44;
        int maxLines = Math.max(1, (buttonTop - cursorY - 2) / 9);
        int line = 0;
        for (var part : font.split(cost, Math.max(1, w - 16))) {
            if (line >= maxLines) {
                break;
            }
            g.drawString(font, part, x + 8, cursorY + line * 9, THEME.ink(), false);
            line++;
        }
    }

    private void renderOrders(GuiGraphics g, int mx, int my) {
        var rows = view.getList("Orders", Tag.TAG_COMPOUND);
        int pages = Math.max(1, (rows.size() + 3) / 4);
        if (rows.isEmpty()) {
            txt(g, t("empty"), 8, 54, w - 16);
        }
        for (int i = 0; i < 4 && page * 4 + i < rows.size(); i++) {
            var row = rows.getCompound(page * 4 + i);
            int rowY = 45 + i * 29;
            boolean overRow = inRect(mx, my, x + 4, y + rowY - 2, w - 8, 26);
            if (overRow) {
                THEME.row(g, x + 4, y + rowY - 2, w - 8, 26, true, false);
            }
            Component heading = Component.literal(localName(row, "ItemNameJson", row.getString("ItemName")) + " · "
                    + t("op." + row.getString("Op")).getString());
            txt(g, heading, 8, rowY, w - 84);
            Component detail;
            boolean done = row.getBoolean("Done");
            if (done) {
                detail = t("ready");
            } else {
                String key = row.getString("Status");
                Component state = key.contains(".")
                        ? t("missing", Component.translatable(key))
                        : t(key);
                detail = t("stage", state, t("station." + row.getString("Station")),
                        row.getInt("Left") / 20);
            }
            txt(g, detail, 8, rowY + 11, w - 84, done ? THEME.positive() : THEME.muted());
            if (inRect(mx, my, x + 8, y + rowY, w - 84, 25)) {
                tipText = detail;
            }
        }
        int pagesTotal = pages;
        Component pageText = Component.literal((page + 1) + "/" + pagesTotal);
        int pageX = x + 34 + (44 - font.width(pageText)) / 2;
        g.drawString(font, pageText, pageX, y + h - 39, THEME.muted(), false);
    }

    private static Component shortageName(CompoundTag row) {
        String material = row.getString("Material");
        return material.isBlank()
                ? Component.literal(row.getString("For"))
                : Component.translatable(material);
    }

    private void renderFooter(GuiGraphics g, int mx, int my) {
        int top = y + h - 23;
        if ("materials".equals(feedback) && view.contains("Shortages")) {
            var shortages = view.getList("Shortages", Tag.TAG_COMPOUND);
            if (!shortages.isEmpty()) {
                var first = shortages.getCompound(0);
                Component line = t("shortage", shortageName(first),
                        first.getInt("Required"), first.getInt("Have"));
                txt(g, line, 8, h - 23, w - 16, THEME.negative());
                if (mx >= x + 4 && mx < x + w - 4
                        && my >= y + h - 25 && my < y + h - 3) {
                    var lines = new ArrayList<FormattedCharSequence>();
                    for (Tag raw : shortages) {
                        var row = (CompoundTag) raw;
                        lines.addAll(font.split(t("shortage", shortageName(row),
                                row.getInt("Required"), row.getInt("Have")), w - 32));
                    }
                    tipLines = lines;
                }
                return;
            }
        }
        if (feedback.isEmpty()) {
            if (view.getBoolean("Planning") && tab == TAB_CHOOSE) {
                var note = t("personal_inventory");
                txt(g, note, 8, h - 23, w - 16, THEME.muted());
                if (inRect(mx,my,x+5,y+h-25,w-10,20)) tipLines=font.split(note,Math.min(245,w-16));
            }
            return;
        }
        boolean conflict = SmithGear.HEAD_CONFLICT_KEY.equals(feedback);
        Component message;
        if (conflict) {
            message = Component.translatable(feedback);
        } else if (feedback.contains(".")) {
            message = t("missing", Component.translatable(feedback));
        } else {
            message = t(feedback);
        }
        int color = conflict ? THEME.negative() : THEME.ink();
        int lineY = top;
        int lines = 0;
        for (var part : font.split(message, Math.max(1, w - 16))) {
            if (lines >= 2) {
                break;
            }
            g.drawString(font, part, x + 8, lineY, color, false);
            lineY += 9;
            lines++;
        }
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partialTick) {
        renderBackground(g, mx, my, partialTick);
        tipStack = ItemStack.EMPTY;
        tipLines = null;
        tipText = null;

        THEME.frame(g, x, y, w, h);
        renderHeader(g);
        renderTabs(g, mx, my);

        if (waiting) {
            renderWaiting(g);
        } else if (quote != null) {
            renderQuote(g, mx, my);
        } else if (cancel != null) {
            renderCancel(g);
        } else if (tab == TAB_CHOOSE) {
            renderChoose(g, mx, my);
            renderFooter(g, mx, my);
        } else {
            renderOrders(g, mx, my);
            renderFooter(g, mx, my);
        }

        for (var widget : renderables) {
            widget.render(g, mx, my, partialTick);
        }
        if (!tipStack.isEmpty()) {
            g.renderTooltip(font, tipStack, mx, my);
        } else if (tipLines != null) {
            g.renderTooltip(font, tipLines, mx, my);
        } else if (tipText != null) {
            g.renderTooltip(font, tipText, mx, my);
        }
    }

    private boolean clickTab(double mx, double my) {
        if (my < y + TAB_Y || my >= y + TAB_Y + TAB_H) {
            return false;
        }
        int tabW = tabWidth();
        for (int i = 0; i < 2; i++) {
            int tx = x + 8 + i * tabW;
            if (mx >= tx && mx < tx + tabW) {
                if (tab != i) {
                    switchTab(i);
                }
                return true;
            }
        }
        return false;
    }

    private boolean clickChoose(double mx, double my) {
        var slots = gridSlots();
        int totalRows = (slots.size() + GRID_COLS - 1) / GRID_COLS;
        gridOffset = Math.clamp(gridOffset, 0, Math.max(0, totalRows - GRID_ROWS));
        if (totalRows > GRID_ROWS) {
            var bar = gridBar(totalRows);
            if (bar.maximum() > 0
                    && mx >= x + GRID_SCROLL_X - 1 && mx <= x + GRID_SCROLL_X + 4
                    && my >= y + GRID_TOP && my < y + GRID_TOP + GRID_ROWS * CELL_H) {
                dragKind = 1;
                dragGrab = bar.grab(my);
                gridOffset = Math.clamp(bar.drag(my, dragGrab), 0, bar.maximum());
                return true;
            }
        }
        int gridX = (int) mx - (x + GRID_X);
        int gridY = (int) my - (y + GRID_TOP);
        if (gridX >= 0 && gridX < GRID_COLS * CELL_W
                && gridY >= 0 && gridY < GRID_ROWS * CELL_H) {
            int col = gridX / CELL_W;
            int row = gridY / CELL_H;
            int index = (gridOffset + row) * GRID_COLS + col;
            if (index < slots.size()) {
                toggleSlot(slots.get(index));
                return true;
            }
            return false;
        }

        var services = availableServices();
        int rx = x + RIGHT_X;
        int rw = rightWidth();
        int visible = serviceVisible();
        serviceOffset = Math.clamp(serviceOffset, 0, Math.max(0, services.size() - visible));
        int listBottom = y + SERVICE_TOP + visible * SERVICE_ROW_H;
        if (services.size() > visible) {
            var bar = serviceBar(services.size());
            if (bar.maximum() > 0
                    && mx >= rx + rw - 5 && mx < rx + rw
                    && my >= y + SERVICE_TOP && my < listBottom) {
                dragKind = 2;
                dragGrab = bar.grab(my);
                serviceOffset = Math.clamp(bar.drag(my, dragGrab), 0, bar.maximum());
                return true;
            }
        }
        if (!services.isEmpty()
                && mx >= rx && mx < rx + rw - 5
                && my >= y + SERVICE_TOP && my < listBottom) {
            int row = (int) (my - (y + SERVICE_TOP)) / SERVICE_ROW_H;
            int index = serviceOffset + row;
            if (row < visible && index < services.size()) {
                chooseService(services.get(index));
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 0 && quote == null && cancel == null && !waiting) {
            if (clickTab(mx, my)) {
                return true;
            }
            if (tab == TAB_CHOOSE && clickChoose(mx, my)) {
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (dragKind == 1) {
            var slots = gridSlots();
            int totalRows = (slots.size() + GRID_COLS - 1) / GRID_COLS;
            var bar = gridBar(totalRows);
            gridOffset = Math.clamp(bar.drag(my, dragGrab), 0, bar.maximum());
            return true;
        }
        if (dragKind == 2) {
            var bar = serviceBar(availableServices().size());
            serviceOffset = Math.clamp(bar.drag(my, dragGrab), 0, bar.maximum());
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (dragKind != 0) {
            dragKind = 0;
            dragGrab = 0;
            return true;
        }
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double dx, double dy) {
        if (dy != 0 && quote == null && cancel == null && !waiting && tab == TAB_CHOOSE) {
            int step = dy > 0 ? -1 : 1;
            int rx = x + RIGHT_X;
            int rw = rightWidth();
            if (mx >= rx - 2 && mx <= rx + rw) {
                int max = serviceBar(availableServices().size()).maximum();
                serviceOffset = Math.clamp(serviceOffset + step, 0, max);
                return true;
            }
            if (mx >= x + GRID_X && mx <= x + RIGHT_X - 2) {
                var slots = gridSlots();
                int totalRows = (slots.size() + GRID_COLS - 1) / GRID_COLS;
                int max = Math.max(0, totalRows - GRID_ROWS);
                gridOffset = Math.clamp(gridOffset + step, 0, max);
                return true;
            }
        }
        return super.mouseScrolled(mx, my, dx, dy);
    }
}
