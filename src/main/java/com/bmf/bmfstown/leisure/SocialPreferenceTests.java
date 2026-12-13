package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.book.SpecialBookRegistry;
import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.ResidentSnapshot;
import com.bmf.bmfstown.entity.domain.ResidentSnapshotSerializer;
import com.bmf.bmfstown.entity.profile.TraitType;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownMembership;
import com.bmf.bmfstown.town.TownSaveData;
import io.netty.buffer.Unpooled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.level.GameType;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.WeatherPref;
import com.bmf.bmfstown.preference.PreferenceContent;
import com.bmf.bmfstown.preference.PreferenceState;
import com.bmf.bmfstown.preference.SocialPreferences;
import com.bmf.bmfstown.gametest.SpeechTests.Ear;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SocialPreferenceTests {
    private static final String ROOM = "fireworkstests.room13x6x11";
    private static final String BREAD = "bmfstown:food/item/minecraft/bread";

    private static Resident resident(GameTestHelper h, int x, UUID town) {
        var r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(x, 1, 4));
        r.setNoAi(true);
        r.getIdentity().setTownId(town);
        r.getTraitState().setTraitForCommand(null);
        for (var axis : PersonalityAxis.values()) r.getStatus().setAxis(axis, 50);
        r.getStatus().setMood(50);
        // 需要无共同谈资的用例不能靠两个随机新喜好恰好不同。
        choices(r, Map.of(SocialPreferences.admire(PersonalityAxis.HOPE, x == 2), true));
        r.syncClient();
        return r;
    }

    private static void choices(Resident r, Map<String, Boolean> choices) {
        var rows = new ListTag();
        choices.forEach((id, liked) -> {
            var row = new CompoundTag();
            row.putString("Id", id);
            row.putBoolean("Likes", liked);
            rows.add(row);
        });
        var state = new CompoundTag();
        state.putInt("Version", 1);
        state.put("Base", rows);
        var tag = new CompoundTag();
        tag.put("PreferenceState", state);
        r.getPrefs().preferenceState().load(tag, false);
    }

    @GameTest(template = ROOM)
    public static void socialSnapshotIsPositiveAndDoesNotReroll(GameTestHelper h) {
        Resident r = resident(h, 2, UUID.randomUUID());
        choices(r, Map.of());
        var migrated = r.effectivePreferenceViews();
        h.assertTrue(migrated.size() == 1 && SocialPreferences.isAppreciation(migrated.getFirst().id())
                && migrated.getFirst().liked(), "空白旧档应只补一个正式欣赏");
        String hope = SocialPreferences.admire(PersonalityAxis.HOPE, false);
        String negative = SocialPreferences.admire(PersonalityAxis.COURAGE, true);
        var base = Map.of(SocialPreferences.GROUP, true, hope, true, negative, false);
        choices(r, base);
        var state = r.getPrefs().preferenceState();
        var saved = state.save();
        var owner = new CompoundTag();
        owner.put("PreferenceState", saved);
        state.load(owner, false);
        r.syncClient();
        var views = r.effectivePreferenceViews();
        h.assertTrue(views.size() == 2 && views.stream().allMatch(v -> v.liked()
                && v.category().equals("social") && v.source().equals("base")), "不能推导讨厌性格");
        h.assertTrue(ResidentSnapshot.load(r.getArchive().save()).preferenceViews().equals(views),
                "面板没有同步有效喜好");
        h.assertTrue(!r.dislikesPreference(negative), "不欣赏不等于讨厌");
        h.assertTrue(PreferenceState.GROUPS.stream().noneMatch(g -> g.category().equals("social")),
                "不能擅自增加随机组");
        var remove = new PreferenceState.Modifier(hope, PreferenceState.Modifier.Mode.REMOVE, "probe");
        h.assertTrue(!state.resolve(List.of(remove)).containsKey(hope)
                && state.resolve(List.of()).containsKey(hope), "修正不得覆盖基础");
        r.notePreference(hope);
        h.assertTrue(r.getMood() == 50 && state.save().equals(saved) && state.base().equals(base),
                "社交读取、修正、重载不能重抽、改变心情或消费每日奖励");
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void oldResidentAppreciationSurvivesReloadTownAndWire(GameTestHelper h) {
        var level = h.getLevel();
        var town = new Town(UUID.randomUUID(), "测试镇", "tester", level.dimension().location().toString(),
                h.absolutePos(new BlockPos(0, 0, 0)), h.absolutePos(new BlockPos(10, 5, 9)));
        var data = TownSaveData.get(level);
        var player = h.makeMockPlayer(GameType.SURVIVAL);
        Resident r = resident(h, 2, UUID.randomUUID());
        data.add(town);
        try {
            r.getTraitState().setTraitForCommand(TraitType.EGGMAN);
            r.getStatus().setAxis(PersonalityAxis.SOCIAL, 12);
            var original = Map.of(SocialPreferences.GROUP, true, BREAD, true, "future:missing/extra", false);
            choices(r, original);
            var state = r.getPrefs().preferenceState();
            state.markFood(89);
            // 旧档：已有非空基础选择和当日记录，但没有任何正式性格欣赏。
            var old = r.saveWithoutId(new CompoundTag());
            r.readAdditionalSaveData(old);
            var first = r.effectivePreferenceViews();
            var hits = first.stream().filter(v -> SocialPreferences.isAppreciation(v.id())).toList();
            h.assertTrue(hits.size() == 1 && hits.getFirst().liked() && "base".equals(hits.getFirst().source())
                    && r.likesPreferenceAny(java.util.Set.of(hits.getFirst().id())), "旧档必须获得可实际解析的欣赏");
            h.assertTrue(state.base().size() == original.size() + 1
                    && state.base().entrySet().containsAll(original.entrySet()) && !state.pendingFood(89),
                    "不能重抽已有喜好、丢失缺失模组或重置日账");
            var migrated = state.save();
            for (int i = 0; i < 3; i++) {
                r.readAdditionalSaveData(r.saveWithoutId(new CompoundTag()));
                h.assertTrue(migrated.equals(state.save()) && first.equals(r.effectivePreferenceViews())
                        && r.axisValue(PersonalityAxis.SOCIAL) == 12
                        && r.getTraitState().trait() == TraitType.EGGMAN && r.getMood() == 50,
                        "重载不得改动性格、心情、特性、欣赏或其它选择");
            }
            h.assertTrue(TownMembership.join(level, r, town, player)
                    && TownMembership.leave(r, player) && TownMembership.join(level, r, town, player),
                    "正式入镇、离镇、重入必须成功");
            h.assertTrue(migrated.equals(state.save()) && first.equals(r.effectivePreferenceViews()),
                    "更换归属不能重抽");
            var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess());
            try {
                ResidentSnapshotSerializer.STREAM_CODEC.encode(buf, r.getArchive());
                var decoded = ResidentSnapshotSerializer.STREAM_CODEC.decode(buf);
                h.assertTrue(first.equals(decoded.preferenceViews()), "面板收到的喜好必须等于服务器有效喜好");
            } finally {
                buf.release();
            }
        } finally {
            data.remove(town.id().toString(), null);
            r.discard();
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void appreciationDoesNotGuessOrStack(GameTestHelper h) {
        var town = UUID.randomUUID();
        var a = resident(h, 2, town);
        var b = resident(h, 4, town);
        b.getStatus().setAxis(PersonalityAxis.HOPE, 90);
        b.getStatus().setAxis(PersonalityAxis.GRIT, 10);
        h.assertTrue(!SocialPreferences.admiresForSelection(List.of(), b), "空快照不再借 UUID 猜测欣赏");
        choices(a, Map.of(SocialPreferences.admire(PersonalityAxis.HOPE, true), true,
                SocialPreferences.admire(PersonalityAxis.GRIT, false), true));
        h.assertTrue(a.effectivePreferenceViews().size() == 2
                && Math.abs(LeisureConversation.partnerWeight(a, b) - 4.0) < 1e-9,
                "已有两项欣赏应原样保留；同时命中也只能加一次");
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void polesAreDirectionalAndNotCountedTwice(GameTestHelper h) {
        UUID town = UUID.randomUUID();
        Resident a = resident(h, 2, town), b = resident(h, 4, town);
        for (var axis : PersonalityAxis.values()) {
            for (boolean high : List.of(false, true)) {
                var shared = Map.of(SocialPreferences.admire(axis, high), true, SocialPreferences.SOLITUDE, true);
                choices(a, shared);
                choices(b, shared);
                int hit = high ? 61 : 39;
                int miss = high ? 39 : 61;
                b.getStatus().setAxis(axis, hit);
                double normal = axis == PersonalityAxis.SOCIAL ? 1.89 : 2.0;
                h.assertTrue(Math.abs(LeisureConversation.partnerWeight(a, b) - normal - 2.0) < 1e-9,
                        "欣赏只加一次，社交方式不重复计权 " + axis);
                h.assertTrue(Math.abs(LeisureConversation.partnerWeight(b, a) - normal) < 1e-9,
                        "单向欣赏不能代替对方 " + axis);
                b.getStatus().setAxis(axis, miss);
                h.assertTrue(Math.abs(LeisureConversation.partnerWeight(a, b) - normal) < 1e-9,
                        "另一端无感、不扣分 " + axis);
                b.getStatus().setAxis(axis, 50);
            }
        }
        h.assertTrue(!Friendships.get(h.getLevel()).hasMet(a.getUUID(), b.getUUID()), "契合本身不能相识");
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void noMatchingWeatherLineIsSilent(GameTestHelper h) {
        var level = h.getLevel();
        UUID town = UUID.randomUUID();
        Resident a = resident(h, 2, town), b = resident(h, 4, town);
        float oldRain = level.getRainLevel(1f), oldThunder = level.getThunderLevel(1f);
        try {
            level.setRainLevel(0);
            level.setThunderLevel(0);
            a.moveTo(a.getX(), 150, a.getZ());
            b.moveTo(b.getX(), 150, b.getZ());
            h.assertTrue(WeatherPref.experiencedAt(level, a.blockPosition()) == WeatherPref.CLEAR,
                    "晴天测试条件未成立");
            choices(a, Map.of(PreferenceContent.own("weather", "clear"), false,
                    SocialPreferences.admire(PersonalityAxis.HOPE, true), true));
            a.getMemoryState().addImpression("weather_neutral", 1, 35, "");
            h.assertTrue(!new PlazaGatherActivity().talk(level, List.of(a, b)),
                    "讨厌晴天的镇民不说天气好");
            h.assertTrue(!Friendships.get(level).hasMet(a.getUUID(), b.getUUID()), "空台词不能推进关系");
        } finally {
            a.discard();
            b.discard();
            level.setRainLevel(oldRain);
            level.setThunderLevel(oldThunder);
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void sharedFactsRequireMatchingReply(GameTestHelper h) {
        var level = h.getLevel();
        for (int kind = 0; kind < 3; kind++) {
            UUID town = UUID.randomUUID();
            Resident a = resident(h, 2, town), b = resident(h, 4, town);
            try {
                var group = List.of(a, b);
                var act = new PlazaGatherActivity();
                String book = SpecialBookRegistry.SHIELD_FORMATION_ID;
                switch (kind) {
                    case 0 -> choices(a, Map.of(SocialPreferences.SOLITUDE, true,
                            SocialPreferences.admire(PersonalityAxis.HOPE, true), true));
                    case 1 -> a.getIdentity().setProfession(ProfessionType.SCHOLAR);
                    case 2 -> {
                        a.getKnowledge().forceLearn(book);
                        b.getKnowledge().progressSkillBook(book, 1);
                    }
                }
                h.assertTrue(!act.talk(level, group), "未命中或仅读了部分不能假装都知道 " + kind);
                switch (kind) {
                    case 0 -> choices(b, Map.of(SocialPreferences.SOLITUDE, true,
                            SocialPreferences.admire(PersonalityAxis.HOPE, false), true));
                    case 1 -> b.getIdentity().setProfession(ProfessionType.SCHOLAR);
                    case 2 -> b.getKnowledge().forceLearn(book);
                }
                var ledger = Friendships.get(level);
                h.assertTrue(act.talk(level, group) && !ledger.hasMet(a.getUUID(), b.getUUID()),
                        "共同事实仍需真实回应 " + kind);
                h.assertTrue(act.talk(level, group) && ledger.days(a.getUUID(), b.getUUID()) == 1,
                        "共同事实接话应推进一次 " + kind);
                h.assertTrue(a.getMemoryState().impressions().isEmpty() && b.getMemoryState().impressions().isEmpty(),
                        "谈资不得生成虚假的亲历印象");
            } finally {
                a.discard();
                b.discard();
            }
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void removedInterestCannotAnswer(GameTestHelper h) {
        var level = h.getLevel();
        UUID town = UUID.randomUUID();
        Resident a = resident(h, 2, town), b = resident(h, 4, town);
        var group = List.of(a, b);
        var act = new PlazaGatherActivity();
        for (var r : group) {
            choices(r, Map.of(SocialPreferences.GROUP, true,
                    SocialPreferences.admire(PersonalityAxis.HOPE, r == a), true));
            r.syncClient();
        }
        h.assertTrue(act.talk(level, group), "真实共同喜好可以发言");
        for (var r : group) choices(r, Map.of(SocialPreferences.admire(PersonalityAxis.HOPE, r == a), true));
        h.assertTrue(!act.talk(level, group) && !Friendships.get(level).hasMet(a.getUUID(), b.getUUID()),
                "不能用旧快照冒充仍有相同喜好");
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void recalledHardshipsUsePastTenseForBothSpeakers(GameTestHelper h) {
        var level = h.getLevel();
        for (String topic : List.of("starving", "sleepless")) {
            UUID town = UUID.randomUUID();
            Resident a = resident(h, 2, town), b = resident(h, 7, town);
            var group = List.of(a, b);
            var act = new PlazaGatherActivity();
            for (Resident r : group) {
                r.getStatus().setHunger(com.bmf.bmfstown.entity.domain.Status.MAX_HUNGER);
                r.getMemoryState().addImpression(topic, 1, 35, "");
            }
            try (var ear = new Ear(level, a.position())) {
                h.assertTrue(act.talk(level, group) && act.talk(level, group), "旧印象仍可发起并接话");
                var heard = ear.lines();
                h.assertTrue(heard.size() == 2 && heard.getFirst().paired() && heard.getLast().paired()
                        && heard.getFirst().conversationId() == heard.getLast().conversationId()
                        && heard.getFirst().conversationId() > 0, "真实两人对话的开口与回复须关联且不重复投递");
                for (Resident r : group) {
                    var lines = ear.linesFrom(r);
                    h.assertTrue(lines.stream().anyMatch(x -> x.contains("dialog.bmfstown.plaza.recall." + topic))
                            && lines.stream().noneMatch(x -> x.contains("dialog.bmfstown." + topic)),
                            "广场回忆不能复用即时台词：" + lines);
                    h.assertTrue(r.getMemoryState().impressions().size() == 1,
                            "回应不能增加一次亲历");
                    r.discard();
                }
            }
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void foodReplySaysLikeNotConsumption(GameTestHelper h) {
        var level = h.getLevel();
        UUID town = UUID.randomUUID();
        Resident a = resident(h, 2, town), b = resident(h, 7, town);
        choices(b, Map.of(BREAD, true, SocialPreferences.admire(PersonalityAxis.HOPE, false), true));
        a.getMemoryState().addImpression("eat_favored", 1, 35, "minecraft:bread");
        var act = new PlazaGatherActivity();
        var group = List.of(a, b);
        try (var ear = new Ear(level, a.position())) {
            h.assertTrue(act.talk(level, group) && act.talk(level, group), "真实爱好可以接上面包话题");
            var lines = ear.linesFrom(b);
            h.assertTrue(lines.stream().anyMatch(x -> x.contains("dialog.bmfstown.plaza.like"))
                    && lines.stream().noneMatch(x -> x.contains("dialog.bmfstown.eat_favored")),
                    "回应者不能凭喜好评价口味 " + lines);
            h.assertTrue(b.getMemoryState().impressions().isEmpty()
                    && b.getPrefs().preferenceState().pendingFood(Math.floorDiv(level.getDayTime(), 24000L)),
                    "不能补进餐印象或占用进餐奖励");
        }
        h.succeed();
    }
}
