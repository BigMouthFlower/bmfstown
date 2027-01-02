package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiSounds;
import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.client.ui.LoadingHint;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.ResidentSnapshot;
import com.bmf.bmfstown.menu.ResidentMenu;
import com.bmf.bmfstown.menu.ResidentJournalGeometry;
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
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import org.lwjgl.glfw.GLFW;

/** Container host: slots, paper viewport, input routing and the server-backed return ticket.
 * The paper and vanilla slot origins differ only on the work page; all slots keep their original object identity.
 * One page owns each tab's drawing and interactions. No page reimplements slot semantics. */
public class ResidentScreen extends AbstractContainerScreen<ResidentMenu> implements UiNavigation.PaperNavigation {
    private final JournalLayout paper = new JournalLayout();
    private final ResidentWorkPage work = new ResidentWorkPage(this);
    private final ResidentLedgerPage ledger = new ResidentLedgerPage(this);
    private final ResidentProfilePage profile = new ResidentProfilePage(this);
    ModNetworking.LedgerDataPayload currentLedger(Resident resident) { return profile.currentLedger(resident); }
    private final ResidentPage[] pages = {
            profile, new ResidentTownPage(this), work, ledger,
            new ResidentPreferencesPage(this), new ResidentThoughtsPage(this), new ResidentKnowledgePage(this)
    };
    private ResidentPage active() { return pages[page]; }
    StoryPanel storyPanel() { return ledger.storyPanel(); }

    int leftPos() { return paper.left; }
    int topPos() { return paper.top; }
    int imageHeight() { return imageHeight; }
    float panelScale() { return panelScale; }
    boolean profilePage() { return page == PAGE_INFO; }
    boolean armorEyesVisible() { return page == PAGE_INFO && !active().modal(); }
    boolean navigationBlocked() { return !menu.getCarried().isEmpty() || isQuickCrafting || slotPressButton >= 0; }
    private final LoadingHint initialSync = new LoadingHint();
    boolean showLoading() { return initialSync.visible(); }
    boolean journalShowsRect(int x,int y,int w,int h) {
        return paper.paper(x,y) && paper.paper(x+w-1,y+h-1);
    }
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

    private static final ResourceLocation JOURNAL_SLOT = ResourceLocation.fromNamespaceAndPath("bmfstown","textures/gui/ui_art/slot.png");
    private static final ResourceLocation[] EMPTY_EQUIP = {
        null, ResourceLocation.withDefaultNamespace("textures/item/empty_armor_slot_shield.png"),
        ResourceLocation.withDefaultNamespace("textures/item/empty_armor_slot_helmet.png"),
        ResourceLocation.withDefaultNamespace("textures/item/empty_armor_slot_chestplate.png"),
        ResourceLocation.withDefaultNamespace("textures/item/empty_armor_slot_leggings.png"),
        ResourceLocation.withDefaultNamespace("textures/item/empty_armor_slot_boots.png")
    };

