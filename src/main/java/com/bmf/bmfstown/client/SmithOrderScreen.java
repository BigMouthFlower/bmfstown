package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiSounds;
import com.bmf.bmfstown.client.ui.Art08;
import com.bmf.bmfstown.client.ui.UiButton;
import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.client.ui.UiScroll;
import com.bmf.bmfstown.client.ui.UiTheme;
import com.bmf.bmfstown.network.SmithOrderNetwork;
import com.bmf.bmfstown.smith.SmithGear;
import com.bmf.bmfstown.smithing.SmithOrderGear;
import com.bmf.bmfstown.smithing.SmithOrders;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.StringJoiner;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.network.PacketDistributor;

/** A personal commission ledger. Every quote and withdrawal is decided on the server. */
public final class SmithOrderScreen extends Screen implements UiNavigation.PaperNavigation, ResidentReturn.Source {
    private static final UiTheme THEME = UiTheme.PAPER;

    private static final int TAB_CHOOSE = 0;
    private static final int TAB_COLLECT = 1;
    private static final String PLATE = "plates/smith";
    private static final int GRID_COLS = 5;
    private static final int CELL_H = 20;
    private static final int SERVICE_ROW_H = 21;
    private int gridX, gridTop, rowsVisible, cellW, gridScrollX, paperX, paperRight;
    private int tabY, actionY, contentBottom, serviceTop, headY, pageSize;
    private boolean fullPlate, compactVise;
    private int quoteOffset;
    private int mouseAtX, mouseAtY;

    private void layoutBench() {
        w = Math.min(432, width - 4);
        h = Math.min(288, height - 4);
        fullPlate = w == 432 && h == 288;
        x = (width - w) / 2;
        y = (height - h) / 2;
        gridX = fullPlate ? 48 : 14;
        cellW = fullPlate ? 24 : 20;
        gridScrollX = gridX + GRID_COLS * cellW;
        paperX = fullPlate ? 195 : gridScrollX + 15;
        paperRight = fullPlate ? 378 : w - 14;
        tabY = fullPlate ? 61 : 30;
        gridTop = fullPlate ? 80 : 51;
        actionY = fullPlate ? 225 : h - 35;
        contentBottom = fullPlate ? 194 : actionY - 7;
        headY = gridTop + 7;
        serviceTop = headY + 13;
        compactVise = !fullPlate && w >= 342 && h >= 216;
        int leftBottom = fullPlate ? 215 : compactVise ? h-86 : contentBottom;
        rowsVisible = Math.clamp((leftBottom-gridTop)/CELL_H,1,6);
        pageSize = Math.clamp((leftBottom-gridTop)/29,1,4);
    }


    private static java.lang.ref.WeakReference<Screen> opener = new java.lang.ref.WeakReference<>(null);

    private CompoundTag view;
    private final ResidentReturn parent;
    private TownProductionScreen productionParent;
    private int x;
    private int y;
    private int w;
    private int h;

    private int tab;
    private int page;
    private int timer;
    private int opIndex;
    private final LinkedHashSet<Integer> selected = new LinkedHashSet<>();
    private boolean batchRepair;

    private String label = "";
    private String feedback = "";
    private CompoundTag quote;
    private boolean waiting;
    private UUID cancel = null;
    private EditBox nameEdit;

    private int gridOffset;
    private int serviceOffset;
    private int dragKind;
    private int dragGrab;

    private ItemStack tipStack = ItemStack.EMPTY;
    private List<FormattedCharSequence> tipLines;
    private Component tipText;

    private SmithOrderScreen(CompoundTag view, ResidentReturn parent) {
        super(t("title"));
        this.view = view;
        this.parent = parent;
        if (!view.hasUUID("Smith")) {
            tab = TAB_COLLECT;
        }
    }

    private static Component t(String key, Object... args) {
        return Component.translatable("gui.bmfstown.smith_order." + key, args);
    }

    public static void openResident(int id) {
        opener = new java.lang.ref.WeakReference<>(Minecraft.getInstance().screen);
        var message = new CompoundTag();
        message.putString("Action", "openResident");
        message.putInt("Entity", id);
        PacketDistributor.sendToServer(new SmithOrderNetwork.Request(message));
    }

