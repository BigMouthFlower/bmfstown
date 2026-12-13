package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.NavOps;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/** 共同去处只规划相遇点，不预占座位、书本或饮品，更不提前消耗任何每日额度。 */
record OutingDestination(Kind kind, TownZone zone, BlockPos anchor, BlockPos spot) {
    private static final int RANGE = 24;
    enum Kind { PLAZA, TAVERN, CAMPFIRE, LIBRARY, WALK }

    static OutingDestination choose(ServerLevel level, Resident a, Resident b) {
        var choices = new ArrayList<>(List.of(Kind.values()));
        Util.shuffle(choices, a.getRandom());
        for (var kind : choices) {
            var route = plan(level, a, b, kind);
            if (route != null) return route;
        }
        return null;
    }

    String line() {
        return "dialog.bmfstown.outing." + kind.name().toLowerCase(Locale.ROOT);
    }

    static OutingDestination plan(ServerLevel level, Resident a, Resident b, Kind kind) {
        var town = a.boundTown();
        if (town == null || town != b.boundTown()) return null;
        BlockPos target;
        TownZone zone = null;
        switch (kind) {
            case CAMPFIRE -> {
                if (!Config.LEISURE_CAMPFIRE_ENABLED.get()) return null;
                target = CampfireRestActivity.sharedFire(level, a, b);
            }
            case PLAZA, TAVERN -> {
                if (kind == Kind.PLAZA ? Config.PLAZA_WEIGHT.get() <= 0 : Config.TAVERN_VISIT_CHANCE.get() <= 0) return null;
                var mode = kind == Kind.PLAZA ? TownWandMode.PLAZA : TownWandMode.TAVERN;
                zone = town.zones(mode).stream()
                        .filter(z -> level.hasChunkAt(PlazaGatherActivity.center(z)))
                        .min(Comparator.comparingDouble(z -> PlazaGatherActivity.center(z).distSqr(a.blockPosition())))
                        .orElse(null);
                if (zone == null) return null;
                target = PlazaGatherActivity.center(zone);
                if (!inRange(target, a, b) || !canVisit(kind, zone, a, b, level)) return null;
            }
            case LIBRARY -> {
                if (Config.LEISURE_LIBRARY_CHANCE.get() <= 0 || !handsFree(a, b)) return null;
                var work = town.zones(TownWandMode.WORK);
                if (work.isEmpty()) return null;
                for (var shelf : nearbyBlocks(level, a, pos -> inRange(pos, a, b)
                        && level.getBlockEntity(pos) instanceof ChiseledBookShelfBlockEntity)) {
                    var library = work.stream().filter(z -> z.contains(shelf)).findFirst().orElse(null);
                    if (library != null && !LibraryReadActivity.pairAt(level, shelf, a, b).isEmpty()) {
                        return meetingSpot(level, a, b, kind, library, shelf);
                    }
                }
                return null;
            }
            case WALK -> {
                if (Config.LEISURE_WANDER_CHANCE.get() <= 0) return null;
                for (int i = 0; i < 6; i++) {
                    var around = a.blockPosition().offset(a.getRandom().nextInt(25) - 12, 0, a.getRandom().nextInt(25) - 12);
                    if (around.distSqr(a.blockPosition()) < 36 || around.distSqr(b.blockPosition()) < 36) continue;
                    var walk = meetingSpot(level, a, b, kind, null, around);
                    if (walk != null) return walk;
                }
                return null;
            }
            default -> throw new IllegalArgumentException("Unknown outing: " + kind);
        }
        return target == null ? null : meetingSpot(level, a, b, kind, zone, target);
    }

    /** 半径 24 格，至多 4×4 个已加载区块的方块实体索引，不遍历城镇选区体积。 */
    static List<BlockPos> nearbyBlocks(ServerLevel level, Resident r, Predicate<BlockPos> eligible) {
        var origin = r.blockPosition();
        var found = new ArrayList<BlockPos>();
        for (int x = (origin.getX() - RANGE) >> 4; x <= (origin.getX() + RANGE) >> 4; x++) {
            for (int z = (origin.getZ() - RANGE) >> 4; z <= (origin.getZ() + RANGE) >> 4; z++) {
                var chunk = level.getChunkSource().getChunkNow(x, z);
                if (chunk == null) continue;
                for (var pos : chunk.getBlockEntitiesPos()) {
                    if (origin.distSqr(pos) <= RANGE * RANGE && eligible.test(pos)) found.add(pos.immutable());
                }
            }
        }
        found.sort(Comparator.comparingDouble(origin::distSqr));
        return found;
    }

    static boolean inRange(BlockPos pos, Resident a, Resident b) {
        return pos.distSqr(a.blockPosition()) <= RANGE * RANGE && pos.distSqr(b.blockPosition()) <= RANGE * RANGE;
    }

    private static boolean handsFree(Resident a, Resident b) {
        return a.getMainHandItem().isEmpty() && b.getMainHandItem().isEmpty();
    }

