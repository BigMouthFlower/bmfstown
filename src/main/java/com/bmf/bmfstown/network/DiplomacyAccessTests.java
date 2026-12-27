package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.pet.AnimalNames;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Wolf;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DiplomacyAccessTests {
    private static final String TEMPLATE = "smoketests.empty3x3x3";

    @GameTest(template = TEMPLATE)
    public static void diplomacyRechecksAuthorization(GameTestHelper h) {
        var level = h.getLevel();
        var fake = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "diplomacy_reader"));
        var owner = UUID.randomUUID();
        var town = new Town(UUID.randomUUID(), "外交测试镇", "owner", level.dimension().location().toString(),
                h.absolutePos(BlockPos.ZERO), h.absolutePos(new BlockPos(2, 2, 2)));
        town.addMember(owner, "owner");
        TownSaveData.get(level).add(town);
        try {
            var request = new DiplomacyPackets.Request(town.id(), Optional.empty(), true, 0, 210, -1);
            var blocked = DiplomacyPackets.pageFor(fake, request);
            h.assertTrue(!blocked.allowed() && blocked.neighbors().isEmpty() && blocked.details().isEmpty()
                    && blocked.token() == 210, "伪造其他镇的请求不能读外交资料");
            town.addMember(fake.getUUID(), fake.getName().getString());
            h.assertTrue(!DiplomacyPackets.pageFor(fake,
                    new DiplomacyPackets.Request(town.id(), Optional.empty(), false, Integer.MAX_VALUE, 9, -1)).allowed(),
                    "超范围分页拒绝");
            h.assertTrue(!DiplomacyPackets.pageFor(fake,
                    new DiplomacyPackets.Request(town.id(), Optional.of(UUID.randomUUID()), false, 0, 9, 1)).allowed(),
                    "详情请求不能夹带接待开关写入");
            var allowed = DiplomacyPackets.pageFor(fake, request);
            h.assertTrue(allowed.allowed() && allowed.neighbors().size() <= 12 && allowed.details().size() == 2 * allowed.neighbors().size(),
                    "成员可看有界的一页邻镇");
            var calendarPage = DiplomacyPackets.pageFor(fake,
                    new DiplomacyPackets.Request(town.id(), Optional.empty(), true, 0, 211, -1, true));
            h.assertTrue(calendarPage.allowed() && calendarPage.neighbors().isEmpty()
                            && calendarPage.calendar().isEmpty() && calendarPage.calendarMessages().size() == 1,
                    "季历视图无广场时明确提示且不返回伪造商路");
            town.removeMember(fake.getUUID());
            h.assertTrue(!DiplomacyPackets.pageFor(fake, request).allowed(), "旧请求不能绕过刚被撤销的权限");
        } finally {
            TownSaveData.get(level).remove(town.id().toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void diplomacyTransportsComponents(GameTestHelper h) {
        var response = new DiplomacyPackets.Response(44, true, 3, 1, List.of(),
                List.of(Component.translatable("gui.bmfstown.diplomacy.blocks", 2043), Component.literal("青梧")));
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess());
        try {
            DiplomacyPackets.Response.STREAM_CODEC.encode(buf, response);
            var decoded = DiplomacyPackets.Response.STREAM_CODEC.decode(buf);
            h.assertTrue(response.equals(decoded) && !buf.isReadable()
                            && decoded.libraryOpen() && !decoded.mayConfigureLibrary(),
                    "组页序号、权限、中文与客户端翻译等价往返");
            var rows = List.of(new DiplomacyPackets.NeighborRow(UUID.randomUUID(), "青梧", 2043));
            var list = new DiplomacyPackets.Response(45, true, 1, 0, rows,
                    List.of(Component.literal("友好 +3"), Component.literal("东 · 人口：12 人")));
            DiplomacyPackets.Response.STREAM_CODEC.encode(buf, list);
            var copy = DiplomacyPackets.Response.STREAM_CODEC.decode(buf);
            var legacy = new DiplomacyPackets.Response(46, true, 1, 0, rows, List.of());
            h.assertTrue(!buf.isReadable() && copy.equals(list) && copy.standing(0).getString().equals("友好 +3")
                            && copy.geography(0).getString().equals("东 · 人口：12 人")
                            && copy.standing(1).getString().isEmpty() && legacy.standing(0).getString().isEmpty(),
                    "列表同行关系与方位往返，旧响应不得错配标签");
        } finally {
            buf.release();
        }
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void diplomacyCalendarRoundTripsAndKeepsOldConstructors(GameTestHelper h) {
        var row = new DiplomacyPackets.CalendarRow(UUID.randomUUID(), "青梧",
                Component.translatable("diplomacy.bmfstown.calendar.route.named", "青梧",
                        Component.translatable("diplomacy.bmfstown.season.0"), Component.literal("date"),
                        Component.translatable("diplomacy.bmfstown.calendar.days", 3),
                        Component.translatable("diplomacy.bmfstown.calendar.status.scheduled")));
        var notice = Component.translatable("diplomacy.bmfstown.calendar.status.no_route");
        var response = new DiplomacyPackets.Response(47, true, 2, 0, List.of(), List.of(), "", List.of(row), List.of(notice));
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess());
        try {
            DiplomacyPackets.Response.STREAM_CODEC.encode(buf, response);
            var decoded = DiplomacyPackets.Response.STREAM_CODEC.decode(buf);
            var oldSix = new DiplomacyPackets.Response(48, true, 1, 0, List.of(), List.of());
            var oldSeven = new DiplomacyPackets.Response(49, true, 1, 0, List.of(), List.of(), "");
            var decodedRow = decoded.calendar().getFirst();
            var decodedNotice = decoded.calendarMessages().getFirst();
            h.assertTrue(!buf.isReadable()
                            && decoded.token() == response.token()
                            && decoded.allowed() == response.allowed()
                            && decoded.pages() == response.pages()
                            && decoded.libraryFlags() == response.libraryFlags()
                            && decoded.neighbors().equals(response.neighbors())
                            && decoded.details().equals(response.details())
                            && decoded.progress().equals(response.progress())
                            && decoded.calendar().size() == 1
                            && decodedRow.id().equals(row.id())
                            && decodedRow.name().equals(row.name())
                            && decodedRow.line().getContents()
                                    instanceof net.minecraft.network.chat.contents.TranslatableContents lineText
                            && lineText.getKey().equals("diplomacy.bmfstown.calendar.route.named")
                            && lineText.getArgs().length == 5
                            && decodedRow.line().getString().equals(row.line().getString())
                            && decoded.calendarMessages().size() == 1
                            && decodedNotice.getContents()
                                    instanceof net.minecraft.network.chat.contents.TranslatableContents noticeText
                            && noticeText.getKey().equals("diplomacy.bmfstown.calendar.status.no_route")
                            && decodedNotice.getString().equals(notice.getString())
                            && oldSix.calendar().isEmpty() && oldSix.calendarMessages().isEmpty()
                            && oldSeven.calendar().isEmpty() && oldSeven.calendarMessages().isEmpty(),
                    "季历行与提示可往返，旧六参、七参构造保持兼容");
        } finally {
            buf.release();
        }
        var request = new DiplomacyPackets.Request(UUID.randomUUID(), Optional.empty(), false, 0, 5, -1, true);
        h.assertTrue(request.calendar() && !new DiplomacyPackets.Request(request.host(), Optional.empty(),
                        false, 0, 5, -1).calendar(), "请求可切换季历视图且旧六参构造默认列表");
        h.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void animalNamesPreserveExistingAndSave(GameTestHelper h) {
        Wolf first = h.spawn(EntityType.WOLF, new BlockPos(1, 1, 1));
        first.setCustomName(Component.literal("玩家原名"));
        AnimalNames.ensureNamed(first);
        h.assertTrue(first.getName().getString().equals("玩家原名"), "不改命名牌");
        Wolf freshlyNamed = h.spawn(EntityType.WOLF, new BlockPos(2, 1, 1));
        AnimalNames.ensureNamed(freshlyNamed);
        h.assertTrue(freshlyNamed.hasCustomName(), "未命名动物获得名字");
        var expected = freshlyNamed.getName().getString();
        CompoundTag tag = freshlyNamed.saveWithoutId(new CompoundTag());
        Wolf loaded = EntityType.WOLF.create(h.getLevel());
        loaded.load(tag);
        AnimalNames.ensureNamed(loaded);
        h.assertTrue(loaded.hasCustomName() && expected.equals(loaded.getName().getString())
                && loaded.getOwnerUUID() == null, "原版NBT保留名字且不伪造驯服者");
        h.succeed();
    }

    private DiplomacyAccessTests() {}
}
