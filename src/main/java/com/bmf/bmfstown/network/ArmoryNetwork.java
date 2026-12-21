package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.EquipmentRepairGoal;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.town.ArmoryOrders;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownResidentDirectory;
import com.bmf.bmfstown.town.WorkshopInventory;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import javax.annotation.Nullable;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

/** Server authority for the bookkeeper's town equipment management view. */
public final class ArmoryNetwork {
    private static final int MAX_RESIDENTS = 64;
    private static final Set<String> ACTIONS = Set.of("open", "read", "save", "clear", "repair", "profileCreate", "profileUpdate", "profileCopy", "profileDelete", "profileApply");
    private static final Map<ServerPlayer, Session> SESSIONS = new WeakHashMap<>();

    private ArmoryNetwork() {}

    record Session(UUID bookkeeper, UUID town, BlockPos openedAt, int entity) {
        boolean allows(ServerPlayer player, Resident resident, Town currentTown) {
            return bookkeeper.equals(resident.getUUID()) && town.equals(currentTown.id())
                    && openedAt.closerToCenterThan(player.position(), 8);
        }
    }

    public record Request(int entity, String action, CompoundTag data) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "armory_request"));
        static final StreamCodec<ByteBuf, Request> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Request::entity,
                ByteBufCodecs.stringUtf8(16), Request::action,
                ByteBufCodecs.COMPOUND_TAG, Request::data,
                Request::new);

        @Override
        public Type<Request> type() {
            return TYPE;
        }
    }

    public record Snapshot(int entity, boolean open, CompoundTag data) implements CustomPacketPayload {
        public static final Type<Snapshot> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "armory_snapshot"));
        static final StreamCodec<ByteBuf, Snapshot> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Snapshot::entity,
                ByteBufCodecs.BOOL, Snapshot::open,
                ByteBufCodecs.COMPOUND_TAG, Snapshot::data,
                Snapshot::new);

        @Override
        public Type<Snapshot> type() {
            return TYPE;
        }
    }

    static void register(PayloadRegistrar registrar) {
        registrar.playToServer(Request.TYPE, Request.CODEC, ArmoryNetwork::handle);
        registrar.playToClient(Snapshot.TYPE, Snapshot.CODEC, (snapshot, context) ->
                context.enqueueWork(() -> com.bmf.bmfstown.client.ArmoryScreen.receive(snapshot)));
    }

    private static void handle(Request message, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player) {
                process(player, message);
            }
        });
    }

    /** Package-private entry point shared with tests. Sends only when a real connection exists. */
    static CompoundTag process(ServerPlayer player, Request message) {
        ServerLevel level = player.serverLevel();
        String action = message.action();
        boolean opening = action.equals("open");
        if (!ACTIONS.contains(action) && !com.bmf.bmfstown.town.GuardSquads.action(action)) {
            return reject(player, message, "unavailable");
        }
        if(message.entity()<0){
            boolean picking="squad_order".equals(action) && "post".equals(message.data().getString("Mode"));
            var access=BookkeepingDesk.resolve(player,message.entity(),picking);
            if(access==null)return reject(player,message,"unavailable");
            var previous=SESSIONS.get(player);
            if(opening){
                var token=message.data().getString("Token");
                if(token.isBlank() || token.length()>64)return reject(player,message,"unavailable");
                SESSIONS.put(player,new Session(access.clerkId(),access.town().id(),access.pos(),message.entity()));
            }else if(previous==null || previous.entity()!=message.entity() || !previous.town().equals(access.town().id())
                    || !previous.bookkeeper().equals(access.clerkId()))return reject(player,message,"unavailable");
            if(picking && access.origin()==BookkeepingDesk.Origin.BLOCK
                    && !access.pos().closerToCenterThan(player.position(),8)){
                // Same one-shot world selection as the resident entry; it never authorizes
                // a general read or a second remote order from a workstation left behind.
                SESSIONS.remove(player);
                return finishPost(player,message,com.bmf.bmfstown.town.GuardSquads.apply(player,access.town(),action,message.data()));
            }
            return transact(player,message,access.town(),access.clerk());
        }
        // Selecting a post is a world interaction: walking to the selected block need not keep
        // the bookkeeper chunk loaded. Consume only this player's previously opened desk session.
        if(action.equals("squad_order") && "post".equals(message.data().getString("Mode"))) {
            Session session=SESSIONS.get(player);
            if(session!=null && session.entity()==message.entity() && (!session.openedAt().closerToCenterThan(player.position(),8)
                    || level.getEntity(session.bookkeeper())==null)) {
                SESSIONS.remove(player);
                Town scoped=com.bmf.bmfstown.town.TownSaveData.get(level).findTown(session.town());
                Entity live=level.getEntity(session.bookkeeper());
                String problem;
                if(scoped==null || !scoped.dimension().equals(level.dimension().location().toString()) || !scoped.isMember(player.getUUID()))problem="permission";
                else if(live!=null && (!(live instanceof Resident desk) || !sameTownResident(level,scoped,desk)
                        || desk.getIdentity().profession()!=ProfessionType.BOOKKEEPER))problem="unavailable";
                else problem=com.bmf.bmfstown.town.GuardSquads.apply(player,scoped,action,message.data());
                return finishPost(player,message,problem);
            }
        }
        Resident resident = level.getEntity(message.entity()) instanceof Resident r ? r : null;
        if (resident == null || !resident.isAlive() || resident.isRemoved()) {
            return reject(player, message, "unavailable");
        }
        Town town = resident.boundTown();
        if (town == null || (opening && player.distanceToSqr(resident) > 64)
                || !town.dimension().equals(level.dimension().location().toString())) {
            return reject(player, message, "unavailable");
        }
        if (!town.isMember(player.getUUID())) {
            return reject(player, message, "permission");
        }
        if (resident.getIdentity().profession() != ProfessionType.BOOKKEEPER
                || resident.getIdentity().isForeignVisitor()
                || !town.id().equals(resident.getIdentity().townId())) {
            return reject(player, message, "unavailable");
        }
        if (opening) {
            String token = message.data().getString("Token");
            if (token.isBlank() || token.length() > 64) {
                return reject(player, message, "unavailable");
            }
            SESSIONS.put(player, new Session(resident.getUUID(), town.id(),
                    player.blockPosition(), message.entity()));
        } else {
            Session session = SESSIONS.get(player);
            if (session == null || session.entity() != message.entity()
                    || !session.allows(player, resident, town)) {
                return reject(player, message, "unavailable");
            }
        }
        return transact(player,message,town,resident);
    }

    private static CompoundTag finishPost(ServerPlayer player,Request message,String problem){
        var result=new CompoundTag();
        result.putString("Reply",message.action());result.putBoolean("SessionEnded",true);
        result.putBoolean("Rejected",problem!=null);
        if(problem!=null)result.putString("Error",problem);
        if(player.connection!=null)player.connection.send(new Snapshot(message.entity(),false,result));
        return result;
    }

    private static CompoundTag transact(ServerPlayer player,Request message,Town town,@Nullable Resident resident){
        var level=player.serverLevel();
        var action=message.action();
        boolean opening=action.equals("open");
        ArmoryOrders orders = ArmoryOrders.get(level);
        if(resident!=null)orders.pruneResident(resident);
        String error = null;
        switch (action) {
            case "open", "read" -> { }
            case "save" -> error = applySave(level, town, orders, message.data());
            case "clear" -> error = applyClear(level, town, orders, message.data());
            case "repair" -> error = applyRepair(level, town, orders, message.data());
            case "profileCreate", "profileUpdate", "profileCopy", "profileDelete", "profileApply" ->
                    error = profileRequest(level,town,orders,action,message.data());
            default -> error = com.bmf.bmfstown.town.GuardSquads.apply(player,town,action,message.data());
        }
        CompoundTag data = buildSnapshot(level, town, orders);
        data.putString("Reply", action);
        data.putBoolean("Rejected", error != null);
        if (error != null) {
            data.putString("Error", error);
        }
        if (opening) {
            data.putString("Token", message.data().getString("Token"));
        }
        if (player.connection != null) {
            player.connection.send(new Snapshot(message.entity(), opening, data));
        }
        return data;
    }

    @Nullable
    private static String profileRequest(ServerLevel level, Town town, ArmoryOrders orders, String action, CompoundTag data) {
        UUID id=data.hasUUID("Profile")?data.getUUID("Profile"):null;
        var old=id==null ? null : orders.profiles(town.id()).get(id);
        long revision=data.getLong("Revision");
        if(action.equals("profileCreate") && id!=null)return "invalid";
        if(!action.equals("profileCreate") && (old==null || old.revision()!=revision))return "invalid";
        if(action.equals("profileDelete")) {
            if(!orders.deleteProfile(town.id(),id,revision)) return "invalid";
            town.squads().clearPlan(id); com.bmf.bmfstown.town.TownSaveData.get(level).setDirty();
            return null;
        }
        if(action.equals("profileApply")){
            UUID squad=data.hasUUID("Squad")?data.getUUID("Squad"):null;
            Set<UUID> who=new HashSet<>();
            if(squad!=null) {
                if(!town.squads().exists(squad) || !data.contains("SquadRevision",Tag.TAG_LONG)
                        || data.getLong("SquadRevision")!=town.squads().revision()) return "invalid";
                // This server-owned roster persists through chunk unload; never resolve an unloaded UUID by name
                // or load a chunk to authorize it. Recheck live participants against their current identities.
                for(UUID member:town.squads().members(squad)){
                    Entity loaded=level.getEntity(member);
                    if(loaded!=null && (!(loaded instanceof Resident resident) || !sameTownResident(level,town,resident)
                            || resident.getProfession()!=ProfessionType.WARRIOR)) return "unavailable";
                    who.add(member);
                }
            } else {
                ListTag rows=data.getList("Residents",Tag.TAG_COMPOUND);
                if(rows.isEmpty() || rows.size()>MAX_RESIDENTS)return "invalid";
                for(Tag element:rows){
                    var row=(CompoundTag)element;
                    if(!row.hasUUID("Id"))return "invalid";
                    UUID residentId=row.getUUID("Id");
                    if(!knownTownResident(level,town,residentId) || !who.add(residentId))return "unavailable";
                }
            }
            if(!orders.applyProfile(town.id(),id,who))return "invalid";
            if(squad!=null){town.squads().setPlan(squad,id); com.bmf.bmfstown.town.TownSaveData.get(level).setDirty();}
            return null;
        }
        if(!data.contains("Targets",Tag.TAG_COMPOUND))return "invalid";
        var targets=ArmoryOrders.decodeTargets(data.getCompound("Targets"));
        if(targets==null)return "invalid";
        return orders.saveProfile(town.id(),action.equals("profileUpdate")?id:null,revision,data.getString("Name"),targets)==null ? "invalid":null;
    }

    @Nullable
    private static String applySave(ServerLevel level, Town town, ArmoryOrders orders, CompoundTag data) {
        ListTag list = data.getList("Residents", Tag.TAG_COMPOUND);
        if (list.isEmpty() || list.size() > MAX_RESIDENTS) {
            return "invalid";
        }
        Map<UUID, Map<ArmoryOrders.Slot, String>> updates = new LinkedHashMap<>();
        Set<UUID> seen = new HashSet<>();
        for (Tag element : list) {
            CompoundTag row = (CompoundTag) element;
            if (!row.hasUUID("Id")) {
                return "invalid";
            }
            UUID id = row.getUUID("Id");
            if (!seen.add(id)) {
                return "invalid";
            }
            if (!knownTownResident(level,town,id)) {
                return "unavailable";
            }
            // Plans describe desired equipment, not reserved stacks. Only pickup inspects containers.
            if (!row.contains("Targets", Tag.TAG_COMPOUND)) return "invalid";
            Map<ArmoryOrders.Slot, String> targets = ArmoryOrders.decodeTargets(row.getCompound("Targets"));
            if (targets == null) return "invalid";
            updates.put(id, targets);
        }
        return orders.setTargetsBatch(town.id(), updates) ? null : "invalid";
    }

    @Nullable
    private static String applyClear(ServerLevel level, Town town, ArmoryOrders orders, CompoundTag data) {
        ListTag list = data.getList("Residents", Tag.TAG_COMPOUND);
        if (list.isEmpty() || list.size() > MAX_RESIDENTS) {
            return "invalid";
        }
        Map<UUID, Map<ArmoryOrders.Slot, String>> updates = new LinkedHashMap<>();
        Set<UUID> seen = new HashSet<>();
        for (Tag element : list) {
            CompoundTag row = (CompoundTag) element;
            if (!row.hasUUID("Id")) {
                return "invalid";
            }
            UUID id = row.getUUID("Id");
            if (!seen.add(id)) {
                return "invalid";
            }
            if (!knownTownResident(level,town,id)) {
                return "unavailable";
            }
            updates.put(id, Map.of());
        }
        return orders.setTargetsBatch(town.id(), updates) ? null : "invalid";
    }

    @Nullable
    private static String applyRepair(ServerLevel level, Town town, ArmoryOrders orders, CompoundTag data) {
        if (!data.hasUUID("Resident") || !data.contains("Enabled")) {
            return "invalid";
        }
        UUID id = data.getUUID("Resident");
        if (!knownTownResident(level,town,id)) {
            return "unavailable";
        }
        return orders.setRepair(town.id(), id, data.getBoolean("Enabled")) ? null : "invalid";
    }

    /** Validate loaded identities first; an unload is not a departure. The existing
     * authoritative roster only stores resident metadata, never current gear or stock. */
    private static boolean knownTownResident(ServerLevel level,Town town,UUID id){
        var entity=level.getEntity(id);
        if(entity!=null)return entity instanceof Resident resident && sameTownResident(level,town,resident);
        return TownResidentDirectory.get(level).resident(town.id(),id)!=null;
    }

    static boolean sameTownResident(ServerLevel level, Town town, Resident resident) {
        return resident.isAlive() && !resident.isRemoved()
                && !resident.getIdentity().isForeignVisitor() && !resident.getIdentity().isWanderer()
                && town.id().equals(resident.getIdentity().townId())
                && town.dimension().equals(level.dimension().location().toString());
    }

    private static CompoundTag buildSnapshot(ServerLevel level, Town town, ArmoryOrders orders) {
        ArmoryOrders.Stock stock = orders.scanStock(level, town);
        CompoundTag root = new CompoundTag();
        root.putString("Town", town.name());
        root.putUUID("TownId", town.id());
        boolean stockComplete=WorkshopInventory.positions(town).stream().allMatch(level::hasChunkAt);
        root.putBoolean("StockComplete",stockComplete);

        ListTag options = new ListTag();
        for (ArmoryOrders.Slot slot : ArmoryOrders.Slot.values()) {
            CompoundTag slotTag = new CompoundTag();
            slotTag.putString("Slot", slot.key());
            ListTag items = new ListTag();
            stock.counts().entrySet().stream()
                    .sorted(Map.Entry.comparingByKey())
                    .forEach(entry -> {
                        ItemStack sample = itemStack(entry.getKey());
                        if (sample.isEmpty() || ArmoryOrders.slotFor(sample) != slot) {
                            return;
                        }
                        CompoundTag itemTag = new CompoundTag();
                        itemTag.putString("Id", entry.getKey());
                        itemTag.putInt("Count", entry.getValue());
                        items.add(itemTag);
                    });
            slotTag.put("Items", items);
            options.add(slotTag);
        }
        root.put("Options", options);

        Map<UUID,CompoundTag> rows = new LinkedHashMap<>();
        for (var member : TownResidentDirectory.get(level).residents(town.id())) {
            if (level.getEntity(member.id()) != null) continue; // live state wins, including a departed resident
            rows.put(member.id(), residentRow(level,town,orders,stock,stockComplete,member.id(),
                    member.name(),member.profession(),null));
        }
        for (Entity entity : level.getAllEntities()) {
            if (entity instanceof Resident resident && sameTownResident(level,town,resident)) {
                rows.put(resident.getUUID(), residentRow(level,town,orders,stock,stockComplete,resident.getUUID(),
                        resident.getName().getString(),resident.getIdentity().profession(),resident));
            }
        }
        ListTag residents = new ListTag();
        rows.values().stream().sorted(Comparator.comparing((CompoundTag row)->!row.getBoolean("Warrior"))
                .thenComparing(row->row.getString("Name")).thenComparing(row->row.getUUID("Id"))).forEach(residents::add);
        root.put("Residents", residents);
        ListTag plans=new ListTag();
        for(var p:orders.profiles(town.id()).values()){
            var t=new CompoundTag(); t.putUUID("Id",p.id()); t.putString("Name",p.name());
            t.putLong("Revision",p.revision()); t.putInt("Uses",orders.usage(town.id(),p.id()));
            t.put("Targets",ArmoryOrders.encodeTargets(p.targets()));plans.add(t);
        }
        root.put("Profiles",plans);
        com.bmf.bmfstown.town.GuardSquads.snapshot(level,town,root);
        return root;
    }

    private static CompoundTag residentRow(ServerLevel level,Town town,ArmoryOrders orders,ArmoryOrders.Stock stock,
            boolean stockComplete,UUID id,String name,ProfessionType profession,@Nullable Resident resident){
        ArmoryOrders.Setup setup = orders.get(town.id(),id);
        CompoundTag row = new CompoundTag();
        row.putUUID("Id",id);
        UUID profile=orders.profileOf(town.id(),id);
        if(profile!=null)row.putUUID("Profile",profile);
        row.putString("Name",name==null?"":name);
        row.putString("Profession",profession.getSerializedName());
        row.putBoolean("Warrior",profession==ProfessionType.WARRIOR);
        row.putBoolean("Loaded",resident!=null);
        row.putBoolean("Repair",setup!=null && setup.repair());
        var targets=setup==null?new CompoundTag():ArmoryOrders.encodeTargets(setup.targets());
        row.put("Targets",targets);
        row.putInt("Configured",targets.size());
        if(resident==null)return row;

        ListTag slots = new ListTag();
        ListTag missing = new ListTag();
        int matched = 0;
        for (ArmoryOrders.Slot slot : ArmoryOrders.Slot.values()) {
            String target=targets.getString(slot.key());
            ItemStack current=resident.getItemBySlot(slot.equipmentSlot());
            String currentId=current.isEmpty()?"":ArmoryOrders.itemId(current.getItem());
            int count=target.isEmpty()?0:stock.count(target);
            String state;
            if(target.isEmpty()) state="none";
            else if(target.equals(currentId)){state="ok";matched++;}
            else if(ArmoryOrders.carried(resident,slot,target)){state="carried";matched++;}
            else if(ArmoryOrders.preventsArmorChange(current))state="cursed";
            else if(count>0)state="ready";
            else if(!stockComplete)state="unknown_stock";
            else {state="missing";missing.add(StringTag.valueOf(target));}
            CompoundTag slotTag = new CompoundTag();
            slotTag.putString("Slot",slot.key());
            slotTag.putString("Target",target);
            slotTag.putString("Current",currentId);
            slotTag.putString("State",state);
            slotTag.putInt("Stock",count);
            slots.add(slotTag);
        }
        row.put("Slots",slots);
        row.put("Missing",missing);
        row.putInt("Matched",matched);
        Component status=EquipmentRepairGoal.status(resident);
        String json;
        try {
            json=Component.Serializer.toJson(status,level.registryAccess());
        } catch (RuntimeException exception) {
            json=Component.Serializer.toJson(Component.literal(status.getString()),level.registryAccess());
        }
        row.putString("RepairStatusJson",json);
        row.putString("RepairStatus",status.getString());
        return row;
    }

    private static ItemStack itemStack(String itemId) {
        var item = ArmoryOrders.parseItem(itemId);
        return item == null ? ItemStack.EMPTY : new ItemStack(item);
    }

    private static CompoundTag reject(ServerPlayer player, Request message, String reason) {
        CompoundTag data = new CompoundTag();
        data.putString("Reply", message.action());
        data.putString("Error", reason);
        data.putBoolean("Rejected", true);
        if (message.action().equals("open")) {
            if (player.connection != null) {
                player.displayClientMessage(
                        Component.translatable("gui.bmfstown.armory.error." + reason), true);
            }
            return data;
        }
        if (player.connection != null) {
            player.connection.send(new Snapshot(message.entity(), false, data));
        }
        return data;
    }
}
