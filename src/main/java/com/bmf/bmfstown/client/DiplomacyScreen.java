package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.UiSounds;
import com.bmf.bmfstown.client.ui.UiNavigation;
import com.bmf.bmfstown.client.ui.UiTheme;
import com.bmf.bmfstown.client.ui.UiButton;
import com.bmf.bmfstown.client.ui.JournalArt;
import com.bmf.bmfstown.client.ui.Art08;
import com.bmf.bmfstown.client.ui.UiScroll;
import org.lwjgl.glfw.GLFW;
import com.bmf.bmfstown.network.DiplomacyPackets;
import com.bmf.bmfstown.network.ModNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 独立滑动视图：书页大小不限制外交史条数。 */
public final class DiplomacyScreen extends Screen implements UiNavigation.PaperNavigation {
    private static final UiTheme THEME = UiTheme.PAPER;
    private final TownHandbookClient.TownView town;
    private final TownHandbookScreen parent;
    private final Screen noticeBack;
    private final boolean fromNotice;
    private boolean paging() {
        if (response == null || !response.allowed() || response.pages() <= 1) return false;
        int first = history && !milestones ? Math.max(0, historyStart) : 0;
        return page > first || page + 1 < response.pages()
                && (foreignId == null || history || page < dossierEnd && (historyStart < 0 || page < historyStart));
    }
    private int listPage, listOffset;
    private UUID selected;
    private boolean restoring;
    private int panelTop, panelBottom;
    private static int sequence;
    private boolean extended = true;
    private UUID foreignId;
    private String foreignName;
    private int page;
    private int token;
    private int sendDelay = -1;
    private int waiting;
    private int emptyRetries;
    private int libraryAction = -1;
    private boolean calendar, history, milestones, seekHistory;
    private int historyPage, historyOffset, historyStart = -1, dossierEnd = Integer.MAX_VALUE, keyboardRow = -1;
    private int scrollGrab = -1;
    private int artX, artY, foot, backX, backY;
    private boolean wide;
    private Component foreignScale = Component.empty(), foreignPopulation = Component.empty();
    private static final String[] TOWN_ART = {"town_0_hamlet", "town_1_village", "town_2_town", "town_3_city", "town_4_metropolis"};
    private int dossierPage, dossierOffset;
    private DiplomacyPackets.Response response;
    private int offset;
    private int left, right, top, bottom;
    private List<Card> cards = List.of();
    private int contentHeight, controlsEnd;
    private static final String KEY = "diplomacy.bmfstown.";
    private record Field(Component text, ItemStack icon, int tint, boolean product) {
        Field(Component text, ItemStack icon, int tint) { this(text, icon, tint, false); }
    }
    private record GridLine(List<Field> entries, boolean products) {
        GridLine { entries = List.copyOf(entries); }
    }
    private record Card(int row, Component title, ItemStack icon, List<Field> fields,
                        Component badge, List<Field> secondary, int tint) {
        Card {
            fields = List.copyOf(fields);
            secondary = List.copyOf(secondary);
        }
        Card(int row, Component title, ItemStack icon, List<Field> fields, int tint) {
            this(row, title, icon, fields, Component.empty(), List.of(), tint);
        }
    }
    private record Layout(Card card, int y, int height) {}
    private List<Layout> layouts = List.of();
    private final java.util.Map<String, ItemStack> productIcons = new java.util.HashMap<>();
    private String progress = "";
    private String measuredProgress = "";
    private int measuredWidth = -1;
    private List<FormattedCharSequence> progressRows = List.of();
    private int progressDelay;

    public DiplomacyScreen(TownHandbookClient.TownView town) {
        this(town, null);
    }

    public DiplomacyScreen(TownHandbookClient.TownView town, TownHandbookScreen parent) {
        this(town, parent, null, false, null, null);
    }

    private DiplomacyScreen(TownHandbookClient.TownView town, TownHandbookScreen parent, Screen noticeBack,
                            boolean fromNotice, UUID foreignId, String foreignName) {
        super(tr("title"));
        this.parent = parent;
        this.noticeBack = noticeBack;
        this.fromNotice = fromNotice;
        this.town = town;
        this.foreignId = foreignId;
        this.foreignName = foreignName;
        this.selected = foreignId;
        begin();
    }

    /** 通知链接直达：可跳过名录直接打开外镇档案，关闭时回到通知屏并恢复浏览位置。 */
    public static void openFromNotice(TownHandbookClient.TownView town, UUID factionId, String factionName, Screen noticeBack) {
        if (town == null) return;
        Minecraft.getInstance().setScreen(new DiplomacyScreen(town, null, noticeBack, true, factionId, factionName));
    }

    private static Component displayForeign(String name) {
        if (name.chars().allMatch(Character::isDigit) && !name.isEmpty()) {
            return Component.translatable("town.bmfstown.foreign.faction", name);
        }
        return Component.literal(name);
    }

    static Component tr(String path, Object... args) {
        return Component.translatable("gui.bmfstown.diplomacy." + path, args);
    }

    public static void accept(DiplomacyPackets.Response result) {
        if (!(Minecraft.getInstance().screen instanceof DiplomacyScreen screen) || screen.token != result.token()) return;
        if (screen.response != null) return;
        if (result.allowed() && screen.page >= result.pages() && result.pages() > 0) {
            screen.page = result.pages() - 1;
            screen.navigate();
            return;
        }
        screen.response = result;
        screen.progress = result.progress() == null ? "" : result.progress();
        screen.offset = screen.restoring ? (screen.foreignId == null ? screen.listOffset
                : screen.history ? screen.historyOffset : screen.dossierOffset) : 0;
        if (screen.foreignId != null && !result.allowed()) {
            screen.foreignScale = Component.empty(); screen.foreignPopulation = Component.empty();
        }
        if (screen.foreignId != null && result.allowed()) {
            screen.readIdentity(result);
            if (!screen.history && screen.page > 0 && result.details().stream()
                    .noneMatch(c -> !c.getString().isBlank() && !section(c).equals("history"))) {
                // Exact server page boundaries may put the first history entry on a page of its own.
                screen.dossierEnd = screen.page - 1;
                screen.page--; screen.navigate(); return;
            }
            if (!screen.milestones && screen.hasHistory(result)) {
                screen.historyStart = screen.historyStart < 0 ? screen.page : Math.min(screen.historyStart, screen.page);
                screen.seekHistory = false;
            } else if (screen.history && !screen.milestones && screen.seekHistory && screen.page + 1 < result.pages()) {
                screen.page++;
                screen.navigate();
                return;
            } else screen.seekHistory = false;
        }
        screen.restoring = false;
        screen.rebuildWidgets();
    }

