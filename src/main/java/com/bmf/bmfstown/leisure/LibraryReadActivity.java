package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.entity.NavOps;
import com.bmf.bmfstown.entity.LifeGestures;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.town.TownZone;
import com.bmf.bmfstown.town.TownWandMode;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 图书馆看书（闲暇活动，v0.10.4 学识制）：走到图书馆 → 从书架**真的取一本书**
 * → 主手拿书站着读 → 读完/学成结算 → 把书放进**离他最近的书架空位**（就地
 * 入架；全满才留身上）。
 *
 * <h2>双书型（用户定稿：图书馆是唯一读书场所）</h2>
 * <ul>
 *   <li><b>技能书（特殊书）优先</b>：架上有"没学过且学识够"的特殊书就取它——
 *       阅读逐 tick 累计进 {@code KnowledgeState}（游戏刻、跨段续读、
 *       批注本 1.5 倍速），读满 learnTicks 学成：扣学识、进已学列表、
 *       单选生效；书不消耗，全镇人都能学；</li>
 *   <li><b>闲书</b>：没有可学的技能书时取——读完 600t 结算心情
 *       （批注本 ×1.5）+ 学识 +1（识字教材）。</li>
 * </ul>
 * 学识循环：闲书 +1 / 技能书 −5（{@code leisure.literacyCost}）——
 * 两种书结构性互锁，货架经济不会倒向任何一边。
 *
 * <p><b>收尾是一条直线</b>（手装导演重构，决策 #49）：清主手 → 最近空位就地入架
 * → 全满才留身上。<b>主手去向不再由本行为过问</b>：旧版"原主手进背包、读完后
 * 找回换回"的 prevMainhand 机制已删（它是 v0.10.4.1"孤儿书无限流转"事故的
 * 直接受害者）；取书时主手若是空手（导演体系下的默认态），本行为直接拿书；
 * 主手若有物品则本次活动放弃（不抢手），物品绝不被挪动。
 * 被打断当场还书（技能书进度已按 tick 落档，不丢），绝不占着书过夜。
 */
public class LibraryReadActivity implements LeisureActivity {

    private enum Phase { WALK_TO_SHELF, READ, DONE }

    private final boolean natural;
    private ReadingPlaces.Source origin;
    private ItemStack borrowed = ItemStack.EMPTY;
    private boolean advancing;
    private boolean recallTried;
    private long recallToken;
    private long recallUntil;
    private BlockPos recallShelf;

    public LibraryReadActivity() {
        this(false);
    }

    LibraryReadActivity(boolean natural) {
        this.natural = natural;
    }

    private Phase phase;
    private BlockPos sourceShelf;
    private BlockPos readingStand;
    private TownZone readRoom;
    private long standCheckAt;
    private long approachUntil;
    private boolean settlingAtStand;
    private int pairedSlot = -1;

    /** 在同一书架上寻找两本各自能读的书；不预取、不锁书，抵达时仍须重验。 */
    static List<LibraryReadActivity> pairAt(ServerLevel level, BlockPos pos, Resident a, Resident b) {
        if (!level.hasChunkAt(pos) || !(level.getBlockEntity(pos) instanceof ChiseledBookShelfBlockEntity shelf)) {
            return List.of();
        }
        var first = new LibraryReadActivity();
        var second = new LibraryReadActivity();
        int left = first.pickSlot(shelf, a);
        int right = second.pickSlot(shelf, b);
        if (left < 0 || right < 0) return List.of();
        if (left == right) {
            right = second.alternative(shelf, b, left);
            if (right < 0) {
                right = left;
                left = first.alternative(shelf, a, right);
            }
        }
        if (left < 0) return List.of();
        first.sourceShelf = second.sourceShelf = pos.immutable();
        first.pairedSlot = left;
        second.pairedSlot = right;
        return List.of(first, second);
    }

