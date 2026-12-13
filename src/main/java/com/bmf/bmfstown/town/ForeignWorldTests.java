package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
    public static void legacyPersonalProductsStayRetired(GameTestHelper h) {
        var level = h.getLevel();
        var host = host(level, 0);
        var source = seed(level, host);
        var tag = source.save(new CompoundTag(), level.registryAccess());
        var world = tag.getCompound("World");
        var places = world.getList("Places", Tag.TAG_COMPOUND);
        world.putInt("NextTown", 0);
        for (int i = 1; i < places.size(); i++) places.getCompound(i).putLong("Month", 100);
        var place = places.getCompound(0);
        UUID id = place.getUUID("Id");
        // 旧档：沙漠、原生兔、带有个人产业的具名人物。首月推进不触发季度事件。
        var biomes = new ListTag();
        biomes.add(StringTag.valueOf("minecraft:desert"));
        var products = new ListTag();
        for (String item : List.of("minecraft:rabbit", "minecraft:sand", "minecraft:sandstone")) {
            products.add(StringTag.valueOf(item));
        }
        place.put("Biomes", biomes);
        place.put("Products", products);
        place.putLong("Founded", START / DAY);
        place.putLong("Month", 0);
        var people = world.getList("People", Tag.TAG_COMPOUND);
        for (Tag row : people) ((CompoundTag)row).putString("Activity", "minecraft:book");
        var old = source.world.residents(id).getFirst();
        var restored = ForeignVisitsData.load(tag, level.registryAccess());
        var person = restored.world.people.get(old.id);
        Set<String> local = Set.of("minecraft:rabbit", "minecraft:sand", "minecraft:sandstone", "minecraft:cactus");
        h.assertTrue(person.origin.equals(old.origin) && person.home.equals(old.home)
                && person.archive.equals(old.archive) && person.name.equals(old.name)
                && restored.factions.get(id).equals(source.factions.get(id)), "旧档人物身份或档案变化");
        h.assertTrue(ForeignWorld.products(restored, id).equals(local)
                && ForeignWorld.tradeRegions(restored, id).equals(List.of("minecraft:desert"))
                && ForeignWorld.tradePopulation(restored, id) == place.getInt("Population"), "旧档物产或规模异常");
        var summary = ForeignDiplomacy.detail(restored, level, host, false, id, 0);
        long rows = summary.lines().stream().filter(c -> c.getContents() instanceof TranslatableContents text
                && text.getKey().equals("diplomacy.bmfstown.resident") && text.getArgs().length == 2).count();
        h.assertTrue(rows == restored.world.residents(id).size(), "外交人物行丢失或仍带个人产出");
        ForeignWorld.tick(restored, level, List.of(), START + ForeignWorld.MONTH * DAY);
        h.assertTrue(restored.world.places.get(id).month == 1 && ForeignWorld.products(restored, id).equals(local),
                "月度推进未执行或重新分配了个人产出");
        var saved = restored.save(new CompoundTag(), level.registryAccess()).getCompound("World");
        for (Tag row : saved.getList("People", Tag.TAG_COMPOUND)) {
            h.assertTrue(!((CompoundTag)row).contains("Activity"), "废弃的物产字段继续写回存档");
        }
        restored.world.residents(id).forEach(p -> p.home = null);
        h.assertTrue(ForeignWorld.products(reload(restored, level), id).equals(local), "居民迁出或重载更改了物产");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, batch = "foreignWorld")
    public static void regionalSupplyIsNotCargo(GameTestHelper h) {
        var data = new ForeignVisitsData();
        var id = UUID.randomUUID();
        var geo = new ForeignGeography("minecraft:overworld", 10, 10,
                List.of("minecraft:badlands", "minecraft:jungle"), List.of("minecraft:parrot"));
        var place = new ForeignWorld.Place(id, geo, 0, 0, 8, 0);
        data.world.places.put(id, place);
        var small = ForeignWorld.products(data, id);
        h.assertTrue(small.containsAll(List.of("minecraft:parrot", "minecraft:raw_gold", "minecraft:bamboo",
                "minecraft:cocoa_beans")) && !small.contains("minecraft:oak_log"), "小镇失去特色或空补橡木");
        place.population = 100;
        h.assertTrue(small.equals(ForeignWorld.products(data, id)) && ForeignWorld.tradePopulation(data, id) == 100,
                "人口变化不应改变产地");
        place.fallen = true;
        h.assertTrue(ForeignWorld.products(data, id).isEmpty() && ForeignWorld.tradePopulation(data, id) == 0
                && ForeignWorld.tradeRegions(data, id).isEmpty(), "覆灭后仍向新货单提供货物");
        h.assertTrue(new ForeignGeography("minecraft:overworld", 0, 0, List.of("minecraft:the_void",
                "custom:desert"), List.of()).products().isEmpty(), "未知群系不应凭空补货");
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