    /** 推演进行中由服务端按同一界面代次刷新进度；无需重建整页或打断滚动。 */
    public static void acceptProgress(DiplomacyPackets.ProgressResponse result) {
        if (!(Minecraft.getInstance().screen instanceof DiplomacyScreen screen) || screen.token != result.token()) return;
        if (!result.allowed()) {
            screen.response = new DiplomacyPackets.Response(result.token(), false, 1, 0, List.of(), List.of());
            screen.foreignScale = Component.empty(); screen.foreignPopulation = Component.empty();
            screen.progress = "";
            screen.rebuildWidgets();
            return;
        }
        String next = result.progress() == null ? "" : result.progress();
        if (screen.progress.equals(next)) return;
        screen.progress = next;
        screen.measureProgress();
        if (next.isEmpty()) screen.begin();
    }

    private void begin() {
        response = null;
        offset = 0;
        cards = List.of();
        layouts = List.of();
        contentHeight = 0;
        token = ++sequence;
        progressDelay = 20;
        sendDelay = 3;
        waiting = 0;
    }

    private void navigate() {
        emptyRetries = 0;
        begin();
        rebuildWidgets();
    }

    @Override
    public void tick() {
        if (sendDelay >= 0 && sendDelay-- == 0) {
            var connection = minecraft.getConnection();
            if (connection == null || !net.neoforged.neoforge.network.registration.NetworkRegistry.hasChannel(
                    connection, DiplomacyPackets.Request.TYPE.id())) {
                response = new DiplomacyPackets.Response(token, false, 1, 0, List.of(), List.of());
                libraryAction = -1;
                rebuildWidgets();
                return;
            }
            ModNetworking.sendToServer(new DiplomacyPackets.Request(town.id(), Optional.ofNullable(foreignId),
                    extended, page, token, libraryAction, foreignId == null ? calendar : milestones));
            libraryAction = -1;
        } else if (foreignId == null && !calendar && response != null && response.allowed()
                && response.neighbors().isEmpty() && emptyRetries < 2 && ++waiting >= 60) {
            emptyRetries++;
            begin();
            rebuildWidgets();
        } else if (response == null && sendDelay < 0 && ++waiting == 100) {
            rebuildWidgets();
        }
        if (sendDelay < 0 && response != null && response.allowed()) {
            if (--progressDelay <= 0) {
                progressDelay = 20;
                var connection = minecraft.getConnection();
                if (connection != null && net.neoforged.neoforge.network.registration.NetworkRegistry.hasChannel(
                        connection, DiplomacyPackets.ProgressRequest.TYPE.id())) {
                    ModNetworking.sendToServer(new DiplomacyPackets.ProgressRequest(town.id(), token));
                }
            }
        }
    }

    private static final class PaperButton extends Button {
        private final String kind;
        private final boolean envelope;
        PaperButton(Builder b, String kind, boolean envelope) {
            super(b); this.kind = kind; this.envelope = envelope;
        }
        @Override protected void renderWidget(GuiGraphics g, int mx, int my, float tick) {
            boolean over = active && isHoveredOrFocused();
            if (envelope) {
                if (over) g.renderOutline(getX(), getY(), getWidth(), getHeight(), 0xffab7b44);
                String label = getMessage().getString();
                var font = Minecraft.getInstance().font;
                int y = getY() + 3;
                for (var line : font.split(getMessage(), getWidth() - 12)) {
                    g.drawString(font, line, getX() + (getWidth() - font.width(line)) / 2, y,
                            active ? THEME.notice() : THEME.muted(), false);
                    y += 10;
                    if (y > getY()+18) break;
                }
                return;
            }
            if (kind.equals("tab") || kind.equals("selected")) {
                boolean chosen = kind.equals("selected");
                if (chosen || over) g.fill(getX(), getY(), getX()+getWidth(), getY()+getHeight(), chosen ? 0xffd5dfc5 : 0xffe7d8ba);
                g.fill(getX(), getY()+getHeight()-(chosen?2:1), getX()+getWidth(), getY()+getHeight(),
                        chosen ? 0xff386753 : 0xffb59f80);
                UiButton.caption(g, Minecraft.getInstance().font, this, chosen ? 0xff22553f : THEME.ink());
                return;
            }
            JournalArt.button(g, getX(), getY(), getWidth(), getHeight(), over, active, kind);
            UiButton.caption(g, Minecraft.getInstance().font, this,
                    active ? 0xfffaf1db : 0xff6e6351);
        }
    }
    private Button button(Component label, Button.OnPress action, int x, int y, int w, int h, String kind) {
        return addRenderableWidget(Button.builder(label, action).bounds(x, y, Math.max(1,w), h)
                .tooltip(font.width(label) > w - 8 ? Tooltip.create(label) : null).build(b -> new PaperButton(b, kind, false)));
    }
    private void chooseTown() {
        minecraft.setScreen(new HandbookTownSelection(town.id(), chosen -> {
            if (chosen == null || chosen.id().equals(town.id())) minecraft.setScreen(this);
            else {
                TownHandbookClient.rememberTown(chosen.id());
                minecraft.setScreen(new DiplomacyScreen(chosen, parent, noticeBack, fromNotice, null, null));
            }
        }));
    }
    private void changeList(boolean toCalendar) {
        if (calendar == toCalendar) return;
        calendar = toCalendar;
        page = 0; selected = null; keyboardRow = -1; navigate();
    }
    private void openHistory() {
        dossierPage = page; dossierOffset = offset;
        history = true; milestones = false;
        // Re-locate the first authorized history page in the existing paginated response.
        // The overview may have grown since the last request.
        page = 0; historyStart = -1; seekHistory = true;
        navigate();
    }
    private void openMilestones() {
        historyPage = page; historyOffset = offset;
        milestones = true; page = 0; navigate();
    }
    private void libraryButton(int x, int y, int w) {
        if (response == null || !response.allowed()) return;
        boolean open = response.libraryOpen();
        Button b = button(tr(open ? "library_open" : "library_closed"), ignored -> {
            libraryAction = open ? 0 : 1;
            listOffset = offset; restoring = true; navigate();
        }, x,y,w,18,"plain");
        b.active = response.mayConfigureLibrary();
        b.setTooltip(Tooltip.create(tr(response.mayConfigureLibrary()
                ? open ? "library_tip_open" : "library_tip_closed" : "library_tip_locked")));
    }

