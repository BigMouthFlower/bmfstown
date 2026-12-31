package com.bmf.bmfstown.eerie;

import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import java.util.function.Predicate;

/** Read-only local spatial tests. No world mutation, teleport, entity spawn or fallback position. */
public final class FogBehindSpace {
    private FogBehindSpace() {}
    public static boolean sheltered(Level level, Player player) {
        Vec3 eye = player.getEyePosition();
        BlockHitResult roof = ray(level, player, eye, eye.add(0, 24, 0));
        if (roof.getType() != HitResult.Type.BLOCK || level.getBlockState(roof.getBlockPos()).is(BlockTags.LEAVES)) return false;
        // A canopy over a free-standing outdoor chest isn't an indoor room.
        int sides = 0;
        for (int i = 0; i < 4; i++) {
            Vec3 end = eye.add(i == 0 ? 24 : i == 1 ? -24 : 0, 0, i == 2 ? 24 : i == 3 ? -24 : 0);
            BlockHitResult wall = ray(level, player, eye, end);
            if (wall.getType() == HitResult.Type.BLOCK && !level.getBlockState(wall.getBlockPos()).is(BlockTags.LEAVES)
                    && ++sides >= 2) return true;
        }
        return false;
    }

    private static BlockHitResult ray(Level world, Player player, Vec3 from, Vec3 to) {
        return world.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
    }


    public static Vec3 find(Level level, Player player, Predicate<Vec3> hidden) {
        Vec3 base = player.position();
        double yaw = Math.toRadians(player.getYRot());
        // Exactly one horizontal point, even if next to a wall or looking almost vertically into the chest.
        Vec3 behind = base.add(0.89 * Math.sin(yaw), 0, -0.89 * Math.cos(yaw));
        BlockHitResult floor = ray(level, player, behind.add(0, 0.4, 0), behind.add(0, -0.4, 0));
        if (floor.getType() != HitResult.Type.BLOCK || floor.getDirection() != net.minecraft.core.Direction.UP) return null;
        Vec3 feet = new Vec3(behind.x, floor.getLocation().y, behind.z);
        AABB body = new AABB(feet.x - 0.30, feet.y + 1.0e-5, feet.z - 0.30,
                feet.x + 0.30, feet.y + 1.80, feet.z + 0.30);
        if (feet.distanceToSqr(base) >= 1 || !level.hasChunkAt(BlockPos.containing(body.minX, body.minY, body.minZ))
                || !level.hasChunkAt(BlockPos.containing(body.maxX, body.maxY, body.maxZ))
                || !level.noCollision(player, body) || level.containsAnyLiquid(body)) return null;
        // Even a very thin pane, door or closed trapdoor may separate otherwise adjacent clear spaces.
        Vec3 atChest = base.add(0, 1.1, 0);
        if (ray(level, player, atChest, feet.add(0, 1.1, 0)).getType() != HitResult.Type.MISS) return null;
        return hidden.test(feet) ? feet : null;
    }

}