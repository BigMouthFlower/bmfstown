package com.bmf.bmfstown.town;

import java.nio.charset.StandardCharsets;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

/** Loaded-only, town-owned survey of covered, traversable rooms. Mutable cursors never leave the server thread. */
final class PerceptionRoomSurvey {
    // Throughput, not spatial cutoffs: large rooms and basement depths use subsequent slices.
    static final int VOXELS_PER_STEP = 1024, TOPOLOGY_STEPS = 256;
    static final Direction[] DIR = {Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST};
    record Span(BlockPos floor, BlockPos roof, int walls, boolean crafted, int sightWalls, boolean indoorCue) {}
    private static final int LOCAL_RAY = 6; // a local enclosure descriptor, not a building-size limit
    record Result(List<BuildingPerception.SurfaceCell> cells, Map<UUID,BlockPos> anchors,
                  Map<UUID,List<BuildingPerception.SurfaceCell>> groups, Map<Long,Set<UUID>> chunks,
                  Map<UUID,BuildingPerception.SpaceFeature> features) {
        static final Result EMPTY = new Result(List.of(),Map.of(),Map.of(),Map.of(),Map.of());
        Result without(long key) {
            Set<UUID> invalid=chunks.get(key);
            if (invalid==null || Collections.disjoint(invalid,groups.keySet())) return this;
            var retained=new LinkedHashMap<>(groups); var keptAnchors=new LinkedHashMap<>(anchors);
            var keptFeatures=new LinkedHashMap<>(features);
            invalid.forEach(id -> {retained.remove(id); keptAnchors.remove(id); keptFeatures.remove(id);});
            return new Result(new Cells(retained.values()),Collections.unmodifiableMap(keptAnchors),
                    Collections.unmodifiableMap(retained),chunks,Collections.unmodifiableMap(keptFeatures));
        }
    }
    // Immutable segmented random-access list. Removing one invalidated room never copies the town's other floor cells.
    static final class Cells extends AbstractList<BuildingPerception.SurfaceCell> implements RandomAccess {
        final List<List<BuildingPerception.SurfaceCell>> parts;
        final int[] ends;
        Cells(Collection<List<BuildingPerception.SurfaceCell>> rooms) {
            parts=List.copyOf(rooms); ends=new int[parts.size()]; int end=0;
            for (int i=0;i<ends.length;i++) ends[i]=end+=parts.get(i).size();
        }
        public int size() { return ends.length==0?0:ends[ends.length-1]; }
        public BuildingPerception.SurfaceCell get(int i) {
            Objects.checkIndex(i,size()); int part=Arrays.binarySearch(ends,i+1);
            if (part<0) part=-part-1;
            return parts.get(part).get(i-(part==0?0:ends[part-1]));
        }
    }
    private final Map<Long,Map<BlockPos,Span>> tiles = new HashMap<>();
    private final LinkedHashSet<Long> rotation = new LinkedHashSet<>();
    private final LinkedHashSet<Long> pending = new LinkedHashSet<>();
    private Scan scan;
    private Topology graph;
    private boolean dirty;
    private int completedSince;
    private long nextPeriodic;
    private Result published = Result.EMPTY;
    // Historical representatives are identity hints, not proof of a room.
    private final Map<BlockPos,UUID> identityHints=new HashMap<>();
    void hint(BlockPos p,UUID id) { identityHints.putIfAbsent(p,id); }
    Result result() { return published; }
    boolean busy() { return dirty || scan != null || graph != null || !pending.isEmpty(); }
    void reset() {
        tiles.clear(); pending.clear(); rotation.clear(); scan=null; graph=null; dirty=false; completedSince=0; nextPeriodic=0; published=Result.EMPTY;
    }
    boolean due(long now) { return !rotation.isEmpty() && now>=nextPeriodic; }
    void periodic(long now) {
        // Revisit one clean loaded tile to catch command/physics edits without a placement event.
        if (due(now) && pending.isEmpty() && scan==null && graph==null) {
            nextPeriodic=now+200;
            long key=rotation.removeFirst(); rotation.add(key); pending.add(key);
        }
    }
    void enqueue(long key) {
        if (!tiles.containsKey(key) && (scan==null || scan.key!=key)) pending.add(key);
    }
    void invalidate(long key, boolean requeue) {
        boolean affected = tiles.containsKey(key) && !tiles.get(key).isEmpty();
        if (tiles.remove(key)!=null || scan!=null && scan.key==key) {
            if (scan!=null && scan.key==key) scan=null;
            graph=null; dirty=true;
            if (affected) published=published.without(key); // retire affected rooms only; don't blink the whole town
        }
        if (requeue) pending.add(key); else { pending.remove(key); rotation.remove(key); }
    }
    void touch(BlockPos p) {
        long key=ChunkPos.asLong(p);
        invalidate(key,true);
        for (Direction d:DIR) {
            long edge=ChunkPos.asLong(p.relative(d,LOCAL_RAY));
            if (edge!=key && (tiles.containsKey(edge) || scan!=null && scan.key==edge)) invalidate(edge,true);
        }
    }
    void edgeChanged(ChunkPos c) {
        for (Direction d:DIR) {
            long k=ChunkPos.asLong(c.x+d.getStepX(),c.z+d.getStepZ());
            if (tiles.containsKey(k) || scan!=null && scan.key==k) invalidate(k,true);
        }
    }
    // Returns a newly published result; expensive graph operations run as resumable work too.
    Result tick(ServerLevel level,Town town) {
        if (graph!=null) {
            if (!graph.step(TOPOLOGY_STEPS)) return null;
            published=graph.result();
            graph=null; dirty=false; completedSince=0;
            return published;
        }
        if (dirty && (completedSince>=8 || scan==null && pending.isEmpty())) {
            graph=new Topology(town.id(),tiles,identityHints); return null;
        }
        if (scan==null) {
            if (pending.isEmpty()) return null;
            long k=pending.removeFirst(); ChunkPos cp=new ChunkPos(k);
            LevelChunk chunk=level.getChunkSource().getChunkNow(cp.x,cp.z);
            if (chunk!=null) scan=new Scan(k,level,town,cp);
        }
        if (scan==null) return null;
        LevelChunk chunk=level.getChunkSource().getChunkNow(scan.cp.x,scan.cp.z);
        if (chunk==null) { scan=null; return null; }
        if (scan.step(level,town,chunk,VOXELS_PER_STEP)) {
            var old=tiles.get(scan.key);
            if (!scan.sample.equals(old)) {
                tiles.put(scan.key,scan.sample); dirty=true; completedSince++;
            }
            rotation.add(scan.key); scan=null;
        }
        return null;
    }
    static boolean barrier(BlockState b) {
        return b.getFluidState().isEmpty() && !b.isAir() && !b.is(BlockTags.LEAVES)
                && !b.getCollisionShape(EmptyBlockGetter.INSTANCE,BlockPos.ZERO).isEmpty();
    }
    static boolean crafted(BlockState b) {
        return b.is(BlockTags.PLANKS) || b.is(BlockTags.STAIRS) || b.is(BlockTags.SLABS);
    }
    private static final class Scan {
        final long key; final ChunkPos cp;
        final Map<BlockPos,Span> sample=new HashMap<>();
        final int lo,hi;
        int col, y, top, floorY; boolean floor, floorCraft;
        Scan(long k,ServerLevel level,Town town,ChunkPos cp) {
            key=k; this.cp=cp;
            int a=town.min().getY(),b=town.max().getY();
            for (var z:town.townBlocks()) {
                if (z.min().getX()<=cp.getMaxBlockX() && z.max().getX()>=cp.getMinBlockX()
                        && z.min().getZ()<=cp.getMaxBlockZ() && z.max().getZ()>=cp.getMinBlockZ()) {
                    a=Math.min(a,z.min().getY()); b=Math.max(b,z.max().getY());
                }
            }
            lo=Math.max(level.getMinBuildHeight(),a); hi=Math.min(level.getMaxBuildHeight()-1,b); y=lo;
        }
        boolean step(ServerLevel level,Town town,LevelChunk c,int budget) {
            while (col<256 && budget-->0) {
                int lx=col&15,lz=col>>4;
                if (y==lo) top=Math.min(hi,c.getHeight(Heightmap.Types.WORLD_SURFACE,lx,lz)+1);
                if (y>top) { col++; y=lo; floor=false; continue; }
                var p=new BlockPos(cp.getMinBlockX()+lx,y,cp.getMinBlockZ()+lz);
                var s=c.getBlockState(p);
                if (!town.contains(p) || !s.getFluidState().isEmpty() || s.is(BlockTags.LEAVES)) floor=false;
                else if (barrier(s)) {
                    if (floor && y-floorY>=3) {
                        var f=new BlockPos(p.getX(),floorY,p.getZ());
                        int mask=0, sightWalls=0; boolean cue=false, joinery=floorCraft||crafted(s);
                        for (int i=0;i<4;i++) for (int dist=1;dist<=LOCAL_RAY;dist++) {
                            var low=f.relative(DIR[i],dist).above();
                            if (!town.contains(low)) break;
                            var neighbor=level.getChunkSource().getChunkNow(low.getX()>>4,low.getZ()>>4);
                            if (neighbor==null) break;
                            var a=neighbor.getBlockState(low); var b=neighbor.getBlockState(low.above());
                            budget-=2;
                            cue|=a.is(BlockTags.BEDS) || a.getBlock() instanceof net.minecraft.world.level.block.ChestBlock
                                    || a.getBlock() instanceof net.minecraft.world.level.block.CraftingTableBlock
                                    || b.is(BlockTags.IMPERMEABLE) || b.getBlock() instanceof net.minecraft.world.level.block.IronBarsBlock;
                            joinery|=crafted(a)||crafted(b);
                            if (barrier(b)) {
                                sightWalls|=1<<i;
                                if (dist==1 && barrier(a)) mask|=1<<i;
                                break;
                            }
                        }
                        sample.put(f,new Span(f,p,mask,joinery,sightWalls,cue));
                    }
                    floor=s.isFaceSturdy(EmptyBlockGetter.INSTANCE,p,Direction.UP); floorY=y; floorCraft=crafted(s);
                }
                y++;
            }
            return col==256;
        }
    }
    static final class Topology {
        final UUID town;
        final Map<Long,Map<BlockPos,Span>> tiles;
        final Iterator<Map<BlockPos,Span>> tileIterator;
        Iterator<Span> seedIterator=Collections.emptyIterator();
        final Set<BlockPos> seen=new HashSet<>();
        final ArrayDeque<Span> frontier=new ArrayDeque<>();
        final ArrayList<Span> region=new ArrayList<>();
        List<BuildingPerception.SurfaceCell> emitting;
        final Map<UUID,List<BuildingPerception.SurfaceCell>> groups=new LinkedHashMap<>();
        final Map<Long,Set<UUID>> chunks=new HashMap<>();
        final Map<UUID,BuildingPerception.SpaceFeature> features=new HashMap<>();
        final Map<BlockPos,UUID> hints; UUID retainedId; BlockPos retainedPos;
        int minX,minZ,maxX,maxZ,highRoof; final Set<BlockPos> supports=new HashSet<>();
        final Map<UUID,BlockPos> anchors=new LinkedHashMap<>();
        BlockPos minimum;
        int perimeter,walls,wallSides,runs,planar,designed,rayInside,raySides,indoor,emit=-1;
        UUID id;
        Topology(UUID town, Map<Long,Map<BlockPos,Span>> tiles) {
            this(town,tiles,new HashMap<>());
        }
        Topology(UUID town, Map<Long,Map<BlockPos,Span>> tiles,Map<BlockPos,UUID> hints) {
            this.town=town; this.tiles=tiles; this.hints=hints; tileIterator=tiles.values().iterator();
        }
        Span at(BlockPos p) {
            var m=tiles.get(ChunkPos.asLong(p));
            return m==null?null:m.get(p);
        }
        boolean step(int budget) {
            while (budget-->0) {
                if (emit>=0) {
                    if (emit==region.size()) { reset(); continue; }
                    Span s=region.get(emit++); emitting.add(new BuildingPerception.SurfaceCell(id,s.floor,s.roof));
                    chunks.computeIfAbsent(ChunkPos.asLong(s.floor),k->new HashSet<>()).add(id); continue;
                }
                if (!frontier.isEmpty()) {
                    Span s=frontier.removeFirst(); var p=s.floor; region.add(s);
                    if (minimum==null) { minX=maxX=p.getX(); minZ=maxZ=p.getZ(); highRoof=s.roof.getY(); }
                    minX=Math.min(minX,p.getX()); minZ=Math.min(minZ,p.getZ());
                    maxX=Math.max(maxX,p.getX()); maxZ=Math.max(maxZ,p.getZ());
                    highRoof=Math.max(highRoof,s.roof.getY());
                    if (minimum==null || p.compareTo(minimum)<0) minimum=p;
                    UUID old=hints.get(p);
                    if (old!=null && !anchors.containsKey(old) && (retainedPos==null || p.compareTo(retainedPos)<0)) {
                        retainedPos=p;retainedId=old;
                    }
                    if (s.crafted) designed++;
                    if (s.indoorCue) indoor++;
                    if (Integer.bitCount(s.sightWalls)>=3) { rayInside++; raySides|=s.sightWalls; }
                    for (int i=0;i<4;i++) {
                        var d=DIR[i]; var n=at(p.relative(d));
                        if (n!=null) {
                            if (s.roof.getY()==n.roof.getY()) planar++;
                            if (seen.add(n.floor)) frontier.addLast(n);
                        } else {
                            perimeter++;
                            if ((s.walls&(1<<i))!=0) {
                                walls++; wallSides|=1<<i; supports.add(p.relative(d));
                                Span along=at(p.relative(i<2?Direction.EAST:Direction.SOUTH));
                                if (along!=null && (along.walls&(1<<i))!=0) runs|=1<<i;
                            }
                        }
                    }
                    continue;
                }
                if (!region.isEmpty()) {
                    // Orthogonal evidence, not material whitelist or axis-aligned bounding rectangle.
                    boolean turns=(runs&3)!=0 && (runs&12)!=0;
                    boolean enclosed=walls*5L>=perimeter*3L && Integer.bitCount(wallSides)>=3 && turns;
                    boolean regularCover=planar>=region.size() || designed*2L>=region.size();
                    boolean pavilion=!enclosed && region.size()>=5 && maxX-minX>=2 && maxZ-minZ>=2
                            && supports.contains(new BlockPos(minX,minimum.getY(),minZ))
                            && supports.contains(new BlockPos(minX,minimum.getY(),maxZ))
                            && supports.contains(new BlockPos(maxX,minimum.getY(),minZ))
                            && supports.contains(new BlockPos(maxX,minimum.getY(),maxZ));
                    // Furniture and glass fragment walkable floor in compact houses. Observe the surrounding
                    // shell beyond them; a bed or a worked block alone is never sufficient.
                    boolean furnished = region.size()>=2 && indoor>0 && rayInside>=2 && rayInside*2L>=region.size();
                    boolean craftedShell = region.size()>=3 && designed*2L>=region.size() && rayInside>=3
                            && rayInside*3L>=region.size()*2L && Integer.bitCount(raySides)>=3;
                    if (region.size()>=4 && (enclosed || pavilion) && regularCover || furnished || craftedShell) {
                        id=retainedId!=null?retainedId:UUID.nameUUIDFromBytes((town+":"+minimum.asLong()).getBytes(StandardCharsets.UTF_8));
                        BlockPos representative=retainedPos!=null?retainedPos:minimum;
                        anchors.put(id,representative);
                        features.put(id,new BuildingPerception.SpaceFeature(pavilion && !enclosed?"pavilion":"room",region.size(),perimeter,walls,
                                runs,minimum.getY(),highRoof,minX,maxX,minZ,maxZ));
                        emitting=new ArrayList<>(region.size()); groups.put(id,Collections.unmodifiableList(emitting)); emit=0;
                    } else reset();
                    continue;
                }
                if (!seedIterator.hasNext()) {
                    if (!tileIterator.hasNext()) return true;
                    seedIterator=tileIterator.next().values().iterator(); continue;
                }
                Span seed=seedIterator.next();
                if (seen.add(seed.floor)) frontier.add(seed);
            }
            return false;
        }
        private void reset() {
            region.clear(); supports.clear(); retainedId=null; retainedPos=null; minimum=null; perimeter=walls=wallSides=runs=planar=designed=rayInside=raySides=indoor=0; emit=-1;
        }
        Result result() {
            return new Result(new Cells(groups.values()),Collections.unmodifiableMap(anchors),
                    Collections.unmodifiableMap(groups),Collections.unmodifiableMap(chunks),Collections.unmodifiableMap(features));
        }
    }
}
