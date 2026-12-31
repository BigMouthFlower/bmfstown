package com.bmf.bmfstown.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** Find the dark end of an actual side gallery. All queries are read-only and limited to loaded terrain. */
final class FogMine {
    private FogMine() {}
    static final int OPEN = 1, SUPPORT = 2, WALL = 4;
    private static final int MIN_LENGTH = 13, MAX_LENGTH = 45, APPROACH = 5;
    private static final int[] DX = {1, 0, -1, 0}, DZ = {0, 1, 0, -1};
    private static WeakReference<ClientLevel> cachedLevel = new WeakReference<>(null);
    private static BlockPos cachedOrigin;
    private static long cachedTick;
    private static List<Gallery> galleries = List.of();

    interface Terrain {
        int flags(int x, int y, int z);
        boolean dark(int x, int y, int z);
    }

    record Gallery(int x, int y, int z, int length) {
        Vec3 feet() { return new Vec3(x + .5, y, z + .5); }
        long key() { return BlockPos.asLong(x, y, z); }
    }

    static boolean inActivity(ClientLevel level, LocalPlayer player) {
        return !survey(level, player).isEmpty();
    }
    static long activityKey(ClientLevel level, LocalPlayer player) {
        var results = survey(level, player);
        return results.isEmpty() ? 0L : results.getFirst().key();
    }

    @Nullable
    static Vec3 find(ClientLevel level, LocalPlayer player, Predicate<Vec3> hidden) {
        for (var g : survey(level, player)) {
            Vec3 feet = g.feet();
            if (player.distanceToSqr(feet) >= MIN_LENGTH * MIN_LENGTH
                    && stillDark(level, feet) && hidden.test(feet)) return feet;
        }
        return null;
    }

    private static boolean lightReady(ClientLevel level, BlockPos p) {
        return !level.isOutsideBuildHeight(p) && level.hasChunkAt(p)
                && level.getLightEngine().lightOnInSection(SectionPos.of(p));
    }

    static boolean stillDark(ClientLevel level, Vec3 feet) {
        BlockPos eye = BlockPos.containing(feet.x, feet.y + 1.62, feet.z);
        return lightReady(level, eye) && level.getBrightness(LightLayer.BLOCK, eye) <= 4
                && level.getBrightness(LightLayer.SKY, eye) <= 4;
    }

    private static List<Gallery> survey(ClientLevel level, LocalPlayer player) {
        BlockPos origin = player.blockPosition();
        long tick = level.getGameTime();
        if (cachedLevel.get() == level && origin.equals(cachedOrigin)
                && tick >= cachedTick && tick - cachedTick < 20) return galleries;
        cachedLevel = new WeakReference<>(level);
        cachedOrigin = origin;
        cachedTick = tick;
        Map<Long, Integer> stateCache = new HashMap<>();
        Terrain world = new Terrain() {
            public int flags(int x, int y, int z) {
                long id = BlockPos.asLong(x, y, z);
                Integer previous = stateCache.get(id);
                if (previous != null) return previous;
                BlockPos p = new BlockPos(x, y, z);
                int bits = 0;
                if (!level.isOutsideBuildHeight(p) && level.hasChunkAt(p)) {
                    var s = level.getBlockState(p);
                    var shape = s.getCollisionShape(level, p);
                    if (shape.isEmpty()) {
                        if (s.getFluidState().isEmpty()) bits |= OPEN;
                    } else {
                        if (s.isFaceSturdy(level, p, Direction.UP)) bits |= SUPPORT;
                        // Thin decorations, rails, etc. are not the end or envelope of a gallery.
                        var b = shape.bounds();
                        if (b.getXsize() >= .49 && b.getZsize() >= .49 && b.getYsize() >= .49) bits |= WALL;
                    }
                }
                stateCache.put(id, bits);
                return bits;
            }
            public boolean dark(int x, int y, int z) {
                return stillDark(level, new Vec3(x + .5, y, z + .5));
            }
        };
        galleries = scan(world, origin.getX(), origin.getY(), origin.getZ());
        return galleries;
    }

    private static boolean walk(Terrain t, int x, int y, int z) {
        return (t.flags(x, y, z) & OPEN) != 0 && (t.flags(x, y + 1, z) & OPEN) != 0
                && (t.flags(x, y - 1, z) & SUPPORT) != 0;
    }

    private static boolean wall(Terrain t, int x, int y, int z) {
        return (t.flags(x, y, z) & WALL) != 0;
    }

