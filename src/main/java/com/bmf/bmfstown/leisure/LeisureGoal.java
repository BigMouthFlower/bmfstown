package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.EverydayTemperament;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.Util;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.ai.goal.Goal;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

/**
 * 休闲决策器：空闲的镇民依社交倾向从能启动的活动中挑一件事做。
 * 一段结束后随机停歇，再做决定。作息每 tick 复查。
 *
 * <p><b>窗口口径（全部 dayTime 世界时间）</b>：
 * <ul>
 *   <li>夜间（睡觉窗口）绝不休闲——被叫醒也只会干等或自然游走（用户 23:39
 *       定稿：闲事不得与睡觉竞争）；</li>
 *   <li>无业：白天醒着即可；</li>
 *   <li>簿记员：无班表，白天可休闲（带路差事优先级更高，会打断）；</li>
 *   <li>工人/学者：非工作日全天；工作日仅上班前+下班后；</li>
 *   <li>战士跟随/站岗：不休闲（守夜/守岗）。</li>
 * </ul>
 * 选中闲逛时由居民原有的游走 Goal 接管。停歇和闲逛时长走游戏刻，作息窗口走世界时间。
 */
public class LeisureGoal extends Goal {
    private static final int SPAR_QUEUE_TICKS = 300;

    private final Resident resident;
    @javax.annotation.Nullable
    private LeisureActivity current;
    private TavernSong tavernChorus;
    private FriendOuting queuedOuting;
    private EmpathyVisit queuedCompany;
    private long companyRetry;

    /** Called once, after a new negative emote really became visible. No per-tick mood search. */
    public void noticeDistress(ServerLevel level) {
        EmpathyVisit.notice(resident, level);
    }

    boolean freeForCompany(ServerLevel level) {
        return level.getGameTime() >= companyRetry && current == null
                && !hasQueuedLeisure() && watchSafe(level) && !RoadGreeting.occupied(resident);
    }

    void requestCompany(EmpathyVisit visit, long retryAt) {
        queuedCompany = visit;
        companyRetry = retryAt;
    }
    private SparringAudience.Watch queuedWatch;
    private long watchExpires;
    private FriendOuting sharedVisit;
    private long nextOuting;
    private SocialTest requestedTestActivity;
    private PlazaGatherActivity requestedSparPlaza;
    private long testRequestExpires;
    private int breakCooldown;
    private long nextPublicOpportunity;
    private long wanderObservationUntil = Long.MIN_VALUE;
    private long wanderSegmentStarted = Long.MIN_VALUE;
    private long observedStroll = Long.MIN_VALUE;
    private long strollUntil;
    private LeisureIcon signal;
    private long signalledAt = Long.MIN_VALUE;
    private long waitStarted = Long.MIN_VALUE;

    // One local heartbeat per actual activity. The teacher may tick just before or after the reader.
    void signal(LeisureIcon icon, long now) {
        if (signal == LeisureIcon.LEARN && (icon == LeisureIcon.READ || icon == LeisureIcon.STUDY)
                && signalledAt >= now - 1 && signalledAt <= now) return;
        if (icon == LeisureIcon.WAIT) {
            if (signalledAt < now - 1 || signal != icon) waitStarted = now;
        }
        signal = icon;
        signalledAt = now;
    }

    public void updateIcon(long now) {
        if (signal == null && resident.leisureIcon() == 0) return;
        if (signalledAt < now - 1 || signalledAt > now || resident.isSleeping() || resident.isOnFire()
                || resident.hurtTime > 0 || resident.getTarget() != null || resident.isRemoved() || resident.isNoAi()) {
            resetIcon();
            return;
        }
        // Do not oscillate when the leading walker only pauses to take one step.
        if (signal == LeisureIcon.WAIT && now - waitStarted < 5) return;
        if (signal != null) {
            long stamp = resident.leisureIcon();
            long age = now - (stamp >>> 8);
            if (!signal.matches(stamp) || age < 0 || age >= 960)
                resident.setLeisureIcon(signal.stamp(now));
        }
    }

