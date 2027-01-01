package com.bmf.bmfstown.town;

import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.SkillTiers;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.RandomSource;
import java.util.*;

/** A real vacancy and local input evidence can attract an established resident in an oversupplied trade.
 * The same decision is made for each calendar. No new person or profession level is created. */
final class ForeignCareers {
    record Worker(UUID id,ProfessionType job,long started,boolean leader) {}
    record Change(long day,UUID town,ProfessionType from,ProfessionType to,long recoveringMonths) {}
    record Choice(UUID id,ProfessionType to) {}
    static Choice choose(UUID town,long day,List<Worker> people,ForeignGeography geography,ForeignEconomy.TownState row) {
        if(row==null||!row.active||people.size()<3||Math.floorMod(Math.floorDiv(day,24),4)!=0)return null;
        var rand=RandomSource.create(town.getLeastSignificantBits()^Long.rotateRight(town.getMostSignificantBits(),11)^day*0x94d049bb133111ebL);
        if(rand.nextInt(4)!=0)return null;
        var count=new EnumMap<ProfessionType,Integer>(ProfessionType.class);
        for(var p:people)count.merge(p.job,1,Integer::sum);
        var jobs=new ArrayList<ProfessionType>();var local=geography.products();
        boolean timber=local.stream().anyMatch(x->x.endsWith("_log")||x.endsWith("_stem")||x.equals("minecraft:bamboo"));
        boolean ores=local.stream().anyMatch(x->x.equals("minecraft:raw_iron")||x.endsWith("iron_ore")||x.equals("minecraft:raw_copper")||x.endsWith("copper_ore"));
        boolean stone=local.stream().anyMatch(x->x.equals("minecraft:stone")||x.equals("minecraft:granite")||x.equals("minecraft:andesite")||x.equals("minecraft:diorite"));
        if(timber){jobs.add(ProfessionType.WORKER);if(row.population>=20)jobs.add(ProfessionType.SCHOLAR);}
        if(ores)jobs.add(ProfessionType.BLACKSMITH);if(stone)jobs.add(ProfessionType.STONEMASON);
        if (local.stream().anyMatch(x -> java.util.Set.of("minecraft:beef","minecraft:porkchop","minecraft:cod","minecraft:salmon","minecraft:potato","minecraft:chicken","minecraft:mutton","minecraft:rabbit").contains(x))) jobs.add(ProfessionType.CHEF);
        if (local.stream().anyMatch(x -> java.util.Set.of("minecraft:wheat","minecraft:potato","minecraft:carrot","minecraft:beetroot").contains(x))) jobs.add(ProfessionType.FARMER);
        jobs.removeIf(count::containsKey);if(jobs.isEmpty())return null;
        var candidates=people.stream().filter(p->!p.leader&&day-p.started>=96&&count.get(p.job)>1).sorted(Comparator.comparing(Worker::id)).toList();
        return candidates.isEmpty()?null:new Choice(candidates.get(rand.nextInt(candidates.size())).id,jobs.get(rand.nextInt(jobs.size())));
    }
    static void prehistory(ForeignChronicle.Simulation s,ForeignChronicle.Site site,long day){
        var shelf=s.culture.shelves.get(site.id);if((shelf!=null&&shelf.last>=day)||site.roster.isEmpty())return;
        var all=new ArrayList<Worker>();for(var c:site.roster){
            if(c.birth()+c.life()<=day||c.entry()>day)continue;
            var history=s.culture.careers.get(c.id());
            long start=history==null?c.entry():history.getLast().day();
            all.add(new Worker(c.id(),ForeignWorld.BACKGROUND_PROFESSIONS[c.profession()],start,c==site.roster.getFirst()));
        }
        var choice=choose(site.id,day,all,site.geo,s.market.towns.get(site.id));if(choice==null)return;
        for(int i=0;i<site.roster.size();i++){var c=site.roster.get(i);if(!c.id().equals(choice.id))continue;
            s.culture.careers.computeIfAbsent(c.id(),k->new ArrayList<>()).add(new Change(day,site.id,ForeignWorld.BACKGROUND_PROFESSIONS[c.profession()],choice.to,s.recovering.getOrDefault(c.id(),0L)));
            site.roster.set(i,new ForeignChronicle.Career(c.id(),c.entry(),c.birth(),c.life(),Arrays.asList(ForeignWorld.BACKGROUND_PROFESSIONS).indexOf(choice.to)));
            break;
        }
    }
    static boolean present(ForeignVisitsData d,ForeignWorld.Place p,ForeignWorld.Person person,long day){
        return !ForeignLife.away(d,p,person.id)&&!d.world.migrants.active.containsKey(person.id)&&day<ForeignLife.endDay(d,person.archive,person.id,day);
    }
    static void current(ForeignCulture culture,ForeignEconomy.WorldState market,ForeignVisitsData data,ForeignWorld.Place place,long day){
        var sh=culture.shelves.get(place.id);if((sh!=null&&sh.last>=day)||Math.floorMod(Math.floorDiv(day,24),4)!=0)return;
        var pool=new ArrayList<Worker>();var f=data.factions.get(place.id);
        if(f!=null&&!ForeignWorld.absent(data,place.id)&&!ForeignLife.away(data,place,f.personId())&&day<ForeignLife.endDay(data,f.person(),f.personId(),day)){
            var identity=f.person().getCompound("Domains").getCompound("Identity");
            pool.add(new Worker(f.personId(),ProfessionType.byName(identity.getString("Profession")),identity.getLong("ArrivalDay"),true));
        }
        for(var p:data.world.residents(place.id))if(present(data,place,p,day)){
            var identity=p.archive.getCompound("Domains").getCompound("Identity");var hs=culture.careers.get(p.id);
            pool.add(new Worker(p.id,ProfessionType.byName(identity.getString("Profession")),hs==null?identity.getLong("ArrivalDay"):hs.getLast().day,false));
        }
        var c=choose(place.id,day,pool,place.geo,market.towns.get(place.id));if(c==null)return;
        var person=data.world.people.get(c.id);if(person==null)return;
        var identity=person.archive.getCompound("Domains").getCompound("Identity");var from=ProfessionType.byName(identity.getString("Profession"));
        identity.putString("Profession",c.to.getSerializedName());
        culture.careers.computeIfAbsent(c.id,k->new ArrayList<>()).add(new Change(day,place.id,from,c.to,0L));
    }
    interface Period{void accept(ProfessionType job,long months,long slowMonths);}
    static void periods(ForeignChronicle.Simulation s,ForeignChronicle.Career c,long day,Period out){
        var changes=s.culture.careers.getOrDefault(c.id(),List.of());
        long last=c.entry(),rec=0;ProfessionType current=changes.isEmpty()?ForeignWorld.BACKGROUND_PROFESSIONS[c.profession()]:changes.getFirst().from;
        for(var ch:changes){
            long total=(ch.day-last)/ForeignWorld.MONTH;long slow=Math.clamp(ch.recoveringMonths-rec,0,total);out.accept(current,total,slow);
            current=ch.to;last=ch.day;rec=ch.recoveringMonths;
        }
        long total=(day-last)/ForeignWorld.MONTH;
        out.accept(current,total,Math.clamp(s.recovering.getOrDefault(c.id(),0L)-rec,0,total));
    }
    static int careerXp(ForeignChronicle.Simulation s,ForeignChronicle.Career c,long day){
        var job=ForeignWorld.BACKGROUND_PROFESSIONS[c.profession()];long[] xp={0};
        periods(s,c,day,(recorded,total,slow)->{if(recorded.mainSkill()==job.mainSkill())xp[0]+=(total-slow)*ForeignWorld.ARCHIVE_PRACTICE_PER_MONTH+slow*(ForeignWorld.ARCHIVE_PRACTICE_PER_MONTH/2);});
        return (int)Math.clamp(xp[0],0,SkillTiers.floorXp(SkillTiers.MAX_TIER));
    }
    static void applyXp(ForeignChronicle.Simulation s,ForeignChronicle.Career c,CompoundTag archive){
        var identity=archive.getCompound("Domains").getCompound("Identity");
        periods(s,c,s.end,(job,total,slow)->{identity.putString("Profession",job.getSerializedName());ForeignWorld.practice(archive,total-slow,false);ForeignWorld.practice(archive,slow,true);});
        identity.putString("Profession",ForeignWorld.BACKGROUND_PROFESSIONS[c.profession()].getSerializedName());
    }
}