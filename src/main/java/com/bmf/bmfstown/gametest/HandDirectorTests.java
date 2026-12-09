package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.entity.HandDirector;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.TauntManager;
import com.bmf.bmfstown.entity.WeaponPref;
import com.bmf.bmfstown.entity.domain.JobState;
import com.bmf.bmfstown.entity.profile.Perks;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.menu.ResidentMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.component.Unbreakable;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 手装导演 GameTest（决策 #49）：
 * 装填/卸载往返、附魔感知选武器（亡灵杀手打僵尸加分）、
 * 偏好类别过滤与回落（无该类别 → 全背包最高伤害）、工具也算武器、
 * 进食收尾不再恢复原主手（主手清空交导演——导演体系的核心契约）。
 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false) // 复用现有结构文件（不带小写类名前缀）
public class HandDirectorTests {

    @GameTest(template = "fireworkstests.room13x6x11")
    public static void residentCombatWearsWeaponsAndArmor(GameTestHelper helper) {
        Resident attacker = spawnResident(helper, new BlockPos(3, 1, 3));
        Resident defender = spawnResident(helper, new BlockPos(3, 1, 5));
        ItemStack sword = new ItemStack(Items.IRON_SWORD);
        sword.setDamageValue(sword.getMaxDamage() - 2);
        attacker.setItemSlot(EquipmentSlot.MAINHAND, sword);
        ItemStack helmet = new ItemStack(Items.IRON_HELMET);
        helmet.setDamageValue(helmet.getMaxDamage() - 1);
        defender.setItemSlot(EquipmentSlot.HEAD, helmet);
        ItemStack armor = new ItemStack(Items.IRON_CHESTPLATE);
        armor.set(DataComponents.UNBREAKABLE, new Unbreakable(true));
        defender.setItemSlot(EquipmentSlot.CHEST, armor);
        ItemStack boots = new ItemStack(Items.IRON_BOOTS);
        defender.setItemSlot(EquipmentSlot.FEET, boots);

        defender.setInvulnerable(true);
        helper.assertTrue(!attacker.doHurtTarget(defender) && sword.getDamageValue() == sword.getMaxDamage() - 2,
                "无效攻击不消耗武器耐久");
        defender.setInvulnerable(false);
        helper.assertTrue(attacker.doHurtTarget(defender), "首次攻击应该命中");
        helper.assertTrue(sword.getDamageValue() == sword.getMaxDamage() - 1, "剑命中消耗一点");
        helper.assertTrue(defender.getItemBySlot(EquipmentSlot.HEAD).isEmpty(), "最后一点耐久耗尽时头盔破坏");
        helper.assertTrue(boots.getDamageValue() == 1 && armor.getDamageValue() == 0,
                "承伤磨损普通防具并保留不可破坏防具");
        defender.invulnerableTime = 0;
        helper.assertTrue(attacker.doHurtTarget(defender) && attacker.getMainHandItem().isEmpty(),
                "武器用尽时从实际手槽移除");

        var target = helper.spawn(EntityType.PIG, new BlockPos(4, 1, 3));
        target.setNoAi(true);
        ItemStack axe = new ItemStack(Items.IRON_AXE);
        attacker.setItemSlot(EquipmentSlot.MAINHAND, axe);
        helper.assertTrue(attacker.doHurtTarget(target) && axe.getDamageValue() == 2,
                "斧伤害沿用原版物品的两点消耗");

        ItemStack enchanted = new ItemStack(Items.IRON_SWORD);
        enchanted.enchant(helper.getLevel().registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                .getOrThrow(Enchantments.UNBREAKING), 10);
        attacker.setItemSlot(EquipmentSlot.MAINHAND, enchanted);
        for (int i = 0; i < 12; i++) {
            target.invulnerableTime = 0;
            target.setHealth(target.getMaxHealth());
            helper.assertTrue(attacker.doHurtTarget(target), "附魔武器应正常命中");
        }
        helper.assertTrue(enchanted.getDamageValue() < 12, "耐久附魔应抵消部分消耗");
        helper.succeed();
    }

