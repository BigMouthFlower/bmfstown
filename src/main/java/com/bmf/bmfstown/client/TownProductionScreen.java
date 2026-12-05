package com.bmf.bmfstown.client;

import com.bmf.bmfstown.entity.profile.WorkshopCrafts;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.fireworks.FireworksCatalog;
import com.bmf.bmfstown.network.ModNetworking;
import com.bmf.bmfstown.network.TownProductionNetwork;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The bookkeeper's shared town order list and workshop order editor. */
public final class TownProductionScreen extends Screen {
    private static final int ROW_HEIGHT = 27;
    private static final int SLOT = 22;
    private static final int GOLD = 0xFFE4C888;
    private static final int PARCHMENT = 0xFFE4DDD0;
    private static final int GREEN = 0xFF88B77D;
    private static final int AMBER = 0xFFE2A863;
    private static java.lang.ref.WeakReference<Screen> opener = new java.lang.ref.WeakReference<>(null);
    private static int openingEntity;
    private final int entity;
    private final ResidentScreen recipeEditor;
    private final List<String> products = new ArrayList<>();
    private CompoundTag snapshot;
    private boolean editing;
    private boolean automatic;
    private ProfessionType producer = ProfessionType.WORKER;
    private boolean fireworksOpen;
    private String fireworksKey = "";
    private int potionStrength;
    private int potionContainer;
    private String pendingSave = "";
    private String feedback = "";
    private boolean feedbackError;
    private int ticks;
    private int first;
    private int selected;
    private String pickedProduct = "";
    private List<String> matches = List.of();
    private List<ClientAlchemyCatalog.Entry> knownPotions = List.of();
    private int productPage;
    private EditBox search;
    private EditBox amount;
    private EditBox minimum;
    private Button saveButton;
    private Button strengthButton;
    private Button bottleButton;
    private int left, top, panelWidth, panelHeight;

    private TownProductionScreen(TownProductionNetwork.Snapshot packet, ResidentScreen recipeEditor) {
        super(label("title"));
        this.entity = packet.entity();
        this.recipeEditor = recipeEditor;
        this.snapshot = packet.data();
        for (Tag key : snapshot.getList("Catalog", Tag.TAG_STRING)) {
            products.add(key.getAsString());
        }
    }

    private static Component label(String key, Object... args) {
        return Component.translatable("gui.bmfstown.production." + key, args);
    }

    public static void open(int entity) {
        opener = new java.lang.ref.WeakReference<>(Minecraft.getInstance().screen);
        openingEntity = entity;
        ModNetworking.sendToServer(new TownProductionNetwork.Request(entity, "open", "", 0, 0));
    }

    public static void receive(TownProductionNetwork.Snapshot packet) {
        Minecraft game = Minecraft.getInstance();
        if (packet.open() && openingEntity == packet.entity()
                && game.screen instanceof ResidentScreen source && source == opener.get()) {
            if (game.player != null) {
                game.player.closeContainer();
            }
            game.setScreen(new TownProductionScreen(packet, source));
        } else if (!packet.open() && game.screen instanceof TownProductionScreen screen && screen.entity == packet.entity()) {
            CompoundTag previousSelection = screen.rows().getCompound(screen.selected);
            CompoundTag data = packet.data();
            String reply = data.getString("Reply");
            String error = data.getString("Error");
            if (!error.isEmpty()) {
                if (reply.equals(screen.pendingSave)) {
                    screen.pendingSave = "";
                }
                screen.showFeedback(error, true);
                return;
            }
            screen.snapshot = data;
            if (!screen.pendingSave.isEmpty() && reply.equals(screen.pendingSave)) {
                screen.pendingSave = "";
                if (!data.getBoolean("Rejected")) {
                    screen.editing = false;
                    screen.selectSaved(data);
                    screen.showFeedback("saved", false);
                    screen.rebuild();
                } else {
                    screen.showFeedback("rejected", true);
                }
            } else if (!screen.editing) {
                screen.restoreSelection(previousSelection);
                if (data.getBoolean("Rejected")) {
                    screen.showFeedback("rejected", true);
                }
                screen.rebuild();
            }
        }
    }

