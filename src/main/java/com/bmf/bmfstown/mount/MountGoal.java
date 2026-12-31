package com.bmf.bmfstown.mount;

import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.entity.NavOps;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.pet.KnightDogs;
import com.bmf.bmfstown.mixin.LivingChargeAccessor;
import com.bmf.bmfstown.town.TownShelters;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.Wolf;
import net.minecraft.world.entity.animal.horse.Horse;
import net.minecraft.world.phys.Vec3;

import java.util.EnumSet;
import java.util.function.BooleanSupplier;

/** Fetch/return only. Existing retaliation, combat goals, shield checks and melee cadence stay authoritative. */
public final class MountGoal extends Goal {
    private final Resident owner;
    private Animal mount;
    private BlockPos home;
    private long next, deadline;
    private boolean returning;
    private LivingEntity lastMountTarget;
    private Wolf strolling;
    private net.minecraft.world.level.pathfinder.Path drivenPath;
    private LivingEntity chargeTarget;
    private Vec3 start;
    private long chargeUntil;
    private long lastCharge = Long.MIN_VALUE;

    public MountGoal(Resident owner) {
        this.owner = owner;
        setFlags(EnumSet.of(Flag.MOVE));
    }

    private static boolean ready(Resident rider, Animal animal) {
        return animal != null && animal.isAlive() && !animal.isVehicle() && !animal.isPassenger()
                && !animal.isBaby() && !animal.isNoAi() && rider.canControlVehicle()
                && animal.getLeashData() == null && animal.level() == rider.level()
                && !animal.isOnFire() && !animal.isInWaterOrBubble() && !rider.isPassenger()
                && rider.distanceToSqr(animal) <= 4 && rider.hasLineOfSight(animal)
                && rider.level().noCollision(rider, riderBox(rider, animal, animal.position()));
    }

    private static AABB riderBox(Resident rider, Animal animal, Vec3 at) {
        // Match Entity.positionRider, including horse standing animation and creature attachment.
        return rider.getDimensions(Pose.STANDING).makeBoundingBox(animal.getPassengerRidingPosition(rider)
                .subtract(rider.getVehicleAttachmentPoint(animal)).add(at.subtract(animal.position())));
    }

    private static boolean routeSafe(Resident rider, Animal animal, ServerLevel level) {
        var path = animal.getNavigation().getPath();
        if (path == null || path.isDone()) return true;
        Vec3 next = path.getNextEntityPos(animal);
        // Vanilla computes this path for the mount's size, which can fit under roofs the rider cannot.
        return animal.position().distanceToSqr(next) > 4
                || level.hasChunkAt(BlockPos.containing(next)) && level.noBlockCollision(rider, riderBox(rider, animal, next));
    }

    private boolean board(Animal animal) {
        if (!ready(owner, animal)) return false;
        if (animal instanceof Wolf wolf) wolf.setInSittingPose(false);
        owner.getNavigation().stop();
        animal.getNavigation().stop();
        if (!owner.startRiding(animal)) return false;
        if (owner.getControlledVehicle() != animal) {
            owner.stopRiding();
            return false;
        }
        if (animal instanceof Horse horse) StableHerd.get((ServerLevel)owner.level()).mark(horse, true);
        return true;
    }

    public void beginStroll() {
        if (owner.isWarrior() && !com.bmf.bmfstown.entity.WarriorDuty.active(owner)) return;
        if (!KnightDogs.knight(owner) || !(owner.level() instanceof ServerLevel level)
                || TownShelters.active(level, owner.boundTown()) || owner.isUnderThreat() || owner.isSleepRoutineActive()
                || owner.isForaging() || owner.getRandom().nextInt(5) != 0) return;
        Wolf dog = KnightDogs.mount(owner);
        if (board(dog)) strolling = dog;
    }

    public void endStroll() {
        if (strolling != null && owner.getVehicle() == strolling && owner.getTarget() == null) owner.stopRiding();
        strolling = null;
    }

