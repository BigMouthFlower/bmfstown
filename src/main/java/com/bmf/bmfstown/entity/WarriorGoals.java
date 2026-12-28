package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.town.HostileEncounters;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraft.world.phys.Vec3;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.target.TargetGoal;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;

import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 战士工作模式的三个 AI 目标。
 *
 * <h2>分工</h2>
 * <ul>
 *   <li>{@link FollowPlayerGoal}（goalSelector 4）：跟随指派他的玩家，
 *       距离太远直接传送归队，允许离开领地</li>
 *   <li>{@link GuardPostGoal}（goalSelector 4）：在岗哨方块周围巡逻，
 *       越界回岗</li>
 *   <li>{@link MonsterTargetGoal}（targetSelector 2）：以锚点为中心扫描
 *       半径内的敌对生物并设为攻击目标；移动交给原版 {@code MeleeAttackGoal}</li>
 * </ul>
 *
 * <h2>互斥与失效</h2>
 * 两个移动 Goal 的 {@code canUse} 都先查 {@code workMode}，同一时刻只有
 * 一个能启动；工作模式被清掉（{@link WorkMode#NONE}）时 Goal 自然停转。
 * 锚点消失（玩家下线/岗哨数据为空）同样会让 Goal 立即退出。
 *
 * <h2>日志级别约定</h2>
 * 索敌链路的常态输出全部走 {@code DEBUG}——正常游戏时不能刷屏。
 * 需要排查"某个战士不打人"时，把 {@code com.bmf.bmfstown} 日志级别调到
 * DEBUG，就能看到每个判定点的结论（为什么不打、卡在哪一步）。
 * 只有"该打却没打"的异常分支才用 {@code INFO}（见 {@link #logAnomaly}）。
 */
public final class WarriorGoals {

    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();

    private WarriorGoals() {
    }

    /** 工作锚点：站岗 = 岗哨位置；跟随 = 玩家位置；其余（无工作/学者模式）= null。 */
    private static BlockPos anchor(Resident resident) {
        return switch (resident.getWorkMode()) {
            case GUARD_POST -> resident.getGuardPost();
            case FOLLOW -> {
                Player p = followedPlayer(resident);
                yield p != null ? p.blockPosition() : null;
            }
            case NONE, WRITE, COPY -> null;
        };
    }

    /**
     * 索敌半径：站岗用警戒半径，跟随用同半径（都在锚点周围）。
     * v0.14：叠加勇气轴修正——好战端最高 +10 格、胆小端最高 −5 格（线性，
     * 下限钳 2 防跌破；锁敌与追击共用本值，修一处即可）。
     */
    private static double aggroRadius(Resident resident) {
        double corrected = com.bmf.bmfstown.config.Config.WARRIOR_GUARD_RADIUS.get()
                + com.bmf.bmfstown.entity.profile.PersonalityFormulas.aggroRadiusCorrection(
                        resident.axisValue(com.bmf.bmfstown.entity.profile.PersonalityAxis.COURAGE));
        return Math.max(2.0D, corrected);
    }

    private static void clearReason(Resident resident) {
        if (resident != null && resident.isWarrior()) {
            WorkReasons.clear(resident);
        }
    }

    private static void pathReason(Resident resident, Component destination) {
        if (resident != null && resident.isWarrior()) {
            WorkReasons.set(resident, WorkReasons.reason("path", destination));
        }
    }

    private static void stationReason(Resident resident, Component station) {
        if (resident != null && resident.isWarrior()) {
            WorkReasons.set(resident, WorkReasons.reason("station", station));
        }
    }

    private static Component label(String key) {
        return Component.translatable("work.bmfstown.label." + key);
    }

    /** 跟随目标的玩家（已校验维度一致）；不在本维度/已下线返回 null。 */
    static Player followedPlayer(Resident resident) {
        if (!(resident.level() instanceof ServerLevel level) || resident.getGuardFollowPlayerId() == null) {
            return null;
        }
        ServerPlayer player = level.getServer().getPlayerList()
                .getPlayer(resident.getGuardFollowPlayerId());
        return player != null && player.level() == level ? player : null;
    }

    // ==========================================================
    //  跟随玩家
    // ==========================================================

    /** 高优先级仅处理超距归队；常规随行在战斗时让出移动权。状态不写入存档。 */
    static class FollowPlayerGoal extends Goal {
        static final int REPATH_TICKS = 10;
        private final Resident resident;
        private final boolean emergency;
        private boolean moving;
        private int nextPlan;
        private BlockPos destination;
        private BlockPos plannedOwner;

        FollowPlayerGoal(Resident resident, boolean emergency) {
            this.resident = resident;
            this.emergency = emergency;
            this.setFlags(EnumSet.of(Goal.Flag.MOVE));
        }

        private static int startRadius() {
            // 老服自定义传送半径可能很小；有效半径仍需保持 stop < start < teleport。
            return Math.min(Config.WARRIOR_FOLLOW_START.get(), Config.WARRIOR_TELEPORT_DIST.get() - 1);
        }

        private static int stopRadius() {
            return Math.min(Config.WARRIOR_FOLLOW_STOP.get(), startRadius() - 1);
        }

        static boolean shouldMove(boolean moving, double distanceSqr) {
            int threshold = moving ? stopRadius() : startRadius();
            return distanceSqr > (double)threshold * threshold;
        }

        private static boolean far(Resident resident, Player player) {
            int radius = Config.WARRIOR_TELEPORT_DIST.get();
            return resident.distanceToSqr(player) > (double)radius * radius;
        }

        Player leader() {
            return followedPlayer(resident);
        }

        @Override
        public boolean canUse() {
            if (resident.getWorkMode() != WorkMode.FOLLOW || resident.onStrike()) return false;
            Player player = leader();
            if (player == null || !player.isAlive()) return false;
            return emergency ? far(resident, player) : !far(resident, player)
                    && (resident.getTarget() == null || !resident.getTarget().isAlive());
        }

        @Override
        public boolean canContinueToUse() {
            return canUse();
        }

        @Override
        public void start() {
            nextPlan = resident.tickCount;
            clearReason(resident);
            // 接管移动时清一次旧路径；在4～8格缓冲区不重复 stop/moveTo。
            resident.getNavigation().stop();
        }

        @Override
        public void stop() {
            WorkIcon.PATROL.set(resident, false);
            clearReason(resident);
            ResidentSwimControl.endEscort(resident);
            resident.getNavigation().stop();
            moving = false;
            destination = null;
        }

        @Override
        public boolean requiresUpdateEveryTick() {
            return true;
        }

        @Override
        public void tick() {
            Player player = leader();
            dutyIcon(resident, player != null && player.isAlive() && !emergency);
            if (player == null) return;
            if (emergency && far(resident, player)) {
                if (resident.getTarget() != null) resident.setTarget(null);
            } else if (!emergency && resident.getTarget() != null && resident.getTarget().isAlive()) {
                return; // targetSelector 可能刚在同刻设敌，朝向和攻击交给战斗 Goal。
            }
            boolean needsMove = shouldMove(moving, resident.distanceToSqr(player));
            if (!needsMove && (!moving && resident.tickCount < nextPlan
                    || !hazardous(resident,resident.blockPosition()))) {
                ResidentSwimControl.endEscort(resident);
                if (moving) resident.getNavigation().stop();
                if (resident.tickCount >= nextPlan) nextPlan = resident.tickCount + REPATH_TICKS;
                moving = false;
                destination = null;
                clearReason(resident);
                return;
            }
            moving = true;
            if (ResidentSwimControl.follow(resident, player)) {
                destination = null;
                clearReason(resident);
                return;
            }
            LandGait.follow(resident, player);
            if (resident.tickCount < nextPlan) return;
            nextPlan = resident.tickCount + REPATH_TICKS;
            if (emergency && far(resident, player) && tryTeleport(resident, player)) {
                resident.getNavigation().stop();
                destination = null;
                clearReason(resident);
                return;
            }
            if (destination != null && plannedOwner != null
                    && (withinStopRadius(destination, player) || plannedOwner.distSqr(player.blockPosition()) < 4)
                    && safeSlot(resident, destination) && !resident.getNavigation().isDone()
                    && routeSafe(resident.getNavigation().getPath(), 5)) return;
            planWalk(player);
        }

        private static boolean withinStopRadius(BlockPos slot, Player player) {
            int r = stopRadius();
            return player.distanceToSqr(Vec3.atBottomCenterOf(slot)) <= (double)r * r;
        }

        // 顺序按实体固定，而不是按玩家每刻的朝向或随机数。前排被挡时再试备选点。
        private static final int[][] OFFSETS = {
                {2,0},{2,1},{1,2},{0,2},{-1,2},{-2,1},{-2,0},{-2,-1},{-1,-2},{0,-2},{1,-2},{2,-1},
                {1,0},{0,1},{-1,0},{0,-1}
        };
        private static final int[] HEIGHTS = {0,1,-1,2,-2};

        static Set<BlockPos> slots(Resident r, Player owner) {
            var slots = new LinkedHashSet<BlockPos>();
            int rotation = Math.floorMod(r.getUUID().hashCode(),12);
            for (int i=0; i<OFFSETS.length; i++) {
                int[] d = OFFSETS[i<12 ? (i + rotation) % 12 : 12+(i-12+rotation)%4];
                for (int dy : HEIGHTS) {
                    BlockPos pos = owner.blockPosition().offset(d[0],dy,d[1]);
                    if (withinStopRadius(pos, owner) && safeSlot(r,pos)) {
                        slots.add(pos);
                        break;
                    }
                }
            }
            return slots;
        }

        static boolean safeSlot(Resident r, BlockPos pos) {
            var level = r.level();
            if (!level.hasChunksAt(pos.offset(-1,0,-1),pos.offset(1,0,1))
                    || level.isOutsideBuildHeight(pos.below()) || level.isOutsideBuildHeight(pos.above())
                    || !level.getBlockState(pos.below()).isFaceSturdy(level,pos.below(),Direction.UP)
                    || !level.getFluidState(pos).isEmpty() || !level.getFluidState(pos.above()).isEmpty()
                    || WalkNodeEvaluator.getPathTypeStatic(r,pos) != PathType.WALKABLE) return false;
            Vec3 at = Vec3.atBottomCenterOf(pos);
            AABB box = r.getBoundingBox().move(at.subtract(r.position()));
            // 跟随者之间允许免推挤，但落地选点不能因此忽略已经站在那里的居民。
            return level.getWorldBorder().isWithinBounds(box) && level.noCollision(r,box)
                    && level.getEntitiesOfClass(LivingEntity.class,box,e -> e != r && e.isAlive() && !e.isSpectator()).isEmpty();
        }

        static boolean tryTeleport(Resident r, Player owner) {
            for (BlockPos pos : slots(r,owner)) {
                Vec3 dest = Vec3.atBottomCenterOf(pos);
                r.teleportTo(dest.x,dest.y,dest.z);
                r.setDeltaMovement(Vec3.ZERO);
                r.resetFallDistance();
                return true;
            }
            return false;
        }

        /** WALKABLE 不代表沿途每个节点都安全：原版允许有代价地通过岩浆块。 */
        private static boolean hazardous(Resident r, BlockPos pos) {
            var level = r.level();
            if (!level.hasChunksAt(pos.offset(-1,0,-1),pos.offset(1,0,1))) return true;
            if (level.getBlockState(pos.below()).is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK)) return true;
            return hazardType(WalkNodeEvaluator.getPathTypeStatic(r,pos))
                    || hazardType(WalkNodeEvaluator.getPathTypeStatic(r,pos.above()));
        }

        private static boolean hazardType(PathType kind) {
            return switch (kind) {
                case DAMAGE_FIRE, DANGER_FIRE, DAMAGE_OTHER, DANGER_OTHER, LAVA,
                        POWDER_SNOW, DANGER_POWDER_SNOW, DAMAGE_CAUTIOUS -> true;
                default -> false;
            };
        }

        private boolean routeSafe(Path route, int horizon) {
            if (route == null || route.isDone()) return false;
            // 若被击退到危险地面，可从危险区走出；到达安全地面后绝不重新进入危险区。
            boolean escaping = hazardous(resident,resident.blockPosition());
            int first = route.getNextNodeIndex();
            int end = first + Math.min(horizon, route.getNodeCount()-first);
            for (int n=first; n<end; n++) {
                boolean bad = hazardType(route.getNode(n).type) || hazardous(resident,route.getNodePos(n));
                if (!bad) escaping = false;
                else if (!escaping) return false;
            }
            return true;
        }

        private boolean accept(Path route, Player owner) {
            if (route == null || route.getEndNode() == null || !routeSafe(route,Integer.MAX_VALUE)) return false;
            BlockPos last = route.getEndNode().asBlockPos();
            if (!safeSlot(resident,last) || resident.distanceToSqr(Vec3.atBottomCenterOf(last)) < 0.5) return false;
            boolean sprint = LandGait.followSprint(resident.isSprinting(), resident.distanceToSqr(owner));
            if (!resident.getNavigation().moveTo(route,com.bmf.bmfstown.config.Speeds.normal())) return false;
            LandGait.path(resident, sprint);
            destination = last;
            plannedOwner = owner.blockPosition();
            clearReason(resident);
            return true;
        }

        private static final int[][] RING = {{0,-1},{1,-1},{1,0},{1,1},{0,1},{-1,1},{-1,0},{-1,-1}};
        private Set<BlockPos> staging(BlockPos center, int radius, Player owner, boolean escape) {
            var out = new LinkedHashSet<BlockPos>();
            double currentDistance = resident.distanceToSqr(owner);
            for (int[] direction : RING) {
                for (int dy : HEIGHTS) {
                    BlockPos p = center.offset(direction[0]*radius,dy,direction[1]*radius);
                    // 不向远离玩家的一侧乱跑；已在危险区时可先向外撤到安全地面。
                    if (!escape && owner.distanceToSqr(Vec3.atBottomCenterOf(p)) >= currentDistance-0.25) continue;
                    if (safeSlot(resident,p)) { out.add(p); break; }
                }
            }
            return out;
        }

        private void planWalk(Player owner) {
            Set<BlockPos> near = slots(resident,owner);
            var nav = resident.getNavigation();
            if (!near.isEmpty()) {
                BlockPos first = near.contains(destination) ? destination : near.iterator().next();
                Path preferred = nav.createPath(first,0);
                if (preferred != null && preferred.canReach() && accept(preferred,owner)) return;
                if (accept(nav.createPath(near,0),owner)) return;
            }

            boolean escape = hazardous(resident,resident.blockPosition());
            // 没有安全近点时，不再向玩家脚下寻路。依次从近到远找可达的安全集结点。
            // 已被推到熔岩块上则优先就近逃出，不在4格停车线内等死。
            for (int radius : escape ? ESCAPE_RINGS : STAGING_RINGS) {
                var candidates = staging(escape ? resident.blockPosition() : owner.blockPosition(),radius,owner,escape);
                if (!candidates.isEmpty() && accept(nav.createPath(candidates,0),owner)) return;
            }
            // 玩家在高空或不可达高台：尝试向玩家水平方向走一段安全路，而非强行上危险块。
            if (!escape) {
                Vec3 delta = owner.position().subtract(resident.position()).multiply(1,0,1);
                if (delta.lengthSqr() > 25) {
                    BlockPos waypoint = BlockPos.containing(resident.position().add(delta.normalize().scale(Math.min(12,delta.length()))));
                    var candidates = staging(waypoint,2,owner,false);
                    if (!candidates.isEmpty() && accept(nav.createPath(candidates,0),owner)) return;
                }
            }
            pathReason(resident, owner.getName());
            nav.stop();
            destination = null;
        }

        private static final int[] ESCAPE_RINGS = {1,2,4,6,8};
        private static final int[] STAGING_RINGS = {4,6,8,12};
    }

    // Patrol and escort may last all day. Stagger short signals; do not show a permanent title.
    private static void dutyIcon(Resident resident, boolean active) {
        int phase = Math.floorMod(resident.tickCount + resident.getId() * 181, 960);
        WorkIcon.PATROL.set(resident, active && phase < 52 && resident.isWarrior()
                && resident.getTarget() == null && !resident.isSleeping());
    }

    // ==========================================================
    //  站岗巡逻
    // ==========================================================

    static class GuardPostGoal extends Goal {

        private final Resident resident;
        /** 巡逻重选目标的倒计时（tick）。 */
        private int wanderTimer;

        GuardPostGoal(Resident resident) {
            this.resident = resident;
            this.setFlags(EnumSet.of(Goal.Flag.MOVE, Goal.Flag.LOOK));
        }

        @Override
        public boolean canUse() {
            // 罢工检查（v0.7）：见 FollowPlayerGoal.canUse 的注释
            // 自主觅食已持有进食路线：巡逻让行，吃完自动回到原岗；索敌/自卫不由本 Goal 决定。
            if (!this.resident.onStrike() && !this.resident.isForaging()
                    && WarriorDuty.active(this.resident)
                    && !this.resident.isSleepRoutineActive() && !this.resident.localDutyBlocked()
                    && this.resident.getWorkMode() == WorkMode.GUARD_POST
                    && this.resident.getGuardPost() == null) {
                stationReason(this.resident, label("guard_post"));
            }
            return !this.resident.onStrike() && !this.resident.isForaging()
                    && WarriorDuty.active(this.resident)
                    && !this.resident.isSleepRoutineActive() && !this.resident.localDutyBlocked()
                    && (this.resident.getWorkMode() == WorkMode.GUARD_POST && this.resident.getGuardPost() != null
                    || this.resident.getWorkMode() == WorkMode.NONE && this.resident.boundTown() != null);
        }

        @Override
        public boolean canContinueToUse() {
            return this.canUse();
        }

        @Override
        public void start() {
            this.wanderTimer = 0;
            clearReason(this.resident);
        }

        @Override
        public void stop() {
            WorkIcon.PATROL.set(resident, false);
            if (this.resident.getGuardPost() != null) {
                clearReason(this.resident);
            }
            this.resident.endGuardStroll();
            this.resident.getNavigation().stop();
        }

        @Override
        public boolean requiresUpdateEveryTick() {
            return true;
        }

        @Override
        public void tick() {
            if (WarriorDuty.mobilized(resident) && resident.level() instanceof ServerLevel level) {
                dutyIcon(resident,true);
                if (--wanderTimer <= 0) {
                    wanderTimer = 20 + resident.getRandom().nextInt(10);
                    var towards = HostileEncounters.rallyPosition(level,resident.boundTown(),resident);
                    if (towards != null) {
                        if (resident.getNavigation().moveTo(towards.getX()+.5, towards.getY(),
                                towards.getZ()+.5, com.bmf.bmfstown.config.Speeds.normal())) {
                            clearReason(resident);
                        } else {
                            pathReason(resident, label("rally_point"));
                        }
                    }
                }
                return;
            }
            if (this.resident.getWorkMode() == WorkMode.NONE) {
                dutyIcon(resident, true);
                if (--wanderTimer <= 0) {
                    wanderTimer = 60 + resident.getRandom().nextInt(120);
                    var town = resident.boundTown();
                    if (town != null && resident.getNavigation().isDone()) {
                        Vec3 dest = resident.randomTownPos(town);
                        if (dest != null) {
                            resident.beginGuardStroll();
                            resident.getNavigation().moveTo(dest.x, dest.y, dest.z, com.bmf.bmfstown.config.Speeds.normal());
                        }
                    }
                }
                return;
            }
            BlockPos post = this.resident.getGuardPost();
            dutyIcon(resident, post != null);
            if (post == null) {
                stationReason(this.resident, label("guard_post"));
                return;
            }
            double radius = Config.WARRIOR_GUARD_RADIUS.get();

            // 离岗哨太远（被人推走/传送）： straight back
            if (this.resident.distanceToSqr(
                    post.getX() + 0.5D, post.getY(), post.getZ() + 0.5D) > radius * radius * 2.25D) {
                LOGGER.debug("[BmfTown][站岗] {} 距岗哨超过 {} 格，回岗",
                        this.resident.getName().getString(), radius * 1.5D);
                if (!this.resident.getNavigation().moveTo(
                        post.getX() + 0.5D, post.getY(), post.getZ() + 0.5D,
                        com.bmf.bmfstown.config.Speeds.normal())) {
                    pathReason(this.resident, label("guard_post"));
                } else {
                    clearReason(this.resident);
                }
                return;
            }
            clearReason(this.resident);

            // 到了导航终点就站着眺望；隔一阵在半径内换个位置溜达
            if (--this.wanderTimer <= 0) {
                this.wanderTimer = 60 + this.resident.getRandom().nextInt(120);
                if (this.resident.getNavigation().isDone()) {
                    double angle = this.resident.getRandom().nextDouble() * Math.PI * 2.0D;
                    double r = this.resident.getRandom().nextDouble() * radius * 0.6D;
                    double x = post.getX() + 0.5D + Math.cos(angle) * r;
                    double z = post.getZ() + 0.5D + Math.sin(angle) * r;
                    this.resident.getNavigation().moveTo(x, post.getY(), z,
                            com.bmf.bmfstown.config.Speeds.normal());
                    LOGGER.debug("[BmfTown][站岗] {} 巡逻选点 ({}, {}, {})",
                            this.resident.getName().getString(),
                            String.format("%.1f", x), post.getY(), String.format("%.1f", z));
                }
            }
        }
    }

    // ==========================================================
    //  索敌：锚点半径内的敌对生物
    // ==========================================================

    /**
     * 继承原版 {@link TargetGoal}——这是铁傀儡 {@code DefendVillageTargetGoal}、
     * 狼 {@code BegGoal} 一族用的标准基类。相比普通 {@code Goal} 的关键差别：
     *
     * <ul>
     *   <li>{@code canContinueToUse()} 走 {@code mob.getTarget()} 而不是自持字段，
     *       目标状态以实体为准，杜绝"Goal 内部状态和实体状态两张皮"；</li>
     *   <li>原版 {@code stop()} 负责清 {@code setTarget(null)}，与
     *       {@code HurtByTargetGoal} 等兄弟 Goal 的生命周期语义完全一致。</li>
     * </ul>
     *
     * <h2>为什么不打：判定顺序</h2>
     * canUse 每 10 tick 扫一次，判定失败的分支（未分配工作/锚点丢失/
     * 范围内没怪）都是常态，不刷日志——真异常（有候选却没选中）走
     * {@code logAnomaly}。要排查索敌问题时临时加回 DEBUG 即可。
     */
    static class MonsterTargetGoal extends TargetGoal {

        /** 距下次扫描的 tick 数（canUse 每次调用递减，归零触发扫描）。 */
        private int scanCooldown;
        private BlockPos raidAnchor;

        MonsterTargetGoal(Resident resident) {
            super(resident, false);
        }

        /**
         * 节流为什么用 Goal 自持计数器而不是 {@code mob.tickCount % 10}：
         *
         * <p>原版 {@code Mob.serverAiStep} 按 {@code (tickCount + entityId) % 2}
         * 奇偶交替调度——只有偶数侧的 tick 才会调用 {@code canUse()}。
         * {@code tickCount % 10 == 0} 恰好只出现在偶数 tick 上，
         * 于是 <b>实体 ID 为奇数的战士两个条件永远无法同时满足，
         * 一次都扫不了</b>——这正是"只有一半 NPC 会索敌、换谁打人纯看脸"
         * 的元凶。Goal 自持计数器与 tick 奇偶无关，所有实体一律公平。
         */
        @Override
        public boolean canUse() {
            Resident resident = (Resident) this.mob;
            if (--this.scanCooldown > 0) {
                return false;
            }
            this.scanCooldown = 10;
            // 罢工检查（v0.7）：主动索敌属于"工作"，罢工时停；
            // 但 canContinueToUse 不查——已经打起来的架要打完，半路撂挑子太怪
            if (((Resident) this.mob).onStrike()) {
                return false;
            }
            WorkMode mode = resident.getWorkMode();
            var town = resident.boundTown();
            boolean raidDefense = resident.isWarrior() && town != null
                    && resident.level() instanceof ServerLevel level && HostileEncounters.inBattle(level, town);
            boolean free = mode == WorkMode.NONE;
            boolean offDuty = mode != WorkMode.FOLLOW && !WarriorDuty.scheduled(resident);
            raidDefense = raidDefense && town.containsEntity(resident.blockPosition());
            if (!WarriorDuty.local(resident) || offDuty && !raidDefense) return false;
            boolean rally = raidDefense && mode != WorkMode.FOLLOW;
            BlockPos post = free || offDuty || rally ? resident.blockPosition() : anchor(resident);
            if (post == null) {
                return false; // 跟随玩家下线时会短暂出现，属正常
            }
            double r = aggroRadius(resident);
            AABB box = new AABB(post).inflate(r, r * 0.5D, r);
            LivingEntity best = null;
            double bestDist = Double.MAX_VALUE;
            int seen = 0;
            // 用 Mob.class + Enemy 接口过滤而不是 Monster.class：getEntitiesOfClass
            // 只收实体类不收接口（Enemy 是纯接口），但 Monster 又漏掉了
            // "Mob 直接实现 Enemy"的敌对生物——史莱姆/岩浆怪（v0.8.1 实测：
            // 战士对史莱姆无仇恨）。Mob.class 收全部生物，再按 Enemy 筛敌对。
            // （苦力怕过滤见下方谓词。）
            for (Mob mob : this.mob.level().getEntitiesOfClass(Mob.class, box)) {
                boolean raidActor = HostileEncounters.managedActor(mob);
                if (raidActor) {
                    // 避免把使者、已撤退/暂停者或邻镇的雇佣兵当成普通原版怪物。
                    if (!raidDefense || !HostileEncounters.targetsTown(mob, town.id())) continue;
                } else if (offDuty || !(mob instanceof Enemy)) {
                    continue;
                }
                if (!mob.isAlive() || mob.isAlliedTo(this.mob)) {
                    continue;
                }
                seen++;
                if (!Config.WARRIOR_ATTACK_CREEPERS.get() && mob instanceof Creeper) {
                    continue;
                }
                double d = mob.distanceToSqr(this.mob);
                if (d < bestDist) {
                    bestDist = d;
                    best = mob;
                }
            }
            if (best == null) {
                if (seen > 0) {
                    // 有敌对生物却一个都没进候选 = 全被过滤，这是"该打没打"的异常
                    // （正常的"范围内 0 个"是常态，不刷日志）
                    logAnomaly("{} 有 {} 个敌对生物却未选中任何目标，请检查过滤逻辑",
                            name(), seen);
                }
                return false;
            }
            raidAnchor = free || offDuty || rally ? post.immutable() : null;
            this.mob.setTarget(best);
            return true;
        }

        /**
         * 目标是否还值得继续打。
         *
         * <p>退出条件逐条记 DEBUG：目标死了、锚点没了、跑出半径
         * （半径判定放宽到 {@code r*2}——追击时允许脱离锚点范围一点，
         * 否则刚开打就断目标，战士会在原地反复接战-脱战）。
         */
        @Override
        public boolean canContinueToUse() {
            Resident resident = (Resident) this.mob;
            LivingEntity target = this.mob.getTarget();
            if (target == null) {
                return false; // 正常，被 stop 清过
            }
            if (!target.isAlive()) {
                LOGGER.debug("[BmfTown][索敌] {} 目标 {} 已死亡，结束追击",
                        name(), target.getType().toShortString());
                return false;
            }
            WorkMode mode = resident.getWorkMode();
            var town = resident.boundTown();
            boolean raidTarget = HostileEncounters.managedActor(target);
            if (!raidTarget && mode != WorkMode.FOLLOW && !WarriorDuty.scheduled(resident)) return false;
            if (raidTarget && (town == null || !HostileEncounters.targetsTown(target, town.id()))) return false;
            BlockPos post;
            if (raidAnchor != null || mode == WorkMode.NONE) {
                if (raidAnchor == null || !raidTarget && !WarriorDuty.scheduled(resident)) return false;
                post = raidAnchor;
            } else {
                post = anchor(resident);
            }
            if (post == null) {
                LOGGER.debug("[BmfTown][索敌] {} 锚点丢失（模式={}），放弃目标 {}",
                        name(), mode, target.getType().toShortString());
                return false;
            }
            double r = aggroRadius(resident);
            double targetDistSqr = target.distanceToSqr(
                    post.getX() + 0.5D, post.getY(), post.getZ() + 0.5D);
            if (targetDistSqr > r * r * 4.0D) {
                LOGGER.debug("[BmfTown][索敌] {} 目标 {} 距锚点 {} 格，超出追击上限 {} 格，放弃",
                        name(), target.getType().toShortString(),
                        String.format("%.1f", Math.sqrt(targetDistSqr)), r * 2.0D);
                return false;
            }
            return true;
        }

        private String name() {
            return this.mob.getName().getString();
        }
    }

    /**
     * 打一条"该打却没打"的异常日志。
     *
     * <p>用 INFO 而不是 DEBUG：这类情况玩家在游戏里就能感觉到不对劲
     * （战士站着不动），默认日志级别下也应该留下痕迹。
     */
    private static void logAnomaly(String fmt, Object... args) {
        LOGGER.debug("[BmfTown][索敌][异常] " + fmt, args);
    }
}
