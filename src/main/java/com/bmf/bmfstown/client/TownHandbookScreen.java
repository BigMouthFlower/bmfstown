package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.network.ModNetworking;
import com.bmf.bmfstown.town.TownWandMode;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.util.Mth;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

/**
 * 城镇手册屏幕——宽开大账本，一页一镇，可翻页。
 *
 * <h2>页面模型</h2>
 * 一页 = 一个城镇：左页第一行就是城镇本身（可选中改名/删除），
 * 下面是它的子区域；右页显示详情——不选中任何记录时默认显示
 * 当前城镇的信息（翻到这页就能看到，不用点）。
 *
 * <h2>交互</h2>
 * <ul>
 *   <li>右上角墨字 ✕ 关闭（无框，就是纸面上一枚手写的叉）</li>
 *   <li>重命名/删除对称放在两页下缘中央</li>
 *   <li>左下/右下书页卷角：有上一镇才画左卷角、有下一镇才画右卷角，
 *       弧形弯角贴着纸页角，点击翻页（悬停提亮）</li>
 * </ul>
 */
public class TownHandbookScreen extends Screen {

    private static final ResourceLocation BOOK_BG =
            ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "textures/gui/town_ledger.png");
    private static final int BOOK_W = 256;
    private static final int BOOK_H = 180;

    private static final int TEXT_W = 92;
    private static final int ROW_H = 14;
    private static final int BTN_W = 46;
    private static final int BTN_H = 14;
    /** 卷角大小（弧形弯角的半径）。 */
    private static final int CURL = 14;
    /**
     * 底部按钮行的可用横向范围（v0.17.8）。
     *
     * <h2>为什么不能从 bookX+6 一直排到 bookX+244（用户报障）</h2>
     * 书页左右下角各有一个<b>卷角</b>热区，判定范围是
     * {@code cornerX ± CURL}，即左边 {@code bookX+0 ~ +28}、
     * 右边 {@code bookX+227 ~ +256}。老布局把四个按钮从 +6 铺到 +244，
     * 首尾整块压在卷角上；而 {@code mouseClicked} 里<b>卷角判定在按钮之前</b>，
     * 所以点最左/最右那两个按钮实际触发的是翻页——
     * 用户原话："等级方块和等级建筑有点挡往前翻页"。
     *
     * <p>现在按钮只允许待在两个卷角之间：{@code [+31, +225]}，共 194 像素。
     * 城镇页五枚按钮（纪事/登记方块/建筑/重命名/删除）按文字实测宽度排布，
     * 总宽 ~190 并居中，刚好完整落在这一段里（见 init() 城镇页分支）。
     */
    private static final int BTN_AREA_LEFT_OFF = 31;
    private static final int BTN_AREA_RIGHT_OFF = 225;
    /** 四个按钮并排时每个的宽度与间距：4×44 + 3×5 = 191 ≤ 195。 */
    private static final int BTN_W_TIGHT = 44;
    private static final int BTN_GAP = 5;
    /** 底部按钮行的 y 偏移（相对 bookY）。 */
    private static final int BTN_ROW_Y = 148;
    /**
     * 页码 y 偏移（相对 bookY）。
     *
     * <h2>为什么从底部的 +150 挪到顶部的 +16（v0.17.8 用户报障）</h2>
     * 底部的 +150 与按钮行（{@code 148~162}）同一排，页码被压在按钮下面，
     * 读出来是一团糊字。而底部已经没有第二条空行可放：纸面下缘只到 +165，
     * 按钮行占满 148~162，下面的居民列表占到 146、区块列表占到 152。
     *
     * <p>顶部 +16 是两页之间装订线的上空：左页标题从 {@code lx = +24} 起、
     * 右页预览图从 {@code rx = +140} 起，中间 {@code ~118-138} 这一段
     * 本来就只有折痕，放"1 / 5"这种二十来像素宽的短字正好，
     * 而且书脊上写页码本来就是书的惯例。
     */
    private static final int PAGE_NO_Y = 16;

    private static final int INK = 0x2B2B2B;
    private static final int INK_FADED = 0x6E5B40;
    private static final int INK_HEADER = 0x8A5A2B;
    private static final int BTN_FILL = 0x20805030;
    private static final int BTN_FILL_HOVER = 0x45805030;
    private static final int BTN_EDGE = 0xFF8A5A2B;
    /** 折起的纸角颜色（比纸面更亮，表现翻折面朝光）。 */
    private static final int CURL_FILL = 0xFFFCF5DF;
    private static final int CURL_FILL_HOVER = 0xFFFFF8E8;
    private static final int CURL_SHADOW = 0xFF9A8050;
    private static final int CURL_PAGE_SHADOW = 0x50604830;

    private record Row(String name, String bounds, String targetId, boolean isTown, int kind) {
    }

    private record InkButton(int x, int y, int w, String label, Runnable action,
                             int edge, int text) {
        /** 普通墨色按钮（默认宽度）。 */
        InkButton(int x, int y, String label, Runnable action) {
            this(x, y, BTN_W, label, action, BTN_EDGE, INK);
        }

        /** 指定宽度（窄按钮行用）。 */
        InkButton(int x, int y, int w, String label, Runnable action) {
            this(x, y, w, label, action, BTN_EDGE, INK);
        }

        /** 危险操作按钮（红字红框，比如"永久删除"）。 */
        static InkButton danger(int x, int y, String label, Runnable action) {
            return new InkButton(x, y, BTN_W, label, action, 0xFFC03020, 0xFFD04030);
        }

        /** 危险操作按钮（指定宽度，窄按钮行用）。 */
        static InkButton danger(int x, int y, int w, String label, Runnable action) {
            return new InkButton(x, y, w, label, action, 0xFFC03020, 0xFFD04030);
        }

        /**
         * 可切换按钮（模式选择用）：{@code selected} 时用醒目的高亮色，
         * 并画一条底色条。
         *
         * <p>为什么不做成 {@code ToggleButton}：本屏所有按钮都是<b>无状态的记录</b>，
         * 每帧现算位置和文字（见 {@code rebuildButtons}）。加一个真正持久的
         * 控件反而要处理"状态在控件里还是在会话里"的两份真相。
         * 选中态直接读 {@code BuildingPreviewClient.mode()}，永远只有一个来源。
         */
        static InkButton toggle(int x, int y, int w, String label, boolean selected,
                                Runnable action) {
            return selected
                    ? new InkButton(x, y, w, label, action, 0xFF8A6A20, 0xFFF0D898)
                    : new InkButton(x, y, w, label, action, BTN_EDGE, INK);
        }
    }

    private List<Row> rows = List.of();
    private final List<InkButton> buttons = new ArrayList<>();

    // ---- 居民列表（v0.8.1：城镇页左页，用户定稿）----
    /** 排序列：0=名字 1=职业（跨打开保留，回跳时也是这个状态）。 */
    private static int memberSortCol = 0;
    /** 排序方向：0=升序 1=降序。 */
    private static int memberSortDir = 0;
    private static int memberScroll;
    /** 右页区块列表滚动量（v0.9.1：列表限高可滚，修溢出）。 */
    private static int blockScroll;
    private static final int MEMBER_HEADER_H = 10;
    private static final int MEMBER_ROW_H = 12;
    private static final int MEMBER_VISIBLE = 6;
    private static final int MEMBER_COL_W = 46;
    /** 右页区块列表可见行数（列表区 bookY+100~+148，行高 12，v0.9.1）。 */
    private static final int BLOCK_VISIBLE = 4;
    /** 列表首行 y（渲染时更新，点击判定用）。 */
    private int memberListY;

    // ---- 区块详情页（v0.9.1 不连续选区三级导航：城镇 → 区块 → 功能区） ----
    /** null = 城镇页；"main" = 主区块（0 号外框）；其他 = 追加区块的 UUID 字符串。 */
    private String selectedBlockId;
    /** true = 正在看区块详情页（压在城镇页上的子页，同 zonePage 模式）。 */
    private boolean blockPage;

    // ---- 建筑子页（v0.17.8）----
    /**
     * true = 正在看建筑子页。
     *
     * <h2>为什么建筑要有自己的子页，而不是塞进城镇页的按钮行</h2>
     * 建筑是"一批东西"，玩家需要<b>看见列表、挑一栋、看详情、改名、删除</b>，
     * 和功能区/区块是同一类需求。塞在城镇页意味着按钮行得再长一截，
     * 而底部早就没有横向空间了（两侧是卷角）。开子页与 zonePage/blockPage
     * 完全同款：视觉仍是这本书，只是换一页看。
     */
    private boolean buildingPage;
    /**
     * 打开屏幕时直接进建筑页（一次性，{@link #init()} 里用掉就清）。
     *
     * <p>由 {@link #openForBuildingSession()} 置位。为什么不用
     * "isSessionActive() 就直接进建筑页"：那样玩家在建筑页按「返回」
     * 会被 init() 立刻弹回来，返回键等于坏了。
     */
    private boolean openIntoBuildingPage;
    /** 建筑子页选中的建筑 id（null = 未选）。 */
    private String selectedBuildingId;
    /** 建筑列表首行 y（渲染时更新，点击判定用）。 */
    private int buildingListTop;

    // ---- 居民列表滚动条（v0.8.2：右侧可视滑条，可拖拽；实例态，关屏即清） ----
    /** 正在拖动滚动条滑块。 */
    private boolean memberScrollbarDragging;
    /** 按下点相对滑块顶端的偏移（拖动时保持抓取点不跳）。 */
    private double memberDragGrabOffset;
    /** 当前显示第几个城镇。 */
    private int pageIndex = 0;

    /** 回跳恢复：镇民面板关闭回跳手册时，恢复到离开前的城镇页（-1 = 不恢复）。 */
    public static int restorePageIndex = -1;
    private int selected = -1;
    private int scroll = 0;

    /**
     * 区域管理子页（v0.6）。
     *
     * <p>-1 = 城镇页；≥0 = 正在管理某类区域（值为 {@link TownWandMode} 序号，
     * 只会是 DINING/HOUSING/WORK）。视觉上还是这本书，逻辑上是压在
     * 城镇页上面的一个子页——左页列该城镇该类型的所有区域，
     * 右页显示选中区域的详情。数据来源始终是城镇的三张区域表，
     * 子页只是"换个视图看它们"。
     */
    private int zonePage = -1;
    /** 城镇页右下"区域管理"入口列表的顶行 y（GUI 绝对坐标）。 */
    private int manageTop;

    private boolean renameMode = false;
    private EditBox nameBox;
    /** 删除确认状态：第一次点"删除"只是警告，第二次才真删。 */
    private boolean confirmDelete = false;

    /** 右上角 ✕ 的点击热区（无框，只画字符）。 */
    private int closeX, closeY;

    private int bookX, bookY, lx, rx, listTop;

    public TownHandbookScreen() {
        super(Component.translatable("gui.bmfstown.handbook.title"));
    }

    /** 下次 {@link #init()} 直接落在建筑页（会话中右键空气的出口用）。 */
    public void requestBuildingPage() {
        this.openIntoBuildingPage = true;
    }

    // ==========================================================
    //  生命周期
    // ==========================================================

    @Override
    protected void init() {
        pageIndex = TownHandbookClient.preferredTown(pageIndex);
        TownHandbookClient.screenOpened(this);
        // ⚠ 会话进行中打开手册，必须直接落在建筑页（2026-11-29 用户实测报障）。
        //
        // 出口设计是"对着空气右键 → 打开手册 → 点结束登记 / 切模式"，
        // 但模式按钮只在 buildingPage 为真时才装配。默认落在城镇页的话，
        // 玩家根本看不到「自动 / 加框 / 擦除」，会以为手动编辑压根没做，
        // 只能一直用自动识别（用户原话："我并没有看到在编辑选区的时候哪里有自定义编辑"）。
        //
        // 用一次性开关而不是直接判 isSessionActive()：直接判的话，
        // 玩家在建筑页按「返回」会被 init() 立刻弹回来，返回键等于坏了。
        if (openIntoBuildingPage) {
            openIntoBuildingPage = false;
            buildingPage = true;
            blockPage = false;
            zonePage = -1;
            selected = -1;
            scroll = 0;
            confirmDelete = false;
            renameMode = false;
            nameBox = null;
        }
        if (restorePageIndex >= 0) {
            this.pageIndex = Mth.clamp(restorePageIndex, 0,
                    Math.max(0, TownHandbookClient.towns().size() - 1));
            restorePageIndex = -1; // 用后即清
            rememberCurrentTown();
        }
        bookX = (this.width - BOOK_W) / 2;
        bookY = Math.max(2, (this.height - BOOK_H) / 2);
        lx = bookX + 24;
        rx = bookX + 140;
        listTop = bookY + 84;
        // ✕ 贴着右上纸角内侧
        closeX = bookX + BOOK_W - 24;
        closeY = bookY + 16;

        buttons.clear();
        if (buildingPage) {
            // ---- 建筑子页（v0.17.8）----
            // 左上返回 + 右上「登记建筑」；底部按选择状态给 改名/删除 或 拆除确认。
            buttons.add(new InkButton(lx, bookY + 14,
                    I18n.get("gui.bmfstown.handbook.back"), this::closeBuildingPage));
            if (renameMode) {
                nameBox = new EditBox(this.font, rx, bookY + 100, TEXT_W, 14,
                        Component.translatable("gui.bmfstown.handbook.name_label"));
                String current = selectedTargetName();
                nameBox.setValue(current == null ? "" : current);
                nameBox.setMaxLength(24);
                nameBox.setHint(Component.translatable("gui.bmfstown.handbook.name_hint"));
                addRenderableWidget(nameBox);
                buttons.add(new InkButton(rx, bookY + 124, I18n.get("gui.bmfstown.handbook.ok"), this::confirmRename));
                buttons.add(new InkButton(rx + 52, bookY + 124, I18n.get("gui.bmfstown.handbook.cancel"), this::endRename));
            } else if (confirmDelete) {
                buttons.add(InkButton.danger(bookX + 58, bookY + BTN_ROW_Y,
                        I18n.get("gui.bmfstown.handbook.delete_forever"), this::deleteConfirmed));
                buttons.add(new InkButton(bookX + 152, bookY + BTN_ROW_Y,
                        I18n.get("gui.bmfstown.handbook.delete_cancel"), this::cancelDelete));
            } else if (BuildingPreviewClient.isSessionActive()) {
                // ⚠ 会话进行中：底部整块是编辑操作条，<b>且不画</b>编辑形状/改名/删除。
                // 早先是两组都画，清空/结束在 BTN_ROW_Y 左侧、改名/删除在同一行右侧，
                // 判定区重叠十几像素，点哪个看运气。
                int baseX = bookX + 16;
                int step = BTN_W_TIGHT + BTN_GAP;
                byte mode = BuildingPreviewClient.mode();
                int rowY = bookY + BTN_ROW_Y - 16;
                buttons.add(InkButton.toggle(baseX, rowY,
                        BTN_W_TIGHT, I18n.get("gui.bmfstown.handbook.mode_auto"),
                        mode == ModNetworking.BuildingSessionSyncPayload.MODE_AUTO,
                        () -> switchMode(ModNetworking.BuildingSessionSyncPayload.MODE_AUTO)));
                buttons.add(InkButton.toggle(baseX + step, rowY,
                        BTN_W_TIGHT, I18n.get("gui.bmfstown.handbook.mode_add"),
                        mode == ModNetworking.BuildingSessionSyncPayload.MODE_ADD,
                        () -> switchMode(ModNetworking.BuildingSessionSyncPayload.MODE_ADD)));
                buttons.add(InkButton.toggle(baseX + 2 * step, rowY,
                        BTN_W_TIGHT, I18n.get("gui.bmfstown.handbook.mode_sub"),
                        mode == ModNetworking.BuildingSessionSyncPayload.MODE_SUB,
                        () -> switchMode(ModNetworking.BuildingSessionSyncPayload.MODE_SUB)));
                buttons.add(new InkButton(baseX + 3 * step, rowY,
                        BTN_W_TIGHT, I18n.get("gui.bmfstown.handbook.undo"),
                        this::undoBuilding));
                // 第二行：清空 / 结束登记。都放在这里而不是顶部，
                // 因为它们是"退出这一轮"的动作，跟模式按钮不属于同一层。
                buttons.add(InkButton.danger(baseX, bookY + BTN_ROW_Y,
                        BTN_W_TIGHT, I18n.get("gui.bmfstown.handbook.clear_work"),
                        this::clearBuildingWork));
                buttons.add(new InkButton(baseX + step, bookY + BTN_ROW_Y,
                        BTN_W_TIGHT, I18n.get("gui.bmfstown.handbook.finish"),
                        this::exitBuildingSession));
            } else if (selectedBuildingId != null) {
                // 选中建筑：编辑形状 / 编辑资料 / 删除。
                //
                // ⚠ 这里原来是「重命名」，走 HandbookRenamePayload → renameBuilding()，
                // 那条路径<b>只写 name，不碰 story</b>——于是"事后改描述"根本没有入口
                // （用户两次报障："后续编辑的时候只能改名字"）。
                // 换成「编辑资料」：开同一块命名屏，名字与描述一起改。
                int baseX = bookX + 16;
                int step = BTN_W_TIGHT + BTN_GAP;
                buttons.add(new InkButton(baseX, bookY + BTN_ROW_Y, BTN_W_TIGHT,
                        I18n.get("gui.bmfstown.handbook.edit_shape"), this::beginEditBuildingSession));
                buttons.add(new InkButton(baseX + step, bookY + BTN_ROW_Y, BTN_W_TIGHT,
                        I18n.get("gui.bmfstown.handbook.edit_info"), this::beginEditBuildingInfo));
                buttons.add(InkButton.danger(baseX + 2 * step, bookY + BTN_ROW_Y, BTN_W_TIGHT,
                        I18n.get("gui.bmfstown.handbook.delete"), this::beginDelete));
            } else {
                // 没选中建筑：给两条入口，直接把"用什么方式圈"摆在玩家面前。
                //
                // ⚠ 以前只有一枚「登记建筑」，进去一律是自动识别。
                // 用户报障："选择登记建筑的时候默认还是自动识别"——
                // 山坡错层/墙体太稀的房子自动识别注定失败，玩家得先撞一次失败，
                // 再去别处找切模式的入口（还得开手册才知道有这回事）。
                // 现在「自动识别」和「手动框选」并列，选哪个就是哪个。
                int baseX = bookX + 74;
                int step = BTN_W + BTN_GAP;
                buttons.add(new InkButton(baseX, bookY + BTN_ROW_Y,
                        I18n.get("gui.bmfstown.handbook.building_auto"),
                        () -> beginBuildingSession(ModNetworking.BuildingSessionSyncPayload.MODE_AUTO)));
                buttons.add(new InkButton(baseX + step, bookY + BTN_ROW_Y,
                        I18n.get("gui.bmfstown.handbook.building_box"),
                        () -> beginBuildingSession(ModNetworking.BuildingSessionSyncPayload.MODE_ADD)));
            }
            rebuildRows();
            return;
        }
        if (blockPage && zonePage < 0) {
            // ---- 区块详情页：左上角返回（回城镇页）----
            buttons.add(new InkButton(lx, bookY + 14,
                    I18n.get("gui.bmfstown.handbook.back"), this::closeBlockPage));
            if (renameMode) {
                nameBox = new EditBox(this.font, rx, bookY + 100, TEXT_W, 14,
                        Component.translatable("gui.bmfstown.handbook.name_label"));
                String current = selectedTargetName();
                nameBox.setValue(current == null ? "" : current);
                nameBox.setMaxLength(24);
                nameBox.setHint(Component.translatable("gui.bmfstown.handbook.name_hint"));
                addRenderableWidget(nameBox);
                buttons.add(new InkButton(rx, bookY + 124, I18n.get("gui.bmfstown.handbook.ok"), this::confirmRename));
                buttons.add(new InkButton(rx + 52, bookY + 124, I18n.get("gui.bmfstown.handbook.cancel"), this::endRename));
            } else if (confirmDelete) {
                buttons.add(InkButton.danger(bookX + 58, bookY + 148, I18n.get("gui.bmfstown.handbook.delete_forever"), this::deleteConfirmed));
                buttons.add(new InkButton(bookX + 152, bookY + 148, I18n.get("gui.bmfstown.handbook.delete_cancel"), this::cancelDelete));
            } else if (selectedBlockId != null && !selectedBlockId.equals("main")) {
                // 主区块（0 号外框）不可改名/删除——它就是城镇本体。
                // 同样不可改范围：那是"整座镇搬个地方"，不是一笔勾选能干的活。
                buttons.add(new InkButton(bookX + 52, bookY + 148,
                        I18n.get("gui.bmfstown.handbook.zone_resize"), this::beginResizeZone));
                buttons.add(new InkButton(bookX + 110, bookY + 148,
                        I18n.get("gui.bmfstown.handbook.rename"), this::beginRename));
                buttons.add(new InkButton(bookX + 168, bookY + 148,
                        I18n.get("gui.bmfstown.handbook.delete"), this::beginDelete));
            }
            rebuildRows();
            return;
        }
        if (zonePage >= 0) {
            // ---- 区域管理子页：左上角返回按钮（压在城镇页上的"后退"） ----
            buttons.add(new InkButton(lx, bookY + 14,
                    I18n.get("gui.bmfstown.handbook.back"), this::closeZonePage));
            if (renameMode) {
                nameBox = new EditBox(this.font, rx, bookY + 100, TEXT_W, 14,
                        Component.translatable("gui.bmfstown.handbook.name_label"));
                String current = selectedTargetName();
                nameBox.setValue(current == null ? "" : current);
                nameBox.setMaxLength(24);
                nameBox.setHint(Component.translatable("gui.bmfstown.handbook.name_hint"));
                addRenderableWidget(nameBox);
                buttons.add(new InkButton(rx, bookY + 124, I18n.get("gui.bmfstown.handbook.ok"), this::confirmRename));
                buttons.add(new InkButton(rx + 52, bookY + 124, I18n.get("gui.bmfstown.handbook.cancel"), this::endRename));
            } else if (confirmDelete) {
                buttons.add(InkButton.danger(bookX + 58, bookY + 148, I18n.get("gui.bmfstown.handbook.delete_forever"), this::deleteConfirmed));
                buttons.add(new InkButton(bookX + 152, bookY + 148, I18n.get("gui.bmfstown.handbook.delete_cancel"), this::cancelDelete));
            } else if (selected >= 0 && selected < rows.size()) {
                // 子页里没选中区域时不给改名/删除——currentTarget 会退回城镇本身，
                // 那样"在区域页里改了城镇名"太容易误操作
                buttons.add(new InkButton(bookX + 52, bookY + 148,
                        I18n.get("gui.bmfstown.handbook.zone_resize"), this::beginResizeZone));
                buttons.add(new InkButton(bookX + 110, bookY + 148,
                        I18n.get("gui.bmfstown.handbook.rename"), this::beginRename));
                buttons.add(new InkButton(bookX + 168, bookY + 148,
                        I18n.get("gui.bmfstown.handbook.delete"), this::beginDelete));
            }
            rebuildRows();
            return;
        }
        if (renameMode) {
            // 右页上方是预览图，改名输入区放到预览图下面
            nameBox = new EditBox(this.font, rx, bookY + 100, TEXT_W, 14,
                    Component.translatable("gui.bmfstown.handbook.name_label"));
            String current = selectedTargetName();
            nameBox.setValue(current == null ? "" : current);
            nameBox.setMaxLength(24);
            nameBox.setHint(Component.translatable("gui.bmfstown.handbook.name_hint"));
            addRenderableWidget(nameBox);
            buttons.add(new InkButton(rx, bookY + 124, I18n.get("gui.bmfstown.handbook.ok"), this::confirmRename));
            buttons.add(new InkButton(rx + 52, bookY + 124, I18n.get("gui.bmfstown.handbook.cancel"), this::endRename));
        } else if (confirmDelete) {
            // 删除确认：真删的按钮红色醒目，旁边给个后悔药
            buttons.add(InkButton.danger(bookX + 58, bookY + 148, "永久删除", this::deleteConfirmed));
            buttons.add(new InkButton(bookX + 152, bookY + 148, I18n.get("gui.bmfstown.handbook.delete_cancel"), this::cancelDelete));
        } else {
            // ⚠ 城镇页的行列表是空的（rebuildRows 只填区域/区块子页）——
            // 目标必须走 currentTarget() 的层级回退（返回城镇本体 T:），不能查 rows
            Row target = currentTarget();
            boolean isTownTarget = target != null && target.targetId().startsWith("T:");
            if (isTownTarget) {
                String diplomacy = DiplomacyScreen.tr("title").getString();
                String selection = DiplomacyScreen.tr("choose_town").getString();
                int dw = font.width(diplomacy) + 10;
                int sw = font.width(selection) + 10;
                int navX = bookX + (BOOK_W - dw - sw - 8) / 2;
                buttons.add(new InkButton(navX, bookY + 163, dw, diplomacy, this::openDiplomacy));
                buttons.add(new InkButton(navX + dw + 8, bookY + 163, sw, selection, this::chooseTown));
                // 城镇本体：五个按钮，全部待在两个卷角之间（见 BTN_AREA_* 注释）。
                //
                // ⚠ 宽度按<b>文字实际宽度</b>算，不再硬压成 33px：老布局把
                // 「登记方块」压到 33px，而四个汉字要 36px，drawInkButton 会裁成
                // 「登记方」。现在每枚 = 文字宽 + 8，
                // 下限 32（两字按钮），五枚总宽 ~190，仍落在 [+31,+225] 内并居中，
                // 既完整显示又不会压到左右卷角/翻页区。
                String[] labels = {
                        "★纪事",
                        I18n.get("gui.bmfstown.handbook.register"),
                        I18n.get("gui.bmfstown.handbook.buildings"),
                        I18n.get("gui.bmfstown.handbook.rename"),
                        I18n.get("gui.bmfstown.handbook.delete")};
                int gap = 3;
                int[] widths = new int[labels.length];
                int total = gap * (labels.length - 1);
                for (int i = 0; i < labels.length; i++) {
                    widths[i] = Math.max(32, this.font.width(labels[i]) + 8);
                    total += widths[i];
                }
                int areaW = BTN_AREA_RIGHT_OFF - BTN_AREA_LEFT_OFF;
                int x = bookX + BTN_AREA_LEFT_OFF + Math.max(0, (areaW - total) / 2);
                buttons.add(new InkButton(x, bookY + BTN_ROW_Y, widths[0],
                        labels[0], this::openChronicle, 0xFF8A6A20, 0xFF6A3E10));
                x += widths[0] + gap;
                buttons.add(new InkButton(x, bookY + BTN_ROW_Y, widths[1],
                        labels[1], this::beginRegisterSession));
                x += widths[1] + gap;
                buttons.add(new InkButton(x, bookY + BTN_ROW_Y, widths[2],
                        labels[2], this::openBuildingPage));
                x += widths[2] + gap;
                buttons.add(new InkButton(x, bookY + BTN_ROW_Y, widths[3],
                        labels[3], this::beginRename));
                x += widths[3] + gap;
                buttons.add(new InkButton(x, bookY + BTN_ROW_Y, widths[4],
                        labels[4], this::beginDelete));
            } else {
                buttons.add(new InkButton(bookX + 58, bookY + 148, I18n.get("gui.bmfstown.handbook.rename"), this::beginRename));
                buttons.add(new InkButton(bookX + 152, bookY + 148, I18n.get("gui.bmfstown.handbook.delete"), this::beginDelete));
            }
        }
        rebuildRows();
    }

    @Override
    public void onClose() {
        TownHandbookClient.screenClosed();
        super.onClose();
    }

    void refresh() {
        if (pageIndex >= TownHandbookClient.towns().size()) {
            pageIndex = Math.max(0, TownHandbookClient.towns().size() - 1);
        }
        // 服务端推来新数据 = 一次删除/改名已落地，确认状态必须复位，
        // 否则按钮停在"永久删除"，容易连删下一个领地。
        // 注意：按钮是在 init() 里生成的，光改状态不够，必须重建控件。
        confirmDelete = false;
        renameMode = false;
        nameBox = null;
        this.clearWidgets();
        this.init();
    }

    // ==========================================================
    //  行数据（一页 = 一个城镇；第一行 = 城镇本身）
    // ==========================================================

    private TownHandbookClient.TownView currentTown() {
        List<TownHandbookClient.TownView> towns = TownHandbookClient.towns();
        if (pageIndex < 0 || pageIndex >= towns.size()) {
            return null;
        }
        return towns.get(pageIndex);
    }

    /** 功能区是否属于当前选中的区块（"main" = 0 号主区块，归属为 null）。 */
    private boolean parentMatches(TownHandbookClient.ZoneView zone) {
        if ("main".equals(selectedBlockId)) {
            return zone.parentBlock() == null || zone.parentBlock().isEmpty();
        }
        return selectedBlockId != null && selectedBlockId.equals(zone.parentBlock());
    }

    private void rebuildRows() {
        List<Row> list = new ArrayList<>();
        TownHandbookClient.TownView town = currentTown();
        if (town != null && zonePage >= 0) {
            // 功能区子页：只列**当前区块**、当前类型的功能区
            for (TownHandbookClient.ZoneView zone : town.zones()) {
                if (zone.kind() != zonePage || !parentMatches(zone)) {
                    continue;
                }
                list.add(new Row(zone.name(),
                        fmt(zone.min()) + "~" + fmt(zone.max()),
                        "Z:" + zone.id(), false, zone.kind()));
            }
        } else if (town != null && buildingPage) {
            // 建筑子页：行 = 该城镇登记的全部建筑。
            // 第二列放"尺寸 + 格数"——玩家要靠它认出是哪栋楼（同一排房子长得一样）
            for (TownHandbookClient.BuildingView b : town.buildings()) {
                list.add(new Row(b.name(), b.size() + " · " + b.cells() + " 格",
                        "G:" + b.id(), false, -2));
            }
        } else if (town != null && blockPage) {
            // 区块详情：行 = 区块列表（主区域 + 追加区块）
            list.add(new Row(I18n.get("gui.bmfstown.handbook.block_main"),
                    fmt(town.min()) + "~" + fmt(town.max()), "B:main", false, -1));
            for (TownHandbookClient.ZoneView block : town.blocks()) {
                list.add(new Row(block.name(),
                        fmt(block.min()) + "~" + fmt(block.max()),
                        "B:" + block.id(), false, -1));
            }
        }
        this.rows = list;
        if (selected >= rows.size()) {
            selected = rows.isEmpty() ? -1 : rows.size() - 1;
        }
        clampScroll();
    }

    /**
     * 当前操作目标：选中了子区域就是它；否则按页面层级回退——
     * 区块详情页回退到当前区块（B:），城镇页才回退到城镇本身（T:）。
     *
     * <p>⚠ 层级隔离是铁律（用户定稿）：区块页的删除/改名<b>绝不</b>落回城镇目标，
     * 否则"删区块"会变成"删整个城镇"（v0.9.1 实测事故）。
     */
    private Row currentTarget() {
        TownHandbookClient.TownView town = currentTown();
        if (town == null) {
            return null;
        }
        if (buildingPage) {
            // 建筑子页的目标只能是"选中的那栋建筑"。
            // ⚠ 绝不回退到城镇本体：在建筑页点"删除"却删掉整个镇
            // 是 v0.9.1 区块页已经踩过一次的事故，层级隔离是铁律。
            if (selectedBuildingId == null) {
                return null;
            }
            for (TownHandbookClient.BuildingView b : town.buildings()) {
                if (b.id().toString().equals(selectedBuildingId)) {
                    return new Row(b.name(), b.size(), "G:" + b.id(), false, -2);
                }
            }
            return null; // 建筑刚被删：等下一次同步
        }
        if (selected >= 0 && selected < rows.size()) {
            return rows.get(selected);
        }
        if (blockPage) {
            // 主区块（0 号外框）= 城镇本体，不可改名/删除：不返回任何目标
            if (selectedBlockId == null || "main".equals(selectedBlockId)) {
                return null;
            }
            for (TownHandbookClient.ZoneView b : town.blocks()) {
                if (b.id().toString().equals(selectedBlockId)) {
                    return new Row(b.name(), fmt(b.min()) + "~" + fmt(b.max()),
                            "B:" + selectedBlockId, false, -1);
                }
            }
            return null; // 区块刚被删：无目标
        }
        return new Row(town.name(), fmt(town.min()) + "~" + fmt(town.max()),
                "T:" + town.id(), true, 0);
    }

    private static String fmt(net.minecraft.core.BlockPos p) {
        return p.getX() + "," + p.getY() + "," + p.getZ();
    }

    private String fit(String text) {
        return this.font.plainSubstrByWidth(text, TEXT_W);
    }

    private String selectedTargetId() {
        Row row = currentTarget();
        return row == null ? null : row.targetId();
    }

    private String selectedTargetName() {
        Row row = currentTarget();
        return row == null ? null : row.name();
    }

    private int visibleRows() {
        return Math.max(1, (bookY + 140 - listTop) / ROW_H);
    }

    private void clampScroll() {
        int maxScroll = Math.max(0, rows.size() - visibleRows());
        if (scroll > maxScroll) {
            scroll = maxScroll;
        }
        if (scroll < 0) {
            scroll = 0;
        }
        if (selected >= 0) {
            if (selected < scroll) {
                scroll = selected;
            } else if (selected >= scroll + visibleRows()) {
                scroll = selected - visibleRows() + 1;
            }
        }
    }

    // ==========================================================
    //  翻页
    // ==========================================================

    private boolean hasPrev() {
        return pageIndex > 0;
    }

    private void rememberCurrentTown() {
        var town = currentTown();
        if (town != null) TownHandbookClient.rememberTown(town.id());
    }

    private void chooseTown() {
        var town = currentTown();
        if (town == null || minecraft == null) return;
        TownHandbookClient.screenClosed();
        minecraft.setScreen(new HandbookTownSelection(town.id(), selectedTown -> {
            if (selectedTown != null) TownHandbookClient.rememberTown(selectedTown.id());
            minecraft.setScreen(new TownHandbookScreen());
        }));
    }

    private void openDiplomacy() {
        var town = currentTown();
        if (town == null || minecraft == null) return;
        TownHandbookClient.rememberTown(town.id());
        TownHandbookClient.screenClosed();
        minecraft.setScreen(new DiplomacyScreen(town));
    }

    private boolean hasNext() {
        return pageIndex < TownHandbookClient.towns().size() - 1;
    }

    private void flip(int delta) {
        pageIndex = Math.max(0, Math.min(TownHandbookClient.towns().size() - 1,
                pageIndex + delta));
        rememberCurrentTown();
        zonePage = -1; // 换城镇 = 整页翻过去，子页与区块页跟着合上
        blockPage = false;
        selectedBlockId = null;
        buildingPage = false;      // 建筑子页同理：换镇后选中态没有意义
        selectedBuildingId = null;
        selected = -1;
        scroll = 0;
        renameMode = false;
        confirmDelete = false;
        nameBox = null;
        this.clearWidgets();
        this.init();
    }

    // ==========================================================
    //  区域管理子页的开合
    // ==========================================================

    /** 从城镇页右下列表点进来：打开某类区域的管理子页。 */
    private void openZonePage(int kind) {
        this.zonePage = kind;
        this.selected = -1;
        this.scroll = 0;
        this.confirmDelete = false;
        this.renameMode = false;
        this.clearWidgets();
        this.init();
    }

    /**
     * 打开建筑子页（v0.17.8）。
     *
     * <p>与 {@link #openZonePage} 同款：清空选择态再重建控件，
     * 避免上一次子页的选中索引泄漏到这一页（索引含义完全不同）。
     */
    private void openBuildingPage() {
        this.buildingPage = true;
        this.blockPage = false;
        this.zonePage = -1;
        this.selectedBuildingId = null;
        this.selected = -1;
        this.scroll = 0;
        this.confirmDelete = false;
        this.renameMode = false;
        this.nameBox = null;
        this.clearWidgets();
        this.init();
    }

    /**
     * 打开当前城镇的纪事屏。
     *
     * <p>把当前页码记进 {@link #restorePageIndex}：纪事屏关闭时会新建手册并
     * 回到这一页。这里先清掉 {@code openScreen}——纪事打开期间服务端的
     * 手册同步不该再往一个已经退出的屏上刷新。
     */
    private void openChronicle() {
        TownHandbookClient.TownView town = currentTown();
        if (town == null || this.minecraft == null) {
            return;
        }
        restorePageIndex = this.pageIndex;
        TownHandbookClient.screenClosed();
        this.minecraft.setScreen(new ChronicleScreen(
                town.id(), town.name(), this.pageIndex, true));
    }

    /** 从建筑子页返回城镇页。 */
    private void closeBuildingPage() {
        this.buildingPage = false;
        this.selectedBuildingId = null;
        this.selected = -1;
        this.scroll = 0;
        this.confirmDelete = false;
        this.renameMode = false;
        this.nameBox = null;
        this.clearWidgets();
        this.init();
    }

    /** 返回上一层：功能区子页回区块详情，区块详情回城镇页。 */
    private void closeZonePage() {
        this.zonePage = -1;
        this.selected = -1;
        this.scroll = 0;
        this.confirmDelete = false;
        this.renameMode = false;
        this.clearWidgets();
        this.init();
    }

    /** 从区块详情返回城镇页。 */
    private void closeBlockPage() {
        this.blockPage = false;
        this.selectedBlockId = null;
        this.zonePage = -1;
        this.selected = -1;
        this.scroll = 0;
        this.confirmDelete = false;
        this.renameMode = false;
        this.clearWidgets();
        this.init();
    }

    // ==========================================================
    //  操作
    // ==========================================================

    /**
     * 「改范围」：进世界重新框两个角，把选中的功能区 / 追加区块的范围整体换掉。
     *
     * <h2>为什么只有一个按钮、三个动作</h2>
     * 形状是 AABB 两个角，能改的就是"这两个角在哪"。所以这里<b>不做</b>
     * 加框/擦除——那需要把一条记录变成多个盒子的集合，
     * 而 {@code zone.contains()} 的下游消费者（居民觅食、职业岗位、酒馆菜单板）
     * 全都要跟着改。用户明确表态先不要那个复杂度。
     *
     * <p>交互与「增加选区」完全一致（进世界、空手点两下），
     * 差别只在服务端确认时写回旧记录而不是新建。
     */
    private void beginResizeZone() {
        TownHandbookClient.TownView town = currentTown();
        if (town == null) {
            return;
        }
        String id = selectedTargetId();
        if (id == null || !(id.startsWith("Z:") || id.startsWith("B:"))) {
            return;
        }
        ModNetworking.sendToServer(new ModNetworking.HandbookResizeZonePayload(
                town.id().toString(), id));
        onClose();
    }

    private void beginRename() {
        if (selectedTargetId() == null) {
            return;
        }
        renameMode = true;
        confirmDelete = false;
        this.clearWidgets();
        this.init();
    }

    /**
     * 「登记方块」：关手册进世界，在城镇范围内右键箱子/工作台登记。
     * 会话由服务端管理；再点按钮或收起手册结束。
     */
    private void beginRegisterSession() {
        Row target = currentTarget();
        if (target == null || !target.targetId().startsWith("T:")) {
            return;
        }
        ModNetworking.sendToServer(new ModNetworking.HandbookRegisterSessionPayload(
                target.targetId().substring(2)));
        onClose();
    }

    /**
     * 「登记建筑」：关手册进世界，右键屋里任意一格让算法自动框出整栋楼。
     * 与「登记方块」同一套会话心智，服务端负责互斥。
     *
     * <p>⚠ 目标城镇必须<b>直接取当前页的城镇</b>，不能走 {@code currentTarget()}：
     * 这个按钮现在住在建筑子页里，而建筑子页的 currentTarget 在"没选中建筑"时
     * 故意返回 null（为了不把删除落到城镇上）——那样点「登记建筑」就永远打不开。
     */
    private void beginBuildingSession() {
        beginBuildingSession(ModNetworking.BuildingSessionSyncPayload.MODE_AUTO);
    }

    /**
     * 开启建筑登记会话，并指定起始模式。
     *
     * <p>「自动识别」与「手动框选」是两个入口而不是一个入口加一个开关：
     * 玩家心里想的是"这栋我要自己框"还是"让识别试试"，那是<b>两个决定</b>，
     * 不是同一个决定的两个参数。分开摆，选哪个就是哪个。
     */
    private void beginBuildingSession(byte startMode) {
        TownHandbookClient.TownView town = currentTown();
        if (town == null) {
            return;
        }
        ModNetworking.sendToServer(new ModNetworking.BuildingTogglePayload(
                town.id().toString(), startMode));
        onClose();
    }

    /**
     * 「编辑资料」：改名字和描述，<b>不动形状</b>。
     *
     * <h2>为什么不直接开命名屏</h2>
     * 客户端不知道这栋楼现在写了什么描述（描述是按需拉的，可能没拉过，
     * 拉到的也可能是改之前的旧值）。所以先向服务端要一次原值，
     * 回包到了再由 {@code TownHandbookClient.openBuildingProfile} 开屏。
     * 开出来就是齐的，不会出现"玩家开始打字、值才填进来"。
     *
     * <p>这与「编辑形状」是两条独立的路：那条会开会话、进世界框方块，
     * 这条只改两个文本框。混在一起会让"改个错字"也进世界走一圈。
     */
    private void beginEditBuildingInfo() {
        if (selectedBuildingId == null) {
            return;
        }
        TownHandbookClient.requestBuildingProfile(selectedBuildingId);
    }

    /**
     * 「编辑形状」：把选中的已有建筑载入会话，进世界改。
     *
     * <p>它和「登记建筑」的区别<b>只在服务端</b>（会话带 editingId +
     * 初始工作集 = 旧形状）。客户端这一侧的动作完全一样：发个包、关手册、
     * 让玩家去世界里框。所以界面上两个按钮看起来是同一种交互，
     * 这是对的——玩家不需要理解"新建"和"编辑"在内部是两条分支。
     */
    private void beginEditBuildingSession() {
        TownHandbookClient.TownView town = currentTown();
        if (town == null || selectedBuildingId == null) {
            return;
        }
        ModNetworking.sendToServer(new ModNetworking.BuildingEditStartPayload(
                town.id().toString(), selectedBuildingId));
        onClose();
    }

    /**
     * 切编辑模式：<b>只发请求</b>，本地状态等服务端同步回来。
     *
     * <p>这里刻意不 {@code BuildingPreviewClient.setLocalMode(...)}：
     * 模式决定"世界里右键干什么"，必须只有一个权威。客户端自己先改的话，
     * 丢一个包就会出现"面板说在擦、实际还在加"，玩家会反复擦十次都没反应，
     * 然后彻底不信任这个功能。
     */
    private void switchMode(byte mode) {
        ModNetworking.sendToServer(new ModNetworking.BuildingModePayload(mode));
        // 面板要立刻有反应，否则玩家会以为没点中。refresh 重算按钮高亮，
        // 真正的高亮状态仍以服务端同步回来的 mode 为准（下一次 refresh 覆盖）。
        this.refresh();
    }

    /** 撤销最后一条操作（面板里每条也能单独点掉，见操作列表区）。 */
    private void undoBuilding() {
        ModNetworking.sendToServer(new ModNetworking.BuildingUndoPayload(-1));
    }

    /** 单独删掉第 {@code index} 条操作。 */
    private void undoBuildingAt(int index) {
        ModNetworking.sendToServer(new ModNetworking.BuildingUndoPayload(index));
    }

    /** 清空工作集（从一次大失误里退出来的出口）。 */
    private void clearBuildingWork() {
        ModNetworking.sendToServer(new ModNetworking.BuildingClearPayload());
    }

    /** 结束登记会话（显式出口，与"切走物品"等价）。 */
    private void exitBuildingSession() {
        ModNetworking.sendToServer(new ModNetworking.BuildingScanPayload(
                0L, ModNetworking.BuildingScanPayload.ACTION_EXIT, (byte) -1));
        onClose();
    }

    private void endRename() {
        renameMode = false;
        nameBox = null;
        this.clearWidgets();
        this.init();
    }

    private void confirmRename() {
        String id = selectedTargetId();
        String name = nameBox == null ? "" : nameBox.getValue().trim();
        if (id != null && !name.isEmpty()) {
            ModNetworking.sendToServer(new ModNetworking.HandbookRenamePayload(id, name));
        }
        endRename();
    }

    private void deleteSelected() {
        // 已废弃直接删除：改为两段确认（beginDelete / deleteConfirmed）
    }

    /** 第一次点"删除"：只进确认模式，不真删。 */
    private void beginDelete() {
        if (selectedTargetId() == null) {
            return;
        }
        confirmDelete = true;
        this.clearWidgets();
        this.init();
    }

    /** 后悔了。 */
    private void cancelDelete() {
        confirmDelete = false;
        this.clearWidgets();
        this.init();
    }

    /** 第二次确认：真的删了。删区块则回上一级（城镇页，用户定稿）。 */
    private void deleteConfirmed() {
        String id = selectedTargetId();
        confirmDelete = false;
        if (id != null) {
            ModNetworking.sendToServer(new ModNetworking.HandbookDeletePayload(id));
            selected = -1;
            if (id.startsWith("B:")) {
                // 删的是区块：无论服务端结果如何都退回城镇页
                // （失败场景 = 区块下还有功能区，服务端会提示，列表不变）
                this.blockPage = false;
                this.selectedBlockId = null;
            }
            if (id.startsWith("G:")) {
                // 删的是建筑：清掉选中，否则按钮停在"改名/删除"但点下去没目标
                this.selectedBuildingId = null;
            }
            this.clearWidgets();
            this.init();
        }
    }

    // ==========================================================
    //  渲染
    // ==========================================================

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fillGradient(0, 0, this.width, this.height, 0x90101418, 0x90101418);

        graphics.blit(BOOK_BG, bookX, bookY, 0, 0, BOOK_W, BOOK_H, BOOK_W, BOOK_H);

        TownHandbookClient.TownView town = currentTown();
        if (town != null) {
            if (buildingPage) {
                renderBuildingPage(graphics, town, mouseX, mouseY);
            } else if (zonePage >= 0) {
                renderZonePage(graphics, town, mouseX, mouseY);
            } else if (blockPage) {
                renderBlockPage(graphics, town, mouseX, mouseY);
            } else {
                renderTownPage(graphics, town, mouseX, mouseY);
            }
        } else {
            graphics.drawWordWrap(this.font, Component.translatable(
                    "gui.bmfstown.handbook.empty"),
                    lx, bookY + 26, TEXT_W, INK_FADED);
        }

        for (InkButton btn : buttons) {
            drawInkButton(graphics, btn.x(), btn.y(), btn.w(), btn.label(), mouseX, mouseY,
                    btn.edge(), btn.text());
        }

        // 右上角 ✕：只有字符本身，无框；悬停变红提示
        boolean closeHover = isOverClose(mouseX, mouseY);
        graphics.drawString(this.font, "✕", closeX, closeY,
                closeHover ? 0xA03030 : INK_FADED, false);

        // 书页卷角（贴纸页角；有上/下页才画对应侧）
        // 纸页范围 y: bookY+14 ~ bookY+164；卷角底行必须与纸底边重合
        if (hasPrev()) {
            drawPageCurl(graphics, bookX + 14, bookY + BOOK_H - 29, true, mouseX, mouseY);
        }
        if (hasNext()) {
            drawPageCurl(graphics, bookX + BOOK_W - 15, bookY + BOOK_H - 29, false, mouseX, mouseY);
        }

        super.render(graphics, mouseX, mouseY, partialTick);
    }

    /**
     * 一页 = 一个城镇。左页：城镇信息 + 子区域目录；
     * 右页：留白（选中子区域时才显示它的详情），为后续功能预留。
     */
    private void renderTownPage(GuiGraphics graphics, TownHandbookClient.TownView town,
                                int mouseX, int mouseY) {
        // ---- 左页：城镇信息（常驻）----
        graphics.drawString(this.font, fit("■ " + town.name()), lx, bookY + 16, INK, false);
        graphics.drawString(this.font, I18n.get("gui.bmfstown.handbook.owner", town.owner()), lx, bookY + 30, INK_FADED, false);
        graphics.drawString(this.font, I18n.get("gui.bmfstown.handbook.dimension", shortDim(town.dimension())),
                lx, bookY + 40, INK_FADED, false);
        graphics.drawWordWrap(this.font,
                Component.literal(I18n.get("gui.bmfstown.handbook.range",
                        fmt(town.min()), fmt(town.max()))),
                lx, bookY + 50, TEXT_W, INK_FADED);

        // ---- 左页居民列表（用户定稿：城镇页左页只放居民列表）----
        if (!confirmDelete && !renameMode) {
            drawMemberList(graphics, town, mouseX, mouseY);
        }

        // 页码：v0.17.8 挪到顶部装订线上空（原来和按钮同排 +150，被按钮压住）。
        graphics.drawCenteredString(this.font, (pageIndex + 1) + " / "
                + TownHandbookClient.towns().size(), bookX + BOOK_W / 2, bookY + PAGE_NO_Y, INK_FADED);

        // ---- 右页：领地预览图（上）+ 改名模式 / 区域详情（下）----
        TownPreviewStore.Preview preview = TownPreviewStore.preview(town.id());
        if (preview != null) {
            // 等比例绘制：宽固定，高按图的比例
            int w = TownPreviewStore.DRAW_WIDTH;
            int h = Math.max(1, (int) Math.round((double) w * preview.height() / preview.width()));
            graphics.blit(preview.texture(), rx, bookY + 16, w, h,
                    0.0F, 0.0F, preview.width(), preview.height(),
                    preview.width(), preview.height());
        } else {
            graphics.drawString(this.font, I18n.get("gui.bmfstown.handbook.no_preview"), rx, bookY + 20, INK_FADED, false);
        }

        // ---- 右页：区块列表（v0.9.1 三级导航——点击进区块详情） ----
        // 原来的"区域管理"入口挪进区块详情页：功能区现在归属于区块。
        // 最后一行是"＋增加选区"：发 payload 并关手册进世界选点。
        if (!confirmDelete && !renameMode) {
            drawBlockListPage(graphics, mouseX, mouseY);
        }

        // ---- 右页：删除确认警告（红色，仿原版删存档的口气）----
        if (confirmDelete) {
            String target = selectedTargetName();
            graphics.drawWordWrap(this.font, Component.literal(
                            I18n.get("gui.bmfstown.handbook.delete_warn1",
                                    target == null ? "?" : target)),
                    rx, bookY + 88, TEXT_W, 0xFFC03020);
            graphics.drawWordWrap(this.font, Component.literal(
                            I18n.get("gui.bmfstown.handbook.delete_warn2")),
                    rx, bookY + 106, TEXT_W, 0xFFC03020);
            graphics.drawWordWrap(this.font, Component.literal(
                            I18n.get("gui.bmfstown.handbook.delete_warn3")),
                    rx, bookY + 124, TEXT_W, INK_FADED);
            return;
        }

        if (renameMode) {
            graphics.drawString(this.font, I18n.get("gui.bmfstown.handbook.rename_header"), rx, bookY + 84, INK_HEADER, false);
            if (currentTarget() != null) {
                graphics.drawString(this.font, fit(I18n.get("gui.bmfstown.handbook.rename_original", selectedTargetName())),
                        rx, bookY + 96, INK_FADED, false);
            }
            return; // EditBox 由 super.render() 画
        }
        // 城镇页右页：预览图 + 区域管理入口，不再显示"选中子区域"详情——
        // 子区域的选择和详情都在对应的管理子页里进行。
    }

    /** 按当前表头排序状态返回排序后的居民副本。 */
    private java.util.List<TownHandbookClient.MemberView> sortedMembers(
            TownHandbookClient.TownView town) {
        java.util.List<TownHandbookClient.MemberView> list =
                new java.util.ArrayList<>(town.members());
        list.sort((a, b) -> {
            int cmp;
            if (memberSortCol == 0) {
                cmp = a.name().compareToIgnoreCase(b.name());
            } else {
                cmp = I18n.get("profession.bmfstown." + a.professionId())
                        .compareToIgnoreCase(I18n.get("profession.bmfstown." + b.professionId()));
            }
            return memberSortDir == 0 ? cmp : -cmp;
        });
        return list;
    }

    /** 居民列表：表头（名字/职业，点击排序带箭头）+ 滚动行（点击开面板）。 */
    private void drawMemberList(GuiGraphics graphics, TownHandbookClient.TownView town,
                                int mouseX, int mouseY) {
        var list = sortedMembers(town);
        int headerY = bookY + 64;
        this.memberListY = headerY + MEMBER_HEADER_H;

        for (int col = 0; col < 2; col++) {
            int cx = lx + col * MEMBER_COL_W;
            boolean hov = mouseX >= cx && mouseX < cx + MEMBER_COL_W - 2
                    && mouseY >= headerY && mouseY < headerY + MEMBER_HEADER_H;
            graphics.fill(cx, headerY, cx + MEMBER_COL_W - 2, headerY + MEMBER_HEADER_H,
                    hov ? 0xFFDCCEA6 : 0xFFEDE2C2);
            String label = I18n.get(col == 0
                    ? "gui.bmfstown.handbook.member_name"
                    : "gui.bmfstown.handbook.member_prof");
            if (memberSortCol == col) {
                label += memberSortDir == 0 ? " ▲" : " ▼";
            }
            graphics.drawString(this.font, label, cx + 2, headerY + 2, INK_HEADER, false);
        }

        int max = Math.max(0, list.size() - MEMBER_VISIBLE);
        this.memberScroll = Mth.clamp(this.memberScroll, 0, max);
        for (int v = 0; v < MEMBER_VISIBLE; v++) {
            int idx = this.memberScroll + v;
            if (idx >= list.size()) {
                break;
            }
            var m = list.get(idx);
            int ry = this.memberListY + v * MEMBER_ROW_H;
            if (mouseX >= lx && mouseX < lx + TEXT_W && mouseY >= ry && mouseY < ry + MEMBER_ROW_H) {
                graphics.fill(lx, ry, lx + TEXT_W, ry + MEMBER_ROW_H, 0x30A08050);
            }
            graphics.drawString(this.font,
                    this.font.plainSubstrByWidth(m.name(), MEMBER_COL_W - 5),
                    lx + 1, ry + 2, INK, false);
            graphics.drawString(this.font,
                    this.font.plainSubstrByWidth(I18n.get("profession.bmfstown." + m.professionId()),
                            MEMBER_COL_W - 5),
                    lx + MEMBER_COL_W + 1, ry + 2, INK_FADED, false);
        }

        drawMemberScrollbar(graphics, list.size(), max, mouseX, mouseY);
    }

    // ---- 城镇页右页：区块列表（v0.9.1 三级导航）----

    /** 区块列表行：[0]=主区域，[1..]=追加区块，[-1]=增加选区行。 */
    private int blockListTop;

    /** 右页区块列表：主区域 + 追加区块 + "＋增加选区"行（点击进详情/发起选点）。 */
    private void drawBlockListPage(GuiGraphics graphics, int mouseX, int mouseY) {
        TownHandbookClient.TownView town = currentTown();
        if (town == null) {
            return;
        }
        // 表头：左"区块列表"，右"＋增加选区"按钮（用户定稿：按钮固定在表头旁，
        // 不随列表滚动；单个加号）
        int headerY = bookY + 88;
        graphics.fill(rx - 4, headerY - 2, rx + TEXT_W + 2, headerY + 10, 0xFFEDE2C2);
        graphics.drawString(this.font, I18n.get("gui.bmfstown.handbook.block_header"),
                rx, headerY, INK_HEADER, false);
        String addLabel = I18n.get("gui.bmfstown.handbook.block_add");
        int addW = this.font.width(addLabel) + 6;
        boolean addHover = mouseX >= rx + TEXT_W - addW && mouseX < rx + TEXT_W
                && mouseY >= headerY - 2 && mouseY < headerY + 10;
        graphics.fill(rx + TEXT_W - addW, headerY - 2, rx + TEXT_W, headerY + 10,
                addHover ? 0xFFD0C096 : 0xFFEDE2C2);
        graphics.drawString(this.font, addLabel, rx + TEXT_W - addW + 3, headerY,
                addHover ? 0x8A5A00 : INK_HEADER, false);

        // 行数据：主区域 + 追加区块（无"增加选区"行了）
        java.util.List<String[]> rows = new java.util.ArrayList<>();
        rows.add(new String[]{I18n.get("gui.bmfstown.handbook.block_main"),
                sizeText(town.min(), town.max())});
        for (TownHandbookClient.ZoneView block : town.blocks()) {
            rows.add(new String[]{block.name(), sizeText(block.min(), block.max())});
        }
        int maxScroll = Math.max(0, rows.size() - BLOCK_VISIBLE);
        blockScroll = Mth.clamp(blockScroll, 0, maxScroll);

        // 行区：限高 BLOCK_VISIBLE 行（12px 行高），超出滚动——不再溢出纸页
        blockListTop = bookY + 104;
        int listBottom = blockListTop + BLOCK_VISIBLE * 12;
        graphics.fill(rx - 4, blockListTop - 2, rx + TEXT_W + 2, listBottom, 0x28201508);
        for (int v = 0; v < BLOCK_VISIBLE; v++) {
            int idx = blockScroll + v;
            if (idx >= rows.size()) {
                break;
            }
            String[] row = rows.get(idx);
            int y = blockListTop + v * 12;
            boolean hover = mouseX >= rx - 4 && mouseX < rx + TEXT_W + 2
                    && mouseY >= y && mouseY < y + 12;
            if (hover) {
                graphics.fill(rx - 4, y - 1, rx + TEXT_W + 2, y + 11, 0x40201508);
            }
            graphics.drawString(this.font, fit("· " + row[0]), rx, y,
                    hover ? INK : INK_FADED, false);
            if (!row[1].isEmpty()) {
                int w = this.font.width(row[1]);
                graphics.drawString(this.font, row[1], rx + TEXT_W - w, y,
                        hover ? INK : INK_FADED, false);
            }
        }
        // 滑条：轨道右缘外 2px，比例滑块（与居民列表同款风格）
        if (maxScroll > 0) {
            int trackX = rx + TEXT_W + 2;
            int trackH = BLOCK_VISIBLE * 12;
            int thumbH = Math.max(8, trackH * BLOCK_VISIBLE / rows.size());
            int thumbY = blockListTop + (trackH - thumbH) * blockScroll / maxScroll;
            graphics.fill(trackX, blockListTop, trackX + 3, blockListTop + trackH, 0x30201508);
            graphics.fill(trackX, thumbY, trackX + 3, thumbY + thumbH, 0xFF8A7A55);
        }
    }

    private int blockListClick(double mouseX, double mouseY) {
        TownHandbookClient.TownView town = currentTown();
        if (town == null) {
            return -2;
        }
        // 表头右格"＋增加选区"按钮
        int headerY = bookY + 88;
        String addLabel = I18n.get("gui.bmfstown.handbook.block_add");
        int addW = this.font.width(addLabel) + 6;
        if (mouseX >= rx + TEXT_W - addW && mouseX < rx + TEXT_W
                && mouseY >= headerY - 2 && mouseY < headerY + 10) {
            return -1;
        }
        // 行区（含滚动偏移）
        if (mouseX < rx - 4 || mouseX > rx + TEXT_W + 2 || blockListTop <= 0) {
            return -2;
        }
        int total = 1 + town.blocks().size();
        int row = (int) ((mouseY - blockListTop) / 12);
        if (row < 0 || row >= BLOCK_VISIBLE || mouseY < blockListTop
                || mouseY >= blockListTop + BLOCK_VISIBLE * 12) {
            return -2;
        }
        int idx = blockScroll + row;
        if (idx >= total) {
            return -2;
        }
        return idx;
    }

    /** 选区尺寸的紧凑写法 "WxHxD"。 */
    private String sizeText(net.minecraft.core.BlockPos min, net.minecraft.core.BlockPos max) {
        return (max.getX() - min.getX() + 1) + "x" + (max.getY() - min.getY() + 1)
                + "x" + (max.getZ() - min.getZ() + 1);
    }

    // ---- 居民列表滚动条 ----

    /** 滚动条轨道 x（列表右缘外 2px）与宽度。 */
    private int memberScrollbarX() {
        return lx + TEXT_W + 2;
    }

    private static final int MEMBER_SCROLLBAR_W = 3;
    /** 滑块最小高度（内容很多时不至于捏不住）。 */
    private static final int MEMBER_THUMB_MIN_H = 8;

    /**
     * 绘制滚动条：轨道 + 按内容比例的滑块。内容不超一屏（max==0）时整条隐藏。
     *
     * <p>几何：轨道高 = 可见行区高；滑块高 = 轨道高 × 可见/总行数（有下限）；
     * 滑块 y 按当前滚动量在 (轨道高-滑块高) 内线性映射。
     */
    private void drawMemberScrollbar(GuiGraphics graphics, int totalRows, int max,
                                     int mouseX, int mouseY) {
        if (max <= 0) {
            return; // 不需要滚动：整条藏掉
        }
        int trackX = memberScrollbarX();
        int trackY = this.memberListY;
        int trackH = MEMBER_VISIBLE * MEMBER_ROW_H;

        int thumbH = Math.max(MEMBER_THUMB_MIN_H, trackH * MEMBER_VISIBLE / totalRows);
        int thumbY = trackY + (trackH - thumbH) * this.memberScroll / max;

        // 轨道：半透明深色，融进纸面但能看出来是个槽
        graphics.fill(trackX, trackY, trackX + MEMBER_SCROLLBAR_W, trackY + trackH, 0x30201508);
        // 滑块：与页眉描边同族的颜色，悬停/拖动时加深反馈
        boolean hov = mouseX >= trackX - 2 && mouseX < trackX + MEMBER_SCROLLBAR_W + 2
                && mouseY >= trackY && mouseY < trackY + trackH;
        int thumbColor = this.memberScrollbarDragging ? 0xFF6A5A38
                : hov ? 0xFF9A8A5E : 0xFF8A7A55;
        graphics.fill(trackX, thumbY, trackX + MEMBER_SCROLLBAR_W, thumbY + thumbH, thumbColor);
    }

    /** 居民列表当前可滚动的最大格数（0 = 不需要滚动）。 */
    private int memberScrollMax(TownHandbookClient.TownView town) {
        return town == null ? 0 : Math.max(0, sortedMembers(town).size() - MEMBER_VISIBLE);
    }

    /**
     * 由鼠标 y 反推滚动量（点击轨道跳转 / 拖动滑块共用）。
     * 把鼠标点当滑块中心：滑块顶 = mouseY - grabOffset，再线性映射回 scroll。
     */
    private void scrollMemberTo(double mouseY, double grabOffset, int max) {
        int trackY = this.memberListY;
        int trackH = MEMBER_VISIBLE * MEMBER_ROW_H;
        int totalRows = max + MEMBER_VISIBLE;
        int thumbH = Math.max(MEMBER_THUMB_MIN_H, trackH * MEMBER_VISIBLE / totalRows);
        double thumbTop = mouseY - grabOffset - trackY;
        double span = trackH - thumbH;
        int scroll = span <= 0 ? 0 : (int) Math.round(thumbTop * max / span);
        this.memberScroll = Mth.clamp(scroll, 0, max);
    }

    /** 滑块当前 y（拖动起始时算抓取偏移用）。 */
    private int memberThumbY(int max) {
        int trackY = this.memberListY;
        int trackH = MEMBER_VISIBLE * MEMBER_ROW_H;
        int totalRows = max + MEMBER_VISIBLE;
        int thumbH = Math.max(MEMBER_THUMB_MIN_H, trackH * MEMBER_VISIBLE / totalRows);
        return trackY + (trackH - thumbH) * Mth.clamp(this.memberScroll, 0, max) / max;
    }

    /**
     * 管理入口列表涵盖的区域类型：枚举里除 TOWN（城镇本体）之外的全部。
     *
     * <p>用方法而非静态字段：避免"本类静态初始化 → 触发枚举静态初始化"
     * 这种跨类初始化顺序的坑，也方便将来动态扩展。
     *
     * <p>按枚举动态取，将来新增区域类型（如"农田区"）只加枚举值即可，
     * 手册的入口列表、数量统计、点击判定自动跟上，不会漏改。
     */
    private static java.util.List<TownWandMode> manageKinds() {
        return java.util.Arrays.stream(TownWandMode.values())
                .filter(m -> m != TownWandMode.TOWN)
                .toList();
    }

    /**
     * 城镇页右页的"区域管理"入口列表。
     *
     * <p>深灰底块 + 悬停提亮（借鉴镇民面板归属列表的层级语言，
     * 但配色压暗以融进书页）。行 = 区域类型 + 该城镇内数量。
     */
    /**
     * 区块详情页：三级导航的中间层。
     *
     * <p>左页 = 该区块名下的"区域管理"（就餐/住宅/工作入口，点击开对应子页）；
     * 右页 = 区块信息（主区块只有信息；追加区块底部有改名/删除按钮，
     * 由 init() 装配）。返回按钮同 zonePage 模式。
     */
    private void renderBlockPage(GuiGraphics graphics, TownHandbookClient.TownView town,
                                 int mouseX, int mouseY) {
        boolean isMain = "main".equals(selectedBlockId);
        String name;
        net.minecraft.core.BlockPos bMin, bMax;
        if (isMain) {
            name = I18n.get("gui.bmfstown.handbook.block_main");
            bMin = town.min();
            bMax = town.max();
        } else {
            TownHandbookClient.ZoneView block = null;
            for (TownHandbookClient.ZoneView b : town.blocks()) {
                if (b.id().toString().equals(selectedBlockId)) {
                    block = b;
                    break;
                }
            }
            if (block == null) {
                return; // 区块刚被删：等下一次同步
            }
            name = block.name();
            bMin = block.min();
            bMax = block.max();
        }

        // ---- 左页：区块信息 + 该区块的区域管理 ----
        // 标题从 +34 起：+14 行是返回按钮（zonePage 同款布局，v0.9.1 修重叠）
        graphics.drawString(this.font, fit("■ " + name), lx, bookY + 34, INK, false);
        graphics.drawString(this.font, I18n.get("gui.bmfstown.handbook.block_type",
                        I18n.get(isMain ? "gui.bmfstown.handbook.block_type_main"
                                : "gui.bmfstown.handbook.block_type_append")),
                lx, bookY + 46, INK_FADED, false);
        graphics.drawWordWrap(this.font, Component.literal(I18n.get(
                        "gui.bmfstown.handbook.range", fmt(bMin), fmt(bMax))),
                lx, bookY + 56, TEXT_W, INK_FADED);

        graphics.drawString(this.font, I18n.get("gui.bmfstown.handbook.manage_header"),
                lx, bookY + 76, INK_HEADER, false);

        java.util.List<TownWandMode> kinds = manageKinds();
        manageTop = bookY + 88;
        graphics.fill(lx - 4, manageTop - 2, lx + TEXT_W + 2,
                manageTop + kinds.size() * ROW_H + 2, 0x28201508);
        for (int i = 0; i < kinds.size(); i++) {
            TownWandMode mode = kinds.get(i);
            int kind = mode.ordinal();
            int count = 0;
            for (TownHandbookClient.ZoneView zone : town.zones()) {
                if (zone.kind() == kind && parentMatches(zone)) {
                    count++;
                }
            }
            int y = manageTop + i * ROW_H;
            boolean hover = mouseX >= lx - 4 && mouseX < lx + TEXT_W + 2
                    && mouseY >= y && mouseY < y + ROW_H;
            if (hover) {
                graphics.fill(lx - 4, y - 1, lx + TEXT_W + 2, y + ROW_H - 2, 0x40201508);
            }
            graphics.drawString(this.font, fit(I18n.get(mode.displayName()) + " ×" + count),
                    lx, y, hover ? INK : INK_FADED, false);
        }

        // ---- 右页：改名 / 删除确认的文案（按钮由 init() 装配） ----
        if (confirmDelete) {
            String target = selectedTargetName();
            graphics.drawWordWrap(this.font, Component.literal(
                            I18n.get("gui.bmfstown.handbook.delete_warn1",
                                    target == null ? "?" : target)),
                    rx, bookY + 88, TEXT_W, 0xFFC03020);
            graphics.drawWordWrap(this.font, Component.literal(
                            I18n.get("gui.bmfstown.handbook.delete_warn2")),
                    rx, bookY + 106, TEXT_W, 0xFFC03020);
            graphics.drawWordWrap(this.font, Component.literal(
                            I18n.get("gui.bmfstown.handbook.delete_warn3")),
                    rx, bookY + 124, TEXT_W, INK_FADED);
            return;
        }
        if (renameMode) {
            graphics.drawString(this.font, I18n.get("gui.bmfstown.handbook.rename_header"),
                    rx, bookY + 84, INK_HEADER, false);
            if (currentTarget() != null) {
                graphics.drawString(this.font, fit(I18n.get("gui.bmfstown.handbook.rename_original",
                                selectedTargetName())),
                        rx, bookY + 96, INK_FADED, false);
            }
            return; // EditBox 由 super.render() 画
        }
        // 右页常规信息
        if (isMain) {
            graphics.drawWordWrap(this.font, Component.translatable(
                    "gui.bmfstown.handbook.block_main_hint"), rx, bookY + 84, TEXT_W, INK_FADED);
        } else {
            graphics.drawWordWrap(this.font, Component.translatable(
                    "gui.bmfstown.handbook.block_append_hint"), rx, bookY + 84, TEXT_W, INK_FADED);
        }
    }

    /** 区块详情页"区域管理"入口的命中判定。返回 kind，没点中返回 -1。 */
    private int blockManageClick(double mouseX, double mouseY) {
        if (!blockPage || zonePage >= 0 || manageTop <= 0) {
            return -1;
        }
        if (mouseX < lx - 4 || mouseX > lx + TEXT_W + 2) {
            return -1;
        }
        java.util.List<TownWandMode> kinds = manageKinds();
        int row = (int) ((mouseY - manageTop) / ROW_H);
        if (row < 0 || row >= kinds.size() || mouseY < manageTop) {
            return -1;
        }
        return kinds.get(row).ordinal();
    }

    /**
     * 建筑子页（v0.17.8）：左页 = 建筑列表，右页 = 选中建筑的详情。
     *
     * <h2>为什么列表放左页、详情放右页</h2>
     * 与区块页、功能区页保持同一套翻书语言：左边"有什么"，右边"这一样是什么"。
     * 玩家翻到新区块页不用重新学一遍。
     *
     * <h2>为什么选中后底部才出现改名/删除</h2>
     * 没选中时给一条「登记建筑」——那是这页唯一的主动作。选中之后
     * 主动作变成"处理这栋楼"（改名/删除），「登记建筑」自然退场，
     * 而不是四个按钮挤在一行互相抢位置。
     */
    /**
     * 画"正在编辑"块：工作集规模 + 操作记录。返回列表应该从哪个 y 开始。
     *
     * <h2>为什么这块必须有</h2>
     * 手动编辑最怕的是<b>不知道自己改到哪一步了</b>：框了三个盒子、擦了两下，
     * 结果 1240 格——到底哪个框是多余的？没有记录就只能清空重来。
     *
     * <p>操作列表<b>每条都能单独点掉</b>（{@link #undoBuildingAt}），
     * 这正是"存操作栈而不是只存结果"的价值所在。
     *
     * @return 建筑列表可以开始画的最上沿 y
     */
    private int renderEditingBlock(GuiGraphics graphics, TownHandbookClient.TownView town) {
        int top = bookY + 60;
        graphics.drawString(this.font,
                fit(I18n.get("gui.bmfstown.handbook.editing_header") + " · "
                        + I18n.get("gui.bmfstown.handbook.editing_count",
                        BuildingPreviewClient.editCellCount(),
                        BuildingPreviewClient.editSizeText())),
                lx, top, 0xFF9A7020, false);

        java.util.List<String> ops = BuildingPreviewClient.editOpLines();
        int y = top + 13;
        int maxRows = 5; // 左页高度有限，多于 5 条只显示最近的几条
        int from = Math.max(0, ops.size() - maxRows);
        for (int i = from; i < ops.size(); i++) {
            String line = ops.get(i);
            graphics.drawString(this.font, fit(line), lx + 2, y, INK_FADED, false);
            y += 10;
        }
        if (ops.isEmpty()) {
            graphics.drawString(this.font,
                    fit(I18n.get("gui.bmfstown.handbook.buildings_empty_hint")),
                    lx + 2, y, INK_FADED, false);
            y += 10;
        }
        return y + 4;
    }

    private void renderBuildingPage(GuiGraphics graphics, TownHandbookClient.TownView town,
                                    int mouseX, int mouseY) {
        java.util.List<TownHandbookClient.BuildingView> all = town.buildings();

        // ---- 左页：标题 + 数量 + 建筑列表 ----
        graphics.drawString(this.font, fit(I18n.get("gui.bmfstown.handbook.buildings")),
                lx, bookY + 34, INK_HEADER, false);
        graphics.drawString(this.font, I18n.get("gui.bmfstown.handbook.building_count", all.size()),
                lx, bookY + 46, INK_FADED, false);

        // ---- 编辑中：工作集与操作记录（会话进行时才显示）----
        // 这块占左页列表上方，让玩家一眼看到"我现在在改什么、改过什么"。
        int listStartY = bookY + 62;
        if (BuildingPreviewClient.isSessionActive()) {
            listStartY = renderEditingBlock(graphics, town);
        }

        int firstY = listStartY; // 标题(+34)与数量(+46)之下，给列表多留两行
        this.buildingListTop = firstY;
        int visible = Math.max(1, (bookY + 136 - firstY) / ROW_H);

        if (all.isEmpty()) {
            // 两段分开画：不用 \n\n（drawWordWrap 对连续空行的处理不稳）
            graphics.drawWordWrap(this.font, Component.translatable(
                            "gui.bmfstown.handbook.buildings_empty"),
                    lx, firstY, TEXT_W, INK_FADED);
            graphics.drawWordWrap(this.font, Component.translatable(
                            "gui.bmfstown.handbook.buildings_empty_hint"),
                    lx, firstY + 24, TEXT_W, INK_FADED);
        } else {
            int shown = Math.min(all.size() - scroll, visible);
            graphics.fill(lx - 4, firstY - 2, lx + TEXT_W + 2,
                    firstY + shown * ROW_H + 2, 0x28201508);
        }
        for (int i = 0; i < visible; i++) {
            int index = scroll + i;
            if (index >= all.size()) {
                break;
            }
            TownHandbookClient.BuildingView b = all.get(index);
            int y = firstY + i * ROW_H;
            boolean isSel = b.id().toString().equals(selectedBuildingId);
            boolean hover = mouseX >= lx - 4 && mouseX < lx + TEXT_W + 2
                    && mouseY >= y && mouseY < y + ROW_H;
            if (isSel) {
                graphics.fill(lx - 4, y - 2, lx + TEXT_W + 2, y + ROW_H - 3, 0x40000000);
            } else if (hover) {
                graphics.fill(lx - 4, y - 1, lx + TEXT_W + 2, y + ROW_H - 2, 0x40201508);
            }
            graphics.drawString(this.font, fit("· " + b.name()), lx, y,
                    isSel || hover ? INK : INK_FADED, false);
            // 右对齐的格数：玩家靠它分辨两栋同名的房子
            String n = b.cells() + "";
            int w = this.font.width(n);
            graphics.drawString(this.font, n, lx + TEXT_W - w, y,
                    isSel ? INK_HEADER : 0x8A7A55, false);
        }

        // ---- 右页 ----
        if (confirmDelete) {
            String target = selectedTargetName();
            graphics.drawWordWrap(this.font, Component.literal(
                            I18n.get("gui.bmfstown.handbook.delete_warn1",
                                    target == null ? "?" : target)),
                    rx, bookY + 88, TEXT_W, 0xFFC03020);
            graphics.drawWordWrap(this.font, Component.literal(
                            I18n.get("gui.bmfstown.handbook.building_delete_warn")),
                    rx, bookY + 106, TEXT_W, 0xFFC03020);
            graphics.drawWordWrap(this.font, Component.literal(
                            I18n.get("gui.bmfstown.handbook.delete_warn3")),
                    rx, bookY + 128, TEXT_W, INK_FADED);
            return;
        }
        if (renameMode) {
            graphics.drawString(this.font, I18n.get("gui.bmfstown.handbook.rename_header"),
                    rx, bookY + 84, INK_HEADER, false);
            if (currentTarget() != null) {
                graphics.drawString(this.font, fit(I18n.get("gui.bmfstown.handbook.rename_original",
                                selectedTargetName())),
                        rx, bookY + 96, INK_FADED, false);
            }
            return; // EditBox 由 super.render() 画
        }

        TownHandbookClient.BuildingView sel = selectedBuilding();
        if (sel == null) {
            graphics.drawWordWrap(this.font, Component.translatable(
                            "gui.bmfstown.handbook.building_select_hint"),
                    rx, bookY + 88, TEXT_W, INK_FADED);
            return;
        }
        // 选中建筑的详情：名字 / 尺寸 / 格数 / 范围。
        // 纵向预算：从 +84 到按钮行(+148)只有 64px，四个 10px 行 + 名字可能的换行。
        // 所以名字下面各只占一行，超出用 fit() 裁，不再 word-wrap（会压到按钮上）。
        graphics.drawWordWrap(this.font, Component.literal("■ " + sel.name()),
                rx, bookY + 84, TEXT_W, INK);
        int y = bookY + 84 + Math.max(10,
                this.font.wordWrapHeight(Component.literal("■ " + sel.name()), TEXT_W));
        graphics.drawString(this.font,
                fit(I18n.get("gui.bmfstown.handbook.building_size", sel.size())),
                rx, y, INK_FADED, false);
        graphics.drawString(this.font,
                fit(I18n.get("gui.bmfstown.handbook.building_cells", sel.cells())),
                rx, y + 10, INK_FADED, false);
        graphics.drawString(this.font,
                fit(I18n.get("gui.bmfstown.handbook.building_bounds",
                        fmt(sel.min()) + "~" + fmt(sel.max()))),
                rx, y + 20, INK_FADED, false);

        // 描述：按需拉取，拉回来之前显示"—"而不是空白
        // （空白会让人以为"这栋楼没有描述"，其实只是还没请求）
        int storyY = y + 34;
        graphics.drawString(this.font, I18n.get("gui.bmfstown.building.story_section"),
                rx, storyY, INK_HEADER, false);
        String story = TownHandbookClient.buildingStory(sel.id().toString());
        if (story == null) {
            TownHandbookClient.requestBuildingStory(sel.id().toString());
            graphics.drawString(this.font, "…", rx, storyY + 12, INK_FADED, false);
        } else if (story.isEmpty()) {
            graphics.drawString(this.font, I18n.get("gui.bmfstown.building.story_empty"),
                    rx, storyY + 12, INK_FADED, false);
        } else {
            graphics.drawWordWrap(this.font, Component.literal(story),
                    rx, storyY + 12, TEXT_W, INK_FADED);
        }
    }

    /** 建筑子页左页列表的命中判定：返回建筑下标，没点中返回 -1。 */
    private int buildingRowClick(double mouseX, double mouseY) {
        TownHandbookClient.TownView town = currentTown();
        if (town == null || buildingListTop <= 0) {
            return -1;
        }
        if (mouseX < lx - 4 || mouseX > lx + TEXT_W + 2 || mouseY < buildingListTop) {
            return -1;
        }
        int visible = Math.max(1, (bookY + 136 - buildingListTop) / ROW_H);
        int row = (int) ((mouseY - buildingListTop) / ROW_H);
        if (row < 0 || row >= visible) {
            return -1;
        }
        int idx = scroll + row;
        return idx >= 0 && idx < town.buildings().size() ? idx : -1;
    }

    /** 建筑子页选中的那栋建筑（没选 / 刚被删返回 null）。 */
    private TownHandbookClient.BuildingView selectedBuilding() {
        TownHandbookClient.TownView town = currentTown();
        if (town == null || selectedBuildingId == null) {
            return null;
        }
        for (TownHandbookClient.BuildingView b : town.buildings()) {
            if (b.id().toString().equals(selectedBuildingId)) {
                return b;
            }
        }
        return null;
    }

    /**
     * 区域管理子页：视觉上还是这本书，逻辑上压在城镇页上面。
     *
     * <p>左页 = 该城镇该类型区域列表（可选中）；右页 = 选中区域的
     * 详情 + 改名/删除。返回按钮由 init() 装配（左上角墨字按钮）。
     */
    private void renderZonePage(GuiGraphics graphics, TownHandbookClient.TownView town,
                                int mouseX, int mouseY) {
        TownWandMode mode = TownWandMode.byIndex(zonePage);
        int count = rows.size();

        // ---- 左页：类型标题 + 数量 + 区域列表 ----
        graphics.drawString(this.font, fit(I18n.get(mode.displayName())),
                lx, bookY + 34, INK_HEADER, false);
        graphics.drawString(this.font, I18n.get("gui.bmfstown.handbook.zone_count", count),
                lx, bookY + 46, INK_FADED, false);

        if (rows.isEmpty()) {
            graphics.drawString(this.font, I18n.get("gui.bmfstown.handbook.zones_empty"),
                    lx, listTop, INK_FADED, false);
        } else {
            // 与城镇页"区域管理"同款风格：整块深色底 + 悬停提亮 + 选中加深
            int shown = Math.min(rows.size() - scroll, visibleRows());
            graphics.fill(lx - 4, listTop - 2, lx + TEXT_W + 2,
                    listTop + shown * ROW_H + 2, 0x28201508);
        }
        for (int i = 0; i < visibleRows(); i++) {
            int index = scroll + i;
            if (index >= rows.size()) {
                break;
            }
            Row row = rows.get(index);
            int y = listTop + i * ROW_H;
            boolean hover = mouseX >= lx - 4 && mouseX < lx + TEXT_W + 2
                    && mouseY >= y && mouseY < y + ROW_H;
            if (index == selected) {
                graphics.fill(lx - 4, y - 2, lx + TEXT_W + 2, y + ROW_H - 3, 0x40000000);
            } else if (hover) {
                graphics.fill(lx - 4, y - 1, lx + TEXT_W + 2, y + ROW_H - 2, 0x40201508);
            }
            graphics.drawString(this.font, fit("· " + row.name()), lx, y,
                    hover || index == selected ? INK : INK_FADED, false);
        }

        // ---- 右页 ----
        if (confirmDelete) {
            String target = selectedTargetName();
            graphics.drawWordWrap(this.font, Component.literal(
                            I18n.get("gui.bmfstown.handbook.delete_warn1",
                                    target == null ? "?" : target)),
                    rx, bookY + 88, TEXT_W, 0xFFC03020);
            graphics.drawWordWrap(this.font, Component.literal(
                            I18n.get("gui.bmfstown.handbook.delete_warn2")),
                    rx, bookY + 106, TEXT_W, 0xFFC03020);
            graphics.drawWordWrap(this.font, Component.literal(
                            I18n.get("gui.bmfstown.handbook.delete_warn3")),
                    rx, bookY + 124, TEXT_W, INK_FADED);
            return;
        }
        if (renameMode) {
            graphics.drawString(this.font, I18n.get("gui.bmfstown.handbook.rename_header"),
                    rx, bookY + 84, INK_HEADER, false);
            if (currentTarget() != null) {
                graphics.drawString(this.font, fit(I18n.get("gui.bmfstown.handbook.rename_original",
                                selectedTargetName())),
                        rx, bookY + 96, INK_FADED, false);
            }
            return; // EditBox 由 super.render() 画
        }
        if (selected >= 0 && selected < rows.size()) {
            Row sel = rows.get(selected);
            graphics.drawString(this.font, fit(sel.name()), rx, bookY + 84, INK, false);
            graphics.drawString(this.font, I18n.get("gui.bmfstown.handbook.type",
                            I18n.get(mode.displayName())),
                    rx, bookY + 96, INK_FADED, false);
            graphics.drawWordWrap(this.font, Component.literal(
                            I18n.get("gui.bmfstown.handbook.bounds", sel.bounds())),
                    rx, bookY + 108, TEXT_W, INK_FADED);
        } else {
            graphics.drawWordWrap(this.font, Component.translatable(
                            "gui.bmfstown.handbook.zone_select_hint"),
                    rx, bookY + 88, TEXT_W, INK_FADED);
        }
    }

    private String shortDim(String dimension) {
        int idx = dimension.indexOf(':');
        return idx >= 0 ? dimension.substring(idx + 1) : dimension;
    }

    private void drawInkButton(GuiGraphics graphics, int x, int y, int w, String label,
                               int mouseX, int mouseY, int edgeColor, int textColor) {
        boolean hover = mouseX >= x && mouseX < x + w
                && mouseY >= y && mouseY < y + BTN_H;
        graphics.fill(x, y, x + w, y + BTN_H, hover ? BTN_FILL_HOVER : BTN_FILL);
        graphics.renderOutline(x, y, w, BTN_H, edgeColor);
        // 按钮可能比文案窄（四联排时只有 44），按宽度裁一次，绝不溢出到邻钮上
        String text = this.font.width(label) <= w - 4
                ? label : this.font.plainSubstrByWidth(label, w - 6);
        graphics.drawCenteredString(this.font, text,
                x + w / 2, y + (BTN_H - 8) / 2, textColor);
    }

    /**
     * 书页卷角：仿原版书的折角效果。
     *
     * <p>形状是<b>凹弧折角</b>：折起的纸角很窄（顶端是折痕尖），
     * 向下沿凹弧（w = r − √(r²−dy²)）逐渐展宽贴回纸边——正是原版书
     * 右下角那个"纸角翻起来"的样子。折面用更亮的纸色，凹弧边缘描
     * 深色阴影，页面上再垫一条淡影，出立体感。
     *
     * @param cornerX 纸页角的 x（左角=纸左缘，右角=纸右缘）
     * @param cornerY 弯角顶行（折痕尖）的 y
     * @param left    true = 左下角（翻上一页）
     */
    private void drawPageCurl(GuiGraphics graphics, int cornerX, int cornerY,
                              boolean left, int mouseX, int mouseY) {
        boolean hover = isOverCurl(mouseX, mouseY, cornerX, cornerY);
        int fill = hover ? CURL_FILL_HOVER : CURL_FILL;
        for (int i = 0; i < CURL; i++) {
            // 凹弧：越往下越宽，边缘内凹（区别于外凸的圆弧）
            double dy = i + 1;
            int w = CURL - (int) Math.round(Math.sqrt(
                    (double) CURL * CURL - dy * dy));
            if (w < 1) {
                w = 1; // 折痕尖至少 1px
            }
            int y = cornerY + i;
            int x0 = left ? cornerX : cornerX - w;
            // 折面（亮纸色）
            graphics.fill(x0, y, x0 + w, y + 1, fill);
            // 凹弧边缘的阴影
            int sx = left ? x0 + w - 1 : x0;
            graphics.fill(sx, y, sx + 1, y + 1, CURL_SHADOW);
        }
        // 折角在页面上的落影：贴着折痕左侧/右侧一条淡影
        int shadowX = left ? cornerX + CURL : cornerX - CURL - 1;
        graphics.fill(shadowX, cornerY + CURL / 2, shadowX + 1,
                cornerY + CURL, CURL_PAGE_SHADOW);
    }

    private boolean isOverCurl(double mouseX, double mouseY, int cornerX, int cornerY) {
        return mouseX >= cornerX - CURL && mouseX <= cornerX + CURL
                && mouseY >= cornerY - 2 && mouseY <= cornerY + CURL;
    }

    private boolean isOverClose(double mouseX, double mouseY) {
        return mouseX >= closeX - 3 && mouseX <= closeX + 12
                && mouseY >= closeY - 2 && mouseY <= closeY + 12;
    }

    // ==========================================================
    //  输入
    // ==========================================================

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0) {
            if (isOverClose(mouseX, mouseY)) {
                onClose();
                return true;
            }
            if (hasPrev() && isOverCurl(mouseX, mouseY, bookX + 14, bookY + BOOK_H - 29)) {
                flip(-1);
                return true;
            }
            if (hasNext() && isOverCurl(mouseX, mouseY, bookX + BOOK_W - 15, bookY + BOOK_H - 29)) {
                flip(1);
                return true;
            }
            for (InkButton btn : buttons) {
                if (mouseX >= btn.x() && mouseX < btn.x() + btn.w()
                        && mouseY >= btn.y() && mouseY < btn.y() + BTN_H) {
                    btn.action().run();
                    return true;
                }
            }
            // 建筑子页：点左页列表选一栋（v0.17.8）
            if (buildingPage && !renameMode && !confirmDelete) {
                int idx = buildingRowClick(mouseX, mouseY);
                if (idx >= 0) {
                    var townNow = currentTown();
                    if (townNow != null && idx < townNow.buildings().size()) {
                        selectedBuildingId = townNow.buildings().get(idx).id().toString();
                        // 选中变了 = 改名/删除的目标变了，按钮必须重建
                        this.clearWidgets();
                        this.init();
                    }
                    return true;
                }
            }
            // 城镇页：左页居民列表（滚动条/表头排序/行打开镇民面板）
            if (zonePage < 0 && !blockPage && !buildingPage && !renameMode && !confirmDelete) {
                var townLeft = currentTown();
                int scrollMax = memberScrollMax(townLeft);
                if (scrollMax > 0) {
                    int trackX = memberScrollbarX();
                    int trackY = this.memberListY;
                    int trackH = MEMBER_VISIBLE * MEMBER_ROW_H;
                    if (mouseX >= trackX - 2 && mouseX < trackX + MEMBER_SCROLLBAR_W + 2
                            && mouseY >= trackY && mouseY < trackY + trackH) {
                        int thumbH = Math.max(MEMBER_THUMB_MIN_H,
                                trackH * MEMBER_VISIBLE / (scrollMax + MEMBER_VISIBLE));
                        int thumbY = memberThumbY(scrollMax);
                        if (mouseY >= thumbY && mouseY < thumbY + thumbH) {
                            this.memberScrollbarDragging = true;
                            this.memberDragGrabOffset = mouseY - thumbY;
                        } else {
                            scrollMemberTo(mouseY, thumbH / 2.0D, scrollMax);
                            this.memberScrollbarDragging = true;
                            this.memberDragGrabOffset = thumbH / 2.0D;
                        }
                        return true;
                    }
                }
                int headerY = bookY + 64;
                if (mouseY >= headerY && mouseY < headerY + MEMBER_HEADER_H) {
                    for (int col = 0; col < 2; col++) {
                        int cx = lx + col * MEMBER_COL_W;
                        if (mouseX >= cx && mouseX < cx + MEMBER_COL_W - 2) {
                            if (memberSortCol == col) {
                                memberSortDir ^= 1; // 再点反转（降↔升循环）
                            } else {
                                memberSortCol = col;
                                memberSortDir = 1;  // 首点该列=降序（用户定稿）
                            }
                            return true;
                        }
                    }
                }
                if (townLeft != null && mouseY >= this.memberListY
                        && mouseY < this.memberListY + MEMBER_VISIBLE * MEMBER_ROW_H) {
                    var members = sortedMembers(townLeft);
                    int max = Math.max(0, members.size() - MEMBER_VISIBLE);
                    int sc = Mth.clamp(this.memberScroll, 0, max);
                    int v = (int) ((mouseY - this.memberListY) / MEMBER_ROW_H);
                    int idx = sc + v;
                    if (idx >= 0 && idx < members.size()
                            && mouseX >= lx && mouseX < lx + TEXT_W) {
                        ModNetworking.sendToServer(new ModNetworking.OpenResidentFromHandbookPayload(
                                members.get(idx).entityId(), 1));
                        return true;
                    }
                }
                // 右页区块列表：点区块进详情，点"增加选区"发起选点
                if (!renameMode) {
                    int hit = blockListClick(mouseX, mouseY);
                    if (hit >= 0) {
                        selectedBlockId = hit == 0 ? "main"
                                : townLeft.blocks().get(hit - 1).id().toString();
                        selected = -1;
                        scroll = 0;
                        blockPage = true;
                        this.clearWidgets();
                        this.init();
                        return true;
                    }
                    if (hit == -1) {
                        ModNetworking.sendToServer(new ModNetworking.HandbookAppendZonePayload(
                                townLeft.id().toString()));
                        onClose();
                        return true;
                    }
                }
            }
            // 区块详情页：点"区域管理"某类功能区 → 开对应子页
            if (blockPage && zonePage < 0 && !renameMode) {
                int kind = blockManageClick(mouseX, mouseY);
                if (kind >= 0) {
                    openZonePage(kind);
                    return true;
                }
            }
            if (!renameMode && mouseX >= lx - 4 && mouseX <= lx + TEXT_W + 2) {
                int i = (int) ((mouseY - listTop) / ROW_H);
                int index = scroll + i;
                if (index >= 0 && index < rows.size() && mouseY >= listTop) {
                    selected = index;
                    clampScroll();
                    // 选中变化 = 重命名/删除按钮的目标变了，必须重建控件
                    //（按钮只在 init() 里生成，不重建就永远不出现）
                    this.clearWidgets();
                    this.init();
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    /** 滚动条拖动：跟随鼠标更新滚动量（点击轨道/滑块后每帧调）。 */
    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (this.memberScrollbarDragging && button == 0) {
            int max = memberScrollMax(currentTown());
            if (max <= 0) {
                this.memberScrollbarDragging = false; // 列表缩水了：拖动自然终止
            } else {
                scrollMemberTo(mouseY, this.memberDragGrabOffset, max);
            }
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0 && this.memberScrollbarDragging) {
            this.memberScrollbarDragging = false;
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double dx, double dy) {
        // 建筑子页：滚自己的列表（v0.17.8）。必须排在下面那些
        // "城镇页居民/区块列表滚轮"之前，否则建筑页的滚动会去改那份列表的 scroll
        if (buildingPage && !renameMode && !confirmDelete
                && currentTown() != null
                && mouseX >= lx - 4 && mouseX < lx + TEXT_W + 5
                && mouseY >= buildingListTop
                && mouseY < bookY + 136) {
            scroll -= (int) Math.signum(dy);
            clampScroll();
            return true;
        }
        // 城镇页左页居民列表滚轮
        if (this.zonePage < 0 && !blockPage && !buildingPage && !renameMode && mouseY >= this.memberListY
                && mouseY < this.memberListY + MEMBER_VISIBLE * MEMBER_ROW_H
                && mouseX >= lx && mouseX < memberScrollbarX() + MEMBER_SCROLLBAR_W) {
            this.memberScroll -= (int) Math.signum(dy);
            return true;
        }
        // 右页区块列表滚轮（v0.9.1：列表限高后跟滚轮）
        if (this.zonePage < 0 && !blockPage && !buildingPage && !renameMode
                && mouseX >= rx - 4 && mouseX < rx + TEXT_W + 5
                && mouseY >= bookY + 100 && mouseY < bookY + 152
                && currentTown() != null
                && 1 + currentTown().blocks().size() > BLOCK_VISIBLE) {
            this.blockScroll -= (int) Math.signum(dy);
            return true;
        }
        if (!renameMode) {
            if (this.hasShiftDown()) {
                if (dy > 0 && hasPrev()) {
                    flip(-1);
                } else if (dy < 0 && hasNext()) {
                    flip(1);
                }
            } else {
                scroll -= (int) Math.signum(dy);
                clampScroll();
            }
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, dx, dy);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        // E 关闭手册（用户定稿；改名模式排除——那时 E 是输入）
        if (!renameMode && keyCode == 69 /* GLFW_KEY_E */) {
            onClose();
            return true;
        }
        if (renameMode && keyCode == 257 /* Enter */ && nameBox != null
                && nameBox.isFocused()) {
            confirmRename();
            return true;
        }
        if (!renameMode && keyCode == 263 /* Left */ && hasPrev()) {
            flip(-1);
            return true;
        }
        if (!renameMode && keyCode == 262 /* Right */ && hasNext()) {
            flip(1);
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    /**
     * 关键：1.21 起 {@code Screen.render()} 开头会自动调一次
     * {@code renderBackground()}——模糊+半透明变暗层会盖在书本和按钮
     * 上面（UI 发虚）。必须重写成空。
     */
    @Override
    public void renderBackground(net.minecraft.client.gui.GuiGraphics graphics,
                                 int mouseX, int mouseY, float partialTick) {
        // 故意留空，见方法注释
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
