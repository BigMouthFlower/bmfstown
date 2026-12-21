package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.entity.profile.ResidentEfficiency;

import com.bmf.bmfstown.book.BookContent;
import com.bmf.bmfstown.book.ScholarPlans;
import com.bmf.bmfstown.book.BookCredits;
import com.bmf.bmfstown.book.BookDraft;
import com.bmf.bmfstown.book.BookDrafting;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.domain.JobState;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.SkillTiers;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.town.TownZone;
import com.bmf.bmfstown.town.TownWandMode;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity;

import java.util.EnumSet;
import java.util.UUID;

/**
 * 学者工作状态机（v0.11，**与 {@link WorkerGoal} 同构**——用户定稿：
 * 取料/开箱/寻路/存放交互必须与工人完全一致，之前自写的简陋版已废弃）：
 *
 * <pre>
 * 去料箱（图书馆区容器，自动认领并记住）→ 开箱取 1 书+1 墨（进背包随身）
 *   → 去讲台 → 消耗书墨合成"写作中的书"（此刻抽奖定内容，玩家不可见）
 *   → 写作（gameTime 在岗 tick × 效率；perk 书 50% 卡点）
 *   → 去雕纹书架 → 成书插入（复刻原版 updateState）/ 背包兜底
 * </pre>
 *
 * <p>认领的讲台/料箱记在 JobState（持久）；失效（撤区/方块没了/没料）自动重认领。
 * 写作中被打断（面板/夜幕）：材料随身、WIP 书在工作者页格子——恢复后
 * 从断点继续，任何人接手也一样（进度全在书组件里）。
 */
public class ScholarGoal extends Goal {

    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();

    /** 与讲台/箱子的交互距离（格）——工人同款。 */
    private static final double OPEN_RANGE = 3.0D;
    /** 待机重试间隔（tick）——工人同款。 */
    private static final int IDLE_RETRY_TICKS = 100;
    /** 开/关盖动画停留时长（tick）——工人同款。 */
    private static final int LID_TICKS = 10;
    /** 卡点提示台词冷却（gameTime）。 */
    private static final long STUCK_SAY_COOLDOWN = 12000L;

    private enum Phase {
        GO_INPUT, FETCH_OPEN, FETCH_TAKE, GO_LECTERN, WRITE, STORE_GO, STORE_PUT
    }

    private final Resident resident;
    private final WorkstationApproach workstation = new WorkstationApproach();
    private Phase phase = Phase.GO_INPUT;
    private BlockPos lecternPos;
    private BlockPos inputPos;
    private BlockPos shelfPos;
    private int lidTimer;
    private int retryCooldown;
    private long retryWorkAt;
    /** 写作效率小数桶（效率 <1 时积少成多）。 */
    private static final String WRITING_FRACTION = "bmfstown:scholar_writing_fraction";
    private long lastStuckSay = Long.MIN_VALUE;

