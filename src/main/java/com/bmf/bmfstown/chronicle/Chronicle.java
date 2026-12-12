package com.bmf.bmfstown.chronicle;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.LongFunction;

/**
 * 城镇纪事：给玩家看的、已经格式化好的中文事实流水账。
 *
 * <h2>存储口径</h2>
 * <ul>
 *   <li><b>主世界 SavedData</b>：索引与分片都挂在主世界的数据仓，换维度读同一份；</li>
 *   <li><b>按镇 + 时间段分片</b>：每 {@value #SHARD_SIZE} 条一个分片。序号随写入
 *       单调递增，所以一个分片天然就是一段连续时间；</li>
 *   <li><b>索引持久化</b>：镇 → 下一个序号、去重键、分片序号段都落在索引里。
 *       分页只从最新分片往前读，读够 limit 就停，不扫全部历史；</li>
 *   <li><b>稳定序号</b>：序号由索引的 {@code NextId} 分配并落档，读档后继续递增，
 *       不会重号；</li>
 *   <li><b>永久去重</b>：{@code key} 非空时同镇只记一次，键随索引落档，读档后仍然
 *       命中；空字符串表示允许重复。</li>
 * </ul>
 */
public final class Chronicle {

    /** 每个分片容纳的条数。序号段即时间段，分页按段倒着读。 */
    public static final int SHARD_SIZE = 256;

    private static final String INDEX_NAME = "bmfstown_chronicle_index";
    private static final String SHARD_PREFIX = "bmfstown_chronicle_";

    private Chronicle() {
    }

    /**
     * 一条纪事。
     *
     * @param id     稳定序号，全镇单调递增
     * @param day    记录时的世界天数（dayTime / 24000）
     * @param kind   种类，调用方约定
     * @param text   已格式化好的中文事实
     * @param first  相关人物一，可 null
     * @param second 相关人物二，可 null
     */
    public record Entry(long id, long day, String kind, String text,
                        @Nullable UUID first, @Nullable UUID second, String firstName, String secondName,
                        List<Guest> guests) {
        public Entry {
            guests = List.copyOf(guests);
        }
    }

    /** 新来访记录补全同行者；不从旧文本中猜测其他两位是谁。 */
    public record Guest(UUID id, String name) {}

    /** 只对已知的事实结构替换具名位置；保留原文、原参与者和去重索引。 */
    public static Entry forDisplay(ServerLevel level, UUID town, Entry row, HistoryNames names) {
        if (row.first() == null) return row;
        TownIndex state = Index.get(level).towns.get(town);
        String key = state == null ? "" : state.displayKeys.getOrDefault(row.id(), "");
        String first = names.person(row.first(), row.firstName());
        String second = names.person(row.second(), row.secondName());
        String text = row.text();
        if (key.equals("join:" + town + ":" + row.first()) && text.endsWith("」。")) {
            String place = names.town(town, "");
            if (!place.isBlank() && !first.isBlank()) text = first + "加入了「" + place + "」。";
            else if (!row.firstName().isBlank() && text.startsWith(row.firstName() + "加入了「"))
                text = first + text.substring(row.firstName().length());
        } else if (key.startsWith("social:") && row.second() != null
                && !first.isBlank() && !second.isBlank()) {
            String pair = row.first() + ":" + row.second();
            if (key.equals("social:first:" + pair)) text = first + "和" + second + "初次相识。";
            if (key.equals("social:friend:" + pair)) text = first + "和" + second + "结为朋友。";
        } else if (key.startsWith("skill-max:") && key.endsWith(":" + row.first()) && !first.isBlank()) {
            // 只替换主语，专业名称仍是发生时的事实，不取当前职业。
            for (var skill : com.bmf.bmfstown.entity.profile.SkillType.values()) {
                if (key.equals("skill-max:" + skill.getSerializedName() + ":" + row.first())
                        && text.endsWith("把" + skill.zhName() + "练到了传奇。")) {
                    text = first + "把" + skill.zhName() + "练到了传奇。";
                    break;
                }
            }
        } else if ((key.equals("death:" + row.first()) || key.startsWith("death:" + row.first() + ":"))
                && !first.isBlank()) {
            text = "镇民「" + first + "」去世了";
        } else if (key.startsWith("visit:")) {
            String place = names.town(town, "");
            if (!row.guests().isEmpty() && !place.isBlank()) {
                text = "外镇使团抵达「" + place + "」，来客：" + String.join("、",
                        row.guests().stream().map(g -> names.person(g.id(), g.name())).toList());
            } else if (!row.firstName().isBlank() && text.startsWith("外镇使团抵达「")) {
                // 旧记录只知道领队，其他人的字面内容不解析；分界有歧义时宁可保留整句。
                String marker = "」，来客：" + row.firstName() + "、";
                int pos = text.indexOf(marker);
                if (pos >= 0 && pos == text.lastIndexOf(marker)) {
                    if (place.isBlank()) place = text.substring("外镇使团抵达「".length(), pos);
                    text = "外镇使团抵达「" + place + "」，来客：" + first + "、" + text.substring(pos + marker.length());
                }
            }
        } else if ("奇闻".equals(row.kind()) && !row.firstName().isBlank()
                && text.startsWith("「" + row.firstName() + "」发现了《") && text.endsWith("》手记")) {
            text = "「" + first + text.substring(1 + row.firstName().length());
        }
        return new Entry(row.id(), row.day(), row.kind(), text, row.first(), row.second(), first, second, row.guests());
    }

