package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.TownHandbookClient.*;
import com.bmf.bmfstown.town.AtlasSupports;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.*;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;

import java.util.*;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.RenderType;
import org.joml.Matrix4f;

/** Per-open-page observations. A shell supplied by the handbook is evidence of shape only. */
public final class ZoneAtlas {

    private record Cell(BlockPos p, AtlasMeshes.Tile tile, int support, String label) {}
    private final Map<BlockPos,Cell> cells=new LinkedHashMap<>();
    private final Set<BlockPos> special=new LinkedHashSet<>();
    private final Set<BlockPos> marked=new LinkedHashSet<>();
    private final Map<Long,net.minecraft.world.level.chunk.LevelChunk> observedChunks=new HashMap<>();
    private boolean floorsDirty;
    private long lastEntities=-100, nextSweep;
    private boolean partialPass, completedSweep;
    private final AtlasMeshes meshes=new AtlasMeshes();
    private final NavigableSet<Integer> levels=new TreeSet<>();
    private int observedEntities;
    private record Person(int id, UUID identity, BlockPos p, String name, String activity) {}

    private final Map<Integer, Person> seen = new HashMap<>();
    private final Set<Integer> memberIds = new HashSet<>();

    private record Dot(int x, int y, Person person) {}

    private UUID queryToken;
    private String laborNote = "";
    private Person picked;
    private int panelX, panelY, panelW, panelH;
    private final List<Dot> dots = new ArrayList<>();
    private String focus = "";
    private long geometryNs, paintNs, paints;

    public static String summary(UUID zoneId) {
        for (var t : TownHandbookClient.towns())
            for (var z : t.zones()) if (z.id().equals(zoneId)) return location(t, z);
        return "";
    }

    public static String block(TownView t, ZoneView z) {
        if (z.parentBlock() != null && !z.parentBlock().isEmpty())
            return t.blocks().stream()
                    .filter(b -> b.id().toString().equals(z.parentBlock()))
                    .map(ZoneView::name)
                    .findFirst()
                    .orElse("?");
        return tr("core");
    }

    public static String location(TownView t, ZoneView z) {
        return block(t, z) + " · " + position(t, z);
    }

    private Dot hit(double x, double y) {
        if (x < panelX || x >= panelX + panelW || y < panelY || y >= panelY + panelH - 12)
            return null;
        Dot best = null;
        double d0 = 36;
        for (var dot : dots) {
            double dx = x - dot.x, dy = y - dot.y, d = dx * dx + dy * dy;
            if (d < d0 || d == d0 && best != null && dot.person.id >= 0) {
                d0 = d;
                best = dot;
            }
        }
        return best;
    }

    String hover(double x, double y) {
        if (opensProfile(x, y))
            return focus + (laborNote.isEmpty() ? "" : " · " + laborNote) + " · " + tr("journal");
        Dot item = hit(x, y);
        return item == null ? "" : item.person.name + " · " + item.person.activity;
    }

    boolean pick(double x, double y) {
        Dot best = hit(x, y);
        if (best == null) return false;
        picked = best.person;
        cut = picked.p.getY() - (Minecraft.getInstance().level.getEntity(picked.id) == null ? 0 : 1);
        cutHeight = (cut + 1) * 16;
        focus = picked.name + " · " + picked.activity;
        laborNote = "";
        queryToken = null;
        if (focusedResident() >= 0) {
            queryToken = UUID.randomUUID();
            com.bmf.bmfstown.network.ModNetworking.sendToServer(
                    new com.bmf.bmfstown.network.AtlasLocate.AskWorker(
                            queryToken, town.id(), zone.id(), picked.identity));
        }
        return true;
    }

    void workerFact(com.bmf.bmfstown.network.AtlasLocate.WorkerFact q) {
        if (queryToken == null || !queryToken.equals(q.token()) || focusedResident() < 0) return;
        queryToken = null;
        laborNote = q.reason().getString();
    }

