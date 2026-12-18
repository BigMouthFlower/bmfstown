package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownShelters;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.ai.goal.Goal;

import java.util.Comparator;
import java.util.EnumSet;
import java.util.ArrayDeque;
import net.minecraft.world.level.pathfinder.Path;

import java.util.List;
import java.util.UUID;

/** 避难不是免伤/清仇。危险优先，且找不到合法可达点时不占用普通生活。 */
final class ShelterGoal extends Goal {
    // A budget for one vanilla path, not an eligibility radius. Longer journeys use more legs.
    private static final int LEG_RANGE = 64;
    private static final int PROBES_PER_VISIT = 2;
    private static final int RETRY_TICKS = 100;
    private final Resident resident;
    private TownZone region;
    private BlockPos destination;
    private UUID residentTown;
    private long nextSearch;
    private long nextWander;
    private boolean active;
    private UUID searchTown;
    private final ArrayDeque<TownZone> remaining = new ArrayDeque<>();
    private int sweep;
    // Look ahead a leg at a time without moving the resident. A partial route never
    // reserves the MOVE goal until a complete chain into the refuge has been found.
    private ShelterDetour detour;
    private long nextSweep;
    private boolean mightNeedDetour;
    private TownZone planning;
    private BlockPos planningTarget;
    private BlockPos frontier;
    private final ArrayDeque<BlockPos> steps = new ArrayDeque<>();
    private Path leg;
    private BlockPos legStart;
    private BlockPos legEnd;
    private long nextLeg;

    ShelterGoal(Resident resident) {
        this.resident = resident;
        this.setFlags(EnumSet.of(Flag.MOVE));
    }

    private Town eligible(ServerLevel level) {
        if (resident.isWarrior() || resident.getIdentity().isForeignVisitor()
                || resident.isPassenger() && !(resident.getVehicle() instanceof SeatEntity)
                || resident.isUsingItem() || resident.hurtTime > 0
                || resident.isUnderThreat() || resident.isOnFire() || resident.isInLava()
                || resident.getTarget() != null || resident.isShelterHazardEscaping()) return null;
        Town town = resident.boundTown();
        return TownShelters.active(level, town) && !town.zones(TownWandMode.SAFE_ZONE).isEmpty() ? town : null;
    }

    @Override
    public boolean canUse() {
        if (!(resident.level() instanceof ServerLevel level)) return false;
        Town town = eligible(level);
        if (town == null) {
            nextSearch = 0;
            searchTown = null;
            remaining.clear();
            planning = null;
            detour = null;
            nextSweep = 0;
            mightNeedDetour = false;
            steps.clear();
            sweep = 0;
            return false;
        }
        BlockPos here = resident.blockPosition();
        for (TownZone zone : town.zones(TownWandMode.SAFE_ZONE)) {
            if (zone.contains(here)) {
                // 已实际在安全区床上，不因拉响避难而被无故叫醒。
                if (resident.isSleeping() || resident.maySleepInShelter(zone)) return false;
                residentTown = town.id();
                region = zone;
                planning = null;
                detour = null;
                steps.clear();
                destination = null;
                return true;
            }
        }
        long now = level.getGameTime();
        if (now < nextSearch) return false;
        if (!town.id().equals(searchTown)) {
            searchTown = town.id();
            remaining.clear();
            planning = null;
            detour = null;
            nextSweep = 0;
            mightNeedDetour = false;
            steps.clear();
            sweep = 0;
            nextSearch = now + Math.floorMod(resident.getId(), 8);
            if (nextSearch > now) return false;
        }
        List<TownZone> zones = town.zones(TownWandMode.SAFE_ZONE);
        if (detour != null && !detour.matches(zones)) { detour = null; nextSweep = 0; }
        if (remaining.isEmpty() && planning == null && now >= nextSweep) {
            mightNeedDetour = false;
            // Only rebuild at the *end* of a sweep. A moving civilian must not restart the list.
            zones.stream().sorted(Comparator.comparingDouble((TownZone z) -> clamp(here, z).distSqr(here))
                    .thenComparing(TownZone::id)).forEach(remaining::addLast);
            sweep++;
        }
        for (int i = 0; i < PROBES_PER_VISIT && (planning != null || !remaining.isEmpty()); i++) {
            if (planning == null) {
                TownZone candidate = remaining.removeFirst();
                if (!zones.contains(candidate)) continue;
                BlockPos target = entrance(level, here, candidate);
                if (target == null) {
                    // An unsampled part of this box may still have an accessible entrance.
                    mightNeedDetour = true;
                    continue;
                }
                planning = candidate;
                planningTarget = target;
                frontier = here;
                steps.clear();
            }
            if (!zones.contains(planning) || !NavOps.isStandable(level, planningTarget)) {
                planning = null;
                continue;
            }
            Path path = findLeg(level, frontier, planningTarget);
            if (path == null) {
                mightNeedDetour = true;
                planning = null;
                continue;
            }
            frontier = path.getEndNode().asBlockPos();
            steps.addLast(frontier);
            if (!planning.contains(frontier)) continue;

            residentTown = town.id();
            region = planning;
            planning = null;
            destination = frontier;
            legStart = here;
            // While the lookahead was running the resident could have kept doing ordinary work.
            leg = steps.size() == 1 ? path : findLeg(level, here, steps.getFirst());
            if (leg != null) { detour = null; return true; }
            region = null;
            destination = null;
        }
        if (remaining.isEmpty() && planning == null && now >= nextSweep) {
            nextSweep = now + RETRY_TICKS + Math.floorMod(resident.getId(), 20);
            if (mightNeedDetour && detour == null) detour = new ShelterDetour(here, zones);
        }
        if (detour != null) {
            var state = detour.advance(level, resident);
            if (state == ShelterDetour.Status.FOUND) {
                var route = detour.waypoints();
                var selected = detour.zone();
                detour = null;
                if (!route.isEmpty()) {
                    // Work or leisure may have moved us. Reconnect from the actual current position.
                    while (route.size() > 1 && here.distSqr(route.getFirst()) <= 2) route.removeFirst();
                    Path first = findLeg(level, here, route.getFirst());
                    if (first != null) {
                        steps.clear(); steps.addAll(route); region = selected; residentTown = town.id();
                        destination = route.getLast(); legStart = here; leg = first; planning = null;
                        return true;
                    }
                }
            } else if (state == ShelterDetour.Status.EXHAUSTED) detour = null;
        }
        nextSearch = detour != null ? now + 1 : remaining.isEmpty() && planning == null ? nextSweep : now + 4;
        return false;
    }

