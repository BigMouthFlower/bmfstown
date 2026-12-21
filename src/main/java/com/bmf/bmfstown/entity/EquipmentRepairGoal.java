package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.town.ArmoryOrders;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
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
    private int worked,required,heatStage;
    private String heat;
    private BlockPos heatStation;
    private net.minecraft.nbt.CompoundTag workNote;
    private boolean idleAnvilReason;
    private long nextAnvilCheck;

    private boolean isWorkingSmith() {
        return this.self != null && this.self.getProfession() == ProfessionType.BLACKSMITH;
    }

    private void setReason(Component reason) {
        this.idleAnvilReason = false;
        if (this.isWorkingSmith()) {
            WorkReasons.set(this.self, reason);
        }
    }

    private void clearReason() {
        this.idleAnvilReason = false;
        if (this.isWorkingSmith()) {
            WorkReasons.clear(this.self);
        }
    }

    private void reasonPath(Component station) {
        this.setReason(WorkReasons.reason("path", station));
    }

    private void reasonMissing(ItemStack material) {
        Component name = material == null || material.isEmpty()
                ? Component.translatable("work.bmfstown.label.repair_material")
                : material.getHoverName();
        this.setReason(WorkReasons.reason("missing", WorkReasons.counted(name, 1)));
    }

    private static Component stationLabel(SmithWork.Station station) {
        return switch (station) {
            case ANVIL, COOL -> net.minecraft.world.level.block.Blocks.ANVIL.getName();
            case FURNACE -> net.minecraft.world.level.block.Blocks.BLAST_FURNACE.getName();
            case CAULDRON -> net.minecraft.world.level.block.Blocks.WATER_CAULDRON.getName();
            case TABLE -> net.minecraft.world.level.block.Blocks.SMITHING_TABLE.getName();
        };
    }

    // ==========================================================
    // Called from mounted AI because vanilla may not run the rider's MOVE goals normally.
    // Riding never consumes or transfers equipment. Only an authorized, stocked, fully
    // reserved job can cause an otherwise safe warrior to step off their own town mount.
    public static boolean reserveBeforeDismount(Resident rider) {
        if (!(rider.level() instanceof ServerLevel level)||!rider.isWarrior()||!rider.isPassenger()
                ||!EquipmentRepairRules.safe(rider,true)||Math.floorMod(rider.tickCount+rider.getId(),EquipmentRepairRules.SCAN_INTERVAL_TICKS)!=0)return false;
        Town town=rider.boundTown();
        if(town==null||!ArmoryOrders.repairEnabled(level,town.id(),rider.getUUID()))return false;
        var mount=rider.getVehicle();
        boolean own=mount instanceof net.minecraft.world.entity.animal.Wolf w && com.bmf.bmfstown.pet.KnightDogs.mount(rider)==w
                || mount instanceof net.minecraft.world.entity.animal.horse.Horse h && h.getUUID().equals(com.bmf.bmfstown.mount.StableHerd.get(level).horseOf(rider));
        if(!own||EquipmentRepairCoordinator.byCustomer(level,rider.getUUID())!=null)return false;
        var plan=SmithRepairProgress.next(level,town,rider);
        if(plan==null||!SmithRepairProgress.canStart(level,town,rider,plan,true))return false;
        var reserved=EquipmentRepairCoordinator.create(level,town.id(),plan.anvilPos(),rider.getUUID(),plan.blacksmithId(),plan.slot(),plan.expected());
        if(reserved==null)return false;
        rider.stopRiding();
        if(rider.isPassenger()){EquipmentRepairCoordinator.release(level,reserved);return false;}
        return true;
    }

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
                long now = level.getGameTime();
                if (now >= this.nextAnvilCheck) {
                    this.nextAnvilCheck = now + EquipmentRepairRules.SCAN_INTERVAL_TICKS;
                    if (EquipmentRepairRules.findTownAnvils(level, town).isEmpty()) {
                        this.setReason(WorkReasons.reason("station",
                                net.minecraft.world.level.block.Blocks.ANVIL.getName()));
                        this.idleAnvilReason = true;
                    } else if (this.idleAnvilReason) {
                        this.clearReason();
                    }
                }
                return false;
            }
            if (!sessionValid(level, assigned, this.self, false)) {
                Town assignedTown = this.self.boundTown();
                if (assignedTown != null
                        && !EquipmentRepairRules.isValidAnvil(level, assignedTown, assigned.anvilPos())) {
                    this.setReason(WorkReasons.reason("station",
                            net.minecraft.world.level.block.Blocks.ANVIL.getName()));
                }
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
            if(sessionValid(level,orphan,this.self,true)){this.pendingPlan=null;return true;}
            EquipmentRepairCoordinator.release(level, orphan);
        }
        var candidate = SmithRepairProgress.next(level, town, self);
        if (candidate == null) {
            this.pendingPlan = null;
            this.retryAt = now + EquipmentRepairRules.SCAN_INTERVAL_TICKS;
            return false;
        }
        this.pendingPlan = candidate;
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
        worked=required=heatStage=0; heat=null; heatStation=null; workNote=null;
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
                    Town assignedTown = this.self.boundTown();
                    if (assignedTown != null
                            && !EquipmentRepairRules.isValidAnvil(level, assignedTown, assigned.anvilPos())) {
                        this.setReason(WorkReasons.reason("station",
                                net.minecraft.world.level.block.Blocks.ANVIL.getName()));
                    }
                    EquipmentRepairCoordinator.release(level, assigned);
                }
                this.session = null;
                this.aborted = true;
                return;
            }
            this.clearReason();
            this.session = assigned;
            if (level.getEntity(assigned.customerId()) instanceof Resident customer) {
                workNote=SmithRepairProgress.match(level,customer,assigned);
                if (workNote!=null && workNote.getInt("Total")>0) {
                    required=workNote.getInt("Total");
                    String op=workNote.getString("Heat");
                    heat=("temper".equals(op)||"quench".equals(op)) ? op : null;
                    int count=heat==null?1:SmithWork.steps(SmithWork.op(heat)).size();
                    heatStage=Math.clamp(workNote.getInt("Stage"),0,count-1);
                    worked=Math.clamp(workNote.getInt("Worked"),0,Math.max(0,SmithWork.span(required,heatStage,count)-1));
                }
            }
            this.session.touch(false, now);
            return;
        }

        this.customerRole = true;
        EquipmentRepairRules.CustomerPlan plan = this.pendingPlan;
        this.pendingPlan = null;
        if(plan==null) {
            var reserved=EquipmentRepairCoordinator.byCustomer(level,self.getUUID());
            if(reserved!=null&&sessionValid(level,reserved,self,true)){this.session=reserved;reserved.touch(true,now);return;}
        }
        Town town = this.self.boundTown();
        if (town == null || plan == null
                || !(level.getEntity(plan.blacksmithId()) instanceof Resident smith)
                || !SmithRepairProgress.canStart(level,town,self,plan,false)) {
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
        if (!this.customerRole && !this.aborted) {
            this.clearReason();
        }
        if(!customerRole)SmithWork.clearIcon(self);
        releaseHeat();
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
        if(heat!=null){tickHeat(level);return;}
        BlockPos anvil = this.session.anvilPos();
        // Every production heartbeat needs the leased, unobstructed operator position.
        // Customers wait within normal reach; they must not reserve the smith's machine.
        var nav = approach.work(self, anvil, EquipmentRepairRules.INTERACT_RANGE, Config.STROLL_SPEED.get());
        arrived = nav == NavOps.Nav.ARRIVED && approach.operating();
        session.markArrived(false, arrived);
        if (!arrived) {
            SmithWork.clearIcon(self);
            if (nav == NavOps.Nav.STUCK) {
                this.reasonPath(net.minecraft.world.level.block.Blocks.ANVIL.getName());
                abort(level, EquipmentRepairRules.SCAN_INTERVAL_TICKS);
            }
            return;
        }
        this.clearReason();
        if (!this.session.customerArrived() || !this.session.blacksmithArrived()) {
            SmithWork.clearIcon(self);
            return;
        }
        Resident customer = level.getEntity(this.session.customerId()) instanceof Resident r ? r : null;
        if (customer == null) {
            this.abort(level, 40);
            return;
        }
        if (required==0) {
            required=SmithWork.ticks(SmithWork.Op.REPAIR,this.session.expected(),this.self);
            workNote=SmithRepairProgress.start(level,customer,session,null,required);
        }
        com.bmf.bmfstown.leisure.SharedPresence.worked(self, anvil);
        SmithWork.present(level,self,anvil,SmithWork.Op.REPAIR,SmithWork.Station.ANVIL,worked,session.expected(),required-worked);
        if(++worked<required) { workNote.putInt("Worked",worked); return; }
        EquipmentRepairRules.Transaction tx = EquipmentRepairRules.completeRepair(
                level, this.session.townId(), anvil, customer, this.self,
                this.session.slot(), this.session.expected());
        if (tx.success()) {
            this.clearReason();
            SmithRepairProgress.clear(customer,session.slot());
            SmithWork.finishSound(level,self,anvil);
            ItemStack repaired=EquipmentRepairRules.stackAt(customer,this.session.slot());
            String chosen=SmithWork.allowed(self,"temper")?"temper":SmithWork.allowed(self,"quench")?"quench":null;
            if(chosen!=null && com.bmf.bmfstown.smith.SmithGear.supports(repaired,chosen) && SmithFacilities.missing(self,chosen).isEmpty()){
                this.session.expectRepaired(repaired);
                heat=chosen; worked=heatStage=0;required=SmithWork.orderTicks(self,heat,repaired);
                workNote=SmithRepairProgress.start(level,customer,session,heat,required);
                SmithWork.clearIcon(self);this.approach.reset();return;
            }
        } else if (tx.outcome() == EquipmentRepairRules.Outcome.NO_MATERIALS) {
            this.reasonMissing(EquipmentRepairRules.missingRepairMaterial(session.expected()));
        } else if (tx.outcome() == EquipmentRepairRules.Outcome.INVALID) {
            Town repairTown = self.boundTown();
            if (repairTown == null
                    || !EquipmentRepairRules.isValidAnvil(level, repairTown, session.anvilPos())) {
                this.setReason(WorkReasons.reason("station",
                        net.minecraft.world.level.block.Blocks.ANVIL.getName()));
            }
        }
        this.finish(level, tx.success() ? 10 : EquipmentRepairRules.SCAN_INTERVAL_TICKS);
    }

    private void tickHeat(ServerLevel level) {
        Resident customer=level.getEntity(session.customerId()) instanceof Resident r?r:null;
        if(customer==null || self.boundTown()==null){finish(level,10);return;}
        if (!session.customerArrived()) { SmithWork.clearIcon(self); return; }
        if (!SmithWork.allowed(self,heat)) {
            var need = SmithWork.requirement(SmithWork.op(heat));
            Component perk = need == null
                    ? Component.translatable("work.bmfstown.label.repair_material")
                    : Component.translatable(need.translation());
            this.setReason(WorkReasons.reason("perk", perk));
            finish(level,10);
            return;
        }
        var op=SmithWork.op(heat);var steps=SmithWork.steps(op);var type=steps.get(heatStage);
        if(heatStation==null){
            heatStation=SmithFacilities.nearest(level,self.boundTown(),self,type);
            if(heatStation==null){
                this.setReason(SmithFacilities.unavailable(level,self,type));
                finish(level,10);
                return;
            }
        }
        if(!SmithFacilities.registered(level,self.boundTown(),heatStation,type)){
            this.setReason(WorkReasons.reason("station", stationLabel(type)));
            releaseHeat();finish(level,10);return;
        }
        if(SmithFacilities.occupied(level,heatStation,self)){
            this.setReason(WorkReasons.reason("busy", stationLabel(type)));
            releaseHeat();finish(level,10);return;
        }
        WorkshopClaims.put(level,heatStation.asLong(),self.getUUID());
        var nav=approach.work(self,heatStation,EquipmentRepairRules.INTERACT_RANGE,Config.STROLL_SPEED.get());
        if(nav==NavOps.Nav.STUCK){
            this.reasonPath(stationLabel(type));
            releaseHeat();finish(level,10);return;
        }
        if(nav!=NavOps.Nav.ARRIVED || !approach.operating()){SmithWork.clearIcon(self);return;}
        this.clearReason();
        var lastStation=heatStation;
        int span=SmithWork.span(required,heatStage,steps.size());
        com.bmf.bmfstown.leisure.SharedPresence.worked(self, heatStation);
        SmithWork.present(level,self,heatStation,op,type,worked,session.expected(),heatStage==steps.size()-1 ? span-worked : Integer.MAX_VALUE);
        if(++worked<span){workNote.putInt("Worked",worked);return;}
        worked=0;releaseHeat();approach.reset();
        if(++heatStage<steps.size()){workNote.putInt("Stage",heatStage);workNote.putInt("Worked",0);return;}
        if (EquipmentRepairRules.stillMatches(customer,session.slot(),session.expected())
                && com.bmf.bmfstown.smith.SmithGear.install(EquipmentRepairRules.stackAt(customer,session.slot()),heat,ItemStack.EMPTY,level.registryAccess())) {
            com.bmf.bmfstown.workmanship.WorkCredit.processed(self,EquipmentRepairRules.stackAt(customer,session.slot()),heat);
            SmithWork.awardCompletion(self, op);
            SmithWork.finishSound(level,self,lastStation);
            this.clearReason();
        }
        SmithRepairProgress.clear(customer,session.slot());
        finish(level,10);
    }
    private void releaseHeat(){if(heatStation!=null)SmithWork.clearIcon(self);if(heatStation!=null&&self.level() instanceof ServerLevel level){WorkshopClaims.release(level,heatStation.asLong(),self.getUUID());heatStation=null;}}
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
        // Active travelling and working participants renew their own coordinator heartbeat.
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
