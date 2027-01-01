package com.bmf.bmfstown.chronicle;

import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.entity.LifeEmote;
import com.bmf.bmfstown.leisure.FamiliarFaces;
import com.bmf.bmfstown.preference.SocialPreferences;
import com.bmf.bmfstown.entity.domain.PreferenceView;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.Events;
import com.bmf.bmfstown.entity.domain.EventType;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.UUID;

/**
 * 同镇与具名来访者朋友账本：只记真正发生过的一对一回应，按排序后的 UUID 对稀疏存放。
 *
 * <p>一次交流必须由发起者成功发言、且被选中的伙伴在后续轮次也真实成功发言才入账。
 * 同一对每天只计一个交往日，真实共同爱好或活动可另加半点；结友看有效日、友情进度和投缘证据，不要求轮流发起。
 * 关系不随时间衰减，也不限制朋友人数。
 */
public final class Friendships extends SavedData {
    private static final String NAME = "bmfstown_friendships";

    /** 结友所需的最少有效交谈日，不能用共同活动日代替。 */
    public static final int FRIEND_DAYS = 3;

    private final NavigableMap<Pair, Bond> bonds = new TreeMap<>();

    /** 无序 UUID 对，构造时统一成 low &lt; high，保证同一对共享一个关系。 */
    public record Pair(UUID low, UUID high) implements Comparable<Pair> {
        public Pair {
            if (low == null || high == null || low.equals(high)) {
                throw new IllegalArgumentException("friendship pair needs two different residents");
            }
            if (low.compareTo(high) > 0) {
                UUID swap = low;
                low = high;
                high = swap;
            }
        }

        public static Pair of(UUID first, UUID second) {
            return new Pair(first, second);
        }

        public boolean contains(UUID id) {
            return this.low.equals(id) || this.high.equals(id);
        }

        @Override
        public int compareTo(Pair other) {
            int byLow = this.low.compareTo(other.low);
            return byLow != 0 ? byLow : this.high.compareTo(other.high);
        }
    }

    /** 试验口径：以半点为最小单位。深度不随时间衰减，近期频次单独记录。 */
    private static final int FRIEND_UNITS = 12;
    private static final int CLOSE_UNITS = 30;
    private static final int OLD_CLOSE_UNITS = 20;
    private static final int LONG_COMPANIONSHIP_DAYS = 12;
    private static final int JOINT_DAYS_TO_CLOSE = 2;
    private static final int HABIT_DAYS = 3;
    // 仅保留有限的候选汇总；已形成的个人经历永久保留，绝不从候选反推旧档。
    private static final int PLACES_PER_VENUE = 2;
    private static final int TOPICS_PER_VENUE = 6;
    private static final int RECENT_WINDOW = 7;
    private static final int HISTORY_MASK = (1 << 15) - 1; // 当日及此前十四天
    private static final int DAILY_CAP = 3;
    // 证据属于这对人，不由当前画像或相遇次数倒推。实际交谈完成后，各自独立验证对对方的欣赏。
    private static final int COMMON_INTEREST = 1, LOW_ADMIRES = 2, HIGH_ADMIRES = 4, SHARED_HISTORY = 8;
    private static final int MUTUAL = LOW_ADMIRES | HIGH_ADMIRES;

    public enum Stage {
        ACQUAINTANCE("相识"), FRIEND("朋友"), CLOSE("亲密朋友"), HIGHEST("挚友");

        private final String label;

        Stage(String label) { this.label = label; }

        public String label() { return this.label; }
    }

    /** 仅预留未来已确认赠礼成功的接收契约。本轮无实现、无调用方、无奖励。 */
    @FunctionalInterface
    public interface GiftSuccess {
        void accepted(UUID receipt, UUID donor, UUID recipient);
    }

    public enum JointActivity {
        SPARRING("sparring"), TEACHING("teaching"), SHARED_MEAL("shared_meal");

        private final String id;

        JointActivity(String id) { this.id = id; }
    }

