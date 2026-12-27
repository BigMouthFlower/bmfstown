package com.bmf.bmfstown.town;

import com.bmf.bmfstown.chronicle.Chronicle;
import com.bmf.bmfstown.entity.Resident;
import net.minecraft.server.level.ServerLevel;

import java.util.List;
import java.util.UUID;

/** The local journal records witnessed dealings, not the rest of the simulated world. */
public final class ForeignLocalChronicle {
    private ForeignLocalChronicle() {}

    static void mirror(ForeignVisitsData data, ForeignHistory.Fact fact) {
        ServerLevel level = data.chronicleLevel;
        if (level == null || fact == null) return;
        UUID local, foreign;
        if (fact.from() != null && data.factions.containsKey(fact.from())
                && fact.to() != null && !data.factions.containsKey(fact.to())) {
            local = fact.to(); foreign = fact.from();
        } else if (fact.to() != null && data.factions.containsKey(fact.to())
                && fact.from() != null && !data.factions.containsKey(fact.from())) {
            local = fact.from(); foreign = fact.to();
        } else return;
        Town host = TownSaveData.get(level).findTown(local.toString());
        if (host == null || !ForeignWorld.known(data, host, foreign)) return;
        UUID person = fact.person();
        if (person != null && !ForeignIntelligence.knows(data, local, person)) return;
        String place = data.world.name(data, foreign, "");
        if (place.isBlank()) return;
        // The same witnessed exchange has an exact receipt. Keep the separate diplomacy fact,
        // but do not write a second, generic town-journal entry for it.
        if (fact.visit() != null && ("local_trade".equals(fact.kind()) || "local_robbery".equals(fact.kind()))) {
            String action = "local_trade".equals(fact.kind()) ? "exchange" : "robbery";
            if (Chronicle.has(level, local, "caravan:group:" + fact.visit() + ":" + fact.day() + ":" + action + ":0")) return;
        }
        String kind = "外交";
        String text;
        switch (fact.kind()) {
            case "local_trade" -> { kind = "贸易"; text = "本镇与「" + place + "」的来访商队完成了交易。"; }
            case "local_robbery" -> { kind = "冲突"; text = "「" + place + "」来访期间发生了抢夺。"; }
            case "visit_completed", "visit_completed_delivered", "visit_completed_rejected" -> text = "来自「" + place + "」的访客结束了这次来访。";
            case "visit_cancelled" -> text = "「" + place + "」原定的来访没能成行。";
            case "visit_delayed" -> text = "「" + place + "」的访客未按原定日期抵达。";
            case "relation" -> text = "本镇与「" + place + "」的关系发生变化（" + fact.value() + "）。";
            case "death" -> text = "「" + place + "」来访人物「" + fact.personName() + "」去世了。";
            case "return" -> text = "「" + place + "」来访人物「" + fact.personName() + "」已离开本镇。";
            case "exile" -> text = "「" + place + "」来访人物「" + fact.personName() + "」未能返回原镇。";
            case "envoy_arrived" -> { kind = "冲突"; text = "「" + place + "」的使者前来索求物资。"; }
            case "tribute_paid" -> { kind = "冲突"; text = "本镇向「" + place + "」交付了所索求的物资。"; }
            case "tribute_refused" -> { kind = "冲突"; text = "本镇拒绝了「" + place + "」的索求。"; }
            case "tribute_expired" -> { kind = "冲突"; text = "「" + place + "」使者的索求期限已过。"; }
            case "envoy_killed" -> { kind = "冲突"; text = "「" + place + "」的使者被杀。"; }
            case "raid_started" -> { kind = "冲突"; text = "「" + place + "」的进攻开始了。"; }
            case "raid_won" -> { kind = "冲突"; text = "本镇击退了「" + place + "」的来袭。"; }
            case "raid_withdrew" -> { kind = "冲突"; text = "「" + place + "」的来袭者撤离。"; }
            default -> { return; }
        }
        String key = "foreign:" + fact.kind() + ":" + foreign + ":"
                + (fact.visit() != null ? fact.visit() : fact.day() + ":" + fact.value() + ":" + person);
        // Reuse the established victory key so the original journal cannot double-record it.
        if ("raid_won".equals(fact.kind()) && fact.visit() != null) key = "hostile:defended:" + fact.visit();
        String displayKind = fact.kind().startsWith("visit_completed") ? "visit_completed" : fact.kind();
        String value = String.valueOf(fact.value());
        if (displayKind.equals("relation")) {
            // This fact stores the score after the change, not the change in points.
            displayKind = "relation_" + ForeignWorld.dispositionKey(fact.value());
        }
        Chronicle.addLocalizedNamedAt(level, local, key, kind, text, person, fact.personName(), null, "", List.of(),
                fact.day(), "chronicle.bmfstown.foreign." + displayKind,
                displayKind.equals("visit_completed") ? List.of(place) :
                        List.of(place, fact.personName() == null ? "" : fact.personName(), value));
    }