    private void send(String action, String key, int count, int lower) {
        ModNetworking.sendToServer(new TownProductionNetwork.Request(entity, action, key, count, lower));
    }

    @Override
    public void tick() {
        if (!editing && ++ticks % 40 == 0) {
            send("read", "", 0, 0);
        }
        if (editing && producer == ProfessionType.ALCHEMIST && !knownPotions.equals(alchemyEntries())) {
            filterProducts(search.getValue());
        }
    }

    @Override
    protected void init() {
        String query = editing && search != null ? search.getValue() : "";
        String count = editing && amount != null ? amount.getValue() : null;
        String threshold = editing && minimum != null ? minimum.getValue() : null;
        panelWidth = Math.min(374, width - 12);
        panelHeight = Math.min(218, height - 10);
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;
        rebuild();
        if (editing && count != null) {
            search.setValue(query);
            amount.setValue(count);
            if (minimum != null && threshold != null) {
                minimum.setValue(threshold);
            }
        }
    }

    private Button button(String text, int x, int y, int w, Runnable action) {
        return addRenderableWidget(Button.builder(label(text), ignored -> action.run()).bounds(x, y, w, 20).build());
    }

    private ListTag rows() {
        return snapshot.getList(automatic ? "Rules" : "Orders", Tag.TAG_COMPOUND);
    }

    private void restoreSelection(CompoundTag previous) {
        ListTag current = rows();
        for (int index = 0; index < current.size(); index++) {
            CompoundTag row = current.getCompound(index);
            if (automatic ? row.getString("Product").equals(previous.getString("Product"))
                    : previous.hasUUID("Id") && previous.getUUID("Id").equals(row.getUUID("Id"))) {
                selected = index;
                return;
            }
        }
        selected = 0;
    }

    private int visibleRows() {
        return Math.max(1, Math.min(5, (panelHeight - 85) / ROW_HEIGHT));
    }

