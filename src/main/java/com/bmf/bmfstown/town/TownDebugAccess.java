package com.bmf.bmfstown.town;

import com.bmf.bmfstown.network.ModNetworking;
import com.bmf.bmfstown.network.TownMemberPackets;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/** 只允许操作者管理自己脚下的城镇，调试权限不计入正式成员。 */
public final class TownDebugAccess {
    private TownDebugAccess() {}

    public static void use(ServerPlayer player) {
        if (!player.hasPermissions(2)) {
            player.displayClientMessage(Component.translatable("msg.bmfstown.debug.denied"), true);
            return;
        }
        var level = player.serverLevel();
        var data = TownSaveData.get(level);
        var town = data.townAt(level, player.blockPosition());
        if (town == null) {
            player.displayClientMessage(Component.translatable("msg.bmfstown.debug.outside"), true);
            return;
        }
        boolean enable = !player.isShiftKeyDown();
        if (town.setDebugManagement(player, enable)) {
            data.setDirty();
            if (!enable) TownMemberPackets.cancelDebugInvites(player, town);
        }
        ModNetworking.sendHandbookSync(player, false);
        player.displayClientMessage(Component.translatable(
                enable ? "msg.bmfstown.debug.enabled" : "msg.bmfstown.debug.disabled", town.name()), true);
    }
}
