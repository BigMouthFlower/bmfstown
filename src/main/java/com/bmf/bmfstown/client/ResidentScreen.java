package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.ResidentSnapshot;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.menu.ResidentMenu;
import com.bmf.bmfstown.network.ModNetworking;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import org.lwjgl.glfw.GLFW;
import static com.bmf.bmfstown.client.ui.UiTheme.INVENTORY;

/** Container host: slots, scale, input routing and the server-backed return ticket.
 * One page owns each tab's drawing and interactions. No page reimplements slot semantics. */
public class ResidentScreen extends AbstractContainerScreen<ResidentMenu> {
    private final ResidentWorkPage work = new ResidentWorkPage(this);
    private final ResidentLedgerPage ledger = new ResidentLedgerPage(this);
    private final ResidentPage[] pages = {
            new ResidentProfilePage(this), new ResidentTownPage(this), work, ledger,
            new ResidentPreferencesPage(this), new ResidentThoughtsPage(this), new ResidentKnowledgePage(this)
    };
    private ResidentPage active() { return pages[page]; }
    StoryPanel storyPanel() { return ledger.storyPanel(); }

    int leftPos() { return leftPos; }
    int topPos() { return topPos; }
    int imageHeight() { return imageHeight; }
    float panelScale() { return panelScale; }
    boolean armorEyesVisible() { return page == PAGE_INFO && !active().modal(); }
    int originMode() { return originMode; }
    ResidentPicker picker() { return picker; }
    Slot hoveredSlot() { return hoveredSlot; }

    private static final int PAGE_INFO = ResidentMenu.PAGE_INFO;
    /** 页编号：归属页（城镇列表）。 */
    private static final int PAGE_TOWN = ResidentMenu.PAGE_TOWN;
    /** 页编号：工作页（职业分配 + 战士工作模式）。 */
    private static final int PAGE_WORK = ResidentMenu.PAGE_WORK;
    /** 当前页。切页是纯客户端状态，不进网络。 */
    private int page = PAGE_INFO;

    private static final int TEXT_PAD = 10;

    /** 下半部分的小标题。用原版 key，中文下显示"物品栏"，英文下显示 Inventory。 */
    private static final Component INVENTORY_LABEL = Component.translatable("container.inventory");

    /** 镇民背包的小标题，标明下方 27 格的归属。 */
    private static final Component RESIDENT_BAG_LABEL = Component.translatable("gui.bmfstown.resident.bag");

    private static final int VANILLA_CELL_U = 7;
    private static final int VANILLA_CELL_V = 83;

    /**
     * 从 inventory.png 里裁"快捷栏"那一块，坐标 (7, 141)，尺寸 162×18。
     */
    private static final int VANILLA_HOTBAR_V = 141;

    /** 只裁九列凹槽；从贴图 x=7 开始画整张面板宽会越过右边缘。 */
    private static final int VANILLA_W = 9 * ResidentMenu.SLOT_SIZE;

    /**
     * 贴图块的目标 x。
     *
     * <h2>坐标语义（错过一次的地方）</h2>
     * {@code blit(贴图, x, y, u, v, w, h, ...)} 的含义是：
     * <b>把贴图上 (u, v) 处那一块，画到 (x, y)</b>——裁剪起点的像素
     * 落在目标点上，不再有"整张贴图偏移"。
     *
     * <p>背包块从 u=7 裁起，块内第一个格子的凹槽在贴图 x=8，
     * 而我们的格子中心在 {@link ResidentMenu#PANEL_X}=8 ——
     * 所以目标 x = 8 - 1 = 7，凹槽正好套住格子。
     * <b>不是</b>"画整张贴图再平移到 x=1"——按那个模型算会整体错位 7px。
     */
    private static final int VANILLA_DEST_X = ResidentMenu.PANEL_X - 1;

    /** 原版物品栏整块的贴图路径（下半部分直接引用原版资源，不拷贝）。 */
    private static final ResourceLocation INVENTORY_TEXTURE =
            ResourceLocation.withDefaultNamespace("textures/gui/container/inventory.png");