    private void rebuild() {
        clearWidgets();
        int right = left + panelWidth;
        if (editing) {
            int tabWidth = (panelWidth - 26) / 3;
            button("kind.workshop", left + 11, top + 24, tabWidth, () -> chooseProducer(ProfessionType.WORKER));
            button("kind.alchemy", left + 13 + tabWidth, top + 24, tabWidth, () -> chooseProducer(ProfessionType.ALCHEMIST));
            button("kind.fireworks", left + 15 + tabWidth * 2, top + 24, tabWidth, () -> chooseProducer(ProfessionType.FIREWORKSMAN));
            search = new EditBox(font, left + 11, top + 49, panelWidth - 22, 19, label("search"));
            search.setHint(label("search"));
            search.setResponder(this::filterProducts);
            if (producer != ProfessionType.FIREWORKSMAN) {
                addRenderableWidget(search);
            } else {
                button("configure_fireworks", left + 11, top + 49, Math.min(panelWidth - 22, 145), () -> {
                    if (pendingSave.isEmpty()) {
                        recipeEditor.beginTownFireworks(fireworksKey);
                        setFocused(null);
                        fireworksOpen = true;
                    }
                });
            }
            int fieldsY = gridY() + gridRows() * SLOT + 31;
            int fieldWidth = automatic && producer == ProfessionType.ALCHEMIST ? 52 : Math.min(86, (panelWidth - 35) / 2);
            amount = new EditBox(font, left + 11, fieldsY, fieldWidth, 18, label(automatic ? "target" : "quantity"));
            amount.setMaxLength(3);
            amount.setFilter(value -> value.matches("[0-9]*"));
            amount.setValue(automatic ? "32" : "16");
            addRenderableWidget(amount);
            if (automatic) {
                minimum = new EditBox(font, left + fieldWidth + 23, fieldsY, fieldWidth, 18, label("minimum"));
                minimum.setMaxLength(3);
                minimum.setFilter(value -> value.matches("[0-9]*"));
                minimum.setValue("16");
                addRenderableWidget(minimum);
            } else {
                minimum = null;
            }
            if (producer != ProfessionType.FIREWORKSMAN) {
                button("previous", left + 11, gridY(), 23, () -> pageProducts(-1));
                button("next", right - 34, gridY(), 23, () -> pageProducts(1));
            }
            if (producer == ProfessionType.ALCHEMIST) {
                int optionsX = minimum == null ? amount.getX() + amount.getWidth() + 8
                        : minimum.getX() + minimum.getWidth() + 8;
                strengthButton = button("potion.base", optionsX, fieldsY - 1,
                        (right - optionsX - 14) / 2, () -> cyclePotion(true));
                bottleButton = button("potion.drink", strengthButton.getX() + strengthButton.getWidth() + 3, fieldsY - 1,
                        strengthButton.getWidth(), () -> cyclePotion(false));
            }
            button("back", left + 11, top + panelHeight - 27, 69, this::backToList);
            saveButton = button("submit", right - 91, top + panelHeight - 27, 80, this::submit);
            saveButton.active = pendingSave.isEmpty();
            filterProducts("");
            return;
        }
        button("orders", left + 8, top + 25, 66, () -> switchTab(false));
        button("rules", left + 78, top + 25, 74, () -> switchTab(true));
        button("new", right - 79, top + 25, 71, () -> {
            if (!pendingSave.isEmpty()) {
                return;
            }
            editing = true;
            producer = ProfessionType.WORKER;
            pickedProduct = "";
            fireworksKey = "";
            potionStrength = 0;
            potionContainer = 0;
            feedback = "";
            rebuild();
        });
        ListTag rows = rows();
        first = Math.min(first, Math.max(0, rows.size() - visibleRows()));
        selected = Math.max(0, Math.min(selected, rows.size() - 1));
        for (int i = first; i < Math.min(rows.size(), first + visibleRows()); i++) {
            int index = i;
            int rowWidth = panelWidth / 2 - 14;
            Button choice = Button.builder(Component.empty(), ignored ->
                    this.selected = index).bounds(left + 8, top + 48 + (i - first) * ROW_HEIGHT, rowWidth, 24).build();
            addRenderableWidget(choice);
        }
        if (rows.size() > visibleRows()) {
            button("previous", left + 8, top + panelHeight - 23, 26, () -> scroll(-1));
            button("next", left + 36, top + panelHeight - 23, 26, () -> scroll(1));
        }
        if (!rows.isEmpty()) {
            button(automatic ? "remove" : "cancel", right - 88, top + panelHeight - 23, 80, () -> {
                CompoundTag row = rows().getCompound(selected);
                if (automatic) {
                    send("unrule", row.getString("Product"), 0, 0);
                } else if (row.hasUUID("Id") && !List.of("done", "cancelled", "stock_covered").contains(row.getString("Status"))) {
                    send("cancel", row.getUUID("Id").toString(), 0, 0);
                }
            });
        }
    }

    private void switchTab(boolean rules) {
        if (!pendingSave.isEmpty()) {
            return;
        }
        automatic = rules;
        first = 0;
        selected = 0;
        feedback = "";
        rebuild();
    }

    private void scroll(int direction) {
        first = Math.min(Math.max(0, first + direction), Math.max(0, rows().size() - visibleRows()));
        rebuild();
    }

    private List<ClientAlchemyCatalog.Entry> alchemyEntries() {
        return ClientAlchemyCatalog.entries(snapshot.hasUUID("TownId") ? snapshot.getUUID("TownId") : null);
    }

    private void filterProducts(String text) {
        String query = text.strip().toLowerCase(Locale.ROOT);
        knownPotions = alchemyEntries();
        var source = producer == ProfessionType.ALCHEMIST
                ? knownPotions.stream().map(entry -> "alch|" + entry.potionId() + "|none").toList() : products;
        matches = source.stream().filter(key -> key.toLowerCase(Locale.ROOT).contains(query)
                || itemName(key).toLowerCase(Locale.ROOT).contains(query)).toList();
        productPage = 0;
        if (!matches.contains(pickedProduct)) {
            pickedProduct = matches.size() == 1 ? matches.getFirst() : "";
        } else {
            productPage = matches.indexOf(pickedProduct) / pageSize();
        }
        updatePotionOptions();
    }

