package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.RecentStoryMemory;
import net.minecraft.core.registries.BuiltInRegistries;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.preference.PreferenceContent;
import com.bmf.bmfstown.preference.food.FoodPreferenceIndex;
import net.minecraft.world.item.ItemStack;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;

import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * 本人只记每类最新的一件小事。听者只有一张回执，只有再遇原讲述人才能追问。
 * 不备份书名、坐标、经历日期或第三人。既不参与同好判定，也不是个人履历。
 */
public final class LifeStories {
    private LifeStories() {}

    // 服务端短时选题限流，按世界、城镇隔离，不当作镇民知情或记忆；重开世界清空。
    private static final java.util.Map<ServerLevel, java.util.LinkedHashMap<UUID, Meals>> MEALS =
            new java.util.WeakHashMap<>();
    private record Meals(long day, long tick, java.util.Set<String> dishes) {}

    private static boolean mealAvailable(ServerLevel level, UUID town, String dish) {
        var towns = MEALS.get(level);
        var recent = towns == null ? null : towns.get(town);
        return recent == null || (level.getGameTime() - recent.tick() >= 1200
                && (TownCalendar.absoluteDay(level) != recent.day() || !recent.dishes().contains(dish)));
    }

    private static void markMeal(ServerLevel level, UUID town, String dish) {
        var towns = MEALS.computeIfAbsent(level, ignored -> new java.util.LinkedHashMap<>());
        var old = towns.remove(town);
        if (towns.size() >= 256) towns.pollFirstEntry();
        long day = TownCalendar.absoluteDay(level);
        var dishes = old != null && old.day() == day ? old.dishes() : new java.util.HashSet<String>();
        dishes.add(dish);
        towns.put(town, new Meals(day, level.getGameTime(), dishes));
    }

    enum Kind { BOOK, STUDY, BUILD, DRINK, FIRE, WATCH, MEAL, WORK, SPAR, REPAIR }

    /** 用餐已真正结束；只谈食物的种类，不声称喜欢、饱腹或得到奖励。 */
    @Occurrence(value = "life.meal", resumes = "nutrition.fed", topic = "life.experience")
    public static void ate(ServerLevel level, Resident resident, ItemStack food) {
        if (!food.isEmpty()) witnessed(level, resident, Kind.MEAL,
                BuiltInRegistries.ITEM.getKey(food.getItem()).toString());
    }

    /** 有真实操作，不要求有成品；只谈当时从事的工种，不宣称当前职业或订单结果。 */
    @Occurrence(value = "life.work", topic = "life.experience")
    static void worked(ServerLevel level, Resident resident) {
        ProfessionType job = resident.getIdentity().profession();
        if (!job.isReal() || !local(level, resident)) return;
        var at = context(level, resident);
        var last = memory(resident).latest(at, Kind.WORK.name());
        if (last != null && last.day() == at.day() && job.getSerializedName().equals(last.detail())) return;
        witnessed(level, resident, Kind.WORK, job.getSerializedName());
    }

    /** Only called after the repaired stack has been committed to its owner. */
    public static void repaired(ServerLevel level, Resident resident, ItemStack stack, boolean smith) {
        if (stack.isEmpty() || !local(level, resident)) return;
        var at = context(level, resident);
        var fact = memory(resident).latest(at, Kind.REPAIR.name());
        if (fact != null && fact.day() == at.day()) return;
        witnessed(level, resident, Kind.REPAIR, (smith ? "smith/" : "customer/")
                + BuiltInRegistries.ITEM.getKey(stack.getItem()));
    }

    public static void observedBuilding(ServerLevel level, Resident observer, ResourceLocation block) {
        if (block != null && BuiltInRegistries.BLOCK.containsKey(block)) {
            witnessed(level, observer, Kind.BUILD, block.toString());
        }
    }

    static void witnessed(ServerLevel level, Resident owner, Kind kind) {
        if (kind != Kind.BUILD && kind != Kind.MEAL && kind != Kind.WORK && kind != Kind.REPAIR) witnessed(level, owner, kind, "");
    }

    private static void witnessed(ServerLevel level, Resident owner, Kind kind, String detail) {
        if (!local(level, owner)) return;
        memory(owner).remember(context(level, owner), kind.name(), detail);
    }

    private static RecentStoryMemory memory(Resident resident) {
        return resident.getMemoryState().recentStories();
    }

    private static RecentStoryMemory.Context context(ServerLevel level, Resident resident) {
        return new RecentStoryMemory.Context(resident.getUUID(), resident.getIdentity().townId(),
                level.dimension().location().toString(), TownCalendar.absoluteDay(level), level.getGameTime());
    }

