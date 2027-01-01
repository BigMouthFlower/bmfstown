package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiSounds;
import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.network.ArmoryNetwork;
import com.bmf.bmfstown.network.ModNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.bmf.bmfstown.client.ui.UiTheme.PAPER;
import com.bmf.bmfstown.client.ui.RegisterArt;
import com.bmf.bmfstown.client.ui.JournalArt;
import com.bmf.bmfstown.client.ui.UiScroll;

/** Bookkeeper's batch town equipment configuration and repair switch screen. */
public final class ArmoryScreen extends Screen implements ResidentReturn.Source, UiNavigation.PaperNavigation, UiNavigation.ExitChain {
    private static final int ROW_H = 44;
    private int slotCols(){return rightW()>=152?2:1;}
    private int slotRows(){return 6/slotCols();}
    private int slotHeight(){return Math.min(slotCols()==2?43:26,Math.max(16,(footerY()-listY()-14)/slotRows()));}
    private int slotX(int index){return rightX()+index%slotCols()*rightW()/slotCols();}
    private int slotY(int index){return listY()+index/slotCols()*slotHeight();}
    private int slotW(int index){int c=index%slotCols();return (c+1)*rightW()/slotCols()-c*rightW()/slotCols()-1;}
    private UiScroll peopleScroll(int count){
        int visible=visibleRows();return UiScroll.of(listY(),visible*ROW_H-2,visible,count,listStart);
    }
    private int peopleGrab=-1;
    private static final String[] SLOT_KEYS = {"weapon", "shield", "head", "chest", "legs", "feet"};
    private static final int HEADING = 0xff363636;
    private static final int TEXT = PAPER.ink();
    private static final int MUTED = PAPER.muted();
    private static final int GREEN = 0xff35652c;
    private static final int AMBER = 0xff933a19;

    private static WeakReference<Screen> opener = new WeakReference<>(null);
    private static int openingEntity = Integer.MIN_VALUE;
    private static String openingToken = "";

    CompoundTag state(){return snapshot;}
    Set<UUID> selection(){return Set.copyOf(selected);}
    private final int entity;
    private final ResidentReturn returnPoint;
    private BookkeepingDeskScreen deskParent;
    private GuardDesk equipmentParent;
    void fromEquipment(GuardDesk screen){equipmentParent=screen;discardConfirmed=false;}
    void closeService(Screen owner){
        var game = Minecraft.getInstance();
        if (!ownsActivePage(game, owner)) return;
        equipmentParent=null;
        if(deskParent!=null)deskParent.backFromService();
        else if(returnPoint!=null)returnPoint.reopen(owner);
        else game.setScreen(null);
    }
    private CompoundTag snapshot = new CompoundTag();
    private final Set<UUID> selected = new LinkedHashSet<>();
    private final Map<UUID, Map<String, String>> drafts = new LinkedHashMap<>();
    private final Map<String, List<Option>> options = new LinkedHashMap<>();
    private final Map<UUID,Set<String>> editedSlots=new LinkedHashMap<>();
    private boolean dirty;
    private void chooseSlot(String key,String item){
        for(UUID id:selected){
            var d=drafts.get(id);if(d==null)continue;
            if(!item.equals(d.getOrDefault(key,""))){
                d.put(key,item);editedSlots.computeIfAbsent(id,k->new LinkedHashSet<>()).add(key);
            }
        }
        applySnapshot(snapshot,true);
    }
    private boolean discardConfirmed;
    private String pendingSave = "";
    private UUID pendingRepair;
    private String feedback = "";
    private boolean feedbackError;
    private int listStart;
    private int ticks;

    private record Option(String id, int count) {}
    private record BatchValue(String common, boolean mixed, boolean emptySelection) {}

    private ArmoryScreen(ArmoryNetwork.Snapshot packet, ResidentReturn returnPoint) {
        super(Component.translatable("gui.bmfstown.armory.title"));
        this.entity = packet.entity();
        this.returnPoint = returnPoint;
        this.applySnapshot(packet.data(), false);
    }

    private static boolean openingSquads;
    public static void openSquads(int entity) { open(entity, true); }
    public static void open(int entity) { open(entity, false); }
    private static void open(int entity, boolean squads) {
        Minecraft game = Minecraft.getInstance();
        Screen source = game.screen;
        if (game.player == null || !game.player.containerMenu.getCarried().isEmpty()) {
            return;
        }
        if (entity<0 ? (!(source instanceof BookkeepingDeskScreen) || game.player.containerMenu!=game.player.inventoryMenu)
                : (!(source instanceof ResidentScreen resident) || resident.getMenu()!=game.player.containerMenu)) {
            return;
        }
        openingSquads = squads;
        opener = new WeakReference<>(source);
        openingEntity = entity;
        openingToken = UUID.randomUUID().toString();
        CompoundTag data = new CompoundTag();
        data.putString("Token", openingToken);
        ModNetworking.sendToServer(new ArmoryNetwork.Request(entity, "open", data));
    }