    private static String recordedName(ServerLevel level, UUID id) {
        var entity = id == null ? null : level.getEntity(id);
        return entity == null ? "" : entity.getName().getString();
    }

    // ==========================================================
    //  写入
    // ==========================================================

    /**
     * 追加一条纪事。
     *
     * @param key 非空时同镇永久去重；空字符串（或 null）表示可重复
     * @return 真正写入返回 true；重复键、参数不合法返回 false
     */
    public static boolean add(ServerLevel level, UUID town, String key, String kind,
                              String text, @Nullable UUID first, @Nullable UUID second) {
        if (level == null) return false;
        return addNamed(level, town, key, kind, text, first, recordedName(level, first),
                second, recordedName(level, second));
    }

    /** 用事件发生时的姓名；长期人物标识不一定是本次出场的实体 UUID。 */
    public static boolean addNamed(ServerLevel level, UUID town, String key, String kind,
                                   String text, @Nullable UUID first, @Nullable String firstName,
                                   @Nullable UUID second, @Nullable String secondName) {
        return addNamed(level, town, key, kind, text, first, firstName, second, secondName, List.of());
    }

    public static boolean addNamed(ServerLevel level, UUID town, String key, String kind,
                                   String text, @Nullable UUID first, @Nullable String firstName,
                                   @Nullable UUID second, @Nullable String secondName, List<Guest> guests) {
        if (level == null || town == null || text == null || text.isEmpty()) {
            return false;
        }
        boolean dedupe = key != null && !key.isEmpty();
        Index index = Index.get(level);
        TownIndex state = index.towns.computeIfAbsent(town, k -> new TownIndex());
        if (dedupe && state.keys.containsKey(key)) {
            return false;
        }

        long id = state.nextId++;
        long base = shardBase(id);
        Shard shard = Shard.get(level.getServer().overworld(), town, base);
        shard.entries.add(new Entry(id, level.getDayTime() / 24000L,
                kind == null ? "" : kind, text, first, second,
                firstName == null ? "" : firstName, secondName == null ? "" : secondName, guests));
        shard.setDirty();

        state.shards.add(base);
        if (dedupe) {
            state.registerKey(key, id);
        }
        index.setDirty();
        return true;
    }

    /** 该镇是否已经记过这个键（空键恒 false）。 */
    public static boolean has(ServerLevel level, UUID town, String key) {
        if (level == null || town == null || key == null || key.isEmpty()) {
            return false;
        }
        TownIndex state = Index.get(level).towns.get(town);
        return state != null && state.keys.containsKey(key);
    }