    @Override
    protected void init() {
        wide = width >= 472 && height >= 282;
        artX = (width - 472) / 2 + 1;
        artY = (height - 282) / 2 + 20;
        if (wide) {
            left = artX + 178; right = artX + 428;
            panelTop = artY; panelBottom = artY + 260;
            controlsEnd = artY + 55; bottom = artY + 218; foot = artY + 222;
            backX = artX + 38; backY = artY + 202;
        } else {
            // Keep native artwork pixels. A narrow window uses a compact reading panel
            // with the former left-page controls placed above or below the body.
            left = 12; right = Math.max(left + 48, width - 12);
            panelTop = 5; panelBottom = height - 4;
            controlsEnd = panelTop + (foreignId == null ? 66 : 42);
            foot = Math.max(controlsEnd + 30, panelBottom - 23); bottom = foot - 22;
            backX = left; backY = foot;
        }
        scrollGrab = -1;
        int contentW = right - left;
        if (foreignId == null) {
            int tabY = wide ? artY + 56 : panelTop + 24;
            int half = Math.max(24, (contentW - 4) / 2);
            button(tr("known_towns"), ignored -> changeList(false), left, tabY, half, 18,
                    calendar ? "tab" : "selected");
            button(tr("calendar"), ignored -> changeList(true), left + half + 4, tabY, half, 18,
                    calendar ? "selected" : "tab");
            int count = TownHandbookClient.towns().size();
            if (count > 1) {
                int chooseW = wide ? 90 : Math.min(104,contentW/2);
                button(tr("choose_town"), ignored -> chooseTown(), right - chooseW,
                        wide ? artY + 32 : panelTop + 4, chooseW,16,"plain")
                        .active = response != null || waiting >= 100;
            }
            if (wide) libraryButton(artX + 22, artY + 149, 112);
            else libraryButton(left, panelTop + 44, contentW);
            controlsEnd = wide ? artY + 74 : panelTop + 64;
        } else if (!history) {
            Button b;
            if (wide) {
                b=addRenderableWidget(Button.builder(tr("open_history"), ignored -> openHistory())
                        .bounds(artX + 22,artY + 126,113,58)

                        .build(builder -> new PaperButton(builder,"plain",true)));
            } else b=button(tr("open_history"), ignored -> openHistory(), left,
                    panelTop + 23, contentW,18,"blue");
            b.active = response != null && response.allowed();
        } else if (!milestones) {
            button(tr("milestones"), ignored -> openMilestones(), right - Math.min(contentW,96),
                    wide ? artY + 62 : panelTop + 23,Math.min(contentW,96),18,"plain")
                    .setTooltip(Tooltip.create(tr("milestones.tip")));
            controlsEnd = wide ? artY + 80 : panelTop + 42;
        }
        buildCards();
        measureProgress();
        if (!paging() && !canRetry()) bottom = wide ? artY + 236 : foot - 2;
        else if (!wide) bottom = foot - 2;
        if (foreignId == null && !cards.isEmpty() && cards.stream().allMatch(card -> card.row() >= 0)) {
            int rows = Math.max(1, (bottom-top-6)/36);
            if (cards.size() > rows && bottom-top >= 42) bottom = top+6+rows*36;
        }
        layoutCards();
        int backW = wide ? 82 : Math.min(contentW / 3, 98);
        Component backLabel = tr(foreignId == null ? "back" : milestones ? "return_history"
                : history ? "return_dossier" : calendar ? "return_calendar" : "return_list");
        button(backLabel, ignored -> onClose(), backX, backY, backW,18,"main");
        if (!paging() && !canRetry()) return;
        int prevX = wide ? left : backX + backW + 4;
        if (!paging()) {
            button(tr("retry"), ignored -> navigate(), prevX, foot, Math.max(1,right-prevX),18,"plain");
            return;
        }
        int arrow = Math.min(22, Math.max(12,(right-prevX)/5));
        Button prev = button(Component.literal("<"), ignored -> { page--; keyboardRow=-1; navigate(); },
                prevX,foot,arrow,18,"plain");
        prev.active = response != null && response.allowed()
                && page > (history && !milestones ? Math.max(0,historyStart) : 0);
        Button next = button(Component.literal(">"), ignored -> { page++; keyboardRow=-1; navigate(); },
                right-arrow,foot,arrow,18,"plain");
        next.active = response != null && response.allowed() && page + 1 < response.pages()
                && (foreignId == null || history || page < dossierEnd && (historyStart < 0 || page < historyStart));
        if (canRetry()) button(tr("retry"), ignored -> navigate(),
                prevX + arrow + 3, foot, Math.max(1,right-prevX-2*arrow-6),18,"plain");
    }

    /** Decode typed translation arguments, never split translated prose or format codes. */
    private static String key(Component c) {
        return c.getContents() instanceof TranslatableContents t ? t.getKey() : "";
    }

    private static int scaleBand(Component c) {
        String k = key(c);
        for (int i = 0; i < TOWN_ART.length; i++)
            if (k.equals(KEY + "scale." + i)) return i;
        for (Component child : c.getSiblings()) {
            int n = scaleBand(child);
            if (n >= 0) return n;
        }
        return -1;
    }
    private void readIdentity(DiplomacyPackets.Response r) {
        for (Component c : r.details()) {
            if (is(c,"population_scale")) {
                var parts = fields(c,"population_scale",0);
                if (parts.size() == 2) {
                    foreignScale = parts.getFirst();
                    foreignPopulation = Component.translatable(KEY + "population", parts.get(1));
                }
            } else if (is(c,"fallen")) {
                foreignScale = Component.empty();
                foreignPopulation = c;
            }
        }
    }
    private boolean hasHistory(DiplomacyPackets.Response r) {
        return r.details().stream().anyMatch(c -> section(c).equals("history"));
    }

    private static List<Component> fields(Component c, String expected, int from) {
        if (!(c.getContents() instanceof TranslatableContents t) || !t.getKey().equals(KEY + expected))
            return List.of(c);
        List<Component> out = new ArrayList<>();
        Object[] args = t.getArgs();
        for (int i = from; i < args.length; i++)
            out.add(args[i] instanceof Component part ? part : Component.literal(String.valueOf(args[i])));
        return out;
    }

    private static boolean is(Component c, String name) { return key(c).equals(KEY + name); }
    private static ItemStack icon(Item item) { return new ItemStack(item); }
    private static Field field(Component c, Item item, int color) {
        return new Field(c, item == null ? ItemStack.EMPTY : icon(item), color);
    }
    private static int relationTint(Component c) {
        String k = key(c);
        if (k.equals(KEY + "hostile")) return THEME.negative();
        if (k.equals(KEY + "friendly")) return THEME.positive();
        if (is(c, "standing_short")) {
            var parts = fields(c, "standing_short", 0);
            if (parts.size() == 1) return relationTint(parts.getFirst());
        }
        if (is(c, "standing") || is(c, "ties")) {
            List<Component> parts = fields(c, is(c, "ties") ? "ties" : "standing", 0);
            if (parts.size() == 3) return relationTint(parts.get(2));
        }
        return THEME.muted();
    }
    private static int calendarTint(Component c) {
        return switch (key(c)) {
            case KEY + "calendar.status.visiting", KEY + "calendar.status.arrived" -> THEME.positive();
            case KEY + "calendar.status.overdue", KEY + "calendar.status.expired",
                 KEY + "calendar.status.landing_failed", KEY + "calendar.status.hostile",
                 KEY + "calendar.status.fallen" -> THEME.negative();
            case KEY + "calendar.status.no_plaza", KEY + "calendar.status.simulating" -> THEME.knowledge();
            default -> THEME.notice();
        };
    }
    private static void add(List<Field> out, Component c, Item item, int tint) {
        if (!c.getString().isBlank()) out.add(field(c, item, tint));
    }
    private void addRoute(List<Field> out, Component c, String kind, int from) {
        if (c.getString().isBlank()) return;
        List<Component> parts = fields(c, kind, from);
        for (Component part : parts) {
            boolean status = key(part).startsWith(KEY + "calendar.status.");
            add(out, part, key(part).equals(KEY + "calendar.routine") ? Items.CLOCK
                    : status ? Items.EMERALD : null, status ? calendarTint(part) : THEME.ink());
        }
    }

