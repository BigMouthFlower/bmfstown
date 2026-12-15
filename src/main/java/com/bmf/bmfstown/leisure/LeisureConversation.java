package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.book.BookDraft;
import com.bmf.bmfstown.book.SpecialBookRegistry;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.LifeEmote;
import com.bmf.bmfstown.entity.SeatEntity;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.domain.Events;
import com.bmf.bmfstown.entity.domain.EventSpecs;
import com.bmf.bmfstown.entity.domain.MemoryState;
import com.bmf.bmfstown.entity.domain.PreferenceView;
import com.bmf.bmfstown.entity.profile.EverydayTemperament;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.entity.profile.WeatherPref;
import com.bmf.bmfstown.preference.SocialPreferences;
import com.bmf.bmfstown.preference.food.FoodPreferenceIndex;
import com.bmf.bmfstown.social.DialogEngine;
import com.bmf.bmfstown.social.DialogRegistry;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.DoubleSupplier;
import net.minecraft.network.chat.contents.TranslatableContents;

/** 广场、酒馆与围火共用的一轮问答。场所负责到场和空闲判定；只有同一段活动里的实际接话才能结算。 */
final class LeisureConversation {
    static final double PARTNER_REACH = 6.0;
    static final double VERTICAL = 1.25;
    private static final int ATTEMPT_TICKS = 280;
    private static final int COMPLETED_TICKS = 400;
    private static final int TOPIC_TICKS = 2400;
    private static final int FAMILY_TICKS = 1200;
    private static final int TURN_TICKS = 60;
    private static final double PERSONAL_INTEREST_WEIGHT = 2.25;
    // 近期发起过的话题归实际发言人；按世界隔离，不随主持人、座位、场所切换而刷新。
    private static final Map<ServerLevel, LinkedHashMap<UUID, Recent>> RECENT = new java.util.WeakHashMap<>();

    // 开口保护同时持有本次会话编号；结算先消费编号，再发出关系与话题效果。
    private record PairPause(long tick, int duration, long openId) {}

    private static final class Recent {
        final LinkedHashMap<UUID, PairPause> pairs = new LinkedHashMap<>();
        final LinkedHashMap<String, Long> topics = new LinkedHashMap<>();
        final Map<TopicFamily, Long> families = new java.util.EnumMap<>(TopicFamily.class);
        static <K, V> void remember(LinkedHashMap<K, V> rows, K key, V value) {
            rows.remove(key);
            if (rows.size() >= 32) rows.pollFirstEntry();
            rows.put(key, value);
        }

        static boolean active(Long then, long now, int window) {
            return then != null && now >= then && now - then < window;
        }
    }

    private static Recent recent(Resident resident) {
        var rows = RECENT.computeIfAbsent((ServerLevel) resident.level(), ignored -> new LinkedHashMap<>(32, .75F, true));
        var recent = rows.computeIfAbsent(resident.getUUID(), ignored -> new Recent());
        if (rows.size() > 4096) rows.pollFirstEntry();
        return recent;
    }

    private static String key(Subject subject) {
        return switch (subject) {
            case Interest like -> "LIKE/" + like.id();
            case Story story -> "STORY/" + story.exchange().kind() + "/" + story.exchange().detail()
                    + "/" + story.exchange().revisit();
            case SharedFact shared -> shared.source() + "/" + shared.id();
            case Topic memory -> memory.type() + "/" + memory.item();
        };
    }

    private static String unavailable(Resident speaker, Candidate candidate, long tick) {
        if (candidate == null || candidate.line() == null) return "NO_TOPIC";
        if (Recent.active(recent(speaker).topics.get(key(candidate.subject())), tick, TOPIC_TICKS)) return "TOPIC_REPEAT";
        return DialogEngine.freshLine(speaker, candidate.line()) ? null : "LINE_REPEAT";
    }

    private static void pausePair(Resident a, Resident b, long tick, int duration, long openId) {
        var pause = new PairPause(tick, duration, openId);
        Recent.remember(recent(a).pairs, b.getUUID(), pause);
        Recent.remember(recent(b).pairs, a.getUUID(), pause);
    }

    private void trace(ServerLevel level, UUID place, String stage, String reason, Resident a, Resident b,
                       Subject subject, double chance, double draw) {
        if (!ConversationTrace.enabled()) return;
        ConversationTrace.emit(new ConversationTrace.Observation(level.getGameTime(),
                TownCalendar.absoluteDay(level), venue.name(), place, stage, reason,
                a == null ? null : a.getUUID(), b == null ? null : b.getUUID(),
                subject == null ? null : key(subject), chance, draw));
    }

    private void trace(ServerLevel level, UUID place, String stage, String reason, Resident a, Resident b, Subject subject) {
        trace(level, place, stage, reason, a, b, subject, Double.NaN, Double.NaN);
    }

    private void trace(Pending turn, String stage, String reason) {
        if (turn.first().level() instanceof ServerLevel level) {
            trace(level, turn.place(), stage, reason, turn.first(), turn.second(), turn.topic());
        }
    }

    private static TopicFamily repetitionFamily(TopicFamily family) {
        return family == TopicFamily.INTEREST ? TopicFamily.LIKE : family;
    }

