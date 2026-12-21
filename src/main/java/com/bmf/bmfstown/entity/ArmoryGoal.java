package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.menu.ResidentMenu;
import com.bmf.bmfstown.town.ArmoryOrders;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.WorkshopInventory;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

/**
 * Residents proactively collect configured equipment from a loaded registered
 * chest of their own town. Combat/escape/temporary goals keep their priority;
 * this goal only runs when the resident is free and never touches a temporarily
 * borrowed item. Each slot swap is a single atomic transaction and rate-limited.
 */
public class ArmoryGoal extends Goal {
    private static final double REACH = 3.0D;
    private static final long SWAP_COOLDOWN = 20L;
    private static final long MISSING_RETRY = 80L;
    private static final long STOP_RETRY = 20L;

    private final Resident resident;
    private final WorkstationApproach workstation = new WorkstationApproach();
    @Nullable
    private BlockPos chestPos;
    @Nullable
    private ArmoryOrders.Slot activeSlot;
    private long nextAttemptAt;
    private boolean done;

    private boolean tracked() {
        return this.resident.getProfession() == ProfessionType.WARRIOR;
    }

    private void clearReason() {
        if (this.tracked()) {
            WorkReasons.clear(this.resident);
        }
    }

    private void pathReason() {
        if (this.tracked()) {
            WorkReasons.set(this.resident, WorkReasons.reason("path",
                    Component.translatable("work.bmfstown.label.chest")));
        }
    }

    private void missingReason(String targetId) {
        if (!this.tracked()) {
            return;
        }
        Component name = Component.literal(targetId);
        if (targetId != null && !targetId.isBlank()) {
            ResourceLocation id = ResourceLocation.tryParse(targetId);
            var item = id == null ? net.minecraft.world.item.Items.AIR
                    : BuiltInRegistries.ITEM.getOptional(id).orElse(net.minecraft.world.item.Items.AIR);
            if (item != net.minecraft.world.item.Items.AIR) {
                name = new ItemStack(item).getHoverName();
            }
        }
        Component missing = WorkReasons.reason("missing", WorkReasons.counted(name, 1));
        WorkReasons.set(this.resident, this.resident.level() instanceof ServerLevel level
                ? WorkReasons.stockReason(level, this.resident, missing) : missing);
    }

    public ArmoryGoal(Resident resident) {
        this.resident = resident;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        if (!(this.resident.level() instanceof ServerLevel level)) {
            return false;
        }
        long now = level.getGameTime();
        if (now < this.nextAttemptAt) {
            return false;
        }
        if (!canAct(level)) {
            this.clearReason();
            return false;
        }
        Town town = this.resident.boundTown();
        if (town == null || this.resident.getIdentity().isForeignVisitor()
                || !town.id().equals(this.resident.getIdentity().townId())) {
            return false;
        }
        ArmoryOrders orders = ArmoryOrders.get(level);
        orders.pruneResident(this.resident);
        ArmoryOrders.Setup setup = orders.get(town.id(), this.resident.getUUID());
        if (setup == null || setup.targets().isEmpty()) {
            this.clearReason();
            return false;
        }
        List<ArmoryOrders.Slot> pending = pendingSlots(this.resident, setup);
        if (pending.isEmpty()) {
            this.clearReason();
            return false;
        }
        ArmoryOrders.Stock stock = orders.scanStock(level, town);
        String firstPendingTarget = "";
        for (ArmoryOrders.Slot slot : pending) {
            String target = setup.target(slot);
            if (firstPendingTarget.isEmpty() && !target.isEmpty()) {
                firstPendingTarget = target;
            }
            if (target.isEmpty() || stock.count(target) <= 0) {
                continue;
            }
            BlockPos chest = nearestChest(level, town, this.resident.blockPosition(), slot, target);
            if (chest != null) {
                this.activeSlot = slot;
                this.chestPos = chest;
                this.done = false;
                return true;
            }
        }
        if (!firstPendingTarget.isEmpty()) {
            this.missingReason(firstPendingTarget);
        }
        this.nextAttemptAt = now + MISSING_RETRY;
        return false;
    }

