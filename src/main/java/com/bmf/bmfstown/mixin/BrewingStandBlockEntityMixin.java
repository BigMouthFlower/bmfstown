package com.bmf.bmfstown.mixin;

import com.bmf.bmfstown.alchemy.AlchemyPace;
import com.bmf.bmfstown.alchemy.AlchemyGate;
import com.bmf.bmfstown.alchemy.ModPotions;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.alchemy.PotionBrewing;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 镇民酿造加速/低温熟成（v0.12 炼金，决策 #28）：原版酿造起始时间写死 400t——
 * 对被炼金术士认领的酿造台，按该镇民的效率乘区改写（等级/心情/急火/低温/
 * 特殊书全进乘区）；玩家的台子不受任何影响。低温熟成另保燃料永不耗尽。
 */
@Mixin(BrewingStandBlockEntity.class)
public abstract class BrewingStandBlockEntityMixin {

    @WrapOperation(method = "serverTick", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/world/level/block/entity/BrewingStandBlockEntity;isBrewable(Lnet/minecraft/world/item/alchemy/PotionBrewing;Lnet/minecraft/core/NonNullList;)Z"))
    private static boolean bmfstown$canBrewAt(PotionBrewing brewing, NonNullList<ItemStack> items,
            Operation<Boolean> original, Level level, BlockPos pos, BlockState state, BrewingStandBlockEntity stand) {
        ItemStack reagent = items.get(3);
        if (!(level instanceof ServerLevel server) || !ModPotions.isSecretCatalyst(reagent.getItem())) {
            return original.call(brewing, items);
        }
        if (!brewing.isIngredient(reagent)) {
            return false;
        }
        for (int slot = 0; slot < 3; slot++) {
            ItemStack bottle = items.get(slot);
            if (!bottle.isEmpty() && !AlchemyGate.isLockedCombo(server, pos, bottle, reagent)
                    && brewing.hasMix(bottle, reagent)) {
                return true;
            }
        }
        return false;
    }

    @WrapOperation(method = "doBrew", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/world/item/alchemy/PotionBrewing;mix(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemStack;)Lnet/minecraft/world/item/ItemStack;"))
    private static ItemStack bmfstown$mixAt(PotionBrewing brewing, ItemStack reagent, ItemStack bottle,
            Operation<ItemStack> original, Level level, BlockPos pos, NonNullList<ItemStack> items) {
        if (level instanceof ServerLevel server && AlchemyGate.isLockedCombo(server, pos, bottle, reagent)) {
            return bottle;
        }
        ItemStack result = original.call(brewing, reagent, bottle);
        if (result != bottle && level instanceof ServerLevel server
                && level.getBlockEntity(pos) instanceof BrewingStandBlockEntity stand)
            return com.bmf.bmfstown.workmanship.WorkCredit.brewed(server,stand,reagent,bottle,result);
        return result;
    }

    @Inject(method="saveAdditional", at=@At("TAIL"))
    private void bmfstown$saveLabor(net.minecraft.nbt.CompoundTag tag, net.minecraft.core.HolderLookup.Provider registries, CallbackInfo ci) {
        com.bmf.bmfstown.workmanship.WorkCredit.saveBatch((BrewingStandBlockEntity)(Object)this,tag,registries);
    }
    @Inject(method="loadAdditional", at=@At("TAIL"))
    private void bmfstown$loadLabor(net.minecraft.nbt.CompoundTag tag, net.minecraft.core.HolderLookup.Provider registries, CallbackInfo ci) {
        com.bmf.bmfstown.workmanship.WorkCredit.loadBatch((BrewingStandBlockEntity)(Object)this,tag,registries);
    }

    /** 起始酿造时间按效率缩放（原版常量 400）。 */
    @ModifyConstant(method = "serverTick", constant = @Constant(intValue = 400))
    private static int bmfstown$pace(int original, Level level, BlockPos pos,
            BlockState state, BrewingStandBlockEntity stand) {
        return AlchemyPace.brewStartTicks(original, level, pos, stand);
    }

    /** 低温熟成：燃料每 tick 顶满（等效永不消耗，烈焰粉物品不再被吃）。 */
    @Inject(method = "serverTick", at = @At("HEAD"))
    private static void bmfstown$coldFuel(Level level, BlockPos pos, BlockState state,
            BrewingStandBlockEntity stand, CallbackInfo ci) {
        if (level instanceof ServerLevel && AlchemyPace.isColdBrew(stand)) {
            ((BrewingStandBlockEntityAccessor) (Object) stand).bmfstown$setFuel(20);
        }
    }
}
