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
import com.bmf.bmfstown.gametest.NoticeTests;
import com.bmf.bmfstown.notice.NoticeActions;
import com.bmf.bmfstown.notice.NoticeNode;
import com.bmf.bmfstown.notice.NoticeRecord;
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
            // Ordinary mortality is this fixture's premise; unrelated random acquisition
            // of the rare posthumous trait must not make the test nondeterministic.
            first.getRandom().setSeed(4096L);
            first.hurt(level.damageSources().genericKill(), Float.MAX_VALUE);
            helper.assertTrue(!first.isAlive(),
                    "fixture must reach actual death; a genuine revival cannot be archived as death");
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
    public static void revivedNamedGuestRemainsAwayUntilActualDeath(GameTestHelper h) {
        ServerLevel level=h.getLevel(); var data=ForeignVisitsData.get(level); var host=town(h); plaza(h,host);
        var template=data(h).factions.values().iterator().next();
        var route=new ForeignVisitsData.Route(template.id(),host.id()); data.factions.put(template.id(),template);
        float rain=level.rainLevel,oldRain=level.oRainLevel,thunder=level.thunderLevel,oldThunder=level.oThunderLevel;
        try {
            var visit=start(h,data,host,route,START); var guest=namedGuest(level,visit);
            guest.getTraitState().setTraitForCommand(com.bmf.bmfstown.entity.profile.TraitType.FRANKENSTEIN);
            level.rainLevel=level.oRainLevel=level.thunderLevel=level.oThunderLevel=1;
            guest.setHealth(0F);guest.die(level.damageSources().genericKill());
            h.assertTrue(guest.isAlive() && data.visiting(template.personId()) && !data.factions.get(template.id()).deceased()
                    && visit.remaining().containsKey(guest.getUUID()),"a revived traveler remains the original living person in transit");
            level.rainLevel=level.oRainLevel=level.thunderLevel=level.oThunderLevel=0;
            guest.setHealth(0F);guest.die(level.damageSources().genericKill());
            h.assertTrue(!guest.isAlive() && data.factions.get(template.id()).deceased()
                    && !visit.remaining().containsKey(guest.getUUID()),"subsequent actual death terminates the trip");
            guest.discard();discard(level,visit);
        }finally {
            level.rainLevel=rain;level.oRainLevel=oldRain;level.thunderLevel=thunder;level.oThunderLevel=oldThunder;
            data.visits.values().removeIf(v->v.route().equals(route));
            data.factions.remove(template.id());data.nextVisit.remove(route);data.setDirty();
        }
        h.succeed();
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
        helper.assertTrue(!ForeignVisits.beginVisit(data,level,host,wandering,START+300*ForeignVisits.DAY,1),
                "未登记来源不能从广场独立刷入；过客迁入有自己的入口");
        // Old saved living guests retain a visit lease even though no new source-less plaza visit is produced.
        var oldId=UUID.randomUUID(); var oldBody=UUID.randomUUID();
        data.visits.put(oldId,new ForeignVisitsData.Visit(oldId,wandering,START+ForeignVisits.STAY,new LinkedHashMap<>(Map.of(oldBody,false))));
        helper.assertTrue(reload(data,level).visits.get(oldId).remaining().containsKey(oldBody),"旧档在访人不因移除生成器而消失");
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
        // No route-wide random visit type. Real attractors are additive for the actual traveller.
        helper.assertTrue(JourneyRules.chancePerThousand(false,false,false,0)==0
                && JourneyRules.chancePerThousand(true,false,false,0)==10
                && JourneyRules.chancePerThousand(true,true,true,5)==90,"personal motives require real evidence");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void personalRelationshipAndPetitionReceipts(GameTestHelper h) {
        int[] bonuses={0,10,15,20,30,40};
        for(int i=0;i<bonuses.length;i++)h.assertTrue(JourneyRules.chancePerThousand(true,true,true,i)==50+bonuses[i],"daily additive chances");
        h.assertTrue(PersonalJourneys.rank(null,0)==0 && PersonalJourneys.rank(null,1)==1 && PersonalJourneys.rank(null,3)==2,"temporary familiarity is not a friendship");
        h.assertTrue(JourneyRules.petitionPerTenThousand(4,24*24000L,3,0,false,false,2,false)==8
                && JourneyRules.petitionPerTenThousand(3,24*24000L,3,0,false,false,2,false)==0
                && JourneyRules.petitionPerTenThousand(4,24*24000L-1,3,0,false,false,2,false)==0
                && JourneyRules.petitionPerTenThousand(4,24*24000L,2,0,false,false,2,false)==0
                && JourneyRules.petitionPerTenThousand(4,24*24000L,3,3,false,false,2,false)==0
                && JourneyRules.petitionPerTenThousand(4,24*24000L,5,0,true,false,8,false)==0
                && JourneyRules.petitionPerTenThousand(4,24*24000L,4,0,false,true,8,false)==0
                && JourneyRules.petitionPerTenThousand(4,24*24000L,3,0,false,false,1,false)==0,
                "confirmed visits, observed days and relationships; protect hometown");
        var d=new ForeignVisitsData();
        var person=UUID.randomUUID();var host=UUID.randomUUID();var visit=UUID.randomUUID();
        d.journeys.arrive(visit,person,host);d.journeys.arrive(visit,person,host);
        var key=new JourneyHistory.Key(person,host);
        d.journeys.history.get(key).present=540L;
        var stay=d.journeys.active.get(visit);stay.decided=true;stay.offered=true;stay.lastPulse=999;
        var copy=reload(d,h.getLevel());
        h.assertTrue(copy.journeys.history.get(key).arrivals==1 && copy.journeys.history.get(key).present==540L
                && copy.journeys.offered(visit) && copy.journeys.active.get(visit).lastPulse==Long.MIN_VALUE,"save/load preserves decision without credit for unloaded time");
        copy.journeys.returned(visit,person,130,false);
        copy=reload(copy,h.getLevel());
        h.assertTrue(copy.journeys.resting(person,130) && copy.journeys.resting(person,131) && !copy.journeys.resting(person,132),"short rest survives restart");
        copy.journeys.arrive(UUID.randomUUID(),person,host);
        h.assertTrue(!copy.journeys.offered(visit) && copy.journeys.history.get(key).arrivals==2,"return preserves life history but never recycles applications");
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void historicPetitionApproveDeclineAndReturn(GameTestHelper h) {
        var level=h.getLevel(); var d=ForeignVisitsData.get(level);var host=town(h);plaza(h,host);
        var src=UUID.randomUUID();dataWithPlace(d,level,host,src,40,false);
        var route=new ForeignVisitsData.Route(src,host.id());var a=extraPerson(d,src);var b=extraPerson(d,src);
        var towns=TownSaveData.get(level);towns.add(host);
        long now=level.getServer().overworld().getDayTime();
        try {
            h.assertTrue(ForeignVisits.beginForPerson(d,level,host,route,now,1,true,a),"first named visitor arrives");
            var first=d.visits.values().stream().filter(v->a.equals(d.visitingPerson(v))).findFirst().orElseThrow();
            var guest=namedGuest(level,first);var player=viewer(level,guest.blockPosition());
            h.assertTrue(!ForeignVisits.canSettle(guest),"a visitor is not an applicant");
            // Approval/decline boundary: an already-issued request is the fixture, not proof of a natural draw.
            var offered=d.journeys.active.get(first.id());offered.decided=true;offered.offered=true;
            host.addMember(UUID.randomUUID(),"Owner");
            h.assertTrue(!ForeignVisits.declineSettlement(player,guest),"unrelated players cannot decide");
            host.addMember(player.getUUID(),"Member");
            h.assertTrue(ForeignVisits.declineSettlement(player,guest) && !ForeignVisits.canSettle(guest)
                    && !ForeignVisits.settle(player,guest),"decline cannot be replayed into approval");
            ForeignVisits.tickGuest(d,guest,level,first.endsAt());
            h.assertTrue(src.equals(d.world.people.get(a).home) && d.world.places.get(src).population==40
                && !d.visiting(a),"declined guest goes home with no population loss");
            h.assertTrue(ForeignVisits.beginForPerson(d,level,host,route,now,1,true,b),"second independent arrival");
            var second=d.visits.values().stream().filter(v->b.equals(d.visitingPerson(v))).findFirst().orElseThrow();
            var g=namedGuest(level,second);var st=d.journeys.active.get(second.id());st.decided=true;st.offered=true;
            g.getInventory().setItem(4,new ItemStack(Items.EMERALD,3));
            h.assertTrue(ForeignVisits.settle(player,g) && !ForeignVisits.settle(player,g),"grant actual citizenship only once");
            var resident=(Resident)level.getEntity(b);
            h.assertTrue(resident!=null && host.id().equals(resident.getIdentity().townId()) && !resident.getIdentity().isForeignVisitor()
                && resident.getInventory().getItem(4).getCount()==3 && d.world.people.get(b).home==null
                && d.world.places.get(src).population==39 && !d.visiting(b) && TownResidentDirectory.get(level).resident(host.id(),b)!=null
                && reload(d,level).journeys.history.get(new JourneyHistory.Key(b,host.id())).arrivals==1,
                "stable ID, local roster, private goods and foreign population after a successful petition");
            resident.discard();
        } finally {
            for(var v:List.copyOf(d.visits.values()))if(v.route().equals(route)){discard(level,v);d.visits.remove(v.id());d.namedTravelers.remove(v.id());}
            towns.remove(host.id().toString(),null);d.world.people.remove(a);d.world.people.remove(b);d.world.places.remove(src);d.factions.remove(src);
        }
        h.succeed();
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
        helper.assertTrue(!ForeignCulture.valid(stack) && !ForeignCulture.valid(new ItemStack(Items.BOOK)), "未知书拒绝");
        var key = com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get();
        stack.set(key, com.bmf.bmfstown.book.BookContent.startWriting(UUID.randomUUID(), "Test",
                new com.bmf.bmfstown.book.BookDraft.Unlock("test"), 1).withProgressAdded(1));
        helper.assertTrue(!ForeignCulture.valid(stack), "未知解锁编号拒绝");
        stack.set(key, com.bmf.bmfstown.book.BookContent.startWriting(UUID.randomUUID(), "Test",
                new com.bmf.bmfstown.book.BookDraft.Perk("test","test",0,0), 1).withProgressAdded(1));
        helper.assertTrue(!ForeignCulture.valid(stack), "未登记的技能编号拒绝");
        var idle = com.bmf.bmfstown.book.BookContent.startWriting(UUID.randomUUID(), "Test",
                new com.bmf.bmfstown.book.BookDraft.Idle(123), 1);
        stack.set(key, idle);
        helper.assertTrue(!ForeignCulture.valid(stack), "未完成的书稿不允许带走");
        stack.set(key, idle.withProgressAdded(1));
        helper.assertTrue(ForeignCulture.valid(stack), "完成的普通书可交流");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void guestLibraryOneOriginalTwoReadersAndFullShelf(GameTestHelper h) {
        var l=h.getLevel();var t=town(h);plaza(h,t);
        t.addZone(TownWandMode.WORK,new TownZone(UUID.randomUUID(),"Library",t.min(),t.max()));
        var store=TownSaveData.get(l);store.add(t);var data=ForeignVisitsData.get(l);
        var p=new BlockPos(1,1,1);h.setBlock(p,Blocks.CHISELED_BOOKSHELF);
        var shelf=(net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity)l.getBlockEntity(h.absolutePos(p));
        long seed=790132L;var key=com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get();
        var book=new ItemStack(com.bmf.bmfstown.ModItems.FINISHED_BOOK.get());
        book.set(key,com.bmf.bmfstown.book.BookContent.startWriting(t.id(),"L",new com.bmf.bmfstown.book.BookDraft.Idle(seed),1).withProgressAdded(1));
        shelf.setItem(0,book.copy());data.libraries.add(t.id());
        try {
            var first=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(1,1,0));
            var other=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(0,1,1));
            for(var r:List.of(first,other)){
                r.getIdentity().setProfession(com.bmf.bmfstown.entity.profile.ProfessionType.SCHOLAR);
                r.getIdentity().markForeignVisit(UUID.randomUUID(),t.id());
            }
            var s=new CompoundTag();first.getPersistentData().put(GuestStay.KEY,s);
            GuestStay.study(l,first,t,s);
            GuestStay.study(l,other,t,new CompoundTag());
            h.assertTrue(shelf.getItem(0).isEmpty() && GuestStay.requiresPhysicalReturn(ForeignVisits.archive(first))
                    && !GuestStay.requiresPhysicalReturn(ForeignVisits.archive(other)),"一册只能被一人借出；在途实物不能从过期快照远程退场");
            for(int i=0;i<6;i++)shelf.setItem(i,new ItemStack(Items.BOOK));
            data.libraries.remove(t.id());
            GuestStay.study(l,first,t,s);
            h.assertTrue(first.getInventory().getItems().stream().anyMatch(com.bmf.bmfstown.book.LibraryReturns::isPendingReturn),
                    "撤回准入而馆藏已满，不能吞掉尚未归还的原书");
            GuestStay.beforeReturn(l,first);GuestStay.beforeReturn(l,first);
            long n=l.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,first.getBoundingBox().inflate(3)).stream()
                    .map(net.minecraft.world.entity.item.ItemEntity::getItem).filter(i->book.get(key).equals(i.get(key))).mapToLong(ItemStack::getCount).sum();
            h.assertTrue(n==1 && !GuestStay.requiresPhysicalReturn(ForeignVisits.archive(first))
                    && first.getInventory().getItems().stream().noneMatch(com.bmf.bmfstown.book.LibraryReturns::isPendingReturn),
                    "离开前满架原件仅在接待镇实物落地一次，不能进入返乡行囊或重复补出");
        } finally {data.libraries.remove(t.id());store.remove(t.id().toString(),null);}
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void guestRecipeReadingIsPersonal(GameTestHelper h) {
        var l=h.getLevel();var t=town(h);plaza(h,t);
        t.addZone(TownWandMode.WORK,new TownZone(UUID.randomUUID(),"Library",t.min(),t.max()));
        var store=TownSaveData.get(l);store.add(t);var data=ForeignVisitsData.get(l);data.libraries.add(t.id());
        try {
            var p=new BlockPos(1,1,1);h.setBlock(p,Blocks.CHISELED_BOOKSHELF);
            var shelf=(net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity)l.getBlockEntity(h.absolutePos(p));
            var guest=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(1,1,0));
            guest.getIdentity().setProfession(com.bmf.bmfstown.entity.profile.ProfessionType.SCHOLAR);
            guest.getIdentity().markForeignVisit(UUID.randomUUID(),t.id());
            String id="unlock.alchemy.haste";var def=com.bmf.bmfstown.book.SpecialBookRegistry.byId(id);
            var key=com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get();
            var v=new ItemStack(com.bmf.bmfstown.ModItems.FINISHED_BOOK.get());
            v.set(key,com.bmf.bmfstown.book.BookContent.startWriting(t.id(),"L",def.draft(),1).withProgressAdded(1));
            shelf.setItem(0,v.copy());var s=new CompoundTag();guest.getPersistentData().put(GuestStay.KEY,s);
            GuestStay.study(l,guest,t,s);
            h.assertTrue(!shelf.getItem(0).isEmpty(),"无学识且无抄写材料，不动用秘方底本");
            int cost=com.bmf.bmfstown.config.Config.LEISURE_LITERACY_COST.get();
            for(int i=0;i<cost;i++)guest.getKnowledge().onIdleBookFinished(i+9900);
            guest.getKnowledge().progressSkillBook(id,def.learnTicks()-1);s.remove("FindAfter");
            boolean before=com.bmf.bmfstown.unlock.UnlockState.get(l).isUnlocked(t.id(),id);
            GuestStay.study(l,guest,t,s);GuestStay.study(l,guest,t,s);GuestStay.study(l,guest,t,s);
            h.assertTrue(guest.getKnowledge().isLearned(id) && guest.getKnowledge().literacy()==0
                    && guest.getKnowledge().totalBooksRead()==cost+1 && ItemStack.matches(shelf.getItem(0),v),
                    "真正读完且只扣一次学识，秘方归还接待馆");
            h.assertTrue(com.bmf.bmfstown.unlock.UnlockState.get(l).isUnlocked(t.id(),id)==before
                    && !s.getBoolean("Applied"),"客人研读不替本镇解锁，也不能凭仅读书定居");
        } finally {data.libraries.remove(t.id());store.remove(t.id().toString(),null);}
        h.succeed();
    }
    @GameTest(template=TEMPLATE)
    public static void visitingScholarCanFinishTwoDifferentWorks(GameTestHelper h){
        var level=h.getLevel();var host=town(h);plaza(h,host);
        host.addZone(TownWandMode.WORK,new TownZone(UUID.randomUUID(),"Library",host.min(),host.max()));
        var towns=TownSaveData.get(level);towns.add(host);
        var data=ForeignVisitsData.get(level);data.libraries.add(host.id());
        try{
            var shelfPos=new BlockPos(1,1,1);h.setBlock(shelfPos,Blocks.CHISELED_BOOKSHELF);
            var shelf=(net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity)level.getBlockEntity(h.absolutePos(shelfPos));
            var reader=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(1,1,0));
            reader.getIdentity().setProfession(com.bmf.bmfstown.entity.profile.ProfessionType.SCHOLAR);
            reader.getIdentity().markForeignVisit(UUID.randomUUID(),host.id());
            var state=new CompoundTag();reader.getPersistentData().put(GuestStay.KEY,state);
            state.putBoolean("Written",true);state.putBoolean("Applied",true); // legacy trip state must not freeze activity
            var books=new ItemStack[]{visitingSample(host.id(),9121),visitingSample(host.id(),9122)};
            for(int i=0;i<2;i++)shelf.setItem(i,books[i].copy());
            for(int i=0;i<2;i++){
                state.remove("FindAfter");GuestStay.study(level,reader,host,state);
                h.assertTrue(shelf.getItem(i).isEmpty(),"second physical loan must still run");
                state.putInt("ReadTicks",com.bmf.bmfstown.config.Config.LEISURE_IDLE_BOOK_READ.get()-1);
                state.remove("LastRead");GuestStay.study(level,reader,host,state);GuestStay.study(level,reader,host,state);
                h.assertTrue(reader.getKnowledge().hasReadSeed(9121+i)&&ItemStack.matches(books[i],shelf.getItem(i)),
                        "real reading awards knowledge and returns both separate host originals");
            }
            state.remove("FindAfter");GuestStay.study(level,reader,host,state);
            h.assertTrue(reader.getKnowledge().totalBooksRead()==2 && !GuestStay.requiresPhysicalReturn(ForeignVisits.archive(reader)),
                    "no material, no taking a previously read work a second time");
        }finally{data.libraries.remove(host.id());towns.remove(host.id().toString(),null);}
        h.succeed();
    }

    @GameTest(template=TEMPLATE)
    public static void twoPaidCopiesReturnToTheActualForeignCollection(GameTestHelper h){
        var level=h.getLevel();var host=town(h);plaza(h,host);
        host.addZone(TownWandMode.WORK,new TownZone(UUID.randomUUID(),"Library",host.min(),host.max()));
        var towns=TownSaveData.get(level);towns.add(host);
        var data=ForeignVisitsData.get(level);data.libraries.add(host.id());
        UUID home=UUID.randomUUID(),who=UUID.randomUUID();
        var market=data.world.chronicle.liveEconomy();var origin=new ForeignEconomy.TownState();
        origin.id=home;origin.active=true;origin.population=10;market.towns.put(home,origin);
        try{
            var pos=new BlockPos(1,1,1);h.setBlock(pos,Blocks.CHISELED_BOOKSHELF);h.setBlock(new BlockPos(2,1,0),Blocks.LECTERN);
            var shelf=(net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity)level.getBlockEntity(h.absolutePos(pos));
            var r=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(1,1,0));r.getIdentity().setProfession(com.bmf.bmfstown.entity.profile.ProfessionType.SCHOLAR);
            r.getIdentity().markForeignVisit(UUID.randomUUID(),host.id());
            var state=new CompoundTag();state.putUUID("Home",home);state.putUUID("Scholar",who);
            state.putBoolean("Written",true);state.putBoolean("Applied",true);r.getPersistentData().put(GuestStay.KEY,state);
            r.getInventory().addItem(new ItemStack(Items.BOOK,2));r.getInventory().addItem(new ItemStack(Items.INK_SAC,2));
            var originals=new ItemStack[]{visitingSample(host.id(),81901),visitingSample(host.id(),81902)};
            var key=com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get();
            for(int i=0;i<2;i++){
                ForeignCulture.published(originals[i],level);shelf.setItem(i,originals[i].copy());
                r.getKnowledge().onIdleBookFinished(81901+i); // already read: copying must not award knowledge
            }
            for(int i=0;i<2;i++){
                state.remove("FindAfter");
                GuestStay.study(level,r,host,state);GuestStay.study(level,r,host,state);GuestStay.study(level,r,host,state);
                var wip=r.getInventory().getItems().stream().filter(b->b.is(com.bmf.bmfstown.ModItems.WRITING_BOOK.get())).findFirst().orElseThrow();
                var work=wip.get(key);wip.set(key,work.withProgressAdded(work.target()-1));state.putDouble("Fraction",0.99999);
                var skill=com.bmf.bmfstown.entity.profile.ProfessionType.SCHOLAR.mainSkill();
                int beforeXp=r.getGrowth().skillXp(skill);
                GuestStay.study(level,r,host,state);
                h.assertTrue(r.getGrowth().skillXp(skill)>beforeXp,"a genuine completed copy advances the scholar's own career");
                h.assertTrue(ItemStack.matches(shelf.getItem(i),originals[i]),"the exact source volume returns, including signature and provenance");
            }
            h.assertTrue(r.getKnowledge().totalBooksRead()==2 && r.getInventory().getItems().stream().noneMatch(b->b.is(Items.BOOK)||b.is(Items.INK_SAC)),
                    "two real projects paid for; copying did not teach the writer twice");
            var skill=com.bmf.bmfstown.entity.profile.ProfessionType.SCHOLAR.mainSkill();
            int xpAfterWriting=r.getGrowth().skillXp(skill);
            GuestStay.beforeReturn(level,r);GuestStay.beforeReturn(level,r);
            h.assertTrue(r.getGrowth().skillXp(skill)==xpAfterWriting,"neither return, deposit nor repeat callback awards completion XP");
            var library=ForeignCulture.live(data).shelves.get(home);
            h.assertTrue(library!=null && library.volumes.size()==2 && library.volumes.values().stream().allMatch(v->
                    who.equals(v.scribe()) && host.id().equals(v.origin()) && !v.id().equals(v.work()))
                    && library.volumes.values().stream().map(ForeignCulture.Volume::work).distinct().count()==2,
                    "two different works deposited once into origin culture, with separate physical copy IDs and true scribe");
            h.assertTrue(!GuestStay.requiresPhysicalReturn(ForeignVisits.archive(r)), "nothing duplicated in travel inventory");
            // A checked-out home volume may be one of its physical copies: custody, not author name,
            // determines if the visit can finish. A missing receiving archive is not a witnessed fall.
            var checked=ForeignCulture.checkout(level,home,who);
            h.assertTrue(!checked.isEmpty() && library.volumes.size()==1,"real checkout removed one physical volume");
            net.minecraft.world.item.component.CustomData.update(net.minecraft.core.component.DataComponents.CUSTOM_DATA,checked,
                    tag->tag.putString("bmfstown:visitor_volume","home"));
            r.getInventory().addItem(checked.copy());
            origin.active=false;
            h.assertTrue(!GuestStay.beforeSettlement(level,r) && library.loans.containsValue(who)
                    && r.getInventory().getItems().stream().anyMatch(i->ItemStack.matches(i,checked)),
                    "failed receipt must neither privatize a public original nor erase its checked-out identity");
            origin.active=true;
            h.assertTrue(GuestStay.beforeSettlement(level,r) && library.loans.isEmpty() && library.volumes.size()==2
                    && r.getInventory().getItems().stream().noneMatch(i->ItemStack.matches(i,checked)),
                    "once the original really returns the identity conversion can proceed");

        }finally{market.towns.remove(home);ForeignCulture.live(data).shelves.remove(home);data.libraries.remove(host.id());towns.remove(host.id().toString(),null);}
        h.succeed();
    }

    @GameTest(template=TEMPLATE)
    public static void namedVisitorUsesPublicTavernWithoutOrderingOrTakingStock(GameTestHelper h){
        var level=h.getLevel();var host=town(h);plaza(h,host);
        host.addZone(TownWandMode.TAVERN,new TownZone(UUID.randomUUID(),"Inn",host.min(),host.max()));
        var towns=TownSaveData.get(level);towns.add(host);
        var r=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(1,1,0));
        var data=ForeignVisitsData.get(level);var trip=UUID.randomUUID();var person=UUID.randomUUID();
        var route=new ForeignVisitsData.Route(UUID.randomUUID(),host.id());
        var clock=level.getServer().overworld().getDayTime();
        var visit=new ForeignVisitsData.Visit(trip,route,clock+8*24000L,Map.of(r.getUUID(),true));
        r.getIdentity().markForeignVisit(trip,host.id());r.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,ItemStack.EMPTY);
        data.visits.put(trip,visit);
        var pub=new com.bmf.bmfstown.leisure.TavernVisitActivity();
        try{
            h.assertTrue(GuestStay.leisureHost(level,r)==null && !pub.canStart(r,level),"not every member of a caravan is a personal visitor");
            data.namedTravelers.put(trip,person);
            h.assertTrue(GuestStay.leisureHost(level,r)==host && pub.canStart(r,level) && pub.start(r,level),
                    "a real personal visit permits the public room even without a stocked cellar");
            var pos=new BlockPos(1,1,1);h.setBlock(pos,Blocks.BARREL);
            var chest=(net.minecraft.world.Container)level.getBlockEntity(h.absolutePos(pos));
            chest.setItem(0,new ItemStack(Items.HONEY_BOTTLE,2));
            pub.tick(r,level);pub.tick(r,level);
            h.assertTrue(r.getStatus().lastTavernDay()==level.getDayTime()/24000L && r.getMainHandItem().isEmpty()
                    && chest.getItem(0).getCount()==2 && r.getIdentity().townId()==null,
                    "physically arriving starts a social visit, not a drink order, membership or access to stock");
            pub.abort(r,level);
            data.visits.remove(trip);
            h.assertTrue(GuestStay.leisureHost(level,r)==null && !pub.canStart(r,level),"stale visitor identity has no access");
        }finally{data.visits.remove(trip);data.namedTravelers.remove(trip);towns.remove(host.id().toString(),null);}
        h.succeed();
    }

    private static ItemStack visitingSample(UUID town,long seed){
        var result=new ItemStack(com.bmf.bmfstown.ModItems.FINISHED_BOOK.get());
        result.set(com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get(),
                com.bmf.bmfstown.book.BookContent.startWriting(town,"Reader",new com.bmf.bmfstown.book.BookDraft.Idle(seed),1).withProgressAdded(1));
        return result;
    }

    @GameTest(template=TEMPLATE)
    public static void visitingGiftStagingRequiresItsRealLibraryAndFreeSlot(GameTestHelper h){
        var level=h.getLevel();var host=town(h);plaza(h,host);
        var zone=new TownZone(UUID.randomUUID(),"Library",host.min(),host.max());host.addZone(TownWandMode.WORK,zone);
        var shelfPos=new BlockPos(1,1,1);var chestPos=new BlockPos(0,1,1);var readerPos=new BlockPos(1,1,0);
        h.setBlock(shelfPos,Blocks.CHISELED_BOOKSHELF);h.setBlock(chestPos,Blocks.BARREL);
        var shelf=(net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity)level.getBlockEntity(h.absolutePos(shelfPos));
        var chest=(net.minecraft.world.Container)level.getBlockEntity(h.absolutePos(chestPos));
        for(int n=0;n<shelf.getContainerSize();n++)shelf.setItem(n,new ItemStack(Items.BOOK));
        var r=h.spawn(ModEntities.RESIDENT.get(),readerPos);
        r.getIdentity().setProfession(com.bmf.bmfstown.entity.profile.ProfessionType.SCHOLAR);
        r.getIdentity().markForeignVisit(UUID.randomUUID(),host.id());
        var state=new CompoundTag();state.putUUID("OutputLibrary",zone.id());
        UUID home=UUID.randomUUID(),who=UUID.randomUUID();
        state.putUUID("Home",home);state.putUUID("Scholar",who);r.getPersistentData().put(GuestStay.KEY,state);
        var gift=visitingSample(host.id(),719);
        gift.set(com.bmf.bmfstown.ModDataComponents.BOOK_COPIED.get(),true);
        var expectedGift=gift.copy();
        var data=ForeignVisitsData.get(level);data.libraries.add(host.id());
        var market=data.world.chronicle.liveEconomy();var origin=new ForeignEconomy.TownState();
        origin.id=home;origin.active=true;origin.population=12;market.towns.put(home,origin);
        try{
            net.minecraft.world.item.component.CustomData.update(net.minecraft.core.component.DataComponents.CUSTOM_DATA,gift,
                    tag->tag.putString("bmfstown:visitor_volume","donate"));
            r.getInventory().addItem(gift.copy());
            for(int n=0;n<chest.getContainerSize();n++)chest.setItem(n,new ItemStack(Items.STICK));
            h.assertTrue(!GuestStay.study(level,r,host,state)&&r.getInventory().getItems().stream().anyMatch(i->ItemStack.matches(i,gift)),
                    "full shelf and full supply crate retain the actual paid book");
            chest.setItem(0,ItemStack.EMPTY);
            state.putUUID("OutputLibrary",UUID.randomUUID());state.remove("OutputAfter");
            h.assertTrue(!GuestStay.study(level,r,host,state)&&chest.getItem(0).isEmpty(),"no delivery to another library");
            state.putUUID("OutputLibrary",zone.id());state.remove("OutputAfter");GuestStay.study(level,r,host,state);
            h.assertTrue(ItemStack.matches(chest.getItem(0),expectedGift) && !r.getKnowledge().hasReadSeed(719),
                    "unmarked physical item in supply crate, not learned by shelving nor retained in bag");
            h.assertTrue(r.getInventory().getItems().stream().noneMatch(i->ItemStack.matches(i,gift)),"one transfer only");
            state.remove("FindAfter");state.remove("DeskAfter");
            h.setBlock(new BlockPos(2,1,0),Blocks.LECTERN);
            r.getInventory().addItem(new ItemStack(Items.BOOK));r.getInventory().addItem(new ItemStack(Items.INK_SAC));
            var skill=com.bmf.bmfstown.entity.profile.ProfessionType.SCHOLAR.mainSkill();
            int xpBefore=r.getGrowth().skillXp(skill);
            GuestStay.study(level,r,host,state);
            var key=com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get();
            var wip=r.getInventory().getItems().stream().filter(i->i.is(com.bmf.bmfstown.ModItems.WRITING_BOOK.get())).findFirst().orElseThrow();
            var work=wip.get(key);wip.set(key,work.withProgressAdded(work.target()-1));state.putDouble("Fraction",0.99999);
            h.assertTrue(r.getGrowth().skillXp(skill)==xpBefore,"material purchase and beginning uncredited");
            GuestStay.study(level,r,host,state);
            int xpAfter=r.getGrowth().skillXp(skill);
            h.assertTrue(xpAfter>xpBefore,"a newly authored volume gives personal XP even while its shelf is full");
            var authored=r.getInventory().getItems().stream().filter(i->i.is(com.bmf.bmfstown.ModItems.FINISHED_BOOK.get())).findFirst().orElseThrow();
            var authoredWork=ForeignCulture.workIdentity(authored);
            h.assertTrue(!Boolean.TRUE.equals(authored.get(com.bmf.bmfstown.ModDataComponents.BOOK_COPIED.get())),
                    "new authoring produces an authentic original");
            var provenance=authored.getOrDefault(net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                    net.minecraft.world.item.component.CustomData.EMPTY).copyTag().getCompound("BmfWork");
            chest.setItem(1,ItemStack.EMPTY);
            GuestStay.study(level,r,host,state);GuestStay.study(level,r,host,state);
            h.assertTrue(r.getGrowth().skillXp(skill)==xpAfter && chest.getItem(1).isEmpty()
                    && !authored.isEmpty(),"even a free shelf/crate cannot receive the original or award repeat XP");
            // The next physical copy consumes its own paper and ink and has a new volume identity.
            r.getInventory().addItem(new ItemStack(Items.BOOK));r.getInventory().addItem(new ItemStack(Items.INK_SAC));
            state.remove("FindAfter");GuestStay.study(level,r,host,state);
            var copyWip=r.getInventory().getItems().stream().filter(i->i.is(com.bmf.bmfstown.ModItems.WRITING_BOOK.get())).findFirst().orElseThrow();
            var copyContent=copyWip.get(key);
            h.assertTrue(Boolean.TRUE.equals(copyWip.get(com.bmf.bmfstown.ModDataComponents.BOOK_COPIED.get()))
                    && authoredWork.equals(ForeignCulture.workIdentity(copyWip))
                    && r.getInventory().getItems().stream().noneMatch(i->i.is(Items.BOOK)||i.is(Items.INK_SAC)),
                    "gifting a new work is a separate paid copy project");
            copyWip.set(key,copyContent.withProgressAdded(copyContent.target()-1));state.putDouble("Fraction",0.99999);
            GuestStay.study(level,r,host,state);
            GuestStay.study(level,r,host,state);
            var donated=chest.getItem(1);var copiedStamp=donated.getOrDefault(net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                    net.minecraft.world.item.component.CustomData.EMPTY).copyTag().getCompound("BmfWork");
            h.assertTrue(!donated.isEmpty() && Boolean.TRUE.equals(donated.get(com.bmf.bmfstown.ModDataComponents.BOOK_COPIED.get()))
                    && authoredWork.equals(ForeignCulture.workIdentity(donated)) && !authored.isEmpty()
                    && !copiedStamp.getUUID("Volume").equals(provenance.getUUID("Volume")),
                    "only a distinctly stamped physical copy reaches the host");
            h.assertTrue(!ForeignCulture.depositAuthored(level,home,UUID.randomUUID(),authored.copy()),
                    "a false author cannot deposit a new original");
            GuestStay.beforeReturn(level,r);GuestStay.beforeReturn(level,r);
            var archive=ForeignCulture.live(data).shelves.get(home);
            h.assertTrue(archive!=null&&archive.authored==1&&archive.volumes.size()==1
                    && archive.volumes.containsKey(provenance.getUUID("Volume")) && authored.isEmpty(),
                    "the original reaches the actual home collection once");
            h.assertTrue(chest.getItem(0).getCount()==1 && !r.getKnowledge().hasReadSeed(719),"unlisted copy cannot be read from a crate");
        }finally{data.libraries.remove(host.id());market.towns.remove(home);ForeignCulture.live(data).shelves.remove(home);}
        h.succeed();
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
        shelf.setItem(0, sample.copy());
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
            helper.assertTrue(GuestStay.study(level,guest,host,state) && shelf.getItem(0).isEmpty(),
                    "借出才从书架移除实物");
            helper.assertTrue(!guest.getKnowledge().hasReadSeed(1234L) && guest.getInventory().getItems().stream()
                    .anyMatch(i -> idle.equals(i.get(key)) && com.bmf.bmfstown.book.LibraryReturns.isPendingReturn(i)),
                    "真正的待还底本属于接待馆，借出不是读完");
            GuestStay.study(level,guest,host,state);
            int first=state.getInt("ReadTicks");
            GuestStay.study(level,guest,host,state);
            helper.assertTrue(state.getInt("ReadTicks")==first && first>0,"同一游戏刻重入不能增加进度");
            // Resume just before completing actual reading, without forcing any knowledge/reward.
            state.putInt("ReadTicks",com.bmf.bmfstown.config.Config.LEISURE_IDLE_BOOK_READ.get()-1);
            state.remove("LastRead");
            GuestStay.study(level,guest,host,state);
            helper.assertTrue(guest.getKnowledge().hasReadSeed(1234L) && !state.getBoolean("Applied"),
                    "读完给个人学识，不凭空申请定居");
            helper.setBlock(new BlockPos(2,1,0),Blocks.LECTERN);
            guest.getInventory().addItem(new ItemStack(Items.BOOK));
            guest.getInventory().addItem(new ItemStack(Items.INK_SAC));
            GuestStay.study(level,guest,host,state);
            var wip=guest.getInventory().getItems().stream()
                    .filter(i->i.is(com.bmf.bmfstown.ModItems.WRITING_BOOK.get())).findFirst().orElseThrow();
            helper.assertTrue(guest.getInventory().getItems().stream().noneMatch(i->i.is(Items.BOOK)||i.is(Items.INK_SAC))
                    && !state.getBoolean("Applied"),"一本空书和一份墨真实投入实物稿件，不按开工结算");
            var partial=wip.get(key);
            wip.set(key,partial.withProgressAdded(partial.target()-1));state.putDouble("Fraction",0.99999);
            GuestStay.study(level,guest,host,state);
            helper.assertTrue(!state.getBoolean("Applied") && state.getBoolean("HostStudied") && state.getBoolean("Written") && ItemStack.matches(shelf.getItem(0),sample)
                    && guest.getInventory().getItems().stream().filter(i->i.is(com.bmf.bmfstown.ModItems.FINISHED_BOOK.get()))
                    .count()==1 && guest.getInventory().getItems().stream().anyMatch(i->Boolean.TRUE.equals(i.get(
                    com.bmf.bmfstown.ModDataComponents.BOOK_COPIED.get())) && i.get(key).draft().equals(idle.draft())),
                    "原著原样归架，只带走抄本；未向接待馆贡献作品，不授予定居资格");
            GuestStay.study(level,guest,host,state);
            helper.assertTrue(guest.getKnowledge().totalBooksRead()==1 && ItemStack.matches(shelf.getItem(0),sample),
                    "同一作品不重复获得学识，不借走原件");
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

    @GameTest(template = TEMPLATE, batch = "notice_foreign")
    public static void visitArrivalNoticeLinksToKnownForeignDossier(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ForeignVisitsData data = ForeignVisitsData.get(level);
        Town host = town(helper);
        TownSaveData towns = TownSaveData.get(level);
        towns.add(host);
        plaza(helper, host);
        UUID source = UUID.randomUUID();
        addFaction(data, level, source, "Foreign");
        var geo = new ForeignGeography(host.dimension(), host.min().getX() + 3000, host.min().getZ(),
                List.of(), List.of());
        data.world.places.put(source, new ForeignWorld.Place(source, geo, 0, 0, 100, 0));
        ForeignWorld.markKnown(data, host.id(), source, START);
        var route = new ForeignVisitsData.Route(source, host.id());
        var owner = viewer(level, host.min().above());
        var member = viewer(level, host.min().above());
        host.setOwnerId(owner.getUUID());
        host.addMember(owner.getUUID(), "registered");
        host.addMember(member.getUUID(), "member");
        ForeignVisitsData.Visit visit = null;
        try {
            level.addNewPlayer(owner);
            level.addNewPlayer(member);
            visit = start(helper, data, host, route, START);
            Resident guest = (Resident) level.getEntity(visit.remaining().keySet().iterator().next());
            ForeignVisits.announce(guest, "arrived");
            NoticeRecord arrival = NoticeTests.records(level, owner.getUUID()).stream()
                    .filter(r -> NoticeTests.hasKey(r.text, "msg.bmfstown.foreign.arrived"))
                    .findFirst().orElse(null);
            helper.assertTrue(arrival != null, "真实来访到达写入贸易/迁徙通知");
            int factionIndex = NoticeTests.linkIndex(arrival.text, NoticeNode.LinkType.FOREIGN);
            helper.assertTrue(factionIndex >= 0, "来访通知把商团名做成外镇档案链接");
            NoticeNode link = NoticeActions.linkAt(arrival.text, factionIndex);
            helper.assertTrue(link != null && source.equals(link.refA()) && host.id().equals(link.refB()),
                    "外镇档案链接携带商团与接待镇编号");
            var opened = NoticeActions.activate(owner, arrival.id, factionIndex);
            helper.assertTrue(opened.ok() && opened.message() == null && opened.waypoint() == null,
                    "管理者点击来访通知外镇链接可直达已知外镇档案");
            NoticeRecord memberArrival = NoticeTests.records(level, member.getUUID()).stream()
                    .filter(r -> NoticeTests.hasKey(r.text, "msg.bmfstown.foreign.arrived"))
                    .findFirst().orElse(null);
            helper.assertTrue(memberArrival != null
                            && NoticeTests.linkIndex(memberArrival.text, NoticeNode.LinkType.FOREIGN) >= 0
                            && NoticeTests.linkIndex(memberArrival.text, NoticeNode.LinkType.FOREIGN) == factionIndex,
                    "同一来访通知对每名成员使用一致的可点击外镇档案入口");
            // 本模组成员即拥有档案查看权限；非成员根本不写入城镇通知，
            // 点击重验的拒绝路径由 NoticeTests.activateRevalidatesAndWaypointsFollowLiveObjects 覆盖。
            var openedMember = NoticeActions.activate(member, memberArrival.id, factionIndex);
            helper.assertTrue(openedMember.ok() && openedMember.message() == null && openedMember.waypoint() == null,
                    "普通成员点击来访通知外镇链接同样可打开档案");
        } finally {
            if (visit != null) {
                discard(level, visit);
                data.visits.remove(visit.id());
            }
            data.nextVisit.remove(route);
            data.world.places.remove(source);
            data.factions.remove(source);
            data.world.discovered.remove(route);
            towns.remove(host.id().toString(), null);
            level.removePlayerImmediately(owner, Entity.RemovalReason.DISCARDED);
            level.removePlayerImmediately(member, Entity.RemovalReason.DISCARDED);
        }
        helper.succeed();
    }

    @GameTest(template = TEMPLATE, batch = "visitor_warning")
    public static void visitorWarningRequiresHost(GameTestHelper helper) {
        var level = helper.getLevel();
        var host = town(helper);
        var data = data(helper);
        var passer = viewer(level, host.min().above());
        var member = new net.neoforged.neoforge.common.util.FakePlayer(level,
                new com.mojang.authlib.GameProfile(UUID.randomUUID(), "HostMember"));
        member.setPos(host.min().above().getBottomCenter());
        try {
            level.addNewPlayer(passer);
            ForeignVisits.warning(data, level, host, true);
            helper.assertTrue(data.alerts.get(host.id()) == -1, "仅有无关玩家路过不能消耗预警");
            host.setOwnerId(member.getUUID());
        host.addMember(member.getUUID(),"registered");
            level.addNewPlayer(member);
            ForeignVisits.warning(data, level, host, true);
            helper.assertTrue(NoticeTests.countKey(level, member.getUUID(),
                    "town.bmfstown.foreign.warning") == 1 && data.alerts.get(host.id()) == 72000, "责任人首次回镇预警一次");
            ForeignVisits.warning(data, level, host, true);
            helper.assertTrue(data.alerts.get(host.id()) == 71960, "每轮只扣实际模拟刻");
            member.setPos(host.min().offset(10, 1, 0).getBottomCenter());
            ForeignVisits.warning(data, level, host, true);
            member.setPos(host.min().above().getBottomCenter());
            data = reload(data, level);
            ForeignVisits.warning(data, level, host, true);
            helper.assertTrue(NoticeTests.countKey(level, member.getUUID(),
                    "town.bmfstown.foreign.warning") == 1 && data.alerts.get(host.id()) == 71960, "跨界和重载不重复提示");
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
                            && secondAp.state() == ForeignCalendar.State.LANDING_FAILED
                            && data.nextVisit.get(first) == START && data.nextVisit.get(second) == START,
                    "落脚失败后重试同一预约，不重抽也不切换另一条商路");
            long firstDue = firstAp.due();
            ForeignVisits.schedule(data, level, List.of(host), START);
            helper.assertTrue(data.pendingAppointment(first).due() == firstDue
                            && data.pendingAppointment(second).state() == ForeignCalendar.State.LANDING_FAILED,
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
        Town host = townWithId(helper, new UUID(0x2271L, 0x82L));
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
            helper.assertTrue(data.visits.isEmpty(),"独立广场白板生成应已取消");
            ForeignVisits.schedule(data,level,List.of(host),START+ForeignVisits.DAY);
            helper.assertTrue(data.visits.isEmpty() && data.nextVisit.get(route)==annualDue,"没有个人来访动机时不会打乱年度商约");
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
    public static void personalVisitorKeepsOwnIdentityAndDoesNotTakeAnnualBooking(GameTestHelper helper) {
        var level=helper.getLevel(); var host=town(helper); plaza(helper,host);
        UUID source=UUID.randomUUID();
        var data=dataWithPlace(level,host,source,16,false); var route=new ForeignVisitsData.Route(source,host.id());
        var person=extraPerson(data,source); var initialLeader=data.factions.get(source).person().copy();
        long due=START+60*ForeignVisits.DAY; data.nextVisit.put(route,due);
        helper.assertTrue(ForeignVisits.beginForPerson(data,level,host,route,START,1,true,person),"真实非领队人物可出访");
        var v=data.visits.values().iterator().next(); Resident guest=namedGuest(level,v);
        try {
            helper.assertTrue(person.equals(data.visitingPerson(v)) && ForeignWorld.knownPerson(data,host,person)
                    && initialLeader.equals(data.factions.get(source).person())
                    && !data.personIsAway(source) && data.visiting(person) && v.endsAt()==START+8*ForeignVisits.DAY
                    && !ForeignVisits.beginForPerson(data,level,host,route,START,1,true,person)
                    && data.nextVisit.get(route)==due,"独行八日、本人唯一，不占用领队或商约");
            var restored=reload(data,level);var loaded=restored.visits.get(v.id());
            var snapshot=ForeignVisits.archive(guest);snapshot.putString("P3IdentityProof","actualVisitor");
            restored.returnMember(loaded,guest.getUUID(),snapshot,false,true);
            helper.assertTrue(!restored.visiting(person) && restored.world.people.get(person).archive.getString("P3IdentityProof").equals("actualVisitor")
                    && !restored.factions.get(source).person().contains("P3IdentityProof")
                    && restored.world.people.get(person).home.equals(source),"归途回写真实人物而不覆写领队");
        } finally {discard(level,v);}
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void personalLandingRetryPersistsActualPerson(GameTestHelper helper) {
        var level=helper.getLevel(); var host=town(helper); plaza(helper,host);UUID source=UUID.randomUUID();
        var data=dataWithPlace(level,host,source,16,false);var route=new ForeignVisitsData.Route(source,host.id());
        UUID person=extraPerson(data,source);
        for(int x=0;x<3;x++)for(int z=0;z<3;z++)helper.setBlock(new BlockPos(x,0,z),Blocks.MAGMA_BLOCK);
        var booking=new PersonalJourneys.Booking(person,source,host.id(),START/ForeignVisits.DAY);
        data.personalBookings.put(person,booking);
        PersonalJourneys.consider(data,level,host,List.of(route),START);
        helper.assertTrue(data.visits.isEmpty() && data.personalBookings.containsKey(person),"落脚未成功不能进入或扣除人物");
        data=reload(data,level);
        helper.assertTrue(booking.equals(data.personalBookings.get(person)),"重载保留具体人物及接待镇");
        helper.setBlock(new BlockPos(1,0,1),Blocks.STONE);
        PersonalJourneys.consider(data,level,host,List.of(route),START);
        var visit=data.visits.values().iterator().next();
        try {helper.assertTrue(visit.route().equals(route) && person.equals(data.visitingPerson(visit))
                && data.personalBookings.isEmpty(),"迁入点恢复后仍按同一人物预约入场");}
        finally {discard(level,visit);}
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void annualAndDifferentSoloTravelersCoexist(GameTestHelper helper) {
        var level=helper.getLevel();var host=town(helper);plaza(helper,host);UUID source=UUID.randomUUID();
        var data=dataWithPlace(level,host,source,24,false);UUID a=extraPerson(data,source),b=extraPerson(data,source);
        var route=new ForeignVisitsData.Route(source,host.id());data.nextVisit.put(route,START);
        var at=START/ForeignVisits.DAY;data.personalBookings.put(a,new PersonalJourneys.Booking(a,source,host.id(),at));
        data.personalBookings.put(b,new PersonalJourneys.Booking(b,source,host.id(),at));
        // Keep a third actual caretaker at home while the leader, two visitors and caravan escorts travel.
        extraPerson(data,source);
        var player=viewer(level,host.min().offset(5,1,0));level.addNewPlayer(player);
        try {
            ForeignVisits.schedule(data,level,List.of(host),START);
            helper.assertTrue(data.visits.size()==3 && data.visiting(a) && data.visiting(b) && data.personIsAway(source),
                "年度队伍与两个独立人物在同镇并存");
            var loaded=reload(data,level);
            helper.assertTrue(loaded.visits.size()==3 && loaded.visiting(a) && loaded.visiting(b)
                && loaded.namedTravelers.size()==2 && loaded.nextVisit.get(route)>START,"重载后身份不混合，商期只推进一次");
            ForeignVisits.schedule(loaded,level,List.of(host),START);
            helper.assertTrue(loaded.visits.size()==3,"同日重入不新增访团");
        }finally{for(var v:List.copyOf(data.visits.values()))discard(level,v);level.removePlayerImmediately(player,Entity.RemovalReason.DISCARDED);}
        helper.succeed();
    }

    private static UUID extraPerson(ForeignVisitsData data,UUID source) {
        UUID id=UUID.randomUUID();
        data.world.people.put(id,new ForeignWorld.Person(id,source,"Roving Scholar",data.factions.get(source).person().copy(),source));
        return id;
    }

    @GameTest(template=TEMPLATE)
    public static void readinessUsesRealLossesAndProtectsRecovery(GameTestHelper h) {
        long rich=HostileReadiness.restDays(180,150,0,100,20,0);
        long poor=HostileReadiness.restDays(20,5,10,50,20,0);
        long lost=HostileReadiness.restDays(20,5,10,50,20,17);
        h.assertTrue(rich>=24 && poor<=96 && poor>rich && lost>96,"兵力短缺延长休养，重损后超过一年");
        var ledger=new HostileEncountersData(); UUID source=UUID.randomUUID();
        ledger.observeDay(25);ledger.nextActionDay.put(source,80L);
        ledger.observeDay(10);
        var restored=HostileEncountersData.load(ledger.save(new CompoundTag(),h.getLevel().registryAccess()),h.getLevel().registryAccess());
        h.assertTrue(restored.nextActionDay.get(source)==65L && restored.observedDay==10,"回拨、重载保留剩余冷却");
        h.succeed();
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
