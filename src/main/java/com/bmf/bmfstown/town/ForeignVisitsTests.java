package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.chronicle.Chronicle;
import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.leisure.FamiliarFaces;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.EventSpecs;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.domain.Identity;
import com.bmf.bmfstown.entity.domain.ResidentSnapshot;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ForeignVisitsTests {
    private static final String TEMPLATE = "smoketests.empty3x3x3";
    private static final long START = 100 * ForeignVisits.DAY;

    @GameTest(template = TEMPLATE)
    public static void plazaAndDateGate(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ForeignVisitsData data = data(helper);
        Town host = town(helper);
        ForeignVisitsData.Route route = route(data, host);
        ForeignVisits.schedule(data, level, List.of(host), START);
        helper.assertTrue(!data.nextVisit.containsKey(route), "没有广场不应累计预约");
        plaza(helper, host);
        ForeignVisits.schedule(data, level, List.of(host), START);
        long due = data.nextVisit.get(route);
        long epoch = com.bmf.bmfstown.calendar.TownCalendar.get(level).epochDay(level);
        long nowDay = Math.floorDiv(START, ForeignVisits.DAY);
        int year = ForeignCalendar.yearOf(epoch, nowDay);
        ForeignCalendar.Window expected = ForeignCalendar.window(epoch, route.factionId(), host.id(), year);
        if (expected.startDay() < nowDay) expected = ForeignCalendar.window(epoch, route.factionId(), host.id(), year + 1);
        var appointment = data.pendingAppointment(route);
        var view = ForeignCalendar.view(data, level, host, START);
        helper.assertTrue(due == expected.startTick() && due >= START
                        && appointment != null && !appointment.legacy()
                        && appointment.key().year() == expected.year()
                        && appointment.key().hostId().equals(host.id())
                        && appointment.key().sourceId().equals(route.factionId())
                        && appointment.season() == expected.season()
                        && appointment.dayOfSeason() == expected.dayOfSeason()
                        && appointment.startDay() == expected.startDay()
                        && appointment.endDay() == expected.endDay()
                        && appointment.due() == expected.startTick()
                        && appointment.state() == ForeignCalendar.State.SCHEDULED,
                "新路首次预约必须对齐当前年度未过去的惯常窗口，同一窗口决定年度键与实际到期");
        helper.assertTrue(view.entries().size() == 1
                        && view.entries().getFirst().year() == expected.year()
                        && view.entries().getFirst().season() == expected.season()
                        && view.entries().getFirst().dayOfSeason() == expected.dayOfSeason()
                        && view.entries().getFirst().startDay() == expected.startDay()
                        && view.entries().getFirst().endDay() == expected.endDay()
                        && view.entries().getFirst().due() == expected.startTick()
                        && view.entries().getFirst().state() == ForeignCalendar.State.SCHEDULED,
                "年历展示日与实际到期必须来自同一窗口");
        helper.assertTrue(!ForeignVisits.beginVisit(data, level, host, route, due - 1), "日期未到不应刷人");
        helper.assertTrue(data.visits.isEmpty(), "失败的出访没有现场名单");

        UUID hostId = hostWithStagger(7, 2);
        Town seasonalHost = townWithId(helper, hostId);
        plaza(helper, seasonalHost);
        long yearStart = ForeignCalendar.alignedEpoch(epoch) + (long) (year - 1) * ForeignCalendar.DAYS_PER_YEAR;
        long seasonNow = yearStart * ForeignVisits.DAY;
        for (int season = 0; season < ForeignCalendar.SEASONS_PER_YEAR; season++) {
            ForeignVisitsData seasonal = new ForeignVisitsData();
            UUID source = sourceWithSeason(season, 100 + season);
            addFaction(seasonal, level, source, "Season " + season);
            var seasonalRoute = new ForeignVisitsData.Route(source, hostId);
            ForeignVisits.schedule(seasonal, level, List.of(seasonalHost), seasonNow);
            ForeignCalendar.Window window = ForeignCalendar.window(epoch, source, hostId, year);
            var booked = seasonal.pendingAppointment(seasonalRoute);
            var seasonalView = ForeignCalendar.view(seasonal, level, seasonalHost, seasonNow);
            helper.assertTrue(seasonal.nextVisit.get(seasonalRoute) == window.startTick()
                            && booked != null && !booked.legacy()
                            && booked.key().year() == year && booked.season() == season
                            && booked.dayOfSeason() == window.dayOfSeason()
                            && booked.startDay() == window.startDay() && booked.endDay() == window.endDay()
                            && booked.due() == window.startTick()
                            && seasonalView.entries().size() == 1
                            && seasonalView.entries().getFirst().year() == year
                            && seasonalView.entries().getFirst().startDay() == window.startDay()
                            && seasonalView.entries().getFirst().due() == window.startTick(),
                    "不同季节的新路首次预约都选当前年度未过去的惯常窗口");
        }

        ForeignVisitsData yearEnd = new ForeignVisitsData();
        UUID lateSource = sourceWithSeason(0, 200);
        addFaction(yearEnd, level, lateSource, "Year End");
        var lateRoute = new ForeignVisitsData.Route(lateSource, hostId);
        long lateNow = (yearStart + ForeignCalendar.DAYS_PER_YEAR - 1) * ForeignVisits.DAY;
        ForeignVisits.schedule(yearEnd, level, List.of(seasonalHost), lateNow);
        ForeignCalendar.Window nextYear = ForeignCalendar.window(epoch, lateSource, hostId, year + 1);
        var lateBooked = yearEnd.pendingAppointment(lateRoute);
        var lateView = ForeignCalendar.view(yearEnd, level, seasonalHost, lateNow);
        helper.assertTrue(Math.floorDiv(lateNow, ForeignVisits.DAY)
                        > ForeignCalendar.window(epoch, lateSource, hostId, year).startDay()
                        && yearEnd.nextVisit.get(lateRoute) == nextYear.startTick()
                        && lateBooked != null && !lateBooked.legacy()
                        && lateBooked.key().year() == year + 1
                        && lateBooked.startDay() == nextYear.startDay()
                        && lateBooked.endDay() == nextYear.endDay()
                        && lateBooked.due() == nextYear.startTick()
                        && lateView.entries().size() == 1
                        && lateView.entries().getFirst().year() == year + 1
                        && lateView.entries().getFirst().startDay() == nextYear.startDay()
                        && lateView.entries().getFirst().due() == nextYear.startTick(),
                "接近年末已错过本年窗口时首次预约顺延到下一年惯常窗口");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void sameNamedGuestReturnsWithFullArchive(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ForeignVisitsData data = data(helper);
        Town host = town(helper);
        plaza(helper, host);
        ForeignVisitsData.Route route = route(data, host);
        UUID personId = data.factions.get(route.factionId()).personId();
        TownSaveData towns = TownSaveData.get(level);
        towns.add(host);
        try {
            var visit = start(helper, data, host, route, START);
            Set<UUID> firstRoster = Set.copyOf(visit.remaining().keySet());
            Resident firstGuest = namedGuest(level, visit);
            helper.assertTrue(firstGuest.getIdentity().isForeignVisitor()
                    && firstGuest.getIdentity().townId() == null && !firstGuest.getIdentity().isWanderer(),
                    "访客拥有独立接待地身份");
            helper.assertTrue(Identity.load(firstGuest.getIdentity().save(), false).foreignHostTownId().equals(host.id()),
                    "接待地必须随实体存档");
            String firstName = firstGuest.getName().getString();
            firstGuest.setCustomName(Component.literal("GameTest guest"));
            firstGuest.getInventory().setItem(0, new ItemStack(Items.BOOK, 4));
            data = reload(data, level);
            visit = data.visits.get(visit.id());
            long scheduled = data.nextVisit.put(route, START);
            helper.assertTrue(!ForeignVisits.beginVisit(data, level, host, route, START),
                    "读档后不能重复生成当前队伍");
            data.nextVisit.put(route, scheduled);
            for (UUID member : firstRoster) {
                Resident guest = (Resident) level.getEntity(member);
                helper.assertTrue(host.zones(TownWandMode.PLAZA).getFirst().contains(guest.blockPosition()),
                        "队员必须刷在广场");
                ForeignVisits.tickGuest(data, guest, level, START + ForeignVisits.STAY - 1);
                helper.assertTrue(!guest.isRemoved(), "三天未满不能提前退场");
                ForeignVisits.tickGuest(data, guest, level, START + ForeignVisits.STAY);
                helper.assertTrue(guest.isRemoved(), "停留届满应退场");
            }
            helper.assertTrue(data.visits.isEmpty(), "最后一名访客退场后完成本趟");
            data = reload(data, level);
            long due = data.nextVisit.get(route);
            helper.assertTrue(due >= START + ForeignVisits.STAY + 15 * ForeignVisits.DAY,
                    "同一势力返乡后至少间隔十五天");
            var second = start(helper, data, host, route, due);
            Resident returning = namedGuest(level, second);
            helper.assertTrue(data.factions.get(route.factionId()).personId().equals(personId),
                    "跨趟人物编号改变");
            helper.assertTrue(returning.getName().getString().equals("GameTest guest"), "应恢复修改后的名字");
            var visits = Chronicle.page(level, host.id(), "外交", personId, Long.MAX_VALUE, 3);
            helper.assertTrue(visits.size() == 2 && visits.getFirst().firstName().equals("GameTest guest")
                            && visits.getLast().firstName().equals(firstName),
                    "按长期人物编号可回看两趟，姓名保留当趟快照，重载不重记");
            var reloaded = Chronicle.testOnlyPageAfterReload(level, host.id(), "外交", personId, Long.MAX_VALUE, 3);
            var shown = Chronicle.forDisplay(level, host.id(), reloaded.getLast(),
                    com.bmf.bmfstown.chronicle.HistoryNames.get(level));
            helper.assertTrue(reloaded.getLast().firstName().equals(firstName)
                    && shown.firstName().equals("GameTest guest") && shown.text().contains("来客：GameTest guest、")
                    && shown.guests().size() == firstRoster.size()
                    && "GameTest guest".equals(data.archivedName(personId, level.registryAccess())),
                    "重载后使用长期访客名和原有队员，旧的到访姓名快照不变");
            helper.assertTrue(Chronicle.page(level, host.id(), "外交", firstGuest.getUUID(), Long.MAX_VALUE, 3).isEmpty(),
                    "具名访客不应再绑定短期实体编号");
            ItemStack item = returning.getInventory().getItem(0);
            helper.assertTrue(item.is(Items.BOOK) && item.getCount() == 4, "应恢复修改后的背包");
            helper.assertTrue(second.remaining().keySet().stream().noneMatch(firstRoster::contains),
                    "第二次出访有新的现场实体，普通成员不沿用上一趟");
            discard(level, second);
        } finally {
            towns.remove(host.id().toString(), null);
        }
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void unloadedGuestsReleaseRouteAtDeadline(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ForeignVisitsData data = data(helper);
        Town host = town(helper);
        plaza(helper, host);
        ForeignVisitsData.Route route = route(data, host);
        var visit = start(helper, data, host, route, START);
        Resident guest = namedGuest(level, visit);
        guest.setCustomName(Component.literal("Unloaded guest"));
        // 用本次测试独有的存档验证卸载钩子使用的交接，再从世界移除整组实体。
        ForeignVisits.checkpointGuest(data, guest);
        CompoundTag ghost = guest.saveWithoutId(new CompoundTag());
        discard(level, visit);
        data = reload(data, level);
        ForeignVisits.expireVisits(data, level, START + ForeignVisits.STAY - 1);
        helper.assertTrue(data.personIsAway(route.factionId()), "卸载本身不能结束正在进行的拜访");
        ForeignVisits.expireVisits(data, level, START + ForeignVisits.STAY);
        helper.assertTrue(!data.personIsAway(route.factionId()), "到期后卸载队伍不能一直占用人物");
        Resident stale = ModEntities.RESIDENT.get().create(level);
        stale.load(ghost);
        ForeignVisits.tickGuest(data, stale, level, START + ForeignVisits.STAY);
        helper.assertTrue(stale.isRemoved(), "旧区块加载后应移除已结束的来访实体");
        var returned = start(helper, data, host, route, data.nextVisit.get(route));
        helper.assertTrue(namedGuest(level, returned).getName().getString().equals("Unloaded guest"),
                "未重新加载旧区块也应接续卸载时的档案");
        discard(level, returned);
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void clockRollbackAndEventRegistration(GameTestHelper helper) {
        ForeignVisitsData data = data(helper);
        Town host = town(helper);
        var route = route(data, host);
        data.nextVisit.put(route, START + 20 * ForeignVisits.DAY);
        data.observeTime(START);
        data = reload(data, helper.getLevel());
        data.observeTime(START - ForeignVisits.DAY);
        helper.assertTrue(data.nextVisit.get(route) == START + 19 * ForeignVisits.DAY, "回拨后应保留剩余等待");
        helper.assertTrue(EventSpecs.of(EventType.FOREIGN_VISIT_ARRIVED).hasPresentation()
                && EventSpecs.of(EventType.FOREIGN_VISIT_DEPARTED).hasPresentation(), "入场与退场表现都要统一登记");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void deadNamedGuestDoesNotReturn(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ForeignVisitsData data = ForeignVisitsData.get(level);
        Town host = town(helper);
        plaza(helper, host);
        var template = data(helper).factions.values().iterator().next();
        var route = new ForeignVisitsData.Route(template.id(), host.id());
        data.factions.put(template.id(), template);
        try {
            var visit = start(helper, data, host, route, START);
            Resident first = namedGuest(level, visit);
            for (UUID member : visit.remaining().keySet()) {
                Resident guest = (Resident) level.getEntity(member);
                var snapshot = ResidentSnapshot.load(guest.getArchive().save());
                helper.assertTrue(template.name().equals(snapshot.foreignOrigin()) && snapshot.townId() == null,
                        "三位访客的快照都应同步同一来处和空镇籍");
            }
            helper.assertTrue(ResidentSnapshot.load(ResidentSnapshot.defaults().save()).foreignOrigin() == null,
                    "普通居民快照不应被标为访客");
            com.bmf.bmfstown.gametest.AcceptedDeathTests.cancelOnly(first, net.neoforged.bus.api.EventPriority.LOWEST,
                    () -> first.hurt(level.damageSources().genericKill(), Float.MAX_VALUE));
            helper.assertTrue(first.getHealth() == 0F && !data.factions.get(route.factionId()).deceased()
                    && visit.remaining().containsKey(first.getUUID()), "取消死亡不得归档或释放活动访客");
            first.setHealth(first.getMaxHealth());
            first.invulnerableTime = 0;
            first.hurt(level.damageSources().genericKill(), Float.MAX_VALUE);
            helper.assertTrue(data.factions.get(route.factionId()).deceased(), "现场死亡必须留在人物档案");
            helper.assertTrue(!visit.remaining().containsKey(first.getUUID()), "死者不能占用出访名额");
            first.discard();
            for (UUID member : Set.copyOf(visit.remaining().keySet())) {
                ForeignVisits.tickGuest(data, (Resident) level.getEntity(member), level, START + ForeignVisits.STAY);
            }
            var next = start(helper, data, host, route, data.nextVisit.get(route));
            helper.assertTrue(!next.remaining().containsValue(true), "下次出访不能复活已故人物");
            helper.assertTrue(Chronicle.page(level, host.id(), "外交", template.personId(), Long.MAX_VALUE, 3).size() == 1,
                    "普通随员接任领队，不能继承已故人物的来访记录");
            discard(level, next);
        } finally {
            data.visits.values().removeIf(visit -> visit.route().equals(route));
            data.factions.remove(template.id());
            data.nextVisit.remove(route);
            data.setDirty();
        }
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void hostCooldownAndSafety(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ForeignVisitsData data = data(helper);
        Town host = town(helper);
        plaza(helper, host);
        var first = route(data, host);
        data.nextVisit.put(first, START);
        for (int x = 0; x < 3; x++) for (int z = 0; z < 3; z++) {
            helper.setBlock(new BlockPos(x, 0, z), Blocks.MAGMA_BLOCK);
        }
        helper.assertTrue(!ForeignVisits.beginVisit(data, level, host, first, START, 1),
                "不能在岩浆块上抵达");
        helper.setBlock(new BlockPos(1, 0, 1), Blocks.STONE);
        helper.assertTrue(ForeignVisits.beginVisit(data, level, host, first, START, 1), "单人来访只需一个安全落脚点");
        var visit = data.visits.values().iterator().next();
        var guest = namedGuest(level, visit);
        helper.assertTrue(guest.getInventory().getItems().stream().anyMatch(i -> i.is(Items.BREAD)), "来访者自带口粮");
        discard(level, visit);
        ForeignVisits.expireVisits(data, level, START + ForeignVisits.STAY);
        var wandering = new ForeignVisitsData.Route(ForeignVisits.WANDERER, host.id());
        helper.assertTrue(!ForeignVisits.beginVisit(data, level, host, wandering, START + ForeignVisits.STAY, 1),
                "另一来源也必须服从接待镇冷却");
        data = reload(data, level);
        helper.assertTrue(ForeignVisits.beginVisit(data, level, host, wandering, data.hostDue.get(host.id()), 1),
                "冷却后流浪者可来访");
        visit = data.visits.values().iterator().next();
        helper.assertTrue(reload(data, level).visits.containsKey(visit.id()) && !visit.remaining().containsValue(true),
                "无籍流浪者存读后仍保留本趟身份，不虚构外镇");
        discard(level, visit);
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void hostileIntentAndPartySampling(GameTestHelper helper) {
        var level = helper.getLevel();
        var data = data(helper);
        var host = town(helper);
        ForeignVisits.warning(data, level, host, true);
        helper.assertTrue(data.alerts.get(host.id()) == -1, "无责任成员在场时只登记意图，不消耗预警");
        data.observeTime(START + 300 * ForeignVisits.DAY);
        data = reload(data, level);
        helper.assertTrue(data.alerts.get(host.id()) == -1, "跨月和重载不能跳过预警");
        data.alerts.put(host.id(), 120);
        ForeignVisits.warning(data, level, host, true);
        helper.assertTrue(data.alerts.get(host.id()) == 72000, "全员离开应留足三个模拟日");
        ForeignVisits.warning(data, level, host, false);
        helper.assertTrue(!data.alerts.containsKey(host.id()), "敌意解除应清除待办");
        var id = new UUID(123, 456);
        var kinds = new java.util.HashSet<Integer>();
        for (int i = 0; i < 50; i++) kinds.add(ForeignVisits.partyKind(id, START + i * ForeignVisits.DAY));
        helper.assertTrue(kinds.size() == 8, "按整天递增的预约不得锁死队伍种类");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void guestSocialIdentityAndDeath(GameTestHelper helper) {
        var level = helper.getLevel();
        var data = ForeignVisitsData.get(level);
        var host = town(helper);
        plaza(helper, host);
        var source = data(helper).factions.values().iterator().next();
        data.factions.put(source.id(), source);
        var route = new ForeignVisitsData.Route(source.id(), host.id());
        var towns = TownSaveData.get(level);
        towns.add(host);
        var overworld = level.getServer().overworld();
        long originalWorldTime = overworld.getDayTime();
        long originalLevelTime = level.getDayTime();
        var faces = FamiliarFaces.get(level);
        long day = Math.max(originalLevelTime / 24000L,
                faces.save(new CompoundTag(), level.registryAccess()).getLong("Day"));
        // 其他夹具可能推进共享水位。先钉住合格的日期再开启访问，否则会把访客立即移出有效窗口。
        long start = day * 24000L + 6000;
        try {
            overworld.setDayTime(start);
            if (level != overworld) level.setDayTime(start);
            var visit = start(helper, data, host, route, start);
            var guest = namedGuest(level, visit);
            Resident companion = (Resident) level.getEntity(visit.remaining().keySet().stream()
                    .filter(id -> !id.equals(guest.getUUID())).findFirst().orElseThrow());
            var local = helper.spawn(ModEntities.RESIDENT.get(), new BlockPos(0, 1, 0));
            local.getIdentity().setTownId(host.id());
            var bonds = Friendships.get(level);
            helper.assertTrue(Friendships.compatible(local, guest), "访问仍有效且具名访客可实际交谈");
            bonds.recordReply(level, guest, local, day, null, null, null);
            bonds.recordReply(level, local, companion, day, null, null, null);
            helper.assertTrue(faces.recentDays(Friendships.Pair.of(local.getUUID(), source.personId()), host.id(), day) == 1,
                    "真实对答以接待镇及具名访客长期身份记熟悉日");
            helper.assertTrue(faces.recentDays(Friendships.Pair.of(local.getUUID(), guest.getUUID()), host.id(), day) == 0
                    && faces.recentDays(Friendships.Pair.of(local.getUUID(), companion.getUUID()), host.id(), day) == 0,
                    "不按临时实体编号记熟悉日，随员也不入账");
            helper.assertTrue(!bonds.record(level, local, companion, day, true), "随员不得升格");
            helper.assertTrue(!ForeignVisits.canSettle(guest) && !ForeignVisits.canSettle(companion),
                    "普通访客和随员均不可招募");
            bonds.record(level, local, guest, day, true);
            bonds.record(level, guest, local, day + 1, true);
            bonds.record(level, local, guest, day + 2, true);
            helper.assertTrue(!ForeignVisits.friends(guest, local), "跨镇交往也不能提前结友");
            bonds.record(level, guest, local, day + 3, true);
            helper.assertTrue(ForeignVisits.friends(guest, local)
                    && !bonds.areFriends(guest.getUUID(), local.getUUID()), "跨镇关系按长期人物身份且不改变镇籍");
            for (UUID id : Set.copyOf(visit.remaining().keySet())) {
                ForeignVisits.tickGuest(data, (Resident) level.getEntity(id), level, visit.endsAt());
            }
            var next = start(helper, data, host, route, data.nextVisit.get(route));
            var returning = namedGuest(level, next);
            helper.assertTrue(ForeignVisits.friends(returning, local) && returning.getIdentity().townId() == null,
                    "更换实体后仍可探友，无本地管理权限");
            returning.hurt(level.damageSources().genericKill(), Float.MAX_VALUE);
            helper.assertTrue(local.getMemoryState().hasExperience("loss:" + source.personId()),
                    "当场获知死讯按长期身份铭记");
            ForeignVisits.onGuestDeath(returning);
            helper.assertTrue(data.factions.get(source.id()).deceased() && !data.personIsAway(source.id()),
                    "在访死亡只结束一次");
        } finally {
            overworld.setDayTime(originalWorldTime);
            if (level != overworld) level.setDayTime(originalLevelTime);
            for (var visit : List.copyOf(data.visits.values())) if (visit.route().equals(route)) {
                discard(level, visit);
                data.visits.remove(visit.id());
            }
            data.nextVisit.remove(route);
            data.hostDue.remove(host.id());
            data.factions.remove(source.id());
            towns.remove(host.id().toString(), null);
            data.setDirty();
        }
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void guestBooksAreClosedByDefault(GameTestHelper helper) {
        ItemStack stack = new ItemStack(com.bmf.bmfstown.ModItems.FINISHED_BOOK.get());
        helper.assertTrue(!GuestStay.idle(stack) && !GuestStay.idle(new ItemStack(Items.BOOK)), "未知书拒绝");
        var key = com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get();
        stack.set(key, com.bmf.bmfstown.book.BookContent.startWriting(UUID.randomUUID(), "Test",
                new com.bmf.bmfstown.book.BookDraft.Unlock("test"), 1).withProgressAdded(1));
        helper.assertTrue(!GuestStay.idle(stack), "解锁书不允许带走");
        stack.set(key, com.bmf.bmfstown.book.BookContent.startWriting(UUID.randomUUID(), "Test",
                new com.bmf.bmfstown.book.BookDraft.Perk("test","test",0,0), 1).withProgressAdded(1));
        helper.assertTrue(!GuestStay.idle(stack), "技能或秘传书不允许带走");
        var idle = com.bmf.bmfstown.book.BookContent.startWriting(UUID.randomUUID(), "Test",
                new com.bmf.bmfstown.book.BookDraft.Idle(123), 1);
        stack.set(key, idle);
        helper.assertTrue(!GuestStay.idle(stack), "未完成的书稿不允许带走");
        stack.set(key, idle.withProgressAdded(1));
        helper.assertTrue(GuestStay.idle(stack), "完成的闲书可交换");
        helper.succeed();
    }

    private static net.neoforged.neoforge.common.util.FakePlayer viewer(ServerLevel level, BlockPos pos) {
        var player = new net.neoforged.neoforge.common.util.FakePlayer(level,
                new com.mojang.authlib.GameProfile(UUID.randomUUID(), "VisitAudit"));
        player.setPos(pos.getBottomCenter());
        return player;
    }

    @GameTest(template = TEMPLATE)
    public static void soloExileSettlementAndReadOnlyBag(GameTestHelper helper) {
        var level = helper.getLevel();
        var data = ForeignVisitsData.get(level);
        Town host = town(helper);
        plaza(helper, host);
        var source = data(helper).factions.values().iterator().next();
        data.factions.put(source.id(), source);
        var route = new ForeignVisitsData.Route(source.id(), host.id());
        var geo = new ForeignGeography(host.dimension(), host.min().getX()+3000, host.min().getZ(), List.of(), List.of());
        var place = new ForeignWorld.Place(source.id(), geo, 0, 0, 0, 0);
        place.fallen = true;
        data.world.places.put(source.id(), place);
        var towns = TownSaveData.get(level);
        towns.add(host);
        long now = level.getServer().overworld().getDayTime();
        data.nextVisit.put(route, now);
        try {
            helper.assertTrue(!ForeignVisits.beginVisit(data, level, host, route, now, 3), "覆灭后不再发出商队");
            helper.assertTrue(ForeignVisits.beginVisit(data, level, host, route, now, 1), "流亡者可单独抵达");
            var visit = data.visits.values().stream().filter(v -> v.route().equals(route)).findFirst().orElseThrow();
            var guest = namedGuest(level, visit);
            var player = viewer(level, guest.blockPosition());
            var menu = new com.bmf.bmfstown.menu.ResidentMenu(1, player.getInventory(), guest);
            guest.getInventory().setItem(4, new ItemStack(Items.DIAMOND, 3));
            int index = com.bmf.bmfstown.menu.ResidentMenu.BAG_START + 4;
            menu.clicked(index, 0, net.minecraft.world.inventory.ClickType.PICKUP, player);
            menu.clicked(index, 0, net.minecraft.world.inventory.ClickType.SWAP, player);
            helper.assertTrue(menu.quickMoveStack(player, index).isEmpty() && menu.getCarried().isEmpty()
                    && guest.getInventory().getItem(4).getCount() == 3, "访客背包无法拿取或快速转移");
            host.addMember(UUID.randomUUID(), "Owner");
            helper.assertTrue(ForeignVisits.canSettle(guest) && !ForeignVisits.settle(player, guest),
                    "无权者不能批准定居");
            host.addMember(player.getUUID(), "Staff");
            helper.assertTrue(ForeignVisits.settle(player, guest) && !ForeignVisits.settle(player, guest),
                    "同一申请只能批准一次");
            var local = (Resident)level.getEntity(source.personId());
            helper.assertTrue(guest.isRemoved() && local != null && local.getIdentity().townId().equals(host.id())
                    && !local.getIdentity().isForeignVisitor() && local.getInventory().getItem(4).getCount() == 3
                    && !data.personIsAway(source.id()) && ForeignWorld.absent(data, source.id())
                    && !ForeignWorld.exileAvailable(reload(data, level), host, source.id()), "原籍履历随定居者保留且不再重刷");
            local.discard();
        } finally {
            for (var visit : List.copyOf(data.visits.values())) if (visit.route().equals(route)) {
                discard(level, visit);
                data.visits.remove(visit.id());
            }
            data.nextVisit.remove(route);
            data.hostDue.remove(host.id());
            data.world.places.remove(source.id());
            data.factions.remove(source.id());
            towns.remove(host.id().toString(), null);
            data.setDirty();
        }
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void scholarVisitReadsAndWrites(GameTestHelper helper) {
        var level = helper.getLevel();
        var host = town(helper);
        plaza(helper, host);
        var zone = new TownZone(UUID.randomUUID(), "Library", host.min(), host.max());
        host.addZone(TownWandMode.WORK, zone);
        var towns = TownSaveData.get(level);
        towns.add(host);
        var pos = new BlockPos(1, 1, 1);
        helper.setBlock(pos, Blocks.CHISELED_BOOKSHELF);
        var shelf = (net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity)level.getBlockEntity(helper.absolutePos(pos));
        var sample = new ItemStack(com.bmf.bmfstown.ModItems.FINISHED_BOOK.get());
        var key = com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get();
        var idle = com.bmf.bmfstown.book.BookContent.startWriting(host.id(), "Test",
                new com.bmf.bmfstown.book.BookDraft.Idle(1234), 1).withProgressAdded(1);
        sample.set(key, idle);
        shelf.setItem(0, sample);
        var guest = helper.spawn(ModEntities.RESIDENT.get(), new BlockPos(1, 1, 0));
        guest.getIdentity().setProfession(com.bmf.bmfstown.entity.profile.ProfessionType.SCHOLAR);
        guest.getIdentity().markForeignVisit(UUID.randomUUID(), host.id());
        var player = viewer(level, guest.blockPosition());
        try {
            var state = new CompoundTag();
            guest.tickCount = 200;
            helper.assertTrue(!GuestStay.study(level, guest, host, state), "默认不开放");
            helper.assertTrue(ForeignVisits.setLibraryOpen(player, host.id(), true)
                    && reload(ForeignVisitsData.get(level), level).libraries.contains(host.id()), "图书馆开关须持久");
            for (int i=0; i<29; i++) GuestStay.study(level, guest, host, state);
            helper.assertTrue(!guest.getKnowledge().hasReadSeed(1234L), "不提前学成");
            GuestStay.study(level, guest, host, state);
            helper.assertTrue(guest.getKnowledge().hasReadSeed(1234L) && !state.getBoolean("Applied"), "读完不等于写完");
            for (int i=0; i<60; i++) GuestStay.study(level, guest, host, state);
            helper.assertTrue(state.getBoolean("Applied") && GuestStay.idle(shelf.getItem(0))
                    && !shelf.getItem(0).get(key).equals(idle)
                    && guest.getInventory().getItems().stream().anyMatch(i -> idle.equals(i.get(key))), "留下一册新作，带走读过的闲书");
            helper.assertTrue(!GuestStay.study(level, guest, host, state) && guest.getKnowledge().totalBooksRead()==1,
                    "同次活动不能重复结算");
        } finally {
            ForeignVisits.setLibraryOpen(player, host.id(), false);
            towns.remove(host.id().toString(), null);
        }
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void visitorBedIsTemporary(GameTestHelper helper) {
        var level = helper.getLevel();
        var host = town(helper);
        plaza(helper, host);
        TownSaveData.get(level).add(host);
        UUID owner=UUID.randomUUID();host.addMember(owner,"Host");
        try {
        var zone = new TownZone(UUID.randomUUID(), "Beds", host.min(), host.max());
        host.addZone(TownWandMode.HOUSING, zone);
        var head = helper.absolutePos(new BlockPos(1, 1, 1));
        var bed = Blocks.WHITE_BED.defaultBlockState().setValue(net.minecraft.world.level.block.BedBlock.FACING,
                net.minecraft.core.Direction.NORTH);
        var part = net.minecraft.world.level.block.BedBlock.PART;
        int flags = net.minecraft.world.level.block.Block.UPDATE_CLIENTS | net.minecraft.world.level.block.Block.UPDATE_KNOWN_SHAPE;
        level.setBlock(head.south(), bed.setValue(part, net.minecraft.world.level.block.state.properties.BedPart.FOOT), flags);
        level.setBlock(head, bed.setValue(part, net.minecraft.world.level.block.state.properties.BedPart.HEAD), flags);
        var guest = helper.spawn(ModEntities.RESIDENT.get(), new BlockPos(0, 1, 1));
        guest.getIdentity().markForeignVisit(UUID.randomUUID(), host.id());
        var local = helper.spawn(ModEntities.RESIDENT.get(), new BlockPos(2, 1, 1));
        local.getIdentity().setTownId(host.id());TownResidentDirectory.observe(local);
        helper.assertTrue(TownHousing.change(level,host,owner,TownHousing.view(level,host).revision(),java.util.List.of(local.getUUID()),zone.id(),null).changed()==1,"authoritative housing change");
        GuestStay.findBed(level, guest, host);
        helper.assertTrue(!guest.isSleeping(), "未躺下的已分房住户也要预留床位");
        helper.assertTrue(TownHousing.change(level,host,owner,TownHousing.view(level,host).revision(),java.util.List.of(local.getUUID()),null,null).changed()==1,"authoritative housing change");
        local.startSleeping(head);
        GuestStay.findBed(level, guest, host);
        helper.assertTrue(!guest.isSleeping() && local.isSleeping(), "不得挤走已睡下的住户");
        local.stopSleeping();
        GuestStay.findBed(level, guest, host);
        helper.assertTrue(guest.isSleeping() && guest.getIdentity().housingZoneId() == null, "仅临时使用空床");
        helper.assertTrue(!GuestStay.yieldBed(level, guest, host), "没有等待的本地住户可继续睡");
        helper.assertTrue(TownHousing.change(level,host,owner,TownHousing.view(level,host).revision(),java.util.List.of(local.getUUID()),zone.id(),null).changed()==1,"authoritative housing change");
        helper.assertTrue(GuestStay.yieldBed(level, guest, host), "住户回来后应让床");
        GuestStay.release(guest);
        helper.assertTrue(!guest.isSleeping() && !HousingZones.isBedOccupied(level, head)
                && !level.getBlockState(head).getValue(net.minecraft.world.level.block.BedBlock.OCCUPIED), "离场释放床位");
        var otherHead=head.east();
        level.setBlock(otherHead.south(),bed.setValue(part,net.minecraft.world.level.block.state.properties.BedPart.FOOT),flags);
        level.setBlock(otherHead,bed.setValue(part,net.minecraft.world.level.block.state.properties.BedPart.HEAD),flags);
        local.startSleeping(otherHead);
        guest.setPos(helper.absolutePos(new BlockPos(0,1,1)).getBottomCenter());
        GuestStay.findBed(level,guest,host);
        helper.assertTrue(guest.getSleepingPos().filter(head::equals).isPresent() && local.isSleeping(),
                "两张床中住户已睡一张；另一张空床不能重复扣除");
        GuestStay.release(guest);local.stopSleeping();
        } finally { TownMembership.disband(level,host.id()); }
        helper.succeed();
    }

    @GameTest(template = TEMPLATE, batch = "visitor_warning")
    public static void visitorWarningRequiresHost(GameTestHelper helper) {
        var level = helper.getLevel();
        var host = town(helper);
        var data = data(helper);
        var passer = viewer(level, host.min().above());
        var member = new net.neoforged.neoforge.common.util.FakePlayer(level,
                new com.mojang.authlib.GameProfile(UUID.randomUUID(), "HostMember")) {
            int warnings;
            @Override public void displayClientMessage(Component message, boolean overlay) {
                if (message.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents text
                        && text.getKey().equals("town.bmfstown.foreign.warning")) warnings++;
            }
        };
        member.setPos(host.min().above().getBottomCenter());
        try {
            level.addNewPlayer(passer);
            ForeignVisits.warning(data, level, host, true);
            helper.assertTrue(data.alerts.get(host.id()) == -1, "仅有无关玩家路过不能消耗预警");
            host.setOwnerId(member.getUUID());
        host.addMember(member.getUUID(),"registered");
            level.addNewPlayer(member);
            ForeignVisits.warning(data, level, host, true);
            helper.assertTrue(member.warnings == 1 && data.alerts.get(host.id()) == 72000, "责任人首次回镇预警一次");
            ForeignVisits.warning(data, level, host, true);
            helper.assertTrue(data.alerts.get(host.id()) == 71960, "每轮只扣实际模拟刻");
            member.setPos(host.min().offset(10, 1, 0).getBottomCenter());
            ForeignVisits.warning(data, level, host, true);
            member.setPos(host.min().above().getBottomCenter());
            data = reload(data, level);
            ForeignVisits.warning(data, level, host, true);
            helper.assertTrue(member.warnings == 1 && data.alerts.get(host.id()) == 71960, "跨界和重载不重复提示");
            for (int i = 1; i < 1800; i++) ForeignVisits.warning(data, level, host, true);
            helper.assertTrue(data.alerts.get(host.id()) == 0 && data.visits.isEmpty(), "期满不实施未定义的袭扰");
        } finally {
            level.removePlayerImmediately(member, Entity.RemovalReason.DISCARDED);
            level.removePlayerImmediately(passer, Entity.RemovalReason.DISCARDED);
        }
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void threeRoutesTwoInSameSeasonUseStableWindows(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ForeignVisitsData data = new ForeignVisitsData();
        UUID firstSource = sourceWithSeason(1, 0);
        UUID secondSource = sourceWithSeason(1, 1);
        UUID thirdSource = sourceWithSeason(2, 0);
        addFaction(data, level, firstSource, "Same A");
        addFaction(data, level, secondSource, "Same B");
        addFaction(data, level, thirdSource, "Other");
        Town host = townWithId(helper, UUID.randomUUID());
        plaza(helper, host);
        ForeignVisits.schedule(data, level, List.of(host), START);
        long epoch = com.bmf.bmfstown.calendar.TownCalendar.get(level).epochDay(level);
        long nowDay = Math.floorDiv(START, ForeignVisits.DAY);
        int year = ForeignCalendar.yearOf(epoch, nowDay);
        var view = ForeignCalendar.view(data, level, host, START);
        helper.assertTrue(view.state() == ForeignCalendar.State.SCHEDULED && view.entries().size() == 3,
                "三条商路都应有稳定年度窗口");
        long sameSeason = view.entries().stream().filter(e -> e.season() == 1).count();
        helper.assertTrue(sameSeason == 2 && view.entries().stream().anyMatch(e -> e.season() == 2),
                "两条同季商路不得被合并或排他");
        helper.assertTrue(view.entries().stream().allMatch(e -> e.season() == ForeignCalendar.seasonFor(e.sourceId())),
                "外镇惯常季节只由源 UUID 决定");
        int before = data.calendar.size();
        ForeignVisits.schedule(data, level, List.of(host), START);
        helper.assertTrue(data.calendar.size() == before, "同一纪年不得重复建年度预约");
        helper.assertTrue(data.calendar.keySet().stream().allMatch(k -> k.year() == year),
                "年度唯一键以接待镇+出访镇+纪年为键");
        UUID hostA = hostWithStagger(3, 0);
        UUID hostB = hostWithStagger(11, 1);
        var winA = ForeignCalendar.window(epoch, firstSource, hostA, year);
        var winB = ForeignCalendar.window(epoch, firstSource, hostB, year);
        helper.assertTrue(winA.season() == winB.season() && winA.dayOfSeason() == 3 && winB.dayOfSeason() == 11
                        && winA.startDay() + 8 == winB.startDay(),
                "不同接待镇应在同一季节错开不同日期");
        helper.assertTrue(winA.startDay() == ForeignCalendar.window(epoch, firstSource, hostA, year).startDay()
                        && ForeignCalendar.seasonFor(firstSource) == ForeignCalendar.seasonFor(firstSource),
                "窗口与惯常季节跨重载稳定");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void legacyAppointmentMigratesOnceWithoutCooldownStack(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ForeignVisitsData data = data(helper);
        Town host = town(helper);
        plaza(helper, host);
        var route = route(data, host);
        long endsAt = START + ForeignVisits.STAY;
        long legacyDue = endsAt + 17 * ForeignVisits.DAY;
        UUID visitId = UUID.randomUUID();
        UUID member = UUID.randomUUID();
        data.nextVisit.put(route, legacyDue);
        data.hostDue.put(host.id(), legacyDue);
        data.visits.put(visitId, new ForeignVisitsData.Visit(visitId, route, endsAt,
                new LinkedHashMap<>(Map.of(member, true))));
        ForeignVisits.schedule(data, level, List.of(host), START);
        helper.assertTrue(data.visits.get(visitId).endsAt() == endsAt && data.nextVisit.get(route) == legacyDue
                        && data.hostDue.get(host.id()) == legacyDue,
                "在途与合法旧预约应原样保留，旧冷却不叠加");
        var appointment = data.pendingAppointment(route);
        helper.assertTrue(appointment != null && appointment.legacy() && appointment.due() == legacyDue,
                "旧预约只迁移一次且不重新抽日期");
        int entries = data.calendar.size();
        ForeignVisits.schedule(data, level, List.of(host), START);
        helper.assertTrue(data.calendar.size() == entries && data.nextVisit.get(route) == legacyDue,
                "重复排期不得叠加预约或冷却");
        var reloaded = reload(data, level);
        ForeignVisits.schedule(reloaded, level, List.of(host), START);
        helper.assertTrue(reloaded.nextVisit.get(route) == legacyDue
                        && reloaded.calendar.size() == entries
                        && reloaded.visits.get(visitId).endsAt() == endsAt,
                "重载后迁移结果与在途单保持稳定");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void retryLandingFailureAndOccupiedLeaderDoNotReroll(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ForeignVisitsData data = new ForeignVisitsData();
        UUID firstSource = new UUID(0x100L, 1L);
        UUID secondSource = new UUID(0x200L, 2L);
        addFaction(data, level, firstSource, "First");
        addFaction(data, level, secondSource, "Second");
        Town host = townWithId(helper, UUID.randomUUID());
        plaza(helper, host);
        var first = new ForeignVisitsData.Route(firstSource, host.id());
        var second = new ForeignVisitsData.Route(secondSource, host.id());
        data.nextVisit.put(first, START);
        data.nextVisit.put(second, START);
        data.hostDue.put(host.id(), START);
        for (int x = 0; x < 3; x++) for (int z = 0; z < 3; z++) {
            helper.setBlock(new BlockPos(x, 0, z), Blocks.MAGMA_BLOCK);
        }
        // 玩家留在广场附近触发排期，但不占住恢复后的落脚格。
        var player = viewer(level, host.min().offset(5, 1, 0));
        level.addNewPlayer(player);
        try {
            ForeignVisits.schedule(data, level, List.of(host), START);
            var firstAp = data.pendingAppointment(first);
            var secondAp = data.pendingAppointment(second);
            helper.assertTrue(firstAp.state() == ForeignCalendar.State.LANDING_FAILED
                            && secondAp.state() == ForeignCalendar.State.SCHEDULED
                            && data.nextVisit.get(first) == START && data.nextVisit.get(second) == START,
                    "落脚失败后重试同一预约，不重抽也不切换另一条商路");
            long firstDue = firstAp.due();
            ForeignVisits.schedule(data, level, List.of(host), START);
            helper.assertTrue(data.pendingAppointment(first).due() == firstDue
                            && data.pendingAppointment(second).state() == ForeignCalendar.State.SCHEDULED,
                    "连续重试仍锁定原来源与窗口");
            // 让第一名领队在外，即使广场恢复也只能等待同一领队，不得改派别人。
            UUID blocker = UUID.randomUUID();
            data.visits.put(blocker, new ForeignVisitsData.Visit(blocker,
                    new ForeignVisitsData.Route(firstSource, UUID.randomUUID()),
                    START + ForeignVisits.STAY,
                    new LinkedHashMap<>(Map.of(UUID.randomUUID(), true))));
            helper.setBlock(new BlockPos(1, 0, 1), Blocks.STONE);
            helper.setBlock(new BlockPos(0, 0, 0), Blocks.STONE);
            helper.setBlock(new BlockPos(2, 0, 2), Blocks.STONE);
            ForeignVisits.schedule(data, level, List.of(host), START);
            helper.assertTrue(data.pendingAppointment(first).due() == firstDue
                            && data.visits.values().stream().anyMatch(v -> v.route().equals(second))
                            && data.visits.values().stream().noneMatch(v -> v.route().equals(first)),
                    "同领队被占时继续等待原预约，但不得阻塞其他已到期商路");
        } finally {
            for (var visit : data.visits.values()) discard(level, visit);
            level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
        }
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void calendarViewStatesAreReadOnlyAndDoNotLeakUnknown(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Town host = town(helper);
        ForeignVisitsData data = new ForeignVisitsData();
        var view = ForeignCalendar.view(data, level, host, START);
        helper.assertTrue(view.state() == ForeignCalendar.State.NO_PLAZA && view.entries().isEmpty(),
                "无广场必须投影为无广场状态");
        plaza(helper, host);
        view = ForeignCalendar.view(data, level, host, START);
        helper.assertTrue(view.state() == ForeignCalendar.State.NO_ROUTE && view.entries().isEmpty()
                && view.readOnly(), "无商路投影为无商路且保持只读");
        var source = sourceWithSeason(0);
        addFaction(data, level, source, "Visible");
        data.nextVisit.put(new ForeignVisitsData.Route(source, host.id()), START);
        ForeignVisits.schedule(data, level, List.of(host), START);
        view = ForeignCalendar.view(data, level, host, START + 2 * ForeignVisits.DAY);
        helper.assertTrue(view.state() == ForeignCalendar.State.OVERDUE && view.entries().size() == 1,
                "错过窗口应显示逾期");
        try {
            view.entries().add(view.entries().getFirst());
            helper.fail("CalendarView 必须只读");
        } catch (UnsupportedOperationException expected) {
            // immutable projection
        }
        data.world.chronicle.years = 50;
        view = ForeignCalendar.view(data, level, host, START);
        helper.assertTrue(view.state() == ForeignCalendar.State.SIMULATING && view.entries().isEmpty(),
                "推演中不投影任何商路窗口");
        data.world.chronicle.years = 0;
        UUID hidden = UUID.randomUUID();
        data.factions.put(hidden, new ForeignVisitsData.Faction(hidden, "Hidden", UUID.randomUUID(),
                new CompoundTag(), false));
        data.world.places.put(hidden, new ForeignWorld.Place(hidden,
                new ForeignGeography(host.dimension(), host.min().getX() + 3000, host.min().getZ(),
                        List.of(), List.of()), 0, 0, 8, 0));
        view = ForeignCalendar.view(data, level, host, START);
        helper.assertTrue(view.entries().stream().noneMatch(e -> e.sourceId().equals(hidden))
                        && view.entries().size() == 1,
                "未知外镇及未知原因不得泄漏到外交日历");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void diplomacyCalendarPageSortsKnownRoutesAndPromptsStates(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Town host = town(helper);
        plaza(helper, host);
        ForeignVisitsData data = new ForeignVisitsData();
        List<UUID> sources = new java.util.ArrayList<>();
        for (int i = 0; i < 13; i++) {
            UUID source = sourceWithSeason(i % 4, i);
            dataWithPlace(data, level, host, source, 8, false);
            sources.add(source);
        }
        UUID hidden = UUID.randomUUID();
        addFaction(data, level, hidden, "HiddenCalendarTown");
        data.world.places.put(hidden, new ForeignWorld.Place(hidden,
                new ForeignGeography(host.dimension(), host.min().getX() + 3000, host.min().getZ(),
                        List.of(), List.of()), 0, 0, 8, 0));
        var first = ForeignDiplomacy.calendarPage(data, level, host, 0, START);
        var expectedIds = ForeignCalendar.view(data, level, host, START).entries().stream()
                .filter(entry -> data.factions.containsKey(entry.sourceId())
                        && ForeignWorld.known(data, host, entry.sourceId()))
                .sorted(java.util.Comparator.comparingLong(ForeignCalendar.Entry::startDay)
                        .thenComparing(ForeignCalendar.Entry::sourceId))
                .map(ForeignCalendar.Entry::sourceId).toList();
        int pageSize = 12;
        int expectedPages = Math.max(1, Math.ceilDiv(expectedIds.size(), pageSize));
        List<UUID> actualIds = new java.util.ArrayList<>();
        int routeShape = 0;
        boolean pageSizes = !expectedIds.isEmpty() && first.totalPages() == expectedPages;
        boolean hiddenLeaked = false;
        for (int page = 0; page < expectedPages; page++) {
            var result = ForeignDiplomacy.calendarPage(data, level, host, page, START);
            pageSizes &= result.entries().size()
                    == Math.min(pageSize, expectedIds.size() - page * pageSize);
            for (var entry : result.entries()) {
                actualIds.add(entry.id());
                if (entry.id().equals(hidden)
                        || entry.name().contains("HiddenCalendarTown")
                        || entry.line().getString().contains("HiddenCalendarTown")) hiddenLeaked = true;
                if (entry.line().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents text
                        && text.getKey().equals("diplomacy.bmfstown.calendar.route.named")
                        && text.getArgs().length == 5) routeShape++;
            }
        }
        helper.assertTrue(pageSizes && actualIds.equals(expectedIds) && routeShape == expectedIds.size(),
                "季历视图按已知商路预计日期排序分页，并显示来源、季节、日期、剩余天数与状态");
        helper.assertTrue(!hiddenLeaked, "季历视图不泄漏未知外镇");
        UUID source = sources.getFirst();
        long epoch = com.bmf.bmfstown.calendar.TownCalendar.get(level).epochDay(level);
        int year = ForeignCalendar.yearOf(epoch, Math.floorDiv(START, ForeignCalendar.DAY));
        var window = ForeignCalendar.window(epoch, source, host.id(), year);
        var key = new ForeignCalendar.Key(host.id(), source, year);
        data.calendar.put(key, new ForeignCalendar.Appointment(key, window.season(), window.dayOfSeason(),
                window.startDay(), window.endDay(), window.startTick(), ForeignCalendar.State.LANDING_FAILED, false));
        var failed = ForeignDiplomacy.calendarPage(data, level, host, 0, START);
        var failedRow = failed.entries().stream().filter(entry -> entry.id().equals(source)).findFirst().orElseThrow();
        String failedText = Component.translatable("diplomacy.bmfstown.calendar.status.landing_failed").getString();
        helper.assertTrue(failedRow.line().getString().contains(failedText),
                "落脚失败在季历行中明确提示检查广场");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void annualVisitDeduplicatesAcrossYearAndRollback(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ForeignVisitsData data = data(helper);
        Town host = town(helper);
        plaza(helper, host);
        var route = route(data, host);
        long epoch = com.bmf.bmfstown.calendar.TownCalendar.get(level).epochDay(level);
        long nowDay = Math.floorDiv(START, ForeignVisits.DAY);
        int year = ForeignCalendar.yearOf(epoch, nowDay);
        var first = start(helper, data, host, route, START);
        long nextDue = data.nextVisit.get(route);
        var expected = ForeignCalendar.window(epoch, route.factionId(), host.id(), year + 1);
        helper.assertTrue(nextDue == expected.startTick()
                        && data.calendar.get(new ForeignCalendar.Key(host.id(), route.factionId(), year))
                                .state() == ForeignCalendar.State.ARRIVED,
                "真实到访后本年纪年封存，下一访在次年惯常季节窗口");
        discard(level, first);
        ForeignVisits.expireVisits(data, level, START + ForeignVisits.STAY);
        data.observeTime(START + ForeignVisits.STAY);
        data = reload(data, level);
        data.observeTime(START);
        helper.assertTrue(data.nextVisit.get(route) == nextDue, "回拨不得挪动绝对年历窗口");
        helper.assertTrue(!ForeignVisits.beginVisit(data, level, host, route, START),
                "回拨到已到访年份不得重复刷出同一纪年");
        helper.assertTrue(data.visits.isEmpty(), "回拨后没有叠刷现场名单");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void wandererKeepsIndependentRhythmAndDoesNotConsumeRoute(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ForeignVisitsData data = new ForeignVisitsData();
        addFaction(data, level, new UUID(0x300L, 3L), "Route");
        Town host = townWithId(helper, hostWithPartyKindZero(START));
        plaza(helper, host);
        var route = route(data, host);
        long annualDue = START + 200 * ForeignVisits.DAY;
        data.nextVisit.put(route, annualDue);
        data.hostDue.put(host.id(), START);
        data.wandererDue.put(host.id(), START);
        var player = viewer(level, host.min().above());
        level.addNewPlayer(player);
        try {
            ForeignVisits.schedule(data, level, List.of(host), START);
            helper.assertTrue(data.nextVisit.get(route) == annualDue,
                    "独行客不占用年度商路预约");
            helper.assertTrue(data.calendar.get(new ForeignCalendar.Key(host.id(), route.factionId(),
                            ForeignCalendar.yearOf(com.bmf.bmfstown.calendar.TownCalendar.get(level).epochDay(level),
                                    Math.floorDiv(annualDue, ForeignVisits.DAY)))).state()
                            == ForeignCalendar.State.SCHEDULED,
                    "独行客不封存年度商路纪年");
            helper.assertTrue(data.visits.values().stream().anyMatch(v ->
                            ForeignVisits.WANDERER.equals(v.route().factionId())),
                    "独行客按独立节奏出现");
            long nextWanderer = data.wandererDue.get(host.id());
            helper.assertTrue(nextWanderer >= START + ForeignVisits.STAY + 15 * ForeignVisits.DAY
                            && nextWanderer <= START + ForeignVisits.STAY + 25 * ForeignVisits.DAY,
                    "独行客保留原随机间隔频率");
        } finally {
            for (var visit : List.copyOf(data.visits.values())) discard(level, visit);
            level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
        }
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void noPlazaKeepsReservationAndRetriesOriginalSource(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ForeignVisitsData data = new ForeignVisitsData();
        UUID source = sourceWithSeason(1, 9);
        addFaction(data, level, source, "Original");
        Town host = townWithId(helper, UUID.randomUUID());
        plaza(helper, host);
        var plazaZone = host.zones(TownWandMode.PLAZA).getFirst();
        var route = new ForeignVisitsData.Route(source, host.id());
        ForeignVisits.schedule(data, level, List.of(host), START);
        long due = data.nextVisit.get(route);
        var booked = data.pendingAppointment(route);
        helper.assertTrue(booked != null && booked.state() == ForeignCalendar.State.SCHEDULED,
                "先形成合法年度预约");
        host.zonesForWrite(TownWandMode.PLAZA).clear();
        ForeignVisits.schedule(data, level, List.of(host), due);
        helper.assertTrue(data.nextVisit.get(route) == due && data.pendingAppointment(route) != null
                        && data.pendingAppointment(route).due() == due && data.visits.isEmpty(),
                "暂时无广场不等于解散，必须保留仍在镇的预约");
        var player = viewer(level, host.min().above());
        level.addNewPlayer(player);
        try {
            host.addZone(TownWandMode.PLAZA, plazaZone);
            ForeignVisits.schedule(data, level, List.of(host), due);
            helper.assertTrue(data.visits.values().stream().anyMatch(v -> v.route().equals(route)),
                    "广场恢复后应重试原来源与窗口");
        } finally {
            for (var visit : List.copyOf(data.visits.values())) discard(level, visit);
            level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
        }
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void annualVisitUsesPopulationNotRandomSoloAndSmallTownStillTrades(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Town host = townWithId(helper, UUID.randomUUID());
        plaza(helper, host);
        var player = viewer(level, host.min().above());
        level.addNewPlayer(player);
        ForeignVisitsData ample = dataWithPlace(level, host, sourceWithSeason(0, 11), 4, false);
        var ampleRoute = route(ample, host);
        ample.nextVisit.put(ampleRoute, START);
        ForeignVisitsData small = dataWithPlace(level, host, sourceWithSeason(2, 13), 2, false);
        var smallRoute = route(small, host);
        small.nextVisit.put(smallRoute, START);
        try {
            ForeignVisits.schedule(ample, level, List.of(host), START);
            var full = ample.visits.values().stream().filter(v -> v.route().equals(ampleRoute)).findFirst().orElse(null);
            helper.assertTrue(full != null && full.remaining().size() == 3,
                    "人口足够的年度到期固定为正常三人商队，不随机退化成独行客");
            if (full != null) discard(level, full);
            ForeignVisits.schedule(small, level, List.of(host), START);
            var solo = small.visits.values().stream().filter(v -> v.route().equals(smallRoute)).findFirst().orElse(null);
            helper.assertTrue(solo != null && solo.remaining().size() == 1
                            && solo.route().factionId().equals(smallRoute.factionId())
                            && !ForeignVisits.WANDERER.equals(solo.route().factionId()),
                    "只能派一人的小镇仍是该外镇的真实年度贸易");
            helper.assertTrue(small.calendar.values().stream().anyMatch(ap -> ap.key().sourceId().equals(smallRoute.factionId())
                            && ap.state() == ForeignCalendar.State.ARRIVED),
                    "真实单人年度贸易仍封存本纪年");
        } finally {
            for (var visit : List.copyOf(ample.visits.values())) discard(level, visit);
            for (var visit : List.copyOf(small.visits.values())) discard(level, visit);
            level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
        }
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void exileHasSeparateRhythmAndDoesNotOccupyAnnual(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Town host = townWithId(helper, UUID.randomUUID());
        plaza(helper, host);
        UUID source = sourceWithSeason(2, 23);
        ForeignVisitsData data = dataWithPlace(level, host, source, 2, true);
        var route = new ForeignVisitsData.Route(source, host.id());
        data.nextVisit.put(route, START);
        var player = viewer(level, host.min().above());
        level.addNewPlayer(player);
        try {
            ForeignVisits.schedule(data, level, List.of(host), START);
            helper.assertTrue(!data.nextVisit.containsKey(route)
                            && data.calendar.keySet().stream().noneMatch(k -> k.sourceId().equals(source)),
                    "流亡不占年度商路与年历");
            long after = START + 40 * ForeignVisits.DAY;
            ForeignVisits.schedule(data, level, List.of(host), after);
            var exile = data.visits.values().stream().filter(v -> v.route().equals(route)).findFirst().orElse(null);
            helper.assertTrue(exile != null && exile.remaining().size() == 1
                            && exile.route().factionId().equals(source)
                            && !ForeignVisits.WANDERER.equals(exile.route().factionId()),
                    "流亡按单独节奏抵达，不写成独行客或年度商队");
            helper.assertTrue(!data.nextVisit.containsKey(route)
                            && data.calendar.keySet().stream().noneMatch(k -> k.sourceId().equals(source)),
                    "流亡到访后仍不占用年度预约");
        } finally {
            for (var visit : List.copyOf(data.visits.values())) discard(level, visit);
            level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
        }
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void legacyHostCooldownDoesNotDoubleRestrictAnnual(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ForeignVisitsData data = data(helper);
        Town host = town(helper);
        plaza(helper, host);
        var route = route(data, host);
        data.nextVisit.put(route, START);
        data.hostDue.put(host.id(), START + 90 * ForeignVisits.DAY);
        var player = viewer(level, host.min().above());
        level.addNewPlayer(player);
        try {
            ForeignVisits.schedule(data, level, List.of(host), START);
            var visit = data.visits.values().stream().filter(v -> v.route().equals(route)).findFirst().orElse(null);
            helper.assertTrue(visit != null && visit.remaining().size() == 3,
                    "旧 hostDue 冷却不得再次限制已到期的年度商路");
        } finally {
            for (var visit : List.copyOf(data.visits.values())) discard(level, visit);
            level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
        }
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void completedCalendarUsesBoundedHighWaterAndKeepsPending(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ForeignVisitsData data = new ForeignVisitsData();
        UUID source = sourceWithSeason(0, 31);
        addFaction(data, level, source, "Bounded");
        Town host = townWithId(helper, UUID.randomUUID());
        plaza(helper, host);
        var route = new ForeignVisitsData.Route(source, host.id());
        long epoch = com.bmf.bmfstown.calendar.TownCalendar.get(level).epochDay(level);
        int base = ForeignCalendar.yearOf(epoch, Math.floorDiv(START, ForeignVisits.DAY));
        for (int i = 0; i < 5; i++) {
            int year = base + i;
            var w = ForeignCalendar.window(epoch, source, host.id(), year);
            var key = new ForeignCalendar.Key(host.id(), source, year);
            data.calendar.put(key, new ForeignCalendar.Appointment(key, w.season(), w.dayOfSeason(),
                    w.startDay(), w.endDay(), w.startTick(), ForeignCalendar.State.ARRIVED, false));
            data.markCompleted(route, year);
        }
        helper.assertTrue(data.calendar.size() == 1 && data.completedYear(route) == base + 4
                        && data.completed(route, base + 4) && !data.completed(route, base + 5),
                "多轮已完成记录应收敛为单条与逐路高水位");
        var loaded = reload(data, level);
        helper.assertTrue(loaded.calendar.size() == 1 && loaded.completedYear(route) == base + 4,
                "重载后高水位与有界记录保持稳定");
        int futureYear = base + 5;
        var fw = ForeignCalendar.window(epoch, source, host.id(), futureYear);
        var fk = new ForeignCalendar.Key(host.id(), source, futureYear);
        loaded.calendar.put(fk, new ForeignCalendar.Appointment(fk, fw.season(), fw.dayOfSeason(),
                fw.startDay(), fw.endDay(), fw.startTick(), ForeignCalendar.State.SCHEDULED, false));
        loaded.nextVisit.put(route, fw.startTick());
        ForeignVisits.schedule(loaded, level, List.of(host), START);
        helper.assertTrue(loaded.pendingAppointment(route) != null
                        && loaded.pendingAppointment(route).key().equals(fk)
                        && loaded.nextVisit.get(route) == fw.startTick()
                        && loaded.calendar.get(fk).state() == ForeignCalendar.State.SCHEDULED,
                "已有未到期预约不得被高水位或新排期跳过");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void crossYearOverdueShowsVisibleCancellationBeforeNextSchedule(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ForeignVisitsData data = new ForeignVisitsData();
        UUID source = sourceWithSeason(1, 37);
        addFaction(data, level, source, "Overdue");
        Town host = townWithId(helper, UUID.randomUUID());
        plaza(helper, host);
        var route = new ForeignVisitsData.Route(source, host.id());
        long epoch = com.bmf.bmfstown.calendar.TownCalendar.get(level).epochDay(level);
        long nowDay = Math.floorDiv(START, ForeignVisits.DAY);
        int currentYear = ForeignCalendar.yearOf(epoch, nowDay);
        int oldYear = currentYear - 1;
        var oldWindow = ForeignCalendar.window(epoch, source, host.id(), oldYear);
        var oldKey = new ForeignCalendar.Key(host.id(), source, oldYear);
        data.calendar.put(oldKey, new ForeignCalendar.Appointment(oldKey, oldWindow.season(), oldWindow.dayOfSeason(),
                oldWindow.startDay(), oldWindow.endDay(), oldWindow.startTick(), ForeignCalendar.State.SCHEDULED, false));
        data.nextVisit.put(route, oldWindow.startTick());
        ForeignVisits.schedule(data, level, List.of(host), START);
        helper.assertTrue(data.calendar.get(oldKey).state() == ForeignCalendar.State.EXPIRED
                        && !data.nextVisit.containsKey(route) && data.completed(route, oldYear),
                "跨年旧逾期必须先留下真实取消结果，不得直接清空");
        var view = ForeignCalendar.view(data, level, host, START);
        helper.assertTrue(view.state() == ForeignCalendar.State.EXPIRED && view.entries().size() == 1
                        && view.entries().getFirst().state() == ForeignCalendar.State.EXPIRED
                        && view.entries().getFirst().year() == oldYear,
                "外交年历投影必须可见旧的过期取消结果");
        ForeignVisits.schedule(data, level, List.of(host), START);
        var next = data.pendingAppointment(route);
        helper.assertTrue(next != null && next.state() == ForeignCalendar.State.SCHEDULED
                        && next.key().year() >= currentYear,
                "后续脉冲再排下一访，不静默顶替旧逾期");
        helper.assertTrue(data.calendar.size() <= 2, "过期结果与下一预约不得无限堆积");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void extraNamedSoloFollowsWandererChanceWithoutTouchingAnnual(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Town host = townWithId(helper, hostWithPartyKind(1, START));
        plaza(helper, host);
        UUID source = sourceWithSeason(1, 41);
        ForeignVisitsData data = dataWithPlace(level, host, source, 4, false);
        var route = new ForeignVisitsData.Route(source, host.id());
        long annualDue = START + 200 * ForeignVisits.DAY;
        data.nextVisit.put(route, annualDue);
        data.hostDue.put(host.id(), START);
        data.wandererDue.put(host.id(), START);
        var player = viewer(level, host.min().above());
        level.addNewPlayer(player);
        try {
            ForeignVisits.schedule(data, level, List.of(host), START);
            var visit = data.visits.values().stream()
                    .filter(v -> v.route().factionId().equals(source)).findFirst().orElse(null);
            helper.assertTrue(visit != null && visit.remaining().size() == 1
                            && !ForeignVisits.WANDERER.equals(visit.route().factionId()),
                    "独行客机会为 1/2 且存在合格已知来源时触发额外具名独自拜会");
            helper.assertTrue(visit != null && visit.remaining().containsValue(true)
                            && ForeignWorld.knownPerson(data, host, data.factions.get(source).personId()),
                    "额外拜会沿用同一位具名领队，本镇仍认识此人");
            helper.assertTrue(data.personIsAway(source), "额外拜会占用同一位领队");
            helper.assertTrue(data.nextVisit.get(route) == annualDue
                            && data.pendingAppointment(route) != null
                            && data.pendingAppointment(route).due() == annualDue
                            && data.calendar.values().stream().noneMatch(ap ->
                                    ap.key().sourceId().equals(source)
                                            && ap.state() == ForeignCalendar.State.ARRIVED),
                    "额外拜会不占年度也不改原年度预约");
            helper.assertTrue(data.extraDue.isEmpty(), "成功抵达后清除额外预约");
            long next = data.wandererDue.get(host.id());
            helper.assertTrue(next >= START + ForeignVisits.STAY + 15 * ForeignVisits.DAY
                            && next <= START + ForeignVisits.STAY + 25 * ForeignVisits.DAY,
                    "额外拜会沿用原有独行客间隔，不新增频率");
        } finally {
            for (var visit : List.copyOf(data.visits.values())) discard(level, visit);
            level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
        }
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void extraNamedSoloLandingRetryPersistsSource(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Town host = townWithId(helper, hostWithPartyKind(2, START));
        plaza(helper, host);
        UUID first = sourceWithSeason(0, 43);
        UUID second = sourceWithSeason(1, 47);
        ForeignVisitsData data = dataWithPlace(level, host, first, 4, false);
        addFaction(data, level, second, "Second");
        var geo = new ForeignGeography(host.dimension(), host.min().getX() + 3100, host.min().getZ(),
                List.of(), List.of());
        data.world.places.put(second, new ForeignWorld.Place(second, geo, 0, 0, 4, 0));
        ForeignWorld.markKnown(data, host.id(), second, START);
        data.hostDue.put(host.id(), START);
        data.wandererDue.put(host.id(), START);
        for (int x = 0; x < 3; x++) for (int z = 0; z < 3; z++) {
            helper.setBlock(new BlockPos(x, 0, z), Blocks.MAGMA_BLOCK);
        }
        var player = viewer(level, host.min().offset(5, 1, 0));
        level.addNewPlayer(player);
        try {
            ForeignVisits.schedule(data, level, List.of(host), START);
            var booked = data.extraRoute(host.id());
            long bookedDue = booked == null ? Long.MIN_VALUE : data.extraDue.get(booked);
            helper.assertTrue(booked != null && data.visits.isEmpty()
                            && data.wandererDue.get(host.id()) == START,
                    "落脚失败保留额外预约，等待同来源重试");
            data = reload(data, level);
            helper.assertTrue(booked.equals(data.extraRoute(host.id()))
                            && data.extraDue.get(booked) == bookedDue,
                    "额外预约来源与约期须随存档持久化");
            UUID blocker = UUID.randomUUID();
            data.visits.put(blocker, new ForeignVisitsData.Visit(blocker,
                    new ForeignVisitsData.Route(booked.factionId(), UUID.randomUUID()),
                    START + ForeignVisits.STAY,
                    new LinkedHashMap<>(Map.of(UUID.randomUUID(), true))));
            helper.setBlock(new BlockPos(1, 0, 1), Blocks.STONE);
            ForeignVisits.schedule(data, level, List.of(host), START);
            helper.assertTrue(data.extraRoute(host.id()).equals(booked)
                            && data.visits.values().stream().noneMatch(v -> v.route().townId().equals(host.id()))
                            && data.extraDue.get(booked) == bookedDue,
                    "同领队被占时仍等待原额外预约，不改选其他来源");
            data.visits.remove(blocker);
            ForeignVisits.schedule(data, level, List.of(host), START);
            var visit = data.visits.values().stream()
                    .filter(v -> v.route().townId().equals(host.id())).findFirst().orElse(null);
            helper.assertTrue(visit != null && visit.remaining().size() == 1
                            && visit.route().factionId().equals(booked.factionId())
                            && data.extraDue.isEmpty(),
                    "落脚恢复后按原额外预约来源抵达，不重抽来源");
        } finally {
            for (var visit : List.copyOf(data.visits.values())) discard(level, visit);
            level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
        }
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void annualPriorityKeepsSoloAppointmentAndLegacyCooldownDoesNotStack(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Town host = townWithId(helper, hostWithPartyKind(2, START));
        plaza(helper, host);
        UUID source = sourceWithSeason(2, 53);
        ForeignVisitsData data = dataWithPlace(level, host, source, 4, false);
        var route = new ForeignVisitsData.Route(source, host.id());
        data.nextVisit.put(route, START);
        data.hostDue.put(host.id(), START);
        data.wandererDue.put(host.id(), START);
        var player = viewer(level, host.min().above());
        level.addNewPlayer(player);
        try {
            ForeignVisits.schedule(data, level, List.of(host), START);
            var annual = data.visits.values().stream().filter(v -> v.route().equals(route))
                    .findFirst().orElse(null);
            helper.assertTrue(annual != null && annual.remaining().size() == 3
                            && data.extraDue.isEmpty() && data.wandererDue.get(host.id()) == START,
                    "年度到访优先且不得重置或拖延独行预约");
            long nextAnnual = data.nextVisit.get(route);
            for (UUID member : Set.copyOf(annual.remaining().keySet())) {
                Resident guest = (Resident) level.getEntity(member);
                if (guest != null) ForeignVisits.tickGuest(data, guest, level, START + ForeignVisits.STAY);
            }
            long cooldown = data.hostDue.get(host.id());
            ForeignVisits.schedule(data, level, List.of(host), cooldown);
            var extra = data.visits.values().stream().filter(v -> v.route().equals(route))
                    .findFirst().orElse(null);
            helper.assertTrue(extra != null && extra.remaining().size() == 1
                            && extra.remaining().containsValue(true)
                            && data.nextVisit.get(route) == nextAnnual
                            && data.pendingAppointment(route) != null
                            && data.pendingAppointment(route).due() == nextAnnual,
                    "等待后的额外拜会不占年度、不改原年度预约");
            helper.assertTrue(data.extraDue.isEmpty()
                            && data.wandererDue.get(host.id()) >= cooldown + ForeignVisits.STAY + 15 * ForeignVisits.DAY
                            && data.wandererDue.get(host.id()) <= cooldown + ForeignVisits.STAY + 25 * ForeignVisits.DAY,
                    "额外拜会只推进一次原有独行间隔");
            for (var visit : List.copyOf(data.visits.values())) discard(level, visit);

            // 旧档已有冷却不叠加：约期当刻按原节奏抵达，不再多加一轮间隔。
            UUID legacy = sourceWithSeason(0, 59);
            long legacyDue = START + 30 * ForeignVisits.DAY;
            Town legacyHost = townWithId(helper, hostWithPartyKind(2, legacyDue));
            plaza(helper, legacyHost);
            ForeignVisitsData old = dataWithPlace(level, legacyHost, legacy, 4, false);
            old.wandererDue.put(legacyHost.id(), legacyDue);
            old.hostDue.put(legacyHost.id(), legacyDue);
            ForeignVisits.schedule(old, level, List.of(legacyHost), legacyDue);
            helper.assertTrue(old.visits.values().stream().anyMatch(v ->
                                    v.route().factionId().equals(legacy) && v.remaining().size() == 1)
                            && old.wandererDue.get(legacyHost.id()) >= legacyDue + ForeignVisits.STAY + 15 * ForeignVisits.DAY
                            && old.wandererDue.get(legacyHost.id()) <= legacyDue + ForeignVisits.STAY + 25 * ForeignVisits.DAY,
                    "旧档冷却不叠加，额外拜会在原约期抵达");
            for (var visit : List.copyOf(old.visits.values())) discard(level, visit);
        } finally {
            for (var visit : List.copyOf(data.visits.values())) discard(level, visit);
            level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
        }
        helper.succeed();
    }

    private static ForeignVisitsData dataWithPlace(ServerLevel level, Town host, UUID source,
                                                    int population, boolean fallen) {
        return dataWithPlace(new ForeignVisitsData(), level, host, source, population, fallen);
    }

    private static ForeignVisitsData dataWithPlace(ForeignVisitsData data, ServerLevel level, Town host, UUID source,
                                                    int population, boolean fallen) {
        addFaction(data, level, source, "Foreign");
        var geo = new ForeignGeography(host.dimension(), host.min().getX() + 3000, host.min().getZ(),
                List.of(), List.of());
        var place = new ForeignWorld.Place(source, geo, 0, 0, population, 0);
        place.fallen = fallen;
        data.world.places.put(source, place);
        ForeignWorld.markKnown(data, host.id(), source, START);
        return data;
    }

    private static UUID sourceWithSeason(int season) {
        return sourceWithSeason(season, 0);
    }

    private static UUID sourceWithSeason(int season, long salt) {
        for (long i = 1; i < 10_000; i++) {
            UUID id = new UUID(0x5EA50L + season * 1000L + salt, i);
            if (ForeignCalendar.seasonFor(id) == season) return id;
        }
        throw new IllegalStateException("no season uuid");
    }

    private static UUID hostWithStagger(int day) {
        return hostWithStagger(day, 0);
    }

    private static UUID hostWithStagger(int day, long salt) {
        for (long i = 1; i < 10_000; i++) {
            UUID id = new UUID(0x70A57L + salt, i);
            if (ForeignCalendar.staggerDay(id) == day) return id;
        }
        throw new IllegalStateException("no stagger uuid");
    }

    private static UUID hostWithPartyKindZero(long due) {
        return hostWithPartyKind(0, due);
    }

    private static UUID hostWithPartyKind(int kind, long due) {
        java.util.Random random = new java.util.Random(0x70A58L);
        for (int i = 0; i < 10_000; i++) {
            UUID id = new UUID(random.nextLong(), random.nextLong());
            if (ForeignVisits.partyKind(id, due) == kind) return id;
        }
        throw new IllegalStateException("no solo host uuid");
    }

    private static Town townWithId(GameTestHelper helper, UUID id) {
        return new Town(id, "Test Host", "GameTest",
                helper.getLevel().dimension().location().toString(),
                helper.absolutePos(new BlockPos(0, 0, 0)), helper.absolutePos(new BlockPos(2, 2, 2)));
    }

    private static void addFaction(ForeignVisitsData data, ServerLevel level, UUID id, String name) {
        int before = data.factions.size();
        ForeignVisits.createFaction(data, level, BlockPos.ZERO, START);
        UUID added = data.factions.keySet().stream().skip(before).findFirst().orElseThrow();
        var faction = data.factions.remove(added);
        data.factions.put(id, new ForeignVisitsData.Faction(id, name, faction.personId(),
                faction.person(), false));
    }

    private static ForeignVisitsData data(GameTestHelper helper) {
        ForeignVisitsData data = new ForeignVisitsData();
        ForeignVisits.createFaction(data, helper.getLevel(), helper.absolutePos(new BlockPos(0, 1, 0)), START);
        helper.assertTrue(data.factions.size() == 1 && data.visits.isEmpty(), "先创建后台档案");
        return data;
    }

    private static Town town(GameTestHelper helper) {
        return new Town(UUID.randomUUID(), "Test Host", "GameTest",
                helper.getLevel().dimension().location().toString(),
                helper.absolutePos(new BlockPos(0, 0, 0)), helper.absolutePos(new BlockPos(2, 2, 2)));
    }

    private static void plaza(GameTestHelper helper, Town host) {
        for (int x = 0; x < 3; x++) {
            for (int z = 0; z < 3; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
                helper.setBlock(new BlockPos(x, 1, z), Blocks.AIR);
                helper.setBlock(new BlockPos(x, 2, z), Blocks.AIR);
            }
        }
        host.addZone(TownWandMode.PLAZA, new TownZone(UUID.randomUUID(), "Test Plaza",
                helper.absolutePos(new BlockPos(0, 1, 0)), helper.absolutePos(new BlockPos(2, 2, 2))));
    }

    private static ForeignVisitsData.Route route(ForeignVisitsData data, Town host) {
        return new ForeignVisitsData.Route(data.factions.keySet().iterator().next(), host.id());
    }

    private static ForeignVisitsData.Visit start(GameTestHelper helper, ForeignVisitsData data, Town host,
                                                  ForeignVisitsData.Route route, long now) {
        data.nextVisit.putIfAbsent(route, now);
        helper.assertTrue(ForeignVisits.beginVisit(data, helper.getLevel(), host, route, now), "到期应在有效广场出场");
        var visit = data.visits.values().stream().filter(candidate -> candidate.route().equals(route))
                .findFirst().orElseThrow();
        helper.assertTrue(visit.remaining().size() == 3, "整队应一次刷出三人");
        return visit;
    }

    private static ForeignVisitsData reload(ForeignVisitsData data, ServerLevel level) {
        return ForeignVisitsData.load(data.save(new CompoundTag(), level.registryAccess()), level.registryAccess());
    }

    private static Resident namedGuest(ServerLevel level, ForeignVisitsData.Visit visit) {
        UUID id = visit.remaining().entrySet().stream().filter(entry -> entry.getValue()).findFirst().orElseThrow().getKey();
        return (Resident) level.getEntity(id);
    }

    private static void discard(ServerLevel level, ForeignVisitsData.Visit visit) {
        for (UUID member : visit.remaining().keySet()) {
            Entity entity = level.getEntity(member);
            if (entity != null) {
                entity.discard();
            }
        }
    }
}
