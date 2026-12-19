package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.config.Speeds;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;
import java.util.*;

/** Avoid visible lit TNT, not inert blocks. Score the whole escape route against all observed charges. */
final class LitChargeEscapeGoal extends Goal {
    private final Resident r;
    private int scanAt, planAt;
    private boolean active;
    private boolean guideReported;
    private List<PrimedTnt> charges=List.of();
    LitChargeEscapeGoal(Resident r){this.r=r;setFlags(EnumSet.of(Flag.MOVE));}
    boolean active(){return active;}
    private boolean danger(){
        if(r.isNoAi() || r.isPassenger() && !(r.getVehicle() instanceof SeatEntity)) return false;
        if(r.tickCount>=scanAt){
            scanAt=r.tickCount+5;
            charges=r.level().getEntitiesOfClass(PrimedTnt.class,r.getBoundingBox().inflate(12),
                e->e.isAlive() && r.distanceToSqr(e)<=144 && r.hasLineOfSight(e));
        }
        boolean close = charges.stream().anyMatch(e->e.isAlive() && r.distanceToSqr(e)<(active?100:64));
        if (close && !guideReported && r.level() instanceof net.minecraft.server.level.ServerLevel sl) {
            guideReported = true;
            com.bmf.bmfstown.town.GuideProgress.get(sl).discoverWitnesses(sl, "fire_tnt", r);
        }
        return close;
    }
    @Override public boolean canUse(){return danger();}
    @Override public boolean canContinueToUse(){return danger();}
    @Override public void start(){active=true;planAt=0;r.wakeUpForThreat();if(r.getVehicle() instanceof SeatEntity s)s.evict();r.getNavigation().stop();}
    @Override public boolean requiresUpdateEveryTick(){return true;}
    @Override public void stop(){active=false;r.getNavigation().stop();charges=List.of();scanAt=r.tickCount;}
    private double clearance(Vec3 p){double q=Double.POSITIVE_INFINITY;for(var e:charges)if(e.isAlive())q=Math.min(q,e.position().distanceToSqr(p));return q;}
    @Override public void tick(){
        if(r.tickCount<planAt)return;
        planAt=r.tickCount+10;
        var nav=r.getNavigation();double here=clearance(r.position());
        if(!nav.isDone() && nav.getPath()!=null && score(nav.getPath(),here)>0)return;
        var foot=r.blockPosition();List<BlockPos> exits=new ArrayList<>();
        for(int k=0;k<12;k++){
            double a=k*Math.PI/6;
            for(int dist:new int[]{8,4}){
                var p=foot.offset((int)Math.round(dist*Math.cos(a)),0,(int)Math.round(dist*Math.sin(a)));
                for(int dy=2;dy>=-2;dy--){var b=p.above(dy);if(NavOps.isStandable(r.level(),b)){exits.add(b);break;}}
            }
        }
        exits.sort(Comparator.comparingDouble((BlockPos b)->clearance(Vec3.atBottomCenterOf(b))).reversed());
        Path best=null; double gain=0; int probes=0;
        for(var b:exits){
            if(clearance(Vec3.atBottomCenterOf(b))<=here || probes++>=8)break;
            Path path=nav.createPath(b,0);
            if(path==null || path.getNodeCount()<2)continue;
            double value=score(path,here);if(value>gain){gain=value;best=path;}
        }
        if(best!=null)nav.moveTo(best,Speeds.hurry());else nav.stop();
    }
    private double score(Path path,double here){
        double low=here, last=here;
        for(int i=path.getNextNodeIndex();i<path.getNodeCount();i++){
            last=clearance(Vec3.atBottomCenterOf(path.getNodePos(i)));
            low=Math.min(low,last);
        }
        return low < Math.max(0,here-3) ? 0 : last-here;
    }
}
