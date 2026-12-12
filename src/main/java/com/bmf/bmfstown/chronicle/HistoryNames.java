package com.bmf.bmfstown.chronicle;

import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.town.ForeignVisitsData;
import com.bmf.bmfstown.town.GraveyardData;
import com.bmf.bmfstown.town.TownSaveData;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 只在服务端组页时解引用。历史条目不改写：事实、当时姓名、日期和死亡截面均按原样保存。
 * 新旧居民入图以及真实改名时，按稳定身份维护最新姓名；不扫实体、不加载区块、不按姓名反查。
 */
public final class HistoryNames {
    private final ServerLevel level;
    private final Directory directory;

    private HistoryNames(ServerLevel level, Directory directory) {
        this.level = level;
        this.directory = directory;
    }

    public static HistoryNames get(ServerLevel level) {
        return new HistoryNames(level, Directory.get(level));
    }

    /** 未入图的临时实体、读档中尚未确定 UUID 的实体，以及无自定义名的译名均不能覆盖资料。 */
    public static void observe(Resident who) {
        if (!(who.level() instanceof ServerLevel level) || !who.isAddedToLevel()
                || who.isRemoved() || !who.hasCustomName() || !level.getServer().isSameThread()
                || level.getEntity(who.getUUID()) != who) return;
        UUID id = who.getIdentity().isForeignVisitor()
                ? ForeignVisitsData.get(level).historyId(who) : who.getUUID();
        if (id != null) Directory.get(level).note(id, who.getName().getString());
    }

    /** 使团先全员入图再登记，一整队成功后才能确定具名者的长期编号。 */
    public static void arrived(ServerLevel level, UUID id, Resident guest) {
        if (guest.hasCustomName()) Directory.get(level).note(id, guest.getName().getString());
    }

    public String person(@Nullable UUID id, String fallback) {
        if (id == null) return fallback;
        String known = directory.lookup(id);
        if (known != null) return known;
        // 第一次升级时，未重新入图的死者 / 外镇具名者仍可能有权威资料。
        var yard = GraveyardData.get(level);
        UUID death = yard.latestDeath(id);
        var grave = death == null ? null : yard.find(death);
        if (grave != null && !grave.name().isBlank()) return grave.name();
        String foreign = ForeignVisitsData.get(level).archivedName(id, level.registryAccess());
        return foreign == null || foreign.isBlank() ? fallback : foreign;
    }

    public String town(@Nullable UUID id, String fallback) {
        if (id == null) return fallback;
        var town = TownSaveData.get(level).findTown(id);
        return town == null || town.name().isBlank() ? fallback : town.name();
    }

    /** 单独保存，避免每次改名遍历重写各镇纪事或向客户端下发全世界的名字。 */
    public static final class Directory extends SavedData {
        private final Map<UUID, String> names = new HashMap<>();

        public static Directory get(ServerLevel level) {
            return level.getServer().overworld().getDataStorage().computeIfAbsent(
                    new Factory<>(Directory::new, Directory::load), "bmfstown_history_names");
        }

        private void note(UUID id, String name) {
            if (!name.isBlank() && !name.equals(names.put(id, name))) setDirty();
        }

        @Nullable public String lookup(UUID id) { return names.get(id); }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            var rows = new ListTag();
            names.forEach((id, name) -> {
                var row = new CompoundTag();
                row.putUUID("Person", id);
                row.putString("Name", name);
                rows.add(row);
            });
            tag.put("People", rows);
            return tag;
        }

        public static Directory load(CompoundTag tag, HolderLookup.Provider registries) {
            Directory result = new Directory();
            for (Tag t : tag.getList("People", Tag.TAG_COMPOUND)) {
                CompoundTag row = (CompoundTag) t;
                String name = row.getString("Name");
                if (row.hasUUID("Person") && !name.isBlank()) result.names.put(row.getUUID("Person"), name);
            }
            return result;
        }
    }
}
