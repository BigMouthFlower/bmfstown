package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity;

import java.lang.ref.WeakReference;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 只回答“此人在哪个仍可确认的工作区、哪架书前完成过阅读”。不推断建筑、喜好或奖励。 */
final class ReadingPlaces {
    private ReadingPlaces() {}

    private static final String VISITS = "bmfstown:completed_readings_v1";
    private static final String STAMP = "bmfstown:reading_shelf_v1";
    private static final int DAYS = 14;
    private static final int LIMIT = 24;

    /** 同一次活动的来源凭据。不能用归还架、现在最近的架、另一个同坐标的架补齐。 */
    record Source(UUID reader, UUID town, String dimension, TownZone zone, BlockPos pos,
                  WeakReference<ChiseledBookShelfBlockEntity> shelf) {}

    record Candidate(BlockPos pos, long progress) {}

    private static TownZone unique(List<TownZone> zones, BlockPos pos) {
        TownZone result = null;
        for (TownZone zone : zones) {
            if (!zone.contains(pos)) continue;
            if (result != null) return null;
            result = zone;
        }
        return result;
    }

    static Source source(Resident r, ServerLevel level, BlockPos pos) {
        UUID townId = r.getIdentity().townId();
        if (townId == null || r.getIdentity().isForeignVisitor() || r.level() != level || !level.hasChunkAt(pos)
                || !(level.getBlockEntity(pos) instanceof ChiseledBookShelfBlockEntity shelf)) return null;
        var town = TownSaveData.get(level).findTown(townId.toString());
        if (town == null || !town.dimension().equals(level.dimension().location().toString())) return null;
        var zone = unique(town.zones(TownWandMode.WORK), pos);
        return zone == null ? null : new Source(r.getUUID(), townId, town.dimension(), zone,
                pos.immutable(), new WeakReference<>(shelf));
    }

    static boolean atSource(Source original, Resident r, ServerLevel level) {
        if (original == null || !r.isAlive() || !r.blockPosition().closerThan(original.pos, 2.5D)) return false;
        Source now = source(r, level, original.pos);
        if (now == null || original.shelf.get() != now.shelf.get() || !original.zone.equals(now.zone)
                || !original.town.equals(now.town) || !original.dimension.equals(now.dimension)
                || !original.reader.equals(now.reader)) return false;
        var town = TownSaveData.get(level).findTown(now.town.toString());
        return now.zone.equals(unique(town.zones(TownWandMode.WORK), r.blockPosition()));
    }

    private static ListTag visits(Resident r) {
        var data = r.getPersistentData();
        if (!data.contains(VISITS)) return new ListTag();
        if (!(data.get(VISITS) instanceof ListTag list)
                || list.size() > LIMIT || !list.isEmpty() && list.getElementType() != Tag.TAG_COMPOUND) return null;
        return list;
    }

    /** 原领域已成功；本处仅储存可丢弃的短期索引。技能书只证明在这里学成，不代表全程在这里读。 */
    @Occurrence("reading.place_completed")
    static void completed(Resident r, ServerLevel level, Source source, String book) {
        if (book == null || book.isBlank() || !atSource(source, r, level)) return;
        var list = visits(r);
        var shelf = source.shelf.get();
        if (list == null || shelf == null || shelf.isRemoved()) return;
        var data = shelf.getPersistentData();
        if (!data.contains(STAMP)) {
            data.putUUID(STAMP, UUID.randomUUID());
            shelf.setChanged();
        }
        if (!data.hasUUID(STAMP)) return;
        long day = TownCalendar.absoluteDay(level);
        CompoundTag entry = new CompoundTag();
        entry.putUUID("Reader", source.reader);
        entry.putUUID("Town", source.town);
        entry.putString("Dimension", source.dimension);
        entry.putUUID("Zone", source.zone.id());
        entry.putLong("Min", source.zone.min().asLong());
        entry.putLong("Max", source.zone.max().asLong());
        if (source.zone.parentBlock() != null) entry.putUUID("Parent", source.zone.parentBlock());
        entry.putLong("Shelf", source.pos.asLong());
        entry.putUUID("Stamp", data.getUUID(STAMP));
        entry.putString("Book", book);
        entry.putLong("Day", day);
        // 用同一居民的真实书键去重，和知识/技能进度分开。绝不从已学状态补记。
        for (int i = list.size() - 1; i >= 0; --i) {
            var row = list.getCompound(i);
            if (book.equals(row.getString("Book")) || row.getLong("Day") < day - DAYS) list.remove(i);
        }
        if (list.size() == LIMIT) list.remove(0);
        list.add(entry);
        r.getPersistentData().put(VISITS, list);
    }