    private static String section(Component c) {
        String k = key(c);
        if (k.startsWith("calendar.bmfstown.date.") || k.startsWith(KEY + "event.") ||
                k.equals(KEY + "history") || k.startsWith(KEY + "milestones")) return "history";
        if (k.equals(KEY + "standing") || k.equals(KEY + "ties")) return "relations";
        if (k.startsWith(KEY + "calendar.")) return "visits";
        if (k.equals(KEY + "products") || k.equals(KEY + "needs")) return "products";
        if (k.equals(KEY + "people") || k.equals(KEY + "people.none") || k.equals(KEY + "leader") ||
            k.equals(KEY + "resident") || k.equals(KEY + "known_person") ||
            k.equals(KEY + "current_home") || k.equals(KEY + "known_source") || k.equals(KEY + "known_date")) return "people";
        return "overview";
    }

    private static Item sectionIcon(String section) {
        return switch (section) {
            case "relations" -> Items.PAPER;
            case "visits" -> Items.CLOCK;
            case "products" -> Items.EMERALD;
            case "people" -> Items.PLAYER_HEAD;
            case "history" -> Items.WRITABLE_BOOK;
            default -> Items.COMPASS;
        };
    }

    private ItemStack productIcon(Component c) {
        String k = key(c);
        return productIcons.computeIfAbsent(k, ignored -> {
            if (k.startsWith("entity.")) {
                String[] id = k.split("\\.", 3);
                if (id.length == 3) {
                    var egg = ResourceLocation.tryParse(id[1] + ":" + id[2] + "_spawn_egg");
                    if (egg != null && BuiltInRegistries.ITEM.containsKey(egg))
                        return icon(BuiltInRegistries.ITEM.get(egg));
                }
            }
            for (Item item : BuiltInRegistries.ITEM) {
                if (item.getDescriptionId().equals(k)) return icon(item);
            }
            return ItemStack.EMPTY;
        });
    }

    private void addDetail(List<Field> out, Component c) {
        if (is(c, "people") || c.getString().isBlank()) return;
        if (is(c, "products")) {
            add(out, tr("section.local_products"), null, THEME.knowledge());
            List<Component> args = fields(c, "products", 0);
            if (args.size() == 1) {
                Component joined = args.getFirst();
                // The server join is a parent with translated children and separator siblings.
                if (!is(joined, "products.none") && !joined.getSiblings().isEmpty()) {
                    for (Component child : joined.getSiblings()) {
                        if (!is(child, "separator") && !child.getString().isBlank())
                            out.add(new Field(child, productIcon(child), THEME.ink(), true));
                    }
                } else {
                    out.add(new Field(joined, productIcon(joined), THEME.ink(), !is(joined, "products.none")));
                }
                return;
            }
        }
        if (is(c, "calendar.route")) { addRoute(out, c, "calendar.route", 0); return; }
        int tint = key(c).startsWith("calendar.bmfstown.date.") ? THEME.knowledge()
                : key(c).startsWith(KEY + "calendar.status.") ? calendarTint(c)
                : (is(c, "standing") || is(c, "ties")) ? relationTint(c)
                : c.getStyle().getColor() != null ? THEME.knowledge() : THEME.ink();
        // Preserve semantic prominence, but draw major history in dark ink on parchment.
        add(out, c, null, tint);
    }

    private void buildCards() {
        List<Card> out = new ArrayList<>();
        if (response == null || !response.allowed()) {
            cards = List.of();
            return;
        }
        if (foreignId == null) {
            if (calendar) {
                for (int i = 0; i < response.calendar().size(); i++) {
                    var row = response.calendar().get(i);
                    var data = new ArrayList<Field>();
                    var schedule = new ArrayList<Field>();
                    Component badge = Component.empty();
                    for (Component part : fields(row.line(), "calendar.route.named", 1)) {
                        if (key(part).startsWith(KEY + "calendar.status.")) {
                            badge = part;
                        } else if (is(part, "calendar.routine")) {
                            add(data, part, null, THEME.muted());
                        } else add(schedule, part, null, THEME.ink());
                    }
                    out.add(new Card(i, displayForeign(row.name()), icon(Items.CLOCK), data,
                            badge, schedule, calendarTint(badge)));
                }
                if (out.isEmpty() && !response.calendarMessages().isEmpty()) {
                    var data = new ArrayList<Field>();
                    for (Component c : response.calendarMessages()) add(data, c, Items.CLOCK, calendarTint(c));
                    out.add(new Card(-1, tr("calendar_heading"), icon(Items.PAPER), data, THEME.notice()));
                }
            } else {
                for (int i = 0; i < response.neighbors().size(); i++) {
                    var row = response.neighbors().get(i);
                    List<Field> data = new ArrayList<>();
                    List<Field> schedule = new ArrayList<>();
                    Component relation = response.standing(i);
                    int tint = relationTint(relation);
                    List<Component> geo = fields(response.geography(i), "overview", 0);
                    if (geo.size() == 3) {
                        add(data, geo.get(1), null, THEME.ink());
                        add(data, tr("where", geo.get(0), row.blocks()), Items.COMPASS, THEME.muted());
                        for (Component part : fields(geo.get(2), "calendar.short", 0)) {
                            boolean status = key(part).startsWith(KEY + "calendar.status.");
                            add(schedule, part, null, status ? calendarTint(part) : THEME.ink());
                        }
                    } else {
                        add(data, tr("blocks", row.blocks()), Items.COMPASS, THEME.muted());
                        for (Component c : geo) add(data, c, null, THEME.ink());
                    }
                    out.add(new Card(i, displayForeign(row.name()), icon(Items.MAP), data,
                            relation, schedule, tint));
                }
            }
        } else {
            String previous = "";
            Component previousHistoryDate = null;
            List<Field> data = new ArrayList<>();
            for (Component c : response.details()) {
                if (c.getString().isBlank()) continue;
                String next = section(c);
                if (history != next.equals("history")) continue;
                // On each page, print the date once for consecutive facts on that day.
                // The server still sends date + fact for every row, keeping pagination and dates intact.
                if ("history".equals(next) && key(c).startsWith("calendar.bmfstown.date.")) {
                    if (c.equals(previousHistoryDate)) continue;
                    previousHistoryDate = c;
                } else if (!"history".equals(next)) previousHistoryDate = null;
                if (!next.equals(previous)) {
                    if (!previous.isEmpty()) out.add(new Card(-1, tr("section." + previous),
                            icon(sectionIcon(previous)), data, THEME.knowledge()));
                    previous = next;
                    data = new ArrayList<>();
                }
                addDetail(data, c);
            }
            if (!previous.isEmpty()) out.add(new Card(-1, tr("section." + previous),
                    icon(sectionIcon(previous)), data, THEME.knowledge()));
        }
        cards = List.copyOf(out);
    }

