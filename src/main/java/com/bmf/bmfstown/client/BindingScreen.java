package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiSounds;
import com.bmf.bmfstown.ModDataComponents;
import com.bmf.bmfstown.ModItems;
import com.bmf.bmfstown.book.BookBinding;
import com.bmf.bmfstown.book.BookContent;
import com.bmf.bmfstown.book.BookCredits;
import com.bmf.bmfstown.book.BookDraft;
import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.client.ui.JournalArt;
import com.bmf.bmfstown.client.ui.UiScroll;
import com.bmf.bmfstown.network.BindingNetwork;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.lwjgl.glfw.GLFW;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static com.bmf.bmfstown.client.ui.UiTheme.INVENTORY;

/**
 * One client view for the scholar's personal binding commissions and the
 * bookkeeper's town library binding plan. All authority and material handling
 * stay on the server; the screen only renders the returned view and sends the
 * exact confirmed request.
 */
public final class BindingScreen extends Screen implements com.bmf.bmfstown.client.ui.UiNavigation.LocalCloseControl {

    private static final int TEXT = INVENTORY.ink();
    private static final int MUTED = INVENTORY.muted();
    private static final int TITLE = INVENTORY.title();
    private static final int POSITIVE = INVENTORY.positive();
    private static final int NEGATIVE = INVENTORY.negative();

    private static final int TAB_BOOKS = 0;
    private static final int TAB_ORDERS = 1;
    private static final int TAB_RULES = 2;

    private static final int TOWN_WRITE = 0;
    private static final int TOWN_COPY = 1;
    private static final int TOWN_BIND = 2;
    private static final int FIELD_COUNT = 0;
    private static final int FIELD_MIN = 1;

    private static final int ROW_BOOK_H = 24;
    private static final int ROW_ORDER_H = 24;
    private static final int BTN_H = 18;
    private static final int PAGE_BTN_W = 18;

    private static WeakReference<Screen> openingParent = new WeakReference<>(null);
    private static int openingHandle = Integer.MIN_VALUE;
    private static boolean openingPersonal;
    private static boolean openingCopy;
    private static boolean openingPending;

    private final int handle;
    private final boolean personal;
    private boolean copyOnly;
    private final boolean rulesMode;
    private final Screen parent;
    private final HolderLookup.Provider registries;
    private CompoundTag data = new CompoundTag();
    private List<BindingViewModel.BookRow> books = List.of();
    private List<BindingViewModel.BookRow> shelfBooks = List.of();
    private List<BindingViewModel.OrderRow> orders = List.of();
    private String currentCopy = "";

    private int left;
    private int top;
    private int panelWidth;
    private int panelHeight;

