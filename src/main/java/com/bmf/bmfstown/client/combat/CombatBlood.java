package com.bmf.bmfstown.client.combat;

import com.bmf.bmfstown.client.combat.physics.CombatBodies;
import com.bmf.bmfstown.config.RaidHudConfig;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.network.CombatCue;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.UUID;

/** Cosmetic feedback only. All positions are in world units unless explicitly body-local. */
public final class CombatBlood {
    private CombatBlood(){}
    private static final ArrayList<Drop> drops=new ArrayList<>(512);
    private static final ArrayList<Wound> wounds=new ArrayList<>(32);
    private static final ArrayList<Jet> jets=new ArrayList<>(8);
    private static final Vec3 UP=new Vec3(0,1,0);
    private static final RandomSource random=RandomSource.create();
    private static final Vec3 DOWN=new Vec3(0,-1,0);
    private static final Vec3 CHEST=new Vec3(0,.31,-.105); // model space, +Y down
    private static final CombatBodies.Trace TRACE=new CombatBodies.Trace(){
        public void step(ClientLevel l,Vec3 a,Vec3 b,float power){
            if(!finite(a)||!ready(l,b))return;
            Vec3 v=b.subtract(a);double speed=v.length();
            if(speed<.035||speed>5)return;
            // No ribbon: independent droplets sample the swept path, never every pixel of the trail.
            if(speed<.14&&random.nextFloat()>.23f)return;
            int n=Math.min(5,1+(int)(speed*5));
            for(int i=0;i<n;i++)emit(l,a.lerp(b,(i+random.nextDouble())/n),v.normalize(),1,Math.min(.25,speed*.3),.028,.006,false);
        }
        public void impact(ClientLevel l,Vec3 site,Vec3 normal,float power){
            if(!ready(l,site)||!finite(normal))return;
            float s=unit(power); Vec3 n=normal.normalize();
            emit(l,site,n,2+(int)(5*s),.06+.12*s,.06,.012,false);
            if(n.y>.45&&s>.16f)stain(l,site.add(n.scale(.07)),DOWN,GroundDecals.Mark.SPRAY,s,random.nextLong());
        }
    };
    private static final class Wound{
        final int id;final UUID uuid;final CombatBodies.Segment joint;
        final Vec3 offset,axis;final long start,seed;final int duration;final float strength;
        int next, emissions; boolean pooled; Vec3 lastMark;
        Wound(LivingEntity entity,CombatBodies.Segment joint,Vec3 offset,Vec3 axis,long start,int duration,float strength,long seed){
            this.id=entity.getId();this.uuid=entity.getUUID();this.joint=joint;this.offset=offset;this.axis=axis;this.start=start;this.duration=duration;this.strength=strength;this.seed=seed;this.next=2;
        }
    }
    public static CombatBodies.Trace trace(){return TRACE;}

    /** Flight trail for a bisected upper body: droplets plus sparse ground drops under the path. */
    public static CombatBodies.Trace bisectTrail(long seed){
        return new CombatBodies.Trace(){
            int steps;
            @Override public void step(ClientLevel l,Vec3 a,Vec3 b,float power){
                if(!ready(l,b))return;
                Vec3 v=b.subtract(a);double speed=v.length();
                if(speed<.035||speed>5)return;
                if(speed<.14&&random.nextFloat()>.32f)return;
                int n=Math.min(4,1+(int)(speed*4));
                for(int i=0;i<n;i++)emit(l,a.lerp(b,(i+random.nextDouble())/n),v.normalize(),1,Math.min(.23,speed*.29),.032,.008,false);
                if((++steps&3)==0)stain(l,a.lerp(b,.5).add(0,.03,0),DOWN,GroundDecals.Mark.DROP,Math.min(.5f,.18f+power*.35f),seed+steps);
            }
            @Override public void impact(ClientLevel l,Vec3 site,Vec3 normal,float power){
                if(!ready(l,site)||!finite(normal))return;
                float s=unit(power);Vec3 n=normal.normalize();
                emit(l,site,n,3+(int)(5*s),.07+.12*s,.06,.014,true);
                if(n.y>.35&&s>.08f)stain(l,site.add(n.scale(.06)),DOWN,GroundDecals.Mark.SPRAY,Math.max(.3f,s),seed+steps++);
            }
        };
    }

