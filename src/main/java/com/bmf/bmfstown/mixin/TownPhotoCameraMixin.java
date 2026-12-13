package com.bmf.bmfstown.mixin;

import com.bmf.bmfstown.client.TownPhotoScreen;
import net.minecraft.client.Camera;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Only the render pose is overridden. Vanilla recomputes the pose and detached flag every frame. */
@Mixin(Camera.class)
public abstract class TownPhotoCameraMixin {
    @Shadow protected abstract void setPosition(Vec3 position);
    @Shadow protected abstract void setRotation(float yaw, float pitch, float roll);
    @Shadow private boolean detached;

    @Inject(method = "setup", at = @At("RETURN"))
    private void bmfstown$frameCover(CallbackInfo ci) {
        TownPhotoScreen.View view = TownPhotoScreen.frame((Camera) (Object) this);
        if (view != null) {
            setPosition(view.origin());
            setRotation(view.yaw(), view.pitch(), 0);
            detached = false;
        }
    }
}
