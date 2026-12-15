package com.bmf.bmfstown.entity.profile;

import net.minecraft.util.RandomSource;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * 性格轴（v0.14 多轴改版，决策 #44）：每个镇民在各条轴上分别有一个 0~100 的连续值，
 * 出生按正态 μ=50 σ=15 抽取、截断到 [0,100]；40~60 为中性区（无标签、效果居中）。
 *
 * <p>二元性不是抽出来的，是读出来的——极名、文案、系数全部由轴值推导。
 * 数值公式统一在 {@link PersonalityFormulas}（服务端生效与客户端展示共用一份）。
 *
 * <p>首批 10 轴（2026-11-08 用户定稿）与旧 9 条词条的迁移映射：
 * <ul>
 *   <li>心态 HOPE = 乐观/悲观合并（全局心情修正系数）；</li>
 *   <li>攻击性 WARLIKE = 原好战槽；现控制切磋倾向，勇气独立；</li>
 *   <li>坚韧 GRIT = 抗压合并（心情打折线/罢工线位移）；</li>
 *   <li>勇气 COURAGE = 胆小（遇敌心情 + 逃跑/还手/锁敌行为）；</li>
 *   <li>旧暴力 CRUELTY 仅供旧档迁移；</li>
 *   <li>旧嫉妒 ENVY 仅供旧档迁移；</li>
 *   <li>社交 SOCIAL = 爱热闹（群体活动与独处偏向，区别于表达欲）；</li>
 *   <li>专注 FOCUS = 工作效率 ±5% + 摸鱼；</li>
 *   <li>好奇 CURIOUS = 造物观察偏向及追问意愿；</li>
 *   <li>晨夜 CHRONO = 作息偏移（夜猫子⇌早鸟）。</li>
 * </ul>
 */
public enum PersonalityAxis {

    /** 心态：悲观 ⇄ 乐观。 */
    HOPE("心态"),
    /** 好战：温和 ⇄ 好战。 */
    WARLIKE("攻击性"),
    /** 坚韧：脆弱 ⇄ 坚韧。 */
    GRIT("忍耐力"),
    /** 勇气：胆小 ⇄ 勇敢。 */
    COURAGE("勇气"),
    /** 旧暴力：冷存档槽，非玩法轴。 */
    CRUELTY("暴力"),
    /** 旧嫉妒：冷存档槽，非玩法轴。 */
    ENVY("嫉妒"),
    /** 社交：喜独处 ⇄ 爱扎堆。 */
    SOCIAL("社交"),
    /** 专注：毛躁 ⇄ 专注。 */
    FOCUS("注意力"),
    /** 好奇：懒得看 ⇄ 凑热闹。 */
    CURIOUS("好奇心"),
    /** 晨夜：夜猫子 ⇄ 早鸟。 */
    CHRONO("作息"),
    /** 表达欲：寡言 ⇄ 健谈。与是否愿意参加集体活动无关。 */
    EXPRESSION("表达欲");

    /** 存档槽数量。保留历史槽位；不要用它判断玩家可见轴的数量。 */
    public static final int COUNT = values().length;

    private static final List<PersonalityAxis> ACTIVE = Arrays.stream(values())
            .filter(PersonalityAxis::isActive).toList();

    public boolean isActive() {
        return this != CRUELTY && this != ENVY;
    }

    public static List<PersonalityAxis> activeAxes() {
        return ACTIVE;
    }

    /** 正态中心（中性值）。 */
    public static final int NEUTRAL = 50;
    /** 正态标准差。 */
    public static final int SIGMA = 15;
    /** 中性区下界（含）。 */
    public static final int NEUTRAL_MIN = 40;
    /** 中性区上界（含）。 */
    public static final int NEUTRAL_MAX = 60;

    private final String zhName;

    PersonalityAxis(String zhName) {
        this.zhName = zhName;
    }

    public String zhName() {
        return this.zhName;
    }

    /** 轴名语言 key。 */
    public String displayName() {
        return "personality.bmfstown.axis." + name().toLowerCase(Locale.ROOT);
    }

    /** 轴侧写语言 key（该轴的机制一句话说明）。 */
    public String descKey() {
        return "personality.bmfstown.axis.desc." + name().toLowerCase(Locale.ROOT);
    }

    /** 档位标签语言 key（tier 见 {@link #tierOf(int)}；中性档不显示无需文案）。 */
    public String tagKey(int tier) {
        return "personality.bmfstown.axis.tag." + tier + "." + name().toLowerCase(Locale.ROOT);
    }

    /**
     * 两极名语言 key（面板坐标条悬停提示用）：min=低值端、max=高值端。
     * 两极不是档位——只是告诉玩家轴的哪头是哪头，数值位置仍连续显示。
     */
    public String poleKey(boolean max) {
        return "personality.bmfstown.axis.pole." + (max ? "max." : "min.")
                + name().toLowerCase(Locale.ROOT);
    }

    /**
     * 档位划分（0~6）：0–9 / 10–24 / 25–39 / <b>40–60 中性</b> / 61–75 / 76–90 / 91–100。
     * 与矮人要塞概率表同构（0.4/2/8.5/78/8.5/2/0.4%）。
     */
    public static int tierOf(int v) {
        if (v <= 9) {
            return 0;
        }
        if (v <= 24) {
            return 1;
        }
        if (v <= 39) {
            return 2;
        }
        if (v <= NEUTRAL_MAX) {
            return 3;
        }
        if (v <= 75) {
            return 4;
        }
        if (v <= 90) {
            return 5;
        }
        return 6;
    }

    /**
     * 全轴随机抽取：每轴独立正态 μ=50 σ=15，截断 [0,100]。
     * 用于出生懒生成；只有不具备旧轴数据时也通过此入口。退休槽始终为中性，攻击性不限制勇气。
     */
    public static int[] rollAll(RandomSource random) {
        int[] values = new int[COUNT];
        Arrays.fill(values, NEUTRAL);
        for (PersonalityAxis axis : ACTIVE) {
            values[axis.ordinal()] = rollAxis(random);
        }
        return values;
    }

    /**
     * 实体存档与面板快照共用解码。旧十轴不重抽、不重新套用出生耦合。
     * 只在缺末轴时使用既有十轴的稳定散列播种，不消耗实体随机流；
     * 相同旧档即使在首次保存前重复加载，也得到相同结果。新版直接读回。
     */
    public static int[] fromStored(int[] raw) {
        if (raw == null || (raw.length != EXPRESSION.ordinal() && raw.length != COUNT)) {
            return null;
        }
        int[] out = new int[COUNT];
        for (int i = 0; i < raw.length; i++) {
            out[i] = clampAxis(raw[i]);
        }
        if (raw.length == EXPRESSION.ordinal()) {
            long seed = 0x455850524553534CL ^ java.util.Arrays.hashCode(raw);
            out[EXPRESSION.ordinal()] = rollAxis(RandomSource.create(seed));
        }
        return out;
    }

    private static int rollAxis(RandomSource random) {
        return clampAxis((int) Math.round(NEUTRAL + SIGMA * random.nextGaussian()));
    }

    /** 轴值钳制。 */
    public static int clampAxis(int v) {
        return Math.max(0, Math.min(100, v));
    }
}