    @Override
    public boolean canContinueToUse() {
        if (this.done || !(this.resident.level() instanceof ServerLevel level)) {
            return false;
        }
        long now = level.getGameTime();
        if (now < this.nextAttemptAt || !canAct(level)) {
            return false;
        }
        Town town = this.resident.boundTown();
        if (town == null || this.chestPos == null || this.activeSlot == null
                || !town.workshop().containers.contains(this.chestPos.asLong())
                || !level.hasChunkAt(this.chestPos)
                || JobKit.containerAt(level, this.chestPos) == null) {
            return false;
        }
        ArmoryOrders.Setup setup = ArmoryOrders.get(level).get(town.id(), this.resident.getUUID());
        if (setup == null) {
            return false;
        }
        String target = setup.target(this.activeSlot);
        if (target.isEmpty()) {
            return false;
        }
        ItemStack current = this.resident.getItemBySlot(this.activeSlot.equipmentSlot());
        String currentId = current.isEmpty() ? "" : ArmoryOrders.itemId(current.getItem());
        if (currentId.equals(target) || ArmoryOrders.carried(resident, activeSlot, target)
                || ArmoryOrders.preventsArmorChange(current)) {
            return false;
        }
        return true;
    }

    @Override
    public void start() {
        this.done = false;
        this.workstation.reset();
        this.clearReason();
    }