    public ResidentScreen(ResidentMenu menu, Inventory playerInventory, Component title) {
        super(menu, playerInventory, title);
        this.imageWidth = JournalLayout.WIDTH;
        this.imageHeight = JournalLayout.HEIGHT;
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
                this.paper.scrollX = previous.paperScrollX;
                this.paper.scrollY = previous.paperScrollY;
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
                work.offset(), work.perks.offset(), work.perks.expanded(), picker, paper.scrollX, paper.scrollY);
    }

    @Override
    public void onClose() {
        if (active().back()) return;
        if (minecraft == null || minecraft.player == null || minecraft.level == null) {
            super.onClose();
            return;
        }
        if (picker == null && squadDesk == null && originMode != 1) {
            if (com.bmf.bmfstown.client.notice.ClientNotices.hasResidentNoticeReturn()) {
                final Screen back = com.bmf.bmfstown.client.notice.ClientNotices.takeResidentNoticeReturn();
                com.bmf.bmfstown.client.ui.CursorHandoff.run(() -> {
                    super.onClose();
                    minecraft.setScreen(new NoticeScreen(back));
                });
                return;
            }
            super.onClose();
            return;
        }
        com.bmf.bmfstown.client.ui.CursorHandoff.run(() -> {
            super.onClose();
            if (picker != null) minecraft.setScreen(picker);
            else if (squadDesk != null) minecraft.setScreen(squadDesk);
            else TownHandbookClient.returnFromResident();
        });
    }

    void completeSelection() {
        if (picker == null || minecraft == null || minecraft.player == null) {
            super.onClose();
            return;
        }
        com.bmf.bmfstown.client.ui.CursorHandoff.run(() -> {
            super.onClose();
            minecraft.setScreen(picker);
            picker.onClose();
        });
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        boolean escape = key == GLFW.GLFW_KEY_ESCAPE;
        if (escape || UiNavigation.inventoryKey(minecraft, key, scan)) {
            onClose();
            return true;
        }
        if (!escape && active().modal()) {
            if (active() == profile) profile.keyMimic(key);
            return true;
        }
        if (!escape && storyPanel() == null && !navigationBlocked()
                && (key == GLFW.GLFW_KEY_LEFT || key == GLFW.GLFW_KEY_RIGHT)) {
            switchPage(Math.floorMod(page + (key == GLFW.GLFW_KEY_LEFT ? -1 : 1), TAB_KEYS.length));
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    private final float panelScale = 1.0F;
    private static final ResourceLocation[] SHEETS = new ResourceLocation[7];
    static {
        for (int i = 0; i < SHEETS.length; i++) SHEETS[i] = ResourceLocation.fromNamespaceAndPath(
                "bmfstown", "textures/gui/ui_art/journal-mount-" + i + ".png");
    }
    private void movePaper(int dx, int dy) {
        paper.shift(dx, dy); leftPos = paper.left + ResidentJournalGeometry.dx(page); topPos = paper.top + ResidentJournalGeometry.dy(page);
        hoveredSlot = null;
    }
    private boolean standaloneEditor() { return active() instanceof ResidentWorkPage work && work.fireworkOverlay(); }

    private static final int[] COMPACT = {0,1,2,3,4,5,6,11,7,8,9,10,12};
    private int columns(int row) { return row==0 ? 7 : COMPACT.length-7; }
    private String backCaption() {
        boolean hasParent = picker != null || squadDesk != null || originMode == 1
                || com.bmf.bmfstown.client.notice.ClientNotices.hasResidentNoticeReturn()
                || storyPanel() != null || active().modal();
        return I18n.get(hasParent ? "gui.back" : "mason.bmfstown.decoration.close");
    }
    private int compactIndex(double mx, double my) {
        if (!paper.compact() || my<paper.bottom() || my>=paper.bottom()+32 || mx<paper.x || mx>=paper.x+paper.w) return -1;
        int row=(int)((my-paper.bottom())/16);
        int cols=columns(row), col=0;
        while(col+1<cols && mx>=paper.x+(col+1)*paper.w/cols) col++;
        return COMPACT[row*7+col];
    }
    private String navCaption(int i) {
        if (i < 7) return I18n.get(TAB_KEYS[i]);
        return switch(i) {
            case 7 -> "◀"; case 8 -> "▶"; case 9 -> "▲"; case 10 -> "▼";
            case 11 -> backCaption(); case 12 -> I18n.get("gui.bmfstown.ui.page_help");
            default -> "";
        };
    }
    private void compactBar(GuiGraphics g, int mx, int my) {
        if (!paper.compact()) return;
        int hovered=compactIndex(mx,my), hoveredWidth=0;
        for(int k=0;k<COMPACT.length;k++) {
            int i=COMPACT[k], row=k/7, col=k%7, cols=columns(row);
            int x=paper.x+col*paper.w/cols, y=paper.bottom()+row*16;
            int w=paper.x+(col+1)*paper.w/cols-x;
            if(i==hovered) hoveredWidth=w;
            boolean enabled = !active().modal() || (i>=7 && i<=11);
            boolean hover = i == hovered && (!navigationBlocked() || i>=7 && i<=10 && !isQuickCrafting);
            com.bmf.bmfstown.client.ui.JournalArt.button(g,x,y,w,15,hover,enabled,i==page?"blue":"plain");
            String raw=navCaption(i), label=font.plainSubstrByWidth(raw,Math.max(1,w-3));
            g.drawString(font,label,x+(w-font.width(label))/2,y+3,enabled?0xfffff5d9:0xffc6bba7,false);
        }
        if(hovered>=0 && (!menu.getCarried().isEmpty() || font.width(navCaption(hovered))>hoveredWidth-3)) {
            if(menu.getCarried().isEmpty()) g.renderTooltip(font,Component.literal(navCaption(hovered)),mx,my);
            else { g.renderItem(menu.getCarried(),mx-8,my-8); g.renderItemDecorations(font,menu.getCarried(),mx-8,my-8); }
        }
    }
    private boolean pressCompact(double mx,double my) {
        int i=compactIndex(mx,my);
        if(i<0)return false;
        if (isQuickCrafting || slotPressButton>=0) return true;
        if (!menu.getCarried().isEmpty() && (i<7 || i>10)) return true;
        if (active().modal() && (i<7 || i>=12)) return true;
        if(i<7) { if(i!=page)switchPage(i); }
        else {
            UiSounds.click();
            switch (i) {
                case 7 -> movePaper(-Math.max(32,paper.w/2),0);
                case 8 -> movePaper(Math.max(32,paper.w/2),0);
                case 9 -> movePaper(0,-Math.max(24,paper.h/2));
                case 10 -> movePaper(0,Math.max(24,paper.h/2));
                case 11 -> onClose();
                case 12 -> openGuideForCurrentPage();
            }
        }
        return true;
    }
    // Native press/release must stay paired even when a press misses every slot.
    private int slotPressButton = -1;

    double panelX(double x) {
        return x;
    }

    double panelY(double y) {
        return y;
    }

    @Override
    public int getXSize() {
        return paper.w;
    }

    @Override
    public int getYSize() {
        return paper.h;
    }

    /** 打开界面时请求城镇数据（归属页的列表来源）。 */
    @Override
    protected void init() {
        if (rejectOpen) {
            // A late reply may not displace a newer non-container screen.
            if (interrupted != null && !(interrupted instanceof AbstractContainerScreen<?>)) {
                com.bmf.bmfstown.client.ui.CursorHandoff.run(() -> {
                    super.onClose();
                    minecraft.setScreen(interrupted);
                });
            } else super.onClose();
            return;
        }
        // 按页决定面板高度（必须在 super.init() 之前：leftPos/topPos 由它算）。
        // 归属页只留列表；工作按实际职业内容定高，学者仍显示玩家背包。
        this.imageWidth = JournalLayout.WIDTH;
        this.imageHeight = JournalLayout.HEIGHT;
        super.init();
        paper.arrange(width,height);
        positionPage();
        profile.requestIdentityLedger();
        reportSnapshotDiscovery();
        if (!requestedTowns) {
            requestedTowns = true;
            ModNetworking.sendToServer(new ModNetworking.HandbookRequestPayload());
        }

        BmfTown.LOGGER.debug("[BmfTown] 打开镇民面板，实体={}，页={}",
                this.menu.getResident() == null ? "null" : this.menu.getResident().getName().getString(),
                this.page);
    }

    private void positionPage() {
        // Only the slot origin changes between leaves. Keep the native container and its widgets.
        movePaper(0, 0);
        slotPressButton = -1;
        isQuickCrafting = false;
        quickCraftSlots.clear();
        clearDraggingState();
        active().resize();
    }

    private void switchPage(int newPage) {
        if (newPage == page || navigationBlocked()) return;
        active().leave();
        this.page = newPage;
        // ResidentMenu uses this page to deactivate hidden slots, not just to hide their sprites.
        ResidentMenu.CLIENT_PAGE = newPage;
        positionPage();
        active().enter();
        UiSounds.page();
    }

    @Override
    protected void renderBg(GuiGraphics gfx, float partialTick, int mouseX, int mouseY) {
        gfx.blit(SHEETS[page],paper.left,paper.top,0,0,JournalLayout.WIDTH,JournalLayout.HEIGHT,
                JournalLayout.WIDTH,JournalLayout.HEIGHT);
        if (portraitVisible()) ResidentPortrait.draw(gfx,menu.getResident(),font,paper.left,paper.top,profilePage());
        drawTabs(gfx,mouseX,mouseY);
        if (menu.getResident()!=null || page == PAGE_INFO) active().background(gfx,mouseX,mouseY);
        if (!active().modal())
            for (Slot slot:menu.slots) if (slot.isActive()) {
                blitCell(gfx,slot);
                if (page==PAGE_INFO && slot.index>=0 && slot.index<EMPTY_EQUIP.length
                        && !slot.hasItem() && EMPTY_EQUIP[slot.index]!=null) {
                    gfx.blit(EMPTY_EQUIP[slot.index],leftPos+slot.x,topPos+slot.y,0,0,16,16,16,16);
                }
            }
    }

    void blitCell(GuiGraphics gfx, Slot slot) {
        gfx.blit(JOURNAL_SLOT,leftPos + slot.x - 1,topPos + slot.y - 1,0,0,18,18,18,18);
    }

    @Override
    public void render(GuiGraphics gfx, int mouseX, int mouseY, float partialTick) {
        super.renderTransparentBackground(gfx);
        boolean inside = standaloneEditor() || paper.paper(mouseX,mouseY);
        boolean clipped = !standaloneEditor() && paper.compact();
        if (clipped) gfx.enableScissor(paper.x,paper.y,paper.x+paper.w,paper.y+paper.h);
        try {
            super.render(gfx,inside ? mouseX : -10000,inside ? mouseY : -10000,partialTick);
        } finally { if (clipped) gfx.disableScissor(); }
        if (!standaloneEditor()) compactBar(gfx,mouseX,mouseY);
        if (inside && active() == work && menu.getResident() != null && menu.getCarried().isEmpty()
                && work.productTooltip(gfx, mouseX, mouseY)) return;
        if (inside && !active().modal()) renderTooltip(gfx,mouseX,mouseY);
    }

    /** 透明底幕和 tooltip 按真实屏幕绘制，不随容器缩小。 */
    @Override
    public void renderTransparentBackground(GuiGraphics gfx) {
        // Already drawn before the page scissor; a second pass would darken only the paper bounds.
    }

    void restoreScreenPose(GuiGraphics gfx) {
        gfx.pose().translate(-paper.left,-paper.top,0);
    }

    /** 当前页被列表顶替而隐藏的格子（与 {@link #renderSlot} 的隐藏条件同源）。 */
    private boolean slotHiddenOnCurrentPage(Slot slot) {
        return !slot.isActive() || active().modal();
    }

    @Override
    public void renderSlot(GuiGraphics gfx, Slot slot) {
        if (!slotHiddenOnCurrentPage(slot)) super.renderSlot(gfx, slot);
    }

    @Override
    protected void renderLabels(GuiGraphics gfx, int mouseX, int mouseY) {
        gfx.pose().pushPose();
        try {
        gfx.pose().translate(paper.left-leftPos,paper.top-topPos,0);
        if (menu.getResident()==null) {
            if (showLoading()) drawFittedInfoText(gfx,I18n.get("gui.bmfstown.resident.syncing"),178,46,240,0xff5b5142);
            return;
        }
        if (page != PAGE_WORK) profile.identity(gfx,mouseX,mouseY);
        active().labels(gfx,mouseX,mouseY);
        } finally { gfx.pose().popPose(); }
    }

    void renderScreenTooltip(GuiGraphics gfx, List<Component> lines, int absX, int absY) {
        gfx.pose().pushPose();
        try {
            restoreScreenPose(gfx);
            gfx.renderComponentTooltip(font,lines,absX,absY);
        } finally { gfx.pose().popPose(); }
    }

    void drawFittedInfoText(GuiGraphics gfx, String text, int x, int y, int width, int color) {
        if (width <= 0) return;
        String display = text;
        if (font.width(text)>width) display = font.plainSubstrByWidth(text,Math.max(0,width-font.width("…"))) + "…";
        gfx.drawString(font, display,x,y,color,false);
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

    void switchAfterClosingContainer(Runnable next) {
        com.bmf.bmfstown.client.ui.CursorHandoff.run(() -> {
            closeContainerBeforeSwitch();
            next.run();
        });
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
    boolean portraitVisible() {
        return menu.getResident() != null && !menu.getResident().isRemoved();
    }

    @Override
    protected boolean isHovering(int x,int y,int w,int h,double mx,double my) {
        return !active().modal() && paper.paper(mx,my) && super.isHovering(x,y,w,h,mx,my);
    }

    @Override
    protected boolean hasClickedOutside(double mouseX, double mouseY, int guiLeft, int guiTop, int button) {
        return !paper.paper(mouseX, mouseY) && compactIndex(mouseX,mouseY)<0;
    }

    private void drawTabs(GuiGraphics gfx, int mouseX, int mouseY) {
        for(int i=0;i<TAB_KEYS.length;i++) {
            int x=paper.left+JournalLayout.TABS_X, y=paper.top+JournalLayout.TABS_Y+i*JournalLayout.TAB_STEP;
            var caption = Component.translatable(TAB_KEYS[i]);
            int textWidth = font.width(caption), available = JournalLayout.TAB_W - 5;
            // Keep short tab names whole rather than stranding a single letter on a second line.
            if (textWidth > available && textWidth <= available * 1.6 && !caption.getString().contains(" ")) {
                float factor = (float)available / textWidth;
                gfx.pose().pushPose();
                gfx.pose().translate(x + (JournalLayout.TAB_W - available) * .5F,
                        y + (JournalLayout.TAB_H - font.lineHeight * factor) * .5F, 0);
                gfx.pose().scale(factor, factor, 1);
                gfx.drawString(font, caption, 0, 0, i==page?0xfffff2d2:0xffffe2b4, false);
                gfx.pose().popPose();
                continue;
            }
            var lines=font.split(caption,available);
            int lineCount=Math.min(2,lines.size()), y0=y+(JournalLayout.TAB_H-lineCount*font.lineHeight)/2;
            for(int j=0;j<lineCount;j++) {
                var line=lines.get(j);
                gfx.drawString(font,line,x+(JournalLayout.TAB_W-font.width(line))/2,y0+j*font.lineHeight,
                        i==page?0xfffff2d2:0xffffe2b4,false);
            }
        }
        if(!paper.compact()) {
            var back=ResidentJournalGeometry.BACK;
            int bx=paper.left+back.x(), by=paper.top+back.y();
            boolean hover = !navigationBlocked() && footerContains(back,mouseX,mouseY);
            com.bmf.bmfstown.client.ui.JournalArt.button(gfx,bx,by,back.width(),back.height(),hover,true,"plain");
            centeredFooter(gfx,back,backCaption(),0xfffff5d9);
            String help=I18n.get("gui.bmfstown.ui.page_help");
            gfx.drawString(font,help,paper.left+428-font.width(help),paper.top+19,0xff3d655e,false);
        }
    }

    private boolean footerContains(ResidentJournalGeometry.Rect rect,double mx,double my) {
        if(paper.compact() || !paper.paper(mx,my)) return false;
        return mx>=paper.left+rect.x() && mx<paper.left+rect.x()+rect.width()
                && my>=paper.top+rect.y() && my<paper.top+rect.y()+rect.height();
    }

    private void centeredFooter(GuiGraphics gfx,ResidentJournalGeometry.Rect rect,String caption,int color) {
        int available=rect.width()-2;
        String text=font.width(caption)<=available?caption:
                font.plainSubstrByWidth(caption,Math.max(1,available-font.width("…")))+"…";
        gfx.drawString(font,text,paper.left+rect.x()+(rect.width()-font.width(text))/2,
                paper.top+rect.y()+(rect.height()-font.lineHeight)/2,color,false);
    }

    private boolean clickGuide(double mouseX, double mouseY) {
        if (paper.compact() || navigationBlocked() || active().modal()) return false;
        if(mouseX < paper.left+428-font.width(I18n.get("gui.bmfstown.ui.page_help"))-3 || mouseX >= paper.left+431 || mouseY < paper.top+16 || mouseY >= paper.top+29) return false;
        return true;
    }

    /** 相关镇民界面的问号：直达本页对应的指南条目，关闭后凭票据重开原容器。 */
    private void openGuideForCurrentPage() {
        ResidentReturn previous = returnPoint();
        switchAfterClosingContainer(() -> GuideClient.openAt(
                TAB_GUIDE_KEYS[Math.max(0, Math.min(page, TAB_GUIDE_KEYS.length - 1))], previous));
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
        profile.requestIdentityLedger();
        reportSnapshotDiscovery();
    }

    private boolean clickTab(double mouseX, double mouseY) {
        if (navigationBlocked() || active().modal()) return false;
        if (mouseX < paper.left + JournalLayout.TABS_X || mouseX >= paper.left + JournalLayout.TABS_X + JournalLayout.TAB_W) return false;
        int dy = (int)Math.floor(mouseY-paper.top-JournalLayout.TABS_Y);
        if (dy < 0 || dy >= 7*JournalLayout.TAB_STEP || dy%JournalLayout.TAB_STEP >= JournalLayout.TAB_H) return false;
        int index = dy/JournalLayout.TAB_STEP;
        if(index!=page)switchPage(index);
        return true;
    }
    /** 点击是否落在工作页上板某个槽位（GUI 相对坐标 → 绝对判定）。 */
    boolean inRect(double mouseX, double mouseY, int relX, int relY) {
        return paper.paper(mouseX,mouseY) && mouseX >= paper.left+relX && mouseX < paper.left+relX+16
                && mouseY >= paper.top+relY && mouseY < paper.top+relY+16;
    }

    /** 点击是否落在履历页某个面板相对热区内。 */
    boolean buttonContains(int[] rel, double mouseX, double mouseY) {
        return rel != null && paper.paper(mouseX,mouseY)
                && mouseX >= paper.left+rel[0] && mouseX < paper.left+rel[0]+rel[2]
                && mouseY >= paper.top+rel[1] && mouseY < paper.top+rel[1]+rel[3];
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (UiNavigation.inventoryMouse(minecraft, button)) {
            onClose();
            return true;
        }
        if (standaloneEditor()) {
            if (button == 0 && !navigationBlocked()) active().click(panelX(mouseX),panelY(mouseY));
            return true;
        }
        if(button==0 && pressCompact(mouseX,mouseY)) return true;
        if(!paper.paper(mouseX,mouseY) && paper.compact()) return true;
        if (button==0 && footerContains(ResidentJournalGeometry.BACK,mouseX,mouseY)) {
            if (!navigationBlocked()) { UiSounds.click(); onClose(); }
            return true;
        }
        mouseX = panelX(mouseX);
        mouseY = panelY(mouseY);
        if (!active().modal() && portraitVisible() && ResidentPortrait.contains(paper.left, paper.top, mouseX, mouseY)) {
            return true;
        }

        ResidentPage tab = active();
        if (button == 0 && !tab.modal() && menu.getCarried().isEmpty() && clickGuide(mouseX, mouseY)) {
            UiSounds.click();
            openGuideForCurrentPage();
            return true;
        }
        if (button == 0 && !tab.modal() && menu.getCarried().isEmpty() && clickTab(mouseX, mouseY)) return true;
        if (button == 0 && !navigationBlocked() && tab.click(mouseX, mouseY)) return true;
        if (tab.modal()) return true;
        this.slotPressButton = button;
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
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
        if(!standaloneEditor() && paper.compact() && !isQuickCrafting && slotPressButton<0
                && (compactIndex(mouseX,mouseY)>=0 || hasShiftDown())) {
            if(hasShiftDown() || Math.abs(scrollX)>Math.abs(scrollY))
                movePaper((int)Math.round(-32*(scrollX!=0?scrollX:scrollY)),0);
            else movePaper(0,(int)Math.round(-24*scrollY));
            return true;
        }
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
        if (!menu.getCarried().isEmpty() || active().modal()) return;
        if (hoveredSlot!=null && !slotHiddenOnCurrentPage(hoveredSlot) && hoveredSlot.hasItem()) {
            super.renderTooltip(gfx,mouseX,mouseY);
            return;
        }
        if (footerContains(ResidentJournalGeometry.BACK,mouseX,mouseY)
                && font.width(backCaption())>ResidentJournalGeometry.BACK.width()-2) {
            gfx.renderTooltip(font,Component.literal(backCaption()),mouseX,mouseY); return;
        }
        if (page!=PAGE_WORK && profile.identityTooltip(gfx,mouseX,mouseY)) return;
        if (mouseX >= paper.left+JournalLayout.TABS_X && mouseX < paper.left+JournalLayout.TABS_X+JournalLayout.TAB_W) {
            int dy=mouseY-paper.top-JournalLayout.TABS_Y;
            if(dy>=0 && dy<7*JournalLayout.TAB_STEP && dy%JournalLayout.TAB_STEP<JournalLayout.TAB_H) {
                var tabTitle=Component.translatable(TAB_KEYS[dy/JournalLayout.TAB_STEP]);
                if (font.width(tabTitle)>JournalLayout.TAB_W-5)
                    gfx.renderTooltip(font,tabTitle,mouseX,mouseY);
                return;
            }
        }
        active().tooltip(gfx,mouseX,mouseY);
    }
}
