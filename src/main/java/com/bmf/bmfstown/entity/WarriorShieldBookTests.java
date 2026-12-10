package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.book.SpecialBookRegistry;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 战士盾牌知识书第一批 GameTest（2026-12-09）。
 *
 * <p>覆盖本批范围：战士/已学/单选槽门槛、御矢术的在途弹射物举盾与朝向、
 * 剑盾术的攻击优先与冷却举盾、盾阵战术的放弃攻击与格挡击退 I。
 * 箭矢改道/拦截属于第二阶段，本文件不验证。
 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class WarriorShieldBookTests {

    private static final String ROOM = "fireworkstests.room13x6x11";

    @GameTest(template = ROOM)
    public static void shieldBooksRequireWarriorLearnedAndEquipped(GameTestHelper helper) {
        Resident nonWarrior = helper.spawn(ModEntities.RESIDENT.get(), new BlockPos(2, 1, 2));
        nonWarrior.setNoAi(true);
        nonWarrior.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        nonWarrior.getKnowledge().forceLearn(SpecialBookRegistry.SHIELD_SWORD_AND_SHIELD_ID);
        Zombie first = helper.spawn(EntityType.ZOMBIE, new BlockPos(2, 1, 4));
        first.setNoAi(true);
        nonWarrior.setTarget(first);
        first.setTarget(nonWarrior);
        WarriorShieldCombat.tick(nonWarrior);
        helper.assertTrue(!nonWarrior.isUsingItem(), "非战士即使已学盾牌书也不应举盾");

        Resident warrior = warrior(helper, new BlockPos(6, 1, 5));
        warrior.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        warrior.getKnowledge().forceLearn(SpecialBookRegistry.SHIELD_FORMATION_ID);
        Zombie second = helper.spawn(EntityType.ZOMBIE, new BlockPos(6, 1, 7));
        second.setNoAi(true);
        warrior.setTarget(second);
        second.setTarget(warrior);

        warrior.getKnowledge().unequip();
        WarriorShieldCombat.tick(warrior);
        helper.assertTrue(!warrior.isUsingItem(), "已学但未选中时不应举盾");

        // 盾阵在战斗中无条件举盾，适合验证「战士 / 已学 / 当前选中」门槛。
        warrior.getKnowledge().equip(SpecialBookRegistry.SHIELD_FORMATION_ID);
        WarriorShieldCombat.tick(warrior);
        helper.assertTrue(warrior.isUsingItem() && warrior.getUseItem().is(Items.SHIELD),
                "战士已学且选中盾牌书时应真实进入举盾使用状态");
        helper.succeed();
    }

    @GameTest(template = ROOM)
    public static void missileGuardRaisesShieldForFlightThreatThenResumes(GameTestHelper helper) {
        Resident warrior = warrior(helper, new BlockPos(4, 1, 5));
        warrior.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        warrior.getKnowledge().forceLearn(SpecialBookRegistry.SHIELD_MISSILE_GUARD_ID);

        Zombie owner = helper.spawn(EntityType.ZOMBIE, new BlockPos(1, 1, 1));
        owner.setNoAi(true);
        var arrow = helper.spawn(EntityType.ARROW, new BlockPos(4, 1, 2));
        arrow.setOwner(owner);
        arrow.setNoGravity(true);
        arrow.setDeltaMovement(0.0D, 0.0D, 0.5D); // 从北向南飞向战士

        WarriorShieldCombat.tick(warrior);
        helper.assertTrue(warrior.isUsingItem() && warrior.getUseItem().is(Items.SHIELD),
                "在途敌对弹射物应触发御矢术举盾");
        helper.assertTrue(Math.abs(Math.abs(Mth.wrapDegrees(warrior.getYRot())) - 180.0F) < 20.0F,
                "来袭箭矢来自北侧，原版偏航角应朝 -Z（约 ±180）");

        helper.runAfterDelay(6, () -> {
            helper.assertTrue(warrior.isBlocking(), "举盾满原版 5 tick 后应进入格挡状态");
            arrow.discard();
            WarriorShieldCombat.tick(warrior);
            helper.assertTrue(!warrior.isUsingItem(), "威胁解除后应放下盾牌恢复战斗");
            helper.succeed();
        });
    }

    @GameTest(template = ROOM)
    public static void missileGuardDoesNotSuppressWithoutShield(GameTestHelper helper) {
        Resident warrior = warrior(helper, new BlockPos(4, 1, 5));
        warrior.getKnowledge().forceLearn(SpecialBookRegistry.SHIELD_MISSILE_GUARD_ID);
        Zombie owner = helper.spawn(EntityType.ZOMBIE, new BlockPos(1, 1, 1));
        owner.setNoAi(true);
        var arrow = helper.spawn(EntityType.ARROW, new BlockPos(4, 1, 2));
        arrow.setOwner(owner);
        arrow.setNoGravity(true);
        arrow.setDeltaMovement(0.0D, 0.0D, 0.5D);

        helper.assertTrue(!WarriorShieldCombat.suppressesMelee(warrior, owner),
                "没有可用盾牌时御矢术不应压制普通近战");
        WarriorShieldCombat.tick(warrior);
        helper.assertTrue(!warrior.isUsingItem(), "没有盾牌时不能凭空举盾");
        helper.succeed();
    }

    @GameTest(template = ROOM)
    public static void missileGuardCachesHitsAndMissesPerWarriorPerTick(GameTestHelper h) {
        Resident r = warrior(h, new BlockPos(4, 1, 5));
        r.getKnowledge().forceLearn(SpecialBookRegistry.SHIELD_MISSILE_GUARD_ID);
        r.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        Zombie owner = h.spawn(EntityType.ZOMBIE, new BlockPos(1, 1, 1)); owner.setNoAi(true);
        h.assertTrue(WarriorShieldCombat.suppressionLookTarget(r) == null, "初次扫描应为空");
        var arrow = h.spawn(EntityType.ARROW, new BlockPos(4, 1, 2));
        arrow.setOwner(owner); arrow.setNoGravity(true); arrow.setDeltaMovement(0, 0, 0.55);
        h.assertTrue(WarriorShieldCombat.suppressionLookTarget(r) == null
                        && !WarriorShieldCombat.suppressesMelee(r, owner), "同刻空结果应复用");
        // 同一刻另一名战士尚未扫描，应独立看见同一条射线，不能复用第一人的空结果。
        Resident second = warrior(h, new BlockPos(4, 1, 5));
        second.setPos(r.getX()+0.2, r.getY(), r.getZ());
        second.getKnowledge().forceLearn(SpecialBookRegistry.SHIELD_MISSILE_GUARD_ID);
        second.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        h.assertTrue(WarriorShieldCombat.suppressionLookTarget(second) == arrow, "不同战士的扫描缓存必须隔离");
        h.runAfterDelay(1, () -> {
            h.assertTrue(WarriorShieldCombat.suppressionLookTarget(r) == arrow
                            && WarriorShieldCombat.suppressesMelee(r, owner), "下一刻应发现逼近的弹射物并优先压制近战");
            arrow.discard();
            h.assertTrue(WarriorShieldCombat.suppressionLookTarget(r) == null, "移除的弹射物不能续盾");
            h.succeed();
        });
    }

    @GameTest(template = ROOM)
    public static void missileGuardWaitsForBowDrawAndBuffersLostAim(GameTestHelper h) {
        Resident r = warrior(h, new BlockPos(5, 1, 7));
        r.getKnowledge().forceLearn(SpecialBookRegistry.SHIELD_MISSILE_GUARD_ID);
        r.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        var shooter = h.spawn(EntityType.SKELETON, new BlockPos(5, 1, 2));
        shooter.setNoAi(true);
        shooter.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
        shooter.setTarget(r); shooter.setYRot(180); shooter.setYHeadRot(0); shooter.setXRot(0);
        shooter.startUsingItem(net.minecraft.world.InteractionHand.MAIN_HAND);
        WarriorShieldCombat.tick(r);
        h.assertTrue(!r.isUsingItem(), "不能在开始张弓时过早举盾");
        h.runAfterDelay(11, () -> {
            WarriorShieldCombat.tick(r);
            h.assertTrue(r.isUsingItem(), "正常持续瞄准达到10刻后应举盾");
            shooter.setYHeadRot(180); shooter.setXRot(0);
        });
        h.runAfterDelay(20, () -> {
            WarriorShieldCombat.tick(r);
            h.assertTrue(r.isUsingItem(), "9刻短暂偏离不应收盾");
        });
        h.runAfterDelay(22, () -> {
            WarriorShieldCombat.tick(r);
            h.assertTrue(!r.isUsingItem(), "超过10刻缓冲仍未瞄准应释放盾牌");
            h.succeed();
        });
    }

    @GameTest(template = ROOM)
    public static void missileGuardWaitsForCrossbowAndReactsToChargedBow(GameTestHelper h) {
        Resident r = warrior(h, new BlockPos(5, 1, 7));
        r.getKnowledge().forceLearn(SpecialBookRegistry.SHIELD_MISSILE_GUARD_ID);
        r.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        var shooter = h.spawn(EntityType.PILLAGER, new BlockPos(5, 1, 2));
        shooter.setNoAi(true);
        ItemStack x = new ItemStack(Items.CROSSBOW);
        shooter.setItemSlot(EquipmentSlot.MAINHAND, x);
        shooter.setTarget(r); shooter.setYRot(180); shooter.setYHeadRot(0); shooter.setXRot(0);
        shooter.startUsingItem(net.minecraft.world.InteractionHand.MAIN_HAND);
        h.runAfterDelay(9, () -> {
            WarriorShieldCombat.tick(r);
            h.assertTrue(!r.isUsingItem(), "普通弩未蓄至15刻不应过早防御");
        });
        h.runAfterDelay(16, () -> {
            WarriorShieldCombat.tick(r);
            h.assertTrue(r.isUsingItem(), "普通弩持续瞄准达15刻应举盾");
            shooter.setTarget(null); WarriorShieldCombat.tick(r);
            h.assertTrue(!r.isUsingItem(), "明确撤销战斗目标应立即结束缓冲");
            shooter.stopUsingItem();
            x.set(net.minecraft.core.component.DataComponents.CHARGED_PROJECTILES,
                    net.minecraft.world.item.component.ChargedProjectiles.of(new ItemStack(Items.ARROW)));
        });
        h.runAfterDelay(17, () -> {
            shooter.setTarget(r); shooter.setYHeadRot(0);
            WarriorShieldCombat.tick(r);
            h.assertTrue(r.isUsingItem(), "已经上膛且瞄准的弩应即刻举盾");
            h.succeed();
        });
    }

    @GameTest(template = ROOM)
    public static void missileGuardAccountsForQuickChargeThree(GameTestHelper h) {
        Resident r = warrior(h, new BlockPos(5, 1, 7));
        r.getKnowledge().forceLearn(SpecialBookRegistry.SHIELD_MISSILE_GUARD_ID);
        r.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        var shooter = h.spawn(EntityType.PILLAGER, new BlockPos(5, 1, 2)); shooter.setNoAi(true);
        ItemStack x = new ItemStack(Items.CROSSBOW);
        x.enchant(h.getLevel().registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT)
                .getOrThrow(net.minecraft.world.item.enchantment.Enchantments.QUICK_CHARGE), 3);
        shooter.setItemSlot(EquipmentSlot.MAINHAND, x);
        shooter.setTarget(r); shooter.setYRot(180); shooter.setYHeadRot(0); shooter.setXRot(0);
        shooter.startUsingItem(net.minecraft.world.InteractionHand.MAIN_HAND);
        int charge = net.minecraft.world.item.CrossbowItem.getChargeDuration(x, shooter);
        h.assertTrue(charge < 15, "使用原版附魔后的真实蓄力时间");
        WarriorShieldCombat.tick(r);
        h.assertTrue(!r.isUsingItem(), "快速装填III仍不用从第0刻就举盾");
        h.runAfterDelay(charge - 5, () -> {
            WarriorShieldCombat.tick(r);
            h.assertTrue(r.isUsingItem(), "快速装填应提前，不能等普通弩15刻阈值");
        });
        h.runAfterDelay(charge + 1, () -> {
            h.assertTrue(r.isBlocking(), "蓄满时应已达到原版格挡启动时间");
            h.succeed();
        });
    }

    @GameTest(template = ROOM, timeoutTicks = 240)
    public static void missileGuardBlocksActualPillagerAiShot(GameTestHelper h) {
        naturalPillagerShot(h, false);
    }

    @GameTest(template = ROOM, timeoutTicks = 240)
    public static void missileGuardBlocksActualQuickChargePillagerAiShot(GameTestHelper h) {
        naturalPillagerShot(h, true);
    }

    private static void naturalPillagerShot(GameTestHelper h, boolean quick) {
        Resident r = warrior(h, new BlockPos(5, 1, 7));
        r.getKnowledge().forceLearn(SpecialBookRegistry.SHIELD_MISSILE_GUARD_ID);
        ItemStack shield = new ItemStack(Items.SHIELD);
        r.setItemSlot(EquipmentSlot.OFFHAND, shield);
        var p = h.spawn(EntityType.PILLAGER, new BlockPos(5, 1, 2));
        p.setYRot(180); p.setYHeadRot(180); // 让原版 AI 自己转头、装填、瞄准并射出。
        ItemStack crossbow = new ItemStack(Items.CROSSBOW);
        if (quick) crossbow.enchant(h.getLevel().registryAccess()
                .lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT)
                .getOrThrow(net.minecraft.world.item.enchantment.Enchantments.QUICK_CHARGE), 2);
        p.setItemSlot(EquipmentSlot.MAINHAND, crossbow);
        p.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED).setBaseValue(0);
        p.setTarget(r);
        boolean[] observed = {false, false, false};
        h.onEachTick(() -> {
            WarriorShieldCombat.tick(r); // NoAI 守卫只驱动真实盾决策；弩手完整执行原版 AI。
            observed[0] |= p.isUsingItem() && p.getTicksUsingItem() > 0;
            observed[1] |= net.minecraft.world.item.CrossbowItem.isCharged(p.getMainHandItem());
            observed[2] |= r.isBlocking();
        });
        h.succeedWhen(() -> {
            h.assertTrue(observed[0] && observed[1] && observed[2], "未完整观察自然装填、上膛、守卫举盾");
            h.assertTrue(shield.getDamageValue() > 0, "尚未挡到掠夺者真实射出的弩箭");
        });
    }

    @GameTest(template = ROOM)
    public static void missileGuardRejectsLateAndMissesThenGuardsApproachingFlight(GameTestHelper h) {
        Resident r = warrior(h, new BlockPos(5, 1, 7));
        r.getKnowledge().forceLearn(SpecialBookRegistry.SHIELD_MISSILE_GUARD_ID);
        r.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        var owner = h.spawn(EntityType.ZOMBIE, new BlockPos(3, 1, 2)); owner.setNoAi(true);
        var p = h.spawn(EntityType.ARROW, new BlockPos(5, 1, 2));
        p.setOwner(owner); p.setNoGravity(true); p.setDeltaMovement(0, 0, 0.2);
        WarriorShieldCombat.tick(r);
        h.assertTrue(!r.isUsingItem(), "按速度预计二十余刻后才命中，不应过早举盾");
        h.runAfterDelay(1, () -> {
            p.setDeltaMovement(0.7, 0, 0);
            WarriorShieldCombat.tick(r);
            h.assertTrue(!r.isUsingItem(), "横向掠过而非射入碰撞箱的不算威胁");
        });
        h.runAfterDelay(2, () -> {
            p.setPos(r.getX(), r.getY()+0.5, r.getZ()-5);
            p.setDeltaMovement(0, 0, 0.85);
            WarriorShieldCombat.tick(r);
            h.assertTrue(r.isUsingItem(), "相同距离的快速正面箭应按预计命中时间举盾");
            h.succeed();
        });
    }

    @GameTest(template = ROOM)
    public static void shieldFacingAfterVanillaControlsPreservesVanillaArc(GameTestHelper h) {
        Resident r = warrior(h, new BlockPos(5, 1, 5));
        r.getKnowledge().forceLearn(SpecialBookRegistry.SHIELD_FORMATION_ID);
        r.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        var front = h.spawn(EntityType.ZOMBIE, new BlockPos(5, 1, 2)); front.setNoAi(true);
        var rear = h.spawn(EntityType.ZOMBIE, new BlockPos(5, 1, 8)); rear.setNoAi(true);
        r.setTarget(front); WarriorShieldCombat.tick(r);
        h.runAfterDelay(7, () -> {
            r.setYHeadRot(0); // 模拟走路控制器把头部重新拉回 +Z
            r.tickHeadTurn(0, 0);
            h.assertTrue(r.isDamageSourceBlocked(r.damageSources().mobAttack(front)), "控制器完成后正面仍可格挡");
            h.assertTrue(!r.isDamageSourceBlocked(r.damageSources().mobAttack(rear)), "没有扩大原版格挡角度");
            h.succeed();
        });
    }

    @GameTest(template = ROOM)
    public static void formationGuardStaysWithNearAllyAndCanEscortThem(GameTestHelper h) {
        Resident r = warrior(h, new BlockPos(4, 1, 4));
        r.getKnowledge().forceLearn(SpecialBookRegistry.SHIELD_FORMATION_ID);
        r.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        Resident ally = warrior(h, new BlockPos(5, 1, 4));
        java.util.UUID town = java.util.UUID.randomUUID();
        r.getIdentity().setTownId(town); ally.getIdentity().setTownId(town);
        Zombie enemy = h.spawn(EntityType.ZOMBIE, new BlockPos(9, 1, 4)); enemy.setNoAi(true);
        r.setTarget(enemy); enemy.setTarget(ally);
        var goal = new WarriorShieldCombat.ShieldAwareMeleeAttackGoal(r, 1.0D, true);
        goal.tick(); WarriorShieldCombat.tick(r);
        h.assertTrue(r.isUsingItem() && r.getNavigation().isDone(), "在同伴身边不追离保护圈");
        ally.setPos(r.getX(), r.getY(), r.getZ()+4.5);
        // 生成的 NoAI 假人尚无落地物理 tick；原版 GroundPathNavigation 不为悬空实体创建路径。
        r.setOnGround(true);
        goal.tick();
        h.assertTrue(!r.getNavigation().isDone(), "受护同伴移动后应带盾跟进，而不是原地禁行");
        h.assertTrue(r.isUsingItem(), "护卫寻路不应取消盾牌");
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void formationSuppressesAttackWithoutSpendingCooldown(GameTestHelper helper) {
        Resident warrior = warrior(helper, new BlockPos(4, 1, 5));
        warrior.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        warrior.getKnowledge().forceLearn(SpecialBookRegistry.SHIELD_FORMATION_ID);
        Zombie enemy = helper.spawn(EntityType.ZOMBIE, new BlockPos(5, 1, 5));
        enemy.setNoAi(true);
        warrior.setTarget(enemy);
        enemy.setTarget(warrior);

        var goal = new WarriorShieldCombat.ShieldAwareMeleeAttackGoal(warrior, 1.0D, true);
        float baseline = enemy.getHealth();
        goal.checkAndPerformAttack(enemy);
        helper.assertTrue(enemy.getHealth() == baseline, "盾阵战术应放弃主动攻击");
        helper.assertTrue(goal.cooldownTicks() == 0, "被策略拦下时不应消耗攻击冷却");
        helper.assertTrue(warrior.isUsingItem() && warrior.getUseItem().is(Items.SHIELD),
                "盾阵战术在战斗中应持续举盾");

        // 对照：剑盾术按原版自身攻击冷却出手，并正常消耗冷却。
        Resident sword = warrior(helper, new BlockPos(2, 1, 8));
        sword.getKnowledge().forceLearn(SpecialBookRegistry.SHIELD_SWORD_AND_SHIELD_ID);
        Zombie target = helper.spawn(EntityType.ZOMBIE, new BlockPos(3, 1, 8));
        target.setNoAi(true);
        sword.setTarget(target);
        var swordGoal = new WarriorShieldCombat.ShieldAwareMeleeAttackGoal(sword, 1.0D, true);
        float before = target.getHealth();
        swordGoal.checkAndPerformAttack(target);
        helper.assertTrue(target.getHealth() < before, "门禁放行后应正常命中");
        helper.assertTrue(swordGoal.cooldownTicks() > 0, "正常出手应消耗原版攻击冷却");
        helper.succeed();
    }

    @GameTest(template = ROOM)
    public static void formationBlockAppliesKnockbackOne(GameTestHelper helper) {
        Resident warrior = warrior(helper, new BlockPos(4, 1, 5));
        warrior.getKnowledge().forceLearn(SpecialBookRegistry.SHIELD_FORMATION_ID);
        Zombie enemy = helper.spawn(EntityType.ZOMBIE, new BlockPos(6, 1, 5));
        enemy.setNoAi(true);

        WarriorShieldCombat.onBlock(warrior, enemy);
        // 原版击退 I 的额外冲量是 0.5，不是 1.0（Player/LivingEntity 传参口径）。
        helper.assertTrue(Math.abs(enemy.getDeltaMovement().horizontalDistance() - 0.5D) < 0.05D,
                "盾阵成功格挡近战后应额外施加击退 I 等效强度 0.5");

        Resident sword = warrior(helper, new BlockPos(4, 1, 2));
        sword.getKnowledge().forceLearn(SpecialBookRegistry.SHIELD_SWORD_AND_SHIELD_ID);
        Zombie other = helper.spawn(EntityType.ZOMBIE, new BlockPos(6, 1, 2));
        other.setNoAi(true);
        WarriorShieldCombat.onBlock(sword, other);
        helper.assertTrue(other.getDeltaMovement().horizontalDistance() < 0.05D,
                "非盾阵书不应获得额外格挡击退");
        helper.succeed();
    }

    @GameTest(template = ROOM)
    public static void formationShieldValidatorTracksActualUse(GameTestHelper helper) {
        Resident warrior = warrior(helper, new BlockPos(4, 1, 5));
        warrior.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        warrior.getKnowledge().forceLearn(SpecialBookRegistry.SHIELD_FORMATION_ID);
        Zombie enemy = helper.spawn(EntityType.ZOMBIE, new BlockPos(6, 1, 5));
        enemy.setNoAi(true);
        warrior.setTarget(enemy);
        enemy.setTarget(warrior);

        WarriorShieldCombat.tick(warrior);
        helper.assertTrue(WarriorShieldCombat.isActiveFormationShield(warrior),
                "盾阵举盾且手持与实际使用一致时应通过验证");
        warrior.stopUsingItem();
        helper.assertTrue(!WarriorShieldCombat.isActiveFormationShield(warrior),
                "停止使用后不应再算可用盾阵");

        WarriorShieldCombat.tick(warrior);
        helper.assertTrue(WarriorShieldCombat.isActiveFormationShield(warrior), "战斗中应重新举盾");

        ItemStack replacement = new ItemStack(Items.SHIELD);
        warrior.setItemSlot(EquipmentSlot.OFFHAND, replacement);
        helper.assertTrue(!WarriorShieldCombat.isActiveFormationShield(warrior),
                "盾牌被换掉后旧的使用实例不能继续算作可用举盾");
        WarriorShieldCombat.tick(warrior);
        helper.assertTrue(WarriorShieldCombat.isActiveFormationShield(warrior)
                        && warrior.getUseItem() == replacement,
                "同一 tick 应停止旧使用并以新盾牌重新开始");
        helper.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 220)
    public static void axeBlockDisablesShieldFor100Ticks(GameTestHelper helper) {
        Resident warrior = warrior(helper, new BlockPos(4, 1, 5));
        warrior.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        warrior.getKnowledge().forceLearn(SpecialBookRegistry.SHIELD_FORMATION_ID);
        Zombie enemy = helper.spawn(EntityType.ZOMBIE, new BlockPos(6, 1, 5));
        enemy.setNoAi(true);
        enemy.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_AXE));
        warrior.setTarget(enemy);
        enemy.setTarget(warrior);

        WarriorShieldCombat.tick(warrior);
        helper.assertTrue(WarriorShieldCombat.isActiveFormationShield(warrior), "测试前应处于可用举盾态");

        // 真实的原版格挡回调（而非直接调 onBlock）：斧头应触发破盾。
        warrior.blockUsingShield(enemy);
        helper.assertTrue(!warrior.isUsingItem() && !WarriorShieldCombat.isActiveFormationShield(warrior),
                "斧头格挡后应停止举盾并进入禁用期");

        WarriorShieldCombat.tick(warrior);
        helper.assertTrue(!warrior.isUsingItem(), "100 tick 禁用期内自动状态机不得重新举盾");
        helper.assertTrue(!WarriorShieldCombat.suppressesMelee(warrior, enemy),
                "斧头禁盾期间盾阵不应卡住普通近战");

        helper.runAfterDelay(101, () -> {
            WarriorShieldCombat.tick(warrior);
            helper.assertTrue(WarriorShieldCombat.isActiveFormationShield(warrior),
                    "100 tick 禁用期结束后应恢复自动举盾");
            helper.succeed();
        });
    }

    @GameTest(template = ROOM)
    public static void swordShieldHoldsDuringOwnCooldownWithoutShieldStillAttacks(GameTestHelper helper) {
        Resident warrior = warrior(helper, new BlockPos(4, 1, 5));
        warrior.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        warrior.getKnowledge().forceLearn(SpecialBookRegistry.SHIELD_SWORD_AND_SHIELD_ID);
        Zombie enemy = helper.spawn(EntityType.ZOMBIE, new BlockPos(5, 1, 5));
        enemy.setNoAi(true);
        warrior.setTarget(enemy);
        enemy.setTarget(warrior);

        var goal = new WarriorShieldCombat.ShieldAwareMeleeAttackGoal(warrior, 1.0D, true);
        float baseline = enemy.getHealth();
        goal.checkAndPerformAttack(enemy);
        helper.assertTrue(enemy.getHealth() < baseline, "就绪时应立即反击");
        helper.assertTrue(goal.cooldownTicks() > 0, "反击后进入自身攻击冷却");

        WarriorShieldCombat.tick(warrior);
        helper.assertTrue(warrior.isUsingItem() && warrior.getUseItem().is(Items.SHIELD),
                "自身冷却中且敌人在近战距离内应举盾");

        // 对照：没有可用盾牌时剑盾术保持普通攻击。
        Resident bare = warrior(helper, new BlockPos(2, 1, 8));
        bare.getKnowledge().forceLearn(SpecialBookRegistry.SHIELD_SWORD_AND_SHIELD_ID);
        Zombie bareTarget = helper.spawn(EntityType.ZOMBIE, new BlockPos(3, 1, 8));
        bareTarget.setNoAi(true);
        bare.setTarget(bareTarget);
        var bareGoal = new WarriorShieldCombat.ShieldAwareMeleeAttackGoal(bare, 1.0D, true);
        float bareBaseline = bareTarget.getHealth();
        bareGoal.checkAndPerformAttack(bareTarget);
        helper.assertTrue(bareTarget.getHealth() < bareBaseline,
                "没有盾牌时剑盾术不应压制普通近战");
        helper.succeed();
    }

    @GameTest(template = ROOM)
    public static void formationResumesOrdinaryMeleeAfterLosingShield(GameTestHelper h) {
        Resident r = warrior(h, new BlockPos(4, 1, 4));
        r.getKnowledge().forceLearn(SpecialBookRegistry.SHIELD_FORMATION_ID);
        r.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
        r.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        Resident ally = warrior(h, new BlockPos(4, 1, 5));
        java.util.UUID town = java.util.UUID.randomUUID();
        r.getIdentity().setTownId(town);
        ally.getIdentity().setTownId(town);
        Zombie enemy = h.spawn(EntityType.ZOMBIE, new BlockPos(5, 1, 4));
        enemy.setNoAi(true);
        r.setTarget(enemy);
        enemy.setTarget(ally);
        var goal = new WarriorShieldCombat.ShieldAwareMeleeAttackGoal(r, 1.0D, true);
        float before = enemy.getHealth();
        goal.tick();
        WarriorShieldCombat.tick(r);
        h.assertTrue(r.isUsingItem() && before == enemy.getHealth(), "有盾时仍护卫近处队友");

        r.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
        WarriorShieldCombat.tick(r);
        h.assertTrue(!r.isUsingItem(), "盾被取走时清理举盾状态");
        h.assertTrue(!WarriorShieldCombat.suppressesMelee(r, enemy), "无盾时近战门禁应放行");
        h.assertTrue(!WarriorShieldCombat.suppressesDirectAttack(r, enemy), "直接攻击也不能被无盾盾阵压制");
        goal.tick();
        h.assertTrue(enemy.getHealth() < before, "近处友军不得让失盾战士停在护卫逻辑中");

        r.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        WarriorShieldCombat.tick(r);
        h.assertTrue(WarriorShieldCombat.suppressesMelee(r, enemy) && r.isUsingItem(), "补盾后恢复盾阵防御");
        h.succeed();
    }

    private static Resident warrior(GameTestHelper helper, BlockPos pos) {
        Resident resident = helper.spawn(ModEntities.RESIDENT.get(), pos);
        resident.setNoAi(true);
        resident.getIdentity().setProfession(ProfessionType.WARRIOR);
        // 档案快照驱动 getProfession/攻击距离；测试里手动改 Identity 后同步一次。
        resident.syncClient();
        return resident;
    }
}
