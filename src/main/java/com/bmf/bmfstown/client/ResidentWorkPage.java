package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiSounds;
import com.bmf.bmfstown.client.ui.TownIcons;
import com.bmf.bmfstown.menu.ResidentJournalGeometry.Rect;
import static com.bmf.bmfstown.menu.ResidentJournalGeometry.PERSONAL_MODE;
import static com.bmf.bmfstown.menu.ResidentJournalGeometry.TOWN_MODE;
import com.bmf.bmfstown.client.ui.UiScroll;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.town.TownProduction;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.SkillTiers;
import com.bmf.bmfstown.menu.ResidentMenu;
import com.bmf.bmfstown.network.ModNetworking;
import java.util.ArrayList;
import java.util.List;
import com.bmf.bmfstown.client.ui.JournalArt;
import javax.annotation.Nullable;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import static com.bmf.bmfstown.client.ui.UiTheme.CHARCOAL;
import static com.bmf.bmfstown.client.ui.UiTheme.INVENTORY;

/** Job choice and actions. Order dialogs and perks have their own state and handlers. */
final class ResidentWorkPage extends ResidentPage {
    ResidentWorkPage(ResidentScreen host) { super(host); }

    private static final int LEFT = 24, RIGHT = 178, RIGHT_W = 250;
    private static final int imageWidth = 126;
    private int leftX() { return host.leftPos() + LEFT; }
    private int jobTrackX() { return leftX() + imageWidth - 5 - SCROLLBAR_WIDTH; }
    private final List<ControlTip> controlTips = new ArrayList<>();
    private record ControlTip(int x, int y, int w, int h, Component text) {}
    private final ResidentOrders orders = new ResidentOrders(host);
    final ResidentPerks perks = new ResidentPerks(this);

    @Override int preferredHeight() { return 264; }
    private int workHintY(ProfessionType job) { return 145; }
    private static final int SCHOLAR_MODE_X = 35;
    private static final int SCHOLAR_MODE_W = imageWidth - 40;

    private int scholarCopyW() {
        return (SCHOLAR_MODE_W - WORK_BTN_GAP) / 2;
    }

    private int scholarWriteX() {
        return SCHOLAR_MODE_X + scholarCopyW() + WORK_BTN_GAP;
    }

    private int scholarWriteW() {
        return SCHOLAR_MODE_W - scholarCopyW() - WORK_BTN_GAP;
    }

    int skillTop() { return 30; }
    boolean fireworkOverlay() { return orders.fireworkOverlay(); }
    @Override boolean modal() { return orders.open(); }
    @Override boolean back() { return orders.back(); }
    @Override void leave() { orders.dismiss(); release(); }
    private int jobGrab = -1;

    @Override boolean drag(double mouseY) {
        if (orders.open()) return orders.drag(mouseY);
        if (jobGrab < 0) return perks.drag(mouseY);
        workScroll = jobBar(selectableProfessions().size()).drag(mouseY, jobGrab);
        return true;
    }

    @Override void release() {
        jobGrab = -1;
        orders.release();
        perks.release();
    }

    private UiScroll jobBar(int total) {
        return UiScroll.of(host.topPos() + workRowTop(), VISIBLE_PROF_ROWS * ROW_H,
                VISIBLE_PROF_ROWS, total, workScroll);
    }

    private boolean reopenDraft;
    void restore(ResidentReturn previous) {
        reopenDraft = BindingScreen.returningToDraft(previous);
        workScroll = previous.workScroll;
        perks.restore(previous);
    }

    int offset() { return workScroll; }

    @Override void tooltip(GuiGraphics gfx, int mouseX, int mouseY) {
        if (orders.open()) return;
        int x = (int)host.panelX(mouseX) - host.leftPos(), y = (int)host.panelY(mouseY) - host.topPos();
        for (var tip : controlTips) {
            if (x >= tip.x && x < tip.x + tip.w && y >= tip.y && y < tip.y + tip.h) {
                gfx.renderComponentTooltip(font, List.of(tip.text), mouseX, mouseY);
                return;
            }
        }
        var resident = this.menu.getResident();
        var job = currentProfession();
        if (resident != null && job != null && job != ProfessionType.NONE && x >= RIGHT && x < RIGHT + RIGHT_W
                && y >= workHintY(job) && y < workHintY(job)+10) {
            Component reason = WorkReasons.get(resident);
            if (reason != null && !reason.getString().isEmpty()) {
                gfx.renderComponentTooltip(font, List.of(reason), mouseX, mouseY);
                return;
            }
        }
        perks.tooltip(gfx, mouseX, mouseY);
    }
    private int drawSegment(GuiGraphics gfx, int x, int y, String text, int color) {
        if (!text.isEmpty()) {
            gfx.drawString(this.font, text, x, y, color, false);
        }
        return x + this.font.width(text);
    }

    private ItemStack hoveredProduct = ItemStack.EMPTY;

    boolean productTooltip(GuiGraphics gfx, int mouseX, int mouseY) {
        if (hoveredProduct.isEmpty()) return false;
        gfx.renderTooltip(font, hoveredProduct, mouseX, mouseY);
        return true;
    }

    private void drawOrderSlot(GuiGraphics gfx, int rowY, ItemStack stack, int mouseX, int mouseY) {
        int x = imageWidth - 23, y = rowY - 2;
        boolean over = !orders.open() && mouseX >= leftX() + x && mouseX < leftX() + x + 18
                && mouseY >= host.topPos() + y && mouseY < host.topPos() + y + 18;
        ResidentOrders.drawPaperSlot(gfx, font, x, y, stack, over);
        if (over) hoveredProduct = stack;
    }

    private static int orderButtonWidth(boolean townOrders) {
        return imageWidth - 10 - (townOrders ? 0 : 18 + WORK_BTN_GAP);
    }

    /** The client lays out the ordered server trace; it never recomputes a factor or reads server configs. */
    private void renderEfficiency(GuiGraphics gfx, ProfessionType job,
                                  int y, int mouseX, int mouseY) {
        var snap = this.menu.efficiencySnapshot(job);
        int left = RIGHT;
        String label = I18n.get("gui.bmfstown.resident.work.efficiency_label");
        if (snap == null) {
            drawSegment(gfx, left, y, label + ": …", INVENTORY.muted());
            return;
        }
        var result = snap.result();
        if (result.rows().isEmpty()) {
            int right = drawSegment(gfx, left, y, label + ": —", INVENTORY.muted());
            int x = mouseX - host.leftPos(), my = mouseY - host.topPos();
            if (!orders.open() && x >= left && x < right && my >= y && my < y + 10) {
                host.renderScreenTooltip(gfx, List.of(Component.translatable("eff.bmfstown.not_timed")),
                        mouseX, host.topPos() + y + 25);
            }
            return;
        }

        String percent = efficiencyPercent(result.total());
        StringBuilder formula = new StringBuilder(label).append(": ");
        List<Component> tips = new ArrayList<>();
        for (var row : result.rows()) {
            String value = efficiencyPercent(row.value());
            String detail;
            switch (row.op()) {
                case BASE -> { formula.append(value); detail = value; }
                case MULTIPLY -> { formula.append(" × ").append(value); detail = "× " + value; }
                case MINIMUM, MAXIMUM, SET -> { formula.append(" → ").append(value); detail = value; }
                default -> { continue; }
            }
            var name = Component.translatable(row.name());
            if (!row.detail().isEmpty()) name.append(" · ").append(Component.translatable(row.detail()));
            tips.add(name.append(": " + detail));
        }
        formula.append(" = ").append(percent);
        String text = formula.toString();
        int color = result.total() < 1 ? 0xff933a19 : 0xff285848;
        var lines = font.split(Component.literal(text), RIGHT_W);
        for (int i=0; i<Math.min(2, lines.size()); i++) {
            if (i==1 && lines.size()>2) {
                gfx.drawString(font, "… = " + percent, left, y+10, color,false);
            } else gfx.drawString(font, lines.get(i), left, y+i*10, color, false);
        }
        int x = mouseX - host.leftPos(), my = mouseY - host.topPos();
        if (orders.open() || x < left || x >= left+RIGHT_W || my < y || my >= y+20) return;
        tips.add(0, Component.literal(text));
        host.renderScreenTooltip(gfx, tips, mouseX, mouseY);
    }

