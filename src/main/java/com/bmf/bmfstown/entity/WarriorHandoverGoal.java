package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.social.DialogEngine;
import com.bmf.bmfstown.town.*;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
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
        final BlockPos anchor;
        UUID day, night;
        long nextLookup, replyAt, conversation;
        boolean greeted, finished, dayHere, nightHere;
        Meeting(long boundary, BlockPos anchor) { this.boundary=boundary; this.anchor=anchor; }
        boolean participant(UUID id) { return id.equals(day) || id.equals(night); }
    }

    private static boolean available(Resident r) {
        return r.isAlive() && !r.isRemoved() && !r.isSleeping() && !r.onStrike()
                && r.getTarget() == null && r.getWorkMode() != WorkMode.FOLLOW
                && WarriorDuty.local(r) && !r.isShelterHazardEscaping()
                && !r.getLeisureGoal().isSparring();
    }
    private static Resident warrior(ServerLevel level, Town town, UUID id) {
        return id != null && level.getEntity(id) instanceof Resident r && available(r)
                && town.id().equals(r.getIdentity().townId()) ? r : null;
    }

    private static Meeting meeting(ServerLevel level, Town town, long boundary) {
        var m = MEETINGS.get(town);
        if (m == null || m.boundary != boundary) {
            m = new Meeting(boundary, anchor(town));
            MEETINGS.put(town,m);
        }
        if (m.finished || m.day != null && m.night != null || level.getGameTime() < m.nextLookup) return m;
        m.nextLookup = level.getGameTime()+40;
        if (HostileEncounters.inBattle(level,town) || town.squads().lastHandover() == boundary) {
            m.finished = true;
            return m;
        }
        Resident day = null, night = null;
        for (var row : TownResidentDirectory.get(level).warriors(town.id())) {
            var r = warrior(level, town, row.id());
            if (r == null || !town.containsEntity(r.blockPosition())) continue;
            if (GuardSquads.night(r)) night = nearer(night,r,m.anchor);
            else day = nearer(day,r,m.anchor);
        }
        if (day != null && night != null) { m.day=day.getUUID(); m.night=night.getUUID(); }
        return m;
    }
    private static Resident nearer(Resident a, Resident b, BlockPos p) {
        if (a == null) return b;
        int cmp = Double.compare(a.blockPosition().distSqr(p), b.blockPosition().distSqr(p));
        return cmp < 0 || cmp == 0 && a.getUUID().compareTo(b.getUUID()) < 0 ? a : b;
    }

    @Override public boolean canUse() {
        long b = nextBoundary(self.level().getDayTime());
        if (b == NONE || !available(self) || !(self.level() instanceof ServerLevel level)) return false;
        town = TownSaveData.get(level).findTown(self.getIdentity().townId());
        if (town == null || !town.containsEntity(self.blockPosition())) return false;
        meeting = meeting(level, town, b);
        return !meeting.finished && meeting.participant(self.getUUID()) && canContinueToUse();
    }

    @Override public boolean canContinueToUse() {
        if (meeting == null || meeting.finished || nextBoundary(self.level().getDayTime()) != meeting.boundary
                || !(self.level() instanceof ServerLevel level)) return false;
        var day = warrior(level,town,meeting.day);
        var night = warrior(level,town,meeting.night);
        if (day == null || night == null || GuardSquads.night(day) || !GuardSquads.night(night)
                || WarriorDuty.mobilized(day) || WarriorDuty.mobilized(night)) {
            meeting.finished=true; return false;
        }
        return true;
    }

    @Override public boolean requiresUpdateEveryTick() { return true; }
    @Override public void start() {
        engaged=true;
        if (self.isWarrior()) WorkReasons.clear(self);
        var l = (ServerLevel)self.level();
        var p = meeting.anchor;
        if (!l.hasChunkAt(p)) { meeting.finished=true; return; }
        // Bounds may have been selected underground; for an open town centre use loaded surface
        // as a fallback only when no floor exists at the selected elevation.
        int dx = self.getUUID().equals(meeting.day) ? -1 : 1;
        var side = p.offset(dx,0,0);
        spot = standing(l,side,dx);
        if (spot == null && town.zones(TownWandMode.PLAZA).isEmpty() && l.hasChunkAt(side)) {
            spot = standing(l,l.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,side),dx);
        }
        if (spot == null) {meeting.finished=true;return;}
        self.getNavigation().stop();
    }
    private BlockPos standing(ServerLevel level,BlockPos near,int dx) {
        return NavOps.findStandable(level,near,2,near.getY()-2,near.getY()+3,null,
                p -> level.hasChunkAt(p) && (p.getX()-meeting.anchor.getX())*dx >= 0);
    }

    @Override public void tick() {
        if (spot==null || !canContinueToUse()) return;
        var level=(ServerLevel)self.level();
        boolean day=self.getUUID().equals(meeting.day);
        boolean here=self.distanceToSqr(spot.getBottomCenter()) <= 1.7
                && Math.abs(self.getY()-spot.getY())<1;
        if(day)meeting.dayHere=here;else meeting.nightHere=here;
        if(!here) {
            int needed=net.minecraft.util.Mth.ceil(Math.sqrt(self.blockPosition().distSqr(spot)))+10;
            int range=needed>self.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.FOLLOW_RANGE)?needed:0;
            if(NavOps.approachWithRange(self,spot,Speeds.normal(),false,range,false)==NavOps.Nav.STUCK) {
                if (self.isWarrior()) {
                    WorkReasons.set(self, WorkReasons.reason("path",
                            Component.translatable("work.bmfstown.label.handover_spot")));
                }
                meeting.finished=true;
            }
            return;
        }
        self.getNavigation().stop();
        Resident other=warrior(level,town,day?meeting.night:meeting.day);
        if(other==null){meeting.finished=true;return;}
        self.getLookControl().setLookAt(other,30,30);
        if(!meeting.dayHere || !meeting.nightHere || self.distanceToSqr(other)>25
                || !self.hasLineOfSight(other)) return;
        boolean dawn=Math.floorMod(meeting.boundary,24000L)==0;
        boolean outgoing=day!=dawn;
        if(outgoing && !meeting.greeted) {
            meeting.conversation=DialogEngine.newConversationId();
            if(!voice(self,dawn,true,meeting.conversation))return;
            meeting.greeted=true;
            meeting.replyAt=level.getGameTime()+REPLY_DELAY;
            town.squads().markHandover(meeting.boundary);
            TownSaveData.get(level).setDirty();
        } else if(!outgoing && meeting.greeted && level.getGameTime()>=meeting.replyAt) {
            if(voice(self,dawn,false,meeting.conversation)) {
                meeting.finished=true;
                if (self.isWarrior()) WorkReasons.clear(self);
                com.bmf.bmfstown.leisure.FamiliarFaces.afterSharedAction(level,self,other);
            }
        }
    }
    private static boolean voice(Resident r,boolean dawn,boolean outgoing,long conversation) {
        String key="dialog.bmfstown.warrior_handover."+(dawn?"dawn":"dusk")+"."+(outgoing?"outgoing":"incoming");
        var line=Component.translatableWithFallback(key,"");
        if(!line.getString().isBlank())return DialogEngine.sayDirect(r,line,conversation);
        // No authored line installed: respond audibly without leaking keys or fabricating prose.
        if(!DialogEngine.isMouthFree(r,r.level().getGameTime()))return false;
        r.playSound(SoundEvents.VILLAGER_YES,.65F,outgoing?.93F:1.05F);
        return true;
    }

    @Override public void stop() {
        if(engaged) {
            if(meeting!=null)meeting.finished=true;
            self.getNavigation().stop();
        }
        engaged=false; spot=null; meeting=null; town=null;
    }
}
