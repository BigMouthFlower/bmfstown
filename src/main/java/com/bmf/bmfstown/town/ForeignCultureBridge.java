package com.bmf.bmfstown.town;

import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.domain.KnowledgeState;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import java.util.*;

/** Project the two calendar schedulers onto the same culture settlement. The prehistory worker
 * sees pure values and never touches a world, entity, registry access or a live player's library. */
final class ForeignCultureBridge {
    private ForeignCultureBridge(){}
    static CompoundTag parseKnowledge(String text) {
        try{return TagParser.parseTag(text);}catch(Exception e){throw new IllegalArgumentException("Invalid recorded knowledge",e);}
    }
    static KnowledgeState knowledge(CompoundTag tag){
        KnowledgeState state=new KnowledgeState();state.loadFrom(tag);return state;
    }
    static void prehistory(ForeignChronicle.Simulation s,List<ForeignEconomy.Event> events){
        long day=s.date(s.done+1);
        Set<UUID> alive=new HashSet<>();
        var towns=new ArrayList<ForeignCulture.Community>();
        for(var site:s.towns){
            if(site.start>s.done||site.pop<1||site.defeatedBy!=null)continue;
            ForeignCareers.prehistory(s,site,day);
            var roster=new ArrayList<ForeignCulture.Actor>();
            for(var c:site.roster){
                if(c.entry()>day||day>=c.birth()+c.life())continue;
                UUID id=c.id();alive.add(id);
                String name=s.names.computeIfAbsent(id,ForeignCulture::name);
                var job=ForeignWorld.BACKGROUND_PROFESSIONS[c.profession()];
                int xp=ForeignCareers.careerXp(s,c,day);
                roster.add(new ForeignCulture.Actor(id,name,job,xp,
                    ()->s.scholarNotes.containsKey(id)?knowledge(parseKnowledge(s.scholarNotes.get(id))):new KnowledgeState(),
                    k->s.scholarNotes.put(id,k.save().toString())));
            }
            towns.add(new ForeignCulture.Community(site.id,site.geo.biomes(),roster));
        }
        s.culture.advance(s.market,towns,events,day,s.specialChance,s.literacyCost);
        s.names.keySet().retainAll(alive);s.scholarNotes.keySet().retainAll(alive);s.culture.careers.keySet().retainAll(alive);
    }
    static void current(ForeignCulture c,ForeignEconomy.WorldState market,ForeignVisitsData data,
                        List<ForeignWorld.Place> places,long day,List<ForeignEconomy.Event> events){
        var towns=new ArrayList<ForeignCulture.Community>();
        for(var p:places){
            ForeignCareers.current(c,market,data,p,day);
            var roster=new ArrayList<ForeignCulture.Actor>();
            for(var person:data.world.residents(p.id))if(!ForeignLife.away(data,p,person.id)&&!data.world.migrants.active.containsKey(person.id)&&day<ForeignLife.endDay(data,person.archive,person.id,day))
                roster.add(actor(person.id,person.name,person.archive));
            var f=data.factions.get(p.id);
            if(f!=null&&!ForeignWorld.absent(data,p.id)&&!ForeignLife.away(data,p,f.personId())&&day<ForeignLife.endDay(data,f.person(),f.personId(),day))
                roster.add(actor(f.personId(),p.leaderName,f.person()));
            towns.add(new ForeignCulture.Community(p.id,p.geo.biomes(),roster));
        }
        c.advance(market,towns,events,day,Config.SCHOLAR_PERK_BOOK_CHANCE.get(),Config.LEISURE_LITERACY_COST.get(),data);
    }
    static ForeignCulture.Actor actor(UUID id,String name,CompoundTag archive){
        var domains=archive.getCompound("Domains");
        ProfessionType job=ProfessionType.byName(domains.getCompound("Identity").getString("Profession"));
        int xp=job.mainSkill()==null?0:domains.getCompound("Growth").getCompound("Skills").getInt(job.mainSkill().getSerializedName());
        boolean monty=false,overfit=false;
        if(job==ProfessionType.SCHOLAR&&domains.getCompound("Growth").contains("Perks")){
            var growth=new com.bmf.bmfstown.entity.domain.Growth();growth.loadFrom(domains.getCompound("Growth"),job);
            monty="monty".equals(growth.perkChoice(job,com.bmf.bmfstown.entity.profile.Perks.NODE_S_LEGEND));
            overfit="overfit".equals(growth.perkChoice(job,com.bmf.bmfstown.entity.profile.Perks.NODE_S_MASTER));
        }
        return new ForeignCulture.Actor(id,name==null?"":name,job,xp,()->knowledge(domains.getCompound("Knowledge")),
            k->{domains.put("Knowledge",k.save());archive.put("Domains",domains);},monty,overfit);
    }
}