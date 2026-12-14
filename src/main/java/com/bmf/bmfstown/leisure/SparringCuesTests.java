package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.network.SparringNotice;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.town.TownZone;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Count directed deliveries in the real server level. This is not a client listening test. */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SparringCuesTests {
    private static final class Listener extends FakePlayer {
        private final List<Float> pitches = new ArrayList<>();
        private int starts;

        Listener(ServerLevel level, BlockPos pos, String name) {
            super(level, new GameProfile(UUID.randomUUID(), name));
            setPos(pos.getBottomCenter());
        }

        @Override
        public void playNotifySound(SoundEvent sound, SoundSource source, float volume, float pitch) {
            if (source != SoundSource.PLAYERS || volume <= 0) return;
            if (sound == SoundEvents.NOTE_BLOCK_HARP.value()) pitches.add(pitch);
            if (sound == SoundEvents.NOTE_BLOCK_PLING.value()) starts++;
        }
    }

    @GameTest(template = "smoketests.empty3x3x3", batch = "localSparringSound")
    public static void cueFollowsCurrentTownNotOwnershipAndDoesNotReplay(GameTestHelper h) {
        var level = h.getLevel();
        var home = h.absolutePos(new BlockPos(1, 1, 1));
        var extension = home.offset(28, 0, 0);
        var next = home.offset(5, 0, 0);
        var guest = new Listener(level, home, "cue_guest");
        var distant = new Listener(level, extension, "cue_far");
        var owner = new Listener(level, next, "cue_owner");
        var away = new Listener(level, home.above(2), "cue_away");
        var people = List.of(guest, distant, owner, away);
        UUID first = UUID.randomUUID(), second = UUID.randomUUID();
        var here = new Town(first, "甲镇", "tester", level.dimension().location().toString(), home, home);
        here.setOwnerId(owner.getUUID());
        here.addMember(owner.getUUID(), "owner");
        here.addTownBlock(new TownZone(UUID.randomUUID(), "远岸", extension, extension));
        var other = new Town(second, "乙镇", "tester", level.dimension().location().toString(), next, next);
        var data = TownSaveData.get(level);
        data.add(here);
        data.add(other);
        UUID a = UUID.randomUUID(), rival = UUID.randomUUID(), b = UUID.randomUUID();
        try {
            var buf = io.netty.buffer.Unpooled.buffer();
            try {
                for (long until : new long[]{level.getGameTime() + 140, Long.MIN_VALUE}) {
                    var message = new SparringNotice(a, home.getCenter().add(.125, 0, -.375), until, here.dimension());
                    SparringNotice.CODEC.encode(buf, message);
                    h.assertTrue(SparringNotice.CODEC.decode(buf).equals(message) && !buf.isReadable(),
                            "切磋预告编码保留场次、精确位置、到期或撤销及维度");
                }
            } finally {
                buf.release();
            }
            people.forEach(level::addNewPlayer);
            h.assertTrue(SparringCues.start(level, first, a, home.getCenter(), 140), "首场有权预告");
            h.assertTrue(!SparringCues.start(level, first, rival, home.getCenter(), 140), "同城竞争不能覆盖");
            h.assertTrue(SparringCues.start(level, second, b, next.getCenter(), 100), "不同镇有独立提示音");
            SparringCues.tick(level, first, rival, 0, 140);
            SparringCues.cancel(level, first, rival);
            SparringCues.begin(level, first, rival);
            for (int age = 0; age <= 140; age++) {
                SparringCues.tick(level, first, a, age, 140);
                SparringCues.tick(level, first, a, age, 140);
            }
            h.assertTrue(guest.pitches.size() == 4 && guest.pitches.equals(distant.pitches)
                    && guest.starts == 0 && owner.pitches.isEmpty() && away.pitches.isEmpty(),
                    "本镇及远扩区各四声，未开打不发令，镇外镇长和镇界上方不听");
            h.assertTrue(guest.pitches.equals(guest.pitches.stream().sorted().distinct().toList()), "预告音逐次升高");
            guest.setPos(next.getBottomCenter());
            SparringCues.begin(level, first, a);
            SparringCues.begin(level, first, a);
            SparringCues.cancel(level, first, a);
            h.assertTrue(distant.starts == 1 && guest.starts == 0 && owner.starts == 0 && away.starts == 0,
                    "开场只发一次，离镇不补发");
            h.assertTrue(!SparringCues.start(level, first, rival, home.getCenter(), 140), "开场尾音不可叠响");
            SparringCues.tick(level, second, b, 0, 100);
            SparringCues.cancel(level, second, b);
            SparringCues.tick(level, second, b, 85, 100);
            SparringCues.begin(level, second, b);
            h.assertTrue(guest.pitches.size() == 5 && owner.pitches.size() == 1 && owner.starts == 0
                    && guest.starts == 0 && distant.pitches.size() == 4, "换镇随位置听，中断不续播也不发令");
            h.assertTrue(SparringCues.start(level, second, rival, next.getCenter(), 160), "取消后释放");
            SparringCues.tick(level, second, rival, 138, 160);
            h.assertTrue(owner.pitches.size() == 2, "断帧不挤在一起补发");
        } finally {
            SparringCues.cancel(level, first, a);
            SparringCues.cancel(level, first, rival);
            SparringCues.cancel(level, second, b);
            SparringCues.cancel(level, second, rival);
            people.forEach(player -> level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED));
            data.remove(first.toString(), null);
            data.remove(second.toString(), null);
        }
        h.succeed();
    }

    private SparringCuesTests() {}
}
