package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.unlock.JobUnlocks;
import com.bmf.bmfstown.unlock.UnlockRegistry;
import com.bmf.bmfstown.unlock.UnlockState;
import net.minecraft.core.HolderLookup;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

/** 簿记员像战士一样默认开放；旧档遗留的解锁记录仍可读。 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class JobUnlockTests {

    @GameTest(template = "salvagetests.empty3x3x3")
    public static void bookkeeperIsSelectableByDefaultWithoutTownOrRecord(GameTestHelper helper) {
        var level = helper.getLevel();
        UUID town = UUID.randomUUID();
        helper.assertTrue(JobUnlocks.selectable(level, null, null).contains(ProfessionType.BOOKKEEPER),
                "无城镇新档服务端也应有簿记员");
        helper.assertTrue(JobUnlocks.selectable(level, town, null).contains(ProfessionType.BOOKKEEPER),
                "新城镇未解锁记录也应可选簿记员");
        helper.assertTrue(JobUnlocks.isUnlockedServer(level, null, ProfessionType.BOOKKEEPER)
                && JobUnlocks.isUnlockedServer(level, town, ProfessionType.BOOKKEEPER),
                "服务端分配兜底不能拒绝簿记员");
        helper.assertTrue(JobUnlocks.selectableClient(null, null).contains(ProfessionType.BOOKKEEPER)
                && JobUnlocks.selectableClient(town, null).contains(ProfessionType.BOOKKEEPER),
                "UI 可选列表需默认显示簿记员");
        helper.assertTrue(!UnlockRegistry.all().stream().anyMatch(d -> d.id().equals("unlock.job.bookkeeper")),
                "簿记员不应再登记手动解锁门槛");
        helper.succeed();
    }

    @GameTest(template = "salvagetests.empty3x3x3")
    public static void legacyBookkeeperUnlockRecordLoadsWithoutReopeningGate(GameTestHelper helper) {
        var level = helper.getLevel();
        UUID town = UUID.randomUUID();
        CompoundTag old = new CompoundTag();
        old.putBoolean("MasonMaterialsMigrated", true);
        ListTag entries = new ListTag();
        CompoundTag entry = new CompoundTag();
        entry.putUUID("Town", town);
        entry.putString("Id", "unlock.job.bookkeeper");
        entry.putLong("At", 1234L);
        entries.add(entry);
        old.put("Entries", entries);
        UnlockState loaded;
        try {
            var method = UnlockState.class.getDeclaredMethod("load", CompoundTag.class,
                    HolderLookup.Provider.class);
            method.setAccessible(true);
            loaded = (UnlockState) method.invoke(null, old, level.registryAccess());
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("旧解锁记录应能读档", e);
        }
        helper.assertTrue(loaded.isUnlocked(town, "unlock.job.bookkeeper"),
                "旧档已有解锁记录应原样保留");
        var probe = new UnlockState();
        helper.assertTrue(probe.unlockIfNew(level, town, "unlock.job.bookkeeper"),
                "已删除定义的手动记录也不应崩溃");
        helper.assertTrue(JobUnlocks.selectable(level, town, null).contains(ProfessionType.BOOKKEEPER),
                "旧档无记录或有遗留记录都默认开放簿记员");
        helper.succeed();
    }
}
