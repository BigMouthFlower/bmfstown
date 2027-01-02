package com.bmf.bmfstown.client.notice;

import com.bmf.bmfstown.client.DiplomacyScreen;
import com.bmf.bmfstown.client.GuideClient;
import com.bmf.bmfstown.client.NoticeWaypoint;
import com.bmf.bmfstown.client.NoticeScreen;
import com.bmf.bmfstown.client.TownHandbookClient;
import com.bmf.bmfstown.client.TownProductionScreen;
import com.bmf.bmfstown.network.ModNetworking;
import com.bmf.bmfstown.notice.NoticeCategory;
import com.bmf.bmfstown.notice.NoticeNode;
import com.bmf.bmfstown.notice.NoticePackets;
import com.bmf.bmfstown.notice.NoticeRecord;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.client.gui.screens.Screen;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** 客户端只读通知快照。服务端按修订号下发全量或增量，客户端不写业务状态。 */
public final class ClientNotices {
    private ClientNotices() {}

    private static final Map<Long, NoticeRecord> RECORDS = new LinkedHashMap<>();
    private static final Map<Long, NoticeRecord> STAGING = new LinkedHashMap<>();
    private static long revision = -1;
    private static long stagingRevision = -1;
    private static long version;
    private static boolean resetting;
    private static long lastActivateId = -1;
    private static int lastActivateArg = -1;
    private static long lastFeedbackAt;

    public static long version() { return version; }
    public static long revision() { return revision; }

    public static void receive(NoticePackets.SyncPayload p) {
        if (p.reset()) {
            if (p.revision() < revision) return;
            STAGING.clear();
            stagingRevision = p.revision();
            for (NoticeRecord r : p.upserts()) STAGING.put(r.id, r);
            for (Long id : p.removed()) STAGING.remove(id);
            resetting = true;
            if (p.last()) commit(p.revision());
            return;
        }
        if (resetting) {
            // 多包全量同步的后续分包只有首包带 reset 标记，按同一修订号续接暂存区。
            if (p.revision() != stagingRevision) return;
            for (NoticeRecord r : p.upserts()) STAGING.put(r.id, r);
            for (Long id : p.removed()) STAGING.remove(id);
            if (p.last()) commit(p.revision());
            return;
        }
        if (p.revision() < revision) return;
        boolean changed = false;
        for (Long id : p.removed()) if (RECORDS.remove(id) != null) changed = true;
        for (NoticeRecord r : p.upserts()) {
            NoticeRecord old = RECORDS.put(r.id, r);
            if (!same(old, r)) changed = true;
        }
        if (revision != p.revision()) changed = true;
        revision = p.revision();
        if (changed) version++;
    }

    private static void commit(long rev) {
        boolean changed = rev != revision || RECORDS.size() != STAGING.size();
        if (!changed) {
            for (Map.Entry<Long, NoticeRecord> e : STAGING.entrySet()) {
                if (!same(RECORDS.get(e.getKey()), e.getValue())) {
                    changed = true;
                    break;
                }
            }
        }
        RECORDS.clear();
        RECORDS.putAll(STAGING);
        STAGING.clear();
        resetting = false;
        revision = rev;
        if (changed) version++;
    }

    private static boolean same(NoticeRecord a, NoticeRecord b) {
        if (a == null || b == null) return a == b;
        return Objects.equals(a.save().toString(), b.save().toString());
    }

    public static void clear() {
        RECORDS.clear();
        STAGING.clear();
        revision = -1;
        stagingRevision = -1;
        resetting = false;
        lastActivateId = -1;
        lastActivateArg = -1;
        pendingOpen = null;
        clearResidentNoticeReturn();
        version++;
        NoticeScreen.resetRestore();
    }

    public static NoticeRecord find(long id) {
        return RECORDS.get(id);
    }

    public static List<NoticeRecord> sorted(NoticeCategory filter) {
        List<NoticeRecord> out = new ArrayList<>(RECORDS.size());
        for (NoticeRecord r : RECORDS.values()) {
            if (filter == null || r.category == filter) out.add(r);
        }
        out.sort(Comparator.comparingLong((NoticeRecord r) -> r.id).reversed());
        return out;
    }

    public static int unreadTotal() {
        int n = 0;
        for (NoticeRecord r : RECORDS.values()) if (!r.read()) n++;
        return n;
    }