    private static final List<String> MOD_LABELS = List.of("potion.base", "potion.long", "potion.strong");
    private static final List<String> CONTAINER_LABELS = List.of("potion.drink", "potion.splash", "potion.lingering");

    private void chooseProducer(ProfessionType choice) {
        if (!pendingSave.isEmpty() || producer == choice) {
            return;
        }
        String quantity = amount.getValue();
        String threshold = minimum == null ? null : minimum.getValue();
        producer = choice;
        pickedProduct = "";
        potionStrength = 0;
        potionContainer = 0;
        feedback = "";
        if (choice == ProfessionType.ALCHEMIST) {
            ModNetworking.sendToServer(new ModNetworking.AlchemyCatalogRequestPayload());
        }
        rebuild();
        amount.setValue(quantity);
        if (threshold != null) {
            minimum.setValue(threshold);
        }
    }

    private void cyclePotion(boolean strength) {
        var entry = selectedPotion();
        if (entry == null) {
            return;
        }
        if (strength) {
            do {
                potionStrength = (potionStrength + 1) % 3;
            } while (potionStrength == 1 && !entry.hasLong() || potionStrength == 2 && !entry.hasStrong());
        } else {
            do {
                potionContainer = (potionContainer + 1) % 3;
            } while (potionContainer == 1 && !entry.hasSplash() || potionContainer == 2 && !entry.hasLingering());
        }
        updatePotionOptions();
    }

    private void updatePotionOptions() {
        if (producer != ProfessionType.ALCHEMIST || strengthButton == null || bottleButton == null) {
            return;
        }
        var potion = selectedPotion();
        if (potion == null || (potionStrength == 1 && !potion.hasLong()) || (potionStrength == 2 && !potion.hasStrong())) {
            potionStrength = 0;
        }
        if (potion == null || (potionContainer == 1 && !potion.hasSplash()) || (potionContainer == 2 && !potion.hasLingering())) {
            potionContainer = 0;
        }
        strengthButton.active = potion != null && (potion.hasLong() || potion.hasStrong());
        bottleButton.active = potion != null && (potion.hasSplash() || potion.hasLingering());
        strengthButton.setMessage(label(MOD_LABELS.get(potionStrength)));
        bottleButton.setMessage(label(CONTAINER_LABELS.get(potionContainer)));
    }

    private ClientAlchemyCatalog.Entry selectedPotion() {
        return alchemyEntries().stream()
                .filter(entry -> pickedProduct.equals("alch|" + entry.potionId() + "|none")).findFirst().orElse(null);
    }

    private String configuredProduct() {
        if (producer == ProfessionType.FIREWORKSMAN) {
            return fireworksKey;
        }
        var entry = producer == ProfessionType.ALCHEMIST ? selectedPotion() : null;
        if (entry == null) {
            return pickedProduct;
        }
        String strength = potionStrength == 1 && entry.hasLong() ? "long" : potionStrength == 2 && entry.hasStrong() ? "strong" : "";
        String bottle = potionContainer == 1 && entry.hasSplash() ? "splash"
                : potionContainer == 2 && entry.hasLingering() ? "lingering" : "";
        String modifier = strength.isEmpty() ? bottle : bottle.isEmpty() ? strength : strength + "+" + bottle;
        return "alch|" + entry.potionId() + "|" + (modifier.isEmpty() ? "none" : modifier);
    }

    private int gridY() { return top + 74; }
    private int gridRows() { return producer == ProfessionType.WORKER && panelHeight >= 218 ? 2 : 1; }
    private int gridColumns() { return Math.max(1, (panelWidth - 74) / SLOT); }
    private int pageSize() { return gridRows() * gridColumns(); }
    private int gridX() { return left + (panelWidth - gridColumns() * SLOT) / 2; }

    private void pageProducts(int direction) {
        productPage = Math.clamp(productPage + direction, 0, Math.max(0, (matches.size() - 1) / pageSize()));
    }

