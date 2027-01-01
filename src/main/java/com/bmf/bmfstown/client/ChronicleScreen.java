package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiSounds;
import com.bmf.bmfstown.client.ui.LoadingHint;
import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.client.ui.UiTheme;
import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.network.ChroniclePackets;
import com.bmf.bmfstown.network.ModNetworking;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 城镇纪事屏：独立的中文阅读界面。
 *
 * <h2>信息流</h2>
 * 打开时向服务端要第一页（{@code before = Long.MAX_VALUE}），之后向下翻页时
 * 把本页最后一条的 {@code id} 当 {@code before} 再要一页。服务端固定页大小，
 * 客户端不能要求整份档案。
 *
 * <h2>旧响应</h2>
 * 每次请求带一个全局递增的 token；回包 token 对不上直接丢弃。快速切
 * "社交 → 成长 → 全部"时，晚到的旧页不会污染当前列表。
 *
 * <h2>筛选</h2>
 * 分类由顶部页签切换；人物筛选靠<b>点条目旁的名字标签</b>完成——标签文字来自
 * 服务端随条目带来的 {@code firstName/secondName}，没有名字时退回「当事人 /
 * 同伴」。玩家永远看不到 UUID。筛选状态与「清除」并排显示在筛选行，
 * 点击日期限当日，按箭头移动一天；日期、人物、里程碑和类别互不清除。
 *
 * <h2>返回</h2>
 * 从城镇手册进来时保留当时的页码，关闭纪事回到同一页；快捷键直达时关闭
 * 直接回到世界。
 */
@EventBusSubscriber(modid = BmfTown.MOD_ID, value = Dist.CLIENT)
public class ChronicleScreen extends Screen implements UiNavigation.PaperNavigation {
    private static final UiTheme THEME = UiTheme.PAPER;

    // ---- 页签（与服务端允许的 kind 一一对应） ----
    private static final String[] TAB_KINDS = {
            "", "外交", "社交", "解锁", "成长", "城镇", "奇闻", "贸易", "冲突"};

    /** 全局唯一请求序号：跨屏幕实例也不会撞号。 */
    private static final AtomicInteger NEXT_TOKEN = new AtomicInteger();

    private static final int INK = THEME.ink();
    private static final int INK_DIM = THEME.muted();
    private static final int INK_FAINT = THEME.muted();
    private static final int GOLD = 0xFF804417;
    private final TownHandbookScreen parent;
    private int dragOffset = -1;

    private static final int PAD = 12;
    /** 筛选行高：一行显示状态 + 右侧「清除」，尽量少占纵向空间。 */
    private static final int FILTER_H = 14;
    /** 人名标签的最大宽度；太长（复姓+长名）就截断，避免挤掉整行正文。 */
    private static final int TAG_MAX_W = 82;

    /** 快捷键：默认未绑定，玩家可在"按键设置 → 杂项"里自行指定。 */
    public static final KeyMapping OPEN_KEY = new KeyMapping(
            "城镇纪事", InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.getValue(),
            "key.categories.misc");

    private final UUID townId;
    private final String townName;
    /** 从手册进来时的手册页码；-1 = 不回到手册。 */
    private final int returnPage;
    private final boolean returnToHandbook;

    private int selectedTab;
    /** 服务端筛选用的当事人 id；玩家只看见 {@link #personLabel}。 */
    @Nullable
    private UUID personFilter;
    /** 筛选状态里显示的名字（点标签时记下；协议没带名字时为 null）。 */
    @Nullable
    private String personLabel;
    @Nullable
    private Long dayFilter;
    private boolean milestonesOnly;
    private long before = Long.MAX_VALUE;
    private int token;
    private boolean requested;
    private boolean loading;
    private boolean received;
    private final LoadingHint loadingHint = new LoadingHint();

    private boolean replacing() {
        return loading && before == Long.MAX_VALUE;
    }
    private boolean allowed = true;
    private boolean hasMore;

    private final List<ChroniclePackets.EntryRow> entries = new ArrayList<>();
    private final List<Block> blocks = new ArrayList<>();
    private final List<TabRect> tabs = new ArrayList<>();
    private int scroll;
    private int contentHeight;
    private int maxScroll;

    private int panelX;
    private int panelY;
    private int panelW;
    private int panelH;
    private int listX;
    private int listTop;
    private int listBottom;
    private int textW;
    private int footerY;
    private int filterY;

