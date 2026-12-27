package com.bmf.bmfstown.town;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/**
 * 白色种子：任何饱食度下都可以长按吃完，服务端在食用完成时结算开局与效果。
 */
public class WhiteSeedItem extends Item {
    public WhiteSeedItem(Properties properties) {
        super(properties);
    }

    @Override
    public ItemStack finishUsingItem(ItemStack stack, Level level, LivingEntity entity) {
        ItemStack result = super.finishUsingItem(stack, level, entity);
        if (!level.isClientSide && entity instanceof ServerPlayer player) {
            WhiteSeedOpening.consume(player);
        }
        return result;
    }
}
