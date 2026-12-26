package com.bmf.bmfstown.town;

import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.chronicle.HistoryNames;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** 手册的只读服务端投影：不传虚拟坐标、不传 NBT；历史按所选外镇单次索引读取。 */
public final class ForeignDiplomacy {
    private ForeignDiplomacy() {}
    private static final int PAGE = 24;
    public record Neighbor(UUID id, String name, int blocks) {}
    public record Page(int totalPages, List<Component> lines) {}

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

    private static Component disposition(int score) {
        return line(score <= -50 ? "hostile" : score > 0 ? "friendly" : "neutral");
    }

    private static Component direction(Town host, ForeignGeography geo) {
        double angle = Math.atan2(geo.z() - ForeignGeography.centerZ(host), geo.x() - ForeignGeography.centerX(host));
        return line("direction." + Math.floorMod((int)Math.round(angle * 4 / Math.PI), 8));
    }

    public static Overview overview(ServerLevel level, Town host, boolean extended, UUID id) {
        return overview(ForeignVisitsData.get(level), host, extended, id);
    }

    static Overview overview(ForeignVisitsData data, Town host, boolean extended, UUID id) {
        var p = data.world.places.get(id);
        if (p == null || !data.factions.containsKey(id) || !p.geo.visible(host, extended) || !ForeignWorld.known(data, host, id)) {
            return new Overview(Component.empty(), Component.empty());
        }
        int score = ForeignWorld.relation(data, host.id(), id);
        Component standing = disposition(score).copy().append(" " + (score > 0 ? "+" : "") + score);
        var status = p.fallen ? line("fallen")
                : Component.empty().append(scale(p.population)).append(" · ").append(line("population", p.population));
        var geo = direction(host, p.geo).copy().append(" · ").append(status);
        return new Overview(standing, geo);
    }

    public static Page detail(ServerLevel level, Town host, boolean extended, UUID faction, int page) {
        return detail(ForeignVisitsData.get(level), level, host, extended, faction, page);
    }

    static Page detail(ForeignVisitsData data, ServerLevel level, Town host, boolean extended, UUID id, int page) {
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
        int score = ForeignWorld.relation(data, host.id(), p.id);
        summary.add(line("standing", host.name(), score, disposition(score)));
        if (!geo.biomes().isEmpty()) {
            summary.add(line("biomes", join(geo.biomes().stream().map(s -> Component.translatable(
                    ResourceLocation.parse(s).toLanguageKey("biome"))).toList())));
        }
        var goods = ForeignWorld.products(data, p.id);
        if (!goods.isEmpty()) summary.add(line("products", join(goods.stream().map(ForeignDiplomacy::product).toList())));
        summary.add(line("people"));
        String fallback = data.archivedName(f.personId(), level.registryAccess());
        String latest = names.person(f.personId(), fallback == null ? p.leaderName : fallback);
        Component leader = latest.isBlank() ? line("unnamed") : Component.literal(latest);
        String state = f.deceased() ? "dead" : p.settled ? "settled" : data.personIsAway(p.id)
                ? "travelling" : p.fallen ? "exile" : "home";
        summary.add(line("leader", leader, line("status." + state)));
        for (var person : w.residents(p.id)) {
            summary.add(line("resident", names.person(person.id, person.name),
                    visibleParty(data, host, person.origin) ? w.name(data, person.origin, "") : line("unspecified")));
        }
        for (var e : w.relations.entrySet()) {
            var pair = e.getKey();
            UUID peer = pair.a().equals(id) ? pair.b() : pair.b().equals(id) ? pair.a() : null;
            if (peer != null && data.factions.containsKey(peer) && ForeignWorld.known(data, host, peer)) {
                summary.add(line("ties", data.factions.get(peer).name(), e.getValue()));
            }
        }
        // 保留已知镇的公开结果；未知参与方只显示通用称谓，绝不泄露名字或人物。
        var facts = w.history.forTown(id).stream()
                .sorted(Comparator.comparingLong(ForeignHistory.Fact::day)).toList();
        summary.add(line("history", facts.size()));
        // 日期单独一行；保持一则史实的两行在同一分片内。大量历史也只格式化本页。
        if ((summary.size() & 1) != 0) summary.add(summary.size() - 1, Component.empty());
        int pages = Math.ceilDiv(summary.size() + facts.size() * 2, PAGE);
        if (page < 0 || page >= pages) return new Page(pages, List.of());
        int start = page * PAGE;
        List<Component> out = new ArrayList<>();
        if (start < summary.size()) out.addAll(summary.subList(start, Math.min(summary.size(), start + PAGE)));
        int offset = Math.max(0, start - summary.size()) / 2;
        for (int i = facts.size() - 1 - offset; i >= 0 && out.size() < PAGE; i--) {
            var fact = facts.get(i);
            out.add(date(epoch, fact.day()));
            Component a = party(data, host, names, w, fact.from(), fact.fromName());
            Component b = party(data, host, names, w, fact.to(), fact.toName());
            Component actor = person(data, host, names, fact);
            String kind = fact.kind().equals("death") && fact.to() == null ? "died" : fact.kind();
            out.add(line("event." + kind, a, b, actor, fact.value()));
        }
        return new Page(pages, List.copyOf(out));
    }

    private static boolean visibleParty(ForeignVisitsData data, Town host, UUID id) {
        return id == null || id.equals(host.id())
                || data.factions.containsKey(id) && ForeignWorld.known(data, host, id);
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
        if (id != null && !personVisible(data, host, id)) return line("hidden_person");
        String name = names.person(id, fallback);
        return name.isBlank() ? line("unnamed") : Component.literal(name);
    }

    /** 有已知镇籍属或可查公开档案的人物才显示姓名；未知势力出身者一律隐去。 */
    private static boolean personVisible(ForeignVisitsData data, Town host, UUID person) {
        for (var faction : data.factions.values()) {
            if (faction.personId().equals(person) && visibleParty(data, host, faction.id())) return true;
        }
        var archived = data.world.people.get(person);
        if (archived != null) {
            if (archived.home != null && visibleParty(data, host, archived.home)) return true;
            if (archived.origin != null && visibleParty(data, host, archived.origin)) return true;
        }
        return false;
    }

    /** 规模称谓随当前人口即时更新；历史署名不随升降档改写。 */
    static Component scale(int population) {
        return Component.translatable("diplomacy.bmfstown.scale." + ForeignPopulation.band(Math.max(0, population)));
    }

    private static Component date(long epoch, long day) {
        return TownCalendar.formatDate(TownCalendar.dateOf(epoch, day));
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
