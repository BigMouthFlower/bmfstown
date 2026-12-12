package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.book.BookDraft;
import com.bmf.bmfstown.book.SpecialBookRegistry;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.entity.NavOps;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.domain.EventSpecs;
import com.bmf.bmfstown.entity.domain.MemoryState;
import com.bmf.bmfstown.entity.domain.PreferenceView;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.entity.profile.WeatherPref;
import com.bmf.bmfstown.preference.SocialPreferences;
import com.bmf.bmfstown.preference.food.FoodPreferenceIndex;
import com.bmf.bmfstown.social.DialogEngine;
import com.bmf.bmfstown.social.DialogRegistry;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** 闲暇到广场，轮流用已有气泡谈起各自遇过的日常小事。 */
final class PlazaGatherActivity implements LeisureActivity {
    private static final int VISIT_TICKS = 1800;
    private static final double SPAR_MEETING_REACH = 1.5;
    private static final double PARTNER_REACH = 8.0;
    private Pending pending;
    private final TownZone requestedZone;
    private TownZone zone;
    private BlockPos spot;
    private int walkTicks;
    private int walkLimit = 300;
    private boolean gathered;
    private long leaveAt;
    private long visitDay;
    private UUID lastSpeaker;
    private Sparring sparring;

    private sealed interface Subject permits Topic, SharedFact {}

    private record Topic(EventType type, String item) implements Subject {
        static Topic of(MemoryState.Impression memory) {
            EventType type = EventSpecs.plazaTopic(memory.type());
            return type == null ? null : new Topic(type, type == EventType.ATE_FAVORED ? memory.itemId() : "");
        }
    }

    private enum Source { LIKE, PROFESSION, BOOK }

    /** 只保留一轮的事实键，不保存面板文案，也不生成印象、职业或学识。 */
    private record SharedFact(Source source, String id) implements Subject {
        static SharedFact between(Resident speaker, Resident partner) {
            var theirViews = partner.effectivePreferenceViews();
            for (var view : speaker.effectivePreferenceViews()) {
                if (view.liked() && theirViews.stream().anyMatch(v -> v.liked() && v.id().equals(view.id()))) {
                    return new SharedFact(Source.LIKE, view.id());
                }
            }
            var job = speaker.getIdentity().profession();
            if (job.isReal() && job == partner.getIdentity().profession()) {
                return new SharedFact(Source.PROFESSION, job.getSerializedName());
            }
            for (String book : speaker.getKnowledge().learnedSorted()) {
                var def = SpecialBookRegistry.byId(book);
                if (def != null && def.draft() instanceof BookDraft.Perk && partner.getKnowledge().isLearned(book)) {
                    return new SharedFact(Source.BOOK, book);
                }
            }
            return null;
        }

        Component line(Resident resident, boolean replying) {
            // 隔轮重新核实本人事实。切换职业、移除修正或重载后不可使用过期内容。
            return switch (source) {
                case LIKE -> resident.effectivePreferenceViews().stream()
                        .filter(v -> v.liked() && v.id().equals(id))
                        .findFirst().map(v -> Component.translatable(replying
                                ? "dialog.bmfstown.plaza.also_like" : "dialog.bmfstown.plaza.like", v.name()))
                        .orElse(null);
                case PROFESSION -> {
                    var job = resident.getIdentity().profession();
                    yield job.isReal() && job.getSerializedName().equals(id)
                            ? Component.translatable(replying ? "dialog.bmfstown.plaza.also_job"
                            : "dialog.bmfstown.plaza.job", Component.translatable(job.displayName())) : null;
                }
                case BOOK -> resident.getKnowledge().isLearned(id)
                        ? Component.translatable(replying ? "dialog.bmfstown.plaza.also_learned"
                        : "dialog.bmfstown.plaza.learned", Component.translatable("book.bmfstown.special." + id + ".name"))
                        : null;
            };
        }
    }

    private record Pending(UUID speaker, UUID partner, UUID town, Subject topic, long day, long tick) {
    }

