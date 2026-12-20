package com.bmf.bmfstown.mixin;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.smith.SmithEquipmentEvents;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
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
        double armor = player.getAttributeValue(Attributes.ARMOR);
        int start = Math.clamp((int) Math.floor((armor * 2) - quarters + 0.00001), 0, 40 - quarters);
        int glyphY = y - (rows - 1) * height - 10;
        int end = start + quarters;
        RenderSystem.enableBlend();
        try {
            for (int glyph = start / 4; glyph <= (end - 1) / 4; glyph++) {
                int left = Math.max(0, start - glyph * 4) * 2;
                // Adjacent HUD glyphs overlap by one pixel; only the last glyph owns its ninth column.
                int right = Math.min(4, end - glyph * 4) * 2;
                if (glyph == 9 && right == 8) right = 9;
                graphics.blit(BMF_CHAIN, x + glyph * 8 + left, glyphY,
                        (float) left, 0.0f, right - left, 9, 9, 9);
            }
        } finally {
            RenderSystem.disableBlend();
        }
    }
}
