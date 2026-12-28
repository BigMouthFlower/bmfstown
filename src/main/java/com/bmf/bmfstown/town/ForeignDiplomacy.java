package com.bmf.bmfstown.town;

import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.chronicle.HistoryNames;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** 手册的只读服务端投影：不传虚拟坐标、不传 NBT；历史按所选外镇单次索引读取。 */
public final class ForeignDiplomacy {
    private ForeignDiplomacy() {}
    private static final int PAGE = 24;
    private static final int CALENDAR_PAGE = 12;
    public record Neighbor(UUID id, String name, int blocks) {}
    public record Page(int totalPages, List<Component> lines) {}

    /** 季历视图的一行：只带已知来源的公开商路信息。 */
    public record CalendarEntry(UUID id, String name, Component line) {}

    /** 季历视图的一页；无商路、无广场、推演中等状态通过 messages 明确提示。 */
    public record CalendarResult(int totalPages, List<CalendarEntry> entries, List<Component> messages) {
        public CalendarResult {
            entries = List.copyOf(entries);
            messages = List.copyOf(messages);
        }
    }

    public static List<Neighbor> neighbors(ServerLevel level, Town host, boolean extended) {
        return neighbors(ForeignVisitsData.get(level), host, extended);
    }

    static List<Neighbor> neighbors(ForeignVisitsData data, Town host, boolean extended) {
        return data.world.places.values().stream()
                .filter(p -> p.geo.visible(host, extended) && ForeignWorld.known(data, host, p.id) && data.factions.containsKey(p.id))
                .map(p -> new Neighbor(p.id, data.factions.get(p.id).name(),
                        (int)Math.round(Math.sqrt(p.geo.distanceSquared(host)))))
                .sorted(Comparator.comparingInt(Neighbor::blocks).thenComparing(Neighbor::id)).toList();
    }

    // Only project the permitted rows of the requested page; do not format full histories for the list.
    public record Overview(Component standing, Component geography) {}

    static Component disposition(int score) {
        return line(ForeignWorld.dispositionKey(score));
    }

    private static Component direction(Town host, ForeignGeography geo) {
        double angle = Math.atan2(geo.z() - ForeignGeography.centerZ(host), geo.x() - ForeignGeography.centerX(host));
        return line("direction." + Math.floorMod((int)Math.round(angle * 4 / Math.PI), 8));
    }

    public static Overview overview(ServerLevel level, Town host, boolean extended, UUID id) {
        return overview(ForeignVisitsData.get(level), level, host, extended, id);
    }

    static Overview overview(ForeignVisitsData data, Town host, boolean extended, UUID id) {
        return overview(data, null, host, extended, id);
    }

    static Overview overview(ForeignVisitsData data, ServerLevel level, Town host, boolean extended, UUID id) {
        if (level == null) return overview(data, null, host, extended, id, null, 0, 0);
        long at = now(level);
        long epoch = TownCalendar.get(level).epochDay(level);
        var view = ForeignVisits.calendarView(data, level, host, at);
        return overview(data, level, host, extended, id, view, epoch, at);
    }

    /** 列表整页复用同一份 CalendarView 与纪元，避免每行重新扫描所有年历。 */
    public static List<Overview> overviews(ServerLevel level, Town host, boolean extended, List<Neighbor> neighbors) {
        if (neighbors.isEmpty()) return List.of();
        return overviews(ForeignVisitsData.get(level), level, host, extended, neighbors, now(level));
    }

    public static List<Overview> overviews(ForeignVisitsData data, ServerLevel level, Town host,
                                            boolean extended, List<Neighbor> neighbors) {
        return overviews(data, level, host, extended, neighbors, now(level));
    }

    public static List<Overview> overviews(ForeignVisitsData data, ServerLevel level, Town host,
                                            boolean extended, List<Neighbor> neighbors, long at) {
        if (neighbors.isEmpty()) return List.of();
        long epoch = TownCalendar.get(level).epochDay(level);
        var view = ForeignVisits.calendarView(data, level, host, at);
        List<Overview> out = new ArrayList<>(neighbors.size());
        for (var neighbor : neighbors) {
            out.add(overview(data, level, host, extended, neighbor.id(), view, epoch, at));
        }
        return List.copyOf(out);
    }