    private void showFeedback(String key, boolean error) {
        feedback = key;
        feedbackError = error;
        if (editing && saveButton != null) {
            saveButton.active = pendingSave.isEmpty();
            saveButton.setMessage(label(pendingSave.isEmpty() ? "submit" : "saving"));
        }
    }

    private void backToList() {
        editing = false;
        feedback = pendingSave.isEmpty() ? "" : "saving";
        feedbackError = false;
        rebuild();
    }

    private void selectSaved(CompoundTag result) {
        ListTag list = rows();
        for (int i = list.size() - 1; i >= 0; i--) {
            CompoundTag row = list.getCompound(i);
            if (automatic ? row.getString("Product").equals(result.getString("Product"))
                    : result.hasUUID("SavedOrder") && result.getUUID("SavedOrder").equals(row.getUUID("Id"))) {
                selected = i;
                first = Math.max(0, i - visibleRows() + 1);
                return;
            }
        }
    }

    private static int number(EditBox box) {
        return box.getValue().isEmpty() ? 0 : Integer.parseInt(box.getValue());
    }

    private void submit() {
        if (!pendingSave.isEmpty()) {
            return;
        }
        String product = configuredProduct();
        if (product.isEmpty()) {
            showFeedback("pick_product", true);
            return;
        }
        int count = number(amount);
        int lower = automatic ? number(minimum) : 0;
        if (count < 1 || (automatic && (lower < 1 || lower > count))) {
            showFeedback(automatic ? "bad_rule" : "bad_quantity", true);
            return;
        }
        pendingSave = automatic ? "rule" : "add";
        showFeedback("saving", false);
        send(pendingSave, product, count, lower);
    }

    private static String itemName(String key) {
        return stack(key).getHoverName().getString();
    }

    private static ItemStack stack(String key) {
        if (key.startsWith("alch|")) {
            return ClientAlchemyCatalog.displayStackForKey(key);
        }
        if (key.startsWith("fw|")) {
            return FireworksCatalog.displayStack(key);
        }
        return new ItemStack(WorkshopCrafts.BuiltInItemKey.item(key));
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double x, double y) {
        if (fireworksOpen) {
            recipeEditor.scrollTownFireworks(y);
            return true;
        }
        if (editing && mouseX >= left && mouseX < left + panelWidth && y != 0) {
            pageProducts(y > 0 ? -1 : 1);
            return true;
        }
        if (!editing && mouseX >= left && mouseX < left + panelWidth / 2 && y != 0) {
            scroll(y > 0 ? -1 : 1);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, x, y);
    }

