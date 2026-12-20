package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.preference.PreferenceContent;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class StoryResponseTests {
    private static final String ROOM = "fireworkstests.room13x6x11";
    private static final String DATA = "bmfstown:life_topics_v1";
    private static final Friendships.Venue PLAZA = Friendships.Venue.PLAZA;

    private static Resident local(GameTestHelper h, UUID town, int x) {
        Resident r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(x, 1, 4));
        r.getIdentity().setTownId(town);
        r.getIdentity().setProfession(ProfessionType.NONE);
        r.getTraitState().setTraitForCommand(null);
        r.getStatus().setMood(50);
        r.setOnGround(true);
        preferences(r, null, false);
        return r;
    }

    private static void preferences(Resident resident, String id, boolean likes) {
        var root = new CompoundTag();
        var state = new CompoundTag();
        var base = new ListTag();
        if (id != null) {
            var choice = new CompoundTag();
            choice.putString("Id", id);
            choice.putBoolean("Likes", likes);
            base.add(choice);
        }
        state.put("Base", base);
        state.putInt("Version", 1);
        root.put("PreferenceState", state);
        resident.getPrefs().preferenceState().load(root, false);
    }

    private static String key(Component line) {
        return line != null && line.getContents() instanceof TranslatableContents tr ? tr.getKey() : "";
    }

    private static com.bmf.bmfstown.entity.domain.PreferenceView likes(GameTestHelper h, Resident resident, String id) {
        preferences(resident, id, true);
        var likes = resident.effectivePreferenceViews().stream().filter(v -> v.liked() && v.id().equals(id)).toList();
        h.assertTrue(likes.size() == 1, "使用生产注册表中真实有效的喜好：" + id);
        return likes.getFirst();
    }

    @GameTest(template = ROOM)
    public static void personalInterestUsesExactEvidenceAndPrecedence(GameTestHelper h) {
        var level = h.getLevel();
        UUID town = UUID.randomUUID();
        var a = local(h, town, 4);
        var b = local(h, town, 6);
        var apple = likes(h, a, "bmfstown:food/item/minecraft/apple");
        b.getStatus().setAxis(com.bmf.bmfstown.entity.profile.PersonalityAxis.CURIOUS, 50);
        LifeStories.ate(level, b, Items.BREAD.getDefaultInstance());
        var unrelated = PreferenceReplies.answer(level, b, apple);
        h.assertTrue(unrelated != null && unrelated.kind() == PreferenceReplies.Kind.NEUTRAL
                        && key(unrelated.line()).equals("dialog.bmfstown.preference.reply.food.neutral"),
                "吃过面包不表示尝过苹果；中性只能用具体的饮食话题应声");
        LifeStories.ate(level, a, Items.APPLE.getDefaultInstance());
        // 先用真喜好使原经历问答成立，再取消该夹具偏好，隔离听闻和亲历依据。
        preferences(b, apple.id(), true);
        var told = LifeStories.choose(level, a, b, PLAZA);
        h.assertTrue(told != null && told.kind() == LifeStories.Kind.MEAL, "准备来自真正进食的苹果经历");
        told.opened(level, a);
        h.assertTrue(told.answered(level, a, b), "直听者收到真实苹果话题");
        preferences(b, null, false);
        h.assertTrue(PreferenceReplies.answer(level, b, apple).kind() == PreferenceReplies.Kind.NEUTRAL,
                "听别人讲过苹果仍不算本人吃过苹果");
        LifeStories.ate(level, b, Items.APPLE.getDefaultInstance());
        var experienced = PreferenceReplies.answer(level, b, apple);
        h.assertTrue(experienced != null && experienced.kind() == PreferenceReplies.Kind.EXPERIENCED
                && key(experienced.line()).startsWith("dialog.bmfstown.preference.reply."),
                "准确匹配注册表中苹果的本人用餐证据");
        preferences(b, apple.id(), false);
        var dislike = PreferenceReplies.answer(level, b, apple);
        h.assertTrue(dislike != null && dislike.kind() == PreferenceReplies.Kind.DISLIKE
                && key(dislike.line()).equals("dialog.bmfstown.plaza.differ"), "明确厌恶优先于不带好恶的亲历");
        preferences(b, apple.id(), true);
        var shared = PreferenceReplies.answer(level, b, apple);
        h.assertTrue(shared != null && shared.kind() == PreferenceReplies.Kind.SHARED_LIKE
                && key(shared.line()).equals("dialog.bmfstown.plaza.also_like"), "确实存在共同喜好才说也喜欢");

        String fireId = PreferenceContent.id("hobby", PreferenceActivities.CAMPFIRE);
        var campfire = likes(h, a, fireId);
        preferences(b, null, false);
        var notVisited = PreferenceReplies.answer(level, b, campfire);
        h.assertTrue(notVisited != null && notVisited.kind() == PreferenceReplies.Kind.NEUTRAL
                && key(notVisited.line()).equals("dialog.bmfstown.preference.reply.activity.neutral"),
                "其他行为或对方喜欢围火不能冒充本人围火");
        LifeStories.witnessed(level, b, LifeStories.Kind.FIRE);
        var warmed = PreferenceReplies.answer(level, b, campfire);
        h.assertTrue(warmed != null && warmed.kind() == PreferenceReplies.Kind.EXPERIENCED
                && !key(warmed.line()).equals(key(experienced.line())), "真实围火不是食物句式");
        h.assertTrue(!b.likesPreferenceAny(java.util.Set.of(apple.id(), fireId))
                && b.getMemoryState().impressions().isEmpty(), "选择回应不写喜好和印象");
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void curiosityChoosesDifferentRepliesAcrossRegisteredPreferenceFamilies(GameTestHelper h) {
        var level = h.getLevel();
        UUID town = UUID.randomUUID();
        var a = local(h, town, 4);
        var b = local(h, town, 6);
        b.getStatus().setAxis(com.bmf.bmfstown.entity.profile.PersonalityAxis.CURIOUS, 100);
        var pools = PreferenceContent.candidates(level);
        float rain = level.getRainLevel(1);
        try {
            level.setRainLevel(0);
            var ids = java.util.List.of("bmfstown:food/item/minecraft/apple",
                    PreferenceContent.id("animal", ResourceLocation.parse("minecraft:cat")),
                    PreferenceContent.own("weather", "rain"),
                    pools.get("color").iterator().next(),
                    PreferenceContent.id("hobby", PreferenceActivities.CAMPFIRE),
                    PreferenceContent.professionMatch(ProfessionType.STONEMASON),
                    pools.get("wood").iterator().next());
            var lines = new java.util.HashSet<String>();
            for (String id : ids) {
                var subject = likes(h, a, id);
                var curious = PreferenceReplies.answer(level, b, subject);
                h.assertTrue(curious != null && curious.kind() == PreferenceReplies.Kind.CURIOUS, "无相关经验，只有真实好奇：" + id);
                String line = key(curious.line());
                h.assertTrue(line.startsWith("dialog.bmfstown.preference.reply.") && lines.add(line),
                        "各类显示不同的语境回应且不是教学台词：" + id + " → " + line);
            }
            h.assertTrue(b.getPersistentData().getCompound(DATA).isEmpty()
                    && b.getMemoryState().impressions().isEmpty(), "试探性应答不创建假亲历或记忆");
        } finally {
            level.setRainLevel(rain);
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void experienceAnswersAreNotTeachingReplies(GameTestHelper h) {
        var level = h.getLevel();
        var town = UUID.randomUUID();
        var a = local(h, town, 4);
        var b = local(h, town, 6);
        for (var kind : LifeStories.Kind.values()) {
            a.getPersistentData().remove(DATA);
            switch (kind) {
                case WORK -> {
                    a.getIdentity().setProfession(ProfessionType.STONEMASON);
                    LifeStories.worked(level, a);
                }
                case BUILD -> LifeStories.observedBuilding(level, a, ResourceLocation.parse("minecraft:granite"));
                case REPAIR -> LifeStories.repaired(level, a, Items.IRON_CHESTPLATE.getDefaultInstance(), true);
                case MEAL -> {
                    LifeStories.ate(level, a, Items.APPLE.getDefaultInstance());
                    LifeStories.ate(level, b, Items.APPLE.getDefaultInstance());
                }
                default -> LifeStories.witnessed(level, a, kind);
            }
            for (int index = 0; index < 2; index++) {
                a.getPersistentData().getCompound(DATA).getCompound(kind.name()).putUUID("Id", new UUID(0, index + 2L));
                var exchange = LifeStories.choose(level, a, b, PLAZA);
                h.assertTrue(exchange != null && exchange.kind() == kind, "真实经历可回应 " + kind);
                String prefix = "dialog.bmfstown.life." + kind.name().toLowerCase(java.util.Locale.ROOT) + ".";
                String reply = key(exchange.reply(b));
                h.assertTrue(reply.startsWith(prefix) && exchange.reply(a) == null, "不能挪用教学或替别人回答 " + kind);
                boolean expectedThird = kind != LifeStories.Kind.MEAL && !(kind == LifeStories.Kind.BOOK && index == 1);
                h.assertTrue(expectedThird ? key(exchange.closingLine()).startsWith(prefix + "answer")
                        : exchange.closingLine() == null, "实质问题具备可说的第三句 " + kind);
            }
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void listenersMustOwnTheirEvidence(GameTestHelper h) {
        var level = h.getLevel();
        var town = UUID.randomUUID();
        var a = local(h, town, 4);
        var b = local(h, town, 6);
        LifeStories.ate(level, a, Items.APPLE.getDefaultInstance());
        LifeStories.ate(level, b, Items.BREAD.getDefaultInstance());
        h.assertTrue(LifeStories.choose(level, a, b, PLAZA) == null, "其他普通喜好可有中性答复，但无依据时不能扩张进餐经历话题");
        LifeStories.ate(level, b, Items.APPLE.getDefaultInstance());
        var meal = LifeStories.choose(level, a, b, PLAZA);
        h.assertTrue(key(meal.reply(b)).equals("dialog.bmfstown.life.meal.answer.alt"), "同菜真实亲历");
        b.getPersistentData().remove(DATA);
        h.assertTrue(meal.reply(b) == null, "失去证据不能继续说自己也吃过");
        LifeStories.witnessed(level, a, LifeStories.Kind.FIRE);
        String hobby = PreferenceContent.id("hobby", PreferenceActivities.CAMPFIRE);
        preferences(b, hobby, true);
        var fire = LifeStories.choose(level, a, b, PLAZA);
        h.assertTrue(key(fire.reply(b)).equals("dialog.bmfstown.plaza.like") && fire.closingLine() == null,
                "喜欢围火不意味着已经围火");
        preferences(b, hobby, false);
        h.assertTrue(fire.reply(b) == null && key(LifeStories.choose(level, a, b, PLAZA).reply(b))
                .equals("dialog.bmfstown.plaza.differ"), "偏好改变不能继续沿用旧回应");
        h.assertTrue(!b.getPersistentData().getCompound(DATA).contains("FIRE"), "偏好没有变成亲历");
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void occupationAndMaterialNeedActualContext(GameTestHelper h) {
        var level = h.getLevel();
        var town = UUID.randomUUID();
        var a = local(h, town, 4);
        var b = local(h, town, 6);
        a.getIdentity().setProfession(ProfessionType.STONEMASON);
        LifeStories.worked(level, a);
        b.getIdentity().setProfession(ProfessionType.STONEMASON);
        var same = LifeStories.choose(level, a, b, PLAZA);
        h.assertTrue(key(same.reply(b)).equals("dialog.bmfstown.plaza.job"), "同业只说现在的专长");
        b.getIdentity().setProfession(ProfessionType.WORKER);
        h.assertTrue(same.reply(b) == null, "换职后不能再称同行");
        LifeStories.worked(level, b);
        var other = LifeStories.choose(level, a, b, PLAZA);
        h.assertTrue(key(other.reply(b)).equals("dialog.bmfstown.life.work.ask") && other.closingLine() != null,
                "不同工种只能问，不凭空知道答案");
        b.getIdentity().setProfession(ProfessionType.STONEMASON);
        LifeStories.observedBuilding(level, a, ResourceLocation.parse("minecraft:andesite"));
        var stone = LifeStories.choose(level, a, b, PLAZA);
        h.assertTrue(key(stone.reply(b)).equals("dialog.bmfstown.mason.material_discovery.andesite"),
                "石匠可谈安山岩常识");
        LifeStories.observedBuilding(level, a, ResourceLocation.parse("minecraft:basalt"));
        h.assertTrue(key(LifeStories.choose(level, a, b, PLAZA).reply(b)).equals("dialog.bmfstown.life.build.return"),
                "不能从玄武岩推测对方去过下界");
        h.succeed();
    }
}
