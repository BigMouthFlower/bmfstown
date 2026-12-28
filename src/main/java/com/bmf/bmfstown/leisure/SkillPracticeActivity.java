package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.book.KnowledgeBooks;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;

/** Actual timed rehearsal: experience, not production, orders, materials or apprenticeship observations. */
final class SkillPracticeActivity implements LeisureActivity {
    private ProfessionType job;
    private int ticks;
    private long lastTick;
    public boolean canStart(Resident r,ServerLevel level){
        return r.getProfession().mainSkill()!=null && KnowledgeBooks.equipped(r,KnowledgeBooks.PRACTICE)
                && r.getTarget()==null && !r.isSleeping();
    }
    public boolean start(Resident r,ServerLevel level){
        if(!canStart(r,level))return false;
        job=r.getProfession(); ticks=0; lastTick=Long.MIN_VALUE; r.getNavigation().stop(); return true;
    }
    public boolean tick(Resident r,ServerLevel level){
        if(job==null)return false;
        if(r.getProfession()!=job || !canStart(r,level) || r.hurtTime>0) {job=null;return false;}
        if(lastTick==level.getGameTime())return true;
        lastTick=level.getGameTime();
        LeisureIcon.STUDY.signal(r);
        if(ticks%40==20)r.swing(InteractionHand.MAIN_HAND);
        if(++ticks<200)return true;
        var skill=job.mainSkill();
        job=null;
        r.addSkillXp(skill,5);
        return false;
    }
    public void abort(Resident r,ServerLevel level){job=null;}
}
