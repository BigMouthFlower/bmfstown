package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.client.speech.SpeechPresentation;
import com.bmf.bmfstown.network.LocatorPackets;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import java.util.LinkedHashMap;
import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class LocatorDirectoryTests {
    private LocatorDirectoryTests() {}
    private static final String ROOM = "fireworkstests.room13x6x11";

    @GameTest(template = ROOM)
    public static void locatorBearingTracksAllCardinalsAndHeight(GameTestHelper h) {
        h.assertTrue(SpeechPresentation.compassSector(0,8,0)==0,"front");
        h.assertTrue(SpeechPresentation.compassSector(0,-8,0)==4,"rear");
        h.assertTrue(SpeechPresentation.compassSector(-8,0,0)==2,"right");
        h.assertTrue(SpeechPresentation.compassSector(8,0,0)==6,"left");
        h.assertTrue(SpeechPresentation.compassSector(0,8,180)==4,"fast turn");
        h.assertTrue(SpeechPresentation.compassSector(0,8,-180)==4,"yaw seam");
        h.assertTrue(SpeechPresentation.compassSector(0,8,359)==0,"full wrap");
        h.assertTrue(SpeechPresentation.compassSector(0,0,126)==-1 &&
                SpeechPresentation.elevation(7)==1 && SpeechPresentation.elevation(-7)==-1
                && SpeechPresentation.elevation(2.9)==0,"near vertical");
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void locatorChecksMembershipAndActorLifecycle(GameTestHelper h) {
        var level = h.getLevel();
        var towns = TownSaveData.get(level);
        var town = new Town(UUID.randomUUID(),"Locator QA","Historical builder",level.dimension().location().toString(),
                h.absolutePos(new BlockPos(1,0,1)),h.absolutePos(new BlockPos(10,5,9)));
        var profile = new GameProfile(UUID.randomUUID(),"LocatorQA");
        var cookie = CommonListenerCookie.createInitial(profile,false);
        var viewer = new ServerPlayer(level.getServer(),level,profile,cookie.clientInformation());
        var inside = h.absolutePos(new BlockPos(3,1,3));
        viewer.setPos(inside.getX()+64,inside.getY(),inside.getZ());
        town.setOwnerId(viewer.getUUID());
        town.addMember(UUID.randomUUID(),"Maintainer");
        towns.add(town);

        var guest = h.spawn(ModEntities.RESIDENT.get(),new BlockPos(4,1,4));
        var passerby = h.spawn(ModEntities.RESIDENT.get(),new BlockPos(5,1,4));
        guest.setNoAi(true);passerby.setNoAi(true);
        var commonName=Component.literal("Same name");
        guest.setCustomName(commonName);passerby.setCustomName(commonName);
        var data=ForeignVisitsData.get(level);
        UUID visit=UUID.randomUUID(), faction=UUID.randomUUID();
        var visitors=new LinkedHashMap<UUID,Boolean>(); visitors.put(guest.getUUID(),false);
        data.factions.put(faction,new ForeignVisitsData.Faction(faction,"Near town",UUID.randomUUID(),new net.minecraft.nbt.CompoundTag(),false));
        data.visits.put(visit,new ForeignVisitsData.Visit(visit,new ForeignVisitsData.Route(faction,town.id()),
                level.getServer().overworld().getDayTime()+400,visitors));
        guest.getIdentity().markForeignVisit(visit,town.id());
        passerby.getIdentity().markWanderer(level.getDayTime());
        var q = new LocatorPackets.Request(0,guest.getUUID());
        LocatorDirectory.started(new PlayerEvent.StartTracking(viewer,passerby));
        try {
            var denied=LocatorDirectory.page(viewer,q);
            h.assertTrue(denied.selected().isEmpty() && denied.rows().stream().noneMatch(e->e.id().equals(guest.getUUID()) || e.id().equals(passerby.getUUID())),
                    "historical owner receives neither internal guest nor internal passerby from outside");

            viewer.setPos(inside.getX()+0.5,inside.getY(),inside.getZ()+0.5);
            var publicView=LocatorDirectory.page(viewer,q);
            h.assertTrue(publicView.selected().map(LocatorPackets.Entry::role).orElse(null)==LocatorPackets.Role.VISITOR
                    && publicView.rows().stream().anyMatch(e->e.id().equals(passerby.getUUID()) && e.role()==LocatorPackets.Role.WANDERER),
                    "physical public visit; two equal names remain distinct by UUID");

            town.addMember(viewer.getUUID(),"LocatorQA");
            viewer.setPos(inside.getX()+64,inside.getY(),inside.getZ());
            var remote=LocatorDirectory.page(viewer,new LocatorPackets.Request(-1,guest.getUUID()));
            h.assertTrue(remote.rows().isEmpty() && remote.selected().map(LocatorPackets.Entry::id).orElse(null).equals(guest.getUUID()),
                    "selected-only update sends no full page; remote official member remains authorized");
            town.removeMember(viewer.getUUID());
            h.assertTrue(LocatorDirectory.page(viewer,q).selected().isEmpty(),"membership change discontinues location updates");
            town.addMember(viewer.getUUID(),"LocatorQA");
            guest.discard();
            h.assertTrue(LocatorDirectory.page(viewer,q).selected().isEmpty(),"discarded target not projected from a live visit ticket");
            LocatorDirectory.stopped(new PlayerEvent.StopTracking(viewer,passerby));
            h.assertTrue(LocatorDirectory.page(viewer,new LocatorPackets.Request(0,passerby.getUUID())).selected().isEmpty(),
                    "client no longer tracks departing wild entity");
        } finally {
            LocatorDirectory.stopped(new PlayerEvent.StopTracking(viewer,passerby));
            data.visits.remove(visit);data.factions.remove(faction);
            guest.discard();passerby.discard();
            towns.remove(town.id().toString(),null);
        }
        h.succeed();
    }
}