    boolean opensProfile(double x, double y) {
        return x >= panelX
                && x < panelX + panelW
                && y >= panelY + panelH - 12
                && y < panelY + panelH
                && focusedResident() >= 0;
    }

    int focusedResident() {
        if (picked == null || picked.id < 0 || !local(town)) return -1;
        var mc = Minecraft.getInstance();
        var e = mc.level.getEntity(picked.id);
        return e instanceof com.bmf.bmfstown.entity.Resident r
                        && r.getUUID().equals(picked.identity)
                        && contains(zone, AtlasSupports.occupiedAnchor(r))
                        && !r.isInvisibleTo(mc.player)
                        && r.distanceToSqr(mc.player) <= 64 * 64
                        && mc.player.hasLineOfSight(r)
                        && memberIds.contains(r.getId())
                ? r.getId()
                : -1;
    }


    record Angle(float yaw,float pitch,float zoom,float panX,float panY, int cut,int height,boolean all,boolean exploded,boolean expanded) {}
    private float yaw=38,pitch=30,zoom=1,panX,panY;
    boolean expanded=false;
    private int grab=-1;
    private boolean dragged; private double startX,startY;
    private long lastClick; private double clickX,clickY;
    Angle angle(){return new Angle(yaw,pitch,zoom,panX,panY,cut,cutHeight,all,exploded,expanded);}
    void restore(Angle a){if(a!=null){yaw=a.yaw;pitch=a.pitch;zoom=a.zoom;panX=a.panX;panY=a.panY;cut=a.cut;cutHeight=a.height;all=a.all;exploded=a.exploded;expanded=a.expanded;}}
    boolean panel(double x,double y){return panelW>0 && x>=panelX&&x<panelX+panelW&&y>=panelY&&y<panelY+panelH-12;}
    boolean press(double x,double y,int button){
        if(button>1 || !panel(x,y))return false;
        startX=x;startY=y;grab=button;dragged=false;return true;
    }
    boolean drag(double x,double y,int button,double dx,double dy){
        if(button!=grab || grab<0)return false;
        if(!dragged && Math.hypot(x-startX,y-startY)<2)return true;
        if(!dragged){dx=x-startX;dy=y-startY;}
        dragged=true;lastClick=0;
        if(button==0){yaw=(float)((yaw+dx*1.2)%360);pitch=(float)Math.clamp(pitch+dy*.9,-85,85);}
        else {panX+=(float)dx;panY+=(float)dy;}
        return true;
    }
    boolean lift(double x,double y,int button){
        if(button!=grab||grab<0)return false;grab=-1;
        if(!dragged && button==0 && panel(x,y)){
            long now=net.minecraft.Util.getMillis();
            if(now-lastClick<350 && Math.hypot(x-clickX,y-clickY)<4){home();lastClick=0;}
            else {pick(x,y);lastClick=now;clickX=x;clickY=y;}
        }return true;
    }
    boolean wheel(double x,double y,double n,boolean ctrl){
        if(!panel(x,y)||n==0)return false;
        if(ctrl)zoom=(float)Math.clamp(zoom*Math.pow(1.15,n),.24,12);else yaw=(float)((yaw+n*12)%360);
        return true;
    }
    private void home(){resetFrame();yaw=38;pitch=30;zoom=1;panX=panY=0;all=true;exploded=false;focus="";picked=null;}
    void release(){
        town=null;zone=null;level=null;focus="";picked=null;queryToken=null;laborNote="";
        scrub();memberIds.clear();expanded=false;grab=-1;panelW=0;lastClick=0;
    }
    void suspend(){scrub();grab=-1;panelW=0;}
    private void scrub(){
        resetFrame();meshes.close();seen.clear();special.clear();marked.clear();observedChunks.clear();cells.clear();dots.clear();levels.clear();
        cursor=0;steps=0;lastPoll=0;lastEntities=-100;nextSweep=0;completedSweep=partial=partialPass=false;floorsDirty=true;last=-1;
    }
    private TownView town;private ZoneView zone;private net.minecraft.client.multiplayer.ClientLevel level;
    private int cut,cutHeight,nx,ny,nz,scanX,scanY,scanZ,sx,sy,sz;
    private long cursor,steps,volume,last=-1,lastPoll;
    private boolean all=true,exploded,partial;
    private static int clamp(int x,int a,int b){return Math.max(a,Math.min(b,x));}

