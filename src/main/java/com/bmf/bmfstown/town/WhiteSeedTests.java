package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModDataComponents;
import com.bmf.bmfstown.ModEffects;
import com.bmf.bmfstown.ModItems;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** 白色种子开局：新/旧档锁定、首次与后续食用、跨死亡持久标记、建镇限制与旧年数入口关闭。 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class WhiteSeedTests {
    private static final String ROOM = "smoketests.empty3x3x3";
    private static final long DAY = 24_000L;

    private WhiteSeedTests() {}

    private static ServerPlayer player(GameTestHelper h, ServerLevel level) {
        var player = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "SeedTest"));
        var pos = h.absolutePos(new BlockPos(1, 1, 1));
        player.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        return player;
    }

    private static int seedDuration(ServerPlayer player) {
        MobEffectInstance effect = player.getEffect(ModEffects.PHOTOKERATITIS);
        return effect == null ? -1 : effect.getDuration();
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void newSaveFirstEatLocksOneGlobalNForEffectAndPrehistory(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        GuideProgress guide = GuideProgress.get(level);
        ForeignVisitsData shared = ForeignVisitsData.get(level);
        int sharedYears = shared.world.chronicle.years;
        int sharedN = shared.world.whiteSeedYears;
        long sharedAnchor = shared.world.anchor;
        ServerPlayer first = player(h, level);
        ServerPlayer second = player(h, level);
        ForeignVisitsData fresh = new ForeignVisitsData();
        long day = level.getServer().overworld().getDayTime() / DAY;

        var calendar = new TownCalendar();
        int weekday = calendar.weekday(level);
        var oldDate = calendar.today(level);
        int n = WhiteSeedOpening.consume(first, fresh, calendar);
        h.assertTrue(calendar.today(level).year() == n + 1 && calendar.weekday(level) == weekday
                        && oldDate.month() == calendar.today(level).month()
                        && oldDate.moonPhase() == calendar.today(level).moonPhase()
                        && calendar.dateOf(day + 192L).year() == n + 3,
                "纪年应随首食锁定，既有星期、月份、月相不跳，两年后多两年");
        h.assertTrue(calendar.save(new CompoundTag(), level.registryAccess()).contains("WhiteSeedEpoch"),
                "共享纪元必须持久保存");
        h.assertTrue(n >= 50 && n <= 250, "首次全服随机 N 必须在 50~250");
        h.assertTrue(fresh.world.chronicle.years == n && fresh.world.whiteSeedYears == n,
                "新档首次食用必须同时锁定前史年数与白色种子 N");
        h.assertTrue(fresh.world.anchor == day, "首次食用必须正确初始化 anchor");
        h.assertTrue(!fresh.world.chronicle.pending() && fresh.world.places.isEmpty(), "首次食用不采样所在地、不启动前史");
        h.assertTrue(seedDuration(first) == n * 20, "初始效果时长应为 N 秒");
        h.assertTrue(guide.hasEatenWhiteSeed(first), "吃过标记必须落档");
        h.assertTrue(!guide.hasEatenWhiteSeed(second), "没吃过的人不共享个人标记");

        long anchor = fresh.world.anchor;
        CompoundTag before = fresh.save(new CompoundTag(), level.registryAccess());
        String pendingBefore = before.getCompound("World").getByteArray("PendingRegion").length + ":"
                + before.getCompound("World").getInt("HistoryYears");
        first.removeEffect(ModEffects.PHOTOKERATITIS);
        int again = WhiteSeedOpening.consume(first, fresh);
        h.assertTrue(again == n && fresh.world.chronicle.years == n && fresh.world.anchor == anchor,
                "后续食用沿用已锁 N，不重抽也不重置前史");
        h.assertTrue(seedDuration(first) == n * 20, "后续食用沿用 N 秒效果");
        CompoundTag afterAgain = fresh.save(new CompoundTag(), level.registryAccess());
        String pendingAfter = afterAgain.getCompound("World").getByteArray("PendingRegion").length + ":"
                + afterAgain.getCompound("World").getInt("HistoryYears");
        h.assertTrue(pendingBefore.equals(pendingAfter), "后续食用不能重置进行中的前史");

        int other = WhiteSeedOpening.consume(second, fresh);
        h.assertTrue(other == n && guide.hasEatenWhiteSeed(second), "其他玩家沿用同一 N 并只标记自己");
        h.assertTrue(seedDuration(second) == n * 20, "其他玩家也获得同一 N 秒效果");

        CompoundTag saved = fresh.save(new CompoundTag(), level.registryAccess());
        ForeignVisitsData loaded = ForeignVisitsData.load(saved, level.registryAccess());
        h.assertTrue(loaded.world.chronicle.years == n && loaded.world.whiteSeedYears == n
                        && loaded.world.anchor == anchor,
                "新档锁定与 anchor 读档后保持");
        ServerPlayer third = player(h, level);
        h.assertTrue(WhiteSeedOpening.consume(third, loaded) == n && seedDuration(third) == n * 20,
                "读档后继续沿用已锁 N");

        CompoundTag guideSaved = guide.save(new CompoundTag(), level.registryAccess());
        GuideProgress guideReloaded = GuideProgress.load(guideSaved, level.registryAccess());
        h.assertTrue(guideReloaded.hasEatenWhiteSeed(first.getUUID())
                        && guideReloaded.player(first.getUUID()).ateWhiteSeed(),
                "吃过标记跨死亡/重登持久保留");
        h.assertTrue(shared.world.chronicle.years == sharedYears
                        && shared.world.whiteSeedYears == sharedN
                        && shared.world.anchor == sharedAnchor,
                "新档开局测试不得给公共测试世界锁年或改写其存档");
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void oldSaveHugeYearsConvertToEffectTicksWithoutOverflow(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        ForeignVisitsData shared = ForeignVisitsData.get(level);
        int sharedYears = shared.world.chronicle.years;
        int sharedN = shared.world.whiteSeedYears;
        long sharedAnchor = shared.world.anchor;
        ServerPlayer player = player(h, level);

        int hugeYears = 200_000_000;
        ForeignVisitsData old = new ForeignVisitsData();
        old.world.chronicle.years = hugeYears;
        old.world.anchor = 80;
        int n = WhiteSeedOpening.consume(player, old);
        h.assertTrue(n == hugeYears && old.world.whiteSeedYears == hugeYears,
                "旧档大年份应原样沿用为 N，不截断存档数值");
        h.assertTrue(seedDuration(player) == Integer.MAX_VALUE,
                "旧档大年份乘 20 溢出时必须饱和为最大效果时长");
        h.assertTrue(shared.world.chronicle.years == sharedYears
                        && shared.world.whiteSeedYears == sharedN
                        && shared.world.anchor == sharedAnchor,
                "大年份测试不得给公共测试世界锁年或改写其存档");
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void oldSaveLockedYearsAndExistingWorldAreNotReplayed(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        ServerPlayer player = player(h, level);

        ForeignVisitsData locked = new ForeignVisitsData();
        locked.world.chronicle.years = 137;
        locked.world.anchor = 80;
        CompoundTag oldTag = locked.save(new CompoundTag(), level.registryAccess());
        h.assertTrue(oldTag.getCompound("World").getInt("HistoryYears") == 137
                        && !oldTag.getCompound("World").contains("WhiteSeedYears"),
                "旧档格式只含已锁前史年数");
        ForeignVisitsData old = ForeignVisitsData.load(oldTag, level.registryAccess());
        int n = WhiteSeedOpening.consume(player, old);
        h.assertTrue(n == 137, "旧档已锁年数直接沿用为 N，不重抽");
        h.assertTrue(old.world.chronicle.years == 137 && old.world.anchor == 80
                        && !old.world.chronicle.pending() && old.world.places.isEmpty(),
                "旧档已锁前史不重演");
        h.assertTrue(seedDuration(player) == 137 * 20, "旧档锁定年数同样决定效果时长");

        ForeignVisitsData legacy = new ForeignVisitsData();
        legacy.world.anchor = 80;
        legacy.world.chronicle.years = 0;
        CompoundTag legacyTag = legacy.save(new CompoundTag(), level.registryAccess());
        h.assertTrue(legacyTag.getCompound("World").contains("Anchor")
                        && !legacyTag.getCompound("World").contains("HistoryYears"),
                "旧档已有世界但未选前史");
        ForeignVisitsData legacyLoaded = ForeignVisitsData.load(legacyTag, level.registryAccess());
        ServerPlayer first = player(h, level);
        int rolled = WhiteSeedOpening.consume(first, legacyLoaded);
        h.assertTrue(rolled >= 50 && rolled <= 250, "旧档已有世界仍随机锁定一个 N");
        h.assertTrue(legacyLoaded.world.chronicle.years == 0
                        && legacyLoaded.world.anchor == 80
                        && !legacyLoaded.world.chronicle.pending()
                        && legacyLoaded.world.places.isEmpty(),
                "旧档已存在世界不得重演前史或改动原 anchor");
        h.assertTrue(seedDuration(first) == rolled * 20, "旧档已有世界仍获得 N 秒效果");
        CompoundTag legacyAfter = legacyLoaded.save(new CompoundTag(), level.registryAccess());
        h.assertTrue(!legacyAfter.getCompound("World").contains("PendingRegion"),
                "旧档已有世界不能产生新的待发布前史");
        ServerPlayer second = player(h, level);
        h.assertTrue(WhiteSeedOpening.consume(second, legacyLoaded) == rolled,
                "旧档已有世界后续食用沿用同一 N");
        ForeignVisitsData legacyReloaded = ForeignVisitsData.load(legacyAfter, level.registryAccess());
        ServerPlayer third = player(h, level);
        h.assertTrue(WhiteSeedOpening.consume(third, legacyReloaded) == rolled,
                "旧档补锁的 N 读档后保持");
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void firstEatThenTwoYearsWithoutTownNeverSamplesSpawn(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var fresh = new ForeignVisitsData();
        var calendar = new TownCalendar();
        int years = WhiteSeedOpening.consume(player(h, level), fresh, calendar);
        long day = fresh.world.anchor + 192L;
        ForeignWorld.tick(fresh, level, List.of(), day * DAY);
        var root = fresh.save(new CompoundTag(), level.registryAccess()).getCompound("World");
        h.assertTrue(fresh.world.places.isEmpty() && !fresh.world.chronicle.pending() && !root.contains("PendingRegion"),
                "世界没有成功建镇时不生成区域");
        var host = new Town(UUID.randomUUID(), "Far", "Test", level.dimension().location().toString(),
                new BlockPos(7000024, 80, 1010), new BlockPos(7000034, 87, 1020));
        ForeignWorld.tick(fresh, level, List.of(host), day * DAY);
        root = fresh.save(new CompoundTag(), level.registryAccess()).getCompound("World");
        var state = com.google.gson.JsonParser.parseString(new String(root.getByteArray("PendingRegion"), StandardCharsets.UTF_8)).getAsJsonObject();
        h.assertTrue(state.get("total").getAsLong() == (years + 2L) * 4
                        && state.get("end").getAsLong() == day
                        && state.getAsJsonObject("region").get("x").getAsInt() == 7000029
                        && state.getAsJsonObject("region").get("z").getAsInt() == 1015,
                "延后建镇必须在实际地点从历史起点推演到建镇日期");
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void lockedWorldRecoversOldIneligiblePlayerOnlyOnce(GameTestHelper h) {
        var level = h.getLevel();
        var old = new ForeignVisitsData();
        old.world.whiteSeedYears = old.world.chronicle.years = 120;
        var a = player(h, level);
        var legacy = new CompoundTag();
        var row = new CompoundTag();
        row.putUUID("Player", a.getUUID());
        row.putBoolean("Gifted", true);
        row.putLong("SeedCheckDay", 14L);
        var rows = new net.minecraft.nbt.ListTag(); rows.add(row); legacy.put("Players", rows);
        var guide = GuideProgress.load(legacy, level.registryAccess());
        h.assertTrue(guide.checkDailySeed(a, old, 6L) && a.getInventory().countItem(ModItems.WHITE_SEED.get()) == 1,
                "已有文明且旧收据在回拨后的未来，个人仍可一次补救");
        a.getInventory().clearContent();
        guide = GuideProgress.load(guide.save(new CompoundTag(), level.registryAccess()), level.registryAccess());
        h.assertTrue(!guide.checkDailySeed(a, old, 20L) && old.world.whiteSeedYears == 120
                        && !old.world.chronicle.pending(), "旧档补救不重演、不恢复每日发放");
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void townCreationRequiresEatenPreservesExistingAndOldPacketCannotChangeYear(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        GuideProgress guide = GuideProgress.get(level);
        TownSaveData towns = TownSaveData.get(level);
        ServerPlayer player = player(h, level);
        BlockPos base = h.absolutePos(new BlockPos(0, 0, 0));
        BlockPos a = base;
        BlockPos b = base.offset(2, 2, 2);
        Town existing = new Town(UUID.randomUUID(), "既有镇", "Old", level.dimension().location().toString(),
                base.offset(-20, 0, 0), base.offset(-10, 4, 10));
        towns.add(existing);
        int yearsBefore = ForeignVisitsData.get(level).world.chronicle.years;
        Set<UUID> initial = new java.util.HashSet<>();
        towns.allTowns().forEach(t -> initial.add(t.id()));
        try {
            h.assertTrue(!guide.hasEatenWhiteSeed(player), "新玩家默认未吃过白色种子");
            ItemStack wand = new ItemStack(ModItems.TOWN_WAND.get());
            wand.set(ModDataComponents.WAND_MODE.get(), TownWandMode.TOWN.ordinal());
            wand.set(ModDataComponents.WAND_POINT_A.get(), a);
            wand.set(ModDataComponents.WAND_POINT_B.get(), b);
            player.setItemInHand(InteractionHand.MAIN_HAND, wand);
            TownWandItem.confirm(player, 9999);
            h.assertTrue(towns.townCount() == initial.size(), "未吃白色种子不能建镇");
            h.assertTrue(towns.findTown(existing.id().toString()) != null, "拒绝建镇时既有镇必须保留");

            guide.markWhiteSeedEaten(player);
            h.assertTrue(guide.hasEatenWhiteSeed(player), "吃过标记写入");
            wand.set(ModDataComponents.WAND_POINT_A.get(), a);
            wand.set(ModDataComponents.WAND_POINT_B.get(), b);
            player.setItemInHand(InteractionHand.MAIN_HAND, wand);
            TownWandItem.confirm(player, 123456);
            h.assertTrue(towns.townCount() == initial.size() + 1, "吃过白色种子后允许建镇");
            h.assertTrue(towns.allTowns().stream().anyMatch(t -> t.ownerId() != null
                            && t.ownerId().equals(player.getUUID())), "新镇归属于建镇玩家");
            h.assertTrue(ForeignVisitsData.get(level).world.chronicle.years == yearsBefore,
                    "旧包/旧入口传入的年数不能改世界前史");
            h.assertTrue(towns.findTown(existing.id().toString()) != null, "新建镇不删除既有镇");
        } finally {
            for (Town town : new ArrayList<>(towns.allTowns())) {
                if (!initial.contains(town.id()) || town.id().equals(existing.id())) {
                    towns.remove(town.id().toString(), null);
                }
            }
        }
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void whiteSeedItemAlwaysEdibleLongUseAndAssetsBilingual(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        ServerPlayer player = player(h, level);
        player.getFoodData().setFoodLevel(20);
        player.getFoodData().setSaturation(5.0F);
        ItemStack stack = new ItemStack(ModItems.WHITE_SEED.get());
        player.getInventory().setItem(0, stack);
        player.getInventory().selected = 0;
        var food = stack.get(DataComponents.FOOD);
        h.assertTrue(food != null && food.canAlwaysEat(), "白色种子任何饱食度都能吃");
        var used = ModItems.WHITE_SEED.get().use(level, player, InteractionHand.MAIN_HAND);
        h.assertTrue(used.getResult().consumesAction() && player.isUsingItem()
                        && player.getUseItem().is(ModItems.WHITE_SEED.get()),
                "饱食度满时长按仍进入食用状态（服务端完成结算）");
        h.assertTrue(ModEffects.PHOTOKERATITIS.get().getCategory()
                        == net.minecraft.world.effect.MobEffectCategory.HARMFUL,
                "光性角膜炎效果已注册");
        for (String lang : new String[]{"zh_cn.json", "en_us.json"}) {
            String json = resource("/assets/bmfstown/lang/" + lang);
            h.assertTrue(json != null && json.contains("item.bmfstown.white_seed")
                            && json.contains("effect.bmfstown.photokeratitis"),
                    lang + " 缺少白色种子/光性角膜炎双语文本");
        }
        String model = resource("/assets/bmfstown/models/item/white_seed.json");
        h.assertTrue(model != null && model.contains("bmfstown:item/white_seed"),
                "白色种子模型须引用自身贴图 bmfstown:item/white_seed");
        h.assertTrue(isPng("/assets/bmfstown/textures/item/white_seed.png"),
                "白色种子物品贴图资源 assets/bmfstown/textures/item/white_seed.png 缺失或不是有效 PNG");
        h.assertTrue(isPng("/assets/bmfstown/textures/mob_effect/photokeratitis.png"),
                "光性角膜炎效果贴图资源 assets/bmfstown/textures/mob_effect/photokeratitis.png 缺失或不是有效 PNG");
        h.succeed();
    }

    @GameTest(template = ROOM, timeoutTicks = 100)
    public static void missingSeedOncePerOverworldDayPerPlayerAndNeverAfterLock(GameTestHelper h) {
        var level = h.getLevel();
        var a = player(h, level);
        var b = player(h, level);
        var fresh = new ForeignVisitsData();
        var guide = new GuideProgress();
        long day = GuideProgress.seedDay(level.getServer().overworld());
        guide.giftIfNeeded(a);
        guide.giftIfNeeded(b);
        a.getInventory().clearContent();
        h.assertTrue(!guide.checkDailySeed(a, fresh, day), "首日丢弃不立即补发");
        // A calendar anchor by itself does not prove that anyone ate or that prehistory started.
        var metadataOnly = new ForeignVisitsData();
        metadataOnly.world.anchor = day;
        h.assertTrue(guide.checkDailySeed(a, metadataOnly, day + 1), "次日只补缺少者，单独的日历锚点不应关闭补发");
        h.assertTrue(a.getInventory().countItem(ModItems.WHITE_SEED.get()) == 1, "只补一颗");
        h.assertTrue(!guide.checkDailySeed(b, fresh, day + 1), "持有者不补");
        b.getInventory().clearContent();
        h.assertTrue(!guide.checkDailySeed(b, fresh, day + 1), "检查后当日丢弃不再补");
        guide = GuideProgress.load(guide.save(new CompoundTag(), level.registryAccess()), level.registryAccess());
        a.getInventory().clearContent();
        h.assertTrue(!guide.checkDailySeed(a, fresh, day) && !guide.checkDailySeed(a, fresh, day + 1),
                "重启、回拨、重访同日不再补");
        h.assertTrue(guide.checkDailySeed(a, fresh, day + 2), "连续缺少者来日可再领");
        h.assertTrue(guide.checkDailySeed(b, fresh, day + 12)
                && b.getInventory().countItem(ModItems.WHITE_SEED.get()) == 1, "离线多日只补一颗");
        a.getInventory().clearContent();
        WhiteSeedOpening.consume(b, fresh);
        var saved = ForeignVisitsData.load(fresh.save(new CompoundTag(), level.registryAccess()), level.registryAccess());
        h.assertTrue(!guide.checkDailySeed(a, saved, day + 13), "他人完成首次食用后永久停止补发");
        var newcomer = player(h, level);
        h.assertTrue(guide.giftIfNeeded(newcomer) && newcomer.getInventory().countItem(ModItems.WHITE_SEED.get()) == 1,
                "世界锁年不关闭新玩家首次赠送");
        var legacy = new ForeignVisitsData();
        legacy.world.chronicle.years = 90;
        h.assertTrue(!guide.checkDailySeed(a, legacy, day + 14), "已有前史的旧世界不补发");
        h.assertTrue(level.getRecipeManager().getRecipes().stream().noneMatch(
                recipe -> recipe.value().getResultItem(level.registryAccess()).is(ModItems.WHITE_SEED.get())),
                "当前注册的配方不应产出白色种子");
        h.succeed();
    }

    private static boolean isPng(String path) {
        try (InputStream in = WhiteSeedTests.class.getResourceAsStream(path)) {
            if (in == null) return false;
            byte[] header = in.readNBytes(8);
            return header.length == 8
                    && (header[0] & 0xFF) == 0x89 && header[1] == 'P' && header[2] == 'N' && header[3] == 'G'
                    && header[4] == 0x0D && header[5] == 0x0A && header[6] == 0x1A && header[7] == 0x0A;
        } catch (Exception e) {
            return false;
        }
    }

    private static String resource(String path) {
        try (InputStream in = WhiteSeedTests.class.getResourceAsStream(path)) {
            return in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }
}