    private int tab;
    private int townTab = TOWN_WRITE;
    private int copyPage;
    private String copyBookStem = "";
    private int activeField = -1;
    private String countText = "1";
    private String minText = "1";
    private boolean bookDetail;
    private int sourceScroll,sourceGrab=-1;
    private final List<TextHint> clipped=new ArrayList<>();
    private record TextHint(int x,int y,int width,String text){}
    private com.bmf.bmfstown.client.ui.UiScroll sourceBar(){
        return com.bmf.bmfstown.client.ui.UiScroll.of(listY(),SOURCE_H*SOURCE_ROWS,SOURCE_ROWS,sourceBooks().size(),sourceScroll);
    }
    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy){
        if (confirm != null) {
            if (button == 0 && confirmGrab >= 0) confirmScroll = confirmBar().drag(y, confirmGrab);
            return true;
        }
        if(button==0&&sourceGrab>=0){sourceScroll=sourceBar().drag(y,sourceGrab);return true;}
        return super.mouseDragged(x,y,button,dx,dy);
    }
    @Override public boolean mouseReleased(double x,double y,int b){sourceGrab=-1;confirmGrab=-1;if(confirm!=null)return true;return super.mouseReleased(x,y,b);}
    private static int rightPanelWidth(){return 206;}
    private final List<net.minecraft.client.gui.navigation.ScreenRectangle> paintedButtons=new ArrayList<>();
    private static WeakReference<ResidentReturn> resumeDraft=new WeakReference<>(null);
    static boolean returningToDraft(ResidentReturn point){
        if(point!=null && resumeDraft.get()==point){resumeDraft.clear();return true;}return false;
    }
    private boolean personalWrite;
    private static boolean openingWrite;
    private int plateX(){return (width-476)/2;}
    private int plateY(){return (height-286)/2;}
    static void openWrite(int handle){open(handle,true); if(openingPending && openingHandle==handle)openingWrite=true;}
    private net.minecraft.world.item.ItemStack manuscript(){
        return parent instanceof ResidentScreen r ? r.getMenu().getSlot(com.bmf.bmfstown.menu.ResidentMenu.WIP_SLOT_INDEX).getItem():ItemStack.EMPTY;
    }
    private com.bmf.bmfstown.book.BookDraft.Perk practice(){
        if (!personalWrite || !(parent instanceof ResidentScreen p) || p.getMenu().getResident()==null
                || p.getMenu().getResident().getWorkMode()!=com.bmf.bmfstown.entity.WorkMode.WRITE) return null;
        var b=manuscript().get(com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get());
        return b!=null && b.isStuck() && b.draft() instanceof com.bmf.bmfstown.book.BookDraft.Perk k ? k:null;
    }
    private int selectedBook;
    private String selectedBookStem = "";
    private int bookPage;
    private int orderPage;
    private int chosenInlay = BindingViewModel.UNSELECTED;
    private int ruleTheme = BookBinding.Theme.ORDINARY.ordinal();
    private int ruleInlay = BindingViewModel.UNSELECTED;
    private String feedback = "";
    private boolean feedbackError;
    private String pendingAction = "";
    private boolean waiting;
    private PendingConfirm confirm;
    private int confirmScroll, confirmGrab = -1;

    private record PendingConfirm(String kind, String key, String title, int theme, int inlay, Component message) {}
    private record FieldSlot(int labelX, int labelW, int boxX, int boxY, int boxW, int boxH) {}

    private BindingScreen(int handle, boolean personal, Screen parent, CompoundTag data,
                          HolderLookup.Provider registries) {
        this(handle, personal, parent, data, registries, false);
    }

    private BindingScreen(int handle, boolean personal, Screen parent, CompoundTag data,
                          HolderLookup.Provider registries, boolean copyOnly) {
        super(Component.translatable("gui.bmfstown.binding.title."
                + (copyOnly ? "copy" : personal ? "personal" : "town")));
        this.handle = handle;
        this.personal = personal;
        this.copyOnly = copyOnly;
        this.parent = parent;
        this.rulesMode = parent instanceof TownProductionScreen plan && plan.bindingRules();
        this.registries = registries;
        this.applySnapshot(data);
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("gui.bmfstown.binding." + key, args);
    }

    private static String text(String key, Object... args) {
        return Component.translatable("gui.bmfstown.binding." + key, args).getString();
    }

    /** Remember the real parent before the first Action=open request. */
    public static void open(int handle, boolean personal) {
        Minecraft game = Minecraft.getInstance();
        if (game.player == null || game.screen == null) return;
        if (!game.player.containerMenu.getCarried().isEmpty()) return;
        if (personal) {
            if (!(game.screen instanceof ResidentScreen resident)
                    || game.player.containerMenu != resident.getMenu()) return;
        } else if (!(game.screen instanceof TownProductionScreen)) {
            return;
        }
        openingWrite = false;
        openingParent = new WeakReference<>(game.screen);
        openingHandle = handle;
        openingPersonal = personal;
        openingCopy = false;
        openingPending = true;
        BindingNetwork.send(handle, personal, BindingViewModel.request("open", "", 0, 0));
    }

    /** Open the personal scholar's continuous copying picker on the work page. */
    public static void openCopy(int handle) {
        Minecraft game = Minecraft.getInstance();
        if (game.player == null || game.screen == null) return;
        if (!game.player.containerMenu.getCarried().isEmpty()) return;
        if (!(game.screen instanceof ResidentScreen resident)
                || game.player.containerMenu != resident.getMenu()) return;
        openingWrite = false;
        openingParent = new WeakReference<>(game.screen);
        openingHandle = handle;
        openingPersonal = true;
        openingCopy = true;
        openingPending = true;
        BindingNetwork.send(handle, true, BindingViewModel.request("open", "", 0, 0));
    }

    public static void receive(int handle, boolean personal, CompoundTag data) {
        Minecraft game = Minecraft.getInstance();
        if (game.player == null || data == null) return;
        Screen current = game.screen;
        if (current instanceof BindingScreen screen
                && screen.handle == handle && screen.personal == personal) {
            screen.accept(data);
            return;
        }
        if (!openingPending || openingHandle != handle || openingPersonal != personal
                || openingParent.get() != current) {
            return;
        }
        boolean copy = openingCopy;
        openingPending = false;
        openingCopy = false;
        openingParent.clear();
        openingHandle = Integer.MIN_VALUE;
        String result = data.getString("Result");
        if (!data.contains("Books", Tag.TAG_LIST) && !data.contains("ShelfBooks", Tag.TAG_LIST)
                && !"ok".equals(result) && !"changed".equals(result)) {
            game.player.displayClientMessage(Component.translatable(BindingViewModel.resultKey(result)), true);
            return;
        }
        if (!game.player.containerMenu.getCarried().isEmpty()) return;
        HolderLookup.Provider regs = game.level == null ? null : game.level.registryAccess();
        var view=new BindingScreen(handle,personal,current,data,regs,copy);
        view.personalWrite=personal && openingWrite;openingWrite=false;game.setScreen(view);
    }

    private void applySnapshot(CompoundTag view) {
        this.data = view == null ? new CompoundTag() : view;
        if (this.data.contains("Books", Tag.TAG_LIST)) {
            this.books = BindingViewModel.readBooks(this.data, registries);
        }
        this.shelfBooks = this.data.contains("ShelfBooks", Tag.TAG_LIST)
                ? BindingViewModel.readBookList(this.data, "ShelfBooks", registries) : List.of();
        this.currentCopy = this.data.contains("CurrentCopy", Tag.TAG_STRING)
                ? this.data.getString("CurrentCopy") : "";
        if (this.data.contains("Orders", Tag.TAG_LIST)) {
            this.orders = BindingViewModel.readOrders(this.data, personal);
        }
    }

    private void accept(CompoundTag view) {
        String previousStem = bookDetail && selectedBook >= 0 && selectedBook < books.size()
                ? books.get(selectedBook).keyStem() : selectedBookStem;
        applySnapshot(view);
        if (confirm != null && !BindingViewModel.confirmStillValid(confirm.kind(),confirm.key(),books,orders)) {
            confirm = null;
            feedbackError = true;
            feedback = text("result.changed");
        }
        if (bookDetail) {
            int found = -1;
            if (!previousStem.isEmpty()) {
                for (int i = 0; i < books.size(); i++) {
                    if (books.get(i).keyStem().equals(previousStem)) {
                        found = i;
                        break;
                    }
                }
            }
            if (found < 0) {
                bookDetail = false;
                chosenInlay = BindingViewModel.UNSELECTED;
                selectedBookStem = "";
            } else {
                selectedBook = found;
                selectedBookStem = books.get(found).keyStem();
            }
        }
        String result = data.getString("Result");
        String action = pendingAction;
        pendingAction = "";
        waiting = false;
        clampPages();
        if (action.isEmpty() || result.isEmpty()) return;
        if ("ok".equals(result)) {
            feedbackError = false;
            feedback = text("success." + action);
            if (!personal && parent instanceof TownProductionScreen plan && !"open".equals(action)) {
                minecraft.setScreen(plan);
                plan.bindingSaved(view.getString("SavedBinding"));
                return;
            }
            if (personal && copyOnly && ("copy".equals(action) || "stopCopy".equals(action))) {
                if (parent != null) minecraft.setScreen(parent);
                else onClose();
                return;
            }
        } else {
            feedbackError = true;
            feedback = Component.translatable(BindingViewModel.resultKey(result)).getString();
        }
    }

    private void send(String action, String key, int theme, int inlay) {
        pendingAction = action;
        waiting = true;
        BindingNetwork.send(handle, personal, BindingViewModel.request(action, key, theme, inlay));
    }

    private void sendScholar(String action, String key, int count, int minimum) {
        pendingAction = action;
        waiting = true;
        BindingNetwork.send(handle, personal, BindingViewModel.copyRequest(action, key, count, minimum));
    }

    private void sendRule(int theme, int inlay) {
        pendingAction = "rule";
        waiting = true;
        BindingNetwork.send(handle, personal, BindingViewModel.ruleRequest(theme, inlay, true));
    }

    @Override
    protected void init() {
        super.init();
        sourceGrab = confirmGrab = -1;
        panelWidth=rightPanelWidth(); panelHeight=202; left=plateX()+220; top=plateY()+40;
        clampPages();
    }

    private int contentTop() {
        return top + 43;
    }

    private int footerY() {
        return top + panelHeight - 24;
    }

    private int contentBottom() {
        return footerY() - 4;
    }

    private int innerX() {
        return left + 6;
    }

    private int innerW() {
        return panelWidth - 12;
    }

    private int tabCount() {
        return personal ? 4 : 3;
    }

    private boolean isTown() {
        return !personal;
    }

    private boolean isTownWrite() {
        return isTown() && townTab == TOWN_WRITE;
    }

    private boolean isTownCopy() {
        return isTown() && townTab == TOWN_COPY;
    }

    private boolean isTownBind() {
        return isTown() && townTab == TOWN_BIND;
    }

    private boolean isCopyList() {
        return copyOnly || isTownCopy();
    }

    private boolean isBindingBooksTab() {
        if (copyOnly) return false;
        if (personal) return tab == TAB_BOOKS;
        return isTownBind() && !rulesMode;
    }

    private boolean isBindingDetail() {
        return isBindingBooksTab() && bookDetail;
    }

    private List<BindingViewModel.BookRow> copyRows() {
        return copyOnly ? shelfBooks : books;
    }

    private BindingViewModel.BookRow copySelected() {
        if (copyBookStem.isEmpty()) return null;
        for (BindingViewModel.BookRow row : copyRows()) {
            if (row.keyStem().equals(copyBookStem)) return row;
        }
        return null;
    }

    private int selectedCopyIndex() {
        if (copyBookStem.isEmpty()) return -1;
        List<BindingViewModel.BookRow> rows = copyRows();
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).keyStem().equals(copyBookStem)) return i;
        }
        return -1;
    }

    private int rowsTop() {
        return contentTop() + 17;
    }

    private int visibleBookRows() {
        return Math.max(1, (contentBottom() - rowsTop()) / ROW_BOOK_H);
    }

    private int visibleOrderRows() {
        return Math.max(1, (contentBottom() - rowsTop()) / ROW_ORDER_H);
    }

    private int copyActionTop() {
        return contentBottom() - 20;
    }

    private int copyHeaderY() {
        if (copyOnly) return contentTop() + 18;
        return contentTop() + 13 + fieldsBlockHeight() + 4;
    }

    private int copyRowsTop() {
        return copyHeaderY() + 17;
    }

    private int visibleCopyRows() {
        return Math.max(1, (copyActionTop() - 2 - copyRowsTop()) / ROW_BOOK_H);
    }

    private int fieldsBlockHeight() {
        return rulesMode && innerW() < 180 ? 32 : 14;
    }

    private FieldSlot fieldSlot(int field) {
        if (!(isTownWrite() || isTownCopy())) return null;
        if (field == FIELD_MIN && !rulesMode) return null;
        int bx = plateX() + 354, by = plateY() + (rulesMode && field == FIELD_COUNT ? 148 : 127);
        return new FieldSlot(innerX(), bx - innerX() - 4, bx, by, 62, 16);
    }

    private String fieldValue(int field) {
        return field == FIELD_COUNT ? countText : minText;
    }

    private void setFieldValue(int field, String value) {
        if (field == FIELD_COUNT) countText = value;
        else minText = value;
    }

    private int fieldAt(double mouseX, double mouseY) {
        for (int field : new int[]{FIELD_COUNT, FIELD_MIN}) {
            FieldSlot slot = fieldSlot(field);
            if (slot != null && inBox(mouseX, mouseY, slot.boxX(), slot.boxY(), slot.boxW(), slot.boxH())) {
                return field;
            }
        }
        return -1;
    }

    private void drawFields(GuiGraphics gfx, int mouseX, int mouseY) {
        drawField(gfx, FIELD_COUNT, rulesMode ? "field.target" : "field.count", mouseX, mouseY);
        if (rulesMode) drawField(gfx, FIELD_MIN, "field.minimum", mouseX, mouseY);
    }

    private void drawField(GuiGraphics gfx, int field, String key, int mouseX, int mouseY) {
        FieldSlot slot = fieldSlot(field);
        if (slot == null) return;
        drawFitted(gfx, text(key), slot.labelX(), slot.labelW(), slot.boxY() + 3, TEXT, false);
        boolean active = activeField == field;
        boolean hover = inBox(mouseX, mouseY, slot.boxX(), slot.boxY(), slot.boxW(), slot.boxH());
        JournalArt.field(gfx, slot.boxX(), slot.boxY(), slot.boxW(), slot.boxH());
        if (active || hover) {
            gfx.renderOutline(slot.boxX(), slot.boxY(), slot.boxW(), slot.boxH(), active ? TEXT : MUTED);
        }
        String shown = fieldValue(field);
        if (active) shown = shown + "_";
        drawFitted(gfx, shown, slot.boxX() + 2, slot.boxW() - 4, slot.boxY() + 3, TEXT, true);
    }

    private void selectField(int field) {
        if (!(isTownWrite() || isTownCopy())) return;
        activeField = field;
    }

    private void appendDigit(char ch) {
        if (activeField < 0 || !(isTownWrite() || isTownCopy()) || !Character.isDigit(ch)) return;
        String current = fieldValue(activeField);
        String next = current.equals("0") ? String.valueOf(ch) : current + ch;
        if (next.length() > 3) return;
        setFieldValue(activeField, next);
        feedback = "";
    }

    private static int parseField(String value) {
        try {
            return value == null || value.isEmpty() ? 0 : Integer.parseInt(value);
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private void submitTownScholar(boolean copy) {
        if (waiting) return;
        int count = parseField(countText);
        int minimum = rulesMode ? parseField(minText) : 0;
        if (!BindingViewModel.validCount(count)
                || (rulesMode && (!BindingViewModel.validCount(minimum) || minimum > count))) {
            feedbackError = true;
            feedback = text(rulesMode ? "error.rule" : "error.count");
            return;
        }
        String key = "";
        if (copy) {
            BindingViewModel.BookRow book = copySelected();
            if (book == null) {
                feedbackError = true;
                feedback = text("error.book");
                return;
            }
            key = book.key();
        }
        feedback = "";
        sendScholar(copy ? "copy" : "write", key, count, minimum);
    }

    private void submitPersonalCopy() {
        if (waiting) return;
        BindingViewModel.BookRow book = copySelected();
        if (book == null) {
            feedbackError = true;
            feedback = text("error.book");
            return;
        }
        feedback = "";
        sendScholar("copy", book.key(), 0, 0);
    }

    private void stopPersonalCopy() {
        if (waiting) return;
        feedback = "";
        sendScholar("stopCopy", "", 0, 0);
    }

    private void clampPages() {
        int bookVisible = visibleBookRows();
        int bookPages = BindingViewModel.pageCount(books.size(), bookVisible);
        bookPage = BindingViewModel.clampPage(bookPage, bookPages);
        int orderVisible = visibleOrderRows();
        int orderPages = BindingViewModel.pageCount(orders.size(), orderVisible);
        orderPage = BindingViewModel.clampPage(orderPage, orderPages);
        int copyVisible = visibleCopyRows();
        int copyPages = BindingViewModel.pageCount(copyRows().size(), copyVisible);
        copyPage = BindingViewModel.clampPage(copyPage, copyPages);
        if (books.isEmpty()) {
            bookDetail = false;
            selectedBook = 0;
            chosenInlay = BindingViewModel.UNSELECTED;
            selectedBookStem = "";
        } else if (bookDetail) {
            selectedBook = Math.clamp(selectedBook, 0, books.size() - 1);
            selectedBookStem = books.get(selectedBook).keyStem();
        }
    }

    private BindingViewModel.BookRow selectedBook() {
        return selectedBook >= 0 && selectedBook < books.size() ? books.get(selectedBook) : null;
    }

    private BindingViewModel.OrderRow orderAt(int index) {
        return index >= 0 && index < orders.size() ? orders.get(index) : null;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void renderBackground(GuiGraphics gfx, int mx, int my, float partialTick) {
        super.renderBackground(gfx, mx, my, partialTick);
        com.bmf.bmfstown.client.ui.Art10.draw(gfx,"plates/bindery",plateX(),plateY(),476,286);
    }

    @Override
    public void render(GuiGraphics gfx, int mouseX, int mouseY, float partialTick) {
        clipped.clear();paintedButtons.clear();
        super.render(gfx, mouseX, mouseY, partialTick);
        if (confirm != null) {
            drawHeader(gfx, -1, -1);
            drawSources(gfx, -1, -1);
            drawConfirm(gfx, mouseX, mouseY);
            return;
        }
        drawHeader(gfx, mouseX, mouseY);
        drawSources(gfx,mouseX,mouseY);
        drawTabs(gfx, mouseX, mouseY);
        if(personalWrite){
            var w=manuscript(); var r=parent instanceof ResidentScreen h ? h.getMenu().getResident() : null;
            if(r!=null){
                if(!w.isEmpty()){gfx.renderItem(w,innerX(),contentTop());drawFitted(gfx,w.getHoverName().getString(),innerX()+20,innerW()-20,contentTop()+4,TITLE,false);}
                int v=r.getArchive().writingPercent();
                drawFitted(gfx,Component.translatable(v<0?"gui.bmfstown.resident.work.scholar_label":"gui.bmfstown.resident.work.scholar_label_percent",v).getString(),innerX(),innerW(),contentTop()+28,TEXT,false);
                if(v>=0){gfx.fill(innerX(),contentTop()+42,innerX()+innerW(),contentTop()+46,0xffc5b79c);gfx.fill(innerX(),contentTop()+42,innerX()+Math.clamp(v,0,100)*innerW()/100,contentTop()+46,0xff36674e);}
                if(practice()!=null)drawActionButton(gfx,mouseX,mouseY,Component.translatable("gui.bmfstown.resident.practice_btn").getString(),true);
            }
        } else if (copyOnly) {
            drawPersonalCopy(gfx, mouseX, mouseY);
        } else if (personal) {
            if (tab == TAB_BOOKS) {
                if (bookDetail) drawBookDetail(gfx, mouseX, mouseY);
                else drawChoose(gfx);
            } else if (tab == TAB_ORDERS) {
                drawOrders(gfx, mouseX, mouseY);
            } else {
                drawRules(gfx, mouseX, mouseY);
            }
        } else if (townTab == TOWN_WRITE) {
            drawTownWrite(gfx, mouseX, mouseY);
        } else if (townTab == TOWN_COPY) {
            drawTownCopy(gfx, mouseX, mouseY);
        } else if (rulesMode) {
            drawRules(gfx, mouseX, mouseY);
        } else if (bookDetail) {
            drawBookDetail(gfx, mouseX, mouseY);
        } else {
            drawChoose(gfx);
        }
        drawFooter(gfx, mouseX, mouseY);
        renderTooltips(gfx, mouseX, mouseY);
    }

    // ------------------------------------------------------------------
    // Shared drawing
    // ------------------------------------------------------------------

    private void drawChoose(GuiGraphics g){
        drawFitted(g,text(books.isEmpty()?(personal?"books.empty.personal":"books.empty.town"):"tab.books"),innerX(),innerW(),contentTop()+5,MUTED,false);
    }
    private List<BindingViewModel.BookRow> sourceBooks(){return copyOnly?shelfBooks:books;}
    private int listX(){return plateX()+52;}
    private int listY(){return plateY()+63;}
    private static final int SOURCE_ROWS=7,SOURCE_H=21,SOURCE_W=141;
    private void drawSources(GuiGraphics g,int mx,int my){
        int x=listX(),y=listY();var rows=sourceBooks();
        drawFitted(g,text("tab.books"),x,SOURCE_W,y-17,TITLE,false);
        g.fill(x,y-4,x+SOURCE_W,y-3,0xffbcab8d);
        if(personalWrite){var w=manuscript();if(!w.isEmpty()){g.renderItem(w,x,y);drawFitted(g,w.getHoverName().getString(),x+21,SOURCE_W-22,y+3,TEXT,false);}return;}
        sourceScroll=Math.clamp(sourceScroll,0,Math.max(0,rows.size()-SOURCE_ROWS));
        for(int j=sourceScroll;j<rows.size()&&j<sourceScroll+SOURCE_ROWS;j++){
            var b=rows.get(j);int yy=y+(j-sourceScroll)*SOURCE_H;
            boolean active=(isCopyList()?copyBookStem:selectedBookStem).equals(b.keyStem()),hover=inBox(mx,my,x,yy,SOURCE_W,SOURCE_H);
            if(active||hover)g.fill(x,yy,x+SOURCE_W-5,yy+SOURCE_H-1,active?0xffd8e2d0:0xffeae1c9);
            g.renderItem(b.stack(),x+2,yy+1);String v=font.plainSubstrByWidth(b.title(),SOURCE_W-27);
            g.drawString(font,v,x+22,yy+5,TEXT,false);

        }
        if(rows.isEmpty())drawFitted(g,text(copyOnly?"books.empty.copy":personal?"books.empty.personal":"books.empty.town"),x,SOURCE_W,y+25,MUTED,false);
        if(rows.size()>SOURCE_ROWS)com.bmf.bmfstown.client.ui.JournalArt.scroll(g,x+SOURCE_W-4,sourceBar());
    }
    private boolean sourceAction(double mx,double my){
        if(!inBox(mx,my,listX(),listY(),SOURCE_W,SOURCE_H*SOURCE_ROWS))return false;
        if(waiting||personalWrite)return true;
        var bar=sourceBar();
        if(mx>=listX()+SOURCE_W-5 && bar.contains(my)){sourceGrab=bar.grab(my);sourceScroll=bar.drag(my,sourceGrab);return true;}
        var rows=sourceBooks();int index=sourceScroll+(int)((my-listY())/SOURCE_H);
        if(index>=rows.size())return true;
        if (isCopyList()) {
            UiSounds.click();
            copyBookStem = rows.get(index).keyStem();
            feedback = "";
        } else if (isBindingBooksTab()) {
            UiSounds.click();
            selectedBook = index;
            selectedBookStem = rows.get(index).keyStem();
            bookDetail = true;
            chosenInlay = BindingViewModel.UNSELECTED;
            feedback = "";
        }
        return true;
    }

    private void drawHeader(GuiGraphics gfx, int mouseX, int mouseY) {
        int refreshW = 44;
        int refreshX = left + panelWidth - 6 - refreshW;
        int refreshY = top + 5;
        int titleAvail = 78;
        String titleText = personalWrite ? Component.translatable("gui.bmfstown.binding.tab.write").getString() : personal ? text(copyOnly ? "title.copy" : "title.personal")
                : Component.translatable("gui.bmfstown.production.kind.scholar").getString();
        drawFitted(gfx, titleText, plateX()+197, titleAvail, plateY()+17, TITLE, true);
        if (confirm != null) return;
        boolean hover = inBox(mouseX, mouseY, refreshX, refreshY, refreshW, 14);
        boolean enabled = !waiting;
        drawButton(gfx, refreshX, refreshY, refreshW, 14, hover, false, enabled);
        drawFitted(gfx, text("refresh"), refreshX + 2, refreshW - 4, refreshY + 3,
                enabled ? TEXT : INVENTORY.disabled(), true);
    }

    private int tabX(int index) {
        int gap = 2;
        int total = innerW();
        int count = Math.max(1, tabCount());
        int w = (total - gap * (count - 1)) / count;
        return innerX() + index * (w + gap);
    }

    private int tabW() {
        int gap = 2;
        int count = Math.max(1, tabCount());
        return (innerW() - gap * (count - 1)) / count;
    }

    private void drawTabs(GuiGraphics gfx, int mouseX, int mouseY) {
        int y = top + 23;
        for (int i = 0; i < tabCount(); i++) {
            int x = tabX(i);
            int w = tabW();
            boolean hover = inBox(mouseX, mouseY, x, y, w, 16);
            boolean active = personal ? (personalWrite?0:copyOnly?1:tab==TAB_BOOKS?2:3)==i : townTab == i;
            drawButton(gfx, x, y, w, 16, hover, active, true);
            String key;
            if (!personal) {
                key = i == TOWN_WRITE ? "tab.write" : i == TOWN_COPY ? "tab.copy" : "tab.bind";
            } else {
                key = switch(i){case 0->"tab.write";case 1->"tab.copy";case 2->"tab.bind";default->"tab.orders";};
            }
            drawFitted(gfx, text(key), x + 2, w - 4, y + 3,
                    active ? ResidentWorkPage.optionInk(true) : TEXT, true);
        }
    }

    private void drawFooter(GuiGraphics gfx, int mouseX, int mouseY) {
        int fy = footerY();
        boolean backHover = inBox(mouseX, mouseY, left + 8, fy, 62, BTN_H);
        drawButton(gfx, left + 8, fy, 62, BTN_H, backHover, false, true);
        drawFitted(gfx, text("back"), left + 10, 58, fy + 5, TEXT, true);
        int messageX = left + 76;
        if (isBindingDetail()) {
            int listX = left + 74;
            boolean listHover = inBox(mouseX, mouseY, listX, fy, 62, BTN_H);
            drawButton(gfx, listX, fy, 62, BTN_H, listHover, false, true);
            drawFitted(gfx, text("list_back"), listX + 2, 58, fy + 5, TEXT, true);
            messageX = left + 140;
        }
        int messageW = Math.max(1, left + panelWidth - 6 - messageX);
        if (!feedback.isEmpty()) {
            drawFitted(gfx, feedback, messageX, messageW, fy + 5, feedbackError ? NEGATIVE : POSITIVE, true);
        }
    }

    private void drawButton(GuiGraphics gfx, int x, int y, int w, int h,
                            boolean hover, boolean active, boolean enabled) {
        if (w < 2 || h < 2) return;
        paintedButtons.add(new net.minecraft.client.gui.navigation.ScreenRectangle(x,y,w,h));
        com.bmf.bmfstown.client.ui.JournalArt.button(gfx,x,y,w,h,hover,enabled,active?"main":"plain");
    }

    private void drawFitted(GuiGraphics gfx, String raw, int x, int width, int y,
                            int color, boolean centered) {
        if (raw == null || raw.isEmpty() || width <= 0) return;
        int available = Math.max(1, width);
        int measured = font.width(raw);
        if(centered && (color==TEXT || color==INVENTORY.disabled()))
            for(var bounds:paintedButtons)if(x>=bounds.left() && x<bounds.right() && y>=bounds.top() && y<bounds.bottom()){color=0xfff9efd9;break;}
        if (measured <= available) {
            gfx.drawString(font, raw, centered ? x + (available - measured) / 2 : x, y, color, false);
            return;
        }
        String fit=font.plainSubstrByWidth(raw,Math.max(1,available-font.width("…")))+"…";
        gfx.drawString(font,fit,x+(centered?Math.max(0,(available-font.width(fit))/2):0),y,color,false);
        clipped.add(new TextHint(x,y,available,raw));
    }

    private static boolean inBox(double mouseX, double mouseY, int x, int y, int w, int h) {
        return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
    }

    private void drawPageHeader(GuiGraphics gfx, int mouseX, int mouseY, int count, int page, int pages) {
        int y = contentTop();
        int prevX = left + panelWidth - 6 - PAGE_BTN_W * 2 - 3;
        int nextX = prevX + PAGE_BTN_W + 3;
        String label = count == 0 ? "" : text(tab == TAB_BOOKS ? "books.page" : "orders.page",
                count, page + 1, pages);
        drawFitted(gfx, label, innerX(), Math.max(1, prevX - 3 - innerX()), y + 2, MUTED, false);
        if (pages <= 1) return;
        boolean prevEnabled = page > 0;
        boolean nextEnabled = page + 1 < pages;
        boolean prevHover = prevEnabled && inBox(mouseX, mouseY, prevX, y, PAGE_BTN_W, 14);
        boolean nextHover = nextEnabled && inBox(mouseX, mouseY, nextX, y, PAGE_BTN_W, 14);
        drawButton(gfx, prevX, y, PAGE_BTN_W, 14, prevHover, false, prevEnabled);
        drawButton(gfx, nextX, y, PAGE_BTN_W, 14, nextHover, false, nextEnabled);
        drawFitted(gfx, text("previous"), prevX + 1, PAGE_BTN_W - 2, y + 3,
                prevEnabled ? TEXT : INVENTORY.disabled(), true);
        drawFitted(gfx, text("next"), nextX + 1, PAGE_BTN_W - 2, y + 3,
                nextEnabled ? TEXT : INVENTORY.disabled(), true);
    }

    private void drawPreview(GuiGraphics gfx, int x, int y, int w, int h,
                             ItemStack template, int inlay, String previewText) {

        if (template == null || template.isEmpty()) {
            drawFitted(gfx, text("preview.empty"), x + 4, w - 8, y + (h - 9) / 2, MUTED, true);
            return;
        }
        int appearance = BindingViewModel.previewAppearance(template, inlay);
        int maxTextW = Math.max(8, w - 56);
        int textW = Math.max(8, Math.min(font.width(previewText), maxTextW));
        int textX = x + (w - textW) / 2;
        int textY = y + (h - 9) / 2;
        if (appearance > 0) {
            BindingArt.label(gfx, textX, textY, textW, 9, appearance);
        }
        drawFitted(gfx, previewText, textX, textW, textY, appearance > 0 ? 0xFFFFF3CF : TEXT, true);
    }

    private int[] materialOptions() {
        return BindingViewModel.materialOptions(personal);
    }

    // ------------------------------------------------------------------
    // Scholar copying / writing panels
    // ------------------------------------------------------------------

    private void drawActionButton(GuiGraphics gfx, int mouseX, int mouseY, String label, boolean enabled) {
        int actionTop = copyActionTop();
        boolean hover = enabled && inBox(mouseX, mouseY, innerX(), actionTop, innerW(), 20);
        drawButton(gfx, innerX(), actionTop, innerW(), 20, hover, true, enabled);
        drawFitted(gfx, label, innerX() + 3, innerW() - 6, actionTop + 6,
                enabled ? ResidentWorkPage.optionInk(true) : INVENTORY.disabled(), true);
    }





    private void drawPersonalCopy(GuiGraphics gfx, int mouseX, int mouseY) {
        int y = contentTop();
        boolean hasCurrent = !currentCopy.isEmpty();
        if (hasCurrent) {
            int stopW = 54;
            int stopX = innerX() + innerW() - stopW;
            drawFitted(gfx, text("copy.current", currentCopy), innerX(),
                    Math.max(1, innerW() - stopW - 4), y + 3, TEXT, false);
            boolean enabled = !waiting;
            boolean hover = enabled && inBox(mouseX, mouseY, stopX, y, stopW, 16);
            drawButton(gfx, stopX, y, stopW, 16, hover, false, enabled);
            drawFitted(gfx, text("copy.stop"), stopX + 2, stopW - 4, y + 4,
                    enabled ? TEXT : INVENTORY.disabled(), true);
        } else {
            drawFitted(gfx, text("copy.none"), innerX(), innerW(), y + 3, MUTED, true);
        }
        var chosen=copySelected();
        if(chosen!=null){
            int yy=copyActionTop()-37;gfx.renderItem(chosen.stack(),innerX(),yy);
            drawFitted(gfx,chosen.title(),innerX()+21,innerW()-22,yy+3,TEXT,false);
        }
        boolean enabled = !waiting && copySelected() != null;
        drawActionButton(gfx, mouseX, mouseY,
                text(hasCurrent ? "action.copy.change" : "action.copy.start"), enabled);
    }

    private void drawScholarHint(GuiGraphics gfx, String key) {
        int y = contentTop();
        for (FormattedCharSequence line : font.split(tr(key), innerW())) {
            if (y + 9 > plateY() + 124) {
                clipped.add(new TextHint(innerX(),contentTop(),innerW(),text(key)));
                break;
            }
            gfx.drawString(font,line,innerX(),y,MUTED,false);
            y += 10;
        }
    }

    private void drawTownWrite(GuiGraphics gfx, int mouseX, int mouseY) {
        drawScholarHint(gfx,rulesMode ? "write.hint.rule" : "write.hint.order");
        drawFields(gfx, mouseX, mouseY);
        boolean enabled = !waiting;
        drawActionButton(gfx, mouseX, mouseY,
                text(rulesMode ? "action.write.rule" : "action.write.order"), enabled);
    }

    private void drawTownCopy(GuiGraphics gfx, int mouseX, int mouseY) {
        drawScholarHint(gfx,rulesMode ? "copy.hint.rule" : "copy.hint.order");
        drawFields(gfx, mouseX, mouseY);
        var chosen=copySelected();
        if(chosen!=null){
            int yy=copyActionTop()-37;gfx.renderItem(chosen.stack(),innerX(),yy);
            drawFitted(gfx,chosen.title(),innerX()+21,innerW()-22,yy+3,TEXT,false);
        }
        boolean enabled = !waiting && copySelected() != null;
        drawActionButton(gfx, mouseX, mouseY,
                text(rulesMode ? "action.copy.rule" : "action.copy.order"), enabled);
    }

    private void drawMaterialRow(GuiGraphics gfx, int x, int y, int w, int cellH,
                                 int selected, int mouseX, int mouseY) {
        int[] options = materialOptions();
        int gap = 2;
        int n = options.length;
        int cellW = (w - gap * (n - 1)) / n;
        if (cellW < 12) cellW = 12;
        boolean hovered = false;
        for (int i = 0; i < n; i++) {
            int value = options[i];
            int cx = x + i * (cellW + gap);
            boolean hover = inBox(mouseX, mouseY, cx, y, cellW, cellH);
            if (hover) hovered = true;
            drawButton(gfx, cx, y, cellW, cellH, hover, selected == value, !waiting);
            ItemStack icon = BindingViewModel.materialIcon(value);
            int iconX = cx + (cellW - 16) / 2;
            int iconY = y + (cellH - 16) / 2;
            gfx.renderItem(icon, iconX, iconY);
        }
        if (hovered) {
            int hoverIndex = -1;
            int rel = (int) Math.floor(mouseX - x);
            if (rel >= 0) {
                int step = cellW + gap;
                int index = rel / Math.max(1, step);
                if (index >= 0 && index < n) {
                    int cellStart = x + index * step;
                    if (mouseX < cellStart + cellW && mouseY >= y && mouseY < y + cellH) {
                        hoverIndex = index;
                    }
                }
            }
            if (hoverIndex >= 0) {
                gfx.renderTooltip(font, Component.translatable(BindingViewModel.materialKey(options[hoverIndex])),
                        mouseX, mouseY);
            }
        }
    }

    private void drawMaterialSummary(GuiGraphics gfx, int y, int selected) {
        String line;
        int color = TEXT;
        if (selected == BindingViewModel.UNSELECTED) {
            line = text("material.unselected");
            color = MUTED;
        } else if (selected == BindingViewModel.REMOVE) {
            line = text("material.summary.remove");
        } else {
            line = text("material.summary", BindingViewModel.materialName(selected));
        }
        drawFitted(gfx, line, innerX(), innerW(), y, color, true);
    }

    // ------------------------------------------------------------------
    // Books tab
    // ------------------------------------------------------------------



    private void drawBookDetail(GuiGraphics gfx, int mouseX, int mouseY) {
        BindingViewModel.BookRow book = selectedBook();
        if (book == null) {
            bookDetail = false;
            return;
        }
        int y = contentTop();
        boolean tight = contentBottom() - contentTop() < 150;
        int lineGap = tight ? 9 : 10;
        drawFitted(gfx, book.title(), innerX(), innerW(), y, TITLE, false);
        drawFitted(gfx, text("book.author", book.authorOrUnknown()),
                innerX(), innerW(), y + lineGap, TEXT, false);
        drawFitted(gfx, text("book.place", book.placeOrDash()),
                innerX(), innerW(), y + lineGap * 2, MUTED, false);
        drawFitted(gfx, text("book.deco", book.decoration()),
                innerX(), innerW(), y + lineGap * 3, MUTED, false);

        int previewTop = y + lineGap * 4 + 2;
        int previewH = tight ? 20 : 28;
        drawPreview(gfx, innerX(), previewTop, innerW(), previewH,
                book.stack(), chosenInlay, book.title());

        int materialTop = previewTop + previewH + 4;
        drawMaterialRow(gfx, innerX(), materialTop, innerW(), 18, chosenInlay, mouseX, mouseY);
        drawMaterialSummary(gfx, materialTop + 21, chosenInlay);

        int actionTop = contentBottom() - 20;
        boolean enabled = chosenInlay != BindingViewModel.UNSELECTED && !waiting;
        boolean hover = enabled && inBox(mouseX, mouseY, innerX(), actionTop, innerW(), 20);
        drawButton(gfx, innerX(), actionTop, innerW(), 20, hover, true, enabled);
        drawFitted(gfx, text(personal ? "action.order.personal" : "action.order.town"),
                innerX() + 3, innerW() - 6, actionTop + 6,
                enabled ? ResidentWorkPage.optionInk(true) : INVENTORY.disabled(), true);
    }

    // ------------------------------------------------------------------
    // Orders tab
    // ------------------------------------------------------------------

    private record RowButtons(int cancelX, int claimX, int btnW, int btnY, int btnH) {}

    private RowButtons orderButtons(int rowX, int rowY, int rowW) {
        int btnW = 40;
        int btnH = 16;
        int btnY = rowY + 3;
        int right = rowX + rowW - 4;
        int claimX = right - btnW;
        int cancelX = personal ? claimX - 3 - btnW : claimX;
        return new RowButtons(cancelX, claimX, btnW, btnY, btnH);
    }

    private void drawOrders(GuiGraphics gfx, int mouseX, int mouseY) {
        int visible = visibleOrderRows();
        int pages = BindingViewModel.pageCount(orders.size(), visible);
        orderPage = BindingViewModel.clampPage(orderPage, pages);
        drawPageHeader(gfx, mouseX, mouseY, orders.size(), orderPage, pages);
        if (orders.isEmpty()) {
            drawFitted(gfx, text("orders.empty"), innerX(), innerW(), contentTop() + 42, MUTED, true);
            return;
        }
        int start = BindingViewModel.pageStart(orderPage, visible);
        int y = rowsTop();
        for (int slot = 0; slot < visible; slot++) {
            int index = start + slot;
            if (index >= orders.size()) break;
            BindingViewModel.OrderRow row = orders.get(index);
            int rowY = y + slot * ROW_ORDER_H;
            boolean hover = inBox(mouseX, mouseY, innerX(), rowY, innerW(), ROW_ORDER_H - 1);
            ResidentJournalPaper.strip(gfx, innerX(), rowY, innerW(), ROW_ORDER_H, hover, false);
            RowButtons r = orderButtons(innerX(), rowY, innerW());
            int labelX = innerX() + 5;
            int labelW = Math.max(1, r.cancelX() - 4 - labelX);
            drawFitted(gfx, row.label(), labelX, labelW, rowY + 7, TEXT, false);
            boolean cancelEnabled = !waiting && row.canCancel();
            boolean cancelHover = cancelEnabled && inBox(mouseX, mouseY,
                    r.cancelX(), r.btnY(), r.btnW(), r.btnH());
            drawButton(gfx, r.cancelX(), r.btnY(), r.btnW(), r.btnH(), cancelHover, false, cancelEnabled);
            drawFitted(gfx, text("orders.cancel"), r.cancelX() + 2, r.btnW() - 4, r.btnY() + 4,
                    cancelEnabled ? TEXT : INVENTORY.disabled(), true);
            if (personal) {
                boolean claimEnabled = !waiting && row.canClaim();
                boolean claimHover = claimEnabled && inBox(mouseX, mouseY,
                        r.claimX(), r.btnY(), r.btnW(), r.btnH());
                drawButton(gfx, r.claimX(), r.btnY(), r.btnW(), r.btnH(), claimHover, false, claimEnabled);
                drawFitted(gfx, text("orders.claim"), r.claimX() + 2, r.btnW() - 4, r.btnY() + 4,
                        claimEnabled ? TEXT : INVENTORY.disabled(), true);
            }
        }
    }

    // ------------------------------------------------------------------
    // Long-term rules tab (bookkeeper only)
    // ------------------------------------------------------------------

    private static final int[] RULE_THEMES = {
            BookBinding.Theme.ORDINARY.ordinal(), BookBinding.Theme.ALCHEMY.ordinal(),
            BookBinding.Theme.KNOWLEDGE.ordinal(), BookBinding.Theme.HORROR.ordinal()
    };

    private void drawRules(GuiGraphics gfx, int mouseX, int mouseY) {
        int y = contentTop();
        drawFitted(gfx, text("rules.hint"), innerX(), innerW(), y, MUTED, false);
        int catY = y + 13;
        int gap = 2;
        int catW = (innerW() - gap * 3) / 4;
        int catH = 18;
        for (int i = 0; i < RULE_THEMES.length; i++) {
            int theme = RULE_THEMES[i];
            int cx = innerX() + i * (catW + gap);
            boolean hover = inBox(mouseX, mouseY, cx, catY, catW, catH);
            boolean active = ruleTheme == theme;
            drawButton(gfx, cx, catY, catW, catH, hover, active, !waiting);
            drawFitted(gfx, BindingViewModel.themeShortName(theme), cx + 2, catW - 4, catY + 5,
                    active ? ResidentWorkPage.optionInk(true) : TEXT, true);
        }
        int actionTop = contentBottom() - 20;
        int previewTop = catY + catH + 4;
        int previewMax = actionTop - previewTop - 12 - 18 - 3 - 10 - 8;
        int previewH = Math.clamp(previewMax, 20, 32);
        String previewLabel = BindingViewModel.themeName(ruleTheme) + " · "
                + (ruleInlay == BindingViewModel.UNSELECTED ? "?" : BindingViewModel.materialName(ruleInlay));
        drawPreview(gfx, innerX(), previewTop, innerW(), previewH,
                sampleBook(ruleTheme), ruleInlay, previewLabel);

        int materialTop = previewTop + previewH + 4;
        drawMaterialRow(gfx, innerX(), materialTop, innerW(), 18, ruleInlay, mouseX, mouseY);
        drawMaterialSummary(gfx, materialTop + 21, ruleInlay);

        boolean enabled = ruleInlay != BindingViewModel.UNSELECTED && !waiting;
        boolean hover = enabled && inBox(mouseX, mouseY, innerX(), actionTop, innerW(), 20);
        drawButton(gfx, innerX(), actionTop, innerW(), 20, hover, true, enabled);
        drawFitted(gfx, text("action.rule"), innerX() + 3, innerW() - 6, actionTop + 6,
                enabled ? ResidentWorkPage.optionInk(true) : INVENTORY.disabled(), true);
    }

    private static ItemStack sampleBook(int themeOrdinal) {
        BookDraft draft = switch (themeOrdinal) {
            case 2 -> new BookDraft.Unlock("unlock.alchemy.haste");
            case 3 -> new BookDraft.Perk("warrior_missile_guard", "warrior", 0, 30);
            case 4 -> new BookDraft.Unlock("horror_glow_lichen#1");
            default -> new BookDraft.Idle(1L);
        };
        ItemStack stack = new ItemStack(ModItems.FINISHED_BOOK.get());
        stack.set(ModDataComponents.BOOK_CONTENT.get(),
                new BookContent(new UUID(0L, 0L), List.of("Preview"), draft, 1L, 1L, true, false));
        return stack;
    }

    // ------------------------------------------------------------------
    // Confirmation overlay
    // ------------------------------------------------------------------

    private record ConfirmLayout(int x, int y) {
        int barX() { return x + 186; }
        int bodyY() { return y + 34; }
        int actionY() { return y + 168; }
        boolean back(double mx, double my) { return inBox(mx,my,x,actionY(),82,BTN_H); }
        boolean accept(double mx, double my) { return inBox(mx,my,x+95,actionY(),95,BTN_H); }
    }
    private ConfirmLayout confirmLayout() { return new ConfirmLayout(plateX()+226, plateY()+48); }
    private static final int BODY_LINES = 9, LINE_STEP = 13;
    private List<FormattedCharSequence> confirmLines() {
        List<FormattedCharSequence> lines = new ArrayList<>();
        if ("cancel".equals(confirm.kind())) {
            lines.addAll(font.split(Component.literal(confirm.title()), 182));
            lines.add(FormattedCharSequence.EMPTY);
        }
        lines.addAll(font.split(confirm.message(), 182));
        return lines;
    }
    private UiScroll confirmBar() {
        return UiScroll.of(confirmLayout().bodyY(), BODY_LINES*LINE_STEP, BODY_LINES, confirmLines().size(), confirmScroll);
    }
    private void drawConfirm(GuiGraphics gfx,int mouseX,int mouseY) {
        var c = confirmLayout();
        boolean cancel = "cancel".equals(confirm.kind());
        boolean remove = !cancel && confirm.inlay() == BindingViewModel.REMOVE;
        String title = text(remove && "order".equals(confirm.kind()) ? "action.remove" : "confirm.title." + confirm.kind());
        drawFitted(gfx,title,c.x(),190,c.y(),TITLE,false);
        gfx.fill(c.x(),c.y()+13,c.x()+190,c.y()+14,0xffcbb693);
        var lines = confirmLines();
        var bar = UiScroll.of(c.bodyY(), BODY_LINES*LINE_STEP, BODY_LINES, lines.size(), confirmScroll);
        confirmScroll = Math.clamp(confirmScroll,0,bar.maximum());
        for(int i=confirmScroll;i<Math.min(lines.size(),confirmScroll+BODY_LINES);i++)
            gfx.drawString(font,lines.get(i),c.x()+1,c.bodyY()+(i-confirmScroll)*LINE_STEP,TEXT,false);
        JournalArt.scroll(gfx,c.barX(),bar);
        gfx.fill(c.x(),c.actionY()-11,c.x()+190,c.actionY()-10,0xffcbb693);
        drawButton(gfx,c.x(),c.actionY(),82,BTN_H,c.back(mouseX,mouseY),false,true);
        JournalArt.button(gfx,c.x()+95,c.actionY(),95,BTN_H,c.accept(mouseX,mouseY),!waiting,cancel || remove ? "danger":"main");
        drawFitted(gfx,text(cancel?"back":"confirm.no"),c.x()+2,78,c.actionY()+5,0xfff9efd9,true);
        drawFitted(gfx,text(cancel?"confirm.withdraw":"confirm.yes"),c.x()+97,91,c.actionY()+5,0xfff9efd9,true);
    }

    private void openOrderConfirm(BindingViewModel.BookRow book) {
        if (chosenInlay == BindingViewModel.UNSELECTED) return;
        String title = book.title();
        Component message;
        if (chosenInlay == BindingViewModel.REMOVE) {
            message = tr("confirm.remove", title);
        } else if (chosenInlay == BindingViewModel.RANDOM) {
            message = tr("confirm.random", title);
        } else {
            message = tr("confirm.order", title, BindingViewModel.materialName(chosenInlay));
        }
        confirmScroll = 0;
        sourceGrab = confirmGrab = -1;
        confirm = new PendingConfirm("order", book.key(), title,
                BookBinding.theme(book.stack()).ordinal(), chosenInlay, message);
        feedback = "";
    }

    private void openRuleConfirm() {
        if (ruleInlay == BindingViewModel.UNSELECTED) return;
        Component message;
        if (ruleInlay == BindingViewModel.REMOVE) {
            message = tr("confirm.rule_remove", BindingViewModel.themeName(ruleTheme));
        } else {
            message = tr("confirm.rule", BindingViewModel.themeName(ruleTheme),
                    BindingViewModel.materialName(ruleInlay));
        }
        confirmScroll = 0;
        sourceGrab = confirmGrab = -1;
        confirm = new PendingConfirm("rule", "", BindingViewModel.themeName(ruleTheme),
                ruleTheme, ruleInlay, message);
        feedback = "";
    }

    private void openCancelConfirm(BindingViewModel.OrderRow row) {
        confirmScroll = 0;
        sourceGrab = confirmGrab = -1;
        confirm = new PendingConfirm("cancel", row.key(), row.label(), 0, 0,
                tr("confirm.withdraw_question"));
        feedback = "";
    }

    // ------------------------------------------------------------------
    // Tooltips
    // ------------------------------------------------------------------

    private void renderTooltips(GuiGraphics gfx, int mouseX, int mouseY) {
        if (confirm != null) return;
        if(inBox(mouseX,mouseY,listX(),listY(),SOURCE_W-5,SOURCE_H*SOURCE_ROWS)&&!personalWrite){
            var rows=sourceBooks();int index=sourceScroll+(mouseY-listY())/SOURCE_H;
            if(index<rows.size()){
                var row=rows.get(index);tooltip(gfx,text("tooltip.book",row.title(),row.authorOrUnknown(),row.placeOrDash(),row.decoration()),mouseX,mouseY);return;
            }
        }
        for(var h:clipped)if(inBox(mouseX,mouseY,h.x(),h.y(),h.width(),10)){tooltip(gfx,h.text(),mouseX,mouseY);return;}
        if (personal && !copyOnly && tab == TAB_ORDERS) {
            int visible = visibleOrderRows();
            int start = BindingViewModel.pageStart(orderPage, visible);
            for (int slot = 0; slot < visible; slot++) {
                int index = start + slot;
                if (index >= orders.size()) break;
                int rowY = rowsTop() + slot * ROW_ORDER_H;
                BindingViewModel.OrderRow row = orders.get(index);
                RowButtons r = orderButtons(innerX(), rowY, innerW());
                if (!inBox(mouseX, mouseY, innerX() + 5, rowY,
                        Math.max(1, r.cancelX() - 8 - innerX()), ROW_ORDER_H - 1)) continue;
                tooltip(gfx, row.label(), mouseX, mouseY);
                return;
            }
        }
    }

    private void tooltip(GuiGraphics gfx, String full, int mouseX, int mouseY) {
        if (full == null || full.isEmpty()) return;
        int wrap = Math.max(60, Math.min(220, width - 30));
        gfx.renderTooltip(font, font.split(Component.literal(full), wrap), mouseX, mouseY);
    }

    // ------------------------------------------------------------------
    // Clicking / scrolling / keys
    // ------------------------------------------------------------------

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (UiNavigation.inventoryMouse(minecraft, button)) {
            onClose();
            return true;
        }
        if (button != 0) return true;
        if (confirm != null) {
            clickConfirm(mouseX, mouseY);
            return true;
        }
        if (sourceAction(mouseX,mouseY)) return true;
        if(personalWrite){
            if(clickHeader(mouseX,mouseY)||clickTabs(mouseX,mouseY)||clickFooter(mouseX,mouseY))return true;
            var k=practice();
            if(k!=null && parent instanceof ResidentScreen p && inBox(mouseX,mouseY,innerX(),copyActionTop(),innerW(),20)){
                UiSounds.click();
                var previous=p.returnPoint();String title=manuscript().getHoverName().getString();resumeDraft=new WeakReference<>(previous);
                p.switchAfterClosingContainer(()->minecraft.setScreen(new PracticeSelectScreen(handle,k.perkId(),previous).manuscript(title)));
            }
            return true;
        }
        if (isTownWrite() || isTownCopy()) {
            int field = fieldAt(mouseX, mouseY);
            if (field >= 0) {
                activeField = field;
                feedback = "";
                return true;
            }
        }
        activeField = -1;
        if (clickHeader(mouseX, mouseY)) return true;
        if (clickTabs(mouseX, mouseY)) return true;
        if (clickFooter(mouseX, mouseY)) return true;
        if (copyOnly) {
            clickPersonalCopy(mouseX, mouseY);
            return true;
        }
        if (personal) {
            if (tab == TAB_BOOKS) {
                if (bookDetail) clickBookDetail(mouseX, mouseY);
                else { /* choose the facing-page volume first */ }
            } else if (tab == TAB_ORDERS) {
                clickOrders(mouseX, mouseY);
            } else {
                clickRules(mouseX, mouseY);
            }
            return true;
        }
        if (townTab == TOWN_WRITE) {
            if (!waiting && inBox(mouseX, mouseY, innerX(), copyActionTop(), innerW(), 20)) {
                UiSounds.click();
                submitTownScholar(false);
            }
        } else if (townTab == TOWN_COPY) {
            clickTownCopy(mouseX, mouseY);
        } else if (rulesMode) {
            clickRules(mouseX, mouseY);
        } else {
            if (bookDetail) clickBookDetail(mouseX, mouseY);
            else { /* choose the facing-page volume first */ }
        }
        return true;
    }

    private boolean clickHeader(double mouseX, double mouseY) {
        int refreshW = 44;
        int refreshX = left + panelWidth - 6 - refreshW;
        int refreshY = top + 5;
        if (inBox(mouseX, mouseY, refreshX, refreshY, refreshW, 14)) {
            if (!waiting) {
                UiSounds.click();
                feedback = "";
                pendingAction = "open";
                waiting = true;
                BindingNetwork.send(handle, personal, BindingViewModel.request("open", "", 0, 0));
            }
            return true;
        }
        return false;
    }

    private boolean clickTabs(double mouseX, double mouseY) {
        int y = top + 23;
        for (int i = 0; i < tabCount(); i++) {
            if (inBox(mouseX, mouseY, tabX(i), y, tabW(), 16)) {
                if (personal) {
                    if(waiting)return true;
                    UiSounds.click();
                    if(i==0&&!personalWrite&&parent instanceof ResidentScreen r && r.getMenu().getResident()!=null
                            && r.getMenu().getResident().getWorkMode()==com.bmf.bmfstown.entity.WorkMode.COPY)
                        r.clickMenu(com.bmf.bmfstown.menu.ResidentMenu.BTN_TOGGLE_COPY);
                    personalWrite=i==0;copyOnly=i==1;
                    tab=i==3?TAB_ORDERS:TAB_BOOKS;sourceScroll=0;feedback="";
                    if(i!=2){bookDetail=false;chosenInlay=BindingViewModel.UNSELECTED;}
                } else if (townTab != i) {
                    UiSounds.click();
                    townTab = i;
                    feedback = "";
                    bookDetail = false;
                    chosenInlay = BindingViewModel.UNSELECTED;
                    selectedBookStem = "";
                }
                return true;
            }
        }
        return false;
    }

    private boolean clickFooter(double mouseX, double mouseY) {
        int fy = footerY();
        if (inBox(mouseX, mouseY, left + 8, fy, 62, BTN_H)) {
            UiSounds.click();
            onClose();
            return true;
        }
        if (isBindingDetail()
                && inBox(mouseX, mouseY, left + 74, fy, 62, BTN_H)) {
            UiSounds.click();
            bookDetail = false;
            chosenInlay = BindingViewModel.UNSELECTED;
            selectedBookStem = "";
            feedback = "";
            return true;
        }
        return false;
    }





    private void clickPersonalCopy(double mouseX, double mouseY) {
        int y = contentTop();
        if (!currentCopy.isEmpty()) {
            int stopW = 54;
            int stopX = innerX() + innerW() - stopW;
            if (inBox(mouseX, mouseY, stopX, y, stopW, 16)) {
                if (!waiting) { UiSounds.click(); stopPersonalCopy(); }
                return;
            }
        }

        if (inBox(mouseX, mouseY, innerX(), copyActionTop(), innerW(), 20)) {
            if (!waiting && copySelected() != null) { UiSounds.click(); submitPersonalCopy(); }
            return;
        }

    }

    private void clickTownCopy(double mouseX, double mouseY) {

        if (inBox(mouseX, mouseY, innerX(), copyActionTop(), innerW(), 20)) {
            if (!waiting && copySelected() != null) { UiSounds.click(); submitTownScholar(true); }
            return;
        }

    }



    private void clickBookDetail(double mouseX, double mouseY) {
        BindingViewModel.BookRow book = selectedBook();
        if (book == null) return;
        boolean tight = contentBottom() - contentTop() < 150;
        int lineGap = tight ? 9 : 10;
        int previewTop = contentTop() + lineGap * 4 + 2;
        int previewH = tight ? 20 : 28;
        int materialTop = previewTop + previewH + 4;
        int[] options = materialOptions();
        int gap = 2;
        int cellW = (innerW() - gap * (options.length - 1)) / options.length;
        if (cellW < 12) cellW = 12;
        for (int i = 0; i < options.length; i++) {
            int cx = innerX() + i * (cellW + gap);
            if (inBox(mouseX, mouseY, cx, materialTop, cellW, 18)) {
                if (!waiting) {
                    UiSounds.click();
                    chosenInlay = options[i];
                    feedback = "";
                }
                return;
            }
        }
        int actionTop = contentBottom() - 20;
        if (inBox(mouseX, mouseY, innerX(), actionTop, innerW(), 20)) {
            if (chosenInlay != BindingViewModel.UNSELECTED && !waiting) {
                UiSounds.click();
                openOrderConfirm(book);
            }
        }
    }

    private void clickOrders(double mouseX, double mouseY) {
        int visible = visibleOrderRows();
        int pages = BindingViewModel.pageCount(orders.size(), visible);
        int headerY = contentTop();
        int nextX = left + panelWidth - 6 - PAGE_BTN_W;
        int prevX = nextX - PAGE_BTN_W - 3;
        if (pages > 1 && inBox(mouseX, mouseY, prevX, headerY, PAGE_BTN_W, 14)) {
            if (orderPage > 0) { UiSounds.click(); orderPage--; }
            return;
        }
        if (pages > 1 && inBox(mouseX, mouseY, nextX, headerY, PAGE_BTN_W, 14)) {
            if (orderPage + 1 < pages) { UiSounds.click(); orderPage++; }
            return;
        }
        int start = BindingViewModel.pageStart(orderPage, visible);
        for (int slot = 0; slot < visible; slot++) {
            int index = start + slot;
            if (index >= orders.size()) break;
            BindingViewModel.OrderRow row = orders.get(index);
            int rowY = rowsTop() + slot * ROW_ORDER_H;
            RowButtons r = orderButtons(innerX(), rowY, innerW());
            if (inBox(mouseX, mouseY, r.cancelX(), r.btnY(), r.btnW(), r.btnH())) {
                if (!waiting && row.canCancel()) { UiSounds.click(); openCancelConfirm(row); }
                return;
            }
            if (personal && inBox(mouseX, mouseY, r.claimX(), r.btnY(), r.btnW(), r.btnH())) {
                if (!waiting && row.canClaim()) {
                    UiSounds.click();
                    feedback = "";
                    send("claim", row.key(), 0, 0);
                }
                return;
            }
        }
    }

    private void clickRules(double mouseX, double mouseY) {
        int y = contentTop();
        int catY = y + 13;
        int gap = 2;
        int catW = (innerW() - gap * 3) / 4;
        for (int i = 0; i < RULE_THEMES.length; i++) {
            int cx = innerX() + i * (catW + gap);
            if (inBox(mouseX, mouseY, cx, catY, catW, 18)) {
                if (!waiting && ruleTheme != RULE_THEMES[i]) {
                    UiSounds.click();
                    ruleTheme = RULE_THEMES[i];
                    feedback = "";
                }
                return;
            }
        }
        int actionTop = contentBottom() - 20;
        int previewTop = catY + 18 + 4;
        int previewMax = actionTop - previewTop - 12 - 18 - 3 - 10 - 8;
        int previewH = Math.clamp(previewMax, 20, 32);
        int materialTop = previewTop + previewH + 4;
        int[] options = materialOptions();
        int cellW = (innerW() - gap * (options.length - 1)) / options.length;
        if (cellW < 12) cellW = 12;
        for (int i = 0; i < options.length; i++) {
            int cx = innerX() + i * (cellW + gap);
            if (inBox(mouseX, mouseY, cx, materialTop, cellW, 18)) {
                if (!waiting) {
                    UiSounds.click();
                    ruleInlay = options[i];
                    feedback = "";
                }
                return;
            }
        }
        if (inBox(mouseX, mouseY, innerX(), actionTop, innerW(), 20)) {
            if (ruleInlay != BindingViewModel.UNSELECTED && !waiting) { UiSounds.click(); openRuleConfirm(); }
        }
    }

    private void clickConfirm(double mouseX, double mouseY) {
        var c = confirmLayout();
        var bar = confirmBar();
        if(inBox(mouseX,mouseY,c.barX(),bar.top(),4,bar.height()) && bar.maximum()>0) {
            confirmGrab=bar.grab(mouseY);
            confirmScroll=bar.drag(mouseY,confirmGrab);
            return;
        }
        if (c.back(mouseX, mouseY)) { UiSounds.click(); onClose(); return; }
        if(!c.accept(mouseX,mouseY) || waiting)return;
        PendingConfirm pending = confirm;
        confirm = null;
        if (pending == null) return;
        UiSounds.click();
        switch (pending.kind()) {
            case "order" -> send("order", pending.key(), pending.theme(), pending.inlay());
            case "rule" -> sendRule(pending.theme(), pending.inlay());
            case "cancel" -> send("cancel", pending.key(), 0, 0);
            default -> { }
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (confirm != null) {
            confirmScroll = Math.clamp(confirmScroll - (int)Math.signum(scrollY), 0, confirmBar().maximum());
            return true;
        }
        if (scrollY == 0) return true;
        if(inBox(mouseX,mouseY,listX(),listY(),SOURCE_W,SOURCE_H*SOURCE_ROWS)){
            sourceScroll=Math.clamp(sourceScroll-(int)Math.signum(scrollY),0,Math.max(0,sourceBooks().size()-SOURCE_ROWS));return true;
        }
        int direction = scrollY > 0 ? -1 : 1;
        if (isCopyList()) {
            int pages = BindingViewModel.pageCount(copyRows().size(), visibleCopyRows());
            copyPage = BindingViewModel.clampPage(copyPage + direction, pages);
        } else if (isBindingBooksTab() && !bookDetail) {
            int pages = BindingViewModel.pageCount(books.size(), visibleBookRows());
            bookPage = BindingViewModel.clampPage(bookPage + direction, pages);
        } else if (personal && !copyOnly && tab == TAB_ORDERS) {
            int pages = BindingViewModel.pageCount(orders.size(), visibleOrderRows());
            orderPage = BindingViewModel.clampPage(orderPage + direction, pages);
        }
        return true;
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if (confirm != null) return true;
        if (activeField >= 0 && (isTownWrite() || isTownCopy())) {
            if (Character.isDigit(codePoint)) {
                appendDigit(codePoint);
                return true;
            }
            return false;
        }
        return super.charTyped(codePoint, modifiers);
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (confirm != null) {
            if (key == GLFW.GLFW_KEY_ESCAPE || UiNavigation.inventoryKey(minecraft, key, scanCode)) onClose();
            else if(key==GLFW.GLFW_KEY_UP || key==GLFW.GLFW_KEY_DOWN)
                confirmScroll=Math.clamp(confirmScroll+(key==GLFW.GLFW_KEY_UP?-1:1),0,confirmBar().maximum());
            return true;
        }
        if (activeField >= 0 && (isTownWrite() || isTownCopy())) {
            if (key == GLFW.GLFW_KEY_BACKSPACE) {
                String current = fieldValue(activeField);
                if (!current.isEmpty()) {
                    setFieldValue(activeField, current.substring(0, current.length() - 1));
                }
                feedback = "";
                return true;
            }
            if (key == GLFW.GLFW_KEY_ESCAPE || key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
                activeField = -1;
                return true;
            }
        }
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            if (isBindingDetail()) {
                bookDetail = false;
                chosenInlay = BindingViewModel.UNSELECTED;
                selectedBookStem = "";
                feedback = "";
            } else {
                onClose();
            }
            return true;
        }
        if (UiNavigation.inventoryKey(minecraft, key, scanCode)) {
            onClose();
            return true;
        }
        return super.keyPressed(key, scanCode, modifiers);
    }

    @Override
    public void onClose() {
        // NavigationInput routes Esc and the inventory key here before keyPressed.
        if (confirm != null) {
            confirm = null;
            confirmGrab = -1;
            confirmScroll = 0;
            return;
        }
        // The parent screen owns the still-open container/menu. Never close it here:
        // personal binding requests keep validating against that live ResidentMenu.
        if (parent != null) {
            minecraft.setScreen(parent);
        } else {
            super.onClose();
        }
    }
}

/**
 * Pure view-model and request helpers kept free of client-only superclasses so
 * the corresponding GameTest can exercise the same parsing and layout rules.
 */
final class BindingViewModel {
    static final int RANDOM = -1;
    static final int REMOVE = 0;
    static final int UNSELECTED = -2;
    private static final int[] PERSONAL_MATERIALS = {0, 1, 2, 3, 4, 5, 6, 7};
    private static final int[] TOWN_MATERIALS = {-1, 0, 1, 2, 3, 4, 5, 6, 7};

    record BookRow(String key, ItemStack stack, String place) {
        String keyStem() {
            return BindingViewModel.keyStem(key);
        }

        String title() {
            return BindingViewModel.title(stack);
        }

        String author() {
            return BindingViewModel.author(stack);
        }

        String authorOrUnknown() {
            String value = author();
            return value.isEmpty()
                    ? Component.translatable("gui.bmfstown.binding.book.author.unknown").getString() : value;
        }

        String placeOrDash() {
            return place == null || place.isEmpty()
                    ? Component.translatable("gui.bmfstown.binding.place.dash").getString() : place;
        }

        String decoration() {
            return BindingViewModel.decoration(stack);
        }
    }

    record OrderRow(String key, String label, boolean canCancel, boolean canClaim, boolean rule) {}

    private BindingViewModel() {}

    static boolean confirmStillValid(String kind, String exactKey, List<BookRow> books, List<OrderRow> orders) {
        return switch(kind) {
            case "order" -> books.stream().anyMatch(b -> b.key().equals(exactKey));
            case "cancel" -> orders.stream().anyMatch(o -> o.key().equals(exactKey) && o.canCancel());
            case "rule" -> true; // Rule replacement is keyed by theme, not by a physical book.
            default -> false;
        };
    }

    static List<BookRow> readBooks(CompoundTag data, HolderLookup.Provider registries) {
        return readBookList(data, "Books", registries);
    }

    static List<BookRow> readBookList(CompoundTag data, String field, HolderLookup.Provider registries) {
        if (data == null || registries == null) return List.of();
        ListTag list = data.getList(field, Tag.TAG_COMPOUND);
        List<BookRow> result = new ArrayList<>();
        for (Tag raw : list) {
            if (!(raw instanceof CompoundTag row)) continue;
            String key = row.getString("Key");
            if (key.isEmpty() || !row.contains("Stack", Tag.TAG_COMPOUND)) continue;
            ItemStack stack = ItemStack.parseOptional(registries, row.getCompound("Stack"));
            if (stack.isEmpty()) continue;
            result.add(new BookRow(key, stack, row.getString("Place")));
        }
        return List.copyOf(result);
    }

    static List<OrderRow> readOrders(CompoundTag data, boolean personal) {
        if (data == null) return List.of();
        ListTag list = data.getList("Orders", Tag.TAG_COMPOUND);
        List<OrderRow> result = new ArrayList<>();
        for (Tag raw : list) {
            if (!(raw instanceof CompoundTag row)) continue;
            String key = row.getString("Key");
            if (key.isEmpty()) continue;
            String label = row.getString("Label");
            boolean canCancel = row.contains("CanCancel", Tag.TAG_BYTE) ? row.getBoolean("CanCancel")
                    : row.contains("Cancel", Tag.TAG_BYTE) ? row.getBoolean("Cancel") : true;
            boolean canClaim = row.contains("CanClaim", Tag.TAG_BYTE) ? row.getBoolean("CanClaim")
                    : row.contains("Claimable", Tag.TAG_BYTE) ? row.getBoolean("Claimable") : personal;
            boolean rule = "rule".equals(row.getString("Type"));
            result.add(new OrderRow(key, label, canCancel, canClaim, rule));
        }
        return List.copyOf(result);
    }

    static String keyStem(String key) {
        if (key == null) return "";
        int cut = key.lastIndexOf(':');
        return cut < 0 ? key : key.substring(0, cut);
    }

    static CompoundTag request(String action, String key, int theme, int inlay) {
        CompoundTag tag = new CompoundTag();
        tag.putString("Action", action == null ? "" : action);
        tag.putString("Key", key == null ? "" : key);
        tag.putInt("Theme", theme);
        tag.putInt("Inlay", inlay);
        return tag;
    }

    static CompoundTag ruleRequest(int theme, int inlay, boolean replace) {
        CompoundTag tag = request("rule", "", theme, inlay);
        if (replace) tag.putBoolean("Replace", true);
        return tag;
    }

    static CompoundTag copyRequest(String action, String key, int count, int minimum) {
        CompoundTag tag = request(action, key, 0, 0);
        tag.putInt("Count", count);
        tag.putInt("Minimum", minimum);
        return tag;
    }

    static final int MIN_BOUND = 1;
    static final int MAX_BOUND = 999;

    static boolean validCount(int value) {
        return value >= MIN_BOUND && value <= MAX_BOUND;
    }

    static int[] materialOptions(boolean personal) {
        return (personal ? PERSONAL_MATERIALS : TOWN_MATERIALS).clone();
    }

    static boolean validMaterial(boolean personal, int inlay) {
        if (inlay < (personal ? 0 : -1) || inlay >= BookBinding.Inlay.values().length) return false;
        return true;
    }

    static int previewInlay(int selected, int existing) {
        if (selected >= 0 && selected < BookBinding.Inlay.values().length) return selected;
        if (selected == RANDOM) return BookBinding.Inlay.EMERALD.ordinal();
        if (existing >= 0 && existing < BookBinding.Inlay.values().length) return existing;
        return 0;
    }

    static int previewAppearance(ItemStack stack, int selectedInlay) {
        if (stack == null || stack.isEmpty()) return 0;
        BookBinding.Inlay[] all = BookBinding.Inlay.values();
        int existing = BookBinding.inlay(stack).ordinal();
        int index = previewInlay(selectedInlay, existing);
        ItemStack copy = stack.copy();
        BookBinding.set(copy, all[Math.clamp(index, 0, all.length - 1)]);
        return BookBinding.appearance(copy);
    }

    static ItemStack materialIcon(int inlay) {
        if (inlay == RANDOM) return new ItemStack(Items.ENCHANTED_BOOK);
        if (inlay == REMOVE) return new ItemStack(Items.SHEARS);
        BookBinding.Inlay[] all = BookBinding.Inlay.values();
        if (inlay <= 0 || inlay >= all.length) return new ItemStack(Items.BARRIER);
        return new ItemStack(BookBinding.material(all[inlay]));
    }

    static String title(ItemStack stack) {
        return stack == null || stack.isEmpty() ? "" : stack.getHoverName().getString();
    }

    static String author(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return "";
        BookContent content = stack.get(ModDataComponents.BOOK_CONTENT.get());
        if (content == null) return "";
        List<String> names = BookCredits.read(stack, content).names();
        String separator = Component.translatable("gui.bmfstown.binding.book.author.separator").getString();
        return String.join(separator, names);
    }

    static String themeKey(int ordinal) {
        BookBinding.Theme[] values = BookBinding.Theme.values();
        String name = ordinal >= 0 && ordinal < values.length
                ? values[ordinal].name().toLowerCase(Locale.ROOT) : "none";
        return "gui.bmfstown.binding.theme." + name;
    }

    static String inlayKey(int ordinal) {
        BookBinding.Inlay[] values = BookBinding.Inlay.values();
        String name = ordinal >= 0 && ordinal < values.length
                ? values[ordinal].name().toLowerCase(Locale.ROOT) : "none";
        return "gui.bmfstown.binding.inlay." + name;
    }

    static String materialKey(int inlay) {
        if (inlay == RANDOM) return "gui.bmfstown.binding.inlay.random";
        if (inlay == REMOVE) return "gui.bmfstown.binding.action.remove";
        return inlayKey(inlay);
    }

    static String themeName(int ordinal) {
        return Component.translatable(themeKey(ordinal)).getString();
    }

    static String themeShortName(int ordinal) {
        BookBinding.Theme[] values = BookBinding.Theme.values();
        if (ordinal <= 0 || ordinal >= values.length) {
            return Component.translatable("gui.bmfstown.binding.theme.none").getString();
        }
        return Component.translatable("gui.bmfstown.binding.theme.short."
                + values[ordinal].name().toLowerCase(Locale.ROOT)).getString();
    }

    static String materialName(int inlay) {
        return Component.translatable(materialKey(inlay)).getString();
    }

    static String decoration(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return "";
        return themeName(BookBinding.theme(stack).ordinal()) + " · "
                + Component.translatable(inlayKey(BookBinding.inlay(stack).ordinal())).getString();
    }

    static String resultKey(String result) {
        return switch (result == null ? "" : result) {
            case "ok" -> "gui.bmfstown.binding.result.ok";
            case "changed" -> "gui.bmfstown.binding.result.changed";
            case "material" -> "gui.bmfstown.binding.result.material";
            case "book" -> "gui.bmfstown.binding.result.book";
            case "permission" -> "gui.bmfstown.binding.result.permission";
            case "full" -> "gui.bmfstown.binding.result.full";
            case "busy" -> "gui.bmfstown.binding.result.busy";
            case "missing" -> "gui.bmfstown.binding.result.missing";
            default -> "gui.bmfstown.binding.result.unknown";
        };
    }

    static int pageCount(int total, int visible) {
        if (total <= 0) return 1;
        return Math.max(1, (total + Math.max(1, visible) - 1) / Math.max(1, visible));
    }

    static int clampPage(int page, int pages) {
        return Math.clamp(page, 0, Math.max(0, pages - 1));
    }

    static int pageStart(int page, int visible) {
        return Math.max(0, page) * Math.max(1, visible);
    }

    static int panelWidth(int screenWidth) {
        return Math.max(120, Math.min(348, screenWidth - 8));
    }

    static int panelHeight(int screenHeight) {
        return Math.max(120, Math.min(268, screenHeight - 8));
    }
}
