package com.bmf.bmfstown.client.combat;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.config.RaidHudConfig;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;

/** Ephemeral surface marks on the observing client. No entities, block mutations or save data. */
@EventBusSubscriber(modid=BmfTown.MOD_ID,value=Dist.CLIENT)
public final class GroundDecals {
    public enum Mark { DROP, SPRAY, POOL }
    private static final int LIMIT=128, RAYS_PER_TICK=16;
    private static final double RANGE=48, EPS=1e-5;
    private static final ArrayList<Stamp> marks=new ArrayList<>(LIMIT);
    private static final class Batch { private static final RenderType PAPER=RenderType.entityTranslucent(ResourceLocation.fromNamespaceAndPath(
        BmfTown.MOD_ID,"textures/effect/ground_marks.png")); }
    private static ClientLevel current;
    private static long budgetTick=Long.MIN_VALUE, rays;
    private static int spent;

    private record Stamp(BlockPos block,BlockPos lightPos,BlockState support,AABB bounds,double x,double y,double z,
                         float[] vertices,long born,int shade,int alpha) {}
    private GroundDecals(){}
    public static int liveCount(){return marks.size();}
    public static long rayCount(){return rays;}
    private static boolean enabled(){return RaidHudConfig.DECALS.get() && RaidHudConfig.bloodEnabled()
        && RaidHudConfig.INTENSITY.get()>0;}
    private static void bind(ClientLevel level){
        if(level!=current){current=level;marks.clear();rays=0;budgetTick=Long.MIN_VALUE;spent=0;}
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event){bind(null);}
    @SubscribeEvent public static void unload(ChunkEvent.Unload e){
        if(current!=null && e.getLevel()==current){
            var p=e.getChunk().getPos();
            marks.removeIf(m->(m.block.getX()>>4)==p.x && (m.block.getZ()>>4)==p.z);
        }
    }
    @SubscribeEvent public static void tick(ClientTickEvent.Post event){
        var l=Minecraft.getInstance().level;bind(l);
        if(l==null || marks.isEmpty())return;
        if(!enabled()){marks.clear();return;}
        long now=l.getGameTime();int life=RaidHudConfig.DECAL_TICKS.get();
        marks.removeIf(m->now<m.born || now-m.born>=life || !l.hasChunkAt(m.block) || l.getBlockState(m.block)!=m.support);
    }
    private static boolean finite(Vec3 p){return p!=null && Double.isFinite(p.x)&&Double.isFinite(p.y)&&Double.isFinite(p.z);}

    /** Sample one possible landing per visual event, never for each airborne particle. */
    public static void place(ClientLevel level,Vec3 origin,Vec3 direction,Mark type,float strength,long seed){
        var mc=Minecraft.getInstance();
        if(level==null || level!=mc.level || type==null || !enabled() || !finite(origin)
            || !finite(direction) || !Float.isFinite(strength) || mc.getCameraEntity()==null
            || mc.getCameraEntity().distanceToSqr(origin)>RANGE*RANGE)return;
        bind(level);
        long now=level.getGameTime();
        if(now!=budgetTick){budgetTick=now;spent=0;}
        if(spent>=RAYS_PER_TICK)return;
        strength=Math.max(0,Math.min(1,strength));
        var rng=new SplittableRandom(seed);
        double theta=direction.horizontalDistanceSqr()>1e-6?Math.atan2(direction.z,direction.x):rng.nextDouble(Math.PI*2);
        double travel=switch(type){case SPRAY->(.17+.58*strength)*rng.nextDouble(.6,1.2);
                                   case DROP->rng.nextDouble(.01,.11);case POOL->0;};
        double side=type==Mark.SPRAY?rng.nextDouble(-.14,.14):0;
        double dx=Math.cos(theta),dz=Math.sin(theta);
        Vec3 start=origin.add(0,.05,0),end=start.add(dx*travel-dz*side,-4.5,dz*travel+dx*side);
        BlockPos a=BlockPos.containing(start), b=BlockPos.containing(end);
        // A short oblique ray can cross a chunk corner, not just its two endpoint chunks.
        if(!level.hasChunksAt(Math.min(a.getX(),b.getX()),Math.min(a.getZ(),b.getZ()),
                              Math.max(a.getX(),b.getX()),Math.max(a.getZ(),b.getZ())))return;
        spent++;rays++;
        var hit=level.clip(new ClipContext(start,end,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,mc.getCameraEntity()));
        if(hit.getType()!=HitResult.Type.BLOCK || hit.getDirection()!=Direction.UP || hit.isInside())return;
        Vec3 p=hit.getLocation();BlockPos block=hit.getBlockPos().immutable();BlockState state=level.getBlockState(block);
        if(state.isAir() || state.getRenderShape()==net.minecraft.world.level.block.RenderShape.INVISIBLE || !level.getFluidState(BlockPos.containing(p.add(0,.01,0))).isEmpty())return;
        double r=switch(type){case DROP->rng.nextDouble(.10,.19);case SPRAY->rng.nextDouble(.24,.36)+.11*strength;
                             case POOL->rng.nextDouble(.36,.49);};
        theta+=type==Mark.SPRAY?rng.nextDouble(-.18,.18):rng.nextDouble(Math.PI*2);
        int cell=type.ordinal()*4+rng.nextInt(4);
        var mesh=surface(state.getCollisionShape(level,block).toAabbs(),p.x-block.getX(),p.y-block.getY(),p.z-block.getZ(),r,theta,cell);
        if(mesh.length==0)return;
        if(marks.size()>=LIMIT){
            Vec3 eye=mc.getCameraEntity().position();int weakest=-1;double score=-1;
            for(int i=0;i<marks.size();i++){
                Stamp m=marks.get(i);double rank=Math.min(2.0,(now-m.born)/(double)RaidHudConfig.DECAL_TICKS.get())
                    +eye.distanceToSqr(m.x,m.y,m.z)/(RANGE*RANGE);
                if(rank>score){score=rank;weakest=i;}
            }
            if(weakest<0||eye.distanceToSqr(p)/(RANGE*RANGE)>score+.04)return;
            marks.remove(weakest);
        }
        double lift=.0024+(cell%4)*.00025;
        marks.add(new Stamp(block,block.above(),state,new AABB(p.x-r,p.y-.012,p.z-r,p.x+r,p.y+.015,p.z+r),p.x,p.y+lift,p.z,
                            mesh,now,rng.nextInt(210,256),rng.nextInt(204,240)));
    }

