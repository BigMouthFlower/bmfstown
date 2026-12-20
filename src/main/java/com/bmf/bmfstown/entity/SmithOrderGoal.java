package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.smithing.SmithOrders;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;
import java.util.*;

final class SmithOrderGoal extends Goal {
    private final Resident smith;
    private final WorkstationApproach approach=new WorkstationApproach();
    private static final Set<Resident> ACTIVE=Collections.newSetFromMap(new WeakHashMap<>());
    static boolean busy(Resident r){return ACTIVE.contains(r);}
    @Override public void start(){ACTIVE.add(smith);}
    private BlockPos station;
    private long nextTry;
    private UUID yieldedOrder;
    private boolean readyMilitaryRepair(ServerLevel l){
        var town=smith.boundTown();
        if(!com.bmf.bmfstown.town.HostileEncounters.inPreparation(l,town))return false;
        for(var entry:com.bmf.bmfstown.town.TownResidentDirectory.get(l).warriors(town.id()))if(l.getEntity(entry.id()) instanceof Resident r && r.isWarrior()
                &&town.id().equals(r.getIdentity().townId()) && !r.getIdentity().isForeignVisitor()
                &&EquipmentRepairRules.safeToParticipate(r)
                &&com.bmf.bmfstown.town.ArmoryOrders.repairEnabled(l,town.id(),r.getUUID())){
            var plan=EquipmentRepairRules.planCustomer(l,town,r).plan();
            if(plan!=null&&plan.blacksmithId().equals(smith.getUUID()))return true;
        }
        return false;
    }
    private UUID order;
    private SmithOrders.Recipient recipient;
    private final Map<UUID,Long> deferred=new HashMap<>();
    private BlockPos lastDestination;

