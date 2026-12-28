package com.bmf.bmfstown.town;

import com.bmf.bmfstown.calendar.TownCalendar;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** 商路年历：每年一访的稳定窗口计算与只读投影。 */
public final class ForeignCalendar {
    public static final long DAY = 24_000L;
    public static final int DAYS_PER_SEASON = 24;
    public static final int SEASONS_PER_YEAR = 4;
    public static final int DAYS_PER_YEAR = TownCalendar.DAYS_PER_YEAR;
    public static final int WINDOW_DAYS = 1;

    private ForeignCalendar() {}

    /** 只读日历状态；未知势力不会出现在投影中，也不返回内部失败原因。 */
    public enum State {
        NO_ROUTE,
        SIMULATING,
        NO_PLAZA,
        SCHEDULED,
        VISITING,
        LANDING_FAILED,
        OVERDUE,
        ARRIVED,
        EXPIRED
    }

    /** 年度唯一键：接待镇 + 出访镇 + 纪年。窗口与日期不是主键。 */
    public record Key(UUID hostId, UUID sourceId, int year) {
        public Key {
            if (hostId == null || sourceId == null) throw new IllegalArgumentException("route ids required");
        }
    }

    public record Window(int year, int season, int dayOfSeason, long startDay, long endDay) {
        public long startTick() {
            return startDay * DAY;
        }

        public long endTick() {
            return endDay * DAY;
        }

        public boolean contains(long absoluteDay) {
            return absoluteDay >= startDay && absoluteDay < endDay;
        }
    }

    /** 一次年度预约。legacy=true 仅用于沿用旧相对时钟的真实旧预约（迁移时保留原 due）；新预约按年历窗口排期。 */
    public record Appointment(Key key, int season, int dayOfSeason, long startDay, long endDay,
                              long due, State state, boolean legacy) {
        public Window window() {
            return new Window(key.year(), season, dayOfSeason, startDay, endDay);
        }

        public boolean pending() {
            return state == State.SCHEDULED || state == State.VISITING
                    || state == State.LANDING_FAILED || state == State.OVERDUE;
        }
    }

    /** 给外交手册读取的单条公开窗口；不携带隐藏势力或内部失败细节。 */
    public record Entry(UUID hostId, UUID sourceId, int year, int season, int dayOfSeason,
                        long startDay, long endDay, long due, State state) {
        public Window window() {
            return new Window(year, season, dayOfSeason, startDay, endDay);
        }

        public UUID host() {
            return hostId;
        }

        public UUID source() {
            return sourceId;
        }

        public State status() {
            return state;
        }
    }

    /** 不可变只读视图。 */
    public record CalendarView(long nowDay, int year, State state, List<Entry> entries) {
        public CalendarView {
            entries = List.copyOf(entries);
        }

        public State status() {
            return state;
        }

        public List<Entry> routes() {
            return entries;
        }

        public boolean readOnly() {
            return true;
        }

        public State reason() {
            return state;
        }

        public boolean isEmpty() {
            return entries.isEmpty();
        }
    }

    public static long alignedEpoch(long epochDay) {
        return epochDay - Math.floorMod(epochDay, TownCalendar.DAYS_PER_MONTH);
    }

    public static int yearOf(long epochDay, long absoluteDay) {
        return (int) Math.floorDiv(absoluteDay - alignedEpoch(epochDay), DAYS_PER_YEAR) + 1;
    }

    public static int calendarYear(long epochDay, long absoluteDay) {
        return yearOf(epochDay, absoluteDay);
    }

    public static int year(long epochDay, long absoluteDay) {
        return yearOf(epochDay, absoluteDay);
    }

    public static int dayOfYear(long epochDay, long absoluteDay) {
        return (int) Math.floorMod(absoluteDay - alignedEpoch(epochDay), DAYS_PER_YEAR);
    }

    public static int seasonOfDay(long epochDay, long absoluteDay) {
        return dayOfYear(epochDay, absoluteDay) / DAYS_PER_SEASON;
    }

    /** 各外镇惯常季节只由源（出访镇）UUID 稳定决定。 */
    public static int seasonFor(UUID sourceId) {
        return (int) Math.floorMod(mix(sourceId), SEASONS_PER_YEAR);
    }

