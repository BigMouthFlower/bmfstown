package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.book.SpecialBookEffect;
import com.bmf.bmfstown.book.SpecialBookRegistry;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TridentItem;
import net.minecraft.world.item.ProjectileWeaponItem;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.UseAnim;
import com.bmf.bmfstown.config.Config;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.ItemAbilities;



/**
 * 战士盾牌知识书的主动战斗行为（第二批，2026-12-09）。
 *
 * <p>三本知识书都走现有的「学识 → 研读 → 单选效果槽」链路；本类只在
 * 战士、已学且当前选中对应书时接管举盾。没有书时完全不举盾，
 * 普通镇民和未选书的战士保持原版空手/武器战斗。
 *
 * <h2>为什么不让 {@link Resident} 直接到处写分支</h2>
 * 御矢、剑盾、盾阵共享同一套「真实开始/停止使用物品、真实原版格挡、
 * 真实盾牌耐久」的底座，但威胁判定和出手门禁各不相同。集中在这里可以
 * 保证换书、卸下盾牌、睡觉、死亡、换槽时只有一条清理路径。
 *
 * <h2>本批边界</h2>
 * 盾阵的箭矢改道/拦截属于第二阶段，本类不替换任何弹射物命中对象，
 * 也不手动扣盾牌耐久；所有格挡与耐久仍由原版 {@code hurt} 流程结算。
 */
final class WarriorShieldCombat {

    /** 本书的主动防御策略（单选槽最多一本，按效果标记识别）。 */
    enum ShieldBook {
        NONE,
        MISSILE_GUARD,
        SWORD_AND_SHIELD,
        FORMATION
    }

    /**
     * 远程威胁感知半径：原版弓的 15 格射程 + 1 格余量，同时覆盖弩的 8 格。
     * 不是新增玩法数值，只是把原版武器射程作为扫描上界。
     */
    private static final double RANGED_SCAN_RADIUS =
            Math.max(BowItem.DEFAULT_RANGE, CrossbowItem.DEFAULT_RANGE) + 1.0D;

    private static final double AIM_CONE = 0.85D;
    private static final int SHIELD_ACTIVE_DELAY_TICKS = 5;
    // 留 2 刻给双方实体 tick 顺序、碰撞箱移动和采样误差；不扩大感知半径。
    private static final int PROJECTILE_GUARD_LEAD = SHIELD_ACTIVE_DELAY_TICKS + 2;
    private static final int AIM_GRACE_TICKS = 10;
    private static final int AXE_DISABLE_TICKS = 100;

    /** 仅本实体生命周期内使用；缓存包含未命中，不在存档中保存实体引用。 */
    static final class State {
        private int book = -1;
        private long shieldDisabledUntil;
        private long approvedAttackTick = Long.MIN_VALUE;
        private ShieldAwareMeleeAttackGoal meleeGoal;
        private long scanTick = Long.MIN_VALUE;
        private Entity activeRanged;
        private Mob lastShooter;
        private long lastSeenTick;
        private Entity facing;

        void reset() {
            this.book = -1;
            this.shieldDisabledUntil = 0L;
            this.approvedAttackTick = Long.MIN_VALUE;
            clearThreats();
        }

        void clearThreats() {
            this.activeRanged = null;
            this.lastShooter = null;
            this.facing = null;
            this.scanTick = Long.MIN_VALUE;
        }
    }

    private WarriorShieldCombat() {
    }

    // ==========================================================
    //  对外入口（同包：Resident / 自定义近战 Goal / GameTest）
    // ==========================================================

