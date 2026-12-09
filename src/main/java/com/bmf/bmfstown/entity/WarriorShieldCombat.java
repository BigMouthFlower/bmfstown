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
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.ItemAbilities;

import java.util.HashMap;
import java.util.Map;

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

    /** 在途弹射物最多向前看 1 秒（20 tick）；超过这个时间的不算当前威胁。 */
    private static final int PROJECTILE_LOOKAHEAD_TICKS = 20;

    /** 瞄准判定：视线方向与目标方向的点积下限（约 32° 锥角）。 */
    private static final double AIM_CONE = 0.85D;

    /**
     * 原版盾牌从开始使用到真正格挡需要 5 tick（{@code LivingEntity.isBlocking}
     * 的 {@code useDuration - remaining >= 5}）。剑盾术把盾放下反击后，
     * 至少需要这么久才能重新挡下下一击；据此留 1 tick 余量作为「不能出手」窗口。
     */
    private static final int SHIELD_ACTIVE_DELAY_TICKS = 5;
    private static final int SWORD_SHIELD_HOLD_MARGIN_TICKS = SHIELD_ACTIVE_DELAY_TICKS + 1;

    /** 至少观测到两次间隔才允许预测（用户口径：只有重复间隔支持预测才用估计）。 */
    private static final int MIN_CADENCE_INTERVALS = 2;

    /** 间隔一致性容差：两次间隔都需落在均值 ±25% 内，否则视为不可靠。 */
    private static final double CADENCE_TOLERANCE = 0.25D;

    /** 单个战士最多同时跟踪的近战攻击者数量（超出时清空重来，防止长期累积）。 */
    private static final int MAX_TRACKED_ATTACKERS = 8;

    /** 过期的观测：超过 2 个平均间隔 + 10 tick 未再出手，就不再据此预测。 */
    private static final int CADENCE_STALE_GRACE_TICKS = 10;

    /**
     * 预测出手时刻已经过去多久仍允许持盾。敌人若漏掉一次出手，不能让
     * 「下一击」预测无限期地把盾举在手上；超过这点误差就放盾反击，
     * 等下一次真实接触重新校准节奏。
     */
    private static final int CADENCE_MISS_GRACE_TICKS = 2;

    /** 原版玩家被斧破盾的冷却时间（{@code Player#disableShield} = 100 tick）。 */
    private static final int AXE_DISABLE_TICKS = 100;

    /** 运行时观测状态（不落档；换书/死亡/卸载时清空）。 */
    static final class State {
        private final Map<Integer, Cadence> cadence = new HashMap<>();
        private int book = -1;
        private long shieldDisabledUntil = 0L;
        private long approvedAttackTick = Long.MIN_VALUE;
        private ShieldAwareMeleeAttackGoal meleeGoal;

        void resetCadence() {
            this.cadence.clear();
        }

        void reset() {
            this.cadence.clear();
            this.book = -1;
            this.shieldDisabledUntil = 0L;
            this.approvedAttackTick = Long.MIN_VALUE;
        }
    }

    /**
     * 单个攻击者的短时出手观测：只保留最近两次间隔，内存与预测都保持有界。
     */
    private static final class Cadence {
        private long lastTick = Long.MIN_VALUE;
        private long lastInterval = -1L;
        private long previousInterval = -1L;
        private int intervals;

        void observe(long now) {
            if (this.lastTick == Long.MIN_VALUE) {
                this.lastTick = now;
                return;
            }
            long interval = now - this.lastTick;
            if (interval <= 0L) {
                return; // 同一 tick 的重复记录（格挡回调 + hurt 回调）只算一次
            }
            if (interval < 4L) {
                this.lastTick = now;
                return; // 原版近战不可能 4 tick 内连续两次；视为异常重复
            }
            this.previousInterval = this.lastInterval;
            this.lastInterval = interval;
            if (this.intervals < MIN_CADENCE_INTERVALS) {
                this.intervals++;
            }
            this.lastTick = now;
        }

        boolean reliable() {
            if (this.intervals < MIN_CADENCE_INTERVALS || this.lastInterval <= 0L) {
                return false;
            }
            double average = this.average();
            return withinTolerance(this.lastInterval, average)
                    && (this.previousInterval <= 0L || withinTolerance(this.previousInterval, average));
        }

        double average() {
            if (this.lastInterval <= 0L) {
                return 0.0D;
            }
            return this.previousInterval <= 0L
                    ? this.lastInterval
                    : (this.lastInterval + this.previousInterval) / 2.0D;
        }

        boolean fresh(long now) {
            return this.lastTick != Long.MIN_VALUE
                    && now - this.lastTick <= (long) (this.average() * 2.0D) + CADENCE_STALE_GRACE_TICKS;
        }

        long predictedNext() {
            return this.lastTick + Math.round(this.average());
        }

        private static boolean withinTolerance(long interval, double average) {
            return Math.abs(interval - average) <= average * CADENCE_TOLERANCE;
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
            state.resetCadence();
            stopShieldUse(resident);
        }

        if (book == ShieldBook.NONE || !resident.isAlive() || resident.isSleeping()) {
            stopShieldUse(resident);
            return;
        }

        // 正在吃喝/用其他物品：不抢，也不停止原版使用流程。
        if (resident.isUsingItem() && !isShield(resident.getUseItem())) {
            return;
        }

        long now = resident.level().getGameTime();

        if (book == ShieldBook.MISSILE_GUARD) {
            Entity threat = rangedThreat(resident);
            if (threat == null) {
                stopShieldUse(resident);
                return;
            }
            face(resident, threat);
            if (!hasUsableShield(resident, now)) {
                stopShieldUse(resident);
                return;
            }
            beginShieldUse(resident);
            return;
        }

        Entity threat = combatTarget(resident);
        if (threat == null) {
            stopShieldUse(resident);
            return;
        }
        face(resident, threat);

        if (book == ShieldBook.FORMATION) {
            // 盾阵：只要还有实际敌对目标就举盾，不因盾牌不可用而改为主动攻击。
            if (!hasUsableShield(resident, now)) {
                stopShieldUse(resident);
                return;
            }
            beginShieldUse(resident);
            return;
        }

        // 剑盾：只在近战距离内按「自身冷却 → 敌方节奏」决定是否举盾。
        if (!(threat instanceof LivingEntity melee) || !hasUsableShield(resident, now)
                || !resident.isWithinMeleeAttackRange(melee)) {
            stopShieldUse(resident);
            return;
        }
        boolean hold = meleeCooldown(resident) > 0
                || shouldHoldSwordShield(resident, melee, now);
        if (!hold) {
            stopShieldUse(resident);
            return;
        }
        beginShieldUse(resident);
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
        if (book == ShieldBook.NONE || target == null || !target.isAlive() || !isHostile(target)) {
            return false;
        }
        return switch (book) {
            // 盾阵：战斗中放弃主动攻击；盾牌不可用也不改成主动攻击。
            case FORMATION -> true;
            // 御矢：有实际威胁且盾牌可用时才压制近战；无盾保持普通攻击。
            case MISSILE_GUARD -> hasUsableShield(resident, now) && rangedThreat(resident) != null;
            // 剑盾：自身冷却中在近战距离内举盾；就绪时只在敌方下一击迫近时举盾。
            case SWORD_AND_SHIELD -> hasUsableShield(resident, now)
                    && resident.isWithinMeleeAttackRange(target)
                    && (meleeCooldown(resident) > 0
                        || shouldHoldSwordShield(resident, target, now));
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
     * <p>剑盾术把这次格挡也算作一次「敌人出手」观测；盾阵战术在
     * 原版 {@code blockedByShield} 的 0.5 击退之后，额外施加原版
     * 击退 I 等效强度 0.5。
     */
    static void onBlock(Resident resident, LivingEntity attacker) {
        long now = resident.level().getGameTime();
        observeEnemyAttack(resident, attacker, now);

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
        }
    }

    /**
     * 未格挡的近战接触也计入出手观测——剑盾术需要知道敌人的真实攻击间隔，
     * 不能只在成功格挡时才学习节奏。与 {@link #onBlock} 同 tick 的重复调用由
     * {@link Cadence#observe(long)} 去重。
     */
    static void onEnemyMeleeContact(Resident resident, LivingEntity attacker) {
        observeEnemyAttack(resident, attacker, resident.level().getGameTime());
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
        if (resident.getIdentity().profession() != ProfessionType.WARRIOR) {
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

    /**
     * 剑盾术的持盾判定。
     *
     * <p>没有可靠观测时返回 false，让原版 Goal 按自身攻击冷却出手
     * （这就是「无法可靠估计节奏时以自身攻击间隔为准」的回退分支）。
     * 有可靠观测时，只在预测的下一击落在「放下盾后已来不及重新生效」
     * 的窗口内才持盾；否则放盾反击。
     */
    static boolean shouldHoldSwordShield(Resident resident, LivingEntity target, long now) {
        State state = resident.shieldCombatState();
        Cadence cadence = state.cadence.get(target.getId());
        if (cadence == null || !cadence.reliable() || !cadence.fresh(now)) {
            return false;
        }
        long delta = cadence.predictedNext() - now;
        // 只覆盖「下一击迫近」与极短的迟到容差；预测已经过期就放盾反击。
        return delta <= SWORD_SHIELD_HOLD_MARGIN_TICKS
                && delta >= -CADENCE_MISS_GRACE_TICKS;
    }

    /** 测试与生产共用：在指定游戏刻记录一次敌人近战出手。 */
    static void observeEnemyAttack(Resident resident, LivingEntity attacker, long now) {
        if (activeBook(resident) != ShieldBook.SWORD_AND_SHIELD) {
            return;
        }
        if (attacker == resident || !attacker.isAlive()) {
            return;
        }
        State state = resident.shieldCombatState();
        if (state.cadence.size() >= MAX_TRACKED_ATTACKERS && !state.cadence.containsKey(attacker.getId())) {
            state.resetCadence();
        }
        state.cadence.computeIfAbsent(attacker.getId(), id -> new Cadence()).observe(now);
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
        Projectile bestProjectile = null;
        double bestImpact = Double.MAX_VALUE;

        AABB scan = resident.getBoundingBox().inflate(RANGED_SCAN_RADIUS);
        for (Projectile projectile : resident.level().getEntitiesOfClass(Projectile.class, scan)) {
            if (projectile.isRemoved()) {
                continue;
            }
            Entity owner = projectile.getOwner();
            if (!(owner instanceof Enemy) || owner == resident) {
                continue;
            }
            Vec3 velocity = projectile.getDeltaMovement();
            if (velocity.lengthSqr() < 1.0E-4D) {
                continue;
            }
            double impact = timeToImpact(projectile.position(), velocity,
                    resident.getBoundingBox().inflate(0.3D));
            if (impact < 0.0D || impact > PROJECTILE_LOOKAHEAD_TICKS) {
                continue;
            }
            if (impact < bestImpact
                    || (impact == bestImpact && bestProjectile != null
                        && projectile.getId() < bestProjectile.getId())) {
                bestImpact = impact;
                bestProjectile = projectile;
            }
        }
        if (bestProjectile != null) {
            return bestProjectile;
        }

        Mob bestShooter = null;
        double bestDistance = Double.MAX_VALUE;
        for (Mob mob : resident.level().getEntitiesOfClass(Mob.class, scan)) {
            if (!(mob instanceof Enemy) || !mob.isAlive() || mob.isAlliedTo(resident)) {
                continue;
            }
            if (mob.getTarget() != resident) {
                continue;
            }
            if (!mob.getSensing().hasLineOfSight(resident)) {
                continue;
            }
            // 必须真的在用（拉弓/弩蓄力）或持有已装填的弩，而不是单纯拿着远程武器。
            if (!usingRangedWeapon(mob) || !isAimingAt(mob, resident)) {
                continue;
            }
            double distance = mob.distanceToSqr(resident);
            if (distance < bestDistance
                    || (distance == bestDistance && bestShooter != null
                        && mob.getId() < bestShooter.getId())) {
                bestDistance = distance;
                bestShooter = mob;
            }
        }
        return bestShooter;
    }

    /** 御矢压制期间给 Goal 的朝向目标：优先继续面向远程威胁而非无关近战目标。 */
    static Entity suppressionLookTarget(Resident resident) {
        return activeBook(resident) == ShieldBook.MISSILE_GUARD ? rangedThreat(resident) : null;
    }

    private static boolean usingRangedWeapon(Mob mob) {
        if (mob.isUsingItem() && isRangedWeapon(mob.getUseItem())) {
            return true;
        }
        return isChargedCrossbow(mob.getMainHandItem()) || isChargedCrossbow(mob.getOffhandItem());
    }

    private static boolean isRangedWeapon(ItemStack stack) {
        return stack.getItem() instanceof BowItem
                || stack.getItem() instanceof CrossbowItem
                || stack.getItem() instanceof TridentItem;
    }

    private static boolean isChargedCrossbow(ItemStack stack) {
        return stack.getItem() instanceof CrossbowItem && CrossbowItem.isCharged(stack);
    }

    /** 眼睛朝向与「指向战士胸口」的方向一致，才算实际瞄准。 */
    private static boolean isAimingAt(Mob mob, Resident resident) {
        Vec3 toTarget = resident.position()
                .add(0.0D, resident.getBbHeight() * 0.5D, 0.0D)
                .subtract(mob.getEyePosition());
        if (toTarget.lengthSqr() < 1.0E-6D) {
            return true;
        }
        return mob.getLookAngle().normalize().dot(toTarget.normalize()) >= AIM_CONE;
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
        Vec3 target = threat.position().add(0.0D, threat.getBbHeight() * 0.5D, 0.0D);
        double dx = target.x - resident.getX();
        double dz = target.z - resident.getZ();
        if (dx * dx + dz * dz < 1.0E-6D) {
            return;
        }
        float yaw = (float) (Mth.atan2(dz, dx) * (180.0D / Math.PI)) - 90.0F;
        resident.setYRot(yaw);
        resident.setYHeadRot(yaw);
        resident.setYBodyRot(yaw);
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        double dy = target.y - resident.getEyeY();
        resident.setXRot((float) (-(Mth.atan2(dy, horizontal) * (180.0D / Math.PI))));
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

        ShieldAwareMeleeAttackGoal(Resident resident, double speedModifier,
                boolean followingTargetEvenIfNotSeen) {
            super(resident, speedModifier, followingTargetEvenIfNotSeen);
            // 记录下来供盾牌状态机读取真实 Goal 的剩余攻击冷却。
            resident.shieldCombatState().meleeGoal = this;
        }

        @Override
        public void tick() {
            super.tick();
            // 御矢压制时不要把视线拉回无关的近战目标。
            Entity threat = WarriorShieldCombat.suppressionLookTarget((Resident) this.mob);
            if (threat != null) {
                this.mob.getLookControl().setLookAt(
                        threat.getX(), threat.getEyeY(), threat.getZ(), 30.0F, 30.0F);
            }
        }

        @Override
        public void checkAndPerformAttack(LivingEntity target) {
            // 先走原版 canPerformAttack：冷却、近战距离、视线任一不满足就保持原行为。
            if (!this.canPerformAttack(target)) {
                return;
            }
            Resident resident = (Resident) this.mob;
            if (WarriorShieldCombat.suppressesMelee(resident, target)) {
                // 被策略拦下：不 resetAttackCooldown，不挥击，不结算伤害。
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