    @GameTest(template = "fireworkstests.room13x6x11")
    public static void residentBlocksAndBreaksShield(GameTestHelper helper) {
        Resident resident = spawnResident(helper, new BlockPos(4, 1, 5));
        var front = helper.spawn(EntityType.ZOMBIE, new BlockPos(4, 1, 7));
        var rear = helper.spawn(EntityType.ZOMBIE, new BlockPos(4, 1, 3));
        front.setNoAi(true);
        rear.setNoAi(true);
        resident.setYRot(0);
        resident.setYHeadRot(0);
        resident.setXRot(0);
        ItemStack shield = new ItemStack(Items.SHIELD);
        resident.setItemSlot(EquipmentSlot.OFFHAND, shield);
        // 第二批起举盾由战士盾牌知识书驱动；用盾阵战术保证战斗中持续举盾，
        // 从而沿用原版格挡与耐久路径（剑盾术在没有观测时按自身节奏出刀）。
        resident.getIdentity().setProfession(ProfessionType.WARRIOR);
        resident.syncClient();
        resident.getKnowledge().forceLearn(
                com.bmf.bmfstown.book.SpecialBookRegistry.SHIELD_FORMATION_ID);
        resident.setTarget(front);
        front.setTarget(resident);
        tickCombatMethod(resident, "tickCombatShield");
        helper.runAfterDelay(7, () -> {
            resident.setYRot(0);
            resident.setYHeadRot(0);
            helper.assertTrue(resident.isBlocking(), "敌人索敌后副手应进入原版格挡状态");
            float health = resident.getHealth();
            resident.hurt(resident.damageSources().mobAttack(front), 2.0F);
            helper.assertTrue(shield.getDamageValue() == 0 && resident.getHealth() == health,
                    "轻击可格挡且不磨损盾牌");
            resident.invulnerableTime = 0;
            resident.hurt(resident.damageSources().mobAttack(rear), 5.0F);
            helper.assertTrue(shield.getDamageValue() == 0 && resident.getHealth() < health,
                    "背后来袭不会计入盾牌格挡");
            resident.invulnerableTime = 0;
            resident.hurt(resident.damageSources().mobAttack(front), 5.0F);
            helper.assertTrue(shield.getDamageValue() == 6, "格挡五点伤害消耗六点耐久");
            shield.setDamageValue(shield.getMaxDamage() - 1);
            resident.invulnerableTime = 0;
            resident.hurt(resident.damageSources().mobAttack(front), 5.0F);
            helper.assertTrue(resident.getOffhandItem().isEmpty() && !resident.isUsingItem(),
                    "盾牌破坏应清空副手并立即结束使用状态");
            helper.succeed();
        });
    }