    public static int seasonOf(UUID sourceId) {
        return seasonFor(sourceId);
    }

    public static int season(UUID sourceId) {
        return seasonFor(sourceId);
    }

    /** 各接待镇在同一季节内的错开日，只由接待镇 UUID 稳定决定。 */
    public static int staggerDay(UUID hostId) {
        return (int) Math.floorMod(mix(hostId) >>> 7, DAYS_PER_SEASON);
    }

    public static int dayOfSeason(UUID hostId) {
        return staggerDay(hostId);
    }

    public static int hostDay(UUID hostId) {
        return staggerDay(hostId);
    }

    public static Window window(long epochDay, UUID sourceId, UUID hostId, int year) {
        int season = seasonFor(sourceId);
        int dayOfSeason = staggerDay(hostId);
        long yearStart = alignedEpoch(epochDay) + (long) (year - 1) * DAYS_PER_YEAR;
        long startDay = yearStart + (long) season * DAYS_PER_SEASON + dayOfSeason;
        return new Window(year, season, dayOfSeason, startDay, startDay + WINDOW_DAYS);
    }

    public static Window window(ServerLevel level, UUID sourceId, UUID hostId, int year) {
        return window(TownCalendar.get(level).epochDay(level), sourceId, hostId, year);
    }

    public static CalendarView view(ServerLevel level, Town host) {
        ForeignVisitsData data = ForeignVisitsData.get(level);
        ServerLevel overworld = level.getServer().overworld();
        long now = overworld != null ? overworld.getDayTime() : level.getDayTime();
        return view(data, level, host, now);
    }

    public static CalendarView view(ForeignVisitsData data, ServerLevel level, Town host) {
        ServerLevel overworld = level.getServer().overworld();
        long now = overworld != null ? overworld.getDayTime() : level.getDayTime();
        return view(data, level, host, now);
    }

    public static CalendarView view(ForeignVisitsData data, ServerLevel level, Town host, long now) {
        long epoch = TownCalendar.get(level).epochDay(level);
        boolean stored = false;
        try {
            stored = data == ForeignVisitsData.get(level);
        } catch (RuntimeException ignored) {
            // Test fixtures may not have a level-backed SavedData; they still expose local factions.
        }
        return view(data, host, epoch, now, stored);
    }

    public static CalendarView view(ForeignVisitsData data, Town host, long epoch, long now) {
        return view(data, host, epoch, now, false);
    }

