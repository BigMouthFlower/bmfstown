package com.bmf.bmfstown.town;

import net.minecraft.nbt.CompoundTag;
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
                String fromName, String toName, String personName) {}
    private record VisitStep(UUID visit, String kind) {}
    private final List<Fact> facts = new ArrayList<>();
    private final Map<UUID, List<Fact>> index = new HashMap<>();
    private final Set<VisitStep> steps = new HashSet<>();

    boolean add(Fact fact) {
        if (fact.visit != null && !steps.add(new VisitStep(fact.visit, fact.kind))) return false;
        facts.add(fact);
        index.computeIfAbsent(fact.from, key -> new ArrayList<>()).add(fact);
        if (fact.to != null && !fact.to.equals(fact.from)) {
            index.computeIfAbsent(fact.to, key -> new ArrayList<>()).add(fact);
        }
        return true;
    }

    List<Fact> forTown(UUID town) {
        return java.util.Collections.unmodifiableList(index.getOrDefault(town, List.of()));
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
                        row.getString("SourceName"), row.getString("TargetName"), row.getString("PersonName")));
            }
        }
    }

    static UUID uuid(CompoundTag row, String key) {
        return row.hasUUID(key) ? row.getUUID(key) : null;
    }
}