    private static boolean roof(Terrain t, int x, int y, int z) {
        for (int i = 2; i <= 5; i++) if (wall(t, x, y + i, z)) return true;
        return false;
    }

    // Signed offsets to the side walls, not to adjacent lanes. This gives a stable common
    // centre/identity in a wider gallery even if the player rounds the corner on the other side.
    private static int edge(Terrain t, int x, int y, int z, int dx, int dz) {
        for (int i = 1; i <= 5; i++) {
            int xx = x + dx * i, zz = z + dz * i;
            if (wall(t, xx, y + 1, zz)) return i;
            if (!walk(t, xx, y, zz)) break;
        }
        return 0;
    }

    static List<Gallery> scan(Terrain t, int x, int y, int z) {
        var found = new ArrayList<Gallery>();
        if (!walk(t, x, y, z) || !roof(t, x, y, z)) return found;
        for (int approach = 0; approach < 4; approach++) {
            int ax = DX[approach], az = DZ[approach];
            for (int s = 0; s <= APPROACH; s++) {
                int ox = x + s * ax, oz = z + s * az;
                if (!walk(t, ox, y, oz)) break;
                // A genuine transverse approach is needed; turning the camera inside a straight
                // one-block shaft is not by itself another mine encounter.
                if (!walk(t, ox - ax, y, oz - az) || !walk(t, ox - 2 * ax, y, oz - 2 * az)) continue;
                for (int sign = -1; sign <= 1; sign += 2) {
                    int dx = az * sign, dz = -ax * sign;
                    if (!isCorner(t, ox, y, oz, ax, az, dx, dz)) continue;
                    var g = end(t, ox, y, oz, dx, dz);
                    if (g != null && found.stream().noneMatch(v -> v.key() == g.key())) found.add(g);
                }
            }
        }
        found.sort(java.util.Comparator.comparingInt(Gallery::length).reversed().thenComparingLong(Gallery::key));
        return found;
    }

    private static boolean isCorner(Terrain t, int x, int y, int z, int ax, int az, int dx, int dz) {
        // The side approach must actually turn past a wall. Multiple lanes in a straight shaft
        // or an empty hall must not masquerade as a branch just because they are walkable.
        for (int d = 1; d <= 6; d++) {
            int sx = x - ax * d, sz = z - az * d;
            if (!walk(t, sx, y, sz)) break;
            for (int k = 1; k <= 3; k++) {
                if (wall(t, sx + dx * k, y + 1, sz + dz * k)) return true;
                if (!walk(t, sx + dx * k, y, sz + dz * k)) break;
            }
        }
        return false;
    }

    @Nullable
    private static Gallery end(Terrain t, int ox, int y, int oz, int dx, int dz) {
        int walled = 0, covered = 0;
        for (int i = 1; i <= MAX_LENGTH; i++) {
            int x = ox + dx * i, z = oz + dz * i;
            if (!walk(t, x, y, z)) {
                int n = i - 1;
                // An unloaded edge, cliff, liquid, railing or isolated block isn't a solid far end.
                if (n < MIN_LENGTH || !wall(t, x, y, z) || !wall(t, x, y + 1, z)
                        || covered * 4 < n * 3 || walled * 4 < n * 3) return null;
                int ex = x - dx, ez = z - dz;
                int left = edge(t, ex, y, ez, -dz, dx), right = edge(t, ex, y, ez, dz, -dx);
                if (left == 0 || right == 0 || !roof(t, ex, y, ez)) return null;
                int minX = Math.min(ex - (left - 1) * dz, ex + (right - 1) * dz);
                int maxX = Math.max(ex - (left - 1) * dz, ex + (right - 1) * dz);
                int minZ = Math.min(ez + (left - 1) * dx, ez - (right - 1) * dx);
                int maxZ = Math.max(ez + (left - 1) * dx, ez - (right - 1) * dx);
                int mx = minX + (maxX - minX) / 2, mz = minZ + (maxZ - minZ) / 2;
                if (!walk(t, mx, y, mz) || !t.dark(mx, y, mz)
                        || !wall(t, mx + dx, y + 1, mz + dz)
                        || !t.dark(ex - dx * 2, y, ez - dz * 2)) return null;
                return new Gallery(mx, y, mz, n);
            }
            if (roof(t, x, y, z)) covered++;
            if (edge(t, x, y, z, -dz, dx) != 0 && edge(t, x, y, z, dz, -dx) != 0) walled++;
        }
        return null;
    }
}
