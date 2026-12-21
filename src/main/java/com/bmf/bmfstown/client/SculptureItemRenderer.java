package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.sculpture.SculptureBlockEntity;
import com.bmf.bmfstown.sculpture.SculptureBlocks;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.extensions.common.*;
import java.util.LinkedHashMap;
import java.util.Map;

/** Inventory, hand and ground render the same material and sampled silhouette as the placed carving. */
@EventBusSubscriber(modid=BmfTown.MOD_ID,value=Dist.CLIENT)
public final class SculptureItemRenderer extends BlockEntityWithoutLevelRenderer {
    // CustomData is immutable; the item components, not the mutable stack identity, are the cache key.
    private final Map<CustomData,SculptureBlockEntity> previews=new LinkedHashMap<>(24,.75f,true){
        @Override protected boolean removeEldestEntry(Map.Entry<CustomData,SculptureBlockEntity> e){return size()>32;}
    };
    private SculptureItemRenderer(Minecraft mc){super(mc.getBlockEntityRenderDispatcher(),mc.getEntityModels());}
    @SubscribeEvent public static void register(RegisterClientExtensionsEvent e){
        e.registerItem(new IClientItemExtensions(){
            private SculptureItemRenderer render;
            @Override public BlockEntityWithoutLevelRenderer getCustomRenderer(){
                if(render==null)render=new SculptureItemRenderer(Minecraft.getInstance());return render;
            }
        },SculptureBlocks.ITEM.get());
    }
    @Override public void renderByItem(ItemStack stack,ItemDisplayContext context,PoseStack poses,MultiBufferSource buffers,int light,int overlay){
        var view=previews.computeIfAbsent(stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY),k->SculptureBlockEntity.displayPreview(stack));
        var renderer=Minecraft.getInstance().getBlockEntityRenderDispatcher().getRenderer(view);
        if(renderer==null)return;
        float fit=view.subject().startsWith("minecraft:")?.81f:.49f;
        poses.pushPose();poses.translate(.5,.04,.5);poses.scale(fit,fit,fit);poses.translate(-.5,0,-.5);
        renderer.render(view,0,poses,buffers,light,overlay);poses.popPose();
    }
}
