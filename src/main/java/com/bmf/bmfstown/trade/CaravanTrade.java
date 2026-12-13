package com.bmf.bmfstown.trade;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.network.CaravanPackets;
import com.bmf.bmfstown.network.CaravanPackets.Action;
import com.bmf.bmfstown.network.CaravanPackets.Page;
import com.bmf.bmfstown.pet.Companions;
import com.bmf.bmfstown.town.ForeignVisits;
import com.bmf.bmfstown.town.ForeignVisitsData;
import com.bmf.bmfstown.town.ForeignWorld;
import com.bmf.bmfstown.town.Town;
import net.minecraft.core.registries.BuiltInRegistries;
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
    private record Session(UUID ticket, UUID guest, UUID visit, UUID target, boolean free, long expires) {}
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
        var products = ForeignWorld.products(ForeignVisitsData.get(level), faction);
        var logs = LOGS.stream().filter(i -> products.contains(BuiltInRegistries.ITEM.getKey(i).toString())).toList();
        var item = logs.isEmpty() ? Items.OAK_LOG : logs.get(level.random.nextInt(logs.size()));
        var lot = new Lot(visit, merchant.getUUID(), host.id(), item, merchant.blockPosition());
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
                || player.containerMenu != player.inventoryMenu
                || !(host.isMember(player.getUUID()) || player.getUUID().equals(host.ownerId()))) return "closed";
        if (player.distanceToSqr(guest) > 64) return "visitor_far";
        return player.hasLineOfSight(guest) ? "" : "visitor_sight";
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
        if (resident == null) return new Quote(animal, null, false, false, key("left"));
        if (!denied.isEmpty()) return new Quote(animal, resident, false, false, denied);
        if (!Companions.supported(animal)) return new Quote(animal, resident, false, false, key("player_only"));
        var review = Companions.review(resident, animal);
        return new Quote(animal, resident, ForeignVisits.friends(guest, resident), review.liked(),
                review.allowed() ? "" : review.reason());
    }

    static Page page(ServerPlayer player, Resident guest, Town host, UUID target, UUID previous, String message) {
        ServerLevel level = player.serverLevel();
        Lot lot = lot(level, guest, host);
        var q = quote(player, guest, host, lot, target);
        UUID ticket = UUID.randomUUID();
        OPEN.put(player, new Session(ticket, guest.getUUID(), guest.getIdentity().foreignVisitId(), target,
                q.free, level.getGameTime() + 1200));
        return new Page(ticket, previous, guest.getName().getString(), lot == null ? -1 : lot.stock,
                lot == null ? Component.empty() : lot.logs.getDescription(),
                q.animal == null ? Component.empty() : q.animal.getType().getDescription(),
                q.recipient == null ? "" : q.recipient.getName().getString(), target != null, q.free, q.likes,
                q.denied, ForeignVisits.canSettle(guest), message);
    }

    public static void handle(ServerPlayer player, CaravanPackets.Request request) {
        if (!NetworkRegistry.hasChannel(player.connection, Page.TYPE.id())) return;
        Page answer = perform(player, request);
        if (answer != null) player.connection.send(answer);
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
        switch (action) {
            case BEFORE, NEXT -> target = rotate(level, guest, host, s.target, action == Action.NEXT ? 1 : -1);
            case REFRESH -> { }
            case SETTLE -> {
                if (ForeignVisits.canSettle(guest) && ForeignVisits.settle(player, guest)) return close(s, "settled");
                message = key("rejected");
            }
            default -> {
                Lot lot = lot(level, guest, host);
                message = lot == null ? key("gone") : finish(player, guest, host, lot, s, action);
            }
        }
        return page(player, guest, host, target, s.ticket, message);
    }

    private static Page close(Session session, String msg) {
        return new Page(session.ticket, session.ticket, "", -2, Component.empty(), Component.empty(), "",
                false, false, false, "", false, key(msg));
    }

    @Occurrence(value = "visit.trade", topic = "visit", resumes = "visit.cargo")
    private static String finish(ServerPlayer player, Resident guest, Town host, Lot lot, Session s, Action action) {
        int bit = switch (action) {
            case EXCHANGE, ROB -> EXCHANGE;
            case HELP -> HELP;
            case PRESENT -> PRESENT;
            case ANIMAL -> ANIMAL;
            default -> 0;
        };
        if (!lot.available(bit)) return key("gone");
        if (action == Action.ROB && !CaravanIncidents.responsible(host, player)) return key("account");
        var data = CaravanCargo.get(player.serverLevel());
        var plan = new TradeInventory(player.getInventory());
        Quote q = null;
        if (action == Action.ANIMAL) {
            q = quote(player, guest, host, lot, s.target);
            if (!q.denied.isEmpty()) return q.denied;
            if (q.free != s.free) return key("changed");
            if (!q.free && !plan.pay(Items.CARROT, 4)) return key("payment");
            if (s.target == null && !plan.pay(Items.LEAD, 1)) return key("lead");
        } else {
            if (action == Action.EXCHANGE && !plan.pay(Items.COPPER_INGOT, 2)
                    || action == Action.HELP && !plan.pay(Items.BREAD, 3)) return key("payment");
            boolean room = switch (action) {
                case EXCHANGE, ROB -> plan.receive(lot.logs, 4);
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
            } else {
                q.animal.setLeashedTo(player, true);
                com.bmf.bmfstown.pet.AnimalNames.ensureNamed(q.animal);
            }
            TradeAnimals.release(q.animal);
        }
        player.inventoryMenu.broadcastChanges();
        if (action == Action.ROB) {
            CaravanIncidents.record(player.serverLevel(), host, lot.visit, lot.merchant, player, true);
            return key("robbed");
        }
        return key("done");
    }
}
