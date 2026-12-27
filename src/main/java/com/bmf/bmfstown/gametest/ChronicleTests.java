package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.block.BulletinBoardBlock;
import com.bmf.bmfstown.block.ModBlocks;
import com.bmf.bmfstown.town.WandererState;
import com.bmf.bmfstown.chronicle.Chronicle;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.network.ChroniclePackets;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.gametest.GameTestHolder;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 城镇纪事持久层契约测试。
 *
 * <p>钉死四件事：同镇键去重（空键可重复）、按序号倒序分页（before 严格小于）、
 * 两镇序号与去重互不串、人物筛选命中 first/second 任一侧。持久化用例把索引和
 * 全部分片走一遍 NBT 存读，验证读档后序号稳定、没有重复、去重键仍然命中。
 */
@GameTestHolder(BmfTown.MOD_ID)
@net.neoforged.neoforge.gametest.PrefixGameTestTemplate(false)
public final class ChronicleTests {

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void dedupesByKeyPerTown(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        UUID town = UUID.randomUUID();
        UUID other = UUID.randomUUID();

        helper.assertTrue(!Chronicle.add(level, town, "", "城镇", "", null, null),
                "空事实不应入账");

        helper.assertTrue(Chronicle.add(level, town, "same", "城镇", "甲", null, null),
                "首次键应写入");
        helper.assertTrue(!Chronicle.add(level, town, "same", "城镇", "乙", null, null),
                "同镇同键第二次应被去重");
        helper.assertTrue(Chronicle.has(level, town, "same"), "去重键应可查到");
        helper.assertTrue(!Chronicle.has(level, town, ""), "空键不应参与去重查询");

        // 去重是镇内口径：别的镇用同一个键不受影响
        helper.assertTrue(Chronicle.add(level, other, "same", "城镇", "丙", null, null),
                "另一镇的同名键应可写入");

        // 空键 = 可重复
        helper.assertTrue(Chronicle.add(level, town, "", "城镇", "丁", null, null),
                "空键第一条应写入");
        helper.assertTrue(Chronicle.add(level, town, "", "城镇", "戊", null, null),
                "空键第二条也应写入");

        List<Chronicle.Entry> all = Chronicle.page(level, town, "", null, Long.MAX_VALUE, 100);
        helper.assertTrue(all.size() == 3, "该镇应有 3 条，实际 " + all.size());
        for (Chronicle.Entry entry : all) {
            helper.assertTrue(!"乙".equals(entry.text()), "被去重的事实不应出现在分页里");
        }
        assertDescendingIds(helper, all);

        helper.assertTrue(Chronicle.testOnlyHasAfterReload(level, town, "same"),
                "去重键应随索引落档");
        helper.assertTrue(Chronicle.testOnlyHasAfterReload(level, other, "same"),
                "另一镇自己的键也应随索引落档");
        helper.assertTrue(!Chronicle.testOnlyHasAfterReload(level, town, "missing"),
                "未记过的键不应命中");
        helper.assertTrue(!Chronicle.testOnlyHasAfterReload(level, UUID.randomUUID(), "same"),
                "重载后去重键不应串到未记录过的镇");
        helper.succeed();
    }

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void pagesDescendingWithStrictBefore(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        UUID town = UUID.randomUUID();
        for (int i = 1; i <= 6; i++) {
            helper.assertTrue(Chronicle.add(level, town, "", i % 2 == 0 ? "even" : "odd",
                    "第" + i + "条", null, null), "第 " + i + " 条应写入");
        }

        List<Chronicle.Entry> all = Chronicle.page(level, town, "", null, Long.MAX_VALUE, 100);
        helper.assertTrue(all.size() == 6, "应有 6 条，实际 " + all.size());
        assertDescendingIds(helper, all);
        helper.assertTrue("第6条".equals(all.get(0).text()), "最新一条应在最前");

        List<Chronicle.Entry> head = Chronicle.page(level, town, "", null, Long.MAX_VALUE, 2);
        helper.assertTrue(head.size() == 2 && head.get(0).id() == all.get(0).id()
                && head.get(1).id() == all.get(1).id(), "limit 应取最新两条");

        long before = all.get(2).id();
        List<Chronicle.Entry> next = Chronicle.page(level, town, "", null, before, 2);
        helper.assertTrue(next.size() == 2 && next.get(0).id() == all.get(3).id()
                && next.get(1).id() == all.get(4).id(), "before 应严格小于，不包含锚点");

        List<Chronicle.Entry> even = Chronicle.page(level, town, "even", null, Long.MAX_VALUE, 100);
        helper.assertTrue(even.size() == 3, "种类筛选应有 3 条，实际 " + even.size());
        for (Chronicle.Entry entry : even) {
            helper.assertTrue("even".equals(entry.kind()), "种类筛选混入了 " + entry.kind());
        }

        helper.assertTrue(Chronicle.page(level, town, "", null, Long.MAX_VALUE, 0).isEmpty(),
                "limit=0 应返回空表");
        helper.assertTrue(Chronicle.page(level, town, "", null, 0L, 10).isEmpty(),
                "before=0 应返回空表");
        helper.succeed();
    }

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void townsKeepIndependentSequences(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();

        helper.assertTrue(Chronicle.add(level, first, "", "城镇", "甲一", null, null), "甲镇首条");
        helper.assertTrue(Chronicle.add(level, first, "", "城镇", "甲二", null, null), "甲镇次条");
        helper.assertTrue(Chronicle.add(level, second, "", "城镇", "乙一", null, null), "乙镇首条");

        List<Chronicle.Entry> a = Chronicle.page(level, first, "", null, Long.MAX_VALUE, 100);
        List<Chronicle.Entry> b = Chronicle.page(level, second, "", null, Long.MAX_VALUE, 100);
        helper.assertTrue(a.size() == 2, "甲镇应有 2 条，实际 " + a.size());
        helper.assertTrue(b.size() == 1, "乙镇应有 1 条，实际 " + b.size());
        helper.assertTrue("甲二".equals(a.get(0).text()) && "甲一".equals(a.get(1).text()),
                "甲镇分页顺序不对");
        helper.assertTrue("乙一".equals(b.get(0).text()), "乙镇分页串镇了");

        // 两镇各自从 1 开始编号
        helper.assertTrue(a.get(1).id() == 1L && a.get(0).id() == 2L,
                "甲镇序号应从 1 起，实际 " + a.get(1).id() + "/" + a.get(0).id());
        helper.assertTrue(b.get(0).id() == 1L, "乙镇序号应独立从 1 起，实际 " + b.get(0).id());
        helper.succeed();
    }

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void filtersByEitherPerson(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        UUID town = UUID.randomUUID();
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        UUID p3 = UUID.randomUUID();

        helper.assertTrue(Chronicle.add(level, town, "", "社交", "甲", p1, null), "甲应写入");
        helper.assertTrue(Chronicle.add(level, town, "", "社交", "乙", null, p1), "乙应写入");
        helper.assertTrue(Chronicle.add(level, town, "", "社交", "丙", p1, p2), "丙应写入");
        helper.assertTrue(Chronicle.add(level, town, "", "社交", "丁", p2, null), "丁应写入");
        helper.assertTrue(Chronicle.add(level, town, "", "社交", "戊", null, null), "戊应写入");

        List<Chronicle.Entry> one = Chronicle.page(level, town, "", p1, Long.MAX_VALUE, 100);
        helper.assertTrue(one.size() == 3, "人物一应命中 3 条，实际 " + one.size());
        helper.assertTrue("丙".equals(one.get(0).text()) && "乙".equals(one.get(1).text())
                && "甲".equals(one.get(2).text()), "人物一命中顺序不对");

        List<Chronicle.Entry> two = Chronicle.page(level, town, "", p2, Long.MAX_VALUE, 100);
        helper.assertTrue(two.size() == 2, "人物二应命中 2 条，实际 " + two.size());
        helper.assertTrue("丁".equals(two.get(0).text()) && "丙".equals(two.get(1).text()),
                "人物二命中顺序不对");

        helper.assertTrue(Chronicle.page(level, town, "", p3, Long.MAX_VALUE, 100).isEmpty(),
                "无关人物不应命中");
        helper.succeed();
    }

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 400)
    public static void persistsAcrossReloadWithoutDuplicates(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        UUID town = UUID.randomUUID();
        helper.assertTrue(Chronicle.add(level, town, "keep", "城镇", "镇口立碑", null, null),
                "带键条目应写入");

        int extra = Chronicle.SHARD_SIZE * 2 + 3; // 跨 3 个分片
        for (int i = 0; i < extra; i++) {
            helper.assertTrue(Chronicle.add(level, town, "", "流水", "第" + i + "条", null, null),
                    "流水第 " + i + " 条应写入");
        }
        int total = extra + 1;

        List<Chronicle.Entry> all = Chronicle.page(level, town, "", null, Long.MAX_VALUE, total + 10);
        helper.assertTrue(all.size() == total, "应有 " + total + " 条，实际 " + all.size());
        assertDescendingIds(helper, all);
        helper.assertTrue("镇口立碑".equals(all.get(all.size() - 1).text()),
                "最早的带键条目应排在最后");

        Set<Long> ids = new HashSet<>();
        for (Chronicle.Entry entry : all) {
            helper.assertTrue(ids.add(entry.id()), "分页出现重复序号 " + entry.id());
        }

        // 整份存读后：全量分页一致（序号稳定、没有重复）
        List<Chronicle.Entry> reloaded = Chronicle.testOnlyPageAfterReload(
                level, town, "", null, Long.MAX_VALUE, total + 10);
        helper.assertTrue(reloaded.size() == all.size(),
                "读档后条数变了：" + reloaded.size() + " / " + all.size());
        for (int i = 0; i < all.size(); i++) {
            helper.assertTrue(all.get(i).id() == reloaded.get(i).id(),
                    "读档后第 " + i + " 条序号变了");
            helper.assertTrue(all.get(i).text().equals(reloaded.get(i).text()),
                    "读档后第 " + i + " 条内容变了");
        }

        // 跨分片分页：锚点落在第二片，返回结果跨过 256/255 的分片边界
        long before = Chronicle.SHARD_SIZE + 1L;
        List<Chronicle.Entry> livePage = Chronicle.page(level, town, "", null, before, 7);
        List<Chronicle.Entry> reloadedPage = Chronicle.testOnlyPageAfterReload(
                level, town, "", null, before, 7);
        helper.assertTrue(livePage.size() == reloadedPage.size(),
                "跨分片分页读档后条数变了");
        for (int i = 0; i < livePage.size(); i++) {
            helper.assertTrue(livePage.get(i).id() == reloadedPage.get(i).id(),
                    "跨分片分页读档后第 " + i + " 条序号变了");
        }

        helper.assertTrue(Chronicle.testOnlyHasAfterReload(level, town, "keep"),
                "去重键应随索引落档");
        helper.succeed();
    }

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void combinedFiltersSurvivePaginationAndReload(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        UUID town = UUID.randomUUID(), a = UUID.randomUUID(), b = UUID.randomUUID();
        long today = TownCalendar.absoluteDay(level);
        // 首条在旧分片，姓名快照与实体是否加载无关；另有同类无关人物及普通事件。
        Chronicle.addNamed(level, town, "join:" + town + ":" + a, "城镇", "甲入镇",
                a, "甲", null, null);
        for (int i = 0; i < Chronicle.SHARD_SIZE; i++) {
            Chronicle.add(level, town, "", "城镇", "同类非里程碑", a, null);
        }
        Chronicle.add(level, town, "join:" + town + ":" + b, "城镇", "乙入镇", b, null);
        Chronicle.add(level, town, "social:first:" + b + ":" + a, "社交", "初识", b, a);
        Chronicle.add(level, town, "skill-max:test:" + a, "成长", "传奇", a, null);
        var first = Chronicle.page(level, town, "故事", a, Long.MAX_VALUE, 2, today, true);
        helper.assertTrue(first.size() == 2 && first.getFirst().text().equals("传奇")
                && first.getLast().text().equals("初识"), "故事+当事人任一侧+日期+层级取最新两条");
        long cursor = first.getLast().id();
        Chronicle.add(level, town, "social:friend:" + b + ":" + a, "社交", "结友", b, a);
        var older = Chronicle.page(level, town, "故事", a, cursor, 2, today, true);
        helper.assertTrue(older.size() == 1 && "甲".equals(older.getFirst().firstName()),
                "插入新事件不影响旧页；跨片按姓名快照命中");
        helper.assertTrue(Chronicle.testOnlyPageAfterReload(level, town, "城镇", a, Long.MAX_VALUE,
                2, today, true).equals(older), "读档后仍按类别、日期、层级和人筛选");
        helper.assertTrue(Chronicle.page(level, town, "城镇", a, Long.MAX_VALUE,
                2, today + 1, true).isEmpty(), "即使有同一人同类事件也不能串日");
        helper.assertTrue(Chronicle.page(level, town, "社交", a, Long.MAX_VALUE,
                5, null, true).size() == 2, "初识和结友都属于人物里程碑");
        helper.assertTrue(Chronicle.page(level, town, "城镇", a, Long.MAX_VALUE,
                300, today, false).size() == Chronicle.SHARD_SIZE + 1, "关闭层级仍保留普通纪事");
        helper.succeed();
    }

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void chronicleCalendarAndRequestRoundTrip(GameTestHelper helper) {
        long epoch = 13;
        long origin = ChroniclePackets.calendarOrigin(epoch);
        helper.assertTrue(origin == 8, "非满月落锚应对齐当月元旦");
        for (long day : new long[]{-1, 0, 7, 8, 13, 15, 16, 104}) {
            helper.assertTrue(TownCalendar.dateOf(epoch, day).equals(TownCalendar.dateOf(0, day - origin)),
                    "纪事与公元日期必须一致，世界日 " + day);
        }
        for (Long day : new Long[]{null, -1L, 0L, 99L}) {
            var q = new ChroniclePackets.Request(UUID.randomUUID().toString(), "城镇",
                    day == null ? null : UUID.randomUUID(), Long.MAX_VALUE, 17, day, day != null);
            var buf = Unpooled.buffer();
            try {
                ChroniclePackets.Request.STREAM_CODEC.encode(buf, q);
                helper.assertTrue(q.equals(ChroniclePackets.Request.STREAM_CODEC.decode(buf))
                        && !buf.isReadable(), "不限日期、公元前、元旦、后续日期及层级应完整往返");
            } finally {
                buf.release();
            }
        }
        helper.succeed();
    }

    /** 走实际服务端组页入口，交错请求两镇；不代替两台图形客户端验收。 */
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void protectedTownsPageIndependently(GameTestHelper h) {
        var level = h.getLevel();
        var alice = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "chronicle_a"));
        var bob = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "chronicle_b"));
        var pos = h.absolutePos(new BlockPos(1, 1, 1));
        String dim = level.dimension().location().toString();
        var a = new Town(UUID.randomUUID(), "甲镇", "a", dim, pos, pos);
        var b = new Town(UUID.randomUUID(), "乙镇", "b", dim, pos.east(), pos.east());
        a.setOwnerId(alice.getUUID());
        b.setOwnerId(bob.getUUID());
        a.addMember(alice.getUUID(), "member_a");
        b.addMember(bob.getUUID(), "member_b");
        String firstTown = a.id().toString(), secondTown = b.id().toString();
        var towns = TownSaveData.get(level);
        towns.add(a);
        towns.add(b);
        try {
            UUID actor = UUID.randomUUID();
            long day = TownCalendar.absoluteDay(level)
                    - ChroniclePackets.calendarOrigin(TownCalendar.get(level).epochDay(level));
            for (int i = 0; i <= ChroniclePackets.PAGE_LIMIT; i++) {
                Chronicle.add(level, a.id(), "skill-max:test" + i + ":" + actor,
                        "成长", "甲" + i, actor, null);
            }
            Chronicle.add(level, a.id(), "join:" + a.id() + ":" + actor, "城镇", "错类", actor, null);
            Chronicle.add(level, a.id(), "skill-max:other", "成长", "他人", UUID.randomUUID(), null);
            Chronicle.add(level, a.id(), "", "成长", "普通", actor, null);
            Chronicle.add(level, b.id(), "", "城镇", "仅乙镇可见", actor, null);
            var reqA = new ChroniclePackets.Request(firstTown, "成长", actor, Long.MAX_VALUE, 10, day, true);
            var reqB = new ChroniclePackets.Request(secondTown, "", null, Long.MAX_VALUE, 10, null, false);
            var first = ChroniclePackets.pageFor(alice, reqA);
            var other = ChroniclePackets.pageFor(bob, reqB);
            h.assertTrue(first.allowed() && first.hasMore() && first.entries().size() == ChroniclePackets.PAGE_LIMIT
                    && first.entries().stream().allMatch(r -> r.text().startsWith("甲") && r.day() == day)
                    && first.entries().getLast().id() == 2, "按人物、日期、类别和层级先筛选再截页");
            h.assertTrue(other.allowed() && !other.hasMore() && other.entries().size() == 1
                    && other.entries().getFirst().text().equals("仅乙镇可见"), "同 token 的另一名玩家只读本镇");
            var next = new ChroniclePackets.Request(firstTown, "成长", actor, first.entries().getLast().id(),
                    11, day, true);
            var last = ChroniclePackets.pageFor(alice, next);
            h.assertTrue(last.allowed() && !last.hasMore() && last.entries().size() == 1
                    && last.entries().getFirst().id() == 1, "末页严格排除上一页游标");
            var empty = ChroniclePackets.pageFor(alice, new ChroniclePackets.Request(firstTown,
                    "成长", actor, Long.MAX_VALUE, 12, day + 1, true));
            h.assertTrue(empty.allowed() && empty.entries().isEmpty() && !empty.hasMore(), "空日期不等于无权限");
            for (var denied : List.of(ChroniclePackets.pageFor(alice, reqB), ChroniclePackets.pageFor(bob, reqA),
                    ChroniclePackets.pageFor(bob, next), ChroniclePackets.pageFor(alice, new ChroniclePackets.Request(
                    UUID.randomUUID().toString(), "", null, Long.MAX_VALUE, 13, null, false)))) {
                h.assertTrue(!denied.allowed() && !denied.hasMore() && denied.entries().isEmpty(),
                        "拒绝跨镇、跨页和未知城镇请求，不能泄漏普通记录或里程碑");
            }
            h.assertTrue(b.removeMember(bob.getUUID()) == null && !ChroniclePackets.pageFor(alice, reqB).allowed(),
                    "最后成员不可移除，其他玩家不能查阅");
            var legacy = new Town(UUID.randomUUID(), "legacy", "", dim, pos, pos);
            h.assertTrue(ChroniclePackets.canRead(alice, legacy), "历史空名单仍兼容");
        } finally {
            towns.remove(firstTown, null);
            towns.remove(secondTown, null);
        }
        h.succeed();
    }

    @GameTest(template = "smoketests.empty3x3x3", batch = "chronicle_board")
    public static void boardLegacyAndTransforms(GameTestHelper h) {
        var old = new CompoundTag();
        old.putString("Name", "bmfstown:bulletin_board");
        var blocks = BuiltInRegistries.BLOCK.asLookup();
        var board = NbtUtils.readBlockState(blocks, old);
        h.assertTrue(board.is(ModBlocks.BULLETIN_BOARD.get())
                && board.getValue(BulletinBoardBlock.FACING) == Direction.NORTH, "无朝向旧方块应按朝北读取");
        var pos = h.absolutePos(new BlockPos(1, 1, 1));
        for (var facing : Direction.Plane.HORIZONTAL) {
            var state = board.setValue(BulletinBoardBlock.FACING, facing);
            h.assertTrue(NbtUtils.readBlockState(blocks, NbtUtils.writeBlockState(state)).equals(state),
                    "朝向读档不一致：" + facing);
            for (var rotation : Rotation.values()) {
                h.assertTrue(state.rotate(rotation).getValue(BulletinBoardBlock.FACING) == rotation.rotate(facing),
                        "旋转错误：" + facing + "/" + rotation);
            }
            for (var mirror : Mirror.values()) {
                h.assertTrue(state.mirror(mirror).getValue(BulletinBoardBlock.FACING) == mirror.mirror(facing),
                        "镜像错误：" + facing + "/" + mirror);
            }
            var rackFacing = com.bmf.bmfstown.block.TackRackBlock.FACING;
            var rack = ModBlocks.TACK_RACK.get().defaultBlockState().setValue(rackFacing, facing);
            h.assertTrue(NbtUtils.readBlockState(blocks, NbtUtils.writeBlockState(rack)).equals(rack),
                    "马具架朝向读档不一致：" + facing);
            for (var rotation : Rotation.values()) {
                h.assertTrue(rack.rotate(h.getLevel(), pos, rotation).getValue(rackFacing) == rotation.rotate(facing),
                        "马具架旋转错误：" + facing + "/" + rotation);
            }
            for (var mirror : Mirror.values()) {
                var mirrored = rack.mirror(mirror);
                var expected = mirror.mirror(facing);
                h.assertTrue(mirrored.getValue(rackFacing) == expected,
                        "马具架镜像错误：" + facing + "/" + mirror);
                var box = mirrored.getShape(h.getLevel(), pos).bounds();
                h.assertTrue((box.getXsize() > box.getZsize()) == (expected.getAxis() == Direction.Axis.Z),
                        "马具架镜像后的轮廓方向应与变换后的文字/模型朝向一致：" + facing + "/" + mirror);
            }
            h.assertTrue(net.minecraft.world.level.block.Block.isShapeFullBlock(state.getShape(h.getLevel(), pos))
                    && net.minecraft.world.level.block.Block.isShapeFullBlock(state.getCollisionShape(h.getLevel(), pos)),
                    "公告栏的轮廓和碰撞应为完整一格：" + facing);
        }
        h.succeed();
    }

    /** 实际方块入口；FakePlayer 不渲染屏幕，打开包与页面请求分别校验。 */
    @GameTest(template = "smoketests.empty3x3x3", batch = "chronicle_board")
    public static void boardOpensForItsTownOnly(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(1, 1, 1));
        var board = ModBlocks.BULLETIN_BOARD.get().defaultBlockState();
        level.setBlockAndUpdate(pos, board);
        var hit = new BlockHitResult(pos.getCenter(), Direction.NORTH, pos, false);
        class Reader extends FakePlayer {
            int chat, actionBar;
            Reader(ServerLevel world) {
                super(world, new GameProfile(UUID.randomUUID(), "board_reader"));
            }
            @Override public void displayClientMessage(Component text, boolean overlay) {
                if (overlay) actionBar++;
                else chat++;
            }
        }
        var reader = new Reader(level);
        reader.setPos(pos.east().getBottomCenter());
        var towns = TownSaveData.get(level);
        String dim = level.dimension().location().toString();
        var host = new Town(UUID.randomUUID(), "甲镇", "a", dim, pos, pos);
        var neighbor = new Town(UUID.randomUUID(), "乙镇", "b", dim, pos.east(), pos.east());
        host.addMember(UUID.randomUUID(), "host");
        neighbor.setOwnerId(reader.getUUID());
        var switches = WandererState.get(level);
        towns.add(neighbor);
        try {
            board.useWithoutItem(level, reader, hit);
            h.assertTrue(BulletinBoardBlock.resolveTown(level, pos) == null
                    && reader.actionBar == 1 && reader.chat == 0, "无归属不能退回玩家脚下的城镇");
            towns.add(host);
            h.assertTrue(BulletinBoardBlock.resolveTown(level, pos) == host
                    && BulletinBoardBlock.resolveTown(level, reader.blockPosition()) == neighbor,
                    "跨界访问只看公告栏坐标");
            board.useWithoutItem(level, reader, hit);
            reader.setShiftKeyDown(true);
            board.useWithoutItem(level, reader, hit);
            h.assertTrue(reader.actionBar == 3 && reader.chat == 0 && switches.isEnabled(host.id()),
                    "无权限既不得读也不得切换过客");
            host.addMember(reader.getUUID(), "member");
            board.useWithoutItem(level, reader, hit);
            h.assertTrue(switches.isEnabled(host.id()) && switches.isEnabled(neighbor.id()) && reader.chat == 0,
                    "潜行阅读不修改本镇或邻镇政策");
            board.useWithoutItem(level, reader, hit);
            reader.setShiftKeyDown(false);
            Chronicle.add(level, host.id(), "", "奇闻", "本镇异闻", null, null);
            Chronicle.add(level, host.id(), "", "成长", "成长事件", null, null);
            Chronicle.add(level, neighbor.id(), "", "奇闻", "邻镇异闻", null, null);
            board.useWithoutItem(level, reader, hit);
            h.assertTrue(reader.chat == 0 && reader.actionBar == 3 && switches.isEnabled(host.id()),
                    "正常阅读不得输出聊天或切换过客");
            var open = new ChroniclePackets.OpenBoard(pos, host.id(), host.name());
            var buf = Unpooled.buffer();
            try {
                ChroniclePackets.OpenBoard.STREAM_CODEC.encode(buf, open);
                h.assertTrue(open.equals(ChroniclePackets.OpenBoard.STREAM_CODEC.decode(buf))
                        && !buf.isReadable(), "公告栏打开包应无损携带板坐标及本镇标识、名称");
            } finally {
                buf.release();
            }
            var req = new ChroniclePackets.Request(open.townId().toString(), "奇闻", null,
                    Long.MAX_VALUE, 1, null, false);
            var page = ChroniclePackets.pageFor(reader, req);
            h.assertTrue(page.allowed() && page.entries().size() == 1
                    && page.entries().getFirst().text().equals("本镇异闻"), "按所属镇及奇闻双重筛选");
            host.removeMember(reader.getUUID());
            h.assertTrue(!ChroniclePackets.pageFor(reader, req).allowed(), "打开后撤销成员权限必须即时拒绝再读");
        } finally {
            towns.remove(host.id().toString(), null);
            towns.remove(neighbor.id().toString(), null);
        }
        h.succeed();
    }

    private static void assertDescendingIds(GameTestHelper helper, List<Chronicle.Entry> entries) {
        for (int i = 0; i + 1 < entries.size(); i++) {
            helper.assertTrue(entries.get(i).id() > entries.get(i + 1).id(),
                    "序号未严格倒序：" + entries.get(i).id() + " -> "
                            + entries.get(i + 1).id());
        }
    }

    private ChronicleTests() {
    }
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void foreignKindsPreserveOldShardsAndIsolation(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        UUID ourTown = UUID.randomUUID(), other = UUID.randomUUID(), a = UUID.randomUUID(), b = UUID.randomUUID();
        long day = 42;
        Chronicle.addNamedAt(level, ourTown, "visit:old", "城镇", "来客",
                a, "甲", null, "", List.of(new Chronicle.Guest(b, "乙")), day);
        Chronicle.addNamedAt(level, ourTown, "hostile:defended:old", "奇闻", "击退来袭",
                null, "", null, "", List.of(), day);
        Chronicle.addNamedAt(level, ourTown, "foreign:trade:one", "贸易", "成交",
                null, "", null, "", List.of(), day);
        h.assertTrue(!Chronicle.addNamedAt(level, ourTown, "foreign:trade:one", "贸易", "重复",
                null, "", null, "", List.of(), day), "同一交易批次去重");
        Chronicle.addNamedAt(level, other, "foreign:trade:one", "贸易", "另一镇",
                null, "", null, "", List.of(), day);
        h.assertTrue(Chronicle.page(level, ourTown, "外交", b, Long.MAX_VALUE, 10, day, false).size() == 1,
                "旧来访按来源重分类，同行人物可查");
        h.assertTrue(Chronicle.page(level, ourTown, "城镇", null, Long.MAX_VALUE, 10).isEmpty(),
                "来访不再混于城镇分类");
        h.assertTrue(Chronicle.testOnlyPageAfterReload(level, ourTown, "冲突", null,
                Long.MAX_VALUE, 10, day, false).size() == 1, "旧守胜在重载仍归冲突");
        var trades = Chronicle.testOnlyPageAfterReload(level, ourTown, "贸易", null,
                Long.MAX_VALUE, 10, day, false);
        h.assertTrue(trades.size() == 1 && trades.getFirst().text().equals("成交"), "另镇交易不泄露");
        h.succeed();
    }
}
