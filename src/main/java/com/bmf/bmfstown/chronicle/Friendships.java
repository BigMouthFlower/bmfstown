package com.bmf.bmfstown.chronicle;

import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.entity.Resident;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.UUID;

/**
 * 同镇朋友账本：只记真正发生过的一对一回应，按排序后的 UUID 对稀疏存放。
 *
 * <p>一次交流必须由发起者成功发言、且被选中的伙伴在后续轮次也真实成功发言才入账。
 * 同一对每天最多入账一次；跨多日、双方都主动发起过，才转为朋友。
 * 关系不随时间衰减，也不限制朋友人数。
 */
public final class Friendships extends SavedData {
    private static final String NAME = "bmfstown_friendships";

    /** 至少跨过这么多个不同日子，且双方都主动发起过，才结友。 */
    public static final int FRIEND_DAYS = 3;

    private final NavigableMap<Pair, Bond> bonds = new TreeMap<>();

    /** 无序 UUID 对，构造时统一成 low &lt; high，保证同一对共享一个关系。 */
    public record Pair(UUID low, UUID high) implements Comparable<Pair> {
        public Pair {
            if (low == null || high == null || low.equals(high)) {
                throw new IllegalArgumentException("friendship pair needs two different residents");
            }
            if (low.compareTo(high) > 0) {
                UUID swap = low;
                low = high;
                high = swap;
            }
        }

        public static Pair of(UUID first, UUID second) {
            return new Pair(first, second);
        }

        public boolean contains(UUID id) {
            return this.low.equals(id) || this.high.equals(id);
        }

        @Override
        public int compareTo(Pair other) {
            int byLow = this.low.compareTo(other.low);
            return byLow != 0 ? byLow : this.high.compareTo(other.high);
        }
    }

    /** 对外只读查询结果。 */
    public record Snapshot(int days, long firstDay, long lastDay,
                           boolean lowInitiated, boolean highInitiated, boolean friends) {
        public boolean bothInitiated() {
            return this.lowInitiated && this.highInitiated;
        }
    }

    private static final class Bond {
        int days;
        long firstDay;
        long lastDay;
        boolean lowInitiated;
        boolean highInitiated;
        boolean friends;
    }