    public ScholarGoal(Resident resident) {
        this.resident = resident;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    // ==========================================================
    //  Goal 生命周期
    // ==========================================================

    @Override
    public boolean canUse() {
        if (this.resident.getProfession() != ProfessionType.SCHOLAR) return false;
        if (this.resident.localDutyBlocked() || this.resident.isSleeping() || this.resident.isForaging()
                || this.resident.getFollowResidentId() != null) {
            WorkReasons.clear(resident);
            return false;
        }
        WorkMode mode = this.resident.getWorkMode();
        if (mode != WorkMode.WRITE && mode != WorkMode.COPY) {
            WorkReasons.clear(resident);
            return false; // 未选写书/抄书模式 = 不干活（与战士的跟随/站岗同款语义）
        }
        ServerLevel gateLevel = serverLevel();
        if (gateLevel != null && !com.bmf.bmfstown.calendar.TownCalendar
                .get(gateLevel).isWorkday(gateLevel)) {
            WorkReasons.clear(resident);
            return false; // 周末（周六日）不写书，进闲暇池
        }
        ServerLevel level = serverLevel();
        if (level == null || !inWorkHours(level) || this.resident.getIdentity().townId() == null) {
            WorkReasons.clear(resident);
            return false;
        }
        if (level.getGameTime() < this.retryWorkAt) return false;
        ScholarPlans.prepare(level, resident);
        if (!activeWip().isEmpty()) {
            BookContent content = activeWip().get(com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get());
            if (content != null && content.isFinished()) return true;
            if (WorkBreaks.active(this.resident, level)) return false;
            if (validLectern(level) || claimLectern(level)) return true;
            this.retryWorkAt = level.getGameTime() + IDLE_RETRY_TICKS;
            return false;
        }
        if (WorkBreaks.active(this.resident, level)) return false;
        boolean supplies = hasItem(resident.getInventory(), Items.BOOK)
                && hasItem(resident.getInventory(), Items.INK_SAC);
        if ((copying() && !ScholarPlans.hasSelection(resident))) {
            WorkReasons.set(resident, ScholarPlans.message("select"));
            this.retryWorkAt = level.getGameTime() + IDLE_RETRY_TICKS;
            return false;
        }
        if (!supplies && !claimSupplies(level)) {
            this.retryWorkAt = level.getGameTime() + IDLE_RETRY_TICKS;
            return false;
        }
        if (supplies && !validLectern(level) && !claimLectern(level)) {
            this.retryWorkAt = level.getGameTime() + IDLE_RETRY_TICKS;
            return false;
        }
        return true;
    }

    @Override
    public boolean canContinueToUse() {
        if (this.resident.localDutyBlocked()) {
            return false; // 城外回城期间挂起（2026-11-19 #91b）
        }
        ServerLevel level = serverLevel();
        WorkMode mode = this.resident.getWorkMode();
        if (mode != WorkMode.WRITE && mode != WorkMode.COPY) {
            return false;
        }
        return level != null && level.getGameTime() >= this.retryWorkAt
                && !this.resident.isSleeping() && !this.resident.isForaging()
                && inWorkHours(level) && !pausedByWorkBreak(level)
                && this.resident.getFollowResidentId() == null
                && this.resident.getProfession()
                == com.bmf.bmfstown.entity.profile.ProfessionType.SCHOLAR;
    }

    // ==========================================================
    //  写作 / 抄书共用
    // ==========================================================

    /** 是否处于抄书模式（写作/抄书的过程物、内容来源、速度修正都由此分叉）。 */
    private boolean copying() {
        return ScholarPlans.copying(this.resident);
    }

    /** 当前模式的 WIP（写书 = writingBook；抄书 = copyingBook）。 */
    private ItemStack activeWip() {
        return copying() ? this.resident.getCopyingBook() : this.resident.getWritingBook();
    }

    private boolean pausedByWorkBreak(ServerLevel level) {
        if (!WorkBreaks.active(this.resident, level)) return false;
        var content = activeWip().get(com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get());
        return content == null || !content.isFinished();
    }

    private void setActiveWip(ItemStack stack) {
        if (copying()) {
            this.resident.setCopyingBook(stack);
        } else {
            this.resident.setWritingBook(stack);
        }
    }

    private ScholarPlans.Shelf pickup;
    private long nextPlanCheck;

    private boolean fetchSource(ServerLevel level) {
        if (!ScholarPlans.needsSource(resident)) return true;
        if (pickup == null) pickup = ScholarPlans.locate(level, resident);
        if (pickup == null) {
            WorkReasons.set(resident, ScholarPlans.message("unavailable"));
            retryWorkAt = level.getGameTime() + IDLE_RETRY_TICKS;
            return false;
        }
        var nav = workstation.approach(resident, pickup.pos(), OPEN_RANGE, Config.STROLL_SPEED.get());
        if (nav == NavOps.Nav.MOVING) return false;
        boolean arrived = nav == NavOps.Nav.ARRIVED && NavOps.canInteract(resident, pickup.pos(), OPEN_RANGE);
        boolean taken = arrived && ScholarPlans.take(level, resident, pickup);
        workstation.reset();
        pickup = null;
        if (!taken) {
            WorkReasons.set(resident, arrived ? ScholarPlans.message("unavailable")
                    : WorkReasons.reason("path", Blocks.CHISELED_BOOKSHELF.getName()));
            retryWorkAt = level.getGameTime() + IDLE_RETRY_TICKS;
        } else WorkReasons.clear(resident);
        return taken;
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void start() {
        this.pickup = null;
        this.retryCooldown = 0;
        this.phase = Phase.GO_INPUT;
        this.resident.setScholarVisual(false);
        LOGGER.info("[BmfTown][学者] {} 开工", this.resident.getName().getString());
    }

    @Override
    public void stop() {
        this.workstation.reset();
        this.resident.setScholarVisual(false);
        // 材料随身（已进背包）、WIP 书在工作页格子——恢复后从断点继续。
        // 与工人一致：不强制退料（书墨本来就要随身带去讲台）。
        this.phase = Phase.GO_INPUT;
        this.retryCooldown = IDLE_RETRY_TICKS;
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
        if (pausedByWorkBreak(level)) {
            this.resident.setScholarVisual(false);
            return;
        }
        boolean writing = false;
        switch (this.phase) {
            case GO_INPUT -> tickGoInput(level);
            case FETCH_OPEN -> tickFetchOpen(level);
            case FETCH_TAKE -> tickFetchTake(level);
            case GO_LECTERN -> tickGoLectern(level);
            case WRITE -> writing = tickWrite(level);
            case STORE_GO -> tickStoreGo(level);
            case STORE_PUT -> tickStorePut(level);
        }
        this.resident.setScholarVisual(writing);

        if (this.resident.tickCount % 100 == 0) {
            ItemStack dbgWip = activeWip();
            LOGGER.debug("[BmfTown][学者] {} mode={} phase={} lectern={} input={} shelf={} wip={} progress={}",
                    this.resident.getName().getString(), this.resident.getWorkMode(),
                    this.phase, this.lecternPos, this.inputPos, this.shelfPos,
                    dbgWip.isEmpty() ? "无" : "有",
                    dbgWip.get(com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get()) == null ? "-"
                            : dbgWip.get(com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get()).progress());
        }
    }

    // ==========================================================
    //  阶段
    // ==========================================================

    /** 去料箱：没认领（或失效）先在图书馆区里认领一个含书墨的容器。 */
    private void tickGoInput(ServerLevel level) {
        if (level.getGameTime() >= nextPlanCheck) {
            nextPlanCheck = level.getGameTime() + 40;
            ScholarPlans.prepare(level, resident);
        }
        // 断点续写：WIP 已含书墨（取料时合成过），不用再去料箱
        BookContent carried = activeWip().get(com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get());
        if (carried != null && carried.isFinished()) {
            this.phase = Phase.STORE_GO;
            return;
        }
        if (!activeWip().isEmpty()
                || (hasItem(resident.getInventory(), Items.BOOK) && hasItem(resident.getInventory(), Items.INK_SAC))) {
            if (fetchSource(level)) this.phase = Phase.GO_LECTERN;
            return;
        }
        if (!validInput(level)) {
            if (!claimSupplies(level)) {
                this.retryWorkAt = level.getGameTime() + IDLE_RETRY_TICKS;
                return; // 无料时让出移动目标，补货后重试
            }
        }
        switch (this.workstation.approach(this.resident, this.inputPos,
                OPEN_RANGE, Config.STROLL_SPEED.get())) {
            case STUCK -> {
                WorkReasons.set(resident, WorkReasons.reason("path", Blocks.CHEST.getName()));
                this.retryCooldown = IDLE_RETRY_TICKS; // 料箱到不了：待机（箱已拉黑）
                return;
            }
            case MOVING -> {
                return;
            }
            case ARRIVED -> {
            }
        }
        this.phase = Phase.FETCH_OPEN;
    }

    /** 开料箱（盖子动画）——工人同款。 */
    private void tickFetchOpen(ServerLevel level) {
        if (!validInput(level) || !NavOps.canInteract(this.resident, this.inputPos, OPEN_RANGE)) {
            this.phase = Phase.GO_INPUT;
            return;
        }
        this.resident.getNavigation().stop();
        if (containerAt(this.inputPos) == null) {
            this.jobState().putLibraryInput(null); // 箱子没了：重新认领
            this.retryCooldown = IDLE_RETRY_TICKS;
            this.phase = Phase.GO_INPUT;
            return;
        }
        this.resident.containerFx(level, this.inputPos, true);
        this.lidTimer = LID_TICKS;
        this.phase = Phase.FETCH_TAKE;
    }

    /** 取料：1 书 + 1 墨囊 **真进背包**（随身带去讲台）——工人同款语义。 */
    private void tickFetchTake(ServerLevel level) {
        if (!validInput(level) || !NavOps.canInteract(this.resident, this.inputPos, OPEN_RANGE)) {
            this.resident.containerFx(level, this.inputPos, false);
            this.phase = Phase.GO_INPUT;
            return;
        }
        if (--this.lidTimer > 0) {
            return;
        }
        // 工人同款"背包优先"：上次被打断揣走的书墨先算数，不从箱里重复取
        boolean hasBook = hasItem(this.resident.getInventory(), Items.BOOK);
        boolean hasInk = hasItem(this.resident.getInventory(), Items.INK_SAC);
        if (hasBook && hasInk) {
            this.resident.containerFx(level, this.inputPos, false);
            this.phase = Phase.GO_LECTERN;
            return;
        }
        Container input = containerAt(this.inputPos);
        this.resident.containerFx(level, this.inputPos, false);
        if (input == null
                || (!hasBook && !takeFromContainer(input, Items.BOOK))
                || (!hasInk && !takeFromContainer(input, Items.INK_SAC))) {
            this.inputPos = null;
            this.jobState().putLibraryInput(null); // 料没了：换一个容器
            this.retryCooldown = IDLE_RETRY_TICKS;
            this.phase = Phase.GO_INPUT;
            return;
        }
        this.phase = Phase.GO_LECTERN;
    }

    // A player may remove supplies while the writer is navigating or waiting for a free stand.
    private boolean consumeSupplies() {
        if (!hasItem(resident.getInventory(), Items.BOOK)
                || !hasItem(resident.getInventory(), Items.INK_SAC)) return false;
        return consumeFromInventory(Items.BOOK) && consumeFromInventory(Items.INK_SAC);
    }

    /** 去讲台：没认领先认领；到位后开写（消耗随身书墨合成 WIP）。 */
    private void tickGoLectern(ServerLevel level) {
        if (!fetchSource(level)) return;
        if (!validLectern(level)) {
            workstation.reset();
            if (!claimLectern(level)) {
                resident.getNavigation().stop();
                this.retryCooldown = IDLE_RETRY_TICKS;
                return; // 没有空闲讲台：保留已有书稿与随身材料
            }
        }
        switch (this.workstation.work(this.resident, this.lecternPos,
                OPEN_RANGE, Config.STROLL_SPEED.get())) {
            case STUCK -> {
                WorkReasons.set(resident, WorkReasons.reason("path", Blocks.LECTERN.getName()));
                this.lecternPos = null;
                this.retryCooldown = IDLE_RETRY_TICKS; // 台不可用，换台后仍续写同一份书稿
                return;
            }
            case MOVING -> {
                return;
            }
            case ARRIVED -> {
            }
        }
        // 开写/开抄：随身书墨合成 WIP（非空=断点续写，直接进写作）
        if (activeWip().isEmpty()) {
            UUID townId = this.resident.getIdentity().townId();
            boolean annotated = this.resident.hasPerk(
                    com.bmf.bmfstown.entity.profile.Perks.NODE_S_MASTER, "annotation");
            BookContent content;
            ItemStack stack = new ItemStack(com.bmf.bmfstown.ModItems.WRITING_BOOK.get());
            if (copying()) {
                // ---- 抄书：使用从书架借出的指定底本（不消费底本，不吃奖池，
                //      不吃卡点——底本成书必然已解除，抄本直接带着通过标记） ----
                ItemStack source = ScholarPlans.source(resident);
                if (source.isEmpty()) {
                    this.retryCooldown = IDLE_RETRY_TICKS;
                    this.phase = Phase.GO_INPUT;
                    return; // 背包里没有成书可抄：待机等放书
                }
                if (!consumeSupplies()) {
                    this.phase = Phase.GO_INPUT; // 随身料没了：回料箱
                    return;
                }
                BookContent src = source.get(com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get());
                // 抄本批注（v0.10.4 用户定稿）：**抄工自己的批注 perk 也生效**——
                // 底本带批注 或 抄工有批注天赋，抄本就是批注本（耗时 ×1.5 随之走）
                boolean annotatedCopy = annotated || src.annotated();
                long target = Math.max(200L, Math.round(
                        BookDrafting.copyTargetTicks() * (annotatedCopy ? 1.5D : 1.0D)));
                content = BookCredits.beginCopy(stack, source, this.resident, target, annotatedCopy);
            } else {
                // ---- 写书：奖池/闲书抽奖（原有链路） ----
                if (!consumeSupplies()) {
                    this.phase = Phase.GO_INPUT; // 随身料没了：回料箱
                    return;
                }
                BookDraft draft = BookDrafting.roll(level, townId, this.resident.getRandom(),
                        this.resident);
                long target = BookDrafting.targetTicks(draft);
                if (annotated) {
                    // 批注 perk（大师 B）：批注本写起来更费工——写作耗时 ×1.5
                    target = Math.max(200L, Math.round(target * 1.5D));
                }
                content = BookContent.startWriting(townId,
                        this.resident.getName().getString(), draft, target);
                if (annotated) {
                    content = content.withAnnotated();
                }
                BookCredits.beginOriginal(stack, this.resident);
            }
            stack.set(com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get(), content);
            WorkReasons.clear(resident);
            setActiveWip(stack);
            // The existing new-book opportunity belongs to a real new manuscript, not to Goal polling.
            WorkBreaks.defer(this.resident, level, Config.CRAFT_TICKS_PER_ITEM.get());
        }
        this.phase = Phase.WRITE;
    }

    /** 写作/抄写：在岗 tick 累计（效率乘数）；perk 书 50% 卡点（抄本自带通过标记不停笔）。 */
    private boolean tickWrite(ServerLevel level) {
        ItemStack stack = activeWip();
        BookContent content = stack.get(com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get());
        if (content == null || content.isFinished()) {
            this.phase = content != null ? Phase.STORE_GO : Phase.GO_INPUT;
            return false;
        }
        if (!validLectern(level) || this.workstation.work(this.resident, this.lecternPos,
                OPEN_RANGE, Config.STROLL_SPEED.get()) != NavOps.Nav.ARRIVED) {
            this.phase = Phase.GO_LECTERN;
            return false;
        }
        // ---- 50% 卡点（仅 perk 书）：传奇判定 + 自动跟随实践 ----
        if (content.isStuck() && !legendPresent(level, content)) {
            if (content.draft() instanceof BookDraft.Perk perk)
                WorkReasons.set(resident, ScholarPlans.message("practice", ProfessionType.byName(perk.professionId()).displayName()));
            sayStuckOnce(level);
            pickPracticeTarget(level, content);
            return false; // 本 Goal 让位给 ScholarFollowGoal
        }

        WorkReasons.clear(resident);
        // ---- 在岗 tick 累计（效率乘数，小数桶积少成多）----
        com.bmf.bmfstown.leisure.SharedPresence.worked(this.resident, this.lecternPos);
        double tickEfficiency = ResidentEfficiency.scholarship(this.resident, content, copying());
        // Sub-point work belongs to the scholar; a chunk reload must not discard it.
        var persistent = this.resident.getPersistentData();
        double credit = persistent.getDouble(WRITING_FRACTION) + tickEfficiency;
        long amount = (long) credit;
        double remainder = credit - amount;
        if (remainder == 0.0D) persistent.remove(WRITING_FRACTION);
        else persistent.putDouble(WRITING_FRACTION, remainder);
        if (amount > 0) {
            BookCredits.contributed(stack, this.resident);
            content = stack.get(com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get()).withProgressAdded(amount);
            stack.set(com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get(), content);
            this.resident.syncClient(); // 进度推快照（equals 去重，同值无流量）
        }
        if (content.isFinished()) {
            LOGGER.info("[BmfTown][学者] {} 写成一本，去书架入库",
                    this.resident.getName().getString());
            this.phase = Phase.STORE_GO;
        } else if (tickEfficiency > 0 && WorkBreaks.afterScholarWorkTick(this.resident, level)) {
            return false;
        }
        return this.phase == Phase.WRITE;
    }

    /** 去书架：实时在图书馆区找有空槽的雕纹书架。 */
    private void tickStoreGo(ServerLevel level) {
        if (!inLibrary(level, this.shelfPos) || !validShelf(level, this.shelfPos)) {
            this.shelfPos = findShelfWithSpace(level);
            if (this.shelfPos == null) {
                // 没有空书架：成书进背包，继续写下一本
                publish(level, null);
                this.phase = Phase.GO_INPUT;
                return;
            }
        }
        switch (this.workstation.approach(this.resident, this.shelfPos,
                OPEN_RANGE, Config.STROLL_SPEED.get())) {
            case STUCK -> {
                // 书架到不了：成书进背包继续写下一本（架已拉黑，下轮换架）
                publish(level, null);
                this.phase = Phase.GO_INPUT;
                return;
            }
            case MOVING -> {
                return;
            }
            case ARRIVED -> {
            }
        }
        this.phase = Phase.STORE_PUT;
    }

    /** 插书（复刻原版 updateState）→ 回料箱写下一本。 */
    private void tickStorePut(ServerLevel level) {
        if (!inLibrary(level, this.shelfPos) || !validShelf(level, this.shelfPos)
                || !NavOps.canInteract(this.resident, this.shelfPos, OPEN_RANGE)) {
            this.phase = Phase.STORE_GO;
            return;
        }
        publish(level, this.shelfPos);
        this.phase = Phase.GO_INPUT;
    }

    // ==========================================================
    //  认领与工具
    // ==========================================================

    private JobState jobState() {
        return this.resident.getJobState();
    }

    /** 功能区可随时调整；方块没拆不代表仍获准在此取料、写作或上架。 */
    private boolean inLibrary(ServerLevel level, BlockPos pos) {
        if (pos == null || !level.hasChunkAt(pos)) return false;
        Town town = townOf(level);
        if (town == null) return false;
        for (TownZone zone : town.zones(TownWandMode.WORK)) {
            if (zone.contains(pos)) return true;
        }
        return false;
    }

    private boolean validInput(ServerLevel level) {
        return inLibrary(level, this.inputPos) && !NavOps.blocked(resident, this.inputPos)
                && level.getBlockEntity(this.inputPos)
                instanceof Container;
    }

    private boolean validLectern(ServerLevel level) {
        return inLibrary(level, this.lecternPos)
                && !NavOps.blocked(this.resident, this.lecternPos) && level.getBlockState(this.lecternPos).getBlock() == Blocks.LECTERN
                && !StandingClaims.inUse(level, this.lecternPos, resident);
    }

    private boolean validShelf(ServerLevel level, BlockPos pos) {
        BlockEntity be = level.getBlockEntity(pos);
        if (!(be instanceof ChiseledBookShelfBlockEntity shelf)) {
            return false;
        }
        for (int slot = 0; slot < shelf.getContainerSize(); slot++) {
            if (shelf.getItem(slot).isEmpty()) {
                return true; // 还有空槽
            }
        }
        return false;
    }

    /** 到其他箱子补缺料时，不能再要求箱中也有已经随身的那一份。 */
    private boolean claimSupplies(ServerLevel level) {
        boolean carriedBook = hasItem(resident.getInventory(), Items.BOOK);
        boolean carriedInk = hasItem(resident.getInventory(), Items.INK_SAC);
        boolean anyBook = carriedBook, anyInk = carriedInk, blocked = false;
        for (BlockPos pos : libraryContainers(level)) {
            if (NavOps.blocked(this.resident, pos)) {
                blocked = true;
                continue; // 寻路黑名单：放弃过的料箱 10 秒内不认领
            }
            Container c = containerAt(pos);
            if (c == null) {
                continue;
            }
            boolean book = carriedBook;
            boolean ink = carriedInk;
            for (int i = 0; i < c.getContainerSize(); i++) {
                ItemStack st = c.getItem(i);
                book |= st.is(Items.BOOK);
                ink |= st.is(Items.INK_SAC);
            }
            anyBook |= book;
            anyInk |= ink;
            if (book && ink) {
                this.inputPos = pos;
                this.jobState().putLibraryInput(pos);
                return true;
            }
        }
        var missing = new java.util.ArrayList<net.minecraft.network.chat.Component>();
        if (!anyBook) missing.add(WorkReasons.counted(new ItemStack(Items.BOOK).getHoverName(), 1));
        if (!anyInk) missing.add(WorkReasons.counted(new ItemStack(Items.INK_SAC).getHoverName(), 1));
        WorkReasons.set(resident, blocked ? WorkReasons.reason("path", Blocks.CHEST.getName())
                : libraryPartUnloaded(level) ? WorkReasons.reason("library_unknown")
                : anyBook && anyInk ? ScholarPlans.message("together") : WorkReasons.missing(missing));
        return false;
    }

    /** Never share a lectern; a waiting scholar keeps the original manuscript. */
    private boolean claimLectern(ServerLevel level) {
        BlockPos first = null;
        String reason = "station";
        for (BlockPos pos : libraryBlocks(level, Blocks.LECTERN)) {
            if (NavOps.blocked(this.resident, pos)) { reason = "path"; continue; }
            reason = "busy";
            if (!StandingClaims.inUse(level, pos, resident)) {
                first = pos;
                break;
            }
        }
        if (first == null) WorkReasons.set(resident, "station".equals(reason) && libraryPartUnloaded(level)
                ? WorkReasons.reason("library_unknown") : WorkReasons.reason(reason, Blocks.LECTERN.getName()));
        this.lecternPos = first;
        jobState().putLibraryLectern(first);
        return first != null;
    }

    @Occurrence(value = "book.publish", topic = "book.publication")
    private void publish(ServerLevel level, BlockPos shelf) {
        ItemStack wip = activeWip();
        BookContent content = wip.get(com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get());
        if (content == null || !content.isFinished()) {
            return;
        }
        ItemStack finished = BookCredits.finish(wip, level, this.resident);
        if (finished.isEmpty()) return;
        content = finished.get(com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get());
        if (shelf == null || !insertShelf(level, shelf, finished)) {
            if (!ScholarPlans.shelveOrKeep(level, resident, finished)) {
                WorkReasons.recent(resident, shelfFeedback(level));
            } else WorkReasons.clear(resident);
        } else {
            WorkReasons.clear(resident);
        }
        setActiveWip(ItemStack.EMPTY);
        this.resident.setScholarVisual(false);
        settlePublication(content, level);
        ScholarPlans.published(level, resident);
        nextPlanCheck = 0;
        com.bmf.bmfstown.town.GuideProgress.get(level).discoverWitnesses(level, "rare_books", this.resident);
        this.resident.getLedger().add(
                com.bmf.bmfstown.entity.domain.ResidentLedger.Keys.BOOKS_WRITTEN, 1);
        this.resident.syncClient();
    }

    private boolean libraryPartUnloaded(ServerLevel level) {
        Town town = townOf(level);
        if (town != null) for (TownZone zone : town.zones(TownWandMode.WORK)) {
            for (int x = zone.min().getX() >> 4; x <= (zone.max().getX() >> 4); x++)
                for (int z = zone.min().getZ() >> 4; z <= (zone.max().getZ() >> 4); z++)
                    if (!level.hasChunk(x, z)) return true;
        }
        return false;
    }

    private net.minecraft.network.chat.Component shelfFeedback(ServerLevel level) {
        if (libraryPartUnloaded(level)) return WorkReasons.reason("library_unknown");
        var shelves = libraryBlocks(level, Blocks.CHISELED_BOOKSHELF);
        if (shelves.isEmpty()) return WorkReasons.reason("station", Blocks.CHISELED_BOOKSHELF.getName());
        boolean full = shelves.stream().allMatch(pos -> !validShelf(level, pos));
        return WorkReasons.reason(full ? "shelves_full" : "shelf_unavailable");
    }

    /** 图书馆区（WORK 选区）内的所有指定方块位置。 */
    private java.util.List<BlockPos> libraryBlocks(ServerLevel level,
            net.minecraft.world.level.block.Block match) {
        Town town = townOf(level);
        java.util.List<BlockPos> out = new java.util.ArrayList<>();
        if (town != null) {
            for (TownZone zone : town.zones(TownWandMode.WORK)) {
                for (BlockPos pos : TownZone.iterate(zone)) {
                    if (level.hasChunkAt(pos) && level.getBlockState(pos).getBlock() == match) {
                        out.add(pos.immutable());
                    }
                }
            }
        }
        return out;
    }

    /** 图书馆区内的容器（取料候选）。 */
    private java.util.List<BlockPos> libraryContainers(ServerLevel level) {
        Town town = townOf(level);
        java.util.List<BlockPos> out = new java.util.ArrayList<>();
        if (town != null) {
            for (TownZone zone : town.zones(TownWandMode.WORK)) {
                for (BlockPos pos : TownZone.iterate(zone)) {
                    if (level.hasChunkAt(pos) && level.getBlockEntity(pos) instanceof Container) {
                        out.add(pos.immutable());
                    }
                }
            }
        }
        return out;
    }

    /** 找有空槽的雕纹书架（图书馆区内，取最近）。 */
    private BlockPos findShelfWithSpace(ServerLevel level) {
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        for (BlockPos pos : libraryBlocks(level, Blocks.CHISELED_BOOKSHELF)) {
            if (!validShelf(level, pos)) {
                continue;
            }
            if (NavOps.blocked(this.resident, pos)) {
                continue; // 寻路黑名单：放弃过的书架 10 秒内不选
            }
            double d = this.resident.blockPosition().distSqr(pos);
            if (d < bestDist) {
                bestDist = d;
                best = pos;
            }
        }
        return best;
    }

    /**
     * 插书：走原版 {@link ChiseledBookShelfBlockEntity#setItem}——其内部自带
     * updateState（occupied 属性 + gameEvent），无需手写同步。
     * 原版对非 minecraft:bookshelf_books 标签的物品会**静默丢弃**，
     * 所以先预检标签，不过关直接返回 false（成书退背包兜底，绝不蒸发）。
     */
    private boolean insertShelf(ServerLevel level, BlockPos pos, ItemStack book) {
        BlockEntity be = level.getBlockEntity(pos);
        if (!(be instanceof ChiseledBookShelfBlockEntity shelf)) {
            return false;
        }
        if (!book.is(net.minecraft.tags.ItemTags.BOOKSHELF_BOOKS)) {
            LOGGER.warn("[BmfTown][学者] 成书 {} 不在原版 bookshelf_books 标签内，无法入架",
                    book.getItem().toString());
            return false;
        }
        for (int slot = 0; slot < shelf.getContainerSize(); slot++) {
            if (shelf.getItem(slot).isEmpty()) {
                shelf.setItem(slot, book.split(1));
                shelf.setChanged();
                return true;
            }
        }
        return false;
    }

    /** 位置处的容器（工人同款判定）。 */
    private Container containerAt(BlockPos pos) {
        BlockEntity be = this.resident.level().getBlockEntity(pos);
        return be instanceof Container c ? c : null;
    }

    /** 从容器取一件指定物品 → **真进背包随身**（工人同款；旧版 shrink 直接近似吞料，已废）。 */
    private boolean takeFromContainer(Container container, net.minecraft.world.item.Item item) {
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack stack = container.getItem(i);
            if (!stack.isEmpty() && stack.is(item)) {
                return JobKit.takeIntoBag(this.resident, container, i, 1) == 1;
            }
        }
        return false;
    }

    /** 背包里有没有指定物品（工人"背包优先"判定用）。 */
    private boolean hasItem(Container container, net.minecraft.world.item.Item item) {
        for (int i = 0; i < container.getContainerSize(); i++) {
            if (!container.getItem(i).isEmpty() && container.getItem(i).is(item)) {
                return true;
            }
        }
        return false;
    }

    /** 从背包消耗一件指定物品（讲台开写扣书墨；纯扣减，不搬运）。 */
    private boolean consumeFromInventory(net.minecraft.world.item.Item item) {
        var inv = this.resident.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (!stack.isEmpty() && stack.is(item)) {
                stack.shrink(1);
                return true;
            }
        }
        return false;
    }

