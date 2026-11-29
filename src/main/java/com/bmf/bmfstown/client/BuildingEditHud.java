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

/**
 * 建筑登记会话的<b>世界内常驻编辑条</b>。
 *
 * <h2>为什么必须有（2026-11-29 用户第四次报障）</h2>
 * 用户原话：
 * <blockquote>
 * "其次一点是也没有看到在哪能手动去修改，它那个点击之后又回到那个重新选区的地方了。
 * 就完全没有说是让你选是你应该擦还是增，还是说让它识别什么，非常非常非常的混乱。"
 * </blockquote>
 * 上一版把「自动 / 加框 / 擦除」三个按钮放进了<b>手册面板</b>，而打开面板要对空气右键。
 * 结果是：玩家在世界里框选，屏幕上<b>什么提示都没有</b>——
 * 不知道自己现在是哪个模式、刚才那个框算加还是算擦、下一步该点几下。
 * 面板里那三个按钮他根本看不见（要开屏才看得见），于是"手动编辑"在他眼里等于不存在。
 *
 * <p><b>判断依据</b>：一个功能如果要求玩家先打开某个界面才能知道自己在干什么，
 * 那在这个界面之外它就是隐形的。模式是<b>正在生效的规则</b>，必须常驻可见。
 *
 * <h2>提供什么</h2>
 * <ul>
 *   <li><b>常驻一行</b>：当前模式 + 这一模式的右键动作 + 工作集格数 + 退出方式；</li>
 *   <li><b>滚轮切模式</b>：会话中滚一下 = 自动 → 加框 → 擦除循环。
 *       不需要开屏，不需要找按钮。滚轮本来就是"手上正做的事换个方向"，
 *       而且不会和右键（扫描/定角）冲突；</li>
 *   <li><b>着色</b>：自动=金（已识别）、加框=绿、擦除=红——和预览/橡皮筋同一套色，
 *       玩家不用读字就知道自己在加还是在擦。</li>
 * </ul>
 *
 * <h2>为什么滚轮要先 cancel 原版</h2>
 * 会话中滚轮原版是切快捷栏。玩家正拿着手册框楼时切走快捷栏，
 * 会顺带触发"主手不是手册就退出会话"的收尸逻辑——
 * 那等于滚一下就把他辛苦框的东西丢了。所以这个事件必须吃掉。
 */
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

    /**
     * 会话中滚轮 = 切模式。
     *
     * <p>顺序固定 自动 → 加框 → 擦除 → 自动（正向；反向滚就是倒着来）。
     * 为什么不是"滚轮选盒子大小"之类：<b>切模式是这里唯一会让人卡住的操作</b>，
     * 而框的大小靠两点选点本来就够精确。滚轮留给最需要的东西。
     *
     * <p><b>必须 setCanceled(true)</b>：否则滚轮同时切了快捷栏，
     * 下一个 tick 客户端检测到"主手不是手册"就发退出包，会话直接没了。
     */
    @SubscribeEvent
    public static void onScroll(InputEvent.MouseScrollingEvent event) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (mc.screen != null) {
            return; // 开着界面时滚轮归界面（列表滚动）
        }
        if (!shouldShow(player)) {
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