    /** 对外只读。days/lastDay 为真实接话日，lastEncounter 同时包含共同活动。 */
    public record Snapshot(int days, long firstDay, long lastDay,
                           boolean lowInitiated, boolean highInitiated, boolean friends,
                           double depth, Stage stage, int jointDays, long lastEncounter, int recentMask) {
        /** 只描述过去的发起方向，不是结友条件。 */
        public boolean bothInitiated() { return lowInitiated && highInitiated; }

        public int recentDays(long day) {
            long delta = day - lastEncounter;
            if (delta < 0 || delta >= RECENT_WINDOW) return 0;
            return Integer.bitCount((recentMask << (int) delta) & ((1 << RECENT_WINDOW) - 1));
        }

        public boolean reunionDue(long day) {
            return friends && day - lastEncounter >= RECENT_WINDOW;
        }
    }

    private static final class ActivitySummary {
        int count;
        int days;
        long lastDay = Long.MIN_VALUE;
        long lastTick = Long.MIN_VALUE;
        int dayMask;

        int recent(long day) {
            if (lastDay == Long.MIN_VALUE || day < lastDay || day - lastDay > 14) return 0;
            return (dayMask << (int) (day - lastDay)) & HISTORY_MASK;
        }
    }

    public enum Venue { PLAZA, TAVERN, CAMPFIRE }

    /** 同一人对在同一登记功能区或同一处营火的有效交流。话题空串代表场所本身。 */
    private record ConversationKey(Venue venue, UUID zone, String topic) {}

    private static final class Bond {
        int days;
        long firstDay;
        long lastDay = Long.MIN_VALUE;
        boolean lowInitiated;
        boolean highInitiated;
        boolean friends;
        boolean legacyClose;
        int evidence;
        long friendDay = Long.MIN_VALUE;

        boolean compatibleEvidence() {
            int admiration = evidence & MUTUAL;
            // 普通切磋、教学不是重大人生事件。必须还确有一方欣赏另一方。
            return (evidence & COMMON_INTEREST) != 0 || admiration == MUTUAL
                    || admiration != 0 && (evidence & SHARED_HISTORY) != 0;
        }
        long units;
        int todayUnits;
        boolean sharedToday;
        int jointDays;
        long lastJointDay = Long.MIN_VALUE;
        // Sparring and teaching keep their shared half-point independently of outings.
        long lastJointCreditDay = Long.MIN_VALUE;
        long lastEncounter = Long.MIN_VALUE;
        int recentMask;
        final java.util.EnumMap<JointActivity, ActivitySummary> activities =
                new java.util.EnumMap<>(JointActivity.class);

        final Map<ConversationKey, ActivitySummary> conversations = new LinkedHashMap<>();

        boolean canBecomeFriends() {
            return !friends && days >= FRIEND_DAYS && units >= FRIEND_UNITS && compatibleEvidence();
        }

        boolean meetsCloseActivityGate() {
            return jointDays >= JOINT_DAYS_TO_CLOSE || days >= LONG_COMPANIONSHIP_DAYS;
        }

        Stage stage() {
            if (!friends) return Stage.ACQUAINTANCE;
            // 多年相识后刚刚结友的那天不跨两档；旧档不反推结友日期。
            if (!legacyClose && (units < CLOSE_UNITS || !meetsCloseActivityGate()
                    || friendDay != Long.MIN_VALUE && Math.max(lastDay, lastJointDay) <= friendDay)) {
                return Stage.FRIEND;
            }
            // 最高档的必要条件是经确认的特殊共同经历；目前没有合资格事件，
            // 也不以普通共同活动、累计天数、旧档字段或赠礼代替资格。
            return Stage.CLOSE;
        }

        boolean noteJointDay(long day) {
            if (day <= lastJointDay) return false;
            jointDays++;
            lastJointDay = day;
            return true;
        }

