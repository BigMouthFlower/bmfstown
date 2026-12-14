package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.book.BookDraft;
import com.bmf.bmfstown.book.SpecialBookRegistry;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.LifeEmote;
import com.bmf.bmfstown.entity.profile.EverydayTemperament;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.domain.Events;
import com.bmf.bmfstown.entity.domain.EventSpecs;
import com.bmf.bmfstown.entity.domain.MemoryState;
import com.bmf.bmfstown.entity.domain.PreferenceView;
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

/** 广场、酒馆与围火共用的一轮问答。场所负责到场和空闲判定；只有同一段活动里的实际接话才能结算。 */
final class LeisureConversation {
    private static final double PARTNER_REACH = 8.0;
    private final Friendships.Venue venue;
    private UUID lastOpeningSpeaker;
    private Pending pending;
    private long nextOpening;
    private LifeStories.Kind lastStory;
    private long lastStoryAt;

    /** 不增加开场节拍。下一句提前至约三秒，避免十秒空白和短停留中途离场。
     * 只有持有问句的主持者做这一次额外复核，不额外抽切磋或重开话题。 */
    boolean due(long now) {
        int interval = Config.PLAZA_TALK_INTERVAL.get();
        if (now % interval == 0) return true;
        return pending != null && now - pending.tick() == Math.min(60, interval);
    }

    boolean awaitingReply() {
        return pending != null;
    }

    LeisureConversation(Friendships.Venue venue) {
        this.venue = venue;
    }

    void interrupt() {
        pending = null;
    }

    void reset() {
        interrupt();
        lastOpeningSpeaker = null;
        recentlySpoken.clear();
        nextOpening = 0;
        lastStory = null;
    }

    private final Map<Subject, Long> recentlySpoken = new LinkedHashMap<>();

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
            return Component.translatable(listener.axisValue(PersonalityAxis.CURIOUS) > PersonalityAxis.NEUTRAL_MAX
                    ? "dialog.bmfstown.plaza.interested" : "dialog.bmfstown.plaza.ask_like", subject);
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

    private enum TopicFamily { MEMORY, LIKE, PROFESSION, BOOK, WEATHER, STORY }

    private record Candidate(Subject subject, TopicFamily family, Component line) {}

    private record Pending(UUID speaker, UUID partner, UUID town, Subject topic, long day, long tick,
                           UUID place, LeisureActivity openingVisit, LeisureActivity replyingVisit, long conversationId) {
    }

    boolean talk(ServerLevel level, List<Resident> gathering, TownZone zone) {
        return talkAt(level, gathering, zone == null ? null : zone.id());
    }

    boolean talkAt(ServerLevel level, List<Resident> gathering, UUID place) {
        // 只有紧接的一轮可以回应上一句。离场、换日、比武、沉默或发声失败均不能积攒待结算关系。
        Pending question = this.pending;
        this.pending = null;
        if (gathering.size() < 2) return false;
        long day = TownCalendar.absoluteDay(level);
        long tick = level.getGameTime();
        if (question != null && question.day() == day && tick >= question.tick()
                && tick - question.tick() <= Config.PLAZA_TALK_INTERVAL.get()) {
            Resident initiator = find(gathering, question.speaker());
            Resident listener = find(gathering, question.partner());
            if (initiator != null && listener != null && question.town().equals(Friendships.meetingTown(initiator))
                    && java.util.Objects.equals(question.place(), place)
                    && initiator.getLeisureGoal().currentVisit() == question.openingVisit()
                    && listener.getLeisureGoal().currentVisit() == question.replyingVisit()
                    && canExchange(initiator, listener)) {
                // 只用本人实际经历、有效喜好或现场体验接续同一话题，绝不代替本人写入经历。
                Component reply = switch (question.topic()) {
                    case Interest interest -> LifeStories.ready(level, initiator, listener)
                            ? interest.answer(initiator, listener) : null;
                    case Story story -> story.exchange().stillValid(level, initiator, listener)
                            ? story.exchange().line(true) : null;
                    case Topic memory -> stillHas(initiator, memory) && memoryLine(initiator, level, memory) != null ? replyLine(listener, level, memory) : null;
                    case SharedFact fact -> fact.line(initiator, false) != null ? fact.line(listener, true) : null;
                };
                if (reply != null) {
                    double replyWeight = replyChance(listener, initiator);
                    if (gathering.size() > 2 && level.random.nextDouble() >= replyWeight
                            + .02 * Math.min(2, FamiliarFaces.rank(level, listener, initiator))) {
                        return false; // 有可谈的话，不代表这位听者在团体场合一定会接。
                    }
                    if (question.topic() instanceof Story story) {
                        return completeQuestion(level, initiator, listener, reply, story.exchange(), question.conversationId());
                    }
                    PreferenceView interest = null;
                    if (question.topic() instanceof SharedFact fact && fact.source() == Source.LIKE) {
                        interest = initiator.effectivePreferenceViews().stream()
                                .filter(v -> v.liked() && !SocialPreferences.CATEGORY.equals(v.category())
                                        && v.id().equals(fact.id())).findFirst().orElse(null);
                    }
                    // 晴天仍可形成正常交往日；不能用几句天气寒暄拼出一段共同生活。
                    boolean weather = question.topic() instanceof Topic memory && memory.type() == EventType.WEATHER_NEUTRAL;
                    boolean answered = completeReply(level, initiator, listener, day, reply, interest,
                            weather || question.topic() instanceof Interest ? null : place, question.conversationId());
                    if (answered) {
                        if (weather) rememberWeather(listener, day);
                        if (question.topic() instanceof Interest oneWay) {
                            if (listener.dislikesPreference(oneWay.id())) LifeEmote.DISPLEASED.show(listener);
                            else LifeEmote.PUZZLED.show(listener);
                        } else if (interest != null && (question.conversationId() & 1) == 0) {
                            LifeEmote.AGREE.show(initiator);
                        }
                    }
                    return answered;
                }
            }
        }
        // 被打断的经历不能挪用下一条同类事实，也不能把追问改记为普通关系交流。
        if ((question != null && question.topic() instanceof Story)
                || (place != null && tick < nextOpening)) return false;
        return openTopic(level, gathering, day, tick, place);
    }

