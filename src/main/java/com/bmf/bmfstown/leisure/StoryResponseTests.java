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
        h.assertTrue(LifeStories.choose(level, a, b, PLAZA) == null, "吃过面包不表示尝过苹果");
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
