package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.entity.Resident;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.client.renderer.entity.layers.CustomHeadLayer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import com.bmf.bmfstown.client.combat.ResidentHandLayer;
import com.bmf.bmfstown.client.combat.CombatVisuals;
import com.bmf.bmfstown.client.combat.CombatSeparation;
import com.bmf.bmfstown.client.combat.physics.CombatBodies.Segment;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.common.ItemAbilities;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

/**
 * 镇民渲染器（v0.15 皮肤系统：双模型 + 按皮肤选贴图）。
 *
 * <h2>为什么不能直接复用 VillagerRenderer</h2>
 * 原版 {@code VillagerRenderer extends MobRenderer<Villager, VillagerModel<Villager>>}，
 * 两个类型参数都<b>写死成 Villager</b>。而 {@code EntityRenderersEvent.RegisterRenderers
 * #registerEntityRenderer} 的签名是：
 *
 * <pre>{@code <T extends Entity> void registerEntityRenderer(
 *         EntityType<? extends T> type, EntityRendererProvider<T> provider)}</pre>
 *
 * 传 {@code EntityType<Resident>} 进去时，编译器推出 {@code T = Resident}，
 * 但 provider 实际返回的是 {@code T = Villager} 的渲染器，等式约束冲突，
 * 于是报「等式约束条件: Villager，下限: Resident」。
 *
 * <p>解决办法只有一个：<b>自己继承 MobRenderer，把类型参数写成 Resident</b>。
 *
 * <h2>双模型：经典（4px 臂）+ 纤细（3px 臂）</h2>
 * 皮肤 PNG 头/身/腿 UV 完全通用，唯一分歧是手臂：经典臂 4px 粗（UV 窗口宽 16px）、
 * 纤细臂 3px 粗（UV 窗口宽 12px）。所以目录里每张皮肤带 slim 标志，渲染时：
 * <ul>
 *   <li><b>本体模型</b>：烘 {@code PLAYER}（经典）与 {@code PLAYER_SLIM}（纤细）
 *       两套（几何同为标准 HumanoidModel 网格），在 {@link #render} 里按皮肤的
 *       slim 标志直接换 {@code this.model} 引用——原版渲染链（动画/手持/头部）
 *       全部跟着新模型走；</li>
 *   <li><b>护甲</b>：HumanoidArmorLayer 的模型在构造期固定，换不了——
 *       挂<b>两层</b>（经典对 + 纤细对），各在 render 前按 slim 标志二选一放行。</li>
 * </ul>
 * 目录查不到（未指派/目录为空/皮肤被删）→ 经典模型 + 僵尸占位贴图（语义兜底）。
 *
 * <h2>四个渲染层（Layer）</h2>
 * {@code MobRenderer} 默认只画模型本体。要让装备可见，必须手动挂层：
 * <ol>
 *   <li><b>HumanoidArmorLayer ×2</b> —— 四件护甲，经典/纤细各一对；
 *       <b>必须先挂</b>，否则外面的武器会被胸甲遮住。</li>
 *   <li><b>ItemInHandLayer</b> —— 主手/副手物品。</li>
 *   <li><b>CustomHeadLayer</b> —— 头盔以外的"戴在头上"的东西。</li>
 * </ol>
 */
@EventBusSubscriber(modid = BmfTown.MOD_ID, value = Dist.CLIENT)
public class ResidentRenderer extends MobRenderer<Resident, ResidentModel> {

    /** 占位贴图：僵尸（皮肤目录查不到时的语义兜底——"这是没脸居民的临时样子"）。 */
    static final ResourceLocation FALLBACK_TEXTURE =
            ResourceLocation.withDefaultNamespace("textures/entity/zombie/zombie.png");

    // 原版乘客位置扣掉 VEHICLE 锚点高度（镇民为 0，玩家为 0.6）。
    // 以玩家骑马时的髋部为准：LivingEntityRenderer 上移 1.501，腿根 12px，
    // PlayerRenderer 另缩放为 15/16；只补高度差，保持镇民本身和装备的大小。
    private final ResidentHandLayer combatHands;
    private static final double HORSE_RIDER_Y =
            -Player.DEFAULT_VEHICLE_ATTACHMENT.y - (1.501D - 12.0D / 16.0D) * (1.0D - 0.9375D);

    @Override
    protected void renderNameTag(Resident resident, net.minecraft.network.chat.Component name, PoseStack pose,
                                 MultiBufferSource buffers, int light, float partial) {
        if (ResidentPortrait.rendering()) return;
        super.renderNameTag(resident, name, pose, buffers, light, partial);
    }

    private final ResidentModel classicModel;
    private final ResidentModel slimModel;

