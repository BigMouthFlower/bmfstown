package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.block.ModBlocks;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.WorkshopCrafts;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownCensusManager;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.town.WorkshopInventory;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/** Server-only authority for a short-lived desk view and its optional in-person errand.
 * Negative handles route existing census, find and planning messages; never entity IDs.
 * Neither a client-supplied town nor a client-supplied destination is trusted. */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class BookkeepingDesk {
    private BookkeepingDesk() {}

    public record Open(int handle, BlockPos pos, String townName, String name) implements CustomPacketPayload {
        static final Type<Open> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "desk_open"));
        static final StreamCodec<ByteBuf, Open> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Open::handle, BlockPos.STREAM_CODEC, Open::pos,
                ByteBufCodecs.STRING_UTF8, Open::townName, ByteBufCodecs.STRING_UTF8, Open::name, Open::new);

        @Override public Type<Open> type() { return TYPE; }
    }

    static void register(PayloadRegistrar registrar) {
        registrar.playToClient(Open.TYPE, Open.CODEC, (message, ctx) ->
                ctx.enqueueWork(() -> com.bmf.bmfstown.client.BookkeepingDeskScreen.open(message)));
    }

    record Session(int handle, ResourceLocation dimension, BlockPos pos, UUID town, UUID clerk, long expires) {}
    record Access(Town town, Resident clerk, BlockPos pos) {}

    private static final Map<ServerPlayer, Session> VIEWS = new WeakHashMap<>();
    private static final Map<ServerLevel, Map<UUID, Trip>> TRIPS = new WeakHashMap<>();
    private static int serial;

    private static boolean permitted(ServerPlayer player, Town town) {
        return player.isAlive() && !player.isRemoved() && !player.isSpectator()
                && (player.isCreative() || town.isMember(player.getUUID()));
    }

    private static Town at(ServerLevel level, BlockPos pos) {
        if (!level.hasChunkAt(pos) || !level.getBlockState(pos).is(ModBlocks.BOOKKEEPING_DESK.get())) return null;
        return TownSaveData.get(level).townAt(level, pos);
    }

    private static boolean staff(Resident r, Town town) {
        return r.isAlive() && !r.isRemoved() && !r.getIdentity().isForeignVisitor()
                && town.id().equals(r.getIdentity().townId()) && r.getProfession() == ProfessionType.BOOKKEEPER
                && town.containsEntity(r.blockPosition());
    }

    private static boolean free(Resident r) {
        return !r.isForaging() && !r.isUnderThreat() && !r.jobSuspended()
                && r.getBookkeeperFindTarget() == null &&
                r.level().players().stream().noneMatch(p ->
                        p.containerMenu instanceof com.bmf.bmfstown.menu.ResidentMenu m && m.getResident() == r);
    }

    private static Resident closest(ServerLevel level, Town town, BlockPos pos, boolean available) {
        // Only on opening/dispatch. Search loaded sections of each town parcel, not the world each tick.
        var parcels = new java.util.ArrayList<AABB>();
        parcels.add(AABB.encapsulatingFullBlocks(town.min(), town.max()));
        for (var parcel : town.townBlocks()) parcels.add(AABB.encapsulatingFullBlocks(parcel.min(), parcel.max()));
        return parcels.stream().flatMap(box -> level.getEntitiesOfClass(Resident.class, box.inflate(0, 4, 0),
                        r -> staff(r, town) && (!available || free(r))).stream())
                .min(Comparator.comparingDouble((Resident r) -> pos.distToCenterSqr(r.position()))
                        .thenComparing(Resident::getUUID)).orElse(null);
    }

    static Session begin(ServerPlayer player, BlockPos pos) {
        ServerLevel level = player.serverLevel();
        Town town = at(level, pos);
        if (town == null || !pos.closerToCenterThan(player.position(), 8)) {
            tell(player, "outside");
            return null;
        }
        if (!permitted(player, town)) {
            tell(player, "denied");
            return null;
        }
        Resident clerk = closest(level, town, pos, false);
        if (clerk == null) {
            tell(player, "absent");
            return null;
        }
        if (serial == Integer.MIN_VALUE) serial = 0;
        Session session = new Session(--serial, level.dimension().location(), pos.immutable(), town.id(),
                clerk.getUUID(), level.getGameTime() + 12000);
        VIEWS.put(player, session);
        return session;
    }

    public static void use(ServerPlayer player, BlockPos pos) {
        if (player.isShiftKeyDown()) {
            if (!cancel(player, pos)) tell(player, "none");
            return;
        }
        Session session = begin(player, pos);
        if (session == null) return;
        Access access = resolve(player, session.handle());
        if (access != null) player.connection.send(new Open(session.handle(), pos, access.town().name(),
                access.clerk().getName().getString()));
    }

    static Access resolve(ServerPlayer player, int handle) {
        Session view = VIEWS.get(player);
        ServerLevel level = player.serverLevel();
        if (view == null || view.handle() != handle || !view.dimension().equals(level.dimension().location())
                || level.getGameTime() >= view.expires() || !view.pos().closerToCenterThan(player.position(), 8)) return null;
        Town town = at(level, view.pos());
        if (town == null || !town.id().equals(view.town()) || !permitted(player, town)
                || !(level.getEntity(view.clerk()) instanceof Resident clerk) || !staff(clerk, town)) return null;
        return new Access(town, clerk, view.pos());
    }

    /** Recheck the view again when a possibly multi-tick census completes. */
    public static boolean mayReceive(ServerPlayer player, int handle, Resident resident, Town town) {
        Access access = resolve(player, handle);
        return access != null && access.clerk() == resident && access.town().id().equals(town.id());
    }

    static void census(ServerPlayer player, int handle, int token) {
        Access access = resolve(player, handle);
        if (access == null) {
            tell(player, "expired");
            return;
        }
        TownCensusManager.request(player.serverLevel(), access.town(), access.clerk(), player, token, handle);
    }

    private static final class Trip {
        final UUID owner;
        final UUID town;
        final BlockPos desk;
        final Item item;
        BlockPos destination;
        long until;
        boolean leading;
        long together = -1;

        Trip(ServerPlayer player, Access access, Item item, BlockPos destination) {
            owner = player.getUUID();
            town = access.town().id();
            desk = access.pos();
            this.item = item;
            this.destination = destination;
            until = player.serverLevel().getGameTime() + 1200;
        }

        BlockPos target() { return leading ? destination : desk; }
    }

    static void find(ServerPlayer player, int handle, String key) {
        Access access = resolve(player, handle);
        if (access == null) {
            tell(player, "expired");
            return;
        }
        ServerLevel level = player.serverLevel();
        var trips = TRIPS.computeIfAbsent(level, ignored -> new HashMap<>());
        if (trips.values().stream().anyMatch(trip -> trip.owner.equals(player.getUUID()))) {
            tell(player, "pending");
            return;
        }
        Resident guide = closest(level, access.town(), access.pos(), true);
        if (guide == null) {
            tell(player, "busy");
            return;
        }
        Item item = WorkshopCrafts.BuiltInItemKey.item(key);
        BlockPos destination = item == Items.AIR ? null :
                TownCensusManager.find(level, access.town(), access.pos(), item);
        if (destination == null) {
            tell(player, "gone");
            return;
        }
        trips.put(guide.getUUID(), new Trip(player, access, item, destination));
        guide.setBookkeeperFindTarget(access.pos());
        guide.wakeUpForErrand();
        tell(player, "coming", guide.getName(), item.getDefaultInstance().getHoverName());
    }

    private static Trip trip(Resident guide) {
        var trips = TRIPS.get(guide.level());
        return trips == null ? null : trips.get(guide.getUUID());
    }

    public static boolean reserved(Resident guide) { return trip(guide) != null; }

    public static boolean meeting(Resident guide) {
        Trip trip = trip(guide);
        return trip != null && !trip.leading;
    }

    private static boolean stocked(ServerLevel level, Town town, Trip trip) {
        var box = WorkshopInventory.loadedContainer(level, town, trip.destination);
        return box != null && WorkshopInventory.count(box, trip.item) > 0;
    }

    /** Called only while the real goal can reach the desk. Never advance on proximity to the warehouse. */
    public static boolean meet(Resident guide) {
        Trip trip = trip(guide);
        if (trip == null || trip.leading) return false;
        ServerLevel level = (ServerLevel) guide.level();
        var player = level.getServer().getPlayerList().getPlayer(trip.owner);
        Town town = at(level, trip.desk);
        if (!valid(level, town, guide, player, trip)) {
            finish(guide, "cancelled");
            return true;
        }
        if (!guide.hasLineOfSight(player) || guide.distanceToSqr(player) > 36) {
            trip.together = -1;
            return true;
        }
        guide.getLookControl().setLookAt(player, 35, 30);
        if (trip.together < 0) trip.together = level.getGameTime();
        if (level.getGameTime() - trip.together < 20) return true;
        BlockPos actual = TownCensusManager.find(level, town, trip.desk, trip.item);
        if (actual == null) {
            finish(guide, "gone");
            return true;
        }
        trip.destination = actual;
        trip.leading = true;
        trip.until = level.getGameTime() + 2400;
        guide.setBookkeeperFindTarget(actual);
        tell(player, "follow", guide.getName(), trip.item.getDefaultInstance().getHoverName());
        return true;
    }

    private static boolean valid(ServerLevel level, Town town, Resident guide, ServerPlayer player, Trip trip) {
        return town != null && town.id().equals(trip.town) && player != null && player.serverLevel() == level
                && permitted(player, town) && guide != null && staff(guide, town)
                && trip.target().equals(guide.getBookkeeperFindTarget())
                && level.getGameTime() < trip.until
                && (trip.leading ? guide.distanceToSqr(player) <= 24 * 24 : trip.desk.closerToCenterThan(player.position(), 8));
    }

    public static void finish(Resident guide, String reason) {
        var trips = TRIPS.get(guide.level());
        if (trips == null) return;
        Trip trip = trips.remove(guide.getUUID());
        if (trip != null) release((ServerLevel) guide.level(), guide, trip, reason);
    }

    private static void release(ServerLevel level, Resident guide, Trip trip, String reason) {
        if (guide != null && trip.target().equals(guide.getBookkeeperFindTarget())) {
            guide.setBookkeeperFindTarget(null);
        }
        ServerPlayer player = level.getServer().getPlayerList().getPlayer(trip.owner);
        if (player != null && reason != null) tell(player, reason);
    }

    static boolean cancel(ServerPlayer player, BlockPos pos) {
        var trips = TRIPS.get(player.serverLevel());
        if (trips == null) return false;
        return trips.entrySet().removeIf(e -> {
            Trip trip = e.getValue();
            if (!trip.owner.equals(player.getUUID()) || !trip.desk.equals(pos)) return false;
            release(player.serverLevel(), clerk(player.serverLevel(), e.getKey()), trip, "cancelled");
            return true;
        });
    }

    public static void invalidate(ServerLevel level, BlockPos pos) {
        VIEWS.entrySet().removeIf(e -> e.getKey().serverLevel() == level && e.getValue().pos().equals(pos));
        var trips = TRIPS.get(level);
        if (trips != null) trips.entrySet().removeIf(e -> {
            if (!e.getValue().desk.equals(pos)) return false;
            release(level, clerk(level, e.getKey()), e.getValue(), "cancelled");
            return true;
        });
    }

    private static Resident clerk(ServerLevel level, UUID id) {
        return level.getEntity(id) instanceof Resident r ? r : null;
    }

    @SubscribeEvent
    public static void tick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.getGameTime() % 5 != 0) return;
        var trips = TRIPS.get(level);
        if (trips == null || trips.isEmpty()) return;
        trips.entrySet().removeIf(e -> {
            Trip trip = e.getValue();
            Resident guide = clerk(level, e.getKey());
            Town town = at(level, trip.desk);
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(trip.owner);
            String failure = !valid(level, town, guide, player, trip) ? "cancelled"
                    : trip.leading && !stocked(level, town, trip) ? "gone" : null;
            if (failure == null) return false;
            release(level, guide, trip, failure);
            return true;
        });
    }

    static void tell(ServerPlayer player, String key, Object... args) {
        player.displayClientMessage(Component.translatable("msg.bmfstown.desk." + key, args), false);
    }
}
