package com.bmf.bmfstown.client.speech;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.client.TownPhotoScreen;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.network.LocatorPackets;
import com.bmf.bmfstown.network.LocatorPackets.Entry;
import com.bmf.bmfstown.network.LocatorPackets.Page;
import com.bmf.bmfstown.network.ModNetworking;
import com.bmf.bmfstown.network.SpeechPackets.Line;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.*;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import org.lwjgl.glfw.GLFW;

import java.util.UUID;

/** One target per player. Directory permissions are refreshed by the server; speech uses a known local entity. */
@EventBusSubscriber(modid = BmfTown.MOD_ID, value = Dist.CLIENT)
public final class ClientLocator {
    private ClientLocator() {}
    private static KeyMapping key;
    private static UUID selected = LocatorPackets.NONE;
    private static Entry entry;
    private static Page page;
    private static Line localSpeech;
    private static String speechDimension;
    private static long speechUntil;
    private static int tick, deadline, requestedPage;
    private static boolean queryInitial;
    private static Component notice;
    private static int noticeUntil;
    private static final String[] ARROWS = {"↑", "↗", "→", "↘", "↓", "↙", "←", "↖"};

    static Component tr(String key, Object... args) {
        return Component.translatable("gui.bmfstown.locator." + key, args);
    }
    public static Component keyHint() {
        return tr("open", key == null ? Component.literal("J") : key.getTranslatedKeyMessage());
    }
    public static boolean isTracking() { return !selected.equals(LocatorPackets.NONE) || notice != null && tick <= noticeUntil; }
    static Page page() { return page; }
    static UUID selected() { return selected; }
    static boolean supported() {
        var connection = Minecraft.getInstance().getConnection();
        return connection != null && NetworkRegistry.hasChannel(connection, LocatorPackets.Request.TYPE.id());
    }

    public static void open() {
        var mc = Minecraft.getInstance();
        if (mc.player != null && mc.level != null) {
            page = null;
            requestedPage = 0;
            queryInitial = true;
            mc.setScreen(new LocatorScreen(mc.screen));
        }
    }

    static void requestPage(int index) {
        requestedPage = index;
        queryInitial = true;
    }

    public static void receive(Page next) {
        if (!active() || !selected.equals(next.requested()) && !(Minecraft.getInstance().screen instanceof LocatorScreen)) return;
        if (next.index() >= 0 && (next.index() == requestedPage || next.pages() <= requestedPage)) {
            page = next;
            requestedPage = next.index();
        }
        if (selected.equals(next.requested()) && localSpeech == null && !selected.equals(LocatorPackets.NONE)) {
            entry = next.selected().orElse(null);
            if (entry != null) deadline = tick + 35;
            // Never render a stale location upon failed authorization or if the actor has left.
            else unavailable();
        }
    }

    private static boolean active() {
        return !selected.equals(LocatorPackets.NONE) || Minecraft.getInstance().screen instanceof LocatorScreen;
    }

    static void choose(Entry target) {
        selected = target.id();
        entry = target;
        localSpeech = null;
        speechUntil = 0;
        deadline = tick + 35;
        notice = null;
        queryInitial = true;
    }

    static void cancel() {
        entry = null;
        localSpeech = null;
        speechDimension = null;
        speechUntil = 0;
        selected = LocatorPackets.NONE;
        notice = null;
    }

    private static void unavailable() {
        cancel();
        notice = tr("unavailable");
        noticeUntil = tick + 55;
    }

    @SubscribeEvent public static void registerKey(RegisterKeyMappingsEvent e) {
        key = new KeyMapping("key.bmfstown.locator", KeyConflictContext.IN_GAME,
                InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_J, KeyMapping.CATEGORY_MISC);
        e.register(key);
    }

    private static void resetConnection() {
        cancel();
        page = null;
        requestedPage = tick = deadline = noticeUntil = 0;
        queryInitial = false;
    }

    @SubscribeEvent public static void onLogout(ClientPlayerNetworkEvent.LoggingOut e) { resetConnection(); }
    @SubscribeEvent public static void onLogin(ClientPlayerNetworkEvent.LoggingIn e) { resetConnection(); }
    @SubscribeEvent public static void onTick(ClientTickEvent.Post e) {
        tick++;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        if (key != null) while (key.consumeClick()) if (mc.screen == null) open();
        if (localSpeech != null) {
            var speaker = live();
            if (speaker == null) unavailable();
            else if (mc.level.getGameTime() >= speechUntil
                    || mc.player.distanceToSqr(speaker) <= 9.0 && mc.player.hasLineOfSight(speaker)) cancel();
        }
        if (entry != null && tick > deadline) unavailable();
        boolean needsDirectory = mc.screen instanceof LocatorScreen || entry != null;
        if (needsDirectory && supported() && (queryInitial || tick % (entry == null ? 20 : 10) == 0)) {
            ModNetworking.sendToServer(new LocatorPackets.Request(mc.screen instanceof LocatorScreen ? requestedPage : -1, localSpeech == null ? selected : LocatorPackets.NONE));
            queryInitial = false;
        }
    }