    /** Keep numbers and closing punctuation together where a nearby wrapping width permits it.
     *  Never alter source strings or their translation arguments. */
    private java.util.List<FormattedCharSequence> wrapUnits(Component text, int width) {
        int w = Math.max(1, width);
        var original = font.split(text, w);
        int score = breakPenalty(original);
        if (score == 0) return original;
        var best = original;
        int maxReduce = Math.min(40, w / 4);
        for (int reduce = 1; reduce <= maxReduce; reduce++) {
            var candidate = font.split(text, w - reduce);
            if (candidate.size() > original.size() + 1) continue;
            int penalty = breakPenalty(candidate);
            if (penalty < score) { best = candidate; score = penalty; }
            if (score == 0) break;
        }
        return best;
    }

    private static String lineText(FormattedCharSequence line) {
        StringBuilder b = new StringBuilder();
        line.accept((index, style, codePoint) -> { b.appendCodePoint(codePoint); return true; });
        return b.toString().strip();
    }

    private static int breakPenalty(java.util.List<FormattedCharSequence> lines) {
        int penalty = 0;
        String previous = "";
        for (var line : lines) {
            String current = lineText(line);
            if (!previous.isEmpty() && !current.isEmpty()) {
                int last = previous.codePointBefore(previous.length());
                int first = current.codePointAt(0);
                if (Character.isDigit(last) && Character.isDigit(first)) penalty += 5;
                if (Character.isDigit(last) && "格日年月人点份个%％".indexOf(first) >= 0) penalty += 2;
                if ("。！？，、：；）】》…,.!?:;)]".indexOf(first) >= 0) penalty += 4;
                if ("（【《([“‘".indexOf(last) >= 0) penalty += 3;
                if (current.matches("[格日年月人][。！？，、]?")) penalty += 2;
            }
            previous = current;
        }
        return penalty;
    }

    private int span(Component c, boolean withIcon) {
        return Math.max(withIcon ? 18 : 12, wrapUnits(c,
                Math.max(1, right - left - (withIcon ? 42 : 22))).size() * 11 + 3);
    }
    private boolean columns() { return right - left >= 290; }
    private int cardWidth() { return right - left - 10; }
    private int leftColumn() { return cardWidth() * 42 / 100; }
    private int textWidth(int col, boolean icon) { return Math.max(1, col - (icon ? 29 : 14)); }
    private int compactSpan(Component text, int w, boolean icon) {
        return Math.max(icon ? 17 : 10, wrapUnits(trimFormatting(text), textWidth(w, icon)).size() * 10 + 1);
    }
    private int compactHeight(Card card) {
        // The three visible summary lines are always the same height. The complete source
        // fields remain in the dossier.
        return 33;
    }
    private List<GridLine> detailGrid(Card card) {
        List<GridLine> grid = new ArrayList<>();
        String section = key(card.title());
        boolean pairs = columns() && (section.endsWith(".overview") || section.endsWith(".relations") ||
                section.endsWith(".visits"));
        int productColumns = Math.max(1, Math.min(5, cardWidth() / 100));
        var pending = new ArrayList<Field>();
        boolean product = false;
        for (Field field : card.fields()) {
            boolean full = !field.product() && (!pairs || is(field.text(), "standing"));
            if (full || !pending.isEmpty() && product != field.product()) {
                if (!pending.isEmpty()) grid.add(new GridLine(pending, product));
                pending = new ArrayList<>();
            }
            if (full) {
                grid.add(new GridLine(List.of(field), false));
                continue;
            }
            product = field.product();
            pending.add(field);
            if (pending.size() == (product ? productColumns : 2)) {
                grid.add(new GridLine(pending, product));
                pending = new ArrayList<>();
            }
        }
        if (!pending.isEmpty()) grid.add(new GridLine(pending, product));
        return List.copyOf(grid);
    }

    private int cells(GridLine row) {
        return row.products() ? Math.max(1, Math.min(5, cardWidth() / 100)) : row.entries().size();
    }
    private int gridHeight(GridLine row) {
        int w = cardWidth() / cells(row);
        int height = 0;
        for (Field f : row.entries()) height = Math.max(height, compactSpan(f.text(), w, !f.icon().isEmpty()));
        return height + (row.products() ? 3 : 1);
    }
    private void layoutCards() {
        var list = new ArrayList<Layout>();
        int cursor = 0;
        for (Card card : cards) {
            int h;
            if (card.row() >= 0) {
                h = compactHeight(card);
            } else {
                h = 6 + span(card.title(), true);
                for (GridLine row : detailGrid(card)) h += gridHeight(row);
                h += 4;
            }
            list.add(new Layout(card, cursor, h));
            cursor += h + (card.row() >= 0 ? 3 : 5);
        }
        layouts = List.copyOf(list);
        contentHeight = cursor;
        offset = Mth.clamp(offset, 0, maxOffset());
    }

    private void measureProgress() {
        if (!progress.equals(measuredProgress) || measuredWidth != right - left) {
            List<FormattedCharSequence> all = new ArrayList<>();
            if (!progress.isEmpty()) {
                String[] parts = progress.split("[|]", -1);
                if (parts.length == 8) {
                    var text = Component.translatable("gui.bmfstown.prehistory.progress", (Object[])java.util.Arrays.copyOf(parts, 7));
                    switch (parts[7]) {
                        case "-2" -> text.append(Component.translatable("gui.bmfstown.prehistory.retry"));
                        case "-1" -> text.append(Component.translatable("gui.bmfstown.prehistory.people"));
                        case "0" -> {}
                        default -> text.append(Component.translatable("gui.bmfstown.prehistory.eta", parts[7]));
                    }
                    all.addAll(font.split(text, Math.max(1, right - left - 12)));
                }
            }
            progressRows = List.copyOf(all);
            measuredProgress = progress;
            measuredWidth = right - left;
        }
        int band = foreignId == null ? progressRows.size() * 9 + (progressRows.isEmpty() ? 0 : 4) : 0;
        band = Math.min(band, Math.max(0, bottom - controlsEnd - 42));
        top = Math.min(bottom - 12, controlsEnd + (foreignId == null ? 8 : 14) + band);
        offset = Mth.clamp(offset, 0, maxOffset());
    }

