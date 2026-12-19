package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.Resident;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MaceItem;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.TridentItem;
import net.minecraft.world.item.enchantment.EnchantmentEffectComponents;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Persistent per-town, per-resident equipment configuration managed by the bookkeeper.
 * The orders are keyed by stable town and resident UUIDs. They never hold item stacks:
 * every actual swap happens at a loaded registered chest and preserves components.
 */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class ArmoryOrders extends SavedData {
    public static final String DATA_NAME = "bmfstown_armory";
    private static final int MAX_TARGET_GROUPS = 512;
    private static final int MAX_ITEM_ID_LENGTH = 128;

    /** Equipment slots covered by the loadout. String keys are append-only. */
    public enum Slot {
        WEAPON("weapon", EquipmentSlot.MAINHAND),
        SHIELD("shield", EquipmentSlot.OFFHAND),
        HEAD("head", EquipmentSlot.HEAD),
        CHEST("chest", EquipmentSlot.CHEST),
        LEGS("legs", EquipmentSlot.LEGS),
        FEET("feet", EquipmentSlot.FEET);

        private static final Slot[] BY_KEY = values();

        private final String key;
        private final EquipmentSlot equipmentSlot;

        Slot(String key, EquipmentSlot equipmentSlot) {
            this.key = key;
            this.equipmentSlot = equipmentSlot;
        }

        public String key() {
            return this.key;
        }

        public EquipmentSlot equipmentSlot() {
            return this.equipmentSlot;
        }

        @Nullable
        public static Slot byKey(@Nullable String key) {
            if (key == null) {
                return null;
            }
            for (Slot slot : BY_KEY) {
                if (slot.key.equals(key)) {
                    return slot;
                }
            }
            return null;
        }

        @Nullable
        public static Slot byEquipment(@Nullable EquipmentSlot equipmentSlot) {
            if (equipmentSlot == null) {
                return null;
            }
            for (Slot slot : BY_KEY) {
                if (slot.equipmentSlot == equipmentSlot) {
                    return slot;
                }
            }
            return null;
        }
    }

    public record Setup(Map<Slot, String> targets, boolean repair) {
        public String target(Slot slot) {
            return targets.getOrDefault(slot, "");
        }
    }

    public record Stock(Map<String, Integer> counts) {
        public static final Stock EMPTY = new Stock(Map.of());

        public int count(String itemId) {
            return itemId == null ? 0 : counts.getOrDefault(itemId, 0);
        }
    }

    private static final class ResidentOrder {
        final EnumMap<Slot, String> targets = new EnumMap<>(Slot.class);
        boolean repair;
    }

    private final Map<UUID, Map<UUID, ResidentOrder>> towns = new LinkedHashMap<>();

    public static ArmoryOrders get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(
                new Factory<>(ArmoryOrders::new, ArmoryOrders::load), DATA_NAME);
    }

    /**
     * Server-side repair switch consumed by the repair goal and rules. A missing,
     * cleared, moved or dead resident yields false.
     */
    public static boolean repairEnabled(ServerLevel level, UUID townId, UUID residentId) {
        if (level == null || townId == null || residentId == null) {
            return false;
        }
        return get(level).isRepairEnabled(townId, residentId);
    }

    @Nullable
    public Setup get(UUID townId, UUID residentId) {
        ResidentOrder order = this.find(townId, residentId);
        if (order == null) {
            return null;
        }
        return new Setup(Collections.unmodifiableMap(new EnumMap<>(order.targets)), order.repair);
    }

    public Map<Slot, String> targets(UUID townId, UUID residentId) {
        Setup setup = this.get(townId, residentId);
        return setup == null ? Map.of() : setup.targets();
    }

    public boolean isRepairEnabled(UUID townId, UUID residentId) {
        ResidentOrder order = this.find(townId, residentId);
        return order != null && order.repair;
    }

    public boolean setTargets(UUID townId, UUID residentId, Map<Slot, String> targets) {
        if (townId == null || residentId == null) {
            return false;
        }
        Map<UUID, Map<Slot, String>> updates = new LinkedHashMap<>();
        updates.put(residentId, targets == null ? Map.of() : targets);
        return this.setTargetsBatch(townId, updates);
    }

    /** Atomically validates and replaces targets for several residents of one town. */
    public boolean setTargetsBatch(UUID townId, Map<UUID, Map<Slot, String>> updates) {
        if (townId == null || updates == null || updates.size() > MAX_TARGET_GROUPS) {
            return false;
        }
        Map<UUID, EnumMap<Slot, String>> validated = new LinkedHashMap<>();
        for (var entry : updates.entrySet()) {
            if (entry.getKey() == null) {
                return false;
            }
            EnumMap<Slot, String> clean = validateTargets(entry.getValue());
            if (clean == null) {
                return false;
            }
            validated.put(entry.getKey(), clean);
        }
        boolean changed = false;
        for (var entry : validated.entrySet()) {
            UUID residentId = entry.getKey();
            EnumMap<Slot, String> clean = entry.getValue();
            ResidentOrder existing = this.find(townId, residentId);
            boolean repair = existing != null && existing.repair;
            if (clean.isEmpty() && !repair) {
                if (this.removeResident(townId, residentId)) {
                    changed = true;
                }
                continue;
            }
            if (existing == null) {
                existing = new ResidentOrder();
                existing.repair = repair;
                this.towns.computeIfAbsent(townId, ignored -> new LinkedHashMap<>())
                        .put(residentId, existing);
            }
            if (!existing.targets.equals(clean)) {
                existing.targets.clear();
                existing.targets.putAll(clean);
                changed = true;
            }
        }
        if (changed) {
            this.setDirty();
        }
        return true;
    }

    public boolean setRepair(UUID townId, UUID residentId, boolean enabled) {
        if (townId == null || residentId == null) {
            return false;
        }
        ResidentOrder existing = this.find(townId, residentId);
        if (existing == null && !enabled) {
            return true;
        }
        if (existing == null) {
            existing = new ResidentOrder();
            existing.repair = true;
            this.towns.computeIfAbsent(townId, ignored -> new LinkedHashMap<>())
                    .put(residentId, existing);
            this.setDirty();
            return true;
        }
        if (existing.repair == enabled) {
            return true;
        }
        existing.repair = enabled;
        if (existing.targets.isEmpty() && !enabled) {
            this.removeResident(townId, residentId);
        }
        this.setDirty();
        return true;
    }

    public boolean clearTargets(UUID townId, UUID residentId) {
        return this.setTargets(townId, residentId, Map.of());
    }

    public boolean removeResident(UUID townId, UUID residentId) {
        if (townId == null || residentId == null) {
            return false;
        }
        Map<UUID, ResidentOrder> residents = this.towns.get(townId);
        if (residents == null || residents.remove(residentId) == null) {
            return false;
        }
        if (residents.isEmpty()) {
            this.towns.remove(townId);
        }
        this.setDirty();
        return true;
    }

    public boolean removeResidentEverywhere(UUID residentId) {
        if (residentId == null) {
            return false;
        }
        boolean changed = false;
        var iterator = this.towns.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (entry.getValue().remove(residentId) != null) {
                changed = true;
                if (entry.getValue().isEmpty()) {
                    iterator.remove();
                }
            }
        }
        if (changed) {
            this.setDirty();
        }
        return changed;
    }

    /** Drops stale town/soldier entries when a loaded resident changes town, dies or becomes a visitor. */
    public void pruneResident(Resident resident) {
        if (resident == null || !(resident.level() instanceof ServerLevel level)) {
            return;
        }
        UUID ownerTown = resident.getIdentity().townId();
        boolean valid = resident.isAlive() && !resident.isRemoved()
                && !resident.getIdentity().isForeignVisitor()
                && ownerTown != null && TownSaveData.get(level).findTown(ownerTown.toString()) != null;
        boolean changed = false;
        var iterator = this.towns.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            UUID townId = entry.getKey();
            if (valid && townId.equals(ownerTown)) {
                continue;
            }
            if (entry.getValue().remove(resident.getUUID()) != null) {
                changed = true;
                if (entry.getValue().isEmpty()) {
                    iterator.remove();
                }
            }
        }
        if (changed) {
            this.setDirty();
        }
    }

    private void pruneLoaded(ServerLevel level) {
        if (!level.getServer().isSameThread()) {
            return;
        }
        boolean changed = false;
        TownSaveData townsData = TownSaveData.get(level);
        var iterator = this.towns.entrySet().iterator();
        while (iterator.hasNext()) {
            if (townsData.findTown(iterator.next().getKey().toString()) == null) {
                iterator.remove();
                changed = true;
            }
        }
        if (changed) {
            this.setDirty();
        }
        for (var entity : level.getAllEntities()) {
            if (entity instanceof Resident resident) {
                this.pruneResident(resident);
            }
        }
    }

    @Nullable
    private ResidentOrder find(UUID townId, UUID residentId) {
        if (townId == null || residentId == null) {
            return null;
        }
        Map<UUID, ResidentOrder> residents = this.towns.get(townId);
        return residents == null ? null : residents.get(residentId);
    }

    @Nullable
    private static EnumMap<Slot, String> validateTargets(@Nullable Map<Slot, String> targets) {
        EnumMap<Slot, String> clean = new EnumMap<>(Slot.class);
        if (targets == null) {
            return clean;
        }
        for (var entry : targets.entrySet()) {
            Slot slot = entry.getKey();
            if (slot == null) {
                return null;
            }
            String itemId = entry.getValue();
            if (itemId == null || itemId.isBlank()) {
                continue;
            }
            itemId = itemId.trim();
            if (!validTarget(slot, itemId)) {
                return null;
            }
            clean.put(slot, itemId(itemId));
        }
        return clean;
    }

    public static boolean validTarget(Slot slot, @Nullable String itemId) {
        if (slot == null || itemId == null || itemId.isBlank() || itemId.length() > MAX_ITEM_ID_LENGTH) {
            return false;
        }
        Item item = parseItem(itemId);
        if (item == null) {
            return false;
        }
        ItemStack stack = new ItemStack(item);
        return !stack.isEmpty() && slotFor(stack) == slot;
    }

    @Nullable
    public static Item parseItem(@Nullable String itemId) {
        if (itemId == null || itemId.isBlank() || itemId.length() > MAX_ITEM_ID_LENGTH) {
            return null;
        }
        ResourceLocation location = ResourceLocation.tryParse(itemId.trim());
        if (location == null) {
            return null;
        }
        return BuiltInRegistries.ITEM.getOptional(location).orElse(null);
    }

    public static String itemId(Item item) {
        ResourceLocation key = BuiltInRegistries.ITEM.getKey(item);
        return key == null ? "" : key.toString();
    }

    private static String itemId(String validId) {
        Item item = parseItem(validId);
        return item == null ? validId : itemId(item);
    }

    /** Maps an equipment stack to one of the six managed slots; non-gear returns null. */
    @Nullable
    public static Slot slotFor(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        Item item = stack.getItem();
        if (item instanceof ArmorItem armor) {
            return Slot.byEquipment(armor.getEquipmentSlot());
        }
        if (item instanceof ShieldItem) {
            return Slot.SHIELD;
        }
        if (item instanceof SwordItem || item instanceof AxeItem || item instanceof MaceItem
                || item instanceof TridentItem || item instanceof BowItem || item instanceof CrossbowItem) {
            return Slot.WEAPON;
        }
        return null;
    }

    /** Binding-curse style locked equipment must never be removed by armory swaps. */
    public static boolean preventsArmorChange(ItemStack stack) {
        return stack != null && !stack.isEmpty()
                && EnchantmentHelper.has(stack, EnchantmentEffectComponents.PREVENT_ARMOR_CHANGE);
    }

    /** Read-only scan of loaded registered workshop containers; never loads chunks or mutates stock. */
    public Stock scanStock(ServerLevel level, Town town) {
        if (level == null || town == null) {
            return Stock.EMPTY;
        }
        Map<String, Integer> counts = new LinkedHashMap<>();
        List<BlockPos> positions = WorkshopInventory.positions(town);
        for (BlockPos pos : positions) {
            if (!level.hasChunkAt(pos)) {
                continue;
            }
            Container container = WorkshopInventory.loadedContainer(level, town, pos);
            if (container == null) {
                continue;
            }
            for (int slot = 0; slot < container.getContainerSize(); slot++) {
                ItemStack stack = container.getItem(slot);
                if (!stack.isEmpty()) {
                    counts.merge(itemId(stack.getItem()), stack.getCount(), Integer::sum);
                }
            }
        }
        return new Stock(Collections.unmodifiableMap(counts));
    }

    @SubscribeEvent
    public static void onLevelTick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.getGameTime() % 100 != 0) {
            return;
        }
        get(level).pruneLoaded(level);
    }

    @SubscribeEvent
    public static void onResidentDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof Resident resident
                && !event.getEntity().level().isClientSide()
                && resident.level() instanceof ServerLevel level) {
            get(level).removeResidentEverywhere(resident.getUUID());
        }
    }

    @Override
    public CompoundTag save(CompoundTag root, HolderLookup.Provider registries) {
        ListTag savedTowns = new ListTag();
        this.towns.forEach((townId, residents) -> {
            if (residents.isEmpty()) {
                return;
            }
            ListTag savedResidents = new ListTag();
            residents.forEach((residentId, order) -> {
                if (order.targets.isEmpty() && !order.repair) {
                    return;
                }
                CompoundTag residentTag = new CompoundTag();
                residentTag.putUUID("Resident", residentId);
                residentTag.putBoolean("Repair", order.repair);
                CompoundTag targets = new CompoundTag();
                order.targets.forEach((slot, itemId) -> targets.putString(slot.key(), itemId));
                residentTag.put("Targets", targets);
                savedResidents.add(residentTag);
            });
            if (savedResidents.isEmpty()) {
                return;
            }
            CompoundTag townTag = new CompoundTag();
            townTag.putUUID("Town", townId);
            townTag.put("Residents", savedResidents);
            savedTowns.add(townTag);
        });
        root.put("Towns", savedTowns);
        return root;
    }

    public static ArmoryOrders load(CompoundTag root, HolderLookup.Provider registries) {
        ArmoryOrders result = new ArmoryOrders();
        for (Tag element : root.getList("Towns", Tag.TAG_COMPOUND)) {
            CompoundTag townTag = (CompoundTag) element;
            if (!townTag.hasUUID("Town")) {
                continue;
            }
            UUID townId = townTag.getUUID("Town");
            for (Tag residentElement : townTag.getList("Residents", Tag.TAG_COMPOUND)) {
                CompoundTag residentTag = (CompoundTag) residentElement;
                if (!residentTag.hasUUID("Resident")) {
                    continue;
                }
                ResidentOrder order = new ResidentOrder();
                order.repair = residentTag.getBoolean("Repair");
                CompoundTag targets = residentTag.getCompound("Targets");
                for (Slot slot : Slot.values()) {
                    String itemId = targets.getString(slot.key());
                    if (validTarget(slot, itemId)) {
                        order.targets.put(slot, itemId(itemId));
                    }
                }
                if (order.targets.isEmpty() && !order.repair) {
                    continue;
                }
                result.towns.computeIfAbsent(townId, ignored -> new LinkedHashMap<>())
                        .put(residentTag.getUUID("Resident"), order);
            }
        }
        return result;
    }
}
