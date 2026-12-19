package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.town.ArmoryOrders;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.EnumSet;
import java.util.UUID;

/**
 * Equipment maintenance for a town's residents and idle blacksmith.
 *
 * <p>The customer keeps the damaged original stack in its slot and walks to
 * an anvil adjacent to a registered workshop chest. The idle same-town
 * blacksmith walks to the same anvil. Only when both are actually there is
 * the final permission, identity, equipment and material check repeated and
 * one atomic vanilla repair transaction applied. No item is transferred into
 * goal fields, so cancellation, death, saving/reloading, equipment swaps and
 * contention cannot duplicate or swallow anything.
 */
public class EquipmentRepairGoal extends Goal {

    @Nullable
    private final Resident self;

    /** Exposed for the single-line registration in Resident.registerGoals. */
    public EquipmentRepairGoal(Resident self) {
        this.self = self;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    private final WorkstationApproach approach = new WorkstationApproach();
    @Nullable
    private EquipmentRepairRules.CustomerPlan pendingPlan;
    @Nullable
    private EquipmentRepairCoordinator.Session session;
    private boolean customerRole;
    private boolean arrived;
    private boolean aborted;
    private long retryAt;

    // ==========================================================
    //  Server snapshot status
    // ==========================================================

    /**
     * Status component for server-side snapshots/UI. Never loads chunks and
     * never mutates a session or inventory.
     */
    public static Component status(@Nullable Resident resident) {
        if (resident == null || !(resident.level() instanceof ServerLevel level)
                || level.isClientSide()) {
            return EquipmentRepairRules.Status.UNKNOWN.component();
        }
        EquipmentRepairCoordinator.Session live = null;
        boolean liveCustomer = false;
        var byCustomer = EquipmentRepairCoordinator.byCustomer(level, resident.getUUID());
        var byBlacksmith = EquipmentRepairCoordinator.byBlacksmith(level, resident.getUUID());
        if (byCustomer != null && byCustomer.hasCustomer(resident.getUUID())) {
            live = byCustomer;
            liveCustomer = true;
        } else if (byBlacksmith != null && byBlacksmith.hasBlacksmith(resident.getUUID())) {
            live = byBlacksmith;
        }
        if (live != null && !live.closed()
                && sessionValid(level, live, resident, liveCustomer)) {
            if (liveCustomer) {
                if (!live.customerArrived()) {
                    return EquipmentRepairRules.Status.GOING_TO_ANVIL.component();
                }
                if (!live.blacksmithArrived()) {
                    return EquipmentRepairRules.Status.WAITING_BLACKSMITH.component();
                }
                return EquipmentRepairRules.Status.REPAIRING.component();
            }
            if (!live.blacksmithArrived()) {
                return EquipmentRepairRules.Status.SMITH_GOING.component();
            }
            if (!live.customerArrived()) {
                return EquipmentRepairRules.Status.WAITING_CUSTOMER.component();
            }
            return EquipmentRepairRules.Status.REPAIRING.component();
        }
        return EquipmentRepairRules.probeStatus(resident).component();
    }

    // ==========================================================
    //  Goal lifecycle
    // ==========================================================

    @Override
    public boolean canUse() {
        if (this.self == null || !(this.self.level() instanceof ServerLevel level)
                || level.isClientSide() || this.self.getIdentity().isForeignVisitor()) {
            return false;
        }
        if (!EquipmentRepairRules.safeToParticipate(this.self)) {
            if (this.self.getProfession() == ProfessionType.BLACKSMITH) {
                EquipmentRepairCoordinator.Session assigned =
                        EquipmentRepairCoordinator.byBlacksmith(level, this.self.getUUID());
                if (assigned != null) {
                    EquipmentRepairCoordinator.release(level, assigned);
                }
            }
            return false;
        }
        Town town = this.self.boundTown();
        if (town == null) {
            return false;
        }
        if (this.self.getProfession() == ProfessionType.BLACKSMITH) {
            EquipmentRepairCoordinator.Session assigned =
                    EquipmentRepairCoordinator.byBlacksmith(level, this.self.getUUID());
            if (assigned == null || assigned.closed()) {
                return false;
            }
            if (!sessionValid(level, assigned, this.self, false)) {
                EquipmentRepairCoordinator.release(level, assigned);
                return false;
            }
            return true;
        }

        long now = level.getGameTime();
        if (!ArmoryOrders.repairEnabled(level, town.id(), this.self.getUUID())) {
            return false;
        }
        if (now < this.retryAt) {
            return false;
        }
        // A non-running goal must not leave a stale customer session from a
        // reloaded/cancelled entity behind.
        EquipmentRepairCoordinator.Session orphan =
                EquipmentRepairCoordinator.byCustomer(level, this.self.getUUID());
        if (orphan != null) {
            EquipmentRepairCoordinator.release(level, orphan);
        }
        EquipmentRepairRules.PlanResult result =
                EquipmentRepairRules.planCustomer(level, town, this.self);
        if (result.plan() == null) {
            this.pendingPlan = null;
            this.retryAt = now + EquipmentRepairRules.SCAN_INTERVAL_TICKS;
            return false;
        }
        this.pendingPlan = result.plan();
        return true;
    }

    @Override
    public boolean canContinueToUse() {
        if (this.self == null || this.aborted || this.session == null || this.session.closed()) {
            return false;
        }
        if (!(this.self.level() instanceof ServerLevel level) || level.isClientSide()) {
            return false;
        }
        return sessionValid(level, this.session, this.self, this.customerRole);
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void start() {
        this.approach.reset();
        this.arrived = false;
        this.aborted = false;
        if (this.self == null || !(this.self.level() instanceof ServerLevel level)) {
            this.aborted = true;
            return;
        }
        long now = level.getGameTime();
        if (this.self.getProfession() == ProfessionType.BLACKSMITH) {
            this.customerRole = false;
            EquipmentRepairCoordinator.Session assigned =
                    EquipmentRepairCoordinator.byBlacksmith(level, this.self.getUUID());
            if (assigned == null || assigned.closed()
                    || !sessionValid(level, assigned, this.self, false)) {
                if (assigned != null) {
                    EquipmentRepairCoordinator.release(level, assigned);
                }
                this.session = null;
                this.aborted = true;
                return;
            }
            this.session = assigned;
            this.session.touch(false, now);
            return;
        }

        this.customerRole = true;
        EquipmentRepairRules.CustomerPlan plan = this.pendingPlan;
        this.pendingPlan = null;
        Town town = this.self.boundTown();
        if (town == null || plan == null
                || !(level.getEntity(plan.blacksmithId()) instanceof Resident smith)
                || !EquipmentRepairRules.planStillUsable(level, town, this.self, plan)) {
            this.session = null;
            this.aborted = true;
            this.retryAt = now + EquipmentRepairRules.SCAN_INTERVAL_TICKS;
            return;
        }
        EquipmentRepairCoordinator.Session created = EquipmentRepairCoordinator.create(
                level, town.id(), plan.anvilPos(), this.self.getUUID(), smith.getUUID(),
                plan.slot(), plan.expected());
        if (created == null) {
            this.session = null;
            this.aborted = true;
            this.retryAt = now + EquipmentRepairRules.SCAN_INTERVAL_TICKS;
            return;
        }
        this.session = created;
        this.session.touch(true, now);
    }

    @Override
    public void stop() {
        ServerLevel level = this.self != null && this.self.level() instanceof ServerLevel sl ? sl : null;
        if (level != null && this.session != null) {
            EquipmentRepairCoordinator.release(level, this.session);
        }
        if (level != null && this.customerRole && this.self != null) {
            this.retryAt = Math.max(this.retryAt, level.getGameTime() + 10L);
        }
        this.session = null;
        this.pendingPlan = null;
        this.arrived = false;
        this.aborted = false;
        this.approach.reset();
        if (this.self != null) {
            this.self.getNavigation().stop();
        }
    }

    @Override
    public void tick() {
        if (this.self == null || this.aborted) {
            return;
        }
        if (this.session == null || this.session.closed()) {
            this.aborted = true;
            this.approach.reset();
            this.self.getNavigation().stop();
            return;
        }
        if (!(this.self.level() instanceof ServerLevel level)) {
            this.aborted = true;
            return;
        }
        long now = level.getGameTime();
        this.session.touch(this.customerRole, now);
        if (!sessionValid(level, this.session, this.self, this.customerRole)) {
            this.abort(level, EquipmentRepairRules.SCAN_INTERVAL_TICKS);
            return;
        }
        if (this.customerRole) {
            this.tickCustomer(level);
        } else {
            this.tickBlacksmith(level);
        }
    }

    // ==========================================================
    //  Participant movement / atomic hand-off
    // ==========================================================

    private void tickCustomer(ServerLevel level) {
        BlockPos anvil = this.session.anvilPos();
        if (this.arrived) {
            if (!NavOps.canInteract(this.self, anvil, EquipmentRepairRules.INTERACT_RANGE)) {
                this.arrived = false;
                this.session.markArrived(true, false);
            } else {
                WorkPosition.face(this.self, anvil);
                return;
            }
        }
        NavOps.Nav nav = this.approach.approach(this.self, anvil,
                EquipmentRepairRules.INTERACT_RANGE, Config.STROLL_SPEED.get());
        if (nav == NavOps.Nav.ARRIVED) {
            this.arrived = true;
            this.session.markArrived(true, true);
            WorkPosition.face(this.self, anvil);
        } else if (nav == NavOps.Nav.STUCK) {
            this.abort(level, 40);
        }
    }

    private void tickBlacksmith(ServerLevel level) {
        BlockPos anvil = this.session.anvilPos();
        if (this.arrived) {
            if (!NavOps.canInteract(this.self, anvil, EquipmentRepairRules.INTERACT_RANGE)) {
                this.arrived = false;
                this.session.markArrived(false, false);
            }
        }
        if (!this.arrived) {
            NavOps.Nav nav = this.approach.approach(this.self, anvil,
                    EquipmentRepairRules.INTERACT_RANGE, Config.STROLL_SPEED.get());
            if (nav == NavOps.Nav.ARRIVED) {
                this.arrived = true;
                this.session.markArrived(false, true);
                WorkPosition.face(this.self, anvil);
            } else if (nav == NavOps.Nav.STUCK) {
                this.abort(level, 40);
                return;
            } else {
                return;
            }
        }
        if (!this.session.customerArrived() || !this.session.blacksmithArrived()) {
            return;
        }
        Resident customer = level.getEntity(this.session.customerId()) instanceof Resident r ? r : null;
        if (customer == null) {
            this.abort(level, 40);
            return;
        }
        EquipmentRepairRules.Transaction tx = EquipmentRepairRules.completeRepair(
                level, this.session.townId(), anvil, customer, this.self,
                this.session.slot(), this.session.expected());
        if (tx.success()) {
            level.playSound(null, anvil, SoundEvents.ANVIL_USE, SoundSource.BLOCKS, 1.0F, 1.0F);
            this.self.swing(InteractionHand.MAIN_HAND, true);
        }
        this.finish(level, tx.success() ? 10 : EquipmentRepairRules.SCAN_INTERVAL_TICKS);
    }

    private void abort(ServerLevel level, int cooldown) {
        if (this.session != null) {
            EquipmentRepairCoordinator.release(level, this.session);
        }
        this.session = null;
        this.arrived = false;
        this.aborted = true;
        this.approach.reset();
        if (this.self != null) {
            this.self.getNavigation().stop();
        }
        this.retryAt = level.getGameTime() + cooldown;
    }

    private void finish(ServerLevel level, int cooldown) {
        if (this.session != null) {
            EquipmentRepairCoordinator.release(level, this.session);
        }
        this.session = null;
        this.arrived = false;
        this.aborted = true;
        this.approach.reset();
        if (this.self != null) {
            this.self.getNavigation().stop();
        }
        this.retryAt = level.getGameTime() + cooldown;
    }

    // ==========================================================
    //  Final validation (also used by snapshots)
    // ==========================================================

    private static boolean sessionValid(ServerLevel level,
                                        EquipmentRepairCoordinator.Session session,
                                        Resident actor, boolean customerRole) {
        if (session == null || session.closed() || actor == null
                || actor.level() != level || !actor.isAlive() || actor.isRemoved()) {
            return false;
        }
        if (customerRole ? !session.hasCustomer(actor.getUUID())
                : !session.hasBlacksmith(actor.getUUID())) {
            return false;
        }
        long now = level.getGameTime();
        if (now - session.createdAt() > EquipmentRepairRules.SESSION_TIMEOUT_TICKS) {
            return false;
        }
        EquipmentRepairCoordinator.Session mapped = customerRole
                ? EquipmentRepairCoordinator.byCustomer(level, actor.getUUID())
                : EquipmentRepairCoordinator.byBlacksmith(level, actor.getUUID());
        if (mapped != session) {
            return false;
        }
        if (!(level.getEntity(session.customerId()) instanceof Resident customer)
                || !(level.getEntity(session.blacksmithId()) instanceof Resident blacksmith)) {
            return false;
        }
        if (customer == blacksmith || !customer.isAlive() || !blacksmith.isAlive()
                || customer.isRemoved() || blacksmith.isRemoved()) {
            return false;
        }
        if (customer.getProfession() == ProfessionType.BLACKSMITH
                || blacksmith.getProfession() != ProfessionType.BLACKSMITH) {
            return false;
        }
        if (customer.getIdentity().isForeignVisitor() || blacksmith.getIdentity().isForeignVisitor()) {
            return false;
        }
        UUID townId = session.townId();
        if (!townId.equals(customer.getIdentity().townId())
                || !townId.equals(blacksmith.getIdentity().townId())) {
            return false;
        }
        Town town = TownSaveData.get(level).findTown(townId.toString());
        if (town == null || !town.dimension().equals(level.dimension().location().toString())) {
            return false;
        }
        if (!ArmoryOrders.repairEnabled(level, townId, customer.getUUID())) {
            return false;
        }
        if (!EquipmentRepairRules.safeToParticipate(customer)
                || !EquipmentRepairRules.safeToParticipate(blacksmith)) {
            return false;
        }
        if (!EquipmentRepairRules.stillMatches(customer, session.slot(), session.expected())) {
            return false;
        }
        return EquipmentRepairRules.isValidAnvil(level, town, session.anvilPos());
    }
}
