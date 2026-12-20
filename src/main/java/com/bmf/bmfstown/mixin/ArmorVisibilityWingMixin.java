package com.bmf.bmfstown.mixin;
import com.bmf.bmfstown.client.ArmorVisibilityClient;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.entity.layers.ElytraLayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ElytraLayer.class)
public abstract class ArmorVisibilityWingMixin {
    @Inject(method="render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;ILnet/minecraft/world/entity/LivingEntity;FFFFFF)V",at=@At("HEAD"),cancellable=true)
    private void bmfstown$hide(PoseStack pose,MultiBufferSource buffer,int light,LivingEntity wearer,float swing,float amount,float partial,float age,float yaw,float pitch,CallbackInfo ci){
        if(!wearer.isFallFlying() && ArmorVisibilityClient.hidden(wearer,EquipmentSlot.CHEST)) ci.cancel();
    }
}
