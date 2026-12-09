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
 * 剑盾术的观测节奏与自身冷却回退、盾阵战术的放弃攻击与格挡击退 I。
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
        arrow.setDeltaMovement(0.0D, 0.0D, 0.2D); // 从北向南飞向战士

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
        arrow.setDeltaMovement(0.0D, 0.0D, 0.2D);

        helper.assertTrue(!WarriorShieldCombat.suppressesMelee(warrior, owner),
                "没有可用盾牌时御矢术不应压制普通近战");
        WarriorShieldCombat.tick(warrior);
        helper.assertTrue(!warrior.isUsingItem(), "没有盾牌时不能凭空举盾");
        helper.succeed();
    }

    @GameTest(template = ROOM)
    public static void swordShieldUsesObservedCadenceWithOwnCooldownFallback(GameTestHelper helper) {
        Resident warrior = warrior(helper, new BlockPos(4, 1, 5));
        warrior.getKnowledge().forceLearn(SpecialBookRegistry.SHIELD_SWORD_AND_SHIELD_ID);
        Zombie enemy = helper.spawn(EntityType.ZOMBIE, new BlockPos(4, 1, 7));
        enemy.setNoAi(true);

        // 没有观测：回退到原版 Goal 自身攻击冷却，不应主动持盾。
        helper.assertTrue(!WarriorShieldCombat.shouldHoldSwordShield(warrior, enemy, 200L),
                "没有可靠观测时应按自身攻击间隔出手");

        // 三个等间隔出手（100/120/140）→ 两次重复间隔，允许预测下一击在 160。
        WarriorShieldCombat.observeEnemyAttack(warrior, enemy, 100L);
        WarriorShieldCombat.observeEnemyAttack(warrior, enemy, 120L);
        WarriorShieldCombat.observeEnemyAttack(warrior, enemy, 140L);
        helper.assertTrue(!WarriorShieldCombat.shouldHoldSwordShield(warrior, enemy, 145L),
                "距离下一击还有 15 tick 时应放盾反击");
        helper.assertTrue(WarriorShieldCombat.shouldHoldSwordShield(warrior, enemy, 155L),
                "距离下一击只剩 5 tick 时应持盾等待格挡");

        // 间隔忽长忽短：不可靠，回退自身攻击间隔。
        Resident unstable = warrior(helper, new BlockPos(8, 1, 5));
        unstable.getKnowledge().forceLearn(SpecialBookRegistry.SHIELD_SWORD_AND_SHIELD_ID);
        Zombie unstableEnemy = helper.spawn(EntityType.ZOMBIE, new BlockPos(8, 1, 7));
        unstableEnemy.setNoAi(true);
        WarriorShieldCombat.observeEnemyAttack(unstable, unstableEnemy, 100L);
        WarriorShieldCombat.observeEnemyAttack(unstable, unstableEnemy, 110L);
        WarriorShieldCombat.observeEnemyAttack(unstable, unstableEnemy, 190L);
        helper.assertTrue(!WarriorShieldCombat.shouldHoldSwordShield(unstable, unstableEnemy, 195L),
                "间隔不一致时应回退到自身攻击间隔，不强行预测");
        helper.succeed();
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

        // 对照：剑盾术没有观测时按原版节奏出手，并正常消耗冷却。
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
        helper.assertTrue(enemy.getHealth() < baseline, "就绪且无可靠观测时应立即反击");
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

    private static Resident warrior(GameTestHelper helper, BlockPos pos) {
        Resident resident = helper.spawn(ModEntities.RESIDENT.get(), pos);
        resident.setNoAi(true);
        resident.getIdentity().setProfession(ProfessionType.WARRIOR);
        // 档案快照驱动 getProfession/攻击距离；测试里手动改 Identity 后同步一次。
        resident.syncClient();
        return resident;
    }
}
