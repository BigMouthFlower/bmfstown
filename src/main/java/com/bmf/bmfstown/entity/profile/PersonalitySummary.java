package com.bmf.bmfstown.entity.profile;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** 返回简短侧写的翻译键。只描述既有人格倾向，不虚构去过的地点、人物或经历。 */
public final class PersonalitySummary {
    private PersonalitySummary() {}

    public static List<String> keys(int[] axes) {
        if (axes == null || axes.length != PersonalityAxis.COUNT) return List.of();
        return Arrays.stream(PersonalityAxis.values())
                .filter(axis -> Math.abs(axes[axis.ordinal()] - PersonalityAxis.NEUTRAL) >= 26)
                .sorted(Comparator.<PersonalityAxis>comparingInt(
                        axis -> Math.abs(axes[axis.ordinal()] - PersonalityAxis.NEUTRAL))
                        .reversed().thenComparing(PersonalityAxis::name))
                .limit(2)
                .map(axis -> "personality.bmfstown.summary." + axis.name().toLowerCase(Locale.ROOT)
                        + (axes[axis.ordinal()] > PersonalityAxis.NEUTRAL ? ".high" : ".low"))
                .toList();
    }
}