    public static void receive(ArmoryNetwork.Snapshot packet) {
        Minecraft game = Minecraft.getInstance();
        if (packet.open()) {
            if (packet.entity() == openingEntity && !openingToken.isEmpty()
                    && openingToken.equals(packet.data().getString("Token"))
                    && !packet.data().getBoolean("Rejected")
                    && game.screen != null && game.screen == opener.get()) {
                Screen source = opener.get();
                opener.clear();
                openingToken = "";
                openingEntity = Integer.MIN_VALUE;
                if (game.player == null || !game.player.containerMenu.getCarried().isEmpty()) {
                    return;
                }
                if(source instanceof BookkeepingDeskScreen desk && packet.entity()<0){
                    var screen=new ArmoryScreen(packet,null);screen.deskParent=desk;
                    game.setScreen(openingSquads ? new GuardDesk(screen, true) : GuardDesk.equipment(screen));
                }else if (source instanceof ResidentScreen resident
                        && game.player.containerMenu == resident.getMenu()) {
                    ResidentReturn origin = resident.returnPoint();
                    com.bmf.bmfstown.client.ui.CursorHandoff.run(() -> {
                        game.player.closeContainer();
                        var screen = new ArmoryScreen(packet, origin);
                        game.setScreen(openingSquads ? new GuardDesk(screen, true) : GuardDesk.equipment(screen));
                    });
                }
            }
            return;
        }
        // An in-flight repair can finish while the player configures another slot or
        // considers discarding edits. Follow only these live screens' actual parents;
        // don't retain a global armory reference or restore a screen the player left.
        Screen receiver = game.screen;
        while (true) {
            if (receiver instanceof ArmoryPicker picker) receiver = picker.parentScreen();
            else if (receiver instanceof DraftConfirmation confirmation) receiver = confirmation.armory;
            else break;
        }
        ArmoryScreen session = receiver instanceof GuardDesk desk ? desk.host
                : receiver instanceof ArmoryScreen armory ? armory : null;
        if (session == null || session.entity != packet.entity()) return;
        CompoundTag reply = packet.data();
        // Several service entries share an entity key. Never mix two towns' inventories.
        if (reply.hasUUID("TownId") && session.snapshot.hasUUID("TownId")
                && !reply.getUUID("TownId").equals(session.snapshot.getUUID("TownId"))) return;
        if (receiver instanceof GuardDesk desk) {
            if (receiver != game.screen && reply.getBoolean("SessionEnded")) return;
            desk.receive(reply);
        } else session.receiveSnapshot(reply);
        if (game.screen instanceof ArmoryPicker picker && picker.parentScreen() == receiver) {
            if (reply.contains("Options", Tag.TAG_LIST) && reply.contains("Residents", Tag.TAG_LIST))
                picker.updateStock(session.countsFor(picker.slotKey()), session.stockComplete());
            else if (reply.getBoolean("Rejected") && "read".equals(reply.getString("Reply")))
                game.setScreen(receiver);
        }
    }

    /** Keep vanilla confirmation layout, callbacks and Escape semantics; paint only the controls. */
    static class Confirmation extends UiNavigation.Confirmation {
        Confirmation(it.unimi.dsi.fastutil.booleans.BooleanConsumer result,Component title,Component message) {
            super(result,title,message);
        }
        @Override public void render(GuiGraphics g,int mx,int my,float pt) {
            super.render(g,mx,my,pt);
            for(var child:children())if(child instanceof net.minecraft.client.gui.components.Button button && button.visible){
                String key=button.getMessage().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents tr?tr.getKey():"";
                boolean yes="gui.yes".equals(key)||"gui.done".equals(key);
                boolean over=button.active&&button.isHoveredOrFocused();
                JournalArt.button(g,button.getX(),button.getY(),button.getWidth(),button.getHeight(),over,button.active,yes?"main":"plain");
                com.bmf.bmfstown.client.ui.UiButton.caption(g,font,button,!button.active?0xff6e6351:over?0xffffffff:0xfffff5d9);
            }
        }
    }
    private static final class DraftConfirmation extends Confirmation {
        private final ArmoryScreen armory;

        DraftConfirmation(ArmoryScreen armory, it.unimi.dsi.fastutil.booleans.BooleanConsumer result) {
            this(armory, Component.translatable("gui.bmfstown.guards.confirm_hint"), result);
        }

        DraftConfirmation(ArmoryScreen armory, Component message, it.unimi.dsi.fastutil.booleans.BooleanConsumer result) {
            super(result, Component.translatable("gui.bmfstown.guards.confirm"), message);
            this.armory = armory;
        }
    }

    void receiveSnapshot(CompoundTag data) {
        String reply = data.getString("Reply");
        String error = data.getString("Error");
        boolean errorText = data.getBoolean("Rejected") || !error.isEmpty();
        boolean hasSnapshot = data.contains("Residents", Tag.TAG_LIST)
                && data.contains("Options", Tag.TAG_LIST);
        if (!pendingSave.isEmpty() && reply.equals(pendingSave)) {
            String action = pendingSave;
            pendingSave = "";
            if (errorText) {
                feedbackError = true;
                feedback = "error." + (error.isEmpty() ? "rejected" : error);
                if (hasSnapshot) {
                    applySnapshot(data, true);
                }
            } else {
                // A batch writes only checked residents, not every open draft.
                selected.forEach(editedSlots::remove);
                dirty=!editedSlots.isEmpty();
                feedbackError = false;
                feedback = action.equals("clear") ? "cleared" : "saved";
                if (hasSnapshot) {
                    applySnapshot(data, true);
                }
            }
            return;
        }
        if (pendingRepair != null && reply.equals("repair")) {
            pendingRepair = null;
            if (hasSnapshot) {
                applySnapshot(data, dirty);
            }
            if (errorText) {
                feedbackError = true;
                feedback = "error." + (error.isEmpty() ? "rejected" : error);
            }
            return;
        }
        if (errorText) {
            feedbackError = true;
            feedback = "error." + (error.isEmpty() ? "rejected" : error);
        }
        if (hasSnapshot) {
            applySnapshot(data, dirty);
        }
    }