    /** Strong, short burst at the waist cut moment. */
    public static void bisectBurst(ClientLevel l,Vec3 waist,Vec3 direction,float strength,long seed){
        if(!ready(l,waist)||!finite(direction))return;
        float s=unit(strength);
        Vec3 d=unitVec(direction);
        if(d.lengthSqr()<.001)d=new Vec3(0,0,1);
        emit(l,waist,d.scale(.8).add(0,.55,0).normalize(),14+(int)(s*16),.10+.21*s,.11+.06*s,.05,true);
        emit(l,waist,UP,8+(int)(s*8),.11+.10*s,.07,.045,true);
        emit(l,waist,d.scale(-.35),4+(int)(s*4),.05,.06,.03,false);
        stain(l,waist,d,GroundDecals.Mark.SPRAY,s,seed);
        stain(l,waist,DOWN,GroundDecals.Mark.POOL,.35f+.45f*s,seed+1);
    }

    /** Continuous waist jet: 0 standing, 1 toppling (up vector follows the lower body pose). */
    public static void bisectJet(ClientLevel l,Vec3 waist,Vec3 up,float strength,int phase,long age,long seed){
        if(!ready(l,waist)||!finite(up))return;
        float s=unit(strength);Vec3 u=up.normalize();
        if(phase==0){
            if((age&1L)==0L){
                if(age%6L==0L)emit(l,waist,u,4+(int)(s*4),.11+.10*s,.07,.03,false);
                else emit(l,waist,u,2,.075+.05*s,.05,.02,false);
            }
            if(age%14L==0L)stain(l,waist.add(0,.02,0),DOWN,GroundDecals.Mark.DROP,.25f+.25f*s,seed+age);
        }else{
            if((age&1L)==0L)emit(l,waist,u.add(0,.1,0).normalize(),2,.06+.05*s,.06,.02,false);
            if(age%10L==0L)stain(l,waist.add(0,.02,0),DOWN,GroundDecals.Mark.DROP,.22f+.20f*s,seed+age);
        }
    }

    /** Landing splash and stain for either separated group. */
    public static void bisectLand(ClientLevel l,Vec3 center,float strength,long seed){
        if(!ready(l,center)||!finite(center))return;
        float s=unit(strength);
        emit(l,center,UP,4+(int)(4*s),.06+.06*s,.09,.02,false);
        stain(l,center,DOWN,GroundDecals.Mark.SPRAY,.3f+.35f*s,seed);
        stain(l,center.add(.05,0,0),DOWN,GroundDecals.Mark.POOL,.3f+.30f*s,seed+1);
    }

    /** Gradual drip after the lower body rests; stops when its short lifetime ends. */
    public static void bisectRestDrip(ClientLevel l,Vec3 waist,Vec3 up,float strength,long seed,int ticks){
        if(ticks<=0||!ready(l,waist))return;
        if(jets.size()>=8)jets.remove(0);
        jets.add(new Jet(l.getGameTime(),Math.min(ticks,RaidHudConfig.BLEED_TICKS.get()),waist,unit(strength),seed));
    }

    private static final class Jet{
        final long start,seed;final int duration;final Vec3 at;final float strength;int next=1;
        Jet(long start,int duration,Vec3 at,float strength,long seed){this.start=start;this.duration=duration;this.at=at;this.strength=strength;this.seed=seed;}
    }