    /**
     * 每 tick 的服务端盾牌状态机：识别当前书，决定举盾或放下，并清理
     * 盾牌被移除、换手、换书、睡觉、死亡后的残留使用状态。
     */
    static void tick(Resident resident) {
        ShieldBook book = activeBook(resident);

        State state = resident.shieldCombatState();
        int ordinal = book.ordinal();
        if (state.book != ordinal) {
            // 换书时先把旧书的使用状态彻底收掉，再由新书在同一 tick 重新决定。
            state.book = ordinal;
            if (book != ShieldBook.MISSILE_GUARD) state.clearThreats();
            stopShieldUse(resident);
        }

        state.facing = null;
        if (book == ShieldBook.NONE || !resident.isAlive() || resident.isSleeping()) {
            if (state.lastShooter != null || state.activeRanged != null) state.clearThreats();
            stopShieldUse(resident);
            return;
        }

        // 正在吃喝/用其他物品：不抢，也不停止原版使用流程。
        if (resident.isUsingItem() && !isShield(resident.getUseItem())) {
            return;
        }

        long now = resident.level().getGameTime();

        if (book == ShieldBook.MISSILE_GUARD) {
            if (!hasUsableShield(resident, now)) {
                state.clearThreats();
                stopShieldUse(resident);
                return;
            }
            Entity threat = rangedThreat(resident);
            if (threat == null) {
                stopShieldUse(resident);
                return;
            }
            beginShieldUse(resident);
            face(resident, threat);
            return;
        }

        Entity threat = combatTarget(resident);
        if (threat == null) {
            stopShieldUse(resident);
            return;
        }
        if (book == ShieldBook.FORMATION) {
            // 盾阵：仅在盾牌可用时执行防御；否则交还给普通近战。
            if (!hasUsableShield(resident, now)) {
                stopShieldUse(resident);
                return;
            }
            beginShieldUse(resident);
            face(resident, threat);
            return;
        }

        // 剑盾：就绪时优先攻击，只有自身攻击冷却中的有效近战威胁才举盾。
        if (!(threat instanceof LivingEntity melee) || !hasUsableShield(resident, now)
                || !resident.isWithinMeleeAttackRange(melee)) {
            stopShieldUse(resident);
            return;
        }
        if (meleeCooldown(resident) <= 0 || !resident.getSensing().hasLineOfSight(melee)) {
            stopShieldUse(resident);
            return;
        }
        beginShieldUse(resident);
        face(resident, melee);
    }

    /**
     * 近战 Goal 的出手门禁：返回 true 时本 tick 不出手，且不消耗攻击冷却。
     * {@code canPerformAttack}（距离/视线/冷却）由 Goal 在调用本方法前检查。
     */
    static boolean suppressesMelee(Resident resident, LivingEntity target) {
        return suppressesAttack(resident, target, resident.level().getGameTime());
    }

    private static boolean suppressesAttack(Resident resident, LivingEntity target, long now) {
        ShieldBook book = activeBook(resident);
        if (book == ShieldBook.NONE || target == null || !target.isAlive()) return false;
        // 盾阵不以攻击者是否实现 Enemy 接口为例外（含中立生物被激怒的情况）。
        if (book != ShieldBook.FORMATION && !isHostile(target)) return false;
        return switch (book) {
            // 盾阵：只有能举盾时才放弃主动攻击。
            case FORMATION -> hasUsableShield(resident, now);
            // 御矢：有实际威胁且盾牌可用时才压制近战；无盾保持普通攻击。
            case MISSILE_GUARD -> hasUsableShield(resident, now) && rangedThreat(resident) != null;
            // 剑盾：不覆盖原版就绪的攻击，不设置额外收盾冷却。
            case SWORD_AND_SHIELD -> hasUsableShield(resident, now)
                    && resident.isWithinMeleeAttackRange(target)
                    && meleeCooldown(resident) > 0;
            case NONE -> false;
        };
    }

    /**
     * 直接 {@code doHurtTarget} 路径的兜底门禁。
     *
     * <p>原版 Goal 在 {@code doHurtTarget} 之前已经重置过攻击冷却；这里若
     * 再按冷却判断「是否该举盾」会得到和 Goal 相反的结论。因此 Goal 放行时
     * 先登记本 tick 的批准令牌，直接路径则复用与 Goal 相同的策略判定。
     */
    static boolean suppressesDirectAttack(Resident resident, LivingEntity target) {
        long now = resident.level().getGameTime();
        State state = resident.shieldCombatState();
        if (state.approvedAttackTick == now) {
            state.approvedAttackTick = Long.MIN_VALUE;
            return false;
        }
        return suppressesAttack(resident, target, now);
    }

