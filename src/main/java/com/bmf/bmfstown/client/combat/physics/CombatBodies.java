package com.bmf.bmfstown.client.combat.physics;

import com.bmf.bmfstown.BmfTown;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.joml.Matrix3f;
import org.joml.Quaternionf;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Temporary, client-thread presentation only. Positions are block coordinates, velocities blocks/tick. */
@EventBusSubscriber(modid=BmfTown.MOD_ID,value=Dist.CLIENT)
public final class CombatBodies {
    public interface Trace {
        void step(ClientLevel level,Vec3 previous,Vec3 current,float strength);
        void impact(ClientLevel level,Vec3 contact,Vec3 outwardNormal,float strength);
    }
    public enum Segment { HEAD, TORSO, LEFT_ARM, RIGHT_ARM, LEFT_LEG, RIGHT_LEG }
    public record CompositePiece(Segment segment, org.joml.Matrix4f local, ItemStack armor, ItemStack boots) {}
    static final class Composite {
        final List<CompositePiece> parts;
        Composite(List<CompositePiece> parts) { this.parts = List.copyOf(parts); }
    }
    enum Appearance { WOOD, ITEM, PART, COMPOSITE }
    static final class Body {
        final Appearance look;
        final Vec3 half;
        final int tint,life;
        final ItemStack stack;
        final Trace trail;
        ResourceLocation skin;
        Segment segment;
        boolean slim,mirrored;
        final Quaternionf base = new Quaternionf();
        Quaternionf orientation=new Quaternionf(),previousOrientation=new Quaternionf();
        CombatFlight.Piece piece;
        CombatFlight.OnRest onRest;
        ItemStack armor,boots;
        net.minecraft.world.item.ItemDisplayContext context=net.minecraft.world.item.ItemDisplayContext.FIXED;
        float scale=1;
        boolean exactItem;
        Vec3 meshOffset=Vec3.ZERO,trailSocket=Vec3.ZERO;
        Vec3[] hullCorners;
        Vec3 thinNormal;
        int flattenTicks;
        double groundFriction=.68,bounce=.31,gravityScale=1.0;
        Composite composite;
        CombatTopple topple;
        Vec3 p,last,v,angles,oldAngles,spin;
        int age;
        boolean sleeping;
        Body(Appearance look,Vec3 p,Vec3 v,Vec3 half,ItemStack visual,int tint,int life,Trace trail,Random r){
            this.look=look;this.p=last=p;this.v=v;this.half=half;stack=visual;this.tint=tint;this.life=life;this.trail=trail;
            angles=oldAngles=Vec3.ZERO;
            spin=new Vec3((r.nextDouble()-.5)*.44,(r.nextDouble()-.5)*.32,(r.nextDouble()-.5)*.4);
        }
    }
    static final ArrayList<Body> LIVE=new ArrayList<>();
    static ClientLevel world;
    private static final int ACTIVE_LIMIT=32, TOTAL_LIMIT=64;
    private static final double DISTANCE=80;
    private static int peakActive;
    private static long dropped,contacts,queries;
    private CombatBodies(){}
    public static int activeCount(){int n=0;for(var b:LIVE)if(!b.sleeping)n++;return n;}
    public static int visibleCount(){return LIVE.size();}
    public static int restingCount(){return LIVE.size()-activeCount();}
    public static int peakActiveCount(){return peakActive;}
    public static long droppedCount(){return dropped;}
    public static long contactCount(){return contacts;}
    public static long shapeQueryCount(){return queries;}

