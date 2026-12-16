package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModDataComponents;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.ModItems;
import com.bmf.bmfstown.book.BookContent;
import com.bmf.bmfstown.book.BookDraft;
import com.bmf.bmfstown.chronicle.Chronicle;
import com.bmf.bmfstown.chronicle.FriendLosses;
import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.entity.PracticeObserver;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.WorkMode;
import com.bmf.bmfstown.entity.domain.ResidentLedger;
import com.bmf.bmfstown.entity.profile.Perks;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.TraitType;
import net.minecraft.nbt.CompoundTag;
import com.bmf.bmfstown.entity.profile.SkillType;
import com.bmf.bmfstown.town.GraveyardData;
import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/** 运行于 NeoForge 的死亡分支回归。仅短时监听指定实例，不能拦截同批其他用例。 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class AcceptedDeathTests {
    private static final String ROOM = "fireworkstests.room13x6x11";

    private static Resident resident(GameTestHelper h, int x) {
        Resident r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(x, 1, 3));
        r.setNoAi(true);
        var traits = new CompoundTag();
        traits.putBoolean("LegacyDispositionMigrated", true);
        r.getTraitState().loadFrom(traits);
        r.getStatus().setAxis(PersonalityAxis.WARLIKE, 100);
        r.getStatus().setAxis(PersonalityAxis.HOPE, 50);
        return r;
    }

    private static int kills(Resident r) {
        return r.getLedger().get(ResidentLedger.Keys.MOBS_KILLED);
    }

    private static int quota(Resident r) {
        var counts = r.getStatus().save().getCompound("EventCounters");
        if (counts.getInt("KILL") != 0) throw new IllegalStateException("撤销的额外击杀反应不能再写入");
        return counts.getInt("DEATH_NEARBY");
    }

    public static void cancelOnly(LivingEntity victim, EventPriority priority, Runnable action) {
        Consumer<LivingDeathEvent> cancel = event -> {
            if (event.getEntity() == victim) event.setCanceled(true);
        };
        NeoForge.EVENT_BUS.addListener(priority, LivingDeathEvent.class, cancel);
        try {
            action.run();
        } finally {
            NeoForge.EVENT_BUS.unregister(cancel);
        }
    }

    private static int dropped(Resident victim) {
        return victim.level().getEntitiesOfClass(ItemEntity.class, victim.getBoundingBox().inflate(2),
                        entity -> entity.getItem().is(Items.POTATO))
                .stream().mapToInt(entity -> entity.getItem().getCount()).sum();
    }

    private static Resident apprentice(GameTestHelper h, Resident mentor, UUID town) {
        Resident scholar = resident(h, 5);
        scholar.getIdentity().setTownId(town);
        scholar.getIdentity().setProfession(ProfessionType.SCHOLAR);
        scholar.setWorkMode(WorkMode.WRITE, null, null);
        scholar.syncClient();
        ItemStack wip = new ItemStack(ModItems.WRITING_BOOK.get());
        wip.set(ModDataComponents.BOOK_CONTENT.get(), BookContent.startWriting(town, "作者",
                new BookDraft.Perk("test_warrior", "warrior", 0, 30), 24).withProgressAdded(12));
        scholar.setWritingBook(wip);
        h.assertTrue(PracticeObserver.assignMentor(scholar, mentor), "见习前置条件");
        return scholar;
    }

    private static int practices(Resident scholar) {
        var draft = scholar.getWritingBook().get(ModDataComponents.BOOK_CONTENT.get()).draft();
        return ((BookDraft.Perk) draft).practiceCount();
    }

    @GameTest(template = ROOM)
    public static void canceledDeathHasNoSideEffectsAndAcceptedDeathRunsOnce(GameTestHelper h) {
        var level = h.getLevel();
        UUID town = UUID.randomUUID();
        Resident killer = resident(h, 2);
        killer.getIdentity().setProfession(ProfessionType.WARRIOR);
        killer.getIdentity().setTownId(town);
        killer.syncClient();
        Resident scholar = apprentice(h, killer, town);
        Resident victim = resident(h, 3);
        victim.getIdentity().setTownId(town);
        victim.getInventory().setItem(0, new ItemStack(Items.POTATO, 7));
        Resident friend = ModEntities.RESIDENT.get().create(level); // 不进图，走延迟获知。
        friend.getIdentity().setTownId(town);
        Friendships bonds = Friendships.get(level);
        bonds.record(level, friend, victim, 99L, true);
        bonds.record(level, victim, friend, 100L, true);
        bonds.record(level, friend, victim, 101L, true);
        bonds.record(level, victim, friend, 102L, true);
        h.assertTrue(bonds.areFriends(victim.getUUID(), friend.getUUID()), "好友前置条件");
        Resident observer = resident(h, 6);
        observer.getTraitState().setTraitForCommand(TraitType.CRUEL);
        observer.getStatus().setMood(50);
        var damage = level.damageSources().mobAttack(killer);
        int beforeXp = killer.getGrowth().skillXp(SkillType.COMBAT);
        String key = "death:" + victim.getUUID();
        for (var priority : List.of(EventPriority.HIGHEST, EventPriority.LOWEST)) {
            victim.setHealth(10F);
            victim.invulnerableTime = 0;
            cancelOnly(victim, priority, () -> victim.hurt(damage, 1000F));
            h.assertTrue(victim.getHealth() == 0F && victim.getInventory().getItem(0).getCount() == 7
                    && dropped(victim) == 0 && GraveyardData.get(level).find(victim.getUUID()) == null
                    && !Chronicle.has(level, town, key) && observer.getMood() == 50
                    && FriendLosses.testOnlyPendingCount(level, friend.getUUID()) == 0
                    && kills(killer) == 0 && practices(scholar) == 0
                    && killer.getGrowth().skillXp(SkillType.COMBAT) == beforeXp, "取消死亡不应产生副作用：" + priority);
        }
        victim.die(damage);
        int firstMood = observer.getMood();
        int firstXp = killer.getGrowth().skillXp(SkillType.COMBAT);
        victim.die(damage);
        h.assertTrue(victim.getInventory().getItem(0).isEmpty() && dropped(victim) == 7
                && GraveyardData.get(level).find(victim.getUUID()) != null && Chronicle.has(level, town, key)
                && FriendLosses.testOnlyPendingCount(level, friend.getUUID()) == 1
                && firstMood > 50 && observer.getMood() == firstMood
                && kills(killer) == 1 && practices(scholar) == 1
                && firstXp > beforeXp && killer.getGrowth().skillXp(SkillType.COMBAT) == firstXp,
                "确认后仅掉落、登记、排队、目击、增长、见习一次");
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void executeTotemAndConfirmedKill(GameTestHelper h) {
        var level = h.getLevel();
        Resident killer = resident(h, 2);
        killer.getTraitState().setTraitForCommand(TraitType.CRUEL);
        killer.getIdentity().setProfession(ProfessionType.WARRIOR);
        killer.getGrowth().setPerkChoice(ProfessionType.WARRIOR, Perks.NODE_LEGENDARY, "execute");
        var target = h.spawn(EntityType.COW, new BlockPos(3, 1, 3));
        target.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
        float[] amount = {0F};
        Consumer<LivingIncomingDamageEvent> capture = event -> {
            if (event.getEntity() == target) amount[0] = event.getAmount();
        };
        NeoForge.EVENT_BUS.addListener(LivingIncomingDamageEvent.class, capture);
        long time = level.getDayTime();
        try {
            level.setDayTime(time + 77 * 24000L);
            killer.getRandom().setSeed(4096L);
            boolean hit = killer.doHurtTarget(target);
            h.assertTrue(hit && amount[0] == 1000F && target.isAlive() && target.getOffhandItem().isEmpty()
                    && kills(killer) == 0 && quota(killer) == 0,
                    "斩杀命中但图腾救活不能记击杀");
            target.invulnerableTime = 0;
            target.removeAllEffects();
            killer.getRandom().setSeed(4096L);
            amount[0] = 0F;
            h.assertTrue(killer.doHurtTarget(target) && amount[0] == 1000F && !target.isAlive()
                    && kills(killer) == 1 && quota(killer) == 1, "真斩杀只记一次");
        } finally {
            level.setDayTime(time);
            NeoForge.EVENT_BUS.unregister(capture);
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void normalMeleeRequiresAcceptedDeathAndIndirectCreditStaysSeparate(GameTestHelper h) {
        var level = h.getLevel();
        Resident killer = resident(h, 2);
        var target = h.spawn(EntityType.COW, new BlockPos(3, 1, 3));
        killer.getTraitState().setTraitForCommand(TraitType.CRUEL);
        h.assertTrue(killer.doHurtTarget(target) && target.isAlive() && kills(killer) == 0
                && quota(killer) == 0, "普通非致死命中");
        target.setHealth(0.1F);
        target.invulnerableTime = 0;
        cancelOnly(target, EventPriority.LOWEST, () -> killer.doHurtTarget(target));
        h.assertTrue(target.getHealth() == 0F && kills(killer) == 0
                && quota(killer) == 0, "死亡取消后只剩零血也不能记杀");
        var other = h.spawn(EntityType.COW, new BlockPos(4, 1, 3));
        other.hurt(level.damageSources().indirectMagic(target, killer), 1000F);
        h.assertTrue(kills(killer) == 1 && quota(killer) == 1,
                "非战士间接击杀有战绩，也只产生一次附近目击");
        target.setHealth(0.1F);
        target.invulnerableTime = 0;
        h.assertTrue(killer.doHurtTarget(target) && kills(killer) == 2 && quota(killer) == 2,
                "下一次真实近战死亡照常计战绩和附近目击，不另加近战效果");
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void nestedAttackOnlyConsumesItsOwnReceipt(GameTestHelper h) {
        Resident killer = resident(h, 2);
        killer.getTraitState().setTraitForCommand(TraitType.CRUEL);
        killer.getIdentity().setProfession(ProfessionType.WARRIOR);
        killer.getGrowth().setPerkChoice(ProfessionType.WARRIOR, Perks.NODE_LEGENDARY, "execute");
        var outer = h.spawn(EntityType.COW, new BlockPos(3, 1, 3));
        var inner = h.spawn(EntityType.COW, new BlockPos(4, 1, 3));
        outer.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
        inner.setHealth(0.1F);
        Consumer<LivingIncomingDamageEvent> nested = event -> {
            if (event.getEntity() == outer) {
                h.assertTrue(event.getAmount() == 1000F, "外层须实际触发斩杀");
                killer.getRandom().setSeed(4096L);
                h.assertTrue(killer.doHurtTarget(inner), "嵌套打击必须命中");
            }
        };
        NeoForge.EVENT_BUS.addListener(LivingIncomingDamageEvent.class, nested);
        try {
            killer.getRandom().setSeed(4096L);
            h.assertTrue(killer.doHurtTarget(outer) && outer.isAlive() && !inner.isAlive()
                    && kills(killer) == 1 && quota(killer) == 1, "内层击杀不能让图腾救活的外层重复记账");
        } finally {
            NeoForge.EVENT_BUS.unregister(nested);
        }
        outer.removeAllEffects();
        outer.invulnerableTime = 0;
        killer.getRandom().setSeed(4096L);
        h.assertTrue(killer.doHurtTarget(outer) && !outer.isAlive() && kills(killer) == 2
                && quota(killer) == 2,
                "第二次独立击杀仍应正常入账");
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void nearbyDeathJoyDoesNotAddSeparateKillReward(GameTestHelper h) {
        Resident aggressive = resident(h, 2);
        Resident cruel = resident(h, 7);
        cruel.getTraitState().setTraitForCommand(TraitType.CRUEL);
        cruel.getStatus().setAxis(PersonalityAxis.WARLIKE, 0);
        var first = h.spawn(EntityType.COW, new BlockPos(3, 1, 3));
        first.setHealth(0.1F);
        var second = h.spawn(EntityType.COW, new BlockPos(8, 1, 3));
        second.setHealth(0.1F);
        h.assertTrue(aggressive.doHurtTarget(first) && kills(aggressive) == 1 && quota(aggressive) == 0,
                "攻击性满格但没有残暴：实际击杀保留战绩，不给击杀反应");
        h.assertTrue(quota(cruel) == 1 && cruel.doHurtTarget(second) && kills(cruel) == 1 && quota(cruel) == 2,
                "温和但残暴：目击别人和本人击杀各一次，只有附近死亡反应");
        second.die(h.getLevel().damageSources().mobAttack(cruel));
        h.assertTrue(kills(cruel) == 1 && quota(cruel) == 2, "重复死亡调用不重复给战绩和心情");
        h.succeed();
    }

    /** 真 ServerPlayer.die 分支，内存连接且不加入玩家列表；不替代有客户端的联机验收。 */
    @GameTest(template = ROOM)
    public static void serverPlayerDeathCancellationAndRearm(GameTestHelper h) {
        var level = h.getLevel();
        var cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), "BmfProbe"), false);
        var player = new ServerPlayer(level.getServer(), level, cookie.gameProfile(), cookie.clientInformation());
        var connection = new Connection(PacketFlow.SERVERBOUND);
        var channel = new EmbeddedChannel(connection);
        new ServerGamePacketListenerImpl(level.getServer(), connection, player, cookie);
        Resident killer = resident(h, 2);
        var damage = level.damageSources().mobAttack(killer);
        try {
            player.setHealth(0F);
            cancelOnly(player, EventPriority.LOWEST, () -> player.die(damage));
            h.assertTrue(kills(killer) == 0, "取消玩家死亡不可结算");
            player.die(damage);
            player.die(damage);
            h.assertTrue(kills(killer) == 1, "玩家同次死亡只结算一次");
            player.setHealth(20F);
            player.setHealth(0F);
            player.die(damage);
            h.assertTrue(kills(killer) == 2, "玩家同实例重新恢复生命后可再次结算");
        } finally {
            channel.finishAndReleaseAll();
        }
        h.succeed();
    }
}
