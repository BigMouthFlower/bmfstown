package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.PreferenceView;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.entity.profile.WeatherPref;
import com.bmf.bmfstown.preference.PreferenceContent;
import com.bmf.bmfstown.preference.food.FoodPreferenceIndex;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;

import java.util.Locale;
import java.util.Set;

/** 日常偏好接话的证据与文案；不生成喜好、不改关系、不抽表达概率。 */
final class PreferenceReplies {
    private PreferenceReplies() {}

    enum Family {
        FOOD, ANIMAL, WEATHER, COLOR, ACTIVITY, PROFESSION, MATERIAL, PLANT, PLACE, OTHER;

        static Family of(String id) {
            int colon = id.indexOf(':'), slash = id.indexOf('/', colon + 1);
            if (colon < 0 || slash < 0) return OTHER;
            return switch (id.substring(colon + 1, slash)) {
                case "food" -> FOOD;
                case "animal", "hostile" -> ANIMAL;
                case "weather" -> WEATHER;
                case "color" -> COLOR;
                case "hobby" -> ACTIVITY;
                case "job" -> PROFESSION;
                case "wood", "stone", "building", "decoration" -> MATERIAL;
                case "flower", "plant" -> PLANT;
                case "biome" -> PLACE;
                default -> OTHER;
            };
        }
    }

    enum Kind { SHARED_LIKE, DISLIKE, EXPERIENCED, CURIOUS, NEUTRAL }
    record Reply(Component line, Kind kind) {}

    /** 直接分享偏好：只有同一稳定 ID 且都有效喜欢，才能说“我也喜欢”。 */
    static Reply answer(ServerLevel level, Resident listener, PreferenceView subject) {
        if (subject == null || !subject.liked()) return null;
        for (var view : listener.effectivePreferenceViews()) {
            if (!view.id().equals(subject.id())) continue;
            return view.liked()
                    ? new Reply(Component.translatable("dialog.bmfstown.plaza.also_like", subject.name()), Kind.SHARED_LIKE)
                    : new Reply(Component.translatable("dialog.bmfstown.plaza.differ", subject.name()), Kind.DISLIKE);
        }
        var family = Family.of(subject.id());
        if (experienced(level, listener, subject.id(), family)) {
            return line(family, Kind.EXPERIENCED, subject.name());
        }
        return contextual(listener, family, subject.name());
    }

    /** 对事实作出评价不代表讲述者也喜欢它，因此不能用“我也喜欢”。 */
    static Component opinion(Resident listener, Set<String> candidates, String exact) {
        PreferenceView selected = null;
        for (var view : listener.effectivePreferenceViews()) {
            if (!candidates.contains(view.id())) continue;
            if (selected == null || view.id().equals(exact)) selected = view;
        }
        if (selected == null) return null;
        return Component.translatable(selected.liked() ? "dialog.bmfstown.plaza.like"
                : "dialog.bmfstown.plaza.differ", selected.name());
    }

    /** 未证实喜恶或亲历：好奇者表达意愿，其他人用不声称事实的短陈述。 */
    static Reply contextual(Resident listener, Family family, Component subject) {
        return line(family, listener.axisValue(PersonalityAxis.CURIOUS) > PersonalityAxis.NEUTRAL_MAX
                ? Kind.CURIOUS : Kind.NEUTRAL, subject);
    }

    static String exactFood(ResourceLocation item) {
        return FoodPreferenceIndex.PREFIX + "item/" + item.getNamespace() + "/" + item.getPath();
    }

    private static Reply line(Family family, Kind kind, Component subject) {
        String prefix = "dialog.bmfstown.preference.reply." + family.name().toLowerCase(Locale.ROOT) + ".";
        return new Reply(Component.translatable(prefix + kind.name().toLowerCase(Locale.ROOT), subject), kind);
    }

    private static boolean experienced(ServerLevel level, Resident listener, String id, Family family) {
        return switch (family) {
            case WEATHER -> {
                var local = WeatherPref.experiencedAt(level, listener.blockPosition());
                yield local != null && id.equals(PreferenceContent.own("weather", local.name().toLowerCase(Locale.ROOT)));
            }
            case PLACE -> id.equals(PreferenceContent.biomeMatch(level, listener.blockPosition()));
            case FOOD, COLOR, ACTIVITY, PROFESSION, MATERIAL, PLANT ->
                    LifeStories.hasFirsthandPreferenceExperience(level, listener, id);
            // 观察过某种动物的想法或显示文字不是可核对的物种身份证据；不根据文案反推亲历。
            case ANIMAL, OTHER -> false;
        };
    }
}