        /** 当天额度共用，保证先活动后交谈与先交谈后活动的总额一致。 */
        boolean credit(long day, int increment) {
            if (day > lastEncounter) {
                long gap = day - lastEncounter;
                recentMask = lastEncounter == Long.MIN_VALUE || gap >= RECENT_WINDOW
                        ? 1 : ((recentMask << (int) gap) | 1) & ((1 << RECENT_WINDOW) - 1);
                lastEncounter = day;
                todayUnits = 0;
                sharedToday = false;
            }
            int gain = Math.min(DAILY_CAP - todayUnits, increment);
            todayUnits += gain;
            units += gain;
            return gain > 0;
        }
    }

    public static Friendships get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(Friendships::new, Friendships::load), NAME);
    }

    /** 已完成一次日常对答。共同兴趣必须由验证过双方所聊内容的入口明确传入。 */
    public boolean record(ServerLevel level, Resident initiator, Resident responder, long day) {
        return record(level, initiator, responder, day, false);
    }

    /**
     * 一次双方真实接话。返值表示计分或阶段变化；仅补反向证据不增加日数和反馈。
     * 同日真同好可补半点。交流、活动共享日上限，回拨不能倒填。
     */
    @Occurrence(value = "social.exchange.day", topic = "social.exchange")
    public boolean record(ServerLevel level, Resident initiator, Resident responder, long day,
                          boolean sharedInterest) {
        if (!validPair(level, initiator, responder) || day == Long.MIN_VALUE) return false;
        Pair pair = Pair.of(socialId(initiator), socialId(responder));
        Bond bond = bonds.get(pair);
        boolean first = bond == null;
        if (first) bond = firstMeeting(level, pair, initiator, responder, day);
        if (day < bond.lastEncounter || day < bond.lastJointDay) return false;
        // Familiarity is a parallel result of the meeting, never a fee or prerequisite for points.
        FamiliarFaces.afterReply(level, initiator, responder, day);
        Stage before = bond.stage();
        boolean reunion = bond.friends && day - bond.lastEncounter >= RECENT_WINDOW;
        boolean firstEncounterToday = day > bond.lastEncounter;
        boolean nextDay = day > bond.lastDay;
        boolean initiatedLow = socialId(initiator).equals(pair.low());
        boolean newDirection = initiatedLow ? !bond.lowInitiated : !bond.highInitiated;
        boolean bonus = sharedInterest && (nextDay || !bond.sharedToday);
        // 发起方向只记历史。两人都已经发言，分别核实各自的欣赏，不能由一边推断另一边。
        int initiatorBit = initiatedLow ? LOW_ADMIRES : HIGH_ADMIRES;
        int responderBit = initiatedLow ? HIGH_ADMIRES : LOW_ADMIRES;
        int admiration = 0;
        if ((bond.evidence & initiatorBit) == 0
                && SocialPreferences.admiresForSelection(initiator.effectivePreferenceViews(), responder)) {
            admiration |= initiatorBit;
        }
        if ((bond.evidence & responderBit) == 0
                && SocialPreferences.admiresForSelection(responder.effectivePreferenceViews(), initiator)) {
            admiration |= responderBit;
        }
        // 旧档可能仅因一直由一人开场而卡在门槛上。不在加载时发奖，下次真实对答即使同日也复核。
        if (!nextDay && !newDirection && !bonus && admiration == 0 && !bond.canBecomeFriends()) return false;
        if (sharedInterest) bond.evidence |= COMMON_INTEREST;
        bond.evidence |= admiration;

        if (nextDay) {
            bond.days++;
            bond.lastDay = day;
        }
        if (initiatedLow) bond.lowInitiated = true;
        else bond.highInitiated = true;
        boolean credited = bond.credit(day, (nextDay ? 2 : 0) + (bonus ? 1 : 0));
        bond.sharedToday |= sharedInterest;
        setDirty();
        checkFriendship(level, bond, initiator, responder);
        if ((admiration & initiatorBit) != 0) LifeEmote.ADMIRE.show(initiator);
        feedback(level, initiator, responder, before, bond.stage(), first, reunion,
                credited && firstEncounterToday);
        return credited || before != bond.stage();
    }

    /**
     * 只有真实对答的完成入口可调用。被限额拒绝加分不等于没聊过：
     * 即使今天已在别处见过，也要独立核对本地点、本话题的证据。
     * 无地点或仅谈天气时不采集素材，仍保留原交流日规则。
     */
    @Occurrence(value = "social.conversation", resumes = "social.reply", topic = "social.exchange")
    public void recordReply(ServerLevel level, Resident initiator, Resident responder, long day,
                            Venue venue, UUID zone, PreferenceView interest) {
        if (!validPair(level, initiator, responder) || day != TownCalendar.absoluteDay(level)) return;
        if (interest != null && (!interest.liked() || SocialPreferences.CATEGORY.equals(interest.category()))) {
            interest = null;
        }
        record(level, initiator, responder, day, interest != null);
        SocialPreferences.revealAfterReply(level, initiator, responder);
        SocialPreferences.revealAfterReply(level, responder, initiator);
        if (zone == null || venue == null) return;
        Bond bond = bonds.get(Pair.of(socialId(initiator), socialId(responder)));
        if (bond == null || day < bond.lastEncounter || day < bond.lastJointDay) return;
        rememberConversation(level, initiator, responder, bond, day, venue, zone, null);
        if (interest != null) rememberConversation(level, initiator, responder, bond, day, venue, zone, interest);
    }

    /** 达到跨日门槛才一次性投影；不经 jointActivity、不重复给分或发反馈。 */
    private void rememberConversation(ServerLevel level, Resident a, Resident b, Bond bond, long day,
                                      Venue venue, UUID zone, PreferenceView interest) {
        if (Milestones.alreadyShared(a, b, venue, interest)) return;
        var key = new ConversationKey(venue, zone, interest == null ? "" : interest.id());
        ActivitySummary summary = bond.conversations.get(key);
        if (summary == null) {
            // 每类场所分别享有 2 个场所、6 个分场所话题的候选位。
            int limit = interest == null ? PLACES_PER_VENUE : TOPICS_PER_VENUE;
            int seen = 0;
            ConversationKey replace = null;
            for (var entry : bond.conversations.entrySet()) {
                if (entry.getKey().venue() != venue || entry.getKey().topic().isEmpty() != key.topic().isEmpty()) continue;
                seen++;
                // 只在候选中替换；先保留有多日证据的，同等进度保留较新的。
                ActivitySummary previous = replace == null ? null : bond.conversations.get(replace);
                ActivitySummary value = entry.getValue();
                if (value.lastDay < day && (previous == null
                        || value.days < previous.days
                        || (value.days == previous.days && value.lastDay < previous.lastDay))) {
                    replace = entry.getKey();
                }
            }
            if (seen >= limit) {
                if (replace == null) return;
                bond.conversations.remove(replace);
            }
            summary = new ActivitySummary();
            bond.conversations.put(key, summary);
        }
        // 快照只追到达标，之后的日常聊天不再写档。跨日判断独立于计分和发言顺序。
        long tick = level.getGameTime();
        if (summary.days >= HABIT_DAYS || day < summary.lastDay
                || (day == summary.lastDay && tick <= summary.lastTick)) return;
        if (day > summary.lastDay) summary.days++;
        summary.count++;
        summary.lastDay = day;
        summary.lastTick = tick;
        setDirty();
        if (summary.days == HABIT_DAYS) {
            com.bmf.bmfstown.town.GuideProgress.get(level).discoverWitnesses(level, "habits", a, b);
            Milestones.sharedConversation(level, a, b, venue, interest, summary.count, summary.days);
            // 此后由双方永久经历去重。候选只用于累积，完成后让出同义槽位，不保留聊天流水。
            bond.conversations.keySet().removeIf(old -> old.topic().equals(key.topic())
                    && (interest != null || old.venue() == venue));
        }
    }

    /** 仅交往账本和共同经历使用；绝不能把接待关系当镇籍。 */
    public static UUID socialId(Resident resident) {
        return resident.getIdentity().isForeignVisitor()
                ? com.bmf.bmfstown.town.ForeignVisits.personId(resident) : resident.getUUID();
    }

    public static UUID meetingTown(Resident resident) {
        if (!resident.getIdentity().isForeignVisitor()) return resident.getIdentity().townId();
        var host = com.bmf.bmfstown.town.ForeignVisits.host(resident);
        return host == null || socialId(resident) == null || !host.containsEntity(resident.blockPosition())
                ? null : host.id();
    }

    public static boolean compatible(Resident a, Resident b) {
        if (a == b || a.getIdentity().isForeignVisitor() && b.getIdentity().isForeignVisitor()) return false;
        UUID town = meetingTown(a);
        return town != null && town.equals(meetingTown(b)) && !socialId(a).equals(socialId(b));
    }

    private static boolean validPair(ServerLevel level, Resident a, Resident b) {
        return level != null && a != null && b != null && a.level() == level && b.level() == level
                && a.isAlive() && b.isAlive() && !a.isRemoved() && !b.isRemoved() && compatible(a, b);
    }

    /**
     * 实际完成的两人活动，不接受旁观者列表，不把同场当初识或反向发言。
     * 当日可有多次真实完成，但仅首次加半点。相同参与者、种类和游戏刻的重放无效。
     */
    @Occurrence(value = "social.activity.completed", topic = "social.exchange")
    public boolean jointActivity(ServerLevel level, Resident a, Resident b, long day, JointActivity activity) {
        if (activity == null || !validPair(level, a, b)) return false;
        Bond bond = bonds.get(Pair.of(socialId(a), socialId(b)));
        if (bond != null && (day < bond.lastEncounter || day < bond.lastJointDay)) return false;
        // An actual lesson or bout can make strangers familiar without inventing a first conversation.
        FamiliarFaces.afterSharedAction(level, a, b, day);
        if (bond == null) return false;
        long tick = level.getGameTime();
        ActivitySummary summary = bond.activities.computeIfAbsent(activity, unused -> new ActivitySummary());
        if (day == summary.lastDay && tick <= summary.lastTick) return false;
        Stage before = bond.stage();
        boolean reunion = bond.friends && day - bond.lastEncounter >= RECENT_WINDOW;
        boolean firstEncounterToday = day > bond.lastEncounter;
        boolean newActivityDay = day > summary.lastDay;
        summary.count++;
        if (newActivityDay) {
            summary.dayMask = summary.recent(day) | 1;
            summary.days++;
        }
        summary.lastDay = day;
        summary.lastTick = tick;
        bond.noteJointDay(day);
        boolean firstScoredActivity = day > bond.lastJointCreditDay;
        if (firstScoredActivity) bond.lastJointCreditDay = day;
        boolean credited = bond.credit(day, firstScoredActivity ? 1 : 0);
        setDirty();
        checkFriendship(level, bond, a, b);
        if (newActivityDay && summary.days == HABIT_DAYS) {
            com.bmf.bmfstown.town.GuideProgress.get(level).discoverWitnesses(level, "habits", a, b);
            Milestones.sharedActivity(level, a, b, activity.id, summary.count, summary.days);
        }
        feedback(level, a, b, before, bond.stage(), false, reunion, credited && firstEncounterToday);
        return true;
    }

    /** 已验证的好友结伴参与，仅共享活动日。绝不占用切磋、授课的半点资格。 */
    @Occurrence(value = "social.outing.activity.day", topic = "social.outing")
    public boolean recordOutingDay(ServerLevel level, Resident a, Resident b, long day) {
        if (!validPair(level, a, b)) return false;
        Bond bond = bonds.get(Pair.of(socialId(a), socialId(b)));
        if (bond == null || !bond.friends || day < bond.lastEncounter) return false;
        Stage before = bond.stage();
        if (!bond.noteJointDay(day)) return false;
        setDirty();
        feedback(level, a, b, before, bond.stage(), false, false, false);
        return true;
    }

    /** 一次完成只给每人一条理由；同日额外半点不刷屏。 */
    @Occurrence(value = "social.progress", topic = "social.exchange")
    private static void feedback(ServerLevel level, Resident a, Resident b, Stage before, Stage after,
                                 boolean first, boolean reunion, boolean progressed) {
        String reason;
        if (before != after && after == Stage.CLOSE) {
            Milestones.closeFriends(level, a, b);
            reason = "social_close";
        } else if (before != after && after == Stage.FRIEND) {
            reason = "social_friend";
        } else if (first) {
            reason = "social_first";
        } else if (reunion) {
            reason = "social_reunion";
        } else if (progressed) {
            reason = "social_progress";
        } else return;
        Events.happenWith(a, level, EventType.SOCIAL_PROGRESS, null,
                Events.Args.person(reason, socialId(b), b.getName().getString()));
        Events.happenWith(b, level, EventType.SOCIAL_PROGRESS, null,
                Events.Args.person(reason, socialId(a), a.getName().getString()));
    }

    /** 初识先建立双方唯一关系及个人经历，首个有效交流日随后由 record 结算。 */
    @Occurrence(value = "social.first.meeting", topic = "social.exchange")
    private Bond firstMeeting(ServerLevel level, Pair pair, Resident a, Resident b, long day) {
        Bond bond = new Bond();
        bond.firstDay = day;
        bond.lastDay = Long.MIN_VALUE;
        this.bonds.put(pair, bond);
        Milestones.social(level, a, b, false);
        return bond;
    }

    private void checkFriendship(ServerLevel level, Bond bond, Resident initiator, Resident responder) {
        if (bond.friends) return;
        // 散落多年的三次活动可以成为人生故事，但不永久发放结友凭据。
        // 在候选阶段每次有效来往重新核验；正式结友时冻结当时的依据。
        bond.evidence &= ~SHARED_HISTORY;
        for (var activity : bond.activities.values()) {
            if (Integer.bitCount(activity.recent(bond.lastEncounter)) >= HABIT_DAYS) {
                bond.evidence |= SHARED_HISTORY;
                break;
            }
        }
        if (bond.canBecomeFriends()) {
            becomeFriends(level, bond, initiator, responder);
        }
    }

    /** 只在本次交流刚好跨过结友条件时调用；先提交关系，再记录与公告。 */
    @Occurrence(value = "social.friendship", topic = "social.exchange")
    private void becomeFriends(ServerLevel level, Bond bond, Resident a, Resident b) {
        bond.friends = true;
        bond.friendDay = bond.lastEncounter;
        this.setDirty();
        Milestones.social(level, a, b, true);
    }

    /** 关系快照；从未交流过返回 null。 */
    public Snapshot bond(UUID first, UUID second) {
        if (first == null || second == null || first.equals(second)) {
            return null;
        }
        Bond bond = this.bonds.get(Pair.of(first, second));
        return bond == null ? null : new Snapshot(bond.days, bond.firstDay, bond.lastDay,
                bond.lowInitiated, bond.highInitiated, bond.friends,
                bond.units / 2.0, bond.stage(), bond.jointDays, bond.lastEncounter, bond.recentMask);
    }

    /** 读出本对已经发生的同好、两个方向的实际欣赏和长期共同活动，非好感分。 */
    public int evidence(UUID first, UUID second) {
        if (first == null || second == null || first.equals(second)) return 0;
        Bond bond = bonds.get(Pair.of(first, second));
        return bond == null ? 0 : bond.evidence;
    }

    public boolean hasMet(UUID first, UUID second) {
        return bond(first, second) != null;
    }

    public int days(UUID first, UUID second) {
        Snapshot snapshot = bond(first, second);
        return snapshot == null ? 0 : snapshot.days();
    }

    public boolean areFriends(UUID first, UUID second) {
        Snapshot snapshot = bond(first, second);
        return snapshot != null && snapshot.friends();
    }

    /** 某人的朋友数；不设上限。 */
    public java.util.List<UUID> friendsOf(UUID resident) {
        return bonds.entrySet().stream()
                .filter(e -> e.getValue().friends && e.getKey().contains(resident))
                .map(e -> e.getKey().low().equals(resident) ? e.getKey().high() : e.getKey().low())
                .toList();
    }

    public int friendCount(UUID resident) {
        int count = 0;
        for (var entry : this.bonds.entrySet()) {
            if (entry.getValue().friends && entry.getKey().contains(resident)) {
                count++;
            }
        }
        return count;
    }

    @Override
    public CompoundTag save(CompoundTag root, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        this.bonds.forEach((pair, bond) -> {
            CompoundTag entry = new CompoundTag();
            entry.putUUID("Low", pair.low());
            entry.putUUID("High", pair.high());
            entry.putInt("Days", bond.days);
            entry.putLong("FirstDay", bond.firstDay);
            entry.putLong("LastDay", bond.lastDay);
            entry.putBoolean("LowInitiated", bond.lowInitiated);
            entry.putBoolean("HighInitiated", bond.highInitiated);
            entry.putBoolean("Friends", bond.friends);
            entry.putBoolean("LegacyClose", bond.legacyClose);
            entry.putInt("Evidence", bond.evidence);
            if (bond.friendDay != Long.MIN_VALUE) entry.putLong("FriendDay", bond.friendDay);
            entry.putLong("DepthHalfPoints", bond.units);
            entry.putInt("TodayHalfPoints", bond.todayUnits);
            entry.putBoolean("SharedToday", bond.sharedToday);
            entry.putInt("JointDays", bond.jointDays);
            entry.putLong("LastJointDay", bond.lastJointDay);
            entry.putLong("LastJointCreditDay", bond.lastJointCreditDay);
            entry.putLong("LastEncounter", bond.lastEncounter);
            entry.putInt("RecentMask", bond.recentMask);
            CompoundTag activities = new CompoundTag();
            bond.activities.forEach((activity, summary) -> {
                CompoundTag t = new CompoundTag();
                t.putInt("Count", summary.count);
                t.putInt("Days", summary.days);
                t.putLong("LastDay", summary.lastDay);
                t.putLong("LastTick", summary.lastTick);
                t.putInt("RecentActivityDays", summary.dayMask);
                activities.put(activity.id, t);
            });
            if (!activities.isEmpty()) entry.put("Activities", activities);
            ListTag conversations = new ListTag();
            bond.conversations.forEach((key, summary) -> {
                CompoundTag t = new CompoundTag();
                t.putString("Venue", key.venue().name());
                t.putUUID("Zone", key.zone());
                t.putString("Topic", key.topic());
                t.putInt("Count", summary.count);
                t.putInt("Days", summary.days);
                t.putLong("LastDay", summary.lastDay);
                t.putLong("LastTick", summary.lastTick);
                conversations.add(t);
            });
            if (!conversations.isEmpty()) entry.put("Conversations", conversations);
            list.add(entry);
        });
        root.put("Bonds", list);
        return root;
    }

    public static Friendships load(CompoundTag root, HolderLookup.Provider registries) {
        Friendships data = new Friendships();
        for (Tag element : root.getList("Bonds", Tag.TAG_COMPOUND)) {
            CompoundTag entry = (CompoundTag) element;
            if (!entry.hasUUID("Low") || !entry.hasUUID("High")) {
                continue;
            }
            UUID low = entry.getUUID("Low");
            UUID high = entry.getUUID("High");
            if (low.equals(high)) {
                continue;
            }
            Pair pair;
            try {
                pair = Pair.of(low, high);
            } catch (IllegalArgumentException ignored) {
                continue;
            }
            Bond bond = new Bond();
            bond.days = Math.max(0, entry.getInt("Days"));
            bond.firstDay = entry.getLong("FirstDay");
            bond.lastDay = entry.getLong("LastDay");
            bond.lowInitiated = entry.getBoolean("LowInitiated");
            bond.highInitiated = entry.getBoolean("HighInitiated");
            bond.friends = entry.getBoolean("Friends");
            bond.evidence = entry.getInt("Evidence") & (COMMON_INTEREST | MUTUAL | SHARED_HISTORY);
            if (bond.friends && entry.contains("FriendDay", Tag.TAG_LONG)) bond.friendDay = entry.getLong("FriendDay");
            // 老存档只有有效日和是否已结友；一日折一点，保留已成友，不伪造额外经历。
            boolean legacy = !entry.contains("DepthHalfPoints");
            bond.units = legacy ? 2L * bond.days : Math.max(0L, entry.getLong("DepthHalfPoints"));
            bond.todayUnits = legacy ? 2 : Math.clamp(entry.getInt("TodayHalfPoints"), 0, DAILY_CAP);
            bond.sharedToday = entry.getBoolean("SharedToday");
            bond.jointDays = Math.max(0, entry.getInt("JointDays"));
            // Keep the previous displayed stage for old bonds. A new false value is deliberate;
            // a newer friendship at 10–14.5 points must not jump a stage merely by reloading.
            bond.legacyClose = bond.friends && (entry.contains("LegacyClose", Tag.TAG_BYTE)
                    ? entry.getBoolean("LegacyClose")
                    : bond.units >= OLD_CLOSE_UNITS && bond.meetsCloseActivityGate());
            bond.lastJointDay = entry.contains("LastJointDay") ? entry.getLong("LastJointDay") : Long.MIN_VALUE;
            // Before outings all joint-day updates were eligible to grant the half-point.
            bond.lastJointCreditDay = entry.contains("LastJointCreditDay", Tag.TAG_LONG)
                    ? entry.getLong("LastJointCreditDay") : bond.lastJointDay;
            bond.lastEncounter = legacy ? bond.lastDay : Math.max(bond.lastDay, entry.getLong("LastEncounter"));
            bond.recentMask = legacy ? 1 : entry.getInt("RecentMask") & ((1 << RECENT_WINDOW) - 1);
            CompoundTag activities = entry.getCompound("Activities");
            for (JointActivity activity : JointActivity.values()) {
                if (!activities.contains(activity.id, Tag.TAG_COMPOUND)) continue;
                CompoundTag t = activities.getCompound(activity.id);
                ActivitySummary summary = new ActivitySummary();
                summary.count = t.getInt("Count");
                summary.days = t.getInt("Days");
                summary.lastDay = t.getLong("LastDay");
                summary.lastTick = t.getLong("LastTick");
                summary.dayMask = t.getInt("RecentActivityDays") & HISTORY_MASK;
                // 旧活动摘要只提供最后一次的日期，不能补出不存在的连续三日。
                if (summary.days > 0 && summary.lastDay != Long.MIN_VALUE) summary.dayMask |= 1;
                bond.activities.put(activity, summary);
            }
            int[] places = new int[Venue.values().length];
            int[] topics = new int[Venue.values().length];
            for (Tag conversation : entry.getList("Conversations", Tag.TAG_COMPOUND)) {
                CompoundTag t = (CompoundTag) conversation;
                if (!t.hasUUID("Zone") || !t.contains("Topic", Tag.TAG_STRING)
                        || !t.contains("LastDay", Tag.TAG_LONG) || !t.contains("LastTick", Tag.TAG_LONG)) continue;
                Venue venue;
                try { venue = Venue.valueOf(t.getString("Venue")); }
                catch (IllegalArgumentException ignored) { continue; }
                ConversationKey key = new ConversationKey(venue, t.getUUID("Zone"), t.getString("Topic"));
                if (bond.conversations.containsKey(key)) continue;
                ActivitySummary summary = new ActivitySummary();
                summary.count = t.getInt("Count");
                summary.days = t.getInt("Days");
                summary.lastDay = t.getLong("LastDay");
                summary.lastTick = t.getLong("LastTick");
                if (summary.days < 1 || summary.days >= HABIT_DAYS || summary.count < summary.days
                        || summary.lastDay > bond.lastDay) continue;
                if (key.topic().isEmpty() ? places[venue.ordinal()]++ >= PLACES_PER_VENUE
                        : topics[venue.ordinal()]++ >= TOPICS_PER_VENUE) continue;
                bond.conversations.put(key, summary);
            }
            if (bond.days > 0 || bond.friends) {
                data.bonds.put(pair, bond);
            }
        }
        return data;
    }
}
