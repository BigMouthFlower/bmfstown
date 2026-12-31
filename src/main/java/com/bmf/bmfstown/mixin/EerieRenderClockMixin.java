package com.bmf.bmfstown.mixin;

import com.bmf.bmfstown.client.EerieClientClock;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Spatial network interpolation stays realtime; model interpolation follows fractional creature time. */
@Mixin(LevelRenderer.class)
abstract class EerieRenderClockMixin {
    @WrapOperation(method="renderEntity", at=@At(value="INVOKE", target=
            "Lnet/minecraft/client/renderer/entity/EntityRenderDispatcher;render(Lnet/minecraft/world/entity/Entity;DDDFFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V"))
    private void bmfstown$renderCreature(EntityRenderDispatcher dispatcher, Entity entity,
            double x, double y, double z, float yaw, float partial, PoseStack pose, MultiBufferSource buffers,
            int light, Operation<Void> vanilla) {
        vanilla.call(dispatcher, entity, x, y, z, yaw, EerieClientClock.renderPartial(entity, partial), pose, buffers, light);
    }
}