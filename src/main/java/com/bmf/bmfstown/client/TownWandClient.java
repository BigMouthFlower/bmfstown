package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModDataComponents;
import com.bmf.bmfstown.network.ModNetworking;
import com.bmf.bmfstown.network.MasonDecorationNetwork;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import com.bmf.bmfstown.town.TownHandbookItem;
import com.bmf.bmfstown.town.TownWandItem;
import com.bmf.bmfstown.town.TownWandMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.AABB;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.minecraft.client.gui.screens.Screen;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.joml.Matrix4f;

import java.util.List;

/**
 * 镇界魔杖的客户端侧：滚轮切模式 + 预览渲染 + 已建区域边框。
 *
 * <h2>预览的三种形态</h2>
 * <ol>
 *   <li><b>没选点</b>：准心指着的方块表面蒙半透明绿色——"下一个点会是它"；
 *       准星落进某个已保存范围时，该范围的棱边加粗描亮（悬停高亮）</li>
 *   <li><b>选了第 1 点</b>：第 1 点与准心方块之间的盒子（棋盘格半透明面 +
 *       细长方体棱边，颜色随模式），由 {@link ZoneOutliner} 平滑追踪准心；
 *       第 2 点选定后盒子固定不再跟准心</li>
 *   <li><b>切走魔杖</b>：不再保活，选框 8 tick 淡出消失</li>
 * </ol>
 *
 * <h2>绘制分工</h2>
 * 半透明填充面（debugFilledBox，只画朝相机的面）与绿色角点沿用本项目原语；
 * 棱边与棋盘格面改走 {@link ZoneOutliner}/{@link OutlineRenderTypes}
 * （体素棱 + 纹理面 + chase 插值）。各自成批、各自 endBatch，互不混批。
 *
 * <h2>为什么渲染挂在 RenderLevelStageEvent</h2>
 * 世界渲染有固定的阶段顺序，我们必须在<b>半透明方块之后</b>画，
 * 否则会被水面、玻璃之类的半透明方块盖住。画完立刻 endBatch，
 * 保证我们的顶点这帧一定落盘，不依赖主渲染循环的批处理时机。
 */
@EventBusSubscriber(modid = BmfTown.MOD_ID, value = Dist.CLIENT)
public final class TownWandClient {

    private TownWandClient() {
    }

    // ==========================================================
    //  进存档自动同步城镇数据
    // ==========================================================

    /**
     * 玩家进世界时主动要一份城镇数据。
     *
     * <p>客户端的城镇缓存只来自服务端推送——之前只有"打开手册"这一个
     * 触发点，结果刚进存档没开过手册时，魔杖的世界边框是空的，
     * 看起来就像"功能坏了"。现在登录成功立刻补一次请求，
     * 进图拿着魔杖就能看到已生效的领地。
     */
    @SubscribeEvent
    public static void onLoggingIn(net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingIn event) {
        ModNetworking.sendToServer(new ModNetworking.HandbookRequestPayload());
    }

    // ==========================================================
    //  Alt + 滚轮：切换模式
    // ==========================================================

