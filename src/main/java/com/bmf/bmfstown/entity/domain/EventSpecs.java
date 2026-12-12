package com.bmf.bmfstown.entity.domain;

import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.entity.profile.SkillType;
import com.bmf.bmfstown.leisure.CampfireRestActivity;
import com.bmf.bmfstown.leisure.TavernSong;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 事件声明总表（决策 #116）：所有 {@link EventSpec} 集中登记，
 * {@link Events} 通过 {@link #of(EventType)} 取用。
 *
 * <p>第二批起 24 条全量登记（每个 {@link EventType} 成员一条）；心情值 / 限流值
 * 均用 {@link java.util.function.IntSupplier} 延迟读 Config，保持游戏内可调不断电。
 * 契约测试遍历 {@link EventType#values()} 断言"每个成员都有声明"。
 */
public final class EventSpecs {

    private static final Map<EventType, EventSpec> TABLE = new EnumMap<>(EventType.class);
    // 全镇的空档天数、同一场的总人数、共享前奏、每句长度及完整收尾。
    public static final TavernSong.Rules TAVERN_SONG_RULES =
            new TavernSong.Rules(1, 4, 245, 61, 619, SoundEvents.NOTE_BLOCK_HARP.value(), SoundEvents.VILLAGER_AMBIENT);

    static {
        // 顺序即声明顺序。mood 声明的是"意图基准"（未经 HOPE、未经 clamp）；
        // HOPE 由 Events.happen 统一应用；喜好定稿明确固定增量。

        // ---- 偏好 / 生理（固定方向）----

        register(new EventSpec(EventType.ATE_FAVORED)
                .exactMood(3)
                .thought("ate_favored").positive()
                .clamp(ClampPolicy.NONE)
                // v0.16.8：气泡与印象记忆从广播层搬回本表（原来分居 DialogEngine / MemoryState）
                .bubble("eat_favored")
                .memory(MemoryKind.IMPRESSION, "eat_favored").plazaTopic());

        // PreferenceState owns the per-ID daily calendar. EventSpecs owns mood and thought effects.
        register(new EventSpec(EventType.PREFERENCE_LIKED)
                .exactMood(3).clamp(ClampPolicy.NONE).thought("preference_liked").positive());
        register(new EventSpec(EventType.PREFERENCE_DISLIKED)
                .exactMood(-3).clamp(ClampPolicy.NONE).thought("preference_disliked").negative());
        register(new EventSpec(EventType.BIOME_LIKED)
                .exactMood(1).clamp(ClampPolicy.NONE).thought("preference_liked").positive());

        register(new EventSpec(EventType.STARVING)
                .mood(Config.MOOD_STARVING::get).moodOverride()
                // 声明兜底键 starving_1；实际按连续天数由调用方覆盖 starving_1/2/3
                .thought("starving_1").negative()
                .interval(Config.MOOD_STARVING_INTERVAL::get)
                .clamp(ClampPolicy.NONE)
                .memory(MemoryKind.FIRM, "starving")
                .bubble("starving").plazaTopic());

        register(new EventSpec(EventType.JOB_LIKED)
                .mood(Config.MOOD_JOB_LIKED::get)
                .thought("job_liked").positive());

        register(new EventSpec(EventType.BLOCK_LIKED)
                .mood(Config.MOOD_BLOCK_LIKED::get)
                .thought("block_liked").positive());

        register(new EventSpec(EventType.ANIMAL_LIKED)
                .mood(Config.MOOD_ANIMAL_LIKED::get)
                .thought("animal_liked").positive()
                .daily(1));

        register(new EventSpec(EventType.COLOR_LIKED)
                .mood(Config.MOOD_COLOR_LIKED::get)
                .thought("color_liked").positive());

        register(new EventSpec(EventType.MUSIC_LIKED)
                .mood(Config.MOOD_MUSIC_LIKED::get)
                .thought("music_liked").positive()
                .daily(1));

        register(new EventSpec(EventType.WEATHER_DISLIKED)
                // 负面事件：Config 存的是幅度（正数），声明取负
                .mood(() -> -Config.MOOD_WEATHER_DISLIKED.get())
                .thought("weather_disliked").negative());

        register(new EventSpec(EventType.WEATHER_NEUTRAL)
                .thought("weather_neutral").neutral()
                // v0.16.8：天气台词搬回本表；变体（晴/雨/雷）由调用方运行时传入
                .bubble("weather")
                .memory(MemoryKind.IMPRESSION, "weather_neutral").plazaTopic());

        register(new EventSpec(EventType.MOB_DISLIKED)
                // 负面事件：Config 存的是幅度（正数），声明取负
                .mood(() -> -Config.MOOD_MOB_DISLIKED.get())
                .thought("mob_disliked").negative()
                .interval(Config.MOOD_MOB_DISLIKED_INTERVAL::get));

        // ---- 轴事件（数值由调用方按轴公式算好，base 经 moodOverride 传入）----

        register(new EventSpec(EventType.KILL)
                .mood(Config.MOOD_TRAIT_VALUE::get).moodOverride()
                .thought("kill").positive()
                .daily(Config.MOOD_TRAIT_KILL_DAILY_LIMIT::get));

        register(new EventSpec(EventType.KILL_NONE)
                .mood(Config.MOOD_TRAIT_VALUE::get).moodOverride()
                .thought("kill_none").negative());

        register(new EventSpec(EventType.TIMID_SCARED)
                .mood(Config.MOOD_TRAIT_VALUE::get).moodOverride()
                .thought("timid_scared").negative()
                .interval(Config.MOOD_TRAIT_TIMID_INTERVAL::get));

        register(new EventSpec(EventType.TIMID_SAFE)
                .mood(Config.MOOD_TRAIT_VALUE::get).moodOverride()
                .thought("timid_safe").positive());

        // 社交（2026-11-24 用户拍板：按性格分派事件，不做双向对冲）。
        // 「身边有人」只对爱扎堆的人（社交 >60）构成事件，「身边没人」只对爱清静的人
        // （社交 <40）构成事件；中间的人两种都不触发。所以两条都是单向正面，
        // 不需要 swing 分正负文案——说这句话的人必然是这个性格的人。
        register(new EventSpec(EventType.SOCIAL_CROWD)
                .mood(Config.MOOD_TRAIT_VALUE::get).moodOverride()
                .thought("social_crowd").positive());

        register(new EventSpec(EventType.SOCIAL_LONELY)
                .mood(Config.MOOD_TRAIT_VALUE::get).moodOverride()
                .thought("social_lonely").positive());

        register(new EventSpec(EventType.DEATH_NEARBY)
                .mood(Config.MOOD_TRAIT_VALUE::get).moodOverride()
                .thought("death_nearby").swing(PersonalityAxis.CRUELTY)
                .daily(Config.AXIS_DEATH_DAILY_LIMIT::get));

        register(new EventSpec(EventType.EXPLOSION_NEARBY)
                .mood(Config.MOOD_TRAIT_VALUE::get).moodOverride()
                .thought("explosion_nearby").swing(PersonalityAxis.CRUELTY)
                .daily(Config.AXIS_EXPLOSION_DAILY_LIMIT::get));

        register(new EventSpec(EventType.BIRTH_NEARBY)
                .mood(Config.MOOD_TRAIT_VALUE::get).moodOverride()
                .thought("birth_nearby").swing(PersonalityAxis.CRUELTY)
                .daily(Config.AXIS_BIRTH_DAILY_LIMIT::get));

        register(new EventSpec(EventType.GEAR_ENVY)
                .mood(Config.MOOD_TRAIT_VALUE::get).moodOverride()
                .thought("gear_envy").negative()
                .daily(Config.AXIS_GEAR_MOOD_DAILY_LIMIT::get));

        // 评价玩家（通用事件）：看见好装备就说一句，与嫉妒轴无关。
        // 只有 >80 才另走 GEAR_ENVY 扣心情、记想法——两条声明分开。
        register(new EventSpec(EventType.GEAR_SEEN)
                .bubble("gear")
                .daily(Config.AXIS_GEAR_PERSONAL_DAILY::get)         // 每人每天 N 次（默认 1）
                .townCooldown(Config.AXIS_GEAR_TOWN_COOLDOWN::get)); // 全镇 5 分钟一次

        // 老滚 5 彩蛋：战士看见玩家就说"我以前也是个冒险家"。
        // 不要求中箭、不带物品，只开口；限流与装备评价同口径（每人每日 1 + 全镇冷却）。
        register(new EventSpec(EventType.KNEE_ARROW)
                .bubble("knee")
                .daily(Config.AXIS_GEAR_PERSONAL_DAILY::get)
                .townCooldown(Config.AXIS_GEAR_TOWN_COOLDOWN::get));

        // 老滚 5 开场：玩家睡醒、身边有比他早起的人 → "你终于醒了"。
        // 全镇一天一次（24000t），不扣心情、不记想法。
        register(new EventSpec(EventType.WOKE_UP)
                .bubble("wake")
                .townCooldown(24_000));

        register(new EventSpec(EventType.NO_SLEEP)
                .mood(Config.MOOD_NO_SLEEP::get).moodOverride()
                .thought("no_sleep").negative()
                // 频率契约显式化：真实节流由 settleSleep 的夜账本保证（每天结算一次），
                // 但声明层仍写上 daily(1)——读声明即知上限，不靠调用点结构暗含；
                // 将来若加午睡等其他调用点，这里会真正挡住重复扣心情。
                .daily(1)
                .clamp(ClampPolicy.NONE)
                .memory(MemoryKind.FIRM, "sleepless")
                .bubble("sleepless").plazaTopic());

        // ---- 休闲 / 知识（第一批升格）----

        register(new EventSpec(EventType.READING)
                .mood(Config.LEISURE_MOOD_BONUS::get).moodOverride()
                .thought("reading").positive()
                .clamp(ClampPolicy.NONE));

        register(new EventSpec(EventType.TAVERN)
                .mood(Config.TAVERN_MOOD_BONUS::get).moodOverride()
                .thought("tavern").positive()
                .clamp(ClampPolicy.NONE));

        register(new EventSpec(EventType.LEARNED)
                .thought("learned").knowledge());
        register(new EventSpec(EventType.CAMPFIRE_REST)
                .behavior((resident, level) -> CampfireRestActivity.sit(resident, level, 600, 1200))
                .mood(3).thought("campfire_rest").positive().clamp(ClampPolicy.NONE));
        register(new EventSpec(EventType.TAUGHT_SKILL).mood(3)
                .openingBubble("dialog.bmfstown.teach.give")
                .skillXp(null, Config.TEACH_XP_GIVE::get)
                .thought("taught").positive().clamp(ClampPolicy.NONE));
        register(new EventSpec(EventType.RECEIVED_TEACHING).mood(3)
                .skillXp(null, Config.TEACH_XP_LEARN::get)
                .directBubble("dialog.bmfstown.teach.learn")
                .thought("received_teaching").positive().clamp(ClampPolicy.NONE));
        register(new EventSpec(EventType.SPAR_WON).mood(3).thought("spar_won").positive()
                .moodForResident(resident -> sparMood(true, resident.axisValue(PersonalityAxis.WARLIKE),
                        resident.axisValue(PersonalityAxis.COURAGE)))
                .skillXp(SkillType.COMBAT, Config.WARRIOR_XP_PER_KILL::get)
                .presentation(EventSpecs::playSparringHit).directBubble("dialog.bmfstown.spar.win")
                .clamp(ClampPolicy.NONE).memory(MemoryKind.IMPRESSION, "sparred"));
        register(new EventSpec(EventType.SPAR_LOST).mood(-3).thought("spar_lost").negative()
                .moodForResident(resident -> sparMood(false, resident.axisValue(PersonalityAxis.WARLIKE),
                        resident.axisValue(PersonalityAxis.COURAGE)))
                .skillXp(SkillType.COMBAT, Config.WARRIOR_XP_PER_KILL::get)
                .presentation(EventSpecs::playSparringHit).directBubble("dialog.bmfstown.spar.lose")
                .clamp(ClampPolicy.NONE).memory(MemoryKind.IMPRESSION, "sparred"));
        register(new EventSpec(EventType.TAVERN_SONG)
                .directBubble("dialog.bmfstown.sing")
                .behavior((resident, level) -> TavernSong.start(resident, level,
                        TAVERN_SONG_RULES, Config.TAVERN_SING_CHANCE.get())));
        register(new EventSpec(EventType.FOREIGN_VISIT_ARRIVED)
                .presentation(resident -> com.bmf.bmfstown.town.ForeignVisits.announce(
                        resident, "msg.bmfstown.foreign.arrived")));
        register(new EventSpec(EventType.FOREIGN_VISIT_DEPARTED)
                .presentation(resident -> com.bmf.bmfstown.town.ForeignVisits.announce(
                        resident, "msg.bmfstown.foreign.departed")));
        // One discovery per town and family. UnlockState owns that limit, sayDirect owns mouth busy.
        register(new EventSpec(EventType.MASON_MATERIAL_DISCOVERY)
                .openingBubble("dialog.bmfstown.mason.material_discovery"));
        register(new EventSpec(EventType.MASON_DECORATION_SWING)
                .presentation(resident -> resident.swing(net.minecraft.world.InteractionHand.MAIN_HAND)));

        // ---- 成长（v0.18）：段位跨越 / 满级 ----
        // 心情固定 +3（exactMood，不经 HOPE），想法带技能中文名（thoughtArg 运行时传）；
        // 这里只管个人反应。成长完成与首次传奇落档由 entity.SkillPromotion 同步编排。
        register(new EventSpec(EventType.SKILL_TIER_UP)
                .exactMood(3).thought("skill_tier_up").positive().clamp(ClampPolicy.NONE));
        register(new EventSpec(EventType.SKILL_MAXED)
                .exactMood(3).thought("skill_maxed").positive().clamp(ClampPolicy.NONE));
    }

    /** 人生节点按事实唯一键固化，不走饥饿与缺觉的累计路径。 */
    public static void rememberLoss(Resident friend, java.util.UUID deceased, String name, long day) {
        if (friend.level() instanceof net.minecraft.server.level.ServerLevel level) {
            long learned = com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(level);
            friend.getMemoryState().remember("loss:" + deceased, learned, "好友「" + name + "」去世了。", day);
        }
    }

    /** 只在图书馆结算成功后调用。学成属于读者本人，不是城镇首见或受苦铭记。 */
    public static void onBookLearned(net.minecraft.server.level.ServerLevel level, Resident reader,
                                     String bookId) {
        var book = com.bmf.bmfstown.book.SpecialBookRegistry.byId(bookId);
        if (book == null || !(book.draft() instanceof com.bmf.bmfstown.book.BookDraft.Perk perk)
                || !"warrior".equals(perk.professionId()) || !reader.getKnowledge().isLearned(bookId)) {
            return;
        }
        reader.remember("learned-book:" + bookId, com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(level),
                "学会了《" + com.bmf.bmfstown.chronicle.ChronicleNames.bookName(bookId) + "》。");
    }

    private static int sparMood(boolean won, int warlike, int courage) {
        if (warlike > 60) {
            return won ? 6 : -6;
        }
        return won ? 3 : courage < 35 ? -1 : -3;
    }

    public static EventType plazaTopic(String memory) {
        String key = "no_sleep".equals(memory) ? "sleepless" : memory;
        for (EventSpec spec : TABLE.values()) {
            if (spec.isPlazaTopic() && Objects.equals(spec.memoryKey(), key)) {
                return spec.type();
            }
        }
        return null;
    }

    private static void playSparringHit(Resident resident) {
        resident.swing(InteractionHand.MAIN_HAND, true);
        resident.playSound(SoundEvents.PLAYER_ATTACK_STRONG, 0.8F, 1.0F);
        resident.playSound(SoundEvents.VILLAGER_HURT, 0.65F, 1.0F);
    }

    private EventSpecs() {
    }

    private static void register(EventSpec spec) {
        spec.seal();
        EventSpec prev = TABLE.put(spec.type(), spec);
        if (prev != null) {
            throw new IllegalStateException("EventType 重复声明：" + spec.type());
        }
    }

    /** 取声明；未声明的类型直接抛。 */
    public static EventSpec of(EventType type) {
        EventSpec spec = TABLE.get(type);
        if (spec == null) {
            throw new IllegalStateException("EventType 未声明：" + type);
        }
        return spec;
    }

    public static boolean isDeclared(EventType type) {
        return TABLE.containsKey(type);
    }

    /** 已声明类型集合。 */
    public static Set<EventType> declaredTypes() {
        return Collections.unmodifiableSet(TABLE.keySet());
    }
}
