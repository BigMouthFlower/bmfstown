package com.bmf.bmfstown.town;

import com.bmf.bmfstown.ModItems;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.network.GuidePackets;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 每位玩家的新手指南进度（主世界 SavedData，按 UUID 持久化）：
 * 首进赠送标记、进阶条目发现表和已读表。死亡、换维度、重登都不重置。
 */
public final class GuideProgress extends SavedData {

    private static final String DATA_NAME = "bmfstown_guide";

    public static final class PlayerGuide {
        private boolean gifted;
        private final Set<String> discovered = new LinkedHashSet<>();
        private final Set<String> read = new LinkedHashSet<>();

        public boolean gifted() { return gifted; }
        public Set<String> discovered() { return Set.copyOf(discovered); }
        public Set<String> read() { return Set.copyOf(read); }

        public CompoundTag save() {
            CompoundTag tag = new CompoundTag();
            tag.putBoolean("Gifted", gifted);
            ListTag d = new ListTag();
            for (String id : discovered) d.add(StringTag.valueOf(id));
            tag.put("Discovered", d);
            ListTag r = new ListTag();
            for (String id : read) r.add(StringTag.valueOf(id));
            tag.put("Read", r);
            return tag;
        }

        public static PlayerGuide load(CompoundTag tag) {
            PlayerGuide guide = new PlayerGuide();
            guide.gifted = tag.getBoolean("Gifted");
            ListTag d = tag.getList("Discovered", Tag.TAG_STRING);
            for (int i = 0; i < d.size(); i++) guide.discovered.add(d.getString(i));
            ListTag r = tag.getList("Read", Tag.TAG_STRING);
            for (int i = 0; i < r.size(); i++) guide.read.add(r.getString(i));
            return guide;
        }
    }

    private final Map<UUID, PlayerGuide> players = new LinkedHashMap<>();

    public GuideProgress() {}

