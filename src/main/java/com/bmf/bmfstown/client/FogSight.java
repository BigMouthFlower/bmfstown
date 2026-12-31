package com.bmf.bmfstown.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector4f;

/** Framing uses the real render view, not the entity look vector or a fixed FOV.
 * Only reliably opaque shapes can hide a placement. Glass, liquids and cutout leaves
 * must not be treated like a full opaque cube just because they have a collision. */
final class FogSight {
    private final ClientLevel world;
    private final LocalPlayer owner;
    private final Vec3 eye;
    private final Matrix4f clip;
    private final Frustum frustum;
    FogSight(RenderLevelStageEvent e,ClientLevel world,LocalPlayer owner){
        this.world=world;this.owner=owner;eye=e.getCamera().getPosition();
        clip=new Matrix4f(e.getProjectionMatrix()).mul(e.getModelViewMatrix());
        frustum=new Frustum(e.getModelViewMatrix(),e.getProjectionMatrix());
        frustum.prepare(eye.x,eye.y,eye.z);
    }
    private Vector4f project(Vec3 v){
        return clip.transform(new Vector4f((float)(v.x-eye.x),(float)(v.y-eye.y),(float)(v.z-eye.z),1));
    }
    private static boolean screen(Vector4f p){
        return p.w>0 && p.z>=-p.w && p.z<=p.w && Math.abs(p.x)<=p.w && Math.abs(p.y)<=p.w;
    }
    boolean central(Vec3 p){Vector4f v=project(p);return screen(v) && Math.abs(v.x)<.80*v.w;}
    private boolean line(Vec3 end){
        return world.clip(new ClipContext(eye,end,ClipContext.Block.VISUAL,ClipContext.Fluid.NONE,owner){
            @Override public VoxelShape getBlockShape(BlockState state,BlockGetter level,BlockPos pos){
                if(!state.canOcclude())return Shapes.empty();
                return state.getOcclusionShape(level,pos);
            }
        }).getType()==HitResult.Type.MISS;
    }
    private static AABB box(int s,Vec3 f){
        double r=s==2?.35:.51; return new AABB(f.x-r,f.y+(s==2?1.53:.01),f.z-r,f.x+r,f.y+(s==2?1.72:1.98),f.z+r);
    }
    boolean hidden(int s,Vec3 f){
        if(eye.distanceToSqr(f.add(0,1.60,0))<.45*.45)return false;
        if(!frustum.isVisible(box(s,f)))return true;
        // Choose off-camera first; when partly inside the frustum require actual cover across
        // the silhouette. A point outside the viewport isn't enough to hide an entire person.
        Vec3 target=owner.position().subtract(f);
        float yaw=(float)Math.toDegrees(Math.atan2(-target.x,target.z));
        return !samples(s,f,false,yaw);
    }
    boolean visible(int s,Vec3 f,float yaw){return frustum.isVisible(box(s,f)) && samples(s,f,true,yaw);}
    private boolean samples(int scene,Vec3 f,boolean onScreen,float fixedYaw){
        double dx=eye.x-f.x,dz=eye.z-f.z,n=Math.max(.0001,Math.hypot(dx,dz));
        double x=dz/n,z=-dx/n;
        if(scene==2){
            // Actual four nontransparent mask texels on the front player head face (wide-arm PLAYER, 15/16 scale).
            double a=Math.toRadians(fixedYaw),fx=-Math.sin(a),fz=Math.cos(a);
            final double unit=.9375/16.0,depth=4*unit;
            Vec3 front=f.add(fx*depth,(1.501+3.5/16)*.9375,fz*depth);
            if(onScreen && (eye.x-front.x)*fx+(eye.z-front.z)*fz<=0)return false;
            for(double pixel:EYE_X){
                Vec3 q=front.add(fz*pixel*unit,0,-fx*pixel*unit);
                if((!onScreen || screen(project(q))) && line(q))return true;
            }
            return false;
        }
        // In projection the standing model is narrower at its head and feet than its shoulders.
        for(int row=0;row<5;row++){
            double h=HEIGHT[row],w=onScreen?WIDTH[row]:.46;
            for(int col=0;col<3;col++){
                double off=col==0?0:col==1?-w:w;
                Vec3 q=f.add(x*off,h,z*off);
                if((!onScreen || screen(project(q))) && line(q))return true;
            }
        }
        return false;
    }
    private static final double[] EYE_X={-2.5,-1.5,1.5,2.5};
    private static final double[] HEIGHT={1.65,1.83,1.22,.67,.09};
    private static final double[] WIDTH={.18,.18,.32,.19,.16};
}