    /** 无先验全镇扫描。仅探测短索引内已加载的原架；不主动加载原架所在区块。 */
    static BlockPos priorShelf(Resident r, ServerLevel level, Source target, boolean forGesture) {
        if (com.bmf.bmfstown.entity.DylarMemory.active(r)) return null;
        if (target == null) return null;
        var list = visits(r);
        if (list == null || list.isEmpty()) return null;
        long day = TownCalendar.absoluteDay(level);
        for (int i = list.size() - 1; i >= 0; --i) {
            var row = list.getCompound(i);
            if (!row.hasUUID("Reader") || !target.reader.equals(row.getUUID("Reader"))
                    || !row.hasUUID("Town") || !target.town.equals(row.getUUID("Town"))
                    || !target.dimension.equals(row.getString("Dimension"))
                    || !row.hasUUID("Zone") || !target.zone.id().equals(row.getUUID("Zone"))
                    || !row.contains("Min", Tag.TAG_LONG) || target.zone.min().asLong() != row.getLong("Min")
                    || !row.contains("Max", Tag.TAG_LONG) || target.zone.max().asLong() != row.getLong("Max")
                    || (target.zone.parentBlock() == null ? row.contains("Parent")
                        : !row.hasUUID("Parent") || !target.zone.parentBlock().equals(row.getUUID("Parent")))
                    || !row.contains("Shelf", Tag.TAG_LONG) || !row.hasUUID("Stamp") || row.getString("Book").isBlank()
                    || !row.contains("Day", Tag.TAG_LONG) || row.getLong("Day") >= day || row.getLong("Day") < day - DAYS
                    || forGesture && row.contains("RecallDay") && row.getLong("RecallDay") >= day) continue;
            var old = source(r, level, BlockPos.of(row.getLong("Shelf")));
            if (old == null || !old.zone.equals(target.zone)) continue;
            var shelf = old.shelf.get();
            if (shelf == null || shelf.isRemoved()) continue;
            var data = shelf.getPersistentData();
            if (data.hasUUID(STAMP) && data.getUUID(STAMP).equals(row.getUUID("Stamp"))) return old.pos;
        }
        return null;
    }

    static void markRecall(Resident r, ServerLevel level, Source site) {
        var list = visits(r);
        if (list == null) return;
        for (int i = 0; i < list.size(); ++i) {
            var row = list.getCompound(i);
            if (row.hasUUID("Zone") && site.zone.id().equals(row.getUUID("Zone"))) {
                row.putLong("RecallDay", TownCalendar.absoluteDay(level));
            }
        }
    }

    /** 原选择器已经完成书类优先、每架选书、求最小距离；只在同档最小距离集合内抽样。 */
    static BlockPos choose(Resident r, ServerLevel level, List<Candidate> nearest) {
        var first = nearest.getFirst();
        if (nearest.size() == 1) return first.pos;
        Map<UUID, Source> places = new LinkedHashMap<>();
        for (var candidate : nearest) {
            if (candidate.progress != first.progress) continue;
            var s = source(r, level, candidate.pos);
            if (s == null) return first.pos; // 候选归属有歧义，保留原来的遍历首项。
            places.putIfAbsent(s.zone.id(), s);
        }
        if (places.size() < 2) return first.pos;
        Map<BlockPos, Integer> weights = new LinkedHashMap<>();
        int total = 0;
        for (var site : places.values()) {
            int weight = priorShelf(r, level, site, false) == null ? 10 : 11;
            weights.put(site.pos, weight);
            total += weight;
        }
        if (total == 10 * places.size() || total == 11 * places.size()) return first.pos;
        return draw(weights, r.getRandom().nextInt(total));
    }

    static BlockPos draw(Map<BlockPos, Integer> weights, int ticket) {
        for (var entry : weights.entrySet()) {
            ticket -= entry.getValue();
            if (ticket < 0) return entry.getKey();
        }
        throw new IllegalArgumentException("Invalid reading-place ticket");
    }
}