    public static int unreadIn(NoticeCategory category) {
        if (category == null) return unreadTotal();
        int n = 0;
        for (NoticeRecord r : RECORDS.values()) if (r.category == category && !r.read()) n++;
        return n;
    }

    public static void requestFull() {
        PacketDistributor.sendToServer(new NoticePackets.RequestPayload());
    }

    public static void markRead(NoticeRecord record) {
        if (record == null || record.read()) return;
        PacketDistributor.sendToServer(new NoticePackets.MarkReadPayload(record.id, revision));
    }

    public static void markAllRead() {
        PacketDistributor.sendToServer(new NoticePackets.MarkAllPayload(revision));
    }

    public static void activate(long noticeId, int argIndex) {
        lastActivateId = noticeId;
        lastActivateArg = argIndex;
        // 镇民档案由服务端开容器屏：先记下通知屏返回目标，关闭档案时回到通知屏。
        NoticeRecord rec = RECORDS.get(noticeId);
        NoticeNode link = rec == null ? null : linkAt(rec.text, argIndex);
        if (link != null && link.linkType() == NoticeNode.LinkType.RESIDENT
                && Minecraft.getInstance().screen instanceof NoticeScreen ns) {
            ns.saveRestore();
            residentNoticeReturn = true;
            residentNoticeBack = ns.returnTo();
        } else {
            clearResidentNoticeReturn();
        }
        PacketDistributor.sendToServer(new NoticePackets.ActivatePayload(noticeId, argIndex));
    }

    private static boolean residentNoticeReturn;
    private static Screen residentNoticeBack;

    /** 镇民档案是否由通知链接打开（关闭时回通知屏而非直接回游戏）。 */
    public static boolean hasResidentNoticeReturn() { return residentNoticeReturn; }

    public static Screen takeResidentNoticeReturn() {
        Screen back = residentNoticeBack;
        clearResidentNoticeReturn();
        return back;
    }

    /** 其它入口（右键、手册、选人页）打开镇民档案时清掉残留的通知返回目标。 */
    public static void clearResidentNoticeReturn() {
        residentNoticeReturn = false;
        residentNoticeBack = null;
    }

    public static void receiveFeedback(NoticePackets.FeedbackPayload p) {
        var mc = Minecraft.getInstance();
        if (mc.player == null) return;
        if (!p.ok()) {
            showMessage(p.message() != null ? p.message()
                    : NoticeNode.trans("notice.bmfstown.action.unavailable"));
            return;
        }
        if (p.waypoint() != null) {
            Screen back = null;
            boolean restore = false;
            if (mc.screen instanceof NoticeScreen ns) {
                back = ns.returnTo();
                restore = true;
                ns.saveRestore();
            }
            NoticeWaypoint.start(p.waypoint(), p.noticeId(), p.argIndex(), back, restore);
            return;
        }
        if (p.message() != null && !p.message().isEmpty()) {
            showMessage(p.message());
            return;
        }
        NoticeRecord rec = RECORDS.get(p.noticeId());
        if (rec == null) return;
        NoticeNode link = linkAt(rec.text, p.argIndex());
        if (link == null) return;
        if (link.linkType() == NoticeNode.LinkType.KNOWLEDGE) {
            String entryId = link.extra();
            if (entryId == null || entryId.isEmpty()) return;
            GuideClient.open(entryId, mc.screen);
        } else if (link.linkType() == NoticeNode.LinkType.TOWN) {
            openTown(mc, link);
        } else if (link.linkType() == NoticeNode.LinkType.ORDER) {
            TownProductionScreen.openFromNotice(link.refB(), link.refA());
        } else if (link.linkType() == NoticeNode.LinkType.FOREIGN) {
            openForeign(mc, link);
        }
    }

    private record PendingOpen(UUID hostTown, UUID factionId, String factionName, Screen noticeBack) {}
    private static PendingOpen pendingOpen;

    private static TownHandbookClient.TownView hostView(UUID id) {
        if (id == null) return null;
        for (TownHandbookClient.TownView view : TownHandbookClient.towns()) {
            if (view.id().equals(id)) return view;
        }
        return null;
    }

    /** 离开通知屏前保存筛选与滚动位置，返回时构造的新通知屏据此恢复。 */
    private static Screen saveNoticeRestore(Screen notice) {
        Screen back = null;
        if (notice instanceof NoticeScreen ns) {
            ns.saveRestore();
            back = ns.returnTo();
        }
        return back;
    }

