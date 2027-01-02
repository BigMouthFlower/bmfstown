package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.WorkshopCrafts;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownProduction;
import com.bmf.bmfstown.town.TownSaveData;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

public final class TownProductionNetwork {
    private static final Map<ServerPlayer, PlanningSession> SESSIONS = new WeakHashMap<>();
    /** 通知直开生产页的会话句柄；书桌句柄为递减负整数，不会与之冲突。 */
    public static final int NOTICE_HANDLE = Integer.MIN_VALUE;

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
    private static int revision;
    private static final Map<ServerPlayer,Integer> ORDER_REVISIONS=new WeakHashMap<>();
    static int newOrderRevision(ServerPlayer player) {
        if(++revision<=0)revision=1;
        ORDER_REVISIONS.put(player,revision);
        return revision;
    }
    static boolean consumeOrderRevision(ServerPlayer player,int presented) {
        if(presented<=0 || !Integer.valueOf(presented).equals(ORDER_REVISIONS.get(player)))return false;
        newOrderRevision(player);return true;
    }
    private static final Map<ServerPlayer,ProfessionType> PERSONAL = new WeakHashMap<>();
    private static boolean reassign(net.minecraft.server.level.ServerLevel level,Town town,TownProduction plans,String request){
        String[] fields=request.split("\\|",-1);
        if(fields.length!=3)return false;
        try {
            var order=plans.find(town.id(),UUID.fromString(fields[0]));
            if(order==null || !java.util.Objects.equals(order.assignee(),fields[1].isEmpty()?null:UUID.fromString(fields[1])))return false;
            var role=TownProduction.professionFor(order.product());
            UUID next=fields[2].isEmpty()?null:UUID.fromString(fields[2]);
            if(next!=null && com.bmf.bmfstown.town.TownResidentDirectory.get(level).residents(town.id()).stream()
                    .noneMatch(r->r.id().equals(next) && r.profession()==role))return false;
            if(next!=null && level.getEntity(next)!=null && !(level.getEntity(next) instanceof Resident candidate && candidate.isAlive()
                    && role==candidate.getProfession() && town.id().equals(candidate.getIdentity().townId()) && !candidate.getIdentity().isForeignVisitor())) return false;
            return plans.reassign(town.id(),order.id(),next);
        } catch(IllegalArgumentException malformed){return false;}
    }

    public static Town planningTown(ServerPlayer player,int handle) {
        Town town=bindingTown(player,handle);return town!=null&&town.canManage(player)?town:null;
    }

