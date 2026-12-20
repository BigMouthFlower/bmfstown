package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.smith.SmithGear;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CarvedPumpkinBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.*;
import net.minecraft.world.item.ArmorItem;
import net.neoforged.neoforge.client.event.RegisterItemDecorationsEvent;

@net.neoforged.fml.common.EventBusSubscriber(modid=BmfTown.MOD_ID,value=net.neoforged.api.distmarker.Dist.CLIENT)
public final class SmithAppearance {
    private static final net.minecraft.client.resources.model.ModelResourceLocation UNLIT_LAMP =
            net.minecraft.client.resources.model.ModelResourceLocation.standalone(
                    ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID,"block/smith_lamp_off"));
    private SmithAppearance() {}

    @net.neoforged.bus.api.SubscribeEvent
    public static void additionalModels(net.neoforged.neoforge.client.event.ModelEvent.RegisterAdditional event) {
        event.register(UNLIT_LAMP);
    }
    private static ResourceLocation texture(String name) {
        return ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID,"textures/forge/"+name+".png");
    }

    public static void register(RegisterItemDecorationsEvent event) {
        for (var item : BuiltInRegistries.ITEM) if (item instanceof ArmorItem) {
            event.register(item, (g,font,stack,x,y) -> {
                int count = 0;
                for (String part : SmithGear.PARTS) if (SmithGear.has(stack,part)) {
                    g.pose().pushPose();
                    g.pose().translate(0,0,210);
                    g.blit(texture("badge_"+part),x+(count%3)*5,y+(count/3)*5,0,0,5,5,5,5);
                    g.pose().popPose();
                    count++;
                }
                return count > 0;
            });
        }
    }

    public static void worn(PoseStack pose, MultiBufferSource buffers, LivingEntity wearer,
                            EquipmentSlot slot, int light, HumanoidModel<?> model) {
        var stack = wearer.getItemBySlot(slot);
        if (!(stack.getItem() instanceof ArmorItem armor) || armor.getEquipmentSlot()!=slot) return;
        for (String part : SmithGear.PARTS) {
            if (part.equals("wing") || !SmithGear.has(stack,part)) continue;
            switch (part) {
                case "mask", "lamp", "turtle" -> {
                    if (slot != EquipmentSlot.HEAD) continue;
                    if (!part.equals("mask")) layer(pose,buffers,light,model,
                            part.equals("lamp") && !SmithGear.lampOn(stack) ? "lamp_off" : part);
                    attachment(pose,buffers,light,model,part,part.equals("lamp") ? SmithGear.lampOn(stack) : SmithGear.maskDown(stack));
                }
                case "chain" -> mail(pose,buffers,light,model,slot);
                default -> layer(pose,buffers,light,model,part);
            }
        }
    }

    private static final ResourceLocation SHELL = ResourceLocation.withDefaultNamespace("textures/models/armor/turtle_layer_1.png");
    private static final ResourceLocation IRON = ResourceLocation.withDefaultNamespace("textures/models/armor/iron_layer_1.png");
    private static final ResourceLocation STEEL = ResourceLocation.withDefaultNamespace("textures/models/armor/netherite_layer_1.png");
    private static final ModelPart.Cube PLATE = new ModelPart.Cube(6,6, -2,-2,-1, 4,4,2,
            0,0,0,false,64,32,java.util.EnumSet.allOf(Direction.class));
    private static final BlockState PUMPKIN = Blocks.CARVED_PUMPKIN.defaultBlockState()
            .setValue(CarvedPumpkinBlock.FACING,Direction.SOUTH);

    private static void layer(PoseStack pose, MultiBufferSource buffers, int light, HumanoidModel<?> model, String key) {
        var out = buffers.getBuffer(RenderType.armorCutoutNoCull(texture(key)));
        model.renderToBuffer(pose,out,light,OverlayTexture.NO_OVERLAY);
    }

    // Work in model pixels from the head pivot. The helmet surface is at z = -5.
    private static void attachment(PoseStack pose, MultiBufferSource buffers, int light,
                                   HumanoidModel<?> model, String key, boolean active) {
        if (!model.head.visible) return;
        pose.pushPose();
        if (model.young) {
            pose.scale(.75f,.75f,.75f);
            pose.translate(0,1,0);
        }
        model.head.translateAndRotate(pose);
        pose.scale(1f/16,1f/16,1f/16);
        switch(key) {
            case "mask" -> {
                for (int side = -1; side <= 1; side += 2)
                    plate(pose,buffers,light,STEEL,side*4.65f,-6.75f,-5.35f,1.15f,2.6f,1.85f);
                pose.pushPose();
                if (active) {
                    pose.translate(0,-3.1f,-5.55f);
                } else {
                    pose.translate(0,-8.85f,-5.25f);
                    pose.mulPose(Axis.XP.rotationDegrees(-51));
                }
                block(pose,buffers,light,PUMPKIN,9.25f,active ? 8 : 6,1.35f);
                pose.popPose();
            }
            case "lamp" -> {
                plate(pose,buffers,light,STEEL,0,-7.15f,-5.15f,3.8f,3.65f,1.1f);
                pose.translate(0,-8.49f,-6.45f);
                if (active) block(pose,buffers,LightTexture.FULL_BRIGHT,Blocks.LANTERN.defaultBlockState(),8,7.5f,5);
                else {
                    pose.scale(8,-7.5f,-5);
                    pose.translate(-.5,-.5,-.5);
                    var mc=Minecraft.getInstance();
                    mc.getBlockRenderer().getModelRenderer().renderModel(pose.last(),buffers.getBuffer(Sheets.cutoutBlockSheet()),
                            Blocks.LANTERN.defaultBlockState(),mc.getModelManager().getModel(UNLIT_LAMP),
                            1,1,1,light,OverlayTexture.NO_OVERLAY,net.neoforged.neoforge.client.model.data.ModelData.EMPTY,null);
                }
            }
            case "turtle" -> {
                plate(pose,buffers,light,STEEL,0,-1.25f,-5.1f,7.6f,3.1f,1.1f);
                plate(pose,buffers,light,SHELL,0,-1.6f,-5.95f,4.1f,3.45f,1.45f);
                for(int side = -1; side <= 1; side += 2) {
                    float x=side*3.18f;
                    plate(pose,buffers,light,IRON,x,-1.1f,-6.05f,2.15f,2.5f,1.5f);
                    plate(pose,buffers,light,STEEL,x,-1.1f,-6.89f,1.55f,1.85f,.3f);
                    plate(pose,buffers,light,IRON,x,-1.1f,-7.08f,1.55f,.38f,.16f);
                }
            }
        }
        pose.popPose();
    }

    private static void block(PoseStack pose, MultiBufferSource buffers, int light, BlockState block,
                              float width, float height, float depth) {
        pose.scale(width,-height,-depth);
        pose.translate(-.5,-.5,-.5);
        Minecraft.getInstance().getBlockRenderer().renderSingleBlock(block,pose,buffers,light,OverlayTexture.NO_OVERLAY);
    }

    private static void plate(PoseStack pose, MultiBufferSource buffers, int light, ResourceLocation material,
                              float x,float y,float z,float width,float height,float depth) {
        pose.pushPose();
        pose.translate(x,y,z);
        // Cube.compile converts model pixels to blocks. This local pose already uses pixels.
        pose.scale(width*4,height*4,depth*8);
        PLATE.compile(pose.last(),buffers.getBuffer(RenderType.armorCutoutNoCull(material)),light,OverlayTexture.NO_OVERLAY,-1);
        pose.popPose();
    }

    // Offset each section around its own pivot so the mail follows animated limbs.
    private static void mail(PoseStack pose, MultiBufferSource buffers, int light, HumanoidModel<?> model, EquipmentSlot slot) {
        var out = buffers.getBuffer(RenderType.armorCutoutNoCull(texture("chain")));
        pose.pushPose();
        if (model.young) {
            float scale = slot==EquipmentSlot.HEAD ? .75f : .5f;
            pose.scale(scale,scale,scale);
            pose.translate(0,slot==EquipmentSlot.HEAD ? 1 : 1.5,0);
        }
        if(slot==EquipmentSlot.HEAD) raised(pose,out,light,model.head,1.055f,1.055f);
        if(slot==EquipmentSlot.CHEST) {
            raised(pose,out,light,model.body,1.04f,1.13f);
            raised(pose,out,light,model.leftArm,1.11f,1.11f);
            raised(pose,out,light,model.rightArm,1.11f,1.11f);
        }
        if(slot==EquipmentSlot.LEGS || slot==EquipmentSlot.FEET) {
            raised(pose,out,light,model.leftLeg,1.045f,1.10f);
            raised(pose,out,light,model.rightLeg,1.045f,1.10f);
        }
        pose.popPose();
    }

    private static void raised(PoseStack pose, VertexConsumer out, int light, ModelPart part, float x, float z) {
        pose.pushPose();
        pose.translate(part.x*(1-x)/16,0,part.z*(1-z)/16);
        pose.scale(x,1,z);
        part.render(pose,out,light,OverlayTexture.NO_OVERLAY);
        pose.popPose();
    }
}