    PlazaGatherActivity() {
        this(null);
    }

    PlazaGatherActivity(TownZone requestedZone) {
        this.requestedZone = requestedZone;
    }

    private static boolean clearWeather(ServerLevel level) {
        return WeatherPref.current(level) == WeatherPref.CLEAR;
    }

    static boolean mayVisit(long lastDay, long today, boolean clear) {
        return clear && lastDay != today;
    }

    @Override
    public boolean canStart(Resident resident, ServerLevel level) {
        var town = resident.boundTown();
        this.visitDay = TownCalendar.absoluteDay(level);
        if (town == null || !resident.getMainHandItem().isEmpty()
                || !mayVisit(resident.getStatus().lastPlazaDay(), this.visitDay, clearWeather(level))) {
            return false;
        }
        var plazas = town.zones(TownWandMode.PLAZA);
        this.zone = this.requestedZone != null
                ? (plazas.contains(this.requestedZone) ? this.requestedZone : null)
                : plazas.stream().min(Comparator.comparingDouble(candidate -> center(candidate).distSqr(resident.blockPosition())))
                        .orElse(null);
        return this.zone != null;
    }

    @Override
    public boolean start(Resident resident, ServerLevel level) {
        if (this.spot != null) {
            traceTest(resident, "开始前往广场");
            return true;
        }
        BlockPos center = center(this.zone);
        var random = resident.getRandom();
        BlockPos around = center.offset(random.nextInt(5) - 2, 0, random.nextInt(5) - 2);
        this.spot = NavOps.findStandable(level, around, 6, this.zone.min().getY(), this.zone.max().getY(),
                null, this.zone::contains);
        return this.spot != null;
    }

    boolean prepareSparApproach(Resident resident, ServerLevel level) {
        if (!canStart(resident, level)) {
            return false;
        }
        BlockPos center = center(this.zone);
        this.spot = NavOps.findStandable(level, center, 8, this.zone.min().getY(), this.zone.max().getY(), null,
                pos -> this.zone.contains(pos) && NavOps.canReachStandingSpot(level, resident, pos, pathRange(resident, pos)));
        if (this.spot == null) {
            return false;
        }
        this.walkLimit += Mth.ceil(Math.sqrt(resident.blockPosition().distSqr(this.spot))) * 8;
        return true;
    }

    int walkLimit() {
        return this.walkLimit;
    }

    private static int pathRange(Resident resident, BlockPos target) {
        int needed = Mth.ceil(Math.sqrt(resident.blockPosition().distSqr(target))) + 10;
        return needed > resident.getAttributeValue(Attributes.FOLLOW_RANGE) ? needed : 0;
    }

    static boolean containsResident(TownZone zone, Resident resident) {
        return zone.contains(resident.blockPosition())
                || zone.contains(BlockPos.containing(resident.getX(), resident.getY() + 0.125, resident.getZ()));
    }

    static BlockPos center(TownZone zone) {
        BlockPos min = zone.min();
        BlockPos max = zone.max();
        return min.offset((max.getX() - min.getX()) / 2, (max.getY() - min.getY()) / 2,
                (max.getZ() - min.getZ()) / 2);
    }

