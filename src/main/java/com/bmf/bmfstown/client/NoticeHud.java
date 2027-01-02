package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.client.notice.ClientNotices;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import org.lwjgl.glfw.GLFW;

/** 通知入口快捷键（默认未绑定）与未读小信封 HUD。HUD 不接收鼠标、不展开正文。 */
@EventBusSubscriber(modid = BmfTown.MOD_ID, value = Dist.CLIENT)
public final class NoticeHud {
    private NoticeHud() {}

    private static final ResourceLocation MAIL = ResourceLocation.fromNamespaceAndPath(
            BmfTown.MOD_ID, "textures/gui/notice/mail.png");
    private static final KeyMapping OPEN = new KeyMapping("key.bmfstown.notices",
            KeyConflictContext.IN_GAME, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN,
            KeyMapping.CATEGORY_MISC);

    @SubscribeEvent
    public static void registerKeys(RegisterKeyMappingsEvent event) {
        event.register(OPEN);
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        while (OPEN.consumeClick()) {
            if (mc.screen == null && mc.player != null && mc.level != null) {
                mc.setScreen(new NoticeScreen(null));
            }
        }
    }

    @SubscribeEvent
    public static void render(RenderGuiEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.screen != null || mc.options.hideGui
                || mc.getDebugOverlay().showDebugScreen()) return;
        int unread = ClientNotices.unreadTotal();
        if (unread <= 0) return;
        var g = event.getGuiGraphics();
        String count = String.valueOf(unread);
        int width = 16 + 3 + mc.font.width(count);
        var box = TownHudLayout.place(g.guiWidth(), g.guiHeight() - 4, width, 16, false, 4);
        if (box == null) return;
        int x = box.x(), y = box.y();
        g.fill(x, y, x + width, y + 16, 0xA61D1714);
        g.fill(x, y, x + 1, y + 16, 0xFFC39B51);
        g.blit(MAIL, x + 1, y, 0, 0, 16, 16, 16, 16);
        g.drawString(mc.font, count, x + 18, y + 4, 0xFFFFE0A0, false);
    }
}