    static Town bindingTown(ServerPlayer player, int handle) {
        PlanningSession session = SESSIONS.get(player);
        if (PERSONAL.containsKey(player) || session == null || session.handle() != handle) return null;
        if (handle == NOTICE_HANDLE) {
            // 通知直达只证明管理权限与同维度，不要求书桌、职员在旁或手持手册。
            Town town = TownSaveData.get(player.serverLevel()).findTown(session.town());
            return town != null && town.dimension().equals(player.serverLevel().dimension().location().toString())
                    && town.canManage(player) ? town : null;
        }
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
        SESSIONS.put(p,session); PERSONAL.remove(p);newOrderRevision(p);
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
            boolean notice = message.entity() == NOTICE_HANDLE;
            boolean opening = message.action().equals("open") || message.action().equals("openNotice");
            boolean toggling = message.action().equals("toggle");
            boolean desk = message.entity() < 0 && !notice;
            BookkeepingDesk.Access access = desk ? BookkeepingDesk.resolve(player, message.entity()) : null;
            Resident resident = desk || notice ? null : player.serverLevel().getEntity(message.entity()) instanceof Resident r ? r : null;
            if (desk ? access == null || toggling : notice ? toggling : resident == null || !resident.isAlive()) {
                reject(player, message, "unavailable");
                return;
            }
            Town town = desk ? access.town() : notice ? noticeTown(player, message) : resident.boundTown();
            if (town == null) {
                reject(player, message, "unavailable");
                return;
            }
            if (!player.isAlive() || player.isSpectator() || !town.canManage(player)) {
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
            boolean personal=!desk && !notice && TownProduction.livelihood(resident.getProfession()) && town.id().equals(resident.getIdentity().townId())
                    && !resident.getIdentity().isForeignVisitor();
            // A handbook opened through a real ResidentMenu may legitimately be remote.
            // A local packet cannot invent that route: canReadLedger checks the actual
            // menu owner, same live loaded entity and handbook management permission.
            if(!desk && !notice && !personal && opening && player.distanceToSqr(resident)>64){
                reject(player,message,"approach");return;
            }
            if (personal && ((!opening && player.containerMenu!=player.inventoryMenu)
                    || !java.util.Set.of("open","read","add","cancel","revise").contains(message.action())
                    || (opening && !(player.containerMenu instanceof com.bmf.bmfstown.menu.ResidentMenu menu && menu.canReadLedger(player,resident) && menu.getCarried().isEmpty())))) {
                reject(player,message,"permission");return;
            }
            if (!desk && !notice && !personal && resident.getIdentity().profession() != ProfessionType.BOOKKEEPER) {
                reject(player, message, "unavailable");
                return;
            }
            if (opening) {
                beginPlanning(player,desk ? access.clerkId() : notice ? null : resident.getUUID(),town,message.entity());
                if (personal) PERSONAL.put(player,resident.getProfession());
            } else {
                PlanningSession session = SESSIONS.get(player);
                if ((personal ? PERSONAL.get(player)!=resident.getProfession() : PERSONAL.containsKey(player)) || session == null || session.handle() != message.entity() || (desk
                        ? !session.bookkeeper().equals(access.clerkId()) || !session.town().equals(town.id())
                        : notice ? !session.town().equals(town.id())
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
            if (!desk && !personal && !notice) plans.reportBookkeeper(townId, level.getGameTime());
            List<String> products = switch (message.action()) {
                case "open", "openNotice", "add", "rule", "supplyPreview", "supply" -> personal ||
                        ((message.action().equals("add")||message.action().equals("rule")) && TownProduction.professionFor(message.key())!=ProfessionType.WORKER) ? List.of() : WorkshopCrafts.catalog(level.getServer().getRecipeManager(), level.registryAccess()).stream()
                    .map(craft -> WorkshopCrafts.keyOf(craft.result())).distinct().toList();
                default -> List.of();
            };
            CompoundTag data = new CompoundTag();
            if (personal) data.putString("PersonalRole",resident.getProfession().getSerializedName());
            boolean catalogRead=opening || message.action().equals("add") || message.action().equals("rule");
            var farm=catalogRead && (opening||TownProduction.professionFor(message.key())==ProfessionType.FARMER) && (!personal||resident.getProfession()==ProfessionType.FARMER)?com.bmf.bmfstown.town.FarmProducts.catalog(level,town):List.<String>of();
            var cook=catalogRead && (opening||TownProduction.professionFor(message.key())==ProfessionType.CHEF) && (!personal||resident.getProfession()==ProfessionType.CHEF)?com.bmf.bmfstown.town.ChefProducts.catalog(level,town):List.<String>of();
            boolean validProduct = switch (message.action()) {
                case "add", "rule" -> (!personal || TownProduction.professionFor(message.key())==resident.getProfession()) && switch (TownProduction.professionFor(message.key())) {
                    case FARMER -> farm.contains(message.key());
                    case CHEF -> cook.contains(message.key());
                    case ALCHEMIST -> com.bmf.bmfstown.alchemy.AlchemyCatalog.canOrder(level, townId, message.key());
                    case FIREWORKSMAN -> com.bmf.bmfstown.fireworks.FireworksCatalog.parse(message.key()) != null;
                    default -> products.contains(message.key());
                };
                default -> false;
            };
            boolean applied = switch (message.action()) {
                case "open", "openNotice", "read" -> true;
                case "supplyPreview", "supply" -> ArmorySupply.process(level,town,plans,products,
                        message.action().equals("supply"),message.key(),data);
                case "add" -> {
                    if(TownProduction.livelihood(TownProduction.professionFor(message.key())) && !consumeOrderRevision(player,message.minimum()))yield false;
                    var order = validProduct ? (personal ? plans.addAssigned(townId,message.key(),message.count(),resident.getUUID()) : plans.add(townId, message.key(), message.count(), false)) : null;
                    if (order != null) {
                        data.putUUID("SavedOrder", order.id());
                    }
                    yield order != null;
                }
                case "rule" -> validProduct
                        && plans.setRule(townId, message.key(), message.minimum(), message.count());
                case "revise" -> {
                    try { var id=UUID.fromString(message.key());var order=plans.find(townId,id);
                        yield order!=null && (!personal || resident.getUUID().equals(order.assignee())) && plans.revise(townId,id,message.minimum(),message.count());
                    }catch(IllegalArgumentException ex){yield false;}
                }
                case "reassign" -> !personal && reassign(level,town,plans,message.key());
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
                        var target=plans.find(townId,UUID.fromString(message.key()));
                        yield target!=null && (!personal || resident.getUUID().equals(target.assignee())) && plans.cancel(townId,target.id());
                    } catch (IllegalArgumentException exception) {
                        yield false;
                    }
                }
                default -> false;
            };
            data.putInt("OrderRevision",ORDER_REVISIONS.getOrDefault(player,0));
            data.putString("Town", town.name());
            data.putUUID("TownId", townId);
            data.putBoolean("Rejected", !applied);
            data.putString("Reply", message.action());
            data.putString("Product", notice && opening ? noticeToken(message.key()) : message.key());
            if (notice && opening) {
                UUID savedOrder = noticeOrder(message.key());
                if (savedOrder != null) data.putUUID("SavedOrder", savedOrder);
            }
            if (opening) {
                ListTag catalog = new ListTag();
                java.util.stream.Stream.of(personal?List.<String>of():products,farm,cook).flatMap(List::stream).forEach(product -> catalog.add(net.minecraft.nbt.StringTag.valueOf(product)));
                data.put("Catalog", catalog);
            }
            ListTag entries = new ListTag();
            var workforce = new java.util.HashSet<ProfessionType>();
            var unloadedRoles = java.util.EnumSet.noneOf(ProfessionType.class);
            var names=new java.util.HashMap<UUID,String>();
            var assignees=new ListTag();
            var loadedStaff = new java.util.HashSet<UUID>();
            var rosterRoles = new java.util.HashMap<UUID,ProfessionType>();
            for (var member : com.bmf.bmfstown.town.TownResidentDirectory.get(level).residents(townId)) {
                names.put(member.id(),member.name());
                var entity = level.getEntity(member.id());
                boolean loadedHere=entity instanceof Resident r && r.isAlive() && townId.equals(r.getIdentity().townId()) && !r.getIdentity().isForeignVisitor();
                if(entity==null || loadedHere) {
                    var effectiveRole=loadedHere ? ((Resident)entity).getProfession() : member.profession();
                    rosterRoles.put(member.id(),effectiveRole);
                    if(loadedHere) loadedStaff.add(member.id());
                    if(!personal && TownProduction.livelihood(effectiveRole)){
                        var tag=new CompoundTag();tag.putUUID("Id",member.id());tag.putString("Role",effectiveRole.getSerializedName());tag.putString("Name",member.name());
                        assignees.add(tag);
                    }
                }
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
                } else if (TownProduction.livelihood(role) || worker.getJobState().takesTownOrders() && worker.getJobState().workerEnabled())
                    workforce.add(role);
            }
            if(!personal)data.put("Assignees",assignees);
            var shortages = new java.util.HashMap<String, String>();
            for (var entry : plans.entries(townId)) {
                if(personal&&!resident.getUUID().equals(plans.find(townId,entry.id()).assignee()))continue;
                CompoundTag tag = new CompoundTag();
                tag.putUUID("Id", entry.id());
                UUID assigned=plans.find(townId,entry.id()).assignee();
                if(assigned!=null){tag.putUUID("Assignee",assigned);tag.putString("AssigneeName",names.getOrDefault(assigned,assigned.toString()));}
                tag.putString("Product", entry.product());
                tag.putInt("Target", entry.target());
                tag.putInt("Delivered", entry.delivered());
                tag.putInt("InFlight", entry.inFlight());
                tag.putString("Status", entry.status());
                var reason = com.bmf.bmfstown.entity.WorkReasons.order(level, townId, entry);
                if ("waiting".equals(entry.status())) {
                    var role = TownProduction.professionFor(entry.product());
                    if (assigned!=null && rosterRoles.get(assigned)!=role) reason=Component.translatable("gui.bmfstown.production.assignee_missing");
                    else if(assigned!=null && !loadedStaff.contains(assigned)) reason=Component.translatable("gui.bmfstown.production.assignee_away");
                    else if (!workforce.contains(role)) reason = unavailableWorkforce(role, unloadedRoles);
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
            for (var rule : personal?List.<TownProduction.Rule>of():plans.rules(townId)) {
                CompoundTag tag = new CompoundTag();
                tag.putString("Product", rule.product());
                if (shortages.containsKey(rule.product())) tag.putString("Reason", shortages.get(rule.product()));
                tag.putInt("Minimum", rule.minimum());
                tag.putInt("Target", rule.target());
                tag.putInt("Stock", plans.lastStock(townId, rule.product()));
                rules.add(tag);
            }
            if(!personal) com.bmf.bmfstown.book.BindingOrders.appendPlan(level, town, entries, rules);
            if(!personal) com.bmf.bmfstown.book.ScholarPlans.append(level, townId, entries, rules);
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
            player.connection.send(new Snapshot(message.entity(), opening, data));
        });
    }

    /** "token|townId|orderId" 中的回显令牌；打开握手按它匹配首个回复。 */
    private static String noticeToken(String key) {
        int split = key.indexOf('|');
        return split < 0 ? key : key.substring(0, split);
    }

    @Nullable
    private static UUID noticeOrder(String key) {
        String[] fields = key.split("\\|", -1);
        if (fields.length != 3) return null;
        try {
            UUID.fromString(fields[1]);
            return UUID.fromString(fields[2]);
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }

    /** 通知订单直达：从请求中重验城镇、同维度、管理权限与订单仍存在；后续操作仍走会话校验。 */
    @Nullable
    private static Town noticeTown(ServerPlayer player, Request message) {
        if (!message.action().equals("openNotice")) return bindingTown(player, message.entity());
        String[] fields = message.key().split("\\|", -1);
        if (fields.length != 3) return null;
        UUID townId, orderId;
        try {
            townId = UUID.fromString(fields[1]);
            orderId = UUID.fromString(fields[2]);
        } catch (IllegalArgumentException malformed) {
            return null;
        }
        ServerLevel level = player.serverLevel();
        Town town = TownSaveData.get(level).findTown(townId);
        if (town == null || !town.dimension().equals(level.dimension().location().toString())) return null;
        return TownProduction.get(level).find(townId, orderId) == null ? null : town;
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
        if (message.action().equals("toggle")) {
            player.displayClientMessage(Component.translatable("gui.bmfstown.production." + reason), true);
            return;
        }
        if(message.action().equals("open") || message.action().equals("openNotice")){
            var denied=new CompoundTag();
            denied.putString("Product",message.action().equals("openNotice") ? noticeToken(message.key()) : message.key());
            denied.putString("Error",reason);
            denied.putBoolean("Rejected",true);
            player.connection.send(new Snapshot(message.entity(),true,denied));return;
        }
        CompoundTag data = new CompoundTag();
        data.putString("Reply", message.action());
        data.putString("Error", reason);
        if (message.action().equals("openSmith")) data.putString("Request",message.key());
        player.connection.send(new Snapshot(message.entity(), false, data));
    }
}
