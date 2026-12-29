package com.bmf.bmfstown.town;

import com.bmf.bmfstown.entity.SeatBlocks;
import com.bmf.bmfstown.entity.profile.EverydayTemperament.Sightseeing;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Town-wide knowledge of construction and a few verified places to stop. */
public final class BuildingPerception extends SavedData {
    static final int FAST_WINDOW = 600;
    static final int SLOW_WINDOW = 2400;
    static final int ACTIVE_TICKS = 900;
    private static final int RETIRE_TICKS = 1200;
    private static final int RECHECK_TICKS = 200;
    private static final int MAX_EDITS = 128;
    private static final int MAX_ANCHORS = 16;
    private static final int CHANGES_PER_TICK = 16;
    private static final int DISCOVERY_READS = 96;
    private static final int PLACE_CHECKS = 2;
    private static final int STANDS_PER_CHECK = 2;
    private static final int OBSERVE_RADIUS = 8;
    private static final double BUILDING_CHANCE = 0.10;

    enum Kind { STRUCTURE, DOOR, SEAT, ROOM }

    record Edit(Block baseline, Block current, boolean solid, long time, long operation) {}
    record Pending(ServerLevel level, BlockState before, long time, long operation) {}
    record ChangeKey(ServerLevel level, BlockPos pos) {}
    record Anchor(BlockPos pos, Kind kind) {}
    record Visit(BlockPos stand, BlockPos feature) {}
    public record Observation(UUID place, BlockPos stand, BlockPos feature) {}

    /** A measured floor and its first overhead collision surface. Not a bounding box. */
    public record SurfaceCell(UUID place, BlockPos floor, BlockPos roof) {}

    /** Observed geometry, not a quality score; room and pavilion describe shape, not ownership or use. */
    public record SpaceFeature(String type, int floorArea, int perimeter, int wallEdges, int straightSideMask,
                               int floorY, int highestRoof, int minX, int maxX, int minZ, int maxZ) {}
    public Map<UUID,SpaceFeature> spaceFeatures(UUID townId) {
        var town=towns.get(townId); return town==null?Map.of():town.rooms.result().features();
    }

    /** Stable, read-only snapshot. Missing cells are unknown, not safe or outdoors by implication. */
    public List<SurfaceCell> surfaceCells(UUID townId) {
        var town = towns.get(townId);
        return town == null ? List.of() : town.rooms.result().cells();
    }

    /** Derived debug geometry. These are observations, not entity paths or persistent building identities. */
    public record SpaceAnalysis(PerceptionSpaceGraph.Snapshot graph, Set<BlockPos> connectionEnds,
                                Map<Long,List<SurfaceCell>> byColumn) {
        /** Chunk buckets from the same immutable input; callers still apply their true 3D display distance. */
        public List<SurfaceCell> nearby(BlockPos origin, int radius) {
            var result = new ArrayList<SurfaceCell>();
            for (int x=(origin.getX()-radius)>>4;x<=(origin.getX()+radius)>>4;x++)
                for (int z=(origin.getZ()-radius)>>4;z<=(origin.getZ()+radius)>>4;z++)
                    result.addAll(byColumn.getOrDefault(ChunkPos.asLong(x,z),List.of()));
            return result;
        }
        public static SpaceAnalysis analyze(List<SurfaceCell> snapshot) {
            var graph = PerceptionSpaceGraph.analyze(snapshot);
            var ends = new HashSet<BlockPos>();
            for (var link : graph.links()) ends.addAll(link.path());
            var buckets = new HashMap<Long,List<SurfaceCell>>();
            for (var cell : snapshot) buckets.computeIfAbsent(ChunkPos.asLong(cell.floor()),k->new ArrayList<>()).add(cell);
            buckets.replaceAll((k,v)->List.copyOf(v));
            return new SpaceAnalysis(graph, Set.copyOf(ends), Map.copyOf(buckets));
        }
    }

    public record Inspection(UUID place, List<SurfaceCell> cells, Map<BlockPos,PerceptionAppearance.Material> materials) {
        public Inspection { cells = List.copyOf(cells); materials = Map.copyOf(materials); }
    }

    /** One bounded debug sample per town, not resident memory or a persistent wall edit log. */
    public Inspection rememberInspection(UUID townId, Inspection current) {
        var data = towns.get(townId);
        if (data == null) return null;
        var previous = data.inspection;
        data.inspection = current;
        return previous != null && previous.place().equals(current.place()) ? previous : null;
    }

    public SpaceAnalysis currentSpaceAnalysis(UUID townId) {
        var data = towns.get(townId);
        return data == null || data.analysisInput != data.rooms.result().cells() ? null : data.analysis;
    }

    /** Called only on the server thread, after the pure computation has completed. */
    public boolean publishSpaceAnalysis(UUID townId, List<SurfaceCell> input, SpaceAnalysis analysis) {
        var data = towns.get(townId);
        if (data == null || data.rooms.result().cells() != input) return false;
        data.analysisInput = input;
        data.analysis = analysis;
        return true;
    }

    /** Confirmed recent construction anchors, without inventing a roof above unfinished works. */
    public List<SurfaceCell> constructionCells(UUID townId) {
        var town = towns.get(townId);
        if (town == null) return List.of();
        if (town.constructionSnapshot == null)
            town.constructionSnapshot = town.construction.values().stream().flatMap(List::stream).toList();
        return town.constructionSnapshot;
    }

