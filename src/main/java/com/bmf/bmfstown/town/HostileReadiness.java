package com.bmf.bmfstown.town;

/** Interval is expressed in calendar days; losses are actual deployed actors, not projected seats. */
final class HostileReadiness {
    private HostileReadiness() {}
    static long restDays(int population,int available,int shortage,int recovery,int deployed,int deaths) {
        double reserves=Math.clamp(available/(double)Math.max(1,population),0D,1D);
        double size=Math.clamp(population/120D,0D,1D);
        double pressure=Math.clamp(shortage/(double)Math.max(1,population),0D,1D);
        double health=Math.clamp(recovery/100D,0D,1D);
        long ordinary=Math.round(96-72*size*reserves*health*(1-pressure));
        double losses=deployed<=0?0:Math.clamp(deaths/(double)deployed,0D,1D);
        return ordinary+Math.round(96*losses*losses);
    }
    static RaidForces supply(RaidForces base, ForeignVisitsData d, java.util.UUID id) {
        var row=d.world.chronicle.liveEconomy().towns.get(id);
        if (row==null) return base;
        int lacking=row.shortage.values().stream().mapToInt(v->Math.max(0,v)).sum();
        double strength=(.5+.5*Math.clamp(row.recovery/100D,0D,1D))/
                (1.0+Math.min(1.0,lacking/(double)Math.max(1,row.population)));
        return new RaidForces((int)Math.round(base.natives()*strength),(int)Math.round(base.hired()*strength));
    }

    static long days(ForeignVisitsData data,java.util.UUID source,int deployed,int deaths) {
        var p=data.world.places.get(source);
        var row=data.world.chronicle.liveEconomy().towns.get(source);
        int lacking=row==null?0:row.shortage.values().stream().mapToInt(v->Math.max(0,v)).sum();
        return restDays(p==null?0:p.population, Migrants.ordinary(data,source),lacking,row==null?100:row.recovery,deployed,deaths);
    }
}
