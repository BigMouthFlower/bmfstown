package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.ModDataComponents;
import com.bmf.bmfstown.ModItems;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.leisure.TavernVisitActivity;
import com.bmf.bmfstown.town.ArmoryOrders;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.AnvilBlock;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Pure equipment-repair rules shared by the goal, status probe and tests.
 *
 * <p>No item is ever held in escrow: the customer's original stack stays in
 * its equipment/inventory slot until a single atomic transaction at the anvil.
 * Materials are only removed from registered containers in that same
 * transaction, after every final check. Saving, cancelling, death, equipment
 * swaps and contention therefore cannot swallow or duplicate items.
 */
public final class EquipmentRepairRules {

    /** Interaction reach for the anvil, matching the other workstation goals. */
    public static final double INTERACT_RANGE = 3.0D;
    /** Idle planning scans are throttled to this interval. */
    public static final int SCAN_INTERVAL_TICKS = 20;


    private static final EquipmentSlot[] EQUIPMENT_SLOTS = {
            EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND,
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
    };

    private EquipmentRepairRules() {
    }

    public enum Status {
        UNKNOWN("status.bmfstown.repair.unknown"),
        DISABLED("status.bmfstown.repair.disabled"),
        NO_GEAR("status.bmfstown.repair.no_gear"),
        NO_ANVIL("status.bmfstown.repair.no_anvil"),
        NO_BLACKSMITH("status.bmfstown.repair.no_blacksmith"),
        NO_MATERIALS("status.bmfstown.repair.no_materials"),
        READY("status.bmfstown.repair.ready"),
        GOING_TO_ANVIL("status.bmfstown.repair.going"),
        WAITING_BLACKSMITH("status.bmfstown.repair.waiting_blacksmith"),
        SMITH_GOING("status.bmfstown.repair.smith_going"),
        WAITING_CUSTOMER("status.bmfstown.repair.waiting_customer"),
        REPAIRING("status.bmfstown.repair.repairing"),
        SMITH_IDLE("status.bmfstown.repair.smith_idle"),
        BLOCKED("status.bmfstown.repair.blocked");

        private final String key;

        Status(String key) {
            this.key = key;
        }

        public String key() {
            return this.key;
        }

        public Component component() {
            return Component.translatable(this.key);
        }
    }

    public enum Outcome {
        SUCCESS, NO_MATERIALS, INVALID
    }

    public enum OfferKind {
        NONE, MATERIAL
    }

    /** A resident slot that holds the original item stack. */
    public record SlotRef(@Nullable EquipmentSlot equipment, int inventorySlot) {
        public static SlotRef ofEquipment(EquipmentSlot slot) {
            return new SlotRef(slot, -1);
        }

        public static SlotRef ofInventory(int slot) {
            return new SlotRef(null, slot);
        }
    }

    public record DamagedGear(SlotRef slot, ItemStack expected) {
    }

    public record CustomerPlan(BlockPos anvilPos, UUID blacksmithId, SlotRef slot, ItemStack expected) {
    }

    public record PlanResult(@Nullable CustomerPlan plan, Status status) {
    }

    public record ChestRef(BlockPos key, Container container) {
    }

    public record MaterialTake(Container container, int slot, int amount) {
    }

    public record Offer(OfferKind kind, List<MaterialTake> takes, int newDamage) {
        static final Offer NONE = new Offer(OfferKind.NONE, List.of(), -1);
    }

    public record Transaction(Outcome outcome, int newDamage, int consumed) {
        public boolean success() {
            return this.outcome == Outcome.SUCCESS;
        }
    }

    // ==========================================================
    //  Equipment / durability rules
    // ==========================================================

    public static List<DamagedGear> damagedGear(Resident resident) {
        List<DamagedGear> out = new ArrayList<>();
        for (EquipmentSlot slot : EQUIPMENT_SLOTS) {
            ItemStack stack = resident.getItemBySlot(slot);
            if (isAutoRepairCandidate(stack)) {
                out.add(new DamagedGear(SlotRef.ofEquipment(slot), stack.copy()));
            }
        }
        var inv = resident.getInventory();
        for (int slot = 0; slot < inv.getContainerSize(); slot++) {
            ItemStack stack = inv.getItem(slot);
            if (isAutoRepairCandidate(stack)) {
                out.add(new DamagedGear(SlotRef.ofInventory(slot), stack.copy()));
            }
        }
        return out;
    }

