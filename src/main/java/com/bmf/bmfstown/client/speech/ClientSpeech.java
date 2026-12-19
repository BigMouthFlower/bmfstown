package com.bmf.bmfstown.client.speech;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.network.SpeechPackets.Line;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.locale.Language;
import net.minecraft.world.scores.DisplaySlot;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/** 本次连接实际听见的台词。只在客户端主线程读写；换维度不等于退出世界。 */
@EventBusSubscriber(modid = BmfTown.MOD_ID, value = Dist.CLIENT)
public final class ClientSpeech {
    private static final int CAPACITY = 100;
    private static final int PREVIEW_LIMIT = 5;
    private static final int STEP = 12;
    private static List<Received> entries = List.of();
    private static Preview preview;
    public static KeyMapping OPEN_KEY;

    private ClientSpeech() {}

    public record Received(Line line, long receivedNanos) {}

    /** 仅在收包和退出时更换快照，字幕、气泡、历史共用，不在每帧复制列表。 */
    public static List<Received> recent() {
        return entries;
    }

    public static void receive(Line line) {
        // 不能按台词正文去重：同一句可重复说，同一轮还可能有多个说话人。
        for (int i = entries.size() - 1; i >= 0; --i) {
            if (entries.get(i).line().equals(line)) return;
        }
        int from = Math.max(0, entries.size() + 1 - CAPACITY);
        List<Received> next = new ArrayList<>(entries.size() + 1 - from);
        next.addAll(entries.subList(from, entries.size()));
        next.add(new Received(line, System.nanoTime()));
        entries = List.copyOf(next);
        preview = null;
    }

    public static void clear() {
        entries = List.of();
        preview = null;
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        clear();
    }

    @SubscribeEvent
    public static void onLogin(ClientPlayerNetworkEvent.LoggingIn event) {
        clear();
    }

    @SubscribeEvent
    public static void registerKey(RegisterKeyMappingsEvent event) {
        OPEN_KEY = new KeyMapping("key.bmfstown.speech_history", KeyConflictContext.IN_GAME,
                InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_V, KeyMapping.CATEGORY_MISC);
        event.register(OPEN_KEY);
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        if (OPEN_KEY == null) return;
        Minecraft mc = Minecraft.getInstance();
        while (OPEN_KEY.consumeClick()) {
            if (mc.player != null && mc.level != null && mc.screen == null) {
                mc.setScreen(new SpeechHistoryScreen(null));
            }
        }
    }

    private record Snippet(String name, int bodyOffset, String body) {}
    private record Preview(Language language, int width, boolean showName, List<Snippet> newestFirst) {}

    // 小窗只节选一行，保留“…”提示；原文和时间在完整记录里。
    private static String trim(Font font, String text, int width) {
        String plain = text.replace('\n', ' ').replace('\r', ' ');
        if (font.width(plain) <= width) return plain;
        return font.plainSubstrByWidth(plain, Math.max(0, width - font.width("…"))) + "…";
    }

    private static Preview makePreview(Font font, int width, boolean showName) {
        List<Snippet> rows = new ArrayList<>(PREVIEW_LIMIT);
        for (int i = entries.size() - 1; i >= 0 && rows.size() < PREVIEW_LIMIT; --i) {
            Line line = entries.get(i).line();
            String name = showName ? trim(font, line.speakerName().getString(), width / 3) : "";
            int offset = name.isEmpty() ? 0 : font.width(name) + 5;
            rows.add(new Snippet(name, offset, trim(font, line.body().getString(), width - offset)));
        }
        return new Preview(Language.getInstance(), width, showName, rows);
    }

    /** 不注册任何鼠标事件；为原版两排效果图标和侧边计分板预留空间。 */
    @SubscribeEvent
    public static void renderRecent(RenderGuiEvent.Post event) {
        if (entries.isEmpty() || !SpeechSettings.get().recentEnabled()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.screen != null || mc.options.hideGui
                || mc.getDebugOverlay().showDebugScreen()) return;
        GuiGraphics g = event.getGuiGraphics();
        int top = mc.player.getActiveEffects().isEmpty() ? 5 : (mc.isDemo() ? 72 : 56);
        int bottom = g.guiHeight() / 2 - 4;
        int width = Math.min(216, g.guiWidth() * 2 / 5);
        int count=Math.min(Math.min(entries.size(), PREVIEW_LIMIT),(bottom-5-4)/STEP);
        com.bmf.bmfstown.client.TownHudLayout.Box slot=null;
        for(;count>0;count--){
            slot=com.bmf.bmfstown.client.TownHudLayout.place(g.guiWidth(),bottom,width+8,count*STEP+4,false,top);
            if(slot!=null)break;
        }
        if(slot==null)return;
        int left=slot.x()+4;
        top=slot.y();
        boolean show = SpeechSettings.get().showName();
        if (preview == null || preview.width != width || preview.showName != show
                || preview.language != Language.getInstance()) {
            preview = makePreview(mc.font, width, show);
        }
        g.fill(left - 4, top, left + width + 4, top + count * STEP + 4, 0x92150F0B);
        for (int i = 0; i < count; i++) {
            Snippet row = preview.newestFirst.get(count - 1 - i);
            int y = top + 4 + i * STEP;
            g.drawString(mc.font, row.name, left, y, 0xFFF2CD83, true);
            g.drawString(mc.font, row.body, left + row.bodyOffset, y, 0xFFF5ECE1, true);
        }
    }
}
