package com.bmf.bmfstown.chronicle;

import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.entity.Resident;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 好友的悼念：镇民去世时，只有他生前的朋友会铭记这件事。
 *
 * <p>由 {@link ChronicleDeaths} 在死亡事件里调用，只写记忆，不挂心情、不出气泡。
 * 送达分两条路：
 * <ul>
 *   <li><b>已加载</b>的同镇活好友当场铭记；跨镇不送，也不替他排队；</li>
 *   <li><b>未加载</b>的好友按 UUID 记在主世界 SavedData（{@link Pending}）里，
 *       等他回到同镇、实体入图（{@link #onFriendJoin}）时领取。全程只用
 *       {@code level.getEntity} 找活体，绝不为了送达强载区块。</li>
 * </ul>
 *
 * <p>同镇判定一律走 {@code identity.townId()}，与 {@link Friendships} 的结友口径一致。
 * 排队按「好友 → 死者」去重：同一对重复上报只留一条，领取后即删，不会重发。
 */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class FriendLosses {

    private static final String NAME = "bmfstown_friend_losses";

    private FriendLosses() {
    }

    /** 一次待送达的悼念：死者、名字、死亡日（世界绝对天数）、当时的同镇。 */
    public record Loss(UUID deceased, String name, long day, UUID town) {
    }

    /**
     * 死亡入口：给死者的每位好友记一条悼念。
     *
     * @param townId 死者所属城镇；好友同镇才送达
     */
    @Occurrence(value = "life.death.losses", topic = "life.death")
    public static void onDeath(ServerLevel level, UUID townId, UUID deceased, String name) {
        if (level == null || townId == null || deceased == null) {
            return;
        }
        String deceasedName = name == null ? "" : name;
        long day = TownCalendar.absoluteDay(level);
        MinecraftServer server = level.getServer();
        Pending pending = Pending.get(level);
        for (UUID friendId : Friendships.get(level).friendsOf(deceased)) {
            if (friendId == null || friendId.equals(deceased)) {
                continue;
            }
            Resident friend = loadedResident(server, friendId);
            if (friend == null) {
                pending.offer(friendId, new Loss(deceased, deceasedName, day, townId));
                continue;
            }
            if (!friend.isAlive() || friend.isRemoved()) {
                continue; // 已加载但不在活体状态：当场送不到，也不留成死账
            }
            if (!townId.equals(friend.getIdentity().townId())) {
                continue; // 好友已搬去别的镇：跨镇别发
            }
            if (friend.getIdentity().isForeignVisitor()) {
                // 眼前的是出访副本，本人还在本镇；排队等本人回镇入图再领
                pending.offer(friendId, new Loss(deceased, deceasedName, day, townId));
                continue;
            }
            rememberLoss(friend, deceased, deceasedName, day);
            pending.remove(friendId, deceased);
        }
    }

    /** 服务端实体入图：回到同镇的好友领取积压的悼念。 */
    @SubscribeEvent
    public static void onFriendJoin(EntityJoinLevelEvent event) {
        if (event.getLevel() instanceof ServerLevel level && event.getEntity() instanceof Resident friend) {
            claim(level, friend);
        }
    }

    /**
     * 领取某位好友的全部待送达悼念。
     *
     * <p>同镇的送达并删除；已搬去别的镇的丢弃（跨镇别发）；出访副本不领，
     * 留给本人。返回本次从队列领取的条数；相同事实已铭记时，不表示新增了记忆。
     */
    @Occurrence(value = "life.loss.claim", topic = "life.death", resumes = "life.death.losses")
    public static int claim(ServerLevel level, Resident friend) {
        if (level == null || friend == null || !friend.isAlive() || friend.isRemoved()) {
            return 0;
        }
        if (friend.getIdentity().isForeignVisitor()) {
            return 0; // 访客副本不是本人，等本人回镇
        }
        UUID townId = friend.getIdentity().townId();
        if (townId == null) {
            return 0; // 无镇不送；排队保留，等他重新入镇
        }
        List<Loss> losses = Pending.get(level).drain(friend.getUUID(), townId);
        for (Loss loss : losses) {
            rememberLoss(friend, loss.deceased(), loss.name(), loss.day());
        }
        return losses.size();
    }

    /** 即时与延迟送达共用同一事实键。按获知日铭记，同时保存实际死亡日。 */
    private static void rememberLoss(Resident friend, UUID deceased, String name, long day) {
        if (friend.level() instanceof ServerLevel level) {
            long learned = TownCalendar.absoluteDay(level);
            friend.getMemoryState().remember("loss:" + deceased, learned, "好友「" + name + "」去世了。", day);
        }
    }

    /** 在所有已加载维度里找活体，不做任何区块加载。 */
    private static Resident loadedResident(MinecraftServer server, UUID id) {
        for (ServerLevel level : server.getAllLevels()) {
            if (level.getEntity(id) instanceof Resident resident) {
                return resident;
            }
        }
        return null;
    }

    // ==========================================================
    //  仅 GameTest：查询与存读往返
    // ==========================================================

    /** 仅 GameTest：某位好友当前的排队条数。 */
    public static int testOnlyPendingCount(ServerLevel level, UUID friend) {
        return Pending.get(level).count(friend);
    }

    /** 仅 GameTest：排队走一遍 NBT 存读后仍然命中（模拟读档）。 */
    public static boolean testOnlyHasPendingAfterReload(ServerLevel level, UUID friend, UUID deceased) {
        ServerLevel overworld = level.getServer().overworld();
        HolderLookup.Provider registries = overworld.registryAccess();
        Pending live = Pending.get(level);
        Pending reloaded = Pending.load(live.save(new CompoundTag(), registries), registries);
        return reloaded.has(friend, deceased);
    }

    // ==========================================================
    //  待送达（主世界 SavedData，按好友索引）
    // ==========================================================

    private static final class Pending extends SavedData {

        /** 好友 → 死者 → 悼念。内层保序，按死亡先后送达。 */
        private final Map<UUID, Map<UUID, Loss>> byFriend = new HashMap<>();

        private static Pending get(ServerLevel level) {
            return level.getServer().overworld().getDataStorage().computeIfAbsent(
                    new SavedData.Factory<>(Pending::new, Pending::load), NAME);
        }

        /** 同一好友同一死者只留一条；返回是否新入账。 */
        private boolean offer(UUID friend, Loss loss) {
            if (friend == null || loss == null || friend.equals(loss.deceased())) {
                return false;
            }
            Map<UUID, Loss> losses = this.byFriend.computeIfAbsent(friend, k -> new LinkedHashMap<>());
            if (losses.containsKey(loss.deceased())) {
                return false;
            }
            losses.put(loss.deceased(), loss);
            this.setDirty();
            return true;
        }

        private void remove(UUID friend, UUID deceased) {
            Map<UUID, Loss> losses = this.byFriend.get(friend);
            if (losses != null && losses.remove(deceased) != null) {
                if (losses.isEmpty()) {
                    this.byFriend.remove(friend);
                }
                this.setDirty();
            }
        }

        /**
         * 取出该好友可送达的悼念：同镇送达并删除，异镇直接丢弃；无镇时保留。
         */
        private List<Loss> drain(UUID friend, UUID townId) {
            Map<UUID, Loss> losses = this.byFriend.get(friend);
            if (losses == null || townId == null) {
                return List.of();
            }
            List<Loss> out = new ArrayList<>();
            boolean changed = false;
            Iterator<Map.Entry<UUID, Loss>> it = losses.entrySet().iterator();
            while (it.hasNext()) {
                Loss loss = it.next().getValue();
                if (townId.equals(loss.town())) {
                    out.add(loss);
                    it.remove();
                    changed = true;
                } else {
                    it.remove(); // 已搬去别的镇：跨镇别发，也不留成死账
                    changed = true;
                }
            }
            if (losses.isEmpty()) {
                this.byFriend.remove(friend);
            }
            if (changed) {
                this.setDirty();
            }
            return out;
        }

        private int count(UUID friend) {
            Map<UUID, Loss> losses = friend == null ? null : this.byFriend.get(friend);
            return losses == null ? 0 : losses.size();
        }

        private boolean has(UUID friend, UUID deceased) {
            Map<UUID, Loss> losses = friend == null ? null : this.byFriend.get(friend);
            return losses != null && losses.containsKey(deceased);
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            ListTag friends = new ListTag();
            for (Map.Entry<UUID, Map<UUID, Loss>> entry : this.byFriend.entrySet()) {
                CompoundTag row = new CompoundTag();
                row.putUUID("Friend", entry.getKey());
                ListTag losses = new ListTag();
                for (Loss loss : entry.getValue().values()) {
                    CompoundTag t = new CompoundTag();
                    t.putUUID("Deceased", loss.deceased());
                    t.putString("Name", loss.name());
                    t.putLong("Day", loss.day());
                    t.putUUID("Town", loss.town());
                    losses.add(t);
                }
                row.put("Losses", losses);
                friends.add(row);
            }
            tag.put("Friends", friends);
            return tag;
        }

        private static Pending load(CompoundTag tag, HolderLookup.Provider registries) {
            Pending data = new Pending();
            for (Tag element : tag.getList("Friends", Tag.TAG_COMPOUND)) {
                CompoundTag row = (CompoundTag) element;
                if (!row.hasUUID("Friend")) {
                    continue;
                }
                UUID friend = row.getUUID("Friend");
                for (Tag lossTag : row.getList("Losses", Tag.TAG_COMPOUND)) {
                    CompoundTag t = (CompoundTag) lossTag;
                    if (!t.hasUUID("Deceased") || !t.hasUUID("Town")) {
                        continue;
                    }
                    UUID deceased = t.getUUID("Deceased");
                    if (deceased.equals(friend)) {
                        continue;
                    }
                    data.byFriend.computeIfAbsent(friend, k -> new LinkedHashMap<>())
                            .putIfAbsent(deceased, new Loss(deceased,
                                    t.getString("Name"), t.getLong("Day"), t.getUUID("Town")));
                }
            }
            return data;
        }
    }
}
