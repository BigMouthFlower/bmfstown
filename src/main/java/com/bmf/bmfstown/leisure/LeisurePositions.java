package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.entity.NavOps;
import com.bmf.bmfstown.entity.StandingClaims;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChiseledBookShelfBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;

/** Server-thread-only, unloaded spots are never queried or kept alive. Leases are not saved. */
final class LeisurePositions {
    private LeisurePositions() {}

    /** Public gathering requires a broad, level top. Paths and farmland are 15/16 high. */
    static boolean publicFloor(ServerLevel level, BlockPos feet) {
        if (feet == null || !level.hasChunkAt(feet)) return false;
        var below = feet.below();
        var floor = level.getBlockState(below);
        return floor.isFaceSturdy(level, below, Direction.UP)
                || floor.is(Blocks.DIRT_PATH) || floor.is(Blocks.FARMLAND);
    }

    static boolean publicAvailable(ServerLevel level, Resident self, BlockPos pos) {
        return publicFloor(level, pos) && available(level, self, pos);
    }

    static boolean holdPublic(ServerLevel level, Resident self, BlockPos pos) {
        return publicFloor(level, pos) && hold(level, self, pos);
    }

    static boolean available(ServerLevel level, Resident self, BlockPos pos) {
        if (!StandingClaims.available(level, self, pos)) return false;
        if (!level.hasChunkAt(pos) || !level.getFluidState(pos).isEmpty() || NavOps.hazardousColumn(level, pos)) {
            return false;
        }
        var at = pos.getBottomCenter();
        var box = new AABB(at.x - .42, at.y + .02, at.z - .42, at.x + .42, at.y + 1.72, at.z + .42);
        return level.noCollision(self, box) && level.getEntitiesOfClass(Resident.class, box,
                other -> other != self && other.isAlive() && !other.isSpectator()).isEmpty()
                && level.getEntitiesOfClass(net.minecraft.world.entity.player.Player.class, box,
                        other -> !other.isSpectator()).isEmpty();
    }

    static boolean hold(ServerLevel level, Resident resident, BlockPos pos) {
        if (pos == null || !available(level, resident, pos)) return false;
        return StandingClaims.holdLeisure(level, resident, pos);
    }

    static void release(ServerLevel level, Resident resident, BlockPos pos) {
        StandingClaims.releaseLeisure(level, resident, pos);
    }

    static boolean arrived(Resident resident, BlockPos pos) {
        return pos != null && Math.abs(resident.getY() - pos.getY()) <= .42
                && resident.distanceToSqr(pos.getBottomCenter()) <= .60 * .60;
    }

    static TownZone sharedRoom(ServerLevel level, Resident resident, BlockPos shelf, BlockPos stand) {
        if (stand == null || resident.getIdentity().townId() == null) return null;
        var town = TownSaveData.get(level).findTown(resident.getIdentity().townId().toString());
        if (town == null) return null;
        for (TownZone room : town.zones(TownWandMode.WORK)) {
            if (room.contains(shelf) && room.contains(stand)) return room;
        }
        return null;
    }

    static BlockPos byShelf(ServerLevel level, Resident resident, BlockPos shelf, BlockPos excluded) {
        return byShelf(level, resident, shelf, excluded, p -> true, true);
    }

    /** 同一套书架几何选点：调用方可先检查路径且不占点，再给实际选择的站位加占用。 */
    static BlockPos byShelf(ServerLevel level, Resident resident, BlockPos shelf, BlockPos excluded,
                            java.util.function.Predicate<BlockPos> route, boolean reserve) {
        if (!level.hasChunkAt(shelf)) return null;
        var state = level.getBlockState(shelf);
        if (!(state.getBlock() instanceof ChiseledBookShelfBlock)) return null;
        var front = state.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING);
        var townId = resident.getIdentity().townId();
        var town = townId == null ? null : TownSaveData.get(level).findTown(townId.toString());
        if (town == null) return null;
        var rooms = town.zones(TownWandMode.WORK).stream().filter(room -> room.contains(shelf)).toList();
        if (rooms.isEmpty()) return null;
        var candidates = new ArrayList<BlockPos>();
        for (int dy = 0; dy >= -2; dy--) for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) {
            int ahead = x * front.getStepX() + z * front.getStepZ();
            if (ahead < 0 || x * x + dy * dy + z * z >= 6.25 || (x == 0 && z == 0)) continue;
            var p = shelf.offset(x, dy, z);
            if (p.equals(excluded) || rooms.stream().noneMatch(room -> room.contains(p)) || !available(level, resident, p)
                    || level.getBlockState(p.below()).getCollisionShape(level, p.below()).isEmpty()) continue;
            var eye = p.getBottomCenter().add(0, resident.getEyeHeight(), 0);
            var hit = level.clip(new ClipContext(eye, Vec3.atCenterOf(shelf),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, resident));
            if (hit.getType() != HitResult.Type.MISS && !hit.getBlockPos().equals(shelf)) continue;
            candidates.add(p);
        }
        candidates.sort(Comparator.<BlockPos>comparingDouble(pos -> {
            int dx = pos.getX() - shelf.getX(), dz = pos.getZ() - shelf.getZ();
            int ahead = dx * front.getStepX() + dz * front.getStepZ();
            return resident.distanceToSqr(pos.getBottomCenter()) + (ahead == 0 ? 2.0 : 0.0)
                    + .5 * pos.distSqr(shelf) - (arrived(resident, pos) ? 20.0 : 0.0);
        }));
        int checks = 0;
        for (var candidate : candidates) {
            if (++checks > 7) break;
            // Navigation may initially give only a partial path around a closed door or an
            // unloaded line of sight. Try the legal destination with bounded recovery instead of
            // rejecting the whole library before the resident has taken a step.
            if (!NavOps.blocked(resident, candidate) && route.test(candidate)
                    && (!reserve || hold(level, resident, candidate))) return candidate;
        }
        return null;
    }
}
