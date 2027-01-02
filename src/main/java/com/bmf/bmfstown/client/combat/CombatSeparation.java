package com.bmf.bmfstown.client.combat;

import com.bmf.bmfstown.client.ClientSkinCatalog;
import com.bmf.bmfstown.client.ResidentModel;
import com.bmf.bmfstown.client.combat.physics.CombatBodies;
import com.bmf.bmfstown.client.combat.physics.CombatBodies.Segment;
import com.bmf.bmfstown.client.combat.physics.CombatFlight;
import com.bmf.bmfstown.entity.CombatHit;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.network.CombatDismemberCue;
import com.bmf.bmfstown.BmfTown;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Client-thread pose observations, never injury state. A cue needs the actual recently
 * rendered subject; journal portraits, unloaded subjects and stale poses are not used. */
@net.neoforged.fml.common.EventBusSubscriber(modid=BmfTown.MOD_ID,value=net.neoforged.api.distmarker.Dist.CLIENT)
public final class CombatSeparation {
    @net.neoforged.bus.api.SubscribeEvent
    public static void unload(net.neoforged.neoforge.event.level.LevelEvent.Unload event){
        if(event.getLevel() instanceof ClientLevel){FRAMES.clear();SEEN.clear();}
    }
    private CombatSeparation(){}
    private static final Segment[] PARTS=Segment.values();
    private static final WeakHashMap<LivingEntity,Frame> FRAMES=new WeakHashMap<>();
    private static final Map<UUID,Long> SEEN=new HashMap<>();
    private static final ResourceLocation FALLBACK_TEXTURE=
            ResourceLocation.withDefaultNamespace("textures/entity/zombie/zombie.png");
    private static final ModelPart SNAPSHOT_ROOT=
            LayerDefinition.create(HumanoidModel.createMesh(new CubeDeformation(0F),0F),64,64).bakeRoot();
    private static final class Frame {
        final Matrix4f[] bone=new Matrix4f[PARTS.length], hand={new Matrix4f(),new Matrix4f()};
        final int[] hidden=new int[PARTS.length];
        int gearMask,tick=-999,allHiddenUntil=-999;
        boolean slim;
        ResourceLocation skin;
        Vec3 origin=Vec3.ZERO;
        double bx,by,bz,bladeTime=-9999;
        final double[] times=new double[16];
        final Vec3[] motion=new Vec3[16];
        int cursor;
        final java.lang.ref.WeakReference<LivingEntity> owner;
        Frame(LivingEntity entity){
            owner=new java.lang.ref.WeakReference<>(entity);
            for(int i=0;i<bone.length;i++)bone[i]=new Matrix4f();
        }
    }
    private static Frame frame(LivingEntity entity){
        if(entity==null)return null;
        Frame f=FRAMES.get(entity);
        return f!=null && f.owner.get()==entity ? f:null;
    }
    private static Frame mutableFrame(LivingEntity entity){
        Frame f=frame(entity);
        if(f==null){f=new Frame(entity);FRAMES.put(entity,f);}
        return f;
    }
    private static ModelPart part(HumanoidModel<?> m,Segment s){
        return switch(s){case HEAD->m.head;case TORSO->m.body;case LEFT_ARM->m.leftArm;case RIGHT_ARM->m.rightArm;case LEFT_LEG->m.leftLeg;case RIGHT_LEG->m.rightLeg;};
    }
    static void observe(Resident r,ResidentModel model,Matrix4f relative,float partial,boolean slim,ResourceLocation skin){
        Frame f=frame(r);if(f==null){FRAMES.remove(r);f=new Frame(r);FRAMES.put(r,f);}
        f.origin=r.getPosition(partial); f.tick=r.tickCount; f.slim=slim; f.skin=skin; f.gearMask=0;
        for(Segment seg:PARTS){
            ModelPart p=part(model,seg);
            f.bone[seg.ordinal()].set(relative).translate(p.x/16,p.y/16,p.z/16)
                .rotateZYX(p.zRot,p.yRot,p.xRot).scale(p.xScale,p.yScale,p.zScale);
        }
    }
    static void observeHand(Resident r,HumanoidArm side,Matrix4f relative){
        Frame f=frame(r);if(f==null)return;
        int i=side==HumanoidArm.LEFT?0:1; f.hand[i].set(relative); f.gearMask|=1<<i;
    }
    static void observeTip(Resident r,float pt,Vector3f local){
        Frame f=frame(r);if(f==null)return;
        double t=r.tickCount+pt,dt=t-f.bladeTime;
        if(dt<=.001 && dt>=0)return; // multiple draws of the same game instant
        if(dt>.001&&dt<=2){
            double x=(local.x-f.bx)/dt,y=(local.y-f.by)/dt,z=(local.z-f.bz)/dt;
            double sq=x*x+y*y+z*z;
            if(sq>.003&&sq<25){int i=f.cursor++ & 15;f.times[i]=t;f.motion[i]=new Vec3(x,y,z);}
        }else java.util.Arrays.fill(f.motion,null);
        f.bx=local.x;f.by=local.y;f.bz=local.z;f.bladeTime=t;
    }
    // The latest frame may already be recoiling. Prefer the strongest recent sample in the stroke plane.
    private static Vec3 contact(Frame f,LivingEntity attacker,Vec3 forward,CombatFlight.Stroke stroke){
        if(f==null||attacker==null)return Vec3.ZERO;
        Vec3 along=forward.normalize(),side=new Vec3(-along.z,0,along.x).normalize();
        Vec3 best=Vec3.ZERO;double top=0;
        for(int i=0;i<f.motion.length;i++){
            Vec3 v=f.motion[i];if(v==null)continue;
            double age=attacker.tickCount-f.times[i];if(age< -1||age>3)continue;
            double across=Math.abs(v.dot(side)),down=Math.max(0,-v.y);
            double score=switch(stroke){
                case OVERHEAD -> down;
                case DIAGONAL -> {
                    // Reject a fast lift away from the victim: that is the backswing.
                    double reach=v.dot(along);
                    if(v.y>.035 || (reach<-.05 && down<.12)) yield 0;
                    yield down*.85+across*.55+Math.max(0,reach)*.32;
                }
                case HORIZONTAL -> across;
                case QUICK -> across+.5*Math.max(0,v.dot(along));
                case THRUST -> v.dot(along);
            };
            score*=1-.12*Math.max(0,age);
            if(score>top){top=score;best=v;}
        }
        return best;
    }
    private static Vec3 point(Frame f,Matrix4f m,float x,float y,float z){
        Vector3f v=m.transformPosition(x/16,y/16,z/16,new Vector3f());
        return f.origin.add(v.x,v.y,v.z);
    }
    private static Frame fresh(LivingEntity e){
        Frame f=frame(e); return f!=null&&!e.isRemoved()&&e.tickCount-f.tick>=0&&e.tickCount-f.tick<=2?f:null;
    }
    /** Proximal attachment of the animated part; null if no recent in-world observation. */
    public static Vec3 socket(LivingEntity entity,Segment seg){
        Frame f=fresh(entity);return f==null?null:point(f,f.bone[seg.ordinal()],0,0,0);
    }
    /** Current upper chest, including the final world/pose transform (not a hitbox). */
    public static Vec3 chest(LivingEntity entity){
        Frame f=fresh(entity);return f==null?null:point(f,f.bone[Segment.TORSO.ordinal()],0,4.5f,-1.8f);
    }
    /** Local offsets use blocks in model axes (+Y toward feet); return null for stale draws. */
    public static Vec3 anchor(LivingEntity entity,Segment seg,Vec3 offset){
        Frame f=fresh(entity);if(f==null)return null;
        return point(f,f.bone[seg.ordinal()],(float)(16*offset.x),(float)(16*offset.y),(float)(16*offset.z));
    }
    /** Inverse of anchor, for attaching a cosmetic contact estimate to a moving torso. */
    public static Vec3 local(LivingEntity entity,Segment seg,Vec3 worldPos){
        Frame f=fresh(entity);if(f==null)return null;
        Vec3 d=worldPos.subtract(f.origin);
        Vector3f v=new Matrix4f(f.bone[seg.ordinal()]).invert().transformPosition((float)d.x,(float)d.y,(float)d.z,new Vector3f());
        return new Vec3(v.x,v.y,v.z);
    }
    public static boolean hidden(Resident r,Segment seg){
        Frame f=frame(r);return f!=null&&f.hidden[seg.ordinal()]>r.tickCount;
    }
    /** Return previously visible parts to restore after this draw; never set entity flags. */
    public static int mask(Resident r,HumanoidModel<?> m){
        Frame f=frame(r);if(f==null)return 0;
        int bits=0;
        for(Segment seg:PARTS){
            if(f.hidden[seg.ordinal()]<=r.tickCount)continue;
            ModelPart p=part(m,seg);if(p.visible){bits|=1<<seg.ordinal();p.visible=false;}
            if(seg==Segment.HEAD&&m.hat.visible){bits|=1<<6;m.hat.visible=false;}
        }
        return bits;
    }
    public static void unmask(HumanoidModel<?> m,int bits){
        if(bits==0)return;
        for(Segment s:PARTS)if((bits&(1<<s.ordinal()))!=0)part(m,s).visible=true;
        if((bits&64)!=0)m.hat.visible=true;
    }
    public static void restore(Resident r){Frame f=frame(r);if(f!=null)java.util.Arrays.fill(f.hidden,0);}
    /** True while the whole body is represented by a separated composite and must not also draw itself. */
    public static boolean bodyHidden(Resident r){
        Frame f=frame(r);return f!=null&&f.allHiddenUntil>r.tickCount;
    }
    public static void hideBody(Resident r,int ticks){
        if(r==null)return;
        Frame f=mutableFrame(r);
        f.allHiddenUntil=Math.max(f.allHiddenUntil,r.tickCount+Math.max(0,ticks));
    }
    private static void hidePart(LivingEntity r,Segment seg,int ticks){
        if(r==null||seg==null)return;
        Frame f=mutableFrame(r);
        f.hidden[seg.ordinal()]=Math.max(f.hidden[seg.ordinal()],r.tickCount+Math.max(0,ticks));
    }
    private static Matrix4f localPart(Frame f,Segment seg,float[] center,Vec3 pivot){
        Matrix4f m=new Matrix4f().translation((float)(f.origin.x-pivot.x),(float)(f.origin.y-pivot.y),(float)(f.origin.z-pivot.z));
        m.mul(f.bone[seg.ordinal()]);
        m.translate(center[0]/16f,center[1]/16f,center[2]/16f);
        return m;
    }
    private static float[] cubeCenter(Segment seg,boolean slim){
        return switch(seg){
            case HEAD -> new float[]{0,-4,0};
            case TORSO -> new float[]{0,6,0};
            case LEFT_ARM -> new float[]{slim? .5f : 1f,4,0};
            case RIGHT_ARM -> new float[]{slim? -.5f : -1f,4,0};
            case LEFT_LEG,RIGHT_LEG -> new float[]{0,6,0};
        };
    }
    /** Snapshot of equipment/pose sent by the server; independent of the dying entity. */
    private record Rig(Frame frame,Resident live,Vec3 origin,Vec3 motion,float yaw,boolean leftHanded,
                       ItemStack head,ItemStack chest,ItemStack legs,ItemStack feet,
                       ItemStack main,ItemStack off){
        ItemStack armor(EquipmentSlot slot){
            return switch(slot){
                case HEAD->head;case CHEST->chest;case LEGS->legs;case FEET->feet;
                case MAINHAND->main;case OFFHAND->off;default->ItemStack.EMPTY;
            };
        }
    }
    private static ItemStack capture(LivingEntity entity,EquipmentSlot slot){
        ItemStack stack=entity.getItemBySlot(slot);
        return stack.isEmpty()?ItemStack.EMPTY:stack.copyWithCount(1);
    }
    private static Rig liveRig(Resident target,Frame f){
        return new Rig(f,target,f.origin,target.getDeltaMovement(),target.yBodyRot,
                target.getMainArm()==HumanoidArm.LEFT,
                capture(target,EquipmentSlot.HEAD),capture(target,EquipmentSlot.CHEST),
                capture(target,EquipmentSlot.LEGS),capture(target,EquipmentSlot.FEET),
                capture(target,EquipmentSlot.MAINHAND),capture(target,EquipmentSlot.OFFHAND));
    }
    private static ModelPart snapshotPart(Segment seg){
        return switch(seg){
            case HEAD->SNAPSHOT_ROOT.getChild("head");case TORSO->SNAPSHOT_ROOT.getChild("body");
            case LEFT_ARM->SNAPSHOT_ROOT.getChild("left_arm");case RIGHT_ARM->SNAPSHOT_ROOT.getChild("right_arm");
            case LEFT_LEG->SNAPSHOT_ROOT.getChild("left_leg");case RIGHT_LEG->SNAPSHOT_ROOT.getChild("right_leg");
        };
    }
    private static Matrix4f snapshotHand(Frame f,boolean left){
        Matrix4f h=new Matrix4f(f.bone[(left?Segment.LEFT_ARM:Segment.RIGHT_ARM).ordinal()]);
        h.translate((left?1f:-1f)*(f.slim? .5f : 1f)/16f,9f/16f,0f);
        return h;
    }
    private static Frame snapshotFrame(float x,float y,float z,float bodyYaw,ResourceLocation skin,boolean slim){
        Frame f=new Frame(null);
        f.origin=new Vec3(x,y,z);f.skin=skin;f.slim=slim;f.gearMask=3;
        Matrix4f root=new Matrix4f().scale(1f).rotateY((float)Math.toRadians(180f-bodyYaw))
                .scale(-1f,-1f,1f).translate(0f,-1.501f,0f);
        for(Segment seg:PARTS){
            ModelPart p=snapshotPart(seg);
            f.bone[seg.ordinal()].set(root).translate(p.x/16f,p.y/16f,p.z/16f)
                    .rotateZYX(p.zRot,p.yRot,p.xRot).scale(p.xScale,p.yScale,p.zScale);
        }
        f.hand[0].set(snapshotHand(f,true));
        f.hand[1].set(snapshotHand(f,false));
        return f;
    }
    private static Rig rigFor(CombatDismemberCue cue){
        ClientLevel level=Minecraft.getInstance().level;if(level==null)return null;
        Resident live=null;
        Entity entity=level.getEntity(cue.entityId());
        if(entity instanceof Resident r&&r.getUUID().equals(cue.entityUuid()))live=r;
        ResourceLocation skin=ClientSkinCatalog.locationOf(cue.skinId());
        if(skin==null)skin=FALLBACK_TEXTURE;
        boolean slim=ClientSkinCatalog.isSlim(cue.skinId());
        // Lethal cues build the separated pieces from the authoritative server snapshot so
        // they never inherit vanilla death tilt and survive later entity removal.
        Frame f=snapshotFrame(cue.posX(),cue.posY(),cue.posZ(),cue.bodyYaw(),skin,slim);
        return new Rig(f,live,f.origin,live!=null?live.getDeltaMovement():Vec3.ZERO,cue.bodyYaw(),
                cue.leftHanded(),cue.head(),cue.chest(),cue.legs(),cue.feet(),cue.mainHand(),cue.offHand());
    }
    private static Vec3 unit(float x,float y,float z){
        if(!Float.isFinite(x)||!Float.isFinite(y)||!Float.isFinite(z))return null;
        Vec3 v=new Vec3(x,y,z);if(v.lengthSqr()<1e-8)return null;return v.normalize();
    }
    private static Vec3 syntheticBlade(Vec3 look,Vec3 forward,CombatFlight.Stroke stroke,Vec3 outwardHint){
        Vec3 aim=horizontal(look,forward);if(aim.lengthSqr()<1e-6)aim=forward;
        if(aim.lengthSqr()<1e-6)aim=new Vec3(0,0,1);
        aim=aim.normalize();
        Vec3 side=new Vec3(-aim.z,0,aim.x);if(side.lengthSqr()<1e-6)side=new Vec3(1,0,0);
        side=side.normalize();
        Vec3 hint=horizontal(outwardHint,Vec3.ZERO);
        if(hint.lengthSqr()>1e-6&&hint.dot(side)<0)side=side.scale(-1);
        Vec3 blade=switch(stroke){
            case HORIZONTAL -> side.scale(.92).add(aim.scale(.12)).add(0,-.08,0);
            case DIAGONAL -> side.scale(.62).add(aim.scale(.30)).add(0,-.55,0);
            case OVERHEAD -> aim.scale(.28).add(0,-.92,0);
            case QUICK -> side.scale(.75).add(aim.scale(.20)).add(0,-.22,0);
            case THRUST -> aim;
        };
        if(blade.lengthSqr()<1e-6)blade=forward;
        return blade.lengthSqr()<1e-6?new Vec3(0,-1,0):blade.normalize();
    }
    private static CombatFlight.Stroke strokeOf(CombatHit.Action action){
        if(action==null)return CombatFlight.Stroke.DIAGONAL;
        return switch(action){
            case HORIZONTAL->CombatFlight.Stroke.HORIZONTAL;
            case OVERHEAD->CombatFlight.Stroke.OVERHEAD;
            case THRUST->CombatFlight.Stroke.THRUST;
            case QUICK->CombatFlight.Stroke.QUICK;
            case NORMAL->CombatFlight.Stroke.DIAGONAL;
        };
    }
    private static CombatFlight.Weapon flightWeapon(CombatHit.Weapon weapon){
        if(weapon==null)return CombatFlight.Weapon.OTHER;
        return switch(weapon){
            case AXE->CombatFlight.Weapon.AXE;
            case MACE->CombatFlight.Weapon.MACE;
            case SWORD->CombatFlight.Weapon.SWORD;
            default->CombatFlight.Weapon.OTHER;
        };
    }
    private static Matrix4f handMatrix(Rig rig,boolean left){
        Frame f=rig.frame;
        int i=left?0:1;
        if((f.gearMask&(1<<i))!=0&&f.hand[i].isFinite())return f.hand[i];
        return snapshotHand(f,left);
    }

