package com.bmf.bmfstown.notice;

import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

/**
 * 城镇通知的统一写入、校验与同步入口。业务成功入口判定后调用这里；
 * 城镇事件按事件所属城镇的成员 UUID 分发，不看距离、维度、在场或在线。
 */
public final class NoticeCenter {
    private NoticeCenter() {}

    // ---------------- 听众 ----------------

    /** 同维度球形范围玩家：仅用于无城镇归属的个人安危等现场事件，不用于城镇通知。 */
    public static List<ServerPlayer> nearby(ServerLevel level, double x, double y, double z, double radius) {
        List<ServerPlayer> out = new ArrayList<>();
        double r2 = radius * radius;
        for (ServerPlayer p : level.players()) {
            if (p.isSpectator()) continue;
            if (p.distanceToSqr(x, y, z) <= r2) out.add(p);
        }
        return out;
    }

    public static List<ServerPlayer> allPlayers(ServerLevel level) {
        List<ServerPlayer> out = new ArrayList<>();
        for (ServerLevel dim : level.getServer().getAllLevels()) {
            for (ServerPlayer p : dim.players()) {
                if (!p.isSpectator()) out.add(p);
            }
        }
        return dedupe(out);
    }

    private static List<ServerPlayer> dedupe(Collection<ServerPlayer> players) {
        return new ArrayList<>(new LinkedHashSet<>(players));
    }

    // ---------------- 事件 ----------------

    /**
     * 一次已发生的事件为每个接收者各记一条历史记录。
     * @param scopeTown 非空表示城镇范围记录，同步时按当前成员或实际在镇重新校验权限。
     */
    public static NoticeRecord event(ServerLevel level, Collection<ServerPlayer> recipients, NoticeCategory category,
                                     NoticeNode text, @Nullable NoticeNode extra, @Nullable UUID scopeTown) {
        return event(level, recipients, category, text, extra, scopeTown, false);
    }

    /** 全服世界事件（历法等）：不依赖城镇权限，对所有在线玩家可见。 */
    public static NoticeRecord worldEvent(ServerLevel level, Collection<ServerPlayer> recipients,
                                          NoticeCategory category, NoticeNode text, @Nullable NoticeNode extra) {
        return event(level, recipients, category, text, extra, null, true);
    }

    private static NoticeRecord event(ServerLevel level, Collection<ServerPlayer> recipients, NoticeCategory category,
                                      NoticeNode text, @Nullable NoticeNode extra, @Nullable UUID scopeTown,
                                      boolean serverScope) {
        if (recipients == null || recipients.isEmpty() || category == null) {
            NoticeRecord empty = new NoticeRecord(0, category == null ? NoticeCategory.CALENDAR : category,
                    text == null ? NoticeNode.empty() : text, extra);
            empty.setRead(true);
            return empty;
        }
        NoticeStore store = NoticeStore.get(level);
        long id = store.allocateId();
        NoticeNode date = dateAt(level);
        NoticeRecord first = null;
        for (ServerPlayer p : recipients) {
            if (p == null) continue;
            NoticeStore.PlayerNotices pn = store.player(p.getUUID());
            NoticeRecord r = new NoticeRecord(id, category, text == null ? NoticeNode.empty() : text, extra);
            r.scopeTown = scopeTown;
            r.setServerScope(serverScope);
            r.stamp(level.getDayTime());
            r.setDate(date);
            pn.addEvent(r);
            if (first == null) first = r;
        }
        store.setDirty();
        NoticePackets.sendPendingSoon();
        return first == null ? new NoticeRecord(0, category, NoticeNode.empty(), NoticeNode.empty()) : first;
    }

    // ---------------- 直接投递 ----------------

    /** 为指定玩家（可离线）写入一条事件记录，重登后按权限校验后可见。 */
    public static NoticeRecord eventTo(ServerLevel level, UUID recipient, NoticeCategory category,
                                       NoticeNode text, @Nullable NoticeNode extra, @Nullable UUID scopeTown) {
        if (recipient == null || category == null) {
            return new NoticeRecord(0, category == null ? NoticeCategory.CALENDAR : category,
                    text == null ? NoticeNode.empty() : text, extra);
        }
        NoticeStore store = NoticeStore.get(level);
        long id = store.allocateId();
        NoticeRecord r = new NoticeRecord(id, category, text == null ? NoticeNode.empty() : text, extra);
        r.scopeTown = scopeTown;
        r.stamp(level.getDayTime());
        r.setDate(dateAt(level));
        store.player(recipient).addEvent(r);
        store.setDirty();
        NoticePackets.sendPendingSoon();
        return r;
    }