    @Override
    public void stop() {
        this.workstation.reset();
        this.resident.getNavigation().stop();
        if (this.resident.level() instanceof ServerLevel level) {
            this.nextAttemptAt = Math.max(this.nextAttemptAt, level.getGameTime() + STOP_RETRY);
        }
        this.chestPos = null;
        this.activeSlot = null;
        this.done = false;
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void tick() {
        if (this.done || this.chestPos == null || this.activeSlot == null) {
            return;
        }
        if (!(this.resident.level() instanceof ServerLevel level)) {
            this.done = true;
            return;
        }
        long now = level.getGameTime();
        if (!canContinueToUse()) {
            return;
        }
        NavOps.Nav nav = this.workstation.approach(this.resident, this.chestPos, REACH, Speeds.normal());
        if (nav == NavOps.Nav.MOVING) {
            return;
        }
        if (nav == NavOps.Nav.STUCK) {
            this.pathReason();
            this.finish(now + MISSING_RETRY);
            return;
        }
        if (!NavOps.canInteract(this.resident, this.chestPos, REACH)) {
            this.pathReason();
            this.finish(now + STOP_RETRY);
            return;
        }
        Town town = this.resident.boundTown();
        if (town == null) {
            this.finish(now + MISSING_RETRY);
            return;
        }
        ArmoryOrders orders = ArmoryOrders.get(level);
        orders.pruneResident(this.resident);
        ArmoryOrders.Setup setup = orders.get(town.id(), this.resident.getUUID());
        if (setup == null) {
            this.clearReason();
            this.finish(now + STOP_RETRY);
            return;
        }
        String target = setup.target(this.activeSlot);
        if (target.isEmpty()) {
            this.clearReason();
            this.finish(now + STOP_RETRY);
            return;
        }
        ItemStack current = this.resident.getItemBySlot(this.activeSlot.equipmentSlot());
        String currentId = current.isEmpty() ? "" : ArmoryOrders.itemId(current.getItem());
        if (currentId.equals(target) || ArmoryOrders.carried(resident, activeSlot, target)
                || ArmoryOrders.preventsArmorChange(current)) {
            this.clearReason();
            this.finish(now + SWAP_COOLDOWN);
            return;
        }
        if (trySwapAt(level, town, this.resident, this.activeSlot, target, this.chestPos)) {
            this.clearReason();
            this.resident.containerFxOpenThenClose(level, this.chestPos, 10);
            this.resident.onEquipChanged();
            this.finish(now + SWAP_COOLDOWN);
        } else {
            var source = WorkshopInventory.loadedContainer(level, town, this.chestPos);
            if (!current.isEmpty() && this.tracked() && source != null && containsTarget(source, this.activeSlot, target)) {
                WorkReasons.set(this.resident, WorkReasons.reason("storage"));
            } else {
                this.missingReason(target);
            }
            this.finish(now + MISSING_RETRY);
        }
    }

    private void finish(long next) {
        this.nextAttemptAt = Math.max(this.nextAttemptAt, next);
        this.done = true;
        this.resident.getNavigation().stop();
        this.workstation.reset();
    }

    private boolean canAct(ServerLevel level) {
        if (WarriorDuty.errandsBlocked(this.resident)
                || EquipmentRepairCoordinator.customerBusy(level,this.resident.getUUID())
                || EquipmentRepairCoordinator.blacksmithBusy(level,this.resident.getUUID())) return false;
        if (!this.resident.isAlive() || this.resident.isRemoved() || this.resident.isDeadOrDying()
                || this.resident.isNoAi() || this.resident.localDutyBlocked()) {
            return false;
        }
        if (this.resident.isSleeping() || this.resident.isSleepRoutineActive()
                || this.resident.isPassenger() || this.resident.isUsingItem()
                || this.resident.isForaging() || this.resident.getBookkeeperFindTarget() != null) {
            return false;
        }
        if (this.resident.isUnderThreat() || this.resident.getTarget() != null
                || this.resident.getLastHurtByMob() != null || this.resident.hurtTime > 0) {
            return false;
        }
        if (this.resident.isOnFire() || this.resident.isInLava() || this.resident.isInWaterOrBubble()
                || this.resident.isShelterHazardEscaping()
                || this.resident.isWorkerVisual() || this.resident.isScholarVisual()
                || this.resident.workIconId() != 0) {
            return false;
        }
        if (this.resident.getLeisureGoal() != null && this.resident.getLeisureGoal().isReadingNow()) {
            return false;
        }
        for (var player : level.players()) {
            if (player.containerMenu instanceof ResidentMenu menu && menu.getResident() == this.resident) {
                return false;
            }
        }
        // Temporary borrowed items (books, drinks, bottles, bowls, tools) stay untouched.
        ItemStack main = this.resident.getMainHandItem();
        if (!main.isEmpty() && ArmoryOrders.slotFor(main) == null) {
            return false;
        }
        ItemStack off = this.resident.getOffhandItem();
        return off.isEmpty() || ArmoryOrders.slotFor(off) != null;
    }

    private static List<ArmoryOrders.Slot> pendingSlots(Resident resident, ArmoryOrders.Setup setup) {
        List<ArmoryOrders.Slot> pending = new ArrayList<>();
        for (ArmoryOrders.Slot slot : ArmoryOrders.Slot.values()) {
            String target = setup.target(slot);
            if (target.isEmpty()) {
                continue;
            }
            ItemStack current = resident.getItemBySlot(slot.equipmentSlot());
            String currentId = current.isEmpty() ? "" : ArmoryOrders.itemId(current.getItem());
            if (!currentId.equals(target) && !ArmoryOrders.carried(resident, slot, target)
                    && !ArmoryOrders.preventsArmorChange(current)) {
                pending.add(slot);
            }
        }
        return pending;
    }

    @Nullable
    private static BlockPos nearestChest(ServerLevel level, Town town, BlockPos from,
                                         ArmoryOrders.Slot slot, String targetId) {
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (BlockPos pos : WorkshopInventory.positions(town)) {
            double distance = pos.distSqr(from);
            if (distance >= bestDistance || !level.hasChunkAt(pos)) {
                continue;
            }
            Container container = WorkshopInventory.loadedContainer(level, town, pos);
            if (container == null || !containsTarget(container, slot, targetId)) {
                continue;
            }
            best = pos;
            bestDistance = distance;
        }
        return best;
    }

    private static boolean containsTarget(Container container, ArmoryOrders.Slot slot, String targetId) {
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack stack = container.getItem(i);
            if (!stack.isEmpty() && ArmoryOrders.itemId(stack.getItem()).equals(targetId)
                    && ArmoryOrders.slotFor(stack) == slot) {
                return true;
            }
        }
        return false;
    }

