package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.book.KnowledgeBooks;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.util.DefaultRandomPos;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;
import java.util.EnumSet;

/** One short, navigable disengagement. Keep the target so normal duty resumes when the maneuver ends. */
public final class BookRetreatGoal extends Goal {
    private final Resident r; private LivingEntity threat; private Path path; private long until;
    private static final String RETRY="bmfstown:book_retreat_retry";
    public BookRetreatGoal(Resident r){this.r=r;setFlags(EnumSet.of(Flag.MOVE));}
    public boolean canUse(){
        if(!r.isWarrior() || !KnowledgeBooks.equipped(r,KnowledgeBooks.RETREAT) || r.getHealth()>=.35f*r.getMaxHealth()
                || r.level().getGameTime()<r.getPersistentData().getLong(RETRY) || r.isPassenger())return false;
        threat=r.getTarget(); if(threat==null || !threat.isAlive() || r.distanceToSqr(threat)>100)return false;
        Vec3 away=DefaultRandomPos.getPosAway(r,10,4,threat.position());
        r.getPersistentData().putLong(RETRY,r.level().getGameTime()+40);
        if(away==null || away.distanceToSqr(threat.position())<=r.distanceToSqr(threat))return false;
        path=r.getNavigation().createPath(away.x,away.y,away.z,0);
        return path!=null && path.canReach();
    }
    public void start(){ until=r.level().getGameTime()+80; r.getPersistentData().putLong(RETRY,until+240);LandGait.route(r,path); }
    public boolean canContinueToUse(){return r.level().getGameTime()<until && r.isWarrior() && KnowledgeBooks.equipped(r,KnowledgeBooks.RETREAT)
            && threat!=null && threat.isAlive() && r.getHealth()<.45f*r.getMaxHealth() && r.distanceToSqr(threat)<144 && !r.getNavigation().isDone();}
    public void stop(){ r.getNavigation().stop();threat=null;path=null; }
}
