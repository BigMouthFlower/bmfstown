package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.calendar.TownCalendar;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.nbt.CompoundTag;
import java.util.List;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.Map;
import java.util.UUID;

/** Dates in the same public projection must refer to the same actual journey. */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ForeignDiplomacyPresentationTests {
    private static final String TEMPLATE = "smoketests.empty3x3x3";
    private static final long DAY = ForeignCalendar.DAY;
    private static final String PREFIX = "diplomacy.bmfstown.";

    private static boolean key(Component c, String expected) {
        return c.getContents() instanceof TranslatableContents t && t.getKey().equals(PREFIX + expected);
    }

    private static Object arg(Component c) {
        return ((TranslatableContents)c.getContents()).getArgs()[0];
    }

    @GameTest(template = TEMPLATE)
    public static void actualVisitDateDoesNotUseNextAnnualAppointment(GameTestHelper h) {
        var host = new Town(UUID.randomUUID(), "host", "owner", h.getLevel().dimension().location().toString(),
                h.absolutePos(BlockPos.ZERO), h.absolutePos(new BlockPos(2, 2, 2)));
        UUID source = UUID.randomUUID(), visit = UUID.randomUUID();
        var data = new ForeignVisitsData();
        data.visits.put(visit, new ForeignVisitsData.Visit(visit,
                new ForeignVisitsData.Route(source, host.id()), 103 * DAY + 1200, Map.of(UUID.randomUUID(), false)));
        var entry = new ForeignCalendar.Entry(host.id(), source, 3, 0, 1, 196, 197, 196 * DAY, ForeignCalendar.State.VISITING);
        var fields = ForeignDiplomacy.calendarFields(data, host, entry, 0, 100, 100 * DAY + 18000);
        h.assertTrue(key(fields[1], "calendar.departure_date") &&
                arg(fields[1]).equals(TownCalendar.formatDate(TownCalendar.dateOf(0, 103))) &&
                key(fields[2], "calendar.stay") && ((Number)arg(fields[2])).longValue() == 3 &&
                key(fields[3], "calendar.status.visiting"), "active departure date and remaining days do not use next annual arrival");
        fields = ForeignDiplomacy.calendarFields(data, host, entry, 0, 103, 103 * DAY);
        h.assertTrue(key(fields[2], "calendar.leaves_today"), "departure later today must be stated as today");
        data.visits.clear();
        fields = ForeignDiplomacy.calendarFields(data, host, entry, 0, 100, 100 * DAY);
        h.assertTrue(fields[1].getString().isEmpty() && fields[2].getString().isEmpty(),
                "no departure date from a next-year appointment if the live visit is missing");

        entry = new ForeignCalendar.Entry(host.id(), source, 3, 0, 1, 196, 197, 196 * DAY, ForeignCalendar.State.SCHEDULED);
        fields = ForeignDiplomacy.calendarFields(data, host, entry, 0, 190, 190 * DAY);
        h.assertTrue(key(fields[1], "calendar.arrival_date") &&
                arg(fields[1]).equals(TownCalendar.formatDate(TownCalendar.dateOf(0, 196))) &&
                key(fields[2], "calendar.days") && ((Number)arg(fields[2])).longValue() == 6,
                "future arrival date and days refer to the same appointment");
        fields = ForeignDiplomacy.calendarFields(data, host, entry, 0, 195, 195 * DAY);
        h.assertTrue(key(fields[2], "calendar.days_one"), "exactly one day uses singular in English");
        fields = ForeignDiplomacy.calendarFields(data, host, entry, 0, 197, 197 * DAY);
        h.assertTrue(key(fields[1], "calendar.planned_date") && fields[2].getString().isEmpty()
                && key(fields[3], "calendar.status.expected_late"), "past planned arrival does not promise arrival today");
        entry = new ForeignCalendar.Entry(host.id(), source, 3, 0, 1, 196, 197, 196 * DAY, ForeignCalendar.State.OVERDUE);
        fields = ForeignDiplomacy.calendarFields(data, host, entry, 0, 198, 198 * DAY);
        h.assertTrue(fields[2].getString().isEmpty() && key(fields[3], "calendar.status.overdue"),
                "overdue route must not claim zero days to arrival");
        h.succeed();
    }
    @GameTest(template = TEMPLATE)
    public static void landscapeUsesOnlyObservedPrevalence(GameTestHelper h) {
        var pine = "minecraft:taiga"; var ice = "minecraft:snowy_taiga"; var woods = "minecraft:forest";
        var names = List.of(pine, ice, woods);
        h.assertTrue(key(ForeignDiplomacy.landscape(names, List.of()), "biomes"), "old records give names without prevalence");
        h.assertTrue(key(ForeignDiplomacy.landscape(names, List.of(pine, ice, ice, pine, woods)), "biomes"),
                "a tie may not be narrated as a predominant biome");
        var common = ForeignDiplomacy.landscape(names, List.of(pine, ice, ice, woods));
        h.assertTrue(key(common, "survey.common") && Component.translatable("biome.minecraft.snowy_taiga").equals(arg(common)),
                "text must follow recorded surroundings, not assume a biome by name or estimate area");
        h.assertTrue(key(ForeignDiplomacy.landscape(List.of(pine), List.of(pine, pine)), "survey.one"),
                "an observation of just one biome is not a claim about unobserved land");
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void otherPlayerTownEventsDoNotAffectOurHistoryPages(GameTestHelper h) {
        var world = h.getLevel();
        var host = new Town(UUID.randomUUID(), "host A", "owner", world.dimension().location().toString(),
                new BlockPos(-1, 64, -1), new BlockPos(1, 66, 1));
        var other = new Town(UUID.randomUUID(), "host B", "owner", world.dimension().location().toString(),
                new BlockPos(100, 64, -1), new BlockPos(102, 66, 1));
        UUID source = UUID.randomUUID();
        var data = new ForeignVisitsData();
        var geo = new ForeignGeography(host.dimension(), 2500, 0, List.of(), List.of());
        data.world.places.put(source, new ForeignWorld.Place(source, geo, 0, 0, 14, 0));
        data.factions.put(source, new ForeignVisitsData.Faction(source, "source", UUID.randomUUID(), new CompoundTag(), false));
        ForeignWorld.markKnown(data, host.id(), source, 1);
        ForeignWorld.markKnown(data, other.id(), source, 1);
        data.world.history.add(new ForeignHistory.Fact("population", 1, source, null, null, null, 3, "", "", ""));
        data.world.history.add(new ForeignHistory.Fact("delivery", 2, source, host.id(), null, null, 4, "", "", ""));
        var before = ForeignDiplomacy.detail(data, world, host, false, source, 0, 100 * DAY);
        var otherBefore = ForeignDiplomacy.detail(data, world, other, false, source, 0, 100 * DAY);
        for (int j = 0; j < 36; j++)
            data.world.history.add(new ForeignHistory.Fact("delivery", 20 + j, source, other.id(), null, null, j, "", "", ""));
        var after = ForeignDiplomacy.detail(data, world, host, false, source, 0, 100 * DAY);
        var otherAfter = ForeignDiplomacy.detail(data, world, other, false, source, 0, 100 * DAY);
        h.assertTrue(before.totalPages() > 0 && before.equals(after) && otherAfter.totalPages() > otherBefore.totalPages(),
                "history and page count hide other player towns' transactions, but retain the authorized town's own");
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void missingTradeRouteUsesKnownHostilityNotInventedDates(GameTestHelper h) {
        var host = new Town(UUID.randomUUID(), "host", "owner", h.getLevel().dimension().location().toString(),
                h.absolutePos(BlockPos.ZERO), h.absolutePos(new BlockPos(2, 2, 2)));
        UUID source = UUID.randomUUID();
        var data = new ForeignVisitsData();
        var geo = new ForeignGeography(host.dimension(), 2500, 0, List.of(), List.of());
        var place = new ForeignWorld.Place(source, geo, 0, 0, 14, 0);
        data.world.places.put(source, place);
        data.factions.put(source, new ForeignVisitsData.Faction(source, "source", UUID.randomUUID(), new CompoundTag(), false));
        var view = new ForeignCalendar.CalendarView(100, 1, ForeignCalendar.State.NO_ROUTE, List.of());
        h.assertTrue(key(ForeignDiplomacy.missingCalendarStatus(data, host, view, source), "calendar.status.no_route"),
                "neutral town retains the actual no-route explanation");
        ForeignWorld.adjust(data, source, host.id(), -50, 100 * DAY);
        h.assertTrue(key(ForeignDiplomacy.missingCalendarStatus(data, host, view, source), "calendar.status.hostile"),
                "confirmed hostility excludes normal visits");
        place.fallen = true;
        h.assertTrue(key(ForeignDiplomacy.missingCalendarStatus(data, host, view, source), "calendar.status.fallen"),
                "confirmed destruction is a different known constraint");
        h.succeed();
    }

}
