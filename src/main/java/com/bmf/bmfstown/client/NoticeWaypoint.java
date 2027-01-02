package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.client.speech.ClientLocator;
import com.bmf.bmfstown.notice.NoticePackets;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import javax.annotation.Nullable;
import java.util.UUID;

/** 通知链接触发的一次性世界定位指引。位置由服务端按权限重发，客户端不缓存隐藏坐标。 */
@EventBusSubscriber(modid = BmfTown.MOD_ID, value = Dist.CLIENT)
public final class NoticeWaypoint {
    private NoticeWaypoint() {}

    private static long noticeId = -1;
    private static int argIndex = -1;
    private static UUID token;
    private static NoticePackets.Waypoint waypoint;
    private static Screen back;
    private static boolean restoreOnEnd;
    private static Object world;
    private static int age;
    private static int ack = -100;

    public static boolean active() {
        return waypoint != null;
    }

    public static void start(NoticePackets.Waypoint wp, long notice, int arg, @Nullable Screen returnTo,
                             boolean restore) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || wp == null) return;
        world = mc.level;
        waypoint = wp;
        token = wp.token();
        noticeId = notice;
        argIndex = arg;
        back = returnTo;
        restoreOnEnd = restore;
        age = 0;
        ack = 0;
        mc.setScreen(null);
    }

    public static void clear() {
        waypoint = null;
        token = null;
        world = null;
        back = null;
        noticeId = -1;
        argIndex = -1;
        restoreOnEnd = false;
    }

    private static void finish(boolean reopen) {
        Screen target = back;
        boolean restore = restoreOnEnd;
        clear();
        if (reopen || restore) {
            Minecraft.getInstance().setScreen(new NoticeScreen(target));
        }
    }

    public static void receive(NoticePackets.WaypointResultPayload p) {
        if (waypoint == null || token == null || !token.equals(p.token())) return;
        if (!p.valid() || p.waypoint() == null) {
            var mc = Minecraft.getInstance();
            if (mc.player != null && mc.gui != null) {
                mc.gui.setOverlayMessage(Component.translatable("notice.bmfstown.action.target_gone"), false);
            }
            finish(true);
            return;
        }
        waypoint = p.waypoint();
        ack = age;
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post e) {
        if (waypoint == null) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.level != world) {
            clear();
            return;
        }
        if (mc.screen != null) {
            clear();
            return;
        }
        age++;
        if (age % 25 == 0) {
            PacketDistributor.sendToServer(new NoticePackets.WaypointCheckPayload(
                    token, noticeId, argIndex));
        }
        if (age > 75 && age - ack > 75) {
            clear();
        }
    }

    @SubscribeEvent
    public static void key(InputEvent.Key e) {
        if (waypoint == null || Minecraft.getInstance().screen != null) return;
        if (e.getAction() != GLFW.GLFW_PRESS) return;
        if (e.getKey() == GLFW.GLFW_KEY_ENTER || e.getKey() == GLFW.GLFW_KEY_KP_ENTER) {
            finish(true);
        } else if (e.getKey() == GLFW.GLFW_KEY_ESCAPE) {
            clear();
        }
    }

    @SubscribeEvent
    public static void hud(RenderGuiEvent.Post e) {
        var mc = Minecraft.getInstance();
        if (waypoint == null || mc.level == null || mc.player == null || mc.screen != null
                || mc.options.hideGui || mc.getDebugOverlay().showDebugScreen()) return;
        var g = e.getGuiGraphics();
        var font = mc.font;
        int width = Math.min(180, Math.max(80, g.guiWidth() / 2 - 14));
        int x = (g.guiWidth() - width) / 2;
        int y = 8;
        boolean sameDim = mc.level.dimension().location().toString().equals(waypoint.dimension());
        String primary = waypoint.name();
        if (net.minecraft.client.resources.language.I18n.exists(primary)) {
            primary = net.minecraft.client.resources.language.I18n.get(primary);
        }
        Component secondary = sameDim
                ? ClientLocator.direction(Vec3.atCenterOf(waypoint.min()))
                : Component.translatable("gui.bmfstown.locator.other_dimension");
        String hint = Component.translatable("notice.bmfstown.waypoint.hint").getString();
        int height = 36;
        g.fill(x, y, x + width, y + height, 0xb41d1714);
        g.fill(x, y, x + 2, y + height, 0xffc39b51);
        g.drawString(font, fit(primary, width - 10), x + 5, y + 4, 0xffffdfa0, false);
        g.drawString(font, fit(secondary.getString(), width - 10), x + 5, y + 15, 0xfff5ede3, false);
        g.drawString(font, fit(hint, width - 10), x + 5, y + 26, 0xffbed1c0, false);
    }

    private static String fit(String s, int w) {
        var f = Minecraft.getInstance().font;
        return f.width(s) <= w ? s : f.plainSubstrByWidth(s, Math.max(0, w - f.width("…"))) + "…";
    }
}
