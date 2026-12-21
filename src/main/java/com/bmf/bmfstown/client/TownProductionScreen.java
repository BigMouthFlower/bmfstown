package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.client.ui.UiScroll;
import static com.bmf.bmfstown.client.ui.UiTheme.INVENTORY;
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
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The bookkeeper's shared town order list and workshop order editor. */
public final class TownProductionScreen extends Screen implements ResidentReturn.Source {
    private static final int ROW_HEIGHT = 27;
    private static final int SLOT = 22;
    private static final int HEADING = 0xff363636;
    private static final int TEXT = INVENTORY.ink();
    private static final int GREEN = 0xff35652c;
    private static final int AMBER = 0xff933a19;
    private final ResidentReturn returnPoint;
    private static java.lang.ref.WeakReference<Screen> opener = new java.lang.ref.WeakReference<>(null);
    private static int openingEntity;
    private static String openingToken = "";
    private final int entity;
    private BookkeepingDeskScreen desk;
    private final FireworkOrderEditor recipeEditor = new FireworkOrderEditor();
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
    private Object[] feedbackArgs = new Object[0];
    private boolean feedbackError;
    private Component hoveredReason;
    private int reasonMouseX;
    private int reasonMouseY;
    private boolean supplyOpen;
    private boolean supplyPending;
    private boolean supplySubmitting;
    private boolean supplyPartial;
    private boolean supplyFull;
    private String supplyToken = "";
    private List<SupplyRow> supplyRows = List.of();
    private int supplyScroll;
    private int ticks;
    private int first;
    private int selected;
    private String savedBinding = "";
    private java.util.UUID smithRequest;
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

    private record SupplyRow(String item, int count, boolean craftable) {}

    private TownProductionScreen(TownProductionNetwork.Snapshot packet, ResidentReturn returnPoint) {
        super(label("title"));
        this.entity = packet.entity();
        this.returnPoint = returnPoint;
        this.snapshot = packet.data();
        for (Tag key : snapshot.getList("Catalog", Tag.TAG_STRING)) {
            products.add(key.getAsString());
        }
    }

    private static Component label(String key, Object... args) {
        return Component.translatable("gui.bmfstown.production." + key, args);
    }

    public static void open(int entity) {
        var game = Minecraft.getInstance();
        Screen source = game.screen;
        if (game.player == null || !game.player.containerMenu.getCarried().isEmpty()) return;
        if (entity < 0) {
            if (!(source instanceof BookkeepingDeskScreen) || game.player.containerMenu != game.player.inventoryMenu) return;
        } else if (!(source instanceof ResidentScreen resident) || resident.getMenu() != game.player.containerMenu) return;
        opener = new java.lang.ref.WeakReference<>(source);
        openingEntity = entity;
        // For "open" only, the protocol's otherwise unused key is echoed verbatim as Product.
        // A delayed first reply must not consume a second opening of the same resident.
        openingToken = java.util.UUID.randomUUID().toString();
        ModNetworking.sendToServer(new TownProductionNetwork.Request(entity, "open", openingToken, 0, 0));
    }

    public static void receive(TownProductionNetwork.Snapshot packet) {
        Minecraft game = Minecraft.getInstance();
        if (packet.open() && openingEntity == packet.entity() && !openingToken.isEmpty()
                && openingToken.equals(packet.data().getString("Product"))
                && game.screen != null && game.screen == opener.get()) {
            opener.clear();
            openingToken = "";
            if (game.player == null || !game.player.containerMenu.getCarried().isEmpty()) return;
            if (game.screen instanceof BookkeepingDeskScreen desk && packet.entity() < 0) {
                var screen = new TownProductionScreen(packet, null);
                screen.desk = desk;
                game.setScreen(screen);
            } else if (game.screen instanceof ResidentScreen source && game.player.containerMenu == source.getMenu()) {
                var origin = source.returnPoint();
                game.player.closeContainer();
                game.setScreen(new TownProductionScreen(packet, origin));
            }
        } else if (!packet.open() && game.screen instanceof TownProductionScreen screen && screen.entity == packet.entity()) {
            screen.receiveData(packet.data());
        }
    }