    private boolean canRetry() {
        return response == null && waiting >= 100
                || response != null && response.allowed() && foreignId == null && !calendar && rowCount() == 0;
    }

    private int rowCount() { return cards.size(); }
    private int maxOffset() { return Math.max(0, contentHeight - Math.max(1, bottom - top - 6)); }

    private void drawWrapped(GuiGraphics g, Component text, int x, int y, int w, int color) {
        for (var seq : wrapUnits(text, Math.max(1, w))) {
            g.drawString(font, seq, x, y, color, false);
            y += 11;
        }
    }

    private void drawCompactText(GuiGraphics g, Component text, int x, int y, int w, int color) {
        for (var seq : wrapUnits(trimFormatting(text), Math.max(1, w))) {
            g.drawString(font, seq, x, y, color, false);
            y += 10;
        }
    }

    private Component paintCompactFields(GuiGraphics g, List<Field> fields, int x, int y, int col,
                                         int mx, int my) {
        Component tooltip = null;
        int cursor = y;
        for (Field field : fields) {
            boolean withIcon = !field.icon().isEmpty();
            if (withIcon) {
                g.renderItem(field.icon(), x + 5, cursor);
                if (mx >= x + 5 && mx < x + 21 && my >= Math.max(top + 1, cursor)
                        && my < Math.min(bottom - 1, cursor + 16)) tooltip = field.text();
            }
            drawCompactText(g, field.text(), x + (withIcon ? 24 : 7), cursor + (withIcon ? 4 : 1),
                    textWidth(col, withIcon), field.tint());
            cursor += compactSpan(field.text(), col, withIcon);
        }
        return tooltip;
    }

    private static Field emptyField() { return field(Component.empty(), null, THEME.muted()); }
    private static Field at(List<Field> fields, int index) {
        return index < fields.size() ? fields.get(index) : emptyField();
    }
    private static Field status(List<Field> fields) {
        return fields.stream().filter(f -> key(f.text()).startsWith(KEY+"calendar.status."))
                .findFirst().orElseGet(DiplomacyScreen::emptyField);
    }
    private static boolean relativeTime(Field field) {
        return switch (key(field.text())) {
            case KEY+"calendar.stay", KEY+"calendar.stay_one", KEY+"calendar.days",
                 KEY+"calendar.days_one", KEY+"calendar.arrives_today", KEY+"calendar.leaves_today" -> true;
            default -> false;
        };
    }
    private static Field timing(List<Field> fields) {
        return fields.stream().filter(DiplomacyScreen::relativeTime).findFirst()
                .orElseGet(() -> fields.stream().filter(f -> !key(f.text()).startsWith(KEY+"calendar.status.")
                                && !is(f.text(),"calendar.routine"))
                        .findFirst().orElseGet(DiplomacyScreen::emptyField));
    }
    private static Field absoluteTime(List<Field> fields) {
        return fields.stream().filter(f -> switch(key(f.text())) {
            case KEY+"calendar.arrival_date", KEY+"calendar.departure_date", KEY+"calendar.planned_date",
                 KEY+"calendar.scheduled" -> true;
            default -> false;
        }).findFirst().orElseGet(DiplomacyScreen::emptyField);
    }
    private Component clippedField;
    private int fieldMouseX, fieldMouseY;
    private void summaryPair(GuiGraphics g, Component a, int tintA, Component b, int tintB,
                             int x, int y, int w, int leftShare) {
        int split = Math.max(1,w*leftShare/100);
        int roomA = font.width(a) + 3, roomB = font.width(b) + 4;
        if (roomA + roomB <= w) split = Math.clamp(split, roomA, w - roomB);
        if (b.getString().isBlank()) split=w;
        if (a.getString().isBlank()) split=0;
        if (fieldMouseY >= y && fieldMouseY < y+10 && fieldMouseX >= x && fieldMouseX < x+w) {
            if (fieldMouseX < x+split && font.width(a)>Math.max(1,split-3)) clippedField=a;
            if (fieldMouseX >= x+split && font.width(b)>Math.max(1,w-split-4)) clippedField=b;
        }
        if (split > 0) g.drawString(font, fit(a, Math.max(1,split-3)), x, y, tintA, false);
        if (split < w) {
            String shown = fit(b,Math.max(1,w-split-4));
            g.drawString(font,shown,x+w-font.width(shown),y,tintB,false);
        }
    }

    /** A compact three-line ledger. Only clipped fields need hover text.
     *  No fake identifiers, inferred schedules or replacement history data. */
    private Component paintCompact(GuiGraphics g, Card card, int x, int y, int end, int h, int mx, int my) {
        clippedField=null; fieldMouseX=mx; fieldMouseY=my;
        int tx=x+7, w=Math.max(1,end-tx-4);
        // Actual title + relationship (list) or actual arrival status (calendar).
        summaryPair(g,card.title(), THEME.title(), card.badge(), card.tint(), tx,y+3,w,calendar?40:53);
        if (calendar) {
            Field routine=at(card.fields(),0), when=timing(card.secondary());
            summaryPair(g,routine.text(),routine.tint(),when.text(),when.tint(),tx,y+13,w,47);
            Field date=absoluteTime(card.secondary());
            if (!date.text().equals(when.text()))
                summaryPair(g,date.text(),date.tint(),Component.empty(),THEME.muted(),tx,y+23,w,100);
        } else {
            Field scale=at(card.fields(),0), route=at(card.fields(),1);
            summaryPair(g,scale.text(),scale.tint(),route.text(),route.tint(),tx,y+13,w,44);
            Field state=status(card.secondary()), when=timing(card.secondary());
            if (state.text().getString().isBlank() && when.text().getString().isBlank())
                when=at(card.secondary(),0);
            summaryPair(g,state.text(),state.tint(),when.text(),when.tint(),tx,y+23,w,50);
        }
        if (mx < x || mx >= end || my < Math.max(y,top+1) || my >= Math.min(y+h,bottom-1)) return null;
        return clippedField;
    }

    /** The open document fills a narrow window. Readability takes precedence over the cover and handle. */
    private static void compactLeaf(GuiGraphics g,String plate,int x,int y,int w,int h) {
        // Reserve the complete ruled perimeter and corner leather before tiling the plain paper.
        final int u=168,v=39,sw=278,sh=228,edge=23;
        for(int row=0;row<3;row++)for(int col=0;col<3;col++) {
            int dx=col==0?0:col==1?edge:w-edge, dy=row==0?0:row==1?edge:h-edge;
            int dw=col==1?w-2*edge:edge, dh=row==1?h-2*edge:edge;
            int sx=u+(col==0?0:col==1?edge:sw-edge),sy=v+(row==0?0:row==1?edge:sh-edge);
            int tw=col==1?sw-2*edge:edge,th=row==1?sh-2*edge:edge;
            for(int j=0;j<dh;j+=th)for(int i=0;i<dw;i+=tw)
                Art08.slice(g,plate,x+dx+i,y+dy+j,sx,sy,Math.min(tw,dw-i),Math.min(th,dh-j),472,282);
        }
    }

