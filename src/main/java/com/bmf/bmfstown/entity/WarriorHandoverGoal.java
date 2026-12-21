package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.social.DialogEngine;
import com.bmf.bmfstown.town.*;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.*;

/** Cosmetic rendezvous before a watch changes. Never owns the duty clock or the combat target. */
final class WarriorHandoverGoal extends Goal {
    private static final int HALF = 12000, LEAD = 400, REPLY_DELAY = 24;
    private static final long NONE = Long.MIN_VALUE;
    private static final Map<Town, Meeting> MEETINGS = new WeakHashMap<>();
    private final Resident self;
    private Meeting meeting;
    private Town town;
    private boolean engaged;
    private BlockPos spot;

    WarriorHandoverGoal(Resident self) {
        this.self = self;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    /** The boundary itself belongs entirely to the new shift, including after skipped time. */
    static long nextBoundary(long time) {
        return Math.floorMod(time, HALF) >= HALF - LEAD ? Math.floorDiv(time, HALF) * HALF + HALF : NONE;
    }

    static BlockPos center(BlockPos lo, BlockPos hi) {
        return new BlockPos((int)Math.floorDiv((long)lo.getX()+hi.getX(), 2), lo.getY(),
                (int)Math.floorDiv((long)lo.getZ()+hi.getZ(), 2));
    }

    static BlockPos anchor(Town town) {
        var middle = center(town.min(), town.max());
        return town.zones(TownWandMode.PLAZA).stream()
                .min(Comparator.<TownZone>comparingDouble(z -> {
                    BlockPos p = center(z.min(), z.max());
                    return p.distSqr(middle);
                }).thenComparing(TownZone::id))
                .map(z -> center(z.min(), z.max())).orElse(middle);
    }

    private static final class Meeting {
        final long boundary;
        final Map<UUID,BlockPos> places=new LinkedHashMap<>();
        final Set<UUID> present=new HashSet<>(), nights=new HashSet<>(), excluded=new HashSet<>();
        long nextLookup,replyAt,conversation;
        UUID listener;
        BlockPos anchor;
        final Map<UUID,Long> nextJoin=new HashMap<>();
        boolean greeted,replied,finished;
        Meeting(long boundary) { this.boundary=boundary; }
    }
    private static boolean available(Resident r) {
        return WarriorDuty.local(r) && r.isAlive() && !r.isRemoved() && !r.isSleeping()
                && !r.onStrike() && r.getTarget()==null && r.getWorkMode()!=WorkMode.FOLLOW
                && !r.isShelterHazardEscaping() && !r.getLeisureGoal().isSparring();
    }

    // Opposing ranks expand around the centre, without placing two soldiers on one block.
    static BlockPos rankSlot(BlockPos center,boolean night,int index,int count) {
        int width=Math.max(1,(int)Math.ceil(Math.sqrt(count)));
        int column=index%width;
        int z=(column%2==0 ? -column/2 : (column+1)/2);
        return center.offset((night?1:-1)*(2+2*(index/width)),0,2*z);
    }

    private static int range(Resident r,BlockPos p) {
        int n=net.minecraft.util.Mth.ceil(Math.sqrt(r.blockPosition().distSqr(p)))+10;
        return n>r.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.FOLLOW_RANGE)?n:0;
    }

    static Map<UUID,BlockPos> layout(ServerLevel level,Town town,List<Resident> roster,BlockPos center) {
        Map<UUID,BlockPos> result=new LinkedHashMap<>();
        Set<BlockPos> used=new HashSet<>();
        int day=0,night=0;
        for(Resident r:roster) {
            boolean n=GuardSquads.night(r);
            BlockPos ideal=rankSlot(center,n,n?night++:day++,roster.size());
            var floor=reachableSlot(level,town,r,ideal,used);
            if(floor!=null) {used.add(floor);result.put(r.getUUID(),floor);}
        }
        return result;
    }