    private static boolean local(ServerLevel level, Resident r) {
        return r.level() == level && r.isAlive() && !r.isRemoved()
                && !r.getIdentity().isForeignVisitor() && r.getIdentity().townId() != null;
    }

    static boolean ready(ServerLevel level, Resident speaker, Resident listener) {
        return local(level, speaker) && local(level, listener) && Friendships.compatible(speaker, listener)
                && free(speaker) && free(listener) && EncounterGeometry.mutualSight(speaker, listener);
    }

    static boolean free(Resident r) {
        return r.getTarget() == null && !r.isSleeping() && !r.isUsingItem() && !r.isUnderThreat() && !r.isOnFire()
                && r.hurtTime == 0 && !r.getLeisureGoal().isSparring() && !r.isForaging();
    }

    private static UUID seat(Resident r) {
        return r.getVehicle() == null ? null : r.getVehicle().getUUID();
    }

    /** 对话只查本人已有的近期证据。不把听闻、正在靠近设施或围观切磋当成参与。 */
    static boolean hasFirsthandPreferenceExperience(ServerLevel level, Resident listener, String preferenceId) {
        if (!local(level, listener) || com.bmf.bmfstown.entity.DylarMemory.active(listener)) return false;
        var at = context(level, listener);
        var topics = memory(listener);
        for (Kind kind : Kind.values()) {
            if (kind == Kind.WATCH) continue;
            var own = topics.latest(at, kind.name());
            if (own == null) continue;
            Topic topic = new Topic(kind, own.detail(), false);
            if (topic.text("share", false) != null && topic.matchingPreferences(level).contains(preferenceId)) return true;
        }
        return false;
    }

    /** 一个普通开场只能说自己的事；回访只能对原讲述者说，不能再传给第三个人。 */
    static Exchange choose(ServerLevel level, Resident speaker, Resident listener, Friendships.Venue venue) {
        return choose(level, speaker, listener, venue, null);
    }

    static Exchange choose(ServerLevel level, Resident speaker, Resident listener, Friendships.Venue venue,
                           Kind justTold) {
        if (!ready(level, speaker, listener) || com.bmf.bmfstown.entity.DylarMemory.active(speaker)
                || com.bmf.bmfstown.entity.DylarMemory.active(listener)) return null;
        var at = context(level, speaker);
        var topics = memory(speaker);
        var heard = topics.heard(at);
        if (heard != null && listener.getUUID().equals(heard.source()) && at.day() > heard.day()) {
            for (Kind kind : Kind.values()) {
                if (!kind.name().equals(heard.subject())) continue;
                var question = from(heard.id(), heard.detail(), speaker, listener, kind, true);
                if (question != null && question.proven(level, speaker, listener)) return question;
            }
        }

        Exchange latest = null;
        long best = Long.MIN_VALUE;
        // 优先有辨识度的经历；日常吃饭、反复进酒馆不凭最新时间长期独占。
        String previous = topics.lastSubject();
        for (Kind kind : Kind.values()) {
            if (kind == justTold) continue;
            if (kind == Kind.FIRE && venue == Friendships.Venue.CAMPFIRE) continue;
            var fact = topics.latest(at, kind.name());
            if (fact == null || fact.told()) continue;
            if (kind == Kind.MEAL && !mealAvailable(level, at.town(), fact.detail())) continue;
            long priority = switch (kind) {
                case BUILD, STUDY, WATCH, SPAR -> 2L;
                case BOOK, WORK, FIRE, REPAIR -> 1L;
                case DRINK, MEAL -> 0L;
            };
            if (kind.name().equals(previous)) priority -= 4;
            long score = priority * 24000L + (fact.tick() - at.tick());
            if (score <= best) continue;
            var exchange = from(fact.id(), fact.detail(), speaker, listener, kind, false);
            if (exchange == null) continue;
            latest = exchange;
            best = score;
        }
        return latest;
    }

    private static Exchange from(UUID token, String detail, Resident speaker, Resident listener, Kind kind, boolean revisit) {
        var topic = new Topic(kind, detail, (token.hashCode() & 1) != 0);
        if (topic.text("share", false) == null) return null;
        var response = topic.response(listener, speaker.getUUID(), revisit);
        return response == null ? null : new Exchange(kind, token, topic.detail(), revisit, speaker.getUUID(),
                listener.getUUID(), seat(speaker), seat(listener), response);
    }

    /** 只描述台词。不能拿回答中的语气、物品名或职业名反推同好或亲历。 */
    private record Response(Component second, Component third) {
        static Response statement(Component line) { return new Response(line, null); }
    }