    /**
     * 城镇事件：以事件所属城镇的成员 UUID 为依据分发一次，每人各记一条历史。
     * 不限制距离、维度与在线状态：离线成员写入各自存档，上线后按权限读取；
     * 镇域内的非成员、旁观者与假人不收。城镇正常加载时即使现场无人也照常记录。
     */
    public static NoticeRecord townEvent(ServerLevel level, Town town, NoticeCategory category,
                                         NoticeNode text, @Nullable NoticeNode extra) {
        return townEvent(level, town, category, text, extra, town == null ? null : town.id());
    }

    /** scopeTown 显式版本：默认与所属城镇一致，特殊归属由来源说明。 */
    public static NoticeRecord townEvent(ServerLevel level, Town town, NoticeCategory category,
                                         NoticeNode text, @Nullable NoticeNode extra, @Nullable UUID scopeTown) {
        return townEventForMembers(level, town, town == null ? List.of() : town.members().keySet(),
                category, text, extra, scopeTown);
    }

    /** 按给定成员子集分发（子集必须都是该镇成员）；用于按权限拆分附加信息时保证每人仍只一条。 */
    public static NoticeRecord townEventForMembers(ServerLevel level, Town town, Collection<UUID> members,
                                                   NoticeCategory category, NoticeNode text,
                                                   @Nullable NoticeNode extra) {
        return townEventForMembers(level, town, members, category, text, extra, town == null ? null : town.id());
    }

    public static NoticeRecord townEventForMembers(ServerLevel level, Town town, Collection<UUID> members,
                                                   NoticeCategory category, NoticeNode text,
                                                   @Nullable NoticeNode extra, @Nullable UUID scopeTown) {
        if (level == null || town == null || category == null || members == null || members.isEmpty()) {
            return new NoticeRecord(0, category == null ? NoticeCategory.CALENDAR : category,
                    text == null ? NoticeNode.empty() : text, extra);
        }
        NoticeStore store = NoticeStore.get(level);
        long id = store.allocateId();
        NoticeNode date = dateAt(level);
        NoticeRecord first = null;
        for (UUID member : members) {
            if (member == null || !town.members().containsKey(member)) continue;
            NoticeRecord r = new NoticeRecord(id, category, text == null ? NoticeNode.empty() : text, extra);
            r.scopeTown = scopeTown;
            r.stamp(level.getDayTime());
            r.setDate(date);
            store.player(member).addEvent(r);
            if (first == null) first = r;
        }
        store.setDirty();
        NoticePackets.sendPendingSoon();
        return first;
    }

    /** 目标离开/死亡/拆除：旧记录保留可见文字，但链接原位标记为不可操作。 */
    public static void staleTarget(ServerLevel level, UUID target) {
        if (target == null) return;
        NoticeStore store = NoticeStore.get(level);
        if (store.markStale(target) > 0) {
            store.setDirty();
            NoticePackets.sendPendingSoon();
        }
    }

    // ---------------- 读取与权限 ----------------

    /** 读时按成员关系复核：退镇或非成员不能靠站回镇域读取历史。 */
    public static boolean visible(NoticeRecord record, ServerPlayer player) {
        if (record == null || player == null) return false;
        if (record.serverScope()) return true;
        if (record.scopeTown == null) return true;
        Town town = TownSaveData.get(player.serverLevel()).findTown(record.scopeTown);
        return town != null && town.members().containsKey(player.getUUID());
    }

    public static List<NoticeRecord> visibleRecords(ServerPlayer player) {
        NoticeStore store = NoticeStore.get(player.serverLevel());
        NoticeStore.PlayerNotices pn = store.peek(player.getUUID());
        if (pn == null) return List.of();
        List<NoticeRecord> out = new ArrayList<>();
        for (NoticeRecord r : pn.allRecords()) {
            if (visible(r, player)) out.add(r.copy());
        }
        return out;
    }

