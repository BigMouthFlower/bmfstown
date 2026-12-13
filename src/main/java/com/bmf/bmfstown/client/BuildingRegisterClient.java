package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.network.ModNetworking;
import com.bmf.bmfstown.town.TownHandbookItem;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/**
 * 建筑登记的客户端接线：右键拦截（三种模式分流）+ 退出通道 + 渲染。
 *
 * <h2>为什么右键也走客户端权威</h2>
 * 和魔杖选点同一个理由（见 {@code TownWandClient} 的注释）：
 * <ol>
 *   <li><b>潜行竞速</b>：shift+右键时"开始潜行"包和"使用物品"包同 tick 发出，
 *       服务端可能先处理点击 —— 确认会被当成扫描；</li>
 *   <li><b>够不到静默拒收</b>：1.20.5+ 服务端会拒收够不到的方块且不提示。</li>
 * </ol>
 * 所以潜行状态读客户端键盘，坐标读客户端准星命中结果，打包发服务端执行。
 * 同时取消原版交互，避免"右键箱子打开 GUI"之类的事情在中途发生。
 *
 * <h2>三种模式怎么分流（2026-11-29 手动编辑）</h2>
 * <table>
 *   <tr><th>模式</th><th>右键一次</th><th>再右键一次</th></tr>
 *   <tr><td>自动</td><td>扫描整栋，<b>替换</b>工作集</td><td>重扫（点在别处 = 换一栋）</td></tr>
 *   <tr><td>加框</td><td>定第一角（本地锚点，只画橡皮筋）</td><td>定第二角 → 两角一起发，盒内<b>并入</b></td></tr>
 *   <tr><td>擦除</td><td>同上</td><td>同上，盒内<b>移出</b></td></tr>
 * </table>
 * <b>第一角不发包</b>：它只是预览锚点。发上去一旦丢包，玩家的下一次点击
 * 会被理解成第二角——框出一个莫名其妙的东西。第二角时 A、B 一起发，零同步问题。
 *
 * <h2>退出机制（v0.17.7 用户报障：原来退不出去，只能干等 180 秒）</h2>
 * 老版本的出口只有"回手册点同一个按钮"，而会话期间手册右键被本功能吃掉，
 * 按钮根本点不到——用户实测"切到别的物品再切回来它一直锁在那儿"。
 * 现在做成三条，任一条立刻结束：
 * <ol>
 *   <li><b>切走物品</b>（换快捷栏/丢出手册）：客户端每 tick 检查主手，不是手册就发退出包；</li>
 *   <li><b>对着空气右键</b>：不扫描，而是打开手册——玩家从手册点「结束登记」；</li>
 *   <li>服务端每 tick 兜底收尸（主手不是手册就结束会话）。</li>
 * </ol>
 * 客户端这两条只是"请求"，服务端是权威——它那边照样有同样的收尸逻辑，
 * 所以掉线/丢包也不会留下锁死的会话。
 *
 * <p><b>为什么不订阅"打开界面就退出"</b>：登记时按 T 说句话、按 E 看一眼背包
 * 都会触发开屏。拿这个当出口等于用一个新坑换老坑。用户要的是"有出口"，
 * 不是"随便动一下就没了"。
 *
 * <h2>渲染</h2>
 * 画法住 {@link BuildingMesh}——登记后的预览（手持魔杖）也走同一套，
 * 保证"确认时看到的形状"和"登记后看到的形状"是同一个东西。
 * 橡皮筋（框选锚点 → 准星）是本类唯一的额外画法，用同一个渲染类型。
 */
@EventBusSubscriber(modid = BmfTown.MOD_ID, value = Dist.CLIENT)
public final class BuildingRegisterClient {

    private BuildingRegisterClient() {
    }

    /** 按住右键连发节流（与魔杖同款 250ms）。 */
    private static long nextClickMs = 0;

    /** 预览色的透明度：看得出形状又不糊住。 */
    private static final int PREVIEW_ALPHA = 110;

    /** 预览主色：暖金（与城镇白、功能区四色都不撞）。 */
    private static final int PREVIEW_R = 255;
    private static final int PREVIEW_G = 205;
    private static final int PREVIEW_B = 80;

    /**
     * 橡皮筋的颜色：加框绿、擦除红。
     *
     * <p>为什么不用金色系：金色是"已经识别到的形状"。
     * 框选预览是"<b>即将</b>变成形状的范围"，两个语义必须颜色上一眼分开，
     * 否则玩家分不清"这块已经在楼里了"还是"这块我正要圈进来"。
     */
    private static final int ADD_R = 90;
    private static final int ADD_G = 220;
    private static final int ADD_B = 120;
    private static final int SUB_R = 235;
    private static final int SUB_G = 70;
    private static final int SUB_B = 70;

    /** 上一次看到的"会话还活着"的主手状态，用来判断玩家是不是把手册换走了。 */
    private static boolean wasHoldingHandbook = false;