    // Standability is not reachability (two balconies can be adjacent with no connecting stairs).
    // Try the closest surface and alternatives without running a path search for each block.
    private static BlockPos reachableSlot(ServerLevel level,Town town,Resident r,BlockPos ideal,Set<BlockPos> used) {
        if(!level.hasChunkAt(ideal))return null;
        Set<BlockPos> rejected=new HashSet<>();
        var starts=new LinkedHashSet<BlockPos>();
        starts.add(ideal);
        starts.add(level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,ideal));
        for(var start:starts)for(int i=0;i<4;i++) {
            var floor=NavOps.findStandable(level,start,3,start.getY()-2,start.getY()+3,null,
                    p->level.hasChunkAt(p)&&town.containsEntity(p)&&!rejected.contains(p)
                            && level.getFluidState(p).isEmpty() && level.getFluidState(p.above()).isEmpty()
                            && used.stream().noneMatch(s->s.getX()==p.getX()&&s.getZ()==p.getZ()));
            if(floor==null)break;
            if(NavOps.canReachStandingSpot(level,r,floor,range(r,floor)))return floor;
            rejected.add(floor);
        }
        return null;
    }

    private static void joinIfLate(ServerLevel level,Town town,Meeting m,Resident r) {
        var id=r.getUUID();
        if(m.anchor==null||m.greeted||m.finished||m.excluded.contains(id)||m.places.containsKey(id))return;
        long now=level.getGameTime();
        if(now<m.nextJoin.getOrDefault(id,Long.MIN_VALUE))return;
        m.nextJoin.put(id,now+40);
        boolean night=GuardSquads.night(r);
        int index=(int)m.places.keySet().stream().filter(x->m.nights.contains(x)==night).count();
        var ideal=rankSlot(m.anchor,night,index,m.places.size()+1);
        var floor=reachableSlot(level,town,r,ideal,new HashSet<>(m.places.values()));
        if(floor!=null) {
            m.places.put(id,floor);
            if(night)m.nights.add(id);else m.nights.remove(id);
        }
    }

    private static Meeting meeting(ServerLevel level,Town town,long boundary) {
        var m=MEETINGS.get(town);
        if(m==null||m.boundary!=boundary) {
            m=new Meeting(boundary);MEETINGS.put(town,m);
        }
        if(m.finished||m.greeted||!m.places.isEmpty()||level.getGameTime()<m.nextLookup)return m;
        if(town.squads().lastHandover()==boundary||HostileEncounters.inBattle(level,town)) {m.finished=true;return m;}
        m.nextLookup=level.getGameTime()+40;
        List<Resident> roster=new ArrayList<>();
        for(var row:TownResidentDirectory.get(level).warriors(town.id()))
            if(level.getEntity(row.id()) instanceof Resident r&&available(r)&&town.containsEntity(r.blockPosition())
                    &&town.id().equals(r.getIdentity().townId()))roster.add(r);
        roster.sort(Comparator.comparing(Resident::getUUID));
        m.nights.clear();
        for(var r:roster)if(GuardSquads.night(r))m.nights.add(r.getUUID());
        if(m.nights.isEmpty()||m.nights.size()==roster.size())return m;
        BlockPos middle=center(town.min(),town.max());
        var plazas=new ArrayList<>(town.zones(TownWandMode.PLAZA));
        plazas.sort(Comparator.<TownZone>comparingDouble(z->center(z.min(),z.max()).distSqr(middle)).thenComparing(TownZone::id));
        var anchors=new LinkedHashSet<BlockPos>();
        for(var z:plazas)anchors.add(center(z.min(),z.max()));
        anchors.add(middle);
        // If the preferred site cannot accommodate the two shifts, try the next registered
        // square, then the centre. Keep the best viable partial layout if none fits all.
        Map<UUID,BlockPos> best=Map.of();
        for(var a:anchors) {
            var layout=layout(level,town,roster,a);
            if(layout.size()>best.size()&&layout.keySet().stream().anyMatch(m.nights::contains)
                    && !m.nights.containsAll(layout.keySet())){best=layout;m.anchor=a;}
            if(best.size()==roster.size())break;
        }
        m.places.putAll(best);
        return m;
    }

    @Override public boolean canUse() {
        long b=nextBoundary(self.level().getDayTime());
        if(b==NONE||!available(self)||!(self.level() instanceof ServerLevel level))return false;
        town=TownSaveData.get(level).findTown(self.getIdentity().townId());
        if(town==null||!town.containsEntity(self.blockPosition()))return false;
        meeting=meeting(level,town,b);
        joinIfLate(level,town,meeting,self);
        spot=meeting.places.get(self.getUUID());
        return spot!=null&&canContinueToUse();
    }
    @Override public boolean canContinueToUse() {
        return meeting!=null&&!meeting.finished&&nextBoundary(self.level().getDayTime())==meeting.boundary
                &&available(self)&&!WarriorDuty.mobilized(self)&&!meeting.excluded.contains(self.getUUID())
                &&town.id().equals(self.getIdentity().townId())&&meeting.nights.contains(self.getUUID())==GuardSquads.night(self);
    }
    @Override public boolean requiresUpdateEveryTick() {return true;}
    @Override public void start() {engaged=true;WorkReasons.clear(self);self.getNavigation().stop();}
    @Override public void tick() {
        if(!canContinueToUse())return;
        var level=(ServerLevel)self.level();
        var id=self.getUUID();
        boolean here=self.blockPosition().equals(spot)&&self.distanceToSqr(spot.getBottomCenter())<=.81;
        if(!here) {
            meeting.present.remove(id);
            int search=range(self,spot);
            if((search==0?NavOps.approachExactStand(self,spot,Speeds.normal()):NavOps.approachWithRange(self,spot,Speeds.normal(),false,search,false))==NavOps.Nav.STUCK) {
                meeting.excluded.add(id);
                WorkReasons.set(self,WorkReasons.reason("path",Component.translatable("work.bmfstown.label.handover_spot")));
            }
            return;
        }
        meeting.present.add(id);self.getNavigation().stop();
        boolean dawn=Math.floorMod(meeting.boundary,24000L)==0;
        boolean outgoing=GuardSquads.night(self)==dawn;
        if(meeting.greeted) {
            long now=level.getGameTime();
            // If the designated responder left or was called away, another incoming guard
            // may take the reply; the event never alters the actual duty boundary.
            if(!meeting.replied&&!outgoing&&now>=meeting.replyAt&&(id.equals(meeting.listener)||now>=meeting.replyAt+12)
                    && voice(self,dawn,false,meeting.conversation))meeting.replied=true;
            return;
        }
        // An unloaded soldier, an obstructed route or a new emergency must never hold duty.
        // Give both ranks the gathering window; near the bell, those present hand over.
        if(meeting.boundary-level.getDayTime()>REPLY_DELAY+20)return;
        if(meeting.present.size()+meeting.excluded.size()<meeting.places.size()
                &&meeting.boundary-level.getDayTime()>REPLY_DELAY+10)return;
        if(!outgoing)return;
        Resident nearest=null;
        for(var other:meeting.present) {
            if(meeting.nights.contains(other)==GuardSquads.night(self))continue;
            if(level.getEntity(other) instanceof Resident r&&available(r)&&self.hasLineOfSight(r)
                    &&(nearest==null||self.distanceToSqr(r)<self.distanceToSqr(nearest)))nearest=r;
        }
        if(nearest==null)return;
        self.getLookControl().setLookAt(nearest,30,30);
        nearest.getLookControl().setLookAt(self,30,30);
        long conversation=DialogEngine.newConversationId();
        if(!voice(self,dawn,true,conversation))return;
        meeting.conversation=conversation;meeting.listener=nearest.getUUID();
        meeting.greeted=true;meeting.replyAt=level.getGameTime()+REPLY_DELAY;
        town.squads().markHandover(meeting.boundary);TownSaveData.get(level).setDirty();
    }
    private static boolean voice(Resident r,boolean dawn,boolean outgoing,long conversation) {
        String key="dialog.bmfstown.warrior_handover."+(dawn?"dawn":"dusk")+"."+(outgoing?"outgoing":"incoming");
        var line=Component.translatableWithFallback(key,"");
        if(!line.getString().isBlank())return DialogEngine.sayDirect(r,line,conversation);
        // Empty authored slot: finish choreography without a sound, bubble or substitute text.
        return true;
    }

    @Override public void stop() {
        if(engaged) {
            if(meeting!=null)meeting.present.remove(self.getUUID());
            self.getNavigation().stop();
        }
        engaged=false; spot=null; meeting=null; town=null;
    }
}