    @Override
    public boolean tick(Resident resident, ServerLevel level) {
        var town = resident.boundTown();
        if (town == null || !clearWeather(level) || TownCalendar.absoluteDay(level) != this.visitDay
                || !town.zones(TownWandMode.PLAZA).contains(this.zone)) {
            traceTest(resident, "广场活动条件变动，取消");
            abort(resident, level);
            return false;
        }
        if (!this.gathered) {
            boolean sparTest = this.sparring != null && this.sparring.isTest();
            double reach = sparTest ? SPAR_MEETING_REACH : 0.85;
            boolean arrived = containsResident(this.zone, resident)
                    && Math.abs(resident.getY() - this.spot.getY()) <= 0.25
                    && resident.distanceToSqr(this.spot.getBottomCenter()) <= reach * reach;
            int range = sparTest ? pathRange(resident, this.spot) : 0;
            NavOps.Nav nav = NavOps.approachWithRange(resident, this.spot, Speeds.normal(), arrived, range);
            if (++this.walkTicks > this.walkLimit || nav == NavOps.Nav.STUCK) {
                traceTest(resident, nav == NavOps.Nav.STUCK ? "前往广场寻路卡住" : "前往广场超时");
                abort(resident, level);
                return false;
            }
            if (nav == NavOps.Nav.ARRIVED) {
                this.gathered = true;
                PreferenceActivities.observed(resident, PreferenceActivities.GATHERING);
                this.leaveAt = level.getGameTime() + VISIT_TICKS;
                resident.getNavigation().stop();
                resident.getStatus().markPlazaVisit(this.visitDay);
                traceTest(resident, "已到广场，等待会合");
            }
            return true;
        }

        if (this.sparring != null) {
            if (this.sparring.tick(resident, level, this.zone, this.visitDay)) {
                return true;
            }
            if (this.sparring.isSettled()) {
                traceTest(resident, "比武收尾完成，结束本次广场活动");
                abort(resident, level);
                return false;
            }
            this.sparring = null;
        }
        if (level.getGameTime() >= this.leaveAt) {
            abort(resident, level);
            return false;
        }
        if (level.getGameTime() % Config.PLAZA_TALK_INTERVAL.get() == 0) {
            converse(resident, level);
        }
        return true;
    }

    private void converse(Resident resident, ServerLevel level) {
        List<Resident> gathering = participants(resident, level);
        gathering.sort(Comparator.comparing(Resident::getUUID));
        if (!gathering.contains(resident) || !maySpeak(gathering.size()) || gathering.getFirst() != resident) {
            this.pending = null;
            return;
        }
        if (level.random.nextInt(Config.PLAZA_SPAR_ONE_IN.get()) == 0 && trySpar(level, gathering)) {
            this.pending = null;
            return;
        }
        talk(level, gathering);
    }

    private List<Resident> participants(Resident resident, ServerLevel level) {
        return level.getEntitiesOfClass(Resident.class, AABB.encapsulatingFullBlocks(this.zone.min(), this.zone.max()),
                // isSameTown 有意排除自身；参与者集合则必须包含本轮主持人。
                other -> (other == resident || Resident.isSameTown(resident, other)) && other.isAlive()
                        && containsResident(this.zone, other) && other.getLeisureGoal().gatheringIn(this.zone));
    }

    boolean testTalk(Resident resident, ServerLevel level) {
        if (!readyForTest(resident, level)) {
            return false;
        }
        List<Resident> gathering = participants(resident, level);
        return maySpeak(gathering.size()) && talk(level, gathering);
    }

    boolean canReserveSpar(Resident resident, ServerLevel level, TownZone zone) {
        var town = resident.boundTown();
        return this.sparring == null && zone.equals(this.zone) && town != null
                && town.zones(TownWandMode.PLAZA).contains(zone) && clearWeather(level)
                && TownCalendar.absoluteDay(level) == this.visitDay && Sparring.eligible(resident, this.visitDay)
                && (this.gathered || NavOps.canReachStandingSpot(level, resident, this.spot, pathRange(resident, this.spot)));
    }

    private boolean readyForTest(Resident resident, ServerLevel level) {
        var town = resident.boundTown();
        return this.gathered && !isSparring() && town != null && containsResident(this.zone, resident)
                && town.zones(TownWandMode.PLAZA).contains(this.zone) && clearWeather(level)
                && TownCalendar.absoluteDay(level) == this.visitDay;
    }

