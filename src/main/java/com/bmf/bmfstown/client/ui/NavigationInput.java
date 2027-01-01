package com.bmf.bmfstown.client.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.AbstractWidget;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.lwjgl.glfw.GLFW;

/** Only our own screens opt into Back semantics. Do not change Minecraft's inventory binding. */
@EventBusSubscriber(modid = "bmfstown", value = Dist.CLIENT)
public final class NavigationInput {
    private static int heldKey = Integer.MIN_VALUE;
    private static int heldScan;
    private NavigationInput() {}

    private static boolean ours(Screen s) {
        return s != null && (s.getClass().getPackageName().equals("com.bmf.bmfstown.client")
                || s.getClass().getPackageName().startsWith("com.bmf.bmfstown.client."));
    }

    @SubscribeEvent
    public static void press(ScreenEvent.KeyPressed.Pre event) {
        Screen s = event.getScreen();
        if (!ours(s)) return;
        int key = event.getKeyCode(), scan = event.getScanCode();
        Minecraft mc = Minecraft.getInstance();
        var edit = s instanceof UiNavigation.PaperNavigation ? UiNavigation.focusedEditor(s) : null;
        if (edit != null && key != GLFW.GLFW_KEY_ESCAPE) {
            if (mc.options.keyInventory.matches(key, scan)) {
                // A focused editor owns the key; character input still arrives via CharTyped.
                // Do not fall through to AbstractContainerScreen's inventory-close shortcut.
                event.setCanceled(true);
                edit.keyPressed(key, scan, event.getModifiers());
            }
            return;
        }
        if (key != GLFW.GLFW_KEY_ESCAPE && !UiNavigation.inventoryKey(mc, key, scan)) return;
        event.setCanceled(true);
        if (heldKey == key && heldScan == scan) return;
        heldKey = key;
        heldScan = scan;
        if (edit != null) {
            edit.setFocused(false);
            s.setFocused(null);
            return;
        }
        s.onClose();
    }

    @SubscribeEvent
    public static void released(ScreenEvent.KeyReleased.Pre e) { release(e.getKeyCode(), e.getScanCode()); }

    @SubscribeEvent
    public static void releaseOutsideGui(InputEvent.Key e) {
        if (e.getAction() == GLFW.GLFW_RELEASE) release(e.getKey(), e.getScanCode());
    }

    private static void release(int key, int scan) {
        if (key == heldKey && scan == heldScan) heldKey = Integer.MIN_VALUE;
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (!mc.isWindowActive() || (heldKey >= GLFW.GLFW_KEY_SPACE && heldKey <= GLFW.GLFW_KEY_LAST
                && GLFW.glfwGetKey(mc.getWindow().getWindow(), heldKey) == GLFW.GLFW_RELEASE)) {
            heldKey = Integer.MIN_VALUE;
        }
    }

    // A shared full-exit glyph for screens without a native one. The screen corner is
    // outside most centered paper panels; if a button/edit field is there, move below it.
    private static int closeY(Screen screen) {
        int x = screen.width - 18;
        for (int y = 2; y + 14 <= screen.height; y += 15) {
            boolean free = true;
            for (var child : screen.children()) if (child instanceof AbstractWidget w && w.visible
                    && w.getX() < x + 15 && w.getX() + w.getWidth() > x
                    && w.getY() < y + 14 && w.getY() + w.getHeight() > y) { free = false; break; }
            if (free) return y;
        }
        return -1;
    }

    private static boolean genericClose(Screen s) {
        return ours(s) && !(s instanceof UiNavigation.LocalCloseControl)
                && !(s instanceof UiNavigation.Confirmation) && Minecraft.getInstance().level != null;
    }

    @SubscribeEvent
    public static void draw(ScreenEvent.Render.Post event) {
        Screen s = event.getScreen();
        if (!genericClose(s)) return;
        int x = s.width - 18, y = closeY(s);
        if (y < 0) return;
        var g = event.getGuiGraphics();
        boolean over = event.getMouseX() >= x && event.getMouseX() < x + 15
                && event.getMouseY() >= y && event.getMouseY() < y + 14;
        g.pose().pushPose(); g.pose().translate(0, 0, 400);
        g.fill(x,y,x+15,y+14,0xff493c32);
        g.fill(x+1,y+1,x+14,y+13,over ? 0xffc9ac89 : 0xffe1d0ae);
        g.drawString(Minecraft.getInstance().font, "×", x + 5, y + 3, 0xff48382c, false);
        g.pose().popPose();
    }

    @SubscribeEvent
    public static void mouse(ScreenEvent.MouseButtonPressed.Pre event) {
        Screen s = event.getScreen();
        var edit = s instanceof UiNavigation.PaperNavigation ? UiNavigation.focusedEditor(s) : null;
        if (edit != null) {
            if (UiNavigation.inventoryMouse(Minecraft.getInstance(), event.getButton())) {
                event.setCanceled(true);
                edit.setFocused(false);
                s.setFocused(null);
                return;
            }
            if (event.getButton() == GLFW.GLFW_MOUSE_BUTTON_LEFT
                    && !edit.isMouseOver(event.getMouseX(), event.getMouseY())) {
                edit.setFocused(false);
                s.setFocused(null);
            }
        }
        if (event.getButton() == GLFW.GLFW_MOUSE_BUTTON_LEFT && genericClose(s)) {
            int x = s.width - 18, y = closeY(s);
            if (y >= 0 && event.getMouseX() >= x && event.getMouseX() < x + 15
                    && event.getMouseY() >= y && event.getMouseY() < y + 14) {
                event.setCanceled(true);
                UiSounds.click();
                UiNavigation.closeAll(s);
                return;
            }
        }
        if (ours(event.getScreen()) && UiNavigation.inventoryMouse(Minecraft.getInstance(), event.getButton())) {
            event.setCanceled(true);
            event.getScreen().onClose();
        }
    }
}