    public ResidentRenderer(EntityRendererProvider.Context context) {
        // 第三个参数 0.5F 是影子大小（方块单位）。
        // 底模型默认经典；render() 里按皮肤 slim 标志实时换引用。
        super(context, new ResidentModel(context.bakeLayer(ModelLayers.PLAYER)), 0.5F);
        this.classicModel = this.model;
        this.slimModel = new ResidentModel(context.bakeLayer(ModelLayers.PLAYER_SLIM));

        // ---- 层 1a：护甲（经典 4px 臂对）----
        this.addLayer(armorLayer(context, false));
        // ---- 层 1b：护甲（纤细 3px 臂对）----
        this.addLayer(armorLayer(context, true));

        // ---- 层 2：手持物 ----
        this.combatHands = new ResidentHandLayer(this, context.getItemInHandRenderer());
        this.addLayer(combatHands);

        // ---- 层 3：头部装饰 ----
        this.addLayer(new CustomHeadLayer<Resident,ResidentModel>(this, context.getModelSet(), context.getItemInHandRenderer()) {
            @Override public void render(PoseStack pose,MultiBufferSource buffer,int light,Resident r,float walk,float speed,
                                         float partial,float age,float yaw,float pitch) {
                if (!ResidentPortrait.rendering() && CombatSeparation.hidden(r,Segment.HEAD)) return;
                super.render(pose,buffer,light,r,walk,speed,partial,age,yaw,pitch);
            }
        });
    }

    /**
     * 造一对护甲层：slim=false 用经典护甲烘焙层，true 用纤细对。
     * 两层都常驻，render 前按实体皮肤的 slim 标志放行其一——
     * HumanoidArmorLayer 的模型是构造期固定的，per-entity 选模型只能靠这个办法。
     */
    private HumanoidArmorLayer<Resident, ResidentModel, HumanoidModel<Resident>> armorLayer(
            EntityRendererProvider.Context context, boolean slim) {
        HumanoidModel<Resident> inner = new HumanoidModel<>(context.bakeLayer(
                slim ? ModelLayers.PLAYER_SLIM_INNER_ARMOR : ModelLayers.PLAYER_INNER_ARMOR));
        HumanoidModel<Resident> outer = new HumanoidModel<>(context.bakeLayer(
                slim ? ModelLayers.PLAYER_SLIM_OUTER_ARMOR : ModelLayers.PLAYER_OUTER_ARMOR));
        return new HumanoidArmorLayer<>(this, inner, outer, context.getModelManager()) {
            private Resident current;
            @Override protected void setPartVisibility(HumanoidModel<Resident> model, net.minecraft.world.entity.EquipmentSlot slot) {
                super.setPartVisibility(model,slot);
                if (current!=null) CombatSeparation.mask(current,model);
            }
            @Override
            public void render(PoseStack poseStack, MultiBufferSource buffer, int packedLight,
                               Resident entity, float limbSwing, float limbSwingAmount,
                               float partialTicks, float ageInTicks, float netHeadYaw, float headPitch) {
                if (ClientSkinCatalog.isSlim(entity.getSkinId()) != slim) {
                    return; // 不是本层的模型变体：跳过（由另一层负责）
                }
                current=ResidentPortrait.rendering()?null:entity;
                try {
                    super.render(poseStack, buffer, packedLight, entity, limbSwing, limbSwingAmount,
                            partialTicks, ageInTicks, netHeadYaw, headPitch);
                } finally { current=null; }
            }
        };
    }

    @Override
    public void render(Resident entity, float entityYaw, float partialTicks,
                       PoseStack poseStack, MultiBufferSource buffer, int packedLight) {
        if (!ResidentPortrait.rendering() && CombatSeparation.bodyHidden(entity)) return;
        boolean portrait=ResidentPortrait.rendering();
        ResidentModel selected=ClientSkinCatalog.isSlim(entity.getSkinId())?slimModel:classicModel;
        int hidden=portrait?0:CombatSeparation.mask(entity,selected);
        combatHands.begin(entity, partialTicks, poseStack, portrait, getTextureLocation(entity));
        try {
            renderBody(entity, entityYaw, partialTicks, poseStack, buffer, packedLight);
        } finally {
            combatHands.end();
            CombatSeparation.unmask(selected,hidden);
        }
    }
    private void renderBody(Resident entity, float entityYaw, float partialTicks,
                            PoseStack poseStack, MultiBufferSource buffer, int packedLight) {
        // 本体模型按皮肤 slim 标志切换：动画/手持/头部装饰全跟父渲染链走
        this.model = ClientSkinCatalog.isSlim(entity.getSkinId()) ? this.slimModel : this.classicModel;
        this.model.leftArmPose = HumanoidModel.ArmPose.EMPTY;
        this.model.rightArmPose = HumanoidModel.ArmPose.EMPTY;
        if (entity.isUsingItem() && CombatVisuals.activeItem(entity).canPerformAction(ItemAbilities.SHIELD_BLOCK)) {
            HumanoidArm shieldArm = entity.getUsedItemHand() == InteractionHand.MAIN_HAND
                    ? entity.getMainArm() : entity.getMainArm().getOpposite();
            if (shieldArm == HumanoidArm.LEFT) {
                this.model.leftArmPose = HumanoidModel.ArmPose.BLOCK;
            } else {
                this.model.rightArmPose = HumanoidModel.ArmPose.BLOCK;
            }
        }
        if (!ResidentPortrait.rendering() && entity.isUsingItem()) {
            var use = CombatVisuals.activeItem(entity).getUseAnimation();
            var armPose = switch (use) {
                case BOW -> HumanoidModel.ArmPose.BOW_AND_ARROW;
                case CROSSBOW -> HumanoidModel.ArmPose.CROSSBOW_CHARGE;
                default -> null;
            };
            if (armPose != null) {
                var arm = entity.getUsedItemHand() == InteractionHand.MAIN_HAND
                        ? entity.getMainArm() : entity.getMainArm().getOpposite();
                if (arm == HumanoidArm.LEFT) model.leftArmPose = armPose;
                else model.rightArmPose = armPose;
            }
        } else if (!ResidentPortrait.rendering() && !entity.swinging) {
            var stack = entity.getMainHandItem();
            if (stack.getItem() instanceof net.minecraft.world.item.CrossbowItem && net.minecraft.world.item.CrossbowItem.isCharged(stack)) {
                if (entity.getMainArm() == HumanoidArm.LEFT) model.leftArmPose = HumanoidModel.ArmPose.CROSSBOW_HOLD;
                else model.rightArmPose = HumanoidModel.ArmPose.CROSSBOW_HOLD;
            }
        }
        if (ResidentPortrait.rendering() && entity.hasPose(net.minecraft.world.entity.Pose.SLEEPING)) {
            // LivingEntityRenderer shifts a sleeping entity toward the pillow before setupRotations.
            // Cancel that visual bed offset solely in the small journal's upright camera.
            var bed = entity.getBedOrientation();
            if (bed != null) {
                float offset = entity.getEyeHeight(net.minecraft.world.entity.Pose.STANDING) - .1F;
                poseStack.pushPose();
                try {
                    poseStack.translate(bed.getStepX()*offset, 0D, bed.getStepZ()*offset);
                    super.render(entity, entityYaw, partialTicks, poseStack, buffer, packedLight);
                } finally { poseStack.popPose(); }
                return;
            }
        }
        super.render(entity, entityYaw, partialTicks, poseStack, buffer, packedLight);
    }

