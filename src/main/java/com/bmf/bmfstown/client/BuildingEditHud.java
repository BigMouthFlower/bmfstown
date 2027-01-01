package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.network.ModNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

/** Selection HUD and Alt-wheel controls. Unmodified scroll remains vanilla hotbar input. */
@EventBusSubscriber(modid = BmfTown.MOD_ID, value = Dist.CLIENT)
public final class BuildingEditHud {

    /** 自动/加框/擦除三色，和 {@code BuildingRegisterClient} 的预览色保持一致。 */
    private static final int C_AUTO = 0xFFFFCD50;
    private static final int C_ADD = 0xFF5ADC78;
    private static final int C_SUB = 0xFFEB4646;
    private static final int C_DIM = 0xFFB8B0A0;

    private BuildingEditHud() {
    }

    /** 只在"会话活着 + 手里拿着手册"时显示——换了物品就该收摊（服务端也会结束会话）。 */
    private static boolean shouldShow(LocalPlayer player) {
        if (player == null) {
            return false;
        }
        if (!BuildingPreviewClient.isSessionActive()) {
            return false;
        }
        return player.getMainHandItem().getItem()
                instanceof com.bmf.bmfstown.town.TownHandbookItem;
    }

    /**
     * 渲染常驻条：屏幕底部中间偏上，避开准星和快捷栏。
     *
     * <p>为什么放底部：玩家的视线在准星（屏幕中心）和要框的方块之间，
     * 底部是"余光能扫到但不挡视野"的地方。放顶部会和药水效果/进度条撞。
     */
    @SubscribeEvent
    public static void onRenderGui(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (mc.options.hideGui || !shouldShow(player)) {
            return;
        }
        // 开着界面时不画：HUD 会画在界面下面透出来，和手册面板叠在一起很难看，
        // 而且手册里本来就有同样的信息（编辑面板）。
        if (mc.screen != null) {
            return;
        }
        GuiGraphics gfx = event.getGuiGraphics();
        int w = gfx.guiWidth();
        int h = gfx.guiHeight();

        byte mode = BuildingPreviewClient.mode();
        int color = switch (mode) {
            case ModNetworking.BuildingSessionSyncPayload.MODE_ADD -> C_ADD;
            case ModNetworking.BuildingSessionSyncPayload.MODE_SUB -> C_SUB;
            default -> C_AUTO;
        };

        int y = h - 62;
        // 半透明底：亮天空/亮雪地上纯文字看不清
        gfx.fill(w / 2 - 118, y - 4, w / 2 + 118, y + 32, 0x99100804);

        // 第一行：当前模式（大色字，最显眼）+ 工作集格数
        MutableComponent head = Component.translatable(
                "hud.bmfstown.building.mode." + modeName(mode));
        gfx.drawCenteredString(mc.font, head, w / 2, y, color);

        String stats = BuildingPreviewClient.cellCount() > 0
                ? Component.translatable("hud.bmfstown.building.cells",
                        BuildingPreviewClient.cellCount(),
                        BuildingPreviewClient.sizeText()).getString()
                : Component.translatable("hud.bmfstown.building.empty").getString();
        gfx.drawCenteredString(mc.font, Component.literal(stats), w / 2, y + 10, C_DIM);

        // 第二行：这一模式的右键动作（一句话说清"下一步点几下"）
        gfx.drawCenteredString(mc.font,
                Component.translatable("hud.bmfstown.building.action." + modeName(mode)),
                w / 2, y + 20, C_DIM);

        // 提示滚轮可切模式：只在前 2 分钟显示，免得老玩家被常驻提示烦
        if (BuildingPreviewClient.sessionAgeMs() < 120_000L) {
            gfx.drawCenteredString(mc.font,
                    Component.translatable("hud.bmfstown.building.scroll_hint"),
                    w / 2, y + 30, 0xFF8A8070);
        }
    }

    private static String modeName(byte mode) {
        return switch (mode) {
            case ModNetworking.BuildingSessionSyncPayload.MODE_ADD -> "add";
            case ModNetworking.BuildingSessionSyncPayload.MODE_SUB -> "sub";
            default -> "auto";
        };
    }

    /** The server syncs the selected mode. While a screen is open it owns its scroll input. */
    @SubscribeEvent
    public static void onScroll(InputEvent.MouseScrollingEvent event) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (mc.screen != null) {
            return; // 开着界面时滚轮归界面（列表滚动）
        }
        if (!shouldShow(player) || !net.minecraft.client.gui.screens.Screen.hasAltDown()) {
            return;
        }
        double dy = event.getScrollDeltaY();
        if (dy == 0) {
            return;
        }
        event.setCanceled(true);

        byte cur = BuildingPreviewClient.mode();
        byte next;
        if (dy > 0) {
            next = switch (cur) {
                case ModNetworking.BuildingSessionSyncPayload.MODE_AUTO ->
                        ModNetworking.BuildingSessionSyncPayload.MODE_ADD;
                case ModNetworking.BuildingSessionSyncPayload.MODE_ADD ->
                        ModNetworking.BuildingSessionSyncPayload.MODE_SUB;
                default -> ModNetworking.BuildingSessionSyncPayload.MODE_AUTO;
            };
        } else {
            next = switch (cur) {
                case ModNetworking.BuildingSessionSyncPayload.MODE_SUB ->
                        ModNetworking.BuildingSessionSyncPayload.MODE_ADD;
                case ModNetworking.BuildingSessionSyncPayload.MODE_ADD ->
                        ModNetworking.BuildingSessionSyncPayload.MODE_AUTO;
                default -> ModNetworking.BuildingSessionSyncPayload.MODE_SUB;
            };
        }
        // 本地不先改：模式是服务端权威，等它同步回来（否则丢包就会
        // "HUD 说要擦、服务端还在加"——那正是上一版被排除的坑）。
        ModNetworking.sendToServer(new ModNetworking.BuildingModePayload(next));
    }
}