    public static boolean contains(ZoneView z, BlockPos p) {
        return p.getX() >= z.min().getX()
                && p.getY() >= z.min().getY()
                && p.getZ() >= z.min().getZ()
                && p.getX() <= z.max().getX()
                && p.getY() <= z.max().getY()
                && p.getZ() <= z.max().getZ();
    }

    static String tr(String k, Object... a) {
        return I18n.get("gui.bmfstown.atlas." + k, a);
    }

    static boolean local(TownView t) {
        var mc = Minecraft.getInstance();
        return mc.level != null
                && mc.player != null
                && mc.level.dimension().location().toString().equals(t.dimension());
    }

    public static String position(TownView t, ZoneView z) {
        return position(t.dimension(), z.min(), z.max());
    }

    public static String position(String dimension, BlockPos min, BlockPos max) {
        var mc = Minecraft.getInstance();
        if (mc.level == null
                || mc.player == null
                || !mc.level.dimension().location().toString().equals(dimension))
            return TownHandbookScreen.dimensionName(dimension);
        var p = AtlasSupports.occupiedAnchor(mc.player);
        int x = clamp(p.getX(), min.getX(), max.getX()) - p.getX(),
                y = clamp(p.getY(), min.getY(), max.getY()) - p.getY(),
                d = clamp(p.getZ(), min.getZ(), max.getZ()) - p.getZ();
        if (x == 0 && y == 0 && d == 0) return tr("here");
        String vertical = y < 0 ? tr("below", -y) : y > 0 ? tr("above", y) : tr("same_height");
        if (x == 0 && d == 0) return vertical;
        String dir =
                tr("dir" + Math.floorMod((int) Math.round(Math.atan2(x, -d) / (Math.PI / 4)), 8));
        long n = Math.round(Math.hypot(x, d));
        return tr(n == 1 ? "one_block" : "distance", dir, n) + " · " + vertical;
    }


    void select(TownView t,ZoneView z){
        var mc=Minecraft.getInstance();
        boolean keep=town!=null&&zone!=null&&level==mc.level&&town.id().equals(t.id())&&zone.id().equals(z.id())
                &&zone.min().equals(z.min())&&zone.max().equals(z.max());
        if(!keep){scrub();home();grab=-1;queryToken=null;laborNote="";focus="";picked=null;expanded=false;}
        town=t;zone=z;level=mc.level;memberIds.clear();for(var m:t.members())memberIds.add(m.entityId());
        if(!keep){
            nx=z.max().getX()-z.min().getX()+1;ny=z.max().getY()-z.min().getY()+1;nz=z.max().getZ()-z.min().getZ()+1;
            cut=local(t)?clamp(AtlasSupports.occupiedAnchor(mc.player).getY(),z.min().getY(),z.max().getY()):z.min().getY();
            cutHeight=(cut+1)*16;
            volume=0;
        }
    }
    void step(int v, boolean floor) {
        resetFrame();
        picked = null;
        focus = "";
        all = false;
        Integer next = floor ? (v < 0 ? levels.lower(cutHeight) : levels.higher(cutHeight)) : null;
        if (next != null) {
            cutHeight = next;
            cut = Math.floorDiv(cutHeight - 1, 16);
        } else {
            cut = clamp(cut + v, zone.min().getY(), zone.max().getY());
            cutHeight = (cut + 1) * 16;
        }
    }

    void whole() {
        resetFrame();
        picked = null;
        focus = "";
        exploded = all && !exploded;
        all = true;
    }

