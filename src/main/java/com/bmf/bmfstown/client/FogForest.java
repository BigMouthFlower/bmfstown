package com.bmf.bmfstown.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.function.Predicate;

/** Local, read-only evidence of a grove and a place to stand in a gap between trunks. */
final class FogForest {
    private FogForest() {}

    private static final int RADIUS = 26;
    private static final int[] COLUMNS = columns();
    private static final Grove GROVE = new Grove();
    private static ClientLevel lastLevel;

    static void reset() {
        lastLevel = null;
        GROVE.clear();
    }

    static void tick(ClientLevel level, LocalPlayer player) {
        if (lastLevel != level) {
            reset();
            lastLevel = level;
        }
        GROVE.advance(level, player.blockPosition());
    }

    static boolean inActivity(ClientLevel level, LocalPlayer player) {
        return lastLevel == level && GROVE.near(player.blockPosition());
    }

    @Nullable static Vec3 find(ClientLevel level, LocalPlayer player, Predicate<Vec3> hidden) {
        return lastLevel == level ? GROVE.place(level, player.position(), level.random, hidden) : null;
    }

    // One sweep serves the entire activity. No lookup tied to a roll scans terrain in bulk.
    private static int[] columns() {
        int[] result = new int[(2*RADIUS+1)*(2*RADIUS+1)];
        int n = 0;
        for (int radius=0; radius<=RADIUS; radius++) {
            for (int x=-radius;x<=radius;x++) for (int z=-radius;z<=radius;z++) {
                if (Math.max(Math.abs(x),Math.abs(z)) != radius || x*x+z*z>RADIUS*RADIUS) continue;
                result[n++]=(x+RADIUS)*64+z+RADIUS;
            }
        }
        return java.util.Arrays.copyOf(result,n);
    }

    static final class Grove {
        private BlockPos origin;
        private int next, pause;
        private List<BlockPos> roots = List.of(), building = new ArrayList<>();
        private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();

        void clear() {
            origin = null;
            next = pause = 0;
            roots = List.of();
            building = new ArrayList<>();
        }

        void advance(LevelReader level, BlockPos player) {
            if (origin != null && (horizontalSquared(origin,player) > 24*24 || Math.abs(origin.getY()-player.getY())>12)) clear();
            if (pause > 0) { pause--; return; }
            if (origin == null) origin = player.immutable();
            long began = System.nanoTime();
            for (int budget=0;budget<48 && next<COLUMNS.length;budget++) {
                int packed=COLUMNS[next++];
                int dx=(packed>>>6)-RADIUS, dz=(packed&63)-RADIUS;
                // No local grove: don't search a whole outer annulus around a cave or open plain.
                if (Math.max(Math.abs(dx),Math.abs(dz))==9 && !near(building,origin)) {
                    finish(player);
                    return;
                }
                BlockPos base = trunk(level,origin.getX()+dx,origin.getZ()+dz,origin.getY(),cursor);
                if (base!=null) building.add(base);
                if (System.nanoTime()-began>=350_000L) break;
            }
            if (next==COLUMNS.length) finish(player);
        }

        private void finish(BlockPos player) {
            roots=building;
            building=new ArrayList<>();
            next=0;
            pause=horizontalSquared(origin,player)<=4 ? 12 : 0;
            origin=player.immutable();
        }

        boolean near(BlockPos player) { return near(roots,player); }

        private static boolean near(List<BlockPos> trees,BlockPos player) {
            BlockPos first=null;
            for (BlockPos base:trees) {
                if (Math.abs(base.getY()-player.getY())>6 || horizontalSquared(base,player)>64) continue;
                if (first==null) first=base;
                else if (horizontalSquared(first,base)>=9) return true;
            }
            return false;
        }

        @Nullable Vec3 place(LevelReader level, Vec3 observer, RandomSource random, Predicate<Vec3> hidden) {
            return choose(level, observer, random, hidden, roots);
        }
    }

