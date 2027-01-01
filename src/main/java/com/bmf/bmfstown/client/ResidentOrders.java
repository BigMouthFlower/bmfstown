package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiSounds;
import com.bmf.bmfstown.client.ui.UiScroll;
import com.bmf.bmfstown.client.ui.JournalArt;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.menu.ResidentMenu;
import com.bmf.bmfstown.network.ModNetworking;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.util.Mth;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import static com.bmf.bmfstown.client.ui.UiTheme.CHARCOAL;
import static com.bmf.bmfstown.client.ui.UiTheme.INVENTORY;

/** Personal-production dialog state. The producer owns the successful change on the server. */
final class ResidentOrders {
    private final ResidentScreen host;
    private final ResidentMenu menu;
    private final Font font = Minecraft.getInstance().font;
    private static final int imageWidth = ResidentMenu.GUI_WIDTH;
    private final FireworkOrderEditor fireworks = new FireworkOrderEditor();

    ResidentOrders(ResidentScreen host) {
        this.host = host;
        this.menu = host.getMenu();
    }

    boolean fireworkOverlay() { return fireworks.open(); }
    boolean open() { return orderPickerOpen || alchPickerOpen || fireworks.open(); }

    void dismiss() {
        orderPickerOpen = alchPickerOpen = false;
        release();
        fireworks.dismiss();
    }

    boolean back() {
        if (!open()) return false;
        if (fireworks.open()) fireworks.back();
        else dismiss();
        return true;
    }

    void begin(ProfessionType job, Resident resident) {
        dismiss();
        if (resident.getArchive().takesTownOrders()) return;
        switch (job) {
            case WORKER -> orderPickerOpen = true;
            case ALCHEMIST -> {
                alchModPotion = alchModContainer = "none";
                alchScroll = 0;
                alchPickerOpen = true;
                ModNetworking.sendToServer(new ModNetworking.AlchemyCatalogRequestPayload());
            }
            case FIREWORKSMAN -> fireworks.begin(ClientMoodState.workerOrderOf(resident.getUUID()));
            default -> { }
        }
    }

    void validate(ProfessionType job) {
        if (job == null || menu.getResident() == null || menu.getResident().getArchive().takesTownOrders()
                || (fireworks.open() && job != ProfessionType.FIREWORKSMAN)
                || (orderPickerOpen && job != ProfessionType.WORKER)
                || (alchPickerOpen && job != ProfessionType.ALCHEMIST)) dismiss();
    }

    private void placeEditor() {
        fireworks.place(host.leftPos(), host.topPos(), host.width, host.height, host.panelScale());
    }

    private boolean orderPickerOpen;
    /** 炼金药水选择弹层（v0.12 炼金）：文字行列表 + 延时/强化互斥芯片。 */
    private boolean alchPickerOpen;
    /** 弹层内当前选中的修饰档（none/long/strong；点药水行时一并下单）。 */
    /** 药水修饰档（组 A）：none|long|strong——与组 B 自由组合。 */
    private String alchModPotion = "none";
    /** 容器修饰档（组 B）：none|splash|lingering——与组 A 自由组合。 */
    private String alchModContainer = "none";
    /** 炼金弹层药水列表滚动行（固定显示 2 行 + 滚动条）。 */
    private int alchScroll, alchGrab=-1;
    private UiScroll alchBar(){int[] r=alchPickerRect();return UiScroll.of(r[1]+46,38,2,(alchemyEntries().size()+7)/8,alchScroll);}
    boolean drag(double my){
        if(fireworks.open())return fireworks.drag(my);
        if(alchPickerOpen&&alchGrab>=0){alchScroll=alchBar().drag(my-host.topPos(),alchGrab);return true;}
        return false;
    }
    void release(){alchGrab=-1;fireworks.release();}

    private int[] modalRect(int pw, int ph) {
        return new int[]{178,38,pw,ph};
    }

