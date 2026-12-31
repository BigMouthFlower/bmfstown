package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiScroll;
import com.bmf.bmfstown.client.ui.UiTheme;
import com.bmf.bmfstown.client.ui.RegisterArt;
import com.bmf.bmfstown.client.ui.JournalArt;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import static com.bmf.bmfstown.client.ui.UiTheme.CHARCOAL;
import static com.bmf.bmfstown.client.ui.UiTheme.INVENTORY;

/** Shared by personal orders and town orders. Never retains a closed resident container. */
final class FireworkOrderEditor {
    private final boolean register;
    private final UiTheme paper, list;
    FireworkOrderEditor() { this(false); }
    FireworkOrderEditor(boolean register) {
        this.register = register;
        this.paper = register ? UiTheme.PAPER : INVENTORY;
        this.list = register ? UiTheme.PAPER : CHARCOAL;
    }

    private final Font font = Minecraft.getInstance().font;
    private float panelScale = 1;
    private int leftPos, topPos, width, height;

    void place(int x, int y, int width, int height, float scale) {
        this.leftPos = x;
        this.topPos = y;
        this.width = width;
        this.height = height;
        this.panelScale = scale;
    }

    boolean open() { return fwPickerOpen; }
    void dismiss() { fwPickerOpen = false; }
    boolean back() {
        if (fwStage == 1) fwStage = 0;
        else dismiss();
        return open();
    }

    void begin(String selected) {
        this.fwStage = 0;
        this.fwScroll = 0;
        this.fwStars.clear();
        var previous = com.bmf.bmfstown.fireworks.FireworksCatalog.parse(selected);
        this.fwGunpowder = previous == null ? 1 : previous.gunpowder();
        if (previous != null) {
            this.fwStars.addAll(previous.stars());
        }
        this.fwPickerOpen = true;
    }

    void renderStandalone(GuiGraphics gfx, int mouseX, int mouseY, int width, int height) {
        this.width = width;
        this.height = height;
        gfx.pose().pushPose();
        gfx.pose().translate(this.leftPos, this.topPos, 200);
        renderFireworksPicker(gfx, mouseX, mouseY);
        gfx.pose().popPose();
    }

    boolean click(double mouseX, double mouseY, java.util.function.Consumer<String> accept) {
        clickFireworksPicker(mouseX, mouseY, () -> {
            String key = fwDraftKey();
            if (com.bmf.bmfstown.fireworks.FireworksCatalog.parse(key) != null) {
                accept.accept(key);
                this.fwPickerOpen = false;
            }
        });
        return this.fwPickerOpen;
    }

    void scroll(double delta) {
        if (this.fwStage == 0) {
            int maxScroll = Math.max(0, this.fwStars.size() - FW_VIS_STAR_ROWS);
            this.fwScroll = Mth.clamp(this.fwScroll - (int) Math.signum(delta), 0, maxScroll);
        }
    }

    private boolean fwPickerOpen;
    /** 展开态两段：0 = 订单概览（火药档位+星列表），1 = 加星（形状/主色/渐变/修饰）。 */
    private int fwStage;
    /** 火药档位 1~3（= 飞行时长；星位可用 8−n）。 */
    private int fwGunpowder = 1;
    /** 星列表（Screen 客户端暂存；提交时编码成订单键一次性发包）。 */
    private final java.util.List<com.bmf.bmfstown.fireworks.FireworksCatalog.StarSpec> fwStars
            = new java.util.ArrayList<>();
    /** 星列表滚动行（固定显示 3 行）。 */
    private int fwScroll;
    // 加星草稿（段二）
    private int fwShape;
    /** 主色多选（原版星配方多染料全进主色 colors；上限=8−形状物−钻石−荧石）。 */
    private final java.util.LinkedHashSet<Integer> fwColors = new java.util.LinkedHashSet<>();
    private final java.util.LinkedHashSet<Integer> fwFades = new java.util.LinkedHashSet<>();
    private boolean fwTrail;
    private boolean fwTwinkle;