    boolean talk(ServerLevel level, List<Resident> gathering) {
        // 只有紧接的一轮可以回应上一句。离场、换日、比武、沉默或发声失败均不能积攒待结算关系。
        Pending question = this.pending;
        this.pending = null;
        if (!maySpeak(gathering.size())) return false;
        long day = TownCalendar.absoluteDay(level);
        long tick = level.getGameTime();
        if (question != null && question.day() == day && tick >= question.tick()
                && tick - question.tick() <= Config.PLAZA_TALK_INTERVAL.get()) {
            Resident initiator = find(gathering, question.speaker());
            Resident listener = find(gathering, question.partner());
            if (initiator != null && listener != null && question.town().equals(initiator.getIdentity().townId())
                    && eligiblePartner(initiator, listener)) {
                // 只用本人实际经历、有效喜好或现场体验接续同一话题，绝不代替本人写入经历。
                Component reply = switch (question.topic()) {
                    case Topic memory -> replyLine(listener, level, memory);
                    case SharedFact fact -> fact.line(listener, true);
                };
                if (reply != null) {
                    return completeReply(level, initiator, listener, day, reply);
                }
            }
        }
        return openTopic(level, gathering, day, tick);
    }

    /** 只有听者真实开口，才算本轮交流完成；失败不在同一轮换人再试。 */
    @Occurrence(value = "social.reply", resumes = "social.open", topic = "social.exchange")
    private boolean completeReply(ServerLevel level, Resident initiator, Resident listener, long day, Component reply) {
        if (!DialogEngine.sayDirect(listener, reply)) return false;
        this.lastSpeaker = listener.getUUID();
        Friendships.get(level).record(level, initiator, listener, day);
        return true;
    }

    /** 没有可接续的话题时照常轮换。先定对象，优先谈双方都有的经历；独白不推进关系。 */
    @Occurrence(value = "social.open", topic = "social.exchange")
    private boolean openTopic(ServerLevel level, List<Resident> gathering, long day, long tick) {
        Resident firstAvailable = null;
        int start = level.random.nextInt(gathering.size());
        for (int i = 0; i < gathering.size(); i++) {
            Resident speaker = gathering.get((start + i) % gathering.size());
            if (speaker.getUUID().equals(this.lastSpeaker) || !speaker.isAlive()
                    || speaker.getLeisureGoal().isSparring()) continue;
            if (firstAvailable == null) firstAvailable = speaker;
            var impressions = speaker.getMemoryState().impressions();
            if (impressions.isEmpty()) continue;
            Resident partner = choosePartner(speaker, gathering, level);
            Set<Topic> shared = new HashSet<>();
            if (partner != null) {
                for (var memory : partner.getMemoryState().impressions()) {
                    Topic topic = Topic.of(memory);
                    if (topic != null) shared.add(topic);
                }
            }
            var impression = impressions.stream().filter(memory -> Topic.of(memory) != null)
                    .max(Comparator.comparing((MemoryState.Impression memory) -> shared.contains(Topic.of(memory)))
                            .thenComparingInt(MemoryState.Impression::day)).orElse(null);
            if (impression == null) continue;
            Component line = memoryLine(speaker, level, Topic.of(impression));
            if (line == null) continue;
            if (!DialogEngine.sayDirect(speaker, line)) return false;
            this.lastSpeaker = speaker.getUUID();
            if (partner != null) {
                this.pending = new Pending(this.lastSpeaker, partner.getUUID(), speaker.getIdentity().townId(),
                        Topic.of(impression), day, tick);
            }
            return true;
        }
        // 只有本轮没有可说的印象才试一次。沿用同一发言轮转与择伴，没匹配不换人刷。
        if (firstAvailable != null) {
            var partner = choosePartner(firstAvailable, gathering, level);
            var fact = partner == null ? null : SharedFact.between(firstAvailable, partner);
            if (fact != null && DialogEngine.sayDirect(firstAvailable, fact.line(firstAvailable, false))) {
                this.lastSpeaker = firstAvailable.getUUID();
                this.pending = new Pending(this.lastSpeaker, partner.getUUID(), firstAvailable.getIdentity().townId(),
                        fact, day, tick);
                return true;
            }
        }
        this.lastSpeaker = null;
        return false;
    }

