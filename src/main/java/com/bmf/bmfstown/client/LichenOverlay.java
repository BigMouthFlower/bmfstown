package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.eerie.LichenPreview;
import com.bmf.bmfstown.network.LichenSync;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.MultifaceSpreader;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import java.util.*;

/** 临时覆盖只读取已经加载的方块。每个附着面整格生长，家具保留本身轮廓。 */
@EventBusSubscriber(modid = BmfTown.MOD_ID, value = Dist.CLIENT)
public final class LichenOverlay {
    static final ResourceLocation TEXTURE = ResourceLocation.withDefaultNamespace("textures/block/glow_lichen.png");
    private static final Direction[] SIDES = Direction.values();
    private static final int NEVER = Integer.MAX_VALUE;
    private static final List<AABB> CUBE = List.of(new AABB(0,0,0,1,1,1));
    private static final Long2ObjectOpenHashMap<Page> pages = new Long2ObjectOpenHashMap<>();
    private static final ArrayList<Page> order = new ArrayList<>();
    private static final PriorityQueue<Step> front = new PriorityQueue<>(Comparator.comparingInt(Step::when));
    private static ClientLevel world;
    private static LichenSync active;
    private static int cursor;
    private static long lastView = Long.MIN_VALUE;
    private LichenOverlay() {}

    public static void sync(LichenSync update) {
        if (update.equals(active) && world == Minecraft.getInstance().level) return;
        ClientLevel level = Minecraft.getInstance().level;
        if (world == level && active != null && update.start() == active.start() && active.origin().equals(update.origin())) {
            active = update;
            pages.values().removeIf(p -> !active.intersectsChunk(p.x,p.z) || !intersectsHeight(p.x,p.y,p.z));
            for (Page p : pages.values()) {
                p.cells.values().removeIf(cell -> !active.includes(cell.pos));
                p.visible.values().removeIf(cell -> !active.includes(cell.pos));
            }
            lastView = Long.MIN_VALUE;
            return;
        }
        clear();
        if (level == null || level.dimension() != Level.OVERWORLD || update.start() < 0) return;
        world = level;
        active = update;
    }