    private int productAt(double mouseX, double mouseY) {
        if (mouseX < gridX() || mouseX >= gridX() + gridColumns() * SLOT
                || mouseY < gridY() || mouseY >= gridY() + gridRows() * SLOT) {
            return -1;
        }
        int index = productPage * pageSize() + ((int) (mouseY - gridY()) / SLOT) * gridColumns()
                + (int) (mouseX - gridX()) / SLOT;
        return index < matches.size() ? index : -1;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (fireworksOpen) {
            if (button == 0) {
                fireworksOpen = recipeEditor.clickTownFireworks(mouseX, mouseY, key -> fireworksKey = key);
            }
            return true;
        }
        if (editing && button == 0 && producer != ProfessionType.FIREWORKSMAN) {
            int index = productAt(mouseX, mouseY);
            if (index >= 0) {
                pickedProduct = matches.get(index);
                updatePotionOptions();
                if (feedback.equals("pick_product")) {
                    feedback = "";
                }
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public void onClose() {
        if (fireworksOpen) {
            fireworksOpen = false;
        } else if (editing) {
            backToList();
        } else {
            super.onClose();
        }
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (fireworksOpen) {
            if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) {
                fireworksOpen = false;
            }
            return true;
        }
        return super.keyPressed(key, scanCode, modifiers);
    }

    @Override
    public void render(GuiGraphics gfx, int mouseX, int mouseY, float partialTick) {
        renderBackground(gfx, mouseX, mouseY, partialTick);
        gfx.fill(left, top, left + panelWidth, top + panelHeight, 0xFF26241F);
        gfx.renderOutline(left, top, panelWidth, panelHeight, 0xFF91805D);
        gfx.drawCenteredString(font, editing ? label(automatic ? "new_rule" : "new_order") : title,
                width / 2, top + 9, GOLD);
        super.render(gfx, mouseX, mouseY, partialTick);
        if (editing) {
            renderEditor(gfx, mouseX, mouseY);
        } else {
            renderList(gfx, mouseX, mouseY);
        }
        if (!feedback.isEmpty()) {
            gfx.fill(left + 4, top + panelHeight - 42, left + panelWidth - 4, top + panelHeight - 29, 0xFF26241F);
            gfx.drawCenteredString(font, font.plainSubstrByWidth(label(feedback).getString(), panelWidth - 14),
                    width / 2, top + panelHeight - 40, feedbackError ? AMBER : GREEN);
        }
        if (fireworksOpen) {
            recipeEditor.renderTownFireworks(gfx, mouseX, mouseY, width, height);
        }
    }

    private void renderEditor(GuiGraphics gfx, int mouseX, int mouseY) {
        int indexOfProducer = producer == ProfessionType.WORKER ? 0 : producer == ProfessionType.ALCHEMIST ? 1 : 2;
        int tabWidth = (panelWidth - 26) / 3;
        int tabX = left + 11 + indexOfProducer * (tabWidth + 2);
        gfx.fill(tabX + 1, top + 43, tabX + tabWidth - 1, top + 45, GOLD);
        gfx.drawString(font, label(automatic ? "target" : "quantity"), amount.getX(), amount.getY() - 11, PARCHMENT);
        if (automatic) {
            gfx.drawString(font, label("minimum"), minimum.getX(), minimum.getY() - 11, PARCHMENT);
        }
        if (producer == ProfessionType.FIREWORKSMAN) {
            if (!fireworksKey.isEmpty()) {
                gfx.renderItem(stack(fireworksKey), left + 12, gridY());
                gfx.drawString(font, itemName(fireworksKey), left + 34, gridY() + 4, GOLD);
            }
            gfx.drawString(font, label("batch.fireworks"), amount.getX(), amount.getY() + 23, PARCHMENT);
            return;
        }
        int hovered = productAt(mouseX, mouseY);
        int start = productPage * pageSize();
        for (int slot = 0; slot < pageSize(); slot++) {
            int x = gridX() + slot % gridColumns() * SLOT;
            int y = gridY() + slot / gridColumns() * SLOT;
            int index = start + slot;
            gfx.fill(x, y, x + 21, y + 21, index == hovered ? 0xFF554D3D : 0xFF35312A);
            if (index < matches.size()) {
                String product = matches.get(index);
                gfx.renderItem(stack(product), x + 2, y + 2);
                if (product.equals(pickedProduct)) {
                    gfx.renderOutline(x, y, 21, 21, GOLD);
                }
            }
        }
        if (matches.isEmpty()) {
            gfx.drawCenteredString(font, label("no_products"), width / 2, gridY() + 6, PARCHMENT);
        }
        String configured = configuredProduct();
        Component picked = configured.isEmpty() ? label("pick_product") : Component.literal(itemName(configured));
        gfx.drawCenteredString(font, picked, width / 2, gridY() + gridRows() * SLOT + 6, GOLD);
        if (producer == ProfessionType.ALCHEMIST) {
            gfx.drawString(font, label("batch.alchemy"), amount.getX(), amount.getY() + 23, PARCHMENT);
        }
        if (hovered >= 0) {
            gfx.renderTooltip(font, stack(matches.get(hovered)), mouseX, mouseY);
        }
    }

    private void renderList(GuiGraphics gfx, int mouseX, int mouseY) {
        ListTag list = rows();
        gfx.fill(left + (automatic ? 79 : 9), top + 44, left + (automatic ? 150 : 73), top + 46, GOLD);
        if (list.isEmpty()) {
            gfx.drawCenteredString(font, label(automatic ? "no_rules" : "no_orders"), width / 2, top + 78, PARCHMENT);
            return;
        }
        int rowWidth = panelWidth / 2 - 14;
        String hoveredProduct = "";
        for (int i = first; i < Math.min(list.size(), first + visibleRows()); i++) {
            CompoundTag row = list.getCompound(i);
            int x = left + 8;
            int y = top + 48 + (i - first) * ROW_HEIGHT;
            if (mouseX >= x && mouseX < x + rowWidth && mouseY >= y && mouseY < y + 24) {
                hoveredProduct = row.getString("Product");
            }
            gfx.renderItem(stack(row.getString("Product")), x + 4, y + 4);
            gfx.drawString(font, font.plainSubstrByWidth(itemName(row.getString("Product")), rowWidth - 30),
                    x + 24, y + 4, PARCHMENT);
            int current = row.getInt(automatic ? "Stock" : "Delivered");
            meter(gfx, x + 24, y + 16, rowWidth - 29, 3, current, row.getInt("Target"), rowColor(row));
            if (i == selected) {
                gfx.renderOutline(x, y, rowWidth, 24, GOLD);
            }
        }
        CompoundTag row = list.getCompound(selected);
        int x = left + panelWidth / 2 + 3;
        int space = panelWidth / 2 - 12;
        gfx.fill(x - 4, top + 48, x + space + 2, top + 142, 0xFF35312A);
        gfx.renderItem(stack(row.getString("Product")), x + 2, top + 54);
        gfx.drawString(font, font.plainSubstrByWidth(itemName(row.getString("Product")), space - 25), x + 23, top + 58, GOLD);
        int target = row.getInt("Target");
        int current = row.getInt(automatic ? "Stock" : "Delivered");
        meter(gfx, x + 2, top + 84, space - 4, 8, current, target, rowColor(row));
        Component summary;
        if (automatic) {
            int minimum = row.getInt("Minimum");
            int marker = x + 2 + Math.min(space - 5, (space - 4) * minimum / Math.max(1, target));
            gfx.fill(marker, top + 82, marker + 1, top + 94, 0xFFF0C978);
            summary = current < 0 ? label("stock_unknown") : label("stock", current, target);
            Component rule = label("rule_summary", minimum, target);
            gfx.drawString(font, font.plainSubstrByWidth(rule.getString(), space - 4), x + 2, top + 118, PARCHMENT);
        } else {
            summary = row.getString("Status").equals("stock_covered")
                    ? label("delivered", current) : label("progress", current, target);
            if (row.getInt("InFlight") > 0) {
                gfx.drawString(font, label("in_flight", row.getInt("InFlight")), x + 2, top + 110, GOLD);
            }
            gfx.drawString(font, label("status." + row.getString("Status")), x + 2, top + 122, rowColor(row));
            gfx.drawString(font, font.plainSubstrByWidth(row.getString("Worker"), space - 4), x + 2, top + 133, PARCHMENT);
        }
        gfx.drawString(font, font.plainSubstrByWidth(summary.getString(), space - 4), x + 2, top + 98, PARCHMENT);
        if (mouseX >= x && mouseX < x + space && mouseY >= top + 53 && mouseY < top + 72) {
            hoveredProduct = row.getString("Product");
        }
        if (!hoveredProduct.isEmpty()) {
            gfx.renderTooltip(font, stack(hoveredProduct), mouseX, mouseY);
        }
    }

    private int rowColor(CompoundTag row) {
        if (automatic) {
            return row.getInt("Stock") < row.getInt("Minimum") ? AMBER : GREEN;
        }
        return switch (row.getString("Status")) {
            case "materials", "storage", "station" -> AMBER;
            case "done", "working", "stock_covered" -> GREEN;
            default -> GOLD;
        };
    }

    private static void meter(GuiGraphics gfx, int x, int y, int width, int height, int value, int target, int color) {
        gfx.fill(x, y, x + width, y + height, 0xFF211E19);
        int filled = Math.clamp(value, 0, target) * width / Math.max(1, target);
        if (filled > 0) {
            gfx.fill(x, y, x + filled, y + height, color);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