    @Occurrence(value = "life.experience.ask", resumes = "life.experience.open", topic = "life.experience")
    private boolean completeQuestion(ServerLevel level, Resident initiator, Resident listener, Component line,
                                     LifeStories.Exchange exchange, long conversationId) {
        if (!exchange.stillValid(level, initiator, listener)
                || !DialogEngine.sayDirect(listener, line, conversationId)
                || !exchange.answered(level, initiator, listener)) return false;
        listen(initiator, listener);
        if (exchange.revisit()) {
            String key = "life_follow_up_" + exchange.kind().name().toLowerCase(java.util.Locale.ROOT);
            Events.happenWith(initiator, level, EventType.LIFE_FOLLOW_UP, null,
                    Events.Args.person(key, listener.getUUID(), listener.getName().getString()));
            LifeEmote.AGREE.show(initiator);
        } else {
            LifeEmote.PUZZLED.show(listener);
        }
        return true;
    }

    private static void listen(Resident listener, Resident speaker) {
        if (listener.getLeisureGoal().currentVisit() instanceof CampfireRestActivity seated) {
            seated.listenTo(speaker);
        } else if (listener.hasLineOfSight(speaker)) {
            listener.getLookControl().setLookAt(speaker, 25F, 20F);
        }
    }

    /** 只有听者真实开口，才算本轮交流完成；失败不在同一轮换人再试。 */
    @Occurrence(value = "social.reply", resumes = "social.open", topic = "social.exchange")
    private boolean completeReply(ServerLevel level, Resident initiator, Resident listener, long day,
                                  Component reply, PreferenceView interest, UUID place, long conversationId) {
        if (!DialogEngine.sayDirect(listener, reply, conversationId)) return false;
        listen(initiator, listener);
        // 下一轮先给上次的回应者主动开话题的机会。
        Friendships.get(level).recordReply(level, initiator, listener, day, venue, place, interest);
        return true;
    }

