package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.block.ModBlocks;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.WorkshopCrafts;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownCensusManager;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.town.TownResidentDirectory;
import com.bmf.bmfstown.menu.ResidentMenu;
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

    /** Request a town management view, or a child of the resident container that the server opened. */
    public record Route(String town, int entity, String token) implements CustomPacketPayload {
        static final Type<Route> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID,"desk_route"));
        static final StreamCodec<ByteBuf,Route> CODEC = StreamCodec.composite(ByteBufCodecs.stringUtf8(36),Route::town,
                ByteBufCodecs.VAR_INT,Route::entity,ByteBufCodecs.stringUtf8(36),Route::token,Route::new);
        @Override public Type<Route> type(){return TYPE;}
    }

    public record Ready(int handle,String town,String name,String token) implements CustomPacketPayload {
        static final Type<Ready> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID,"desk_ready"));
        static final StreamCodec<ByteBuf,Ready> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT,Ready::handle,
                ByteBufCodecs.STRING_UTF8,Ready::town,ByteBufCodecs.STRING_UTF8,Ready::name,
                ByteBufCodecs.stringUtf8(36),Ready::token,Ready::new);
        @Override public Type<Ready> type(){return TYPE;}
    }

    static void register(PayloadRegistrar registrar) {
        HousingNetwork.register(registrar);
        registrar.playToServer(Route.TYPE,Route.CODEC,(message,ctx)->ctx.enqueueWork(()->{
            if(ctx.player() instanceof ServerPlayer player) route(player,message);
        }));
        registrar.playToClient(Ready.TYPE,Ready.CODEC,(message,ctx)->ctx.enqueueWork(()->
                com.bmf.bmfstown.client.BookkeepingDeskScreen.ready(message)));
        registrar.playToClient(Open.TYPE, Open.CODEC, (message, ctx) ->
                ctx.enqueueWork(() -> com.bmf.bmfstown.client.BookkeepingDeskScreen.open(message)));
    }

    public enum Origin { BLOCK, RESIDENT, HANDBOOK }
    record Session(int handle, ResourceLocation dimension, BlockPos pos, UUID town, UUID clerk, Origin origin) {}
    public record Access(Town town, Resident clerk, BlockPos pos, UUID clerkId, int tier, String name, Origin origin) {}

    private static final Map<ServerPlayer, Session> VIEWS = new WeakHashMap<>();
    private static final Map<ServerLevel, Map<UUID, Trip>> TRIPS = new WeakHashMap<>();
    private static int serial;

    private static boolean permitted(ServerPlayer player, Town town) {
        return player.isAlive() && !player.isRemoved() && !player.isSpectator()
                && town.isMember(player.getUUID());
    }

    private static Town at(ServerLevel level, BlockPos pos) {
        if (!level.hasChunkAt(pos) || !level.getBlockState(pos).is(ModBlocks.BOOKKEEPING_DESK.get())) return null;
        return TownSaveData.get(level).townAt(level, pos);
    }

    private static boolean staff(Resident r, Town town) {
        return r.isAlive() && !r.isRemoved() && !r.getIdentity().isForeignVisitor()
                && town.id().equals(r.getIdentity().townId()) && r.getIdentity().profession() == ProfessionType.BOOKKEEPER
                && !r.getIdentity().isWanderer();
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
        return issue(player,town,pos,Origin.BLOCK,closest(level,town,pos,false));
    }

    private static Session issue(ServerPlayer player,Town town,BlockPos pos,Origin origin,Resident live) {
        var level=player.serverLevel();
        if(!permitted(player,town) || !level.dimension().location().toString().equals(town.dimension())) {tell(player,"denied");return null;}
        var directory=TownResidentDirectory.get(level);
        if(live!=null) {
            if(!staff(live,town)){tell(player,"absent");return null;}
            TownResidentDirectory.observe(live);
        }
        var card=live==null?directory.firstClerk(town.id()):directory.clerk(town.id(),live.getUUID());
        if(card==null){tell(player,"absent");return null;}
        if(serial==Integer.MIN_VALUE)serial=0;
        var session=new Session(--serial,level.dimension().location(),pos.immutable(),town.id(),card.id(),origin);
        VIEWS.put(player,session);
        return session;
    }

    static void route(ServerPlayer player,Route req) {
        if(req.token().isEmpty() || !player.containerMenu.getCarried().isEmpty())return;
        var session=req.entity()>=0?residentView(player,req.entity()):handbookView(player,req.town());
        var access=session==null?null:resolve(player,session.handle());
        if(access!=null)player.connection.send(new Ready(session.handle(),access.town().name(),access.name(),req.token()));
    }

    static Session residentView(ServerPlayer player,int entity){
        if(!(player.containerMenu instanceof ResidentMenu menu) || !menu.stillValid(player)
                || menu.getResident()==null || menu.getResident().getId()!=entity){tell(player,"expired");return null;}
        var clerk=menu.getResident();
        var id=clerk.getIdentity().townId();
        var town=id==null?null:TownSaveData.get(player.serverLevel()).findTown(id);
        if(town==null){tell(player,"outside");return null;}
        return issue(player,town,player.blockPosition(),Origin.RESIDENT,clerk);
    }

    static Session handbookView(ServerPlayer player,String key){
        if(player.containerMenu!=player.inventoryMenu || !player.isHolding(com.bmf.bmfstown.ModItems.TOWN_HANDBOOK.get())){
            tell(player,"expired");return null;
        }
        Town town;
        try {town=TownSaveData.get(player.serverLevel()).findTown(UUID.fromString(key));}
        catch(IllegalArgumentException invalid){return null;}
        if(town==null){tell(player,"outside");return null;}
        return issue(player,town,player.blockPosition(),Origin.HANDBOOK,null);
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
                access.name()));
    }

    public static Access resolve(ServerPlayer player, int handle) {
        return resolve(player,handle,false);
    }

    static Access resolve(ServerPlayer player,int handle,boolean selectingPost) {
        Session view=VIEWS.get(player);
        ServerLevel level=player.serverLevel();
        if(view==null || view.handle()!=handle || !view.dimension().equals(level.dimension().location()))return null;
        Town town=TownSaveData.get(level).findTown(view.town());
        if(town==null || !permitted(player,town))return null;
        if(view.origin()==Origin.BLOCK) {
            if(!selectingPost && !view.pos().closerToCenterThan(player.position(),8))return null;
            // A previously validated desk can unload while selecting a post. Destruction invalidates
            // the handle synchronously; no tickets or forced loads are issued for validation.
            if(!selectingPost || level.hasChunkAt(view.pos())) {
                var actual=at(level,view.pos());
                if(actual==null || !town.id().equals(actual.id()))return null;
            }
        }
        var entity=level.getEntity(view.clerk());
        Resident live=entity instanceof Resident r?r:null;
        if(entity!=null && (live==null || !staff(live,town)))return null;
        var card=TownResidentDirectory.get(level).clerk(town.id(),view.clerk());
        if(card==null)return null;
        var name=live!=null?live.getName().getString():card.name();
        if(name.isEmpty())name=Component.translatable("profession.bmfstown.bookkeeper").getString();
        int tier=live!=null?live.getGrowth().skillTier(com.bmf.bmfstown.entity.profile.SkillType.BOOKKEEPING):card.tier();
        return new Access(town,live,view.pos(),view.clerk(),tier,name,view.origin());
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
        TownCensusManager.request(player.serverLevel(), access.town(), access.clerkId(), player, token, handle);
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
        if(access.origin()!=Origin.BLOCK){
            Resident guide=access.clerk();
            if(guide==null || reserved(guide)){tell(player,"busy");return;}
            Item item=WorkshopCrafts.BuiltInItemKey.item(key);
            BlockPos target=item==Items.AIR?null:TownCensusManager.find(level,access.town(),player.blockPosition(),item);
            if(target==null){tell(player,"gone");return;}
            guide.setBookkeeperFindTarget(target);
            guide.wakeUpForErrand();
            player.displayClientMessage(Component.translatable("msg.bmfstown.bookkeeper.leading",
                    guide.getName(),item.getDefaultInstance().getHoverName()),false);
            return;
        }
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
        VIEWS.entrySet().removeIf(e -> e.getKey().serverLevel() == level && e.getValue().origin()==Origin.BLOCK && e.getValue().pos().equals(pos));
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
        if(level.getGameTime()%40==0)HousingNetwork.expireInvalid(level);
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