    public ResidentScreen(ResidentMenu menu, Inventory playerInventory, Component title) {
        super(menu, playerInventory, title);
        this.imageWidth = ResidentMenu.GUI_WIDTH;
        this.imageHeight = ResidentMenu.GUI_HEIGHT;
        // 面板标题不再画（名字挪进了状态区），但标题字符串仍由
        // ResidentMenuProvider 提供，留着以防 tooltip/崩溃报告用到。
        // 隐藏父类自动画的"物品栏"——位置不对（它会画在 inventoryLabelY 处），
        // 我们在 renderLabels 里按原版位置手动画，见 INVENTORY_LABEL。
        this.inventoryLabelY = -1000;
        // ModMenus reads the optional server mode immediately before constructing this screen.
        this.originMode = REOPEN_TARGET;
        REOPEN_TARGET = 0;
        Screen source = Minecraft.getInstance().screen;
        switch (ResidentReturn.take(menu.getResident(), originMode)) {
            case RETURN -> {
                ResidentReturn previous = ((ResidentReturn.Source) source).residentReturn();
                this.page = previous.page;
                this.work.restore(previous);
                this.picker = previous.picker;
            }
            case INSPECT -> picker = (ResidentPicker) source;
            case SQUAD -> squadDesk = (GuardDesk) source;
            case STALE -> {
                rejectOpen = true;
                interrupted = source;
            }
            case NONE -> { }
        }
        ResidentMenu.CLIENT_PAGE = this.page;
    }

    private final int originMode;
    private ResidentPicker picker;
    private GuardDesk squadDesk;
    private boolean rejectOpen;
    private Screen interrupted;
    private boolean requestedTowns;

    @Nullable
    public ResidentReturn returnPoint() {
        Resident resident = menu.getResident();
        return resident == null ? null : new ResidentReturn(resident, originMode, page,
                work.offset(), work.perks.offset(), work.perks.expanded(), picker);
    }

    @Override
    public void onClose() {
        if (active().back()) return;
        super.onClose();
        if (minecraft == null || minecraft.player == null || minecraft.level == null) return;
        if (picker != null) minecraft.setScreen(picker);
        else if (squadDesk != null) minecraft.setScreen(squadDesk);
        else if (originMode == 1) TownHandbookClient.returnFromResident();
    }