    public static void receive(CompoundTag view) {
        var game = Minecraft.getInstance();
        if (view.getBoolean("Open")) {
            if (view.contains("MenuEntity")) {
                if (!(game.screen instanceof ResidentScreen resident)
                        || resident != opener.get()
                        || game.player == null
                        || resident.getMenu() != game.player.containerMenu
                        || resident.getMenu().getResident() == null
                        || resident.getMenu().getResident().getId() != view.getInt("MenuEntity")
                        || !resident.getMenu().getCarried().isEmpty()) {
                    return;
                }
                var back = resident.returnPoint();
                opener.clear();
                com.bmf.bmfstown.client.ui.CursorHandoff.run(() -> {
                    game.player.closeContainer();
                    game.setScreen(new SmithOrderScreen(view, back));
                });
                return;
            } else if (view.hasUUID("PlanningRequest")) {
                if (!(game.screen instanceof TownProductionScreen planning)
                        || !planning.takeSmithOpening(view.getUUID("PlanningRequest"))) return;
                var screen=new SmithOrderScreen(view,null);
                screen.productionParent=planning;
                game.setScreen(screen);
                return;
            } else if (game.screen != null && !(game.screen instanceof ChatScreen)) {
                return;
            }
            game.setScreen(new SmithOrderScreen(view, null));
            return;
        }
        if (!(game.screen instanceof SmithOrderScreen screen)
                || !screen.view.getUUID("Session").equals(view.getUUID("Session"))) {
            return;
        }
        screen.view = view;
        if (view.contains("Feedback")) {
            screen.waiting = false;
            screen.feedback = view.getString("Feedback");
            if (view.hasUUID("Quote")) {
                screen.quote = view;
                screen.quoteOffset = 0;
            } else {
                screen.quote = null;
                if ("submitted".equals(screen.feedback)) {
                    screen.tab = TAB_COLLECT;
                    screen.page = 0;
                    screen.cancel = null;
                    screen.selected.clear();
                    screen.batchRepair = false;
                    screen.gridOffset = 0;
                    screen.serviceOffset = 0;
                } else {
                    screen.batchRepair = false;
                }
            }
            screen.redraw();
        } else if (screen.cancel == null && screen.quote == null && !screen.waiting
                && (screen.nameEdit == null || !screen.nameEdit.isFocused())) {
            screen.redraw();
        }
    }

    private void redraw() {
        clearWidgets();
        clearFocus();
        init();
    }

    private String op() {
        return SmithOrders.ACTIONS.get(opIndex);
    }

    private String currentName() {
        return nameEdit == null ? label : nameEdit.getValue();
    }

    private ItemStack stackAt(int slot) {
        if (minecraft == null || minecraft.player == null || slot < 0) {
            return ItemStack.EMPTY;
        }
        var inventory = minecraft.player.getInventory();
        return slot < inventory.getContainerSize() ? inventory.getItem(slot) : ItemStack.EMPTY;
    }

