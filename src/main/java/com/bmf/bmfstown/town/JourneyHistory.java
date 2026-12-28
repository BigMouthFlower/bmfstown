package com.bmf.bmfstown.town;

import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.network.chat.Component;
import java.util.*;

/** One small lifetime summary per actually visited host, and one receipt per current personal journey. */
final class JourneyHistory {
    record Key(UUID person, UUID host) {}
    static final class Experience { int arrivals; long present; }
    static final class Stay { long lastPulse = Long.MIN_VALUE; boolean decided, offered; }
    final Map<Key, Experience> history = new HashMap<>();
    final Map<UUID, Long> readyDay=new HashMap<>();
    final Map<UUID, Stay> active = new HashMap<>();
    void arrive(UUID visit, UUID person, UUID host) {
        if (active.putIfAbsent(visit,new Stay()) != null) return;
        var exp=history.computeIfAbsent(new Key(person,host), k->new Experience());
        if(exp.arrivals<Integer.MAX_VALUE)exp.arrivals++;
    }
    boolean resting(UUID person,long day){return day<readyDay.getOrDefault(person,Long.MIN_VALUE);}
    void returned(UUID visit, UUID person,long day,boolean terminal) {
        if(terminal)readyDay.remove(person);
        else if(active.containsKey(visit) && person!=null)readyDay.put(person,day+2);
        end(visit,person,terminal);
    }
    void end(UUID visit,UUID person,boolean terminal) {
        active.remove(visit);
        // Citizenship and death end the itinerary, not the person’s previous visits.
    }
    static int homeRank(ServerLevel l, UUID person, UUID home, ForeignVisitsData d) {
        var f=d.factions.get(home); int best=0;
        var social=Friendships.get(l);
        if(f!=null && !ForeignWorld.absent(d,home) && !person.equals(f.personId()))
            best=PersonalJourneys.rank(social.bond(person,f.personId()),0);
        for(var other:d.world.residents(home))if(!person.equals(other.id))
            best=Math.max(best,PersonalJourneys.rank(social.bond(person,other.id),0));
        return best;
    }
    static ProfessionType job(CompoundTag archive) {
        return ProfessionType.byName(archive.getCompound("Domains").getCompound("Identity").getString("Profession"));
    }
    static int petitionChance(ForeignVisitsData d,ServerLevel l,Town host,Resident guest,UUID person,UUID source,Experience exp) {
        var f=d.factions.get(source);var p=d.world.places.get(source);
        var self=d.world.people.get(person);
        if(f==null || p==null || p.fallen || !ForeignWorld.eligible(d,host,source) ||
                f.personId().equals(person) || self==null || !source.equals(self.home) || self.rememberedCommon) return 0;
        var localMembers=TownResidentDirectory.get(l).residents(host.id());
        var hostRank=PersonalJourneys.bestAt(l,person,host.id(),localMembers);
        if(hostRank<3)return 0;
        var role=guest.getIdentity().profession();
        boolean unique=role.isReal(); int others=0;
        if(!ForeignWorld.absent(d,source) && !ForeignLife.away(d,p,f.personId())) {
            others++; if(role==job(f.person()))unique=false;
        }
        for(var relative:d.world.residents(source))if(!person.equals(relative.id)
                && !ForeignLife.away(d,p,relative.id)) {
            others++; if(role==job(relative.archive))unique=false;
        }
        boolean legendary=role.isReal() && role.mainSkill()!=null && guest.getGrowth().skillTier(role.mainSkill())>=10;
        return JourneyRules.petitionPerTenThousand(exp.arrivals,exp.present,hostRank,homeRank(l,person,source,d),
                false,unique,others,legendary);
    }
    void observe(ForeignVisitsData d,ServerLevel l,Town host,ForeignVisitsData.Visit visit,Resident guest,long now) {
        var s=active.get(visit.id()); var person=d.namedTravelers.get(visit.id());
        if(s==null || person==null || !Boolean.TRUE.equals(visit.remaining().get(guest.getUUID())))return;
        var exp=history.get(new Key(person,host.id()));
        if(exp==null)return;
        long pulse=l.getGameTime();
        if(s.lastPulse==pulse)return;
        if(host.containsEntity(guest.blockPosition())){
            if(s.lastPulse!=Long.MIN_VALUE && pulse>s.lastPulse && pulse-s.lastPulse<=20)
                exp.present+=pulse-s.lastPulse;
            s.lastPulse=pulse;
        }else {s.lastPulse=Long.MIN_VALUE;return;}
        if(!s.decided && now>=visit.endsAt()-ForeignVisits.DAY && now<visit.endsAt()){
            s.decided=true;
            int chance=petitionChance(d,l,host,guest,person,visit.route().factionId(),exp);
            s.offered=chance>0 && guest.getRandom().nextInt(10000)<chance;
            if(s.offered)for(var player:l.getServer().getPlayerList().getPlayers())
                if(host.isMember(player.getUUID()))player.displayClientMessage(Component.translatable(
                        "message.bmfstown.visit.residency_request",guest.getName(),host.name()),false);
        }
        d.setDirty();
    }
    boolean offered(UUID visit){var s=active.get(visit);return s!=null && s.offered;}
    void save(CompoundTag root){
        ListTag rows=new ListTag(),stays=new ListTag();
        history.forEach((k,v)->{var r=new CompoundTag();r.putUUID("Person",k.person);r.putUUID("Host",k.host);
            r.putInt("Arrivals",v.arrivals);r.putLong("Present",v.present);rows.add(r);});
        active.forEach((k,v)->{var r=new CompoundTag();r.putUUID("Id",k);r.putBoolean("Decided",v.decided);
            r.putBoolean("Offered",v.offered);stays.add(r);});
        ListTag rest=new ListTag();
        readyDay.forEach((id,day)->{var r=new CompoundTag();r.putUUID("Id",id);r.putLong("Day",day);rest.add(r);});
        root.put("PersonalRest",rest);
        root.put("PersonalExperience",rows);root.put("PersonalStays",stays);
    }
    void load(CompoundTag root){
        for(Tag t:root.getList("PersonalRest",Tag.TAG_COMPOUND)){var r=(CompoundTag)t;
            if(r.hasUUID("Id") && r.contains("Day",Tag.TAG_LONG))readyDay.put(r.getUUID("Id"),r.getLong("Day"));}
        for(Tag t:root.getList("PersonalExperience",Tag.TAG_COMPOUND)){var r=(CompoundTag)t;
            if(!r.hasUUID("Person") || !r.hasUUID("Host"))continue;
            var exp=new Experience();exp.arrivals=Math.max(0,r.getInt("Arrivals"));exp.present=Math.max(0,r.getLong("Present"));
            history.put(new Key(r.getUUID("Person"),r.getUUID("Host")),exp);}
        for(Tag t:root.getList("PersonalStays",Tag.TAG_COMPOUND)){var r=(CompoundTag)t;if(!r.hasUUID("Id"))continue;
            var s=new Stay();s.decided=r.getBoolean("Decided");s.offered=s.decided && r.getBoolean("Offered");
            active.put(r.getUUID("Id"),s);}
    }
}