    /** 主色上限（原版星配方格子账）：8 − 形状物 − 轨迹钻石 − 闪烁荧石。 */
    private int fwMaxColors() {
        int cap = 8;
        if (this.fwShape != 0) {
            cap--;
        }
        if (this.fwTrail) {
            cap--;
        }
        if (this.fwTwinkle) {
            cap--;
        }
        return cap;
    }

    /** 上限缩水时（切形状/开修饰）裁掉最早选的主色，保持 ≤ 格子账。 */
    private void fwTrimColors() {
        while (this.fwColors.size() > fwMaxColors()) {
            this.fwColors.remove(this.fwColors.iterator().next());
        }
    }

    /** 草稿 → 订单键（材料预估与提交共用）。 */
    private String fwDraftKey() {
        var order = new com.bmf.bmfstown.fireworks.FireworksCatalog.FwOrder(
                this.fwGunpowder, List.copyOf(this.fwStars));
        return order.encode();
    }

    /** 星摘要行（形状名+主色名+渐变数+修饰）。 */
    private String fwStarSummary(com.bmf.bmfstown.fireworks.FireworksCatalog.StarSpec star) {
        StringBuilder sb = new StringBuilder();
        sb.append(I18n.get("gui.bmfstown.resident.work.fw_shape_" + star.shape().ordinal()));
        var dyes = net.minecraft.world.item.DyeColor.values();
        sb.append('·');
        for (int i = 0; i < star.colors().length; i++) {
            var dyeStack = new net.minecraft.world.item.ItemStack(
                    net.minecraft.world.item.DyeItem.byColor(dyes[star.colors()[i]]));
            String dyeName = net.minecraft.world.item.DyeItem.byColor(dyes[star.colors()[i]])
                    .getName(dyeStack).getString();
            // 摘要行求短：去掉染料名尾缀（zh"黄色染料"→"黄色"，en"Yellow Dye"→"Yellow"）
            sb.append(dyeName.replace("染料", "").replace(" Dye", ""));
            if (i < star.colors().length - 1) {
                sb.append('+');
            }
        }
        if (star.fades().length > 0) {
            sb.append('·').append(I18n.get("gui.bmfstown.resident.work.fw_fade_short",
                    star.fades().length));
        }
        if (star.trail()) {
            sb.append('·').append(I18n.get("gui.bmfstown.resident.work.fw_mod_trail"));
        }
        if (star.twinkle()) {
            sb.append('·').append(I18n.get("gui.bmfstown.resident.work.fw_mod_twinkle"));
        }
        return sb.toString();
    }

    private static final int FW_VIS_STAR_ROWS = 3;

    private int[] modalRect(int pw, int ph) {
        if (this.panelScale == 1.0F) {
            return new int[]{Math.max(2, (this.width - pw) / 2) - this.leftPos,
                    Math.max(2, (this.height - ph) / 2) - this.topPos, pw, ph};
        }
        int px = Math.round(((this.width - this.leftPos * 2) / this.panelScale - pw) / 2);
        int py = Math.round(((this.height - this.topPos * 2) / this.panelScale - ph) / 2);
        return new int[]{px, py, pw, ph};
    }

    /** 模态遮罩：全屏半透明（在 translate(leftPos, topPos) 相对坐标系里盖满屏幕）。 */
    private void renderModalBackdrop(GuiGraphics gfx) {
        gfx.pose().pushPose();
        restoreScreenPose(gfx);
        gfx.fill(0, 0, this.width, this.height, 0x88000000);
        gfx.pose().popPose();
    }

    /** 转为绝对坐标，由原版 tooltip 定位器负责贴边保护。 */
    private void renderClampedTooltip(GuiGraphics gfx, List<Component> tips, int mx, int my) {
        renderScreenTooltip(gfx, tips, this.leftPos + mx, this.topPos + my);
    }

