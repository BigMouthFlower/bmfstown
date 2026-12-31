package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.client.TownHandbookClient.TownView;
import com.bmf.bmfstown.client.ui.UiButton;
import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.client.ui.UiTheme;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.client.event.RenderHighlightEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.lwjgl.glfw.GLFW;

import javax.annotation.Nullable;
import java.io.IOException;

/**
 * A real Screen keeps world interactions disabled throughout framing and review. Never replace
 * the camera entity, publish a fake player, or change the user's camera type or HUD settings.
 */
public final class TownPhotoScreen extends Screen implements com.bmf.bmfstown.client.ui.UiNavigation.LocalCloseControl {
    private static final int[] SIDES = {-1, 1};
    private static final String KEY = "bmfstown.camera.";
    private final TownHandbookScreen book;
    private final ClientLevel world;
    private final TownView town;
    private final PhotoFlight flight;
    private final Component[] hints = {line("move"), line("look"), line("shoot")};
    private TownPreviewStore.Draft draft;
    private boolean locked, aiming, shutter, enterHeld, disposed;
    private double pointerX, pointerY;
    private double lastFreeX, lastFreeY;
    private long requestTime;

    static boolean available(TownView town) {
        Minecraft mc = Minecraft.getInstance();
        var server = mc.getSingleplayerServer();
        // Sharing a world does not change who hosts it. Never grant access to a network client.
        return server != null && mc.level != null && mc.player != null
                && mc.player.connection.getConnection().isMemoryConnection()
                && server.isSingleplayerOwner(mc.player.getGameProfile())
                && mc.getCameraEntity() == mc.player && !mc.player.isDeadOrDying() && !mc.player.isSleeping()
                && mc.level.dimension().location().toString().equals(town.dimension());
    }