    /** Revalidate the selected pair and its ground against the current world, never just a cached drawing. */
    @Nullable private static Vec3 choose(LevelReader level, Vec3 observer, RandomSource random,
                                         Predicate<Vec3> hidden, List<BlockPos> trees) {
        if (trees.size() < 2) return null;
        int n = trees.size(), start = random.nextInt(n);
        var testedGaps = new HashSet<BlockPos>();
        int remainingPairs=768, remainingQueries=10;
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int i = 0; i < n; i++) {
            BlockPos a = trees.get((start+i)%n);
            for (int j = i + 1; j < n; j++) {
                if (--remainingPairs<0) return null;
                BlockPos b = trees.get((start+j)%n);
                int d = horizontalSquared(a, b);
                if (d < 9 || d > 121 || Math.abs(a.getY() - b.getY()) > 5) continue;
                for (int step = 0; step < 3; step++) {
                    double t = step == 0 ? 0.5 : (step == 1 ? 0.33 : 0.67);
                    BlockPos gap = BlockPos.containing(a.getX() + 0.5 + t * (b.getX() - a.getX()),
                            a.getY() + t * (b.getY() - a.getY()), a.getZ() + 0.5 + t * (b.getZ() - a.getZ()));
                    if (!testedGaps.add(gap)) continue;
                    double dx = gap.getX()+0.5-observer.x, dz = gap.getZ()+0.5-observer.z;
                    if (dx*dx+dz*dz > 400 || dx*dx+dz*dz < 90) continue;
                    Vec3 feet = standing(level, gap);
                    if (feet == null) continue;
                    double distance = feet.distanceToSqr(observer);
                    if (distance < 100 || distance > 400) continue;
                    if (--remainingQueries<0) return null;
                    if (hidden.test(feet)
                            && a.equals(trunk(level,a.getX(),a.getZ(),a.getY(),cursor))
                            && b.equals(trunk(level,b.getX(),b.getZ(),b.getY(),cursor))) return feet;
                }
            }
        }
        return null;
    }

    private static int horizontalSquared(BlockPos a, BlockPos b) {
        int x = a.getX() - b.getX(), z = a.getZ() - b.getZ();
        return x*x + z*z;
    }

    private static boolean log(BlockState state) {
        return state.is(BlockTags.LOGS)
                && (!state.hasProperty(RotatedPillarBlock.AXIS) || state.getValue(RotatedPillarBlock.AXIS) == Direction.Axis.Y);
    }

    @Nullable private static BlockPos trunk(LevelReader level, int x, int z, int y, BlockPos.MutableBlockPos cursor) {
        if (!level.hasChunkAt(cursor.set(x,y,z))) return null;
        // Probe a standing trunk at overlapping heights so small terrain changes need no surface heightmap.
        int hit = Integer.MIN_VALUE;
        for (int offset = 1; offset <= 7; offset += 3) {
            if (log(level.getBlockState(cursor.set(x,y+offset,z)))) { hit=y+offset; break; }
            if (log(level.getBlockState(cursor.set(x,y-offset,z)))) { hit=y-offset; break; }
        }
        if (hit == Integer.MIN_VALUE) return null;
        int base = hit;
        while (base > y-8 && log(level.getBlockState(cursor.set(x,base-1,z)))) base--;
        if (!log(level.getBlockState(cursor.set(x,base+1,z)))) return null;
        BlockState floor = level.getBlockState(cursor.set(x,base-1,z));
        if (log(floor) || floor.is(BlockTags.LEAVES) || floor.getCollisionShape(level,cursor).isEmpty()) return null;
        // Check the crown, including sparse spruce and off-axis crowns, without assuming a species or biome.
        for (int h=2; h<=26; h++) {
            if (level.getBlockState(cursor.set(x,base+h,z)).is(BlockTags.LEAVES)) return new BlockPos(x,base,z);
            if ((h&1)==0) {
                for (Direction dir:Direction.Plane.HORIZONTAL) {
                    cursor.set(x+dir.getStepX(),base+h,z+dir.getStepZ());
                    if (level.hasChunkAt(cursor) && level.getBlockState(cursor).is(BlockTags.LEAVES)) return new BlockPos(x,base,z);
                }
            }
        }
        return null;
    }

    @Nullable private static Vec3 standing(LevelReader level, BlockPos gap) {
        if (!level.hasChunkAt(gap)) return null;
        for (int dy=2;dy>=-3;dy--) {
            BlockPos support=gap.offset(0,dy-1,0);
            BlockState floor=level.getBlockState(support);
            if (floor.is(BlockTags.LEAVES) || log(floor) || !floor.getFluidState().isEmpty()) continue;
            double top=0;
            for (AABB part:floor.getCollisionShape(level,support).toAabbs()) {
                if (part.minX<=0.2 && part.maxX>=0.8 && part.minZ<=0.2 && part.maxZ>=0.8)
                    top=Math.max(top,part.maxY);
            }
            if (top<=0) continue;
            Vec3 p = new Vec3(gap.getX()+0.5,support.getY()+top,gap.getZ()+0.5);
            AABB body = new AABB(p.x-.31,p.y+.0001,p.z-.31,p.x+.31,p.y+1.875,p.z+.31);
            if (!level.noCollision(body) || level.containsAnyLiquid(body)) continue;
            return p;
        }
        return null;
    }
}