    /** Receives the one authoritative lethal-dismemberment outcome; never rolls probability. */
    public static void acceptDismemberCue(CombatDismemberCue cue){
        if(cue==null)return;
        ClientLevel level=Minecraft.getInstance().level;if(level==null)return;
        Long previous=SEEN.get(cue.entityUuid());
        if(previous!=null&&cue.serial()<=previous)return;
        if(SEEN.size()>512)SEEN.clear();
        SEEN.put(cue.entityUuid(),cue.serial());
        Rig rig=rigFor(cue);if(rig==null)return;
        LivingEntity attacker=level.getEntity(cue.attackerId()) instanceof LivingEntity living?living:null;
        Vec3 dir=unit(cue.dirX(),cue.dirY(),cue.dirZ());
        if(dir==null)dir=new Vec3(0,0,1);
        Vec3 look=unit(cue.lookX(),cue.lookY(),cue.lookZ());
        if(look==null)look=dir;
        if(cue.special()==CombatHit.Special.WAIST_SEPARATION){
            bisectRig(rig,attacker,cue.action(),cue.weapon(),cue.impulse(),cue.seed(),dir,dir,look,true);
            return;
        }
        Segment segment=switch(cue.special()){
            case HEAD_SEPARATION->Segment.HEAD;
            case LEFT_ARM_SEPARATION->Segment.LEFT_ARM;
            case RIGHT_ARM_SEPARATION->Segment.RIGHT_ARM;
            case LEFT_LEG_SEPARATION->Segment.LEFT_LEG;
            case RIGHT_LEG_SEPARATION->Segment.RIGHT_LEG;
            default->null;
        };
        if(segment==null)return;
        detachRig(rig,attacker,segment,flightWeapon(cue.weapon()),strokeOf(cue.action()),
                cue.impulse(),cue.seed(),dir,look,true);
    }

