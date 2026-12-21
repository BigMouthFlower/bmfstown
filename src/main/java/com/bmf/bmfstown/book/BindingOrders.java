package com.bmf.bmfstown.book;

import com.bmf.bmfstown.entity.JobKit;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownProduction;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.TownZone;
import com.bmf.bmfstown.town.WorkshopInventory;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Persistent binding commissions and town binding rules.
 *
 * <p>Personal orders belong to one player and one scholar. The selected book and
 * one material are taken into escrow on creation and are returned on cancel,
 * scholar failure, or claim after completion. Town orders and rules operate on
 * a loaded chiseled bookshelf slot in a WORK zone, validate the complete
 * snapshot immediately before writing, and take materials only from the same
 * town's registered containers.</p>
 */
public final class BindingOrders extends SavedData {
    public static final String DATA_NAME = "bmfstown_binding_orders";
    private static final int MAX_ACTIVE_ORDERS = 64;
    private static final int MAX_SELECTIONS = 4096;
    private static final int SHELF_SLOTS = 6;

    private final Map<UUID, TownData> towns = new LinkedHashMap<>();
    private final Map<String, Selection> selections = new LinkedHashMap<>();

    private static final class TownData {
        final List<Rule> rules = new ArrayList<>();
        final List<Order> orders = new ArrayList<>();
    }

    private static final class Rule {
        UUID id;
        int theme;
        int inlay;
        long created;
    }

    private static final class Order {
        UUID id;
        boolean personal;
        UUID owner;
        UUID scholar;
        String dimension = "";
        int theme;
        int inlay;
        boolean completed;
        long created;
        ItemStack heldBook = ItemStack.EMPTY;
        ItemStack heldMaterial = ItemStack.EMPTY;
        ItemStack result = ItemStack.EMPTY;
        final List<ItemStack> refunds = new ArrayList<>();
        BlockPos shelfPos;
        int shelfSlot;
        ItemStack expected = ItemStack.EMPTY;
    }

    final ListTag scholarPlans = new ListTag();
    final Map<UUID, Long> lastLibraryScan = new LinkedHashMap<>();

    public static ItemStack selectedShelfBook(ServerPlayer player, Town town, String token, boolean personal) {
        BindingOrders store = get(player.serverLevel());
        Selection s = store.selections.get(token);
        if (s == null || !town.isMember(player.getUUID()) || !s.player.equals(player.getUUID())
                || !s.town.equals(town.id()) || s.personal != personal || !"shelf".equals(s.kind)
                || !town.dimension().equals(s.dimension)) return ItemStack.EMPTY;
        ServerLevel level = townLevel(player.serverLevel(), town);
        if (level == null) return ItemStack.EMPTY;
        var shelf = shelfAt(level, town, s.pos);
        if (shelf == null || !ItemStack.matches(s.stack, shelf.getItem(s.slot))) return ItemStack.EMPTY;
        store.selections.remove(token);
        return s.stack.copy();
    }

    private static final class Selection {
        String key;
        UUID player;
        UUID town;
        boolean personal;
        String kind;
        String dimension = "";
        int slot;
        BlockPos pos;
        ItemStack stack = ItemStack.EMPTY;
        long created;
    }

    private record MaterialRef(Container container, int slot) {}
    private record ShelfCandidate(BlockPos pos, int slot, ChiseledBookShelfBlockEntity shelf, ItemStack stack) {}

    public BindingOrders() {}

