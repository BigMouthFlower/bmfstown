package com.bmf.bmfstown.town;

import com.bmf.bmfstown.chronicle.FriendLosses;
import com.bmf.bmfstown.chronicle.Milestones;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.event.Occurrence;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;

import java.util.UUID;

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
        var ticket = Migrants.ticket(level, resident);
        if (Migrants.marked(resident) && ticket == null) return false;
        if (MigrationLedger.provenStale(level, resident)) return false;
        if (ticket != null && (player != null || !town.id().equals(ticket.target())
                || !MigrantReception.arrived(level, resident, town))) return false;
        if (player == null && (ticket == null || !resident.isAlive() || !resident.isAddedToLevel()
                || level.getEntity(resident.getUUID()) != resident || !resident.getIdentity().isWanderer())) return false;
        var identity = resident.getIdentity();
        if (identity.isForeignVisitor() || town.id().equals(identity.townId())
                || !town.dimension().equals(level.dimension().location().toString())
                || TownSaveData.get(level).findTown(town.id()) != town) {
            return false;
        }
        GuardSquads.forget(level, identity.townId(), resident.getUUID());
        identity.setTownId(town.id());
        identity.setHousing(null, 0L);
        Wanderers.onAdopted(resident, level);
        TownResidentDirectory.observe(resident);
        Milestones.joined(level, resident);
        Wanderers.finishManualAdoption(level, resident);
        if (ticket != null) Migrants.joined(level, resident, town, ticket);
        // 入图时尚无镇籍者，等实际重入后才可领取本镇消息。跨镇积压由 claim 丢弃。
        FriendLosses.claim(level, resident);
        com.bmf.bmfstown.book.SecondAuthors.observe(resident);
        resident.syncClient();
        if (player != null) player.displayClientMessage(Component.translatable(
                "msg.bmfstown.resident.bound", resident.getName().getString(), town.name()), true);
        return true;
    }

    /** 调用方已验证解散权限；连未加载居民的索引一起清除，不改实体或历史档案。 */
    public static boolean disband(ServerLevel level, UUID town) {
        if (!TownSaveData.get(level).remove(town.toString(), null)) return false;
        TownResidentDirectory.get(level).forgetTown(town);
        return true;
    }

    /** 玩家解除归属时同时解绑住宅，保留既有历史。 */
    @Occurrence(value = "town.leave", topic = "town.membership")
    public static boolean leave(Resident resident, Player player) {
        var identity = resident.getIdentity();
        if (identity.isForeignVisitor() || identity.townId() == null) {
            return false;
        }
        if (resident.level() instanceof ServerLevel level) GuardSquads.forget(level, identity.townId(),resident.getUUID());
        identity.clearOwnership();
        TownResidentDirectory.observe(resident);
        com.bmf.bmfstown.book.SecondAuthors.observe(resident);
        resident.syncClient();
        player.displayClientMessage(Component.translatable(
                "msg.bmfstown.resident.unbound", resident.getName().getString()), true);
        return true;
    }
}