    /** Waist cut: upper group (head, torso, both arms) and lower group (both legs) with independent physics. */
    public static boolean bisect(Resident target,LivingEntity attacker,CombatHit.Action action,CombatHit.Weapon weapon,
                                 float damage,long seed,Vec3 fallbackDirection){
        if(target==null||action==null||weapon==null||!Float.isFinite(damage)||damage<0||!(target.level() instanceof ClientLevel level))return false;
        Frame f=fresh(target);if(f==null||f.skin==null||bodyHidden(target))return false;
        Vec3 look=attacker!=null?attacker.getLookAngle():target.getLookAngle().reverse();
        return bisectRig(liveRig(target,f),attacker,action,weapon,damage,seed,fallbackDirection,null,look,false);
    }
    private static boolean bisectRig(Rig rig,LivingEntity attacker,CombatHit.Action action,CombatHit.Weapon weapon,
                                     float damage,long seed,Vec3 fallbackDirection,Vec3 authoritativeDir,
                                     Vec3 look,boolean worldAnchored){
        if(rig==null||action==null||weapon==null||!Float.isFinite(damage)||damage<0
                ||!(Minecraft.getInstance().level instanceof ClientLevel level))return false;
        Frame f=rig.frame;if(f==null||f.skin==null)return false;
        if(rig.live!=null&&bodyHidden(rig.live))return false;
        boolean slim=f.slim;
        Vec3 upperPivot=point(f,f.bone[Segment.TORSO.ordinal()],0,2,0);
        Vec3 waistWorld=point(f,f.bone[Segment.TORSO.ordinal()],0,12,0);
        Vec3 footL=point(f,f.bone[Segment.LEFT_LEG.ordinal()],0,12,0);
        Vec3 footR=point(f,f.bone[Segment.RIGHT_LEG.ordinal()],0,12,0);
        Vec3 lowerPivot=footL.add(footR).scale(.5d);
        Vec3 waistLocalLower=waistWorld.subtract(lowerPivot);
        Vec3 cutLocalUpper=waistWorld.subtract(upperPivot);
        ItemStack helmet=rig.armor(EquipmentSlot.HEAD),chest=rig.armor(EquipmentSlot.CHEST);
        ItemStack legs=rig.armor(EquipmentSlot.LEGS),boots=rig.armor(EquipmentSlot.FEET);
        java.util.List<CombatBodies.CompositePiece> upper=new java.util.ArrayList<>(4);
        upper.add(new CombatBodies.CompositePiece(Segment.HEAD,localPart(f,Segment.HEAD,cubeCenter(Segment.HEAD,slim),upperPivot),helmet,ItemStack.EMPTY));
        upper.add(new CombatBodies.CompositePiece(Segment.TORSO,localPart(f,Segment.TORSO,cubeCenter(Segment.TORSO,slim),upperPivot),chest,ItemStack.EMPTY));
        upper.add(new CombatBodies.CompositePiece(Segment.LEFT_ARM,localPart(f,Segment.LEFT_ARM,cubeCenter(Segment.LEFT_ARM,slim),upperPivot),chest,ItemStack.EMPTY));
        upper.add(new CombatBodies.CompositePiece(Segment.RIGHT_ARM,localPart(f,Segment.RIGHT_ARM,cubeCenter(Segment.RIGHT_ARM,slim),upperPivot),chest,ItemStack.EMPTY));
        java.util.List<CombatBodies.CompositePiece> lower=new java.util.ArrayList<>(2);
        lower.add(new CombatBodies.CompositePiece(Segment.LEFT_LEG,localPart(f,Segment.LEFT_LEG,cubeCenter(Segment.LEFT_LEG,slim),lowerPivot),legs,boots));
        lower.add(new CombatBodies.CompositePiece(Segment.RIGHT_LEG,localPart(f,Segment.RIGHT_LEG,cubeCenter(Segment.RIGHT_LEG,slim),lowerPivot),legs,boots));

        CombatFlight.Stroke stroke=strokeOf(action);
        CombatFlight.Weapon flightWeapon=flightWeapon(weapon);
        Vec3 fallback=rig.live!=null?rig.live.getLookAngle().reverse():new Vec3(0,0,1);
        Vec3 forward;
        if(authoritativeDir!=null&&finiteVec(authoritativeDir))
            forward=horizontal(authoritativeDir,horizontal(fallbackDirection,fallback));
        else if(attacker!=null&&rig.live!=null)
            forward=horizontal(rig.live.position().subtract(attacker.position()),fallback);
        else forward=horizontal(fallbackDirection,fallback);
        if(forward.lengthSqr()<1e-6)forward=new Vec3(0,0,1);
        Frame af=attacker==null?null:fresh(attacker);
        Vec3 blade=contact(af,attacker,forward,stroke);
        Vec3 sideHint=new Vec3(-forward.z,0,forward.x);
        if(blade.lengthSqr()<1e-6)blade=syntheticBlade(look!=null?look:forward,forward,stroke,sideHint);
        Vec3 outward=horizontal(blade,sideHint);
        if(outward.lengthSqr()<1e-4)outward=sideHint.normalize();
        Vec3 targetMotion=rig.motion==null?Vec3.ZERO:rig.motion;
        CombatFlight.Launch launch=new CombatFlight.Launch(flightWeapon,stroke,blade,forward,outward,targetMotion,Math.max(0,damage),seed);
        CombatFlight.Motion upperMotion=CombatFlight.upperMotion(launch);
        float strength=(float)Math.clamp(damage/18f,.22f,1f);
        CombatFlight.OnRest upperRest=rest->CombatBlood.bisectLand(level,rest.center(),strength,seed^0x2c1b3c6dL);
        boolean upperOk=CombatBodies.releaseUpper(level,upperPivot,upper,f.skin,slim,
                upperMotion.velocity(),upperMotion.angularVelocity(),cutLocalUpper,seed,CombatBlood.bisectTrail(seed),upperRest);
        Vec3 push=horizontal(forward,new Vec3(0,0,1)).scale(.85)
                .add(horizontal(blade,Vec3.ZERO).scale(.22))
                .add(horizontal(targetMotion,Vec3.ZERO).scale(.30));
        if(push.lengthSqr()<1e-5)push=forward;
        push=horizontal(push,new Vec3(0,0,1));
        boolean lowerOk=CombatBodies.releaseLower(level,lowerPivot,lower,f.skin,slim,push,targetMotion,strength,seed,waistLocalLower,null);
        if(upperOk||lowerOk){
            if(rig.live!=null)hideBody(rig.live,CombatFlight.PRESENT_TICKS+1);
            CombatBlood.bisectBurst(level,waistWorld,CombatFlight.direction(launch),strength,seed);
            for(int hand=0;hand<2;hand++){
                boolean left=hand==0;
                boolean main=(left==rig.leftHanded);
                ItemStack item=main?rig.main:rig.off;
                if(item.isEmpty())continue;
                Matrix4f h=handMatrix(rig,left);
                CombatFlight.Launch itemLaunch=new CombatFlight.Launch(flightWeapon,stroke,blade,forward,outward,
                        targetMotion,Math.max(0,damage),seed^(left?0x5f356495L:0x1b873593L));
                CombatFlight.releaseItem(level,point(f,h,0,0,0),h.getUnnormalizedRotation(new Quaternionf()).normalize(),
                        item,left?ItemDisplayContext.THIRD_PERSON_LEFT_HAND:ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,left,itemLaunch,null);
            }
            return true;
        }
        return false;
    }
    private static boolean finiteVec(Vec3 v){return v!=null&&Double.isFinite(v.x)&&Double.isFinite(v.y)&&Double.isFinite(v.z);}
    private static Vec3 horizontal(Vec3 v,Vec3 fallback){
        if(v!=null&&Double.isFinite(v.x)&&Double.isFinite(v.z)){
            var h=new Vec3(v.x,0,v.z);
            if(h.lengthSqr()>1e-5)return h.normalize();
        }
        if(fallback!=null&&Double.isFinite(fallback.x)&&Double.isFinite(fallback.z)){
            var h=new Vec3(fallback.x,0,fallback.z);
            if(h.lengthSqr()>1e-5)return h.normalize();
        }
        return Vec3.ZERO;
    }
    /** Explicit visual result only. No ordinary hit, death or weapon can implicitly call this. */
    public static boolean detach(Resident target,Resident attacker,Segment seg,CombatFlight.Weapon weapon,
                        CombatFlight.Stroke stroke,float damage,long seed){
        if(target==null||seg==null||seg==Segment.TORSO||weapon==null||stroke==null||!Float.isFinite(damage)
               ||!(target.level() instanceof ClientLevel level)||hidden(target,seg))return false;
        Frame f=fresh(target);if(f==null||f.skin==null)return false;
        Vec3 forward=attacker==null?target.getLookAngle().reverse():target.position().subtract(attacker.position());
        Vec3 look=attacker==null?target.getLookAngle().reverse():attacker.getLookAngle();
        return detachRig(liveRig(target,f),attacker,seg,weapon,stroke,damage,seed,forward,look,false);
    }
    private static boolean detachRig(Rig rig,LivingEntity attacker,Segment seg,CombatFlight.Weapon weapon,
                                     CombatFlight.Stroke stroke,float damage,long seed,
                                     Vec3 forwardArg,Vec3 look,boolean worldAnchored){
        if(rig==null||seg==null||seg==Segment.TORSO||weapon==null||stroke==null||!Float.isFinite(damage)
                ||!(Minecraft.getInstance().level instanceof ClientLevel level))return false;
        Frame f=rig.frame;if(f==null||f.skin==null)return false;
        if(rig.live!=null&&hidden(rig.live,seg))return false;
        Matrix4f m=f.bone[seg.ordinal()];boolean arm=seg==Segment.LEFT_ARM||seg==Segment.RIGHT_ARM;
        boolean leg=seg==Segment.LEFT_LEG||seg==Segment.RIGHT_LEG;
        boolean left=seg==Segment.LEFT_ARM;
        Vec3 joint=point(f,m,0,0,0);
        Vec3 center=point(f,m,arm?(left?1:-1)*(f.slim? .5f : 1f):0,arm?4:leg?6:-4,0);
        Vec3 torsoCenter=point(f,f.bone[Segment.TORSO.ordinal()],0,6,0);
        Vec3 outward=center.subtract(torsoCenter);
        Vec3 forward=finiteVec(forwardArg)?forwardArg:new Vec3(0,0,1);
        if(forward.lengthSqr()<1e-6)forward=new Vec3(0,0,1);
        Frame a=attacker==null?null:fresh(attacker);
        Vec3 blade=contact(a,attacker,forward,stroke);
        if(blade.lengthSqr()<1e-6)blade=syntheticBlade(look!=null?look:forward,horizontal(forward,new Vec3(0,0,1)),stroke,outward);
        Vec3 targetMotion=rig.motion==null?Vec3.ZERO:rig.motion;
        CombatFlight.Launch launch=new CombatFlight.Launch(weapon,stroke,blade,forward,outward,targetMotion,Math.max(0,damage),seed);
        ItemStack worn=rig.armor(arm?EquipmentSlot.CHEST:leg?EquipmentSlot.LEGS:EquipmentSlot.HEAD);
        ItemStack boots=leg?rig.armor(EquipmentSlot.FEET):ItemStack.EMPTY;
        if(!CombatFlight.releasePart(level,center,m.getUnnormalizedRotation(new Quaternionf()).normalize(),f.skin,seg,f.slim,
            m.getScale(new Vector3f()).x(),worn,boots,launch,CombatBlood.trace(),null))return false;
        if(rig.live!=null)hidePart(rig.live,seg,CombatFlight.PRESENT_TICKS+1);
        Vec3 tangent=CombatFlight.direction(launch);
        if(!worldAnchored&&rig.live!=null)CombatVisuals.recoil(rig.live,forward,tangent,Math.max(0,damage));
        float strength=Math.max(0,damage)/(Math.max(0,damage)+5f);
        if(worldAnchored||rig.live==null)
            CombatBlood.separateWorld(level,rig.origin,rig.yaw,seg,joint,tangent.normalize(),strength,seed);
        else CombatBlood.separate(rig.live,seg,joint,tangent.normalize(),strength,seed);
        if(arm){
            boolean main=(left==rig.leftHanded);
            ItemStack item=main?rig.main:rig.off;
            if(!item.isEmpty()){
                Matrix4f h=handMatrix(rig,left);
                CombatFlight.releaseItem(level,point(f,h,0,0,0),h.getUnnormalizedRotation(new Quaternionf()).normalize(),item,
                    left?ItemDisplayContext.THIRD_PERSON_LEFT_HAND:ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,left,launch,null);
            }
        }
        return true;
    }
}
