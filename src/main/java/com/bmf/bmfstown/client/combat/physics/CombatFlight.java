package com.bmf.bmfstown.client.combat.physics;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import java.util.Random;

/** Client-only display releases. No entry point here decides if an injury, loss or drop occurred. */
public final class CombatFlight {
    public static final int PRESENT_TICKS=230;
    public enum Weapon { SWORD, AXE, MACE, OTHER }
    public enum Stroke { HORIZONTAL, DIAGONAL, OVERHEAD, QUICK, THRUST }
    public enum Piece { ARM, LEG, HEAD, TORSO, ITEM, SHIELD, UPPER_BODY, LOWER_BODY }
    /** World-space vectors; damage is an observed effective amount (do not add item attack damage). */
    public record Launch(Weapon weapon, Stroke stroke, Vec3 bladeMotion, Vec3 attackerToTarget,
                         Vec3 partOutward, Vec3 targetMotion, float damage, long seed) {}
    public record Motion(Vec3 velocity,Vec3 angularVelocity) {}
    /** Immutable display-only result. A future server must compute/own authoritative remains independently. */
    public record Rest(Piece piece,CombatBodies.Segment segment,Vec3 center, float qx,float qy,float qz,float qw) {}
    @FunctionalInterface public interface OnRest { void settled(Rest rest); }
    private CombatFlight(){}
    static Vec3 safe(Vec3 v){return v!=null&&Double.isFinite(v.x)&&Double.isFinite(v.y)&&Double.isFinite(v.z)&&v.lengthSqr()<1e12?v:Vec3.ZERO;}
    private static Vec3 unit(Vec3 v,Vec3 fallback){return safe(v).lengthSqr()>1e-9?v.normalize():fallback;}
    private static Vec3 bound(Vec3 v,double cap){return v.lengthSqr()>cap*cap?v.normalize().scale(cap):v;}
    public static Vec3 direction(Launch a){
        if(a==null||a.stroke==null||a.weapon==null||!Float.isFinite(a.damage))throw new IllegalArgumentException("Missing visual impact data");
        Vec3 forward=unit(a.attackerToTarget,unit(a.bladeMotion,Vec3.ZERO));
        Vec3 side=unit(new Vec3(-forward.z,0,forward.x),unit(a.partOutward,Vec3.ZERO));
        Vec3 outward=unit(a.partOutward,forward);
        if(side.dot(outward)<0)side=side.scale(-1);
        Vec3 fallback=switch(a.stroke){
            case HORIZONTAL, QUICK -> side.add(forward.scale(.16));
            case DIAGONAL -> side.add(0,-.45,0).add(forward.scale(.24));
            case OVERHEAD -> new Vec3(0,-1,0).add(outward.scale(.32));
            case THRUST -> forward;
        };
        Vec3 v=unit(a.bladeMotion,unit(fallback,forward));
        // Keep measured handedness; bound the effect of a late windup or early return sample.
        double cross=v.dot(side);
        Vec3 lateral=side.scale(cross<0?-1:1);
        return unit(switch(a.stroke){
            case OVERHEAD -> v.add(0,-Math.max(0,.96+v.y),0).add(outward.scale(.12));
            case HORIZONTAL -> v.add(lateral.scale(Math.max(0,1.25-Math.abs(cross)))).multiply(1,.22,1);
            case DIAGONAL -> v.add(lateral.scale(Math.max(0,.64-Math.abs(cross)))).add(0,-Math.max(0,.53+v.y),0);
            case QUICK -> v.multiply(1,.34,1).add(lateral.scale(.28));
            case THRUST -> v.add(forward.scale(Math.max(0,1.10-v.dot(forward))));
        },unit(fallback,forward));
    }
    public static Motion motion(Launch a,Piece piece){
        if(piece==null)throw new IllegalArgumentException("Missing visual part");
        Vec3 tangent=direction(a);
        Vec3 forward=unit(a.attackerToTarget,tangent);
        Vec3 side=unit(new Vec3(-forward.z,0,forward.x),unit(a.partOutward,Vec3.ZERO));
        Vec3 outward=unit(a.partOutward,forward);
        if(side.dot(outward)<0)side=side.scale(-1);
        double hit=Math.max(0,a.damage);
        double energy=.13+.39*hit/(hit+7);
        double w=switch(a.weapon){case AXE ->1.11;case MACE ->1.24;default ->1;};
        double s=switch(a.stroke){case QUICK ->.68;case THRUST ->.88;case OVERHEAD ->1.08;default ->1;};
        double mass=switch(piece){case LEG ->.88;case HEAD ->.94;case SHIELD ->.78;case ITEM ->1.13;case TORSO ->.75;
            case UPPER_BODY -> .42;case LOWER_BODY -> .50;default ->1;};
        Random r=new Random(a.seed^(0x344aed4bL*(1+piece.ordinal())));
        Vec3 tremor=side.scale((r.nextDouble()-.5)*.055).add(forward.scale((r.nextDouble()-.5)*.035));
        double power=energy*w*s*mass;
        Vec3 planar=unit(tangent.multiply(1,0,1).add(outward.multiply(.12,0,.12)).add(forward.multiply(.06,0,.06)).add(tremor),tangent);
        // A cutting direction and a detached fragment's launch vector are distinct: side/down
        // cutting keeps its lateral sign but the departing end arcs clear of the body.
        Vec3 speed=switch(a.stroke){
            case HORIZONTAL -> planar.scale(power*.92).add(0,.12+power*.49,0);
            case DIAGONAL -> planar.scale(power*.78).add(0,.16+power*.61,0);
            case OVERHEAD -> unit(tangent.add(0,-.08,0).add(outward.scale(.12)),tangent).scale(power);
            case QUICK -> planar.scale(power*.78).add(0,.07+power*.22,0);
            case THRUST -> unit(tangent.add(forward.scale(.1)),tangent).scale(power).add(0,.055,0);
        };
        // Smooth, capped 20% horizontal shortening for ordinary hits; heavy hits keep their reach.
        double reach=reachScale(hit);
        speed=bound(speed.multiply(reach,1,reach).add(bound(safe(a.targetMotion),.22)),.86);
        Vec3 axis=unit(tangent.cross(unit(outward.add(0,.48,0),side)),side);
        double rate=switch(piece){case ARM->1.0+.95*hit/(hit+7);case LEG->.8+.7*hit/(hit+7);case ITEM->2+hit/(hit+7);case SHIELD->1+hit/(hit+7);default->.9+.7*hit/(hit+7);};
        double tumble=rate*Math.PI/10;
        return new Motion(speed,axis.scale(tumble).add(tremor.scale(.45)));
    }

