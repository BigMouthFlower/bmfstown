package com.bmf.bmfstown.town;

import net.minecraft.core.BlockPos;
import java.util.*;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;

/** Observed walkable floor geometry, not a building registry or a navigation permission.
 * Pure analysis of an immutable survey publication: no level, tickets, block reads or pathfinder. */
public final class PerceptionSpaceGraph {
    private PerceptionSpaceGraph() {}
    public enum Kind { SPACE, NARROW_SPACE, CONNECTOR }
    public enum Contact { PASSAGE, STEP }
    public record Room(int id,int levelY,List<BlockPos> cells,Kind kind) {
        public Room { cells=List.copyOf(cells); }
    }
    /** Canonical endpoints and one witnessed transition. Width counts contacting cell pairs, not doorway metres. */
    public record Link(int from,int to,Contact kind,List<BlockPos> path,int width) {
        public Link { path=List.copyOf(path); }
    }
    /** Vertically consecutive surveyed surfaces in the same columns. This is NOT a reachability edge. */
    public record Stack(int lower,int upper,int overlappingColumns) {}
    public record Snapshot(List<Room> rooms,List<Link> links,List<Stack> stacks,Map<BlockPos,Integer> owners) {
        public Snapshot { rooms=List.copyOf(rooms); links=List.copyOf(links); stacks=List.copyOf(stacks); owners=owners instanceof FloorOwners ? owners : Map.copyOf(owners); }
        public Room roomAt(BlockPos floor) { Integer i=owners.get(floor);return i==null?null:rooms.get(i); }
    }

    /** Query immutable publication by packed coordinate. In particular, do not index BlockPos by
     * Vec3i.hashCode: thousands of legitimate positions can share that 32-bit polynomial hash. */
    private static final class FloorOwners extends AbstractMap<BlockPos,Integer> {
        private final BlockPos[] positions; private final int[] ranks; private final Long2IntOpenHashMap index;
        FloorOwners(BlockPos[] positions,int[] ranks,Long2IntOpenHashMap index){this.positions=positions;this.ranks=ranks;this.index=index;}
        @Override public Integer get(Object key){
            if(!(key instanceof BlockPos p))return null;int i=index.get(p.asLong());
            return i>=0 && positions[i].equals(p)?ranks[i]:null;
        }
        @Override public boolean containsKey(Object key){return get(key)!=null;}
        @Override public int size(){return positions.length;}
        @Override public Set<Map.Entry<BlockPos,Integer>> entrySet(){return new AbstractSet<>() {
            @Override public int size(){return positions.length;}
            @Override public Iterator<Map.Entry<BlockPos,Integer>> iterator(){return new Iterator<>() {
                private int at;
                public boolean hasNext(){return at<positions.length;}
                public Map.Entry<BlockPos,Integer> next(){if(!hasNext())throw new NoSuchElementException();int i=at++;return Map.entry(positions[i],ranks[i]);}
            };}
        };}
    }

    private static final Comparator<BlockPos> ORDER=Comparator.<BlockPos>comparingInt(BlockPos::getY)
            .thenComparingInt(BlockPos::getZ).thenComparingInt(BlockPos::getX);
    private static final int[] DX={0,1,0,-1},DZ={-1,0,1,0};
    private static final class Patch {
        final IntArrayList cells=new IntArrayList(); final Kind kind; int first;
        Patch(Kind kind,int first){this.kind=kind;this.first=first;}
    }
    /** Local index into the immutable publication, not a world lookup. Y is limited by the
     * Minecraft world-height encoding of valid BlockPos; lookups never walk the area between samples. */
    private static final class Grid {
        final BlockPos[] pos; final int[] roof,neighbors,active,core,mark,label; int generation;
        final Long2IntOpenHashMap index;
        Grid(Collection<BuildingPerception.SurfaceCell> observed){
            var height=new Long2IntOpenHashMap(observed.size());height.defaultReturnValue(Integer.MAX_VALUE);
            var floors=new ArrayList<BlockPos>(observed.size());
            for(var s:observed){var f=s.floor();var r=s.roof();
                if(f.getX()!=r.getX()||f.getZ()!=r.getZ()||(long)r.getY()-f.getY()<3)continue;
                long k=f.asLong();int old=height.get(k);
                if(old==Integer.MAX_VALUE)floors.add(f.immutable());if(r.getY()<old)height.put(k,r.getY());
            }
            pos=floors.toArray(BlockPos[]::new);Arrays.sort(pos,ORDER);int n=pos.length;
            roof=new int[n];neighbors=new int[Math.multiplyExact(n,4)];
            active=new int[n];core=new int[n];mark=new int[n];label=new int[n];index=new Long2IntOpenHashMap(n);index.defaultReturnValue(-1);
            for(int i=0;i<n;i++){long k=pos[i].asLong();index.put(k,i);roof[i]=height.get(k);}
            for(int i=0;i<n;i++){var p=pos[i];for(int d=0;d<4;d++)neighbors[i*4+d]=at(p,DX[d],0,DZ[d]);}
        }
        int at(BlockPos p,int dx,int dy,int dz){return index.get(BlockPos.asLong(p.getX()+dx,p.getY()+dy,p.getZ()+dz));}
        List<Patch> partition(IntArrayList subset,int radius){
            int epoch=++generation,size=subset.size(),w=radius*2+1;int[] ids=subset.elements(),square=new int[w*w];
            for(int a=0;a<size;a++)active[ids[a]]=epoch;
            for(int a=0;a<size;a++){
                int cell=ids[a],n=0;var p=pos[cell];
                scan:for(int x=-radius;x<=radius;x++)for(int z=-radius;z<=radius;z++){
                    int j=at(p,x,0,z);if(j<0||active[j]!=epoch)break scan;square[n++]=j;
                }
                if(n==square.length)for(int j:square)core[j]=epoch;
            }
            var out=new ArrayList<Patch>();
            for(int a=0;a<size;a++){
                int i=ids[a];if(core[i]!=epoch||mark[i]==epoch)continue;
                var patch=new Patch(Kind.SPACE,i);int owner=out.size();out.add(patch);
                patch.cells.add(i);mark[i]=epoch;
                for(int b=0;b<patch.cells.size();b++){
                    int j=patch.cells.getInt(b);label[j]=owner;
                    for(int d=0;d<4;d++){int k=neighbors[j*4+d];if(k>=0&&core[k]==epoch&&mark[k]!=epoch){mark[k]=epoch;patch.cells.add(k);}}
                }
            }
            for(int a=0;a<size;a++){
                int i=ids[a];if(mark[i]==epoch)continue;
                var residual=new IntArrayList();residual.add(i);mark[i]=epoch;int touch=-1;
                for(int b=0;b<residual.size();b++){
                    int j=residual.getInt(b);for(int d=0;d<4;d++){
                        int k=neighbors[j*4+d];if(k<0||active[k]!=epoch)continue;
                        if(core[k]==epoch){if(touch==-1)touch=label[k];else if(touch!=label[k])touch=-2;}
                        else if(mark[k]!=epoch){residual.add(k);mark[k]=epoch;}
                    }
                }
                Patch patch;
                if(touch>=0)patch=out.get(touch);else{patch=new Patch(touch==-1?Kind.NARROW_SPACE:Kind.CONNECTOR,i);out.add(patch);}
                patch.cells.addAll(residual);
            }
            return out;
        }
    }
    private record Key(int a,int b,Contact kind) implements Comparable<Key> {
        public int compareTo(Key k){int c=Integer.compare(a,k.a);if(c!=0)return c;c=Integer.compare(b,k.b);return c!=0?c:kind.compareTo(k.kind);}
    }
    private record Pair(int a,int b) implements Comparable<Pair> {
        public int compareTo(Pair p){int c=Integer.compare(a,p.a);return c!=0?c:Integer.compare(b,p.b);}
    }
    private static final class Contacts {final int a,b;int count;Contacts(int a,int b){this.a=a;this.b=b;}}