    public static Overview overview(ForeignVisitsData data, ServerLevel level, Town host, boolean extended, UUID id,
                                     ForeignCalendar.CalendarView view, long epoch, long now) {
        var p = data.world.places.get(id);
        if (p == null || !data.factions.containsKey(id) || !p.geo.visible(host, extended) || !ForeignWorld.known(data, host, id)) {
            return new Overview(Component.empty(), Component.empty());
        }
        int score = ForeignWorld.relation(data, host.id(), id);
        Component standing = line("standing_short", disposition(score));
        var status = p.fallen ? line("fallen")
                : Component.empty().append(scale(p.population)).append(" · ").append(line("population", p.population));
        Component geo = line("overview", direction(host, p.geo), status,
                view == null ? Component.empty() : calendarOverview(data, host, view, id, epoch, now));
        return new Overview(standing, geo);
    }

    public static Page detail(ServerLevel level, Town host, boolean extended, UUID faction, int page) {
        return detail(ForeignVisitsData.get(level), level, host, extended, faction, page);
    }

    static Page detail(ForeignVisitsData data, ServerLevel level, Town host, boolean extended, UUID id, int page) {
        return detail(data, level, host, extended, id, page, now(level));
    }

    static Page detail(ForeignVisitsData data, ServerLevel level, Town host, boolean extended, UUID id, int page, long now) {
        ForeignWorld w = data.world;
        var p = w.places.get(id);
        var f = data.factions.get(id);
        if (p == null || f == null || !p.geo.visible(host, extended) || !ForeignWorld.known(data, host, id)) return new Page(0, List.of());
        HistoryNames names = HistoryNames.get(level);
        long epoch = TownCalendar.get(level).epochDay(level);
        List<Component> summary = new ArrayList<>();
        var geo = p.geo;
        summary.add(line("route", direction(host, geo),
                (int)Math.round(Math.sqrt(geo.distanceSquared(host)))));
        summary.add(line("founded", date(epoch, p.founded)));
        summary.add(p.fallen ? line("fallen") : line("population_scale", scale(p.population), p.population));
        if (!p.fallen && p.seasonalCapacity > 0)
            summary.add(line("peak", Math.max(p.population, w.chronicle.peak(id)), p.seasonalCapacity));
        if (!geo.biomes().isEmpty()) {
            summary.add(landscape(geo.biomes(), geo.samples().stream().map(ForeignHabitat.Point::biome).toList()));
        }
        var economy = w.chronicle.liveEconomy().towns.get(id);
        if (!p.fallen && economy != null && !geo.samples().isEmpty()) {
            if (economy.unopenedCaches > 0) summary.add((economy.unopenedCaches == 1 ? line("caches.one") : line("caches", economy.unopenedCaches)));
            if (economy.encounters > 0) summary.add(line("hazards", economy.encounters, economy.casualties));
        }
        int score = ForeignWorld.relation(data, host.id(), p.id);
        summary.add(line("standing", host.name(), score, disposition(score)));
        for (var e : w.relations.entrySet()) {
            var pair = e.getKey();
            UUID peer = pair.a().equals(id) ? pair.b() : pair.b().equals(id) ? pair.a() : null;
            if (peer != null && data.factions.containsKey(peer) && ForeignWorld.known(data, host, peer)) {
                summary.add(line("ties", data.factions.get(peer).name(), e.getValue(), disposition(e.getValue())));
            }
        }
        var view = ForeignVisits.calendarView(data, level, host, now);
        addCalendarSummary(summary, data, host, view, id, epoch, now, false);
        var goods = ForeignWorld.products(data, p.id);
        summary.add(line("products", goods.isEmpty() ? line("products.none")
                : join(goods.stream().map(ForeignDiplomacy::product).toList())));
        var needs = ForeignIntelligence.needs(data, id);
        summary.add(line("needs", needs.isEmpty() ? line("needs.none") : join(needs.entrySet().stream()
                .map(e -> line(e.getValue() == 1 ? "good.item.one" : "good.item", line("good." + e.getKey().name().toLowerCase(Locale.ROOT)), e.getValue()))
                .toList())));
        summary.add(line("people"));
        int peopleStart = summary.size();
        if (ForeignIntelligence.knows(data, host.id(), f.personId())) {
            String fallback = data.archivedName(f.personId(), level.registryAccess());
            String latest = names.person(f.personId(), fallback == null ? p.leaderName : fallback);
            Component leader = latest.isBlank() ? line("unnamed") : Component.literal(latest);
            String state = f.deceased() ? "dead" : p.settled ? "settled" : data.personIsAway(p.id)
                    ? "travelling" : p.fallen ? "exile" : "home";
            summary.add(line("leader", leader, line("status." + state)));
            addKnownRecord(summary, data, host, f.personId(), epoch);
        }
        // 只向客户端投影本镇真实认识的人；未知居民不发送姓名、出身或占位空行。
        for (var viewRow : knownViews(data, host, id)) {
            if (viewRow.id().equals(f.personId())) continue;
            String name = names.person(viewRow.id(), viewRow.name());
            Component nameComponent = name.isBlank() ? line("unnamed") : Component.literal(name);
            if (viewRow.alive() && "home".equals(viewRow.status()) && id.equals(viewRow.home())) {
                summary.add(line("resident", nameComponent, townComponent(data, host, names, viewRow.origin())));
            } else {
                // A former affiliation can be an origin fallback, not proof of current residence.
                summary.add(line("known_person", nameComponent, townComponent(data, host, names, viewRow.origin()),
                        line("status." + viewRow.status())));
                if (viewRow.alive() && viewRow.home() != null && !viewRow.home().equals(viewRow.origin())
                        && visibleParty(data, host, viewRow.home()))
                    summary.add(line("current_home", townComponent(data, host, names, viewRow.home())));
                else if (viewRow.alive() && "settled".equals(viewRow.status())
                        && viewRow.affiliation() != null && !viewRow.affiliation().equals(viewRow.origin())
                        && visibleParty(data, host, viewRow.affiliation()))
                    summary.add(line("current_home", townComponent(data, host, names, viewRow.affiliation())));
            }
            addKnownRecord(summary, data, host, viewRow.id(), epoch);
        }

        if (summary.size() == peopleStart) summary.add(line("people.none"));
        return historyPage(data, host, id, page, names, epoch, summary, false);
    }

