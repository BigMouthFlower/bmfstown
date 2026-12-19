package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.EquipmentRepairGoal;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.town.ArmoryOrders;
import com.bmf.bmfstown.town.Town;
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
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import javax.annotation.Nullable;
import java.util.ArrayList;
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
    private static final Set<String> ACTIONS = Set.of("open", "read", "save", "clear", "repair");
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
        if (message.entity() < 0 || !ACTIONS.contains(action)) {
            return reject(player, message, "unavailable");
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
        if (resident.getProfession() != ProfessionType.BOOKKEEPER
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
        ArmoryOrders orders = ArmoryOrders.get(level);
        orders.pruneResident(resident);
        String error = null;
        switch (action) {
            case "open", "read" -> { }
            case "save" -> error = applySave(level, town, orders, message.data());
            case "clear" -> error = applyClear(level, town, orders, message.data());
            case "repair" -> error = applyRepair(level, town, orders, message.data());
            default -> error = "invalid";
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
    private static String applySave(ServerLevel level, Town town, ArmoryOrders orders, CompoundTag data) {
        ListTag list = data.getList("Residents", Tag.TAG_COMPOUND);
        if (list.isEmpty() || list.size() > MAX_RESIDENTS) {
            return "invalid";
        }
        ArmoryOrders.Stock stock = orders.scanStock(level, town);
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
            Resident target = level.getEntity(id) instanceof Resident r ? r : null;
            if (target == null || !sameTownResident(level, town, target)) {
                return "unavailable";
            }
            CompoundTag targetsTag = row.getCompound("Targets");
            for (String key : targetsTag.getAllKeys()) {
                if (ArmoryOrders.Slot.byKey(key) == null) {
                    return "invalid";
                }
            }
            ArmoryOrders.Setup current = orders.get(town.id(), id);
            EnumMap<ArmoryOrders.Slot, String> targets = new EnumMap<>(ArmoryOrders.Slot.class);
            for (ArmoryOrders.Slot slot : ArmoryOrders.Slot.values()) {
                String raw = targetsTag.getString(slot.key());
                if (raw == null || raw.isBlank()) {
                    continue;
                }
                String itemId = raw.trim();
                if (!ArmoryOrders.validTarget(slot, itemId)) {
                    return "invalid";
                }
                String canonical = ArmoryOrders.itemId(ArmoryOrders.parseItem(itemId));
                String old = current == null ? "" : current.target(slot);
                boolean inStock = stock.count(canonical) > 0;
                boolean preserved = canonical.equals(old);
                if (!inStock && !preserved) {
                    return "invalid";
                }
                targets.put(slot, canonical);
            }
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
            Resident target = level.getEntity(id) instanceof Resident r ? r : null;
            if (target == null || !sameTownResident(level, town, target)) {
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
        Resident target = level.getEntity(id) instanceof Resident r ? r : null;
        if (target == null || !sameTownResident(level, town, target)) {
            return "unavailable";
        }
        return orders.setRepair(town.id(), id, data.getBoolean("Enabled")) ? null : "invalid";
    }

    private static boolean sameTownResident(ServerLevel level, Town town, Resident resident) {
        return resident.isAlive() && !resident.isRemoved()
                && !resident.getIdentity().isForeignVisitor()
                && town.id().equals(resident.getIdentity().townId())
                && town.dimension().equals(level.dimension().location().toString());
    }

    private static CompoundTag buildSnapshot(ServerLevel level, Town town, ArmoryOrders orders) {
        ArmoryOrders.Stock stock = orders.scanStock(level, town);
        CompoundTag root = new CompoundTag();
        root.putString("Town", town.name());
        root.putUUID("TownId", town.id());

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

        List<Resident> loaded = new ArrayList<>();
        for (Entity entity : level.getAllEntities()) {
            if (entity instanceof Resident resident && sameTownResident(level, town, resident)) {
                loaded.add(resident);
            }
        }
        loaded.sort(Comparator
                .comparing((Resident r) -> r.getIdentity().profession() != ProfessionType.WARRIOR)
                .thenComparing(r -> r.getName().getString())
                .thenComparing(r -> r.getUUID().toString()));
        ListTag residents = new ListTag();
        for (Resident resident : loaded) {
            ArmoryOrders.Setup setup = orders.get(town.id(), resident.getUUID());
            CompoundTag row = new CompoundTag();
            row.putUUID("Id", resident.getUUID());
            row.putString("Name", resident.getName().getString());
            row.putString("Profession", resident.getIdentity().profession().getSerializedName());
            row.putBoolean("Warrior", resident.getIdentity().profession() == ProfessionType.WARRIOR);
            CompoundTag targets = new CompoundTag();
            ListTag slots = new ListTag();
            ListTag missing = new ListTag();
            int configured = 0;
            int matched = 0;
            for (ArmoryOrders.Slot slot : ArmoryOrders.Slot.values()) {
                String target = setup == null ? "" : setup.target(slot);
                if (!target.isEmpty()) {
                    targets.putString(slot.key(), target);
                    configured++;
                }
                EquipmentSlot equipmentSlot = slot.equipmentSlot();
                ItemStack current = resident.getItemBySlot(equipmentSlot);
                String currentId = current.isEmpty() ? "" : ArmoryOrders.itemId(current.getItem());
                int count = target.isEmpty() ? 0 : stock.count(target);
                String state;
                if (target.isEmpty()) {
                    state = "none";
                } else if (target.equals(currentId)) {
                    state = "ok";
                    matched++;
                } else if (ArmoryOrders.preventsArmorChange(current)) {
                    state = "cursed";
                } else if (count <= 0) {
                    state = "missing";
                    missing.add(StringTag.valueOf(target));
                } else {
                    state = "ready";
                }
                CompoundTag slotTag = new CompoundTag();
                slotTag.putString("Slot", slot.key());
                slotTag.putString("Target", target);
                slotTag.putString("Current", currentId);
                slotTag.putString("State", state);
                slotTag.putInt("Stock", count);
                slots.add(slotTag);
            }
            row.put("Targets", targets);
            row.put("Slots", slots);
            row.put("Missing", missing);
            row.putInt("Configured", configured);
            row.putInt("Matched", matched);
            row.putBoolean("Repair", setup != null && setup.repair());
            Component status = EquipmentRepairGoal.status(resident);
            String json;
            try {
                json = Component.Serializer.toJson(status, level.registryAccess());
            } catch (RuntimeException exception) {
                json = Component.Serializer.toJson(Component.literal(status.getString()), level.registryAccess());
            }
            row.putString("RepairStatusJson", json);
            row.putString("RepairStatus", status.getString());
            residents.add(row);
        }
        root.put("Residents", residents);
        return root;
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