    private static Vec3 unitVec(Vec3 v){
        if(!finite(v))return Vec3.ZERO;
        double l=v.length();
        return l>1e-6?v.scale(1/l):Vec3.ZERO;
    }
    public static int liveParticles(){return drops.size();}
    public static int activeWounds(){return wounds.size();}
    private static float unit(float x){return Float.isFinite(x)?Mth.clamp(x,0f,1f):0;}
    private static boolean finite(Vec3 p){return p!=null&&Double.isFinite(p.x)&&Double.isFinite(p.y)&&Double.isFinite(p.z);}
    private static boolean ready(ClientLevel l,Vec3 at){return RaidHudConfig.bloodEnabled()&&finite(at)&&CombatEffects.usable(l,at);}
    private static boolean reduced(){return RaidHudConfig.bloodMode()==RaidHudConfig.BloodMode.REDUCED;}
    private static void stain(ClientLevel l,Vec3 at,Vec3 dir,GroundDecals.Mark mark,float power,long seed){
        if(RaidHudConfig.DECALS.get()&&(!reduced()||(seed&1L)==0L))GroundDecals.place(l,at,dir,mark,power,seed);
    }
    static Vec3 offset(CombatBodies.Segment part) {
        return switch(part) {
            case HEAD -> new Vec3(0,-.25,-.25);
            case LEFT_ARM -> new Vec3(.0625,.25,-.125);
            case RIGHT_ARM -> new Vec3(-.0625,.25,-.125);
            case LEFT_LEG, RIGHT_LEG -> new Vec3(0,.375,-.125);
            case TORSO -> CHEST;
        };
    }
    static CombatBodies.Segment segment(CombatCue cue) {
        return cue.hit()==null ? CombatBodies.Segment.TORSO : CombatBodies.Segment.valueOf(cue.hit().part().name());
    }
    public static void injury(Resident r,CombatCue cue,Vec3 axis,boolean armored){
        float hp=cue.healthLost();
        if(!(hp>0)||!Float.isFinite(hp)||!(r.level() instanceof ClientLevel l)||!ready(l,r.position()))return;
        float local=cue.hit()==null ? hp : cue.hit().trauma();
        float strength=(float)(1-Math.exp(-local/6f));
        var part=segment(cue);
        Vec3 posed=CombatSeparation.anchor(r,part,offset(part));
        Vec3 site=posed!=null?posed:r.position().add(0,r.getBbHeight()*.61,0).subtract(axis.scale(r.getBbWidth()*.28));
        long seed=cue.serial()^r.getUUID().getLeastSignificantBits();
        int n=1+(int)(strength*strength*(armored?11:20));
        emit(l,site,axis,n,.04+.23*strength,.035+.075*strength,.025,true);
        if(hp>=2||(seed&3)==0)stain(l,site,axis,GroundDecals.Mark.SPRAY,strength,seed);
        // Follow the same joint on later frames without sampling another location.
        if(hp>=7f){
            float yaw=r.yBodyRot*Mth.DEG_TO_RAD;
            remember(new Wound(r,part,offset(part),axis.yRot(yaw),l.getGameTime(),Math.min(100,RaidHudConfig.BLEED_TICKS.get()),strength*.6f,seed));
            if(hp>=10f||(seed&3L)==0L)stain(l,site,DOWN,GroundDecals.Mark.POOL,strength*.75f,seed+1);
        }
    }
    /** Called only after a cosmetic separation was accepted; no normal combat roll or anonymous limb loss. */
    public static void separate(LivingEntity target,CombatBodies.Segment segment,Vec3 jointWorld,Vec3 launchDirection,float strength,long seed){
        if(target==null||segment==null||!(target.level() instanceof ClientLevel l)||target.isInvisible()||!ready(l,jointWorld)||!finite(launchDirection))return;
        Vec3 d=launchDirection.normalize();
        if(d.lengthSqr()<.001)d=target.getViewVector(1);
        float s=unit(strength);
        emit(l,jointWorld,d,11+(int)(s*15),.13+.21*s,.095,.025,true);
        emit(l,jointWorld,d.scale(-1),3+(int)(s*5),.05+.09*s,.05,.025,false);
        stain(l,jointWorld,d,GroundDecals.Mark.SPRAY,s,seed);
        float yaw=target.yBodyRot*Mth.DEG_TO_RAD;
        remember(new Wound(target,segment,null,d.yRot(yaw),l.getGameTime(),RaidHudConfig.BLEED_TICKS.get(),s,seed));
    }
    /**
     * World-anchored cosmetic separation burst for a lethal death. No wound record
     * follows the dying entity, so temporary parts keep their own visual lifetime.
     */
    public static void separateWorld(ClientLevel l, Vec3 reference, float yawDeg, CombatBodies.Segment segment,
                                     Vec3 jointWorld, Vec3 launchDirection, float strength, long seed){
        if(l==null||segment==null||!ready(l,jointWorld)||!finite(launchDirection))return;
        Vec3 d=launchDirection.normalize();
        if(d.lengthSqr()<.001)d=new Vec3(0,0,1);
        float s=unit(strength);
        emit(l,jointWorld,d,11+(int)(s*15),.13+.21*s,.095,.025,true);
        emit(l,jointWorld,d.scale(-1),3+(int)(s*5),.05+.09*s,.05,.025,false);
        stain(l,jointWorld,d,GroundDecals.Mark.SPRAY,s,seed);
    }
    static void legacyCut(Resident r,Vec3 offset,Vec3 dir,float strength,int ticks){
        if(!(r.level() instanceof ClientLevel l)||r.isInvisible()||ticks<=0||!finite(offset)||!finite(dir)||!ready(l,r.position()))return;
        float yaw=-r.yBodyRot*Mth.DEG_TO_RAD;
        emit(l,r.position().add(offset.yRot(yaw)),dir.normalize().yRot(yaw),8,.15,.06,.03,true);
        remember(new Wound(r,null,offset,dir.normalize(),l.getGameTime(),Math.min(ticks,RaidHudConfig.BLEED_TICKS.get()),unit(strength),random.nextLong()));
    }
    private static void remember(Wound w){
        for(int i=0;i<wounds.size();i++)if(w.id==wounds.get(i).id&&w.joint==wounds.get(i).joint){wounds.set(i,w);return;}
        if(wounds.size()>=64)wounds.remove(0);
        wounds.add(w);
    }
    static void tick(ClientLevel l){
        if(!RaidHudConfig.bloodEnabled()||!CombatEffects.shown()){clear();return;}
        int cap=RaidHudConfig.BLOOD_LIMIT.get();
        while(drops.size()>cap)drops.get(drops.size()-1).remove();
        long now=l.getGameTime();
        // Under unrelated high particle pressure the vanilla engine can evict a batch without ticking each drop.
        // Retire those stale handles too; no particle pool or per-frame history scans.
        if((now&7)==0)for(int i=drops.size()-1;i>=0;i--){Drop p=drops.get(i);if(p.expired(now))p.remove();}
        for(int i=wounds.size()-1;i>=0;i--){
            Wound w=wounds.get(i);long age=now-w.start;
            if(age<0||age>=w.duration||!(l.getEntity(w.id) instanceof LivingEntity e)||!e.getUUID().equals(w.uuid)||e.isRemoved()||e.isInvisible()){wounds.remove(i);continue;}
            if(age<w.next)continue;
            boolean pulse=w.joint!=null&&w.offset==null&&age<=9;
            w.next=(int)age+(pulse?3:9+random.nextInt(10)+(int)(age/18));w.emissions++;
            float yaw=-e.yBodyRot*Mth.DEG_TO_RAD;
            Vec3 at=w.joint==null ? e.position().add(w.offset.yRot(yaw))
                    : w.offset==null ? CombatSeparation.socket(e,w.joint) : CombatSeparation.anchor(e,w.joint,w.offset);
            // No recent posed socket: skip the emission rather than leaving a hanging plume.
            if(!ready(l,at))continue;
            Vec3 dir=pulse?w.axis.yRot(yaw):DOWN.add(e.getDeltaMovement().scale(.3)).normalize();
            emit(l,at,dir,pulse?Math.max(2,8-(int)age):1,pulse?.13*w.strength:.025,pulse?.05:.012,pulse?.02:0,false);
            if(!pulse&&(w.emissions%2==0)){
                boolean pooling=!w.pooled&&age>=45&&w.strength>.42f&&w.lastMark!=null&&at.distanceToSqr(w.lastMark)<.14;
                stain(l,at,dir,pooling?GroundDecals.Mark.POOL:GroundDecals.Mark.DROP,pooling?w.strength:.2f+w.strength*.2f,w.seed+w.emissions);
                w.pooled|=pooling;w.lastMark=at;
            }
        }
        for(int i=jets.size()-1;i>=0;i--){
            Jet j=jets.get(i);long age=now-j.start;
            if(age<0||age>=j.duration){jets.remove(i);continue;}
            if(age<j.next)continue;
            j.next=(int)age+7+random.nextInt(8)+(int)(age/16);
            if(!ready(l,j.at))continue;
            float fade=1f-Mth.clamp(age/(float)j.duration,0,1);
            Vec3 dir=DOWN.add((random.nextDouble()-.5)*.25,0,(random.nextDouble()-.5)*.25).normalize();
            emit(l,j.at,dir,Math.max(1,(int)(1+fade*2)),.022+.02*fade,.025,0,false);
            if((j.next&1)==0||age>j.duration-12)stain(l,j.at,DOWN,GroundDecals.Mark.DROP,.18f+.18f*j.strength*fade,j.seed+age);
        }
    }
    static void clear(){
        while(!drops.isEmpty())drops.get(drops.size()-1).remove();
        wounds.clear();
        jets.clear();
    }
    private static void emit(ClientLevel l,Vec3 at,Vec3 direction,int count,double speed,double spread,double lift,boolean priority){
        if(!ready(l,at))return;
        if(reduced()){if(count==1&&random.nextInt(3)!=0)return;count=Math.max(1,(count+2)/3);}
        int cap=RaidHudConfig.BLOOD_LIMIT.get();
        if(cap<=0)return;
        int n=CombatEffects.count(l,count);
        for(int i=0;i<n;i++){
            if(drops.size()>=cap){
                if(!priority)return;
                // Preserve fresh foreground contact preferentially; sample a bounded set, never sort all particles.
                Vec3 camera=Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
                double near=at.distanceToSqr(camera);Drop victim=null;double rank=Double.NEGATIVE_INFINITY;
                for(int k=0;k<8;k++){Drop cand=drops.get(random.nextInt(drops.size()));double dd=cand.distance(camera);
                    if(dd+16<near)continue;double score=dd+cand.stage()*128;if(score>rank){rank=score;victim=cand;}}
                if(victim==null)return;victim.remove();
            }
            double scale=speed*(.45+random.nextDouble()*1.15);
            Vec3 v=direction.scale(scale).add((random.nextDouble()-.5)*spread*2,lift+(random.nextDouble()-.45)*spread*2,(random.nextDouble()-.5)*spread*2);
            var p=new Drop(l,at,v);p.slot=drops.size();drops.add(p);Minecraft.getInstance().particleEngine.add(p);
        }
    }
    private static final class Drop extends TextureSheetParticle{
        int slot=-1;final long born;
        Drop(ClientLevel l,Vec3 p,Vec3 v){
            super(l,p.x,p.y,p.z);born=l.getGameTime();
            setSprite(Minecraft.getInstance().getBlockRenderer().getBlockModelShaper().getParticleIcon(Blocks.WHITE_CONCRETE.defaultBlockState()));
            float shade=.34f+random.nextFloat()*.32f;
            setColor(shade,.016f+random.nextFloat()*.017f,.028f+random.nextFloat()*.019f);
            xd=v.x;yd=v.y;zd=v.z;quadSize=.016f+.020f*random.nextFloat();setSize(.02f,.02f);
            gravity=.84f;friction=.935f;lifetime=7+random.nextInt(9);
            hasPhysics=false; // No per-drop movement shape searches; ground marks are separately sampled.
        }
        boolean expired(long now){return now<born||now-born>lifetime+2;}
        double distance(Vec3 p){return p.distanceToSqr(x,y,z);}
        float stage(){return (float)age/lifetime;}
        @Override public void remove(){
            super.remove();
            if(slot<0)return;int last=drops.size()-1;Drop tail=drops.remove(last);
            if(slot<last){drops.set(slot,tail);tail.slot=slot;}slot=-1;
        }
        @Override public ParticleRenderType getRenderType(){return ParticleRenderType.TERRAIN_SHEET;}
    }
}