    public static Page milestones(ServerLevel level, Town host, boolean extended, UUID id, int page) {
        return milestones(ForeignVisitsData.get(level), level, host, extended, id, page);
    }

    static Page milestones(ForeignVisitsData data, ServerLevel level, Town host, boolean extended, UUID id, int page) {
        var place = data.world.places.get(id);
        if (place == null || !data.factions.containsKey(id) || !place.geo.visible(host, extended)
                || !ForeignWorld.known(data, host, id)) return new Page(0, List.of());
        return historyPage(data, host, id, page, HistoryNames.get(level), TownCalendar.get(level).epochDay(level),
                new ArrayList<>(), true);
    }

    private static Page historyPage(ForeignVisitsData data, Town host, UUID id, int page, HistoryNames names,
                                    long epoch, List<Component> summary, boolean milestones) {
        var w = data.world;
        // Filter private parties and unknown identities before aggregation, sorting and pagination.
        List<ForeignHistory.Fact> facts = new ArrayList<>();
        for (var fact : w.history.forTown(id)) {
            if (visibleFact(data, host, id, fact) && (!milestones || ForeignHistory.major(fact))) facts.add(fact);
        }
        var entries = ForeignHistory.readable(facts);
        if (milestones && entries.isEmpty()) summary.add(line("milestones.none"));
        else summary.add(line(milestones ? "milestones" : "history", entries.size()));
        // 日期单独一行；保持一则史实的两行在同一分片内。大量历史也只格式化本页。
        if ((summary.size() & 1) != 0) summary.add(summary.size() - 1, Component.empty());
        int pages = Math.ceilDiv(summary.size() + entries.size() * 2, PAGE);
        if (page < 0 || page >= pages) return new Page(pages, List.of());
        int start = page * PAGE;
        List<Component> out = new ArrayList<>();
        if (start < summary.size()) out.addAll(summary.subList(start, Math.min(summary.size(), start + PAGE)));
        int offset = Math.max(0, start - summary.size()) / 2;
        for (int i = offset; i < entries.size() && out.size() < PAGE; i++) {
            var item = entries.get(i);
            var fact = item.fact();
            out.add(date(epoch, fact.day()));
            Component a = party(data, host, names, w, fact.from(), fact.fromName());
            Component b = party(data, host, names, w, fact.to(), fact.toName());
            Component actor = person(data, host, names, fact);
            Component event = ForeignHistory.describe(item, a, b, actor);
            if (ForeignHistory.major(fact)) {
                event = event.copy().withStyle(net.minecraft.ChatFormatting.GOLD);
            }
            out.add(event);
        }
        return new Page(pages, List.copyOf(out));
    }

