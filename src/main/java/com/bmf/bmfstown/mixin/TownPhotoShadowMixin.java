package com.bmf.bmfstown.mixin;

import com.bmf.bmfstown.client.TownPhotoScreen;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Do not toggle the user's entity-shadows setting (or the renderer's shared shadow switch). */
@Mixin(EntityRenderDispatcher.class)
public abstract class TownPhotoShadowMixin {
    @Inject(method = "renderShadow", at = @At("HEAD"), cancellable = true)
    private static void bmfstown$omitShadowForCover(CallbackInfo ci) {
        if (TownPhotoScreen.active()) ci.cancel();
    }
}
