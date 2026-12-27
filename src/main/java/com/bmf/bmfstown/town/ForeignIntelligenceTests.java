package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ForeignIntelligenceTests {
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

    private static String text(ForeignDiplomacy.Page page) {
        return page.lines().stream().map(Component::getString).reduce("", (a, b) -> a + "\n" + b);
    }

    private static boolean hasKey(List<Component> lines, String key) {
        for (Component line : lines) {
            if (line.getContents() instanceof TranslatableContents t && t.getKey().equals(key)) return true;
        }
        return false;
    }

    private static boolean hasKnownSource(List<Component> lines, String sourceKey) {
        for (Component line : lines) {
            if (line.getContents() instanceof TranslatableContents t
                    && t.getKey().equals("diplomacy.bmfstown.known_source")
                    && t.getArgs().length == 1 && t.getArgs()[0] instanceof Component value
                    && value.getContents() instanceof TranslatableContents inner
                    && inner.getKey().equals(sourceKey)) return true;
        }
        return false;
    }

    @GameTest(template = TEMPLATE, batch = "foreignIntelligence")
    public static void arrivalNeedsPresentPersonAndSettledIsRememberedPerHost(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var first = host(level, 5_300_000);
        var second = host(level, 5_300_001);
        var d = seed(level, first);
        var id = d.factions.keySet().iterator().next();
        var f = d.factions.get(id);
        var route = new ForeignVisitsData.Route(id, first.id());
        var anonymous = new ForeignVisitsData.Visit(UUID.randomUUID(), route, START + 3 * DAY,
                new LinkedHashMap<>(Map.of(UUID.randomUUID(), false)));
        d.visits.put(anonymous.id(), anonymous);
        ForeignWorld.arrival(d, first.id(), id, anonymous.id(), START);
        h.assertTrue(!ForeignIntelligence.knows(d, first, f.personId()),
                "匿名商队到访不能让本镇凭空认识留守领队");
        var named = new ForeignVisitsData.Visit(UUID.randomUUID(), route, START + 3 * DAY,
                new LinkedHashMap<>(Map.of(UUID.randomUUID(), true)));
        d.visits.put(named.id(), named);
        ForeignWorld.arrival(d, first.id(), id, named.id(), START);
        h.assertTrue(ForeignIntelligence.knows(d, first, f.personId())
                        && ForeignIntelligence.knownSource(d, first.id(), f.personId()).equals(ForeignIntelligence.ARRIVAL)
                        && ForeignIntelligence.knownDay(d, first.id(), f.personId()) == START / DAY
                        && !ForeignIntelligence.knows(d, second, f.personId()),
                "只有真实在场的本人让接待镇按人记住，且按接待镇隔离");
        var restored = reload(d, level);
        h.assertTrue(ForeignIntelligence.knows(restored, first, f.personId())
                        && ForeignIntelligence.knownDay(restored, first.id(), f.personId()) == START / DAY
                        && !ForeignIntelligence.knows(restored, second, f.personId()),
                "认识来源与日期持久保存并保持按接待镇隔离");
        ForeignWorld.settled(d, id, second.id(), f.personId(), START + DAY);
        h.assertTrue(ForeignIntelligence.knows(d, second, f.personId())
                        && ForeignIntelligence.knownSource(d, second.id(), f.personId()).equals(ForeignIntelligence.SETTLED)
                        && ForeignIntelligence.knownDay(d, second.id(), f.personId()) == START / DAY + 1
                        && ForeignIntelligence.knownDay(d, first.id(), f.personId()) == START / DAY,
                "定居让接待镇记住本人并保留原接待镇日期");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, batch = "foreignIntelligence")
    public static void legacySaveRestoresKnownPeopleFromHostGuestEvidence(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var host = host(level, 5_320_000);
        var d = seed(level, host);
        var id = d.factions.keySet().iterator().next();
        var other = d.factions.keySet().stream().filter(key -> !key.equals(id)).findFirst().orElseThrow();
        UUID person = UUID.randomUUID();
        UUID unrelated = UUID.randomUUID();
        d.world.note(d, "arrival", 88, id, host.id(), person, UUID.randomUUID(), 0);
        d.world.note(d, "settled", 90, id, host.id(), person, null, 0);
        d.world.note(d, "death", 91, id, other, unrelated, null, 0);
        var tag = d.save(new CompoundTag(), level.registryAccess());
        var world = tag.getCompound("World");
        world.remove("KnownPeople");
        var restored = ForeignVisitsData.load(tag, level.registryAccess());
        h.assertTrue(ForeignIntelligence.knows(restored, host, person)
                        && ForeignIntelligence.knownSource(restored, host.id(), person).equals("arrival")
                        && ForeignIntelligence.knownDay(restored, host.id(), person) == 88
                        && !ForeignIntelligence.knows(restored, host, unrelated),
                "旧档应按有主客证据的到访史恢复认识来源日期，不把外部传闻当认识");
        var again = ForeignVisitsData.load(restored.save(new CompoundTag(), level.registryAccess()), level.registryAccess());
        h.assertTrue(ForeignIntelligence.knows(again, host, person)
                        && ForeignIntelligence.knownDay(again, host.id(), person) == 88,
                "迁移后的认识记录再次保存与重载保持稳定");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, batch = "foreignIntelligence")
    public static void unknownPeopleAndEventsAreFilteredBeforePagingAndStatusIsLive(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var host = host(level, 5_340_000);
        var d = seed(level, host);
        var id = d.factions.keySet().iterator().next();
        var f = d.factions.get(id);
        var places = List.copyOf(d.world.places.values());
        var target = places.stream().filter(p -> p.id.equals(id)).findFirst().orElseThrow();
        var other = places.stream().filter(p -> !p.id.equals(id)).findFirst().orElseThrow();
        UUID resident = UUID.randomUUID();
        UUID hidden = UUID.randomUUID();
        var knownPerson = new ForeignWorld.Person(resident, id, "KnownResident", new CompoundTag(), id);
        d.world.people.put(resident, knownPerson);
        ForeignIntelligence.remember(d, host.id(), resident, ForeignIntelligence.ARRIVAL, 80);
        String unknownName = "HiddenOutsider";
        d.world.history.add(new ForeignHistory.Fact("death", 99, id, null, hidden, null, 0,
                "", "", unknownName));
        d.world.history.add(new ForeignHistory.Fact("death", 85, id, null, resident, null, 0,
                "", "", "KnownResident"));
        for (int i = 0; i < 20; i++) {
            d.world.history.add(new ForeignHistory.Fact("population", 100 + i, id, null, null, null, 1,
                    "", "", ""));
        }
        var detail = ForeignDiplomacy.detail(d, level, host, false, id, 0, START);
        String all = text(detail);
        String leaderName = d.archivedName(f.personId(), level.registryAccess());
        if (leaderName == null || leaderName.isBlank()) leaderName = target.leaderName;
        h.assertTrue(leaderName != null && !leaderName.isBlank()
                        && !all.contains(leaderName) && !all.contains(unknownName),
                "未知领队与未知人物专属事件不能把姓名发给客户端");
        h.assertTrue(!hasKey(detail.lines(), "diplomacy.bmfstown.leader"), "未知领队不能产生任何占位或状态行");
        h.assertTrue(all.contains("KnownResident"), "认识的人物应显示");
        long visible = d.world.history.forTown(id).stream()
                .filter(fact -> fact.person() == null || ForeignIntelligence.knows(d, host.id(), fact.person())).count();
        long dates = 0;
        for (int page = 0; page < detail.totalPages(); page++) {
            for (var line : ForeignDiplomacy.detail(d, level, host, false, id, page, START).lines()) {
                if (line.getContents() instanceof TranslatableContents t
                        && (t.getKey().equals("calendar.bmfstown.date.ce") || t.getKey().equals("calendar.bmfstown.date.bce")))
                    dates++;
            }
        }
        h.assertTrue(dates == visible && !all.contains("HiddenOutsider"),
                "外交历史先过滤未知人物专属事件再分页，不留下空白断行");
        knownPerson.home = other.id;
        var moved = ForeignDiplomacy.detail(d, level, host, false, id, 0, START);
        String movedText = text(moved);
        h.assertTrue(movedText.contains("KnownResident")
                        && movedText.contains(d.factions.get(other.id).name())
                        && hasKey(moved.lines(), "diplomacy.bmfstown.known_person"),
                "认识的人迁走后持续查询并显示当前归属");
        knownPerson.home = null;
        d.world.history.add(new ForeignHistory.Fact("death", 140, id, null, resident, null, 0,
                "", "", "KnownResident"));
        String deadText = text(ForeignDiplomacy.detail(d, level, host, false, id, 0, START));
        h.assertTrue(deadText.contains("KnownResident")
                        && deadText.contains(Component.translatable("diplomacy.bmfstown.status.dead").getString()),
                "认识的人去世后持续查询并显示生死状态");
        h.assertTrue(ForeignDiplomacy.detail(d, level, host, false, UUID.randomUUID(), 0).lines().isEmpty(),
                "未知对象不返回任何姓名、物品或目标空位");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, batch = "foreignIntelligence")
    public static void knownPersonDetailShowsRealSourceAndFirstMetDate(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var host = host(level, 5_400_000);
        var d = seed(level, host);
        var id = d.factions.keySet().iterator().next();
        var f = d.factions.get(id);
        var before = ForeignDiplomacy.detail(d, level, host, false, id, 0, START);
        h.assertTrue(!hasKey(before.lines(), "diplomacy.bmfstown.known_source")
                        && !hasKey(before.lines(), "diplomacy.bmfstown.known_date"),
                "未认识人物不显示认识来源或首次认识日期");
        var route = new ForeignVisitsData.Route(id, host.id());
        var visit = new ForeignVisitsData.Visit(UUID.randomUUID(), route, START + 3 * DAY,
                new LinkedHashMap<>(Map.of(UUID.randomUUID(), true)));
        d.visits.put(visit.id(), visit);
        ForeignWorld.arrival(d, host.id(), id, visit.id(), START);
        var after = ForeignDiplomacy.detail(d, level, host, false, id, 0, START);
        String expectedDate = com.bmf.bmfstown.calendar.TownCalendar.formatDate(
                com.bmf.bmfstown.calendar.TownCalendar.dateOf(
                        com.bmf.bmfstown.calendar.TownCalendar.get(level).epochDay(level), START / DAY)).getString();
        h.assertTrue(hasKnownSource(after.lines(), "diplomacy.bmfstown.known_source.arrival")
                        && hasKey(after.lines(), "diplomacy.bmfstown.known_date")
                        && text(after).contains(expectedDate),
                "本人真实来访后详情补充来访来源与首次认识日期");
        var resident = UUID.randomUUID();
        d.world.people.put(resident, new ForeignWorld.Person(resident, id, "SettledKnown", new CompoundTag(), id));
        ForeignIntelligence.remember(d, host.id(), resident, ForeignIntelligence.SETTLED, START / DAY + 2);
        var settled = ForeignDiplomacy.detail(d, level, host, false, id, 0, START);
        h.assertTrue(hasKnownSource(settled.lines(), "diplomacy.bmfstown.known_source.settled"),
                "本人定居记录使用贴合定居的来源说明");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, batch = "foreignIntelligence")
    public static void calendarStatesAndKnownNeedsAreShownWithoutFabrication(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var host = host(level, 5_360_000);
        var empty = new ForeignVisitsData();
        h.assertTrue(hasKey(ForeignDiplomacy.calendar(empty, level, host),
                        "diplomacy.bmfstown.calendar.status.no_plaza")
                        && hasKey(ForeignDiplomacy.calendarPage(empty, level, host, 0, START).messages(),
                        "diplomacy.bmfstown.calendar.status.no_plaza"),
                "无广场时年历投影显示无广场状态");
        empty.world.chronicle.years = 50;
        h.assertTrue(hasKey(ForeignDiplomacy.calendar(empty, level, host),
                        "diplomacy.bmfstown.calendar.status.simulating")
                        && hasKey(ForeignDiplomacy.calendarPage(empty, level, host, 0, START).messages(),
                        "diplomacy.bmfstown.calendar.status.simulating"),
                "推演中显示推演状态且不编造原因");
        var d = seed(level, host);
        var id = d.factions.keySet().iterator().next();
        var page = ForeignDiplomacy.detail(d, level, host, false, id, 0, START);
        String text = text(page);
        h.assertTrue(hasKey(page.lines(), "diplomacy.bmfstown.calendar.status.no_plaza")
                        || hasKey(page.lines(), "diplomacy.bmfstown.calendar.status.scheduled")
                        || text.contains(Component.translatable("diplomacy.bmfstown.calendar.status.unknown").getString()),
                "外交详情复用年历显示公开状态");
        try {
            Field live = ForeignChronicle.class.getDeclaredField("live");
            live.setAccessible(true);
            var state = new ForeignEconomy.WorldState();
            var row = new ForeignEconomy.TownState();
            row.id = id;
            row.shortage.put(ForeignEconomy.Good.FOOD, 7);
            state.towns.put(id, row);
            live.set(d.world.chronicle, state);
        } catch (ReflectiveOperationException ignored) {
            h.fail("无法建立经济快照测试夹具");
        }
        var needed = ForeignDiplomacy.detail(d, level, host, false, id, 0, START);
        h.assertTrue(hasKey(needed.lines(), "diplomacy.bmfstown.needs")
                        && text(needed).contains("7"),
                "展示本镇已知的外镇需求与数量");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, batch = "foreignIntelligence")
    public static void twoPlayerTownsInSameRegionAreIsolated(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var first = host(level, 5_380_000);
        var second = host(level, 5_380_001);
        var d = seed(level, first);
        ForeignWorld.tick(d, level, List.of(second), START);
        var id = d.factions.keySet().iterator().next();
        var f = d.factions.get(id);
        var route = new ForeignVisitsData.Route(id, first.id());
        var visit = new ForeignVisitsData.Visit(UUID.randomUUID(), route, START + 3 * DAY,
                new LinkedHashMap<>(Map.of(UUID.randomUUID(), true)));
        d.visits.put(visit.id(), visit);
        ForeignWorld.arrival(d, first.id(), id, visit.id(), START);
        String firstDetail = text(ForeignDiplomacy.detail(d, level, first, false, id, 0, START));
        String secondDetail = text(ForeignDiplomacy.detail(d, level, second, false, id, 0, START));
        String name = d.archivedName(f.personId(), level.registryAccess());
        if (name == null || name.isBlank()) name = d.world.places.get(id).leaderName;
        h.assertTrue(name != null && !name.isBlank() && firstDetail.contains(name) && !secondDetail.contains(name)
                        && ForeignIntelligence.knows(d, first, f.personId())
                        && !ForeignIntelligence.knows(d, second, f.personId()),
                "同地区两个玩家镇共享外镇地理但人物获知、姓名与外交投影网络隔离");
        var copy = reload(d, level);
        h.assertTrue(ForeignIntelligence.knows(copy, first, f.personId())
                        && !ForeignIntelligence.knows(copy, second, f.personId()),
                "网络隔离数据重载后不被混用");
        h.succeed();
    }

    private ForeignIntelligenceTests() {}

    @GameTest(template = TEMPLATE, batch = "foreignIntelligence")
    public static void knownExileIdentityPersistsAfterTransferAdoptionDeath(GameTestHelper h) {
        var data = new ForeignVisitsData();
        UUID host = UUID.randomUUID(), other = UUID.randomUUID(), person = UUID.randomUUID(), origin = UUID.randomUUID();
        var archived = new ForeignWorld.Person(person, origin, "KnownExile", new CompoundTag(), null);
        data.world.people.put(person, archived);
        ForeignIntelligence.remember(data, host, person, ForeignIntelligence.ARRIVAL, 20L);
        data.world.intelligence.transferred(archived);
        data.world.people.remove(person);
        data = reload(data, h.getLevel());
        var view = ForeignIntelligence.view(data, host, person);
        h.assertTrue(view != null && origin.equals(view.origin()) && person.equals(view.id())
                && "KnownExile".equals(view.name()) && "exile".equals(view.status()) && view.knownDay() == 20L,
                "same identity and evidence after conversion/reload");
        h.assertTrue(ForeignIntelligence.view(data, other, person) == null, "other host must not discover transferred person");
        UUID adopted = UUID.randomUUID();
        ForeignIntelligence.formerAdopted(data, person, adopted, 21L);
        ForeignIntelligence.formerAdopted(data, person, other, 22L);
        data = reload(data, h.getLevel());
        view = ForeignIntelligence.view(data, host, person);
        h.assertTrue("settled".equals(view.status()) && adopted.equals(view.affiliation())
                && ForeignIntelligence.view(data, other, person) == null, "adoption must be real and idempotent");
        ForeignIntelligence.formerDied(data, person, 24L);
        ForeignIntelligence.formerDied(data, person, 25L);
        data = reload(data, h.getLevel());
        view = ForeignIntelligence.view(data, host, person);
        h.assertTrue(!view.alive() && "dead".equals(view.status()) && "KnownExile".equals(view.name())
                && origin.equals(view.origin()) && ForeignIntelligence.view(data, other, person) == null,
                "death remains recorded without leaking to unrelated host");
        h.succeed();
    }
}