    private static Component trimFormatting(Component component) {
        // History may carry a gold chat style; choose the corresponding parchment-contrast ink.
        return Component.literal(component.getString());
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(g, mouseX, mouseY, partialTick);
        String folder = foreignId == null ? "local" : history ? "open" : "sealed";
        String plate = "layers/folder-" + folder + "-body";
        if (wide) {
            Art08.draw(g,plate,artX-1,artY-20,472,282);
            Art08.draw(g,"sprites/bail8",artX+265,artY-20,72,50);
            Component cardName = foreignId == null ? Component.literal(town.name()) : displayForeign(foreignName);
            String cardTitle = fit(cardName,114);
            g.drawString(font,cardTitle,artX + 78 - font.width(cardTitle)/2,artY + 30,THEME.title(),false);
            int band = scaleBand(foreignScale);
            if (foreignId != null && band >= 0) {
                JournalArt.sprite(g,"sprites/" + TOWN_ART[band],artX+22,artY+43,112,44);
                String caption = fit(foreignScale.copy().append("  ").append(foreignPopulation),114);
                g.drawString(font,caption,artX+78-font.width(caption)/2,artY+98,THEME.ink(),false);
            } else if (!foreignPopulation.getString().isBlank() && foreignId != null) {
                drawWrapped(g,foreignPopulation,artX+23,artY+67,112,THEME.muted());
            } else if (foreignId == null) {
                // A local town lacks a synchronized formal population in this screen.
                // Show the verified dimension and local identity instead of a made-up scale.
                g.renderItem(icon(Items.COMPASS),artX+70,artY+51);
                String home = fit(tr("local_town"),112);
                String dimension = fit(TownHandbookScreen.dimensionName(town.dimension()),112);
                g.drawString(font,home,artX+78-font.width(home)/2,artY+75,THEME.title(),false);
                g.drawString(font,dimension,artX+78-font.width(dimension)/2,artY+89,THEME.muted(),false);
            }
            if (foreignId == null) {
                drawWrapped(g,tr("library_settings"),artX+24,artY+133,110,THEME.notice());
            } else if (history) {
                drawWrapped(g,tr("town_chronicle",displayForeign(foreignName)),artX+30,artY+133,96,THEME.negative());
            }
        } else {
            compactLeaf(g,plate,left-5,panelTop,right-left+10,panelBottom-panelTop);
        }
        Component heading = foreignId == null ? (wide ? tr("title") : tr("heading",town.name(),tr("title")))
                : tr("heading",displayForeign(foreignName),history ? tr(milestones ? "milestones" : "history_title") : tr("details"));
        int nameRoom = foreignId == null && TownHandbookClient.towns().size() > 1
                ? right - left - (wide ? 94 : Math.min(108,(right-left)/2+4)) : right - left - 4;
        String name = fit(heading,nameRoom);
        int headingY = wide ? artY+35 : panelTop+11;
        g.drawString(font,name,left+3,headingY,THEME.negative(),false);
        if (wide && foreignId != null)
            g.drawString(font,fit(Component.literal(town.name()),right-left-6),left+3,headingY+12,THEME.muted(),false);
        if (foreignId == null && !progressRows.isEmpty()) {
            int py = controlsEnd + 2;
            for (var line : progressRows) {
                if (py + 9 > top - 13) break;
                g.drawString(font, line, left + 6, py, THEME.ink(), false);
                py += 9;
            }
        }
        g.fill(left+2,top,right-2,top+1,THEME.edge());
        g.enableScissor(left + 1, top + (foreignId == null ? 3 : 1), right - 1, bottom - (foreignId == null ? 3 : 1));
        Component tooltip = null;
        if (rowCount() == 0) {
            Component notice = tr(response == null ? (waiting >= 100 ? "timeout" : "loading")
                    : response.allowed() ? "empty" : "denied");
            drawWrapped(g, notice, left + 7, top + 7, right - left - 14, THEME.muted());
        } else {
            for (Layout layout : layouts) {
                int y = top + 3 + layout.y() - offset;
                if (y + layout.height() <= top || y >= bottom) continue;
                Card card = layout.card();
                int x = left + 3;
                int end = right - 7;
                boolean over = card.row() >= 0 && hit(mouseX, mouseY) == card.row();
                UUID id = card.row() < 0 ? null : calendar ? response.calendar().get(card.row()).id()
                        : response.neighbors().get(card.row()).id();
                if (over || card.row() >= 0 && keyboardRow == card.row() || id != null && id.equals(selected))
                    THEME.row(g, x, y, end-x, layout.height(), true, id != null && id.equals(selected));
                g.fill(x, y+layout.height()-1, end, y+layout.height(), THEME.edge());
                g.fill(x + 1, y + 1, x + 4, y + layout.height() - 1, card.tint());
                if (card.row() >= 0) {
                    Component hovered = paintCompact(g, card, x, y, end, layout.height(), mouseX, mouseY);
                    if (hovered != null) tooltip = hovered;
                    continue;
                }
                int header = span(card.title(), true);
                g.fill(x + 4, y + 1, end - 1, y + header + 2, 0xffd9c9aa);
                g.renderItem(card.icon(), x + 6, y + 2);
                drawWrapped(g, card.title(), x + 26, y + 5, right - left - 42, THEME.title());
                int cursor = y + header + 6;
                for (GridLine row : detailGrid(card)) {
                    int cols = cells(row), cellWidth = cardWidth() / cols, lineHeight = gridHeight(row);
                    for (int i = 0; i < row.entries().size(); i++) {
                        int cellX = x + i * cellWidth;
                        Field field = row.entries().get(i);
                        if (row.products()) {
                            g.fill(cellX + 4, cursor, cellX + cellWidth - 2, cursor + lineHeight - 1, 0xfff1e6d1);
                            g.renderOutline(cellX + 4, cursor, cellWidth - 6, lineHeight - 1, THEME.edge());
                        }
                        Component hovered = paintCompactFields(g, List.of(field), cellX, cursor,
                                cellWidth, mouseX, mouseY);
                        if (hovered != null) tooltip = hovered;
                    }
                    cursor += lineHeight;
                }
            }
        }
        g.disableScissor();
        if (maxOffset() > 0) JournalArt.scroll(g, right-5, scroll());
        if (paging() && !canRetry()) {
            String counter = tr("page", page + 1, response.pages()).getString();
            int center = wide ? (left+right)/2 : (backX+Math.min((right-left)/3,98)+right)/2;
            g.drawString(font, counter, center - font.width(counter) / 2, foot + 5, THEME.ink(), false);
        }
        super.render(g, mouseX, mouseY, partialTick);
        // A literal newline in a single tooltip glyph sequence caused replacement characters
        // on the previous list; wrap real components into separate visual lines instead.
        if (tooltip != null) g.renderTooltip(font, font.split(tooltip, Math.min(220, Math.max(36, width - 24))), mouseX, mouseY);
        else if (mouseY >= headingY && mouseY < headingY + 11 && !name.equals(heading.getString())) {
            g.renderTooltip(font, font.split(heading, Math.min(220, Math.max(36, width - 24))), mouseX, mouseY);
        }
    }

