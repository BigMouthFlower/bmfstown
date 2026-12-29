package com.bmf.bmfstown.entity;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.control.MoveControl;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.navigation.WaterBoundPathNavigation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.pathfinder.Path;

/** Surface strokes use vanilla fluid travel, drag and collision. Ground routes keep
 * ownership of bridges, doors and shore approaches; only an escort in water uses
 * the water navigator. No new destination, teleport or forced chunk load. */
final class ResidentSwimControl extends MoveControl {
    static final EntityDimensions DIMENSIONS = EntityDimensions.scalable(0.6F, 0.6F).withEyeHeight(0.4F);
    private final Resident resident;
    private WaterBoundPathNavigation escort;
    private int urgentSteerTick = -1;
    private int diveTick = -1;
    private double diveY;

    void underpass(int waterY) {
        diveTick = resident.tickCount;
        diveY = waterY + (1.0 - DIMENSIONS.height()) * 0.5;
    }

    static void steerUrgently(Resident r, double x, double y, double z) {
        r.getMoveControl().setWantedPosition(x, y, z, com.bmf.bmfstown.config.Speeds.normal());
        if (r.getMoveControl() instanceof ResidentSwimControl control) control.urgentSteerTick = r.tickCount;
    }

    private BlockPos planned;
    private int nextPlan, lastEscort = -100, lastStroke = -100;

    ResidentSwimControl(Resident resident) {
        super(resident);
        this.resident = resident;
    }

    // The native FloatGoal bobs partly above a fluid surface. A single dry tick
    // is not landfall; otherwise a stranded resident forgets every route sample.
    static boolean nearWater(Resident r) {
        if (r.isInWater()) return true;
        if (r.onGround()) return false;
        BlockPos p=r.blockPosition();
        var f=r.level().getFluidState(p);
        if(!f.is(FluidTags.WATER)){p=p.below(); f=r.level().getFluidState(p);}
        return f.is(FluidTags.WATER) && r.getY()<=p.getY()+f.getHeight(r.level(),p)+0.33D;
    }

    private static boolean deep(Resident r) {
        if (!nearWater(r) || r.isPassenger() || r.isSleeping() || !r.isAlive() || r.isNoAi()) return false;
        var p=r.blockPosition();
        return r.isUnderWater() || r.getFluidHeight(FluidTags.WATER) > 0.56D
                || r.level().getFluidState(p.below()).is(FluidTags.WATER)
                && (r.level().getFluidState(p).is(FluidTags.WATER)
                    || r.level().getFluidState(p.below(2)).is(FluidTags.WATER));
    }

    // A stranded swimmer also treads water while looking for a route.
    // Establish the compact pose before the next movement tick, rather than
    // waiting for a path that a still-standing body cannot finish.
    static void requestStroke(Resident r) {
        if (r.getMoveControl() instanceof ResidentSwimControl c && deep(r)) {
            c.lastStroke=r.tickCount;
            updatePose(r);
        }
    }

    static void updatePose(Resident r) {
        if (r.level().isClientSide) return; // shared flag and pose are authoritative entity data
        boolean swim = r.getMoveControl() instanceof ResidentSwimControl c && deep(r)
                && (c.hasWanted() || !r.getNavigation().isDone() || r.tickCount - c.lastStroke <= 4
                || r.tickCount - c.lastEscort <= 2);
        r.setSwimming(swim);
        if (swim) {
            if (r.hasPose(Pose.STANDING) || r.hasPose(Pose.CROUCHING)) r.setPose(Pose.SWIMMING);
        } else if (r.hasPose(Pose.SWIMMING) && (r.isPassenger()
                || r.level().noCollision(r, r.getDimensions(Pose.STANDING).makeBoundingBox(r.position()).deflate(1E-7D)))) {
            r.setPose(Pose.STANDING);
        }
    }

    static final class FallbackFloat extends FloatGoal {
        private final Resident resident;
        FallbackFloat(Resident r) { super(r); this.resident = r; }
        @Override public boolean canUse() {
            return super.canUse() && (!resident.isSwimming() || resident.isInLava());
        }
    }

    static Path escortPath(Resident r) {
        if (!(r.getMoveControl() instanceof ResidentSwimControl c) || c.escort == null
                || r.tickCount - c.lastEscort > 2 || c.escort.isDone()) return null;
        return c.escort.getPath();
    }

    static void endEscort(Resident r) {
        if (r.getMoveControl() instanceof ResidentSwimControl c && c.escort != null) {
            c.escort.stop();
            c.planned = null;
            c.lastEscort = -100;
            c.nextPlan = 0;
        }
    }

    static boolean follow(Resident r, Player player) {
        if (!(r.getMoveControl() instanceof ResidentSwimControl c) || !deep(r)
                || !player.isInWater() || !player.isAlive() || r.getAirSupply() < 60) {
            endEscort(r);
            return false;
        }
        if (c.escort == null) c.escort = new WaterBoundPathNavigation(r, r.level());
        c.lastEscort = r.tickCount;
        if (r.tickCount >= c.nextPlan) {
            c.nextPlan = r.tickCount + 12;
            BlockPos p = player.blockPosition();
            if (!r.level().hasChunkAt(p)) { endEscort(r); return false; }
            if (!r.level().getFluidState(p).is(FluidTags.WATER)) p = p.below();
            if (!r.level().getFluidState(p).is(FluidTags.WATER)) { endEscort(r); return false; }
            // Aim at breathable water above the player, not the bottom of a ravine.
            while (p.getY() < r.level().getMaxBuildHeight() - 1
                    && r.level().getFluidState(p.above()).is(FluidTags.WATER)) p = p.above();
            if (!r.level().getBlockState(p.above()).getCollisionShape(r.level(), p.above()).isEmpty()) {
                endEscort(r);
                return false;
            }
            if (!p.equals(c.planned) || c.escort.isDone()) {
                c.planned = p;
                Path path = c.escort.createPath(p, 0);
                if (path == null || !path.canReach() || !c.escort.moveTo(path, 1D)) return false;
            }
        }
        if (c.escort.isDone()) return false;
        r.getNavigation().stop();
        c.escort.tick();
        return true;
    }