    // ==========================================================
    //  工作页（职业分配 + 战士工作模式）
    // ==========================================================

    /** 工作页按钮高度。 */
    private static final int WORK_BTN_H = 14;
    /** 工作页按钮之间的间距。 */
    private static final int WORK_BTN_GAP = 3;
    /** 工作页职业列表可见行数。职业再多，列表高度也固定，其余滚轮翻。 */
    private static final int VISIBLE_PROF_ROWS = 3;
    /** 工作页职业列表的滚动偏移。 */
    private int workScroll = 0;

    /**
     * 可选职业列表（数据层过滤，v0.10）：未解锁的职业根本不进列表——
     * 当前职业永远保留（否则看不出他现在是谁）。访问空间 = 该镇民所在
     * 城镇（快照同步的 townId；无城镇 = 只有初始职业）。渲染/点击/滚轮共用。
     */
    private java.util.List<ProfessionType> selectableProfessions() {
        Resident r = this.menu.getResident();
        java.util.UUID townId = r == null ? null : r.getArchive().townId();
        return com.bmf.bmfstown.unlock.JobUnlocks.selectableClient(townId, currentProfession());
    }

    // ---- 工作页布局（v0.5 修订）：职业选框只包住可见行，按钮/经验条在框下方 ----
    // 旧布局沿用了归属页的 6 行框，按钮画进了选框内部且与经验条文字重叠。

    /** 工作页职业行起始 y（GUI 相对）：选框顶 + 内边距。 */
    private int workRowTop() {
        return 133;
    }

    /** 工作页职业选框的底（GUI 相对）：行区 + 内边距。 */
    private int workListBottom() {
        return workRowTop() + VISIBLE_PROF_ROWS * ROW_H + 2;
    }

    /** 工作模式按钮区的起始 y（GUI 相对）：选框下方留 4px 空隙。 */
    private int workButtonsTop() {
        return 176;
    }


    /** 当前武器偏好档位（数据槽实时值；越界兜底 NONE——面板刚开时
     * 数据包可能还没到，SimpleContainerData 初值是 0，恰好是 SWORD 的
     * ordinal，会造成"一瞬显示成剑"，故用范围校验兜住负值即可）。
     * 2026-11-16 UX 修订（用户拍板）：按钮与工人产物下单同语言——画档位
     * 代表武器图标（剑/斧=钻石档观感、重锤原样、无偏好不画），文字照旧。 */
    private com.bmf.bmfstown.entity.WeaponPref currentWeaponPref() {
        // 主通道=实体同步（2026-11-16 三踩定案：菜单数据槽实测收不到更新，见
        // Resident.applyWeaponPref javadoc）；实体未同步到位时落数据槽兜底。
        com.bmf.bmfstown.entity.Resident r = this.menu.getResident();
        if (r != null) {
            return r.weaponPrefSynced();
        }
        int ord = this.menu.getStat(ResidentMenu.DATA_WEAPONPREF);
        com.bmf.bmfstown.entity.WeaponPref[] all = com.bmf.bmfstown.entity.WeaponPref.values();
        return ord >= 0 && ord < all.length ? all[ord] : com.bmf.bmfstown.entity.WeaponPref.NONE;
    }

    /** 档位的代表武器图标物品；NONE 返回 null（不画图标）。 */
    @Nullable
    private net.minecraft.world.item.Item weaponPrefIcon(com.bmf.bmfstown.entity.WeaponPref pref) {
        return switch (pref) {
            case SWORD -> net.minecraft.world.item.Items.DIAMOND_SWORD;
            case AXE -> net.minecraft.world.item.Items.DIAMOND_AXE;
            case MACE -> net.minecraft.world.item.Items.MACE;
            default -> null;
        };
    }

    private String weaponPrefLabel() {
        return I18n.get("gui.bmfstown.resident.work.weapon."
                + currentWeaponPref().name().toLowerCase(java.util.Locale.ROOT));
    }

    /**
     * 武器偏好的<b>短</b>档位名（半宽按钮内放得下）：NONE 用独立短键
     * （完整版"无偏好（按伤害最高）"太长，进悬停提示），其余档位与完整版同名。
     */
    private String weaponPrefShortLabel() {
        var pref = currentWeaponPref();
        return I18n.get(pref == com.bmf.bmfstown.entity.WeaponPref.NONE
                ? "gui.bmfstown.resident.work.weapon.none_short"
                : "gui.bmfstown.resident.work.weapon."
                        + pref.name().toLowerCase(java.util.Locale.ROOT));
    }

    private boolean sourceAvailable() {
        Resident resident = menu.getResident();
        return resident != null && resident.getArchive().townId() != null;
    }

    private void sourceLabel(GuiGraphics g, Rect box, String key, boolean selected) {
        String text = I18n.get("gui.bmfstown.production." + key);
        boolean enabled = selected || sourceAvailable();
        int x = box.x() - LEFT + Math.max(2, (box.width() - font.width(text)) / 2);
        host.drawFittedInfoText(g, text, x, box.y() + 3, box.width() - 4, enabled ? 0xfff8f0dc : 0xff685542);
        if (!enabled || font.width(text) > box.width() - 4) {
            var tip = enabled ? Component.literal(text) : Component.translatable("gui.bmfstown.production.source_needs_town");
            controlTips.add(new ControlTip(box.x(),box.y(),box.width(),box.height(),tip));
        }
    }

    private void sourceButton(GuiGraphics g, Rect box, boolean selected, int mx, int my) {
        boolean over = !orders.open() && box.contains(mx - host.leftPos(), my - host.topPos());
        JournalArt.button(g,host.leftPos()+box.x(),host.topPos()+box.y(),box.width(),box.height(),
                over,selected || sourceAvailable(),selected ? "blue" : "plain");
    }

    private int productionStatusY() {
        return 219;
    }

    ProfessionType currentProfession() {
        Resident r = this.menu.getResident();
        return r == null ? null : r.getArchive().profession();
    }

    /** 当前工作模式序号（读实体同步数据；镇民不在/数据未到时按无工作处理）。 */
    private int currentWorkMode() {
        Resident r = this.menu.getResident();
        return r == null ? 0 : r.getWorkMode().ordinal();
    }