    /**
     * 某镇全部纪事（旧→新）。留给统计/旧调用方，走分页后反转，不单独维护第二套读法。
     */
    public static List<Entry> entries(ServerLevel level, UUID town) {
        List<Entry> newestFirst = page(level, town, "", null, Long.MAX_VALUE, Integer.MAX_VALUE);
        List<Entry> out = new ArrayList<>(newestFirst.size());
        for (int i = newestFirst.size() - 1; i >= 0; i--) {
            out.add(newestFirst.get(i));
        }
        return List.copyOf(out);
    }

    // ==========================================================
    //  查询
    // ==========================================================

    /**
     * 倒序分页。
     *
     * @param kind   空字符串或 null 表示不限种类
     * @param person null 表示不限人物；否则 first/second 任一命中即可
     * @param before 严格小于该序号（上一页最后一条的 id）
     * @param limit  最多返回条数；<= 0 返回空表
     */
    public static List<Entry> page(ServerLevel level, UUID town, String kind,
                                   @Nullable UUID person, long before, int limit) {
        return page(level, town, kind, person, before, limit, null, false);
    }

    /** 日期按世界绝对天数精确命中，可以和人物、分类、人物里程碑同时使用。 */
    public static List<Entry> page(ServerLevel level, UUID town, String kind,
                                   @Nullable UUID person, long before, int limit,
                                   @Nullable Long absoluteDay, boolean milestonesOnly) {
        if (level == null || town == null || limit <= 0 || before <= 0L) {
            return List.of();
        }
        TownIndex state = Index.get(level).towns.get(town);
        if (state == null) {
            return List.of();
        }
        ServerLevel overworld = level.getServer().overworld();
        return page(state, base -> Shard.get(overworld, town, base), kind, person, before, limit, absoluteDay, milestonesOnly);
    }

    private static List<Entry> page(TownIndex state, LongFunction<Shard> shards,
                                    String kind, @Nullable UUID person,
                                    long before, int limit, @Nullable Long absoluteDay,
                                    boolean milestonesOnly) {
        if (before <= 0 || limit <= 0) return List.of();
        List<Entry> out = new ArrayList<>(Math.min(limit, 64));
        boolean anyKind = kind == null || kind.isEmpty();
        for (Long base : state.shards.headSet(before, false).descendingSet()) {
            if (out.size() >= limit) {
                break;
            }
            if (milestonesOnly) {
                Long first = state.milestones.ceiling(base);
                if (first == null || first >= before || shardBase(first) != base) continue;
            }
            Shard shard = shards.apply(base);
            if (shard == null) {
                continue;
            }
            List<Entry> entries = shard.entries;
            for (int i = entries.size() - 1; i >= 0 && out.size() < limit; i--) {
                Entry entry = entries.get(i);
                if (entry.id() >= before || (absoluteDay != null && entry.day() != absoluteDay)
                        || (milestonesOnly && !state.milestones.contains(entry.id()))) {
                    continue;
                }
                if (!anyKind && !kind.equals(entry.kind()) && !("故事".equals(kind)
                        && ("社交".equals(entry.kind()) || "成长".equals(entry.kind())
                            || "奇闻".equals(entry.kind()) || "城镇".equals(entry.kind())))) {
                    continue;
                }
                if (person != null && !person.equals(entry.first())
                        && !person.equals(entry.second())) {
                    continue;
                }
                out.add(entry);
            }
        }
        return out;
    }

    private static long shardBase(long id) {
        return (id / SHARD_SIZE) * SHARD_SIZE;
    }

    // ==========================================================
    //  仅 GameTest：整份存读往返后查询（模拟读档）
    // ==========================================================

    /** 仅 GameTest：索引与全部分片走一遍 NBT 存读，在重载副本上分页。 */
    public static List<Entry> testOnlyPageAfterReload(ServerLevel level, UUID town, String kind,
                                                      @Nullable UUID person, long before, int limit) {
        return testOnlyPageAfterReload(level, town, kind, person, before, limit, null, false);
    }