    public void resetIcon() {
        signal = null;
        signalledAt = Long.MIN_VALUE;
        resident.setLeisureIcon(0L);
    }
    private final RandomSource random = RandomSource.create();

    public LeisureGoal(Resident resident) {
        this.resident = resident;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    // ------------------------------------------------------------
    //  窗口判定
    // ------------------------------------------------------------

    /** Active jobs own navigation at higher priority. A vacant job does not suppress leisure. */
    private boolean windowOpen(ServerLevel level) {
        // 夜间（睡觉窗口，含晨夜轴偏移）绝不休闲——被叫醒的村民干等或自然游走，不去图书馆
        if (this.resident.isNightForMe(level)) {
            return false;
        }
        if (this.resident.isSleepRoutineActive()
                || this.resident.isForaging()
                || this.resident.getBookkeeperFindTarget() != null) {
            return false;
        }
        if (com.bmf.bmfstown.entity.WarriorDuty.active(this.resident)) {
            return false; // 战士工作中：守夜/守岗
        }
        return !this.resident.hasLeisureBlockingWork();
    }

    // ------------------------------------------------------------
    //  Goal 生命周期
    // ------------------------------------------------------------

    @Override
    public boolean canUse() {
        if (com.bmf.bmfstown.entity.WarriorDuty.active(this.resident)) return false;
        // 城外回城期间挂起（2026-11-19 #91b）：散步等活动会跟回城抢导航
        if (this.resident.jobSuspended()) {
            return false;
        }
        ServerLevel level = this.resident.level() instanceof ServerLevel sl ? sl : null;
        if (level == null) {
            return false;
        }
        if (resident.getIdentity().isForeignVisitor()) {
            if (!guestFree(level))return false;
            if (breakCooldown>0){breakCooldown--;return false;}
            if (current!=null){current.abort(resident,level);current=null;}
            // Use the ordinary choice order, personality bias, cooldown and activity implementations.
            // tryStart's visitor filter gates activities before any local library/cellar/estate is queried.
            if(!choose(resident.axisValue(PersonalityAxis.SOCIAL),random,c->c.start().test(this,level)))breakCooldown=randomBreak();
            return current!=null;
        }
        if (queuedOuting != null) {
            var outing = queuedOuting;
            queuedOuting = null;
            if (outing.awaiting(level.getGameTime()) && availableDuringOuting(level) && current == null) {
                beginOuting(outing);
                return true;
            }
            outing.cancel();
        }
        if (this.requestedSparPlaza != null) {
            PlazaGatherActivity plaza = this.requestedSparPlaza;
            boolean expired = level.getGameTime() > this.testRequestExpires;
            this.requestedSparPlaza = null;
            if (!expired && windowOpen(level) && this.current == null
                    && plaza.hasLiveReservation() && tryStart(plaza, level)) {
                return true;
            }
            plaza.traceTest(this.resident, expired ? "预约过期，未能开始赴约"
                    : plaza.hasLiveReservation() ? "当前无法开始赴约" : "对方已取消，未能开始赴约");
            plaza.cancelSparring();
        }
        if (this.requestedTestActivity != null) {
            SocialTest test = this.requestedTestActivity;
            this.requestedTestActivity = null;
            if (level.getGameTime() <= this.testRequestExpires && windowOpen(level)
                    && this.current == null && tryStart(testActivity(test), level)) {
                return true;
            }
            if (test == SocialTest.CAMPFIRE) {
                com.bmf.bmfstown.BmfTown.LOGGER.info("[围火测试] {} 排队后未启动，已过期 {}，仍在休闲窗口 {}",
                        this.resident.getName().getString(), level.getGameTime() > this.testRequestExpires,
                        windowOpen(level));
            }
        }
        if (queuedWatch != null) {
            var watch = queuedWatch;
            queuedWatch = null;
            if (current == null && level.getGameTime() <= watchExpires && tryStart(watch, level)) return true;
            // An unstarted spectator does not own navigation. Never stop an unrelated goal here.
            watch.withdraw(this.resident, level);
        }
        if (queuedCompany != null) {
            var visit = queuedCompany;
            queuedCompany = null;
            if (current == null && visit.awaiting(level) && tryStart(visit, level)) return true;
            visit.cancel();
        }
        if (this.breakCooldown > 0) {
            this.breakCooldown--;
            return false;
        }
        if (!windowOpen(level)) {
            return false;
        }
        if (this.current != null) {
            // 上次竞争落选的残留活动：优先级竞争失败后 Goal 没跑起来，
            // 旧的 start 残留（寻路等）在这里补 abort，绝不带着旧状态开新段
            this.current.abort(this.resident, level);
            clearSharedVisit();
            this.current = null;
        }
        return pick(level);
    }

    private boolean guestFree(ServerLevel level){
        var host=com.bmf.bmfstown.town.GuestStay.leisureHost(level,resident);
        return host!=null && host.containsEntity(resident.blockPosition()) && !resident.isSleeping()
                && !resident.isUsingItem() && !resident.isUnderThreat() && windowOpen(level)
                && !(com.bmf.bmfstown.town.GuestStay.scholarlyShift(level,resident)
                         && com.bmf.bmfstown.town.ForeignVisits.libraryOpen(level,host.id())
                         && !host.zones(TownWandMode.WORK).isEmpty());
    }

    @Override
    public boolean canContinueToUse() {
        if(resident.getIdentity().isForeignVisitor() && (!(resident.level() instanceof ServerLevel level)||!guestFree(level)))return false;
        if (startedOnWorkBreak && (!(this.resident.level() instanceof ServerLevel level)
                || !this.resident.isGoofingOff(level))) return false;
        if (com.bmf.bmfstown.entity.WarriorDuty.active(this.resident)) return false;
        if (this.current instanceof TavernVisitActivity && isPerformingTavernSong()) {
            return true;
        }
        // 城外回城期间挂起（2026-11-19 #91b）
        if (this.resident.jobSuspended()) {
            return false;
        }
        ServerLevel level = this.resident.level() instanceof ServerLevel sl ? sl : null;
        if (level == null || this.current == null || !windowOpen(level)) {
            return false; // 窗口关闭 → stop() → abort（还书等当场收尾）
        }
        return true;
    }

    /** 活动是否仍在进行（stop 兜底用）。 */
    boolean hasCurrent() {
        return this.current != null;
    }

    /** 是否正在阅读（书在手里）——孤儿书清扫网的守卫。 */
    /** A periodic empty-workplace probe should not restart a real leisure activity. */
    public boolean isInLeisureActivity() {
        return this.current != null;
    }

    public boolean isReadingNow() {
        return this.current instanceof LibraryReadActivity a && a.isReading();
    }

    public enum SocialTest {
        PLAZA, TALK, SPAR, CAMPFIRE, READ, TEACH, SONG
    }

    public enum TestResult {
        STARTED, QUEUED, UNAVAILABLE, BUSY, CONDITIONS
    }

    /** 管理员选定下一段活动，仍由 GoalSelector 获取 MOVE/LOOK 后推进。 */
    public TestResult requestSocialTest(SocialTest test, ServerLevel level) {
        if (!availableForSocialTest(level)) {
            return TestResult.UNAVAILABLE;
        }
        switch (test) {
            case SPAR -> {
                return TestResult.CONDITIONS; // 配对入口一次预订两个人。
            }
            case TALK -> {
                if (!(this.current instanceof PlazaGatherActivity plaza)) {
                    return TestResult.CONDITIONS;
                }
                return plaza.testTalk(this.resident, level) ? TestResult.STARTED : TestResult.CONDITIONS;
            }
            case SONG -> {
                if (this.current instanceof TavernVisitActivity tavern) {
                    return tavern.testSong(this.resident, level);
                }
            }
            default -> {
            }
        }
        if (this.current != null || hasQueuedOuting() || hasPendingSocialTest(level.getGameTime())) {
            return TestResult.BUSY;
        }
        if (!testActivity(test).canStart(this.resident, level)) {
            return TestResult.CONDITIONS;
        }
        this.requestedTestActivity = test;
        this.testRequestExpires = level.getGameTime() + 40;
        return TestResult.QUEUED;
    }

    private boolean availableForSocialTest(ServerLevel level) {
        return !this.resident.getIdentity().isForeignVisitor() && this.resident.isAlive()
                && !this.resident.isNoAi() && !this.resident.jobSuspended() && windowOpen(level);
    }

    private boolean hasPendingSocialTest(long now) {
        if (now > this.testRequestExpires) {
            this.requestedTestActivity = null;
            if (this.requestedSparPlaza != null) {
                this.requestedSparPlaza.cancelSparring();
                this.requestedSparPlaza = null;
            }
        }
        return this.requestedTestActivity != null || this.requestedSparPlaza != null;
    }

    /** 两位镇民共用一个比武对象，到齐前只运行普通广场寻路。 */
    public static boolean requestSparTest(Resident first, Resident second, ServerLevel level) {
        long day = TownCalendar.absoluteDay(level);
        if (first == second || first.level() != level || second.level() != level
                || !Resident.isSameTown(first, second) || !Sparring.eligible(first, day) || !Sparring.eligible(second, day)) {
            return false;
        }
        var town = first.boundTown();
        if (town == null) {
            return false;
        }
        var firstGoal = first.getLeisureGoal();
        var secondGoal = second.getLeisureGoal();
        var plazas = town.zones(TownWandMode.PLAZA).stream().sorted(Comparator.comparingDouble(zone -> {
            var center = PlazaGatherActivity.center(zone);
            return center.distSqr(first.blockPosition()) + center.distSqr(second.blockPosition());
        })).toList();
        for (TownZone zone : plazas) {
            var firstPlaza = firstGoal.planSparPlaza(level, zone);
            if (firstPlaza == null) {
                continue;
            }
            var secondPlaza = secondGoal.planSparPlaza(level, zone);
            if (secondPlaza != null) {
                long now = level.getGameTime();
                long gatherUntil = now + SPAR_QUEUE_TICKS + Math.max(firstPlaza.walkLimit(), secondPlaza.walkLimit());
                var bout = Sparring.afterArrival(first, second, gatherUntil);
                firstGoal.reserveSparPlaza(firstPlaza, bout, now);
                secondGoal.reserveSparPlaza(secondPlaza, bout, now);
                return true;
            }
        }
        return false;
    }

    private PlazaGatherActivity planSparPlaza(ServerLevel level, TownZone zone) {
        if (!availableForSocialTest(level) || hasQueuedOuting() || hasPendingSocialTest(level.getGameTime())) {
            return null;
        }
        if (this.current instanceof PlazaGatherActivity plaza) {
            return plaza.canReserveSpar(this.resident, level, zone) ? plaza : null;
        }
        var plaza = new PlazaGatherActivity(zone);
        return this.current == null && plaza.prepareSparApproach(this.resident, level) ? plaza : null;
    }

    private void reserveSparPlaza(PlazaGatherActivity plaza, Sparring bout, long now) {
        plaza.joinSparring(bout);
        if (this.current != plaza) {
            this.requestedSparPlaza = plaza;
            this.testRequestExpires = now + SPAR_QUEUE_TICKS;
        }
    }

    /** 测试赴约可以接管普通闲逛，工作、避险等更高优先级行为仍照常。 */
    public boolean hasQueuedSpar() {
        return this.requestedSparPlaza != null && this.resident.level().getGameTime() <= this.testRequestExpires
                && this.requestedSparPlaza.hasLiveReservation();
    }

    /** 普通闲逛应让位给有效预约，工作、避险和正常作息仍会抢占。 */
    public boolean hasQueuedLeisure() {
        long now = resident.level().getGameTime();
        return hasQueuedSpar() || hasQueuedOuting()
                || queuedCompany != null && resident.level() instanceof ServerLevel l && queuedCompany.awaiting(l)
                || queuedWatch != null && now <= watchExpires && queuedWatch.pending(now);
    }

    boolean watchSafe(ServerLevel level) {
        return sharedVisit == null && !hasQueuedOuting() && !hasPendingSocialTest(level.getGameTime())
                && availableDuringOuting(level) && !resident.isPublicWatchUnsafe() && resident.getTarget() == null
                && !isPerformingTavernSong();
    }

    boolean mayNoticeBout(ServerLevel level, TownZone zone) {
        if (queuedWatch != null || !watchSafe(level)) return false;
        if (current instanceof PlazaGatherActivity plaza) return plaza.mayWatch(resident, level, zone);
        return current == null && (resident.isFreeStrolling()
                || level.getGameTime() < wanderObservationUntil && resident.getNavigation().isDone());
    }

    void offerWatch(ServerLevel level, SparringAudience.Watch watch) {
        if (current instanceof PlazaGatherActivity plaza) {
            plaza.observe(resident, level, watch);
        } else {
            queuedWatch = watch;
            watchExpires = level.getGameTime() + 20;
        }
    }

    boolean watchingNow(SparringAudience.Watch watch, ServerLevel level) {
        return (current == watch || current instanceof PlazaGatherActivity plaza
                && plaza.watching(watch, level.getGameTime())) && watchSafe(level);
    }

    private boolean hasQueuedOuting() {
        return queuedOuting != null && queuedOuting.awaiting(resident.level().getGameTime());
    }

    boolean availableDuringOuting(ServerLevel level) {
        return !resident.isPassenger() && eligibleForVisit(level);
    }

    // 围火、酒馆的正常座位也是载具，交接后由具体活动核验座位身份。
    boolean eligibleForVisit(ServerLevel level) {
        return resident.level() == level && !resident.isRemoved() && resident.isAlive()
                && !resident.isNoAi() && !resident.isSleeping()
                && !resident.isUnderThreat() && resident.hurtTime == 0 && !resident.isOnFire()
                && !resident.getIdentity().isForeignVisitor() && !resident.jobSuspended() && windowOpen(level);
    }

    boolean availableForOuting(ServerLevel level) {
        return current == null && !hasQueuedLeisure() && level.getGameTime() >= nextOuting
                && !hasPendingSocialTest(level.getGameTime()) && availableDuringOuting(level);
    }

    void reserveOuting(FriendOuting outing, long retry) {
        if (outing.inviter(resident)) beginOuting(outing);
        else queuedOuting = outing;
        nextOuting = retry;
    }

    void beginOuting(FriendOuting outing) {
        if (!outing.start(resident, (ServerLevel) resident.level())) {
            outing.cancel();
            return;
        }
        current = outing;
        wanderObservationUntil = Long.MIN_VALUE;
    }

    void arriveTogether(LeisureActivity activity) {
        clearSharedVisit();
        current = activity;
    }

    void shareVisit(FriendOuting outing) {
        sharedVisit = outing;
    }

    boolean sharingVisit(FriendOuting outing) {
        return sharedVisit == outing;
    }

    private void clearSharedVisit() {
        if (sharedVisit != null) {
            sharedVisit.cancel();
            sharedVisit = null;
        }
    }

    boolean hasSparReservation(Sparring bout, long now) {
        return this.current instanceof PlazaGatherActivity plaza && plaza.waitingFor(bout)
                || this.requestedSparPlaza != null && now <= this.testRequestExpires
                        && this.requestedSparPlaza.waitingFor(bout);
    }

    private static LeisureActivity testActivity(SocialTest test) {
        return switch (test) {
            case PLAZA -> new PlazaGatherActivity();
            case CAMPFIRE -> new CampfireRestActivity(true);
            case READ -> new LibraryReadActivity();
            case TEACH -> new TeachKnowledgeActivity();
            case SONG -> new TavernVisitActivity(true);
            default -> throw new IllegalArgumentException("No queued activity for " + test);
        };
    }

    /** 仅供两轮问答比较活动身份，不能跨离场和重新入场补答。 */
    LeisureActivity currentVisit() {
        return this.current;
    }

    boolean gatheringIn(TownZone zone) {
        return this.current instanceof PlazaGatherActivity activity && activity.gatheringIn(zone);
    }

    boolean gatheringIn(TownZone zone, long tick) {
        return this.current instanceof PlazaGatherActivity activity && activity.gatheringIn(zone, tick);
    }

    TownZone openPlaza(long tick) {
        return this.current instanceof PlazaGatherActivity plaza ? plaza.openPlaza(tick) : null;
    }

    public boolean isSparring() {
        return this.current instanceof PlazaGatherActivity activity && activity.isSparring();
    }

    void joinSparring(Sparring bout) {
        if (this.current instanceof PlazaGatherActivity activity) {
            activity.joinSparring(bout);
        }
    }

    boolean isSinging() {
        return this.current instanceof TavernVisitActivity activity && activity.isSinging();
    }

    boolean isSingingIn(com.bmf.bmfstown.town.TownZone zone) {
        return this.current instanceof TavernVisitActivity activity && activity.isSingingIn(zone);
    }

    public boolean isPerformingTavernSong() {
        return isFollowingTavernSong()
                || this.current instanceof TavernVisitActivity activity && activity.holdsSinger(this.resident);
    }

    boolean isFollowingTavernSong() {
        return this.tavernChorus != null && this.tavernChorus.holds(this.resident);
    }

    void joinTavernChorus(TavernSong song) {
        this.tavernChorus = song;
    }

    void leaveTavernChorus(TavernSong song) {
        if (this.tavernChorus == song) {
            this.tavernChorus = null;
        }
    }

    boolean startTavernSong(Resident resident, ServerLevel level, TavernSong.Rules rules, int chance) {
        return this.current instanceof TavernVisitActivity activity
                && activity.startSong(resident, level, rules, chance);
    }

    boolean sitAtCampfire(ServerLevel level, int minTicks, int maxTicks) {
        return this.current instanceof CampfireRestActivity activity
                && activity.takeSeat(this.resident, level, minTicks, maxTicks);
    }

    public void interruptCampfire() {
        if (this.current instanceof CampfireRestActivity) {
            stop();
        }
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    private boolean startedOnWorkBreak;

    @Override
    public void start() {
        startedOnWorkBreak = this.resident.level() instanceof ServerLevel level
                && this.resident.isGoofingOff(level);
    }

    @Override
    public void stop() {
        startedOnWorkBreak = false;
        clearSharedVisit();
        if (this.current != null) {
            ServerLevel level = this.resident.level() instanceof ServerLevel sl ? sl : null;
            if (level != null) {
                if (this.current instanceof CampfireRestActivity campfire) {
                    campfire.interrupted(this.resident);
                }
                if (this.current instanceof PlazaGatherActivity plaza) {
                    plaza.traceTest(this.resident, "休闲被其他行为打断");
                }
                this.current.abort(this.resident, level);
            }
            this.current = null;
        }
        this.breakCooldown = this.randomBreak();
    }

    @Override
    public void tick() {
        ServerLevel level = this.resident.level() instanceof ServerLevel sl ? sl : null;
        if (level == null || this.current == null) {
            return;
        }
        var shared = sharedVisit;
        if (!this.current.tick(this.resident, level)) {
            // 活动完成：段间歇后重新决策
            clearSharedVisit();
            this.current = null;
            this.breakCooldown = this.randomBreak();
        } else if (shared != null && shared == sharedVisit && !shared.observeVisit(resident, level)) {
            clearSharedVisit();
        }
    }

    // ------------------------------------------------------------
    //  决策：动态活动池随机
    // ------------------------------------------------------------

    enum Setting { QUIET, MIXED, PUBLIC }
    record Choice(Setting setting, BiPredicate<LeisureGoal, ServerLevel> start) {}
    private static final List<Choice> CHOICES = List.of(
            new Choice(Setting.MIXED, (goal, level) -> Config.LEISURE_LIBRARY_CHANCE.get() > 0
                    && goal.tryStartLibrary(level)),
            new Choice(Setting.PUBLIC, (goal, level) -> Config.TAVERN_VISIT_CHANCE.get() > 0
                    && goal.tryStart(new TavernVisitActivity(), level)),
            new Choice(Setting.PUBLIC, (goal, level) -> Config.PLAZA_WEIGHT.get() > 0
                    && goal.tryStart(new PlazaGatherActivity(), level)),
            new Choice(Setting.PUBLIC, (goal, level) -> Config.LEISURE_CAMPFIRE_ENABLED.get()
                    && goal.tryStart(new CampfireRestActivity(), level)),
            new Choice(Setting.MIXED, (goal, level) -> goal.tryStart(new com.bmf.bmfstown.pet.PetActivity(), level)),
            new Choice(Setting.QUIET, (goal, level) -> Config.LEISURE_WANDER_CHANCE.get() > 0
                    && goal.wanderOff(level)),
            new Choice(Setting.QUIET, (goal, level) -> Config.LEISURE_WANDER_CHANCE.get() > 0
                    && goal.tryStart(new QuietObservation(), level)));

    private boolean pick(ServerLevel level) {
        // Preserve the old choice distribution and RNG stream for everyone without this book.
        if (com.bmf.bmfstown.book.KnowledgeBooks.equipped(resident,com.bmf.bmfstown.book.KnowledgeBooks.PRACTICE)
                && random.nextInt(4)==0 && tryStart(new SkillPracticeActivity(),level)) return true;
        if (level.getGameTime() >= nextOuting) {
            if (FriendOuting.seek(resident, level)) return true;
            nextOuting = level.getGameTime() + FriendOuting.SEARCH_INTERVAL;
        }
        if (level.getGameTime() >= this.nextPublicOpportunity) {
            this.nextPublicOpportunity = level.getGameTime() + 200;
            if (Config.PLAZA_WEIGHT.get() > 0) {
                var nearby = PlazaGatherActivity.joinNearby(this.resident, level, TownCalendar.absoluteDay(level));
                if (nearby != null && tryStart(nearby, level)) return true;
            }
            if (Config.LEISURE_CAMPFIRE_ENABLED.get() && current == null && availableDuringOuting(level)) {
                var occupied = CampfireRestActivity.joinNearby(resident, level, random::nextDouble);
                if (occupied != null && tryStart(occupied, level)) return true;
            }
        }
        if (!choose(resident.axisValue(PersonalityAxis.SOCIAL), random, c -> c.start().test(this, level))) {
            this.breakCooldown = this.randomBreak();
        }
        // 闲逛已经选定，但不占用 LeisureGoal，让普通游走 Goal 接管。
        return this.current != null;
    }

    /** Bias only the order. Every available choice remains reachable; no activity starts twice. */
    static boolean choose(int social, RandomSource random, Predicate<Choice> start) {
        double bias = EverydayTemperament.tendency(social);
        if (bias == 0 || random.nextDouble() >= .55 * Math.abs(bias))
            return tryInRandomOrder(CHOICES, random, start);
        Setting preferred = bias > 0 ? Setting.PUBLIC : Setting.QUIET;
        var order = new ArrayList<>(CHOICES);
        Util.shuffle(order, random);
        for (var c : order) if (c.setting() == preferred && start.test(c)) return true;
        for (var c : order) if (c.setting() != preferred && start.test(c)) return true;
        return false;
    }

    /** 等概率取可启动项中排在最前的一项，选定后就不再探测其他活动。 */
    static <T> boolean tryInRandomOrder(List<T> choices, RandomSource random, Predicate<T> tryStart) {
        List<T> shuffled = new ArrayList<>(choices);
        Util.shuffle(shuffled, random);
        for (T choice : shuffled) {
            if (tryStart.test(choice)) {
                return true;
            }
        }
        return false;
    }

    private boolean tryStartLibrary(ServerLevel level) {
        return tryStart(new TeachKnowledgeActivity(), level) || tryStart(new LibraryReadActivity(true), level);
    }

    private boolean tryStart(LeisureActivity activity, ServerLevel level) {
        if(resident.getIdentity().isForeignVisitor() && !(activity instanceof PlazaGatherActivity || activity instanceof TavernVisitActivity))return false;
        if (!activity.canStart(this.resident, level) || !activity.start(this.resident, level)) {
            return false;
        }
        this.current = activity;
        this.wanderObservationUntil = Long.MIN_VALUE;
        return true;
    }

    /** 闲逛一段：定长度（{@code LEISURE_WANDER_*}，与段间冷却分开）+ 掷随机事件。 */
    private boolean wanderOff(ServerLevel level) {
        if(resident.getIdentity().isForeignVisitor()){
            breakCooldown=randomWander();return true; // existing guest stroll; no resident-only wander events
        }
        if (level.isRaining() && tryStart(new RainShelter(), level)) return true;
        this.breakCooldown = this.randomWander();
        this.wanderSegmentStarted = level.getGameTime();
        this.wanderObservationUntil = this.wanderSegmentStarted + this.breakCooldown;
        com.bmf.bmfstown.eerie.WanderEvents.onWanderSegmentStart(this.resident, level);
        return true;
    }

    /** Only the existing voluntary stroll goal calls this, after its navigation has actually moved horizontally. */
    public void observeStrollMotion(ServerLevel level, long pathStart, double startX, double startZ) {
        if (pathStart == observedStroll && level.getGameTime() < strollUntil && resident.isFreeStrolling()
                && windowOpen(level) && !resident.isUnderThreat()) LeisureIcon.WALK.signal(resident);
        if (wanderObservationUntil == Long.MIN_VALUE || level.getGameTime() >= wanderObservationUntil) return;
        // A path already running before this leisure segment cannot be credited for its earlier movement.
        if (pathStart < wanderSegmentStarted) return;
        double dx = resident.getX() - startX, dz = resident.getZ() - startZ;
        if (dx * dx + dz * dz < 1 || !windowOpen(level) || resident.isUnderThreat()) return;
        if (resident.isFreeStrolling()) {
            observedStroll = pathStart;
            strollUntil = wanderObservationUntil;
            LeisureIcon.WALK.signal(resident);
        }
        wanderObservationUntil = Long.MIN_VALUE;
        PreferenceActivities.observed(resident, PreferenceActivities.WANDERING);
    }

    /** 段间冷却（活动结束→下次决策的空档）。 */
    private int randomBreak() {
        int min = Config.LEISURE_BREAK_MIN.get();
        int max = Math.max(min, Config.LEISURE_BREAK_MAX.get());
        return Mth.randomBetweenInclusive(this.random, min, max);
    }

    /**
     * 闲逛时长（与冷却分开：冷却只是"没在做事"的空档，闲逛是有长度的活动段）。
     *
     * <p>2026-11-25 用户："闲逛的时间有点短"——旧实现把闲逛时长和段间冷却
     * 共用 {@code LEISURE_BREAK_*}（200~600t=10~30s），比图书馆（1200~2400t）
     * 和酒馆（逗留 600~1200t 加上走位/点单）都短一截。现在单独配。
     */
    private int randomWander() {
        int min = Config.LEISURE_WANDER_MIN.get();
        int max = Math.max(min, Config.LEISURE_WANDER_MAX.get());
        return Mth.randomBetweenInclusive(this.random, min, max);
    }
}
