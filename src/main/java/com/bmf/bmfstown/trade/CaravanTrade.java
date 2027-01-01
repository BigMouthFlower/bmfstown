package com.bmf.bmfstown.trade;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.chronicle.CaravanReceipt;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.network.CaravanPackets;
import com.bmf.bmfstown.network.CaravanPackets.Action;
import com.bmf.bmfstown.network.CaravanPackets.Page;
import com.bmf.bmfstown.network.CaravanPackets.Robbery;
import com.bmf.bmfstown.pet.Companions;
import com.bmf.bmfstown.town.ForeignCommerce;
import com.bmf.bmfstown.town.ForeignVisits;
import com.bmf.bmfstown.town.ForeignVisitsData;
import com.bmf.bmfstown.town.ForeignWorld;
import com.bmf.bmfstown.town.Town;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

import static com.bmf.bmfstown.trade.CaravanCargo.*;

/** 一张服务端票只对应一个访客、一个收养人和一份报价。任何请求（包括翻页）均换票。 */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class CaravanTrade {
    private CaravanTrade() {}
    private static final List<Item> LOGS = List.of(Items.OAK_LOG, Items.SPRUCE_LOG, Items.BIRCH_LOG,
            Items.JUNGLE_LOG, Items.ACACIA_LOG, Items.DARK_OAK_LOG, Items.CHERRY_LOG, Items.MANGROVE_LOG);
    public static final int SWAP = EXCHANGE, REQUEST = HELP, GIFT = PRESENT, PET = ANIMAL;
    private static final Map<ServerPlayer, Session> OPEN = new WeakHashMap<>();
    private record Draft(int offer, Map<Item, Integer> selected, boolean confirming) {
        static Draft fresh(int offer) { return new Draft(offer, Map.of(), false); }
        Draft armed(boolean flag) { return new Draft(offer, selected, flag); }
    }

    private record Session(UUID ticket, UUID guest, UUID visit, UUID target, boolean free, long expires,
                           Draft draft, List<ItemStack> inventory, int remaining) {}
    record Quote(Animal animal, Resident recipient, boolean free, boolean likes, String denied) {}

    static String key(String id) { return "caravan.bmfstown." + id; }
    static boolean validLog(Item item) { return LOGS.contains(item); }

    @Occurrence(value = "visit.cargo", topic = "visit", resumes = "visit.arrival")
    public static void arrive(ServerLevel level, Town host, Resident merchant, UUID faction) {
        UUID visit = merchant.getIdentity().foreignVisitId();
        if (visit == null || !ForeignVisits.current(level, visit, merchant.getUUID())
                || !host.id().equals(merchant.getIdentity().foreignHostTownId())) return;
        var data = CaravanCargo.get(level);
        if (data.lots.containsKey(visit)) return;
        var foreign = ForeignVisitsData.get(level);
        var products = ForeignWorld.tradeProducts(foreign, faction);
        var random = RandomSource.create(visit.getMostSignificantBits() ^ visit.getLeastSignificantBits());
        var commerce = ForeignCommerce.of(foreign);
        long season = commerce.latestSeason(foreign, faction);
        boolean market = commerce.hasMarket(foreign, faction, season);
        var goods = market
                ? BarterBalance.generate(products, ForeignWorld.tradeRegions(foreign, faction),
                        ForeignWorld.tradePopulation(foreign, faction), random,
                        commerce.availableSupply(foreign, faction, season),
                        commerce.availableNeed(foreign, faction, season))
                : BarterBalance.generate(products, ForeignWorld.tradeRegions(foreign, faction),
                        ForeignWorld.tradePopulation(foreign, faction), random);
        var lot = new Lot(visit, merchant.getUUID(), host.id(), goods, merchant.blockPosition());
        if (market) {
            lot.faction = faction;
            lot.quotaSeason = season;
            if (!goods.isEmpty()) {
                Map<com.bmf.bmfstown.town.ForeignEconomy.Good, Integer> wanted = new java.util.EnumMap<>(
                        com.bmf.bmfstown.town.ForeignEconomy.Good.class);
                for (var offer : goods) {
                    var good = ForeignCommerce.goodForItem(offer.item);
                    if (good != null) wanted.merge(good, offer.amount * offer.remaining, Integer::sum);
                }
                commerce.reserve(foreign, visit, faction, season, wanted);
            }
        }
        data.lots.put(visit, lot);
        TradeAnimals.stage(level, host, lot, products);
        data.setDirty();
    }

    @SubscribeEvent
    public static void open(PlayerInteractEvent.EntityInteract event) {
        if (!(event.getTarget() instanceof Resident guest) || !guest.getIdentity().isForeignVisitor()
                || !(event.getEntity() instanceof ServerPlayer player) || player.isShiftKeyDown()
                || event.getHand() != InteractionHand.MAIN_HAND
                || !NetworkRegistry.hasChannel(player.connection, Page.TYPE.id())) return;
        event.setCancellationResult(InteractionResult.CONSUME);
        event.setCanceled(true);
        Town host = ForeignVisits.host(guest);
        String reason = refusal(player, guest, host);
        if (reason.isEmpty()) player.connection.send(page(player, guest, host, null, null, ""));
        else player.displayClientMessage(Component.translatable(key(reason)), true);
    }

    static boolean eligible(ServerPlayer player, Resident guest, Town host) {
        return refusal(player, guest, host).isEmpty();
    }

    /** Same interaction gate for both opening and settlement; keep the visitor distinct from the animal. */
    private static String refusal(ServerPlayer player, Resident guest, Town host) {
        if (host == null || !guest.isAlive() || !player.isAlive() || player.isSpectator()
                || player.hasDisconnected() || player.isRemoved() || player.level() != guest.level()
                || player.containerMenu != player.inventoryMenu) return "closed";
        if (player.distanceToSqr(guest) > 64) return "visitor_far";
        return player.hasLineOfSight(guest) ? "" : "visitor_sight";
    }

    public static boolean ownsCargo(ServerLevel level, Resident guest, Town host) {
        return host != null && lot(level, guest, host) != null;
    }

    private static Lot lot(ServerLevel level, Resident guest, Town host) {
        var lot = CaravanCargo.get(level).lots.get(guest.getIdentity().foreignVisitId());
        return lot != null && lot.merchant.equals(guest.getUUID()) && lot.host.equals(host.id()) ? lot : null;
    }

    private static boolean local(Resident guest, Town host, Resident resident) {
        return resident.isAlive() && !resident.getIdentity().isForeignVisitor()
                && host.id().equals(resident.getIdentity().townId())
                && guest.distanceToSqr(resident) <= 64 * 64;
    }

    private static UUID rotate(ServerLevel level, Resident guest, Town host, UUID target, int step) {
        var locals = level.getEntitiesOfClass(Resident.class, guest.getBoundingBox().inflate(64),
                r -> local(guest, host, r)).stream().map(Resident::getUUID).sorted(Comparator.naturalOrder()).toList();
        int i = target == null ? 0 : locals.indexOf(target) + 1;
        int next = Math.floorMod(i + step, locals.size() + 1);
        return next == 0 ? null : locals.get(next - 1);
    }

    private static Quote quote(ServerPlayer player, Resident guest, Town host, Lot lot, UUID target) {
        ServerLevel level = player.serverLevel();
        Animal animal = lot != null && lot.animal != null && level.getEntity(lot.animal) instanceof Animal a ? a : null;
        Resident resident = target != null && level.getEntity(target) instanceof Resident r && local(guest, host, r)
                ? r : null;
        String denied = TradeAnimals.check(animal, lot, target == null ? player : null);
        if (target == null) return new Quote(animal, null, false, false, denied);
        if (denied.isEmpty() && (!lot.plaza.closerToCenterThan(animal.position(), 12)
                || !host.containsEntity(animal.blockPosition()))) denied = key("away");
        if (!host.canManage(player)) return new Quote(animal, null, false, false, "member.bmfstown.denied");
        if (resident == null) return new Quote(animal, null, false, false, key("left"));
        if (!denied.isEmpty()) return new Quote(animal, resident, false, false, denied);
        if (!Companions.supported(animal)) return new Quote(animal, resident, false, false, key("player_only"));
        var review = Companions.review(resident, animal);
        return new Quote(animal, resident, ForeignVisits.friends(guest, resident), review.liked(),
                review.allowed() ? "" : review.reason());
    }

    static Page page(ServerPlayer player, Resident guest, Town host, UUID target, UUID previous, String message) {
        return page(player, guest, host, target, previous, message, null);
    }

    private static List<ItemStack> snapshot(ServerPlayer player) {
        return player.getInventory().items.stream().map(ItemStack::copy).toList();
    }

    private static boolean sameInventory(List<ItemStack> shown, ServerPlayer player) {
        var actual = player.getInventory().items;
        if (shown.size() != actual.size()) return false;
        for (int i = 0; i < shown.size(); i++) if (!ItemStack.matches(shown.get(i), actual.get(i))) return false;
        return true;
    }

    private static Offer offerAt(Lot lot, int index) {
        return lot == null || index < 0 || index >= lot.offers.size() ? null : lot.offers.get(index);
    }

    private static int firstOffer(Lot lot) {
        if (lot == null || lot.offers.isEmpty()) return -1;
        for (int i = 0; i < lot.offers.size(); i++) if (lot.offers.get(i).remaining > 0) return i;
        return 0;
    }

    private static int available(List<ItemStack> inventory, ItemStack plain) {
        return inventory.stream().filter(s -> ItemStack.isSameItemSameComponents(s, plain))
                .mapToInt(ItemStack::getCount).sum();
    }

    private static List<BarterBalance.Line> lines(Offer offer, Draft draft) {
        return BarterBalance.accepts(offer).stream()
                .map(m -> new BarterBalance.Line(m.item(), draft.selected.getOrDefault(m.item(), 0), m.weight()))
                .toList();
    }

    private static List<CaravanPackets.PaymentView> payments(Offer offer, Draft draft, List<ItemStack> inventory,
                                                              BarterBalance.Plan plan) {
        var line = lines(offer, draft);
        var out = new java.util.ArrayList<CaravanPackets.PaymentView>();
        for (int i = 0; i < line.size(); i++) {
            var l = line.get(i);
            var template = BarterBalance.paymentStack(offer, l.item());
            int count = available(inventory, template);
            out.add(new CaravanPackets.PaymentView(template, count, l.selected(),
                    plan.counts().get(i), BarterBalance.pieces(offer.need, l.weight()),
                    BarterBalance.pieces(offer.need - plan.offered(), l.weight())));
        }
        out.sort(Comparator.comparingInt(row -> row.available() > 0 ? 0 : 1));
        return List.copyOf(out);
    }

    private static Page page(ServerPlayer player, Resident guest, Town host, UUID target, UUID previous, String message,
                             Draft draft) {
        ServerLevel level = player.serverLevel();
        Lot lot = lot(level, guest, host);
        var q = quote(player, guest, host, lot, target);
        UUID ticket = UUID.randomUUID();
        if (draft == null || offerAt(lot, draft.offer) == null) draft = Draft.fresh(firstOffer(lot));
        Offer offer = offerAt(lot, draft.offer);
        List<ItemStack> inventory = snapshot(player);
        boolean tradable = offer != null && offer.remaining > 0;
        var plan = tradable ? BarterBalance.plan(offer.need, lines(offer, draft)) : null;
        List<CaravanPackets.PaymentView> payment = plan == null ? List.of() : payments(offer, draft, inventory, plan);
        List<CaravanPackets.OfferView> offers = lot == null ? List.of() : lot.offers.stream().map(o ->
                new CaravanPackets.OfferView(new ItemStack(o.item, o.amount), o.remaining, o.category.ordinal())).toList();
        OPEN.put(player, new Session(ticket, guest.getUUID(), guest.getIdentity().foreignVisitId(), target, q.free,
                level.getGameTime() + 1200, draft, inventory, offer == null ? 0 : offer.remaining));
        int stock = lot == null ? -1 : planRobbery(player, host, lot, offer, new TradeInventory(player.getInventory()))
                .withStock(lot.displayStock());
        return new Page(ticket, previous, guest.getName().getString(), stock,
                offer == null ? Component.empty() : offer.item.getDescription(),
                q.animal == null ? Component.empty() : q.animal.getType().getDescription(),
                q.recipient == null ? "" : q.recipient.getName().getString(), target != null, q.free, q.likes,
                q.denied, host.canManage(player) && ForeignVisits.canSettle(guest), message, offers, draft.offer, payment,
                plan == null ? 0 : Math.min(100, 100 * plan.offered() / offer.need),
                plan != null && plan.serious(offer.need), draft.confirming);
    }

    public static void handle(ServerPlayer player, CaravanPackets.Request request) {
        if (!NetworkRegistry.hasChannel(player.connection, Page.TYPE.id())) return;
        Page answer = perform(player, request);
        // A second open can supersede an earlier ticket. Never strand that screen in "waiting".
        // The client ignores the close if it has already advanced to another ticket.
        player.connection.send(answer != null ? answer : close(request.ticket(), "closed"));
    }

    static Page perform(ServerPlayer player, CaravanPackets.Request request) {
        Session s = OPEN.get(player);
        if (s == null || !s.ticket.equals(request.ticket())) return null;
        OPEN.remove(player);
        ServerLevel level = player.serverLevel();
        if (request.action() < 0 || request.action() >= Action.values().length || level.getGameTime() > s.expires
                || !(level.getEntity(s.guest) instanceof Resident guest)
                || !s.visit.equals(guest.getIdentity().foreignVisitId())) return close(s, "closed");
        Town host = ForeignVisits.host(guest);
        String reason = refusal(player, guest, host);
        if (!reason.isEmpty()) return close(s, reason);
        Action action = Action.values()[request.action()];
        UUID target = s.target;
        String message = "";
        Lot lot = lot(level, guest, host);
        Offer offer = offerAt(lot, s.draft.offer);
        Draft draft = sameInventory(s.inventory, player) && (offer == null || offer.remaining == s.remaining)
                ? s.draft.armed(false) : Draft.fresh(s.draft.offer);
        switch (action) {
            case BEFORE, NEXT -> target = rotate(level, guest, host, s.target, action == Action.NEXT ? 1 : -1);
            case CHOOSE -> {
                if (offerAt(lot, request.index()) != null) draft = Draft.fresh(request.index());
                else message = key("gone");
            }
            case REFRESH, CANCEL -> {
                if (!sameInventory(s.inventory, player) || (offer != null && offer.remaining != s.remaining))
                    draft = Draft.fresh(draft.offer);
            }
            case ADD, REMOVE, EXCHANGE, CONFIRM, ROB -> {
                if (offer == null || offer.remaining <= 0) message = key("gone");
                else if (offer.remaining != s.remaining || !sameInventory(s.inventory, player)) {
                    draft = Draft.fresh(draft.offer);
                    message = key("selection_changed");
                } else {
                    var plan = BarterBalance.plan(offer.need, lines(offer, draft));
                    if (action == Action.ADD || action == Action.REMOVE) {
                        draft = change(draft, payments(offer, draft, s.inventory, plan), request, action == Action.ADD);
                    } else if (action == Action.CONFIRM && !s.draft.confirming) {
                        message = key("selection_changed");
                    } else if (action != Action.ROB && plan.offered() < offer.need) {
                        message = key("payment");
                    } else if (action == Action.EXCHANGE && plan.serious(offer.need)) {
                        draft = draft.armed(true);
                        message = key("overflow");
                    } else {
                        message = finish(player, guest, host, lot, s, action);
                        if (message.equals(key("done")) || message.equals(key("robbed"))) draft = Draft.fresh(draft.offer);
                    }
                }
            }
            case DECLINE_SETTLEMENT -> {
                message = key(ForeignVisits.declineSettlement(player,guest) ? "settlement_declined" : "rejected");
            }
            case SETTLE -> {
                if (ForeignVisits.canSettle(guest) && ForeignVisits.settle(player, guest)) return close(s, "settled");
                message = key("rejected");
            }
            default -> {
                message = lot == null ? key("gone") : finish(player, guest, host, lot, s, action);
                draft = Draft.fresh(draft.offer);
            }
        }
        return page(player, guest, host, target, s.ticket, message, draft);
    }

    private static Draft change(Draft draft, List<CaravanPackets.PaymentView> rows, CaravanPackets.Request request, boolean add) {
        if (request.index() < 0 || request.index() >= rows.size() || request.quantity() < 0
                || request.quantity() > BarterBalance.MAX_SELECTED) return draft;
        var row = rows.get(request.index());
        int old = row.selected();
        int quantity = request.quantity();
        int next;
        if (add) {
            if (row.needed() == 0) return draft;
            int take = quantity == 0 ? row.needed() : Math.min(quantity, row.needed());
            next = Math.min(Math.min(BarterBalance.MAX_SELECTED, row.available()), old + take);
        } else next = Math.max(0, old - (quantity == 0 ? old : quantity));
        if (old == next) return draft;
        Map<Item, Integer> selected = new HashMap<>(draft.selected);
        if (next > 0) selected.put(row.item().getItem(), next);
        else selected.remove(row.item().getItem());
        return new Draft(draft.offer, Map.copyOf(selected), false);
    }

    private static Page close(Session session, String msg) {
        return close(session.ticket, msg);
    }

    private static Page close(UUID ticket, String msg) {
        return new Page(ticket, ticket, "", -2, Component.empty(), Component.empty(), "",
                false, false, false, "", false, key(msg));
    }

    @Occurrence(value = "visit.trade", topic = "visit", resumes = "visit.cargo")
    private static String finish(ServerPlayer player, Resident guest, Town host, Lot lot, Session s, Action action) {
        if (action == Action.EXCHANGE || action == Action.ROB || action == Action.CONFIRM)
            return exchange(player, guest, host, lot, s.draft, action == Action.ROB);
        int bit = switch (action) {
            case HELP -> HELP;
            case PRESENT -> PRESENT;
            case ANIMAL -> ANIMAL;
            default -> 0;
        };
        if (!lot.available(bit)) return key("gone");
        var data = CaravanCargo.get(player.serverLevel());
        var plan = new TradeInventory(player.getInventory());
        Map<Item, Integer> paid = new LinkedHashMap<>();
        Quote q = null;
        if (action == Action.ANIMAL) {
            q = quote(player, guest, host, lot, s.target);
            if (!q.denied.isEmpty()) return q.denied;
            if (q.free != s.free) return key("changed");
            if (!q.free) {
                if (!plan.pay(Items.CARROT, 4)) return key("payment");
                paid.merge(Items.CARROT, 4, Integer::sum);
            }
            if (s.target == null) {
                if (!plan.pay(Items.LEAD, 1)) return key("lead");
                paid.merge(Items.LEAD, 1, Integer::sum);
            }
        } else {
            if (action == Action.HELP) {
                if (!plan.pay(Items.BREAD, 3)) return key("payment");
                paid.merge(Items.BREAD, 3, Integer::sum);
            }
            boolean room = switch (action) {
                case HELP -> plan.receive(Items.HONEYCOMB, 2);
                case PRESENT -> plan.receive(Items.FEATHER, 2);
                default -> false;
            };
            if (!room) return key("full");
        }

        // 主线程一次完成。先锁定货物和支付槽，再调用可能同步触发其他事件的认养入口。
        data.consume(lot, bit);
        plan.apply();
        if (q != null) {
            if (q.recipient != null) {
                if (!Companions.adopt(q.recipient, q.animal)) {
                    plan.undo();
                    lot.stock |= bit;
                    data.setDirty();
                    return key("changed");
                }
                com.bmf.bmfstown.town.GuideProgress.get(player.serverLevel()).discover(player, "companions");
            } else {
                q.animal.setLeashedTo(player, true);
                com.bmf.bmfstown.pet.AnimalNames.ensureNamed(q.animal);
            }
            TradeAnimals.release(q.animal);
        }
        player.inventoryMenu.broadcastChanges();
        recordPayment(player.serverLevel(), guest, lot, paid, false);
        String act = action == Action.HELP ? "help" : action == Action.PRESENT ? "gift" : "adopt";
        // A personal lead tethers the animal; it is not a price paid to the visitor.
        List<CaravanReceipt.Line> cost = paid.entrySet().stream().filter(e -> e.getKey() != Items.LEAD)
                .map(e -> CaravanReceipt.line(e.getKey().getDefaultInstance(), e.getValue())).toList();
        List<CaravanReceipt.Line> goods = action == Action.HELP ? List.of(CaravanReceipt.line(Items.HONEYCOMB.getDefaultInstance(), 2))
                : action == Action.PRESENT ? List.of(CaravanReceipt.line(Items.FEATHER.getDefaultInstance(), 2)) : List.of();
        String who = player.getGameProfile().getName();
        com.bmf.bmfstown.town.ForeignLocalChronicle.trade(player.serverLevel(), host,
                lot.visit, lot.faction != null ? lot.faction : ForeignVisits.factionId(guest), "once:" + bit, act,
                new CaravanReceipt(who, cost, goods, q == null ? "" : q.animal.getType().getDescriptionId(),
                        q != null && q.recipient != null ? q.recipient.getName().getString() : who));
        return key("done");
    }

    private static void recordPayment(ServerLevel level, Resident guest, Lot lot, Map<Item, Integer> paid, boolean barter) {
        if (paid == null || paid.isEmpty() || lot == null || lot.visit == null) return;
        UUID source = lot.faction != null ? lot.faction : ForeignVisits.factionId(guest);
        if (source == null) return;
        var visits = ForeignVisitsData.get(level);
        var commerce = ForeignCommerce.of(visits);
        long season = lot.quotaBound() ? lot.quotaSeason : commerce.latestSeason(visits, source);
        commerce.recordPayment(visits, lot.visit, source, season, paid, barter);
    }

    /** Preview and settlement both stage a whole batch in a private inventory copy. Never consume payment. */
    private static Robbery planRobbery(ServerPlayer player, Town host, Lot lot, Offer offer, TradeInventory inventory) {
        var claim = new Claim(lot.visit, lot.merchant, player.getUUID(), true);
        if (CaravanCargo.get(player.serverLevel()).claims.contains(claim)) return Robbery.REPEAT;
        if (offer == null || offer.remaining <= 0) return Robbery.GONE;
        if (!CaravanIncidents.registered(host, player)) return Robbery.MEMBER;
        if (!CaravanIncidents.responsible(host, player)) return Robbery.OUTSIDE;
        return inventory.receive(offer.item, offer.amount) ? Robbery.READY : Robbery.FULL;
    }

    private static String exchange(ServerPlayer player, Resident guest, Town host, Lot lot, Draft draft, boolean robbery) {
        var data = CaravanCargo.get(player.serverLevel());
        var visits = ForeignVisitsData.get(player.serverLevel());
        var commerce = ForeignCommerce.of(visits);
        Offer offer = offerAt(lot, draft.offer);
        var inventory = new TradeInventory(player.getInventory());
        List<BarterBalance.Line> lines = List.of();
        BarterBalance.Plan plan = null;
        if (robbery) {
            var status = planRobbery(player, host, lot, offer, inventory);
            if (status != Robbery.READY) return status.message();
        } else {
            if (offer == null || offer.remaining <= 0) return key("gone");
            lines = lines(offer, draft);
            plan = BarterBalance.plan(offer.need, lines);
            if (plan.charged() < offer.need) return key("payment");
            for (int i = 0; i < lines.size(); i++) {
                int count = plan.counts().get(i);
                if (count > 0 && !inventory.pay(BarterBalance.paymentStack(offer, lines.get(i).item()), count)) return key("payment");
            }
            if (!inventory.receive(offer.item, offer.amount)) return key("full");
        }
        UUID source = lot.faction != null ? lot.faction : ForeignVisits.factionId(guest);
        if (lot.quotaBound()) {
            var good = ForeignCommerce.goodForItem(offer.item);
            if (good == null || !commerce.consumeBatch(visits, lot.visit, source, lot.quotaSeason, good, offer.amount))
                return key("gone");
        }
        data.consume(offer);
        inventory.apply();
        player.inventoryMenu.broadcastChanges();
        String serial = "lot:" + draft.offer + ":" + offer.remaining;
        String who = player.getGameProfile().getName();
        var goods = List.of(CaravanReceipt.line(offer.item.getDefaultInstance(), offer.amount));
        if (robbery) {
            CaravanIncidents.record(player.serverLevel(), host, lot.visit, guest.getUUID(), player, true);
            com.bmf.bmfstown.town.ForeignLocalChronicle.trade(player.serverLevel(), host, lot.visit, source, serial, "robbery",
                    new CaravanReceipt(who, List.of(), goods, "", ""));
            return key("robbed");
        }
        if (plan != null) {
            Map<Item, Integer> paid = new LinkedHashMap<>();
            for (int i = 0; i < lines.size(); i++) {
                int count = plan.counts().get(i);
                if (count > 0) paid.merge(lines.get(i).item(), count, Integer::sum);
            }
            var cost = paid.entrySet().stream().map(e -> CaravanReceipt.line(
                    BarterBalance.paymentStack(offer, e.getKey()), e.getValue())).toList();
            Integer arrows = paid.remove(Items.TIPPED_ARROW);
            if (arrows != null && source != null)
                commerce.recordArrows(visits, lot.visit, source, lot.quotaSeason,
                        BarterBalance.paymentStack(offer, Items.TIPPED_ARROW), arrows);
            recordPayment(player.serverLevel(), guest, lot, paid, true);
            com.bmf.bmfstown.town.ForeignLocalChronicle.trade(player.serverLevel(), host, lot.visit, source, serial, "exchange",
                    new CaravanReceipt(who, cost, goods, "", ""));
        }
        return key("done");
    }
}