    String wholeLabel() {
        return tr(all && levels.size() > 1 ? (exploded ? "collapse" : "explode") : "whole");
    }


    private void observe(){
        var mc=Minecraft.getInstance();
        if(!local(town)||level!=mc.level)return;
        boolean here=true;long time=level.getGameTime();long before=System.nanoTime();
        if(before-lastPoll<25_000_000L)return;lastPoll=before;
        last=time;
        if (here && (time<lastEntities || time-lastEntities>=5)) {
            lastEntities=time;
            seen.clear();
            var area = AABB.encapsulatingFullBlocks(zone.min(), zone.max());
            var nearby = mc.player.getBoundingBox().inflate(64);
            if (area.intersects(nearby)) {
                var box = area.intersect(nearby);
                if (box.getXsize() > 0 && box.getYsize() > 0 && box.getZsize() > 0)
                    for (var r :
                            mc.level.getEntitiesOfClass(
                                    com.bmf.bmfstown.entity.Resident.class, box)) {
                        if (r.distanceToSqr(mc.player) > 64.0 * 64.0
                                || !mc.player.hasLineOfSight(r)
                                || !contains(zone, AtlasSupports.occupiedAnchor(r))
                                || r.isInvisibleTo(mc.player)) continue;
                        var signal = com.bmf.bmfstown.entity.WorkIcon.fromId(r.workIconId());
                        boolean seat = r.getVehicle() instanceof com.bmf.bmfstown.entity.SeatEntity;
                        String action;
                        if (r.isSleeping()) action = "asleep";
                        else if (r.isUsingItem())
                            action =
                                    switch (r.getUseItem().getUseAnimation()) {
                                        case EAT -> seat ? "dining" : "eating";
                                        case DRINK -> "drinking";
                                        default -> "using";
                                    };
                        else if (signal != null)
                            action = "work_" + signal.name().toLowerCase(Locale.ROOT);
                        else if (r.isScholarVisual()) action = "manuscript";
                        else action = seat ? "seated" : "present";
                        String what = tr(action);
                        seen.put(
                                r.getId(),
                                new Person(
                                        r.getId(),
                                        r.getUUID(),
                                        AtlasSupports.occupiedAnchor(r),
                                        r.getDisplayName().getString(),
                                        what));
                    }
                if (box.getXsize() > 0
                        && box.getYsize() > 0
                        && box.getZsize() > 0)
                    for (var r :
                            mc.level.getEntitiesOfClass(
                                    net.minecraft.world.entity.animal.Animal.class, box)) {
                        if (r.distanceToSqr(mc.player) > 64.0 * 64.0
                                || !mc.player.hasLineOfSight(r)
                                || r.isInvisibleTo(mc.player)
                                || !contains(zone, AtlasSupports.occupiedAnchor(r))) continue;
                        seen.put(
                                r.getId(),
                                new Person(
                                        r.getId(),
                                        r.getUUID(),
                                        AtlasSupports.occupiedAnchor(r),
                                        r.getDisplayName().getString(),
                                        tr(r.isBaby() ? "young" : "adult")));
                    }
            }
        }

        if(cursor==0 && before<nextSweep)return;
        if(cursor==0){
            BlockPos origin=mc.player.blockPosition();var a=zone.min();var b=zone.max();
            // Survey only local, already loaded data. For flat zones also include their supporting surface.
            scanX=Math.max(a.getX(),origin.getX()-72);scanY=Math.max(a.getY()-1,origin.getY()-72);scanZ=Math.max(a.getZ(),origin.getZ()-72);
            sx=Math.max(0,Math.min(b.getX(),origin.getX()+72)-scanX+1);
            sy=Math.max(0,Math.min(b.getY(),origin.getY()+72)-scanY+1);
            sz=Math.max(0,Math.min(b.getZ(),origin.getZ()+72)-scanZ+1);
            volume=(long)sx*sy*sz;partialPass=volume!=(long)nx*(ny+1)*nz;
        }
        for(int i=0;i<512 && volume>0;i++){
            long k=cursor++;steps++;
            var p=new BlockPos(scanX+(int)(k%sx),scanY+sy-1-(int)(k/(sx*sz)),scanZ+(int)(k/sx%sz));
            if(p.getY()<zone.min().getY()&&!withinTown(town,p)){partialPass=true;}
            else if(!level.hasChunkAt(p)||!p.closerToCenterThan(mc.player.position(),72)){partialPass=true;forget(p);}
            else observeBlock(mc,p);
            if(cursor>=volume){cursor=0;completedSweep=true;partial=partialPass;nextSweep=System.nanoTime()+240_000_000L;break;}
            if((i&15)==15 && System.nanoTime()-before>1_500_000L)break;
        }
        geometryNs=System.nanoTime()-before;
    }
    private void forget(BlockPos p){if(cells.remove(p)!=null){meshes.set(p,null);floorsDirty=true;}special.remove(p);marked.remove(p);}
    private void refreshChunks(){
        var it=observedChunks.entrySet().iterator();
        while(it.hasNext()){
            var e=it.next();long key=e.getKey();int x=net.minecraft.world.level.ChunkPos.getX(key), z=net.minecraft.world.level.ChunkPos.getZ(key);
            if(level.getChunkSource().getChunkNow(x,z)==e.getValue())continue;
            it.remove();
            // Do not reuse old mesh data when a chunk at the same coordinates is replaced.
            meshes.forgetChunk(x,z);
            cells.keySet().removeIf(p->(p.getX()>>4)==x&&(p.getZ()>>4)==z);
            marked.removeIf(p->(p.getX()>>4)==x&&(p.getZ()>>4)==z);
            special.removeIf(p->(p.getX()>>4)==x&&(p.getZ()>>4)==z);
            cursor=0;nextSweep=0;floorsDirty=true;partial=true;
        }
    }
    private boolean canSee(Minecraft mc,BlockPos p){
        var hit=level.clip(new ClipContext(mc.player.getEyePosition(),Vec3.atCenterOf(p),ClipContext.Block.OUTLINE,ClipContext.Fluid.ANY,mc.player));
        return hit.getType()==HitResult.Type.MISS || (hit.getType()==HitResult.Type.BLOCK && hit.getBlockPos().equals(p));
    }
    private void observeBlock(Minecraft mc,BlockPos p){
        var st=level.getBlockState(p);
        if(st.isAir()){forget(p);return;}
        // Open sky surfaces of the authorized selection are exterior. An interior must actually be observable.
        boolean exterior=exposed(level,p), sight=false;
        // Regular exterior blocks need no expensive raycast; live block-entity contents still require line of sight.
        if(!exterior || st.hasBlockEntity()){
            sight=canSee(mc,p);
        }
        if(!sight&&!exterior){partialPass=true;forget(p);return;}
        if(st.hasBlockEntity() && sight)special.add(p);else special.remove(p);
        long key=net.minecraft.world.level.ChunkPos.asLong(p);
        observedChunks.computeIfAbsent(key,unused->level.getChunkSource().getChunkNow(p.getX()>>4,p.getZ()>>4));
        var base=level.getModelDataManager().getAt(p);
        var tile=new AtlasMeshes.Tile(st,base==null?net.neoforged.neoforge.client.model.data.ModelData.EMPTY:base,net.minecraft.client.renderer.LevelRenderer.getLightColor(level,p));
        var prev=cells.get(p);
        if(prev!=null && prev.tile.equals(tile))return;
        int support=AtlasSupports.standAt(level,p,st.getCollisionShape(level,p));
        String label="";
        if(st.getBlock() instanceof net.minecraft.world.level.block.CropBlock crop)label=st.getBlock().getName().getString()+" · "+tr(crop.isMaxAge(st)?"ripe":"growing");
        else if(sight && (st.hasBlockEntity()||st.is(net.minecraft.tags.BlockTags.BEDS)))label=st.getBlock().getName().getString();
        if(label.isEmpty())marked.remove(p);else marked.add(p);
        if(prev==null || prev.support!=support)floorsDirty=true;
        cells.put(p,new Cell(p,tile,support,label));meshes.set(p,tile);
    }
    long observeNs() {
        return geometryNs;
    }

