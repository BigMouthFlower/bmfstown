package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.profile.TraitType;
import com.bmf.bmfstown.network.RaidHudPackets;
import com.bmf.bmfstown.network.TributePackets;
import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.entity.projectile.EvokerFangs;
import net.minecraft.world.entity.projectile.ThrownPotion;
import net.minecraft.world.entity.raid.Raider;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.core.component.DataComponents;
import net.neoforged.neoforge.event.EventHooks;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.registration.ChannelAttributes;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class HostileEncounterAdversarialTests {
    private static final String ROOM = "fireworkstests.room13x6x11";

    private static Town town(GameTestHelper h) {
        var level = h.getLevel();
        var town = new Town(UUID.randomUUID(), "Hostile QA", "GameTest", level.dimension().location().toString(),
                h.absolutePos(new BlockPos(1, 0, 1)), h.absolutePos(new BlockPos(10, 5, 9)));
        TownSaveData.get(level).add(town);
        return town;
    }

    /** 夹具只准备起始状态与真实实体；付款、推进、打击全部经生产入口。 */
    private static HostileEncountersData.Ticket state(ServerLevel level, Town town, Mob mob,
                                                       HostileEncountersData.Role role) {
        var ticket = new HostileEncountersData.Ticket(UUID.randomUUID(), town.id(), UUID.randomUUID(), mob.blockPosition());
        ticket.remaining = 72_000L;
        var pos = mob.blockPosition();
        ticket.actors.put(mob.getUUID(), new HostileEncountersData.Actor(role, pos));
        mob.getPersistentData().putUUID("BmfHostileTown", town.id());
        mob.getPersistentData().putUUID("BmfHostileTicket", ticket.id);
        HostileEncountersData.get(level).tickets.put(town.id(), ticket);
        return ticket;
    }

    private static void cleanup(ServerLevel level, Town town, HostileEncountersData.Ticket ticket) {
        var data = HostileEncountersData.get(level);
        data.tickets.remove(town.id(), ticket);
        data.outcomes.remove(ticket.id);
        data.terms.remove(ticket.route);
        data.firstGameDay.remove(town.id());
        data.setDirty();
        TownSaveData.get(level).remove(town.id().toString(), null);
    }

    @GameTest(template = ROOM, batch = "hostileEncounterQA")
    public static void raidHudUsesDistinctClocks(GameTestHelper h) {
        var pos=net.minecraft.core.BlockPos.ZERO;
        var hudTown=new Town(UUID.randomUUID(),"HUD","owner","minecraft:overworld",pos,pos.above());
        UUID owner=UUID.randomUUID(), member=UUID.randomUUID(), stranger=UUID.randomUUID();
        h.assertTrue(hudTown.isMember(stranger) && !RaidHudSync.mayView(hudTown,stranger),"open workshop access must not leak raid feed");
        hudTown.setOwnerId(owner); hudTown.addMember(member,"member");
        h.assertTrue(!RaidHudSync.mayView(hudTown,owner),"historical creator must not bypass actual membership");
        hudTown.addMember(owner,"owner");
        h.assertTrue(RaidHudSync.mayView(hudTown,owner) && RaidHudSync.mayView(hudTown,member) && !RaidHudSync.mayView(hudTown,stranger),"owner and registered members only");
        hudTown.removeMember(member);
        h.assertTrue(!RaidHudSync.mayView(hudTown,member),"membership removed while online");
        var history=new HostileEncountersData();
        UUID ended=UUID.randomUUID();
        var paid=new HostileEncountersData.Outcome(hudTown.id(),"A","B","paid",160);
        history.outcomes.put(ended,paid);
        var access=h.getLevel().registryAccess();
        h.assertTrue(paid.equals(HostileEncountersData.load(history.save(new net.minecraft.nbt.CompoundTag(),access),access).outcomes.get(ended)),
                "payment result keeps original expiration after a restart");
        var id = UUID.randomUUID();
        var active = new com.bmf.bmfstown.network.RaidHudPackets.View(id,
                com.bmf.bmfstown.network.RaidHudPackets.State.BATTLE, "A", "B", 400, 7200, 2, true);
        var paused = new com.bmf.bmfstown.network.RaidHudPackets.View(id,
                com.bmf.bmfstown.network.RaidHudPackets.State.PAUSED_EMPTY, "A", "B", 400, 7200, 2, false);
        h.assertTrue(active.after(20)==380 && active.after(900)==0 && paused.after(900)==400, "active ticks, not calendar or wall time");
        var t = new HostileEncountersData.Ticket(id, UUID.randomUUID(), UUID.randomUUID(), net.minecraft.core.BlockPos.ZERO);
        long day = h.getLevel().getServer().overworld().getDayTime();
        t.deadline=day+72000;
        h.assertTrue(HostileEncounters.termsRemaining(h.getLevel(), t)==72000,"calendar deadline independent of battle time");
        var buf=new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        try {
            var demand = new RaidHudPackets.View(id,RaidHudPackets.State.DEMAND,"A","B",200,72000,0,true,"",
                    List.of(new RaidHudPackets.Cost("minecraft:bread",12)),new RaidHudPackets.Envoy(member,"Envoy","minecraft:overworld",pos));
            RaidHudPackets.View.CODEC.encode(buf,demand);
            h.assertTrue(demand.equals(RaidHudPackets.View.CODEC.decode(buf)),"envoy UUID, dimension, coordinates and actual terms survive transport");
            com.bmf.bmfstown.network.RaidHudPackets.View.CODEC.encode(buf,paused);
            h.assertTrue(com.bmf.bmfstown.network.RaidHudPackets.View.CODEC.decode(buf).equals(paused),"all fields round-trip");
        } finally { buf.release(); }
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "raidHudDelivery", timeoutTicks = 100)
    public static void raidHudReachesLocalPlayersAndWithdrawsOnLeave(GameTestHelper h) {
        var level = h.getLevel();
        var town = town(h);
        var ticket = new HostileEncountersData.Ticket(UUID.randomUUID(), town.id(), UUID.randomUUID(),
                h.absolutePos(new BlockPos(5, 1, 5)));
        ticket.phase = HostileEncountersData.Phase.WARNING;
        ticket.deadline = level.getServer().overworld().getDayTime() + 72_000L;
        ticket.warningDuration = 72_000L;
        HostileEncountersData.get(level).tickets.put(town.id(), ticket);
        var inside = h.absolutePos(new BlockPos(4, 1, 5)).getBottomCenter();
        var outside = h.absolutePos(new BlockPos(12, 1, 5)).getBottomCenter();
        boolean enabled = Config.FOREIGN_ALLOWED_HOSTILE.get();
        Config.FOREIGN_ALLOWED_HOSTILE.set(true);

        final HudProbe[] probes = new HudProbe[4];
        boolean[] closed = {false};
        Runnable release = () -> {
            if (closed[0]) return;
            closed[0] = true;
            Config.FOREIGN_ALLOWED_HOSTILE.set(enabled);
            for (var probe : probes) if (probe != null) probe.close();
            cleanup(level, town, ticket);
        };
        try {
            probes[0] = new HudProbe(level, inside, true);
            probes[1] = new HudProbe(level, outside, true);
            probes[2] = new HudProbe(level, outside, true);
            probes[3] = new HudProbe(level, inside, false);
            town.setOwnerId(probes[2].player.getUUID()); town.addMember(probes[2].player.getUUID(),"registered");

            var fake = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "hud-fake"));
            fake.moveTo(inside);
            var cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), "hud-spectator"), false);
            var spectator = new ServerPlayer(level.getServer(), level, cookie.gameProfile(), cookie.clientInformation()) {
                @Override public boolean isSpectator() { return true; }
            };
            spectator.setPos(inside);
            h.assertTrue(RaidHudSync.mayReceive(town, probes[0].player)
                            && !RaidHudSync.mayReceive(town, probes[1].player)
                            && RaidHudSync.mayReceive(town, probes[2].player),
                    "同维度在镇内的非成员可见，场外非成员不可见，镇主离镇仍可见");
            h.assertTrue(probes[0].player.connection.getConnection().isConnected(),
                    "模拟连接必须真实可用");
            h.assertTrue(!RaidHudSync.mayReceive(town, fake) && !RaidHudSync.mayReceive(town, spectator),
                    "假玩家与旁观者不能凭在镇内冒充本地接收者");
            var memberOnlyTown = new Town(UUID.randomUUID(), "Remote HUD", "owner", "minecraft:the_nether",
                    h.absolutePos(new BlockPos(1, 0, 1)), h.absolutePos(new BlockPos(10, 5, 9)));
            memberOnlyTown.setOwnerId(probes[2].player.getUUID()); memberOnlyTown.addMember(probes[2].player.getUUID(),"registered");
            var memberCookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), "remote-member"), false);
            var member = new ServerPlayer(level.getServer(), level, memberCookie.gameProfile(), memberCookie.clientInformation());
            member.setPos(inside);
            memberOnlyTown.addMember(member.getUUID(), "remote-member");
            h.assertTrue(!RaidHudSync.mayReceive(memberOnlyTown, probes[0].player),
                    "坐标相同但维度不同的非成员不得收到广播");
            h.assertTrue(RaidHudSync.mayReceive(memberOnlyTown, probes[2].player)
                            && RaidHudSync.mayReceive(memberOnlyTown, member),
                    "镇主与成员跨维度保留 HUD 可见");
            var disconnectedCookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), "hud-nochan"), false);
            var disconnected = new ServerPlayer(level.getServer(), level, disconnectedCookie.gameProfile(),
                    disconnectedCookie.clientInformation());
            var sample = new RaidHudPackets.View(ticket.id, RaidHudPackets.State.WARNING, town.name(), "", 10, 20, 0, true);
            h.assertTrue(!RaidHudPackets.send(disconnected, sample)
                            && !RaidHudPackets.send(probes[3].player, sample),
                    "无连接或无频道的玩家发送失败但不抛异常");
        } catch (RuntimeException error) {
            release.run();
            throw error;
        }

        atNextSyncBoundary(h, () -> {
            try {
                RaidHudSync.sync(level.getServer(), List.of(probes[0].player, probes[1].player,
                        probes[2].player, probes[3].player));
                h.assertTrue(probes[0].views.stream().anyMatch(v -> v.encounter().equals(ticket.id)
                                && v.state() == RaidHudPackets.State.WARNING)
                                && probes[2].views.stream().anyMatch(v -> v.encounter().equals(ticket.id)
                                && v.state() == RaidHudPackets.State.WARNING),
                        "在镇内的真实玩家与离镇镇主都收到备战倒计时");
                h.assertTrue(probes[1].views.stream().noneMatch(v -> v.encounter().equals(ticket.id))
                                && probes[3].views.stream().noneMatch(v -> v.encounter().equals(ticket.id)),
                        "场外非成员与无频道玩家不收到广播");
                probes[0].player.setPos(outside);
                h.assertTrue(!town.containsEntity(probes[0].player.blockPosition()), "玩家已走到镇外");
            } catch (RuntimeException error) {
                release.run();
                throw error;
            }
            atNextSyncBoundary(h, () -> {
                try {
                    RaidHudSync.sync(level.getServer(), List.of(probes[0].player, probes[1].player,
                            probes[2].player, probes[3].player));
                    h.assertTrue(probes[0].views.stream().anyMatch(v -> v.encounter().equals(ticket.id)
                                    && v.state() == RaidHudPackets.State.CLEAR),
                            "本地非成员离开城镇范围后撤回 HUD");
                    probes[0].player.setPos(inside);
                    h.assertTrue(town.containsEntity(probes[0].player.blockPosition()), "玩家回到镇内");
                } catch (RuntimeException error) {
                    release.run();
                    throw error;
                }
                atNextSyncBoundary(h, () -> {
                    try {
                        RaidHudSync.sync(level.getServer(), List.of(probes[0].player, probes[1].player,
                                probes[2].player, probes[3].player));
                        var last = probes[0].views.stream()
                                .filter(v -> v.encounter().equals(ticket.id))
                                .reduce((first, second) -> second).orElse(null);
                        h.assertTrue(last != null && last.state() == RaidHudPackets.State.WARNING,
                                "回镇后重新显示备战倒计时");
                    } finally {
                        release.run();
                    }
                    h.succeed();
                });
            });
        });
    }

    private static void atNextSyncBoundary(GameTestHelper h, Runnable action) {
        h.runAfterDelay(1, () -> {
            if (h.getLevel().getServer().overworld().getGameTime() % 5 == 0) action.run();
            else atNextSyncBoundary(h, action);
        });
    }

    /** 只在真实连接出站处截获 HUD 包的探针，不写入服务器或世界玩家列表。 */
    private static final class HudProbe implements AutoCloseable {
        final ServerPlayer player;
        final EmbeddedChannel channel;
        final List<RaidHudPackets.View> views = new ArrayList<>();

        HudProbe(ServerLevel level, Vec3 position, boolean supportsHud) {
            var cookie = CommonListenerCookie.createInitial(
                    new GameProfile(UUID.randomUUID(), "HudProbe"), false);
            this.player = new ServerPlayer(level.getServer(), level, cookie.gameProfile(), cookie.clientInformation());
            var connection = new Connection(PacketFlow.SERVERBOUND);
            this.channel = new EmbeddedChannel(connection);
            if (supportsHud) ChannelAttributes.getOrCreateAdHocChannels(connection).add(RaidHudPackets.View.TYPE.id());
            new ServerGamePacketListenerImpl(level.getServer(), connection, player, cookie) {
                @Override public void send(Packet<?> packet) {
                    if (packet instanceof ClientboundCustomPayloadPacket custom
                            && custom.payload() instanceof RaidHudPackets.View view) views.add(view);
                }
            };
            this.player.setPos(position);
        }

        @Override public void close() {
            channel.finishAndReleaseAll();
        }
    }

    @GameTest(template = ROOM, batch = "hostileEncounterQA")
    public static void refusingKeepsOriginalEnvoyAndCalendarDuringPursuit(GameTestHelper h) {
        var level = h.getLevel();
        var town = town(h);
        var envoy = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(5,1,5));
        envoy.setNoAi(true);
        var t = state(level,town,envoy,HostileEncountersData.Role.ENVOY);
        var w = ForeignVisitsData.get(level);
        var fid = t.route.faction();
        var place = new ForeignWorld.Place(fid, new ForeignGeography(town.dimension(),4100,4100,List.of(),List.of()),0,2,100,0);
        w.world.places.put(fid, place);
        w.factions.put(fid,new ForeignVisitsData.Faction(fid,"Envoy QA",UUID.randomUUID(),new net.minecraft.nbt.CompoundTag(),false));
        var player = new FeedbackPlayer(level,"envoy-pursuit");
        player.moveTo(h.absolutePos(new BlockPos(4,1,5)).getBottomCenter());
        town.setOwnerId(player.getUUID()); town.addMember(player.getUUID(),"member");
        var actor = envoy.getUUID();
        var world = level.getServer().overworld();
        long now=world.getDayTime();
        boolean enabled=Config.FOREIGN_ALLOWED_HOSTILE.get();
        try {
            Config.FOREIGN_ALLOWED_HOSTILE.set(true);
            t.deadline=now+72_000;
            t.expedition=ForeignWorld.startExpedition(level,fid,false);
            h.assertTrue(t.expedition!=null,"fixture has an active native lease");
            h.assertTrue(HostileEncounters.refuse(player,t.id)==0 && !envoy.isRemoved() && !envoy.isNoAi()
                    && level.getEntity(actor)==envoy,"refusal releases the original living entity for navigation");
            long deadline=t.deadline;
            h.assertTrue(t.phase==HostileEncountersData.Phase.WARNING && deadline==now+72_000
                    && !t.actors.containsKey(actor) && t.expedition==null,"warning starts at refusal independently of the physical journey");
            h.assertTrue(HostileEncounters.refuse(player,t.id)==1 && HostileEncounters.pay(player,t.id)==1,
                    "stale confirmation cannot refund, pay or modify the deadline");
            var home=w.world.returning.get(actor);
            h.assertTrue(home!=null && home.fleeing() && home.battle().equals(t.id),"return owns origin identity and event");
            var restored=new ForeignWorld();
            ForeignWorldStorage.read(restored, ForeignWorldStorage.write(w.world));
            h.assertTrue(restored.returning.containsKey(actor) && restored.returning.get(actor).battle().equals(t.id),
                    "return also survives a save/load without a loaded actor");
            world.setDayTime(now+12_000);
            var keepsake = new ItemStack(Items.EMERALD,3);
            keepsake.set(DataComponents.CUSTOM_NAME, Component.literal(actor.toString()));
            envoy.getInventory().setItem(0,keepsake);
            var damage=level.damageSources().genericKill();
            h.assertTrue(envoy.hurt(damage,10000) && envoy.isDeadOrDying(),"physical runner accepts real lethal damage, even without a resident player");
            h.assertTrue(!w.world.returning.containsKey(actor) && w.world.nativeDeaths.contains(actor) && place.population==99,
                    "accepted death charges original foreign population");
            var drops=level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,envoy.getBoundingBox().inflate(2),
                    item -> actor.toString().equals(item.getItem().getHoverName().getString()));
            h.assertTrue(drops.size()==1 && drops.get(0).getItem().getCount()==3 && envoy.getInventory().getItem(0).isEmpty(),
                    "three actual carried items dropped once, not synthesized as a murder reward");
            HostileEncounters.onDeathAccepted(envoy,damage);
            h.assertTrue(place.population==99 && t.deadline==deadline && HostileEncounters.termsRemaining(level,t)==60_000,
                    "a repeated receipt cannot debit twice or accelerate a refusal into a murder warning");
        } finally {
            world.setDayTime(now); Config.FOREIGN_ALLOWED_HOSTILE.set(enabled);
            cleanup(level,town,t); w.world.returning.remove(actor); w.world.nativeDeaths.remove(actor);
            w.world.places.remove(fid); w.factions.remove(fid); w.setDirty();
        }
        h.succeed();
    }

    private static final class FeedbackPlayer extends FakePlayer {
        private String actionbarKey;

        private FeedbackPlayer(ServerLevel level, String name) {
            super(level, new GameProfile(UUID.randomUUID(), name));
        }

        @Override public void displayClientMessage(Component message, boolean overlay) {
            if (overlay && message.getContents() instanceof TranslatableContents text) actionbarKey = text.getKey();
        }
    }

    @GameTest(template = ROOM, batch = "hostileEncounterQA")
    public static void enabledByDefaultAndExplicitOptOutExplainsEnvoy(GameTestHelper h) {
        h.assertTrue(Config.FOREIGN_ALLOWED_HOSTILE.getDefault(), "新配置应默认启用敌对外镇");
        var level = h.getLevel();
        var town = town(h);
        var envoy = h.spawn(EntityType.ZOMBIE, new BlockPos(5, 1, 5));
        envoy.setNoAi(true);
        var ticket = state(level, town, envoy, HostileEncountersData.Role.ENVOY);
        boolean enabled = Config.FOREIGN_ALLOWED_HOSTILE.get();
        try {
            var resident = new FeedbackPlayer(level, "envoy-member");
            var outsider = new FeedbackPlayer(level, "envoy-guest");
            for (var p : List.of(resident, outsider)) p.moveTo(h.absolutePos(new BlockPos(4, 1, 5)).getBottomCenter());
            town.setOwnerId(resident.getUUID());
            town.addMember(resident.getUUID(), resident.getName().getString());
            Config.FOREIGN_ALLOWED_HOSTILE.set(false);
            var click = new PlayerInteractEvent.EntityInteract(resident, InteractionHand.MAIN_HAND, envoy);
            HostileEncounters.envoyInteraction(click);
            h.assertTrue(click.isCanceled() && "gui.bmfstown.tribute.hostility_disabled".equals(resident.actionbarKey)
                    && HostileEncounters.refuse(resident, ticket.id) == 1,
                    "旧实例保持显式关闭，给合法成员准确原因，不允许直接拒绝");
            Config.FOREIGN_ALLOWED_HOSTILE.set(true);
            var denied = new PlayerInteractEvent.EntityInteract(outsider, InteractionHand.MAIN_HAND, envoy);
            HostileEncounters.envoyInteraction(denied);
            h.assertTrue(denied.isCanceled() && "gui.bmfstown.tribute.invalid".equals(outsider.actionbarKey)
                    && ticket.phase == HostileEncountersData.Phase.DEMAND
                    && ticket.actors.containsKey(envoy.getUUID()),
                    "启用后的权限提示和已存索求不变");
        } finally {
            Config.FOREIGN_ALLOWED_HOSTILE.set(enabled);
            cleanup(level, town, ticket);
        }
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "hostileEncounterQA")
    public static void realPayConsumesMixedSupplyAndCannotReplayAcrossPlayers(GameTestHelper h) {
        var level = h.getLevel();
        var town = town(h);
        var envoy = h.spawn(EntityType.ZOMBIE, new BlockPos(5, 1, 5));
        envoy.setNoAi(true);
        var ticket = state(level, town, envoy, HostileEncountersData.Role.ENVOY);
        ticket.goods.put(BuiltInRegistries.ITEM.getKey(Items.BREAD).toString(), 7);
        ticket.goods.put(BuiltInRegistries.ITEM.getKey(Items.IRON_INGOT).toString(), 2);

        var a = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "tribute-a"));
        var b = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "tribute-b"));
        var outsider = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "tribute-outsider"));
        for (var p : List.of(a, b, outsider)) p.moveTo(h.absolutePos(new BlockPos(4, 1, 5)).getBottomCenter());
        town.setOwnerId(a.getUUID());
        town.addMember(a.getUUID(), a.getName().getString());
        town.addMember(b.getUUID(), b.getName().getString());
        a.getInventory().setItem(0, new ItemStack(Items.BREAD, 3));
        b.getInventory().setItem(0, new ItemStack(Items.BREAD, 7));
        b.getInventory().setItem(1, new ItemStack(Items.IRON_INGOT, 2));
        var barrelAt = new BlockPos(7, 1, 6);
        h.setBlock(barrelAt, Blocks.BARREL);
        var loc = h.absolutePos(barrelAt);
        town.workshop().containers.add(loc.asLong());
        var box = (Container) level.getBlockEntity(loc);
        box.setItem(0, new ItemStack(Items.BREAD, 4));
        box.setItem(1, new ItemStack(Items.IRON_INGOT));
        boolean enabled = Config.FOREIGN_ALLOWED_HOSTILE.get();
        try {
            Config.FOREIGN_ALLOWED_HOSTILE.set(true);
            h.assertTrue(HostileEncounters.pay(outsider, ticket.id) == 1, "未入镇的旁人不能提交索求票");
            h.assertTrue(HostileEncounters.pay(a, ticket.id) == 3 && a.getInventory().getItem(0).getCount() == 3
                    && box.getItem(0).getCount() == 4 && box.getItem(1).getCount() == 1
                    && HostileEncountersData.get(level).tickets.get(town.id()) == ticket,
                    "真实付款中最后一项不足，不能扣前一项或结单");
            h.assertTrue(!HostileEncountersData.get(level).outcomes.containsKey(ticket.id),"no success HUD for failed payment");
            box.setItem(1, new ItemStack(Items.IRON_INGOT, 2));
            h.assertTrue(HostileEncounters.pay(a, ticket.id) == 0 && a.getInventory().getItem(0).isEmpty()
                    && box.getItem(0).isEmpty() && box.getItem(1).isEmpty(), "足额从背包和真实登记箱一次付齐");
            var ending=HostileEncountersData.get(level).outcomes.get(ticket.id);
            h.assertTrue(ending!=null && ending.result().equals("paid") && ending.until()==level.getGameTime()+160,
                    "actual successful payment creates a visible HUD outcome with a bounded lifetime");
            h.assertTrue(HostileEncounters.pay(a, ticket.id) == 1 && HostileEncounters.pay(b, ticket.id) == 1
                    && b.getInventory().getItem(0).getCount() == 7 && b.getInventory().getItem(1).getCount() == 2
                    && HostileEncountersData.get(level).terms.get(ticket.route).consecutive() == 1
                    && !HostileEncountersData.get(level).tickets.containsKey(town.id()),
                    "同票重放包括另一个仍持有确认页的成员，不能多扣或多推进紧接倍率");
        } finally {
            Config.FOREIGN_ALLOWED_HOSTILE.set(enabled);
            cleanup(level, town, ticket);
        }
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "hostileEncounterQA")
    public static void lastPlayerLeavingFreezesLoadedBattleAndBothRealDamageRoutes(GameTestHelper h) {
        var level = h.getLevel();
        var town = town(h);
        var attacker = h.spawn(EntityType.ZOMBIE, new BlockPos(5, 1, 5));
        attacker.setNoAi(true);
        var ward = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(6, 1, 5));
        ward.setNoAi(true);
        ward.getTraitState().setTraitForCommand(TraitType.DRUMMER);
        ward.getIdentity().setTownId(town.id());
        // 非入侵标记活体证明 GameTest 区仍在真实 tick，并非靠卸载解决。
        var witness = h.spawn(EntityType.COW, new BlockPos(7, 1, 6));
        witness.setNoAi(true);
        int witnessBefore = witness.tickCount;
        var within = h.absolutePos(new BlockPos(4, 1, 5)).getBottomCenter();
        var outside = h.absolutePos(new BlockPos(12, 1, 5)).getBottomCenter();
        var ticket = state(level, town, attacker, HostileEncountersData.Role.MERCENARY);
        ticket.phase = HostileEncountersData.Phase.BATTLE;
        ticket.remaining = 100;
        ticket.initial = 1;
        h.runAfterDelay(3, () -> {
            boolean enabled = Config.FOREIGN_ALLOWED_HOSTILE.get();
            var shot = new Arrow(EntityType.ARROW, level);
            // As in SpeechTests.Ear: use the actual ServerLevel player list without invoking an unnegotiated login.
            var cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), "RaidProbe"), false);
            var player = new ServerPlayer(level.getServer(), level, cookie.gameProfile(), cookie.clientInformation());
            var connection = new Connection(PacketFlow.SERVERBOUND);
            var channel = new EmbeddedChannel(connection);
            new ServerGamePacketListenerImpl(level.getServer(), connection, player, cookie) {
                @Override public void send(Packet<?> packet) { /* no client is attached to this fixture */ }
            };
            try {
                player.setPos(within);
                level.addNewPlayer(player);
                Config.FOREIGN_ALLOWED_HOSTILE.set(true);
                town.setOwnerId(player.getUUID()); town.addMember(player.getUUID(),"member");
                var tick = new LevelTickEvent.Post(() -> true, level);
                h.assertTrue(level.players().contains(player) && !player.isFakePlayer()
                        && HostileEncounters.engaged(level, town, ticket), "world player must engage without a synthetic eligibility override");
                HostileEncounters.tick(tick);
                ward.hurt(level.damageSources().mobAttack(attacker), 2.0F);
                h.assertTrue(ticket.remaining == 99 && ward.getHealth() < 20F && witness.tickCount > witnessBefore,
                        "正控：真实玩家在镇，生产推进，怪实际可以伤害，独立活体已模拟");
                shot.setOwner(attacker);
                shot.moveTo(attacker.position());
                h.assertTrue(level.addFreshEntity(shot), "正控：已在玩家离场前射出有效投射物");
                h.assertTrue(shot.getPersistentData().hasUUID("BmfHostileTicket"), "生产 join 监听器保存射出来源");

                player.setPos(outside);
                var previous = ticket.remaining;
                var health = ward.getHealth();
                var absorption = ward.getAbsorptionAmount();
                var roster = List.copyOf(ticket.actors.keySet());
                HostileEncounters.tick(tick);
                HostileEncounters.tick(tick);
                ward.invulnerableTime = 0;
                ward.hurt(level.damageSources().mobAttack(attacker), 3.0F);
                ward.invulnerableTime = 0;
                ward.hurt(level.damageSources().arrow(shot, attacker), 3.0F);
                h.assertTrue(level.players().contains(player) && !town.containsEntity(player.blockPosition())
                        && !HostileEncounters.engaged(level, town, ticket) && level.hasChunkAt(ticket.rally)
                        && level.hasChunkAt(attacker.blockPosition()) && level.getEntity(attacker.getUUID()) == attacker,
                        "末位玩家已出城，但战场实体在同一加载维度且仍存在");
                h.assertTrue(ticket.remaining == previous && roster.equals(List.copyOf(ticket.actors.keySet()))
                        && ward.getHealth() == health && ward.getAbsorptionAmount() == absorption,
                        "无人，原部队不刷新不步进，已在场近战与此前射出的真实伤害都拒绝");

                player.setPos(within);
                HostileEncounters.tick(tick);
                ward.invulnerableTime = 0;
                ward.hurt(level.damageSources().arrow(shot, attacker), 3.0F);
                h.assertTrue(ticket.remaining == previous - 1 && roster.equals(List.copyOf(ticket.actors.keySet()))
                        && ward.getHealth() < health, "原玩家回场，旧部队继续且真正弹射伤害恢复");

                ticket.remaining = 1;
                attacker.setTarget(ward);
                HostileEncounters.tick(tick);
                h.assertTrue(ticket.phase == HostileEncountersData.Phase.WITHDRAW && ticket.remaining == 400
                        && !ticket.won && attacker.getTarget() == null && attacker.targetSelector.getAvailableGoals().isEmpty(),
                        "倒计时到零转撤离，不虚构胜利且不再抢回攻击目标");
                var data = HostileEncountersData.get(level);
                var copy = HostileEncountersData.load(data.save(new net.minecraft.nbt.CompoundTag(), level.registryAccess()),
                        level.registryAccess()).tickets.get(town.id());
                h.assertTrue(copy.id.equals(ticket.id) && copy.phase == ticket.phase && copy.actors.equals(ticket.actors)
                        && copy.remaining == 400 && !copy.won, "撤离重载保持票据、队伍与时限");
                data.tickets.put(town.id(), copy);
                copy.remaining = 1;
                HostileEncounters.tick(tick);
                var rest = data.terms.get(ticket.route);
                HostileEncounters.tick(tick);
                h.assertTrue(!data.tickets.containsKey(town.id()) && attacker.isRemoved() && rest != null
                        && rest.equals(data.terms.get(ticket.route)) && rest.consecutive() == 0, "只收队休整一次");
                h.succeed();
            } finally {
                Config.FOREIGN_ALLOWED_HOSTILE.set(enabled);
                shot.discard();
                attacker.discard();
                level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
                channel.finishAndReleaseAll();
                cleanup(level, town, ticket);
            }
        });
    }

    @GameTest(template = ROOM, batch = "hostileEncounterQA")
    public static void tributeWireCarriesActualQuoteAndNoClientControlledPrice(GameTestHelper h) {
        var id = UUID.randomUUID();
        var buffer = Unpooled.buffer();
        try {
            var source = new ItemStack(Items.BREAD, 4);
            var page = new TributePackets.Page(id, List.of(new TributePackets.Line(source, 120, 18_000)), 61_002L);
            source.setCount(1);
            TributePackets.Page.CODEC.encode(buffer, page);
            var decoded = TributePackets.Page.CODEC.decode(buffer);
            h.assertTrue(decoded.ticket().equals(id) && decoded.remainingTicks() == 61_002L
                    && decoded.lines().getFirst().needed() == 120 && decoded.lines().getFirst().held() == 18_000
                    && decoded.lines().getFirst().type().is(Items.BREAD) && !buffer.isReadable(),
                    "票号、显示剩余刻、真实物料及大于一组的数值完整过协议");
            buffer.clear();
            TributePackets.Action.CODEC.encode(buffer, new TributePackets.Action(id, true));
            h.assertTrue(buffer.readableBytes() == 17 && TributePackets.Action.CODEC.decode(buffer).refuse()
                    && !buffer.isReadable(), "客户端仅给票号及操作，不能提供价格、身份、槽位或数量");
            buffer.clear();
            buffer.writeLong(id.getMostSignificantBits()).writeLong(id.getLeastSignificantBits()).writeLong(1).writeByte(65);
            boolean blocked = false;
            try { TributePackets.Page.CODEC.decode(buffer); }
            catch (DecoderException invalid) { blocked = true; }
            h.assertTrue(blocked, "超限物品列表必须拒绝解码");
        } finally {
            buffer.release();
        }
        h.succeed();
    }

    @GameTest(template = ROOM, batch = "hostileEncounterQA")
    public static void mixedRaidMembersJoinFightAndCannotOutliveTheirTicket(GameTestHelper h) {
        var level = h.getLevel();
        var town = town(h);
        var marker = h.spawn(EntityType.ZOMBIE, new BlockPos(2, 1, 2));
        marker.setNoAi(true);
        var ticket = state(level, town, marker, HostileEncountersData.Role.NATIVE);
        ticket.phase = HostileEncountersData.Phase.BATTLE;
        ticket.initial = 6;
        ticket.remaining = 12000;
        var expected = List.of(EntityType.RAVAGER, EntityType.EVOKER, EntityType.WITCH,
                EntityType.VINDICATOR, EntityType.PILLAGER);
        var squad = new java.util.ArrayList<Raider>();
        try {
            for (int i = 0; i < expected.size(); i++) {
                var loc = h.absolutePos(new BlockPos(3 + i % 3 * 3, 1, 4 + i / 3 * 3));
                Raider mob = HostileEncounters.recruit(level, loc, HostileEncounters.mercenaryType(4 - i));
                h.assertTrue(mob != null && mob.getType() == expected.get(i), "实际编组兵种错误 " + i);
                squad.add(mob);
                mob.getPersistentData().putUUID("BmfHostileTown", town.id());
                mob.getPersistentData().putUUID("BmfHostileTicket", ticket.id);
                ticket.actors.put(mob.getUUID(), new HostileEncountersData.Actor(HostileEncountersData.Role.MERCENARY, loc));
                h.assertTrue(level.addFreshEntity(mob) && !mob.canJoinRaid()
                        && !mob.targetSelector.getAvailableGoals().isEmpty() && !EventHooks.canEntityGrief(level, mob),
                        "混编成员不得转入村庄袭击、另行索敌或破坏地形 " + i);
            }
            var blocked = new BlockPos(8, 1, 2);
            h.setBlock(blocked.east(), Blocks.STONE);
            h.assertTrue(HostileEncounters.recruit(level, h.absolutePos(blocked), EntityType.RAVAGER) == null,
                    "窄小落点不得强塞劫掠兽");
            var evoker = squad.get(1);
            var summon = EntityType.VEX.create(level);
            summon.setOwner(evoker);
            summon.moveTo(evoker.position());
            h.assertTrue(level.addFreshEntity(summon) && HostileEncounters.isRaider(summon)
                    && !ticket.actors.containsKey(summon.getUUID()), "原版恼鬼绑定战局但不占用兵力名册");
            var fangs = new EvokerFangs(level, evoker.getX(), evoker.getY(), evoker.getZ(), 0, 0, evoker);
            var potion = new ThrownPotion(level, squad.get(2));
            potion.setItem(PotionContents.createItemStack(Items.SPLASH_POTION, Potions.POISON));
            h.assertTrue(level.addFreshEntity(fangs) && level.addFreshEntity(potion)
                    && potion.getItem().get(DataComponents.POTION_CONTENTS).is(Potions.POISON)
                    && fangs.getPersistentData().getUUID("BmfHostileTicket").equals(ticket.id)
                    && potion.getPersistentData().getUUID("BmfHostileTicket").equals(ticket.id),
                    "尖牙和药瓶必须跟随战局，不能留下离场后仍持续伤人的毒");
            // 原版盾反后即使原近战目标消失也会倒计时并击飞。用恢复事件重放两个阶段。
            var beast = (net.minecraft.world.entity.monster.Ravager) squad.getFirst();
            var rejoin = new net.neoforged.neoforge.event.entity.EntityJoinLevelEvent(beast, level, true);
            beast.handleEntityEvent((byte) 39);
            HostileEncounters.projectileJoin(rejoin);
            h.assertTrue(beast.getStunnedTick() == 40 && ticket.mutedRavagers.remove(beast.getUUID()),
                    "战斗重载不消除眩晕，必须安排首次可推进时补发");
            var pause = new net.neoforged.neoforge.event.tick.EntityTickEvent.Pre(beast);
            HostileEncounters.actorTick(pause);
            h.assertTrue(pause.isCanceled() && ticket.mutedRavagers.contains(beast.getUUID()) && beast.getStunnedTick() == 40, "暂停仅冻结倒计时，不消除眩晕");
            ticket.phase = HostileEncountersData.Phase.WITHDRAW;
            HostileEncounters.projectileJoin(rejoin);
            h.assertTrue(beast.getStunnedTick() == 0, "撤离必须停掉未结束的眩晕，不能再续接吼击");
            var saved = new net.minecraft.nbt.CompoundTag();
            beast.addAdditionalSaveData(saved);
            saved.putInt("RoarTick", 11);
            beast.readAdditionalSaveData(saved);
            h.assertTrue(beast.getRoarTick() == 11, "原版吼击待发的读档前置");
            HostileEncounters.projectileJoin(rejoin);
            h.assertTrue(beast.getRoarTick() == 0, "撤离重载不能保留原版吼击击飞");
            var clock = new TributePackets.RavagerClock(beast.getId(), beast.getUUID(), 0, 11);
            var bytes = Unpooled.buffer();
            try {
                TributePackets.RavagerClock.CODEC.encode(bytes, clock);
                h.assertTrue(clock.equals(TributePackets.RavagerClock.CODEC.decode(bytes)), "追踪者计时同步");
            } finally {
                bytes.release();
            }
            for (var effect : List.of(fangs, potion, summon)) {
                HostileEncounters.actorTick(new net.neoforged.neoforge.event.tick.EntityTickEvent.Pre(effect));
                h.assertTrue(effect.isRemoved(), "撤离时清理战局附属实体");
            }
            h.succeed();
        } finally {
            cleanup(level, town, ticket);
            squad.forEach(Entity::discard);
            marker.discard();
        }
    }

    @GameTest(template = ROOM, batch = "hostileCalendarQA")
    public static void ultimatumRunsOnWorldCalendarWithoutStartingOfflineBattle(GameTestHelper h) {
        var level = h.getLevel();
        var world = level.getServer().overworld();
        var town = town(h);
        var marker = h.spawn(EntityType.ZOMBIE, new BlockPos(5, 1, 5));
        marker.setNoAi(true);
        var ticket = state(level, town, marker, HostileEncountersData.Role.ENVOY);
        var data = HostileEncountersData.get(level);
        long now = world.getDayTime();
        ticket.deadline = now + 48_000L;
        boolean enabled = Config.FOREIGN_ALLOWED_HOSTILE.get();
        try {
            var saved = data.save(new net.minecraft.nbt.CompoundTag(), level.registryAccess());
            var restored = HostileEncountersData.load(saved, level.registryAccess()).tickets.get(town.id());
            h.assertTrue(restored != null && restored.deadline == ticket.deadline
                            && HostileEncounters.termsRemaining(level, restored) == 48_000L,
                    "真实期限按游戏日历、重载不丢");
            Config.FOREIGN_ALLOWED_HOSTILE.set(true);
            world.setDayTime(now + 72_000L);
            HostileEncounters.tick(new LevelTickEvent.Post(() -> true, level));
            h.assertTrue(ticket.phase == HostileEncountersData.Phase.WARNING
                            && HostileEncounters.termsRemaining(level, ticket) == 48_000L
                            && ticket.actors.isEmpty(), "离开时期限照走，超时后按准确时点留三天");
            world.setDayTime(now + 130_000L);
            HostileEncounters.tick(new LevelTickEvent.Post(() -> true, level));
            h.assertTrue(ticket.phase == HostileEncountersData.Phase.WARNING && ticket.actors.isEmpty(),
                    "警告已结束而无真玩家在场，即使区块在加载也不允许战斗");
            h.succeed();
        } finally {
            world.setDayTime(now);
            Config.FOREIGN_ALLOWED_HOSTILE.set(enabled);
            cleanup(level, town, ticket);
        }
    }

    @GameTest(template = ROOM, batch = "hostileEncounterQA")
    public static void unobservedEnvoyCannotDieInLoadedArena(GameTestHelper h) {
        var level = h.getLevel();
        var town = town(h);
        var envoy = h.spawn(EntityType.ZOMBIE, new BlockPos(5, 1, 5));
        envoy.setNoAi(true);
        var attacker = h.spawn(EntityType.ZOMBIE, new BlockPos(8, 1, 7));
        attacker.setNoAi(true);
        var ticket = state(level, town, envoy, HostileEncountersData.Role.ENVOY);
        boolean enabled = Config.FOREIGN_ALLOWED_HOSTILE.get();
        try {
            Config.FOREIGN_ALLOWED_HOSTILE.set(true);
            float before = envoy.getHealth();
            h.assertTrue(level.hasChunkAt(envoy.blockPosition()) && town.containsEntity(envoy.blockPosition()),
                    "无人条件独立于使者存在与真实区块加载");
            boolean hit = envoy.hurt(level.damageSources().mobAttack(attacker), 6F);
            h.assertTrue(!hit && envoy.getHealth() == before && ticket.actors.containsKey(envoy.getUUID()),
                    "现场没有真实玩家时，第三方近战不得扣血、移除使者或假结算");
            h.succeed();
        } finally {
            Config.FOREIGN_ALLOWED_HOSTILE.set(enabled);
            cleanup(level, town, ticket);
        }
    }
}