    @Override
    void background(GuiGraphics gfx, int mouseX, int mouseY) {
        int x = leftX();
        int y = host.topPos();
        JournalArt.sprite(gfx, "journal-work-notes",host.leftPos(),y,480,264);


        // ---- 职业列表（滚动窗口：可见 3 行，其余滚轮翻；数据层过滤锁定职业） ----
        var professions = selectableProfessions();
        this.workScroll = Mth.clamp(this.workScroll, 0, Math.max(0, professions.size() - VISIBLE_PROF_ROWS));
        var current = currentProfession();
        if (orders.open()) orders.validate(current);
        if (TownProduction.livelihood(current)) {
            drawWorkButton(gfx,x+5,imageWidth-10,y+workButtonsTop(),false,mouseX,mouseY);
            drawWorkButton(gfx,x+5,imageWidth-10,y+workButtonsTop()+WORK_BTN_H+WORK_BTN_GAP,false,mouseX,mouseY);
        }
        if (current == ProfessionType.BLACKSMITH) drawWorkButton(gfx, x + 5, imageWidth - 10, y + workButtonsTop(), false, mouseX, mouseY);
        for (int v = 0; v < VISIBLE_PROF_ROWS; v++) {
            int i = this.workScroll + v;
            if (i >= professions.size()) {
                break;
            }
            int rowY = y + workRowTop() + v * ROW_H;
            boolean cur = current != null && professions.get(i) == current;
            boolean hovered = !orders.open() && mouseX >= x + 5 && mouseX < jobTrackX()
                    && mouseY >= rowY && mouseY < rowY + ROW_H;
            if(cur || hovered) {
                gfx.fill(x+5,rowY,jobTrackX(),rowY+ROW_H,cur?0xffdbe5e6:0xffeadfc9);
                if(cur) gfx.fill(x+5,rowY,x+7,rowY+ROW_H,0xff345d79);
            }
        }
        JournalArt.scroll(gfx, jobTrackX(), jobBar(professions.size()));

        // ---- 工作模式按钮（互斥：激活的那个亮起并描边）----
        // 只有当前职业有"工作方式"时才画（无业 = 什么都没有）。
        // 按当前职业显示工作控件：学者写抄、石匠操作、生产订单或战士跟随与站岗。
        if (current == ProfessionType.SCHOLAR) {
            // 学者：书稿槽（左）＋装帧入口，右侧写书/抄书
            // 切换按钮，下方进度条（当前模式的 WIP）
            drawWorkButton(gfx, x + 5, 27, y + workButtonsTop(), false, mouseX, mouseY);
            // 模式按钮（按下的样子 = 当前所处模式）：抄书打开选书；写书直接退出抄书。
            boolean copyMode = currentWorkMode() == com.bmf.bmfstown.entity.WorkMode.COPY.ordinal();
            drawWorkButton(gfx, x + SCHOLAR_MODE_X, scholarCopyW(), y + workButtonsTop(),
                    copyMode, mouseX, mouseY);
            drawWorkButton(gfx, x + scholarWriteX(), scholarWriteW(), y + workButtonsTop(),
                    !copyMode, mouseX, mouseY);
            int barY = y + workButtonsTop() + WORK_BTN_H + WORK_BTN_GAP;
            int barRight = this.imageWidth - 5;
            if (stalledPracticeBook() != null) {
                drawWorkButton(gfx, x + practiceButtonX(), barRight - practiceButtonX(), barY,
                        false, mouseX, mouseY);
                barRight = practiceButtonX() - WORK_BTN_GAP;
            }
            gfx.fill(x+5,barY,x+barRight,barY+WORK_BTN_H,0xffdfd4b9);
        } else if (workControlsVisible() && current != ProfessionType.TAVERNKEEP
                && current != ProfessionType.BLACKSMITH && !TownProduction.livelihood(current)) {
            int workMode = currentWorkMode();
            int bx = x + 5;
            int bw = this.imageWidth - 10;
            int followY = y + workButtonsTop();
            int guardY = followY + WORK_BTN_H + WORK_BTN_GAP;
            if (current == ProfessionType.STONEMASON) {
                drawWorkButton(gfx, bx, bw, guardY, false, mouseX, mouseY);
            } else if (TownProduction.isProducer(current)) {
                int half = (bw - WORK_BTN_GAP) / 2;
                var resident = this.menu.getResident();
                boolean townOrders = resident.getArchive().takesTownOrders();
                drawWorkButton(gfx, bx, bw, followY, resident.workerEnabledSynced(), mouseX, mouseY);
                sourceButton(gfx, PERSONAL_MODE, !townOrders, mouseX, mouseY);
                sourceButton(gfx, TOWN_MODE, townOrders, mouseX, mouseY);
                if (townOrders) JournalArt.button(gfx,bx,guardY,bw,WORK_BTN_H,false,false,"plain");
                else drawWorkButton(gfx, bx, orderButtonWidth(false), guardY, false, mouseX, mouseY);
            } else if(current == ProfessionType.WARRIOR){
                int half=(bw-WORK_BTN_GAP)/2;
                drawWorkButton(gfx,bx,half,followY,workMode==0,mouseX,mouseY);
                drawWorkButton(gfx,bx+half+WORK_BTN_GAP,half,followY,workMode==1,mouseX,mouseY);
            } else if (current != ProfessionType.BOOKKEEPER) {
                drawWorkButton(gfx, bx, bw, followY, workMode == 1, mouseX, mouseY);
            }
            if (current == ProfessionType.WARRIOR) {
                // 战士第二行 = 站岗(左半) + 武器偏好(右半) 并排（2026-11-16 用户拍板：
                // 原第三行武器偏好压在经验条上，两行各半后战士与其他职业同高，重叠消失）
                int halfW = (bw - WORK_BTN_GAP) / 2;
                drawWorkButton(gfx, bx, halfW, guardY, workMode == 2, mouseX, mouseY);
                drawWorkButton(gfx, bx + halfW + WORK_BTN_GAP, halfW, guardY, false, mouseX, mouseY);
            } else if (current == ProfessionType.BOOKKEEPER) {
                int half = (bw - WORK_BTN_GAP) / 2;
                drawWorkButton(gfx, bx, bw, guardY + WORK_BTN_H + WORK_BTN_GAP, false, mouseX, mouseY);
                for (int row : new int[]{followY, guardY}) {
                    drawWorkButton(gfx, bx, half, row, false, mouseX, mouseY);
                    drawWorkButton(gfx, bx + half + WORK_BTN_GAP, half, row, false, mouseX, mouseY);
                }
            }
        }

        perks.background(gfx, mouseX, mouseY);
    }

    boolean workControlsVisible() {
        var current = currentProfession();
        return current != null && current.mainSkill() != null;
    }

    private void drawWorkButton(GuiGraphics gfx, int x, int w, int y,
                                boolean active, int mouseX, int mouseY) {
        boolean hovered = !orders.open() && mouseX >= x && mouseX < x + w
                && mouseY >= y && mouseY < y + WORK_BTN_H;
        JournalArt.button(gfx,x,y,w,WORK_BTN_H,hovered,true,active?"blue":"plain");
    }

    /** Same raised silhouette on mode selectors in the page and its order dialogs. */
    static void drawOption(GuiGraphics gfx, int x, int y, int w, int h, boolean over, boolean active) {
        (active ? CHARCOAL : INVENTORY).button(gfx, x, y, w, h, over, true);
    }

    static int optionInk(boolean active) {
        return active ? 0xfff8f0dc : 0xff36291e;
    }