    private static double familyWeight(Resident resident, TopicFamily family, long tick) {
        return Recent.active(recent(resident).families.get(repetitionFamily(family)), tick, FAMILY_TICKS) ? .35 : 1;
    }
    private final Friendships.Venue venue;
    private UUID lastOpeningSpeaker;
    private Pending pending;
    private DialogEngine.ClosingTurn closing;

    /** 不增加开场节拍。下一句提前至约三秒，避免十秒空白和短停留中途离场。
     * 只有持有问句的主持者做这一次额外复核，不额外抽切磋或重开话题。 */
    boolean due(long now) {
        int interval = Config.PLAZA_TALK_INTERVAL.get();
        return pending != null ? now - pending.tick() >= Math.min(TURN_TICKS, interval)
                : now % interval == 0;
    }

    boolean awaitingReply() {
        return pending != null;
    }

    LeisureConversation(Friendships.Venue venue) {
        this.venue = venue;
    }

    void interrupt() {
        interrupt("HOST_SCENE");
    }

    void interrupt(String sceneReason) {
        if (pending != null) {
            if (ConversationTrace.enabled()) {
                String cause = pending.first().level() instanceof ServerLevel level
                        ? participantBarrier(level, pending, TownCalendar.absoluteDay(level), level.getGameTime())
                        : "LEVEL";
                traceInterrupted(pending, cause != null ? cause : sceneReason);
            }
            SeatEntity.releaseFocus(pending.first(), pending.second());
        }
        pending = null;
        closing = null;
    }

    private void traceInterrupted(Pending turn, String cause) {
        if (ConversationTrace.enabled()) trace(turn, "END", "INTERRUPTED_" + cause);
    }

    void reset() {
        interrupt();
        lastOpeningSpeaker = null;
    }

    private sealed interface Subject permits Topic, SharedFact, Story, Interest {}

    /** 单向分享：听者并没有同一喜好，只能回应讲述，不作同好证明。 */
    private record Interest(String id) implements Subject {
        Component name(Resident speaker) {
            return speaker.effectivePreferenceViews().stream()
                    .filter(v -> v.liked() && !SocialPreferences.CATEGORY.equals(v.category()) && v.id().equals(id))
                    .map(PreferenceView::name).findFirst().orElse(null);
        }

        Component answer(Resident speaker, Resident listener) {
            var subject = name(speaker);
            if (subject == null) return null;
            if (listener.dislikesPreference(id)) {
                return Component.translatable("dialog.bmfstown.plaza.differ", subject);
            }
            // 只有喜好事实，没有“为何喜欢”的证据。保留旧问句资源，但不选悬空追问。
            return acknowledgement(listener, id.hashCode());
        }
    }

    private record Story(LifeStories.Exchange exchange) implements Subject {}

    private record Topic(EventType type, String item) implements Subject {
        static Topic of(MemoryState.Impression memory) {
            EventType type = EventSpecs.plazaTopic(memory.type());
            return type == null ? null : new Topic(type, type == EventType.ATE_FAVORED ? memory.itemId() : "");
        }
    }

    private enum Source { LIKE, PROFESSION, BOOK }