    long renderNs() {
        return paints == 0 ? 0 : paintNs / paints;
    }

    private static boolean withinTown(TownView t, BlockPos p) {
        var a = t.min();
        var b = t.max();
        if (p.getX() >= a.getX()
                && p.getX() <= b.getX()
                && p.getY() >= a.getY()
                && p.getY() <= b.getY()
                && p.getZ() >= a.getZ()
                && p.getZ() <= b.getZ()) return true;
        for (var block : t.blocks()) if (contains(block, p)) return true;
        return false;
    }

    private static boolean exposed(
            net.minecraft.client.multiplayer.ClientLevel level, BlockPos pos) {
        // Heightmaps describe surfaces, not tunnels. Never query neighbor columns outside loaded
        // chunks.
        if (level.getHeight(
                        net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE,
                        pos.getX(),
                        pos.getZ())
                == pos.getY() + 1) return true;
        for (var dir : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            var p = pos.relative(dir);
            if (!level.hasChunkAt(p)) continue;
            if (level.getHeight(
                            net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE,
                            p.getX(),
                            p.getZ())
                    <= p.getY()) return true;
        }
        return false;
    }

    private RenderBox renderBox;
    private AtlasMeshes.Fit framed;
    private float framedYaw,framedPitch;
    private int framedLow,framedHigh;
    private boolean framedSpread;
    private List<AABB> frameGeometry=List.of();
    private boolean frameReady;
    private void resetFrame(){framed=null;frameReady=false;frameGeometry=List.of();}

