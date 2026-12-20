package com.bmf.bmfstown.mixin;

import com.bmf.bmfstown.client.SmithHelmetLight;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.BlockLightEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockLightEngine.class)
abstract class SmithHelmetLightMixin {
    @Inject(method="getEmission",at=@At("RETURN"),cancellable=true)
    private void bmfstown$lamp(long pos, BlockState state, CallbackInfoReturnable<Integer> cir) {
        if (cir.getReturnValueI()<12 && SmithHelmetLight.emits(this,pos)) cir.setReturnValue(12);
    }
}
