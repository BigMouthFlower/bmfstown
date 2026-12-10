package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.domain.*;
import io.netty.buffer.Unpooled;
import java.util.List;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PreferenceSnapshotTests {
    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 40)
    public static void effectivePreferenceSnapshotWire(GameTestHelper helper) {
        var rows = List.of(
                new PreferenceView("bmfstown:egg", "food", true, "bmfstown:eggman",
                        Component.translatable("item.minecraft.egg")),
                new PreferenceView("bmfstown:rain", "nature", false, "base",
                        Component.translatable("weather.bmfstown.rain")));
        var snapshot = snapshot(rows);
        helper.assertTrue(snapshot.equals(snapshot(rows)) && snapshot.hashCode() == snapshot(rows).hashCode(),
                "unchanged archives must compare equal for SynchedEntityData");
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess());
        try {
            ResidentSnapshotSerializer.STREAM_CODEC.encode(buf, snapshot);
            var decoded = ResidentSnapshotSerializer.STREAM_CODEC.decode(buf);
            helper.assertTrue(decoded.hasPreferenceViews() && rows.equals(decoded.preferenceViews()),
                    "transport must keep IDs, signs, source, order and translatable components");
        } finally {
            buf.release();
        }
        CompoundTag wire = snapshot.save();
        wire.getList("EffectivePreferences", Tag.TAG_COMPOUND).getCompound(0).remove("Name");
        helper.assertTrue(ResidentSnapshot.load(wire).preferenceViews().equals(List.of(rows.get(1))),
                "a malformed entry must not suppress valid siblings");
        var empty = ResidentSnapshot.load(snapshot(List.of()).save());
        helper.assertTrue(empty.hasPreferenceViews() && empty.preferenceViews().isEmpty(),
                "known empty resolves to empty, not an unsynced snapshot");
        wire.remove("EffectivePreferences");
        helper.assertTrue(!ResidentSnapshot.load(wire).hasPreferenceViews()
                        && !ResidentSnapshot.defaults().hasPreferenceViews(),
                "unknown/old snapshots must not invent preferences from legacy defaults");
        helper.succeed();
    }

    private static ResidentSnapshot snapshot(List<PreferenceView> rows) {
        return ResidentSnapshot.of(new Identity(), new Growth(), new Prefs(), new Status(),
                new KnowledgeState(), -1, -1, -1, -1, null, false, 50, rows);
    }
}