    /** Goal 已确认本 tick 可以真正出手；在 {@code doHurtTarget} 中消费一次。 */
    static void approveAttack(Resident resident) {
        resident.shieldCombatState().approvedAttackTick = resident.level().getGameTime();
    }

    /** 门禁放行后的出手准备：真实放下盾牌，让原版攻击与盾牌互斥。 */
    static void beforeAttack(Resident resident) {
        stopShieldUse(resident);
    }

    /**
     * 原版完整格挡回调（近战直接命中且被盾挡下）。
     *
     * <p>盾阵战术在
     * 原版 {@code blockedByShield} 的 0.5 击退之后，额外施加原版
     * 击退 I 等效强度 0.5。
     */
    /** @return true only when this block actually disabled the shield (axe contact). */
    static boolean onBlock(Resident resident, LivingEntity attacker) {
        long now = resident.level().getGameTime();

        if (activeBook(resident) == ShieldBook.FORMATION) {
            double dx = resident.getX() - attacker.getX();
            double dz = resident.getZ() - attacker.getZ();
            attacker.knockback(0.5D, dx, dz);
        }

        State state = resident.shieldCombatState();
        ItemStack shield = resident.getUseItem();
        if (resident.isUsingItem() && isShield(shield) && now >= state.shieldDisabledUntil
                && attacker.getMainHandItem().canDisableShield(shield, resident, attacker)) {
            // 与 Player#disableShield 等价：100 tick 内不能再举盾，停止使用并播放破裂音效。
            state.shieldDisabledUntil = now + AXE_DISABLE_TICKS;
            resident.stopUsingItem();
            resident.level().broadcastEntityEvent(resident, (byte) 30);
            return true;
        }
        return false;
    }

    /** 死亡/卸载时立即结束盾牌使用，避免尸体或实体移除后残留格挡状态。 */
    static void clear(Resident resident) {
        stopShieldUse(resident);
        State state = resident.shieldCombatState();
        state.book = -1;
        state.reset();
    }

    // ==========================================================
    //  书与盾牌
    // ==========================================================

    static ShieldBook activeBook(Resident resident) {
        if (resident.getGrowth().abilitiesSuppressed() || resident.getIdentity().profession() != ProfessionType.WARRIOR) {
            return ShieldBook.NONE;
        }
        var knowledge = resident.getKnowledge();
        String id = knowledge.equippedBookId();
        if (id.isEmpty() || !knowledge.isLearned(id)) {
            return ShieldBook.NONE;
        }
        var book = SpecialBookRegistry.byId(id);
        if (book == null) {
            return ShieldBook.NONE;
        }
        for (SpecialBookEffect effect : book.effects()) {
            switch (effect.type()) {
                case SHIELD_MISSILE_GUARD -> {
                    return ShieldBook.MISSILE_GUARD;
                }
                case SHIELD_SWORD_AND_SHIELD -> {
                    return ShieldBook.SWORD_AND_SHIELD;
                }
                case SHIELD_FORMATION -> {
                    return ShieldBook.FORMATION;
                }
                default -> {
                    // 其他书的数值效果与本类无关
                }
            }
        }
        return ShieldBook.NONE;
    }

    private static boolean isShield(ItemStack stack) {
        return !stack.isEmpty() && stack.canPerformAction(ItemAbilities.SHIELD_BLOCK);
    }

    private static InteractionHand shieldHand(Resident resident) {
        if (isShield(resident.getOffhandItem())) {
            return InteractionHand.OFF_HAND;
        }
        if (isShield(resident.getMainHandItem())) {
            return InteractionHand.MAIN_HAND;
        }
        return null;
    }

    private static boolean hasUsableShield(Resident resident, long now) {
        return !resident.isSleeping()
                && (!resident.isUsingItem() || isShield(resident.getUseItem()))
                && shieldHand(resident) != null
                && now >= resident.shieldCombatState().shieldDisabledUntil;
    }