    private void receiveData(CompoundTag data) {
        String reply = data.getString("Reply");
        String error = data.getString("Error");
        if (reply.equals("openSmith")) {
            if (smithRequest != null && smithRequest.toString().equals(data.getString("Request"))) {
                smithRequest = null;
                showFeedback(error.isEmpty() ? "smith_unavailable" : error, true);
            }
            return;
        }
        if (reply.equals("supplyPreview")) {
            supplyPending = false;
            if (!error.isEmpty() || data.getBoolean("Rejected")) {
                showFeedback("supply_unavailable", true);
                rebuild();
                return;
            }
            if (editing || automatic) {
                showFeedback("supply_unavailable", true);
                rebuild();
                return;
            }
            supplyOpen = true;
            supplySubmitting = false;
            supplyFull = data.getBoolean("QueueFull");
            supplyPartial = supplyFull || data.getBoolean("Partial");
            supplyToken = data.getString("SupplyToken");
            supplyRows = readSupplyRows(data);
            supplyScroll = 0;
            feedback = "";
            feedbackArgs = new Object[0];
            return;
        }
        if (reply.equals("supply")) {
            supplySubmitting = false;
            if (!error.isEmpty()) {
                clearSupplyPreview();
                showFeedback("supply_unavailable", true);
                rebuild();
                return;
            }
            handleSupplyReply(data);
            return;
        }
        if (supplyOpen) {
            return;
        }
        if (supplySubmitting && reply.equals("read")) {
            return;
        }
        CompoundTag previousSelection = rows().getCompound(selected);
        if (!error.isEmpty()) {
            if (reply.equals(pendingSave)) {
                pendingSave = "";
            }
            showFeedback(error, true);
            return;
        }
        snapshot = data;
        if (!pendingSave.isEmpty() && reply.equals(pendingSave)) {
            pendingSave = "";
            if (!data.getBoolean("Rejected")) {
                editing = false;
                selectSaved(data);
                showFeedback("saved", false);
                rebuild();
            } else {
                showFeedback("rejected", true);
            }
        } else if (!editing) {
            restoreSelection(previousSelection);
            if (!savedBinding.isEmpty()) {
                ListTag updated = rows();
                for (int i = 0; i < updated.size(); i++) {
                    CompoundTag entry = updated.getCompound(i);
                    if (entry.hasUUID("Binding") && entry.getUUID("Binding").toString().equals(savedBinding)) {
                        first = selected = i;
                        break;
                    }
                }
                savedBinding = "";
            }
            if (data.getBoolean("Rejected")) {
                showFeedback("rejected", true);
            }
            rebuild();
        }
    }