    /** 先找能接话的真实题目；仅当所有候选都无接话题目时，才允许只说个人往事。 */
    @Occurrence(value = "social.open", topic = "social.exchange")
    private boolean openTopic(ServerLevel level, List<Resident> gathering, long day, long tick, UUID place) {
        Resident solo = null;
        Offer weather = null, interest = null, experience = null;
        Candidate soloTopic = null;
        List<Resident> openers = new ArrayList<>(gathering);
        var openingDraws = new LinkedHashMap<UUID, Double>();
        for (var speaker : openers) {
            double willingness = .65 + .70 * speaker.axisValue(PersonalityAxis.SOCIAL) / 100.0;
            openingDraws.put(speaker.getUUID(), drawPriority(level, willingness));
        }
        openers.sort(Comparator.comparingDouble(speaker -> openingDraws.get(speaker.getUUID())));
        for (Resident speaker : openers) {
            if (speaker.getUUID().equals(this.lastOpeningSpeaker) || !speaker.isAlive()
                    || speaker.getLeisureGoal().isSparring() || !DialogEngine.isMouthFree(speaker, tick)) continue;
            List<Candidate> memories = memoryTopics(speaker, level);
            for (Resident partner : partnerOrder(speaker, gathering, level, day)) {
                if (place != null && !DialogEngine.isMouthFree(partner, tick)) continue;
                var topics = new ArrayList<Candidate>();
                for (var candidate : memories) {
                    if (replyLine(partner, level, (Topic) candidate.subject()) == null) continue;
                    if (candidate.family() == TopicFamily.WEATHER) {
                        if (weather == null && weatherFree(speaker, day) && weatherFree(partner, day)) {
                            weather = new Offer(speaker, partner, candidate);
                        }
                    } else topics.add(candidate);
                }
                for (var fact : SharedFact.between(speaker, partner)) {
                    Component line = fact.line(speaker, false);
                    if (line != null) topics.add(new Candidate(fact, TopicFamily.valueOf(fact.source().name()), line));
                }
                var chosen = pickTopic(level, topics, tick);
                boolean fresh = chosen != null && (!recentlySpoken.containsKey(chosen.subject()) || place == null);
                // 真实的新经历与共同话题竞争，不再排在晴天、独白或重复内容之后。
                if (place != null && speaker.getLeisureGoal().currentVisit() != null
                        && partner.getLeisureGoal().currentVisit() != null) {
                    var story = LifeStories.choose(level, speaker, partner, venue,
                            tick - lastStoryAt < 3L * Config.PLAZA_TALK_INTERVAL.get() ? lastStory : null);
                    if (story != null) {
                        double chance = EverydayTemperament.followUpChance(story.revisit() ? speaker : partner,
                                story.revisit() ? .85 : .42);
                        if (level.random.nextDouble() < chance) {
                            return openExperience(level, speaker, partner, story, day, tick, place);
                        }
                        if (experience == null) experience = new Offer(speaker, partner,
                                new Candidate(new Story(story), TopicFamily.STORY, story.line(false)));
                    }
                    if (interest == null && !fresh && LifeStories.ready(level, speaker, partner)) {
                        interest = personalInterest(level, speaker, partner, tick);
                    }
                }
                if (fresh) return speak(level, speaker, partner, chosen, day, tick, place);
            }
            if (soloTopic == null) {
                var personal = memories.stream().filter(c -> c.family() != TopicFamily.WEATHER).toList();
                if (!personal.isEmpty()) {
                    solo = speaker;
                    soloTopic = pickTopic(level, personal, tick);
                }
            }
        }
        if (experience != null) return openExperience(level, experience.speaker(), experience.partner(),
                ((Story) experience.candidate().subject()).exchange(), day, tick, place);
        if (weather != null && (interest == null || level.random.nextInt(5) == 0)) {
            return speak(level, weather.speaker(), weather.partner(), weather.candidate(), day, tick, place);
        }
        if (interest != null) {
            return speak(level, interest.speaker(), interest.partner(), interest.candidate(), day, tick, place);
        }
        if (soloTopic != null && (place == null || !recentlySpoken.containsKey(soloTopic.subject()))) {
            return speak(level, solo, null, soloTopic, day, tick, place);
        }
        this.lastOpeningSpeaker = null;
        return false;
    }

    private record Offer(Resident speaker, Resident partner, Candidate candidate) {}

    private Offer personalInterest(ServerLevel level, Resident speaker, Resident partner, long now) {
        var data = speaker.getPersistentData();
        if (data.contains("bmfstown:interest_open")) {
            long age = now - data.getLong("bmfstown:interest_open");
            if (age >= 0 && age < 1200) return null;
        }
        var other = interests(partner.effectivePreferenceViews());
        var choices = speaker.effectivePreferenceViews().stream().filter(v -> v.liked()
                && !SocialPreferences.CATEGORY.equals(v.category()) && !other.contains(v.id())
                && (now - data.getLong("bmfstown:interest_open") >= 24000
                    || !v.id().equals(data.getString("bmfstown:last_interest")))
                && !recentlySpoken.containsKey(new Interest(v.id()))).toList();
        if (choices.isEmpty()) return null;
        var pick = choices.get(level.random.nextInt(choices.size()));
        String line = speaker.axisValue(PersonalityAxis.SOCIAL) > PersonalityAxis.NEUTRAL_MAX
                ? "dialog.bmfstown.plaza.fond" : "dialog.bmfstown.plaza.like";
        return new Offer(speaker, partner, new Candidate(new Interest(pick.id()), TopicFamily.LIKE,
                Component.translatable(line, pick.name())));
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
        lastStory = exchange.kind();
        lastStoryAt = tick;
        LifeEmote.THINK.show(listener);
        return true;
    }

