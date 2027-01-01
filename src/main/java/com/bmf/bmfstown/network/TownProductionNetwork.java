package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.WorkshopCrafts;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownProduction;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

public final class TownProductionNetwork {
    private static final Map<ServerPlayer, PlanningSession> SESSIONS = new WeakHashMap<>();

    record PlanningSession(UUID bookkeeper, UUID town, BlockPos openedAt, int handle) {
        PlanningSession(UUID bookkeeper, UUID town, BlockPos openedAt) {
            this(bookkeeper, town, openedAt, 0);
        }

        boolean allows(ServerPlayer player, Resident resident, Town currentTown) {
            return bookkeeper.equals(resident.getUUID()) && town.equals(currentTown.id())
                    && openedAt.closerToCenterThan(player.position(), 8);
        }
    }

    private TownProductionNetwork() {}

    static Town bindingTown(ServerPlayer player, int handle) {
        PlanningSession session = SESSIONS.get(player);
        if (session == null || session.handle() != handle) return null;
        if (handle < 0) {
            var access = BookkeepingDesk.resolve(player, handle);
            return access != null && session.bookkeeper().equals(access.clerkId())
                    && session.town().equals(access.town().id()) ? access.town() : null;
        }
        if (!(player.serverLevel().getEntity(handle) instanceof Resident clerk)
                || !clerk.isAlive() || clerk.getProfession() != ProfessionType.BOOKKEEPER) return null;
        Town town = clerk.boundTown();
        return town != null && town.id().equals(clerk.getIdentity().townId())
                && session.allows(player, clerk, town) ? town : null;
    }

    static PlanningSession beginPlanning(ServerPlayer p, UUID clerk, Town town, int handle) {
        var session = new PlanningSession(clerk,town.id(),p.blockPosition(),handle);
        SESSIONS.put(p,session);
        return session;
    }

    static Town smithTown(ServerPlayer p, PlanningSession ticket) {
        if (ticket == null || SESSIONS.get(p) != ticket || !p.isAlive() || p.isSpectator()
                || p.isRemoved() || p.containerMenu != p.inventoryMenu) return null;
        Town town = bindingTown(p, ticket.handle());
        return town != null && ticket.town().equals(town.id()) && town.canManage(p)
                && town.dimension().equals(p.serverLevel().dimension().location().toString()) ? town : null;
    }

