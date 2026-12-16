package com.bmf.bmfstown.book;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.TraitType;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;

/**
 * 按维度保存已入图镇民中的第二作者。旧世界在每位居民首次入图时建索引；不扫描区块文件。
 * 仅记镇籍、身份和当前名字。原稿出版时拷贝历史署名，不随以后改名、离镇或死亡而改动。
 */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class SecondAuthors extends SavedData {
    private record Entry(UUID town, String name, int mimicUntil) {}
    private final Map<UUID, Entry> members = new TreeMap<>();

    public static SecondAuthors get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(
                new Factory<>(SecondAuthors::new, SecondAuthors::load), "bmfstown_second_authors");
    }

    /** 只登记已入图的真实实体。临时快照、读档中的副本和外镇来客不算本镇居民。 */
    public static void observe(Resident r) {
        if (!(r.level() instanceof ServerLevel level) || !level.getServer().isSameThread()
                || level.getEntity(r.getUUID()) != r) return;
        get(level).remember(r, r.isAlive());
    }

    private void remember(Resident r, boolean alive) {
        UUID town = r.getIdentity().townId();
        var traits = r.getTraitState();
        Entry current = null;
        if (alive && town != null && !r.getIdentity().isForeignVisitor()
                && traits.hasTrait(TraitType.GHOSTWRITER)) {
            int until = traits.isMimicking() ? traits.mimicExpireDay() : Integer.MAX_VALUE;
            current = new Entry(town, r.getName().getString(), until);
        }
        UUID id = r.getUUID();
        if (Objects.equals(members.get(id), current)) return;
        if (current == null) members.remove(id);
        else members.put(id, current);
        setDirty();
    }

    @SubscribeEvent
    public static void leave(EntityLeaveLevelEvent event) {
        if (!(event.getEntity() instanceof Resident r) || !(event.getLevel() instanceof ServerLevel level)) return;
        // 停止追踪时 removalReason 可能尚为空。卸载时 isAlive() 已为假，不能据此误删活人。
        Entity.RemovalReason reason = r.getRemovalReason();
        get(level).remember(r, r.getHealth() > 0 && (reason == null
                || !reason.shouldDestroy() && reason != Entity.RemovalReason.CHANGED_DIMENSION));
    }

    /** 出版时只核对索引中的人。在线本人优先；不因离开追踪范围或区块卸载丢掉署名。 */
    public Map<UUID, String> contributors(ServerLevel level, Resident writer) {
        Map<UUID, String> names = new LinkedHashMap<>();
        UUID town = writer.getIdentity().townId();
        if (town == null || writer.getIdentity().isForeignVisitor()) return names;
        long day = level.getDayTime() / 24000L;
        members.forEach((id, row) -> {
            if (writer.getUUID().equals(id) || !town.equals(row.town()) || day >= row.mimicUntil()) return;
            if (level.getEntity(id) instanceof Resident live) {
                if (live.isAlive() && town.equals(live.getIdentity().townId())
                        && !live.getIdentity().isForeignVisitor()
                        && live.getTraitState().hasTrait(TraitType.GHOSTWRITER)) {
                    names.put(id, live.getName().getString());
                }
            } else {
                names.put(id, row.name());
            }
        });
        return names;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        var rows = new ListTag();
        members.forEach((id, entry) -> {
            var row = new CompoundTag();
            row.putUUID("Resident", id);
            row.putUUID("Town", entry.town());
            row.putString("Name", entry.name());
            if (entry.mimicUntil() != Integer.MAX_VALUE) row.putInt("MimicUntil", entry.mimicUntil());
            rows.add(row);
        });
        tag.put("Members", rows);
        return tag;
    }

    public static SecondAuthors load(CompoundTag tag, HolderLookup.Provider registries) {
        var result = new SecondAuthors();
        for (Tag t : tag.getList("Members", Tag.TAG_COMPOUND)) {
            CompoundTag row = (CompoundTag) t;
            if (row.hasUUID("Resident") && row.hasUUID("Town") && !row.getString("Name").isBlank()) {
                result.members.put(row.getUUID("Resident"), new Entry(row.getUUID("Town"), row.getString("Name"),
                        row.contains("MimicUntil") ? row.getInt("MimicUntil") : Integer.MAX_VALUE));
            }
        }
        return result;
    }
}