    /** All fragments are meshes. This method never spawns or changes an ItemEntity or inventory stack. */
    public static int shieldChips(ClientLevel level,Vec3 origin,Vec3 direction,float strength,long seed){
        if(!finite(direction)||!Float.isFinite(strength))return 0;
        float s=Math.clamp(strength,0f,1f);
        Vec3 n=direction.normalize();
        Random r=new Random(seed);
        int emitted=0;
        for(int i=0;i<3+(int)(s*3);i++){
            Vec3 v=n.scale(.07+s*.13).add((r.nextDouble()-.5)*.18,.065+r.nextDouble()*.11,(r.nextDouble()-.5)*.18);
            double h=.022+r.nextDouble()*.021;
            if(add(level,new Body(Appearance.WOOD,origin,v,new Vec3(h*1.45,h*.64,h),ItemStack.EMPTY,0xffffff,33+r.nextInt(16),null,r)))emitted++;
        }
        return emitted;
    }
    public static boolean equipment(ClientLevel level,Vec3 origin,Vec3 velocity,ItemStack display,long seed){
        if(display==null||display.isEmpty())return false;
        return add(level,new Body(Appearance.ITEM,origin,velocity,new Vec3(.225,.225,.065),display.copyWithCount(1),0xffffff,90,null,new Random(seed)));
    }
    /** A generic coloured fragment; use the skin overload for a character segment with real skin UVs. */
    public static boolean part(ClientLevel level,Vec3 origin,Vec3 velocity,int rgb,Vec3 halfExtents,long seed,Trace trail){
        return add(level,new Body(Appearance.PART,origin,velocity,halfExtents,ItemStack.EMPTY,rgb,90,trail,new Random(seed)));
    }
    public static boolean part(ClientLevel level,Vec3 origin,Vec3 velocity,ResourceLocation skin,Segment segment,boolean slim,long seed,Trace trail){
        if(skin==null||segment==null)return false;
        Vec3 half=switch(segment){
            case HEAD -> new Vec3(.25,.25,.25);
            case TORSO -> new Vec3(.25,.375,.125);
            case LEFT_ARM,RIGHT_ARM -> new Vec3(slim?.09375:.125,.375,.125);
            default -> new Vec3(.125,.375,.125);
        };
        var body=new Body(Appearance.PART,origin,velocity,half,ItemStack.EMPTY,0xffffff,90,trail,new Random(seed));
        body.skin=skin;body.segment=segment;body.slim=slim;
        return add(level,body);
    }
    /** One composite upper-body object with physics around its own centre of mass. */
    public static boolean releaseUpper(ClientLevel level,Vec3 center,List<CompositePiece> parts,ResourceLocation skin,
            boolean slim,Vec3 velocity,Vec3 angularVelocity,Vec3 cutPointLocal,long seed,Trace trail,CombatFlight.OnRest rest){
        if(skin==null||parts==null||parts.isEmpty()||!finite(center)||!finite(velocity)||!finite(angularVelocity))return false;
        Body b=new Body(Appearance.COMPOSITE,center,velocity,new Vec3(.42,.48,.32),ItemStack.EMPTY,0xffffff,CombatFlight.PRESENT_TICKS,trail,new Random(seed));
        b.skin=skin;b.slim=slim;b.composite=new Composite(parts);b.segment=Segment.TORSO;b.piece=CombatFlight.Piece.UPPER_BODY;
        b.onRest=rest;b.base.identity();b.orientation.identity();b.previousOrientation.identity();
        b.spin=tumbleAxis(b,angularVelocity);b.trailSocket=finite(cutPointLocal)?cutPointLocal:Vec3.ZERO;
        b.groundFriction=.63;b.bounce=.20;b.gravityScale=1.08;
        return add(level,b);
    }
    /** One composite lower-body object driven by the procedural delayed-topple state machine. */
    public static boolean releaseLower(ClientLevel level,Vec3 pivot,List<CompositePiece> parts,ResourceLocation skin,
            boolean slim,Vec3 fallDirection,Vec3 targetMotion,float strength,long seed,Vec3 waistLocal,CombatFlight.OnRest rest){
        if(skin==null||parts==null||parts.isEmpty()||!finite(pivot)||!finite(fallDirection))
            return false;
        Body b=new Body(Appearance.COMPOSITE,pivot,Vec3.ZERO,new Vec3(.42,.78,.42),ItemStack.EMPTY,0xffffff,CombatFlight.PRESENT_TICKS,null,new Random(seed));
        b.skin=skin;b.slim=slim;b.composite=new Composite(parts);b.segment=Segment.LEFT_LEG;b.piece=CombatFlight.Piece.LOWER_BODY;
        b.onRest=rest;b.base.identity();b.orientation.identity();b.previousOrientation.identity();b.spin=Vec3.ZERO;
        b.topple=new CombatTopple(level,b,fallDirection,targetMotion,strength,seed,waistLocal);
        return add(level,b);
    }
    static boolean release(ClientLevel level,Vec3 center,Quaternionf rotation,ResourceLocation skin,Segment part,boolean slim,float scale,ItemStack item,CombatFlight.Piece piece,CombatFlight.Motion travel,long seed,Trace trail,CombatFlight.OnRest rest){
        return release(level,center,rotation,skin,part,slim,scale,item,piece,travel,seed,trail,rest,ItemStack.EMPTY,ItemStack.EMPTY,net.minecraft.world.item.ItemDisplayContext.FIXED,false,false);
    }
    static boolean release(ClientLevel level,Vec3 center,Quaternionf rotation,ResourceLocation skin,Segment part,boolean slim,float scale,ItemStack item,CombatFlight.Piece piece,CombatFlight.Motion travel,long seed,Trace trail,CombatFlight.OnRest rest,ItemStack armor,ItemStack boots,net.minecraft.world.item.ItemDisplayContext ctx,boolean mirror,boolean exact){
        if(!rotation.isFinite()||rotation.lengthSquared()<.1f)return false;
        Vec3 half=part==null?(piece==CombatFlight.Piece.SHIELD?new Vec3(.27,.39,.075):new Vec3(.20,.32,.07))
            :switch(part){case HEAD->new Vec3(.25,.25,.25);case TORSO->new Vec3(.25,.375,.125);
            case LEFT_ARM,RIGHT_ARM->new Vec3(slim?.09375:.125,.375,.125);default->new Vec3(.125,.375,.125);};
        Vec3 meshCenter=Vec3.ZERO;
        CombatBodyRender.HeldHull held=null;
        if(exact && part==null){
            if(level==null||level!=Minecraft.getInstance().level||!Minecraft.getInstance().isSameThread())return false;
            held=CombatBodyRender.heldHull(level,item,ctx,mirror);
            if(held!=null){
                AABB hull=held.box();
                meshCenter=hull.getCenter();
                half=new Vec3(hull.getXsize()/2,hull.getYsize()/2,hull.getZsize()/2);
                var shift=rotation.transform(meshCenter.toVector3f());
                center=center.add(shift.x,shift.y,shift.z);
            }
        }
        half=half.scale(scale);
        Body b=new Body(part==null?Appearance.ITEM:Appearance.PART,center,travel.velocity(),half,item.isEmpty()?ItemStack.EMPTY:item.copyWithCount(1),0xffffff,CombatFlight.PRESENT_TICKS,trail,new Random(seed));
        if(part!=null)b.trailSocket=switch(part){
            case LEFT_ARM, RIGHT_ARM -> new Vec3((part==Segment.LEFT_ARM?-1:1)*(slim?.5:1)/16,-.25,0).scale(scale);
            case HEAD -> new Vec3(0,.25*scale,0);
            default -> new Vec3(0,-.375*scale,0);
        };
        b.segment=part;b.skin=skin;b.slim=slim;b.scale=scale;b.piece=piece;b.base.set(rotation).normalize();b.orientation.set(b.base);b.previousOrientation.set(b.base);
        if(held!=null){b.hullCorners=held.corners();b.thinNormal=held.normal();}
        b.spin=tumbleAxis(b,travel.angularVelocity());b.onRest=rest;b.armor=armor.isEmpty()?ItemStack.EMPTY:armor.copyWithCount(1);b.boots=boots.isEmpty()?ItemStack.EMPTY:boots.copyWithCount(1);b.context=ctx;b.mirrored=mirror;b.exactItem=exact;b.meshOffset=meshCenter;
        if(piece==CombatFlight.Piece.ITEM){b.bounce=.47;b.groundFriction=.83;}
        else if(piece==CombatFlight.Piece.SHIELD){b.bounce=.38;b.groundFriction=.79;}
        else{b.bounce=.39;b.groundFriction=.77;}
        return add(level,b);
    }
    private static Vec3 worldAxis(Body b,int axis){
        var local=new org.joml.Vector3f(axis==0?1:0,axis==1?1:0,axis==2?1:0);
        b.orientation.transform(local);
        return new Vec3(local.x,local.y,local.z);
    }
    private static Vec3 tumbleAxis(Body b,Vec3 desired){
        int i=b.half.x>b.half.y?(b.half.x>b.half.z?0:2):(b.half.y>b.half.z?1:2);
        Vec3 longAxis=worldAxis(b,i);
        Vec3 perpendicular=desired.subtract(longAxis.scale(desired.dot(longAxis)));
        if(perpendicular.lengthSqr()<1e-6)perpendicular=longAxis.cross(b.v);
        if(perpendicular.lengthSqr()<1e-6)perpendicular=worldAxis(b,(i+1)%3);
        // End-over-end tumbling with a small secondary roll component.
        return perpendicular.normalize().scale(desired.length()).add(longAxis.scale(desired.length()*.11));
    }
    private static boolean finite(Vec3 v){return v!=null&&Double.isFinite(v.x)&&Double.isFinite(v.y)&&Double.isFinite(v.z);}
    private static boolean add(ClientLevel level,Body b){
        var mc=Minecraft.getInstance();
        if(!mc.isSameThread()||level==null||mc.level!=level||!finite(b.p)||!finite(b.v)||!finite(b.half)
            ||b.half.x<=0||b.half.y<=0||b.half.z<=0||b.half.lengthSqr()>4||b.v.lengthSqr()>16)return false;
        reset(level);
        var camera=mc.gameRenderer.getMainCamera().getPosition();
        if(b.p.distanceToSqr(camera)>DISTANCE*DISTANCE){dropped++;return false;}
        AABB box=bounds(b,b.p,b.orientation);
        if(!loaded(level,box))return false;
        if(b.topple==null&&level.getBlockCollisions(null,box.deflate(.00001)).iterator().hasNext()){
            // A conservative rotated box can graze the floor at release. Only correct small vertical overlap.
            int i=1;for(;i<=4;i++)if(!level.getBlockCollisions(null,box.move(0,i*.030,0)).iterator().hasNext())break;
            if(i>4)return false;
            b.p=b.p.add(0,i*.030,0);
        }
        boolean activeFull=activeCount()>=ACTIVE_LIMIT;
        if(activeFull||LIVE.size()>=TOTAL_LIMIT){
            int victim=-1;double worst=priority(b,camera);
            for(int i=0;i<LIVE.size();i++){Body old=LIVE.get(i);
                if(activeFull&&old.sleeping)continue;
                double weight=priority(old,camera);
                if(weight>=worst){victim=i;worst=weight;}
            }
            dropped++;if(victim<0)return false;LIVE.remove(victim);
        }
        LIVE.add(b);peakActive=Math.max(peakActive,activeCount());
        return true;
    }
    private static double priority(Body b,Vec3 cam){return b.p.distanceToSqr(cam)+b.age*2+(b.look==Appearance.WOOD?180:0)+(b.sleeping?160:0);}
    private static void reset(ClientLevel level){
        if(level==world)return;
        LIVE.clear();world=level;dropped=contacts=queries=0;peakActive=0;
    }
    @SubscribeEvent public static void tick(ClientTickEvent.Post event){
        var mc=Minecraft.getInstance();
        reset(mc.level);
        if(world==null||mc.isPaused())return;
        for(int i=LIVE.size()-1;i>=0;i--){
            Body b=LIVE.get(i);
            if(++b.age>=b.life||b.p.distanceToSqr(mc.gameRenderer.getMainCamera().getPosition())>DISTANCE*DISTANCE||!advance(world,b))LIVE.remove(i);
        }
    }
    static Quaternionf rotation(Vec3 a){
        return new Quaternionf().rotationYXZ((float)a.y,(float)a.x,(float)a.z);
    }
    static AABB bounds(Vec3 p,Vec3 h,Vec3 a){
        return bounds(p,h,rotation(a));
    }
    static AABB bounds(Vec3 p,Vec3 h,Quaternionf orientation){
        var m=new Matrix3f().set(orientation);
        double x=Math.abs(m.m00())*h.x+Math.abs(m.m10())*h.y+Math.abs(m.m20())*h.z;
        double y=Math.abs(m.m01())*h.x+Math.abs(m.m11())*h.y+Math.abs(m.m21())*h.z;
        double z=Math.abs(m.m02())*h.x+Math.abs(m.m12())*h.y+Math.abs(m.m22())*h.z;
        return new AABB(p.x-x,p.y-y,p.z-z,p.x+x,p.y+y,p.z+z);
    }
    static AABB bounds(Body body,Vec3 p,Quaternionf q){
        if(body.hullCorners==null)return bounds(p,body.half,q);
        // Rotate actual oriented corners, not a second bounding box around a rotated object.
        double ax=Double.MAX_VALUE,ay=ax,az=ax,bx=-ax,by=bx,bz=bx;
        var v=new org.joml.Vector3f();
        for(var corner:body.hullCorners){
            q.transform(v.set((float)corner.x,(float)corner.y,(float)corner.z));
            ax=Math.min(ax,v.x);ay=Math.min(ay,v.y);az=Math.min(az,v.z);
            bx=Math.max(bx,v.x);by=Math.max(by,v.y);bz=Math.max(bz,v.z);
        }
        return new AABB(p.x+ax,p.y+ay,p.z+az,p.x+bx,p.y+by,p.z+bz).inflate(.001);
    }
    private static Vec3 flatNormal(Body b){
        if(b.thinNormal==null)return null;
        var n=b.orientation.transform(b.thinNormal.toVector3f());
        return new Vec3(n.x,n.y,n.z).normalize();
    }
    private static boolean loaded(ClientLevel l,AABB box){
        // BlockCollisions also considers neighbours with shapes extending outside their block.
        int x0=SectionPos.blockToSectionCoord((int)Math.floor(box.minX)-2),x1=SectionPos.blockToSectionCoord((int)Math.floor(box.maxX)+2);
        int z0=SectionPos.blockToSectionCoord((int)Math.floor(box.minZ)-2),z1=SectionPos.blockToSectionCoord((int)Math.floor(box.maxZ)+2);
        for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++)if(!l.getChunkSource().hasChunk(x,z))return false;
        return true;
    }
    private static boolean advance(ClientLevel l,Body b){
        b.last=b.p;b.oldAngles=b.angles;
        if(b.p.y<l.getMinBuildHeight()-4)return false;
        b.previousOrientation.set(b.orientation);
        if(b.sleeping){
            // A settled lower-body topple has no voxel box centred on its render origin; its driver owns rest.
            if(b.topple!=null)return true;
            // No integration or new trail on a settled object. Discard a purely visual remnant if its support vanished.
            if((b.age&15)!=0)return true;
            AABB at=bounds(b,b.p,b.orientation);
            if(!loaded(l,at))return false;
            return l.getBlockCollisions(null,at.move(0,-.012,0)).iterator().hasNext();
        }
        if(b.topple!=null)return b.topple.advance(l,b);
        AABB box=bounds(b,b.p,b.orientation);
        b.v=b.v.add(0,-.03*b.gravityScale,0).scale(.989);
        Vec3 proposed=b.angles.add(b.spin);
        AABB rotated=bounds(b,b.p,b.orientation);
        // Query the swept sphere once; it encloses every intermediate angular sample.
        AABB sweep=new AABB(b.p,b.p).inflate(b.half.length()+.04).expandTowards(b.v).inflate(.12);
        if(!loaded(l,sweep))return false;
        List<VoxelShape> shapes=new ArrayList<>(4);
        l.getBlockCollisions(null,sweep).forEach(shapes::add);
        queries++;
        integrate(l,b,box,rotated,proposed,shapes);
        return true;
    }
    /** Small angular and translation steps against the same loaded voxel shape set. */
    static void integrate(ClientLevel l,Body b,AABB unused,AABB rotated,Vec3 proposed,List<VoxelShape> shapes){
        b.previousOrientation.set(b.orientation);
        int steps=Math.clamp((int)Math.ceil(Math.max(b.spin.length()/.16,b.v.length()/.19)),1,10);
        double dt=1.0/steps;
        float maxHit=0;Vec3 impactPoint=null,impactNormal=null;
        boolean support=!clear(bounds(b,b.p,b.orientation).move(0,-.012,0),shapes);
        Vec3 flat=flatNormal(b);
        if(flat!=null&&support&&b.v.lengthSqr()<.016&&b.spin.lengthSqr()<.10){
            // Broad-face settling torque acts only in slow ground contact. Elevation
            // remains governed by gravity, corner rolling and solid collision.
            double error=Math.acos(Math.clamp(Math.abs(flat.y),0,1));
            if(error>.018){
                Vec3 axis=flat.cross(new Vec3(0,flat.y<0?-1:1,0)).normalize();
                b.spin=b.spin.scale(.30).add(axis.scale(Math.min(.13,error*.60)));
                b.flattenTicks++;
                steps=Math.max(steps,2);dt=1.0/steps;
            }
        }
        for(int k=0;k<steps;k++){
            AABB box=bounds(b,b.p,b.orientation);
            double arc=b.spin.length()*dt;
            if(arc>1e-5){
                Vec3 axis=b.spin.normalize();
                var q=new Quaternionf().fromAxisAngleRad((float)axis.x,(float)axis.y,(float)axis.z,(float)arc).mul(b.orientation).normalize();
                AABB candidate=bounds(b,b.p,q);
                if(clear(candidate,shapes)){b.orientation.set(q);box=candidate;}
                else{
                    // Permit a rolling corner to lift the center only by its change of projected radius.
                    double rise=Math.max(0,box.minY-candidate.minY);
                    if(support&&rise>0&&rise<.12&&clear(candidate.move(0,rise+.0001,0),shapes)
                         &&Math.abs(Shapes.collide(Direction.Axis.Y,box,shapes,rise+.0001)-(rise+.0001))<1e-6){
                        b.p=b.p.add(0,rise+.0001,0);b.orientation.set(q);box=candidate.move(0,rise+.0001,0);
                    }else b.spin=b.spin.scale(.72);
                }
            }
            Vec3 speed=b.v;
            Vec3 d=speed.scale(dt);
            double dy=Shapes.collide(Direction.Axis.Y,box,shapes,d.y);box=box.move(0,dy,0);
            double dx,dz;
            if(Math.abs(d.x)>=Math.abs(d.z)){
                dx=Shapes.collide(Direction.Axis.X,box,shapes,d.x);box=box.move(dx,0,0);
                dz=Shapes.collide(Direction.Axis.Z,box,shapes,d.z);
            }else{
                dz=Shapes.collide(Direction.Axis.Z,box,shapes,d.z);box=box.move(0,0,dz);
                dx=Shapes.collide(Direction.Axis.X,box,shapes,d.x);
            }
            b.p=b.p.add(dx,dy,dz);
            boolean cx=Math.abs(dx-d.x)>1e-6,cy=Math.abs(dy-d.y)>1e-6,cz=Math.abs(dz-d.z)>1e-6;
            boolean floor=cy&&dy<=0&&speed.y<0;
            if(floor)support=true;
            if(cx||cy||cz){
                // Use actual pre-contact orientation and supporting corner as the lever arm.
                double fx=cx?Math.abs(speed.x):0,fy=cy?Math.abs(speed.y):0,fz=cz?Math.abs(speed.z):0;
                double hit=Math.max(fx,Math.max(fy,fz));
                double friction=floor?b.groundFriction:.94;
                double vx=cx?-speed.x*.46:speed.x*friction,vz=cz?-speed.z*.46:speed.z*friction;
                double vy=cy?(Math.abs(speed.y)<.068?0:-speed.y*(floor?b.bounce:.42)):speed.y;
                b.v=new Vec3(vx,vy,vz);
                var normal=fx>=fy&&fx>=fz?new Vec3(-Math.signum(speed.x),0,0):fy>=fz?new Vec3(0,-Math.signum(speed.y),0):new Vec3(0,0,-Math.signum(speed.z));
                Vec3 lever=Vec3.ZERO;
                for(int axis=0;axis<3;axis++){
                    Vec3 basis=worldAxis(b,axis);
                    double component=basis.dot(normal),radius=axis==0?b.half.x:axis==1?b.half.y:b.half.z;
                    if(Math.abs(component)>.0001)lever=lever.add(basis.scale(-Math.signum(component)*radius));
                }
                Vec3 impulse=b.v.subtract(speed);
                Vec3 torque=lever.cross(impulse).scale(.52/Math.max(.045,b.half.lengthSqr()));
                b.spin=b.spin.scale(floor?.68:.78).add(hit>.068||speed.horizontalDistanceSqr()>.0016?torque:Vec3.ZERO);
                if(b.spin.lengthSqr()>1.44)b.spin=b.spin.normalize().scale(1.2);
                if(hit>.075&&hit>maxHit){maxHit=(float)hit;impactPoint=b.p.add(lever);impactNormal=normal;}
            }
        }
        b.spin=b.spin.scale(.985);
        // With rolling angular velocity still present, do NOT freeze at first soft ground contact.
        boolean resting=b.v.y==0&&b.v.horizontalDistanceSqr()<.00016&&b.spin.lengthSqr()<.0036&&!clear(bounds(b,b.p,b.orientation).move(0,-.012,0),shapes);
        Vec3 settledNormal=flatNormal(b);
        if(resting&&settledNormal!=null&&Math.abs(settledNormal.y)<.9995&&b.flattenTicks<80)resting=false;
        if(resting){b.v=Vec3.ZERO;b.spin=Vec3.ZERO;b.sleeping=true;if(b.onRest!=null){var callback=b.onRest;b.onRest=null;var q=b.orientation;callback.settled(new CombatFlight.Rest(b.piece,b.segment,b.p,q.x,q.y,q.z,q.w));}}
        if(maxHit>.075){contacts++;if(b.trail!=null)b.trail.impact(l,impactPoint,impactNormal,Math.min(1,maxHit/.5f));}
        if(!b.sleeping&&b.trail!=null){
            // The trail leaves the cut end, not the center of a rapidly rotating mesh.
            var old=b.previousOrientation.transform(b.trailSocket.toVector3f());
            var now=b.orientation.transform(b.trailSocket.toVector3f());
            Vec3 a=b.last.add(old.x,old.y,old.z),c=b.p.add(now.x,now.y,now.z);
            double travel=a.distanceTo(c);
            if(travel>.02)b.trail.step(l,a,c,(float)Math.min(1,travel/.35));
        }

    }
    private static boolean clear(AABB a,List<VoxelShape> shapes){
        var box=Shapes.create(a.deflate(.000001));
        for(var shape:shapes)if(Shapes.joinIsNotEmpty(box,shape,net.minecraft.world.phys.shapes.BooleanOp.AND))return false;
        return true;
    }
}



