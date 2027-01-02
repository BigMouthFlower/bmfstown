package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.entity.JobKit;
import com.bmf.bmfstown.entity.WorkReasons;
import com.bmf.bmfstown.network.RaidHudPackets;
import com.bmf.bmfstown.notice.NoticeActions;
import com.bmf.bmfstown.notice.NoticeCategory;
import com.bmf.bmfstown.notice.NoticeCenter;
import com.bmf.bmfstown.notice.NoticeNode;
import com.bmf.bmfstown.notice.NoticePackets;
import com.bmf.bmfstown.notice.NoticeRecord;
import com.bmf.bmfstown.notice.NoticeSources;
import com.bmf.bmfstown.notice.NoticeStore;
import com.bmf.bmfstown.town.Building;
import com.bmf.bmfstown.town.BuildingShape;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.minecraft.network.RegistryFriendlyByteBuf;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class NoticeTests {
    private static final String EMPTY = "smoketests.empty3x3x3";

    private NoticeTests() {}

    public static List<NoticeRecord> records(ServerLevel level, UUID player) {
        NoticeStore.PlayerNotices pn = NoticeStore.get(level).peek(player);
        if (pn == null) return List.of();
        List<NoticeRecord> out = new ArrayList<>();
        for (NoticeRecord r : pn.allRecords()) out.add(r.copy());
        return out;
    }

    public static int countKey(ServerLevel level, UUID player, String key) {
        int n = 0;
        for (NoticeRecord r : records(level, player)) {
            if (hasKey(r.text, key) || hasKey(r.extra, key)) n++;
        }
        return n;
    }

    public static int countCategory(ServerLevel level, UUID player, NoticeCategory category) {
        int n = 0;
        for (NoticeRecord r : records(level, player)) if (r.category == category) n++;
        return n;
    }

    public static int countText(ServerLevel level, UUID player, String fragment) {
        int n = 0;
        for (NoticeRecord r : records(level, player)) {
            if (containsText(r.text, fragment) || containsText(r.extra, fragment)) n++;
        }
        return n;
    }

    public static boolean hasKey(NoticeNode node, String key) {
        if (node == null) return false;
        if (node.kind() == NoticeNode.Kind.TRANS && key.equals(node.key())) return true;
        if (node.kind() == NoticeNode.Kind.LINK && key.equals(node.key())) return true;
        for (NoticeNode child : node.children()) if (hasKey(child, key)) return true;
        return false;
    }

    /** 按链接类型找到第几个可点击链接参数；找不到返回 -1。 */
    public static int linkIndex(NoticeNode root, NoticeNode.LinkType type) {
        int count = NoticeActions.linkCount(root);
        for (int i = 0; i < count; i++) {
            NoticeNode link = NoticeActions.linkAt(root, i);
            if (link != null && link.linkType() == type) return i;
        }
        return -1;
    }

    public static boolean containsText(NoticeNode node, String fragment) {
        if (node == null) return false;
        if (node.text().contains(fragment)) return true;
        for (NoticeNode child : node.children()) if (containsText(child, fragment)) return true;
        return false;
    }

    /** 仅取提及本次测试镇民的工作事件记录，隔离同批次其他用例的世界广播。 */
    private static List<NoticeRecord> workRecords(NoticeStore.PlayerNotices pn, UUID resident) {
        List<NoticeRecord> out = new ArrayList<>();
        for (NoticeRecord r : pn.allRecords()) {
            if (mentionsResident(r.text, resident) || mentionsResident(r.extra, resident)) out.add(r);
        }
        return out;
    }

    private static boolean mentionsResident(NoticeNode node, UUID resident) {
        if (node == null) return false;
        if (node.linkType() == NoticeNode.LinkType.RESIDENT && resident.equals(node.refA())) return true;
        for (NoticeNode child : node.children()) if (mentionsResident(child, resident)) return true;
        return false;
    }

    private static NoticeNode date() {
        return NoticeNode.trans("notice.bmfstown.time.date", 1, 1, 1);
    }

    private static FakePlayer fake(ServerLevel level, String name, BlockPos pos) {
        FakePlayer p = new FakePlayer(level, new GameProfile(UUID.randomUUID(), name));
        p.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        return p;
    }

    private static void drop(ServerLevel level, FakePlayer p) {
        try {
            level.removePlayerImmediately(p, Entity.RemovalReason.DISCARDED);
        } catch (RuntimeException ignored) {
            // 已移除或未登记的测试玩家无需再次清理。
        }
    }

    private static NoticeRecord write(ServerLevel level, ServerPlayer player, NoticeCategory category,
                                      NoticeNode text, UUID scopeTown) {
        return NoticeCenter.event(level, List.of(player), category, text, null, scopeTown);
    }

    private static Town town(ServerLevel level, BlockPos min, BlockPos max, String name) {
        Town town = new Town(UUID.randomUUID(), name, "tester", level.dimension().location().toString(), min, max);
        TownSaveData.get(level).add(town);
        return town;
    }

    // ---------------- 纯存档语义 ----------------

    @GameTest(template = EMPTY)
    public static void historyLimitKeepsNewestAndEvictsUnreadFifo(GameTestHelper h) {
        NoticeStore store = NoticeStore.emptyForTests();
        UUID player = UUID.randomUUID();
        NoticeStore.PlayerNotices pn = store.player(player);
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < NoticeStore.HISTORY_LIMIT + 50; i++) {
            long id = store.allocateId();
            ids.add(id);
            pn.addEvent(new NoticeRecord(id, i % 2 == 0 ? NoticeCategory.PRODUCTION : NoticeCategory.SOCIAL,
                    NoticeNode.text("event " + i), null));
        }
        h.assertTrue(ids.getFirst() == 1L && ids.getLast() == 250L, "事件序号自增且稳定");
        h.assertTrue(pn.historySize() == NoticeStore.HISTORY_LIMIT, "每玩家历史严格保留最近 200 条");
        List<NoticeRecord> all = pn.allRecords();
        h.assertTrue(all.size() == 200 && all.getFirst().id == 250L && all.getLast().id == 51L,
                "按首次事件序号倒排，最旧 50 条先进先出淘汰");
        h.assertTrue(pn.find(50L) == null && pn.find(51L) != null, "淘汰的旧记录不可再读取或点击");
        h.assertTrue(pn.unreadCount() == 200, "未读记录同样受 200 条上限约束，未读也淘汰");
        boolean removedOk = true;
        for (long i = 1; i <= 50; i++) {
            removedOk &= pn.pendingRemoved().contains(i) && !pn.pendingUpserts().contains(i);
        }
        h.assertTrue(removedOk && pn.pendingUpserts().size() == 200, "淘汰项进入待删除增量，保留项待同步");
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public static void eventsAreImmutableHistoryWithoutLifecycle(GameTestHelper h) {
        NoticeStore store = NoticeStore.emptyForTests();
        NoticeStore.PlayerNotices pn = store.player(UUID.randomUUID());
        NoticeRecord r = new NoticeRecord(store.allocateId(), NoticeCategory.PRODUCTION,
                NoticeNode.text("一次失败"), null);
        pn.addEvent(r);
        h.assertTrue(pn.historySize() == 1 && r.id == 1L && !r.read(), "事件直接进入历史并从未读开始");
        h.assertTrue(pn.markRead(r.id) && r.read() && pn.find(r.id).read(), "标已读不改变事件内容");

        NoticeRecord second = new NoticeRecord(store.allocateId(), NoticeCategory.PRODUCTION,
                NoticeNode.text("另一次失败"), null);
        pn.addEvent(second);
        int marked = pn.markAllRead();
        h.assertTrue(marked == 1 && pn.unreadCount() == 0 && pn.historySize() == 2,
                "全部已读只清未读标记，不删除或合并历史");
        for (int i = 0; i < NoticeStore.HISTORY_LIMIT + 20; i++) {
            long id = store.allocateId();
            pn.addEvent(new NoticeRecord(id, NoticeCategory.PRODUCTION, NoticeNode.text("事件 " + i), null));
        }
        h.assertTrue(pn.historySize() == NoticeStore.HISTORY_LIMIT, "历史严格保留最近 200 条（含未读）");
        h.assertTrue(pn.find(r.id) == null && pn.find(second.id) == null, "最旧事件按先进先出淘汰");
        h.assertTrue(pn.unreadCount() == NoticeStore.HISTORY_LIMIT, "未读同样受上限约束");
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public static void saveLoadRoundTripAndLegacyDefaults(GameTestHelper h) {
        NoticeStore store = NoticeStore.emptyForTests();
        UUID player = UUID.randomUUID();
        UUID town = UUID.randomUUID();
        NoticeStore.PlayerNotices pn = store.player(player);
        UUID resident = UUID.randomUUID();
        NoticeNode complex = NoticeNode.trans("notice.bmfstown.work.blocked",
                NoticeNode.resident(resident, "阿青", "profession.bmfstown.mason"),
                NoticeNode.trans("gui.bmfstown.work.reason.count",
                        NoticeNode.item("minecraft:oak_planks", "block.minecraft.oak_planks", "橡木木板"), 3));
        NoticeRecord event = new NoticeRecord(store.allocateId(), NoticeCategory.KNOWLEDGE, complex, NoticeNode.text("补充"));
        event.stamp(12000L);
        event.setDate(date());
        event.scopeTown = town;
        event.setRead(true);
        event.setStale(true);
        pn.addEvent(event);
        long next = store.allocateId();
        h.assertTrue(event.clockMinutes == 1080 && pn.find(event.id).clockMinutes == 1080, "dayTime 换算为当日时钟分钟");

        CompoundTag tag = store.save(new CompoundTag(), RegistryAccess.EMPTY);
        NoticeStore restored = NoticeStore.load(tag, RegistryAccess.EMPTY);
        NoticeStore.PlayerNotices rpn = restored.peek(player);
        h.assertTrue(rpn != null && rpn.historySize() == 1 && rpn.find(event.id) != null, "读档恢复历史记录");
        NoticeRecord back = rpn.find(event.id);
        h.assertTrue(back != null && back.save().equals(event.save()), "历史记录结构化字段完整往返");
        h.assertTrue(back.read() && back.stale() && town.equals(back.scopeTown),
                "标记、范围城镇与链接解析保留");
        h.assertTrue(restored.allocateId() == next + 1, "读档后事件序号继续递增不复用");

        // 旧档兼容：旧 History 中的已解决记录保留文字；旧 Active 有效条目并入历史，不带生命周期字段。
        CompoundTag legacy = new CompoundTag();
        legacy.putLong("Revision", 7L);
        ListTag oldHistory = new ListTag();
        CompoundTag resolvedOld = complex.save();
        CompoundTag oldRec = new CompoundTag();
        oldRec.putLong("Id", 11L);
        oldRec.putLong("DayTime", 1000L);
        oldRec.putString("Category", "PRODUCTION");
        oldRec.put("Text", complex.save());
        oldRec.putByte("Flags", (byte) 3);
        oldRec.putString("Problem", "work:old:reason");
        oldHistory.add(oldRec);
        legacy.put("History", oldHistory);
        ListTag oldActive = new ListTag();
        CompoundTag activeValid = new CompoundTag();
        activeValid.putLong("Id", 12L);
        activeValid.putLong("DayTime", 2000L);
        activeValid.putString("Category", "PRODUCTION");
        activeValid.put("Text", complex.save());
        activeValid.putByte("Flags", (byte) 0);
        activeValid.putString("Problem", "work:r:station");
        oldActive.add(activeValid);
        CompoundTag activeOrphan = new CompoundTag();
        activeOrphan.putLong("Id", 13L);
        oldActive.add(activeOrphan);
        legacy.put("Active", oldActive);
        NoticeStore.PlayerNotices merged = NoticeStore.PlayerNotices.load(legacy);
        h.assertTrue(merged.historySize() == 2 && merged.find(11L) != null && merged.find(12L) != null
                        && merged.find(13L) == null,
                "旧档 Active 有效项并入历史不丢记录，缺标识孤儿项忽略");
        NoticeRecord legacyBack = merged.find(11L);
        h.assertTrue(legacyBack.read() && hasKey(legacyBack.text, "notice.bmfstown.work.blocked")
                        && merged.find(12L).dayTime == 2000L,
                "旧已解决记录保留文字并清掉旧已解决位，旧活跃项保留首发时间");
        CompoundTag resaved = merged.save();
        h.assertTrue(!resaved.contains("Active", Tag.TAG_LIST), "重新保存不再写独立活跃池");
        NoticeStore store2 = NoticeStore.emptyForTests();
        store2.players().put(player, merged);
        CompoundTag out = store2.save(new CompoundTag(), RegistryAccess.EMPTY);
        NoticeStore reloaded = NoticeStore.load(out, RegistryAccess.EMPTY);
        h.assertTrue(reloaded.peek(player).historySize() == 2, "合并后的历史再次保存读取不丢失");

        NoticeRecord blank = NoticeRecord.load(new CompoundTag());
        h.assertTrue(blank.category == NoticeCategory.CALENDAR && blank.id == 0 && blank.text.isEmpty() && !blank.read(),
                "旧档缺字段的记录安全初始化");
        CompoundTag future = new CompoundTag();
        future.putString("Category", "FUTURE_CATEGORY");
        future.putLong("Id", 77L);
        h.assertTrue(NoticeRecord.load(future).category == NoticeCategory.CALENDAR, "未知类别回退到安全默认");
        NoticeCategory[] categories = NoticeCategory.values();
        h.assertTrue(categories.length == 8 && categories[0] == NoticeCategory.PRODUCTION
                && categories[7] == NoticeCategory.CALENDAR, "八类枚举顺序固定，新类别只能末尾追加");
        CompoundTag unknownNode = new CompoundTag();
        unknownNode.putString("K", "FUTURE_KIND");
        h.assertTrue(NoticeNode.load(unknownNode).isEmpty(), "未知节点类型安全降级为空节点");
        CompoundTag unknownLink = new CompoundTag();
        unknownLink.putString("K", "LINK");
        unknownLink.putString("L", "future_link");
        unknownLink.putString("T", "保留文字");
        NoticeNode link = NoticeNode.load(unknownLink);
        h.assertTrue(link.linkType() == null && "保留文字".equals(link.text()), "未知链接类型保留文字但不可点击");
        h.assertTrue(NoticeNode.text("x".repeat(600)).text().length() == NoticeNode.MAX_TEXT, "过长文字在写入时截断");
        NoticeStore.PlayerNotices empty = NoticeStore.PlayerNotices.load(new CompoundTag());
        h.assertTrue(empty.historySize() == 0 && empty.unreadCount() == 0 && empty.revision() == 0,
                "空玩家档安全初始化");
        h.succeed();
    }

    // ---------------- 协议与边界 ----------------

    @GameTest(template = EMPTY)
    public static void nodeAndRecordCodecBounds(GameTestHelper h) {
        NoticeNode complex = NoticeNode.seq(
                NoticeNode.text("hello"),
                NoticeNode.trans("notice.bmfstown.work.blocked",
                        NoticeNode.resident(UUID.randomUUID(), "阿青", "profession.bmfstown.mason"),
                        NoticeNode.trans("gui.bmfstown.work.reason.count",
                                NoticeNode.item("minecraft:oak_planks", "block.minecraft.oak_planks", "橡木木板"), 3)),
                NoticeNode.location("minecraft:overworld", 1, 2, 3, "地点", UUID.randomUUID(), ""));
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        complex.write(buf);
        NoticeNode back = NoticeNode.read(buf);
        h.assertTrue(back.save().equals(complex.save()) && buf.readableBytes() == 0, "节点网络往返保持结构与字节对应");

        NoticeRecord rec = new NoticeRecord(42L, NoticeCategory.PRODUCTION, complex, NoticeNode.text("额外"));
        rec.stamp(24000L);
        rec.setDate(date());
        rec.setRead(true);
        rec.setStale(true);
        rec.scopeTown = UUID.randomUUID();
        FriendlyByteBuf rb = new FriendlyByteBuf(Unpooled.buffer());
        rec.write(rb);
        NoticeRecord backRec = NoticeRecord.read(rb);
        h.assertTrue(backRec.save().equals(rec.save()) && rb.readableBytes() == 0, "记录网络往返一致且不残留字节");

        NoticeNode deep = NoticeNode.text("x");
        for (int i = 0; i < 8; i++) deep = NoticeNode.trans("k", deep);
        boolean rejected = false;
        try {
            deep.write(new FriendlyByteBuf(Unpooled.buffer()));
        } catch (IllegalArgumentException expected) {
            rejected = true;
        }
        h.assertTrue(rejected, "超过深度上限的节点在写包时被拒绝");
        h.assertTrue(NoticeActions.linkCount(complex) == 3 && NoticeActions.linkAt(complex, 2) != null
                && NoticeActions.linkAt(complex, 3) == null, "链接按出现顺序编号，越界返回空");
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public static void syncPaginationAndDecoderBounds(GameTestHelper h) {
        List<NoticeRecord> many = new ArrayList<>();
        for (int i = 1; i <= 200; i++) {
            NoticeRecord r = new NoticeRecord(1000L - i, NoticeCategory.PRODUCTION, NoticeNode.text("r" + i), null);
            r.stamp(i * 10L);
            many.add(r);
        }
        List<NoticePackets.SyncPayload> packets = NoticePackets.buildSyncPackets(9L, true, many, List.of());
        h.assertTrue(packets.size() == 9, "200 条按每包上限切成 9 包");
        int total = 0;
        boolean shape = true;
        for (int i = 0; i < packets.size(); i++) {
            var p = packets.get(i);
            shape &= p.revision() == 9L && p.upserts().size() <= NoticePackets.MAX_RECORDS_PER_PACKET
                    && p.upserts().size() == (i < 8 ? 24 : 8)
                    && p.reset() == (i == 0) && p.last() == (i == packets.size() - 1);
            total += p.upserts().size();
        }
        h.assertTrue(shape && total == 200, "首包 reset、仅末包 last、每包不超过上限且不丢记录");

        List<Long> removed = new ArrayList<>();
        for (long i = 1; i <= 70; i++) removed.add(i);
        List<NoticePackets.SyncPayload> removals = NoticePackets.buildSyncPackets(10L, false, List.of(many.getFirst()), removed);
        h.assertTrue(removals.size() == 2 && removals.get(0).removed().size() == 64
                && removals.get(1).removed().size() == 6 && !removals.get(0).reset() && !removals.get(1).reset(),
                "删除列表按上限分包，增量包不重置客户端");

        List<NoticePackets.SyncPayload> empty = NoticePackets.buildSyncPackets(11L, true, List.of(), List.of());
        h.assertTrue(empty.size() == 1 && empty.getFirst().reset() && empty.getFirst().last(), "空列表仍发一包收尾");

        RegistryAccess reg = h.getLevel().registryAccess();
        NoticePackets.SyncPayload first = packets.getFirst();
        RegistryFriendlyByteBuf rb = new RegistryFriendlyByteBuf(Unpooled.buffer(), reg);
        NoticePackets.SyncPayload.CODEC.encode(rb, first);
        NoticePackets.SyncPayload decoded = NoticePackets.SyncPayload.CODEC.decode(rb);
        h.assertTrue(decoded.revision() == first.revision() && decoded.reset() && !decoded.last()
                && decoded.upserts().size() == 24
                && decoded.upserts().getFirst().save().equals(first.upserts().getFirst().save()),
                "同步包编码往返一致");

        RegistryFriendlyByteBuf bad = new RegistryFriendlyByteBuf(Unpooled.buffer(), reg);
        bad.writeVarLong(1L);
        bad.writeBoolean(true);
        bad.writeBoolean(true);
        bad.writeVarInt(NoticePackets.MAX_RECORDS_PER_PACKET + 1);
        boolean threw = false;
        try {
            NoticePackets.SyncPayload.CODEC.decode(bad);
        } catch (DecoderException expected) {
            threw = true;
        }
        h.assertTrue(threw, "超限记录数的同步包在解码时被拒绝");
        h.succeed();
    }

    // ---------------- 权限、已读与失效 ----------------

    @GameTest(template = EMPTY, timeoutTicks = 200)
    public static void visibilityReadRevisionAndPermissionGates(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        BlockPos inside = h.absolutePos(new BlockPos(1, 1, 1));
        BlockPos outside = inside.offset(9, 0, 0);
        FakePlayer owner = fake(level, "notice_owner", outside);
        FakePlayer member = fake(level, "notice_member", outside);
        FakePlayer outsider = fake(level, "notice_outsider", inside);
        FakePlayer stranger = fake(level, "notice_stranger", outside);
        Town town = town(level, inside.offset(-1, -1, -1), inside.offset(1, 1, 1), "通知权限镇");
        town.setOwnerId(owner.getUUID());
        town.addMember(owner.getUUID(), "registered");
        town.addMember(member.getUUID(), "member");
        Town other = town(level, inside.offset(50, -1, 50), inside.offset(52, 1, 52), "另一镇");
        try {
            for (FakePlayer p : List.of(owner, member, outsider, stranger)) level.addNewPlayer(p);
            NoticeSources.knowledgeUnlocked(level, town,
                    Component.translatable("msg.bmfstown.unlock.notice.unlocked"), town.id());
            h.assertTrue(countKey(level, owner.getUUID(), "msg.bmfstown.unlock.notice.unlocked") == 1
                            && countKey(level, member.getUUID(), "msg.bmfstown.unlock.notice.unlocked") == 1
                            && countKey(level, outsider.getUUID(), "msg.bmfstown.unlock.notice.unlocked") == 0
                            && records(level, stranger.getUUID()).isEmpty(),
                    "城镇事件只按成员 UUID 分发：站在镇域内的非成员不收，也不扩大到全服");
            NoticeRecord ownerEvent = records(level, owner.getUUID()).getFirst();

            NoticeCenter.event(level, List.of(outsider, stranger), NoticeCategory.PRODUCTION,
                    NoticeNode.text("houses"), null, town.id());
            NoticeRecord outsiderRec = records(level, outsider.getUUID()).stream()
                    .filter(r -> "houses".equals(r.text.text())).findFirst().orElse(null);
            NoticeRecord strangerRec = records(level, stranger.getUUID()).stream()
                    .filter(r -> "houses".equals(r.text.text())).findFirst().orElse(null);
            h.assertTrue(outsiderRec != null && strangerRec != null && outsiderRec.id == strangerRec.id,
                    "同一事件对多名接收者共享稳定事件序号");
            h.assertTrue(NoticeCenter.visibleRecords(outsider).stream().noneMatch(r -> r.id == outsiderRec.id)
                            && NoticeCenter.visibleRecords(stranger).isEmpty(),
                    "非成员即便站在镇域内也不可见、不读取");

            outsider.setPos(outside.getX() + 0.5, outside.getY(), outside.getZ() + 0.5);
            h.assertTrue(NoticeCenter.visibleRecords(outsider).stream().noneMatch(r -> r.id == outsiderRec.id),
                    "可见性只看成员关系，与是否位于镇域无关");

            town.removeMember(owner.getUUID());
            h.assertTrue(NoticeCenter.visibleRecords(owner).stream().noneMatch(r -> r.id == ownerEvent.id),
                    "撤权后镇范围历史不再下发");
            town.addMember(owner.getUUID(), "registered");

            NoticeStore.PlayerNotices ownerPn = NoticeStore.get(level).peek(owner.getUUID());
            long revision = ownerPn.revision();
            NoticeCenter.markRead(owner, ownerEvent.id, revision + 50);
            h.assertTrue(!ownerPn.find(ownerEvent.id).read(), "超前 revision 的标记请求被忽略");
            NoticeCenter.markRead(owner, outsiderRec.id, revision);
            h.assertTrue(ownerPn.find(outsiderRec.id) == null, "他人的记录 ID 不会写入本人存档");
            NoticeCenter.markRead(owner, ownerEvent.id, revision);
            h.assertTrue(ownerPn.find(ownerEvent.id).read(), "合法 revision 可标记本人可见记录已读");

            NoticeRecord hidden = NoticeCenter.eventTo(level, owner.getUUID(), NoticeCategory.WAR,
                    NoticeNode.text("raid"), null, other.id());
            long rev2 = ownerPn.revision();
            NoticeCenter.markRead(owner, hidden.id, rev2);
            h.assertTrue(!ownerPn.find(hidden.id).read(), "不可见记录不能通过伪造包标记已读");
            NoticeCenter.markAllRead(owner, rev2);
            h.assertTrue(!ownerPn.find(hidden.id).read(), "全部已读不越权覆盖不可见记录");
            other.addMember(owner.getUUID(), "member");
            NoticeCenter.markAllRead(owner, ownerPn.revision());
            h.assertTrue(ownerPn.find(hidden.id).read(), "成为成员后全部已读覆盖当前可见的所有类别");

            TownSaveData.get(level).remove(town.id().toString(), null);
            h.assertTrue(NoticeCenter.visibleRecords(owner).stream().noneMatch(r -> r.id == ownerEvent.id),
                    "城镇失效后旧范围记录不再可见");
        } finally {
            drop(level, owner);
            drop(level, member);
            drop(level, outsider);
            drop(level, stranger);
            TownSaveData.get(level).remove(town.id().toString(), null);
            TownSaveData.get(level).remove(other.id().toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY, timeoutTicks = 200)
    public static void activateRevalidatesAndWaypointsFollowLiveObjects(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        BlockPos inside = h.absolutePos(new BlockPos(1, 1, 1));
        BlockPos outside = inside.offset(9, 0, 0);
        FakePlayer owner = fake(level, "notice_manager", outside);
        FakePlayer stranger = fake(level, "notice_guest", inside);
        Town town = town(level, inside.offset(-1, -1, -1), inside.offset(1, 1, 1), "通知链接镇");
        town.setOwnerId(owner.getUUID());
        town.addMember(owner.getUUID(), "registered");
        NoticeStore store = NoticeStore.get(level);
        try {
            level.addNewPlayer(owner);
            level.addNewPlayer(stranger);
            var missing = NoticeActions.activate(owner, 987654321L, 0);
            h.assertTrue(!missing.ok() && hasKey(missing.message(), "notice.bmfstown.action.unavailable"),
                    "不存在的记录 ID 一律返回不可用");

            NoticeRecord townRec = write(level, owner, NoticeCategory.WAR,
                    NoticeNode.trans("notice.bmfstown.war.battle", NoticeNode.town(town.id(), town.name())), town.id());
            NoticeRecord guestRec = write(level, stranger, NoticeCategory.WAR,
                    NoticeNode.trans("notice.bmfstown.war.battle", NoticeNode.town(town.id(), town.name())), null);
            var denied = NoticeActions.activate(stranger, guestRec.id, 0);
            h.assertTrue(!denied.ok() && hasKey(denied.message(), "notice.bmfstown.action.need_management"),
                    "非管理者点击城镇链接被拒绝并说明原因");
            var opened = NoticeActions.activate(owner, townRec.id, 0);
            h.assertTrue(opened.ok() && store.peek(owner.getUUID()).find(townRec.id).read(),
                    "管理者可打开城镇链接，点击链接同时标记该条已读");

            BlockPos cell = h.absolutePos(new BlockPos(0, 1, 0));
            BuildingShape shape = BuildingShape.of(List.of(cell, cell.above()));
            Building building = Building.create("工坊", town.id(), level.dimension().location().toString(), shape);
            town.buildingsForWrite().add(building);
            NoticeNode buildingText = NoticeNode.trans("notice.bmfstown.work.blocked",
                    NoticeNode.building(building.id(), town.id(), "工坊"), NoticeNode.text("缺料"));
            NoticeRecord buildingRec = write(level, owner, NoticeCategory.PRODUCTION, buildingText, town.id());
            NoticeRecord guestBuilding = write(level, stranger, NoticeCategory.PRODUCTION, buildingText, null);
            var waypoint = NoticeActions.activate(owner, buildingRec.id, 0);
            h.assertTrue(waypoint.ok() && waypoint.waypoint() != null && waypoint.waypoint().token() != null
                            && waypoint.waypoint().dimension().equals(level.dimension().location().toString())
                            && waypoint.waypoint().min().equals(shape.min()) && waypoint.waypoint().max().equals(shape.max())
                            && "工坊".equals(waypoint.waypoint().name()),
                    "建筑链接返回实际形状范围的定位");
            var recheck = NoticeActions.recheckWaypoint(owner, waypoint.waypoint().token(), buildingRec.id, 0);
            h.assertTrue(recheck.valid() && waypoint.waypoint().token().equals(recheck.token()) && recheck.waypoint() != null,
                    "定位复查对同一对象保持一致 token 且有效");
            var guestRecheck = NoticeActions.recheckWaypoint(stranger, UUID.randomUUID(), guestBuilding.id, 0);
            h.assertTrue(!guestRecheck.valid(), "非成员复查建筑定位被判无效");
            town.removeBuilding(building.id());
            var goneRecheck = NoticeActions.recheckWaypoint(owner, waypoint.waypoint().token(), buildingRec.id, 0);
            h.assertTrue(!goneRecheck.valid(), "建筑拆除后定位复查立即失效");
            var goneBuilding = NoticeActions.activate(owner, buildingRec.id, 0);
            h.assertTrue(!goneBuilding.ok() && hasKey(goneBuilding.message(), "notice.bmfstown.action.target_gone"),
                    "拆除后的建筑链接再次点击给出对象失效原因");

            var resident = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(1, 1, 1));
            UUID rid = resident.getUUID();
            resident.discard();
            NoticeRecord residentRec = write(level, owner, NoticeCategory.DANGER,
                    NoticeNode.trans("notice.bmfstown.danger.died", NoticeNode.resident(rid, "阿青", "")), town.id());
            var goneResident = NoticeActions.activate(owner, residentRec.id, 0);
            h.assertTrue(!goneResident.ok() && hasKey(goneResident.message(), "notice.bmfstown.action.target_gone"),
                    "目标消失的人物链接返回具体原因");
            h.assertTrue(store.peek(owner.getUUID()).find(residentRec.id).stale(), "失效目标原位标记旧记录不可再操作");
            var stale = NoticeActions.activate(owner, residentRec.id, 0);
            h.assertTrue(!stale.ok() && hasKey(stale.message(), "notice.bmfstown.action.stale"),
                    "失效记录保留文字但不再执行动作");

            NoticeRecord orderRec = write(level, owner, NoticeCategory.PRODUCTION,
                    NoticeNode.trans("notice.bmfstown.order.done", NoticeNode.order(town.id(), UUID.randomUUID(), "面包")), town.id());
            var goneOrder = NoticeActions.activate(owner, orderRec.id, 0);
            h.assertTrue(!goneOrder.ok() && hasKey(goneOrder.message(), "notice.bmfstown.action.target_gone"),
                    "已删除订单的链接不打开已不存在的订单");

            NoticeNode itemText = NoticeNode.trans("notice.bmfstown.work.blocked",
                    NoticeNode.item("minecraft:cobblestone", "block.minecraft.cobblestone", "圆石"), NoticeNode.text("缺"));
            NoticeRecord looseItem = write(level, owner, NoticeCategory.PRODUCTION, itemText, null);
            var noTown = NoticeActions.activate(owner, looseItem.id, 0);
            h.assertTrue(noTown.ok() && hasKey(noTown.message(), "notice.bmfstown.action.item_no_town"),
                    "无城镇范围的物品链接给出已授权摘要而不暴露库存");
            BlockPos chestPos = h.absolutePos(new BlockPos(0, 1, 0));
            level.setBlockAndUpdate(chestPos, Blocks.CHEST.defaultBlockState());
            if (level.getBlockEntity(chestPos) instanceof ChestBlockEntity chest) {
                chest.setItem(0, new ItemStack(Items.COBBLESTONE, 2));
            }
            town.workshop().containers.add(chestPos.asLong());
            NoticeRecord stockRec = write(level, owner, NoticeCategory.PRODUCTION, itemText, town.id());
            var stock = NoticeActions.activate(owner, stockRec.id, 0);
            h.assertTrue(stock.ok() && hasKey(stock.message(), "notice.bmfstown.action.item_stock")
                            && stock.message().children().size() >= 2 && "2".equals(stock.message().children().get(1).text()),
                    "物品链接返回本镇已加载容器的库存数量摘要");

            NoticeRecord knowRec = write(level, owner, NoticeCategory.KNOWLEDGE,
                    NoticeNode.trans("notice.bmfstown.work.blocked", NoticeNode.knowledge("notice_nonexistent_entry", "未知"), NoticeNode.text("查")),
                    town.id());
            var unknownKnow = NoticeActions.activate(owner, knowRec.id, 0);
            h.assertTrue(!unknownKnow.ok() && hasKey(unknownKnow.message(), "notice.bmfstown.action.not_discovered"),
                    "未解锁或不存在的知识链接给出具体原因");

            BlockPos eventPos = h.absolutePos(new BlockPos(1, 1, 0));
            NoticeNode locationText = NoticeNode.seq(
                    NoticeNode.trans("notice.bmfstown.danger.hurt", NoticeNode.resident(rid, "阿青", ""), NoticeNode.text("野猪")),
                    NoticeNode.trans("notice.bmfstown.danger.at",
                            NoticeNode.locationLink(town.id(), level.dimension().location().toString(),
                                    eventPos.getX(), eventPos.getY(), eventPos.getZ(), "notice.bmfstown.link.location")));
            NoticeRecord locRec = write(level, owner, NoticeCategory.DANGER, locationText, town.id());
            NoticeRecord memberLoc = write(level, stranger, NoticeCategory.DANGER, locationText, null);
            int locationIndex = linkIndex(locRec.text, NoticeNode.LinkType.LOCATION);
            h.assertTrue(locationIndex >= 0, "地点链接是结构化可点击参数");
            var located = NoticeActions.activate(owner, locRec.id, locationIndex);
            h.assertTrue(located.ok() && located.waypoint() != null
                            && located.waypoint().min().equals(eventPos) && located.waypoint().max().equals(eventPos)
                            && "notice.bmfstown.link.location".equals(located.waypoint().name()),
                    "管理者点击地点链接定位到真实事发坐标");
            var deniedLoc = NoticeActions.activate(stranger, memberLoc.id, locationIndex);
            h.assertTrue(!deniedLoc.ok() && hasKey(deniedLoc.message(), "notice.bmfstown.action.need_management"),
                    "无管理权限的玩家点击地点链接被拒绝并说明限制");

            UUID unknownFaction = UUID.randomUUID();
            NoticeNode foreignText = NoticeNode.trans("msg.bmfstown.foreign.arrived",
                    NoticeNode.trans("town.bmfstown.foreign.faction",
                            NoticeNode.foreign(unknownFaction, town.id(), "无名商团")),
                    NoticeNode.town(town.id(), town.name()));
            NoticeRecord foreignRec = write(level, owner, NoticeCategory.TRADE, foreignText, town.id());
            NoticeRecord guestForeign = write(level, stranger, NoticeCategory.TRADE, foreignText, null);
            int foreignIndex = linkIndex(foreignRec.text, NoticeNode.LinkType.FOREIGN);
            h.assertTrue(foreignIndex >= 0, "外镇名生成为结构化外镇档案链接");
            var deniedForeign = NoticeActions.activate(stranger, guestForeign.id, foreignIndex);
            h.assertTrue(!deniedForeign.ok() && hasKey(deniedForeign.message(), "notice.bmfstown.action.need_management"),
                    "非管理者点击外镇档案链接被拒绝");
            var unknownForeign = NoticeActions.activate(owner, foreignRec.id, foreignIndex);
            h.assertTrue(!unknownForeign.ok() && hasKey(unknownForeign.message(), "notice.bmfstown.action.foreign_unknown"),
                    "未知外镇无法打开档案并给出具体原因");
        } finally {
            drop(level, owner);
            drop(level, stranger);
            TownSaveData.get(level).remove(town.id().toString(), null);
        }
        h.succeed();
    }

    // ---------------- 来源映射 ----------------

    @GameTest(template = EMPTY, timeoutTicks = 200)
    public static void workFailureRecordsOncePerAttemptAndNeverRewritesOldRows(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        BlockPos inside = h.absolutePos(new BlockPos(1, 1, 1));
        int[] oldChat = {0};
        FakePlayer listener = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "notice_work")) {
            @Override
            public void displayClientMessage(Component message, boolean actionBar) {
                oldChat[0]++;
            }
        };
        listener.setPos(inside.getX() + 0.5, inside.getY(), inside.getZ() + 0.5);
        var resident = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(1, 1, 1));
        resident.setNoAi(true);
        Town town = town(level, inside.offset(-1, -1, -1), inside.offset(1, 1, 1), "通知工作镇");
        town.setOwnerId(listener.getUUID());
        town.addMember(listener.getUUID(), "registered");
        resident.getIdentity().setTownId(town.id());
        NoticeStore store = NoticeStore.get(level);
        Component count2 = Component.translatable("gui.bmfstown.work.reason.count",
                Component.translatable("block.minecraft.oak_planks"), 2);
        Component count5 = Component.translatable("gui.bmfstown.work.reason.count",
                Component.translatable("block.minecraft.oak_planks"), 5);
        try {
            NoticeSources.resetForTests();
            level.addNewPlayer(listener);
            h.assertTrue(NoticeSources.canonical(count2).equals(NoticeSources.canonical(count5)),
                    "所缺数量变化不改变失败原因身份");

            WorkReasons.set(resident, count2);
            NoticeStore.PlayerNotices pn = store.peek(listener.getUUID());
            List<NoticeRecord> mine = workRecords(pn, resident.getUUID());
            h.assertTrue(mine.size() == 1 && !mine.getFirst().read(), "真实工作失败按城镇成员写一条未读历史事件");
            h.assertTrue(oldChat[0] == 0, "不写旧聊天或快捷栏");
            NoticeRecord first = mine.getFirst();
            long firstId = first.id;
            long firstStamp = first.dayTime;
            h.assertTrue(first.category == NoticeCategory.PRODUCTION
                            && hasKey(first.text, "notice.bmfstown.work.blocked"),
                    "工作失败是独立的事件记录");
            NoticeNode itemLink = NoticeActions.linkAt(first.text, 1);
            h.assertTrue(itemLink != null && itemLink.linkType() == NoticeNode.LinkType.ITEM
                            && "minecraft:oak_planks".equals(itemLink.extra()),
                    "缺料原因中的物品名生成结构化物品链接（显示文字不变）");
            pn.markRead(firstId);
            CompoundTag firstSave = pn.find(firstId).save();
            long readRevision = pn.revision();

            for (int i = 0; i < 10; i++) {
                WorkReasons.set(resident, count2);
                NoticeSources.workBlocked(level, resident, count5);
            }
            mine = workRecords(pn, resident.getUUID());
            h.assertTrue(mine.size() == 1 && pn.revision() == readRevision
                            && pn.find(firstId).dayTime == firstStamp && pn.find(firstId).read()
                            && pn.find(firstId).save().equals(firstSave),
                    "相同阻塞持续扫描不重发、不原地改写旧行、不刷新未读与时间");

            WorkReasons.clear(resident);
            mine = workRecords(pn, resident.getUUID());
            h.assertTrue(mine.size() == 1 && pn.find(firstId).save().equals(firstSave),
                    "下班/恢复清业务原因不改历史行，也不补发恢复通知");

            // 恢复后的再次独立失败：即使同人、同原因也另起新行，不再有时间节流吞报。
            WorkReasons.set(resident, count2);
            mine = workRecords(pn, resident.getUUID());
            NoticeRecord recurred = mine.stream().filter(r -> r.id != firstId).findFirst().orElse(null);
            h.assertTrue(mine.size() == 2 && recurred != null && recurred.id > firstId && !recurred.read()
                            && pn.find(firstId).save().equals(firstSave) && pn.find(firstId).read(),
                    "恢复后的独立尝试失败另起新行，旧行文字、时间与已读标记保持不变");
            h.assertTrue(oldChat[0] == 0, "全程不写旧快捷栏播报");

            NoticeSources.workBlocked(level, resident, WorkReasons.reason("no_tool", "锄头"));
            mine = workRecords(pn, resident.getUUID());
            h.assertTrue(mine.size() == 3, "换新原因的独立失败再记一条");
            for (int i = 0; i < 5; i++) {
                NoticeSources.workBlocked(level, resident, WorkReasons.reason("no_tool", "锄头"));
            }
            mine = workRecords(pn, resident.getUUID());
            h.assertTrue(mine.size() == 3, "新原因的持续扫描同样不刷条");
            h.assertTrue(oldChat[0] == 0, "迁移后旧快捷栏播报保持为零");
        } finally {
            NoticeSources.resetForTests();
            drop(level, listener);
            TownSaveData.get(level).remove(town.id().toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY, timeoutTicks = 300)
    public static void visitWarCalendarAndOfflineSourcesEmitOnRealChanges(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        BlockPos inside = h.absolutePos(new BlockPos(1, 1, 1));
        FakePlayer listener = fake(level, "notice_watch", inside);
        FakePlayer outsider = fake(level, "notice_war_outsider", inside.offset(9, 0, 0));
        Town town = town(level, inside.offset(-1, -1, -1), inside.offset(1, 1, 1), "通知来源镇");
        town.setOwnerId(listener.getUUID());
        town.addMember(listener.getUUID(), "registered");
        UUID offlineMember = UUID.randomUUID();
        town.addMember(offlineMember, "offline");
        long originalTime = level.getDayTime();
        try {
            level.addNewPlayer(listener);
            level.addNewPlayer(outsider);
            var guest = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(1, 1, 1));
            guest.setNoAi(true);
            NoticeSources.visitAnnounced(level, town, guest, true, "赤旗商团", true);
            h.assertTrue(countCategory(level, listener.getUUID(), NoticeCategory.TRADE) == 1
                            && countCategory(level, listener.getUUID(), NoticeCategory.MIGRATION) == 0,
                    "商队到达只记贸易通知一次，不重复记迁徙");
            h.assertTrue(countKey(level, offlineMember, "msg.bmfstown.foreign.arrived") == 1,
                    "离线成员同样记入历史，上线后按权限可见");
            NoticeSources.visitAnnounced(level, town, guest, true, null, false);
            h.assertTrue(countCategory(level, listener.getUUID(), NoticeCategory.MIGRATION) == 1
                            && countKey(level, listener.getUUID(), "town.bmfstown.foreign.wanderer.arrived") == 1,
                    "过客来访记入迁徙");
            NoticeSources.residencyRequested(level, town, guest);
            h.assertTrue(countKey(level, listener.getUUID(), "message.bmfstown.visit.residency_request") == 1,
                    "定居申请发镇成员一条");
            int migrationBefore = countCategory(level, listener.getUUID(), NoticeCategory.MIGRATION);
            NoticeSources.townNews(level, town, Component.translatable("msg.bmfstown.migrant.news.joined", town.name()),
                    NoticeCategory.MIGRATION, town.id());
            h.assertTrue(countKey(level, listener.getUUID(), "msg.bmfstown.migrant.news.joined") == 1
                            && countCategory(level, listener.getUUID(), NoticeCategory.MIGRATION) == migrationBefore + 1,
                    "迁入消息按城镇范围写为迁徙通知，不发给镇外无关玩家");
            NoticeSources.visitAnnounced(level, town, guest, false, "赤旗商团", false);
            List<NoticeRecord> records = records(level, listener.getUUID());
            NoticeRecord departure = records.getFirst();
            h.assertTrue(departure.category == NoticeCategory.MIGRATION
                            && hasKey(departure.text, "msg.bmfstown.foreign.departed") && !departure.stale(),
                    "来访离开是独立的迁徙通知且自身保持可操作");
            NoticeRecord arrival = records.stream()
                    .filter(r -> hasKey(r.text, "msg.bmfstown.foreign.arrived")).findFirst().orElse(null);
            NoticeRecord request = records.stream()
                    .filter(r -> hasKey(r.text, "message.bmfstown.visit.residency_request")).findFirst().orElse(null);
            h.assertTrue(arrival != null && arrival.stale() && request != null && request.stale(),
                    "来访离开原位失效旧来访与定居申请记录，避免过期操作");

            UUID encounter = UUID.randomUUID();
            NoticeSources.warStateChanged(level, town,
                    new RaidHudPackets.View(encounter, RaidHudPackets.State.WARNING, town.name(), "", 100, 100, 0, false));
            NoticeSources.warStateChanged(level, town,
                    new RaidHudPackets.View(encounter, RaidHudPackets.State.ASSEMBLING, town.name(), "", 100, 100, 0, false));
            NoticeSources.warStateChanged(level, town,
                    new RaidHudPackets.View(encounter, RaidHudPackets.State.EXTERIOR, town.name(), "", 100, 100, 0, false));
            h.assertTrue(countCategory(level, listener.getUUID(), NoticeCategory.WAR) == 1,
                    "预警记入战争，集结/在途等阶段不单独写入通知");
            NoticeSources.warStateChanged(level, town,
                    new RaidHudPackets.View(encounter, RaidHudPackets.State.WON, town.name(), "", 0, 100, 0, false));
            h.assertTrue(countCategory(level, listener.getUUID(), NoticeCategory.WAR) == 2
                            && countKey(level, listener.getUUID(), "notice.bmfstown.war.won") == 1,
                    "战斗结束追加对应结果");
            NoticeSources.warStateChanged(level, town,
                    new RaidHudPackets.View(UUID.randomUUID(), RaidHudPackets.State.BATTLE, town.name(), "", 100, 100, 0, false));
            h.assertTrue(countCategory(level, outsider.getUUID(), NoticeCategory.WAR) == 0,
                    "战争通知按成员分发，不发给非成员");
            h.assertTrue(countKey(level, offlineMember, "notice.bmfstown.war.warning") == 1
                            && countKey(level, offlineMember, "notice.bmfstown.war.won") == 1,
                    "离线成员同样收到战争预警与结果记录");

            UUID offline = UUID.randomUUID();
            NoticeSources.bindingResult(level, offline, town.id(), true);
            NoticeSources.tradeResult(level, offline, town.id(), "stable.bmfstown.delivered", 12);
            h.assertTrue(countKey(level, offline, "gui.bmfstown.binding.result.full") == 1
                            && countKey(level, offline, "stable.bmfstown.delivered") == 1,
                    "离线玩家仍收到生产与商贸结果记录，重登后按权限可见");

            // Anchor the current date explicitly so this test does not depend on ticker order
            // or on other tests clearing shared calendar state earlier in the same server tick.
            NoticeSources.calendarTick(level.getServer());
            int beforeCalendar = countCategory(level, listener.getUUID(), NoticeCategory.CALENDAR);
            int beforeOutsider = countCategory(level, outsider.getUUID(), NoticeCategory.CALENDAR);
            int beforeOffline = countCategory(level, offlineMember, NoticeCategory.CALENDAR);
            var beforeDate = TownCalendar.get(level).today(level);
            int oldSeason = Math.floorMod((beforeDate.month() - 1) / 3, 4);
            long advancedTime = originalTime + 40L * 24000L;
            level.setDayTime(advancedTime);
            var afterDate = TownCalendar.get(level).today(level);
            int newSeason = Math.floorMod((afterDate.month() - 1) / 3, 4);
            NoticeSources.calendarTick(level.getServer());
            int after = countCategory(level, listener.getUUID(), NoticeCategory.CALENDAR);
            h.assertTrue(after == beforeCalendar + 1,
                    "历法在月份或季节更替时恰新增一条："+beforeCalendar+" -> "+after);
            h.assertTrue(countCategory(level, outsider.getUUID(), NoticeCategory.CALENDAR) == beforeOutsider + 1,
                    "世界历法通知发给当时在线的所有玩家（含非本镇成员）");
            h.assertTrue(countCategory(level, offlineMember, NoticeCategory.CALENDAR) == beforeOffline,
                    "世界历法广播不补写离线成员历史");
            NoticeSources.calendarTick(level.getServer());
            h.assertTrue(countCategory(level, listener.getUUID(), NoticeCategory.CALENDAR) == after,
                    "历法只在月份或季节更替时新增一条，不逐日刷");
            NoticeRecord cal = records(level, listener.getUUID()).stream()
                    .filter(r -> r.category == NoticeCategory.CALENDAR).findFirst().orElse(null);
            String expectedKey = oldSeason != newSeason ? "notice.bmfstown.calendar.season" : "notice.bmfstown.calendar.month";
            h.assertTrue(cal != null && hasKey(cal.text, expectedKey),
                    "历法通知写明新月份或新季节");
            if (oldSeason != newSeason)
                h.assertTrue(hasKey(cal.text, "diplomacy.bmfstown.season."+newSeason), "季节通知嵌套季节译名键");
        } finally {
            drop(level, outsider);
            drop(level, listener);
            TownSaveData.get(level).remove(town.id().toString(), null);
            level.setDayTime(originalTime);
            NoticeSources.calendarTick(level.getServer());
        }
        h.succeed();
    }

    @GameTest(template = EMPTY, timeoutTicks = 320)
    public static void dangerSourcesRateLimitHurtAndNotifyDeath(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        BlockPos inside = h.absolutePos(new BlockPos(1, 1, 1));
        FakePlayer listener = fake(level, "notice_danger", inside);
        Town town = town(level, inside.offset(-1, -1, -1), inside.offset(1, 1, 1), "通知安危镇");
        town.setOwnerId(listener.getUUID());
        town.addMember(listener.getUUID(), "registered");
        var victim = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(1, 1, 1));
        victim.setNoAi(true);
        victim.getIdentity().setTownId(town.id());
        var attacker = h.spawn(EntityType.PIG, new BlockPos(0, 1, 0));
        try {
            level.addNewPlayer(listener);
            NoticeSources.residentHurt(level, victim, attacker);
            NoticeSources.residentHurt(level, victim, attacker);
            h.assertTrue(countKey(level, listener.getUUID(), "notice.bmfstown.danger.hurt") == 1
                            && countCategory(level, listener.getUUID(), NoticeCategory.DANGER) == 1,
                    "镇民被生物伤害记一条安危通知，短时间内重复命中不按每次伤害刷条");
            NoticeRecord hurtEvent = records(level, listener.getUUID()).stream()
                    .filter(r -> hasKey(r.text, "notice.bmfstown.danger.hurt")).findFirst().orElse(null);
            int placed = hurtEvent == null ? -1 : linkIndex(hurtEvent.text, NoticeNode.LinkType.LOCATION);
            h.assertTrue(placed >= 0, "管理者收到的真实遇袭通知带可点击地点");
            var located = NoticeActions.activate(listener, hurtEvent.id, placed);
            h.assertTrue(located.ok() && located.waypoint() != null
                            && located.waypoint().min().equals(victim.blockPosition())
                            && located.waypoint().max().equals(victim.blockPosition()),
                    "点击安危地点链接直接定位到事发位置");
            h.startSequence().thenExecuteAfter(210, () -> {
                try {
                    NoticeSources.residentHurt(level, victim, attacker);
                    h.assertTrue(countKey(level, listener.getUUID(), "notice.bmfstown.danger.hurt") == 2,
                            "持续受击在限流窗口后更新为新的一条通知");
                    Component count = Component.translatable("gui.bmfstown.work.reason.count",
                            Component.translatable("block.minecraft.oak_planks"), 2);
                    NoticeSources.resetForTests();
                    NoticeSources.workBlocked(level, victim, count);
                    NoticeStore.PlayerNotices pn = NoticeStore.get(level).peek(listener.getUUID());
                    NoticeRecord work = pn.allRecords().stream()
                            .filter(r -> hasKey(r.text, "notice.bmfstown.work.blocked"))
                            .findFirst().orElse(null);
                    h.assertTrue(work != null, "镇民工作受阻记为一条历史事件");
                    long workId = work.id;
                    NoticeSources.residentDied(level, victim);
                    NoticeRecord kept = pn.find(workId);
                    h.assertTrue(kept != null && hasKey(kept.text, "notice.bmfstown.work.blocked")
                                    && pn.historySize() >= 3,
                            "镇民死亡不删除或改写旧工作失败行");
                    h.assertTrue(countKey(level, listener.getUUID(), "notice.bmfstown.danger.died") == 1
                                    && countCategory(level, listener.getUUID(), NoticeCategory.DANGER) == 3,
                            "镇民死亡向本镇追加一条安危通知");
                    NoticeRecord hurt = records(level, listener.getUUID()).stream()
                            .filter(r -> hasKey(r.text, "notice.bmfstown.danger.hurt"))
                            .findFirst().orElse(null);
                    h.assertTrue(hurt != null && hurt.stale(), "目标死亡后提及该镇民的旧记录原位标为失效");
                } finally {
                    drop(level, listener);
                    TownSaveData.get(level).remove(town.id().toString(), null);
                }
            }).thenSucceed();
        } catch (RuntimeException | Error e) {
            drop(level, listener);
            TownSaveData.get(level).remove(town.id().toString(), null);
            throw e;
        }
    }

    @GameTest(template = EMPTY)
    public static void orderProductLabelsCarryLocalizationKeys(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var potion = NoticeSources.productName(level, "alch|minecraft:swiftness|none");
        h.assertTrue(potion.key().equals("item.minecraft.potion.effect.swiftness") && !potion.text().isBlank(),
                "炼金订单产物保存可本地化的药水翻译键，不暴露内部订单键");
        var strong = NoticeSources.productName(level, "alch|minecraft:swiftness|strong");
        h.assertTrue(strong.key().startsWith("item.minecraft.potion.effect.")
                        && !strong.key().contains("alch|"),
                "强化药水订单同样使用翻译键");
        var plank = NoticeSources.productName(level, "minecraft:oak_planks");
        h.assertTrue(plank.key().equals("block.minecraft.oak_planks"), "普通物品订单保存物品翻译键");
        var wheat = NoticeSources.productName(level, "farm|minecraft:wheat");
        h.assertTrue(wheat.key().equals("item.minecraft.wheat"), "农林订单去掉内部前缀后保存物品翻译键");
        var firework = NoticeSources.productName(level, "fw|2|2,14,-,n");
        h.assertTrue(firework.key().startsWith("item.minecraft.") && !firework.key().contains("fw|"),
                "烟火订单产物保存物品翻译键");
        var node = NoticeSources.productNode(level, "alch|minecraft:swiftness|none");
        h.assertTrue(node.kind() == NoticeNode.Kind.TRANS && node.key().equals(potion.key()),
                "订单提示节点使用翻译键交给客户端按语言展开");
        var unknown = NoticeSources.productName(level, "bogus");
        h.assertTrue(unknown.key().isEmpty() && unknown.text().equals("bogus"), "无法解析的产品保留原文兜底");
        h.succeed();
    }
}