    /**
     * 按钮内居中画字：先按可用宽截断、再以**截断后的实际宽度**求居中起点。
     * 直接拿原文宽求居中会在文字超宽时把起点算成负偏移、从按钮两侧漏出去。
     */
    private void drawAction(GuiGraphics gfx, int x, int y, int w, int h, boolean hover, String kind) {
        if (register) JournalArt.button(gfx, x, y, w, h, hover, true, kind);
        else paper.button(gfx, x, y, w, h, hover, true);
    }

    private int actionInk(boolean hover) {
        return register ? hover ? 0xffffffff : 0xfffff5d9 : paper.ink();
    }

    private void drawChipText(GuiGraphics gfx, String raw, int boxX, int textY,
            int boxW, int color) {
        String t = this.font.plainSubstrByWidth(raw, boxW - 4);
        gfx.drawString(this.font, t, boxX + (boxW - this.font.width(t)) / 2,
                textY, color, false);
    }

    /** 烟火弹层几何（两段共用）：居中模态，宽度按屏收放（上限 190，短窗自动收窄）。 */
    private int[] fwPickerRect() {
        int ph = this.fwStage == 0 ? 98 : 142;
        return modalRect(Math.min(this.width - 10, 190), ph);
    }

    private void restoreScreenPose(GuiGraphics gfx) {
        gfx.pose().scale(1.0F / this.panelScale, 1.0F / this.panelScale, 1);
        gfx.pose().translate(-this.leftPos, -this.topPos, 0);
    }

    private void renderScreenTooltip(GuiGraphics gfx, List<Component> lines, int absX, int absY) {
        gfx.pose().pushPose();
        restoreScreenPose(gfx);
        gfx.renderComponentTooltip(this.font, lines,
                this.leftPos + Math.round((absX - this.leftPos) * this.panelScale),
                this.topPos + Math.round((absY - this.topPos) * this.panelScale));
        gfx.pose().popPose();
    }

    private void drawFittedInfoText(GuiGraphics gfx, String text, int x, int y, int width, int color) {
        int measured = this.font.width(text);
        if (measured <= width) {
            gfx.drawString(this.font, text, x, y, color, false);
            return;
        }
        if (register) {
            String fitted = this.font.plainSubstrByWidth(text, Math.max(1, width - this.font.width("…"))) + "…";
            gfx.drawString(this.font, fitted, x, y, color, false);
            return;
        }
        float scale = (float) width / measured;
        gfx.pose().pushPose();
        gfx.pose().translate(x, y + this.font.lineHeight * (1 - scale) / 2, 0);
        gfx.pose().scale(scale, scale, 1);
        gfx.drawString(this.font, text, 0, 0, color, false);
        gfx.pose().popPose();
    }

    private void drawCenteredInPanel(GuiGraphics gfx, String text, int x, int w, int y, int color) {
        int available = Math.max(2, w - 4);
        drawFittedInfoText(gfx, text, x + Math.max(2, (w - font.width(text)) / 2), y, available, color);
    }

    void renderFireworksPicker(GuiGraphics gfx, int mouseX, int mouseY) {
        int[] r = this.fwPickerRect();
        int px = r[0];
        int py = r[1];
        int pw = r[2];
        int ph = r[3];
        renderModalBackdrop(gfx);
        if (register) RegisterArt.frame(gfx, "hammer", px - 20, py - 10, pw + 38, ph + 25);
        else paper.frame(gfx, px - 3, py - 3, pw + 6, ph + 6);
        String title = I18n.get(this.fwStage == 0
                ? "gui.bmfstown.resident.work.fw_picker_title"
                : "gui.bmfstown.resident.work.fw_stage_add");
        drawCenteredInPanel(gfx, title, px, pw, py + 3, paper.ink());
        int mx = mouseX - this.leftPos;
        int my = mouseY - this.topPos;
        if (this.fwStage == 0) {
            renderFireworksStage1(gfx, px, py, pw, ph, mx, my);
        } else {
            renderFireworksStage2(gfx, px, py, pw, ph, mx, my);
        }
    }

