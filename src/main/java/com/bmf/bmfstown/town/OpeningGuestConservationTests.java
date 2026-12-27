package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.entity.Resident;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.nbt.CompoundTag;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import java.util.List;
import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class OpeningGuestConservationTests {

    @GameTest(template="fireworkstests.room13x6x11")
    public static void sourcedManualGuestsKeepPopulationAndTerminalIdentity(GameTestHelper h){
        var level=h.getLevel(); var data=ForeignVisitsData.get(level);var w=data.world;
        var source=UUID.randomUUID(); var spot=h.absolutePos(new BlockPos(5,1,4));
        long day=TownCalendar.absoluteDay(level);
        var geo=new ForeignGeography(level.dimension().location().toString(),spot.getX(),spot.getZ(),List.of("minecraft:plains"),List.of());
        var place=new ForeignWorld.Place(source,geo,day-100,0,12,0);
        w.places.put(source,place);
        data.factions.put(source,new ForeignVisitsData.Faction(source,"Manual Source",UUID.randomUUID(),new CompoundTag(),false));
        var economy=w.chronicle.liveEconomy();
        var row=ForeignEconomy.addTown(economy,source,geo.dimension(),geo.x(),geo.z(),geo.products(),List.of(),12,economy.nextSeason,false);
        var host=new Town(UUID.randomUUID(),"Manual host","o",geo.dimension(),spot.east(1),spot.offset(3,4,3));
        Resident departed=null,dead=null,legacy=null,adopted=null;
        try{
            departed=sourced(level,spot);
            var id=departed.getUUID(); var originalName=departed.getName().getString();
            var claim=MigrationLedger.manualTicket(level,departed);
            h.assertTrue(claim!=null && claim.target()==null && source.equals(claim.from()) && !Migrants.marked(departed)
                    && place.population==11 && row.population==11,"real manual admission did not pay exactly one source person");
            var nbt=new CompoundTag();w.migrants.write(nbt);var copy=new MigrationLedger();copy.read(nbt);
            h.assertTrue(claim.equals(copy.active.get(id)),"manually sourced lease lost on reload");
            Wanderers.assignOrigin(level,departed);
            h.assertTrue(place.population==11,"same opening guest debited twice");
            departed.getIdentity().markWanderer(level.getDayTime()-4L*24000);
            Wanderers.expireScan(level);
            var archived=w.people.get(id);
            h.assertTrue(level.getEntity(id)==null && archived!=null && source.equals(archived.home)
                    && archived.rememberedCommon && originalName.equals(archived.name) && place.population==12 && row.population==12,
                    "expired actual guest lost real resident or identity");
            Wanderers.expireScan(level);
            h.assertTrue(place.population==12 && !w.migrants.active.containsKey(id),"duplicate expiry repopulated source");

            dead=sourced(level,spot);
            var victim=dead.getUUID();
            dead.kill();
            h.assertTrue(!w.migrants.active.containsKey(victim) && place.population==11
                    && w.history.hasFact(victim,"migrant_died") && !w.people.containsKey(victim),"death can restore population or resurrect identity");
            h.assertTrue(!MigrationLedger.virtualize(level,dead) && place.population==11,"dead manual guest could return");

            // A pre-migration save only has a source name but no proof of debit.
            legacy=ForeignVisits.newResident(level,spot,null);
            legacy.getIdentity().markWanderer(level.getDayTime()-4L*24000);
            legacy.getIdentity().departedFrom(source,"Manual Source",day-4);
            h.assertTrue(level.addFreshEntity(legacy),"legacy admission");
            Wanderers.expireScan(level);
            h.assertTrue(level.getEntity(legacy.getUUID())==null && place.population==11 && row.population==11
                    && !w.people.containsKey(legacy.getUUID()),"legacy origin without receipt caused speculative restoration");

            adopted=sourced(level,spot);
            TownSaveData.get(level).add(host);
            var player=new net.neoforged.neoforge.common.util.FakePlayer(level,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"OpeningAdoption"));
            host.addMember(player.getUUID(),player.getGameProfile().getName());
            h.assertTrue(!TownMembership.join(level,adopted,host,null),"manual opening guest auto-joined");
            h.assertTrue(TownMembership.join(level,adopted,host,player) && !w.migrants.active.containsKey(adopted.getUUID())
                    && place.population==10 && host.id().equals(adopted.getIdentity().townId()),"real manual adoption lost or restored wrong person");
            var facts=com.bmf.bmfstown.chronicle.Chronicle.testOnlyPageAfterReload(level,host.id(),"城镇",adopted.getUUID(),Long.MAX_VALUE,10);
            h.assertTrue(facts.stream().anyMatch(e->e.translationKey().equals("chronicle.bmfstown.foreign.migrant_joined")
                    && e.translationArgs().contains("Manual Source")),"manual adoption omitted proven source");
        }finally{
            for(var r:new Resident[]{departed,dead,legacy,adopted})if(r!=null){
                w.migrants.active.remove(r.getUUID());w.people.remove(r.getUUID());
                if(!r.isRemoved())r.discard();
            }
            TownMembership.disband(level,host.id());
            economy.towns.remove(source);w.places.remove(source);data.factions.remove(source);data.invalidatePersonIndex();
        }
        h.succeed();
    }
    private static Resident sourced(ServerLevel level, BlockPos spot){
        var r=ForeignVisits.newResident(level,spot,null);
        r.getIdentity().markWanderer(level.getDayTime());
        if(!level.addFreshEntity(r))throw new AssertionError("physical opening admission");
        Wanderers.assignOrigin(level,r);
        return r;
    }
}