    @Override
    void labels(GuiGraphics gfx, int mouseX, int mouseY) {
        if(reopenDraft && menu.getResident()!=null && minecraft.screen==host){
            reopenDraft=false;BindingScreen.openWrite(menu.getResident().getId());
        }
        controlTips.clear();
        hoveredProduct = ItemStack.EMPTY;
        gfx.pose().pushPose();
        gfx.pose().translate(LEFT,0,0);
        Resident resident = this.menu.getResident();
        // ---- 职业行文字（滚动窗口，与背景层同一偏移；数据层过滤锁定职业） ----
        var professions = selectableProfessions();
        var current = currentProfession();
        for (int v = 0; v < VISIBLE_PROF_ROWS; v++) {
            int i = this.workScroll + v;
            if (i >= professions.size()) {
                break;
            }
            int rowY = workRowTop() + v * ROW_H + 3;
            var profession = professions.get(i);
            boolean cur = current != null && profession == current;
            String label = I18n.get(profession.displayName());
            if(cur) gfx.drawString(font, "✓",8,rowY,0xff245778,false);
            int textX = 20;
            if (profession.isReal()) {
                TownIcons.drawProfession(gfx, profession, 20, workRowTop() + v * ROW_H + 1);
                textX += TownIcons.SMALL_SIZE + 3;
            }
            int textWidth = jobTrackX() - leftX() - textX - 3;
            host.drawFittedInfoText(gfx, label, textX, rowY, textWidth,
                    cur ? 0xff245778 : 0xff36291e);
            if(font.width(label)>textWidth) controlTips.add(new ControlTip(LEFT+5,rowY-3,imageWidth-10,ROW_H,Component.literal(label)));
        }

        // ---- 按钮文字（水平居中）——仅当前职业有工作控件时渲染 ----
        if (TownProduction.livelihood(current)) {
            drawCenteredInPanel(gfx,I18n.get("gui.bmfstown.production.settings"),5,imageWidth-10,workButtonsTop()+3,INVENTORY.ink());
            drawCenteredInPanel(gfx,I18n.get("gui.bmfstown.production.personal_work"),5,imageWidth-10,workButtonsTop()+WORK_BTN_H+WORK_BTN_GAP+3,INVENTORY.ink());
        }
        if (current == ProfessionType.BLACKSMITH) drawCenteredInPanel(gfx, I18n.get("gui.bmfstown.smith_order.title"), 5, imageWidth - 10, workButtonsTop() + 3, INVENTORY.ink());
        if (!workControlsVisible()) {
            if (current == ProfessionType.NONE) {
                int available = imageWidth - 24;
                var lines = font.split(Component.translatable("gui.bmfstown.resident.no_profession"), available);
                int mid = 194;
                int top = mid - lines.size() * 6;
                INVENTORY.rule(gfx, 18, top - 9, imageWidth - 36);
                for (var line : lines) {
                    gfx.drawString(font, line, (imageWidth - font.width(line)) / 2, top, INVENTORY.muted(), false);
                    top += 12;
                }
                INVENTORY.rule(gfx, 18, top + 5, imageWidth - 36);
            }
            gfx.pose().popPose();
            return;
        }
        int bw = this.imageWidth - 10;
        int followY = workButtonsTop();
        int guardY = followY + WORK_BTN_H + WORK_BTN_GAP;
        if (current == ProfessionType.SCHOLAR) {
            // 学者：书稿槽物品与悬停 tooltip 由 vanilla（真槽位）渲染——
            // 这里画切换按钮文案 + 当前模式的进度条（含百分比）
            boolean copyMode = currentWorkMode() == com.bmf.bmfstown.entity.WorkMode.COPY.ordinal();
            int writing = resident.getArchive().writingPercent();
            int copying = resident.getArchive().copyingPercent();
            int activePercent = copyMode ? copying : writing;
            boolean hasWip = activePercent >= 0;
            // 模式按钮文案：当前处于该模式时亮起
            drawCenteredInPanel(gfx, I18n.get("gui.bmfstown.resident.work.scholar_mode_copy_short"),
                    SCHOLAR_MODE_X, scholarCopyW(),
                    workButtonsTop() + 3, optionInk(copyMode));
            drawCenteredInPanel(gfx, I18n.get("gui.bmfstown.resident.work.scholar_mode_write_short"),
                    scholarWriteX(), scholarWriteW(),
                    workButtonsTop() + 3, optionInk(!copyMode));
            drawCenteredInPanel(gfx, I18n.get("gui.bmfstown.binding.button_short"),
                    5, 27, workButtonsTop() + 3, INVENTORY.ink());
            // 进度条：深槽 + 亮绿填充；槽内居中"研究/抄写进度 · N%"（白字带影）
            int barX = 5;
            boolean showPractice = stalledPracticeBook() != null;
            int barW = showPractice ? practiceButtonX() - WORK_BTN_GAP - barX : bw;
            if (hasWip && activePercent > 0) {
                int fillW = Math.max(1, (barW - 2) * activePercent / 100);
                gfx.fill(barX + 1, guardY + 1, barX + 1 + fillW, guardY + WORK_BTN_H - 1, INVENTORY.positive());
            }
            String researchLabel = hasWip
                    ? I18n.get(copyMode
                            ? "gui.bmfstown.resident.work.scholar_copy_label_percent"
                            : "gui.bmfstown.resident.work.scholar_label_percent", activePercent)
                    : I18n.get(copyMode
                            ? "gui.bmfstown.resident.work.scholar_copy_label"
                            : "gui.bmfstown.resident.work.scholar_label");
            if (showPractice) {
                drawCenteredInPanel(gfx, I18n.get("gui.bmfstown.resident.practice_btn"),
                        practiceButtonX(), this.imageWidth - 5 - practiceButtonX(), guardY + 3, INVENTORY.ink());
                if (this.font.width(researchLabel) > barW - 4) {
                    researchLabel = activePercent + "%";
                }
            }
            drawCenteredInPanel(gfx, researchLabel, barX, barW, guardY + 3, 0xff36291e);
            host.drawFittedInfoText(gfx,I18n.get("gui.bmfstown.resident.work.manuscripts"),54,219,72,0xff36291e);
            // 不提前 return——段位名+经验栏是各职业共用的尾段骨架
        }
        if (current == ProfessionType.WARRIOR) {
            // 战士：跟随/站岗两枚按钮 + 武器偏好循环按钮（决策 #49）
            int workMode = currentWorkMode();
            String followLabel = I18n.get(workMode == 1
                    ? "gui.bmfstown.resident.work.follow_btn_on"
                    : "gui.bmfstown.resident.work.follow_btn_off");
            String guardLabel = I18n.get(workMode == 2
                    ? "gui.bmfstown.resident.work.guard_btn_on"
                    : "gui.bmfstown.resident.work.guard_btn_short");
            // 已开启的模式用深底亮字，与可切换的浅色按钮区分。
            int modeW=(bw-WORK_BTN_GAP)/2;
            drawCenteredInPanel(gfx,I18n.get("gui.bmfstown.guards.patrol"),5,modeW,followY+3,optionInk(workMode==0));
            drawCenteredInPanel(gfx,I18n.get("gui.bmfstown.guards.follow"),5+modeW+WORK_BTN_GAP,modeW,followY+3,optionInk(workMode==1));
            // 站岗(左半) + 武器偏好(右半) 并排（2026-11-16 用户拍板，见背景层注释）
            int halfW = (bw - WORK_BTN_GAP) / 2;
            drawCenteredInPanel(gfx, guardLabel, 5, halfW, guardY + 3, optionInk(workMode == 2));
            // 武器偏好：档位名走数据槽（服务端实时推送），点击循环切档；
            // 按钮左端画当前档位代表武器图标（#49 UX 修订），悬停看完整档位说明
            int weaponX = 5 + halfW + WORK_BTN_GAP;
            int iconSpace = weaponPrefIcon(currentWeaponPref()) == null ? 0 : 18;
            drawCenteredInPanel(gfx, weaponPrefShortLabel(), weaponX + iconSpace,
                    halfW - iconSpace, guardY + 3, INVENTORY.ink());
            if (mouseX >= leftX() + 5 && mouseX < leftX() + 5 + halfW
                    && mouseY >= host.topPos() + guardY && mouseY < host.topPos() + guardY + WORK_BTN_H) {
                host.renderScreenTooltip(gfx, java.util.List.of(
                        Component.translatable("gui.bmfstown.resident.work.guard_btn")),
                        mouseX, mouseY);
            }
            net.minecraft.world.item.Item prefIcon = weaponPrefIcon(currentWeaponPref());
            if (prefIcon != null) {
                // renderLabels 的画笔已平移 (host.leftPos(), host.topPos())——图标用相对坐标
                // （同段 drawCenteredInPanel 同帧；绝对坐标会双重偏移画到面板外）
                gfx.renderItem(new net.minecraft.world.item.ItemStack(prefIcon),
                        weaponX + 2, guardY + (WORK_BTN_H - 16) / 2);
            }
            if (mouseX >= leftX() + weaponX && mouseX < leftX() + weaponX + halfW
                    && mouseY >= host.topPos() + guardY && mouseY < host.topPos() + guardY + WORK_BTN_H) {
                host.renderScreenTooltip(gfx, java.util.List.of(
                        Component.translatable("gui.bmfstown.resident.work.weapon_pref",
                                weaponPrefLabel())), mouseX, mouseY);
            }
        } else if (current == ProfessionType.BOOKKEEPER) {
            drawCenteredInPanel(gfx, I18n.get("gui.bmfstown.housing_desk.title"), 5, bw,
                    guardY + WORK_BTN_H + WORK_BTN_GAP + 3, INVENTORY.ink());
            int half = (bw - WORK_BTN_GAP) / 2;
            drawCenteredInPanel(gfx, I18n.get("gui.bmfstown.resident.work.census_btn"),
                    5, half, followY + 3, INVENTORY.ink());
            drawCenteredInPanel(gfx, I18n.get("gui.bmfstown.production.title"),
                    5 + half + WORK_BTN_GAP, half, followY + 3, INVENTORY.ink());
            drawCenteredInPanel(gfx, I18n.get("gui.bmfstown.resident.work.armory_btn"),
                    5, half, guardY + 3, INVENTORY.ink());
            drawCenteredInPanel(gfx, I18n.get("gui.bmfstown.guards.manage"),
                    5 + half + WORK_BTN_GAP, half, guardY + 3, INVENTORY.ink());
        } else if (current == ProfessionType.WORKER) {
            // 工人：开工开关（全宽，v0.12 工坊区自动认领后无"设置工坊"）；
            // 岗位从绑定城镇的登记工坊区自动认领，玩家只管登记方块和下订单
            boolean enabled = resident.workerEnabledSynced();
            boolean townOrders = resident.getArchive().takesTownOrders();
            int half = (bw - WORK_BTN_GAP) / 2;
            drawCenteredInPanel(gfx, I18n.get(enabled
                            ? "gui.bmfstown.resident.work.ws_toggle_on"
                            : "gui.bmfstown.resident.work.ws_toggle_off"),
                    5, bw, followY + 3, optionInk(enabled));
            drawCenteredInPanel(gfx, I18n.get(townOrders ? "gui.bmfstown.production.bookkeeper_assigns"
                            : "gui.bmfstown.resident.work.product_label"),
                    5, orderButtonWidth(townOrders), guardY + 3, townOrders ? INVENTORY.disabled() : INVENTORY.ink());
            int bound = resident.workerClaimedSynced() ? 1 : 0;
            int phase = resident.workerPhaseSynced();
            String orderItem = com.bmf.bmfstown.client.ClientMoodState.workerOrderOf(
                    resident.getUUID());
            var orderStack = new ItemStack(com.bmf.bmfstown.entity.profile.WorkshopCrafts
                    .BuiltInItemKey.item(orderItem));
            if (!townOrders) {
                drawOrderSlot(gfx, guardY, orderStack, mouseX, mouseY);
            }
            // ---- 状态行（实体同步通道，实时）：岗位 / 订单 / 阶段 ----
            String boundTxt = I18n.get(bound == 1
                    ? "gui.bmfstown.resident.work.ws_bound"
                    : "gui.bmfstown.resident.work.ws_unbound");
            String orderTxt = townOrders ? I18n.get("gui.bmfstown.production.from_plan") : orderStack.isEmpty()
                    ? I18n.get("gui.bmfstown.resident.work.ws_no_order")
                    : orderStack.getHoverName().getString();
            // 面板打开时镇民必然被玩家优先交互（不工作中），阶段只在干活时出现
            String line = townOrders ? I18n.get("gui.bmfstown.production.workplace_source",boundTxt) : I18n.get("gui.bmfstown.resident.work.ws_line", boundTxt, orderTxt);
            if (phase >= 0) {
                line += " · " + I18n.get("gui.bmfstown.resident.work.wphase." + phase);
            }
            // 状态行使用天赋列表与玩家背包之间的独立空档。
            drawCenteredInPanel(gfx, line, 5, bw, productionStatusY(), INVENTORY.muted());
        } else if (current == ProfessionType.ALCHEMIST) {
            boolean enabled = resident.workerEnabledSynced();
            boolean townOrders = resident.getArchive().takesTownOrders();
            int half = (bw - WORK_BTN_GAP) / 2;
            drawCenteredInPanel(gfx, I18n.get(enabled
                            ? "gui.bmfstown.resident.work.ws_toggle_on"
                            : "gui.bmfstown.resident.work.ws_toggle_off"),
                    5, bw, followY + 3, optionInk(enabled));
            drawCenteredInPanel(gfx, I18n.get(townOrders
                            ? "gui.bmfstown.production.bookkeeper_assigns" : "gui.bmfstown.resident.work.alch_potion_label"),
                    5, orderButtonWidth(townOrders), guardY + 3, townOrders ? INVENTORY.disabled() : INVENTORY.ink());
            // ---- 当前订单预览（工人同款：右上物品槽 + 独立状态行）----
            String alchOrderKey = com.bmf.bmfstown.client.ClientMoodState.workerOrderOf(
                    resident.getUUID());
            var alchOrderStack = com.bmf.bmfstown.client.ClientAlchemyCatalog
                    .displayStackForKey(alchOrderKey);
            if (!townOrders) drawOrderSlot(gfx, guardY, alchOrderStack, mouseX, mouseY);
            String alchOrderTxt = townOrders ? I18n.get("gui.bmfstown.production.from_plan") : alchOrderStack.isEmpty()
                    ? I18n.get("gui.bmfstown.resident.work.ws_no_order")
                    : alchOrderStack.getHoverName().getString();
            drawCenteredInPanel(gfx,
                    (townOrders ? I18n.get("gui.bmfstown.production.from_plan") : I18n.get("gui.bmfstown.resident.work.alch_order_line", alchOrderTxt)),
                    5, bw, productionStatusY(), INVENTORY.muted());
        } else if (current == ProfessionType.STONEMASON) {
            // 石匠（v0.17）：岗位=切石机（手册登记），无需订单——见什么拆什么。
            // 2026-11-25 用户点名："这句话删掉就行"——岗位那一行提示（没有空闲
            // 切石机 → 去手册登记）属于一次性引导，摆在常驻面板上是噪音。
            // 现在只留"拆解建材"标题行 + 阶段行，找不到岗位时状态行会显示
            // ws_unbound（"还没找到空闲岗位"），信息不丢但不占两行。
            drawCenteredInPanel(gfx, I18n.get("gui.bmfstown.resident.work.stone_salvage_label"),
                    5, bw, followY + 3, INVENTORY.ink());
            drawCenteredInPanel(gfx, I18n.get("mason.bmfstown.decoration.title"),
                    5, bw, guardY + 3, INVENTORY.ink());
            int stonePhase = resident.workerPhaseSynced();
            String stoneLine = resident.workerClaimedSynced()
                    ? I18n.get("gui.bmfstown.resident.work.ws_bound")
                    : I18n.get("gui.bmfstown.resident.work.ws_unbound");
            if (stonePhase >= 0) {
                stoneLine += " · " + I18n.get("gui.bmfstown.resident.work.wsphase." + stonePhase);
            }
            drawCenteredInPanel(gfx, stoneLine, 5, bw, productionStatusY(), INVENTORY.muted());
        } else if (current == ProfessionType.FIREWORKSMAN) {
            boolean enabled = resident.workerEnabledSynced();
            boolean townOrders = resident.getArchive().takesTownOrders();
            int half = (bw - WORK_BTN_GAP) / 2;
            drawCenteredInPanel(gfx, I18n.get(enabled
                            ? "gui.bmfstown.resident.work.ws_toggle_on"
                            : "gui.bmfstown.resident.work.ws_toggle_off"),
                    5, bw, followY + 3, optionInk(enabled));
            drawCenteredInPanel(gfx, I18n.get(townOrders
                            ? "gui.bmfstown.production.bookkeeper_assigns" : "gui.bmfstown.resident.work.fw_config_label"),
                    5, orderButtonWidth(townOrders), guardY + 3, townOrders ? INVENTORY.disabled() : INVENTORY.ink());
            // ---- 当前订单预览（炼金同款：右侧物品槽 + 天赋下方状态行）----
            String fwOrderKey = com.bmf.bmfstown.client.ClientMoodState.workerOrderOf(
                    resident.getUUID());
            var fwOrderStack = com.bmf.bmfstown.fireworks.FireworksCatalog
                    .displayStack(fwOrderKey);
            if (!townOrders) drawOrderSlot(gfx, guardY, fwOrderStack, mouseX, mouseY);
            String fwOrderTxt = townOrders ? I18n.get("gui.bmfstown.production.from_plan") : fwOrderStack.isEmpty()
                    ? I18n.get("gui.bmfstown.resident.work.ws_no_order")
                    : fwOrderStack.getHoverName().getString();
            drawCenteredInPanel(gfx,
                    (townOrders ? I18n.get("gui.bmfstown.production.from_plan") : I18n.get("gui.bmfstown.resident.work.fw_order_line", fwOrderTxt)),
                    5, bw, productionStatusY(), INVENTORY.muted());
        }

        if (TownProduction.isProducer(current)) {
            boolean town = resident.getArchive().takesTownOrders();
            sourceLabel(gfx, PERSONAL_MODE, "personal_mode", !town);
            sourceLabel(gfx, TOWN_MODE, "town_mode", town);
        }
        // ---- 统一状态提示：所有职业工作页预留一行，空内容时不占视觉 ----
        gfx.pose().popPose();
        if (resident != null && current != null && current != ProfessionType.NONE) {
            Component reason = WorkReasons.get(resident);
            if (reason != null && !reason.getString().isEmpty()) {
                host.drawFittedInfoText(gfx, reason.getString(), RIGHT, workHintY(current),
                        RIGHT_W, 0xff933a19);
            }
        }

        // ---- 经验条（原版风格：灰底空槽 + 原版经验绿的进度，黑色外框）----
        // Show the actual skill rather than implying the old shared production XP.
        if (resident != null) {
            var skill = current.mainSkill();
            int xp = resident.getArchive().skillXp(skill);
            int tier = SkillTiers.tierOf(xp);
            String tierName = I18n.get("gui.bmfstown.resident.tier." + tier);
            String lv = I18n.get("gui.bmfstown.resident.stat.level",
                    SkillTiers.levelOf(xp));
            String suffix = tier >= SkillTiers.MAX_TIER
                    ? I18n.get("gui.bmfstown.resident.work.xp_max_suffix")
                    : I18n.get("gui.bmfstown.resident.work.xp_suffix", xp,
                            SkillTiers.xpToNext(xp) + xp);
            // 分段染色：Lv 与段位名随稀有度变色（传奇为动态彩虹），后缀数字保持深灰
            int textY = skillTop() + 1;
            String rank = I18n.get(skill.displayName()) + " " + lv + " " + tierName;
            int barX = RIGHT;
            int barY = textY + 17;
            int barW = RIGHT_W;
            int suffixWidth = Math.min(font.width(suffix), 100);
            int rankWidth = 144;
            host.drawFittedInfoText(gfx, rank, barX, textY, rankWidth, tierColor(tier));
            host.drawFittedInfoText(gfx, suffix, barX + barW - suffixWidth, textY+7, suffixWidth, 0xff36291e);

            int barH = 5;
            gfx.fill(barX - 1, barY - 1, barX + barW + 1, barY + barH + 1, 0xFF000000);
            gfx.fill(barX, barY, barX + barW, barY + barH, 0xFF3D3D3D);
            // 满级特例：整条填满绿色，避免"空条被误读成 0 经验"
            // （progress() 对最高段位返回 0，因为已经没有"下一段"可比较）
            int filled;
            if (tier >= SkillTiers.MAX_TIER) {
                filled = barW;
            } else {
                filled = (int) Math.round(barW * SkillTiers.progress(xp));
            }
            if (filled > 0) {
                gfx.fill(barX, barY, barX + filled, barY + barH, 0xFF7EFC20);
            }

            renderEfficiency(gfx, current, textY + 25, mouseX, mouseY);
            if (current == ProfessionType.SCHOLAR)
                {
                var title = com.bmf.bmfstown.menu.ResidentJournalGeometry.WORK_PLAYER_TITLE;
                host.drawFittedInfoText(gfx,I18n.get("container.inventory"),title.x(),title.y(),title.width(),0xff245778);
            }
            perks.labels(gfx, mouseX, mouseY);
            if (orders.open()) hoveredProduct = orders.render(gfx, mouseX, mouseY, resident, current);
        }
    }

