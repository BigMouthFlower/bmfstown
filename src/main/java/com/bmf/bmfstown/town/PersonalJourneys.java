package com.bmf.bmfstown.town;

import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;

import java.util.*;

/** Date-keyed, person-specific choices. A booking is not an arrival or ownership transfer. */
final class PersonalJourneys {
    private PersonalJourneys() {}
    record Booking(UUID person, UUID source, UUID host, long day) {}

    static boolean eligible(ForeignVisitsData d, UUID source, UUID person, long day) {
        var place=d.world.places.get(source); var faction=d.factions.get(source);
        if(place==null || place.fallen || faction==null || person==null || d.journeys.resting(person,day) || ForeignLife.away(d,place,person))return false;
        boolean leader=person.equals(faction.personId());
        var other=d.world.people.get(person);
        if(leader?ForeignWorld.absent(d,source):other==null || other.rememberedCommon || !source.equals(other.home))return false;
        if(ForeignLife.endDay(d,leader?faction.person():other.archive,person,day)<=day)return false;
        // At least one important resident actually remains home; a name on a trip is not a caretaker.
        return !leader && !ForeignWorld.absent(d,source) && !ForeignLife.away(d,place,faction.personId())
                || d.world.residents(source).stream().anyMatch(p->!p.id.equals(person) && !ForeignLife.away(d,place,p.id));
    }

    static int rank(Friendships.Snapshot bond, int sharedDays) {
        if (bond != null && bond.friends()) return switch (bond.stage()) {
            case HIGHEST -> 5; case CLOSE -> 4; case FRIEND -> 3; default -> 0;
        };
        if (sharedDays >= 3 || bond != null && bond.days() >= 2) return 2;
        return sharedDays > 0 || bond != null && bond.days() > 0 ? 1 : 0;
    }
    static int bestAt(ServerLevel level, UUID person, UUID town, List<TownResidentDirectory.Member> members) {
        var social = Friendships.get(level);
        var faces = com.bmf.bmfstown.leisure.FamiliarFaces.get(level);
        long day = com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(level);
        int best = 0;
        for (var m : members) {
            if (person.equals(m.id())) continue;
            best = Math.max(best, rank(social.bond(person, m.id()),
                    faces.recentDays(Friendships.Pair.of(person, m.id()), town, day)));
            if (best == 5) break;
        }
        return best;
    }

    static void consider(ForeignVisitsData d,ServerLevel level,Town host,List<ForeignVisitsData.Route> routes,long now) {
        long day=Math.floorDiv(now,ForeignVisits.DAY);
        if(day>d.soloCheckedDay.getOrDefault(host.id(),Long.MIN_VALUE)) {
            d.journeys.readyDay.values().removeIf(due->due<=day);
            d.soloCheckedDay.put(host.id(),day);d.setDirty();
            var directory=TownResidentDirectory.get(level);
            var experts=EnumSet.noneOf(ProfessionType.class);
            var members=directory.residents(host.id());
            for(var member:members) {
                var job=member.profession();
                if(job.isReal() && job.mainSkill()!=null && (level.getEntity(member.id()) instanceof Resident tutor
                        ? tutor.isAlive() && tutor.getGrowth().skillTier(job.mainSkill())>=8 : directory.observedExpert(member.id())))experts.add(job);
            }
            boolean tavern=!host.zones(TownWandMode.TAVERN).isEmpty();
            boolean library=d.libraries.contains(host.id()) && !host.zones(TownWandMode.WORK).isEmpty();
            for(var r:routes) {
                var f=d.factions.get(r.factionId()); if(f==null || !ForeignWorld.eligible(d,host,r.factionId()))continue;
                var people=new LinkedHashMap<UUID,CompoundTag>(); people.put(f.personId(),f.person());
                for(var resident:d.world.residents(f.id()))people.put(resident.id,resident.archive);
                for(var entry:people.entrySet()) {
                    UUID person=entry.getKey();
                    if(d.personalBookings.containsKey(person) || !eligible(d,f.id(),person,day))continue;
                    var job=ProfessionType.byName(entry.getValue().getCompound("Domains").getCompound("Identity").getString("Profession"));
                    int chance=JourneyRules.chancePerThousand(tavern,library && job==ProfessionType.SCHOLAR,
                            experts.contains(job),bestAt(level,person,host.id(),members));
                    long seed=day*0x9E3779B97F4A7C15L ^ person.getLeastSignificantBits() ^ host.id().getMostSignificantBits() ^ level.getSeed();
                    if(chance>0 && RandomSource.create(seed).nextInt(1000)<chance)
                        d.personalBookings.put(person,new Booking(person,f.id(),host.id(),day));
                }
            }
        }
        var pending=new ArrayList<>(d.personalBookings.values());
        pending.sort(Comparator.comparing(Booking::day).thenComparing(Booking::person));
        for(var b:pending) {
            if(!b.host.equals(host.id()))continue;
            var place=d.world.places.get(b.source);
            if(place!=null && (ForeignLife.away(d,place,b.person) || d.journeys.resting(b.person,day))) continue;
            if(!ForeignWorld.eligible(d,host,b.source) || !eligible(d,b.source,b.person,day)
                    || ForeignVisits.beginForPerson(d,level,host,new ForeignVisitsData.Route(b.source,host.id()),now,1,true,b.person)) {
                d.personalBookings.remove(b.person);d.setDirty();
            }
        }
    }
}