    private void drive(Animal animal, double modifier) {
        var nav = animal.getNavigation();
        if (nav.isDone()) return;
        drivenPath = nav.getPath();
        nav.setSpeedModifier(modifier);
    }

    /** Cancel only this rider's route if the ride ends outside the goal, e.g. by ejection. */
    public void dismounted(Entity previous) {
        if (drivenPath != null && previous instanceof Animal animal && !animal.isVehicle()
                && animal.getNavigation().getPath() == drivenPath) animal.getNavigation().stop();
        drivenPath = null;
    }

    public void tickMounted() {
        if (!(owner.level() instanceof ServerLevel level)) return;
        LivingEntity target = owner.getTarget();
        if(target==null&&com.bmf.bmfstown.entity.EquipmentRepairGoal.reserveBeforeDismount(owner)){
            strolling=null;chargeTarget=null;return;
        }
        boolean battle = target != null && target.isAlive() && !owner.isSleepRoutineActive() && !owner.isInWall();
        // Vanilla Mob.getNavigation() already delegates to the controlled vehicle. Follow and
        // melee keep a single authoritative path; do not start a rival path from this tick.
        if (owner.getVehicle() instanceof Wolf dog && dog == KnightDogs.mount(owner)) {
            if (owner.getControlledVehicle() != dog || !routeSafe(owner, dog, level)
                    || !battle && (strolling != dog || owner.isWarrior() && !com.bmf.bmfstown.entity.WarriorDuty.active(owner) || owner.isInWall() || owner.isSleepRoutineActive()
                    || TownShelters.active(level, owner.boundTown()))) {
                dog.getNavigation().stop();
                owner.stopRiding();
                next = level.getGameTime() + 80;
                strolling = null;
                chargeTarget = null;
                return;
            }
            // A passenger's path runs on the animal's MoveControl. Use the wolf's own
            // strolling pace and the same pursuit pace it uses to catch its owner.
            drive(dog, battle ? Speeds.follow() : 1.0D);
            if (battle && owner.distanceToSqr(target) > 9.0 && owner.hasLineOfSight(target)) {
                if (chargeTarget != target || chargeUntil < level.getGameTime()) {
                    start = dog.position();
                    chargeTarget = target;
                    chargeUntil = level.getGameTime() + 100;
                }
                return;
            }
            if (battle && chargeTarget == target && owner.hasLineOfSight(target)) return;
        } else if (owner.getVehicle() instanceof Horse horse) {
            var bond = StableHerd.get(level).entry(horse);
            boolean assigned = bond != null && owner.getUUID().equals(bond.rider());
            if (assigned && (!battle || !StableHerd.serviceReady(horse) || !bond.validRider(owner)
                    || owner.getControlledVehicle() != horse || !routeSafe(owner, horse, level))) {
                horse.getNavigation().stop();
                owner.stopRiding();
                next = level.getGameTime() + 80;
                if (!battle && owner.getWorkMode() != com.bmf.bmfstown.entity.WorkMode.FOLLOW && horse.isAlive() && horse.getLeashData() == null
                        && bond.validRider(owner) && bond.stable(level) != null) horse.setLeashedTo(owner, true);
            } else if (assigned && !horse.getNavigation().isDone()) {
                // Mob.setSpeed also sets forward input. Ground acceleration therefore
                // scales as (attribute * modifier)^2 until input saturates. Match
                // full forward riding without changing the horse's own attributes.
                double speed = horse.getAttributeValue(Attributes.MOVEMENT_SPEED);
                drive(horse, speed > 0 && speed < 1 ? 1 / Math.sqrt(speed) : 1);
            }
        }
        chargeTarget = null;
    }