    private void applySnapshot(CompoundTag data, boolean preserveDrafts) {
        this.snapshot = data;
        this.options.clear();
        for (Tag raw : data.getList("Options", Tag.TAG_COMPOUND)) {
            CompoundTag slotTag = (CompoundTag) raw;
            String slot = slotTag.getString("Slot");
            List<Option> list = new ArrayList<>();
            for (Tag itemRaw : slotTag.getList("Items", Tag.TAG_COMPOUND)) {
                CompoundTag itemTag = (CompoundTag) itemRaw;
                String id = itemTag.getString("Id");
                if (!id.isEmpty()) {
                    list.add(new Option(id, itemTag.getInt("Count")));
                }
            }
            this.options.put(slot, list);
        }
        Map<UUID, Map<String, String>> server = new LinkedHashMap<>();
        for (Tag raw : data.getList("Residents", Tag.TAG_COMPOUND)) {
            CompoundTag row = (CompoundTag) raw;
            if (!row.hasUUID("Id")) {
                continue;
            }
            UUID id = row.getUUID("Id");
            Map<String, String> targets = new LinkedHashMap<>();
            CompoundTag saved = row.getCompound("Targets");
            for (String key : SLOT_KEYS) {
                targets.put(key, saved.getString(key));
            }
            server.put(id, targets);
        }
        if(!preserveDrafts)editedSlots.clear();
        editedSlots.keySet().retainAll(server.keySet());
        for(var e:server.entrySet()){
            UUID id=e.getKey();var current=e.getValue();
            var local=drafts.get(id);var edited=editedSlots.get(id);
            if(local!=null&&edited!=null){
                edited.removeIf(key->local.getOrDefault(key,"").equals(current.getOrDefault(key,"")));
                for(String key:edited)current.put(key,local.getOrDefault(key,""));
                if(edited.isEmpty())editedSlots.remove(id);
            }
        }
        drafts.clear();drafts.putAll(server);
        dirty=!editedSlots.isEmpty();
        selected.removeIf(id -> !server.containsKey(id));
        listStart = Mth.clamp(listStart, 0, Math.max(0, server.size() - visibleRows()));
    }

    private List<CompoundTag> residents() {
        List<CompoundTag> rows = new ArrayList<>();
        for (Tag raw : snapshot.getList("Residents", Tag.TAG_COMPOUND)) {
            rows.add((CompoundTag) raw);
        }
        return rows;
    }

    private BatchValue batchValue(String slotKey) {
        if (selected.isEmpty()) {
            return new BatchValue("", false, true);
        }
        String common = null;
        for (UUID id : selected) {
            String value = drafts.getOrDefault(id, Map.of()).getOrDefault(slotKey, "");
            if (common == null) {
                common = value;
            } else if (!common.equals(value)) {
                return new BatchValue("", true, false);
            }
        }
        return new BatchValue(common == null ? "" : common, false, false);
    }

    static ItemStack itemStack(String id) {
        if (id == null || id.isEmpty()) {
            return ItemStack.EMPTY;
        }
        ResourceLocation location = ResourceLocation.tryParse(id);
        if (location == null) {
            return ItemStack.EMPTY;
        }
        return BuiltInRegistries.ITEM.getOptional(location).map(ItemStack::new).orElse(ItemStack.EMPTY);
    }

    private static String itemName(String id) {
        ItemStack stack = itemStack(id);
        return stack.isEmpty() ? id : stack.getHoverName().getString();
    }

    private String repairStatus(CompoundTag row) {
        String json = row.getString("RepairStatusJson");
        if (!json.isEmpty() && minecraft != null && minecraft.level != null) {
            try {
                Component parsed = Component.Serializer.fromJson(json, minecraft.level.registryAccess());
                if (parsed != null) {
                    return parsed.getString();
                }
            } catch (RuntimeException ignored) {
                // Fall through to the plain server rendering.
            }
        }
        return row.getString("RepairStatus");
    }

    private String professionName(String id) {
        ProfessionType type = ProfessionType.byName(id);
        return type == null ? id : I18n.get(type.displayName());
    }

    private static boolean loaded(CompoundTag row) {
        return !row.contains("Loaded") || row.getBoolean("Loaded");
    }

    private static String residentName(CompoundTag row) {
        String name = row.getString("Name");
        return name.isBlank() && row.hasUUID("Id") ? row.getUUID("Id").toString() : name;
    }