    private BlockPos entrance(ServerLevel level, BlockPos here, TownZone zone) {
        BlockPos near = clamp(here, zone);
        BlockPos center = new BlockPos(average(zone.min().getX(), zone.max().getX()), near.getY(),
                average(zone.min().getZ(), zone.max().getZ()));
        // Edge and centre first, then sample the whole box on later sweeps. Never enumerate its volume.
        BlockPos sample = switch (Math.floorMod(sweep - 1, 3)) {
            case 0 -> near;
            case 1 -> center;
            default -> new BlockPos(Mth.nextInt(resident.getRandom(), zone.min().getX(), zone.max().getX()),
                    Mth.nextInt(resident.getRandom(), zone.min().getY(), zone.max().getY()),
                    Mth.nextInt(resident.getRandom(), zone.min().getZ(), zone.max().getZ()));
        };
        return NavOps.findStandable(level, sample, 4, Math.max(zone.min().getY(), sample.getY() - 3),
                Math.min(zone.max().getY(), sample.getY() + 3), null,
                p -> zone.contains(p) && level.hasChunkAt(p) && !NavOps.blocked(resident, p)
                        && !NavOps.hazardousColumn(level, p));
    }

    private Path findLeg(ServerLevel level, BlockPos here, BlockPos target) {
        // An independent vanilla evaluator uses only loaded chunks (PathNavigationRegion/getChunkNow).
        // Do not hand its final, possibly distant target to vanilla's automatic recompute:
        // this navigation should own only the physical stretch we just proved walkable.
        if (!level.hasChunkAt(here) || !level.hasChunkAt(target)) return null;
        var evaluator = new net.minecraft.world.level.pathfinder.WalkNodeEvaluator() {
            @Override public net.minecraft.world.level.pathfinder.Node getStart() {
                return here.equals(resident.blockPosition()) ? super.getStart() : getStartNode(here);
            }
        };
        var residentRules = resident.getNavigation().getNodeEvaluator();
        evaluator.setCanFloat(residentRules.canFloat());
        evaluator.setCanOpenDoors(residentRules.canOpenDoors());
        evaluator.setCanPassDoors(residentRules.canPassDoors());
        evaluator.setCanWalkOverFences(residentRules.canWalkOverFences());
        int pad = LEG_RANGE + 2;
        var view = new net.minecraft.world.level.PathNavigationRegion(level, here.offset(-pad, -pad, -pad),
                here.offset(pad, pad, pad));
        Path route = new net.minecraft.world.level.pathfinder.PathFinder(evaluator, 512)
                .findPath(view, resident, java.util.Set.of(target), LEG_RANGE, 0, 1.0F);
        if (route == null || route.getEndNode() == null || route.getNodeCount() < 2) return null;
        BlockPos end = route.getEndNode().asBlockPos();
        if (!route.canReach() && (end.equals(here) || end.distSqr(target) >= here.distSqr(target))) return null;
        for (int i = 0; i < route.getNodeCount(); i++) {
            if (!level.hasChunkAt(route.getNodePos(i))) return null;
        }
        // The next leg is searched only on physical arrival. Never treat a partial path as arrival.
        java.util.ArrayList<net.minecraft.world.level.pathfinder.Node> nodes =
                new java.util.ArrayList<>(route.getNodeCount());
        for (int i = 0; i < route.getNodeCount(); i++) nodes.add(route.getNode(i));
        return new Path(nodes, end, true);
    }

    private static int average(int a, int b) { return a + (b - a) / 2; }

