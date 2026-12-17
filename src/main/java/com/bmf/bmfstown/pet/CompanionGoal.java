package com.bmf.bmfstown.pet;

import com.bmf.bmfstown.block.GraveStoneBlock;
import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.town.GraveyardData;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.Fox;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.EnumSet;
import java.util.UUID;

/** No tickets, no owner movement. Only the wolf follows; a blocked return is retried later. */
final class CompanionGoal extends Goal {
    private final Animal pet;
    private long nextDecision;
    private long until;
    private long nextVisit;
    private long visitUntil;
    private boolean sitting;
    private boolean resting;
    private boolean visiting;
    private boolean saddleDog;
    private CompanionData.Bond bond;
    private BlockPos destination;

    private CompanionGoal(Animal pet) {
        this.pet = pet;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    static void attach(Animal pet) {
        if (pet.goalSelector.getAvailableGoals().stream().noneMatch(g -> g.getGoal() instanceof CompanionGoal))
            pet.goalSelector.addGoal(1, new CompanionGoal(pet));
    }

    private boolean free() {
        return pet.isAlive() && pet.getLeashData() == null && !pet.isPassenger() && !pet.isVehicle()
                && !Companions.playerOwned(pet) && !pet.isOnFire() && pet.hurtTime <= 0 && !pet.isInWaterOrBubble()
                && !pet.isInLava() && !pet.isFreezing() && pet.getTarget() == null;
    }

    @Override
    public boolean canUse() {
        if (!(pet.level() instanceof ServerLevel level) || !free()) return false;
        long now = level.getGameTime();
        if (now < nextDecision) return false;
        nextDecision = now + 10 + pet.getRandom().nextInt(11);
        bond = CompanionData.get(level).lookup(pet.getUUID());
        if (bond == null) return false;
        saddleDog = false;
        resting = false;
        visiting = false;
        destination = null;
        until = now + 60;
        if (bond.bereavement() != null) {
            if (now >= nextVisit) {
                nextVisit = now + 2400 + pet.getRandom().nextInt(1201);
                visitUntil = now + 400;
            }
            if (now < visitUntil) {
                BlockPos grave = grave(level, bond.bereavement());
                if (grave != null && grave.closerToCenterThan(pet.position(), 32)) {
                    visiting = true;
                    if (grave.closerToCenterThan(pet.position(), 2.5)) {
                        destination = grave;
                        resting = true;
                        until = visitUntil;
                        return true;
                    }
                    var path = pet.getNavigation().createPath(grave, 2);
                    if (path != null && path.canReach()) {
                        destination = grave;
                        return true;
                    }
                    // A just-loaded animal may not yet have a ground contact or navigation region.
                    // A failed path yields to home/wait, then retries with a bounded delay.
                    nextVisit = now + 100;
                }
                visitUntil = now;
            }
        } else if (pet.getType() == EntityType.WOLF && level.getEntity(bond.owner()) instanceof Resident owner
                && owner.isAlive() && !owner.isSleeping()) {
            double distance = pet.distanceToSqr(owner);
            // Ordinary companions keep their distance. A knight dog must actually reach
            // the two-block boarding range before the owner's next spontaneous stroll.
            saddleDog = KnightDogs.mount(owner) == pet;
            if (distance <= (saddleDog ? 4 : 25)) return false;
            if (distance > 24 * 24 && relocate(level, pet, owner)) return false;
            if (distance > 32 * 32) return false;
            destination = owner.blockPosition();
            until = now + 20;
            return true;
        }
        visiting = false;
        TownZone home = bond.home(level);
        if (home == null) return bond.bereavement() != null && waitHere();
        if (home.contains(pet.blockPosition())) {
            if (bond.bereavement() == null && pet.getRandom().nextInt(3) != 0) return false;
            resting = true;
            sitting = pet.onGround();
            until = now + 100 + pet.getRandom().nextInt(201);
            return true;
        }
        destination = homeStep(level, home);
        if (destination == null && bond.bereavement() != null) return waitHere();
        return destination != null;
    }

    private boolean waitHere() {
        resting = true;
        return true;
    }

    /** Approach a distant home in loaded steps. No full-volume house or bed scan. */
    private BlockPos homeStep(ServerLevel level, TownZone home) {
        BlockPos min = home.min(), max = home.max();
        int x = Mth.clamp(pet.getBlockX(), min.getX(), max.getX());
        int z = Mth.clamp(pet.getBlockZ(), min.getZ(), max.getZ());
        int y = Mth.clamp(pet.getBlockY(), min.getY(), max.getY());
        Vec3 delta = Vec3.atBottomCenterOf(new BlockPos(x, y, z)).subtract(pet.position());
        if (delta.lengthSqr() > 144) {
            var step = BlockPos.containing(pet.position().add(delta.normalize().scale(12)));
            return level.hasChunkAt(step) ? step : null;
        }
        int cx = min.getX() + (max.getX() - min.getX()) / 2;
        int cz = min.getZ() + (max.getZ() - min.getZ()) / 2;
        var center = new BlockPos(cx, y, cz);
        if (!level.hasChunkAt(center)) return null;
        return center;
    }

    @Override
    public void start() {
        pet.getNavigation().stop();
        if (sitting) sit(true);
        if (!resting && destination != null) {
            if (!pet.getNavigation().moveTo(destination.getX() + .5, destination.getY(),
                    destination.getZ() + .5, visiting ? 2 : 0, pet.getType() == EntityType.WOLF && bond.bereavement() == null
                            ? Speeds.follow() : Speeds.normal())) {
                if (visiting) visitUntil = 0;
                until = 0;
            }
        }
    }

    @Override
    public boolean canContinueToUse() {
        if (!(pet.level() instanceof ServerLevel level) || !free() || level.getGameTime() >= until
                || !bond.equals(CompanionData.get(level).lookup(pet.getUUID()))) return false;
        if (sitting) {
            var home = bond.home(level);
            if (home == null || !home.contains(pet.blockPosition())) return false;
        }
        if (visiting) {
            if (!level.hasChunkAt(destination) || !(level.getBlockState(destination).getBlock() instanceof GraveStoneBlock))
                return false;
            var actual = GraveyardData.get(level).graveAt(destination);
            if (actual == null || !actual.id().equals(bond.bereavement())) return false;
        }
        if (!resting && !visiting && pet.getType() == EntityType.WOLF && bond.bereavement() == null
                && level.getEntity(bond.owner()) instanceof Resident owner && owner.isAlive()
                && !owner.isSleeping() && pet.distanceToSqr(owner) < (saddleDog ? 2.25 : 6.25)) return false;
        return resting || !pet.getNavigation().isDone();
    }

    @Override
    public void tick() {
        if (visiting) pet.getLookControl().setLookAt(destination.getCenter());
    }

    @Override
    public void stop() {
        if (sitting) sit(false);
        sitting = false;
        // Mounting can hand navigation to the rider before this old follow goal stops.
        if (!pet.isVehicle()) pet.getNavigation().stop();
    }

    private void sit(boolean value) {
        if (pet instanceof TamableAnimal tame && !Companions.playerOwned(pet)) tame.setInSittingPose(value);
        if (pet instanceof Fox fox) fox.setSitting(value);
    }

    private static BlockPos grave(ServerLevel level, UUID id) {
        BlockPos grave = GraveyardData.get(level).burialSite(id);
        return grave != null && level.hasChunkAt(grave)
                && level.getBlockState(grave).getBlock() instanceof GraveStoneBlock ? grave : null;
    }

    static boolean relocate(ServerLevel level, Animal pet, Resident owner) {
        if (pet.getType() != EntityType.WOLF || owner.level() != level || pet.level() != level
                || !owner.isAlive() || !pet.isAlive() || !owner.onGround() || pet.isPassenger() || pet.isVehicle()
                || pet.getLeashData() != null || Companions.playerOwned(pet)) return false;
        var bond = CompanionData.get(level).lookup(pet.getUUID());
        if (bond == null || !bond.owner().equals(owner.getUUID()) || bond.bereavement() != null) return false;
        var origin = owner.blockPosition();
        int start = pet.getRandom().nextInt(4);
        for (int i = 0; i < 4; i++) {
            var direction = Direction.from2DDataValue((start + i) % 4);
            for (int y : new int[]{0, 1, -1}) {
                var near = origin.relative(direction, 2).above(y);
                if (!safe(level, pet, near)) continue;
                pet.getNavigation().stop();
                pet.moveTo(near.getX() + .5, near.getY(), near.getZ() + .5, pet.getYRot(), pet.getXRot());
                pet.setDeltaMovement(Vec3.ZERO);
                pet.fallDistance = 0;
                return true;
            }
        }
        return false;
    }

    static boolean safe(ServerLevel level, Animal pet, BlockPos p) {
        if (!level.isInWorldBounds(p.below()) || !level.isInWorldBounds(p.above())
                || !level.getWorldBorder().isWithinBounds(p)
                || !level.hasChunksAt(p.offset(-1, -1, -1), p.offset(1, 1, 1))) return false;
        var base = level.getBlockState(p.below());
        if (!base.isCollisionShapeFullBlock(level, p.below()) || !base.getFluidState().isEmpty()
                || base.is(Blocks.MAGMA_BLOCK) || base.is(Blocks.CACTUS) || base.is(Blocks.POWDER_SNOW)
                || !level.isEmptyBlock(p) || !level.isEmptyBlock(p.above())) return false;
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            var edge = p.relative(direction);
            var state = level.getBlockState(edge);
            if (!state.getFluidState().isEmpty() || state.is(net.minecraft.tags.BlockTags.FIRE)
                    || state.is(Blocks.CACTUS) || state.is(Blocks.POWDER_SNOW)
                    || state.is(Blocks.SWEET_BERRY_BUSH) || state.is(Blocks.WITHER_ROSE)
                    || state.getBlock() instanceof net.minecraft.world.level.block.CampfireBlock
                    || level.getBlockState(edge.below()).is(Blocks.MAGMA_BLOCK)) return false;
        }
        var box = pet.getBoundingBox().move(Vec3.atBottomCenterOf(p).subtract(pet.position()));
        return level.noCollision(pet, box) && level.getEntities(pet, box).isEmpty();
    }
}