    // ==========================================================
    //  退出通道 ①②：切走物品 / 打开界面
    // ==========================================================

    /**
     * 每 tick 检查主手：会话激活但主手不是手册 = 玩家换了东西，立刻退出。
     *
     * <p>为什么不放服务端就够：服务端每 tick 也会收尸，但它要等下一 tick 才处理，
     * 而且卡顿时玩家会先看到"还锁着"。客户端即时发一个退出包，体验是"松手就放"。
     * <b>两边都做不是重复</b>——一边管手感，一边管权威。
     */
    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) {
            wasHoldingHandbook = false;
            return;
        }
        if (!BuildingPreviewClient.isSessionActive()) {
            wasHoldingHandbook = false;
            return;
        }
        boolean holding = player.getMainHandItem().getItem() instanceof TownHandbookItem;
        if (wasHoldingHandbook && !holding) {
            // 从"拿着"变成"没拿"：这就是用户说的"切到别的物品"
            requestExit();
        }
        wasHoldingHandbook = holding;
    }

    /**
     * 打开任何界面（Esc、背包、聊天）<b>不</b>退出。
     *
     * <p>这里刻意留空——用户报障要的是"有出口"，不是"随便动一下就没了"。
     * 真正可靠的出口是<b>切走物品</b>（下一 tick 检测）
     * 与<b>对着空气右键回手册</b>，两者都不误伤正常操作。
     */
    // （无 ScreenEvent 订阅）

    /** 发退出包（客户端只是请求，服务端权威）。 */
    private static void requestExit() {
        BmfTown.LOGGER.info("[BmfTown][客户端] 建筑登记退出包");
        ModNetworking.sendToServer(new ModNetworking.BuildingScanPayload(
                0L, ModNetworking.BuildingScanPayload.ACTION_EXIT, (byte) -1));
    }

    // ==========================================================
    //  右键拦截
    // ==========================================================

    @SubscribeEvent
    public static void onUseKey(InputEvent.InteractionKeyMappingTriggered event) {
        if (!event.isUseItem()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) {
            return;
        }
        // 只认"会话激活 + 主手拿着手册"这一个组合，其余一律放行
        if (!BuildingPreviewClient.isSessionActive()) {
            return;
        }
        ItemStack held = player.getMainHandItem();
        if (!(held.getItem() instanceof TownHandbookItem)) {
            return;
        }

        // 这次右键归本 mod，原版"使用物品"包不再发出（防开 GUI / 放方块）
        event.setCanceled(true);

        long now = System.currentTimeMillis();
        if (now < nextClickMs) {
            return;
        }
        nextClickMs = now + 250;

        // 潜行 + 右键 = 确认。读客户端键盘状态，100% 准，无竞速。
        if (player.isShiftKeyDown()) {
            handleConfirm(player);
            return;
        }

        HitResult hit = mc.hitResult;
        if (!(hit instanceof BlockHitResult b) || hit.getType() != HitResult.Type.BLOCK) {
            // 对着空气右键：不扫描、也不偷偷退出——直接把手册界面打开，
            // 让玩家点「结束登记」按钮自己取消，或切换模式/撤销。
            // 只发一个"请打开手册"，因为原版开屏预测已被我们 cancel 掉。
            // ⚠ 必须开在建筑页：模式按钮只在那儿装配，落在城镇页
            // 玩家就看不到手动编辑（用户实测报障）。
            TownHandbookClient.openForBuildingSession();
            return;
        }

        if (BuildingPreviewClient.isBoxMode()) {
            handleBoxClick(player, b.getBlockPos());
            return;
        }

        // 自动模式：⚠ 必须连面一起发。服务端要拿"命中面外侧那一格"当种子。
        // 只发命中方块的话，玩家点地面/墙必然报 NOT_OPEN（v0.17.7 修的老 bug）。
        BuildingPreviewClient.clearAnchor(); // 自动模式下不该留着旧锚点
        ModNetworking.sendToServer(new ModNetworking.BuildingScanPayload(
                b.getBlockPos().asLong(),
                ModNetworking.BuildingScanPayload.ACTION_SCAN,
                (byte) b.getDirection().ordinal()));
    }

    /**
     * 手动模式的一次点击：定角 / 成框。
     *
     * <p>锚点状态机住 {@link BuildingPreviewClient#advanceCorner}，
     * 不在这里手写"if 有锚点就发"——那段逻辑如果分两处写，
     * 改一处忘另一处，玩家会遇到"框了但没发出去"。
     */
    private static void handleBoxClick(LocalPlayer player, BlockPos aimed) {
        boolean isSecond = BuildingPreviewClient.advanceCorner(aimed);
        if (!isSecond) {
            int vol = BuildingPreviewClient.rubberBandVolume(aimed);
            // 第一角回执必须带上"这是加还是擦"——用户实测报障说
            // "完全没有说是让你选是应该擦还是增"，只报坐标等于什么都没说。
            boolean erase = BuildingPreviewClient.isEraseMode();
            player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                    erase ? "msg.bmfstown.building.box_first_sub"
                          : "msg.bmfstown.building.box_first_add",
                    fmt(aimed), vol), true);
            return;
        }
        BlockPos a = BuildingPreviewClient.pendingA();
        BlockPos b = BuildingPreviewClient.pendingB();
        if (a == null || b == null) {
            return; // 不该发生：advanceCorner 返回 true 必然锚点还在
        }
        byte mode = BuildingPreviewClient.isEraseMode()
                ? ModNetworking.BuildingSessionSyncPayload.MODE_SUB
                : ModNetworking.BuildingSessionSyncPayload.MODE_ADD;
        ModNetworking.sendToServer(new ModNetworking.BuildingBoxPayload(
                a.asLong(), b.asLong(), mode));
    }

    /**
     * 潜行右键确认。
     *
     * <h2>为什么先弹命名屏而不是直接发给服务端（2026-11-29）</h2>
     * 用户拍板"确认的时候弹，后面也要能编辑"。确认是玩家<b>唯一</b>想着
     * "这楼叫什么"的时刻；存完再回手册找，多数人不会去。
     *
     * <p>命名屏里回车/Esc = 用默认名，<b>绝不丢工作集</b>——
     * 连登五栋房子的玩家要有一条无摩擦路径，不能被弹屏拦住。
     * 取消后重新潜行右键就能再弹一次，工作集一直在。
     */
    private static void handleConfirm(LocalPlayer player) {
        if (!BuildingPreviewClient.hasPreview()) {
            player.displayClientMessage(
                    net.minecraft.network.chat.Component.translatable(
                            "msg.bmfstown.building.no_result"), true);
            return;
        }
        // ⚠ 用工厂方法，不要 new：这个屏的「用途」必须由调用方说清楚。
        // 早先它靠类上的 static 字段分辨"新建还是改资料"，一次污染之后
        // 每次确认都会发错包 → 永远落不了档 → 回到预览 → 无限循环（用户实测报障）。
        BuildingNameScreen.openForSessionConfirm();
    }

    private static String fmt(BlockPos p) {
        return p.getX() + "," + p.getY() + "," + p.getZ();
    }

    // ==========================================================
    //  渲染
    // ==========================================================

    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (TownPhotoScreen.active()) return;
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
            return;
        }
        if (!BuildingPreviewClient.isSessionActive()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return;
        }
        Vec3 cam = event.getCamera().getPosition();
        PoseStack pose = event.getPoseStack();
        pose.pushPose();
        pose.translate(-cam.x, -cam.y, -cam.z);

        // 已识别到的形状（金色）
        if (BuildingPreviewClient.hasPreview()) {
            BuildingMesh.drawCells(pose, BuildingPreviewClient.cells(), cam,
                    PREVIEW_R, PREVIEW_G, PREVIEW_B, PREVIEW_ALPHA);
        }

        // 框选橡皮筋（绿 = 要加，红 = 要擦）
        if (BuildingPreviewClient.hasAnchor()) {
            drawRubberBand(pose, mc, cam);
        }
        pose.popPose();
    }

    /**
     * 画框选橡皮筋：锚点 → 当前准星。
     *
     * <h2>为什么这个必须有</h2>
     * 没有它，框选就是"按了才知道框了什么"，一个不规则房子要试十几次。
     * 有了它，玩家在按下第二次之前就知道框到哪了——这是手感的分水岭。
     *
     * <p>画法：只用<b>八个角点</b>连线框（不画面），因为这是一个"正在拖拽的
     * 矩形"，画面对视野遮挡太大。而且线框能透过墙看到，玩家在楼里框外面
     * 的檐口也看得见边界。
     */
    private static void drawRubberBand(PoseStack pose, Minecraft mc, Vec3 cam) {
        BlockPos anchor = BuildingPreviewClient.firstCorner();
        HitResult hit = mc.hitResult;
        if (anchor == null || !(hit instanceof BlockHitResult b)
                || hit.getType() != HitResult.Type.BLOCK) {
            return;
        }
        BlockPos aimed = b.getBlockPos();

        int minX = Math.min(anchor.getX(), aimed.getX());
        int minY = Math.min(anchor.getY(), aimed.getY());
        int minZ = Math.min(anchor.getZ(), aimed.getZ());
        int maxX = Math.max(anchor.getX(), aimed.getX()) + 1;
        int maxY = Math.max(anchor.getY(), aimed.getY()) + 1;
        int maxZ = Math.max(anchor.getZ(), aimed.getZ()) + 1;

        boolean erase = BuildingPreviewClient.isEraseMode();
        int r = erase ? SUB_R : ADD_R;
        int g = erase ? SUB_G : ADD_G;
        int bl = erase ? SUB_B : ADD_B;

        BuildingMesh.drawWireBox(pose, cam, minX, minY, minZ, maxX, maxY, maxZ, r, g, bl);
    }
}