    public record Request(int entity, String action, String key, int count, int minimum) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "production_request"));
        static final StreamCodec<ByteBuf, Request> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Request::entity, ByteBufCodecs.stringUtf8(16), Request::action,
                ByteBufCodecs.stringUtf8(2048), Request::key, ByteBufCodecs.VAR_INT, Request::count,
                ByteBufCodecs.VAR_INT, Request::minimum, Request::new);

        @Override public Type<Request> type() { return TYPE; }
    }

    public record Snapshot(int entity, boolean open, CompoundTag data) implements CustomPacketPayload {
        public static final Type<Snapshot> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "production_snapshot"));
        static final StreamCodec<ByteBuf, Snapshot> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Snapshot::entity, ByteBufCodecs.BOOL, Snapshot::open,
                ByteBufCodecs.COMPOUND_TAG, Snapshot::data, Snapshot::new);

        @Override public Type<Snapshot> type() { return TYPE; }
    }

    static void register(PayloadRegistrar registrar) {
        registrar.playToServer(Request.TYPE, Request.CODEC, TownProductionNetwork::handle);
        registrar.playToClient(Snapshot.TYPE, Snapshot.CODEC, (snapshot, context) ->
                context.enqueueWork(() -> com.bmf.bmfstown.client.TownProductionScreen.receive(snapshot)));
    }

    private static void handle(Request message, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            boolean opening = message.action().equals("open");
            boolean toggling = message.action().equals("toggle");
            boolean desk = message.entity() < 0;
            BookkeepingDesk.Access access = desk ? BookkeepingDesk.resolve(player, message.entity()) : null;
            Resident resident = desk ? null : player.serverLevel().getEntity(message.entity()) instanceof Resident r ? r : null;
            if (desk ? access == null || toggling : resident == null || !resident.isAlive()) {
                reject(player, message, "unavailable");
                return;
            }
            Town town = desk ? access.town() : resident.boundTown();
            if (town == null || (!desk && opening && player.distanceToSqr(resident) > 64)) {
                reject(player, message, "unavailable");
                return;
            }
            if (!town.canManage(player)) {
                reject(player, message, "permission");
                return;
            }
            if (toggling) {
                if (!setOrderSource(player,resident,town,message.key())) reject(player,message,"unavailable");
                else player.displayClientMessage(Component.translatable(resident.getJobState().takesTownOrders() ?
                        "gui.bmfstown.production.town_mode" : "gui.bmfstown.production.personal_mode"), true);
                return;
            }
            // Common desk/handbook/NPC handles are revalidated by the originating authority above.
            // The legacy entity route still requires its own open planning view.
            if (!desk && resident.getIdentity().profession() != ProfessionType.BOOKKEEPER) {
                reject(player, message, "unavailable");
                return;
            }
            if (opening) {
                beginPlanning(player,desk ? access.clerkId() : resident.getUUID(),town,message.entity());
            } else {
                PlanningSession session = SESSIONS.get(player);
                if (session == null || session.handle() != message.entity() || (desk
                        ? !session.bookkeeper().equals(access.clerkId()) || !session.town().equals(town.id())
                        : !session.allows(player, resident, town))) {
                    reject(player, message, "unavailable");
                    return;
                }
            }
            if ("openSmith".equals(message.action())) {
                UUID request;
                try { request = UUID.fromString(message.key()); }
                catch (IllegalArgumentException malformed) { reject(player, message, "unavailable"); return; }
                var ticket = SESSIONS.get(player);
                if (smithTown(player, ticket) == null) reject(player, message, "permission");
                else if (!SmithOrderNetwork.openPlanning(player, ticket, request))
                    reject(player, message, "smith_unavailable");
                return;
            }
            var level = player.serverLevel();
            var plans = TownProduction.get(level);
            UUID townId = town.id();
            // A remote configuration change is not an AI work heartbeat for an unloaded resident.
            if (!desk) plans.reportBookkeeper(townId, level.getGameTime());
            List<String> products = switch (message.action()) {
                case "open", "add", "rule", "supplyPreview", "supply" -> WorkshopCrafts.catalog(level.getServer().getRecipeManager(), level.registryAccess()).stream()
                    .map(craft -> WorkshopCrafts.keyOf(craft.result())).distinct().toList();
                default -> List.of();
            };
            CompoundTag data = new CompoundTag();
            boolean validProduct = switch (message.action()) {
                case "add", "rule" -> switch (TownProduction.professionFor(message.key())) {
                    case ALCHEMIST -> com.bmf.bmfstown.alchemy.AlchemyCatalog.canOrder(level, townId, message.key());
                    case FIREWORKSMAN -> com.bmf.bmfstown.fireworks.FireworksCatalog.parse(message.key()) != null;
                    default -> products.contains(message.key());
                };
                default -> false;
            };
            boolean applied = switch (message.action()) {
                case "open", "read" -> true;
                case "supplyPreview", "supply" -> ArmorySupply.process(level,town,plans,products,
                        message.action().equals("supply"),message.key(),data);
                case "add" -> {
                    var order = validProduct ? plans.add(townId, message.key(), message.count(), false) : null;
                    if (order != null) {
                        data.putUUID("SavedOrder", order.id());
                    }
                    yield order != null;
                }
                case "rule" -> validProduct
                        && plans.setRule(townId, message.key(), message.minimum(), message.count());
                case "cancelBinding" -> {
                    CompoundTag cancel = new CompoundTag();
                    if (com.bmf.bmfstown.book.ScholarPlans.cancel(level, townId, message.key())) yield true;
                    cancel.putString("Action", "cancel");
                    cancel.putString("Key", message.key());
                    yield "ok".equals(com.bmf.bmfstown.book.BindingOrders.act(player, town, null, cancel));
                }
                case "unrule" -> {
                    plans.removeRule(townId, message.key());
                    yield true;
                }
                case "cancel" -> {
                    try {
                        yield plans.cancel(townId, UUID.fromString(message.key()));
                    } catch (IllegalArgumentException exception) {
                        yield false;
                    }
                }
                default -> false;
            };
            data.putString("Town", town.name());
            data.putUUID("TownId", townId);
            data.putBoolean("Rejected", !applied);
            data.putString("Reply", message.action());
            data.putString("Product", message.key());
            if (message.action().equals("open")) {
                ListTag catalog = new ListTag();
                products.forEach(product -> catalog.add(net.minecraft.nbt.StringTag.valueOf(product)));
                data.put("Catalog", catalog);
            }
            ListTag entries = new ListTag();
            var workforce = new java.util.HashSet<ProfessionType>();
            var unloadedRoles = java.util.EnumSet.noneOf(ProfessionType.class);
            for (var member : com.bmf.bmfstown.town.TownResidentDirectory.get(level).residents(townId)) {
                var entity = level.getEntity(member.id());
                if (entity == null) {
                    unloadedRoles.add(member.profession());
                    continue;
                }
                if (!(entity instanceof Resident worker) || !worker.isAlive()
                        || !townId.equals(worker.getIdentity().townId()) || worker.getIdentity().isForeignVisitor()) continue;
                var role = worker.getProfession();
                if (role == ProfessionType.SCHOLAR) {
                    var mode = worker.getWorkMode();
                    if (mode == com.bmf.bmfstown.entity.WorkMode.WRITE || mode == com.bmf.bmfstown.entity.WorkMode.COPY)
                        workforce.add(role);
                } else if (worker.getJobState().takesTownOrders() && worker.getJobState().workerEnabled())
                    workforce.add(role);
            }
            var shortages = new java.util.HashMap<String, String>();
            for (var entry : plans.entries(townId)) {
                CompoundTag tag = new CompoundTag();
                tag.putUUID("Id", entry.id());
                tag.putString("Product", entry.product());
                tag.putInt("Target", entry.target());
                tag.putInt("Delivered", entry.delivered());
                tag.putInt("InFlight", entry.inFlight());
                tag.putString("Status", entry.status());
                var reason = com.bmf.bmfstown.entity.WorkReasons.order(level, townId, entry);
                if ("waiting".equals(entry.status())) {
                    var role = TownProduction.professionFor(entry.product());
                    if (!workforce.contains(role)) reason = unavailableWorkforce(role, unloadedRoles);
                }
                if (reason != null && !reason.getString().isBlank()) {
                    String description = Component.Serializer.toJson(reason, level.registryAccess());
                    tag.putString("Reason", description);
                    if (entry.automatic()) shortages.put(entry.product(), description);
                }
                tag.putString("Worker", entry.worker());
                tag.putBoolean("Automatic", entry.automatic());
                entries.add(tag);
            }
            data.put("Orders", entries);
            ListTag rules = new ListTag();
            for (var rule : plans.rules(townId)) {
                CompoundTag tag = new CompoundTag();
                tag.putString("Product", rule.product());
                if (shortages.containsKey(rule.product())) tag.putString("Reason", shortages.get(rule.product()));
                tag.putInt("Minimum", rule.minimum());
                tag.putInt("Target", rule.target());
                tag.putInt("Stock", plans.lastStock(townId, rule.product()));
                rules.add(tag);
            }
            com.bmf.bmfstown.book.BindingOrders.appendPlan(level, town, entries, rules);
            com.bmf.bmfstown.book.ScholarPlans.append(level, townId, entries, rules);
            if (!workforce.contains(ProfessionType.SCHOLAR)) {
                String missing = Component.Serializer.toJson(unavailableWorkforce(ProfessionType.SCHOLAR, unloadedRoles), level.registryAccess());
                for (var list : java.util.List.of(entries, rules)) {
                    for (int i = 0; i < list.size(); i++) {
                        CompoundTag row = list.getCompound(i);
                        if (row.getBoolean("NeedsWorker") && !row.getBoolean("Satisfied")) row.putString("Reason", missing);
                    }
                }
            }
            data.put("Rules", rules);
            player.connection.send(new Snapshot(message.entity(), message.action().equals("open"), data));
        });
    }

    private static Component unavailableWorkforce(ProfessionType role, java.util.Set<ProfessionType> unloaded) {
        return unloaded.contains(role) ? com.bmf.bmfstown.entity.WorkReasons.reason("worker_unknown", role.displayName())
                : com.bmf.bmfstown.book.ScholarPlans.message("noWorker", role.displayName());
    }

    /** Loaded producer and current management authority, whether accessed locally or through the handbook. */
    static boolean setOrderSource(ServerPlayer player,Resident resident,Town town,String source) {
        if(resident==null || !resident.isAlive() || resident.isRemoved() || resident.level()!=player.serverLevel()
                || town==null || !town.id().equals(resident.getIdentity().townId()) || !town.canManage(player)
                || !TownProduction.isProducer(resident.getIdentity().profession())) return false;
        var job=resident.getJobState();
        boolean next;
        switch(source){
            case "personal" -> next=false;
            case "town" -> next=true;
            case "" -> next=!job.takesTownOrders(); // older clients
            default -> {return false;}
        }
        if(next!=job.takesTownOrders()){job.setTakesTownOrders(next);resident.syncClient();}
        return true;
    }

    private static void reject(ServerPlayer player, Request message, String reason) {
        if (message.action().equals("open") || message.action().equals("toggle")) {
            player.displayClientMessage(Component.translatable("gui.bmfstown.production." + reason), true);
            return;
        }
        CompoundTag data = new CompoundTag();
        data.putString("Reply", message.action());
        data.putString("Error", reason);
        if (message.action().equals("openSmith")) data.putString("Request",message.key());
        player.connection.send(new Snapshot(message.entity(), false, data));
    }
}