    static final class Place {
        final UUID id;
        final LinkedHashSet<Anchor> anchors = new LinkedHashSet<>();
        final LinkedHashSet<Anchor> pendingFeatures = new LinkedHashSet<>();
        final LinkedHashMap<BlockPos, Edit> edits = new LinkedHashMap<>();
        final Set<Long> chunks = new HashSet<>();
        final List<Visit> visits = new ArrayList<>();
        final Set<BlockPos> seats = new HashSet<>();
        final Map<UUID, Stroll> strolling = new HashMap<>();
        long lastActive = -1;
        long missingSince = -1;
        long nextCheck;
        int standCursor;
        int interiorCursor;
        BlockPos roomFacade;

        Place(UUID id) {
            this.id = id;
        }

        double heat(long time) {
            return lastActive < 0 ? 0 : Math.max(0, 1 - Math.max(0, time - lastActive) / (double) ACTIVE_TICKS);
        }

        void invalidate() {
            reconsider();
            visits.clear();
            seats.clear();
        }

        void reconsider() {
            nextCheck = 0;
            standCursor = 0;
            interiorCursor = 0;
        }
    }

    static final class TownPlaces {
        final PerceptionRoomSurvey rooms = new PerceptionRoomSurvey();
        final Map<UUID,List<SurfaceCell>> construction = new HashMap<>();
        List<SurfaceCell> constructionSnapshot;
        List<SurfaceCell> analysisInput;
        SpaceAnalysis analysis;
        Inspection inspection;

        void invalidateAnalysis() {
            if (analysisInput != rooms.result().cells()) {
                analysisInput = null;
                analysis = null;
            }
        }
        final Map<UUID, Place> places = new LinkedHashMap<>();
        final Map<Long, Set<Place>> byChunk = new HashMap<>();
        final LinkedHashSet<Place> checks = new LinkedHashSet<>();
        final Set<Place> destinations = new LinkedHashSet<>();
        final LinkedHashMap<Long, Integer> surveys = new LinkedHashMap<>();
        final Set<Long> surveyed = new HashSet<>();
        final ArrayDeque<ChunkRange> boundsToSurvey = new ArrayDeque<>();
        List<ChunkRange> bounds = List.of();

        Set<Place> near(BlockPos pos, int radius) {
            Set<Place> nearby = new LinkedHashSet<>();
            for (int x = (pos.getX() - radius) >> 4; x <= (pos.getX() + radius) >> 4; x++) {
                for (int z = (pos.getZ() - radius) >> 4; z <= (pos.getZ() + radius) >> 4; z++) {
                    nearby.addAll(byChunk.getOrDefault(ChunkPos.asLong(x, z), Set.of()));
                }
            }
            return nearby;
        }

        void index(Place place) {
            Set<Long> updated = new HashSet<>();
            place.anchors.forEach(anchor -> updated.add(ChunkPos.asLong(anchor.pos())));
            place.pendingFeatures.forEach(anchor -> updated.add(ChunkPos.asLong(anchor.pos())));
            place.edits.keySet().forEach(pos -> updated.add(ChunkPos.asLong(pos)));
            for (long chunk : place.chunks) {
                if (!updated.contains(chunk)) {
                    Set<Place> entries = byChunk.get(chunk);
                    entries.remove(place);
                    if (entries.isEmpty()) {
                        byChunk.remove(chunk);
                    }
                }
            }
            for (long chunk : updated) {
                byChunk.computeIfAbsent(chunk, ignored -> new LinkedHashSet<>()).add(place);
            }
            place.chunks.clear();
            place.chunks.addAll(updated);
        }

        void remove(Place place) {
            place.anchors.clear();
            place.edits.clear();
            place.pendingFeatures.clear();
            index(place);
            checks.remove(place);
            destinations.remove(place);
            places.remove(place.id);
            if (construction.remove(place.id) != null) constructionSnapshot = null;
        }

        void enqueueCheck(Place place) {
            checks.add(place);
        }
    }

    record Stroll(Visit visit, long expires) {}

    record ChunkRange(BlockPos min, BlockPos max, int x, int z) {
        ChunkRange(BlockPos min, BlockPos max) {
            this(min, max, min.getX() >> 4, min.getZ() >> 4);
        }

        @Nullable ChunkRange next() {
            if (x < max.getX() >> 4) {
                return new ChunkRange(min, max, x + 1, z);
            }
            if (z < max.getZ() >> 4) {
                return new ChunkRange(min, max, min.getX() >> 4, z + 1);
            }
            return null;
        }
    }

    private final Map<UUID, TownPlaces> towns = new LinkedHashMap<>();
    private final LinkedHashMap<ChangeKey, Pending> pending = new LinkedHashMap<>();
    private int nextTown;
    private long nextOperation;

