package com.bmf.bmfstown.preference;

import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.PreferenceView;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import net.minecraft.network.chat.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 社交喜好只表达正向选择。定义不是随机池，不凭轴值替本人写入喜好，
 * 也不为了新增定义重抽旧档。与普通项目共用同一基础、修正和快照路径。
 */
public final class SocialPreferences {
    private SocialPreferences() {}

    public static final String CATEGORY = "social";
    public static final String SOLITUDE = PreferenceContent.own(CATEGORY, "solitude");
    public static final String GROUP = PreferenceContent.own(CATEGORY, "group");

    private record Pole(PersonalityAxis axis, boolean high) {
        boolean matches(Resident other) {
            int value = other.axisValue(axis);
            return high ? value > PersonalityAxis.NEUTRAL_MAX : value < PersonalityAxis.NEUTRAL_MIN;
        }
    }

    private static final Map<String, Pole> POLES;
    static {
        var poles = new HashMap<String, Pole>();
        for (var axis : PersonalityAxis.values()) {
            poles.put(admire(axis, false), new Pole(axis, false));
            poles.put(admire(axis, true), new Pole(axis, true));
        }
        POLES = Map.copyOf(poles);
    }

    public static String admire(PersonalityAxis axis, boolean high) {
        return PreferenceContent.own(CATEGORY, "admire/" + axis.name().toLowerCase(Locale.ROOT)
                + (high ? "/max" : "/min"));
    }

    static void register(Map<String, Component> names) {
        names.put(SOLITUDE, Component.translatable("preference.bmfstown.social.solitude"));
        names.put(GROUP, Component.translatable("preference.bmfstown.social.group"));
        POLES.forEach((id, pole) -> names.put(id, pole.axis() == PersonalityAxis.CHRONO
                ? Component.translatable(pole.high() ? "preference.bmfstown.social.early_birds"
                        : "preference.bmfstown.social.night_owls")
                : Component.translatable("preference.bmfstown.social.person",
                        Component.translatable(pole.axis().poleKey(pole.high())))));
    }

    /**
     * 只看发言者本人的有效欣赏对象；命中一次即止，未命中不扣分。
     * 尚无明确对象时，保留旧版择伴试验的 UUID 权重，不向存档或面板写入推测。
     */
    public static boolean admiresForSelection(UUID speaker, List<PreferenceView> views, Resident other) {
        boolean explicit = false;
        for (var view : views) {
            if (!view.liked()) continue;
            var pole = POLES.get(view.id());
            if (pole == null) continue;
            explicit = true;
            if (pole.matches(other)) return true;
        }
        if (explicit) return false;
        long mix = speaker.getMostSignificantBits() ^ Long.rotateLeft(speaker.getLeastSignificantBits(), 17);
        var axis = PersonalityAxis.values()[(int) Math.floorMod(mix, (long) PersonalityAxis.COUNT)];
        return new Pole(axis, ((mix >>> 8) & 1L) == 0L).matches(other);
    }
}
