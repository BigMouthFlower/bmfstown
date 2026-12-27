package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ForeignHistoryReadingTests {
    private static final String TEMPLATE = "smoketests.empty3x3x3";
    private static ForeignHistory.Fact row(String kind, long day, UUID a, UUID b, int qty, ForeignEconomy.Good good) {
        return new ForeignHistory.Fact(kind, day, a, b, null, null, qty, "", "", "", good, null, false);
    }
    private static Component render(ForeignHistory.Entry e) {
        return ForeignHistory.describe(e, Component.literal("Town A"), Component.literal("Town B"), Component.literal("Anne"));
    }
    private static String key(ForeignHistory.Entry e) {
        return ((TranslatableContents) render(e).getContents()).getKey().replace("diplomacy.bmfstown.event.", "");
    }

    @GameTest(template = TEMPLATE, batch = "foreignWorld")
    public static void deliveriesGroupOnlySameDayDirectionAndOutcome(GameTestHelper h) {
        UUID a=UUID.randomUUID(), b=UUID.randomUUID(), c=UUID.randomUUID();
        var archive = new ForeignHistory();
        archive.add(row("delivery",10,a,b,4,ForeignEconomy.Good.WOOD));
        archive.add(row("delivery",10,a,b,3,ForeignEconomy.Good.FOOD));
        archive.add(row("relation_trade",10,a,b,7,null));
        archive.add(row("delivery",10,a,b,7,ForeignEconomy.Good.WOOD));
        archive.add(row("delivery",10,b,a,8,ForeignEconomy.Good.FOOD));
        archive.add(row("delivery",10,a,c,9,ForeignEconomy.Good.WOOD));
        archive.add(row("delivery",11,a,b,2,ForeignEconomy.Good.WOOD));
        archive.add(row("goods_lost_in_transit",10,a,b,6,ForeignEconomy.Good.WOOD));
        archive.add(row("goods_diverted",10,a,b,2,ForeignEconomy.Good.WOOD));
        archive.add(row("relation",10,a,b,1,null));
        archive.add(row("fall",10,a,c,0,null));
        var nbt = new CompoundTag(); archive.save(nbt);
        var restored = new ForeignHistory(); restored.load(nbt);
        h.assertTrue(archive.all().equals(restored.all()),"full archive preserves the category, quantity, and each original occurrence");
        var visible = ForeignHistory.readable(restored.forTown(a));
        var grouped = visible.stream().filter(e -> e.fact().kind().equals("delivery") && e.fact().day()==10
                && e.fact().from().equals(a) && e.fact().to().equals(b)).toList();
        h.assertTrue(visible.size()==8 && grouped.size()==1 && grouped.getFirst().goods().equals(
                Map.of(ForeignEconomy.Good.WOOD,11L,ForeignEconomy.Good.FOOD,3L)), "partition by direction/date/participating parties; ordinary shipments sum exactly");
        h.assertTrue(visible.getFirst().fact().day()==11 && ForeignHistory.major(visible.get(1).fact())
                && visible.stream().anyMatch(e -> key(e).equals("goods_lost_in_transit"))
                && visible.stream().anyMatch(e -> key(e).equals("goods_diverted"))
                && visible.stream().anyMatch(e -> key(e).equals("relation")), "separate outcomes; major facts first on their day; keep genuine relation change");
        h.assertTrue(ForeignHistory.readable(List.of(row("relation_trade",10,a,b,7,null))).size()==1, "no independent or legacy relation row silently discarded");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, batch = "foreignWorld")
    public static void oldCargoDoesNotAcquireImaginaryGoods(GameTestHelper h) {
        UUID a=UUID.randomUUID(), b=UUID.randomUUID();
        var archive = new ForeignHistory();
        archive.add(row("delivery",8,a,b,4,ForeignEconomy.Good.IRON));
        archive.add(row("delivery",8,a,b,7,ForeignEconomy.Good.WOOD));
        archive.add(row("delivery",8,a,b,1,ForeignEconomy.Good.FOOD));
        var nbt = new CompoundTag(); archive.save(nbt);
        var rows = nbt.getList("History", Tag.TAG_COMPOUND);
        rows.getCompound(0).remove("ResourceCategory");
        rows.getCompound(1).putString("ResourceCategory","UNKNOWN_FROM_LATER_VERSION");
        var restored = new ForeignHistory(); restored.load(nbt);
        var entry=ForeignHistory.readable(restored.all()).getFirst();
        h.assertTrue(entry.goods().equals(Map.of(ForeignEconomy.Good.FOOD,1L)) && entry.unclassified()==11,
                "only genuine food becomes food; unknown cargo remains unspecified");
        h.assertTrue(ForeignHistory.readable(restored.all()).size()==1 && restored.size()==3,"reading twice never duplicates or edits original archive");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, batch = "foreignWorld")
    public static void copyUsesEvidenceNotPrivateSettlementOrGuessedPopulation(GameTestHelper h) {
        UUID a=UUID.randomUUID(), b=UUID.randomUUID();
        var legacy = row("population",5,a,b,-16,null);
        var changed = new ForeignHistory.Fact("population",5,a,null,null,null,1,"","","",null,19,false);
        var summary = new ForeignHistory.Fact("population",5,a,null,null,null,3,"","","",null,25,true);
        var archive=new ForeignHistory(); archive.add(changed); archive.add(summary); archive.add(legacy);
        var nbt=new CompoundTag();archive.save(nbt);var restored=new ForeignHistory();restored.load(nbt);
        h.assertTrue(archive.all().equals(restored.all()),"population endpoints and since-founding summary survive reload");
        var rows=ForeignHistory.readable(restored.all());
        h.assertTrue(ForeignHistory.major(changed) && !ForeignHistory.major(legacy),
                "only confirmed population tier transitions qualify for the major-events view");
        h.assertTrue(key(rows.get(0)).equals("population_tier") && key(rows.get(1)).equals("population_since_founding")
                && key(rows.get(2)).equals("population_fell"), "confirmed tier and net summary distinguished from a legacy delta");
        var delivered = ForeignHistory.readable(List.of(row("visit_completed_delivered",1,a,b,1,null))).getFirst();
        var rejected = ForeignHistory.readable(List.of(row("visit_completed_rejected",1,a,b,-1,null))).getFirst();
        h.assertTrue(key(delivered).equals("visit_completed") && key(rejected).equals("visit_completed")
                && render(delivered).equals(render(rejected))
                && ((TranslatableContents) render(rejected).getContents()).getArgs().length == 2,"observable visit end must never announce a foreign return payment");
        var arrival=ForeignHistory.readable(List.of(row("arrival",1,a,b,0,null))).getFirst();
        h.assertTrue(key(arrival).equals("arrival_party"),"unnamed visitors do not imply attendance by a named leader");
        h.succeed();
    }

    @GameTest(template = TEMPLATE, batch = "foreignWorld")
    public static void oldMajorFactSurvivesPagesOfNewerShipmentsWithoutPrivateEvents(GameTestHelper h) {
        var level=h.getLevel();
        var host=new Town(UUID.randomUUID(),"Home","owner",level.dimension().location().toString(),
                net.minecraft.core.BlockPos.ZERO,new net.minecraft.core.BlockPos(2, 2, 2));
        UUID src=UUID.randomUUID(), unknownPerson=UUID.randomUUID(), otherHost=UUID.randomUUID();
        var data=new ForeignVisitsData();
        var geo=new ForeignGeography(host.dimension(),2500,0,List.of(),List.of());
        data.world.places.put(src,new ForeignWorld.Place(src,geo,0,0,15,0));
        data.factions.put(src,new ForeignVisitsData.Faction(src,"Foreign",UUID.randomUUID(),new CompoundTag(),false));
        ForeignWorld.markKnown(data,host.id(),src,1);
        data.world.history.add(row("founding",1,src,null,15,null));
        for(int i=0;i<80;i++)data.world.history.add(row("delivery",5+i,src,host.id(),2,ForeignEconomy.Good.FOOD));
        var before=ForeignDiplomacy.milestones(data,level,host,false,src,0);
        boolean found=before.lines().stream().anyMatch(c->c.getContents() instanceof TranslatableContents t
                && t.getKey().equals("diplomacy.bmfstown.event.founding"));
        data.world.history.add(new ForeignHistory.Fact("death",90,src,null,unknownPerson,null,0,"","","NeverMet"));
        data.world.history.add(row("raid_won",91,src,otherHost,0,null));
        data.world.history.add(row("relation",92,src,host.id(),65,null));
        h.assertTrue(found && before.equals(ForeignDiplomacy.milestones(data,level,host,false,src,0)),
                "old founding appears on first milestone page; hidden deaths, other hosts' wars and legacy score alone do not change count, page or text");
        var crossing=new ForeignHistory.Fact("relation",93,src,host.id(),null,null,1,"","","",null,0,false);
        h.assertTrue(ForeignHistory.major(crossing)
                && !ForeignHistory.major(new ForeignHistory.Fact("relation",94,src,host.id(),null,null,6,"","","",null,5,false)), "major relationship must actually cross a diplomatic band");
        h.succeed();
    }
}
