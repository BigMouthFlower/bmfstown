package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.chronicle.FriendLosses;
import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.preference.food.FoodPreferenceIndex;
import com.bmf.bmfstown.preference.food.MealStock;
import com.bmf.bmfstown.entity.profile.ResidentEfficiency;

import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.domain.Growth;
import com.bmf.bmfstown.entity.domain.Identity;
import com.bmf.bmfstown.entity.domain.JobState;
import com.bmf.bmfstown.entity.domain.Prefs;
import com.bmf.bmfstown.entity.domain.ResidentSnapshot;
import com.bmf.bmfstown.entity.domain.Status;
import com.bmf.bmfstown.entity.domain.TraitState;
import com.bmf.bmfstown.entity.profile.HungerSystem;
import com.bmf.bmfstown.entity.profile.ModDataSerializers;
import com.bmf.bmfstown.entity.profile.Perks;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.book.BookContent;
import com.bmf.bmfstown.entity.profile.ResidentInventory;
import com.bmf.bmfstown.menu.ResidentMenuProvider;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownZone;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityEvent;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.entity.SpawnGroupData;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import com.bmf.bmfstown.entity.profile.SkillType;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.OpenDoorGoal;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.ai.goal.target.HurtByTargetGoal;
import net.minecraft.world.entity.ai.goal.WaterAvoidingRandomStrollGoal;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.common.ItemAbilities;
import net.neoforged.neoforge.common.damagesource.DamageContainer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 镇民 —— 本 mod 的核心实体。
 *
 * <h2>为什么继承 PathfinderMob 而不是 Mob</h2>
 * <ul>
 *   <li>{@code Mob} 有生命周期、属性、可受伤，但<b>没有寻路能力</b>，
 *       得自己装配 {@code MoveControl} 与 {@code Navigation}。</li>
 *   <li>{@link PathfinderMob} 已经把这套装好，并提供 {@code goalSelector}
 *       与 {@code targetSelector} 两个 AI 调度器。原版村民、僵尸、铁傀儡都继承它。</li>
 * </ul>
 *
 * <h2>实体类的三条铁律</h2>
 * <ol>
 *   <li><b>构造函数里不要 new 别的实体或方块。</b>
 *       实体会在客户端、服务端各构造一次，还可能被反复重建。</li>
 *   <li><b>需要同步给客户端的字段，必须走 {@link SynchedEntityData}。</b>
 *       普通字段客户端看不到，会造成"服务端知道、客户端不知道"的诡异现象。</li>
 *   <li><b>自定义字段必须写进 NBT。</b>
 *       否则存档重进就丢。</li>
 * </ol>
 */
public class Resident extends PathfinderMob {

    private static final Logger LOGGER = LogUtils.getLogger();

    /**
     * 同步数据：档案同步包（Identity+Growth+Prefs+Status 四域快照）。
     *
     * <p>六域重构（v0.8.2）：服务端的真身是 {@link #identity}/{@link #growth}/
     * {@link #prefs}/{@link #status} 四个域对象；每次变更后 {@link #syncClient()}
     * 构建一份只读快照推进这里，客户端面板从这读。
     * TraitState/JobState 不在此同步（走 MoodSyncPayload 与位打包通道）。
     */
    private static final EntityDataAccessor<ResidentSnapshot> DATA_ARCHIVE =
            SynchedEntityData.defineId(Resident.class, ModDataSerializers.PROFILE.get());

    /**
     * 工作模式（{@code WorkMode.ordinal()}）。
     *
     * <h2>为什么走 SynchedEntityData 而不是菜单数据槽</h2>
     * 工作页的按钮开/关状态要从这里读。曾用菜单数据槽
     * （{@code ContainerData}）同步，实测客户端收不到更新（按钮状态卡死）；
     * 而档案/饥饿等走实体同步数据一直是通的。统一走已被验证的通道。
     */
    private static final EntityDataAccessor<Integer> DATA_WORK =
            SynchedEntityData.defineId(Resident.class, net.minecraft.network.syncher.EntityDataSerializers.INT);

    /**
     * 工人"工作中"可视化标记（v0.8.1）：true = 头顶显示工作气泡。
     * 与 DATA_WORK 同理走已被验证的实体同步通道；仅表演用，逻辑不读它。
     */
    private static final EntityDataAccessor<Boolean> DATA_WORKER_VISUAL =
            SynchedEntityData.defineId(Resident.class, net.minecraft.network.syncher.EntityDataSerializers.BOOLEAN);

    /** 学者"写作中"可视化标记（v0.11）：头顶书+笔气泡。 */
    private static final EntityDataAccessor<Boolean> DATA_SCHOLAR_VISUAL =
            SynchedEntityData.defineId(Resident.class, net.minecraft.network.syncher.EntityDataSerializers.BOOLEAN);

    /**
     * 工人状态（v0.8.1）：绑定/订单/工作阶段打包进一个 int，
     * 走实体同步通道（菜单数据槽实测客户端收不到更新，别再踩）。
     *
     * <p>编码：{@code (订单索引+1) << 5 | (绑定 ? 16 : 0) | (阶段+2)}——
     * 阶段 -1~5 加 2 后落 0~15；订单索引 -1~14 加 1 后左移 5。
     */
    private static final EntityDataAccessor<Integer> DATA_WORKER_STATUS =
            SynchedEntityData.defineId(Resident.class, net.minecraft.network.syncher.EntityDataSerializers.INT);

    /**
     * 武器偏好同步值（#49，{@link WeaponPref} 的 ordinal）。
     *
     * <p>为什么单独一条 accessor：菜单数据槽（{@code ResidentMenu.DATA_WEAPONPREF}）
     * 实测客户端收不到更新——2026-11-16 用户两轮实测"点了没反应"，探针证明
     * 服务端切档/回显全部成功，唯独 UI 不刷新，与工人状态行当年同一病根
     * （见 {@link #DATA_WORKER_STATUS} javadoc："菜单数据槽实测不可靠"）。
     * 改走实体同步通道：SynchedEntityData.set 自动 diff 推送，客户端直接读。
     */
    private static final EntityDataAccessor<Integer> DATA_WEAPONPREF_SYNC =
            SynchedEntityData.defineId(Resident.class, net.minecraft.network.syncher.EntityDataSerializers.INT);

    /**
     * 皮肤 id（v0.15 皮肤系统，如 "townsfolk/townsfolk_01"）。
     *
     * <p>为什么单独一条 accessor 而不塞 {@link #DATA_ARCHIVE}：皮肤生而不变，
     * 快照每次 syncClient 都重建对象，塞进去白耗 equals；单独 accessor 只在
     * spawn 与指派时各发一次包。空串 = 未指派/目录为空 → 客户端回退占位贴图。
     */
    private static final EntityDataAccessor<String> DATA_SKIN =
            SynchedEntityData.defineId(Resident.class, net.minecraft.network.syncher.EntityDataSerializers.STRING);

    // Append only: transient presentation, never copied into the resident's archive or NBT.
    private static final EntityDataAccessor<Integer> DATA_LIFE_AIM =
            SynchedEntityData.defineId(Resident.class, net.minecraft.network.syncher.EntityDataSerializers.INT);
    private static final EntityDataAccessor<Long> DATA_LIFE_UNTIL =
            SynchedEntityData.defineId(Resident.class, net.minecraft.network.syncher.EntityDataSerializers.LONG);
    private static final EntityDataAccessor<Long> DATA_ATTENTION_UNTIL =
            SynchedEntityData.defineId(Resident.class, net.minecraft.network.syncher.EntityDataSerializers.LONG);

    private static final EntityDataAccessor<Integer> DATA_WORK_ICON =
            SynchedEntityData.defineId(Resident.class, net.minecraft.network.syncher.EntityDataSerializers.INT);
    private static final EntityDataAccessor<Long> DATA_LIFE_EMOTE =
            SynchedEntityData.defineId(Resident.class, net.minecraft.network.syncher.EntityDataSerializers.LONG);

    private static final EntityDataAccessor<Long> DATA_LEISURE_ICON =
            SynchedEntityData.defineId(Resident.class, net.minecraft.network.syncher.EntityDataSerializers.LONG);

    private static final EntityDataAccessor<Boolean> DATA_DYLAR_ACTIVE =
            SynchedEntityData.defineId(Resident.class, net.minecraft.network.syncher.EntityDataSerializers.BOOLEAN);

    private static final EntityDataAccessor<String> DATA_ENVOY_FACTION =
            SynchedEntityData.defineId(Resident.class, net.minecraft.network.syncher.EntityDataSerializers.STRING);

    // Ephemeral model for the work surface. Never store customer stacks or components here.
    private static final EntityDataAccessor<ItemStack> DATA_SMITH_PIECE =
            SynchedEntityData.defineId(Resident.class, net.minecraft.network.syncher.EntityDataSerializers.ITEM_STACK);
    private static final EntityDataAccessor<BlockPos> DATA_SMITH_POS =
            SynchedEntityData.defineId(Resident.class, net.minecraft.network.syncher.EntityDataSerializers.BLOCK_POS);
    private static final EntityDataAccessor<Integer> DATA_NUTRITION =
            SynchedEntityData.defineId(Resident.class,net.minecraft.network.syncher.EntityDataSerializers.INT);
    public int nutritionDisplay() { return entityData.get(DATA_NUTRITION); }
    private void syncNutrition() {
        var food=getStatus().nutrition();
        entityData.set(DATA_NUTRITION,(Math.round(food.getSaturationLevel()*10)<<9)|Math.round(food.getExhaustionLevel()*10));
    }
    private long smithLastCue = Long.MIN_VALUE;
    boolean smithCueReady(long now) {
        if (smithLastCue != Long.MIN_VALUE && now >= smithLastCue && now - smithLastCue < 6) return false;
        smithLastCue = now;
        return true;
    }
    public ItemStack smithPiece() { return entityData.get(DATA_SMITH_PIECE); }
    public BlockPos smithPiecePosition() { return entityData.get(DATA_SMITH_POS); }
    void setSmithPiece(BlockPos pos, ItemStack item) {
        if (!smithPiecePosition().equals(pos)) entityData.set(DATA_SMITH_POS, pos.immutable());
        if (!smithPiece().is(item.getItem())) entityData.set(DATA_SMITH_PIECE, item.getItem().getDefaultInstance());
    }
    void clearSmithPiece() {
        if (!smithPiece().isEmpty()) entityData.set(DATA_SMITH_PIECE, ItemStack.EMPTY);
    }
    public String envoyFaction() { return entityData.get(DATA_ENVOY_FACTION); }
    public void setEnvoyFaction(String name) {
        if (!envoyFaction().equals(name)) entityData.set(DATA_ENVOY_FACTION, name);
    }

    LifeGestures.Lease lifeGesture;
    long lifeGestureSequence;
    private TownBoundedStrollGoal strollGoal;
    private com.bmf.bmfstown.mount.MountGoal mountGoal;

    /**
     * 背包（27 格）。
     *
     * <p><b>只在服务端有实际内容</b>。客户端实例的背包是空的，
     * 因为物品同步要靠 UI 打开时的容器同步（S7 做）。
     * 现在这个阶段客户端拿不到背包内容，不影响任何逻辑（逻辑都在服务端跑）。
     */
    private final ResidentInventory inventory = new ResidentInventory();

    /** 知识域（v0.11 学者）：装备/已学/研读进度，读书系统的镇民侧数据。 */
    private final com.bmf.bmfstown.entity.domain.KnowledgeState knowledge =
            new com.bmf.bmfstown.entity.domain.KnowledgeState();

    /**
     * 终身统计账本（2026-11-28）：这辈子干了多少活。
     *
     * <p>与 {@link #status} 的每日计数<b>语义完全不同</b>——那边每日清零算心情，
     * 这边永不清零刻墓碑。见 {@link com.bmf.bmfstown.entity.domain.ResidentLedger}。
     */
    private final com.bmf.bmfstown.entity.domain.ResidentLedger ledger =
            new com.bmf.bmfstown.entity.domain.ResidentLedger();

    /** 写作中的书（学者工作页专属格子；非学者恒空）。进度全在书组件里。 */
    private ItemStack writingBook = ItemStack.EMPTY;

    /** 抄写中的书（学者抄书模式的过程物，v0.10.3；生命周期与写作中的书完全一致）。 */
    private ItemStack copyingBook = ItemStack.EMPTY;

    /** 跟随目标镇民（学者实践观察用；null = 没在跟随）。 */
    @Nullable
    private UUID followResidentId;

    /**
     * 工作货列（酒保在途料等 Goal 手上的批货；平时恒空）。
     *
     * <p>2026-11-18 用户拍板"货列补持久化"：酒保取料→投桶隔着一段走路，
     * 这批料既不能进背包（蜂蜜瓶是食物，会被自己的进食行为吃掉；中断回滚
     * 的归属也必须精确到"这一轮的料"），又不能只活在 Goal 内存里——存档/
     * 区块卸载正好落在搬运窗口就凭空消失。挪到镇民身上随实体存档：
     * 读档后 Goal 从头跑，首轮 SCAN 见货列非空即孤儿回收（交还酒窖）。
     */
    private final java.util.List<ItemStack> workCargo = new java.util.ArrayList<>();
    private final java.util.List<ItemStack> townOrderCargo = new java.util.ArrayList<>();
    final WorkshopReturns workshopReturns = new WorkshopReturns();

    public java.util.List<ItemStack> townOrderCargo() {
        return this.townOrderCargo;
    }

    /** 工作货列（Goal 直接以引用操作，见字段注释）。 */
    public java.util.List<ItemStack> getWorkCargo() {
        return this.workCargo;
    }



    /**
     * 城镇归属检查的倒计时（tick）。
     *
     * <p>见 {@link #tickTownConfinement()}：每 20 tick（1 秒）查一次
     * "我还在不属于我的城镇范围吗"。不用每 tick 查——城镇边界
     * 不会一秒变一次，省下来的性能留给寻路。
     */
    private int townCheckCooldown = 0;

    /** 人在城外、回城进行中（职业 Goal 挂起，导航权归回城逻辑，2026-11-19）。 */
    private boolean confinedReturning = false;
    /** 跨区放行的进度验收：上次检查的位置（相同=原地踏步）。 */
    private BlockPos lastExemptPos = null;
    /** 跨区放行的原地踏步计数（≥3 掐路径重选，2026-11-19）。 */
    private int exemptStallCount = 0;
    /** 回城路径当前目标（日志去重用：同目标只报一次）。 */
    private BlockPos returnLogTarget = null;
    /** 回城放弃的截止时刻（gameTime），之前不再重发回城寻路。 */
    private long returnBlockedUntil = 0L;
    /** 楔死观察：上次检查的位置（相同=没挪窝）。 */
    private BlockPos wedgePos = null;
    /** 楔死观察：从这个位置开始驻留的时刻（gameTime）。 */
    private long wedgeSince = 0L;

    /** 回城、酒馆演唱等临时状态结束后，可恢复正常作息。 */
    public boolean jobSuspended() {
        return this.confinedReturning
                || this.leisureGoal != null && this.leisureGoal.isPerformingTavernSong();
    }

    /** 访客由来访域调度，不接本镇岗位或普通漫步；仍可临时跟唱。 */
    boolean localDutyBlocked() {
        return this.identity.isForeignVisitor() || jobSuspended();
    }

    /** 进食冷却剩余 tick 数。 */
    private int eatCooldown = 0;

    /**
     * 六域持久数据（v0.8.2 重构）：身份 / 成长 / 偏好 / 状态 / 特性 / 岗位。
     * 各域自带 save/load，挂在 NBT 的 "Domains" 子标签下。
     * 客户端实例的域对象是空壳——客户端一律读 {@link #getArchive()} 快照。
     */
    private final Identity identity = new Identity();
    private final Growth growth = new Growth(() -> DylarMemory.active(this));
    private final Prefs prefs = new Prefs();
    private final com.bmf.bmfstown.preference.ResidentPreferences preferences =
            new com.bmf.bmfstown.preference.ResidentPreferences(this.prefs.preferenceState());

    public void refreshPreferences(ServerLevel level) {
        // NeoForge may deserialize residents off-thread; don't build or publish shared indexes there.
        // The first normal AI tick/read on the game thread fills the authoritative archive.
        if (level.getServer().isSameThread()) preferences.refresh(this, level);
    }

    /** 服务端行为读取最新有效值，不等下一次面板同步；客户端只读档案。 */
    public List<com.bmf.bmfstown.entity.domain.PreferenceView> effectivePreferenceViews() {
        if (level() instanceof ServerLevel sl && sl.getServer().isSameThread()) {
            refreshPreferences(sl);
            return preferences.views();
        }
        return getArchive().preferenceViews();
    }

    public boolean likesPreferenceAny(java.util.Set<String> ids) {
        if (!(level() instanceof ServerLevel sl)) return false;
        refreshPreferences(sl);
        return preferences.likesAny(ids);
    }

    public boolean dislikesPreference(String id) {
        if (!(level() instanceof ServerLevel sl)) return false;
        refreshPreferences(sl);
        return preferences.dislikes(id);
    }

    public java.util.Set<String> pendingPreferences(String category) {
        if (!(level() instanceof ServerLevel sl)) return java.util.Set.of();
        refreshPreferences(sl);
        return preferences.pending(sl, category);
    }

    public void notePreference(String id) {
        if (id != null && level() instanceof ServerLevel sl) {
            refreshPreferences(sl);
            preferences.note(this, sl, id);
        }
    }

    public void notePreferenceFood(java.util.Set<String> ids) {
        notePreferenceFood(ids, ItemStack.EMPTY);
    }

    public void notePreferenceFood(java.util.Set<String> ids, ItemStack consumed) {
        if (level() instanceof ServerLevel sl && !ids.isEmpty()) {
            refreshPreferences(sl);
            preferences.noteMeal(this, sl, ids, consumed);
        }
    }

    private final Status status = new Status();
    private final TraitState traitState = new TraitState();
    private final JobState jobState = new JobState();
    /** 记忆仓（第七域，v0.9.1 表达层）：印象池+铭记（P1 仅印象池生效）。 */
    private final com.bmf.bmfstown.entity.domain.MemoryState memoryState = new com.bmf.bmfstown.entity.domain.MemoryState(this::getPersistentData, () -> DylarMemory.active(this));
    /** 称号（第九域，v0.16 数据结构先行）：已获得+佩戴，显示接线后补。 */
    private final com.bmf.bmfstown.entity.domain.TitleState titleState = new com.bmf.bmfstown.entity.domain.TitleState();

    // ---- 觅食状态（就餐区箱子补给，v0.6） ----
    // 状态机：NONE（空闲）→ GO_ZONE（去就餐区）→ GO_CHEST（去箱子）
    //        → TAKE（开箱停留半秒再拿）→ NONE
    private enum ForageState { NONE, GO_ZONE, GO_CHEST, TAKE }

    private ForageState forageState = ForageState.NONE;
    /** 已锁定的目标箱子。 */
    @Nullable
    private BlockPos forageChest = null;
    /** 触发检查节流：每 20 tick 才巡一遍"饿了没食物"，别每 tick 扫背包。 */
    private int forageCheckCooldown = 0;
    /** 找不到可用就餐箱后的重试倒计时（配置 ai.forageRetryTicks）。 */
    private int forageRetryCooldown = 0;
    /** 已有储备时的可选补餐探查；不阻塞正常吃饭、背包清空后的补货或其他镇民。 */
    private long nextSupplementCheck = Long.MIN_VALUE;
    private long nextForageWarning = Long.MIN_VALUE;
    /** 本轮觅食已进行的 tick 数（超时兜底）。 */
    private int forageTicks = 0;
    /** 重推导航的间隔倒计时——寻路失败时 isDone 每 tick 为 true，不挡的话 8 次重试 8 tick 烧光。 */
    private int forageRepathDelay = 0;
    /** 导航被打断后"再推一把"的次数（防无限重推）。 */
    private int forageRepicks = 0;
    /** TAKE 状态的停留倒计时（开箱动画时间）。 */
    private int takeDelay = 0;

    // ---- 睡眠状态（住宅区床位，v0.7） ----
    // 状态机：AWAKE（醒着）→ GO_HOME（回住宅区）→ FIND_BED（挑空床）
    //        → SLEEPING（躺下）→ AWAKE
    private enum SleepState { AWAKE, GO_HOME, FIND_BED, SLEEPING }

    private SleepState sleepState = SleepState.AWAKE;

    /**
     * 叫醒差事（用户定稿：夜里被点单就起床带路，不躺回去）。
     * 睡姿与床占用旗标由原版 {@code stopSleeping} 清理，状态机由 {@link #abortSleep} 归位；
     * 差事期间 {@link #tickSleep} 会跳过（带路目标挂着），带完自动恢复夜间回床流程。
     */
    public void wakeUpForErrand() {
        if (this.isSleeping() || this.getPose() == net.minecraft.world.entity.Pose.SLEEPING) {
            this.stopSleeping();
        }
        this.abortSleep();
    }

    /**
     * 威胁唤醒（勇气 Goal 专用，v0.14 修复"躺着逃跑"）：
     * 怪物逼近/袭击触发逃跑或还手时，先真正起床再跑。
     *
     * <p>原版只在<b>实际受伤</b>时唤醒睡着实体；逃跑 Goal 常在没挨打时
     * 就触发（怪物进 fleeDistance 即逃），此时若不清睡姿，导航照跑、
     * 人却保持 {@code Pose.SLEEPING}——就是"躺在床上滑行"的来源。
     * 且 {@link #tickSleep} 在 SLEEPING 态每 tick 压导航，与逃跑导航互相打架。
     *
     * <p>走"被吵"路径（{@link #wakeFromBed}(false)）：清睡姿 + 5 秒防回床
     * 冷却——怪物还在旁边就躺回去只会再演一遍。
     */
    public void wakeUpForThreat() {
        if (this.isSleeping() || this.getPose() == net.minecraft.world.entity.Pose.SLEEPING) {
            this.wakeFromBed(false);
        } else if (this.sleepState == SleepState.SLEEPING) {
            // 原版受伤唤醒已清睡姿、状态机还挂在 SLEEPING：就地归位
            // （不然 tickSleep 的 SLEEPING 分支还会压几 tick 导航）
            this.sleepState = SleepState.AWAKE;
            this.targetBed = null;
            this.sleepTravelTicks = 0;
            this.sleepKickCooldown = 100;
        }
    }

    // ------------------------------------------------------
    //  群体支援呼救（v0.14）：邻居遇袭 → 不胆小者助战
    // ------------------------------------------------------

    /** 最近一次收到的呼救（袭击邻居的攻击者），5 秒内有效。 */
    @Nullable
    private LivingEntity alarmAttacker;
    /** 呼救剩余有效 tick 数。 */
    private int alarmTicks;

    /**
     * 收到呼救：邻居 {@code victim} 被攻击者 {@code attacker} 打了。
     * 是否参战由 {@link CourageGoals.AssistGoal} 按勇气轴判定，这里只记录。
     */
    public void raiseAlarm(@Nullable LivingEntity attacker) {
        // An offender can be inside the alarm radius; do not replace a genuine alarm with itself.
        if (attacker == this) return;
        this.alarmAttacker = attacker;
        this.alarmTicks = 100; // 5 秒内响应有效
    }

    /**
     * 当前有效的呼救攻击者（不消费，供 AssistGoal 反复判）；过期/死亡自动作废。
     */
    @Nullable
    public LivingEntity currentAlarm() {
        if (this.alarmAttacker != null) {
            if (this.alarmTicks-- <= 0 || !this.alarmAttacker.isAlive()) {
                this.alarmAttacker = null;
                this.alarmTicks = 0;
            }
        }
        return this.alarmAttacker;
    }

    /** 呼救已响应/已过期：清空。 */
    public void clearAlarm() {
        this.alarmAttacker = null;
        this.alarmTicks = 0;
    }
    /** 已锁定的目标床位（住宅区内扫描得出，HEAD 坐标）。 */
    @Nullable
    private BlockPos targetBed = null;
    /** 住宅区床位缓存：扫描有成本，按配置间隔刷新。 */
    private final List<BlockPos> cachedBeds = new ArrayList<>();
    /** 床位几何缓存与住宅绑定，使用服务端 gameTime（不受选床阶段或改时间影响）。 */
    @Nullable
    private TownZone cachedBedsZone;
    private long bedCacheUntil;
    /** 本次夜间出行的住宅，途中改绑或重框时丢弃旧路径与目标床。 */
    @Nullable
    private TownZone sleepTravelZone;
    /** 夜晚入睡检查节流（tick）。 */
    private int sleepCheckCooldown = 0;
    /** 本轮回家/找床已进行的 tick 数（超时兜底）。 */
    private int sleepTravelTicks = 0;
    /** 睡觉失败后的重试倒计时（tick）。 */
    private int sleepRetryCooldown = 0;
    /**
     * 被吵醒后的"冷静期"（tick）。
     * 被玩家从床上赶下来就立刻重新躺回去的话，玩家根本赶不动他，
     * 所以吵醒后 100 tick（5 秒）内不允许再次自动入睡。
     */
    private int sleepKickCooldown = 0;

    // ---- 战士工作状态 ----
    // 模式与锚点（岗哨方块/跟随目标）在 JobState 域（v0.8.2 六域重构）；
    // 同步值存在实体同步数据 DATA_WORK 上（见 getWorkMode）；
    // 互斥由 setWorkMode 保证：设置一种时另一种（连同旧数据）一并清除。

    // ==========================================================
    //  进食（原子操作：一口 = 一次完整的对调-吃-换回）
    // ==========================================================

    /*
     * 设计原则：<b>一口是原子的</b>。
     *
     * 一次「饿了 → 主手对调 → 吃一口 → 消耗 + 涨饥饿 → 换回来」是不可分割的
     * 完整动作。跑完之后实体回到"什么都没发生过"的干净状态：主手是剑、
     * 背包是它该有的样子、没有任何残留字段。
     *
     * "一直吃到饱"不是靠一个长的会话循环实现的，而是靠<b>冷却驱动的重复调用</b>：
     * 这一口吃完、换回剑、进冷却；冷却结束后如果还饿，就再走一遍完整流程。
     *
     * 为什么这样更好：
     *   · 主手被占用的时间窗口就是 32 tick（吃一口的时长），
     *     而不是"吃到饱"的总时长。被打断的窗口小得多。
     *   · 冷却期间他是自由的：主手是剑、可以正常行走/看人/挨打。
     *   · 不需要"会话""被打断"这些状态，字段从 5 个降到 3 个。
     *   · 每个出口都回到同一个干净状态，没有半截状态可言。
     */

    /**
     * 正在吃的那份食物在背包里原来的槽位；{@code -1} = 没在对调状态。
     *
     * <p>有效期覆盖<b>整堆</b>：从第一口对调开始，一直到这堆吃完 / 吃饱 /
     * 被打断才置回 {@code -1}。中途每嚼一口都不变。
     *
     * <p>对调之后，这个槽位里放的是<b>主手原来那件东西</b>（剑），
     * 而不是食物——食物已经上主手了。所以这里不是"食物槽"，是"对调槽"。
     */
    private int eatingSlot = -1;

    /**
     * 战士盾牌知识书的运行时观测（不落档）：换书/死亡/卸载即清空。
     * 只存剑盾术需要的短时近战出手间隔，以及当前生效书的快照。
     *
     * <p>惰性创建而不是字段初始化：原版 {@code Mob} 构造器会先调用
     * {@code registerGoals}，此时子类字段初始化还没执行；近战 Goal 在构造时
     * 就要登记自己供状态机读取剩余冷却，必须能安全拿到 State。
     */
    private WarriorShieldCombat.State shieldCombatState;

    /** 盾牌战斗状态的同包访问器（服务端 AI 与 GameTest 共用）。 */
    WarriorShieldCombat.State shieldCombatState() {
        if (this.shieldCombatState == null) {
            this.shieldCombatState = new WarriorShieldCombat.State();
        }
        return this.shieldCombatState;
    }

    /** 饱食度归零的起始时刻（gameTime；MIN = 当前不饿）——真·挨饿宽限计时用。 */
    private long hungerZeroSince = Long.MIN_VALUE;

    /**
     * 这一口正在吃的食物（主手上那份，也就是整个食物堆）。
     *
     * <p>吃完后通常变成空气；如果是蘑菇煲/药水这类，会变成空碗/玻璃瓶。
     *
     * <p><b>注意：这个栈在吃完之后就读不到了。</b>
     * {@code setItemSlot} 存的是<b>同一个对象引用</b>，而
     * {@code LivingEntity.startUsingItem} 也是直接引用它。
     * 等 {@code completeUsingItem} 跑完，原版 {@code Item.finishUsingItem}
     * 已经把这个对象消耗成"空气"了，此时再 {@code get(DataComponents.FOOD)}
     * 只会拿到 {@code null}。
     * 所以营养值必须在开始吃之前存进 {@link #eatingNutrition}。
     */
    private ItemStack eatingFood = ItemStack.EMPTY;

    /**
     * 这一口的营养值。**在开始吃之前就要取好**，原因见 {@link #eatingFood}。
     *
     * <p>用 {@code -1} 表示"没有有效营养值"。
     */
    private int eatingNutrition = -1;

    /**
     * "使用状态已结束、但还没等到结算回调"的等待计数。
     *
     * <p>见 {@link #tickEating()} 里的说明：原版 tick 链中
     * {@code completeUsingItem} 与 {@code customServerAiStep} 的先后不可控，
     * 所以不能用"这一 tick 有没有结算"来判断是否被打断，
     * 而是给一个短窗口等结算回调。窗口内来了就是正常吃完，
     * 超时没来才是被打断。
     */
    private int awaitingSettle = 0;

    /**
     * 等待结算的容忍 tick 数。
     *
     * <p>取值 2 的理由：同一个 tick 内两种顺序都有可能，
     * 留 1 tick 余量应对"结算在下一 tick 才发生"的情况。
     * 再大就会让"被打断后主手迟迟不还原"变得可感知。
     */
    private static final int SETTLE_GRACE_TICKS = 2;

    /**
     * 构造。
     *
     * <p>参数类型必须是 {@code EntityType<? extends Resident>}，
     * 不能写 {@code EntityType<Resident>} —— 否则以后做子类时泛型不兼容。
     */
    public Resident(EntityType<? extends Resident> type, Level level) {
        super(type, level);
        this.moveControl = new ResidentSwimControl(this);
        this.inventory.setOnChange(() -> this.diningMeal.inventoryChanged(this));
        // 原版把火伤格视为高代价但可通行。仅禁实际火伤节点，保留相邻 DANGER_FIRE。
        this.setPathfindingMalus(PathType.DAMAGE_FIRE, -1.0F);
        // 阻止自然消失：原版生物离玩家太远会被清除，镇民不该这样
        this.setPersistenceRequired();
        // 名字常显（配合下面的 shouldShowName）
        this.setCustomNameVisible(true);
        // 首份同步快照（/summon 的镇民不走 finalizeSpawn/readAdditionalSaveData）
        this.syncClient();
    }

    // ==========================================================
    //  属性
    // ==========================================================

