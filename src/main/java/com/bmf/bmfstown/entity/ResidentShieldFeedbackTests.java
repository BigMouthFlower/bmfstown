package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.book.SpecialBookRegistry;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.PlayLevelSoundEvent;
import net.neoforged.neoforge.event.entity.living.LivingShieldBlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.function.Consumer;

/** 服务端反馈回归：客户端实际出声和渲染另做实机验收。 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ResidentShieldFeedbackTests {
    private static final String ROOM = "fireworkstests.room13x6x11";

    @GameTest(template = ROOM)
    public static void fullShieldBlockDoesNotSendOrdinaryHurtSound(GameTestHelper helper) {
        Zombie enemy = attacker(helper);
        Resident warrior = shieldedWarrior(helper, enemy);
        helper.runAfterDelay(6, () -> {
            float health = warrior.getHealth();
            int durability = warrior.getOffhandItem().getDamageValue();
            var damage = warrior.damageSources().mobAttack(enemy);
            helper.assertTrue(warrior.isDamageSourceBlocked(damage), "前置：已进入正面格挡状态");
            int sounds = ordinaryHurtSounds(warrior, () -> warrior.hurt(damage, 6.0F));
            helper.assertTrue(warrior.getHealth() == health, "完整格挡不扣生命");
            helper.assertTrue(warrior.getOffhandItem().getDamageValue() == durability + 7, "盾牌消耗原版耐久");
            helper.assertTrue(sounds == 0, "完整格挡不应播报普通受伤声，实际次数：" + sounds);
            helper.succeed();
        });
    }

    @GameTest(template = ROOM)
    public static void fullShieldBlockBelowDurabilityThresholdStaysSilent(GameTestHelper helper) {
        Zombie enemy = attacker(helper);
        Resident warrior = shieldedWarrior(helper, enemy);
        helper.runAfterDelay(6, () -> {
            float health = warrior.getHealth();
            int durability = warrior.getOffhandItem().getDamageValue();
            var damage = warrior.damageSources().mobAttack(enemy);
            helper.assertTrue(warrior.isDamageSourceBlocked(damage), "前置：已进入正面格挡状态");
            int sounds = ordinaryHurtSounds(warrior, () -> warrior.hurt(damage, 2.0F));
            helper.assertTrue(warrior.getHealth() == health, "完整格挡不扣生命");
            helper.assertTrue(warrior.getOffhandItem().getDamageValue() == durability, "小于 3 不消耗盾牌耐久");
            helper.assertTrue(sounds == 0, "不能用耐久变化来判断格挡声，普通受伤声次数：" + sounds);
            helper.succeed();
        });
    }

    @GameTest(template = ROOM)
    public static void shieldBreakDoesNotRestoreOrdinaryHurtSound(GameTestHelper helper) {
        Zombie enemy = attacker(helper);
        Resident warrior = shieldedWarrior(helper, enemy);
        ItemStack shield = warrior.getOffhandItem();
        shield.setDamageValue(shield.getMaxDamage() - 1);
        helper.runAfterDelay(6, () -> {
            float health = warrior.getHealth();
            var damage = warrior.damageSources().mobAttack(enemy);
            helper.assertTrue(warrior.isDamageSourceBlocked(damage), "前置：破损前原版判定可格挡");
            int sounds = ordinaryHurtSounds(warrior, () -> warrior.hurt(damage, 6.0F));
            helper.assertTrue(warrior.getHealth() == health, "盾破这次仍然是完整格挡");
            helper.assertTrue(warrior.getOffhandItem().isEmpty() && !warrior.isUsingItem(), "盾破清槽并放盾");
            helper.assertTrue(sounds == 0, "不能用受击后盾牌状态判断是否播普通受伤声，实际次数：" + sounds);
            helper.succeed();
        });
    }

    @GameTest(template = ROOM)
    public static void unreadyShieldPreservesOrdinaryHurtSound(GameTestHelper helper) {
        Zombie enemy = attacker(helper);
        Resident warrior = shieldedWarrior(helper, enemy);
        float health = warrior.getHealth();
        var damage = warrior.damageSources().mobAttack(enemy);
        helper.assertTrue(warrior.isUsingItem() && !warrior.isBlocking(), "前置：已举盾但不足五刻");
        int sounds = ordinaryHurtSounds(warrior, () -> warrior.hurt(damage, 6.0F));
        helper.assertTrue(warrior.getHealth() < health && warrior.getOffhandItem().getDamageValue() == 0,
                "不足五刻照常受伤、不扣盾牌耐久");
        helper.assertTrue(sounds == 1, "不足五刻应播一次普通受伤声，实际次数：" + sounds);
        helper.succeed();
    }

    @GameTest(template = ROOM)
    public static void shieldPartialBlockAbsorbedDamageStillHasOrdinaryFeedback(GameTestHelper helper) {
        Zombie enemy = attacker(helper);
        Resident warrior = shieldedWarrior(helper, enemy);
        helper.runAfterDelay(6, () -> {
            float health = warrior.getHealth();
            warrior.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(8.0D);
            warrior.setAbsorptionAmount(8.0F);
            var damage = warrior.damageSources().mobAttack(enemy);
            helper.assertTrue(warrior.isDamageSourceBlocked(damage), "前置：已进入正面格挡状态");
            Consumer<LivingShieldBlockEvent> partial = event -> {
                if (event.getEntity() == warrior && event.getOriginalBlock()) {
                    event.setBlockedDamage(2.0F);
                }
            };
            NeoForge.EVENT_BUS.addListener(LivingShieldBlockEvent.class, partial);
            int sounds;
            try {
                sounds = ordinaryHurtSounds(warrior, () -> warrior.hurt(damage, 6.0F));
            } finally {
                NeoForge.EVENT_BUS.unregister(partial);
            }
            helper.assertTrue(warrior.getHealth() == health && warrior.getAbsorptionAmount() == 4.0F,
                    "部分盾挡后的剩余伤害只扣吸收值");
            helper.assertTrue(sounds == 1, "部分格挡就算没扣生命，也保留原版普通受伤声，实际次数：" + sounds);
            helper.succeed();
        });
    }

    private static Zombie attacker(GameTestHelper helper) {
        Zombie enemy = helper.spawn(EntityType.ZOMBIE, new BlockPos(6, 1, 5));
        enemy.setNoAi(true);
        return enemy;
    }

    private static Resident shieldedWarrior(GameTestHelper helper, Zombie enemy) {
        Resident warrior = helper.spawn(ModEntities.RESIDENT.get(), new BlockPos(4, 1, 5));
        warrior.setNoAi(true);
        warrior.getIdentity().setProfession(ProfessionType.WARRIOR);
        warrior.syncClient();
        warrior.getKnowledge().forceLearn(SpecialBookRegistry.SHIELD_FORMATION_ID);
        warrior.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        warrior.setTarget(enemy);
        enemy.setTarget(warrior);
        WarriorShieldCombat.tick(warrior);
        return warrior;
    }

    private static int ordinaryHurtSounds(Resident resident, Runnable action) {
        int[] count = {0};
        Consumer<PlayLevelSoundEvent.AtPosition> listen = event -> {
            if (event.getLevel() == resident.level() && event.getSound() != null
                    && event.getSound().value() == SoundEvents.VILLAGER_HURT
                    && event.getPosition().distanceToSqr(resident.position()) < 0.01D) {
                count[0]++;
            }
        };
        NeoForge.EVENT_BUS.addListener(PlayLevelSoundEvent.AtPosition.class, listen);
        try {
            action.run();
            return count[0];
        } finally {
            NeoForge.EVENT_BUS.unregister(listen);
        }
    }
}