    private record Topic(Kind kind, String detail, boolean alt) {
        // 对可当场确认的三个主题，保留另一组问答用于隔日回访。
        boolean laterVariant() {
            return switch (kind) {
                case STUDY, BUILD, SPAR -> true;
                case WATCH -> false;
                default -> alt;
            };
        }

        Response response(Resident listener, UUID source, boolean revisit) {
            if (revisit) return Response.statement(text("answer", laterVariant()));
            if (kind == Kind.BOOK) return new Response(text("ask", alt), alt ? null : text("answer", false));
            if (!(listener.level() instanceof ServerLevel level)) return null;
            if (kind == Kind.REPAIR) {
                Resident original = level.getEntity(source) instanceof Resident r ? r : null;
                boolean close = FamiliarFaces.rank(level, listener, original) >= 3;
                if (close) return Response.statement(text("friend", alt));
                return new Response(text("ask", alt), text("answer", alt));
            }
            var at = context(level, listener);
            var topics = memory(listener);
            var own = topics.latest(at, kind.name());
            if (own != null && detail.equals(own.detail())) {
                // 本人也做过这类事，不推断在同一场次、同一本书或同一处建筑。
                switch (kind) {
                    case WORK, MEAL, STUDY, FIRE, WATCH, SPAR, DRINK -> {
                        return Response.statement(text("answer", true));
                    }
                    default -> { }
                }
            }

            ProfessionType job = listener.getIdentity().profession();
            if (kind == Kind.WORK && job.isReal() && job.getSerializedName().equals(detail)) {
                return Response.statement(Component.translatable("dialog.bmfstown.plaza.job",
                        Component.translatable(job.displayName())));
            }
            if (kind == Kind.STUDY && job == ProfessionType.SCHOLAR && !listener.getKnowledge().learnedSorted().isEmpty()) {
                return Response.statement(text("answer", true));
            }
            if (kind == Kind.BUILD && job == ProfessionType.STONEMASON) {
                // 只用材料常识；不声称自己见过喷泉、别人去过下界或听说过试炼密室。
                switch (detail) {
                    case "minecraft:andesite", "minecraft:granite", "minecraft:deepslate", "minecraft:blackstone" -> {
                        return Response.statement(Component.translatable("dialog.bmfstown.mason.material_discovery."
                                + detail.substring("minecraft:".length())));
                    }
                    default -> { }
                }
            }

            var ids = matchingPreferences(level);
            String exact = kind == Kind.MEAL ? PreferenceReplies.exactFood(ResourceLocation.parse(detail)) : null;
            Component opinion = PreferenceReplies.opinion(listener, ids, exact);
            if (opinion != null) return Response.statement(opinion);

            // 旧回执只支持“你上次提到”，不支持“我也做过”。仅限同一人、同一类及相同细节。
            var receipt = topics.heard(at);
            if ((kind == Kind.WORK || kind == Kind.MEAL) && receipt != null && kind.name().equals(receipt.subject())
                    && source.equals(receipt.source()) && receipt.day() < at.day() && detail.equals(receipt.detail())) {
                return new Response(text("return", true), text("answer", true));
            }

            // 逐组核对中英文的问答含义。没有口味或亲历，不能替听者许诺尝过、想吃或顶饿。
            return switch (kind) {
                case FIRE, WORK -> new Response(text("ask", false), text("answer", false));
                case WATCH -> new Response(text("ask", false), text("answer", true));
                case STUDY, BUILD, SPAR -> new Response(text("return", false), text("answer", false));
                case DRINK -> new Response(text("ask", alt), text("answer", alt));
                case MEAL -> null;
                default -> throw new IllegalStateException("Unexpected topic: " + kind);
            };
        }

        private java.util.Set<String> matchingPreferences(ServerLevel level) {
            return switch (kind) {
                case WORK -> java.util.Set.of(PreferenceContent.professionMatch(ProfessionType.byName(detail)));
                case BOOK, STUDY -> java.util.Set.of(PreferenceContent.id("hobby", PreferenceActivities.READING));
                case DRINK -> java.util.Set.of(PreferenceContent.id("hobby", PreferenceActivities.DRINKING));
                case FIRE -> java.util.Set.of(PreferenceContent.id("hobby", PreferenceActivities.CAMPFIRE));
                case WATCH, SPAR -> java.util.Set.of(PreferenceContent.id("hobby", PreferenceActivities.SPARRING));
                case BUILD -> PreferenceContent.blockMatches(level,
                        BuiltInRegistries.BLOCK.get(ResourceLocation.parse(detail)).defaultBlockState());
                case MEAL -> FoodPreferenceIndex.get(level).match(
                        BuiltInRegistries.ITEM.get(ResourceLocation.parse(detail)).getDefaultInstance());
                default -> java.util.Set.of();
            };
        }

