package com.bmf.bmfstown.client;

import com.bmf.bmfstown.entity.domain.PreferenceView;
import com.bmf.bmfstown.preference.PreferenceMasquerade;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import net.minecraft.network.chat.Component;

/** Presentation only. The order below is for readability, never for resolving a preference. */
final class PreferenceSentences {
    private PreferenceSentences() {}
    record Phrase(Component text, boolean liked) {}
    static final int UNREVEALED_COLOR = 0xE1ADF4;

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
        for (boolean liked : new boolean[]{true, false}) {
            var names = new LinkedHashMap<String, Component>();
            var special = new ArrayList<Component>();
            for (var row : ordered) {
                if (row.liked() != liked) continue;
                // Only the displayed object receives the mask tint, never the enclosing
                // sentence or its separators. The snapshot contains no undisclosed true name.
                Component name = PreferenceMasquerade.masked(row)
                        ? row.name().copy().withColor(UNREVEALED_COLOR) : row.name();
                if ("special".equals(row.category())) special.add(name);
                else names.putIfAbsent(row.name().getString(), name);
            }
            // A concrete food and its ingredient can translate to the same name.
            if (!names.isEmpty()) result.add(sentence(liked, List.copyOf(names.values())));
            for (var name : special) result.add(sentence(liked, List.of(name)));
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
