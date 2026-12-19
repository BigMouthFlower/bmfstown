package com.bmf.bmfstown.client;

import com.bmf.bmfstown.network.GuidePackets;
import com.bmf.bmfstown.town.GuideCatalog;
import com.bmf.bmfstown.town.GuideCollection;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 客户端指南进度镜像与打开入口。只存服务端同步的发现/已读 ID。 */
public final class GuideClient {

    private static Set<String> discovered = Set.of();
    private static Set<String> read = Set.of();
    private static boolean synced;

    private GuideClient() {}

    public static void handleSync(GuidePackets.Sync payload) {
        discovered = parse(payload.discovered());
        read = parse(payload.read());
        synced = true;
        if (Minecraft.getInstance().screen instanceof GuideScreen screen) {
            screen.refreshState();
        }
    }

    private static Set<String> parse(String csv) {
        Set<String> out = new LinkedHashSet<>();
        if (csv == null || csv.isEmpty()) return Set.of();
        for (String raw : csv.split(",")) {
            String id = raw.trim();
            if (!id.isEmpty() && (GuideCatalog.entry(id) != null || GuideCollection.entry(id) != null)) {
                out.add(id);
            }
        }
        return Set.copyOf(out);
    }

    public static void clear() {
        discovered = Set.of();
        read = Set.of();
        synced = false;
    }

    public static boolean synced() {
        return synced;
    }

    public static boolean visible(GuideCatalog.Entry entry) {
        return entry.tier() == GuideCatalog.Tier.BASIC || discovered.contains(entry.id());
    }

    public static boolean unread(GuideCatalog.Entry entry) {
        return visible(entry) && !read.contains(entry.id());
    }

    public static boolean categoryUnread(String categoryId) {
        for (GuideCatalog.Entry entry : GuideCatalog.entriesOf(categoryId)) {
            if (unread(entry)) return true;
        }
        return false;
    }

    public static boolean anyUnread() {
        for (GuideCatalog.Entry entry : GuideCatalog.ENTRIES) {
            if (unread(entry)) return true;
        }
        return anyCollectionUnread();
    }

    public static boolean collectionVisible(GuideCollection.Entry entry) {
        return entry != null && discovered.contains(entry.id());
    }

    public static boolean collectionUnread(GuideCollection.Entry entry) {
        return collectionVisible(entry) && !read.contains(entry.id());
    }

    public static boolean collectionGroupUnlocked(GuideCollection.Group group) {
        for (GuideCollection.Entry entry : GuideCollection.entriesOf(group)) {
            if (collectionVisible(entry)) return true;
        }
        return false;
    }

    public static boolean collectionGroupUnread(GuideCollection.Group group) {
        for (GuideCollection.Entry entry : GuideCollection.entriesOf(group)) {
            if (collectionUnread(entry)) return true;
        }
        return false;
    }

    public static int collectionFound(GuideCollection.Group group) {
        int found = 0;
        for (GuideCollection.Entry entry : GuideCollection.entriesOf(group)) {
            if (collectionVisible(entry)) found++;
        }
        return found;
    }

    public static boolean anyCollectionUnread() {
        for (GuideCollection.Group group : GuideCollection.GROUPS) {
            if (collectionGroupUnread(group)) return true;
        }
        return false;
    }

    public static void requestSync() {
        GuidePackets.Request request = new GuidePackets.Request();
        net.neoforged.neoforge.network.PacketDistributor.sendToServer(request);
    }

    public static void markRead(String entryId) {
        if (entryId == null || read.contains(entryId)) return;
        Set<String> next = new LinkedHashSet<>(read);
        next.add(entryId);
        read = Set.copyOf(next);
        net.neoforged.neoforge.network.PacketDistributor.sendToServer(new GuidePackets.Read(entryId));
    }

    /** 客户端查看镇民同步快照时只发送实体 ID，由服务端核对真实实体数据后写入发现。 */
    public static void observeResident(int entityId) {
        if (entityId < 0) return;
        net.neoforged.neoforge.network.PacketDistributor.sendToServer(
                new GuidePackets.ObserveResident(entityId));
    }

    /** 保留旧快照上报入口，但只接受服务端白名单中的非隐藏条目。 */
    public static void reportDiscovered(Collection<String> ids) {
        List<String> fresh = new ArrayList<>();
        Set<String> next = new LinkedHashSet<>(discovered);
        for (String id : ids) {
            if (GuideCatalog.isClientReportable(id) && next.add(id)) fresh.add(id);
        }
        if (fresh.isEmpty()) return;
        discovered = Set.copyOf(next);
        net.neoforged.neoforge.network.PacketDistributor.sendToServer(
                new GuidePackets.Discover(String.join(",", fresh)));
    }

    public static void open() {
        open(null, null);
    }

    public static void openAt(String entryId) {
        open(entryId, null, null);
    }

    /** 从镇民容器打开：关闭后凭返回票据由服务端重新打开原容器，不保留已关闭的菜单屏。 */
    public static void openAt(String entryId, ResidentReturn previous) {
        open(entryId, null, previous);
    }

    public static void open(String entryId, Screen parent) {
        open(entryId, parent, null);
    }

    public static void open(String entryId, Screen parent, ResidentReturn previous) {
        requestSync();
        Minecraft.getInstance().setScreen(new GuideScreen(entryId, parent, previous));
    }

    static void screenClosed() {
        // 进度由服务端持久化，关闭无需回写。
    }
}
