package com.bmf.bmfstown.material;

import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Plans only the connected, exposed surface reached from the player's sample. */
public final class MasonDecoration {
    public enum Surface { WALL, STONE_ROAD, DIRT_ROAD }

    public enum Distribution { SCATTER, CLUSTERS, FOOT, EDGE }

    public record Accent(Block block, int percent, Distribution distribution) {}

    public record Style(String id, Surface surface, Block main, List<Accent> accents) {}

    public record Change(BlockPos pos, BlockState before, BlockState after, int stone) {}

    private record ScoredCell(BlockPos pos, double score) {}

    public record Plan(Style style, Direction face, Map<BlockPos, BlockState> original, List<Change> changes) {
        public int stone() {
            return changes.stream().mapToInt(Change::stone).sum();
        }

        public Set<BlockPos> surface() {
            return original.keySet();
        }
    }

    public static final class Invalid extends IllegalArgumentException {
        Invalid(String reason) { super(reason); }
    }

    private record Family(Block main, List<Block> blocks) {}

    private static final int MAX_SCAN = 32_768;
    public static final int MAX_TARGETS = 8_192;
    private static final List<Style> STYLES = List.of(
            new Style("rustic", Surface.WALL, Blocks.STONE_BRICKS, List.of(
                    new Accent(Blocks.COBBLESTONE, 13, Distribution.CLUSTERS),
                    new Accent(Blocks.ANDESITE, 8, Distribution.SCATTER))),
            style("weathered", Surface.WALL, Blocks.STONE_BRICKS, Blocks.MOSSY_STONE_BRICKS, 17, Distribution.FOOT),
            style("weathered", Surface.WALL, Blocks.COBBLESTONE, Blocks.MOSSY_COBBLESTONE, 18, Distribution.FOOT),
            style("dressed", Surface.WALL, Blocks.STONE, Blocks.SMOOTH_STONE, 15, Distribution.SCATTER),
            style("laid", Surface.STONE_ROAD, Blocks.COBBLESTONE, Blocks.STONE_BRICKS, 18, Distribution.EDGE),
            style("old", Surface.STONE_ROAD, Blocks.COBBLESTONE, Blocks.MOSSY_COBBLESTONE, 18, Distribution.EDGE),
            style("old", Surface.STONE_ROAD, Blocks.STONE_BRICKS, Blocks.MOSSY_STONE_BRICKS, 16, Distribution.EDGE),
            style("country", Surface.DIRT_ROAD, Blocks.DIRT_PATH, Blocks.DIRT, 16, Distribution.CLUSTERS),
            new Style("gritty", Surface.DIRT_ROAD, Blocks.DIRT_PATH, List.of(
                    new Accent(Blocks.ANDESITE, 6, Distribution.EDGE),
                    new Accent(Blocks.DIRT, 16, Distribution.CLUSTERS))));

    private static final List<Family> FAMILIES = List.of(
            new Family(Blocks.STONE_BRICKS, List.of(Blocks.STONE_BRICKS, Blocks.SMOOTH_STONE,
                    Blocks.MOSSY_STONE_BRICKS, Blocks.COBBLESTONE, Blocks.ANDESITE)),
            new Family(Blocks.COBBLESTONE, List.of(Blocks.COBBLESTONE, Blocks.MOSSY_COBBLESTONE,
                    Blocks.STONE_BRICKS)),
            new Family(Blocks.STONE, List.of(Blocks.STONE, Blocks.SMOOTH_STONE)),
            new Family(Blocks.DIRT_PATH, List.of(Blocks.DIRT_PATH)));

    private MasonDecoration() {}

    private static Style style(String id, Surface surface, Block main, Block accent, int share,
                               Distribution distribution) {
        return new Style(id, surface, main, List.of(new Accent(accent, share, distribution)));
    }