    private record RenderBox(org.joml.Matrix4f local,int modelX,int modelY,int modelZ){}
    private Object resources;
    private long lastLevelCheck;
    private int floorLow,floorHigh;
    private final NavigableMap<Integer, Integer> stack=new TreeMap<>();
    private float gap;
    private double offset(int y){var e=stack.floorEntry((y+1)*16);return e==null?0:e.getValue()*gap;}
    private void mark(double wx,double wy,double wz, Person person){
        var b=renderBox;var v=b.local.transformPosition((float)(wx-b.modelX),(float)(wy-b.modelY+offset((int)Math.floor(wy))),(float)(wz-b.modelZ),new org.joml.Vector3f());
        if(v.x>=panelX&&v.x<panelX+panelW&&v.y>=panelY&&v.y<panelY+panelH-12)dots.add(new Dot(Math.round(v.x),Math.round(v.y),person));
    }
    void draw(GuiGraphics g,int x,int y,int w,int h){
        panelX=x;panelY=y;panelW=w;panelH=h;
        if(w<8||h<18)return;
        var mc=Minecraft.getInstance();boolean onSite=local(town)&&level==mc.level;
        var pack=mc.getModelManager().getMissingModel();
        if(resources!=pack){if(resources!=null)scrub();resources=pack;}
        long start=System.nanoTime();dots.clear();
        if(onSite){refreshChunks();observe();meshes.rebuild(level);}else if(!observedChunks.isEmpty())suspend();
        long now=net.minecraft.Util.getMillis();
        if(onSite&&floorsDirty&&now-lastLevelCheck>600){
            floorsDirty=false;
            levels.clear();var supports=new ArrayList<BlockPos>();
            for(var c:cells.values())if(c.support!=AtlasSupports.NONE)supports.add(new BlockPos(c.p.getX(),c.support,c.p.getZ()));
            levels.addAll(AtlasSupports.joined(supports));lastLevelCheck=now;
        }
        floorLow=all?Integer.MIN_VALUE:cut-1;floorHigh=all?Integer.MAX_VALUE:cut+2;
        var above=levels.higher(cutHeight);
        if(!all&&above!=null)floorHigh=Math.min(floorHigh,Math.max(cut,Math.floorDiv(above-1,16)-1));
        stack.clear();gap=0;
        if(all&&exploded&&levels.size()>1){int i=0;for(int ht:levels)stack.put(ht,i++);gap=Math.min(2f,ny*.5f/levels.size());}
        int sh=h-12,by=zone.min().getY()-1,bx=zone.min().getX(),bz=zone.min().getZ();
        int lower=all?by:Math.max(by,floorLow),upper=all?zone.max().getY():Math.min(zone.max().getY(),floorHigh);
        float yspan=(float)(upper-lower+1+offset(upper)-offset(lower));
        // Fit the projected bounds, not their enclosing sphere: flat pastures use the full page.
        double a=Math.toRadians(yaw),b=Math.toRadians(pitch);
        // Frame once. Walking cattle and incremental block updates must not make the camera breathe.
        // Manual orbit only reprojects the frozen bounds; pan and zoom never refit the scene.
        if(!frameReady && onSite && completedSweep && meshes.backlog()==0){
            var captured=new ArrayList<AABB>();
            meshes.bounds(captured,bx,by,bz,floorLow,floorHigh,this::offset);
            for(var pos:special)if(pos.getY()>=floorLow&&pos.getY()<=floorHigh){
                double dy=pos.getY()-by+offset(pos.getY());
                captured.add(new AABB(pos.getX()-bx,dy,pos.getZ()-bz,pos.getX()-bx+1,dy+1,pos.getZ()-bz+1));
            }
            for(var p:seen.values()){
                var e=level.getEntity(p.id);if(e==null || !e.getUUID().equals(p.identity) || e.getBlockY()<floorLow||e.getBlockY()>floorHigh)continue;
                captured.add(e.getBoundingBox().move(-bx,-by+offset(e.getBlockY()),-bz));
            }
            if(!captured.isEmpty()){frameGeometry=List.copyOf(captured);frameReady=true;framed=null;}
        }
        if(framed==null||framedYaw!=yaw||framedPitch!=pitch||framedLow!=floorLow||framedHigh!=floorHigh||framedSpread!=exploded){
            framed=new AtlasMeshes.Fit(a,b);
            for(var box:frameGeometry)framed.add(box.minX,box.minY,box.minZ,box.maxX,box.maxY,box.maxZ);
            if(!framed.valid())framed.add(0,lower-by+offset(lower),0,nx,lower-by+offset(lower)+yspan,nz);
            framedYaw=yaw;framedPitch=pitch;framedLow=floorLow;framedHigh=floorHigh;framedSpread=exploded;
        }
        var fit=framed;
        float scale=(float)(Math.max(.001,Math.min((w-8)/Math.max(1,fit.right-fit.left+.45),(sh-8)/Math.max(1,fit.top-fit.bottom+.45)))*zoom);
        var transform=new org.joml.Matrix4f().translation(x+w*.5f+panX,y+sh*.5f+panY,120)
                .scale(scale,-scale,scale).translate(-(float)((fit.left+fit.right)*.5),-(float)((fit.bottom+fit.top)*.5),-(float)((fit.near+fit.far)*.5))
                .rotateX((float)b).rotateY((float)a);
        renderBox=new RenderBox(transform,bx,by,bz);
        if(onSite){
            g.flush();g.enableScissor(x,y,x+w,y+sh);
            g.pose().pushPose();
            var graphicsOption=mc.options.graphicsMode();
            var oldGraphics=graphicsOption.get();
            try{
                // Match vanilla inventory rendering: translucent layers land on this GUI's target.
                com.mojang.blaze3d.systems.RenderSystem.runAsFancy(()->{
                g.pose().mulPose(transform);
                com.mojang.blaze3d.systems.RenderSystem.enableDepthTest();
                mc.gameRenderer.lightTexture().turnOnLightLayer();
                var view=new org.joml.Matrix4f(com.mojang.blaze3d.systems.RenderSystem.getModelViewMatrix()).mul(g.pose().last().pose());
                meshes.paint(level,view,bx,by,bz,floorLow,floorHigh,this::offset);
                float tick=mc.getTimer().getGameTimeDeltaPartialTick(false);
                var be=mc.getBlockEntityRenderDispatcher();
                for(var pos:special){
                    if(pos.getY()<floorLow||pos.getY()>floorHigh||!level.hasChunkAt(pos))continue;
                    var obj=level.getBlockEntity(pos);if(obj==null||obj.isRemoved()||be.getRenderer(obj)==null||!pos.closerToCenterThan(mc.player.position(),72)||!canSee(mc,pos))continue;
                    g.pose().pushPose();
                    try{g.pose().translate(pos.getX()-bx,pos.getY()-by+offset(pos.getY()),pos.getZ()-bz);be.render(obj,tick,g.pose(),g.bufferSource());}
                    finally{g.pose().popPose();}
                }
                for(var pos:marked)if(pos.getY()>=floorLow&&pos.getY()<=floorHigh){var c=cells.get(pos);
                    mark(pos.getX()+.5,pos.getY()+.65,pos.getZ()+.5,new Person(-1,null,pos,c.label,pos.toShortString()));}
                var ed=mc.getEntityRenderDispatcher();observedEntities=0;
                for(var person:seen.values()){
                    var e=level.getEntity(person.id);if(e==null||!e.getUUID().equals(person.identity)||e.isRemoved()||e.isInvisibleTo(mc.player)||!contains(zone,AtlasSupports.occupiedAnchor(e))||!mc.player.hasLineOfSight(e)
                              ||e.blockPosition().getY()<floorLow||e.blockPosition().getY()>floorHigh)continue;
                    double xx=net.minecraft.util.Mth.lerp(tick,e.xOld,e.getX()), yy=net.minecraft.util.Mth.lerp(tick,e.yOld,e.getY()), zz=net.minecraft.util.Mth.lerp(tick,e.zOld,e.getZ());
                    g.pose().pushPose();try{
                        g.pose().translate(xx-bx,yy-by+offset(e.blockPosition().getY()),zz-bz);
                        ed.getRenderer(e).render(e,e.getViewYRot(tick),tick,g.pose(),g.bufferSource(),ed.getPackedLightCoords(e,tick));
                    }finally{g.pose().popPose();}
                    observedEntities++;mark(xx,yy+e.getBbHeight()*.58,zz,person);
                }
                g.flush();
                });
            }finally{
                // Also restore the user's choice if a third-party model renderer throws.
                if(graphicsOption.get()!=oldGraphics)graphicsOption.set(oldGraphics);
                g.pose().popPose();
                // The world miniature must not occlude subsequently drawn GUI controls.
                com.mojang.blaze3d.systems.RenderSystem.depthMask(true);
                com.mojang.blaze3d.systems.RenderSystem.clear(org.lwjgl.opengl.GL11.GL_DEPTH_BUFFER_BIT,Minecraft.ON_OSX);
                mc.gameRenderer.lightTexture().turnOffLightLayer();
                g.disableScissor();
            }
        }
        String status=!onSite?tr("no_models"):volume>0&&!completedSweep?tr("observing"):cells.isEmpty()?tr("no_models"):partial?tr("model_partial"):tr("model_observed");
        String line=focus.isEmpty()?(all?"":"Y "+cut+" · ")+status:(laborNote.isEmpty()?focus:tr("blocked_note",laborNote))+(focusedResident()>=0?" · "+tr("journal"):"");
        g.drawString(mc.font,mc.font.plainSubstrByWidth(line,w),x,y+sh+1,0xff5f5140,false);
        paintNs+=System.nanoTime()-start;paints++;
    }
}