    private String summaryLine(CompoundTag row) {
        if (!loaded(row)) {
            return I18n.get("gui.bmfstown.armory.current_unknown");
        }
        StringBuilder line = new StringBuilder();
        ListTag missing = row.getList("Missing", Tag.TAG_STRING);
        if (!missing.isEmpty()) {
            List<String> names = new ArrayList<>();
            for (Tag entry : missing) {
                names.add(itemName(entry.getAsString()));
            }
            line.append(I18n.get("gui.bmfstown.armory.missing", String.join(", ", names)));
        }
        Set<String> carried = new LinkedHashSet<>();
        boolean unknownStock = false;
        for (Tag raw : row.getList("Slots", Tag.TAG_COMPOUND)) {
            CompoundTag slotTag = (CompoundTag) raw;
            String state = slotTag.getString("State");
            if ("carried".equals(state)) {
                String target = slotTag.getString("Target");
                if (!target.isEmpty()) {
                    carried.add(itemName(target));
                }
            } else if ("unknown_stock".equals(state)) {
                unknownStock = true;
            }
        }
        if (!carried.isEmpty()) {
            if (!line.isEmpty()) {
                line.append(" · ");
            }
            line.append(I18n.get("gui.bmfstown.armory.carried", String.join(", ", carried)));
        }
        if (unknownStock) {
            if (!line.isEmpty()) {
                line.append(" · ");
            }
            line.append(I18n.get("gui.bmfstown.armory.slot_state.unknown_stock"));
        }
        if (row.getBoolean("Repair")) {
            if (!line.isEmpty()) {
                line.append(" · ");
            }
            line.append(I18n.get("gui.bmfstown.armory.repair_line", repairStatus(row)));
        }
        return line.toString();
    }

    private int panelWidth() { return Math.min(410, width - 42); }
    private int panelHeight() { return Math.min(238, height - 32); }
    private int left() { return (width - panelWidth()) / 2; }
    private int top() { return (height - panelHeight()) / 2; }
    private int contentY() { return top() + 30; }
    private int footerY() { return top() + panelHeight() - 24; }
    private int leftX() { return left() + 8; }
    private int leftW() { return panelWidth() / 2 - 12; }
    private int rightX() { return left() + panelWidth() / 2 + 2; }
    private int rightW() { return panelWidth() - panelWidth() / 2 - 10; }
    private int listY() { return contentY() + 18; }
    private int visibleRows() {
        int available = footerY() - 4 - listY();
        return Math.max(1, available / ROW_H);
    }

    private int repairButtonX() {
        int lw = leftW();
        int repairW = Math.min(66, lw / 3);
        return leftX() + lw - repairW - 8;
    }

    private int repairButtonW() {
        return Math.min(66, leftW() / 3);
    }