    public static List<Plan> preview(ServerLevel level, Town town, Surface surface, BlockPos first,
                                     BlockPos second, Direction face, long seed) {
        if (surface == Surface.WALL && !face.getAxis().isHorizontal()) {
            throw new Invalid("face");
        }
        Bounds bounds = new Bounds(first, second);
        if (bounds.volume() > MAX_SCAN) {
            throw new Invalid("size");
        }
        bounds.requireLoaded(level);
        Block anchor = level.getBlockState(first).getBlock();
        List<Family> possible = FAMILIES.stream().filter(family -> family.blocks().contains(anchor)
                && STYLES.stream().anyMatch(style -> style.surface() == surface && style.main() == family.main()))
                .toList();
        if (possible.isEmpty()) {
            throw new Invalid("material");
        }
        var choices = new ArrayList<Plan>();
        for (Family family : possible) {
            Set<Block> allowed = new HashSet<>(family.blocks());
            allowed.removeIf(block -> !eligible(level, town, block));
            List<BlockPos> cells = findSurface(level, town, surface, first, face, bounds, allowed);
            if (cells.size() < 4 || (surface == Surface.DIRT_ROAD && ambiguousDirt(level, bounds, cells))) {
                continue;
            }
            long mainCount = cells.stream().filter(pos -> level.getBlockState(pos).is(family.main())).count();
            // A sparse accent cannot establish the identity of an adjoining surface.
            if (mainCount * 2 <= cells.size()) {
                continue;
            }
            Set<BlockPos> continuations = surface == Surface.WALL ? Set.of()
                    : continuations(level, town, surface, face, bounds, allowed, cells);
            for (Style style : STYLES) {
                if (style.surface() == surface && style.main() == family.main()
                        && style.accents().stream().allMatch(accent -> eligible(level, town, accent.block()))) {
                    Plan plan = distribute(level, style, face, cells, continuations, seed);
                    if (!plan.changes().isEmpty()) {
                        choices.add(plan);
                    }
                }
            }
        }
        if (choices.isEmpty()) {
            throw new Invalid("surface");
        }
        if (choices.stream().map(plan -> plan.style().main()).distinct().count() > 1) {
            throw new Invalid("surface");
        }
        return List.copyOf(choices);
    }

    public static boolean eligible(ServerLevel level, Town town, Block block) {
        if (block == Blocks.DIRT || block == Blocks.DIRT_PATH) {
            return true;
        }
        ItemStack sample = new ItemStack(block);
        var rule = SalvageRecipes.ruleOf(sample);
        if (rule == null || rule.batch() != 1 || rule.amount() != 1) {
            return false;
        }
        if (rule.line() == SalvageRecipes.Line.STONE) {
            var family = MasonMaterials.familyOf(sample);
            if (family == null || !family.usesCommonStone() || !family.isKnown(level, town.id())) {
                return false;
            }
        } else if (rule.line() != SalvageRecipes.Line.SAND) {
            return false;
        }
        ItemStack currency = rule.line().stack(1);
        return level.getRecipeManager().getAllRecipesFor(RecipeType.STONECUTTING).stream().anyMatch(holder -> {
            var recipe = holder.value();
            var output = recipe.getResultItem(level.registryAccess());
            return output.is(sample.getItem()) && output.getCount() == 1
                    && recipe.getIngredients().size() == 1 && recipe.getIngredients().getFirst().test(currency);
        });
    }

