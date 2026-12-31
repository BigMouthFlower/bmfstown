package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.eerie.LichenPreview;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.SheepFurModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.animal.Sheep;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.model.pipeline.VertexConsumerWrapper;

/** 地衣沿用正在渲染的姿势。羊毛另有外层模型，剪毛后只画本体。 */
@EventBusSubscriber(modid = BmfTown.MOD_ID, value = Dist.CLIENT)
public final class LichenLayer<T extends net.minecraft.world.entity.LivingEntity, M extends EntityModel<T>> extends RenderLayer<T, M> {
    private final SheepFurModel<Sheep> wool;

    private LichenLayer(LivingEntityRenderer<T, M> renderer, SheepFurModel<Sheep> wool) {
        super(renderer);
        this.wool = wool;
    }

    @SubscribeEvent public static void layers(EntityRenderersEvent.AddLayers event) {
        // 注册表中凡复用标准生物模型渲染器的生物（含模组）均能挂载。
        java.util.Set<LivingEntityRenderer<?, ?>> attached =
                java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (EntityType<?> type : event.getEntityTypes()) {
            if (type == EntityType.PLAYER || type == EntityType.ARMOR_STAND) continue;
            if (event.getRenderer(type) instanceof LivingEntityRenderer<?, ?> renderer && attached.add(renderer)) {
                attach(renderer, type == EntityType.SHEEP
                        ? new SheepFurModel<>(event.getEntityModels().bakeLayer(ModelLayers.SHEEP_FUR)) : null);
            }
        }
    }
    private static <T extends net.minecraft.world.entity.LivingEntity, M extends EntityModel<T>> void attach(
            LivingEntityRenderer<T, M> renderer, SheepFurModel<Sheep> wool) {
        renderer.addLayer(new LichenLayer<>(renderer, wool));
    }

    @Override public void render(PoseStack pose, MultiBufferSource buffers, int light, T entity,
                                 float swing, float amount, float partial, float ticks, float yaw, float pitch) {
        float time = LichenOverlay.age(entity.level(), entity.blockPosition(), partial);
        if (time < 0 || entity.isInvisible() || !entity.isAlive() || ResidentPortrait.rendering()
                || entity instanceof Player || entity instanceof ArmorStand) return;
        float coverage = (float)(1.0 - LichenPreview.speedAt(time));
        if (coverage <= 0) return;
        int color = ((int) (240 * Math.min(1, coverage)) << 24) | 0xC5FFEC;
        var output = buffers.getBuffer(RenderType.entityTranslucentEmissive(LichenOverlay.TEXTURE, false));
        var tiled = new VertexConsumerWrapper(output) {
            @Override public VertexConsumer setUv(float u, float v) {
                return super.setUv(u * 4, v * 4);
            }
        };
        getParentModel().renderToBuffer(pose, tiled, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, color);
        if (wool != null && entity instanceof Sheep sheep && !sheep.isSheared()) {
            wool.young = sheep.isBaby();
            wool.prepareMobModel(sheep, swing, amount, partial);
            wool.setupAnim(sheep, swing, amount, ticks, yaw, pitch);
            wool.renderToBuffer(pose, tiled, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, color);
        }
    }
}