    /**
     * 属性表。注意这是 <b>static</b> 方法 ——
     * NeoForge 在注册阶段通过 {@code EntityAttributeCreationEvent} 调用它，
     * 为每个 EntityType 构建一份模板，而非每个实例构建一次。
     *
     * <p>数值参考原版村民（血量 20、移速 0.5），略作调整：
     * <ul>
     *   <li>血量 20 = 10 颗心，与村民一致，不至于一刀死</li>
     *   <li>移速 0.5 = 村民速度，走起来不慌不忙，符合「镇民」气质</li>
     *   <li>跟随范围 32 = 比村民（48）小，减少寻路压力</li>
     * </ul>
     */
    public static AttributeSupplier.Builder createAttributes() {
        // 注意：属性注册早于配置加载，必须走带兜底的读取
        //（直接 Config.MAX_HEALTH.get() 会在启动期抛 IllegalStateException）
        // ATTACK_SPEED 必须注册：BAC 狂暴附着物（客人喝酒喝出来的 Raging）
        // tick 时无判空直接 getAttribute(ATTACK_SPEED).addTransientModifier，
        // 缺这个属性=居民 tick 即 NPE 崩服（2026-11-19 崩溃报告实锤）。
        // 基值 4.0 = 原版默认（徒手 4 次/秒）。
        // STEP_HEIGHT 1.0（2026-11-19 实测"还是跳不起来"的正解——用户开
        // 辅助功能自动跳跃能直接上酒桶点破的）：原版 0.6 上不去满格方块，
        // 靠寻路器插跳节点+楔死自救兜底；1.0 = 玩家自动跳跃同款，走进
        // 1 格高的酒桶/台阶直接迈上去（collision 步进抬起），跳不过/楔进
        // 缝这类问题在移动层就不发生。马同款步高，无副作用。
        return PathfinderMob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, Config.maxHealthOrDefault())
                .add(Attributes.MOVEMENT_SPEED, Config.movementSpeedOrDefault())
                .add(Attributes.FOLLOW_RANGE, Config.followRangeOrDefault())
                .add(Attributes.ATTACK_DAMAGE, Config.attackDamageOrDefault())
                .add(Attributes.ATTACK_SPEED, 4.0D)
                .add(Attributes.STEP_HEIGHT, 1.0D);
    }

    // ==========================================================
    //  AI
    // ==========================================================

    /**
     * 注册 AI 目标。
     *
     * <p>{@code goalSelector} 中每个 Goal 有优先级（数字越小越优先），
     * 同一时刻只有一个 Goal 能占用移动控制权（{@code MOVE} / {@code LOOK}）。
     * 高优先级会抢占低优先级，结束后低优先级自动恢复 ——
     * 这是后续「饿了要吃饭」能打断「随便溜达」的机制基础。
     */
    /**
     * 寻路把"关闭的木门"当可通行节点（村民同款）。
     * 只改节点评估口径，不在此处理开关门——开关门由 {@link OpenDoorGoal} 表演。
     */
    @Override
    protected PathNavigation createNavigation(net.minecraft.world.level.Level level) {
        GroundPathNavigation navigation = new ResidentGroundNavigation(this, level);
        navigation.setCanOpenDoors(true);
        return navigation;
    }

    /**
     * 居民之间互不推挤（可关，{@link Config#RESIDENT_NO_PUSH}）。
     * 2026-11-19 实测"每次取水必卡"的物理机制：酒馆平台人多，1 格宽的
     * 围挡走廊（桶排与含水树叶之间）两头对撞=互相顶死——原版实体互推
     * 让双方都原地抖动，跳也跳不出去（轻量脱困救不动），只能等楔死传送
     * 兜底。互不推挤后走廊单通，对撞消失；玩家与怪物照常推。副作用是
     * 拥挤时居民会重叠站位（大量 NPC mod 同款取舍）。
     */
    @Override
    public void push(net.minecraft.world.entity.Entity entity) {
        if (entity instanceof Resident && Config.RESIDENT_NO_PUSH.get()) {
            return;
        }
        super.push(entity);
    }

    @Override
    protected void registerGoals() {
        // 优先级 0：掉水里先浮上来。几乎所有陆地生物都有这条
        this.goalSelector.addGoal(0, new ResidentSwimControl.FallbackFloat(this));
        this.hazardEscape = new HazardEscapeGoal(this);
        this.goalSelector.addGoal(0, this.hazardEscape);
        this.goalSelector.addGoal(0, this.litChargeEscape = new LitChargeEscapeGoal(this));
        this.goalSelector.addGoal(1, this.swimToBank = new SwimToBankGoal(this));

        // 优先级 1：面板被玩家查看时面向玩家站定（原版村民同款）。
        // 占 MOVE+LOOK 旗标，压过漫步(5)与战斗移动(3/4)——有人开着面板时他不干活
        this.goalSelector.addGoal(2, new BookRetreatGoal(this));
        this.goalSelector.addGoal(1, new FaceInteractingPlayerGoal());

        // 优先级 5：随便溜达（避开水面，免得走进去淹死）。
        // 有城镇归属时，漫步目标会被限制在城镇长方体内（见 TownBoundedStrollGoal）
        this.strollGoal = new TownBoundedStrollGoal(this, Config.STROLL_SPEED.get());
        this.goalSelector.addGoal(4, new com.bmf.bmfstown.town.MigrantArrivalGoal(this));
        this.goalSelector.addGoal(5, new CompulsiveChecks.ReturnLook(this));
        this.goalSelector.addGoal(5, this.strollGoal);

        // 优先级 6：看向附近的玩家
        this.goalSelector.addGoal(6, new LookAtPlayerGoal(this, Player.class, 8.0F));

        // 优先级 7：无事可做时东张西望
        this.goalSelector.addGoal(7, new RandomLookAroundGoal(this));

        // ---- 战士工作（只在 workMode 对应时激活，见 WarriorGoals） ----
        // 移动战（近战攻击）优先级 3，能打断漫步；
        // 跟随/站岗两个移动 Goal 优先级 4，由 workMode 互斥，同时只活一个。
        // Pursuit intent is carried by the active melee path, not a second speed multiplier.
        this.goalSelector.addGoal(3, new WarriorShieldCombat.ShieldAwareMeleeAttackGoal(this,
                com.bmf.bmfstown.config.Speeds.normal(), true));
        // 只有玩家确实远离战场时才能抢占近战；普通随行仍让位给近战与盾牌。
        this.goalSelector.addGoal(2, new WarriorGoals.FollowPlayerGoal(this, true));
        this.goalSelector.addGoal(4, new WarriorGoals.FollowPlayerGoal(this, false));
        this.goalSelector.addGoal(4, new WarriorHandoverGoal(this));
        this.goalSelector.addGoal(4, new EquipmentRepairGoal(this));
        this.goalSelector.addGoal(4, new SmithOrderGoal(this));
        this.goalSelector.addGoal(4, new ArmoryGoal(this));
        this.goalSelector.addGoal(5, new WarriorGoals.GuardPostGoal(this));
        // ---- 工人工作（只在职业=工人且白天激活，见 WorkerGoal） ----
        // 与战士工作 Goal 靠职业天然互斥（一个镇民只有一个职业）
        this.goalSelector.addGoal(4, new FarmGoal(this));
        this.goalSelector.addGoal(4, new ChefPrepGoal(this));
        this.goalSelector.addGoal(4, new ChefGoal(this));
        this.workerGoal = new WorkerGoal(this);
        this.goalSelector.addGoal(4, this.workerGoal);
        // ---- 簿记员带路（一次性差事，见 BookkeeperGoal） ----
        this.goalSelector.addGoal(4, new BookkeeperGoal(this));
        // ---- 学者写书（v0.11：图书馆/讲台自动认领，见 ScholarGoal） ----
        // 跟随观察（途径 B）与写作互斥（两 Goal 各自 canUse 判 followResidentId）
        this.goalSelector.addGoal(3, new BindingGoal(this));
        this.goalSelector.addGoal(4, new ScholarGoal(this));
        this.goalSelector.addGoal(4, new ScholarFollowGoal(this));
        // ---- 炼金术士真酿造（v0.12：酿造台岗位池自动认领，见 AlchemistGoal） ----
        this.alchemistGoal = new AlchemistGoal(this);
        this.goalSelector.addGoal(4, this.alchemistGoal);
        // ---- 烟火工匠两段真合成（v0.13：工作台岗位池自动认领，与工人共池先到先得，
        //      见 FireworksmanGoal 与 designs/fireworksmaker.md） ----
        this.fireworksGoal = new FireworksmanGoal(this);
        this.goalSelector.addGoal(4, this.fireworksGoal);
        // ---- 酒保采集入库（v0.16 酒馆第一步：TAVERN 区内奶/蜜→库存容器，
        //      见 TavernkeepGoal 与决策 #63） ----
        this.goalSelector.addGoal(4, new TavernkeepGoal(this));
        // ---- 石匠拆解建材（v0.17：登记容器里的旧建材 → 石材/木材/碎沙，
        //      在**切石机岗位**上工作，见 StonemasonGoal 与 material/SalvageRecipes） ----
        this.stonemasonGoal = new StonemasonGoal(this);
        this.goalSelector.addGoal(3, new MasonDecorationGoal(this, this.stonemasonGoal));
        this.goalSelector.addGoal(4, this.stonemasonGoal);
        // ---- 收尾归还待办（#72：stop() 理货够不着容器时挂待还任务，
        //      这里走去最近能收的登记容器再还+开箱表演。优先级 3：
        //      压过工作(4)与闲暇(5)、让位开门/逃跑(2)——还完货再干别的） ----
        this.goalSelector.addGoal(3, new ReturnCargoGoal(this));

        // ---- 闲暇活动（v0.10.3：动态活动池——闲逛/图书馆看闲书，优先级 5
        //      低于工作/战士 Goal；窗口判定见 LeisureGoal，读书逻辑在
        //      leisure.LibraryReadActivity，替代已废弃的 ReadingGoal） ----
        this.leisureGoal = new com.bmf.bmfstown.leisure.LeisureGoal(this);
        this.goalSelector.addGoal(5, this.leisureGoal);
        // ---- 开门/关门（原版村民同款，用户定稿） ----
        // DoorInteractGoal 系不占 MOVE/LOOK 旗标（构造器无 setFlags，已核对字节码）：
        // 寻路撞上关闭的木门时它并行启动——开门、等走过、再关门。
        // 铁门照旧进不去（村民同款）；栅栏门不管（村民也不管）。
        this.goalSelector.addGoal(2, new TraitDoorGoal(this));
        // 勇气轴逃跑（v0.14）：仅非战士且轴值<50；敌对生物逼近即逃，压过工作/漫步。
        this.goalSelector.addGoal(1, new CourageGoals.CourageFleeGoal(this));
        this.mountGoal = new com.bmf.bmfstown.mount.MountGoal(this);
        this.goalSelector.addGoal(2, this.mountGoal);
        this.shelterGoal = new ShelterGoal(this);
        this.goalSelector.addGoal(2, this.shelterGoal);
        // 索敌：锚点半径内的敌对生物（跟随=玩家身边，站岗=岗哨周围，半径随勇气轴修正）。
        // 被打还手是所有镇民的保底本能（v0.14 起走 CourageGoals.RetaliateGoal：
        // 永不还手玩家；非战士需勇气轴值>50 才还手，否则逃）。
        this.targetSelector.addGoal(2, new WarriorGoals.MonsterTargetGoal(this));
        this.targetSelector.addGoal(3, new CourageGoals.RetaliateGoal(this));
        // 群体支援（v0.14）：邻居遇袭呼救，不胆小者（战士/勇气≥35）入场助战。
        // 优先级 4 压在自卫(3)之下——自己在挨打时永远先顾自己。
        this.targetSelector.addGoal(4, new CourageGoals.AssistGoal(this));
    }

    // ==========================================================
    //  同步数据
    // ==========================================================

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        // 默认档案快照：先给一份"满饥饿中性心情"的，finalizeSpawn/读档后 syncClient 替换
        builder.define(DATA_ARCHIVE, ResidentSnapshot.defaults());
        builder.define(DATA_WORK, WorkMode.NONE.ordinal());
        builder.define(DATA_WORKER_VISUAL, false);
        builder.define(DATA_SCHOLAR_VISUAL, false);
        builder.define(DATA_WORKER_STATUS, 0);
        builder.define(DATA_WEAPONPREF_SYNC, 0);
        builder.define(DATA_SKIN, "");
        builder.define(DATA_LIFE_AIM, 0);
        builder.define(DATA_LIFE_UNTIL, 0L);
        builder.define(DATA_ATTENTION_UNTIL, 0L);
        builder.define(DATA_WORK_ICON, 0);
        builder.define(DATA_LIFE_EMOTE, 0L);
        builder.define(DATA_LEISURE_ICON, 0L);
        builder.define(DATA_DYLAR_ACTIVE, false);
        builder.define(DATA_SMITH_PIECE, ItemStack.EMPTY);
        builder.define(DATA_SMITH_POS, BlockPos.ZERO);
        builder.define(DATA_ENVOY_FACTION, "");
        builder.define(DATA_NUTRITION,50<<9);
    }

    /**
     * 把四域（Identity/Growth/Prefs/Status）的当前值打包推进同步通道。
     * 服务端在任何域数据变更后调用；SynchedEntityData.set 内部比较新旧值，
     * 不同才发包，同值调用无流量。客户端调用是空操作（域对象在客户端是空壳）。
     */
    public void syncClient() {
        if (this.level() != null && this.level().isClientSide()) {
            return;
        }
        this.entityData.set(DATA_DYLAR_ACTIVE, DylarMemory.active(this));
        // Refresh cached authoritative preference views, not client-side guesses.
        if (this.level() instanceof ServerLevel sl && this.prefs.preferenceState().initialized()) {
            refreshPreferences(sl);
        }
        // 写作/抄写进度百分比（学者工作页进度条；快照 equals 去重——没变化不发包）
        int writingPercent = wipPercent(this.writingBook);
        int copyingPercent = wipPercent(this.copyingBook);
        // Visitors can read the public name without access to the town handbook.
        Town homeTown = this.identity.townId() == null ? null
                : com.bmf.bmfstown.town.TownSaveData.get((ServerLevel) this.level()).findTown(this.identity.townId());
        this.entityData.set(DATA_ARCHIVE, ResidentSnapshot.of(
                this.identity, this.growth, this.prefs, this.status, this.knowledge,
                writingPercent, copyingPercent,
                // 年龄 / 在镇天数：<b>服务端算好再发</b>。客户端没有 ServerLevel，
                // 让它拿 birthDay/arrivalDay 自己算会每帧跳（§3.5 的取舍）。
                //
                // ⚠ 这两个量的"未知"是 **-1**，不是 UNKNOWN_DAY：
                // 客户端渲染只认 -1（见 ResidentScreen 的 `>= 0` 判定），
                // 而 server 端内部哨兵是 Long.MIN_VALUE。转换在下面 done。
                this.identity.ageYears(com.bmf.bmfstown.calendar.TownCalendar
                        .absoluteDay((net.minecraft.server.level.ServerLevel) this.level())),
                com.bmf.bmfstown.entity.domain.AgingRolls.daysSince(
                        com.bmf.bmfstown.calendar.TownCalendar
                                .absoluteDay((net.minecraft.server.level.ServerLevel) this.level()),
                        this.identity.arrivalDay()),
                com.bmf.bmfstown.town.ForeignVisits.origin(this), this.jobState.takesTownOrders(), this.getMood(), displayPreferences((ServerLevel) this.level()),
                com.bmf.bmfstown.preference.PreferenceMasquerade.applies(this),
                homeTown == null ? null : homeTown.name(), this.status.effectiveAxesView(this)));
        // 武器偏好（读档后域对象可能带档位而实体通道还是初值——顺路校正；
        // SynchedEntityData diff 推送，无变化零流量）
        this.entityData.set(DATA_WEAPONPREF_SYNC, this.jobState.weaponPref().ordinal());
    }

    private List<com.bmf.bmfstown.entity.domain.PreferenceView> displayPreferences(ServerLevel level) {
        return com.bmf.bmfstown.preference.PreferenceMasquerade.project(this, level, this.preferences.views());
    }

    /** 失忆排期跟随人物而非临时实体编号，客户端只读服务端当前判定。 */
    public boolean dylarActive() {
        return this.entityData.get(DATA_DYLAR_ACTIVE);
    }

    void projectDylar(boolean active) {
        if (active != dylarActive()) syncClient();
    }

    public boolean isFreeStrolling() {
        return strollGoal != null && strollGoal.strolling && strollGoal.buildingTarget == null
                && !getNavigation().isDone() && !isShelterHazardEscaping();
    }

    /** Server-only; a visual lease must always yield to the actual activity, including MOVE-only escape. */
    public boolean isLifeGestureUnsafe() {
        return unsafeAmbientAction(false);
    }

    /** Watching needs no free hand or dialogue channel. Still yield to using items and other tasks. */
    public boolean isPublicWatchUnsafe() {
        return unsafeAmbientAction(true);
    }

    private boolean unsafeAmbientAction(boolean watching) {
        if (!(level() instanceof ServerLevel level) || !isAlive() || isRemoved() || isNoAi()
                || isSleeping() || isSleepRoutineActive() || isPassenger() || isUsingItem()
                || hurtTime > 0 || isOnFire() || isInWaterOrBubble() || isInLava() || isUnderThreat()
                || isWorkerVisual() || isScholarVisual() || isInteractionValid()
                || isForaging() || getBookkeeperFindTarget() != null
                || !watching && (!getMainHandItem().isEmpty() || !getOffhandItem().isEmpty())
                // WRITE / COPY describe a standing assignment, not current work: off-duty scholars can read.
                || localDutyBlocked() || WarriorDuty.active(this)
                || !watching && leisureGoal != null && leisureGoal.hasQueuedLeisure()
                || !watching && !com.bmf.bmfstown.social.DialogEngine.isMouthFree(this, level.getGameTime())
                || isShelterHazardEscaping() || hazardEscape != null && hazardEscape.canUse()) return true;
        for (var running : this.goalSelector.getAvailableGoals()) {
            if (!running.isRunning() || running.getGoal() == strollGoal) continue;
            // A reading visit owns MOVE itself. An unrelated visit must preempt a previous observation.
            if (running.getGoal() == leisureGoal && (lifeGesture == null || lifeGesture.kind == LifeGestures.RECALL)) continue;
            if (running.getFlags().contains(Goal.Flag.MOVE)) return true;
        }
        return false;
    }

    void beginGuardStroll() { this.mountGoal.beginStroll(); }
    void endGuardStroll() { this.mountGoal.endStroll(); }

    @Override
    public void removeVehicle() {
        var previous = getVehicle();
        super.removeVehicle();
        if (previous != null && getVehicle() != previous && mountGoal != null) {
            mountGoal.dismounted(previous);
        }
    }

    public int lifeGestureAim() { return this.entityData.get(DATA_LIFE_AIM); }
    public long lifeGestureUntil() { return this.entityData.get(DATA_LIFE_UNTIL); }
    public long lifeAttentionUntil() { return this.entityData.get(DATA_ATTENTION_UNTIL); }

    public int workIconId() { return this.entityData.get(DATA_WORK_ICON); }
    public long lifeEmote() { return this.entityData.get(DATA_LIFE_EMOTE); }

    public void setWorkIconId(int id) {
        if (this.level() instanceof ServerLevel) this.entityData.set(DATA_WORK_ICON, id);
    }

    public long leisureIcon() { return this.entityData.get(DATA_LEISURE_ICON); }

    public void setLeisureIcon(long stamp) {
        if (this.level() instanceof ServerLevel) this.entityData.set(DATA_LEISURE_ICON, stamp);
    }

    public void setLifeEmote(long value) {
        if (this.level() instanceof ServerLevel) this.entityData.set(DATA_LIFE_EMOTE, value);
    }

    void syncLifeGesture(int aim, long until) {
        this.entityData.set(DATA_LIFE_AIM, aim);
        this.entityData.set(DATA_LIFE_UNTIL, until);
    }

    public void setLifeAttentionUntil(long until) {
        if (this.level() instanceof ServerLevel) this.entityData.set(DATA_ATTENTION_UNTIL, until);
    }

    /** 工人"工作中"可视化标记（气泡渲染读客户端同步值）。 */
    public void setWorkerVisual(boolean working) {
        this.entityData.set(DATA_WORKER_VISUAL, working);
    }

    public boolean isWorkerVisual() {
        return this.entityData.get(DATA_WORKER_VISUAL);
    }

    public void setScholarVisual(boolean writing) {
        this.entityData.set(DATA_SCHOLAR_VISUAL, writing);
    }

    public boolean isScholarVisual() {
        return this.entityData.get(DATA_SCHOLAR_VISUAL);
    }

    /** 皮肤 id（空串 = 未指派/目录为空；客户端据此回退占位贴图）。 */
    public String getSkinId() {
        return this.entityData.get(DATA_SKIN);
    }

    /** 指派皮肤（服务端指令/生成/懒生成用；set 内部比较，同值不发包）。 */
    public void setSkinId(String skinId) {
        this.entityData.set(DATA_SKIN, skinId == null ? "" : skinId);
    }

    /**
     * 首次指派：skinId 为空时从皮肤目录随机抽一张（终身保留，之后不再动）。
     *
     * <p>覆盖三条生成路径：自然生成/刷怪蛋（finalizeSpawn）、旧档读档后、
     * /summon（不走 finalizeSpawn，靠首 tick 懒生成兜底）。目录为空保持空串，
     * 下次调用再试（等用户往目录里加皮肤，不用重开存档也能补上）。
     */
    public void ensureSkinAssigned() {
        if (this.level().isClientSide()) {
            return;
        }
        if (!this.entityData.get(DATA_SKIN).isEmpty()) {
            return;
        }
        String id = com.bmf.bmfstown.skin.SkinCatalog.randomId(this.getRandom());
        if (id != null) {
            this.setSkinId(id);
        }
    }

    public com.bmf.bmfstown.entity.domain.KnowledgeState getKnowledge() {
        return this.knowledge;
    }

    /** 终身统计账本（一辈子干了多少活；履历页与墓碑共用）。 */
    public com.bmf.bmfstown.entity.domain.ResidentLedger getLedger() {
        return this.ledger;
    }

    /** 睡眠状态机是否在跑（GO_HOME/FIND_BED/SLEEPING 任一）——闲暇让位用。 */
    public boolean isSleepRoutineActive() {
        return this.sleepState != SleepState.AWAKE;
    }

    /** 写作中的书（学者工作页专属格子）。 */
    public ItemStack getWritingBook() {
        return this.writingBook;
    }

    /** 抄写中的书（学者抄书模式的过程物，v0.10.3）。 */
    public ItemStack getCopyingBook() {
        return this.copyingBook;
    }

    public void setWritingBook(ItemStack stack) {
        this.writingBook = stack.copy();
    }

    public void setCopyingBook(ItemStack stack) {
        this.copyingBook = stack.copy();
    }

    /** WIP 书的进度百分比（-1 = 空手）。 */
    private static int wipPercent(ItemStack stack) {
        BookContent c = stack.get(com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get());
        if (c == null || c.target() <= 0) {
            return -1;
        }
        return (int) Math.min(100L, c.progress() * 100L / c.target());
    }

    /**
     * 装备中的<b>已学</b>特殊书提供的某类效果加成（%；装备未学完不算，
     * 学完才生效——极乐迪斯科"内化后才起效"口径）。
     */
    public int learnedEffectBonus(com.bmf.bmfstown.book.SpecialBookEffect.Type type) {
        if (this.growth.abilitiesSuppressed()) return 0;
        String id = this.knowledge.equippedBookId();
        if (id.isEmpty() || !this.knowledge.isLearned(id)) {
            return 0;
        }
        var book = com.bmf.bmfstown.book.SpecialBookRegistry.byId(id);
        if (book == null) {
            return 0;
        }
        int sum = 0;
        for (var effect : book.effects()) {
            if (effect.type() == type) {
                sum += effect.amount();
            }
        }
        return sum;
    }

    @Nullable
    public UUID getFollowResidentId() {
        return this.followResidentId;
    }

    public void setFollowResidentId(@Nullable UUID target) {
        this.followResidentId = target;
    }

    /** 服务端每 tick 刷新打包状态（set 同值不发包，无流量）。 */
    private void refreshWorkerStatus() {
        int phase = !workerEnabledSynced() ? -2
                : workerGoalRunning() ? workerGoalPhase() : -1;
        boolean hasOrder = !this.jobState.orderItem().isEmpty();
        int value = (hasOrder ? 64 : 0)
                | (workerEnabledSynced() ? 32 : 0)
                | (workerClaimed() ? 16 : 0)
                | (Math.max(-2, Math.min(13, phase)) + 2);
        this.entityData.set(DATA_WORKER_STATUS, value);
    }

    /** 客户端读：开工开关（bit 32；true = 开工中）。 */
    public boolean workerEnabledSynced() {
        if (this.level() instanceof net.minecraft.server.level.ServerLevel) {
            return this.jobState.workerEnabled();
        }
        return (this.entityData.get(DATA_WORKER_STATUS) & 32) != 0;
    }

    /** 客户端读：订单索引（-1 = 未设置）。 */
    public int workerOrderIndexSynced() {
        return (this.entityData.get(DATA_WORKER_STATUS) >> 5) - 1;
    }

    /** 客户端读：岗位是否已认领（bit 16；v0.12 语义：工坊区自动认领，非三件套绑定）。 */
    public boolean workerClaimedSynced() {
        return (this.entityData.get(DATA_WORKER_STATUS) & 16) != 0;
    }

    /** 客户端读：工作阶段（-1 = 闲置，0~5 = Goal 阶段）。 */
    public int workerPhaseSynced() {
        return (this.entityData.get(DATA_WORKER_STATUS) & 15) - 2;
    }

    /**
     * 服务端武器偏好统一写入口（#49）：域对象落账 + 实体同步通道推送。
     * 所有切档处（网络包 / 菜单兜底分支）都走这里，别直接 setWeaponPref——
     * 那样只有域对象变了，UI 读的实体通道收不到（2026-11-16 三踩的坑）。
     */
    public void applyWeaponPref(WeaponPref pref) {
        this.jobState.setWeaponPref(pref);
        this.entityData.set(DATA_WEAPONPREF_SYNC, pref.ordinal());
    }

    /** 客户端读：武器偏好（实体同步通道；服务端读域对象本身）。 */
    public WeaponPref weaponPrefSynced() {
        if (this.level() instanceof net.minecraft.server.level.ServerLevel) {
            return this.jobState.weaponPref();
        }
        int ord = this.entityData.get(DATA_WEAPONPREF_SYNC);
        WeaponPref[] all = WeaponPref.values();
        return ord >= 0 && ord < all.length ? all[ord] : WeaponPref.SWORD;
    }

    // ==========================================================
    //  六域访问与档案快照（v0.8.2 核心）
    // ==========================================================

    /** 档案同步快照（四域只读视图）。客户端面板读这个；服务端读域对象本身。 */
    public ResidentSnapshot getArchive() {
        return this.entityData.get(DATA_ARCHIVE);
    }

    public Identity getIdentity() {
        return this.identity;
    }

    public Growth getGrowth() {
        return this.growth;
    }

    public Prefs getPrefs() {
        return this.prefs;
    }

    /** 状态域（hunger/mood + 心情引擎）。 */
    public Status getStatus() {
        return this.status;
    }

    public TraitState getTraitState() {
        return this.traitState;
    }

    /** 记忆仓（第七域）。服务端专用（客户端实例为空壳）。 */
    public com.bmf.bmfstown.entity.domain.MemoryState getMemoryState() {
        return this.memoryState;
    }

    /**
     * 记一条个人经历（按稳定 key 去重，幂等）。
     *
     * <p>后续 UI 直接读 {@link #experiences()}；服务端专用。
     */
    public boolean remember(String key, long day, String text) {
        return this.memoryState.remember(key, day, text);
    }

    /** 个人经历只读列表（按发生顺序；服务端专用，客户端实例为空）。 */
    public List<com.bmf.bmfstown.entity.domain.MemoryState.Experience> experiences() {
        return this.memoryState.experiences();
    }

    /** 称号（第九域，v0.16 数据结构先行）。服务端专用（客户端实例为空壳）。 */
    public com.bmf.bmfstown.entity.domain.TitleState getTitleState() {
        return this.titleState;
    }

    /**
     * 称号+名字展示串（用户拍板 2026-11-20：称号直接拼在名字前，无分隔符）。
     * 称号未佩戴/为空返回原名。展示接线（名牌/面板/快照同步）后补——
     * 本方法目前仅供调试与后续 UI 消费，未挂任何渲染路径。
     */
    public String titledName() {
        String titleId = this.titleState.activeId();
        String name = getName().getString();
        if (titleId.isEmpty()) {
            return name;
        }
        return ResidentTitles.textOf(titleId) + name;
    }

    public JobState getJobState() {
        return this.jobState;
    }

    // ---- 便捷访问器（UI 与 AI 常用；服务端读域，客户端读快照） ----

    public int getHunger() {
        return this.getArchive().hunger();
    }

    /** Live mood for decisions and UI; Status retains the unmodified, persistent event baseline. */
    public int getMood() {
        return this.level().isClientSide() ? this.getArchive().mood()
                : com.bmf.bmfstown.entity.domain.Wanderlust.of(this).effectiveMood(this.status.mood());
    }

    // 实体准入可被取消；仅在真正入图后的首个有效服务器 tick 读取待送达消息。
    private boolean checkFriendLossesOnJoin;

    @Override
    public void onAddedToLevel() {
        super.onAddedToLevel();
        this.checkFriendLossesOnJoin = this.level() instanceof ServerLevel;
        // 在途旧档的实名访客使用长期人物编号；读取实体 NBT 时不访问服务端的出访单。
        if (this.level() instanceof ServerLevel level && level.getServer().isSameThread()
                && this.identity.isForeignVisitor() && this.traitState.trait() != null
                && this.traitState.trait().isRetiredPrimary()) {
            var personId = com.bmf.bmfstown.town.ForeignVisits.personId(this);
            if (this.traitState.migrateRetiredPrimary(personId == null ? this.getUUID() : personId)) {
                this.syncClient();
            }
        }
        if (this.level() instanceof ServerLevel level && level.getServer().isSameThread()) {
            projectDylar(DylarMemory.active(this));
        }
        com.bmf.bmfstown.chronicle.HistoryNames.observe(this);
        com.bmf.bmfstown.book.SecondAuthors.observe(this);
        com.bmf.bmfstown.town.TownResidentDirectory.observe(this);
    }

    @Override
    public void setCustomName(@Nullable Component name) {
        super.setCustomName(name);
        // 覆盖资料页、原版命名牌和其他合法改名；生成中和未入图的 NBT 临时副本不登记。
        com.bmf.bmfstown.chronicle.HistoryNames.observe(this);
        com.bmf.bmfstown.book.SecondAuthors.observe(this);
    }

    /** Only travel owned by the resident counts as a sprint. Keep external pushes away
     * from the movement meter without changing their real collision or velocity. */
    private Vec3 unmeteredImpulse = Vec3.ZERO;

    @Override public void push(double x, double y, double z) {
        super.push(x,y,z);
        if (!level().isClientSide() && (x!=0 || y!=0 || z!=0))
            unmeteredImpulse = unmeteredImpulse.add(x,y,z);
    }

    @Override public void knockback(double strength, double x, double z) {
        Vec3 before = getDeltaMovement();
        super.knockback(strength,x,z);
        if (!level().isClientSide())
            unmeteredImpulse = unmeteredImpulse.add(getDeltaMovement().subtract(before));
    }

    private static double meteredAxis(double actual, double impulse) {
        // Never fabricate reverse travel if the push was clipped against a wall.
        if (actual*impulse<=0) return actual;
        return Math.copySign(Math.max(0,Math.abs(actual)-Math.abs(impulse)),actual);
    }

    @Override protected float getFlyingSpeed() {
        // Player's survival air control; the initial sprint jump impulse remains vanilla.
        return !isPassenger() && isSprinting() && !isInLiquid() ? 0.025999999F : super.getFlyingSpeed();
    }

    @Override
    public void travel(Vec3 input) {
        double x=getX(),y=getY(),z=getZ();
        if (!level().isClientSide() && isSprinting() && !LandGait.eligible(this)) setSprinting(false);
        Vec3 drive=this.isEffectiveAi() && this.swimToBank != null ? this.swimToBank.swimInput(input) : input;
        Vec3 impulse = unmeteredImpulse;
        double decay = 0;
        if (impulse != Vec3.ZERO) {
            var below=getBlockPosBelowThatAffectsMyMovement();
            decay=isInWater() ? 0.96 : onGround() ? .91*level().getBlockState(below).getFriction(level(),below,this) : .91;
        }
        super.travel(drive);
        double dx=getX()-x, dy=getY()-y, dz=getZ()-z;
        if (impulse != Vec3.ZERO) {
            double ax=meteredAxis(dx,impulse.x), ay=meteredAxis(dy,impulse.y), az=meteredAxis(dz,impulse.z);
            // Vanilla cancels the corresponding velocity on collision, even if
            // we travelled a short distance before touching the wall. An impulse
            // that has already been absorbed must not exempt a later real stride.
            Vec3 after=getDeltaMovement();
            Vec3 rest=new Vec3(dx==0 || after.x==0?0:impulse.x*decay,
                    dy==0 || after.y==0?0:impulse.y*.98,
                    dz==0 || after.z==0?0:impulse.z*decay);
            unmeteredImpulse=rest.lengthSqr()<1E-6?Vec3.ZERO:rest;
            dx=ax;dy=ay;dz=az;
        }
        HungerSystem.movement(this,dx,dy,dz,drive);
    }

    @Override
    public void updateSwimming() {
        ResidentSwimControl.updatePose(this);
    }

    @Override
    protected net.minecraft.world.entity.EntityDimensions getDefaultDimensions(net.minecraft.world.entity.Pose pose) {
        return pose==net.minecraft.world.entity.Pose.SWIMMING
                ? ResidentSwimControl.DIMENSIONS.scale(getAgeScale()) : super.getDefaultDimensions(pose);
    }

    @Override
    public void jumpFromGround() {
        boolean grounded=onGround();
        super.jumpFromGround();
        if(!level().isClientSide() && grounded && getDeltaMovement().y>0) {
            var nav=getNavigation();
            var path=nav.isDone()?null:nav.getPath();
            if(status.chargeJump(path==null?null:path.getTarget(),getX(),getY(),getZ()))
                HungerSystem.exhaust(this,HungerSystem.running(this)?.2F:.05F);
        }
    }
    @Override
    public void aiStep() {
        super.aiStep();
        if (this.isPassenger() && this.mountGoal != null) this.mountGoal.tickMounted();
        if (this.level() instanceof ServerLevel activeLevel) {
            if (this.lifeGesture != null) LifeGestures.tick(this, activeLevel);
            if ((tickCount + getId()) % 40 == 0) com.bmf.bmfstown.town.Wanderers.guide(this, activeLevel);
        }
        if (this.leisureGoal != null && this.level() instanceof ServerLevel server)
            this.leisureGoal.updateIcon(server.getGameTime());
        if (this.checkFriendLossesOnJoin && this.level() instanceof ServerLevel level
                && level.getEntity(this.getUUID()) == this) {
            this.checkFriendLossesOnJoin = false;
            FriendLosses.claim(level, this);
        }
        // Boundary edits and movement (including NoAI/teleport) do not fire mood events.
        // Sample staggered; rebuild a network snapshot only when the derived value actually changed.
        if (!this.level().isClientSide() && (this.tickCount + this.getId()) % 10 == 0
                && this.getArchive().mood() != this.getMood()) {
            this.syncClient();
        }
    }

    /**
     * 是否在罢工：心情低于罢工阈值（可配置，0 = 关闭）。
     *
     * <p>罢工只停<b>工作</b>（跟随/站岗/主动索敌，见 WarriorGoals 三个 Goal 的 canUse），
     * <b>不影响还手</b>——还手 Goal（优先级 3）不查这个标记，
     * 被打了照样自卫（用户定稿：否则城镇防御会出怪事）。
     *
     * <p>v0.14：阈值随坚韧轴位移（居中值=现行配置阈值，坚韧高→更能扛）。
     */
    public boolean onStrike() {
        int threshold = com.bmf.bmfstown.entity.profile.PersonalityFormulas.strikeThreshold(
                this.axisValue(com.bmf.bmfstown.entity.profile.PersonalityAxis.GRIT));
        return threshold > 0 && this.getMood() < threshold;
    }

    // ==========================================================
    //  性格轴（v0.14 多轴改版，决策 #44）
    // ==========================================================

    /**
     * 读一条性格轴值（0~100）。服务端走 Status 域；客户端/未生成返回中性 50。
     * 行为旋钮（战斗/作息/效率）与心情事件共用这一个入口。
     */
    public int axisValue(com.bmf.bmfstown.entity.profile.PersonalityAxis axis) {
        if (this.level() instanceof net.minecraft.server.level.ServerLevel level) {
            return this.status.axis(this, level, axis);
        }
        return com.bmf.bmfstown.entity.profile.PersonalityAxis.NEUTRAL;
    }

    /** A currently executing work goal owns movement and excludes new leisure reservations. */
    public boolean hasLeisureBlockingWork() {
        return goalSelector.getAvailableGoals().stream().filter(net.minecraft.world.entity.ai.goal.WrappedGoal::isRunning)
                .map(net.minecraft.world.entity.ai.goal.WrappedGoal::getGoal)
                .anyMatch(goal -> goal instanceof WorkerGoal || goal instanceof FireworksmanGoal
                        || goal instanceof StonemasonGoal || goal instanceof MasonDecorationGoal
                        || goal instanceof ScholarGoal || goal instanceof BindingGoal || goal instanceof ScholarFollowGoal
                        || goal instanceof AlchemistGoal || goal instanceof TavernkeepGoal
                        || goal instanceof EquipmentRepairGoal || goal instanceof SmithOrderGoal
                        || goal instanceof ReturnCargoGoal || goal instanceof ArmoryGoal);
    }

    /** Existing leisure selection reads the shared work-break state. */
    public boolean isGoofingOff(net.minecraft.server.level.ServerLevel level) {
        return WorkBreaks.active(this, level);
    }

    // ---- 晨夜轴：作息窗口 ----

    /** 当前昼夜刻（0~23999；floorMod 防 /time 回拨出现负数）。 */
    public int tickOfDay(net.minecraft.server.level.ServerLevel level) {
        return (int) Math.floorMod(level.getDayTime(), 24000L);
    }

    /** 晨夜轴偏移（早鸟为负=提前，夜猫子为正=推迟）。 */
    private int chronoShift() {
        return com.bmf.bmfstown.entity.profile.PersonalityFormulas.chronoShift(
                this.axisValue(com.bmf.bmfstown.entity.profile.PersonalityAxis.CHRONO));
    }

    /** 本居民的睡眠窗口（睡眠窗口边界 + 晨夜轴偏移）。 */
    public int[] sleepWindow() {
        if (WarriorDuty.local(this)) {
            boolean night = com.bmf.bmfstown.town.GuardSquads.night(this);
            return new int[]{WarriorDuty.sleepStart(night), WarriorDuty.sleepEnd(night)};
        }
        int shift = this.chronoShift();
        return new int[]{com.bmf.bmfstown.config.Config.SLEEP_START_TIME.get() + shift,
                com.bmf.bmfstown.config.Config.SLEEP_END_TIME.get() + shift};
    }

    /** 本居民的工人/炼金/烟火工作窗口（开工/收工 + 晨夜轴偏移）。 */
    public int[] workWindow() {
        int shift = this.chronoShift();
        return new int[]{com.bmf.bmfstown.config.Config.CRAFT_WORK_START.get() + shift,
                com.bmf.bmfstown.config.Config.CRAFT_WORK_END.get() + shift};
    }

    /** 本居民的学者工作窗口。 */
    public int[] scholarWorkWindow() {
        int shift = this.chronoShift();
        return new int[]{com.bmf.bmfstown.config.Config.SCHOLAR_WORK_START.get() + shift,
                com.bmf.bmfstown.config.Config.SCHOLAR_WORK_END.get() + shift};
    }

    /** 此刻是否处于本居民的夜晚（睡眠窗口内，含晨夜轴偏移）。 */
    public boolean isNightForMe(net.minecraft.server.level.ServerLevel level) {
        int t = this.tickOfDay(level);
        int[] window = this.sleepWindow();
        // 晨夜轴可能把窗口推过 24000（夜猫子 13000~25000），先折回一天内再比：
        // 否则 end=25000 会让"同窗口"分支的 t<end 恒真，凌晨被误判成白天。
        int start = Math.floorMod(window[0], 24_000);
        int end = Math.floorMod(window[1], 24_000);
        return start <= end ? t >= start && t < end : t >= start || t < end;
    }

    public ProfessionType getProfession() {
        return this.getArchive().profession();
    }

    /** 服务端接受正式改职后更新索引；岗位、专长同步和客户端反馈仍由调用端处理。 */
    public void changeProfession(ProfessionType type) {
        if (this.identity.profession() != type) WorkBreaks.cancel(this);
        if (type != ProfessionType.WARRIOR && WarriorDuty.local(this)) {
            status.leaveWarriorDuty(level().getDayTime());
        }
        this.identity.setProfession(type);
        com.bmf.bmfstown.town.TownResidentDirectory.observe(this);
    }

    public int getLevel() {
        return this.getArchive().level();
    }

    // ---- 战士工作状态 ----

    /** 当前工作模式。客户端/服务端都走实体同步数据（见 {@link #DATA_WORK}）。 */
    public WorkMode getWorkMode() {
        int ordinal = this.entityData.get(DATA_WORK);
        WorkMode[] all = WorkMode.values();
        return ordinal >= 0 && ordinal < all.length ? all[ordinal] : WorkMode.NONE;
    }

    /** 写工作模式（同步到客户端）。仅服务端调用。 */
    private void setWorkModeRaw(WorkMode mode) {
        this.entityData.set(DATA_WORK, mode.ordinal());
    }

    /** 站岗模式的岗哨方块（其他模式为 null）。 */
    @Nullable
    public BlockPos getGuardPost() {
        return this.jobState.guardPost();
    }

    /** 跟随模式的目标玩家 UUID（其他模式为 null）。 */
    @Nullable
    public UUID getGuardFollowPlayerId() {
        return this.jobState.followPlayerId();
    }

    /**
     * 设置工作模式——两种模式互斥的唯一权威入口。
     *
     * <p>切换模式时清掉所有与旧模式绑定的状态：
     * 旧锚点、攻击目标、导航、半截的觅食/睡觉流程
     * （跟着你打怪时他不该突然躺回床上）。
     *
     * @param mode           新模式
     * @param followPlayerId FOLLOW 模式的目标玩家；其他模式传 null
     * @param post           GUARD_POST 模式的岗哨方块；其他模式传 null
     */
    public void setWorkMode(WorkMode mode, @Nullable UUID followPlayerId, @Nullable BlockPos post) {
        com.bmf.bmfstown.town.GuardSquads.dismissQueued(this);
        if (mode != getWorkMode()) {
            if (getWorkMode() == WorkMode.COPY)
                com.bmf.bmfstown.book.ScholarPlans.stopPersonal(this);
            else if (level() instanceof ServerLevel server && com.bmf.bmfstown.book.ScholarPlans.hasJob(this))
                com.bmf.bmfstown.book.ScholarPlans.release(server, this);
            WorkReasons.clear(this);
        }
        this.setWorkModeRaw(mode);
        this.jobState.setWorkMode(mode);
        this.jobState.setFollowPlayerId(followPlayerId);
        this.jobState.setGuardPost(post);
        // 旧流程全部作废
        this.setTarget(null);
        this.getNavigation().stop();
        this.forageState = ForageState.NONE;
        this.forageChest = null;
        if (this.sleepState != SleepState.AWAKE) {
            // 半截的回家/找床/睡姿就地终止；wakeFromBed 会给 5 秒防回床冷却
            this.abortSleep();
            this.wakeFromBed(false);
        }
    }

    /** 是否是战士（能否执行战斗类工作）。 */
    public boolean isWarrior() {
        return this.getProfession() == ProfessionType.WARRIOR;
    }

    /**
     * 渲染距离（v0.11.0）：原版默认公式 = <b>判定盒宽 × 64</b> 的平方——
     * 我们的盒宽 0.5（比村民 0.6 瘦身）会把渲染距离压到 **32 格**，比狐狸
     * （38 格）、马（102 格）都近，中距离上"凭空消失"（用户 21:44 实测）。
     * 跟踪距离（clientTrackingRange 10 chunks = 160 格）本来就很远，
     * 这里固定按 64 格渲染（与原版 1.0 盒宽实体同档），尊重"实体渲染距离"
     * 视频选项（viewScale）。
     */
    @Override
    public boolean shouldRenderAtSqrDistance(double distance) {
        double range = 64.0D * net.minecraft.world.entity.Entity.getViewScale();
        return distance < range * range;
    }

    /** 工人 Goal 引用（注册时挂上；面板状态显示用）。 */
    @Nullable
    private com.bmf.bmfstown.leisure.LeisureGoal leisureGoal;

    public com.bmf.bmfstown.leisure.LeisureGoal getLeisureGoal() {
        return this.leisureGoal;
    }

    /**
     * 手装导演（决策 #49）：主手物品的唯一决策者。
     * 行为（进食/看书）只管自己物品的去向，主手放什么由导演在
     * 目标变化/主手空档时决定。见 {@link HandDirector}。
     */
    private final HandDirector handDirector = new HandDirector(this);

    /** 导演实例访问器（GameTest 直接驱动 tick 用；业务代码一律走 customServerAiStep）。 */
    public HandDirector handDirector() {
        return this.handDirector;
    }
    @Nullable
    private WorkerGoal workerGoal;
    private HazardEscapeGoal hazardEscape;
    private SwimToBankGoal swimToBank;
    private LitChargeEscapeGoal litChargeEscape;
    private ShelterGoal shelterGoal;
    /** 烟火工匠 Goal 引用（v0.13；面板状态显示用）。 */
    @Nullable
    private FireworksmanGoal fireworksGoal;
    private AlchemistGoal alchemistGoal;
    /** 石匠 Goal 引用（v0.17；面板状态显示用）。 */
    @Nullable
    private StonemasonGoal stonemasonGoal;

    /**
     * 石匠 Goal（<b>仅 GameTest 观测</b>用，坑 65 的刷物品窗口需要精确打断）。
     * 业务代码请走 {@link #runningWorkGoal()} 这类封装，别直接动 Goal 内部。
     */
    @Nullable
    public StonemasonGoal stonemasonGoalForTest() {
        return this.stonemasonGoal;
    }

    /**
     * 当前职业的工作 Goal（面板状态打包用）：
     * 工人查 WorkerGoal、烟火工匠查 FireworksmanGoal、石匠查 StonemasonGoal，
     * 其余职业无定点加工 Goal。
     */
    @Nullable
    private Goal runningWorkGoal() {
        return switch (this.getProfession()) {
            case WORKER -> this.workerGoal;
            case FIREWORKSMAN -> this.fireworksGoal;
            case STONEMASON -> this.stonemasonGoal;
            default -> null;
        };
    }

    /** 定点加工 Goal 是否在执行（面板状态显示用）。 */
    public boolean workerGoalRunning() {
        return switch (this.runningWorkGoal()) {
            case WorkerGoal g -> g.isRunningGoal();
            case FireworksmanGoal g -> g.isRunningGoal();
            case StonemasonGoal g -> g.isRunningGoal();
            case null, default -> false;
        };
    }

    /** 定点加工 Goal 当前阶段序号（未执行返回 -1）。 */
    public int workerGoalPhase() {
        return switch (this.runningWorkGoal()) {
            case WorkerGoal g -> g.isRunningGoal() ? g.phaseOrdinal() : -1;
            case FireworksmanGoal g -> g.isRunningGoal() ? g.phaseOrdinal() : -1;
            case StonemasonGoal g -> g.isRunningGoal() ? g.phaseOrdinal() : -1;
            case null, default -> -1;
        };
    }

    /** 工人是否已认领岗位（面板状态显示用；v0.12 工坊区自动认领）。 */
    public boolean workerClaimed() {
        return switch (this.runningWorkGoal()) {
            case WorkerGoal g -> g.hasClaim();
            case FireworksmanGoal g -> g.hasClaim();
            case StonemasonGoal g -> g.hasClaim();
            case null, default -> false;
        };
    }

    /** 是否正在觅食（工人 Goal 据此让位：饿了先吃饭，吃完回来接着干活）。 */
    private final com.bmf.bmfstown.preference.food.DiningMeal diningMeal = new com.bmf.bmfstown.preference.food.DiningMeal();
    public com.bmf.bmfstown.preference.food.DiningMeal diningMeal(){return diningMeal;}
    public boolean isForaging() {
        return diningMeal.engaged() || this.forageState != ForageState.NONE;
    }

    /**
     * 是否正处于被打/战斗状态（遇险通用判定）：活动/坐姿/工作 Goal 中断收尾
     * 共用——之前散落在 TavernVisitActivity 等处各自手写（#68 收编）。
     */
    public boolean isUnderThreat() {
        return this.getLastHurtByMob() != null || this.getTarget() != null;
    }

    /** 簿记员在职经验计时器（每 100 tick +1）。 */
    private int bookkeepingXpTimer;

    // ---- 簿记员带路目标（v0.8.1；null = 无差事） ----

    @Nullable
    private BlockPos bookkeeperFindTarget;

    /** 簿记员带路目标（服务端设置，Goal 完成后清空）。 */
    public void setBookkeeperFindTarget(@Nullable BlockPos pos) {
        this.bookkeeperFindTarget = pos;
    }

    @Nullable
    public BlockPos getBookkeeperFindTarget() {
        return this.bookkeeperFindTarget;
    }

    /** 涨一条职业技能经验（干中学的唯一入口，服务端专用）。 */
    public void addSkillXp(SkillType type, int amount) {
        // 配置为零时停发该项经验，不能由加成后的取整下限补出一点。
        if (amount <= 0 || this.level().isClientSide()) {
            return;
        }
        // 分工 perk（学者树精通 B）：非学者经验永久锁涨——**不限当前职业**，
        // 选了这分支以后切到战士/工人也不涨（用户 01:20 定稿：永久只会写书的人）。
        // 只查档案里的 perk 选择记录，不加职业门。
        if (type != com.bmf.bmfstown.entity.profile.ProfessionType.SCHOLAR.mainSkill()
                && hasPerk(com.bmf.bmfstown.entity.profile.Perks.NODE_S_ADEPT, "division")) {
            return;
        }
        // 国富论（XP_BONUS）：装备已学时全技能经验获取加成
        amount = Math.max(1, Math.round(amount
                * (1.0F + learnedEffectBonus(com.bmf.bmfstown.book.SpecialBookEffect.Type.XP_BONUS) / 100.0F)));
        int beforeTier = com.bmf.bmfstown.entity.profile.SkillTiers
                .tierOf(this.growth.skillXp(type));
        this.growth.addSkillXp(type, amount);
        int afterTier = com.bmf.bmfstown.entity.profile.SkillTiers
                .tierOf(this.growth.skillXp(type));
        if (afterTier > beforeTier && this.level() instanceof ServerLevel level) {
            SkillPromotion.afterExperience(level, this, type, beforeTier, afterTier);
        }
        this.syncClient();
    }

    private boolean wantsMedicalEat() {
        return HungerSystem.allowOverflow(this);
    }

    /** 背包（仅服务端有意义）。 */
    public ResidentInventory getInventory() {
        return this.inventory;
    }

    /**
     * 死亡结算掉落背包、已穿戴或手持的装备、学者正在写作和抄写的实物书，
     * 并处理携带中的工作货物。已掉落的物品从原位置清除。
     * 知识页装备的知识是记录，不在这里转换为实物书掉落。
     */
    @Occurrence(value = "life.death.inventory", topic = "life.death")
    void dropAfterDeath() {
        WarriorShieldCombat.clear(this);
        this.dropEverythingOnDeath();
    }

    private void dropEverythingOnDeath() {
        this.workshopReturns.drop(this);
        this.stonemasonGoal.dropCargo();
        this.townOrderCargo.forEach(this::spawnAtLocation);
        this.townOrderCargo.clear();
        if (this.level() instanceof ServerLevel level) {
            com.bmf.bmfstown.book.ScholarPlans.release(level, this);
            releaseUnusedTownOrder(level);
        }
        // 学者的在写原稿和在抄稿件是两个独立物品槽。
        if (!this.writingBook.isEmpty()) {
            this.spawnAtLocation(this.writingBook);
            this.writingBook = ItemStack.EMPTY;
        }
        if (!this.copyingBook.isEmpty()) {
            this.spawnAtLocation(this.copyingBook);
            this.copyingBook = ItemStack.EMPTY;
        }

        // ---- 背包 27 格 ----
        for (int i = 0; i < this.inventory.getContainerSize(); i++) {
            ItemStack stack = this.inventory.getItem(i);
            if (!stack.isEmpty()) {
                this.spawnAtLocation(stack);
                this.inventory.setItem(i, ItemStack.EMPTY);
            }
        }
        // ---- 装备 6 槽（主手/副手/盔甲四件）----
        for (net.minecraft.world.entity.EquipmentSlot slot : net.minecraft.world.entity.EquipmentSlot.values()) {
            ItemStack stack = this.getItemBySlot(slot);
            if (!stack.isEmpty()) {
                this.spawnAtLocation(stack);
                this.setItemSlot(slot, ItemStack.EMPTY);
            }
        }
    }

    private void releaseUnusedTownOrder(ServerLevel level) {
        UUID town = this.jobState.townOrderTown();
        UUID order = this.jobState.townOrderId();
        if (town != null && order != null) {
            var production = com.bmf.bmfstown.town.TownProduction.get(level);
            var entry = production.find(town, order);
            if (entry != null) {
                production.release(town, entry, this.getUUID());
            }
            this.jobState.setTownOrder(null, null);
        }
    }

    /**
     * 把 27 格背包暴露给命令系统（{@code /item replace ... container.N}）。
     *
     * <h2>为什么要重写这里</h2>
     * {@code /item replace entity <目标> container.0 ...} 走的是
     * {@link #getSlot(int)}。原版 {@code Mob} 的默认实现只暴露它自带的
     * <b>8 格捡物背包</b>（而且行为和 {@code CanPickUpLoot} 纠缠在一起），
     * 我们的 27 格 {@link ResidentInventory} 命令系统根本看不见——
     * 这就是命令报"没有对象在0槽位接受了物品"的直接原因。
     *
     * <p>重写之后：{@code container.0} ~ {@code container.26} 对应背包的
     * 27 格，其余编号交给原版逻辑（原版用 100+ 编号映射装备栏，
     * 比如主手/副手/盔甲，具体偏移量由 {@code LivingEntity} 决定）。
     *
     * <p>注意顺序：<b>背包判断在前，super 在后</b>。
     * 如果反过来，原版可能先把编号吃掉。
     */
    @Override
    public net.minecraft.world.entity.SlotAccess getSlot(int slot) {
        if (slot >= 0 && slot < ResidentInventory.SIZE) {
            return net.minecraft.world.entity.SlotAccess.forContainer(this.inventory, slot);
        }
        return super.getSlot(slot);
    }

    // ==========================================================
    //  交互：右键打开面板
    // ==========================================================

    /**
     * 当前正开着面板的玩家（原版村民同款的交互互斥）。
     *
     * <p><b>为什么必须锁</b>：装备页挂的是镇民身上<b>真实的盔甲槽</b>，
     * 两个玩家同时开面板就是"两个容器绑同一组物理槽位"——物品出现/丢失
     * 的经典温床。原版箱子用 openCount 解决，我们状态更简单：
     * 同一时间只放一个人进来。
     *
     * <p>瞬态字段不落档：占用随面板关闭（{@code ResidentMenu#closed}）、
     * 玩家下线/死亡、走远 8 格（{@code stillValid} 关面板）自动解除。
     */
    @Nullable
    private ServerPlayer interactingPlayer;

    /** 占用是否仍然有效：玩家活着、还在世界、且面板还开着没换人。 */
    private boolean isInteractionValid() {
        if (this.interactingPlayer == null) {
            return false;
        }
        if (!this.interactingPlayer.isAlive() || this.interactingPlayer.isRemoved()) {
            return false;
        }
        return this.interactingPlayer.containerMenu instanceof com.bmf.bmfstown.menu.ResidentMenu menu
                && menu.getResident() == this
                || com.bmf.bmfstown.network.SmithOrderNetwork.holding(this.interactingPlayer,this);
    }

    /**
     * 尝试占用交互权（开面板前调用）。
     *
     * @return false = 已被别的玩家占用，本次拒绝开面板
     */
    public boolean tryAcquireInteraction(ServerPlayer player) {
        if (this.interactingPlayer != null && this.interactingPlayer != player
                && this.isInteractionValid()) {
            return false;
        }
        this.interactingPlayer = player;
        syncNutrition();
        return true;
    }

    /** 释放交互权（面板关闭回调调用；只认占用者本人，防误清）。 */
    public void releaseInteraction(Player player) {
        if (this.interactingPlayer == player &&
                !com.bmf.bmfstown.network.SmithOrderNetwork.holding(this.interactingPlayer,this)) {
            this.interactingPlayer = null;
        }
    }

    /** 每 tick 兜底：占用失效（下线/死亡/换了容器）就清掉。 */
    private void tickInteractionMutex() {
        if (this.interactingPlayer != null && !this.isInteractionValid()) {
            this.interactingPlayer = null;
        }
    }

    /**
     * 玩家右键点他时调用。
     *
     * <p>只在服务端打开界面——客户端调用 {@code openMenu} 是无效的，
     * 因为界面必须由服务端下发（否则容器 id 对不上，点击全废）。
     *
     * <p>三种返回值的含义：
     * <ul>
     *   <li>{@code SUCCESS} → 已处理，客户端播放手臂摆动动画</li>
     *   <li>{@code CONSUME} → 已处理，但不摆手</li>
     *   <li>{@code PASS} → 没处理，让原版继续尝试别的东西</li>
     * </ul>
     *
     * <h3>为什么用 openMenu(provider, extraDataWriter) 而不是 openMenu(provider, pos)</h3>
     * 那个重载是给"方块容器"用的（写一个 BlockPos）。
     * 我们的容器属于<b>实体</b>，得传 entityId，让客户端那边能还原出是哪个镇民。
     */
    @Override
    public InteractionResult mobInteract(Player player, InteractionHand hand) {
        // 外镇战事角色不是可招募的无主镇民；使者的合法交互由领域事件接管。
        if (com.bmf.bmfstown.town.HostileEncounters.managedActor(this)) return InteractionResult.PASS;
        // 副手不重复触发，避免一次右键开两次界面
        if (hand != InteractionHand.MAIN_HAND) {
            return InteractionResult.PASS;
        }

        if (!this.level().isClientSide && player instanceof ServerPlayer serverPlayer) {
            // 交互互斥：别人正看着就拒绝（原版村民同款）
            if (!this.tryAcquireInteraction(serverPlayer)) {
                serverPlayer.displayClientMessage(
                        net.minecraft.network.chat.Component.translatable(
                                "msg.bmfstown.resident.busy",
                                this.interactingPlayer.getName(), this.getName()),
                        true);
                return InteractionResult.CONSUME;
            }
            serverPlayer.openMenu(
                    new ResidentMenuProvider(this),
                    buf -> buf.writeVarInt(this.getId())
            );
            com.bmf.bmfstown.menu.ResidentMenu.pushEfficiencyFor(serverPlayer, this);
            // 想法日志（v0.7）：面板打开时机一次性下发（服务端权威），
            // 开着不实时推送——想法是低频事件，下次打开自然会看到新的
            com.bmf.bmfstown.network.ModNetworking.playMoodSync(serverPlayer, this);
        }
        return InteractionResult.sidedSuccess(this.level().isClientSide);
    }

    /**
     * 装备变化后调用，让属性立刻重算。
     *
     * <p>原版其实每 tick 都会从装备重算一次属性，所以这个调用在功能上是冗余的。
     * 保留它是为了两个原因：
     * <ol>
     *   <li>UI 打开时换装备，护甲数值能立即变（不用等下一 tick）</li>
     *   <li>以后加"卫士攻击力随熟练度提升"这类逻辑时，这里是个天然的挂载点</li>
     * </ol>
     */
    public void onEquipChanged() {
        this.setHealth(this.getHealth());  // 触发一次属性重算，同时不会掉血
    }

    /**
     * 档案的一行文字摘要。调试与 UI 共用。
     */
    public String debugSummary() {
        ResidentSnapshot p = this.getArchive();
        // String.format 的 %s 一律走 toString()，这里显式取中文名，避免输出 SWEET 这种英文枚举名
        StringBuilder axisSummary = new StringBuilder();
        int[] axes = p.axes();
        if (axes != null) {
            for (com.bmf.bmfstown.entity.profile.PersonalityAxis axis
                    : com.bmf.bmfstown.entity.profile.PersonalityAxis.activeAxes()) {
                if (axisSummary.length() > 0) {
                    axisSummary.append('/');
                }
                axisSummary.append(axis.zhName()).append(axes[axis.ordinal()]);
            }
        } else {
            axisSummary.append("未生成");
        }
        return String.format(
                "%s | 饥饿=%d 心情=%d | 专长:%s 称号:%s Lv%d | 喜好:%s | 性格轴:%s",
                this.getName().getString(),
                p.hunger(), p.mood(),
                p.profession().zhName(), p.title(), p.level(),
                p.preferenceViews().stream().map(v -> (v.liked() ? "+" : "-") + v.name().getString()).toList(),
                axisSummary);
    }

    /**
     * 背包里第一件食物的营养值，没有食物返回 {@code -1}。
     *
     * <p>调试用：能一眼看出"他背包里到底有没有能吃的"。
     */
    public int firstFoodNutrition() {
        for (int i = 0; i < this.inventory.getContainerSize(); i++) {
            var stack = this.inventory.getItem(i);
            var food = stack.get(net.minecraft.core.component.DataComponents.FOOD);
            if (food != null) {
                return food.nutrition();
            }
        }
        return -1;
    }

    // ==========================================================
    //  生成时取名
    // ==========================================================

    /**
     * 实体首次生成时调用。适合在这里做随机化 —— 名字、外观、偏好都塞这里。
     *
     * <p>注意 {@code finalizeSpawn} 只在<b>自然生成</b>和<b>刷怪蛋</b>时触发，
     * 用 {@code /summon} 命令或从存档读取时<b>不会</b>调用。
     * 所以名字不能只在这里设，还要考虑存档场景（见 {@link #readAdditionalSaveData}）。
     */
    @Nullable
    @Override
    public SpawnGroupData finalizeSpawn(ServerLevelAccessor level, DifficultyInstance difficulty,
                                        MobSpawnType spawnType, @Nullable SpawnGroupData spawnGroupData) {
        SpawnGroupData data = super.finalizeSpawn(level, difficulty, spawnType, spawnGroupData);

        // 只在还没有名字时取名，避免覆盖玩家用命名牌改过的名字
        if (!this.hasCustomName()) {
            String name = ResidentNames.random(level.getRandom(), level);
            if (name != null) {
                this.setCustomName(Component.literal(name));
            }
        }

        // 生成一份全新的镇民数据：饥饿满、心情初值、偏好与特性懒生成（首 tick 补抽）、无专长
        this.status.setHunger(Status.MAX_HUNGER);
        this.status.setMood(com.bmf.bmfstown.config.Config.INITIAL_MOOD.get());
        // 皮肤首指派（目录为空则保持空串，首 tick 还会再试）
        this.ensureSkinAssigned();
        this.syncClient();

        LOGGER.debug("[BmfTown] 生成镇民：{}（偏好与性格在首次 tick 懒生成，见 Prefs 域）",
                this.getName().getString());
        return data;
    }

    // ==========================================================
    //  NBT 存取
    // ==========================================================

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putBoolean("LibraryLoansTracked", true);
        // 边界情况：恰好存档时正在吃那一口。
        //
        // 此时主手和背包第 eatingSlot 格处于"对调"状态：
        // 那一格里是原主手物品、主手上是食物。如果把中间状态存下来，
        // 读档后 eatingSlot 这些瞬态字段就没了，食物余量与原物的
        // 对账关系就断了。
        //
        // 所以存档前先走 settleBite 收尾：食物余量回原格、原物回背包、
        // 主手清空（导演体系下空手是合法态）。存下去就是干净状态。
        // 代价只是当前这一口白吃了，玩家察觉不到。
        if (this.eatingSlot >= 0) {
            this.settleBite();
        }
        // 十域整体存成一个子 Compound，各域字段增加时这里不用改
        // （Identity / Growth / Prefs / Status / Trait / Job / Memory /
        //   Knowledge / Title / Ledger）
        CompoundTag domains = new CompoundTag();
        domains.put("Identity", this.identity.save());
        domains.put("Growth", this.growth.save());
        domains.put("Prefs", this.prefs.save());
        domains.put("Status", this.status.save());
        domains.put("Trait", this.traitState.save());
        domains.put("Job", this.jobState.save());
        domains.put("Memory", this.memoryState.save());
        domains.put("Knowledge", this.knowledge.save());
        domains.put("Title", this.titleState.save());
        domains.put("Ledger", this.ledger.save());
        tag.put("Domains", domains);
        if (this.hungerZeroSince != Long.MIN_VALUE) tag.putLong("HungerZeroSince", this.hungerZeroSince);
        // 背包（需要注册表来保存物品的数据组件）
        tag.put("ResidentInventory", this.inventory.save(this.registryAccess()));
        diningMeal.saveReturns(this, tag);
        // 写作中的书（含组件随物品存档）与跟随目标
        if (!this.writingBook.isEmpty()) {
            tag.put("WritingBook", this.writingBook.save(this.registryAccess()));
        }
        if (!this.copyingBook.isEmpty()) {
            tag.put("CopyingBook", this.copyingBook.save(this.registryAccess()));
        }

        if (this.followResidentId != null) {
            tag.putUUID("FollowResident", this.followResidentId);
        }
        this.workshopReturns.write(this, tag);
        this.stonemasonGoal.saveCargo(tag);
        // 工作货列（酒保在途料——搬运窗口撞上存档不再丢料）
        if (!this.workCargo.isEmpty()) {
            net.minecraft.nbt.ListTag cargoList = new net.minecraft.nbt.ListTag();
            for (ItemStack st : this.workCargo) {
                if (!st.isEmpty()) {
                    cargoList.add(st.save(this.registryAccess()));
                }
            }
            tag.put("WorkCargo", cargoList);
        }
        if (!this.townOrderCargo.isEmpty()) {
            net.minecraft.nbt.ListTag cargo = new net.minecraft.nbt.ListTag();
            for (ItemStack stack : this.townOrderCargo) {
                if (!stack.isEmpty()) {
                    cargo.add(stack.save(this.registryAccess()));
                }
            }
            tag.put("TownOrderCargo", cargo);
        }
        // 皮肤 id（v0.15；空串不写，保持 NBT 干净，读档后懒生成兜底）
        if (!this.getSkinId().isEmpty()) {
            tag.putString("SkinId", this.getSkinId());
        }
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        if (this.level() instanceof ServerLevel) {
            LifeGestures.reset(this);
            setWorkIconId(0);
            setLifeEmote(0L);
            if (leisureGoal != null) leisureGoal.resetIcon();
            setWorkerVisual(false);
            setScholarVisual(false);
        }
        this.hungerZeroSince = tag.contains("HungerZeroSince", Tag.TAG_LONG)
                ? tag.getLong("HungerZeroSince") : Long.MIN_VALUE;

        if (tag.contains("Domains", Tag.TAG_COMPOUND)) {
            // 新格式：六域各读各的
            CompoundTag domains = tag.getCompound("Domains");
            this.identity.loadFrom(domains.getCompound("Identity"));
            this.growth.loadFrom(domains.getCompound("Growth"), this.identity.profession());
            this.prefs.loadFrom(domains.getCompound("Prefs"));
            CompoundTag statusTag = domains.getCompound("Status");
            this.status.loadFrom(statusTag);
            this.traitState.loadFrom(domains.getCompound("Trait"));
            this.jobState.loadFrom(domains.getCompound("Job"), null, false);
            this.memoryState.loadFrom(domains.getCompound("Memory"));
            this.knowledge.loadFrom(domains.getCompound("Knowledge"));
            this.titleState.loadFrom(domains.getCompound("Title"));
            // 老档没有 Ledger 子标签：getCompound 返回空 Compound，loadFrom 清成空表（正常）
            this.ledger.loadFrom(domains.getCompound("Ledger"));
        } else {
            // 老存档（六域重构前）：从 ResidentProfile/MoodState 旧键迁移
            CompoundTag profileTag = tag.contains("ResidentProfile", Tag.TAG_COMPOUND)
                    ? tag.getCompound("ResidentProfile") : null;
            CompoundTag moodTag = tag.contains("MoodState", Tag.TAG_COMPOUND)
                    ? tag.getCompound("MoodState") : null;
            if (profileTag != null) {
                loadLegacyDomains(profileTag, moodTag);
            }
            // 老顶层键：战士工作状态
            CompoundTag legacyJob = new CompoundTag();
            if (tag.contains("WorkMode", Tag.TAG_STRING)) {
                legacyJob.putString("WorkMode", tag.getString("WorkMode"));
            }
            if (tag.contains("GuardPost", Tag.TAG_ANY_NUMERIC)) {
                legacyJob.putLong("GuardPost", tag.getLong("GuardPost"));
            }
            if (tag.hasUUID("FollowPlayer")) {
                legacyJob.putUUID("FollowPlayer", tag.getUUID("FollowPlayer"));
            }
            this.jobState.loadFrom(legacyJob, moodTag, true);
        }

        // A placement/spawn has no resident save domains; a genuine legacy save does.
        if (tag.contains("Domains", Tag.TAG_COMPOUND) || tag.contains("ResidentProfile", Tag.TAG_COMPOUND)) {
            // 外镇档案由账本迁移；在途访客等真正入图后再按出访单区分实名成员和普通队员。
            if (tag.hasUUID("UUID") && !this.identity.isForeignVisitor()) {
                this.traitState.migrateRetiredPrimary(tag.getUUID("UUID"));
            }
            this.status.clearRetiredAxes();
        }

        if (tag.contains("ResidentInventory", Tag.TAG_COMPOUND)) {
            this.inventory.load(tag.getCompound("ResidentInventory"), this.registryAccess());
        }
        diningMeal.loadReturns(this, tag);
        // Pre-tracking readers kept the borrowed copy in their main hand. Never infer
        // ownership from an unmarked ordinary book in the resident inventory.
        if (!tag.getBoolean("LibraryLoansTracked") && !this.identity.isForeignVisitor()) {
            ItemStack hand = getMainHandItem();
            var content = hand.get(com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get());
            if (content != null && content.isFinished() && content.townId().equals(this.identity.townId())
                    && hand.is(com.bmf.bmfstown.ModItems.FINISHED_BOOK.get())) {
                com.bmf.bmfstown.book.LibraryReturns.markPendingReturn(hand);
            }
        }
        // 写作中的书与跟随目标
        if (tag.contains("WritingBook", Tag.TAG_COMPOUND)) {
            ItemStack.parse(this.registryAccess(), tag.getCompound("WritingBook"))
                    .ifPresent(this::setWritingBook);
        }
        if (tag.contains("CopyingBook", Tag.TAG_COMPOUND)) {
            ItemStack.parse(this.registryAccess(), tag.getCompound("CopyingBook"))
                    .ifPresent(this::setCopyingBook);
        }

        this.followResidentId = tag.hasUUID("FollowResident")
                ? tag.getUUID("FollowResident") : null;

        // 工作货列：读档恢复（Goal 侧首轮 SCAN 孤儿回收，交还酒窖）
        this.stonemasonGoal.loadCargo(tag);
        this.workshopReturns.read(this, tag);
        this.workCargo.clear();
        this.townOrderCargo.clear();
        for (Tag entry : tag.getList("TownOrderCargo", Tag.TAG_COMPOUND)) {
            ItemStack.parse(this.registryAccess(), entry).filter(stack -> !stack.isEmpty())
                    .ifPresent(this.townOrderCargo::add);
        }
        if (tag.contains("WorkCargo", Tag.TAG_LIST)) {
            net.minecraft.nbt.ListTag cargoList = tag.getList("WorkCargo", Tag.TAG_COMPOUND);
            for (int i = 0; i < cargoList.size(); i++) {
                ItemStack.parse(this.registryAccess(), cargoList.getCompound(i))
                        .ifPresent(st -> {
                            if (!st.isEmpty()) {
                                this.workCargo.add(st);
                            }
                        });
            }
        }

        this.workshopReturns.restore(this);

        // 皮肤 id（v0.15）：旧档无此键 → 保持空串，首 tick ensureSkinAssigned 懒补抽
        this.setSkinId(tag.contains("SkinId", Tag.TAG_STRING)
                ? tag.getString("SkinId") : "");

        // 同步通道初值：读档后立刻推一份快照 + 工作模式位
        this.syncClient();
        this.entityData.set(DATA_WORK, this.jobState.workMode().ordinal());

        // 兜底：老存档 / summon 出来的镇民没有名字，补一个
        if (!this.hasCustomName()) {
            String name = this.level() instanceof ServerLevel serverLevel
                    ? ResidentNames.random(this.getRandom(), serverLevel)
                    : ResidentNames.rawRandom(this.getRandom());
            if (name != null) {
                this.setCustomName(Component.literal(name));
            }
        }
    }

    /**
     * 老存档迁移（六域重构前格式）：旧 ResidentProfile 子标签 + 旧 MoodState 子标签
     * → 拆进 Identity/Growth/Prefs/Status/Trait 五域。
     * （Job 域的旧键在 readAdditionalSaveData 里单独处理。）
     */
    private void loadLegacyDomains(CompoundTag profileTag, CompoundTag moodTag) {
        // Identity：旧 C 组 + 职业
        this.identity.loadFrom(profileTag);
        // Growth：Skills 原样；Perks 平铺 List 按前缀分拣
        this.growth.loadFrom(profileTag, this.identity.profession());
        // Prefs：口味/喜欢职业在 profileTag，其余在 moodTag——拼一份合并标签再读
        CompoundTag mergedPrefs = (moodTag != null) ? moodTag.copy() : new CompoundTag();
        for (String key : new String[]{"HobbyFood", "LikedProfession"}) {
            if (profileTag.contains(key)) {
                mergedPrefs.putString(key, profileTag.getString(key));
            }
        }
        // ⚠ legacy=true：老档的生成标志键是 "PrefsGenerated"，
        // 走 loadFrom(新格式) 会读 "Generated" 落空 → 原始偏好全丢
        this.prefs.copyFrom(Prefs.load(mergedPrefs, true));
        // Status：hunger/mood 在 profileTag，游标/想法在 moodTag
        this.status.loadFrom(Status.load(
                moodTag != null ? moodTag : new CompoundTag(), profileTag, true));
        // Trait：TraitId/Mimic* 在 moodTag
        this.traitState.loadFrom(moodTag != null ? moodTag : new CompoundTag());
    }

    // ==========================================================
    //  饥饿（服务端逻辑）
    // ==========================================================

    /**
     * 服务端每 tick 调用一次。
     *
     * <p>这里做三件事：推进饥饿计时、按规则进食、吃饱时回血。
     *
     * <p><b>为什么放在 {@code customServerAiStep} 而不是 {@code tick}：</b>
     * {@code customServerAiStep} 只在服务端执行，天然不会在客户端跑一遍
     * （客户端跑的话会和服务端算出的值打架，导致饥饿条乱跳）。
     */
    @Override
    protected void customServerAiStep() {
        if (this.level() instanceof ServerLevel level) {
            long unobserved = this.status.beginSimulationStep(this, level);
            if (this.hungerZeroSince != Long.MIN_VALUE && unobserved > 0) {
                // 宽限期只跨过实际模拟过的时间；回拨沿用原有的清零保护。
                this.hungerZeroSince = this.hungerZeroSince > level.getDayTime() - unobserved
                        ? Long.MIN_VALUE : this.hungerZeroSince + unobserved;
            }
            if (!this.identity.isForeignVisitor()) this.stonemasonGoal.recoverCargo(level);
        }
        // ---- 0. 延迟关盖心跳（stop() 理货开盖表演的收尾，见 containerFxOpenThenClose） ----
        if (this.pendingLidCloseTicks > 0 && --this.pendingLidCloseTicks == 0
                && this.pendingLidClose != null
                && this.level() instanceof net.minecraft.server.level.ServerLevel sl) {
            containerFx(sl, this.pendingLidClose, false);
            this.pendingLidClose = null;
        }
        // ---- 孤儿书清扫网（v0.12.1）：每 5 秒错峰一次；只对带归还候选者扫架 ----
        if (!this.identity.isForeignVisitor() && (this.tickCount + this.getId()) % 100 == 0
                && this.level() instanceof ServerLevel sl && this.leisureGoal != null) {
            com.bmf.bmfstown.book.ScholarPlans.maintain(sl, this);
            com.bmf.bmfstown.book.LibraryReturns.sweepOrphanBook(
                    this, sl, this.leisureGoal.isReadingNow());
        }
        super.customServerAiStep();
        // ---- 0. 皮肤懒指派（v0.15）：/summon 不走 finalizeSpawn、旧档无 SkinId，
        //      都在这里补抽；已指派或目录为空时是纯空判，开销可忽略 ----
        this.ensureSkinAssigned();
        // ---- 0. 工人状态打包同步（面板状态行用；set 同值不发包） ----
        this.refreshWorkerStatus();
        // ---- 0.4 特性逐 tick 行为（轻浮漂浮等；内部含 null 补抽，老档兼容） ----
        boolean firstRoll = this.traitState.trait() == null;
        this.traitState.ensureTrait(this.getRandom());
        if (firstRoll && this.traitState.trait() != null) com.bmf.bmfstown.book.SecondAuthors.observe(this);
        this.traitState.tickTraits(this);
        if (this.level() instanceof ServerLevel traitLevel) DylarMemory.tick(traitLevel, this);
        if (this.level() instanceof ServerLevel preferenceLevel
                && (!this.prefs.preferenceState().initialized()
                || Math.floorMod(this.tickCount + getId(), 100) == 0)) {
            this.status.ensureGenerated(this, preferenceLevel);
            if (!this.getArchive().preferenceViews().equals(displayPreferences(preferenceLevel))) this.syncClient();
        }
        // ---- 0.5 簿记员在职成长（决策 #40：+1/5 秒提配置 bookkeeper.xpPerGain，数值不变） ----
        if (!this.identity.isForeignVisitor()
                && this.getProfession() == com.bmf.bmfstown.entity.profile.ProfessionType.BOOKKEEPER
                && this.isAlive()) {
            if (this.tickCount % 40 == 0 && this.level() instanceof ServerLevel level && this.boundTown() != null) {
                com.bmf.bmfstown.town.TownProduction.get(level).reportBookkeeper(
                        this.identity.townId(), level.getGameTime());
            }
            if (++this.bookkeepingXpTimer >= 100) { // 100 tick = 5 秒
                this.bookkeepingXpTimer = 0;
                this.addSkillXp(com.bmf.bmfstown.entity.profile.SkillType.BOOKKEEPING,
                        Config.BOOKKEEPER_XP_PER_GAIN.get());
            }
        }
        if (this.tickCount % 40 == 0 && this.level() instanceof ServerLevel level
                && this.jobState.townOrderTown() != null && this.townOrderCargo.isEmpty() && !this.workerGoalRunning()
                && (this.alchemistGoal == null || !this.alchemistGoal.isRunningGoal())) {
            var order = com.bmf.bmfstown.town.TownProduction.get(level).find(this.jobState.townOrderTown(), this.jobState.townOrderId());
            if (order == null || com.bmf.bmfstown.town.TownProduction.professionFor(order.product()) != this.getProfession()
                    || !this.jobState.takesTownOrders() || !this.jobState.workerEnabled()
                    || !this.jobState.townOrderTown().equals(this.identity.townId())) {
                releaseUnusedTownOrder(level);
            }
        }

        HungerSystem.tick(this);
        if (this.interactingPlayer != null && (this.tickCount % 10)==0) syncNutrition();

        // ---- 2. 进食 ----
        this.tickEating();

        // ---- 2.2 手装导演（决策 #49）：目标变化/主手空档时决定主手拿什么 ----
        // 放在进食之后：进食收尾清空的主手，若此刻带着战斗目标，下一刻就补装武器
        this.handDirector.tick();
        this.tickCombatShield();

        // ---- 2.5 交互互斥兜底（占用者下线/死亡/换容器就释放） ----
        this.tickInteractionMutex();

        // ---- 2.6 心情：每日结算 + 感知扫描（v0.7/v0.8）----
        // 每 tick 一次"换天了吗"的整数比较（绝大多数 tick 直接返回）；
        // 真正的结算一天一次，且相位随机摊开，见 Status.tickDaily。
        // tickSenses 内部 100 tick 一轮（动物/唱片机/怪物/天气），同样自挡。
        if (this.level() instanceof net.minecraft.server.level.ServerLevel moodLevel) {
            this.status.tickDaily(this, moodLevel);
            this.status.tickSenses(this, moodLevel);
            // 摊派式扫描统一推进（住宅建材 / 城镇物资普查共用）；内部按 gameTime 去重
            com.bmf.bmfstown.town.ScanScheduler.tick(moodLevel);
        }


        // ---- 3.5 perk 主动技能（坚盾/追猎：战斗中自动施放，30 秒冷却） ----
        this.tickActivePerks();

        // 这些移动逻辑不经 GoalSelector。脱险时不能让回城、觅食或回床覆盖逃离路线。
        boolean escaping = isShelterHazardEscaping();
        boolean sheltering = this.shelterGoal != null && this.shelterGoal.restrictsRoutine();

        // ---- 3.6 楔死分级脱困（独立于城检节流：20t 轮询一次，内部自带
        //      100t 门槛+轻量两级——2026-11-19 实测反馈"兜底能用但太慢、
        //      缺轻量修正"。跟随玩家时同样可能楔进方块缝，不做 FOLLOW 豁免）
        if (this.level() instanceof net.minecraft.server.level.ServerLevel sl
                && this.level().getGameTime() % 20L == 0L) {
            if (!escaping) this.unstickIfWedged(sl);
        }

        // ---- 3.7 转圈监测（2026-11-20 用户点名：复现不了的现场靠实时采样
        //      抓——视线大幅转向+几乎不位移=原地打转，自动把导航目标/路径/
        //      脚下方块/拉黑状态打进日志，每轮只报一次）
        this.spinWatch();

        // ---- 4. 城镇归属约束（跟随玩家时允许出领地，跳过） ----
        if (this.identity.isForeignVisitor() || this.getWorkMode() != WorkMode.FOLLOW) {
            if (!escaping && !sheltering) this.tickTownConfinement();
        }

        // ---- 5. 觅食（就餐区箱子补给；睡着/回家路上/跟随玩家时不觅食）----
        // 簿记员带路差事进行中同样跳过：起来后寻路任务优先，别半路跑去吃饭
        boolean emergencyDuty = WarriorDuty.mobilized(this);
        boolean interruptMeals = emergencyDuty || isWarrior() && (getTarget() != null || getWorkMode() == WorkMode.FOLLOW);
        if (interruptMeals && isForaging()) cancelForaging();
        if (!interruptMeals && !this.identity.isForeignVisitor() && this.sleepState == SleepState.AWAKE
                && this.getWorkMode() != WorkMode.FOLLOW && this.getBookkeeperFindTarget() == null
                && !this.leisureGoal.isPerformingTavernSong()) {
            if (!escaping && !sheltering) this.tickForaging();
        }

        // ---- 5.5 真·挨饿判定（v0.9.3，窗口式——用户定稿）----
        // 挨饿 = 饱食度归零**连续持续**超过宽限期（hunger.starveGraceTicks，
        // 默认 1200t = 60s = 一轮觅食的最坏超时上限）。归零即开始计时，
        // 中间吃上一口（饱食度回升）立即清零——所以：
        //  · 正在觅食/正在吃/等 CD 的：宽限期内吃上就清零，永不误判；
        //  · 真解决不了的（被困/挑食/跟随战士/没有就餐区）：60 秒后开始判。
        // 计时统一走 **dayTime**（与半日节流同钟）：/time add 快进会同时
        // 解锁宽限与节流——整条挨饿管线单钟驱动，测试行为可预测；
        // /time set 往回拨时计时重置（防止 starved 为负数卡死）。
        if (this.status.hunger() <= 0
                && this.level() instanceof net.minecraft.server.level.ServerLevel starveLevel) {
            long now = starveLevel.getDayTime();
            if (this.hungerZeroSince == Long.MIN_VALUE || now < this.hungerZeroSince) {
                this.hungerZeroSince = now;
            }
            if (now - this.hungerZeroSince >= Config.HUNGER_STARVE_GRACE_TICKS.get()) {
                this.status.starving(this, starveLevel); // 内部半日节流
            }
        } else {
            this.hungerZeroSince = Long.MIN_VALUE; // 吃上了：计时清零
        }

        // ---- 6. 睡眠（夜晚回住宅区躺床；战士工作中不睡觉——
        //      跟随时贴身守夜，站岗时守岗到天亮；饮食区照常去）。
        //      学者的写书/抄书模式必须睡觉（v0.10.3 修复：曾沿用
        //      "仅 NONE 才睡"的旧门，学者一进工作模式就永久不睡）----
        WorkMode sleepGate = this.getWorkMode();
        if ((emergencyDuty || sleepGate == WorkMode.FOLLOW) && (isSleeping() || isSleepRoutineActive())) wakeUpForErrand();
        if (!emergencyDuty && !this.identity.isForeignVisitor() && sleepGate != WorkMode.FOLLOW
                && !this.leisureGoal.isPerformingTavernSong()) {
            if (!escaping && (!sheltering || this.isSleeping())) this.tickSleep();
        }
    }

    // ==========================================================
    //  城镇归属（v0.5：领地绑定，活动范围锁定）
    // ==========================================================

    /** 归属检查间隔（tick）。1 秒一次，理由见 {@link #townCheckCooldown}。 */
    /** 检查间隔已配置化：{@link com.bmf.bmfstown.config.Config#TOWN_CHECK_INTERVAL}。 */

    /** 被关在外面（被推走/传送）后回家用的速度。比漫步（0.6）快一点，别让玩家等太久。 */
    /** 回家速度已配置化：{@link com.bmf.bmfstown.config.Speeds#hurry()}（急促档 1.15）。 */

    /**
     * 归属约束的核心逻辑，每 {@link Config#TOWN_CHECK_INTERVAL} tick 跑一次：
     * <ol>
     *   <li>档案里没有城镇 → 什么都不做（自由镇民随便逛）</li>
     *   <li>城镇已被删除 / 镇民被带到了别的维度 → 自动解除绑定
     *       （挂在已删除城镇上的 UUID 是悬空引用，与其留着当 bug，不如当场清掉）</li>
     *   <li>人还在城镇里 → 什么都不做</li>
     *   <li>人跑到城镇外了（被推走、被船带走、被玩家拎着传送）→ 寻路回城镇中心</li>
     * </ol>
     *
     * <h2>为什么"锁范围"不靠这一个方法</h2>
     * 越界回家是<b>兜底</b>。正常情况下他根本走不出去——
     * {@link TownBoundedStrollGoal} 生成的漫步目标永远在城镇框内，
     * 他没有理由出去。两个机制合起来才是完整的"不能到处乱跑"：
     * 漫步管"想出去也出不去"，这里管"万一出去了就回来"。
     */
    private void tickTownConfinement() {
        if (this.townCheckCooldown-- > 0) {
            return;
        }
        this.townCheckCooldown = Config.TOWN_CHECK_INTERVAL.get();

        if (!(this.level() instanceof net.minecraft.server.level.ServerLevel serverLevel)) {
            return;
        }

        UUID townId = this.activityTownId();
        if (townId == null) {
            return;
        }

        Town town = com.bmf.bmfstown.town.TownSaveData.get(serverLevel).findTown(townId.toString());
        if (town == null || !town.dimension().equals(serverLevel.dimension().location().toString())) {
            if (this.identity.isForeignVisitor()) {
                return; // 来访单负责结束失去接待地的来访。
            }
            // 城镇没了（手册里删掉了）或人被带去了别的维度：解除绑定。
            // 档案同步走 SynchedEntityData，面板上的"归属"行会立刻变回"自由身"。
            LOGGER.debug("[BmfTown] {} 的城镇 {} 已不存在，自动解除归属",
                    this.getName().getString(), townId);
            // 住宅区属于某个城镇，城镇没了住宅绑定也就失效了，一并清掉
            if (this.level() instanceof ServerLevel homeLevel)
                com.bmf.bmfstown.town.GuardSquads.forget(homeLevel, this.identity.townId(), this.getUUID());
            this.identity.clearOwnership();
            com.bmf.bmfstown.town.TownResidentDirectory.observe(this);
            com.bmf.bmfstown.book.SecondAuthors.observe(this);
            this.syncClient();
            return;
        }

        // 人在城里（外框+追加区块并集，实体口径只看 XZ 足迹——见 Town.containsEntity）
        if (town.containsEntity(this.blockPosition())) {
            this.confinedReturning = false;
            this.returnLogTarget = null;
            return; // 人在城里，一切正常
        }
        // 跨区行程放行（v0.9.1 不连续选区）：当前导航目的地落在城里（宽口径）
        // = Goal 驱动的合法跨区（上班/回家/觅食——目的地在另一块区块），
        // 让他把路走完，别把人往回拽。此前这里无条件回主区中心，与
        // WorkerGoal 抢同一个导航器，工人一出主区就被拉回、永远到不了工坊。
        // 挂起必须在放行成立时撤销（决策 #93b）：酒馆/工坊等追加区块在城框外，
        // 人在区块间空隙带被判"不在任何区块"——若此处先挂起职业 Goal，断了
        // 路径没人重发，下一轮 navTarget 变空 → 回城接管 → 拉回城里 → 挂起
        // 解除 → Goal 又带他出去……"走出几步就跑回去"无限循环（2026-11-19
        // 实测：酒保根本到不了酒吧上班）。合法跨区=职业 Goal 保持活跃。
        // 1.21.1 PathNavigation 没有 getTarget()——用当前路径终点当目的地
        net.minecraft.world.level.pathfinder.Path navPath = this.getNavigation().getPath();
        BlockPos navTarget = navPath == null ? null : navPath.getEndNode().asBlockPos();
        if (navTarget != null && town.containsEntity(navTarget)) {
            this.confinedReturning = false; // 合法跨区：职业 Goal 不挂起，自己重发路径
            // 放行要验收进度（2026-11-19 实测）：路径物理上走不动时（顶方块
            // 卡缝，navDone 永远 false），放行=永久静默卡死。连续几次检查
            // 没挪窝就掐掉路径，交还 Goal（其下轮 NavOps 重推进）。
            BlockPos here = this.blockPosition();
            if (here.equals(this.lastExemptPos)) {
                if (++this.exemptStallCount >= 3) { // 3 秒没挪窝
                    this.exemptStallCount = 0;
                    this.lastExemptPos = null;
                    this.getNavigation().stop(); // 掐掉走不动的路径
                    LOGGER.debug("[BmfTown] {} 朝 {} 的路径 3 秒没挪窝——掐掉重选",
                            this.getName().getString(), navTarget.toShortString());
                    return;
                } else {
                    return;
                }
            } else {
                this.lastExemptPos = here;
                this.exemptStallCount = 0;
                return;
            }
        }
        // 真乱跑出来了（无目标/目标也在城外）：挂起职业 Goal，导航权归回城。
        // 人在空隙带但带着合法城内目标的人上面已放行，走不到这里。
        this.confinedReturning = true;
        this.lastExemptPos = null;
        this.exemptStallCount = 0;

        // 真乱跑出来了（无目标/目标也在城外）：就近回最近区块的可站立中心。
        // 走 NavOps 三态（部分路径也算推进、3 次失败放弃+拉黑递增）；
        // 中心放弃后区内撒点换目标——别跟同一个不可达点死磕
        // （2026-11-19 实测：边界卡酒桶、moveTo 恒真=部分路径，放弃逻辑永不触发）。
        long now = serverLevel.getGameTime();
        if (now < this.returnBlockedUntil) {
            return; // 刚放弃过，歇够再说
        }
        BlockPos center = nearestBlockCenter(serverLevel, this, town, this.blockPosition());
        if (center == null) {
            // 所有候选点都在拉黑期：回城休战 15 秒，别每轮空转撞黑名单
            this.returnBlockedUntil = now + 300L;
            this.returnLogTarget = null;
            return;
        }
        NavOps.Nav nav = LandGait.returnTo(this, center, 2.0D);
        switch (nav) {
            case ARRIVED -> this.returnLogTarget = null; // 到了，下轮 contains 会放行
            case MOVING -> {
                if (!center.equals(this.returnLogTarget)) {
                    this.returnLogTarget = center;
                    LOGGER.info("[BmfTown] {} 跑出了城镇「{}」，就近返回 {}（人在 {}）",
                            this.getName().getString(), town.name(),
                            center.toShortString(), this.blockPosition().toShortString());
                }
            }
            case STUCK -> {
                BlockPos alt = randomStandableInTown(serverLevel, town);
                if (alt != null
                        && LandGait.returnTo(this, alt, 2.0D) != NavOps.Nav.STUCK) {
                    this.returnLogTarget = alt;
                    LOGGER.debug("[BmfTown] {} 回城目标 {} 到不了，换点 ({})",
                            this.getName().getString(), center.toShortString(),
                            alt.toShortString());
                    return;
                }
                this.returnBlockedUntil = now + 200L;
                this.returnLogTarget = null;
                LOGGER.debug("[BmfTown] {} 回城目标 {} 到不了且区内无备选——歇 10 秒",
                        this.getName().getString(), center.toShortString());
            }
        }
    }

    /**
     * 分级脱困阈值（tick，2026-11-19 实测反馈"兜底能用但太慢、缺轻量修正"）：
     * 卡 5 秒=轻量自救（跳+掐路径，Goal 重发换路）；轻量 2 次仍卡=短距传送脱困。
     */
    private static final long WEDGE_SOFT_TICKS = 100L;
    /** 轻量自救最多连做次数（此后转传送，别反复跳半天不解决）。 */
    private static final int WEDGE_SOFT_MAX = 2;

    /** 本轮楔死已做的轻量自救次数（位置变化即清零）。 */
    private int wedgeSoft = 0;

    /** 上次楔死传送的格子（同一格反复楔死时拉黑时长递增）。 */
    private BlockPos lastWedgeCell = null;
    /** 上次楔死传送的游戏时刻。 */
    private long lastWedgeAt = 0L;
    /** 同一格连续楔死次数（60s 起步翻倍封顶 5 分钟）。 */
    private int wedgeSeq = 0;

    /** 上次轻量跳发起的时刻与起始 Y（跳不起来就别跳了——直转传送）。 */
    private long wedgeHopAt = 0L;
    private double wedgeHopY = 0.0D;

    // ---- 转圈监测（2026-11-20：现场复现不了的打转行为靠实时采样抓） ----
    /** 上一采样 tick 的视线偏航角（NaN=窗口起点，不累计）。 */
    private float spinLastYRot = Float.NaN;
    /** 窗口内累计转向角（绝对值，含回正）。 */
    private float spinAccum;
    /** 当前观察窗口起始 gameTime。 */
    private long spinWinStart;
    /** 窗口起始位置（位移几乎为零才算打转）。 */
    private BlockPos spinAnchor;
    /** 打转日志冷却（同一轮只报一次，防刷屏）。 */
    private long spinLogUntil;

    /**
     * 转圈监测：3 秒一个窗口，累计视线转向角——原地（位移 &lt;1 格）累计
     * 转向 ≥360° 即判定打转，把导航目标、路径状态、脚下方块、拉黑状态
     * 全部打进日志（每轮冷却 10 秒只报一次）。打转=导航层出了问题但人没
     * 被楔死（楔死由 unstickIfWedged 管住），这正是"踩上桶顶就转圈"那类
     * 现场的取证通道。
     */
    private void spinWatch() {
        if (this.level().isClientSide() || this.isSleeping() || this.isPassenger()) {
            return;
        }
        long now = this.level().getGameTime();
        if (now < this.spinLogUntil) {
            return;
        }
        float yaw = this.getYRot();
        if (Float.isNaN(this.spinLastYRot)) {
            this.spinLastYRot = yaw;
            this.spinWinStart = now;
            this.spinAnchor = this.blockPosition();
            return;
        }
        float d = yaw - this.spinLastYRot;
        while (d > 180.0F) {
            d -= 360.0F;
        }
        while (d < -180.0F) {
            d += 360.0F;
        }
        this.spinAccum += Math.abs(d);
        this.spinLastYRot = yaw;
        if (now - this.spinWinStart < 60L) {
            return;
        }
        boolean spinning = this.spinAccum >= 360.0F
                && this.spinAnchor.distSqr(this.blockPosition()) < 1.0D;
        if (spinning) {
            var nav = this.getNavigation();
            var path = nav.getPath();
            BlockPos pos = this.blockPosition();
            BlockPos below = pos.below();
            StringBuilder sb = new StringBuilder("[BmfTown][转圈] {} 在 {} 原地打转：3 秒累计转向 {}°、位移 {} 格 | 导航目标 {} done={} 路径节点 {}");
            java.util.List<Object> args = new java.util.ArrayList<>(java.util.List.of(
                    this.getName().getString(), pos.toShortString(),
                    (int) this.spinAccum,
                    String.format("%.2f", Math.sqrt(this.spinAnchor.distSqr(pos))),
                    nav.getTargetPos() == null ? "无" : nav.getTargetPos().toShortString(),
                    nav.isDone(),
                    path == null ? 0 : path.getNodeCount()));
            if (path != null && !path.isDone()) {
                sb.append(" 下一点 {} index={}/{} canReach={} end={} position={} width={} inWater={} swimming={}");
                args.add(path.getNextNodePos().toShortString());
                args.add(path.getNextNodeIndex());
                args.add(path.getNodeCount());
                args.add(path.canReach());
                args.add(path.getEndNode()==null?"无":path.getEndNode().asBlockPos().toShortString());
                args.add(this.position());
                args.add(this.getBbWidth());
                args.add(this.isInWater());
                args.add(this.isSwimming());
            }
            sb.append(" | 脚下方块 {} onGround={}");
            args.add(this.level().getBlockState(below).getBlock().getName().getString());
            args.add(this.onGround());
            sb.append(" | 当前格{}、脚下方{}在黑名单");
            args.add(NavOps.blocked(this, pos) ? "在" : "不在");
            args.add(NavOps.blocked(this, below) ? "在" : "不在");
            // 贴身邻居取证（2026-11-20）：noPush 后居民互不推挤，怀疑"下一格
            // 被别的居民占着=碰撞冻结"——打转时把 1.5 格内邻居列出来直接验证
            java.util.List<String> neighbors = new java.util.ArrayList<>();
            for (var e : this.level().getEntitiesOfClass(Resident.class,
                    this.getBoundingBox().inflate(0.6D), e -> e != this)) {
                neighbors.add(e.getName().getString() + "@" + e.blockPosition().toShortString());
            }
            sb.append(" | 贴身邻居 {}");
            args.add(neighbors.isEmpty() ? "无" : String.join(",", neighbors));
            LOGGER.info(sb.toString(), args.toArray());
            this.spinLogUntil = now + 200L;
        }
        this.spinAccum = 0;
        this.spinWinStart = now;
        this.spinAnchor = this.blockPosition();
    }

    /**
     * 楔死脱困：导航进行中但长时间没挪窝（BAC 酒桶碰撞箱四边各缩 1/16，
     * 实体蹭进缝里半悬空卡住；地形缝同理——2026-11-19 实测）。
     * 物理推不动的路径重发没用，传送脱困。睡觉/坐下是合法驻留，排除。
     * （public：GameTest 直接驱动观察窗口。）
     */
    public void unstickIfWedged(net.minecraft.server.level.ServerLevel level) {
        if (this.isSleeping() || this.isPassenger()) {
            this.wedgePos = null;
            this.wedgeSoft = 0;
            return;
        }
        BlockPos here = this.blockPosition();
        if (!here.equals(this.wedgePos)) {
            this.wedgePos = here;
            this.wedgeSince = level.getGameTime();
            this.wedgeSoft = 0;
            return;
        }
        // 位置没变但导航已完成=工作驻足/发呆，合法驻留不脱困；
        // 只有"路径在跑却纹丝不动"（楔缝）才脱困
        if (this.getNavigation().isDone()) {
            return;
        }
        long elapsed = level.getGameTime() - this.wedgeSince;
        if (elapsed < WEDGE_SOFT_TICKS) {
            // 上一跳的垂直验收（提前到门槛期内也做）：跳了却没离地
            // （半悬空 onGround 恒不成立/顶上有盖/几何卡死）——轻量自救对
            // 这种几何永远无效，立刻烧掉剩余次数直转传送，别白等 10 秒
            //（2026-11-19 实测"还是跳不起来"二轮）。
            if (this.wedgeSoft > 0
                    && level.getGameTime() - this.wedgeHopAt >= 10L
                    && this.getY() - this.wedgeHopY < 0.25D) {
                this.wedgeSoft = WEDGE_SOFT_MAX;
                this.wedgeSince = level.getGameTime() - WEDGE_SOFT_TICKS;
            }
            return;
        }
        // 第一级（轻量）：定向跳+掐掉路径——跳可能把半悬空的身子颠出缝，
        // 掐掉让 Goal/NavOps 重发换路。最多 2 次，别反复跳半天不解决。
        if (this.wedgeSoft < WEDGE_SOFT_MAX) {
            this.wedgeSoft++;
            this.wedgeSince = level.getGameTime();
            this.wedgeHopAt = level.getGameTime();
            this.wedgeHopY = this.getY();
            // 先记前进方向再掐路径（stop() 会清掉 path）——用路径下一节点
            // 而非目标中心：下一节点就是实体刚才顶着撞的那面墙，方向最正
            var path = this.getNavigation().getPath();
            net.minecraft.world.phys.Vec3 aim = null;
            if (path != null && !path.isDone()) {
                aim = net.minecraft.world.phys.Vec3.atBottomCenterOf(
                        path.getNextNodePos());
            } else if (this.getNavigation().getTargetPos() != null) {
                aim = net.minecraft.world.phys.Vec3.atBottomCenterOf(
                        this.getNavigation().getTargetPos());
            }
            this.getNavigation().stop();
            this.getJumpControl().jump();
            if (aim != null) {
                // jumpControl 的跳只在 onGround 生效（楔死恰是半悬空=永不
                // 生效），落地摩擦（石面 0.546/tick）还会把水平冲量吃掉——
                // 直接给完整跳跃向量（水平 0.35 + 垂直 0.42），半悬空也能
                // 弹起来（2026-11-19 实测"定向跳也跳不上去"二轮）。
                double dx = aim.x - this.getX();
                double dz = aim.z - this.getZ();
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > 0.2D) {
                    this.setDeltaMovement(dx / d * 0.35D, 0.42D, dz / d * 0.35D);
                } else {
                    this.setDeltaMovement(this.getDeltaMovement().x, 0.42D,
                            this.getDeltaMovement().z);
                }
                this.hasImpulse = true;
            }
            LOGGER.debug("[BmfTown] {} 路径卡住没挪窝——轻量脱困（定向跳+掐掉重走，第 {}/{} 次）",
                    this.getName().getString(), this.wedgeSoft, WEDGE_SOFT_MAX);
            return;
        }
        // 第二级：轻量救不动=真楔死（酒桶缝半悬空，物理推不动），就近传送脱困
        // 仅脱困传送做实体级复核：栅栏等可从脚下伸入落点；也不应回传到刚楔死的旧格。
        // findStandable 先调用过滤器，先做廉价的格子判定，避免对整片空间查询碰撞。
        java.util.function.Predicate<BlockPos> canLand = p -> !NavOps.blocked(this, p)
                && NavOps.isStandable(level, p)
                && level.noCollision(this, this.getBoundingBox().move(
                        p.getX() + 0.5D - this.getX(), p.getY() - this.getY(),
                        p.getZ() + 0.5D - this.getZ()));
        BlockPos spot = NavOps.findStandable(level, here, 6,
                here.getY() - 4, here.getY() + 4, here, canLand); // 排除自己所在格（避免原地空转）
        if (spot == null) {
            spot = NavOps.findStandable(level, here, 12,
                    here.getY() - 6, here.getY() + 6, here, canLand);
        }
        // 落点优先城内（containsEntity XZ 口径，2026-11-19 实测：楔死在酒桶旁
        // 传到 19,69,21——酒馆区块外 1 格，把人传出城触发整条回城死链）。
        // 近处落点在城外时，扩大半径在城内重找；城内实在没有才退回近处落点
        if (spot != null && !this.inOwnTown(level, spot)) {
            BlockPos inner = NavOps.findStandable(level, here, 24,
                    here.getY() - 8, here.getY() + 8, here,
                    p -> this.inOwnTown(level, p) && canLand.test(p));
            if (inner != null) {
                spot = inner;
            }
        }
        this.wedgeSince = level.getGameTime(); // 无论成败都重开观察窗口
        this.wedgeSoft = 0;
        // 楔死点拉黑，同一格反复楔死时递增翻倍（2026-11-19 实测：20,69,21
        // 连送 4 轮"传送→5 秒又楔回同一缝"——固定 60 秒拦不住确定性陷阱，
        // 每分钟重演一遍）。60s 起步翻倍封顶 5 分钟；换格或隔 60 秒以上
        // 视为新陷阱重新计。选点器（spotNear）与 approach 路线审计都不再
        // 接受"必经这个缝"的路线，下轮取水/投桶直接换目标。
        long now2 = level.getGameTime();
        if (here.equals(this.lastWedgeCell) && now2 - this.lastWedgeAt < 1200L) {
            this.wedgeSeq = Math.min(this.wedgeSeq + 1, 5);
        } else {
            this.wedgeSeq = 0;
        }
        this.lastWedgeCell = here;
        this.lastWedgeAt = now2;
        NavOps.markWedge(this, here, Math.min(1200L << this.wedgeSeq, 6000L));
        if (spot == null) {
            return;
        }
        this.getNavigation().stop();
        this.teleportTo(spot.getX() + 0.5D, spot.getY(), spot.getZ() + 0.5D);
        LOGGER.info("[BmfTown] {} 在 {} 楔进方块缝（轻量脱困救不动，物理推不动）——传送脱困到 {}",
                this.getName().getString(), here.toShortString(), spot.toShortString());
    }

    /** {@code pos} 是否落在本居民所属城的任意区块 XZ 内（无城=false）。 */
    private boolean inOwnTown(net.minecraft.server.level.ServerLevel level, BlockPos pos) {
        UUID townId = this.identity.townId();
        if (townId == null) {
            return false;
        }
        Town town = com.bmf.bmfstown.town.TownSaveData.get(level)
                .findTown(townId.toString());
        return town != null && town.containsEntity(pos);
    }

    /**
     * 距 {@code from} 最近的区块（0 号外框或追加区块）的<b>可站立</b>位置：
     * 先取几何中心再就近换算成能站的格子（中心落在方块里时螺旋外扩找站处）。
     * 在 NavOps 黑名单里的候选（此前证死的点）不选，全被拉黑返回 null。
     */
    private static BlockPos nearestBlockCenter(net.minecraft.server.level.ServerLevel level,
                                               Resident r, Town town, BlockPos from) {
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        BlockPos townCand = standableOrCenter(level, townCenter(town),
                town.min().getY(), town.max().getY(), from.getY());
        if (!NavOps.blocked(r, townCand)) {
            best = townCand;
            bestDist = distSqr(townCand, from);
        }
        // 第一轮只收"离所在区块边界 ≥2 格"的候选（2026-11-19 实测"城边转圈"）：
        // 返回点贴边的话，回城刚落地、漫步一迈又出城——振荡不止。边距点让
        // 居民回到城内腹地，冷却下来。全城都没有边距点（小选区）再放开。
        BlockPos bestSafe = null;
        double bestSafeDist = Double.MAX_VALUE;
        if (!NavOps.blocked(r, townCand)
                && insideMargin(townCand, town.min(), town.max(), 2)) {
            bestSafe = townCand;
            bestSafeDist = distSqr(townCand, from);
        }
        for (TownZone block : town.townBlocks()) {
            BlockPos c = standableOrCenter(level,
                    new BlockPos(
                            (block.min().getX() + block.max().getX()) / 2,
                            Mth.clamp((block.min().getY() + block.max().getY()) / 2,
                                    block.min().getY(), block.max().getY()),
                            (block.min().getZ() + block.max().getZ()) / 2),
                    block.min().getY(), block.max().getY(), from.getY());
            if (NavOps.blocked(r, c)) {
                continue; // 此前证死的点不再反复撞（2026-11-19 实测：酒馆高台循环）
            }
            double d = distSqr(c, from);
            if (d < bestDist) {
                bestDist = d;
                best = c;
            }
            if (d < bestSafeDist && insideMargin(c, block.min(), block.max(), 2)) {
                bestSafeDist = d;
                bestSafe = c;
            }
        }
        return bestSafe != null ? bestSafe : best;
    }

    /** p 的 XZ 是否离 [min,max] 框每条边都 ≥ margin 格。 */
    private static boolean insideMargin(BlockPos p, BlockPos min, BlockPos max, int margin) {
        return p.getX() >= min.getX() + margin && p.getX() <= max.getX() - margin
                && p.getZ() >= min.getZ() + margin && p.getZ() <= max.getZ() - margin;
    }

    /**
     * 中心点就近换算可站立格（半径 4）；换不出就原样返回中心点。
     * 先在居民所在 Y 层 ±2 内找（2026-11-19 实测：酒馆中心可站立格在 Y69
     * 高台上，居民在楼下 Y63，返回目标飞到 6 格高的台面=走不上去无限 STUCK）；
     * 同层实在没有再放宽到整个选区 Y 范围。
     */
    private static BlockPos standableOrCenter(net.minecraft.server.level.ServerLevel level,
                                              BlockPos center, int yMin, int yMax,
                                              int preferY) {
        BlockPos stand = NavOps.findStandable(level, center, 4,
                preferY - 2, preferY + 2);
        if (stand == null) {
            stand = NavOps.findStandable(level, center, 4,
                    Math.min(yMin, center.getY()) - 1, Math.max(yMax, center.getY()) + 1);
        }
        return stand != null ? stand : center;
    }

    /** 城内随机撒一个可站立点（回城目标不可达时的备选：外框 + 各追加区块各试）。 */
    private static BlockPos randomStandableInTown(net.minecraft.server.level.ServerLevel level,
                                                  Town town) {
        BlockPos cand = scatterInBox(level, town.min(), town.max());
        if (cand != null) {
            return cand;
        }
        for (TownZone block : town.townBlocks()) {
            cand = scatterInBox(level, block.min(), block.max());
            if (cand != null) {
                return cand;
            }
        }
        return null;
    }

    /** 在 AABB 内随机取 (x,z)、y 区间随机取层，就近找可站立格；找不到 null。 */
    private static BlockPos scatterInBox(net.minecraft.server.level.ServerLevel level,
                                         BlockPos min, BlockPos max) {
        var rnd = level.random;
        int x = Mth.randomBetweenInclusive(rnd, min.getX(), max.getX());
        int z = Mth.randomBetweenInclusive(rnd, min.getZ(), max.getZ());
        int yMid = Mth.randomBetweenInclusive(rnd, min.getY(), max.getY());
        return NavOps.findStandable(level, new BlockPos(x, yMid, z), 2,
                min.getY() - 1, max.getY() + 1);
    }

    private static double distSqr(BlockPos a, BlockPos b) {
        double dx = a.getX() - b.getX();
        double dy = a.getY() - b.getY();
        double dz = a.getZ() - b.getZ();
        return dx * dx + dy * dy + dz * dz;
    }

    /** 城镇外框的几何中心，y 夹进外框范围（中心点必须落在实体能站的空间语义内）。 */
    private static BlockPos townCenter(Town town) {
        return new BlockPos(
                (town.min().getX() + town.max().getX()) / 2,
                Mth.clamp((town.min().getY() + town.max().getY()) / 2,
                        town.min().getY(), town.max().getY()),
                (town.min().getZ() + town.max().getZ()) / 2);
    }

    private UUID activityTownId() {
        return this.identity.isForeignVisitor() ? this.identity.foreignHostTownId() : this.identity.townId();
    }

    /** 档案里绑定的城镇（仅在镇民当前所处维度有效时返回，否则 null）。服务端专用。 */
    @Nullable
    public Town boundTown() {
        return this.townInCurrentDimension(this.identity.townId());
    }

    @Nullable
    private Town townInCurrentDimension(@Nullable UUID townId) {
        if (!(this.level() instanceof net.minecraft.server.level.ServerLevel serverLevel)) {
            return null;
        }
        if (townId == null) {
            return null;
        }
        Town town = com.bmf.bmfstown.town.TownSaveData.get(serverLevel).findTown(townId.toString());
        if (town == null || !town.dimension().equals(serverLevel.dimension().location().toString())) {
            return null;
        }
        return town;
    }

    /**
     * 同镇判定（2026-11-29，决策 #151 / 坑101）：{@code a} 与 {@code b} 是否都属于同一个镇。
     *
     * <h2>为什么需要它</h2>
     * 还手（{@code RetaliateGoal}）、呼救（{@code PersonalityEventHandler}）、
     * 助战（{@code AssistGoal}）三处原本只排除玩家，没有"攻击者是不是自己人"这一条。
     * 于是任何对同镇居民的伤害都会滚成一场全镇混战（坑101）——
     * 比武就是第一条引信。
     *
     * <h2>判据为什么是 townId 而不是 boundTown()</h2>
     * {@code boundTown()} 要求镇民<b>此刻站在自己镇的维度里</b>，否则返回 null。
     * 用它判同镇会出现"两个人在别的维度打起来就不算同镇"这种荒谬结果——
     * 关系是档案属性，不该随坐标变化。
     * <b>两边都 null 不算同镇</b>：两个无归属的野人互砍还不还手，比现在还怪。
     */
    public static boolean isSameTown(@Nullable Resident a, @Nullable Resident b) {
        if (a == null || b == null || a == b) {
            return false;
        }
        UUID idA = a.identity.townId();
        UUID idB = b.identity.townId();
        return idA != null && idA.equals(idB);
    }

    /**
     * 自己人判定（对任意攻击实体的版本）：攻击者是同镇居民 ⇒ true。
     * 只认 {@link Resident}；玩家、怪物、"无主"攻击一律 false（保持原行为）。
     */
    public boolean isAllyOf(@Nullable net.minecraft.world.entity.Entity other) {
        return other instanceof Resident otherResident && isSameTown(this, otherResident);
    }

    // ==========================================================
    //  觅食（v0.6：就餐区箱子 → 背包）
    // ==========================================================
    //
    //  设计（与产品决策一致）：
    //   · 触发：饥饿没满且背包无可用餐食。无储备可以预先补货；
    //     有储备只在能找到当下可吃的补餐时才走，不能为了同样吃不下的东西跑一趟；
    //   · 选区：所属城镇的就餐区里选中心点最近的（就近原则第一级）；
    //   · 选箱：到达就餐区后扫描区域内所有容器，选带食物的最近的
    //     （就近原则第二级）；
    //   · 拿取：像玩家一样"打开"箱子（盖子动画 + 音效），停留半秒，
    //     然后拿最多 FORAGE_TAKE_COUNT（默认 3）个——不够就拿全部；
    //   · 兜底：任何一步失败 → 放弃本轮，FORAGE_RETRY_TICKS 后重试。
    //
    //  状态机为什么这样设计（第一版踩的坑）：
    //   1. 到达判定用 3 格而不是 2.5——寻路的终点不一定紧贴箱子
    //      （箱子周围可能站不进去），阈值太苛刻会导致"走到了旁边
    //      却判为没到→放弃→空手离开"，玩家看到的就是"他走了但没拿"；
    //   2. 导航被打断（推挤/漫步抢路径）先重推最多 8 次再放弃，
    //      而不是一次 isDone 就整轮作废；
    //   3. 整轮 60 秒超时兜底——不管卡在哪一步都会回到空闲态，
    //      绝不存在"永远站着"的死态。

    /** 区域扫描的方块数上限——防止超大选区一次扫描卡服。 */
    private static final int MAX_ZONE_SCAN = 20 * 20 * 20;
    /** 整轮觅食超时（tick），60 秒。 */
    private static final int FORAGE_TIMEOUT_TICKS = 20 * 60;
    /** 导航重推次数上限，超过即视为走不到。 */
    private static final int FORAGE_MAX_REPICK = 8;
    /** 判定"到达箱子旁"的距离（格）。 */
    private static final double CHEST_REACH = 3.0D;
    /** 开箱后停留的 tick 数（盖子动画 + 音效的表演时间）。 */
    private static final int TAKE_DELAY_TICKS = 10;

    private void tickForaging() {
        if (this.forageRetryCooldown > 0) {
            this.forageRetryCooldown--;
        }

        switch (this.forageState) {
            case NONE -> {
                if (this.forageCheckCooldown-- > 0) {
                    return;
                }
                this.forageCheckCooldown = 20;
                this.tryStartForaging();
            }
            case GO_ZONE -> this.tickGoZone();
            case GO_CHEST -> this.tickGoChest();
            case TAKE -> this.tickTake();
        }
    }

    /** 无储备先走向就餐区；有储备先确认当下确有合适的补餐。 */
    private void tryStartForaging() {
        if (diningMeal.engaged() || this.forageRetryCooldown > 0) {
            return;
        }
        if (this.status.hunger() >= Status.MAX_HUNGER) {
            return; // 不饿
        }
        if (this.eatingSlot >= 0 || this.isUsingItem() || MealStock.hasUsableFood(this, wantsMedicalEat())) {
            return; // 背包已有当下能吃的食物，或正在使用物品
        }
        boolean stocked = this.hasAnyFood();
        if (stocked && this.level().getGameTime() < this.nextSupplementCheck) {
            return;
        }
        TownZone zone = nearestDiningZone();
        if (zone == null) {
            return; // 没绑城镇或城镇没有就餐区——安静放弃，下轮再查
        }
        if (LOGGER.isDebugEnabled()) {
            Town town = boundTown();
            List<TownZone> allZones = town == null
                    ? List.of()
                    : town.zones(com.bmf.bmfstown.town.TownWandMode.DINING);
            LOGGER.debug("[BmfTown][觅食] 城镇共有 {} 个就餐区：{}",
                    allZones.size(),
                    allZones.stream()
                            .map(z -> z.min().toShortString() + "~" + z.max().toShortString())
                            .collect(java.util.stream.Collectors.joining("、")));
        }
        if (stocked || zone.contains(this.blockPosition())) {
            // 预查与进区后的选箱用同一套判据。未选中不发导航，也不打断其他行为。
            this.scanForChest(List.of(zone));
        } else {
            this.beginForaging();
            this.navigateToZone(zone);
            LOGGER.debug("[BmfTown][觅食] {} 出发去就餐区 ({})~({})",
                    this.getName().getString(), zone.min().toShortString(),
                    zone.max().toShortString());
        }
    }

    /** 开启一轮觅食（状态与计时归零）。 */
    private void beginForaging() {
        this.forageState = ForageState.GO_ZONE;
        this.forageTicks = 0;
        this.forageRepicks = 0;
        this.forageRepathDelay = 0;
        this.forageChest = null;
    }

    /** 阶段 1：走向就餐区；到了就扫箱。 */
    private void tickGoZone() {
        if (!this.tickForageTimeout()) {
            return;
        }
        TownZone zone = nearestDiningZone();
        if (zone == null) {
            this.cancelForaging(); // 城镇/区域被删，安静收场
            return;
        }
        if (zone.contains(this.blockPosition())) {
            this.scanForChest(List.of(zone));
            return;
        }
        // 没到：走丢了就再推一把，推满次数才认输。
        // 重推之间隔 10 tick——寻路失败时 isDone 每 tick 都是 true，
        // 不隔开的话 8 次重试一秒内烧光，玩家看到的就是"站着不动然后空手走人"
        if (this.getNavigation().isDone()) {
            if (this.forageRepathDelay > 0) {
                this.forageRepathDelay--;
                return;
            }
            this.forageRepathDelay = 10;
            this.forageRepicks++;
            if (this.forageRepicks >= 4) {
                // 走不进就餐区：绕过"进区"这一步，直接全城扫"带食物的容器"。
                // 区中心/随机点不可达时，人往往其实就站在某口箱子旁边——
                // 死磕区中心只会永远"寻路失败"。
                LOGGER.debug("[BmfTown][觅食] {} 进不了就餐区，降级为直接扫全城箱",
                        this.getName().getString());
                this.scanForChest(this.allDiningZones());
                return;
            }
            this.navigateToZone(zone);
        }
    }

    /** 阶段 2：走向锁定的箱子；够了就开箱。 */
    private void tickGoChest() {
        if (!this.tickForageTimeout()) {
            return;
        }
        BlockPos chest = this.forageChest;
        if (chest == null || nearestDiningZone() == null) {
            this.cancelForaging();
            return;
        }
        if (chest.closerThan(this.blockPosition(), CHEST_REACH)) {
            this.startTake(chest);
            return;
        }
        if (this.getNavigation().isDone()) {
            if (this.forageRepathDelay > 0) {
                this.forageRepathDelay--;
                return;
            }
            this.forageRepathDelay = 10;
            // 就在箱子 6 格内却寻不进最后几格（贴墙/围栏围箱子）：
            // 视觉上他已经站在箱边了，直接当到达处理，别再空转重推
            if (chest.closerThan(this.blockPosition(), CHEST_REACH * 2)) {
                this.startTake(chest);
                return;
            }
            this.forageRepicks++;
            if (this.forageRepicks > FORAGE_MAX_REPICK) {
                this.giveUpForaging("多次寻路仍未抵达箱子（距离 "
                        + String.format("%.1f", Math.sqrt(chest.distSqr(this.blockPosition()))) + " 格）");
                return;
            }
            this.repathToChest();
        }
    }

    /** 进入"开箱"表演阶段（到达判定通过后的公共入口）。 */
    private void startTake(BlockPos chest) {
        this.forageState = ForageState.TAKE;
        this.takeDelay = TAKE_DELAY_TICKS;
        this.getNavigation().stop();
        this.containerFx((net.minecraft.server.level.ServerLevel) this.level(), chest, true);
    }

    /**
     * 重推去箱子的导航。
     *
     * <p>箱子正上方那格常是站不进去的（贴墙摆、围栅栏、上锁漏斗邻接等），
     * 只会朝着箱子坐标寻路时原版直接返回 false。改成在箱子周围
     * 撒一圈邻近站立点：只要 3 格到达判定内有任何一格能走过去就算成。
     */
    private void repathToChest() {
        BlockPos chest = this.forageChest;
        if (chest == null) {
            return;
        }
        double speed = Config.STROLL_SPEED.get();
        if (this.tryMoveToStandable(chest, speed)) {
            return;
        }
        for (int i = 0; i < 8; i++) {
            int dx = this.getRandom().nextInt(5) - 2;  // -2..2
            int dz = this.getRandom().nextInt(5) - 2;
            if (dx == 0 && dz == 0) {
                continue;
            }
            BlockPos p = chest.offset(dx, 0, dz);
            // 箱子边上常有半砖/台阶差，上下各试一格
            if (this.tryMoveToStandable(p, speed)
                    || this.tryMoveToStandable(p.above(), speed)
                    || this.tryMoveToStandable(p.below(), speed)) {
                return;
            }
        }
    }

    /** 阶段 3：盖子已打开，停留半秒，真的拿取。 */
    private void tickTake() {
        if (this.takeDelay-- > 0) {
            return;
        }
        BlockPos chest = this.forageChest;
        if (chest != null && this.level() instanceof net.minecraft.server.level.ServerLevel serverLevel) {
            this.doTakeFood(serverLevel, chest);
            this.containerFx(serverLevel, chest, false);
        }
        this.cancelForaging();
    }

    /** 就餐区里选"中心点最近的一个"（就近原则第一级）。 */
    @Nullable
    private TownZone nearestDiningZone() {
        Town town = boundTown();
        if (town == null) {
            return null;
        }
        TownZone best = null;
        double bestDist = Double.MAX_VALUE;
        for (TownZone zone : town.zones(com.bmf.bmfstown.town.TownWandMode.DINING)) {
            BlockPos c = zoneCenter(zone);
            double d = c.distSqr(this.blockPosition());
            if (best == null || d < bestDist) {
                best = zone;
                bestDist = d;
            }
        }
        return best;
    }

    private void navigateToZone(TownZone zone) {
        double speed = Config.STROLL_SPEED.get();
        // 先试"中心点就近的可站立格"（中心常悬在作物、栅栏、酒桶上，
        // 2026-11-19：直接瞄准几何中心=往方块里走）；再撒点兜底
        if (this.level() instanceof net.minecraft.server.level.ServerLevel sl) {
            BlockPos stand = NavOps.findStandable(sl, zoneCenter(zone), 4,
                    zone.min().getY() - 1, zone.max().getY() + 1);
            if (stand != null && this.tryMoveToStandable(stand, speed)) {
                return;
            }
        }
        if (this.tryMoveToStandable(zoneCenter(zone), speed)) {
            return;
        }
        for (int i = 0; i < 8; i++) {
            int x = net.minecraft.util.Mth.randomBetweenInclusive(this.getRandom(),
                    zone.min().getX(), zone.max().getX());
            int z = net.minecraft.util.Mth.randomBetweenInclusive(this.getRandom(),
                    zone.min().getZ(), zone.max().getZ());
            BlockPos p = new BlockPos(x, zone.min().getY(), z);
            if (this.tryMoveToStandable(p, speed)) {
                return;
            }
        }
        // 全部撒点失败：由 tickGoZone 计数重试，再降级为全城选箱。
    }

    /**
     * 尝试走到某个可站立的格子。
     *
     * <p>站立检查由 {@link NavOps#isStandable} 负责：脚下须有承托，
     * 脚位和头位须有净空。不满足条件就不发起寻路；若原版寻路失败，
     * 调用方决定换点还是放弃。
     */
    private boolean tryMoveToStandable(BlockPos pos, double speed) {
        if (!NavOps.isStandable(this.level(), pos)) return false;
        return this.getNavigation().moveTo(
                pos.getX() + 0.5D, pos.getY(), pos.getZ() + 0.5D, speed);
    }

    /**
     * 在给定的一批就餐区里锁定要去的容器，锁定后走过去。
     * 传单个区就是"进区扫箱"，传全部区就是"进不了区的降级扫法"。
     *
     * <p><b>先定答案、再定箱子（v0.9.1 定稿）</b>：
     * 优先当下可吃食物，再按以下顺序：① 全区有爱吃的食物 → 锁定"含爱吃的食物的最近容器"；
     * ② 全区没有 → 目标食物=全区营养最低的 → 锁定"含该营养食物的最近容器"。
     * 就近原则只在"同一种答案"内生效——喜甜的宁可多走几步也要奔曲奇箱，
     * 绝不会因为牛排箱更近就拿一辈子牛排。
     */
    private void scanForChest(List<TownZone> zones) {
        if (!(this.level() instanceof net.minecraft.server.level.ServerLevel serverLevel)) {
            this.cancelForaging();
            return;
        }
        int containers = 0;
        boolean incomplete = false, food = false, suitable = false;
        BlockPos best = null;
        int bestRank = Integer.MAX_VALUE;
        double bestDist = Double.POSITIVE_INFINITY;
        boolean allowWaste = wantsMedicalEat();
        boolean stocked = hasAnyFood();
        for (TownZone zone : zones) {
            int scanned = 0;
            for (BlockPos pos : BlockPos.betweenClosed(zone.min(), zone.max())) {
                if (++scanned > MAX_ZONE_SCAN) {
                    incomplete = true;
                    break;
                }
                // 储备足够时的远程预查不能强载区块，也不能只检查大箱的一半。
                if (!serverLevel.hasChunkAt(pos)) {
                    incomplete = true;
                    continue;
                }
                var state = serverLevel.getBlockState(pos);
                if (state.getBlock() instanceof ChestBlock && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE
                        && !serverLevel.hasChunkAt(pos.relative(ChestBlock.getConnectedDirection(state)))) {
                    incomplete = true;
                    continue;
                }
                if (com.bmf.bmfstown.preference.food.DiningMeal.serving(serverLevel,boundTown(),pos)) continue;
                var container = HopperBlockEntity.getContainerAt(serverLevel, pos);
                if (container == null) continue;
                containers++;
                var offer = MealStock.offer(this, container, allowWaste, stocked);
                food |= offer.hasFood();
                suitable |= offer.suitable();
                if (!offer.available()) continue;
                double dist = pos.distSqr(this.blockPosition());
                if (offer.rank() < bestRank || (offer.rank() == bestRank && dist < bestDist)) {
                    bestRank = offer.rank();
                    bestDist = dist;
                    best = pos.immutable();
                }
            }
        }
        if (best == null) {
            String reason = incomplete ? "就餐区扫描不完整（区块未加载或超过扫描上限），未找到可取餐食"
                    : containers == 0 ? "就餐区没有容器"
                    : !food ? "就餐区容器内没有能补充饱食度的食物"
                    : !suitable ? "就餐区有食物，但当前饱食缺口不足"
                    : "背包装不下合适的食物";
            if (stocked) this.waitForSupplement(reason);
            else this.giveUpForaging(reason);
            return;
        }
        if (this.forageState == ForageState.NONE) this.beginForaging();
        this.forageChest = best;
        this.forageState = ForageState.GO_CHEST;
        this.forageRepicks = 0;
        this.forageRepathDelay = 0;
        if (!this.tryMoveToStandable(best, Config.STROLL_SPEED.get())) {
            // 箱子正格站不进去（贴墙/围栏），先在周围撒一圈邻近点
            this.repathToChest();
        }
        LOGGER.debug("[BmfTown][觅食] {} 锁定食物容器 {}",
                this.getName().getString(), best.toShortString());
    }

    /**
     * 真正的拿取：最多 FORAGE_TAKE_COUNT 个，不足拿全部；塞不下的放回箱子。
     *
     * <p><b>偏好拿取（v0.7 定稿，v0.9.1 补营养维度）</b>：两遍扫描——第一遍
     * 只拿对胃口的（{@code FoodTraits.matches}），没凑够再第二遍补普通食物，
     * 普通食物里<b>从营养最低的拿起</b>（防浪费）。
     * 偏好是<b>优先级</b>不是过滤条件，箱里没有爱吃的照样能吃饱。
     * 这样"玩家囤对库存"就能在囤货端管理全城心情：
     * 粮箱里同时有曲奇和面包时，喜甜的会自动优先拿曲奇，
     * 吃下去的瞬间心情事件自然发生，不需要任何额外喂食操作。
     */
    private void doTakeFood(net.minecraft.server.level.ServerLevel level, BlockPos chest) {
        // 与扫描同款：必须用 getContainerAt 合并大箱子两半，
        // 否则 getBlockEntity 只拿到所在半边的 27 格——
        // 食物在另一半时就是"开盖→摸空→合盖"无限循环（实测踩坑）。
        if (com.bmf.bmfstown.preference.food.DiningMeal.serving(level,boundTown(),chest)) return;
        var container = HopperBlockEntity.getContainerAt(level, chest);
        if (container == null) {
            this.giveUpForaging("抵达后容器已不存在");
            return;
        }
        // 从锁定到开盖结束有时间差。别人可能已取走最后一份合适的食物。
        boolean medical = wantsMedicalEat();
        if (this.status.hunger() >= Status.MAX_HUNGER || this.eatingSlot >= 0 || this.isUsingItem()
                || MealStock.hasUsableFood(this, medical)) return;
        boolean stocked = this.hasAnyFood();
        var offer = MealStock.offer(this, container, medical, stocked);
        if (!offer.available()) {
            String reason = !offer.hasFood() ? "抵达后容器内已没有食物"
                    : !offer.suitable() ? "抵达后剩余食物均超过当前饱食缺口"
                    : "背包装不下合适的食物";
            if (stocked) this.waitForSupplement(reason);
            else this.giveUpForaging(reason);
            return;
        }
        int want = Config.FORAGE_TAKE_COUNT.get();
        int taken = MealStock.take(this, container, want, medical);
        if (taken == 0 || !MealStock.hasUsableFood(this, medical)) this.forageRetryCooldown = Config.FORAGE_RETRY_TICKS.get();
        if (taken > 0) {
            CompulsiveChecks.noteContainer(this,level,chest,0);
            LOGGER.debug("[BmfTown][觅食] {} 从 {} 拿了 {} 个食物（背包现有食物 {} 个）",
                    this.getName().getString(), chest.toShortString(), taken,
                    countBackpackFood());
        }
    }

    /** 超时兜底。返回 false 表示本轮已被超时终结。 */
    private boolean tickForageTimeout() {
        if (++this.forageTicks > FORAGE_TIMEOUT_TICKS) {
            this.giveUpForaging(this.forageState == ForageState.GO_ZONE ? "前往就餐区超时" : "前往食物容器超时");
            return false;
        }
        return true;
    }

    /** 有储备但本次没有更合适的食物是正常等待，不是缺粮或寻路失败。 */
    private void waitForSupplement(String reason) {
        this.cancelForaging();
        this.nextSupplementCheck = this.level().getGameTime() + Config.FORAGE_RETRY_TICKS.get();
        LOGGER.debug("[BmfTown][觅食] {} 已有储备，暂不补餐（{}）", this.getName().getString(), reason);
    }

    /** 本城镇的全部就餐区（没有绑城镇时为空列表）。 */
    private List<TownZone> allDiningZones() {
        Town town = this.boundTown();
        return town == null
                ? List.of()
                : town.zones(com.bmf.bmfstown.town.TownWandMode.DINING);
    }

    /**
     * 播放容器开/关的表演。
     *
     * <h2>通用，不挑容器类型</h2>
     * <ul>
     *   <li><b>动画</b>：箱子与木桶的原版盖子动画都由"方块事件 1（打开
     *       人数 +/-）"驱动，谁支持就给谁发，不支持的事件会被静默忽略；</li>
     *   <li><b>音效</b>：直接取该方块自己的 {@link net.minecraft.world.level.block.SoundType}
     *       的开/关音——箱子出箱子声、木桶出木桶声，加新容器类型零改动。</li>
     * </ul>
     * 原版玩家开容器的声音走的正是同一条路（ContainerOpenersCounter
     * 里也是 {@code state.getSoundType().getOpenSound()}）。
     */
    public void containerFx(net.minecraft.server.level.ServerLevel level, BlockPos pos, boolean open) {
        if (pos == null || !level.hasChunkAt(pos)) {
            return;
        }
        var state = level.getBlockState(pos);
        var block = state.getBlock();
        if(CompulsiveChecks.chestFx(this,level,pos,open)) return;
        if (block instanceof net.minecraft.world.level.block.ChestBlock
                || block instanceof net.minecraft.world.level.block.BarrelBlock) {
            level.blockEvent(pos, block, 1, open ? 1 : 0);
        }
        // 1.21.1 的 SoundType 没有开/关音，原版也是按容器类型各自写死的；
        // 这里统一映射，新增容器类型在这里加一行即可。
        net.minecraft.sounds.SoundEvent sound;
        if (block instanceof net.minecraft.world.level.block.BarrelBlock) {
            sound = open ? net.minecraft.sounds.SoundEvents.BARREL_OPEN
                         : net.minecraft.sounds.SoundEvents.BARREL_CLOSE;
        } else if (block instanceof net.minecraft.world.level.block.ShulkerBoxBlock) {
            sound = open ? net.minecraft.sounds.SoundEvents.SHULKER_BOX_OPEN
                         : net.minecraft.sounds.SoundEvents.SHULKER_BOX_CLOSE;
        } else {
            sound = open ? net.minecraft.sounds.SoundEvents.CHEST_OPEN
                         : net.minecraft.sounds.SoundEvents.CHEST_CLOSE;
        }
        level.playSound(null, pos, sound,
                net.minecraft.sounds.SoundSource.BLOCKS, 0.5F,
                level.random.nextFloat() * 0.1F + 0.9F);
    }

    /** 延迟关盖目标（stop() 理货路径的开盖表演收尾用）。 */
    @Nullable
    private BlockPos pendingLidClose;
    /** 延迟关盖倒计时（tick）。 */
    private int pendingLidCloseTicks;

    /**
     * 开盖表演 + 延迟自动关盖。stop() 理货路径没有 Goal tick 来发关盖事件
     * （发开不发关，箱盖会一直悬着），由 {@link #customServerAiStep} 心跳
     * 倒计时到 0 代发关盖。若期间居民离场/死亡，心跳停走，箱盖悬空可接受
     * （无货交互，纯观感）。
     */
    public void containerFxOpenThenClose(net.minecraft.server.level.ServerLevel level,
            BlockPos pos, int closeDelayTicks) {
        if(this.pendingLidClose!=null) containerFx(level,this.pendingLidClose,false);
        containerFx(level, pos, true);
        this.pendingLidClose = pos.immutable();
        this.pendingLidCloseTicks = Math.max(1, closeDelayTicks);
        CompulsiveChecks.noteContainer(this,level,pos,closeDelayTicks);
    }

    // ---- 收尾归还待办（#72） ----

    /**
     * 待还任务（决策 #72，2026-11-17）：stop() 理货时最近的登记容器超出
     * {@link JobKit#RETURN_REACH}，为守住"下班不揣料"又不隔空放货，
     * 把容器池+过滤器挂成待还任务，由 {@link ReturnCargoGoal}（优先级 3）
     * 驱动走过去再还+开箱表演。
     *
     * <p>仅内存态（不落盘）：存档重载后待还丢失，材料留在身上，
     * 下次 stop() 理货时自然重试——与"全满留身上"同一兜底口径。
     */
    public record PendingReturn(List<BlockPos> pool,
            java.util.function.Predicate<ItemStack> filter) {
    }

    /** 当前待还任务；null = 无待还。 */
    @Nullable
    private PendingReturn pendingReturn;

    @Nullable
    public PendingReturn getPendingReturn() {
        return this.pendingReturn;
    }

    /** 挂/更新待还任务（giveBack 范围内没卸完时调用）。 */
    public void setPendingReturn(@Nullable PendingReturn pending) {
        this.pendingReturn = pending;
    }

    /** 归还完成/池子全满后清掉。 */
    public void clearPendingReturn() {
        this.pendingReturn = null;
    }

    /** 本轮觅食失败收场：冷却一段时间再试（避免空转）。 */
    private void giveUpForaging(String reason) {
        this.cancelForaging();
        this.forageRetryCooldown = Config.FORAGE_RETRY_TICKS.get();
        // WARN 而不是 DEBUG：觅食失败是要玩家看见的排障信息（DEBUG 在常规配置下不可见）。
        // 带上自身坐标，对照箱/区坐标一眼能看出是"走不到"还是"没得拿"。
        long now = this.level().getGameTime();
        if (now >= this.nextForageWarning) {
            this.nextForageWarning = now + 20 * 30;
            LOGGER.warn("[BmfTown][觅食] {} 本轮失败（{}，位置 {}），{} tick 后重试",
                    this.getName().getString(), reason, this.blockPosition().toShortString(),
                    this.forageRetryCooldown);
        }
        // 挨饿心情事件不再在这里触发（v0.9.3 修订，用户定稿）：
        // 觅食失败 ≠ 挨饿——饱食度还有 15 的"没拿到吃的"不该扣心情。
        // 真·挨饿判定挪到 tick 主循环：饱食度归零 且 不在觅食/进食中。
        // 觅食失败后 forageState 归位 NONE，下一 tick 自然落到那条判定上。
    }

    /** 结束本轮觅食（成功或中性收场），不设冷却。 */
    private void cancelForaging() {
        this.forageState = ForageState.NONE;
        this.forageChest = null;
        this.forageTicks = 0;
        this.forageRepicks = 0;
    }

    /** 背包里是否还有任何食物（不管营养多少、能不能不浪费地吃下）。 */
    private int countBackpackFood() {
        int count = 0;
        for (int i = 0; i < this.inventory.getContainerSize(); i++) {
            ItemStack stack = this.inventory.getItem(i);
            if (HungerSystem.isMeal(stack,this)) {
                count += stack.getCount();
            }
        }
        return count;
    }

    private boolean hasAnyFood() {
        for (int i = 0; i < this.inventory.getContainerSize(); i++) {
            ItemStack stack = this.inventory.getItem(i);
            if (HungerSystem.isMeal(stack,this)) {
                return true;
            }
        }
        return false;
    }

    /** 就餐区的几何中心（y 夹进区域范围，理由同 {@link #townCenter}）。 */
    private static BlockPos zoneCenter(com.bmf.bmfstown.town.TownZone zone) {
        return new BlockPos(
                (zone.min().getX() + zone.max().getX()) / 2,
                Mth.clamp((zone.min().getY() + zone.max().getY()) / 2,
                        zone.min().getY(), zone.max().getY()),
                (zone.min().getZ() + zone.max().getZ()) / 2);
    }

    // ==========================================================
    //  睡眠（v0.7：夜晚回住宅区躺床）
    // ==========================================================
    //
    //  设计（与产品决策一致）：
    //   · 住宅手动分配，一人一个住宅区；床不指定——就近挑没人躺的；
    //   · 占用判定 = 原版 Pose.SLEEPING（与 HousingZones 同口径），
     //    所以玩家躺上去天然互斥，玩家点村民睡的床，原版 BedBlock
    //    会直接 wakeUp()，我们靠"睡姿消失"感知被叫醒；
    //   · 白天在城里游荡（既有漫步 Goal 不动），晚上回住宅区睡觉；
    //   · 兜底：任何一步失败 → 放弃本轮，SLEEP_RETRY_TICKS 后重试；
    //     走不到家/床没了/被吵醒都有明确出口，无死态。

    /**
     * 睡眠状态机。每 tick 服务端跑一次。
     *
     * <p>入口判断收敛在 AWAKE 态（节流查"天黑没"），一旦出发
     * 就由超时与天亮两个出口保证必然回到 AWAKE。
     */
    private void tickSleep() {
        // 簿记员带路差事进行中（目标挂着）不睡觉：被玩家夜里叫醒就干完活再回床
        if (this.getBookkeeperFindTarget() != null) {
            return;
        }
        if (!(this.level() instanceof net.minecraft.server.level.ServerLevel level)) {
            return;
        }
        if (this.sleepRetryCooldown > 0) {
            this.sleepRetryCooldown--;
        }
        if (this.sleepKickCooldown > 0) {
            this.sleepKickCooldown--;
        }
        boolean night = isNightForMe(level);

        // 读档对账（v0.8.1 实测 bug 修复）：sleepState 不落档，而 vanilla 会把
        // "睡姿 + 床坐标"存进实体 NBT——存档时正在睡的镇民，读档后睡姿还在、
        // 状态机却已回 AWAKE，从此没人清睡姿 → 白天躺着走路吃饭。
        // 对账两种结局：还在睡觉窗口且床还在 → 恢复 SLEEPING 继续睡；
        // 否则（天亮/床没了）→ 清掉残留睡姿，绝不允许躺姿行走。
        if (this.sleepState == SleepState.AWAKE && this.getSleepingPos().isPresent()) {
            BlockPos staleBed = this.getSleepingPos().get();
            if (night && level.getBlockState(staleBed).is(net.minecraft.tags.BlockTags.BEDS)) {
                this.sleepState = SleepState.SLEEPING;
                this.targetBed = staleBed;
                this.sleepTravelTicks = 0;
                LOGGER.debug("[BmfTown][睡眠] {} 读档恢复睡眠状态 {}",
                        this.getName().getString(), staleBed.toShortString());
            } else {
                this.stopSleeping();
                LOGGER.debug("[BmfTown][睡眠] {} 读档清理残留睡姿", this.getName().getString());
            }
        }

        switch (this.sleepState) {
            case AWAKE -> {
                if (!night || this.sleepRetryCooldown > 0 || this.sleepKickCooldown > 0) {
                    return;
                }
                if (this.sleepCheckCooldown-- > 0) {
                    return;
                }
                this.sleepCheckCooldown = Config.SLEEP_CHECK_INTERVAL.get();
                this.tryGoHomeToSleep();
            }
            case GO_HOME -> this.tickGoHome(night);
            case FIND_BED -> this.tickFindBed(level, night);
            case SLEEPING -> this.tickSleeping(level, night);
        }
    }

    /**
     * 旧版全局夜窗判定（v0.14 起镇民改走 {@link #isNightForMe}——晨夜轴有个人偏移；
     * 本静态版保留给"与具体居民无关"的调用点/调试用）。
     * 当前时间是否在睡觉窗口内（支持跨午夜，如 22000~6000）。
     */
    public static boolean isNightTime(long dayTime) {
        int t = (int) (dayTime % 24000L);
        int start = Config.SLEEP_START_TIME.get();
        int end = Config.SLEEP_END_TIME.get();
        return start <= end ? (t >= start && t < end) : (t >= start || t < end);
    }

    /** 档案里绑定的住宅区（仅当前维度有效时返回，否则 null）。 */
    @Nullable
    public TownZone housingZone() {
        UUID housingId = this.identity.housingZoneId();
        if (housingId == null) {
            return null;
        }
        Town town = boundTown();
        if (town == null) {
            return null;
        }
        for (TownZone zone : town.zones(com.bmf.bmfstown.town.TownWandMode.HOUSING)) {
            if (zone.id().equals(housingId)) {
                return zone;
            }
        }
        return null;
    }

    /** 天黑了：有住宅就出发；没住宅（或住宅被删）安静跳过今晚。 */
    private void tryGoHomeToSleep() {
        TownZone zone = housingZone();
        if (zone == null) {
            this.sleepRetryCooldown = Config.SLEEP_RETRY_TICKS.get();
            return;
        }
        this.sleepTravelZone = zone;
        this.targetBed = null;
        if (zone.contains(this.blockPosition())) {
            // 人已经在住宅区：直接挑床
            this.sleepState = SleepState.FIND_BED;
            this.sleepTravelTicks = 0;
            return;
        }
        this.sleepState = SleepState.GO_HOME;
        this.sleepTravelTicks = 0;
        // 目标=可站立格而非几何中心（中心可能落在床/栅栏/墙里，2026-11-19）；
        // 优先居民所在 Y 层
        BlockPos c = standableOrCenter(
                (net.minecraft.server.level.ServerLevel) this.level(),
                zoneCenter(zone), zone.min().getY(), zone.max().getY(),
                this.blockPosition().getY());
        this.getNavigation().moveTo(
                c.getX() + 0.5D, c.getY(), c.getZ() + 0.5D,
                Config.SLEEP_WALK_SPEED.get());
        LOGGER.info("[BmfTown][睡眠] {} 天黑了，回家睡觉 ({})~({})",
                this.getName().getString(),
                zone.min().toShortString(), zone.max().toShortString());
    }

    /** 阶段 1：走回住宅区；到了转挑床，天亮/超时收工。 */
    private void tickGoHome(boolean night) {
        if (!night) {
            this.abortSleep();
            return;
        }
        if (++this.sleepTravelTicks > Config.SLEEP_TRAVEL_TIMEOUT_TICKS.get()) {
            LOGGER.debug("[BmfTown][睡眠] {} 走不到住宅区，放弃本轮",
                    this.getName().getString());
            this.abortSleep();
            return;
        }
        TownZone zone = housingZone();
        if (zone == null) {
            this.getNavigation().stop();
            this.abortSleep(); // 住宅被删（任务 3 会清绑定，这里是兜底）
            return;
        }
        if (!zone.equals(this.sleepTravelZone)) {
            this.getNavigation().stop();
            this.tryGoHomeToSleep();
            return;
        }
        if (zone.contains(this.blockPosition())) {
            this.sleepState = SleepState.FIND_BED;
            return;
        }
        if (this.getNavigation().isDone()) {
            // 重发也用可站立格（中心在方块里时每轮重发都是推墙，2026-11-19）；
            // 优先居民所在 Y 层——别让目标飞上 6 格高的台面走不上去
            BlockPos c = standableOrCenter(
                    (net.minecraft.server.level.ServerLevel) this.level(),
                    zoneCenter(zone), zone.min().getY(), zone.max().getY(),
                    this.blockPosition().getY());
            this.getNavigation().moveTo(
                    c.getX() + 0.5D, c.getY(), c.getZ() + 0.5D,
                    Config.SLEEP_WALK_SPEED.get());
        }
    }

    /** 阶段 2：挑最近的空床并走过去；没有空床就放弃本轮。 */
    private void tickFindBed(net.minecraft.server.level.ServerLevel level, boolean night) {
        if (!night) {
            this.abortSleep();
            return;
        }
        if (++this.sleepTravelTicks > Config.SLEEP_TRAVEL_TIMEOUT_TICKS.get()) {
            LOGGER.debug("[BmfTown][睡眠] {} 挑床超时，放弃本轮",
                    this.getName().getString());
            this.abortSleep();
            return;
        }
        TownZone zone = housingZone();
        if (zone == null) {
            this.getNavigation().stop();
            this.abortSleep();
            return;
        }

        if (!zone.equals(this.sleepTravelZone)) {
            this.getNavigation().stop();
            this.tryGoHomeToSleep();
            return;
        }
        if (this.targetBed == null) {
            // 缓存的是本住宅床位坐标，不是上轮「有空/被占」的判断。
            long now = level.getGameTime();
            if (!zone.equals(this.cachedBedsZone) || now >= this.bedCacheUntil) {
                this.cachedBeds.clear();
                this.cachedBeds.addAll(com.bmf.bmfstown.town.HousingZones.bedsIn(level, zone));
                this.cachedBedsZone = zone;
                this.bedCacheUntil = now + Config.SLEEP_BED_CACHE_TICKS.get();
            }
            double distance = Double.POSITIVE_INFINITY;
            for (BlockPos bed : this.cachedBeds) {
                double candidate = bed.distSqr(this.blockPosition());
                if (candidate < distance && level.hasChunkAt(bed)
                        && level.getBlockState(bed).is(net.minecraft.tags.BlockTags.BEDS)
                        && !com.bmf.bmfstown.town.HousingZones.isBedOccupied(level, bed)) {
                    this.targetBed = bed;
                    distance = candidate;
                }
            }
            if (this.targetBed == null) {
                LOGGER.debug("[BmfTown][睡眠] {} 的住宅区没有空床，稍后重试",
                        this.getName().getString());
                this.abortSleep();
                return;
            }
            BlockPos bed = this.targetBed;
            this.getNavigation().moveTo(
                    bed.getX() + 0.5D, bed.getY(), bed.getZ() + 0.5D,
                    Config.SLEEP_WALK_SPEED.get());
            LOGGER.debug("[BmfTown][睡眠] {} 锁定床位 {}",
                    this.getName().getString(), bed.toShortString());
            return;
        }

        // 已锁定床：够近就躺；走丢了再推一把（推不动靠超时兜底）
        BlockPos bed = this.targetBed;
        if (bed.closerThan(this.blockPosition(), 2.0D)) {
            this.lieDown(level);
            return;
        }
        if (this.getNavigation().isDone()) {
            this.getNavigation().moveTo(
                    bed.getX() + 0.5D, bed.getY(), bed.getZ() + 0.5D,
                    Config.SLEEP_WALK_SPEED.get());
        }
    }

    /** 躺下：走原版 {@code startSleeping}，占用旗标/睡姿/渲染全部由原版接管。 */
    private void lieDown(net.minecraft.server.level.ServerLevel level) {
        BlockPos bed = this.targetBed;
        if (bed == null) {
            this.abortSleep();
            return;
        }
        if (!level.getBlockState(bed).is(net.minecraft.tags.BlockTags.BEDS)
                || com.bmf.bmfstown.town.HousingZones.isBedOccupied(level, bed)) {
            // 床刚被拆/刚被占：让出这一轮（缓存还没过期时下一轮会重新挑）
            this.targetBed = null;
            this.bedCacheUntil = 0; // 下次尝试重扫，入住与占用仍由原版判定
            this.abortSleep();
            return;
        }
        this.startSleeping(bed);
        if (this.getPose() == net.minecraft.world.entity.Pose.SLEEPING) {
            this.sleepState = SleepState.SLEEPING;
            this.getNavigation().stop();
            // 住址登记（v0.8.1）：建材/颜色的每日结算是"以 homePos 为中心
            // 扫 9×5×9"，而 homePos 此前没有任何赋值点（永远是 null，
            // 结算直接跳过）——建材/颜色喜好因此从未生效过。现在躺下
            // 即登记住址；换床也会在下次躺下时自动更新。
            if (!bed.equals(this.identity.homePos())) {
                this.identity.setHomePos(bed);
                this.syncClient();
            }
            // 睡眠结算登记（v0.8.1）：记录"今晚睡过了"，防止每日结算扣"没睡好"
            this.status.noteSlept(this, level);
            LOGGER.debug("[BmfTown][睡眠] {} 上床睡觉 {}",
                    this.getName().getString(), bed.toShortString());
        } else {
            LOGGER.debug("[BmfTown][睡眠] {} 躺下失败（床被占？），放弃本轮",
                    this.getName().getString());
            this.targetBed = null;
            this.abortSleep();
        }
    }

    /** 睡着后的每 tick：天亮起床、床被拆重找、被玩家叫醒则同步状态。 */
    private void tickSleeping(net.minecraft.server.level.ServerLevel level, boolean night) {
        // 玩家右键我们睡的床 → 原版 BedBlock 直接 wakeUp()（睡姿被清）。
        // 我们没有钩子能收到通知，只能靠"睡姿还在不在"反推——
        // 这也是为什么这里必须每 tick 查而不是节流。
        if (this.getSleepingPos().isEmpty()
                || this.getPose() != net.minecraft.world.entity.Pose.SLEEPING) {
            this.sleepState = SleepState.AWAKE;
            this.targetBed = null;
            this.sleepTravelTicks = 0;
            LOGGER.debug("[BmfTown][睡眠] {} 被叫醒了", this.getName().getString());
            return;
        }
        if (!night) {
            this.wakeFromBed(true);
            return;
        }
        TownZone assigned=housingZone();
        if(assigned==null || this.targetBed==null || !assigned.contains(this.targetBed)
                || (this.sleepTravelZone!=null && !assigned.equals(this.sleepTravelZone))) {
            this.wakeFromBed(false);
            return;
        }
        // 床被拆了：爬起来重新找（今晚还有别的床就换一张）
        BlockPos bed = this.targetBed;
        if (bed == null || !level.getBlockState(bed).is(net.minecraft.tags.BlockTags.BEDS)) {
            this.stopSleeping();
            this.sleepState = SleepState.FIND_BED;
            this.targetBed = null;
            this.sleepTravelTicks = 0;
            this.bedCacheUntil = 0;
            LOGGER.debug("[BmfTown][睡眠] {} 的床没了，起来重新找",
                    this.getName().getString());
            return;
        }
        // 睡着就不动：漫步/受击位移都会推导航，每 tick 压住
        this.getNavigation().stop();
    }

    /** 放弃本轮睡觉：回 AWAKE，等 SLEEP_RETRY_TICKS 后再试。 */
    boolean isShelterHazardEscaping() {
        return this.hazardEscape != null && this.hazardEscape.active()
                || swimToBank != null && swimToBank.active() || litChargeEscape != null && litChargeEscape.active();
    }

    boolean maySleepInShelter(TownZone refuge) {
        if (!(this.level() instanceof ServerLevel level) || !this.isNightForMe(level)) return false;
        var home = this.housingZone();
        return home != null && home.inside(refuge.min(), refuge.max());
    }

    void beginShelterDuty(TownZone refuge) {
        if (this.getVehicle() instanceof SeatEntity) this.stopRiding();
        if (this.isSleeping() && this.getSleepingPos().stream().noneMatch(refuge::contains)) {
            this.wakeFromBed(false);
        } else if (!this.isSleeping() && this.sleepState != SleepState.AWAKE && !maySleepInShelter(refuge)) {
            this.abortSleep();
        }
        this.cancelForaging();
    }

    private void abortSleep() {
        this.sleepState = SleepState.AWAKE;
        this.targetBed = null;
        this.sleepTravelTicks = 0;
        this.sleepRetryCooldown = Config.SLEEP_RETRY_TICKS.get();
        this.sleepTravelZone = null;
    }

    /** 起床：清睡姿（原版会一并清床的 OCCUPIED 旗标）与状态。 */
    private void wakeFromBed(boolean natural) {
        this.stopSleeping();
        this.sleepState = SleepState.AWAKE;
        this.targetBed = null;
        this.sleepTravelTicks = 0;
        if (!natural) {
            // 被吵醒（被打/被玩家从床上赶下来）：5 秒内不再自动上床，
            // 否则玩家刚把人赶下去转头就看见他躺回去了
            this.sleepKickCooldown = 100;
        }
        LOGGER.debug("[BmfTown][睡眠] {} {}醒来了",
                this.getName().getString(), natural ? "天亮，" : "被吵");
    }

    /**
     * 玩家右键睡着的床时由 {@link SleepWakeHandler} 调用：立刻起床。
     * 走"被吵"路径，带 5 秒冷静期。
     */
    public void kickFromBed() {
        if (this.sleepState == SleepState.SLEEPING) {
            this.wakeFromBed(false);
        }
    }

    /**
     * 受限漫步：有城镇归属时，随机目标永远落在城镇长方体内。
     *
     * <h2>为什么继承原版漫步而不是重写一个 Goal</h2>
     * {@code WaterAvoidingRandomStrollGoal} 的整套调度（间隔、冷却、
     * 水面规避、寻路失败放弃）都是现成的，我们只想换"目标点怎么挑"——
     * 那正是 {@code getPosition()} 这一个钩子的职责。继承 + 覆写一个方法，
     * 比复制一份 Goal 改三行要少背一倍的维护负担。
     *
     * <h2>目标点怎么挑</h2>
     * 在城镇外框内（缩进 1 格，避免贴墙卡住）随机取 x/z，
     * y 沿用当前高度并夹回外框范围。不找"能站住的地面"：
     * 寻路器自己会处理"目标在楼上/楼下/够不着"——够不着就放弃，
     * 下一轮漫步再挑一个，自然收敛到能走到的位置。
     *
     * <h2>只约束服务端</h2>
     * Goal 两端都会跑，但客户端没有 SavedData（查不到城镇），
     * 所以客户端永远走 super 的原版逻辑。位置同步由服务端权威，
     * 客户端少算一遍目标点没有任何可见差异。
     */
    /**
     * 面板被查看时面向玩家站定（原版村民同款）。
     *
     * <p><b>为什么占 MOVE+LOOK 旗标</b>：Goal 选择器的规则是"高优先级
     * （数字小）先挑旗标"——本 Goal 优先级 1，它活着期间漫步(5)、
     * 近战(3)、跟随/站岗(4)全拿不到移动控制权，镇民就会站住不动、
     * 转头看着查看他的人。面板一关（或 8 格超距自动关）本 Goal 立即
     * 失效，AI 原样恢复。
     */
    class FaceInteractingPlayerGoal extends Goal {

        FaceInteractingPlayerGoal() {
            this.setFlags(java.util.EnumSet.of(Goal.Flag.MOVE, Goal.Flag.LOOK));
        }

        @Override
        public boolean canUse() {
            return isInteractionValid();
        }

        @Override
        public boolean canContinueToUse() {
            return isInteractionValid();
        }

        @Override
        public void tick() {
            var player = interactingPlayer;
            if (player == null) {
                return;
            }
            Resident.this.getNavigation().stop();
            Resident.this.getLookControl().setLookAt(player, 30.0F, 30.0F);
        }
    }

    static class TownBoundedStrollGoal extends WaterAvoidingRandomStrollGoal {

        /** 运行标志（Goal 基类不暴露运行状态，自持）。 */
        private boolean strolling;
        private long strollStarted;
        private double strollStartX, strollStartZ;
        private com.bmf.bmfstown.town.BuildingPerception.Observation buildingTarget;
        private java.util.UUID observationTown;
        private java.util.UUID lastObservedPlace;
        private long lastObservedAt;
        private boolean observedBuilding;

        TownBoundedStrollGoal(Resident mob, double speedModifier) {
            super(mob, speedModifier);
        }

        @Override
        public void start() {
            this.strolling = true;
            this.strollStarted = this.mob.level().getGameTime();
            this.strollStartX = this.mob.getX();
            this.strollStartZ = this.mob.getZ();
            this.observedBuilding = false;
            if (this.buildingTarget == null && this.mob instanceof Resident rider) rider.mountGoal.beginStroll();
            super.start();
        }

        @Override
        public void stop() {
            this.strolling = false;
            this.releaseBuildingTarget();
            super.stop();
            if (this.mob instanceof Resident rider) rider.mountGoal.endStroll();
        }

        private void releaseBuildingTarget() {
            if (this.buildingTarget != null && this.mob.level() instanceof ServerLevel level) {
                com.bmf.bmfstown.town.BuildingPerception.get(level).finish(
                        this.observationTown, this.mob.getUUID(), this.buildingTarget);
                this.buildingTarget = null;
                this.observationTown = null;
            }
        }

        @Override
        public boolean canUse() {
            // 睡着了不溜达：漫步一开跑就会把躺好的镇民拽下床
            if (this.mob instanceof Resident resident) {
                if (resident.isSleepRoutineActive() || resident.isForaging() || WarriorDuty.active(resident) || resident.getLeisureGoal().hasQueuedLeisure()) {
                    return false;
                }
                // 城外回城期间不溜达：漫步会跟回城路径抢导航（2026-11-19 #91b）
                if (resident.localDutyBlocked()) {
                    return false;
                }
                // 工作中（跟随/站岗）不溜达——巡逻和跟着玩家就是他的"漫步"
                if (resident.getWorkMode() != WorkMode.NONE && !(resident.getWorkMode() == WorkMode.GUARD_POST && !WarriorDuty.active(resident))) {
                    return false;
                }
            }
            return super.canUse();
        }

        @Override
        public boolean canContinueToUse() {
            return (!(this.mob instanceof Resident resident) || (!resident.isSleepRoutineActive() && !resident.isForaging() && !WarriorDuty.active(resident) && !resident.getLeisureGoal().hasQueuedLeisure()))
                    && super.canContinueToUse();
        }

        @Override
        public void tick() {
            super.tick();
            if (this.mob instanceof Resident walker && walker.level() instanceof ServerLevel server && !walker.getNavigation().isDone())
                walker.getLeisureGoal().observeStrollMotion(server, this.strollStarted, this.strollStartX, this.strollStartZ);
            if (this.buildingTarget == null || this.observedBuilding
                    || !(this.mob instanceof Resident resident)
                    || !(resident.level() instanceof ServerLevel level)
                    || this.mob.distanceToSqr(Vec3.atBottomCenterOf(this.buildingTarget.stand())) > 2.25) {
                return;
            }
            var town = resident.townInCurrentDimension(this.observationTown);
            var perception = com.bmf.bmfstown.town.BuildingPerception.get(level);
            if (town != null && perception.observed(level, town, this.buildingTarget, resident.getEyePosition())) {
                var feature = this.buildingTarget.feature();
                resident.getLookControl().setLookAt(feature.getX() + 0.5, feature.getY() + 0.5, feature.getZ() + 0.5);
                if (LifeGestures.tryObserve(resident, feature) != 0) {
                    com.bmf.bmfstown.town.BuildingAttention.onObserved(level, resident, this.buildingTarget);
                }
                this.observedBuilding = true;
                this.lastObservedAt = level.getGameTime();
                this.lastObservedPlace = this.buildingTarget.place();
            }
        }

        @Override
        @Nullable
        protected Vec3 getPosition() {
            this.releaseBuildingTarget();
            if (this.mob instanceof Resident resident) {
                Town town = resident.townInCurrentDimension(resident.activityTownId());
                if (town != null) {
                    if (resident.level() instanceof ServerLevel level
                            && town.id().equals(resident.getIdentity().townId())) {
                        long elapsed = level.getGameTime() - this.lastObservedAt;
                        var recent = elapsed >= 0 && elapsed < 1200 ? this.lastObservedPlace : null;
                        this.buildingTarget = com.bmf.bmfstown.town.BuildingPerception.get(level).choose(
                                level, town, resident.blockPosition(), resident.getUUID(), recent, resident.getRandom(),
                                com.bmf.bmfstown.entity.profile.EverydayTemperament.sightseeing(resident));
                        if (this.buildingTarget != null) {
                            this.observationTown = town.id();
                            return Vec3.atBottomCenterOf(this.buildingTarget.stand());
                        }
                    }
                    return resident.randomTownPos(town);
                }
            }
            return super.getPosition();
        }
    }

    /**
     * 在城镇内随机取一个漫步目标点。
     * <p>v0.9.1 不连续选区后，城镇 = 0 号外框 + 追加区块的并集（{@link Town#contains}）；
     * 漫步目标池必须与判定口径一致——按各块 XZ 面积加权选块（等价于在并集上
     * 均匀撒点），否则镇民溜进追加区块后总被下一次漫步拽回主区（用户 2026-11-14 实测）。
     * x/z 缩进 1 格（贴边的格子容易卡在墙上），y 沿用当前高度并夹回所选块的范围。
     */
    @Nullable
    Vec3 randomTownPos(Town town) {
        RandomSource random = this.getRandom();

        // 面积加权选块：0 号外框 + 追加区块同池抽签（roll 在总面积上均匀取）
        BlockPos min = town.min();
        BlockPos max = town.max();
        long mainArea = (long) (max.getX() - min.getX())
                * (max.getZ() - min.getZ());
        long total = mainArea;
        for (TownZone block : town.townBlocks()) {
            total += (long) (block.max().getX() - block.min().getX())
                    * (block.max().getZ() - block.min().getZ());
        }
        double roll = random.nextDouble() * Math.max(1, total);
        TownZone picked = null;
        if (roll >= mainArea) {
            roll -= mainArea;
            for (TownZone block : town.townBlocks()) {
                roll -= (long) (block.max().getX() - block.min().getX())
                        * (block.max().getZ() - block.min().getZ());
                if (roll < 0) {
                    picked = block;
                    break;
                }
            }
        }
        if (picked != null) {
            min = picked.min();
            max = picked.max();
        }

        int spanX = Math.max(1, max.getX() - min.getX() - 3);
        int spanZ = Math.max(1, max.getZ() - min.getZ() - 3);
        // 缩进 2 格（2026-11-19 实测"城边转圈"）：缩进 1 的目标贴边，居民
        // 走到位后步高 1.0 的动量常把他带出城框 1 格→城检拉回→漫步又出去
        // ——来回振荡。窄块（宽 <5）退回缩进 1，别让目标池塌掉。
        int inset = Math.min(2, Math.max(1,
                (Math.min(max.getX() - min.getX(), max.getZ() - min.getZ()) - 1) / 2));
        int x = Mth.clamp(min.getX() + inset + random.nextInt(spanX),
                min.getX(), max.getX());
        int z = Mth.clamp(min.getZ() + inset + random.nextInt(spanZ),
                min.getZ(), max.getZ());
        int y = Mth.clamp(this.blockPosition().getY(),
                min.getY(), max.getY());
        BlockPos target = new BlockPos(x, y, z);
        return !this.level().hasChunkAt(target) || NavOps.hazardousColumn(this.level(), target) ? null : Vec3.atBottomCenterOf(target);
    }

    // ==========================================================
    //  perk 主动技能（大师节点：坚盾 / 追猎）
    // ==========================================================

    /** 主动 perk 冷却（tick）。瞬态不落档：重启归零无伤大雅。 */
    private int bulwarkCooldown;
    private int huntCooldown;
    private int tauntCooldown;

    /** 主动 perk 共用冷却（tick）。默认 30 秒，可配置（perk.activeCooldownSeconds）。 */
    private static int activePerkCooldown() {
        return Config.PERK_ACTIVE_COOLDOWN_SECONDS.get() * 20;
    }

    /** 坚盾持续时间（tick）。 */
    private static int bulwarkDuration() {
        return Config.PERK_BULWARK_DURATION_SECONDS.get() * 20;
    }

    /** 追猎持续时间（tick）。 */
    private static int huntDuration() {
        return Config.PERK_HUNT_DURATION_SECONDS.get() * 20;
    }

    /** 嘲讽持续时间（tick）。 */
    private static int tauntDuration() {
        return Config.PERK_TAUNT_DURATION_SECONDS.get() * 20;
    }

    /**
     * 主动 perk 每 tick 推进：冷却倒数 + 战斗中自动施放。
     *
     * <p><b>为什么自动施放而不是让玩家按钮</b>：镇民不是玩家操作的单位，
     * "战斗中、冷却好了就放"是最符合"居民自己会打仗"幻想的行为，
     * 也省一整套玩家指令 UI。冷却好了但没在战斗时憋着不放（用户定义：
     * 没索敌的时候不用）。
     */
    private void tickActivePerks() {
        if (this.bulwarkCooldown > 0) {
            this.bulwarkCooldown--;
        }
        if (this.huntCooldown > 0) {
            this.huntCooldown--;
        }
        if (this.tauntCooldown > 0) {
            this.tauntCooldown--;
        }
        if (this.getTarget() == null) {
            return; // 没索敌：主动 perk 一律不用
        }

        // ---- 坚盾：友军（镇民含自己 + 玩家）抗性提升 I，默认 15 秒 ----
        if (hasPerk(com.bmf.bmfstown.entity.profile.Perks.NODE_MASTER, "bulwark")
                && this.bulwarkCooldown <= 0) {
            this.bulwarkCooldown = activePerkCooldown();
            double bulwarkRadius = Config.PERK_BULWARK_RADIUS.get();
            int duration = bulwarkDuration();
            var allyBox = this.getBoundingBox().inflate(bulwarkRadius);
            int count = 0;
            for (Resident ally : this.level().getEntitiesOfClass(Resident.class, allyBox)) {
                ally.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                        net.minecraft.world.effect.MobEffects.DAMAGE_RESISTANCE,
                        duration, 0));
                count++;
            }
            // 玩家也是友军：带队作战时镇民的坚盾罩得住身边所有玩家
            for (net.minecraft.world.entity.player.Player ally : this.level()
                    .getEntitiesOfClass(net.minecraft.world.entity.player.Player.class, allyBox)) {
                ally.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                        net.minecraft.world.effect.MobEffects.DAMAGE_RESISTANCE,
                        duration, 0));
                count++;
            }
            if (count > 0) {
                this.playSound(com.bmf.bmfstown.ModSounds.BULWARK_HIT.get(), 1.0F, 1.0F);
                LOGGER.debug("[BmfTown][perk] {} 施放坚盾：{} 名友军（镇民+玩家）获得抗性提升 I（{} 秒）",
                        this.getName().getString(), count, Config.PERK_BULWARK_DURATION_SECONDS.get());
            }
        }

        // ---- 追猎：敌对生物发光标记（默认半径 20 格、20 秒） ----
        if (hasPerk(com.bmf.bmfstown.entity.profile.Perks.NODE_MASTER, "hunt")
                && this.huntCooldown <= 0) {
            this.huntCooldown = activePerkCooldown();
            int count = 0;
            int duration = huntDuration();
            for (net.minecraft.world.entity.monster.Monster enemy : this.level()
                    .getEntitiesOfClass(net.minecraft.world.entity.monster.Monster.class,
                            this.getBoundingBox().inflate(Config.PERK_HUNT_RADIUS.get()))) {
                enemy.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                        net.minecraft.world.effect.MobEffects.GLOWING, duration, 0));
                count++;
            }
            if (count > 0) {
                this.playSound(com.bmf.bmfstown.ModSounds.HUNT_CLANG.get(), 1.0F, 1.2F);
                LOGGER.debug("[BmfTown][perk] {} 施放追猎：{} 个敌人被标记发光（{} 秒）",
                        this.getName().getString(), count, Config.PERK_HUNT_DURATION_SECONDS.get());
            }
        }

        // ---- 嘲讽：敌对生物强制攻击自己（传奇防御分支） ----
        if (hasPerk(com.bmf.bmfstown.entity.profile.Perks.NODE_LEGENDARY, "taunt")
                && this.tauntCooldown <= 0) {
            int count = 0;
            for (net.minecraft.world.entity.monster.Monster enemy : this.level()
                    .getEntitiesOfClass(net.minecraft.world.entity.monster.Monster.class,
                            this.getBoundingBox().inflate(Config.PERK_TAUNT_RADIUS.get()))) {
                if (com.bmf.bmfstown.entity.TauntManager.taunt(enemy, this, tauntDuration())) {
                    count++;
                }
            }
            if (count > 0) {
                this.tauntCooldown = activePerkCooldown();
                this.playSound(com.bmf.bmfstown.ModSounds.TAUNT_IMPACT.get(), 1.2F, 0.9F);
                LOGGER.debug("[BmfTown][perk] {} 施放嘲讽：{} 个敌人被强制攻击自己（{} 秒）",
                        this.getName().getString(), count, Config.PERK_TAUNT_DURATION_SECONDS.get());
            }
        }
    }

    /**
     * 进食状态机。每 tick 服务端跑一次。
     *
     * <h2>状态</h2>
     * <pre>
     *   [空闲] ──饿、冷却完、有得吃──▶ [对调] ──开始咀嚼──▶ [进食中]
     *     ▲                                                    │
     *     │                                            32 tick 嚼完
     *     │                                                    ▼
     *     └──────────────── [空闲] ◀── 余量归位+主手清空 ◀── [结算]
     *                          ▲                            │
     *                          └──还饿且这一堆还有──┐         │
     *                                               └─────────┘
     * </pre>
     *
     * <p>一次"对调"覆盖一整堆食物：剑进背包那一格，整堆食物上主手，
     * 一直吃到这堆没了（或吃饱了）才把剑换回来。中途被打断也一定换回来。
     *
     * <p>"吃饱之后还要不要再开一堆"由冷却驱动：收尾后 {@code eatCooldown}
     * 开始倒数，数完如果还饿，就自然再走一遍。
     */
    private void tickEating() {
        diningMeal.duringBite(this);
        if(this.eatingSlot<0 && diningMeal.returnVessel(this,!isShelterHazardEscaping() && !WarriorDuty.mobilized(this) && !this.isSleeping() && (shelterGoal==null||!shelterGoal.restrictsRoutine()))) return;
        if (this.eatCooldown > 0) {
            this.eatCooldown--;
        }

        if (this.eatingSlot >= 0) {
            // ---- 有一口正在进行中的对调 ----
            if (this.isUsingItem()) {
                // A bite is actually in progress; planning or carrying a meal never signals eating.
                com.bmf.bmfstown.leisure.LeisureIcon.EAT.signal(this);
                // 交给原版推进（音效、粒子、举臂动画、32 tick 计时）
                this.awaitingSettle = 0;
                return;
            }

            // 使用状态没了。要区分两种情况，但它们在这个时点上**看起来一样**：
            //   a) 刚嚼完 —— completeUsingItem 已经/即将被调用
            //   b) 被打断 —— completeUsingItem 永远不会来
            //
            // 原版 tick 链里 completeUsingItem 与 customServerAiStep 的先后
            // 不是我们能控制的（不同版本、不同映射都可能不同），所以不能
            // 靠"这一 tick 有没有结算过"来判断。给它一个短窗口：
            // 等几 tick，如果 completeUsingItem 来了，finishBite 会把
            // eatingSlot 置回 -1，我们下次就进不到这里；
            // 等满窗口还没来，那就是真被打断。
            if (this.awaitingSettle < SETTLE_GRACE_TICKS) {
                this.awaitingSettle++;
                return;
            }
            this.abortBite();
            return;
        }

        // ---- 空闲 ----
        this.awaitingSettle = 0;
        if (this.eatCooldown > 0) {
            return;
        }
        // 双保险：万一还有 use-item 状态残留（别的来源把主手换成了可食物品），
        // 绝不在这个当口再开一堆，否则会和那次使用重叠成"同时吃两个"。
        if (this.isUsingItem()) {
            return;
        }
        if ((diningMeal.active() || status.hungerMissing()>0) && diningMeal.handle(this,(getHealth()>=getMaxHealth() && status.hunger()>0 || !MealStock.hasUsableFood(this,true)) && !identity.isForeignVisitor() && sleepState==SleepState.AWAKE
                && getWorkMode()!=WorkMode.FOLLOW && getBookkeeperFindTarget()==null && !WarriorDuty.mobilized(this)
                && !isShelterHazardEscaping() && (shelterGoal==null||!shelterGoal.restrictsRoutine())
                && forageState==ForageState.NONE && !leisureGoal.isPerformingTavernSong())) return;
        this.startBite();
    }

    /**
     * 原版"物品使用完成"的唯一回调。**吃这一口的结算入口。**
     *
     * <h2>为什么必须挂在这里</h2>
     * {@code completeUsingItem()} 是原版唯一一个"这一口真的嚼完了"的信号。
     *
     * <p>之前的实现靠"主手物品空了没有"来判断，但原版
     * {@code Item.finishUsingItem} 里加饱食度那段有 {@code instanceof Player}
     * 的门槛，非玩家实体什么都不做——主手那份食物吃完后原样还在，
     * 于是每轮都判定"没吃完"，立刻重开动画，变成无限循环。
     * 这就是"看起来一直在吃、但什么都不消耗"的直接原因。
     *
     * <h2>⚠ super 里面已经吃掉了这一口</h2>
     * {@code super.completeUsingItem()} 内部会调
     * {@code ItemStack.finishUsingItem(...)}，那里面就有 {@code shrink(1)}
     * ——所以<b>消耗必须完全交给 super</b>，{@link #finishBite(ItemStack)} 里
     * 绝不能再调一次 {@code eat()}，否则一个曲奇掉两个（已踩过）。
     * 容器返还（蘑菇煲剩碗、药水剩瓶）也由 super 处理好了。
     *
     * <p>但 super 涨饥饿那段有 {@code instanceof Player} 门槛，对镇民不生效，
     * 所以饥饿得我们在 {@link #finishBite(ItemStack)} 里按 nutrition 补上。
     */
    @Override
    protected void completeUsingItem() {
        completedBite = ItemStack.EMPTY;
        super.completeUsingItem(); // Finish event supplies a pre-consumption snapshot even on the last item.
        ItemStack eaten=completedBite;
        completedBite=ItemStack.EMPTY;
        if (!eaten.isEmpty() && eatingSlot>=0) finishBite(eaten);
    }

    // LivingEntity consumes the food and applies its effects; only Player implements
    // FoodProperties.usingConvertsTo. Honor the very same component for a resident.
    @Override
    public ItemStack eat(net.minecraft.world.level.Level level,ItemStack stack, FoodProperties props) {
        ItemStack left=super.eat(level,stack,props);
        if(level.isClientSide()) return left;
        var container=props.usingConvertsTo();
        if(container.isEmpty()) return left;
        ItemStack vessel=container.get().copy();
        if(left.isEmpty()) return vessel;
        returnMealContainer(vessel);
        return left;
    }

    private void returnMealContainer(ItemStack vessel) {
        ItemStack overflow=this.inventory.addItem(vessel);
        if(!overflow.isEmpty()) spawnAtLocation(overflow);
    }

    private ItemStack completedBite = ItemStack.EMPTY;
    /** Called only by NeoForge's completed-use (not release/cancel) event on the server. */
    public void observeFoodUseFinished(ItemStack original) {
        if (eatingSlot>=0 && getUsedItemHand()==InteractionHand.MAIN_HAND && HungerSystem.isMeal(original,this)) {
            completedBite=original.copyWithCount(1);
        }
    }

    /**
     * 开始一堆：把背包里一整堆食物与主手物品**对调**，然后进入进食状态。
     *
     * <h2>对调是字面意义上的对调</h2>
     * <pre>
     *   对调前：主手 = 钻石剑        背包第 N 格 = 曲奇 ×32
     *   对调后：主手 = 曲奇 ×32      背包第 N 格 = 钻石剑
     * </pre>
     * 两边的数据都在实体身上真实移动，剑<b>真的在背包里</b>，
     * 玩家打开面板就能看到它。不存在任何"看不见的暂存处"。
     *
     * <h2>为什么是整堆而不是只拿 1 个</h2>
     * 之前是"从堆里抽 1 个放手上"，结果：
     * <ul>
     *   <li>主手只有 1 个，剩下的还在背包，两处分别计数，容易对不上；</li>
     *   <li>剑被存进一个普通字段，玩家看不到，感觉像"被系统吞了"。</li>
     * </ul>
     * 整堆对调之后，"主手上还剩几个"就等于"还能吃几口"，
     * 一个数字说明一切；吃完主手自然空。
     *
     * <h2>四步要么全做完，要么回滚</h2>
     * 任何一步失败（比如 {@code startUsingItem} 没生效）都会立刻
     * {@link #rollbackBite()}，把对调撤销回去。不存在"做了一半"的状态。
     */
    private void startBite() {
        // "回血优先"：血没满且饥饿够不到回血线时，溢出也吃（浪费换回血）。
        // 否则饥饿 16 拿着牛排(8)会因为"吃了溢出"永远不开口，卡死在回血线下。
        boolean allowWaste = this.wantsMedicalEat();
        int slot = diningMeal.seated()?diningMeal.mealSlot(this):HungerSystem.findFoodSlot(this.inventory, this, allowWaste);
        if (slot < 0) {
            return;
        }
        ItemStack food = this.inventory.getItem(slot);
        if (food.isEmpty()) {
            return;
        }

        // 食物属性必须在**这一刻**取出来并记住。
        //
        // 为什么不能等吃完再取：
        //   setItemSlot 存的是同一个对象引用，startUsingItem 内部
        //   useItem 也是同一个引用。等 completeUsingItem 跑完，
        //   原版已经把那个对象消耗成"空气"，get(DataComponents.FOOD)
        //   只会返回 null —— 这正是"每一口都被判定为没有食物属性、
        //   无限重复吃、饥饿不涨"的根因。
        FoodProperties foodProps = food.getFoodProperties(this);
        if (foodProps == null) {
            // findFoodSlot 已经过滤过，走到这里说明背包在两次读取之间被改了
            return;
        }
        int nutrition = foodProps.nutrition();

        // ---- 对调：整堆食物 ↔ 主手物品 ----
        //
        // 这里必须用 copy() 而不能传引用：
        //   inventory.setItem 和 setItemSlot 内部都会持有传入的对象，
        //   如果两边传同一个对象，之后任何一方 shrink/grow 都会
        //   莫名其妙地改到另一边 —— 那是极难排查的数据串台。
        //   所以每一处写入都显式 copy()，让两个位置各自持有独立对象。
        ItemStack handBefore = this.getItemBySlot(EquipmentSlot.MAINHAND);

        // 1. 主手物品放进食物原来的槽位（剑 → 背包第 slot 格）
        this.inventory.setItem(slot,
                handBefore.isEmpty() ? ItemStack.EMPTY : handBefore.copy());

        // 2. 整堆食物上主手（背包第 slot 格 → 主手）
        ItemStack foodAll = food.copy();
        this.eatingFood = foodAll;
        this.eatingNutrition = nutrition;
        this.eatingSlot = slot;
        this.awaitingSettle = 0;
        this.setItemSlot(EquipmentSlot.MAINHAND, foodAll);

        // 3. 进入 use-item 状态
        this.startUsingItem(InteractionHand.MAIN_HAND);
        if (!this.isUsingItem()) {
            // 没能进入：立刻回滚，绝不留下半截状态
            LOGGER.warn("[BmfTown] {} 无法进入进食状态，已回滚",
                    this.getName().getString());
            this.rollbackBite();
            return;
        }

        LOGGER.debug("[BmfTown] {} 开始吃，槽 {} 的 {}×{} 与主手 {} 对调，营养 {}",
                this.getName().getString(), slot,
                foodAll.getHoverName().getString(), foodAll.getCount(),
                handBefore.isEmpty() ? "空手" : handBefore.getHoverName().getString(),
                nutrition);
    }

    /**
     * 吃完这一口：消耗、涨饥饿，然后决定"这一堆继续"还是"收工"。
     *
     * <p>由 {@link #completeUsingItem()} 调用，即"这一口真的嚼完了"。
     *
     * <h2>为什么营养值不在这里读</h2>
     * {@code completeUsingItem} 被调用时，原版已经把主手那份食物消耗掉了
     * （{@code Item.finishUsingItem} 里 {@code itemstack.shrink(1)}，
     * 而那个栈和 {@link #eatingFood} 是<b>同一个对象</b>）。
     * 此时 {@code eatingFood} 已经是空气，{@code get(DataComponents.FOOD)}
     * 返回 {@code null}——所以营养值必须在 {@link #startBite()} 就存进
     * {@link #eatingNutrition}。
     *
     * <p>之前正是因为在这里才读，导致每一口都判定"没有食物属性"→ 回滚 →
     * 下一口再吃 → 再回滚，形成"一直吃不停、饥饿不涨、但曲奇确实在减少"。
     *
     * <h2>为什么可以不收尾就继续吃</h2>
     * 整堆食物就在主手上，界面上那一格放的是剑。这一口吃完时，
     * 食物和剑都还在各自的位置上——<b>对调状态依然成立</b>。
     * 所以"同一堆继续吃"只要再 {@code startUsingItem} 一次，
     * 完全不用碰背包。只有这堆吃完/吃饱/被打断才需要 {@link #settleBite()}
     * 把主手清空、余量归位。
     *
     * <h2>"继续吃"的判据必须和挑食物时一致</h2>
     * {@link HungerSystem#findFoodSlot} 挑食物用的是
     * {@code canEatWithoutWaste(nutrition)}（吃了不溢出）。这里续吃
     * 也必须过同一道门槛，否则就会"吃到溢出还接着吃"——
     * 那是"吃饱了还多吃一口"的成因。
     *
     * <h2>消耗只归 super 一处管</h2>
     * 本方法<b>不</b>调用 {@code eat()}。见 {@link #completeUsingItem()} 的说明：
     * {@code super.completeUsingItem()} 里已经 {@code shrink(1)} 了，
     * 这里再吃一次就会"一个曲奇掉两个"。
     */
    private void finishBite(ItemStack consumed) {
        int beforeHunger = this.status.hunger();

        // 1. 用 startBite 存好的营养值，不从（已被消耗的）栈上读
        int nutrition = this.eatingNutrition;
        if (nutrition < 0) {
            LOGGER.warn("[BmfTown] {} 这一口没有记下营养值，取消这一口",
                    this.getName().getString());
            this.rollbackBite();
            return;
        }

        // 2. 消耗已经由 super.completeUsingItem() 做过了，这里**不能再吃一次**。
        //
        //    这是"吃一个曲奇掉两个"的根因：
        //      completeUsingItem() 第一行 super.completeUsingItem() 内部
        //      调用了 ItemStack.finishUsingItem，里面就是 shrink(1)。
        //      而我们从外面又调了一次 eat(level, eatingFood) →
        //      同一个栈被减了两次，饥饿却只加一次。
        //
        //    现在的分工：
        //      · 消耗 + 容器返还（碗/瓶的剩余物）→ 交给原版 super
        //      · 涨饥饿                          → 我们自己按 nutrition 加
        //    因为原版那段加饱食度有 instanceof Player 门槛，
        //    非玩家实体它什么都不做，所以饥饿必须我们自己补。
        //
        //    只做回读：以主手当前实际内容为准（super 已经把它改成剩余物）。
        this.eatingFood = this.getItemBySlot(EquipmentSlot.MAINHAND);

        // 3. 涨饱食度。nutrition 与玩家吃同一份食物得到的完全一致。
        FoodProperties eaten=consumed.getFoodProperties(this);
        if(eaten!=null) this.status.nutrition().eat(eaten);
        // HoneyBottleItem returns its final bottle itself; the stacked-use case returns a
        // separate bottle to Players only. Only compensate that exact remaining-honey case.
        if(consumed.is(net.minecraft.world.item.Items.HONEY_BOTTLE)
                && this.eatingFood.is(net.minecraft.world.item.Items.HONEY_BOTTLE)
                && eaten!=null && eaten.usingConvertsTo().isEmpty())
            returnMealContainer(new ItemStack(net.minecraft.world.item.Items.GLASS_BOTTLE));
        if (this.level() instanceof ServerLevel server) {
            diningMeal.finished(this,server,consumed);
            this.status.noteFed(this, server);
            com.bmf.bmfstown.leisure.LifeStories.ate(server, this, consumed);
            this.notePreferenceFood(FoodPreferenceIndex.get(server).consumed(consumed), consumed);
        }
        this.syncClient();

        LOGGER.debug("[BmfTown] {} 吃掉一口（+{}），饥饿 {} → {}，主手还剩 {}",
                this.getName().getString(), nutrition,
                beforeHunger, this.status.hunger(),
                this.eatingFood.isEmpty() ? 0 : this.eatingFood.getCount());

        // 4. 决定"这一堆继续吃"还是"收工"
        //
        //    判据必须和 HungerSystem.findFoodSlot 的那道门槛**完全一致**：
        //    下一口吃了不会溢出（hunger + nutrition <= MAX）。
        //
        //    之前这里写的是 hunger < MAX_HUNGER，比上面宽一格。
        //    后果是"吃到溢出"：例如饥饿 19、营养 2 的曲奇，
        //    这一口已经是 21 → 被夹回 20，可 19 < 20 判为 stillHungry，
        //    于是同一堆继续来一口 → 又夹回 20。玩家看到的就是
        //    "明明吃饱了还在吃"，而且背包里的食物比应有的少。
        //    现在有"下一口会不会浪费"这一条卡着，吃饱当口就停。
        int nowHunger = this.status.hunger();
        boolean stillHungry = nowHunger < Status.MAX_HUNGER;
        boolean hasMore = !this.eatingFood.isEmpty() && ItemStack.isSameItemSameComponents(consumed, this.eatingFood);
        // 续吃判据与挑食物一致：不浪费就吃；或者"回血优先"（血没满且
        // 够不到回血线时，溢出也吃——见 startBite 的 wantsMedicalEat）
        boolean nextBiteWanted = stillHungry && hasMore
                && (this.status.canEatWithoutWaste(nutrition) || this.wantsMedicalEat());

        if (nextBiteWanted) {
            // 同一堆继续：主手不动、背包不动，直接再来一口。
            this.awaitingSettle = 0;
            this.startUsingItem(InteractionHand.MAIN_HAND);
            if (this.isUsingItem()) {
                return;
            }
        }

        // 这一堆吃完了（或吃饱了）→ 余量归位、主手清空（去向交导演）。
        // 若还饿且背包里还有别的食物，冷却结束后 tickEating 会重新挑一堆。
        if (stillHungry) {
            LOGGER.debug("[BmfTown] {} 这一口会让饥饿溢出（{} + {} > {}），停下不再吃",
                    this.getName().getString(), nowHunger, nutrition,
                    Status.MAX_HUNGER);
        }
        this.settleBite();
    }

    /**
     * 被打断时调用：不消耗、不涨饥饿，但要把手上的东西还回去。
     *
     * <p>什么情况会走到这里：进食途中受伤、AI 改了主手、
     * 玩家在面板里动了那格物品。
     */
    private void abortBite() {
        LOGGER.debug("[BmfTown] {} 进食被打断", this.getName().getString());
        // 手上的食物余量退回背包，主手清空（去向交导演）
        this.rollbackBite();
    }

    /**
     * 收尾：食物余量归位原格，主手<b>清空</b>交还导演。
     *
     * <h2>为什么这是唯一的收尾实现</h2>
     * 吃完、被打断、启动失败、存档四条路径都走这里。
     *
     * <h2>手装导演重构（决策 #49）后的职责收窄</h2>
     * 旧版在这里把"原主手物品（剑）"换回主手——每个行为都自己管恢复，
     * 换手逻辑越堆越乱。重构后的规矩：<b>行为只管自己物品的去向；
     * 主手上放什么，行为无权过问。</b>所以收尾只做两件事：
     * <ol>
     *   <li>主手上剩下的（吃剩的食物/碗/瓶）写回 {@code eatingSlot} 原格
     *       ——对调时原主手物品（剑）本来就在那一格，现在食物写回去
     *       与它并成一格？不——原主手物品在对调时占的就是这一格，
     *       食物余量写回会<b>覆盖</b>它？也不会：对调是双向交换，
     *       这一口期间那格存的是剑，食物余量写回前必须先把剑挪走——
     *       剑的去向：优先回背包任意空位（addItem），满了掉地上。
     *       注意这仍是"行为管去向"：剑是在进食开始时被对调进来的，
     *       它的安置属于进食行为的收尾责任。</li>
     *   <li>主手置空。若此刻镇民有战斗目标，{@link HandDirector} 会在
     *       随后的 tick 检测到主手可装填而换上武器；没有目标就保持空手
     *       ——空手是合法默认态。</li>
     * </ol>
     *
     * <h2>为什么不用 addItem 随便塞</h2>
     * 之前用 {@code inventory.addItem(hand)} 把手上东西丢进背包任意空格，
     * 出过"剑不见了、背包里多出一堆曲奇"的事故。所以食物余量固定写回
     * <b>原来那一格</b>（覆盖前先把剑挪走），玩家打开面板就能对上账。
     */
    private void settleBite() {
        diningMeal.reset(this);
        int slot = this.eatingSlot;
        this.eatingSlot = -1;
        this.awaitingSettle = 0;
        this.stopUsingItem();

        ItemStack hand = this.getItemBySlot(EquipmentSlot.MAINHAND);

        if (slot >= 0) {
            // Install the remainder before merging the displaced stack. Otherwise a stackable
            // hand item can merge into itself in the reserved slot and be overwritten.
            ItemStack displaced = this.inventory.removeItemNoUpdate(slot);
            this.inventory.setItem(slot, hand.isEmpty() ? ItemStack.EMPTY : hand.copy());
            diningMeal.deposited(this, slot, hand);
            if (!displaced.isEmpty()) {
                ItemStack over = this.inventory.addItem(displaced);
                if (!over.isEmpty()) this.spawnAtLocation(over);
            }
        } else {
            // slot < 0 表示没建立过对调（正常流程不会发生），保守处理：
            // 手上东西塞进背包，塞不下就掉在地上
            if (!hand.isEmpty()) {
                ItemStack over = this.inventory.addItem(hand);
                if (!over.isEmpty()) {
                    this.spawnAtLocation(over);
                }
            }
        }

        // 主手清空：去向交给 HandDirector（有战斗目标会立刻换武器），
        // 没有目标就空手待命——这是导演体系下的合法默认态。
        this.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);

        this.eatingFood = ItemStack.EMPTY;
        this.eatingNutrition = -1;
        this.eatCooldown = Config.EAT_COOLDOWN.get();
    }

    /**
     * 回滚：等同于收尾。保留这个名字作为语义标记——
     * 调用方写 {@code rollbackBite()} 时意图是"这一口不算数"，
     * 而实际的数据操作和 {@link #settleBite()} 完全一样（余量归位+主手清空）。
     */
    private void rollbackBite() {
        this.settleBite();
    }

    // ==========================================================
    //  显示与声音
    // ==========================================================

    /**
     * 是否一直显示名字。
     *
     * <p>原版村民只有被命名牌改过名才显示。镇民必须<b>永远</b>显示 ——
     * 名字是建立情感连接的第一步，玩家看不到名字就不会记住他。
     */
    @Override
    public boolean shouldShowName() {
        return true;
    }

    /** 声音：阶段 1 复用原版村民，保证不报错；以后换自定义音效只改这一处。 */
    @Override
    protected SoundEvent getAmbientSound() {
        return SoundEvents.VILLAGER_AMBIENT;
    }

    @Override
    protected SoundEvent getHurtSound(DamageSource source) {
        return SoundEvents.VILLAGER_HURT;
    }

    @Override
    protected SoundEvent getDeathSound() {
        return SoundEvents.VILLAGER_DEATH;
    }

    /** 零副作用检查原版无敌刻的伤害门槛；取消、局部格挡、护甲仍由真实 hurt 决定。 */
    boolean canBearSelflessHit(DamageSource source, float incoming) {
        return this.invulnerableTime <= 10 || source.is(net.minecraft.tags.DamageTypeTags.BYPASSES_COOLDOWN)
                || incoming > this.lastHurt;
    }

    /** 仅当前 hurt 调用的完整格挡反馈；不写入或改变原版伤害结算。 */
    @Nullable
    private DamageContainer fullyBlockedFeedback;

    // Scoped to one actual hurt call, including reentrant damage from other mods.
    @Nullable
    private DamageContainer shownVisualBlock;
    // Identity of this invocation's intact, grounded and fully blocking shield.
    private DamageContainer bracedBlock;
    private boolean inVanillaShieldContact;
    @Nullable private Runnable pendingShieldContact;
    private boolean hurtShieldBroken;
    private boolean hurtShieldDisabled;

    /** Only consulted at the two vanilla defender-impulse call sites, never at generic knockback. */
    public boolean bracedAgainstHurtImpulse(DamageSource source) {
        return onGround() && bracedBlock != null && !damageContainers.isEmpty() && bracedBlock == damageContainers.peek()
                && bracedBlock == fullyBlockedFeedback && bracedBlock.getSource() == source
                && bracedBlock.getNewDamage() <= 0F;
    }

    public boolean deferBracedShieldContact(LivingEntity attacker, Runnable original) {
        if (!inVanillaShieldContact || !onGround() || bracedBlock == null || damageContainers.isEmpty()
                || bracedBlock != damageContainers.peek() || bracedBlock.getSource().getDirectEntity() != attacker
                || pendingShieldContact != null) return false;
        pendingShieldContact = original;
        return true;
    }

    private void showCombatBlockOnce() {
        DamageContainer d = damageContainers.isEmpty() ? null : damageContainers.peek();
        if (d != null && d != shownVisualBlock && d.getBlockedDamage() > 0F
                && getUseItem().canPerformAction(ItemAbilities.SHIELD_BLOCK)) {
            shownVisualBlock = d;
            CombatSignals.block(this, d);
        }
    }

    @Override
    protected void actuallyHurt(DamageSource source, float amount) {
        DamageContainer damage = this.damageContainers.peek();
        showCombatBlockOnce();
        boolean blocked = damage.getBlockedDamage() > 0.0F;
        // Remaining damage after the shield block stage, before armor, effects and absorption.
        float remainingAfterBlock = damage.getNewDamage();
        CombatHit.Attack attack = (amount > 0.0F || blocked) ? CombatHit.attack(this, source) : null;
        CombatHit.Contact contact = attack != null && amount > 0.0F
                ? CombatHit.contact(attack, this, source) : null;
        // 原版已判定盾挡，且伤害在进入护甲/抗性/伤害吸收之前就已归零。
        // 用结算完的盾挡结果，不重新检验可能已破损或被斧禁用的盾牌。
        if (blocked && amount <= 0.0F) {
            this.fullyBlockedFeedback = damage;
        }
        float healthBefore = getHealth();
        super.actuallyHurt(source, amount);
        float healthLost = healthBefore - getHealth();
        if (healthLost > 0.0F && bracedBlock == damage) bracedBlock = null;
        if (healthLost > 0.0F) HungerSystem.exhaust(this, source.getFoodExhaustion());
        if (attack != null) {
            float armorReduced = damage.getReduction(DamageContainer.Reduction.ARMOR);
            // Blow power after defense but before the remaining-health clamp. A 1 HP target hit
            // by a heavy cut loses only 1 health, yet the attack itself was not light.
            float effectiveStrength = Math.max(0.0F,
                    damage.getNewDamage() + damage.getReduction(DamageContainer.Reduction.ABSORPTION));
            if (!Float.isFinite(effectiveStrength)) effectiveStrength = 0.0F;
            CombatHit hit = contact == null ? null : contact.resolve(healthLost, armorReduced);
            CombatHit.Guard guard = CombatOutcome.guardAfterBlock(blocked, remainingAfterBlock);
            boolean lethal = healthLost > 0.0F && (isDeadOrDying() || getHealth() <= 0.0F);
            CombatOutcome outcome = new CombatOutcome(attack.attacker(), attack.target(), attack.action(),
                    attack.weapon(), attack.type(), guard, healthLost, effectiveStrength, armorReduced,
                    damage.getBlockedDamage(), hurtShieldBroken, hurtShieldDisabled, lethal,
                    CombatHit.Special.NONE, hit);
            CombatOutcome.publish(outcome);
            if (lethal) {
                // Consumed only when death is finally accepted (not totem, not cancelled).
                pendingDismemberment = Dismemberment.eligible(outcome) ? outcome : null;
            }
            if (healthLost > 0.0F || armorReduced > 0.0F || guard != CombatHit.Guard.NONE) {
                CombatSignals.afterDamage(this, damage, outcome);
            }
        }
    }

    /** Pending lethal cutting result for this hurt invocation; cleared when death is not accepted. */
    private CombatOutcome pendingDismemberment;
    private int hurtNesting;

    /** Called only by the accepted-death completion hook, before real equipment drops. */
    void resolveDismemberment(net.minecraft.server.level.ServerLevel level, DamageSource source) {
        CombatOutcome outcome = this.pendingDismemberment;
        this.pendingDismemberment = null;
        if (outcome == null) return;
        Dismemberment.Result result = Dismemberment.roll(outcome);
        if (result != null) CombatSignals.dismemberment(this, source, result);
    }

    @Override
    protected void playHurtSound(DamageSource source) {
        // LivingEntity.hurt 即使走了 ATTACK_BLOCKED 仍会调用此方法。
        if (this.fullyBlockedFeedback == null || this.damageContainers.isEmpty()
                || this.fullyBlockedFeedback != this.damageContainers.peek()) {
            super.playHurtSound(source);
        }
    }

    @Override
    public void handleEntityEvent(byte id) {
        if (this.level().isClientSide()
                && (id == EntityEvent.ATTACK_BLOCKED || id == EntityEvent.SHIELD_DISABLED)) {
            // 非玩家的 Entity.playSound 用 null 作为本地玩家，客户端不会实际播放。
            // 只在收到服务端已判定的盾牌事件时播放原版声音；普通伤害包照常处理。
            if (!this.isSilent()) {
                boolean block = id == EntityEvent.ATTACK_BLOCKED;
                this.level().playLocalSound(this.getX(), this.getY(), this.getZ(),
                        block ? SoundEvents.SHIELD_BLOCK : SoundEvents.SHIELD_BREAK, this.getSoundSource(),
                        block ? 1.0F : 0.8F, 0.8F + this.level().random.nextFloat() * 0.4F, false);
            }
            return;
        }
        super.handleEntityEvent(id);
    }

    /**
     * 被打会醒。睡姿下受击还继续装睡很怪，而且原版玩家被打也会醒；
     * 醒来走 AWAKE 流程（夜里过一会儿还会重新尝试回床）。
     */
    @Override
    public boolean hurt(DamageSource source, float amount) {
        // 鼓手主唱：免疫溺水与窒息伤害（原版伤害类型直判）
        if (this.traitState.trait() == com.bmf.bmfstown.entity.profile.TraitType.DRUMMER
                && (source.is(net.minecraft.world.damagesource.DamageTypes.DROWN)
                || source.is(net.minecraft.world.damagesource.DamageTypes.IN_WALL))) {
            return false;
        }
        DamageContainer previousVisual = this.shownVisualBlock;
        this.shownVisualBlock = null;
        DamageContainer previousBlock = this.fullyBlockedFeedback;
        this.fullyBlockedFeedback = null;
        DamageContainer previousBrace = bracedBlock;
        boolean previousContact = inVanillaShieldContact;
        boolean previousShieldBroken = hurtShieldBroken;
        boolean previousShieldDisabled = hurtShieldDisabled;
        bracedBlock = null;
        inVanillaShieldContact = false;
        hurtShieldBroken = false;
        hurtShieldDisabled = false;
        boolean outerHurt = this.hurtNesting == 0;
        if (outerHurt) this.pendingDismemberment = null;
        this.hurtNesting++;
        boolean result;
        try {
            result = super.hurt(source, amount);
        } finally {
            this.hurtNesting--;
            // 兼顾 NeoForge 伤害监听器中发起嵌套 hurt 的情况。
            this.fullyBlockedFeedback = previousBlock;
            this.shownVisualBlock = previousVisual;
            bracedBlock = previousBrace;
            inVanillaShieldContact = previousContact;
            hurtShieldBroken = previousShieldBroken;
            hurtShieldDisabled = previousShieldDisabled;
            // Accepted death already consumed the pending result inside die(). Anything left
            // here means the hit was non-lethal, saved by a totem, or death was cancelled.
            if (outerHurt) this.pendingDismemberment = null;
        }
        if (!this.level().isClientSide && this.isAlive()
                && this.sleepState == SleepState.SLEEPING) {
            this.wakeFromBed(false);
        }
        return result;
    }

    @Override
    protected void hurtArmor(DamageSource source, float amount) {
        this.doHurtEquipment(source, amount, EquipmentSlot.FEET, EquipmentSlot.LEGS,
                EquipmentSlot.CHEST, EquipmentSlot.HEAD);
    }

    @Override
    protected void hurtHelmet(DamageSource source, float amount) {
        this.doHurtEquipment(source, amount, EquipmentSlot.HEAD);
    }

    /**
     * 沿用原版格挡和盾牌知识回调；只有站稳并保持完整盾防时略过持盾者自身的冲量。
     * 盾阵战术额外施加击退 I 等效强度。
     */
    @Override
    protected void blockUsingShield(LivingEntity attacker) {
        showCombatBlockOnce();
        DamageContainer d = damageContainers.isEmpty() ? null : damageContainers.peek();
        // Durability is settled before this callback; a broken shield is already absent.
        if (!level().isClientSide() && onGround() && !isPassenger() && d != null
                && d.getBlockedDamage() > 0F && d.getNewDamage() <= 0F
                && getUseItem().canPerformAction(ItemAbilities.SHIELD_BLOCK)) {
            DamageSource source = d.getSource();
            if (source.getDirectEntity() == attacker && source.getEntity() == attacker
                    && (source.is(net.minecraft.world.damagesource.DamageTypes.MOB_ATTACK)
                    || source.is(net.minecraft.world.damagesource.DamageTypes.MOB_ATTACK_NO_AGGRO)
                    || source.is(net.minecraft.world.damagesource.DamageTypes.PLAYER_ATTACK))) bracedBlock = d;
        }
        // Actual axe disable takes place after the vanilla contact callback. Do not predict it,
        // repeat canDisableShield(), or cancel it: hold only that single contact call on this stack.
        Runnable outerContact = pendingShieldContact;
        pendingShieldContact = null;
        try {
            inVanillaShieldContact = true;
            try {
                super.blockUsingShield(attacker);
            } finally {
                inVanillaShieldContact = false;
            }
            boolean disabled = WarriorShieldCombat.onBlock(this, attacker);
            if (disabled) {
                hurtShieldDisabled = true;
                CombatSignals.disabled(this, attacker);
            }
            if (bracedBlock == d && !getUseItem().canPerformAction(ItemAbilities.SHIELD_BLOCK)) {
                bracedBlock = null;
                if (pendingShieldContact != null) pendingShieldContact.run();
            }
        } finally {
            pendingShieldContact = outerContact;
        }
    }

    @Override
    protected void hurtCurrentlyUsedShield(float amount) {
        ItemStack shield = this.getUseItem();
        showCombatBlockOnce();
        if (amount < 3.0F || !shield.canPerformAction(ItemAbilities.SHIELD_BLOCK)) {
            return;
        }
        InteractionHand hand = this.getUsedItemHand();
        shield.hurtAndBreak(1 + Mth.floor(amount), this, getSlotForHand(hand));
        if (shield.isEmpty()) {
            hurtShieldBroken = true;
            CombatSignals.shieldBroken(this, this.damageContainers.isEmpty() ? null : this.damageContainers.peek());
            if (this.getItemInHand(hand) == shield) {
                this.setItemInHand(hand, ItemStack.EMPTY);
            }
            this.stopUsingItem();
            this.level().broadcastEntityEvent(this, EntityEvent.SHIELD_DISABLED); // 原版盾牌破裂音效
        }
    }

    /**
     * 战士盾牌知识书驱动举盾（第二批）：无书不举盾；具体策略、威胁判定
     * 与清理都交给 {@link WarriorShieldCombat}。保留本方法名是因为原版
     * 服务端 tick 顺序和既有 GameTest 都以它为入口。
     */
    private void tickCombatShield() {
        WarriorShieldCombat.tick(this);
    }

    @Override
    protected float tickHeadTurn(float yaw, float animation) {
        float result = super.tickHeadTurn(yaw, animation);
        if (!this.level().isClientSide) WarriorShieldCombat.finishFacing(this, this.shieldCombatState);
        return result;
    }

    private boolean isUsingShield() {
        return this.getUseItem().canPerformAction(ItemAbilities.SHIELD_BLOCK);
    }

    /**
     * 近战出手判定盒——决定"隔多远能打到人"。
     *
     * <h2>为什么要重写</h2>
     * 原版 {@code Mob} 的默认实现是
     * {@code target.getBoundingBox().inflate(max(0, bbWidth*2 - target.bbWidth)/2 + 0.1)}，
     * 对村民体型（宽 0.6）算下来只有 <b>约 1.2 格</b>。僵尸的移动速度不输战士、
     * 攻击冷却还更短，结果就是双方被迫贴脸互换伤害——战士既打不出先手，
     * 也享受不到"击退后拉开再打"的节奏。
     *
     * <h2>剑和斧有区别吗</h2>
     * <b>没有。</b> 原版里武器只影响伤害、攻速、横扫、附魔，
     * <b>攻击距离由实体本身决定</b>（玩家是硬编码 3 格，怪物走这个默认公式），
     * 所以"换把更长的武器"在原版逻辑里不存在。想让战士打得更远，
     * 只能从实体这边抬——这就是这个配置项存在的理由。
     *
     * <p>只对战士生效：普通镇民（无工作、非战士）保持原版贴脸手感，
     * 免得他们被怪物摸到时隔空还手显得诡异。
     */
    @Override
    public net.minecraft.world.phys.AABB getAttackBoundingBox() {
        net.minecraft.world.phys.AABB box = super.getAttackBoundingBox();
        if (!this.isWarrior()) {
            return box;
        }
        double reach = Config.attackReachOrDefault();
        // super 已经把"目标宽度差的一半 + 0.1"算进去了，这里补到 reach 的量级：
        // 用自己身体半径 + reach 作为横向扩张量，纵向按原比例轻柔放大。
        double extra = reach - this.getBbWidth() * 2.0D;
        return extra <= 0.0D ? box : box.inflate(extra * 0.5D, 0.15D, extra * 0.5D);
    }

    /**
     * 战斗伤害倍率（2026-11-21 用户拍板：战斗能力是全员共通的成长线，不挂职业）：
     * 只看格斗线（{@code SkillType.COMBAT}）的累计经验——职业只决定行为
     * （跟随/站岗/耕田），不管现在干哪行，攻击/反击的伤害倍率都按自己的
     * 格斗段位取（生疏 Lv1 默认低倍率 0.6，传奇 Lv10 = 1.5）。
     * 击杀经验 v0.14 起全民入账，与本倍率构成完整"干中学"闭环：
     * 非战士杀了怪也涨格斗经验→格斗段位涨→伤害变高，与现职无关。
     *
     * <p>倍率组成与职业效率同源（{@code EfficiencyMath.total}）：
     * 基础(格斗段位) × 强壮 perk × 心情打折（坚韧轴位移阈值） × 专注 ±5%。
     * 客户端战士工作页展示的公式与此同源；非战士职业页展示的是各自工作
     * 效率（另一维度），格斗倍率暂无面板展示（登记待补）。
     */
    public double combatEfficiency() {
        return ResidentEfficiency.combat(this);
    }

    /**
     * 是否选定了某个 perk 分支（数据层查询：{@code perks} 列表存 "节点:分支"）。
     */
    public boolean hasPerk(String node, String branch) {
        String choice = this.growth.perkChoice(Perks.ownerOf(node), node);
        return branch.equals(choice);
    }

    /**
     * 只在本次同步近战调用内有效。原版命中布尔值控制耐久与返回值；
     * 仅死亡入口授权的同一次直接近战，才能结算击杀心情。
     */
    CombatSignals.Plan meleeVisualPlan;
    CombatSignals.SwordDeck swordDeck;

    @Override
    protected void blockedByShield(LivingEntity defender) {
        // Vanilla may return false for a fully blocked hit. Do not turn a real shield contact into a miss.
        if (activeMelee != null && activeMelee.target == defender) activeMelee.blocked = true;
        super.blockedByShield(defender);
    }

    private static final class MeleeAttempt {
        CombatHit.Action action;
        boolean blocked;
        final net.minecraft.world.entity.Entity target;
        final DamageSource execution;
        boolean hit;
        boolean killed;

        MeleeAttempt(net.minecraft.world.entity.Entity target, DamageSource execution) {
            this.target = target;
            this.execution = execution;
        }
    }

    private MeleeAttempt activeMelee;
    private CombatHit.Action pendingMeleeAction;

    CombatHit.Action activeStroke(Resident target) {
        return activeMelee != null && activeMelee.target == target ? activeMelee.action : null;
    }

    private MeleeAttempt strike(net.minecraft.world.entity.Entity target, DamageSource execution) {
        MeleeAttempt previous = activeMelee;
        MeleeAttempt attempt = new MeleeAttempt(target, execution);
        attempt.action = pendingMeleeAction;
        activeMelee = attempt;
        try {
            attempt.hit = mountGoal.strike(target, () ->
                    execution == null ? super.doHurtTarget(target) : target.hurt(execution, 1000.0F));
            if(attempt.hit) HungerSystem.exhaust(this,.1F);
            return attempt;
        } finally {
            activeMelee = previous; // 反伤、第三方嵌套攻击或异常都不能污染下一击。
        }
    }

    void confirmMeleeKill(LivingEntity victim, DamageSource source) {
        MeleeAttempt attack = activeMelee;
        if (attack != null && attack.target == victim && source.getEntity() == this
                && source.getDirectEntity() == this
                && (attack.execution != null ? attack.execution == source
                        : source.is(net.minecraft.world.damagesource.DamageTypes.MOB_ATTACK))) {
            attack.killed = true;
        }
    }

    /**
     * 挥出一击（原版 {@code MeleeAttackGoal} 命中判定通过后由它调用）。
     *
     * <h2>战斗倍率怎么乘进伤害（武器无关，2026-11-21 全员共通格斗线）</h2>
     * 原版近战伤害 = {@code ATTACK_DAMAGE} 属性值，武器加成本来就是挂在
     * 这个属性上的 modifier——所以"倍率"不挑武器：出手前往属性上临时挂一个
     * <b>补正 modifier</b>（补正量 = 当前攻击力 × (倍率 − 1)，倍率 &lt; 1 时为负），
     * 原版结算读到的就是放大后的攻击力，打完立刻移除。
     * 附魔、击退、护甲减免全部走原版逻辑，我们只动入口数值。
     *
     * <h2>为什么用临时 modifier 而不是自己 hurt()</h2>
     * 自己调 {@code target.hurt()} 要复刻原版整条近战结算（附魔增伤、
     * 火焰附加、击退属性……），复刻一份就和原版漂移了。临时 modifier
     * 让原版代码自己算"放大后的伤害"，我们一行结算逻辑都不写。
     */
    @Override
    public boolean doHurtTarget(net.minecraft.world.entity.Entity target) {
        // 与近战 Goal 共用的策略门禁；Goal 已批准的出手会消费一次令牌，
        // 直接调用则按同一套书/盾/节奏判定，避免出现第二个矛盾的就绪状态。
        if (target instanceof LivingEntity livingTarget
                && WarriorShieldCombat.suppressesDirectAttack(this, livingTarget)) {
            return false;
        }
        if (this.isUsingShield()) {
            this.stopUsingItem();
        }
        var strikeKind = CombatSignals.beginStrike(this, target);
        CombatHit.Action action = CombatSignals.action(strikeKind);
        ItemStack weapon = this.getMainHandItem();
        float before = target instanceof net.minecraft.world.entity.LivingEntity living
                ? living.getHealth() : -1.0F;

        // ---- 传奇"斩杀"：概率秒杀生命值低于阈值的目标（默认 10% / 50）----
        // 走巨额 hurt 而不是 setHealth(0)：击杀归属、掉落、死亡事件全走原版正常流程。
        if (target instanceof net.minecraft.world.entity.LivingEntity living
                && living.getHealth() <= Config.PERK_EXECUTE_HEALTH_THRESHOLD.get().floatValue()
                && hasPerk(com.bmf.bmfstown.entity.profile.Perks.NODE_LEGENDARY, "execute")
                && this.getRandom().nextFloat() < Config.PERK_EXECUTE_CHANCE_PERCENT.get() / 100.0F) {
            CombatHit.Action previousAction = pendingMeleeAction;
            pendingMeleeAction = action;
            MeleeAttempt attack;
            try {
                attack = strike(living, this.damageSources().mobAttack(this));
            } finally {
                pendingMeleeAction = previousAction;
            }
            CombatSignals.attack(this, target, strikeKind, attack.hit || attack.blocked);
            if (attack.blocked && strikeKind != null) CombatSignals.rebound(this, target);
            this.playSound(com.bmf.bmfstown.ModSounds.EXECUTE_CHOP.get(), 1.2F, 1.0F);
            // 红色粒子迸发：目标胸口一圈染红粒子（用户定义的处决反馈）
            if (this.level() instanceof net.minecraft.server.level.ServerLevel serverLevel) {
                var red = new net.minecraft.core.particles.DustParticleOptions(
                        new org.joml.Vector3f(0.85F, 0.05F, 0.05F), 1.6F);
                serverLevel.sendParticles(red,
                        target.getX(), target.getY() + target.getBbHeight() * 0.6, target.getZ(),
                        30, target.getBbWidth() * 0.45, target.getBbHeight() * 0.3,
                        target.getBbWidth() * 0.45, 0.12);
            }
            LOGGER.info("[BmfTown][perk] ⚡{} 斩杀触发：目标 {} 血量 {}，击杀={}",
                    this.getName().getString(), target.getType().toShortString(),
                    String.format("%.1f", before), attack.killed);
            if (attack.hit && this.level() instanceof ServerLevel) {
                this.wearWeapon(weapon, living);
            }
            return attack.hit;
        }

        double efficiency = combatEfficiency();
        // 《五轮书》《孙子兵法》（MELEE_DAMAGE）：装备已学特殊书的近战伤害加成
        efficiency *= ResidentEfficiency.meleeBookMultiplier(this);
        var attackAttr = this.getAttribute(Attributes.ATTACK_DAMAGE);
        var modId = net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("bmfstown", "profession_efficiency");
        boolean boosted = false;
        if (attackAttr != null && Math.abs(efficiency - 1.0) > 1.0E-4) {
            double bonus = attackAttr.getValue() * (efficiency - 1.0);
            attackAttr.addTransientModifier(new net.minecraft.world.entity.ai.attributes.AttributeModifier(
                    modId, bonus, net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_VALUE));
            boosted = true;
        }
        // 勇气轴（v0.14）：胆小端攻击打折（最多 −30%，中位以上不增伤——用户定稿）
        double attackMult = ResidentEfficiency.courageMultiplier(this);
        var courageModId = net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("bmfstown", "courage_attack");
        boolean courageBoosted = false;
        if (attackAttr != null && attackMult < 1.0D - 1.0E-4) {
            double malus = attackAttr.getValue() * (attackMult - 1.0);
            attackAttr.addTransientModifier(new net.minecraft.world.entity.ai.attributes.AttributeModifier(
                    courageModId, malus, net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_VALUE));
            courageBoosted = true;
        }
        try {
            CombatHit.Action previousAction = pendingMeleeAction;
            pendingMeleeAction = action;
            MeleeAttempt attack;
            try {
                attack = strike(target, null);
            } finally {
                pendingMeleeAction = previousAction;
            }
            CombatSignals.attack(this, target, strikeKind, attack.hit || attack.blocked);
            if (attack.blocked && strikeKind != null) CombatSignals.rebound(this, target);
            boolean hit = attack.hit;
            if (target instanceof net.minecraft.world.entity.LivingEntity living) {
                // 观察期 INFO（runClient 的 log4j root=INFO，debug 不落盘看不见；
                // 倍率观察期结束后随降噪批次一起收回 debug）
                LOGGER.info("[BmfTown][战斗] {} 攻击 {}：命中={}，攻击力={}，效率={}%，结算≈{}，血量 {} → {}，主手={}",
                        this.getName().getString(), target.getType().toShortString(), hit,
                        String.format("%.1f", attackAttr == null ? 0.0 : attackAttr.getValue() / efficiency),
                        String.format("%.0f", efficiency * 100),
                        String.format("%.1f", (attackAttr == null ? 0.0 : attackAttr.getValue() / efficiency) * efficiency),
                        String.format("%.1f", before), String.format("%.1f", living.getHealth()),
                        weapon.isEmpty() ? "空手" : weapon.getItem().toString());
                if (hit && this.level() instanceof ServerLevel) {
                    this.wearWeapon(weapon, living);
                }
            }
            return hit;
        } finally {
            // 无论命中、异常都必须摘掉，否则效率会永久叠在属性上（下次再乘一次）
            if (boosted && attackAttr != null) {
                attackAttr.removeModifier(modId);
            }
            if (courageBoosted && attackAttr != null) {
                attackAttr.removeModifier(courageModId);
            }
        }
    }

    private void wearWeapon(ItemStack weapon, LivingEntity target) {
        if (weapon.isEmpty()) {
            return;
        }
        if (weapon.getItem().hurtEnemy(weapon, target, this)) {
            weapon.getItem().postHurtEnemy(weapon, target, this);
        }
        if (weapon.isEmpty() && this.getMainHandItem() == weapon) {
            this.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        }
    }
}
