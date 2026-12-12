package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.chronicle.Chronicle;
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

import java.util.List;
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
        data.nextVisit.put(route, START);
        helper.assertTrue(!ForeignVisits.beginVisit(data, level, host, route, START),
                "已有到期预约也不能绕过广场");
        ForeignVisits.schedule(data, level, List.of(host), START);
        plaza(helper, host);
        ForeignVisits.schedule(data, level, List.of(host), START);
        long due = data.nextVisit.get(route);
        helper.assertTrue(due >= START + 15 * ForeignVisits.DAY && due <= START + 25 * ForeignVisits.DAY,
                "新广场的首次预约从登记后重新计算");
        helper.assertTrue(!ForeignVisits.beginVisit(data, level, host, route, due - 1), "日期未到不应刷人");
        helper.assertTrue(data.visits.isEmpty(), "失败的出访没有现场名单");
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
            var visits = Chronicle.page(level, host.id(), "城镇", personId, Long.MAX_VALUE, 3);
            helper.assertTrue(visits.size() == 2 && visits.getFirst().firstName().equals("GameTest guest")
                            && visits.getLast().firstName().equals(firstName),
                    "按长期人物编号可回看两趟，姓名保留当趟快照，重载不重记");
            var reloaded = Chronicle.testOnlyPageAfterReload(level, host.id(), "城镇", personId, Long.MAX_VALUE, 3);
            var shown = Chronicle.forDisplay(level, host.id(), reloaded.getLast(),
                    com.bmf.bmfstown.chronicle.HistoryNames.get(level));
            helper.assertTrue(reloaded.getLast().firstName().equals(firstName)
                    && shown.firstName().equals("GameTest guest") && shown.text().contains("来客：GameTest guest、")
                    && shown.guests().size() == firstRoster.size()
                    && "GameTest guest".equals(data.archivedName(personId, level.registryAccess())),
                    "重载后使用长期访客名和原有队员，旧的到访姓名快照不变");
            helper.assertTrue(Chronicle.page(level, host.id(), "城镇", firstGuest.getUUID(), Long.MAX_VALUE, 3).isEmpty(),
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
            helper.assertTrue(Chronicle.page(level, host.id(), "城镇", template.personId(), Long.MAX_VALUE, 3).size() == 1,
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
