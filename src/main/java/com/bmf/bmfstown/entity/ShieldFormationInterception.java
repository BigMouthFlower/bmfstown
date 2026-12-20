package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.entity.projectile.SpectralArrow;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.Comparator;
import java.util.UUID;

/**
 * 《盾阵战术》的箭矢改判（第二批第二阶段，2026-12-09）。
 *
 * <p>原版箭矢在 {@code AbstractArrow.tick} 里先触发 {@code ProjectileImpactEvent}，
 * 再调用 {@code hitTargetOrDeflectSelf(hitResult)}。mixin 只替换这一次调用的
 * <b>单个命中实体参数</b>：把原本要命中的友方换成附近一位有效的盾阵战士。
 * 之后仍由原箭矢走完整原版流程——速度、伤害、穿透、偏转、盾挡与耐久都不另写，
 * 所以不会出现"另造一支箭"或"手动扣盾牌耐久"的重复结算。
 *
 * <h2>筛选顺序</h2>
 * <ol>
 *   <li>只在服务端、只认 {@link Arrow} / {@link SpectralArrow}（排除 {@code ThrownTrident}）；</li>
 *   <li>被命中的必须是活着的有效友方；</li>
 *   <li>箭主必须是<b>可确认敌对</b>的生物（未知箭主一律不处理）；</li>
 *   <li>在友方周围 {@code warrior.shieldFormationRadius} 内找活着的盾阵战士；</li>
 *   <li>战士必须正在用原版盾挡（{@code isBlocking} + {@code isDamageSourceBlocked}），
 *       并按距离稳定排序，同距离按实体 ID 择一。</li>
 * </ol>
 *
 * <h2>同一支箭只拦截一次</h2>
 * 真正改判命中对象时，把 {@link #INTERCEPT_MARKER} 写进箭矢的 persistentData。
 * 之后同一支箭即使还活着（穿透、异常偏转、存档重载）也不会再被交给第二位盾手。
 *
 * <p><b>取舍</b>：persistentData 会随箭矢 NBT 落档，标记在极小概率下会跨存档保留，
 * 使一支本可再次被拦截的旧箭永久失效；另一方面它是原版实体自带的数据槽，
 * 不需要额外的静态表或清理任务。箭矢寿命通常只有几秒，实际影响可以忽略。
 * 标记只在<b>确实改判</b>后写入，普通箭矢不会凭空带标记。
 */
public final class ShieldFormationInterception {

    /** 同一支箭已经改判过一次的 persistentData 键。测试也用它制造"已拦截"状态。 */
    public static final String INTERCEPT_MARKER = "bmfstown_shield_formation_intercepted";

    private ShieldFormationInterception() {
    }

    /**
     * 替换 {@code hitTargetOrDeflectSelf} 的命中参数。
     *
     * @param arrow     正在 tick 的箭矢
     * @param hitResult 原版在 ProjectileImpactEvent 之后准备交给命中处理的对象
     * @return 选中的盾阵战士的命中结果；没有合适目标时原样返回
     */
    public static HitResult intercept(AbstractArrow arrow, HitResult hitResult) {
        if (!(hitResult instanceof EntityHitResult entityHit)) {
            return hitResult;
        }
        if (arrow.level().isClientSide() || !(arrow.level() instanceof ServerLevel level)) {
            return hitResult;
        }
        if (!(arrow instanceof Arrow) && !(arrow instanceof SpectralArrow)) {
            return hitResult;
        }
        if (arrow.getPersistentData().getBoolean(INTERCEPT_MARKER)) {
            return hitResult;
        }
        if (!(entityHit.getEntity() instanceof LivingEntity ally)
                || !ally.isAlive() || ally.isSpectator()) {
            return hitResult;
        }

        Entity owner = arrow.getOwner();
        if (!isHostileShooter(owner, ally)) {
            return hitResult;
        }

        DamageSource source = arrow.damageSources().arrow(arrow, owner);
        double radius = Config.WARRIOR_SHIELD_FORMATION_RADIUS.get();
        double radiusSqr = radius * radius;
        Vec3 impact = entityHit.getLocation();

        Resident best = level.getEntitiesOfClass(Resident.class,
                        ally.getBoundingBox().inflate(radius),
                        candidate -> isEligible(candidate, ally, source, arrow, impact, radiusSqr))
                .stream()
                .min(Comparator.comparingDouble((Resident resident) -> resident.distanceToSqr(ally))
                        .thenComparingInt(Entity::getId))
                .orElse(null);
        if (best == null) {
            return hitResult;
        }

        // 真正改判之后才落标记：普通箭矢不带标记，已经改判过的同一支箭不再二次分配。
        arrow.getPersistentData().putBoolean(INTERCEPT_MARKER, true);
        if (ally instanceof Resident rescued) CombatRescue.intercepted(level, rescued, best, owner);
        return new EntityHitResult(best, impact);
    }

