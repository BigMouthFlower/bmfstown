package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ForeignWorldTests {
    private static final String TEMPLATE = "smoketests.empty3x3x3";
    private static final long DAY = 24_000L;
    private static final long START = 100 * DAY;

    private static Town host(ServerLevel level, int x) {
        return new Town(UUID.randomUUID(), "Test", "Tester", level.dimension().location().toString(),
                new BlockPos(x - 9, 10, -9), new BlockPos(x + 9, 20, 9));
    }
    private static ForeignVisitsData seed(ServerLevel level, Town host) {
        var data = new ForeignVisitsData();
        for (int i = 0; i < 8; i++) ForeignWorld.tick(data, level, List.of(host), START);
        return data;
    }
    private static ForeignVisitsData reload(ForeignVisitsData data, ServerLevel level) {
        return ForeignVisitsData.load(data.save(new CompoundTag(), level.registryAccess()), level.registryAccess());
    }

    @GameTest(template = TEMPLATE, batch = "foreignWorld")
    public static void radialOverlapAndRebuild(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var first = host(level, 5_000_000);
        var second = host(level, 5_000_001);
        var far = host(level, -5_000_000);
        var d = seed(level, first);
        var near = ForeignDiplomacy.neighbors(d, first, false);
        h.assertTrue(near.size() >= 4 && near.size() <= 6, "首镇常规圈必须有 4–6 个邻居");
        h.assertTrue(near.stream().allMatch(n -> n.blocks() >= 2000 && n.blocks() <= 6000), "初始距离越界");
        h.assertTrue(ForeignDiplomacy.neighbors(d, second, false).stream().map(ForeignDiplomacy.Neighbor::id)
                .toList().containsAll(near.stream().map(ForeignDiplomacy.Neighbor::id).toList()), "邻镇没有共享身份");
        for (int i = 0; i < 12; i++) ForeignWorld.tick(d, level, List.of(host(level, 5_000_000)), START);
        h.assertTrue(d.world.places.size() == near.size(), "同地反复建镇刷出额外外镇");
        h.assertTrue(ForeignDiplomacy.neighbors(d, far, true).isEmpty(), "远镇收到越界邻居");
        for (int i = 0; i < 8; i++) ForeignWorld.tick(d, level, List.of(far), START);
        h.assertTrue(ForeignDiplomacy.neighbors(d, far, false).size() >= 4, "远处新镇没有独立邻居");
        for (var p : d.world.places.values()) {
            h.assertTrue(!level.hasChunkAt(new BlockPos(p.geo.x(), 64, p.geo.z())), "采样加载了远处区块");
            h.assertTrue(p.founded >= 4 && p.founded < 100, "共同前史窗口错误");
            int count = d.world.residents(p.id).size() + 1;
            h.assertTrue(p.population < 20 ? count >= 2 && count <= 4
                    : p.population < 50 ? count >= 4 && count <= 8 : count >= 8 && count <= 15,
                    "起始规模与人数不符");
            h.assertTrue(d.world.history.forTown(p.id).stream().allMatch(f -> f.day() >= p.founded),
                    "存在早于建镇的史实");
        }
        h.succeed();
    }

    @GameTest(template = TEMPLATE, batch = "foreignWorld")
    public static void circleBoundariesAndPageValidation(GameTestHelper h) {
        var level = h.getLevel();
        var host = host(level, 0);
        var d = seed(level, host);
        UUID id = d.factions.keySet().iterator().next();
        for (int i = 0; i < 70; i++) ForeignWorld.adjust(d, id, host.id(), -1, START + i);
        h.assertTrue(ForeignWorld.relation(d, host.id(), id) == -70 && !ForeignWorld.eligible(d, host, id)
                && ForeignWorld.nearby(d, host, id), "敌对只能拦截正常来访");
        var info = ForeignDiplomacy.overview(d, host, false, id);
        h.assertTrue(info.standing().getString().endsWith(" -70") && !info.geography().getString().isEmpty()
                        && ForeignDiplomacy.overview(d, host(level, 50_000), true, id).standing().getString().isEmpty(),
                "外交列表只显示相对当前本镇的实际关系与可见地理摘要");
        var page = ForeignDiplomacy.detail(d, level, host, false, id, 0);
        h.assertTrue(page.totalPages() > 5 && page.lines().size() == 24, "长历史分页失败");
        h.assertTrue(ForeignDiplomacy.detail(d, level, host, false, id, -1).lines().isEmpty()
                && ForeignDiplomacy.detail(d, level, host, false, id, Integer.MAX_VALUE).lines().isEmpty()
                && ForeignDiplomacy.detail(d, level, host(level, 50_000), true, id, 0).lines().isEmpty(), "页或距离越界");
        var geo = new ForeignGeography(host.dimension(), 6000, 1, List.of(), List.of());
        h.assertTrue(!geo.visible(host, false) && geo.visible(host, true)
                && new ForeignGeography(host.dimension(), 7200, 9600, List.of(), List.of()).visible(host, true)
                && !new ForeignGeography(host.dimension(), 7201, 9600, List.of(), List.of()).visible(host, true)
                && !new ForeignGeography("foreign:test", 0, 0, List.of(), List.of()).visible(host, true), "维度或圆边界错误");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, batch = "foreignWorld")
    public static void legacyMigrationKeepsLiveRoute(GameTestHelper h) {
        var level = h.getLevel();
        var host = host(level, 0);
        var legacy = new ForeignVisitsData();
        ForeignVisits.createFaction(legacy, level, BlockPos.ZERO, START);
        var f = legacy.factions.values().iterator().next();
        var route = new ForeignVisitsData.Route(f.id(), host.id());
        UUID visit = UUID.randomUUID(), member = UUID.randomUUID();
        long deadline = START + 3 * DAY;
        legacy.nextVisit.put(route, deadline + 17 * DAY);
        legacy.visits.put(visit, new ForeignVisitsData.Visit(visit, route, deadline, new LinkedHashMap<>(Map.of(member, true))));
        var tag = legacy.save(new CompoundTag(), level.registryAccess());
        tag.remove("World");
        var migrated = ForeignVisitsData.load(tag, level.registryAccess());
        ForeignWorld.tick(migrated, level, List.of(host), START);
        ForeignWorld.arrival(migrated, host.id(), f.id(), visit, START);
        ForeignWorld.arrival(migrated, host.id(), f.id(), visit, START);
        var d = reload(migrated, level);
        h.assertTrue(f.equals(d.factions.get(f.id())) && d.visits.get(visit).endsAt() == deadline
                && d.personIsAway(f.id()) && d.nextVisit.get(route) == deadline + 17 * DAY, "升级破坏了原领队或在途单");
        var arrived = d.world.history.forTown(host.id());
        h.assertTrue(arrived.size() == 1 && d.world.history.forTown(f.id()).contains(arrived.getFirst()), "同次来访被重复保存");
        d.observeTime(deadline);
        d.returnMember(d.visits.get(visit), member, null, true);
        h.assertTrue(reload(d, level).world.history.forTown(host.id()).stream().filter(v -> v.kind().equals("death"))
                .count() == 1 && d.factions.get(f.id()).deceased(), "原镇没有唯一的访客死亡事实");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, batch = "foreignWorld")
    public static void budgetLeapRollbackAndAbsence(GameTestHelper h) {
        var level = h.getLevel();
        var host = host(level, 100);
        var d = seed(level, host);
        long jump = START + 333 * DAY;
        ForeignWorld.tick(d, level, List.of(), jump);
        long processed = d.world.places.values().stream().filter(p -> p.month > 30).count();
        h.assertTrue(processed <= ForeignWorld.BUDGET && processed > 0, "首脉冲越过预算或完全休眠");
        for (int i = 0; i < 20; i++) ForeignWorld.tick(d, level, List.of(), jump);
        int history = d.world.history.size();
        var second = reload(d, level);
        for (int i = 0; i < 20; i++) {
            ForeignWorld.tick(second, level, List.of(), START);
            ForeignWorld.tick(second, level, List.of(), jump);
        }
        h.assertTrue(second.world.history.size() == history && second.world.places.values().stream()
                .allMatch(p -> p.fallen || p.month == (jump / DAY - p.founded) / ForeignWorld.MONTH),
                "时间倒拨重算或离线未推进");
        h.assertTrue(d.visits.isEmpty() && second.visits.isEmpty(), "后台模拟伪造了实际出访");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, batch = "foreignWorld")
    public static void fallAndUniqueExile(GameTestHelper h) {
        var level = h.getLevel();
        var host = host(level, 0);
        var d = seed(level, host);
        var places = List.copyOf(d.world.places.values());
        var p = places.getFirst();
        var q = places.get(1);
        var participants = d.world.residents(p.id);
        var route = new ForeignVisitsData.Route(p.id, host.id());
        var visit = new ForeignVisitsData.Visit(UUID.randomUUID(), route, START + DAY,
                new LinkedHashMap<>(Map.of(UUID.randomUUID(), true)));
        d.visits.put(visit.id(), visit);
        d.world.fall(d, p, q, 101);
        int facts = d.world.history.size();
        d.world.fall(d, p, q, 101);
        h.assertTrue(facts == d.world.history.size() && !ForeignWorld.eligible(d, host, p.id)
                && d.personIsAway(p.id) && d.world.residents(p.id).isEmpty(), "覆灭重复或托管失效");
        for (var person : participants) {
            h.assertTrue(person.origin.equals(p.id) && !p.id.equals(person.home), "流亡人物丢失原籍或仍在覆灭地活动");
        }
        d.observeTime(START + DAY);
        d.returnMember(visit, visit.remaining().keySet().iterator().next(), null, false);
        var restored = reload(d, level);
        h.assertTrue(restored.world.history.forTown(p.id).stream().filter(t -> visit.id().equals(t.visit())
                && t.kind().equals("exile")).count() == 1 && restored.world.people.size() == d.world.people.size(),
                "出访期间故乡覆灭未按访客身份处理");
        h.assertTrue(ForeignWorld.exileAvailable(restored, host, p.id), "已流亡的领队不能另行申请定居");
        // 只验证本镇发现逻辑；本例不抽取季节事件（否则可能独立成立另一个镇）。
        restored.world.places.values().forEach(place -> place.month = 100);
        ForeignWorld.tick(restored, level, List.of(host), 123 * DAY);
        h.assertTrue(restored.world.places.size() == places.size(), "覆灭后立即补镇");
        ForeignWorld.tick(restored, level, List.of(host), 125 * DAY);
        h.assertTrue(restored.world.places.size() == places.size() + 1
                && restored.world.places.values().stream().anyMatch(place -> place.founded == 125), "补镇伪造前史");
        h.succeed();
    }
}