    private void serviceCustomer(ServerLevel level) {
        var db=SmithOrders.get(level);
        if (!db.pending(smith,recipient)) { recipient=null; return; }
        var player=recipient.player();
        var dest=player.blockPosition();
        if (smith.distanceToSqr(player)<=9 && smith.hasLineOfSight(player)) {
            smith.getNavigation().stop();
            smith.getLookControl().setLookAt(player,30,30);
            var result=db.deliver(smith,player,recipient.id());
            if (result==SmithOrders.Delivery.NONE) deferred.put(recipient.id(),level.getGameTime()+100);
            recipient=null;
            return;
        }
        // Repath when the customer moves. Unreachable orders stay available for pickup.
        if (lastDestination!=null && !dest.closerThan(lastDestination,2) && smith.tickCount%10==0) {
            smith.getNavigation().stop();
            lastDestination=null;
        }
        if (lastDestination==null) {
            var path=smith.getNavigation().createPath(dest,1);
            if (path==null || !path.canReach()) {
                deferred.put(recipient.id(),level.getGameTime()+100);
                recipient=null;
                return;
            }
            lastDestination=dest;
            smith.getNavigation().moveTo(path,Config.STROLL_SPEED.get());
        }
        var nav=NavOps.approach(smith,dest,1.5,Config.STROLL_SPEED.get());
        if (nav!=NavOps.Nav.MOVING) {
            deferred.put(recipient.id(),level.getGameTime()+100);
            recipient=null;
        }
    }
    private net.minecraft.world.item.ItemStack visual=net.minecraft.world.item.ItemStack.EMPTY;
    SmithOrderGoal(Resident smith){this.smith=smith;setFlags(EnumSet.of(Flag.MOVE,Flag.LOOK));}
    private boolean ready(ServerLevel l){return smith.getProfession()==ProfessionType.BLACKSMITH&&!smith.getIdentity().isForeignVisitor()
        &&smith.boundTown()!=null&&SmithWork.onShift(smith,l)&&EquipmentRepairRules.safeToParticipate(smith);}
    @Override public boolean canUse(){
        if(!(smith.level() instanceof ServerLevel l)||l.getGameTime()<nextTry||!ready(l))return false;
        nextTry=l.getGameTime()+20;
        if(EquipmentRepairCoordinator.byBlacksmith(l,smith.getUUID())!=null)return false;
        deferred.values().removeIf(until -> until<=l.getGameTime());
        recipient=SmithOrders.get(l).nextRecipient(smith,deferred.keySet());
        if(recipient!=null) return true;
        var work=SmithOrders.next(smith); if(work==null)return false;
        // Only a new, unstarted job yields, once, to the normal military AI poll.
        // An unreachable or reassigned customer must never starve this player's paid job.
        if(work.stage()==0 && work.stageTicks()==0 && !work.id().equals(yieldedOrder) && readyMilitaryRepair(l)){
            yieldedOrder=work.id();nextTry=l.getGameTime()+EquipmentRepairRules.SCAN_INTERVAL_TICKS*2;return false;
        }
        // Delivery, resumed commissions and assigned repairs never defer.
        if (work.stage()==0 && work.stageTicks()==0 && !work.id().equals(yieldedOrder)
                && WorkBreaks.defer(smith,l,Config.CRAFT_TICKS_PER_ITEM.get())) return false;
        order=work.id();visual=work.item().getItem().getDefaultInstance(); return true;
    }
    @Override public boolean canContinueToUse(){return (recipient!=null||order!=null)&&smith.level() instanceof ServerLevel l&&ready(l);}
    @Override public boolean requiresUpdateEveryTick(){return true;}
    @Override public void tick(){
        if(!(smith.level() instanceof ServerLevel l))return;
        if(recipient!=null){serviceCustomer(l);return;}
        var w=SmithOrders.active(smith,order);if(w==null||!w.id().equals(order)){order=null;return;}
        var op=SmithWork.op(w.action());var steps=SmithWork.steps(op);
        int i=w.stage(); if(i<0||i>=steps.size()){order=null;return;}
        var type=steps.get(i);
        if(station==null&&l.getGameTime()<nextTry)return;
        if(station==null||!SmithFacilities.registered(l,smith.boundTown(),station,type)){
            release();station=SmithFacilities.nearest(l,smith.boundTown(),smith,type);
            if(station==null){WorkReasons.set(smith, SmithFacilities.unavailable(l, smith, type)); SmithWork.clearIcon(smith); nextTry=l.getGameTime()+40; order=null; return;}
        }
        if(SmithFacilities.occupied(l,station,smith)){WorkReasons.set(smith, WorkReasons.reason("busy", l.getBlockState(station).getBlock().getName()));order=null;return;}
        WorkshopClaims.put(l,station.asLong(),smith.getUUID());
        var nav=approach.work(smith,station,EquipmentRepairRules.INTERACT_RANGE,Config.STROLL_SPEED.get());
        if(nav==NavOps.Nav.STUCK){WorkReasons.set(smith, WorkReasons.reason("path", l.getBlockState(station).getBlock().getName()));order=null;nextTry=l.getGameTime()+40;return;}
        if(nav!=NavOps.Nav.ARRIVED||!approach.operating()){SmithWork.clearIcon(smith);return;}
        int total=SmithOrders.beginWork(smith,order); if(total<=0){order=null;return;}
        WorkPosition.face(smith,station);int done=w.stageTicks()+1;
        WorkReasons.clear(smith);
        com.bmf.bmfstown.leisure.SharedPresence.worked(smith, station);
        SmithWork.present(l,smith,station,op,type,done-1,visual,i+1==steps.size()?SmithWork.span(total,i,steps.size())-done+1:Integer.MAX_VALUE);
        if(done<SmithWork.span(total,i,steps.size()))SmithOrders.advance(smith,order,i,done);
        else if(i+1<steps.size()){SmithOrders.advance(smith,order,i+1,0);release();}
        else{if(SmithOrders.complete(smith,order))SmithWork.finishSound(l,smith,station);order=null;release();}
    }
    private void release(){SmithWork.clearIcon(smith);if(station!=null&&smith.level() instanceof ServerLevel l)WorkshopClaims.release(l,station.asLong(),smith.getUUID());station=null;approach.reset();}
    @Override public void stop(){visual=net.minecraft.world.item.ItemStack.EMPTY;ACTIVE.remove(smith);recipient=null;lastDestination=null;release();smith.getNavigation().stop();order=null;}
}