    private int practiceButtonX() {
        return Math.max(52, this.imageWidth - 9 - this.font.width(I18n.get("gui.bmfstown.resident.practice_btn")));
    }

    @Nullable
    private com.bmf.bmfstown.book.BookDraft.Perk stalledPracticeBook() {
        if (currentProfession() != ProfessionType.SCHOLAR
                || currentWorkMode() != com.bmf.bmfstown.entity.WorkMode.WRITE.ordinal()) {
            return null;
        }
        var content = this.menu.getSlot(ResidentMenu.WIP_SLOT_INDEX).getItem()
                .get(com.bmf.bmfstown.ModDataComponents.BOOK_CONTENT.get());
        return content != null && content.isStuck()
                && content.draft() instanceof com.bmf.bmfstown.book.BookDraft.Perk perk ? perk : null;
    }

    private void drawCenteredInPanel(GuiGraphics gfx, String text, int x, int w, int y, int color) {
        var job=currentProfession();
        if(y==productionStatusY() && job!=null && (TownProduction.isProducer(job)||job==ProfessionType.STONEMASON)) {
            // Use the empty inventory region of non-scholar pages for the actual workplace/phase text.
            var lines=font.split(Component.literal(text),160);
            for (int i=0; i<Math.min(5,lines.size());i++)
                gfx.drawString(font,lines.get(i),RIGHT-LEFT,160+10*i,0xff685542,false);
            if(lines.size()>5) gfx.drawString(font,"…",RIGHT-LEFT,210,0xff685542,false);
            controlTips.add(new ControlTip(RIGHT,160,160,Math.min(80,Math.max(10,lines.size()*10)),Component.literal(text)));
            return;
        }
        boolean townOrderDisabled=job!=null && TownProduction.isProducer(job)
                && menu.getResident()!=null && menu.getResident().getArchive().takesTownOrders()
                && y==workButtonsTop()+WORK_BTN_H+WORK_BTN_GAP+3 && x==5;
        if (y>=workButtonsTop() && y<=workButtonsTop()+2*(WORK_BTN_H+WORK_BTN_GAP)+3
                && !(job==ProfessionType.SCHOLAR && y==workButtonsTop()+WORK_BTN_H+WORK_BTN_GAP+3 && x==5)
                && !(job==ProfessionType.STONEMASON && y==workButtonsTop()+3)) color=townOrderDisabled?0xff685542:0xfff8f0dc;
        int available = Math.max(2, w - 4);
        host.drawFittedInfoText(gfx, text, x + Math.max(2, (w - font.width(text)) / 2), y, available, color);
        if(townOrderDisabled)
            controlTips.add(new ControlTip(LEFT+x,y-3,w,WORK_BTN_H,Component.translatable("gui.bmfstown.resident.work.town_orders_hint")));
        else if(font.width(text)>available)
            controlTips.add(new ControlTip(LEFT+x,y-3,w,WORK_BTN_H,Component.literal(text)));
    }

