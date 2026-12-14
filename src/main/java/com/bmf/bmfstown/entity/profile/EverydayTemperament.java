package com.bmf.bmfstown.entity.profile;

import com.bmf.bmfstown.entity.Resident;
import org.jetbrains.annotations.Nullable;

/** 只在已有选择机会内调整倾向。不创设行为、关系、知识，也不替代地点合法性检查。 */
public final class EverydayTemperament {
    private EverydayTemperament() {}

    /** 中性的微小偏差不变成行为标签；远端收敛，避免极值完全支配决定。 */
    public static double tendency(int value) {
        int v = PersonalityAxis.clampAxis(value);
        if (v > PersonalityAxis.NEUTRAL_MAX) return Math.min(1, (v - PersonalityAxis.NEUTRAL_MAX) / 20.0);
        if (v < PersonalityAxis.NEUTRAL_MIN) return Math.max(-1, (v - PersonalityAxis.NEUTRAL_MIN) / 20.0);
        return 0;
    }

    /** 已有合法话题时的开场选择；0、1 分别为禁止和必定，不能由个性翻转。 */
    public static double followUpChance(Resident listener, double base) {
        if (base <= 0 || base >= 1) return Math.clamp(base, 0, 1);
        double bias = .40 * tendency(listener.axisValue(PersonalityAxis.CURIOUS));
        if (listener.getTraitState().trait() == TraitType.STORY_LISTENER) bias += .45;
        return base + Math.min(base, 1 - base) * bias;
    }

    public static Sightseeing sightseeing(Resident resident) {
        return new Sightseeing(resident.axisValue(PersonalityAxis.CURIOUS),
                resident.axisValue(PersonalityAxis.SOCIAL), resident.getTraitState().trait());
    }

    /** 现有观景目标抽取。recent 只认本人刚刚实际看过的位置，并非对其他位置的“首次发现”。 */
    public record Sightseeing(int curiosity, int sociability, @Nullable TraitType trait) {
        public static final Sightseeing NEUTRAL = new Sightseeing(50, 50, null);

        public double weight(double heat, double distance, int crowd, boolean recent) {
            double change = 1 + (3 + 2 * tendency(curiosity)) * heat;
            double reach = trait == TraitType.RAMBLER ? 48 : 24;
            double congestion = 1 + crowd * (1 - .55 * tendency(sociability));
            double revisit = recent ? (trait == TraitType.REGULAR ? .85 : .25) : 1;
            return change * revisit / (1 + distance / reach) / congestion;
        }

        /** 单一目的地也要允许个体选择。喜静者更避人群，喜新者更重视正在变化的地方。 */
        public double acceptance(double heat, int crowd, boolean recent) {
            double curiosityBias = .22 * tendency(curiosity) * (2 * heat - 1);
            double interest = Math.clamp(.35 + .65 * heat + curiosityBias, .10, 1);
            double congestion = 1 + crowd * .5 * (1 - .55 * tendency(sociability));
            double revisit = recent ? (trait == TraitType.REGULAR ? .90 : .40) : 1;
            return interest * revisit / congestion;
        }
    }
}
