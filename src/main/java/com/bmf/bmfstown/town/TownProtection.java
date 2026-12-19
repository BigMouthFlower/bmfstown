package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

/** Restrict the mod's town management wand, not vanilla building, doors or inventory access. */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class TownProtection {

    private TownProtection() {
    }

    /** 方块位置所在城镇（维度匹配 + 外框/追加区块包含）；不在任何城镇返回 null。 */
    private static Town townAt(ServerLevel level, BlockPos pos) {
        String dim = level.dimension().location().toString();
        for (Town town : TownSaveData.get(level).allTowns()) {
            if (town.dimension().equals(dim) && town.contains(pos)) {
                return town;
            }
        }
        return null;
    }

    /** 统一判定：该玩家此位置能否交互。true = 放行；false = 已拒绝并发提示。 */
    private static boolean allow(Player player, ServerLevel level, BlockPos pos) {
        Town town = townAt(level, pos);
        if (town == null || !town.protectionEnabled() || town.isMember(player.getUUID())) {
            return true;
        }
        player.displayClientMessage(Component.translatable(
                "msg.bmfstown.town.not_member", town.name()), true);
        return false;
    }

    @SubscribeEvent
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getLevel() instanceof ServerLevel level)
                || !(event.getItemStack().getItem() instanceof TownWandItem)) return;
        if (!allow(event.getEntity(), level, event.getPos())) {
            event.setCanceled(true);
        }
    }
}
