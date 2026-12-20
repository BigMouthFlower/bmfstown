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
        helper.assertTrue(activity.talk(level, group, () -> 0), "真实共同印象开口");
        helper.assertTrue(!Friendships.get(level).hasMet(first.getUUID(), second.getUUID()),
                "仅开口尚不能相识");
        helper.assertTrue(activity.talk(level, group, () -> 0), "另一位当事人接话");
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
    public static void friendshipNeedsDaysAndPointsThenSurvives(GameTestHelper helper) {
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
            helper.assertTrue(!data.areFriends(a, b) && data.bond(a, b).depth() == 4.5, "三天均有同好仍不足六点");

            level.setDayTime(base + 24000L * 203 + 6000);
            long day = com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(level);
            data.record(level, second, first, day);
            helper.assertTrue(!data.areFriends(a, b) && data.bond(a, b).depth() == 5.5, "五点半不能提前结友");
            helper.assertTrue(data.record(level, first, second, day, true)
                    && data.areFriends(a, b) && data.bond(a, b).depth() == 6, "同日补足半点时才结友");
            helper.assertTrue(data.bond(a, b).bothInitiated(), "双方主动标记丢失");
            helper.assertTrue(data.friendCount(a) == 1 && data.friendCount(b) == 1, "朋友数不对");

            Friendships loaded = Friendships.load(
                    data.save(new CompoundTag(), level.registryAccess()), level.registryAccess());
            helper.assertTrue(loaded.areFriends(a, b) && loaded.days(a, b) == 4, "读档丢失朋友关系");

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
        helper.assertTrue(activity.talk(level, group, () -> 0), "真实共同印象开口");
        helper.assertTrue(!Friendships.get(level).hasMet(first.getUUID(), second.getUUID()),
                "仅开口尚不能相识");
        helper.assertTrue(com.bmf.bmfstown.social.DialogEngine.sayDirect(bystander,
                net.minecraft.network.chat.Component.literal("旁听者的独白")), "旁听者独白成功");
        Friendships data = Friendships.get(level);
        helper.assertTrue(!data.hasMet(first.getUUID(), bystander.getUUID()), "旁听者发言不能算交流");

        helper.assertTrue(activity.talk(level, group, () -> 0), "被选伙伴回应");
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
        helper.assertTrue(activity.talk(level, List.of(a, b), () -> 0), "甲应能向乙开口");
        c.getMemoryState().addImpression("eat_favored", 1, 35, "minecraft:bread");
        helper.assertTrue(!activity.talk(level, List.of(c, b), () -> 0), "离场中断拍不能补开新会话");
        helper.assertTrue(activity.talk(level, List.of(c, b), () -> 0), "甲离场后丙应能向乙开口");
        helper.assertTrue(!Friendships.get(level).hasMet(c.getUUID(), b.getUUID()), "丙开口前后都未收到回应");
        helper.assertTrue(activity.talk(level, List.of(a, b, c), () -> 0), "乙应能回应丙");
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
        helper.assertTrue(activity.talk(level, group, () -> 0), "甲应能谈起挨饿");
        b.getMemoryState().addImpression("sleepless", 1, 35, "");
        helper.assertTrue(activity.talk(level, group, () -> 0), "乙应能另起话题");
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
        helper.assertTrue(activity.talk(level, group, () -> 0), "甲先发言");
        helper.assertTrue(com.bmf.bmfstown.social.DialogEngine.sayDirect(b,
                net.minecraft.network.chat.Component.literal("占用气泡")), "预置发言成功");
        helper.assertTrue(!activity.talk(level, group, () -> 0), "嘴忙时回应必须失败");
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
        helper.assertTrue(activity.talk(level, group, () -> 0), "甲先谈面包");
        helper.assertTrue(activity.talk(level, group, () -> 0), "乙只凭有效喜好也能回应");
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
        h.assertTrue(activity.talk(l, group, () -> 0), "只有甲有印象，只能独白");
        b.getMemoryState().addImpression("starving", 1, 35, "");
        h.assertTrue(activity.talk(l, group, () -> 0), "乙后来有相同经历，可以另开话题");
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
        for (int day = 11; day <= 14; day++) f.record(l, a, b, day);
        h.assertTrue(!f.areFriends(x,y), "普通五日不足六点");
        f.record(l, a, b, 15, true);
        h.assertTrue(f.areFriends(x,y), "友情达标后有真实同好才结友");
        for (int day = 16; day < 150; day++) f.record(l, a, b, day);
        h.assertTrue(f.days(x,y) == 140 && f.bond(x,y).depth() == 140.5,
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
        h.assertTrue(!f.areFriends(x,y) && f.bond(x,y).depth()==4.5, "真同好三日不再成友");
        h.assertTrue(!f.jointActivity(l, a, c, 3, spar), "无关对象不入账");
        for(int i=4;i<=10;i++) {
            f.record(l,a,b,i,false);
            if (i == 10) {
                var before = f.bond(x, y);
                h.assertTrue(before.depth() == 14.5 && before.stage() == Friendships.Stage.FRIEND,
                        "已有共同活动但十四点半仍是普通朋友");
                f = Friendships.load(f.save(new CompoundTag(), l.registryAccess()), l.registryAccess());
                h.assertTrue(before.equals(f.bond(y, x)), "新档读回不能套用旧亲密门槛");
            }
            h.assertTrue(f.jointActivity(l,a,b,i,spar), "已参与的共同活动");
            if (i == 4) h.assertTrue(f.areFriends(x, y) && f.bond(x, y).depth() == 6, "活动补足六点也应结友");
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
        for (int i = 0; i < 3; i++) data.record(l, a, b, i, true);
        h.assertTrue(!data.areFriends(x, y) && data.bond(x, y).depth() == 4.5, "三日同好仍不足六点");
        data = Friendships.load(data.save(new CompoundTag(), l.registryAccess()), l.registryAccess());
        data.record(l, a, b, 3, true);
        var befriended = data.bond(x, y);
        h.assertTrue(befriended.friends() && !befriended.bothInitiated()
                && befriended.days() == 4 && befriended.depth() == 6, "同一方四次发起，同好双方真实对答足以成友");
        var saved = data.save(new CompoundTag(), l.registryAccess());
        data = Friendships.load(saved, l.registryAccess());
        h.assertTrue(data.bond(y, x).equals(befriended) && !data.record(l, a, b, 3, true),
                "单方发起结友后读档保留，重复不再加分");
        // 模拟旧门槛留下的已达标未结友关系；加载本身不能虚构一次交谈或公告。
        var pending = saved.getList("Bonds", Tag.TAG_COMPOUND).getCompound(0);
        pending.putBoolean("Friends", false);
        pending.remove("FriendDay");
        data = Friendships.load(saved, l.registryAccess());
        h.assertTrue(!data.areFriends(x, y) && data.record(l, a, b, 3, false)
                && data.bond(y, x).equals(befriended), "同日后续有效对话复核旧档，不重复给分或补发起方向");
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
    public static void coPresenceAndDailyRepliesShareOneFamiliarDayNotOneCredit(GameTestHelper h) {
        var level = h.getLevel();
        long previous = level.getDayTime();
        var faces = FamiliarFaces.get(level);
        var lookup = level.registryAccess();
        long day = Math.max(previous / 24000L, faces.save(new CompoundTag(), lookup).getLong("Day"));
        try {
            level.setDayTime(day * 24000L + 6000);
            var a = resident(h, 1, 1);
            var b = resident(h, 2, 1);
            neutralPair(a, b);
            var x = a.getUUID();
            var y = b.getUUID();
            var town = a.getIdentity().townId();
            var pair = Friendships.Pair.of(x, y);
            var data = Friendships.get(level);
            h.assertTrue(faces.remember(pair, town, day) && !data.hasMet(x, y), "有效共处不代替真实交谈");
            data.recordReply(level, a, b, day, Friendships.Venue.PLAZA, UUID.randomUUID(), null);
            data.recordReply(level, b, a, day, Friendships.Venue.CAMPFIRE, UUID.randomUUID(), null);
            h.assertTrue(faces.recentDays(pair, town, day) == 1 && data.days(x, y) == 1
                    && data.bond(x, y).depth() == 1 && data.evidence(x, y) == 0,
                    "先共处再换场所对答，熟悉不重复、友情独立记一分、不冒充同好");

            var c = resident(h, 1, 2);
            c.getIdentity().setTownId(town);
            var other = Friendships.Pair.of(x, c.getUUID());
            data.recordReply(level, a, c, day, Friendships.Venue.TAVERN, UUID.randomUUID(), null);
            h.assertTrue(!faces.remember(other, town, day) && faces.recentDays(other, town, day) == 1
                    && data.bond(x, c.getUUID()).depth() == 1, "陌生人先对答后共处，熟悉同日仍只记一次");
            var saved = FamiliarFaces.load(faces.save(new CompoundTag(), lookup), lookup);
            h.assertTrue(!saved.remember(pair, town, day) && !saved.remember(other, town, day),
                    "两种顺序重载后均去重");
        } finally {
            level.setDayTime(previous);
        }
        h.succeed();
    }

    @GameTest(template = TEMPLATE, batch = "sharedActionAccounting")
    public static void jointCreditAndFamiliarityStayIndependent(GameTestHelper h) {
        var level = h.getLevel();
        long saved = level.getDayTime();
        var faces = FamiliarFaces.get(level);
        long day = Math.max(com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(level),
                faces.save(new CompoundTag(), level.registryAccess()).getLong("Day"));
        try {
            level.setDayTime(day * 24000L + 6000L);
            var a = resident(h, 1, 1);
            var b = resident(h, 2, 1);
            sameTown(a, b);
            var f = Friendships.get(level);
            UUID x = a.getUUID(), y = b.getUUID(), town = a.getIdentity().townId();
            var pair = Friendships.Pair.of(x, y);
            h.assertTrue(!f.jointActivity(level, a, b, day, Friendships.JointActivity.TEACHING)
                            && !f.hasMet(x, y) && faces.recentDays(pair, town, day) == 1,
                    "A completed lesson is familiar, not an invented conversation or first friendship");
            f.recordReply(level, b, a, day, null, null, null);
            h.assertTrue(f.bond(x, y).depth() == 1 && faces.recentDays(pair, town, day) == 1,
                    "An already familiar pair can gain conversation credit");
            level.setDayTime((day + 1) * 24000L + 6000L);
            h.assertTrue(f.jointActivity(level, a, b, day + 1, Friendships.JointActivity.SPARRING)
                            && f.bond(x, y).depth() == 1.5 && f.days(x, y) == 1
                            && faces.recentDays(pair, town, day + 1) == 2,
                    "The bout gives today's familiarity and half a point, not a conversation day");
            f.jointActivity(level, b, a, day + 1, Friendships.JointActivity.TEACHING);
            FamiliarFaces.afterSharedAction(level, b, a);
            h.assertTrue(f.bond(x, y).depth() == 1.5 && faces.recentDays(pair, town, day + 1) == 2,
                    "Reversed work/teaching cannot double-count either daily ledger");
            f.recordReply(level, a, b, day + 1, null, null, null);
            h.assertTrue(f.bond(x, y).depth() == 2.5 && f.days(x,y) == 2
                            && faces.recentDays(pair, town, day + 1) == 2 && !f.areFriends(x, y),
                    "The friendship ledger still allows a full conversation point after the half-point");
            var outsider = resident(h, 1, 2);
            outsider.getIdentity().setTownId(UUID.randomUUID());
            FamiliarFaces.afterSharedAction(level, a, outsider);
            h.assertTrue(!faces.knowsSomeone(outsider.getUUID()), "Different towns do not acquire a shared trace");
        } finally {
            level.setDayTime(saved);
        }
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void pointsCannotReplaceConversationOrJointDays(GameTestHelper h) {
        var level = h.getLevel();
        Resident a = resident(h, 1, 1), b = resident(h, 2, 1), c = resident(h, 1, 2);
        sameTown(a, b, c);
        var ledger = new Friendships();
        var spar = Friendships.JointActivity.SPARRING;
        ledger.record(level, a, b, 1, true);
        ledger.record(level, b, a, 2, true);
        for (int d = 3; d <= 8; d++) ledger.jointActivity(level, a, b, d, spar);
        var pair = ledger.bond(a.getUUID(), b.getUUID());
        h.assertTrue(pair.depth() == 6 && pair.days() == 2 && pair.bothInitiated() && !pair.friends(),
                "活动累积六点不能代替第三个交谈日");
        ledger.record(level, a, b, 9);
        h.assertTrue(ledger.areFriends(a.getUUID(), b.getUUID()), "第三个交谈日补足后应结友");

        for (int d = 1; d <= 10; d++) ledger.record(level, a, c, d, true);
        ledger.record(level, c, a, 10);
        ledger.jointActivity(level, a, c, 10, spar);
        var other = ledger.bond(a.getUUID(), c.getUUID());
        h.assertTrue(other.depth() == 15 && other.jointDays() == 1 && other.stage() == Friendships.Stage.FRIEND,
                "满十五点、十日交谈但只共同活动一天不能成为亲密朋友");
        ledger.record(level, a, c, 11);
        h.assertTrue(ledger.bond(a.getUUID(), c.getUUID()).stage() == Friendships.Stage.FRIEND,
                "十一日尚未达到长期交谈条件");
        ledger.record(level, a, c, 12);
        h.assertTrue(ledger.bond(a.getUUID(), c.getUUID()).stage() == Friendships.Stage.CLOSE,
                "十二个交谈日可代替两日共同活动");
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void oldCloseStageSurvivesWithoutPromotingOtherBonds(GameTestHelper h) {
        var level = h.getLevel();
        Resident a = resident(h, 1, 1), b = resident(h, 2, 1);
        sameTown(a, b);
        UUID x = a.getUUID(), y = b.getUUID();
        var ledger = new Friendships();
        for (int d = 1; d <= 7; d++) ledger.record(level, a, b, d, d <= 6);
        ledger.record(level, b, a, 7);
        var old = ledger.save(new CompoundTag(), level.registryAccess());
        var row = old.getList("Bonds", Tag.TAG_COMPOUND).getCompound(0);
        row.remove("LegacyClose");
        row.remove("LastJointCreditDay");
        var regular = Friendships.load(old, level.registryAccess());
        h.assertTrue(regular.bond(x, y).stage() == Friendships.Stage.FRIEND,
                "旧档十点但缺共同活动与长期交流，不能凭空晋级");
        row.putInt("JointDays", 2);
        row.putLong("LastJointDay", 6);
        var oldClose = Friendships.load(old, level.registryAccess());
        var before = oldClose.bond(x, y);
        h.assertTrue(before.stage() == Friendships.Stage.CLOSE && before.depth() == 10,
                "旧档十点且满足活动条件，保持亲密朋友且不改分");
        var again = Friendships.load(oldClose.save(new CompoundTag(), level.registryAccess()), level.registryAccess());
        h.assertTrue(again.bond(y, x).equals(before), "旧档二次存读也不降级");
        int left = a.experiences().size(), right = b.experiences().size();
        again.record(level, b, a, 8);
        h.assertTrue(again.bond(x, y).stage() == Friendships.Stage.CLOSE
                && a.experiences().size() == left && b.experiences().size() == right,
                "读档后继续来往不重放亲密经历");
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
            f.record(l,a,b,3,false);
            f.record(l,a,b,4,false);
            if (activityFirst) f.jointActivity(l,a,b,5,Friendships.JointActivity.TEACHING);
            f.record(l,a,b,5,false);
            if (!activityFirst) f.jointActivity(l,a,b,5,Friendships.JointActivity.TEACHING);
            var relation = f.bond(a.getUUID(), b.getUUID());
            h.assertTrue(relation.days()==5 && relation.friends() && relation.depth()==6,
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
                    f.recordReply(l, a, b, day, Friendships.Venue.CAMPFIRE, plaza, null);
                }
                h.assertTrue(f.bond(a.getUUID(), b.getUUID()).depth() == day * 1.5
                        && f.bond(a.getUUID(), b.getUUID()).jointDays() == 0, "说话不能另作共同活动重复计分");
                f = Friendships.load(f.save(new CompoundTag(), l.registryAccess()), l.registryAccess());
                f.recordReply(l, b, a, day, Friendships.Venue.PLAZA, plaza, day == 2 ? apple : bread);
                h.assertTrue(habits(a, "plaza") == (day == 3 ? 1 : 0) && habits(a, "tavern") == 0
                        && habits(a, "campfire") == (day == 3 ? 1 : 0)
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

    @GameTest(template = TEMPLATE, timeoutTicks = 5000, batch = "storyTalk")
    public static void repeatedRealRepliesRetainSpokenInterest(GameTestHelper h) {
        var level = h.getLevel();
        Resident a = resident(h, 1, 1), b = resident(h, 2, 1), c = resident(h, 1, 2);
        sameTown(a, b, c);
        fixedInterests(a, 0, true);
        fixedInterests(b, 1, true);
        var spot = a.blockPosition();
        var zone = new TownZone(UUID.randomUUID(), "Plaza", spot.offset(-2, -1, -2), spot.offset(2, 1, 2));
        List<Resident> group = List.of(a, b, c);
        h.runAfterDelay(211, () -> {
            var nextVisit = new LeisureConversation(Friendships.Venue.PLAZA);
            h.assertTrue(!nextVisit.talkAt(level, group, zone.id(), () -> 0),
                    "已过个人嘴忙也不能立即向同伴重说同一爱好");
        });
        for (int n = 0; n < 3; n++) {
            int day = n + 1;
            // 游戏日区分习惯样本；真实运行时间仍须跨过120秒话题/原句窗口。
            h.runAfterDelay(1 + n * 2401L, () -> {
                long time = level.getDayTime();
                try {
                    level.setDayTime(day * 24000L + 6000);
                    var conversation = new LeisureConversation(Friendships.Venue.PLAZA);
                    h.assertTrue(conversation.talkAt(level, group, zone.id(), () -> 0), "应实际开口");
                    h.assertTrue(habits(a, "like") == 0, "只开口不得记故事");
                    h.assertTrue(conversation.talkAt(level, group, zone.id(), () -> 0), "同好应实际回应");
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
            h.assertTrue(chat.talkAt(l, List.of(a, b), zone.id(), () -> 0) && chat.talkAt(l, List.of(a, b), zone.id(), () -> 0), "晴天真实问答");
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
            for (var field : List.of(current, phase, attempted)) field.setAccessible(true);
            // 构造已进馆的两个访问实例，不绕过本次发言、接话或关系结算。
            for (Resident r : List.of(a, b)) {
                var visit = new TavernVisitActivity();
                current.set(r.getLeisureGoal(), visit);
                phase.set(visit, phase.getType().getField("LINGER").get(null));
                attempted.setBoolean(visit, true);
                r.getNavigation().stop();
            }
            var host = (TavernVisitActivity) low.getLeisureGoal().currentVisit();
            var data = Friendships.get(level);
            for (int i = 0; i < 3; i++) host.converse(low, level, () -> 0);
            h.assertTrue(!data.hasMet(a.getUUID(), b.getUUID()), "同店没有可接话题时不能算相识");
            fixedInterests(a, 0, true);
            fixedInterests(b, 1, true);
            high.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, net.minecraft.world.item.Items.BREAD.getDefaultInstance());
            host.converse(low, level, () -> 0);
            high.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, net.minecraft.world.item.ItemStack.EMPTY);
            host.converse(low, level, () -> 0);
            h.assertTrue(!data.hasMet(a.getUUID(), b.getUUID()), "手忙时不参与，恢复空闲后只有开场");
            host.converse(low, level, () -> 0);
            h.assertTrue(data.days(a.getUUID(), b.getUUID()) == 1, "同店真实回复后才计交往");
        } finally {
            towns.remove(town.id().toString(), null);
            level.setDayTime(time);
        }
        h.succeed();
    }

    private static final String OUTING_ROOM = "fireworkstests.room13x6x11";

    private static Town outingTown(GameTestHelper h, Resident... residents) {
        sameTown(residents);
        for (int x = 1; x <= 11; x++) {
            for (int z = 1; z <= 8; z++) {
                h.setBlock(new BlockPos(x, 0, z), net.minecraft.world.level.block.Blocks.STONE);
                for (int y = 1; y <= 3; y++) h.setBlock(new BlockPos(x, y, z), net.minecraft.world.level.block.Blocks.AIR);
            }
        }
        var level = h.getLevel();
        var town = new Town(residents[0].getIdentity().townId(), "Outing", "GameTest",
                level.dimension().location().toString(), h.absolutePos(new BlockPos(1, 0, 1)),
                h.absolutePos(new BlockPos(11, 3, 8)));
        TownSaveData.get(level).add(town);
        for (Resident resident : residents) {
            resident.setNoAi(false);
            // 同 tick 新生成的实体还未做落地检测；石质平地上初始化正常寻路条件。
            resident.setOnGround(true);
        }
        return town;
    }

    @GameTest(template = OUTING_ROOM)
    public static void campfireExchangeNeedsTwoRealSeats(GameTestHelper h) {
        campfireRound(h, "seated");
    }

    @GameTest(template = OUTING_ROOM)
    public static void campfireLosesReplyWhenFireGoesOut(GameTestHelper h) {
        campfireRound(h, "out");
    }

    @GameTest(template = OUTING_ROOM)
    public static void campfireLosesReplyOnDismount(GameTestHelper h) {
        campfireRound(h, "left");
    }

    @GameTest(template = OUTING_ROOM)
    public static void separateCampfiresDoNotExchange(GameTestHelper h) {
        campfireRound(h, "separate");
    }

    @GameTest(template = OUTING_ROOM)
    public static void optionalCampfireJoinUsesActualSeatAndOrdinaryArrival(GameTestHelper h) {
        var level = h.getLevel();
        long time = level.getDayTime();
        Resident host = resident(h, 4, 4), newcomer = resident(h, 8, 4);
        var town = outingTown(h, host, newcomer);
        var fire = new BlockPos(5, 1, 4);
        try {
            level.setDayTime(6000);
            h.setBlock(fire, net.minecraft.world.level.block.Blocks.CAMPFIRE);
            h.assertTrue(CampfireRestActivity.joinNearby(newcomer, level, () -> {
                throw new AssertionError("Empty fires are not an additional solo lottery.");
            }) == null, "Without anyone actually sitting there is no join candidate");
            var original = sitAtFixtureFire(h, host);
            var beforeHost = host.getVehicle();
            h.assertTrue(CampfireRestActivity.joinChance(0) == .10 && CampfireRestActivity.joinChance(50) == .25
                    && CampfireRestActivity.joinChance(100) == .40, "Every temperament can decline and still has a chance");
            h.assertTrue(CampfireRestActivity.joinNearby(newcomer, level, () -> .99) == null, "Optional choice");
            var calls = new java.util.concurrent.atomic.AtomicInteger();
            var choice = CampfireRestActivity.joinNearby(newcomer, level, () -> {
                calls.incrementAndGet();
                return 0;
            });
            h.assertTrue(choice != null && calls.get() == 1 && choice.canStart(newcomer, level)
                    && choice.start(newcomer, level) && !choice.seatSpot().equals(original.seatSpot()),
                    "One roll, one real same-fire anchor, separate expected reachable safe seats");
            var goal = newcomer.getLeisureGoal();
            goal.arriveTogether(choice);
            long day = com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(level);
            h.assertTrue(!newcomer.getStatus().visitedCampfire(day, h.absolutePos(fire)) && host.getVehicle() == beforeHost,
                    "A route grants no reward or change to the original occupant");
            newcomer.moveTo(choice.seatSpot().getBottomCenter());
            goal.tick();
            h.assertTrue(choice.stillSeated(newcomer, level, h.absolutePos(fire))
                    && newcomer.getStatus().visitedCampfire(day, h.absolutePos(fire))
                    && host.getVehicle() == beforeHost && newcomer.getVehicle() != beforeHost,
                    "Original actual arrival and separate SeatEntity decide award and concurrency");
        } finally {
            host.getLeisureGoal().stop();
            newcomer.getLeisureGoal().stop();
            TownSaveData.get(level).remove(town.id().toString(), null);
            level.setDayTime(time);
        }
        h.succeed();
    }

    @GameTest(template = OUTING_ROOM)
    public static void optionalCampfireJoinEndsIfCompanionActuallyLeaves(GameTestHelper h) {
        var level = h.getLevel();
        long time = level.getDayTime();
        Resident host = resident(h, 4, 4), newcomer = resident(h, 8, 4);
        var town = outingTown(h, host, newcomer);
        var fire = new BlockPos(5, 1, 4);
        try {
            level.setDayTime(6000);
            h.setBlock(fire, net.minecraft.world.level.block.Blocks.CAMPFIRE);
            sitAtFixtureFire(h, host);
            var choice = CampfireRestActivity.joinNearby(newcomer, level, () -> 0);
            h.assertTrue(choice != null && choice.canStart(newcomer, level) && choice.start(newcomer, level),
                    "Valid original anchor");
            newcomer.getLeisureGoal().arriveTogether(choice);
            host.getLeisureGoal().stop(); // original sitter actually leaves rather than being held in place
            newcomer.getLeisureGoal().tick();
            h.assertTrue(!newcomer.isPassenger() && !newcomer.getLeisureGoal().hasCurrent()
                    && !newcomer.getStatus().visitedCampfire(
                        com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(level), h.absolutePos(fire)),
                    "A departed companion cancels optional travel without awarding anything");
        } finally {
            host.getLeisureGoal().stop();
            newcomer.getLeisureGoal().stop();
            TownSaveData.get(level).remove(town.id().toString(), null);
            level.setDayTime(time);
        }
        h.succeed();
    }

    @GameTest(template = OUTING_ROOM)
    public static void tavernOffersReachableFacingChairWithoutForcingIt(GameTestHelper h) {
        var level = h.getLevel();
        long time = level.getDayTime();
        Resident friend = resident(h, 5, 4), visitor = resident(h, 8, 5);
        var town = outingTown(h, friend, visitor);
        var zone = new TownZone(UUID.randomUUID(), "Tavern chairs", h.absolutePos(new BlockPos(1, 1, 2)),
                h.absolutePos(new BlockPos(10, 3, 7)));
        town.addZone(TownWandMode.TAVERN, zone);
        var stool = new BlockPos(5, 1, 4);
        var turned = new BlockPos(2, 1, 4);
        var facing = new BlockPos(8, 1, 4);
        var stair = net.minecraft.world.level.block.Blocks.OAK_STAIRS.defaultBlockState();
        var east = stair.setValue(net.minecraft.world.level.block.StairBlock.FACING, net.minecraft.core.Direction.EAST);
        var west = stair.setValue(net.minecraft.world.level.block.StairBlock.FACING, net.minecraft.core.Direction.WEST);
        var target = h.absolutePos(new BlockPos(5, 1, 4));
        try {
            level.setDayTime(6000);
            h.setBlock(stool, west); // back to the west: passenger can see east
            var sittingVisit = new TavernVisitActivity();
            friend.getLeisureGoal().arriveTogether(sittingVisit);
            friend.moveTo(h.absolutePos(stool).getBottomCenter());
            h.assertTrue(sittingVisit.start(friend, level) && sittingVisit.tick(friend, level)
                    && friend.getVehicle() instanceof com.bmf.bmfstown.entity.SeatEntity,
                    "Companion really occupies a tavern seat in the original arrival path");
            h.setBlock(turned, east); // both passengers would point away from each other
            h.setBlock(facing, east); // east side chair faces west toward companion
            var bad = h.absolutePos(turned);
            var good = h.absolutePos(facing);
            visitor.moveTo(h.absolutePos(new BlockPos(8, 1, 6)).getBottomCenter());
            h.assertTrue(com.bmf.bmfstown.entity.SeatEntity.usableFurniture(visitor, bad)
                    && com.bmf.bmfstown.entity.SeatEntity.usableFurniture(visitor, good), "Both empty chairs are legally sittable");
            h.assertTrue(!com.bmf.bmfstown.entity.SeatEntity.mayFaceFromFurniture(visitor, bad, target, friend, 6, 1.25)
                    && com.bmf.bmfstown.entity.SeatEntity.mayFaceFromFurniture(visitor, good, target, friend, 6, 1.25),
                    "Only the compatible two-way angle fits the actual chairs");
            // Both seeds draw old random seat index zero; only 4097 takes the preference branch.
            long favorable = 4097, fallback = 4096;
            var before = visitor.getNavigation().getPath();
            var targetBefore = visitor.getNavigation().getTargetPos();
            h.assertTrue(good.equals(TavernVisitActivity.pickSeat(level, zone, visitor, target,
                            net.minecraft.util.RandomSource.create(favorable))),
                    "Prefer the actual reachable chair instead of the fallback behind the existing customer");
            h.assertTrue(visitor.getNavigation().getPath() == before
                    && java.util.Objects.equals(visitor.getNavigation().getTargetPos(), targetBefore),
                    "Probing doesn't commandeer even the original navigator's target");
            h.assertTrue(bad.equals(TavernVisitActivity.pickSeat(level, zone, visitor, target,
                            net.minecraft.util.RandomSource.create(fallback))),
                    "Keep the original seat lottery when the preference is not selected");
            for (int y = 1; y <= 3; y++)
                h.setBlock(7, y, 4, net.minecraft.world.level.block.Blocks.STONE);
            h.assertTrue(bad.equals(TavernVisitActivity.pickSeat(level, zone, visitor, target,
                            net.minecraft.util.RandomSource.create(favorable))),
                    "Do not grant preference through a wall");
            for (int y = 1; y <= 3; y++)
                h.setBlock(7, y, 4, net.minecraft.world.level.block.Blocks.AIR);
            // A separate enclosure blocks only the arrival's path, not the chairs' mutual view.
            visitor.moveTo(h.absolutePos(new BlockPos(9, 1, 7)).getBottomCenter());
            for (int x = 8; x <= 10; x++) for (int z = 6; z <= 8; z++) {
                if (x == 9 && z == 7) continue;
                for (int y = 1; y <= 3; y++)
                    h.setBlock(x, y, z, net.minecraft.world.level.block.Blocks.STONE);
            }
            h.assertTrue(com.bmf.bmfstown.entity.SeatEntity.mayFaceFromFurniture(visitor, good, target, friend, 6, 1.25)
                    && bad.equals(TavernVisitActivity.pickSeat(level, zone, visitor, target,
                    net.minecraft.util.RandomSource.create(favorable))), "Facing alone cannot promote an unreachable chair");
        } finally {
            friend.getLeisureGoal().stop();
            visitor.getLeisureGoal().stop();
            TownSaveData.get(level).remove(town.id().toString(), null);
            level.setDayTime(time);
        }
        h.succeed();
    }

    @GameTest(template = OUTING_ROOM)
    public static void lowerUuidArrivalCannotStealCampfireReply(GameTestHelper h) {
        var level = h.getLevel();
        long time = level.getDayTime();
        var people = new java.util.ArrayList<>(List.of(resident(h, 4, 4), resident(h, 6, 4), resident(h, 5, 6)));
        people.sort(java.util.Comparator.comparing(Resident::getUUID));
        Resident newcomer = people.get(0), host = people.get(1), listener = people.get(2);
        var town = outingTown(h, newcomer, host, listener);
        try {
            level.setDayTime(6000);
            h.setBlock(5, 1, 4, net.minecraft.world.level.block.Blocks.CAMPFIRE);
            host.moveTo(h.absolutePos(new BlockPos(4, 1, 4)).getBottomCenter());
            listener.moveTo(h.absolutePos(new BlockPos(6, 1, 4)).getBottomCenter());
            newcomer.moveTo(h.absolutePos(new BlockPos(5, 1, 6)).getBottomCenter());
            var original = sitAtFixtureFire(h, host);
            sitAtFixtureFire(h, listener);
            var bonds = Friendships.get(level);
            h.assertTrue(original.converse(host, level, () -> 0) && !bonds.hasMet(host.getUUID(), listener.getUUID()),
                    "An ordinary opening is not a completed exchange");
            var rival = sitAtFixtureFire(h, newcomer);
            h.assertTrue(!rival.converse(newcomer, level, () -> 0), "Lower UUID cannot open over the current turn");
            h.assertTrue(original.converse(host, level, () -> 0)
                    && bonds.hasMet(host.getUUID(), listener.getUUID())
                    && !bonds.hasMet(host.getUUID(), newcomer.getUUID())
                    && !bonds.hasMet(listener.getUUID(), newcomer.getUUID()),
                    "Original physical pair can finish; new arrival was not a participant");
        } finally {
            for (Resident r : people) r.getLeisureGoal().stop();
            TownSaveData.get(level).remove(town.id().toString(), null);
            level.setDayTime(time);
        }
        h.succeed();
    }

    private static CampfireRestActivity sitAtFixtureFire(GameTestHelper h, Resident r) {
        var level = h.getLevel();
        r.getMemoryState().addImpression("starving", 1, 35, "");
        var goal = r.getLeisureGoal();
        h.assertTrue(goal.requestSocialTest(LeisureGoal.SocialTest.CAMPFIRE, level) == LeisureGoal.TestResult.QUEUED
                && goal.canUse(), "Existing fire path is available");
        var activity = (CampfireRestActivity) goal.currentVisit();
        r.moveTo(activity.seatSpot().getBottomCenter());
        h.assertTrue(activity.takeSeat(r, level, 600, 1200), "Actual distinct SeatEntity");
        return activity;
    }

    @GameTest(template = OUTING_ROOM)
    public static void returningPlazaResidentDoesNotBlockArrivedHosts(GameTestHelper h) {
        var level = h.getLevel();
        long time = level.getDayTime();
        Resident a = resident(h, 4, 4), b = resident(h, 6, 4), c = resident(h, 6, 6);
        var people = new java.util.ArrayList<>(List.of(a, b, c));
        people.sort(java.util.Comparator.comparing(Resident::getUUID));
        var town = outingTown(h, a, b, c);
        var zone = new TownZone(UUID.randomUUID(), "Plaza", h.absolutePos(new BlockPos(2, 1, 2)),
                h.absolutePos(new BlockPos(10, 1, 7)));
        town.addZone(TownWandMode.PLAZA, zone);
        try {
            level.setDayTime(6000);
            for (Resident r : people) {
                var goal = r.getLeisureGoal();
                h.assertTrue(goal.requestSocialTest(LeisureGoal.SocialTest.PLAZA, level) == LeisureGoal.TestResult.QUEUED
                        && goal.canUse(), "Gathering uses actual plaza slots");
                var activity = (PlazaGatherActivity) goal.currentVisit();
                r.moveTo(activity.gatheringSpot().getBottomCenter());
                goal.tick();
                h.assertTrue(goal.gatheringIn(zone), "Actual arrival before becoming a host");
            }
            Resident returning = people.get(0), candidate = people.get(1);
            var visit = (PlazaGatherActivity) candidate.getLeisureGoal().currentVisit();
            h.assertTrue(visit.conversationParticipants(candidate, level).contains(returning), "Present host before displacement");
            var formerSpot = ((PlazaGatherActivity) returning.getLeisureGoal().currentVisit()).gatheringSpot();
            BlockPos far = formerSpot.getX() > (zone.min().getX() + zone.max().getX()) / 2
                    ? zone.min() : zone.max();
            returning.moveTo(far.getBottomCenter());
            h.assertTrue(PlazaGatherActivity.containsResident(zone, returning)
                    && returning.getLeisureGoal().gatheringIn(zone), "Still same plaza and current activity");
            var group = visit.conversationParticipants(candidate, level);
            h.assertTrue(group.size() == 2 && !group.contains(returning) && group.contains(candidate),
                    "The returning resident no longer blocks the two real attendees");
            var beat = new PlaceConversationHosts.Beat();
            h.assertTrue(beat.claim(200, zone.id()) && !beat.claim(200, zone.id())
                    && beat.claim(200, UUID.randomUUID()) && beat.claim(201, zone.id()),
                    "No duplicate phase within a venue; separate venues remain independent");
        } finally {
            for (Resident r : people) r.getLeisureGoal().stop();
            TownSaveData.get(level).remove(town.id().toString(), null);
            level.setDayTime(time);
        }
        h.succeed();
    }

    private static void campfireRound(GameTestHelper h, String mode) {
        var level = h.getLevel();
        long time = level.getDayTime();
        Resident a = resident(h, 4, 4), b = resident(h, mode.equals("separate") ? 8 : 6, 4);
        var town = outingTown(h, a, b);
        try {
            level.setDayTime(6000);
            var fire = new BlockPos(5, 1, 4);
            h.setBlock(fire, net.minecraft.world.level.block.Blocks.CAMPFIRE);
            if (mode.equals("separate")) h.setBlock(fire.east(2), net.minecraft.world.level.block.Blocks.CAMPFIRE);
            for (var r : List.of(a,b)) {
                var goal = r.getLeisureGoal();
                r.getMemoryState().addImpression("starving", 1, 35, "");
                h.assertTrue(goal.requestSocialTest(LeisureGoal.SocialTest.CAMPFIRE, level) == LeisureGoal.TestResult.QUEUED
                        && goal.canUse(), "围火预检与启动");
                var activity = (CampfireRestActivity) goal.currentVisit();
                r.moveTo(activity.seatSpot().getBottomCenter());
                h.assertTrue(!activity.converse(r, level, () -> 0), "站在座位旁不算落座");
                h.assertTrue(activity.takeSeat(r, level, 600, 1200), "应实际骑乘座位实体");
            }
            Resident host = a.getUUID().compareTo(b.getUUID()) < 0 ? a : b;
            Resident guest = host == a ? b : a;
            var chat = (CampfireRestActivity)host.getLeisureGoal().currentVisit();
            var other = (CampfireRestActivity)guest.getLeisureGoal().currentVisit();
            h.assertTrue(!other.converse(guest, level, () -> 0), "同场不能由两人分别主持");
            boolean open = chat.converse(host, level, () -> 0);
            h.assertTrue(open != mode.equals("separate"), "只有同一处营火且都已落座才可开场");
            var data = Friendships.get(level);
            h.assertTrue(!data.hasMet(a.getUUID(), b.getUUID()), "只开口不记关系");
            if (mode.equals("out")) h.setBlock(fire, net.minecraft.world.level.block.Blocks.AIR);
            if (mode.equals("left")) guest.stopRiding();
            boolean valid = mode.equals("seated");
            h.assertTrue(chat.converse(host, level, () -> 0) == valid && data.hasMet(a.getUUID(), b.getUUID()) == valid,
                    "只有仍在同一堆燃烧营火旁的回应才记关系");
        } finally {
            a.getLeisureGoal().stop();
            b.getLeisureGoal().stop();
            TownSaveData.get(level).remove(town.id().toString(), null);
            level.setDayTime(time);
        }
        h.succeed();
    }

    private static void befriend(net.minecraft.server.level.ServerLevel l, Resident a, Resident b) {
        var data = Friendships.get(l);
        data.record(l, b, a, 0, true);
        data.record(l, a, b, 1, true);
        data.record(l, b, a, 2, true);
        data.record(l, a, b, 3, true);
    }

    @GameTest(template = OUTING_ROOM)
    public static void pairReservationIsExclusiveAndInterrupted(GameTestHelper h) {
        var level = h.getLevel();
        long time = level.getDayTime();
        Resident a = resident(h, 1, 4), b = resident(h, 8, 4), c = resident(h, 7, 4);
        var town = outingTown(h, a, b, c);
        try {
            level.setDayTime(3 * 24000L + 6000);
            h.assertTrue(!FriendOuting.reserve(a, b, level), "同镇不代表朋友");
            befriend(level, a, b);
            befriend(level, c, b);
            var data = Friendships.get(level);
            var before = data.bond(a.getUUID(), b.getUUID());
            h.assertTrue(!FriendOuting.faceToFace(a, b), "远处不能邀请");
            h.assertTrue(FriendOuting.reserve(a, b, level) && !FriendOuting.reserve(b, a, level)
                    && !FriendOuting.reserve(c, b, level), "双向、第三人抢同一对象均应失败");
            var left = a.getLeisureGoal();
            var right = b.getLeisureGoal();
            h.assertTrue(right.hasQueuedLeisure() && right.canUse() && left.currentVisit() == right.currentVisit(),
                    "同一轮共享两侧行动");
            var route = new OutingDestination(OutingDestination.Kind.WALK, null, b.blockPosition(), b.blockPosition());
            h.assertTrue(FriendOuting.shouldWait(b, a, route) && !FriendOuting.shouldWait(a, b, route), "先行者等待");
            left.tick();
            b.hurtTime = 4;
            left.tick();
            right.tick();
            h.assertTrue(!left.hasCurrent() && !right.hasCurrent() && !right.hasQueuedLeisure(), "受伤后两边释放");
            b.hurtTime = 0;
            h.assertTrue(!FriendOuting.reserve(a, b, level), "中止后不立刻重复邀请");
            h.assertTrue(before.equals(data.bond(a.getUUID(), b.getUUID())), "预约、找人、等待不能改变关系");
        } finally {
            for (var r : List.of(a,b,c)) r.getLeisureGoal().stop();
            TownSaveData.get(level).remove(town.id().toString(), null);
            level.setDayTime(time);
        }
        h.succeed();
    }

    @GameTest(template = OUTING_ROOM)
    public static void pairOnlyHandsOffAfterBothArrive(GameTestHelper h) {
        var level = h.getLevel();
        long time = level.getDayTime();
        Resident a = resident(h, 1, 4), b = resident(h, 2, 4);
        var town = outingTown(h, a, b);
        try {
            level.setDayTime(3 * 24000L + 6000);
            befriend(level, a, b);
            var fire = new BlockPos(9, 1, 4);
            h.setBlock(fire, net.minecraft.world.level.block.Blocks.CAMPFIRE);
            var route = OutingDestination.plan(level, a, b, OutingDestination.Kind.CAMPFIRE);
            h.assertTrue(route != null, "同一营火应有共同去处");
            a.moveTo(route.spot().getBottomCenter());
            h.assertTrue(!route.arrive(level, a, b), "只到一人不能接管活动");
            b.moveTo(route.spot().getBottomCenter());
            h.assertTrue(route.arrive(level, a, b), "到齐后应各自接管围火");
            var first = (CampfireRestActivity)a.getLeisureGoal().currentVisit();
            var second = (CampfireRestActivity)b.getLeisureGoal().currentVisit();
            h.assertTrue(!first.seatSpot().equals(second.seatSpot()), "双边预检不得选同座");
            h.assertTrue(!a.isPassenger() && !b.isPassenger() && a.getStatus().mood() == b.getStatus().mood(),
                    "交接不等于落座");
            for (var r : List.of(a,b)) {
                var activity = (CampfireRestActivity)r.getLeisureGoal().currentVisit();
                r.moveTo(activity.seatSpot().getBottomCenter());
                r.getLeisureGoal().tick();
                h.assertTrue(r.isPassenger() && r.getStatus().visitedCampfire(3, h.absolutePos(fire)), "各自落座才记围火");
            }
            h.assertTrue(Friendships.get(level).bond(a.getUUID(), b.getUUID()).jointDays() == 0,
                    "结伴和围火本身不另加共同活动");
        } finally {
            a.getLeisureGoal().stop();
            b.getLeisureGoal().stop();
            TownSaveData.get(level).remove(town.id().toString(), null);
            level.setDayTime(time);
        }
        h.succeed();
    }

    private static void neutralPair(Resident a, Resident b) {
        sameTown(a, b);
        for (var axis : PersonalityAxis.values()) {
            a.getStatus().setAxis(axis, 50);
            b.getStatus().setAxis(axis, 50);
        }
    }

    @GameTest(template = TEMPLATE)
    public static void repeatedSmallTalkCannotBypassEvidenceGate(GameTestHelper h) {
        var l = h.getLevel();
        var a = resident(h, 1, 1);
        var b = resident(h, 2, 1);
        neutralPair(a, b);
        var data = new Friendships();
        UUID x = a.getUUID(), y = b.getUUID();
        for (int day = 1; day <= 365; day++) data.record(l, day % 2 == 0 ? a : b, day % 2 == 0 ? b : a, day);
        h.assertTrue(!data.areFriends(x, y) && data.evidence(x, y) == 0 && data.days(x, y) == 365,
                "一年轮流寒暄不凭空变成朋友");
        data = Friendships.load(data.save(new CompoundTag(), l.registryAccess()), l.registryAccess());
        data.record(l, a, b, 365, true);
        h.assertTrue(data.bond(x, y).stage() == Friendships.Stage.FRIEND && data.evidence(y, x) == 1,
                "同日谈到确切同好可以结友，但不直升亲密");
        data.jointActivity(l, a, b, 365, Friendships.JointActivity.SPARRING);
        data = Friendships.load(data.save(new CompoundTag(), l.registryAccess()), l.registryAccess());
        h.assertTrue(data.bond(y, x).stage() == Friendships.Stage.FRIEND, "同日活动和重载均不跨档");
        data.record(l, b, a, 366);
        h.assertTrue(data.bond(y, x).stage() == Friendships.Stage.CLOSE, "后来真实来往可满足亲密");
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void appreciationChecksBothParticipantsRegardlessOfInitiative(GameTestHelper h) {
        var l = h.getLevel();
        var a = resident(h, 1, 1);
        var b = resident(h, 2, 1);
        neutralPair(a, b);
        var data = new Friendships();
        UUID x = a.getUUID(), y = b.getUUID();
        b.getStatus().setAxis(PersonalityAxis.HOPE, 85);
        int direction = x.compareTo(y) < 0 ? 2 : 4;
        data.record(l, b, a, 1);
        h.assertTrue(data.evidence(x, y) == direction, "真实回应者也能欣赏发起者，方向按人物身份而非开口顺序");
        for (int day = 2; day <= 8; day++) data.record(l, b, a, day);
        h.assertTrue(data.evidence(x, y) == direction && !data.areFriends(x, y), "单向欣赏不足成友");
        data = Friendships.load(data.save(new CompoundTag(), l.registryAccess()), l.registryAccess());
        a.getStatus().setAxis(PersonalityAxis.WARLIKE, 85);
        h.assertTrue(data.evidence(y, x) == direction, "画像变化不是交往行为");
        data.record(l, b, a, 9);
        h.assertTrue(data.evidence(x, y) == 6 && data.areFriends(x, y) && !data.bond(x, y).bothInitiated()
                && data.bond(x, y).depth() == 9, "双方确实互相欣赏，不要求轮流开口，不因欣赏额外加分");
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void meaningfulHistoryIsNotMereJointDays(GameTestHelper h) {
        var l = h.getLevel();
        var a = resident(h, 1, 1);
        var b = resident(h, 2, 1);
        neutralPair(a, b);
        var data = new Friendships();
        UUID x = a.getUUID(), y = b.getUUID();
        for (int day = 1; day <= 7; day++) data.record(l, day == 1 ? a : b, day == 1 ? b : a, day);
        data.jointActivity(l, a, b, 7, Friendships.JointActivity.SPARRING);
        data.jointActivity(l, b, a, 8, Friendships.JointActivity.SPARRING);
        data.jointActivity(l, a, b, 9, Friendships.JointActivity.TEACHING);
        h.assertTrue(data.bond(x, y).jointDays() == 3 && !data.areFriends(x, y), "不同活动不能混充长期经历");
        data.jointActivity(l, b, a, 23, Friendships.JointActivity.SPARRING);
        h.assertTrue(!data.areFriends(x, y), "累计三日但前两次已过窗口，只写故事不成友");
        data.jointActivity(l, b, a, 24, Friendships.JointActivity.SPARRING);
        data = Friendships.load(data.save(new CompoundTag(), l.registryAccess()), l.registryAccess());
        data.jointActivity(l, b, a, 37, Friendships.JointActivity.SPARRING);
        h.assertTrue(data.evidence(y, x) == 8 && !data.areFriends(x, y),
                "读档后恰好十四日前至今共三日，普通共同活动不能脱离欣赏自动结友");
        b.getStatus().setAxis(PersonalityAxis.HOPE, 85);
        data.record(l, a, b, 37);
        h.assertTrue(data.areFriends(x, y), "单向欣赏加近期切磋足以支持关系");
        data.record(l, b, a, 400);
        h.assertTrue(data.areFriends(x, y), "共同活动过期不撤销正式友谊");
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void repeatedPracticeWithoutAppreciationStaysAcquaintance(GameTestHelper h) {
        var level = h.getLevel();
        var a = resident(h, 1, 1);
        var b = resident(h, 2, 1);
        neutralPair(a, b);
        var data = new Friendships();
        for (int day = 1; day <= 30; day++) {
            data.record(level, day % 2 == 0 ? a : b, day % 2 == 0 ? b : a, day);
            data.jointActivity(level, a, b, day, Friendships.JointActivity.TEACHING);
        }
        h.assertTrue(!data.areFriends(a.getUUID(), b.getUUID()) && data.evidence(a.getUUID(), b.getUUID()) == 8,
                "连续三十日教学和双向交谈，不能伪装出欣赏或重大经历");
        b.getStatus().setAxis(PersonalityAxis.HOPE, 85);
        data.record(level, a, b, 45);
        h.assertTrue(!data.areFriends(a.getUUID(), b.getUUID()) && (data.evidence(a.getUUID(), b.getUUID()) & 8) == 0,
                "实际欣赏晚到，已经过期的教学经历不能凑成投缘证据");
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void familiarDaysDeduplicateAndForgetWithoutInventingHistory(GameTestHelper h) {
        var provider = h.getLevel().registryAccess();
        var faces = new FamiliarFaces();
        var pair = Friendships.Pair.of(UUID.randomUUID(), UUID.randomUUID());
        UUID town = UUID.randomUUID(), elsewhere = UUID.randomUUID();
        for (long day : new long[]{2, 4, 16}) {
            h.assertTrue(faces.remember(pair, town, day) && !faces.remember(pair, town, day), "不同来源同日合一");
        }
        var tag = faces.save(new CompoundTag(), provider);
        faces = FamiliarFaces.load(tag, provider);
        h.assertTrue(faces.recentDays(pair, town, 16) == 3 && faces.recentDays(pair, town, 17) == 2
                && faces.recentDays(pair, elsewhere, 16) == 0 && faces.recentDays(pair, town, 15) == 0,
                "读档不补间隔日，跨镇、过期、回拨不算");
        tag.getList("Pairs", Tag.TAG_COMPOUND).getCompound(0).remove("DaysMask");
        h.assertTrue(FamiliarFaces.load(tag, provider).recentDays(pair, town, 16) == 1, "旧档只确认最后一日");
        h.assertTrue(faces.remember(pair, elsewhere, 17) && faces.recentDays(pair, elsewhere, 17) == 1, "新镇重新累计");
        h.succeed();
    }

    @GameTest(template = OUTING_ROOM)
    public static void acquaintancesInviteOnlyToGatherOrWarmUp(GameTestHelper h) {
        var level = h.getLevel();
        long time = level.getDayTime();
        Resident a = resident(h, 3, 4), b = resident(h, 5, 4);
        var town = outingTown(h, a, b);
        try {
            level.setDayTime(3 * 24000L + 6000);
            var data = Friendships.get(level);
            data.record(level, a, b, 1);
            h.assertTrue(FamiliarFaces.rank(level, a, b) == 1 && !FriendOuting.reserve(a, b, level), "只交谈一天不足邀约");
            data.record(level, b, a, 2);
            h.assertTrue(FamiliarFaces.rank(level, a, b) == 2 && FriendOuting.plan(level, a, b) == null,
                    "没有广场和营火不能改约散步");
            h.setBlock(new BlockPos(8, 1, 4), net.minecraft.world.level.block.Blocks.CAMPFIRE);
            var destination = FriendOuting.plan(level, a, b);
            h.assertTrue(destination != null && destination.kind() == OutingDestination.Kind.CAMPFIRE,
                    "熟人可邀约同火");
            var before = data.bond(a.getUUID(), b.getUUID());
            h.assertTrue(FriendOuting.reserve(a, b, level) && !FriendOuting.reserve(b, a, level), "熟人双向争抢互斥");
            h.assertTrue(b.getLeisureGoal().canUse(), "被邀请人接手");
            a.hurtTime = 1;
            b.getLeisureGoal().tick();
            a.getLeisureGoal().tick();
            h.assertTrue(!a.getLeisureGoal().hasCurrent() && !b.getLeisureGoal().hasCurrent()
                    && before.equals(data.bond(a.getUUID(), b.getUUID())), "受伤即中止，无额外共同活动日与奖励");
        } finally {
            a.getLeisureGoal().stop();
            b.getLeisureGoal().stop();
            TownSaveData.get(level).remove(town.id().toString(), null);
            level.setDayTime(time);
        }
        h.succeed();
    }

    /** 夹具只投递成功心跳，复用真实维度收尾。不是职业产出或自然停留频率测试。 */
    @GameTest(template = OUTING_ROOM, batch = "sharedPresence", timeoutTicks = 80)
    public static void jointWorkNeedsRealOverlapAndLookingNeedsSameFeature(GameTestHelper h) {
        var level = h.getLevel();
        long time = level.getDayTime();
        Resident a = resident(h, 2, 4), b = resident(h, 4, 4), c = resident(h, 5, 4);
        var town = outingTown(h, a, b, c);
        var faces = FamiliarFaces.get(level);
        long day = Math.max(Math.floorDiv(time, 24000L), faces.save(new CompoundTag(), level.registryAccess()).getLong("Day"));
        level.setDayTime(day * 24000L + 6000);
        for (var r : List.of(a, b, c)) r.setNoAi(true);
        UUID building = UUID.randomUUID();
        var workers = Friendships.Pair.of(a.getUUID(), b.getUUID());
        var viewers = Friendships.Pair.of(a.getUUID(), c.getUUID());
        var station = h.absolutePos(new BlockPos(3, 1, 5));
        h.setBlock(new BlockPos(3, 1, 5), net.minecraft.world.level.block.Blocks.CRAFTING_TABLE);
        int[] ticks = {0};
        boolean[] valid = {true};
        java.util.function.Consumer<net.neoforged.neoforge.event.tick.LevelTickEvent.Post> step = event -> {
            if (event.getLevel() != level || ticks[0] >= 38) return;
            int tick = ++ticks[0];
            for (var r : List.of(a, b, c)) r.setNoAi(false);
            if (tick == 1) {
                SharedPresence.observeBuilding(level, a, building);
                SharedPresence.observeBuilding(level, c, UUID.randomUUID());
                valid[0] &= faces.recentDays(viewers, town.id(), day) == 0;
                SharedPresence.observeBuilding(level, c, building);
                valid[0] &= faces.recentDays(viewers, town.id(), day) == 1;
            }
            SharedPresence.worked(a, station);
            if (tick <= 8 || tick >= 19) SharedPresence.worked(b, station);
            SharedPresence.observeActivity(level, a);
            SharedPresence.observeActivity(level, b);
            SharedPresence.observeActivity(level, c);
            if (tick <= 24) valid[0] &= faces.recentDays(workers, town.id(), day) == 0;
        };
        java.util.function.Consumer<net.neoforged.neoforge.event.tick.LevelTickEvent.Post> stop = event -> {
            if (event.getLevel() == level) for (var r : List.of(a, b, c)) r.setNoAi(true);
        };
        var bus = net.neoforged.neoforge.common.NeoForge.EVENT_BUS;
        var type = net.neoforged.neoforge.event.tick.LevelTickEvent.Post.class;
        bus.addListener(net.neoforged.bus.api.EventPriority.HIGH, type, step);
        bus.addListener(net.neoforged.bus.api.EventPriority.LOWEST, type, stop);
        h.runAfterDelay(42, () -> {
            bus.unregister(step);
            bus.unregister(stop);
            try {
                h.assertTrue(ticks[0] == 38 && valid[0], "同造物才认可，断工不拼接");
                h.assertTrue(faces.recentDays(workers, town.id(), day) == 1
                        && faces.recentDays(Friendships.Pair.of(b.getUUID(), c.getUUID()), town.id(), day) == 0,
                        "持续共工才算，旁人不会被带入");
                h.assertTrue(!Friendships.get(level).hasMet(a.getUUID(), b.getUUID()), "共工不创建交谈或友谊");
            } finally {
                for (var r : List.of(a, b, c)) r.discard();
                TownSaveData.get(level).remove(town.id().toString(), null);
                level.setDayTime(time);
            }
            h.succeed();
        });
    }
}
