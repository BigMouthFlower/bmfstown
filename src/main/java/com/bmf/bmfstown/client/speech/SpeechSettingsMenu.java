package com.bmf.bmfstown.client.speech;

import com.bmf.bmfstown.BmfTown;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

/** Both menu entries point to the same client-only screen. */
@EventBusSubscriber(modid = BmfTown.MOD_ID, value = Dist.CLIENT)
public final class SpeechSettingsMenu {
    private SpeechSettingsMenu() {}

    @SubscribeEvent
    public static void setup(FMLClientSetupEvent event) {
        SpeechSettings.load();
        ModList.get().getModContainerById(BmfTown.MOD_ID).orElseThrow()
                .registerExtensionPoint(IConfigScreenFactory.class,
                        (container, parent) -> new SpeechSettingsScreen(parent));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void pauseMenu(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof PauseScreen pause) || !pause.showsPauseMenu()) return;
        var client = Minecraft.getInstance();
        var label = Component.translatable("gui.bmfstown.speech_settings.entry");
        int width = Math.max(98, client.font.width(label) + 16);
        if (pause.width < width + 8) return;
        // Prefer the bottom right, then either free margin. Never displace vanilla or other mods.
        for (int y = pause.height - 24; y >= 4; y -= 24) {
            for (int x : new int[] {pause.width - width - 4, 4}) {
                if (occupied(event, x, y, width)) continue;
                event.addListener(Button.builder(label, button -> client.setScreen(new SpeechSettingsScreen(pause)))
                        .bounds(x, y, width, 20).build());
                return;
            }
        }
        // A very crowded menu can still open the screen through NeoForge's Mods list.
    }

    private static boolean occupied(ScreenEvent.Init.Post event, int x, int y, int width) {
        for (var child : event.getListenersList()) {
            if (child instanceof AbstractWidget w && w.visible
                    && x < w.getRight() + 2 && x + width + 2 > w.getX()
                    && y < w.getBottom() + 2 && y + 22 > w.getY()) return true;
        }
        return false;
    }
}