    /** Shared smooth horizontal reach curve: 0.80 for ordinary hits, rising to 1.0 for very heavy hits. */
    public static double reachScale(double damage) {
        double t = Math.clamp((damage - 16.0) / 16.0, 0.0, 1.0);
        t = t * t * (3.0 - 2.0 * t);
        return 0.80 + 0.20 * t;
    }

    /** Heavier, slower torso-group trajectory: ordinary waist cuts fly about 3-5 blocks, extreme hits 6-8. */
    public static Motion upperMotion(Launch a) {
        if (a == null || a.stroke == null || a.weapon == null || !Float.isFinite(a.damage))
            throw new IllegalArgumentException("Missing visual impact data");
        Vec3 tangent = direction(a);
        Vec3 forward = unit(a.attackerToTarget, tangent);
        Vec3 side = unit(new Vec3(-forward.z, 0, forward.x), unit(a.partOutward, Vec3.ZERO));
        Vec3 horizontal = unit(tangent.multiply(1, 0, 1), forward.multiply(1, 0, 1));
        if (horizontal.lengthSqr() < 1e-6) horizontal = forward;
        if (horizontal.lengthSqr() < 1e-6) horizontal = new Vec3(0, 0, 1);
        double t = Math.clamp((a.damage - 8.0) / 20.0, 0.0, 1.0);
        t = t * t * (3.0 - 2.0 * t);
        double heavy = a.weapon == Weapon.AXE ? 1.08 : a.weapon == Weapon.MACE ? 1.12 : 1.0;
        double stroke = switch (a.stroke) {
            case HORIZONTAL -> 1.0;
            case DIAGONAL -> .92;
            case OVERHEAD -> .84;
            case QUICK -> .80;
            case THRUST -> .72;
        };
        double distance = (0.18 + 0.20 * t) * heavy * stroke;
        double lift = 0.20 + 0.115 * t + (a.stroke == Stroke.OVERHEAD ? 0.015 : 0);
        Random r = new Random(a.seed ^ 0x6b1f2a3dL);
        double jitter = (r.nextDouble() - .5) * .025;
        Vec3 lateral = side.scale((r.nextDouble() - .5) * .05 * (1 - t * .4));
        Vec3 velocity = bound(horizontal.scale(distance).add(lateral).add(0, lift, 0)
                .add(bound(safe(a.targetMotion), .16).scale(.35)), .55);
        Vec3 axis = unit(new Vec3(0, 1, 0).cross(horizontal), side);
        double rate = (0.17 + 0.14 * t) * (r.nextDouble() * .25 + .88);
        Vec3 spin = axis.scale(rate).add(horizontal.cross(new Vec3(0, 1, 0)).scale(rate * .12))
                .add(new Vec3(0, 1, 0).scale((r.nextDouble() - .5) * .025));
        return new Motion(velocity, spin);
    }
    static Piece type(CombatBodies.Segment part){
        return switch(part){case HEAD->Piece.HEAD;case TORSO->Piece.TORSO;case LEFT_LEG,RIGHT_LEG->Piece.LEG;default->Piece.ARM;};
    }
    /** Rotation maps already-centered, unflipped model geometry directly into world coordinates. */
    public static boolean releasePart(ClientLevel level,Vec3 center,Quaternionf rotation,ResourceLocation skin,CombatBodies.Segment part,boolean slim,Launch launch,CombatBodies.Trace trail,OnRest onRest){
        return releasePart(level,center,rotation,skin,part,slim,1f,launch,trail,onRest);
    }
    public static boolean releasePart(ClientLevel level,Vec3 center,Quaternionf rotation,ResourceLocation skin,CombatBodies.Segment part,boolean slim,float scale,Launch launch,CombatBodies.Trace trail,OnRest onRest){
        if(part==null||skin==null||launch==null||rotation==null||!Float.isFinite(scale)||scale<=0||scale>4)return false;
        Piece piece=type(part);Motion travel=motion(launch,piece);
        return CombatBodies.release(level,center,rotation,skin,part,slim,scale,ItemStack.EMPTY,piece,travel,launch.seed,trail,onRest);
    }
    public static boolean releaseItem(ClientLevel level,Vec3 center,Quaternionf rotation,ItemStack item,Launch launch,OnRest onRest){
        if(item==null||item.isEmpty()||launch==null||rotation==null)return false;
        Piece piece=item.getItem() instanceof ShieldItem?Piece.SHIELD:Piece.ITEM;
        return CombatBodies.release(level,center,rotation,null,null,false,1,item,piece,motion(launch,piece),launch.seed,null,onRest);
    }