    /** Auto-repair starts at or below one quarter of maximum durability remaining. */
    public static boolean isAutoRepairCandidate(ItemStack stack) {
        if (stack.isEmpty() || !stack.isDamageableItem() || !stack.isDamaged()) {
            return false;
        }
        int perMaterial = materialRepairAmount(stack);
        return perMaterial > 0 && 4L * (stack.getMaxDamage() - stack.getDamageValue()) <= stack.getMaxDamage();
    }

    /** One vanilla repair material restores at most 1/4 of max durability. */
    public static int materialRepairAmount(ItemStack stack) {
        int max = stack.getMaxDamage();
        if (max <= 0) {
            return 0;
        }
        return Math.max(1, max / 4);
    }

    private static final java.util.Map<net.minecraft.world.item.Item, ItemStack> REPAIR_MATERIAL_CACHE =
            new java.util.HashMap<>();

    /**
     * Representative plain material accepted by this item's repair rule. Used only for
     * diagnostic hints when a repair is blocked for missing stock; never consumed here.
     */
    @Nullable
    public static ItemStack missingRepairMaterial(ItemStack target) {
        if (target == null || target.isEmpty() || !target.isDamageableItem()) {
            return ItemStack.EMPTY;
        }
        return REPAIR_MATERIAL_CACHE.computeIfAbsent(target.getItem(), item -> {
            for (net.minecraft.world.item.Item candidateItem : net.minecraft.core.registries.BuiltInRegistries.ITEM) {
                if (candidateItem == item) {
                    continue;
                }
                ItemStack candidate = new ItemStack(candidateItem);
                if (candidate.isEmpty() || candidate.isDamageableItem()) {
                    continue;
                }
                if (!target.getItem().isValidRepairItem(target, candidate)) {
                    continue;
                }
                return candidate;
            }
            return ItemStack.EMPTY;
        });
    }

    public static ItemStack stackAt(Resident resident, SlotRef ref) {
        if (ref.equipment() != null) {
            return resident.getItemBySlot(ref.equipment());
        }
        int slot = ref.inventorySlot();
        return slot >= 0 && slot < resident.getInventory().getContainerSize()
                ? resident.getInventory().getItem(slot) : ItemStack.EMPTY;
    }

    /** Revalidate the exact original stack, slot and damage at arrival. */
    public static boolean stillMatches(Resident resident, SlotRef ref, ItemStack expected) {
        ItemStack current = stackAt(resident, ref);
        return !current.isEmpty() && !expected.isEmpty()
                && current.getCount() == expected.getCount()
                && ItemStack.isSameItemSameComponents(expected, current);
    }

