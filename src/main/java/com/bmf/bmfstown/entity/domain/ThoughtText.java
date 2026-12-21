package com.bmf.bmfstown.entity.domain;

import com.bmf.bmfstown.book.BookLexicon;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.SkillType;
import com.bmf.bmfstown.entity.profile.WeatherPref;
import com.bmf.bmfstown.town.ForeignVisitsData;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.UseAnim;

import java.util.Locale;
import java.util.UUID;
import java.util.function.BiFunction;

/**
 * 想法的显示参数。只记现场可确认的对象，不从事后的偏好、住宅或同名实体反推。
 * 沿用 Arg 字段：非人物保存可本地化的对象名；人物姓名快照另带可选 UUID。
 * 无参数的旧事件继续使用原文键，缺少必需参数的旧档改用无名句式。
 */
public final class ThoughtText {
    private static final String DETAIL = "mood.bmfstown.detail.";
    private static final String UNKNOWN = "mood.bmfstown.unknown.";
    private static final int MAX_ARGUMENT = 2048;

    private ThoughtText() {}

    private static String subject(String kind, Component name) {
        // 不序列化物品栈、实体或交互数据。模组扩展缺少译名时宁可沿用无参句式。
        try {
            var json = ComponentSerialization.CODEC.encodeStart(JsonOps.INSTANCE, name).result();
            if (json.isEmpty()) return null;
            String arg = kind + ":" + json.get();
            return arg.length() <= MAX_ARGUMENT ? arg : null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    public static String label(Component name) {
        return subject("label", name);
    }

    public static String weather(WeatherPref current) {
        return label(Component.translatable("preference.bmfstown.weather." + current.name().toLowerCase(Locale.ROOT)));
    }

    public static String preference(String id, Component name) {
        String kind = id.startsWith("bmfstown:weather/") ? "weather"
                : id.startsWith("bmfstown:hobby/") ? "hobby"
                : id.startsWith("bmfstown:job/") ? "job"
                : id.startsWith("bmfstown:biome/") ? "biome"
                : id.startsWith("bmfstown:color/") ? "color"
                : id.startsWith("bmfstown:hostile/") ? "hostile"
                : id.startsWith("bmfstown:special/") ? "special" : "label";
        return subject(kind, name);
    }

    private static Component itemName(ItemStack stack) {
        if (stack.is(Items.MILK_BUCKET)) return Component.translatable("pref.bmfstown.food.item.minecraft.milk_bucket");
        // 以物品本身为准，避免把铁砧改名、悬停数据等当作食材或装备种类。
        return Component.translatable(stack.getDescriptionId());
    }

    public static String item(ItemStack stack) {
        return stack == null || stack.isEmpty() ? null : label(itemName(stack));
    }

    public static String meal(ItemStack stack, Component reason) {
        String kind = stack.getUseAnimation() == UseAnim.DRINK ? "drink" : "food";
        Component item = itemName(stack);
        if (reason == null) return subject(kind, item);
        // 喜好若是原料或类别，不能写成此人拥有一道具体菜品的喜好。
        return subject("meal", Component.translatable(DETAIL + kind + "_reason", item, reason));
    }

    public static Events.Args entity(Entity entity) {
        if (entity == null) return Events.Args.NONE;
        if (entity instanceof Resident r && r.hasCustomName()) {
            UUID person = r.getIdentity().isForeignVisitor() && r.level() instanceof ServerLevel level
                    ? ForeignVisitsData.get(level).historyId(r) : r.getUUID();
            return Events.Args.person(null, person, "person:" + r.getName().getString());
        }
        return new Events.Args(null, label(entity.getType().getDescription()), null, null, null);
    }

    /** 只生成网络展示参数，存档中的姓名快照不变；同名、冒号及看似参数的姓名均不拆解。 */
    public static String presentArg(Status.Thought t, BiFunction<UUID, String, String> names) {
        String arg = t.arg();
        if (t.person() == null || arg == null) return arg;
        String type = type(t.key());
        if (type.equals("taught") || type.equals("received_teaching")) {
            int at = arg.indexOf(':', "teaching:".length());
            if (!arg.startsWith("teaching:") || at < 0) return arg;
            return arg.substring(0, at + 1) + names.apply(t.person(), arg.substring(at + 1));
        }
        if (personOnly(type)) return names.apply(t.person(), arg);
        if (arg.startsWith("person:")) return "person:" + names.apply(t.person(), arg.substring(7));
        return arg;
    }

    private static boolean personOnly(String type) {
        return switch (type) {
            case "social_first", "social_friend", "social_close", "social_reunion", "social_progress",
                    "life_follow_up_book", "life_follow_up_study", "life_follow_up_build",
                    "life_follow_up_drink", "life_follow_up_watch", "life_follow_up_fire",
                    "life_follow_up_meal", "life_follow_up_work", "life_follow_up_spar",
                    "friend_loss", "spar_won", "spar_lost", "comforted" -> true;
            default -> false;
        };
    }

    private static String type(String key) {
        return key.startsWith(Events.THOUGHT_KEY_PREFIX) ? key.substring(Events.THOUGHT_KEY_PREFIX.length()) : "";
    }

    /** 在面板数据包到达时解码一次，渲染时只取当前语言下的文本。 */
    public static Component line(String key, String arg) {
        String type = type(key);
        boolean missing = arg == null || arg.isBlank();
        if (personOnly(type)) return missing ? Component.translatable(UNKNOWN + type)
                : Component.translatable(key, arg);
        switch (type) {
            case "reading":
                if (!missing && arg.startsWith("idle:")) {
                    try {
                        return Component.translatable(key, BookLexicon.title(Long.parseLong(arg.substring(5))));
                    } catch (NumberFormatException ignored) {}
                }
                return Component.translatable(UNKNOWN + type);
            case "learned":
                if (!missing && arg.startsWith("book:") && arg.length() > 5) {
                    Component book = Component.translatableWithFallback("book.bmfstown.special." + arg.substring(5)
                            + ".name", "%s", Component.translatable(UNKNOWN + "book"));
                    return Component.translatable(key, book);
                }
                return Component.translatable(UNKNOWN + type);
            case "taught", "received_teaching":
                if (!missing && arg.startsWith("teaching:")) {
                    String[] parts = arg.split(":", 3);
                    if (parts.length == 3 && !parts[2].isBlank()) {
                        for (var skill : SkillType.values()) {
                            if (skill.getSerializedName().equals(parts[1]))
                                return Component.translatable(key, Component.translatable(skill.displayName()), parts[2]);
                        }
                    }
                }
                return Component.translatable(UNKNOWN + type);
            case "skill_tier_up", "skill_maxed":
                for (var skill : SkillType.values()) {
                    if (skill.zhName().equals(arg) || skill.getSerializedName().equals(arg))
                        return Component.translatable(key, Component.translatable(skill.displayName()));
                }
                return Component.translatable(UNKNOWN + type);
            default:
                return missing ? Component.translatable(key) : detail(type, key, arg);
        }
    }

    private static Component detail(String type, String key, String arg) {
        int at = arg.indexOf(':');
        if (at <= 0 || at >= arg.length() - 1 || arg.length() > MAX_ARGUMENT) return Component.translatable(key);
        String kind = arg.substring(0, at);
        String payload = arg.substring(at + 1);
        String detail = switch (type) {
            case "preference_liked" -> switch (kind) {
                case "weather", "color", "hobby", "biome", "job", "special" -> kind + "_liked";
                default -> "preference_liked";
            };
            case "preference_disliked" -> switch (kind) {
                case "weather", "hostile" -> kind + "_disliked";
                default -> "preference_disliked";
            };
            case "ate_favored" -> switch (kind) {
                case "drink", "food", "meal" -> kind;
                default -> null;
            };
            case "work_recognized", "combat_rescue_thanks", "combat_rescue_helped",
                    "pet_adopted", "pet_lost", "pet_favorite", "pet_together", "animal_interaction",
                    "tavern", "weather_neutral", "gear_envy", "timid_scared", "kill",
                    "death_nearby_pos", "death_nearby_neg", "birth_nearby_pos", "birth_nearby_neg" -> type;
            default -> null;
        };
        if (detail == null) return Component.translatable(key);
        if (kind.equals("person")) return Component.translatable(DETAIL + detail, payload);
        try {
            var name = ComponentSerialization.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(payload)).result();
            if (name.isPresent()) return (kind.equals("meal") || type.equals("work_recognized")) ? name.get()
                    : Component.translatable(DETAIL + detail, name.get());
        } catch (RuntimeException ignored) {
            // 损坏的旧参数不能影响其余行。
        }
        return Component.translatable(key);
    }
}
