package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.block.ModBlocks;
import com.bmf.bmfstown.chronicle.Chronicle;
import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.chronicle.PersonalStories;
import com.bmf.bmfstown.chronicle.HistoryNames;
import com.bmf.bmfstown.entity.DeathReceipt;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.MemoryState;
import com.bmf.bmfstown.menu.ResidentMenuProvider;
import com.bmf.bmfstown.town.GraveyardData;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

/** 走真实查询与网络编解码；不把可控关系夹具或服务端测试冒充自然交流和图形验证。 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class StoryTests {
    private static final String TEMPLATE = "smoketests.empty3x3x3";

    private static Resident resident(GameTestHelper h, int x, UUID town, String name) {
        Resident r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(x, 1, 1));
        r.setNoAi(true);
        r.setCustomName(Component.literal(name));
        r.getIdentity().setTownId(town);
        return r;
    }

    @GameTest(template = TEMPLATE)
    public static void namesSurviveMoveUnloadAndReloadWithoutRewritingFacts(GameTestHelper h) {
        var level = h.getLevel();
        var viewer = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "history_names"));
        var town = new Town(UUID.randomUUID(), "旧镇", "tester", level.dimension().location().toString(),
                h.absolutePos(BlockPos.ZERO), h.absolutePos(new BlockPos(2, 2, 2)));
        var towns = TownSaveData.get(level);
        towns.add(town);
        try {
            var a = resident(h, 1, town.id(), "同名");
            var b = resident(h, 2, town.id(), "同名");
            var id = b.getUUID();
            com.bmf.bmfstown.chronicle.Milestones.joined(level, a);
            Friendships.get(level).record(level, a, b, 1);
            var pair = Friendships.Pair.of(a.getUUID(), b.getUUID());
            var oldMeeting = "social:first:" + pair.low() + ":" + pair.high();
            h.assertTrue(Chronicle.entries(level, town.id()).size() == 1,
                    "新初识只留下个人经历，不增加城镇事实");
            Chronicle.add(level, town.id(), oldMeeting, "社交", "同名和同名初次相识。", pair.low(), pair.high());
            com.bmf.bmfstown.chronicle.Milestones.maxTier(level, b,
                    com.bmf.bmfstown.entity.profile.SkillType.COMBAT);
            Chronicle.add(level, town.id(), "", "奇闻", "「同名」发现了《同名》手记", id, null);
            Chronicle.add(level, town.id(), "", "旧文", "同名写下旧镇。", null, null);
            var memory = a.getMemoryState().save();
            var entries = Chronicle.entries(level, town.id());
            b.setCustomName(Component.literal("中间名"));
            b.setCustomName(Component.literal("晚风"));
            b.getIdentity().setTownId(UUID.randomUUID());
            towns.rename(town.id().toString(), null, "新镇");
            a.getMemoryState().loadFrom(memory.copy());
            b.remove(net.minecraft.world.entity.Entity.RemovalReason.UNLOADED_TO_CHUNK);
            h.assertTrue(level.getEntity(id) == null, "卸载夹具不应依赖实体查询");
            var directory = HistoryNames.Directory.get(level);
            var copy = HistoryNames.Directory.load(directory.save(new CompoundTag(), level.registryAccess()),
                    level.registryAccess());
            h.assertTrue("晚风".equals(copy.lookup(id)) && "同名".equals(copy.lookup(a.getUUID())),
                    "连续改名、迁镇、卸载后，姓名索引按身份存读");
            var req = new ChroniclePackets.Request(town.id().toString(), "", id, Long.MAX_VALUE, 1, null, false);
            var result = ChroniclePackets.pageFor(viewer, req);
            var buf = Unpooled.buffer();
            try {
                ChroniclePackets.Response.STREAM_CODEC.encode(buf, result);
                var wire = ChroniclePackets.Response.STREAM_CODEC.decode(buf);
                var rows = wire.entries();
                h.assertTrue(!buf.isReadable() && result.allowed() && rows.size() == 3
                        && rows.get(0).text().equals("「晚风」发现了《同名》手记")
                        && rows.get(1).text().equals("晚风把格斗练到了传奇。")
                        && rows.get(2).text().contains("同名") && rows.get(2).text().contains("晚风")
                        && rows.stream().allMatch(row -> "晚风".equals(id.equals(row.first())
                                ? row.firstName() : row.secondName())), "同名异人、角色名与书名不混改，筛选仍命中原 UUID");
            } finally {
                buf.release();
            }
            var all = ChroniclePackets.pageFor(viewer,
                    new ChroniclePackets.Request(town.id().toString(), "", null, Long.MAX_VALUE, 2, null, false));
            h.assertTrue(all.entries().getFirst().text().equals("同名写下旧镇。")
                    && all.entries().getLast().text().equals("同名加入了「新镇」。"), "无标识旧文不追改，入镇按历史镇号取新名");
            viewer.setPos(a.position());
            viewer.containerMenu = new ResidentMenuProvider(a, false).createMenu(1, viewer.getInventory(), viewer);
            var ledger = ModNetworking.ledgerFor(viewer, a, 0);
            var people = StoryPackets.pageFor(viewer, new StoryPackets.Request(a.getId(), false,
                    PersonalStories.Topic.PEOPLE.ordinal(), 0, 0, 3));
            h.assertTrue(people.allowed() && people.data().name().equals("晚风")
                    && people.data().paragraphs().getFirst().text().contains("晚风")
                    && ledger.experiences().stream().anyMatch(e -> e.text().equals("加入了「新镇」。"))
                    && ledger.experiences().stream().anyMatch(e -> e.text().contains("同名") && e.text().contains("晚风"))
                    && memory.equals(a.getMemoryState().save()) && entries.equals(Chronicle.entries(level, town.id())),
                    "履历、人物筛选和故事一致，底层证据没有被展示反写");
            // 本人迁走后，先前的入镇经历仍指向原镇；原镇注销后宁取快照，也不借用现居镇。
            var destination = new Town(UUID.randomUUID(), "现居镇", "tester", level.dimension().location().toString(),
                    h.absolutePos(new BlockPos(8, 0, 0)), h.absolutePos(new BlockPos(10, 2, 2)));
            towns.add(destination);
            try {
                a.getIdentity().setTownId(destination.id());
                var moved = ModNetworking.ledgerFor(viewer, a, 0).experiences();
                h.assertTrue(moved.stream().anyMatch(e -> e.text().equals("加入了「新镇」。"))
                        && moved.stream().noneMatch(e -> e.text().contains("现居镇")),
                        "同一原镇改名后取其最新名称，不取本人迁入的另一镇");
                towns.remove(town.id().toString(), null);
                var missing = ModNetworking.ledgerFor(viewer, a, 0).experiences();
                h.assertTrue(missing.stream().anyMatch(e -> e.text().equals("加入了「旧镇」。"))
                        && memory.equals(a.getMemoryState().save()), "原镇注销时快照不丢失、不指向现居镇");
            } finally {
                towns.remove(destination.id().toString(), null);
            }
        } finally {
            towns.remove(town.id().toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void graveNamesAreLiveButDeathCutoffsStayFrozen(GameTestHelper h) {
        var level = h.getLevel();
        var a = resident(h, 1, UUID.randomUUID(), "春日");
        var b = resident(h, 2, a.getIdentity().townId(), "故知");
        var m = a.getMemoryState();
        var e = new MemoryState.Evidence(a.getUUID(), "春日", b.getUUID(), "故知", a.getIdentity().townId(),
                "甲镇", "minecraft:overworld", 0, 0, 0);
        m.remember("loss:" + b.getUUID(), 12, "好友「故知」去世了。", 4, e);
        var yard = new GraveyardData();
        var claim = (DeathReceipt) a;
        h.assertTrue(claim.bmfstown$claimDeath(), "第一次确认死亡");
        yard.record(a, level, a.damageSources().mobAttack(b));
        UUID first = yard.latestDeath(a.getUUID());
        a.setHealth(10);
        a.setCustomName(Component.literal("春日新名"));
        b.setCustomName(Component.literal("故知新名"));
        m.remember("learned-book:after", 14, "复生后学会的书。");
        h.assertTrue(claim.bmfstown$claimDeath(), "第二次确认死亡");
        yard.record(a, level, a.damageSources().genericKill());
        a.discard();
        b.discard();
        var copy = GraveyardData.load(yard.save(new CompoundTag(), level.registryAccess()), level.registryAccess());
        var names = HistoryNames.get(level);
        var grave = copy.forDisplay(copy.find(first), names);
        var story = PersonalStories.page(copy.person(first), copy.story(first), 0,
                PersonalStories.Topic.LIFE, 0, 0, null, names);
        var loss = story.paragraphs().getFirst();
        h.assertTrue(grave.name().equals("春日新名") && grave.killer().getString().equals("故知新名")
                && grave.id().equals(first) && copy.find(first).name().equals("春日")
                && copy.find(first).killer().getString().equals("故知")
                && copy.story(copy.latestDeath(a.getUUID())).size() == 2 && story.paragraphs().size() == 1
                && loss.day() == 12 && loss.deathDay() == 4 && loss.text().contains("春日新名")
                && loss.text().contains("故知新名") && copy.story(first).getFirst().evidence().otherName().equals("故知"),
                "姓名随身份更新；第一次碑文不引入后来的经历，死因、快照和知情日不变");
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void legacyHistoryResolvesOnlyProvenRoles(GameTestHelper h) {
        var level = h.getLevel();
        var a = resident(h, 1, null, "甲新名");
        var b = resident(h, 2, null, "乙新名");
        var names = HistoryNames.get(level);
        UUID subject = a.getUUID(), peer = b.getUUID();
        var fact = new MemoryState.Experience("social:first:" + peer + ":" + subject, 2, "早期相识。");
        var original = new MemoryState.Experience("untagged", 2, "甲和乙初次相识。");
        var wrong = new MemoryState.Experience("social:first:" + UUID.randomUUID() + ":" + peer, 2, "无关人物。");
        var unknown = new MemoryState.Experience("loss:" + UUID.randomUUID(), 2, "旧档原句。");
        var text = PersonalStories.eventText(subject, fact, names).getString();
        h.assertTrue(text.contains("甲新名") && text.contains("乙新名")
                && PersonalStories.eventText(subject, original, names).getString().equals(original.text())
                && PersonalStories.eventText(subject, wrong, names).getString().equals(wrong.text())
                && PersonalStories.eventText(subject, unknown, names).getString().equals(unknown.text()),
                "旧稳定键可解析；无键、不相关或无资料时原文安全回退");
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void sharedFactsArePersonalAndStable(GameTestHelper h) {
        var level = h.getLevel();
        var town = new Town(UUID.randomUUID(), "相识之地", "tester", level.dimension().location().toString(),
                h.absolutePos(BlockPos.ZERO), h.absolutePos(new BlockPos(2, 2, 2)));
        var towns = TownSaveData.get(level);
        towns.add(town);
        try {
            var a = resident(h, 1, town.id(), "小甲");
            var b = resident(h, 2, town.id(), "小乙");
            var f = Friendships.get(level);
            f.record(level, a, b, 1);
            f.record(level, b, a, 2);
            f.record(level, b, a, 3);
            // 第四日谈到双方都喜欢的事，固定结友证据，不依赖随机性格恰好互相欣赏。
            f.record(level, a, b, 4, true);
            for (long d = 5; d <= 8; d++) f.jointActivity(level, a, b, d, Friendships.JointActivity.SPARRING);
            var pair = Friendships.Pair.of(a.getUUID(), b.getUUID());
            h.assertTrue(Chronicle.entries(level, town.id()).size() == 1
                    && Chronicle.has(level, town.id(), "social:friend:" + pair.low() + ":" + pair.high()),
                    "四日交谈含一次同好，再加四日切磋，镇史只记正式结友");
            var left = a.experiences().stream().filter(e -> e.key().startsWith("social:habit:")).toList();
            var right = b.experiences().stream().filter(e -> e.key().startsWith("social:habit:")).toList();
            h.assertTrue(left.size() == 1 && right.size() == 1 && left.getFirst().key().equals(right.getFirst().key()),
                    "共同习惯只在首次具备证据时写双方，一件事有同一事实键");
            var evidence = left.getFirst().evidence();
            h.assertTrue(evidence.count() == 3 && evidence.days() == 3 && evidence.other().equals(b.getUUID())
                            && right.getFirst().evidence().other().equals(a.getUUID())
                            && evidence.place().equals("相识之地"), "按本人保存他方、地点、总次数和不同天数");
            b.setCustomName(Component.literal("后来的名字"));
            b.getIdentity().setTownId(UUID.randomUUID());
            a.getMemoryState().loadFrom(a.getMemoryState().save());
            var page = PersonalStories.page(a.getUUID(), a.experiences(), 0,
                    PersonalStories.Topic.PEOPLE, 0, 0, f, HistoryNames.get(h.getLevel()));
            h.assertTrue(page.people() == 1 && page.name().equals("后来的名字") && page.relation().equals(Friendships.Stage.FRIEND.name())
                    && page.paragraphs().stream().allMatch(t -> t.text().contains("后来的名字") && !t.text().contains("小乙"))
                    && a.experiences().stream().allMatch(t -> t.evidence().otherName().equals("小乙")),
                    "改名迁镇、存读后按身份显示新名，原证据和关系不变");
        } finally {
            towns.remove(town.id().toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void privatePagesAndMalformedRequests(GameTestHelper h) {
        var level = h.getLevel();
        var viewer = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "story_local"));
        var a = resident(h, 1, null, "甲");
        var b = resident(h, 2, null, "乙");
        a.remember("join:old", 22, "加入小镇。");
        a.remember("learned-book:first", 13, "学会了第一本书。");
        a.remember("skill-max:first", 15, "达到了传奇。");
        viewer.setPos(a.position());
        var q = new StoryPackets.Request(a.getId(), false, PersonalStories.Topic.CAREER.ordinal(), 0, 0, 7);
        h.assertTrue(!StoryPackets.pageFor(viewer, q).allowed(), "没开履历不能用实体编号翻故事");
        viewer.containerMenu = new ResidentMenuProvider(a, false).createMenu(1, viewer.getInventory(), viewer);
        var reply = StoryPackets.pageFor(viewer, q);
        h.assertTrue(reply.allowed() && reply.data().paragraphs().size() == 2
                && reply.data().paragraphs().getFirst().text().contains("第一本"), "职业主题只展示学习和生涯事实");
        h.assertTrue(!StoryPackets.pageFor(viewer,
                new StoryPackets.Request(b.getId(), false, 0, 0, 0, 8)).allowed(), "当前面板不能串读别人");
        h.assertTrue(!StoryPackets.pageFor(viewer,
                new StoryPackets.Request(a.getId(), false, 99, 0, 0, 9)).allowed(), "拒绝未知主题");
        var wire = Unpooled.buffer();
        try {
            StoryPackets.Request.CODEC.encode(wire, q);
            StoryPackets.Response.CODEC.encode(wire, reply);
            h.assertTrue(q.equals(StoryPackets.Request.CODEC.decode(wire))
                    && reply.equals(StoryPackets.Response.CODEC.decode(wire)) && !wire.isReadable(),
                    "故事查询及分页回包完整往返");
        } finally {
            wire.release();
        }
        viewer.setPos(a.position().add(64, 0, 0));
        h.assertTrue(!StoryPackets.pageFor(viewer, q).allowed(), "离开即拒绝下一页");
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void graveKeepsAnEpisodeNotALivePointer(GameTestHelper h) {
        var level = h.getLevel();
        var a = resident(h, 1, UUID.randomUUID(), "同一人");
        var yard = new GraveyardData();
        a.remember("join:test", 1, "先入镇。");
        var claim = (DeathReceipt) a;
        h.assertTrue(claim.bmfstown$claimDeath(), "夹具模拟已确认死亡");
        yard.record(a, level, a.damageSources().genericKill());
        yard.record(a, level, a.damageSources().genericKill());
        UUID first = yard.latestDeath(a.getUUID());
        h.assertTrue(a.getUUID().equals(first) && yard.unburied().size() == 1, "第一次死亡兼容旧 ID，重复不写");
        a.setHealth(10.0F);
        a.remember("learned-book:later", 2, "复生后才学会。");
        h.assertTrue(claim.bmfstown$claimDeath(), "实体恢复健康后才可再次确认");
        yard.record(a, level, a.damageSources().genericKill());
        var tag = yard.save(new CompoundTag(), level.registryAccess());
        var copy = GraveyardData.load(tag, level.registryAccess());
        UUID second = copy.latestDeath(a.getUUID());
        h.assertTrue(!first.equals(second) && copy.story(first).size() == 1 && copy.story(second).size() == 2
                && copy.story(first).getFirst().text().equals("先入镇。"), "同一人复生再死不回写第一次碑文");
        tag.remove("Stories");
        var old = GraveyardData.load(tag, level.registryAccess());
        h.assertTrue(old.story(first).isEmpty() && old.find(first).name().equals("同一人"),
                "旧名册缺故事时保留碑文，不捏造事实");
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void boundGraveRequiresStillValidView(GameTestHelper h) {
        var level = h.getLevel();
        var viewer = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "story_grave"));
        BlockPos stone = h.absolutePos(new BlockPos(1, 1, 2));
        var town = new Town(UUID.randomUUID(), "墓园", "tester", level.dimension().location().toString(),
                stone, stone);
        town.addMember(UUID.randomUUID(), "other");
        var towns = TownSaveData.get(level);
        towns.add(town);
        try {
            var a = resident(h, 1, town.id(), "故人甲");
            var b = resident(h, 2, town.id(), "故人乙");
            Friendships.get(level).record(level, a, b, 1);
            var yard = GraveyardData.get(level);
            yard.record(a, level, a.damageSources().genericKill());
            yard.record(b, level, b.damageSources().genericKill());
            level.setBlockAndUpdate(stone, ModBlocks.GRAVE_STONE.get().defaultBlockState());
            yard.bindSlot(stone, a.getUUID());
            viewer.setPos(a.position());
            a.discard();
            b.discard();
            var q = new StoryPackets.Request(0, true, PersonalStories.Topic.PEOPLE.ordinal(), 0, 0, 42);
            h.assertTrue(!StoryPackets.pageFor(viewer, q).allowed(), "未打开墓碑，拒绝任意查询");
            StoryPackets.opened(viewer, stone, a.getUUID());
            h.assertTrue(!StoryPackets.pageFor(viewer, q).allowed(), "不能越权翻死者的详细故事");
            town.addMember(viewer.getUUID(), "viewer");
            var result = StoryPackets.pageFor(viewer, q);
            h.assertTrue(result.allowed() && result.data().name().equals("故人乙"), "两人均无实体也能查询死亡时故事");
            viewer.setPos(viewer.position().add(32, 0, 0));
            h.assertTrue(!StoryPackets.pageFor(viewer, q).allowed(), "离开墓碑后不能续查");
            viewer.setPos(stone.getX(), stone.getY(), stone.getZ());
            yard.clearSlot(stone);
            yard.bindSlot(stone, b.getUUID());
            h.assertTrue(!StoryPackets.pageFor(viewer, q).allowed(), "同一位置换碑不串读");
            level.destroyBlock(stone, false);
        } finally {
            towns.remove(town.id().toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void chronologyAndUnknownRecordsStayIntact(GameTestHelper h) {
        var memory = new MemoryState();
        String message = "很久以前".repeat(750) + "。";
        memory.remember("unknown:legacy", 11, message);
        memory.remember("loss:" + UUID.randomUUID(), 23, "失友。", 14);
        memory.remember("join:a", 5, "入镇。");
        StringBuilder visible = new StringBuilder();
        UUID subject = UUID.randomUUID();
        for (int page = 0; ; page++) {
            var view = PersonalStories.page(subject, memory.experiences(), 0,
                    PersonalStories.Topic.LIFE, 0, page, null, HistoryNames.get(h.getLevel()));
            for (var row : view.paragraphs()) {
                visible.append(row.text());
                if (row.continued()) h.assertTrue(row.formatted().getString().equals(row.text()), "跨页续文不重复日期");
                if (row.text().equals("失友。")) {
                    h.assertTrue(row.day() == 23 && row.deathDay() != null && row.deathDay() == 14,
                            "知情与去世日期独立保留");
                }
            }
            if (page + 1 == view.pages()) break;
        }
        String text = visible.toString();
        h.assertTrue(text.indexOf("入镇。") < text.indexOf(message) && text.indexOf(message) < text.indexOf("失友。")
                && text.contains("失友。"), "旧经历不截断，按知情日排序并区分去世日期");
        var before = new PersonalStories.Paragraph("入镇。", 8, 7, null, false).formatted();
        h.assertTrue(before.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents year
                        && year.getKey().equals("calendar.bmfstown.date.bce")
                        && year.getArgs().length == 1 && Integer.valueOf(1).equals(year.getArgs()[0]),
                "纪元前一天按公元前 1 年显示，不得显示公元 0 年");
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void oldSummariesAreNotDatesOrLifetimeTotals(GameTestHelper h) {
        var a = resident(h, 1, UUID.randomUUID(), "桃花");
        var b = resident(h, 2, a.getIdentity().townId(), "青杏");
        String pair = a.getUUID() + ":" + b.getUUID();
        var m = a.getMemoryState();
        var e = new MemoryState.Evidence(a.getUUID(), "桃花", b.getUUID(), "青杏", a.getIdentity().townId(),
                "旧镇", "minecraft:overworld", 0, 3, 3);
        m.remember("social:first:" + pair, 1, "青杏和桃花初次相识。", 1, e);
        m.remember("social:friend:" + pair, 4, "青杏和桃花结为朋友。", 4, e);
        m.remember("social:habit:sparring:" + pair, 7, "青杏和桃花共同参与比武，共3次，分布在3天。", 7, e);
        m.remember("social:habit:teaching:" + pair, 12, "青杏和桃花共同参与教学，共3次，分布在3天。", 12, e);
        var old = m.save();
        m.loadFrom(old.copy());
        var yard = new GraveyardData();
        var claim = (DeathReceipt) a;
        h.assertTrue(claim.bmfstown$claimDeath(), "第一次死亡");
        yard.record(a, h.getLevel(), a.damageSources().genericKill());
        UUID grave = yard.latestDeath(a.getUUID());
        a.setHealth(10);
        b.setCustomName(Component.literal("后来改名"));
        b.getIdentity().setTownId(UUID.randomUUID());
        var people = PersonalStories.page(a.getUUID(), a.experiences(), 0, PersonalStories.Topic.PEOPLE, 0, 0, null, HistoryNames.get(h.getLevel()));
        var rows = people.paragraphs();
        h.assertTrue(rows.size() == 4 && rows.get(0).overview() && rows.get(1).overview()
                && rows.get(0).formatted().equals(rows.get(0).body())
                && rows.get(0).body().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents spar
                && spar.getKey().equals("story.bmfstown.spar")
                && rows.get(1).body().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents lesson
                && lesson.getKey().equals("story.bmfstown.lesson")
                && rows.stream().allMatch(r -> !r.text().contains("分布") && r.text().contains("后来改名"))
                && rows.get(2).day() == 1 && rows.get(3).day() == 4 && people.name().equals("后来改名"),
                "旧证据按稳定身份显示新名，不推断总次数和教学方向，初识与结友仍是两日");
        var life = PersonalStories.page(a.getUUID(), a.experiences(), 0, PersonalStories.Topic.LIFE, 0, 0, null, HistoryNames.get(h.getLevel()));
        h.assertTrue(life.paragraphs().equals(rows.subList(2, 4)) && old.equals(m.save()), "生平一致且不回写旧履历");
        var viewer = new FakePlayer(h.getLevel(), new GameProfile(UUID.randomUUID(), "old_pages"));
        viewer.setPos(a.position());
        viewer.containerMenu = new ResidentMenuProvider(a, false).createMenu(1, viewer.getInventory(), viewer);
        var dated = ModNetworking.ledgerFor(viewer, a, 0);
        h.assertTrue(dated.experienceTotal() == 2 && dated.experiences().getFirst().text().contains("桃花")
                && dated.experiences().stream().allMatch(r -> !r.text().contains("分布") && r.text().contains("后来改名")), "经历也剔除累计快照");
        m.remember("social:close:" + pair, 15, "复生后才亲密。", 15, e);
        m.remember("social:habit:tavern:" + pair, 16, "复生后才有酒馆。", 16, e);
        h.assertTrue(claim.bmfstown$claimDeath(), "复生后再次死亡");
        yard.record(a, h.getLevel(), a.damageSources().genericKill());
        var loaded = GraveyardData.load(yard.save(new CompoundTag(), h.getLevel().registryAccess()),
                h.getLevel().registryAccess());
        var first = PersonalStories.page(loaded.person(grave), loaded.story(grave), 0, PersonalStories.Topic.PEOPLE, 0, 0, null, HistoryNames.get(h.getLevel()));
        var later = PersonalStories.page(a.getUUID(), loaded.story(loaded.latestDeath(a.getUUID())), 0,
                PersonalStories.Topic.PEOPLE, 0, 0, null, HistoryNames.get(h.getLevel()));
        h.assertTrue(first.equals(people) && first.relation().equals("FRIEND") && later.relation().equals("CLOSE")
                && later.pages() == 2, "旧碑人际不读取复生后才有的关系和习惯，新碑独立分页");
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void specificTopicAndMissingEvidenceRoundTrip(GameTestHelper h) {
        var m = new MemoryState();
        UUID actor = UUID.randomUUID(), other = UUID.randomUUID();
        String pair = actor + ":" + other;
        String apple = "bmfstown:food/item/minecraft/apple";
        String name = "在白桦林尽头的向日葵田边长大的青禾";
        var e = new MemoryState.Evidence(actor, "春枝", other, name, null, "", "minecraft:overworld",
                0, 3, 3, apple, "food", Component.translatable("item.minecraft.apple"));
        m.remember("social:habit:teaching:" + pair, 4, "不可复述的统计句。");
        m.remember("social:habit:tavern:" + pair, 6, "同日多次不能当习惯。", 6,
                new MemoryState.Evidence(actor, "春枝", other, name, null, "", "minecraft:overworld", 0, 10, 1));
        var empty = PersonalStories.page(actor, m.experiences(), 0, PersonalStories.Topic.PEOPLE, 0, 0, null, HistoryNames.get(h.getLevel()));
        h.assertTrue(empty.people() == 0 && empty.paragraphs().isEmpty(), "缺证据不凑出一段相处史或空人物");
        m.remember("social:habit:like:" + apple + ":" + pair, 8, "谈资。", 8, e);
        m.remember("social:habit:plaza:" + pair, 9, "广场。", 9, e);
        m.remember("loss:" + other, 17, "得知故人离世。", 7, e);
        m.loadFrom(m.save());
        var people = PersonalStories.page(actor, m.experiences(), 8, PersonalStories.Topic.PEOPLE, 0, 0, null, HistoryNames.get(h.getLevel()));
        var wire = Unpooled.buffer();
        try {
            StoryPackets.Response.CODEC.encode(wire, new StoryPackets.Response(77, true, people));
            var data = StoryPackets.Response.CODEC.decode(wire).data();
            var rows = data.paragraphs();
            h.assertTrue(!wire.isReadable() && data.name().equals(name) && rows.size() == 3
                    && rows.get(0).overview() && rows.get(1).overview() && !rows.get(2).overview()
                    && rows.get(0).body().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents like
                    && like.getKey().equals("story.bmfstown.liked")
                    && like.getArgs()[2].equals(Component.translatable("item.minecraft.apple"))
                    && rows.get(2).day() == 17 && rows.get(2).deathDay() == 7, "长姓名与主题翻译组件跨存档、封包，死亡与知情两日不合并");
        } finally {
            wire.release();
        }
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void oldStoryCrossesPagesWithoutBreakingPunctuation(GameTestHelper h) {
        var m = new MemoryState();
        String text = "田".repeat(1600) + "，" + "风".repeat(1597) + "。🌸" + "花".repeat(3600) + "。";
        m.remember("original:unknown", 1, text);
        StringBuilder visible = new StringBuilder();
        var id = UUID.randomUUID();
        for (int page = 0; page < 2; page++) {
            var view = PersonalStories.page(id, m.experiences(), 0, PersonalStories.Topic.LIFE, 0, page, null, HistoryNames.get(h.getLevel()));
            h.assertTrue(view.pages() == 2 && view.page() == page, "传输分片数与翻页一致");
            for (var row : view.paragraphs()) {
                h.assertTrue(!PersonalStories.closing(row.text().codePointAt(0))
                        && !Character.isLowSurrogate(row.text().charAt(0))
                        && (visible.isEmpty() != row.continued()), "不拆表情、句末标点不落在下页开头、不重复日期");
                visible.append(row.text());
            }
        }
        h.assertTrue(visible.toString().equals(text), "原文没有被断行或翻页吞掉");
        h.succeed();
    }

    private StoryTests() {}
}
