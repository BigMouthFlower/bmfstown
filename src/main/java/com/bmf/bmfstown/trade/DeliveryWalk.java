package com.bmf.bmfstown.trade;

import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.entity.NavOps;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathFinder;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

/** A fast bounded native probe followed by an incremental, loaded-only search using
 * the original walking evaluator. The search budget is per update, not an order limit. */
final class DeliveryWalk {
    enum Result { MOVING, SEARCHING, BLOCKED }

    private static final int SLICE = 224;
    private static final int LEG = 7;
    private static final int RETRY = 60;
    private static final WeakHashMap<Mob, Search> SEARCHES = new WeakHashMap<>();

    private DeliveryWalk() {}

    static Path exact(ServerLevel level, Mob body, Set<BlockPos> targets) {
        if (targets.isEmpty()) return null;
        var from = body.blockPosition();
        int pad = 46;
        var region = new PathNavigationRegion(level,from.offset(-pad,-pad,-pad),from.offset(pad,pad,pad));
        Path path = new PathFinder(evaluator(body), 840).findPath(region,body,targets,44,0,1);
        if (path == null || !path.canReach() || !targets.contains(path.getTarget())) return null;
        for (int i=0;i<path.getNodeCount();i++)
            if (!level.hasChunkAt(path.getNodePos(i))) return null;
        return path;
    }

    static Result walk(ServerLevel level, Mob leader, Mob body, BlockPos goal, TownZone zone) {
        var nav = leader.getNavigation();
        if (!nav.isDone()) return Result.MOVING;
        var start = body.blockPosition();
        var entry = SEARCHES.get(leader);
        var zoneId = zone == null ? null : zone.id();
        long now = level.getGameTime();
        if (entry == null || !entry.body.equals(body.getUUID()) || !entry.goal.equals(goal) ||
                !java.util.Objects.equals(entry.zone,zoneId) || !entry.start.equals(start)) {
            var direct = start.distSqr(goal) <= 26 * 26 ? exact(level,body,Set.of(goal)) : null;
            if (direct != null && direct.getNodeCount() > 1) {
                int n = Math.min(LEG,direct.getNodeCount()-1);
                var aim = direct.getNodePos(n);
                var path = nav.createPath(aim,0);
                if (path != null && path.canReach() && nav.moveTo(path,Speeds.normal())) return Result.MOVING;
            }
            entry = new Search(body,goal,zoneId);
            SEARCHES.put(leader,entry);
        }
        if (entry.retry > now) return Result.BLOCKED;
        if (entry.open.isEmpty()) {
            entry = new Search(body,goal,zoneId);
            SEARCHES.put(leader,entry);
        }
        var found = entry.step(level,body,zone);
        if (found != null) {
            RouteNode step = found;
            while (step.prev != null && step.count > LEG) step = step.prev;
            // The link is proved with the horse's actual dimensions. Request only the
            // short physical leg from the merchant, whose start may be ahead of the horse.
            while (step.prev != null) {
                var path = nav.createPath(step.pos,0);
                if (path != null && path.canReach() && path.getNodeCount()>1 && nav.moveTo(path,Speeds.normal())) {
                    SEARCHES.remove(leader);
                    return Result.MOVING;
                }
                step = step.prev;
            }
        } else if (!entry.open.isEmpty()) return Result.SEARCHING;
        entry.open.clear();
        entry.best.clear();
        entry.retry = now + RETRY;
        return Result.BLOCKED;
    }

    static List<BlockPos> findDetourForGameTest(ServerLevel level, Mob body, BlockPos goal) {
        var attempt = new Search(body,goal,null);
        for (int slice=0;slice<16 && !attempt.open.isEmpty();slice++) {
            RouteNode end = attempt.step(level,body,null);
            if (end == null) continue;
            var result = new java.util.ArrayDeque<BlockPos>();
            for (var n = end; n!=null; n=n.prev) result.addFirst(n.pos);
            return List.copyOf(result);
        }
        return List.of();
    }

