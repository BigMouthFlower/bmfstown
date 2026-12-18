package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import java.util.*;

/** A time-sliced search of loaded vanilla walk nodes. Routes may lead away from all shelters.
 * It retains coordinates, not chunks or entities, and never moves the resident while planning. */
final class ShelterDetour {
    enum Status { PENDING, FOUND, EXHAUSTED }
    private static final int SLICE = 24, MAX_OPEN_RECORDS = 8192, RECENT_COSTS = 4096;
    // Shared *technical* work budget, not a resident cap. A FIFO ticket survives tick
    // boundaries; disappeared/interrupted residents release their unused place after a short lease.
    // Values never retain a level or mob.
    private static final Map<ServerLevel, Slices> BY_LEVEL = new WeakHashMap<>();
    private static final class Slices {
        final LinkedHashMap<UUID, Long> waiting = new LinkedHashMap<>();
        long tick = Long.MIN_VALUE;
        int slices;
        boolean claim(long now, UUID id) {
            if (now != tick) { tick = now; slices = 4; }
            waiting.put(id, now);
            for (var it = waiting.entrySet().iterator(); it.hasNext();) {
                var e = it.next();
                if (e.getValue() > now || now - e.getValue() > 30) { it.remove(); continue; }
                if (!e.getKey().equals(id) || slices == 0) return false;
                it.remove(); slices--; return true;
            }
            return false;
        }
    }
    private final List<TownZone> zones;
    private record Step(BlockPos pos, Step prev, double cost, double h) {}
    private static final Comparator<Step> ORDER = Comparator.comparingDouble((Step s) -> s.cost + s.h)
            .thenComparingDouble(Step::h).thenComparingLong(s -> s.pos.asLong());
    private PriorityQueue<Step> open = new PriorityQueue<>(ORDER);
    private Map<BlockPos, Double> best = new HashMap<>();
    private final Step origin;
    private TownZone found;
    private Step end;
    // Large components switch to iterative deepening instead of failing at a node-count cap.
    // The backup uses a bounded memo and one DFS path, not an ever-growing map of loaded blocks.
    private Deque<Frame> dfs;
    private Set<BlockPos> path;
    private Map<BlockPos, Double> recent;
    private double bound, nextBound;
    private static final class Frame {
        final Step step;
        List<Step> edges;
        int index;
        Frame(Step step) { this.step = step; }
    }

    ShelterDetour(BlockPos start, List<TownZone> zones) {
        this.zones = List.copyOf(zones);
        origin = new Step(start.immutable(), null, 0, estimate(start));
        best.put(origin.pos, 0.0);
        open.add(origin);
    }

    boolean matches(List<TownZone> current) { return zones.equals(current); }
    TownZone zone() { return found; }
    ArrayDeque<BlockPos> waypoints() {
        var reverse = new ArrayDeque<BlockPos>();
        for (Step s = end; s != null && s.prev != null; s = s.prev) reverse.addFirst(s.pos);
        var result = new ArrayDeque<BlockPos>();
        int count = 0;
        for (BlockPos p : reverse) if (++count % 20 == 0 || p.equals(end.pos)) result.addLast(p);
        return result;
    }

    private double estimate(BlockPos p) {
        double d = Double.POSITIVE_INFINITY;
        for (TownZone z : zones) {
            int dx = Math.max(Math.max(z.min().getX() - p.getX(), p.getX() - z.max().getX()), 0);
            int dy = Math.max(Math.max(z.min().getY() - p.getY(), p.getY() - z.max().getY()), 0);
            int dz = Math.max(Math.max(z.min().getZ() - p.getZ(), p.getZ() - z.max().getZ()), 0);
            d = Math.min(d, (double)dx * dx + (double)dy * dy + (double)dz * dz);
        }
        return Math.sqrt(d);
    }

    private boolean reached(ServerLevel level, Step s) {
        if (s.prev == null || s.h != 0 || !NavOps.isStandable(level, s.pos)) return false;
        for (var z : zones) if (z.contains(s.pos)) {
            end = s; found = z; return true;
        }
        return false;
    }

