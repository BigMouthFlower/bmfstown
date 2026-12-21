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
        var form=be.getBlockState().getValue(SculptureForm.FORM);boolean small=form.narrow();float center=compact||small?.5F:1F;
        for (int i=0;i<(compact?2:3);i++) {
            float width = compact?(i==0?13F:11F)/16F:small?(i==0?16:i==1?14:15)/16F:(28-2*i)/16F;
            poses.pushPose();
            poses.translate(center-width/2, (small?(i==0?0:i==1?1:3):i*2)/16F, center-width/2);
            poses.scale(width, (compact&&i==1||small&&i!=1)?1/16F:2/16F, width);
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
        float scale = compact?(animal == null ? .39F : animal.scale()):form.figureScale();
        int figureLight=light;
        if (!compact && be.getLevel()!=null) figureLight=LevelRenderer.getLightColor(be.getLevel(),be.getBlockPos().above());
        poses.pushPose();
        poses.translate(center, (compact?3:small?4:6)/16F + scale * 1.5F, center);
        poses.mulPose(Axis.YP.rotationDegrees(180F - be.getBlockState().getValue(HorizontalDirectionalBlock.FACING).toYRot()));
        poses.scale(-scale,-scale,scale);
        mesh.render(poses,buffers.getBuffer(RenderType.entityCutoutNoCull(texture)),figureLight,OverlayTexture.NO_OVERLAY);
        if(animal==null && small)carvedEquipment(be,mesh,poses,buffers,figureLight);
        if ("minecraft:sheep".equals(be.subject())) {
            var fleeceStone = surface(new Surface(sprite.contents().name(), vanilla("sheep/sheep_fur"), be.relief()));
            fleece.render(poses,buffers.getBuffer(RenderType.entityCutoutNoCull(fleeceStone)),figureLight,OverlayTexture.NO_OVERLAY);
        }
        poses.popPose();
    }

    // Work in vanilla model pixels, not item units. Never ask an entity or a mutable stack for a live model.
    private static void cut(SculptureBlockEntity be,PoseStack ps,MultiBufferSource buffers,int light,
                            double x,double y,double z,double w,double h,double d){
        ps.pushPose();ps.translate(x/16,y/16,z/16);ps.scale((float)(w/16),(float)(h/16),(float)(d/16));
        Minecraft.getInstance().getBlockRenderer().renderSingleBlock(be.material(),ps,buffers,light,OverlayTexture.NO_OVERLAY,ModelData.EMPTY,null);ps.popPose();
    }
    private static void carvedEquipment(SculptureBlockEntity be,ModelPart mesh,PoseStack ps,MultiBufferSource buf,int light){
        if(!be.gear("head").isEmpty()){
            ps.pushPose();mesh.getChild("head").translateAndRotate(ps);
            cut(be,ps,buf,light,-4.6,-9,-4.6,9.2,4.2,9.2);
            for(int sx:new int[]{-1,1})cut(be,ps,buf,light,sx*4.1-.55,-5,-4.35,1.1,4.5,8.8);
            cut(be,ps,buf,light,-4.4,-5,3.65,8.8,3.7,1);ps.popPose();
        }
        if(!be.gear("chest").isEmpty()){
            cut(be,ps,buf,light,-4.55,-.45,-2.65,9.1,11.2,5.3);
            cut(be,ps,buf,light,-4.1,1,-3.05,8.2,3,.45);
            for(boolean left:new boolean[]{false,true}){
                ps.pushPose();mesh.getChild(left?"left_arm":"right_arm").translateAndRotate(ps);
                cut(be,ps,buf,light,left?-1.45:-3.55,-2.55,-2.55,5,4.1,5.1);ps.popPose();
            }
        }
        for(String leg:new String[]{"right_leg","left_leg"}){
            ps.pushPose();mesh.getChild(leg).translateAndRotate(ps);
            if(!be.gear("legs").isEmpty())cut(be,ps,buf,light,-2.23,-.2,-2.23,4.46,8.4,4.46);
            if(!be.gear("feet").isEmpty()){
                cut(be,ps,buf,light,-2.35,7,-2.4,4.7,4.7,4.8);
                cut(be,ps,buf,light,-2.4,10.25,-3.2,4.8,1.75,5.7);
            }ps.popPose();
        }
        for(boolean left:new boolean[]{false,true}){
            String id=be.gear(left==be.leftHanded()?"mainhand":"offhand");if(id.isEmpty())continue;
            var key=ResourceLocation.tryParse(id);if(key==null)continue;
            var item=net.minecraft.core.registries.BuiltInRegistries.ITEM.getOptional(key).orElse(null);if(item==null)continue;
            ps.pushPose();mesh.getChild(left?"left_arm":"right_arm").translateAndRotate(ps);
            ps.translate((left?.9:-.9)/16,9.0/16,-2.5/16);
            if(item instanceof net.minecraft.world.item.ShieldItem){
                ps.mulPose(Axis.YP.rotationDegrees(left?-24:24));
                cut(be,ps,buf,light,-3.5,-7,-1.45,7,9,1.45);
                cut(be,ps,buf,light,-2.75,2,-1.45,5.5,2,1.45);
                cut(be,ps,buf,light,-1,-4,-1.8,2,5,.5);
            }else if(item instanceof net.minecraft.world.item.SwordItem || item instanceof net.minecraft.world.item.DiggerItem
                   || item instanceof net.minecraft.world.item.MaceItem || item instanceof net.minecraft.world.item.TridentItem){
                ps.mulPose(Axis.XP.rotationDegrees(44));
                cut(be,ps,buf,light,-.6,-4,-.6,1.2,7,1.2);
                if(item instanceof net.minecraft.world.item.SwordItem){
                    cut(be,ps,buf,light,-2.55,-4.75,-.65,5.1,1,.95);
                    cut(be,ps,buf,light,-1,-13,-.55,2,8.4,.95);cut(be,ps,buf,light,-.55,-14.3,-.55,1.1,1.35,.95);
                }else if(item instanceof net.minecraft.world.item.TridentItem){
                    cut(be,ps,buf,light,-.52,-14,-.52,1.04,11,1.04);
                    cut(be,ps,buf,light,-2.45,-14.3,-.55,4.9,1.1,1.1);
                    for(int i=-1;i<=1;i++)cut(be,ps,buf,light,i*1.85-.48,-18.5+(i==0?-.6:0),-.48,.96,4.5,.96);
                }else if(item instanceof net.minecraft.world.item.MaceItem){
                    cut(be,ps,buf,light,-2.65,-8,-2.1,5.3,4.6,4.2);
                }else if(item instanceof net.minecraft.world.item.PickaxeItem){
                    cut(be,ps,buf,light,-3.3,-5.4,-.75,6.6,1.5,1.5);
                    for(int i:new int[]{-1,1})cut(be,ps,buf,light,i*3.2-.6,-4.4,-.6,1.2,1.7,1.2);
                }else if(item instanceof net.minecraft.world.item.AxeItem){
                    cut(be,ps,buf,light,-1,-6.85,-.9,4.3,3.8,1.8);cut(be,ps,buf,light,2.5,-6.5,-.9,1.4,4.2,1.8);
                }else cut(be,ps,buf,light,-1.3,-7.1,-.8,2.6,3.5,1.6);
            }else if(item instanceof net.minecraft.world.item.BowItem || item instanceof net.minecraft.world.item.CrossbowItem){
                boolean cross=item instanceof net.minecraft.world.item.CrossbowItem;
                if(cross)ps.mulPose(Axis.ZP.rotationDegrees(85));
                cut(be,ps,buf,light,-.65,-3.6,-.8,1.3,7.2,1.6);
                for(int i:new int[]{-1,1}){
                    cut(be,ps,buf,light,-.6,i<0?-6.4:3.4,-.3,1.2,3,1.35);
                    cut(be,ps,buf,light,-.5,i<0?-8:6.2,.7,1,2,1.5);
                }
                cut(be,ps,buf,light,-.2,-7.25,1.83,.4,14.5,.4);
                if(cross)cut(be,ps,buf,light,-4.5,-.6,-.75,9,1.2,1.5);
            }ps.popPose();
        }
    }

    @Override public AABB getRenderBoundingBox(SculptureBlockEntity be) {
        var pos=be.getBlockPos();var form=be.getBlockState().getValue(SculptureForm.FORM);
        return form==SculptureForm.LEGACY?new AABB(pos):new AABB(pos.getX(),pos.getY(),pos.getZ(),pos.getX()+(form.narrow()?1:2),pos.getY()+form.height,pos.getZ()+(form.narrow()?1:2));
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