    @Override public void setWantedPosition(double x,double y,double z,double speed) {
        // A ground jump cannot wait for land while an actual swimmer follows a water route.
        if (nearWater(resident) && operation == Operation.JUMPING) operation = Operation.WAIT;
        super.setWantedPosition(x,y,z,speed);
    }
    @Override public void tick() {
        boolean onLand = !nearWater(resident) && !resident.isInLava();
        boolean driving = operation == Operation.MOVE_TO || operation == Operation.JUMPING;
        boolean urgent = urgentSteerTick == resident.tickCount ||
                resident.getNavigation() instanceof ResidentGroundNavigation n && n.sprintRoute && !n.isDone();
        boolean sprint = driving && onLand && urgent && LandGait.eligible(resident);
        if (sprint != resident.isSprinting()) resident.setSprinting(sprint);
        if (onLand && driving) {
            // The legacy default attribute (.5) encodes villager units. Convert it to
            // player travel acceleration (.1); vanilla owns friction, effects and the
            // sprint modifier. Full forward input avoids Mob.setSpeed applying the
            // attribute a second time through move-relative's input vector.
            // Vanilla Player.createAttributes widens 0.1F (not 0.1D) to double.
            // Preserve that bit before sprint is multiplied, including on old saves.
            speedModifier = (com.bmf.bmfstown.config.Speeds.normal() / 0.6D) * ((double)0.1F / 0.5D);
            boolean stride = operation == Operation.JUMPING ||
                    resident.distanceToSqr(wantedX, wantedY, wantedZ) >= 2.5000003E-7;
            super.tick();
            if (stride) resident.setZza(1F);
            // Keep the old full-block collision step for tight workstations. On an
            // actual ascending path in the open, take the ordinary jump instead
            // of climbing the entire block without a take-off or energy cost.
            double rise = wantedY - resident.getY();
            if (stride && resident.onGround() && !resident.getNavigation().isDone()
                    && rise > 0.600001D && rise <= resident.maxUpStep() + 1E-6
                    && approachingRise()
                    && resident.level().noCollision(resident, resident.getBoundingBox().expandTowards(0,1.25D,0)))
                resident.getJumpControl().jump();
            return;
        }
        if (!deep(resident) || operation != Operation.MOVE_TO) {
            super.tick();
            if (resident.isSwimming() && deep(resident)) balanceDepth();
            return;
        }
        double dx = wantedX - resident.getX(), dz = wantedZ - resident.getZ();
        double horizontal = Math.hypot(dx, dz);
        if (horizontal < 0.035D) { super.tick(); return; }
        lastStroke = resident.tickCount;
        operation = Operation.WAIT;
        float yaw = (float) (Mth.atan2(dz, dx) * 180D / Math.PI) - 90F;
        resident.setYRot(rotlerp(resident.getYRot(), yaw, 55F));
        resident.yBodyRot = resident.getYRot();
        float speed = (float) (speedModifier * resident.getAttributeValue(Attributes.MOVEMENT_SPEED));
        resident.setSpeed(speed);
        resident.setXxa(0F);
        resident.setZza(Mth.clamp(speed * 3.2F, 0F, 1F));
        balanceDepth();
        if (diveTick != resident.tickCount && resident.horizontalCollision && wantedY > resident.getY() + 0.12D)
            resident.getJumpControl().jump();
    }

    private boolean approachingRise() {
        double dx=wantedX-resident.getX(), dz=wantedZ-resident.getZ(), length=Math.hypot(dx,dz);
        if (length<1.1D) return true;
        // Smoothed navigation can skip the very first node on a raised floor.
        var ahead=resident.getBoundingBox().move(dx*.6D/length,0,dz*.6D/length);
        return !resident.level().noCollision(resident,ahead) && resident.level().noCollision(resident,ahead.move(0,1.01D,0));
    }

    /** Feed a bounded upward stroke to living fluid travel; deep water and depleted
     * air bias upward, but grant no underwater breathing or damage immunity. */
    private void balanceDepth() {
        BlockPos feet = resident.blockPosition();
        BlockPos above = feet.above();
        double rise;
        if (diveTick == resident.tickCount)
            rise = Mth.clamp((diveY - resident.getY()) * 0.55D, -0.14D, 0.10D);
        else if (resident.level().getFluidState(above).is(FluidTags.WATER))
            rise = resident.getAirSupply() < 60 ? 0.14D : 0.10D;
        else {
            var f = resident.level().getFluidState(feet);
            if (!f.is(FluidTags.WATER)) { feet = feet.below(); f = resident.level().getFluidState(feet); }
            if (!f.is(FluidTags.WATER)) return;
            double face = feet.getY() + f.getHeight(resident.level(), feet);
            rise = Mth.clamp((face + 0.075D - resident.getEyeY()) * 0.55D, -0.04D, 0.13D);
        }
        var v = resident.getDeltaMovement();
        resident.setDeltaMovement(v.x, v.y + Mth.clamp((rise - v.y) * 0.38D + 0.008D, -0.035D, 0.055D), v.z);
    }
}
