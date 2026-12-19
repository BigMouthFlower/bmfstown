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
        local.getIdentity().setTownId(host.id());
        local.getIdentity().setHousing(zone.id(), 1);
        GuestStay.findBed(level, guest, host);
        helper.assertTrue(!guest.isSleeping(), "未躺下的已分房住户也要预留床位");
        local.getIdentity().setHousing(null, 0);
        local.startSleeping(head);
        GuestStay.findBed(level, guest, host);
        helper.assertTrue(!guest.isSleeping() && local.isSleeping(), "不得挤走已睡下的住户");
        local.stopSleeping();
        GuestStay.findBed(level, guest, host);
        helper.assertTrue(guest.isSleeping() && guest.getIdentity().housingZoneId() == null, "仅临时使用空床");
        helper.assertTrue(!GuestStay.yieldBed(level, guest, host), "没有等待的本地住户可继续睡");
        local.getIdentity().setHousing(zone.id(), 2);
        helper.assertTrue(GuestStay.yieldBed(level, guest, host), "住户回来后应让床");
        GuestStay.release(guest);
        helper.assertTrue(!guest.isSleeping() && !HousingZones.isBedOccupied(level, head)
                && !level.getBlockState(head).getValue(net.minecraft.world.level.block.BedBlock.OCCUPIED), "离场释放床位");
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