    private Rect migrationRect;
    private MigrationPolicyScreen policy;
    private int boardX, boardY;
    private Block reading;
    private int savedScroll;
    private static final net.minecraft.world.item.Item[] SYMBOLS = {
            net.minecraft.world.item.Items.BOOK, net.minecraft.world.item.Items.MAP,
            net.minecraft.world.item.Items.POPPY, net.minecraft.world.item.Items.TRIPWIRE_HOOK,
            net.minecraft.world.item.Items.WHEAT, net.minecraft.world.item.Items.OAK_SIGN,
            net.minecraft.world.item.Items.ENDER_EYE, net.minecraft.world.item.Items.EMERALD,
            net.minecraft.world.item.Items.IRON_SWORD
    };
    MigrationPolicyScreen policy() { return policy; }
    <T extends net.minecraft.client.gui.components.AbstractWidget> T control(T widget) {
        return addRenderableWidget(widget);
    }
    void cancelPolicy() {
        if (policy == null) return;
        policy.removed();
        policy = null;
        setFocused(null);
        rebuildWidgets();
    }
    @Override public void removed() {
        if (policy != null) policy.removed();
        super.removed();
    }
    @Override public void tick() {
        super.tick();
        if (policy != null) policy.tick();
    }
    private Rect backRect;
    private Rect refreshRect;
    @Nullable
    private Rect moreRect;
    private Rect clearRect;
    private Rect milestoneRect;
    private Rect previousDayRect;
    private Rect dateRect;
    private Rect nextDayRect;

    // ---- 局部布局结构 ----

    private record TabRect(int x, int y, int w, int h, int index) {
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    private record Rect(int x, int y, int w, int h) {
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    private record Tag(UUID person, String name, int relX, int relY, int width) {
    }

    private record Block(ChroniclePackets.EntryRow entry, String kindText, String dayText,
                         int dayRelX, int top, int height, int textTop,
                         List<Tag> tags, List<FormattedCharSequence> lines) {
    }

    /** 来自公告栏时不找脚下领地、不读取固定镇，关闭直接回到世界。 */
    public static void openBoard(ChroniclePackets.OpenBoard board) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != null || mc.player == null || !mc.player.isAlive() || mc.level == null
                || !mc.level.getBlockState(board.pos()).is(com.bmf.bmfstown.block.ModBlocks.BULLETIN_BOARD.get())) {
            return;
        }
        mc.setScreen(new ChronicleScreen(board.townId(), board.townName()));
    }

    public ChronicleScreen(UUID townId, String townName) {
        this(townId, townName, -1, false);
    }

    public ChronicleScreen(UUID townId, String townName, int returnPage,
                           boolean returnToHandbook) {
        this(townId, townName, returnPage, returnToHandbook, null);
    }

    public ChronicleScreen(UUID townId, String townName, int returnPage,
                           boolean returnToHandbook, TownHandbookScreen parent) {
        super(Component.translatable("gui.bmfstown.chronicle.title"));
        this.parent = parent;
        this.townId = townId;
        this.townName = townName == null ? "" : townName;
        this.returnPage = returnPage;
        this.returnToHandbook = returnToHandbook;
    }

    // ==========================================================
    //  快捷入口（可配置按键）
    // ==========================================================

    /** 防止按键注册事件重复触发时把 tick 监听器挂两遍。 */
    private static boolean tickHooked;

    /**
     * 按键注册走 MOD 总线；tick 监听在注册时手动挂到 GAME 总线。
     *
     * <p>NeoForge 按事件类型注册订阅；客户端 tick 监听器只挂一次。
     */
    @SubscribeEvent
    public static void onRegisterKeyMappings(RegisterKeyMappingsEvent event) {
        event.register(OPEN_KEY);
        if (!tickHooked) {
            tickHooked = true;
            net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(
                    (ClientTickEvent.Post tick) -> handleKeyPress());
        }
    }

    private static void handleKeyPress() {
        Minecraft mc = Minecraft.getInstance();
        boolean pressed = false;
        while (OPEN_KEY.consumeClick()) {
            pressed = true;
        }
        if (!pressed) {
            return;
        }
        // 任何界面打开中、或正在选区/登记时都不抢按键（不和选区干扰）。
        if (mc.screen != null || mc.player == null || mc.level == null) {
            return;
        }
        if (TownHandbookClient.isZoneSelecting() || BuildingPreviewClient.isSessionActive()) {
            return;
        }
        TownHandbookClient.TownView town = townAt(mc.player);
        if (town == null) {
            mc.player.displayClientMessage(Component.translatable("gui.bmfstown.chronicle.outside"), true);
            return;
        }
        mc.setScreen(new ChronicleScreen(town.id(), town.name(), -1, false));
    }

    @Nullable
    private static TownHandbookClient.TownView townAt(LocalPlayer player) {
        String dimension = player.level().dimension().location().toString();
        BlockPos pos = player.blockPosition();
        for (TownHandbookClient.TownView town
                : TownHandbookClient.townsInDimension(dimension)) {
            if (insideXZ(town.min(), town.max(), pos)) {
                return town;
            }
            for (TownHandbookClient.ZoneView block : town.blocks()) {
                if (insideXZ(block.min(), block.max(), pos)) {
                    return town;
                }
            }
        }
        return null;
    }

