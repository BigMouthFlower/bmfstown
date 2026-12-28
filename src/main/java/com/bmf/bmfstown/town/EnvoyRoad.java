package com.bmf.bmfstown.town;

import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.entity.Resident;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.WeakHashMap;

/** Physical return journey. Saved identity belongs to ForeignWorld; these route hints may be rebuilt on load. */
final class EnvoyRoad {
    private EnvoyRoad() {}
    private static final class Walk { int retry, cursor; }
    private static final WeakHashMap<Resident,Walk> walks = new WeakHashMap<>();

    static void begin(Resident envoy) {
        envoy.setNoAi(false);
        HostileEncounters.standDown(envoy);
        walks.put(envoy, new Walk());
    }

    static boolean walk(ServerLevel level, Resident envoy, Town town, boolean fleeing) {
        if (!envoy.isAlive()) return false;
        if (town == null) return true;
        var pos = envoy.blockPosition();
        // Do not vanish at the first boundary block while the player is chasing.
        if (outsideDistance(town, pos) >= 12
                && level.getNearestPlayer(envoy, 16) == null) return true;
        var state = walks.get(envoy);
        if (state == null) { begin(envoy); state = walks.get(envoy); }
        if (!envoy.getNavigation().isDone() || envoy.tickCount < state.retry) return false;
        state.retry = envoy.tickCount + 10;
        var candidates = new ArrayList<BlockPos>();
        // Sample reachable short legs on all sides. Only horizontal/world-surface positions in loaded chunks.
        // Rotate failed candidates; do not discard a runner who is trapped behind an actual wall.
        for (int i=0; i<16; i++) {
            double angle = i * Math.PI / 8;
            int radius = state.cursor % 2 == 0 ? 12 : 7;
            int x = pos.getX() + (int)Math.round(radius * Math.cos(angle));
            int z = pos.getZ() + (int)Math.round(radius * Math.sin(angle));
            var probe = new BlockPos(x, pos.getY(), z);
            if (!level.hasChunkAt(probe) || !level.getWorldBorder().isWithinBounds(probe)) continue;
            BlockPos surface = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, probe);
            if (Math.abs(surface.getY()-pos.getY()) <= 12) candidates.add(surface);
            if (!surface.equals(probe)) {
                for (int dy : new int[]{0,1,-1,2,-2}) {
                    var p = probe.above(dy);
                    if (level.getBlockState(p.below()).isFaceSturdy(level,p.below(),Direction.UP)
                            && level.getBlockState(p).getCollisionShape(level,p).isEmpty()
                            && level.getBlockState(p.above()).getCollisionShape(level,p.above()).isEmpty()) {
                        candidates.add(p); break;
                    }
                }
            }
        }
        candidates.sort(Comparator.comparingInt(p -> exitCost(town, p)));
        int size = candidates.size();
        for (int j=0; j<Math.min(4,size); j++) {
            var target=candidates.get((state.cursor * 4 + j)%size);
            var path=envoy.getNavigation().createPath(target,0);
            if(path==null || path.isDone() || !path.canReach()) continue;
            if (!(fleeing ? com.bmf.bmfstown.entity.LandGait.route(envoy,path) : envoy.getNavigation().moveTo(path,Speeds.normal()))) continue;
            var next = path.getNextNodePos();
            var delta = next.getCenter().subtract(envoy.position());
            if(delta.horizontalDistanceSqr() > .01) {
                float yaw=(float)(Math.atan2(delta.z,delta.x)*180/Math.PI)-90;
                envoy.setYRot(yaw); envoy.setYBodyRot(yaw); envoy.setYHeadRot(yaw);
            }
            state.cursor=0; return false;
        }
        state.cursor=(state.cursor+1)%32;
        return false;
    }

    private static int exitCost(Town town, BlockPos p) {
        if (!town.containsEntity(p)) return -outsideDistance(town,p);
        int x=p.getX(),z=p.getZ();
        int cost = depth(town.min(),town.max(),x,z);
        for(var zone:town.townBlocks()) cost=Math.max(cost,depth(zone.min(),zone.max(),x,z));
        return cost;
    }
    private static int depth(BlockPos lo, BlockPos hi,int x,int z) {
        return Math.min(Math.min(x-lo.getX(),hi.getX()-x),Math.min(z-lo.getZ(),hi.getZ()-z))+1;
    }
    private static int outsideDistance(Town town, BlockPos pos) {
        int d=gap(town.min(),town.max(),pos);
        for(var z:town.townBlocks()) d=Math.min(d,gap(z.min(),z.max(),pos));
        return d;
    }
    private static int gap(BlockPos lo,BlockPos hi,BlockPos p) {
        return Math.max(0,Math.max(Math.max(lo.getX()-p.getX(),p.getX()-hi.getX()),
                Math.max(lo.getZ()-p.getZ(),p.getZ()-hi.getZ())));
    }
}