    private void renderFireworksStage1(GuiGraphics gfx, int px, int py, int pw, int ph,
            int mx, int my) {
        // ---- 火药档位 chips（1/2/3；飞行时长与星位上限走悬停提示，不塞进按钮） ----
        List<Component> powderTip = null;
        int chipW = (pw - 8 - 8) / 3;
        for (int c = 0; c < 3; c++) {
            int n = c + 1;
            int chipX = px + 4 + c * (chipW + 2);
            boolean sel = this.fwGunpowder == n;
            boolean hov = mx >= chipX && mx < chipX + chipW && my >= py + 15 && my < py + 27;
            ResidentWorkPage.drawOption(gfx, chipX, py + 15, chipW, 12, hov, sel);
            drawChipText(gfx, I18n.get(
                    "gui.bmfstown.resident.work.fw_chip_powder", n), chipX, py + 18,
                    chipW, ResidentWorkPage.optionInk(sel));
            if (hov) {
                powderTip = List.of(Component.translatable(
                        "gui.bmfstown.resident.work.fw_chip_powder_tip", n, 8 - n));
            }
        }
        // ---- 星列表（摘要行 + 删/复制；固定 3 行 + 滚动） ----
        int rowY0 = py + 31;
        int rowH = 12;
        int delW = 20;
        int rowTextW = pw - 12 - 2 * (delW + 2);
        list.well(gfx, px + 2, rowY0 - 2, pw - 2, FW_VIS_STAR_ROWS * rowH + 4);
        if (this.fwStars.isEmpty()) {
            gfx.drawString(this.font, I18n.get("gui.bmfstown.resident.work.fw_no_star"),
                    px + 6, rowY0 + 13, list.muted(), false);
        }
        int first = this.fwScroll;
        for (int v = 0; v < FW_VIS_STAR_ROWS; v++) {
            int i = first + v;
            if (i >= this.fwStars.size()) {
                break;
            }
            var star = this.fwStars.get(i);
            int rowY = rowY0 + v * rowH;
            boolean rowHov = mx >= px + 4 && mx < px + pw - 4 - 2 * (delW + 2)
                    && my >= rowY && my < rowY + rowH;
            list.row(gfx, px + 4, rowY, rowTextW + 4, rowH, rowHov, false);
            gfx.drawString(this.font, this.font.plainSubstrByWidth(
                    fwStarSummary(star), rowTextW), px + 8, rowY + 2, list.ink(), false);
            // [删] [复]
            for (int b = 0; b < 2; b++) {
                int bx = px + pw - 4 - (2 - b) * (delW + 2) + 2;
                boolean hov = mx >= bx && mx < bx + delW && my >= rowY && my < rowY + rowH;
                drawAction(gfx, bx, rowY, delW, rowH, hov, b == 0 ? "danger" : "plain");
                String bl = I18n.get(b == 0
                        ? "gui.bmfstown.resident.work.fw_btn_delete"
                        : "gui.bmfstown.resident.work.fw_btn_copy");
                drawChipText(gfx, bl, bx, rowY + 2, delW, actionInk(hov));
            }
        }
        // 滚动条（星 >3 行才画）
        int maxScroll = Math.max(0, this.fwStars.size() - FW_VIS_STAR_ROWS);
        if (maxScroll > 0) {
            list.scroll(gfx, px + pw - 4, 3, UiScroll.of(rowY0, FW_VIS_STAR_ROWS * rowH,
                    FW_VIS_STAR_ROWS, fwStars.size(), fwScroll));
        }
        // ---- 按钮行：+添加星 / 提交订单 / 取消 ----
        int btnY = py + 71;
        int btnW = (pw - 8 - 4) / 3;
        String[] labels = {I18n.get("gui.bmfstown.resident.work.fw_btn_addstar"),
                I18n.get("gui.bmfstown.resident.work.fw_btn_submit"),
                I18n.get("gui.bmfstown.resident.work.fw_btn_cancel")};
        for (int b = 0; b < 3; b++) {
            int bx = px + 4 + b * (btnW + 2);
            boolean hov = mx >= bx && mx < bx + btnW && my >= btnY && my < btnY + 14;
            drawAction(gfx, bx, btnY, btnW, 14, hov, b == 1 ? "main" : "plain");
            gfx.drawString(this.font,
                    this.font.plainSubstrByWidth(labels[b], btnW - 4),
                    bx + (btnW - Math.min(this.font.width(labels[b]), btnW - 4)) / 2,
                    btnY + 3, actionInk(hov), false);
        }
        // ---- 材料预估行（放不下补"…"，悬停看明细；缺料标红不阻塞——补料即下单） ----
        String key = fwDraftKey();
        var lines = com.bmf.bmfstown.fireworks.FireworksCatalog.materialLines(key);
        String matText = lines.isEmpty()
                ? I18n.get("gui.bmfstown.resident.work.fw_material_none")
                : I18n.get("gui.bmfstown.resident.work.fw_material_line",
                        String.join(" ", lines));
        int matY = py + 86;
        boolean matHov = mx >= px + 4 && mx < px + pw - 4 && my >= matY && my < matY + 11;
        // 装不下一行时显式补"…"——让玩家知道材料没列全，悬停有明细
        boolean matTrunc = this.font.width(matText) > pw - 8;
        String matShown = matTrunc
                ? this.font.plainSubstrByWidth(matText, pw - 8 - this.font.width("…")) + "…"
                : matText;
        gfx.drawString(this.font, matShown,
                px + 4, matY + 1, matHov ? paper.notice() : paper.muted(), false);
        if (matHov && !lines.isEmpty()) {
            var tooltips = new ArrayList<Component>();
            tooltips.add(Component.translatable("gui.bmfstown.resident.work.fw_material_title"));
            for (String line : lines) {
                tooltips.add(Component.literal(" " + line));
            }
            renderClampedTooltip(gfx, tooltips, mx, my);
        }
        // 火药档位悬停提示（最后画，避免被星行/按钮覆盖）
        if (powderTip != null) {
            renderClampedTooltip(gfx, powderTip, mx, my);
        }
    }

