package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.chronicle.Chronicle;
import com.bmf.bmfstown.network.ChroniclePackets;
import io.netty.buffer.Unpooled;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ChronicleLocalizationTests {
    @GameTest(template = "smoketests.empty3x3x3")
    public static void visitReceiptsKeepCommittedItemsAndDoNotDoubleCount(GameTestHelper h) {
        var level = h.getLevel();
        UUID town = UUID.randomUUID(), visit = UUID.randomUUID();
        var paid = com.bmf.bmfstown.chronicle.CaravanReceipt.line(net.minecraft.world.item.Items.IRON_INGOT.getDefaultInstance(), 3);
        var got = com.bmf.bmfstown.chronicle.CaravanReceipt.line(net.minecraft.world.item.Items.RAW_COPPER.getDefaultInstance(), 1);
        String json = new com.bmf.bmfstown.chronicle.CaravanReceipt("Alpha", List.of(paid), List.of(got), "", "").encode();
        String textKey = "chronicle.bmfstown.foreign.receipt_exchange";
        for (int i = 0; i < 8; i++) {
            h.assertTrue(Chronicle.addTradeReceipt(level, town, visit, 41, "lot:0:" + i, "exchange", "秋洲", json),
                    "every committed batch must be present");
        }
        h.assertTrue(!Chronicle.addTradeReceipt(level, town, visit, 41, "lot:0:2", "exchange", "秋洲", json),
                "retry must not repeat the committed batch");
        Chronicle.addTradeReceipt(level, town, visit, 42, "lot:1:0", "exchange", "秋洲", json);
        Chronicle.addTradeReceipt(level, town, visit, 41, "once:4", "gift", "秋洲", json);
        var reloaded = Chronicle.testOnlyPageAfterReload(level,town,"贸易",null,Long.MAX_VALUE,25);
        h.assertTrue(reloaded.size() == 4 && reloaded.stream().filter(r -> r.day()==41 && textKey.equals(r.translationKey()))
                .mapToInt(r -> r.translationArgs().size()-1).sum()==8
                && reloaded.stream().filter(r -> r.day()==42 && textKey.equals(r.translationKey())).count()==1
                && reloaded.stream().allMatch(r -> r.translationArgs().get(0).equals("秋洲"))
                && reloaded.stream().flatMap(r -> r.translationArgs().stream().skip(1)).allMatch(json::equals)
                && json.contains("item.minecraft.iron_ingot") && json.contains("item.minecraft.raw_copper")
                && Chronicle.testOnlyHasAfterReload(level,town,"caravan:receipt:"+visit+":lot:0:2"),
                "old date and language-independent exact receipts survive splitting, paging and NBT reload");
        h.succeed();
    }

    @GameTest(template = "smoketests.empty3x3x3")
    public static void oldVisitJournalNeverSendsHiddenHomeAccountStatus(GameTestHelper h) {
        var level = h.getLevel();
        UUID town = UUID.randomUUID();
        for (var status : List.of("delivered","rejected")) {
            var old = new Chronicle.Entry(1,42,"外交","远方的后台结算",null,null,"","",List.of(),
                    "chronicle.bmfstown.foreign.visit_completed_"+status,List.of("秋洲","","-1"));
            var view = Chronicle.forDisplay(level,town,old,com.bmf.bmfstown.chronicle.HistoryNames.get(level));
            h.assertTrue(view.translationKey().equals("chronicle.bmfstown.foreign.visit_completed")
                    && view.translationArgs().equals(List.of("秋洲")) && !view.text().contains("结算"),
                    "do not send the remote accounting flag, even in legacy args or fallback text");
        }
        h.succeed();
    }

    @GameTest(template = "smoketests.empty3x3x3")
    public static void localizedAndLiteralJournalFactsRoundTrip(GameTestHelper h) {
        UUID town = UUID.randomUUID(), other = UUID.randomUUID(), resident = UUID.randomUUID();
        var level = h.getLevel();
        String key = "chronicle.bmfstown.foreign.arrival_annual";
        // The names themselves may contain punctuation or formatting symbols.
        List<String> args = List.of("source", "host", "first, A", "姓名、乙", "100%");
        String fallback = "保留的历史正文";
        boolean inserted = Chronicle.addLocalizedNamedAt(level, town, "visit:localized", "外交",
                fallback, resident, "first, A", null, "", List.of(), 42, key, args);
        boolean duplicate = Chronicle.addLocalizedNamedAt(level, town, "visit:localized", "外交",
                "different", resident, "first, A", null, "", List.of(), 42, key, args);
        Chronicle.add(level, town, "author", "故事", "作者原文", null, null);
        Chronicle.addLocalizedNamedAt(level, other, "foreign:wrong", "外交",
                "fallback", null, "", null, "", List.of(), 42, "unapproved.template", args);
        var read = Chronicle.testOnlyPageAfterReload(level, town, "", null, Long.MAX_VALUE, 10);
        var local = read.stream().filter(r -> r.text().equals(fallback)).findFirst().orElseThrow();
        var old = read.stream().filter(r -> r.text().equals("作者原文")).findFirst().orElseThrow();
        var invalid = Chronicle.testOnlyPageAfterReload(level, other, "", null, Long.MAX_VALUE, 10).getFirst();
        h.assertTrue(inserted && !duplicate && read.size() == 2 &&
                local.day() == 42 && local.translationKey().equals(key) && local.translationArgs().equals(args)
                && old.translationKey().isEmpty() && old.translationArgs().isEmpty()
                && invalid.translationKey().isEmpty() && invalid.translationArgs().isEmpty()
                && invalid.text().equals("fallback"),
                "new structured facts preserve key, individual names, date and dedupe; old author text remains literal");
        var row = new ChroniclePackets.EntryRow(local.id(), local.day(), local.kind(), local.text(),
                local.first(), local.second(), local.firstName(), local.secondName(),
                local.translationKey(), local.translationArgs());
        var legacy = new ChroniclePackets.EntryRow(old.id(), old.day(), old.kind(), old.text(),
                old.first(), old.second(), old.firstName(), old.secondName());
        var buf = Unpooled.buffer();
        try {
            ChroniclePackets.EntryRow.STREAM_CODEC.encode(buf, row);
            ChroniclePackets.EntryRow.STREAM_CODEC.encode(buf, legacy);
            h.assertTrue(row.equals(ChroniclePackets.EntryRow.STREAM_CODEC.decode(buf)) &&
                    legacy.equals(ChroniclePackets.EntryRow.STREAM_CODEC.decode(buf)) && !buf.isReadable(),
                    "structured row and legacy constructor preserve exact wire boundaries and names");
        } finally { buf.release(); }
        h.succeed();
    }
}