    /**
     * 开始或继续举盾，并核对「正在使用的那一份」仍是当前实际手持的盾牌。
     * 战斗中盾牌被换掉时先停止旧使用，再用新盾牌重新开始。
     */
    private static void beginShieldUse(Resident resident) {
        InteractionHand hand = shieldHand(resident);
        if (hand == null) {
            stopShieldUse(resident);
            return;
        }
        if (!resident.isUsingItem()) {
            resident.startUsingItem(hand);
            return;
        }
        ItemStack use = resident.getUseItem();
        if (resident.getUsedItemHand() != hand || resident.getItemInHand(hand) != use || !isShield(use)) {
            resident.stopUsingItem();
            resident.startUsingItem(hand);
        }
    }

    private static int meleeCooldown(Resident resident) {
        State state = resident.shieldCombatState();
        return state.meleeGoal == null ? 0 : state.meleeGoal.cooldownTicks();
    }

    /**
     * 盾阵当前是否真的处于「可参与第二阶段拦截」的举盾态：服务端、存活、
     * 当前实际选中的是盾阵书、未被斧破盾、正在使用且手持物品就是这份盾牌。
     *
     * <p>第二阶段（箭矢改道/拦截）由其他实现接入本判定；本批不替换弹射物。
     */
    static boolean isActiveFormationShield(Resident resident) {
        if (resident.level().isClientSide || !resident.isAlive()) {
            return false;
        }
        if (activeBook(resident) != ShieldBook.FORMATION) {
            return false;
        }
        long now = resident.level().getGameTime();
        if (!hasUsableShield(resident, now) || !resident.isUsingItem()) {
            return false;
        }
        ItemStack use = resident.getUseItem();
        return isShield(use) && resident.getItemInHand(resident.getUsedItemHand()) == use;
    }

    private static void stopShieldUse(Resident resident) {
        if (resident.isUsingItem() && isShield(resident.getUseItem())) {
            resident.stopUsingItem();
        }
    }

    private static boolean isHostile(Entity entity) {
        return entity instanceof Enemy;
    }

    /** 当前正在交战的敌对目标（没有目标时用最近攻击自己的敌对生物兜底）。 */
    private static Entity combatTarget(Resident resident) {
        LivingEntity target = resident.getTarget();
        if (target != null && target.isAlive() && isHostile(target)) {
            return target;
        }
        LivingEntity attacker = resident.getLastHurtByMob();
        if (attacker != null && attacker.isAlive() && isHostile(attacker)) {
            return attacker;
        }
        return null;
    }

    // ==========================================================
    //  御矢术：目标锁定 / 瞄准 / 蓄力 + 在途弹射物
    // ==========================================================

    /**
     * 返回当前最值得面向的远程威胁。优先用已经逼近的弹射物（真实命中
     * 时间最早者），没有时再找锁定自己、有视线、正瞄准、持有远程武器的
     * 敌对生物；同级按实体 ID 稳定择一。
     */
    private static Entity rangedThreat(Resident resident) {
        State state = resident.shieldCombatState();
        long now = resident.level().getGameTime();
        if (state.scanTick == now) {
            // 同一刻内死亡/移除/撤销目标：可清掉结果，但不要再次扫描。
            if (state.activeRanged != null && !stillThreat(resident, state.activeRanged)) {
                if (state.activeRanged == state.lastShooter) state.lastShooter = null;
                state.activeRanged = null;
            }
            return state.activeRanged;
        }
        state.scanTick = now;
        Projectile projectileThreat = null;
        Mob shooter = null;
        double bestImpact = Double.POSITIVE_INFINITY, bestDistance = Double.POSITIVE_INFINITY;
        AABB box = resident.getBoundingBox().inflate(0.3D);
        // 一次世界空间查询，同时收集在途威胁和主动瞄准者。
        for (Entity entity : resident.level().getEntities(resident,
                resident.getBoundingBox().inflate(RANGED_SCAN_RADIUS),
                e -> e instanceof Projectile || (e instanceof Mob && e instanceof Enemy))) {
            if (entity instanceof Projectile p) {
                if (!stillThreat(resident, p)) continue;
                double t = timeToImpact(p.position(), p.getDeltaMovement(), box);
                if (t < 0 || t > PROJECTILE_GUARD_LEAD) continue;
                if (t < bestImpact || (t == bestImpact && p.getId() < projectileThreat.getId())) {
                    bestImpact = t;
                    projectileThreat = p;
                }
            } else if (entity instanceof Mob m && stillThreat(resident, m)
                    && readyToThreaten(m) && isAimingAt(m, resident)
                    && m.getSensing().hasLineOfSight(resident)) {
                double d = m.distanceToSqr(resident);
                if (d < bestDistance || (d == bestDistance && m.getId() < shooter.getId())) {
                    bestDistance = d;
                    shooter = m;
                }
            }
        }
        if (shooter != null) {
            state.lastShooter = shooter;
            state.lastSeenTick = now;
        } else if (state.lastShooter != null && (now - state.lastSeenTick > AIM_GRACE_TICKS
                || !stillThreat(resident, state.lastShooter))) {
            state.lastShooter = null;
        }
        state.activeRanged = projectileThreat != null ? projectileThreat : state.lastShooter;
        return state.activeRanged;
    }