    void completeSelection() {
        super.onClose();
        if (picker != null && minecraft != null && minecraft.player != null) {
            minecraft.setScreen(picker);
            picker.onClose();
        }
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        boolean escape = key == GLFW.GLFW_KEY_ESCAPE;
        if (escape || UiNavigation.inventoryKey(minecraft, key, scan)) {
            onClose();
            return true;
        }
        if (!escape && active().modal()) return true;
        if (!escape && storyPanel() == null && menu.getCarried().isEmpty()
                && (key == GLFW.GLFW_KEY_LEFT || key == GLFW.GLFW_KEY_RIGHT)) {
            switchPage(Math.floorMod(page + (key == GLFW.GLFW_KEY_LEFT ? -1 : 1), TAB_KEYS.length));
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    private float panelScale = 1.0F;
    private int slotPressButton = -1;

    double panelX(double x) {
        // GameRenderer 提供整数 GUI 坐标，输入事件却含小数；缩放前对齐，分界处不能高亮 A 点中 B。
        return this.panelScale == 1.0F ? x : this.leftPos + (Math.floor(x) - this.leftPos) / this.panelScale;
    }

    double panelY(double y) {
        return this.panelScale == 1.0F ? y : this.topPos + (Math.floor(y) - this.topPos) / this.panelScale;
    }

    @Override
    public int getXSize() {
        return Math.round(this.imageWidth * this.panelScale);
    }

    @Override
    public int getYSize() {
        return Math.round(this.imageHeight * this.panelScale);
    }

    /** 打开界面时请求城镇数据（归属页的列表来源）。 */
    @Override
    protected void init() {
        if (rejectOpen) {
            // A late reply may not displace a newer non-container screen.
            super.onClose();
            if (interrupted != null && !(interrupted instanceof AbstractContainerScreen<?>)) {
                minecraft.setScreen(interrupted);
            }
            return;
        }
        // 按页决定面板高度（必须在 super.init() 之前：leftPos/topPos 由它算）。
        // 归属页只留列表；工作按实际职业内容定高，学者仍显示玩家背包。
        this.imageWidth = ResidentMenu.GUI_WIDTH;

        this.imageHeight = active().preferredHeight();
        super.init();
        // 窗口无法容纳面板时一起缩放，不改变各页槽位和鼠标坐标的逻辑尺寸。
        this.panelScale = Math.min(1.0F, Math.min(Math.max(1, this.height) / (float) this.imageHeight,
                Math.max(1, this.width) / (float) this.imageWidth));
        this.leftPos = (this.width - getXSize()) / 2;
        this.topPos = (this.height - getYSize()) / 2;

        // 原版悬停槽在下一帧才重算。旧位置上的数字键、松手和拖分不能穿到新布局。
        this.hoveredSlot = null;
        this.slotPressButton = -1;
        this.isQuickCrafting = false;
        this.quickCraftSlots.clear();
        clearDraggingState();

        active().resize();
        reportSnapshotDiscovery();
        if (!requestedTowns) {
            requestedTowns = true;
            ModNetworking.sendToServer(new ModNetworking.HandbookRequestPayload());
        }

        BmfTown.LOGGER.debug("[BmfTown] 打开镇民面板，实体={}，页={}",
                this.menu.getResident() == null ? "null" : this.menu.getResident().getName().getString(),
                this.page);
    }

    private void switchPage(int newPage) {
        active().leave();
        this.page = newPage;
        // ResidentMenu uses this page to deactivate hidden slots, not just to hide their sprites.
        ResidentMenu.CLIENT_PAGE = newPage;
        this.rebuildWidgets();
        active().enter();
    }

    @Override
    protected void renderBg(GuiGraphics gfx, float partialTick, int mouseX, int mouseY) {
        int x = this.leftPos;
        int y = this.topPos;

        INVENTORY.frame(gfx, x, y, this.imageWidth, this.imageHeight);

        if (portraitVisible()) {
            ResidentPortrait.draw(gfx, menu.getResident(), font, x, y, mouseX, mouseY);
        }

        // ---- 左上角页签（创造模式物品栏那种"标签页"） ----
        drawTabs(gfx, mouseX, mouseY);

        if (menu.getResident() != null || page == PAGE_INFO) active().background(gfx, mouseX, mouseY);
        boolean invVisible = inventoryVisible();
        if (invVisible) {
            gfx.blit(INVENTORY_TEXTURE,
                    x + VANILLA_DEST_X, y + ResidentMenu.PLAYER_INV_Y - 1,
                    VANILLA_CELL_U, VANILLA_CELL_V,
                    VANILLA_W, 3 * ResidentMenu.SLOT_SIZE,
                    256, 256);

            gfx.blit(INVENTORY_TEXTURE,
                    x + VANILLA_DEST_X, y + ResidentMenu.HOTBAR_Y - 1,
                    VANILLA_CELL_U, VANILLA_HOTBAR_V,
                    VANILLA_W, ResidentMenu.SLOT_SIZE,
                    256, 256);
        }
    }

    void blitCell(GuiGraphics gfx, Slot slot) {
        // 槽位坐标是 16×16 物品区的左上角；格子贴图（含 1px 边框）要往外扩 1px
        gfx.blit(INVENTORY_TEXTURE,
                this.leftPos + slot.x - 1, this.topPos + slot.y - 1,
                VANILLA_CELL_U, VANILLA_CELL_V,
                ResidentMenu.SLOT_SIZE, ResidentMenu.SLOT_SIZE,
                256, 256);
    }

    /** A profession can change through a late archive snapshot, not just a tab switch. */
    private boolean refreshWorkGeometry() {
        if (page != PAGE_WORK || imageHeight == work.preferredHeight()) return false;
        rebuildWidgets();
        return true;
    }

    @Override
    public void render(GuiGraphics gfx, int mouseX, int mouseY, float partialTick) {
        refreshWorkGeometry();
        if (this.panelScale == 1.0F) {
            super.render(gfx, mouseX, mouseY, partialTick);
        } else {
            gfx.pose().pushPose();
            try {
                gfx.pose().translate(this.leftPos, this.topPos, 0);
                gfx.pose().scale(this.panelScale, this.panelScale, 1);
                gfx.pose().translate(-this.leftPos, -this.topPos, 0);
                super.render(gfx, Mth.floor(panelX(mouseX)), Mth.floor(panelY(mouseY)), partialTick);
            } finally {
                gfx.pose().popPose();
            }
        }
        // 槽位 tooltip：1.21.1 的 AbstractContainerScreen.render() 本体不画
        // tooltip——原版箱子/背包界面都是各屏幕在 render() 里显式补一刀
        // （ContainerScreen/InventoryScreen 同款）。漏了这一刀 = 玩家背包/
        // 镇民背包/装备行/书稿槽悬停全无提示（恐怖手记/学者写的书看不出是啥）。
        // 隐形格子不提示：归属页/工作页藏起来的镇民格子按"隐形搬运"设计
        // 可以盲拿盲放，但如果悬停时冒出看不见的物品名会让人困惑——跳过。
        Slot hovered = this.hoveredSlot;
        if (hovered != null && slotHiddenOnCurrentPage(hovered)) {
            return;
        }
        if (!active().modal()) this.renderTooltip(gfx, mouseX, mouseY);
    }

    /** 透明底幕和 tooltip 按真实屏幕绘制，不随容器缩小。 */
    @Override
    public void renderTransparentBackground(GuiGraphics gfx) {
        if (this.panelScale == 1.0F) {
            super.renderTransparentBackground(gfx);
            return;
        }
        gfx.pose().pushPose();
        gfx.pose().translate(this.leftPos, this.topPos, 0);
        restoreScreenPose(gfx);
        super.renderTransparentBackground(gfx);
        gfx.pose().popPose();
    }

    void restoreScreenPose(GuiGraphics gfx) {
        gfx.pose().scale(1.0F / this.panelScale, 1.0F / this.panelScale, 1);
        gfx.pose().translate(-this.leftPos, -this.topPos, 0);
    }

    /** 当前页被列表顶替而隐藏的格子（与 {@link #renderSlot} 的隐藏条件同源）。 */
    private boolean slotHiddenOnCurrentPage(Slot slot) {
        if (this.page == PAGE_TOWN && slot.y < ResidentMenu.PLAYER_INV_Y) {
            return true;
        }
        return this.page == PAGE_WORK && slot.y < ResidentMenu.PLAYER_INV_Y
                && !ResidentMenu.isWipSlot(slot);
    }

    @Override
    public void renderSlot(GuiGraphics gfx, Slot slot) {
        if (!slotHiddenOnCurrentPage(slot)) super.renderSlot(gfx, slot);
    }

    @Override
    protected void renderLabels(GuiGraphics gfx, int mouseX, int mouseY) {
        if (this.menu.getResident() == null) {
            // 客户端没拿到实体（比如走远了）——显示提示而不是崩
            boolean info = page == PAGE_INFO;
            int y = info ? ResidentMenu.STATS_Y + 12 : (ResidentMenu.PANEL_Y + imageHeight - 8) / 2;
            drawFittedInfoText(gfx, I18n.get("gui.bmfstown.resident.syncing"), TEXT_PAD, y,
                    imageWidth - 2 * TEXT_PAD,
                    info ? com.bmf.bmfstown.client.ui.UiTheme.CHARCOAL.muted() : INVENTORY.muted());
            drawBottomLabels(gfx, info);
            return;
        }

        active().labels(gfx, mouseX, mouseY);
        drawBottomLabels(gfx, this.page == PAGE_INFO);
    }

    void renderScreenTooltip(GuiGraphics gfx, List<Component> lines, int absX, int absY) {
        gfx.pose().pushPose();
        restoreScreenPose(gfx);
        gfx.renderComponentTooltip(this.font, lines,
                this.leftPos + Math.round((absX - this.leftPos) * this.panelScale),
                this.topPos + Math.round((absY - this.topPos) * this.panelScale));
        gfx.pose().popPose();
    }

    private boolean inventoryVisible() {
        return page == PAGE_INFO || (page == PAGE_WORK && work.currentProfession() == ProfessionType.SCHOLAR);
    }

    private void drawBottomLabels(GuiGraphics gfx, boolean infoPage) {
        boolean invVisible = inventoryVisible();
        if (!invVisible) {
            return;
        }
        int labelY = infoPage ? ResidentMenu.INFO_INV_LABEL_Y : ResidentMenu.PLAYER_INV_Y - 10;
        gfx.drawString(this.font, INVENTORY_LABEL, ResidentMenu.PANEL_X, labelY, 0x404040, false);
        if (!infoPage) {
            return;
        }
        drawFittedInfoText(gfx, RESIDENT_BAG_LABEL.getString(), ResidentMenu.BAG_LABEL_X,
                ResidentMenu.BAG_LABEL_Y, this.imageWidth - ResidentMenu.PANEL_X - ResidentMenu.BAG_LABEL_X, 0x373737);
    }

    void drawFittedInfoText(GuiGraphics gfx, String text, int x, int y, int width, int color) {
        int measured = this.font.width(text);
        if (measured <= width) {
            gfx.drawString(this.font, text, x, y, color, false);
            return;
        }
        float scale = (float) width / measured;
        gfx.pose().pushPose();
        gfx.pose().translate(x, y + this.font.lineHeight * (1 - scale) / 2, 0);
        gfx.pose().scale(scale, scale, 1);
        gfx.drawString(this.font, text, 0, 0, color, false);
        gfx.pose().popPose();
    }

    /** 菜单构造时一次性读取的来源：0=实体交互 1=手册 2=伪装 4=见习。 */
    public static int REOPEN_TARGET = 0;

    /**
     * 切换到非容器 Screen 前调用：显式关闭容器菜单。
     *
     * <p>直接 {@code setScreen} 替换容器屏<b>不会</b>触发 closeContainer，
     * 服务端交互锁（interactingPlayer + FaceInteractingPlayerGoal 占用 MOVE/LOOK）
     * 会一直残留，冻结带路/工作等 Goal——簿记员"选完物品不走，重开面板才走"
     * 的实测根因（v0.8.1）。重开面板"治好"它纯属巧合（openMenu 内部先关旧容器）。
     */
    void closeContainerBeforeSwitch() {
        if (this.minecraft != null && this.minecraft.player != null
                && this.minecraft.player.containerMenu != null
                && this.minecraft.player.containerMenu != this.minecraft.player.inventoryMenu) {
            this.minecraft.player.closeContainer();
        }
    }

    private static final String[] TAB_KEYS = {
            "gui.bmfstown.resident.tab.info",
            "gui.bmfstown.resident.tab.town",
            "gui.bmfstown.resident.tab.work",
            "gui.bmfstown.resident.tab.stats",
            "gui.bmfstown.resident.tab.hobby",
            "gui.bmfstown.resident.tab.thoughts",
            "gui.bmfstown.resident.tab.knowledge"};
    private static final String[] TAB_GUIDE_KEYS = {
            "handbook", "visitors_adopt", "professions", "chronicle",
            "axes", "conversation", "knowledge"};
    private static final int TAB_MARGIN = 6;
    private static final int TAB_GAP = 1;
    private static final int TAB_TOP = 4;
    private static final int TAB_HEIGHT = ResidentMenu.PANEL_Y - TAB_TOP;
    private static final int GUIDE_BUTTON = 12;
    private record TabStrip(int[] edges, String[] names) {
        int left(int i) { return edges[i] + i * TAB_GAP; }
        int width(int i) { return edges[i + 1] - edges[i]; }
    }

    /** Both outer margins are fixed. Give long localizations more space without leaving the frame. */
    private TabStrip tabStrip() {
        int count = TAB_KEYS.length;
        int available = imageWidth - 2 * TAB_MARGIN - GUIDE_BUTTON - 2 - (count - 1) * TAB_GAP;
        String[] names = new String[count];
        int[] weights = new int[count];
        int total = 0;
        for (int i = 0; i < count; i++) {
            names[i] = I18n.get(TAB_KEYS[i]);
            weights[i] = Math.max(20, font.width(names[i]) + 4);
            total += weights[i];
        }
        int[] edges = new int[count + 1];
        int sum = 0;
        edges[0] = TAB_MARGIN;
        for (int i = 0; i < count; i++) {
            sum += weights[i];
            edges[i + 1] = TAB_MARGIN + available * sum / total;
        }
        return new TabStrip(edges, names);
    }
    boolean portraitVisible() {
        return page == PAGE_INFO && menu.getResident() != null && !menu.getResident().isRemoved()
                && panelScale == 1.0F && leftPos >= ResidentPortrait.WIDTH + 10
                && height >= imageHeight + 8;
    }

    @Override
    protected boolean hasClickedOutside(double mouseX, double mouseY, int guiLeft, int guiTop, int button) {
        if (portraitVisible() && ResidentPortrait.contains(guiLeft, guiTop, mouseX, mouseY)) return false;
        return super.hasClickedOutside(mouseX, mouseY, guiLeft, guiTop, button);
    }

    private void drawTabs(GuiGraphics gfx, int mouseX, int mouseY) {
        int y = topPos + TAB_TOP;
        TabStrip tabs = tabStrip();
        INVENTORY.rule(gfx, leftPos + TAB_MARGIN, y + TAB_HEIGHT - 1, imageWidth - 2 * TAB_MARGIN);
        for (int i = 0; i < TAB_KEYS.length; i++) {
            int x = leftPos + tabs.left(i);
            int w = tabs.width(i);
            boolean active = page == i;
            boolean over = mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + TAB_HEIGHT;
            INVENTORY.tab(gfx, x, y, w, TAB_HEIGHT, over, active);
            String name = tabs.names()[i];
            int textW = Math.min(w - 3, font.width(name));
            drawFittedInfoText(gfx, name, x + (w - textW) / 2, y + 2, textW,
                    active ? INVENTORY.title() : INVENTORY.ink());
        }
        int qx = leftPos + imageWidth - TAB_MARGIN - GUIDE_BUTTON;
        boolean qOver = mouseX >= qx && mouseX < qx + GUIDE_BUTTON
                && mouseY >= y && mouseY < y + TAB_HEIGHT;
        INVENTORY.button(gfx, qx, y, GUIDE_BUTTON, TAB_HEIGHT, qOver, true);
        gfx.drawString(font, "?", qx + 4, y + 2, qOver ? INVENTORY.title() : INVENTORY.ink(), false);
    }

    private boolean clickGuide(double mouseX, double mouseY) {
        int y = topPos + TAB_TOP;
        int qx = leftPos + imageWidth - TAB_MARGIN - GUIDE_BUTTON;
        return mouseX >= qx && mouseX < qx + GUIDE_BUTTON
                && mouseY >= y && mouseY < y + TAB_HEIGHT;
    }

    /** 相关镇民界面的问号：直达本页对应的指南条目，关闭后凭票据重开原容器。 */
    private void openGuideForCurrentPage() {
        ResidentReturn previous = returnPoint();
        closeContainerBeforeSwitch();
        GuideClient.openAt(TAB_GUIDE_KEYS[Math.max(0, Math.min(page, TAB_GUIDE_KEYS.length - 1))], previous);
    }

    private int observedResidentId = -1;
    private ResidentSnapshot observedSnapshot;
    private String observedTrait = "";
    private boolean observedHasThoughts;
    private String observedStateKey = "";

    /**
     * 查看镇民同步快照时只报告实体 ID，由服务端读取权威数据发现职业、特性、知识书；
     * 仅在打开面板或相关快照内容变化时发送，不每刻构建列表或刷包。
     */
    private void reportSnapshotDiscovery() {
        Resident resident = menu.getResident();
        if (resident == null) return;
        ResidentSnapshot snap = resident.getArchive();
        if (snap == null) return;
        String trait = ClientMoodState.traitOf(resident.getUUID());
        boolean hasThoughts = !ClientMoodState.thoughtsOf(resident.getUUID()).isEmpty();
        if (resident.getId() == observedResidentId && snap == observedSnapshot
                && trait.equals(observedTrait) && hasThoughts == observedHasThoughts) return;
        var ledger = ClientLedgerState.of(resident.getId());
        boolean hasLedger = ledger != null && (ledger.experienceTotal() > 0 || !ledger.experiences().isEmpty());
        String key = resident.getId() + "|" + snap.profession().getSerializedName()
                + "|" + snap.learnedBooks() + "|" + snap.equippedBookId()
                + "|" + snap.hasPreferenceViews() + "|" + (snap.axes() != null)
                + "|" + !snap.skills().isEmpty() + "|" + !snap.perks(snap.profession()).isEmpty()
                + "|" + (snap.totalBooksRead() > 0) + "|" + trait + "|" + hasThoughts + "|" + hasLedger;
        observedResidentId = resident.getId();
        observedSnapshot = snap;
        observedTrait = trait;
        observedHasThoughts = hasThoughts;
        if (key.equals(observedStateKey)) return;
        observedStateKey = key;
        GuideClient.observeResident(resident.getId());
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        reportSnapshotDiscovery();
    }

    private boolean clickTab(double mouseX, double mouseY) {
        int y = topPos + TAB_TOP;
        if (mouseY < y || mouseY >= y + TAB_HEIGHT) return false;
        TabStrip tabs = tabStrip();
        for (int i = 0; i < TAB_KEYS.length; i++) {
            int x = leftPos + tabs.left(i);
            if (mouseX >= x && mouseX < x + tabs.width(i)) {
                if (page != i) switchPage(i);
                return true;
            }
        }
        return false;
    }
    /** 点击是否落在工作页上板某个槽位（GUI 相对坐标 → 绝对判定）。 */
    boolean inRect(double mouseX, double mouseY, int relX, int relY) {
        return super.isHovering(relX, relY, 16, 16, mouseX, mouseY);
    }

    /** 点击是否落在履历页某个面板相对热区内。 */
    boolean buttonContains(int[] rel, double mouseX, double mouseY) {
        return rel != null
                && mouseX >= this.leftPos + rel[0] && mouseX < this.leftPos + rel[0] + rel[2]
                && mouseY >= this.topPos + rel[1] && mouseY < this.topPos + rel[1] + rel[3];
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (refreshWorkGeometry()) return true;
        if (UiNavigation.inventoryMouse(minecraft, button)) {
            onClose();
            return true;
        }
        mouseX = panelX(mouseX);
        mouseY = panelY(mouseY);
        if (portraitVisible() && ResidentPortrait.contains(leftPos, topPos, mouseX, mouseY)) return true;

        ResidentPage tab = active();
        if (button == 0 && !tab.modal() && menu.getCarried().isEmpty() && clickGuide(mouseX, mouseY)) {
            openGuideForCurrentPage();
            return true;
        }
        if (button == 0 && !tab.modal() && menu.getCarried().isEmpty() && clickTab(mouseX, mouseY)) return true;
        if (button == 0 && menu.getCarried().isEmpty() && tab.click(mouseX, mouseY)) return true;
        if (tab.modal()) return true;
        this.slotPressButton = button;
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (refreshWorkGeometry()) return true;
        mouseX = panelX(mouseX);
        mouseY = panelY(mouseY);

        if (button == 0 && active().drag(mouseY)) return true;
        return this.slotPressButton == button
                && super.mouseDragged(mouseX, mouseY, button, dragX / this.panelScale, dragY / this.panelScale);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {

        if (button == 0) active().release();
        if (this.slotPressButton != button) {
            return true;
        }
        this.slotPressButton = -1;
        return super.mouseReleased(panelX(mouseX), panelY(mouseY), button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (refreshWorkGeometry()) return true;
        mouseX = panelX(mouseX);
        mouseY = panelY(mouseY);

        if (active().scroll(mouseX, mouseY, scrollY)) return true;
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    void clickMenu(int buttonId) {
        if (this.minecraft != null && this.minecraft.gameMode != null) {
            this.minecraft.gameMode.handleInventoryButtonClick(this.menu.containerId, buttonId);
        }
    }

    @Override
    protected void renderTooltip(GuiGraphics gfx, int mouseX, int mouseY) {
        super.renderTooltip(gfx, mouseX, mouseY);

        active().tooltip(gfx, mouseX, mouseY);
    }
}