    /** 只保留一轮的事实键，不保存面板文案，也不生成印象、职业或学识。 */
    private record SharedFact(Source source, String id) implements Subject {
        static Set<SharedFact> between(Resident speaker, Resident partner) {
            Set<SharedFact> facts = new LinkedHashSet<>();
            Set<String> likes = new HashSet<>();
            for (var view : partner.effectivePreferenceViews()) {
                if (view.liked()) likes.add(view.id());
            }
            for (var view : speaker.effectivePreferenceViews()) {
                if (view.liked() && likes.contains(view.id())) facts.add(new SharedFact(Source.LIKE, view.id()));
            }
            var job = speaker.getIdentity().profession();
            if (job.isReal() && job == partner.getIdentity().profession()) {
                facts.add(new SharedFact(Source.PROFESSION, job.getSerializedName()));
            }
            for (String book : speaker.getKnowledge().learnedSorted()) {
                var def = SpecialBookRegistry.byId(book);
                if (def != null && def.draft() instanceof BookDraft.Perk && partner.getKnowledge().isLearned(book)) {
                    facts.add(new SharedFact(Source.BOOK, book));
                }
            }
            return facts;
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

    private enum TopicFamily { MEMORY, LIKE, INTEREST, PROFESSION, BOOK, WEATHER, STORY }

    private record Candidate(Subject subject, TopicFamily family, Component line) {}

    private record Pending(Resident first, Resident second, UUID town, Subject topic, long day, long tick,
                           UUID place, LeisureActivity openingVisit, LeisureActivity replyingVisit,
                           long conversationId, boolean diagnostic) {
        Pending next(long now) {
            return new Pending(first, second, town, topic, day, now, place, openingVisit, replyingVisit,
                    conversationId, diagnostic);
        }
    }

    private static Component acknowledgement(Resident listener, int salt) {
        boolean think = ((listener.getUUID().hashCode() ^ salt) & 1) != 0;
        return Component.translatable("dialog.bmfstown.teach.learn." + (think ? 3 : 1));
    }

    private static boolean isBrief(Component text) {
        return text != null && text.getContents() instanceof TranslatableContents translated
                && (translated.getKey().equals("dialog.bmfstown.teach.learn.1")
                    || translated.getKey().equals("dialog.bmfstown.teach.learn.3"));
    }

    /** 仅在另一句短应和也通过原句去重时替换；换同伴不豁免个人限制。 */
    private static Component readyReply(Resident listener, Component text) {
        if (text == null) return null;
        if (DialogEngine.freshLine(listener, text)) return text;
        if (!isBrief(text)) return null;
        var alternate = Component.translatable(text.equals(Component.translatable("dialog.bmfstown.teach.learn.1"))
                ? "dialog.bmfstown.teach.learn.3" : "dialog.bmfstown.teach.learn.1");
        return DialogEngine.freshLine(listener, alternate) ? alternate : null;
    }

    private static Component truthfulReply(ServerLevel level, Resident speaker, Resident listener, Subject topic) {
        return switch (topic) {
            case Interest interest -> LifeStories.ready(level, speaker, listener)
                    ? interest.answer(speaker, listener) : null;
            case Story story -> story.exchange().stillValid(level, speaker, listener)
                    ? story.exchange().reply(listener) : null;
            case Topic memory -> stillHas(speaker, memory) && memoryLine(speaker, level, memory) != null
                    ? replyLine(listener, level, memory) : null;
            case SharedFact fact -> fact.line(speaker, false) != null ? fact.line(listener, true) : null;
        };
    }

    boolean talk(ServerLevel level, List<Resident> gathering, TownZone zone) {
        return talkAt(level, gathering, zone == null ? null : zone.id(), level.random::nextDouble);
    }

    boolean talkAt(ServerLevel level, List<Resident> gathering, UUID place, DoubleSupplier roll) {
        if (pending != null && pending.diagnostic() && !DialogEngine.isDiagnostic()) {
            return DialogEngine.diagnostic(() -> exchange(level, gathering, place, roll));
        }
        return exchange(level, gathering, place, roll);
    }

    /** 场所换主持时保留仍符合原场所规则的接续，不为失效对话延长停留。 */
    boolean hasLiveTurn(ServerLevel level, List<Resident> gathering, UUID place) {
        return pending != null && turnBarrier(level, gathering, place, pending,
                TownCalendar.absoluteDay(level), level.getGameTime()) == null;
    }

    private static String participantBarrier(ServerLevel level, Pending turn, long day, long tick) {
        Resident a = turn.first(), b = turn.second();
        if (a.level() != level || b.level() != level) return "LEVEL";
        if (a.isRemoved() || b.isRemoved() || !a.isAlive() || !b.isAlive()) return "DEAD";
        if (turn.day() != day) return "DAY";
        if (tick < turn.tick() || tick - turn.tick() > Config.PLAZA_TALK_INTERVAL.get()) return "EXPIRED";
        if (!java.util.Objects.equals(turn.town(), Friendships.meetingTown(a))
                || !Friendships.compatible(a, b)) return "TOWN";
        if (a.getLeisureGoal().currentVisit() != turn.openingVisit()
                || b.getLeisureGoal().currentVisit() != turn.replyingVisit()) return "VISIT";
        return exchangeBarrier(a, b); // 精确区分高差、交谈距离、视线、座位、危险或事务。
    }

    private static String turnBarrier(ServerLevel level, List<Resident> gathering, UUID place, Pending turn, long day, long tick) {
        String cause = participantBarrier(level, turn, day, tick);
        if (cause != null) return cause;
        if (!java.util.Objects.equals(turn.place(), place)) return "PLACE";
        return gathering.contains(turn.first()) && gathering.contains(turn.second()) ? null : "GROUP";
    }

    private static int knownTimeLeft(Resident resident, long tick) {
        return switch (resident.getLeisureGoal().currentVisit()) {
            case TavernVisitActivity tavern -> tavern.knownConversationTicksLeft();
            case CampfireRestActivity campfire -> campfire.knownConversationTicksLeft();
            case PlazaGatherActivity plaza -> plaza.knownConversationTicksLeft(tick);
            case null, default -> -1;
        };
    }

    private static int replyDelay() {
        return Math.min(TURN_TICKS, Config.PLAZA_TALK_INTERVAL.get());
    }

    private static boolean visitFits(Resident a, Resident b, long tick, int turnsLeft) {
        int aLeft = knownTimeLeft(a, tick), bLeft = knownTimeLeft(b, tick);
        int required = replyDelay() * turnsLeft;
        // 当天边界的 tick 执行顺序因宿主而不同；必须有至少一刻余量。
        return (aLeft < 0 || aLeft > required) && (bLeft < 0 || bLeft > required);
    }

    private boolean exchange(ServerLevel level, List<Resident> gathering, UUID place, DoubleSupplier roll) {
        Pending question = pending;
        DialogEngine.ClosingTurn finish = closing;
        pending = null;
        closing = null;
        long day = TownCalendar.absoluteDay(level);
        long tick = level.getGameTime();
        if (question == null) {
            trace(level, place, "CHECK", "SCENE", gathering.isEmpty() ? null : gathering.getFirst(), null, null);
            if (gathering.size() < 2) {
                trace(level, place, "OPEN", "NO_PARTNER", null, null, null);
                return false;
            }
            return openTopic(level, gathering, day, tick, place, roll);
        }

        Resident initiator = question.first(), listener = question.second();
        String stopped = turnBarrier(level, gathering, place, question, day, tick);
        if (stopped != null) {
            traceInterrupted(question, stopped);
            SeatEntity.releaseFocus(initiator, listener);
            return false;
        }
        if (finish != null) return completeReply(level, question, null, finish);

        Component content = truthfulReply(level, initiator, listener, question.topic());
        if (content == null) {
            trace(question, "END", "TOPIC_GONE");
            return false;
        }
        if (!DialogEngine.isMouthFree(listener, tick)) {
            trace(question, "REPLY", "MOUTH_BUSY");
            return false;
        }
        Component reply = readyReply(listener, content);
        if (reply == null) {
            trace(question, "REPLY", "LINE_REPEAT");
            return false;
        }
        boolean needsClosing = question.topic() instanceof Story s && s.exchange().closingLine() != null;
        boolean asks = question.topic() instanceof Story s && (needsClosing || s.exchange().revisit());
        int social = listener.axisValue(PersonalityAxis.SOCIAL);
        int expression = listener.axisValue(PersonalityAxis.EXPRESSION);
        double curiosity = question.topic() instanceof Story s && !s.exchange().revisit()
                ? storyInterest(listener) : 0;
        double chance = responseChance(social, expression, replyContext(question.topic()) + curiosity,
                relation(level, listener, initiator, .025), asks);
        double draw = roll.getAsDouble();
        trace(level, place, "REPLY", draw < chance ? "ACCEPTED" : "DECLINED",
                initiator, listener, question.topic(), chance, draw);
        if (draw >= chance) {
            trace(question, "REPLY", acknowledgeSilently(initiator, listener, question.topic()) ? "GESTURE" : "LISTENED");
            return false;
        }
        if (!needsClosing) return completeReply(level, question, reply, null);
        // 乙的实质追问不是收尾。只签发这次会话的第三句许可，不提前写关系或听闻。
        if (!completeQuestion(level, question, reply)) {
            traceInterrupted(question, "REPLY_AUTHORITY");
            return false;
        }
        trace(question, "REPLY", "SPOKEN");
        return true;
    }

    @Occurrence(value = "life.experience.close", resumes = "life.experience.ask", topic = "life.experience")
    private static boolean completeClosing(ServerLevel level, Pending turn, DialogEngine.ClosingTurn finish) {
        Resident first = turn.first(), second = turn.second();
        if (!(turn.topic() instanceof Story story)
                || !story.exchange().stillValid(level, first, second)
                || !finish.finish(first, second, turn.conversationId())) return false;
        listen(first, second);
        return true;
    }

    private static boolean acknowledgeSilently(Resident speaker, Resident listener, Subject topic) {
        listen(listener, speaker);
        long before = listener.lifeEmote();
        if (topic instanceof Interest interest && listener.dislikesPreference(interest.id())) {
            LifeEmote.DISPLEASED.show(listener);
        } else if (topic instanceof SharedFact) {
            LifeEmote.AGREE.show(listener);
        } else if (listener.axisValue(PersonalityAxis.CURIOUS) > PersonalityAxis.NEUTRAL_MAX) {
            LifeEmote.PUZZLED.show(listener);
        } else if (listener.getRandom().nextBoolean()) {
            LifeEmote.THINK.show(listener);
        }
        return listener.lifeEmote() != before;
    }

    @Occurrence(value = "life.experience.ask", resumes = "life.experience.open", topic = "life.experience")
    private boolean completeQuestion(ServerLevel level, Pending turn, Component line) {
        if (!(turn.topic() instanceof Story story) || !story.exchange().stillValid(level, turn.first(), turn.second())) {
            return false;
        }
        closing = DialogEngine.ask(turn.first(), turn.second(), turn.conversationId(), line, story.exchange().closingLine());
        if (closing == null) return false;
        pending = turn.next(level.getGameTime());
        listen(turn.first(), turn.second());
        return true;
    }

    private static void listen(Resident listener, Resident speaker) {
        SeatEntity.faceEachOther(listener, speaker, 40);
    }

    /** 唯一日常交谈完成口。短会话由乙应答，需追问的会话由甲答完；两者只消费一次开场凭据。 */
    @Occurrence(value = "social.reply", resumes = {"social.open", "life.experience.open", "life.experience.ask"},
            topic = "social.exchange")
    private boolean completeReply(ServerLevel level, Pending turn, Component reply, DialogEngine.ClosingTurn finish) {
        Resident initiator = turn.first(), listener = turn.second();
        PairPause opening = recent(initiator).pairs.get(listener.getUUID());
        if (opening == null || opening.openId() != turn.conversationId()
                || opening != recent(listener).pairs.get(initiator.getUUID())) {
            traceInterrupted(turn, "STALE_PAIR");
            return false;
        }
        if (finish != null) {
            if (!completeClosing(level, turn, finish)) {
                traceInterrupted(turn, "CLOSE_AUTHORITY");
                return false;
            }
        } else if (!DialogEngine.sayDirect(listener, reply, turn.conversationId())) {
            traceInterrupted(turn, "REPLY_AUTHORITY");
            return false;
        }

        long tick = level.getGameTime();
        pausePair(initiator, listener, tick, COMPLETED_TICKS, 0);
        if (finish == null) listen(initiator, listener);
        trace(turn, finish == null ? "REPLY" : "CLOSE", "SPOKEN");

        // 只有本次明确谈到且双方实际确认的同好能加分。听闻、感兴趣或同职业均不能冒充。
        PreferenceView interest = null;
        if (turn.topic() instanceof SharedFact fact && fact.source() == Source.LIKE) {
            interest = initiator.effectivePreferenceViews().stream()
                    .filter(v -> v.liked() && !SocialPreferences.CATEGORY.equals(v.category())
                            && v.id().equals(fact.id())).findFirst().orElse(null);
        }
        boolean weather = turn.topic() instanceof Topic memory && memory.type() == EventType.WEATHER_NEUTRAL;
        UUID place = weather || turn.topic() instanceof Interest ? null : turn.place();
        Friendships.get(level).recordReply(level, initiator, listener, turn.day(), venue, place, interest);

        if (turn.topic() instanceof Story story) {
            // 听到的是对方的经历，不占用听者自己的同类分享。原人原事的回执单独去重。
            afterStory(level, initiator, listener, story.exchange());
        } else {
            Recent.remember(recent(listener).topics, key(turn.topic()), tick);
            if (weather) rememberWeather(listener, turn.day());
            if (turn.topic() instanceof Interest oneWay) {
                if (listener.dislikesPreference(oneWay.id())) LifeEmote.DISPLEASED.show(listener);
                else LifeEmote.PUZZLED.show(listener);
            } else if (interest != null && (turn.conversationId() & 1) == 0) {
                LifeEmote.AGREE.show(initiator);
            }
        }
        trace(turn, "END", "COMPLETED");
        return true;
    }

    @Occurrence(value = "life.experience.answered", resumes = "social.reply", topic = "life.experience")
    private static void afterStory(ServerLevel level, Resident initiator, Resident listener, LifeStories.Exchange exchange) {
        if (!exchange.answered(level, initiator, listener)) return;
        if (exchange.revisit()) {
            String key = "life_follow_up_" + exchange.kind().name().toLowerCase(java.util.Locale.ROOT);
            Events.happenWith(initiator, level, EventType.LIFE_FOLLOW_UP, null,
                    Events.Args.person(key, listener.getUUID(), listener.getName().getString()));
            LifeEmote.AGREE.show(initiator);
        }
    }

    /** 先检查完整候选，再对场所已选出的一个决定抽一次。未开口不消耗任何冷却。 */
    @Occurrence(value = "social.open", topic = "social.exchange")
    private boolean openTopic(ServerLevel level, List<Resident> gathering, long day, long tick,
                              UUID place, DoubleSupplier roll) {
        Offer weather = null, interest = null, solo = null;
        var openers = new ArrayList<>(gathering);
        java.util.Collections.rotate(openers, level.random.nextInt(openers.size()));
        // 保证轮换，但上一轮开口人如果是唯一有话者，不会白丢当前场合。
        openers.sort(Comparator.comparing(speaker -> speaker.getUUID().equals(lastOpeningSpeaker)));
        for (Resident speaker : openers) {
            if (speaker.level() != level || !speaker.isAlive() || !LifeStories.free(speaker)) {
                trace(level, place, "CANDIDATE", "NOT_AVAILABLE", speaker, null, null);
                continue;
            }
            if (!DialogEngine.isMouthFree(speaker, tick)) {
                trace(level, place, "CANDIDATE", "MOUTH_BUSY", speaker, null, null);
                continue;
            }
            List<Candidate> memories = memoryTopics(speaker, level);
            for (Resident partner : partnerOrder(speaker, gathering, level, day, place)) {
                if (!DialogEngine.isMouthFree(partner, tick + replyDelay())) {
                    trace(level, place, "CANDIDATE", "MOUTH_BUSY", speaker, partner, null);
                    continue;
                }
                var pause = recent(speaker).pairs.get(partner.getUUID());
                if (pause != null && Recent.active(pause.tick(), tick, pause.duration())) {
                    trace(level, place, "CANDIDATE", "PAIR_COOLDOWN", speaker, partner, null);
                    continue;
                }
                if (!visitFits(speaker, partner, tick, 1)) {
                    trace(level, place, "CANDIDATE", "SHORT_VISIT", speaker, partner, null);
                    continue;
                }
                trace(level, place, "CANDIDATE", "ELIGIBLE", speaker, partner, null);
                var topics = new ArrayList<Candidate>();
                boolean viableFallback = false;
                for (var candidate : memories) {
                    if (candidate.family() == TopicFamily.WEATHER && (!weatherFree(speaker, day) || !weatherFree(partner, day))) continue;
                    if (!consider(level, place, speaker, partner, candidate, tick)) continue;
                    if (candidate.family() == TopicFamily.WEATHER) {
                        if (weather == null) weather = new Offer(speaker, partner, candidate);
                        viableFallback = true;
                    } else topics.add(candidate);
                }
                for (var fact : SharedFact.between(speaker, partner)) {
                    var candidate = new Candidate(fact, TopicFamily.valueOf(fact.source().name()), fact.line(speaker, false));
                    if (consider(level, place, speaker, partner, candidate, tick)) topics.add(candidate);
                }
                if (place != null && speaker.getLeisureGoal().currentVisit() != null
                        && partner.getLeisureGoal().currentVisit() != null) {
                    var story = LifeStories.choose(level, speaker, partner, venue);
                    if (story != null) {
                        var candidate = new Candidate(new Story(story), TopicFamily.STORY, story.line(false));
                        if (consider(level, place, speaker, partner, candidate, tick)) topics.add(candidate);
                    }
                    if ((!topics.isEmpty() || interest == null) && LifeStories.ready(level, speaker, partner)) {
                        var personal = personalInterest(level, speaker, partner, tick, place);
                        if (personal != null) {
                            viableFallback = true;
                            // 单独分享兴趣可以加入这一对真正有得聊的题池；只有这个弱题时，
                            // 仍优先检查其他同伴真正共享的话题，避免全场老在自我介绍。
                            if (topics.isEmpty()) interest = personal;
                            else topics.add(personal.candidate());
                        }
                    }
                }
                var chosen = pickTopic(level, speaker, topics, tick);
                if (chosen != null) return attempt(level, place, new Offer(speaker, partner, chosen), day, tick, roll);
                if (!viableFallback) trace(level, place, "CANDIDATE", "NO_TOPIC", speaker, partner, null);
            }
            if (solo == null) {
                var personal = memories.stream().filter(c -> c.family() != TopicFamily.WEATHER).toList();
                var topic = pickTopic(level, speaker, personal, tick);
                if (topic != null) solo = new Offer(speaker, null, topic);
            }
        }
        if (weather != null) return attempt(level, place, weather, day, tick, roll);
        if (interest != null) return attempt(level, place, interest, day, tick, roll);
        if (solo != null) return attempt(level, place, solo, day, tick, roll);
        trace(level, place, "OPEN", "NO_VIABLE_OFFER", null, null, null);
        return false;
    }

    private boolean consider(ServerLevel level, UUID place, Resident speaker, Resident partner,
                             Candidate candidate, long tick) {
        String failure = unavailable(speaker, candidate, tick);
        if (failure == null && candidate.subject() instanceof Story story) {
            Component closingLine = story.exchange().closingLine();
            if (closingLine != null) {
                if (!visitFits(speaker, partner, tick, 2)) failure = "SHORT_VISIT";
                else if (!DialogEngine.freshLine(speaker, closingLine)) failure = "LINE_REPEAT";
            }
        }
        if (failure == null) {
            // choose 已核过选中的真实经历；Told 标记必须等首句实际发声。接话拍另验 stillValid。
            Component reply = candidate.subject() instanceof Story story ? story.exchange().reply(partner)
                    : truthfulReply(level, speaker, partner, candidate.subject());
            if (reply == null) failure = "NO_REPLY";
            else if (readyReply(partner, reply) == null) failure = "LINE_REPEAT";
        }
        if (failure != null) {
            trace(level, place, "CANDIDATE", failure, speaker, partner, candidate.subject());
            return false;
        }
        return true;
    }

    private boolean attempt(ServerLevel level, UUID place, Offer offer, long day, long tick, DoubleSupplier roll) {
        Resident speaker = offer.speaker(), partner = offer.partner();
        Candidate chosen = offer.candidate();
        double context = switch (venue) {
            case PLAZA -> 0;
            case TAVERN -> .03;
            case CAMPFIRE -> .04;
        };
        context += switch (chosen.subject()) {
            case Story s -> s.exchange().revisit() ? .12 + storyInterest(speaker) : .07;
            case SharedFact ignored -> .05;
            case Interest ignored -> -.10;
            case Topic t -> t.type() == EventType.WEATHER_NEUTRAL ? -.08 : 0;
        };
        double chance = partner != null ? openingChance(speaker.axisValue(PersonalityAxis.SOCIAL),
                speaker.axisValue(PersonalityAxis.EXPRESSION), context, relation(level, speaker, partner, .020))
                : openingChance(50, speaker.axisValue(PersonalityAxis.EXPRESSION), -.29, 0);
        double draw = roll.getAsDouble();
        trace(level, place, "OPEN", draw < chance ? "ACCEPTED" : "DECLINED",
                speaker, partner, chosen.subject(), chance, draw);
        if (draw >= chance) return false;
        boolean spoken = chosen.subject() instanceof Story story
                ? openExperience(level, speaker, partner, story.exchange(), day, tick, place)
                : speak(level, speaker, partner, chosen, day, tick, place);
        trace(level, place, "OPEN", spoken ? "SPOKEN" : "INTERRUPTED", speaker, partner, chosen.subject());
        return spoken;
    }

    private record Offer(Resident speaker, Resident partner, Candidate candidate) {}

    private Offer personalInterest(ServerLevel level, Resident speaker, Resident partner, long now, UUID place) {
        var data = speaker.getPersistentData();
        var other = interests(partner.effectivePreferenceViews());
        var choices = speaker.effectivePreferenceViews().stream().filter(v -> v.liked()
                && !SocialPreferences.CATEGORY.equals(v.category()) && !other.contains(v.id())
                && (now - data.getLong("bmfstown:interest_open") >= 24000
                    || !v.id().equals(data.getString("bmfstown:last_interest")))
                && !Recent.active(recent(speaker).topics.get(key(new Interest(v.id()))), now, TOPIC_TICKS)).toList();
        if (choices.isEmpty()) return null;
        int offset = level.random.nextInt(choices.size());
        String line = speaker.axisValue(PersonalityAxis.EXPRESSION) > PersonalityAxis.NEUTRAL_MAX
                ? "dialog.bmfstown.plaza.fond" : "dialog.bmfstown.plaza.like";
        for (int i = 0; i < choices.size(); i++) {
            var pick = choices.get((offset + i) % choices.size());
            var candidate = new Candidate(new Interest(pick.id()), TopicFamily.INTEREST, Component.translatable(line, pick.name()));
            if (consider(level, place, speaker, partner, candidate, now)) return new Offer(speaker, partner, candidate);
        }
        return null;
    }

    private static boolean weatherFree(Resident resident, long day) {
        var data = resident.getPersistentData();
        return !data.contains("bmfstown:weather_chat") || data.getLong("bmfstown:weather_chat") != day;
    }

    private static void rememberWeather(Resident resident, long day) {
        resident.getPersistentData().putLong("bmfstown:weather_chat", day);
    }

    @Occurrence(value = "life.experience.open", resumes = {"reading.idle", "reading.learn", "tavern.drink",
            "life.building.attention", "life.spar.witness", "leisure.campfire", "life.meal", "life.work", "leisure.spar"}, topic = "life.experience")
    private boolean openExperience(ServerLevel level, Resident speaker, Resident listener,
                                   LifeStories.Exchange exchange, long day, long tick, UUID place) {
        var selected = new Candidate(new Story(exchange), TopicFamily.STORY, exchange.line(false));
        if (!speak(level, speaker, listener, selected, day, tick, place)) return false;
        exchange.opened(level, speaker);
        return true;
    }

    private boolean speak(ServerLevel level, Resident speaker, Resident partner,
                          Candidate chosen, long day, long tick, UUID place) {
        long conversationId = partner == null ? 0 : DialogEngine.newConversationId();
        if (unavailable(speaker, chosen, tick) != null
                || !DialogEngine.sayDirect(speaker, chosen.line(), conversationId)) return false;
        if (chosen.family() == TopicFamily.WEATHER) rememberWeather(speaker, day);
        if (chosen.subject() instanceof Interest like) {
            speaker.getPersistentData().putLong("bmfstown:interest_open", tick);
            speaker.getPersistentData().putString("bmfstown:last_interest", like.id());
        }
        this.lastOpeningSpeaker = speaker.getUUID();
        var history = recent(speaker);
        Recent.remember(history.topics, key(chosen.subject()), tick);
        history.families.put(repetitionFamily(chosen.family()), tick);
        if (partner != null) {
            pausePair(speaker, partner, tick, ATTEMPT_TICKS, conversationId);
            listen(partner, speaker);
            this.pending = new Pending(speaker, partner, Friendships.meetingTown(speaker),
                    chosen.subject(), day, tick, place,
                    speaker.getLeisureGoal().currentVisit(), partner.getLeisureGoal().currentVisit(), conversationId, DialogEngine.isDiagnostic());
        }
        return true;
    }

    private static List<Candidate> memoryTopics(Resident speaker, ServerLevel level) {
        var topics = new ArrayList<Candidate>();
        Set<Topic> seen = new HashSet<>();
        for (var impression : speaker.getMemoryState().impressions()) {
            Topic topic = Topic.of(impression);
            if (topic == null || !seen.add(topic)) continue;
            var line = memoryLine(speaker, level, topic);
            if (line != null) topics.add(new Candidate(topic,
                    topic.type() == EventType.WEATHER_NEUTRAL ? TopicFamily.WEATHER : TopicFamily.MEMORY, line));
        }
        return topics;
    }

    private Candidate pickTopic(ServerLevel level, Resident speaker, List<Candidate> offered, long tick) {
        var candidates = offered.stream().filter(c -> unavailable(speaker, c, tick) == null).toList();
        var counts = new java.util.EnumMap<TopicFamily, Integer>(TopicFamily.class);
        for (var candidate : candidates) counts.merge(candidate.family(), 1, Integer::sum);
        double total = 0.0;
        var weights = new double[candidates.size()];
        for (int j = 0; j < candidates.size(); j++) {
            var candidate = candidates.get(j);
            // 试验权重按来源分配，而不是按候选条数重复放大；仅有一项时允许重新提起。
            double base = switch (candidate.family()) {
                case MEMORY, LIKE -> 4.0;
                case INTEREST -> PERSONAL_INTEREST_WEIGHT;
                case PROFESSION, BOOK -> 2.0;
                case WEATHER -> 1.0;
                case STORY -> candidate.subject() instanceof Story s && s.exchange().revisit() ? 5.0 : 3.0;
            };
            base *= familyWeight(speaker, candidate.family(), tick);
            weights[j] = base / counts.get(candidate.family());
            total += weights[j];
        }
        if (total == 0.0) return null;
        double roll = speaker.getRandom().nextDouble() * total;
        for (int j = 0; j < weights.length; j++) if ((roll -= weights[j]) < 0) return candidates.get(j);
        return candidates.getLast();
    }

    private static boolean stillHas(Resident speaker, Topic topic) {
        return speaker.getMemoryState().impressions().stream().anyMatch(memory -> topic.equals(Topic.of(memory)));
    }

    private static Component replyLine(Resident listener, ServerLevel level, Topic topic) {
        if (topic.type() == EventType.WEATHER_NEUTRAL) {
            if (!weatherFree(listener, TownCalendar.absoluteDay(level)) || memoryLine(listener, level, topic) == null) return null;
            int variant = Math.floorMod(listener.getUUID().hashCode() + Long.hashCode(TownCalendar.absoluteDay(level)), 3);
            return Component.translatable("dialog.bmfstown.plaza.reply.clear." + variant);
        }
        if (stillHas(listener, topic) && memoryLine(listener, level, topic) != null) {
            return switch (topic.type()) {
                case ATE_FAVORED -> Component.translatable("dialog.bmfstown.plaza.recall.eat_favored.reply",
                        BuiltInRegistries.ITEM.get(ResourceLocation.parse(topic.item())).getDescription());
                case STARVING -> Component.translatable("dialog.bmfstown.plaza.recall.starving.reply");
                case NO_SLEEP -> Component.translatable("dialog.bmfstown.plaza.recall.sleepless.reply");
                default -> null;
            };
        }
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
        return null;
    }

    private List<Resident> partnerOrder(Resident speaker, List<Resident> gathering, ServerLevel level, long day, UUID place) {
        var views = speaker.effectivePreferenceViews();
        Set<String> liked = interests(views);
        List<Resident> candidates = new ArrayList<>();
        List<Double> weights = new ArrayList<>();
        for (Resident other : gathering) {
            if (speaker == other) continue;
            String failure = exchangeBarrier(speaker, other);
            if (failure != null) {
                trace(level, place, "CANDIDATE", failure, speaker, other, null);
                continue;
            }
            double weight = partnerWeight(speaker, other, views, liked);
            var existing = Friendships.get(level).bond(Friendships.socialId(speaker), Friendships.socialId(other));
            if (existing != null && existing.stage().ordinal() >= Friendships.Stage.FRIEND.ordinal()) {
                weight *= existing.reunionDue(day) ? 1.75 : 1.5;
            } else {
                weight *= 1.0 + .12 * Math.min(2, FamiliarFaces.rank(level, speaker, other));
            }

            if (weight <= 0.0) {
                continue;
            }
            candidates.add(other);
            // 按正权重抽不放回的顺序，陌生人始终有机会；没有谈资才试后一位。
            weights.add(drawPriority(level, weight));
        }
        List<Integer> indices = new ArrayList<>();
        for (int index = 0; index < candidates.size(); index++) indices.add(index);
        indices.sort(Comparator.comparingDouble(weights::get));
        return indices.stream().map(candidates::get).toList();
    }

    private static double drawPriority(ServerLevel level, double weight) {
        return -Math.log(Math.max(Double.MIN_VALUE, level.random.nextDouble())) / weight;
    }

    static double openingChance(int social, int expression, double context, double bond) {
        return Math.clamp(.54 + (expression - 50) * .0045 + (social - 50) * .0018 + context + bond, .10, .92);
    }

    static double responseChance(int social, int expression, double context, double bond, boolean question) {
        return Math.clamp(.73 + (expression - 50) * .0030 + (social - 50) * .0011
                + context + bond + (question ? .08 : 0), .34, .97);
    }

    /** 保留好奇心与倾听故事特性，但只修正实际发出问题那一次意愿。 */
    private static double storyInterest(Resident questioner) {
        return .4 * (EverydayTemperament.followUpChance(questioner, .50) - .50);
    }

    private static double relation(ServerLevel level, Resident self, Resident other, double perRank) {
        return perRank * FamiliarFaces.rank(level, self, other)
                + (SocialPreferences.admiresForSelection(self.effectivePreferenceViews(), other) ? .025 : 0);
    }

    private double replyContext(Subject subject) {
        return (venue == Friendships.Venue.PLAZA ? 0 : .025) + switch (subject) {
            case SharedFact ignored -> .04;
            case Story ignored -> .03;
            case Interest ignored -> -.07;
            case Topic t -> t.type() == EventType.WEATHER_NEUTRAL ? -.03 : 0;
        };
    }

    /** 同一群体由活动检查；角色、六格、高差、视线、座位分别判定并可诊断。 */
    static boolean eligiblePartner(Resident speaker, Resident other) {
        return partnerBarrier(speaker, other) == null;
    }

    private static String partnerBarrier(Resident a, Resident b) {
        if (a == b || a.getUUID().equals(b.getUUID()) || a.level() != b.level() || !a.isAlive() || !b.isAlive()
                || a.isRemoved() || b.isRemoved() || a.getLeisureGoal().isSparring()
                || b.getLeisureGoal().isSparring() || !Friendships.compatible(a, b)) return "NO_PARTNER";
        if (Math.abs(a.getY() - b.getY()) > VERTICAL) return "ELEVATION";
        if (a.distanceToSqr(b) > PARTNER_REACH * PARTNER_REACH) return "RANGE";
        if (!EncounterGeometry.mutualSight(a, b)) return "SIGHT";
        return SeatEntity.canConverse(a, b) ? null : "SEAT";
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
        if (SocialPreferences.admiresForSelection(views, other)) weight += 2.0;
        return weight;
    }

    private static String exchangeBarrier(Resident a, Resident b) {
        var barrier = partnerBarrier(a, b);
        if (barrier != null) return barrier;
        return LifeStories.free(a) && LifeStories.free(b) ? null : "NOT_AVAILABLE";
    }

    void maintainFocus(long tick) {
        if (pending == null || tick % 2 != 0) return;
        Resident a = pending.first(), b = pending.second();
        if (!(a.level() instanceof ServerLevel level)) {
            interrupt("LEVEL");
            return;
        }
        String cause = participantBarrier(level, pending, TownCalendar.absoluteDay(level), tick);
        if (cause != null) {
            interrupt(cause);
        } else {
            SeatEntity.faceEachOther(a, b, 12);
        }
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

}