    /** Keep the paper, bookmarks and left page visible; only the working leaf is replaced. */
    private void renderModalBackdrop(GuiGraphics gfx) {
        gfx.fill(174,24,432,243,0xfff7f0dc);
    }

    private int[] alchPickerRect() {
        return modalRect(237,46+2*20+2);
    }

    private java.util.List<ClientAlchemyCatalog.Entry> alchemyEntries() {
        Resident resident = this.menu.getResident();
        return ClientAlchemyCatalog.entries(resident == null ? null : resident.getArchive().townId());
    }

    private static final int CHIP_START = 42;
    private static int chipWidth(int width) { return (width - CHIP_START - 6) / 2; }
    private void heading(GuiGraphics gfx, String key, int x, int y, int width) {
        String title = I18n.get(key);
        gfx.drawString(font, title, x, y, 0xff325f58, false);
        int rule = x + font.width(title) + 5;
        if (rule < x + width) gfx.fill(rule, y + 4, x + width, y + 5, 0xffc6b99e);
    }

    /** Display-only paper slots; never register a container Slot for a preview. */
    static void drawPaperSlot(GuiGraphics gfx, Font font, int x, int y, ItemStack stack, boolean hovered) {
        JournalArt.sprite(gfx, "slot", x, y, 18, 18);
        if (hovered) {
            gfx.fill(x + 1, y + 1, x + 17, y + 17, 0xffffefd0);
            gfx.renderOutline(x, y, 18, 18, 0xff3e655c);
        }
        if (!stack.isEmpty()) {
            gfx.renderItem(stack, x + 1, y + 1);
            gfx.renderItemDecorations(font, stack, x + 1, y + 1);
        }
    }

    private List<Item> unlocked(Resident resident) {
        List<Item> products = new ArrayList<>();
        for (var entry : com.bmf.bmfstown.entity.profile.WorkshopCrafts.whitelist()) {
            if (com.bmf.bmfstown.entity.profile.WorkshopCrafts.lineAllowed(resident.getArchive(), entry.getKey()))
                products.add(entry.getKey());
        }
        return products;
    }