    /** 外交手册的本镇年历投影；复用 ForeignVisits.calendarView，未知来源不会出现在结果里。 */
    public static List<Component> calendar(ServerLevel level, Town host) {
        return calendar(ForeignVisitsData.get(level), level, host);
    }

    public static List<Component> calendar(ForeignVisitsData data, ServerLevel level, Town host) {
        long at = now(level);
        long epoch = TownCalendar.get(level).epochDay(level);
        var view = ForeignVisits.calendarView(data, level, host, at);
        List<CalendarEntry> entries = calendarEntries(data, host, view, epoch, at);
        if (entries.isEmpty()) return calendarMessages(view, entries);
        List<Component> lines = new ArrayList<>(entries.size());
        for (var entry : entries) lines.add(entry.line());
        return List.copyOf(lines);
    }

    /** 季历视图分页；与邻镇列表一样每页 12 条，按已知商路预计到访日期排序。 */
    public static CalendarResult calendarPage(ServerLevel level, Town host, int page) {
        return calendarPage(ForeignVisitsData.get(level), level, host, page, now(level));
    }

    public static CalendarResult calendarPage(ForeignVisitsData data, ServerLevel level, Town host, int page) {
        return calendarPage(data, level, host, page, now(level));
    }

    public static CalendarResult calendarPage(ForeignVisitsData data, ServerLevel level, Town host, int page, long at) {
        long epoch = TownCalendar.get(level).epochDay(level);
        var view = ForeignVisits.calendarView(data, level, host, at);
        List<CalendarEntry> entries = calendarEntries(data, host, view, epoch, at);
        List<Component> messages = calendarMessages(view, entries);
        int totalPages = Math.max(1, Math.ceilDiv(entries.size(), CALENDAR_PAGE));
        if (page < 0 || page >= totalPages) return new CalendarResult(totalPages, List.of(), messages);
        int from = page * CALENDAR_PAGE;
        int to = Math.min(entries.size(), from + CALENDAR_PAGE);
        return new CalendarResult(totalPages, entries.subList(from, to), messages);
    }

    private static List<CalendarEntry> calendarEntries(ForeignVisitsData data, Town host,
                                                       ForeignCalendar.CalendarView view, long epoch, long now) {
        List<ForeignCalendar.Entry> ordered = new ArrayList<>(view.entries());
        ordered.sort(Comparator.comparingLong(ForeignCalendar.Entry::startDay)
                .thenComparing(ForeignCalendar.Entry::sourceId));
        List<CalendarEntry> out = new ArrayList<>();
        for (var entry : ordered) {
            UUID source = entry.sourceId();
            // 未知外镇与未知来源绝不进入季历视图或网络投影。
            if (!data.factions.containsKey(source) || !ForeignWorld.known(data, host, source)) continue;
            String name = data.factions.get(source).name();
            Component[] fields = calendarFields(data, host, entry, epoch, view.nowDay(), now);
            Component text = line("calendar.route.named", name, fields[0], fields[1], fields[2], fields[3]);
            out.add(new CalendarEntry(source, name, text));
        }
        return out;
    }

    private static List<Component> calendarMessages(ForeignCalendar.CalendarView view, List<CalendarEntry> entries) {
        if (!entries.isEmpty()) return List.of();
        if (view.entries().isEmpty() && (view.state() == ForeignCalendar.State.SIMULATING
                || view.state() == ForeignCalendar.State.NO_PLAZA
                || view.state() == ForeignCalendar.State.NO_ROUTE)) {
            return List.of(line("calendar.status." + stateKey(view.state())));
        }
        return List.of(line("calendar.status.unknown"));
    }