    /** Compact per-mark quad geometry: signed x/z offsets and atlas UVs. Reject unsupported
     * and covered cells on the *hit* horizontal plane (including inside corners on stairs). */
    static float[] surface(List<AABB> boxes,double x,double y,double z,double r,double angle,int cell){
        if(boxes.isEmpty() || boxes.size()>32)return new float[0];
        double x0=Math.max(0,x-r),x1=Math.min(1,x+r),z0=Math.max(0,z-r),z1=Math.min(1,z+r);
        if(x1<=x0 || z1<=z0)return new float[0];
        double[] xs=new double[2+boxes.size()*2],zs=new double[xs.length];
        int nx=2,nz=2;xs[0]=x0;xs[1]=x1;zs[0]=z0;zs[1]=z1;
        for(AABB box:boxes){
            if(box.maxY<y-EPS || box.minY>y+EPS)continue;
            if(box.minX>x0 && box.minX<x1)xs[nx++]=box.minX;
            if(box.maxX>x0 && box.maxX<x1)xs[nx++]=box.maxX;
            if(box.minZ>z0 && box.minZ<z1)zs[nz++]=box.minZ;
            if(box.maxZ>z0 && box.maxZ<z1)zs[nz++]=box.maxZ;
        }
        Arrays.sort(xs,0,nx);Arrays.sort(zs,0,nz);
        float[] out=new float[128];int n=0;double ca=Math.cos(angle),sa=Math.sin(angle);
        for(int i=1;i<nx;i++)for(int j=1;j<nz;j++){
            double xa=xs[i-1],xb=xs[i],za=zs[j-1],zb=zs[j];
            if(xb-xa<EPS || zb-za<EPS)continue;
            double cx=(xa+xb)/2,cz=(za+zb)/2;boolean supported=false,blocked=false;
            for(AABB box:boxes){
                if(cx<=box.minX || cx>=box.maxX || cz<=box.minZ || cz>=box.maxZ)continue;
                if(Math.abs(y-box.maxY)<=EPS)supported=true;
                if(box.minY<=y+EPS && box.maxY>y+EPS){blocked=true;break;}
            }
            if(!supported || blocked)continue;
            if(n>=16*32)return new float[0]; // avoid pathological modded collision meshes
            if(out.length<n+16)out=Arrays.copyOf(out,out.length*2);
            for(int k=0;k<4;k++){
                double lx=(k<2?xa:xb)-x,lz=(k==0||k==3?za:zb)-z;
                out[n++]=(float)lx;out[n++]=(float)lz;
                // Transparent padding accommodates a continuous rotation without atlas bleeding.
                out[n++]=(float)((cell%4+.5+(.349/r)*(ca*lx+sa*lz))/4);
                out[n++]=(float)((cell/4+.5+(.349/r)*(-sa*lx+ca*lz))/4);
            }
        }
        return Arrays.copyOf(out,n);
    }
    @SubscribeEvent public static void render(RenderLevelStageEvent event){
        if(event.getStage()!=RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS || marks.isEmpty() || !enabled())return;
        var mc=Minecraft.getInstance();if(mc.level==null || current!=mc.level)return;
        var buffers=mc.renderBuffers().bufferSource();VertexConsumer vc=null;
        var eye=event.getCamera().getPosition();Matrix4f mat=event.getPoseStack().last().pose();
        long now=current.getGameTime();int life=RaidHudConfig.DECAL_TICKS.get();
        for(int i=0;i<marks.size();i++){
            Stamp m=marks.get(i);if(eye.distanceToSqr(m.x,m.y,m.z)>RANGE*RANGE || !event.getFrustum().isVisible(m.bounds))continue;
            float age=(float)(now-m.born)/life;
            if(age<0||age>=1)continue;
            int c=Math.round(m.shade*(1-.34f*age)),alpha=(int)(m.alpha*Math.min(1,(1-age)/.28f));
            if(alpha<2)continue;
            if(vc==null)vc=buffers.getBuffer(Batch.PAPER);
            int light=LevelRenderer.getLightColor(current,m.lightPos);
            float bx=(float)(m.x-eye.x),by=(float)(m.y-eye.y),bz=(float)(m.z-eye.z);
            float[] v=m.vertices;
            for(int k=0;k<v.length;k+=4)vc.addVertex(mat,bx+v[k],by,bz+v[k+1]).setColor(c,c,c,alpha)
                .setUv(v[k+2],v[k+3]).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(0,1,0);
        }
        if(vc!=null)buffers.endBatch(Batch.PAPER);
    }
}