    /** 记录创建时的历法日期节点，客户端按语言展开。 */
    static NoticeNode dateAt(ServerLevel level) {
        TownCalendar.CalendarDate d = TownCalendar.get(level).today(level);
        return NoticeNode.trans("notice.bmfstown.time.date", d.year(), d.month(), d.day());
    }

    public static Component simple(String key) {
        return Component.translatable(key);
    }

    // ---------------- 同步 ----------------

    // 比较真实成员集合，而非历史 ID；同数量换镇也要清除旧镇记录。
    private static boolean membershipChanged(NoticeStore.PlayerNotices pn, UUID player, List<Town> towns) {
        int count = 0;
        for (Town town : towns) {
            if (!town.members().containsKey(player)) continue;
            if (!pn.syncedTowns.contains(town.id())) return true;
            count++;
        }
        return count != pn.syncedTowns.size();
    }

    public static void flush(MinecraftServer server) {
        var players = server.getPlayerList().getPlayers();
        if (players.isEmpty()) return;
        NoticeStore store = NoticeStore.get(server.overworld());
        List<Town> towns = TownSaveData.get(server.overworld()).allTowns();
        for (ServerPlayer p : players) {
            NoticeStore.PlayerNotices pn = store.peek(p.getUUID());
            if (pn == null) continue;
            boolean full = pn.pendingFull() || membershipChanged(pn, p.getUUID(), towns);
            if (full) {
                List<NoticeRecord> records = new ArrayList<>();
                for (NoticeRecord r : pn.allRecords()) if (visible(r, p)) records.add(r.copy());
                NoticePackets.sendDelta(p, pn.revision(), true, records, List.of());
                pn.clearPending();
                pn.syncedTowns.clear();
                for (Town town : towns) {
                    if (town.members().containsKey(p.getUUID())) pn.syncedTowns.add(town.id());
                }
            } else if (!pn.pendingUpserts().isEmpty() || !pn.pendingRemoved().isEmpty()) {
                List<NoticeRecord> upserts = new ArrayList<>();
                List<Long> removed = new ArrayList<>(pn.pendingRemoved());
                for (Long id : pn.pendingUpserts()) {
                    NoticeRecord r = pn.find(id);
                    if (r != null && visible(r, p)) upserts.add(r.copy());
                    else removed.add(id);
                }
                NoticePackets.sendDelta(p, pn.revision(), false, upserts, removed);
                pn.clearPending();
            }
        }
    }

    /** 请求重发全量同步（登录、主动请求）。 */
    public static void requestFull(ServerPlayer player) {
        NoticeStore store = NoticeStore.get(player.serverLevel());
        store.player(player.getUUID()).requireFull();
        NoticePackets.sendPendingSoon();
    }

    public static void markRead(ServerPlayer player, long id, long revision) {
        NoticeStore.PlayerNotices pn = NoticeStore.get(player.serverLevel()).peek(player.getUUID());
        if (pn == null) return;
        if (revision > pn.revision()) return;
        markReadNow(player, id);
    }

    /** 服务端已确认的点击（例如打开链接）直接标已读，不依赖客户端携带的同步版本。 */
    public static void markReadNow(ServerPlayer player, long id) {
        if (player == null || id <= 0) return;
        NoticeStore store = NoticeStore.get(player.serverLevel());
        NoticeStore.PlayerNotices pn = store.peek(player.getUUID());
        if (pn == null) return;
        NoticeRecord r = pn.find(id);
        if (r == null || !visible(r, player)) return;
        if (pn.markRead(id)) {
            store.setDirty();
            NoticePackets.sendPendingSoon();
        }
    }

    public static void markAllRead(ServerPlayer player, long revision) {
        NoticeStore store = NoticeStore.get(player.serverLevel());
        NoticeStore.PlayerNotices pn = store.peek(player.getUUID());
        if (pn == null) return;
        if (revision > pn.revision()) return;
        int changed = 0;
        for (NoticeRecord r : pn.allRecords()) {
            if (!visible(r, player)) continue;
            if (!r.read()) {
                pn.markRead(r.id);
                changed++;
            }
        }
        if (changed > 0) {
            store.setDirty();
            NoticePackets.sendPendingSoon();
        }
    }
}
