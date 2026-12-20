package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.Resident;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.level.block.LayeredCauldronBlock;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLivingEvent;

/** Renders a bare, non-interactive workpiece resting on the occupied station. */
@EventBusSubscriber(modid = BmfTown.MOD_ID, value = Dist.CLIENT)
public final class SmithWorkpieceClient {
    private SmithWorkpieceClient() {}
    @SubscribeEvent public static void render(RenderLivingEvent.Post<?, ?> event) {
        if (!(event.getEntity() instanceof Resident r) || ResidentPortrait.rendering() || !r.isAlive()) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.level != r.level() || mc.player == null || r.isInvisibleTo(mc.player)) return;
        var piece = r.smithPiece();
        if (piece.isEmpty()) return;
        var pos = r.smithPiecePosition();
        if (!mc.level.hasChunkAt(pos)) return;
        var state = mc.level.getBlockState(pos);
        if (state.isAir()) return;
        double surface = 1;
        if (state.hasProperty(LayeredCauldronBlock.LEVEL)) surface = (6 + 3 * state.getValue(LayeredCauldronBlock.LEVEL)) / 16.0;
        var base = r.getPosition(event.getPartialTick());
        var pose = event.getPoseStack();
        pose.pushPose();
        try {
            pose.translate(pos.getX() + .5 - base.x, pos.getY() + surface + .015 - base.y, pos.getZ() + .5 - base.z);
            pose.mulPose(Axis.XP.rotationDegrees(90));
            pose.scale(.45F, .45F, .45F);
            mc.getItemRenderer().renderStatic(piece, ItemDisplayContext.NONE,
                LevelRenderer.getLightColor(mc.level, pos.above()), OverlayTexture.NO_OVERLAY,
                pose, event.getMultiBufferSource(), mc.level, r.getId());
        } finally { pose.popPose(); }
    }
}
