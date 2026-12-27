package com.bmf.bmfstown.town;

import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.entity.NavOps;
import com.bmf.bmfstown.entity.Resident;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.level.pathfinder.Path;
import java.util.EnumSet;
import java.util.List;

/** Migration keeps its original host and obtains citizenship only on physical arrival. */
public final class MigrantArrivalGoal extends Goal {
    private final Resident r;
    private long next, nextValidation, lastMotion;
    private int cursor,pass;
    private BlockPos lastPos;
    private boolean walking, legImproved, observing;
    private long lastGame=Long.MIN_VALUE,lastDay;
    private String progressKey;
    public MigrantArrivalGoal(Resident r){this.r=r;setFlags(EnumSet.of(Flag.MOVE));}
    private boolean appropriate(){
        return Migrants.marked(r)&&r.isAlive()&&r.getIdentity().isWanderer()&&!r.getIdentity().isForeignVisitor()
                &&!r.isPassenger()&&!r.isSleeping()&&!r.isInWaterOrBubble()&&!r.isOnFire()
                &&r.getTarget()==null&&!r.isUnderThreat();
    }
    @Override public boolean canUse(){return appropriate()&&r.level() instanceof ServerLevel l&&Migrants.ticket(l,r)!=null;}
    @Override public boolean canContinueToUse(){return canUse();}
    @Override public boolean requiresUpdateEveryTick(){return true;}
    @Override public void start(){walking=false;lastGame=Long.MIN_VALUE;r.getNavigation().stop();advance();}
    @Override public void tick(){advance();}
    @Override public void stop(){walking=false;observing=false;lastGame=Long.MIN_VALUE;r.getNavigation().stop();}

