package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.config.Config;
import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DynamicRaidCorrectionsTests {
    private record Sample(int scale,int pop,int important,int expectNatives,int expectHired) {}
    @GameTest(template="dynamicraidtests.field51", batch="dynamicRaidCorrections")
    public static void realRosterAcrossNativeBreakpoints(GameTestHelper h) {
        var level = h.getLevel();
        var town = new Town(UUID.randomUUID(), "Raid census", "QA", level.dimension().location().toString(),
                h.absolutePos(new BlockPos(19,0,19)), h.absolutePos(new BlockPos(32,5,32)));
        var cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(),"CensusObserver"), false);
        var c = new Connection(PacketFlow.SERVERBOUND);
        var channel = new EmbeddedChannel(c);
        var player = new ServerPlayer(level.getServer(), level, cookie.gameProfile(), cookie.clientInformation());
        new ServerGamePacketListenerImpl(level.getServer(),c,player,cookie) {
            @Override public void send(Packet<?> packet) {}
        };
        h.runAfterDelay(4, () -> {
            var prior=Config.FOREIGN_ALLOWED_HOSTILE.get();
            try {
                Config.FOREIGN_ALLOWED_HOSTILE.set(true);
                TownSaveData.get(level).add(town);
                player.setPos(h.absolutePos(new BlockPos(23,1,23)).getBottomCenter());
                level.addNewPlayer(player);
                town.setOwnerId(player.getUUID());
                for (var s : List.of(new Sample(0,8,2,1,1), new Sample(0,15,4,1,1), new Sample(0,16,4,1,1),
                        new Sample(1,38,4,2,2), new Sample(1,39,4,2,2), new Sample(0,30,4,2,2),
                        new Sample(1,30,4,2,2), new Sample(2,30,4,2,2), new Sample(2,1,1,0,1),
                        new Sample(2,2,2,0,1), new Sample(2,49,8,2,2), new Sample(2,50,8,4,3),
                        new Sample(2,100,8,4,3), new Sample(2,19,4,1,1), new Sample(2,20,4,2,2),
                        new Sample(2,101,8,6,4), new Sample(2,199,8,6,4), new Sample(2,200,8,9,5),
                        new Sample(1,20,8,1,2), new Sample(1,21,8,2,2))) {
                    run(h,level,town,s);
                }
                h.succeed();
            } finally {
                Config.FOREIGN_ALLOWED_HOSTILE.set(prior);
                level.removePlayerImmediately(player,Entity.RemovalReason.DISCARDED);
                channel.finishAndReleaseAll();
                TownSaveData.get(level).remove(town.id().toString(),null);
            }
        });
    }
    @GameTest(template="dynamicraidtests.field51",batch="dynamicRaidCorrections")
    public static void pendingSeatsKeepIdentityAndOldTicketsStayAdmitted(GameTestHelper h) {
        var d=new HostileEncountersData();
        var t=new HostileEncountersData.Ticket(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),BlockPos.ZERO);
        t.initial=42; t.phase=HostileEncountersData.Phase.BATTLE;
        t.leaderSeats=1; t.nativeSeats=28;
        t.pendingSeats.set(2,8); t.pendingSeats.set(33);
        t.casualties=7; t.remaining=7890; t.admissionAttempts=11; t.searchPass=99;
        t.expedition=new ForeignWorld.Expedition(t.route.faction(),null,UUID.randomUUID(),null);
        d.tickets.put(t.route.town(),t);
        var nbt=d.save(new CompoundTag(),h.getLevel().registryAccess());
        var copy=HostileEncountersData.load(nbt,h.getLevel().registryAccess()).tickets.get(t.route.town());
        h.assertTrue(copy.pendingSeats.equals(t.pendingSeats) && copy.admissionAttempts==11 && copy.searchPass==99
                    && copy.nativeSeats==28 && copy.leaderSeats==1 && copy.initial==42 && copy.casualties==7
                    && copy.remaining==7890 && copy.expedition.token().equals(t.expedition.token()),"Pending roster or clocks changed on reload");
        var row=nbt.getList("Tickets",net.minecraft.nbt.Tag.TAG_COMPOUND).getCompound(0);
        row.remove("Reserve"); row.remove("Leaders"); row.remove("Natives");
        var legacy=HostileEncountersData.load(nbt,h.getLevel().registryAccess()).tickets.get(t.route.town());
        h.assertTrue(legacy.pendingSeats.isEmpty() && legacy.initial==42 && legacy.casualties==7,
            "A fully admitted pre-wave save must never materialize another soldier");
        h.succeed();
    }
    @GameTest(template="dynamicraidtests.field51",batch="dynamicRaidCorrections")
    public static void oneDryFootingAdmitsOneNotAllOrNothing(GameTestHelper h) {
        ServerLevel level=h.getLevel();
        var town=new Town(UUID.randomUUID(),"One footing","QA",level.dimension().location().toString(),
                h.absolutePos(new BlockPos(19,0,19)),h.absolutePos(new BlockPos(32,5,32)));
        var id=UUID.randomUUID();
        var w=ForeignVisitsData.get(level); var d=HostileEncountersData.get(level);
        var location=new ForeignGeography(town.dimension(),5100,5100,List.of(),List.of());
        var place=new ForeignWorld.Place(id,location,0,2,200,0);
        w.world.places.put(id,place);
        w.factions.put(id,new ForeignVisitsData.Faction(id,"Q",UUID.randomUUID(),new CompoundTag(),false));
        var t=new HostileEncountersData.Ticket(UUID.randomUUID(),town.id(),id,h.absolutePos(new BlockPos(23,1,23)));
        t.phase=HostileEncountersData.Phase.WARNING;
        TownSaveData.get(level).add(town); d.tickets.put(town.id(),t);
        var replaced = new java.util.LinkedHashMap<BlockPos, net.minecraft.world.level.block.state.BlockState>();
        try {
            var lo=town.min(); var hi=town.max();
            var belt=new ArrayList<BlockPos>();
            int top=level.getMinBuildHeight();
            for(int x=lo.getX()-12;x<=hi.getX()+12;x++) for(int z=lo.getZ()-12;z<=hi.getZ()+12;z++) {
                int dist=Math.max(Math.max(lo.getX()-x,x-hi.getX()),Math.max(lo.getZ()-z,z-hi.getZ()));
                if(dist<4 || dist>12) continue;
                belt.add(new BlockPos(x,0,z));
                top=Math.max(top,level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z));
            }
            // The test server may already have terrain above this structure. Mask the actual
            // heightmap, with enough clearance below the water to reject wide-actor support.
            int layer=top+3;
            var pad=new BlockPos(lo.getX()-7,layer,lo.getZ()+3);
            for(var col:belt) {
                var at=new BlockPos(col.getX(),layer,col.getZ());
                replaced.put(at,level.getBlockState(at));
                level.setBlock(at,(at.equals(pad) ? net.minecraft.world.level.block.Blocks.STONE
                        : net.minecraft.world.level.block.Blocks.WATER).defaultBlockState(),2);
            }
            h.assertTrue(level.isPositionEntityTicking(pad),"The one dry pad must be entity-ticking: "+pad);
            for(int i=0;i<15 && t.phase==HostileEncountersData.Phase.WARNING;i++) HostileEncounters.launch(level,d,town,t);
            String state=" phase="+t.phase+" initial="+t.initial+" pending="+t.pendingSeats.cardinality()
                    +" pad="+pad+" surface="+level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,pad.getX(),pad.getZ())
                    +" actor sites="+t.actors.values();
            h.assertTrue(t.phase==HostileEncountersData.Phase.BATTLE && t.actors.size()==1
                    && t.pendingSeats.get(t.leaderSeats+t.nativeSeats+4) && t.pendingSeats.cardinality()==t.initial-1
                    && t.actors.values().stream().allMatch(a -> a.last().equals(pad.above())),
                    "One dry pad must admit one ordinary-sized actor even without a ravager site;"+state);
            long clock=t.remaining; int population=place.population;
            for(int i=0;i<40 && !t.pendingSeats.isEmpty();i++) HostileEncounters.launch(level,d,town,t);
            h.assertTrue(t.phase==HostileEncountersData.Phase.BATTLE && !t.won && t.actors.size()==1
                    && t.undeployed==t.initial-1 && t.casualties==0 && place.population==population && t.remaining==clock,
                    "Failure of the reserve must not withdraw the fighter, consume the clock or fabricate deaths;"
                            +" phase="+t.phase+" undeployed="+t.undeployed+" casualties="+t.casualties+" actors="+t.actors.size());
            h.succeed();
        } finally {
            replaced.forEach((pos,block) -> level.setBlock(pos,block,2));
            for(var uid:List.copyOf(t.actors.keySet())){var e=level.getEntity(uid);if(e!=null)e.discard();}
            if(t.expedition!=null) ForeignWorld.finishExpedition(level,t.expedition,null,false);
            d.tickets.remove(town.id()); w.world.places.remove(id);w.factions.remove(id);
            w.world.people.values().removeIf(v->id.equals(v.origin));w.invalidatePersonIndex();
            TownSaveData.get(level).remove(town.id().toString(),null);
        }
    }

    @GameTest(template="dynamicraidtests.field51", batch="dynamicRaidCorrections")
    public static void emptyRaidLeavesNoReservation(GameTestHelper h) {
        var level = h.getLevel();
        var town = new Town(UUID.randomUUID(), "Empty raid", "QA", level.dimension().location().toString(),
                h.absolutePos(new BlockPos(19,0,19)), h.absolutePos(new BlockPos(32,5,32)));
        var id = UUID.randomUUID();
        var w = ForeignVisitsData.get(level);
        var d = HostileEncountersData.get(level);
        var location = new ForeignGeography(town.dimension(),4100,4100,List.of(),List.of());
        var place = new ForeignWorld.Place(id,location,0,0,8,0);
        var row = new ForeignEconomy.TownState();
        row.id = id;
        row.population = place.population;
        row.recovery = 0;
        row.shortage.put(ForeignEconomy.Good.FOOD, row.population);
        var t = new HostileEncountersData.Ticket(UUID.randomUUID(),town.id(),id,town.min());
        t.phase = HostileEncountersData.Phase.WARNING;
        try {
            w.world.places.put(id,place);
            w.factions.put(id,new ForeignVisitsData.Faction(id,"Village",UUID.randomUUID(),new CompoundTag(),false));
            w.world.chronicle.liveEconomy().towns.put(id,row);
            d.tickets.put(town.id(),t);
            h.assertTrue(ForeignWorld.raidForces(level,id).equals(new RaidForces(1,1)), "Expected two seats before shortages");
            for (int i = 0; i < 15 && d.tickets.containsKey(town.id()); i++) {
                HostileEncounters.launch(level,d,town,t);
            }
            h.assertTrue(!d.tickets.containsKey(town.id()) && d.nextActionDay.containsKey(id)
                    && t.expedition == null && place.expeditionToken == null && t.actors.isEmpty()
                    && !t.won && t.casualties == 0, "Empty raid must end without combat or reserving a roster");
            h.succeed();
        } finally {
            if (t.expedition != null) ForeignWorld.finishExpedition(level,t.expedition,null,false);
            d.tickets.remove(town.id());
            d.outcomes.remove(t.id);
            d.nextActionDay.remove(id);
            d.terms.remove(t.route);
            w.world.chronicle.liveEconomy().towns.remove(id);
            w.world.places.remove(id);
            w.factions.remove(id);
        }
    }

    private static void run(GameTestHelper h,ServerLevel level,Town town,Sample s) {
        var id=UUID.randomUUID();
        var w=ForeignVisitsData.get(level);
        var d=HostileEncountersData.get(level);
        var location=new ForeignGeography(town.dimension(),4100,4100,List.of(),List.of());
        var place=new ForeignWorld.Place(id,location,0,s.scale,s.pop,0);
        w.world.places.put(id, place);
        w.factions.put(id, new ForeignVisitsData.Faction(id,"Foreign",UUID.randomUUID(),new CompoundTag(),false));
        for(int i=1;i<s.important;i++) {
            var pid=UUID.randomUUID();
            w.world.people.put(pid,new ForeignWorld.Person(pid,id,"Resident "+i,new CompoundTag(),id));
        }
        var t=new HostileEncountersData.Ticket(UUID.randomUUID(),town.id(),id,h.absolutePos(new BlockPos(23,1,23)));
        t.phase=HostileEncountersData.Phase.WARNING;
        d.tickets.put(town.id(),t);
        var spawned=new ArrayList<Entity>();
        try {
            HostileEncounters.launch(level,d,town,t);
            t.actors.keySet().forEach(uuid->{var e=level.getEntity(uuid); if(e!=null)spawned.add(e);});
            int lead=(int)t.actors.values().stream().filter(r->r.role()==HostileEncountersData.Role.LEADER).count();
            int common=(int)t.actors.values().stream().filter(r->r.role()==HostileEncountersData.Role.NATIVE).count();
            int hired=(int)t.actors.values().stream().filter(r->r.role()==HostileEncountersData.Role.MERCENARY).count();
            int expected=s.expectNatives+s.expectHired+(s.important>1?1:0);
            h.assertTrue(t.phase==HostileEncountersData.Phase.BATTLE && lead==(s.important>1?1:0)
                    && common==s.expectNatives && hired==s.expectHired && spawned.size()==expected
                    && t.initial==expected && t.remaining==(expected<=5?7200:expected<=12?9600:12000),
                    "Live roster mismatch: "+s+" phase="+t.phase+" got="+lead+"/"+common+"/"+hired);
            var copy=HostileEncountersData.load(d.save(new CompoundTag(),level.registryAccess()),level.registryAccess()).tickets.get(town.id());
            h.assertTrue(copy.actors.equals(t.actors) && copy.initial==expected && copy.remaining==t.remaining
                    && copy.id.equals(t.id) && copy.expedition.token().equals(t.expedition.token()),"Reload lost identities/lease");
            BmfTown.LOGGER.info("BMF_RAID_SAMPLE s={} P={} I={} A={} leader={} native={} hired={} actual={} ticks={}",
                    s.scale,s.pop,s.important,s.pop-s.important,lead,common,hired,t.initial,t.remaining);
            List<EntityType<?>> hiredTypes=new ArrayList<>();
            for(var entry:t.actors.entrySet()) {
                if(entry.getValue().role()==HostileEncountersData.Role.MERCENARY) {
                    var e=level.getEntity(entry.getKey());
                    if(e!=null)hiredTypes.add(e.getType());
                }
            }
            var expectedHiredTypes=List.of(EntityType.PILLAGER,EntityType.VINDICATOR,
                    EntityType.WITCH,EntityType.EVOKER,EntityType.RAVAGER).subList(0,s.expectHired);
            h.assertTrue(hiredTypes.size()==expectedHiredTypes.size() && hiredTypes.containsAll(expectedHiredTypes),
                    "Hired entity types mismatch: "+s+" expected="+expectedHiredTypes+" got="+hiredTypes);
            if(s.pop==100) {
                for(var role: List.of(HostileEncountersData.Role.MERCENARY,HostileEncountersData.Role.NATIVE,HostileEncountersData.Role.LEADER)) {
                    var uid=t.actors.entrySet().stream().filter(e->e.getValue().role()==role).findFirst().orElseThrow().getKey();
                    var actor=(LivingEntity)level.getEntity(uid);
                    int before=place.population, lost=t.casualties;
                    actor.kill();
                    h.assertTrue(!t.actors.containsKey(uid) && t.casualties==lost+1
                            && place.population==before-(role==HostileEncountersData.Role.MERCENARY?0:1),"Death accounting "+role);
                    HostileEncounters.onDeathAccepted(actor,level.damageSources().genericKill());
                    h.assertTrue(t.casualties==lost+1 && place.population==before-(role==HostileEncountersData.Role.MERCENARY?0:1),"Duplicate receipt "+role);
                }
            }
        } finally {
            d.tickets.remove(town.id());
            for(var e:spawned)e.discard();
            if(t.expedition!=null)ForeignWorld.finishExpedition(level,t.expedition,null,false);
            w.world.people.values().removeIf(p->id.equals(p.origin));
            w.world.places.remove(id);
            w.factions.remove(id);
            w.invalidatePersonIndex();
        }
    }
}
