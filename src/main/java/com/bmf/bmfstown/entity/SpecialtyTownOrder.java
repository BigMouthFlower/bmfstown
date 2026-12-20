package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownProduction;
import com.bmf.bmfstown.town.WorkshopInventory;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;

import java.util.function.ToIntFunction;

final class SpecialtyTownOrder {
    private final Resident resident;
    private final ProfessionType profession;
    private TownProduction.Order order;
    private Town town;

    SpecialtyTownOrder(Resident resident, ProfessionType profession) {
        this.resident = resident;
        this.profession = profession;
    }

    boolean active() { return order != null; }
    boolean open() { return active() && order.open(); }
    String key() { return active() ? order.product() : resident.getJobState().orderItem(); }
    int reserved() { return order.reserved(resident.getUUID()); }
    boolean hasCargo() { return !resident.townOrderCargo().isEmpty(); }

    boolean claim(ServerLevel level, ToIntFunction<TownProduction.Order> capacity) {
        town = resident.boundTown();
        if (town == null) {
            return false;
        }
        var job = resident.getJobState();
        var data = TownProduction.get(level);
        order = data.assigned(town.id(), resident.getUUID());
        if (order != null && TownProduction.professionFor(order.product()) != profession) {
            data.report(order, "profession", WorkReasons.reason("profession"));
            order = null;
            return false;
        }
        if (hasCargo()) {
            if (order == null || !order.id().equals(job.townOrderId()) || !town.id().equals(job.townOrderTown())) {
                return false;
            }
            data.stage(order, resident.getUUID(), cargoCount());
            return true;
        }
        if (!job.takesTownOrders() || !job.workerEnabled()) {
            return false;
        }
        if (order == null && data.hasBookkeeper(town.id(), level.getGameTime())) {
            order = data.claim(town.id(), resident.getUUID(), resident.getName().getString(), candidate ->
                    TownProduction.professionFor(candidate.product()) == profession ? capacity.applyAsInt(candidate) : 0);
        }
        if (order == null) {
            return false;
        }
        if (!shouldProduce()) {
            release(level);
            return false;
        }
        job.setTownOrder(town.id(), order.id());
        return true;
    }

    boolean canContinue() {
        return active() && town.id().equals(resident.getIdentity().townId())
                && (hasCargo() || shouldProduce());
    }

    boolean shouldProduce() {
        return open() && resident.getJobState().takesTownOrders() && resident.getJobState().workerEnabled()
                && (!order.automatic() || reserved() > cargoCount());
    }

    int remainingCrafts(int yield) {
        int units = reserved() - cargoCount();
        return Math.max(0, (units + yield - 1) / yield);
    }

    private int cargoCount() {
        return resident.townOrderCargo().stream().mapToInt(ItemStack::getCount).sum();
    }

    void report(ServerLevel level, String status) {
        if (active()) {
            TownProduction.get(level).report(order, status);
        }
    }

    void report(ServerLevel level, String status, Component reason) {
        if (active()) {
            TownProduction.get(level).report(order, status, reason);
        }
    }

    void clearReport(ServerLevel level) {
        if (active()) {
            TownProduction.get(level).clearReport(order);
        }
    }

    void release(ServerLevel level) {
        if (active()) {
            TownProduction.get(level).release(town.id(), order, resident.getUUID());
            resident.getJobState().setTownOrder(null, null);
            order = null;
        }
    }

    void produce(ServerLevel level, ItemStack item) {
        if (active()) {
            resident.townOrderCargo().add(item);
            if (order.automatic()) {
                TownProduction.get(level).stage(order, resident.getUUID(), cargoCount());
            }
        } else {
            resident.getInventory().addItem(item);
        }
    }

    BlockPos output(ServerLevel level, BlockPos origin) {
        return JobKit.nearest(level, WorkshopInventory.positions(town).stream()
                        .filter(pos -> level.hasChunkAt(pos) && !NavOps.blocked(resident, pos)).toList(),
                origin, resident, box -> resident.townOrderCargo().stream().anyMatch(item -> hasSpace(box, item)));
    }

    private static boolean hasSpace(Container box, ItemStack item) {
        for (int slot = 0; slot < box.getContainerSize(); slot++) {
            ItemStack existing = box.getItem(slot);
            if (box.canPlaceItem(slot, item) && (existing.isEmpty()
                    || ItemStack.isSameItemSameComponents(existing, item) && existing.getCount() < existing.getMaxStackSize())) {
                return true;
            }
        }
        return false;
    }

    Container container(ServerLevel level, BlockPos pos) {
        return WorkshopInventory.loadedContainer(level, town, pos);
    }

    int deliver(ServerLevel level, Container output) {
        int moved = WorkerGoal.unloadOrderCargo(output, resident.townOrderCargo());
        TownProduction.get(level).deliver(order, resident.getUUID(), moved);
        return moved;
    }
}
