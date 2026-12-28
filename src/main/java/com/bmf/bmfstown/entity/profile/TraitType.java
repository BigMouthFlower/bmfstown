package com.bmf.bmfstown.entity.profile;

import net.minecraft.util.RandomSource;
import org.jetbrains.annotations.Nullable;

/**
 * 镇民特性的稳定标识与统一抽取池。全部 18 项有效特性并列互斥，
 * 从同一权重池抽取（默认权重均为 1）；仁慈、残暴、攀比不再独立附加。
 *
 * <p>DylarMemory 管失忆和恢复，SelflessGuard 管代受伤害，
 * PreferenceMasquerade 管喜好揭晓，KnightDogs 与 MountGoal 管狗骑兵，
 * SecondAuthors 与 BookCredits 管普通书出版署名。
 *
 * <p>自毁倾向尚无自然行为；同理心属于有效特性，但自然开导目前未开放。
 * 爱逛街、认地方、爱听故事仅保留旧档标识和枚举序号，不再抽取、指派或生效。
 */
public enum TraitType {

    WANDERLUST("wanderlust", "漫游癖"),
    FLIGHTY("flighty", "轻浮"),
    DRUMMER("drummer", "鼓手主唱"),
    WALRUS("walrus", "海象"),
    GATTACA("gattaca", "GATTACA"),
    ENDERSTEP("enderstep", "末影步"),
    SELF_DESTRUCT("self_destruct", "自毁倾向"),
    EGGMAN("eggman", "蛋蛋人"),
    DOG_RIDER("dog_rider", "狗骑兵"),
    DYLAR("dylar", "Dylar实验对象"),
    GHOSTWRITER("ghostwriter", "第二作者"),
    SELFLESS("selfless", "舍己为人"),
    DUPLICITY("duplicity", "口是心非"),
    FOOL_SAGE("fool_sage", "大智若愚"),
    RAMBLER("rambler", "爱逛街"),
    REGULAR("regular", "认地方"),
    STORY_LISTENER("story_listener", "爱听故事"),
    /** 沿用统一特性权重池，默认权重 1；既有镇民不补发。 */
    EMPATHY("empathy", "同理心"),
    MERCIFUL("merciful", "仁慈"),
    CRUEL("cruel", "残暴"),
    COMPARATIVE("comparative", "攀比"),
    MAN_IN_CASE("man_in_case", "装在套子里的人"),
    OBSESSIVE("obsessive", "强迫症"),
    FRANKENSTEIN("frankenstein", "弗兰肯斯坦的怪物"),
    QUIXOTE("quixote", "堂吉诃德");

    private static final TraitType[] ACTIVE = java.util.Arrays.stream(values())
            .filter(TraitType::isCongenital).toArray(TraitType[]::new);

    /** 三个退休标识保留枚举序号与旧档迁移，不再进入抽取池、指令或效果分支。 */
    public boolean isRetiredPrimary() {
        return this == RAMBLER || this == REGULAR || this == STORY_LISTENER;
    }

    /** 当前有效特性；与退役三项相对，全部 18 项并列互斥。 */
    public boolean isPrimary() {
        return !isRetiredPrimary();
    }

    /** Acquired traits are valid on a person, but never in the birth pool. */
    public boolean isCongenital() { return isPrimary() && this != FRANKENSTEIN; }

    private final String id;
    private final String displayName;

    TraitType(String id, String displayName) {
        this.id = id;
        this.displayName = displayName;
    }

    /** NBT / 网络传输用稳定 id（发布后不改名）。 */
    public String id() {
        return this.id;
    }

    /** 语言文件 key（UI 显示走翻译）。 */
    public String displayName() {
        return "trait.bmfstown." + this.id;
    }

    /** 等概率随机抽一个（配置未加载时的兜底）。 */
    public static TraitType random(RandomSource random) {
        return ACTIVE[random.nextInt(ACTIVE.length)];
    }

    /**
     * 加权随机抽一个（v0.9.1：权重数据结构，为词条扩容打底）。
     *
     * <p>权重来自 {@code Config.TRAITS_WEIGHT_OVERRIDES} 覆盖表（"特性id:权重"），
     * 未列出的默认 1——默认空表 = 全部候选等概率。
     * 权重 0 = 该特性禁用；全部为 0 时兜底回等概率。
     * <b>永远返回非 null</b>——不设"空特性"（用户定稿：全员必抽，只做概率结构）。
     */
    public static TraitType weightedRandom(RandomSource random) {
        java.util.Map<String, Long> weights = new java.util.HashMap<>();
        for (TraitType t : ACTIVE) {
            weights.put(t.id, 1L);
        }
        boolean loaded = com.bmf.bmfstown.config.Config.SPEC.isLoaded();
        if (loaded) {
            for (String entry : com.bmf.bmfstown.config.Config.TRAITS_WEIGHT_OVERRIDES.get()) {
                int i = entry.indexOf(':');
                if (i <= 0) {
                    continue;
                }
                try {
                    // 单条上限 10 万：防手滑巨数把总分顶爆 int
                    long w = Math.min(100_000L, Long.parseLong(entry.substring(i + 1).trim()));
                    if (w >= 0) {
                        weights.put(entry.substring(0, i).trim(), w);
                    }
                } catch (NumberFormatException ignored) {
                    // 坏条目跳过，不影响其他权重
                }
            }
        }
        int total = 0;
        for (TraitType t : ACTIVE) {
            total += weights.get(t.id);
        }
        if (total <= 0) {
            return random(random); // 全 0 兜底：等概率
        }
        int point = random.nextInt(total);
        for (TraitType t : ACTIVE) {
            point -= weights.get(t.id);
            if (point < 0) {
                return t;
            }
        }
        return random(random); // 理论不可达，防御兜底
    }

    /** 读回：不认识的 id 返回 null，由特性域单独保留。 */
    @Nullable
    public static TraitType byId(String id) {
        for (TraitType t : values()) {
            if (t.id.equals(id)) {
                return t;
            }
        }
        return null;
    }
}
