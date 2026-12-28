package com.bmf.bmfstown.book;

import java.util.Map;
import java.util.Collections;
import java.util.LinkedHashMap;

/**
 * 特殊书登记表（v0.11）：世界上有哪些特殊书，登记了才算存在——
 * 没登记的内容对抽奖系统来说不存在（与解锁登记表同一纪律）。
 *
 * <p>三本战士盾牌知识书可正常出版，试炼之卷只供旧档及调试使用。空出版池回退闲书
 * （与抽光同一效果）。在 {@link #bootstrap} 登记的可出版书目也会自动补进老城镇的奖池。
 *
 * <p>每条登记 = 一本特殊书的全部定义：id（奖池键）、内容单、
 * 习得时长（极乐迪斯科式“不同书不同长度”）、习得效果表。
 */
public final class SpecialBookRegistry {

    // 沿用试炼之卷的普通技能书研读时长（不适用于隐藏解锁书）。
    private static final long STANDARD_SKILL_BOOK_LEARN_TICKS = 6000L;

    // ---- 战士盾牌知识书 id ----
    /** 《御矢术》：远程威胁预警与举盾。 */
    public static final String SHIELD_MISSILE_GUARD_ID = "warrior_missile_guard";
    /** 《剑盾术》：观测近战节奏，攻击窗口放盾反击。 */
    public static final String SHIELD_SWORD_AND_SHIELD_ID = "warrior_sword_shield";
    /** 《盾阵战术》：持续举盾、放弃主动攻击、格挡击退 I。 */
    public static final String SHIELD_FORMATION_ID = "warrior_shield_formation";

    /** id → 书定义（含仅供调试习得的书）。LinkedHashMap 保持登记顺序。 */
    private static final Map<String, SpecialBook> BOOKS = new LinkedHashMap<>();

    /** 秘传书的成书键 → 同一定义。不是第二份书目，不能作为抽签或图鉴来源。 */
    private static final Map<String, SpecialBook> BY_UNLOCK = new LinkedHashMap<>();

    /**
     * id → 可出版的书（学者写书奖池）。与 {@link #BOOKS} 分开，是为了让
     * 正文/研读时长尚未定稿的知识书可以先用调试命令习得，而不进入正式奖池。
     */
    private static final Map<String, SpecialBook> PUBLISHABLE = new LinkedHashMap<>();

    /**
     * 一本特殊书的定义。
     *
     * @param id         唯一奖池键；秘传书的成书与研读另用 draft.unlockId
     * @param draft      内容单（职业强化书或隐藏解锁书）
     * @param learnTicks 装备后研读习得所需 tick（不同书不同长度）
     * @param effects    习得效果表（装备已学时生效；空表 = 纯收藏）
     */
    public record SpecialBook(String id, BookDraft draft, long learnTicks,
                              java.util.List<SpecialBookEffect> effects) {

        public SpecialBook {
            effects = java.util.List.copyOf(effects); // 防御性不可变
        }
    }

    /** 登记一本特殊书（同时进入学者出版奖池）。重复 id 拒收（早失败，防手滑写重）。 */
    public static void define(SpecialBook book) {
        define(book, true);
    }

    /**
     * 登记一本<b>仅调试/效果</b>的特殊书：{@code byId} 可查、命令可习得，
     * 但不进入学者写书奖池。用于正文与研读时长尚未定稿、但需要实机验证
     * 效果的知识书；正式定稿后改用 {@link #define(SpecialBook)} 即可入池。
     */
    public static void defineDebugOnly(SpecialBook book) {
        define(book, false);
    }

    static void defineOutsideLocalPool(SpecialBook book) { define(book, false); }

    private static void define(SpecialBook book, boolean publishable) {
        if (byId(book.id()) != null) {
            throw new IllegalStateException("特殊书重复登记: " + book.id());
        }
        if (book.draft() instanceof BookDraft.Unlock unlock && !book.id().equals(unlock.unlockId())) {
            if (byId(unlock.unlockId()) != null) {
                throw new IllegalStateException("特殊书解锁键冲突: " + unlock.unlockId());
            }
            BY_UNLOCK.put(unlock.unlockId(), book);
        }
        BOOKS.put(book.id(), book);
        if (publishable) {
            PUBLISHABLE.put(book.id(), book);
        }
    }

    public static SpecialBook byId(String id) {
        SpecialBook book = BOOKS.get(id);
        return book != null ? book : BY_UNLOCK.get(id);
    }

    /** 可出版的全部书（学者奖池用；只读视图）。 */
    public static Map<String, SpecialBook> all() {
        return Collections.unmodifiableMap(PUBLISHABLE);
    }

    /** 全部已登记的书，含仅调试习得的书（调试/图鉴用；只读视图）。 */
    public static Map<String, SpecialBook> allRegistered() {
        return Collections.unmodifiableMap(BOOKS);
    }

    /** 书目登记点（启动时调用一次）。 */
    public static void bootstrap() {
        // 保留旧手稿、成书、已学知识和管理员命令的解析，不再参与自然出版。
        KnowledgeBooks.register();
        defineDebugOnly(warriorSkillBook("test_warrior", SpecialBookEffect.Type.MELEE_DAMAGE, 15));

        // 正常出版：三本盾牌书复用试炼之卷的写作见习及普通技能书研读规则。
        define(warriorSkillBook(SHIELD_MISSILE_GUARD_ID, SpecialBookEffect.Type.SHIELD_MISSILE_GUARD, 0));
        define(warriorSkillBook(SHIELD_SWORD_AND_SHIELD_ID, SpecialBookEffect.Type.SHIELD_SWORD_AND_SHIELD, 0));
        define(warriorSkillBook(SHIELD_FORMATION_ID, SpecialBookEffect.Type.SHIELD_FORMATION, 0));
    }

    private static SpecialBook warriorSkillBook(String id, SpecialBookEffect.Type effect, int value) {
        return new SpecialBook(id, new BookDraft.Perk(id, "warrior", 0, 30),
                STANDARD_SKILL_BOOK_LEARN_TICKS, java.util.List.of(new SpecialBookEffect(effect, value)));
    }

    static {
        // ---- 秘传配方书（v0.12 炼金，用户 2026-11-05 定稿十条全上；Unlock 类，无卡点） ----
        // 成书即 unlockIfNew（全局酿造门禁开放）+ 可打开阅读（书页写底药+催化剂）。
        String[][] secretRecipes = {
                {"alchemy_haste", "unlock.alchemy.haste"},
                {"alchemy_resistance", "unlock.alchemy.resistance"},
                {"alchemy_absorption", "unlock.alchemy.absorption"},
                {"alchemy_health_boost", "unlock.alchemy.health_boost"},
                {"alchemy_luck", "unlock.alchemy.luck"},
                {"alchemy_wither", "unlock.alchemy.wither"},
                {"alchemy_blindness", "unlock.alchemy.blindness"},
                {"alchemy_darkness", "unlock.alchemy.darkness"},
                {"alchemy_nausea", "unlock.alchemy.nausea"},
                {"alchemy_mining_fatigue", "unlock.alchemy.mining_fatigue"},
                {"alchemy_levitation", "unlock.alchemy.levitation"},
        };
        for (String[] r : secretRecipes) {
            SpecialBook book = new SpecialBook(r[0],
                    new BookDraft.Unlock(r[1]), 2000L, java.util.List.of());
            define(book);
        }
    }

    private SpecialBookRegistry() {
    }
}