    private static boolean stillThreat(Resident resident, Entity e) {
        if (!e.isAlive() || e.level() != resident.level()) return false;
        if (e instanceof Projectile p) {
            return p.getOwner() instanceof Enemy && !p.getOwner().isAlliedTo(resident)
                    && p.getDeltaMovement().lengthSqr() > 1.0E-4D;
        }
        return e instanceof Mob mob && mob.getTarget() == resident && !mob.isAlliedTo(resident)
                && mob.distanceToSqr(resident) <= RANGED_SCAN_RADIUS * RANGED_SCAN_RADIUS
                && (isRangedWeapon(mob.getMainHandItem()) || isRangedWeapon(mob.getOffhandItem()));
    }

    /** 御矢压制期间给 Goal 的朝向目标：优先继续面向远程威胁而非无关近战目标。 */
    static Entity suppressionLookTarget(Resident resident) {
        return activeBook(resident) == ShieldBook.MISSILE_GUARD
                && hasUsableShield(resident, resident.level().getGameTime()) ? rangedThreat(resident) : null;
    }

    private static boolean readyToThreaten(Mob mob) {
        if (isChargedCrossbow(mob.getMainHandItem()) || isChargedCrossbow(mob.getOffhandItem())) return true;
        if (!mob.isUsingItem()) return false;
        ItemStack stack = mob.getUseItem();
        if (stack.is(Items.BOW)) return mob.getTicksUsingItem() >= 10;
        if (stack.is(Items.CROSSBOW)) {
            // 未附魔 25 刻：第 15 刻；快速装填/组件修改后至少留下 5 刻 + 1 刻余量。
            int charge = CrossbowItem.getChargeDuration(stack, mob);
            return mob.getTicksUsingItem() >= Math.max(0, Math.min(15, charge - SHIELD_ACTIVE_DELAY_TICKS - 1));
        }
        return isRangedWeapon(stack);
    }

    private static boolean isRangedWeapon(ItemStack stack) {
        return stack.getItem() instanceof ProjectileWeaponItem
                || stack.getItem() instanceof TridentItem
                || stack.getUseAnimation() == UseAnim.BOW || stack.getUseAnimation() == UseAnim.CROSSBOW
                || stack.getUseAnimation() == UseAnim.SPEAR;
    }

    private static boolean isChargedCrossbow(ItemStack stack) {
        return stack.getItem() instanceof CrossbowItem && CrossbowItem.isCharged(stack);
    }

    /** 用实际头部瞄准方向检查目标；原版 LookControl#setLookAt(LivingEntity) 指向眼睛。 */
    private static boolean isAimingAt(Mob mob, Resident resident) {
        Vec3 toTarget = resident.getEyePosition().subtract(mob.getEyePosition());
        if (toTarget.lengthSqr() < 1.0E-6D) {
            return true;
        }
        // 弓/弩 Goal 的 LookControl 更新头部；getLookAngle() 取行走 YRot，会漏掉转头瞄准者。
        return mob.getViewVector(1.0F).dot(toTarget.normalize()) >= AIM_CONE;
    }

