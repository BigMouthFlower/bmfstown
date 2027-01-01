package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.client.TownHandbookClient.TownView;
import com.bmf.bmfstown.client.ui.JournalArt;
import com.bmf.bmfstown.client.ui.Art10;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import com.mojang.blaze3d.platform.GlStateManager;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import com.bmf.bmfstown.client.ui.UiNavigation;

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
    private ResourceLocation live;
    private int frameWidth, frameHeight;
    private long exposed;
    private boolean clickPlayed;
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
        clickPlayed = false;
        minecraft.player.playSound(SoundEvents.TRIPWIRE_CLICK_ON, .55f, 1.5f);
    }

    private void expose() {
        if (draft != null || !valid() || !minecraft.isWindowActive() || minecraft.getOverlay() != null) return;
        if (!shutter || System.nanoTime() - requestTime < 140_000_000L) {
            try { copyFinder(); }
            catch (RuntimeException failure) { fail("camera_error", failure); }
            return;
        }
        shutter = false;
        releasePointer();
        try {
            draft = TownPreviewStore.photograph(minecraft);
            exposed = System.nanoTime();
            releaseFinder();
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
        if (draft != null && !clickPlayed && System.nanoTime()-exposed >= 100_000_000L && minecraft.player != null) {
            clickPlayed = true;
            minecraft.player.playSound(SoundEvents.TRIPWIRE_CLICK_OFF, .45f, 1.45f);
        }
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
        releaseFinder();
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

    /** A separate GPU texture avoids reading the target while drawing back into it.
     * Only an actual shutter request calls the existing cover encoder. */
    private void copyFinder() {
        var target = minecraft.getMainRenderTarget();
        int w = target.viewWidth, h = target.viewHeight;
        if (w <= 0 || h <= 0) return;
        boolean allocate = live == null || frameWidth != w || frameHeight != h;
        if (allocate) {
            releaseFinder();
            frameWidth = w;
            frameHeight = h;
            live = ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID,"camera/finder");
            minecraft.getTextureManager().register(live,new DynamicTexture(w,h,false));
        }
        int old = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        try {
            GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, target.frameBufferId);
            GlStateManager._bindTexture(minecraft.getTextureManager().getTexture(live).getId());
            // The world target uses alpha zero for parts of the sky. The finder, like the
            // saved photograph, is opaque RGB; alpha must not cut holes in the sky.
            if (allocate) GL11.glCopyTexImage2D(GL11.GL_TEXTURE_2D,0,GL11.GL_RGB8,0,0,w,h,0);
            else GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D,0,0,0,0,0,w,h);
        } finally {
            GlStateManager._bindTexture(old);
            GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
        }
    }

    private void releaseFinder() {
        if (live != null) {
            minecraft.getTextureManager().release(live);
            live = null;
        }
    }

    private record Frame(int x,int y,int w,int h) {}
    private Frame aperture(int sw,int sh,boolean print) {
        double ratio = (double)Math.max(1,sw)/Math.max(1,sh);
        int w = Math.clamp((int)Math.round(216 * ratio), 272, 384);
        int h = Math.clamp((int)Math.round(384 / ratio), 148, 216);
        return new Frame((width-w)/2,(height-h-80)/2+(print?23:28),w,h);
    }
    /** Remove only straight spans on either side of the brass hardware. */
    private void frame(GuiGraphics g, Frame frame, boolean print) {
        int cutX = 384-frame.w, cutY = 216-frame.h;
        int[] xs={0,112,112+cutX/2,298,298+cutX-cutX/2,480};
        int[] ys={0,81,81+cutY/2,168,168+cutY-cutY/2,296};
        int y=frame.y-(print?23:40);
        for (int j=0;j<6;j+=2) {
            int x=frame.x-48;
            int h=ys[j+1]-ys[j];
            for (int i=0;i<6;i+=2) {
                int w=xs[i+1]-xs[i];
                Art10.slice(g,print?"plates/print":"plates/camera",x,y,xs[i],ys[j],w,h,480,296);
                x+=w;
            }
            y+=h;
        }
    }
    private void shutter(GuiGraphics g,Frame a,double fraction) {
        int extent=(int)Math.round(Math.clamp(fraction,0,1)*(a.h+1)/2.);
        for (int d=0;d<extent;d+=18) {
            int strip=Math.min(18,extent-d);
            Art10.slice(g,"sprites/blind",a.x,a.y+d,0,0,a.w,strip,384,18);
            Art10.slice(g,"sprites/blind",a.x,a.y+a.h-d-strip,0,18-strip,a.w,strip,384,18);
        }
    }
    @Override protected void init() {
        aiming=false;
        if (draft==null) return;
        var photo=draft.preview();
        Frame a=aperture(photo.width(),photo.height(),true);
        int w=Math.min(72,(a.w-64)/3), end=a.x+a.w, top=a.y+a.h+10;
        addRenderableWidget(Button.builder(line("retake"),b->retake()).bounds(end-3*w-8,top,w,18).build(JournalArt.painter("plain")));
        addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL,b->onClose()).bounds(end-2*w-4,top,w,18).build(JournalArt.painter("plain")));
        addRenderableWidget(Button.builder(line("save"),b->confirm()).bounds(end-w,top,w,18).build(JournalArt.painter("main")));
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float partialTick) {}

    @Override public void render(GuiGraphics g,int mx,int my,float partialTick) {
        if (disposed) return;
        boolean print=draft!=null;
        var photo=print?draft.preview():null;
        int sw=print?photo.width():frameWidth, sh=print?photo.height():frameHeight;
        if (sw<=0 || sh<=0) return;
        Frame a=aperture(sw,sh,print);
        g.fill(0,0,width,height,0xcd100e0c);
        g.fill(a.x,a.y,a.x+a.w,a.y+a.h,0xff160f0b);
        double zoom=Math.min((double)a.w/sw,(double)a.h/sh);
        int w=Math.max(1,(int)Math.round(sw*zoom)), h=Math.max(1,(int)Math.round(sh*zoom));
        int x=a.x+(a.w-w)/2,y=a.y+(a.h-h)/2;
        if(print) {
            g.blit(photo.texture(),x,y,w,h,0f,0f,sw,sh,sw,sh);
            double seconds=(System.nanoTime()-exposed)*1e-9;
            int wash=(int)(210*Math.clamp(1-seconds/1.4,0,1));
            if(wash>0) g.fill(x,y,x+w,y+h,(wash<<24)|0xfff6d9);
            shutter(g,a,1-seconds/.19);
            frame(g,a,true);
            int labelW=a.w-3*Math.min(72,(a.w-64)/3)-12;
            g.drawString(font,font.plainSubstrByWidth(town.name(),labelW),a.x,a.y+a.h+15,0xff534438,false);
            super.render(g,mx,my,partialTick);
        } else {
            if(live!=null) {
                g.blit(live,x,y,w,h,0f,(float)sh,sw,-sh,sw,sh);
            }
            for(int i=0;i<12;i++){
                int tint=((12-i)*5<<24)|0x251c13;
                g.renderOutline(x+i,y+i,w-i*2,h-i*2,tint);
            }
            g.blit(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID,"textures/gui/art10/sprites/finder_guides.png"),
                    x,y,w,h,0f,0f,384,216,384,216);
            if(shutter) shutter(g,a,(System.nanoTime()-requestTime)/140_000_000.);
            frame(g,a,false);
            String label=font.plainSubstrByWidth(title.getString(),84);
            g.drawString(font,label,width/2-font.width(label)/2,a.y-29,0xff4a311e,false);
            int lower=a.y+a.h;
            caption(g,hints[2],lower+10,a.w-10,0xffffdc86);
            // Keep the full movement instructions outside the photographic area and metalwork.
            caption(g,hints[0],lower+41,width-12,0xffeeeeee);
            caption(g,hints[1],lower+52,width-12,0xffeeeeee);
        }
    }

    private void caption(GuiGraphics g,Component line,int y,int space,int color) {
        float factor=Math.min(1f,space/(float)Math.max(1,font.width(line)));
        g.pose().pushPose();
        g.pose().translate(width/2f,y,0);
        g.pose().scale(factor,factor,1);
        g.drawCenteredString(font,line,0,0,color);
        g.pose().popPose();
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