    static void contact(ForeignVisitsData data, UUID host, UUID faction, long day) {
        ServerLevel level = data.chronicleLevel;
        if (level == null || !data.factions.containsKey(faction)) return;
        Town town = TownSaveData.get(level).findTown(host.toString());
        if (town == null || !ForeignWorld.known(data, town, faction)) return;
        // An earlier witnessed arrival in a legacy save is already a real contact.
        // Do not invent a first contact on a later visit just because the journal key is new.
        if (data.world.history.forTown(faction).stream().anyMatch(f -> "arrival".equals(f.kind())
                && host.equals(f.to()) && f.day() < day)) return;
        String name = data.world.name(data, faction, "");
        if (name.isBlank()) return;
        Chronicle.addLocalizedNamedAt(level, host, "foreign:contact:" + faction, "外交",
                "本镇与「" + name + "」首次有了往来。", null, "", null, "", List.of(), day,
                "chronicle.bmfstown.foreign.contact", List.of(name));
    }

    static void completedVisit(ForeignVisitsData data, ForeignVisitsData.Visit visit, boolean anyReturned) {
        if (data.chronicleLevel == null || visit == null || !data.factions.containsKey(visit.route().factionId())) return;
        var commerce = ForeignCommerce.of(data);
        int result = commerce.returnDelivered(visit.id()) ? 1 : commerce.returnRejected(visit.id()) ? -1 : 0;
        String kind = result > 0 ? "visit_completed_delivered" : result < 0 ? "visit_completed_rejected" : "visit_completed";
        data.world.note(data, kind, TownCalendarDay.day(data.chronicleLevel),
                visit.route().factionId(), visit.route().townId(), null, visit.id(), result);
    }

    static void settlement(ServerLevel level, Town town, ForeignVisitsData.Visit visit, Resident local) {
        if (town == null || visit == null || local == null) return;
        var data = ForeignVisitsData.get(level);
        UUID source = visit.route().factionId();
        if (!data.factions.containsKey(source) || !ForeignWorld.known(data, town, source)) return;
        String name = data.world.name(data, source, "");
        if (name.isBlank()) return;
        Chronicle.addLocalizedNamedAt(level, town.id(), "foreign:settled:" + local.getUUID(), "外交",
                "来自「" + name + "」的「" + local.getName().getString() + "」在本镇定居。",
                local.getUUID(), local.getName().getString(), null, "", List.of(), TownCalendarDay.day(level),
                "chronicle.bmfstown.foreign.settled", List.of(name, local.getName().getString()));
    }

    static void scheduleOutcome(ForeignVisitsData data, ForeignVisitsData.Route route, int year, long day, boolean cancelled) {
        if (data.chronicleLevel == null || route == null || !data.factions.containsKey(route.factionId())) return;
        UUID key = UUID.nameUUIDFromBytes(("appointment:" + route.factionId() + ":" + route.townId() + ":" + year)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        data.world.note(data, cancelled ? "visit_cancelled" : "visit_delayed", day,
                route.factionId(), route.townId(), null, key, 0);
    }

    public static void trade(ServerLevel level, Town host, UUID visit, UUID source, String serial, String action,
                             com.bmf.bmfstown.chronicle.CaravanReceipt receipt) {
        if (level == null || host == null || visit == null || source == null) return;
        var data = ForeignVisitsData.get(level);
        var party = data.visits.get(visit);
        if (party == null || !party.route().townId().equals(host.id()) || !party.route().factionId().equals(source)) return;
        if (!ForeignWorld.known(data, host, source)) return;
        String place = data.world.name(data, source, "");
        if (place.isBlank()) return;
        long day = TownCalendarDay.day(level);
        Chronicle.addTradeReceipt(level, host.id(), visit, day, serial, action, place, receipt.encode());
        if ("exchange".equals(action) || "robbery".equals(action))
            data.world.note(data, "robbery".equals(action) ? "local_robbery" : "local_trade", day,
                    source, host.id(), null, visit, 0);
    }

    /** The request and its preview are not receipts. This hook is reached only after the atomic debit. */
    static void paidTribute(ServerLevel level, Town host, UUID source, UUID ticket,
                           net.minecraft.server.level.ServerPlayer payer, java.util.Map<net.minecraft.world.item.Item, Integer> goods) {
        var data = ForeignVisitsData.get(level);
        String place = data.world.name(data, source, "");
        if (host != null && !place.isBlank() && ForeignWorld.known(data, host, source)) {
            var items = goods.entrySet().stream().map(e -> com.bmf.bmfstown.chronicle.CaravanReceipt.line(
                    e.getKey().getDefaultInstance(), e.getValue())).toList();
            var receipt = new com.bmf.bmfstown.chronicle.CaravanReceipt(payer.getGameProfile().getName(), items, List.of(), "", "");
            String key = "foreign:tribute_paid:" + source + ":" + ticket;
            Chronicle.addLocalizedNamedAt(level, host.id(), key, "冲突", "本镇向「" + place + "」的使者交付了物资。",
                    null, "", null, "", List.of(), TownCalendarDay.day(level),
                    "chronicle.bmfstown.foreign.receipt_tribute", List.of(place, receipt.encode()));
        }
        if (host != null) hostile(level, host.id(), source, ticket, "tribute_paid");
    }

    static void hostile(ServerLevel level, UUID host, UUID source, UUID ticket, String kind) {
        var data = ForeignVisitsData.get(level);
        if (host == null || source == null || ticket == null || !data.factions.containsKey(source)) return;
        data.world.note(data, kind, TownCalendarDay.day(level), source, host, null, ticket, 0);
    }

    private static final class TownCalendarDay {
        static long day(ServerLevel level) { return Math.floorDiv(level.getServer().overworld().getDayTime(), 24000L); }
    }
}
