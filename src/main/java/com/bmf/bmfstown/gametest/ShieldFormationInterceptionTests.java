package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.book.SpecialBookEffect;
import com.bmf.bmfstown.book.SpecialBookRegistry;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.ShieldFormationInterception;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.entity.projectile.SpectralArrow;
import net.minecraft.world.entity.projectile.ThrownTrident;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

/**
 * 《盾阵战术》箭矢拦截 GameTest（第二批第二阶段）。
 *
 * <p>用真实生成的 {@link Arrow} / {@link SpectralArrow} 走原版 tick 与命中，
 * 不直接调用改判工具；只有"同一支箭已标记"用例会先写入 persistentData，
 * 再让真箭命中，用来验证第二次不会重复分配。
 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public class ShieldFormationInterceptionTests {

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 100)
    public static void shieldFormationInterceptsArrowForTownAlly(GameTestHelper helper) {
        String bookId = requireShieldFormationBook(helper);
        UUID town = UUID.randomUUID();
        Resident ally = spawnResident(helper, new BlockPos(4, 1, 5), town, ProfessionType.NONE);
        Resident warrior = spawnResident(helper, new BlockPos(2, 1, 4), town, ProfessionType.WARRIOR);
        ItemStack shield = learnAndBlock(helper, warrior, bookId);
        var shooter = hostileShooter(helper);

        float before = ally.getHealth();
        helper.runAfterDelay(7, () -> {
            Arrow arrow = fireArrow(helper, shooter);
            helper.runAfterDelay(15, () -> {
                helper.assertTrue(ally.getHealth() == before, "盾阵战士应拦下原本命中友方的箭");
                helper.assertTrue(shield.getDamageValue() > 0, "拦截应走原版盾挡并消耗盾牌耐久");
                helper.assertTrue(arrow.getPersistentData().getBoolean(ShieldFormationInterception.INTERCEPT_MARKER),
                        "实际改判后应给同一支箭写入拦截标记");
                helper.succeed();
            });
        });
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 100)
    public static void shieldFormationPicksNearestBlockerOverLowerId(GameTestHelper helper) {
        String bookId = requireShieldFormationBook(helper);
        UUID town = UUID.randomUUID();
        Resident ally = spawnResident(helper, new BlockPos(4, 1, 5), town, ProfessionType.NONE);
        // 远的先刷（ID 更小），近的后刷：结果必须按距离而不是 ID。
        Resident far = spawnResident(helper, new BlockPos(0, 1, 4), town, ProfessionType.WARRIOR);
        Resident near = spawnResident(helper, new BlockPos(2, 1, 4), town, ProfessionType.WARRIOR);
        ItemStack farShield = learnAndBlock(helper, far, bookId);
        ItemStack nearShield = learnAndBlock(helper, near, bookId);
        var shooter = hostileShooter(helper);

        float before = ally.getHealth();
        helper.runAfterDelay(7, () -> {
            fireArrow(helper, shooter);
            helper.runAfterDelay(15, () -> {
                helper.assertTrue(ally.getHealth() == before, "多盾手时应由最近的盾阵战士拦截");
                helper.assertTrue(nearShield.getDamageValue() > 0, "最近的盾手应实际盾挡");
                helper.assertTrue(farShield.getDamageValue() == 0, "较远的盾手不应替这次箭矢承伤");
                helper.succeed();
            });
        });
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 100)
    public static void shieldFormationBreaksEqualDistanceTieByEntityId(GameTestHelper helper) {
        String bookId = requireShieldFormationBook(helper);
        UUID town = UUID.randomUUID();
        Resident ally = spawnResident(helper, new BlockPos(4, 1, 5), town, ProfessionType.NONE);
        Resident first = spawnResident(helper, new BlockPos(2, 1, 4), town, ProfessionType.WARRIOR);
        Resident second = spawnResident(helper, new BlockPos(6, 1, 4), town, ProfessionType.WARRIOR);
        ItemStack firstShield = learnAndBlock(helper, first, bookId);
        ItemStack secondShield = learnAndBlock(helper, second, bookId);
        var shooter = hostileShooter(helper);
        Resident expected = first.getId() < second.getId() ? first : second;

        float before = ally.getHealth();
        helper.runAfterDelay(7, () -> {
            fireArrow(helper, shooter);
            helper.runAfterDelay(15, () -> {
                helper.assertTrue(ally.getHealth() == before, "同距离盾手应由稳定规则择一拦截");
                ItemStack expectedShield = expected == first ? firstShield : secondShield;
                ItemStack otherShield = expected == first ? secondShield : firstShield;
                helper.assertTrue(expectedShield.getDamageValue() > 0, "实体 ID 较小的盾手应承伤");
                helper.assertTrue(otherShield.getDamageValue() == 0, "另一名盾手不应被随机选中");
                helper.succeed();
            });
        });
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 120)
    public static void shieldFormationRequiresBookAndActiveBlock(GameTestHelper helper) {
        String bookId = requireShieldFormationBook(helper);
        UUID town = UUID.randomUUID();
        Resident ally = spawnResident(helper, new BlockPos(4, 1, 5), town, ProfessionType.NONE);
        Resident noBook = spawnResident(helper, new BlockPos(2, 1, 4), town, ProfessionType.WARRIOR);
        ItemStack noBookShield = armShield(noBook);
        Resident idle = spawnResident(helper, new BlockPos(6, 1, 4), town, ProfessionType.WARRIOR);
        learnShieldFormation(helper, idle, bookId);
        ItemStack idleShield = armShield(idle);
        idle.stopUsingItem();
        helper.assertTrue(!idle.isBlocking(), "未举盾的战士不应处于原版格挡状态");
        var shooter = hostileShooter(helper);

        float before = ally.getHealth();
        helper.runAfterDelay(7, () -> {
            fireArrow(helper, shooter);
            helper.runAfterDelay(15, () -> {
                helper.assertTrue(ally.getHealth() < before, "没有盾阵书时不应拦截");
                helper.assertTrue(noBookShield.getDamageValue() == 0, "无书盾手不应消耗盾牌耐久");

                ally.setHealth(ally.getMaxHealth());
                ally.invulnerableTime = 0;
                float reset = ally.getHealth();
                fireArrow(helper, shooter);
                helper.runAfterDelay(15, () -> {
                    helper.assertTrue(ally.getHealth() < reset, "举盾状态无效时不应拦截");
                    helper.assertTrue(idleShield.getDamageValue() == 0, "未举盾的盾手不应消耗耐久");
                    helper.succeed();
                });
            });
        });
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 100)
    public static void shieldFormationIgnoresAllyBeyondRadius(GameTestHelper helper) {
        String bookId = requireShieldFormationBook(helper);
        UUID town = UUID.randomUUID();
        Resident ally = spawnResident(helper, new BlockPos(4, 1, 5), town, ProfessionType.NONE);
        Resident far = spawnResident(helper, new BlockPos(10, 1, 4), town, ProfessionType.WARRIOR);
        ItemStack farShield = learnAndBlock(helper, far, bookId);
        var shooter = hostileShooter(helper);

        float before = ally.getHealth();
        helper.runAfterDelay(7, () -> {
            fireArrow(helper, shooter);
            helper.runAfterDelay(15, () -> {
                helper.assertTrue(ally.getHealth() < before, "友方超出 5 格保护半径时不应被拦截");
                helper.assertTrue(farShield.getDamageValue() == 0, "范围外的盾手不应消耗耐久");
                helper.succeed();
            });
        });
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 100)
    public static void shieldFormationDoesNotRepeatOnMarkedArrow(GameTestHelper helper) {
        String bookId = requireShieldFormationBook(helper);
        UUID town = UUID.randomUUID();
        Resident ally = spawnResident(helper, new BlockPos(4, 1, 5), town, ProfessionType.NONE);
        Resident warrior = spawnResident(helper, new BlockPos(2, 1, 4), town, ProfessionType.WARRIOR);
        ItemStack shield = learnAndBlock(helper, warrior, bookId);
        var shooter = hostileShooter(helper);

        float before = ally.getHealth();
        helper.runAfterDelay(7, () -> {
            Arrow arrow = fireArrow(helper, shooter);
            arrow.getPersistentData().putBoolean(ShieldFormationInterception.INTERCEPT_MARKER, true);
            helper.runAfterDelay(15, () -> {
                helper.assertTrue(ally.getHealth() < before, "同一支箭已标记后不应再次改判");
                helper.assertTrue(shield.getDamageValue() == 0, "已标记的箭不应消耗盾牌耐久");
                helper.succeed();
            });
        });
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 100)
    public static void shieldFormationProtectsScoreboardAlly(GameTestHelper helper) {
        String bookId = requireShieldFormationBook(helper);
        Resident ally = spawnResident(helper, new BlockPos(4, 1, 5), UUID.randomUUID(), ProfessionType.NONE);
        Resident warrior = spawnResident(helper, new BlockPos(2, 1, 4), UUID.randomUUID(), ProfessionType.WARRIOR);
        var scoreboard = helper.getLevel().getScoreboard();
        var team = scoreboard.addPlayerTeam("shield_formation_tests");
        scoreboard.addPlayerToTeam(warrior.getScoreboardName(), team);
        scoreboard.addPlayerToTeam(ally.getScoreboardName(), team);
        helper.assertTrue(warrior.isAlliedTo(ally), "同队应构成原版队伍盟友");
        ItemStack shield = learnAndBlock(helper, warrior, bookId);
        var shooter = hostileShooter(helper);

        float before = ally.getHealth();
        helper.runAfterDelay(7, () -> {
            fireArrow(helper, shooter);
            helper.runAfterDelay(15, () -> {
                helper.assertTrue(ally.getHealth() == before, "原版队伍盟友也应受到盾阵保护");
                helper.assertTrue(shield.getDamageValue() > 0, "队伍盟友的拦截也应走原版盾挡");
                helper.succeed();
            });
        });
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 100)
    public static void shieldFormationInterceptsSpectralArrow(GameTestHelper helper) {
        String bookId = requireShieldFormationBook(helper);
        UUID town = UUID.randomUUID();
        Resident ally = spawnResident(helper, new BlockPos(4, 1, 5), town, ProfessionType.NONE);
        Resident warrior = spawnResident(helper, new BlockPos(2, 1, 4), town, ProfessionType.WARRIOR);
        ItemStack shield = learnAndBlock(helper, warrior, bookId);
        var shooter = hostileShooter(helper);

        float before = ally.getHealth();
        helper.runAfterDelay(7, () -> {
            Vec3 start = helper.absoluteVec(new Vec3(4.5D, 1.5D, 8.5D));
            SpectralArrow arrow = new SpectralArrow(helper.getLevel(),
                    start.x, start.y, start.z, new ItemStack(Items.SPECTRAL_ARROW), null);
            arrow.setOwner(shooter);
            arrow.setBaseDamage(4.0D);
            arrow.shoot(0.0D, 0.0D, -1.0D, 2.0F, 0.0F);
            helper.getLevel().addFreshEntity(arrow);
            helper.runAfterDelay(15, () -> {
                helper.assertTrue(ally.getHealth() == before, "光灵箭也应在拦截范围内");
                helper.assertTrue(shield.getDamageValue() > 0, "光灵箭拦截应消耗盾牌耐久");
                helper.succeed();
            });
        });
    }

    @GameTest(template = "fireworkstests.room13x6x11", timeoutTicks = 100)
    public static void shieldFormationIgnoresThrownTrident(GameTestHelper helper) {
        String bookId = requireShieldFormationBook(helper);
        UUID town = UUID.randomUUID();
        Resident ally = spawnResident(helper, new BlockPos(4, 1, 5), town, ProfessionType.NONE);
        Resident warrior = spawnResident(helper, new BlockPos(2, 1, 4), town, ProfessionType.WARRIOR);
        ItemStack shield = learnAndBlock(helper, warrior, bookId);
        var shooter = hostileShooter(helper);

        float before = ally.getHealth();
        helper.runAfterDelay(7, () -> {
            Vec3 start = helper.absoluteVec(new Vec3(4.5D, 1.5D, 8.5D));
            ThrownTrident trident = new ThrownTrident(helper.getLevel(), shooter, new ItemStack(Items.TRIDENT));
            trident.setPos(start);
            trident.shoot(0.0D, 0.0D, -1.0D, 2.0F, 0.0F);
            helper.getLevel().addFreshEntity(trident);
            helper.runAfterDelay(15, () -> {
                helper.assertTrue(ally.getHealth() < before, "三叉戟不在盾阵箭矢拦截范围内");
                helper.assertTrue(shield.getDamageValue() == 0, "三叉戟不应被盾阵改判消耗盾牌");
                helper.succeed();
            });
        });
    }

    private static String requireShieldFormationBook(GameTestHelper helper) {
        // 阶段一的书是调试/效果书，不在学者出版池 all() 里；用含调试书的 allRegistered()。
        for (var entry : SpecialBookRegistry.allRegistered().entrySet()) {
            for (SpecialBookEffect effect : entry.getValue().effects()) {
                if (effect.type() == SpecialBookEffect.Type.SHIELD_FORMATION) {
                    return entry.getKey();
                }
            }
        }
        helper.fail("未登记 SHIELD_FORMATION 效果的特殊书，无法验证盾阵拦截");
        return "";
    }

    private static Resident spawnResident(GameTestHelper helper, BlockPos pos, UUID townId,
                                          ProfessionType profession) {
        Resident resident = helper.spawn(ModEntities.RESIDENT.get(), pos);
        resident.setNoAi(true);
        resident.getIdentity().setTownId(townId);
        resident.getIdentity().setProfession(profession);
        // getProfession()/isWarrior() 读的是同步快照，不刷新的话测试里仍是 NONE。
        resident.syncClient();
        helper.assertTrue(resident.isWarrior() == (profession == ProfessionType.WARRIOR),
                "测试镇民的职业快照应与设置一致");
        return resident;
    }

    private static ItemStack learnAndBlock(GameTestHelper helper, Resident warrior, String bookId) {
        learnShieldFormation(helper, warrior, bookId);
        ItemStack shield = armShield(warrior);
        helper.runAfterDelay(5, () -> helper.assertTrue(warrior.isBlocking(), "盾阵战士应进入原版格挡状态"));
        return shield;
    }

    private static void learnShieldFormation(GameTestHelper helper, Resident warrior, String bookId) {
        // 与阶段一的调试习得入口一致：直接进已学并选中，绕过学识/研读时长。
        warrior.getKnowledge().forceLearn(bookId);
        helper.assertTrue(warrior.getKnowledge().isLearned(bookId)
                        && bookId.equals(warrior.getKnowledge().equippedBookId()),
                "测试应能把盾阵战术书设为已学且当前生效");
    }

    private static ItemStack armShield(Resident warrior) {
        ItemStack shield = new ItemStack(Items.SHIELD);
        warrior.setItemSlot(EquipmentSlot.OFFHAND, shield);
        warrior.setYRot(0.0F);
        warrior.setYHeadRot(0.0F);
        warrior.setXRot(0.0F);
        warrior.startUsingItem(InteractionHand.OFF_HAND);
        return shield;
    }

    private static Arrow fireArrow(GameTestHelper helper, LivingEntity owner) {
        Vec3 start = helper.absoluteVec(new Vec3(4.5D, 1.5D, 8.5D));
        Arrow arrow = new Arrow(helper.getLevel(), start.x, start.y, start.z,
                new ItemStack(Items.ARROW), null);
        arrow.setOwner(owner);
        arrow.setBaseDamage(4.0D);
        arrow.shoot(0.0D, 0.0D, -1.0D, 2.0F, 0.0F);
        helper.getLevel().addFreshEntity(arrow);
        return arrow;
    }

    private static LivingEntity hostileShooter(GameTestHelper helper) {
        var shooter = helper.spawn(EntityType.SKELETON, new BlockPos(4, 1, 10));
        shooter.setNoAi(true);
        shooter.setInvulnerable(true);
        return shooter;
    }
}