    /** 仅当存在真实的获知来源与日期时补充，旧占位或未知来源不臆造。 */
    private static Component cultureSubject(String key) {
        if (key.startsWith("idle:")) {
            try { return com.bmf.bmfstown.book.BookLexicon.title(Long.parseLong(key.substring(5))); }
            catch (NumberFormatException ignored) { return line("unspecified"); }
        }
        if (com.bmf.bmfstown.book.SpecialBookRegistry.byId(key) != null)
            return Component.translatable("book.bmfstown.special." + key + ".name");
        return key.isBlank() ? line("unspecified") : Component.literal(key);
    }

    private static void addKnownRecord(List<Component> summary, ForeignVisitsData data, Town host,
                                       UUID person, long epoch) {
        var known = ForeignIntelligence.known(data, host.id(), person);
        if (known == null) return;
        for (var fact : ForeignCulture.knownFacts(data, host.id(), person)) {
            if (privateTown(data, host, fact.place()) || !visibleParty(data, host, fact.place())) continue;
            Component subject = cultureSubject(fact.subject());
            if ("employment".equals(fact.kind())) {
                if (!fact.profession().isBlank()) summary.add(line("culture.employment", date(epoch,fact.day()),
                        Component.translatable("profession.bmfstown." + fact.profession())));
            } else if (java.util.Set.of("carried","studied","copied").contains(fact.kind())) {
                summary.add(line("culture." + fact.kind(), date(epoch,fact.day()), subject));
            }
        }
        if (known.day() == Long.MIN_VALUE) return;
        String source = known.source() == null ? "" : known.source();
        String key = switch (source) {
            case ForeignIntelligence.ARRIVAL -> "known_source.arrival";
            case ForeignIntelligence.SETTLED -> "known_source.settled";
            case ForeignIntelligence.RETURN -> "known_source.return";
            case ForeignIntelligence.DEATH -> "known_source.death";
            default -> null;
        };
        if (key == null) return;
        summary.add(line("known_source", line(key)));
        summary.add(line("known_date", date(epoch, known.day())));
    }

    private static void addCalendarSummary(List<Component> summary, ForeignVisitsData data, Town host,
                                           ForeignCalendar.CalendarView view, UUID source, long epoch,
                                           long now, boolean named) {
        ForeignCalendar.Entry entry = null;
        for (var item : view.entries()) {
            if (item.sourceId().equals(source)) {
                entry = item;
                break;
            }
        }
        if (entry == null) {
            summary.add(missingCalendarStatus(data, host, view, source));
            return;
        }
        Component[] fields = calendarFields(data, host, entry, epoch, view.nowDay(), now);
        summary.add(line("calendar.route", fields[0], fields[1], fields[2]));
        summary.add(fields[3]);
    }

    private static Component calendarOverview(ForeignVisitsData data, Town host, ForeignCalendar.CalendarView view,
                                              UUID source, long epoch, long now) {
        for (var entry : view.entries()) {
            if (entry.sourceId().equals(source)) {
                Component[] fields = calendarFields(data, host, entry, epoch, view.nowDay(), now);
                return line("calendar.short", fields[0], fields[1], fields[2], fields[3]);
            }
        }
        return missingCalendarStatus(data, host, view, source);
    }

    /** Explain only confirmed route restrictions; an actual scheduled or active entry takes precedence. */
    static Component missingCalendarStatus(ForeignVisitsData data, Town host, ForeignCalendar.CalendarView view, UUID source) {
        if (ForeignWorld.extinct(data, source)) return line("calendar.status.fallen");
        if (ForeignWorld.relation(data, source, host.id()) <= -50) return line("calendar.status.hostile");
        if (view.entries().isEmpty() && (view.state() == ForeignCalendar.State.SIMULATING
                || view.state() == ForeignCalendar.State.NO_PLAZA
                || view.state() == ForeignCalendar.State.NO_ROUTE)) {
            return line("calendar.status." + stateKey(view.state()));
        }
        return line("calendar.status.unknown");
    }