    private void renderFireworksStage2(GuiGraphics gfx, int px, int py, int pw, int ph,
            int mx, int my) {
        var dyeColors = net.minecraft.world.item.DyeColor.values();
        // ---- 形状 5 chips ----
        int chipW = (pw - 8 - 8) / 5;
        for (int c = 0; c < 5; c++) {
            int chipX = px + 4 + c * (chipW + 2);
            boolean sel = this.fwShape == c;
            boolean hov = mx >= chipX && mx < chipX + chipW && my >= py + 15 && my < py + 27;
            ResidentWorkPage.drawOption(gfx, chipX, py + 15, chipW, 12, hov, sel);
            String t = I18n.get("gui.bmfstown.resident.work.fw_shape_" + c);
            drawChipText(gfx, t, chipX, py + 18, chipW,
                    ResidentWorkPage.optionInk(sel));
        }
        // ---- 主色 16 色板（2 行 × 8；多选 ≤格子账上限，悬停即选） ----
        int cell = 13;
        int pitch = 16;
        int cols = 8;
        int boardW = cols * pitch;
        int boardX = px + (pw - boardW) / 2;
        for (int i = 0; i < 16; i++) {
            int cxx = boardX + (i % cols) * pitch;
            int cyy = py + 30 + (i / cols) * pitch;
            boolean hov = mx >= cxx && mx < cxx + cell && my >= cyy && my < cyy + cell;
            int argb = 0xFF000000 | dyeColors[i].getFireworkColor();
            gfx.fill(cxx, cyy, cxx + cell, cyy + cell, argb);
            if (this.fwColors.contains(i)) {
                gfx.fill(cxx, cyy, cxx + cell, cyy + 1, 0xFFFFFFFF);
                gfx.fill(cxx, cyy + cell - 1, cxx + cell, cyy + cell, 0xFFFFFFFF);
                gfx.fill(cxx, cyy, cxx + 1, cyy + cell, 0xFFFFFFFF);
                gfx.fill(cxx + cell - 1, cyy, cxx + cell, cyy + cell, 0xFFFFFFFF);
            } else if (hov) {
                gfx.fill(cxx, cyy, cxx + cell, cyy + 1, 0xFF555555);
                gfx.fill(cxx, cyy + cell - 1, cxx + cell, cyy + cell, 0xFF555555);
            }
        }
        // 主色计数贴板右上（格子账上限随形状/修饰联动，如 5/7）
        String colorCount = this.fwColors.size() + "/" + fwMaxColors();
        gfx.drawString(this.font, colorCount,
                boardX + boardW + 4, py + 31, paper.muted(), false);
        // ---- 渐变 16 色板（多选 ≤8；高亮已选；[清空] 一键清空） ----
        gfx.drawString(this.font,
                I18n.get("gui.bmfstown.resident.work.fw_fade_label",
                        this.fwFades.size()),
                px + 4, py + 65, paper.muted(), false);
        int clearX = px + pw - 30;
        boolean clearHov = mx >= clearX && mx < clearX + 26 && my >= py + 64 && my < py + 76;
        drawAction(gfx, clearX, py + 64, 26, 12, clearHov, "plain");
        drawChipText(gfx, I18n.get("gui.bmfstown.resident.work.fw_fade_clear"),
                clearX, py + 66, 26, actionInk(clearHov));
        for (int i = 0; i < 16; i++) {
            int cxx = boardX + (i % cols) * pitch;
            int cyy = py + 77 + (i / cols) * pitch;
            boolean hov = mx >= cxx && mx < cxx + cell && my >= cyy && my < cyy + cell;
            int argb = 0xFF000000 | dyeColors[i].getFireworkColor();
            gfx.fill(cxx, cyy, cxx + cell, cyy + cell, argb);
            if (this.fwFades.contains(i)) {
                gfx.fill(cxx, cyy, cxx + cell, cyy + 1, 0xFFFFFFFF);
                gfx.fill(cxx, cyy + cell - 1, cxx + cell, cyy + cell, 0xFFFFFFFF);
                gfx.fill(cxx, cyy, cxx + 1, cyy + cell, 0xFFFFFFFF);
                gfx.fill(cxx + cell - 1, cyy, cxx + cell, cyy + cell, 0xFFFFFFFF);
            } else if (hov) {
                gfx.fill(cxx, cyy, cxx + cell, cyy + 1, 0xFF555555);
                gfx.fill(cxx, cyy + cell - 1, cxx + cell, cyy + cell, 0xFF555555);
            }
        }
        // ---- 修饰 chips（轨迹/闪烁，各 0~1 开关） ----
        int modY = py + 111;
        int modW = (pw - 8 - 4) / 2;
        String[] modLabels = {I18n.get("gui.bmfstown.resident.work.fw_mod_trail"),
                I18n.get("gui.bmfstown.resident.work.fw_mod_twinkle")};
        boolean[] modVals = {this.fwTrail, this.fwTwinkle};
        for (int b = 0; b < 2; b++) {
            int bx = px + 4 + b * (modW + 2);
            boolean hov = mx >= bx && mx < bx + modW && my >= modY && my < modY + 13;
            ResidentWorkPage.drawOption(gfx, bx, modY, modW, 13, hov, modVals[b]);
            com.bmf.bmfstown.client.ui.UiTheme.checkBox(gfx, bx + 2, modY + 1, modVals[b]);
            drawChipText(gfx, modLabels[b], bx + 13, modY + 3, modW - 13, ResidentWorkPage.optionInk(modVals[b]));
        }
        // ---- 按钮行：确认加星 / 取消 ----
        int btnY = py + 125;
        int btnW = (pw - 8 - 4) / 2;
        String[] btnLabels = {I18n.get("gui.bmfstown.resident.work.fw_btn_confirm"),
                I18n.get("gui.bmfstown.resident.work.fw_btn_cancel")};
        for (int b = 0; b < 2; b++) {
            int bx = px + 4 + b * (btnW + 2);
            boolean hov = mx >= bx && mx < bx + btnW && my >= btnY && my < btnY + 14;
            drawAction(gfx, bx, btnY, btnW, 14, hov, b == 0 ? "main" : "plain");
            gfx.drawString(this.font,
                    this.font.plainSubstrByWidth(btnLabels[b], btnW - 4),
                    bx + (btnW - Math.min(this.font.width(btnLabels[b]), btnW - 4)) / 2,
                    btnY + 3, actionInk(hov), false);
        }
    }

