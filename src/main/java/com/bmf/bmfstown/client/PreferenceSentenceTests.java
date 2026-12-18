package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.domain.PreferenceView;
import java.util.List;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Tests the actual language-independent layout input, not an alternate text formatter. */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PreferenceSentenceTests {
    private static PreferenceView row(String id, String category, boolean liked, boolean masked) {
        return new PreferenceView("bmfstown:" + id, category, liked, masked ? "masked" : "base", Component.literal(id));
    }

    private static String key(Component component) {
        return ((TranslatableContents) component.getContents()).getKey();
    }

    private static List<Component> children(PreferenceSentences.Phrase phrase) {
        return ((Component) ((TranslatableContents) phrase.text().getContents()).getArgs()[0]).getSiblings();
    }

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 40)
    public static void masksDoNotChangeGrammarOrTintTheirNeighbours(GameTestHelper h) {
        for (int mask = 0; mask < 8; mask++) {
            var nature = row("rain", "nature", true, (mask & 4) != 0);
            var stone = row("stone", "aesthetic", true, (mask & 2) != 0);
            var bread = row("bread", "food", true, (mask & 1) != 0);
            var special = row("special", "special", true, true);
            var dislike = row("soup", "food", false, false);
            var rows = PreferenceSentences.describe(List.of(special, nature, dislike, stone, bread, bread));
            h.assertTrue(rows.size() == 3 && rows.get(0).liked() && rows.get(1).liked() && !rows.get(2).liked(),
                    "All ordinary objects of the same sign form one sentence; special objects retain their own");
            var phrase = rows.get(0);
            var nodes = children(phrase);
            h.assertTrue(key(phrase.text()).equals("gui.bmfstown.resident.hobby.likes")
                            && phrase.text().getStyle().getColor() == null && nodes.size() == 5
                            && key(nodes.get(1)).endsWith(".hobby.separator") && key(nodes.get(3)).endsWith(".join_last")
                            && nodes.get(1).getStyle().getColor() == null && nodes.get(3).getStyle().getColor() == null,
                    "The same translated grammar surrounds every mix of masked and revealed names");
            for (int i = 0; i < 3; i++) {
                var node = nodes.get(2 * i);
                var color = node.getStyle().getColor();
                h.assertTrue(node.getString().equals(List.of("bread","stone","rain").get(i))
                                && ((mask & (1 << i)) != 0 ? color != null && color.getValue() == 0xE1ADF4 : color == null),
                        "Category order and object-local color must survive partial reveals");
            }
            h.assertTrue(children(rows.get(1)).size() == 1 && children(rows.get(1)).getFirst().getStyle().getColor() != null
                            && rows.get(1).text().getStyle().getColor() == null
                            && key(rows.get(2).text()).endsWith(".dislikes") && bread.name().getStyle().getColor() == null,
                    "Do not tint the snapshot, the separate special grammar, or the dislikes sentence");
        }
        h.succeed();
    }

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 40)
    public static void unknownMaskedNameIsAnObjectNotAnExtraSentence(GameTestHelper h) {
        var unknown = Component.translatable("gui.bmfstown.resident.preference.masked_unavailable");
        var rows = PreferenceSentences.describe(List.of(row("tea", "food", false, false),
                new PreferenceView("bmfstown:masked/slot", "nature", false, "masked", unknown)));
        h.assertTrue(rows.size() == 1 && !rows.getFirst().liked(), "No separate line for an exhausted pool");
        var nodes = children(rows.getFirst());
        h.assertTrue(nodes.size() == 3 && key(nodes.get(2)).equals("gui.bmfstown.resident.preference.masked_unavailable")
                        && nodes.get(2).getStyle().getColor().getValue() == 0xE1ADF4,
                "Only the previously projected generic object may appear; never reconstruct a true preference");
        h.succeed();
    }
}