        Component text(String mode, boolean variant) {
            String key = "dialog.bmfstown.life." + kind.name().toLowerCase(Locale.ROOT) + "." + mode;
            if (variant) key += ".alt";
            if (kind == Kind.WORK) {
                ProfessionType job = ProfessionType.byName(detail);
                return job.isReal() && job.getSerializedName().equals(detail)
                        ? Component.translatable(key, Component.translatable(job.displayName())) : null;
            }
            if (kind == Kind.REPAIR) {
                int sep = detail.indexOf('/');
                if (sep < 0) return null;
                String role = detail.substring(0, sep);
                ResourceLocation id = ResourceLocation.tryParse(detail.substring(sep + 1));
                if ((!role.equals("smith") && !role.equals("customer")) || id == null
                        || !BuiltInRegistries.ITEM.containsKey(id)) return null;
                return Component.translatable(key + "." + role, BuiltInRegistries.ITEM.get(id).getDescription());
            }
            if (kind == Kind.MEAL) {
                ResourceLocation food = ResourceLocation.tryParse(detail);
                return food == null || !BuiltInRegistries.ITEM.containsKey(food)
                        || BuiltInRegistries.ITEM.get(food) == net.minecraft.world.item.Items.AIR
                        ? null : Component.translatable(key, BuiltInRegistries.ITEM.get(food).getDescription());
            }
            if (kind != Kind.BUILD) return detail.isEmpty() ? Component.translatable(key) : null;
            ResourceLocation id = ResourceLocation.tryParse(detail);
            if (id == null || !BuiltInRegistries.BLOCK.containsKey(id)) return null;
            return Component.translatable(key, BuiltInRegistries.BLOCK.get(id).getName());
        }
    }

    record Exchange(Kind kind, UUID token, String detail, boolean revisit,
                    UUID speakerId, UUID listenerId, UUID speakerSeat, UUID listenerSeat, Response response) {
        Component closingLine() { return response.third(); }

        Component reply(Resident listener) {
            if (!listenerId.equals(listener.getUUID())) return null;
            // 选题时已保留两句或三句所需的时间；接话前重新核对资格，不改换台词或轮次。
            return response.equals(topic().response(listener, speakerId, revisit)) ? response.second() : null;
        }

        private Topic topic() { return new Topic(kind, detail, (token.hashCode() & 1) != 0); }

        Component line(boolean reply) {
            if (reply) return response.second();
            var topic = topic();
            return revisit ? topic.text("return", topic.laterVariant()) : topic.text("share", topic.alt());
        }

        private boolean proven(ServerLevel level, Resident speaker, Resident listener) {
            Resident original = revisit ? listener : speaker;
            var fact = memory(original).latest(context(level, original), kind.name());
            if (fact == null || !token.equals(fact.id()) || !detail.equals(fact.detail()) || !fact.told()
                    || !(revisit ? speakerId : listenerId).equals(fact.listener())) return false;
            if (!revisit) return !fact.heard();
            var at = context(level, speaker);
            var heard = memory(speaker).heard(at);
            return fact.heard() && !fact.followedUp() && heard != null && token.equals(heard.id())
                    && kind.name().equals(heard.subject()) && detail.equals(heard.detail())
                    && listenerId.equals(heard.source()) && heard.day() < at.day();
        }

        /** 只在第一句确实发出后扣除这一讲述机会。即使无人回答也不能反复开头。 */
        void opened(ServerLevel level, Resident speaker) {
            if (!revisit && memory(speaker).markTold(context(level, speaker), kind.name(), token, listenerId)
                    && kind == Kind.MEAL) markMeal(level, speaker.getIdentity().townId(), detail);
        }

        boolean stillValid(ServerLevel level, Resident speaker, Resident listener) {
            return speakerId.equals(speaker.getUUID()) && listenerId.equals(listener.getUUID())
                    && Objects.equals(speakerSeat, seat(speaker)) && Objects.equals(listenerSeat, seat(listener))
                    && ready(level, speaker, listener) && !com.bmf.bmfstown.entity.DylarMemory.active(speaker)
                    && !com.bmf.bmfstown.entity.DylarMemory.active(listener) && proven(level, speaker, listener);
        }

        /** 仅最后一句真正发出后调用。原经历不会因听说、追问和再遇而续期。 */
        boolean answered(ServerLevel level, Resident speaker, Resident listener) {
            if (!stillValid(level, speaker, listener)) return false;
            var at = context(level, speaker);
            var other = context(level, listener);
            return revisit ? memory(speaker).finishFollowup(at, kind.name(), token, other, memory(listener))
                    : memory(speaker).recordHearing(at, kind.name(), token, other, memory(listener));
        }
    }
}
