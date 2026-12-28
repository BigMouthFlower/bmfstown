package com.bmf.bmfstown.entity;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

/** A surface swimmer when ordinary ground navigation has stopped making progress.
 * The shared swim controller follows each safe leg; vanilla travel still handles collisions. */
final class SwimToBankGoal extends Goal {
    private final Resident r;
    private final ArrayDeque<BlockPos> route = new ArrayDeque<>(), frontier = new ArrayDeque<>();
    private final Map<BlockPos, BlockPos> parents = new HashMap<>();
    private int sampleTick, samples, nextProbe, stall;
    private double bestRemaining;
    private static final Map<Level,Budget> budgets=new WeakHashMap<>();
    private static final class Budget { long tick; int remaining; }
    private static int allowance(Level l){var b=budgets.computeIfAbsent(l,k->new Budget());if(b.tick!=l.getGameTime()){b.tick=l.getGameTime();b.remaining=192;}int n=Math.min(24,b.remaining);b.remaining-=n;return n;}
    private boolean active, exploring, guideReported;
    private final ArrayDeque<BlockPos> visitedLegs = new ArrayDeque<>();
    private double bearingX, bearingZ;
    private Vec3 sample, sampledNode;
    private net.minecraft.world.level.pathfinder.Path sampledPath;
    private int sampledIndex=-1;
    private BlockPos origin, waypoint;
    SwimToBankGoal(Resident resident) { r=resident; setFlags(EnumSet.of(Flag.MOVE)); }
    boolean active() { return active; }
    // MoveControl supplies land-speed-sized forward input. In water, vanilla multiplies
    // that input by 0.02 and applies drag; it also holds an old heading until a jump lands.
    // Steer only an actual rescue leg. This is input to vanilla travel, not velocity.
    Vec3 swimInput(Vec3 input) {
        if (!active || waypoint == null || !waypoint.equals(route.peekFirst()) || !wet()) return input;
        Vec3 d = Vec3.atBottomCenterOf(waypoint).subtract(r.position());
        double horizontal = Math.hypot(d.x, d.z);
        if (horizontal < 1.0e-5) return input;
        double effort = Math.min(1.0, Math.hypot(input.x, input.z));
        if (effort == 0) return input;
        double a = Math.toRadians(r.getYRot()), c = Math.cos(a), s = Math.sin(a);
        return new Vec3(effort * (d.x * c + d.z * s) / horizontal, input.y,
                effort * (d.z * c - d.x * s) / horizontal);
    }

