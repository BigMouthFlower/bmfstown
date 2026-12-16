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
 * 只登记正向社交喜好。欣赏别人的性格与本人性格、独处或群体倾向彼此独立。
 * 未具备欣赏的镇民从全体性格两端中补一项，之后只看正式生效的选择。
 */
public final class SocialPreferences {
    private SocialPreferences() {}

    public static final String CATEGORY = "social";
    public static final String SOLITUDE = PreferenceContent.own(CATEGORY, "solitude");
    public static final String GROUP = PreferenceContent.own(CATEGORY, "group");

    private record Pole(PersonalityAxis axis, boolean high) {
        boolean matches(Resident other) {
            if (!axis.isActive()) return false;
            int value = other.axisValue(axis);
            return high ? value > PersonalityAxis.NEUTRAL_MAX : value < PersonalityAxis.NEUTRAL_MIN;
        }
    }

    private static final Map<String, Pole> POLES;
    static final List<String> APPRECIATIONS;
    static {
        var poles = new HashMap<String, Pole>();
        for (var axis : PersonalityAxis.values()) {
            poles.put(admire(axis, false), new Pole(axis, false));
            poles.put(admire(axis, true), new Pole(axis, true));
        }
        POLES = Map.copyOf(poles);
        APPRECIATIONS = POLES.entrySet().stream().filter(e -> e.getValue().axis().isActive())
                .map(Map.Entry::getKey).sorted().toList();
    }

    public static String admire(PersonalityAxis axis, boolean high) {
        return PreferenceContent.own(CATEGORY, "admire/" + axis.name().toLowerCase(Locale.ROOT)
                + (high ? "/max" : "/min"));
    }

    static void register(Map<String, Component> names) {
        names.put(SOLITUDE, Component.translatable("preference.bmfstown.social.solitude"));
        names.put(GROUP, Component.translatable("preference.bmfstown.social.group"));
        for (String id : APPRECIATIONS) {
            var pole = POLES.get(id);
            names.put(id, pole.axis() == PersonalityAxis.CHRONO
                ? Component.translatable(pole.high() ? "preference.bmfstown.social.early_birds"
                        : "preference.bmfstown.social.night_owls")
                : Component.translatable("preference.bmfstown.social.person",
                        Component.translatable(pole.axis().poleKey(pole.high()))));
        }
    }

    public static boolean isAppreciation(String id) {
        return id != null && POLES.containsKey(id);
    }

    /** 历史 ID 保留原义于 NBT，但不再出现在客户端或参与新互动。 */
    public static boolean isRetiredAppreciation(String id) {
        var pole = id == null ? null : POLES.get(id);
        return pole != null && !pole.axis().isActive();
    }

    /** 只用发言者的有效喜好；单向命中一次即止，不把未命中当作厌恶。 */
    public static boolean admiresForSelection(List<PreferenceView> views, Resident other) {
        for (var view : views) {
            if (!view.liked()) continue;
            var pole = POLES.get(view.id());
            if (pole != null && pole.matches(other)) return true;
        }
        return false;
    }

    /** 只在真实完成的当面交谈后揭晓本人的欣赏。选同伴、看到面板都不是触发。 */
    public static void revealAfterReply(net.minecraft.server.level.ServerLevel level, Resident self, Resident other) {
        if (!PreferenceMasquerade.applies(self)) return;
        var matching = new java.util.HashSet<String>();
        for (var view : self.effectivePreferenceViews()) {
            var pole = POLES.get(view.id());
            if (view.liked() && pole != null && pole.matches(other)) matching.add(view.id());
        }
        PreferenceMasquerade.reveal(self, level, matching);
    }

    /** 兼容已有调用；不再以人物 UUID 猜测未登记的欣赏。 */
    public static boolean admiresForSelection(UUID speaker, List<PreferenceView> views, Resident other) {
        return admiresForSelection(views, other);
    }
}