    private static void clear() {
        pages.clear(); order.clear(); front.clear(); world = null; active = null;
        lastView = Long.MIN_VALUE; cursor = 0;
    }

    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) { clear(); }

    /** 生物范围（与可附着方块的三维选区分开）。 */
    public static float age(Level level, BlockPos pos, float partial) {
        if (world == null || world != level || !active.includesEntity(pos)) return -1;
        return level.getGameTime() - active.start() + partial;
    }

    private static long mix(long v) {
        v = (v ^ v >>> 30) * 0xbf58476d1ce4e5b9L;
        v = (v ^ v >>> 27) * 0x94d049bb133111ebL;
        return v ^ v >>> 31;
    }

    private static final class Page {
        final int x, y, z;
        final AABB box;
        final Int2ObjectOpenHashMap<Cell> cells = new Int2ObjectOpenHashMap<>();
        final Int2ObjectOpenHashMap<Cell> visible = new Int2ObjectOpenHashMap<>();
        boolean sampled;
        void remove(int i) { cells.remove(i); visible.remove(i); }
        Page(int x,int y,int z) {
            this.x=x; this.y=y; this.z=z;
            box=new AABB(x<<4,y<<4,z<<4,(x+1)<<4,(y+1)<<4,(z+1)<<4);
        }
    }

    private static final class Cell {
        final BlockPos pos;
        final BlockState state;
        final List<AABB> pieces;
        final int mask;
        final long seed;
        int shown;
        final int[] born = new int[6];
        Cell(BlockPos pos,BlockState state,List<AABB> pieces,int mask) {
            this.pos=pos; this.state=state; this.pieces=pieces; this.mask=mask;
            seed=mix(pos.asLong() ^ mix(active.start())); Arrays.fill(born,NEVER);
        }
        long noise(Direction d) { return mix(seed + 0x9e3779b97f4a7c15L*(d.ordinal()+1)); }
    }

    private record Step(Cell cell, Direction side, int when) {}
    private static int slot(BlockPos p) {return (p.getX()&15) | (p.getZ()&15)<<4 | (p.getY()&15)<<8;}
    private static Cell cell(BlockPos p) {
        Page page=pages.get(SectionPos.asLong(p));
        return page==null ? null : page.cells.get(slot(p));
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        if (world == null) return;
        Minecraft mc=Minecraft.getInstance();
        if (world != mc.level || world.getGameTime() - active.start() >= LichenPreview.DURATION) { clear(); return; }
        if (mc.getCameraEntity()==null) return;
        int age=(int)(world.getGameTime()-active.start());
        BlockPos eye=mc.getCameraEntity().blockPosition();
        long section=SectionPos.asLong(eye);
        if (section!=lastView || (world.getGameTime()%30)==0) {
            rebuildView(mc,eye,section!=lastView);
            lastView=section;
        }
        // 每刻处理有限数量小区段，镜头附近优先；不按镇域大小遍历方块。
        int count=Math.min(2,order.size());
        for(int i=0;i<count;i++) {
            if(cursor>=order.size()) cursor=0;
            scan(order.get(cursor++),age);
        }
        for(int i=0;i<384 && !front.isEmpty() && front.peek().when<=age;i++) {
            Step s=front.poll();
            if(cell(s.cell.pos)==s.cell && s.cell.born[s.side.ordinal()]==s.when) {
                if(s.cell.shown==0) pages.get(SectionPos.asLong(s.cell.pos)).visible.put(slot(s.cell.pos),s.cell);
                s.cell.shown |= 1<<s.side.ordinal();
                neighbours(s.cell,s.side,s.when,false);
            }
        }
    }

    private static void rebuildView(Minecraft mc, BlockPos eye, boolean moved) {
        int r=mc.options.getEffectiveRenderDistance();
        int cx=eye.getX()>>4, cz=eye.getZ()>>4;
        pages.values().removeIf(p->Math.abs(p.x-cx)>r || Math.abs(p.z-cz)>r || !world.hasChunk(p.x,p.z));
        for(int dx=-r;dx<=r;dx++) for(int dz=-r;dz<=r;dz++) {
            int x=cx+dx,z=cz+dz;
            if(!active.intersectsChunk(x,z)) continue;
            LevelChunk chunk=world.getChunkSource().getChunkNow(x,z);
            if(chunk==null) continue;
            var sections=chunk.getSections();
            for(int j=0;j<sections.length;j++) {
                int y=world.getMinSection()+j;
                long key=SectionPos.asLong(x,y,z);
                if(sections[j].hasOnlyAir()) { pages.remove(key); continue; }
                if(!pages.containsKey(key) && intersectsHeight(x,y,z))
                    pages.put(key,new Page(x,y,z));
            }
        }
        order.clear(); order.addAll(pages.values());
        order.sort(Comparator.comparingDouble(p->eye.distToCenterSqr((p.x<<4)+8,(p.y<<4)+8,(p.z<<4)+8)));
        if(moved || cursor>=order.size()) cursor=0;
    }
    private static boolean intersectsHeight(int x,int y,int z) {
        int lo=y<<4, hi=lo+15;
        if(active.boxes().isEmpty())
            return hi>=active.origin().getY()-LichenPreview.RADIUS && lo<=active.origin().getY()+LichenPreview.RADIUS;
        for(var box: active.boxes())
            if(hi>=box.min().getY() && lo<=box.max().getY() && (x<<4)<=box.max().getX() && (x<<4)+15>=box.min().getX()
                    && (z<<4)<=box.max().getZ() && (z<<4)+15>=box.min().getZ()) return true;
        return false;
    }
    private static void scan(Page page,int age) {
        LevelChunk chunk=world.getChunkSource().getChunkNow(page.x,page.z);
        if(chunk==null) return;
        var section=chunk.getSection(world.getSectionIndexFromSectionY(page.y));
        BlockPos.MutableBlockPos p=new BlockPos.MutableBlockPos(), q=new BlockPos.MutableBlockPos();
        var fresh=new ArrayList<Cell>();
        for(int i=0;i<4096;i++) {
            int x=i&15,z=i>>4&15,y=i>>8;
            BlockState state=section.getBlockState(x,y,z);
            if (state.isAir() || state.getBlock() instanceof LiquidBlock || state.is(Blocks.GLOW_LICHEN)) {page.remove(i);continue;}
            p.set((page.x<<4)+x,(page.y<<4)+y,(page.z<<4)+z);
            if(!active.includes(p)) continue;
            Cell old=page.cells.get(i);
            boolean full=state.isCollisionShapeFullBlock(world,p);
            int mask=0;
            for(Direction d:SIDES) {
                q.setWithOffset(p,d);
                if(!world.hasChunkAt(q)) continue;
                BlockState other=world.getBlockState(q);
                // For non-cubes the inset face can remain visible even beside a full block.
                if(!other.isSolidRender(world,q) && !other.is(Blocks.GLOW_LICHEN)
                        && !(full && other.getBlock()==state.getBlock())) mask|=1<<d.ordinal();
            }
            if(mask==0 && full) {page.remove(i);continue;}
            if(old!=null && old.state==state && old.mask==mask) continue;
            List<AABB> boxes=full?CUBE:state.getShape(world,p).toAabbs();
            if(boxes.isEmpty()) {page.remove(i);continue;}
            Cell c=new Cell(p.immutable(),state,boxes,mask);
            page.visible.remove(i); page.cells.put(i,c);fresh.add(c);
        }
        for(Cell c:fresh) for(Direction d:SIDES) {
            if(!canPaint(c,d)) continue;
            long bits=c.noise(d);
            int earliest=page.sampled ? Math.max(0,age) : 0;
            if((bits&127)==0) schedule(c,d,Math.max(earliest,(int)(bits>>>8&511)));
            neighbours(c,d,earliest,true);
        }
        page.sampled=true;
    }
    private static boolean canPaint(Cell c,Direction d) {
        if((c.mask & 1<<d.ordinal())!=0) return true;
        if(c.pieces==CUBE) return false;
        for(AABB piece:c.pieces) if(inset(piece,d)) return true;
        return false;
    }
    private static boolean inset(AABB b,Direction d) {
        return d.getAxisDirection().getStep()>0 ? b.max(d.getAxis())<1 : b.min(d.getAxis())>0;
    }
    private static void schedule(Cell c,Direction d,int when) {
        if(when>=900 || when>=c.born[d.ordinal()]) return;
        c.born[d.ordinal()]=when;
        front.add(new Step(c,d,when));
    }
    /** 在虚拟地衣占据的空间坐标上计算相邻附着面，不调用原版的放置方法。 */
    private static void neighbours(Cell c,Direction outward,int t,boolean inherit) {
        Direction support=outward.getOpposite();
        BlockPos air=c.pos.relative(outward);
        for(Direction tangent:SIDES) {
            if(tangent.getAxis()==support.getAxis()) continue;
            for(var mode:MultifaceSpreader.DEFAULT_SPREAD_ORDER) {
                var candidate=mode.getSpreadPos(air,tangent,support);
                Direction newFace=candidate.face().getOpposite();
                Cell next=cell(candidate.pos().relative(candidate.face()));
                if(next==null || !canPaint(next,newFace)) continue;
                int delay=3+(int)(mix(c.noise(outward)^next.noise(newFace))&31);
                if(inherit) {
                    int born=next.born[newFace.ordinal()];
                    if(born<900) schedule(c,outward,Math.max(t,born+delay));
                } else schedule(next,newFace,t+delay);
            }
        }
    }

    @SubscribeEvent public static void render(RenderLevelStageEvent event) {
        if(world==null || Minecraft.getInstance().level!=world || event.getStage()!=RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) return;
        float age=world.getGameTime()-active.start()+event.getPartialTick().getGameTimeDeltaPartialTick(false);
        if(age<0 || age>=LichenPreview.DURATION) return;
        var buffers=Minecraft.getInstance().renderBuffers().bufferSource();
        var type=RenderType.entityTranslucentEmissive(TEXTURE,false);
        var v=buffers.getBuffer(type); var pose=event.getPoseStack().last(); Vec3 eye=event.getCamera().getPosition();
        for(Page p:order) {
            if(!p.sampled || !event.getFrustum().isVisible(p.box) || !world.hasChunk(p.x,p.z)) continue;
            for(Cell c:p.visible.values()) {
                if(world.getBlockState(c.pos)!=c.state) continue;
                for(Direction d:SIDES) {
                    if((c.shown & (1<<d.ordinal()))==0) continue;
                    long bits=c.noise(d);
                    if(age>=900+Long.remainderUnsigned(bits>>>14,300)) continue;
                    for(AABB b:c.pieces) if((c.mask & 1<<d.ordinal())!=0 || inset(b,d)) face(v,pose,eye,c.pos,b,d,bits);
                }
            }
        }
        buffers.endBatch(type);
    }
    /** 完整纹理面一次提交，出现和消失只改变该面是否绘制。 */
    private static void face(VertexConsumer v,PoseStack.Pose pose,Vec3 eye,BlockPos p,AABB box,Direction d,long bits) {
        Direction.Axis axis=d.getAxis();
        int sign=d.getAxisDirection().getStep();
        double plane=(sign>0?box.max(axis):box.min(axis))+p.get(axis);
        if(sign*(eye.get(axis)-plane)<=0) return;
        Direction.Axis u=axis==Direction.Axis.X?Direction.Axis.Z:Direction.Axis.X;
        Direction.Axis w=axis==Direction.Axis.Y?Direction.Axis.Z:Direction.Axis.Y;
        int color=(175+(int)(bits>>>8&63))<<24|0xBEFFE8;
        for(int k=0;k<4;k++){
            int i=(axis==Direction.Axis.X ? sign<0 : axis==Direction.Axis.Y ? sign<0 : sign>0)?3-k:k;
            double a=i<2?box.min(u):box.max(u), b=i==0||i==3?box.min(w):box.max(w);
            float s=(float)(a-Math.floor(box.min(u))), t=1-(float)(b-Math.floor(box.min(w)));
            if((bits&128)!=0) s=1-s;
            if((bits&64)!=0) t=1-t;
            double f=plane+sign*.003, A=a+p.get(u), B=b+p.get(w);
            v.addVertex(pose,(float)((axis==Direction.Axis.X?f:A)-eye.x),
                (float)((axis==Direction.Axis.Y?f:B)-eye.y),(float)((axis==Direction.Axis.Z?f:axis==Direction.Axis.X?A:B)-eye.z))
                .setColor(color).setUv(s,t).setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT)
                .setNormal(pose,d.getStepX(),d.getStepY(),d.getStepZ());
        }
    }
}