    /**
     * Shared calendar presentation. The annual appointment and the active visit have different
     * clocks; an active visit's departure is derived from that visit, not next year's window.
     * Empty components represent absent evidence, not invented dates or causes.
     */
    static Component[] calendarFields(ForeignVisitsData data, Town host, ForeignCalendar.Entry entry,
                                      long epoch, long today, long now) {
        Component routine = line("calendar.routine", season(ForeignCalendar.seasonFor(entry.sourceId())));
        Component status = line("calendar.status." + stateKey(entry.state()));
        long day = Math.floorDiv(entry.due(), ForeignCalendar.DAY);
        Component appointment = line("calendar.arrival_date", date(epoch, day));
        Component remaining = Component.empty();
        if (entry.state() == ForeignCalendar.State.VISITING) {
            long ends = Long.MIN_VALUE;
            for (var visit : data.visits.values()) {
                if (visit.route().factionId().equals(entry.sourceId())
                        && visit.route().townId().equals(host.id()) && now < visit.endsAt()) {
                    ends = Math.max(ends, visit.endsAt());
                }
            }
            if (ends != Long.MIN_VALUE) {
                long endDay = Math.floorDiv(ends, ForeignCalendar.DAY);
                appointment = line("calendar.departure_date", date(epoch, endDay));
                long days = Math.max(0, endDay - today);
                remaining = days == 0 ? line("calendar.leaves_today") : line(days == 1 ? "calendar.stay_one" : "calendar.stay", days);
            } else {
                appointment = Component.empty();
            }
        } else if (entry.state() == ForeignCalendar.State.SCHEDULED) {
            long days = day - today;
            if (days < 0) {
                // An appointment may stay active within its visit window after its original date.
                appointment = line("calendar.planned_date", date(epoch, day));
                status = line("calendar.status.expected_late");
            } else remaining = days == 0 ? line("calendar.arrives_today")
                    : line(days == 1 ? "calendar.days_one" : "calendar.days", days);
        } else if (entry.state() == ForeignCalendar.State.ARRIVED || entry.state() == ForeignCalendar.State.EXPIRED
                || entry.state() == ForeignCalendar.State.OVERDUE || entry.state() == ForeignCalendar.State.LANDING_FAILED) {
            appointment = line("calendar.planned_date", date(epoch, day));
        } else if (entry.state() == ForeignCalendar.State.NO_ROUTE || entry.state() == ForeignCalendar.State.SIMULATING
                || entry.state() == ForeignCalendar.State.NO_PLAZA) {
            appointment = Component.empty();
        }
        return new Component[]{routine, appointment, remaining, status};
    }

    private static List<ForeignIntelligence.PersonView> knownViews(ForeignVisitsData data, Town host, UUID town) {
        List<ForeignIntelligence.PersonView> rows = new ArrayList<>();
        for (var row : ForeignIntelligence.views(data, host.id())) {
            boolean associated = town.equals(row.origin()) || town.equals(row.home())
                    || (row.leader() && town.equals(row.affiliation()));
            if (associated) rows.add(row);
        }
        rows.sort(Comparator.comparing(ForeignIntelligence.PersonView::id));
        return rows;
    }

    private static boolean visibleFact(ForeignVisitsData data, Town host, UUID town, ForeignHistory.Fact fact) {
        if (fact.person() != null && !ForeignIntelligence.knows(data, host.id(), fact.person())) return false;
        // A different player town's transaction is private even if its partner is known.
        // Redacting the other town name alone would still reveal occurrence, date and page count.
        if (privateTown(data, host, fact.from()) || privateTown(data, host, fact.to())) return false;
        return visibleParty(data, host, fact.from()) || visibleParty(data, host, fact.to());
    }

    private static boolean privateTown(ForeignVisitsData data, Town host, UUID id) {
        return id != null && !id.equals(host.id()) && !data.factions.containsKey(id);
    }

    private static boolean visibleParty(ForeignVisitsData data, Town host, UUID id) {
        return id == null || id.equals(host.id())
                || data.factions.containsKey(id) && ForeignWorld.known(data, host, id);
    }

