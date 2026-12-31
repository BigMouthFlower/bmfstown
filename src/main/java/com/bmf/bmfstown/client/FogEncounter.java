package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/** A local observation, not a mob. Nothing is spawned on the server or written into the world. */
@EventBusSubscriber(modid = BmfTown.MOD_ID, value = Dist.CLIENT)
public final class FogEncounter {
    private FogEncounter() {}
    public record Figure(int scene, Vec3 feet, float yaw) {}
    private static final int FOREST=1, MINE=2, BEHIND=3;
    private static final int NATURAL=0, FAST=1, COMMAND=2, OBSERVE=3;
    // Candidate values, per distinct qualifying activity, not per tick.
    private static final double[] CHANCE={0,.005,.0075,.003};
    private static final RandomSource ROLL=RandomSource.create();
    private static final long[][][] totals=new long[4][4][8];
    private static final class Activity {
        boolean consumed; int absent; long key=Long.MIN_VALUE, retry; Vec3 origin, end;
        void clear(){consumed=false;absent=0;key=Long.MIN_VALUE;retry=0;origin=end=null;}
        boolean nearbyGallery(Vec3 here){
            if(origin==null || end==null)return false;
            Vec3 axis=end.subtract(origin);
            double t=Math.clamp(here.subtract(origin).dot(axis)/Math.max(.001,axis.lengthSqr()),0d,1d);
            return here.distanceToSqr(origin.add(axis.scale(t)))<=9*9;
        }
    }
    private static final Activity[] sessions={null,new Activity(),new Activity(),new Activity()};
    private static ClientLevel world;
    private static LocalPlayer owner;
    private static int mode, armed, activeSource;
    private static long tick, nextSample, armUntil, placedAt, seenTick, nextNatural;
    private static long forcedRetry, initialActivityUntil;
    private static boolean policyActive;
    private static Figure active;
    private static boolean seen, approached;
    private static Vec3 firstObserver;

