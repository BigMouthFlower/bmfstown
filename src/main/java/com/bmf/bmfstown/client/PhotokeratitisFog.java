package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEffects;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ViewportEvent;

/**
 * 光性角膜炎的视觉表现：只对当前客户端视角中患有该效果的生灵生效，
 * 使用明亮的纯白雾色，并按原版失明同样方式收缩雾距离；不影响其他玩家。
 */
@EventBusSubscriber(modid = BmfTown.MOD_ID, value = Dist.CLIENT)
public final class PhotokeratitisFog {
    private PhotokeratitisFog() {}

    static MobEffectInstance effect(Entity entity) {
        if (entity instanceof LivingEntity living) {
            return living.getEffect(ModEffects.PHOTOKERATITIS);
        }
        return null;
    }

    static float endDistance(MobEffectInstance instance, float originalFar) {
        return instance.isInfiniteDuration() ? 5.0F
                : Mth.lerp(Math.min(1.0F, instance.getDuration() / 20.0F), originalFar, 5.0F);
    }

    @SubscribeEvent
    public static void fogColor(ViewportEvent.ComputeFogColor event) {
        if (effect(event.getCamera().getEntity()) == null || IrisBridge.active()) return;
        event.setRed(1.0F);
        event.setGreen(1.0F);
        event.setBlue(1.0F);
    }

    @SubscribeEvent
    public static void fogDistance(ViewportEvent.RenderFog event) {
        var instance = effect(event.getCamera().getEntity());
        if (instance == null || IrisBridge.active()) return;
        float end = endDistance(instance, event.getFarPlaneDistance());
        if (event.getMode() == FogRenderer.FogMode.FOG_SKY) {
            event.setNearPlaneDistance(0.0F);
            event.setFarPlaneDistance(end * 0.8F);
        } else {
            event.setNearPlaneDistance(end * 0.25F);
            event.setFarPlaneDistance(end);
        }
        event.setCanceled(true);
    }
}