    public static BuildingPerception get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(
                new Factory<>(BuildingPerception::new, BuildingPerception::load), "bmfstown_building_perception");
    }

    long operation() {
        return ++nextOperation;
    }

    void capture(ServerLevel level, BlockPos pos, BlockState before, long operation) {
        ChangeKey key = new ChangeKey(level, pos.immutable());
        Pending previous = pending.get(key);
        pending.put(key, new Pending(level, previous == null ? before : previous.before(),
                level.getGameTime(), operation));
        if (pending.size() > 4096) {
            pending.pollFirstEntry();
        }
    }

    void tick(MinecraftServer server) {
        long now = server.overworld().getGameTime();
        List<Town> currentTowns = TownSaveData.get(server.overworld()).allTowns();
        for (int i = 0; i < CHANGES_PER_TICK && !pending.isEmpty(); i++) {
            var entry = pending.pollFirstEntry();
            BlockPos pos = entry.getKey().pos();
            Pending edit = entry.getValue();
            if (now - edit.time() > SLOW_WINDOW || !edit.level().hasChunkAt(pos)) {
                continue;
            }
            BlockState after = edit.level().getBlockState(pos);
            if (after == edit.before()) {
                continue;
            }
            for (Town town : currentTowns) {
                if (town.dimension().equals(dimension(edit.level())) && town.contains(pos)) {
                    apply(edit.level(), town, pos, edit.before(), after, edit.time(), edit.operation());
                    break;
                }
            }
        }
        if (now % 100 == 0) {
            Set<UUID> existing = new HashSet<>();
            currentTowns.forEach(town -> existing.add(town.id()));
            if (towns.keySet().retainAll(existing)) {
                setDirty();
            }
            currentTowns.forEach(this::refreshBounds);
        }
        if (currentTowns.isEmpty()) {
            return;
        }
        // Find the next town with work, then advance it within the shared detection budget.
        for (int i = 0; i < currentTowns.size(); i++) {
            Town town = currentTowns.get(Math.floorMod(nextTown++, currentTowns.size()));
            TownPlaces data = towns.get(town.id());
            ServerLevel level = levelFor(server, town);
            if (data != null && level != null
                    && (!data.checks.isEmpty() || !data.surveys.isEmpty() || !data.boundsToSurvey.isEmpty() || data.rooms.busy() || data.rooms.due(now))) {
                tickTown(level, town, data, now);
                break;
            }
        }
    }

    static String dimension(ServerLevel level) {
        return level.dimension().location().toString();
    }

    @Nullable private static ServerLevel levelFor(MinecraftServer server, Town town) {
        for (ServerLevel level : server.getAllLevels()) {
            if (dimension(level).equals(town.dimension())) {
                return level;
            }
        }
        return null;
    }

    void refreshBounds(Town town) {
        TownPlaces data = towns.computeIfAbsent(town.id(), ignored -> new TownPlaces());
        List<ChunkRange> bounds = new ArrayList<>();
        bounds.add(new ChunkRange(town.min(), town.max()));
        town.townBlocks().forEach(zone -> bounds.add(new ChunkRange(zone.min(), zone.max())));
        if (!bounds.equals(data.bounds)) {
            data.bounds = List.copyOf(bounds);
            data.boundsToSurvey.clear();
            data.boundsToSurvey.addAll(bounds);
            data.surveys.clear();
            data.surveyed.clear();
            data.rooms.reset();
            data.places.values().forEach(place -> {
                place.invalidate();
                data.enqueueCheck(place);
            });
        }
    }

    void chunkLoaded(ServerLevel level, ChunkPos chunk) {
        long key = chunk.toLong();
        for (Town town : TownSaveData.get(level).allTowns()) {
            if (!town.dimension().equals(dimension(level)) || !intersects(town, chunk)) {
                continue;
            }
            TownPlaces data = towns.computeIfAbsent(town.id(), ignored -> new TownPlaces());
            data.rooms.enqueue(key);
            data.rooms.edgeChanged(chunk);
            if (!data.surveyed.contains(key)) {
                data.surveys.putIfAbsent(key, 0);
            }
            for (Place place : data.byChunk.getOrDefault(key, Set.of())) {
                place.nextCheck = 0;
                data.enqueueCheck(place);
            }
        }
    }

    void chunkUnloaded(ServerLevel level, ChunkPos chunk) {
        for (Town town : TownSaveData.get(level).allTowns()) {
            if (!town.dimension().equals(dimension(level)) || !intersects(town,chunk)) continue;
            TownPlaces data = towns.get(town.id());
            if (data != null) {
                data.rooms.invalidate(chunk.toLong(),false);
                data.rooms.edgeChanged(chunk);
            }
        }
    }

    private static boolean intersects(Town town, ChunkPos chunk) {
        if (intersects(town.min(), town.max(), chunk)) {
            return true;
        }
        return town.townBlocks().stream().anyMatch(zone -> intersects(zone.min(), zone.max(), chunk));
    }

    private static boolean intersects(BlockPos min, BlockPos max, ChunkPos chunk) {
        return chunk.getMaxBlockX() >= min.getX() && chunk.getMinBlockX() <= max.getX()
                && chunk.getMaxBlockZ() >= min.getZ() && chunk.getMinBlockZ() <= max.getZ();
    }

    void apply(ServerLevel level, Town town, BlockPos pos, BlockState before, BlockState after, long now, long operation) {
        TownPlaces data = towns.computeIfAbsent(town.id(), ignored -> new TownPlaces());
        data.rooms.touch(pos);
        for (Place place : data.near(pos, OBSERVE_RADIUS + 2)) {
            if (distance(place, pos) <= OBSERVE_RADIUS + 2) {
                place.reconsider();
                place.visits.removeIf(visit -> visit.feature().equals(pos) || visit.stand().equals(pos)
                        || visit.stand().below().equals(pos) || visit.stand().above().equals(pos));
                if (!SeatBlocks.isSeat(after)) {
                    place.seats.remove(pos);
                }
                data.enqueueCheck(place);
            }
        }
        long chunk = ChunkPos.asLong(pos);
        if (data.surveyed.remove(chunk) || data.surveys.containsKey(chunk)) {
            data.surveys.put(chunk, 0);
        }
        if (before.getBlock() != after.getBlock()) {
            Place place = match(data, pos, 2);
            if (place != null || !after.isAir()) {
                if (place == null) {
                    place = create(data);
                }
                remember(level, data, place, pos, before, after, now, operation);
            }
        }
        if (isFeature(after)) {
            noteFeature(data, pos, after);
        }
    }

    private static Place create(TownPlaces data) {
        Place place = new Place(UUID.randomUUID());
        data.places.put(place.id, place);
        return place;
    }

    @Nullable private static Place match(TownPlaces data, BlockPos pos, int radius) {
        Place confirmed = null;
        Place provisional = null;
        boolean ambiguous = false;
        int best = radius + 1;
        for (Place place : data.near(pos, radius)) {
            int dist = distance(place, pos);
            if (dist > radius) {
                continue;
            }
            if (!place.anchors.isEmpty()) {
                if (confirmed != null && dist == best) {
                    ambiguous = true;
                }
                if (dist < best) {
                    best = dist;
                    confirmed = place;
                    ambiguous = false;
                }
            } else if (provisional == null || dist < distance(provisional, pos)) {
                provisional = place;
            }
        }
        return confirmed == null || ambiguous ? provisional : confirmed;
    }

    private static int distance(Place place, BlockPos pos) {
        int distance = Integer.MAX_VALUE;
        for (Anchor anchor : place.anchors) {
            distance = Math.min(distance, distance(anchor.pos(), pos));
        }
        for (Anchor anchor : place.pendingFeatures) {
            distance = Math.min(distance, distance(anchor.pos(), pos));
        }
        for (BlockPos edit : place.edits.keySet()) {
            distance = Math.min(distance, distance(edit, pos));
        }
        return distance;
    }

    private static int distance(BlockPos a, BlockPos b) {
        return Math.max(Math.max(Math.abs(a.getX() - b.getX()), Math.abs(a.getZ() - b.getZ())),
                Math.abs(a.getY() - b.getY()));
    }

    private void remember(ServerLevel level, TownPlaces data, Place place, BlockPos pos,
                          BlockState before, BlockState after, long now, long operation) {
        place.edits.entrySet().removeIf(entry -> now - entry.getValue().time() > SLOW_WINDOW);
        Edit old = place.edits.remove(pos);
        Block baseline = old == null ? before.getBlock() : old.baseline();
        if (baseline != after.getBlock()) {
            place.edits.put(pos, new Edit(baseline, after.getBlock(), solid(level, pos, after), now, operation));
        }
        if (place.edits.size() > MAX_EDITS) {
            place.edits.pollFirstEntry();
        }

        if (baseline != after.getBlock() && !after.isAir() && (place.heat(now) > 0
                || qualifies(place.edits, now, FAST_WINDOW, 6, 2, 2)
                || qualifies(place.edits, now, SLOW_WINDOW, 8, 4, 4))) {
            place.lastActive = now;
            retainStructure(place, pos);
        }
        if (place.edits.values().stream().noneMatch(Edit::solid)) {
            place.lastActive = -1;
        }
        place.reconsider();
        data.index(place);
        data.enqueueCheck(place);
    }

    static boolean qualifies(Map<BlockPos, Edit> edits, long now, int window,
                             int positions, int actions, int structures) {
        Set<BlockPos> remaining = new HashSet<>();
        edits.forEach((pos, edit) -> {
            if (now - edit.time() <= window) {
                remaining.add(pos);
            }
        });
        ArrayDeque<BlockPos> search = new ArrayDeque<>();
        while (remaining.size() >= positions) {
            BlockPos first = remaining.iterator().next();
            remaining.remove(first);
            search.add(first);
            int count = 0;
            int solid = 0;
            Set<Long> operations = new HashSet<>();
            while (!search.isEmpty()) {
                BlockPos pos = search.removeFirst();
                Edit edit = edits.get(pos);
                count++;
                operations.add(edit.operation());
                if (edit.solid()) {
                    solid++;
                }
                var nearby = remaining.iterator();
                while (nearby.hasNext()) {
                    BlockPos next = nearby.next();
                    if (distance(pos, next) <= 2) {
                        search.add(next);
                        nearby.remove();
                    }
                }
            }
            if (count >= positions && operations.size() >= actions && solid >= structures) {
                return true;
            }
        }
        return false;
    }

    private void retainStructure(Place place, BlockPos changed) {
        List<BlockPos> solids = place.edits.entrySet().stream().filter(entry -> entry.getValue().solid())
                .map(Map.Entry::getKey).sorted(java.util.Comparator.comparingInt(pos -> pos.distManhattan(changed)))
                .toList();
        for (BlockPos middle : solids) {
            if (!place.anchors.isEmpty() && middle.distManhattan(changed) > 1) {
                continue;
            }
            List<BlockPos> adjacent = solids.stream().filter(pos -> pos.distManhattan(middle) == 1).limit(2).toList();
            if (adjacent.size() == 2) {
                addAnchor(place, new Anchor(middle, Kind.STRUCTURE));
                adjacent.forEach(pos -> addAnchor(place, new Anchor(pos, Kind.STRUCTURE)));
                return;
            }
        }
    }

    private void addAnchor(Place place, Anchor anchor) {
        if (place.anchors.add(anchor)) {
            while (place.anchors.size() > MAX_ANCHORS) {
                // Keep the first stable anchor and refresh the frontier.
                var it = place.anchors.iterator();
                it.next();
                it.next();
                it.remove();
            }
            setDirty();
        }
    }

    void tickTown(ServerLevel level, Town town, TownPlaces data, long now) {
        for (int i = 0; i < 8 && !data.boundsToSurvey.isEmpty(); i++) {
            ChunkRange bounds = data.boundsToSurvey.removeFirst();
            long chunk = ChunkPos.asLong(bounds.x(), bounds.z());
            if (level.getChunkSource().getChunkNow(bounds.x(), bounds.z()) != null
                    && !data.surveyed.contains(chunk)) {
                data.surveys.putIfAbsent(chunk, 0);
                data.rooms.enqueue(chunk);
            }
            ChunkRange next = bounds.next();
            if (next != null) {
                data.boundsToSurvey.addLast(next);
            }
        }
        survey(level, town, data);
        data.rooms.periodic(now);
        var measured = data.rooms.tick(level,town);
        data.invalidateAnalysis();
        if (measured != null) {
            for (var entry : measured.anchors().entrySet()) {
                var place = data.places.computeIfAbsent(entry.getKey(), Place::new);
                Anchor anchor = new Anchor(entry.getValue(), Kind.ROOM);
                data.rooms.hint(entry.getValue(),place.id);
                // A street-side resident can see a wall, even when the interior floor is hidden.
                // This is only a candidate; stand, line of sight and real pathing are still required.
                place.roomFacade=null;
                for (Direction dir: Direction.Plane.HORIZONTAL) {
                    BlockPos face=entry.getValue().relative(dir).above();
                    if (town.contains(face) && level.hasChunkAt(face) &&
                            PerceptionRoomSurvey.barrier(level.getBlockState(face))
                            && PerceptionRoomSurvey.barrier(level.getBlockState(face.above()))) {
                        place.roomFacade=face; break;
                    }
                }
                if (place.anchors.add(anchor)) {
                    setDirty();
                    data.index(place);
                    place.nextCheck=0;
                    data.enqueueCheck(place);
                }
            }
        }
        int checks = Math.min(PLACE_CHECKS, data.checks.size());
        for (int i = 0; i < checks; i++) {
            Place place = data.checks.removeFirst();
            if (now >= place.nextCheck) {
                inspect(level, town, data, place, now);
            }
            if (data.places.containsKey(place.id)) {
                data.enqueueCheck(place);
            }
        }
    }

    private void survey(ServerLevel level, Town town, TownPlaces data) {
        if (data.surveys.isEmpty()) {
            return;
        }
        var task = data.surveys.pollFirstEntry();
        ChunkPos chunk = new ChunkPos(task.getKey());
        var loaded = level.getChunkSource().getChunkNow(chunk.x, chunk.z);
        if (loaded == null) {
            return;
        }
        int cursor = task.getValue();
        // One increment is a single candidate block. A feature is checked by the place queue.
        int end = Math.min(256 * 19, cursor + DISCOVERY_READS);
        for (; cursor < end; cursor++) {
            int column = cursor / 19;
            int x = column & 15;
            int z = column >> 4;
            int y = loaded.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) + 2 - cursor % 19;
            if (y < level.getMinBuildHeight() || y >= level.getMaxBuildHeight()) {
                continue;
            }
            BlockPos pos = new BlockPos(chunk.getMinBlockX() + x, y, chunk.getMinBlockZ() + z);
            BlockState state = loaded.getBlockState(pos);
            if (isFeature(state) && town.contains(pos)) {
                noteFeature(data, pos, state);
            }
        }
        if (cursor == 256 * 19) {
            data.surveyed.add(task.getKey());
        } else {
            data.surveys.put(task.getKey(), cursor);
        }
    }

    private static boolean isFeature(BlockState state) {
        return SeatBlocks.isSeat(state) || isDoor(state);
    }

    private static boolean isDoor(BlockState state) {
        return state.getBlock() instanceof DoorBlock && state.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER;
    }

    private static void noteFeature(TownPlaces data, BlockPos pos, BlockState state) {
        Kind kind = isDoor(state) ? Kind.DOOR : Kind.SEAT;
        Place place = match(data, pos, kind == Kind.SEAT ? 2 : 3);
        if (place == null) {
            place = create(data);
        }
        Anchor feature = new Anchor(pos, kind);
        if (!place.anchors.contains(feature) && place.pendingFeatures.add(feature)) {
            data.index(place);
            place.nextCheck = 0;
            data.enqueueCheck(place);
        }
    }

    private void inspect(ServerLevel level, Town town, TownPlaces data, Place place, long now) {
        place.strolling.values().removeIf(stroll -> stroll.expires() <= now);
        if (place.edits.entrySet().removeIf(entry -> now - entry.getValue().time() > SLOW_WINDOW)) {
            data.index(place);
        }
        place.nextCheck = now + RECHECK_TICKS;
        if (!place.pendingFeatures.isEmpty()) {
            Anchor feature = place.pendingFeatures.removeFirst();
            if (verifyFeature(level, town, feature)) {
                addAnchor(place, feature);
                place.standCursor = 0;
            }
            data.index(place);
            place.nextCheck = now + 1;
        }
        if (place.anchors.isEmpty() && place.edits.isEmpty() && place.pendingFeatures.isEmpty()) {
            data.remove(place);
            return;
        }

        boolean unknown = false;
        boolean standingStructure = false;
        List<Anchor> observed = new ArrayList<>();
        for (Anchor anchor : place.anchors) {
            if (!level.hasChunkAt(anchor.pos())) {
                unknown = true;
                continue;
            }
            BlockState state = level.getBlockState(anchor.pos());
            boolean exists = town.contains(anchor.pos()) && switch (anchor.kind()) {
                case STRUCTURE -> solid(level, anchor.pos(), state);
                case DOOR -> isDoor(state);
                case SEAT -> SeatBlocks.isSeat(state);
                case ROOM -> data.rooms.result().anchors().containsKey(place.id);
            };
            if (exists) {
                standingStructure = true;
                observed.add(anchor.kind()==Kind.ROOM && place.roomFacade!=null
                        ? new Anchor(place.roomFacade,Kind.ROOM) : anchor);
            } else {
                place.visits.removeIf(visit -> visit.feature().equals(anchor.pos()));
                place.seats.remove(anchor.pos());
            }
        }
        var activeAnchors = observed.stream().filter(a -> a.kind() == Kind.STRUCTURE && place.heat(now)>0)
                .map(a -> new SurfaceCell(place.id,a.pos(),a.pos())).toList();
        if (activeAnchors.isEmpty()) {
            if (data.construction.remove(place.id)!=null) data.constructionSnapshot=null;
        } else if (!activeAnchors.equals(data.construction.put(place.id,activeAnchors))) {
            data.constructionSnapshot=null;
        }
        if (!standingStructure && !place.anchors.isEmpty()) {
            place.visits.clear();
            place.seats.clear();
            if (!unknown && place.missingSince < 0) {
                place.missingSince = now;
            } else if (!unknown && now - place.missingSince >= RETIRE_TICKS) {
                data.remove(place);
                setDirty();
                return;
            }
        } else if (standingStructure) {
            place.missingSince = -1;
        }

        if (place.heat(now) > 0) {
            var recent = new ArrayList<>(place.edits.entrySet());
            int tries = 0;
            for (var entry : recent.reversed()) {
                BlockPos pos = entry.getKey();
                if (entry.getValue().solid() && ++tries > 3) {
                    break;
                }
                if (entry.getValue().solid() && level.hasChunkAt(pos)
                        && level.getBlockState(pos).getBlock() == entry.getValue().current()) {
                    Anchor candidate = new Anchor(pos, Kind.STRUCTURE);
                    place.visits.removeIf(visit -> distance(visit.feature(), pos) > 3);
                    if (!observed.contains(candidate)) {
                        observed.addFirst(candidate);
                    }
                    break;
                }
            }
        }
        place.seats.removeIf(pos -> !level.hasChunkAt(pos));
        for (Anchor anchor : observed) {
            if (anchor.kind() == Kind.SEAT) {
                if (seatAvailable(level, town, anchor.pos())) {
                    place.seats.add(anchor.pos());
                } else {
                    place.seats.remove(anchor.pos());
                }
                break;
            }
        }
        if (!observed.isEmpty()) {
            // Cycle through viable features when the first one has no line of sight.
            BlockPos feature = observed.get((place.standCursor / 16) % observed.size()).pos();
            updateStands(level, town, place, feature);
            boolean indoorPending = false;
            if (place.visits.isEmpty() && place.standCursor >= STAND_OFFSETS.size() && place.heat(now) == 0) {
                // Interior fallback only: do not replace exterior/changed-block visits or change selection odds.
                var cells = data.rooms.result().groups().getOrDefault(place.id,List.of());
                for (int i=0;i<STANDS_PER_CHECK && place.interiorCursor<cells.size();i++) {
                    var candidate = interiorWitness(level,town,cells.get(place.interiorCursor++));
                    if (candidate != null) {
                        place.visits.add(candidate);
                        break;
                    }
                }
                indoorPending = place.visits.isEmpty() && place.interiorCursor<cells.size();
            }
            if (indoorPending || place.visits.size() < 3 && place.standCursor < STAND_OFFSETS.size()) {
                place.nextCheck = now + 1;
            } else if (place.standCursor >= STAND_OFFSETS.size()) {
                place.standCursor = 0;
                place.interiorCursor = 0;
            }
        }
        if (place.visits.isEmpty()) {
            data.destinations.remove(place);
        } else {
            data.destinations.add(place);
        }
    }

    private static boolean verifyFeature(ServerLevel level, Town town, Anchor anchor) {
        BlockPos pos = anchor.pos();
        if (!town.contains(pos) || !level.hasChunkAt(pos)) {
            return false;
        }
        if (anchor.kind() == Kind.SEAT) {
            return seatAvailable(level, town, pos);
        }
        BlockState state = level.getBlockState(pos);
        if (!isDoor(state)) {
            return false;
        }
        Direction front = state.getValue(DoorBlock.FACING);
        BlockPos a = pos.relative(front);
        BlockPos b = pos.relative(front.getOpposite());
        return canStand(level, town, a) && canStand(level, town, b)
                && (covered(level, a) || covered(level, b));
    }

    private static boolean covered(ServerLevel level, BlockPos pos) {
        for (int y = 2; y <= 6 && !level.isOutsideBuildHeight(pos.above(y)); y++) {
            if (level.getBlockState(pos.above(y)).blocksMotion()) {
                return true;
            }
        }
        return false;
    }

    private static boolean seatAvailable(ServerLevel level, Town town, BlockPos pos) {
        if (!level.hasChunkAt(pos) || !SeatBlocks.isSeat(level.getBlockState(pos))
                || !level.getBlockState(pos.above()).isAir()) {
            return false;
        }
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            if (canStand(level, town, pos.relative(direction))
                    || canStand(level, town, pos.relative(direction).above())) {
                return true;
            }
        }
        return false;
    }

    private static boolean solid(ServerLevel level, BlockPos pos, BlockState state) {
        return !state.isAir() && state.getFluidState().isEmpty()
                && !state.getCollisionShape(level, pos).isEmpty();
    }

    static Visit interiorWitness(ServerLevel level, Town town, SurfaceCell measured) {
        BlockPos floor = measured.floor(), roof = measured.roof();
        if (floor.getX()!=roof.getX() || floor.getZ()!=roof.getZ() || roof.getY()-floor.getY()<3
                || !town.contains(roof)) return null;
        var feet = floor.above();
        return canStand(level,town,feet) && canSee(level,Vec3.atBottomCenterOf(feet).add(0,1.5,0),roof)
                ? new Visit(feet,roof) : null;
    }

    private static boolean canStand(ServerLevel level, Town town, BlockPos feet) {
        if (level.isOutsideBuildHeight(feet.below()) || level.isOutsideBuildHeight(feet.above())
                || !town.containsEntity(feet) || !level.hasChunkAt(feet)) {
            return false;
        }
        if (!level.getBlockState(feet).isAir() || !level.getBlockState(feet.above()).isAir()) {
            return false;
        }
        BlockState floor = level.getBlockState(feet.below());
        return !floor.is(Blocks.MAGMA_BLOCK) && floor.isFaceSturdy(level, feet.below(), Direction.UP);
    }

    private static final List<BlockPos> STAND_OFFSETS = standOffsets();

    private static List<BlockPos> standOffsets() {
        Set<BlockPos> offsets = new LinkedHashSet<>();
        for (int radius = 3; radius <= OBSERVE_RADIUS; radius++) {
            for (int dy : new int[]{0, -1, 1, -2, 2, -3, 3, -4, 4}) {
                for (Direction direction : Direction.Plane.HORIZONTAL) {
                    offsets.add(new BlockPos(direction.getStepX() * radius, dy, direction.getStepZ() * radius));
                }
            }
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) == radius) {
                        for (int dy : new int[]{0, -1, 1, -2, 2, -3, 3, -4, 4}) {
                            offsets.add(new BlockPos(dx, dy, dz));
                        }
                    }
                }
            }
        }
        return List.copyOf(offsets);
    }

    private static void updateStands(ServerLevel level, Town town, Place place, BlockPos feature) {
        place.visits.removeIf(visit -> !level.hasChunkAt(visit.stand()) || !level.hasChunkAt(visit.feature()));
        for (int i = 0; i < STANDS_PER_CHECK && place.visits.size() < 3
                && place.standCursor < STAND_OFFSETS.size(); i++) {
            BlockPos stand = feature.offset(STAND_OFFSETS.get(place.standCursor++));
            if (place.edits.containsKey(stand) || !canStand(level, town, stand)
                    || !canSee(level, Vec3.atBottomCenterOf(stand).add(0, 1.5, 0), feature)) {
                continue;
            }
            Visit visit = new Visit(stand, feature);
            if (place.visits.stream().noneMatch(previous -> previous.stand().equals(stand))) {
                place.visits.add(visit);
            }
        }
    }

    public static boolean canSee(ServerLevel level, Vec3 from, BlockPos feature) {
        BlockPos start = BlockPos.containing(from);
        if (distance(start, feature) > OBSERVE_RADIUS + 2) {
            return false;
        }
        for (int x = Math.min(start.getX(), feature.getX()) >> 4;
             x <= Math.max(start.getX(), feature.getX()) >> 4; x++) {
            for (int z = Math.min(start.getZ(), feature.getZ()) >> 4;
                 z <= Math.max(start.getZ(), feature.getZ()) >> 4; z++) {
                if (level.getChunkSource().getChunkNow(x, z) == null) {
                    return false;
                }
            }
        }
        if (!solid(level, feature, level.getBlockState(feature))) {
            return false;
        }
        var hit = level.clip(new ClipContext(from, Vec3.atCenterOf(feature),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
        // A thin door or stair can occupy the destination cell without crossing its center.
        return hit.getType() == HitResult.Type.MISS || hit.getBlockPos().equals(feature);
    }

    public Set<BlockPos> seatTargets(ServerLevel level, UUID townId, UUID placeId) {
        TownPlaces data = towns.get(townId);
        Place place = data == null ? null : data.places.get(placeId);
        Town town = TownSaveData.get(level).findTown(townId.toString());
        if (place == null || town == null || !town.dimension().equals(dimension(level))) {
            return Set.of();
        }
        Set<BlockPos> valid = new HashSet<>(place.seats);
        valid.removeIf(pos -> !seatAvailable(level, town, pos));
        return Set.copyOf(valid);
    }

    @Nullable
    TownPlaces known(Town town) {
        return towns.get(town.id());
    }

    public List<String> describe(Town town, long now) {
        TownPlaces data = known(town);
        if (data == null) {
            return List.of("城镇还没有建筑感知记录");
        }
        List<String> lines = new ArrayList<>();
        lines.add("地点 %d，观察候选 %d，已勘察区块 %d，待勘察 %d，全服待处理改动 %d".formatted(
                data.places.size(), data.destinations.size(), data.surveyed.size(), data.surveys.size(), pending.size()));
        data.places.values().stream().filter(place -> !place.anchors.isEmpty() || !place.visits.isEmpty())
                .sorted(java.util.Comparator.comparingDouble((Place place) -> place.heat(now)).reversed())
                .limit(8).forEach(place -> {
                    BlockPos pos = !place.anchors.isEmpty() ? place.anchors.getFirst().pos()
                            : place.visits.getFirst().feature();
                    lines.add("%s @ %s，施工 %d%%，观察 %d，座位 %d，来访 %d".formatted(
                            place.id, pos.toShortString(), Math.round(100 * place.heat(now)),
                            place.visits.size(), place.seats.size(), place.strolling.size()));
                });
        return lines;
    }

    @Nullable
    public Observation choose(ServerLevel level, Town town, BlockPos from, UUID resident,
                              @Nullable UUID recent, RandomSource random) {
        return choose(level, town, from, resident, recent, random, Sightseeing.NEUTRAL);
    }

    @Nullable
    private static boolean currentSpace(TownPlaces data, Place p) {
        // A construction/door/seat is independently observed; a room-only destination needs current geometry.
        return p.anchors.isEmpty() || p.anchors.stream().anyMatch(a -> a.kind()!=Kind.ROOM)
                || data.rooms.result().anchors().containsKey(p.id);
    }

    public Observation choose(ServerLevel level, Town town, BlockPos from, UUID resident,
                              @Nullable UUID recent, RandomSource random, Sightseeing preference) {
        TownPlaces data = towns.get(town.id());
        if (data == null || data.destinations.isEmpty() || !town.dimension().equals(dimension(level))
                || random.nextDouble() >= BUILDING_CHANCE) {
            return null;
        }
        long now = level.getGameTime();
        Place chosen = null;
        double total = 0;
        for (Place place : data.destinations) {
            if (place.visits.isEmpty() || !currentSpace(data,place)) {
                continue;
            }
            double distance = Math.sqrt(place.visits.getFirst().stand().distSqr(from));
            double weight = preference.weight(place.heat(now), distance, place.strolling.size(), place.id.equals(recent));
            total += weight;
            if (random.nextDouble() * total < weight) {
                chosen = place;
            }
        }
        // Baseline places also need an acceptance chance so novelty matters with a single candidate.
        if (chosen == null) {
            return null;
        }
        double acceptance = preference.acceptance(chosen.heat(now), chosen.strolling.size(), chosen.id.equals(recent));
        if (random.nextDouble() >= acceptance) {
            return null;
        }
        Place place = chosen;
        List<Visit> ordered = new ArrayList<>(place.visits);
        ordered.sort(java.util.Comparator.comparingLong(visit -> place.strolling.values().stream()
                .filter(other -> other.visit().stand().equals(visit.stand())).count()));
        Visit visit = ordered.getFirst();
        if (!canStand(level, town, visit.stand())
                || !canSee(level, Vec3.atBottomCenterOf(visit.stand()).add(0, 1.5, 0), visit.feature())) {
            place.visits.remove(visit);
            place.reconsider();
            return null;
        }
        place.strolling.put(resident, new Stroll(visit, now + RETIRE_TICKS));
        return new Observation(place.id, visit.stand(), visit.feature());
    }

    public boolean observed(ServerLevel level, Town town, Observation goal, Vec3 eyes) {
        TownPlaces data = towns.get(town.id());
        Place place = data == null ? null : data.places.get(goal.place());
        if (place == null || !currentSpace(data,place) || !canStand(level, town, goal.stand()) || !canSee(level, eyes, goal.feature())) {
            return false;
        }
        if (place.anchors.isEmpty() && town.contains(goal.feature())) {
            addAnchor(place, new Anchor(goal.feature(), Kind.STRUCTURE));
            data.index(place);
        }
        return true;
    }

    /** Only the exact, still-live feature already selected by the real observer. Never look for a substitute. */
    boolean isRecentVisibleEdit(ServerLevel level, UUID townId, Observation source) {
        TownPlaces data = towns.get(townId);
        Place place = data == null ? null : data.places.get(source.place());
        Edit edit = place == null ? null : place.edits.get(source.feature());
        if (edit == null || !edit.solid()) return false;
        long age = level.getServer().overworld().getGameTime() - edit.time();
        return age >= 0 && age <= 24000L && level.hasChunkAt(source.feature())
                && level.getBlockState(source.feature()).is(edit.current());
    }

    public void finish(UUID townId, UUID resident, Observation goal) {
        TownPlaces data = towns.get(townId);
        Place place = data == null ? null : data.places.get(goal.place());
        if (place != null) {
            place.strolling.remove(resident);
        }
    }

    @Override
    public CompoundTag save(CompoundTag root, HolderLookup.Provider registries) {
        ListTag places = new ListTag();
        towns.forEach((townId, data) -> data.places.values().stream()
                .filter(place -> !place.anchors.isEmpty()).forEach(place -> {
                    CompoundTag tag = new CompoundTag();
                    tag.putUUID("Id", place.id);
                    tag.putUUID("Town", townId);
                    ListTag anchors = new ListTag();
                    for (Anchor anchor : place.anchors) {
                        CompoundTag entry = new CompoundTag();
                        entry.putLong("Pos", anchor.pos().asLong());
                        entry.putString("Kind", anchor.kind().name());
                        anchors.add(entry);
                    }
                    if (anchors.isEmpty()) return;
                    tag.put("Anchors", anchors);
                    places.add(tag);
                }));
        root.put("Places", places);
        return root;
    }

    static BuildingPerception load(CompoundTag root, HolderLookup.Provider registries) {
        BuildingPerception result = new BuildingPerception();
        for (Tag item : root.getList("Places", Tag.TAG_COMPOUND)) {
            CompoundTag tag = (CompoundTag) item;
            if (!tag.hasUUID("Town") || !tag.hasUUID("Id")) {
                continue;
            }
            Place place = new Place(tag.getUUID("Id"));
            for (Tag entry : tag.getList("Anchors", Tag.TAG_COMPOUND)) {
                CompoundTag anchor = (CompoundTag) entry;
                String kind = anchor.getString("Kind");
                for (Kind value : Kind.values()) {
                    if (value.name().equals(kind)) {
                        place.anchors.add(new Anchor(BlockPos.of(anchor.getLong("Pos")), value));
                    }
                }
            }
            if (!place.anchors.isEmpty()) {
                TownPlaces data = result.towns.computeIfAbsent(tag.getUUID("Town"), ignored -> new TownPlaces());
                data.places.put(place.id, place);
                for (Anchor a:place.anchors) if (a.kind()==Kind.ROOM) data.rooms.hint(a.pos(),place.id);
                data.index(place);
                data.enqueueCheck(place);
            }
        }
        return result;
    }
}