    private List<Integer> gridSlots() {
        var result = new ArrayList<Integer>();
        if (minecraft == null || minecraft.player == null) {
            return result;
        }
        var inventory = minecraft.player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            var stack = inventory.getItem(i);
            if (stack.isEmpty() || !stack.isDamageableItem()) {
                continue;
            }
            result.add(i);
        }
        return result;
    }

    private boolean hasDamagedEquipment() {
        if (minecraft == null || minecraft.player == null) {
            return false;
        }
        var inventory = minecraft.player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            var stack = inventory.getItem(i);
            if (!stack.isEmpty() && stack.isDamageableItem() && stack.isDamaged()
                    && stack.getCount() == 1) {
                return true;
            }
        }
        return false;
    }

    private List<String> allowedOps() {
        var allowed = new HashSet<String>();
        for (Tag raw : view.getList("Allowed", Tag.TAG_STRING)) {
            allowed.add(raw.getAsString());
        }
        var ordered = new ArrayList<String>();
        for (String action : SmithOrders.ACTIONS) {
            if (allowed.contains(action)) {
                ordered.add(action);
            }
        }
        return ordered;
    }

    private List<String> availableServices() {
        var result = new ArrayList<String>();
        if (selected.isEmpty()) {
            return result;
        }
        var stacks = new ArrayList<ItemStack>();
        for (int slot : selected) {
            var stack = stackAt(slot);
            if (stack.isEmpty()) {
                return result;
            }
            stacks.add(stack);
        }
        Set<String> allowed = new HashSet<>(allowedOps());
        for (String action : SmithOrders.ACTIONS) {
            if (!allowed.contains(action)) {
                continue;
            }
            if (action.equals("rename") && selected.size() != 1) {
                continue;
            }
            boolean allSupported = true;
            for (var stack : stacks) {
                boolean supported = switch (action) {
                    case "rename" -> stack.getCount() == 1;
                    case "repair" -> stack.isDamaged();
                    case "repair_wing" -> com.bmf.bmfstown.smith.SmithGear.part(stack, "wing", minecraft.player.registryAccess()).isDamaged();
                    default -> SmithOrderGear.supports(stack, action);
                };
                if (!supported) {
                    allSupported = false;
                    break;
                }
            }
            if (allSupported) {
                result.add(action);
            }
        }
        return result;
    }

    private boolean canRepairAll() {
        if (!view.hasUUID("Smith") || !allowedOps().contains("repair")) {
            return false;
        }
        return hasDamagedEquipment();
    }

    private int rightWidth() { return paperRight-paperX; }
    private int tabX(int index) { return index == 0 ? gridX : paperRight - tabWidth(1); }
    private int tabWidth(int index) {
        return index == 0 ? cellW*5-4 : Math.min(90, rightWidth()/2+10);
    }
    private boolean showCycle() {
        return view.getBoolean("Cycle") && quote == null && cancel == null && !waiting;
    }
    private boolean showNameField() {
        return selected.size() == 1 && availableServices().contains("rename");
    }
    private int serviceCols() { return rightWidth()>=156 ? 2 : 1; }
    private int serviceRows(int total) { return (total+serviceCols()-1)/serviceCols(); }
    private int serviceVisible() {
        int end=contentBottom - (showNameField()?22:0);
        return Math.max(1,(end-serviceTop)/SERVICE_ROW_H);
    }
    private UiScroll serviceBar(int total) {
        int visible = serviceVisible();
        return UiScroll.of(y+serviceTop,visible*SERVICE_ROW_H,visible,serviceRows(total),serviceOffset);
    }
    private UiScroll gridBar(int totalRows) {
        return UiScroll.of(y+gridTop,rowsVisible*CELL_H,rowsVisible,totalRows,gridOffset);
    }

    private int[] selectedSlots() {
        return selected.stream().mapToInt(Integer::intValue).toArray();
    }

    private void send(String action, UUID order) {
        var message = new CompoundTag();
        message.putUUID("Session", view.getUUID("Session"));
        message.putString("Action", action);
        message.putString("Op", op());
        message.putString("Name", currentName());
        message.putInt("Slot", -2);
        if (order != null) {
            message.putUUID("Order", order);
        }
        if (quote != null && quote.hasUUID("Quote")) {
            message.putUUID("Quote", quote.getUUID("Quote"));
        }
        if (action.equals("preview") || action.equals("submit")) {
            if (batchRepair) {
                message.putInt("Slot", -1);
            } else {
                int[] slots = selectedSlots();
                if (slots.length == 1) {
                    message.putInt("Slot", slots[0]);
                } else if (slots.length > 1) {
                    message.putInt("Slot", slots[0]);
                    message.putIntArray("Slots", slots);
                }
            }
        } else if (!selected.isEmpty()) {
            message.putInt("Slot", selected.iterator().next());
        }
        PacketDistributor.sendToServer(new SmithOrderNetwork.Request(message));
    }

    private Button button(int relX, int relY, int width, int height, Component text, Runnable click) {
        Button button = Button.builder(text, pressed -> click.run())
                .bounds(x + relX, y + relY, width, height)
                .build(com.bmf.bmfstown.client.ui.JournalArt.painter("plain"));
        addRenderableWidget(button);
        return button;
    }

    @Override
    protected void init() {
        if (nameEdit != null) {
            label = nameEdit.getValue();
            nameEdit = null;
        }
        clearWidgets();
        clearFocus();
        layoutBench();
        if (showCycle()) {
            String name = view.getString("SmithName");
            if (name.isEmpty()) name=t("choose_smith").getString();
            int sx=fullPlate?217:w/2, sw=fullPlate?106:w/2-12;
            var picker = button(sx,fullPlate?28:6,sw,17,Component.literal("‹ "+name+" ›"),this::cycleSmith);
            picker.setTooltip(net.minecraft.client.gui.components.Tooltip.create(t("switch_smith",name)));
        }
        int bx=fullPlate?160:compactVise?115:10, bw=fullPlate?81:Math.min(85,w/3);
        button(bx,actionY,bw,17,t("back"),this::onClose);
        if (waiting) return;
        int aw=Math.min(108,rightWidth()), ax=paperRight-aw;
        if (quote!=null || cancel!=null) {
            button(ax,actionY,aw,17,t(quote!=null?"submit":"confirm"),quote!=null?this::submitQuote:this::confirmCancel);
            return;
        }
        if (tab==TAB_CHOOSE) {
            button(ax,actionY,aw,17,t("allRepair"),this::repairAll).active=canRepairAll();
            if (showNameField()) {
                nameEdit=addRenderableWidget(new EditBox(font,x+paperX+2,y+contentBottom-18,rightWidth()-4,16,t("name")));
                nameEdit.setMaxLength(50);
                nameEdit.setValue(label);
                nameEdit.setHint(t("name"));
            }
            return;
        }
        var orders=view.getList("Orders",Tag.TAG_COMPOUND);
        int pages=Math.max(1,(orders.size()+pageSize-1)/pageSize);
        page=Math.clamp(page,0,pages-1);
        for(int i=0;i<pageSize && page*pageSize+i<orders.size();i++){
            var order=orders.getCompound(page*pageSize+i);
            boolean done=order.getBoolean("Done");
            button(paperRight-49,gridTop+3+i*29,49,18,t(done?"claim":"cancel"),()->{
                if(done) send("claim",order.getUUID("Id")); else { cancel=order.getUUID("Id"); redraw(); }
            });
        }
        if(pages>1) {
            button(paperX,tabY,15,16,Component.literal("‹"),()->{page--;redraw();}).active=page>0;
            button(paperX+51,tabY,15,16,Component.literal("›"),()->{page++;redraw();}).active=page+1<pages;
        }
        button(ax,actionY,aw,17,t("claimAll"),()->send("claimAll",null));
    }


    private void cycleSmith() {
        feedback = "";
        quote = null;
        cancel = null;
        waiting = false;
        batchRepair = false;
        send("cycleSmith", null);
    }

    private void repairAll() {
        int index = SmithOrders.ACTIONS.indexOf("repair");
        if (index < 0) {
            return;
        }
        opIndex = index;
        batchRepair = true;
        label = currentName();
        quote = null;
        waiting = true;
        feedback = "";
        send("preview", null);
        redraw();
    }

    private void submitQuote() {
        if (quote == null || waiting) {
            return;
        }
        label = currentName();
        waiting = true;
        feedback = "";
        send("submit", null);
        quote = null;
        redraw();
    }

    private void confirmCancel() {
        if (cancel == null) {
            return;
        }
        UUID id = cancel;
        cancel = null;
        feedback = "";
        send("cancel", id);
        redraw();
    }

    private void chooseService(String action) {
        if (!availableServices().contains(action)) {
            return;
        }
        if (action.equals("rename") && selected.size() != 1) {
            return;
        }
        int index = SmithOrders.ACTIONS.indexOf(action);
        if (index < 0) {
            return;
        }
        opIndex = index;
        batchRepair = false;
        label = currentName();
        quote = null;
        waiting = true;
        feedback = "";
        send("preview", null);
        redraw();
    }

    private void switchTab(int next) {
        tab = next;
        page = 0;
        feedback = "";
        dragKind = 0;
        if (next == TAB_CHOOSE) send("hold", null);
        if (next == TAB_COLLECT) {
            timer = 0;
            send("refresh", null);
        }
        redraw();
    }

    private void toggleSlot(int slot) {
        if (!selected.remove(slot)) {
            selected.add(slot);
        }
        feedback = "";
        quote = null;
        waiting = false;
        batchRepair = false;
        redraw();
    }

    @Override
    public void tick() {
        if (getFocused() != null && !children().contains(getFocused())) {
            clearFocus();
        }
        if (tab == TAB_CHOOSE && ++timer >= 30) {
            timer = 0;
            send("hold", null);
        }
        if (tab == TAB_COLLECT && cancel == null && quote == null && !waiting
                && ++timer >= 40) {
            timer = 0;
            send("refresh", null);
        }
    }

    @Override
    public void onClose() {
        if (cancel != null || quote != null || waiting) {
            cancel = null;
            quote = null;
            waiting = false;
            batchRepair = false;
            feedback = "";
            redraw();
            return;
        }
        if (parent != null) {
            parent.reopen(this);
        } else if (productionParent != null && minecraft != null) {
            minecraft.setScreen(productionParent);
        } else {
            super.onClose();
        }
    }

    @Override
    public void removed() {
        if (view != null && view.hasUUID("Session")
                && minecraft != null && minecraft.getConnection() != null) {
            send("close", null);
        }
        super.removed();
    }

    @Override
    public ResidentReturn residentReturn() {
        return parent;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private static boolean inRect(double mx, double my, int rx, int ry, int rw, int rh) {
        return mx >= rx && mx < rx + rw && my >= ry && my < ry + rh;
    }

    private static ItemStack serviceIcon(String action) {
        return switch (action) {
            case "repair" -> new ItemStack(Items.ANVIL);
            case "rename" -> new ItemStack(Items.NAME_TAG);
            case "temper" -> new ItemStack(Items.BLAZE_POWDER);
            case "quench" -> new ItemStack(Items.WATER_BUCKET);
            case "gild", "remove_gild" -> new ItemStack(Items.GOLD_INGOT);
            case "leather", "remove_leather" -> new ItemStack(Items.LEATHER);
            case "chain", "remove_chain" -> new ItemStack(Items.CHAINMAIL_CHESTPLATE);
            case "wing", "remove_wing", "repair_wing" -> new ItemStack(Items.ELYTRA);
            case "mask", "remove_mask" -> new ItemStack(Items.CARVED_PUMPKIN);
            case "lamp", "remove_lamp" -> new ItemStack(Items.LANTERN);
            case "turtle", "remove_turtle" -> new ItemStack(Items.TURTLE_HELMET);
            default -> new ItemStack(Items.IRON_INGOT);
        };
    }

    private ItemStack previewStack() {
        if (quote == null || !quote.contains("Preview") || minecraft == null || minecraft.level == null) {
            return ItemStack.EMPTY;
        }
        return ItemStack.parseOptional(minecraft.level.registryAccess(), quote.getCompound("Preview"));
    }

    private List<ItemStack> quoteInputStacks() {
        var result = new ArrayList<ItemStack>();
        if (batchRepair) {
            if (minecraft == null || minecraft.player == null) {
                return result;
            }
            var inventory = minecraft.player.getInventory();
            for (int i = 0; i < inventory.getContainerSize(); i++) {
                var stack = inventory.getItem(i);
                if (!stack.isEmpty() && stack.isDamageableItem() && stack.isDamaged()
                        && stack.getCount() == 1) {
                    result.add(stack);
                }
            }
            return result;
        }
        for (int slot : selected) {
            var stack = stackAt(slot);
            if (!stack.isEmpty()) {
                result.add(stack);
            }
        }
        return result;
    }

    private void txt(GuiGraphics g, Component text, int relX, int relY, int maxWidth) {
        txt(g, text, relX, relY, maxWidth, THEME.ink());
    }

    private void txt(GuiGraphics g, Component text, int relX, int relY, int maxWidth, int color) {
        String shown = font.plainSubstrByWidth(text.getString(), Math.max(1, maxWidth));
        g.drawString(font, shown, x + relX, y + relY, color, false);
    }

    private void drawMessageWell(GuiGraphics g, Component text, int wellX, int wellY, int wellW, int wellH) {
        THEME.well(g, wellX, wellY, wellW, wellH);
        int lineY = wellY + 6;
        for (var line : font.split(text, Math.max(1, wellW - 8))) {
            if (lineY + 9 > wellY + wellH - 2) {
                break;
            }
            g.drawString(font, line, wellX + 4, lineY, THEME.ink(), false);
            lineY += 10;
        }
    }

    private static void artPart(GuiGraphics g,int dx,int dy,int u,int v,int ww,int hh) {
        if(ww>0 && hh>0) Art08.slice(g,PLATE,dx,dy,u,v,ww,hh,432,288);
    }

    /** Compact layout samples the actual leather and paper, never the labels or example items. */
    private void renderBench(GuiGraphics g) {
        if(fullPlate) { Art08.draw(g,PLATE,x,y,432,288);return; }
        g.fill(x+2,y+3,x+w-2,y+h-1,0xff33201b);
        for(int yy=5;yy<h-2;yy+=19) for(int xx=4;xx<w-3;xx+=100)
            artPart(g,x+xx,y+yy,131,19,Math.min(100,w-3-xx),Math.min(19,h-2-yy));
        panel(g,gridX-5,tabY-4,gridScrollX-gridX+11,contentBottom-tabY+7,35,59,0xff633e35);
        panel(g,paperX-5,tabY-4,rightWidth()+10,contentBottom-tabY+7,192,63,0xffc3af92);
        if(compactVise) Art08.draw(g,"sprites/vise",x+8,y+h-86,102,86);
    }
    private void panel(GuiGraphics g,int l,int top,int width,int height,int u,int v,int edge){
        g.fill(x+l-1,y+top-1,x+l+width+1,y+top+height+2,0xff4b332a);
        g.fill(x+l,y+top,x+l+width,y+top+height,edge);
        for(int yy=2;yy<height-2;yy+=16) for(int xx=2;xx<width-2;xx+=95)
            artPart(g,x+l+xx,y+top+yy,u,v,Math.min(95,width-2-xx),Math.min(16,height-2-yy));
    }

    private void renderHeader(GuiGraphics g) {
        int l=fullPlate?130:12,top=fullPlate?28:6,ww=fullPlate?80:w/2-20;
        g.fill(x+l,y+top,x+l+ww,y+top+17,0xff493127);
        g.fill(x+l+1,y+top+1,x+l+ww-1,y+top+15,0xffd1a06b);
        int titleWidth = font.width(title);
        if (titleWidth > ww - 6 && titleWidth <= (ww - 6) * 1.4) {
            float fit = (float)(ww - 6) / titleWidth;
            g.pose().pushPose();
            g.pose().translate(x+l+3, y+top+(17-font.lineHeight*fit)*.5F, 0);
            g.pose().scale(fit, fit, 1);
            g.drawString(font, title, 0, 0, THEME.ink(), false);
            g.pose().popPose();
        } else textAt(g,title,l+3,top+5,ww-6,THEME.ink());
        if(!showCycle() && !view.getString("SmithName").isEmpty()) {
            int sx=fullPlate?217:w/2,sw=fullPlate?106:w/2-12;
            g.fill(x+sx,y+top,x+sx+sw,y+top+17,0xff335947);
            textAt(g,Component.literal(view.getString("SmithName")),sx+4,top+5,sw-8,0xfff6eacb);
        }
    }

    private void textAt(GuiGraphics g,Component text,int relX,int relY,int width,int color) {
        txt(g,text,relX,relY,width,color);
        if(font.width(text)>width && inRect(mouseAtX,mouseAtY,x+relX,y+relY,width,10))
            tipLines=font.split(text,Math.max(60,Math.min(236,this.width-32)));
    }
    private void renderTabs(GuiGraphics g,int mx,int my) {
        for(int i=0;i<2;i++) {
            int xx=tabX(i),ww=tabWidth(i);
            boolean active=tab==i,over=inRect(mx,my,x+xx,y+tabY,ww,16);
            Component caption=t(i==0?"choose":"collect_page");
            if(!active) THEME.tab(g,x+xx,y+tabY,ww,16,over,false);
            int tw=Math.min(font.width(caption),ww-6);
            textAt(g,caption,xx+(ww-tw)/2,tabY+4,ww-6,
                    active && i==0?0xffffedc9:THEME.ink());
        }
        int count=quote==null ? selected.size() : quote.getInt("Count");
        if (tab==TAB_CHOOSE && count>0)
            textAt(g,t("batch",count),paperX,tabY+4,Math.max(1,tabX(1)-paperX-2),THEME.positive());
    }
    private void renderWaiting(GuiGraphics g) {
        drawMessageWell(g,t("waiting"),x+paperX,y+serviceTop,rightWidth(),36);
    }
    private void renderCancel(GuiGraphics g) {
        drawMessageWell(g,t("cancelHint"),x+paperX,y+serviceTop,rightWidth(),Math.max(24,contentBottom-serviceTop));
    }
    private void renderGrid(GuiGraphics g,int mx,int my,boolean interactive) {
        var slots=gridSlots();
        int totalRows=(slots.size()+GRID_COLS-1)/GRID_COLS;
        gridOffset=Math.clamp(gridOffset,0,Math.max(0,totalRows-rowsVisible));
        boolean allQuoted=quote!=null && batchRepair;
        boolean verifiedCount=allQuoted && quoteInputStacks().size()==quote.getInt("Count");
        for(int cell=0;cell<rowsVisible*GRID_COLS;cell++) {
            int i=gridOffset*GRID_COLS+cell, cx=x+gridX+cell%GRID_COLS*cellW, cy=y+gridTop+cell/GRID_COLS*CELL_H;
            boolean over=interactive && inRect(mx,my,cx,cy,18,18);
            var stack=i<slots.size()?stackAt(slots.get(i)):ItemStack.EMPTY;
            boolean chosen=i<slots.size() && (allQuoted
                    ? verifiedCount && stack.getCount()==1 && stack.isDamaged()
                    : selected.contains(slots.get(i)));
            THEME.well(g,cx,cy,18,18);
            if (i>=slots.size()) continue;
            if(over || chosen) g.renderOutline(cx,cy,18,18,chosen?0xff397356:0xffffd480);
            g.renderItem(stack,cx+1,cy+1);g.renderItemDecorations(font,stack,cx+1,cy+1);
            if(chosen){g.fill(cx+12,cy-1,cx+20,cy+6,0xff365d47);g.fill(cx+13,cy+2,cx+15,cy+4,-1);
                g.fill(cx+15,cy+3,cx+17,cy+5,-1);g.fill(cx+17,cy+1,cx+19,cy+3,-1);}
            if(inRect(mx,my,cx,cy,18,18)) tipStack=stack;
        }
        if(totalRows>rowsVisible) THEME.scroll(g,x+gridScrollX,3,gridBar(totalRows));
    }
    private int serviceCellW() {return (rightWidth()-6)/serviceCols();}
    private void renderServices(GuiGraphics g,int mx,int my) {
        textAt(g,t("services"),paperX,headY,rightWidth(),THEME.muted());
        var services=availableServices();
        if(services.isEmpty()){
            drawMessageWell(g,t(selected.isEmpty()?"select_help":"no_service"),x+paperX,y+serviceTop,rightWidth(),
                    Math.min(42,Math.max(21,contentBottom-serviceTop)));return;
        }
        var bar=serviceBar(services.size());
        serviceOffset=Math.clamp(serviceOffset,0,bar.maximum());
        int cols=serviceCols(),cw=serviceCellW();
        for(int cell=0;cell<serviceVisible()*cols;cell++) {
            int idx=serviceOffset*cols+cell;
            if(idx>=services.size()) break;
            String action=services.get(idx);
            int xx=paperX+cell%cols*cw, yy=serviceTop+cell/cols*SERVICE_ROW_H;
            boolean over=inRect(mx,my,x+xx,y+yy,cw-2,18);
            com.bmf.bmfstown.client.ui.JournalArt.button(g,x+xx,y+yy,cw-2,18,over,true,"plain");
            g.renderItem(serviceIcon(action),x+xx+1,y+yy+1);
            textAt(g,t("op."+action),xx+19,yy+5,cw-23,0xfffff5d9);
        }
        if(bar.maximum()>0)THEME.scroll(g,x+paperRight-4,4,bar);
    }


    private String localName(CompoundTag row, String jsonKey, String fallback) {
        if (!row.contains(jsonKey, Tag.TAG_STRING) || minecraft.level == null) return fallback;
        Component name = Component.Serializer.fromJson(row.getString(jsonKey), minecraft.level.registryAccess());
        return name == null ? fallback : name.getString();
    }

    private Component costLine() {
        var costs=new StringJoiner(", ");
        var rows=quote.getList("MaterialRows",Tag.TAG_COMPOUND);
        if(rows.isEmpty()){
            for(Tag material:quote.getList("Materials",Tag.TAG_STRING)) costs.add(material.getAsString());
        }else for(Tag value:rows){
            var row=(CompoundTag)value;
            costs.add(localName(row,"NameJson","?")+" ×"+row.getInt("Required")+" / "+row.getInt("Have"));
        }
        return t("cost",costs.length()==0?"0":costs.toString());
    }
    private void renderQuote(GuiGraphics g,int mx,int my) {
        int lw=rightWidth(), half=lw/2, sy=gridTop+17;
        textAt(g,t("result"),paperX,gridTop+2,lw,THEME.muted());
        var inputs=quoteInputStacks();
        if(inputs.size()!=quote.getInt("Count")) inputs=List.of();
        int available=Math.max(1,(half-16)/18);
        int shown=Math.min(available,inputs.size());
        for(int i=0;i<shown;i++){
            var stack=inputs.get(i);
            int xx=x+paperX+i*18, yy=y+sy;
            g.renderItem(stack,xx,yy);g.renderItemDecorations(font,stack,xx,yy);
            if(inRect(mx,my,xx,yy,16,16)) tipStack=stack;
        }
        if(inputs.size()>shown) textAt(g,Component.literal("+"+(inputs.size()-shown)),
                paperX+shown*18,sy+3,Math.max(15,half-shown*18+3),THEME.muted());
        int toX=paperX+half+9;
        txt(g,Component.literal("→"),paperX+half-3,sy+4,12);
        var preview=previewStack();
        if(!preview.isEmpty()) {
            g.renderItem(preview,x+toX,y+sy);g.renderItemDecorations(font,preview,x+toX,y+sy);
            if(inRect(mx,my,x+toX,y+sy,16,16)) tipStack=preview;
            toX+=18;
        }
        textAt(g,t("op."+op()),toX,sy+4,paperRight-toX-1,THEME.ink());
        int cursorY=sy+23;
        // Keep the full server quote reachable even with long names and uncommon materials.
        var lines=new ArrayList<FormattedCharSequence>();
        lines.addAll(font.split(t("estimate",quote.getInt("Count"),(quote.getInt("Ticks")+19)/20),lw-7));
        lines.addAll(font.split(costLine(),lw-7));
        int visible=Math.max(1,(contentBottom-cursorY)/10);
        quoteOffset=Math.clamp(quoteOffset,0,Math.max(0,lines.size()-visible));
        for(int i=0;i<visible && quoteOffset+i<lines.size();i++)
            g.drawString(font,lines.get(quoteOffset+i),x+paperX,y+cursorY+i*10,THEME.ink(),false);
        if(lines.size()>visible)THEME.scroll(g,x+paperRight-4,4,
                UiScroll.of(y+cursorY,visible*10,visible,lines.size(),quoteOffset));
    }

    private void renderOrders(GuiGraphics g,int mx,int my){
        var orders=view.getList("Orders",Tag.TAG_COMPOUND);
        int pages=Math.max(1,(orders.size()+pageSize-1)/pageSize);
        if(orders.isEmpty()) textAt(g,t("empty"),paperX,gridTop+5,rightWidth(),THEME.muted());
        for(int i=0;i<pageSize && page*pageSize+i<orders.size();i++){
            var row=orders.getCompound(page*pageSize+i);
            int yy=gridTop+3+i*29;
            var heading=Component.literal(localName(row,"ItemNameJson",row.getString("ItemName")));
            textAt(g,heading,gridX,yy,cellW*GRID_COLS,0xffffeac5);
            textAt(g,t("op."+row.getString("Op")),gridX,yy+10,cellW*GRID_COLS,0xffe7c8ac);
            Component detail;
            boolean done=row.getBoolean("Done");
            if(done) detail=t("ready"); else {
                String key=row.getString("Status");
                Component state=key.contains(".")?t("missing",Component.translatable(key)):t(key);
                detail=t("stage",state,t("station."+row.getString("Station")),row.getInt("Left")/20);
            }
            textAt(g,detail,paperX,yy+4,rightWidth()-54,done?THEME.positive():THEME.muted());
            if(inRect(mx,my,x+gridX,y+yy,cellW*GRID_COLS,22)) tipText=heading;
        }
        if(pages>1) txt(g,Component.literal((page+1)+"/"+pages),paperX+16,tabY+4,34);
    }


    private static Component shortageName(CompoundTag row) {
        String material = row.getString("Material");
        return material.isBlank()
                ? Component.literal(row.getString("For"))
                : Component.translatable(material);
    }

    private void renderFooter(GuiGraphics g, int mx, int my) {
        Component note=null; int color=THEME.ink();
        var full=new ArrayList<FormattedCharSequence>();
        if ("materials".equals(feedback) && view.contains("Shortages")){
            for(Tag raw:view.getList("Shortages",Tag.TAG_COMPOUND)){
                var row=(CompoundTag)raw;
                var msg=t("shortage",shortageName(row),row.getInt("Required"),row.getInt("Have"));
                if(note==null)note=msg;
                full.addAll(font.split(msg,Math.min(230,width-24)));
            }
            color=THEME.negative();
        }
        if(note==null && !feedback.isEmpty()){
            boolean conflict=SmithGear.HEAD_CONFLICT_KEY.equals(feedback);
            note=conflict?Component.translatable(feedback):feedback.contains(".")?t("missing",Component.translatable(feedback)):t(feedback);
            color=conflict?THEME.negative():THEME.ink();
        }
        if(note==null && view.getBoolean("Planning") && tab==TAB_CHOOSE)note=t("personal_inventory");
        if(note==null)return;
        if (fullPlate) {
            // Keep status and material hints on the order sheet, above the tools.
            var lines = font.split(note, rightWidth());
            int top = y + contentBottom + 2;
            for (int i = 0; i < Math.min(2, lines.size()); i++)
                g.drawString(font, lines.get(i), x + paperX, top + i * 10, color, false);
            if (inRect(mx, my, x + paperX, top, rightWidth(), 20))
                tipLines = full.isEmpty() ? lines : full;
            return;
        }
        int xx=compactVise?115:9,yy=actionY+19,ww=w-xx-9;
        g.fill(x+xx,y+yy,x+xx+ww,y+yy+12,0xffeddfc2);
        textAt(g,note,xx+2,yy+2,ww-4,color);
        if(inRect(mx,my,x+xx,y+yy,ww,12))tipLines=full.isEmpty()?font.split(note,Math.min(230,width-24)):full;
    }


    @Override
    public void render(GuiGraphics g, int mx, int my, float partialTick) {
        renderBackground(g, mx, my, partialTick);
        tipStack = ItemStack.EMPTY;
        tipLines = null;
        tipText = null;

        mouseAtX=mx; mouseAtY=my;
        renderBench(g);
        renderHeader(g);
        renderTabs(g, mx, my);

        if(tab==TAB_CHOOSE)renderGrid(g,mx,my,quote==null && cancel==null && !waiting);
        if (waiting) {
            renderWaiting(g);
        } else if (quote != null) {
            renderQuote(g, mx, my);
        } else if (cancel != null) {
            renderCancel(g);
        } else if (tab == TAB_CHOOSE) {
            renderServices(g, mx, my);
            renderFooter(g, mx, my);
        } else {
            renderOrders(g, mx, my);
            renderFooter(g, mx, my);
        }

        for (var widget : renderables) {
            widget.render(g, mx, my, partialTick);
        }
        if (!tipStack.isEmpty()) {
            g.renderTooltip(font, tipStack, mx, my);
        } else if (tipLines != null) {
            g.renderTooltip(font, tipLines, mx, my);
        } else if (tipText != null) {
            g.renderTooltip(font, tipText, mx, my);
        }
    }

    private boolean clickTab(double mx, double my) {
        for(int i=0;i<2;i++){
            if(inRect(mx,my,x+tabX(i),y+tabY,tabWidth(i),16)){
                if (tab != i) { UiSounds.click(); switchTab(i); }
                return true;
            }
        }
        return false;
    }

    private boolean clickChoose(double mx,double my){
        var slots=gridSlots();
        int totalRows=(slots.size()+GRID_COLS-1)/GRID_COLS;
        var grid=gridBar(totalRows);
        gridOffset=Math.clamp(gridOffset,0,grid.maximum());
        if(grid.maximum()>0 && inRect(mx,my,x+gridScrollX-1,y+gridTop,5,rowsVisible*CELL_H)){
            dragKind=1;dragGrab=grid.grab(my);gridOffset=Math.clamp(grid.drag(my,dragGrab),0,grid.maximum());return true;
        }
        if(inRect(mx,my,x+gridX,y+gridTop,cellW*GRID_COLS,CELL_H*rowsVisible)){
            int dx=(int)(mx-x-gridX),dy=(int)(my-y-gridTop);
            int idx=(gridOffset+dy/CELL_H)*GRID_COLS+dx/cellW;
            if(idx<slots.size() && dx%cellW<18 && dy%CELL_H<18){ UiSounds.click(); toggleSlot(slots.get(idx)); return true; }
            return false;
        }
        var services=availableServices();
        var bar=serviceBar(services.size());
        serviceOffset=Math.clamp(serviceOffset,0,bar.maximum());
        if(bar.maximum()>0 && inRect(mx,my,x+paperRight-5,y+serviceTop,5,serviceVisible()*SERVICE_ROW_H)){
            dragKind=2;dragGrab=bar.grab(my);serviceOffset=Math.clamp(bar.drag(my,dragGrab),0,bar.maximum());return true;
        }
        int cw=serviceCellW(),cols=serviceCols();
        if(inRect(mx,my,x+paperX,y+serviceTop,cw*cols,serviceVisible()*SERVICE_ROW_H)){
            int dx=(int)(mx-x-paperX),dy=(int)(my-y-serviceTop);
            int idx=(serviceOffset+dy/SERVICE_ROW_H)*cols+dx/cw;
            if(idx<services.size() && dx%cw<cw-2 && dy%SERVICE_ROW_H<18){
                UiSounds.click();
                chooseService(services.get(idx));
                return true;
            }
        }
        return false;
    }


    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 0 && quote == null && cancel == null && !waiting) {
            if (clickTab(mx, my)) {
                return true;
            }
            if (tab == TAB_CHOOSE && clickChoose(mx, my)) {
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (dragKind == 1) {
            var slots = gridSlots();
            int totalRows = (slots.size() + GRID_COLS - 1) / GRID_COLS;
            var bar = gridBar(totalRows);
            gridOffset = Math.clamp(bar.drag(my, dragGrab), 0, bar.maximum());
            return true;
        }
        if (dragKind == 2) {
            var bar = serviceBar(availableServices().size());
            serviceOffset = Math.clamp(bar.drag(my, dragGrab), 0, bar.maximum());
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (dragKind != 0) {
            dragKind = 0;
            dragGrab = 0;
            return true;
        }
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double dx, double dy) {
        if(dy!=0 && !waiting && cancel==null){
            int step=dy>0?-1:1;
            if(quote!=null && inRect(mx,my,x+paperX,y+gridTop,rightWidth(),contentBottom-gridTop)){
                quoteOffset=Math.max(0,quoteOffset+step);return true;
            }
            if(quote!=null || tab!=TAB_CHOOSE)return super.mouseScrolled(mx,my,dx,dy);
            if(inRect(mx,my,x+paperX,y+serviceTop,rightWidth(),serviceVisible()*SERVICE_ROW_H)){
                serviceOffset=Math.clamp(serviceOffset+step,0,serviceBar(availableServices().size()).maximum());return true;
            }
            if(inRect(mx,my,x+gridX,y+gridTop,gridScrollX-gridX+5,rowsVisible*CELL_H)){
                int totalRows=(gridSlots().size()+GRID_COLS-1)/GRID_COLS;
                gridOffset=Math.clamp(gridOffset+step,0,gridBar(totalRows).maximum());return true;
            }
        }
        return super.mouseScrolled(mx,my,dx,dy);
    }
}
