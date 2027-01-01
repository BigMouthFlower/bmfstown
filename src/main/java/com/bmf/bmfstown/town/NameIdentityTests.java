package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.entity.EntityType;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class NameIdentityTests {
    @GameTest(template="fireworkstests.room13x6x11")
    public static void noBadgeNegotiationWithoutActiveTransport(GameTestHelper h) {
        var actor = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(4,1,4));
        var viewer = new net.neoforged.neoforge.common.util.FakePlayer(h.getLevel(),
                new GameProfile(UUID.randomUUID(), "NoTransport"));
        h.assertTrue(viewer.connection != null && !viewer.connection.getConnection().isConnected(),
                "expected a listener with no live channel");
        com.bmf.bmfstown.network.NameBadgePackets.start(
                new net.neoforged.neoforge.event.entity.player.PlayerEvent.StartTracking(viewer, actor));
        h.succeed();
    }

    private static ServerPlayer viewer(GameTestHelper h,String name){
        var p=new GameProfile(UUID.randomUUID(),name);
        return new ServerPlayer(h.getLevel().getServer(),h.getLevel(),p,CommonListenerCookie.createInitial(p,false).clientInformation());
    }
    @GameTest(template="fireworkstests.room13x6x11")
    public static void nameIdentityChecksEncounterPhaseAndActor(GameTestHelper h){
        var level=h.getLevel();var p=viewer(h,"BadgeWitness");
        var ambassador=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(4,1,4));ambassador.setNoAi(true);
        var pillager=h.spawn(EntityType.PILLAGER,new BlockPos(7,1,4));pillager.setNoAi(true);
        var summon=h.spawn(EntityType.VEX,new BlockPos(6,2,4));summon.setNoAi(true);
        var id=UUID.randomUUID();var t=new HostileEncountersData.Ticket(UUID.randomUUID(),id,UUID.randomUUID(),ambassador.blockPosition());
        var d=HostileEncountersData.get(level);d.tickets.put(id,t);
        try {
            var actors=java.util.List.of(ambassador,pillager,summon);
            for(var a:actors){a.getPersistentData().putUUID("BmfHostileTown",id);a.getPersistentData().putUUID("BmfHostileTicket",t.id);}
            t.actors.put(ambassador.getUUID(),new HostileEncountersData.Actor(HostileEncountersData.Role.ENVOY,ambassador.blockPosition()));
            t.actors.put(pillager.getUUID(),new HostileEncountersData.Actor(HostileEncountersData.Role.MERCENARY,pillager.blockPosition()));
            summon.getPersistentData().putBoolean("BmfHostileSummon",true);
            h.assertTrue(NameIdentity.of(p,ambassador)==(ForeignWorld.hostilityEnabled()?NameIdentity.ENVOY:NameIdentity.UNKNOWN),"actual envoy during demand");
            h.assertTrue(NameIdentity.of(p,pillager)==NameIdentity.UNKNOWN,"not at war during demand");
            t.phase=HostileEncountersData.Phase.BATTLE;
            for(var a:java.util.List.of(pillager,summon))
                h.assertTrue(NameIdentity.of(p,a)==(ForeignWorld.hostilityEnabled()?NameIdentity.INVADER:NameIdentity.UNKNOWN),"actual combatant or attributed summon");
            t.phase=HostileEncountersData.Phase.WITHDRAW;
            h.assertTrue(NameIdentity.of(p,pillager)==NameIdentity.UNKNOWN&&NameIdentity.of(p,summon)==NameIdentity.UNKNOWN,"withdrawal removes active battle identity");
        }finally{d.tickets.remove(id);ambassador.discard();pillager.discard();summon.discard();}
        h.succeed();
    }

    @GameTest(template="smoketests.empty3x3x3")
    public static void nameIdentityChecksCargoOwnerNotWholeParty(GameTestHelper h){
        try(var f=CaravanVisitTests.start(h)){
            var p=viewer(h,"BadgeReader");
            h.assertTrue(NameIdentity.of(p,f.guest())==NameIdentity.MERCHANT,"actual lot belongs to this merchant");
            var companion=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(1,1,1));companion.setNoAi(true);
            var visits=ForeignVisitsData.get(f.level()).visits;
            var old=visits.get(f.visit());var roster=new java.util.LinkedHashMap<>(old.remaining());
            roster.put(companion.getUUID(),false);
            visits.put(old.id(),new ForeignVisitsData.Visit(old.id(),old.route(),old.endsAt(),roster));
            try {
                companion.getIdentity().clearOwnership();companion.getIdentity().markForeignVisit(f.visit(),f.host().id());
                h.assertTrue(NameIdentity.of(p,companion)==NameIdentity.GUEST,"same visit, not the cargo owner");
                visits.put(old.id(),old);
                h.assertTrue(NameIdentity.of(p,companion)==NameIdentity.UNKNOWN,"stale visitor without a valid ticket stays unnamed by role");
            }finally{visits.put(old.id(),old);companion.discard();}
        }
        h.succeed();
    }

    @GameTest(template="fireworkstests.room13x6x11")
    public static void nameIdentityUsesActualMembershipAndLease(GameTestHelper h){
        var level=h.getLevel();var towns=TownSaveData.get(level);var data=ForeignVisitsData.get(level);
        var alpha=viewer(h,"BadgeAlpha");var bravo=viewer(h,"BadgeBravo");
        var t=new Town(UUID.randomUUID(),"BadgeQA","Founder",level.dimension().location().toString(),h.absolutePos(new BlockPos(1,0,1)),h.absolutePos(new BlockPos(10,5,9)));
        towns.add(t);
        var r=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(4,1,4));r.setNoAi(true);
        try{
            r.getIdentity().clearOwnership();r.getIdentity().clearWanderer();r.getIdentity().endForeignVisit();
            h.assertTrue(NameIdentity.of(alpha,r)==NameIdentity.UNBOUND,"confirmed free resident");
            r.getIdentity().markWanderer(level.getDayTime());
            h.assertTrue(NameIdentity.of(alpha,r)==NameIdentity.WANDERER,"ordinary passerby");
            r.getPersistentData().putBoolean(Migrants.ACTIVE,true);
            h.assertTrue(NameIdentity.of(alpha,r)==NameIdentity.UNKNOWN,"orphaned marker is not active migration");
            var m=new MigrationLedger.Ticket(r.getUUID(),t.id(),null,null,"",MigrationLedger.Source.NO_SOURCE,1);
            m.stamp(r);data.world.migrants.active.put(r.getUUID(),m);
            h.assertTrue(NameIdentity.of(alpha,r)==NameIdentity.MIGRANT,"real migration wins over passerby");
            r.getIdentity().setTownId(t.id());
            h.assertTrue(NameIdentity.of(alpha,r)==NameIdentity.NEIGHBOR,"an open legacy town is not implicit membership");
            t.addMember(alpha.getUUID(),"BadgeAlpha");t.addMember(UUID.randomUUID(),"Keeper");
            h.assertTrue(NameIdentity.of(alpha,r)==NameIdentity.TOWN&&NameIdentity.of(bravo,r)==NameIdentity.NEIGHBOR,"two viewers see different memberships after admission");
            t.removeMember(alpha.getUUID());h.assertTrue(NameIdentity.of(alpha,r)==NameIdentity.NEIGHBOR,"revoked viewer loses own-town badge");
            r.getIdentity().setTownId(UUID.randomUUID());
            h.assertTrue(NameIdentity.of(bravo,r)==NameIdentity.UNKNOWN,"missing town is not free or neighboring");
            var monster=h.spawn(EntityType.ZOMBIE,new BlockPos(7,1,4));monster.setNoAi(true);
            h.assertTrue(NameIdentity.of(alpha,monster)==NameIdentity.UNKNOWN,"ordinary hostile mobs have no town war badge");
        } finally {data.world.migrants.active.remove(r.getUUID());r.discard();towns.remove(t.id().toString(),null);}
        h.succeed();
    }
}