    private static Component replyLine(Resident listener, ServerLevel level, Topic topic) {
        if (listener.getMemoryState().impressions().stream()
                .anyMatch(memory -> topic.equals(Topic.of(memory)))) return memoryLine(listener, level, topic);
        if (topic.type() == EventType.ATE_FAVORED && topic.item() != null) {
            ResourceLocation item = ResourceLocation.tryParse(topic.item());
            if (item != null && BuiltInRegistries.ITEM.containsKey(item)) {
                // 喜欢原料不等于尝过这道菜。只说自己真正喜欢的对象，不走进食事件或奖励路径。
                var hits = FoodPreferenceIndex.get(level).match(BuiltInRegistries.ITEM.get(item).getDefaultInstance());
                for (var view : listener.effectivePreferenceViews()) {
                    if (view.liked() && hits.contains(view.id())) {
                        return Component.translatable("dialog.bmfstown.plaza.like", view.name());
                    }
                }
            }
        }
        return topic.type() == EventType.WEATHER_NEUTRAL ? memoryLine(listener, level, topic) : null;
    }

    private static Resident find(List<Resident> gathering, UUID id) {
        for (Resident resident : gathering) {
            if (resident.getUUID().equals(id)) {
                return resident;
            }
        }
        return null;
    }

    private static Resident choosePartner(Resident speaker, List<Resident> gathering, ServerLevel level) {
        var views = speaker.effectivePreferenceViews();
        Set<String> liked = interests(views);
        List<Resident> candidates = new ArrayList<>();
        List<Double> weights = new ArrayList<>();
        double total = 0.0;
        for (Resident other : gathering) {
            if (!eligiblePartner(speaker, other)) {
                continue;
            }
            double weight = partnerWeight(speaker, other, views, liked);
            if (gathering.size() > 2 && other.axisValue(PersonalityAxis.SOCIAL) < PersonalityAxis.NEUTRAL_MIN) {
                weight *= 0.5;
            }
            if (weight <= 0.0) {
                continue;
            }
            candidates.add(other);
            weights.add(weight);
            total += weight;
        }
        if (candidates.isEmpty()) {
            return null;
        }
        double roll = level.random.nextDouble() * total;
        for (int index = 0; index < candidates.size(); index++) {
            roll -= weights.get(index);
            if (roll < 0.0) {
                return candidates.get(index);
            }
        }
        return candidates.getLast();
    }

    /** 同组、非比武、距离合适、双方都有正式同镇 townId。 */
    static boolean eligiblePartner(Resident speaker, Resident other) {
        if (other.getUUID().equals(speaker.getUUID()) || !speaker.isAlive() || !other.isAlive()
                || speaker.getLeisureGoal().isSparring()
                || other.getLeisureGoal().isSparring()) {
            return false;
        }
        if (speaker.getIdentity().isForeignVisitor() || other.getIdentity().isForeignVisitor()) {
            return false;
        }
        UUID townId = speaker.getIdentity().townId();
        return townId != null && townId.equals(other.getIdentity().townId())
                && speaker.distanceToSqr(other) <= PARTNER_REACH * PARTNER_REACH;
    }

    /** 社交方式和欣赏对象不再额外算作普通共同喜好；沿用既有社交轴距离和单次欣赏加成。 */
    static double partnerWeight(Resident speaker, Resident other) {
        var views = speaker.effectivePreferenceViews();
        return partnerWeight(speaker, other, views, interests(views));
    }

    private static Set<String> interests(List<PreferenceView> views) {
        Set<String> liked = new HashSet<>();
        for (PreferenceView view : views) {
            if (view.liked() && !SocialPreferences.CATEGORY.equals(view.category())) liked.add(view.id());
        }
        return liked;
    }

