package com.bmf.bmfstown.mixin;
import com.bmf.bmfstown.client.ArmorVisibilityClient;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(HumanoidArmorLayer.class)
public abstract class ArmorVisibilityArmorMixin {
    @Inject(method="renderArmorPiece(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/entity/EquipmentSlot;ILnet/minecraft/client/model/HumanoidModel;FFFFFF)V",at=@At("HEAD"),cancellable=true)
    private void bmfstown$hide(PoseStack pose,MultiBufferSource buffer,LivingEntity wearer,EquipmentSlot slot,int light,HumanoidModel<?> model,float swing,float amount,float partial,float age,float yaw,float pitch,CallbackInfo ci){
        if(ArmorVisibilityClient.hidden(wearer,slot)) ci.cancel();
    }
    @Inject(method="renderArmorPiece(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/entity/EquipmentSlot;ILnet/minecraft/client/model/HumanoidModel;FFFFFF)V",at=@At("TAIL"))
    private void bmfstown$parts(PoseStack pose,MultiBufferSource buffer,LivingEntity wearer,EquipmentSlot slot,int light,HumanoidModel<?> model,float swing,float amount,float partial,float age,float yaw,float pitch,CallbackInfo ci){
        com.bmf.bmfstown.client.SmithAppearance.worn(pose,buffer,wearer,slot,light,model);
    }
}