    /** Consume before entering damage hooks. A rejected rider strike never authorizes a bite. */
    @com.bmf.bmfstown.event.Occurrence(value = "pet.knight.charge", topic = "pet", resumes = "pet.knight.arrive")
    public boolean strike(Entity victim, BooleanSupplier normalMelee) {
        if (lastCharge == owner.level().getGameTime() && owner.getVehicle() instanceof Wolf) return false;
        if (chargeTarget == null || victim != chargeTarget || owner.getTarget() != victim
                || owner.level().getGameTime() > chargeUntil || !(owner.getVehicle() instanceof Wolf dog)
                || dog != KnightDogs.mount(owner) || dog.position().distanceToSqr(start) < 1.0
                || !owner.isWithinMeleeAttackRange(chargeTarget) || !owner.hasLineOfSight(victim))
            return normalMelee.getAsBoolean();
        chargeTarget = null;
        long now = owner.level().getGameTime();
        lastCharge = now;
        boolean landed = normalMelee.getAsBoolean();
        if (landed && victim.isAlive() && dog.isAlive() && owner.isAlive() && owner.getVehicle() == dog
                && victim.level() == dog.level()) {
            // Even a *differential* accepted strike (an older i-frame was already active)
            // writes lastHurt. Its paired bite must neither disappear nor weaken the guard
            // against the next unrelated attacker. No change on a denied first strike.
            var guard = (LivingChargeAccessor) victim;
            int protectedTicks = victim.invulnerableTime;
            float protectedDamage = guard.bmfstown$guardDamage();
            try {
                victim.invulnerableTime = 0;
                dog.doHurtTarget(victim);
            } finally {
                guard.bmfstown$guardDamage(protectedDamage);
                victim.invulnerableTime = protectedTicks;
            }
        }
        return landed;
    }

    @Override
    public boolean canUse() {
        if (!(owner.level() instanceof ServerLevel level) || owner.isPassenger() || !owner.isAlive()
                || owner.isSleepRoutineActive() || owner.isOnFire() || owner.isInWaterOrBubble()
                || owner.isForaging()) return false;
        LivingEntity foe = owner.getTarget();
        if (foe != null && (!foe.isAlive() || foe.level() != level)) return false;
        // An idle poll must not delay the first chance to mount when the target selector acquires a foe.
        if (level.getGameTime() < next && lastMountTarget == foe) return false;
        lastMountTarget = foe;
        next = level.getGameTime() + 10;
        returning = foe == null;
        if (returning && (owner.getWorkMode() == com.bmf.bmfstown.entity.WorkMode.FOLLOW
                || owner.level() instanceof ServerLevel active && com.bmf.bmfstown.entity.EquipmentRepairCoordinator.byCustomer(active,owner.getUUID())!=null)) return false;
        if (KnightDogs.knight(owner)) {
            if (returning) return false;
            mount = KnightDogs.mount(owner);
        } else {
            if (owner.getIdentity().profession() != com.bmf.bmfstown.entity.profile.ProfessionType.WARRIOR) return false;
            StableHerd herd = StableHerd.get(level);
            var id = herd.horseOf(owner);
            if (id == null || !(level.getEntity(id) instanceof Horse horse)) return false;
            var entry = herd.entry(horse);
            if (!StableHerd.serviceReady(horse) || entry == null || !entry.validRider(owner) || entry.stable(level) == null) return false;
            if (returning && (!entry.out() || !level.hasChunkAt(entry.home()))) return false;
            if (!returning && !entry.out() && !entry.stable(level).contains(horse.blockPosition())) return false;
            home = entry.home();
            mount = horse;
        }
        if (mount == null || !mount.isAlive() || mount.isVehicle() || mount.isPassenger() || mount.isBaby()
                || mount.isNoAi() || !owner.canControlVehicle() || mount.isInWaterOrBubble()
                || mount.getLeashData() != null && mount.getLeashHolder() != owner || mount.isOnFire()
                || owner.distanceToSqr(mount) > 32 * 32 || !returning && owner.distanceToSqr(foe) < 4) return false;
        deadline = level.getGameTime() + (returning ? 600 : 120);
        return true;
    }