    static boolean canTrack(Line line) {
        if (line == null) return false;
        if (isTrackingSpeech(line)) return true;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || line.entityId() < 0) return false;
        var speaker = mc.level.getEntity(line.entityId());
        return matches(speaker,line.speakerUuid()) && !speaker.isInvisibleTo(mc.player);
    }

    public static boolean isTrackingSpeech(Line line) {
        return localSpeech != null && localSpeech.equals(line);
    }

    static void chooseSpeech(Line line) {
        var mc = Minecraft.getInstance();
        if (!canTrack(line)) return;
        if (isTrackingSpeech(line)) {
            cancel();
            return;
        }
        cancel();
        selected = line.speakerUuid();
        localSpeech = line;
        speechDimension = mc.level.dimension().location().toString();
        speechUntil = mc.level.getGameTime() + 600;
    }

    static boolean matches(Entity entity, UUID expected) {
        return entity instanceof Resident && entity.isAlive() && !entity.isRemoved() && entity.getUUID().equals(expected);
    }

    private static Entity live() {
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return null;
        String current = mc.level.dimension().location().toString();
        if (localSpeech != null && !current.equals(speechDimension)) return null;
        if (entry != null && !current.equals(entry.dimension())) return null;
        int id = entry != null ? entry.entity() : localSpeech != null ? localSpeech.entityId() : -1;
        Entity e = mc.level.getEntity(id);
        return matches(e, selected) && !e.isInvisibleTo(mc.player) ? e : null;
    }

    public static Component direction(Vec3 position) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || position == null) return Component.empty();
        var camera = mc.gameRenderer.getMainCamera();
        Vec3 origin = mc.player.getPosition(camera.getPartialTickTime());
        Vec3 delta = position.subtract(origin);
        int arrow = SpeechPresentation.compassSector(delta.x, delta.z, camera.getYRot());
        int elevation = SpeechPresentation.elevation(delta.y);
        Component distance = tr("distance", Math.round(delta.length()));
        if (arrow >= 0) distance = Component.literal(ARROWS[arrow] + "  ").append(distance);
        if (elevation != 0) distance = distance.copy().append("  ").append(tr(elevation > 0 ? "above" : "below", Math.round(Math.abs(delta.y))));
        return distance;
    }

    static Component identity(Entry row) {
        var text = tr(row.role().name().toLowerCase(java.util.Locale.ROOT));
        return row.origin().isBlank() ? text : text.copy().append(" · ").append(Component.literal(row.origin()));
    }

    static String fit(Font font, Component text, int width) {
        String plain = text.getString();
        return font.width(plain) <= width ? plain : font.plainSubstrByWidth(plain, Math.max(0,width-font.width("…"))) + "…";
    }

    @SubscribeEvent public static void render(RenderGuiEvent.Post e) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.screen != null || mc.options.hideGui
                || mc.getDebugOverlay().showDebugScreen() || TownPhotoScreen.active()) return;
        var g = e.getGuiGraphics();
        var font = mc.font;
        int width = Math.min(160, g.guiWidth()/2-14), y = g.guiHeight()/2-34, x = (g.guiWidth()-width)/2;
        if (width < 50 || y < 4) return;
        Component primary, secondary = null;
        var actor = live();
        if (entry != null) {
            primary = Component.literal(entry.name());
            if (!mc.level.dimension().location().toString().equals(entry.dimension())) secondary = tr("other_dimension");
            else {
                var cam = mc.gameRenderer.getMainCamera();
                secondary = direction(actor == null ? Vec3.atBottomCenterOf(entry.position()) : actor.getPosition(cam.getPartialTickTime()));
            }
        } else if (localSpeech != null && actor != null) {
            primary = localSpeech.speakerName();
            secondary = direction(actor.getPosition(mc.gameRenderer.getMainCamera().getPartialTickTime()));
        } else if (notice != null && tick <= noticeUntil) primary = notice;
        else return;
        g.fill(x,y,x+width,y+(secondary==null?16:26),0xb41d1714);
        g.fill(x,y,x+2,y+(secondary==null?16:26),0xffc39b51);
        g.drawString(font,fit(font,primary,width-10),x+5,y+4,0xffffdfa0,false);
        if (secondary != null) g.drawString(font,fit(font,secondary,width-10),x+5,y+15,0xfff5ede3,false);
    }

    /** Depth-tested identification over exactly the selected resident, never a global glow flag. */
    @SubscribeEvent public static void mark(RenderLivingEvent.Post<?,?> e) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.screen != null || mc.options.hideGui || TownPhotoScreen.active()
                || selected.equals(LocatorPackets.NONE)
                || !selected.equals(e.getEntity().getUUID()) || live() != e.getEntity()) return;
        var p = e.getPoseStack();
        p.pushPose();
        p.translate(0,e.getEntity().getBbHeight()+1.15,0);
        p.mulPose(mc.getEntityRenderDispatcher().cameraOrientation());
        p.scale(0.031f,-0.031f,0.031f);
        mc.font.drawInBatch("▼",-4,0,0xffffc56a,true,p.last().pose(),
                e.getMultiBufferSource(),Font.DisplayMode.NORMAL,0,LightTexture.FULL_BRIGHT);
        p.popPose();
    }
}