    private static boolean isPlainOrdinary(ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        }
        ItemStack normalized = stack.copyWithCount(1);
        if (normalized.isDamageableItem()) {
            normalized.setDamageValue(0);
        }
        return ItemStack.isSameItemSameComponents(new ItemStack(stack.getItem()), normalized);
    }

    // ==========================================================
    //  Repair offer (vanilla anvil rules)
    // ==========================================================

    /**
     * Only ordinary eligible raw materials are consumed; finished gear is never a spare.
     */
    public static Offer findOffer(List<ChestRef> chests, ItemStack target) {
        return findOffer(chests,target,null);
    }

    private static Offer findOffer(List<ChestRef> chests, ItemStack target, Resident smith) {
        if (target.isEmpty() || !target.isDamageableItem() || !target.isDamaged()) {
            return Offer.NONE;
        }
        int per = SmithWork.repairAmount(target,smith);
        if (per <= 0) {
            return Offer.NONE;
        }

        // Vanilla material branch.
        List<MaterialTake> takes = new ArrayList<>();
        int remaining = target.getDamageValue();
        for (ChestRef chest : chests) {
            Container container = chest.container();
            for (int slot = 0; slot < container.getContainerSize() && remaining > 0; slot++) {
                ItemStack stock = container.getItem(slot);
                if (stock.isEmpty() || stock.is(target.getItem()) || ArmoryOrders.slotFor(stock) != null || stock.isDamageableItem() || !isPlainOrdinary(stock)) {
                    continue;
                }
                if (!target.getItem().isValidRepairItem(target, stock.copyWithCount(1))) {
                    continue;
                }
                int need = (remaining + per - 1) / per;
                int amount = Math.min(stock.getCount(), need);
                if (amount <= 0) {
                    continue;
                }
                remaining -= Math.min(remaining, amount * per);
                takes.add(new MaterialTake(container, slot, amount));
            }
            if (remaining <= 0) {
                break;
            }
        }
        if (!takes.isEmpty() && remaining < target.getDamageValue()) {
            return new Offer(OfferKind.MATERIAL, List.copyOf(takes), remaining);
        }

        return Offer.NONE;
    }

    private static boolean applyOffer(Offer offer, ItemStack target) {
        if (offer.kind() == OfferKind.NONE || offer.takes().isEmpty()) {
            return false;
        }
        // Verify every source slot before the first mutation: the whole
        // transaction happens on one server tick, with no partial hand-off.
        for (MaterialTake take : offer.takes()) {
            ItemStack current = take.container().getItem(take.slot());
            if (current.isEmpty() || current.getCount() < take.amount()) {
                return false;
            }
        }
        for (MaterialTake take : offer.takes()) {
            ItemStack removed = take.container().removeItem(take.slot(), take.amount());
            if (removed.getCount() != take.amount()) {
                // Defensive only: slots were verified above on the same thread.
                return false;
            }
            take.container().setChanged();
        }
        target.setDamageValue(offer.newDamage());
        return true;
    }

    // ==========================================================
    //  Town anvil / adjacent registered chests (no chunk loading)
    // ==========================================================

    public static boolean isValidAnvil(ServerLevel level, Town town, @Nullable BlockPos pos) {
        if (pos == null || !level.hasChunkAt(pos) || !town.contains(pos)) {
            return false;
        }
        BlockState state = level.getBlockState(pos);
        return state.getBlock() instanceof AnvilBlock
                || state.is(net.minecraft.tags.BlockTags.ANVIL);
    }

    /**
     * Finds anvils inside the town that are face-adjacent to a registered
     * container. Only loaded chunks are inspected; nothing is force-loaded.
     */
    public static List<BlockPos> findTownAnvils(ServerLevel level, Town town) {
        Set<BlockPos> found = new HashSet<>();
        for (Long packed : town.workshop().containers) {
            BlockPos chest = BlockPos.of(packed);
            if (!level.hasChunkAt(chest)) {
                continue;
            }
            for (Direction direction : Direction.values()) {
                BlockPos adjacent = chest.relative(direction);
                if (!level.hasChunkAt(adjacent) || !town.contains(adjacent)) {
                    continue;
                }
                BlockState state = level.getBlockState(adjacent);
                if (state.getBlock() instanceof AnvilBlock
                        || state.is(net.minecraft.tags.BlockTags.ANVIL)) {
                    found.add(adjacent.immutable());
                }
            }
        }
        List<BlockPos> out = new ArrayList<>(found);
        out.sort(Comparator.comparingInt((BlockPos p) -> p.getX())
                .thenComparingInt((BlockPos p) -> p.getY())
                .thenComparingInt((BlockPos p) -> p.getZ()));
        return out;
    }

    /**
     * Registered containers face-adjacent to the anvil. Unloaded or broken
     * containers are skipped; double chest halves are collapsed to one view.
     */
    public static List<ChestRef> adjacentRegisteredContainers(ServerLevel level, Town town, BlockPos anvil) {
        List<ChestRef> out = new ArrayList<>();
        Set<BlockPos> seen = new HashSet<>();
        for (Direction direction : Direction.values()) {
            BlockPos pos = anvil.relative(direction);
            if (!town.workshop().containers.contains(pos.asLong()) || !level.hasChunkAt(pos)) {
                continue;
            }
            Container container = loadedContainer(level, pos);
            if (container == null) {
                continue;
            }
            BlockPos key = canonicalChestKey(level, pos);
            if (!seen.add(key)) {
                continue;
            }
            out.add(new ChestRef(key, container));
        }
        out.sort(Comparator.comparingInt((ChestRef ref) -> ref.key().getX())
                .thenComparingInt(ref -> ref.key().getY())
                .thenComparingInt(ref -> ref.key().getZ()));
        return out;
    }

    @Nullable
    private static Container loadedContainer(ServerLevel level, BlockPos pos) {
        if (!level.hasChunkAt(pos)) {
            return null;
        }
        try {
            BlockState state = level.getBlockState(pos);
            if (state.getBlock() instanceof ChestBlock chest) {
                return ChestBlock.getContainer(chest, state, level, pos, true);
            }
            BlockEntity be = level.getBlockEntity(pos);
            if (be instanceof Container) {
                return (Container) be;
            }
            return null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static BlockPos canonicalChestKey(ServerLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof ChestBlock
                && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            BlockPos other = pos.relative(ChestBlock.getConnectedDirection(state));
            return pos.asLong() <= other.asLong() ? pos : other;
        }
        return pos;
    }

    // ==========================================================
    //  Participant safety / availability
    // ==========================================================

    /** Do not interrupt combat, escape, sleep, eating or temporary borrowed items. */
    public static boolean safeToParticipate(Resident resident) { return safe(resident,false); }
    static boolean safe(Resident resident,boolean peacefulRider) {
        if (!(resident.level() instanceof ServerLevel level) || level.isClientSide()) {
            return false;
        }
        if (WarriorDuty.errandsBlocked(resident) || !resident.isAlive() || resident.isRemoved() || resident.isDeadOrDying()
                || resident.localDutyBlocked()) {
            return false;
        }
        if (resident.isSleeping() || resident.isSleepRoutineActive() || resident.isForaging()
                || resident.isPassenger()&&!peacefulRider || resident.isUsingItem()) {
            return false;
        }
        if (resident.isUnderThreat() || resident.getTarget() != null
                || resident.getLastHurtByMob() != null || resident.hurtTime > 0) {
            return false;
        }
        if (resident.isOnFire() || resident.isInLava() || resident.isInWaterOrBubble()
                || resident.isShelterHazardEscaping()) {
            return false;
        }
        if (resident.getLeisureGoal() != null && resident.getLeisureGoal().isReadingNow()) {
            return false;
        }
        if (holdsTemporaryBorrowed(resident.getItemBySlot(EquipmentSlot.MAINHAND))
                || holdsTemporaryBorrowed(resident.getItemBySlot(EquipmentSlot.OFFHAND))) {
            return false;
        }
        return true;
    }

    private static boolean holdsTemporaryBorrowed(ItemStack stack) {
        if (stack.isEmpty() || isAutoRepairCandidate(stack)) {
            return false;
        }
        return TavernVisitActivity.isDrink(stack)
                || stack.is(Items.BOOK) || stack.is(Items.WRITTEN_BOOK)
                || stack.is(Items.WRITABLE_BOOK) || stack.is(Items.ENCHANTED_BOOK)
                || stack.is(Items.KNOWLEDGE_BOOK) || stack.is(ModItems.FINISHED_BOOK.get())
                || stack.has(ModDataComponents.BOOK_CONTENT.get())
                || stack.is(Items.GLASS_BOTTLE) || stack.is(Items.BOWL);
    }

    public static List<Resident> availableBlacksmiths(ServerLevel level, Town town, Resident customer) {
        List<Resident> out = new ArrayList<>();
        // The saved town directory is populated on real join/change. It is a candidate index,
        // never permission or proof of presence; unloaded/off-dimension UUIDs cannot resolve here.
        for (var entry : com.bmf.bmfstown.town.TownResidentDirectory.get(level).residents(town.id())) {
            if (entry.profession()!=ProfessionType.BLACKSMITH || !(level.getEntity(entry.id()) instanceof Resident smith) || smith == customer) {
                continue;
            }
            if (smith.level() != level || !smith.isAddedToLevel() || smith.isRemoved()
                    || !smith.isAlive() || smith.getProfession() != ProfessionType.BLACKSMITH) {
                continue;
            }
            if (!town.id().equals(smith.getIdentity().townId())
                    || smith.getIdentity().isForeignVisitor()) {
                continue;
            }
            if (!safeToParticipate(smith) || SmithOrderGoal.busy(smith)) {
                continue;
            }
            if (EquipmentRepairCoordinator.byBlacksmith(level, smith.getUUID()) != null
                    || EquipmentRepairCoordinator.byCustomer(level, smith.getUUID()) != null) {
                continue;
            }
            out.add(smith);
        }
        out.sort(Comparator.comparing((Resident r) -> r.getUUID().toString()));
        return out;
    }

    @Nullable
    private static Resident nearestBlacksmith(ServerLevel level, Town town, Resident customer,
                                              BlockPos anvil, List<Resident> smiths) {
        Resident best = null;
        double bestDist = Double.MAX_VALUE;
        for (Resident smith : smiths) {
            if (smith.level() != level || !smith.isAlive()
                    || smith.getProfession() != ProfessionType.BLACKSMITH
                    || !town.id().equals(smith.getIdentity().townId())) {
                continue;
            }
            if (NavOps.blocked(smith, anvil)) {
                continue;
            }
            if (EquipmentRepairCoordinator.byBlacksmith(level, smith.getUUID()) != null) {
                continue;
            }
            double dist = smith.blockPosition().distSqr(anvil);
            if (dist < bestDist) {
                bestDist = dist;
                best = smith;
            }
        }
        return best;
    }

    // ==========================================================
    //  Planning and status probes
    // ==========================================================

    public static PlanResult planCustomer(ServerLevel level, Town town, Resident customer) {
        List<DamagedGear> gear = damagedGear(customer);
        if (gear.isEmpty()) {
            return new PlanResult(null, Status.NO_GEAR);
        }
        List<BlockPos> anvils = findTownAnvils(level, town);
        if (anvils.isEmpty()) {
            return new PlanResult(null, Status.NO_ANVIL);
        }
        List<Resident> smiths = availableBlacksmiths(level, town, customer);
        if (smiths.isEmpty()) {
            return new PlanResult(null, Status.NO_BLACKSMITH);
        }

        List<BlockPos> candidates = new ArrayList<>();
        for (BlockPos anvil : anvils) {
            if (!EquipmentRepairCoordinator.anvilBusy(level, anvil) && !WorkshopClaims.isTaken(level,anvil.asLong(),customer.getUUID())) {
                candidates.add(anvil);
            }
        }
        if (candidates.isEmpty()) {
            return new PlanResult(null, Status.BLOCKED);
        }
        BlockPos from = customer.blockPosition();
        candidates.sort(Comparator.comparingDouble((BlockPos p) -> p.distSqr(from))
                .thenComparingInt(BlockPos::getX)
                .thenComparingInt(BlockPos::getY)
                .thenComparingInt(BlockPos::getZ));

        for (BlockPos anvil : candidates) {
            if (NavOps.blocked(customer, anvil)) {
                continue;
            }
            Resident blacksmith = nearestBlacksmith(level, town, customer, anvil, smiths);
            if (blacksmith == null) {
                continue;
            }
            List<ChestRef> chests = adjacentRegisteredContainers(level, town, anvil);
            if (chests.isEmpty()) {
                continue;
            }
            for (DamagedGear item : gear) {
                Offer offer = findOffer(chests, item.expected());
                if (offer.kind() != OfferKind.NONE) {
                    return new PlanResult(new CustomerPlan(anvil, blacksmith.getUUID(),
                            item.slot(), item.expected()), Status.READY);
                }
            }
        }
        return new PlanResult(null, Status.NO_MATERIALS);
    }

    public static boolean planStillUsable(ServerLevel level, Town town, Resident customer, CustomerPlan plan) {
        return planStillUsable(level,town,customer,plan,false);
    }
    static boolean planStillUsable(ServerLevel level, Town town, Resident customer, CustomerPlan plan,boolean peacefulRider) {
        if (!ArmoryOrders.repairEnabled(level, town.id(), customer.getUUID())
                || !safe(customer,peacefulRider)
                || !stillMatches(customer, plan.slot(), plan.expected())
                || !isValidAnvil(level, town, plan.anvilPos())) {
            return false;
        }
        if (!(level.getEntity(plan.blacksmithId()) instanceof Resident smith)
                || smith == customer || !smith.isAlive() || smith.isRemoved()
                || smith.getProfession() != ProfessionType.BLACKSMITH
                || !town.id().equals(smith.getIdentity().townId())
                || !safeToParticipate(smith)
                || EquipmentRepairCoordinator.byBlacksmith(level, smith.getUUID()) != null
                || SmithOrderGoal.busy(smith) || WorkshopClaims.isTaken(level,plan.anvilPos().asLong(),smith.getUUID())
                || NavOps.blocked(smith, plan.anvilPos())) {
            return false;
        }
        List<ChestRef> chests = adjacentRegisteredContainers(level, town, plan.anvilPos());
        return findOffer(chests, plan.expected()).kind() != OfferKind.NONE;
    }

    public static Status probeStatus(Resident resident) {
        if (!(resident.level() instanceof ServerLevel level) || level.isClientSide()) {
            return Status.UNKNOWN;
        }
        if (WarriorDuty.errandsBlocked(resident) || !resident.isAlive() || resident.isRemoved() || resident.isDeadOrDying()) {
            return Status.DISABLED;
        }
        Town town = resident.boundTown();
        if (town == null || resident.getIdentity().isForeignVisitor()) {
            return Status.DISABLED;
        }
        if (resident.getProfession() == ProfessionType.BLACKSMITH) {
            return findTownAnvils(level, town).isEmpty() ? Status.NO_ANVIL : Status.SMITH_IDLE;
        }
        if (!ArmoryOrders.repairEnabled(level, town.id(), resident.getUUID())) {
            return Status.DISABLED;
        }
        List<DamagedGear> gear = damagedGear(resident);
        if (gear.isEmpty()) {
            return Status.NO_GEAR;
        }
        if (!safeToParticipate(resident)) {
            return Status.BLOCKED;
        }
        return planCustomer(level, town, resident).status();
    }

    // ==========================================================
    //  Final atomic transaction
    // ==========================================================

    public static Transaction completeRepair(ServerLevel level, UUID townId, BlockPos anvilPos,
                                             Resident customer, Resident blacksmith,
                                             SlotRef slot, ItemStack expected) {
        if (customer == blacksmith || customer.getUUID().equals(blacksmith.getUUID())) {
            return new Transaction(Outcome.INVALID, -1, 0);
        }
        if (!(level.getEntity(customer.getUUID()) == customer)
                || !(level.getEntity(blacksmith.getUUID()) == blacksmith)) {
            return new Transaction(Outcome.INVALID, -1, 0);
        }
        if (!safeToParticipate(customer) || !safeToParticipate(blacksmith)) {
            return new Transaction(Outcome.INVALID, -1, 0);
        }
        if (customer.getProfession() == ProfessionType.BLACKSMITH
                || blacksmith.getProfession() != ProfessionType.BLACKSMITH) {
            return new Transaction(Outcome.INVALID, -1, 0);
        }
        if (customer.getIdentity().isForeignVisitor() || blacksmith.getIdentity().isForeignVisitor()
                || !townId.equals(customer.getIdentity().townId())
                || !townId.equals(blacksmith.getIdentity().townId())) {
            return new Transaction(Outcome.INVALID, -1, 0);
        }
        Town town = TownSaveData.get(level).findTown(townId.toString());
        if (town == null || !town.dimension().equals(level.dimension().location().toString())) {
            return new Transaction(Outcome.INVALID, -1, 0);
        }
        if (!ArmoryOrders.repairEnabled(level, townId, customer.getUUID())) {
            return new Transaction(Outcome.INVALID, -1, 0);
        }
        return applyRepairAtAnvil(level, town, customer, blacksmith, anvilPos, slot, expected);
    }

    /**
     * The final atomic work step, after town/permission identity checks.
     * Revalidates both participants, the exact stack, proximity, the anvil and
     * the adjacent registered chests before any item or chest is changed.
     */
    static Transaction applyRepairAtAnvil(ServerLevel level, Town town, Resident customer,
                                          Resident blacksmith, BlockPos anvilPos,
                                          SlotRef slot, ItemStack expected) {
        if (!safeToParticipate(customer) || !safeToParticipate(blacksmith)) {
            return new Transaction(Outcome.INVALID, -1, 0);
        }
        if (!stillMatches(customer, slot, expected)) {
            return new Transaction(Outcome.INVALID, -1, 0);
        }
        if (!isValidAnvil(level, town, anvilPos)
                || !NavOps.canInteract(customer, anvilPos, INTERACT_RANGE)
                || !NavOps.canInteract(blacksmith, anvilPos, INTERACT_RANGE)) {
            return new Transaction(Outcome.INVALID, -1, 0);
        }
        ItemStack target = stackAt(customer, slot);
        if (target.isEmpty() || !isAutoRepairCandidate(target)) {
            return new Transaction(Outcome.INVALID, -1, 0);
        }
        List<ChestRef> chests = adjacentRegisteredContainers(level, town, anvilPos);
        Offer offer = findOffer(chests, target,blacksmith);
        if (offer.kind() == OfferKind.NONE) {
            return new Transaction(Outcome.NO_MATERIALS, target.getDamageValue(), 0);
        }
        if (!applyOffer(offer, target)) {
            return new Transaction(Outcome.INVALID, target.getDamageValue(), 0);
        }
        int consumed = offer.takes().stream().mapToInt(MaterialTake::amount).sum();
        SmithWork.awardCompletion(blacksmith, SmithWork.Op.REPAIR);
        SmithWork.repaired(blacksmith);
        SmithRepairSocial.completed(level,blacksmith,customer,target);
        return new Transaction(Outcome.SUCCESS, offer.newDamage(), consumed);
    }
}