    Status advance(ServerLevel level, Resident resident) {
        if (!BY_LEVEL.computeIfAbsent(level, unused -> new Slices()).claim(level.getGameTime(), resident.getUUID()))
            return Status.PENDING;
        try (Walk walk = new Walk(level, resident)) {
            for (int i = 0; i < SLICE; i++) {
                if (dfs == null) {
                    Step s = open.poll();
                    if (s == null) return Status.EXHAUSTED;
                    if (s.cost > best.getOrDefault(s.pos, Double.POSITIVE_INFINITY)
                            || !level.hasChunkAt(s.pos)) continue;
                    if (reached(level, s)) return Status.FOUND;
                    for (Step n : edges(s, walk)) {
                        if (n.cost >= best.getOrDefault(n.pos, Double.POSITIVE_INFINITY)) continue;
                        best.put(n.pos, n.cost); open.add(n);
                    }
                    if (best.size() + open.size() >= MAX_OPEN_RECORDS) {
                        bound = open.isEmpty() ? s.cost + s.h : open.peek().cost + open.peek().h;
                        open = null; best = null;
                        startDepthPass();
                    }
                } else {
                    if (dfs.isEmpty()) {
                        if (!Double.isFinite(nextBound)) return Status.EXHAUSTED;
                        bound = Math.max(nextBound, bound + 8.0);
                        startDepthPass();
                    }
                    Frame f = dfs.peekLast();
                    if (f.edges == null) {
                        if (level.hasChunkAt(f.step.pos) && reached(level, f.step)) return Status.FOUND;
                        f.edges = edges(f.step, walk);
                        f.edges.sort(ORDER);
                    }
                    if (f.index >= f.edges.size()) {
                        path.remove(f.step.pos); dfs.removeLast(); continue;
                    }
                    Step n = f.edges.get(f.index++);
                    if (path.contains(n.pos)) continue;
                    if (n.cost + n.h > bound) { nextBound = Math.min(nextBound, n.cost + n.h); continue; }
                    if (n.cost >= recent.getOrDefault(n.pos, Double.POSITIVE_INFINITY)) continue;
                    recent.put(n.pos, n.cost);
                    path.add(n.pos); dfs.addLast(new Frame(n));
                }
            }
        }
        return Status.PENDING;
    }

    private void startDepthPass() {
        dfs = new ArrayDeque<>(); dfs.addLast(new Frame(origin));
        path = new HashSet<>(); path.add(origin.pos);
        recent = new LinkedHashMap<>(64, .75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<BlockPos, Double> e) {
                return size() > RECENT_COSTS;
            }
        };
        recent.put(origin.pos, 0.0); nextBound = Double.POSITIVE_INFINITY;
    }

    private List<Step> edges(Step s, Walk walk) {
        var list = new ArrayList<Step>(8);
        int n = walk.neighbours(s.pos);
        for (int i = 0; i < n; i++) {
            Node node = walk.out[i];
            BlockPos p = node.asBlockPos();
            if (!walk.level.hasChunkAt(p) || !walk.level.getWorldBorder().isWithinBounds(p)
                    || NavOps.hazardousColumn(walk.level, p) || node.costMalus < 0) continue;
            list.add(new Step(p, s, s.cost + Math.sqrt(p.distSqr(s.pos)) + node.costMalus, estimate(p)));
        }
        return list;
    }

    // Cache vanilla collision evaluation inside one chunk while working on this slice.
    private static final class Walk extends WalkNodeEvaluator implements AutoCloseable {
        final ServerLevel level;
        final Resident resident;
        final Node[] out = new Node[32];
        int cx = Integer.MIN_VALUE, cz;
        Walk(ServerLevel level, Resident resident) {
            this.level = level; this.resident = resident;
            var rules = resident.getNavigation().getNodeEvaluator();
            setCanFloat(rules.canFloat()); setCanOpenDoors(rules.canOpenDoors());
            setCanPassDoors(rules.canPassDoors()); setCanWalkOverFences(rules.canWalkOverFences());
        }
        int neighbours(BlockPos p) {
            if (!level.hasChunkAt(p)) return 0;
            int x = p.getX() >> 4, z = p.getZ() >> 4;
            if (x != cx || z != cz) {
                close();
                cx = x; cz = z;
                prepare(new PathNavigationRegion(level,
                        new BlockPos((x << 4) - 3, level.getMinBuildHeight(), (z << 4) - 3),
                        new BlockPos((x << 4) + 18, level.getMaxBuildHeight() - 1, (z << 4) + 18)), resident);
            }
            var current = getStartNode(p);
            return current.costMalus < 0 ? 0 : getNeighbors(out, current);
        }
        @Override public void close() {
            if (cx != Integer.MIN_VALUE) { done(); cx = Integer.MIN_VALUE; }
        }
    }
}
