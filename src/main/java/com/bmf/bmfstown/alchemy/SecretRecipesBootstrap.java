package com.bmf.bmfstown.alchemy;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.alchemy.ModPotions;
import net.minecraft.world.item.alchemy.Potions;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.brewing.RegisterBrewingRecipesEvent;

/**
 * 秘传混合登记于公共酿造表。酿造台按实际所在镇检查秘方权限，
 * 订单目录与配方表共用同一条配方定义。
 */
@EventBusSubscriber(modid = BmfTown.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
public final class SecretRecipesBootstrap {

    @SubscribeEvent
    public static void onRegisterBrewing(RegisterBrewingRecipesEvent event) {
        for (var e : ModPotions.SECRETS.entrySet()) {
            // 底药 + 催化剂 → 秘传药水（绝大多数底药=粗制药水；悬浮=缓降（决策 #33），
            // 全部组合均过原版 PotionBrewing 查无此方筛）
            event.getBuilder().addMix(e.getValue().base(), e.getValue().catalyst(),
                    e.getValue().potion());
        }
    }

    private SecretRecipesBootstrap() {
    }
}