    /** Attempts one atomic loadout swap for the given slot using any loaded registered chest. */
    public static boolean trySwap(ServerLevel level, Town town, Resident resident,
                                  ArmoryOrders.Slot slot, String targetItemId) {
        return trySwapAt(level, town, resident, slot, targetItemId, null);
    }

    private static boolean trySwapAt(ServerLevel level, Town town, Resident resident,
                                     ArmoryOrders.Slot slot, String targetItemId,
                                     @Nullable BlockPos onlyChest) {
        if (level == null || town == null || resident == null || slot == null || targetItemId == null
                || targetItemId.isBlank() || level.isClientSide() || resident.level() != level) {
            return false;
        }
        if (WarriorDuty.errandsBlocked(resident) || !resident.isAlive() || resident.isRemoved()
                || resident.getIdentity().isForeignVisitor()
                || !town.id().equals(resident.getIdentity().townId())
                || !town.dimension().equals(level.dimension().location().toString())
                || !ArmoryOrders.validTarget(slot, targetItemId)) {
            return false;
        }
        EquipmentSlot equipmentSlot = slot.equipmentSlot();
        ItemStack current = resident.getItemBySlot(equipmentSlot);
        String currentId = current.isEmpty() ? "" : ArmoryOrders.itemId(current.getItem());
        if (currentId.equals(targetItemId) || ArmoryOrders.carried(resident, slot, targetItemId)
                || ArmoryOrders.preventsArmorChange(current)) {
            return false;
        }

        BlockPos chestPos = onlyChest;
        Container container = null;
        int sourceSlot = -1;
        if (chestPos != null) {
            if (!town.workshop().containers.contains(chestPos.asLong()) || !level.hasChunkAt(chestPos)) {
                return false;
            }
            container = WorkshopInventory.loadedContainer(level, town, chestPos);
            if (container != null) {
                sourceSlot = findTargetSlot(container, slot, targetItemId);
            }
        } else {
            for (BlockPos pos : WorkshopInventory.positions(town)) {
                if (!level.hasChunkAt(pos)) {
                    continue;
                }
                Container candidate = WorkshopInventory.loadedContainer(level, town, pos);
                if (candidate == null) {
                    continue;
                }
                int found = findTargetSlot(candidate, slot, targetItemId);
                if (found >= 0) {
                    chestPos = pos;
                    container = candidate;
                    sourceSlot = found;
                    break;
                }
            }
        }
        if (container == null || sourceSlot < 0 || chestPos == null) {
            return false;
        }

        ItemStack sourceBefore = container.getItem(sourceSlot).copy();
        if (sourceBefore.isEmpty() || !ArmoryOrders.itemId(sourceBefore.getItem()).equals(targetItemId)) {
            return false;
        }
        boolean needStore = !current.isEmpty();
        int destination = -1;
        if (needStore) {
            for (int i = 0; i < container.getContainerSize(); i++) {
                if (i == sourceSlot) {
                    continue;
                }
                if (canAccept(container, i, current)) {
                    destination = i;
                    break;
                }
            }
            if (destination < 0 && sourceBefore.getCount() <= 1
                    && current.getCount() <= Math.min(container.getMaxStackSize(current), current.getMaxStackSize())
                    && container.canPlaceItem(sourceSlot, current)) {
                destination = sourceSlot;
            }
            if (destination < 0) {
                return false;
            }
        }

        ItemStack currentBefore = current.copy();
        ItemStack destinationBefore = destination >= 0 && destination != sourceSlot
                ? container.getItem(destination).copy() : ItemStack.EMPTY;
        boolean sourceChanged = false;
        boolean destinationChanged = false;
        boolean residentChanged = false;
        try {
            sourceChanged = true;
            ItemStack removed = container.removeItem(sourceSlot, 1);
            ItemStack remainder = container.getItem(sourceSlot);
            int left = sourceBefore.getCount() - 1;
            if (removed.getCount() != 1 || !ItemStack.isSameItemSameComponents(removed, sourceBefore)
                    || (left == 0 ? !remainder.isEmpty() : remainder.getCount() != left
                    || !ItemStack.isSameItemSameComponents(remainder, sourceBefore))) {
                rollback(container, resident, equipmentSlot, sourceSlot, sourceBefore,
                        destination, destinationBefore, currentBefore, sourceChanged, false, false);
                return false;
            }
            if (needStore) {
                if (!placeInto(container, destination, currentBefore)) {
                    rollback(container, resident, equipmentSlot, sourceSlot, sourceBefore,
                            destination, destinationBefore, currentBefore,
                            sourceChanged, destinationChanged, residentChanged);
                    return false;
                }
                destinationChanged = true;
            }
            resident.setItemSlot(equipmentSlot, removed.copy());
            residentChanged = true;
            ItemStack installed = resident.getItemBySlot(equipmentSlot);
            if (!ItemStack.isSameItemSameComponents(installed, removed)
                    || installed.getCount() != removed.getCount()) {
                rollback(container, resident, equipmentSlot, sourceSlot, sourceBefore,
                        destination, destinationBefore, currentBefore,
                        sourceChanged, destinationChanged, residentChanged);
                return false;
            }
            container.setChanged();
            return true;
        } catch (RuntimeException failure) {
            rollback(container, resident, equipmentSlot, sourceSlot, sourceBefore,
                    destination, destinationBefore, currentBefore,
                    sourceChanged, destinationChanged, residentChanged);
            return false;
        }
    }

