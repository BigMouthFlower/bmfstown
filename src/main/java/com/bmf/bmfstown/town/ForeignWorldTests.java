package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.SkillTiers;
import com.bmf.bmfstown.entity.profile.SkillType;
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

    @GameTest(template=TEMPLATE,batch="foreignCulture")
    public static void paidPublicationDeliveryAndReplay(GameTestHelper h) {
        UUID a=new UUID(1,3), b=new UUID(2,4), writer=new UUID(3,5);
        var econ=new ForeignEconomy.WorldState();
        var supply=new java.util.EnumMap<ForeignEconomy.Good,Integer>(ForeignEconomy.Good.class);
        for(var id:List.of(a,b)){var t=new ForeignEconomy.TownState();t.id=id;t.population=24;
            t.remainingSupply.put(1L,id.equals(a)?supply:new java.util.EnumMap<>(ForeignEconomy.Good.class));econ.towns.put(id,t);}
        var state=new com.bmf.bmfstown.entity.domain.KnowledgeState();
        var scholar=new ForeignCulture.Actor(writer,"Test",ProfessionType.SCHOLAR,3500,()->state,k->{});
        var origin=new ForeignCulture.Community(a,List.of("minecraft:plains"),List.of(scholar));
        var recipient=new ForeignCulture.Community(b,List.of(),List.of());
        var culture=new ForeignCulture();
        for(int q=0;q<16;q++)culture.advance(econ,List.of(origin,recipient),List.of(),q*24L,0,5);
        h.assertTrue(culture.shelves.get(a).volumes.isEmpty(),"books appeared without material");
        supply.put(ForeignEconomy.Good.WOOD,64);
        for(int q=16;q<216;q++) {
            var trade=new ForeignEconomy.Event(ForeignEconomy.EventType.GOODS_ARRIVED,q,b,a,ForeignEconomy.Good.WOOD,1,"shipment="+q,"");
            culture.advance(econ,List.of(recipient,origin),List.of(trade),q*24L,0,5);
            int balance=supply.get(ForeignEconomy.Good.WOOD);
            culture.advance(econ,List.of(origin,recipient),List.of(trade),q*24L,0,5);
            culture.advance(econ,List.of(origin,recipient),List.of(),(q-1)*24L,0,5);
            h.assertTrue(supply.get(ForeignEconomy.Good.WOOD)==balance,"repeated season spent the materials twice");
        }
        var src=culture.shelves.get(a);var dst=culture.shelves.get(b);
        h.assertTrue(src.authored>0&&dst.received>0&&src.learned>0,"no actual writing, study or manuscript transfer");
        h.assertTrue(src.authored+src.transcribed==64-supply.get(ForeignEconomy.Good.WOOD),"writing cost does not match actual outputs");
        for(var v:dst.volumes.values()) h.assertTrue(v.scribe().equals(writer)&&src.volumes.values().stream().anyMatch(o->
            o.work().equals(v.work())&&!o.id().equals(v.id())&&o.author().equals(v.author())),"copies changed author/work or removed original");
        var gson=new com.google.gson.GsonBuilder().enableComplexMapKeySerialization().create();
        var clone=gson.fromJson(gson.toJson(culture),ForeignCulture.class);
        h.assertTrue(gson.toJson(culture).equals(gson.toJson(clone)),"culture snapshot failed to roundtrip");
        var lost=new ForeignEconomy.Event(ForeignEconomy.EventType.TOWN_COLLAPSED,217,a,null,null,0,"","");
        culture.advance(econ,List.of(),List.of(lost),217*24L,0,5);
        h.assertTrue(src.volumes.isEmpty()&&!dst.volumes.isEmpty(),"collapse erased another town's independent copies");
        h.succeed();
    }
    @GameTest(template=TEMPLATE,batch="foreignCulture")
    public static void matureScholarsWriteRegionalBooksAfterGeneralShelvesFill(GameTestHelper h){
        var c=new ForeignCulture();var market=new ForeignEconomy.WorldState();UUID town=new UUID(61,91);
        var row=new ForeignEconomy.TownState();row.id=town;row.population=12;market.towns.put(town,row);
        var goods=new java.util.EnumMap<ForeignEconomy.Good,Integer>(ForeignEconomy.Good.class);goods.put(ForeignEconomy.Good.WOOD,1000);row.remainingSupply.put(1L,goods);
        var state=new com.bmf.bmfstown.entity.domain.KnowledgeState();
        var author=new ForeignCulture.Actor(new UUID(18,8),"Writer",ProfessionType.SCHOLAR,4000,()->state,k->{});
        var rookie=new ForeignCulture.Actor(new UUID(22,1),"Fighter",ProfessionType.WARRIOR,249,()->state,k->{});
        var master=new ForeignCulture.Actor(rookie.id(),rookie.name(),rookie.job(),7500,()->state,k->{});
        var novices=new ForeignCulture.Community(town,List.of("minecraft:snowy_plains"),List.of(author,rookie));
        for(int q=0;q<180;q++)c.advance(market,List.of(novices),List.of(),24L*q,0,5);
        var shelf=c.shelves.get(town);int before=shelf.volumes.size();
        h.assertTrue(before==ForeignCulture.room(row),"general shelf did not fill for the regression fixture");
        var experts=new ForeignCulture.Community(town,novices.biomes(),List.of(author,master));
        for(int q=180;q<380;q++)c.advance(market,List.of(experts),List.of(),24L*q,100,5);
        h.assertTrue(shelf.volumes.values().stream().anyMatch(v->"snow_steps".equals(v.special())&&v.author().equals(author.id())&&v.origin().equals(town)),
              "an eligible home author and legend at a full snowy-town library could not publish the snow title");
        h.assertTrue(shelf.volumes.values().stream().noneMatch(v->"poison_field_guide".equals(v.special())||"wilderness_survival".equals(v.special())),"wrong biome or reserved profession original");
        h.assertTrue(shelf.volumes.size()<=before+com.bmf.bmfstown.book.SpecialBookRegistry.allRegistered().size()&&shelf.authored==1000-goods.get(ForeignEconomy.Good.WOOD),"unbounded or unpaid special volumes");
        h.succeed();
    }
    @GameTest(template=TEMPLATE,batch="foreignCulture")
    public static void actualCareerChangeKeepsEarlierExperience(GameTestHelper h){
        var s=new ForeignChronicle.Simulation();s.total=20;s.end=480;
        var town=new UUID(5,9);var site=new ForeignChronicle.Site();site.id=town;
        site.geo=new ForeignGeography("minecraft:overworld",0,0,List.of(),List.of("minecraft:oak_log","minecraft:stone"));
        var row=new ForeignEconomy.TownState();row.id=town;row.population=28;s.market.towns.put(town,row);
        int warrior=java.util.Arrays.asList(ForeignWorld.BACKGROUND_PROFESSIONS).indexOf(ProfessionType.WARRIOR);
        for(int i=0;i<5;i++)site.roster.add(new ForeignChronicle.Career(new UUID(10,i),0,-1000,20000,warrior));
        for(long d=96;d<96*32;d+=96)ForeignCareers.prehistory(s,site,d);
        h.assertTrue(!s.culture.careers.isEmpty()&&!s.culture.careers.containsKey(site.roster.getFirst().id()),"missing actual labor vacancy or reassigned leader");
        var record=site.roster.stream().filter(c->s.culture.careers.containsKey(c.id())).findFirst().orElseThrow();
        long last=s.culture.careers.get(record.id()).getLast().day();long[] total={0};var skills=new java.util.HashSet<ProfessionType>();
        ForeignCareers.periods(s,record,last+8,(job,months,slow)->{skills.add(job); total[0]+=months;});
        h.assertTrue(skills.size()>=2 && total[0]==(last+8)/8,"professional change reset old work or credited old work to new job");
        h.succeed();
    }
    @GameTest(template=TEMPLATE,batch="foreignCulture")
    public static void cultureCannotSpendMerchantCommitments(GameTestHelper h) {
        var d=new ForeignVisitsData();var e=d.world.chronicle.liveEconomy();var commerce=d.world.chronicle.commerce();
        var row=new ForeignEconomy.TownState();row.id=UUID.randomUUID();row.population=20;e.towns.put(row.id,row);
        var g=ForeignEconomy.Good.WOOD;var goods=new java.util.EnumMap<ForeignEconomy.Good,Integer>(ForeignEconomy.Good.class);
        goods.put(g,2);row.remainingSupply.put(41L,goods);var visit=UUID.randomUUID();
        h.assertTrue(commerce.reserve(d,visit,row.id,41L,Map.of(g,1)).get(g)==1,"no merchant reservation");
        h.assertTrue(commerce.consumeBatch(d,null,row.id,41L,g,1),"valid sale blocked");
        h.assertTrue(!ForeignCulture.material(row,d),"paid or reserved stock became a free writing kit");
        h.assertTrue(commerce.consumeBatch(d,visit,row.id,41L,g,1),"scholar consumed a contracted trade");
        h.assertTrue(commerce.availableSupply(d,row.id,41L).get(g)==0&&!ForeignCulture.material(row,d),"already delivered stock spent again");
        var job=ProfessionType.WARRIOR;var n=new com.bmf.bmfstown.entity.domain.KnowledgeState();
        var novice=new ForeignCulture.Actor(new UUID(4,5),"A",job,1200,()->n,k->{});
        var legend=new ForeignCulture.Actor(new UUID(4,5),"A",job,SkillTiers.floorXp(SkillTiers.MAX_TIER),()->n,k->{});
        var book=com.bmf.bmfstown.book.SpecialBookRegistry.byId("warrior_missile_guard").draft();
        h.assertTrue(!ForeignCulture.supported(book,List.of(novice))&&ForeignCulture.supported(book,List.of(legend)),"skill book bypassed legend/practice requirement");
        h.succeed();
    }
    @GameTest(template=TEMPLATE,batch="foreignCulture")
    public static void copyDistinguishesWorkFromVolume(GameTestHelper h){
        UUID home=new UUID(3,7), writer=new UUID(4,8), work=new UUID(9,13), volume=new UUID(10,14);
        var original=ForeignCulture.item(h.getLevel(),new ForeignCulture.Volume(volume,work,writer,"Test",home,-20,"",31,null,"",-20,""));
        var draft=new net.minecraft.world.item.ItemStack(com.bmf.bmfstown.ModItems.WRITING_BOOK.get());
        ForeignCulture.copyIdentity(original,draft);
        var out=original.copy();
        ForeignCulture.copyIdentity(draft,out);
        var a=original.getOrDefault(net.minecraft.core.component.DataComponents.CUSTOM_DATA,net.minecraft.world.item.component.CustomData.EMPTY).copyTag().getCompound("BmfWork");
        var b=draft.getOrDefault(net.minecraft.core.component.DataComponents.CUSTOM_DATA,net.minecraft.world.item.component.CustomData.EMPTY).copyTag().getCompound("BmfWork");
        var c=out.getOrDefault(net.minecraft.core.component.DataComponents.CUSTOM_DATA,net.minecraft.world.item.component.CustomData.EMPTY).copyTag().getCompound("BmfWork");
        h.assertTrue(a.getUUID("Work").equals(b.getUUID("Work"))&&!a.getUUID("Volume").equals(b.getUUID("Volume"))&&b.equals(c),"work/copy identity lost at binding");
        h.assertTrue(c.getLong("Written")==-20&&c.getUUID("Origin").equals(home),"historical authoring lost");
        h.assertTrue(!ForeignCulture.allowed("unlock.alchemy.nausea")&&!ForeignCulture.allowed("wilderness_survival"),"restricted title in publication pool");
        h.succeed();
    }

    private static Town host(ServerLevel level, int x) {
        return new Town(UUID.randomUUID(), "Test", "Tester", level.dimension().location().toString(),
                new BlockPos(x - 9, 10, -9), new BlockPos(x + 9, 20, 9));
    }
    /** 旧档行为：不选择前史，沿用逐脉冲发现与补入。 */
    private static ForeignVisitsData seed(ServerLevel level, Town host) {
        var data = new ForeignVisitsData();
        for (int i = 0; i < 8; i++) ForeignWorld.tick(data, level, List.of(host), START);
        return data;
    }
    private static ForeignVisitsData reload(ForeignVisitsData data, ServerLevel level) {
        return ForeignVisitsData.load(data.save(new CompoundTag(), level.registryAccess()), level.registryAccess());
    }
    private static boolean agingSet(CompoundTag archive) {
        var identity = archive.getCompound("Domains").getCompound("Identity");
        return identity.getLong("LifespanDays") > 0
                && identity.getLong("BirthDay") != Long.MIN_VALUE
                && identity.getLong("ArrivalDay") != Long.MIN_VALUE;
    }
    private static void setLifespan(CompoundTag archive, long birthDay, long lifespanDays) {
        var identity = archive.getCompound("Domains").getCompound("Identity");
        identity.putLong("BirthDay", birthDay);
        identity.putLong("LifespanDays", lifespanDays);
        identity.putLong("ArrivalDay", birthDay);
    }
    private static CompoundTag agedArchive(long birthDay, long lifespanDays) {
        var tag = new CompoundTag();
        var domains = new CompoundTag();
        var identity = new CompoundTag();
        identity.putLong("BirthDay", birthDay);
        identity.putLong("LifespanDays", lifespanDays);
        identity.putLong("ArrivalDay", birthDay);
        domains.put("Identity", identity);
        tag.put("Domains", domains);
        return tag;
    }
    private static long deathFacts(ForeignVisitsData data, UUID place, UUID person) {
        return data.world.history.forTown(place).stream()
                .filter(fact -> fact.kind().equals("death") && person.equals(fact.person())).count();
    }

    @GameTest(template = TEMPLATE, batch = "foreignWorld")
    public static void radialOverlapAndRebuild(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var first = host(level, 5_000_000);
        var second = host(level, 5_000_001);
        var far = host(level, -5_000_000);
        var d = seed(level, first);
        var near = ForeignDiplomacy.neighbors(d, first, false);
        int total = d.world.places.size();
        h.assertTrue(total >= 4 && total <= 6 && near.size() == total - 1,
                "保持首镇常规圈总数，隐藏其中未发现的敌对镇");
        ForeignWorld.tick(d, level, List.of(second), START);
        h.assertTrue(near.stream().allMatch(n -> n.blocks() >= 2000 && n.blocks() <= 6000), "初始距离越界");
        h.assertTrue(ForeignDiplomacy.neighbors(d, second, false).stream().map(ForeignDiplomacy.Neighbor::id)
                .toList().containsAll(near.stream().map(ForeignDiplomacy.Neighbor::id).toList()), "邻镇没有共享身份");
        for (int i = 0; i < 12; i++) ForeignWorld.tick(d, level, List.of(host(level, 5_000_000)), START);
        h.assertTrue(d.world.places.size() == total, "同地反复建镇刷出额外外镇");
        h.assertTrue(ForeignDiplomacy.neighbors(d, far, true).isEmpty(), "远镇收到越界邻居");
        for (int i = 0; i < 8; i++) ForeignWorld.tick(d, level, List.of(far), START);
        h.assertTrue(ForeignDiplomacy.neighbors(d, far, false).size() >= 3, "远处新镇没有独立邻居");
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
        h.assertTrue(info.standing().equals(net.minecraft.network.chat.Component.translatable("diplomacy.bmfstown.standing_short",
                        net.minecraft.network.chat.Component.translatable("diplomacy.bmfstown.hostile"))) && !info.geography().getString().isEmpty()
                        && ForeignDiplomacy.overview(d, host(level, 50_000), true, id).standing().getString().isEmpty(),
                "外交列表只显示相对当前本镇的实际关系与可见地理摘要");
        // Delayed/archived facts can be recorded after more recent events. Display newest actual date first.
        d.world.history.add(new ForeignHistory.Fact("population", 99, id, null, null, null, 7,
                "", "", ""));
        d.world.history.add(new ForeignHistory.Fact("population", 97, id, null, null, null, 8,
                "", "", ""));
        var page = ForeignDiplomacy.detail(d, level, host, false, id, 0);
        h.assertTrue(page.totalPages() > 5 && page.lines().size() == 24, "长历史分页失败");
        var dates = new java.util.ArrayList<net.minecraft.network.chat.Component>();
        for (int i = 0; i < page.totalPages(); i++) {
            for (var line : ForeignDiplomacy.detail(d, level, host, false, id, i).lines()) {
                if (line.getContents() instanceof TranslatableContents text
                        && (text.getKey().equals("calendar.bmfstown.date.ce") || text.getKey().equals("calendar.bmfstown.date.bce"))) dates.add(line);
            }
        }
        long epoch = com.bmf.bmfstown.calendar.TownCalendar.get(level).epochDay(level);
        var expectedDates = d.world.history.forTown(id).stream()
                .sorted(java.util.Comparator.comparingLong(ForeignHistory.Fact::day).reversed())
                .map(fact -> com.bmf.bmfstown.calendar.TownCalendar.formatDate(
                        com.bmf.bmfstown.calendar.TownCalendar.dateOf(epoch, fact.day()))).toList();
        h.assertTrue(dates.equals(expectedDates), "外交历史分页须按实际日期倒序，不按档案写入顺序");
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
                .count() == 1 && !d.factions.get(f.id()).personId().equals(f.personId())
                        && d.archivedName(f.personId(), level.registryAccess()) != null, "死亡唯一、由另一重要人物接替、旧名保存");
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
        for (var resident : restored.world.residents(id))
            ForeignIntelligence.remember(restored, host.id(), resident.id, ForeignIntelligence.ARRIVAL, START / DAY);
        long rows = 0;
        long residentRows = 0;
        int pages = 1;
        for (int page = 0; page < pages; page++) {
            var summary = ForeignDiplomacy.detail(restored, level, host, false, id, page);
            pages = summary.totalPages();
            for (var c : summary.lines()) {
                if (c.getContents() instanceof TranslatableContents text
                        && text.getKey().equals("diplomacy.bmfstown.resident")) {
                    residentRows++;
                    if (text.getArgs().length == 2) rows++;
                }
            }
        }
        h.assertTrue(rows == restored.world.residents(id).size() && residentRows == rows,
                "外交人物行丢失或仍带个人产出");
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
        long day = jump / DAY;
        var beforeMonths = new LinkedHashMap<UUID, Long>();
        d.world.places.forEach((id, p) -> beforeMonths.put(id, p.month));
        long beforeSeason = d.world.seasonDay;
        ForeignWorld.tick(d, level, List.of(), jump);
        long active = d.world.places.values().stream().filter(p -> !p.fallen).count();
        long monthDelta = d.world.places.entrySet().stream()
                .mapToLong(e -> e.getValue().month - beforeMonths.get(e.getKey())).sum();
        long seasonDelta = beforeSeason == Long.MIN_VALUE ? 0 : (d.world.seasonDay - beforeSeason) / ForeignWorld.SEASON;
        long spent = monthDelta + seasonDelta;
        h.assertTrue(monthDelta > 0 && spent >= 48 && spent <= 48 + active,
                "首脉冲越过按日期的 48 预算或完全休眠");
        h.assertTrue(d.world.seasonDay != Long.MIN_VALUE
                        && Math.floorMod(d.world.seasonDay - d.world.anchor, ForeignWorld.SEASON) == 0,
                "首脉冲后的季游标未对齐季界");
        for (int i = 0; i < 20; i++) ForeignWorld.tick(d, level, List.of(), jump);
        long expectedSeason = d.world.anchor
                + Math.floorDiv(day - d.world.anchor, ForeignWorld.SEASON) * ForeignWorld.SEASON;
        h.assertTrue(d.world.places.values().stream()
                        .allMatch(p -> p.fallen || p.month == (day - p.founded) / ForeignWorld.MONTH),
                "补算结束后月份未推进到目标日期");
        h.assertTrue(d.world.seasonDay == expectedSeason, "补算结束后季游标未到最终季界");
        int history = d.world.history.size();
        var second = reload(d, level);
        h.assertTrue(second.world.seasonDay == expectedSeason && second.world.history.size() == history,
                "重载丢失季游标或已有史实");
        for (int i = 0; i < 20; i++) {
            ForeignWorld.tick(second, level, List.of(), START);
            ForeignWorld.tick(second, level, List.of(), jump);
        }
        h.assertTrue(second.world.history.size() == history && second.world.places.values().stream()
                .allMatch(p -> p.fallen || p.month == (day - p.founded) / ForeignWorld.MONTH)
                && second.world.seasonDay == expectedSeason,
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
    @GameTest(template = TEMPLATE, batch = "foreignWorld")
    public static void discoveryIsPairScopedAndHostilityHonorsGrace(GameTestHelper h) {
        var level = h.getLevel();
        var first = host(level, 5_010_000);
        var second = host(level, 5_010_001);
        var d = seed(level, first);
        long firstDay = START / DAY;
        var unknown = d.world.places.values().stream().filter(p -> p.hostile).findFirst().orElseThrow();
        var familiar = d.world.places.values().stream().filter(p -> !p.hostile).findFirst().orElseThrow();
        d.world.reveal(d, second, firstDay, false);
        ForeignWorld.adjust(d, familiar.id, unknown.id, -20, START); // confidential foreign-to-foreign conflict
        h.assertTrue(!ForeignWorld.known(d, first, unknown.id) && !ForeignWorld.known(d, second, unknown.id),
                "生成和后台冲突不等于地方上得知外镇");
        h.assertTrue(ForeignDiplomacy.detail(d, level, first, false, unknown.id, 0).lines().isEmpty()
                && ForeignDiplomacy.neighbors(d, first, false).stream().noneMatch(n -> n.id().equals(unknown.id)),
                "不应从详情、列表请求或间接外交史泄露未发现对象");
        d.world.reveal(d, first, firstDay + 10 * ForeignWorld.MONTH, false);
        h.assertTrue(!ForeignWorld.known(d, first, unknown.id), "显式关闭时不会被自然揭示");
        long knownDay = firstDay + ForeignWorld.MONTH;
        d.world.reveal(d, first, knownDay - 1, true);
        h.assertTrue(!ForeignWorld.known(d, first, unknown.id), "保护期尚未结束");
        d.world.reveal(d, first, knownDay, true);
        d = reload(d, level);
        h.assertTrue(ForeignWorld.known(d, first, unknown.id) && !ForeignWorld.known(d, second, unknown.id)
                && !ForeignWorld.eligible(d, first, unknown.id), "已知状态只属这对城镇，不能当成可贸易");
        h.assertTrue(!ForeignWorld.raidEligible(d, first, unknown.id, knownDay, true)
                && !ForeignWorld.raidEligible(d, first, unknown.id, knownDay + ForeignWorld.MONTH, false)
                && ForeignWorld.raidEligible(d, first, unknown.id, knownDay + ForeignWorld.MONTH, true)
                && !ForeignWorld.raidEligible(d, second, unknown.id, knownDay + ForeignWorld.MONTH, true),
                "使者只能在授权启用、真已知且保护期结束后出现");
        var route = new ForeignVisitsData.Route(unknown.id, second.id());
        d.nextVisit.put(route, START);
        var oldRoutesOnly = reload(d, level).save(new CompoundTag(), level.registryAccess());
        oldRoutesOnly.getCompound("World").remove("Discovered");
        var restored = ForeignVisitsData.load(oldRoutesOnly, level.registryAccess());
        h.assertTrue(!ForeignWorld.known(restored, second, unknown.id), "预排路引不是已见证来访");
        d.visits.put(UUID.randomUUID(), new ForeignVisitsData.Visit(UUID.randomUUID(), route, START + DAY,
                new LinkedHashMap<>(Map.of(UUID.randomUUID(), true))));
        var older = d.save(new CompoundTag(), level.registryAccess());
        older.getCompound("World").remove("Discovered");
        restored = ForeignVisitsData.load(older, level.registryAccess());
        h.assertTrue(ForeignWorld.known(restored, second, unknown.id), "兼容真实旧在途单的已知状态");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, batch = "foreignWorld")
    public static void warLossIsNotRefilledAndIsIdempotentAfterReload(GameTestHelper h) {
        var level = h.getLevel();
        var host = host(level, -5_010_000);
        var data = seed(level, host);
        UUID id = data.factions.keySet().iterator().next();
        var place = data.world.places.get(id);
        place.population = 3;
        UUID nativeId = UUID.randomUUID();
        h.assertTrue(ForeignWorld.nativeCasualty(data, id, nativeId)
                && !ForeignWorld.nativeCasualty(data, id, nativeId) && place.population == 2,
                "一个已确认在册的真实伤亡只扣一次；不补至规模下限");
        var restored = reload(data, level);
        var saved = restored.world.places.get(id);
        h.assertTrue(!ForeignWorld.nativeCasualty(restored, id, nativeId) && saved.population == 2,
                "读档后重复死亡回调不能再次扣");
        int same = ForeignWorld.populationStep(saved, 0);
        ForeignWorld.populationStep(saved, 1);
        h.assertTrue(same == 0 && saved.population == 2 && saved.populationCarry > 0d,
                "首月不足一人的零头累计，但不瞬间补人口");
        var copy = reload(restored, level).world.places.get(id);
        h.assertTrue(copy.populationCarry == saved.populationCarry && copy.population == saved.population,
                "增长小数、损失与规模上限一起保存");
        ForeignWorld.populationStep(copy, 36);
        h.assertTrue(copy.population > 2 && copy.population <= ForeignWorld.capacity(copy) && !copy.fallen,
                "健康月份恢复、正常来袭不覆灭且不超过动态承载量");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, batch = "foreignWorld")
    public static void archivedLeaderDoesNotGrowWhileAwayAndIsNeverRespawnedAfterDeath(GameTestHelper h) {
        var level = h.getLevel();
        var host = host(level, 5_020_000);
        var d = seed(level, host);
        UUID id = d.factions.keySet().iterator().next();
        var p = d.world.places.get(id);
        var old = d.factions.get(id);
        var domains = old.person().getCompound("Domains");
        domains.getCompound("Identity").putString("Profession", "warrior");
        var gear = old.person().getList("ArmorItems", Tag.TAG_COMPOUND).copy();
        var axes = domains.getCompound("Status").copy();
        long t = p.founded + (p.month + 2L) * ForeignWorld.MONTH;
        var lease = ForeignWorld.startExpedition(d, id, t, true);
        h.assertTrue(lease != null && lease.person().equals(old.personId()) && d.personIsAway(id)
                && ForeignWorld.startExpedition(d, id, t, true) == null, "真实远行只取得一次授权");
        var growth = old.person().getCompound("Domains").getCompound("Growth").getCompound("Skills");
        int advanced = growth.getInt("combat");
        h.assertTrue(advanced > 0, "前一段在家月份结算轻量真实量；没有额外装备或改写性格");
        long arrival = t + 2L * ForeignWorld.MONTH;
        var restored = reload(d, level);
        var lastAway = restored.factions.get(id).person().copy();
        ForeignWorld.prepareLeader(restored, id, arrival);
        h.assertTrue(restored.factions.get(id).person().equals(lastAway), "跨月在外状态不后台涨经验");
        h.assertTrue(ForeignWorld.finishExpedition(restored, lease, lastAway, false, arrival)
                && !ForeignWorld.finishExpedition(restored, lease, lastAway, false, arrival), "返乡写回重入安全");
        ForeignWorld.prepareLeader(restored, id, arrival);
        h.assertTrue(restored.factions.get(id).person().equals(lastAway)
                && lastAway.getList("ArmorItems", Tag.TAG_COMPOUND).equals(gear)
                && lastAway.getCompound("Domains").getCompound("Status").equals(axes), "不补发在外期间、装备和性格保留");
        var again = ForeignWorld.startExpedition(restored, id, arrival, true);
        int before = ForeignWorld.tradePopulation(restored, id);
        h.assertTrue(again != null && again.person().equals(old.personId())
                && ForeignWorld.finishExpedition(restored, again, lastAway, true, arrival)
                && !ForeignWorld.finishExpedition(restored, again, lastAway, true, arrival), "真实出访死亡一次结算");
        h.assertTrue(ForeignWorld.tradePopulation(restored, id) == before - 1
                && !restored.factions.get(id).personId().equals(old.personId())
                && restored.world.people.get(old.personId()).home == null, "死者保留历史、不得回家成长或重生，领队有接替");
        restored.world.residents(id).forEach(person -> person.home = null);
        h.assertTrue(ForeignWorld.startExpedition(restored, id, arrival, true) == null,
                "只剩最后一名重要人物要留守");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, batch = "foreignWorld")
    public static void legacyDeadLeaderIsReplacedBeforeRecruitmentIfRosterAlreadyFull(GameTestHelper h) {
        var level = h.getLevel();
        var host = host(level, 5_140_000);
        var source = seed(level, host);
        UUID id = source.factions.keySet().stream().filter(f -> !source.world.residents(f).isEmpty())
                .findFirst().orElseThrow();
        var old = source.factions.get(id);
        var place = source.world.places.get(id);
        int population = place.population;
        var candidates = source.world.residents(id).stream().map(p -> p.id).toList();
        source.factions.put(id, new ForeignVisitsData.Faction(id, old.name(), old.personId(), old.person(), true));
        place.recruitmentMonth = place.month;
        var restored = reload(source, level);
        for (int i = 0; i < 8; i++) ForeignWorld.tick(restored, level, List.of(), START);
        var successor = restored.factions.get(id);
        h.assertTrue(candidates.contains(successor.personId()) && !successor.deceased()
                        && restored.world.places.get(id).population == population
                        && restored.world.people.get(old.personId()).home == null,
                "既有候选接替、不补人口、不复活旧领队");
        var again = reload(restored, level);
        for (int i = 0; i < 8; i++) ForeignWorld.tick(again, level, List.of(), START);
        h.assertTrue(again.factions.get(id).personId().equals(successor.personId()), "重启不会再换一次");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, batch = "foreignWorld")
    public static void homePracticeCrossesTierWithoutChoosingPerks(GameTestHelper h) {
        var level = h.getLevel();
        var d = seed(level, host(level, 5_160_000));
        var place = d.world.places.values().iterator().next();
        var old = d.factions.get(place.id);
        var r = ForeignVisits.newResident(level, BlockPos.ZERO, old.person());
        r.getIdentity().setProfession(ProfessionType.WARRIOR);
        r.getGrowth().setSkillXp(SkillType.COMBAT, 490);
        r.getGrowth().setSkillXp(SkillType.CRAFTING, 57);
        r.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD,
                new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_HELMET));
        var archive = ForeignVisits.archive(r);
        d.factions.put(place.id, new ForeignVisitsData.Faction(place.id, old.name(), old.personId(), archive, false));
        var expected = archive.copy();
        expected.getCompound("Domains").getCompound("Growth").getCompound("Skills").putInt("combat", 500);
        long at = place.founded + (place.month + 1) * ForeignWorld.MONTH;
        ForeignWorld.prepareLeader(d, place.id, at);
        var saved = reload(d, level);
        ForeignWorld.prepareLeader(saved, place.id, at);
        var lease = ForeignWorld.startExpedition(saved, place.id, at, true);
        h.assertTrue(lease != null && lease.person().equals(old.personId()) && expected.equals(lease.archive()),
                "490→500 后重载与出发不重复练习，其他存档字段不变");
        var actor = ForeignVisits.newResident(level, BlockPos.ZERO, lease.archive());
        var g = actor.getGrowth();
        h.assertTrue(g.skillTier(SkillType.COMBAT) == 3 && SkillTiers.perksUnlocked(g.skillTier(SkillType.COMBAT)) == 1
                && SkillTiers.efficiencyOf(g.activeXp(SkillType.COMBAT)) > SkillTiers.efficiencyOf(490)
                && g.perksView().isEmpty() && g.skillXp(SkillType.CRAFTING) == 57
                && actor.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.HEAD).is(net.minecraft.world.item.Items.IRON_HELMET),
                "主技能实际晋级并开放节点，不代选，不改原装备及其他技能");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, batch = "foreignWorld")
    public static void recoveryPracticeRespectsLegacySplitBatchingAndCap(GameTestHelper h) {
        var level = h.getLevel();
        var d = seed(level, host(level, 5_180_000));
        var p = d.world.places.values().iterator().next();
        p.population = 2;
        var domains = d.factions.get(p.id).person().getCompound("Domains");
        domains.getCompound("Identity").putString("Profession", "stonemason");
        var growth = domains.getCompound("Growth");
        growth.remove("ProductionSkillsSplit");
        var skills = new CompoundTag();
        skills.putInt("crafting", 245);
        growth.put("Skills", skills);
        var batch = ForeignVisitsData.load(d.save(new CompoundTag(), level.registryAccess()).copy(), level.registryAccess());
        long start = p.founded + p.month * ForeignWorld.MONTH;
        ForeignWorld.prepareLeader(d, p.id, start + ForeignWorld.MONTH);
        h.assertTrue(skills.getInt("masonry") == 250, "低人口月按原合成技能继承后练习 5 点，不能从 0 重算");
        ForeignWorld.prepareLeader(d, p.id, start + 2 * ForeignWorld.MONTH);
        ForeignWorld.prepareLeader(batch, p.id, start + 2 * ForeignWorld.MONTH);
        h.assertTrue(skills.getInt("masonry") == 255 && skills.getInt("crafting") == 245
                && batch.factions.get(p.id).person().equals(d.factions.get(p.id).person()), "跨月补算与逐月一致");
        ForeignWorld.prepareLeader(d, p.id, start + 2000 * ForeignWorld.MONTH);
        h.assertTrue(skills.getInt("masonry") == SkillTiers.floorXp(SkillTiers.MAX_TIER), "长期补算不漏级也不超出传奇门槛");
        skills.putInt("masonry", 8000);
        ForeignWorld.prepareLeader(d, p.id, start + 2001 * ForeignWorld.MONTH);
        h.assertTrue(skills.getInt("masonry") == 8000, "已实得的超额经验不能扣回");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, batch = "foreignWorld")
    public static void anonymousPartyDoesNotLogStayHomeLeader(GameTestHelper h) {
        var level = h.getLevel();
        var town = host(level, 5_200_000);
        var d = seed(level, town);
        var id = d.factions.keySet().iterator().next();
        d.world.residents(id).forEach(person -> person.home = null);
        var route = new ForeignVisitsData.Route(id, town.id());
        var party = new ForeignVisitsData.Visit(UUID.randomUUID(), route, START + 3 * DAY,
                new LinkedHashMap<>(Map.of(UUID.randomUUID(), false)));
        d.visits.put(party.id(), party);
        ForeignWorld.arrival(d, town.id(), id, party.id(), START);
        var facts = reload(d, level).world.history.forTown(town.id());
        h.assertTrue(!d.personIsAway(id) && facts.stream().anyMatch(f -> party.id().equals(f.visit())
                        && f.kind().equals("arrival") && f.person() == null),
                "商队到访照记，不能把留守领队记成到场人");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, batch = "foreignWorld")
    public static void dynamicCapacityCrossesBandsAndLoweringNeverReduces(GameTestHelper h) {
        var geo = new ForeignGeography("minecraft:overworld", 0, 0, List.of(), List.of());
        var small = new ForeignWorld.Place(UUID.randomUUID(), geo, 0, 0, 19, 0);
        int changed = ForeignWorld.populationStep(small, 48, 20);
        h.assertTrue(changed == 1 && small.population == 20 && small.populationCarry == 0d
                        && ForeignPopulation.band(19) == 0 && ForeignPopulation.band(20) == 1,
                "动态承载量跨过 19 到 20 或到上限未清零");
        var medium = new ForeignWorld.Place(UUID.randomUUID(), geo, 0, 1, 49, 0);
        ForeignWorld.populationStep(medium, 48, 50);
        h.assertTrue(medium.population == 50 && medium.populationCarry == 0d
                        && ForeignPopulation.band(49) == 1 && ForeignPopulation.band(50) == 2,
                "动态承载量跨过 49 到 50 或到上限未清零");
        h.assertTrue(ForeignPopulation.band(0) == 0 && ForeignPopulation.band(100) == 2
                        && ForeignPopulation.band(101) == 3 && ForeignPopulation.band(199) == 3
                        && ForeignPopulation.band(200) == 4,
                "人口分档边界错误");
        var lowered = new ForeignWorld.Place(UUID.randomUUID(), geo, 0, 2, 75, 0);
        lowered.populationCarry = 0.35;
        int drop = ForeignWorld.populationStep(lowered, 24, 60);
        h.assertTrue(drop == 0 && lowered.population == 75 && lowered.populationCarry == 0.35,
                "降低承载量不得减员且应保留零头");
        var limit = new ForeignWorld.Place(UUID.randomUUID(), geo, 0, 0, 20, 0);
        limit.populationCarry = 0.8;
        ForeignWorld.populationStep(limit, 1, 20);
        h.assertTrue(limit.population == 20 && limit.populationCarry == 0d, "达到上限未清零零头");
        var zero = new ForeignWorld.Place(UUID.randomUUID(), geo, 0, 0, 0, 0);
        ForeignWorld.populationStep(zero, 1, 20);
        h.assertTrue(zero.population == 1 && zero.populationCarry > 0d, "旧零人口未恢复且保留零头");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, batch = "foreignWorld")
    public static void populationSaveReloadMatchesBatchSteps(GameTestHelper h) {
        var level = h.getLevel();
        var d = seed(level, host(level, 5_220_000));
        var source = d.world.places.values().iterator().next();
        source.fallen = false;
        source.population = 3;
        source.populationCarry = 0.25;
        int capacity = 20;
        var monthly = reload(d, level).world.places.get(source.id);
        for (int i = 0; i < 12; i++) ForeignWorld.populationStep(monthly, 1, capacity);
        var batch = reload(d, level).world.places.get(source.id);
        int batchChange = ForeignWorld.populationStep(batch, 12, capacity);
        h.assertTrue(monthly.population == batch.population
                        && Double.compare(monthly.populationCarry, batch.populationCarry) == 0
                        && batchChange == batch.population - 3,
                "逐月与一次补算结果不一致");
        var split = reload(d, level);
        for (int i = 0; i < 5; i++) ForeignWorld.populationStep(split.world.places.get(source.id), 1, capacity);
        split = reload(split, level);
        var resumed = split.world.places.get(source.id);
        for (int i = 0; i < 7; i++) ForeignWorld.populationStep(resumed, 1, capacity);
        h.assertTrue(resumed.population == batch.population
                        && Double.compare(resumed.populationCarry, batch.populationCarry) == 0,
                "读档后分批推进与整批结果不一致");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, batch = "foreignWorld")
    public static void fallenPlaceNeverGrowsEvenFromZero(GameTestHelper h) {
        var geo = new ForeignGeography("minecraft:overworld", 0, 0, List.of(), List.of());
        var fallen = new ForeignWorld.Place(UUID.randomUUID(), geo, 0, 0, 0, 0);
        fallen.fallen = true;
        fallen.populationCarry = 0.75;
        int change = ForeignWorld.populationStep(fallen, 48, 20);
        h.assertTrue(change == 0 && fallen.population == 0 && fallen.populationCarry == 0.75,
                "覆灭镇错误恢复或增长");
        fallen.population = 12;
        fallen.populationCarry = 0.5;
        int second = ForeignWorld.populationStep(fallen, 48);
        h.assertTrue(second == 0 && fallen.population == 12 && fallen.populationCarry == 0.5,
                "覆灭镇沿用旧逻辑时仍增长");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, batch = "foreignWorld")
    public static void capacityProductsDriveFormalGrowthAndMigration(GameTestHelper h) {
        var richGeo = new ForeignGeography("minecraft:overworld", 0, 0, List.of(),
                List.of("minecraft:cow", "minecraft:oak_log", "minecraft:stone"));
        var rich = new ForeignWorld.Place(UUID.randomUUID(), richGeo, 0, 2, 90, 0);
        h.assertTrue(ForeignWorld.capacity(rich) == 150,
                "三类物产应把二阶创镇上限 100 提到 150");
        int crossed = 0;
        for (int i = 0; i < 240 && rich.population < 150; i++) crossed += ForeignWorld.populationStep(rich, 1);
        h.assertTrue(rich.population == 150 && crossed == 60,
                "正式人口推进跨过旧上限 100 并停在动态承载量");
        var data = new ForeignVisitsData();
        var to = new ForeignWorld.Place(UUID.randomUUID(), richGeo, 0, 2, 100, 0);
        var from = new ForeignWorld.Place(UUID.randomUUID(), richGeo, 0, 2, 60, 0);
        data.world.places.put(to.id, to);
        data.world.places.put(from.id, from);
        var mover = new ForeignWorld.Person(UUID.randomUUID(), from.id, "Mover", new CompoundTag(), from.id);
        h.assertTrue(data.world.move(data, mover, from, to, 10, false)
                        && to.population == 101 && from.population == 59 && to.id.equals(mover.home),
                "迁入上限应与人口增长共用同一动态承载量");
        to.population = ForeignWorld.capacity(to);
        var blocked = new ForeignWorld.Person(UUID.randomUUID(), from.id, "Blocked", new CompoundTag(), from.id);
        h.assertTrue(!data.world.move(data, blocked, from, to, 10, false)
                        && to.population == 150 && from.population == 59,
                "达到动态承载量后拒绝迁入");

        var sparseGeo = new ForeignGeography("minecraft:overworld", 0, 0, List.of(),
                List.of("minecraft:rabbit", "minecraft:quartz"));
        var sparse = new ForeignWorld.Place(UUID.randomUUID(), sparseGeo, 0, 2, 96, 0);
        h.assertTrue(ForeignWorld.capacity(sparse) == 100, "仅一类物产维持创镇上限");
        for (int i = 0; i < 120; i++) ForeignWorld.populationStep(sparse, 1);
        h.assertTrue(sparse.population == 100, "受限地区在创镇上限停止增长");
        var barrenGeo = new ForeignGeography("minecraft:overworld", 0, 0, List.of(),
                List.of("minecraft:snow_block", "minecraft:ice"));
        var barren = new ForeignWorld.Place(UUID.randomUUID(), barrenGeo, 0, 1, 48, 0);
        h.assertTrue(ForeignWorld.capacity(barren) == 49, "没有可识别物产仍沿用创镇上限");

        h.assertTrue(ForeignPopulation.capacity(19, List.of()) == 19
                        && ForeignPopulation.capacity(19, List.of("minecraft:stone")) == 19
                        && ForeignPopulation.capacity(19, List.of("minecraft:cow", "minecraft:oak_log")) == 23
                        && ForeignPopulation.capacity(19, List.of("minecraft:cow", "minecraft:oak_log",
                        "minecraft:stone")) == 28
                        && ForeignPopulation.capacity(49, List.of("minecraft:cow", "minecraft:cherry_log")) == 61
                        && ForeignPopulation.capacity(49, List.of("minecraft:cow", "minecraft:cherry_log",
                        "minecraft:basalt")) == 73
                        && ForeignPopulation.capacity(100, List.of("minecraft:cow", "minecraft:oak_log")) == 125
                        && ForeignPopulation.capacity(100, List.of("minecraft:cow", "minecraft:oak_log",
                        "minecraft:sandstone")) == 150,
                "三档创镇上限的类别加成与整数下取整错误");
        h.assertTrue(ForeignPopulation.capacity(100, List.of("minecraft:cow", "minecraft:cow",
                        "minecraft:chicken", "minecraft:sheep")) == 100
                        && ForeignPopulation.capacity(100, List.of("minecraft:stone", "minecraft:stone",
                        "minecraft:cobblestone")) == 100,
                "重复同类物产不得叠加类别");
        h.assertTrue(ForeignPopulation.capacity(100, List.of("minecraft:stone", "custom:oak_log",
                        "custom:sweet_berries", "example:basalt")) == 100
                        && ForeignPopulation.capacity(100, List.of("minecraft:cow", "minecraft:oak_log",
                        "custom:stone")) == 125,
                "非 minecraft 命名空间不得当作有效物产");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, batch = "foreignWorld")
    public static void longLowRateBatchMatchesMonthlyAndReloadKeepsGeography(GameTestHelper h) {
        int capacity = ForeignPopulation.capacity(100, List.of("minecraft:cow", "minecraft:oak_log",
                "minecraft:stone"));
        var batch = ForeignPopulation.advance(8, 0d, capacity, 0.01d, 72);
        int pop = 8;
        double carry = 0d;
        for (int i = 0; i < 72; i++) {
            var one = ForeignPopulation.advance(pop, carry, capacity, 0.01d, 1);
            pop = one.population();
            carry = one.carry();
        }
        h.assertTrue(capacity == 150 && batch.population() > 8
                        && batch.population() == pop && Double.compare(batch.carry(), carry) == 0,
                "超过 48 个月的低增长率整批推进应与逐月等价");

        var level = h.getLevel();
        var data = new ForeignVisitsData();
        var id = UUID.randomUUID();
        var geo = new ForeignGeography("minecraft:overworld", 10, 10,
                List.of("minecraft:forest", "minecraft:plains"),
                List.of("minecraft:cow", "minecraft:oak_log", "minecraft:stone",
                        "minecraft:cow", "custom:oak_log"));
        var source = new ForeignWorld.Place(id, geo, 0, 2, 95, 0);
        data.world.places.put(id, source);
        var restored = reload(data, level);
        var loaded = restored.world.places.get(id);
        h.assertTrue(loaded != null && loaded.geo.products().equals(source.geo.products())
                        && ForeignWorld.capacity(loaded) == ForeignWorld.capacity(source),
                "读档保持已存物产与地理承载量");
        int expected = ForeignWorld.populationStep(source, 6);
        int actual = ForeignWorld.populationStep(loaded, 6);
        h.assertTrue(actual == expected && loaded.population == source.population
                        && Double.compare(loaded.populationCarry, source.populationCarry) == 0,
                "读档后的正式人口推进与原地理结果一致");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, batch = "foreignWorld", timeoutTicks = 800)
    public static void chronicleStaysHiddenWhileBatchingReloadResumesAndRegionsStayIndependent(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        Town host = host(level, 6_100_000);
        Town near = host(level, 6_100_000);
        Town far = host(level, 6_600_000);
        long firstDay = START / DAY;
        ForeignVisitsData fresh = new ForeignVisitsData();
        fresh.world.chronicle.years = 50;
        ForeignWorld.tick(fresh, level, List.of(host), START);
        h.assertTrue(fresh.world.chronicle.years == 50 && fresh.world.places.isEmpty()
                        && fresh.factions.isEmpty() && fresh.world.history.size() == 0
                        && ForeignDiplomacy.neighbors(fresh, host, false).isEmpty(),
                "首脉冲立即曝光了未完成前史");
        var pending = fresh.save(new CompoundTag(), level.registryAccess());
        h.assertTrue(pending.contains("World") && pending.getCompound("World").contains("PendingRegion"),
                "推演中存档没有保留续演进度");
        final ForeignVisitsData[] ref = {ForeignVisitsData.load(pending.copy(), level.registryAccess())};
        h.assertTrue(ref[0].world.chronicle.years == 50 && ref[0].world.places.isEmpty()
                && ref[0].factions.isEmpty(), "重载丢失前史目标或提前发布");
        ForeignWorld.tick(ref[0], level, List.of(host), START);
        h.assertTrue(ref[0].world.places.isEmpty() && ref[0].factions.isEmpty()
                && ref[0].world.history.size() == 0, "续演首个脉冲前就曝光了半份历史");
        // GameTest can advance 700 logical ticks while a real executor is still computing.
        // Synchronize this isolated test on completion of the actual background batch, not on server tick speed.
        java.util.concurrent.Executor receipt = work -> java.util.concurrent.CompletableFuture
                .runAsync(work, net.minecraft.Util.backgroundExecutor()).orTimeout(30, java.util.concurrent.TimeUnit.SECONDS).join();
        final int[] state = {0, 0, 0};
        final Map<String, List<UUID>> saved = new LinkedHashMap<>();
        h.onEachTick(() -> {
            if (state[0] >= 2) return;
            if (++state[1] > 700) h.fail("前史状态机在后台批次确认后仍未推进");
            var d = ref[0];
            if (state[0] == 0) {
                ForeignWorld.tick(d, level, List.of(host), START, receipt);
                if (d.world.places.isEmpty()) return;
                int count = d.world.places.size();
                h.assertTrue(count >= 4 && count <= 8, "新前史首批镇数异常");
                h.assertTrue(d.factions.size() == count && d.world.history.size() > 0, "前史发布缺少镇或史实");
                for (var place : d.world.places.values()) {
                    h.assertTrue(place.founded <= firstDay && d.factions.containsKey(place.id)
                                    && !d.factions.get(place.id).deceased(),
                            "前史镇未在建镇前建立或缺少领队");
                    h.assertTrue(place.month == (firstDay - place.founded) / ForeignWorld.MONTH,
                            "前史镇月份未对齐发布日");
                    h.assertTrue(agingSet(d.factions.get(place.id).person()), "前史领队没有已存寿命档案");
                    h.assertTrue(d.world.history.forTown(place.id).stream()
                                    .anyMatch(f -> f.kind().equals("prehistory") && f.day() == place.founded),
                            "前史镇缺少建镇史实");
                }
                h.assertTrue(d.world.people.values().stream().allMatch(person -> agingSet(person.archive)),
                        "前史居民没有已存寿命档案");
                var neighbors = ForeignDiplomacy.neighbors(d, host, false).stream()
                        .map(ForeignDiplomacy.Neighbor::id).toList();
                h.assertTrue(!neighbors.isEmpty(), "前史完成后近镇不可见");
                saved.put("first", neighbors);
                int before = d.world.places.size();
                ForeignWorld.tick(d, level, List.of(near), START, receipt);
                var nearIds = ForeignDiplomacy.neighbors(d, near, false).stream()
                        .map(ForeignDiplomacy.Neighbor::id).toList();
                h.assertTrue(d.world.places.size() == before && nearIds.equals(neighbors),
                        "近镇未共享同一批外镇");
                ForeignWorld.tick(d, level, List.of(far), START, receipt);
                h.assertTrue(d.world.places.size() == before
                                && ForeignDiplomacy.neighbors(d, far, false).isEmpty()
                                && d.world.chronicle.years == 50,
                        "远镇提前共享或未开始独立前史");
                state[2] = before;
                state[0] = 1;
                return;
            }
            ForeignWorld.tick(d, level, List.of(far), START, receipt);
            if (d.world.places.size() <= state[2]) return;
            int added = d.world.places.size() - state[2];
            h.assertTrue(added >= 4 && added <= 8, "远区新增前史镇数异常");
            var farIds = ForeignDiplomacy.neighbors(d, far, false).stream()
                    .map(ForeignDiplomacy.Neighbor::id).toList();
            var nearAfter = ForeignDiplomacy.neighbors(d, near, false).stream()
                    .map(ForeignDiplomacy.Neighbor::id).toList();
            var first = saved.get("first");
            h.assertTrue(!farIds.isEmpty() && nearAfter.equals(first), "远区前史未独立或改动了近镇邻居");
            h.assertTrue(farIds.stream().noneMatch(first::contains), "远近镇共享了独立外镇");
            var finished = reload(d, level);
            h.assertTrue(finished.world.chronicle.years == 50
                            && finished.world.places.size() == d.world.places.size()
                            && finished.world.history.size() == d.world.history.size(),
                    "前史完成后重载丢失结果");
            h.assertTrue(ForeignDiplomacy.neighbors(finished, near, false).stream()
                            .map(ForeignDiplomacy.Neighbor::id).toList().equals(first),
                    "重载后近镇共享丢失");
            h.assertTrue(ForeignDiplomacy.neighbors(finished, far, false).stream()
                            .map(ForeignDiplomacy.Neighbor::id).toList().equals(farIds),
                    "重载后远镇独立结果丢失");
            var savedDone = finished.save(new CompoundTag(), level.registryAccess());
            h.assertTrue(!savedDone.getCompound("World").contains("PendingRegion"), "完成后存档仍有未发布前史");
            int places = finished.world.places.size();
            int history = finished.world.history.size();
            ForeignWorld.tick(finished, level, List.of(host), START);
            h.assertTrue(finished.world.places.size() == places && finished.world.history.size() == history,
                    "完成后重复触发前史发布");
            state[0] = 2;
        });
        h.succeedWhen(() -> h.assertTrue(state[0] >= 2, "前史异步轮询未完成"));
    }

    @GameTest(template = TEMPLATE, batch = "foreignWorld", timeoutTicks = 120)
    public static void regionCoverageAtEdgeQueuesSurvivesLoadAndRequiresNewTerritory(GameTestHelper h) {
        var level = h.getLevel();
        String dim = level.dimension().location().toString();
        var first = new ForeignChronicle.Region(dim, 1000000, 1000000);
        var edge = new ForeignChronicle.Region(dim, 1005900, 1000000);
        var otherDimension = new ForeignChronicle.Region("minecraft:the_nether", first.x(), first.z());
        h.assertTrue(ForeignChronicle.uncoveredDemand(List.of(first), first, 5) == 0
                        && ForeignChronicle.uncoveredDemand(List.of(first), edge, 5) >= 2
                        && ForeignChronicle.uncoveredDemand(List.of(first), otherDimension, 5) == 5,
                "中心相距5900不是全面覆盖；相同坐标跨维度完全独立");
        var d = new ForeignVisitsData();
        d.world.chronicle.years = 50;
        for (int i = 0; i < 65; i++) {
            var placeId = new UUID(0, i);
            var oldGeo = new ForeignGeography(dim, -1000000 - i * 2500, -1000000, List.of(), List.of());
            d.world.places.put(placeId, new ForeignWorld.Place(placeId, oldGeo, 0, 0, 16, 0));
        }
        d.world.chronicle.request(d, level, dim, first.x(), first.z(), 10);
        var current = com.google.gson.JsonParser.parseString(new String(d.save(new CompoundTag(), level.registryAccess())
                .getCompound("World").getByteArray("PendingRegion"), java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
        h.assertTrue(current.getAsJsonArray("towns").size() >= 4 && d.world.places.size() == 65,
                "已存在的65个远方外镇不占本区的形成名额，发布前不触碰已有实体");
        d.world.chronicle.request(d, level, dim, edge.x(), edge.z(), 110);
        d.world.chronicle.request(d, level, dim, edge.x(), edge.z(), 112);
        var saved = d.save(new CompoundTag(), level.registryAccess());
        var queue = com.google.gson.JsonParser.parseString(new String(saved.getCompound("World").getByteArray("RegionQueue"),
                java.nio.charset.StandardCharsets.UTF_8)).getAsJsonArray();
        h.assertTrue(queue.size() == 1 && queue.get(0).getAsJsonObject().get("day").getAsLong() == 110,
                "重复确认不得覆盖原建镇日期或重复预约");
        d = reload(d, level);
        UUID id = UUID.randomUUID();
        var host = new Town(id, "Edge", "T", dim, new BlockPos(edge.x(), 63, edge.z()), new BlockPos(edge.x(), 67, edge.z()));
        h.assertTrue(d.world.chronicle.pendingFor(host), "推演中重载必须保留第二片区域");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, batch = "foreignWorld")
    public static void lifespanSettlesExactDayWithLeaderSuccessionAndRollback(GameTestHelper h) {
        var level = h.getLevel();
        var host = host(level, 6_200_000);
        var d = seed(level, host);
        var places = List.copyOf(d.world.places.values());
        var p = places.get(0);
        var q = places.get(1);
        var old = d.factions.get(p.id);
        var candidates = d.world.residents(p.id).stream().map(person -> person.id).toList();
        h.assertTrue(!candidates.isEmpty(), "测试镇缺少领队接替候选");
        d.world.residents(p.id).forEach(person -> setLifespan(person.archive, 0, 100_000));
        setLifespan(old.person(), 0, 960);
        int population = p.population;
        String oldName = p.leaderName;
        ForeignLife.advance(d, p, 959);
        h.assertTrue(d.factions.get(p.id).personId().equals(old.personId())
                        && !d.factions.get(p.id).deceased() && p.population == population
                        && deathFacts(d, p.id, old.personId()) == 0,
                "未到寿终日提前死亡");
        ForeignLife.advance(d, p, 960);
        var successor = d.factions.get(p.id);
        h.assertTrue(!successor.personId().equals(old.personId()) && !successor.deceased()
                        && candidates.contains(successor.personId()), "领队寿终后未由既有重要人物接替");
        h.assertTrue(p.population == population - 1
                        && d.world.residents(p.id).size() == candidates.size() - 1,
                "自然死亡人口或继任名单错误");
        var archived = d.world.people.get(old.personId());
        h.assertTrue(archived != null && archived.home == null && archived.archive.equals(old.person())
                        && archived.name.equals(oldName), "旧领队未保留历史档案");
        var deaths = d.world.history.forTown(p.id).stream()
                .filter(fact -> fact.kind().equals("death") && old.personId().equals(fact.person())).toList();
        h.assertTrue(deaths.size() == 1 && deaths.get(0).day() == 960, "死亡史实日期或次数错误");
        int after = p.population;
        int facts = d.world.history.size();
        ForeignLife.advance(d, p, 960);
        ForeignLife.advance(d, p, 900);
        ForeignLife.advance(d, p, 1400);
        h.assertTrue(d.world.history.size() == facts && p.population == after
                        && d.factions.get(p.id).personId().equals(successor.personId())
                        && deathFacts(d, p.id, old.personId()) == 1,
                "重复推进或倒拨重复结算死亡");
        var restored = reload(d, level);
        ForeignLife.advance(restored, restored.world.places.get(p.id), 1600);
        h.assertTrue(restored.world.history.size() == facts
                        && restored.factions.get(p.id).personId().equals(successor.personId())
                        && deathFacts(restored, p.id, old.personId()) == 1,
                "重载后倒拨或继续推进重复死亡");

        var qLeaderId = d.factions.get(q.id).personId();
        setLifespan(d.factions.get(q.id).person(), 0, 100_000);
        d.world.residents(q.id).forEach(person -> setLifespan(person.archive, 0, 100_000));
        var resident = d.world.residents(q.id).getFirst();
        setLifespan(resident.archive, 0, 950);
        int qPopulation = q.population;
        ForeignLife.advance(d, q, 949);
        h.assertTrue(q.id.equals(resident.home) && q.population == qPopulation
                        && deathFacts(d, q.id, resident.id) == 0, "普通人物未到寿终提前死亡");
        ForeignLife.advance(d, q, 950);
        var residentDeaths = d.world.history.forTown(q.id).stream()
                .filter(fact -> fact.kind().equals("death") && resident.id.equals(fact.person())).toList();
        h.assertTrue(resident.home == null && d.world.people.containsKey(resident.id)
                        && q.population == qPopulation - 1
                        && d.factions.get(q.id).personId().equals(qLeaderId)
                        && !d.factions.get(q.id).deceased()
                        && residentDeaths.size() == 1 && residentDeaths.get(0).day() == 950,
                "普通人物寿终结算、人口或领队状态错误");
        int qFacts = d.world.history.size();
        ForeignLife.advance(d, q, 950);
        ForeignLife.advance(d, q, 900);
        ForeignLife.advance(d, q, 1200);
        h.assertTrue(d.world.history.size() == qFacts && q.population == qPopulation - 1
                        && deathFacts(d, q.id, resident.id) == 1, "普通人物重复推进或倒拨重复死亡");
        var qRestored = reload(d, level);
        ForeignLife.advance(qRestored, qRestored.world.places.get(q.id), 1200);
        h.assertTrue(qRestored.world.history.size() == qFacts && qRestored.world.people.get(resident.id).home == null
                        && qRestored.world.places.get(q.id).population == qPopulation - 1,
                "普通人物重载后重复结算");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, batch = "foreignWorld")
    public static void lifespanSkipsAwayAndBackfillsLegacyAgingOnce(GameTestHelper h) {
        var level = h.getLevel();
        var host = host(level, 6_220_000);
        var d = seed(level, host);
        var places = List.copyOf(d.world.places.values());
        var p = places.get(0);
        var q = places.get(1);
        var r = places.get(2);
        for (var place : List.of(p, q, r)) {
            d.world.residents(place.id).forEach(person -> setLifespan(person.archive, 0, 100_000));
            setLifespan(d.factions.get(place.id).person(), 0, 100_000);
        }
        var pLeader = d.factions.get(p.id);
        setLifespan(pLeader.person(), 0, 960);
        int pPopulation = p.population;
        // 存档副本：寿终当天正常继任且死亡只记一次；寿终当天和过期后都不能再派旧领队。
        var copy = reload(d, level);
        var copyPlace = copy.world.places.get(p.id);
        ForeignLife.advance(copy, copyPlace, 959);
        h.assertTrue(copy.factions.get(p.id).personId().equals(pLeader.personId())
                        && !copy.factions.get(p.id).deceased() && copyPlace.population == pPopulation
                        && deathFacts(copy, p.id, pLeader.personId()) == 0,
                "副本未到寿终提前死亡");
        h.assertTrue(ForeignWorld.startExpedition(copy, p.id, 960, true) == null,
                "未等后台检查就派出了寿终当天的领队");
        var copySuccessor = copy.factions.get(p.id);
        h.assertTrue(!copySuccessor.personId().equals(pLeader.personId())
                        && !copySuccessor.deceased() && copyPlace.population == pPopulation - 1
                        && deathFacts(copy, p.id, pLeader.personId()) == 1,
                "寿终当天未正常继任或死亡不是一次");
        ForeignLife.advance(copy, copyPlace, 1000);
        h.assertTrue(copy.factions.get(p.id).personId().equals(copySuccessor.personId())
                        && !copy.factions.get(p.id).deceased() && copyPlace.population == pPopulation - 1
                        && deathFacts(copy, p.id, pLeader.personId()) == 1,
                "过期后重复结算死亡或再次换帅");
        var expired = ForeignWorld.startExpedition(copy, p.id, 1000, true);
        h.assertTrue(expired == null || expired.person().equals(copySuccessor.personId()),
                "过期后仍派出已故旧领队");
        if (expired != null) {
            h.assertTrue(ForeignWorld.finishExpedition(copy, expired,
                            copy.factions.get(p.id).person().copy(), false, 1000),
                    "过期副本返程写入失败");
        }
        // 另一分支：寿命结束前真实出行，跨过寿终日不被故乡后台重复结算，归来后再结算一次。
        h.assertTrue(d.factions.get(p.id).personId().equals(pLeader.personId())
                        && deathFacts(d, p.id, pLeader.personId()) == 0,
                "副本验证污染了原分支");
        var lease = ForeignWorld.startExpedition(d, p.id, 959, true);
        h.assertTrue(lease != null && pLeader.personId().equals(lease.person()) && d.personIsAway(p.id),
                "领队未处于真实远征在外状态");
        ForeignLife.advance(d, p, 960);
        ForeignLife.advance(d, p, 1000);
        h.assertTrue(d.factions.get(p.id).personId().equals(pLeader.personId())
                        && !d.factions.get(p.id).deceased() && p.population == pPopulation
                        && d.personIsAway(p.id)
                        && deathFacts(d, p.id, pLeader.personId()) == 0,
                "远征在外的领队跨过寿终日仍被故乡重复结算");
        h.assertTrue(ForeignWorld.finishExpedition(d, lease, d.factions.get(p.id).person().copy(), false, 1000)
                        && !d.personIsAway(p.id), "远征返回状态写入失败");
        ForeignLife.advance(d, p, 1000);
        var pDeaths = d.world.history.forTown(p.id).stream()
                .filter(fact -> fact.kind().equals("death") && pLeader.personId().equals(fact.person())).toList();
        h.assertTrue(!d.factions.get(p.id).personId().equals(pLeader.personId())
                        && !d.factions.get(p.id).deceased() && p.population == pPopulation - 1
                        && pDeaths.size() == 1 && pDeaths.get(0).day() == 960
                        && d.world.people.get(pLeader.personId()).home == null,
                "归镇后未按已存寿命结算与接替");

        var qLeader = d.factions.get(q.id);
        setLifespan(qLeader.person(), 0, 960);
        int qPopulation = q.population;
        var route = new ForeignVisitsData.Route(q.id, host.id());
        UUID visitId = UUID.randomUUID();
        d.visits.put(visitId, new ForeignVisitsData.Visit(visitId, route, START + 5 * DAY,
                new LinkedHashMap<>(Map.of(qLeader.personId(), true))));
        ForeignLife.advance(d, q, 1000);
        h.assertTrue(d.factions.get(q.id).personId().equals(qLeader.personId())
                        && !d.factions.get(q.id).deceased() && q.population == qPopulation
                        && deathFacts(d, q.id, qLeader.personId()) == 0,
                "在途出访的领队仍被后台结算死亡");
        d.visits.clear();
        ForeignLife.advance(d, q, 1000);
        h.assertTrue(!d.factions.get(q.id).personId().equals(qLeader.personId())
                        && q.population == qPopulation - 1
                        && deathFacts(d, q.id, qLeader.personId()) == 1,
                "在途结束仍未结算死亡");

        var rLeader = d.factions.get(r.id);
        var legacy = rLeader.person().getCompound("Domains").getCompound("Identity");
        legacy.remove("BirthDay");
        legacy.remove("LifespanDays");
        legacy.remove("ArrivalDay");
        int rPopulation = r.population;
        ForeignLife.advance(d, r, 1000);
        var backfilled = d.factions.get(r.id).person().getCompound("Domains").getCompound("Identity");
        long lifespan = backfilled.getLong("LifespanDays");
        long birth = backfilled.getLong("BirthDay");
        long deathDay = birth + lifespan;
        h.assertTrue(d.factions.get(r.id).personId().equals(rLeader.personId())
                        && !d.factions.get(r.id).deceased() && r.population == rPopulation
                        && deathFacts(d, r.id, rLeader.personId()) == 0,
                "补抽寿命的旧档领队被立即死亡");
        h.assertTrue(lifespan > 0 && birth != Long.MIN_VALUE && deathDay > 1000,
                "旧档缺字段未补抽并写回有效年龄寿命");
        var restored = reload(d, level);
        var restoredLeader = restored.factions.get(r.id).person().getCompound("Domains").getCompound("Identity");
        h.assertTrue(restoredLeader.getLong("LifespanDays") == lifespan && restoredLeader.getLong("BirthDay") == birth,
                "重载后旧档寿命被重抽");
        ForeignLife.advance(restored, restored.world.places.get(r.id), 1000);
        var again = restored.factions.get(r.id).person().getCompound("Domains").getCompound("Identity");
        h.assertTrue(again.getLong("LifespanDays") == lifespan && again.getLong("BirthDay") == birth
                        && deathFacts(restored, r.id, rLeader.personId()) == 0,
                "再次推进重复抽取寿命");
        ForeignLife.advance(restored, restored.world.places.get(r.id), deathDay - 1);
        h.assertTrue(restored.factions.get(r.id).personId().equals(rLeader.personId())
                        && !restored.factions.get(r.id).deceased(), "寿终日前一天误结算");
        ForeignLife.advance(restored, restored.world.places.get(r.id), deathDay);
        var deaths = restored.world.history.forTown(r.id).stream()
                .filter(fact -> fact.kind().equals("death") && rLeader.personId().equals(fact.person())).toList();
        h.assertTrue(deaths.size() == 1 && deaths.get(0).day() == deathDay
                        && !restored.factions.get(r.id).personId().equals(rLeader.personId())
                        && restored.world.places.get(r.id).population == rPopulation - 1,
                "旧档补抽寿命未在准确寿终日结算");
        ForeignLife.advance(restored, restored.world.places.get(r.id), deathDay + 100);
        h.assertTrue(deathFacts(restored, r.id, rLeader.personId()) == 1
                        && restored.world.places.get(r.id).population == rPopulation - 1,
                "旧档寿终后继续推进重复死亡");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, batch = "foreignWorld")
    public static void dateOrderedSeasonBudgetAndQuarterCursorSurviveReload(GameTestHelper h) {
        var level = h.getLevel();
        var d = new ForeignVisitsData();
        d.world.anchor = 100;
        d.world.seasonDay = 100;
        for (int i = 0; i < 3; i++) {
            UUID id = UUID.randomUUID();
            var geo = new ForeignGeography("minecraft:overworld", (i + 1) * 1000, 1000, List.of(), List.of());
            var place = new ForeignWorld.Place(id, geo, 100 + i * 4, 2, 20, 0);
            d.world.places.put(id, place);
            for (int j = 0; j < 8; j++) {
                UUID personId = UUID.randomUUID();
                var person = new ForeignWorld.Person(personId, id, "P" + j,
                        agedArchive(0, 100_000), id);
                person.lastMonth = place.month;
                d.world.people.put(personId, person);
            }
        }
        h.assertTrue(ForeignSeasons.boundary(0) && ForeignSeasons.boundary(3) && !ForeignSeasons.boundary(4)
                        && ForeignSeasons.next(2, 100, 1) == 3 && ForeignSeasons.next(3, 100, 1) == 4
                        && ForeignSeasons.next(5, 5, 1) == 5,
                "季界判断或单月游标封顶错误");
        long day = 300;
        long jump = day * DAY;
        ForeignWorld.tick(d, level, List.of(), jump);
        var ordered = List.copyOf(d.world.places.values());
        long monthDelta = ordered.stream().mapToLong(p -> p.month).sum();
        long seasonDelta = (d.world.seasonDay - d.world.anchor) / ForeignWorld.SEASON;
        long spent = monthDelta + seasonDelta;
        h.assertTrue(monthDelta > 0 && spent >= 48 && spent <= 48 + ordered.size(),
                "按日期的 48 预算首脉冲越界或休眠");
        h.assertTrue(ordered.get(0).month >= ordered.get(1).month && ordered.get(1).month >= ordered.get(2).month,
                "补算未按最早日期顺序推进");
        h.assertTrue(d.world.places.values().stream()
                        .anyMatch(p -> p.month < (day - p.founded) / ForeignWorld.MONTH),
                "首脉冲一次性完成全部补算");
        var reloaded = reload(d, level);
        h.assertTrue(reloaded.world.seasonDay == d.world.seasonDay
                        && d.world.places.keySet().stream().allMatch(id ->
                        reloaded.world.places.get(id).month == d.world.places.get(id).month)
                        && reloaded.world.history.size() == d.world.history.size(),
                "重载未保留分批补算进度");
        for (int i = 0; i < 8; i++) ForeignWorld.tick(reloaded, level, List.of(), jump);
        long expectedSeason = d.world.anchor
                + Math.floorDiv(day - d.world.anchor, ForeignWorld.SEASON) * ForeignWorld.SEASON;
        h.assertTrue(reloaded.world.places.values().stream()
                        .allMatch(p -> p.month == (day - p.founded) / ForeignWorld.MONTH),
                "补算未逐月推进到目标日期");
        h.assertTrue(reloaded.world.seasonDay == expectedSeason
                        && Math.floorMod(reloaded.world.seasonDay - reloaded.world.anchor, ForeignWorld.SEASON) == 0,
                "季游标未经过季界并停在最终季界");
        int history = reloaded.world.history.size();
        long months = reloaded.world.places.values().stream().mapToLong(p -> p.month).sum();
        var finished = reload(reloaded, level);
        h.assertTrue(finished.world.seasonDay == expectedSeason && finished.world.history.size() == history
                        && finished.world.places.values().stream().mapToLong(p -> p.month).sum() == months,
                "结束重载未保持月份与季游标");
        for (int i = 0; i < 3; i++) {
            ForeignWorld.tick(finished, level, List.of(), START);
            ForeignWorld.tick(finished, level, List.of(), jump);
        }
        h.assertTrue(finished.world.seasonDay == expectedSeason && finished.world.history.size() == history
                        && finished.world.places.values().stream()
                        .allMatch(p -> p.month == (day - p.founded) / ForeignWorld.MONTH),
                "时间倒拨或重载重复补算");
        h.assertTrue(reloaded.visits.isEmpty() && finished.visits.isEmpty(), "日期补算伪造了实际出访");
        h.succeed();
    }
}
