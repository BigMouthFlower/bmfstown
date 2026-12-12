package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.menu.ResidentMenuProvider;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

/** 与菜单共用同一服务端履历回包入口；不模拟或发送客户端网络流量。 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class LedgerAccessTests {
    private static final String TEMPLATE = "smoketests.empty3x3x3";

    private static void open(FakePlayer viewer, Resident resident, boolean handbook) {
        viewer.containerMenu = new ResidentMenuProvider(resident, handbook)
                .createMenu(1, viewer.getInventory(), viewer);
    }

    @GameTest(template = TEMPLATE)
    public static void ledgerFollowsOpenPanel(GameTestHelper h) {
        var viewer = new FakePlayer(h.getLevel(), new GameProfile(UUID.randomUUID(), "ledger_local"));
        var a = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(1, 1, 1));
        var b = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(2, 1, 1));
        viewer.setPos(a.position());
        a.remember("ledger:test", 1, "甲的经历");
        open(viewer, a, false);
        var stats = ModNetworking.ledgerFor(viewer, a, -1);
        h.assertTrue(stats != null && stats.entityId() == a.getId() && stats.experiences().isEmpty(),
                "近距离开放统计页，不夹带个人经历");
        var first = ModNetworking.ledgerFor(viewer, a, 0);
        h.assertTrue(first != null && first.experiences().size() == 1
                && first.experiences().getFirst().text().equals("甲的经历"), "经历页返回目标镇民的经历");
        h.assertTrue(ModNetworking.ledgerFor(viewer, b, 0) == null, "近处另一人的经历不属于当前面板");
        open(viewer, b, false);
        h.assertTrue(ModNetworking.ledgerFor(viewer, a, -1) == null, "切换对象后旧统计请求失效");
        viewer.setPos(b.position().add(32, 0, 0));
        h.assertTrue(ModNetworking.ledgerFor(viewer, b, 0) == null, "近距面板走远即失效");
        viewer.setPos(b.position());
        viewer.containerMenu = viewer.inventoryMenu;
        h.assertTrue(ModNetworking.ledgerFor(viewer, b, 0) == null, "关面板后不再生成回包");
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void ledgerRechecksHandbookVisibility(GameTestHelper h) {
        var level = h.getLevel();
        var viewer = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "ledger_book"));
        var a = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(1, 1, 1));
        var town = new Town(UUID.randomUUID(), "履历镇", "tester", level.dimension().location().toString(),
                h.absolutePos(BlockPos.ZERO), h.absolutePos(new BlockPos(2, 2, 2)));
        TownSaveData.get(level).add(town);
        try {
            a.getIdentity().setTownId(town.id());
            viewer.setPos(a.position().add(32, 0, 0));
            open(viewer, a, true);
            h.assertTrue(ModNetworking.ledgerFor(viewer, a, 0) != null, "旧镇未启用保护，手册免距离");
            town.addMember(UUID.randomUUID(), "other");
            town.addMember(viewer.getUUID(), "viewer");
            h.assertTrue(ModNetworking.ledgerFor(viewer, a, 0) != null, "手册成员可远读");
            town.removeMember(viewer.getUUID());
            h.assertTrue(ModNetworking.ledgerFor(viewer, a, 0) == null, "手册权限移除后不再生成回包");
            town.addMember(viewer.getUUID(), "viewer");
            a.getIdentity().setTownId(null);
            h.assertTrue(ModNetworking.ledgerFor(viewer, a, -1) == null, "离镇后远程手册不再有效");
            a.getIdentity().setTownId(town.id());
            a.discard();
            h.assertTrue(ModNetworking.ledgerFor(viewer, a, 0) == null, "镇民已卸载不生成回包");
        } finally {
            TownSaveData.get(level).remove(town.id().toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void ledgerSeparatesDeathFromAwareness(GameTestHelper h) {
        var level = h.getLevel();
        var viewer = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "ledger_dates"));
        var resident = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(1, 1, 1));
        viewer.setPos(resident.position());
        open(viewer, resident, false);
        var memory = resident.getMemoryState();
        long epoch = com.bmf.bmfstown.calendar.TownCalendar.get(level).epochDay(level);
        memory.remember("loss:" + UUID.randomUUID(), epoch + 12, "好友去世", epoch - 10);
        memory.remember("learned-book:example", epoch + 11, "学成");
        memory.remember("join:" + UUID.randomUUID(), epoch + 10, "入镇");
        memory.remember("social:first:example", epoch + 9, "初识");
        memory.remember("social:friend:example", epoch + 8, "结友");
        memory.remember("skill-max:example", epoch + 7, "传奇");
        memory.loadFrom(memory.save());
        var ledger = ModNetworking.ledgerFor(viewer, resident, 0);
        var buf = io.netty.buffer.Unpooled.buffer();
        try {
            ModNetworking.LedgerDataPayload.STREAM_CODEC.encode(buf, ledger);
            var decoded = ModNetworking.LedgerDataPayload.STREAM_CODEC.decode(buf);
            var rows = decoded.experiences();
            h.assertTrue(ledger.equals(decoded) && !buf.isReadable() && decoded.experienceTotal() == 6
                            && rows.size() == ModNetworking.LedgerRequestPayload.EXPERIENCE_PAGE_SIZE,
                    "经历只传当前页，序列化往返不变");
            var rest = ModNetworking.ledgerFor(viewer, resident, 1);
            var loss = rest.experiences().getLast();
            var informed = com.bmf.bmfstown.calendar.TownCalendar.dateOf(epoch, epoch + 12);
            var death = com.bmf.bmfstown.calendar.TownCalendar.dateOf(epoch, epoch - 10);
            h.assertTrue(loss.milestone() && death.equals(loss.deathDate()) && loss.year() == informed.year()
                            && loss.month() == informed.month() && loss.day() == informed.day(),
                    "知情日决定排序，死亡日独立按同一纪元换算，允许跨纪元");
            h.assertTrue(rows.stream().allMatch(row -> row.milestone() && row.deathDate() == null)
                            && rows.getFirst().text().equals("传奇") && rows.getLast().text().equals("入镇"),
                    "按日正序，保留结友及专业首次满级");
            h.assertTrue(rest.experiences().size() == 2 && !rest.experiences().getFirst().milestone()
                            && rest.experiences().getFirst().deathDate() == null && loss.text().equals("好友去世"),
                    "普通学成与经历型铭记区分，不伪造死亡日");
        } finally {
            buf.release();
        }
        h.succeed();
    }

    private LedgerAccessTests() {}
}
