package com.bmf.bmfstown.mixin;
import com.bmf.bmfstown.smith.SmithGear;
import net.minecraft.client.renderer.entity.layers.ElytraLayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
@Mixin(ElytraLayer.class)
public abstract class SmithWingLayerMixin{
 @Inject(method="shouldRender",at=@At("RETURN"),cancellable=true)
 private void bmfstown$wing(ItemStack stack,LivingEntity e,CallbackInfoReturnable<Boolean> cir){
   if(SmithGear.has(stack,"wing"))cir.setReturnValue(true);
 }
}