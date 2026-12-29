package com.bmf.bmfstown.town;

import net.minecraft.core.BlockPos;

import java.util.*;

/** Objective measurements on a supplied survey. Does not acquire chunks or consult world objects. */
public final class PerceptionAppearance {
    private PerceptionAppearance() {}

    public record Material(String id, int rgb) {
        /** -1 represents absent map colour; zero is a real (black) sample. */
        public Material {
            if (id == null || id.isBlank() || rgb < -1 || rgb > 0xffffff)
                throw new IllegalArgumentException("Expected a block ID and optional RGB");
        }
    }

    public enum Facing { NORTH, EAST, SOUTH, WEST }

    /** At a sampled transverse coordinate: nearest column and its roof, plus full projected vertical extent. */
    public record ProfileBin(int coordinate, int frontDepth, int frontRoofY, int bottomY, int topY) {}
    /** layers counts distinct sampled floor elevations, not architectural stories. height includes surfaces. */
    public record Shape(int footprint, int layers, long perimeter, long height, long roofRelief,
                        double mirrorX, double mirrorZ, Map<Facing,List<ProfileBin>> profiles) {}
    /** possible counts UNIQUE measured floor and first-ceiling block positions. Neither walls nor air are inferred. */
    public record Palette(int known, int possible, Map<String,Integer> materials, Map<Integer,Integer> colors) {}
    public record Change(int comparable, int different, int lostObservation, int newObservation) {}
    private record XZ(int x,int z) {}
    private record Column(int low,int high) {}

    private static boolean valid(BuildingPerception.SurfaceCell cell) {
        if (cell == null || cell.floor() == null || cell.roof() == null) return false;
        var a=cell.floor(); var b=cell.roof();
        return a.getX()==b.getX() && a.getZ()==b.getZ() && a.getY()<=b.getY();
    }

    public static Shape analyze(Collection<BuildingPerception.SurfaceCell> cells) {
        Map<XZ,Column> columns=new HashMap<>(); Set<Integer> levels=new HashSet<>();
        int minX=Integer.MAX_VALUE, maxX=Integer.MIN_VALUE, minZ=minX, maxZ=maxX;
        int low=minX, minRoof=minX, high=maxX;
        for (var c : cells) {
            if (!valid(c)) continue;
            int x=c.floor().getX(),z=c.floor().getZ(),y=c.floor().getY(),r=c.roof().getY();
            levels.add(y);
            columns.merge(new XZ(x,z), new Column(y,r), (a,b)->new Column(Math.min(a.low,b.low),Math.max(a.high,b.high)));
            minX=Math.min(minX,x); maxX=Math.max(maxX,x); minZ=Math.min(minZ,z); maxZ=Math.max(maxZ,z);
            low=Math.min(low,y); high=Math.max(high,r);
        }
        EnumMap<Facing,List<ProfileBin>> views=new EnumMap<>(Facing.class);
        if (columns.isEmpty()) {
            for (var f : Facing.values()) views.put(f,List.of());
            return new Shape(0,0,0,0,0,0,0,Map.copyOf(views));
        }
        long perimeter=0, matchX=0, matchZ=0;
        EnumMap<Facing,TreeMap<Integer,ProfileBin>> tmp=new EnumMap<>(Facing.class);
        for (var f : Facing.values()) tmp.put(f,new TreeMap<>());
        for (var entry : columns.entrySet()) {
            var p=entry.getKey(); var col=entry.getValue(); minRoof=Math.min(minRoof,col.high);
            // World coordinates are constrained to Minecraft's horizontal world bounds.
            if (!columns.containsKey(new XZ(p.x-1,p.z))) perimeter++;
            if (!columns.containsKey(new XZ(p.x+1,p.z))) perimeter++;
            if (!columns.containsKey(new XZ(p.x,p.z-1))) perimeter++;
            if (!columns.containsKey(new XZ(p.x,p.z+1))) perimeter++;
            if (columns.containsKey(new XZ((int)((long)minX+maxX-p.x),p.z))) matchX++;
            if (columns.containsKey(new XZ(p.x,(int)((long)minZ+maxZ-p.z)))) matchZ++;
            for (var f : Facing.values()) {
                boolean alongZ=f==Facing.NORTH || f==Facing.SOUTH;
                int u=alongZ?p.x:p.z, d=alongZ?p.z:p.x;
                var bins=tmp.get(f); var old=bins.get(u);
                boolean nearer=old==null || ((f==Facing.NORTH || f==Facing.WEST) ? d<old.frontDepth : d>old.frontDepth);
                bins.put(u,new ProfileBin(u,nearer?d:old.frontDepth,nearer?col.high:old.frontRoofY,
                        old==null?col.low:Math.min(old.bottomY,col.low),old==null?col.high:Math.max(old.topY,col.high)));
            }
        }
        for (var f : Facing.values()) views.put(f,List.copyOf(tmp.get(f).values()));
        long n=columns.size();
        return new Shape(columns.size(),levels.size(),perimeter,(long)high-low+1,(long)high-minRoof,
                matchX/(double)(2*n-matchX),matchZ/(double)(2*n-matchZ),Collections.unmodifiableMap(views));
    }