    private void advance(){
        if(!(r.level() instanceof ServerLevel level))return;
        var t=Migrants.ticket(level,r);if(t==null)return;
        long now=level.getGameTime();
        var town=TownSaveData.get(level).findTown(t.target());
        if(town!=null&&!town.dimension().equals(level.dimension().location().toString()))town=null;
        var state=MigrantReception.state(r);
        if(state.getBoolean("Leaving")){leave(level,town,now);return;}
        if(state.getBoolean("Unresolved")&&observing){
            long age=observedTicks(state.getLong("Observed"),lastGame,lastDay,now,level.getDayTime());
            state.putLong("Observed",age);
        }
        lastGame=now;lastDay=level.getDayTime();
        if(town==null){
            if(walking){walking=false;r.getNavigation().stop();}
            if(now>=next){next=now+25;blocked(level,town,now);}
            return;
        }
        if(MigrantReception.arrived(level,r,town)){
            if(TownMembership.join(level,r,town,null))r.getNavigation().stop();
            return;
        }
        if(walking){
            if(now>=nextValidation){
                nextValidation=now+20;
                if(!MigrantReception.assigned(level,r,town)){r.getNavigation().stop();walking=false;next=now;}
            }
            var pos=r.blockPosition();
            if(!pos.equals(lastPos)){
                lastPos=pos;lastMotion=now;
                if(walking&&progressKey!=null&&state.contains("Stand")){
                    // Moving back and forth or changing stand within the same venue cannot
                    // repeatedly erase an unresolved failure. Only new physical ground counts.
                    legImproved|=progress(state,progressKey,BlockPos.of(state.getLong("Stand")),pos);
                }
            }
            if(walking && !r.getNavigation().isDone() && now-lastMotion<80)return;
            if(walking && (now-lastMotion>=80 || !legImproved) && state.contains("Stand")){
                NavOps.blacklist(r,BlockPos.of(state.getLong("Stand")));
                blocked(level,town,now);
                if(state.getBoolean("Leaving") || r.isRemoved())return;
            }
            walking=false;r.getNavigation().stop();next=Math.max(next,now+1);
        }
        if(now<next)return;
        next=now+20;
        // Bound path queries per retry, not the distance or number of eligible public venues.
        var venues=MigrantReception.venues(town,r);
        for(int probes=0;cursor<venues.size()&&probes<3;probes++){
            var v=venues.get(cursor++);var route=MigrantReception.publicRoute(level,town,r,v.zone(),pass);
            if(route!=null&&use(level,town,route,now)){cursor=0;return;}
        }
        if(cursor<venues.size())return;
        var route=MigrantReception.fallbackRoute(level,town,r,pass++);
        cursor=0;
        if(route!=null&&use(level,town,route,now))return;
        MigrantReception.clear(r);
        // An unloaded town is not proof that the traveller is stranded. Wait for usable evidence.
        if(Migrants.areas(town).stream().anyMatch(b->level.hasChunkAt(new BlockPos(
                Math.clamp(r.getBlockX(),b[0].getX(),b[1].getX()),r.getBlockY(),
                Math.clamp(r.getBlockZ(),b[0].getZ(),b[1].getZ())))))blocked(level,town,now);
        else observing=false;
    }
    private boolean use(ServerLevel level,Town town,MigrantReception.Route route,long now){
        MigrantReception.select(r,town,route);
        if(MigrantReception.arrived(level,r,town)){
            if(TownMembership.join(level,r,town,null)){r.getNavigation().stop();return true;}
        }
        if(route.path()!=null&&r.getNavigation().moveTo(route.path(),Speeds.normal())){
            walking=true;observing=true;lastPos=r.blockPosition();lastMotion=now;nextValidation=now+20;
            progressKey=route.zone()==null?"Fallback":route.zone().id().toString();
            legImproved=false;progress(MigrantReception.state(r),progressKey,route.stand(),lastPos);
            return true;
        }
        MigrantReception.clear(r);return false;
    }
    /** Only add days actually observed while the route was eligible for retries. Pauses preserve debt. */
    static long observedTicks(long age,long previousGame,long previousDay,long game,long day){
        if(previousGame==Long.MIN_VALUE||game<previousGame||game-previousGame>40||day<=previousDay)return age;
        long limit=Wanderers.EXPIRE_DAYS*24000L;
        return Math.min(limit,age+Math.min(limit,day-previousDay));
    }
    static boolean progress(net.minecraft.nbt.CompoundTag s,String key,BlockPos stand,BlockPos pos){
        var map=s.getCompound("Progress");
        if(!s.contains("Progress"))s.put("Progress",map);
        if(!map.contains(key)){
            var entry=new net.minecraft.nbt.CompoundTag();entry.putLong("Anchor",stand.asLong());entry.putDouble("Best",pos.distSqr(stand));
            map.put(key,entry);return false;
        }
        var entry=map.getCompound(key);double d=pos.distSqr(BlockPos.of(entry.getLong("Anchor")));
        if(d>=entry.getDouble("Best"))return false;
        entry.putDouble("Best",d);s.putLong("Observed",0L);return true;
    }
    private void blocked(ServerLevel l,Town town,long now){
        var s=MigrantReception.state(r);
        observing=true;s.putBoolean("Unresolved",true);
        if(s.getLong("Observed")<Wanderers.EXPIRE_DAYS*24000L)return;
        s.putBoolean("Leaving",true);s.remove("Exit");
        r.getNavigation().stop();walking=false;
        next=now;leave(l,town,now);
    }
    private void leave(ServerLevel l,Town town,long now){
        var s=MigrantReception.state(r);
        // GroundPathNavigation cannot produce a meaningful walking path while a just-loaded
        // or just-spawned resident is not grounded. That is not evidence of a blocked exit.
        if(!r.onGround())return;
        if(s.contains("Exit")){
            var exit=BlockPos.of(s.getLong("Exit"));
            if(r.blockPosition().equals(exit)){
                r.getNavigation().stop();MigrationLedger.virtualize(l,r);return;
            }
            if(walking){
                if(!r.blockPosition().equals(lastPos)){lastPos=r.blockPosition();lastMotion=now;}
                if(!r.getNavigation().isDone()&&now-lastMotion<80)return;
                // Navigation finishing/stopping is not itself a physical exit.
                failedExit(l,now);return;
            }
            if(now<next)return;
            Path p=r.getNavigation().createPath(exit,0);
            if(p!=null&&p.canReach()&&r.getNavigation().moveTo(p,Speeds.normal())){
                walking=true;lastPos=r.blockPosition();lastMotion=now;return;
            }
            failedExit(l,now);return;
        }
        if(now<next)return;
        next=now+25;
        BlockPos here=r.blockPosition();
        // Real, short local departure, not a path to the coordinates of a distant faction.
        double cx=town==null?here.getX():town.min().getX()+(town.max().getX()-town.min().getX())*.5;
        double cz=town==null?here.getZ():town.min().getZ()+(town.max().getZ()-town.min().getZ())*.5;
        double base=(here.getX()==cx&&here.getZ()==cz)?r.getRandom().nextDouble()*Math.PI*2:
                Math.atan2(here.getZ()-cz,here.getX()-cx);
        for(double off:List.of(0.,.6,-.6,1.2,-1.2,Math.PI))for(int dist:new int[]{10,5,3}){
            int x=here.getX()+(int)Math.round(Math.cos(base+off)*dist), z=here.getZ()+(int)Math.round(Math.sin(base+off)*dist);
            var flat=new BlockPos(x,here.getY(),z);
            if(!l.hasChunkAt(flat))continue;
            var dest=Migrants.free(l,flat)?flat:Migrants.ground(l,x,z);
            if(dest==null||NavOps.hazardousColumn(l,dest))continue;
            var path=r.getNavigation().createPath(dest,0);
            if(path==null||!path.canReach()||path.getNodeCount()<2||!r.getNavigation().moveTo(path,Speeds.normal()))continue;
            s.putLong("Exit",dest.asLong());walking=true;lastMotion=now;lastPos=here;return;
        }
        failedExit(l,now);
    }
    private void failedExit(ServerLevel level,long now){
        // A missed probe or briefly occupied doorway must not erase a person at their feet.
        // Only genuine, repeated local path failure after the full abnormal period may do so.
        var s=MigrantReception.state(r);
        r.getNavigation().stop();walking=false;s.remove("Exit");next=now+25;
        int failed=s.getInt("ExitMisses")+1;s.putInt("ExitMisses",failed);
        if(failed>=3)MigrationLedger.virtualize(level,r);
    }
}