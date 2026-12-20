package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.client.ui.UiStyle;
import com.bmf.bmfstown.network.ModNetworking;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * 酒吧菜单板 UI（#86 升格，2026-11-21 拍板）。两段弹层（常规商店 UI 共识：
 * 列表页 + "+ 添加"选择页 + 阶梯步进设量）：
 * <ul>
 *   <li><b>段一·总览</b>：菜单逐行（图标+酒名+存量/目标+−5/−1/+1/+5+移除；
 *       闭包豁免项=只读暗行"豁免·按需"标签）；底部 添加酒品/清空(二次确认)/完成；</li>
 *   <li><b>段二·添加</b>：{@code #bmfstown:tavern_drinks} 全成员网格，点选回段一
 *       （默认目标 4，重复添加=改量合并）；</li>
 * </ul>
 * 每次操作立即发包（C2S 编辑→服务端落账→回快照刷新，无"暂存+确认"两段提交）。
 * 只读模式（非城镇成员）：所有编辑钮隐藏。数据源 {@link ClientTavernMenu}。
 */
public class TavernMenuScreen extends Screen {

    private static final int W = 292;
    private static final int ROW_H = 21;
    private static final int VISIBLE_ROWS = 7;
    private static final int H = 26 + ROW_H * VISIBLE_ROWS + 39;
    private static final int[] STEPS = {-5, -1, 1, 5};
    private static final TagKey<Item> DRINKS_TAG = TagKey.create(BuiltInRegistries.ITEM.key(),
            ResourceLocation.fromNamespaceAndPath("bmfstown", "tavern_drinks"));

    private boolean picking;
    private int menuScroll;
    private int drinkScroll;
    private boolean confirmClear;
    private List<Item> choices = List.of();
    private List<ClientTavernMenu.Entry> menu = List.of();

    public TavernMenuScreen() {
        super(Component.translatable("gui.bmfstown.menu_board.title"));
    }

    private static Component label(String key) {
        return Component.translatable("gui.bmfstown.menu_board." + key);
    }

    private int left() { return (width - W) / 2; }
    private int top() { return (height - H) / 2; }
    private int rowY(int index) { return top() + 26 + index * ROW_H; }
    private int scroll() { return picking ? drinkScroll : menuScroll; }
    private int size() { return picking ? choices.size() : menu.size(); }
    private int maxScroll() { return Math.max(0, size() - VISIBLE_ROWS); }

    @Override
    protected void init() {
        ClientTavernMenu.setRefreshListener(this::refresh);
        menu = ClientTavernMenu.entries();
        if (!ClientTavernMenu.editable()) picking = false;
        choices = picking ? drinks() : List.of();
        menuScroll = Math.clamp(menuScroll, 0, Math.max(0, menu.size() - VISIBLE_ROWS));
        if (picking) drinkScroll = Math.clamp(drinkScroll, 0, Math.max(0, choices.size() - VISIBLE_ROWS));
        int x = left() + 9, bottom = top() + H - 30;
        for (int i = 0; i < VISIBLE_ROWS && i + scroll() < size(); i++) {
            int idx = i + scroll(), y = rowY(i);
            if (picking) {
                Item item = choices.get(idx);
                var text = item.getDefaultInstance().getHoverName();
                button(x + 21, y, W - 43, 19, text, () -> {
                    send(0, BuiltInRegistries.ITEM.getKey(item).toString(), 4);
                    pick(false);
                }).setTooltip(Tooltip.create(text));
            } else if (ClientTavernMenu.editable()) {
                var entry = menu.get(idx);
                if (entry.exempt()) continue;
                for (int n = 0; n < STEPS.length; n++) {
                    int step = STEPS[n];
                    int target = Math.clamp(entry.target() + step, 1, 32);
                    Button change = button(x + 161 + n * 22, y, 21, 19,
                            Component.literal((step > 0 ? "+" : "") + step), () -> send(0, entry.itemId(), target));
                    change.active = target != entry.target();
                }
                button(x + 253, y, 19, 19, Component.literal("×"), () -> send(1, entry.itemId(), 0))
                        .setTooltip(Tooltip.create(Component.translatable("selectWorld.delete")));
            }
        }
        if (picking) {
            button(width / 2 - 55, bottom, 110, 20, label("back"), () -> pick(false));
        } else {
            if (ClientTavernMenu.editable()) {
                button(x, bottom, 83, 20, label("add"), () -> pick(true));
                button(x + 87, bottom, 106, 20, label(confirmClear ? "confirm_clear" : "clear"), () -> {
                    if (confirmClear) send(2, "", 0);
                    else confirmClear = true;
                    rebuildWidgets();
                }).active = !menu.isEmpty();
            }
            button(x + 198, bottom, 76, 20, label("done"), this::onClose);
        }
    }

    private Button button(int x, int y, int w, int h, Component text, Runnable action) {
        return addRenderableWidget(Button.builder(text, b -> action.run()).bounds(x, y, w, h).build());
    }

    private List<Item> drinks() {
        var items = new ArrayList<Item>();
        BuiltInRegistries.ITEM.getTag(DRINKS_TAG).ifPresent(set -> set.forEach(item -> items.add(item.value())));
        return items;
    }

    @Override public void onClose() {
        if (confirmClear) refresh();
        else if (picking) pick(false);
        else super.onClose();
    }

    private void pick(boolean value) {
        picking = value;
        confirmClear = false;
        rebuildWidgets();
    }

    private void refresh() {
        confirmClear = false;
        rebuildWidgets();
    }

    private void send(int action, String id, int target) {
        if (minecraft.screen != this || !ClientTavernMenu.editable()) return;
        confirmClear = false;
        ModNetworking.sendToServer(new ModNetworking.TavernMenuEditPayload(
                action, id, target, ClientTavernMenu.boardPos()));
    }

    @Override
    public void renderBackground(GuiGraphics gfx, int mx, int my, float tick) {
        super.renderBackground(gfx, mx, my, tick);
        int x = left() + 9;
        UiStyle.frame(gfx, left(), top(), W, H);
        var heading = picking ? label("add") : title;
        gfx.drawString(font, heading, (width - font.width(heading)) / 2, top() + 10, UiStyle.TITLE, false);
        UiStyle.rule(gfx, x, top() + 22, W - 18);
        UiStyle.rule(gfx, x, top() + H - 35, W - 18);
        if (size() == 0) {
            int y = height / 2 - 12;
            for (var line : font.split(label(picking ? "no_drinks" : "empty"), W - 36)) {
                gfx.drawString(font, line, (width - font.width(line)) / 2, y, UiStyle.INK_MUTED, false);
                y += 12;
            }
        }
        if (!ClientTavernMenu.editable())
            gfx.drawString(font, label("not_editable"), x + 2, top() + H - 24, UiStyle.INK_MUTED, false);
        for (int i = 0; i < VISIBLE_ROWS && i + scroll() < size(); i++) {
            int idx = i + scroll(), y = rowY(i);
            UiStyle.well(gfx, x, y, 18, 18);
            if (picking) {
                gfx.renderItem(new ItemStack(choices.get(idx)), x + 1, y + 1);
                continue;
            }
            var entry = menu.get(idx);
            var id = ResourceLocation.tryParse(entry.itemId());
            if (id == null) continue;
            var stack = new ItemStack(BuiltInRegistries.ITEM.get(id));
            gfx.renderItem(stack, x + 1, y + 1);
            var name = stack.getHoverName();
            boolean hover = mx >= x && mx < x + 159 && my >= y && my < y + 19;
            if (hover) UiStyle.row(gfx, x + 20, y, 139, 19, true, false);
            String stock = entry.stock() + "/" + entry.target();
            int end = x + 156 - font.width(stock);
            String text = font.plainSubstrByWidth(name.getString(), Math.max(1, end - x - 28));
            gfx.drawString(font, text, x + 23, y + 5, UiStyle.INK, false);
            gfx.drawString(font, stock, end, y + 5,
                    entry.stock() >= entry.target() ? 0xff28542b : 0xff793b21, false);
            if (entry.exempt()) gfx.drawString(font, label("exempt"), x + 164, y + 5, UiStyle.INK_MUTED, false);
            if (hover) setTooltipForNextRenderPass(name);
        }
        if (maxScroll() > 0) {
            int track = VISIBLE_ROWS * ROW_H;
            int thumb = Math.max(9, track * VISIBLE_ROWS / size());
            int y = rowY(0) + (track - thumb) * scroll() / maxScroll();
            gfx.fill(left() + W - 8, rowY(0), left() + W - 6, rowY(VISIBLE_ROWS), 0xffc7b899);
            gfx.fill(left() + W - 8, y, left() + W - 6, y + thumb, 0xff795b34);
        }
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double dx, double dy) {
        if (mx < left() || mx >= left() + W || my < rowY(0) || my >= rowY(VISIBLE_ROWS))
            return super.mouseScrolled(mx, my, dx, dy);
        int next = Math.clamp(scroll() - (int) Math.signum(dy), 0, maxScroll());
        if (next != scroll()) {
            if (picking) drinkScroll = next;
            else menuScroll = next;
            refresh();
        }
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        boolean inventory = UiNavigation.inventoryKey(minecraft, key, scan);
        if (key == GLFW.GLFW_KEY_ESCAPE || inventory) {
            onClose();
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public void removed() {
        ClientTavernMenu.setRefreshListener(null);
        super.removed();
    }

    @Override public boolean isPauseScreen() { return false; }
}