    private static boolean inRect(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private int maxSlotLabelWidth() {
        int max = 0;
        for (String key : SLOT_KEYS) {
            max = Math.max(max, font.width(I18n.get("gui.bmfstown.armory.slot." + key)));
        }
        return max;
    }

    private int slotAt(double mouseX, double mouseY) {
        for (int i = 0; i < SLOT_KEYS.length; i++) {
            int y = slotY(i);
            if (inRect(mouseX, mouseY, slotX(i), y, slotW(i), slotHeight() - 2)) {
                return i;
            }
        }
        return -1;
    }

    private int clearConfigHeight() { return 16; }

    @Override
    public void tick() {
        super.tick();
        if (pendingSave.isEmpty() && pendingRepair == null && ++ticks % 80 == 0) {
            send("read", new CompoundTag());
        }
    }

    void send(String action, CompoundTag data) {
        ModNetworking.sendToServer(new ArmoryNetwork.Request(this.entity, action, data));
    }

    private void selectWarriors() {
        selected.clear();
        for (CompoundTag row : residents()) {
            if (row.getBoolean("Warrior") && row.hasUUID("Id")) {
                selected.add(row.getUUID("Id"));
            }
        }
        feedback = "";
        feedbackError = false;
    }

    // A service session can be backed by this screen without ever displaying it.
    private boolean ownsActivePage(Minecraft game, Screen page) {
        return game.screen == page && (page == this || page instanceof GuardDesk desk && desk.host == this);
    }

    void pick(Screen parent,String slot,String initial,java.util.function.Consumer<String> accept){
        Minecraft game = Minecraft.getInstance();
        if (!ownsActivePage(game, parent) || game.player == null || game.level == null) return;
        game.setScreen(new ArmoryPicker(parent, slot, countsFor(slot), stockComplete(), initial, accept));
    }

    private Map<String, Integer> countsFor(String slot) {
        var counts = new LinkedHashMap<String, Integer>();
        for (Option option : options.getOrDefault(slot, List.of())) counts.put(option.id(), option.count());
        return counts;
    }

    private boolean stockComplete(){
        return !snapshot.contains("StockComplete") || snapshot.getBoolean("StockComplete");
    }

    private void toggleRepair(CompoundTag row) {
        if (pendingRepair != null || !row.hasUUID("Id")) {
            return;
        }
        UUID id = row.getUUID("Id");
        pendingRepair = id;
        CompoundTag data = new CompoundTag();
        data.putUUID("Resident", id);
        data.putBoolean("Enabled", !row.getBoolean("Repair"));
        send("repair", data);
    }

    private void saveSelected() {
        if (selected.isEmpty() || !pendingSave.isEmpty()) {
            return;
        }
        CompoundTag data = new CompoundTag();
        ListTag list = new ListTag();
        for (UUID id : selected) {
            CompoundTag row = new CompoundTag();
            row.putUUID("Id", id);
            CompoundTag targets = new CompoundTag();
            Map<String, String> draft = drafts.getOrDefault(id, Map.of());
            for (String key : SLOT_KEYS) {
                String value = draft.getOrDefault(key, "");
                if (value != null && !value.isEmpty()) {
                    targets.putString(key, value);
                }
            }
            row.put("Targets", targets);
            list.add(row);
        }
        data.put("Residents", list);
        pendingSave = "save";
        feedback = "saving";
        feedbackError = false;
        send("save", data);
    }

    private void clearSelected() {
        if (selected.isEmpty() || !pendingSave.isEmpty()) {
            return;
        }
        CompoundTag data = new CompoundTag();
        ListTag list = new ListTag();
        for (UUID id : selected) {
            CompoundTag row = new CompoundTag();
            row.putUUID("Id", id);
            list.add(row);
        }
        data.put("Residents", list);
        pendingSave = "clear";
        feedback = "saving";
        feedbackError = false;
        send("clear", data);
    }

    private String feedbackText(String key) {
        return I18n.get("gui.bmfstown.armory." + key);
    }

    private void drawFitted(GuiGraphics gfx, String text, int x, int y, int width, int color) {
        if (text == null || text.isEmpty() || width <= 0) {
            return;
        }
        String fitted = font.plainSubstrByWidth(text, width);
        gfx.drawString(font, fitted, x, y, color, false);
    }

    private void drawCentered(GuiGraphics gfx, String text, int x, int width, int y, int color) {
        if (text == null || text.isEmpty() || width <= 0) {
            return;
        }
        String fitted = font.plainSubstrByWidth(text, Math.max(2, width - 4));
        gfx.drawString(font, fitted, x + (width - font.width(fitted)) / 2, y, color, false);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int rows = residents().size();
        int max = Math.max(0, rows - visibleRows());
        if (scrollY != 0 && inRect(mouseX, mouseY, leftX(), listY(), leftW(), footerY() - listY())) {
            listStart = Mth.clamp(listStart - (int) Math.signum(scrollY), 0, max);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (UiNavigation.inventoryMouse(minecraft, button)) {
            onClose();
            return true;
        }
        if (button == 0) {
            if (!pendingSave.isEmpty() || pendingRepair!=null) return true;
            int lx = leftX();
            int lw = leftW();
            int rw = rightW();
            int rx = rightX();
            int ly = listY();
            int fy = footerY();
            int half = (lw - 2) / 2;
            boolean teams = inRect(mouseX, mouseY, lx, top()+4, 64, 16);
            if (teams || inRect(mouseX, mouseY, lx+58, fy, lw-58, 16)) {
                if (!pendingSave.isEmpty() || pendingRepair != null) return true;
                UiSounds.click();
                if (dirty) {
                    minecraft.setScreen(new DraftConfirmation(this, yes -> {
                        minecraft.setScreen(this);
                        if (yes) {
                            dirty = false;
                            applySnapshot(snapshot, false);
                            minecraft.setScreen(teams ? GuardDesk.equipment(this) : new GuardDesk(this, false));
                        }
                    }));
                } else minecraft.setScreen(teams ? GuardDesk.equipment(this) : new GuardDesk(this, false));
                return true;
            }
            if (inRect(mouseX, mouseY, left() + 8, fy, 55, 16)) {
                UiSounds.click();
                onClose();
                return true;
            }
            if (inRect(mouseX, mouseY, lx, contentY(), half, 14)) {
                UiSounds.click();
                selectWarriors();
                return true;
            }
            if (inRect(mouseX, mouseY, lx + half + 2, contentY(), lw - half - 2, 14)) {
                UiSounds.click();
                selected.clear();
                feedback = "";
                feedbackError = false;
                return true;
            }
            List<CompoundTag> rows = residents();
            UiScroll bar=peopleScroll(rows.size());
            if(mouseX>=lx+lw-6&&mouseX<lx+lw&&bar.contains(mouseY)){
                peopleGrab=bar.grab(mouseY);listStart=bar.drag(mouseY,peopleGrab);return true;
            }
            int visible = visibleRows();
            listStart = Mth.clamp(listStart, 0, Math.max(0, rows.size() - visible));
            int repairX = repairButtonX();
            int repairW = repairButtonW();
            for (int v = 0; v < visible; v++) {
                int index = listStart + v;
                if (index >= rows.size()) {
                    break;
                }
                int y = ly + v * ROW_H;
                if (inRect(mouseX, mouseY, lx, y, lw, ROW_H - 2)) {
                    CompoundTag row = rows.get(index);
                    if (!row.hasUUID("Id")) {
                        return true;
                    }
                    UiSounds.click();
                    if (inRect(mouseX, mouseY, repairX, y + 2, repairW, 12)) {
                        toggleRepair(row);
                    } else {
                        UUID id = row.getUUID("Id");
                        if (!selected.remove(id)) {
                            selected.add(id);
                        }
                        feedback = "";
                        feedbackError = false;
                    }
                    return true;
                }
            }
            int slot = slotAt(mouseX, mouseY);
            if (slot >= 0) {
                if(!selected.isEmpty() && pendingSave.isEmpty()){
                    UiSounds.click();
                    String key=SLOT_KEYS[slot];BatchValue original=batchValue(key);
                    pick(this,key,original.mixed()?null:original.common(),chosen->chooseSlot(key,chosen));
                }
                return true;
            }
            int clearW = Math.max(62, rw / 2 - 2);
            int saveW = rw - clearW - 4;
            int clearX = rx;
            int saveX = rx + rw - saveW;
            if (inRect(mouseX, mouseY, saveX, fy, saveW, 16)) {
                if (!selected.isEmpty()) UiSounds.click();
                saveSelected();
                return true;
            }
            if (inRect(mouseX, mouseY, clearX, fy, clearW, 16)) {
                if (!selected.isEmpty() && pendingSave.isEmpty() && pendingRepair == null) {
                    UiSounds.click();
                    var ids = Set.copyOf(selected);
                    minecraft.setScreen(new DraftConfirmation(this, Component.translatable("gui.bmfstown.armory.clear_scope", ids.size()), yes -> {
                        minecraft.setScreen(this);
                        if (yes && selected.equals(ids)) clearSelected();
                    }));
                }
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override public boolean mouseDragged(double mx,double my,int button,double dx,double dy){
        if(peopleGrab>=0&&button==0){listStart=peopleScroll(residents().size()).drag(my,peopleGrab);return true;}
        return super.mouseDragged(mx,my,button,dx,dy);
    }
    @Override public boolean mouseReleased(double mx,double my,int button){
        peopleGrab=-1;return super.mouseReleased(mx,my,button);
    }
    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (UiNavigation.inventoryKey(minecraft, key, scanCode)) {
            onClose();
            return true;
        }
        return super.keyPressed(key, scanCode, modifiers);
    }

    private void artAction(GuiGraphics g, int x,int y,int w,int h,String label,int mx,int my,boolean enabled,String kind) {
        boolean hover=inRect(mx,my,x,y,w,h);
        JournalArt.button(g,x,y,w,h,hover,enabled,kind);
        drawCentered(g,label,x,w,y+(h-font.lineHeight)/2+1,!enabled?0xff6e6351:hover?0xffffffff:0xfffff5d9);
    }

    @Override
    public void renderBackground(GuiGraphics gfx, int mx, int my, float tick) {
        super.renderBackground(gfx, mx, my, tick);
        RegisterArt.frame(gfx, "helm", width, height);
        PAPER.rule(gfx, left() + 10, top() + 20, panelWidth() - 20);
    }

    @Override
    public void render(GuiGraphics gfx, int mouseX, int mouseY, float partialTick) {
        super.render(gfx, mouseX, mouseY, partialTick);
        int lx = leftX();
        int lw = leftW();
        int rx = rightX();
        int rw = rightW();
        int ly = listY();
        int fy = footerY();
        int contentY = contentY();
        String header = I18n.get("gui.bmfstown.armory.header", snapshot.getString("Town"));
        artAction(gfx,lx,top()+4,64,16,I18n.get("gui.bmfstown.guards.team_gear"),mouseX,mouseY,pendingSave.isEmpty()&&pendingRepair==null,"plain");
        drawCentered(gfx, font.plainSubstrByWidth(header,panelWidth()-150), left(), panelWidth(), top() + 7, PAPER.title());

        int half = (lw - 2) / 2;
        // These two controls replace/reset the selection only, not equipment or server policy.
        artAction(gfx,lx,contentY,half,14,I18n.get("gui.bmfstown.armory.select_warriors"),mouseX,mouseY,true,"plain");
        artAction(gfx,lx+half+2,contentY,lw-half-2,14,I18n.get("gui.bmfstown.armory.clear_selection"),mouseX,mouseY,!selected.isEmpty(),"plain");

        List<CompoundTag> rows = residents();
        int visible = visibleRows();
        listStart = Mth.clamp(listStart, 0, Math.max(0, rows.size() - visible));
        if (rows.isEmpty()) {
            drawCentered(gfx, I18n.get("gui.bmfstown.armory.no_residents"), lx, lw, ly + 16, MUTED);
        }
        CompoundTag hoverRow = null;
        Component repairDetail=null;
        int repairX = repairButtonX();
        int repairW = repairButtonW();
        for (int v = 0; v < visible; v++) {
            int index = listStart + v;
            if (index >= rows.size()) {
                break;
            }
            CompoundTag row = rows.get(index);
            if (!row.hasUUID("Id")) {
                continue;
            }
            UUID id = row.getUUID("Id");
            int y = ly + v * ROW_H;
            boolean hover = inRect(mouseX, mouseY, lx, y, lw, ROW_H - 2);
            boolean sel = selected.contains(id);
            PAPER.row(gfx, lx, y, lw, ROW_H - 2, hover, sel);
            com.bmf.bmfstown.client.ui.UiTheme.checkBox(gfx, lx + 4, y + 4, sel);
            ResidentPortrait.drawFace(gfx, row.getString("Skin"), lx + 18, y + 3, 16);
            int textX = lx + 38;
            int detailX=lx+6,detailW=lw-14;
            int availableTextW=Math.max(0,lx+lw-8-textX);
            gfx.drawString(font, font.plainSubstrByWidth(residentName(row),
                            Math.max(8, repairX - textX - 2)),
                    textX, y + 2, sel ? HEADING : TEXT, false);
            boolean repairOn = row.getBoolean("Repair");
            boolean repairHover = inRect(mouseX, mouseY, repairX, y + 2, repairW, 12);
            // A checked state remains visually distinct from commands.
            PAPER.row(gfx,repairX,y+2,repairW,12,repairHover&&pendingRepair==null,repairOn);
            drawCentered(gfx,I18n.get(repairOn?"gui.bmfstown.armory.repair_short_on"
                    :"gui.bmfstown.armory.repair_short_off"),repairX,repairW,y+4,repairOn?GREEN:TEXT);
            int configured = row.getInt("Configured");
            int matched = row.getInt("Matched");
            boolean live = loaded(row);
            String progress = !live ? I18n.get("gui.bmfstown.guards.unloaded")
                    : configured > 0 ? I18n.get("gui.bmfstown.armory.progress", matched, configured)
                    : I18n.get("gui.bmfstown.armory.not_configured");
            gfx.drawString(font, font.plainSubstrByWidth(progress,availableTextW), textX, y + 14,
                    !live ? MUTED : configured > 0 && matched >= configured ? GREEN : TEXT, false);
            String line3 = summaryLine(row);
            if (!line3.isEmpty()) {
                boolean missing = !row.getList("Missing", Tag.TAG_STRING).isEmpty();
                gfx.drawString(font,font.plainSubstrByWidth(line3,detailW),detailX,y+25,
                        missing?AMBER:MUTED,false);
            }
            String dutyLine="";
            if(live&&row.getBoolean("Warrior")&&!row.getString("DutyState").isBlank()){
                String shift=I18n.get("gui.bmfstown.guards."+(row.getBoolean("Night")?"night":"day"));
                String phase=I18n.get("gui.bmfstown.guards."+row.getString("DutyState"));
                dutyLine=shift+" · "+phase+" · "+namedRef(row,"Squad","Squads","independent");
                // Portrait ends above these two lines. Use the real row width, reserving the scrollbar.
                drawFitted(gfx,dutyLine,detailX,y+33,detailW,MUTED);
            }
            // The row itself remains a clear selection target. The face reveals the full
            // current/target/equipment state, and the repair status control reveals its own detail.
            if(hover&&inRect(mouseX,mouseY,lx+18,y+3,16,16)) hoverRow=row;
            else if(hover&&repairHover){
                String status=repairStatus(row);
                if(!status.isBlank()) repairDetail=Component.literal(status);
            }else if(hover&&inRect(mouseX,mouseY,textX,y+2,Math.max(0,repairX-textX-2),10)
                    &&font.width(residentName(row))>repairX-textX-2) repairDetail=Component.literal(residentName(row));
            else if(hover&&inRect(mouseX,mouseY,detailX,y+25,detailW,8)&&font.width(line3)>detailW)
                repairDetail=Component.literal(line3);
            else if(hover&&inRect(mouseX,mouseY,detailX,y+33,detailW,9)&&font.width(dutyLine)>detailW)
                repairDetail=Component.literal(dutyLine);
        }
        if (rows.size() > visible) {
            JournalArt.scroll(gfx,lx+lw-6,peopleScroll(rows.size()));
        }

        drawCentered(gfx, I18n.get("gui.bmfstown.armory.selected", selected.size()), rx, rw,
                contentY + 3, TEXT);
        int labelW = maxSlotLabelWidth();
        int hoverSlot = slotAt(mouseX, mouseY);
        for (int s = 0; s < SLOT_KEYS.length; s++) {
            String key = SLOT_KEYS[s];
            int y=slotY(s), sx=slotX(s), sw=slotW(s);
            boolean compact=slotCols()==1;
            boolean rowHover=inRect(mouseX,mouseY,sx,y,sw,slotHeight()-2);
            PAPER.row(gfx,sx,y,sw,slotHeight()-2,rowHover&&!selected.isEmpty(),false);
            String slotLabel=I18n.get("gui.bmfstown.armory.slot."+key);
            int iconX=compact?sx+6+labelW:sx+3,iconY=compact?y+1:y+12;
            drawFitted(gfx,slotLabel,sx+3,compact?y+5:y+2,sw-6,TEXT);
            PAPER.well(gfx,iconX,iconY,18,18);
            BatchValue value = batchValue(key);
            String display;
            int color = TEXT;
            if (selected.isEmpty()) {
                display = I18n.get("gui.bmfstown.armory.select_hint");
                color = MUTED;
            } else if (value.mixed()) {
                display = I18n.get("gui.bmfstown.armory.mixed");
                color = MUTED;
            } else if (value.common().isEmpty()) {
                display = I18n.get("gui.bmfstown.armory.unset");
                color = MUTED;
            } else {
                ItemStack icon = itemStack(value.common());
                display = icon.isEmpty() ? value.common() : icon.getHoverName().getString();
                if (!icon.isEmpty()) {
                    gfx.renderItem(icon,iconX+1,iconY+1);
                }
            }
            int nameX=iconX+20;
            drawFitted(gfx,display,nameX,iconY+5,Math.max(0,sx+sw-nameX-2),color);
        }

        if (!feedback.isEmpty()) {
            drawCentered(gfx, feedbackText(feedback), rx, rw, fy - 16, feedbackError ? AMBER : GREEN);
        }

        int clearW = Math.max(62, rw / 2 - 2);
        int saveW = rw - clearW - 4;
        int clearX = rx;
        int saveX = rx + rw - saveW;
        artAction(gfx,lx+58,fy,lw-58,16,I18n.get("gui.bmfstown.guards.profiles"),mouseX,mouseY,true,"plain");
        artAction(gfx,left()+8,fy,55,16,I18n.get("gui.bmfstown.armory.back"),mouseX,mouseY,true,"plain");
        boolean canClear = !selected.isEmpty() && pendingSave.isEmpty() && pendingRepair==null;
        artAction(gfx,clearX,fy,clearW,16,I18n.get("gui.bmfstown.armory.clear_config"),mouseX,mouseY,canClear,"danger");
        boolean canSave=!selected.isEmpty()&&pendingSave.isEmpty()&&pendingRepair==null;
        artAction(gfx,saveX,fy,saveW,16,I18n.get(pendingSave.equals("save")?"gui.bmfstown.armory.saving":"gui.bmfstown.armory.save"),mouseX,mouseY,canSave,"main");

        if (hoverRow != null) {
            renderResidentTooltip(gfx, hoverRow, mouseX, mouseY);
        } else if(repairDetail!=null){
            gfx.renderTooltip(font,repairDetail,mouseX,mouseY);
        } else if (hoverSlot >= 0 && !selected.isEmpty()) {
            BatchValue value = batchValue(SLOT_KEYS[hoverSlot]);
            if (!value.mixed() && !value.common().isEmpty()) {
                ItemStack stack = itemStack(value.common());
                if (!stack.isEmpty()) {
                    gfx.renderTooltip(font, stack, mouseX, mouseY);
                }
            }
        }
    }

    private String namedRef(CompoundTag r,String key,String table,String fallback){
        if(r.hasUUID(key))for(Tag t:snapshot.getList(table,Tag.TAG_COMPOUND)){
            CompoundTag entry=(CompoundTag)t;if(entry.hasUUID("Id")&&entry.getUUID("Id").equals(r.getUUID(key)))return entry.getString("Name");
        }
        return I18n.get("gui.bmfstown.guards."+fallback);
    }

    private void renderResidentTooltip(GuiGraphics gfx, CompoundTag row, int mouseX, int mouseY) {
        List<Component> lines = new ArrayList<>();
        String professionId = row.getString("Profession");
        String profession = professionId.isBlank() ? "" : professionName(professionId);
        lines.add(Component.literal(residentName(row) + (profession.isBlank() ? "" : " · " + profession)));
        if (!loaded(row)) {
            lines.add(Component.translatable("gui.bmfstown.guards.unloaded"));
            lines.add(Component.translatable("gui.bmfstown.armory.current_unknown"));
            CompoundTag targets = row.getCompound("Targets");
            for (String slot : SLOT_KEYS) {
                String target = targets.getString(slot);
                if (!target.isEmpty()) {
                    lines.add(Component.literal(I18n.get("gui.bmfstown.armory.slot." + slot) + ": " + itemName(target)));
                }
            }
            lines.add(Component.translatable(row.getBoolean("Repair") ? "gui.bmfstown.armory.repair_short_on"
                    : "gui.bmfstown.armory.repair_short_off"));
            gfx.renderComponentTooltip(font, lines, mouseX, mouseY);
            return;
        }
        if(row.getBoolean("Warrior")){
            String unit=namedRef(row,"Squad","Squads","independent"), plan=namedRef(row,"Profile","Profiles","unassigned");
            String key=row.getString("Mode"), phase=row.getString("DutyState");
            String duty=phase.equals("follow")?"follow":phase;
            String day=I18n.get("gui.bmfstown.guards."+(row.getBoolean("Night")?"night":"day"));
            lines.add(Component.literal(unit+" · "+day));
            if(!key.isEmpty())lines.add(Component.literal(I18n.get("gui.bmfstown.guards."+key)+(duty.isEmpty()?"":" · "+I18n.get("gui.bmfstown.guards."+duty))));
            lines.add(Component.literal(I18n.get("gui.bmfstown.guards.profiles")+": "+plan));
        }
        int configured = row.getInt("Configured");
        int matched = row.getInt("Matched");
        lines.add(Component.literal(configured > 0
                ? I18n.get("gui.bmfstown.armory.progress", matched, configured)
                : I18n.get("gui.bmfstown.armory.not_configured")));
        for (Tag raw : row.getList("Slots", Tag.TAG_COMPOUND)) {
            CompoundTag slotTag = (CompoundTag) raw;
            String target = slotTag.getString("Target");
            if (target.isEmpty() && slotTag.getString("Current").isEmpty()) continue;
            String key = "gui.bmfstown.armory.slot." + slotTag.getString("Slot");
            String stateId = slotTag.getString("State");
            String state = I18n.get("gui.bmfstown.armory.slot_state." + stateId);
            String current = slotTag.getString("Current");
            if ("carried".equals(stateId)) {
                lines.add(Component.literal(I18n.get(key) + ": " + (target.isEmpty() ? "—" : itemName(target)) + " · " + state));
            } else {
                lines.add(Component.literal(I18n.get(key) + ": " + (current.isEmpty()?"—":itemName(current)) + " → " + (target.isEmpty()?"—":itemName(target)) + " · " + state));
            }
        }
        String repair = repairStatus(row);
        if (!repair.isEmpty()) {
            lines.add(Component.literal(I18n.get("gui.bmfstown.armory.repair_line", repair)));
        }
        gfx.renderComponentTooltip(font, lines, mouseX, mouseY);
    }

    @Override
    public void onClose() {
        if (!pendingSave.isEmpty() || pendingRepair != null) return;
        if (dirty && !discardConfirmed) {
            minecraft.setScreen(new DraftConfirmation(this, yes -> {
                minecraft.setScreen(this);
                if (yes) { discardConfirmed = true; onClose(); }
            }));
            return;
        }
        if(discardConfirmed){
            dirty=false;discardConfirmed=false;applySnapshot(snapshot,false);
        }
        if(equipmentParent!=null){minecraft.setScreen(equipmentParent);return;}
        closeService(this);
    }

    @Override public void exitAll() {
        if (!pendingSave.isEmpty() || pendingRepair != null) return;
        if (dirty && !discardConfirmed) {
            minecraft.setScreen(new DraftConfirmation(this, yes -> {
                minecraft.setScreen(this);
                if (yes) { discardConfirmed = true; exitAll(); }
            }));
            return;
        }
        ResidentReturn.abandon(this);
        minecraft.setScreen(null);
    }

    @Override
    public ResidentReturn residentReturn() {
        return returnPoint;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