    private static BlockPos clamp(BlockPos pos, TownZone z) {
        return new BlockPos(Mth.clamp(pos.getX(), z.min().getX(), z.max().getX()),
                Mth.clamp(pos.getY(), z.min().getY(), z.max().getY()),
                Mth.clamp(pos.getZ(), z.min().getZ(), z.max().getZ()));
    }

    @Override
    public boolean canContinueToUse() {
        if (!(resident.level() instanceof ServerLevel level)) return false;
        Town town = eligible(level);
        if (town == null || region == null || !town.id().equals(residentTown)
                || !town.zones(TownWandMode.SAFE_ZONE).contains(region)) {
            return false;
        }
        return !(region.contains(resident.blockPosition()) && resident.maySleepInShelter(region));
    }

    @Override
    public void start() {
        active = true;
        resident.beginShelterDuty(region);
        resident.getNavigation().stop();
        nextWander = resident.level().getGameTime() + 50;
        if (leg != null) walkLeg();
    }

    @Override
    public void tick() {
        if (!(resident.level() instanceof ServerLevel level)) return;
        var here = resident.blockPosition();
        if (destination != null && region != null) {
            if (region.contains(here)) {
                resident.getNavigation().stop();
                destination = null;
                leg = null;
                remaining.clear();
                detour = null;
                sweep = 0;
            } else if (!NavOps.isStandable(level, destination)) {
                abandonLeg(level);
            } else if (legEnd != null && resident.getNavigation().isDone()) {
                // Vanilla can stop because of a newly blocked road, not just arrival.
                boolean atCheckpoint = here.distSqr(legEnd) <= 4;
                if (here.equals(legStart) || !atCheckpoint && here.distSqr(legEnd) >= legStart.distSqr(legEnd)) {
                    abandonLeg(level);
                } else {
                    // A world edit can cause vanilla to recompute a shorter partial path.
                    // The resident has made progress but has not necessarily reached this checkpoint.
                    if (atCheckpoint && !steps.isEmpty() && steps.getFirst().equals(legEnd)) steps.removeFirst();
                    legEnd = null;
                    nextLeg = level.getGameTime() + 1;
                }
            } else if (legEnd == null && level.getGameTime() >= nextLeg) {
                legStart = here;
                if (steps.isEmpty()) steps.addLast(destination);
                leg = findLeg(level, here, steps.getFirst());
                if (leg == null) abandonLeg(level);
                else walkLeg();
            }
        }
        if (region == null || destination != null) return;
        if (!region.contains(here)) {
            // 被推离时重新择可达安全区；无路则让其他 Goal 恢复。
            region = null;
            nextSearch = 0;
        } else if (level.getGameTime() >= nextWander) {
            nextWander = level.getGameTime() + 80 + resident.getRandom().nextInt(81);
            var near = clamp(here.offset(resident.getRandom().nextInt(7) - 3, 0,
                    resident.getRandom().nextInt(7) - 3), region);
            BlockPos p = NavOps.findStandable(level, near, 1, Math.max(region.min().getY(), near.getY() - 1),
                    Math.min(region.max().getY(), near.getY() + 1), here,
                    c -> region.contains(c) && level.hasChunkAt(c) && !NavOps.hazardousColumn(level, c));
            if (p != null) {
                var path = resident.getNavigation().createPath(p, 0, 32);
                if (path != null && path.canReach() && inside(path, region)) {
                    resident.getNavigation().moveTo(path, Speeds.normal());
                }
            }
        }
    }

    private void walkLeg() {
        legEnd = leg.getEndNode().asBlockPos();
        var nav = resident.getNavigation();
        // Vanilla moveTo(Path) alone does not update targetPos. Bind the physical
        // checkpoint before installing the verified path; block updates must not
        // send this resident back toward a stale work/leisure target.
        boolean bound = legEnd.equals(nav.getTargetPos()) || nav.createPath(legEnd, 0, LEG_RANGE) != null;
        if ((!bound || !nav.moveTo(leg, Speeds.hurry())) && resident.level() instanceof ServerLevel level)
            abandonLeg(level);
        leg = null;
    }

    private void abandonLeg(ServerLevel level) {
        region = null;
        destination = null;
        leg = null;
        legEnd = null;
        nextSearch = level.getGameTime() + (remaining.isEmpty() ? RETRY_TICKS : 1);
    }

    private static boolean inside(net.minecraft.world.level.pathfinder.Path path, TownZone zone) {
        for (int i = 0; i < path.getNodeCount(); i++) {
            var n = path.getNode(i);
            if (!zone.contains(new BlockPos(n.x, n.y, n.z))) return false;
        }
        return true;
    }

    @Override
    public void stop() {
        active = false;
        if (region != null) {
            remaining.clear();
            planning = null;
            detour = null;
            sweep = 0;
            nextSweep = 0;
            nextSearch = 0;
        }
        steps.clear();
        leg = null;
        legEnd = null;
        legStart = null;
        region = null;
        residentTown = null;
        destination = null;
        resident.getNavigation().stop();
    }

    boolean restrictsRoutine() { return active; }
}
