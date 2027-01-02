package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.chronicle.Chronicle;
import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SocialNoticeTests {
    private static final class Listener extends FakePlayer {
        final ServerLevel level;
        int meetings;
        int chatFriendships;
        int chimes;

        Listener(ServerLevel level, String name, BlockPos pos) {
            super(level, new GameProfile(UUID.randomUUID(), name));
            this.level = level;
            setPos(pos.getBottomCenter());
        }

        @Override
        public void displayClientMessage(Component text, boolean actionBar) {
            if (actionBar) return;
            String message = text.getString();
            if (message.contains("初次相识")) meetings++;
            if (text.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents notice
                    && notice.getKey().equals("chronicle.bmfstown.local.friendship")) chatFriendships++;
        }

        @Override
        public void playNotifySound(SoundEvent sound, SoundSource source, float volume, float pitch) {
            if (sound == SoundEvents.EXPERIENCE_ORB_PICKUP && source == SoundSource.PLAYERS) chimes++;
        }

        /** 结友公告已迁移到通知：只认发给本人的社交类结友记录，且名字参数非空。 */
        int friendships() {
            int n = 0;
            for (var r : NoticeTests.records(level, getUUID())) {
                if (r.category != com.bmf.bmfstown.notice.NoticeCategory.SOCIAL) continue;
                var text = r.text;
                if (text.kind() == com.bmf.bmfstown.notice.NoticeNode.Kind.TRANS
                        && text.key().equals("chronicle.bmfstown.local.friendship")
                        && text.children().size() == 2
                        && !text.children().get(0).text().isBlank()
                        && !text.children().get(1).text().isBlank()) n++;
            }
            return n;
        }

        void check(GameTestHelper h, int first, int friends) {
            h.assertTrue(meetings == first && chatFriendships == 0 && friendships() == friends
                            && chimes == first + friends,
                    getGameProfile().getName() + " 相识/结友通知/聊天旧入口/提示音=" + meetings + "/"
                            + friendships() + "/" + chatFriendships + "/" + chimes);
        }
    }

    /** 从关系成立进入真实事件派发，分别计数服务端聊天与提示音调用；不是客户端听感验收。 */
    @GameTest(template = "smoketests.empty3x3x3", batch = "chronicle_notice")
    public static void socialNoticesOncePerEligibleListener(GameTestHelper h) {
        var level = h.getLevel();
        var inside = h.absolutePos(new BlockPos(1, 1, 1));
        var outside = inside.offset(8, 0, 0);
        var owner = new Listener(level, "notice_owner", outside);
        var member = new Listener(level, "notice_member", outside);
        var visitor = new Listener(level, "notice_guest", inside);
        var both = new Listener(level, "notice_both", inside);
        var unrelated = new Listener(level, "notice_other", outside);
        var audience = List.of(owner, member, visitor, both);
        var town = new Town(UUID.randomUUID(), "听众镇", "tester", level.dimension().location().toString(),
                inside.offset(-1, -1, -1), inside.offset(1, 1, 1));
        town.setOwnerId(owner.getUUID());
        town.addMember(owner.getUUID(),"registered");
        town.addMember(member.getUUID(), "member");
        town.addMember(both.getUUID(), "both");
        TownSaveData.get(level).add(town);
        try {
            audience.forEach(level::addNewPlayer);
            level.addNewPlayer(unrelated);
            var a = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(1, 1, 1));
            var b = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(2, 1, 1));
            a.getIdentity().setTownId(town.id());
            b.getIdentity().setTownId(town.id());
            var data = Friendships.get(level);
            data.record(level, a, b, 1);
            data.record(level, b, a, 1);
            audience.forEach(player -> player.check(h, 0, 0));
            unrelated.check(h, 0, 0);
            h.assertTrue(Chronicle.entries(level, town.id()).isEmpty()
                    && a.experiences().size() == 1 && b.experiences().size() == 1
                    && data.bond(a.getUUID(), b.getUUID()).depth() == 1, "初识仅记双方故事，照常推进友谊");

            // 模拟旧档已有的初识镇史。升级后不得删除，也不得妨碍正式结友。
            String firstKey = a.experiences().getFirst().key();
            h.assertTrue(Chronicle.add(level, town.id(), firstKey, "社交", "旧档初识", a.getUUID(), b.getUUID()),
                    "注入旧档初识");
            for (int day = 2; day <= 5; day++) data.record(level, a, b, day);
            audience.forEach(player -> player.check(h, 0, 0));
            data.record(level, b, a, 6, true);
            owner.check(h, 0, 1);
            member.check(h, 0, 1);
            both.check(h, 0, 1);
            visitor.check(h, 0, 0);
            unrelated.check(h, 0, 0);

            // 读回已结友的关系；再用独立空账本反序重放跨线，单验镇史键对公告的保护。
            var lookup = level.registryAccess();
            var restored = Friendships.load(data.save(new CompoundTag(), lookup), lookup);
            h.assertTrue(restored.areFriends(b.getUUID(), a.getUUID()), "读档反序仍是朋友");
            restored.record(level, a, b, 7);
            var replay = new Friendships();
            for (int day = 1; day <= 5; day++) replay.record(level, b, a, day);
            replay.record(level, a, b, 6, true);
            h.assertTrue(replay.areFriends(a.getUUID(), b.getUUID()), "反序重放确实达到结友条件");
            owner.check(h, 0, 1);
            member.check(h, 0, 1);
            both.check(h, 0, 1);
            visitor.check(h, 0, 0);
            unrelated.check(h, 0, 0);
            h.assertTrue(Chronicle.entries(level, town.id()).size() == 2
                    && Chronicle.testOnlyHasAfterReload(level, town.id(), firstKey)
                    && a.experiences().size() == 2 && b.experiences().size() == 2,
                    "保留旧初识，仅新增一次结友镇史和双方故事");
        } finally {
            audience.forEach(player -> level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED));
            level.removePlayerImmediately(unrelated, Entity.RemovalReason.DISCARDED);
            TownSaveData.get(level).remove(town.id().toString(), null);
        }
        h.succeed();
    }

    private SocialNoticeTests() {}
}
