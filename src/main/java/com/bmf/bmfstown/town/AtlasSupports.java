package com.bmf.bmfstown.town;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.CollisionGetter;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Observed surface height in sixteenths; three touching patches demonstrate a level, not a room. */
public final class AtlasSupports {
    private AtlasSupports() {}

    public static final int NONE = Integer.MIN_VALUE;

    /**
     * The standing cell above a genuinely contacted floor. Farmland/path at 15/16, a slab or
     * the low step of stairs are floors inside the support block, not the room below.
     * A carpet/snow layer, falling actor, air and unsupported/subterranean positions remain
     * in their actual cell. X/Z are never expanded and no unavailable block is loaded.
     */
    public static BlockPos occupiedAnchor(net.minecraft.world.entity.Entity actor) {
        return occupiedAnchor(
                actor.level(),
                actor.position(),
                actor.getBoundingBox(),
                actor.onGround() && !actor.isPassenger());
    }

    public static BlockPos occupiedAnchor(
            net.minecraft.world.level.Level level,
            net.minecraft.world.phys.Vec3 feet,
            AABB body,
            boolean grounded) {
        BlockPos p = BlockPos.containing(feet);
        if (!grounded || feet.y - p.getY() < .5 - 1e-5 || !level.hasChunkAt(p)) return p;
        var shape = level.getBlockState(p).getCollisionShape(level, p);
        for (AABB a : shape.toAabbs()) {
            if (a.maxY < .5 || Math.abs(p.getY() + a.maxY - feet.y) > 1e-4) continue;
            if (body.maxX > p.getX() + a.minX
                    && body.minX < p.getX() + a.maxX
                    && body.maxZ > p.getZ() + a.minZ
                    && body.minZ < p.getZ() + a.maxZ) return p.above();
        }
        return p;
    }

    public static int standAt(CollisionGetter world, BlockPos pos, VoxelShape shape) {
        if (shape.isEmpty()) return NONE;
        int best = NONE;
        for (AABB part : shape.toAabbs()) {
            if (part.getXsize() < .45 || part.getZsize() < .45) continue;
            double x = pos.getX() + (part.minX + part.maxX) * .5,
                    z = pos.getZ() + (part.minZ + part.maxZ) * .5;
            double y = pos.getY() + part.maxY, height = y * 16;
            if (Math.abs(height - Math.rint(height)) > .005) continue;
            int q = (int) Math.rint(height);
            if (q <= best) continue;
            if (world.noBlockCollision(
                    null, new AABB(x - .29, y + .001, z - .29, x + .29, y + 1.80, z + .29)))
                best = q;
        }
        return best;
    }

    public static NavigableSet<Integer> joined(Collection<BlockPos> measured) {
        // Each supplied point is (physical X, surface Y measured in sixteenths, physical Z).
        var remaining = new HashSet<>(measured);
        var levels = new TreeSet<Integer>();
        var queue = new ArrayDeque<BlockPos>();
        for (var seed : measured) {
            if (!remaining.remove(seed)) continue;
            queue.add(seed);
            int count = 0;
            while (!queue.isEmpty()) {
                var p = queue.removeFirst();
                count++;
                for (Direction dir : Direction.Plane.HORIZONTAL) {
                    var n = p.relative(dir);
                    if (remaining.remove(n)) queue.addLast(n);
                }
            }
            if (count >= 3) levels.add(seed.getY());
        }
        return levels;
    }
}