    @SubscribeEvent
    public static void onMouseScroll(InputEvent.MouseScrollingEvent event) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || !Screen.hasAltDown()) {
            return; // Alt 没按着：完全不干预，滚轮正常切快捷栏
        }
        ItemStack held = player.getMainHandItem();
        if (!(held.getItem() instanceof TownWandItem)) {
            return; // 拿的不是魔杖：不干预
        }

        // 吃掉这次滚动（快捷栏不动），换成切模式
        event.setCanceled(true);

        // 滚轮一格 = 一个模式；先在客户端算好目标模式再发包，
        // 服务端是权威（改组件、清选点、发提示），客户端不私自改组件。
        TownWandMode cur = TownWandItem.getMode(held);
        TownWandMode next = event.getScrollDeltaY() > 0 ? cur.next() : cur.prev();
        ModNetworking.sendToServer(new ModNetworking.WandModePayload(next.ordinal()));
    }

    // ==========================================================
    //  右键选点 / 确认：客户端权威接管
    // ==========================================================

    /**
     * 为什么选点不走服务端 useOn（血泪教训）：
     * <ol>
     *   <li><b>潜行竞速</b>：shift+右键时，"开始潜行"包和"使用物品"包
     *       同 tick 发出，服务端可能先处理点击——isShiftKeyDown 为 false，
     *       确认点击被当成选点，选区变成"包含脚下方块的薄片"。</li>
     *   <li><b>高处选点被静默拒收</b>：1.20.5+ 服务端会拒绝够不到的方块的
     *       使用请求且无任何提示——选房间上方角块时第 2 点悄悄丢了。</li>
     * </ol>
     * 所以：潜行状态用客户端键盘状态（100% 准），准星方块用客户端命中结果
     * （所见即所得），打包发给服务端执行；同时取消原版交互，
     * 让服务端 useOn 兜底路径永远不被脏数据触发。
     */
    private static long nextClickMs = 0; // 按住右键连发节流

    private static boolean decorating() {
        return MasonDecorationNetwork.SELECTING.equals(TownHandbookClient.zoneSelectEditTarget());
    }

    /** 仅消费本地预测，原版仍发送一次 UseItemOn。SUCCESS 阻止继续尝试副手。 */
    @SubscribeEvent
    public static void onDecorationClick(PlayerInteractEvent.RightClickBlock event) {
        if (event.getLevel().isClientSide() && event.getHand() == InteractionHand.MAIN_HAND
                && event.getItemStack().isEmpty() && !event.getEntity().isSpectator() && decorating()) {
            event.setCancellationResult(InteractionResult.SUCCESS);
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onUseKey(InputEvent.InteractionKeyMappingTriggered event) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || !event.isUseItem()) {
            return;
        }
        ItemStack held = player.getMainHandItem();
        if (!(held.getItem() instanceof TownWandItem)) {
            return;
        }

        // ⚠ 手册选区会话活着时，魔杖的右键逻辑**整个让路**，改由本方法把点发给服务端
        // （2026-11-29 用户实测事故："修改酒馆变成了新建酒馆，最后变成俩酒馆叠一块"）。
        //
        // 当时的问题是：选区会话开着，但右键被这里接管成"魔杖选点 → 潜行确认 →
        // 新建功能区"，旧的那条一次都没被碰过。日志实锤：会话开着（16:11:28），
        // 两次右键打的全是魔杖的包，落地的是"创建 酒馆「酒馆2」"。
        //
        // 现在这条分支**既不走魔杖、也不交给原版**：
        // 原版会静默拒收够不到的方块（选高处角块时第 2 点悄悄丢），
        // 所以用客户端命中的方块直接发包，和魔杖当年治这个坑的办法一致。
        if (TownHandbookClient.isZoneSelecting() && !decorating()) {
            event.setCanceled(true);
            long nowSelect = System.currentTimeMillis();
            if (nowSelect < nextClickMs) {
                return; // 按住不放的重复触发，与下面同款节流
            }
            nextClickMs = nowSelect + 250;
            BlockPos aimedSelect = getAimedBlock(mc);
            if (aimedSelect == null) {
                return; // 对着空气：选区只要方块，什么都不做
            }
            ModNetworking.sendToServer(new ModNetworking.ZoneSelectPointPayload(
                    aimedSelect.asLong()));
            return;
        }

        // 这次右键由本 mod 全权处理，原版的"使用物品"包不再发出
        event.setCanceled(true);

        long now = System.currentTimeMillis();
        if (now < nextClickMs) {
            return; // 按住不放每 4 tick 触发一次，250ms 内的重复全忽略
        }
        nextClickMs = now + 250;

        BlockPos a = held.get(ModDataComponents.WAND_POINT_A.get());
        BlockPos b = held.get(ModDataComponents.WAND_POINT_B.get());

        // 潜行 + 右键 = 确认。客户端自己读键盘，绝无竞速问题。
        if (player.isShiftKeyDown()) {
            if (a == null && b == null) {
                return; // 没选点：静默，不刷"请先选点"
            }
            com.bmf.bmfstown.BmfTown.LOGGER.info(
                    "[BmfTown][客户端] 发送确认包（潜行，A={}，B={}）",
                    a == null ? "未选" : a.toShortString(),
                    b == null ? "未选" : b.toShortString());
            ModNetworking.sendToServer(new ModNetworking.WandConfirmPayload());
            return;
        }

        BlockPos aimed = getAimedBlock(mc);
        if (aimed == null) {
            return;
        }
        TownWandMode mode = TownWandItem.getMode(held);
        if (a == null) {
            com.bmf.bmfstown.BmfTown.LOGGER.info(
                    "[BmfTown][客户端] 发送第1点 = {}", aimed.toShortString());
            ModNetworking.sendToServer(new ModNetworking.WandPointPayload(0, aimed));
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.wand.point1", TownWandItem.modeDisplay(mode),
                    TownWandItem.fmt(aimed)), true);
        } else if (b == null) {
            if (aimed.equals(a)) {
                player.displayClientMessage(Component.translatable(
                        "msg.bmfstown.wand.point_same"), true);
                return;
            }
            ModNetworking.sendToServer(new ModNetworking.WandPointPayload(1, aimed));
            com.bmf.bmfstown.BmfTown.LOGGER.info(
                    "[BmfTown][客户端] 发送第2点 = {}（第1点 = {}）",
                    aimed.toShortString(), a.toShortString());
            String size = (Math.abs(aimed.getX() - a.getX()) + 1) + "x"
                    + (Math.abs(aimed.getY() - a.getY()) + 1) + "x"
                    + (Math.abs(aimed.getZ() - a.getZ()) + 1);
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.wand.point2", TownWandItem.modeDisplay(mode),
                    TownWandItem.fmt(aimed), size), true);
        } else {
            // 两点已齐：普通右键不覆盖（防手滑），想重选就切走魔杖再回来
            player.displayClientMessage(Component.translatable(
                    "msg.bmfstown.wand.both_set"), true);
        }
    }

    // ==========================================================
    //  预览渲染
    // ==========================================================

    /** 半透明色的透明度。盒子里能看到内部棱线是半透明混合的正常现象，alpha 越低越不明显。 */
    private static final int GREEN_BLOCK_ALPHA = 90;
    /** 划区预览棋盘格面的透明度（0~1）：能看出"这是个范围"又不挡建筑。 */
    private static final float SELECTION_FACE_ALPHA = 0.30F;
    /** 已保存区域常驻棱边的透明度：比线框时代的 0.6 实一些（体素棱更细）。 */
    private static final float BORDER_EDGE_ALPHA = 0.85F;

    /** 选区预览在 ZoneOutliner 里的槽位键（切走魔杖后靠 TTL 淡出消失）。 */
    private static final Object SLOT_WAND = new Object();

    /**
     * 手册选区模式的预览槽位（独立一个，不与魔杖共用）——
     * 两个预览代表的是两种不同的"待确认选区"，共用槽位会在切换时互相顶掉。
     */
    private static final Object SLOT_ZONE_SELECT = new Object();

    /**
     * 已登记建筑的颜色与透明度（v0.17.6）。
     *
     * <p>暖金 = 建筑（与登记会话的确认色同一个色相，玩家一眼能连起来）；
     * 透明度只有确认态的一半略低——这是<b>观察态</b>，
     * 一栋楼几百格外壳如果和选区一样亮，站在镇里会糊住整片视野。
     */
    private static final int BUILDING_R = 255;
    private static final int BUILDING_G = 205;
    private static final int BUILDING_B = 80;
    private static final int BUILDING_ALPHA = 46;

    /** 建筑形状的绘制距离（格）：超出不画，见 renderSavedBuildings 里的注释。 */
    private static final double BUILDING_DRAW_RANGE = 48;

    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (TownPhotoScreen.active()) return;
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) {
            return;
        }
        ItemStack held = player.getMainHandItem();
        boolean holdingWand = held.getItem() instanceof TownWandItem;
        // 副手拿魔杖也能看到已创建区域（用户定稿）：主手要干活放方块时，
        // 魔杖挂副手当"领地眼镜"用。选点/悬停等交互预览仍只认主手。
        boolean offhandWand = player.getOffhandItem().getItem() instanceof TownWandItem;

        // ------------------------------------------------------------------
        //  分支 A（v0.17.6）：手册选区模式——手持手册/魔杖 + 选区会话激活
        // ------------------------------------------------------------------
        // 用户点名：以前这个模式下世界里什么都没有，加子区域全靠印象记
        // "有没有跟主区域重叠"，等于摸着黑画。现在按手持魔杖的规格全画出来：
        // 已建城镇/区块/功能区常驻框 + 第 1 点绿的角点 + 准心跟随的棋盘格。
        //
        // ⚠ 2026-11-29：判定里补上魔杖。以前只认手册，而玩家画完功能区
        // 手里就是魔杖——于是「改范围」时世界里一点预览都没有，
        // 完全看不出自己正在重新框哪一条（配合"右键被魔杖抢走"就是那次
        // "改酒馆变成新建酒馆"的双重事故）。
        boolean zoneSelecting = TownHandbookClient.isZoneSelecting() && (decorating()
                ? held.isEmpty()
                : held.getItem() instanceof TownHandbookItem || holdingWand);
        if (zoneSelecting) {
            // "把各种预览情况都打开"（用户原话）：与手持魔杖完全同规格——
            // ① 已建城镇/区块/功能区的常驻棱边；② 已登记建筑的精确形状；
            // ③ 准星所在范围的悬停描亮；④ 第 1 点 + 准心跟随的棋盘格。
            //
            // 选区会话期间**不再走下面"魔杖自有选点"那条路**：那画的是魔杖组件里的
            // 点，而选区用的是服务端会话里的点，两套同时画会出现两个框。
            renderSavedZones(event, mc, player);
            renderSavedBuildings(event, mc, player);
            renderHoverHighlight(event, mc, player, getAimedBlock(mc));
            renderZoneSelectPreview(event, mc, player, getAimedBlock(mc));
            if (!decorating()) renderResizeTargetHighlight(event, mc, player);
            renderOutlinerBatches(event);
            return;
        }

        // ------------------------------------------------------------------
        //  分支 A2（v0.17.6）：建筑登记会话——手持手册 + 会话激活
        // ------------------------------------------------------------------
        // 同样要看得见镇界和已登记的建筑：否则玩家不知道"这一格是不是在镇内"
        // （点镇外会直接报错），也不知道"这栋楼是不是已经登记过了"。
        // 本轮的扫描预览由 BuildingRegisterClient 画（更亮的暖金），
        // 这里只负责把底图垫上。
        if (BuildingPreviewClient.isSessionActive()
                && held.getItem() instanceof TownHandbookItem) {
            renderSavedZones(event, mc, player);
            renderSavedBuildings(event, mc, player);
            renderOutlinerBatches(event);
            return;
        }

        BlockPos pointA = holdingWand ? held.get(ModDataComponents.WAND_POINT_A.get()) : null;
        BlockPos pointB = holdingWand ? held.get(ModDataComponents.WAND_POINT_B.get()) : null;
        BlockPos aimed = getAimedBlock(mc);

        // 已创建的城镇/区域：画常驻填充 + 细长方体棱边（白=城镇，彩=子区域）。
        // 主手或副手任一拿魔杖才可见——不做常亮，正常建房时视野干净。
        if (holdingWand || offhandWand) {
            renderSavedZones(event, mc, player);
            // v0.17.6：已登记建筑的**精确形状**（暖金，比功能区淡一档）。
            // 玩家登记完就离开会话了，这是他们平时唯一能看见建筑的地方；
            // 只画包围盒的话，逐格精确这个卖点在世界里就没了。
            renderSavedBuildings(event, mc, player);
        }
        // 区域悬停：拿着魔杖还没选点时，准星所在区域描亮一层（"你正看的是它"）
        if (holdingWand && pointA == null) {
            renderHoverHighlight(event, mc, player, aimed);
        }

        if (!holdingWand) {
            // 魔杖不在手：什么都不追，选框靠 TTL 自己淡出。
            // 但已经攒在 ZoneOutliner 里的盒子仍要落盘（否则淡出不显示）
            renderOutlinerBatches(event);
            return;
        }

        if (pointA == null) {
            // 还没选点：准心方块整体绿色 = "下一个点将是它"
            if (aimed != null) {
                renderBlockHighlight(event, mc, aimed, 0, 255, 0, GREEN_BLOCK_ALPHA);
            }
            renderOutlinerBatches(event);
            return;
        }

        // 盒子的第二个角：第 2 点已定用它；否则用准心（实时预览）。
        // 目标盒交给 ZoneOutliner 追：准心移动时盒子平滑滑过去，不逐格跳。
        BlockPos b = pointB != null ? pointB : aimed;

        if (b != null) {
            TownWandMode mode = TownWandItem.getMode(held);
            float[] c = zoneLineColor(mode.ordinal());
            ZoneOutliner.chase(SLOT_WAND, selectionBox(pointA, b),
                    ZoneOutliner.Style.boxed(c[0], c[1], c[2],
                            ZoneOutliner.EDGE_WIDTH, SELECTION_FACE_ALPHA));
        }

        // 绿色角点 1
        renderBlockHighlight(event, mc, pointA, 0, 255, 0, GREEN_BLOCK_ALPHA);
        // 绿色角点 2（已锁定的是 B；还没锁定时，准心方块就是候选）
        if (b != null && !b.equals(pointA)) {
            renderBlockHighlight(event, mc, b, 0, 255, 0, GREEN_BLOCK_ALPHA);
        }

        renderOutlinerBatches(event);
    }

    /**
     * 把手册选区模式做成"和手持魔杖一样"：
     * 第 1 点（服务端同步来的）与准心方块之间画棋盘格盒子，
     * 再给两个角点各蒙一层绿色。
     *
     * <p>第 1 点用服务端的（{@link TownHandbookClient#zoneSelectFirst()}），
     * 第 2 点用客户端准心——与服务端 {@code ZoneSelectEvents} 选点的
     * 口径一致（它取的就是右键命中的方块）。
     */
    private static void renderZoneSelectPreview(RenderLevelStageEvent event, Minecraft mc,
                                                LocalPlayer player, BlockPos aimed) {
        BlockPos first = TownHandbookClient.zoneSelectFirst();
        if (first == null) {
            // 还没选第 1 点：准心方块蒙绿 = "下一个点将是它"（与魔杖同款语言）
            if (aimed != null) {
                renderBlockHighlight(event, mc, aimed, 0, 255, 0, GREEN_BLOCK_ALPHA);
            }
            return;
        }
        if (aimed != null && !aimed.equals(first)) {
            // 追加区块没有"类型"，统一用城镇白——它天然属于城镇本体那一层
            ZoneOutliner.chase(SLOT_ZONE_SELECT, selectionBox(first, aimed),
                    ZoneOutliner.Style.boxed(1.0F, 1.0F, 1.0F,
                            ZoneOutliner.EDGE_WIDTH, SELECTION_FACE_ALPHA));
        }
        renderBlockHighlight(event, mc, first, 0, 255, 0, GREEN_BLOCK_ALPHA);
        if (aimed != null && !aimed.equals(first)) {
            renderBlockHighlight(event, mc, aimed, 0, 255, 0, GREEN_BLOCK_ALPHA);
        }
    }

    /**
     * 已登记建筑的精确形状（v0.17.6）：手持魔杖时可见。
     *
     * <p>颜色是暖金但透明度更低（观察态不抢功能区四色），只画外壳外露面。
     * 形状来自手册 blob 里的位图 —— 所以是<b>逐格</b>的真实形状，
     * 凹角不会被填平（这正是不用 AABB 的全部理由）。
     */
    private static void renderSavedBuildings(RenderLevelStageEvent event, Minecraft mc,
                                             LocalPlayer player) {
        List<TownHandbookClient.TownView> towns = TownHandbookClient.townsInDimension(
                player.level().dimension().location().toString());
        if (towns.isEmpty()) {
            return;
        }
        PoseStack pose = event.getPoseStack();
        Vec3 cam = event.getCamera().getPosition();
        pose.pushPose();
        pose.translate(-cam.x, -cam.y, -cam.z);
        VertexConsumer edges = mc.renderBuffers().bufferSource()
                .getBuffer(OutlineRenderTypes.edge());
        for (TownHandbookClient.TownView town : towns) {
            for (TownHandbookClient.BuildingView building : town.buildings()) {
                // 距离剔除：建筑形状是逐格画的（一栋上千格 × 每格 6 次邻居判定），
                // 视野里塞进十几栋远处的楼会明显掉帧。这个距离比常规视距小，
                // 但玩家看形状本来就得走近看，远处只是一片散点没有信息量。
                BlockPos bmin = building.min();
                BlockPos bmax = building.max();
                double cx = (bmin.getX() + bmax.getX()) / 2.0;
                double cy = (bmin.getY() + bmax.getY()) / 2.0;
                double cz = (bmin.getZ() + bmax.getZ()) / 2.0;
                double reach = BUILDING_DRAW_RANGE
                        + Math.max(building.sizeX(), Math.max(building.sizeY(), building.sizeZ()));
                if (cam.distanceToSqr(cx, cy, cz) > reach * reach) {
                    continue;
                }

                com.bmf.bmfstown.town.BuildingShape shape = building.shape();
                if (shape != null) {
                    BuildingMesh.draw(pose, shape, cam,
                            BUILDING_R, BUILDING_G, BUILDING_B, BUILDING_ALPHA);
                } else {
                    // 位图缺失（老存档/解析失败）：只画包围盒棱边。
                    // **不**去遍历包围盒生成外壳格——一个 64³ 的壳有两万多格，
                    // 每帧画它比画真实形状贵十倍，而且框得也不准。
                    // 画个框的意思是"这栋楼的数据不全"，比什么都不显示诚实。
                    ZoneOutliner.renderEdges(pose.last(), edges,
                            savedBox(building.min(), building.max()),
                            BUILDING_R / 255.0F, BUILDING_G / 255.0F, BUILDING_B / 255.0F,
                            0.55F, ZoneOutliner.EDGE_WIDTH);
                }
            }
        }
        mc.renderBuffers().bufferSource().endBatch(OutlineRenderTypes.edge());
        pose.popPose();
    }

    /** 统一落盘所有追踪盒（面垫底、棱边叠上）。 */
    private static void renderOutlinerBatches(RenderLevelStageEvent event) {
        com.mojang.blaze3d.vertex.PoseStack pose = event.getPoseStack();
        net.minecraft.world.phys.Vec3 cam = event.getCamera().getPosition();
        pose.pushPose();
        pose.translate(-cam.x, -cam.y, -cam.z);
        // 1.21.1 的 getPartialTick() 是 DeltaTracker；取"游戏刻插值"分量（世界渲染同款口径）
        float pt = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        ZoneOutliner.renderAll(pose, cam, pt);
        pose.popPose();
    }

    /**
     * 选区目标盒（方块坐标含端点 → AABB：max 侧 +1 进整格）。
     * 外扩防 z-fighting 由 ZoneOutliner 在渲染时统一处理。
     */
    private static AABB selectionBox(BlockPos a, BlockPos b) {
        return new AABB(
                Math.min(a.getX(), b.getX()), Math.min(a.getY(), b.getY()), Math.min(a.getZ(), b.getZ()),
                Math.max(a.getX(), b.getX()) + 1, Math.max(a.getY(), b.getY()) + 1, Math.max(a.getZ(), b.getZ()) + 1);
    }

    /**
     * 已保存区域的常驻可视化。
     *
     * <p>数据来自 {@link TownHandbookClient} 的缓存（服务端推的）——
     * 所以进存档后要打开过一次手册（或建过区域）才有边框。
     *
     * <h2>只画棱边，不画填充面（用户实测定稿）</h2>
     * v0.5~v0.11 曾带一层半透明白填充，但多个区域相邻时，debugFilledBox
     * 的三角面在接缝处互相透视出"对角线"，多盒子叠加没法看。
     * 体素棱边本身够粗够亮，范围感不靠填充也能立住，填充整个移除。
     */
    private static void renderSavedZones(RenderLevelStageEvent event, Minecraft mc,
                                         LocalPlayer player) {
        List<TownHandbookClient.TownView> towns = TownHandbookClient.townsInDimension(
                player.level().dimension().location().toString());
        if (towns.isEmpty()) {
            return;
        }
        PoseStack pose = event.getPoseStack();
        Vec3 cam = event.getCamera().getPosition();
        pose.pushPose();
        pose.translate(-cam.x, -cam.y, -cam.z);

        // ---- 棱边（细长方体；白=城镇，彩=子区域，颜色与手册一致） ----
        // 比 1px 线框粗一档：远看/缩放后仍能看清边界，全亮度不随环境光变暗。
        VertexConsumer edges = mc.renderBuffers().bufferSource()
                .getBuffer(OutlineRenderTypes.edge());
        for (TownHandbookClient.TownView town : towns) {
            // 城镇外框：白（追加区块与主外框同色）
            ZoneOutliner.renderEdges(pose.last(), edges, savedBox(town.min(), town.max()),
                    1.0F, 1.0F, 1.0F, BORDER_EDGE_ALPHA, ZoneOutliner.EDGE_WIDTH);
            for (TownHandbookClient.ZoneView block : town.blocks()) {
                ZoneOutliner.renderEdges(pose.last(), edges, savedBox(block.min(), block.max()),
                        1.0F, 1.0F, 1.0F, BORDER_EDGE_ALPHA, ZoneOutliner.EDGE_WIDTH);
            }
            for (TownHandbookClient.ZoneView zone : town.zones()) {
                float[] c = zoneLineColor(zone.kind());
                ZoneOutliner.renderEdges(pose.last(), edges, savedBox(zone.min(), zone.max()),
                        c[0], c[1], c[2], BORDER_EDGE_ALPHA, ZoneOutliner.EDGE_WIDTH);
            }

            // ---- 工坊登记方块（v0.12，用户追加）：黄=容器，紫=工作站/酿造台，蓝=水源站 ----
            // 与登记会话同一套颜色语言（酿造台=岗位紫，用户 11-06 拍板），
            // 透明度略降（这是观察态，别抢过会话编辑态）
            for (Long p : town.workshopContainers()) {
                ZoneOutliner.renderEdges(pose.last(), edges, blockBox(BlockPos.of(p)),
                        1.0F, 0.85F, 0.3F, 0.75F, ZoneOutliner.EDGE_WIDTH);
            }
            for (Long p : town.workshopStations()) {
                ZoneOutliner.renderEdges(pose.last(), edges, blockBox(BlockPos.of(p)),
                        0.75F, 0.5F, 1.0F, 0.75F, ZoneOutliner.EDGE_WIDTH);
            }
            for (Long p : town.workshopBrewStations()) {
                ZoneOutliner.renderEdges(pose.last(), edges, blockBox(BlockPos.of(p)),
                        0.75F, 0.5F, 1.0F, 0.75F, ZoneOutliner.EDGE_WIDTH);
            }
            for (Long p : town.workshopWaterSources()) {
                ZoneOutliner.renderEdges(pose.last(), edges, blockBox(BlockPos.of(p)),
                        0.3F, 0.55F, 1.0F, 0.75F, ZoneOutliner.EDGE_WIDTH);
            }
        }
        mc.renderBuffers().bufferSource().endBatch(OutlineRenderTypes.edge());
        pose.popPose();
    }

    /** 单方块小盒（轻微外扩防 z-fighting）。 */
    private static net.minecraft.world.phys.AABB blockBox(BlockPos pos) {
        return new net.minecraft.world.phys.AABB(
                pos.getX() - 0.02, pos.getY() - 0.02, pos.getZ() - 0.02,
                pos.getX() + 1.02, pos.getY() + 1.02, pos.getZ() + 1.02);
    }

    /** 已保存区域的原语盒：方块坐标含端点，整体外扩防 z-fighting。 */
    private static AABB savedBox(BlockPos min, BlockPos max) {
        return new AABB(min.getX() - 0.008, min.getY() - 0.008, min.getZ() - 0.008,
                max.getX() + 1.008, max.getY() + 1.008, max.getZ() + 1.008);
    }

    /** 方块坐标是否在 [min, max] 闭区间内。 */
    private static boolean inside(BlockPos p, BlockPos min, BlockPos max) {
        return p.getX() >= min.getX() && p.getX() <= max.getX()
                && p.getY() >= min.getY() && p.getY() <= max.getY()
                && p.getZ() >= min.getZ() && p.getZ() <= max.getZ();
    }

    /** 悬停高亮边宽（比常驻边粗一倍）。 */
    private static final float HOVER_EDGE_WIDTH = ZoneOutliner.EDGE_WIDTH * 2;

    /**
     * 区域悬停高亮：准星方块落在某个已保存范围里时，把**最小**的包含范围
     * （子区域 &gt; 城镇区块 &gt; 城镇外框）描亮——细边变粗边 + 全不透明，
     * "你正看的就是它"，不用打开手册确认。
     */
    private static void renderHoverHighlight(RenderLevelStageEvent event, Minecraft mc,
                                             LocalPlayer player, BlockPos aimed) {
        if (aimed == null) {
            return;
        }
        String dim = player.level().dimension().location().toString();
        for (TownHandbookClient.TownView town : TownHandbookClient.townsInDimension(dim)) {
            if (!inside(aimed, town.min(), town.max())) {
                continue;
            }
            // 优先找更小的包含范围
            TownHandbookClient.ZoneView hitZone = null;
            for (TownHandbookClient.ZoneView zone : town.zones()) {
                if (inside(aimed, zone.min(), zone.max())) {
                    hitZone = zone;
                    break;
                }
            }
            TownHandbookClient.ZoneView hitBlock = null;
            if (hitZone == null) {
                for (TownHandbookClient.ZoneView block : town.blocks()) {
                    if (inside(aimed, block.min(), block.max())) {
                        hitBlock = block;
                        break;
                    }
                }
            }

            PoseStack pose = event.getPoseStack();
            Vec3 cam = event.getCamera().getPosition();
            pose.pushPose();
            pose.translate(-cam.x, -cam.y, -cam.z);
            VertexConsumer edges = mc.renderBuffers().bufferSource()
                    .getBuffer(OutlineRenderTypes.edge());
            if (hitZone != null) {
                float[] c = zoneLineColor(hitZone.kind());
                ZoneOutliner.renderEdges(pose.last(), edges, savedBox(hitZone.min(), hitZone.max()),
                        c[0], c[1], c[2], 1.0F, HOVER_EDGE_WIDTH);
            } else if (hitBlock != null) {
                ZoneOutliner.renderEdges(pose.last(), edges, savedBox(hitBlock.min(), hitBlock.max()),
                        1.0F, 1.0F, 1.0F, 1.0F, HOVER_EDGE_WIDTH);
            } else {
                ZoneOutliner.renderEdges(pose.last(), edges, savedBox(town.min(), town.max()),
                        1.0F, 1.0F, 1.0F, 1.0F, HOVER_EDGE_WIDTH);
            }
            mc.renderBuffers().bufferSource().endBatch(OutlineRenderTypes.edge());
            pose.popPose();
            return; // 只高亮一个
        }
    }

    /**
     * 「改范围」会话里，把<b>即将被覆盖的那一条</b>描成高亮虚线感（粗边、品红）。
     *
     * <h2>为什么必须有这个高亮（2026-11-29 实测事故）</h2>
     * 用户报障："修改酒馆变成了新建酒馆，最后变成俩酒馆叠在一块。"
     * 当时世界里只有"这次要框的棋盘格"，没有任何东西指示"哪一条会被改掉"——
     * 玩家框完看到两团东西，第一反应是"它新建了一个"，而不是"它改错了"。
     *
     * <p>所以这条高亮的作用不是装饰，是<b>让"改哪条"这件事本身可见</b>：
     * 玩家一开「改范围」就看见旧范围被圈住，框完如果发现旧框没动，
     * 当场就知道出问题了，不用等落地成两条才发现。
     *
     * <p>颜色选品红：与城镇白 / 功能区四色 / 建筑暖金都不撞，
     * 而且它只在这一种会话里出现，不会被误读成"某类区域"。
     */
    private static void renderResizeTargetHighlight(RenderLevelStageEvent event, Minecraft mc,
                                                    LocalPlayer player) {
        String target = TownHandbookClient.zoneSelectEditTarget();
        if (target == null || target.length() < 3) {
            return;
        }
        String idText = target.substring(2);
        boolean isBlock = target.startsWith("B:");
        String dim = player.level().dimension().location().toString();
        for (TownHandbookClient.TownView town : TownHandbookClient.townsInDimension(dim)) {
            BlockPos min = null;
            BlockPos max = null;
            if (isBlock) {
                for (TownHandbookClient.ZoneView block : town.blocks()) {
                    if (block.id().toString().equals(idText)) {
                        min = block.min();
                        max = block.max();
                        break;
                    }
                }
            } else {
                for (TownHandbookClient.ZoneView zone : town.zones()) {
                    if (zone.id().toString().equals(idText)) {
                        min = zone.min();
                        max = zone.max();
                        break;
                    }
                }
            }
            if (min == null) {
                continue;
            }
            PoseStack pose = event.getPoseStack();
            Vec3 cam = event.getCamera().getPosition();
            pose.pushPose();
            pose.translate(-cam.x, -cam.y, -cam.z);
            VertexConsumer edges = mc.renderBuffers().bufferSource()
                    .getBuffer(OutlineRenderTypes.edge());
            ZoneOutliner.renderEdges(pose.last(), edges, savedBox(min, max),
                    1.0F, 0.30F, 0.85F, 1.0F, HOVER_EDGE_WIDTH);
            mc.renderBuffers().bufferSource().endBatch(OutlineRenderTypes.edge());
            pose.popPose();
            return; // 一次只改一条
        }
    }

    private static float[] zoneLineColor(int kind) {
        return switch (TownWandMode.byIndex(kind)) {
            case DINING -> new float[]{1.0F, 0.65F, 0.0F};   // 橙
            case HOUSING -> new float[]{0.33F, 1.0F, 1.0F};  // 青
            case WORK -> new float[]{0.65F, 1.0F, 0.33F};    // 绿
            case TAVERN -> new float[]{0.95F, 0.30F, 0.45F}; // 酒红（酒吧主题，白/橙/青/绿之外不撞色）
            case PLAZA -> new float[]{0.85F, 0.75F, 0.30F};
            case GRAVEYARD -> new float[]{0.64F, 0.61F, 0.68F};
            case FIELD -> new float[]{0.35f,0.72f,0.20f};
            case PASTURE -> new float[]{0.66f,0.79f,0.32f};
            case STABLE -> new float[]{0.72F, 0.44F, 0.19F};
            case SAFE_ZONE -> new float[]{0.24F, 0.82F, 0.94F};
            default -> new float[]{1.0F, 1.0F, 1.0F};        // 城镇外框独占白
        };
    }

    /** 准心指着的方块；没指方块（天上/太远）返回 null。 */
    private static BlockPos getAimedBlock(Minecraft mc) {
        HitResult hit = mc.hitResult;
        if (hit instanceof BlockHitResult blockHit
                && hit.getType() == HitResult.Type.BLOCK) {
            return blockHit.getBlockPos();
        }
        return null;
    }

    // ==========================================================
    //  绘制原语
    // ==========================================================

    /**
     * 整个方块蒙一层半透明色（6 个面全包），作为"待选点"的标记。
     *
     * <p>整体外扩一点点，避免与方块面 Z-fighting。
     * 这是"角点"的视觉语言：两个绿块夹一个白盒子。
     */
    private static void renderBlockHighlight(RenderLevelStageEvent event, Minecraft mc,
                                             BlockPos pos, int r, int g, int b, int a) {
        PoseStack pose = event.getPoseStack();
        Vec3 cam = event.getCamera().getPosition();
        pose.pushPose();
        // 世界坐标 → 相机相对坐标。RenderLevelStageEvent 的 PoseStack
        // 只做了旋转没做平移，必须自己减掉相机位置。
        pose.translate(-cam.x, -cam.y, -cam.z);

        double o = 0.008;
        double x0 = pos.getX() - o, y0 = pos.getY() - o, z0 = pos.getZ() - o;
        double x1 = pos.getX() + 1 + o, y1 = pos.getY() + 1 + o, z1 = pos.getZ() + 1 + o;

        // ⚠ 必须是 QUADS（OutlineRenderTypes.voxelFill()），不能用 RenderType.debugFilledBox()。
        // 后者是 TRIANGLE_STRIP：下面每面写 6 个顶点（0,1,2/0,2,3）时，
        // 三角带会把相邻三角形首尾拼起来，三个可见面之间凭空连出斜三角，
        // 看起来就像渲染崩了（2026-11-29 用户实测）。
        VertexConsumer buf = mc.renderBuffers().bufferSource()
                .getBuffer(OutlineRenderTypes.voxelFill());
        Matrix4f mat = pose.last().pose();
        boxFaces(buf, mat, x0, y0, z0, x1, y1, z1, cam.x, cam.y, cam.z, r, g, b, a);
        mc.renderBuffers().bufferSource().endBatch(OutlineRenderTypes.voxelFill());

        pose.popPose();
    }

    /**
     * 画盒子的"朝向相机的那一面"（最多 3 个面），其余面直接跳过。
     *
     * <p>为什么不做 6 面全画 + 面剔除开关：debugFilledBox 这个渲染类型本身
     * 不写深度、半透明，6 面全画时前后表面在屏幕上互相叠加，
     * 再叠上每个面 2 个三角形的对角接缝，盒子内部就会出现大量
     * 斜线重影——区域一多根本没法看。按"外法线是否朝向相机"逐面判断后，
     * 从外面看只剩干净的 1~3 个外表面，从里面看也只剩包着自己的那层壳。
     *
     * @param camX/camY/camZ 相机世界坐标（判断面朝向用）
     */
    private static void boxFaces(VertexConsumer buf, Matrix4f mat,
                                 double x0, double y0, double z0,
                                 double x1, double y1, double z1,
                                 double camX, double camY, double camZ,
                                 int r, int g, int b, int a) {
        // 每个面 4 角（周角顺序）+ 该面的可见条件（外法线朝向相机）
        // 例：min-x 面 (x = x0) 的外法线是 (-1,0,0)，只有相机在它左边时可见
        double[][][] faces = {
                // 南北面（z = 常量）
                {{x0, y0, z0}, {x1, y0, z0}, {x1, y1, z0}, {x0, y1, z0}},
                {{x0, y0, z1}, {x1, y0, z1}, {x1, y1, z1}, {x0, y1, z1}},
                // 东西面（x = 常量）
                {{x0, y0, z0}, {x0, y0, z1}, {x0, y1, z1}, {x0, y1, z0}},
                {{x1, y0, z0}, {x1, y0, z1}, {x1, y1, z1}, {x1, y1, z0}},
                // 顶底面（y = 常量）
                {{x0, y0, z0}, {x1, y0, z0}, {x1, y0, z1}, {x0, y0, z1}},
                {{x0, y1, z0}, {x1, y1, z0}, {x1, y1, z1}, {x0, y1, z1}},
        };
        boolean[] visible = {
                camZ < z0, camZ > z1,   // z 两面
                camX < x0, camX > x1,   // x 两面
                camY < y0, camY > y1,   // y 两面
        };
        for (int fIdx = 0; fIdx < faces.length; fIdx++) {
            if (!visible[fIdx]) {
                continue;
            }
            double[][] f = faces[fIdx];
            // QUADS：一块面正好 4 个顶点、成环（0,1,2,3）。
            // 写成 0,1,2 / 0,2,3 是给三角带用的，在 QUADS 下会多出一块退化面。
            for (int i = 0; i < 4; i++) {
                double[] c = f[i];
                buf.addVertex(mat, (float) c[0], (float) c[1], (float) c[2])
                        .setColor(r, g, b, a);
            }
        }
    }
}
