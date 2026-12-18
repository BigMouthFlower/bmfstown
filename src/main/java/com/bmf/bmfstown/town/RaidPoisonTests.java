package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.config.Config;
import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.neoforged.neoforge.common.EffectCures;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RaidPoisonTests {
    // Controlled, real application/effect ticking; NOT a claim that a witch chose poison or that a client joined.
    @GameTest(template="fireworkstests.room13x6x11", batch="raidPoisonScope")
    public static void sourceAndPauseSurviveReloadWithoutEatingOtherPoison(GameTestHelper h) {
        var level=h.getLevel();
        var inside=h.absolutePos(new BlockPos(3,1,4));
        var outside=h.absolutePos(new BlockPos(12,1,4));
        var town=new Town(UUID.randomUUID(),"Poison QA","QA",level.dimension().location().toString(),
                h.absolutePos(new BlockPos(1,0,1)),h.absolutePos(new BlockPos(10,5,9)));
        var data=HostileEncountersData.get(level);
        var witch=h.spawn(EntityType.WITCH,new BlockPos(5,1,5)); witch.setNoAi(true);
        var wild=h.spawn(EntityType.WITCH,new BlockPos(4,1,5)); wild.setNoAi(true);
        var ward=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(6,1,5)); ward.setNoAi(true);
        ward.getIdentity().setTownId(town.id());
        var ticket=new HostileEncountersData.Ticket(UUID.randomUUID(),town.id(),UUID.randomUUID(),inside);
        ticket.phase=HostileEncountersData.Phase.BATTLE; ticket.remaining=7200; ticket.initial=1;
        ticket.actors.put(witch.getUUID(),new HostileEncountersData.Actor(HostileEncountersData.Role.MERCENARY,witch.blockPosition()));
        witch.getPersistentData().putUUID("BmfHostileTown",town.id());
        witch.getPersistentData().putUUID("BmfHostileTicket",ticket.id);

        var cookie=CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(),"BmfPoisonQA"),false);
        var viewer=new ServerPlayer(level.getServer(),level,cookie.gameProfile(),cookie.clientInformation());
        var conn=new Connection(PacketFlow.SERVERBOUND);
        var channel=new EmbeddedChannel(conn);
        new ServerGamePacketListenerImpl(level.getServer(),conn,viewer,cookie) {
            @Override public void send(Packet<?> packet) {}
        };
        boolean old=Config.FOREIGN_ALLOWED_HOSTILE.get();
        try {
            TownSaveData.get(level).add(town); data.tickets.put(town.id(),ticket);
            Config.FOREIGN_ALLOWED_HOSTILE.set(true); viewer.setPos(inside.getBottomCenter());
            level.addNewPlayer(viewer);
            h.assertTrue(HostileEncounters.poisonActive(level,ticket.id,ward),"battle must actually be active");
            ward.addEffect(new MobEffectInstance(MobEffects.POISON,78,0),wild);
            ward.addEffect(new MobEffectInstance(MobEffects.POISON,48,1),witch);
            var heal=ward.getHealth(); ward.invulnerableTime=0; ward.baseTick();
            h.assertTrue(ward.getHealth()<heal && ward.getEffect(MobEffects.POISON).getDuration()==47,
                    "real vanilla amplifier-IIndex-1 hit on tick 48 and remaining duration 47");
            viewer.setPos(outside.getBottomCenter()); ward.baseTick();
            var visible=ward.getEffect(MobEffects.POISON);
            h.assertTrue(visible!=null && visible.getAmplifier()==0 && visible.getDuration()==76,"older ordinary poison continues on pause");

            // New ordinary source while paused, same amplifier as the battle source.
            ward.addEffect(new MobEffectInstance(MobEffects.POISON,55,1),wild);
            ward.baseTick();
            var saved=ward.saveWithoutId(new CompoundTag());
            h.assertTrue(saved.contains(RaidPoison.SAVE_KEY),"source clock saved on victim, separately from active_effects");
            ward.load(saved);
            for(int i=0;i<10;i++) ward.baseTick();
            visible=ward.getEffect(MobEffects.POISON);
            h.assertTrue(visible!=null && visible.getAmplifier()==1 && visible.getDuration()==44,"unrelated effect survives pause and NBT round trip");
            viewer.setPos(inside.getBottomCenter()); ward.baseTick();
            visible=ward.getEffect(MobEffects.POISON);
            h.assertTrue(visible!=null && visible.getDuration()==46,"resume unspent battle dose; no reset to original duration");
            ticket.phase=HostileEncountersData.Phase.WITHDRAW; ward.baseTick();
            visible=ward.getEffect(MobEffects.POISON);
            h.assertTrue(visible!=null && visible.getAmplifier()==1 && visible.getDuration()==42
                    && ((RaidPoison.Carrier)ward).bmfstown$poisonLedger()==null,"withdraw removes only battle layer");
            for(int i=0;i<42;i++) ward.baseTick();
            visible=ward.getEffect(MobEffects.POISON);
            h.assertTrue(visible!=null && visible.getAmplifier()==0 && visible.getDuration()==21,
                    "weaker, hidden ordinary poison returns with its actual remaining time");

            ward.removeEffect(MobEffects.POISON); ticket.phase=HostileEncountersData.Phase.BATTLE;
            for(boolean milk : new boolean[]{true,false}) {
                ward.addEffect(new MobEffectInstance(MobEffects.POISON,70,0),witch);
                viewer.setPos(outside.getBottomCenter()); ward.baseTick();
                h.assertTrue(!ward.hasEffect(MobEffects.POISON),"no active icon/damage from paused battle alone");
                if(milk) ward.removeEffectsCuredBy(EffectCures.MILK); else ward.removeEffect(MobEffects.POISON);
                viewer.setPos(inside.getBottomCenter()); ward.baseTick();
                h.assertTrue(!ward.hasEffect(MobEffects.POISON),"suspended dose must not return after cure: "+milk);
            }
            h.succeed();
        } finally {
            data.tickets.remove(town.id()); data.setDirty();
            TownSaveData.get(level).remove(town.id().toString(),null);
            Config.FOREIGN_ALLOWED_HOSTILE.set(old); witch.discard(); wild.discard(); ward.discard();
            level.removePlayerImmediately(viewer,Entity.RemovalReason.DISCARDED); channel.finishAndReleaseAll();
        }
    }
}