    private static Component townComponent(ForeignVisitsData data, Town host, HistoryNames names, UUID id) {
        if (id == null) return line("unspecified");
        if (!visibleParty(data, host, id)) return line("hidden_party");
        if (id.equals(host.id())) return Component.literal(host.name());
        return Component.literal(names.town(id, data.world.name(data, id, "")));
    }

    private static Component party(ForeignVisitsData data, Town host, HistoryNames names,
                                   ForeignWorld world, UUID id, String fallback) {
        if (id == null) return Component.empty();
        if (!visibleParty(data, host, id)) return line("hidden_party");
        return Component.literal(names.town(id, world.name(data, id, fallback == null ? "" : fallback)));
    }

    private static Component person(ForeignVisitsData data, Town host, HistoryNames names,
                                    ForeignHistory.Fact fact) {
        UUID id = fact.person();
        String fallback = fact.personName() == null ? "" : fact.personName();
        if (id != null && !ForeignIntelligence.knows(data, host.id(), id)) return line("hidden_person");
        String name = names.person(id, fallback);
        return name.isBlank() ? line("unnamed") : Component.literal(name);
    }

    /** 规模称谓随当前人口即时更新；历史署名不随升降档改写。 */
    static Component scale(int population) {
        return Component.translatable("diplomacy.bmfstown.scale." + ForeignPopulation.band(Math.max(0, population)));
    }

    private static Component date(long epoch, long day) {
        return TownCalendar.formatDate(TownCalendar.dateOf(epoch, day));
    }

    private static Component season(int season) {
        return line("season." + Math.floorMod(season, 4));
    }

    private static String stateKey(ForeignCalendar.State state) {
        return switch (state) {
            case NO_ROUTE -> "no_route";
            case SIMULATING -> "simulating";
            case NO_PLAZA -> "no_plaza";
            case SCHEDULED -> "scheduled";
            case VISITING -> "visiting";
            case LANDING_FAILED -> "landing_failed";
            case OVERDUE -> "overdue";
            case ARRIVED -> "arrived";
            case EXPIRED -> "expired";
        };
    }

    private static long now(ServerLevel level) {
        ServerLevel overworld = level.getServer().overworld();
        return overworld != null ? overworld.getDayTime() : level.getDayTime();
    }

    /** Report only what was observed, never an extrapolated percentage of the surrounding land. */
    static Component landscape(List<String> known, List<String> samples) {
        var counts = new java.util.LinkedHashMap<String, Integer>();
        for (String id : samples) counts.merge(id, 1, Integer::sum);
        java.util.function.Function<String, Component> biome = id -> {
            var key = ResourceLocation.tryParse(id);
            return key == null ? line("unspecified") : Component.translatable(key.toLanguageKey("biome"));
        };
        if (counts.isEmpty()) return line("biomes", join(known.stream().map(biome).toList()));
        if (counts.size() == 1) return line("survey.one", biome.apply(counts.keySet().iterator().next()));
        var ordered = counts.entrySet().stream().sorted(java.util.Map.Entry.<String, Integer>comparingByValue().reversed()
                .thenComparing(java.util.Map.Entry::getKey)).toList();
        if (ordered.get(0).getValue() > ordered.get(1).getValue())
            return line("survey.common", biome.apply(ordered.get(0).getKey()),
                    join(ordered.stream().skip(1).map(e -> biome.apply(e.getKey())).toList()));
        return line("biomes", join(ordered.stream().map(e -> biome.apply(e.getKey())).toList()));
    }

    private static Component product(String value) {
        ResourceLocation id = ResourceLocation.tryParse(value);
        if (id == null) return line("unspecified");
        if (BuiltInRegistries.ENTITY_TYPE.containsKey(id)) {
            return Component.translatable(id.toLanguageKey("entity"));
        }
        return BuiltInRegistries.ITEM.get(id).getDescription();
    }

    private static Component join(List<? extends Component> values) {
        var out = Component.empty();
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) out.append(line("separator"));
            out.append(values.get(i));
        }
        return out;
    }

    private static Component line(String name, Object... values) {
        return Component.translatable("diplomacy.bmfstown." + name, values);
    }
}