    /** 与城镇"居民在城里"同口径：只看 XZ 足迹，不卡 Y。 */
    private static boolean insideXZ(BlockPos min, BlockPos max, BlockPos pos) {
        return pos.getX() >= min.getX() && pos.getX() <= max.getX()
                && pos.getZ() >= min.getZ() && pos.getZ() <= max.getZ();
    }

    // ==========================================================
    //  服务端回包
    // ==========================================================

    /** 由 {@link ChroniclePackets} 在客户端主线程调用。 */
    public static void accept(ChroniclePackets.Response payload) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof ChronicleScreen screen
                && screen.townId.toString().equals(payload.townId())) {
            screen.onPage(payload);
        }
    }

    private void onPage(ChroniclePackets.Response payload) {
        if (!loading || payload.token() != token || payload.before() != before) {
            return; // 丢弃过期回包及同一页的重复投递，避免重复追加。
        }
        // 拒绝包未必回显分类；权限失效时必须清空旧数据，不能被分类校验吞掉。
        if (payload.allowed() && (!TAB_KINDS[selectedTab].equals(payload.kind())
                || !java.util.Objects.equals(personFilter, payload.person()))) {
            return;
        }
        loading = false;
        received = true;
        if (!payload.allowed()) {
            reading = null;
            allowed = false;
            hasMore = false;
            entries.clear();
            blocks.clear();
            scroll = 0;
            contentHeight = 0;
            maxScroll = 0;
            return;
        }
        allowed = true;
        if (payload.before() == Long.MAX_VALUE) {
            entries.clear();
            blocks.clear();
            scroll = 0;
        }
        // 标签只是上次点击的快照；筛选始终靠 UUID，新回包可带来改名后的全名。
        if (personFilter != null && !payload.entries().isEmpty()) {
            var row = payload.entries().getFirst();
            String label = personFilter.equals(row.first()) ? row.firstName() : row.secondName();
            if (!label.isBlank()) personLabel = label;
        }
        entries.addAll(payload.entries());
        if (!entries.isEmpty()) {
            before = entries.get(entries.size() - 1).id();
        }
        hasMore = payload.hasMore();
        layoutEntries();
    }

    // ==========================================================
    //  生命周期
    // ==========================================================

    @Override
    protected void init() {
        dragOffset = -1;
        this.clearWidgets();
        this.tabs.clear();
        this.blocks.clear();

        boardX = (width-464)/2;
        boardY = (height-284)/2;
        panelX = boardX+158;
        panelY = boardY+44;
        panelW = 266;
        panelH = 195;
        listX = boardX+170;
        textW = 239;
        for (int i=0;i<TAB_KINDS.length;i++)
            tabs.add(new TabRect(boardX+39,boardY+56+i*20,94,18,i));
        footerY = boardY+214;
        listBottom = boardY+206;
        filterY = boardY+68;
        clearRect = new Rect(listX+204,filterY,40,13);
        int y = filterY+15;
        milestoneRect = new Rect(listX+162,y,84,14);
        previousDayRect = new Rect(listX,y,14,14);
        nextDayRect = new Rect(listX+144,y,14,14);
        dateRect = new Rect(listX+16,y,126,14);
        listTop = reading == null ? y+18 : boardY+72;
        backRect = new Rect(listX,footerY,53,18);
        refreshRect = new Rect(listX+56,footerY,51,18);
        moreRect = new Rect(listX+110,footerY,54,18);
        migrationRect = new Rect(listX+167,footerY,80,18);
        if (policy != null) {
            policy.init();
            return;
        }
        layoutEntries();
        if (!requested) {
            requested = true;
            reload(true);
        }
    }

    @Override
    public void onClose() {
        if (policy != null) { cancelPolicy(); return; }
        if (reading != null) {
            reading = null;
            scroll = savedScroll;
            rebuildWidgets();
            return;
        }
        if (returnToHandbook && parent != null) {
            UiNavigation.back(minecraft, parent);
            return;
        }
        if (returnToHandbook) {
            TownHandbookScreen.restorePageIndex = Math.max(0, returnPage);
            if (this.minecraft != null) {
                this.minecraft.setScreen(new TownHandbookScreen());
            }
            return;
        }
        super.onClose();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    /** 自绘底板，禁用原版模糊/变暗层，免得盖住纸面。 */
    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY,
                                 float partialTick) {
    }

    // ==========================================================
    //  请求
    // ==========================================================

    private void reload(boolean reset) {
        reading = null;
        if (reset) {
            // Keep the last complete sheet until the matching reply replaces it in onPage.
            // Old rows must not accept input under the new filters.
            dragOffset = -1;
            before = Long.MAX_VALUE;
        }
        if (!loading) loadingHint.restart();
        loading = true;
        token = NEXT_TOKEN.incrementAndGet();
        ModNetworking.sendToServer(new ChroniclePackets.Request(
                townId.toString(), TAB_KINDS[selectedTab], personFilter, before, token,
                dayFilter, milestonesOnly));
    }

    private void loadMore() {
        if (loading || !hasMore || entries.isEmpty()) {
            return;
        }
        UiSounds.click();
        reload(false);
    }

    private void selectTab(int index) {
        if (index < 0 || index >= TAB_KINDS.length || index == selectedTab) {
            return;
        }
        UiSounds.click();
        selectedTab = index;
        reload(true);
    }

    /**
     * 点条目旁的名字标签 = 只看这个人。
     *
     * <p>{@code label} 只用于筛选状态显示；真正发回服务端的仍是 UUID。
     * 同一个人再点一次不重复请求（面板不闪）。
     */
    private void filterPerson(@Nullable UUID id, String label) {
        if (id == null || id.equals(personFilter)) {
            return;
        }
        UiSounds.click();
        personFilter = id;
        personLabel = label;
        reload(true);
    }

    private void clearPerson() {
        if (personFilter == null) {
            return;
        }
        UiSounds.click();
        personFilter = null;
        personLabel = null;
        reload(true);
    }

    // ==========================================================
    //  布局
    // ==========================================================

    private void layoutEntries() {
        blocks.clear();
        int y = 2;
        for (ChroniclePackets.EntryRow entry : entries) {
            if (reading != null && reading.entry().id() != entry.id()) continue;
            int top = y;
            int kind = java.util.Arrays.asList(TAB_KINDS).indexOf(entry.kind());
            String kindText = kind > 0 ? tr("tab." + kind) : (entry.kind() == null || entry.kind().isEmpty()
                    ? tr("title") : entry.kind());
            String dayText = dayLabel(entry.day());
            int dayRelX = this.font.width(kindText) + 8;
            int metaW = dayRelX + this.font.width(dayText);

            List<Tag> tags = new ArrayList<>();
            int tagX = metaW + 8;
            int tagY = 0;
            tagX = addTag(entry.first(), personName(entry.firstName(), tr("first")),
                    tagX, tagY, tags);
            if (entry.second() != null && !entry.second().equals(entry.first())) {
                // 第一枚标签可能已换行；第二枚要沿用它实际所在的行。
                if (!tags.isEmpty()) tagY = tags.getLast().relY();
                addTag(entry.second(), personName(entry.secondName(), tr("second")),
                        tagX, tagY, tags);
            }

            int textTop = tags.isEmpty() ? 12 : tags.get(tags.size() - 1).relY() + 12;
            List<FormattedCharSequence> lines = wrapEntry(entry);
            int height = textTop + lines.size() * 10 + 14;

            blocks.add(new Block(entry, kindText, dayText, dayRelX,
                    top, height, textTop, List.copyOf(tags), lines));
            y += height;
        }
        contentHeight = y;
        maxScroll = Math.max(0, contentHeight - Math.max(1, listBottom - listTop));
        scroll = Mth.clamp(scroll, 0, maxScroll);
    }

    /** 返回更新后的 x；必要时换到下一行。标签只显示人名，不显示 UUID。 */
    private int addTag(@Nullable UUID person, String name, int tagX, int tagY,
                       List<Tag> out) {
        if (person == null) {
            return tagX;
        }
        String label = "·" + name;
        if (this.font.width(label) > TAG_MAX_W) {
            label = "·" + this.font.plainSubstrByWidth(name, TAG_MAX_W - 8);
        }
        int width = this.font.width(label) + 4;
        if (tagX + width > textW) {
            tagX = 0;
            tagY += 10;
        }
        out.add(new Tag(person, label.substring(1), tagX, tagY, width));
        return tagX + width + 6;
    }

    /** 协议给的名字可能为空：空则退回"当事人 / 同伴"。 */
    private static String personName(@Nullable String raw, String fallback) {
        String name = raw == null ? "" : raw.trim();
        return name.isEmpty() ? fallback : name;
    }

    private List<FormattedCharSequence> wrapEntry(ChroniclePackets.EntryRow entry) {
        String key = entry.translationKey();
        if (key.isEmpty() || !net.minecraft.client.resources.language.I18n.exists(key)) return wrap(entry.text());
        List<String> args = entry.translationArgs();
        if (key.startsWith("chronicle.bmfstown.foreign.receipt_") && args.size() >= 2) {
            String action = key.substring("chronicle.bmfstown.foreign.receipt_".length());
            var lines = new java.util.ArrayList<String>();
            for (int i = 1; i < args.size(); i++) {
                String line = com.bmf.bmfstown.chronicle.CaravanReceipt.render(action, args.getFirst(), args.get(i));
                if (line.isEmpty()) return wrap(entry.text());
                lines.add(line);
            }
            if (lines.size() > 1) lines.addFirst(Component.translatable(key, args.getFirst(), lines.size()).getString());
            return wrap(String.join("\n", lines));
        }
        Object[] values = args.toArray();
        if (key.equals("chronicle.bmfstown.local.legendary") && args.size() == 3)
            values = new Object[]{args.get(0), bookLabel(args.get(1), args.get(2))};
        else if ((key.startsWith("chronicle.bmfstown.local.unlock_") || key.equals("chronicle.bmfstown.local.first_book")
                || key.equals("chronicle.bmfstown.local.portent")) && args.size() == 2)
            values = new Object[]{bookLabel(args.get(0), args.get(1))};
        else if (key.equals("chronicle.bmfstown.local.manuscript") && args.size() == 4) {
            String lineKey = "book.bmfstown.horror." + args.get(1);
            String titleKey = lineKey + ".ch" + args.get(2) + ".untitled";
            String title = net.minecraft.client.resources.language.I18n.exists(titleKey) ? bookLabel(titleKey, args.get(3)) :
                    net.minecraft.client.resources.language.I18n.exists(lineKey + ".name")
                    ? Component.translatable("chronicle.bmfstown.local.volume", bookLabel(lineKey + ".name", args.get(3)), args.get(2)).getString()
                    : args.get(3);
            values = new Object[]{args.get(0), title};
        }
        if (key.startsWith("chronicle.bmfstown.foreign.arrival_")) {
            if (args.size() < 3) return wrap(entry.text());
            // Individual names are retained, not parsed back from a translated string.
            String separator = net.minecraft.client.resources.language.I18n.get("chronicle.bmfstown.foreign.guest_separator");
            values = new Object[]{args.get(0), args.get(1), String.join(separator, args.subList(2, args.size()))};
        }
        Component localized = Component.translatable(key, values);
        return wrap(localized.getString());
    }

    private static String bookLabel(String key, String fallback) {
        String name = !key.isBlank() && net.minecraft.client.resources.language.I18n.exists(key)
                ? Component.translatable(key).getString() : fallback;
        if (name.isBlank()) return Component.translatable("chronicle.bmfstown.local.unnamed").getString();
        return name.startsWith("《") && name.endsWith("》") ? name.substring(1, name.length()-1) : name;
    }

    private List<FormattedCharSequence> wrap(@Nullable String text) {
        List<FormattedCharSequence> out = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return out;
        }
        for (String paragraph : text.split("\n", -1)) {
            if (paragraph.isEmpty()) {
                out.add(Component.empty().getVisualOrderText());
            } else {
                out.addAll(this.font.split(Component.literal(paragraph), textW));
            }
        }
        return out;
    }

    // ==========================================================
    //  渲染
    // ==========================================================

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(graphics, mouseX, mouseY, partialTick);
        com.bmf.bmfstown.client.ui.Art10.draw(graphics,"plates/notice",boardX,boardY,464,284);
        String name=fit(townName,102);
        graphics.drawString(font,name,boardX+232-font.width(name)/2,boardY+19,INK,false);
        drawTabs(graphics, mouseX, mouseY);
        if (policy != null) {
            policy.render(graphics,mouseX,mouseY,partialTick);
            super.render(graphics,mouseX,mouseY,partialTick);
            policy.tooltip(graphics,mouseX,mouseY);
            return;
        }
        graphics.drawString(font,fit(reading == null ? tr("title") : reading.kindText(),114),listX,boardY+55,INK,false);
        String count=Component.translatable("gui.bmfstown.chronicle.loaded",entries.size()).getString();
        if (reading==null) {
            String shortCount = replacing() && (!received || loadingHint.visible()) ? "" : fit(count,122);
            graphics.drawString(font,shortCount,listX+246-font.width(shortCount),boardY+55,INK_DIM,false);
            drawFilter(graphics,mouseX,mouseY);
        }
        THEME.rule(graphics,listX,listTop-3,246);
        THEME.rule(graphics,listX,listBottom+2,246);
        drawList(graphics, mouseX, mouseY);
        drawFooter(graphics, mouseX, mouseY);
        super.render(graphics, mouseX, mouseY, partialTick);
        if (mouseY>=boardY+14 && mouseY<boardY+32 && mouseX>=boardX+172 && mouseX<boardX+292 && !name.equals(townName))
            graphics.renderTooltip(font,Component.literal(townName),mouseX,mouseY);
    }

    private void drawTabs(GuiGraphics graphics, int mouseX, int mouseY) {
        for (TabRect tab : tabs) {
            boolean selected = tab.index() == selectedTab;
            boolean hover = policy == null && tab.contains(mouseX,mouseY);
            THEME.row(graphics,tab.x(),tab.y(),tab.w(),tab.h(),hover,selected);
            graphics.renderItem(SYMBOLS[tab.index()].getDefaultInstance(),tab.x()+1,tab.y()+1);
            graphics.drawString(font,fit(tr("tab."+tab.index()),tab.w()-21),tab.x()+20,tab.y()+5,selected ? GOLD:INK,false);
        }
    }

    private static String tr(String key) {
        return Component.translatable("gui.bmfstown.chronicle." + key).getString();
    }

    private static String dayLabel(long day) {
        return TownCalendar.formatDate(TownCalendar.dateOf(0L, day)).getString();
    }

    private void filterDay(@Nullable Long day) {
        if (java.util.Objects.equals(day, dayFilter)) return;
        UiSounds.click();
        dayFilter = day;
        reload(true);
    }

    /** 人物和日期各自可清除；空结果依然可以切前后日或恢复全部。 */
    private void drawFilter(GuiGraphics graphics, int mouseX, int mouseY) {
        boolean filtering = personFilter != null;
        String status = filtering
                ? tr("person") + (personLabel == null || personLabel.isEmpty() ? tr("filtered") : personLabel)
                : tr("filter_hint");
        int statusMax = clearRect != null ? clearRect.x() - listX - 6 : textW;
        graphics.drawString(this.font, fit(status, statusMax), listX, filterY + 3,
                filtering ? GOLD : INK_FAINT, false);
        if (filtering) {
            drawButton(graphics, clearRect, tr("clear"), mouseX, mouseY);
        }
        drawButton(graphics, milestoneRect, tr(milestonesOnly ? "milestones" : "all_levels"),
                mouseX, mouseY);
        if (milestonesOnly) {
            graphics.renderOutline(milestoneRect.x(), milestoneRect.y(),
                    milestoneRect.w(), milestoneRect.h(), GOLD);
        }
        if (dayFilter == null) {
            graphics.drawString(this.font, fit(tr("day_hint"), milestoneRect.x() - listX - 4),
                    listX, dateRect.y() + 3, INK_FAINT, false);
        } else {
            drawButton(graphics, previousDayRect, "<", mouseX, mouseY);
            drawButton(graphics, nextDayRect, ">", mouseX, mouseY);
            String day = dateRect.contains(mouseX, mouseY) ? tr("clear_day") : dayLabel(dayFilter);
            drawButton(graphics, dateRect, day, mouseX, mouseY);
        }
    }

    private Rect dayBounds(Block block, int baseY) {
        int left = listX + block.dayRelX();
        return new Rect(left, baseY, Math.min(this.font.width(block.dayText()),
                textW - block.dayRelX()), 10);
    }

    private void drawList(GuiGraphics graphics, int mouseX, int mouseY) {
        if (replacing() && loadingHint.visible()) {
            drawMessage(graphics, tr("loading"), INK_DIM);
            return;
        }
        if (replacing()) mouseX = mouseY = Integer.MIN_VALUE;
        graphics.enableScissor(listX - 2, listTop, panelX + panelW - 6, listBottom);
        for (Block block : blocks) {
            int baseY = listTop - scroll + block.top();
            if (baseY > listBottom || baseY + block.height() < listTop) {
                continue;
            }
            int color = kindColor(block.entry().kind());
            graphics.fill(listX - 2, baseY - 1, listX + textW + 1, baseY + block.height() - 5,
                    0x18A68A55);
            graphics.fill(listX - 2, baseY - 1, listX, baseY + block.height() - 5, color);
            graphics.fill(listX, baseY + block.height() - 5, listX + textW, baseY + block.height() - 4, 0x40705A31);
            graphics.drawString(this.font, block.kindText(), listX, baseY, color, false);
            Rect day = dayBounds(block, baseY);
            boolean hoverDay = mouseY >= listTop && mouseY < listBottom && day.contains(mouseX, mouseY);
            graphics.drawString(this.font, fit(block.dayText(), day.w()),
                    day.x(), baseY, hoverDay || dayFilter != null ? GOLD : INK_FAINT, false);

            for (Tag tag : block.tags()) {
                int tx = listX + tag.relX();
                int ty = baseY + tag.relY();
                boolean active = tag.person().equals(personFilter);
                boolean hover = mouseX >= tx && mouseX < tx + tag.width()
                        && mouseY >= ty - 1 && mouseY < ty + 9
                        && mouseY >= listTop && mouseY < listBottom;
                graphics.fill(tx, ty - 1, tx + tag.width(), ty + 9,
                        active ? 0xff3b5960 : hover ? 0xffb4cfd0 : 0xffd2dbce);
                graphics.drawString(this.font, "·" + tag.name(), tx + 2, ty,
                        active ? 0xfff7fcfc : 0xff264553, false);
            }

            int textY = baseY + block.textTop();
            for (FormattedCharSequence line : block.lines()) {
                if (textY > listBottom) {
                    break;
                }
                graphics.drawString(this.font, line, listX, textY, INK, false);
                textY += 10;
            }
        }
        graphics.disableScissor();

        if (maxScroll > 0) {
            int trackX = panelX + panelW - 6;
            int trackH = listBottom - listTop;
            int thumbH = thumbHeight();
            int thumbY = listTop + (trackH-thumbH)*scroll/maxScroll;
            com.bmf.bmfstown.client.ui.JournalArt.scroll(graphics,trackX,
                new com.bmf.bmfstown.client.ui.UiScroll(listTop,trackH,maxScroll,thumbH,thumbY));
        }

        if (!allowed) drawMessage(graphics, tr("denied"), 0xFFD05050);
        else if (received && entries.isEmpty()) drawMessage(graphics, tr("empty"), INK_DIM);
    }

    private void drawMessage(GuiGraphics g, String message, int color) {
        String text = fit(message, textW);
        g.drawString(font, text, listX + (textW - font.width(text)) / 2, listTop + 12, color, false);
    }

    private void drawFooter(GuiGraphics graphics, int mouseX, int mouseY) {
        drawButton(graphics, backRect, Component.translatable("gui.back").getString(), mouseX, mouseY);
        if (reading!=null) return;
        drawButton(graphics,refreshRect,tr("refresh"),mouseX,mouseY);
        if (hasMore && !(replacing() && loadingHint.visible())) {
            String label = loading && loadingHint.visible() ? tr("loading") : tr("more");
            drawButton(graphics, moreRect, label, loading ? Integer.MIN_VALUE : mouseX, mouseY);
        }
        drawButton(graphics,migrationRect,MigrationPolicyScreen.text("title").getString(),mouseX,mouseY);
    }

    private void drawButton(GuiGraphics graphics, Rect rect, String label,
                            int mouseX, int mouseY) {
        boolean hover = rect.contains(mouseX, mouseY);
        com.bmf.bmfstown.client.ui.JournalArt.button(graphics,rect.x(),rect.y(),rect.w(),rect.h(),hover,true,
                rect==migrationRect?"main":"plain");
        String text = fit(label, rect.w() - 4);
        graphics.drawString(font, text, rect.x() + (rect.w() - font.width(text)) / 2,
                rect.y() + (rect.h() - 8) / 2, 0xfffff5d9, false);
    }

    private String fit(String text, int width) {
        return this.font.width(text) <= width
                ? text : this.font.plainSubstrByWidth(text, Math.max(1, width));
    }

    private static int kindColor(@Nullable String kind) {
        if (kind == null) {
            return INK;
        }
        return switch (kind) {
            case "外交" -> 0xff235C70;
            case "贸易" -> 0xff316A42;
            case "冲突" -> 0xffA03B28;
            case "社交" -> 0xff256075;
            case "解锁" -> 0xff39632d;
            case "成长" -> 0xff68417e;
            case "城镇" -> 0xff8c392e;
            case "奇闻" -> 0xff705514;
            default -> INK;
        };
    }

    // ==========================================================
    //  输入
    // ==========================================================

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (UiNavigation.inventoryMouse(minecraft, button)) { onClose(); return true; }
        if (policy != null) return policy.press(mouseX,mouseY,button) || super.mouseClicked(mouseX,mouseY,button);
        if (button != 0) {
            return super.mouseClicked(mouseX, mouseY, button);
        }
        if (!replacing() && maxScroll > 0 && mouseX >= panelX + panelW - 9 && mouseX < panelX + panelW - 3
                && mouseY >= listTop && mouseY < listBottom) {
            int track = listBottom - listTop;
            int thumb = thumbHeight();
            int thumbY = listTop + (track - thumb) * scroll / maxScroll;
            dragOffset = mouseY >= thumbY && mouseY < thumbY + thumb ? (int) mouseY - thumbY : thumb / 2;
            updateDrag(mouseY);
            return true;
        }
        if (backRect.contains(mouseX,mouseY)) { UiSounds.click(); onClose(); return true; }
        if (reading != null) return true;
        if (migrationRect.contains(mouseX, mouseY)) {
            UiSounds.click();
            policy = new MigrationPolicyScreen(this,townId);
            rebuildWidgets();
            return true;
        }
        for (TabRect tab : tabs) {
            if (tab.contains(mouseX, mouseY)) {
                selectTab(tab.index());
                return true;
            }
        }
        // 「清除」只在筛选状态下存在；未筛选时 clearRect 不可点
        if (personFilter != null && clearRect.contains(mouseX, mouseY)) {
            clearPerson();
            return true;
        }
        if (milestoneRect.contains(mouseX, mouseY)) {
            UiSounds.click();
            milestonesOnly = !milestonesOnly;
            reload(true);
            return true;
        }
        if (dayFilter != null) {
            if (dateRect.contains(mouseX, mouseY)) {
                filterDay(null);
                return true;
            }
            if (previousDayRect.contains(mouseX, mouseY) || nextDayRect.contains(mouseX, mouseY)) {
                filterDay(dayFilter + (previousDayRect.contains(mouseX, mouseY) ? -1L : 1L));
                return true;
            }
        }
        if (refreshRect.contains(mouseX, mouseY)) {
            UiSounds.click();
            reload(true);
            return true;
        }
        if (replacing()) return true;
        if (hasMore && moreRect != null && moreRect.contains(mouseX, mouseY)) {
            loadMore();
            return true;
        }
        // 点条目旁的名字标签 = 只看这个人
        for (Block block : blocks) {
            int baseY = listTop - scroll + block.top();
            if (baseY + block.height() < listTop || baseY > listBottom) {
                continue;
            }
            if (mouseY >= listTop && mouseY < listBottom && dayBounds(block, baseY).contains(mouseX, mouseY)) {
                filterDay(block.entry().day());
                return true;
            }
            for (Tag tag : block.tags()) {
                int tx = listX + tag.relX();
                int ty = baseY + tag.relY();
                if (mouseX >= tx && mouseX < tx + tag.width()
                        && mouseY >= ty - 1 && mouseY < ty + 9
                        && mouseY >= listTop && mouseY < listBottom) {
                    filterPerson(tag.person(), tag.name());
                    return true;
                }
            }
        }
        if (mouseX>=listX && mouseX<listX+textW && mouseY>=listTop && mouseY<listBottom && !loading) {
            int at=(int)mouseY-listTop+scroll;
            for(Block block:blocks) if(at>=block.top() && at<block.top()+block.height()-4) {
                UiSounds.click();
                savedScroll=scroll;
                reading=block;
                scroll=0;
                rebuildWidgets();
                return true;
            }
        }
        return false;
    }

    private int thumbHeight() {
        int track = listBottom - listTop;
        return Math.max(8, track * track / Math.max(1, contentHeight));
    }

    private void updateDrag(double y) {
        int travel = Math.max(1, listBottom - listTop - thumbHeight());
        scroll = Mth.clamp((int) Math.round((y - listTop - dragOffset) * maxScroll / travel), 0, maxScroll);
    }

    @Override public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (policy != null && policy.drag(my,button)) return true;
        if (button != 0 || dragOffset < 0) return super.mouseDragged(mx, my, button, dx, dy);
        updateDrag(my);
        return true;
    }

    @Override public boolean mouseReleased(double mx, double my, int button) {
        if (policy != null) policy.release();
        if (button == 0 && dragOffset >= 0) {
            dragOffset = -1;
            return true;
        }
        return super.mouseReleased(mx, my, button);
    }

    @Override public boolean keyPressed(int key, int scan, int modifiers) {
        if (UiNavigation.inventoryKey(minecraft, key, scan)) {
            onClose();
            return true;
        }
        if (policy != null) return super.keyPressed(key,scan,modifiers);
        if (reading != null) {
            if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_PAGE_UP || key == org.lwjgl.glfw.GLFW.GLFW_KEY_PAGE_DOWN) {
                scroll = Mth.clamp(scroll + (key == org.lwjgl.glfw.GLFW.GLFW_KEY_PAGE_UP ? -1:1)*(listBottom-listTop-12),0,maxScroll);
                return true;
            }
            return super.keyPressed(key,scan,modifiers);
        }
        if (replacing() && key != org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT
                && key != org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT) return super.keyPressed(key, scan, modifiers);
        int step = Math.max(1, listBottom - listTop - 12);
        switch (key) {
            case org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT -> selectTab(Math.max(0, selectedTab - 1));
            case org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT -> selectTab(Math.min(TAB_KINDS.length - 1, selectedTab + 1));
            case org.lwjgl.glfw.GLFW.GLFW_KEY_PAGE_UP -> scroll = Math.max(0, scroll - step);
            case org.lwjgl.glfw.GLFW.GLFW_KEY_PAGE_DOWN -> {
                if (scroll == maxScroll) loadMore();
                else scroll = Math.min(maxScroll, scroll + step);
            }
            case org.lwjgl.glfw.GLFW.GLFW_KEY_HOME -> scroll = 0;
            case org.lwjgl.glfw.GLFW.GLFW_KEY_END -> scroll = maxScroll;
            default -> { return super.keyPressed(key, scan, modifiers); }
        }
        return true;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY,
                                 double dx, double dy) {
        if (policy != null) return policy.mouseScrolled(mouseX,mouseY,dx,dy);
        if (replacing()) return true;
        if (mouseX >= listX - 2 && mouseX < panelX + panelW - 4
                && mouseY >= listTop && mouseY < listBottom) {
            scroll -= (int) Math.signum(dy) * 24;
            scroll = Mth.clamp(scroll, 0, maxScroll);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, dx, dy);
    }
}
