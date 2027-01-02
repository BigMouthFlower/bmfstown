package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.client.ui.UiScroll;
import com.bmf.bmfstown.client.ui.RegisterArt;
import com.bmf.bmfstown.client.ui.JournalArt;
import com.bmf.bmfstown.client.ui.UiButton;
import com.bmf.bmfstown.client.ui.TownIcons;
import static com.bmf.bmfstown.client.ui.UiTheme.PAPER;
import com.bmf.bmfstown.entity.profile.WorkshopCrafts;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.fireworks.FireworksCatalog;
import com.bmf.bmfstown.network.ModNetworking;
import com.bmf.bmfstown.network.TownProductionNetwork;
import com.bmf.bmfstown.town.TownProduction;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The bookkeeper's shared town order list and workshop order editor. */
public final class TownProductionScreen extends Screen implements ResidentReturn.Source, UiNavigation.PaperNavigation {
    private static final int ROW_HEIGHT = 27;
    private static final int SLOT = 22;
    private static final int HEADING = 0xff363636;
    private static final int TEXT = PAPER.ink();
    private static final int GREEN = 0xff35652c;
    private static final int AMBER = 0xff933a19;
    private final ResidentReturn returnPoint;
    private static java.lang.ref.WeakReference<Screen> opener = new java.lang.ref.WeakReference<>(null);
    private static int openingEntity;
    private static String openingToken = "";
    private static final net.minecraft.client.gui.components.toasts.SystemToast.SystemToastId ORDER_OPEN_FAILURE =
            new net.minecraft.client.gui.components.toasts.SystemToast.SystemToastId(5000L);
    private final int entity;
    private BookkeepingDeskScreen desk;
    private boolean fromNotice;
    private Screen noticeBack;
    private final FireworkOrderEditor recipeEditor = new FireworkOrderEditor(true);
    private final List<String> products = new ArrayList<>();
    private CompoundTag snapshot;
    private boolean editing;
    private boolean automatic;
    private boolean pickedByPlayer;
    private ProfessionType producer = ProfessionType.WORKER;
    private boolean fireworksOpen;
    private String fireworksKey = "";
    private int potionStrength;
    private int potionContainer;
    private String pendingSave = "";
    private String feedback = "";
    private Object[] feedbackArgs = new Object[0];
    private boolean feedbackError;
    private Component hoveredReason;
    private int reasonMouseX;
    private int reasonMouseY;
    private boolean supplyOpen;
    private Button previewBack, previewSubmit;
    private boolean supplyPending;
    private boolean supplySubmitting;
    private boolean supplyPartial;
    private boolean supplyFull;
    private String supplyToken = "";
    private List<SupplyRow> supplyRows = List.of();
    private int supplyScroll;
    private int ticks;
    private int first;
    private int selected;
    private String assignOrder = "", assignBefore = "", assignChoice = "";
    private int staffPage;
    private EditBox revisedQuantity;
    private String reviseOrder="", reviseDraft="";
    private int reviseBefore;
    private int requestedQuantity(){try{return Integer.parseInt(reviseDraft);}catch(NumberFormatException e){return 0;}}
    private void reviseQuantity(CompoundTag row){
        reviseOrder=row.getUUID("Id").toString(); reviseBefore=row.getInt("Target");reviseDraft=Integer.toString(reviseBefore);rebuild();
    }
    private void quantityButtons(){
        int x=left+(panelWidth-96)/2,y=top+panelHeight/2;
        revisedQuantity=paperField(x,y,96,19,label("quantity"));
        revisedQuantity.setMaxLength(4);revisedQuantity.setFilter(v->v.matches("[0-9]*"));revisedQuantity.setValue(reviseDraft);
        addRenderableWidget(revisedQuantity);
        button("back",left+8,top+panelHeight-27,66,()->{reviseOrder="";rebuild();});
        var ok=button("submit",left+panelWidth-85,top+panelHeight-27,77,()->{
            int desired=requestedQuantity();String id=reviseOrder;reviseOrder="";rebuild();send("revise",id,desired,reviseBefore);
        });
        ok.active=false;
        revisedQuantity.setResponder(v->{
            reviseDraft=v;int requested=requestedQuantity();var row=rows().getCompound(selected);
            ok.active=requested!=reviseBefore && requested>=Math.max(1,row.getInt("Delivered")+row.getInt("InFlight")) && requested<=TownProduction.MAX_COUNT;
        });
    }
    private List<CompoundTag> staff() {
        var row = rows().getCompound(selected);
        var role=TownProduction.professionFor(row.getString("Product")).getSerializedName();
        List<CompoundTag> result=new ArrayList<>();
        result.add(new CompoundTag());
        for(var value:snapshot.getList("Assignees",Tag.TAG_COMPOUND)){
            var candidate=(CompoundTag)value;
            if(role.equals(candidate.getString("Role")))result.add(candidate);
        }
        result.subList(1,result.size()).sort(java.util.Comparator.comparing(x->x.getString("Name")));
        return result;
    }
    private String staffId(CompoundTag t){return t.hasUUID("Id")?t.getUUID("Id").toString():"";}
    private void chooseAssignee(CompoundTag row){
        assignOrder=row.getUUID("Id").toString();
        assignBefore=assignChoice=row.hasUUID("Assignee")?row.getUUID("Assignee").toString():"";
        staffPage=0;
        feedback="";rebuild();
    }
    private int staffPerPage(){return Math.max(1,(panelHeight-95)/24);}
    private void assignmentButtons(){
        var roster=staff();
        int count=staffPerPage(),pages=(roster.size()+count-1)/count;
        staffPage=Math.clamp(staffPage,0,pages-1);
        int x=left+20,w=panelWidth-40;
        for(int i=staffPage*count;i<Math.min((staffPage+1)*count,roster.size());i++){
            var row=roster.get(i);String id=staffId(row);
            var caption=id.isEmpty()?label("unassigned"):Component.literal(row.getString("Name"));
            var control=addRenderableWidget(Button.builder(caption,b->{assignChoice=id;rebuild();})
                .bounds(x,top+42+(i%count)*24,w,20).build(b->new LedgerControl(b,"staff")));
            control.active=!assignChoice.equals(id);
        }
        int y=top+panelHeight-27;
        button("back",left+8,y,65,()->{assignOrder="";rebuild();});
        if(pages>1){
            button("previous",left+82,y,30,()->{staffPage--;rebuild();}).active=staffPage>0;
            button("next",left+114,y,30,()->{staffPage++;rebuild();}).active=staffPage+1<pages;
        }
        button("submit",left+panelWidth-86,y,78,()->{
            String payload=assignOrder+"|"+assignBefore+"|"+assignChoice;
            assignOrder="";rebuild();send("reassign",payload,0,0);
        }).active=!assignChoice.equals(assignBefore);
    }
    private String savedBinding = "";
    private java.util.UUID smithRequest;
    private String pickedProduct = "";
    private List<String> matches = List.of();
    private List<ClientAlchemyCatalog.Entry> knownPotions = List.of();
    private int productPage;
    private EditBox paperField(int x, int y, int w, int h, Component narration) {
        EditBox box=new EditBox(font,x+3,y+(h-9)/2,w-6,h-(h-9)/2,narration);
        box.setBordered(false);
        box.setTextColor(PAPER.ink());
        return box;
    }

    private void fieldPaper(GuiGraphics g, EditBox box, int h) {
        if (box == null || !children().contains(box) || !box.visible) return;
        int x=box.getX()-3, y=box.getY()-(h-9)/2, w=box.getWidth()+6;
        g.fill(x,y,x+w,y+h,0xfffdf8e8);
        g.renderOutline(x,y,w,h,box.isFocused()?PAPER.accent():PAPER.edge());
        if (box == search) RegisterArt.hint(g,font,box,searchLabel());
    }
    private Component searchLabel(){
        return label(TownProduction.livelihood(producer) ? "search_products" : "search");
    }
    private EditBox search;
    private EditBox amount;
    private EditBox minimum;
    private Button previousProduct, nextProduct;
    private final List<Button> productSlots = new ArrayList<>();
    private UiScroll detailTrack, supplyTrack;
    private int detailScroll, detailGrab = -1, supplyGrab = -1;
    private Button saveButton, cancelButton;
    private Button strengthButton;
    private Button bottleButton;
    private int left, top, panelWidth, panelHeight;

    private record SupplyRow(String item, int count, boolean craftable) {}

    private TownProductionScreen(TownProductionNetwork.Snapshot packet, ResidentReturn returnPoint) {
        super(label("title"));
        this.entity = packet.entity();
        this.returnPoint = returnPoint;
        this.snapshot = packet.data();
        this.personalRole=ProfessionType.byName(snapshot.getString("PersonalRole"));
        for (Tag key : snapshot.getList("Catalog", Tag.TAG_STRING)) {
            products.add(key.getAsString());
        }
    }

    private static Component label(String key, Object... args) {
        return Component.translatable("gui.bmfstown.production." + key, args);
    }