    private int alternative(ChiseledBookShelfBlockEntity shelf, Resident r, int except) {
        int skill = skillSlot(shelf, r, except);
        return skill >= 0 ? skill : idleSlot(shelf, r, except);
    }
    private ItemStack heldBook = ItemStack.EMPTY;
    /** 手里这本书是否为技能书（特殊书）；闲书 false。 */
    private boolean skillBook;
    /** 技能书的登记表 id（闲书为 null）。 */
    private String skillBookId;
    /** 闲书的倒计时（600t，读完结算）。 */
    private int readTicksLeft;
    /**
     * 本段休闲的剩余时长（v0.10.4.1 用户定稿：技能书**同样受段限制**——
     * 到点还书，进度已按 tick 落档，下次接着读；此前误做成"读到学成或
     * 窗口关闭"，周末会站一整天猛读）。
     */
    private int sessionTicksLeft;
    private int bubbleIn;

    @Override
    public String toString() {
        return "library_read";
    }

    // ------------------------------------------------------------
    //  书架扫描（图书馆区 = WORK 选区，与学者共用空间）
    // ------------------------------------------------------------

    private List<BlockPos> libraryShelves(ServerLevel level, Resident resident) {
        List<BlockPos> out = new ArrayList<>();
        UUID townId = resident.getIdentity().townId();
        if (townId == null) {
            return out;
        }
        Town town = TownSaveData.get(level).findTown(townId.toString());
        if (town == null) {
            return out;
        }
        for (TownZone zone : town.zones(TownWandMode.WORK)) {
            for (BlockPos pos : TownZone.iterate(zone)) {
                if (level.hasChunkAt(pos) && level.getBlockEntity(pos) instanceof ChiseledBookShelfBlockEntity) {
                    out.add(pos.immutable());
                }
            }
        }
        return out;
    }

    /**
     * 书架上"可学技能书"的最佳槽位（未学过 + 学识够；进度最深的优先续读）；
     * 无则 -1。
     */
    private int skillSlot(ChiseledBookShelfBlockEntity shelf, Resident resident) {
        return skillSlot(shelf, resident, -1);
    }

    private int skillSlot(ChiseledBookShelfBlockEntity shelf, Resident resident, int except) {
        var knowledge = resident.getKnowledge();
        int cost = Config.LEISURE_LITERACY_COST.get();
        int bestSkill = -1;
        long bestProgress = -1L;
        for (int slot = 0; slot < shelf.getContainerSize(); slot++) {
            if (slot == except) continue;
            ItemStack stack = shelf.getItem(slot);
            var content = stack.get(com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get());
            if (content == null) {
                continue;
            }
            String id = content.draft().bookId();
            if (id == null
                    || knowledge.isLearned(id)
                    || com.bmf.bmfstown.book.SpecialBookRegistry.byId(id) == null
                    || knowledge.literacy() < cost) {
                continue;
            }
            long progress = knowledge.progressOf(id);
            if (progress > bestProgress) {
                bestProgress = progress;
                bestSkill = slot;
            }
        }
        return bestSkill;
    }

    /** 书架上第一本"没读过的闲书"槽位；无则 -1（读过的不再取）。 */
    private int idleSlot(ChiseledBookShelfBlockEntity shelf, Resident resident) {
        return idleSlot(shelf, resident, -1);
    }

    private int idleSlot(ChiseledBookShelfBlockEntity shelf, Resident resident, int except) {
        var knowledge = resident.getKnowledge();
        for (int slot = 0; slot < shelf.getContainerSize(); slot++) {
            if (slot == except) continue;
            ItemStack stack = shelf.getItem(slot);
            var content = stack.get(com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get());
            if (content != null && content.draft() instanceof com.bmf.bmfstown.book.BookDraft.Idle idle
                    && !knowledge.hasReadSeed(idle.seed())) {
                return slot;
            }
        }
        return -1;
    }

    /** 单架取书：技能书优先（学识够才会到这），否则未读闲书；都没有 -1。 */
    private int pickSlot(ChiseledBookShelfBlockEntity shelf, Resident resident) {
        int skill = skillSlot(shelf, resident);
        return skill >= 0 ? skill : idleSlot(shelf, resident);
    }

