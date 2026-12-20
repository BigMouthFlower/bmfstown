package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.chronicle.Friendships.Pair;
import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.event.Occurrence;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** 短期辨认线索，不是相识或友情。跨维度只用一张表，迁镇不刷新同对日额。 */
public final class FamiliarFaces extends SavedData {
    private static final int DAYS = 14, PER_RESIDENT = 48, MAX_PAIRS = 8192;
    private static final int KEEP = (1 << (DAYS + 1)) - 1;
    private record Trace(UUID town, long first, long last, long nodded, int mask) {
        int on(long day) {
            return day < last || day > last + DAYS ? 0 : (mask << (int) (day - last)) & KEEP;
        }
    }
    private final Map<Pair, Trace> traces = new HashMap<>();
    private final Map<UUID, Integer> counts = new HashMap<>();
    private long watermark = Long.MIN_VALUE;

    public static FamiliarFaces get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(
                new Factory<>(FamiliarFaces::new, FamiliarFaces::load), "bmfstown_familiar_faces");
    }

    private boolean insert(Pair pair, Trace trace) {
        // 宁可放弃新线索，也不挤掉仍在有效期内的去重凭据。
        if (traces.size() >= MAX_PAIRS || counts.getOrDefault(pair.low(), 0) >= PER_RESIDENT
                || counts.getOrDefault(pair.high(), 0) >= PER_RESIDENT
                || traces.putIfAbsent(pair, trace) != null) return false;
        counts.merge(pair.low(), 1, Integer::sum);
        counts.merge(pair.high(), 1, Integer::sum);
        return true;
    }

    /** 仅服务端日界前进才能清理；即使清空也保留水位，阻止回拨重结。 */
    void advance(long day) {
        if (day <= watermark) return;
        watermark = day;
        traces.entrySet().removeIf(entry -> {
            if (entry.getValue().last >= day - DAYS) return false;
            counts.computeIfPresent(entry.getKey().low(), (id, n) -> n == 1 ? null : n - 1);
            counts.computeIfPresent(entry.getKey().high(), (id, n) -> n == 1 ? null : n - 1);
            return true;
        });
        setDirty();
    }

    boolean remember(Pair pair, UUID town, long day) {
        advance(day);
        if (day != watermark) return false;
        Trace previous = traces.get(pair);
        if (previous == null) {
            if (!insert(pair, new Trace(town, day, day, Long.MIN_VALUE, 1))) return false;
        } else {
            if (day <= previous.last) return false;
            boolean sameTown = previous.town.equals(town);
            traces.put(pair, new Trace(town, sameTown ? previous.first : day, day, previous.nodded,
                    sameTown ? previous.on(day) | 1 : 1));
        }
        setDirty();
        return true;
    }

    /** 近十四天及当日，任何来源同日最多一天。读路径不推进水位。 */
    public int recentDays(Pair pair, UUID town, long day) {
        Trace trace = traces.get(pair);
        return day < watermark || trace == null || !trace.town.equals(town) ? 0 : Integer.bitCount(trace.on(day));
    }

    /** 正式关系优先；认识过不等于一直熟络。两日对答或三天有效共处可成为熟人。 */
    public static int rank(ServerLevel level, Resident a, Resident b) {
        if (a == null || b == null || a.level() != level || b.level() != level || !Friendships.compatible(a, b)) return 0;
        Pair pair = Pair.of(Friendships.socialId(a), Friendships.socialId(b));
        var bond = Friendships.get(level).bond(pair.low(), pair.high());
        if (bond != null && bond.friends()) return bond.stage() == Friendships.Stage.FRIEND ? 3 : 4;
        int days = get(level).recentDays(pair, Friendships.meetingTown(a), TownCalendar.absoluteDay(level));
        if (days >= 3 || bond != null && bond.days() >= 2) return 2;
        return days > 0 || bond != null ? 1 : 0;
    }

    @Occurrence(value = "life.reply.shared_day", resumes = "social.conversation", topic = "life.familiar")
    public static void afterReply(ServerLevel level, Resident a, Resident b, long day) {
        if (a == null || b == null || !a.isAlive() || !b.isAlive() || a.isRemoved() || b.isRemoved()
                || a.level() != level || b.level() != level || day != TownCalendar.absoluteDay(level)
                || !Friendships.compatible(a, b)) return;
        // 接待镇只作为相遇地点，具名访客与 rank 读取相同的长期人物身份；不授予镇籍或随员资格。
        get(level).remember(Pair.of(Friendships.socialId(a), Friendships.socialId(b)),
                Friendships.meetingTown(a), day);
    }

    /** A completed work handoff counts as one day of meeting, not as a fictitious dialogue. */
    public static void afterRepair(ServerLevel level, Resident smith, Resident customer) {
        if (smith == null || customer == null || smith == customer || !smith.isAlive() || !customer.isAlive()
                || smith.isRemoved() || customer.isRemoved() || smith.level() != level || customer.level() != level
                || !Friendships.compatible(smith, customer)) return;
        get(level).remember(Pair.of(Friendships.socialId(smith), Friendships.socialId(customer)),
                Friendships.meetingTown(smith), TownCalendar.absoluteDay(level));
    }

    boolean knowsSomeone(UUID id) {
        return counts.containsKey(id);
    }

    boolean mayGreet(Pair pair, UUID town, long day) {
        Trace trace = traces.get(pair);
        return day == watermark && trace != null && trace.town.equals(town) && trace.first < day && trace.nodded < day;
    }

    void greeted(Pair pair, UUID town, long day) {
        if (!mayGreet(pair, town, day)) return;
        Trace previous = traces.get(pair);
        traces.put(pair, new Trace(town, previous.first, previous.last, day, previous.mask));
        setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag root, HolderLookup.Provider provider) {
        root.putLong("Day", watermark);
        ListTag list = new ListTag();
        traces.forEach((pair, trace) -> {
            CompoundTag tag = new CompoundTag();
            tag.putUUID("A", pair.low());
            tag.putUUID("B", pair.high());
            tag.putUUID("Town", trace.town);
            tag.putLong("First", trace.first);
            tag.putLong("Last", trace.last);
            tag.putLong("Nod", trace.nodded);
            tag.putInt("DaysMask", trace.mask);
            list.add(tag);
        });
        root.put("Pairs", list);
        return root;
    }

    static FamiliarFaces load(CompoundTag root, HolderLookup.Provider provider) {
        var data = new FamiliarFaces();
        if (!root.contains("Day", Tag.TAG_LONG)) return data;
        data.watermark = root.getLong("Day");
        for (Tag item : root.getList("Pairs", Tag.TAG_COMPOUND)) {
            CompoundTag tag = (CompoundTag) item;
            if (!tag.hasUUID("Town") || !tag.hasUUID("A") || !tag.hasUUID("B") || tag.getUUID("A").equals(tag.getUUID("B"))
                    || !tag.contains("First", Tag.TAG_LONG) || !tag.contains("Last", Tag.TAG_LONG)
                    || !tag.contains("Nod", Tag.TAG_LONG)) continue;
            Trace trace = new Trace(tag.getUUID("Town"), tag.getLong("First"), tag.getLong("Last"), tag.getLong("Nod"),
                    // R3 只有起止日，不能把中间没见面的日子补作有效共处。
                    (tag.getInt("DaysMask") & KEEP) | 1);
            if (trace.first > trace.last || trace.last > data.watermark
                    || trace.last < data.watermark - DAYS || trace.nodded > data.watermark) continue;
            data.insert(Pair.of(tag.getUUID("A"), tag.getUUID("B")), trace);
        }
        return data;
    }
}
