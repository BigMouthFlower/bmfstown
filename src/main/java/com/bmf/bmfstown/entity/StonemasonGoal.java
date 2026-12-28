package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.entity.profile.ResidentEfficiency;

import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.Perks;
import com.bmf.bmfstown.material.MasonMaterials;
import com.bmf.bmfstown.material.MasonRecycling;
import com.bmf.bmfstown.material.SalvageRecipes;
import com.bmf.bmfstown.town.Town;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.Logger;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * 石匠的工作 Goal（v0.17，2026-11-25 用户立项）。
 *
 * <h2>这个职业干什么</h2>
 * 上班时间扫遍镇上<b>登记过的容器</b>，把里面的旧建材拆成三种通货
 * （石材 / 木材 / 碎沙），再存回容器。玩家拆了房子把砖头锯末丢进箱子，
 * 石匠慢慢把它们化成能用的料，玩家再用切石机把这些料做成新建材。
 *
 * <h2>工作方块 = 切石机（v0.17 修正，2026-11-25 用户实测指出）</h2>
 * 首版没有岗位、直接对着箱子开锤，用户实测："他离得非常远，他也能进行分解"。
 * 这是设计漏洞——没有工作方块＝没有"必须在某个地方干活"的约束，
 * 石匠可以站在原地把全镇的箱子隔空拆完，既不真实也不符合"镇民要上班"的设定。
 * <b>现在石匠走切石机岗位</b>：
 * <ul>
 *   <li>切石机登记进 {@code WorkshopRegister.stations}（与工作台同一个池子）；</li>
 *   <li>石匠开工先认领一台空闲切石机（{@link WorkshopClaims} 一机一人）；</li>
 *   <li>取料 → <b>走回切石机</b> → 在切石机旁锤 → 存料，全程绑定岗位；</li>
 *   <li>岗位被拆 / 认领不到 → 不干活（落回闲暇池），不会隔空拆箱子。</li>
 * </ul>
 * 为什么切石机而不是工作台：石匠产出的是"待切的料"，切石机是他的生产工具，
 * 也让玩家一眼看出"这台机器归他"。工作台留给工人/烟火商（{@code isCraftingTable} 判定不变）。
 *
 * <h2>核心规则：必须凑批，绝不吞货</h2>
 * 台阶这类物品的原版产出是 2（1 料 → 2 台阶），所以兑换率是
 * <b>2 个台阶 = 1 份料</b>。如果允许拆单个台阶而不给料，就是吞货；
 * 如果给它算半份，就要引入小数账。所以规则是：
 * <b>数量凑不够一批（{@link SalvageRecipes#batchOf}）就跳过，等玩家补货</b>。
 * 手上余数永远留在容器里，不动。
 *
 * <h2>效率曲线（与工人同源）</h2>
 * {@code 效率 = 熟练度段位 × 心情(坚韧轴位移阈值) × 专注段}，
 * 再乘特殊书 {@code CRAFT_SPEED} 加成——三项都与 {@link WorkerGoal#craftTicks}
 * 完全同源（用户 2026-11-25 问"效率受不受等级影响"：受，且是同一根曲线）。
 *
 * <h2>骨架复用（硬规矩）</h2>
 * 容器访问/选址/开盖表演/收尾理货/缺料播报全部走 {@link JobKit} 与
 * {@link NavOps}，作息窗口/摸鱼/效率轴照抄 {@link WorkerGoal} 的口径
 * ——新职业禁止手搓（architecture.md 决策 #68）。
 */
public class StonemasonGoal extends Goal {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 与容器/切石机交互的距离（格）。 */
    private static final double OPEN_RANGE = 3.0D;

    /** 待机重试间隔（tick）。 */
    private static final int IDLE_RETRY_TICKS = 100;

    /** 开/关盖动画停留时长（tick）。 */
    private static final int LID_TICKS = 10;

    private enum Phase {
        /** 去认领的切石机旁（新阶段：没有岗位不干活）。 */
        GO_POST,
        SCAN,
        FETCH_GO,
        FETCH_TAKE,
        /** 取到料后<b>走回切石机</b>再开工。 */
        WORK_GO,
        WORK,
        STORE_GO,
        STORE_PUT
    }

    private final Resident resident;
    private final WorkstationApproach workstation = new WorkstationApproach();

    private void clearReason() {
        WorkReasons.clear(this.resident);
    }

    private void reasonPath(Component station) {
        WorkReasons.set(this.resident, WorkReasons.reason("path", station));
    }

    private void reasonStation(Component station) {
        WorkReasons.set(this.resident, WorkReasons.reason("station", station));
    }

    private static Component label(String key) {
        return Component.translatable("work.bmfstown.label." + key);
    }

    private static Component perkName(String branch, String talent) {
        String key = com.bmf.bmfstown.entity.profile.Perks.HOMOGENIZATION.equals(talent)
                || com.bmf.bmfstown.entity.profile.Perks.BATCH_PROCESSING.equals(talent)
                ? "gui.bmfstown.resident.perk.msbname.0."
                        + (com.bmf.bmfstown.entity.profile.Perks.BATCH_PROCESSING.equals(talent) ? "1" : "0")
                : switch (branch == null ? "" : branch) {
                    case "metallurgy" -> "gui.bmfstown.resident.perk.msbname.1.0";
                    case "crystallography" -> "gui.bmfstown.resident.perk.msbname.1.1";
                    default -> "gui.bmfstown.resident.perk.msbname.1.2";
                };
        return Component.translatable(key);
    }

    // ---- 岗位上下文 ----
    private BlockPos postPos;
    private UUID townId;

    // ---- 运行态 ----
    private BlockPos fetchTarget;
    private BlockPos storeTarget;
    private Phase phase = Phase.SCAN;
    private int lidTimer;
    private int retryCooldown;
    private long nextScanAt;

    /** 计划不拥有物品。只有箱子实际扣减的 ItemStack 才加入 held。 */
    private MasonSalvagePlanner.Plan plan;
    private int pickupIndex;
    private int roundIndex;
    private boolean testPlanned;

    private record Cargo(BlockPos source, ItemStack stack) {}
    private final List<Cargo> held = new ArrayList<>();
    private final List<ItemStack> pending = new ArrayList<>();
    private UUID cargoTown;
    private boolean recoverOnLoad;
    /** 缺料待工标记：容器里没有可拆的东西 → 落回闲暇池闲逛，补货自动复工。 */
    private boolean shortageIdle;
    private boolean running;

    public StonemasonGoal(Resident resident) {
        this.resident = resident;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    /** 面板状态显示用：当前阶段序号。 */
    public int phaseOrdinal() {
        return this.phase.ordinal();
    }

    /** 面板状态显示用：Goal 是否在执行。 */
    public boolean isRunningGoal() {
        return this.running;
    }

    /** 面板状态显示用：是否已认领切石机岗位。 */
    public boolean hasClaim() {
        return this.postPos != null;
    }

    /**
     * 只读状态快照（<b>仅供 GameTest 观测</b>，游戏逻辑不得依赖）。
     *
     * <p>为什么必须暴露这个：坑 65 那个刷物品 bug 发生在
     * "已扫描、还没走到箱子" 的窗口里——旧版此时 {@code workingHeld} 已被
     * 提前赋值，{@code stop()} 就会把还在箱子里的料再存一份。测试要精确地
     * 在这个窗口里打断他，就必须能看见"有没有落账"，而这个状态是私有的。
     *
     * @param phase      当前阶段序号（对应 {@code wphase.*} 语言键）
     * @param heldCount  <b>已真正从容器扣减</b>的原料数量（0 = 没端着任何料）
     * @param planned    是否已选中候选物品但还没取（FETCH_GO 窗口）
     * @param pendingOut 已产出但还没入库的通货堆数
     */
    public record TestSnapshot(int phase, int heldCount, boolean planned, int pendingOut) {
    }

    /** 只读状态快照（仅 GameTest 用，见 {@link TestSnapshot}）。 */
    public TestSnapshot testSnapshot() {
        return new TestSnapshot(this.phase.ordinal(),
                this.held.stream().mapToInt(cargo -> cargo.stack().getCount()).sum(),
                this.plan != null || this.testPlanned, this.pending.size());
    }

    /** 仅 GameTest：用真实取货路径摆出在手状态。 */
    public int testTakeIntoHandForTest(Container chest, Item item, int count, BlockPos fromPos) {
        var rule = MasonRecycling.ruleOf(new ItemStack(item));
        if (rule == null || count < rule.batch()) {
            return 0;
        }
        var reserved = MasonSalvagePlanner.ordinary(chest, fromPos, rule, false);
        if (reserved == null || !take(chest, reserved.pickups().getFirst())) {
            return 0;
        }
        this.cargoTown = this.resident.getIdentity().townId();
        return this.held.stream().mapToInt(cargo -> cargo.stack().getCount()).sum();
    }

    public void testPlanOnlyForTest(Item item) {
        this.testPlanned = true;
    }

    /**
     * 仅 GameTest：摆一批"已拆出、还没入库"的通货（模拟 {@code tickWork}
     * 结算完但 {@code STORE_PUT} 还没执行即被打断）。
     */
    public void testAddPendingForTest(ItemStack out) {
        this.cargoTown = this.resident.getIdentity().townId();
        this.pending.add(out);
    }

    // ==========================================================
    //  Goal 生命周期
    // ==========================================================

    @Override
    public boolean canUse() {
        if (this.resident.localDutyBlocked()) {
            return false; // 城外回城期间挂起（#91b）
        }
        if (this.resident.getProfession() != ProfessionType.STONEMASON
                || this.resident.isSleeping() || this.resident.isForaging()) {
            this.clearReason();
            return false;
        }
        ServerLevel level = serverLevel();
        if (level == null || !inWorkHours(level)) {
            this.clearReason();
            return false;
        }
        if (!com.bmf.bmfstown.calendar.TownCalendar.get(level).isWorkday(level)) {
            this.clearReason();
            return false; // 周末不上班
        }
        // 城镇里没有登记容器 / 没有切石机：连扫描都省了（节流）
        Town town = this.resident.boundTown();
        if (town == null) {
            return false;
        }
        if (town.workshop().containers.isEmpty()) {
            WorkReasons.set(this.resident, WorkReasons.reason("storage"));
            this.nextScanAt = this.resident.tickCount + 60;
            return false;
        }
        if (town.workshop().stations.isEmpty()) {
            this.reasonStation(label("stonecutter"));
            this.nextScanAt = this.resident.tickCount + 60;
            return false;
        }
        if (this.resident.tickCount < this.nextScanAt) {
            return false;
        }
        if (!claimPost(level)) {
            this.nextScanAt = this.resident.tickCount + 60;
            return false;
        }
        this.plan = hasCargo() ? null : MasonSalvagePlanner.plan(level, this.resident, town, this.postPos);
        if (!hasCargo() && this.plan == null) {
            WorkReasons.set(this.resident,
                    MasonSalvagePlanner.blockage(level, this.resident, town));
            this.shortageIdle = true;
            this.nextScanAt = this.resident.tickCount + 60;
            releaseClaim();
            return false;
        }
        if (!hasCargo() && WorkBreaks.defer(this.resident, level, Math.max(100, Config.SALVAGE_TICKS_PER_BATCH.get()))) {
            this.plan = null;
            releaseClaim();
            this.clearReason(); // 摸鱼休息不是失败
            return false;
        }
        this.shortageIdle = false;
        this.clearReason();
        return true;
    }

    @Override
    public boolean canContinueToUse() {
        if (this.resident.localDutyBlocked()) {
            return false;
        }
        ServerLevel level = serverLevel();
        if (level == null || this.resident.isSleeping() || this.resident.isForaging()
                || !inWorkHours(level)) {
            if (level != null && (this.resident.isSleeping() || this.resident.isForaging()
                    || !inWorkHours(level))) {
                this.clearReason();
            }
            return false;
        }
        if (this.resident.getProfession() != ProfessionType.STONEMASON) {
            this.clearReason();
            return false;
        }
        if (this.shortageIdle) {
            return false;
        }
        // 岗位被拆 / 城镇没了 → 停止（stop 释放认领，下轮重新找台）
        return townAlive(level) && (this.postPos == null || isStonecutter(level, this.postPos));
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void start() {
        this.running = true;
        this.retryCooldown = 0;
        this.clearReason();
        this.phase = Phase.GO_POST;
        this.fetchTarget = null;
        this.storeTarget = null;
        this.lidTimer = 0;
        this.pickupIndex = 0;
        this.roundIndex = 0;
        if (!this.held.isEmpty()) {
            returnHeldInput(serverLevel());
        }
        LOGGER.debug("[BmfTown][石匠] {} 开工（岗位 {}）",
                this.resident.getName().getString(),
                this.postPos == null ? "无" : this.postPos.toShortString());
    }

    @Override
    public void stop() {
        this.workstation.reset();
        this.running = false;
        ServerLevel level = serverLevel();
        if (level != null && this.lidTimer > 0) {
            BlockPos open = this.fetchTarget != null ? this.fetchTarget : this.storeTarget;
            if (open != null && level.hasChunkAt(open)) {
                this.resident.containerFx(level, open, false);
            }
        }
        this.lidTimer = 0;
        returnHeldInput(level);
        returnPendingCargo(level);
        Town town = level == null ? null : this.resident.boundTown();
        if (town != null) {
            JobKit.giveBack(level, this.resident, MasonSalvagePlanner.loadedContainers(level, town),
                    StonemasonGoal::isCargo);
        }
        releaseClaim();
        clearPlan();
        this.storeTarget = null;
        this.cargoTown = null;
        this.testPlanned = false;
        this.phase = Phase.SCAN;
        this.retryCooldown = IDLE_RETRY_TICKS;
        WorkIcon.MASONRY.workshop(this.resident, false);
    }

    @Override
    public void tick() {
        if (this.retryCooldown > 0) {
            this.retryCooldown--;
            return;
        }
        ServerLevel level = serverLevel();
        if (level == null) {
            return;
        }
        // 认领心跳：持有者持续刷新时间戳，失踪 30 秒后别的镇民可接管
        if (this.postPos != null) {
            WorkshopClaims.put(this.postPos.asLong(), this.resident.getUUID());
        }
        switch (this.phase) {
            case GO_POST -> tickGoPost(level);
            case SCAN -> tickScan(level);
            case FETCH_GO -> tickFetchGo(level);
            case FETCH_TAKE -> tickFetchTake(level);
            case WORK_GO -> tickWorkGo(level);
            case WORK -> tickWork(level);
            case STORE_GO -> tickStoreGo(level);
            case STORE_PUT -> tickStorePut(level);
        }
        WorkIcon.MASONRY.workshop(this.resident, this.retryCooldown == 0 && this.phase == Phase.WORK
                && workstation.operating());
    }

    // ==========================================================
    //  阶段
    // ==========================================================

    /** 走到认领的切石机旁：到岗后才开始扫描容器。 */
    private void tickGoPost(ServerLevel level) {
        if (this.postPos == null || !isStonecutter(level, this.postPos)) {
            // 岗位没了：重新认领
            if (!claimPost(level)) {
                this.retryCooldown = IDLE_RETRY_TICKS;
                return;
            }
        }
        switch (this.workstation.work(this.resident, this.postPos,
                OPEN_RANGE, Config.STROLL_SPEED.get())) {
            case STUCK -> {
                // 到不了这台：拉黑并换一台
                this.reasonPath(label("stonecutter"));
                NavOps.blocked(this.resident, this.postPos);
                releaseClaim();
                this.retryCooldown = IDLE_RETRY_TICKS;
            }
            case MOVING -> {
            }
            case ARRIVED -> {
                this.clearReason();
                this.phase = Phase.SCAN;
            }
        }
    }

    private void tickScan(ServerLevel level) {
        if (hasCargo()) {
            this.phase = Phase.STORE_GO;
            return;
        }
        Town town = this.resident.boundTown();
        if (town == null || this.postPos == null) {
            this.phase = Phase.GO_POST;
            return;
        }
        if (this.plan == null) {
            this.plan = MasonSalvagePlanner.plan(level, this.resident, town, this.postPos);
        }
        if (this.plan == null) {
            WorkReasons.set(this.resident, MasonSalvagePlanner.blockage(level, this.resident, town));
            this.shortageIdle = true;
            this.nextScanAt = this.resident.tickCount + 60;
            return;
        }
        this.clearReason();
        beginPickup();
    }

    private void beginPickup() {
        this.fetchTarget = this.plan.pickups().get(this.pickupIndex).pos();
        this.lidTimer = 0;
        this.phase = Phase.FETCH_GO;
    }

    private void tickFetchGo(ServerLevel level) {
        if (!planAllowed(level) || pickupContainer(level) == null) {
            if (pickupContainer(level) == null) {
                WorkReasons.set(this.resident, WorkReasons.reason("storage"));
            }
            abandon(level);
            return;
        }
        switch (this.workstation.approach(this.resident, this.fetchTarget,
                OPEN_RANGE, Config.STROLL_SPEED.get())) {
            case STUCK -> {
                this.reasonPath(label("chest"));
                NavOps.blocked(this.resident, this.fetchTarget);
                abandon(level);
            }
            case MOVING -> {}
            case ARRIVED -> {
                this.phase = Phase.FETCH_TAKE;
                this.lidTimer = 0;
            }
        }
    }

    private void tickFetchTake(ServerLevel level) {
        Container chest = pickupContainer(level);
        if (chest == null || !planAllowed(level)) {
            abandon(level);
            return;
        }
        if (!NavOps.canInteract(this.resident, this.fetchTarget, OPEN_RANGE)) {
            this.resident.containerFx(level, this.fetchTarget, false);
            this.lidTimer = 0;
            this.phase = Phase.FETCH_GO;
            return;
        }
        if (this.lidTimer == 0) {
            this.resident.containerFx(level, this.fetchTarget, true);
            this.lidTimer = LID_TICKS;
            return;
        }
        if (--this.lidTimer > 0) {
            return;
        }
        if (!MasonMaterials.inspectContainer(level, this.resident, this.fetchTarget, chest)) {
            this.lidTimer = 1;
            return;
        }
        this.resident.containerFx(level, this.fetchTarget, false);
        if (this.plan.rounds().isEmpty()) {
            clearPlan();
            this.phase = Phase.SCAN;
            return;
        }
        if (!take(chest, this.plan.pickups().get(this.pickupIndex))) {
            ItemStack expected = this.plan.pickups().get(this.pickupIndex).picks().isEmpty()
                    ? ItemStack.EMPTY
                    : this.plan.pickups().get(this.pickupIndex).picks().getFirst().stack();
            WorkReasons.set(this.resident, WorkReasons.reason("missing",
                    expected.isEmpty() ? label("salvage_material") : expected.getHoverName()));
            abandon(level);
            return;
        }
        if (++this.pickupIndex < this.plan.pickups().size()) {
            beginPickup();
        } else {
            this.fetchTarget = null;
            this.phase = Phase.WORK_GO;
        }
    }

    @Nullable
    private Container pickupContainer(ServerLevel level) {
        Town town = this.resident.boundTown();
        return town != null && this.fetchTarget != null && level.hasChunkAt(this.fetchTarget)
                && town.contains(this.fetchTarget) && town.workshop().containers.contains(this.fetchTarget.asLong())
                ? JobKit.containerAt(level, this.fetchTarget) : null;
    }

    boolean take(Container chest, MasonSalvagePlanner.Pickup pickup) {
        for (var pick : pickup.picks()) {
            if (pick.slot() >= chest.getContainerSize()) {
                return false;
            }
            ItemStack actual = chest.getItem(pick.slot());
            if (!ItemStack.isSameItemSameComponents(actual, pick.stack())
                    || actual.getCount() < pick.stack().getCount()) {
                return false;
            }
        }
        for (var pick : pickup.picks()) {
            ItemStack removed = chest.removeItem(pick.slot(), pick.stack().getCount());
            if (!removed.isEmpty()) {
                this.cargoTown = this.resident.getIdentity().townId();
                this.held.add(new Cargo(pickup.pos(), removed));
            }
            if (removed.getCount() != pick.stack().getCount()
                    || !ItemStack.isSameItemSameComponents(removed, pick.stack())) {
                return false;
            }
        }
        chest.setChanged();
        return true;
    }

    private boolean planAllowed(ServerLevel level) {
        if (this.plan == null || !Objects.equals(this.townId, this.resident.getIdentity().townId())
                || this.resident.getIdentity().profession() != ProfessionType.STONEMASON) {
            return false;
        }
        if (this.plan.perk() != null
                && !this.resident.hasPerk(Perks.NODE_SM_ADEPT, this.plan.perk())) {
            WorkReasons.set(this.resident, WorkReasons.reason("perk",
                    perkName(null, this.plan.perk())));
            return false;
        }
        if (this.plan.rule() != null && !MasonRecycling.canUse(level, this.resident, this.plan.rule())) {
            String key = MasonSalvagePlanner.missingSpecialtyPerk(this.resident, this.plan.rule());
            if (key != null) {
                WorkReasons.set(this.resident, WorkReasons.reason("perk", Component.translatable(key)));
            }
            return false;
        }
        return true;
    }

    private void abandon(ServerLevel level) {
        if (this.lidTimer > 0 && this.fetchTarget != null && level.hasChunkAt(this.fetchTarget)) {
            this.resident.containerFx(level, this.fetchTarget, false);
            this.lidTimer = 0;
        }
        returnHeldInput(level);
        clearPlan();
        this.phase = Phase.SCAN;
        this.retryCooldown = 20;
    }

    private void clearPlan() {
        this.plan = null;
        this.pickupIndex = 0;
        this.roundIndex = 0;
        this.fetchTarget = null;
    }

    /** 走回岗位（切石机）；岗位丢了就重新认领，认不到就换一台。 */
    private void tickWorkGo(ServerLevel level) {
        if (!planAllowed(level) || this.held.isEmpty()) {
            if (this.plan == null && this.held.isEmpty()) {
                this.phase = Phase.GO_POST;
            } else {
                abandon(level);
            }
            return;
        }
        if (this.postPos == null || !isStonecutter(level, this.postPos)) {
            releaseClaim();
            if (!claimPost(level)) {
                // 一手料没处放：退回容器（绝不吞货），本轮放弃
                abandon(level);
                this.retryCooldown = IDLE_RETRY_TICKS;
                return;
            }
            return;
        }
        switch (this.workstation.work(this.resident, this.postPos,
                OPEN_RANGE, Config.STROLL_SPEED.get())) {
            case STUCK -> {
                // 走不回岗位：把这批料退回箱子，避免揣着料卡死
                this.reasonPath(label("stonecutter"));
                abandon(level);
                NavOps.blocked(this.resident, this.postPos);
                releaseClaim();
                this.retryCooldown = IDLE_RETRY_TICKS;
            }
            case MOVING -> {
            }
            case ARRIVED -> {
                this.workTicksLeft = salvageTicks(); // 到岗才开始计工时
                this.phase = Phase.WORK;
            }
        }
    }

    private void tickWork(ServerLevel level) {
        if (!planAllowed(level) || this.held.isEmpty()) {
            abandon(level);
            return;
        }
        NavOps.Nav atBench = this.workstation.work(this.resident, this.postPos, OPEN_RANGE, Config.STROLL_SPEED.get());
        if (atBench != NavOps.Nav.ARRIVED) {
            if (atBench == NavOps.Nav.STUCK) {
                this.reasonPath(label("stonecutter"));
                abandon(level);
                releaseClaim();
                this.retryCooldown = IDLE_RETRY_TICKS;
            }
            return;
        }
        com.bmf.bmfstown.leisure.SharedPresence.worked(this.resident, this.postPos);
        if (--this.workTicksLeft > 0) {
            this.resident.getNavigation().stop();
            this.resident.getLookControl().setLookAt(
                    this.postPos.getX() + 0.5, this.postPos.getY() + 0.5, this.postPos.getZ() + 0.5);
            return;
        }
        var round = this.plan.rounds().get(this.roundIndex);
        if (this.held.stream().mapToInt(cargo -> cargo.stack().getCount()).sum() < round.inputCount()) {
            abandon(level);
            return;
        }
        int remaining = round.inputCount();
        while (remaining > 0) {
            ItemStack stack = this.held.getFirst().stack();
            int consumed = Math.min(remaining, stack.getCount());
            stack.shrink(consumed);
            remaining -= consumed;
            if (stack.isEmpty()) {
                this.held.removeFirst();
            }
        }
        for (int left = round.count(); left > 0;) {
            ItemStack stack = round.carved().isEmpty() ? new ItemStack(round.output(), left) : round.carved().copyWithCount(left);
            if (!round.carved().isEmpty()) com.bmf.bmfstown.sculpture.SculptureCraft.signCompletion(stack, this.resident.getUUID());
            stack.limitSize(stack.getMaxStackSize());
            this.pending.add(stack);
            left -= stack.getCount();
        }
        com.bmf.bmfstown.book.KnowledgeWork.completed(this.resident,com.bmf.bmfstown.entity.profile.ProfessionType.STONEMASON);
        this.resident.addSkillXp(ProfessionType.STONEMASON.mainSkill(), round.count() * Config.SALVAGE_XP_PER_UNIT.get());
        if (round.carved().isEmpty()) this.resident.getLedger().add(
                com.bmf.bmfstown.entity.domain.ResidentLedger.Keys.MATERIALS_SAVED, round.count());
        if (++this.roundIndex < this.plan.rounds().size()) {
            this.workTicksLeft = salvageTicks();
        } else {
            this.clearReason();
            clearPlan();
            this.phase = Phase.SCAN;
        }
    }

    /** 入库：选最近的有空位容器，把 pending 全部倒进去。 */
    private void tickStoreGo(ServerLevel level) {
        if (this.storeTarget == null) {
            Town town = this.resident.boundTown();
            if (town == null) {
                this.retryCooldown = IDLE_RETRY_TICKS;
                return;
            }
            List<BlockPos> pool = MasonSalvagePlanner.loadedContainers(level, town);
            this.storeTarget = JobKit.nearest(level, pool, null, this.resident,
                    c -> canAcceptPending(c));
            if (this.storeTarget == null) {
                // 全满：通货留在身上，待机等玩家清箱（不丢不刷）
                WorkReasons.set(this.resident, WorkReasons.reason("storage"));
                this.retryCooldown = IDLE_RETRY_TICKS;
                return;
            }
            navigateTo(this.storeTarget);
        }
        switch (this.workstation.approach(this.resident, this.storeTarget,
                OPEN_RANGE, Config.STROLL_SPEED.get())) {
            case STUCK -> {
                this.reasonPath(label("chest"));
                this.storeTarget = null;
                this.retryCooldown = IDLE_RETRY_TICKS;
            }
            case MOVING -> {
            }
            case ARRIVED -> {
                this.phase = Phase.STORE_PUT;
                this.lidTimer = 0;
            }
        }
    }

    private void tickStorePut(ServerLevel level) {
        if (this.storeTarget == null) {
            this.phase = Phase.SCAN;
            return;
        }
        if (!NavOps.canInteract(this.resident, this.storeTarget, OPEN_RANGE)) {
            this.resident.containerFx(level, this.storeTarget, false);
            this.lidTimer = 0;
            this.phase = Phase.STORE_GO;
            return;
        }
        if (this.lidTimer == 0) {
            this.resident.containerFx(level, this.storeTarget, true);
            this.lidTimer = LID_TICKS;
            return;
        }
        if (--this.lidTimer > 0) {
            return;
        }
        Town town = this.resident.boundTown();
        Container chest = town != null && town.workshop().containers.contains(this.storeTarget.asLong())
                ? JobKit.containerAt(level, this.storeTarget) : null;
        this.resident.containerFx(level, this.storeTarget, false);
        if (chest == null) {
            this.storeTarget = null;
            this.phase = Phase.STORE_GO;
            return;
        }
        for (ItemStack st : this.pending) {
            JobKit.storeItem(chest, st);
            // storeItem 会消耗 stack 的数量；没进完的留身上下轮再存
        }
        chest.setChanged();
        this.pending.removeIf(ItemStack::isEmpty);
        this.storeTarget = null;
        // 存完回岗位，别越跑越远（石匠绑在切石机上）
        this.phase = this.pending.isEmpty() ? Phase.GO_POST : Phase.STORE_GO;
        if (this.pending.isEmpty()) {
            this.clearReason();
        }
    }

    // ==========================================================
    //  岗位认领
    // ==========================================================

    /**
     * 认领一台空闲切石机（最近优先）。
     *
     * <p>石匠从自己脚下开始找最近的，尽量少走路。
     * 与工人/烟火商共池（{@link WorkshopClaims}），但两者判定方块类型不同
     * （他们认工作台，石匠认切石机），实际不会互抢。
     */
    private boolean claimPost(ServerLevel level) {
        releaseClaim();
        Town town = this.resident.boundTown();
        if (town == null) {
            return false;
        }
        UUID self = this.resident.getUUID();
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        boolean anyStonecutter = false;
        boolean anyBlocked = false;
        boolean anyTaken = false;
        for (Long p : town.workshop().stations) {
            BlockPos pos = BlockPos.of(p);
            if (!town.contains(pos) || !isStonecutter(level, pos)) {
                continue; // 不是切石机（可能是工作台/已拆）：跳过
            }
            anyStonecutter = true;
            if (NavOps.blocked(this.resident, pos)) {
                anyBlocked = true;
                continue; // 寻路黑名单：放弃过的台 10 秒内不认领
            }
            if (WorkshopClaims.isTaken(p, self)) {
                anyTaken = true;
                continue;
            }
            double d = pos.distSqr(this.resident.blockPosition());
            if (d < bestDist) {
                bestDist = d;
                best = pos;
            }
        }
        if (best == null) {
            if (!anyStonecutter) {
                this.reasonStation(label("stonecutter"));
            } else if (anyTaken && !anyBlocked) {
                WorkReasons.set(this.resident, WorkReasons.reason("busy", label("stonecutter")));
            } else if (anyBlocked) {
                this.reasonPath(label("stonecutter"));
            } else if (anyTaken) {
                WorkReasons.set(this.resident, WorkReasons.reason("busy", label("stonecutter")));
            }
            return false;
        }
        WorkshopClaims.put(best.asLong(), self);
        this.postPos = best;
        this.townId = town.id();
        return true;
    }

    private void releaseClaim() {
        if (this.postPos != null) {
            WorkshopClaims.release(this.postPos.asLong(), this.resident.getUUID());
            this.postPos = null;
        }
    }

    /** 城镇是否还活着（存在且同维度）。 */
    private boolean townAlive(ServerLevel level) {
        Town town = this.resident.boundTown();
        return town != null && Objects.equals(town.id(), this.townId);
    }

    // ==========================================================
    //  工具方法
    // ==========================================================

    /** 拆解用时（tick）：与工人同口径（熟练度×心情×坚韧×专注 + 特殊书）。 */
    private int workTicksLeft = 0;

    /**
     * 拆一批的耗时：{@code 基础 / 效率}。
     *
     * <p>效率算式与 {@link WorkerGoal#craftTicks()} <b>逐项同源</b>
     * （用户 2026-11-25 问"效率受不受等级影响"）：
     * <ol>
     *   <li>熟练度段位：{@code SkillTiers.efficiencyOf}（Lv1=0.6 … Lv10=1.5）；</li>
     *   <li>心情乘区：低于坚韧轴位移后的阈值 → ×0.7；</li>
     *   <li>专注段：±5%；</li>
     *   <li>特殊书 {@code CRAFT_SPEED}（《天工开物》《考工记》）。</li>
     * </ol>
     * 效率公式与工人共用，熟练度只读取石工。
     */
    private int salvageTicks() {
        return ResidentEfficiency.timed(Config.SALVAGE_TICKS_PER_BATCH.get(), ResidentEfficiency.work(this.resident, ProfessionType.STONEMASON));
    }

    private void returnHeldInput(@Nullable ServerLevel level) {
        if (this.held.isEmpty()) {
            return;
        }
        Town town = cargoTown(level);
        for (Cargo cargo : this.held) {
            returnCargo(level, town, cargo.source(), cargo.stack());
        }
        this.held.clear();
    }

    private void returnPendingCargo(@Nullable ServerLevel level) {
        if (this.pending.isEmpty()) {
            return;
        }
        Town town = cargoTown(level);
        for (ItemStack stack : this.pending) {
            returnCargo(level, town, null, stack);
        }
        this.pending.clear();
    }

    @Nullable
    private Town cargoTown(@Nullable ServerLevel level) {
        if (level == null || this.cargoTown == null) {
            return null;
        }
        Town town = com.bmf.bmfstown.town.TownSaveData.get(level).findTown(this.cargoTown.toString());
        return town != null && town.dimension().equals(level.dimension().location().toString()) ? town : null;
    }

    private void returnCargo(@Nullable ServerLevel level, @Nullable Town town,
            @Nullable BlockPos preferred, ItemStack stack) {
        if (level != null && town != null) {
            if (preferred != null && town.workshop().containers.contains(preferred.asLong())) {
                tryReturn(level, preferred, stack);
            }
            if (!stack.isEmpty()) {
                for (BlockPos pos : MasonSalvagePlanner.loadedContainers(level, town)) {
                    if (!pos.equals(preferred)) {
                        tryReturn(level, pos, stack);
                    }
                    if (stack.isEmpty()) {
                        return;
                    }
                }
            }
        }
        if (!stack.isEmpty()) {
            JobKit.stowOrDrop(this.resident, stack);
        }
    }

    private void tryReturn(ServerLevel level, BlockPos pos, ItemStack stack) {
        if (NavOps.canInteract(this.resident, pos, JobKit.RETURN_REACH)) {
            Container target = JobKit.containerAt(level, pos);
            if (target != null && JobKit.hasSpaceFor(target, stack.getItem())) {
                JobKit.storeItem(target, stack);
                target.setChanged();
            }
        }
    }

    void saveCargo(CompoundTag tag) {
        if (this.held.isEmpty() && this.pending.isEmpty()) {
            return;
        }
        CompoundTag data = new CompoundTag();
        if (this.cargoTown != null) {
            data.putUUID("Town", this.cargoTown);
        }
        ListTag input = new ListTag();
        for (Cargo cargo : this.held) {
            CompoundTag entry = new CompoundTag();
            entry.putLong("Source", cargo.source().asLong());
            entry.put("Stack", cargo.stack().save(this.resident.registryAccess()));
            input.add(entry);
        }
        ListTag output = new ListTag();
        for (ItemStack stack : this.pending) {
            output.add(stack.save(this.resident.registryAccess()));
        }
        data.put("Held", input);
        data.put("Pending", output);
        tag.put("MasonCargo", data);
    }

    void loadCargo(CompoundTag tag) {
        CompoundTag data = tag.getCompound("MasonCargo");
        this.cargoTown = data.hasUUID("Town") ? data.getUUID("Town") : null;
        this.held.clear();
        this.pending.clear();
        for (Tag heldEntry : data.getList("Held", Tag.TAG_COMPOUND)) {
            CompoundTag entry = (CompoundTag) heldEntry;
            BlockPos source = BlockPos.of(entry.getLong("Source"));
            ItemStack.parse(this.resident.registryAccess(), entry.get("Stack"))
                    .ifPresent(stack -> this.held.add(new Cargo(source, stack)));
        }
        for (Tag entry : data.getList("Pending", Tag.TAG_COMPOUND)) {
            ItemStack.parse(this.resident.registryAccess(), entry).ifPresent(this.pending::add);
        }
        this.recoverOnLoad = !this.held.isEmpty() || !this.pending.isEmpty();
    }

    void recoverCargo(ServerLevel level) {
        if (this.recoverOnLoad) {
            this.recoverOnLoad = false;
            returnHeldInput(level);
            returnPendingCargo(level);
        }
    }

    void dropCargo() {
        for (Cargo cargo : this.held) {
            this.resident.spawnAtLocation(cargo.stack());
        }
        this.pending.forEach(this.resident::spawnAtLocation);
        this.held.clear();
        this.pending.clear();
        clearPlan();
    }

    private boolean canAcceptPending(Container c) {
        for (ItemStack st : this.pending) {
            if (JobKit.hasSpaceFor(c, st.getItem())) {
                return true;
            }
        }
        return false;
    }

    boolean hasCargo() {
        return !this.pending.isEmpty();
    }

    /** 收尾理货的过滤器：通货 + 表内可拆的建材都算"货"（不揣回家）。 */
    private static boolean isCargo(ItemStack st) {
        if (SalvageRecipes.ruleOf(st) != null) {
            return true;
        }
        return st.is(com.bmf.bmfstown.ModItems.MATERIAL_STONE.get())
                || st.is(com.bmf.bmfstown.ModItems.MATERIAL_WOOD.get())
                || st.is(com.bmf.bmfstown.ModItems.MATERIAL_SAND.get());
    }

    /** 岗位方块判定：只认切石机（工作台归工人/烟火商）。 */
    private static boolean isStonecutter(ServerLevel level, BlockPos pos) {
        return level.hasChunkAt(pos) && level.getBlockState(pos).is(Blocks.STONECUTTER);
    }

    private void navigateTo(BlockPos pos) {
        this.resident.getNavigation().moveTo(
                pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, Config.STROLL_SPEED.get());
    }

    private ServerLevel serverLevel() {
        return this.resident.level() instanceof ServerLevel sl ? sl : null;
    }

    private boolean inWorkHours(ServerLevel level) {
        long t = level.getDayTime() % 24000L;
        int[] window = this.resident.workWindow();
        int start = window[0];
        int end = window[1];
        return start <= end ? (t >= start && t < end) : (t >= start || t < end);
    }


}
