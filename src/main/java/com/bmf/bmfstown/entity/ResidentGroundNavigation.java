package com.bmf.bmfstown.entity;

import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.pathfinder.*;

final class ResidentGroundNavigation extends GroundPathNavigation {
    ResidentGroundNavigation(Mob mob, Level level) { super(mob, level); }

    boolean sprintRoute;

    @Override public boolean moveTo(Path path, double speed) {
        sprintRoute = false; // every newly issued ordinary path starts at a walk
        return super.moveTo(path, speed);
    }

    @Override public void stop() {
        sprintRoute = false;
        if (mob.isSprinting()) mob.setSprinting(false);
        super.stop();
    }

    @Override protected void followThePath() {
        // Ground paths may label the cell under a thin floating support as WATER.
        // Standing on the support is already horizontally at that waypoint, but
        // vanilla's strict vertical tolerance (<1) never acknowledges it.
        if (standingAboveWaterWaypoint()) {
            path.advance();
            if (path.isDone()) return; // exhausted a partial route, not arrival at its actual target
        }
        super.followThePath();
    }

    private boolean standingAboveWaterWaypoint() {
        if (path == null || path.isDone()
                || !mob.onGround() || mob.isInWater() || mob.isPassenger()) return false;
        var p=path.getNextNodePos();
        // If an unreachable route simply ends here, let its caller retry the real
        // target. Never turn a reachable route into arrival at a submerged target.
        boolean terminal=path.getNextNodeIndex()+1>=path.getNodeCount();
        if(terminal && (path.canReach() || path.getTarget().equals(p))) return false;
        if (mob.getBlockX()!=p.getX() || mob.getBlockZ()!=p.getZ()
                || mob.getY()-p.getY() < 1D || mob.getY()-p.getY() > 1.25D
                || !level.hasChunkAt(p) || !level.getFluidState(p).is(net.minecraft.tags.FluidTags.WATER))
            return false;
        double width=mob.getBbWidth();
        double tolerance=width>.75D ? width*.5D : .75D-width*.5D;
        double offset=(int)(width+1D)*.5D;
        if (Math.abs(mob.getX()-p.getX()-offset)>tolerance
                || Math.abs(mob.getZ()-p.getZ()-offset)>tolerance) return false;
        var surface=p.above();
        var box=mob.getBoundingBox();
        var state=level.getBlockState(surface);
        var shape=state.getCollisionShape(level,surface,net.minecraft.world.phys.shapes.CollisionContext.of(mob));
        for(var b:shape.toAabbs()){
            var top=b.move(surface);
            if (Math.abs(top.maxY-box.minY)<.02D && top.maxX>box.minX && top.minX<box.maxX
                    && top.maxZ>box.minZ && top.minZ<box.maxZ) return true;
        }
        return false;
    }

    @Override protected PathFinder createPathFinder(int limit) {
        this.nodeEvaluator = new WalkNodeEvaluator() {
            @Override public PathType getPathType(PathfindingContext context, int x, int y, int z) {
                // A fence extends half a block above its own cell, even beside a raised path.
                if (context.getPathTypeFromState(x, y - 1, z) == PathType.FENCE)
                    return PathType.FENCE;
                return super.getPathType(context, x, y, z);
            }
            @Override public int getNeighbors(Node[] nodes, Node origin) {
                int n = super.getNeighbors(nodes, origin);
                for (int i = 0; i < n; ) {
                    Node to = nodes[i];
                    int y = Math.max(origin.y, to.y);
                    if (origin.x != to.x && origin.z != to.z
                            && (getCachedPathType(origin.x, y, to.z) == PathType.FENCE
                            || getCachedPathType(to.x, y, origin.z) == PathType.FENCE)) {
                        nodes[i] = nodes[--n];
                    } else i++;
                }
                return n;
            }
        };
        nodeEvaluator.setCanPassDoors(true);
        return new PathFinder(nodeEvaluator, limit);
    }
}
