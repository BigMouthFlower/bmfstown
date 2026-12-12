package com.bmf.bmfstown.town;

import com.bmf.bmfstown.chronicle.FriendLosses;
import com.bmf.bmfstown.chronicle.Milestones;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.event.Occurrence;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;

/**
 * 正式镇籍变更。面板只解析选项；读档、实体入图和过客生成不是正式入镇。
 * 镇被删除或居民离开所属维度时，实体仍自行清理失效归属，不发玩家操作反馈。
 */
public final class TownMembership {
    private TownMembership() {
    }

    /** 同镇重复点击不清住宅、不同步、不重放；跨镇和重入则按原有稳定键落账。 */
    @Occurrence(value = "town.join", topic = "town.membership")
    public static boolean join(ServerLevel level, Resident resident, Town town, Player player) {
        var identity = resident.getIdentity();
        if (identity.isForeignVisitor() || town.id().equals(identity.townId())
                || !town.dimension().equals(level.dimension().location().toString())
                || TownSaveData.get(level).findTown(town.id()) != town) {
            return false;
        }
        identity.setTownId(town.id());
        identity.setHousing(null, 0L);
        Wanderers.onAdopted(resident, level);
        Milestones.joined(level, resident);
        // 入图时尚无镇籍者，等实际重入后才可领取本镇消息。跨镇积压由 claim 丢弃。
        FriendLosses.claim(level, resident);
        resident.syncClient();
        player.displayClientMessage(Component.translatable(
                "msg.bmfstown.resident.bound", resident.getName().getString(), town.name()), true);
        return true;
    }

    /** 玩家解除归属时同时解绑住宅，保留既有历史。 */
    @Occurrence(value = "town.leave", topic = "town.membership")
    public static boolean leave(Resident resident, Player player) {
        var identity = resident.getIdentity();
        if (identity.isForeignVisitor() || identity.townId() == null) {
            return false;
        }
        identity.clearOwnership();
        resident.syncClient();
        player.displayClientMessage(Component.translatable(
                "msg.bmfstown.resident.unbound", resident.getName().getString()), true);
        return true;
    }
}
