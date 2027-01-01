package com.bmf.bmfstown.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.joml.Matrix4f;

import java.util.*;

/** One strip per chunk column and block elevation, so opening a slice only changes the draw list. */
final class AtlasMeshes implements AutoCloseable {
    record Key(int x, int y, int z) {
        static Key at(BlockPos p) {return new Key(p.getX() >> 4,p.getY(),p.getZ() >> 4);}
    }
    record Tile(BlockState state, ModelData data, int light) {}
    private static final class Strip {
        int minX,maxX,minZ,maxZ;
        final Map<BlockPos,Tile> blocks=new LinkedHashMap<>();
        final Map<RenderType,VertexBuffer> layers=new IdentityHashMap<>();
        void release(){for(var b:layers.values())b.close();layers.clear();}
    }
    private final Map<Key, Strip> strips=new LinkedHashMap<>();
    private final Set<Key> dirty=new LinkedHashSet<>();
    private final RandomSource random=RandomSource.create(0L);
    long rebuilds,drawCalls;
    void set(BlockPos p, Tile tile){
        Key k=Key.at(p);Strip s=strips.get(k);
        if(s==null && tile==null)return;
        if(s==null){s=new Strip();strips.put(k,s);}
        Tile previous=tile==null?s.blocks.remove(p):s.blocks.put(p,tile);
        if(!Objects.equals(previous,tile)){
            dirty.add(k);
            if(previous!=null || tile==null)for(var face:net.minecraft.core.Direction.values()){
                Key neighbour=Key.at(p.relative(face));if(strips.containsKey(neighbour))dirty.add(neighbour);
            }
        }
    }
    void forgetChunk(int x,int z){
        var it=strips.entrySet().iterator();while(it.hasNext()){
            var e=it.next();if(e.getKey().x!=x || e.getKey().z!=z)continue;
            e.getValue().release();dirty.remove(e.getKey());it.remove();
        }
    }
    void rebuild(ClientLevel level){
        long end=System.nanoTime()+2_000_000;
        var it=dirty.iterator();
        while(it.hasNext()){
            var key=it.next(); it.remove();var s=strips.get(key);s.release();
            if(s.blocks.isEmpty()){strips.remove(key);continue;}
            if(level.getChunkSource().getChunkNow(key.x,key.z)==null)continue;
            s.minX=s.minZ=Integer.MAX_VALUE;s.maxX=s.maxZ=Integer.MIN_VALUE;
            for(var p:s.blocks.keySet()){s.minX=Math.min(s.minX,p.getX());s.maxX=Math.max(s.maxX,p.getX()+1);
                s.minZ=Math.min(s.minZ,p.getZ());s.maxZ=Math.max(s.maxZ,p.getZ()+1);}
            bake(level,s);rebuilds++;
            if(System.nanoTime()>=end)break;
        }
    }
    private void bake(ClientLevel level,Strip s){
        var dispatcher=Minecraft.getInstance().getBlockRenderer();
        var bytes=new IdentityHashMap<RenderType,ByteBufferBuilder>();
        var builders=new IdentityHashMap<RenderType,BufferBuilder>();
        java.util.function.Function<RenderType,BufferBuilder> buffer=t->builders.computeIfAbsent(t,
            unused->{var b=new ByteBufferBuilder(32768);bytes.put(t,b);return new BufferBuilder(b,t.mode(),t.format());});
        try{
            PoseStack pose=new PoseStack();
            for(var e:s.blocks.entrySet()){
                var p=e.getKey();var t=e.getValue();var st=t.state;
                // Both liquid tessellation and solid vertices use coordinates relative to the same 16-cube.
                if(!st.getFluidState().isEmpty()){
                    var layer=ItemBlockRenderTypes.getRenderLayer(st.getFluidState());
                    dispatcher.renderLiquid(p,level,buffer.apply(layer),st,st.getFluidState());
                }
                if(st.getRenderShape()!=RenderShape.MODEL)continue;
                var model=dispatcher.getBlockModel(st);
                var data=model.getModelData(level,p,st,t.data);
                long seed=st.getSeed(p);random.setSeed(seed);
                pose.pushPose();
                try{
                    pose.translate(SectionPos.sectionRelative(p.getX()),SectionPos.sectionRelative(p.getY()),SectionPos.sectionRelative(p.getZ()));
                    for(var layer:model.getRenderTypes(st,random,data)){
                        // Preserve the exposed cross-section, including the underside of overhangs.
                        dispatcher.renderBatched(st,p,level,pose,buffer.apply(layer),false,random,data,layer);
                    }
                }finally{pose.popPose();}
            }
            for(var e:builders.entrySet()){
                var mesh=e.getValue().build();
                if(mesh==null)continue;
                var v=new VertexBuffer(VertexBuffer.Usage.STATIC);
                v.bind();v.upload(mesh);s.layers.put(e.getKey(),v);
            }
        }finally{VertexBuffer.unbind();bytes.values().forEach(ByteBufferBuilder::close);}
    }
    static final class Fit {
        final double ca,sa,cb,sb;
        double left=Double.POSITIVE_INFINITY,right=Double.NEGATIVE_INFINITY,bottom=Double.POSITIVE_INFINITY,top=Double.NEGATIVE_INFINITY,near=Double.POSITIVE_INFINITY,far=Double.NEGATIVE_INFINITY;
        Fit(double a,double b){ca=Math.cos(a);sa=Math.sin(a);cb=Math.cos(b);sb=Math.sin(b);}
        void add(double x,double y,double z,double X,double Y,double Z){
            // An AABB's projected extrema lie at its corners. Evaluate them via center and absolute basis.
            double cx=(x+X)*.5,cy=(y+Y)*.5,cz=(z+Z)*.5;
            double hw=(X-x)*.5,hh=(Y-y)*.5,hd=(Z-z)*.5;
            double u=ca*cx+sa*cz, d=-sa*cx+ca*cz, v=cb*cy-sb*d, t=sb*cy+cb*d;
            double eu=Math.abs(ca)*hw+Math.abs(sa)*hd, ed=Math.abs(sa)*hw+Math.abs(ca)*hd;
            double ev=Math.abs(cb)*hh+Math.abs(sb)*ed, et=Math.abs(sb)*hh+Math.abs(cb)*ed;
            left=Math.min(left,u-eu);right=Math.max(right,u+eu);bottom=Math.min(bottom,v-ev);top=Math.max(top,v+ev);
            near=Math.min(near,t-et);far=Math.max(far,t+et);
        }
        boolean valid(){return right>=left;}
    }
    void bounds(List<net.minecraft.world.phys.AABB> bounds,int bx,int by,int bz,int low,int high,java.util.function.IntToDoubleFunction spread){
        for(var e:strips.entrySet()){
            var s=e.getValue();int iy=e.getKey().y;
            if(s.layers.isEmpty() || iy<low || iy>high)continue;
            double y=iy-by+spread.applyAsDouble(iy);
            bounds.add(new net.minecraft.world.phys.AABB(s.minX-bx,y,s.minZ-bz,s.maxX-bx,y+1,s.maxZ-bz));
        }
    }
    int strips(){return strips.size();}
    int backlog(){return dirty.size();}
    void paint(ClientLevel level, Matrix4f view, int baseX,int baseY,int baseZ,int low,int high,java.util.function.IntToDoubleFunction explode){
        var projection=RenderSystem.getProjectionMatrix();
        float oldStart=RenderSystem.getShaderFogStart(),oldEnd=RenderSystem.getShaderFogEnd();
        RenderSystem.setShaderFogStart(1_000_000);RenderSystem.setShaderFogEnd(2_000_000);
        try{
            Matrix4f m=new Matrix4f();
            for(var layer:RenderType.chunkBufferLayers()){
                var draw=layer==RenderType.translucent()?RenderType.translucentMovingBlock():layer;
                draw.setupRenderState();
                try{
                    for(var e:strips.entrySet()){
                        var k=e.getKey();
                        if(k.y<low || k.y>high || level.getChunkSource().getChunkNow(k.x,k.z)==null)continue;
                        var v=e.getValue().layers.get(layer);if(v==null)continue;
                        m.set(view).translate((k.x<<4)-baseX,(float)((k.y&~15)-baseY+explode.applyAsDouble(k.y)),(k.z<<4)-baseZ);
                        v.bind();v.drawWithShader(m,projection,Objects.requireNonNull(RenderSystem.getShader()));drawCalls++;
                    }
                }finally{VertexBuffer.unbind();draw.clearRenderState();}
            }
        }finally{RenderSystem.setShaderFogStart(oldStart);RenderSystem.setShaderFogEnd(oldEnd);}
    }
    public void close(){for(var s:strips.values())s.release();strips.clear();dirty.clear();}
}