    /** 离 from 最近的、有空位的书架（还书用）。 */
    private BlockPos nearestShelfWithSpace(ServerLevel level, Resident resident, BlockPos from) {
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        for (BlockPos pos : libraryShelves(level, resident)) {
            var shelf = (ChiseledBookShelfBlockEntity) level.getBlockEntity(pos);
            boolean hasSpace = false;
            for (int slot = 0; slot < shelf.getContainerSize(); slot++) {
                if (shelf.getItem(slot).isEmpty()) {
                    hasSpace = true;
                    break;
                }
            }
            if (!hasSpace) {
                continue;
            }
            double d = from.distSqr(pos);
            if (d < bestDist) {
                bestDist = d;
                best = pos;
            }
        }
        return best;
    }

    // ------------------------------------------------------------
    //  生命周期
    // ------------------------------------------------------------

    @Override
    public boolean canStart(Resident resident, ServerLevel level) {
        // 馆里得有书架且架上至少有一本"值得读"的书
        for (BlockPos pos : libraryShelves(level, resident)) {
            var shelf = (ChiseledBookShelfBlockEntity) level.getBlockEntity(pos);
            if (shelf != null && pickSlot(shelf, resident) >= 0) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean start(Resident resident, ServerLevel level) {
        if (this.phase != null) return false;
        if (pairedSlot >= 0) {
            origin = ReadingPlaces.source(resident, level, sourceShelf);
            return resident.blockPosition().closerThan(sourceShelf, 2.5D)
                    && prepareStand(resident, level, sourceShelf);
        }
        // 全馆仍先找技能书。一次遍历已有 WORK 范围，保留等距候选；不再为闲书重扫区域。
        var shelves = libraryShelves(level, resident);
        List<ReadingPlaces.Candidate> nearest = new ArrayList<>();
        for (boolean skill : new boolean[]{true, false}) {
            double bestDist = Double.MAX_VALUE;
            for (BlockPos pos : shelves) {
                if (!(level.getBlockEntity(pos) instanceof ChiseledBookShelfBlockEntity shelf)) continue;
                int slot = skill ? skillSlot(shelf, resident) : idleSlot(shelf, resident);
                if (slot < 0) continue;
                double distance = resident.blockPosition().distSqr(pos);
                if (distance > bestDist) continue;
                if (distance < bestDist) {
                    nearest.clear();
                    bestDist = distance;
                }
                long progress = skill ? resident.getKnowledge().progressOf(shelf.getItem(slot)
                        .get(com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get()).draft().bookId()) : 0;
                nearest.add(new ReadingPlaces.Candidate(pos, progress));
            }
            if (!nearest.isEmpty()) break;
        }
        if (nearest.isEmpty()) return false;
        BlockPos best = natural ? ReadingPlaces.choose(resident, level, nearest) : nearest.getFirst().pos();
        if (prepareStand(resident, level, best)) {
            this.origin = ReadingPlaces.source(resident, level, best);
            return true;
        }
        // 原架有人或靠不过去：在同一优先级内换架，不把闲书抢到技能书之前。
        var isSkill = skillSlot((ChiseledBookShelfBlockEntity) level.getBlockEntity(best), resident) >= 0;
        for (BlockPos other : shelves.stream().sorted(java.util.Comparator.comparingDouble(
                resident.blockPosition()::distSqr)).limit(8).toList()) {
            if (other.equals(best) || !(level.getBlockEntity(other) instanceof ChiseledBookShelfBlockEntity rack)
                    || (isSkill ? skillSlot(rack, resident) : idleSlot(rack, resident)) < 0) continue;
            if (prepareStand(resident, level, other)) {
                this.origin = ReadingPlaces.source(resident, level, other);
                return true;
            }
        }
        return false;
    }

    private boolean prepareStand(Resident resident, ServerLevel level, BlockPos shelf) {
        readingStand = LeisurePositions.byShelf(level, resident, shelf, null);
        if (readingStand == null) return false;
        readRoom = LeisurePositions.sharedRoom(level, resident, shelf, readingStand);
        if (readRoom == null) {
            LeisurePositions.release(level, resident, readingStand);
            return false;
        }
        sourceShelf = shelf;
        phase = Phase.WALK_TO_SHELF;
        standCheckAt = level.getGameTime() + 12;
        approachUntil = level.getGameTime() + 420;
        return true;
    }

    // 只用于活动阶段/场景核对，不是书架坐标，也不是书的保留权。
    BlockPos readingStand() { return readingStand; }

    boolean readingInPlace(Resident resident) {
        return isReading() && !settlingAtStand && stillHolding(resident)
                && readRoom != null && PlazaGatherActivity.containsResident(readRoom, resident)
                && LeisurePositions.arrived(resident, readingStand);
    }

    private NavOps.Nav approachStand(Resident resident, ServerLevel level) {
        long now = level.getGameTime();
        if (now >= standCheckAt) {
            standCheckAt = now + 12;
            readRoom = LeisurePositions.sharedRoom(level, resident, sourceShelf, readingStand);
            if (readRoom == null || !LeisurePositions.hold(level, resident, readingStand)) {
                LeisurePositions.release(level, resident, readingStand);
                readingStand = LeisurePositions.byShelf(level, resident, sourceShelf, readingStand);
                readRoom = LeisurePositions.sharedRoom(level, resident, sourceShelf, readingStand);
            }
        }
        if (readingStand == null || readRoom == null) return NavOps.Nav.STUCK;
        boolean arrived = LeisurePositions.arrived(resident, readingStand)
                && PlazaGatherActivity.containsResident(readRoom, resident)
                && NavOps.canInteract(resident, sourceShelf, 2.5);
        int distanceWithDetour = net.minecraft.util.Mth.ceil(Math.sqrt(
                resident.blockPosition().distSqr(readingStand))) + 10;
        int range = distanceWithDetour > resident.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.FOLLOW_RANGE)
                ? Math.min(96, distanceWithDetour) : 0;
        var nav = NavOps.approachWithRange(resident, readingStand, Speeds.normal(), arrived, range);
        if (nav != NavOps.Nav.STUCK) return nav;
        LeisurePositions.release(level, resident, readingStand);
        readingStand = LeisurePositions.byShelf(level, resident, sourceShelf, readingStand);
        readRoom = LeisurePositions.sharedRoom(level, resident, sourceShelf, readingStand);
        return readRoom == null ? NavOps.Nav.STUCK : NavOps.Nav.MOVING;
    }

    @Override
    public boolean tick(Resident resident, ServerLevel level) {
        if (advancing) return true;
        advancing = true;
        try {
            boolean running = switch (this.phase) {
                case WALK_TO_SHELF -> tickWalkToShelf(resident, level);
                case READ -> tickRead(resident, level);
                case DONE -> false;
            };
            if (!running) {
                phase = Phase.DONE;
                LeisurePositions.release(level, resident, readingStand);
            }
            return running;
        } finally {
            advancing = false;
        }
    }

    private boolean tickWalkToShelf(Resident resident, ServerLevel level) {
        // 申请回望时双手均空；之后新上手的物品来自其他行为，不是读档遗留的孤儿书。
        if (recallToken != 0 && (!resident.getMainHandItem().isEmpty() || !resident.getOffhandItem().isEmpty())) {
            cancelRecall(resident);
            return false;
        }
        if (!level.hasChunkAt(this.sourceShelf) || !(level.getBlockEntity(this.sourceShelf)
                instanceof ChiseledBookShelfBlockEntity shelf)) {
            cancelRecall(resident);
            return false; // 书架没了：本段换事
        }
        var nav = approachStand(resident, level);
        if (nav != NavOps.Nav.ARRIVED) {
            cancelRecall(resident);
            return nav != NavOps.Nav.STUCK && level.getGameTime() <= approachUntil;
        }
        resident.getLookControl().setLookAt(sourceShelf.getX() + .5, sourceShelf.getY() + .8,
                sourceShelf.getZ() + .5, 30F, 30F);
        // ---- 取书：走原版 removeItem（自带 updateState，架上外观同步）----
        // 到达时重选（书可能刚被别人取走/学成状态变了）
        int slot = pickSlot(shelf, resident);
        if (pairedSlot >= 0 && slot != pairedSlot) {
            if (slot < 0 || alternative(shelf, resident, slot) != pairedSlot) return false;
            slot = pairedSlot;
        }
        if (slot < 0) {
            cancelRecall(resident);
            return false; // 没书可取：本段换事
        }
        // 先重验可借槽。回望不预占、不移动物品；每次进入仍从上面重新选槽。
        if (waitForRecall(resident, level)) return true;
        // ---- 孤儿书回收（v0.10.4.1）：上次会话可能因存档/区块卸载中断，
        //      书滞留在主手（活动状态是瞬态的，装备却随实体落档）——
        //      开新一轮前先送回最近书架（架满进背包），绝不当成"原主手
        //      物品"在背包-主手之间无限流转（用户 21:16 报告的书滞留）----
        // 此刻正要取新书：手中若有残留必是上次中断的孤儿 → readingNow=false
        sweepOrphanBook(resident, level, false);
        ItemStack expected = shelf.getItem(slot).copy();
        this.heldBook = shelf.removeItem(slot, 1);
        if (heldBook.isEmpty()) return false;
        if (!ItemStack.isSameItemSameComponents(expected, heldBook)
                || !ReadingPlaces.atSource(origin, resident, level)) origin = null;
        borrowed = heldBook.copy();
        var content = this.heldBook.get(com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get());
        this.skillBookId = content == null ? null : content.draft().bookId();
        this.skillBook = this.skillBookId != null;
        // ---- 主手占用检查（决策 #49）：主手不空说明导演/行为正持有物品，
        //      本行为不抢手——直接放弃本次取书，书回架，什么都不挪动 ----
        if (!resident.getMainHandItem().isEmpty()) {
            shelf.setItem(slot, this.heldBook); // 放回（原版 setItem 校验标签+updateState）
            this.heldBook = ItemStack.EMPTY;
            return false;
        }
        resident.setItemInHand(InteractionHand.MAIN_HAND, this.heldBook);
        resident.getNavigation().stop();
        this.readTicksLeft = Config.LEISURE_IDLE_BOOK_READ.get();
        int sMin = Config.LEISURE_SESSION_MIN.get();
        int sMax = Math.max(sMin, Config.LEISURE_SESSION_MAX.get());
        this.sessionTicksLeft = sMin + resident.getRandom().nextInt(Math.max(1, sMax - sMin + 1));
        this.bubbleIn = 100 + resident.getRandom().nextInt(200);
        this.phase = Phase.READ;
        PreferenceActivities.observed(resident, PreferenceActivities.READING);
        return true;
    }

    private boolean waitForRecall(Resident resident, ServerLevel level) {
        if (recallToken != 0) {
            if (level.getGameTime() < recallUntil && LifeGestures.isActive(resident, recallToken)
                    && resident.getMainHandItem().isEmpty() && ReadingPlaces.atSource(origin, resident, level)
                    && recallShelf.equals(ReadingPlaces.priorShelf(resident, level, origin, false))) return true;
            cancelRecall(resident);
        }
        if (recallTried || !natural || pairedSlot >= 0) return false;
        recallTried = true;
        if (!resident.getMainHandItem().isEmpty() || !ReadingPlaces.atSource(origin, resident, level)) return false;
        recallShelf = ReadingPlaces.priorShelf(resident, level, origin, true);
        if (recallShelf == null) return false;
        recallToken = LifeGestures.tryRecall(resident, recallShelf);
        if (recallToken == 0) return false;
        recallUntil = level.getGameTime() + LifeGestures.duration(LifeGestures.RECALL);
        ReadingPlaces.markRecall(resident, level, origin);
        return true;
    }

    private void cancelRecall(Resident resident) {
        if (recallToken != 0) LifeGestures.cancelRecall(resident, recallToken);
        recallToken = 0;
    }

    private boolean stillHolding(Resident resident) {
        return !heldBook.isEmpty() && resident.getMainHandItem() == heldBook
                && ItemStack.isSameItemSameComponents(heldBook, borrowed);
    }

    private boolean tickRead(Resident resident, ServerLevel level) {
        if (!stillHolding(resident)) return finishReading(resident, level);
        if (!level.hasChunkAt(sourceShelf) || !(level.getBlockEntity(sourceShelf)
                instanceof ChiseledBookShelfBlockEntity)) return finishReading(resident, level);
        var nav = approachStand(resident, level);
        if (nav != NavOps.Nav.ARRIVED) {
            if (!settlingAtStand) {
                settlingAtStand = true;
                approachUntil = level.getGameTime() + 100;
            }
            return nav == NavOps.Nav.STUCK || level.getGameTime() > approachUntil
                    ? finishReading(resident, level) : true;
        }
        settlingAtStand = false;
        (skillBook ? LeisureIcon.STUDY : LeisureIcon.READ).signal(resident);
        if (origin != null && !origin.zone().contains(resident.blockPosition())) origin = null;
        resident.getNavigation().stop(); // 站着看书（用户定稿：先做成就不动）
        // ---- 看书气泡：偶尔浮一句（闲书=词位动态补全；技能书=书名感慨）----
        if (this.bubbleIn > 0 && --this.bubbleIn == 0) sayBookLine(resident);
        // ---- 段限制（对两类书都生效；闲书 600t 必在段内读完，先到先结算）----
        if (--this.sessionTicksLeft <= 0) {
            return finishReading(resident, level); // 段到：还书（技能书进度已落档，不结算）
        }
        if (this.skillBook) {
            // ---- 技能书：逐 tick 累计（批注本 1.5 倍速），学成即结算 ----
            double gain = this.heldBook.get(com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get())
                    .annotated() ? 1.5D : 1.0D;
            if (ReadingCompletion.advanceSkillBook(resident, level, this.skillBookId, gain)) {
                ReadingPlaces.completed(resident, level, origin, "skill:" + skillBookId);
                return finishReading(resident, level);
            }
            return true; // 没读完：继续读到窗口关闭（进度已按 tick 落档）
        }
        // ---- 闲书：倒计时读完结算 ----
        if (--this.readTicksLeft > 0) {
            return true;
        }
        var content = this.heldBook.get(com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get());
        if (content != null && content.draft() instanceof com.bmf.bmfstown.book.BookDraft.Idle idle) {
            int mood = Config.LEISURE_MOOD_BONUS.get();
            if (content.annotated()) {
                mood = Math.max(1, Math.round(mood * 1.5F)); // 批注本 1.5 倍（+5 → +8）
            }
            ReadingCompletion.finishIdleBook(resident, level, idle.seed(), mood);
            ReadingPlaces.completed(resident, level, origin, "idle:" + idle.seed());
        }
        return finishReading(resident, level);
    }

    /**
     * 收尾一条直线（结算已由调用方完成，这里只管还书）：
     * 清主手 → 把书放进<b>离他最近的书架空位</b>（就地入架，不寻路）→
     * 全满 → 书进背包（用户定稿的兜底）。主手之后放什么，交 HandDirector。
     */
    private boolean finishReading(Resident resident, ServerLevel level) {
        phase = Phase.DONE;
        // 不清别人的占手物品，不把已被其他入口移走的书重新造出一本。
        if (!stillHolding(resident)) {
            heldBook = ItemStack.EMPTY;
            return false;
        }
        ItemStack book = heldBook;
        resident.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        // 2. 最近的书架空位就地入架（原版 setItem 校验 bookshelf_books + updateState）
        boolean placed = false;
        BlockPos target = nearestShelfWithSpace(level, resident, resident.blockPosition());
        if (target != null && level.getBlockEntity(target)
                instanceof ChiseledBookShelfBlockEntity shelf) {
            for (int slot = 0; slot < shelf.getContainerSize(); slot++) {
                if (shelf.getItem(slot).isEmpty()) {
                    shelf.setItem(slot, book);
                    placed = !shelf.getItem(slot).isEmpty();
                    break;
                }
            }
        }
        // 3. 全满：留身上（用户定稿的兜底）——打日志以便与孤儿书区分
        if (!placed) {
            resident.getInventory().addItem(book);
            com.bmf.bmfstown.BmfTown.LOGGER.info("[BmfTown][休闲] {} 所在位置书架全满，一本 {} 暂留身上",
                    resident.getName().getString(), book.getItem().toString());
        }
        this.heldBook = ItemStack.EMPTY;
        return false; // 活动结束
    }

    static boolean mayComment(Resident resident, long now, String book) {
        var data = resident.getPersistentData();
        if (!data.contains("bmfstown:reading_comment")) return true;
        long age = now - data.getLong("bmfstown:reading_comment");
        return age < 0 || age >= (book.equals(data.getString("bmfstown:last_book")) ? 24000 : 1200);
    }

    private static void comment(Resident resident, long now, String book, Component line) {
        if (!com.bmf.bmfstown.social.DialogEngine.sayOrdinary(resident, line)) return;
        resident.getPersistentData().putLong("bmfstown:reading_comment", now);
        resident.getPersistentData().putString("bmfstown:last_book", book);
    }

    /** 看书气泡：闲书按书名词位填台词；技能书对着书名感慨。 */
    private void sayBookLine(Resident resident) {
        var content = this.heldBook.get(com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get());
        if (content == null) {
            return;
        }
        long now = resident.level().getGameTime();
        String book = content.draft() instanceof com.bmf.bmfstown.book.BookDraft.Idle novel
                ? "idle:" + novel.seed() : content.draft().bookId();
        if (book == null || !mayComment(resident, now, book)) return;
        // 只尝试一次；部分读者说说自己的阅读状态，不剧透、也不假装已经读完。
        if (Math.floorMod(resident.getUUID().hashCode() ^ book.hashCode(), 4) == 0) {
            int focus = resident.axisValue(com.bmf.bmfstown.entity.profile.PersonalityAxis.FOCUS);
            int line = focus < 40 ? 0 : focus > 60 ? 1 : 2;
            comment(resident, now, book, Component.translatable("dialog.bmfstown.reading.pause." + line));
            return;
        }
        if (!(content.draft() instanceof com.bmf.bmfstown.book.BookDraft.Idle idle)) {
            // 技能书：书名感慨（登记表 lang 键嵌套解析）
            String id = content.draft().bookId();
            if (id != null) {
                Component line = Component.translatable("dialog.bmfstown.reading.study",
                        Component.translatable("book.bmfstown.special." + id + ".name"));
                comment(resident, now, book, line);
            }
            return;
        }
        var words = com.bmf.bmfstown.book.BookLexicon.deconstruct(idle.seed());
        Component line = switch (words.template()) {
            case 0 -> Component.translatable("dialog.bmfstown.reading.line.0",
                    words.word(0), words.word(1));
            case 1 -> Component.translatable("dialog.bmfstown.reading.line.1",
                    words.word(0), words.word(1));
            case 2 -> Component.translatable("dialog.bmfstown.reading.line.2",
                    words.word(0));
            case 3 -> Component.translatable("dialog.bmfstown.reading.line.3",
                    words.word(0), words.word(1));
            case 4 -> Component.translatable("dialog.bmfstown.reading.line.4",
                    words.word(0), words.word(1));
            default -> Component.translatable("dialog.bmfstown.reading.line.5",
                    words.word(0), words.word(1), words.word(2));
        };
        comment(resident, now, book, line);
    }

    /**
     * 孤儿书清扫（v0.12.1 根治"书留在手里"）：任何路径漏掉还书
     * （抢占时序/区块卸载/未知中断），这道网都会在数秒内把书送回书架
     * （架满进背包）。{@code readingNow} = 该镇民当前正在阅读——是则跳过
     * （阅读中的书本来就该在手里）。由 Resident.customServerAiStep 周期调用。
     */
    public static void sweepOrphanBook(Resident resident, ServerLevel level, boolean readingNow) {
        if (readingNow) {
            return;
        }
        ItemStack orphan = resident.getMainHandItem();
        if (orphan.isEmpty()
                || orphan.get(com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get()) == null) {
            return;
        }
        boolean shelved = false;
        BlockPos orphanTarget = nearestShelfStatic(level, resident);
        if (orphanTarget != null && level.getBlockEntity(orphanTarget)
                instanceof ChiseledBookShelfBlockEntity orphanShelf) {
            for (int os = 0; os < orphanShelf.getContainerSize(); os++) {
                if (orphanShelf.getItem(os).isEmpty()) {
                    orphanShelf.setItem(os, orphan);
                    shelved = !orphanShelf.getItem(os).isEmpty();
                    break;
                }
            }
        }
        if (!shelved) {
            resident.getInventory().addItem(orphan);
        }
        resident.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        com.bmf.bmfstown.BmfTown.LOGGER.info("[BmfTown][休闲] {} 回收了手中滞留的书（清扫网）",
                resident.getName().getString());
    }

    /** 静态版最近有空位书架（清扫网用）：扫该镇民所属城镇工坊区的雕纹书架。 */
    private static BlockPos nearestShelfStatic(ServerLevel level, Resident resident) {
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        var townId = resident.getIdentity().townId();
        if (townId == null) {
            return null;
        }
        var town = com.bmf.bmfstown.town.TownSaveData.get(level).findTown(townId.toString());
        if (town == null) {
            return null;
        }
        for (com.bmf.bmfstown.town.TownZone zone : town.zones(com.bmf.bmfstown.town.TownWandMode.WORK)) {
            for (BlockPos pos : com.bmf.bmfstown.town.TownZone.iterate(zone)) {
                if (!level.hasChunkAt(pos) || !(level.getBlockEntity(pos) instanceof ChiseledBookShelfBlockEntity shelf)) {
                    continue;
                }
                boolean hasSpace = false;
                for (int slot = 0; slot < shelf.getContainerSize(); slot++) {
                    if (shelf.getItem(slot).isEmpty()) {
                        hasSpace = true;
                        break;
                    }
                }
                if (!hasSpace) {
                    continue;
                }
                double d = resident.blockPosition().distSqr(pos);
                if (d < bestDist) {
                    bestDist = d;
                    best = pos.immutable();
                }
            }
        }
        return best;
    }

    /** 是否正处于阅读中（书在手里）——孤儿清扫的守卫用。 */
    public boolean isReading() {
        return this.phase == Phase.READ;
    }

    TownZone readingRoom(Resident resident, ServerLevel level) {
        return readingInPlace(resident) && ReadingPlaces.atSource(origin, resident, level)
                ? origin.zone() : null;
    }

    boolean readingAt(Resident resident, BlockPos shelf) {
        return pairedSlot >= 0 && shelf.equals(sourceShelf) && readingInPlace(resident);
    }

    @Override
    public void abort(Resident resident, ServerLevel level) {
        // 被打断（天黑/开饭/上班）：当场还书、不结算——绝不占着书过夜。
        // 技能书的进度已逐 tick 落档（KnowledgeState），下次接着读。
        if (this.phase == Phase.READ) {
            finishReading(resident, level);
        }
        resident.getNavigation().stop();
        LeisurePositions.release(level, resident, readingStand);
        cancelRecall(resident);
        this.phase = Phase.DONE;
        this.heldBook = ItemStack.EMPTY;
    }
}