    private static LeisureActivity visit(Kind kind, TownZone zone) {
        return kind == Kind.PLAZA ? new PlazaGatherActivity(zone) : TavernVisitActivity.together(zone);
    }

    private static boolean canVisit(Kind kind, TownZone zone, Resident a, Resident b, ServerLevel level) {
        return visit(kind, zone).canStart(a, level) && visit(kind, zone).canStart(b, level);
    }

    private static OutingDestination meetingSpot(ServerLevel level, Resident a, Resident b, Kind kind,
                                                  TownZone zone, BlockPos target) {
        if (!inRange(target, a, b) || !level.hasChunkAt(target)) return null;
        var town = a.boundTown();
        boolean nearBlock = kind == Kind.CAMPFIRE || kind == Kind.LIBRARY;
        var stand = NavOps.findStandable(level, target, nearBlock ? 1 : 3,
                target.getY() - 2, target.getY() + 2, nearBlock ? target : null,
                p -> level.hasChunkAt(p) && town.containsEntity(p)
                        && (zone == null || kind == Kind.LIBRARY || zone.contains(p))
                        && (!nearBlock || p.closerThan(target, 2.5) && (p.getX() != target.getX() || p.getZ() != target.getZ()))
                        && level.getFluidState(p).isEmpty() && !CampfireBlock.isLitCampfire(level.getBlockState(p))
                        && (kind != Kind.WALK || p.distSqr(a.blockPosition()) >= 25 && p.distSqr(b.blockPosition()) >= 25));
        if (stand == null || !inRange(stand, a, b)
                || !NavOps.canReachStandingSpot(level, a, stand, 0)
                || !NavOps.canReachStandingSpot(level, b, stand, 0)) return null;
        return new OutingDestination(kind, zone, target, stand);
    }

    boolean stillOpen(ServerLevel level, Town town) {
        if (town == null || !town.containsEntity(spot) || !level.hasChunkAt(spot) || !level.hasChunkAt(anchor)) return false;
        return switch (kind) {
            case WALK -> Config.LEISURE_WANDER_CHANCE.get() > 0;
            case CAMPFIRE -> Config.LEISURE_CAMPFIRE_ENABLED.get() && town.contains(anchor)
                    && CampfireBlock.isLitCampfire(level.getBlockState(anchor));
            case PLAZA -> Config.PLAZA_WEIGHT.get() > 0 && town.zones(TownWandMode.PLAZA).contains(zone);
            case TAVERN -> Config.TAVERN_VISIT_CHANCE.get() > 0 && town.zones(TownWandMode.TAVERN).contains(zone);
            case LIBRARY -> Config.LEISURE_LIBRARY_CHANCE.get() > 0 && town.zones(TownWandMode.WORK).contains(zone)
                    && level.getBlockEntity(anchor) instanceof ChiseledBookShelfBlockEntity;
        };
    }

    boolean arrived(Resident r) {
        if (r.distanceToSqr(spot.getBottomCenter()) > 1.5 * 1.5 || Math.abs(r.getY() - spot.getY()) > .5) return false;
        return switch (kind) {
            case PLAZA, TAVERN -> PlazaGatherActivity.containsResident(zone, r);
            case LIBRARY -> r.blockPosition().closerThan(anchor, 2.5) && NavOps.canInteract(r, anchor, 2.5);
            default -> true;
        };
    }

    /** 仅在两人同刻均到达后切换；失败时双方都没有点单、取书或落座。 */
    boolean arrive(ServerLevel level, Resident a, Resident b) {
        if (!arrived(a) || !arrived(b) || !stillOpen(level, a.boundTown())) return false;
        a.getNavigation().stop();
        b.getNavigation().stop();
        LeisureActivity first;
        LeisureActivity second;
        switch (kind) {
            case WALK -> {
                completeWalk(a, b);
                return true;
            }
            case CAMPFIRE -> {
                var left = CampfireRestActivity.at(a, level, anchor, null);
                if (left == null) return false;
                first = left;
                second = CampfireRestActivity.at(b, level, anchor, left.seatSpot());
                if (second == null) return false;
            }
            case LIBRARY -> {
                if (!handsFree(a, b)) return false;
                var reading = LibraryReadActivity.pairAt(level, anchor, a, b);
                if (reading.isEmpty()) return false;
                first = reading.getFirst();
                second = reading.getLast();
            }
            case PLAZA, TAVERN -> {
                first = visit(kind, zone);
                second = visit(kind, zone);
                if (!first.canStart(a, level) || !second.canStart(b, level)) return false;
            }
            default -> throw new IllegalArgumentException("Unknown outing: " + kind);
        }
        if (!first.start(a, level)) return false;
        if (!second.start(b, level)) {
            first.abort(a, level);
            return false;
        }
        a.getLeisureGoal().arriveTogether(first);
        b.getLeisureGoal().arriveTogether(second);
        return true;
    }

    @Occurrence("leisure.outing.walk")
    private static void completeWalk(Resident a, Resident b) {
        PreferenceActivities.observed(a, PreferenceActivities.WANDERING);
        PreferenceActivities.observed(b, PreferenceActivities.WANDERING);
    }
}
