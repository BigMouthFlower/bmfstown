package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.book.BookContent;
import com.bmf.bmfstown.book.BookDraft;
import com.bmf.bmfstown.book.BookPoolState;
import com.bmf.bmfstown.book.SpecialBookEffect;
import com.bmf.bmfstown.book.SpecialBookRegistry;
import com.bmf.bmfstown.entity.domain.KnowledgeState;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.util.RandomSource;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.HashSet;
import java.util.Map;
import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
public class ShieldBookPublicationTests {
    private static final Map<String, SpecialBookEffect.Type> SHIELD_BOOKS = Map.of(
            SpecialBookRegistry.SHIELD_MISSILE_GUARD_ID, SpecialBookEffect.Type.SHIELD_MISSILE_GUARD,
            SpecialBookRegistry.SHIELD_SWORD_AND_SHIELD_ID, SpecialBookEffect.Type.SHIELD_SWORD_AND_SHIELD,
            SpecialBookRegistry.SHIELD_FORMATION_ID, SpecialBookEffect.Type.SHIELD_FORMATION);

    @GameTest(template = "librarypracticetests.room9x4x9")
    @PrefixGameTestTemplate(false)
    public static void shieldBooksEnterNormalPoolWithoutReplacement(GameTestHelper helper) {
        var level = helper.getLevel();
        var pool = BookPoolState.get(level);
        var town = UUID.randomUUID();
        var random = RandomSource.create(164L);
        var seen = new HashSet<String>();
        for (int i = 0; i < SpecialBookRegistry.all().size(); i++) {
            String drawn = pool.draw(level, town, random);
            helper.assertTrue(drawn != null && seen.add(drawn), "正常出版池必须不放回抽取");
        }
        helper.assertTrue(seen.containsAll(SHIELD_BOOKS.keySet()), "三本盾牌书都必须能从正常池抽出");
        helper.assertTrue(!seen.contains("test_warrior") && !SpecialBookRegistry.all().containsKey("test_warrior"),
                "试炼之卷不得从正常出版池抽出");
        helper.assertTrue(SpecialBookRegistry.byId("test_warrior") != null,
                "旧档、已学知识与调试命令必须仍能解析试炼之卷");
        helper.assertTrue(pool.draw(level, town, random) == null, "出版池抽空后不能重复出版");
        helper.succeed();
    }

    @GameTest(template = "librarypracticetests.room9x4x9")
    @PrefixGameTestTemplate(false)
    public static void shieldBooksReuseTrialPracticeGate(GameTestHelper helper) {
        var trial = (BookDraft.Perk) SpecialBookRegistry.byId("test_warrior").draft();
        for (String id : SHIELD_BOOKS.keySet()) {
            var draft = (BookDraft.Perk) SpecialBookRegistry.all().get(id).draft();
            helper.assertTrue(draft.perkId().equals(id)
                            && draft.professionId().equals(trial.professionId())
                            && draft.practiceCount() == 0 && draft.practiceGoal() == 30,
                    id + " 必须保持独立书目身份并复用战士见习条件");
            var manuscript = BookContent.startWriting(UUID.randomUUID(), "测试学者", draft, 2400);
            helper.assertTrue(!manuscript.withProgressAdded(1199).isStuck(), id + " 50% 前不应卡住");
            manuscript = manuscript.withProgressAdded(1200);
            helper.assertTrue(manuscript.isStuck(), id + " 未满足资历/见习时应在 50% 卡住");
            for (int attempt = 1; attempt <= 30; attempt++) {
                manuscript = manuscript.withPracticeIncremented();
                helper.assertTrue(((BookDraft.Perk) manuscript.draft()).practiceCount() == attempt
                                && manuscript.isStuck() == (attempt < 30)
                                && manuscript.checkpointPassed() == (attempt == 30),
                        id + " 见习必须逐次累计，第 30 次解除");
            }
        }
        helper.succeed();
    }

    @GameTest(template = "librarypracticetests.room9x4x9")
    @PrefixGameTestTemplate(false)
    public static void shieldBooksUseOrdinarySkillReadingTimeAndUnchangedEffects(GameTestHelper helper) {
        long normalTicks = SpecialBookRegistry.byId("test_warrior").learnTicks();
        helper.assertTrue(normalTicks == 6000, "普通技能书研读基线应沿用 6000t");
        for (var entry : SHIELD_BOOKS.entrySet()) {
            var definition = SpecialBookRegistry.all().get(entry.getKey());
            helper.assertTrue(definition.learnTicks() == normalTicks
                            && definition.effects().equals(java.util.List.of(new SpecialBookEffect(entry.getValue(), 0))),
                    entry.getKey() + " 研读时长应等同试炼之卷，战斗效果不变");
            var knowledge = new KnowledgeState();
            helper.assertTrue(!knowledge.progressSkillBook(entry.getKey(), normalTicks - 1)
                            && knowledge.progressSkillBook(entry.getKey(), 1),
                    entry.getKey() + " 应恰在读满普通技能书时长后达到习得条件");
        }
        helper.succeed();
    }
}