    static void open(TownHandbookScreen book, TownView town) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen == book && available(town)) mc.setScreen(new TownPhotoScreen(mc, book, town));
    }

    private TownPhotoScreen(Minecraft mc, TownHandbookScreen book, TownView town) {
        super(line("title"));
        this.book = book;
        this.town = town;
        world = mc.level;
        Vec3 origin = mc.player.getEyePosition();
        flight = new PhotoFlight(origin.x, origin.y, origin.z, mc.player.getYRot(), mc.player.getXRot(),
                System.nanoTime(), (x, y, z) -> {
                    BlockPos pos = BlockPos.containing(x, y, z);
                    return !world.isOutsideBuildHeight(pos) && world.getWorldBorder().isWithinBounds(pos)
                            && world.getChunkSource().hasChunk(pos.getX() >> 4, pos.getZ() >> 4);
                });
    }

    private static Component line(String key) { return Component.translatable(KEY + key); }

    private boolean valid() {
        return !disposed && minecraft.level == world && available(town)
                && TownHandbookClient.towns().stream().anyMatch(t -> t.id().equals(town.id()));
    }

    public static boolean active() {
        return Minecraft.getInstance().screen instanceof TownPhotoScreen screen && !screen.disposed;
    }

    public record View(Vec3 origin, float yaw, float pitch) {}

    /** Only called from Camera.setup, never from the simulation or a networking callback. */
    @Nullable public static View frame(Camera camera) {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.screen instanceof TownPhotoScreen screen) || camera != mc.gameRenderer.getMainCamera()
                || screen.disposed || screen.draft != null || screen.world != mc.level) return null;
        PhotoFlight f = screen.flight;
        if (!mc.isWindowActive() || mc.getOverlay() != null) {
            screen.releasePointer();
        } else if (!screen.shutter) {
            screen.lockPointer();
            f.advance(System.nanoTime());
        }
        return new View(new Vec3(f.x(), f.y(), f.z()), f.yaw(), f.pitch());
    }

    // MouseHandler.grabMouse() closes the current screen and rotates the player. Only constrain
    // this screen's cursor instead, and release it before showing buttons or leaving this screen.
    private void lockPointer() {
        if (locked) return;
        var window = minecraft.getWindow();
        lastFreeX = minecraft.mouseHandler.xpos();
        lastFreeY = minecraft.mouseHandler.ypos();
        locked = true;
        aiming = false;
        InputConstants.grabOrReleaseMouse(window.getWindow(), InputConstants.CURSOR_DISABLED,
                window.getScreenWidth() / 2.0, window.getScreenHeight() / 2.0);
    }

    private void releasePointer() {
        flight.stop(System.nanoTime());
        if (!locked) return;
        locked = false;
        if (!minecraft.isWindowActive()) enterHeld = false;
        var window = minecraft.getWindow();
        GLFW.glfwSetInputMode(window.getWindow(), GLFW.GLFW_CURSOR, InputConstants.CURSOR_NORMAL);
        if (minecraft.isWindowActive()) {
            com.bmf.bmfstown.client.ui.CursorHandoff.position(minecraft,
                    Math.clamp(lastFreeX, 0, Math.max(0, window.getScreenWidth() - 1)),
                    Math.clamp(lastFreeY, 0, Math.max(0, window.getScreenHeight() - 1)));
        }
        minecraft.mouseHandler.cursorEntered();
    }

    @Override public void mouseMoved(double x, double y) {
        if (!locked || shutter) return;
        var window = minecraft.getWindow();
        double px = x * window.getScreenWidth() / width;
        double py = y * window.getScreenHeight() / height;
        if (aiming) {
            double multiplier = minecraft.options.sensitivity().get() * .6 + .2;
            double scale = multiplier * multiplier * multiplier * 1.2 * (flight.fine() ? .2 : 1);
            flight.advance(System.nanoTime());
            flight.turn((px - pointerX) * scale, (py - pointerY) * scale
                    * (minecraft.options.invertYMouse().get() ? -1 : 1));
        }
        pointerX = px;
        pointerY = py;
        aiming = true;
    }

    private static int action(int key) {
        return switch (key) {
            case GLFW.GLFW_KEY_W -> PhotoFlight.FORWARD;
            case GLFW.GLFW_KEY_S -> PhotoFlight.BACK;
            case GLFW.GLFW_KEY_A -> PhotoFlight.LEFT;
            case GLFW.GLFW_KEY_D -> PhotoFlight.RIGHT;
            case GLFW.GLFW_KEY_SPACE -> PhotoFlight.UP;
            case GLFW.GLFW_KEY_LEFT_SHIFT, GLFW.GLFW_KEY_RIGHT_SHIFT -> PhotoFlight.DOWN;
            case GLFW.GLFW_KEY_LEFT_CONTROL, GLFW.GLFW_KEY_RIGHT_CONTROL -> PhotoFlight.FAST;
            case GLFW.GLFW_KEY_LEFT_ALT, GLFW.GLFW_KEY_RIGHT_ALT -> PhotoFlight.FINE;
            case GLFW.GLFW_KEY_LEFT -> PhotoFlight.LOOK_LEFT;
            case GLFW.GLFW_KEY_RIGHT -> PhotoFlight.LOOK_RIGHT;
            case GLFW.GLFW_KEY_UP -> PhotoFlight.LOOK_UP;
            case GLFW.GLFW_KEY_DOWN -> PhotoFlight.LOOK_DOWN;
            default -> 0;
        };
    }

    @Override public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            onClose();
        } else if (UiNavigation.inventoryKey(minecraft, key, scan)) {
            onClose();
        } else if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
            if (!enterHeld) {
                enterHeld = true;
                if (draft == null) shoot();
                else if (getFocused() != null) super.keyPressed(key, scan, modifiers);
                else confirm();
            }
        } else if (draft != null) {
            if (key == GLFW.GLFW_KEY_R) retake();
            else return super.keyPressed(key, scan, modifiers);
        } else if (!shutter && minecraft.isWindowActive()) {
            flight.change(action(key), true, System.nanoTime());
        }
        return true;
    }

    @Override public boolean keyReleased(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) enterHeld = false;
        flight.change(action(key), false, System.nanoTime());
        return true;
    }

    @Override public boolean mouseClicked(double x, double y, int button) {
        if (UiNavigation.inventoryMouse(minecraft, button)) {
            onClose();
            return true;
        }
        if (draft != null) return super.mouseClicked(x, y, button);
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) shoot();
        return true;
    }

    private void shoot() {
        if (shutter || !valid() || !minecraft.isWindowActive()) return;
        requestTime = System.nanoTime();
        flight.advance(requestTime);
        flight.stop(requestTime);
        shutter = true;
    }

    private void expose() {
        if (!shutter || !valid() || !minecraft.isWindowActive() || minecraft.getOverlay() != null) return;
        shutter = false;
        releasePointer();
        try {
            draft = TownPreviewStore.photograph(minecraft);
            rebuildWidgets();
        } catch (RuntimeException error) {
            fail("camera_error", error);
        }
    }

    private void retake() {
        draft.close();
        draft = null;
        rebuildWidgets();
    }

    private void confirm() {
        if (draft == null || !valid()) return;
        try {
            draft.save(town.id());
        } catch (IOException | RuntimeException error) {
            fail("failed", error);
            return;
        }
        onClose();
    }

    private void fail(String reason, Exception error) {
        BmfTown.LOGGER.warn("Town cover failed: {}", town.id(), error);
        if (!disposed && minecraft.screen == this) {
            minecraft.setScreen(new net.minecraft.client.gui.screens.AlertScreen(
                    () -> minecraft.setScreen(book), title, line(reason)));
        }
    }

    // Keep the integrated server running for both framing and preview. The screen still owns input.
    @Override public boolean isPauseScreen() { return false; }

    @Override public void tick() {
        if (!valid()) {
            if (minecraft.level != world || minecraft.player == null) dispose();
            else onClose();
        } else if (shutter && System.nanoTime() - requestTime > 3_000_000_000L) {
            fail("camera_error", new IOException("No world frame received"));
        }
    }

    @Override public void onClose() {
        if (disposed || minecraft.screen != this) return;
        minecraft.setScreen(book);
    }

    private void dispose() {
        if (disposed) return;
        disposed = true;
        shutter = false;
        releasePointer();
        if (draft != null) {
            draft.close();
            draft = null;
        }
    }

    @Override public void removed() {
        dispose();
        super.removed();
    }

    @Override protected void init() {
        aiming = false;
        if (draft == null) return;
        int w = Math.min(92, (width - 28) / 3);
        int first = (width - 3 * w - 8) / 2;
        addRenderableWidget(Button.builder(line("save"), button -> confirm()).bounds(first, height - 29, w, 20).build(UiButton.painter(UiTheme.PAPER)));
        addRenderableWidget(Button.builder(line("retake"), button -> retake()).bounds(first + w + 4, height - 29, w, 20).build(UiButton.painter(UiTheme.PAPER)));
        addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL, button -> onClose()).bounds(first + 2 * w + 8, height - 29, w, 20).build(UiButton.painter(UiTheme.PAPER)));
    }

    @Override public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        if (draft != null) g.fill(0, 0, width, height, 0xe014100d);
    }

    @Override public void render(GuiGraphics g, int mx, int my, float partialTick) {
        super.render(g, mx, my, partialTick);
        if (disposed) return;
        if (draft != null) {
            var photo = draft.preview();
            double scale = Math.min((width - 24.0) / photo.width(), (height - 62.0) / photo.height());
            int w = Math.max(1, (int) (photo.width() * scale));
            int h = Math.max(1, (int) (photo.height() * scale));
            int x = (width - w) / 2, y = 23 + (height - 62 - h) / 2;
            g.fill(x - 3, y - 3, x + w + 3, y + h + 3, 0xffead7af);
            g.renderOutline(x - 3, y - 3, w + 6, h + 6, 0xff92714b);
            g.blit(photo.texture(), x, y, w, h, 0f, 0f, photo.width(), photo.height(), photo.width(), photo.height());
            g.drawCenteredString(font, line("preview"), width / 2, 7, 0xfff8e9c3);
            return;
        }
        // Camera guides are rendered only after the world was sampled, never into the image.
        int cx = width / 2, cy = height / 2;
        for (int xs : SIDES) for (int ys : SIDES) {
            int x = cx + xs * 10, y = cy + ys * 7;
            g.hLine(Math.min(x, x - xs * 5), Math.max(x, x - xs * 5), y, 0xdfffffff);
            g.vLine(x, Math.min(y, y - ys * 5), Math.max(y, y - ys * 5), 0xdfffffff);
        }
        int longest = Math.max(font.width(hints[0]), Math.max(font.width(hints[1]), font.width(hints[2])));
        int half = Math.min(width / 2 - 2, longest / 2 + 8);
        int top = height - 46;
        g.fill(cx - half, top, cx + half, height - 5, 0x990c0b0a);
        for (int i = 0; i < hints.length; i++) {
            float ratio = Math.min(1f, (width - 12f) / Math.max(1, font.width(hints[i])));
            g.pose().pushPose();
            g.pose().translate(cx, top + 4 + i * 12, 0);
            g.pose().scale(ratio, ratio, 1);
            g.drawCenteredString(font, hints[i], 0, 0, i == 2 ? 0xffffdc86 : 0xffeeeeee);
            g.pose().popPose();
        }
    }

    @EventBusSubscriber(modid = BmfTown.MOD_ID, value = Dist.CLIENT)
    public static final class Hooks {
        private Hooks() {}
        @SubscribeEvent public static void endWorld(RenderLevelStageEvent event) {
            if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_LEVEL
                    && Minecraft.getInstance().screen instanceof TownPhotoScreen screen) screen.expose();
        }
        @SubscribeEvent public static void hud(RenderGuiEvent.Pre event) { if (active()) event.setCanceled(true); }
        @SubscribeEvent public static void hand(RenderHandEvent event) { if (active()) event.setCanceled(true); }
        @SubscribeEvent public static void outline(RenderHighlightEvent.Block event) { if (active()) event.setCanceled(true); }
        @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
            if (Minecraft.getInstance().screen instanceof TownPhotoScreen screen) screen.dispose();
        }
    }
}
