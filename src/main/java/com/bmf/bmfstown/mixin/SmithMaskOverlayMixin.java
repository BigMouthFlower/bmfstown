package com.bmf.bmfstown.mixin;

import com.bmf.bmfstown.smith.SmithGear;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.Gui;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Gui.class)
abstract class SmithMaskOverlayMixin {
    @WrapOperation(method = "renderCameraOverlays",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;is(Lnet/minecraft/world/item/Item;)Z"))
    private boolean bmf$loweredMask(ItemStack helmet, Item pumpkin, Operation<Boolean> original) {
        return original.call(helmet, pumpkin) || SmithGear.maskDown(helmet);
    }
}