    /**
     * 弹射物按当前速度直线前进时，首次进入目标 AABB 的 tick 数。
     * 返回 -1 表示不会命中。只做几何判断，不修改弹射物。
     */
    private static double timeToImpact(Vec3 origin, Vec3 velocity, AABB box) {
        double tMin = 0.0D;
        double tMax = Double.MAX_VALUE;
        double[] o = {origin.x, origin.y, origin.z};
        double[] v = {velocity.x, velocity.y, velocity.z};
        double[] min = {box.minX, box.minY, box.minZ};
        double[] max = {box.maxX, box.maxY, box.maxZ};
        for (int axis = 0; axis < 3; axis++) {
            if (Math.abs(v[axis]) < 1.0E-7D) {
                if (o[axis] < min[axis] || o[axis] > max[axis]) {
                    return -1.0D;
                }
                continue;
            }
            double t1 = (min[axis] - o[axis]) / v[axis];
            double t2 = (max[axis] - o[axis]) / v[axis];
            if (t1 > t2) {
                double swap = t1;
                t1 = t2;
                t2 = swap;
            }
            tMin = Math.max(tMin, t1);
            tMax = Math.min(tMax, t2);
            if (tMin > tMax) {
                return -1.0D;
            }
        }
        return tMin;
    }

    private static void face(Resident resident, Entity threat) {
        resident.shieldCombatState().facing = threat;
        Vec3 target = threat.position().add(0.0D, threat.getBbHeight() * 0.5D, 0.0D);
        double dx = target.x - resident.getX();
        double dz = target.z - resident.getZ();
        if (dx * dx + dz * dz < 1.0E-6D) {
            return;
        }
        float yaw = (float) (Mth.atan2(dz, dx) * (180.0D / Math.PI)) - 90.0F;
        // 走路时 YRot 必须留给 MoveControl，否则会偏离导航。原版盾牌读 YHeadRot。
        if (resident.getNavigation().isDone()) resident.setYRot(yaw);
        resident.setYHeadRot(yaw);
        resident.setYBodyRot(yaw);
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        double dy = target.y - resident.getEyeY();
        resident.setXRot((float) (-(Mth.atan2(dy, horizontal) * (180.0D / Math.PI))));
    }

    /** 原版 MoveControl、LookControl、BodyRotationControl 全部运行后，仅为真实举盾恢复头/身朝向。 */
    static void finishFacing(Resident resident, State state) {
        if (state != null && state.facing != null && state.facing.isAlive()
                && resident.isUsingItem() && isShield(resident.getUseItem())) {
            face(resident, state.facing);
        }
    }

    // ==========================================================
    //  近战 Goal
    // ==========================================================

    /**
     * 战士专用近战 Goal：保留原版寻路、距离、视线和冷却判定，只在
     * {@code checkAndPerformAttack} 真正要出手前插入策略门禁。
     * 策略拦下时直接返回，不调用 {@code resetAttackCooldown}，
     * 因此不会白白花掉一次攻击冷却。
     */
    static final class ShieldAwareMeleeAttackGoal extends MeleeAttackGoal {

        private final double guardSpeed;
        private LivingEntity ward;
        private long nextWardSearch;
        private long nextEscortPath;

        ShieldAwareMeleeAttackGoal(Resident resident, double speedModifier,
                boolean followingTargetEvenIfNotSeen) {
            super(resident, speedModifier, followingTargetEvenIfNotSeen);
            this.guardSpeed = speedModifier;
            // 记录下来供盾牌状态机读取真实 Goal 的剩余攻击冷却。
            resident.shieldCombatState().meleeGoal = this;
        }

        @Override
        public void tick() {
            Resident resident = (Resident) this.mob;
            if (activeBook(resident) == ShieldBook.FORMATION) {
                if (hasUsableShield(resident, resident.level().getGameTime())) {
                    if (guardAlly(resident)) { CombatSignals.cancel(resident); return; }
                } else if (ward != null) {
                    // 清除护卫寻路，允许原版近战 Goal 重新追击目标。
                    ward = null;
                    nextWardSearch = nextEscortPath = 0;
                    resident.getNavigation().stop();
                }
            }
            super.tick();
            LandGait.path(resident, true);
        }