    /** 仅 GameTest：同一组组合筛选在旧格式 Keys 重建后仍命中。 */
    public static List<Entry> testOnlyPageAfterReload(ServerLevel level, UUID town, String kind,
                                                      @Nullable UUID person, long before, int limit,
                                                      @Nullable Long absoluteDay, boolean milestonesOnly) {
        return reload(level).page(town, kind, person, before, limit, absoluteDay, milestonesOnly);
    }

    /** 仅 GameTest：索引与全部分片走一遍 NBT 存读后，去重键是否仍然命中。 */
    public static boolean testOnlyHasAfterReload(ServerLevel level, UUID town, String key) {
        return reload(level).has(town, key);
    }

    private static Reloaded reload(ServerLevel level) {
        ServerLevel overworld = level.getServer().overworld();
        HolderLookup.Provider registries = overworld.registryAccess();
        Index live = Index.get(level);
        Reloaded out = new Reloaded(Index.load(
                live.save(new CompoundTag(), registries), registries));
        for (Map.Entry<UUID, TownIndex> town : live.towns.entrySet()) {
            Map<Long, Shard> shards = new HashMap<>();
            for (long base : town.getValue().shards) {
                Shard shard = Shard.get(overworld, town.getKey(), base);
                shards.put(base, Shard.load(
                        shard.save(new CompoundTag(), registries), registries));
            }
            out.shards.put(town.getKey(), shards);
        }
        return out;
    }

    private static final class Reloaded {
        private final Index index;
        private final Map<UUID, Map<Long, Shard>> shards = new HashMap<>();

        private Reloaded(Index index) {
            this.index = index;
        }

        private List<Entry> page(UUID town, String kind, @Nullable UUID person,
                                 long before, int limit, @Nullable Long absoluteDay, boolean milestonesOnly) {
            TownIndex state = this.index.towns.get(town);
            if (state == null) {
                return List.of();
            }
            Map<Long, Shard> byBase = this.shards.getOrDefault(town, Map.of());
            return Chronicle.page(state, byBase::get, kind, person, before, limit, absoluteDay, milestonesOnly);
        }

        private boolean has(UUID town, String key) {
            if (key == null || key.isEmpty()) {
                return false;
            }
            TownIndex state = this.index.towns.get(town);
            return state != null && state.keys.containsKey(key);
        }
    }

    // ==========================================================
    //  索引（镇 → 序号 / 去重键 / 分片段）
    // ==========================================================

    private static final class Index extends SavedData {

        private final Map<UUID, TownIndex> towns = new HashMap<>();

        private static Index get(ServerLevel level) {
            ServerLevel overworld = level.getServer().overworld();
            return overworld.getDataStorage().computeIfAbsent(
                    new SavedData.Factory<>(Index::new, Index::load, null), INDEX_NAME);
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            ListTag list = new ListTag();
            for (Map.Entry<UUID, TownIndex> entry : this.towns.entrySet()) {
                TownIndex state = entry.getValue();
                CompoundTag town = new CompoundTag();
                town.putUUID("Town", entry.getKey());
                town.putLong("NextId", state.nextId);

                ListTag keys = new ListTag();
                for (Map.Entry<String, Long> key : state.keys.entrySet()) {
                    CompoundTag k = new CompoundTag();
                    k.putString("Key", key.getKey());
                    k.putLong("Id", key.getValue());
                    keys.add(k);
                }
                town.put("Keys", keys);
                town.putLongArray("Shards",
                        state.shards.stream().mapToLong(Long::longValue).toArray());
                list.add(town);
            }
            tag.put("Towns", list);
            return tag;
        }