    /** Open each floor with 3x3 and, where two distinct thick cores can fit, 5x5 squares.
     * Narrow residuals only split a room when contacting multiple such cores. */
    public static Snapshot analyze(Collection<BuildingPerception.SurfaceCell> observed){
        var g=new Grid(observed);int n=g.pos.length;var all=new IntArrayList(n);for(int i=0;i<n;i++)all.add(i);
        List<Patch> base=g.partition(all,1),patches=new ArrayList<>();
        for(var p:base){
            if(p.kind==Kind.SPACE&&p.cells.size()>=51){
                var split=g.partition(p.cells,2);
                if(split.stream().anyMatch(q->q.kind==Kind.CONNECTOR)){patches.addAll(split);continue;}
            }
            patches.add(p);
        }
        for(var p:patches){var ids=p.cells.elements();int min=ids[0];for(int j=1;j<p.cells.size();j++)min=Math.min(min,ids[j]);p.first=min;}
        patches.sort(Comparator.comparingInt(p->p.first));
        int[] owners=g.label;List<List<BlockPos>> buckets=new ArrayList<>(patches.size());
        for(int i=0;i<patches.size();i++){var p=patches.get(i);buckets.add(new ArrayList<>(p.cells.size()));
            for(int b=0;b<p.cells.size();b++)owners[p.cells.getInt(b)]=i;}
        for(int i=0;i<n;i++)buckets.get(owners[i]).add(g.pos[i]);
        List<Room> rooms=new ArrayList<>(patches.size());
        for(int i=0;i<patches.size();i++){var p=patches.get(i);rooms.add(new Room(i,g.pos[p.first].getY(),buckets.get(i),p.kind));}
        var contact=new TreeMap<Key,Contacts>();
        for(int i=0;i<n;i++){
            var p=g.pos[i];int a=owners[i];for(int d=1;d<=2;d++)for(int dy=-1;dy<=1;dy++){
                int k=dy==0?g.neighbors[i*4+d]:g.at(p,DX[d],dy,DZ[d]);
                if(k<0||a==owners[k]||(long)Math.min(g.roof[i],g.roof[k])-Math.max(p.getY(),g.pos[k].getY())<3)continue;
                int b=owners[k];var key=new Key(Math.min(a,b),Math.max(a,b),dy==0?Contact.PASSAGE:Contact.STEP);
                var c=contact.get(key);if(c==null){c=new Contacts(a<b?i:k,a<b?k:i);contact.put(key,c);}c.count++;
            }
        }
        var links=new ArrayList<Link>();contact.forEach((k,c)->links.add(new Link(k.a,k.b,k.kind,List.of(g.pos[c.a],g.pos[c.b]),c.count)));
        var top=new Long2IntOpenHashMap(n);top.defaultReturnValue(-1);var layered=new TreeMap<Pair,Integer>();
        for(int i=0;i<n;i++){var p=g.pos[i];int current=owners[i],lower=top.put(((long)p.getX()<<32)^(p.getZ()&0xffffffffL),current);
            if(lower>=0&&lower!=current)layered.merge(new Pair(lower,current),1,Integer::sum);}
        var stacks=new ArrayList<Stack>();layered.forEach((k,v)->stacks.add(new Stack(k.a,k.b,v)));
        return new Snapshot(rooms,links,stacks,new FloorOwners(g.pos,owners,g.index));
    }
}
