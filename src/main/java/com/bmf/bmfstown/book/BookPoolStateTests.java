package com.bmf.bmfstown.book;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.chronicle.Chronicle;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.util.RandomSource;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

/** 旧城镇剩余池与已发生的出版、发现记录有不同的迁移语义。 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class BookPoolStateTests {
    private static final String TRIAL = "test_warrior";
    private static final String REAL = SpecialBookRegistry.SHIELD_SWORD_AND_SHIELD_ID;

    @GameTest(template = "smoketests.empty3x3x3")
    public static void staleTrialCannotBeDrawnOrReturned(GameTestHelper helper) {
        var level = helper.getLevel();
        var town = UUID.randomUUID();
        var pool = legacy(helper, town, true);
        var random = RandomSource.create(6L);
        helper.assertTrue(REAL.equals(pool.draw(level, town, random)), "旧池中仍在出版的书应能正常抽到");
        helper.assertTrue(pool.draw(level, town, random) == null, "剩余的测试卷不得再被抽出");
        pool.returnToPool(level, town, TRIAL);
        helper.assertTrue(pool.draw(level, town, random) == null, "旧稿退池不能恢复测试卷资格");
        pool.returnToPool(level, town, REAL);
        helper.assertTrue(REAL.equals(pool.draw(level, town, random)), "普通在版书仍能正常退池再抽");
        helper.succeed();
    }

    @GameTest(template = "smoketests.empty3x3x3")
    public static void exhaustedLegacyPoolKeepsDiscoveryAndDrawHistory(GameTestHelper helper) {
        var level = helper.getLevel();
        var town = UUID.randomUUID();
        var pool = legacy(helper, town, false);
        var random = RandomSource.create(6L);
        helper.assertTrue(pool.draw(level, town, random) == null && pool.isDirty(),
                "撤销最后一本剩余测试卷的资格也要标脏");
        var saved = pool.save(new CompoundTag(), level.registryAccess());
        helper.assertTrue(saved.getList("Towns", Tag.TAG_COMPOUND).getCompound(0)
                .getList("Remaining", Tag.TAG_STRING).isEmpty(), "旧资格不应留在下一次写盘的剩余池中");
        var reloaded = BookPoolState.load(saved, level.registryAccess());
        helper.assertTrue(!reloaded.markDiscovered(town, TRIAL), "重新加载不能重复发现测试卷");
        helper.assertTrue(reloaded.drawnOf(town).containsAll(SpecialBookRegistry.all().keySet()),
                "不应丢失已出版历史");
        helper.succeed();
    }

    @GameTest(template = "smoketests.empty3x3x3")
    public static void fullPoolHonoursPublicationWithoutReplayingTrial(GameTestHelper helper) {
        var level = helper.getLevel();
        var town = UUID.randomUUID();
        var pool = legacy(helper, town, false);
        var random = RandomSource.create(27L);
        for (int i = 0; i < 64; i++) {
            var id = pool.drawFromFullPool(level, town, random);
            helper.assertTrue(!TRIAL.equals(id) && SpecialBookRegistry.all().containsKey(id),
                    "过拟合也只能抽在版书目");
        }
        var saved = pool.save(new CompoundTag(), level.registryAccess());
        var old = saved.getList("Towns", Tag.TAG_COMPOUND).getCompound(0);
        helper.assertTrue(old.getList("Remaining", Tag.TAG_STRING).isEmpty(), "全池抽取也应移除旧剩余资格");
        old.getList("Drawn", Tag.TAG_STRING).add(StringTag.valueOf(TRIAL));
        var reloaded = BookPoolState.load(saved, level.registryAccess());
        reloaded.returnToPool(level, town, TRIAL);
        helper.assertTrue(reloaded.drawnOf(town).contains(TRIAL)
                && !reloaded.markDiscovered(town, TRIAL) && reloaded.draw(level, town, random) == null,
                "已抽和发现记录保留，旧档不重新入池");
        helper.succeed();
    }

    @GameTest(template = "smoketests.empty3x3x3")
    public static void secretDiscoveryAcceptsEitherKeyOnceAndPreservesOldKeys(GameTestHelper helper) {
        var level = helper.getLevel();
        String poolKey = "alchemy_nausea";
        String unlockKey = "unlock.alchemy.nausea";
        for (String first : java.util.List.of(poolKey, unlockKey)) {
            String other = first.equals(poolKey) ? unlockKey : poolKey;
            UUID town = UUID.randomUUID();
            helper.assertTrue(BookBroadcast.discovered(level, town, first)
                    && !BookBroadcast.discovered(level, town, other)
                    && Chronicle.has(level, town, "book:" + unlockKey)
                    && !Chronicle.has(level, town, "book:" + poolKey), "发现只写一条成书纪事：" + first);
            helper.assertTrue(BookBroadcast.title(SpecialBookRegistry.byId(first)).getContents()
                    instanceof TranslatableContents text && text.getKey().equals("book.bmfstown.special." + unlockKey + ".name"),
                    "发现与学会公告共用成书译键：" + first);

            // 只装入孤立的旧状态，不能替换服务器当前正在使用的 SavedData。
            var snapshot = legacy(helper, town, false).save(new CompoundTag(), level.registryAccess());
            var discovered = snapshot.getList("Towns", Tag.TAG_COMPOUND).getCompound(0)
                    .getList("Discovered", Tag.TAG_STRING);
            discovered.add(StringTag.valueOf(first));
            var old = BookPoolState.load(snapshot, level.registryAccess());
            helper.assertTrue(!old.markDiscovered(town, other) && !old.markDiscovered(town, first)
                    && !old.isDirty(), "旧档发现闩不重播、不补写：" + first);
            var preserved = old.save(new CompoundTag(), level.registryAccess())
                    .getList("Towns", Tag.TAG_COMPOUND).getCompound(0).getList("Discovered", Tag.TAG_STRING);
            helper.assertTrue(preserved.size() == 2 && preserved.contains(StringTag.valueOf(TRIAL))
                    && preserved.contains(StringTag.valueOf(first)), "保留旧书目原键：" + first);
        }
        helper.assertTrue(!BookBroadcast.discovered(level, UUID.randomUUID(), "unlock.alchemy.unregistered"),
                "不得由前缀猜测缺失定义");
        helper.succeed();
    }

    private static BookPoolState legacy(GameTestHelper helper, UUID town, boolean oneRealRemaining) {
        CompoundTag old = new CompoundTag();
        old.putUUID("Town", town);
        ListTag remaining = new ListTag();
        remaining.add(StringTag.valueOf(TRIAL));
        ListTag drawn = new ListTag();
        for (String id : SpecialBookRegistry.all().keySet()) {
            if (!TRIAL.equals(id)) {
                (oneRealRemaining && REAL.equals(id) ? remaining : drawn).add(StringTag.valueOf(id));
            }
        }
        ListTag discovered = new ListTag();
        discovered.add(StringTag.valueOf(TRIAL));
        old.put("Remaining", remaining);
        old.put("Drawn", drawn);
        old.put("Discovered", discovered);
        ListTag towns = new ListTag();
        towns.add(old);
        CompoundTag tag = new CompoundTag();
        tag.put("Towns", towns);
        return BookPoolState.load(tag, helper.getLevel().registryAccess());
    }
}
