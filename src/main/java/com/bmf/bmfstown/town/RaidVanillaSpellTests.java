package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.config.Config;
import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Vex;
import net.minecraft.world.entity.projectile.ThrownPotion;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RaidVanillaSpellTests {
    /** Actual vanilla goals aim, throw, summon and land poison. No performRangedAttack or effect injection. */
    @GameTest(template="dynamicraidtests.field51", batch="raidWitchAndEvoker", timeoutTicks=720)
    public static void liveWitchThrowsPoisonAndEvokerCastsSummon(GameTestHelper h) {
        var level=h.getLevel();
        var a=h.absolutePos(new BlockPos(1,0,1));var b=h.absolutePos(new BlockPos(49,5,49));
        var town=new Town(UUID.randomUUID(),"Spell range","QA",level.dimension().location().toString(),a,b);
        TownSaveData.get(level).add(town);
        var db=HostileEncountersData.get(level);
        var ticket=new HostileEncountersData.Ticket(UUID.randomUUID(),town.id(),UUID.randomUUID(),a);
        ticket.phase=HostileEncountersData.Phase.BATTLE;ticket.initial=2;ticket.remaining=7200;
        db.tickets.put(town.id(),ticket);
        var cookie=CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(),"SpellObserver"),false);
        var player=new ServerPlayer(level.getServer(),level,cookie.gameProfile(),cookie.clientInformation());
        var connection=new Connection(PacketFlow.SERVERBOUND);var channel=new EmbeddedChannel(connection);
        new ServerGamePacketListenerImpl(level.getServer(),connection,player,cookie) {
            @Override public void send(Packet<?> packet) {}
        };
        var entities=new ArrayList<Entity>();
        boolean old=Config.FOREIGN_ALLOWED_HOSTILE.get();
        var area=AABB.encapsulatingFullBlocks(a,b).inflate(6);
        Runnable end=()->{
            Config.FOREIGN_ALLOWED_HOSTILE.set(old);
            db.tickets.remove(town.id(),ticket);
            for(var entity:level.getEntitiesOfClass(Entity.class,area,e->e.getPersistentData().hasUUID("BmfHostileTicket")
                    && ticket.id.equals(e.getPersistentData().getUUID("BmfHostileTicket")))) entity.discard();
            for(var entity:entities)entity.discard();
            level.removePlayerImmediately(player,Entity.RemovalReason.DISCARDED);channel.finishAndReleaseAll();
            TownSaveData.get(level).remove(town.id().toString(),null);
        };
        Runnable[] observer = {null};
        h.onEachTick(() -> { if (observer[0] != null) observer[0].run(); });
        h.runAfterDelay(4,()->{
            try {
                Config.FOREIGN_ALLOWED_HOSTILE.set(true);
                // Actual blocks, raised over the sparse structure and cleared explicitly. Same layout as client QA.
                for(int x=16;x<=30;x++)for(int z=16;z<=29;z++) {
                    h.setBlock(new BlockPos(x,3,z),net.minecraft.world.level.block.Blocks.SMOOTH_STONE);
                    boolean wall=x==16 || x==30 || z==16 || z==22 || z==29;
                    for(int y=4;y<=7;y++)h.setBlock(new BlockPos(x,y,z),wall?
                            net.minecraft.world.level.block.Blocks.GLASS:net.minecraft.world.level.block.Blocks.AIR);
                }
                player.setPos(h.absolutePos(new BlockPos(32,5,22)).getBottomCenter());
                level.addNewPlayer(player);player.setGameMode(GameType.CREATIVE);town.setOwnerId(player.getUUID());
                var first=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(25,4,26));
                var second=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(25,4,19));
                first.moveTo(h.absolutePos(new BlockPos(25,4,26)).getBottomCenter());
                second.moveTo(h.absolutePos(new BlockPos(25,4,19)).getBottomCenter());
                for(var r:List.of(first,second)) {
                    entities.add(r);r.getIdentity().setTownId(town.id());r.setNoAi(true);
                    r.getAttribute(Attributes.MAX_HEALTH).setBaseValue(200);r.setHealth(200);
                    r.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
                }
                net.minecraft.world.entity.monster.Witch[] witch={null};
                int i=0;
                for(var type: List.of(EntityType.WITCH,EntityType.EVOKER)) {
                    var spot=h.absolutePos(new BlockPos(20,4,i++==0?26:19));
                    var mob=HostileEncounters.recruit(level,spot,type);
                    h.assertTrue(mob!=null,"Vanilla caster allocation");
                    if(mob instanceof net.minecraft.world.entity.monster.Witch wh)witch[0]=wh;
                    mob.getRandom().setSeed(i==1?6621L:3417L);
                    mob.getPersistentData().putUUID("BmfHostileTown",town.id());
                    mob.getPersistentData().putUUID("BmfHostileTicket",ticket.id);
                    ticket.actors.put(mob.getUUID(),new HostileEncountersData.Actor(HostileEncountersData.Role.MERCENARY,spot));
                    h.assertTrue(level.addFreshEntity(mob),"Vanilla caster join");entities.add(mob);
                    var ward=i==1?first:second;
                    h.assertTrue(mob.distanceTo(ward)==5F && mob.hasLineOfSight(ward)
                            && level.noCollision(mob) && level.noCollision(ward),
                            "Fixture must start with clear sight, five blocks and unembedded actors");
                }
                long[] seen={-1,-1,-1};
                var potions=new java.util.HashSet<String>();
                observer[0] = () -> {
                    var wh=witch[0];
                    for(var bottle:level.getEntitiesOfClass(ThrownPotion.class,area)){
                        var content=bottle.getItem().get(DataComponents.POTION_CONTENTS);
                        if(content!=null)potions.add(content.potion().map(k->k.getRegisteredName()).orElse("custom"));
                    }
                    if(h.getTick()%100==10) {
                        var tar=wh.getTarget();
                        BmfTown.LOGGER.info("BMF_RAID_WITCH t={} eng={} removed={} loc={} victim={} victimHP={} target={} dist={} sees={} drinking={} goals={} kinds={} wardTown={}",
                                h.getTick(),HostileEncounters.engaged(level,town,ticket),wh.isRemoved(),wh.position(),
                                first.position(),first.getHealth(),tar==null?"none":tar.getType().toString(),
                                tar==null?-1:wh.distanceTo(tar),tar!=null&&wh.hasLineOfSight(tar),wh.isDrinkingPotion(),
                                wh.goalSelector.getAvailableGoals().stream().filter(g->g.isRunning()).map(g->g.getGoal().getClass().getSimpleName()).toList(),
                                potions,town.id().equals(first.getIdentity().townId()));
                    }
                    if(seen[0]<0 && !level.getEntitiesOfClass(Vex.class,area,v->HostileEncounters.isRaider(v)
                            && !ticket.actors.containsKey(v.getUUID())).isEmpty())seen[0]=h.getTick();
                    if(seen[1]<0 && !level.getEntitiesOfClass(ThrownPotion.class,area,p->{
                        var c=p.getItem().get(DataComponents.POTION_CONTENTS);
                        return p.getPersistentData().hasUUID("BmfHostileTicket") && c!=null && c.is(Potions.POISON);
                    }).isEmpty())seen[1]=h.getTick();
                    if(seen[2]<0 && first.hasEffect(MobEffects.POISON))seen[2]=h.getTick();
                    boolean ok=seen[0]>=0 && seen[1]>=0 && seen[2]>=0;
                    if(ok || h.getTick()>=710) {
                        BmfTown.LOGGER.info("BMF_RAID_CAST actual vanilla goals: vexTick={} poisonBottleTick={} landedPoisonTick={}",seen[0],seen[1],seen[2]);
                        observer[0] = null; end.run();
                        h.assertTrue(ok,"Missing actual casts/landings "+java.util.Arrays.toString(seen));
                        h.succeed();
                    }
                };
            } catch(RuntimeException | Error ex) {end.run();throw ex;}
        });
    }
}
