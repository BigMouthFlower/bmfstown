package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.network.SpeechPackets;
import com.bmf.bmfstown.network.TownSpeechPackets;
import com.bmf.bmfstown.network.TownSpeechPackets.Request;
import com.bmf.bmfstown.network.TownSpeechPackets.Response;
import com.bmf.bmfstown.social.DialogEngine;
import com.bmf.bmfstown.social.TownSpeechHistory;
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
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class TownSpeechHistoryTests {
    private static final String ROOM = "fireworkstests.room13x6x11";

    @GameTest(template = ROOM)
    public static void townLogRecordsOnceWithoutListenersAndKeepsSpeakerSnapshot(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(1, 1, 3));
        var town = new Town(UUID.randomUUID(), "甲镇", "a", level.dimension().location().toString(), pos, pos);
        var owner = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "town_owner"));
        town.setOwnerId(owner.getUUID());
        town.addMember(owner.getUUID(),"registered");
        town.addMember(UUID.randomUUID(), "member");
        var towns = TownSaveData.get(level);
        towns.add(town);
        try {
            var a = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(1, 1, 3));
            var b = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(3, 1, 3));
            a.getIdentity().setTownId(town.id());
            b.getIdentity().setTownId(town.id());
            var id = a.getUUID();
            var oldName = a.getName().copy();
            var body = Component.translatable("dialog.bmfstown.plaza.like", Items.BREAD.getDescription());
            long pair = DialogEngine.newConversationId();
            var data = TownSpeechHistory.get(level, town.id());
            h.assertTrue(data.before(Long.MAX_VALUE).entries().isEmpty(), "旧镇不补造台词");
            h.assertTrue(DialogEngine.sayDirect(a, body, pair) && !DialogEngine.sayDirect(a, body, pair),
                    "首句成功，嘴忙拒绝不能入档");
            SpeechPackets.deliverTest(level, a, Component.literal("debug"), 0);
            h.assertTrue(DialogEngine.sayDirect(b, Component.translatable("dialog.bmfstown.plaza.also_like",
                    Items.BREAD.getDescription()), pair), "另一人正常接话");
            a.setCustomName(Component.literal("renamed"));
            a.discard();
            var reg = level.registryAccess();
            var page = data.before(Long.MAX_VALUE);
            h.assertTrue(data.isDirty() && page.entries().size() == 2
                    && page.entries().getFirst().sequence() < page.entries().getLast().sequence(),
                    "无听众仍按顺序记入两句，排除调试语句和被拒绝的发言");
            var saved = data.save(new CompoundTag(), reg);
            h.assertTrue(TownSpeechHistory.load(saved, reg).before(Long.MAX_VALUE).equals(page)
                    && TownSpeechHistory.load(new CompoundTag(), reg).before(Long.MAX_VALUE).entries().isEmpty(),
                    "NBT 往返及无历史的旧存档");
            var request = new Request(town.id(), Long.MAX_VALUE, 1);
            var reply = TownSpeechPackets.pageFor(owner, request);
            var line = reply.lines().getFirst();
            long storedGroup = page.entries().getFirst().conversation();
            h.assertTrue(storedGroup > 0 && line.speakerUuid().equals(id) && line.speakerName().equals(oldName)
                    && line.body().equals(body) && line.conversationId() == storedGroup
                    && reply.lines().getLast().conversationId() == storedGroup && line.paired()
                    && line.dayTime() == level.getDayTime() && line.gameTime() == level.getGameTime(),
                    "改名、离场不影响发言时的姓名、身份、动态译文和会话");
            var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), reg, ConnectionType.NEOFORGE);
            try {
                Request.CODEC.encode(buf, request);
                Response.CODEC.encode(buf, reply);
                h.assertTrue(Request.CODEC.decode(buf).equals(request) && Response.CODEC.decode(buf).equals(reply)
                        && !buf.isReadable(), "请求与完整页面往返保留动态译文、顺序和会话");
            } finally {
                buf.release();
            }
        } finally {
            towns.remove(town.id().toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void townLogReloadSeparatesReusedLiveConversationId(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(1, 1, 3));
        var town = new Town(UUID.randomUUID(), "甲镇", "a", level.dimension().location().toString(), pos, pos);
        var towns = TownSaveData.get(level);
        towns.add(town);
        try {
            var a = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(1, 1, 3));
            var b = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(3, 1, 3));
            a.getIdentity().setTownId(town.id());
            b.getIdentity().setTownId(town.id());
            long reused = 1L;
            SpeechPackets.deliver(level, a, Component.literal("first session opening"), reused);
            SpeechPackets.deliver(level, b, Component.literal("first session reply"), reused);
            var original = TownSpeechHistory.get(level, town.id());
            var saved = original.save(new CompoundTag(), level.registryAccess());
            var reloaded = TownSpeechHistory.load(saved, level.registryAccess());
            level.getServer().overworld().getDataStorage().set("bmfstown_speech_" + town.id(), reloaded);
            SpeechPackets.deliver(level, a, Component.literal("second session opening"), reused);
            SpeechPackets.deliver(level, b, Component.literal("second session reply"), reused);
            var lines = reloaded.before(Long.MAX_VALUE).entries();
            h.assertTrue(lines.size() == 4, "重新加载同一城镇记录后保留旧句并追加新句");
            long oldGroup = lines.getFirst().conversation(), newGroup = lines.getLast().conversation();
            h.assertTrue(oldGroup == original.before(Long.MAX_VALUE).entries().getFirst().conversation()
                    && oldGroup > 0 && newGroup > 0 && oldGroup != newGroup
                    && lines.get(1).conversation() == oldGroup && lines.get(2).conversation() == newGroup,
                    "重启复用临时会话号不能误并；旧组号和各自组内接续保持");
        } finally {
            towns.remove(town.id().toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void townLogChecksEveryPageAndBoundsLegacyAccess(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(1, 1, 1));
        var town = new Town(UUID.randomUUID(), "甲镇", "a", level.dimension().location().toString(), pos, pos);
        var player = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "town_reader"));
        var towns = TownSaveData.get(level);
        towns.add(town);
        try {
            player.setPos(pos.getCenter());
            h.assertTrue(TownSpeechPackets.canRead(player, town), "无白名单旧镇允许在镇内查阅");
            player.setPos(pos.getCenter().add(50, 0, 0));
            h.assertTrue(!TownSpeechPackets.canRead(player, town), "无白名单的旧镇不能被远程列举");
            town.addMember(player.getUUID(), "reader");
            town.addMember(UUID.randomUUID(), "other");
            var a = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(1, 1, 1));
            a.getIdentity().setTownId(town.id());
            int limit = Config.TOWN_SPEECH_LIMIT.get();
            for (int i = 0; i <= limit; i++) {
                SpeechPackets.deliver(level, a, Component.literal(Integer.toString(i)), 0);
            }
            var first = TownSpeechPackets.pageFor(player, new Request(town.id(), Long.MAX_VALUE, 1));
            h.assertTrue(first.lines().size() == TownSpeechHistory.PAGE_SIZE
                    && first.lines().getLast().body().getString().equals(Integer.toString(limit)),
                    "远端成员只请求一页，首次返回最新发言");
            long cursor = first.older();
            int expected = limit - TownSpeechHistory.PAGE_SIZE;
            for (int i = 0; cursor > 0 && i <= limit / TownSpeechHistory.PAGE_SIZE; i++) {
                var page = TownSpeechPackets.pageFor(player, new Request(town.id(), cursor, i + 2));
                for (var line : page.lines().reversed())
                    h.assertTrue(line.body().getString().equals(Integer.toString(expected--)), "严格向前，无重页、漏页");
                cursor = page.older();
            }
            h.assertTrue(cursor == 0 && expected == 0, "只保留最近配置条数");
            town.removeMember(player.getUUID());
            var denied = TownSpeechPackets.pageFor(player, new Request(town.id(), 15, 5));
            h.assertTrue(denied.town().equals(TownSpeechPackets.AUTO) && denied.name().isEmpty()
                    && denied.lines().isEmpty() && denied.older() == 0 && denied.nextTown().equals(TownSpeechPackets.AUTO),
                    "撤权后即使持有旧游标也不能取得内容、镇名或关联镇");
        } finally {
            towns.remove(town.id().toString(), null);
        }
        h.succeed();
    }
}