    public static GuideProgress get(ServerLevel anyLevel) {
        return anyLevel.getServer().overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(GuideProgress::new, GuideProgress::load, null), DATA_NAME);
    }

    public PlayerGuide player(UUID id) {
        return players.computeIfAbsent(id, k -> new PlayerGuide());
    }

    /** 首次进世界时赠送城镇手册与镇界魔杖各一；满包时掉在脚边，不吞物品。 */
    public boolean giftIfNeeded(ServerPlayer player) {
        PlayerGuide guide = player(player.getUUID());
        if (guide.gifted) return false;
        guide.gifted = true;
        setDirty();
        giveOrDrop(player, new ItemStack(ModItems.TOWN_HANDBOOK.get()));
        giveOrDrop(player, new ItemStack(ModItems.TOWN_WAND.get()));
        return true;
    }

    public static void giveOrDrop(ServerPlayer player, ItemStack stack) {
        if (stack.isEmpty()) return;
        player.getInventory().add(stack);
        if (!stack.isEmpty()) {
            player.drop(stack, false);
        }
    }

    /** 记录一次真实经历对应的进阶发现。基础条目无需记录。 */
    public boolean discover(ServerPlayer player, String id) {
        return discover(player, List.of(id));
    }

    public boolean discover(ServerPlayer player, Collection<String> ids) {
        if (player == null || ids == null || ids.isEmpty()) return false;
        PlayerGuide guide = player(player.getUUID());
        boolean changed = false;
        for (String id : ids) {
            if (GuideCatalog.isDiscoverable(id) && guide.discovered.add(id)) changed = true;
        }
        if (!changed) return false;
        setDirty();
        GuidePackets.sendSync(player);
        return true;
    }

    /** 服务端从镇民权威数据发现职业/特性/知识书及相关条目。 */
    public boolean discoverFromResidentPanel(ServerPlayer player, Resident resident) {
        if (player == null || resident == null) return false;
        return discover(player, GuideDiscovery.fromResident(resident));
    }

    /** 服务端核对玩家本人背包/配方书/所属城镇解锁；不是全服共享，也不会每刻调用。 */
    public boolean refreshPlayerDiscoveries(ServerPlayer player) {
        if (player == null) return false;
        return discover(player, GuideDiscovery.fromPlayer(player));
    }

    /** 旧客户端查看快照的上报入口，只接受不含隐藏事件的固定白名单。 */
    public boolean discoverFromClientReport(ServerPlayer player, Collection<String> ids) {
        if (player == null || ids == null || ids.isEmpty()) return false;
        List<String> safe = new ArrayList<>();
        for (String id : ids) {
            if (GuideCatalog.isClientReportable(id)) safe.add(id);
        }
        return !safe.isEmpty() && discover(player, safe);
    }

    /** 只给服务端当前跟踪事件主体实体的玩家记录发现，不做全维度广播。 */
    public void discoverWitnesses(ServerLevel level, Collection<String> ids, Entity... subjects) {
        boolean advanced = false;
        for (String id : ids) {
            if (GuideCatalog.isDiscoverable(id)) {
                advanced = true;
                break;
            }
        }
        if (!advanced || subjects == null) return;
        Set<UUID> seen = new LinkedHashSet<>();
        for (Entity subject : subjects) {
            if (subject == null || subject.level() != level) continue;
            if (subject instanceof ServerPlayer player && seen.add(player.getUUID())) {
                discover(player, ids);
            }
            for (ServerPlayer player : level.getChunkSource().chunkMap.getPlayersWatching(subject)) {
                if (seen.add(player.getUUID())) discover(player, ids);
            }
        }
    }

    public void discoverWitnesses(ServerLevel level, String id, Entity... subjects) {
        discoverWitnesses(level, List.of(id), subjects);
    }

    /** 只给业务明确列出的实际接收者记录发现，不做全维度广播。 */
    public void discoverWitnesses(Collection<? extends ServerPlayer> receivers, Collection<String> ids) {
        if (receivers == null) return;
        Set<UUID> seen = new LinkedHashSet<>();
        for (ServerPlayer player : receivers) {
            if (player != null && seen.add(player.getUUID())) discover(player, ids);
        }
    }

    public void discoverWitnesses(Collection<? extends ServerPlayer> receivers, String id) {
        discoverWitnesses(receivers, List.of(id));
    }

    /** 仅当条目已公开可见（基础指南或已发现条目）时才能标记已读。 */
    public boolean markRead(ServerPlayer player, String id) {
        if (player == null) return false;
        GuideCatalog.Entry entry = GuideCatalog.entry(id);
        GuideCollection.Entry collection = entry == null ? GuideCollection.entry(id) : null;
        if (entry == null && collection == null) return false;
        PlayerGuide guide = player(player.getUUID());
        if (entry != null) {
            if (entry.tier() == GuideCatalog.Tier.ADVANCED && !guide.discovered.contains(id)) {
                return false;
            }
        } else if (!guide.discovered.contains(id)) {
            return false;
        }
        if (!guide.read.add(id)) return false;
        setDirty();
        GuidePackets.sendSync(player);
        return true;
    }

    public boolean isDiscovered(UUID playerId, String id) {
        return player(playerId).discovered.contains(id);
    }

    public boolean isRead(UUID playerId, String id) {
        return player(playerId).read.contains(id);
    }

    public List<String> discoveredList(UUID id) {
        return new ArrayList<>(player(id).discovered);
    }

    public List<String> readList(UUID id) {
        return new ArrayList<>(player(id).read);
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        for (Map.Entry<UUID, PlayerGuide> e : players.entrySet()) {
            CompoundTag row = e.getValue().save();
            row.putUUID("Player", e.getKey());
            list.add(row);
        }
        tag.put("Players", list);
        return tag;
    }

    public static GuideProgress load(CompoundTag tag, HolderLookup.Provider registries) {
        GuideProgress data = new GuideProgress();
        ListTag list = tag.getList("Players", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag row = list.getCompound(i);
            if (row.hasUUID("Player")) {
                data.players.put(row.getUUID("Player"), PlayerGuide.load(row));
            }
        }
        return data;
    }
}