    public static boolean releasePart(ClientLevel level,Vec3 center,Quaternionf rotation,ResourceLocation skin,CombatBodies.Segment part,boolean slim,float scale,ItemStack worn,Launch launch,CombatBodies.Trace trail,OnRest rest){
        return releasePart(level,center,rotation,skin,part,slim,scale,worn,ItemStack.EMPTY,launch,trail,rest);
    }
    public static boolean releasePart(ClientLevel level,Vec3 center,Quaternionf rotation,ResourceLocation skin,CombatBodies.Segment part,boolean slim,float scale,ItemStack worn,ItemStack boots,Launch launch,CombatBodies.Trace trail,OnRest rest){
        if(part==null||skin==null||launch==null||rotation==null||!Float.isFinite(scale)||scale<=0||scale>4)return false;
        Piece piece=type(part);
        return CombatBodies.release(level,center,rotation,skin,part,slim,scale,ItemStack.EMPTY,piece,motion(launch,piece),launch.seed,trail,rest,worn==null?ItemStack.EMPTY:worn,boots==null?ItemStack.EMPTY:boots,net.minecraft.world.item.ItemDisplayContext.FIXED,false,false);
    }
    public static boolean releaseItem(ClientLevel level,Vec3 center,Quaternionf rotation,ItemStack item,net.minecraft.world.item.ItemDisplayContext ctx,boolean mirror,Launch launch,OnRest rest){
        if(item==null||item.isEmpty()||launch==null||rotation==null||ctx==null)return false;
        Piece piece=item.getItem() instanceof ShieldItem?Piece.SHIELD:Piece.ITEM;
        return CombatBodies.release(level,center,rotation,null,null,false,1,item,piece,motion(launch,piece),launch.seed,null,rest,ItemStack.EMPTY,ItemStack.EMPTY,ctx,mirror,true);
    }
}