        private boolean guardAlly(Resident r) {
            long now = r.level().getGameTime();
            double radius = Config.WARRIOR_SHIELD_FORMATION_RADIUS.get();
            if (ward != null && (!ward.isAlive() || ward.level() != r.level()
                    || !ShieldFormationInterception.isValidAlly(r, ward)
                    || r.distanceToSqr(ward) > 4 * radius * radius)) ward = null;
            if (ward == null && now >= nextWardSearch) {
                nextWardSearch = now + 10;
                double best = radius * radius;
                for (LivingEntity a : r.level().getEntitiesOfClass(LivingEntity.class,
                        r.getBoundingBox().inflate(radius),
                        a -> a != r && a.isAlive() && ShieldFormationInterception.isValidAlly(r, a))) {
                    double d = r.distanceToSqr(a);
                    if (d <= best && (d < best || ward == null || a.getId() < ward.getId())) {
                        ward = a;
                        best = d;
                    }
                }
            }
            if (ward == null) return false;
            double inner = Math.max(1.0, radius * 0.6);
            if (r.distanceToSqr(ward) <= inner * inner) {
                if (!r.getNavigation().isDone()) r.getNavigation().stop();
            } else if (now >= nextEscortPath) {
                nextEscortPath = now + 10;
                r.getNavigation().moveTo(ward, guardSpeed);
                LandGait.follow(r, ward);
            }
            return true;
        }

        @Override
        public void stop() {
            CombatSignals.cancel((Resident)this.mob);
            super.stop();
            ward = null;
            nextWardSearch = nextEscortPath = 0;
        }

        @Override
        public void checkAndPerformAttack(LivingEntity target) {
            // 先走原版 canPerformAttack：冷却、近战距离、视线任一不满足就保持原行为。
            Resident resident = (Resident) this.mob;
            if (!this.canPerformAttack(target)) {
                int left = cooldownTicks(); // already decremented by the original goal this tick
                if (left > 0 && left <= 12 && target == resident.getTarget() && target.isAlive()
                        && !resident.isSleeping() && resident.isWithinMeleeAttackRange(target)
                        && resident.getSensing().hasLineOfSight(target)
                        && (!resident.isUsingItem() || isShield(resident.getUseItem())
                            && activeBook(resident) == ShieldBook.SWORD_AND_SHIELD)) {
                    CombatSignals.prepare(resident, target, left);
                } else CombatSignals.cancel(resident);
                return;
            }
            if (WarriorShieldCombat.suppressesMelee(resident, target)) {
                // 被策略拦下：不 resetAttackCooldown，不挥击，不结算伤害。
                CombatSignals.cancel(resident);
                WarriorShieldCombat.holdForMelee(resident, target);
                return;
            }
            WarriorShieldCombat.beforeAttack(resident);
            // 本 tick 的出手已由 Goal 批准，doHurtTarget 不再按重置后的冷却二次判断。
            WarriorShieldCombat.approveAttack(resident);
            super.checkAndPerformAttack(target);
        }

        /** 供状态机与测试读取的真实剩余冷却（0 = 本 tick 可出手）。 */
        int cooldownTicks() {
            return this.getTicksUntilNextAttack();
        }
    }

    /** 策略拦下近战时，确保盾牌已经举起（不必等下一次 Resident tick）。 */
    static void holdForMelee(Resident resident, LivingEntity target) {
        if (!hasUsableShield(resident, resident.level().getGameTime())) {
            stopShieldUse(resident);
            return;
        }
        beginShieldUse(resident);
        // 御矢压制时面向远程威胁，不要把视线拉回无关的近战目标。
        Entity threat = suppressionLookTarget(resident);
        if (threat != null) {
            face(resident, threat);
        } else if (target.isAlive()) {
            face(resident, target);
        }
    }
}
