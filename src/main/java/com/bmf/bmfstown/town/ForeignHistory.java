package com.bmf.bmfstown.town;

import net.minecraft.network.chat.Component;
import net.minecraft.nbt.CompoundTag;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.Locale;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 每件史实一条，索引为只在内存中存在的引用；回拨不伪改已发生事件的日期。 */
final class ForeignHistory {
    record Fact(String kind, long day, UUID from, UUID to, UUID person, UUID visit, int value,
                String fromName, String toName, String personName, ForeignEconomy.Good good,
                Integer beforeValue, boolean sinceFounding) {
        Fact(String kind, long day, UUID from, UUID to, UUID person, UUID visit, int value,
             String fromName, String toName, String personName) {
            this(kind, day, from, to, person, visit, value, fromName, toName, personName, null, null, false);
        }
    }

    // A reader's row, never an occurrence or a second durable receipt. Delivery uses from=recipient, to=sender.
    record Entry(Fact fact, Map<ForeignEconomy.Good, Long> goods, long unclassified) {}
    private record RouteDay(long day, UUID recipient, UUID sender) {}
    private static final class Parcels {
        final Fact first;
        final EnumMap<ForeignEconomy.Good, Long> goods = new EnumMap<>(ForeignEconomy.Good.class);
        long unclassified;
        Parcels(Fact first) { this.first = first; }
        void add(Fact f) {
            if (f.good == null) unclassified += f.value;
            else goods.merge(f.good, (long) f.value, Long::sum);
        }
    }

    /** Call only after applying the requesting town's visibility and identity filters. */
    static List<Entry> readable(List<Fact> visible) {
        List<Entry> rows = new ArrayList<>();
        Map<RouteDay, Parcels> deliveries = new java.util.LinkedHashMap<>();
        for (Fact f : visible) {
            if ("delivery".equals(f.kind) && f.to != null && f.from != null && f.visit == null && f.person == null && f.value > 0) {
                deliveries.computeIfAbsent(new RouteDay(f.day, f.from, f.to), x -> new Parcels(f)).add(f);
            } else {
                rows.add(new Entry(f, Map.of(), 0));
            }
        }
        // Keep the score in the archive, but don't print one extra "+1" line per parcel if relations stayed in the same band.
        rows.removeIf(r -> "relation_trade".equals(r.fact.kind)
                && deliveries.containsKey(new RouteDay(r.fact.day, r.fact.from, r.fact.to)));
        deliveries.values().forEach(p -> rows.add(new Entry(p.first, Map.copyOf(p.goods), p.unclassified)));
        rows.sort(Comparator.comparingLong((Entry r) -> r.fact.day).reversed()
                .thenComparing(r -> !major(r.fact)));
        return rows;
    }

    private static Component msg(String key, Object... args) {
        return Component.translatable("diplomacy.bmfstown." + key, args);
    }

    private static Component goodsPart(ForeignEconomy.Good good, long n) {
        Component label = good == null ? msg("event.goods_unspecified")
                : msg("event.resource." + good.name().toLowerCase(Locale.ROOT));
        return msg(n == 1 ? "event.cargo_one" : "event.cargo_many", label, n);
    }

