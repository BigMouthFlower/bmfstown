package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.block.ModBlocks;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.mount.StableHerd;
import com.bmf.bmfstown.chronicle.HistoryNames;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.pet.KnightDogs;
import com.bmf.bmfstown.town.TownResidentDirectory;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.TownZone;
import com.bmf.bmfstown.trade.HorseDelivery;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.horse.Horse;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/** Server-owned one-shot roster. No client UUID or position is accepted as authority. */
public final class StablePackets {
    private StablePackets() {}
    private static final UUID OPEN = new UUID(0, 0);
    private static final Map<ServerPlayer, Session> sessions = new WeakHashMap<>();
    private record Row(UUID horse, UUID rider) {}
    private record Session(UUID ticket, UUID town, UUID zone, BlockPos rack, List<Row> horses,
                           List<UUID> riders, int selected, int offset, UUID offer, int price, long until) {}
    public enum Action { REGISTER, ASSIGN, RELEASE, ORDER, REFRESH, PICK, PREVIOUS, NEXT, BACK }
    public record Request(UUID ticket, Action action, int horse, int rider) implements CustomPacketPayload {
        static final Type<Request> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "stable_action_v2"));
        static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of((b, q) -> {
            b.writeUUID(q.ticket); b.writeEnum(q.action); b.writeInt(q.horse); b.writeInt(q.rider);
        }, b -> new Request(b.readUUID(), b.readEnum(Action.class), b.readInt(), b.readInt()));
        @Override public Type<Request> type() { return TYPE; }
    }

    public static final int PAGE_SIZE = 6;
    public enum Status { READY, STABLED, ASSIGNED, AWAY, UNTAMED, NEED_LEAD, FOAL, BUSY, TOO_FAR, REGISTERED_UNTAMED }
    public enum RiderStatus { FREE, CURRENT, TAKEN, DOG, UNLOADED, UNLOADED_DOG, UNLOADED_TAKEN }
    public record HorseView(String name, String rider, int health, int speed, int jump, Status status) {}
    public record RiderView(String name, String skin, RiderStatus status, String mount) {}
    public record Page(UUID ticket, UUID previous, String zone, List<HorseView> horses, List<RiderView> riders,
                       int selected, int offset, int total, int cost, String message) implements CustomPacketPayload {
        static final Type<Page> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "stable_view_v3"));
        static final StreamCodec<RegistryFriendlyByteBuf, Page> CODEC = StreamCodec.of((b, p) -> {
            b.writeUUID(p.ticket); b.writeUUID(p.previous); b.writeUtf(p.zone);
            b.writeVarInt(p.horses.size());
            for (var h : p.horses) {
                b.writeUtf(h.name); b.writeUtf(h.rider);
                b.writeInt(h.health); b.writeInt(h.speed); b.writeInt(h.jump); b.writeEnum(h.status);
            }
            b.writeVarInt(p.riders.size());
            for (var r : p.riders) {
                b.writeUtf(r.name, 72); b.writeUtf(r.skin, 256); b.writeEnum(r.status); b.writeUtf(r.mount, 72);
            }
            b.writeInt(p.selected); b.writeInt(p.offset); b.writeInt(p.total);
            b.writeInt(p.cost); b.writeUtf(p.message);
        }, b -> {
            var ticket = b.readUUID(); var previous = b.readUUID(); String zone = b.readUtf();
            var horses = new ArrayList<HorseView>();
            for (int i = count(b); i > 0; i--) horses.add(new HorseView(b.readUtf(), b.readUtf(),
                    b.readInt(), b.readInt(), b.readInt(), b.readEnum(Status.class)));
            int size = count(b);
            if (size > PAGE_SIZE) throw new DecoderException("Invalid stable rider page");
            var riders = new ArrayList<RiderView>();
            for (int i = size; i > 0; i--) riders.add(new RiderView(b.readUtf(72), b.readUtf(256),
                    b.readEnum(RiderStatus.class), b.readUtf(72)));
            int selected = b.readInt(), offset = b.readInt(), total = b.readInt();
            if (selected < 0 || selected >= Math.max(1, horses.size()) || offset < -1 || total < 0
                    || offset > total - size || offset >= 0 && horses.isEmpty())
                throw new DecoderException("Invalid stable selection");
            return new Page(ticket, previous, zone, horses, riders, selected, offset, total, b.readInt(), b.readUtf());
        });
        @Override public Type<Page> type() { return TYPE; }
        private static int count(RegistryFriendlyByteBuf b) {
            int count = b.readVarInt();
            if (count < 0 || count > 128) throw new DecoderException("Invalid stable roster");
            return count;
        }
    }

    static void register(PayloadRegistrar network) {
        var channel = network.optional();
        channel.playToServer(Request.TYPE, Request.CODEC, (q, ctx) -> ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer player) handle(player, q);
        }));
        channel.playToClient(Page.TYPE, Page.CODEC, (page, ctx) -> ctx.enqueueWork(() ->
                com.bmf.bmfstown.client.StableScreen.receive(page)));
    }

    private static Town access(ServerPlayer player, BlockPos pos) {
        ServerLevel level = player.serverLevel();
        if (player.isSpectator() || !player.isAlive() || player.isRemoved() || player.hasDisconnected()
                || player.containerMenu != player.inventoryMenu || !pos.closerToCenterThan(player.position(), 6)
                || !level.hasChunkAt(pos) || !level.getBlockState(pos).is(ModBlocks.TACK_RACK.get())) return null;
        var town = TownSaveData.get(level).townAt(level, pos);
        return town != null && (town.isMember(player.getUUID()) || player.getUUID().equals(town.ownerId())) ? town : null;
    }

    private static TownZone zone(Town town, BlockPos pos) {
        if (town == null) return null;
        return town.zones(TownWandMode.STABLE).stream().filter(z -> z.contains(pos)).findFirst().orElse(null);
    }

    public static void open(ServerPlayer player, BlockPos rack) {
        if (!NetworkRegistry.hasChannel(player.connection, Page.TYPE.id())
                || !NetworkRegistry.hasChannel(player.connection, Request.TYPE.id())) {
            // Older clients have no translation entry for this protocol mismatch.
            player.displayClientMessage(Component.literal(
                    "马具架：请与服务端使用同一测试包。 / Tack rack: match the server's mod build."), true);
            return;
        }
        var town = access(player, rack);
        var zone = zone(town, rack);
        if (zone == null) {
            player.displayClientMessage(Component.translatable("stable.bmfstown.unavailable"), true);
            return;
        }
        page(player, town, zone, rack, OPEN, "", null, -1);
    }

    private static String shortName(String s) { return s.length() > 72 ? s.substring(0, 72) : s; }

    private static String knownName(ServerLevel level, UUID rider) {
        if (rider == null) return "";
        if (level.getEntity(rider) instanceof Resident r) return shortName(r.getName().getString());
        String name = HistoryNames.Directory.get(level).lookup(rider);
        return name == null ? "#" + rider.toString().substring(0, 8) : shortName(name);
    }

    private static RiderView riderView(ServerLevel level, Town town, StableHerd herd, TownResidentDirectory.Warrior card,
                                       UUID selected, List<Row> rows) {
        Resident live = level.getEntity(card.id()) instanceof Resident r ? r : null;
        boolean dog = live != null ? KnightDogs.knight(live) : card.dogRider();
        UUID mount = herd.horseOf(card.id());
        String label = "";
        if (mount != null) {
            label = "#" + mount.toString().substring(0, 8);
            for (int n = 0; n < rows.size(); n++) {
                if (rows.get(n).horse.equals(mount)) { label = "#" + (n + 1); break; }
            }
            if (level.getEntity(mount) instanceof Horse h && h.hasCustomName())
                label = shortName(label + " " + h.getName().getString());
        }
        RiderStatus state;
        if (live == null || !live.isAlive() || live.isRemoved() || !live.isAddedToLevel())
            state = dog ? RiderStatus.UNLOADED_DOG : mount == null ? RiderStatus.UNLOADED : RiderStatus.UNLOADED_TAKEN;
        else if (dog) state = RiderStatus.DOG;
        else if (mount != null) state = mount.equals(selected) ? RiderStatus.CURRENT : RiderStatus.TAKEN;
        else state = StableHerd.assignable(live, town) ? RiderStatus.FREE : RiderStatus.UNLOADED;
        String skin = live == null ? card.skin() : live.getSkinId();
        return new RiderView(knownName(level, card.id()), skin.length() <= 256 ? skin : "", state, label);
    }

    /** The whole town, not just entities in the rack's tracking range. Do not load anyone for a menu. */
    private static void page(ServerPlayer player, Town town, TownZone stable, BlockPos rack, UUID prev, String message,
                             UUID target, int offset) {
        var level = player.serverLevel();
        var herd = StableHerd.get(level);
        var rows = new ArrayList<Row>();
        var horses = new ArrayList<HorseView>();
        var present = level.getEntitiesOfClass(Horse.class, new AABB(rack).inflate(64),
                h -> h.isAlive() && !HorseDelivery.inTransit(h) && rack.closerToCenterThan(h.position(), 66));
        present.sort(Comparator.comparing((Horse h) -> h.getLeashHolder() != player).thenComparing(Horse::getUUID));
        int selected = -1;
        for (Horse horse : present) {
            if (rows.size() == 128) break;
            var entry = herd.entry(horse);
            boolean here = stable.contains(horse.blockPosition());
            if (entry != null && !town.id().equals(entry.town())) continue;
            boolean home = entry != null && stable.id().equals(entry.zone()) && stable.contains(entry.home());
            if (!home && !here) continue;
            Status state;
            if (home) {
                state = !here || horse.isVehicle() || horse.isPassenger() || entry.out() ? Status.AWAY
                        : horse.isBaby() ? Status.FOAL : !horse.isTamed() ? Status.REGISTERED_UNTAMED
                        : entry.rider() == null ? Status.STABLED : Status.ASSIGNED;
            } else {
                state = switch (herd.registration(horse, town, stable, player)) {
                    case READY -> Status.READY;
                    case FOAL -> Status.FOAL;
                    case BUSY -> Status.BUSY;
                    case UNTAMED -> Status.UNTAMED;
                    case NEED_LEAD -> Status.NEED_LEAD;
                    case TOO_FAR -> Status.TOO_FAR;
                    case AWAY -> Status.AWAY;
                    default -> null;
                };
                if (state == null) continue;
            }
            var rider = entry == null ? null : entry.rider();
            String name = horse.hasCustomName() ? shortName(horse.getName().getString()) : "";
            if (horse.getUUID().equals(target)) selected = rows.size();
            rows.add(new Row(horse.getUUID(), rider));
            horses.add(new HorseView(name, knownName(level, rider), Math.round(horse.getMaxHealth()),
                    (int)Math.round(horse.getAttributeValue(Attributes.MOVEMENT_SPEED) * 1000),
                    (int)Math.round(horse.getAttributeValue(Attributes.JUMP_STRENGTH) * 1000), state));
        }

        var cards = TownResidentDirectory.get(level).warriors(town.id()).stream().filter(card -> {
            var e = level.getEntity(card.id());
            return e == null || e instanceof Resident r && r.isAlive() && !r.isRemoved()
                    && r.getIdentity().profession() == ProfessionType.WARRIOR
                    && town.id().equals(r.getIdentity().townId())
                    && !r.getIdentity().isWanderer() && !r.getIdentity().isForeignVisitor();
        }).toList();
        if (offset >= 0 && (selected < 0 || horses.get(selected).status != Status.STABLED
                && horses.get(selected).status != Status.ASSIGNED)) {
            offset = -1;
            message = "changed";
        }
        selected = Math.max(0, selected);
        var ids = new ArrayList<UUID>();
        var views = new ArrayList<RiderView>();
        if (offset >= 0) {
            offset = Math.min(offset, Math.max(0, cards.size() - 1) / PAGE_SIZE * PAGE_SIZE);
            for (int n = offset; n < Math.min(cards.size(), offset + PAGE_SIZE); n++) {
                var card = cards.get(n);
                var view = riderView(level, town, herd, card, target, rows);
                ids.add(view.status == RiderStatus.FREE ? card.id() : OPEN);
                views.add(view);
            }
        }
        var ticket = UUID.randomUUID();
        UUID pending = offset < 0 ? HorseDelivery.activeOrder(player, town) : null;
        UUID offer = pending != null ? pending : offset < 0 ? HorseDelivery.available(level, town) : null;
        int price = pending != null ? -1 : offer == null ? 0 : Config.STABLE_HORSE_IRON.get();
        sessions.put(player, new Session(ticket, town.id(), stable.id(), rack, rows, ids, selected, offset,
                offer, price, level.getGameTime() + 1200));
        player.connection.send(new Page(ticket, prev, shortName(stable.name()), horses, views, selected, offset,
                cards.size(), price, message));
    }

    static void handle(ServerPlayer player, Request q) {
        Session s = sessions.get(player);
        if (s == null || !s.ticket.equals(q.ticket) || !sessions.remove(player, s)) return;
        var level = player.serverLevel();
        Town town = access(player, s.rack);
        TownZone zone = zone(town, s.rack);
        if (zone == null || !town.id().equals(s.town) || !zone.id().equals(s.zone)) {
            // The ticket was consumed. Close only the matching view, without leaking the new roster.
            if (!player.hasDisconnected()) player.connection.send(new Page(s.ticket, s.ticket, "", List.of(),
                    List.of(), 0, -1, 0, 0, "unavailable"));
            return;
        }
        String response = "changed";
        int offset = -1;
        Row row = q.horse >= 0 && q.horse < s.horses.size() ? s.horses.get(q.horse) : null;
        if (level.getGameTime() > s.until) {
            // Never execute a stale action. A newly authorized snapshot enables an explicit retry.
            page(player, town, zone, s.rack, s.ticket, "expired", row == null ? null : row.horse, -1);
            return;
        }
        if (q.action == Action.REFRESH || q.action == Action.BACK) response = "";
        else if (q.action == Action.ORDER && s.offer != null)
            response = s.price < 0 ? HorseDelivery.withdraw(player, town, s.offer)
                    : HorseDelivery.order(player, town, zone, s.rack, s.offer, s.price);
        else if (row != null && (s.offset < 0 || q.horse == s.selected)
                && level.getEntity(row.horse) instanceof Horse horse && !HorseDelivery.inTransit(horse)
                && zone.contains(horse.blockPosition()) && s.rack.closerToCenterThan(horse.position(), 66)) {
            var herd = StableHerd.get(level);
            var old = herd.entry(horse);
            if (s.offset < 0 && q.action == Action.REGISTER && herd.register(horse, town, zone, player))
                response = "registered";
            if (old != null && java.util.Objects.equals(row.rider, old.rider())) {
                if (s.offset < 0 && q.action == Action.RELEASE && herd.assign(horse, town, zone, null))
                    response = "released";
                if (q.action == Action.PICK || s.offset >= 0 && (q.action == Action.NEXT || q.action == Action.PREVIOUS)) {
                    offset = q.action == Action.PICK ? 0 : Math.max(0, s.offset + (q.action == Action.NEXT ? PAGE_SIZE : -PAGE_SIZE));
                    response = "";
                }
                if (s.offset >= 0 && q.action == Action.ASSIGN && q.rider >= 0 && q.rider < s.riders.size()
                        && !OPEN.equals(s.riders.get(q.rider))
                        && level.getEntity(s.riders.get(q.rider)) instanceof Resident r
                        && herd.assign(horse, town, zone, r)) response = "assigned";
            }
        }
        page(player, town, zone, s.rack, s.ticket, response, row == null ? null : row.horse, offset);
    }
}