    public static Figure figure(){return FogContentClient.enabled()?active:null;}
    public static int pending(){return FogContentClient.enabled()?armed:0;}
    /** Local counters, never sent to the player or server. Sources: normal, accelerated, command, observation. */
    public static long[] counts(int source,int scene){
        if(source<0||source>=4||scene<1||scene>3)return new long[8];
        return totals[source][scene].clone();
    }
    private static void clearActive(boolean cancelled){
        if(active!=null) {
            if(!seen)totals[activeSource][active.scene()][4]++;
            if(cancelled)totals[activeSource][active.scene()][5]++;
        }
        active=null;seen=false;approached=false;firstObserver=null;
    }
    private static void disarm(boolean cancelled){
        if(armed>0 && cancelled)totals[COMMAND][armed][5]++;
        armed=0;
    }
    private static void resetContext(ClientLevel next,LocalPlayer player){
        clearActive(true);disarm(true);FogBehind.reset();FogForest.reset();
        for(int i=1;i<=3;i++)sessions[i].clear();
        mode=NATURAL;world=next;owner=player;nextSample=tick;policyActive=false;
    }
    /** Revoking world permission discards all pending/placed encounters without replay. */
    public static void disable(){
        resetContext(null,null);
    }
    private static boolean ready(){
        var mc=Minecraft.getInstance();
        if(mc.level!=world || mc.player!=owner)resetContext(mc.level,mc.player);
        if(world==null || owner==null || !owner.isAlive() || owner.isSpectator()){
            if(active!=null || armed!=0)resetContext(mc.level,mc.player);
            return false;
        }
        if(!FogContentClient.enabled()){
            if(policyActive || active!=null || armed!=0)resetContext(mc.level,mc.player);
            return false;
        }
        if(!policyActive){
            policyActive=true;
            // Prime new client terrain caches without treating an activity that preceded permission
            // as a newly completed opportunity. Ordinary activity transitions resume afterwards.
            initialActivityUntil=tick+100;
        }
        return true;
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e){resetContext(null,null);}
    public static void command(int action){
        if(action<0 || action>5 || !ready())return;
        clearActive(true);disarm(true);
        if(action==0 || action>=4){
            int newMode=action==4?FAST:action==5?OBSERVE:NATURAL;
            if(mode!=newMode)for(int s=1;s<=3;s++)sessions[s].clear();
            mode=newMode;
        }else{armed=action;armUntil=tick+1800;}
        nextSample=tick;forcedRetry=tick;
    }
    @SubscribeEvent public static void advance(ClientTickEvent.Post event){
        if(!ready() || Minecraft.getInstance().isPaused())return;
        tick++;
        FogForest.tick(world,owner);
        if(armed!=0 && tick>=armUntil)disarm(true);
        if(active!=null){
            Vec3 f=active.feet();
            if(!world.hasChunkAt(BlockPos.containing(f))
                    || (!seen && (owner.distanceToSqr(f)>72*72 || tick-placedAt>1200))
                    || (active.scene()==MINE && (tick%5==0 && !FogMine.stillDark(world,f)))){
                clearActive(true);
            }else if(active.scene()==FOREST && seen && !approached){
                // A head turn or a stationary pivot cannot shorten the foot-to-foot distance.
                double first=firstObserver.distanceTo(f);
                if(first-owner.position().distanceTo(f)>.65)approached=true;
            }
        }
    }
    private static boolean activity(int s){
        return switch(s){case FOREST->FogForest.inActivity(world,owner);case MINE->FogMine.inActivity(world,owner);default->FogBehind.inActivity(world,owner);};
    }
    private static Vec3 candidate(int s,FogSight sight){
        java.util.function.Predicate<Vec3> hidden=f->sight.hidden(s,f);
        return switch(s){case FOREST->FogForest.find(world,owner,hidden);case MINE->FogMine.find(world,owner,hidden);default->FogBehind.find(world,owner,hidden);};
    }
    private static void place(int s,int source,Vec3 f){
        Vec3 delta=owner.position().subtract(f);
        active=new Figure(s,f,(float)Math.toDegrees(Math.atan2(-delta.x,delta.z)));
        activeSource=source;seen=false;approached=false;firstObserver=null;placedAt=tick;
        totals[source][s][2]++;
        if(source==NATURAL)nextNatural=tick+(24L*60*20)+ROLL.nextInt(28*60*20+1);
    }
    private static void sample(FogSight sight){
        final boolean forced=armed!=0;
        if(forced){
            int s=armed;
            if(!activity(s) || (s==BEHIND && !FogBehind.isOpen(world,owner)))return;
            if(tick<forcedRetry)return;
            forcedRetry=tick+(s==BEHIND?4:20);
            Vec3 f=candidate(s,sight);
            if(f==null)return;
            totals[COMMAND][s][0]++;totals[COMMAND][s][1]++;place(s,COMMAND,f);armed=0;
            sessions[s].consumed=true;
            return;
        }
        if(active!=null && activeSource==COMMAND)return;
        for(int s=1;s<=3;s++){
            Activity a=sessions[s];
            if(!activity(s)){
                if(s==MINE && a.consumed && a.nearbyGallery(owner.position()))continue;
                if(++a.absent>=5)a.clear();
                continue;
            }
            a.absent=0;
            if(mode==NATURAL && tick<initialActivityUntil && !a.consumed){
                a.consumed=true;
                if(s==MINE)a.key=FogMine.activityKey(world,owner);
                continue;
            }
            // Only a genuinely different corridor counts; turning at the same corner does not.
            if(s==MINE){
                long k=FogMine.activityKey(world,owner);
                if(a.consumed && k!=a.key && !a.nearbyGallery(owner.position()))a.clear();
                a.key=k;
            }
            if(a.consumed || (s==BEHIND && !FogBehind.isOpen(world,owner)))continue;
            if(tick<a.retry)continue;
            a.retry=tick+(s==BEHIND?10:40);
            Vec3 f=candidate(s,sight);
            if(f==null)continue;
            if(s==MINE){a.origin=owner.position();a.end=f;}
            a.consumed=true;
            totals[mode][s][0]++;
            if(mode==OBSERVE)continue;
            if(mode==NATURAL && tick<nextNatural){totals[mode][s][6]++;continue;}
            if(active!=null){totals[mode][s][7]++;continue;}
            if(mode!=FAST && ROLL.nextDouble()>=CHANCE[s])continue;
            totals[mode][s][1]++;place(s,mode,f);
        }
    }
    static boolean shouldWithdraw(int scene,boolean approached,boolean visible,long sinceSeen,boolean centered,boolean far){
        // Called only after the figure actually entered an unobstructed view without an open GUI.
        return switch(scene){
            case FOREST -> !visible && (approached || far);
            case MINE -> !visible;
            case BEHIND -> !visible || (sinceSeen>=2 && centered);
            default -> false;
        };
    }
    @SubscribeEvent public static void render(RenderLevelStageEvent event){
        if(event.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES || !ready())return;
        if(Minecraft.getInstance().getCameraEntity()!=owner)return;
        boolean paused=Minecraft.getInstance().isPaused();
        boolean scan=!paused && tick>=nextSample;
        if(!scan && active==null)return;
        FogSight sight=new FogSight(event,world,owner);
        if(scan){
            nextSample=tick+(armed!=0?4:20);
            sample(sight);
        }
        if(active==null)return;
        int s=active.scene();
        boolean onscreen=sight.visible(s,active.feet(),active.yaw());
        boolean uncovered=Minecraft.getInstance().screen==null;
        if(!paused && uncovered){
            if(onscreen && !seen){
                seen=true;firstObserver=owner.position();seenTick=tick;totals[activeSource][s][3]++;
            }else if(seen && shouldWithdraw(s,approached,onscreen,tick-seenTick,s==BEHIND && sight.central(active.feet().add(0,1.60,0)),
                    owner.distanceToSqr(active.feet())>72*72)){
                clearActive(false);return;
            }
        }
        // The model's normal depth test, not the observer rays, determines each actual drawn pixel.
        FogWatcherRender.draw(event,active.feet(),active.yaw(),s==MINE);
    }
}