    static Component describe(Entry entry, Component a, Component b, Component actor) {
        Fact f = entry.fact;
        if ("delivery".equals(f.kind)) {
            List<Component> parts = new ArrayList<>();
            for (ForeignEconomy.Good good : ForeignEconomy.Good.values()) {
                Long n = entry.goods.get(good);
                if (n != null) parts.add(goodsPart(good, n));
            }
            if (entry.unclassified > 0) parts.add(goodsPart(null, entry.unclassified));
            Component cargo = null;
            for (int i = 0; i < parts.size(); i++) {
                cargo = i == 0 ? parts.getFirst() : msg(i + 1 == parts.size()
                        ? (i == 1 ? "event.cargo_pair" : "event.cargo_final") : "event.cargo_join", cargo, parts.get(i));
            }
            if (cargo == null && f.value > 0) cargo = goodsPart(f.good, f.value);
            return cargo == null ? msg("event.delivery_unspecified", a, b) : msg("event.delivery", a, b, cargo);
        }
        String key = f.kind;
        if ("early".equals(key) || "population".equals(key)) {
            if (f.beforeValue != null) {
                int before = f.beforeValue;
                long after = (long) before + f.value;
                if (before >= 0 && after >= 0 && after <= Integer.MAX_VALUE) {
                    Component change = msg(f.sinceFounding ? "event.population_since_founding" : "event.population_counts", a, before, after);
                    if (before > 0 && after > 0 && ForeignPopulation.band(before) != ForeignPopulation.band((int) after)) {
                        change = msg("event.population_tier", change, ForeignDiplomacy.scale(before), ForeignDiplomacy.scale((int) after));
                    }
                    return change;
                }
            }
            if (f.value == 0) return msg("event.population_steady", a);
            return msg(f.value > 0 ? "event.population_grew" : "event.population_fell", a, Math.abs((long) f.value));
        }
        if ("relation".equals(key) || "relation_trade".equals(key)) return msg("event.relation", a, b, ForeignDiplomacy.disposition(f.value), f.value);
        if ("loss".equals(key) && f.value == 1) key = "loss_one";
        if ("arrival".equals(key) && f.person == null) key = "arrival_party";
        if ("death".equals(key) && f.to == null) key = "died";
        if ("return".equals(key) && f.to != null) key = "departed";
        if ("visit_completed_delivered".equals(key) || "visit_completed_rejected".equals(key) || "visit_completed".equals(key))
            return msg("event.visit_completed", a, b); // Do not send hidden formatting arguments with the foreign balance.
        if ("goods_lost_in_transit".equals(key) || "goods_diverted".equals(key) || "cargo_lost".equals(key))
            return msg("event." + key, a, b, goodsPart(f.good, f.value));
        if ("conflict".equals(key) && f.good != null && f.value > 0)
            return msg("event.raid_cargo", a, b, goodsPart(f.good, f.value));
        return msg("event." + key, a, b, actor, f.value);
    }
    private record VisitStep(UUID visit, String kind) {}
    private final Set<UUID> terminalExiles = new HashSet<>();
    private final Map<UUID,Fact> livingExiles = new java.util.LinkedHashMap<>();
    java.util.Collection<Fact> livingExiles() { return java.util.Collections.unmodifiableCollection(livingExiles.values()); }
    private final List<Fact> facts = new ArrayList<>();
    private final Map<UUID, List<Fact>> index = new HashMap<>();
    private final Set<VisitStep> steps = new HashSet<>();

    boolean add(Fact fact) {
        if (fact.visit != null && !steps.add(new VisitStep(fact.visit, fact.kind))) return false;
        facts.add(fact);
        if(fact.person()!=null){
            switch(fact.kind()){
                case "exile", "migrant_seeking_home" -> { if(!terminalExiles.contains(fact.person()))livingExiles.put(fact.person(),fact); }
                case "death","settled","migrant_died" -> {terminalExiles.add(fact.person());livingExiles.remove(fact.person());}
                case "migration","refuge" -> livingExiles.remove(fact.person());
                default -> {}
            }
        }
        index.computeIfAbsent(fact.from, key -> new ArrayList<>()).add(fact);
        if (fact.to != null && !fact.to.equals(fact.from)) {
            index.computeIfAbsent(fact.to, key -> new ArrayList<>()).add(fact);
        }
        return true;
    }

    List<Fact> forTown(UUID town) {
        return java.util.Collections.unmodifiableList(index.getOrDefault(town, List.of()));
    }

    List<Fact> all() {
        return java.util.Collections.unmodifiableList(facts);
    }

