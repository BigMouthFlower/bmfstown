package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.sculpture.SculptureBlocks;
import com.bmf.bmfstown.sculpture.SculptureForm;
import net.minecraft.world.phys.AABB;
import net.minecraft.client.renderer.LevelRenderer;
import com.bmf.bmfstown.sculpture.SculptureBlockEntity;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/** Life-size carved figures on a stepped plinth. No live entities are spawned for display. */
@EventBusSubscriber(modid = BmfTown.MOD_ID, value = Dist.CLIENT)
public final class SculptureRenderer implements BlockEntityRenderer<SculptureBlockEntity> {
    private record Figure(ModelPart mesh, ResourceLocation skin, float scale) {}
    private record Surface(ResourceLocation stone, ResourceLocation skin, boolean relief) {}
    private static final Map<Surface,ResourceLocation> surfaces = new LinkedHashMap<>(64,.75F,true);
    private static final String[] OVERLAYS = {"hat","jacket","left_sleeve","right_sleeve","left_pants","right_pants"};
    private static final ResourceLocation FALLBACK = ResourceLocation.withDefaultNamespace("textures/entity/player/wide/steve.png");
    private final ModelPart classic, slim, fleece;
    private final Map<String,Figure> animals;
    public SculptureRenderer(BlockEntityRendererProvider.Context ctx) {
        fleece = ctx.bakeLayer(ModelLayers.SHEEP_FUR);
        classic = ctx.bakeLayer(ModelLayers.PLAYER);
        slim = ctx.bakeLayer(ModelLayers.PLAYER_SLIM);
        for (ModelPart model : new ModelPart[]{classic,slim}) {
            model.getChild("cloak").visible = false;
            model.getChild("ear").visible = false;
            for (String part : new String[]{"head","hat"}) model.getChild(part).yRot = -.09F;
            for (String part : new String[]{"left_arm","left_sleeve"}) model.getChild(part).xRot = -.12F;
        }
        animals = Map.of(
            "minecraft:cow", new Figure(ctx.bakeLayer(ModelLayers.COW), vanilla("cow/cow"), .48F),
            "minecraft:sheep", new Figure(ctx.bakeLayer(ModelLayers.SHEEP), vanilla("sheep/sheep"), .49F),
            "minecraft:chicken", new Figure(ctx.bakeLayer(ModelLayers.CHICKEN), vanilla("chicken"), .74F),
            "minecraft:pig", new Figure(ctx.bakeLayer(ModelLayers.PIG), vanilla("pig/pig"), .55F));
    }
    private static ResourceLocation vanilla(String path) {
        return ResourceLocation.withDefaultNamespace("textures/entity/" + path + ".png");
    }
    @SubscribeEvent public static void register(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(SculptureBlocks.TYPE.get(), SculptureRenderer::new);
    }
    @SubscribeEvent public static void reload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) manager -> {
            var textures = Minecraft.getInstance().getTextureManager();
            for (var id : surfaces.values()) if (id.getPath().startsWith("dynamic/bmf_stone_carving_")) textures.release(id);
            surfaces.clear();
        });
    }
    @Override public void render(SculptureBlockEntity be, float partial, PoseStack poses, MultiBufferSource buffers, int light, int overlay) {
        BlockState material = be.material();
        var mc = Minecraft.getInstance();
        boolean compact=be.getBlockState().getValue(SculptureForm.FORM)==SculptureForm.LEGACY;
        float center=compact?.5F:1F;
        for (int i=0;i<(compact?2:3);i++) {
            float width = compact?(i==0?13F:11F)/16F:(28-2*i)/16F;
            poses.pushPose();
            poses.translate(center-width/2, i*2/16F, center-width/2);
            poses.scale(width, compact&&i==1?1/16F:2/16F, width);
            mc.getBlockRenderer().renderSingleBlock(material, poses, buffers, light, OverlayTexture.NO_OVERLAY, ModelData.EMPTY, null);
            poses.popPose();
        }
        Figure animal = animals.get(be.subject());
        var skin = animal == null ? ClientSkinCatalog.locationOf(be.skin()) : animal.skin();
        if (skin == null) skin = FALLBACK;
        var sprite = mc.getBlockRenderer().getBlockModel(material).getParticleIcon(ModelData.EMPTY);
        var texture = surface(new Surface(sprite.contents().name(), skin, be.relief()));
        ModelPart mesh = animal == null ? (ClientSkinCatalog.isSlim(be.skin())?slim:classic) : animal.mesh();
        if (animal == null) for (String layer : OVERLAYS) mesh.getChild(layer).visible = be.relief();
        float scale = compact?(animal == null ? .39F : animal.scale()):1F;
        int figureLight=light;
        if (!compact && be.getLevel()!=null) figureLight=LevelRenderer.getLightColor(be.getLevel(),be.getBlockPos().above());
        poses.pushPose();
        poses.translate(center, (compact?3:6)/16F + scale * 1.5F, center);
        poses.mulPose(Axis.YP.rotationDegrees(180F - be.getBlockState().getValue(HorizontalDirectionalBlock.FACING).toYRot()));
        poses.scale(-scale,-scale,scale);
        mesh.render(poses,buffers.getBuffer(RenderType.entityCutoutNoCull(texture)),figureLight,OverlayTexture.NO_OVERLAY);
        if ("minecraft:sheep".equals(be.subject())) {
            var fleeceStone = surface(new Surface(sprite.contents().name(), vanilla("sheep/sheep_fur"), be.relief()));
            fleece.render(poses,buffers.getBuffer(RenderType.entityCutoutNoCull(fleeceStone)),figureLight,OverlayTexture.NO_OVERLAY);
        }
        poses.popPose();
    }

    @Override public AABB getRenderBoundingBox(SculptureBlockEntity be) {
        var pos=be.getBlockPos();var form=be.getBlockState().getValue(SculptureForm.FORM);
        return form==SculptureForm.LEGACY?new AABB(pos):new AABB(pos.getX(),pos.getY(),pos.getZ(),pos.getX()+2,pos.getY()+form.height,pos.getZ()+2);
    }

    private static ResourceLocation surface(Surface key) {
        var old = surfaces.get(key);
        if (old != null) return old;
        var mc = Minecraft.getInstance();
        ResourceLocation result;
        var stoneFile = key.stone().withPath(p -> "textures/" + p + ".png");
        try (var a=mc.getResourceManager().open(key.skin()); var b=mc.getResourceManager().open(stoneFile);
             NativeImage subject=NativeImage.read(a); NativeImage grain=NativeImage.read(b)) {
            int w=subject.getWidth(), h=subject.getHeight();
            // Keep the stone palette, but cut through high-contrast veins where faces are carved.
            int gh=Math.min(grain.getWidth(),grain.getHeight());
            long[] means=new long[3];
            for(int sy=0;sy<gh;sy++) for(int sx=0;sx<grain.getWidth();sx++) {
                int value=grain.getPixelRGBA(sx,sy);
                for(int ch=0;ch<3;ch++) means[ch]+=(value>>(ch*8))&255;
            }
            for(int ch=0;ch<3;ch++) means[ch]/=(long)gh*grain.getWidth();
            boolean human = key.skin().getPath().contains("player") || key.skin().getNamespace().equals(BmfTown.MOD_ID);
            NativeImage carved = new NativeImage(w,h,false);
            for (int y=0;y<h;y++) for (int x=0;x<w;x++) {
                int pixel=subject.getPixelRGBA(x,y);
                int stone=grain.getPixelRGBA(x%grain.getWidth(),y%gh);
                int luma=luma(pixel);
                int neighbour=luma(subject.getPixelRGBA(Math.max(0,x-1),Math.max(0,y-1)));
                double shade=key.relief()? .50+.76*luma/255.0+Math.max(-.14,Math.min(.14,(luma-neighbour)/410.0)):1;
                int packed=pixel & 0xff000000;
                for (int shift=0;shift<24;shift+=8) {
                    int channel=stone>>shift&255;
                    boolean facial=human && y>=h/8 && y<h/4 && ((x>=w/8&&x<w/4)||(x>=5*w/8&&x<3*w/4));
                    double grainWeight=facial?.14:.32;
                    double base=key.relief()? grainWeight*channel+(1-grainWeight)*means[shift/8] : channel;
                    double highlight=key.relief()? Math.max(0,luma-28)*(facial?.26:.095)*(1-means[shift/8]/255.0) : 0;
                    packed |= Math.min(255,(int)(base*shade+highlight))<<shift;
                }
                carved.setPixelRGBA(x,y,packed);
            }
            result=mc.getTextureManager().register("bmf_stone_carving",new DynamicTexture(carved));
        } catch (IOException|RuntimeException ex) {
            result=ResourceLocation.withDefaultNamespace("textures/block/stone.png");
            BmfTown.LOGGER.debug("Could not resolve sculpture surface {}: {}",key,ex.toString());
        }
        if (surfaces.size()>=256) {
            var it=surfaces.entrySet().iterator(); var stale=it.next().getValue(); it.remove();
            if(stale.getPath().startsWith("dynamic/bmf_stone_carving_")) mc.getTextureManager().release(stale);
        }
        surfaces.put(key,result);
        return result;
    }
    private static int luma(int abgr) {
        return ((abgr&255)*54+(abgr>>8&255)*183+(abgr>>16&255)*19)>>8;
    }
}