    ItemStack render(GuiGraphics gfx, int mouseX, int mouseY, Resident resident, ProfessionType current) {
        if (this.orderPickerOpen
                && current == ProfessionType.WORKER) {

            var unlocked = unlocked(resident);

            int cols = 10;
            int rows = (unlocked.size() + cols - 1) / cols;
            int pw = cols * 20 + 8;
            int ph = 16 + rows * 20 + 6;
            int[] or = this.modalRect(pw, ph);
            int px = or[0];
            int py = or[1];
            renderModalBackdrop(gfx);

            heading(gfx, "gui.bmfstown.resident.work.picker_title", px + 4, py + 3, 229);

            ItemStack hovered = ItemStack.EMPTY;
            for (int k = 0; k < unlocked.size(); k++) {
                int cellX = px + 4 + (k % cols) * 20;
                int cellY = py + 16 + (k / cols) * 20;
                boolean hov = mouseX >= host.leftPos() + cellX && mouseX < host.leftPos() + cellX + 18
                        && mouseY >= host.topPos() + cellY && mouseY < host.topPos() + cellY + 18;
                ItemStack stack = new ItemStack(unlocked.get(k));
                drawPaperSlot(gfx, font, cellX, cellY, stack, hov);
                if (hov) hovered = stack;
            }
            return hovered;
        } else if (fireworks.open()) {
            placeEditor();
            fireworks.renderFireworksPicker(gfx, mouseX, mouseY);
        } else if (this.alchPickerOpen
                && current == ProfessionType.ALCHEMIST) {
            // 炼金药水选择弹层（工人产物选择同款：真实物品图标格子网格）。
            // 修饰分两组：药水档（延时/强化，互斥可全不选）× 容器档（喷溅/滞留，
            // 互斥可全不选），组间自由组合（延时+喷溅 = 延时喷溅药）。
            var potions = alchemyEntries();
            int cols = 8;
            int visRows = 2; // 固定显示 2 行，超出滚动（用户 11-06 定稿加滚动条）
            int arows = (potions.size() + cols - 1) / cols;
            int maxScroll = Math.max(0, arows - visRows);
            this.alchScroll = Mth.clamp(this.alchScroll, 0, maxScroll);
            int[] ar = this.alchPickerRect();
            int pw = ar[2];
            int px = ar[0];
            int py = ar[1];
            renderModalBackdrop(gfx);

            heading(gfx, "gui.bmfstown.resident.work.alch_picker_title", px + 4, py + 3, pw - 8);
            // 修饰芯片：两行两组（药效行 / 容器行），行内互斥可全不选，组间自由组合。
            String[] chipMods = {"long", "strong", "splash", "lingering"};
            String[] chipLabels = {I18n.get("gui.bmfstown.resident.work.alch_chip_long"),
                    I18n.get("gui.bmfstown.resident.work.alch_chip_strong"),
                    I18n.get("gui.bmfstown.resident.work.alch_chip_splash"),
                    I18n.get("gui.bmfstown.resident.work.alch_chip_lingering")};
            String[] groupLabels = {I18n.get("gui.bmfstown.resident.work.alch_group_potion"),
                    I18n.get("gui.bmfstown.resident.work.alch_group_container")};
            int chipW = chipWidth(pw);
            for (int g = 0; g < 2; g++) {
                int rowY = py + 14 + g * 14;
                gfx.drawString(this.font, groupLabels[g], px + 4, rowY + 2, INVENTORY.ink(), false);
                for (int c = 0; c < 2; c++) {
                    int idx = g * 2 + c;
                    int chipX = px + CHIP_START + c * (chipW + 2);
                    String cur = g == 0 ? this.alchModPotion : this.alchModContainer;
                    boolean sel = cur.equals(chipMods[idx]);
                    boolean over = mouseX >= host.leftPos() + chipX && mouseX < host.leftPos() + chipX + chipW
                            && mouseY >= host.topPos() + rowY && mouseY < host.topPos() + rowY + 12;
                    com.bmf.bmfstown.client.ui.JournalArt.button(gfx,chipX,rowY,chipW,12,over,true,sel?"main":"plain");
                    String t = this.font.plainSubstrByWidth(chipLabels[idx], chipW - 4);
                    gfx.drawString(this.font, t,
                            chipX + (chipW - this.font.width(t)) / 2, rowY + 2,
                            0xfff9efd9, false);
                }
            }

            if (potions.isEmpty()) {
                gfx.drawString(this.font,
                        I18n.get("gui.bmfstown.resident.work.alch_sync_hint"),
                        px + 6, py + 49, CHARCOAL.muted(), false);
            }
            // 药水格子（真实瓶图标与原版物品提示，工人同款）。
            // 图标 = 按当前芯片实时算出的**最终产物**（延时+喷溅 → 喷溅型延时瓶）——
            // 格子本身就是预览，悬停 tooltip 同名（用户 11-06 定稿）
            ItemStack hovered = ItemStack.EMPTY;
            int start = this.alchScroll * cols;
            for (int k = start; k < Math.min(potions.size(), start + visRows * cols); k++) {
                var entry = potions.get(k);
                int cellX = px + 4 + (k % cols) * 20;
                int cellY = py + 46 + (k / cols - this.alchScroll) * 20;
                boolean hov = mouseX >= host.leftPos() + cellX && mouseX < host.leftPos() + cellX + 18
                        && mouseY >= host.topPos() + cellY && mouseY < host.topPos() + cellY + 18;
                String pp = this.alchModPotion;
                String cc = this.alchModContainer;
                if (pp.equals("long") && !entry.hasLong()) {
                    pp = "none";
                }
                if (pp.equals("strong") && !entry.hasStrong()) {
                    pp = "none";
                }
                if (cc.equals("splash") && !entry.hasSplash()) {
                    cc = "none";
                }
                if (cc.equals("lingering") && !entry.hasLingering()) {
                    cc = "none";
                }
                var icon = com.bmf.bmfstown.client.ClientAlchemyCatalog
                        .displayStack(entry.potionId(), pp, cc);
                drawPaperSlot(gfx, font, cellX, cellY, icon, hov);
                if (hov) hovered = icon;
            }
            // 滚动条（超出 2 行才画）
            if (maxScroll > 0) {
                JournalArt.scroll(gfx, px + pw - 5, alchBar());
            }
            return hovered;
        }
        return ItemStack.EMPTY;
    }