    @Override
    public boolean canContinueToUse() {
        if (returning && (owner.getWorkMode() == com.bmf.bmfstown.entity.WorkMode.FOLLOW
                || owner.level() instanceof ServerLevel active && com.bmf.bmfstown.entity.EquipmentRepairCoordinator.byCustomer(active,owner.getUUID())!=null)) return false;
        if (mount == null || !mount.isAlive() || mount.isRemoved() || mount.isVehicle()
                || mount.level() != owner.level() || owner.isPassenger() || owner.isSleepRoutineActive()
                || mount.getLeashData() != null && mount.getLeashHolder() != owner || owner.isOnFire()
                || (owner.getTarget() == null) != returning || owner.level().getGameTime() >= deadline) return false;
        if (mount instanceof Horse horse) {
            var row = StableHerd.get((ServerLevel)owner.level()).entry(horse);
            if (!StableHerd.serviceReady(horse) || row == null || !row.validRider(owner)
                    || row.stable((ServerLevel)owner.level()) == null || returning && !row.out()) return false;
        }
        return returning || owner.distanceToSqr(owner.getTarget()) > 4;
    }

    @Override public boolean requiresUpdateEveryTick() { return true; }

    @Override
    public void start() {
        // If already beside the mount, board on the same selector update before melee retreats it.
        if (!returning && mount != null && mount.getLeashData() == null && board(mount)) deadline = 0;
    }

    @Override
    public void tick() {
        // Mob alternates full selector updates with tickRunningGoals(false). Between them
        // the horse may die, change rider, or be taken by a player. Never act on the old claim.
        if (!(owner.level() instanceof ServerLevel level) || !canContinueToUse()) {
            deadline = 0;
            return;
        }
        boolean holding = mount.getLeashHolder() == owner;
        if (returning && mount instanceof Horse horse) {
            var herd = StableHerd.get(level);
            var zone = herd.entry(horse).stable(level);
            if (zone == null || !zone.contains(home) || !level.hasChunkAt(home)) { deadline = 0; return; }
            if (zone.contains(horse.blockPosition())) {
                if (holding) horse.dropLeash(true, false);
                herd.mark(horse, false);
                deadline = 0;
                return;
            }
            if (holding) {
                if (owner.distanceToSqr(horse) > 25) owner.getNavigation().stop();
                if (owner.tickCount % 10 == 0) {
                    var nav = owner.getNavigation();
                    if (owner.distanceToSqr(horse) <= 25 && nav.isDone() && !NavOps.hazardousColumn(level, home)) {
                        var route = nav.createPath(home, 0);
                        if (route == null || !route.canReach()) {
                            var alternatives = new java.util.HashSet<net.minecraft.core.BlockPos>();
                            for (var pos : net.minecraft.core.BlockPos.betweenClosed(home.offset(-3,-1,-3), home.offset(3,1,3)))
                                if (zone.contains(pos) && level.hasChunkAt(pos) && !NavOps.hazardousColumn(level, pos)
                                        && nav.isStableDestination(pos)) alternatives.add(pos.immutable());
                            route = alternatives.isEmpty() ? null : nav.createPath(alternatives, 0);
                        }
                        if (route != null && route.canReach()) nav.moveTo(route, Speeds.normal());
                        else { deadline = 0; return; }
                    }
                    StableLeadGoal.guide(horse, owner, zone, home);
                }
                return;
            }
        }
        if (owner.distanceToSqr(mount) <= 4 && owner.hasLineOfSight(mount)) {
            if (returning) mount.setLeashedTo(owner, true);
            else {
                if (holding) mount.dropLeash(true, false);
                board(mount);
                deadline = 0;
            }
        } else if (owner.tickCount % 10 == 0 && !com.bmf.bmfstown.entity.LandGait.to(owner,mount)) deadline = 0;
    }

    @Override
    public void stop() {
        if (mount != null && mount.getLeashHolder() == owner) mount.dropLeash(true, false);
        if (!owner.isPassenger()) owner.getNavigation().stop();
        mount = null;
        next = owner.level().getGameTime() + 80;
    }
}