    private static List<BlockPos> findSurface(ServerLevel level, Town town, Surface surface, BlockPos first,
                                              Direction face, Bounds bounds, Set<Block> allowed) {
        boolean wall = surface == Surface.WALL;
        var reached = new HashSet<BlockPos>();
        var queue = new ArrayDeque<BlockPos>();
        if (!candidate(level, town, first, surface, face, allowed)) {
            return List.of();
        }
        reached.add(first);
        queue.add(first);
        while (!queue.isEmpty()) {
            BlockPos point = queue.remove();
            if (wall) {
                for (Direction step : Direction.values()) {
                    if (step.getAxis() != face.getAxis()) {
                        visit(level, town, surface, face, bounds, allowed, reached, queue, point.relative(step));
                    }
                }
            } else {
                for (int dz = -1; dz <= 1; dz++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        if ((dx | dz) == 0) {
                            continue;
                        }
                        for (int dy = -1; dy <= 1; dy++) {
                            visit(level, town, surface, face, bounds, allowed, reached, queue,
                                    point.offset(dx, dy, dz));
                        }
                    }
                }
            }
            if (reached.size() > MAX_TARGETS) {
                throw new Invalid("size");
            }
        }
        return reached.stream().sorted(Comparator.comparingInt((BlockPos pos) -> pos.getY())
                .thenComparingInt(BlockPos::getZ).thenComparingInt(BlockPos::getX)).toList();
    }

    private static void visit(ServerLevel level, Town town, Surface surface, Direction face, Bounds bounds,
                              Set<Block> allowed, Set<BlockPos> reached, ArrayDeque<BlockPos> queue,
                              BlockPos point) {
        if (bounds.contains(point) && !reached.contains(point)
                && candidate(level, town, point, surface, face, allowed)) {
            reached.add(point);
            queue.add(point);
        }
    }

    private static boolean candidate(ServerLevel level, Town town, BlockPos pos, Surface surface, Direction face,
                                     Set<Block> allowed) {
        BlockState state = level.getBlockState(pos);
        if (!allowed.contains(state.getBlock()) || !safe(level, town, pos, state, surface, face)) {
            return false;
        }
        if (state.is(Blocks.STONE)) {
            BlockPos behind = pos.relative(face.getOpposite());
            return surface == Surface.WALL && level.hasChunkAt(behind) && level.getBlockState(behind).isAir();
        }
        if (!state.is(Blocks.ANDESITE)) {
            return true;
        }
        // An unbounded vein of raw stone is not evidence of previous decoration.
        int supports = 0;
        for (Direction direction : Direction.values()) {
            if (surface == Surface.WALL ? direction.getAxis() == face.getAxis() : !direction.getAxis().isHorizontal()) {
                continue;
            }
            BlockPos offset = pos.relative(direction);
            if (!level.hasChunkAt(offset)) {
                continue;
            }
            Block neighbor = level.getBlockState(offset).getBlock();
            if (neighbor != Blocks.ANDESITE && allowed.contains(neighbor)) {
                supports++;
            }
        }
        return supports >= 2;
    }

    private static Set<BlockPos> continuations(ServerLevel level, Town town, Surface surface, Direction face,
                                               Bounds bounds, Set<Block> allowed, List<BlockPos> cells) {
        var result = new HashSet<BlockPos>();
        for (BlockPos cell : cells) {
            for (Direction direction : Direction.Plane.HORIZONTAL) {
                for (int rise = -1; rise <= 1; rise++) {
                    BlockPos neighbor = cell.relative(direction).above(rise);
                    if (!bounds.contains(neighbor) && candidate(level, town, neighbor, surface, face, allowed)) {
                        result.add(neighbor);
                    }
                }
            }
        }
        return result;
    }

    private static boolean ambiguousDirt(ServerLevel level, Bounds bounds, List<BlockPos> cells) {
        for (BlockPos pos : cells) {
            for (Direction direction : Direction.Plane.HORIZONTAL) {
                BlockPos neighbor = pos.relative(direction);
                for (int rise = -1; rise <= 1; rise++) {
                    BlockPos next = neighbor.above(rise);
                    if (!bounds.contains(next) || !level.getBlockState(next.above()).isAir()) {
                        continue;
                    }
                    BlockState state = level.getBlockState(next);
                    if (state.is(Blocks.DIRT) || state.is(Blocks.ANDESITE)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    public static boolean safe(ServerLevel level, Town town, BlockPos pos, BlockState expected,
                               Surface surface, Direction face) {
        Direction exposed = surface == Surface.WALL ? face : Direction.UP;
        if (!level.hasChunkAt(pos) || !level.hasChunkAt(pos.relative(exposed)) || !town.contains(pos)
                || TownSaveData.get(level).townAt(level, pos) != town || level.getBlockState(pos) != expected
                || expected.hasBlockEntity() || !expected.getFluidState().isEmpty()) {
            return false;
        }
        if (!expected.is(Blocks.DIRT_PATH) && !expected.isCollisionShapeFullBlock(level, pos)) {
            return false;
        }
        return level.getBlockState(pos.relative(exposed)).isAir();
    }

    private static Plan distribute(ServerLevel level, Style style, Direction face, List<BlockPos> cells,
                                   Set<BlockPos> continuations, long seed) {
        var replacement = new LinkedHashMap<BlockPos, Block>();
        Set<BlockPos> shape = Set.copyOf(cells);
        Map<BlockPos, Integer> edges = style.surface() == Surface.WALL ? Map.of() : edgeDistances(shape, continuations);
        Map<Long, Integer> feet = new HashMap<>();
        for (BlockPos cell : cells) {
            feet.merge(column(cell), cell.getY(), Math::min);
        }
        int total = cells.size();
        for (Accent accent : style.accents()) {
            long salt = seed ^ accent.block().builtInRegistryHolder().key().location().hashCode();
            int count = (total * accent.percent() + 50) / 100;
            cells.stream().filter(pos -> !replacement.containsKey(pos))
                    .map(pos -> new ScoredCell(pos, score(pos, salt, accent.distribution(), edges, feet)))
                    .sorted(Comparator.comparingDouble(ScoredCell::score).reversed())
                    .limit(count).forEach(cell -> replacement.put(cell.pos(), accent.block()));
        }
        var changes = new ArrayList<Change>();
        var originals = new LinkedHashMap<BlockPos, BlockState>();
        for (BlockPos pos : cells) {
            BlockState before = level.getBlockState(pos);
            originals.put(pos, before);
            Block block = replacement.getOrDefault(pos, style.main());
            if (!before.is(block)) {
                int stone = style.surface() == Surface.DIRT_ROAD && block == Blocks.ANDESITE ? 1 : 0;
                changes.add(new Change(pos, before, block.defaultBlockState(), stone));
            }
        }
        return new Plan(style, face, java.util.Collections.unmodifiableMap(originals), List.copyOf(changes));
    }

    private static long column(BlockPos pos) {
        return BlockPos.asLong(pos.getX(), 0, pos.getZ());
    }

    private static Map<BlockPos, Integer> edgeDistances(Set<BlockPos> shape, Set<BlockPos> continuations) {
        Map<Long, List<BlockPos>> columns = new HashMap<>();
        for (BlockPos pos : shape) {
            columns.computeIfAbsent(column(pos), ignored -> new ArrayList<>()).add(pos);
        }
        for (BlockPos pos : continuations) {
            columns.computeIfAbsent(column(pos), ignored -> new ArrayList<>()).add(pos);
        }
        Map<BlockPos, Integer> distances = new HashMap<>();
        var queue = new ArrayDeque<BlockPos>();
        for (BlockPos pos : shape) {
            for (Direction direction : Direction.Plane.HORIZONTAL) {
                if (roadNeighbors(columns, pos, direction).isEmpty()) {
                    distances.put(pos, 0);
                    queue.add(pos);
                    break;
                }
            }
        }
        while (!queue.isEmpty()) {
            BlockPos pos = queue.remove();
            int next = distances.get(pos) + 1;
            for (Direction direction : Direction.Plane.HORIZONTAL) {
                for (BlockPos other : roadNeighbors(columns, pos, direction)) {
                    if (shape.contains(other) && distances.putIfAbsent(other, next) == null) {
                        queue.add(other);
                    }
                }
            }
        }
        return distances;
    }

    private static List<BlockPos> roadNeighbors(Map<Long, List<BlockPos>> columns, BlockPos from, Direction direction) {
        return columns.getOrDefault(column(from.relative(direction)), List.of()).stream()
                .filter(pos -> Math.abs(from.getY() - pos.getY()) <= 1).toList();
    }

    private static double score(BlockPos pos, long seed, Distribution distribution, Map<BlockPos, Integer> edges,
                                Map<Long, Integer> feet) {
        double fine = random(pos.getX(), pos.getY(), pos.getZ(), seed);
        if (distribution == Distribution.SCATTER) {
            return fine;
        }
        double coarse = noise(pos, seed) + fine * .18;
        return switch (distribution) {
            case FOOT -> coarse - Math.min(5, pos.getY() - feet.get(column(pos))) * .14;
            case EDGE -> coarse - Math.min(5, edges.getOrDefault(pos, 5)) * .20;
            default -> coarse;
        };
    }

    private static double noise(BlockPos pos, long seed) {
        int x = Math.floorDiv(pos.getX(), 4);
        int y = Math.floorDiv(pos.getY(), 3);
        int z = Math.floorDiv(pos.getZ(), 4);
        double u = smooth(Math.floorMod(pos.getX(), 4) / 4.0);
        double v = smooth(Math.floorMod(pos.getY(), 3) / 3.0);
        double w = smooth(Math.floorMod(pos.getZ(), 4) / 4.0);
        return Mth.lerp(w, layer(x, y, z, u, v, seed), layer(x, y, z + 1, u, v, seed));
    }

    private static double layer(int x, int y, int z, double u, double v, long seed) {
        return Mth.lerp(v, Mth.lerp(u, random(x, y, z, seed), random(x + 1, y, z, seed)),
                Mth.lerp(u, random(x, y + 1, z, seed), random(x + 1, y + 1, z, seed)));
    }

    private static double smooth(double t) {
        return t * t * (3 - 2 * t);
    }

    private static double random(int x, int y, int z, long seed) {
        long hash = seed ^ (long) x * 0x9E3779B97F4A7C15L ^ (long) y * 0xC2B2AE3D27D4EB4FL
                ^ (long) z * 0x165667B19E3779F9L;
        hash = (hash ^ (hash >>> 30)) * 0xBF58476D1CE4E5B9L;
        hash = (hash ^ (hash >>> 27)) * 0x94D049BB133111EBL;
        return ((hash ^ (hash >>> 31)) >>> 11) * 0x1.0p-53;
    }

    private record Bounds(BlockPos min, BlockPos max) {
        Bounds {
            BlockPos lo = new BlockPos(Math.min(min.getX(), max.getX()), Math.min(min.getY(), max.getY()),
                    Math.min(min.getZ(), max.getZ()));
            max = new BlockPos(Math.max(min.getX(), max.getX()), Math.max(min.getY(), max.getY()),
                    Math.max(min.getZ(), max.getZ()));
            min = lo;
        }

        long volume() {
            return (max.getX() - min.getX() + 1L) * (max.getY() - min.getY() + 1L) * (max.getZ() - min.getZ() + 1L);
        }

        boolean contains(BlockPos pos) {
            return pos.getX() >= min.getX() && pos.getX() <= max.getX()
                    && pos.getY() >= min.getY() && pos.getY() <= max.getY()
                    && pos.getZ() >= min.getZ() && pos.getZ() <= max.getZ();
        }

        void requireLoaded(ServerLevel level) {
            if (level.isOutsideBuildHeight(min) || level.isOutsideBuildHeight(max)) {
                throw new Invalid("size");
            }
            for (int x = (min.getX() - 1) >> 4; x <= (max.getX() + 1) >> 4; x++) {
                for (int z = (min.getZ() - 1) >> 4; z <= (max.getZ() + 1) >> 4; z++) {
                    if (level.getChunkSource().getChunkNow(x, z) == null) {
                        throw new Invalid("unloaded");
                    }
                }
            }
        }
    }
}