    void scroll(double mouseX, double mouseY, double scrollY) {
        if (fireworks.open()) {
            fireworks.scroll(scrollY);
        } else if (alchPickerOpen) {
            var potions = alchemyEntries();
            int arows = (potions.size() + 7) / 8;
            int maxScroll = Math.max(0, arows - 2);
            int[] ar = this.alchPickerRect();
            int px = ar[0];
            int py = ar[1];
            int pw = ar[2];
            if (maxScroll > 0 && mouseX >= host.leftPos() + px && mouseX < host.leftPos() + px + pw
                    && mouseY >= host.topPos() + py && mouseY < host.topPos() + py + ar[3]) {
                this.alchScroll = Mth.clamp(this.alchScroll - (int) Math.signum(scrollY),
                        0, maxScroll);

            }

        }
    }

    private static boolean insideCell(int x, int y) {
        // Each tile spans 18px; the 2px gap is not a purchase target.
        return x % 20 < 18 && y % 20 < 18;
    }

    boolean click(double mouseX, double mouseY, ProfessionType clickedProf) {
        validate(clickedProf);
        if (!open()) return true;
        if (fireworks.open()) {
            placeEditor();
            fireworks.click(mouseX, mouseY, key -> {
                Resident r = menu.getResident();
                if (r == null) return;
                ModNetworking.sendToServer(new ModNetworking.FireworksOrderPayload(r.getId(), key));
                ClientMoodState.setWorkerOrder(r.getUUID(), key);
            });
            return true;
        }
        if (this.orderPickerOpen
                && clickedProf == ProfessionType.WORKER) {
            Resident r = this.menu.getResident();
            if (r == null) {
                this.orderPickerOpen = false;
                return true;
            }
            int relX = (int) (mouseX - host.leftPos());
            int relY = (int) (mouseY - host.topPos());

            var unlocked = unlocked(r);

            int cols = 10;
            int rows = (unlocked.size() + cols - 1) / cols;
            int[] or = this.modalRect(cols * 20 + 8, 16 + rows * 20 + 6);
            int px = or[0];
            int py = or[1];
            boolean insidePopup = relX >= px && relX < px + or[2]
                    && relY >= py && relY < py + or[3];
            if (insidePopup
                    && relY >= py + 16 && relX >= px + 4 && relX < px + 4 + cols * 20) {
                if (!insideCell(relX - px - 4, relY - py - 16)) return true;
                int row = (relY - (py + 16)) / 20;
                int col = (relX - (px + 4)) / 20;
                int cellIndex = row * cols + col;
                if (row >= 0 && cellIndex >= 0 && cellIndex < unlocked.size()) {
                    Item product = unlocked.get(cellIndex);
                    String productId = com.bmf.bmfstown.entity.profile.WorkshopCrafts
                            .BuiltInItemKey.of(product);
                    UiSounds.click();
                    ModNetworking.sendToServer(new ModNetworking.WorkerOrderPayload(
                            r.getId(), productId));
                    com.bmf.bmfstown.client.ClientMoodState.setWorkerOrder(
                            r.getUUID(), productId);
                    this.orderPickerOpen = false;
                    return true;
                }
            }
            this.orderPickerOpen = false; // 点弹层外：收起
            return true;
        }

        // ---- 炼金弹层打开：芯片切换 + 格子点击下单 / 点外面收起 ----
        if (this.alchPickerOpen
                && clickedProf == ProfessionType.ALCHEMIST) {
            Resident r = this.menu.getResident();
            int relX = (int) (mouseX - host.leftPos());
            int relY = (int) (mouseY - host.topPos());
            int[] ar = this.alchPickerRect();
            int px = ar[0];
            int py = ar[1];
            int pw = ar[2];
            UiScroll bar=alchBar();
            if(alchemyEntries().size()>16 && relX>=px+pw-7 && relX<px+pw && bar.contains(relY)){alchGrab=bar.grab(relY);alchScroll=bar.drag(relY,alchGrab);return true;}
            int cols = 8;
            String[] chipMods = {"long", "strong", "splash", "lingering"};
            var potions = alchemyEntries();
            int arows = (potions.size() + cols - 1) / cols;
            int visRows = 2;
            boolean insidePopup = relX >= px && relX < px + pw
                    && relY >= py && relY < py + 46 + visRows * 20 + 2;
            if (insidePopup && r != null) {
                // 芯片带：两行两组（药效/容器），行内互斥可全不选
                int chipW = chipWidth(pw);
                if (relY >= py + 14 && relY < py + 40
                        && relX >= px + CHIP_START && relX < px + CHIP_START + 2 * chipW + 2) {
                    int g = relY >= py + 28 ? 1 : 0;
                    int rowY = py + 14 + g * 14;
                    if (relY >= rowY && relY < rowY + 12) {
                        int col = relX >= px + CHIP_START + chipW + 2 ? 1 : 0;
                        if (relX >= px + CHIP_START + col * (chipW + 2) + chipW) return true;
                        UiSounds.click();
                        int idx = g * 2 + col;
                        if (g == 0) {
                            this.alchModPotion = this.alchModPotion.equals(chipMods[idx])
                                    ? "none" : chipMods[idx];
                        } else {
                            this.alchModContainer = this.alchModContainer.equals(chipMods[idx])
                                    ? "none" : chipMods[idx];
                        }
                    }
                    return true;
                }
                // 药水格子（工人同款 20px 网格；滚动偏移）
                if (relY >= py + 46 && relY < py + 46 + visRows * 20
                        && relX >= px + 4 && relX < px + 4 + cols * 20) {
                    if (!insideCell(relX - px - 4, relY - py - 46)) return true;
                    int row = (relY - (py + 46)) / 20;
                    int col = (relX - (px + 4)) / 20;
                    int k = (this.alchScroll + row) * cols + col;
                    if (row >= 0 && k >= 0 && k < potions.size()) {
                        var entry = potions.get(k);
                        // 档位不存在 → 回落基础档（该药无延时/强化/喷溅/滞留变体时）
                        String potionPart = this.alchModPotion;
                        String contPart = this.alchModContainer;
                        if (potionPart.equals("long") && !entry.hasLong()) {
                            potionPart = "none";
                        }
                        if (potionPart.equals("strong") && !entry.hasStrong()) {
                            potionPart = "none";
                        }
                        if (contPart.equals("splash") && !entry.hasSplash()) {
                            contPart = "none";
                        }
                        if (contPart.equals("lingering") && !entry.hasLingering()) {
                            contPart = "none";
                        }
                        String mod;
                        if (potionPart.equals("none") && contPart.equals("none")) {
                            mod = "none";
                        } else if (contPart.equals("none")) {
                            mod = potionPart;
                        } else if (potionPart.equals("none")) {
                            mod = contPart;
                        } else {
                            mod = potionPart + "+" + contPart;
                        }
                        String key = "alch|" + entry.potionId() + "|" + mod;
                        UiSounds.click();
                        ModNetworking.sendToServer(new ModNetworking.AlchemistOrderPayload(
                                r.getId(), key));
                        // 乐观更新订单缓存（服务端为权威）——订单预览立刻可见
                        com.bmf.bmfstown.client.ClientMoodState.setWorkerOrder(
                                r.getUUID(), key);
                        this.alchPickerOpen = false;
                        return true;
                    }
                }
            }
            this.alchPickerOpen = false; // 点弹层外：收起
            return true;
        }

        return true;
    }
}