    public static BindingOrders get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(BindingOrders::new, BindingOrders::load),
                DATA_NAME);
    }

    private static ServerLevel serverLevel(ServerPlayer player) {
        return player.level() instanceof ServerLevel level ? level : player.serverLevel();
    }

    @Nullable
    private static ServerLevel townLevel(@Nullable ServerLevel context, @Nullable Town town) {
        if (context == null || town == null || context.getServer() == null) {
            return null;
        }
        for (ServerLevel level : context.getServer().getAllLevels()) {
            if (level.dimension().location().toString().equals(town.dimension())) {
                return level;
            }
        }
        return null;
    }

    private TownData data(UUID townId) {
        return towns.computeIfAbsent(townId, ignored -> new TownData());
    }

    // ------------------------------------------------------------------
    // Public API
    // ------------------------------------------------------------------

    /** Read-only snapshot for a personal scholar view or the town plan view. */
    // Production list refreshes must never rebuild the shelf picker or expose private commissions.
    public static void appendPlan(ServerLevel level, Town town, ListTag orders, ListTag rules) {
        BindingOrders store = get(level);
        TownData data = store.towns.get(town.id());
        if (data == null) return;
        for (Order order : data.orders) {
            if (order.personal || order.completed) continue;
            CompoundTag row = store.townOrderRow(level, town, order, level.registryAccess());
            addPlanRow(orders, order.id, order.expected.getHoverName().getString(), row);
        }
        for (Rule rule : data.rules) {
            CompoundTag row = store.ruleRow(level, town, rule, level.registryAccess());
            addPlanRow(rules, rule.id, themeName(rule.theme), row);
        }
    }

    private static void addPlanRow(ListTag list, UUID id, String name, CompoundTag source) {
        CompoundTag entry = new CompoundTag();
        entry.putUUID("Binding", id);
        entry.putUUID("Id", id);
        entry.putString("Product", "binding|" + id);
        entry.putString("Book", name);
        entry.putString("Label", source.getString("Label"));
        entry.putBoolean("NeedsWorker", source.getBoolean("NeedsWorker"));
        if (source.contains("Reason")) entry.putString("Reason", source.getString("Reason"));
        list.add(0, entry);
    }

    public static CompoundTag view(ServerPlayer player, Town town, @Nullable Resident scholar) {
        ServerLevel level = serverLevel(player);
        return viewWith(get(level), player, town, scholar);
    }

    static CompoundTag viewWith(BindingOrders store, ServerPlayer player, Town town, @Nullable Resident scholar) {
        CompoundTag out = new CompoundTag();
        ListTag books = new ListTag();
        ListTag orders = new ListTag();
        out.put("Books", books);
        out.put("Orders", orders);
        if (store == null || player == null || town == null || !town.isMember(player.getUUID())) {
            return out;
        }
        ServerLevel base = serverLevel(player);
        boolean personal = scholar != null;
        ServerLevel sourceLevel = personal ? base : townLevel(base, town);
        HolderLookup.Provider registries = sourceLevel != null
                ? sourceLevel.registryAccess() : player.registryAccess();

        // A fresh view invalidates that viewer's older selection tokens.
        Iterator<Map.Entry<String, Selection>> it = store.selections.entrySet().iterator();
        while (it.hasNext()) {
            Selection selection = it.next().getValue();
            if (selection.player.equals(player.getUUID()) && selection.town.equals(town.id())
                    && selection.personal == personal) {
                it.remove();
            }
        }

        if (personal) {
            Inventory inv = player.getInventory();
            for (int slot = 0; slot < inv.getContainerSize(); slot++) {
                ItemStack stack = inv.getItem(slot);
                if (!isBindable(stack)) {
                    continue;
                }
                String key = "inv:" + slot + ":" + UUID.randomUUID();
                Selection selection = new Selection();
                selection.key = key;
                selection.player = player.getUUID();
                selection.town = town.id();
                selection.personal = true;
                selection.kind = "inv";
                selection.dimension = base == null ? town.dimension() : base.dimension().location().toString();
                selection.slot = slot;
                selection.stack = stack.copy();
                selection.created = base == null ? 0L : base.getGameTime();
                store.addSelection(selection);
                books.add(bookRow(stack, key, Component.translatable(
                        "gui.bmfstown.binding.place.inventory", slot + 1).getString(), registries));
            }
        }
        if (sourceLevel != null) {
            ListTag catalogue = personal ? new ListTag() : books;
            if (personal) {
                out.put("ShelfBooks", catalogue);
                out.putString("CurrentCopy", ScholarPlans.currentTitle(scholar));
            }
            for (BlockPos pos : shelfPositions(sourceLevel, town)) {
                BlockEntity be = sourceLevel.getBlockEntity(pos);
                if (!(be instanceof ChiseledBookShelfBlockEntity shelf)) {
                    continue;
                }
                for (int slot = 0; slot < Math.min(SHELF_SLOTS, shelf.getContainerSize()); slot++) {
                    ItemStack stack = shelf.getItem(slot);
                    if (!isBindable(stack)) {
                        continue;
                    }
                    String key = "shelf:" + town.dimension() + ":" + pos.getX() + ","
                            + pos.getY() + "," + pos.getZ() + ":" + slot + ":" + UUID.randomUUID();
                    Selection selection = new Selection();
                    selection.key = key;
                    selection.player = player.getUUID();
                    selection.town = town.id();
                    selection.personal = personal;
                    selection.kind = "shelf";
                    selection.dimension = town.dimension();
                    selection.slot = slot;
                    selection.pos = pos.immutable();
                    selection.stack = stack.copy();
                    selection.created = sourceLevel.getGameTime();
                    store.addSelection(selection);
                    catalogue.add(bookRow(stack, key, Component.translatable(
                            "gui.bmfstown.binding.place.shelf", pos.getX(), pos.getY(), pos.getZ(),
                            slot + 1).getString(), registries));
                }
            }
        }

        TownData townData = store.towns.get(town.id());
        if (townData != null) {
            if (!personal) for (Rule rule : townData.rules) {
                orders.add(store.ruleRow(sourceLevel != null ? sourceLevel : base, town, rule, registries));
            }
            for (Order order : townData.orders) {
                if (personal) {
                    if (!order.personal || !player.getUUID().equals(order.owner)) {
                        continue;
                    }
                    orders.add(store.personalOrderRow(base, town, order, registries));
                } else if (!order.personal) {
                    orders.add(store.townOrderRow(sourceLevel != null ? sourceLevel : base, town, order, registries));
                }
            }
        }
        return out;
    }

    /** Apply one UI action. All state, escrow and material changes happen in one server tick. */
    public static String act(ServerPlayer player, Town town, @Nullable Resident scholar, CompoundTag request) {
        if (player == null || town == null || request == null) {
            return "missing";
        }
        if (!player.isAlive() || player.isSpectator() || !town.isMember(player.getUUID())) {
            return "permission";
        }
        ServerLevel level = serverLevel(player);
        BindingOrders store = get(level);
        String action = request.getString("Action");
        boolean personal = scholar != null;
        return switch (action) {
            case "order" -> store.createOrder(player, town, scholar, personal, request);
            case "rule" -> store.createRule(player, town, personal, request);
            case "cancel" -> store.cancel(player, town, personal, request);
            case "claim" -> store.claim(player, town, request);
            default -> "missing";
        };
    }

    /** Cheap check used by the goal to know whether it still owns any task. */
    public static boolean hasAssignedWork(ServerLevel level, Town town, Resident scholar) {
        if (level == null || town == null || scholar == null) {
            return false;
        }
        TownData data = get(level).towns.get(town.id());
        if (data == null) {
            return false;
        }
        for (Order order : data.orders) {
            if (order.personal && !order.completed && scholar.getUUID().equals(order.scholar)) {
                return true;
            }
        }
        if (!TownProduction.get(level).hasBookkeeper(town.id(), level.getGameTime())) {
            return false;
        }
        for (Order order : data.orders) {
            if (!order.personal && !order.completed) {
                return true;
            }
        }
        return !data.rules.isEmpty();
    }

    /** Full actionability check including shelf contents and available material. */
    public static boolean hasActionableWork(ServerLevel level, Town town, Resident scholar) {
        if (!hasAssignedWork(level, town, scholar)) {
            return false;
        }
        BindingOrders store = get(level);
        TownData data = store.towns.get(town.id());
        if (data == null) {
            return false;
        }
        for (Order order : data.orders) {
            if (order.personal && !order.completed && scholar.getUUID().equals(order.scholar)) {
                return !order.heldBook.isEmpty() && isBindable(order.heldBook);
            }
        }
        if (!TownProduction.get(level).hasBookkeeper(town.id(), level.getGameTime())) {
            return false;
        }
        ServerLevel townLevel = townLevel(level, town);
        if (townLevel == null) {
            return false;
        }
        for (Order order : data.orders) {
            if (!order.personal && !order.completed && store.townOrderActionable(townLevel, town, data, order)) {
                return true;
            }
        }
        for (Rule rule : data.rules) {
            if (store.ruleActionable(townLevel, town, data, rule)) {
                return true;
            }
        }
        return false;
    }

    /** Process exactly one pending binding at the lectern. Server thread only. */
    public static boolean processNext(ServerLevel level, Town town, Resident scholar) {
        if (level == null || town == null || scholar == null) {
            return false;
        }
        BindingOrders store = get(level);
        TownData data = store.towns.get(town.id());
        if (data == null) {
            return false;
        }
        // Personal commissions always go first.
        for (Order order : new ArrayList<>(data.orders)) {
            if (order.personal && !order.completed && scholar.getUUID().equals(order.scholar)) {
                return store.processPersonal(level, town, data, order);
            }
        }
        if (!TownProduction.get(level).hasBookkeeper(town.id(), level.getGameTime())) {
            return false;
        }
        ServerLevel townLevel = townLevel(level, town);
        if (townLevel == null) {
            return false;
        }
        // Explicit town orders run before category rules.
        for (Order order : new ArrayList<>(data.orders)) {
            if (!order.personal && !order.completed && store.processTownOrder(townLevel, town, data, order)) {
                return true;
            }
        }
        for (Rule rule : new ArrayList<>(data.rules)) {
            if (store.processRule(townLevel, town, data, rule)) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------
    // Actions
    // ------------------------------------------------------------------

    private String createOrder(ServerPlayer player, Town town, @Nullable Resident scholar,
                               boolean personal, CompoundTag request) {
        String key = request.getString("Key");
        if (key.isEmpty() || !request.contains("Inlay", Tag.TAG_INT)) {
            return "missing";
        }
        int requestedInlay = request.getInt("Inlay");
        if (requestedInlay < -1 || requestedInlay >= BookBinding.Inlay.values().length) {
            return "missing";
        }
        int requestedTheme = request.contains("Theme", Tag.TAG_INT) ? request.getInt("Theme") : 0;
        if (requestedTheme < 0 || requestedTheme >= BookBinding.Theme.values().length) {
            return "missing";
        }
        Selection selection = this.selections.get(key);
        if (selection == null) {
            return "missing";
        }
        if (!selection.player.equals(player.getUUID()) || !selection.town.equals(town.id())) {
            return "missing";
        }
        if (selection.personal != personal) {
            return "changed";
        }
        if (personal && !scholarUsable(scholar, town)) {
            return "permission";
        }
        ServerLevel level = serverLevel(player);
        if (personal) {
            return this.createPersonalOrder(player, town, scholar, selection, requestedInlay,
                    requestedTheme, level);
        }
        return this.createTownOrder(player, town, selection, requestedInlay, requestedTheme, level);
    }

    private String createPersonalOrder(ServerPlayer player, Town town, Resident scholar,
                                       Selection selection, int requestedInlay, int requestedTheme,
                                       ServerLevel level) {
        if (!"inv".equals(selection.kind)) {
            return "changed";
        }
        Inventory inv = player.getInventory();
        if (selection.slot < 0 || selection.slot >= inv.getContainerSize()) {
            this.selections.remove(selection.key);
            setDirty();
            return "changed";
        }
        ItemStack current = inv.getItem(selection.slot);
        if (current.isEmpty() || !ItemStack.matches(current, selection.stack)) {
            this.selections.remove(selection.key);
            setDirty();
            return "changed";
        }
        if (!isBindable(current)) {
            return "book";
        }
        BookBinding.Theme theme = BookBinding.theme(current);
        if (requestedTheme > 0 && requestedTheme != theme.ordinal()) {
            return "changed";
        }
        int concreteInlay = requestedInlay;
        if (requestedInlay == -1) {
            concreteInlay = chooseMaterialFromInventory(inv, level.getRandom());
            if (concreteInlay < 0) {
                return "material";
            }
        }
        BookBinding.Inlay target = BookBinding.Inlay.values()[concreteInlay];
        BookBinding.Inlay prior = BookBinding.inlay(current);
        if (target == BookBinding.Inlay.NONE ? prior == BookBinding.Inlay.NONE : prior == target) {
            return "changed";
        }
        int materialSlot = -1;
        if (target != BookBinding.Inlay.NONE) {
            materialSlot = findMaterialSlot(inv, BookBinding.material(target));
            if (materialSlot < 0) {
                return "material";
            }
        }
        TownData data = data(town.id());
        if (activeOrders(data) >= MAX_ACTIVE_ORDERS) {
            return "busy";
        }
        ItemStack book = takeOne(inv, selection.slot);
        if (book.isEmpty()) {
            return "changed";
        }
        ItemStack material = materialSlot >= 0 ? takeOne(inv, materialSlot) : ItemStack.EMPTY;
        if (target != BookBinding.Inlay.NONE && material.isEmpty()) {
            // Should not happen after validation; restore the book rather than lose it.
            giveOrDrop(player, book);
            return "material";
        }
        inv.setChanged();
        Order order = new Order();
        order.id = UUID.randomUUID();
        order.personal = true;
        order.owner = player.getUUID();
        order.scholar = scholar.getUUID();
        order.dimension = town.dimension();
        order.theme = theme.ordinal();
        order.inlay = concreteInlay;
        order.heldBook = book;
        order.heldMaterial = material;
        order.created = level.getGameTime();
        data.orders.add(order);
        this.selections.remove(selection.key);
        setDirty();
        return "ok";
    }

    private String createTownOrder(ServerPlayer player, Town town, Selection selection,
                                   int requestedInlay, int requestedTheme, ServerLevel base) {
        if (!"shelf".equals(selection.kind) || !town.dimension().equals(selection.dimension)) {
            return "changed";
        }
        ServerLevel level = townLevel(base, town);
        if (level == null || selection.pos == null) {
            return "missing";
        }
        ChiseledBookShelfBlockEntity shelf = shelfAt(level, town, selection.pos);
        if (shelf == null || selection.slot < 0 || selection.slot >= shelf.getContainerSize()) {
            this.selections.remove(selection.key);
            setDirty();
            return "changed";
        }
        ItemStack current = shelf.getItem(selection.slot);
        if (current.isEmpty() || !ItemStack.matches(current, selection.stack)) {
            this.selections.remove(selection.key);
            setDirty();
            return "changed";
        }
        if (current.getCount() != 1) {
            return "book";
        }
        if (!isBindable(current)) {
            return "book";
        }
        BookBinding.Theme theme = BookBinding.theme(current);
        if (requestedTheme > 0 && requestedTheme != theme.ordinal()) {
            return "changed";
        }
        BookBinding.Inlay prior = BookBinding.inlay(current);
        if (requestedInlay == BookBinding.Inlay.NONE.ordinal()) {
            if (prior == BookBinding.Inlay.NONE) {
                return "changed";
            }
        } else if (requestedInlay > 0 && prior.ordinal() == requestedInlay) {
            return "changed";
        }
        if (requestedInlay == -1 || requestedInlay > 0) {
            if (!hasMaterialFor(level, town, requestedInlay)) {
                return "material";
            }
        }
        TownData data = data(town.id());
        if (activeOrders(data) >= MAX_ACTIVE_ORDERS) {
            return "busy";
        }
        if (hasPendingTownOrder(data, selection.pos, selection.slot)) {
            return "busy";
        }
        Order order = new Order();
        order.id = UUID.randomUUID();
        order.personal = false;
        order.owner = player.getUUID();
        order.dimension = town.dimension();
        order.theme = theme.ordinal();
        order.inlay = requestedInlay;
        order.shelfPos = selection.pos.immutable();
        order.shelfSlot = selection.slot;
        order.expected = current.copy();
        order.created = level.getGameTime();
        data.orders.add(order);
        this.selections.remove(selection.key);
        setDirty();
        return "ok";
    }

    private String createRule(ServerPlayer player, Town town, boolean personal, CompoundTag request) {
        if (personal) {
            return "permission";
        }
        if (!request.contains("Theme", Tag.TAG_INT) || !request.contains("Inlay", Tag.TAG_INT)) {
            return "missing";
        }
        int theme = request.getInt("Theme");
        int inlay = request.getInt("Inlay");
        if (theme <= 0 || theme >= BookBinding.Theme.values().length
                || inlay < -1 || inlay >= BookBinding.Inlay.values().length) {
            return "missing";
        }
        TownData data = data(town.id());
        Rule byKey = null;
        String requestedKey = request.getString("Key");
        if (!requestedKey.isEmpty()) {
            for (Rule rule : data.rules) {
                if (rule.id.toString().equals(requestedKey)) {
                    byKey = rule;
                    break;
                }
            }
        }
        Rule byTheme = findRule(data, theme);
        Rule target = byKey != null ? byKey : byTheme;
        if (byTheme != null && request.contains("Replace", Tag.TAG_BYTE)
                && !request.getBoolean("Replace")) {
            return "busy";
        }
        ServerLevel level = serverLevel(player);
        if (target == null) {
            Rule rule = new Rule();
            rule.id = UUID.randomUUID();
            rule.theme = theme;
            rule.inlay = inlay;
            rule.created = level.getGameTime();
            data.rules.add(rule);
        } else {
            if (byTheme != null && byTheme != target) {
                data.rules.remove(byTheme);
            }
            target.theme = theme;
            target.inlay = inlay;
            target.created = level.getGameTime();
        }
        setDirty();
        return "ok";
    }

    private String cancel(ServerPlayer player, Town town, boolean personal, CompoundTag request) {
        String key = request.getString("Key");
        if (key.isEmpty()) {
            return "missing";
        }
        TownData data = this.towns.get(town.id());
        if (data == null) {
            return "missing";
        }
        Rule rule = findRule(data, key);
        if (rule != null) {
            if (personal) return "permission";
            data.rules.remove(rule);
            setDirty();
            return "ok";
        }
        Order order = findOrder(data, key);
        if (order == null) {
            return "missing";
        }
        if (personal != order.personal) return "permission";
        if (order.personal && !player.getUUID().equals(order.owner)) {
            return "permission";
        }
        if (order.personal) {
            if (!returnOrderContents(player, order)) return "full";
        }
        data.orders.remove(order);
        setDirty();
        return "ok";
    }

    private String claim(ServerPlayer player, Town town, CompoundTag request) {
        String key = request.getString("Key");
        if (key.isEmpty()) {
            return "missing";
        }
        TownData data = this.towns.get(town.id());
        if (data == null) {
            return "missing";
        }
        Order order = findOrder(data, key);
        if (order == null || !order.personal) {
            return "missing";
        }
        if (!player.getUUID().equals(order.owner)) {
            return "permission";
        }
        if (order.completed) {
            if (!returnOrderContents(player, order)) return "full";
            data.orders.remove(order);
            setDirty();
            return "ok";
        }
        if (!scholarValid(serverLevel(player), town, order.scholar)) {
            if (!returnOrderContents(player, order)) return "full";
            data.orders.remove(order);
            setDirty();
            return "ok";
        }
        return "busy";
    }

    // ------------------------------------------------------------------
    // Processing
    // ------------------------------------------------------------------

    private boolean processPersonal(ServerLevel level, Town town, TownData data, Order order) {
        if (order.heldBook.isEmpty() || order.heldBook.getCount() != 1 || !isBindable(order.heldBook)) {
            return false;
        }
        if (order.inlay < 0 || order.inlay >= BookBinding.Inlay.values().length) {
            return false;
        }
        BookBinding.Inlay target = BookBinding.Inlay.values()[order.inlay];
        ItemStack book = order.heldBook.copyWithCount(1);
        BookBinding.Inlay prior = BookBinding.inlay(book);
        if (target == BookBinding.Inlay.NONE ? prior == BookBinding.Inlay.NONE : prior == target) {
            order.refunds.clear();
            if (!order.heldMaterial.isEmpty()) {
                order.refunds.add(order.heldMaterial.copy());
            }
            order.heldMaterial = ItemStack.EMPTY;
            order.result = order.heldBook.copyWithCount(1);
            order.heldBook = ItemStack.EMPTY;
            order.completed = true;
        } else {
            if (target != BookBinding.Inlay.NONE) {
                Item material = BookBinding.material(target);
                if (order.heldMaterial.isEmpty() || !order.heldMaterial.is(material)) {
                    return false;
                }
            }
            ItemStack old = BookBinding.applyPaid(book, target);
            if (BookBinding.inlay(book) != target) {
                return false;
            }
            order.heldMaterial = ItemStack.EMPTY;
            order.refunds.clear();
            if (!old.isEmpty()) {
                order.refunds.add(old);
            }
            order.result = book;
            order.heldBook = ItemStack.EMPTY;
            order.completed = true;
        }
        setDirty();
        ServerPlayer owner = level.getServer().getPlayerList().getPlayer(order.owner);
        if (owner != null && owner.isAlive() && !owner.isRemoved()) {
            if (!returnOrderContents(owner, order)) {
                owner.displayClientMessage(Component.translatable("gui.bmfstown.binding.result.full"), false);
                return true;
            }
            owner.displayClientMessage(Component.translatable("gui.bmfstown.binding.delivered"), false);
            data.orders.remove(order);
            setDirty();
        }
        return true;
    }

    private boolean processTownOrder(ServerLevel level, Town town, TownData data, Order order) {
        if (order.shelfPos != null && !level.hasChunkAt(order.shelfPos)) return false;
        ChiseledBookShelfBlockEntity shelf = shelfAt(level, town, order.shelfPos);
        if (shelf == null || order.shelfSlot < 0 || order.shelfSlot >= shelf.getContainerSize()) {
            data.orders.remove(order);
            setDirty();
            return true;
        }
        ItemStack current = shelf.getItem(order.shelfSlot);
        if (current.isEmpty() || current.getCount() != 1 || !ItemStack.matches(current, order.expected)
                || !isBindable(current)) {
            // Never touch a swapped or missing book, and consume no material.
            data.orders.remove(order);
            setDirty();
            return true;
        }
        if (order.inlay < -1 || order.inlay >= BookBinding.Inlay.values().length) {
            data.orders.remove(order);
            setDirty();
            return true;
        }
        BookBinding.Inlay prior = BookBinding.inlay(current);
        int concreteInlay = order.inlay;
        if (concreteInlay == -1) {
            concreteInlay = chooseMaterialFromTown(level, town, level.getRandom());
            if (concreteInlay <= 0) {
                return false;
            }
        }
        BookBinding.Inlay target = BookBinding.Inlay.values()[concreteInlay];
        if (target == BookBinding.Inlay.NONE) {
            if (prior == BookBinding.Inlay.NONE) {
                data.orders.remove(order);
                setDirty();
                return true;
            }
        } else if (prior == target) {
            data.orders.remove(order);
            setDirty();
            return true;
        }
        ItemStack copy = current.copy();
        ItemStack old = BookBinding.applyPaid(copy, target);
        if (BookBinding.inlay(copy) != target) {
            return false;
        }
        if (target != BookBinding.Inlay.NONE && !consumeMaterial(level, town, target)) {
            return false;
        }
        shelf.setItem(order.shelfSlot, copy);
        shelf.setChanged();
        if (!old.isEmpty()) {
            returnMaterialToTown(level, town, old, order.shelfPos);
        }
        data.orders.remove(order);
        setDirty();
        return true;
    }

    private boolean processRule(ServerLevel level, Town town, TownData data, Rule rule) {
        ShelfCandidate candidate = firstRuleCandidate(level, town, data, rule);
        if (candidate == null) {
            return false;
        }
        int concreteInlay;
        if (rule.inlay == BookBinding.Inlay.NONE.ordinal()) {
            concreteInlay = BookBinding.Inlay.NONE.ordinal();
        } else if (rule.inlay == -1) {
            concreteInlay = chooseMaterialFromTown(level, town, level.getRandom());
            if (concreteInlay <= 0) {
                return false;
            }
        } else if (rule.inlay > 0 && rule.inlay < BookBinding.Inlay.values().length) {
            concreteInlay = rule.inlay;
        } else {
            return false;
        }
        BookBinding.Inlay target = BookBinding.Inlay.values()[concreteInlay];
        ItemStack copy = candidate.stack.copy();
        ItemStack old = BookBinding.applyPaid(copy, target);
        if (BookBinding.inlay(copy) != target) {
            return false;
        }
        if (target != BookBinding.Inlay.NONE && !consumeMaterial(level, town, target)) {
            return false;
        }
        candidate.shelf.setItem(candidate.slot, copy);
        candidate.shelf.setChanged();
        if (!old.isEmpty()) {
            returnMaterialToTown(level, town, old, candidate.pos);
        }
        setDirty();
        return true;
    }

    private boolean townOrderActionable(ServerLevel level, Town town, TownData data, Order order) {
        if (order.shelfPos != null && !level.hasChunkAt(order.shelfPos)) return false;
        ChiseledBookShelfBlockEntity shelf = shelfAt(level, town, order.shelfPos);
        if (shelf == null || order.shelfSlot < 0 || order.shelfSlot >= shelf.getContainerSize()) {
            return false;
        }
        ItemStack current = shelf.getItem(order.shelfSlot);
        if (current.isEmpty() || current.getCount() != 1 || !ItemStack.matches(current, order.expected)
                || !isBindable(current)) {
            return false;
        }
        if (order.inlay < -1 || order.inlay >= BookBinding.Inlay.values().length) {
            return false;
        }
        BookBinding.Inlay prior = BookBinding.inlay(current);
        if (order.inlay == BookBinding.Inlay.NONE.ordinal()) {
            return prior != BookBinding.Inlay.NONE;
        }
        if (order.inlay > 0 && prior.ordinal() == order.inlay) {
            return false;
        }
        if (order.inlay == -1) {
            return hasMaterialFor(level, town, -1);
        }
        return hasMaterialFor(level, town, order.inlay);
    }

    private boolean ruleActionable(ServerLevel level, Town town, TownData data, Rule rule) {
        if (firstRuleCandidate(level, town, data, rule) == null) {
            return false;
        }
        if (rule.inlay == BookBinding.Inlay.NONE.ordinal()) {
            return true;
        }
        return hasMaterialFor(level, town, rule.inlay);
    }

    @Nullable
    private ShelfCandidate firstRuleCandidate(ServerLevel level, Town town, TownData data, Rule rule) {
        if (rule.theme <= 0 || rule.theme >= BookBinding.Theme.values().length
                || rule.inlay < -1 || rule.inlay >= BookBinding.Inlay.values().length) {
            return null;
        }
        for (BlockPos pos : shelfPositions(level, town)) {
            ChiseledBookShelfBlockEntity shelf = shelfAt(level, town, pos);
            if (shelf == null) {
                continue;
            }
            for (int slot = 0; slot < Math.min(SHELF_SLOTS, shelf.getContainerSize()); slot++) {
                ItemStack stack = shelf.getItem(slot);
                if (stack.isEmpty() || stack.getCount() != 1 || !isBindable(stack)) {
                    continue;
                }
                if (BookBinding.theme(stack).ordinal() != rule.theme) {
                    continue;
                }
                if (hasPendingTownOrder(data, pos, slot)) {
                    continue;
                }
                BookBinding.Inlay prior = BookBinding.inlay(stack);
                if (rule.inlay == BookBinding.Inlay.NONE.ordinal()) {
                    if (prior == BookBinding.Inlay.NONE) {
                        continue;
                    }
                } else if (prior != BookBinding.Inlay.NONE) {
                    continue;
                }
                return new ShelfCandidate(pos, slot, shelf, stack.copy());
            }
        }
        return null;
    }

    // ------------------------------------------------------------------
    // Labels / rows
    // ------------------------------------------------------------------

    private static CompoundTag bookRow(ItemStack stack, String key, String place,
                                       HolderLookup.Provider registries) {
        CompoundTag row = new CompoundTag();
        row.put("Stack", stack.save(registries));
        row.putString("Key", key);
        row.putString("Place", place);
        row.putInt("Theme", BookBinding.theme(stack).ordinal());
        row.putInt("Inlay", BookBinding.inlay(stack).ordinal());
        return row;
    }

    private CompoundTag ruleRow(@Nullable ServerLevel level, Town town, Rule rule,
                                HolderLookup.Provider registries) {
        CompoundTag row = new CompoundTag();
        String key = rule.id.toString();
        String theme = themeName(rule.theme);
        String action;
        if (rule.inlay == BookBinding.Inlay.NONE.ordinal()) {
            action = Component.translatable("gui.bmfstown.binding.rule.remove").getString();
        } else if (rule.inlay == -1) {
            action = Component.translatable("gui.bmfstown.binding.rule.random").getString();
        } else {
            action = Component.translatable("gui.bmfstown.binding.rule.set", inlayName(rule.inlay)).getString();
        }
        boolean materialOk = rule.inlay == BookBinding.Inlay.NONE.ordinal() || level == null
                || hasMaterialFor(level, town, rule.inlay);
        Component materialReason = materialOk ? Component.empty() : materialReason(level, town, rule.inlay);
        String status = materialOk ? Component.translatable("gui.bmfstown.binding.status.active").getString() : materialReason.getString();
        if (!materialOk) row.putString("Reason", Component.Serializer.toJson(materialReason, registries));
        String label = Component.translatable("gui.bmfstown.binding.label.rule", theme, action, status)
                .getString();
        row.putString("Key", key);
        row.putString("Label", label);
        row.putBoolean("Cancellable", true);
        row.putBoolean("Cancel", true);
        row.putBoolean("CanCancel", true);
        row.putBoolean("Claimable", false);
        row.putBoolean("CanClaim", false);
        row.putString("Type", "rule");
        row.putInt("Theme", rule.theme);
        row.putInt("Inlay", rule.inlay);
        return row;
    }

    private CompoundTag personalOrderRow(@Nullable ServerLevel level, Town town, Order order,
                                         HolderLookup.Provider registries) {
        CompoundTag row = new CompoundTag();
        String key = order.id.toString();
        boolean claimable = order.completed || !scholarValid(level, town, order.scholar);
        String bookName;
        if (order.completed && !order.result.isEmpty()) {
            bookName = order.result.getHoverName().getString();
        } else if (!order.heldBook.isEmpty()) {
            bookName = order.heldBook.getHoverName().getString();
        } else {
            bookName = themeName(order.theme);
        }
        String statusKey = order.completed
                ? "gui.bmfstown.binding.status.waiting_claim"
                : claimable ? "gui.bmfstown.binding.status.scholar_gone"
                : "gui.bmfstown.binding.status.waiting_scholar";
        String status = Component.translatable(statusKey).getString();
        String label = Component.translatable("gui.bmfstown.binding.label.personal",
                bookName, inlayDesc(order.inlay), status).getString();
        row.putString("Key", key);
        row.putString("Label", label);
        row.putBoolean("Cancellable", true);
        row.putBoolean("Cancel", true);
        row.putBoolean("CanCancel", true);
        row.putBoolean("Claimable", claimable);
        row.putBoolean("CanClaim", claimable);
        row.putBoolean("Completed", order.completed);
        row.putString("Type", "order");
        row.putBoolean("Personal", true);
        row.putInt("Theme", order.theme);
        row.putInt("Inlay", order.inlay);
        return row;
    }

    private CompoundTag townOrderRow(@Nullable ServerLevel level, Town town, Order order,
                                     HolderLookup.Provider registries) {
        CompoundTag row = new CompoundTag();
        String key = order.id.toString();
        boolean matches = true;
        if (level != null) {
            ChiseledBookShelfBlockEntity shelf = shelfAt(level, town, order.shelfPos);
            if (shelf == null || order.shelfSlot < 0 || order.shelfSlot >= shelf.getContainerSize()) {
                matches = false;
            } else {
                ItemStack current = shelf.getItem(order.shelfSlot);
                matches = !current.isEmpty() && ItemStack.matches(current, order.expected);
            }
        }
        String status;
        Component reason = Component.empty();
        if (level == null || (order.shelfPos != null && !level.hasChunkAt(order.shelfPos))) {
            reason = com.bmf.bmfstown.entity.WorkReasons.reason("target_unloaded", net.minecraft.world.level.block.Blocks.CHISELED_BOOKSHELF.getName());
            status = reason.getString();
        } else if (!matches) {
            reason = Component.translatable("gui.bmfstown.binding.status.book_changed");
            status = reason.getString();
        } else if (order.inlay != BookBinding.Inlay.NONE.ordinal() && level != null
                && !hasMaterialFor(level, town, order.inlay)) {
            reason = materialReason(level, town, order.inlay);
            status = reason.getString();
        } else {
            row.putBoolean("NeedsWorker", true);
            status = Component.translatable("gui.bmfstown.binding.status.waiting_town").getString();
        }
        if (!reason.getString().isBlank()) row.putString("Reason", Component.Serializer.toJson(reason, registries));
        String bookName = !order.expected.isEmpty()
                ? order.expected.getHoverName().getString() : themeName(order.theme);
        String label = Component.translatable("gui.bmfstown.binding.label.town",
                themeName(order.theme), bookName, inlayDesc(order.inlay), status).getString();
        row.putString("Key", key);
        row.putString("Label", label);
        row.putBoolean("Cancellable", true);
        row.putBoolean("Cancel", true);
        row.putBoolean("CanCancel", true);
        row.putBoolean("Claimable", false);
        row.putBoolean("CanClaim", false);
        row.putString("Type", "order");
        row.putBoolean("Personal", false);
        row.putInt("Theme", order.theme);
        row.putInt("Inlay", order.inlay);
        return row;
    }

    private static String themeName(int ordinal) {
        BookBinding.Theme[] values = BookBinding.Theme.values();
        String name = ordinal >= 0 && ordinal < values.length
                ? values[ordinal].name().toLowerCase(java.util.Locale.ROOT) : "none";
        return Component.translatable("gui.bmfstown.binding.theme." + name).getString();
    }

    private static String inlayName(int ordinal) {
        BookBinding.Inlay[] values = BookBinding.Inlay.values();
        String name = ordinal >= 0 && ordinal < values.length
                ? values[ordinal].name().toLowerCase(java.util.Locale.ROOT) : "none";
        return Component.translatable("gui.bmfstown.binding.inlay." + name).getString();
    }

    private static String inlayDesc(int ordinal) {
        if (ordinal == -1) {
            return Component.translatable("gui.bmfstown.binding.inlay.random").getString();
        }
        if (ordinal == BookBinding.Inlay.NONE.ordinal()) {
            return Component.translatable("gui.bmfstown.binding.action.remove").getString();
        }
        return inlayName(ordinal);
    }

    // ------------------------------------------------------------------
    // Inventory / container helpers
    // ------------------------------------------------------------------

    private static boolean isBindable(ItemStack stack) {
        return !stack.isEmpty() && stack.getCount() > 0
                && BookBinding.theme(stack) != BookBinding.Theme.NONE;
    }

    private static int activeOrders(TownData data) {
        int count = 0;
        for (Order order : data.orders) {
            if (!order.completed) {
                count++;
            }
        }
        return count;
    }

    @Nullable
    private static Rule findRule(TownData data, int theme) {
        for (Rule rule : data.rules) {
            if (rule.theme == theme) {
                return rule;
            }
        }
        return null;
    }

    @Nullable
    private static Rule findRule(TownData data, String key) {
        for (Rule rule : data.rules) {
            if (rule.id.toString().equals(key)) {
                return rule;
            }
        }
        return null;
    }

    @Nullable
    private static Order findOrder(TownData data, String key) {
        for (Order order : data.orders) {
            if (order.id.toString().equals(key)) {
                return order;
            }
        }
        return null;
    }

    private static boolean hasPendingTownOrder(TownData data, BlockPos pos, int slot) {
        for (Order order : data.orders) {
            if (!order.personal && !order.completed && order.shelfSlot == slot
                    && pos.equals(order.shelfPos)) {
                return true;
            }
        }
        return false;
    }

    private static int findMaterialSlot(Container container, Item item) {
        if (item == null || item == Items.AIR) {
            return -1;
        }
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack stack = container.getItem(i);
            if (!stack.isEmpty() && stack.is(item)) {
                return i;
            }
        }
        return -1;
    }

    private static int chooseMaterialFromInventory(Inventory inv, RandomSource random) {
        List<Integer> available = new ArrayList<>();
        for (int ordinal = 1; ordinal < BookBinding.Inlay.values().length; ordinal++) {
            if (findMaterialSlot(inv, BookBinding.material(BookBinding.Inlay.values()[ordinal])) >= 0) {
                available.add(ordinal);
            }
        }
        if (available.isEmpty()) {
            return -1;
        }
        return available.get(random.nextInt(available.size()));
    }

    private static int chooseMaterialFromTown(ServerLevel level, Town town, RandomSource random) {
        List<Integer> available = new ArrayList<>();
        for (int ordinal = 1; ordinal < BookBinding.Inlay.values().length; ordinal++) {
            if (hasMaterialFor(level, town, ordinal)) {
                available.add(ordinal);
            }
        }
        if (available.isEmpty()) {
            return -1;
        }
        return available.get(random.nextInt(available.size()));
    }

    private static ItemStack takeOne(Inventory inv, int slot) {
        if (slot < 0 || slot >= inv.getContainerSize()) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = inv.getItem(slot);
        if (stack.isEmpty()) {
            return ItemStack.EMPTY;
        }
        ItemStack one = stack.copyWithCount(1);
        stack.shrink(1);
        if (stack.isEmpty()) {
            inv.setItem(slot, ItemStack.EMPTY);
        }
        return one;
    }

    /** Give to ordinary storage first, then drop the exact remainder at the player's feet. */
    private static void giveOrDrop(ServerPlayer player, ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        Inventory inv = player.getInventory();
        for (int i = 0; i < 36 && !stack.isEmpty(); i++) {
            ItemStack have = inv.getItem(i);
            if (!have.isEmpty() && ItemStack.isSameItemSameComponents(have, stack)) {
                int add = Math.min(stack.getCount(), Math.max(0, have.getMaxStackSize() - have.getCount()));
                if (add > 0) {
                    have.grow(add);
                    stack.shrink(add);
                }
            }
        }
        for (int i = 0; i < 36 && !stack.isEmpty(); i++) {
            if (inv.getItem(i).isEmpty()) {
                int add = Math.min(stack.getCount(), stack.getMaxStackSize());
                inv.setItem(i, stack.split(add));
            }
        }
        if (!stack.isEmpty()) {
            dropAt(player, stack);
            stack.setCount(0);
        }
        inv.setChanged();
        if (player.inventoryMenu != null) {
            player.inventoryMenu.broadcastChanges();
        }
    }

    private static void dropAt(ServerPlayer player, ItemStack stack) {
        ItemEntity entity = new ItemEntity(player.serverLevel(), player.getX(), player.getY(), player.getZ(),
                stack.copy());
        entity.setTarget(player.getUUID());
        entity.setDeltaMovement(Vec3.ZERO);
        entity.setDefaultPickUpDelay();
        player.serverLevel().addFreshEntity(entity);
    }

    private static void giveOrderContents(ServerPlayer player, Order order) {
        if (!order.heldBook.isEmpty()) {
            ItemStack stack = order.heldBook;
            order.heldBook = ItemStack.EMPTY;
            giveOrDrop(player, stack);
        }
        if (!order.heldMaterial.isEmpty()) {
            ItemStack stack = order.heldMaterial;
            order.heldMaterial = ItemStack.EMPTY;
            giveOrDrop(player, stack);
        }
        if (!order.result.isEmpty()) {
            ItemStack stack = order.result;
            order.result = ItemStack.EMPTY;
            giveOrDrop(player, stack);
        }
        if (!order.refunds.isEmpty()) {
            List<ItemStack> refunds = new ArrayList<>(order.refunds);
            order.refunds.clear();
            for (ItemStack refund : refunds) {
                giveOrDrop(player, refund);
            }
        }
    }

    private boolean returnOrderContents(ServerPlayer player, Order order) {
        // Check the complete delivery before releasing any escrow, including refunds.
        var space = new net.minecraft.world.SimpleContainer(36);
        for (int i = 0; i < 36; i++) space.setItem(i, player.getInventory().getItem(i).copy());
        List<ItemStack> contents = new ArrayList<>(List.of(order.heldBook, order.heldMaterial, order.result));
        contents.addAll(order.refunds);
        for (ItemStack stack : contents) {
            if (!stack.isEmpty() && !space.addItem(stack.copy()).isEmpty()) return false;
        }
        giveOrderContents(player, order);
        setDirty();
        return true;
    }

    @Nullable
    private static ChiseledBookShelfBlockEntity shelfAt(ServerLevel level, Town town, @Nullable BlockPos pos) {
        if (pos == null || !level.hasChunkAt(pos) || !inWorkZone(town, pos)
                || !level.getBlockState(pos).is(Blocks.CHISELED_BOOKSHELF)) {
            return null;
        }
        BlockEntity be = level.getBlockEntity(pos);
        return be instanceof ChiseledBookShelfBlockEntity shelf ? shelf : null;
    }

    private static boolean inWorkZone(Town town, BlockPos pos) {
        for (TownZone zone : town.zones(TownWandMode.WORK)) {
            if (zone.contains(pos)) {
                return true;
            }
        }
        return false;
    }

    private static List<BlockPos> shelfPositions(ServerLevel level, Town town) {
        List<BlockPos> out = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (TownZone zone : town.zones(TownWandMode.WORK)) {
            for (BlockPos pos : TownZone.iterate(zone)) {
                if (!level.hasChunkAt(pos)) {
                    continue;
                }
                long key = pos.asLong();
                if (!seen.add(key)) {
                    continue;
                }
                if (level.getBlockState(pos).is(Blocks.CHISELED_BOOKSHELF)) {
                    out.add(pos.immutable());
                }
            }
        }
        out.sort(Comparator.comparingLong(BlockPos::asLong));
        return out;
    }

    @Nullable
    private static MaterialRef findMaterialInTown(ServerLevel level, Town town, BookBinding.Inlay inlay) {
        Item item = BookBinding.material(inlay);
        if (item == null || item == Items.AIR) {
            return null;
        }
        for (BlockPos pos : WorkshopInventory.positions(town)) {
            Container container = WorkshopInventory.loadedContainer(level, town, pos);
            if (container == null) {
                continue;
            }
            int slot = findMaterialSlot(container, item);
            if (slot >= 0) {
                return new MaterialRef(container, slot);
            }
        }
        return null;
    }

    private static Component materialReason(ServerLevel level, Town town, int inlay) {
        if (level == null || WorkshopInventory.positions(town).stream().anyMatch(pos -> !level.hasChunkAt(pos)))
            return com.bmf.bmfstown.entity.WorkReasons.reason("stock_unknown");
        if (inlay <= 0 || inlay >= BookBinding.Inlay.values().length)
            return Component.translatable("gui.bmfstown.binding.status.missing_material");
        var item = BookBinding.material(BookBinding.Inlay.values()[inlay]);
        if (item == null) return Component.translatable("gui.bmfstown.binding.status.missing_material");
        var deficit = com.bmf.bmfstown.entity.WorkReasons.reason("missing",
                com.bmf.bmfstown.entity.WorkReasons.reason("count", new ItemStack(item).getHoverName(), 1));
        return town.workshop().containers.isEmpty()
                ? com.bmf.bmfstown.entity.WorkReasons.reason("no_supply_box", deficit) : deficit;
    }

    private static boolean hasMaterialFor(ServerLevel level, Town town, int inlayOrdinal) {
        if (inlayOrdinal == BookBinding.Inlay.NONE.ordinal()) {
            return true;
        }
        if (inlayOrdinal == -1) {
            for (int ordinal = 1; ordinal < BookBinding.Inlay.values().length; ordinal++) {
                if (findMaterialInTown(level, town, BookBinding.Inlay.values()[ordinal]) != null) {
                    return true;
                }
            }
            return false;
        }
        if (inlayOrdinal <= 0 || inlayOrdinal >= BookBinding.Inlay.values().length) {
            return false;
        }
        return findMaterialInTown(level, town, BookBinding.Inlay.values()[inlayOrdinal]) != null;
    }

    private static boolean consumeMaterial(ServerLevel level, Town town, BookBinding.Inlay inlay) {
        MaterialRef ref = findMaterialInTown(level, town, inlay);
        if (ref == null) {
            return false;
        }
        ItemStack stack = ref.container.getItem(ref.slot);
        if (stack.isEmpty()) {
            return false;
        }
        stack.shrink(1);
        if (stack.isEmpty()) {
            ref.container.setItem(ref.slot, ItemStack.EMPTY);
        }
        ref.container.setChanged();
        return true;
    }

    private static void returnMaterialToTown(ServerLevel level, Town town, ItemStack stack, BlockPos origin) {
        if (stack.isEmpty()) {
            return;
        }
        ItemStack remaining = stack.copy();
        for (BlockPos pos : WorkshopInventory.positions(town)) {
            if (remaining.isEmpty()) {
                break;
            }
            Container container = WorkshopInventory.loadedContainer(level, town, pos);
            if (container == null) {
                continue;
            }
            JobKit.storeItem(container, remaining);
        }
        if (!remaining.isEmpty()) {
            ItemEntity entity = new ItemEntity(level, origin.getX() + 0.5D, origin.getY() + 0.75D,
                    origin.getZ() + 0.5D, remaining);
            entity.setDefaultPickUpDelay();
            level.addFreshEntity(entity);
        }
    }

    // ------------------------------------------------------------------
    // Scholar validity
    // ------------------------------------------------------------------

    private static boolean scholarUsable(@Nullable Resident scholar, Town town) {
        return scholar != null && scholar.isAlive() && !scholar.isRemoved()
                && scholar.getProfession() == ProfessionType.SCHOLAR
                && !scholar.getIdentity().isForeignVisitor()
                && town.id().equals(scholar.getIdentity().townId());
    }

    private static boolean scholarValid(@Nullable ServerLevel level, Town town, @Nullable UUID scholarId) {
        if (scholarId == null) {
            return false;
        }
        ServerLevel source = townLevel(level, town);
        if (source == null) {
            source = level;
        }
        if (source == null || source.getServer() == null) {
            return false;
        }
        Entity entity = source.getEntity(scholarId);
        if (entity == null) {
            for (ServerLevel candidate : source.getServer().getAllLevels()) {
                Entity found = candidate.getEntity(scholarId);
                if (found != null) {
                    entity = found;
                    break;
                }
            }
        }
        if (!(entity instanceof Resident resident)) {
            return false;
        }
        return scholarUsable(resident, town);
    }

    // ------------------------------------------------------------------
    // Persistence
    // ------------------------------------------------------------------

    private void addSelection(Selection selection) {
        while (this.selections.size() >= MAX_SELECTIONS) {
            Iterator<String> it = this.selections.keySet().iterator();
            if (!it.hasNext()) {
                break;
            }
            it.next();
            it.remove();
        }
        this.selections.put(selection.key, selection);
    }

    @Override
    public CompoundTag save(CompoundTag root, HolderLookup.Provider registries) {
        ListTag townList = new ListTag();
        for (Map.Entry<UUID, TownData> entry : this.towns.entrySet()) {
            TownData data = entry.getValue();
            CompoundTag townTag = new CompoundTag();
            townTag.putUUID("Town", entry.getKey());
            ListTag rules = new ListTag();
            for (Rule rule : data.rules) {
                CompoundTag ruleTag = new CompoundTag();
                ruleTag.putUUID("Key", rule.id);
                ruleTag.putInt("Theme", rule.theme);
                ruleTag.putInt("Inlay", rule.inlay);
                ruleTag.putLong("Created", rule.created);
                rules.add(ruleTag);
            }
            ListTag orders = new ListTag();
            for (Order order : data.orders) {
                CompoundTag orderTag = new CompoundTag();
                orderTag.putUUID("Key", order.id);
                orderTag.putBoolean("Personal", order.personal);
                if (order.owner != null) {
                    orderTag.putUUID("Owner", order.owner);
                }
                if (order.scholar != null) {
                    orderTag.putUUID("Scholar", order.scholar);
                }
                orderTag.putString("Dimension", order.dimension);
                orderTag.putInt("Theme", order.theme);
                orderTag.putInt("Inlay", order.inlay);
                orderTag.putBoolean("Completed", order.completed);
                orderTag.putLong("Created", order.created);
                if (!order.heldBook.isEmpty()) {
                    orderTag.put("HeldBook", order.heldBook.save(registries));
                }
                if (!order.heldMaterial.isEmpty()) {
                    orderTag.put("HeldMaterial", order.heldMaterial.save(registries));
                }
                if (!order.result.isEmpty()) {
                    orderTag.put("Result", order.result.save(registries));
                }
                if (!order.refunds.isEmpty()) {
                    ListTag refunds = new ListTag();
                    for (ItemStack refund : order.refunds) {
                        if (!refund.isEmpty()) {
                            refunds.add(refund.save(registries));
                        }
                    }
                    orderTag.put("Refunds", refunds);
                }
                if (!order.expected.isEmpty()) {
                    orderTag.put("Expected", order.expected.save(registries));
                }
                if (order.shelfPos != null) {
                    orderTag.putLong("ShelfPos", order.shelfPos.asLong());
                    orderTag.putInt("ShelfSlot", order.shelfSlot);
                }
                orders.add(orderTag);
            }
            townTag.put("Rules", rules);
            townTag.put("Orders", orders);
            townList.add(townTag);
        }
        root.put("Towns", townList);

        // Selection tokens are UI state. Never persist copies of library contents.
        root.put("ScholarPlans", scholarPlans.copy());
        return root;
    }

    static BindingOrders load(CompoundTag root, HolderLookup.Provider registries) {
        BindingOrders out = new BindingOrders();
        out.scholarPlans.addAll(root.getList("ScholarPlans", Tag.TAG_COMPOUND).copy());
        for (Tag townElement : root.getList("Towns", Tag.TAG_COMPOUND)) {
            CompoundTag townTag = (CompoundTag) townElement;
            if (!townTag.hasUUID("Town")) {
                continue;
            }
            TownData data = out.data(townTag.getUUID("Town"));
            for (Tag ruleElement : townTag.getList("Rules", Tag.TAG_COMPOUND)) {
                CompoundTag ruleTag = (CompoundTag) ruleElement;
                int theme = ruleTag.getInt("Theme");
                int inlay = ruleTag.getInt("Inlay");
                if (!ruleTag.hasUUID("Key") || theme <= 0 || theme >= BookBinding.Theme.values().length
                        || inlay < -1 || inlay >= BookBinding.Inlay.values().length) {
                    continue;
                }
                Rule rule = new Rule();
                rule.id = ruleTag.getUUID("Key");
                rule.theme = theme;
                rule.inlay = inlay;
                rule.created = ruleTag.getLong("Created");
                // Enforce one rule per theme even if an old tag had duplicates.
                Rule existing = findRule(data, theme);
                if (existing != null && !existing.id.equals(rule.id)) {
                    data.rules.remove(existing);
                }
                if (findRule(data, rule.id.toString()) == null) {
                    data.rules.add(rule);
                }
            }
            for (Tag orderElement : townTag.getList("Orders", Tag.TAG_COMPOUND)) {
                CompoundTag orderTag = (CompoundTag) orderElement;
                if (!orderTag.hasUUID("Key")) {
                    continue;
                }
                int theme = orderTag.getInt("Theme");
                int inlay = orderTag.getInt("Inlay");
                if (theme <= 0 || theme >= BookBinding.Theme.values().length
                        || inlay < -1 || inlay >= BookBinding.Inlay.values().length) {
                    continue;
                }
                Order order = new Order();
                order.id = orderTag.getUUID("Key");
                order.personal = orderTag.getBoolean("Personal");
                order.owner = orderTag.hasUUID("Owner") ? orderTag.getUUID("Owner") : null;
                order.scholar = orderTag.hasUUID("Scholar") ? orderTag.getUUID("Scholar") : null;
                order.dimension = orderTag.getString("Dimension");
                order.theme = theme;
                order.inlay = inlay;
                order.completed = orderTag.getBoolean("Completed");
                order.created = orderTag.getLong("Created");
                if (orderTag.contains("HeldBook", Tag.TAG_COMPOUND)) {
                    order.heldBook = ItemStack.parseOptional(registries, orderTag.getCompound("HeldBook"));
                }
                if (orderTag.contains("HeldMaterial", Tag.TAG_COMPOUND)) {
                    order.heldMaterial = ItemStack.parseOptional(registries, orderTag.getCompound("HeldMaterial"));
                }
                if (orderTag.contains("Result", Tag.TAG_COMPOUND)) {
                    order.result = ItemStack.parseOptional(registries, orderTag.getCompound("Result"));
                }
                if (orderTag.contains("Expected", Tag.TAG_COMPOUND)) {
                    order.expected = ItemStack.parseOptional(registries, orderTag.getCompound("Expected"));
                }
                if (orderTag.contains("ShelfPos")) {
                    order.shelfPos = BlockPos.of(orderTag.getLong("ShelfPos"));
                    order.shelfSlot = orderTag.getInt("ShelfSlot");
                }
                for (Tag refundElement : orderTag.getList("Refunds", Tag.TAG_COMPOUND)) {
                    ItemStack refund = ItemStack.parseOptional(registries, (CompoundTag) refundElement);
                    if (!refund.isEmpty()) {
                        order.refunds.add(refund);
                    }
                }
                if (order.personal) {
                    if (order.owner == null || order.scholar == null || order.inlay < 0) {
                        continue;
                    }
                    if (!order.completed && (order.heldBook.isEmpty() || order.heldBook.getCount() != 1)) {
                        continue;
                    }
                } else if (order.shelfPos == null || order.expected.isEmpty()) {
                    continue;
                }
                data.orders.add(order);
            }
        }
        return out;
    }

    // Package-private inspection helpers for focused GameTests.
    int debugRuleCount(UUID townId) {
        TownData data = this.towns.get(townId);
        return data == null ? 0 : data.rules.size();
    }

    int debugOrderCount(UUID townId) {
        TownData data = this.towns.get(townId);
        return data == null ? 0 : data.orders.size();
    }

    int debugSelectionCount() {
        return this.selections.size();
    }
}