    private static void rollback(Container container, Resident resident, EquipmentSlot equipmentSlot,
                                 int sourceSlot, ItemStack sourceBefore,
                                 int destination, ItemStack destinationBefore,
                                 ItemStack currentBefore,
                                 boolean sourceChanged, boolean destinationChanged,
                                 boolean residentChanged) {
        if (residentChanged || !resident.getItemBySlot(equipmentSlot).isEmpty()
                || !currentBefore.isEmpty()) {
            resident.setItemSlot(equipmentSlot, currentBefore.copy());
        }
        if (destination >= 0 && destination != sourceSlot) {
            restore(container, destination, destinationBefore);
        }
        if (sourceChanged) {
            restore(container, sourceSlot, sourceBefore);
        }
        container.setChanged();
    }

    private static void restore(Container container, int slot, ItemStack stack) {
        container.setItem(slot, stack.isEmpty() ? ItemStack.EMPTY : stack.copy());
    }

    private static int findTargetSlot(Container container, ArmoryOrders.Slot slot, String targetItemId) {
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack stack = container.getItem(i);
            if (!stack.isEmpty() && ArmoryOrders.itemId(stack.getItem()).equals(targetItemId)
                    && ArmoryOrders.slotFor(stack) == slot) {
                return i;
            }
        }
        return -1;
    }

    private static boolean canAccept(Container container, int slot, ItemStack stack) {
        if (stack.isEmpty() || !container.canPlaceItem(slot, stack.copy())) return false;
        ItemStack existing = container.getItem(slot);
        int space = Math.min(container.getMaxStackSize(stack), stack.getMaxStackSize()) - existing.getCount();
        return space >= stack.getCount() && (existing.isEmpty() || ItemStack.isSameItemSameComponents(existing, stack));
    }

    private static boolean placeInto(Container container, int slot, ItemStack stack) {
        if (slot < 0 || slot >= container.getContainerSize() || !canAccept(container, slot, stack)) return false;
        int total = container.getItem(slot).getCount() + stack.getCount();
        ItemStack combined = stack.copyWithCount(total);
        container.setItem(slot, combined);
        ItemStack placed = container.getItem(slot);
        return placed.getCount() == total && ItemStack.isSameItemSameComponents(placed, stack);
    }
}