    private String fit(Component component, int width) {
        return fit(component.getString(), width);
    }

    private String fit(String text, int width) {
        if (width <= 0) return "";
        if (font.width(text) <= width) return text;
        int room = width - font.width("…");
        if (room <= 0) return "";
        String prefix=font.plainSubstrByWidth(text, room);
        if (!prefix.isEmpty() && prefix.length()<text.length()
                && Character.isDigit(prefix.charAt(prefix.length()-1))
                && Character.isDigit(text.charAt(prefix.length()))) {
            int cut=prefix.length();
            while (cut>0 && Character.isDigit(prefix.charAt(cut-1))) cut--;
            prefix=prefix.substring(0,cut);
        }
        return prefix + "…";
    }

    private int hit(double x, double y) {
        if (foreignId != null || response == null || x < left + 3 || x >= right - 7
                || y < top + 3 || y >= bottom - 3) return -1;
        int position = (int) (y - top - 3) + offset;
        for (Layout layout : layouts)
            if (position >= layout.y() && position < layout.y() + layout.height()) return layout.card().row();
        return -1;
    }

    private UiScroll scroll() {
        int visible = Math.max(1,bottom-top-6);
        return UiScroll.of(top+3, visible, visible, contentHeight, offset);
    }
    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (button == 0 && scrollGrab >= 0) {
            offset = scroll().drag(y, scrollGrab); return true;
        }
        return super.mouseDragged(x,y,button,dx,dy);
    }
    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (button == 0 && scrollGrab >= 0) {
            scrollGrab = -1; return true;
        }
        return super.mouseReleased(x,y,button);
    }
    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (UiNavigation.inventoryMouse(minecraft, button)) { onClose(); return true; }
        if (super.mouseClicked(x, y, button)) return true;
        if (button == 0 && x >= right-6 && x < right && scroll().contains(y)) {
            var bar = scroll();
            scrollGrab = y >= bar.y() && y < bar.y()+bar.thumb() ? bar.grab(y) : bar.thumb()/2;
            offset = bar.drag(y,scrollGrab);
            return true;
        }
        int index = hit(x, y);
        if (button != 0 || index < 0) return false;
        if (!openRow(index)) return false;
        UiSounds.click();
        return true;
    }

    private boolean openRow(int index) {
        if (response == null || foreignId != null || !response.allowed() || index < 0) return false;
        UUID id;
        String name;
        foreignScale = Component.empty(); foreignPopulation = Component.empty();
        if (calendar) {
            if (index >= response.calendar().size()) return false;
            var entry = response.calendar().get(index);
            id = entry.id();
            name = entry.name();
        } else {
            if (index >= response.neighbors().size()) return false;
            var entry = response.neighbors().get(index);
            var geo = fields(response.geography(index),"overview",0);
            if (geo.size() == 3) {
                Component status=geo.get(1);
                int band=scaleBand(status);
                if (band>=0) foreignScale=Component.translatable(KEY+"scale."+band);
                for (Component sibling : status.getSiblings())
                    if (is(sibling,"population")) foreignPopulation=sibling;
                if (is(status,"fallen")) foreignPopulation=status;
            }
            id = entry.id();
            name = entry.name();
        }
        listOffset = offset;
        listPage = page;
        selected = id;
        foreignId = id;
        foreignName = name;
        history = false; milestones = false; historyStart=-1; dossierEnd=Integer.MAX_VALUE; seekHistory=false;
        page = 0;
        navigate();
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (x >= left && x < right && y >= top && y < bottom && dy != 0 && maxOffset() > 0) {
            offset = Mth.clamp(offset - (int) Math.signum(dy) * (foreignId == null ? 36 : 30), 0, maxOffset());
            return true;
        }
        return super.mouseScrolled(x, y, dx, dy);
    }

    @Override public void renderBackground(GuiGraphics graphics, int x, int y, float partialTick) {
        // The screen draws its own background before its rows. Default blur would blur the rows.
    }

    @Override public boolean isPauseScreen() { return false; }

    private void returnToDossier() {
        history = false; milestones = false; seekHistory = false;
        page = dossierPage; restoring = true; navigate();
    }

    private void leaveToNotice() {
        UiNavigation.back(minecraft, new NoticeScreen(noticeBack));
    }

    @Override public void onClose() {
        if (milestones) {
            milestones = false; page = historyPage; restoring = true; navigate(); return;
        }
        if (history) { returnToDossier(); return; }
        if (foreignId != null) {
            if (fromNotice) { leaveToNotice(); return; }
            foreignId = null;
            foreignName = null;
            page = listPage;
            restoring = true;
            navigate(); // refresh permissions, but keep the previous local range, page and selected UUID
            return;
        }
        if (fromNotice) { leaveToNotice(); return; }
        TownHandbookClient.rememberTown(town.id());
        UiNavigation.back(minecraft, parent == null ? new TownHandbookScreen() : parent);
    }

    @Override public boolean keyPressed(int key, int scan, int modifiers) {
        if (UiNavigation.inventoryKey(minecraft, key, scan)) {
            onClose();
            return true;
        }
        if (foreignId == null && response != null && response.allowed()
                && (key == GLFW.GLFW_KEY_UP || key == GLFW.GLFW_KEY_DOWN)) {
            int count = calendar ? response.calendar().size() : response.neighbors().size();
            if (count > 0) {
                keyboardRow = Mth.clamp(keyboardRow + (key == GLFW.GLFW_KEY_UP ? -1 : 1),0,count-1);
                setFocused(null);
                for (Layout layout : layouts) if (layout.card().row()==keyboardRow) {
                    offset=Mth.clamp(Math.max(layout.y()+layout.height()-(bottom-top-6),Math.min(offset,layout.y())),0,maxOffset());
                }
                return true;
            }
        }
        if (key == GLFW.GLFW_KEY_ENTER && getFocused() == null && keyboardRow >= 0 && openRow(keyboardRow)) return true;
        return super.keyPressed(key, scan, modifiers);
    }
}
