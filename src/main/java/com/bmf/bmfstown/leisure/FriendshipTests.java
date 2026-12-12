package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.entity.Resident;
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
        for (Resident resident : residents) {
            resident.getIdentity().setTownId(townId);
        }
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
        helper.assertTrue(activity.talk(level, group), "甲先发言");
        second.getMemoryState().addImpression("starving", 1, 35, "");
        helper.assertTrue(activity.talk(level, group), "乙回应甲");
        Friendships data = Friendships.get(level);
        helper.assertTrue(data.days(first.getUUID(), second.getUUID()) == 1, "一次真实回应应记一天");
        for (int round = 0; round < 6; round++) {
            Friendships.get(level).record(level, first, second, com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(level));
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
            Friendships.get(level).record(level, first, second, com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(level));
            helper.assertTrue(Friendships.get(level).days(a, b) == 1, "第一天应由甲主动");

            level.setDayTime(base + 24000L * 201 + 6000);
            Friendships.get(level).record(level, second, first, com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(level));
            helper.assertTrue(Friendships.get(level).days(a, b) == 2, "第二天应由乙主动");
            helper.assertTrue(!Friendships.get(level).areFriends(a, b), "跨两天还不够结友");

            level.setDayTime(base + 24000L * 202 + 6000);
            Friendships.get(level).record(level, first, second, com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(level));
            Friendships data = Friendships.get(level);
            helper.assertTrue(data.areFriends(a, b), "跨三日且双方主动后应结友");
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

        helper.assertTrue(PlazaGatherActivity.eligiblePartner(first, second), "近处同镇伙伴应可选");
        helper.assertTrue(!PlazaGatherActivity.eligiblePartner(first, bystander), "过远的伙伴不能选");

        PlazaGatherActivity activity = new PlazaGatherActivity();
        List<Resident> group = List.of(first, second, bystander);
        first.getMemoryState().addImpression("starving", 1, 35, "");
        helper.assertTrue(activity.talk(level, group), "甲先发言");
        helper.assertTrue(com.bmf.bmfstown.social.DialogEngine.sayDirect(bystander,
                net.minecraft.network.chat.Component.literal("旁听者的独白")), "旁听者独白成功");
        Friendships data = Friendships.get(level);
        helper.assertTrue(!data.hasMet(first.getUUID(), bystander.getUUID()), "旁听者发言不能算交流");

        second.getMemoryState().addImpression("starving", 1, 35, "");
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
        PlazaGatherActivity activity = new PlazaGatherActivity();
        a.getMemoryState().addImpression("starving", 1, 35, "");
        helper.assertTrue(activity.talk(level, List.of(a, b)), "甲应能向乙开口");
        c.getMemoryState().addImpression("starving", 1, 35, "");
        helper.assertTrue(activity.talk(level, List.of(c, b)), "甲离场后丙应能向乙开口");
        b.getMemoryState().addImpression("starving", 1, 35, "");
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
        PlazaGatherActivity activity = new PlazaGatherActivity();
        List<Resident> group = List.of(a, b);
        a.getMemoryState().addImpression("starving", 1, 35, "");
        helper.assertTrue(activity.talk(level, group), "甲先发言");
        b.getMemoryState().addImpression("starving", 1, 35, "");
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
        CompoundTag save = new CompoundTag();
        CompoundTag prefs = new CompoundTag();
        prefs.putInt("Version", 1);
        var ids = new net.minecraft.nbt.ListTag();
        CompoundTag favorite = new CompoundTag();
        favorite.putString("Id", com.bmf.bmfstown.preference.food.FoodPreferenceIndex.PREFIX + "item/minecraft/bread");
        favorite.putBoolean("Likes", true);
        ids.add(favorite);
        prefs.put("Base", ids);
        save.put("PreferenceState", prefs);
        b.getPrefs().preferenceState().load(save, false);
        PlazaGatherActivity activity = new PlazaGatherActivity();
        List<Resident> group = List.of(a, b);
        a.getMemoryState().addImpression("eat_favored", 1, 35, "minecraft:bread");
        helper.assertTrue(activity.talk(level, group), "甲先谈面包");
        helper.assertTrue(activity.talk(level, group), "乙只凭有效喜好也能回应");
        helper.assertTrue(Friendships.get(level).hasMet(a.getUUID(), b.getUUID()), "同好回应应推进相识");
        helper.assertTrue(b.getMemoryState().impressions().isEmpty(), "不得给回应者补造进餐印象");
        helper.succeed();
    }
}
