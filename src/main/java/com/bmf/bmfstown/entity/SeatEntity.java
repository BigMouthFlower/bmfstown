package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.ModEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.Level;

/**
 * 隐形座位实体（0.16 坐姿最小版，#67）：居民 {@code startRiding} 上来就是
 * 真坐姿（原版村民坐船同款先例），不碰模型渲染层。
 *
 * <h2>生命周期</h2>
 * <pre>
 * spawn（{@link #seat}）→ 居民骑乘 → 活动 {@link #ping()} 续坐
 *   → 活动结束/座位方块被挖/没人续坐 → {@link #evict()} 弹人自毁
 * </pre>
 *
 * <h2>三条设计规矩</h2>
 * <ul>
 *   <li><b>续坐制</b>：座位不认识活动，活动每 tick {@link #ping()} 一次；
 *       40t 没人续坐（活动被掐、存档重载后无人认领）→ 自动弹人自毁——
 *       绝不产生"永远坐在空气里的镇民"（存档重载兜底是硬需求）。</li>
 *   <li><b>零存档状态</b>：座位本身不写任何 NBT（位置由实体系统存）；
 *       读档后没有活动来 ping，40t 内自灭，旧档干净。</li>
 *   <li><b>不可交互</b>：无碰撞、不可选中、不可推动、不可伤害——玩家
 *       右键/攻击穿透它，直接作用到坐着的居民身上。</li>
 * </ul>
 */
public class SeatEntity extends Entity {