    /**
     * 弹层点击（工作页 mouseClicked 前置调用；返回 true = 已吞）。
     * 段一：火药档位 / 星删除复制 / 三按钮；段二：形状 / 主色 / 渐变 / 修饰 / 确认取消。
     */
    private boolean clickFireworksPicker(double mouseX, double mouseY, Runnable submit) {
        int[] r = this.fwPickerRect();
        int px = r[0];
        int py = r[1];
        int pw = r[2];
        int mx = (int) mouseX - this.leftPos;
        int my = (int) mouseY - this.topPos;
        if (mx < px || mx >= px + pw || my < py || my >= py + r[3]) {
            this.fwPickerOpen = false; // 点弹层外：收起
            return true;
        }
        int boardX = px + (pw - 8 * 16) / 2;
        int boardW = 8 * 16;
        if (this.fwStage == 0) {
            // 火药档位
            int chipW = (pw - 8 - 8) / 3;
            if (my >= py + 15 && my < py + 27) {
                for (int c = 0; c < 3; c++) {
                    int chipX = px + 4 + c * (chipW + 2);
                    if (mx >= chipX && mx < chipX + chipW) {
                        this.fwGunpowder = c + 1;
                        return true;
                    }
                }
                return true;
            }
            // 星行（删/复制）
            int rowY0 = py + 31;
            int delW = 20;
            if (my >= rowY0 && my < rowY0 + FW_VIS_STAR_ROWS * 12
                    && mx >= px + 4 && mx < px + pw - 2) {
                int v = (my - rowY0) / 12;
                int i = this.fwScroll + v;
                if (i < this.fwStars.size()) {
                    int delZoneX = px + pw - 4 - 2 * (delW + 2) + 2;
                    if (mx >= delZoneX && mx < delZoneX + 2 * (delW + 2)) {
                        int b = mx >= delZoneX + delW + 2 ? 1 : 0;
                        if (b == 0) {
                            this.fwStars.remove(i);
                        } else {
                            this.fwStars.add(i + 1, this.fwStars.get(i));
                        }
                        int maxScroll = Math.max(0, this.fwStars.size() - FW_VIS_STAR_ROWS);
                        this.fwScroll = Mth.clamp(this.fwScroll, 0, maxScroll);
                        return true;
                    }
                }
                return true;
            }
            // 按钮行
            int btnY = py + 71;
            if (my >= btnY && my < btnY + 14) {
                int btnW = (pw - 8 - 4) / 3;
                for (int b = 0; b < 3; b++) {
                    int bx = px + 4 + b * (btnW + 2);
                    if (mx >= bx && mx < bx + btnW) {
                        if (b == 0) {
                            // +烟火之星 → 段二（草稿重置）
                            this.fwStage = 1;
                            this.fwShape = 0;
                            this.fwColors.clear();
                            this.fwFades.clear();
                            this.fwTrail = false;
                            this.fwTwinkle = false;
                        } else if (b == 1) {
                            submit.run();
                        } else {
                            this.fwPickerOpen = false;
                        }
                        return true;
                    }
                }
                return true;
            }
            return true; // 弹层内其他区域吞掉
        }
        // ---- 段二 ----
        if (my >= py + 15 && my < py + 27) {
            int chipW = (pw - 8 - 8) / 5;
            for (int c = 0; c < 5; c++) {
                int chipX = px + 4 + c * (chipW + 2);
                if (mx >= chipX && mx < chipX + chipW) {
                    this.fwShape = c;
                    fwTrimColors(); // 形状物占格子 → 主色上限可能缩
                    return true;
                }
            }
            return true;
        }
        // 主色色板（多选切换，≤格子账上限）
        if (my >= py + 30 && my < py + 30 + 2 * 16) {
            int col = (mx - boardX) / 16;
            int row = (my - (py + 30)) / 16;
            if (mx >= boardX && mx < boardX + boardW && col >= 0 && col < 8) {
                int idx = row * 8 + col;
                if (this.fwColors.contains(idx)) {
                    this.fwColors.remove(idx);
                } else if (this.fwColors.size() < fwMaxColors()) {
                    this.fwColors.add(idx);
                }
                return true;
            }
            return true;
        }
        // 渐变清空
        int clearX = px + pw - 30;
        if (mx >= clearX && mx < clearX + 26 && my >= py + 64 && my < py + 76) {
            this.fwFades.clear();
            return true;
        }
        // 渐变色板（多选 ≤8）
        if (my >= py + 77 && my < py + 77 + 2 * 16) {
            int col = (mx - boardX) / 16;
            int row = (my - (py + 77)) / 16;
            if (mx >= boardX && mx < boardX + boardW && col >= 0 && col < 8) {
                int idx = row * 8 + col;
                if (this.fwFades.contains(idx)) {
                    this.fwFades.remove(idx);
                } else if (this.fwFades.size() < 8) {
                    this.fwFades.add(idx);
                }
                return true;
            }
            return true;
        }
        // 修饰 chips
        int modY = py + 111;
        if (my >= modY && my < modY + 13) {
            int modW = (pw - 8 - 4) / 2;
            for (int b = 0; b < 2; b++) {
                int bx = px + 4 + b * (modW + 2);
                if (mx >= bx && mx < bx + modW) {
                    if (b == 0) {
                        this.fwTrail = !this.fwTrail;
                    } else {
                        this.fwTwinkle = !this.fwTwinkle;
                    }
                    fwTrimColors(); // 钻石/荧石占格子 → 主色上限可能缩
                    return true;
                }
            }
            return true;
        }
        // 确认/取消
        int btnY = py + 125;
        if (my >= btnY && my < btnY + 14) {
            int btnW = (pw - 8 - 4) / 2;
            for (int b = 0; b < 2; b++) {
                int bx = px + 4 + b * (btnW + 2);
                if (mx >= bx && mx < bx + btnW) {
                    if (b == 0) {
                        // 确认加星 → 回段一（主色多选按选择顺序进 colors）
                        int[] colors = this.fwColors.stream().mapToInt(Integer::intValue)
                                .toArray();
                        int[] fades = this.fwFades.stream().mapToInt(Integer::intValue)
                                .sorted().toArray();
                        this.fwStars.add(new com.bmf.bmfstown.fireworks.FireworksCatalog.StarSpec(
                                net.minecraft.world.item.component.FireworkExplosion.Shape
                                        .values()[this.fwShape],
                                colors, fades, this.fwTrail, this.fwTwinkle));
                        int maxScroll = Math.max(0,
                                this.fwStars.size() - FW_VIS_STAR_ROWS);
                        this.fwScroll = maxScroll;
                        this.fwStage = 0;
                    } else {
                        this.fwStage = 0;
                    }
                    return true;
                }
            }
            return true;
        }
        return true;
    }

}
