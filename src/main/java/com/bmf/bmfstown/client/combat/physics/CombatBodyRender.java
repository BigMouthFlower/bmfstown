package com.bmf.bmfstown.client.combat.physics;

import com.bmf.bmfstown.BmfTown;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.*;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

@EventBusSubscriber(modid=BmfTown.MOD_ID,value=Dist.CLIENT)
public final class CombatBodyRender {
    private CombatBodyRender(){}
    // One bounded per-frame batch independent of the entity renderer's buffers.
    private static final MultiBufferSource.BufferSource BUFFER=MultiBufferSource.immediate(new ByteBufferBuilder(32768));
    private static final ResourceLocation WHITE=ResourceLocation.withDefaultNamespace("textures/block/white_concrete.png");
    private static final ModelPart CUBE=cube(0,0,16,16,16,64,64);
    private static final ModelPart[][] MODELS=new ModelPart[2][CombatBodies.Segment.values().length];
    private static final ModelPart[][] ARMOR=new ModelPart[2][6]; // leggings vs outer equipment
    private static final ModelPart HAT=cube(32,0,8,8,8,64,64,.5f,false);
    static {
        for(int i=0;i<2;i++){
            float extra=i==0?.5f:1f;
            ARMOR[i][0]=cube(0,0,8,8,8,64,32,extra,false);
            ARMOR[i][1]=cube(16,16,8,12,4,64,32,extra,false);
            ARMOR[i][2]=cube(40,16,4,12,4,64,32,extra,true);
            ARMOR[i][3]=cube(40,16,4,12,4,64,32,extra,false);
            ARMOR[i][4]=cube(0,16,4,12,4,64,32,extra,true);
            ARMOR[i][5]=cube(0,16,4,12,4,64,32,extra,false);
            int arm=i==0?4:3;
            MODELS[i][0]=cube(0,0,8,8,8,64,64);
            MODELS[i][1]=cube(16,16,8,12,4,64,64);
            MODELS[i][2]=cube(32,48,arm,12,4,64,64);
            MODELS[i][3]=cube(40,16,arm,12,4,64,64);
            MODELS[i][4]=cube(16,48,4,12,4,64,64);
            MODELS[i][5]=cube(0,16,4,12,4,64,64);
        }
    }
    private static ModelPart cube(int u,int v,int x,int y,int z,int tw,int th){
        return cube(u,v,x,y,z,tw,th,0,false);
    }
    private static ModelPart cube(int u,int v,int x,int y,int z,int tw,int th,float extra,boolean mirror){
        MeshDefinition mesh=new MeshDefinition();
        mesh.getRoot().addOrReplaceChild("body",CubeListBuilder.create().texOffs(u,v).mirror(mirror).addBox(-x*.5f,-y*.5f,-z*.5f,x,y,z,new net.minecraft.client.model.geom.builders.CubeDeformation(extra)),PartPose.ZERO);
        return LayerDefinition.create(mesh,tw,th).bakeRoot().getChild("body");
    }
    @SubscribeEvent public static void render(RenderLevelStageEvent event){
        if(event.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES||CombatBodies.LIVE.isEmpty())return;
        var mc=Minecraft.getInstance();
        if(mc.level==null||mc.level!=CombatBodies.world)return;
        var camera=event.getCamera().getPosition();
        var pose=event.getPoseStack();
        float f=event.getPartialTick().getGameTimeDeltaPartialTick(true);
        var q=new org.joml.Quaternionf();
        for(var b:CombatBodies.LIVE){
            Vec3 p=b.sleeping?b.p:b.last.lerp(b.p,f);
            if(p.distanceToSqr(camera)>80*80)continue;
            q.set(b.previousOrientation).slerp(b.orientation,f);
            if(!event.getFrustum().isVisible(CombatBodies.bounds(b,p,q).inflate(.55)))continue;
            int light=LevelRenderer.getLightColor(mc.level,BlockPos.containing(p));
            pose.pushPose();
            try{
                pose.translate(p.x-camera.x,p.y-camera.y,p.z-camera.z);
                pose.mulPose(q);
                switch(b.look){
                    case ITEM -> {
                        if(!b.exactItem)pose.scale(.5f,.5f,.5f);
                        else pose.translate(-b.meshOffset.x,-b.meshOffset.y,-b.meshOffset.z);
                        mc.getItemRenderer().renderStatic(null,b.stack,b.context,b.mirrored,pose,BUFFER,mc.level,light,OverlayTexture.NO_OVERLAY,0);
                    }
                    case WOOD -> {
                        pose.scale((float)b.half.x*2,(float)b.half.y*2,(float)b.half.z*2);
                        pose.translate(-.5,-.5,-.5);
                        mc.getBlockRenderer().renderSingleBlock(Blocks.OAK_PLANKS.defaultBlockState(),pose,BUFFER,light,OverlayTexture.NO_OVERLAY);
                    }
                    case PART -> {
                        if(b.skin==null){
                            pose.scale((float)b.half.x*2,(float)b.half.y*2,(float)b.half.z*2);
                            pose.translate(-.5,-.5,-.5);
                            CUBE.render(pose,BUFFER.getBuffer(RenderType.entityCutout(WHITE)),light,OverlayTexture.NO_OVERLAY,0xff000000|b.tint);
                        }else{
                            if(b.piece==null)pose.scale(-1,-1,1);
                            else if(b.scale!=1)pose.scale(b.scale,b.scale,b.scale);
                            var skin=BUFFER.getBuffer(RenderType.entityCutout(b.skin));
                            MODELS[b.slim?1:0][b.segment.ordinal()].render(pose,skin,light,OverlayTexture.NO_OVERLAY);
                            if(b.segment==CombatBodies.Segment.HEAD)HAT.render(pose,skin,light,OverlayTexture.NO_OVERLAY);
                            BUFFER.endBatch();
                            armorSingle(b.armor,b.segment,pose,light);
                            armorSingle(b.boots,b.segment,pose,light);
                        }
                    }
                    case COMPOSITE -> {
                        var skin=BUFFER.getBuffer(RenderType.entityCutout(b.skin));
                        for(var part:b.composite.parts){
                            pose.pushPose();
                            try{
                                pose.mulPose(part.local());
                                var segment=part.segment();
                                MODELS[b.slim?1:0][segment.ordinal()].render(pose,skin,light,OverlayTexture.NO_OVERLAY);
                                if(segment==CombatBodies.Segment.HEAD)HAT.render(pose,skin,light,OverlayTexture.NO_OVERLAY);
                            }finally{pose.popPose();}
                        }
                        BUFFER.endBatch();
                        LinkedHashMap<RenderType,List<ArmorDraw>> groups=new LinkedHashMap<>();
                        for(var part:b.composite.parts){
                            collectArmor(groups,part.armor(),part.segment(),part.local());
                            collectArmor(groups,part.boots(),part.segment(),part.local());
                        }
                        for(var entry:groups.entrySet()){
                            var buffer=BUFFER.getBuffer(entry.getKey());
                            for(var draw:entry.getValue()){
                                pose.pushPose();
                                try{
                                    pose.mulPose(draw.local);
                                    ARMOR[draw.inner?0:1][draw.segment.ordinal()].render(pose,buffer,light,OverlayTexture.NO_OVERLAY,draw.color);
                                }finally{pose.popPose();}
                            }
                            BUFFER.endBatch();
                        }
                    }
                }
            }finally{pose.popPose();}
        }
        BUFFER.endBatch();
    }
    /** Compute once on release so a held mesh rotates about its display center, not the wrist.
     * ItemRenderer applies camera transforms followed by translation(-.5); custom renderers
     * other than vanilla shield keep the compact generic collision approximation. */
    record HeldHull(net.minecraft.world.phys.AABB box,Vec3[] corners,Vec3 normal) {}
    static HeldHull heldHull(net.minecraft.client.multiplayer.ClientLevel world,net.minecraft.world.item.ItemStack stack,ItemDisplayContext context,boolean mirrored){
        var base=Minecraft.getInstance().getItemRenderer().getModel(stack,world,null,0);
        var transform=new com.mojang.blaze3d.vertex.PoseStack();
        var model=net.neoforged.neoforge.client.ClientHooks.handleCameraTransforms(transform,base,context,mirrored);
        transform.translate(-.5,-.5,-.5);
        net.minecraft.world.phys.AABB raw=null,contour=null;
        var point=new org.joml.Vector3f();
        if(model.isCustomRenderer()){
            if(!stack.is(net.minecraft.world.item.Items.SHIELD))return null;
            transform.scale(1,-1,-1);
            raw=new net.minecraft.world.phys.AABB(-.375,-.6875,-.125,.375,.6875,.3125);
        }else{
            var random=net.minecraft.util.RandomSource.create(42);
            for(int face=-1;face<6;face++){
                random.setSeed(42);
                var quads=model.getQuads(null,face<0?null:net.minecraft.core.Direction.from3DDataValue(face),random);
                if(quads.size()>4096)return null;
                for(var quad:quads){
                    int[] v=quad.getVertices();int step=v.length/4;
                    if(step<3)continue;
                    for(int k=0;k+2<v.length;k+=step){
                        point.set(Float.intBitsToFloat(v[k]),Float.intBitsToFloat(v[k+1]),Float.intBitsToFloat(v[k+2]));
                        raw=include(raw,point);
                        // Generated planar side quads follow opaque edges, unlike front/back rectangles.
                        if(quad.getDirection().getAxis()!=net.minecraft.core.Direction.Axis.Z)contour=include(contour,point);
                    }
                }
            }
        }
        if(raw==null)return null;
        boolean planar=raw.getZsize()<.18||model.isCustomRenderer();
        if(planar&&contour!=null&&contour.getXsize()>.01&&contour.getYsize()>.01&&contour.getZsize()>.01)raw=contour;
        Vec3[] corners=new Vec3[8];int n=0;
        net.minecraft.world.phys.AABB box=null;
        for(double x:new double[]{raw.minX,raw.maxX})for(double y:new double[]{raw.minY,raw.maxY})for(double z:new double[]{raw.minZ,raw.maxZ}){
            transform.last().pose().transformPosition(point.set((float)x,(float)y,(float)z));
            box=include(box,point);corners[n++]=new Vec3(point.x,point.y,point.z);
        }
        if(box==null||!Double.isFinite(box.getSize())||box.getSize()>2||box.getCenter().lengthSqr()>4)return null;
        Vec3 center=box.getCenter();
        for(int k=0;k<corners.length;k++)corners[k]=corners[k].subtract(center);
        var axis=transform.last().pose().transformDirection(new org.joml.Vector3f(0,0,1)).normalize();
        return new HeldHull(box.inflate(.001),corners,planar?new Vec3(axis.x,axis.y,axis.z):null);
    }
    private static net.minecraft.world.phys.AABB include(net.minecraft.world.phys.AABB a,org.joml.Vector3f v){
        if(a==null)return new net.minecraft.world.phys.AABB(v.x,v.y,v.z,v.x,v.y,v.z);
        return new net.minecraft.world.phys.AABB(Math.min(a.minX,v.x),Math.min(a.minY,v.y),Math.min(a.minZ,v.z),Math.max(a.maxX,v.x),Math.max(a.maxY,v.y),Math.max(a.maxZ,v.z));
    }
    private record ArmorDraw(org.joml.Matrix4f local,CombatBodies.Segment segment,int color,boolean inner){}
    private static void collectArmor(LinkedHashMap<RenderType,List<ArmorDraw>> groups,net.minecraft.world.item.ItemStack stack,CombatBodies.Segment part,org.joml.Matrix4f local){
        if(stack==null||!(stack.getItem() instanceof net.minecraft.world.item.ArmorItem a))return;
        boolean inner=a.getType()==net.minecraft.world.item.ArmorItem.Type.LEGGINGS;
        for(var layer:a.getMaterial().value().layers()){
            int color=layer.dyeable()?0xff000000|net.minecraft.world.item.component.DyedItemColor.getOrDefault(stack,net.minecraft.world.item.component.DyedItemColor.LEATHER_COLOR):-1;
            RenderType type=RenderType.armorCutoutNoCull(layer.texture(inner));
            groups.computeIfAbsent(type,k->new ArrayList<>()).add(new ArmorDraw(local,part,color,inner));
        }
    }
    private static void armorSingle(net.minecraft.world.item.ItemStack stack,CombatBodies.Segment part,com.mojang.blaze3d.vertex.PoseStack pose,int light){
        if(stack==null||!(stack.getItem() instanceof net.minecraft.world.item.ArmorItem a))return;
        boolean inner=a.getType()==net.minecraft.world.item.ArmorItem.Type.LEGGINGS;
        for(var layer:a.getMaterial().value().layers()){
            int color=layer.dyeable()?0xff000000|net.minecraft.world.item.component.DyedItemColor.getOrDefault(stack,net.minecraft.world.item.component.DyedItemColor.LEATHER_COLOR):-1;
            ARMOR[inner?0:1][part.ordinal()].render(pose,BUFFER.getBuffer(RenderType.armorCutoutNoCull(layer.texture(inner))),light,OverlayTexture.NO_OVERLAY,color);
            BUFFER.endBatch();
        }
    }
}