    private boolean speak(ServerLevel level, Resident speaker, Resident partner,
                          Candidate chosen, long day, long tick, UUID place) {
        long conversationId = partner == null ? 0 : DialogEngine.newConversationId();
        if (!DialogEngine.sayDirect(speaker, chosen.line(), conversationId)) return false;
        if (chosen.family() == TopicFamily.WEATHER) rememberWeather(speaker, day);
        if (chosen.subject() instanceof Interest like) {
            speaker.getPersistentData().putLong("bmfstown:interest_open", tick);
            speaker.getPersistentData().putString("bmfstown:last_interest", like.id());
        }
        this.lastOpeningSpeaker = speaker.getUUID();
        this.recentlySpoken.put(chosen.subject(), tick);
        if (partner != null) {
            if (place != null) nextOpening = tick + 2L * Config.PLAZA_TALK_INTERVAL.get();
            listen(partner, speaker);
            this.pending = new Pending(this.lastOpeningSpeaker, partner.getUUID(), Friendships.meetingTown(speaker),
                    chosen.subject(), day, tick, place,
                    speaker.getLeisureGoal().currentVisit(), partner.getLeisureGoal().currentVisit(), conversationId);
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

    private Candidate pickTopic(ServerLevel level, List<Candidate> candidates, long tick) {
        long recentTicks = Config.PLAZA_TALK_INTERVAL.get() * 3L;
        this.recentlySpoken.values().removeIf(last -> tick - last >= recentTicks);
        var counts = new java.util.EnumMap<TopicFamily, Integer>(TopicFamily.class);
        for (var candidate : candidates) counts.merge(candidate.family(), 1, Integer::sum);
        double total = 0.0;
        var weights = new double[candidates.size()];
        for (int j = 0; j < candidates.size(); j++) {
            var candidate = candidates.get(j);
            // 试验权重按来源分配，而不是按候选条数重复放大；仅有一项时允许重新提起。
            double base = switch (candidate.family()) {
                case MEMORY, LIKE -> 4.0;
                case PROFESSION, BOOK -> 2.0;
                case WEATHER -> 1.0;
                case STORY -> throw new IllegalStateException("Stories compete separately from ordinary topics");
            };
            if (this.recentlySpoken.containsKey(candidate.subject())) base *= 0.15;
            weights[j] = base / counts.get(candidate.family());
            total += weights[j];
        }
        if (total == 0.0) return null;
        double roll = level.random.nextDouble() * total;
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

    private static Resident find(List<Resident> gathering, UUID id) {
        for (Resident resident : gathering) {
            if (resident.getUUID().equals(id)) {
                return resident;
            }
        }
        return null;
    }

    private List<Resident> partnerOrder(Resident speaker, List<Resident> gathering, ServerLevel level, long day) {
        var views = speaker.effectivePreferenceViews();
        Set<String> liked = interests(views);
        List<Resident> candidates = new ArrayList<>();
        List<Double> weights = new ArrayList<>();
        for (Resident other : gathering) {
            if (!canExchange(speaker, other)) {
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

    static double replyChance(Resident listener, Resident initiator) {
        int social = listener.axisValue(PersonalityAxis.SOCIAL);
        double willingness = social < PersonalityAxis.NEUTRAL_MIN ? .72
                : social > PersonalityAxis.NEUTRAL_MAX ? 1.0 : .92;
        // 发言者是否欣赏听者只在发言者的择伴中用；这里看反方向且只加一次。
        if (SocialPreferences.admiresForSelection(listener.effectivePreferenceViews(), initiator)) {
            willingness += .04;
        }
        return Math.min(1, willingness);
    }

    /** 同组、非比武、距离合适、同镇或具名来访者与其接待镇镇民。 */
    static boolean eligiblePartner(Resident speaker, Resident other) {
        if (other.getUUID().equals(speaker.getUUID()) || !speaker.isAlive() || !other.isAlive()
                || speaker.getLeisureGoal().isSparring()
                || other.getLeisureGoal().isSparring()) {
            return false;
        }
        return Friendships.compatible(speaker, other)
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
        if (SocialPreferences.admiresForSelection(views, other)) weight += 2.0;
        return weight;
    }

    private boolean canExchange(Resident speaker, Resident partner) {
        return eligiblePartner(speaker, partner) && (venue != Friendships.Venue.TAVERN
                || (speaker.distanceToSqr(partner) <= 25.0 && speaker.hasLineOfSight(partner)
                && Math.abs(speaker.getY() - partner.getY()) <= 1.25));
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
