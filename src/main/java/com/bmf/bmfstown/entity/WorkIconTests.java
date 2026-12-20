package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.leisure.LeisureIcon;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.RandomSource;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.Map;
import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class WorkIconTests {
    private static final String ROOM = "fireworkstests.room13x6x11";

    private static Resident actor(GameTestHelper h, ProfessionType profession) {
        Resident r = new Resident(ModEntities.RESIDENT.get(), h.getLevel());
        var pos = h.absolutePos(new BlockPos(4, 1, 4));
        r.setPos(pos.getX() + .5, pos.getY(), pos.getZ() + .5);
        r.getIdentity().setProfession(profession);
        r.syncClient();
        return r;
    }

    @GameTest(template = ROOM)
    public static void visualLeasesAndReload(GameTestHelper h) {
        Resident r = actor(h, ProfessionType.WORKER);
        long now = h.getLevel().getGameTime();
        h.assertTrue(r.workIconId() == 0 && WorkIcon.fromId(99) == null, "专业不是正在工作，未知图标不显示");
        for (WorkIcon icon : WorkIcon.values()) {
            icon.set(r, true);
            LifeEmote.THINK.show(r);
            h.assertTrue(WorkIcon.fromId(r.workIconId()) == icon && r.lifeEmote() == 0, "工作优先，短表态不排队");
            icon.set(r, false);
            h.assertTrue(r.workIconId() == 0, "工作结束时撤回");
        }
        r.setScholarVisual(true);
        LifeEmote.AGREE.show(r);
        h.assertTrue(r.lifeEmote() == 0, "写书优先");
        r.setScholarVisual(false);
        r.setLifeAttentionUntil(now + 12);
        LifeEmote.AGREE.show(r);
        h.assertTrue(r.lifeEmote() == 0, "造物注意不能被覆盖");
        r.setLifeAttentionUntil(0);
        for (LifeEmote emote : LifeEmote.values()) {
            r.setLifeEmote(0L);
            emote.show(r);
            long stamp = r.lifeEmote();
            int window = emote == LifeEmote.AMNESIA ? 52 : 48;
            h.assertTrue(LifeEmote.visible(stamp, now - 1) == null
                    && LifeEmote.visible(stamp, now) == emote && LifeEmote.visible(stamp, now + window - 1) == emote
                    && LifeEmote.visible(stamp, now + window) == null, "跨时钟、到期边界");
            LifeEmote.DISPLEASED.show(r);
            h.assertTrue(r.lifeEmote() == stamp, "不同表态共用冷却");
        }
        var read = LeisureIcon.READ;
        long began = read.stamp(now);
        h.assertTrue(LeisureIcon.visible(began, now - 1) == null
                && LeisureIcon.visible(began, now + 51) == read
                && LeisureIcon.visible(began, now + 52) == null
                && LeisureIcon.visible(began, now + 240) == read
                && LeisureIcon.visible(began, now + 1200) == null,
                "阅读短显、静默、持续提示和陈旧时钟");
        for (var cue : new LeisureIcon[]{LeisureIcon.PREPARE,
                LeisureIcon.SPAR, LeisureIcon.WATCH}) {
            long signal = cue.stamp(now);
            h.assertTrue(LeisureIcon.visible(signal, now + 52) == cue
                    && LeisureIcon.visible(signal, now + 159) == cue
                    && LeisureIcon.visible(signal, now + 239) == cue
                    && LeisureIcon.visible(signal, now + 240) == null,
                    "准备、交手、围观各自连续可见，过期不重播");
        }
        read.signal(r);
        r.getLeisureGoal().updateIcon(now);
        h.assertTrue(r.leisureIcon() == began, "真实活动上报");
        r.getLeisureGoal().updateIcon(now + 2);
        h.assertTrue(r.leisureIcon() == 0, "中断后不得靠旧戳长期闪现");
        r.setLeisureIcon(began);
        WorkIcon.CRAFT.workshop(r, true);
        WorkIcon.FIND.set(r, false);
        h.assertTrue(WorkIcon.fromId(r.workIconId()) == WorkIcon.CRAFT && r.isWorkerVisual(), "错误撤回不能清除他人信号");
        CompoundTag tag = new CompoundTag();
        r.addAdditionalSaveData(tag);
        r.readAdditionalSaveData(tag);
        h.assertTrue(r.workIconId() == 0 && !r.isWorkerVisual() && r.lifeEmote() == 0L && r.leisureIcon() == 0L, "读档不带图标");
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void smithOnlySignalsActualWorkAndReadsLegacyIds(GameTestHelper h) {
        Resident smith = actor(h, ProfessionType.BLACKSMITH);
        WorkIcon[] established = {WorkIcon.CRAFT, WorkIcon.FIREWORKS, WorkIcon.BREW, WorkIcon.MASONRY,
                WorkIcon.FIND, WorkIcon.TAVERN, WorkIcon.PATROL, WorkIcon.MUSIC};
        for (int n = 0; n < established.length; n++) {
            smith.setWorkIconId(n + 1);
            SmithWork.clearIcon(smith);
            h.assertTrue(WorkIcon.fromId(smith.workIconId()) == established[n], "Other work signals must retain their stable IDs");
        }
        for (int n = 9; n <= 17; n++) {
            smith.setWorkIconId(n);
            h.assertTrue(WorkIcon.fromId(n) == (n == 17 ? null : WorkIcon.SMITH), "Legacy smith work/wait decoding: " + n);
            SmithWork.clearIcon(smith);
            h.assertTrue(smith.workIconId() == 0, "Legacy state was not withdrawn: " + n);
        }
        var station = h.absolutePos(new BlockPos(5, 1, 4));
        for (var op : SmithWork.Op.values()) for (var step : SmithWork.steps(op)) {
            SmithWork.present(h.getLevel(), smith, station, op, step, 1, net.minecraft.world.item.Items.IRON_HELMET.getDefaultInstance());
            h.assertTrue(smith.workIconId() == 9, "Unexpected work signal for " + op + "/" + step);
            SmithWork.clearIcon(smith);
            h.assertTrue(smith.workIconId() == 0, "Stopped smith work should not show a bubble");
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void actualGuideAndDuty(GameTestHelper h) {
        Resident r = actor(h, ProfessionType.BOOKKEEPER);
        var target = h.absolutePos(new BlockPos(6, 1, 4));
        var guide = new BookkeeperGoal(r);
        r.setBookkeeperFindTarget(target);
        guide.start();
        h.assertTrue(WorkIcon.fromId(r.workIconId()) == WorkIcon.FIND, "开始实际带路");
        r.setBookkeeperFindTarget(null);
        guide.tick();
        h.assertTrue(r.workIconId() == 0, "找物目标取消");
        guide.stop();
        Resident guard = actor(h, ProfessionType.WARRIOR);
        guard.setWorkMode(WorkMode.GUARD_POST, null, target);
        var goal = new WarriorGoals.GuardPostGoal(guard);
        goal.start();
        guard.tickCount = Math.floorMod(-guard.getId() * 181, 960);
        goal.tick();
        h.assertTrue(WorkIcon.fromId(guard.workIconId()) == WorkIcon.PATROL, "巡逻短显");
        guard.tickCount += 52;
        goal.tick();
        h.assertTrue(guard.workIconId() == 0, "不是永久职业头衔");
        guard.tickCount += 908;
        goal.tick();
        h.assertTrue(WorkIcon.fromId(guard.workIconId()) == WorkIcon.PATROL, "持续值勤再次提示");
        goal.stop();
        h.assertTrue(guard.workIconId() == 0, "站岗中断");
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void actualNegativePreferenceOnce(GameTestHelper h) {
        Resident r = actor(h, ProfessionType.NONE);
        String id = "bmfstown:weather/bmfstown/rain";
        long day = Math.floorDiv(h.getLevel().getDayTime(), 24000L);
        // Choose a fixture UUID in the 1/2 visual sample; do not bypass the real event gate.
        r.setUUID(new UUID(0L, (id.hashCode() ^ Long.hashCode(day)) & 3));
        var preferences = r.getPrefs().preferenceState();
        preferences.resetChoices();
        preferences.initialize(Map.of(), RandomSource.create(5L), false, Map.of(id, false), true);
        r.notePreference(id);
        h.assertTrue(LifeEmote.visible(r.lifeEmote(), h.getLevel().getGameTime()) == LifeEmote.DISPLEASED,
                "有效厌恶第一次结算投影");
        r.setLifeEmote(0L);
        r.notePreference(id);
        h.assertTrue(r.lifeEmote() == 0L, "同日同条目重复命中不能绕过结算");
        h.succeed();
    }
}
