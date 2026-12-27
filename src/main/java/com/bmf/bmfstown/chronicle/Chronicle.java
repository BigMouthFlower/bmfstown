package com.bmf.bmfstown.chronicle;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.StringTag;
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
 * 城镇纪事：保存真实事实，保留旧版正文，并支持新事实的双语模板。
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
                        List<Guest> guests, String translationKey, List<String> translationArgs) {
        public Entry {
            guests = List.copyOf(guests);
            translationKey = validTranslationKey(translationKey) ? translationKey : "";
            translationArgs = translationKey.isEmpty() || translationArgs == null || translationArgs.size() > 8
                    ? List.of() : List.copyOf(translationArgs);
        }
        public Entry(long id, long day, String kind, String text, @Nullable UUID first, @Nullable UUID second,
                     String firstName, String secondName, List<Guest> guests) {
            this(id, day, kind, text, first, second, firstName, secondName, guests, "", List.of());
        }
    }

    /** Only this bounded namespace is used for structured foreign-town facts. */
    public static boolean validTranslationKey(@Nullable String key) {
        return key != null && key.length() <= 128 && key.matches("chronicle\\.bmfstown\\.(?:foreign|local)\\.[a-z0-9_]+");
    }

    /** 新来访记录补全同行者；不从旧文本中猜测其他两位是谁。 */
    public record Guest(UUID id, String name) {}

    /** 只对已知的事实结构替换具名位置；保留原文、原参与者和去重索引。 */
    public static Entry forDisplay(ServerLevel level, UUID town, Entry row, HistoryNames names) {
        // Old structured visit rows once carried remote settlement flags. The host only saw the visit end.
        String k = row.translationKey();
        if (k.equals("chronicle.bmfstown.foreign.visit_completed_delivered") || k.equals("chronicle.bmfstown.foreign.visit_completed_rejected")) {
            String place = row.translationArgs().isEmpty() ? "" : row.translationArgs().getFirst();
            return new Entry(row.id(), row.day(), row.kind(), "来自「" + place + "」的访客结束了这次来访。",
                    null, null, "", "", List.of(), "chronicle.bmfstown.foreign.visit_completed", List.of(place));
        }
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
            int separator = text.indexOf("，来客：");
            if (!row.guests().isEmpty() && separator >= 0) {
                String prefix = text.substring(0, separator);
                int destination = prefix.lastIndexOf("抵达「");
                if (destination >= 0 && !place.isBlank() && prefix.endsWith("」")) {
                    prefix = prefix.substring(0, destination) + "抵达「" + place + "」";
                }
                text = prefix + "，来客：" + String.join("、",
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
        List<String> args = row.translationArgs();
        if (!row.translationKey().isEmpty()) {
            List<String> updated = new ArrayList<>(args);
            if (row.translationKey().startsWith("chronicle.bmfstown.foreign.arrival_") && updated.size() >= 2) {
                String place = names.town(town, updated.get(1));
                if (!place.isBlank()) updated.set(1, place);
                if (!row.guests().isEmpty()) {
                    updated.subList(2, updated.size()).clear();
                    for (Guest g : row.guests()) updated.add(names.person(g.id(), g.name()));
                }
            } else if (row.translationKey().equals("chronicle.bmfstown.local.friendship") && updated.size() == 2) {
                if (!first.isBlank()) updated.set(0, first);
                if (!second.isBlank()) updated.set(1, second);
            } else if ((row.translationKey().equals("chronicle.bmfstown.local.legendary")
                    || row.translationKey().equals("chronicle.bmfstown.local.manuscript"))
                    && !updated.isEmpty() && !first.isBlank()) {
                updated.set(0, first);
            } else if (row.translationKey().equals("chronicle.bmfstown.foreign.resident_joined") && updated.size() == 2) {
                if (!first.isBlank()) updated.set(0, first);
                updated.set(1, names.town(town, updated.get(1)));
            } else if (row.translationKey().equals("chronicle.bmfstown.foreign.migrant_joined") && updated.size() == 3) {
                if (!first.isBlank()) updated.set(0, first);
                updated.set(1, names.town(town, updated.get(1)));
                // A third arg is the departure name recorded when the move occurred, not a current birthplace.
                text=updated.get(0)+"从「"+updated.get(2)+"」迁来，在「"+updated.get(1)+"」定居。";
            } else if (row.translationKey().equals("chronicle.bmfstown.foreign.resident_death") && updated.size() == 1) {
                if (!first.isBlank()) updated.set(0, first);
            } else if (updated.size() >= 2 && !first.isBlank()) {
                // The structure for settlement/death/return/exile places the involved person at arg #2.
                String event = row.translationKey().substring("chronicle.bmfstown.foreign.".length());
                if (event.equals("settled") || event.equals("death") || event.equals("return") || event.equals("exile"))
                    updated.set(1, first);
            }
            args = updated;
        }
        return new Entry(row.id(), row.day(), row.kind(), text, row.first(), row.second(), first, second,
                row.guests(), row.translationKey(), args);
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
        return addNamedAt(level, town, key, kind, text, first, firstName, second, secondName, guests,
                level == null ? 0L : Math.floorDiv(level.getServer().overworld().getDayTime(), 24000L));
    }

    /** Source events may carry the exact day on which the fact occurred. */
    public static boolean addNamedAt(ServerLevel level, UUID town, String key, String kind,
                                     String text, @Nullable UUID first, @Nullable String firstName,
                                     @Nullable UUID second, @Nullable String secondName, List<Guest> guests,
                                     long absoluteDay) {
        return addLocalizedNamedAt(level, town, key, kind, text, first, firstName, second, secondName, guests,
                absoluteDay, "", List.of());
    }

    public static boolean addLocalizedNamed(ServerLevel level, UUID town, String key, String kind,
                                            String text, @Nullable UUID first, @Nullable String firstName,
                                            @Nullable UUID second, @Nullable String secondName, List<Guest> guests,
                                            String translationKey, List<String> args) {
        return addLocalizedNamedAt(level, town, key, kind, text, first, firstName, second, secondName, guests,
                level == null ? 0L : Math.floorDiv(level.getServer().overworld().getDayTime(), 24000L),
                translationKey, args);
    }

    /** The original fallback remains intact, for older save data and unrecognized translation resources. */
    public static boolean addLocalizedNamedAt(ServerLevel level, UUID town, String key, String kind,
                                              String text, @Nullable UUID first, @Nullable String firstName,
                                              @Nullable UUID second, @Nullable String secondName, List<Guest> guests,
                                              long absoluteDay, String translationKey, List<String> args) {
        if (level == null || town == null || text == null || text.isEmpty()) return false;
        if (!validTranslationKey(translationKey) || args == null || args.size() > 8
                || args.stream().anyMatch(arg -> arg == null || arg.length() > 2000)) {
            translationKey = "";
            args = List.of();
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
        shard.entries.add(new Entry(id, absoluteDay,
                kind == null ? "" : kind, text, first, second,
                firstName == null ? "" : firstName, secondName == null ? "" : secondName, guests, translationKey, args));
        shard.setDirty();

        state.shards.add(base);
        if (dedupe) {
            state.registerKey(key, id);
        }
        index.setDirty();
        return true;
    }

    /** Append completed receipts to one dated visit row. Keep receipt identities in the ordinary,
     * persisted dedupe index; never parse a prose row or attach a new sale to a previous day.
     * Additional pages reuse the existing eight-argument journal packet without truncating receipts. */
    public static boolean addTradeReceipt(ServerLevel level, UUID town, UUID visit, long day, String serial,
                                          String action, String place, String detail) {
        if (level == null || town == null || visit == null || serial == null || serial.isBlank()
                || detail == null || detail.length() > 2000 || place == null || place.length() > 2000
                || !java.util.Set.of("exchange", "gift", "help", "adopt", "robbery", "horse").contains(action)) return false;
        String token = "caravan:receipt:" + visit + ":" + serial;
        var index = Index.get(level);
        var state = index.towns.computeIfAbsent(town, unused -> new TownIndex());
        if (state.keys.containsKey(token)) return false;
        String prefix = "caravan:group:" + visit + ":" + day + ":" + action + ":";
        String kind = action.equals("robbery") ? "冲突" : "贸易";
        String translation = "chronicle.bmfstown.foreign.receipt_" + action;
        for (int page = 0; ; page++) {
            String group = prefix + page;
            Long id = state.keys.get(group);
            if (id == null) {
                String fallback = "「" + place + "」来访期间，本镇记下了一笔往来。";
                if (!addLocalizedNamedAt(level, town, group, kind, fallback, null, "", null, "", List.of(), day,
                        translation, List.of(place, detail))) return false;
                state.registerKey(token, state.keys.get(group));
                index.setDirty();
                return true;
            }
            Shard shard = Shard.get(level.getServer().overworld(), town, shardBase(id));
            for (int j = 0; j < shard.entries.size(); j++) {
                Entry old = shard.entries.get(j);
                if (old.id() != id || !old.translationKey().equals(translation) || old.translationArgs().size() >= 8) continue;
                var args = new ArrayList<>(old.translationArgs());
                args.add(detail);
                shard.entries.set(j, new Entry(id, day, kind, old.text(), null, null, "", "", List.of(), translation, args));
                state.registerKey(token, id);
                shard.setDirty();
                index.setDirty();
                return true;
            }
        }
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
                entry = categorized(state, entry);
                if (!anyKind && !kind.equals(entry.kind()) && !("故事".equals(kind)
                        && ("社交".equals(entry.kind()) || "成长".equals(entry.kind())
                            || "奇闻".equals(entry.kind()) || "城镇".equals(entry.kind())))) {
                    continue;
                }
                if (person != null && !person.equals(entry.first())
                        && !person.equals(entry.second())
                        && entry.guests().stream().noneMatch(g -> person.equals(g.id()))) {
                    continue;
                }
                out.add(entry);
            }
        }
        return out;
    }

    /** Old shards keep their text and identifiers; the indexed origin key determines the current category. */
    private static Entry categorized(TownIndex state, Entry entry) {
        String key = state.displayKeys.getOrDefault(entry.id(), "");
        String kind = entry.kind();
        if (key.startsWith("visit:") && "城镇".equals(kind)) kind = "外交";
        if (key.startsWith("hostile:") && "奇闻".equals(kind)) kind = "冲突";
        return kind.equals(entry.kind()) ? entry : new Entry(entry.id(), entry.day(), kind, entry.text(),
                entry.first(), entry.second(), entry.firstName(), entry.secondName(), entry.guests(),
                entry.translationKey(), entry.translationArgs());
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
            if (key.startsWith("death:") || key.startsWith("visit:") || key.startsWith("hostile:")) displayKeys.put(id, key);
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
                if (!entry.translationKey().isEmpty()) {
                    t.putString("TranslationKey", entry.translationKey());
                    ListTag arguments = new ListTag();
                    for (String arg : entry.translationArgs()) arguments.add(StringTag.valueOf(arg));
                    t.put("TranslationArgs", arguments);
                }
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
                String translation = t.getString("TranslationKey");
                List<String> args = new ArrayList<>();
                ListTag argumentTags = t.getList("TranslationArgs", Tag.TAG_STRING);
                if (argumentTags.size() <= 8) {
                    for (Tag arg : argumentTags) {
                        if (arg.getAsString().length() > 2000) { translation = ""; break; }
                        args.add(arg.getAsString());
                    }
                } else translation = "";
                if (!validTranslationKey(translation)) { translation = ""; args.clear(); }
                shard.entries.add(new Entry(
                        t.getLong("Id"),
                        t.getLong("Day"),
                        t.getString("Kind"),
                        t.getString("Text"),
                        t.hasUUID("First") ? t.getUUID("First") : null,
                        t.hasUUID("Second") ? t.getUUID("Second") : null,
                        t.getString("FirstName"), t.getString("SecondName"), guests, translation, args));
            }
            shard.entries.sort(Comparator.comparingLong(Entry::id));
            return shard;
        }
    }
}
