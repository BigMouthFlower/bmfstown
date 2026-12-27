package com.bmf.bmfstown.town;

import com.bmf.bmfstown.entity.NavOps;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.AABB;

import java.util.*;

/** A reception is a real public zone and a walkable place inside it, not a town border crossing. */
final class MigrantReception {
    static final String KEY="bmfstown:migrant_reception";
    private static final List<TownWandMode> PUBLIC=List.of(TownWandMode.PLAZA,TownWandMode.TAVERN,TownWandMode.WORK);
    record Venue(TownWandMode kind,TownZone zone) {}
    record Route(TownZone zone,BlockPos stand,Path path) {}

    static CompoundTag state(Resident r){
        var root=r.getPersistentData();
        if(!root.contains(KEY,net.minecraft.nbt.Tag.TAG_COMPOUND)) root.put(KEY,new CompoundTag());
        return root.getCompound(KEY);
    }
    static void select(Resident r,Town town,Route dest){
        var s=state(r);s.putUUID("Town",town.id());s.putLong("Stand",dest.stand.asLong());
        if(dest.zone!=null)s.putUUID("Zone",dest.zone.id());else s.remove("Zone");
    }
    static void clear(Resident r){
        var s=state(r);s.remove("Town");s.remove("Stand");s.remove("Zone");
    }
    private static BlockPos feet(Resident r){
        // A dirt path lies 1/16 below the neighbouring block. Normalize the contact to its walking cell.
        return BlockPos.containing(r.getX(),r.getY()+.10,r.getZ());
    }
    static boolean inZone(TownZone z,BlockPos p){
        return z.contains(p) || (z.min().getY()==z.max().getY() && z.contains(p.below()));
    }
    private static boolean standable(ServerLevel level,Resident r,Town t,BlockPos p){
        if(!t.containsEntity(p)||!level.hasChunkAt(p)||level.isOutsideBuildHeight(p)
                ||!level.getWorldBorder().isWithinBounds(p)||NavOps.hazardousColumn(level,p)
                ||!GuestStay.safeFloor(level,p.below())||!level.getFluidState(p).isEmpty())return false;
        if(t.zones(TownWandMode.HOUSING).stream().anyMatch(z->inZone(z,p)))return false;
        var floor=level.getBlockState(p.below());
        if(!floor.isFaceSturdy(level,p.below(),Direction.UP)&&!floor.is(Blocks.DIRT_PATH)&&!floor.is(Blocks.FARMLAND))return false;
        double base=floor.is(Blocks.DIRT_PATH)||floor.is(Blocks.FARMLAND)?p.getY()-.0625:p.getY();
        double half=r.getBbWidth()*.5;
        var box=new AABB(p.getX()+.5-half,base+.005,p.getZ()+.5-half,p.getX()+.5+half,base+r.getBbHeight(),p.getZ()+.5+half);
        return level.noCollision(r,box);
    }
    private static Venue find(Town t,UUID id){
        for(var k:PUBLIC)for(var z:t.zones(k))if(z.id().equals(id))return new Venue(k,z);
        return null;
    }
    static Component placeName(Town town,TownZone zone){
        if(zone==null)return Component.empty();
        if(!zone.name().isBlank())return Component.literal(zone.name());
        var v=find(town,zone.id());return v==null?Component.empty():Component.translatable(v.kind.displayName());
    }
    static boolean assigned(ServerLevel level,Resident r,Town t){
        var s=state(r);if(!s.hasUUID("Town")||!s.getUUID("Town").equals(t.id())||!s.contains("Stand"))return false;
        var p=BlockPos.of(s.getLong("Stand"));if(!standable(level,r,t,p))return false;
        if(!s.hasUUID("Zone"))return true;
        var v=find(t,s.getUUID("Zone"));return v!=null&&inZone(v.zone,p);
    }
    static TownZone arrivedZone(ServerLevel level,Resident r,Town town){
        var s=state(r);var p=feet(r);
        if(!s.hasUUID("Town")||!town.id().equals(s.getUUID("Town"))||!s.hasUUID("Zone")
                ||!standable(level,r,town,p))return null;
        var v=find(town,s.getUUID("Zone"));
        return v!=null&&inZone(v.zone,p)?v.zone:null;
    }
    static boolean arrived(ServerLevel level,Resident r,Town t){
        if(t==null||!t.dimension().equals(level.dimension().location().toString())||!t.containsEntity(feet(r))
                ||r.isInWaterOrBubble()||r.isOnFire()||r.isPassenger()||r.getDeltaMovement().y < -.21)return false;
        var s=state(r);
        if(s.hasUUID("Zone"))return arrivedZone(level,r,t)!=null;
        var p=feet(r);if(!standable(level,r,t,p))return false;
        // Without a public venue, standing in a safe part of the correct town is enough.
        if(PUBLIC.stream().allMatch(k->t.zones(k).isEmpty()))return true;
        return s.hasUUID("Town")&&t.id().equals(s.getUUID("Town"))&&s.contains("Stand")&&p.equals(BlockPos.of(s.getLong("Stand")));
    }
    static List<Venue> venues(Town town,Resident r){
        List<Venue> answer=new ArrayList<>();boolean scholar=r.getIdentity().profession()==ProfessionType.SCHOLAR;
        for(var k:PUBLIC)for(var z:town.zones(k))answer.add(new Venue(k,z));
        BlockPos here=feet(r);
        answer.sort(Comparator.<Venue>comparingInt(v->(v.kind==TownWandMode.WORK)==scholar?0:1)
                .thenComparingDouble(v->nearest(here,v.zone.min(),v.zone.max()).distSqr(here)).thenComparing(v->v.zone.id()));
        return answer;
    }
    private static BlockPos nearest(BlockPos p,BlockPos lo,BlockPos hi){
        return new BlockPos(Math.clamp(p.getX(),lo.getX(),hi.getX()),Math.clamp(p.getY(),lo.getY(),hi.getY()),
                Math.clamp(p.getZ(),lo.getZ(),hi.getZ()));
    }
    static Route publicRoute(ServerLevel level,Town t,Resident r,TownZone z,int pass){
        return route(level,t,r,z.min(),z.max(),z,pass);
    }
    static Route fallbackRoute(ServerLevel level,Town t,Resident r,int pass){
        var areas=Migrants.areas(t);BlockPos here=feet(r);
        areas.sort(Comparator.comparingDouble(b->nearest(here,b[0],b[1]).distSqr(here)));
        for(var b:areas){
            Route found=route(level,t,r,b[0],b[1],null,pass);
            if(found!=null)return found;
        }
        return null;
    }
    private static Route route(ServerLevel level,Town t,Resident r,BlockPos lo,BlockPos hi,TownZone z,int pass){
        BlockPos here=feet(r), near=nearest(here,lo,hi);
        var center=new BlockPos(lo.getX()+(hi.getX()-lo.getX())/2,near.getY(),lo.getZ()+(hi.getZ()-lo.getZ())/2);
        var columns=new LinkedHashSet<BlockPos>(); columns.add(near);columns.add(center);
        // Include the edges, not just the centroid. Fresh probes on each new sweep can find small usable gaps.
        for(var dir:Direction.Plane.HORIZONTAL){columns.add(nearest(near.relative(dir),lo,hi));
            columns.add(nearest(center.relative(dir),lo,hi));}
        for(int i=0;i<4;i++)columns.add(new BlockPos(r.getRandom().nextIntBetweenInclusive(lo.getX(),hi.getX()),near.getY(),
                r.getRandom().nextIntBetweenInclusive(lo.getZ(),hi.getZ())));
        var candidates=new LinkedHashSet<BlockPos>();
        for(var c:columns){
            if(!level.hasChunkAt(c))continue;
            var top=level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,c).getY();
            int bottom=z==null?Math.min(here.getY(),top)-2:lo.getY();
            int ceiling=z==null?Math.max(here.getY(),top)+1:hi.getY()+(lo.getY()==hi.getY()?1:0);
            int closest=Math.clamp(here.getY(),bottom,ceiling);
            for(int y:new int[]{closest,closest+1,closest-1,lo.getY()+1,top,lo.getY(),Math.clamp(lo.getY()+(hi.getY()-lo.getY())/2,bottom,ceiling),
                    bottom+Math.floorMod(pass,Math.max(1,ceiling-bottom+1))}){
                if(y<bottom||y>ceiling)continue;
                var p=c.atY(y);if((z==null||inZone(z,p))&&!NavOps.blocked(r,p)&&standable(level,r,t,p))candidates.add(p);
            }
        }
        if(candidates.contains(here))return new Route(z,here,null);
        if(candidates.isEmpty())return null;
        Path path=r.getNavigation().createPath(candidates,0);
        if(path==null||path.getEndNode()==null||!candidates.contains(path.getTarget()))return null;
        var target=path.getTarget();var end=path.getEndNode().asBlockPos();
        // A distant venue may require several ordinary navigation legs. A partial leg must
        // physically shorten the remaining journey; it is never an arrival receipt.
        if(!path.canReach()&&(path.getNodeCount()<2||end.distSqr(target)>=here.distSqr(target)))return null;
        return new Route(z,target,path);
    }
    private MigrantReception(){}
}