    /**
     * 坐姿视觉补偿（#67 实测悬空半格）：骑乘模型的髋部在模型空间里比实体
     * 坐标高约 0.7 格（HumanoidModel 腿根 12px），而座位实体必须放在
     * 座面下、保证物理/寻路不出格（负偏移会把实体压进地板方块，见
     * SeatEntity.yOffset 注释）——多出的那截在这里整体下移补掉。
     * 狗骑兵和马厩骑手也需要各自的背部高度补偿。三处均只调客户端模型；
     * 碰撞、交手距离和骑手坐标保持原版。坐船等其他载具不走这条补偿。
     */
    @Override
    protected void setupRotations(Resident entity, PoseStack poseStack,
            float bob, float yRot, float partialTicks, float scale) {
        if (ResidentPortrait.rendering()) {
            // Same front-facing yaw as a vanilla standing humanoid; no death tilt, bed tilt,
            // seat/horse translation, or swimming rotation leaks into the photograph.
            poseStack.mulPose(com.mojang.math.Axis.YP.rotationDegrees(180F - yRot));
            return;
        }
        super.setupRotations(entity, poseStack, bob, yRot, partialTicks, scale);
        float stroke = entity.getSwimAmount(partialTicks);
        if (!ResidentPortrait.rendering() && stroke > 0F && !entity.isPassenger() && !entity.isSleeping()) {
            float pitch = net.minecraft.util.Mth.clamp(entity.getViewXRot(partialTicks), -35F, 35F);
            poseStack.mulPose(com.mojang.math.Axis.XP.rotationDegrees(stroke * (-90F - (entity.isInWater() ? pitch : 0F))));
            if (entity.isVisuallySwimming()) poseStack.translate(0D, -1D, 0.3D);
        }
        if (entity.getVehicle() instanceof com.bmf.bmfstown.entity.SeatEntity) {
            poseStack.translate(0.0D, -0.7D, 0.0D);
        } else if (entity.getVehicle() instanceof net.minecraft.world.entity.animal.Wolf) {
            poseStack.translate(0.0D, -0.60D, 0.0D);
        } else if (entity.getVehicle() instanceof net.minecraft.world.entity.animal.horse.Horse) {
            poseStack.translate(0.0D, HORSE_RIDER_Y, 0.0D);
        }
    }

    @Override
    public ResourceLocation getTextureLocation(Resident entity) {
        ResourceLocation tex = ClientSkinCatalog.locationOf(entity.getSkinId());
        return tex != null ? tex : FALLBACK_TEXTURE;
    }

    // ==========================================================
    //  注册
    // ==========================================================

    @SubscribeEvent
    public static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(ModEntities.RESIDENT.get(), ResidentRenderer::new);
        // 隐形座位：占位注册（本体零绘制，防座位进视野时客户端缺渲染器崩溃）
        event.registerEntityRenderer(ModEntities.SEAT.get(), SeatRenderer::new);
    }

    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent event) {
        BmfTown.LOGGER.info("[BmfTown] 镇民渲染器已注册（经典+纤细双模型 + 护甲 + 手持 + 头部装饰）");
    }
}
