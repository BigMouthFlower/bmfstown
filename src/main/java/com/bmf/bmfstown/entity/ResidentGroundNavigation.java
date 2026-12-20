package com.bmf.bmfstown.entity;

import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.pathfinder.*;

final class ResidentGroundNavigation extends GroundPathNavigation {
    ResidentGroundNavigation(Mob mob, Level level) { super(mob, level); }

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
