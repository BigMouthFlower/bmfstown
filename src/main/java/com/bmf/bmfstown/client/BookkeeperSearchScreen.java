package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiNavigation;
import static com.bmf.bmfstown.client.ui.UiTheme.INVENTORY;
import com.bmf.bmfstown.network.ModNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * 簿记员"城镇物资"搜索界面（v0.8.1）。
 *
 * <h2>交互（用户定稿：学原版创造模式搜索）</h2>
 * <ul>
 *   <li>顶部文本框：输入后<b>回车</b>过滤一次（物品名子串匹配，忽略大小写）；</li>
 *   <li>下方网格：城镇统计到的所有物品，滚轮滚动；</li>
 *   <li>数量角标按簿记员段位三级精度：生疏/入门 = 只显示物品（有/无）；
 *       熟练/老练 = 数量级（≤10 / &gt;10 / &gt;100 / 1000+）；专家以上 = 精确数字；</li>
 *   <li>点击物品 → 发寻物包 → 关界面 → 簿记员带路（到达后绿粒子 10 秒）。</li>
 * </ul>
 *
 * <p>数据来源：服务端 {@code CensusDataPayload}（打开时整包下发，统计是
 * 低频快照，不做实时推送）。
 */
public class BookkeeperSearchScreen extends Screen implements ResidentReturn.Source {
    private static int token;
    private static int pendingEntity;
    private static ResidentReturn pendingReturn;
    private ResidentReturn parent;
    private BookkeepingDeskScreen desk;
    private String draft = "";
    private boolean editing = true;

    @Override
    public ResidentReturn residentReturn() {
        return parent;
    }

    private static java.lang.ref.WeakReference<Screen> pendingScreen = new java.lang.ref.WeakReference<>(null);

    public static void request(int entityId) {
        Screen source = Minecraft.getInstance().screen;
        pendingScreen = new java.lang.ref.WeakReference<>(source);
        pendingEntity = entityId;
        ModNetworking.sendToServer(new ModNetworking.CensusRequestPayload(entityId, ++token));
    }

    public static boolean accepts(ModNetworking.CensusDataPayload data) {
        Screen source = pendingScreen.get();
        if (source == null || data.token() != token || data.entityId() != pendingEntity
                || Minecraft.getInstance().screen != source) return false;
        // Capture immediately before the network handler closes the old container, not
        // when sending a request that may never receive a response.
        pendingReturn = source instanceof ResidentScreen resident ? resident.returnPoint()
                : source instanceof BookkeeperSearchScreen previous ? previous.parent : null;
        return true;
    }

    /** 网格列数。 */
    private static final int COLS = 9;

    /** 可见行数。 */
    private static final int VISIBLE_ROWS = 5;

    /** 面板尺寸。 */
    private static final int W = COLS * 24 + 20;

    private static final int H = 218;

    /** 一条统计条目。 */
    public record Entry(ItemStack stack, int count) {

