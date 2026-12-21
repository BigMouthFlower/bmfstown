package com.bmf.bmfstown.mixin;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.smith.SmithEquipmentEvents;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Gui.class)
abstract class ChainArmorHudMixin {
    private static final ResourceLocation BMF_CHAIN = ResourceLocation.fromNamespaceAndPath(
            BmfTown.MOD_ID, "textures/gui/chain_armor_hud.png");

    @Inject(method = "renderArmor", at = @At("TAIL"))
    private static void bmf$drawChain(GuiGraphics graphics, Player player, int y, int rows,
                                      int height, int x, CallbackInfo ci) {
        int quarters = 0;
        for (var slot : new EquipmentSlot[] {EquipmentSlot.HEAD, EquipmentSlot.CHEST,
                EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            quarters += (int) Math.round(2 * SmithEquipmentEvents.chainArmor(player.getItemBySlot(slot), slot));
        }
        if (quarters == 0 || player.getArmorValue() <= 0) return;
        int glyphY = y - (rows - 1) * height - 10;
        // The atlas stacks 9x9 interiors at 1x through 6x, with a transparent vanilla outline.
        int scale = Math.clamp((int) Minecraft.getInstance().getWindow().getGuiScale(), 1, 6);
        int v = 9 * scale * (scale - 1) / 2;
        RenderSystem.enableBlend();
        try {
            for (int glyph = 0; quarters > 0 && glyph < 10; glyph++, quarters -= 4) {
                // Clip from the left shoulder. The first and last columns belong to the outline.
                int width = 1 + Math.round(7 * Math.min(quarters, 4) / 4f);
                graphics.blit(BMF_CHAIN, x + glyph * 8, glyphY, width, 9,
                        0f, (float) v, width * scale, 9 * scale, 54, 189);
            }
        } finally {
            RenderSystem.disableBlend();
        }
    }
}
