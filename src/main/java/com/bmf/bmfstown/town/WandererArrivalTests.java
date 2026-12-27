package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.Resident;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** 已选定落脚点；只拦当前调用在该点生成的过客，不影响其他批次或掷点。 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class WandererArrivalTests {
    @GameTest(template = "fireworkstests.room13x6x11")
    public static void onlyAdmittedWanderersAreAnnounced(GameTestHelper helper) {
        checkArrival(helper, 1, 0);
        checkArrival(helper, 1, 1);
        checkArrival(helper, 3, 1);
        helper.succeed();
    }

    private static void checkArrival(GameTestHelper helper, int attempts, int refused) {
        ServerLevel level = helper.getLevel();
        BlockPos spot = helper.absolutePos(new BlockPos(3, 1, 4));
        List<Resident> tried = new ArrayList<>();
        Consumer<EntityJoinLevelEvent> observer = event -> {
            if (event.getLevel() == level && event.getEntity() instanceof Resident guest
                    && guest.getIdentity().isWanderer() && spot.equals(guest.blockPosition())) {
                tried.add(guest);
                if (tried.size() <= refused) {
                    event.setCanceled(true);
                }
            }
        };
        NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, observer);
        try {
            int arrived = Wanderers.arrive(level, spot, attempts);
            helper.assertTrue(tried.size() == attempts, "取消入图不改变原定尝试次数");
            helper.assertTrue(arrived == attempts - refused, "过客人数只算实际入图者");
            for (int i = 0; i < attempts; i++) {
                Resident guest = tried.get(i);
                helper.assertTrue((level.getEntity(guest.getUUID()) == guest) == (i >= refused),
                        "过客落地结果应与入图许可一致");
            }
        } finally {
            NeoForge.EVENT_BUS.unregister(observer);
            tried.stream().filter(r -> level.getEntity(r.getUUID()) == r).forEach(Resident::discard);
        }
    }

    @GameTest(template = "fireworkstests.room13x6x11")
    public static void originIsTransferredOnlyAfterAdmission(GameTestHelper h) {
        var level = h.getLevel();
        var data = ForeignVisitsData.get(level);
        var id = java.util.UUID.randomUUID();
        var spot = h.absolutePos(new BlockPos(3, 1, 4));
        var geo = new ForeignGeography(level.dimension().location().toString(), spot.getX(), spot.getZ(),
                List.of("minecraft:plains"), List.of("minecraft:cow"));
        var place = new ForeignWorld.Place(id, geo, -100000, 0, 12, 0);
        data.world.places.put(id, place);
        data.factions.put(id, new ForeignVisitsData.Faction(id, "Birch", java.util.UUID.randomUUID(),
                new net.minecraft.nbt.CompoundTag(), false));
        var economy = data.world.chronicle.liveEconomy();
        var row = ForeignEconomy.addTown(economy, id, geo.dimension(), geo.x(), geo.z(),
                geo.products(), List.of(), 12, economy.nextSeason, false);
        try {
            checkArrival(h, 1, 1);
            h.assertTrue(place.population == 12, "refused guest cost a resident");
            var r = ForeignVisits.newResident(level, spot, null);
            r.getIdentity().markWanderer(level.getDayTime());
            r.getIdentity().ensureAging(level.getDayTime() / 24000, r.getRandom());
            long birth = r.getIdentity().birthDay(), death = r.getIdentity().deathDay();
            h.assertTrue(level.addFreshEntity(r), "admission");
            try {
                Wanderers.assignOrigin(level, r);
                Wanderers.assignOrigin(level, r);
                var restored = com.bmf.bmfstown.entity.domain.Identity.load(r.getIdentity().save(), false);
                h.assertTrue(place.population == 11 && row.population == 11 && id.equals(restored.departurePlace()) && restored.birthplace()==null
                        && restored.birthDay() == birth && restored.deathDay() == death
                        && !restored.isForeignVisitor(), "identity, birth or double debit");
                h.assertTrue(data.world.discovered.keySet().stream().noneMatch(route -> route.factionId().equals(id)), "origin leaked diplomacy");
            } finally {
                // This fixture creates a real opening-wanderer receipt. Settle it
                // before removing its synthetic origin, then remove the test archive.
                var claim=MigrationLedger.manualTicket(level,r);
                if(claim!=null && id.equals(claim.from())){
                    MigrationLedger.virtualize(level,r);
                    data.world.migrants.active.remove(r.getUUID(),claim);
                    data.world.people.remove(r.getUUID());
                    data.invalidatePersonIndex();
                }
                if(!r.isRemoved())r.discard();
            }
        } finally {
            economy.towns.remove(id);
            data.world.places.remove(id);
            data.factions.remove(id);
        }
        h.succeed();
    }

    @GameTest(template = "fireworkstests.room13x6x11")
    public static void realMigrantAdmissionDebitsOnceAndKeepsNamedIdentity(GameTestHelper h) {
        var level=h.getLevel();var data=ForeignVisitsData.get(level);var w=data.world;
        var id=java.util.UUID.randomUUID();var spot=h.absolutePos(new BlockPos(3,1,4));
        makeLanding(level,spot);
        var inside=spot.east(3);var town=new Town(java.util.UUID.randomUUID(),"Host","o",level.dimension().location().toString(),
                inside,inside.offset(3,4,3));TownSaveData.get(level).add(town);
        var geo=new ForeignGeography(town.dimension(),inside.getX(),inside.getZ(),List.of("minecraft:plains"),List.of());
        long today=com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(level);
        var source=new ForeignWorld.Place(id,geo,today-2,0,12,0);w.places.put(id,source);
        data.factions.put(id,new ForeignVisitsData.Faction(id,"Birch",java.util.UUID.randomUUID(),new net.minecraft.nbt.CompoundTag(),false));
        var original=ForeignVisits.newResident(level,spot,null);original.getIdentity().ensureAging(today,original.getRandom());
        var person=new ForeignWorld.Person(original.getUUID(),id,original.getName().getString(),ForeignVisits.archive(original),id);
        w.people.put(person.id,person);
        var plan=new Migrants.Choice(source,person,MigrationLedger.Source.NOTABLE);Resident admitted=null;
        var leader=data.factions.get(id).personId();
        try{
            h.assertTrue(Migrants.free(level,spot),"isolated physical spawn fixture must be safe");
            source.expeditionPerson=leader;
            h.assertTrue(!Migrants.available(data,town,plan),"last local notable cannot leave an absent leader behind");
            source.expeditionPerson=null;source.hostile=true;
            h.assertTrue(!Migrants.available(data,town,plan),"hostile source offered a voluntary settler");
            source.hostile=false;
            java.util.function.Consumer<EntityJoinLevelEvent> deny=ev->{
                if(ev.getEntity().getUUID().equals(person.id))ev.setCanceled(true);
            };
            NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class,deny);
            try{h.assertTrue(Migrants.spawn(level,town,spot,plan)==null && source.population==12
                    && w.people.get(person.id)==person && w.migrants.active.get(person.id)==null,"rejected admission debited origin");}
            finally{NeoForge.EVENT_BUS.unregister(deny);}
            admitted=Migrants.spawn(level,town,spot,plan);
            h.assertTrue(admitted!=null && admitted.getUUID().equals(person.id) && source.population==11 && !w.people.containsKey(person.id),
                    "named transfer did not atomically switch custody");
            h.assertTrue(admitted.getIdentity().birthDay()==original.getIdentity().birthDay()
                    && admitted.getIdentity().deathDay()==original.getIdentity().deathDay()
                    && admitted.getIdentity().birthplace()==null && id.equals(admitted.getIdentity().departurePlace())
                    && admitted.getName().getString().equals(original.getName().getString()),"real identity changed or birthplace fabricated");
            var saved=new net.minecraft.nbt.CompoundTag();w.migrants.write(saved);
            var copy=new MigrationLedger();copy.read(saved);
            h.assertTrue(copy.active.get(person.id).equals(w.migrants.active.get(person.id)),"transit lost on NBT round trip");
            Wanderers.assignOrigin(level,admitted);
            h.assertTrue(source.population==11 && !TownMembership.join(level,admitted,town,null),"outside arrival or double debit");
            h.assertTrue(Migrants.spawn(level,town,spot,plan)==null && source.population==11,"duplicate named migrant");
            var policy=WandererState.get(level);
            policy.setEnabled(town.id(),false);
            policy.setThreshold(town.id(),0);
            h.assertTrue(!Migrants.enabled(level,town) && Migrants.target(level,admitted,w.migrants.active.get(person.id))==town,
                    "closed or lowered policy changed the booked destination");
            makeLanding(level,inside);
            admitted.setPos(inside.getBottomCenter()); // physical fallback check; the walking tests below do not teleport.
            h.assertTrue(TownMembership.join(level,admitted,town,null) && !TownMembership.join(level,admitted,town,null)
                    && !w.migrants.active.containsKey(person.id) && town.id().equals(admitted.getIdentity().townId()),"booked migrant did not join exactly once");
            var known=ForeignIntelligence.view(data,town.id(),person.id);
            h.assertTrue(known!=null && known.name().equals(person.name) && known.status().equals("settled"),"known migrant lost identity");
            var rows=com.bmf.bmfstown.chronicle.Chronicle.testOnlyPageAfterReload(level,town.id(),"城镇",person.id,Long.MAX_VALUE,10);
            var joined=rows.stream().filter(row->row.translationKey().equals("chronicle.bmfstown.foreign.migrant_joined")).toList();
            h.assertTrue(joined.size()==1 && joined.getFirst().translationArgs().equals(List.of(person.name,town.name(),"Birch"))
                    && joined.getFirst().text().contains("Birch"),"localized migration fact lost through NBT round trip");
            admitted.setCustomName(net.minecraft.network.chat.Component.literal("RenamedSettler"));
            var names=com.bmf.bmfstown.chronicle.HistoryNames.get(level);
            var display=com.bmf.bmfstown.chronicle.Chronicle.forDisplay(level,town.id(),joined.getFirst(),names);
            h.assertTrue(display.translationArgs().equals(List.of("RenamedSettler",town.name(),"Birch"))
                    && display.text().contains("RenamedSettler") && display.text().contains("Birch"),"localized event kept stale resident name or dropped source");
        }finally{
            if(admitted!=null)admitted.discard();w.people.remove(person.id);w.migrants.active.remove(person.id);
            w.places.remove(id);data.factions.remove(id);
            TownMembership.disband(level,town.id());
        }
        h.succeed();
    }

    @GameTest(template = "fireworkstests.room13x6x11")
    public static void editableMigrationThresholdSurvivesReloadIndependently(GameTestHelper h) {
        var st=new WandererState();var a=java.util.UUID.randomUUID();var b=java.util.UUID.randomUUID();
        h.assertTrue(st.isEnabled(a) && st.threshold(a)==30 && st.accepts(a,28) && st.accepts(a,29)
                && !st.accepts(a,30) && !st.accepts(a,32) && st.accepts(a,29),"default crossing and recovery");
        st.setThreshold(a,100);st.setEnabled(b,false);
        var copy=WandererState.load(st.save(new net.minecraft.nbt.CompoundTag(),h.getLevel().registryAccess()),h.getLevel().registryAccess());
        h.assertTrue(copy.isEnabled(a) && copy.threshold(a)==100 && copy.accepts(a,32) && !copy.accepts(a,100)
                && !copy.isEnabled(b) && !copy.accepts(b,0) && copy.threshold(b)==30,"independent policy, including manual off after reload");
        copy.setThreshold(a,Integer.MAX_VALUE);
        h.assertTrue(copy.accepts(a,Integer.MAX_VALUE-1) && !copy.accepts(a,Integer.MAX_VALUE),"large valid threshold was capped or overflowed");
        var legacy=new net.minecraft.nbt.CompoundTag();var toggles=new net.minecraft.nbt.CompoundTag();
        toggles.putBoolean(b.toString(),false);legacy.put("Switches",toggles);
        var seen=new net.minecraft.nbt.CompoundTag();seen.putBoolean(a.toString(),true);legacy.put("PopulationThresholdSeen",seen);
        legacy.putLong("NextArrivalDay",81);
        var old=WandererState.load(legacy,h.getLevel().registryAccess());
        h.assertTrue(old.threshold(a)==30 && old.isEnabled(a) && old.accepts(a,29) && !old.accepts(a,30)
                && !old.isEnabled(b) && old.threshold(b)==30 && old.nextArrivalDay()==81,"old policy or server-wide schedule was lost");
        h.succeed();
    }

    /** Two adjacent threshold cases use the real persistent roster, three real actors, one production
     * batch token and official membership/leave receipts; positions are controlled, not a navigation test. */
    @GameTest(template="fireworkstests.room13x6x11",timeoutTicks=200)
    public static void partyAtTwentyNineKeepsAllThreeAdmissions(GameTestHelper h) {
        checkThresholdParty(h,29,false);h.succeed();
    }

    @GameTest(template="fireworkstests.room13x6x11",timeoutTicks=200)
    public static void partyAtTwentyEightKeepsItsDestinationAfterPolicyChange(GameTestHelper h) {
        checkThresholdParty(h,28,true);h.succeed();
    }

    private static void checkThresholdParty(GameTestHelper h,int before,boolean changePolicy) {
        var level=h.getLevel();var pos=h.absolutePos(new BlockPos(3,1,4));var land=pos.east(4);
        for(int dx=0;dx<=4;dx++)makeLanding(level,pos.east(dx));
        var host=new Town(java.util.UUID.randomUUID(),"ThresholdHost","owner",level.dimension().location().toString(),
                land.below(),land.above(3));
        var other=new Town(java.util.UUID.randomUUID(),"FarHost","owner",host.dimension(),land.east(10000),land.east(10002).above(3));
        var towns=TownSaveData.get(level);towns.add(host);towns.add(other);
        var state=WandererState.get(level);var directory=TownResidentDirectory.get(level);
        var incoming=new java.util.ArrayList<Resident>();
        var member=new net.neoforged.neoforge.common.util.FakePlayer(level,
                new com.mojang.authlib.GameProfile(java.util.UUID.randomUUID(),"ThresholdMember"));
        host.addMember(member.getUUID(),member.getGameProfile().getName());
        member.setPos(land.north(3).getBottomCenter());level.addNewPlayer(member);
        try {
            for(int i=0;i<before;i++){
                var local=com.bmf.bmfstown.ModEntities.RESIDENT.get().create(level);
                h.assertTrue(local!=null,"resident setup");
                local.moveTo(land.getBottomCenter());local.setNoAi(true);local.getIdentity().setTownId(host.id());
                h.assertTrue(level.addFreshEntity(local),"existing resident not admitted");
                TownResidentDirectory.observe(local);
                local.remove(net.minecraft.world.entity.Entity.RemovalReason.UNLOADED_TO_CHUNK);
            }
            h.assertTrue(Wanderers.populationOf(level,host)==before && Migrants.enabled(level,host),
                    "unloaded formal population was not used at batch start");
            var batch=Migrants.batch(level);
            var choice=new Migrants.Choice(null,null,MigrationLedger.Source.NO_REGION);
            for(int i=0;i<3;i++){
                Resident r=Migrants.spawn(level,host,pos,choice,batch);
                h.assertTrue(r!=null,"same batch truncated at member "+(i+1));
                incoming.add(r);
                if(i==0 && changePolicy){state.setEnabled(host.id(),false);state.setThreshold(host.id(),1);}
                var ticket=Migrants.ticket(level,r);
                h.assertTrue(ticket!=null && Migrants.target(level,r,ticket)==host,"active migrant retargeted");
                r.setPos(land.getBottomCenter());
                h.assertTrue(!TownMembership.join(level,r,other,null),"admitted into different town");
                h.assertTrue(TownMembership.join(level,r,host,null) && !TownMembership.join(level,r,host,null),
                        "booked member not admitted once after actual arrival");
                h.assertTrue(directory.resident(host.id(),r.getUUID())!=null && directory.housing(r.getUUID())!=null
                        && directory.housing(r.getUUID()).zone()==null,"new member missing from unassigned housing roster");
                r.setPos(land.north(2+i).getBottomCenter());
            }
            h.assertTrue(Wanderers.populationOf(level,host)==before+3 && !Migrants.enabled(level,host)
                    && state.isEnabled(host.id())==!changePolicy,"wrong final census or policy overwritten");
            h.assertTrue(Migrants.spawn(level,host,pos,choice,Migrants.batch(level))==null,
                    "new batch ignored threshold/manual off");
            if(changePolicy){state.setThreshold(host.id(),100);h.assertTrue(!Migrants.enabled(level,host),"higher threshold overrode off");}
            for(var r:incoming)h.assertTrue(TownMembership.leave(r,member),"official departure rejected");
            h.assertTrue(Wanderers.populationOf(level,host)==before && Migrants.enabled(level,host)==!changePolicy,
                    "fall below threshold did not respect saved switch");
            state.setEnabled(host.id(),true);state.setThreshold(host.id(),100);
            h.assertTrue(Migrants.enabled(level,host) && state.threshold(other.id())==30,"changed unrelated town policy");
        } finally {
            for(var r:incoming){ForeignVisitsData.get(level).world.migrants.active.remove(r.getUUID());r.discard();}
            level.removePlayerImmediately(member,net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
            TownMembership.disband(level,other.id());TownMembership.disband(level,host.id());
        }
    }

    @GameTest(template = "fireworkstests.room13x6x11")
    public static void ordinaryMigrantDeathDoesNotDebitTwice(GameTestHelper h){
        var level=h.getLevel();var data=ForeignVisitsData.get(level);var w=data.world;
        var id=java.util.UUID.randomUUID();var pos=h.absolutePos(new BlockPos(3,1,4));var inside=pos.east(4);
        makeLanding(level,pos);
        var town=new Town(java.util.UUID.randomUUID(),"SafeHost","o",level.dimension().location().toString(),inside,inside.offset(2,4,2));
        TownSaveData.get(level).add(town);
        var geo=new ForeignGeography(town.dimension(),pos.getX(),pos.getZ(),List.of("minecraft:plains"),List.of());
        var from=new ForeignWorld.Place(id,geo,-200,0,10,0);w.places.put(id,from);
        data.factions.put(id,new ForeignVisitsData.Faction(id,"Origin",java.util.UUID.randomUUID(),new net.minecraft.nbt.CompoundTag(),false));
        Resident r=null;
        try{
            r=Migrants.spawn(level,town,pos,new Migrants.Choice(from,null,MigrationLedger.Source.RESIDENT));
            h.assertTrue(r!=null && from.population==9 && r.getIdentity().townId()==null,"ordinary transfer/early join");
            long deaths=w.migrants.died;
            r.kill();
            h.assertTrue(from.population==9 && !w.migrants.active.containsKey(r.getUUID()) && w.migrants.died==deaths+1,
                    "death failed to resolve transit once without further debit");
            h.assertTrue(!Migrants.died(level,r),"repeat death");
        }finally{
            if(r!=null){w.migrants.active.remove(r.getUUID());r.discard();}
            w.places.remove(id);data.factions.remove(id);TownMembership.disband(level,town.id());
        }
        h.succeed();
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks=480)
    public static void automaticSettlerWalksAcrossTheCorrectBoundary(GameTestHelper h){
        var level=h.getLevel();var pos=h.absolutePos(new BlockPos(3,1,4));var dest=pos.east(4);
        // Build only the controlled route. Do not setPos, invoke the goal or invoke join after dispatch.
        for(int dx=-1;dx<=7;dx++)for(int dz=-1;dz<=1;dz++){
            var q=pos.offset(dx,0,dz);
            level.setBlock(q.below(),net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(),3);
            level.setBlock(q,net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(),3);
            level.setBlock(q.above(),net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(),3);
        }
        var host=new Town(java.util.UUID.randomUUID(),"WalkHome","o",level.dimension().location().toString(),dest.offset(0,-1,-1),dest.offset(2,3,1));
        var wrong=new Town(java.util.UUID.randomUUID(),"Other","o",host.dimension(),pos.east(2).offset(0,-1,-1),pos.east(2).offset(0,3,1));
        var towns=TownSaveData.get(level);towns.add(host);towns.add(wrong);
        var data=ForeignVisitsData.get(level);
        var r=Migrants.spawn(level,host,pos,new Migrants.Choice(null,null,MigrationLedger.Source.NO_REGION));
        h.assertTrue(r!=null && r.getIdentity().townId()==null && !host.containsEntity(r.blockPosition()),"did not begin outside");
        traceWalk(h,r,"direct");
        h.startSequence().thenWaitUntil(()->{
            h.assertTrue(!wrong.id().equals(r.getIdentity().townId()),"joined a town along the route");
            h.assertTrue(host.id().equals(r.getIdentity().townId()),"has not physically entered target");
        }).thenExecute(()->{
            h.assertTrue(host.containsEntity(r.blockPosition()) && level.getEntity(r.getUUID())==r && !r.getIdentity().isWanderer()
                    && !data.world.migrants.active.containsKey(r.getUUID()),"false arrival or stale ticket");
            r.discard();TownMembership.disband(level,host.id());TownMembership.disband(level,wrong.id());
        }).thenSucceed();
    }

    /** A blocked enclosure must not be credited by proximity; opening the gate permits ordinary walking. */
    @GameTest(template="fireworkstests.room13x6x11",timeoutTicks=600)
    public static void automaticSettlerWaitsForAnOpening(GameTestHelper h){
        var level=h.getLevel();var pos=h.absolutePos(new BlockPos(2,1,5));var dest=pos.east(6);
        var stone=net.minecraft.world.level.block.Blocks.STONE.defaultBlockState();
        var air=net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
        for(int dx=-1;dx<=10;dx++)for(int dz=-3;dz<=3;dz++)makeLanding(level,pos.offset(dx,0,dz));
        var host=new Town(java.util.UUID.randomUUID(),"WalkGate","o",level.dimension().location().toString(),
                dest.offset(0,-1,-1),dest.offset(3,3,1));
        for(int dx=0;dx<=3;dx++)for(int dz=-1;dz<=1;dz++)if(dx==0||dx==3||Math.abs(dz)==1)
            for(int dy=0;dy<=2;dy++)level.setBlock(dest.offset(dx,dy,dz),stone,3);
        TownSaveData.get(level).add(host);
        var data=ForeignVisitsData.get(level);
        var r=Migrants.spawn(level,host,pos,new Migrants.Choice(null,null,MigrationLedger.Source.NO_REGION));
        h.assertTrue(r!=null && !host.containsEntity(r.blockPosition()),"did not start outside enclosure");
        traceWalk(h,r,"gate");
        h.startSequence().thenIdle(80).thenExecute(()->{
            h.assertTrue(r.isAlive() && !host.containsEntity(r.blockPosition()) && r.getIdentity().townId()==null
                    && data.world.migrants.active.containsKey(r.getUUID()),"closed gate was treated as an arrival");
            level.setBlock(dest,air,3);level.setBlock(dest.above(),air,3);
        }).thenWaitUntil(()->h.assertTrue(host.id().equals(r.getIdentity().townId()),"opened gate did not permit actual walking arrival"))
                .thenExecute(()->{
                    h.assertTrue(host.containsEntity(r.blockPosition()) && !r.getIdentity().isWanderer()
                            && !data.world.migrants.active.containsKey(r.getUUID()),"gate route was credited without physical arrival");
                    r.discard();TownMembership.disband(level,host.id());
                }).thenSucceed();
    }

    private static void traceWalk(GameTestHelper h,Resident r,String mode){
        // Read-only state sampling: no synthetic Goal calls, teleports, world RNG/time or personality changes.
        for(int tick:new int[]{1,5,20,40,80,120,200,300,400,470}){
            h.runAtTickTime(tick,()->{
                if(r.isRemoved())return;
                var path=r.getNavigation().getPath();
                com.mojang.logging.LogUtils.getLogger().info("[MigrationWalkProbe] {} t={} position={} goal={} path={} end={} cursor={} freeStroll={} threatened={} target={}",
                        mode,tick,r.position(),r.getIdentity().townId(),path==null?null:path.getTarget(),
                        path==null?null:path.getEndNode().asBlockPos(),path==null?-1:path.getNextNodeIndex(),
                        r.isFreeStrolling(),r.isUnderThreat(),r.getTarget());
            });
        }
    }

    private static void makeLanding(ServerLevel level,BlockPos spot){
        level.setBlock(spot.below(),net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(),3);
        level.setBlock(spot,net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(),3);
        level.setBlock(spot.above(),net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(),3);
    }
    private static ForeignWorld.Place censusFixture(ForeignVisitsData d,Town host,int code,int offset,int population,int named){
        var id=new java.util.UUID(917315L,code);
        var geo=new ForeignGeography(host.dimension(),host.min().getX()+offset,host.min().getZ(),List.of("minecraft:plains"),List.of());
        var p=new ForeignWorld.Place(id,geo,-100,0,population,0);d.world.places.put(id,p);
        d.factions.put(id,new ForeignVisitsData.Faction(id,"Place"+code,new java.util.UUID(817315L,code),
                new net.minecraft.nbt.CompoundTag(),false));
        for(int k=1;k<=named;k++){
            var member=new java.util.UUID(code,k);
            var info=new net.minecraft.nbt.CompoundTag();var dom=new net.minecraft.nbt.CompoundTag();var root=new net.minecraft.nbt.CompoundTag();
            info.putLong("BirthDay",-1200);info.putLong("LifespanDays",7000);dom.put("Identity",info);root.put("Domains",dom);
            d.world.people.put(member,new ForeignWorld.Person(member,id,"Person"+code+"-"+k,root,id));
        }
        return p;
    }
    @GameTest(template="fireworkstests.room13x6x11")
    public static void migrationChoiceSeededCatalogueAndExhaustion(GameTestHelper h){
        // Isolated foreign SavedData; do not replace server RNG/clock. This measures the production selector,
        // not natural ecology, physical pathfinding, simulated mortality, or autonomous settlement frequency.
        var host=new Town(new java.util.UUID(77,1),"ChoiceHost","o",h.getLevel().dimension().location().toString(),BlockPos.ZERO,new BlockPos(12,4,12));
        var raids=new HostileEncountersData();
        var enemy=new java.util.UUID(1,91);var raid=new HostileEncountersData.Ticket(new java.util.UUID(1,92),host.id(),enemy,BlockPos.ZERO);
        raid.leaderSeats=1;raid.nativeSeats=3;raid.pendingSeats.set(2);raid.pendingSeats.set(4);
        raid.actors.put(new java.util.UUID(7,1),new HostileEncountersData.Actor(HostileEncountersData.Role.NATIVE,BlockPos.ZERO));
        raid.actors.put(new java.util.UUID(7,2),new HostileEncountersData.Actor(HostileEncountersData.Role.MERCENARY,BlockPos.ZERO));
        raids.tickets.put(raid.id,raid);
        h.assertTrue(Migrants.raidNatives(raids,enemy)==2 && Migrants.raidNatives(raids,host.id())==0,
                "invasion seats count native in-world+pending, not mercenaries or other factions");
        long named=0,commons=0,pressure=0,aHits=0,bHits=0,exhausted=0;
        for(int seed=1001;seed<=1032;seed++){
            var random=net.minecraft.util.RandomSource.create(seed);var data=new ForeignVisitsData();var w=data.world;
            h.assertTrue(Migrants.choose(data,host,0,random,id->false).kind()==MigrationLedger.Source.NO_REGION,"empty catalogue");
            var remote=censusFixture(data,host,104,18000,64,8);
            h.assertTrue(Migrants.choose(data,host,0,random,id->false).kind()==MigrationLedger.Source.NO_CONTACT,"far unknown catalogue");
            var small=censusFixture(data,host,101,100,30,3);var village=censusFixture(data,host,102,300,13,2);
            var blocked=censusFixture(data,host,103,30,60,8);blocked.hostile=true;
            var econ=ForeignEconomy.addTown(w.chronicle.liveEconomy(),village.id,village.geo.dimension(),300,0,
                    List.of(),List.of(),13,0,false);econ.capacityK=10;econ.shortage.put(ForeignEconomy.Good.FOOD,2);
            for(int i=0;i<192;i++){
                var c=Migrants.choose(data,host,0,random,id->false);
                h.assertTrue(c.source()==small || c.source()==village,"sample included a distant or hostile origin");
                if(c.source()==small)aHits++;else bHits++;
                if(c.kind()==MigrationLedger.Source.NOTABLE)named++;
                else if(c.kind()==MigrationLedger.Source.RESIDENT)commons++;
                else if(c.kind()==MigrationLedger.Source.RESIDENT_SUPPLY_PRESSURE)pressure++;
                else h.fail("unexpected fallback in populated source pool");
            }
            var exId=new java.util.UUID(666,seed);
            w.people.put(exId,new ForeignWorld.Person(exId,village.id,"Exile",new net.minecraft.nbt.CompoundTag(),null));
            w.history.add(new ForeignHistory.Fact("exile",0,small.id,null,exId,null,0,"A","","Exile"));
            var ex=Migrants.choose(data,host,0,random,id->false);
            h.assertTrue(ex.kind()==MigrationLedger.Source.EXILE && ex.person().id.equals(exId) && ex.source()==small,
                    "documented departure differs from original affiliation");
            h.assertTrue(Migrants.choose(data,host,0,random,id->id.equals(exId)).kind()!=MigrationLedger.Source.EXILE,"already physical exile duplicated");
            w.people.remove(exId);
            // Counterfactual extreme: no recruitment or replenishment, keep drawing and debit exactly one
            // source for each selected person, until only the leaders remain. Actual commit is tested separately.
            int emitted=0;
            while(emitted<=43){
                var c=Migrants.choose(data,host,0,random,id->false);if(c.source()==null)break;
                if(c.person()!=null)w.people.remove(c.person().id);
                c.source().population--;emitted++;
            }
            h.assertTrue(emitted+small.population+village.population==43 && small.population==1 && village.population==1
                    && blocked.population==60 && remote.population==64,"inventory equality or protected source");
            h.assertTrue(Migrants.choose(data,host,0,random,id->false).kind()==MigrationLedger.Source.NO_SOURCE,"empty legal pool");
            exhausted+=emitted;
        }
        h.assertTrue(named>0 && commons>0 && pressure>0 && aHits+bHits==6144,"required source categories not observed");
        BmfTown.LOGGER.info("[MigrationChoiceProbe] seeds=1001..1032 fixedCatalogueDraws=6144 townA={} townB={} named={} ordinary={} observedShortage={} hostile=0 remote=0 counterfactualDepartures={} discrepancy=0",aHits,bHits,named,commons,pressure,exhausted);
        h.succeed();
    }
    /** Real source selection also protects anonymous transport/raid reservations when a
     * previously returned ordinary local is available by name, not just in the anonymous pool. */
    @GameTest(template="fireworkstests.room13x6x11")
    public static void rememberedOrdinaryMigrantsCannotSpendAwayResidents(GameTestHelper h){
        var level=h.getLevel();var d=new ForeignVisitsData();d.chronicleLevel=level;
        var host=new Town(java.util.UUID.randomUUID(),"Home","owner",level.dimension().location().toString(),BlockPos.ZERO,new BlockPos(4,5,4));
        var from=censusFixture(d,host,811,120,4,0);var id=from.id;var w=d.world;
        for(int i=0;i<2;i++){
            var p=new ForeignWorld.Person(java.util.UUID.randomUUID(),id,"Returnee"+i,new net.minecraft.nbt.CompoundTag(),id);
            p.rememberedCommon=true;w.people.put(p.id,p);
        }
        var first=w.residentCommons(id).getFirst();
        var plan=new Migrants.Choice(from,first,MigrationLedger.Source.RESIDENT);
        var roster=new java.util.LinkedHashMap<java.util.UUID,Boolean>();
        for(int i=0;i<3;i++)roster.put(java.util.UUID.randomUUID(),false);
        var visit=new ForeignVisitsData.Visit(java.util.UUID.randomUUID(),new ForeignVisitsData.Route(id,host.id()),Long.MAX_VALUE,roster);
        d.visits.put(visit.id(),visit);
        var raids=HostileEncountersData.get(level);
        var raid=new HostileEncountersData.Ticket(java.util.UUID.randomUUID(),host.id(),id,BlockPos.ZERO);
        java.util.function.BooleanSupplier selectable=()->Migrants.choose(d,host,0,net.minecraft.util.RandomSource.create(1),u->false).source()==from;
        try {
            h.assertTrue(!Migrants.available(d,host,plan) && !selectable.getAsBoolean(),
                    "4 population: leader plus 3 anonymous caravan actors left zero migration seats");
            var freed=List.copyOf(roster.keySet()).subList(0,2);freed.forEach(roster::remove);
            h.assertTrue(Migrants.available(d,host,plan) && selectable.getAsBoolean(),
                    "one of two known returnees can now leave while one anonymous actor is away");
            for(var idOnRoad:freed)w.returning.put(idOnRoad,new ForeignWorld.Returning(host.id(),raid.id,
                    new ForeignWorld.Expedition(id,null,java.util.UUID.randomUUID(),null),false));
            h.assertTrue(!Migrants.available(d,host,plan) && !selectable.getAsBoolean(),"anonymous return journeys spent twice");
            freed.forEach(w.returning::remove);raids.tickets.put(raid.id,raid);
            raid.leaderSeats=0;raid.nativeSeats=2;raid.pendingSeats.set(0,2);
            h.assertTrue(!Migrants.available(d,host,plan) && !selectable.getAsBoolean(),"reserved natives spent twice");
            raid.pendingSeats.clear();
            for(var fighter:freed)raid.actors.put(fighter,new HostileEncountersData.Actor(HostileEncountersData.Role.NATIVE,BlockPos.ZERO));
            h.assertTrue(!Migrants.available(d,host,plan) && !selectable.getAsBoolean(),"native battlefield actors spent twice");
            for(var hire:freed)raid.actors.put(hire,new HostileEncountersData.Actor(HostileEncountersData.Role.MERCENARY,BlockPos.ZERO));
            h.assertTrue(Migrants.available(d,host,plan) && selectable.getAsBoolean(),"mercenary incorrectly reserved a resident");
        } finally {raids.tickets.remove(raid.id);}
        h.succeed();
    }

    private WandererArrivalTests() {
    }

    @GameTest(template = "fireworkstests.room13x6x11")
    public static void terrainGuideUsesActualEffectWithoutLifeGesture(GameTestHelper h) {
        var level = h.getLevel();
        var spot = h.absolutePos(new BlockPos(3, 1, 4));
        var resident = h.spawn(com.bmf.bmfstown.ModEntities.RESIDENT.get(), new BlockPos(3, 1, 4));
        resident.setNoAi(true);
        var town = new Town(java.util.UUID.randomUUID(), "GuideTest", "owner",
                level.dimension().location().toString(), spot, spot);
        var player = new net.neoforged.neoforge.common.util.FakePlayer(level,
                new com.mojang.authlib.GameProfile(java.util.UUID.randomUUID(), "guide-test"));
        var outsider = new net.neoforged.neoforge.common.util.FakePlayer(level,
                new com.mojang.authlib.GameProfile(java.util.UUID.randomUUID(), "guide-outsider"));
        town.addMember(player.getUUID(), player.getGameProfile().getName());
        TownSaveData.get(level).add(town);
        resident.getIdentity().setTownId(town.id());
        player.setPos(resident.position());
        outsider.setPos(resident.position());
        level.addNewPlayer(player); level.addNewPlayer(outsider);
        var speed = net.minecraft.world.effect.MobEffects.MOVEMENT_SPEED;
        try {
            String biome = level.getBiome(spot).unwrapKey().orElseThrow().location().toString();
            resident.getGrowth().setPerkChoice(com.bmf.bmfstown.entity.profile.ProfessionType.WARRIOR, "warrior.terrain", "minecraft:the_void");
            Wanderers.guide(resident, level);
            h.assertTrue(!player.hasEffect(speed), "wrong environmental perk should not grant movement speed");
            resident.getGrowth().setPerkChoice(com.bmf.bmfstown.entity.profile.ProfessionType.WARRIOR, "warrior.terrain", biome);
            h.assertTrue(resident.lifeGestureAim() == 0, "fixture has no active gesture");
            // Drive actual aiStep so the original gesture gate mutant fails.
            resident.tickCount = Math.floorMod(-resident.getId(), 40);
            resident.aiStep();
            h.assertTrue(player.hasEffect(speed) && player.getEffect(speed).getAmplifier() == 0,
                    "actual resident aiStep grants speed without any gesture");
            h.assertTrue(!outsider.hasEffect(speed), "nonmember must not gain speed");
            player.removeEffect(speed);
            player.setPos(resident.getX()+20, resident.getY(), resident.getZ());
            Wanderers.guide(resident, level);
            h.assertTrue(!player.hasEffect(speed), "outside radius");
            player.setPos(resident.position());
            player.addEffect(new net.minecraft.world.effect.MobEffectInstance(speed, 120, 1));
            Wanderers.guide(resident, level);
            h.assertTrue(player.getEffect(speed).getAmplifier() == 1, "existing stronger effect not overwritten");
        } finally {
            level.removePlayerImmediately(player, net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
            level.removePlayerImmediately(outsider, net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
            TownSaveData.get(level).remove(town.id().toString(), null);
            resident.discard();
        }
        h.succeed();
    }
}