    /** 卡点解除判定：自己有对口传奇资历，或附近有同镇对口传奇在场。 */
    private boolean legendPresent(ServerLevel level, BookContent content) {
        if (!(content.draft() instanceof BookDraft.Perk perk)) {
            return true;
        }
        var profession = ProfessionType.byName(perk.professionId());
        UUID townId = this.resident.getIdentity().townId();
        var skill = profession.mainSkill();
        if (skill == null) {
            return false;
        }
        if (this.resident.getGrowth().skillTier(skill) >= SkillTiers.MAX_TIER) {
            return true;
        }
        for (var other : level.getEntitiesOfClass(Resident.class,
                this.resident.getBoundingBox().inflate(16.0D))) {
            if (other == this.resident || !other.isAlive() || other.getProfession() != profession) {
                continue;
            }
            if (townId != null && !townId.equals(other.getIdentity().townId())) {
                continue;
            }
            if (other.getGrowth().skillTier(skill) >= SkillTiers.MAX_TIER) {
                return true; // 传奇在场口述，学者代笔
            }
        }
        return false;
    }

    /** 卡点自动选实践目标：优先同镇该职业传奇，否则该职业任意从业者。 */
    private void pickPracticeTarget(ServerLevel level, BookContent content) {
        if (this.resident.getFollowResidentId() != null
                || !(content.draft() instanceof BookDraft.Perk perk)) {
            return;
        }
        var skill = ProfessionType.byName(perk.professionId()).mainSkill();
        Resident legend = null;
        Resident anyone = null;
        for (var other : level.getEntitiesOfClass(Resident.class,
                this.resident.getBoundingBox().inflate(48.0D))) {
            if (!PracticeObserver.isEligibleMentor(this.resident, other)) {
                continue;
            }
            if (legend == null && skill != null
                    && other.getGrowth().skillTier(skill) >= SkillTiers.MAX_TIER) {
                legend = other;
            }
            if (anyone == null) {
                anyone = other;
            }
        }
        Resident target = legend != null ? legend : anyone;
        if (target != null) {
            this.resident.setFollowResidentId(target.getUUID());
        }
    }