    // 只同步椅背基准、目标相对角和俯仰，不同步交谈对象、不按帧发包、不写入存档。
    private static final EntityDataAccessor<Float> BASE =
            SynchedEntityData.defineId(SeatEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Integer> LOOK =
            SynchedEntityData.defineId(SeatEntity.class, EntityDataSerializers.INT);

    private float fallbackYaw;
    private Resident focus;
    private Entity focusVehicle;
    private long focusUntil;
    private SeatFacing pose;
    private int poseTick = -1;

    private void refreshBase() {
        var block = level().getBlockState(anchor);
        entityData.set(BASE, groundSeat ? fallbackYaw : furnitureFacing(block, fallbackYaw));
    }

    private static float furnitureFacing(BlockState block, float fallback) {
        // Stair FACING points toward the backrest, not where the passenger faces.
        return block.getBlock() instanceof StairBlock ? block.getValue(StairBlock.FACING).getOpposite().toYRot() : fallback;
    }

    /**
     * Hypothetical geometry for selecting an existing legal chair. Does not create or reserve a
     * seat and cannot substitute for canConverse after arrival.
     */
    public static boolean mayFaceFromFurniture(Resident arriving, BlockPos chair, BlockPos reference,
                                               Resident seated, double reach, double yBand) {
        return mayFaceFromSeat(arriving, chair, reference, seated, reach, yBand, false);
    }

    /** Same geometric forecast for a safe ground spot already selected around the same fire. */
    public static boolean mayFaceFromGround(Resident arriving, BlockPos feet, BlockPos fire,
                                            Resident seated, double reach, double yBand) {
        return mayFaceFromSeat(arriving, feet, fire, seated, reach, yBand, true);
    }

    private static boolean mayFaceFromSeat(Resident arriving, BlockPos chair, BlockPos reference,
                                           Resident seated, double reach, double yBand, boolean ground) {
        if (arriving == seated || arriving.level() != seated.level()
                || !(arriving.level() instanceof ServerLevel level) || !(seated.getVehicle() instanceof SeatEntity other)
                || !other.isAlive() || other.groundSeat != ground || other.anchor == null || other.getFirstPassenger() != seated
                || !level.hasChunkAt(other.anchor) || !level.hasChunkAt(chair)
                || !ground && (!SeatBlocks.isSeat(level.getBlockState(other.anchor))
                    || !SeatBlocks.isSeat(level.getBlockState(chair)))) return false;
        var center = chair.getBottomCenter();
        // The Seat entity has zero dimensions and vanilla's default passenger attachment at its origin.
        var feet = center.add(0, ground ? .05 : yOffset, 0).subtract(arriving.getVehicleAttachmentPoint(other));
        // A just-mounted seat can precede the passenger's position update by one entity tick.
        var peerFeet = other.getPassengerRidingPosition(seated).subtract(seated.getVehicleAttachmentPoint(other));
        if (feet.distanceToSqr(peerFeet) > reach * reach || Math.abs(feet.y - peerFeet.y) > yBand) return false;
        float base = SeatFacing.bearing(reference.getX() - chair.getX(), reference.getZ() - chair.getZ(), arriving.yBodyRot);
        if (!ground) base = furnitureFacing(level.getBlockState(chair), base);
        float otherBase = other.entityData.get(BASE);
        if (!SeatFacing.reachable(base, SeatFacing.bearing(peerFeet.x - center.x, peerFeet.z - center.z, base))
                || !SeatFacing.reachable(otherBase, SeatFacing.bearing(
                        feet.x - other.getX(), feet.z - other.getZ(), otherBase))) return false;
        Vec3 here = feet.add(0, arriving.getEyeHeight(), 0), there = peerFeet.add(0, seated.getEyeHeight(), 0);
        if (!level.hasChunksAt(BlockPos.containing(here), BlockPos.containing(there))) return false;
        return level.clip(new ClipContext(here, there, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, arriving))
                    .getType() == HitResult.Type.MISS
                && level.clip(new ClipContext(there, here, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, seated))
                    .getType() == HitResult.Type.MISS;
    }

    private float bearingTo(Resident other) {
        return SeatFacing.bearing(other.getX() - getX(), other.getZ() - getZ(), entityData.get(BASE));
    }

    private static boolean canLook(Resident actor, Resident other) {
        if (!actor.isPassenger()) return true;
        return actor.getVehicle() instanceof SeatEntity seat
                && SeatFacing.reachable(seat.entityData.get(BASE), seat.bearingTo(other));
    }

    /** 只判座向；同场、距离、可见性及活动资格仍由会话判定。 */
    public static boolean canConverse(Resident a, Resident b) {
        return a != b && canLook(a, b) && canLook(b, a);
    }

    public static void faceEachOther(Resident a, Resident b, int ticks) {
        if (ticks <= 0 || a.level().isClientSide || !canConverse(a, b)) return;
        face(a, b, ticks);
        face(b, a, ticks);
    }

    private static void face(Resident actor, Resident other, int ticks) {
        if (actor.getVehicle() instanceof SeatEntity seat) {
            seat.focus = other;
            seat.focusVehicle = other.getVehicle();
            seat.focusUntil = actor.level().getGameTime() + ticks;
        } else {
            actor.getLookControl().setLookAt(other, 25F, 20F);
        }
    }

    public static void releaseFocus(Resident a, Resident b) {
        if (a.getVehicle() instanceof SeatEntity seat && seat.focus == b) seat.clearFocus();
        if (b.getVehicle() instanceof SeatEntity seat && seat.focus == a) seat.clearFocus();
    }

    private void clearFocus() {
        focus = null;
        focusVehicle = null;
        focusUntil = 0;
        if (!level().isClientSide) entityData.set(LOOK, 0);
    }

    private void updateFocus(Resident rider) {
        if (focus == null) return;
        if (level().getGameTime() >= focusUntil || !focus.isAlive() || focus.level() != level()
                || focus.getVehicle() != focusVehicle || focus.isSleeping() || rider.hurtTime > 0
                || focus.hurtTime > 0 || !canConverse(rider, focus) || !rider.hasLineOfSight(focus)) {
            clearFocus();
            return;
        }
        var delta = focus.getEyePosition().subtract(rider.getEyePosition());
        int yaw = Math.round(SeatFacing.wrap(bearingTo(focus) - entityData.get(BASE)));
        int pitch = (int) Math.round(Math.toDegrees(Math.atan2(-delta.y, delta.horizontalDistance())));
        entityData.set(LOOK, (yaw << 16) | (pitch & 0xffff));
    }

    @Override
    protected void removePassenger(Entity passenger) {
        super.removePassenger(passenger);
        clearFocus();
        pose = null;
        poseTick = -1;
    }

    /** 原版乘客 tick 后再定姿；沿用原版位置、坐高与 LivingEntityRenderer 的逐帧插值。 */
    @Override
    protected void positionRider(Entity passenger, Entity.MoveFunction move) {
        super.positionRider(passenger, move);
        if (!(passenger instanceof Resident rider) || !rider.isAlive()) return;
        if (pose == null) pose = new SeatFacing(rider.yBodyRot, rider.yHeadRot, rider.getXRot());
        if (poseTick != rider.tickCount) {
            poseTick = rider.tickCount;
            if (!level().isClientSide) updateFocus(rider);
            int look = entityData.get(LOOK);
            rider.yBodyRotO = pose.body;
            rider.yRotO = pose.body;
            rider.yHeadRotO = pose.head;
            rider.xRotO = pose.pitch;
            pose.step(entityData.get(BASE), look >> 16, (short) look);
        }
        rider.setYBodyRot(pose.body);
        rider.setYRot(pose.body);
        rider.setYHeadRot(pose.head);
        rider.setXRot(pose.pitch);
    }

    /** 续坐超时：40t 没人 ping（2 秒）就当活动已经没了。 */
    private static final int PING_TIMEOUT_TICKS = 40;

    /**
     * 坐高偏移（相对座位方块底面）。实体要放在座面下方一点且<b>不得为负</b>：
     * 负值会让实体的 blockPosition 落进地板方块（2026-11-16 实测：坐姿用例
     * 的超时自取路径里居民卡在地板里走不到酒窖）。骑乘坐姿的髋部在模型
     * 空间里比实体坐标高约 0.7 格（HumanoidModel 腿根 12px），多出的那截
     * 由渲染层补偿——见 {@code ResidentRenderer} 的 SeatEntity 平移。
     * 调试指令 {@code /bmfstown seat <offset>} 可实时改并重放既有座位；
     * 改定后把值焊死在这里。
     */
    private static double yOffset = 0.45D;

    /** 座位方块锚点（创建时的方块位置；实体会被放到方块外，不能用
     *  blockPosition() 判断座位存活）。瞬态不存档——读档后无人续坐自毁。 */
    private BlockPos anchor;

    /** 最近一次续坐的 gameTime。新建即视为刚 ping 过；读档重载后无人 ping
     *  → 40t 内自毁（旧档/异常档兜底）。 */
    private long lastPingTick;

    public SeatEntity(EntityType<? extends SeatEntity> type, Level level) {
        super(type, level);
        this.noPhysics = true;
        this.setInvisible(true);
        this.lastPingTick = this.level().getGameTime();
    }

    /** 调试指令用：改全局坐高并立即重放既有座位（乘客下 tick 自动跟随）。 */
    public static void setYOffset(double v) {
        yOffset = v;
    }

    public static double yOffset() {
        return yOffset;
    }

    /** 按当前全局坐高重放自己的位置（指令调参用，不换实体不断续坐）。 */
    public void applyOffset() {
        if (this.anchor != null && !this.level().isClientSide) {
            this.moveTo(this.anchor.getX() + 0.5D,
                    this.anchor.getY() + seatOffset(), this.anchor.getZ() + 0.5D);
        }
    }

    /** 在座位方块上放座位并让居民坐上（服务端）。返回 null = 骑乘失败。 */
    public static SeatEntity seat(Resident rider, BlockPos seatPos) {
        return seat(rider, seatPos, null);
    }

    public static SeatEntity seat(Resident rider, BlockPos seatPos, BlockPos target) {
        return seat(rider, seatPos, false, target);
    }

    /** 以脚下的地面为座位支撑，不要求台阶或楼梯。 */
    public static SeatEntity sitOnGround(Resident rider, BlockPos seatPos) {
        return sitOnGround(rider, seatPos, null);
    }

    public static SeatEntity sitOnGround(Resident rider, BlockPos seatPos, BlockPos target) {
        return seat(rider, seatPos, true, target);
    }

    private boolean groundSeat;

    private double seatOffset() {
        return this.groundSeat ? 0.05D : yOffset;
    }

    /** 允许与自带靠背的座位方块接触，但方块上方必须容得下乘客。 */
    public static boolean usableFurniture(Resident rider, BlockPos anchor) {
        return clearFor(rider, anchor, false, anchor.getY() + yOffset);
    }

    private static boolean clearFor(Resident rider, BlockPos anchor, boolean ground, double ridingY) {
        Level level = rider.level();
        if (!level.hasChunkAt(anchor) || NavOps.hazardousColumn(level, ground ? anchor : anchor.above())) return false;
        if (!ground && !SeatBlocks.isSeat(level.getBlockState(anchor))) return false;
        double half = rider.getBbWidth() * 0.5D;
        double start = Math.max(ridingY + 0.015D, ground ? anchor.getY() : anchor.getY() + 1.0D);
        double top = Math.max(start + 0.025D, ridingY + rider.getBbHeight());
        var space = new AABB(anchor.getX() + 0.5D - half, start, anchor.getZ() + 0.5D - half,
                anchor.getX() + 0.5D + half, top, anchor.getZ() + 0.5D + half);
        return !level.getBlockCollisions(rider, space).iterator().hasNext();
    }

    public boolean mountResident(Resident rider) {
        return isAlive() && anchor != null && rider.level() == level()
                && (getFirstPassenger() == null || getFirstPassenger() == rider)
                && clearFor(rider, anchor, groundSeat, getPassengerRidingPosition(rider).y)
                && rider.startRiding(this, true);
    }

    @Override
    public Vec3 getDismountLocationForPassenger(LivingEntity passenger) {
        if (anchor != null && passenger instanceof Resident resident
                && !clearFor(resident, anchor, groundSeat, getPassengerRidingPosition(resident).y)) {
            var safe = NavOps.findStandable(level(), anchor, 3, anchor.getY()-2, anchor.getY()+1,
                    anchor, p -> level().hasChunkAt(p));
            if (safe != null) return Vec3.atBottomCenterOf(safe);
        }
        return super.getDismountLocationForPassenger(passenger);
    }

    /** 只排除该锚点的座位，包括起身取物后等原乘客回来的一小段时间。 */
    private static boolean occupied(ServerLevel level, BlockPos pos) {
        return !level.getEntitiesOfClass(SeatEntity.class, new AABB(pos),
                seat -> seat.isAlive() && pos.equals(seat.anchor)).isEmpty();
    }

    private static SeatEntity seat(Resident rider, BlockPos seatPos, boolean groundSeat, BlockPos target) {
        if (!(rider.level() instanceof ServerLevel sl)
                || !clearFor(rider, seatPos, groundSeat, seatPos.getY() + (groundSeat ? 0.05D : yOffset))
                || occupied(sl, seatPos)) {
            return null;
        }
        SeatEntity seat = ModEntities.SEAT.get().create(sl);
        if (seat == null) {
            return null;
        }
        seat.anchor = seatPos.immutable();
        seat.groundSeat = groundSeat;
        seat.fallbackYaw = target == null ? rider.yBodyRot : SeatFacing.bearing(
                target.getX() - seatPos.getX(), target.getZ() - seatPos.getZ(), rider.yBodyRot);
        seat.refreshBase();
        // 坐高：骑乘模型髋部比实体坐标高约 0.7 格，实体要放到座面之下
        // （yOffset 详注见字段）
        seat.moveTo(seatPos.getX() + 0.5D, seatPos.getY() + seat.seatOffset(),
                seatPos.getZ() + 0.5D, 0.0F, 0.0F);
        sl.addFreshEntity(seat);
        if (!seat.mountResident(rider)) {
            seat.discard();
            return null;
        }
        return seat;
    }

    /** 活动每 tick 续坐（断供 = 40t 后自毁）。 */
    public void ping() {
        this.lastPingTick = this.level().getGameTime();
    }

    /** 弹掉乘客并自毁（活动结束/座位方块没了/没人续坐）。 */
    public void evict() {
        if (!this.level().isClientSide) {
            this.ejectPassengers();
            this.discard();
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (this.level().isClientSide) {
            return;
        }
        if (this.level().getGameTime() - this.lastPingTick > PING_TIMEOUT_TICKS) {
            this.evict();
            return;
        }
        // 座位方块没了（被挖/被改成别的）：弹人自毁——用锚点判，实体本体
        // 在负偏移下 blockPosition 已经落到隔壁方块了
        if (this.anchor == null || !this.level().hasChunkAt(this.anchor)
                || !(this.groundSeat
                        ? this.level().getBlockState(this.anchor.below()).isFaceSturdy(
                                this.level(), this.anchor.below(), net.minecraft.core.Direction.UP)
                        : SeatBlocks.isSeat(this.level().getBlockState(this.anchor)))
                || getFirstPassenger() instanceof Resident rider
                        && !clearFor(rider, anchor, groundSeat, getPassengerRidingPosition(rider).y)) {
            this.evict();
        } else if (!groundSeat) {
            refreshBase();
        }
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        return false;
    }

    @Override
    public boolean isPickable() {
        return false;
    }

    @Override
    public boolean isPushable() {
        return false;
    }

    @Override
    public boolean canBeCollidedWith() {
        return false;
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(BASE, 0F);
        builder.define(LOOK, 0);
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        // 零存档状态：读档后无人续坐，40t 内自毁
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        // 同上
    }
}
