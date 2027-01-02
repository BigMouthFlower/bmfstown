package com.bmf.bmfstown.client.combat;

import com.bmf.bmfstown.entity.Resident;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.animation.AnimationChannel;
import net.minecraft.client.animation.AnimationDefinition;
import net.minecraft.client.animation.KeyframeAnimations;
import net.minecraft.client.model.HierarchicalModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Samples clips in model space; resolves one connected pose for skin, both armor meshes and held items. */
public final class HumanoidRig extends HierarchicalModel<Resident> {
    private static final String[] NAMES={"head","body","right_arm","left_arm","right_leg","left_leg","pelvis"};
    private static final int CHEST=1, RLEG=4, LLEG=5, PELVIS=6;
    // The cube's lower centre is the waist, 12 model pixels below its vanilla shoulder-height pivot.
    private static final float TORSO=12f, LEG=12f;
    private final ModelPart[] target, delta=new ModelPart[NAMES.length];
    private final ModelPart root=new ModelPart(List.of(),Map.of());
    private final Vector3f[] pos=new Vector3f[6], rot=new Vector3f[6], feet={new Vector3f(),new Vector3f()};
    private final Vector3f tmp=new Vector3f(), joint=new Vector3f(), hip=new Vector3f(), waist=new Vector3f(),
            travel=new Vector3f(), twist=new Vector3f(), ray=new Vector3f(), line=new Vector3f();
    private final Quaternionf qb=new Quaternionf(), qc=new Quaternionf(), qs=new Quaternionf(), qp=new Quaternionf(), qf=new Quaternionf();
    private boolean saddle, active, authoredHip;

    public HumanoidRig(HumanoidModel<Resident> h){
        target=new ModelPart[]{h.head,h.body,h.rightArm,h.leftArm,h.rightLeg,h.leftLeg};
        for(int i=0;i<NAMES.length;i++)delta[i]=new ModelPart(List.of(),Map.of());
        for(int i=0;i<6;i++){pos[i]=new Vector3f();rot[i]=new Vector3f();}
    }
    @Override public ModelPart root(){return root;}
    @Override public Optional<ModelPart> getAnyDescendantWithName(String name){
        for(int i=0;i<NAMES.length;i++)if(NAMES[i].equals(name))return Optional.of(delta[i]);
        return Optional.empty();
    }
    @Override public void setupAnim(Resident r,float a,float b,float c,float d,float e){}
    void upperBodyOnSaddle(boolean value){saddle=value;}
    public void resetBase(){active=false;saddle=false;authoredHip=false;travel.zero();twist.zero();for(ModelPart p:target)p.resetPose();}
    private void begin(){
        if(active)return;
        active=true;
        for(int i=0;i<6;i++){
            ModelPart p=target[i];pos[i].set(p.x,p.y,p.z);rot[i].set(p.xRot,p.yRot,p.zRot);
            if(i>=RLEG)feet[i-RLEG].set(0,LEG*p.yScale,0).rotate(orient(qf,p)).add(pos[i]);
        }
    }
    private static Quaternionf orient(Quaternionf q,ModelPart p){return q.rotationZYX(p.zRot,p.yRot,p.xRot);}
    float torsoPitch(){return target[CHEST].xRot;}
    float torsoRoll(){return target[CHEST].zRot;}
    void impactLean(float pitch,float roll,float yaw){
        if(pitch==0 && roll==0 && yaw==0)return;
        begin(); ModelPart p=target[CHEST];p.xRot+=pitch;p.zRot+=roll;p.yRot+=yaw;
    }
    void apply(AnimationDefinition clip,long ms,float weight,boolean mirror,boolean replace){apply(clip,ms,weight,mirror,replace,-1,1);}
    void apply(AnimationDefinition clip,long ms,float w,boolean mirror,boolean replace,int protectedArm,float armInfluence){
        if(w<=0)return;
        begin();for(ModelPart p:delta)p.resetPose();
        KeyframeAnimations.animate(this,clip,ms,1f,tmp);
        float sign=mirror?-1f:1f;
        for(int i=0;i<NAMES.length;i++){
            var channels=clip.boneAnimations().get(NAMES[i]);
            if(channels==null)continue;
            ModelPart key=delta[i];
            if(i==PELVIS){
                if(!saddle){
                    authoredHip=true;
                    if(replace){travel.mul(1f-w);twist.mul(1f-w);}
                    travel.add(sign*key.x*w,key.y*w,key.z*w);
                    twist.add(key.xRot*w,sign*key.yRot*w,sign*key.zRot*w);
                }
                continue;
            }
            int j=mirror && i>=2?i^1:i;
            if(saddle && j>=RLEG)continue;
            ModelPart p=target[j];float wr=j==protectedArm?w*armInfluence:w;
            if(replace && j>=1 && j<=3){
                for(var c:channels)if(c.target()==AnimationChannel.Targets.ROTATION){
                    float keep=1-wr;p.xRot*=keep;p.yRot*=keep;p.zRot*=keep;break;
                }
            }
            p.xRot+=key.xRot*wr;p.yRot+=sign*key.yRot*wr;p.zRot+=sign*key.zRot*wr;
            if(saddle)continue;
            // Positions of connected bones are derived below. Legacy upper/leg offsets were
            // compensations for independent vanilla pivots, not extra translations of a joint.
            p.xScale*=1+w*(key.xScale-1);p.yScale*=1+w*(key.yScale-1);p.zScale*=1+w*(key.zScale-1);
        }
    }