    public static void open(int entity) {
        var game = Minecraft.getInstance();
        Screen source = game.screen;
        if (game.player == null || !game.player.containerMenu.getCarried().isEmpty()) return;
        if (entity < 0) {
            if (!(source instanceof BookkeepingDeskScreen) || game.player.containerMenu != game.player.inventoryMenu) return;
        } else if (!(source instanceof ResidentScreen resident) || resident.getMenu() != game.player.containerMenu) return;
        opener = new java.lang.ref.WeakReference<>(source);
        openingEntity = entity;
        // For "open" only, the protocol's otherwise unused key is echoed verbatim as Product.
        // A delayed first reply must not consume a second opening of the same resident.
        openingToken = java.util.UUID.randomUUID().toString();
        ModNetworking.sendToServer(new TownProductionNetwork.Request(entity, "open", openingToken, 0, 0));
    }

    /** 通知里的订单链接：保留通知屏浏览位置，按服务端重验结果直达并选中该订单。 */
    public static void openFromNotice(java.util.UUID townId, java.util.UUID orderId) {
        var game = Minecraft.getInstance();
        if (game.player == null || townId == null || orderId == null) return;
        if (!game.player.containerMenu.getCarried().isEmpty()) return;
        if (!(game.screen instanceof NoticeScreen notice)) return;
        notice.saveRestore();
        opener = new java.lang.ref.WeakReference<>(notice);
        openingEntity = TownProductionNetwork.NOTICE_HANDLE;
        openingToken = java.util.UUID.randomUUID().toString();
        ModNetworking.sendToServer(new TownProductionNetwork.Request(TownProductionNetwork.NOTICE_HANDLE,
                "openNotice", openingToken + "|" + townId + "|" + orderId, 0, 0));
    }

    public static void receive(TownProductionNetwork.Snapshot packet) {
        Minecraft game = Minecraft.getInstance();
        if (packet.open() && openingEntity == packet.entity() && !openingToken.isEmpty()
                && openingToken.equals(packet.data().getString("Product"))
                && game.screen != null && game.screen == opener.get()) {
            Screen origin = opener.get();
            opener.clear();
            openingToken = "";
            if(packet.data().getBoolean("Rejected")){
                String reason=packet.data().getString("Error");
                game.getToasts().addToast(net.minecraft.client.gui.components.toasts.SystemToast.multiline(game,ORDER_OPEN_FAILURE,
                        label("cannot_open"),label(reason.isBlank()?"unavailable":reason)));
                return;
            }
            if (game.player == null || !game.player.containerMenu.getCarried().isEmpty()) return;
            if (packet.entity() == TownProductionNetwork.NOTICE_HANDLE && origin instanceof NoticeScreen notice) {
                var screen = new TownProductionScreen(packet, null);
                screen.fromNotice = true;
                screen.noticeBack = notice.returnTo();
                game.setScreen(screen);
                screen.selectSaved(packet.data());
                screen.rebuild();
            } else if (game.screen instanceof BookkeepingDeskScreen desk && packet.entity() < 0) {
                var screen = new TownProductionScreen(packet, null);
                screen.desk = desk;
                game.setScreen(screen);
            } else if (game.screen instanceof ResidentScreen source && game.player.containerMenu == source.getMenu()) {
                var originPoint = source.returnPoint();
                com.bmf.bmfstown.client.ui.CursorHandoff.run(() -> {
                    game.player.closeContainer();
                    game.setScreen(new TownProductionScreen(packet, originPoint));
                });
            }
        } else if (!packet.open() && game.screen instanceof TownProductionScreen screen && screen.entity == packet.entity()) {
            screen.receiveData(packet.data());
        }
    }

    private void receiveData(CompoundTag data) {
        String reply = data.getString("Reply");
        String error = data.getString("Error");
        if (reply.equals("openSmith")) {
            if (smithRequest != null && smithRequest.toString().equals(data.getString("Request"))) {
                smithRequest = null;
                showFeedback(error.isEmpty() ? "smith_unavailable" : error, true);
            }
            return;
        }
        if (reply.equals("supplyPreview")) {
            supplyPending = false;
            if (!error.isEmpty() || data.getBoolean("Rejected")) {
                showFeedback("supply_unavailable", true);
                rebuild();
                return;
            }
            if (editing || automatic) {
                showFeedback("supply_unavailable", true);
                rebuild();
                return;
            }
            supplyOpen = true;
            supplySubmitting = false;
            supplyFull = data.getBoolean("QueueFull");
            supplyPartial = supplyFull || data.getBoolean("Partial");
            supplyToken = data.getString("SupplyToken");
            supplyRows = readSupplyRows(data);
            supplyScroll = 0;
            feedback = "";
            feedbackArgs = new Object[0];
            rebuild();
            return;
        }
        if (reply.equals("supply")) {
            supplySubmitting = false;
            if (!error.isEmpty()) {
                clearSupplyPreview();
                showFeedback("supply_unavailable", true);
                rebuild();
                return;
            }
            handleSupplyReply(data);
            return;
        }
        if (supplyOpen) {
            return;
        }
        if (supplySubmitting && reply.equals("read")) {
            return;
        }
        CompoundTag previousSelection = rows().getCompound(selected);
        if (!error.isEmpty()) {
            if (reply.equals(pendingSave)) {
                pendingSave = "";
            }
            showFeedback(error, true);
            return;
        }
        snapshot = data;
        if((reply.equals("reassign")||reply.equals("revise")) && !data.getBoolean("Rejected"))showFeedback("saved",false);
        if (!pendingSave.isEmpty() && reply.equals(pendingSave)) {
            pendingSave = "";
            if (!data.getBoolean("Rejected")) {
                editing = false;
                selectSaved(data);
                showFeedback("saved", false);
                rebuild();
            } else {
                showFeedback("rejected", true);
            }
        } else if (!editing) {
            restoreSelection(previousSelection);
            if(!reviseOrder.isEmpty() && !reviseOrder.equals(staffId(rows().getCompound(selected))))reviseOrder="";
            if(!assignOrder.isEmpty()){
                var row=rows().getCompound(selected);
                if(!assignOrder.equals(staffId(row)) || !assignBefore.equals(row.hasUUID("Assignee")?row.getUUID("Assignee").toString():"") || row.getInt("InFlight")>0 || !canCancelSelected()){
                    assignOrder="";showFeedback("rejected",true);
                }
            }
            if (!savedBinding.isEmpty()) {
                ListTag updated = rows();
                for (int i = 0; i < updated.size(); i++) {
                    CompoundTag entry = updated.getCompound(i);
                    if (entry.hasUUID("Binding") && entry.getUUID("Binding").toString().equals(savedBinding)) {
                        first = selected = i;
                        break;
                    }
                }
                savedBinding = "";
            }
            if (data.getBoolean("Rejected")) {
                showFeedback("rejected", true);
            }
            Button focused = getFocused() instanceof Button b ? b : null;
            rebuild();
            if (focused != null) {
                for (var child : children()) if (child instanceof Button b && b.active && b.visible
                        && b.getX() == focused.getX() && b.getY() == focused.getY()
                        && b.getMessage().equals(focused.getMessage())) {
                    setFocused(b);
                    break;
                }
            }
        }
    }

