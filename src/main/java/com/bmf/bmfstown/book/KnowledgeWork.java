package com.bmf.bmfstown.book;

import com.bmf.bmfstown.entity.PracticeObserver;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.EfficiencyResult;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import net.minecraft.server.level.ServerLevel;
import java.util.WeakHashMap;

/** Progress is written only from an effective labor tick or a confirmed job completion. Queries never advance it. */
public final class KnowledgeWork {
    private static final String LAST="bmfstown:flow_last", TICKS="bmfstown:flow_ticks", JOB="bmfstown:flow_job",
            DAY="bmfstown:gradient_day", DONE="bmfstown:gradient_done";
    public static final int FLOW_GAP=200, FLOW_RAMP=1200, RADIUS=8;
    private record Count(long at,int count) {}
    // Per-resident ephemeral neighbor result; weak keys cannot retain removed entities or their worlds.
    private static final WeakHashMap<Resident,Count> nearby=new WeakHashMap<>();
    private KnowledgeWork() {}

    public static void active(Resident r){
        if(!KnowledgeBooks.equipped(r,KnowledgeBooks.FLOW) || !KnowledgeBooks.CRAFT.contains(r.getProfession()))return;
        var data=r.getPersistentData(); long now=r.level().getGameTime(); String job=r.getProfession().getSerializedName();
        long elapsed=now-data.getLong(LAST);
        boolean continuing=data.contains(LAST) && job.equals(data.getString(JOB)) && elapsed>=0 && elapsed<=FLOW_GAP;
        if(continuing && elapsed==0)return;
        data.putInt(TICKS, continuing ? Math.min(FLOW_RAMP,data.getInt(TICKS)+1) : 1);
        if(!continuing)data.putString(JOB,job);
        data.putLong(LAST,now);
    }
    public static void completed(Resident r,ProfessionType work){
        if(!(r.level() instanceof ServerLevel level) || work!=r.getProfession())return;
        if(KnowledgeBooks.equipped(r,KnowledgeBooks.GRADIENT)){
            var data=r.getPersistentData();long day=Math.floorDiv(level.getDayTime(),24000);
            int n=data.getLong(DAY)==day ? data.getInt(DONE):0;
            data.putInt(DONE,(int)Math.min(Integer.MAX_VALUE,(long)Math.max(0,n)+1));data.putLong(DAY,day);
        }
        PracticeObserver.observe(level,r,work);
    }
    public static double gradient(int n){return 1.2-Math.pow(1-2.4*.07,2.0*Math.max(0,n));}
    static int others(Resident r){
        if(!(r.level() instanceof ServerLevel level))return 0;
        long now=level.getGameTime(); Count old=nearby.get(r);
        if(old!=null && now>=old.at() && now-old.at()<20)return old.count();
        int count=level.getEntitiesOfClass(Resident.class,r.getBoundingBox().inflate(RADIUS),
                other -> other!=r && other.isAlive() && other.distanceToSqr(r)<=RADIUS*RADIUS
                        && KnowledgeBooks.equipped(other,KnowledgeBooks.TOGETHER)).size();
        nearby.put(r,new Count(now,count));return count;
    }
    public static boolean adjustsWork(Resident r) {
        return r!=null && (KnowledgeBooks.equipped(r,KnowledgeBooks.GRADIENT)
                || KnowledgeBooks.equipped(r,KnowledgeBooks.FLOW)||KnowledgeBooks.equipped(r,KnowledgeBooks.TOGETHER));
    }
    public static void apply(EfficiencyResult.Calculation c,Resident r,ProfessionType job){
        if(job==ProfessionType.WARRIOR || job==ProfessionType.NONE || r.getGrowth().abilitiesSuppressed())return;
        String id=r.getKnowledge().equippedBookId();
        if(id.isEmpty() || !r.getKnowledge().isLearned(id))return;
        var data=r.getPersistentData(); String key="book.bmfstown.special."+id+".name";
        switch(id){
            case KnowledgeBooks.FLOW -> {
                long gap=r.level().getGameTime()-data.getLong(LAST);
                if(KnowledgeBooks.CRAFT.contains(job) && job.getSerializedName().equals(data.getString(JOB)) && gap>=0 && gap<=FLOW_GAP)
                    c.apply(EfficiencyResult.Op.MULTIPLY,key,"",1+.2*Math.clamp(data.getInt(TICKS),0,FLOW_RAMP)/FLOW_RAMP);
            }
            case KnowledgeBooks.GRADIENT -> c.apply(EfficiencyResult.Op.MULTIPLY,key,"",
                    gradient(data.getLong(DAY)==Math.floorDiv(r.level().getDayTime(),24000)?data.getInt(DONE):0));
            case KnowledgeBooks.TOGETHER -> c.apply(EfficiencyResult.Op.SET,key,"",Math.max(.1,c.value()-.15+.05*others(r)));
            default -> {}
        }
    }
}