    private static double partnerWeight(Resident speaker, Resident other,
                                        List<PreferenceView> views, Set<String> liked) {
        int shared = 0;
        if (!liked.isEmpty()) {
            for (PreferenceView view : other.effectivePreferenceViews()) {
                if (view.liked() && liked.contains(view.id())) shared++;
            }
        }
        int socialGap = Math.abs(speaker.axisValue(PersonalityAxis.SOCIAL) - other.axisValue(PersonalityAxis.SOCIAL));
        double weight = 1.0 + shared * 2.0 + (100 - socialGap) / 100.0;
        if (SocialPreferences.admiresForSelection(speaker.getUUID(), views, other)) weight += 2.0;
        return weight;
    }

    static boolean maySpeak(int residents) {
        return residents >= 2;
    }

    private static Component memoryLine(Resident speaker, ServerLevel level, Topic subject) {
        EventType topic = subject.type();
        String variant = null;
        if (topic == EventType.WEATHER_NEUTRAL) {
            WeatherPref local = WeatherPref.experiencedAt(level, speaker.blockPosition());
            // 现有天气话题只有晴天。发起与回应都须本人当下露天见晴，旧印象不能覆盖现场。
            if (local != WeatherPref.CLEAR) return null;
            variant = local.name();
        }
        var lines = DialogRegistry.matching(topic, variant, speaker);
        if (lines.isEmpty()) return null; // 当地天气或偏好不适配，不能向空池抽签。
        var line = DialogRegistry.pick(lines, level.random);
        // 天气已核过本人的当下现场；其他话题来自往事，不能改口宣称现在正挨饿、缺觉或吃东西。
        String key = topic == EventType.WEATHER_NEUTRAL ? line.key() : line.recollectionKey();
        if (key == null) return null;
        if (!line.withItem()) return Component.translatable(key);
        ResourceLocation item = ResourceLocation.tryParse(subject.item());
        if (item != null && BuiltInRegistries.ITEM.containsKey(item)) {
            return Component.translatable(key, BuiltInRegistries.ITEM.get(item).getDescription());
        }
        return null;
    }

    private boolean trySpar(ServerLevel level, List<Resident> gathering) {
        var eligible = gathering.stream().filter(this::canSpar).toList();
        if (eligible.size() < 2) {
            return false;
        }
        Resident first = eligible.get(level.random.nextInt(eligible.size()));
        var others = eligible.stream().filter(r -> r != first).toList();
        Resident second = others.get(level.random.nextInt(others.size()));
        startSpar(first, second);
        return true;
    }

    private boolean canSpar(Resident resident) {
        return Sparring.eligible(resident, this.visitDay) && !resident.getLeisureGoal().isSparring();
    }

    private static void startSpar(Resident first, Resident second) {
        var bout = new Sparring(first.getUUID(), second.getUUID());
        first.getLeisureGoal().joinSparring(bout);
        second.getLeisureGoal().joinSparring(bout);
    }

    boolean gatheringIn(TownZone zone) {
        return this.gathered && this.zone.equals(zone);
    }

    boolean isSparring() {
        return this.sparring != null;
    }

    void joinSparring(Sparring bout) {
        this.pending = null;
        this.sparring = bout;
    }

    boolean waitingFor(Sparring bout) {
        return this.sparring == bout;
    }

    boolean hasLiveReservation() {
        return this.sparring != null && !this.sparring.isDone();
    }

    void cancelSparring() {
        if (this.sparring != null) {
            this.sparring.cancel();
            this.sparring = null;
        }
    }

    void traceTest(Resident resident, String phase) {
        if (this.sparring != null && this.sparring.isTest()) {
            BmfTown.LOGGER.info("[比武测试] {} {}，镇民 {}，广场 {}，落脚点 {}",
                    resident.getName().getString(), phase, resident.position(), this.zone.name(), this.spot);
        }
    }

    @Override
    public void abort(Resident resident, ServerLevel level) {
        cancelSparring();
        this.pending = null;
        this.lastSpeaker = null;
        this.gathered = false;
        resident.getNavigation().stop();
    }
}