    private static WalkNodeEvaluator evaluator(Mob body) {
        var evaluator = new WalkNodeEvaluator();
        var rules = body.getNavigation().getNodeEvaluator();
        evaluator.setCanFloat(rules.canFloat());
        evaluator.setCanOpenDoors(rules.canOpenDoors());
        evaluator.setCanPassDoors(rules.canPassDoors());
        evaluator.setCanWalkOverFences(rules.canWalkOverFences());
        return evaluator;
    }

    private record RouteNode(BlockPos pos, Node node, RouteNode prev, int count, double cost, double estimate) {}

    private static final class Search {
        final UUID body, zone;
        final BlockPos start,goal;
        final HashMap<BlockPos,Double> best = new HashMap<>();
        final PriorityQueue<RouteNode> open = new PriorityQueue<>(
                Comparator.comparingDouble(RouteNode::estimate).thenComparingDouble(RouteNode::cost));
        long retry;

        Search(Mob body, BlockPos goal, UUID zone) {
            this.body = body.getUUID();
            this.zone = zone;
            this.start = body.blockPosition();
            this.goal = goal;
            best.put(start,0.0);
            open.add(new RouteNode(start,null,null,0,0,0));
        }

        RouteNode step(ServerLevel level, Mob body, TownZone zone) {
            // Evaluator caches survive only one slice, so a door opened since the last slice is visible.
            // Reuse the same local 3×3 chunk view for every frontier node from the same chunk.
            record Chunk(int x,int z) {}
            var views = new HashMap<Chunk,WalkNodeEvaluator>();
            var neighbors = new Node[32];
            var used = new ArrayList<WalkNodeEvaluator>();
            try {
                for (int i=0;i<SLICE && !open.isEmpty();i++) {
                    var at = open.remove();
                    if (at.cost > best.getOrDefault(at.pos,Double.POSITIVE_INFINITY) || !level.hasChunkAt(at.pos)) continue;
                    if (at.count > 0 && (at.pos.equals(goal) || zone!=null && zone.contains(at.pos))) return at;
                    var chunk = new Chunk(SectionPos.blockToSectionCoord(at.pos.getX()),SectionPos.blockToSectionCoord(at.pos.getZ()));
                    var eval = views.computeIfAbsent(chunk,c -> {
                        var local = evaluator(body);
                        int cx = SectionPos.sectionToBlockCoord(c.x), cz = SectionPos.sectionToBlockCoord(c.z);
                        local.prepare(new PathNavigationRegion(level,new BlockPos(cx-16,level.getMinBuildHeight(),cz-16),
                                new BlockPos(cx+31,level.getMaxBuildHeight(),cz+31)),body);
                        used.add(local);
                        return local;
                    });
                    var nativeNode = at.node == null ? eval.getStart() : at.node;
                    if (nativeNode == null) continue;
                    for (int j=0,n=eval.getNeighbors(neighbors,nativeNode);j<n;j++) {
                        var neighbor = neighbors[j];
                        var p = neighbor.asBlockPos();
                        if (NavOps.hazardousColumn(level,p)) continue;
                        double cost = at.cost + Math.sqrt(p.distSqr(at.pos)) + Math.max(0,neighbor.costMalus);
                        if (cost >= best.getOrDefault(p,Double.POSITIVE_INFINITY)) continue;
                        best.put(p,cost);
                        open.add(new RouteNode(p,neighbor,at,at.count+1,cost,cost+heuristic(p,zone)));
                    }
                }
                return null;
            } finally {
                used.forEach(WalkNodeEvaluator::done);
            }
        }

        private double heuristic(BlockPos p,TownZone zone) {
            if (zone == null) return Math.sqrt(p.distSqr(goal));
            int x = Math.max(zone.min().getX(),Math.min(zone.max().getX(),p.getX()));
            int y = Math.max(zone.min().getY(),Math.min(zone.max().getY(),p.getY()));
            int z = Math.max(zone.min().getZ(),Math.min(zone.max().getZ(),p.getZ()));
            return Math.sqrt(p.distSqr(new BlockPos(x,y,z)));
        }
    }
}
