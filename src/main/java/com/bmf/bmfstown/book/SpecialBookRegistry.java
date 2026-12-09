package com.bmf.bmfstown.book;

import java.util.Map;
import java.util.Collections;
import java.util.LinkedHashMap;

/**
 * 特殊书登记表（v0.11）：世界上有哪些特殊书，登记了才算存在——
 * 没登记的内容对抽奖系统来说不存在（与解锁登记表同一纪律）。
 *
 * <p><b>当前只有一本测试书 + 三本战士盾牌知识书</b>（后者暂为调试习得，
 * 正文和正式研读时长未定稿，不进出版池）。空出版池 = 回退闲书（与“抽光”
 * 同一效果）。正式书单定稿后往 {@link #bootstrap} 里追加即可，机制零改动，
 * 老城镇自动入池（奖池补登记机制）。
 *
 * <p>每条登记 = 一本特殊书的全部定义：id（奖池键）、内容单、
 * 习得时长（极乐迪斯科式“不同书不同长度”）、习得效果表。
 */
public final class SpecialBookRegistry {

    // ---- 战士盾牌知识书 id（2026-12-09 第二批；正文与正式研读时长待定稿）----
    /** 《御矢术》：远程威胁预警与举盾。 */
    public static final String SHIELD_MISSILE_GUARD_ID = "warrior_missile_guard";
    /** 《剑盾术》：观测近战节奏，攻击窗口放盾反击。 */
    public static final String SHIELD_SWORD_AND_SHIELD_ID = "warrior_sword_shield";
    /** 《盾阵战术》：持续举盾、放弃主动攻击、格挡击退 I。 */
    public static final String SHIELD_FORMATION_ID = "warrior_shield_formation";

    /** id → 书定义（含仅供调试习得的书）。LinkedHashMap 保持登记顺序。 */
    private static final Map<String, SpecialBook> BOOKS = new LinkedHashMap<>();

    /**
     * id → 可出版的书（学者写书奖池）。与 {@link #BOOKS} 分开，是为了让
     * 正文/研读时长尚未定稿的知识书可以先用调试命令习得，而不进入正式奖池。
     */
    private static final Map<String, SpecialBook> PUBLISHABLE = new LinkedHashMap<>();

    /**
     * 一本特殊书的定义。
     *
     * @param id         唯一键（奖池键 / 书 NBT 里的 perkId / unlockId）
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

    private static void define(SpecialBook book, boolean publishable) {
        if (BOOKS.containsKey(book.id())) {
            throw new IllegalStateException("特殊书重复登记: " + book.id());
        }
        BOOKS.put(book.id(), book);
        if (publishable) {
            PUBLISHABLE.put(book.id(), book);
        }
    }

    public static SpecialBook byId(String id) {
        return BOOKS.get(id);
    }

    /** 可出版的全部书（学者奖池用；只读视图）。 */
    public static Map<String, SpecialBook> all() {
        return Collections.unmodifiableMap(PUBLISHABLE);
    }

    /** 全部已登记的书，含仅调试习得的书（调试/图鉴用；只读视图）。 */
    public static Map<String, SpecialBook> allRegistered() {
        return Collections.unmodifiableMap(BOOKS);
    }

    /**
     * 书目登记点（启动时调用一次）。正式书单<b>用户还没定稿</b>——
     * 目前只有一本 ⚠ <b>测试书</b>（用户认可：用于打通学者线实测，
     * 书单定稿后删除）。空池 = 回退闲书（与"抽光"同一效果）。
     * 效果框架（{@link SpecialBookEffect}）与研读/单选链路已就绪，
     * 正式书目在这里 define 即生效。
     */
    public static void bootstrap() {
        // ---- ⚠ 测试书（测完即删）：战士书，有观察挂点，全链路可测 ----
        // 覆盖：写书抽取 → 50% 卡点 → 跟随见习 → 观战计数解除 → 写完
        //       → 架上阅读学成 → 效果单选生效 → 近战伤害 +15% 验数
        define(new SpecialBook("test_warrior",
                new BookDraft.Perk("test_warrior", "warrior", 0, 30),
                6000L, // 研读 6000t（游戏 6 小时 = 现实 5 分钟），几个休闲段可学完
                java.util.List.of(new SpecialBookEffect(
                        SpecialBookEffect.Type.MELEE_DAMAGE, 15))));

        // ---- 战士盾牌知识书（第二批，2026-12-09 用户定稿三条机制）----
        // 正文与正式研读时长尚未定稿，因此只登记为调试/效果书：
        //   /bmfstown booklearn <目标> warrior_missile_guard
        // 不进入学者写书奖池，避免未定稿书目提前流出（出版池保持原样）。
        // 研读时长暂沿用 test_warrior 的 6000t / 战士 0→30 实践基线，
        // 仅作为可复用占位，不是正式数值；正式定稿后改 define() 入池。
        defineDebugOnly(new SpecialBook(SHIELD_MISSILE_GUARD_ID,
                new BookDraft.Perk(SHIELD_MISSILE_GUARD_ID, "warrior", 0, 30),
                6000L,
                java.util.List.of(new SpecialBookEffect(
                        SpecialBookEffect.Type.SHIELD_MISSILE_GUARD, 0))));
        defineDebugOnly(new SpecialBook(SHIELD_SWORD_AND_SHIELD_ID,
                new BookDraft.Perk(SHIELD_SWORD_AND_SHIELD_ID, "warrior", 0, 30),
                6000L,
                java.util.List.of(new SpecialBookEffect(
                        SpecialBookEffect.Type.SHIELD_SWORD_AND_SHIELD, 0))));
        defineDebugOnly(new SpecialBook(SHIELD_FORMATION_ID,
                new BookDraft.Perk(SHIELD_FORMATION_ID, "warrior", 0, 30),
                6000L,
                java.util.List.of(new SpecialBookEffect(
                        SpecialBookEffect.Type.SHIELD_FORMATION, 0))));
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
            BOOKS.put(r[0], book);
            PUBLISHABLE.put(r[0], book);
        }
    }

    private SpecialBookRegistry() {
    }
}