        public String itemId() {
            var item = this.stack.getItem();
            return net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item).toString();
        }
    }

    /** 打开入口（网络线程调用）：存数据后切主线程开屏。 */
    public static void openWith(ModNetworking.CensusDataPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            List<Entry> entries = new ArrayList<>();
            for (var e : payload.entries()) {
                var item = com.bmf.bmfstown.entity.profile.WorkshopCrafts.BuiltInItemKey
                        .item(e.item());
                if (!item.getDefaultInstance().isEmpty()) {
                    entries.add(new Entry(new ItemStack(item), e.count()));
                }
            }
            // 按数量降序：常用的排前面
            entries.sort((a, b) -> Integer.compare(b.count(), a.count()));
            var screen = new BookkeeperSearchScreen(payload.entityId(), payload.townName(),
                    payload.precision(), payload.unchecked(), List.copyOf(entries));
            screen.parent = pendingReturn;
            if (pendingScreen.get() instanceof BookkeepingDeskScreen desk) screen.desk = desk;
            if (pendingScreen.get() instanceof BookkeeperSearchScreen old) screen.desk = old.desk;
            pendingReturn = null;
            if (pendingScreen.get() instanceof BookkeeperSearchScreen old) {
                screen.draft = old.searchBox.getValue();
                screen.filter = old.filter;
                screen.editing = old.searchBox.isFocused();
                screen.scrollRow = old.scrollRow;
            }
            pendingScreen.clear();
            mc.setScreen(screen);
        });
    }

    private final int entityId;
    private final String townName;
    /** 精度：0 有/无，1 数量级，2 精确。 */
    private final int precision;
    private final int unchecked;
    private final List<Entry> all;

    private EditBox searchBox;
    private String filter = "";
    private int scrollRow;
    private List<Entry> cache;
    private net.minecraft.locale.Language language;

    private BookkeeperSearchScreen(int entityId, String townName, int precision, int unchecked,
            List<Entry> all) {
        super(Component.translatable("gui.bmfstown.bookkeeper.title", townName));
        this.entityId = entityId;
        this.townName = townName;
        this.precision = precision;
        this.unchecked = unchecked;
        this.all = all;
    }

    // ==========================================================
    //  生命周期
    // ==========================================================

    @Override
    protected void init() {
        int x0 = (this.width - W) / 2;
        if (searchBox != null) {
            draft = searchBox.getValue();
            editing = searchBox.isFocused();
        }
        this.searchBox = new EditBox(this.font, x0 + 8, y0() + 22, W - 16, 16,
                Component.translatable("gui.bmfstown.bookkeeper.search"));
        this.searchBox.setMaxLength(60);
        this.searchBox.setHint(Component.translatable("gui.bmfstown.bookkeeper.search_hint"));
        this.searchBox.setValue(draft);
        this.searchBox.setResponder(text -> {
            // 输入变化即时清滚动；过滤本身按回车触发（用户定稿）
            this.scrollRow = 0;
        });
        this.addRenderableWidget(this.searchBox);
        if (editing) setInitialFocus(searchBox);
        this.addRenderableWidget(net.minecraft.client.gui.components.Button.builder(
                Component.translatable("gui.bmfstown.bookkeeper.refresh"), button -> request(this.entityId))
                .bounds(x0 + W - 74, y0() + 157, 64, 20).build());
    }

    /** 网格区左上角。 */
    private int y0() {
        return (this.height - H) / 2;
    }

    // ==========================================================
    //  过滤与滚动
    // ==========================================================

    /** 回车后按当前文本过滤（物品名子串，忽略大小写）。 */
    private void applyFilter() {
        cache = null;
        this.filter = this.searchBox.getValue().trim().toLowerCase(java.util.Locale.ROOT);
        this.scrollRow = 0;
    }

    private boolean matches(Entry e) {
        if (this.filter.isEmpty()) {
            return true;
        }
        String name = e.stack().getHoverName().getString().toLowerCase(java.util.Locale.ROOT);
        if (name.contains(this.filter)) {
            return true;
        }
        // 注册名/英文名也参与匹配（搜"oak"能找到橡木）
        var item = e.stack().getItem();
        String id = net.minecraft.core.registries.BuiltInRegistries.ITEM
                .getKey(item).getPath();
        return id.contains(this.filter);
    }

    private List<Entry> filtered() {
        if (this.filter.isEmpty()) {
            return this.all;
        }
        if (cache != null && language == net.minecraft.locale.Language.getInstance()) return cache;
        language = net.minecraft.locale.Language.getInstance();
        List<Entry> out = new ArrayList<>();
        for (Entry e : this.all) {
            if (matches(e)) {
                out.add(e);
            }
        }
        return cache = List.copyOf(out);
    }

    // ==========================================================
    //  渲染
    // ==========================================================

    private int gridX() { return (width - W) / 2 + 12; }
    private int gridY() { return y0() + 46; }

    /** Painted slots and input use the same 18 px square. Gutters are not clickable. */
    private int cell(double mx, double my) {
        int x = (int) Math.floor(mx - gridX());
        int y = (int) Math.floor(my - gridY());
        if (x < 0 || x >= COLS * 24 || y < 0 || y >= VISIBLE_ROWS * 21
                || x % 24 >= 18 || y % 21 >= 18) return -1;
        return (scrollRow + y / 21) * COLS + x / 24;
    }

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float tick) {
        super.renderBackground(g, mx, my, tick);
        int x0 = (width - W) / 2, y0 = y0();
        INVENTORY.frame(g, x0, y0, W, H);
        var caption = font.plainSubstrByWidth(title.getString(), W - 20);
        g.drawString(font, caption, (width - font.width(caption)) / 2, y0 + 9, INVENTORY.title(), false);
        INVENTORY.rule(g, x0 + 9, y0 + 153, W - 18);
        g.drawString(font, Component.translatable(unchecked > 0
                        ? "gui.bmfstown.bookkeeper.partial" : "gui.bmfstown.bookkeeper.registered"),
                x0 + 10, y0 + 163, INVENTORY.ink(), false);
    }

    @Override
    public void render(GuiGraphics gfx, int mouseX, int mouseY, float partialTick) {
        super.render(gfx, mouseX, mouseY, partialTick);
        int x0 = (width - W) / 2, y0 = y0();
        List<Entry> list = filtered();
        int max = Math.max(0, (list.size() + COLS - 1) / COLS - VISIBLE_ROWS);
        scrollRow = Math.min(scrollRow, max);
        int hover = cell(mouseX, mouseY);
        if (list.isEmpty()) {
            var empty = Component.translatable(all.isEmpty()
                    ? "gui.bmfstown.bookkeeper.empty" : "gui.bmfstown.bookkeeper.no_match");
            gfx.drawString(font, empty, (width - font.width(empty)) / 2, gridY() + 40, INVENTORY.muted(), false);
        } else {
            for (int i = 0; i < VISIBLE_ROWS * COLS; ++i) {
                int idx = scrollRow * COLS + i;
                int x = gridX() + i % COLS * 24, y = gridY() + i / COLS * 21;
                INVENTORY.well(gfx, x, y, 18, 18);
                if (idx >= list.size()) continue;
                Entry entry = list.get(idx);
                gfx.renderItem(entry.stack(), x + 1, y + 1);
                String count = fmtCount(entry.count());
                // Keep long counts exact in the tooltip without painting over another item.
                if (font.width(count) > 22) count = "…";
                if (!count.isEmpty()) {
                    gfx.pose().pushPose();
                    gfx.pose().translate(0, 0, 200);
                    gfx.drawString(font, count, x + 19 - font.width(count), y + 10, 0xffffff, true);
                    gfx.pose().popPose();
                }
                if (idx == hover) gfx.fill(x + 1, y + 1, x + 17, y + 17, 0x60ffffff);
            }
            if (max > 0) {
                int track = VISIBLE_ROWS * 21 - 3;
                int thumb = Math.max(8, track * VISIBLE_ROWS / (VISIBLE_ROWS + max));
                int y = gridY() + (track - thumb) * scrollRow / max;
                gfx.fill(x0 + W - 10, gridY(), x0 + W - 8, gridY() + track, 0xffa3a3a3);
                gfx.fill(x0 + W - 10, y, x0 + W - 8, y + thumb, 0xff525252);
            }
        }
        int lineY = y0 + 182;
        for (var line : font.split(Component.literal(I18nFooter(list.size())), W - 20)) {
            if (lineY + font.lineHeight > y0 + H - 6) break;
            gfx.drawString(font, line, x0 + 10, lineY, INVENTORY.muted(), false);
            lineY += 11;
        }
        if (hover >= 0 && hover < list.size()) {
            Entry entry = list.get(hover);
            Component count = precision == 0 ? Component.translatable("gui.bmfstown.bookkeeper.tip_presence")
                    : Component.translatable("gui.bmfstown.bookkeeper.tip_count", fmtCount(entry.count()));
            gfx.renderComponentTooltip(font, List.of(entry.stack().getHoverName(), count), mouseX, mouseY);
        } else if (font.width(title) > W - 20 && mouseY >= y0 + 7 && mouseY < y0 + 20
                && mouseX >= x0 && mouseX < x0 + W) {
            gfx.renderTooltip(font, title, mouseX, mouseY);
        }
    }

    private String I18nFooter(int size) {
        return Component.translatable("gui.bmfstown.bookkeeper.footer",
                this.filter.isEmpty()
                        ? Component.translatable("gui.bmfstown.bookkeeper.footer_all").getString()
                        : font.plainSubstrByWidth(this.filter, 70),
                size).getString();
    }

    /** 数量显示（按精度）。 */
    private String fmtCount(int count) {
        return switch (this.precision) {
            case 0 -> "";
            case 1 -> count <= 10 ? "≤10" : count <= 100 ? ">10"
                    : count <= 1000 ? ">100" : "1000+";
            default -> String.valueOf(count);
        };
    }

    // ==========================================================
    //  输入
    // ==========================================================

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (searchBox.isFocused() && (keyCode == 257 || keyCode == 335)) { // 回车/小键盘回车：应用过滤
            applyFilter();
            // 焦点移出搜索框：之后的 E 键是"关闭"而不是打字（用户定稿的退出机制）
            this.searchBox.setFocused(false);
            this.setFocused(null);
            return true;
        }
        // ESC 显式关闭：无论搜索框是否有焦点都生效（用户定稿）
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) {
            this.onClose();
            return true;
        }
        if (!searchBox.isFocused() && UiNavigation.inventoryKey(minecraft, keyCode, scanCode)) {
            UiNavigation.back(minecraft, null);
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double xAmount, double yAmount) {
        List<Entry> list = filtered();
        int maxFirstRow = Math.max(0, (list.size() + COLS - 1) / COLS - VISIBLE_ROWS);
        this.scrollRow = Math.max(0, Math.min(maxFirstRow,
                this.scrollRow - (int) Math.signum(yAmount)));
        return true;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (!searchBox.isFocused() && UiNavigation.inventoryMouse(minecraft, button)) {
            UiNavigation.back(minecraft, null);
            return true;
        }
        int idx = cell(mouseX, mouseY);
        if (button == 0 && idx >= 0 && idx < filtered().size()) {
            ModNetworking.sendToServer(new ModNetworking.BookkeeperFindPayload(
                    entityId, filtered().get(idx).itemId()));
            // 选中后回到世界。服务端容器已关，簿记员可以开始带路。
            UiNavigation.back(minecraft, null);
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public void onClose() {
        if (desk != null) minecraft.setScreen(desk);
        else if (parent != null) parent.reopen(this);
        else UiNavigation.back(minecraft, null);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

}
