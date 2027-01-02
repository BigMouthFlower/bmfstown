package com.bmf.bmfstown.client.combat;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.config.RaidHudConfig;
import com.bmf.bmfstown.entity.Resident;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;

import java.util.*;

/** Short, depth-tested afterimage swept by observed sword poses, not a simulated hitbox. */
@EventBusSubscriber(modid=BmfTown.MOD_ID,value=Dist.CLIENT)
public final class BladeRibbon {
    private static final Map<UUID,Stroke> strokes=new LinkedHashMap<>();
    private BladeRibbon(){}
    private static final class Stroke {
        final long start; final int id;
        final ArrayDeque<Pair> samples=new ArrayDeque<>();
        Stroke(long start,int id){this.start=start;this.id=id;}
    }
    private record Pair(double time,Vec3 inner,Vec3 tip){}
    static void clear(){strokes.clear();}
    static void start(Resident r,long tick){
        if(strokes.size()>=128&&!strokes.containsKey(r.getUUID()))strokes.remove(strokes.keySet().iterator().next());
        strokes.put(r.getUUID(),new Stroke(tick,r.getId()));
    }
    static boolean active(Resident r){return strokes.containsKey(r.getUUID());}
    static void tick(long t){strokes.values().removeIf(s->t<s.start||t>s.start+10);}
    static void hand(Resident r,Vec3 grip,Vec3 tip){
        var s=strokes.get(r.getUUID());
        if(s==null||s.id!=r.getId())return;
        var mc=Minecraft.getInstance(); if(mc.level==null||mc.isPaused())return;
        double t=mc.level.getGameTime()+mc.getTimer().getGameTimeDeltaPartialTick(false);
        if(t<s.start||t>s.start+8||tip.distanceToSqr(r.position())>12||grip.distanceToSqr(tip)>4)return;
        var q=s.samples;Pair last=q.peekLast();
        if(last!=null){
            if(t<last.time||t-last.time>1.6||last.tip.distanceToSqr(tip)>2.6){q.clear();}
            else if(t-last.time<.18||last.tip.distanceToSqr(tip)<.0009)return;
        }
        while(q.size()>=9)q.removeFirst();
        q.addLast(new Pair(t,grip.lerp(tip,.69),tip));
    }
    @SubscribeEvent public static void render(RenderLevelStageEvent e){
        if(strokes.isEmpty()||e.getStage()!=RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS||!CombatEffects.shown())return;
        var mc=Minecraft.getInstance();if(mc.level==null)return;
        double t=mc.level.getGameTime()+e.getPartialTick().getGameTimeDeltaPartialTick(false);
        var buf=mc.renderBuffers().bufferSource();var type=RenderType.debugQuads();
        var eye=e.getCamera().getPosition();var model=e.getPoseStack().last().pose();
        VertexConsumer v=null;
        for(var entry:strokes.entrySet()){
            var s=entry.getValue();var resident=mc.level.getEntity(s.id);
            if(!(resident instanceof Resident r)||r.isInvisible()||!r.getUUID().equals(entry.getKey())||r.distanceToSqr(eye)>48*48)continue;
            Pair prev=null;
            for(var next:s.samples){
                double age=t-next.time;
                if(age<0||age>1.8){prev=null;continue;}
                if(prev!=null){
                    var a=prev.inner;var b=prev.tip;var c=next.tip;var d=next.inner;
                    double motion=b.distanceTo(c)/Math.max(.16,next.time-prev.time);
                    if(motion>.065){
                        int alpha=(int)(Math.min(74,46*RaidHudConfig.INTENSITY.get())*(1-age/1.8)*Math.min(1,motion/.4));
                        if(alpha>1){
                            if(v==null)v=buf.getBuffer(type);
                            vertex(v,model,eye,a,alpha/4);vertex(v,model,eye,b,alpha);vertex(v,model,eye,c,alpha);vertex(v,model,eye,d,alpha/4);
                        }
                    }
                }
                prev=next;
            }
        }
        if(v!=null)buf.endBatch(type);
    }
    private static void vertex(VertexConsumer v,Matrix4f matrix,Vec3 eye,Vec3 p,int alpha){
        v.addVertex(matrix,(float)(p.x-eye.x),(float)(p.y-eye.y),(float)(p.z-eye.z)).setColor(210,224,230,alpha);
    }
}