    private static List<SupplyRow> readSupplyRows(CompoundTag data) {
        ListTag list = data.getList("SupplyRows", Tag.TAG_COMPOUND);
        List<SupplyRow> rows = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            CompoundTag tag = list.getCompound(i);
            String item = tag.getString("Item");
            if (!item.isEmpty()) {
                rows.add(new SupplyRow(item, tag.getInt("Count"), tag.getBoolean("Craftable")));
            }
        }
        return List.copyOf(rows);
    }

    private void handleSupplyReply(CompoundTag data) {
        boolean rejected = data.getBoolean("Rejected");
        boolean partial = data.getBoolean("Partial");
        int added = data.getInt("Added");
        boolean hasOrders = data.contains("Orders", Tag.TAG_LIST);
        if (rejected) {
            clearSupplyPreview();
            applySupplySnapshot(data);
            showFeedback("supply_stale", true);
            rebuild();
            send("read", "", 0, 0);
            return;
        }
        if (partial) {
            supplyPartial = true;
            applySupplySnapshot(data);
            if (supplyOpen) {
                rebuild();
            } else {
                showFeedback("supply_partial", true);
                rebuild();
            }
            return;
        }
        clearSupplyPreview();
        applySupplySnapshot(data);
        showFeedback("supply_done", false, added);
        rebuild();
        if (!hasOrders) {
            send("read", "", 0, 0);
        }
    }

    private void applySupplySnapshot(CompoundTag data) {
        if (!data.contains("Orders", Tag.TAG_LIST)) {
            return;
        }
        CompoundTag previous = rows().getCompound(selected);
        if (!data.hasUUID("TownId") && snapshot.hasUUID("TownId")) {
            data.putUUID("TownId", snapshot.getUUID("TownId"));
        }
        if (!data.contains("Town", Tag.TAG_STRING) && snapshot.contains("Town", Tag.TAG_STRING)) {
            data.putString("Town", snapshot.getString("Town"));
        }
        snapshot = data;
        restoreSelection(previous);
    }

    private void clearSupplyPreview() {
        supplyOpen = false;
        supplyPartial = false;
        supplyToken = "";
        supplyRows = List.of();
        supplyScroll = 0;
    }

    private void send(String action, String key, int count, int lower) {
        ModNetworking.sendToServer(new TownProductionNetwork.Request(entity, action, key, count, lower));
    }

    @Override
    public void tick() {
        if (reviseOrder.isEmpty() && !editing && !supplyOpen && !supplyPending && !supplySubmitting && ++ticks % 40 == 0) {
            send("read", "", 0, 0);
        }
        if (editing && producer == ProfessionType.ALCHEMIST && !knownPotions.equals(alchemyEntries())) {
            filterProducts(search.getValue());
        }
    }

    @Override
    protected void init() {
        int previousPage = productPage;
        int previousSize = pageSize();
        String query = editing && search != null ? search.getValue() : "";
        String count = editing && amount != null ? amount.getValue() : null;
        String threshold = editing && minimum != null ? minimum.getValue() : null;
        panelWidth = Math.min(406, width - 44);
        panelHeight = Math.min(237, height - 24);
        left = (width - panelWidth) / 2 + 2;
        top = (height - panelHeight) / 2;
        rebuild();
        if (editing && count != null) {
            search.setValue(query);
            productPage = Math.clamp(previousPage * previousSize / pageSize(), 0,
                    Math.max(0, (matches.size() - 1) / pageSize()));
            updatePager();
            amount.setValue(count);
            if (minimum != null && threshold != null) {
                minimum.setValue(threshold);
            }
        }
    }

    private Button button(String text, int x, int y, int w, Runnable action) {
        return addRenderableWidget(Button.builder(label(text), ignored -> action.run())
                .bounds(x, y, w, 20).build(builder -> new LedgerControl(builder, text)));
    }

    private final class LedgerControl extends Button {
        private final String role;
        LedgerControl(Button.Builder builder, String role) { super(builder); this.role = role; }
        private ProfessionType tabProfession() {
            return switch (role) {
                case "kind.workshop" -> ProfessionType.WORKER;
                case "kind.alchemy" -> ProfessionType.ALCHEMIST;
                case "kind.fireworks" -> ProfessionType.FIREWORKSMAN;
                case "kind.scholar" -> ProfessionType.SCHOLAR;
                case "kind.smith" -> ProfessionType.BLACKSMITH;
                case "kind.farm" -> ProfessionType.FARMER;
                case "kind.chef" -> ProfessionType.CHEF;
                default -> null;
            };
        }
        @Override protected void renderWidget(GuiGraphics g, int mx, int my, float tick) {
            int x = getX(), y = getY(), w = getWidth(), h = getHeight();
            boolean over = active && isHoveredOrFocused();
            boolean tab = role.startsWith("kind.") || role.equals("orders") || role.equals("rules");
            if (tab) {
                boolean chosen = switch (role) {
                    case "orders" -> !automatic;
                    case "rules" -> automatic;
                    case "kind.farm" -> producer==ProfessionType.FARMER;
                    case "kind.chef" -> producer==ProfessionType.CHEF;
                    case "kind.workshop" -> producer == ProfessionType.WORKER;
                    case "kind.alchemy" -> producer == ProfessionType.ALCHEMIST;
                    case "kind.fireworks" -> producer == ProfessionType.FIREWORKSMAN;
                    default -> false;
                };
                PAPER.tab(g, x, y, w, h, over, chosen);
                if (chosen) g.fill(x + 1, y, x + w - 1, y + 2, 0xff386657);
                var icon = TownIcons.small(tabProfession());
                int labelW = font.width(getMessage());
                if (icon != null && labelW + TownIcons.SMALL_SIZE + 2 <= w - 4) {
                    // Only spend tab width on the profession icon when the label still fits without scrolling.
                    int contentW = labelW + TownIcons.SMALL_SIZE + 2;
                    int ix = x + (w - contentW) / 2;
                    TownIcons.drawSmall(g, icon, ix, y + (h - TownIcons.SMALL_SIZE) / 2);
                    g.drawString(font, getMessage(), ix + TownIcons.SMALL_SIZE + 2,
                            y + (h - font.lineHeight) / 2 + 1, PAPER.ink(), false);
                } else {
                    UiButton.caption(g, font, this, PAPER.ink());
                }
            } else {
                boolean positive = role.equals("new") || role.equals("submit");
                boolean negative = role.equals("cancel") || role.equals("remove");
                JournalArt.button(g, x, y, w, h, over, active, positive ? "main" : negative ? "danger" : "plain");
                UiButton.caption(g, font, this, !active ? 0xff6e6351 : over ? 0xffffffff : 0xfffff5d9);
            }
        }
    }

    private ListTag rows() {
        return snapshot.getList(automatic ? "Rules" : "Orders", Tag.TAG_COMPOUND);
    }

    private void restoreSelection(CompoundTag previous) {
        ListTag current = rows();
        for (int index = 0; index < current.size(); index++) {
            CompoundTag row = current.getCompound(index);
            if (automatic ? row.getString("Product").equals(previous.getString("Product"))
                    : previous.hasUUID("Id") && row.hasUUID("Id") && previous.getUUID("Id").equals(row.getUUID("Id"))) {
                selected = index;
                return;
            }
        }
        selected = 0;
    }

    private int policyTabWidth(){return Math.clamp((panelWidth-120)/4,44,70);}

    private int visibleRows() {
        return Math.max(1, Math.min(5, (panelHeight - 90) / ROW_HEIGHT));
    }

    private final ProfessionType personalRole;
    private ProfessionType personalRole(){return personalRole;}
    private boolean personal(){return TownProduction.livelihood(personalRole());}
    private int producerTabWidth() {
        int tabs = automatic ? 6 : 7;
        return (panelWidth - 22 - (tabs - 1) * 2) / tabs;
    }

    boolean takeSmithOpening(java.util.UUID request) {
        if (!editing || automatic || !request.equals(smithRequest)) return false;
        smithRequest = null;
        feedback = "";
        return true;
    }

    private void openSmithOrder() {
        if (automatic || !pendingSave.isEmpty()) return;
        smithRequest = java.util.UUID.randomUUID();
        send("openSmith", smithRequest.toString(), 0, 0);
    }

    private void rebuild() {
        setFocused(null);
        clearWidgets();
        previousProduct = nextProduct = cancelButton = null;
        productSlots.clear();
        detailTrack = supplyTrack = null;
        detailGrab = supplyGrab = -1;
        int right = left + panelWidth;
        if(!reviseOrder.isEmpty()){quantityButtons();return;}
        if(!assignOrder.isEmpty()){assignmentButtons();return;}
        if (supplyOpen) {
            int[] layout = supplyLayout();
            int backX = layout[0] + 11, y = layout[4], inner = layout[2] - 22, backW = (inner - 6) / 2;
            previewBack = addWidget(Button.builder(label("supply_back"), ignored -> onClose())
                    .bounds(backX, y, backW, 20).build(b -> new LedgerControl(b, "back")));
            previewSubmit = addWidget(Button.builder(label("supply_submit"), ignored -> submitSupply())
                    .bounds(backX + backW + 6, y, inner - backW - 6, 20).build(b -> new LedgerControl(b, "submit")));
            previewSubmit.active = supplyCanSubmit();
            return;
        }
        if (editing) {
            int tabWidth = producerTabWidth();
            if (!personal()) {
            button("kind.workshop", left + 11, top + 24, tabWidth, () -> chooseProducer(ProfessionType.WORKER));
            button("kind.alchemy", left + 13 + tabWidth, top + 24, tabWidth, () -> chooseProducer(ProfessionType.ALCHEMIST));
            button("kind.fireworks", left + 15 + tabWidth * 2, top + 24, tabWidth, () -> chooseProducer(ProfessionType.FIREWORKSMAN));
            button("kind.scholar", left + 17 + tabWidth * 3, top + 24, tabWidth, () -> {
                if (pendingSave.isEmpty()) { smithRequest = null; BindingScreen.open(entity, false); }
            });
            if (!automatic) {
                var smith = button("kind.smith", left + 19 + tabWidth * 4, top + 24, tabWidth, this::openSmithOrder);
                smith.setTooltip(net.minecraft.client.gui.components.Tooltip.create(label("smith_personal")));
            }
            int next=automatic?4:5;
            button("kind.farm",left+11+(tabWidth+2)*next,top+24,tabWidth,()->chooseProducer(ProfessionType.FARMER));
            button("kind.chef",left+11+(tabWidth+2)*(next+1),top+24,tabWidth,()->chooseProducer(ProfessionType.CHEF));
            }
            if (!personal() && TownProduction.livelihood(producer)) {
                button("settings", left+86,top+panelHeight-27,75,()->{if(producer==ProfessionType.CHEF)ChefManage.open(this,entity,true);else FarmManage.open(this,entity,true);});
            }
            int searchWidth = producer == ProfessionType.ALCHEMIST ? productWidth() : panelWidth - 22;
            search = paperField(left + 11, top + 49, searchWidth, 19, searchLabel());

            search.setResponder(this::filterProducts);
            if (producer != ProfessionType.FIREWORKSMAN) {
                addRenderableWidget(search);
            } else {
                button("configure_fireworks", left + 11, top + 49, Math.min(productWidth(), 145), () -> {
                    if (pendingSave.isEmpty()) {
                        recipeEditor.begin(fireworksKey);
                        setFocused(null);
                        fireworksOpen = true;
                    }
                });
            }
            int fieldsY = fieldY();
            int fieldWidth = automatic ? Math.max(32, (detailWidth() - 8) / 2) : Math.min(86, detailWidth());
            amount = paperField(detailX(), fieldsY, fieldWidth, 16, label(automatic ? "target" : "quantity"));
            amount.setMaxLength(3);
            amount.setFilter(value -> value.matches("[0-9]*"));
            amount.setValue(automatic ? "32" : "16");
            addRenderableWidget(amount);
            if (automatic) {
                minimum = paperField(detailX() + fieldWidth + 6, fieldsY, fieldWidth, 16, label("minimum"));
                minimum.setMaxLength(3);
                minimum.setFilter(value -> value.matches("[0-9]*"));
                minimum.setValue("16");
                addRenderableWidget(minimum);
            } else {
                minimum = null;
            }
            if (producer != ProfessionType.FIREWORKSMAN) {
                for (int i = 0; i < pageSize(); i++) {
                    final int slot = i;
                    productSlots.add(addWidget(Button.builder(Component.empty(), b -> pickProduct(productPage * pageSize() + slot))
                            .bounds(gridX(), gridY() + i * SLOT, productWidth(), SLOT - 1).build()));
                }
                int pagesY = gridY() + pageSize() * SLOT;
                previousProduct = button("previous", gridX(), pagesY, 24, () -> pageProducts(-1));
                nextProduct = button("next", gridX() + productWidth() - 24, pagesY, 24, () -> pageProducts(1));
                previousProduct.setHeight(15);
                nextProduct.setHeight(15);
            }
            if (producer == ProfessionType.ALCHEMIST) {
                int optionW = (detailWidth() - 4) / 2;
                strengthButton = button("potion.base", detailX(), fieldsY + 18, optionW, () -> cyclePotion(true));
                bottleButton = button("potion.drink", detailX() + optionW + 4, fieldsY + 18, optionW, () -> cyclePotion(false));
                strengthButton.setHeight(15);
                bottleButton.setHeight(15);
            }
            addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), ignored -> requestBack())
                    .bounds(left + 11, top + panelHeight - 27, 69, 20).build(builder -> new LedgerControl(builder, "back")));
            saveButton = button("submit", right - 91, top + panelHeight - 27, 80, this::submit);
            saveButton.active = pendingSave.isEmpty();
            filterProducts("");
            return;
        }
        button("back", left + 8, top + panelHeight - 27, 66, this::onClose);
        if(!personal()){
            int w=policyTabWidth();
            button("farm_overview",right-10-2*w,top+2,w,()->FarmManage.open(this,entity,true)).setHeight(17);
            button("kitchen_overview",right-8-w,top+2,w,()->ChefManage.open(this,entity,true)).setHeight(17);
        }
        int gap = topGap();
        String[] topKeys = automatic ? new String[]{"orders", "rules", "new"}
                : new String[]{"orders", "rules", "supply", "new"};
        int[] topWidths = topButtonWidths(topKeys);
        int ordersX = left + 8;
        int rulesX = ordersX + topWidths[0] + gap;
        button("orders", ordersX, top + 25, topWidths[0], () -> switchTab(false));
        if (!personal()) button("rules", rulesX, top + 25, topWidths[1], () -> switchTab(true));
        int newWidth = automatic ? topWidths[2] : topWidths[3];
        int newX = right - 8 - newWidth;
        if (!automatic && !personal()) {
            int supplyX = newX - gap - topWidths[2];
            button("supply", supplyX, top + 25, topWidths[2], () -> {
                if (!pendingSave.isEmpty() || supplyPending || supplySubmitting || supplyOpen) {
                    return;
                }
                feedback = "";
                feedbackArgs = new Object[0];
                supplyPending = true;
                send("supplyPreview", "", 0, 0);
            });
        }
        button("new", newX, top + 25, newWidth, () -> {
            if (!pendingSave.isEmpty() || supplyPending || supplySubmitting) {
                return;
            }
            editing = true;
            pickedByPlayer = false;
            producer = personal()?personalRole():ProfessionType.WORKER;
            pickedProduct = "";
            fireworksKey = "";
            potionStrength = 0;
            potionContainer = 0;
            feedback = "";
            rebuild();
        });
        ListTag rows = rows();
        first = Math.min(first, Math.max(0, rows.size() - visibleRows()));
        selected = Math.max(0, Math.min(selected, rows.size() - 1));
        for (int i = first; i < Math.min(rows.size(), first + visibleRows()); i++) {
            int index = i;
            int rowWidth = panelWidth / 2 - 14;
            CompoundTag row = rows.getCompound(index);
            String name = row.hasUUID("Binding") ? row.getString("Book") : itemName(row.getString("Product"));
            Button choice = Button.builder(Component.literal(name), ignored -> {
                        if (this.selected != index) detailScroll = 0;
                        this.selected = index;
                        rebuild();
                    })
                    .bounds(left + 8, top + 48 + (i - first) * ROW_HEIGHT, rowWidth, 24).build();
            addWidget(choice);
        }
        if (rows.size() > visibleRows()) {
            button("previous", left + 80, top + panelHeight - 27, 26, () -> scroll(-1));
            button("next", left + 108, top + panelHeight - 27, 26, () -> scroll(1));
        }
        if(!automatic && !rows.isEmpty()){
            var row=rows.getCompound(selected);
            if(row.hasUUID("Id") && !row.getBoolean("Automatic") && TownProduction.livelihood(TownProduction.professionFor(row.getString("Product")))){
                button("revise_quantity",left+142+(panelWidth-236)/2,top+panelHeight-27,Math.max(24,(panelWidth-236)/2-4),()->reviseQuantity(rows().getCompound(selected))).active=canCancelSelected();
            }
        }
        if(!automatic && !personal() && !rows.isEmpty()){
            CompoundTag row=rows.getCompound(selected);
            if(row.hasUUID("Id") && TownProduction.livelihood(TownProduction.professionFor(row.getString("Product")))){
                var assign=button("reassign",left+140,top+panelHeight-27,Math.max(24,(panelWidth-236)/2-4),()->chooseAssignee(rows().getCompound(selected)));
                assign.active=row.getInt("InFlight")==0 && canCancelSelected();
            }
        }
        if (!rows.isEmpty()) {
            cancelButton = button(automatic ? "remove" : "cancel", right - 88, top + panelHeight - 27, 80, () -> {
                if (!canCancelSelected()) return;
                CompoundTag row = rows().getCompound(selected);
                if (row.hasUUID("Binding")) {
                    send("cancelBinding", row.getUUID("Binding").toString(), 0, 0);
                } else if (automatic) {
                    send("unrule", row.getString("Product"), 0, 0);
                } else {
                    send("cancel", row.getUUID("Id").toString(), 0, 0);
                }
            });
            updateCancelButton();
        }
    }

    private boolean canCancelSelected() {
        ListTag list = rows();
        if (selected < 0 || selected >= list.size()) return false;
        CompoundTag row = list.getCompound(selected);
        return row.hasUUID("Binding") || automatic ||
                row.hasUUID("Id") && !List.of("done", "cancelled", "stock_covered").contains(row.getString("Status"));
    }

    private void updateCancelButton() {
        if (cancelButton != null) cancelButton.active = canCancelSelected();
    }

    private int topGap() {
        return panelWidth >= 320 ? 4 : 2;
    }

    private int[] topButtonWidths(String[] keys) {
        int gap = topGap();
        int budget = Math.max(keys.length, panelWidth - 16 - gap * (keys.length - 1));
        int[] widths = new int[keys.length];
        int[] minimum = new int[keys.length];
        int sum = 0;
        for (int i = 0; i < keys.length; i++) {
            String key = keys[i];
            int natural = switch (key) {
                case "orders" -> 66;
                case "rules" -> 74;
                case "new" -> 71;
                default -> Math.max(62, font.width(label("supply").getString()) + 14);
            };
            widths[i] = natural;
            minimum[i] = Math.min(natural, Math.max(16, font.width(label(key).getString()) + 6));
            sum += natural;
        }
        while (sum > budget) {
            int pick = -1;
            for (int i = 0; i < widths.length; i++) {
                if (widths[i] > minimum[i]
                        && (pick < 0 || widths[i] - minimum[i] > widths[pick] - minimum[pick])) {
                    pick = i;
                }
            }
            if (pick < 0) {
                break;
            }
            widths[pick]--;
            sum--;
        }
        while (sum > budget) {
            int pick = -1;
            for (int i = 0; i < widths.length; i++) {
                if (widths[i] > 1 && (pick < 0 || widths[i] > widths[pick])) {
                    pick = i;
                }
            }
            if (pick < 0) {
                break;
            }
            widths[pick]--;
            sum--;
        }
        return widths;
    }

    private void switchTab(boolean rules) {
        if (!pendingSave.isEmpty() || supplyPending || supplySubmitting) {
            return;
        }
        automatic = rules;
        detailScroll = 0;
        first = 0;
        selected = 0;
        feedback = "";
        rebuild();
    }

    private void scroll(int direction) {
        first = Math.min(Math.max(0, first + direction), Math.max(0, rows().size() - visibleRows()));
        rebuild();
    }

    private List<ClientAlchemyCatalog.Entry> alchemyEntries() {
        return ClientAlchemyCatalog.entries(snapshot.hasUUID("TownId") ? snapshot.getUUID("TownId") : null);
    }

    private void filterProducts(String text) {
        String query = text.strip().toLowerCase(Locale.ROOT);
        knownPotions = alchemyEntries();
        var source = producer == ProfessionType.ALCHEMIST
                ? knownPotions.stream().map(entry -> "alch|" + entry.potionId() + "|none").toList() : products;
        matches = source.stream().filter(key->TownProduction.professionFor(key)==producer).filter(key -> key.toLowerCase(Locale.ROOT).contains(query)
                || itemName(key).toLowerCase(Locale.ROOT).contains(query)).toList();
        productPage = 0;
        if (!matches.contains(pickedProduct)) {
            pickedProduct = matches.size() == 1 ? matches.getFirst() : "";
        } else {
            productPage = matches.indexOf(pickedProduct) / pageSize();
        }
        updatePager();
        updatePotionOptions();
    }

    private static final List<String> MOD_LABELS = List.of("potion.base", "potion.long", "potion.strong");
    private static final List<String> CONTAINER_LABELS = List.of("potion.drink", "potion.splash", "potion.lingering");

    private void chooseProducer(ProfessionType choice) {
        smithRequest = null;
        if (!pendingSave.isEmpty() || producer == choice) {
            return;
        }
        String quantity = amount.getValue();
        String threshold = minimum == null ? null : minimum.getValue();
        producer = choice;
        pickedByPlayer = false;
        pickedProduct = "";
        potionStrength = 0;
        potionContainer = 0;
        feedback = "";
        if (choice == ProfessionType.ALCHEMIST) {
            ModNetworking.sendToServer(new ModNetworking.AlchemyCatalogRequestPayload());
        }
        rebuild();
        amount.setValue(quantity);
        if (threshold != null) {
            minimum.setValue(threshold);
        }
    }

    private void cyclePotion(boolean strength) {
        var entry = selectedPotion();
        if (entry == null) {
            return;
        }
        if (strength) {
            do {
                potionStrength = (potionStrength + 1) % 3;
            } while (potionStrength == 1 && !entry.hasLong() || potionStrength == 2 && !entry.hasStrong());
        } else {
            do {
                potionContainer = (potionContainer + 1) % 3;
            } while (potionContainer == 1 && !entry.hasSplash() || potionContainer == 2 && !entry.hasLingering());
        }
        updatePotionOptions();
    }

    private void updatePotionOptions() {
        if (producer != ProfessionType.ALCHEMIST || strengthButton == null || bottleButton == null) {
            return;
        }
        var potion = selectedPotion();
        if (potion == null || (potionStrength == 1 && !potion.hasLong()) || (potionStrength == 2 && !potion.hasStrong())) {
            potionStrength = 0;
        }
        if (potion == null || (potionContainer == 1 && !potion.hasSplash()) || (potionContainer == 2 && !potion.hasLingering())) {
            potionContainer = 0;
        }
        strengthButton.active = potion != null && (potion.hasLong() || potion.hasStrong());
        bottleButton.active = potion != null && (potion.hasSplash() || potion.hasLingering());
        strengthButton.setMessage(label(MOD_LABELS.get(potionStrength)));
        bottleButton.setMessage(label(CONTAINER_LABELS.get(potionContainer)));
    }

    private ClientAlchemyCatalog.Entry selectedPotion() {
        return alchemyEntries().stream()
                .filter(entry -> pickedProduct.equals("alch|" + entry.potionId() + "|none")).findFirst().orElse(null);
    }

    private String configuredProduct() {
        if (producer == ProfessionType.FIREWORKSMAN) {
            return fireworksKey;
        }
        var entry = producer == ProfessionType.ALCHEMIST ? selectedPotion() : null;
        if (entry == null) {
            return pickedProduct;
        }
        String strength = potionStrength == 1 && entry.hasLong() ? "long" : potionStrength == 2 && entry.hasStrong() ? "strong" : "";
        String bottle = potionContainer == 1 && entry.hasSplash() ? "splash"
                : potionContainer == 2 && entry.hasLingering() ? "lingering" : "";
        String modifier = strength.isEmpty() ? bottle : bottle.isEmpty() ? strength : strength + "+" + bottle;
        return "alch|" + entry.potionId() + "|" + (modifier.isEmpty() ? "none" : modifier);
    }

    private int gridY() { return top + 74; }
    private int gridX() { return left + 11; }
    private int productWidth() { return panelWidth / 2 - 16; }
    private int detailX() { return left + panelWidth / 2 + 6; }
    private int detailWidth() { return panelWidth / 2 - 17; }
    private int fieldY() { return top + Math.min(109, panelHeight - 61); }
    private int pageSize() { return Math.max(1, (panelHeight - 132) / SLOT); }

    private void updatePager() {
        for (int i = 0; i < productSlots.size(); i++) {
            int index = productPage * pageSize() + i;
            Button b = productSlots.get(i);
            b.visible = b.active = index < matches.size();
            if (b.visible) b.setMessage(Component.literal(itemName(matches.get(index))));
        }
        if (previousProduct == null || nextProduct == null) return;
        boolean many = matches.size() > pageSize();
        previousProduct.visible = nextProduct.visible = many;
        previousProduct.active = productPage > 0;
        nextProduct.active = (productPage + 1) * pageSize() < matches.size();
    }

    private void pickProduct(int index) {
        if (index < 0 || index >= matches.size()) return;
        pickedByPlayer = true;
        pickedProduct = matches.get(index);
        updatePotionOptions();
        if (feedback.equals("pick_product")) feedback = "";
    }

    private void pageProducts(int direction) {
        productPage = Math.clamp(productPage + direction, 0, Math.max(0, (matches.size() - 1) / pageSize()));
        updatePager();
    }

    private void showFeedback(String key, boolean error, Object... args) {
        feedback = key;
        feedbackArgs = args;
        feedbackError = error;
        if (editing && saveButton != null) {
            saveButton.active = pendingSave.isEmpty();
            saveButton.setMessage(label(pendingSave.isEmpty() ? "submit" : "saving"));
        }
    }

    boolean bindingRules() { return automatic; }

    void bindingSaved(String key) {
        savedBinding = key;
        backToList();
        first = selected = 0;
        send("read", "", 0, 0);
    }

    private void requestBack() {
        if (!pendingSave.isEmpty()) return;
        boolean dirty = (pickedByPlayer && !pickedProduct.isEmpty()) || !fireworksKey.isEmpty() || potionStrength != 0 || potionContainer != 0
                || !amount.getValue().equals(automatic ? "32" : "16") || (minimum != null && !minimum.getValue().equals("16"));
        if (dirty) minecraft.setScreen(new DraftDecision());
        else backToList();
    }

    private final class DraftDecision extends Screen implements UiNavigation.PaperNavigation {
        DraftDecision() { super(label("discard_title")); }
        private void resume(boolean discard) {
            if (discard) backToList();
            minecraft.setScreen(TownProductionScreen.this);
        }
        @Override protected void init() {
            int w = Math.min(140, (width - 52) / 2), y = height / 2 + 8;
            addRenderableWidget(Button.builder(label("keep_editing"), b -> resume(false))
                    .bounds(width / 2 - w - 3, y, w, 20).build(b -> new LedgerControl(b, "back")));
            addRenderableWidget(Button.builder(label("discard"), b -> resume(true))
                    .bounds(width / 2 + 3, y, w, 20).build(b -> new LedgerControl(b, "cancel")));
        }
        @Override public void renderBackground(GuiGraphics g, int mx, int my, float tick) {
            super.renderBackground(g, mx, my, tick);
            RegisterArt.frame(g, "hammer", width, height);
            g.drawString(font, title, (width - font.width(title)) / 2, height / 2 - 13, PAPER.title(), false);
        }
        @Override public void onClose() { resume(false); }
        @Override public boolean isPauseScreen() { return false; }
    }

    private void backToList() {
        smithRequest = null;
        editing = false;
        feedback = pendingSave.isEmpty() ? "" : "saving";
        feedbackError = false;
        rebuild();
    }

    private void selectSaved(CompoundTag result) {
        ListTag list = rows();
        for (int i = list.size() - 1; i >= 0; i--) {
            CompoundTag row = list.getCompound(i);
            if (automatic ? row.getString("Product").equals(result.getString("Product"))
                    : result.hasUUID("SavedOrder") && result.getUUID("SavedOrder").equals(row.getUUID("Id"))) {
                selected = i;
                first = Math.max(0, i - visibleRows() + 1);
                return;
            }
        }
    }

    private static int number(EditBox box) {
        return box.getValue().isEmpty() ? 0 : Integer.parseInt(box.getValue());
    }

    private void submit() {
        if (!pendingSave.isEmpty()) {
            return;
        }
        String product = configuredProduct();
        if (product.isEmpty()) {
            showFeedback("pick_product", true);
            return;
        }
        int count = number(amount);
        int lower = automatic ? number(minimum) : 0;
        if (count < 1 || (automatic && (lower < 1 || lower > count))) {
            showFeedback(automatic ? "bad_rule" : "bad_quantity", true);
            return;
        }
        pendingSave = automatic ? "rule" : "add";
        showFeedback("saving", false);
        send(pendingSave, product, count, !automatic && TownProduction.livelihood(TownProduction.professionFor(product)) ? snapshot.getInt("OrderRevision") : lower);
    }

    private static String itemName(String key) {
        return stack(key).getHoverName().getString();
    }

    private static ItemStack stack(String key) {
        if (key.startsWith("alch|")) {
            return ClientAlchemyCatalog.displayStackForKey(key);
        }
        if (key.startsWith("fw|")) {
            return FireworksCatalog.displayStack(key);
        }
        if(key.startsWith("cook|")||key.startsWith("farm|")) return supplyStack(key.substring(5));
        return new ItemStack(WorkshopCrafts.BuiltInItemKey.item(key));
    }

    private static ItemStack supplyStack(String id) {
        ResourceLocation location = ResourceLocation.tryParse(id);
        var item = location == null ? null : BuiltInRegistries.ITEM.get(location);
        return new ItemStack(item == null ? net.minecraft.world.item.Items.AIR : item);
    }

    private boolean supplyCanSubmit() {
        return supplyOpen && !supplySubmitting && !supplyPartial && !supplyToken.isEmpty() && supplyRows.stream().anyMatch(SupplyRow::craftable);
    }

    private int[] supplyLayout() {
        int modalWidth = Math.min(406, Math.max(40, width - 44));
        if (modalWidth > width) {
            modalWidth = Math.max(1, width);
        }
        int modalHeight = Math.min(237, Math.max(80, height - 24));
        if (modalHeight > height) {
            modalHeight = Math.max(1, height);
        }
        int modalX = (width - modalWidth) / 2;
        int modalY = (height - modalHeight) / 2;
        int footerY = modalY + modalHeight - 27;
        int listTop = modalY + (supplyPartial ? 36 : 24);
        int listHeight = Math.max(1, footerY - 5 - listTop);
        int rowHeight = Math.min(24, listHeight);
        int visible = Math.max(1, listHeight / Math.max(1, rowHeight));
        return new int[]{modalX, modalY, modalWidth, modalHeight, footerY, listTop, listHeight, rowHeight, visible};
    }

    private static boolean inBox(double mouseX, double mouseY, int x, int y, int w, int h) {
        return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
    }

    private void drawFitted(GuiGraphics gfx, Component text, int x, int width, int y, int color, boolean centered) {
        String raw = text.getString();
        int available = Math.max(1, width);
        int measured = font.width(raw);
        if (measured <= available) {
            gfx.drawString(font, raw, centered ? x + (available - measured) / 2 : x, y, color, false);
            return;
        }
        int dots = font.width("…");
        String shortText = available < dots ? font.plainSubstrByWidth(raw, available)
                : font.plainSubstrByWidth(raw, available - dots) + "…";
        gfx.drawString(font, shortText, x, y, color, false);
        if (inBox(reasonMouseX, reasonMouseY, x, y - 1, available, font.lineHeight + 2)) {
            hoveredReason = text;
        }
    }

    private static void drawSupplyMarker(GuiGraphics gfx, int x, int y, int color) {
        for (int i = 0; i < 7; i++) {
            gfx.fill(x + i, y + i, x + i + 1, y + i + 1, color);
            gfx.fill(x + 6 - i, y + i, x + 7 - i, y + i + 1, color);
        }
    }

    private void submitSupply() {
        if (!supplyCanSubmit()) return;
        supplySubmitting = true;
        previewSubmit.active = false;
        send("supply", supplyToken, 0, 0);
    }

    private void renderSupply(GuiGraphics gfx, int mouseX, int mouseY) {
        int[] layout = supplyLayout();
        int modalX = layout[0];
        int modalY = layout[1];
        int modalW = layout[2];
        int modalH = layout[3];
        int footerY = layout[4];
        int listTop = layout[5];
        int listHeight = layout[6];
        int rowHeight = layout[7];
        int visible = layout[8];
        RegisterArt.frame(gfx, "hammer", width, height);
        drawFitted(gfx, label("supply_preview"), modalX + 8, modalW - 16, modalY + 6,
                PAPER.title(), true);
        PAPER.rule(gfx, modalX + 10, modalY + 19, modalW - 20);
        if (supplyPartial) {
            drawFitted(gfx, label(supplyFull?"supply_full":"supply_partial"), modalX + 8, modalW - 16, modalY + 24, AMBER, true);
        }
        int maxScroll = Math.max(0, supplyRows.size() - visible);
        supplyScroll = Math.clamp(supplyScroll, 0, maxScroll);
        boolean scrollable = supplyRows.size() > visible;
        int rowX = modalX + 8;
        int rowW = modalW - 16 - (scrollable ? 7 : 0);
        if (supplyRows.isEmpty()) {
            drawFitted(gfx, label("supply_empty"), modalX + 10, modalW - 20,
                    listTop + Math.max(0, (listHeight - font.lineHeight) / 2), TEXT, true);
        } else {
            for (int slot = 0; slot < visible; slot++) {
                int index = supplyScroll + slot;
                if (index >= supplyRows.size()) {
                    break;
                }
                SupplyRow row = supplyRows.get(index);
                int rowY = listTop + slot * rowHeight;
                boolean hover = inBox(mouseX, mouseY, rowX, rowY, rowW, rowHeight);
                PAPER.row(gfx, rowX, rowY, rowW, Math.max(1, rowHeight - 1), hover, false);
                ItemStack icon = supplyStack(row.item());
                int iconY = rowY + Math.max(0, (rowHeight - 16) / 2);
                gfx.renderItem(icon, rowX + 4, iconY);
                String name = icon.isEmpty() ? row.item() : icon.getHoverName().getString();
                String countText = "×" + row.count();
                int contentRight = rowX + rowW - 4;
                int markerSpace = row.craftable() ? 0 : 9;
                int countX = contentRight - markerSpace - font.width(countText);
                int textX = rowX + 24;
                int nameWidth = Math.max(1, countX - textX - 4);
                String shown = name;
                if (font.width(shown) > nameWidth) {
                    if (hover) {
                        hoveredReason = Component.literal(name);
                        reasonMouseX = mouseX;
                        reasonMouseY = mouseY;
                    }
                    int ellipsis = font.width("…");
                    shown = nameWidth > ellipsis
                            ? font.plainSubstrByWidth(name, nameWidth - ellipsis) + "…"
                            : font.plainSubstrByWidth(name, nameWidth);
                }
                int textY = rowY + Math.max(1, (rowHeight - font.lineHeight) / 2);
                gfx.drawString(font, shown, textX, textY, row.craftable() ? TEXT : AMBER, false);
                gfx.drawString(font, countText, countX, textY, row.craftable() ? TEXT : AMBER, false);
                if (!row.craftable()) {
                    drawSupplyMarker(gfx, contentRight - 7, rowY + Math.max(0, (rowHeight - 7) / 2), AMBER);
                }
            }
            if (scrollable) {
                supplyTrack = UiScroll.of(listTop, listHeight, visible, supplyRows.size(), supplyScroll);
                PAPER.scroll(gfx, modalX + modalW - 10, 4, supplyTrack);
            }
        }
        previewBack.render(gfx, mouseX, mouseY, 0);
        previewSubmit.render(gfx, mouseX, mouseY, 0);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double x, double y) {
        if(!reviseOrder.isEmpty())return true;
        if(!assignOrder.isEmpty()){if(y!=0){staffPage-=(int)Math.signum(y);rebuild();}return true;}
        if (supplyOpen) {
            if (y != 0) {
                int[] layout = supplyLayout();
                if (inBox(mouseX, mouseY, layout[0], layout[1], layout[2], layout[3])) {
                    int maxScroll = Math.max(0, supplyRows.size() - layout[8]);
                    supplyScroll = Math.clamp(supplyScroll - (int) Math.signum(y), 0, maxScroll);
                }
            }
            return true;
        }
        if (fireworksOpen) {
            recipeEditor.scroll(y);
            return true;
        }
        if (editing && producer != ProfessionType.FIREWORKSMAN && inBox(mouseX, mouseY, gridX(), gridY(), productWidth(), pageSize() * SLOT) && y != 0) {
            pageProducts(y > 0 ? -1 : 1);
            return true;
        }
        if (!editing && detailTrack != null && y != 0 && inBox(mouseX, mouseY, detailX() - 4,
                detailTrack.top(), detailWidth() + 8, detailTrack.height())) {
            detailScroll = Math.clamp(detailScroll - (int) Math.signum(y) * 12, 0, detailTrack.maximum());
            return true;
        }
        if (!editing && mouseX >= left && mouseX < left + panelWidth / 2 && mouseY >= top + 48 && mouseY < top + 48 + visibleRows() * ROW_HEIGHT && y != 0) {
            scroll(y > 0 ? -1 : 1);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, x, y);
    }

    private int productAt(double mouseX, double mouseY) {
        if (!inBox(mouseX, mouseY, gridX(), gridY(), productWidth(), pageSize() * SLOT)) return -1;
        int index = productPage * pageSize() + (int) (mouseY - gridY()) / SLOT;
        return index < matches.size() ? index : -1;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if(!assignOrder.isEmpty()||!reviseOrder.isEmpty()){
            if(!(getFocused() instanceof EditBox)&&UiNavigation.inventoryMouse(minecraft, button)){onClose();return true;}
            return super.mouseClicked(mouseX,mouseY,button);
        }
        if (supplyOpen) {
            if (UiNavigation.inventoryMouse(minecraft, button)) {
                onClose();
            } else {
                int[] box = supplyLayout();
                if (button == 0 && supplyTrack != null && supplyTrack.contains(mouseY)
                        && inBox(mouseX, mouseY, box[0] + box[2] - 13, supplyTrack.top(), 9, supplyTrack.height())) {
                    supplyGrab = supplyTrack.grab(mouseY);
                    supplyScroll = supplyTrack.drag(mouseY, supplyGrab);
                } else super.mouseClicked(mouseX, mouseY, button);
            }
            return true;
        }
        if ((fireworksOpen || !(getFocused() instanceof EditBox)) && UiNavigation.inventoryMouse(minecraft, button)) {
            onClose();
            return true;
        }
        if (fireworksOpen) {
            if (button == 0) {
                fireworksOpen = recipeEditor.click(mouseX, mouseY, key -> fireworksKey = key);
            }
            return true;
        }
        if (!editing && button == 0 && detailTrack != null && detailTrack.contains(mouseY)
                && inBox(mouseX, mouseY, detailX() + detailWidth() - 4, detailTrack.top(), 8, detailTrack.height())) {
            detailGrab = detailTrack.grab(mouseY);
            detailScroll = detailTrack.drag(mouseY, detailGrab);
            return true;
        }
        boolean handled = super.mouseClicked(mouseX, mouseY, button);
        if (!handled && button == 0) setFocused(null);
        return handled;
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (button == 0 && fireworksOpen) return recipeEditor.drag(my);
        if (button == 0 && supplyOpen && supplyTrack != null && supplyGrab >= 0) {
            supplyScroll = supplyTrack.drag(my, supplyGrab);
            return true;
        }
        if (button == 0 && !supplyOpen && detailTrack != null && detailGrab >= 0) {
            detailScroll = detailTrack.drag(my, detailGrab);
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (button == 0) { detailGrab = supplyGrab = -1; recipeEditor.release(); }
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public void onClose() {
        if(!reviseOrder.isEmpty()){reviseOrder="";rebuild();return;}
        if(!assignOrder.isEmpty()){assignOrder="";rebuild();return;}
        if (supplyOpen) {
            clearSupplyPreview();
            rebuild();
        } else if (fireworksOpen) {
            fireworksOpen = recipeEditor.back();
        } else if (editing) {
            requestBack();
        } else if (desk != null) {
            desk.backFromService();
        } else if (returnPoint != null) {
            returnPoint.reopen(this);
        } else if (fromNotice) {
            minecraft.setScreen(new NoticeScreen(noticeBack));
        } else super.onClose();
    }

    @Override public ResidentReturn residentReturn() { return returnPoint; }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (getFocused() instanceof EditBox && (key == org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER
                || key == org.lwjgl.glfw.GLFW.GLFW_KEY_KP_ENTER)) {
            setFocused(null);
            return true;
        }
        if (supplyOpen) {
            if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE
                    || UiNavigation.inventoryKey(minecraft, key, scanCode)) {
                onClose();
                return true;
            }
            return super.keyPressed(key, scanCode, modifiers);
        }
        if (fireworksOpen) {
            if (UiNavigation.inventoryKey(minecraft, key, scanCode)) {
                onClose();
            } else if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) {
                fireworksOpen = recipeEditor.back();
            }
            return true;
        }
        if (!(getFocused() instanceof EditBox) && UiNavigation.inventoryKey(minecraft, key, scanCode)) {
            onClose();
            return true;
        }
        return super.keyPressed(key, scanCode, modifiers);
    }

    @Override
    public void render(GuiGraphics gfx, int mouseX, int mouseY, float partialTick) {
        hoveredReason = null;
        reasonMouseX = mouseX;
        reasonMouseY = mouseY;
        super.render(gfx, mouseX, mouseY, partialTick);
        if(!reviseOrder.isEmpty()){center(gfx,label("revise_quantity"),top+panelHeight/2-18,HEADING);return;}
        if(!assignOrder.isEmpty()){center(gfx,label("reassign"),top+15,HEADING);return;}
        // Do not draw items on the obscured list (their elevated Z leaks through the overlay).
        if (supplyOpen) {
            renderSupply(gfx, mouseX, mouseY);
            if (hoveredReason != null) {
                gfx.renderTooltip(font, font.split(hoveredReason, Math.max(60, Math.min(260, width - 24))), reasonMouseX, reasonMouseY);
            }
            return;
        }
        Component heading = editing ? label(automatic ? "new_rule" : "new_order") : title;
        String town = snapshot.getString("Town");
        gfx.drawString(font, heading, left + 8, top + 8, PAPER.title(), false);
        if (!town.isEmpty()) {
            int reserved=!editing&&!personal()?policyTabWidth()*2+7:0;
            String shown = font.plainSubstrByWidth(town, Math.max(0, panelWidth - 26 - font.width(heading) - reserved));
            gfx.drawString(font, shown, left + panelWidth - 8 - reserved - font.width(shown), top + 8, 0xff386657, false);
        }
        if (editing) {
            renderEditor(gfx, mouseX, mouseY);
        } else {
            renderList(gfx, mouseX, mouseY);
        }
        if (!feedback.isEmpty() && !supplyOpen) {
            if (editing && panelHeight < 180) {
                drawFitted(gfx, label(feedback, feedbackArgs), left + 84, panelWidth - 178,
                        top + panelHeight - 21, feedbackError ? AMBER : GREEN, false);
            } else {
                gfx.fill(left + 5, top + panelHeight - 42, left + panelWidth - 5, top + panelHeight - 29, PAPER.surface());
                center(gfx, label(feedback, feedbackArgs), top + panelHeight - 40, feedbackError ? AMBER : GREEN);
            }
        }
        if (fireworksOpen) {
            recipeEditor.renderStandalone(gfx, mouseX, mouseY, width, height);
        }
        if (hoveredReason != null && !fireworksOpen) {
            int wrap = Math.max(60, Math.min(260, width - 24));
            gfx.renderTooltip(font, font.split(hoveredReason, wrap), reasonMouseX, reasonMouseY);
        }
    }

    @Override public void renderBackground(GuiGraphics gfx, int mx, int my, float tick) {
        super.renderBackground(gfx, mx, my, tick);
        if (supplyOpen) return;
        RegisterArt.frame(gfx, "hammer", width, height);
        PAPER.rule(gfx, left + 10, top + 20, panelWidth - 20);
        if(!reviseOrder.isEmpty())fieldPaper(gfx,revisedQuantity,19);
        if (editing && !fireworksOpen) {
            fieldPaper(gfx,search,19);
            fieldPaper(gfx,amount,16);
            fieldPaper(gfx,minimum,16);
        }
    }

    private void center(GuiGraphics gfx, Component text, int y, int color) {
        String fitted = font.plainSubstrByWidth(text.getString(), panelWidth - 16);
        gfx.drawString(font, fitted, left + (panelWidth - font.width(fitted)) / 2, y, color, false);
    }

    private void renderEditor(GuiGraphics gfx, int mouseX, int mouseY) {
        int x = detailX(), w = detailWidth();
        gfx.fill(x - 6, gridY(), x - 5, top + panelHeight - 45, PAPER.edge());
        drawFitted(gfx, label(automatic ? "target" : "quantity"), amount.getX(), amount.getWidth(),
                fieldY() - 10, TEXT, false);
        if (automatic) drawFitted(gfx, label("minimum"), minimum.getX(), minimum.getWidth(), fieldY() - 10, TEXT, false);
        String product = configuredProduct();
        if (!product.isEmpty() && panelHeight < 168) {
            drawFitted(gfx, stack(product).getHoverName(), x, w, gridY() - 1, HEADING, false);
        } else if (!product.isEmpty()) {
            ItemStack picked = stack(product);
            gfx.renderItem(picked, x, gridY() - 1);
            drawFitted(gfx, picked.getHoverName(), x + 20, w - 20, gridY() + 2, HEADING, false);
            if (inBox(mouseX, mouseY, x, gridY() - 2, w, 18)) gfx.renderTooltip(font, picked, mouseX, mouseY);
        } else if (panelHeight >= 180) drawFitted(gfx, label("pick_product"), x, w, gridY() + 2, HEADING, false);
        if (producer == ProfessionType.ALCHEMIST || producer == ProfessionType.FIREWORKSMAN) {
            drawFitted(gfx, label(producer == ProfessionType.ALCHEMIST ? "batch.alchemy" : "batch.fireworks"),
                    x, w, top + 54, TEXT, false);
        }
        if (producer == ProfessionType.FIREWORKSMAN) return;
        int hovered = productAt(mouseX, mouseY);
        int start = productPage * pageSize();
        for (int slot = 0; slot < pageSize() && start + slot < matches.size(); slot++) {
            int y = gridY() + slot * SLOT, index = start + slot;
            String key = matches.get(index);
            ItemStack icon = stack(key);
            boolean focused = slot < productSlots.size() && productSlots.get(slot).isFocused();
            PAPER.row(gfx, gridX(), y, productWidth(), SLOT - 1, hovered == index || focused, key.equals(pickedProduct));
            gfx.renderItem(icon, gridX() + 3, y + 2);
            drawFitted(gfx, icon.getHoverName(), gridX() + 22, productWidth() - 24, y + 6, TEXT, false);
        }
        if (matches.isEmpty()) drawFitted(gfx, label("no_products"), gridX(), productWidth(), gridY() + 5, TEXT, false);
        if (hovered >= 0) gfx.renderTooltip(font, stack(matches.get(hovered)), mouseX, mouseY);
    }

    private void renderList(GuiGraphics gfx, int mouseX, int mouseY) {
        ListTag list = rows();

        if (list.isEmpty()) {
            center(gfx, label(automatic ? "no_rules" : "no_orders"), top + 78, TEXT);
            return;
        }
        int rowWidth = panelWidth / 2 - 14;
        String hoveredProduct = "";
        for (int i = first; i < Math.min(list.size(), first + visibleRows()); i++) {
            CompoundTag row = list.getCompound(i);
            int x = left + 8;
            int y = top + 48 + (i - first) * ROW_HEIGHT;
            if (!row.hasUUID("Binding") && mouseX >= x && mouseX < x + rowWidth && mouseY >= y && mouseY < y + 24) {
                hoveredProduct = row.getString("Product");
            }
            boolean focused = getFocused() instanceof Button b && b.getX() == x && b.getY() == y;
            PAPER.row(gfx, x, y, rowWidth, 24, focused || inBox(mouseX, mouseY, x, y, rowWidth, 24), i == selected);
            if (row.hasUUID("Binding")) {
                gfx.renderItem(new ItemStack(net.minecraft.world.item.Items.BOOK), x + 4, y + 4);
                String kind = label(row.getBoolean("Scholar") ? "kind.scholar" : "kind.binding").getString();
                gfx.drawString(font, font.plainSubstrByWidth(kind + " · "
                        + row.getString("Book"), rowWidth - 30), x + 24, y + 3, TEXT, false);
                gfx.drawString(font, font.plainSubstrByWidth(row.getString("Label"), rowWidth - 30),
                        x + 24, y + 13, TEXT, false);
                if (i == selected) gfx.renderOutline(x, y, rowWidth, 24, HEADING);
                continue;
            }
            gfx.renderItem(stack(row.getString("Product")), x + 4, y + 4);
            gfx.drawString(font, font.plainSubstrByWidth(itemName(row.getString("Product")), rowWidth - 30),
                    x + 24, y + 4, TEXT, false);
            int current = row.getInt(automatic ? "Stock" : "Delivered");
            meter(gfx, x + 24, y + 16, rowWidth - 29, 3, current, row.getInt("Target"), rowColor(row));
            if (i == selected) {
                gfx.renderOutline(x, y, rowWidth, 24, HEADING);
            }
        }
        CompoundTag row = list.getCompound(selected);
        int x = detailX(), w = detailWidth(), start = top + 48;
        int h = panelHeight - (feedback.isEmpty() ? 82 : 93);
        int lineH = font.lineHeight + 2, textW = w - 10;
        boolean binding = row.hasUUID("Binding");
        Component heading = binding
                ? Component.literal(label(row.getBoolean("Scholar") ? "kind.scholar" : "kind.binding").getString()
                        + (row.getString("Book").isBlank() ? "" : " · " + row.getString("Book")))
                : stack(row.getString("Product")).getHoverName();
        record Line(net.minecraft.util.FormattedCharSequence text, int color) {}
        List<Line> lines = new ArrayList<>();
        java.util.function.BiConsumer<Component, Integer> append = (text, color) -> {
            if (!text.getString().isBlank()) for (var line : font.split(text, textW)) lines.add(new Line(line, color));
        };
        if (binding) {
            append.accept(Component.literal(row.getString("Label")), TEXT);
        } else {
            int target = row.getInt("Target"), current = row.getInt(automatic ? "Stock" : "Delivered");
            if (automatic) {
                append.accept(current < 0 ? label("stock_unknown") : label("stock", current, target), TEXT);
                append.accept(label("rule_summary", row.getInt("Minimum"), target), TEXT);
            } else {
                append.accept(row.getString("Status").equals("stock_covered") ? label("delivered", current) : label("progress", current, target), TEXT);
                if (row.getInt("InFlight") > 0) append.accept(label("in_flight", row.getInt("InFlight")), HEADING);
                append.accept(label("status." + row.getString("Status")), rowColor(row));
                append.accept(Component.literal(row.getString("Worker")), TEXT);
                if(row.hasUUID("Assignee"))append.accept(label("assigned_to",row.getString("AssigneeName")),TEXT);
            }
        }
        Component reason = reasonFor(row);
        if (reason != null) append.accept(reason, AMBER);
        int body = binding ? 20 : 30;
        int contentH = body + lines.size() * lineH;
        detailScroll = Math.clamp(detailScroll, 0, Math.max(0, contentH - h));
        detailTrack = UiScroll.of(start, h, h, contentH, detailScroll);
        gfx.fill(x - 6, start, x - 5, start + h, PAPER.edge());
        gfx.enableScissor(x, start, x + w, start + h);
        try {
            int y = start - detailScroll;
            ItemStack icon = binding ? new ItemStack(net.minecraft.world.item.Items.BOOK) : stack(row.getString("Product"));
            gfx.renderItem(icon, x + 1, y + 1);
            int headX = x + 21, headW = textW - 21;
            if (binding && row.getBoolean("Scholar")) {
                TownIcons.drawSmall(gfx, TownIcons.small(ProfessionType.SCHOLAR), headX, y + 4);
                headX += TownIcons.SMALL_SIZE + 2;
                headW -= TownIcons.SMALL_SIZE + 2;
            }
            drawFitted(gfx, heading, headX, headW, y + 5, HEADING, false);
            if (!binding) {
                int target = row.getInt("Target"), current = row.getInt(automatic ? "Stock" : "Delivered");
                meter(gfx, x + 1, y + 21, textW - 1, 4, current, target, rowColor(row));
                if (automatic) {
                    int marker = x + Math.clamp((textW - 2) * row.getInt("Minimum") / Math.max(1, target), 0, textW - 2);
                    gfx.fill(marker, y + 19, marker + 1, y + 27, 0xff9c6a29);
                }
                if (mouseY >= start && inBox(mouseX, mouseY, x, y, 18, 18)) hoveredProduct = row.getString("Product");
            }
            int lineY = y + body;
            for (Line line : lines) {
                if (lineY + font.lineHeight > start && lineY < start + h)
                    gfx.drawString(font, line.text(), x + 1, lineY, line.color(), false);
                lineY += lineH;
            }
        } finally { gfx.disableScissor(); }
        if (detailTrack.maximum() > 0) PAPER.scroll(gfx, x + w - 3, 4, detailTrack);
        if (!hoveredProduct.isEmpty()) {
            gfx.renderTooltip(font, stack(hoveredProduct), mouseX, mouseY);
        }
    }

    private Component reasonFor(CompoundTag row) {
        String json = row.getString("Reason");
        if (json.isEmpty()) return null;
        if (minecraft != null && minecraft.level != null) {
            try {
                Component parsed = Component.Serializer.fromJson(json, minecraft.level.registryAccess());
                if (parsed != null && !parsed.getString().isEmpty()) return parsed;
            } catch (RuntimeException ignored) {
                // Keep the plain server rendering if a saved reason cannot be decoded.
            }
        }
        return Component.literal(json);
    }

    private int rowColor(CompoundTag row) {
        if (automatic) {
            return row.getInt("Stock") < row.getInt("Minimum") ? AMBER : GREEN;
        }
        return switch (row.getString("Status")) {
            case "materials", "storage", "station" -> AMBER;
            case "done", "working", "stock_covered" -> GREEN;
            default -> HEADING;
        };
    }

    private static void meter(GuiGraphics gfx, int x, int y, int width, int height, int value, int target, int color) {
        gfx.fill(x, y, x + width, y + height, 0xffababab);
        int filled = Math.clamp(value, 0, target) * width / Math.max(1, target);
        if (filled > 0) {
            gfx.fill(x, y, x + filled, y + height, color);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