    public static Palette palette(Collection<BuildingPerception.SurfaceCell> cells, Map<BlockPos,Material> samples) {
        Set<BlockPos> pos=new HashSet<>();
        for (var c : cells) if (valid(c)) { pos.add(c.floor().immutable()); pos.add(c.roof().immutable()); }
        TreeMap<String,Integer> ids=new TreeMap<>(); TreeMap<Integer,Integer> colors=new TreeMap<>(); int known=0;
        for (var p : pos) {
            Material m=samples==null?null:samples.get(p); if (m==null) continue;
            known++; ids.merge(m.id,1,Integer::sum);
            if (m.rgb>=0) colors.merge(m.rgb,1,Integer::sum);
        }
        return new Palette(known,pos.size(),Collections.unmodifiableMap(ids),Collections.unmodifiableMap(colors));
    }

    /** Compares observed block identities on matching positions only; a missing observation is not demolition. */
    public static Change compare(Map<BlockPos,Material> before, Map<BlockPos,Material> after) {
        int common=0,diff=0,lost=0,added=0;
        for (var e : before.entrySet()) {
            if (e.getValue()==null) continue;
            Material b=after.get(e.getKey()); if (b==null) { lost++; continue; }
            common++; if (!e.getValue().id.equals(b.id)) diff++;
        }
        for (var e : after.entrySet()) if (e.getValue()!=null && before.get(e.getKey())==null) added++;
        return new Change(common,diff,lost,added);
    }

    /** Counts slope of adjacent top observations in a positive axis direction, at one floor elevation. */
    public record Steps(int pairs,int flat,int rise,int fall,long maxStep,long sumAbs) {}
    public record Relief(Steps east,Steps south,int ambiguous) {}
    /** new/lost refer to observations, not assertions of construction or demolition. */
    public record GeometryChange(int comparable,int unchanged,int raised,int lowered,
                                 int newlyObserved,int noLongerObserved,int ambiguous) {}

    private record Surfaces(Map<BlockPos,Integer> roof,Set<BlockPos> conflicts) {}

    private static Surfaces measurements(Collection<BuildingPerception.SurfaceCell> cells) {
        Map<BlockPos,Integer> roof=new HashMap<>(); Set<BlockPos> conflicts=new HashSet<>();
        for (var c : cells) if (valid(c)) {
            var floor=c.floor().immutable();
            if (conflicts.contains(floor)) continue;
            int y=c.roof().getY();
            var previous=roof.putIfAbsent(floor,y);
            if (previous!=null && previous!=y) {
                conflicts.add(floor);
                roof.remove(floor);
            }
        }
        return new Surfaces(roof,conflicts);
    }

    private static final class Adjacent {
        int pairs,flat,rise,fall; long max,sum;
        void add(int current, Integer next) {
            if (next==null) return;
            long difference=(long)next-current; pairs++;
            if (difference==0) flat++; else if (difference>0) rise++; else fall++;
            long abs=Math.abs(difference); sum+=abs; max=Math.max(max,abs);
        }
        Steps result(){ return new Steps(pairs,flat,rise,fall,max,sum); }
    }

    public static Relief relief(Collection<BuildingPerception.SurfaceCell> cells) {
        var s=measurements(cells); var east=new Adjacent(); var south=new Adjacent();
        for (var entry : s.roof.entrySet()) {
            var p=entry.getKey();
            east.add(entry.getValue(),s.roof.get(new BlockPos(p.getX()+1,p.getY(),p.getZ())));
            south.add(entry.getValue(),s.roof.get(new BlockPos(p.getX(),p.getY(),p.getZ()+1)));
        }
        return new Relief(east.result(),south.result(),s.conflicts.size());
    }

    public static GeometryChange compareGeometry(Collection<BuildingPerception.SurfaceCell> before,
                                                 Collection<BuildingPerception.SurfaceCell> after) {
        var a=measurements(before); var b=measurements(after);
        Set<BlockPos> unknown=new HashSet<>(a.conflicts); unknown.addAll(b.conflicts);
        int unchanged=0, raised=0, lowered=0, newlyObserved=0, lost=0;
        for (var entry : a.roof.entrySet()) {
            var pos=entry.getKey(); if (unknown.contains(pos)) continue;
            var next=b.roof.get(pos);
            if (next==null) lost++;
            else if (next.intValue()==entry.getValue().intValue()) unchanged++;
            else if (next>entry.getValue()) raised++;
            else lowered++;
        }
        for (var pos : b.roof.keySet()) if (!unknown.contains(pos) && !a.roof.containsKey(pos)) newlyObserved++;
        return new GeometryChange(unchanged+raised+lowered,unchanged,raised,lowered,newlyObserved,lost,unknown.size());
    }

}