    private void sayStuckOnce(ServerLevel level) {
        long now = level.getGameTime();
        if (this.lastStuckSay != Long.MIN_VALUE && now - this.lastStuckSay < STUCK_SAY_COOLDOWN) {
            return;
        }
        this.lastStuckSay = now;
        com.bmf.bmfstown.social.DialogEngine.sayRaw(this.resident,
                net.minecraft.network.chat.Component.translatable(
                        "dialog.bmfstown.scholar.stuck"));
    }



    /**
     * 写作与抄写共用的出版后结算：先检查首次发现，再发经验，最后处理解锁书。
     * 经验档位（决策 #40 提配置）：闲书 = scholar.xpPerIdleBook（默认 100）、
     * 特殊书（perk 技能书/隐藏解锁书）= scholar.xpPerSpecialBook（默认 200）；
     * <b>辩证法</b> perk 下 perk 书对应职业经验同样 +特殊书档（双涨——原"实践"并入辩证法）。
     * 注意走 {@code resident.addSkillXp}：分工锁涨在这里统一拦截。
     */
    private void settlePublication(BookContent content, ServerLevel level) {
        // 发现广播（永久闩锁，同镇只播一次）：强化书首次写出成书。
        // 解锁书的发现即解锁本身（unlockIfNew 自带公告），不在这重播。
        if (content.draft() instanceof BookDraft.Perk p) {
            com.bmf.bmfstown.book.BookBroadcast.discovered(
                    level, content.townId(), p.perkId());
        }
        int xp = content.draft() instanceof BookDraft.Idle
                ? Config.SCHOLAR_XP_PER_IDLE_BOOK.get()
                : Config.SCHOLAR_XP_PER_SPECIAL_BOOK.get();
        this.resident.addSkillXp(ProfessionType.SCHOLAR.mainSkill(), xp);
        if (this.resident.hasPerk(com.bmf.bmfstown.entity.profile.Perks.NODE_S_ADEPT, "dialectics")
                && content.draft() instanceof BookDraft.Perk p) {
            var prof = com.bmf.bmfstown.entity.profile.ProfessionType.byName(p.professionId());
            if (prof.isReal() && prof.mainSkill() != null) {
                this.resident.addSkillXp(prof.mainSkill(), xp);
            }
        }
        // 隐藏解锁书：写成即触发该镇解锁广播（UnlockBootstrap 同名定义）
        if (content.draft() instanceof BookDraft.Unlock u) {
            com.bmf.bmfstown.unlock.UnlockState.get(level).unlockIfNew(
                    level, content.townId(), u.unlockId());
        }
    }

    private boolean inWorkHours(ServerLevel level) {
        long t = level.getDayTime() % 24000L;
        int[] window = this.resident.scholarWorkWindow(); // v0.14：边界带晨夜轴个人偏移
        int start = window[0];
        int end = window[1];
        return start <= end ? (t >= start && t < end) : (t >= start || t < end);
    }

    private Town townOf(ServerLevel level) {
        UUID townId = this.resident.getIdentity().townId();
        return townId == null ? null : TownSaveData.get(level).findTown(townId.toString());
    }

    private ServerLevel serverLevel() {
        return this.resident.level() instanceof ServerLevel sl ? sl : null;
    }
}
