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
        int meetings;
        int friendships;
        int chimes;

        Listener(ServerLevel level, String name, BlockPos pos) {
            super(level, new GameProfile(UUID.randomUUID(), name));
            setPos(pos.getBottomCenter());
        }

        @Override
        public void displayClientMessage(Component text, boolean actionBar) {
            if (actionBar) return;
            String message = text.getString();
            if (message.contains("初次相识")) meetings++;
            if (message.contains("结为朋友")) friendships++;
        }

        @Override
        public void playNotifySound(SoundEvent sound, SoundSource source, float volume, float pitch) {
            if (sound == SoundEvents.EXPERIENCE_ORB_PICKUP && source == SoundSource.PLAYERS) chimes++;
        }

        void check(GameTestHelper h, int first, int friends) {
            h.assertTrue(meetings == first && friendships == friends && chimes == first + friends,
                    getGameProfile().getName() + " 相识/结友/提示音=" + meetings + "/" + friendships + "/" + chimes);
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
            data.record(level, b, a, 2);
            audience.forEach(player -> player.check(h, 1, 0));
            unrelated.check(h, 0, 0);
            data.record(level, a, b, 3);
            data.record(level, b, a, 4);
            audience.forEach(player -> player.check(h, 1, 1));
            unrelated.check(h, 0, 0);
            h.assertTrue(Chronicle.entries(level, town.id()).size() == 2
                    && a.experiences().size() == 2 && b.experiences().size() == 2, "每个节点一条镇志、两份个人记忆");
        } finally {
            audience.forEach(player -> level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED));
            level.removePlayerImmediately(unrelated, Entity.RemovalReason.DISCARDED);
            TownSaveData.get(level).remove(town.id().toString(), null);
        }
        h.succeed();
    }

    private SocialNoticeTests() {}
}