    private static String efficiencyPercent(double factor) {
        return java.math.BigDecimal.valueOf(factor * 100.0)
                .setScale(2, java.math.RoundingMode.HALF_UP)
                .stripTrailingZeros().toPlainString() + "%";
    }

    @Override
    boolean click(double mouseX, double mouseY) {
        if (orders.open()) return orders.click(mouseX, mouseY, currentProfession());

        int listX = leftX() + 5;
        int listW = this.imageWidth - 10;

        var clickedProf = currentProfession();
        if(TownProduction.livelihood(clickedProf) && menu.getResident()!=null && mouseX>=listX && mouseX<listX+listW){
            int id=menu.getResident().getId(), y=host.topPos()+workButtonsTop();
            if(mouseY>=y && mouseY<y+WORK_BTN_H){
                UiSounds.click();
                if(clickedProf==ProfessionType.CHEF) ChefManage.open(host,id,false);
                else FarmManage.open(host,id,false);
                return true;
            }
            y+=WORK_BTN_H+WORK_BTN_GAP;
            if(mouseY>=y && mouseY<y+WORK_BTN_H){
                UiSounds.click();
                TownProductionScreen.open(id);return true;
            }
        }
        if (clickedProf == ProfessionType.BLACKSMITH && menu.getResident() != null
                && mouseX >= listX && mouseX < listX + listW && mouseY >= host.topPos() + workButtonsTop()
                && mouseY < host.topPos() + workButtonsTop() + WORK_BTN_H) {
            UiSounds.click();
            SmithOrderScreen.openResident(menu.getResident().getId());
            return true;
        }

        int rowTop = host.topPos() + workRowTop();
        int rel = Mth.floor(mouseY - rowTop);
        if (mouseX >= jobTrackX() && mouseX < jobTrackX() + SCROLLBAR_WIDTH
                && rel >= 0 && rel < VISIBLE_PROF_ROWS * ROW_H) {
            var bar = jobBar(selectableProfessions().size());
            if (bar.contains(mouseY)) {
                jobGrab = bar.grab(mouseY);
                drag(mouseY);
            }
            return true;
        }
        if (mouseX >= listX && mouseX < jobTrackX()
                && rel >= 0 && rel < VISIBLE_PROF_ROWS * ROW_H) {
            int index = this.workScroll + rel / ROW_H;
            if (index < selectableProfessions().size()) {
                UiSounds.click();
                host.clickMenu(ResidentMenu.BTN_PROFESSION_BASE + index);
            }
            return true;
        }

        // 跟随按钮（切换开/关，服务端落账并互斥清除站岗）
        // 无业的职业下不渲染按钮，点击区也一并失效——
        // 这块区域按职业动态分配，不属于战士专属。
        int followY = host.topPos() + workButtonsTop();
        int guardY = followY + WORK_BTN_H + WORK_BTN_GAP;
        if (clickedProf == ProfessionType.STONEMASON
                && mouseX >= listX && mouseX < listX + listW
                && mouseY >= guardY && mouseY < guardY + WORK_BTN_H) {
            Resident r = this.menu.getResident();
            if (r != null) {
                UiSounds.click();
                MasonDecorationScreen.open(r.getId());
            }
            return true;
        }
        // ---- 工人：设置工坊（三步绑定）+ 切换产物 ----
        //      只吞两个按钮带；按钮区以外的点击（perk 区等）必须放行，
        //      否则 perk 区点击会被这里吞掉（v0.8.1 踩过：工人 perk 点不动）。
        if (workControlsVisible() && mouseX >= listX && mouseX < listX + listW
                && clickedProf == ProfessionType.BOOKKEEPER) {
            int housingY = guardY + WORK_BTN_H + WORK_BTN_GAP;
            if (mouseY >= housingY && mouseY < housingY + WORK_BTN_H) {
                Resident clerk = menu.getResident();
                if (clerk != null) {
                    UiSounds.click();
                    BookkeepingDeskScreen.fromResident(clerk.getId(), BookkeepingDeskScreen.HOUSING);
                }
                return true;
            }
            int half = (listW - WORK_BTN_GAP) / 2;
            boolean right = mouseX >= listX + half + WORK_BTN_GAP;
            boolean first = mouseY >= followY && mouseY < followY + WORK_BTN_H;
            boolean second = mouseY >= guardY && mouseY < guardY + WORK_BTN_H;
            if ((first || second) && (right || mouseX < listX + half)) {
                Resident r = menu.getResident();
                int service = first ? (right ? BookkeepingDeskScreen.PRODUCTION : BookkeepingDeskScreen.STOCK)
                        : (right ? BookkeepingDeskScreen.SQUADS : BookkeepingDeskScreen.ARMORY);
                if (r != null) {
                    UiSounds.click();
                    BookkeepingDeskScreen.fromResident(r.getId(), service);
                }
                return true;
            }
            // 按钮带以外放行
        }

        if (workControlsVisible() && TownProduction.isProducer(clickedProf)) {
            double x = mouseX - host.leftPos(), y = mouseY - host.topPos();
            boolean town = TOWN_MODE.contains(x, y);
            if (town || PERSONAL_MODE.contains(x, y)) {
                Resident r = menu.getResident();
                if (sourceAvailable() && town != r.getArchive().takesTownOrders()) {
                    UiSounds.click();
                    ModNetworking.sendToServer(new com.bmf.bmfstown.network.TownProductionNetwork.Request(
                            r.getId(),"toggle",town ? "town" : "personal",0,0));
                }
                return true;
            }
        }
        if (workControlsVisible() && mouseX >= listX && mouseX < listX + listW
                && TownProduction.isProducer(clickedProf)) {
            Resident r = this.menu.getResident();
            if (r == null) {
                return true;
            }
            if (mouseY >= followY && mouseY < followY + WORK_BTN_H) {
                UiSounds.click();
                ModNetworking.sendToServer(new ModNetworking.WorkerTogglePayload(r.getId()));
                return true;
            }
            if (mouseY >= guardY && mouseY < guardY + WORK_BTN_H) {

                if (r.getArchive().takesTownOrders()) {
                    if (net.minecraft.client.Minecraft.getInstance().player != null) net.minecraft.client.Minecraft.getInstance().player.displayClientMessage(Component.translatable("gui.bmfstown.resident.work.town_orders_hint"), true);
                } else if (mouseX < listX + orderButtonWidth(false)) {
                    UiSounds.click();
                    orders.begin(clickedProf, r);
                }
                return true;
            }
        }
        if (workControlsVisible() && clickedProf == ProfessionType.SCHOLAR) {
            int toggleY = host.topPos() + workButtonsTop();
            int bindX = leftX() + 5;
            int copyX = leftX() + SCHOLAR_MODE_X;
            int copyW = scholarCopyW();
            int writeX = leftX() + scholarWriteX();
            int writeW = scholarWriteW();
            if (mouseX >= bindX && mouseX < bindX + 27
                    && mouseY >= toggleY && mouseY < toggleY + WORK_BTN_H) {
                Resident r = this.menu.getResident();
                if (r != null) {
                    UiSounds.click();
                    BindingScreen.open(r.getId(), true);
                }
                return true;
            }
            if (mouseY >= toggleY && mouseY < toggleY + WORK_BTN_H) {
                if (mouseX >= copyX && mouseX < copyX + copyW) {
                    Resident r = this.menu.getResident();
                    if (r != null) {
                        UiSounds.click();
                        BindingScreen.openCopy(r.getId());
                    }
                    return true;
                }
                if (mouseX >= writeX && mouseX < writeX + writeW) {
                    UiSounds.click();
                    if (currentWorkMode() == com.bmf.bmfstown.entity.WorkMode.COPY.ordinal()) {
                        host.clickMenu(ResidentMenu.BTN_TOGGLE_COPY);
                    }
                    Resident writer=menu.getResident();
                    if(writer!=null)BindingScreen.openWrite(writer.getId());
                    return true;
                }
            }
        }
        // ---- 学者：跟随见习按钮（perk 书卡点时出现）→ 打开对口选人列表 ----
        var practiceBook = stalledPracticeBook();
        if (practiceBook != null && mouseX >= leftX() + practiceButtonX() && mouseX < listX + listW
                && mouseY >= guardY && mouseY < guardY + WORK_BTN_H) {
            Resident r = this.menu.getResident();
            if (r != null && minecraft != null) {
                UiSounds.click();
                host.switchAfterClosingContainer(() -> minecraft.setScreen(
                        new PracticeSelectScreen(r.getId(), practiceBook.perkId(), host.returnPoint()).manuscript(menu.getSlot(ResidentMenu.WIP_SLOT_INDEX).getItem().getHoverName().getString())));
            }
            return true;
        }
        // ---- 学者的书稿交互已升级为真槽位（ResidentMenu.WipSlot）：
        //      光标拿起/放回/Shift 搬运全走 vanilla，这里不再拦截 ----
        // ---- 战士：跟随 / 站岗 ----
        if (workControlsVisible() && clickedProf == ProfessionType.WARRIOR
                && mouseX >= listX && mouseX < listX + listW) {
            if (mouseY >= followY && mouseY < followY + WORK_BTN_H) {
                // 走自定义包（与站岗同链路），菜单按钮协议留作兜底
                Resident r = this.menu.getResident();
                if (r != null) {
                    if (mouseX < listX+(listW-WORK_BTN_GAP)/2) {
                        UiSounds.click();
                        host.clickMenu(ResidentMenu.BTN_FREE_PATROL);
                    } else if (mouseX >= listX + (listW-WORK_BTN_GAP)/2 + WORK_BTN_GAP) {
                        UiSounds.click();
                        ModNetworking.sendToServer(new ModNetworking.WorkFollowPayload(r.getId()));
                    }
                }
                return true;
            }
            // 站岗按钮（左半）：关界面 → 客户端进入红色预览，右键确认/Shift 取消
            int halfW = (listW - WORK_BTN_GAP) / 2;
            int weaponX = listX + halfW + WORK_BTN_GAP;
            if (mouseY >= guardY && mouseY < guardY + WORK_BTN_H
                    && mouseX >= listX && mouseX < listX + halfW) {
                Resident r = this.menu.getResident();
                if (r != null && r.isWarrior()) {
                    UiSounds.click();
                    host.clickMenu(ResidentMenu.BTN_GUARD_POST);
                    if (minecraft != null) {
                        host.closeContainerBeforeSwitch();
                        minecraft.setScreen(null);
                    }
                    GuardPostClient.startPick(r.getId());
                }
                return true; // 非战士点也吞掉（服务端会给提示）
            }
            // 武器偏好循环按钮（右半，决策 #49）：走自定义包（跟随同款已验证链路）
            // ——菜单按钮协议两轮实测"点了没反应"，2026-11-16 收编到自定义链路
            if (mouseY >= guardY && mouseY < guardY + WORK_BTN_H
                    && mouseX >= weaponX && mouseX < weaponX + halfW) {
                Resident r = this.menu.getResident();
                if (r != null) {
                    UiSounds.click();
                    ModNetworking.sendToServer(new ModNetworking.WeaponPrefPayload(r.getId()));
                }
                return true;
            }
        }

        if (perks.click(mouseX, mouseY)) return true;

        // 上板其余区域是死区（下面躺着被隐藏的格子）——
        // 例外：学者写作/抄写槽是真槽位，点击必须放行给 vanilla 处理
        // （拿起/放回/Shift 搬运都在 super.mouseClicked 里分发）
        // Real mounted scholar slots are passed through to AbstractContainerScreen.
        return false;
    }

    @Override
    boolean scroll(double mouseX, double mouseY, double scrollY) {
        if (orders.open()) {
            orders.scroll(mouseX, mouseY, scrollY);
            return true;
        }
        if (perks.scroll(mouseX, mouseY, scrollY)) return true;
        if(mouseX < leftX() || mouseX >= leftX()+imageWidth || mouseY < host.topPos()+workRowTop() || mouseY >= host.topPos()+workListBottom()) return false;
        int max = Math.max(0, selectableProfessions().size() - VISIBLE_PROF_ROWS);
        this.workScroll = Mth.clamp(this.workScroll - (int) Math.signum(scrollY), 0, max);
        return true;
    }

}