        private static Index load(CompoundTag tag, HolderLookup.Provider registries) {
            Index index = new Index();
            ListTag list = tag.getList("Towns", Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size(); i++) {
                CompoundTag town = list.getCompound(i);
                if (!town.hasUUID("Town")) {
                    continue;
                }
                TownIndex state = new TownIndex();
                state.nextId = Math.max(1L, town.getLong("NextId"));

                ListTag keys = town.getList("Keys", Tag.TAG_COMPOUND);
                for (int j = 0; j < keys.size(); j++) {
                    CompoundTag key = keys.getCompound(j);
                    state.registerKey(key.getString("Key"), key.getLong("Id"));
                }
                for (long base : town.getLongArray("Shards")) {
                    state.shards.add(base);
                }
                index.towns.put(town.getUUID("Town"), state);
            }
            return index;
        }
    }

    private static final class TownIndex {
        private long nextId = 1L;
        private final Map<String, Long> keys = new HashMap<>();
        private final NavigableSet<Long> shards = new TreeSet<>();
        // 只认 Milestones 已登记的事实。旧档沿用 Keys，不重写分片，不从中文文案猜重要程度。
        private final NavigableSet<Long> milestones = new TreeSet<>();

        // 借已有键建立内存反查；组页 O(页长)，不跨片搜历史，也不另存一份键表。
        private final Map<Long, String> displayKeys = new HashMap<>();

        private void registerKey(String key, long id) {
            keys.put(key, id);
            if (key.startsWith("death:") || key.startsWith("visit:")) displayKeys.put(id, key);
            if (key.startsWith("join:") || key.startsWith("skill-max:")
                    || key.startsWith("social:first:") || key.startsWith("social:friend:")) {
                milestones.add(id);
                displayKeys.put(id, key);
            }
        }
    }

    // ==========================================================
    //  分片（一段连续序号 = 一段连续时间）
    // ==========================================================

    private static final class Shard extends SavedData {

        private final List<Entry> entries = new ArrayList<>();

        private static Shard get(ServerLevel overworld, UUID town, long base) {
            return overworld.getDataStorage().computeIfAbsent(
                    new SavedData.Factory<>(Shard::new, Shard::load, null), name(town, base));
        }

        private static String name(UUID town, long base) {
            return SHARD_PREFIX + town.toString().replace("-", "") + "_" + base;
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            ListTag list = new ListTag();
            for (Entry entry : this.entries) {
                CompoundTag t = new CompoundTag();
                t.putLong("Id", entry.id());
                t.putLong("Day", entry.day());
                t.putString("Kind", entry.kind());
                t.putString("Text", entry.text());
                if (entry.first() != null) {
                    t.putUUID("First", entry.first());
                    t.putString("FirstName", entry.firstName());
                }
                if (entry.second() != null) {
                    t.putUUID("Second", entry.second());
                    t.putString("SecondName", entry.secondName());
                }
                if (!entry.guests().isEmpty()) {
                    var guests = new ListTag();
                    for (Guest guest : entry.guests()) {
                        var person = new CompoundTag();
                        person.putUUID("Id", guest.id());
                        person.putString("Name", guest.name());
                        guests.add(person);
                    }
                    t.put("Guests", guests);
                }
                list.add(t);
            }
            tag.put("Entries", list);
            return tag;
        }

        private static Shard load(CompoundTag tag, HolderLookup.Provider registries) {
            Shard shard = new Shard();
            ListTag list = tag.getList("Entries", Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size(); i++) {
                CompoundTag t = list.getCompound(i);
                List<Guest> guests = new ArrayList<>();
                for (Tag item : t.getList("Guests", Tag.TAG_COMPOUND)) {
                    CompoundTag guest = (CompoundTag) item;
                    if (!guest.hasUUID("Id") || guest.getString("Name").isBlank()) {
                        guests.clear();
                        break;
                    }
                    guests.add(new Guest(guest.getUUID("Id"), guest.getString("Name")));
                }
                shard.entries.add(new Entry(
                        t.getLong("Id"),
                        t.getLong("Day"),
                        t.getString("Kind"),
                        t.getString("Text"),
                        t.hasUUID("First") ? t.getUUID("First") : null,
                        t.hasUUID("Second") ? t.getUUID("Second") : null,
                        t.getString("FirstName"), t.getString("SecondName"), guests));
            }
            shard.entries.sort(Comparator.comparingLong(Entry::id));
            return shard;
        }
    }
}