    private static List<SupplyRow> readSupplyRows(CompoundTag data) {
        ListTag list = data.getList("SupplyRows", Tag.TAG_COMPOUND);
        List<SupplyRow> rows = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            CompoundTag tag = list.getCompound(i);
            String item = tag.getString("Item");
            if (!item.isEmpty()) {
                rows.add(new SupplyRow(item, tag.getInt("Count"), tag.getBoolean("Craftable")));
            }
        }
        return List.copyOf(rows);
    }

    private void handleSupplyReply(CompoundTag data) {
        boolean rejected = data.getBoolean("Rejected");
        boolean partial = data.getBoolean("Partial");
        int added = data.getInt("Added");
        boolean hasOrders = data.contains("Orders", Tag.TAG_LIST);
        if (rejected) {
            clearSupplyPreview();
            applySupplySnapshot(data);
            showFeedback("supply_stale", true);
            rebuild();
            send("read", "", 0, 0);
            return;
        }
        if (partial) {
            supplyPartial = true;
            applySupplySnapshot(data);
            if (supplyOpen) {
                rebuild();
            } else {
                showFeedback("supply_partial", true);
                rebuild();
            }
            return;
        }
        clearSupplyPreview();
        applySupplySnapshot(data);
        showFeedback("supply_done", false, added);
        rebuild();
        if (!hasOrders) {
            send("read", "", 0, 0);
        }
    }

    private void applySupplySnapshot(CompoundTag data) {
        if (!data.contains("Orders", Tag.TAG_LIST)) {
            return;
        }
        CompoundTag previous = rows().getCompound(selected);
        if (!data.hasUUID("TownId") && snapshot.hasUUID("TownId")) {
            data.putUUID("TownId", snapshot.getUUID("TownId"));
        }
        if (!data.contains("Town", Tag.TAG_STRING) && snapshot.contains("Town", Tag.TAG_STRING)) {
            data.putString("Town", snapshot.getString("Town"));
        }
        snapshot = data;
        restoreSelection(previous);
    }

    private void clearSupplyPreview() {
        supplyOpen = false;
        supplyPartial = false;
        supplyToken = "";
        supplyRows = List.of();
        supplyScroll = 0;
    }

    private void send(String action, String key, int count, int lower) {
        ModNetworking.sendToServer(new TownProductionNetwork.Request(entity, action, key, count, lower));
    }

    @Override
    public void tick() {
        if (!editing && !supplyOpen && !supplyPending && !supplySubmitting && ++ticks % 40 == 0) {
            send("read", "", 0, 0);
        }
        if (editing && producer == ProfessionType.ALCHEMIST && !knownPotions.equals(alchemyEntries())) {
            filterProducts(search.getValue());
        }
    }

    @Override
    protected void init() {
        int previousPage = productPage;
        int previousSize = pageSize();
        String query = editing && search != null ? search.getValue() : "";
        String count = editing && amount != null ? amount.getValue() : null;
        String threshold = editing && minimum != null ? minimum.getValue() : null;
        panelWidth = Math.min(374, width - 12);
        panelHeight = Math.min(234, height - 10);
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;
        rebuild();
        if (editing && count != null) {
            search.setValue(query);
            productPage = Math.clamp(previousPage * previousSize / pageSize(), 0,
                    Math.max(0, (matches.size() - 1) / pageSize()));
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

    private int producerTabWidth() {
        int tabs = automatic ? 4 : 5;
        return (panelWidth - 22 - (tabs - 1) * 2) / tabs;
    }

    boolean takeSmithOpening(java.util.UUID request) {
        if (!editing || automatic || !request.equals(smithRequest)) return false;
        smithRequest = null;
        feedback = "";
        return true;
    }

    private void openSmithOrder() {
        if (automatic || !pendingSave.isEmpty()) return;
        smithRequest = java.util.UUID.randomUUID();
        send("openSmith", smithRequest.toString(), 0, 0);
    }

    private void rebuild() {
        clearWidgets();
        int right = left + panelWidth;
        if (editing) {
            int tabWidth = producerTabWidth();
            button("kind.workshop", left + 11, top + 24, tabWidth, () -> chooseProducer(ProfessionType.WORKER));
            button("kind.alchemy", left + 13 + tabWidth, top + 24, tabWidth, () -> chooseProducer(ProfessionType.ALCHEMIST));
            button("kind.fireworks", left + 15 + tabWidth * 2, top + 24, tabWidth, () -> chooseProducer(ProfessionType.FIREWORKSMAN));
            button("kind.scholar", left + 17 + tabWidth * 3, top + 24, tabWidth, () -> {
                if (pendingSave.isEmpty()) { smithRequest = null; BindingScreen.open(entity, false); }
            });
            if (!automatic) {
                var smith = button("kind.smith", left + 19 + tabWidth * 4, top + 24, tabWidth, this::openSmithOrder);
                smith.setTooltip(net.minecraft.client.gui.components.Tooltip.create(label("smith_personal")));
            }
            search = new EditBox(font, left + 11, top + 49, panelWidth - 22, 19, label("search"));
            search.setHint(label("search"));
            search.setResponder(this::filterProducts);
            if (producer != ProfessionType.FIREWORKSMAN) {
                addRenderableWidget(search);
            } else {
                button("configure_fireworks", left + 11, top + 49, Math.min(panelWidth - 22, 145), () -> {
                    if (pendingSave.isEmpty()) {
                        recipeEditor.begin(fireworksKey);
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
        button("back", left + (panelWidth - 66) / 2, top + panelHeight - 27, 66, this::onClose);
        int gap = topGap();
        String[] topKeys = automatic ? new String[]{"orders", "rules", "new"}
                : new String[]{"orders", "rules", "supply", "new"};
        int[] topWidths = topButtonWidths(topKeys);
        int ordersX = left + 8;
        int rulesX = ordersX + topWidths[0] + gap;
        button("orders", ordersX, top + 25, topWidths[0], () -> switchTab(false));
        button("rules", rulesX, top + 25, topWidths[1], () -> switchTab(true));
        int newWidth = automatic ? topWidths[2] : topWidths[3];
        int newX = right - 8 - newWidth;
        if (!automatic) {
            int supplyX = newX - gap - topWidths[2];
            button("supply", supplyX, top + 25, topWidths[2], () -> {
                if (!pendingSave.isEmpty() || supplyPending || supplySubmitting || supplyOpen) {
                    return;
                }
                feedback = "";
                feedbackArgs = new Object[0];
                supplyPending = true;
                send("supplyPreview", "", 0, 0);
            });
        }
        button("new", newX, top + 25, newWidth, () -> {
            if (!pendingSave.isEmpty() || supplyPending || supplySubmitting) {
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
            button("previous", left + 8, top + panelHeight - 27, 26, () -> scroll(-1));
            button("next", left + 36, top + panelHeight - 27, 26, () -> scroll(1));
        }
        if (!rows.isEmpty()) {
            button(automatic ? "remove" : "cancel", right - 88, top + panelHeight - 27, 80, () -> {
                CompoundTag row = rows().getCompound(selected);
                if (row.hasUUID("Binding")) {
                    send("cancelBinding", row.getUUID("Binding").toString(), 0, 0);
                } else if (automatic) {
                    send("unrule", row.getString("Product"), 0, 0);
                } else if (row.hasUUID("Id") && !List.of("done", "cancelled", "stock_covered").contains(row.getString("Status"))) {
                    send("cancel", row.getUUID("Id").toString(), 0, 0);
                }
            });
        }
    }

    private int topGap() {
        return panelWidth >= 320 ? 4 : 2;
    }

    private int[] topButtonWidths(String[] keys) {
        int gap = topGap();
        int budget = Math.max(keys.length, panelWidth - 16 - gap * (keys.length - 1));
        int[] widths = new int[keys.length];
        int[] minimum = new int[keys.length];
        int sum = 0;
        for (int i = 0; i < keys.length; i++) {
            String key = keys[i];
            int natural = switch (key) {
                case "orders" -> 66;
                case "rules" -> 74;
                case "new" -> 71;
                default -> Math.max(62, font.width(label("supply").getString()) + 14);
            };
            widths[i] = natural;
            minimum[i] = Math.min(natural, Math.max(16, font.width(label(key).getString()) + 6));
            sum += natural;
        }
        while (sum > budget) {
            int pick = -1;
            for (int i = 0; i < widths.length; i++) {
                if (widths[i] > minimum[i]
                        && (pick < 0 || widths[i] - minimum[i] > widths[pick] - minimum[pick])) {
                    pick = i;
                }
            }
            if (pick < 0) {
                break;
            }
            widths[pick]--;
            sum--;
        }
        while (sum > budget) {
            int pick = -1;
            for (int i = 0; i < widths.length; i++) {
                if (widths[i] > 1 && (pick < 0 || widths[i] > widths[pick])) {
                    pick = i;
                }
            }
            if (pick < 0) {
                break;
            }
            widths[pick]--;
            sum--;
        }
        return widths;
    }

    private void switchTab(boolean rules) {
        if (!pendingSave.isEmpty() || supplyPending || supplySubmitting) {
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
        smithRequest = null;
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

    private void showFeedback(String key, boolean error, Object... args) {
        feedback = key;
        feedbackArgs = args;
        feedbackError = error;
        if (editing && saveButton != null) {
            saveButton.active = pendingSave.isEmpty();
            saveButton.setMessage(label(pendingSave.isEmpty() ? "submit" : "saving"));
        }
    }

    boolean bindingRules() { return automatic; }

    void bindingSaved(String key) {
        savedBinding = key;
        backToList();
        first = selected = 0;
        send("read", "", 0, 0);
    }

    private void backToList() {
        smithRequest = null;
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

    private static ItemStack supplyStack(String id) {
        ResourceLocation location = ResourceLocation.tryParse(id);
        var item = location == null ? null : BuiltInRegistries.ITEM.get(location);
        return new ItemStack(item == null ? net.minecraft.world.item.Items.AIR : item);
    }

    private boolean supplyCanSubmit() {
        return supplyOpen && !supplySubmitting && !supplyPartial && !supplyToken.isEmpty() && supplyRows.stream().anyMatch(SupplyRow::craftable);
    }

    private int[] supplyLayout() {
        int modalWidth = Math.min(300, Math.max(40, width - 12));
        if (modalWidth > width) {
            modalWidth = Math.max(1, width);
        }
        int modalHeight = Math.min(214, Math.max(80, height - 12));
        if (modalHeight > height) {
            modalHeight = Math.max(1, height);
        }
        int modalX = (width - modalWidth) / 2;
        int modalY = (height - modalHeight) / 2;
        int footerY = modalY + modalHeight - 27;
        int listTop = modalY + (supplyPartial ? 36 : 24);
        int listHeight = Math.max(1, footerY - 5 - listTop);
        int rowHeight = Math.min(24, listHeight);
        int visible = Math.max(1, listHeight / Math.max(1, rowHeight));
        return new int[]{modalX, modalY, modalWidth, modalHeight, footerY, listTop, listHeight, rowHeight, visible};
    }

    private static boolean inBox(double mouseX, double mouseY, int x, int y, int w, int h) {
        return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
    }

    private void drawFitted(GuiGraphics gfx, Component text, int x, int width, int y, int color, boolean centered) {
        String raw = text.getString();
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

    private static void drawSupplyMarker(GuiGraphics gfx, int x, int y, int color) {
        for (int i = 0; i < 7; i++) {
            gfx.fill(x + i, y + i, x + i + 1, y + i + 1, color);
            gfx.fill(x + 6 - i, y + i, x + 7 - i, y + i + 1, color);
        }
    }

    private void clickSupply(double mouseX, double mouseY, int button) {
        if (button != 0) {
            return;
        }
        int[] layout = supplyLayout();
        int modalX = layout[0];
        int modalW = layout[2];
        int footerY = layout[4];
        int innerW = modalW - 22;
        int gap = 6;
        int backW = Math.max(1, (innerW - gap) / 2);
        int submitW = Math.max(1, innerW - gap - backW);
        int backX = modalX + 11;
        int submitX = backX + backW + gap;
        if (inBox(mouseX, mouseY, backX, footerY, backW, 20)) {
            onClose();
            return;
        }
        if (supplyCanSubmit() && inBox(mouseX, mouseY, submitX, footerY, submitW, 20)) {
            supplySubmitting = true;
            send("supply", supplyToken, 0, 0);
        }
    }

    private void renderSupply(GuiGraphics gfx, int mouseX, int mouseY) {
        int[] layout = supplyLayout();
        int modalX = layout[0];
        int modalY = layout[1];
        int modalW = layout[2];
        int modalH = layout[3];
        int footerY = layout[4];
        int listTop = layout[5];
        int listHeight = layout[6];
        int rowHeight = layout[7];
        int visible = layout[8];
        gfx.fill(0, 0, width, height, 0x88000000);
        INVENTORY.frame(gfx, modalX, modalY, modalW, modalH);
        drawFitted(gfx, label("supply_preview"), modalX + 8, modalW - 16, modalY + 6,
                INVENTORY.title(), true);
        INVENTORY.rule(gfx, modalX + 10, modalY + 19, modalW - 20);
        if (supplyPartial) {
            drawFitted(gfx, label(supplyFull?"supply_full":"supply_partial"), modalX + 8, modalW - 16, modalY + 24, AMBER, true);
        }
        int maxScroll = Math.max(0, supplyRows.size() - visible);
        supplyScroll = Math.clamp(supplyScroll, 0, maxScroll);
        boolean scrollable = supplyRows.size() > visible;
        int rowX = modalX + 8;
        int rowW = modalW - 16 - (scrollable ? 7 : 0);
        if (supplyRows.isEmpty()) {
            drawFitted(gfx, label("supply_empty"), modalX + 10, modalW - 20,
                    listTop + Math.max(0, (listHeight - font.lineHeight) / 2), TEXT, true);
        } else {
            for (int slot = 0; slot < visible; slot++) {
                int index = supplyScroll + slot;
                if (index >= supplyRows.size()) {
                    break;
                }
                SupplyRow row = supplyRows.get(index);
                int rowY = listTop + slot * rowHeight;
                boolean hover = inBox(mouseX, mouseY, rowX, rowY, rowW, rowHeight);
                INVENTORY.row(gfx, rowX, rowY, rowW, Math.max(1, rowHeight - 1), hover, false);
                ItemStack icon = supplyStack(row.item());
                int iconY = rowY + Math.max(0, (rowHeight - 16) / 2);
                gfx.renderItem(icon, rowX + 4, iconY);
                String name = icon.isEmpty() ? row.item() : icon.getHoverName().getString();
                String countText = "×" + row.count();
                int contentRight = rowX + rowW - 4;
                int markerSpace = row.craftable() ? 0 : 9;
                int countX = contentRight - markerSpace - font.width(countText);
                int textX = rowX + 24;
                int nameWidth = Math.max(1, countX - textX - 4);
                String shown = name;
                if (font.width(shown) > nameWidth) {
                    int ellipsis = font.width("…");
                    shown = nameWidth > ellipsis
                            ? font.plainSubstrByWidth(name, nameWidth - ellipsis) + "…"
                            : font.plainSubstrByWidth(name, nameWidth);
                }
                int textY = rowY + Math.max(1, (rowHeight - font.lineHeight) / 2);
                gfx.drawString(font, shown, textX, textY, row.craftable() ? TEXT : AMBER, false);
                gfx.drawString(font, countText, countX, textY, row.craftable() ? TEXT : AMBER, false);
                if (!row.craftable()) {
                    drawSupplyMarker(gfx, contentRight - 7, rowY + Math.max(0, (rowHeight - 7) / 2), AMBER);
                }
            }
            if (scrollable) {
                INVENTORY.scroll(gfx, modalX + modalW - 10, 4,
                        UiScroll.of(listTop, listHeight, visible, supplyRows.size(), supplyScroll));
            }
        }
        int innerW = modalW - 22;
        int gap = 6;
        int backW = Math.max(1, (innerW - gap) / 2);
        int submitW = Math.max(1, innerW - gap - backW);
        int backX = modalX + 11;
        int submitX = backX + backW + gap;
        boolean submitEnabled = supplyCanSubmit();
        boolean backHover = inBox(mouseX, mouseY, backX, footerY, backW, 20);
        boolean submitHover = submitEnabled && inBox(mouseX, mouseY, submitX, footerY, submitW, 20);
        INVENTORY.button(gfx, backX, footerY, backW, 20, backHover, true);
        drawFitted(gfx, label("supply_back"), backX + 3, Math.max(1, backW - 6), footerY + 5,
                INVENTORY.ink(), true);
        INVENTORY.button(gfx, submitX, footerY, submitW, 20, submitHover, submitEnabled);
        drawFitted(gfx, label("supply_submit"), submitX + 3, Math.max(1, submitW - 6), footerY + 5,
                submitEnabled ? INVENTORY.ink() : INVENTORY.disabled(), true);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double x, double y) {
        if (supplyOpen) {
            if (y != 0) {
                int[] layout = supplyLayout();
                if (inBox(mouseX, mouseY, layout[0], layout[1], layout[2], layout[3])) {
                    int maxScroll = Math.max(0, supplyRows.size() - layout[8]);
                    supplyScroll = Math.clamp(supplyScroll - (int) Math.signum(y), 0, maxScroll);
                }
            }
            return true;
        }
        if (fireworksOpen) {
            recipeEditor.scroll(y);
            return true;
        }
        if (editing && mouseX >= left && mouseX < left + panelWidth && mouseY >= gridY() && mouseY < gridY() + gridRows() * SLOT && y != 0) {
            pageProducts(y > 0 ? -1 : 1);
            return true;
        }
        if (!editing && mouseX >= left && mouseX < left + panelWidth / 2 && mouseY >= top + 48 && mouseY < top + 48 + visibleRows() * ROW_HEIGHT && y != 0) {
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
        if (supplyOpen) {
            if (UiNavigation.inventoryMouse(minecraft, button)) {
                onClose();
            } else {
                clickSupply(mouseX, mouseY, button);
            }
            return true;
        }
        if ((fireworksOpen || !(getFocused() instanceof EditBox)) && UiNavigation.inventoryMouse(minecraft, button)) {
            onClose();
            return true;
        }
        if (fireworksOpen) {
            if (button == 0) {
                fireworksOpen = recipeEditor.click(mouseX, mouseY, key -> fireworksKey = key);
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
        if (supplyOpen) {
            clearSupplyPreview();
        } else if (fireworksOpen) {
            fireworksOpen = recipeEditor.back();
        } else if (editing) {
            backToList();
        } else if (desk != null) {
            desk.backFromService();
        } else if (returnPoint != null) {
            returnPoint.reopen(this);
        } else super.onClose();
    }

    @Override public ResidentReturn residentReturn() { return returnPoint; }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (supplyOpen) {
            if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE
                    || UiNavigation.inventoryKey(minecraft, key, scanCode)) {
                onClose();
            }
            return true;
        }
        if (fireworksOpen) {
            if (UiNavigation.inventoryKey(minecraft, key, scanCode)) {
                onClose();
            } else if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) {
                fireworksOpen = recipeEditor.back();
            }
            return true;
        }
        if (!(getFocused() instanceof EditBox) && UiNavigation.inventoryKey(minecraft, key, scanCode)) {
            onClose();
            return true;
        }
        return super.keyPressed(key, scanCode, modifiers);
    }

    @Override
    public void render(GuiGraphics gfx, int mouseX, int mouseY, float partialTick) {
        hoveredReason = null;
        super.render(gfx, mouseX, mouseY, partialTick);
        center(gfx, editing ? label(automatic ? "new_rule" : "new_order") : title, top + 9, INVENTORY.title());
        if (editing) {
            renderEditor(gfx, mouseX, mouseY);
        } else {
            renderList(gfx, mouseX, mouseY);
        }
        if (!feedback.isEmpty()) {
            gfx.fill(left + 5, top + panelHeight - 42, left + panelWidth - 5, top + panelHeight - 29, INVENTORY.surface());
            center(gfx, label(feedback, feedbackArgs), top + panelHeight - 40, feedbackError ? AMBER : GREEN);
        }
        if (fireworksOpen) {
            recipeEditor.renderStandalone(gfx, mouseX, mouseY, width, height);
        }
        if (supplyOpen) {
            renderSupply(gfx, mouseX, mouseY);
        }
        if (hoveredReason != null && !fireworksOpen && !supplyOpen) {
            int wrap = Math.max(60, Math.min(260, width - 24));
            gfx.renderTooltip(font, font.split(hoveredReason, wrap), reasonMouseX, reasonMouseY);
        }
    }

    @Override public void renderBackground(GuiGraphics gfx, int mx, int my, float tick) {
        super.renderBackground(gfx, mx, my, tick);
        INVENTORY.frame(gfx, left, top, panelWidth, panelHeight);
        INVENTORY.rule(gfx, left + 10, top + 20, panelWidth - 20);
    }

    private void center(GuiGraphics gfx, Component text, int y, int color) {
        String fitted = font.plainSubstrByWidth(text.getString(), panelWidth - 16);
        gfx.drawString(font, fitted, left + (panelWidth - font.width(fitted)) / 2, y, color, false);
    }

    private void renderEditor(GuiGraphics gfx, int mouseX, int mouseY) {
        int indexOfProducer = producer == ProfessionType.WORKER ? 0 : producer == ProfessionType.ALCHEMIST ? 1 : 2;
        int tabWidth = producerTabWidth();
        int tabX = left + 11 + indexOfProducer * (tabWidth + 2);
        gfx.fill(tabX + 1, top + 43, tabX + tabWidth - 1, top + 45, HEADING);
        gfx.drawString(font, label(automatic ? "target" : "quantity"), amount.getX(), amount.getY() - 11, TEXT, false);
        if (automatic) {
            gfx.drawString(font, label("minimum"), minimum.getX(), minimum.getY() - 11, TEXT, false);
        }
        if (producer == ProfessionType.FIREWORKSMAN) {
            if (!fireworksKey.isEmpty()) {
                gfx.renderItem(stack(fireworksKey), left + 12, gridY());
                gfx.drawString(font, itemName(fireworksKey), left + 34, gridY() + 4, HEADING, false);
            }
            gfx.drawString(font, label("batch.fireworks"), amount.getX(), amount.getY() + 23, TEXT, false);
            return;
        }
        int hovered = productAt(mouseX, mouseY);
        int start = productPage * pageSize();
        for (int slot = 0; slot < pageSize(); slot++) {
            int x = gridX() + slot % gridColumns() * SLOT;
            int y = gridY() + slot / gridColumns() * SLOT;
            int index = start + slot;
            INVENTORY.well(gfx, x + 1, y + 1, 18, 18);
            if (index == hovered && index >= 0) gfx.fill(x + 2, y + 2, x + 18, y + 18, 0x70ffffff);
            if (index < matches.size()) {
                String product = matches.get(index);
                gfx.renderItem(stack(product), x + 2, y + 2);
                if (product.equals(pickedProduct)) {
                    gfx.renderOutline(x, y, 21, 21, HEADING);
                }
            }
        }
        if (matches.isEmpty()) {
            center(gfx, label("no_products"), gridY() + 6, TEXT);
        }
        String configured = configuredProduct();
        Component picked = configured.isEmpty() ? label("pick_product") : Component.literal(itemName(configured));
        center(gfx, picked, gridY() + gridRows() * SLOT + 6, HEADING);
        if (producer == ProfessionType.ALCHEMIST) {
            gfx.drawString(font, label("batch.alchemy"), amount.getX(), amount.getY() + 23, TEXT, false);
        }
        if (hovered >= 0 && !fireworksOpen) {
            gfx.renderTooltip(font, stack(matches.get(hovered)), mouseX, mouseY);
        }
    }

    private void renderList(GuiGraphics gfx, int mouseX, int mouseY) {
        ListTag list = rows();
        gfx.fill(left + (automatic ? 79 : 9), top + 44, left + (automatic ? 150 : 73), top + 46, HEADING);
        if (list.isEmpty()) {
            center(gfx, label(automatic ? "no_rules" : "no_orders"), top + 78, TEXT);
            return;
        }
        int rowWidth = panelWidth / 2 - 14;
        String hoveredProduct = "";
        for (int i = first; i < Math.min(list.size(), first + visibleRows()); i++) {
            CompoundTag row = list.getCompound(i);
            int x = left + 8;
            int y = top + 48 + (i - first) * ROW_HEIGHT;
            if (!row.hasUUID("Binding") && mouseX >= x && mouseX < x + rowWidth && mouseY >= y && mouseY < y + 24) {
                hoveredProduct = row.getString("Product");
            }
            INVENTORY.row(gfx, x + 2, y + 2, rowWidth - 4, 20, !hoveredProduct.isEmpty()
                    && mouseY >= y && mouseY < y + 24, i == selected);
            if (row.hasUUID("Binding")) {
                gfx.renderItem(new ItemStack(net.minecraft.world.item.Items.BOOK), x + 4, y + 4);
                String kind = label(row.getBoolean("Scholar") ? "kind.scholar" : "kind.binding").getString();
                gfx.drawString(font, font.plainSubstrByWidth(kind + " · "
                        + row.getString("Book"), rowWidth - 30), x + 24, y + 3, TEXT, false);
                gfx.drawString(font, font.plainSubstrByWidth(row.getString("Label"), rowWidth - 30),
                        x + 24, y + 13, TEXT, false);
                if (i == selected) gfx.renderOutline(x, y, rowWidth, 24, HEADING);
                continue;
            }
            gfx.renderItem(stack(row.getString("Product")), x + 4, y + 4);
            gfx.drawString(font, font.plainSubstrByWidth(itemName(row.getString("Product")), rowWidth - 30),
                    x + 24, y + 4, TEXT, false);
            int current = row.getInt(automatic ? "Stock" : "Delivered");
            meter(gfx, x + 24, y + 16, rowWidth - 29, 3, current, row.getInt("Target"), rowColor(row));
            if (i == selected) {
                gfx.renderOutline(x, y, rowWidth, 24, HEADING);
            }
        }
        CompoundTag row = list.getCompound(selected);
        int x = left + panelWidth / 2 + 3;
        int space = panelWidth / 2 - 12;
        int detailTop = top + 48;
        int detailH = Math.max(80, top + panelHeight - 46 - detailTop);
        int detailBottom = detailTop + detailH;
        INVENTORY.row(gfx, x - 4, detailTop, space + 6, detailH, false, false);
        Component reason = reasonFor(row);
        if (row.hasUUID("Binding")) {
            String kind = label(row.getBoolean("Scholar") ? "kind.scholar" : "kind.binding").getString();
            String book = row.getString("Book");
            drawFitted(gfx, Component.literal(book.isEmpty() ? kind : kind + " · " + book),
                    x + 2, Math.max(1, space - 5), top + 54, HEADING, false);
            int labelStart = top + 67;
            int bottom = detailBottom - 3;
            if (reason == null) {
                drawWrappedText(gfx, Component.literal(row.getString("Label")),
                        x + 2, labelStart, space - 5, bottom, TEXT, false, mouseX, mouseY);
                return;
            }
            int reasonMax = Math.max(1, (bottom - (labelStart + 10)) / 10);
            int reasonLines = Math.min(4, Math.min(reasonMax,
                    font.split(reason, Math.max(1, space - 5)).size()));
            int reasonTop = Math.max(labelStart + 10, bottom - reasonLines * 10 + 1);
            drawWrappedText(gfx, Component.literal(row.getString("Label")),
                    x + 2, labelStart, space - 5, reasonTop - 2, TEXT, false, mouseX, mouseY);
            drawWrappedText(gfx, reason, x + 2, reasonTop, space - 5, bottom,
                    AMBER, true, mouseX, mouseY);
            return;
        }
        gfx.renderItem(stack(row.getString("Product")), x + 2, top + 54);
        gfx.drawString(font, font.plainSubstrByWidth(itemName(row.getString("Product")), space - 25), x + 23, top + 58, HEADING, false);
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
            gfx.drawString(font, font.plainSubstrByWidth(rule.getString(), space - 4), x + 2, top + 118, TEXT, false);
        } else {
            summary = row.getString("Status").equals("stock_covered")
                    ? label("delivered", current) : label("progress", current, target);
            if (row.getInt("InFlight") > 0) {
                gfx.drawString(font, label("in_flight", row.getInt("InFlight")), x + 2, top + 110, HEADING, false);
            }
            gfx.drawString(font, font.plainSubstrByWidth(label("status." + row.getString("Status")).getString(), space - 4), x + 2, top + 122, rowColor(row), false);
            gfx.drawString(font, font.plainSubstrByWidth(row.getString("Worker"), space - 4), x + 2, top + 133, TEXT, false);
        }
        gfx.drawString(font, font.plainSubstrByWidth(summary.getString(), space - 4), x + 2, top + 98, TEXT, false);
        if (reason != null) {
            int bottom = detailBottom - 3;
            int reasonY = Math.min(top + 144, Math.max(top + 112, bottom - 10));
            drawWrappedText(gfx, reason, x + 2, reasonY, space - 4, bottom,
                    AMBER, true, mouseX, mouseY);
        }
        if (mouseX >= x && mouseX < x + space && mouseY >= top + 53 && mouseY < top + 72) {
            hoveredProduct = row.getString("Product");
        }
        if (!hoveredProduct.isEmpty()) {
            gfx.renderTooltip(font, stack(hoveredProduct), mouseX, mouseY);
        }
    }

    private Component reasonFor(CompoundTag row) {
        String json = row.getString("Reason");
        if (json.isEmpty()) return null;
        if (minecraft != null && minecraft.level != null) {
            try {
                Component parsed = Component.Serializer.fromJson(json, minecraft.level.registryAccess());
                if (parsed != null && !parsed.getString().isEmpty()) return parsed;
            } catch (RuntimeException ignored) {
                // Keep the plain server rendering if a saved reason cannot be decoded.
            }
        }
        return Component.literal(json);
    }

    private int drawWrappedText(GuiGraphics gfx, Component text, int x, int y, int width,
                                int maxY, int color, boolean trackHover, int mouseX, int mouseY) {
        if (text == null || text.getString().isEmpty() || width <= 0 || maxY < y) return 0;
        int wrapWidth = Math.max(1, width);
        var lines = font.split(text, wrapWidth);
        int lineH = font.lineHeight + 1;
        int maxLines = Math.max(0, (maxY - y + 1) / lineH);
        if (maxLines <= 0) return 0;
        if (lines.size() <= maxLines) {
            for (int i = 0; i < lines.size(); i++) {
                gfx.drawString(font, lines.get(i), x, y + i * lineH, color, false);
            }
        } else {
            for (int i = 0; i < maxLines - 1; i++) {
                gfx.drawString(font, lines.get(i), x, y + i * lineH, color, false);
            }
            StringBuilder line = new StringBuilder();
            lines.get(maxLines - 1).accept((index, style, codePoint) -> {
                line.appendCodePoint(codePoint);
                return true;
            });
            String last = line.toString();
            int ellipsis = font.width("…");
            String clipped = wrapWidth > ellipsis
                    ? font.plainSubstrByWidth(last, wrapWidth - ellipsis) + "…"
                    : font.plainSubstrByWidth(last, wrapWidth);
            gfx.drawString(font, clipped, x, y + (maxLines - 1) * lineH, color, false);
        }
        int drawn = Math.min(lines.size(), maxLines);
        if (trackHover && mouseX >= x && mouseX < x + wrapWidth
                && mouseY >= y && mouseY < y + drawn * lineH) {
            hoveredReason = text;
            reasonMouseX = mouseX;
            reasonMouseY = mouseY;
        }
        return drawn;
    }

    private int rowColor(CompoundTag row) {
        if (automatic) {
            return row.getInt("Stock") < row.getInt("Minimum") ? AMBER : GREEN;
        }
        return switch (row.getString("Status")) {
            case "materials", "storage", "station" -> AMBER;
            case "done", "working", "stock_covered" -> GREEN;
            default -> HEADING;
        };
    }

    private static void meter(GuiGraphics gfx, int x, int y, int width, int height, int value, int target, int color) {
        gfx.fill(x, y, x + width, y + height, 0xffababab);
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