    private static void openTown(Minecraft mc, NoticeNode link) {
        var view = hostView(link.refA());
        if (view != null) {
            if (mc.screen instanceof NoticeScreen) {
                DiplomacyScreen.openFromNotice(view, null, null, saveNoticeRestore(mc.screen));
            } else {
                mc.setScreen(new DiplomacyScreen(view, null));
            }
            return;
        }
        if (mc.screen instanceof NoticeScreen) {
            pendingOpen = new PendingOpen(link.refA(), null, null, saveNoticeRestore(mc.screen));
        }
        PacketDistributor.sendToServer(new ModNetworking.HandbookRequestPayload());
        showMessage(NoticeNode.trans("notice.bmfstown.action.town_sync_needed"));
    }

    private static void openForeign(Minecraft mc, NoticeNode link) {
        var view = hostView(link.refB());
        if (view != null) {
            if (mc.screen instanceof NoticeScreen) {
                DiplomacyScreen.openFromNotice(view, link.refA(), link.text(), saveNoticeRestore(mc.screen));
            } else {
                mc.setScreen(new DiplomacyScreen(view, null));
            }
            return;
        }
        if (mc.screen instanceof NoticeScreen) {
            pendingOpen = new PendingOpen(link.refB(), link.refA(), link.text(), saveNoticeRestore(mc.screen));
        }
        PacketDistributor.sendToServer(new ModNetworking.HandbookRequestPayload());
        showMessage(NoticeNode.trans("notice.bmfstown.action.town_sync_needed"));
    }

    /** 城镇档案同步完成后，自动打开等待中的城镇或外镇档案目标。 */
    public static void onTownsSynced() {
        PendingOpen pending = pendingOpen;
        if (pending == null) return;
        pendingOpen = null;
        var mc = Minecraft.getInstance();
        if (!(mc.screen instanceof NoticeScreen)) return;
        var view = hostView(pending.hostTown());
        if (view == null) return;
        DiplomacyScreen.openFromNotice(view, pending.factionId(), pending.factionName(), pending.noticeBack());
    }

    private static void showMessage(NoticeNode node) {
        var mc = Minecraft.getInstance();
        if (mc.gui == null) return;
        long now = System.currentTimeMillis();
        if (now - lastFeedbackAt < 120L) return;
        lastFeedbackAt = now;
        mc.gui.setOverlayMessage(component(node), false);
    }

    public static NoticeNode linkAt(NoticeNode root, int index) {
        if (root == null || index < 0) return null;
        int[] counter = {0};
        return findLink(root, index, counter);
    }

    private static NoticeNode findLink(NoticeNode node, int index, int[] counter) {
        if (node == null) return null;
        if (node.isLink()) {
            if (counter[0] == index) return node;
            counter[0]++;
            return null;
        }
        for (NoticeNode child : node.children()) {
            NoticeNode hit = findLink(child, index, counter);
            if (hit != null) return hit;
        }
        return null;
    }

    public static String linkLabel(NoticeNode link) {
        if (link == null) return "";
        if (!link.key().isEmpty()) return I18n.get(link.key());
        return link.text();
    }

    public static Component component(NoticeNode node) {
        if (node == null) return Component.empty();
        return switch (node.kind()) {
            case TEXT -> Component.literal(node.text());
            case LINK -> linkComponent(node);
            case TRANS -> {
                Object[] args = new Object[node.children().size()];
                for (int i = 0; i < args.length; i++) args[i] = component(node.children().get(i));
                yield Component.translatable(node.key(), args);
            }
            case SEQ -> {
                MutableComponent out = Component.empty();
                for (NoticeNode child : node.children()) out.append(component(child));
                yield out;
            }
        };
    }

    private static Component linkComponent(NoticeNode node) {
        if (!node.key().isEmpty()) return Component.translatable(node.key());
        String label = node.text();
        if (label.isEmpty() && !node.hoverKey().isEmpty()) label = I18n.get(node.hoverKey());
        return Component.literal(label);
    }

    /** 链接悬停说明：人物可带职业，失效对象明确标出。 */
    public static String linkTooltip(NoticeNode link, boolean stale) {
        if (link == null) return "";
        if (stale) return I18n.get("notice.bmfstown.hover.stale");
        String key = link.hoverKey();
        if (key.isEmpty()) return "";
        if (link.linkType() == NoticeNode.LinkType.RESIDENT && !link.extra().isEmpty()) {
            return I18n.get(key, I18n.get(link.extra()));
        }
        return I18n.get(key);
    }
}
