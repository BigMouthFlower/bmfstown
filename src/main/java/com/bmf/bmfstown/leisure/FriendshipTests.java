package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.PreferenceView;
import com.bmf.bmfstown.entity.domain.MemoryState;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.town.TownZone;
import com.bmf.bmfstown.town.TownWandMode;
import net.minecraft.network.chat.Component;
import net.minecraft.nbt.Tag;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.preference.SocialPreferences;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class FriendshipTests {
    private static final String TEMPLATE = "smoketests.empty3x3x3";

    private static Resident resident(GameTestHelper helper, int x, int z) {
        Resident resident = helper.spawn(ModEntities.RESIDENT.get(), new BlockPos(x, 1, z));
        resident.setNoAi(true);
        resident.getStatus().setMood(50);
        return resident;
    }

    private static void sameTown(Resident... residents) {
        UUID townId = UUID.randomUUID();
        for (int i = 0; i < residents.length; i++) {
            Resident resident = residents[i];
            resident.getIdentity().setTownId(townId);
            resident.getTraitState().setTraitForCommand(null);
            // 本组锁定“被选中且愿意回应”的情形；内向者意愿由独立分布用例覆盖。
            resident.getStatus().setAxis(PersonalityAxis.SOCIAL, 80);
            fixedInterests(resident, i, false);
        }
    }

    /** 每个人有不同的正式欣赏，不能靠随机同好“恰好”接上话。 */
    private static void fixedInterests(Resident resident, int index, boolean likesBread) {
        CompoundTag save = new CompoundTag();
        CompoundTag prefs = new CompoundTag();
        prefs.putInt("Version", 1);
        var ids = new net.minecraft.nbt.ListTag();
        var admiration = new CompoundTag();
        admiration.putString("Id", SocialPreferences.admire(PersonalityAxis.values()[index], true));
        admiration.putBoolean("Likes", true);
        ids.add(admiration);
        if (likesBread) {
            var favorite = new CompoundTag();
            favorite.putString("Id", com.bmf.bmfstown.preference.food.FoodPreferenceIndex.PREFIX
                    + "item/minecraft/bread");
            favorite.putBoolean("Likes", true);
            ids.add(favorite);
        }
        prefs.put("Base", ids);
        save.put("PreferenceState", prefs);
        resident.getPrefs().preferenceState().load(save, false);
        resident.syncClient();
    }

    @GameTest(template = TEMPLATE)
    public static void friendshipCreditsOnlyOncePerDay(GameTestHelper helper) {
        var level = helper.getLevel();
        Resident first = resident(helper, 1, 1);
        Resident second = resident(helper, 2, 1);
        sameTown(first, second);
        PlazaGatherActivity activity = new PlazaGatherActivity();
        List<Resident> group = List.of(first, second);
        first.getMemoryState().addImpression("starving", 1, 35, "");
        second.getMemoryState().addImpression("starving", 1, 35, "");
        helper.assertTrue(activity.talk(level, group), "真实共同印象开口");
        helper.assertTrue(!Friendships.get(level).hasMet(first.getUUID(), second.getUUID()),
                "仅开口尚不能相识");
        helper.assertTrue(activity.talk(level, group), "另一位当事人接话");
        Friendships data = Friendships.get(level);
        helper.assertTrue(data.days(first.getUUID(), second.getUUID()) == 1, "一次真实回应应记一天");
        for (int round = 0; round < 6; round++) {
            Friendships.get(level).record(level, first, second, com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(level), true);
        }
        helper.assertTrue(data.days(first.getUUID(), second.getUUID()) == 1, "同一天重复回应不能刷关系");
        helper.assertTrue(!data.areFriends(first.getUUID(), second.getUUID()), "单日不应直接结友");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void friendshipNeedsDaysAndBothSidesThenSurvives(GameTestHelper helper) {
        var level = helper.getLevel();
        Resident first = resident(helper, 1, 1);
        Resident second = resident(helper, 2, 1);
        sameTown(first, second);
        UUID a = first.getUUID();
        UUID b = second.getUUID();
        long time = level.getDayTime();
        long base = time - Math.floorMod(time, 24000L);
        try {
            level.setDayTime(base + 24000L * 200 + 6000);
            Friendships.get(level).record(level, first, second, com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(level), true);
            helper.assertTrue(Friendships.get(level).days(a, b) == 1, "第一天应由甲主动");

            level.setDayTime(base + 24000L * 201 + 6000);
            Friendships.get(level).record(level, second, first, com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(level), true);
            helper.assertTrue(Friendships.get(level).days(a, b) == 2, "第二天应由乙主动");
            helper.assertTrue(!Friendships.get(level).areFriends(a, b), "跨两天还不够结友");

            level.setDayTime(base + 24000L * 202 + 6000);
            Friendships.get(level).record(level, first, second, com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(level), true);
            Friendships data = Friendships.get(level);
            helper.assertTrue(data.areFriends(a, b), "三日聊到共同爱好且双方主动后应结友");
            helper.assertTrue(data.bond(a, b).bothInitiated(), "双方主动标记丢失");
            helper.assertTrue(data.friendCount(a) == 1 && data.friendCount(b) == 1, "朋友数不对");

            Friendships loaded = Friendships.load(
                    data.save(new CompoundTag(), level.registryAccess()), level.registryAccess());
            helper.assertTrue(loaded.areFriends(a, b) && loaded.days(a, b) == 3, "读档丢失朋友关系");

            level.setDayTime(base + 24000L * 260 + 6000);
            helper.assertTrue(Friendships.get(level).areFriends(a, b), "长期无交流不应被动衰减");
        } finally {
            level.setDayTime(time);
        }
        helper.succeed();
    }

    @GameTest(template = "fireworkstests.room13x6x11")
    public static void friendshipSkipsBystandersAndFarPartners(GameTestHelper helper) {
        var level = helper.getLevel();
        Resident first = resident(helper, 1, 4);
        Resident second = resident(helper, 2, 4);
        Resident bystander = resident(helper, 11, 4);
        sameTown(first, second, bystander);

        helper.assertTrue(LeisureConversation.eligiblePartner(first, second), "近处同镇伙伴应可选");
        helper.assertTrue(!LeisureConversation.eligiblePartner(first, bystander), "过远的伙伴不能选");

        PlazaGatherActivity activity = new PlazaGatherActivity();
        List<Resident> group = List.of(first, second, bystander);
        first.getMemoryState().addImpression("starving", 1, 35, "");
        second.getMemoryState().addImpression("starving", 1, 35, "");
        helper.assertTrue(activity.talk(level, group), "真实共同印象开口");
        helper.assertTrue(!Friendships.get(level).hasMet(first.getUUID(), second.getUUID()),
                "仅开口尚不能相识");
        helper.assertTrue(com.bmf.bmfstown.social.DialogEngine.sayDirect(bystander,
                net.minecraft.network.chat.Component.literal("旁听者的独白")), "旁听者独白成功");
        Friendships data = Friendships.get(level);
        helper.assertTrue(!data.hasMet(first.getUUID(), bystander.getUUID()), "旁听者发言不能算交流");

        helper.assertTrue(activity.talk(level, group), "被选伙伴回应");
        helper.assertTrue(data.days(first.getUUID(), second.getUUID()) == 1, "被选伙伴真实回应后才应入账");
        helper.assertTrue(!data.hasMet(first.getUUID(), bystander.getUUID()), "旁听者不应被连带加分");
        helper.succeed();
    }

    @GameTest(template = "fireworkstests.room13x6x11")
    public static void actualSpeechAnswersOnePartnerOnly(GameTestHelper helper) {
        var level = helper.getLevel();
        Resident a = resident(helper, 1, 4);
        Resident b = resident(helper, 6, 4);
        Resident c = resident(helper, 11, 4);
        sameTown(a, b, c);
        fixedInterests(b, 1, true);
        PlazaGatherActivity activity = new PlazaGatherActivity();
        a.getMemoryState().addImpression("eat_favored", 1, 35, "minecraft:bread");
        helper.assertTrue(activity.talk(level, List.of(a, b)), "甲应能向乙开口");
        c.getMemoryState().addImpression("eat_favored", 1, 35, "minecraft:bread");
        helper.assertTrue(activity.talk(level, List.of(c, b)), "甲离场后丙应能向乙开口");
        helper.assertTrue(!Friendships.get(level).hasMet(c.getUUID(), b.getUUID()), "丙开口前后都未收到回应");
        helper.assertTrue(activity.talk(level, List.of(a, b, c)), "乙应能回应丙");
        Friendships data = Friendships.get(level);
        helper.assertTrue(data.hasMet(c.getUUID(), b.getUUID()), "乙回应的丙应入账");
        helper.assertTrue(!data.hasMet(a.getUUID(), b.getUUID()), "乙的一句回应不应同时结算离场又回来的甲");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void unrelatedSpeechIsNotAReply(GameTestHelper helper) {
        var level = helper.getLevel();
        Resident a = resident(helper, 1, 1);
        Resident b = resident(helper, 2, 1);
        sameTown(a, b);
        PlazaGatherActivity activity = new PlazaGatherActivity();
        List<Resident> group = List.of(a, b);
        a.getMemoryState().addImpression("starving", 1, 35, "");
        helper.assertTrue(activity.talk(level, group), "甲应能谈起挨饿");
        b.getMemoryState().addImpression("sleepless", 1, 35, "");
        helper.assertTrue(activity.talk(level, group), "乙应能另起话题");
        helper.assertTrue(!Friendships.get(level).hasMet(a.getUUID(), b.getUUID()),
                "乙谈起失眠不能算作回应甲挨饿的话题");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void failedReplyDoesNotAdvanceBond(GameTestHelper helper) {
        var level = helper.getLevel();
        Resident a = resident(helper, 1, 1);
        Resident b = resident(helper, 2, 1);
        sameTown(a, b);
        fixedInterests(b, 1, true);
        PlazaGatherActivity activity = new PlazaGatherActivity();
        List<Resident> group = List.of(a, b);
        a.getMemoryState().addImpression("eat_favored", 1, 35, "minecraft:bread");
        helper.assertTrue(activity.talk(level, group), "甲先发言");
        helper.assertTrue(com.bmf.bmfstown.social.DialogEngine.sayDirect(b,
                net.minecraft.network.chat.Component.literal("占用气泡")), "预置发言成功");
        helper.assertTrue(!activity.talk(level, group), "嘴忙时回应必须失败");
        helper.assertTrue(!Friendships.get(level).hasMet(a.getUUID(), b.getUUID()), "发言失败不能相识");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void foodInterestAnswersWithoutInventedConsumption(GameTestHelper helper) {
        var level = helper.getLevel();
        Resident a = resident(helper, 1, 1);
        Resident b = resident(helper, 2, 1);
        sameTown(a, b);
        fixedInterests(b, 1, true);
        PlazaGatherActivity activity = new PlazaGatherActivity();
        List<Resident> group = List.of(a, b);
        a.getMemoryState().addImpression("eat_favored", 1, 35, "minecraft:bread");
        helper.assertTrue(activity.talk(level, group), "甲先谈面包");
        helper.assertTrue(activity.talk(level, group), "乙只凭有效喜好也能回应");
        helper.assertTrue(Friendships.get(level).hasMet(a.getUUID(), b.getUUID()), "同好回应应推进相识");
        helper.assertTrue(b.getMemoryState().impressions().isEmpty(), "不得给回应者补造进餐印象");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void soloNeverBecomesRetroactiveReply(GameTestHelper h) {
        var l = h.getLevel();
        Resident a = resident(h, 1, 1), b = resident(h, 2, 1);
        sameTown(a, b);
        var group = List.of(a, b);
        var activity = new PlazaGatherActivity();
        a.getMemoryState().addImpression("starving", 1, 35, "");
        h.assertTrue(activity.talk(l, group), "只有甲有印象，只能独白");
        b.getMemoryState().addImpression("starving", 1, 35, "");
        h.assertTrue(activity.talk(l, group), "乙后来有相同经历，可以另开话题");
        h.assertTrue(!Friendships.get(l).hasMet(a.getUUID(), b.getUUID()),
                "独白不能因为后来才有共同话题而追认成双向回答");
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void reverseInitiativeNotSecondDayAndLongFriendship(GameTestHelper h) {
        var l = h.getLevel();
        Resident a = resident(h, 1, 1), b = resident(h, 2, 1);
        sameTown(a, b);
        Friendships f = Friendships.get(l);
        UUID x = a.getUUID(), y = b.getUUID();
        int mood = a.getStatus().mood();
        f.record(l, a, b, 10);
        int thoughts = a.getStatus().thoughts().size();
        h.assertTrue(!f.record(l, b, a, 10), "反向发起是证据，不增加相处日");
        h.assertTrue(f.days(x, y) == 1 && f.bond(y, x).bothInitiated(), "同日反向不能丢证据");
        h.assertTrue(!f.record(l, b, a, 9), "时间回拨不能补发奖励");
        h.assertTrue(thoughts > 0 && a.getStatus().thoughts().size() == thoughts
                && a.getStatus().mood() == mood, "初识有原因，重复不刷想法或心情");
        for (int day=11; day<=12; day++) f.record(l, a, b, day);
        h.assertTrue(!f.areFriends(x,y), "普通三日不足四点");
        f.record(l, a, b, 13);
        h.assertTrue(f.areFriends(x,y), "同日反向证据可用于以后结友");
        for(int day=14; day<150; day++) f.record(l, a, b, day);
        h.assertTrue(f.days(x,y) == 140 && f.bond(x,y).depth() == 140,
                "结友后持续积累，不维护第二套分数");
        h.assertTrue(f.bond(x,y).stage() == Friendships.Stage.CLOSE, "再久也不能自动进入最高档");
        h.assertTrue(f.bond(x,y).recentDays(149) == 7 && f.bond(x,y).recentDays(156) == 0
                && f.bond(x,y).reunionDue(156), "只衰减近期频次");
        Friendships reloaded = Friendships.load(f.save(new CompoundTag(), l.registryAccess()), l.registryAccess());
        h.assertTrue(reloaded.bond(y,x).equals(f.bond(x,y)), "双向快照读档一致");
        reloaded.record(l,b,a,156);
        h.assertTrue(a.getStatus().thoughts().getLast().key().endsWith("social_reunion")
                && !reloaded.bond(x,y).reunionDue(156), "有效久别重逢只结算一次");
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void sharedInterestDayCapAndJointSuccess(GameTestHelper h) {
        var l = h.getLevel();
        Resident a = resident(h, 1, 1), b = resident(h, 2, 1), c = resident(h, 1, 2);
        sameTown(a,b,c);
        Friendships f = Friendships.get(l);
        UUID x = a.getUUID(), y = b.getUUID();
        var spar = Friendships.JointActivity.SPARRING;
        h.assertTrue(!f.jointActivity(l,a,b,0,spar) && f.bond(x,y) == null,
                "活动本身不冒充初次真实接话");
        f.record(l,a,b,1,false);
        f.record(l,b,a,1,true);
        for(int i=0;i<20;i++) f.record(l,a,b,1,true);
        h.assertTrue(f.days(x,y)==1 && f.bond(x,y).depth()==1.5, "当日真同好只补一次半点");
        f.record(l,b,a,2,true);
        h.assertTrue(!f.areFriends(x,y), "不足三日");
        f.record(l,a,b,3,true);
        h.assertTrue(f.areFriends(x,y) && f.bond(x,y).depth()==4.5, "真同好三日成友");
        h.assertTrue(!f.jointActivity(l, a, c, 3, spar), "无关对象不入账");
        for(int i=4;i<=10;i++) {
            f.record(l,a,b,i,false);
            h.assertTrue(f.jointActivity(l,a,b,i,spar), "已参与的共同活动");
            h.assertTrue(!f.jointActivity(l,b,a,i,spar), "完成事件反向重放无效");
            f.record(l,b,a,i,true);
        }
        var bond = f.bond(x,y);
        h.assertTrue(bond.jointDays()==7 && bond.depth()==15 && bond.stage()==Friendships.Stage.CLOSE,
                "活动与聊天合计每日最多一点五，跨日形成亲密朋友");
        h.assertTrue(a.experiences().stream().map(e->e.key()).distinct().count()==a.experiences().size()
                && c.experiences().isEmpty(), "无重复事实、旁人无经历");
        Friendships loaded = Friendships.load(f.save(new CompoundTag(), l.registryAccess()),l.registryAccess());
        h.assertTrue(loaded.bond(x,y).equals(bond) && !loaded.jointActivity(l,a,b,10,spar),
                "活动去重与读档");
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void legacyFriendsAndOneSidedArePreserved(GameTestHelper h) {
        var l = h.getLevel();
        Resident a = resident(h, 1, 1), b = resident(h, 2, 1);
        sameTown(a,b);
        UUID x = a.getUUID(), y = b.getUUID();
        Friendships data = new Friendships();
        for(int i=0;i<10;i++) data.record(l,a,b,i,true);
        h.assertTrue(!data.areFriends(x,y), "单方主动再久也不算双方主动");
        h.assertTrue(data.record(l,b,a,9,false) && data.areFriends(x,y),
                "同日对方主动可完成缺少证据的关系");
        var old = new CompoundTag();
        var entries = new net.minecraft.nbt.ListTag();
        var entry = new CompoundTag();
        Friendships.Pair pair = Friendships.Pair.of(x,y);
        entry.putUUID("Low", pair.low()); entry.putUUID("High", pair.high());
        entry.putInt("Days",3); entry.putLong("FirstDay",5); entry.putLong("LastDay",30);
        entry.putBoolean("LowInitiated",true); entry.putBoolean("HighInitiated",true); entry.putBoolean("Friends",true);
        entries.add(entry); old.put("Bonds",entries);
        var restored = Friendships.load(old, l.registryAccess());
        h.assertTrue(restored.areFriends(x,y) && restored.bond(x,y).depth()==3
                && restored.bond(x,y).recentDays(30)==1 && restored.bond(x,y).jointDays()==0,
                "旧三日朋友仍是朋友，不猜以往共同经历");
        h.assertTrue(restored.record(l,a,b,31) && restored.days(x,y)==4, "旧档结友后继续累计");
        h.succeed();
    }
    @GameTest(template = TEMPLATE)
    public static void jointCreditHasNoOrderingBias(GameTestHelper h) {
        var l = h.getLevel();
        Resident a = resident(h, 1, 1), b = resident(h, 2, 1);
        sameTown(a,b);
        for(boolean activityFirst : new boolean[]{true,false}) {
            Friendships f = new Friendships();
            f.record(l,a,b,1,true);
            f.record(l,b,a,2,false);
            if (activityFirst) f.jointActivity(l,a,b,3,Friendships.JointActivity.TEACHING);
            f.record(l,a,b,3,false);
            if (!activityFirst) f.jointActivity(l,a,b,3,Friendships.JointActivity.TEACHING);
            var relation = f.bond(a.getUUID(), b.getUUID());
            h.assertTrue(relation.days()==3 && relation.friends() && relation.depth()==4,
                    "活动与对话顺序不改变达标结果 " + activityFirst);
        }
        h.succeed();
    }

    private static long habits(Resident r, String kind) {
        return r.experiences().stream().filter(e -> e.key().startsWith("social:habit:" + kind + ":")).count();
    }

    @GameTest(template = TEMPLATE)
    public static void conversationHabitsSplitPlaceAndTopicAfterReload(GameTestHelper h) {
        var l = h.getLevel();
        Resident a = resident(h, 1, 1), b = resident(h, 2, 1), bystander = resident(h, 1, 2);
        sameTown(a, b, bystander);
        var bread = new PreferenceView("bmfstown:food/item/minecraft/bread", "food", true, "base",
                Component.translatable("item.minecraft.bread"));
        var apple = new PreferenceView("bmfstown:food/item/minecraft/apple", "food", true, "base",
                Component.translatable("item.minecraft.apple"));
        UUID plaza = UUID.randomUUID(), tavern = UUID.randomUUID(), otherShop = UUID.randomUUID();
        var f = new Friendships();
        long time = l.getDayTime();
        try {
            for (int day = 1; day <= 3; day++) {
                l.setDayTime(day * 24000L + 6000);
                // 首次天气问答先耗用普通交往日；当天后来确实谈过的不同内容仍分别保留证据。
                f.recordReply(l, a, b, day, Friendships.Venue.PLAZA, null, null);
                for (int i = 0; i < 9; i++) {
                    f.recordReply(l, b, a, day, Friendships.Venue.PLAZA, plaza, day == 2 ? apple : bread);
                    f.recordReply(l, a, b, day, Friendships.Venue.TAVERN, day == 2 ? otherShop : tavern, bread);
                }
                h.assertTrue(f.bond(a.getUUID(), b.getUUID()).depth() == day * 1.5
                        && f.bond(a.getUUID(), b.getUUID()).jointDays() == 0, "说话不能另作共同活动重复计分");
                f = Friendships.load(f.save(new CompoundTag(), l.registryAccess()), l.registryAccess());
                f.recordReply(l, b, a, day, Friendships.Venue.PLAZA, plaza, day == 2 ? apple : bread);
                h.assertTrue(habits(a, "plaza") == (day == 3 ? 1 : 0) && habits(a, "tavern") == 0
                        && habits(a, "like") == 0, "回档、同日重复、不同店和不同话题不能混算成习惯");
            }
            l.setDayTime(24000L + 6000);
            f.recordReply(l, a, b, 1, Friendships.Venue.TAVERN, tavern, bread);
            h.assertTrue(habits(a, "like") + habits(a, "tavern") == 0, "时钟回退不认作新日");
            l.setDayTime(24000L * 4 + 6000);
            f.recordReply(l, a, b, 4, Friendships.Venue.TAVERN, tavern, bread);
            f.recordReply(l, b, a, 4, Friendships.Venue.PLAZA, plaza, bread);
            for (var r : List.of(a, b)) {
                h.assertTrue(habits(r, "like") == 1 && habits(r, "plaza") == 1 && habits(r,"tavern") == 1,
                        "同一爱好落双方各一次，两处地点分开");
                var memory = new MemoryState();
                memory.loadFrom(r.getMemoryState().save());
                var topic = memory.experiences().stream().filter(e -> e.key().startsWith("social:habit:like:"))
                        .findFirst().orElseThrow().evidence();
                h.assertTrue(topic.days() == 3 && topic.topicId().equals(bread.id())
                        && topic.topicName().equals(bread.name()) && topic.topicCategory().equals("food")
                        && topic.actor().equals(r.getUUID()) && topic.other().equals((r == a ? b : a).getUUID()),
                        "双方快照与可本地化原话题应随实体存读保留");
            }
            h.assertTrue(bystander.experiences().isEmpty(), "旁听者没有故事");
        } finally {
            l.setDayTime(time);
        }
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void conversationCandidatesStayBoundedAndReleaseSlots(GameTestHelper h) {
        var level = h.getLevel();
        Resident a = resident(h, 1, 1), b = resident(h, 2, 1);
        sameTown(a, b);
        var data = new Friendships();
        long time = level.getDayTime();
        try {
            for (int day = 1; day <= 40; day++) {
                level.setDayTime(day * 24000L + 6000);
                var interest = new PreferenceView("test:topic/" + day, "food", true, "base", Component.literal("X"));
                data.recordReply(level, a, b, day, Friendships.Venue.PLAZA, UUID.randomUUID(), interest);
            }
            var saved = data.save(new CompoundTag(), level.registryAccess());
            var candidates = saved.getList("Bonds", Tag.TAG_COMPOUND).getCompound(0)
                    .getList("Conversations", Tag.TAG_COMPOUND);
            h.assertTrue(candidates.size() == 8 && habits(a, "plaza") == 0 && habits(a, "like") == 0,
                    "四十个独立场所和话题只占广场的两个地点与六个具体话题槽，不混算");
            var venue = UUID.randomUUID();
            for (int i = 0; i < 10; i++) {
                var interest = new PreferenceView("test:other/" + i, "food", true, "base", Component.literal("Y"));
                for (int d = 1; d <= 3; d++) {
                    int day = 40 + i * 3 + d;
                    level.setDayTime(day * 24000L + 6000);
                    data.recordReply(level, a, b, day, Friendships.Venue.TAVERN, venue, interest);
                }
                data = Friendships.load(data.save(new CompoundTag(), level.registryAccess()), level.registryAccess());
            }
            h.assertTrue(habits(a, "tavern") == 1 && habits(b, "like") == 10 && habits(a, "plaza") == 0,
                    "酒馆独立候选；习惯落档后让出候选位，历史不删除");
        } finally {
            level.setDayTime(time);
        }
        h.succeed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 700, batch = "storyTalk")
    public static void repeatedRealRepliesRetainSpokenInterest(GameTestHelper h) {
        var level = h.getLevel();
        Resident a = resident(h, 1, 1), b = resident(h, 2, 1), c = resident(h, 1, 2);
        sameTown(a, b, c);
        fixedInterests(a, 0, true);
        fixedInterests(b, 1, true);
        var spot = a.blockPosition();
        var zone = new TownZone(UUID.randomUUID(), "Plaza", spot.offset(-2, -1, -2), spot.offset(2, 1, 2));
        for (int n = 0; n < 3; n++) {
            int day = n + 1;
            h.runAfterDelay(1 + n * 210L, () -> {
                long time = level.getDayTime();
                try {
                    level.setDayTime(day * 24000L + 6000);
                    var conversation = new LeisureConversation(Friendships.Venue.PLAZA);
                    var group = List.of(a, b, c);
                    h.assertTrue(conversation.talk(level, group, zone), "应实际开口");
                    h.assertTrue(habits(a, "like") == 0, "只开口不得记故事");
                    h.assertTrue(conversation.talk(level, group, zone), "同好应实际回应");
                    h.assertTrue(habits(a, "like") == (day == 3 ? 1 : 0) && habits(b, "plaza") == (day == 3 ? 1 : 0)
                            && c.experiences().isEmpty(), "只结算真正谈论面包的两位");
                } finally {
                    level.setDayTime(time);
                }
                if (day == 3) h.succeed();
            });
        }
    }

    @GameTest(template = TEMPLATE, batch = "storyTalk")
    public static void weatherReplyDoesNotSupplyStoryMaterial(GameTestHelper h) {
        var l = h.getLevel();
        Resident a = resident(h, 1, 1), b = resident(h, 2, 1);
        sameTown(a, b);
        a.getMemoryState().addImpression("weather_neutral", 1, 35, "");
        b.getMemoryState().addImpression("weather_neutral", 1, 35, "");
        // GameTest 模板的顶层屏障会遮天。参照既有气象夹具，移至露天再验证实际台词。
        a.moveTo(a.getX(), 150, a.getZ());
        b.moveTo(b.getX(), 150, b.getZ());
        var chat = new LeisureConversation(Friendships.Venue.PLAZA);
        var zone = new TownZone(UUID.randomUUID(), "Plaza", a.blockPosition(), b.blockPosition());
        float rain = l.getRainLevel(1);
        try {
            l.setRainLevel(0);
            h.assertTrue(chat.talk(l, List.of(a, b), zone) && chat.talk(l, List.of(a, b), zone), "晴天真实问答");
            var data = Friendships.get(l);
            var pairs = data.save(new CompoundTag(), l.registryAccess()).getList("Bonds", Tag.TAG_COMPOUND);
            var pair = Friendships.Pair.of(a.getUUID(), b.getUUID());
            h.assertTrue(data.days(a.getUUID(), b.getUUID()) == 1 && pairs.stream().map(t -> (CompoundTag)t)
                    .filter(t -> t.getUUID("Low").equals(pair.low()) && t.getUUID("High").equals(pair.high()))
                    .noneMatch(t -> t.contains("Conversations")), "天气有交往日，没有日常素材");
        } finally {
            a.discard();
            b.discard();
            l.setRainLevel(rain);
        }
        h.succeed();
    }

    @GameTest(template = TEMPLATE, batch = "storyTalk")
    public static void tavernPresenceAloneDoesNotCount(GameTestHelper h) throws ReflectiveOperationException {
        var level = h.getLevel();
        long time = level.getDayTime();
        Resident a = resident(h, 1, 1), b = resident(h, 2, 1);
        sameTown(a, b);
        var low = a.getUUID().compareTo(b.getUUID()) < 0 ? a : b;
        var high = low == a ? b : a;
        var spot = a.blockPosition();
        var town = new Town(a.getIdentity().townId(), "Tavern", "GameTest",
                level.dimension().location().toString(), spot.below(), spot.offset(1, 2, 0));
        town.addZone(TownWandMode.TAVERN, new TownZone(UUID.randomUUID(), "Tavern", spot, spot.offset(1, 1, 0)));
        var towns = TownSaveData.get(level);
        towns.add(town);
        try {
            level.setDayTime(6000);
            var current = LeisureGoal.class.getDeclaredField("current");
            var phase = TavernVisitActivity.class.getDeclaredField("phase");
            var attempted = TavernVisitActivity.class.getDeclaredField("songAttempted");
            var converse = TavernVisitActivity.class.getDeclaredMethod("converse", Resident.class,
                    net.minecraft.server.level.ServerLevel.class);
            for (var field : List.of(current, phase, attempted)) field.setAccessible(true);
            converse.setAccessible(true);
            // 构造已进馆的两个访问实例，不绕过本次发言、接话或关系结算。
            for (Resident r : List.of(a, b)) {
                var visit = new TavernVisitActivity();
                current.set(r.getLeisureGoal(), visit);
                phase.set(visit, phase.getType().getField("LINGER").get(null));
                attempted.setBoolean(visit, true);
                r.getNavigation().stop();
            }
            var host = low.getLeisureGoal().currentVisit();
            var data = Friendships.get(level);
            for (int i = 0; i < 3; i++) converse.invoke(host, low, level);
            h.assertTrue(!data.hasMet(a.getUUID(), b.getUUID()), "同店没有可接话题时不能算相识");
            fixedInterests(a, 0, true);
            fixedInterests(b, 1, true);
            high.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, net.minecraft.world.item.Items.BREAD.getDefaultInstance());
            converse.invoke(host, low, level);
            high.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, net.minecraft.world.item.ItemStack.EMPTY);
            converse.invoke(host, low, level);
            h.assertTrue(!data.hasMet(a.getUUID(), b.getUUID()), "手忙时不参与，恢复空闲后只有开场");
            converse.invoke(host, low, level);
            h.assertTrue(data.days(a.getUUID(), b.getUUID()) == 1, "同店真实回复后才计交往");
        } finally {
            towns.remove(town.id().toString(), null);
            level.setDayTime(time);
        }
        h.succeed();
    }
}
