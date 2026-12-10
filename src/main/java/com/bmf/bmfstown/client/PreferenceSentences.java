package com.bmf.bmfstown.client;

import com.bmf.bmfstown.entity.domain.PreferenceView;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import net.minecraft.network.chat.Component;

/** Presentation only. The order below is for readability, never for resolving a preference. */
final class PreferenceSentences {
    private PreferenceSentences() {}
    record Phrase(Component text, boolean liked) {}
    private static int rank(PreferenceView view) {
        return switch (view.category()) {
            case "food" -> 0;
            case "aesthetic" -> 1;
            case "nature" -> 2;
            case "behavior" -> 3;
            default -> 4;
        };
    }

    static List<Phrase> describe(List<PreferenceView> rows) {
        var result = new ArrayList<Phrase>();
        var ordered = rows.stream().sorted(Comparator.comparingInt(PreferenceSentences::rank)).toList();
        // A concrete food and its ingredient can render with identical names. Keep both
        // underlying IDs for gameplay, but avoid telling the player "tomato and tomato".
        for (boolean liked : new boolean[]{true, false}) {
            var names = new LinkedHashMap<String, Component>();
            for (var row : ordered) {
                if (row.liked() == liked && !"special".equals(row.category())) {
                    names.putIfAbsent(row.name().getString(), row.name());
                }
            }
            if (!names.isEmpty()) result.add(sentence(liked, List.copyOf(names.values())));
            // Group a localized special sentence with its polarity, without exposing its source.
            for (var row : rows) if (row.liked() == liked && "special".equals(row.category())) {
                result.add(sentence(liked, List.of(row.name())));
            }
        }
        return List.copyOf(result);
    }

    private static Phrase sentence(boolean liked, List<Component> names) {
        var list = Component.empty();
        for (int i = 0; i < names.size(); i++) {
            if (i != 0) list.append(Component.translatable(i == names.size() - 1
                    ? "gui.bmfstown.resident.preference.join_last" : "gui.bmfstown.resident.hobby.separator"));
            list.append(names.get(i));
        }
        return new Phrase(Component.translatable("gui.bmfstown.resident.hobby." + (liked ? "likes" : "dislikes"), list), liked);
    }
}
