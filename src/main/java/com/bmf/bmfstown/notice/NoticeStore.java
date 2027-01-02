package com.bmf.bmfstown.notice;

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
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * 每位玩家的通知存档（主世界 SavedData）。
 * 只保存已发生事件的历史，最多 200 条（含未读，先进先出淘汰最早）。
 * 旧档遗留的 Active 列表在读取时并入历史，不丢失已有记录。
 */
public final class NoticeStore extends SavedData {
    public static final int HISTORY_LIMIT = 200;
    private static final String DATA_NAME = "bmfstown_notices";

    private long nextId = 1;
    private final Map<UUID, PlayerNotices> players = new HashMap<>();

    public static NoticeStore get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(NoticeStore::new, NoticeStore::load, null), DATA_NAME);
    }

    public long allocateId() {
        long id = nextId++;
        setDirty();
        return id;
    }

    public PlayerNotices player(UUID id) {
        return players.computeIfAbsent(id, k -> new PlayerNotices());
    }

    @Nullable
    public PlayerNotices peek(UUID id) {
        return players.get(id);
    }

    public Iterable<PlayerNotices> allPlayers() {
        return players.values();
    }

    public Map<UUID, PlayerNotices> players() {
        return players;
    }

    /** 离线或在线玩家都处理：目标失效时原位标记旧记录不可再操作。 */
    public int markStale(UUID target) {
        int changed = 0;
        for (PlayerNotices p : players.values()) changed += p.markStale(target);
        return changed;
    }

    public static final class PlayerNotices {
        private final LinkedHashMap<Long, NoticeRecord> history = new LinkedHashMap<>();
        private long revision;
        private transient List<NoticeRecord> sortedCache;
        private transient long sortedRevision = -1;

        // 同步暂存：仅在服务器进程内有效，不写档。
        private final Set<Long> pendingUpserts = new LinkedHashSet<>();
        private final Set<Long> pendingRemoved = new LinkedHashSet<>();
        private boolean pendingFull = true;
        final Set<UUID> syncedTowns = new LinkedHashSet<>();

        public NoticeRecord addEvent(NoticeRecord record) {
            history.put(record.id, record);
            trimHistory();
            markUpsert(record.id);
            revision++;
            return record;
        }

        public NoticeRecord find(long id) {
            return history.get(id);
        }

        public boolean markRead(long id) {
            NoticeRecord record = history.get(id);
            if (record == null || record.read()) return false;
            record.setRead(true);
            markUpsert(record.id);
            revision++;
            return true;
        }

        public int markAllRead() {
            int changed = 0;
            for (NoticeRecord r : history.values()) {
                if (!r.read()) {
                    r.setRead(true);
                    markUpsert(r.id);
                    changed++;
                }
            }
            if (changed > 0) revision++;
            return changed;
        }

        public int markStale(UUID target) {
            int changed = 0;
            for (NoticeRecord r : history.values()) {
                if (!r.stale() && mentions(r, target)) {
                    r.setStale(true);
                    markUpsert(r.id);
                    changed++;
                }
            }
            if (changed > 0) revision++;
            return changed;
        }

        private static boolean mentions(NoticeRecord record, UUID target) {
            return nodeMentions(record.text, target) || nodeMentions(record.extra, target);
        }

        private static boolean nodeMentions(NoticeNode node, UUID target) {
            if (node.linkType() != null && (target.equals(node.refA()) || target.equals(node.refB()))) return true;
            if (node.linkType() != null && node.extra().equals(target.toString())) return true;
            for (NoticeNode child : node.children()) if (nodeMentions(child, target)) return true;
            return false;
        }

        private void trimHistory() {
            while (history.size() > HISTORY_LIMIT) {
                long oldest = Long.MAX_VALUE;
                for (Long id : history.keySet()) oldest = Math.min(oldest, id);
                if (oldest == Long.MAX_VALUE) break;
                history.remove(oldest);
                pendingUpserts.remove(oldest);
                pendingRemoved.add(oldest);
            }
        }

        private void markUpsert(long id) {
            pendingRemoved.remove(id);
            pendingUpserts.add(id);
        }

        /** 按事件序号倒排的只读视图，仅在历史版本变化时重新排序。 */
        public List<NoticeRecord> allRecords() {
            if (sortedCache == null || sortedRevision != revision) {
                List<NoticeRecord> out = new ArrayList<>(history.values());
                out.sort(Comparator.comparingLong((NoticeRecord r) -> r.id).reversed());
                sortedCache = List.copyOf(out);
                sortedRevision = revision;
            }
            return sortedCache;
        }

        public long revision() {
            return revision;
        }

        public Set<Long> pendingUpserts() { return pendingUpserts; }
        public Set<Long> pendingRemoved() { return pendingRemoved; }
        public boolean pendingFull() { return pendingFull; }
        public void requireFull() { pendingFull = true; }
        public void clearPending() {
            pendingFull = false;
            pendingUpserts.clear();
            pendingRemoved.clear();
        }

        public int historySize() { return history.size(); }

        public int unreadCount() {
            int n = 0;
            for (NoticeRecord r : history.values()) if (!r.read()) n++;
            return n;
        }

        public CompoundTag save() {
            CompoundTag tag = new CompoundTag();
            tag.putLong("Revision", revision);
            ListTag h = new ListTag();
            for (NoticeRecord r : history.values()) h.add(r.save());
            tag.put("History", h);
            return tag;
        }

        public static PlayerNotices load(CompoundTag tag) {
            PlayerNotices p = new PlayerNotices();
            p.revision = tag.getLong("Revision");
            for (Tag raw : tag.getList("History", Tag.TAG_COMPOUND)) {
                NoticeRecord r = NoticeRecord.load((CompoundTag) raw);
                p.history.put(r.id, r);
            }
            // 旧版独立活跃池并入历史：只接收带有效旧标识的条目，避免读入孤儿数据。
            for (Tag raw : tag.getList("Active", Tag.TAG_COMPOUND)) {
                CompoundTag entry = (CompoundTag) raw;
                if (!entry.contains("Problem", Tag.TAG_STRING) || entry.getString("Problem").isEmpty()) continue;
                NoticeRecord r = NoticeRecord.load(entry);
                if (r.id <= 0) continue;
                p.history.putIfAbsent(r.id, r);
            }
            p.trimHistory();
            return p;
        }
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putLong("NextId", nextId);
        ListTag list = new ListTag();
        players.forEach((uuid, p) -> {
            CompoundTag entry = p.save();
            entry.putUUID("Player", uuid);
            list.add(entry);
        });
        tag.put("Players", list);
        return tag;
    }

    public static NoticeStore load(CompoundTag tag, HolderLookup.Provider registries) {
        NoticeStore store = new NoticeStore();
        store.nextId = Math.max(1L, tag.getLong("NextId"));
        for (Tag raw : tag.getList("Players", Tag.TAG_COMPOUND)) {
            CompoundTag entry = (CompoundTag) raw;
            if (!entry.hasUUID("Player")) continue;
            store.players.put(entry.getUUID("Player"), PlayerNotices.load(entry));
        }
        return store;
    }

    /** 供测试构造独立实例，不读写世界存档。 */
    public static NoticeStore emptyForTests() {
        return new NoticeStore();
    }

    public void forEachPlayer(UUID id, Consumer<PlayerNotices> consumer) {
        PlayerNotices p = players.get(id);
        if (p != null) consumer.accept(p);
    }
}