    /** 人物当前生死/定居等状态查询；获知记录与史实索引分离，这里只在需要现查事实时使用。 */
    boolean hasFact(UUID person, String kind) {
        if (person == null || kind == null) return false;
        for (Fact fact : facts) {
            if (kind.equals(fact.kind) && person.equals(fact.person)) return true;
        }
        return false;
    }

    UUID factTown(UUID person, String kind) {
        if (person == null || kind == null) return null;
        for (int i = facts.size() - 1; i >= 0; i--) {
            Fact fact = facts.get(i);
            if (kind.equals(fact.kind) && person.equals(fact.person)) return fact.to;
        }
        return null;
    }

    /** 重大历史优先于日常人口/早期记录展示；同类内仍按实际日期排序。 */
    static boolean major(Fact fact) {
        if (fact == null) return false;
        return switch (fact.kind()) {
            case "relation" -> fact.beforeValue != null
                    && !ForeignWorld.dispositionKey(fact.beforeValue).equals(ForeignWorld.dispositionKey(fact.value));
            case "population", "early" -> fact.beforeValue != null && fact.beforeValue > 0
                    && (long) fact.beforeValue + fact.value > 0
                    && (long) fact.beforeValue + fact.value <= Integer.MAX_VALUE
                    && ForeignPopulation.band(fact.beforeValue) != ForeignPopulation.band(fact.beforeValue + fact.value);
            case "founding", "prehistory", "fall", "conflict", "loss", "death", "died", "settled", "exile", "refuge", "raid_started", "raid_won", "envoy_killed" -> true;
            default -> false;
        };
    }

    int size() { return facts.size(); }

    void save(CompoundTag root) {
        ListTag rows = new ListTag();
        for (Fact f : facts) {
            var row = new CompoundTag();
            row.putString("Kind", f.kind);
            row.putLong("Date", f.day);
            row.putUUID("From", f.from);
            if (f.to != null) row.putUUID("To", f.to);
            if (f.person != null) row.putUUID("Person", f.person);
            if (f.visit != null) row.putUUID("Visit", f.visit);
            row.putInt("Value", f.value);
            if (f.good != null) row.putString("ResourceCategory", f.good.name());
            if (f.beforeValue != null) row.putInt(isRelation(f.kind) ? "StandingBefore" : "PopulationBefore", f.beforeValue);
            if (f.sinceFounding) row.putBoolean("SinceFounding", true);
            row.putString("SourceName", f.fromName);
            row.putString("TargetName", f.toName);
            row.putString("PersonName", f.personName);
            rows.add(row);
        }
        root.put("History", rows);
    }

    void load(CompoundTag root) {
        for (Tag t : root.getList("History", Tag.TAG_COMPOUND)) {
            CompoundTag row = (CompoundTag) t;
            if (row.hasUUID("From")) {
                add(new Fact(row.getString("Kind"), row.getLong("Date"), row.getUUID("From"),
                        uuid(row, "To"), uuid(row, "Person"), uuid(row, "Visit"), row.getInt("Value"),
                        row.getString("SourceName"), row.getString("TargetName"), row.getString("PersonName"),
                        category(row.getString("ResourceCategory")),
                        priorValue(row),
                        row.getBoolean("SinceFounding")));
            }
        }
    }

    private static boolean isRelation(String kind) {
        return "relation".equals(kind) || "relation_trade".equals(kind);
    }

    private static Integer priorValue(CompoundTag row) {
        String key = isRelation(row.getString("Kind")) ? "StandingBefore" : "PopulationBefore";
        return row.contains(key, Tag.TAG_INT) ? row.getInt(key) : null;
    }

    private static ForeignEconomy.Good category(String id) {
        if (id.isEmpty()) return null;
        try { return ForeignEconomy.Good.valueOf(id); }
        catch (IllegalArgumentException ignored) { return null; } // Unknown/legacy goods stay unspecified.
    }

    static UUID uuid(CompoundTag row, String key) {
        return row.hasUUID(key) ? row.getUUID(key) : null;
    }
}