    private static CalendarView view(ForeignVisitsData data, Town host, long epoch, long now, boolean stored) {
        long nowDay = Math.floorDiv(now, DAY);
        int currentYear = yearOf(epoch, nowDay);
        if (simulating(data, host)) {
            return new CalendarView(nowDay, currentYear, State.SIMULATING, List.of());
        }
        if (host == null || host.zones(TownWandMode.PLAZA).isEmpty()) {
            return new CalendarView(nowDay, currentYear, State.NO_PLAZA, List.of());
        }
        List<Entry> entries = new ArrayList<>();
        for (var faction : data.factions.values()) {
            UUID source = faction.id();
            if (ForeignWorld.hasProfile(data, source)) {
                if (!ForeignWorld.known(data, host, source)) continue;
                if (!ForeignWorld.eligible(data, host, source) && !ForeignWorld.exileAvailable(data, host, source)) continue;
                if (!ForeignWorld.extinct(data, source) && ForeignWorld.tradePopulation(data, source) <= 1) continue;
            } else if (stored) {
                // Real saves without a world profile are not scheduled; do not invent a public reason.
                continue;
            }
            ForeignVisitsData.Route route = new ForeignVisitsData.Route(source, host.id());
            Appointment ap = data.pendingAppointment(route);
            boolean visiting = data.visits.values().stream()
                    .anyMatch(v -> v.route().equals(route) && !data.namedTravelers.containsKey(v.id()) && now < v.endsAt());
            int year, season, dayOfSeason;
            long startDay, endDay, due;
            State state;
            if (ap != null) {
                year = ap.key().year();
                season = ap.season();
                dayOfSeason = ap.dayOfSeason();
                startDay = ap.startDay();
                endDay = ap.endDay();
                due = ap.due();
                state = ap.state();
                if (state != State.LANDING_FAILED) {
                    long dueDay = Math.floorDiv(ap.due(), DAY);
                    long overdueEnd = ap.legacy() ? dueDay + 1 : ap.endDay();
                    if (visiting) state = State.VISITING;
                    else if (nowDay >= overdueEnd) state = State.OVERDUE;
                    else if (state == State.OVERDUE || state == State.VISITING) state = State.SCHEDULED;
                }
            } else {
                Long projected = data.nextVisit.get(route);
                if (projected != null) {
                    long dueDay = Math.floorDiv(projected, DAY);
                    year = yearOf(epoch, dueDay);
                    season = seasonOfDay(epoch, dueDay);
                    dayOfSeason = dayOfYear(epoch, dueDay) % DAYS_PER_SEASON;
                    startDay = dueDay;
                    endDay = dueDay + 1;
                    due = projected;
                    state = visiting ? State.VISITING : nowDay >= endDay ? State.OVERDUE : State.SCHEDULED;
                } else {
                    Appointment terminal = null;
                    for (var item : data.calendar.values()) {
                        if (!item.key().hostId().equals(host.id()) || !item.key().sourceId().equals(source)) continue;
                        if (item.state() != State.ARRIVED && item.state() != State.EXPIRED) continue;
                        if (terminal == null || item.key().year() > terminal.key().year()) terminal = item;
                    }
                    if (terminal != null && terminal.state() == State.EXPIRED) {
                        // 跨年逾期取消后至少暴露真实结果，不用一个新预约静默盖掉旧逾期。
                        year = terminal.key().year();
                        season = terminal.season();
                        dayOfSeason = terminal.dayOfSeason();
                        startDay = terminal.startDay();
                        endDay = terminal.endDay();
                        due = terminal.due();
                        state = State.EXPIRED;
                    } else {
                        int lastCompleted = data.completedYear(new ForeignVisitsData.Route(source, host.id()));
                        int cursor = Math.max(currentYear,
                                lastCompleted == Integer.MIN_VALUE ? currentYear : lastCompleted + 1);
                        Window w = window(epoch, source, host.id(), cursor);
                        while (w.startDay() < nowDay || done(data, host.id(), source, w.year())) {
                            w = window(epoch, source, host.id(), ++cursor);
                        }
                        year = w.year();
                        season = w.season();
                        dayOfSeason = w.dayOfSeason();
                        startDay = w.startDay();
                        endDay = w.endDay();
                        due = w.startTick();
                        state = visiting ? State.VISITING : State.SCHEDULED;
                    }
                }
            }
            entries.add(new Entry(host.id(), source, year, season, dayOfSeason, startDay, endDay, due, state));
        }
        entries.sort(Comparator.comparingLong(Entry::startDay).thenComparing(Entry::sourceId));
        State overall;
        if (entries.isEmpty()) overall = State.NO_ROUTE;
        else if (entries.stream().anyMatch(entry -> entry.state() == State.LANDING_FAILED)) overall = State.LANDING_FAILED;
        else if (entries.stream().anyMatch(entry -> entry.state() == State.OVERDUE)) overall = State.OVERDUE;
        else if (entries.stream().anyMatch(entry -> entry.state() == State.EXPIRED)) overall = State.EXPIRED;
        else if (entries.stream().anyMatch(entry -> entry.state() == State.VISITING)) overall = State.VISITING;
        else overall = State.SCHEDULED;
        return new CalendarView(nowDay, currentYear, overall, entries);
    }

    static boolean simulating(ForeignVisitsData data, Town host) {
        return host != null && (data.world.chronicle.pendingFor(host)
                || !data.world.chronicle.pending() && data.world.chronicle.years > 0 && data.world.places.isEmpty());
    }

    static boolean done(ForeignVisitsData data, UUID host, UUID source, int year) {
        if (data.completed(new ForeignVisitsData.Route(source, host), year)) return true;
        Appointment ap = data.calendar.get(new Key(host, source, year));
        return ap != null && (ap.state() == State.ARRIVED || ap.state() == State.EXPIRED);
    }

    private static long mix(UUID id) {
        if (id == null) return 0L;
        long z = id.getMostSignificantBits() ^ Long.rotateLeft(id.getLeastSignificantBits(), 31);
        z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L;
        z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL;
        return z ^ (z >>> 31);
    }
}
