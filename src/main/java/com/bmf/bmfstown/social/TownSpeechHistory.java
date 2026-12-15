package com.bmf.bmfstown.social;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.town.TownSaveData;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

/**
 * 每镇独立的近期发言流水，主世界保存；不属于手册快照或永久纪事。
 * 以实际追加次序分页，独立于游戏内时间回拨、同刻多句及实体是否仍在线。
 */
public final class TownSpeechHistory extends SavedData {
    public static final int PAGE_SIZE = 30;
    private static final int MAX_JSON = 4096;
    private static final int MAX_LIVE_GROUPS = 1000;
    private static final String PREFIX = "bmfstown_speech_";
    private final ArrayDeque<Entry> entries = new ArrayDeque<>();
    private long last;
    private long lastGroup;
    // 发言器的编号只在本次服务端会话内有意义；读取存档时刻意不复原此映射。
    private final LinkedHashMap<Long, Long> liveGroups = new LinkedHashMap<>(16, 0.75f, true);

    private TownSpeechHistory() {}

    public static TownSpeechHistory get(ServerLevel level, UUID town) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(
                new Factory<>(TownSpeechHistory::new, TownSpeechHistory::load), PREFIX + town);
    }

    /** 组件在说话时冻结；不能在翻页时查现名，也不能提前翻译成服务端语言。 */
    public record Entry(long sequence, UUID speaker, String nameJson, String textJson,
                        long gameTime, long dayTime, long conversation) {}
    public record Page(List<Entry> entries, boolean hasMore) {}

    /** 只在正常发言通过所有判定后调用。来访者须有真实来访单且仍在接待镇。 */
    public static void record(ServerLevel level, Resident speaker, Component name, Component body, long conversation) {
        UUID town = Friendships.meetingTown(speaker);
        if (town == null || TownSaveData.get(level).findTown(town) == null) return;
        UUID actor = Friendships.socialId(speaker);
        if (actor == null) return;
        var data = get(level, town);
        String n = freeze(name, level.registryAccess());
        String t = freeze(body, level.registryAccess());
        data.entries.addLast(new Entry(++data.last, actor, n, t,
                level.getGameTime(), level.getDayTime(), data.groupOf(conversation)));
        data.trim();
        data.setDirty();
    }

    private long groupOf(long conversation) {
        if (conversation <= 0) return 0;
        Long group = liveGroups.get(conversation);
        if (group != null) return group;
        if (liveGroups.size() >= MAX_LIVE_GROUPS) liveGroups.pollFirstEntry();
        // 正常情况下高水位递增；也避开旧档或长整型回绕后的保留组号。
        do {
            lastGroup = lastGroup == Long.MAX_VALUE ? 1 : lastGroup + 1;
        } while (liveGroups.containsValue(lastGroup)
                || entries.stream().anyMatch(entry -> entry.conversation() == lastGroup));
        liveGroups.put(conversation, lastGroup);
        return lastGroup;
    }

    // 给 NBT 的单字符串及 30 条的回包留出余量。异常超长第三方组件只降级本条，不截断其他记录。
    private static String freeze(Component component, HolderLookup.Provider registries) {
        try {
            String json = Component.Serializer.toJson(component, registries);
            if (json.length() <= MAX_JSON) return json;
        } catch (RuntimeException malformed) {
            BmfTown.LOGGER.warn("Cannot serialize town speech component; retaining plain text", malformed);
        }
        return Component.Serializer.toJson(Component.literal(component.getString(600)), registries);
    }

    private void trim() {
        int limit = Config.TOWN_SPEECH_LIMIT.get();
        while (entries.size() > limit) {
            entries.removeFirst();
            setDirty();
        }
    }

    /** 只按严格早于游标的记录向前读；返回原顺序，边读边新增也不重页。 */
    public Page before(long exclusive) {
        trim();
        var page = new ArrayList<Entry>(PAGE_SIZE);
        var it = entries.descendingIterator();
        while (it.hasNext() && page.size() < PAGE_SIZE) {
            Entry entry = it.next();
            if (entry.sequence() < exclusive) page.add(entry);
        }
        return new Page(List.copyOf(page.reversed()), it.hasNext());
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        trim();
        var lines = new ListTag();
        for (var entry : entries) {
            var row = new CompoundTag();
            row.putLong("Sequence", entry.sequence());
            row.putUUID("Speaker", entry.speaker());
            row.putString("Name", entry.nameJson());
            row.putString("Text", entry.textJson());
            row.putLong("GameTime", entry.gameTime());
            row.putLong("DayTime", entry.dayTime());
            row.putLong("Conversation", entry.conversation());
            lines.add(row);
        }
        tag.put("Lines", lines);
        return tag;
    }

    public static TownSpeechHistory load(CompoundTag tag, HolderLookup.Provider registries) {
        var data = new TownSpeechHistory();
        ListTag lines = tag.getList("Lines", Tag.TAG_COMPOUND);
        for (int i = 0; i < lines.size(); i++) {
            CompoundTag row = lines.getCompound(i);
            long sequence = row.getLong("Sequence");
            if (sequence <= data.last || sequence == Long.MAX_VALUE || !row.hasUUID("Speaker")) continue;
            String name = row.getString("Name"), text = row.getString("Text");
            if (name.isEmpty() || text.isEmpty() || name.length() > MAX_JSON || text.length() > MAX_JSON) continue;
            data.entries.addLast(new Entry(sequence, row.getUUID("Speaker"), name, text,
                    row.getLong("GameTime"), row.getLong("DayTime"), row.getLong("Conversation")));
            data.last = sequence;
            data.lastGroup = Math.max(data.lastGroup, row.getLong("Conversation"));
            data.trim();
        }
        return data;
    }
}