    /** Run once after all blends; no game entity, bounding box, navigation or equipment is mutated. */
    public void connect(){
        if(!active)return;
        ModelPart body=target[CHEST];Vector3f br=rot[CHEST];
        qb.rotationZYX(br.z,br.y,br.x);orient(qc,body);
        // Keep vanilla crouch/gait mounting and the actual baked classic/slim joint offsets.
        waist.set(0,TORSO,0).rotate(qb).add(pos[CHEST]);
        if(!saddle && !authoredHip){
            float dx=body.xRot-br.x,dy=body.yRot-br.y,dz=body.zRot-br.z;
            travel.set((float)Math.sin(dz)*.8f,0,-(float)Math.sin(dx)*1.2f);
            twist.set(dx*.12f,dy*.34f,dz*.16f);
        }
        hip.set(waist).add(travel);
        qp.rotationZYX(twist.z,twist.y,twist.x);
        // In the shipped flat mesh legs swivel about the top and the chest about the top.
        // Rebase the chest about its *bottom* instead. Skin geometry and UVs remain unchanged.
        joint.set(0,TORSO*body.yScale,0).rotate(qc);
        body.setPos(hip.x-joint.x,hip.y-joint.y,hip.z-joint.z);
        qs.set(qb).conjugate();qc.mul(qs,qs);
        for(int i=0;i<=3;i++){
            if(i==CHEST)continue;
            ModelPart p=target[i];joint.set(pos[i]).sub(pos[CHEST]).rotate(qs);
            if(i==2 || i==3){
                // The vanilla arm pivots are one pixel outside the outline. As the upper
                // arm turns about that pivot, carry its inner shoulder contact, not empty air.
                float side=i==2?1f:-1f;
                tmp.set(side,0,0).rotate(newBase(i));
                tmp.rotate(qs);ray.set(side,0,0).rotate(orient(qf,p));joint.add(tmp.sub(ray));
            }
            p.setPos(body.x+joint.x,body.y+joint.y,body.z+joint.z);
        }
        if(saddle)return;
        previousDown.set(0,1,0).rotate(qb); down.set(0,1,0).rotate(qc);
        for(int i=RLEG;i<=LLEG;i++){
            ModelPart leg=target[i];
            joint.set(pos[i]).sub(waist);
            float depth=joint.dot(previousDown);
            joint.rotate(qp);
            // Bridge the two socket planes with a fraction of the torso roll. The rest of
            // the rotation belongs to the hips; preserve the original crouched-mesh overlap.
            joint.fma(.40f*(depth-joint.dot(down)),down).add(hip);
            leg.setPos(joint.x,joint.y,joint.z);
            // Aim the rigid voxel shin back to its incoming animated sole. A moving
            // foot keeps the vanilla step; a planted foot remains planted in model space.
            line.set(feet[i-RLEG]).sub(joint);float len=line.length();
            if(len<.001f)continue;
            line.div(len);
            orient(qf,leg);ray.set(0,1,0).rotate(qf);
            qpForFoot.rotationTo(ray,line).mul(qf).getEulerAnglesZYX(tmp);
            leg.xRot=tmp.x;leg.yRot=tmp.y;leg.zRot=tmp.z;
            // Vanilla has no knee joint. A small axial compression/extension models a
            // bent support leg without popping its foot or altering its width/equipment.
            leg.yScale=Math.max(.91f,Math.min(1.09f,len/LEG));
        }
    }
    private final Vector3f down=new Vector3f(), previousDown=new Vector3f();
    private final Quaternionf qpForFoot=new Quaternionf();
    private Quaternionf newBase(int i){Vector3f r=rot[i];return qf.rotationZYX(r.z,r.y,r.x);}
}