package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.ToIntFunction;

/** Persistent workshop orders and stock rules shared by a town's bookkeepers. */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class TownProduction extends SavedData {
    public static final int MAX_COUNT = 999;
    private static final int MAX_ACTIVE = 24;
    private static final int MAX_HISTORY = 12;
    private final Map<UUID, Queue> towns = new LinkedHashMap<>();
    private final Map<UUID, Long> bookkeepers = new LinkedHashMap<>();
    private final Map<UUID, StockPass> stockPasses = new LinkedHashMap<>();
    private final Map<UUID, Map<String, Integer>> lastStock = new LinkedHashMap<>();
    private int nextTown;
    private transient java.lang.ref.WeakReference<ServerLevel> noticeLevel;

    @Nullable
    private ServerLevel noticeLevel() {
        return noticeLevel == null ? null : noticeLevel.get();
    }

    @Nullable
    private UUID townOf(Order order) {
        for (Map.Entry<UUID, Queue> e : towns.entrySet()) {
            if (e.getValue().orders.contains(order)) return e.getKey();
        }
        return null;
    }

    private void afterDeliver(Order order, int beforeRemaining) {
        ServerLevel level = noticeLevel();
        UUID town = townOf(order);
        if (level == null || town == null) return;
        com.bmf.bmfstown.notice.NoticeSources.orderCleared(order);
        if (beforeRemaining > 0 && order.remaining() == 0 && !order.cancelled && !order.stockCovered) {
            com.bmf.bmfstown.notice.NoticeSources.orderCompleted(level, town, order);
        }
    }

    private static final class Queue {
        final List<Order> orders = new ArrayList<>();
        final Map<String, Rule> rules = new LinkedHashMap<>();
    }

    private static final class StockPass {
        final List<BlockPos> boxes;
        final StockRecipes recipes;
        int next;
        boolean hasContainer;

        StockPass(ServerLevel level, List<BlockPos> boxes, Iterable<Rule> rules) {
            this.boxes = boxes;
            this.recipes = new StockRecipes(level, rules);
        }
    }

    public record Rule(String product, int minimum, int target) {}
    public record Entry(UUID id, String product, int target, int delivered, int inFlight, boolean automatic, String status, String worker) {}

    private record Claim(String name, int amount, int staged) {}

    public static final class Order {
        private final UUID id;
        private final String product;
        private int target;
        private final boolean automatic;
        private int delivered;
        @Nullable private UUID assignee;
        @Nullable public UUID assignee() { return assignee; }
        private final Map<UUID, Claim> claims = new LinkedHashMap<>();
        private boolean cancelled;
        private boolean stockCovered;
        private String blocked = "";
        @Nullable
        private Component blockedReason;

        private Order(UUID id, String product, int target, boolean automatic) {
            this.id = id;
            this.product = product;
            this.target = target;
            this.automatic = automatic;
        }

        public UUID id() { return id; }
        public String product() { return product; }
        public int remaining() { return Math.max(0, target - delivered); }
        public boolean open() { return !cancelled && !stockCovered && remaining() > 0; }
        public boolean automatic() { return automatic; }
        public int inFlight() { return claims.values().stream().mapToInt(Claim::amount).sum(); }
        public int reserved(UUID worker) {
            Claim claim = claims.get(worker);
            return claim == null ? 0 : claim.amount();
        }
        public Component blockedReason() {
            return blockedReason == null ? Component.empty() : blockedReason;
        }
    }

    public static TownProduction get(ServerLevel level) {
        TownProduction data = level.getServer().overworld().getDataStorage().computeIfAbsent(
                new Factory<>(TownProduction::new, TownProduction::load), "bmfstown_production");
        data.noticeLevel = new java.lang.ref.WeakReference<>(level);
        return data;
    }

    public static ProfessionType professionFor(String product) {
        if (product.startsWith("farm|")) return ProfessionType.FARMER;
        if (product.startsWith("cook|")) return ProfessionType.CHEF;
        if (product.startsWith("alch|")) {
            return ProfessionType.ALCHEMIST;
        }
        return product.startsWith("fw|") ? ProfessionType.FIREWORKSMAN : ProfessionType.WORKER;
    }

    public static boolean livelihood(ProfessionType role) { return role == ProfessionType.FARMER || role == ProfessionType.CHEF; }

    public static boolean isProducer(ProfessionType profession) {
        return profession == ProfessionType.WORKER || profession == ProfessionType.ALCHEMIST
                || profession == ProfessionType.FIREWORKSMAN;
    }

    public void reportBookkeeper(UUID townId, long now) {
        bookkeepers.put(townId, now);
    }

    public boolean hasBookkeeper(UUID townId, long now) {
        return now - bookkeepers.getOrDefault(townId, -1000L) <= 100;
    }

    private Queue queue(UUID town) {
        return towns.computeIfAbsent(town, ignored -> new Queue());
    }

    private static void trim(Queue queue) {
        long history = queue.orders.stream().filter(o -> !o.open() && o.claims.isEmpty()).count();
        if (history > MAX_HISTORY) {
            var it = queue.orders.iterator();
            while (history > MAX_HISTORY && it.hasNext()) {
                Order order = it.next();
                if (!order.open() && order.claims.isEmpty()) {
                    it.remove();
                    history--;
                }
            }
        }
    }

    /** Count undelivered units once, including reserved and staged cargo. */
    public void subtractOpenOrders(UUID town, Map<String,Integer> demand) {
        var q=towns.get(town);
        if(q!=null) for(Order order:q.orders) if(order.open())
            demand.computeIfPresent(order.product,(k,n)->Math.max(0,n-order.remaining()));
    }

    public int freeOrderSlots(UUID town) {
        var q=towns.get(town);
        return q==null ? MAX_ACTIVE : MAX_ACTIVE-(int)q.orders.stream().filter(Order::open).count();
    }

    public Order add(UUID town, String product, int count, boolean automatic) {
        if (count < 1 || count > MAX_COUNT || product.isBlank()) {
            return null;
        }
        Queue queue = queue(town);
        if (queue.orders.stream().filter(Order::open).count() >= MAX_ACTIVE) {
            return null;
        }
        Order order = new Order(UUID.randomUUID(), product, count, automatic);
        queue.orders.add(order);
        trim(queue);
        setDirty();
        return order;
    }

    public Order addAssigned(UUID town,String product,int count,UUID worker) {
        if (worker == null || !livelihood(professionFor(product))) return null;
        Order order = add(town,product,count,false);
        if (order != null) order.assignee = worker;
        return order;
    }

    /** Manual commissions may be edited without changing the identity of work already completed. */
    public boolean revise(UUID town,UUID id,int expected,int quantity) {
        Order order=find(town,id);
        if(order==null || !order.open() || order.automatic || !livelihood(professionFor(order.product))
                || order.target!=expected || quantity<1 || quantity>MAX_COUNT || quantity<order.delivered+order.inFlight())return false;
        order.target=quantity;setDirty();return true;
    }

    public boolean reassign(UUID town,UUID id,@Nullable UUID worker) {
        Order order=find(town,id);
        if (order==null || !order.open() || !livelihood(professionFor(order.product)) || !order.claims.isEmpty()) return false;
        order.assignee=worker;setDirty();return true;
    }

    public boolean setRule(UUID town, String product, int minimum, int target) {
        if (minimum < 1 || target < minimum || target > MAX_COUNT || product.isBlank()) {
            return false;
        }
        Queue queue = queue(town);
        if (!queue.rules.containsKey(product) && queue.rules.size() >= MAX_ACTIVE) {
            return false;
        }
        queue.rules.put(product, new Rule(product, minimum, target));
        stockPasses.remove(town);
        lastStock.remove(town);
        setDirty();
        return true;
    }

    public void removeRule(UUID town, String product) {
        Queue queue = towns.get(town);
        if (queue != null && queue.rules.remove(product) != null) {
            stockPasses.remove(town);
            lastStock.remove(town);
            setDirty();
        }
    }

    @Nullable
    public Order find(UUID town, UUID id) {
        Queue queue = towns.get(town);
        return queue == null ? null : queue.orders.stream().filter(order -> order.id.equals(id)).findFirst().orElse(null);
    }

    @Nullable
    public Order assigned(UUID town, UUID worker) {
        Queue queue = towns.get(town);
        return queue == null ? null : queue.orders.stream().filter(order -> order.claims.containsKey(worker)).findFirst().orElse(null);
    }

    @Nullable
    public Order claim(UUID town, UUID worker, String workerName, ToIntFunction<Order> capacity) {
        Order current = assigned(town, worker);
        if (current != null) {
            return current;
        }
        Queue queue = towns.get(town);
        if (queue == null) {
            return null;
        }
        for(int pass=0;pass<2;pass++) for (Order order : queue.orders) {
            if ((order.assignee==null)!=(pass==1))continue;
            if (order.assignee != null && !worker.equals(order.assignee)) continue;
            int unassigned = order.remaining() - order.inFlight();
            if (!order.open() || unassigned <= 0) {
                continue;
            }
            int amount = Math.min(unassigned, capacity.applyAsInt(order));
            if (amount > 0) {
                order.claims.put(worker, new Claim(workerName, amount, 0));
                order.blocked = "";
                order.blockedReason = null;
                setDirty();
                // 只认领名额不算阻塞解除：通知状态由实际开工/交付/清障清除，
                // 否则“认领后立刻失败并释放”会让同一条受阻通知每轮重发。
                return order;
            }
        }
        return null;
    }

    public void report(Order order, String state) {
        report(order, state, null);
    }

    public void report(Order order, String state, @Nullable Component reason) {
        order.blocked = state == null ? "" : state;
        order.blockedReason = reason;
        ServerLevel level = noticeLevel();
        UUID town = townOf(order);
        if (level != null && town != null) {
            com.bmf.bmfstown.notice.NoticeSources.orderReported(level, town, order, state, reason);
        }
    }

    public void clearReport(Order order) {
        order.blocked = "";
        order.blockedReason = null;
        ServerLevel level = noticeLevel();
        UUID town = townOf(order);
        if (level != null && town != null) {
            com.bmf.bmfstown.notice.NoticeSources.orderCleared(order);
        }
    }

    /** A real departure or role change releases only the reservation, never items in the world or backpack. */
    public void releaseLivelihoodClaim(@Nullable UUID town, UUID resident){
        if(town==null)return;
        Order order=assigned(town,resident);
        if(order!=null && livelihood(professionFor(order.product)))release(town,order,resident);
    }

    public void release(UUID town, Order order, UUID worker) {
        if (order.claims.remove(worker) != null) {
            trim(queue(town));
            setDirty();
        }
    }

    public void deliver(Order order, UUID worker, int count) {
        int beforeRemaining = order.remaining();
        Claim claim = order.claims.get(worker);
        if (count > 0 && claim != null) {
            if(livelihood(professionFor(order.product))){
                int credit=Math.min(count,Math.min(order.remaining(),claim.amount()));
                if(credit<=0)return;
                order.delivered+=credit;
                int outstanding=claim.amount()-credit;
                if(outstanding==0)order.claims.remove(worker);
                else order.claims.put(worker,new Claim(claim.name(),outstanding,Math.max(0,claim.staged()-credit)));
                order.blocked="";order.blockedReason=null;setDirty();
                afterDeliver(order, beforeRemaining);
                return;
            }
            order.delivered += count;
            order.claims.put(worker, new Claim(claim.name(), Math.max(0, claim.amount() - count),
                    Math.max(0, claim.staged() - count)));
            order.blocked = "";
            order.blockedReason = null;
            setDirty();
            afterDeliver(order, beforeRemaining);
        }
    }

    public void stage(Order order, UUID worker, int cargoCount) {
        Claim claim = order.claims.get(worker);
        if (order.automatic && claim != null && claim.staged() != cargoCount) {
            order.claims.put(worker, new Claim(claim.name(), Math.max(claim.amount(), cargoCount), cargoCount));
            setDirty();
        }
    }

    public boolean cancel(UUID town, UUID id) {
        Order order = find(town, id);
        if (order == null || !order.open()) {
            return false;
        }
        order.cancelled = true;
        order.blocked = "";
        order.blockedReason = null;
        trim(queue(town));
        setDirty();
        if (noticeLevel() != null) {
            com.bmf.bmfstown.notice.NoticeSources.orderCleared(order);
        }
        return true;
    }

    public List<Entry> entries(UUID town) {
        Queue queue = towns.get(town);
        if (queue == null) {
            return List.of();
        }
        return queue.orders.stream().map(order -> {
            String state = order.cancelled ? "cancelled" : order.stockCovered ? "stock_covered" : order.remaining() == 0 ? "done"
                    : !order.blocked.isEmpty() ? order.blocked : !order.claims.isEmpty() ? "working" : "waiting";
            String workers = String.join(", ", order.claims.values().stream().map(Claim::name).toList());
            return new Entry(order.id, order.product, order.target, order.delivered, order.inFlight(), order.automatic, state, workers);
        }).toList();
    }

    public List<Rule> rules(UUID town) {
        Queue queue = towns.get(town);
        return queue == null ? List.of() : List.copyOf(queue.rules.values());
    }

    /** -1 until all registered containers can be checked in one pass. */
    public int lastStock(UUID town, String product) {
        var counts = lastStock.get(town);
        return counts == null ? -1 : counts.getOrDefault(product, -1);
    }

    void replenish(ServerLevel level, Town town) {
        Queue queue = towns.get(town.id());
        if (queue == null || queue.rules.isEmpty()) {
            return;
        }
        List<BlockPos> boxes = WorkshopInventory.positions(town);
        StockPass pass = stockPasses.computeIfAbsent(town.id(), ignored -> new StockPass(level, boxes, queue.rules.values()));
        if (!pass.boxes.equals(boxes)) {
            stockPasses.remove(town.id());
            lastStock.remove(town.id());
            return;
        }
        int end = Math.min(pass.boxes.size(), pass.next + 16);
        while (pass.next < end) {
            BlockPos pos = pass.boxes.get(pass.next++);
            if (!level.hasChunkAt(pos)) {
                stockPasses.remove(town.id());
                lastStock.remove(town.id());
                return;
            }
            var container = WorkshopInventory.loadedContainer(level, town, pos);
            if (container == null) {
                continue;
            }
            pass.hasContainer = true;
            for (int slot = 0; slot < container.getContainerSize(); slot++) {
                pass.recipes.count(container.getItem(slot));
            }
        }
        if (pass.next < pass.boxes.size()) {
            return;
        }
        stockPasses.remove(town.id());
        if (!pass.hasContainer || boxes.stream().anyMatch(pos -> !level.hasChunkAt(pos))) {
            lastStock.remove(town.id());
            return;
        }
        lastStock.put(town.id(), Map.copyOf(pass.recipes.totals));
        for (Rule rule : queue.rules.values()) {
            Integer count = pass.recipes.totals.get(rule.product());
            if (count != null && (professionFor(rule.product()) != ProfessionType.ALCHEMIST
                    || com.bmf.bmfstown.alchemy.AlchemyCatalog.canOrder(level, town.id(), rule.product()))) {
                reconcileStockOrder(town.id(), queue, rule, count);
            }
        }
    }

    private void reconcileStockOrder(UUID town, Queue queue, Rule rule, int stock) {
        List<Order> matching = queue.orders.stream().filter(order -> order.product.equals(rule.product())).toList();
        int manualOutstanding = matching.stream().filter(order -> !order.automatic && order.open())
                .mapToInt(Order::remaining).sum();
        int needed = Math.max(0, rule.target() - stock - manualOutstanding);
        Order active = matching.stream().filter(order -> order.automatic && order.open()).findFirst().orElse(null);
        if (active == null) {
            if (stock < rule.minimum() && needed > 0
                    && matching.stream().noneMatch(order -> order.automatic && !order.claims.isEmpty())) {
                add(town, rule.product(), needed, true);
            }
            return;
        }
        int revisedTarget = active.delivered + needed;
        if (active.target == revisedTarget) {
            return;
        }
        active.target = revisedTarget;
        active.stockCovered = needed == 0;
        if (active.stockCovered) {
            active.blocked = "";
            active.blockedReason = null;
            if (noticeLevel() != null) {
                com.bmf.bmfstown.notice.NoticeSources.orderCleared(active);
            }
        }
        int allowance = Math.max(0, needed - active.claims.values().stream().mapToInt(Claim::staged).sum());
        for (var entry : active.claims.entrySet()) {
            Claim claim = entry.getValue();
            int toMake = Math.min(allowance, claim.amount() - claim.staged());
            entry.setValue(new Claim(claim.name(), claim.staged() + toMake, claim.staged()));
            allowance -= toMake;
        }
        trim(queue);
        setDirty();
    }

    @SubscribeEvent
    public static void onLevelTick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.getGameTime() % 40 != 0) {
            return;
        }
        TownProduction data = get(level);
        var towns = TownSaveData.get(level).allTowns().stream()
                .filter(town -> town.dimension().equals(level.dimension().location().toString())
                        && data.hasBookkeeper(town.id(), level.getGameTime()) && !data.rules(town.id()).isEmpty())
                .toList();
        if (!towns.isEmpty()) {
            data.replenish(level, towns.get(Math.floorMod(data.nextTown++, towns.size())));
        }
    }

    @Override
    public CompoundTag save(CompoundTag root, HolderLookup.Provider registries) {
        ListTag saved = new ListTag();
        towns.forEach((id, queue) -> {
            CompoundTag town = new CompoundTag();
            town.putUUID("Town", id);
            ListTag orders = new ListTag();
            for (Order order : queue.orders) {
                CompoundTag tag = new CompoundTag();
                tag.putUUID("Id", order.id);
                tag.putString("Product", order.product);
                tag.putInt("Target", order.target);
                tag.putInt("Delivered", order.delivered);
                if (order.assignee != null) tag.putUUID("Assignee",order.assignee);
                tag.putBoolean("Automatic", order.automatic);
                tag.putBoolean("Cancelled", order.cancelled);
                tag.putBoolean("StockCovered", order.stockCovered);
                ListTag claims = new ListTag();
                order.claims.forEach((worker, claim) -> {
                    CompoundTag savedClaim = new CompoundTag();
                    savedClaim.putUUID("Worker", worker);
                    savedClaim.putString("Name", claim.name());
                    savedClaim.putInt("Amount", claim.amount());
                    savedClaim.putInt("Staged", claim.staged());
                    claims.add(savedClaim);
                });
                tag.put("Claims", claims);
                orders.add(tag);
            }
            ListTag rules = new ListTag();
            for (Rule rule : queue.rules.values()) {
                CompoundTag tag = new CompoundTag();
                tag.putString("Product", rule.product());
                tag.putInt("Minimum", rule.minimum());
                tag.putInt("Target", rule.target());
                rules.add(tag);
            }
            town.put("Orders", orders);
            town.put("Rules", rules);
            saved.add(town);
        });
        root.put("Towns", saved);
        return root;
    }

    static TownProduction load(CompoundTag root, HolderLookup.Provider registries) {
        TownProduction result = new TownProduction();
        for (Tag element : root.getList("Towns", Tag.TAG_COMPOUND)) {
            CompoundTag town = (CompoundTag) element;
            if (!town.hasUUID("Town")) {
                continue;
            }
            Queue queue = result.queue(town.getUUID("Town"));
            for (Tag item : town.getList("Orders", Tag.TAG_COMPOUND)) {
                CompoundTag tag = (CompoundTag) item;
                boolean covered = tag.getBoolean("Automatic") && tag.getBoolean("StockCovered");
                if (!tag.hasUUID("Id") || tag.getInt("Target") < (covered ? 0 : 1) || tag.getString("Product").isEmpty()) {
                    continue;
                }
                Order order = new Order(tag.getUUID("Id"), tag.getString("Product"), tag.getInt("Target"), tag.getBoolean("Automatic"));
                order.delivered = Math.max(0, tag.getInt("Delivered"));
                order.cancelled = tag.getBoolean("Cancelled");
                if(tag.hasUUID("Assignee")) order.assignee=tag.getUUID("Assignee");
                order.stockCovered = covered;
                if (tag.hasUUID("Worker")) {
                    order.claims.put(tag.getUUID("Worker"), new Claim(tag.getString("WorkerName"), order.remaining(), 0));
                }
                for (Tag entry : tag.getList("Claims", Tag.TAG_COMPOUND)) {
                    CompoundTag claim = (CompoundTag) entry;
                    if (claim.hasUUID("Worker")) {
                        int staged = Math.max(0, claim.getInt("Staged"));
                        order.claims.put(claim.getUUID("Worker"), new Claim(claim.getString("Name"),
                                Math.max(staged, claim.getInt("Amount")), staged));
                    }
                }
                queue.orders.add(order);
            }
            for (Tag item : town.getList("Rules", Tag.TAG_COMPOUND)) {
                CompoundTag tag = (CompoundTag) item;
                String product = tag.getString("Product");
                int minimum = tag.getInt("Minimum");
                int target = tag.getInt("Target");
                if (!product.isEmpty() && minimum > 0 && target >= minimum && target <= MAX_COUNT) {
                    queue.rules.put(product, new Rule(product, minimum, target));
                }
            }
        }
        return result;
    }
}
