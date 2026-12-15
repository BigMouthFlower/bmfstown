package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.entity.NavOps;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.SeatEntity;
import com.bmf.bmfstown.entity.profile.EverydayTemperament;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.town.TownWandMode;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/** One modest opportunity to pause where the resident already is. No path, reward or inferred preference. */
final class QuietObservation implements LeisureActivity {
    enum Kind { REST, SUN, WATER, FLOWER, RAIN }

    private BlockPos feet;
    private BlockPos target;
    private Kind kind;
    private SeatEntity seat;
    private UUID townId;
    private int remaining;

    @Override
    public boolean canStart(Resident r, ServerLevel level) {
        if (!r.onGround() || r.isPublicWatchUnsafe() || RoadGreeting.occupied(r)) return false;
        var town = r.boundTown();
        feet = r.blockPosition();
        if (town == null || !town.containsEntity(feet) || !LeisurePositions.arrived(r, feet)
                || !LeisurePositions.publicAvailable(level, r, feet)
                || level.getBlockState(feet.below()).is(Blocks.DIRT_PATH)
                || level.getBlockState(feet.below()).is(Blocks.FARMLAND)
                || town.zones(TownWandMode.GRAVEYARD).stream().anyMatch(z -> z.contains(feet))
                || town.zones(TownWandMode.HOUSING).stream().anyMatch(z -> z.contains(feet))) return false;
        townId = town.id();
        if (level.isRainingAt(feet.above())) return false;
        if (sunVisible(r, level)) {
            kind = Kind.SUN;
            target = sunTarget(level, feet);
            return true;
        }
        // One local search when offered (at most 7 x 7 x 3 blocks); stop on the first visible feature.
        boolean rain = level.isRaining() && RainShelter.covered(level, town, feet);
        for (var p : BlockPos.withinManhattan(feet, 3, 1, 3)) {
            if (p.getX() == feet.getX() && p.getZ() == feet.getZ() || !level.hasChunkAt(p)) continue;
            Kind found = rain && p.getY() == feet.getY() && level.isRainingAt(p.above())
                    ? Kind.RAIN : feature(level, p);
            if (found == null || !visible(r, level, point(found, p))) continue;
            target = p.immutable();
            kind = found;
            return true;
        }
        // A plain rest is possible, not the automatic outcome of a failed search.
        kind = Kind.REST;
        return !level.isRaining() && r.getRandom().nextBoolean();
    }

    static Kind feature(ServerLevel level, BlockPos p) {
        if (!level.hasChunkAt(p)) return null;
        var state = level.getBlockState(p);
        if (state.is(BlockTags.FLOWERS) && !state.is(Blocks.WITHER_ROSE)) return Kind.FLOWER;
        if (state.is(Blocks.WATER) && level.getFluidState(p.above()).isEmpty()
                && level.getBlockState(p.above()).isAir()) return Kind.WATER;
        return null;
    }

    private static Vec3 point(Kind kind, BlockPos p) {
        return Vec3.atBottomCenterOf(p).add(0, kind == Kind.RAIN ? 1.3 : kind == Kind.WATER ? .96 : .5, 0);
    }

    static boolean visible(Resident r, ServerLevel level, Vec3 at) {
        var from = r.getEyePosition();
        if (!level.hasChunksAt(BlockPos.containing(from), BlockPos.containing(at))) return false;
        return level.clip(new ClipContext(from, at, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, r))
                .getType() == HitResult.Type.MISS;
    }

    static BlockPos sunTarget(ServerLevel level, BlockPos origin) {
        return origin.offset(Math.floorMod(level.getDayTime(), 24000L) < 6000 ? 12 : -12, 2, 0);
    }

    static boolean sunVisible(Resident r, ServerLevel level) {
        long t = Math.floorMod(level.getDayTime(), 24000L);
        if (level.dimension() != Level.OVERWORLD || !level.dimensionType().hasSkyLight()
                || level.dimensionType().hasFixedTime() || level.isRaining()
                || t > 1000 && (t < 11000 || t > 12400) || !level.canSeeSky(r.blockPosition().above())) return false;
        var at = sunTarget(level, r.blockPosition());
        return level.hasChunkAt(at) && level.canSeeSky(at) && visible(r, level, Vec3.atCenterOf(at));
    }

    @Override
    public boolean start(Resident r, ServerLevel level) {
        if (kind == null || !LeisurePositions.holdPublic(level, r, feet)) return false;
        int focus = r.axisValue(PersonalityAxis.FOCUS);
        remaining = 100 + (int)(40 * EverydayTemperament.tendency(focus));
        // Ride only once the leisure goal actually controls MOVE. Looking at a flower or rain is standing.
        return true;
    }

    private boolean valid(Resident r, ServerLevel level) {
        if (feet == null || r.level() != level || !townId.equals(r.getIdentity().townId())
                || r.isInWaterOrBubble() || r.hurtTime > 0 || r.isOnFire() || r.isUnderThreat()
                || r.isUsingItem() || !r.isAlive() || r.isRemoved() || !level.hasChunkAt(feet)
                || !LeisurePositions.publicFloor(level, feet) || NavOps.hazardousColumn(level, feet)
                || level.isRainingAt(feet.above())
                || (seat != null ? !seat.isAlive() || r.getVehicle() != seat : r.isPassenger() || !LeisurePositions.arrived(r, feet))) return false;
        if (remaining % 5 != 0) return true;
        var town = r.boundTown();
        if (town == null || !town.containsEntity(feet) || !LeisurePositions.holdPublic(level, r, feet)) return false;
        return switch (kind) {
            case SUN -> sunVisible(r, level) && target.equals(sunTarget(level, feet));
            case WATER, FLOWER -> feature(level, target) == kind && visible(r, level, point(kind, target));
            case RAIN -> level.hasChunkAt(target) && level.isRainingAt(target.above())
                    && RainShelter.covered(level, town, feet) && visible(r, level, point(kind, target));
            case REST -> true;
        };
    }

    @Override
    public boolean tick(Resident r, ServerLevel level) {
        if (remaining <= 0 || !valid(r, level)) {
            abort(r, level);
            return false;
        }
        r.getNavigation().stop();
        if (kind == Kind.REST || kind == Kind.WATER) {
            if (seat == null) seat = SeatEntity.sitOnGround(r, feet, target);
            if (seat == null) {
                abort(r, level);
                return false;
            }
            seat.ping();
        }
        if (kind == Kind.RAIN) LeisureIcon.SHELTER.signal(r);
        if (target != null) {
            var at = point(kind, target);
            r.getLookControl().setLookAt(at.x, at.y, at.z, 20F, 25F);
        }
        remaining--;
        return true;
    }

    @Override
    public void abort(Resident r, ServerLevel level) {
        if (seat != null && seat.isAlive()) seat.evict();
        if (feet != null) LeisurePositions.release(level, r, feet);
        seat = null;
        feet = null;
        remaining = 0;
    }
}