    public static Friendships get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(Friendships::new, Friendships::load), NAME);
    }

    /**
     * 记一次已完成的交流：发起者先成功发言，伙伴随后真实回应。
     * 同一天（或时间回拨后的更早日期）对同一对不再入账，防止单日刷关系。
     *
     * @return 本次是否真正推进了关系
     */
    @Occurrence(value = "social.exchange.day", topic = "social.exchange")
    public boolean record(ServerLevel level, Resident initiator, Resident responder, long day) {
        if (initiator == null || responder == null || initiator.getUUID().equals(responder.getUUID())
                || initiator.getIdentity().townId() == null
                || !initiator.getIdentity().townId().equals(responder.getIdentity().townId())
                || initiator.getIdentity().isForeignVisitor() || responder.getIdentity().isForeignVisitor()) {
            return false;
        }
        Pair pair = Pair.of(initiator.getUUID(), responder.getUUID());
        Bond bond = this.bonds.get(pair);
        if (bond == null) {
            bond = firstMeeting(level, pair, initiator, responder, day);
        }
        if (bond.friends || day <= bond.lastDay) {
            return false;
        }
        bond.days++;
        bond.lastDay = day;
        if (initiator.getUUID().equals(pair.low())) {
            bond.lowInitiated = true;
        } else {
            bond.highInitiated = true;
        }
        if (bond.days >= FRIEND_DAYS && bond.lowInitiated && bond.highInitiated) {
            becomeFriends(level, bond, initiator, responder);
        } else {
            this.setDirty();
        }
        return true;
    }

    /** 初识先建立双方唯一关系并落下纪事，首个有效交流日随后由 record 结算。 */
    @Occurrence(value = "social.first.meeting", topic = "social.exchange")
    private Bond firstMeeting(ServerLevel level, Pair pair, Resident a, Resident b, long day) {
        Bond bond = new Bond();
        bond.firstDay = day;
        bond.lastDay = Long.MIN_VALUE;
        this.bonds.put(pair, bond);
        Milestones.social(level, a, b, false);
        return bond;
    }

    /** 只在本次交流刚好跨过结友条件时调用；先提交关系，再记录与公告。 */
    @Occurrence(value = "social.friendship", topic = "social.exchange")
    private void becomeFriends(ServerLevel level, Bond bond, Resident a, Resident b) {
        bond.friends = true;
        this.setDirty();
        Milestones.social(level, a, b, true);
    }

    /** 关系快照；从未交流过返回 null。 */
    public Snapshot bond(UUID first, UUID second) {
        if (first == null || second == null || first.equals(second)) {
            return null;
        }
        Bond bond = this.bonds.get(Pair.of(first, second));
        return bond == null ? null : new Snapshot(bond.days, bond.firstDay, bond.lastDay,
                bond.lowInitiated, bond.highInitiated, bond.friends);
    }

    public boolean hasMet(UUID first, UUID second) {
        return bond(first, second) != null;
    }

    public int days(UUID first, UUID second) {
        Snapshot snapshot = bond(first, second);
        return snapshot == null ? 0 : snapshot.days();
    }

    public boolean areFriends(UUID first, UUID second) {
        Snapshot snapshot = bond(first, second);
        return snapshot != null && snapshot.friends();
    }

    /** 某人的朋友数；不设上限。 */
    public java.util.List<UUID> friendsOf(UUID resident) {
        return bonds.entrySet().stream()
                .filter(e -> e.getValue().friends && e.getKey().contains(resident))
                .map(e -> e.getKey().low().equals(resident) ? e.getKey().high() : e.getKey().low())
                .toList();
    }

    public int friendCount(UUID resident) {
        int count = 0;
        for (var entry : this.bonds.entrySet()) {
            if (entry.getValue().friends && entry.getKey().contains(resident)) {
                count++;
            }
        }
        return count;
    }

    @Override
    public CompoundTag save(CompoundTag root, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        this.bonds.forEach((pair, bond) -> {
            CompoundTag entry = new CompoundTag();
            entry.putUUID("Low", pair.low());
            entry.putUUID("High", pair.high());
            entry.putInt("Days", bond.days);
            entry.putLong("FirstDay", bond.firstDay);
            entry.putLong("LastDay", bond.lastDay);
            entry.putBoolean("LowInitiated", bond.lowInitiated);
            entry.putBoolean("HighInitiated", bond.highInitiated);
            entry.putBoolean("Friends", bond.friends);
            list.add(entry);
        });
        root.put("Bonds", list);
        return root;
    }

    public static Friendships load(CompoundTag root, HolderLookup.Provider registries) {
        Friendships data = new Friendships();
        for (Tag element : root.getList("Bonds", Tag.TAG_COMPOUND)) {
            CompoundTag entry = (CompoundTag) element;
            if (!entry.hasUUID("Low") || !entry.hasUUID("High")) {
                continue;
            }
            UUID low = entry.getUUID("Low");
            UUID high = entry.getUUID("High");
            if (low.equals(high)) {
                continue;
            }
            Pair pair;
            try {
                pair = Pair.of(low, high);
            } catch (IllegalArgumentException ignored) {
                continue;
            }
            Bond bond = new Bond();
            bond.days = Math.max(0, entry.getInt("Days"));
            bond.firstDay = entry.getLong("FirstDay");
            bond.lastDay = entry.getLong("LastDay");
            bond.lowInitiated = entry.getBoolean("LowInitiated");
            bond.highInitiated = entry.getBoolean("HighInitiated");
            bond.friends = entry.getBoolean("Friends");
            if (bond.days > 0 || bond.friends) {
                data.bonds.put(pair, bond);
            }
        }
        return data;
    }
}
