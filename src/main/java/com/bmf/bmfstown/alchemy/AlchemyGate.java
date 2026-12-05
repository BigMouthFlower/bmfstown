package com.bmf.bmfstown.alchemy;

import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.unlock.UnlockState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.alchemy.PotionContents;

import javax.annotation.Nullable;
import java.util.UUID;

/** 秘传权限读城镇的发现记录。订单用镇籍，玩家酿造用酿造台坐标。 */
public final class AlchemyGate {
    public static boolean isOpen(ServerLevel level, @Nullable UUID townId, String secretId) {
        return UnlockState.get(level).isUnlocked(townId, secretId);
    }

    public static boolean isLockedCombo(ServerLevel level, BlockPos pos, ItemStack from, ItemStack reagent) {
        if (!ModPotions.isSecretCatalyst(reagent.getItem())) {
            return false;
        }
        String secretId = secretIdOfCombo(from, reagent);
        if (secretId == null) {
            return false;
        }
        var town = TownSaveData.get(level).townAt(level, pos);
        return town == null || !isOpen(level, town.id(), secretId);
    }

    @Nullable
    private static String secretIdOfCombo(ItemStack from, ItemStack reagent) {
        var potion = from.getOrDefault(DataComponents.POTION_CONTENTS, PotionContents.EMPTY).potion().orElse(null);
        if (potion != null) {
            for (var entry : ModPotions.SECRETS.entrySet()) {
                if (entry.getValue().catalyst() == reagent.getItem()
                        && entry.getValue().base().value() == potion.value()) {
                    return entry.getKey();
                }
            }
        }
        return null;
    }

    private AlchemyGate() {}
}