    private static boolean isEligible(Resident warrior, LivingEntity ally, DamageSource source,
                                      AbstractArrow arrow, Vec3 impact, double radiusSqr) {
        return warrior != ally
                && !warrior.isRemoved()
                && warrior.isAlive()
                && WarriorShieldCombat.isActiveFormationShield(warrior)
                && warrior.distanceToSqr(ally) <= radiusSqr
                && warrior.isBlocking()
                && warrior.isDamageSourceBlocked(source)
                && isValidAlly(warrior, ally)
                && hasClearPath(arrow, impact, warrior);
    }

    /**
     * 有效友方：非空的同镇身份、原版队伍盟友，或本镇明确登记的成员/镇长玩家。
     *
     * <p>这里的玩家关系读城镇档案而不是当前位置——关系是档案属性，不随维度变化。
     */
    static boolean isValidAlly(Resident warrior, LivingEntity ally) {
        if (warrior.isAlliedTo(ally)) {
            return true;
        }
        if (ally instanceof Resident other) {
            return Resident.isSameTown(warrior, other);
        }
        if (ally instanceof Player player) {
            return isTownMemberOrOwner(warrior, player.getUUID());
        }
        return false;
    }

    private static boolean isTownMemberOrOwner(Resident warrior, UUID playerId) {
        UUID townId = warrior.getIdentity().townId();
        if (townId == null || !(warrior.level() instanceof ServerLevel level)) {
            return false;
        }
        Town town = TownSaveData.get(level).findTown(townId.toString());
        if (town == null) {
            return false;
        }
        // 旧镇空成员表是"未启用保护"的兼容口径，不能当成"所有玩家都是成员"。
        return town.members().containsKey(playerId);
    }

    /**
     * 可确认的敌对箭主：必须是 Mob，且是原版敌对生物，或已经明确把该友方设为目标。
     *
     * <p>玩家箭主不在本机制范围内——没有可靠的"主动敌对"判据，宁可放过也不误挡。
     * 箭主为 null（发射器、已丢失主人等）一律不处理。
     */
    private static boolean isHostileShooter(@Nullable Entity owner, LivingEntity ally) {
        if (!(owner instanceof Mob shooter) || shooter == ally) {
            return false;
        }
        if (shooter.isAlliedTo(ally) || ally.isAlliedTo(shooter)) {
            return false;
        }
        if (shooter instanceof Resident shooterResident && ally instanceof Resident allyResident
                && Resident.isSameTown(shooterResident, allyResident)) {
            return false;
        }
        if (!shooter.canAttack(ally) || !shooter.canAttackType(ally.getType())) {
            return false;
        }
        return shooter instanceof Enemy || shooter.getTarget() == ally;
    }

    /** 箭矢命中位置到战士碰撞箱中心不被方块遮挡。 */
    private static boolean hasClearPath(AbstractArrow arrow, Vec3 impact, Resident warrior) {
        BlockHitResult clip = arrow.level().clip(new ClipContext(impact,
                warrior.getBoundingBox().getCenter(),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, arrow));
        return clip.getType() == HitResult.Type.MISS;
    }
}