    private boolean wet() { return ResidentSwimControl.nearWater(r) && !r.isPassenger() && !r.isNoAi(); }
    @Override public boolean canUse() {
        if (!wet()) { sample=null; sampledNode=null; sampledPath=null; samples=0; return false; }
        if (!guideReported && r.level() instanceof net.minecraft.server.level.ServerLevel sl) {
            guideReported = true;
            com.bmf.bmfstown.town.GuideProgress.get(sl).discoverWitnesses(sl, "water", r);
        }
        if (sample==null) { takeSample(); return false; }
        if (r.tickCount-sampleTick<20) return false;
        var path=movementPath();
        boolean advanced=path!=null && path==sampledPath && path.getNextNodeIndex()>sampledIndex;
        samples=path!=null && forwardProgress(sample,r.position(),sampledNode,advanced) ? 0 : samples+1;
        takeSample();
        return samples>=2;
    }
    // Current-induced lateral movement is not progress toward a shore, refuge, workplace or crossing.
    static boolean forwardProgress(Vec3 previous,Vec3 now,Vec3 next,boolean advanced){
        if(advanced)return true;
        if(next==null)return false;
        return Math.sqrt(previous.subtract(next).horizontalDistanceSqr())
                -Math.sqrt(now.subtract(next).horizontalDistanceSqr())>=0.20;
    }
    private net.minecraft.world.level.pathfinder.Path movementPath(){
        var escort=ResidentSwimControl.escortPath(r);
        return escort!=null ? escort : r.getNavigation().isDone() ? null : r.getNavigation().getPath();
    }
    private void takeSample(){
        sample=r.position();sampleTick=r.tickCount;sampledPath=movementPath();
        sampledIndex=sampledPath==null ? -1 : sampledPath.getNextNodeIndex();
        sampledNode=sampledIndex<0 || sampledIndex>=sampledPath.getNodeCount() ? null
                : Vec3.atBottomCenterOf(sampledPath.getNodePos(sampledIndex));
    }
    @Override public void start() { active=true; stall=0; nextProbe=0; visitedLegs.clear();
        double a=Math.floorMod(r.getUUID().hashCode(),360)*Math.PI/180;
        bearingX=Math.cos(a);bearingZ=Math.sin(a);
        BlockPos target=r.getNavigation().getTargetPos();
        if(target!=null){Vec3 d=Vec3.atCenterOf(target).subtract(r.position()).multiply(1,0,1).normalize();if(d.lengthSqr()>0){bearingX=d.x;bearingZ=d.z;}}
        r.getNavigation().stop(); resetSearch(); ResidentSwimControl.requestStroke(r); }
    // Water contact can end while the feet overlap a dry lip by only a few centimetres.
    // Preserve this already-selected last move across the water/air transition. No land
    // travel multiplier: normal MoveControl finishes putting the centre above the bank.
    private boolean finishingLandfall() {
        if (!active || r.isPassenger() || r.isNoAi() || exploring || route.size()!=1) return false;
        var end=route.peekFirst();
        if (end==null || !end.equals(waypoint) || !bank(end)) return false;
        var d=r.position().subtract(Vec3.atBottomCenterOf(end));
        if (Math.abs(d.y)>1.25 || d.horizontalDistanceSqr()>1.55) return false;
        return !r.onGround() || r.getBlockX()!=end.getX() || r.getBlockZ()!=end.getZ();
    }
    @Override public boolean canContinueToUse() { return finishingLandfall() || wet() && (!route.isEmpty() || !frontier.isEmpty() || r.tickCount>=nextProbe); }
    @Override public boolean requiresUpdateEveryTick(){ return true; }
    @Override public void stop(){ active=false; sample=null; sampledNode=null; sampledPath=null; samples=0; route.clear(); frontier.clear(); parents.clear(); waypoint=null; }
    private boolean clear(BlockPos p){Level l=r.level();return l.hasChunkAt(p) && l.getBlockState(p).getCollisionShape(l,p).isEmpty();}
    private boolean breathable(BlockPos p){return clear(p) && r.level().getFluidState(p).isEmpty();}
    private boolean swimSpace(BlockPos p){return breathable(p) || wetCell(p);}
    private boolean wetCell(BlockPos p) {return clear(p) && r.level().getFluidState(p).is(FluidTags.WATER);}
    private boolean bank(BlockPos p) {
        return NavOps.isStandable(r.level(),p) && r.level().getFluidState(p).isEmpty()
                && r.level().getFluidState(p.above()).isEmpty();
    }
    private void resetSearch(){
        route.clear(); frontier.clear(); parents.clear(); waypoint=null;
        BlockPos p=r.blockPosition();
        if (!wetCell(p) && wetCell(p.below())) p=p.below();
        while(p.getY()<r.level().getMaxBuildHeight()-1 && wetCell(p.above()) && p.getY()<r.getBlockY()+2) p=p.above();
        exploring=false; origin=p; parents.put(p,p); frontier.add(p);
    }
    private BlockPos surfaceCell(BlockPos p){
        if (wetCell(p) && breathable(p.above())) return p;
        if (breathable(p) && wetCell(p.below())) return p.below();
        if (wetCell(p.above()) && breathable(p.above(2))) return p.above();
        // In a flooded room, swim the connected open layer towards an air pocket or an exit;
        // this is not a claim that water is breathable.
        if(wetCell(p) && swimSpace(p.above()))return p;
        return null;
    }
    private void explore(){
        BlockPos best=null;double score=Double.NEGATIVE_INFINITY;
        for(var p:frontier){
            double x=p.getX()-origin.getX(),z=p.getZ()-origin.getZ();
            double v=x*bearingX+z*bearingZ+0.05*(Math.abs(x)+Math.abs(z))+(wetCell(p.above())?0:4);
            for(var prior:visitedLegs)if(p.distSqr(prior)<100)v-=40;
            if(v>score){best=p;score=v;}
        }
        if(best!=null && parents.get(best)!=null){
            visitedLegs.addLast(origin);while(visitedLegs.size()>8)visitedLegs.removeFirst();
            reconstruct(best,parents.get(best));exploring=true;
        }
    }
    private void reconstruct(BlockPos end,BlockPos node){
        route.addFirst(end);
        while(!node.equals(origin)){route.addFirst(node); node=parents.get(node);}
        frontier.clear(); parents.clear();
    }
    @Override public void tick(){
        if (!wet() && !finishingLandfall()) return;
        ResidentSwimControl.requestStroke(r);
        if (route.isEmpty()){
            if(origin.distToCenterSqr(r.position())>16) resetSearch();
            // Bound one search, and amortize it over ticks; never load additional chunks.
            int credit=allowance(r.level());
            for(int n=0;n<credit && !frontier.isEmpty() && parents.size()<1024;n++){
                var node=frontier.removeFirst();
                for(Direction d:Direction.Plane.HORIZONTAL){
                    var p=node.relative(d);
                    if(!r.level().hasChunkAt(p))continue;
                    for(int dy=0;dy<=1;dy++){
                        var end=p.above(dy);
                        if(bank(end) && (dy==0 || clear(node.above(2)))){reconstruct(end,node);break;}
                    }
                    if(!route.isEmpty())break;
                    var next=surfaceCell(p);
                    if(next!=null && parents.putIfAbsent(next,node)==null)frontier.addLast(next);
                }
                if(!route.isEmpty())break;
            }
            if(route.isEmpty() && parents.size()>=1024)explore();
            if(route.isEmpty()){
                if(frontier.isEmpty() || parents.size()>=1024){frontier.clear(); nextProbe=r.tickCount+40;}
                return;
            }
        }
        BlockPos p=route.peekFirst(); boolean last=route.size()==1;
        if (last && !exploring ? !bank(p) : !wetCell(p)){resetSearch();return;}
        Vec3 to=Vec3.atBottomCenterOf(p);
        if(last && exploring && r.position().subtract(to).horizontalDistanceSqr()<0.23){resetSearch();return;}
        if(!last && r.position().subtract(to).horizontalDistanceSqr()<0.23){route.removeFirst();return;}
        double distance=r.position().subtract(to).horizontalDistanceSqr();
        if(!p.equals(waypoint)){waypoint=p;stall=0;bestRemaining=distance;}
        if(distance+0.025<bestRemaining){bestRemaining=distance;stall=0;}else stall++;
        if(stall>45 || r.position().subtract(to).horizontalDistanceSqr()>16){if(exploring){double old=bearingX;bearingX=-bearingZ;bearingZ=old;}resetSearch();stall=0;return;}
        r.getMoveControl().setWantedPosition(to.x,to.y,to.z,1.0);
        if(last && r.horizontalCollision && p.getY()>r.getY()-0.1)r.getJumpControl().jump();
    }
}
