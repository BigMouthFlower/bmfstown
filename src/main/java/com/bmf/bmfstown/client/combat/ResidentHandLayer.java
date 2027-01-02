package com.bmf.bmfstown.client.combat;

import com.bmf.bmfstown.client.ClientSkinCatalog;
import com.bmf.bmfstown.client.ResidentModel;
import com.bmf.bmfstown.client.combat.physics.CombatBodies.Segment;
import com.bmf.bmfstown.entity.Resident;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Samples the actual world draw after pose mixing. The vanilla layer still owns the hand draw. */
public final class ResidentHandLayer extends ItemInHandLayer<Resident, ResidentModel> {
    private final Matrix4f inverse=new Matrix4f(),relative=new Matrix4f();
    private final Vector3f tip=new Vector3f();
    private ResourceLocation skin;
    private Resident owner;
    private float partial;
    public ResidentHandLayer(RenderLayerParent<Resident,ResidentModel> parent,ItemInHandRenderer hand){super(parent,hand);}
    public void begin(Resident r,float pt,PoseStack stack,boolean portrait,ResourceLocation skin){
        owner=portrait?null:r;this.skin=skin;partial=pt;
        if(owner!=null)inverse.set(stack.last().pose()).invert();
    }
    public void end(){owner=null;skin=null;}
    @Override public void render(PoseStack ps,MultiBufferSource buffer,int light,Resident r,float swing,float amount,
                                float pt,float age,float yaw,float pitch){
        if(r==owner){
            relative.set(inverse).mul(ps.last().pose());
            CombatSeparation.observe(r,getParentModel(),relative,pt,ClientSkinCatalog.isSlim(r.getSkinId()),skin);
        }
        super.render(ps,buffer,light,r,swing,amount,pt,age,yaw,pitch);
    }
    @Override protected void renderArmWithItem(LivingEntity entity,ItemStack item,ItemDisplayContext context,HumanoidArm side,
                            PoseStack ps,MultiBufferSource buffer,int light){
        boolean left=side==HumanoidArm.LEFT;
        if(owner!=null&&owner==entity&&CombatSeparation.hidden(owner,left?Segment.LEFT_ARM:Segment.RIGHT_ARM))return;
        super.renderArmWithItem(entity,item,context,side,ps,buffer,light);
        if(owner==null||owner!=entity||item.isEmpty())return;
        ps.pushPose();
        try{
            getParentModel().translateToHand(side,ps);
            ps.mulPose(Axis.XP.rotationDegrees(-90));ps.mulPose(Axis.YP.rotationDegrees(180));
            ps.translate((left?-1f:1f)/16f,.125f,-.625f);
            relative.set(inverse).mul(ps.last().pose());
            CombatSeparation.observeHand(owner,side,relative);
            if(side!=owner.getMainArm()||!(item.getItem() instanceof SwordItem
                 ||item.getItem() instanceof net.minecraft.world.item.AxeItem||item.getItem() instanceof net.minecraft.world.item.MaceItem))return;
            var model=Minecraft.getInstance().getItemRenderer().getModel(item,owner.level(),owner,owner.getId()+context.ordinal());
            if(model.isCustomRenderer()||model.isGui3d())return;
            // Default generated tool textures only: a resource pack may define a different silhouette.
            model.getTransforms().getTransform(context).apply(left,ps);
            ps.translate(-.5f,-.5f,-.5f);
            relative.set(inverse).mul(ps.last().pose());
            relative.transformPosition(14.5f/16f,14.5f/16f,.5f,tip);
            CombatSeparation.observeTip(owner,partial,tip);
            if(CombatVisuals.sweeping(owner)&&item.getItem() instanceof SwordItem&&BuiltInRegistries.ITEM.getKey(item.getItem()).getNamespace().equals("minecraft")){
                Vec3 base=entity.getPosition(partial); Vec3 end=base.add(tip.x,tip.y,tip.z);
                relative.transformPosition(3.5f/16f,3.5f/16f,.5f,tip);
                CombatEffects.hand(owner,base.add(tip.x,tip.y,tip.z),end);
            }
        }finally{ps.popPose();}
    }
}