    @GameTest(template = "smoketests.empty3x3x3")
    public static void shiftClickRoutesEquipmentToOnePreferredSlot(GameTestHelper helper) {
        Resident resident = spawnResident(helper, new BlockPos(2, 1, 2));
        var player = helper.makeMockPlayer(GameType.SURVIVAL);
        var menu = new ResidentMenu(1, player.getInventory(), resident);
        for (Item item : new Item[]{Items.CHAINMAIL_HELMET, Items.ELYTRA, Items.SHIELD, Items.MACE,
                Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_AXE, Items.PAPER}) {
            int from = ResidentMenu.PLAYER_INV_START;
            menu.getSlot(from).set(new ItemStack(item));
            helper.assertTrue(!menu.quickMoveStack(player, from).isEmpty() && !menu.getSlot(from).hasItem(),
                    "快捷转移应从玩家背包取走 " + item);
        }
        helper.assertTrue(resident.getItemBySlot(EquipmentSlot.HEAD).is(Items.CHAINMAIL_HELMET)
                        && resident.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)
                        && resident.getOffhandItem().is(Items.SHIELD) && resident.getMainHandItem().is(Items.MACE),
                "当前装备留在对应的槽位");
        helper.assertTrue(resident.getItemBySlot(EquipmentSlot.LEGS).isEmpty()
                        && resident.getItemBySlot(EquipmentSlot.FEET).isEmpty(),
                "装备不应溢到其他空装备槽");
        for (Item item : new Item[]{Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_AXE, Items.PAPER}) {
            helper.assertTrue(resident.getInventory().hasAnyOf(java.util.Set.of(item)),
                    "对应槽已占或是普通物品，应放入镇民背包 " + item);
        }
        helper.succeed();
    }

    @GameTest(template = "fireworkstests.room13x6x11")
    public static void tauntWaitsForValidEnemyInRange(GameTestHelper helper) {
        Resident resident = spawnResident(helper, new BlockPos(1, 1, 1));
        resident.getGrowth().setPerkChoice(ProfessionType.WARRIOR, Perks.NODE_LEGENDARY, "taunt");
        var distant = helper.spawn(EntityType.ZOMBIE, new BlockPos(12, 1, 9));
        distant.setNoAi(true);
        var dead = helper.spawn(EntityType.ZOMBIE, new BlockPos(2, 1, 1));
        dead.hurt(helper.getLevel().damageSources().generic(), 100);
        helper.assertTrue(!dead.isAlive(), "测试场景必须包含躺在范围内的死怪");
        resident.setTarget(distant);
        tickCombatMethod(resident, "tickActivePerks");
        helper.assertTrue(!TauntManager.isTaunted(distant), "范围外的敌人不能触发嘲讽");
        helper.assertTrue(!TauntManager.isTaunted(dead), "范围内的死怪不能触发嘲讽");
        distant.setPos(Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(3, 1, 1))));
        tickCombatMethod(resident, "tickActivePerks");
        helper.assertTrue(TauntManager.isTaunted(distant) && distant.getTarget() == resident,
                "敌人入范围后应当立刻触发嘲讽");
        var next = helper.spawn(EntityType.ZOMBIE, new BlockPos(3, 1, 2));
        tickCombatMethod(resident, "tickActivePerks");
        helper.assertTrue(!TauntManager.isTaunted(next), "成功施放后仍应保留原冷却");
        helper.succeed();
    }

    private static void tickCombatMethod(Resident resident, String methodName) {
        try {
            var method = Resident.class.getDeclaredMethod(methodName);
            method.setAccessible(true);
            method.invoke(resident);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("无法推进战斗状态 " + methodName, e);
        }
    }

    private static Resident spawnResident(GameTestHelper helper, BlockPos rel) {
        Resident r = helper.spawn(ModEntities.RESIDENT.get(), rel);
        r.setNoAi(true);
        return r;
    }

    /** 给镇民背包塞一格物品（ResidentInventory 行优先 3×9，下标即格号）。 */
    private static void bag(Resident r, int slot, ItemStack stack) {
        r.getInventory().setItem(slot, stack);
    }

    /** 亡灵杀手 I 的 Holder（1.21.1 附魔数据驱动，从注册表取）。 */
    private static net.minecraft.core.Holder<Enchantment> smite(GameTestHelper helper) {
        return helper.getLevel().registryAccess()
                .lookupOrThrow(Registries.ENCHANTMENT)
                .getOrThrow(Enchantments.SMITE);
    }

    // ==========================================================
    //  一、装填与卸载往返
    // ==========================================================

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void directorArmsAndDisarms(GameTestHelper helper) {
        Resident r = spawnResident(helper, new BlockPos(2, 1, 2));
        var zombie = helper.spawn(EntityType.ZOMBIE, new BlockPos(4, 1, 2));
        zombie.setNoAi(true);
        ItemStack sword = new ItemStack(Items.IRON_SWORD);
        bag(r, 0, sword);
        HandDirector d = r.handDirector();

        // 无目标：导演不装填（空手是合法默认态）
        d.tick();
        if (!r.getMainHandItem().isEmpty()) {
            helper.fail("无目标不应装填，主手却拿了 " + r.getMainHandItem());
        }

        // 目标出现：下一 tick 剑上主手
        r.setTarget(zombie);
        d.tick();
        if (r.getMainHandItem().getItem() != Items.IRON_SWORD) {
            helper.fail("有目标应装填背包里的剑，主手却是 " + r.getMainHandItem());
        }

        // 同一目标继续：不折腾（引用不变、主手不空）
        ItemStack armed = r.getMainHandItem();
        d.tick();
        if (r.getMainHandItem() != armed) {
            helper.fail("同一目标不应重复换装");
        }

        // 目标消失：剑回背包，主手清空
        r.setTarget(null);
        d.tick();
        if (!r.getMainHandItem().isEmpty()) {
            helper.fail("目标消失应卸载，主手仍是 " + r.getMainHandItem());
        }
        boolean back = false;
        for (int i = 0; i < r.getInventory().getContainerSize(); i++) {
            if (r.getInventory().getItem(i).getItem() == Items.IRON_SWORD) {
                back = true;
            }
        }
        if (!back) {
            helper.fail("卸载后剑应回背包，背包里没有剑");
        }
        helper.succeed();
    }

    // ==========================================================
    //  二、附魔感知：亡灵杀手对僵尸加分（原版 modifyDamage 结算）
    // ==========================================================

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void directorPrefersSmiteAgainstUndead(GameTestHelper helper) {
        Resident r = spawnResident(helper, new BlockPos(2, 1, 2));
        var zombie = helper.spawn(EntityType.ZOMBIE, new BlockPos(4, 1, 2));
        zombie.setNoAi(true);

        ItemStack plain = new ItemStack(Items.IRON_SWORD);
        ItemStack smiteSword = new ItemStack(Items.IRON_SWORD);
        smiteSword.enchant(smite(helper), 1); // 亡灵杀手 I：对不死 +2.5
        bag(r, 0, plain);
        bag(r, 1, smiteSword);

        r.setTarget(zombie);
        r.handDirector().tick();
        // 两把铁剑面板同为 7，打僵尸时带亡灵杀手的那把期望更高 → 选中它
        ItemStack main = r.getMainHandItem();
        if (main.getItem() != Items.IRON_SWORD) {
            helper.fail("应装填铁剑，主手却是 " + main);
        }
        if (main.getEnchantmentLevel(smite(helper)) != 1) {
            helper.fail("打僵尸应优先选亡灵杀手剑，选中的却没带附魔");
        }
        helper.succeed();
    }

    // ==========================================================
    //  三、偏好类别：过滤优先，无该类别回落全背包最高
    // ==========================================================

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void directorWeaponPrefFilterAndFallback(GameTestHelper helper) {
        Resident r = spawnResident(helper, new BlockPos(2, 1, 2));
        var zombie = helper.spawn(EntityType.ZOMBIE, new BlockPos(4, 1, 2));
        zombie.setNoAi(true);
        r.getIdentity().setProfession(ProfessionType.WARRIOR);
        JobState job = r.getJobState();

        // 伤害口径（原版）：铁剑 +5→6，铁斧 +8→9（斧比剑狠）
        bag(r, 0, new ItemStack(Items.IRON_SWORD));
        bag(r, 1, new ItemStack(Items.IRON_AXE));

        // 偏好 NBT 往返
        job.setWeaponPref(WeaponPref.AXE);
        if (job.weaponPref() != WeaponPref.AXE) {
            helper.fail("武器偏好 NBT 往返失败：" + job.weaponPref());
        }

        // 偏好斧：类内只有铁斧 → 选斧（过滤器生效，不是统一比较器）
        r.setTarget(zombie);
        r.handDirector().tick();
        if (r.getMainHandItem().getItem() != Items.IRON_AXE) {
            helper.fail("偏好斧应选斧，主手却是 " + r.getMainHandItem());
        }

        // 清场：把斧从背包撤走 → 背包只剩铁剑
        r.setTarget(null);
        r.handDirector().tick();
        for (int i = 0; i < r.getInventory().getContainerSize(); i++) {
            if (r.getInventory().getItem(i).getItem() == Items.IRON_AXE) {
                r.getInventory().setItem(i, ItemStack.EMPTY);
            }
        }

        // 偏好重锤但背包没有 → 回落全背包最高（剩铁剑 6，用户拍板：不空手）
        job.setWeaponPref(WeaponPref.MACE);
        r.setTarget(zombie);
        r.handDirector().tick();
        if (r.getMainHandItem().getItem() != Items.IRON_SWORD) {
            helper.fail("偏好重锤但背包没有 → 应回落全背包最高的铁剑，主手却是 "
                    + r.getMainHandItem());
        }
        helper.succeed();
    }

    // ==========================================================
    //  四、工具也算武器：只有镐时宁可拿镐不空手
    // ==========================================================

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void directorToolsCountAsWeapons(GameTestHelper helper) {
        Resident r = spawnResident(helper, new BlockPos(2, 1, 2));
        var zombie = helper.spawn(EntityType.ZOMBIE, new BlockPos(4, 1, 2));
        zombie.setNoAi(true);
        bag(r, 0, new ItemStack(Items.IRON_PICKAXE)); // 攻击伤害 2 > 空手 1

        r.setTarget(zombie);
        r.handDirector().tick();
        if (r.getMainHandItem().getItem() != Items.IRON_PICKAXE) {
            helper.fail("背包只有镐也应拿镐（伤害高于空手），主手却是 " + r.getMainHandItem());
        }
        helper.succeed();
    }

    // ==========================================================
    //  五、进食收尾不再恢复原主手（端到端：真实 AI 跑完一口）
    // ==========================================================

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 600)
    public static void eatSettleLeavesMainhandEmpty(GameTestHelper helper) {
        Resident r = helper.spawn(ModEntities.RESIDENT.get(), new BlockPos(6, 1, 6));
        // 开 AI：进食状态机跑在 customServerAiStep 里，必须让它自己 tick
        r.getStatus().setHunger(18); // 曲奇营养 2：18+2=20 恰好吃得下（不浪费门槛）
        bag(r, 0, new ItemStack(Items.COOKIE));
        r.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));

        // 等 AI 自己完成"对调 → 咀嚼 → 收尾"。收尾后契约：主手空（不再恢复剑）、
        // 剑仍在背包、曲奇消失、饥饿 +2。
        helper.startSequence().thenExecuteAfter(120, () -> {
            if (!r.getMainHandItem().isEmpty()) {
                helper.fail("进食收尾后主手应清空（不再恢复原物），实际是 "
                        + r.getMainHandItem());
            }
            boolean swordInBag = false;
            for (int i = 0; i < r.getInventory().getContainerSize(); i++) {
                if (r.getInventory().getItem(i).getItem() == Items.IRON_SWORD) {
                    swordInBag = true;
                }
            }
            if (!swordInBag) {
                helper.fail("原主手的剑应仍在背包");
            }
            if (r.getStatus().hunger() < 20) {
                helper.fail("曲奇应被吃完（饥饿应到 20），实际 " + r.getStatus().hunger());
            }
            helper.succeed();
        }).thenSucceed();
    }
}
